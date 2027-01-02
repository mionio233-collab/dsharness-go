package io.github.hakunm.deepseekharness.voice

import io.github.hakunm.deepseekharness.local.NativeCapabilitySettingsStore
import io.github.hakunm.deepseekharness.local.LocationPrivacyLevel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.roundToInt

@Serializable
enum class WeatherIconKind {
    SUN, MOON, PARTLY_CLOUDY_DAY, PARTLY_CLOUDY_NIGHT, CLOUD, FOG, DRIZZLE, RAIN, SNOW, THUNDER
}

@Serializable
data class LiveWeatherHourlySlot(
    val id: String,
    val hourLabel: String,
    val tempC: Int,
    val precipProbability: Int,
    val windKmh: Int,
    val iconKind: WeatherIconKind,
)

@Serializable
data class LiveWeatherCardSnapshot(
    val id: String = UUID.randomUUID().toString(),
    val locationHeader: String,
    val cityDisplayName: String,
    val currentTempC: Int,
    val highTempC: Int,
    val lowTempC: Int,
    val precipProbability: Int,
    val conditionText: String,
    val iconKind: WeatherIconKind,
    val hourlySlots: List<LiveWeatherHourlySlot>,
    val spokenSummary: String,
    val sourceDomain: String = "open-meteo.com",
    val sourceUrl: String = "https://open-meteo.com/",
    val languageCode: String = "zh",
)

data class LiveSourceChip(
    val domain: String,
    val url: String,
)

object LiveSourceExtractor {
    private val urlPattern = Regex("""https?://[^\s)\]>\"'，。；！？]+""")

    fun extractSources(text: String): List<LiveSourceChip> {
        if (text.isBlank()) return emptyList()
        val seen = hashSetOf<String>()
        val chips = mutableListOf<LiveSourceChip>()
        urlPattern.findAll(text).forEach { match ->
            var raw = match.value
            while (raw.isNotEmpty() && raw.last() in ".,;:!?\"')]}".toSet()) {
                raw = raw.dropLast(1)
            }
            val parsed = runCatching { raw.toHttpUrl() }.getOrNull() ?: return@forEach
            val cleanDomain = parsed.host.lowercase(Locale.ROOT).removePrefix("www.")
            if (cleanDomain.isNotEmpty() && seen.add(cleanDomain)) {
                chips += LiveSourceChip(cleanDomain, raw)
                if (chips.size >= 3) return chips
            }
        }
        return chips
    }
}

object LiveWeatherQueryDetector {
    data class Detection(
        val cityQuery: String?,
        val asksTomorrow: Boolean,
    )

    private val triggers = listOf("天气", "天氣", "气温", "氣溫", "下雨", "温度", "溫度", "weather", "forecast", "temperature", "天気", "날씨")
    private val nonWeatherHints = listOf(
        "模型", "代码", "脚本", "api", "json", "参数", "temperature=", "llm", "写作", "诗", "作文",
        "发烧", "發燒", "体温", "體溫", "cpu", "gpu", "显卡", "顯卡", "沸点", "熔点", "水温", "烤箱",
        "空调设定", "空調設定", "色温",
    )

    private val knownCities: List<String> = listOf(
        "北京", "上海", "广州", "深圳", "杭州", "成都", "重庆", "武汉", "南京", "西安",
        "苏州", "天津", "长沙", "郑州", "青岛", "大连", "宁波", "厦门", "福州", "泉州",
        "漳州", "莆田", "龙岩", "三明", "南平", "宁德", "合肥", "昆明", "贵阳", "南宁",
        "海口", "三亚", "沈阳", "长春", "哈尔滨", "济南", "太原", "石家庄", "南昌", "兰州",
        "银川", "西宁", "拉萨", "乌鲁木齐", "呼和浩特", "无锡", "佛山", "东莞", "珠海", "中山",
        "惠州", "江门", "汕头", "湛江", "温州", "嘉兴", "绍兴", "金华", "台州", "湖州",
        "舟山", "常州", "南通", "徐州", "扬州", "镇江", "泰州", "盐城", "连云港", "烟台",
        "潍坊", "威海", "临沂", "淄博", "洛阳", "开封", "襄阳", "宜昌", "株洲", "岳阳",
        "张家界", "桂林", "柳州", "北海", "大理", "丽江", "西双版纳", "香格里拉", "九寨沟", "绵阳",
        "乐山", "宜宾", "保定", "唐山", "秦皇岛", "邯郸", "大同", "包头", "鞍山", "吉林",
        "大庆", "芜湖", "黄山", "赣州", "九江", "景德镇", "遵义", "咸阳", "宝鸡", "延安",
        "喀什", "吐鲁番", "香港", "澳门", "台北", "高雄", "台中", "台南", "新竹", "花莲",
        "东京", "東京", "大阪", "京都", "名古屋", "札幌", "福冈", "福岡", "横滨", "横浜", "冲绳", "沖縄",
        "首尔", "釜山", "济州", "新加坡", "曼谷", "清迈", "普吉", "吉隆坡", "雅加达", "巴厘岛", "马尼拉",
        "河内", "胡志明", "伦敦", "巴黎", "柏林", "慕尼黑", "罗马", "米兰", "马德里", "巴塞罗那",
        "阿姆斯特丹", "苏黎世", "维也纳", "布拉格", "莫斯科", "纽约", "洛杉矶", "旧金山", "西雅图", "芝加哥",
        "波士顿", "华盛顿", "迈阿密", "拉斯维加斯", "多伦多", "温哥华", "蒙特利尔", "悉尼", "墨尔本", "布里斯班",
        "奥克兰", "迪拜",
    )

    private val nonCityWords: Set<String> = setOf(
        "今天", "今日", "明天", "明日", "后天", "昨天", "现在", "目前", "这会儿", "最近", "未来", "本周", "周末",
        "上午", "下午", "晚上", "今晚", "明早", "白天", "夜间",
        "春天", "夏天", "秋天", "冬天", "春季", "夏季", "秋季", "冬季",
        "当前位置", "当前", "这里的", "这边的", "本地", "当地", "这里", "这边", "那里", "外面", "室外", "全国", "附近",
        "什么", "怎么", "怎样", "如何", "哪里", "哪个", "为什么", "一下", "一点",
        "天气", "天氣", "气温", "氣溫", "温度", "溫度", "下雨", "下雪", "刮风",
        "会下雨", "会下雪", "会刮风", "冷不冷", "热不热", "怎么样", "吗",
        "请问", "帮我", "给我", "告诉", "问的", "问的是", "查一下", "看看", "还给我",
    )

    private val englishCityRegex = Regex("""(?:in|for|at)\s+([A-Za-z][A-Za-z\s\-]{1,28})""", RegexOption.IGNORE_CASE)
    private val zhCityRegex = Regex("""([\u4E00-\u9FFF]{2,6})(?:市|区|县|州)?(?:今天|今日|明天|明日|后天|现在|目前|这会儿|下午|上午|晚上|最近)?(?:的)?(?:天气|天氣|气温|氣溫|温度|溫度|下雨|下雪)""")

    fun detect(rawPrompt: String): Detection? {
        val trimmed = LiveUtteranceSanitizer.stripInterruptPreamble(rawPrompt)
        if (trimmed.isEmpty() || trimmed.length > 56) return null
        val lower = trimmed.lowercase(Locale.ROOT)
        if (triggers.none { lower.contains(it) }) return null
        if (nonWeatherHints.any { lower.contains(it) }) return null
        val asksTomorrow = lower.contains("明天") || lower.contains("tomorrow") || lower.contains("明日") || lower.contains("내일")
        return Detection(extractCityName(trimmed), asksTomorrow)
    }

    private fun extractCityName(prompt: String): String? {
        var bestCity: String? = null
        var bestIdx = Int.MAX_VALUE
        for (city in knownCities) {
            val idx = prompt.indexOf(city)
            if (idx >= 0 && (idx < bestIdx || (idx == bestIdx && city.length > (bestCity?.length ?: 0)))) {
                bestIdx = idx
                bestCity = city
            }
        }
        if (bestCity != null) return bestCity

        englishCityRegex.find(prompt)?.let { match ->
            var city = match.groupValues[1].trim()
            for (suffix in listOf("today", "tomorrow", "now", "tonight", "this afternoon")) {
                if (city.lowercase(Locale.ROOT).endsWith(suffix)) {
                    city = city.dropLast(suffix.length).trim()
                }
            }
            if (city.length >= 2) return city
        }

        val leadingFillers = listOf(
            "今天我问的是", "我问的是", "问的是", "问的", "请问", "帮我查一下", "帮我看看", "帮我查", "帮我看",
            "查一下", "查查", "看看", "告诉我", "想知道", "给我查", "给我看", "还给我", "给我",
            "今天下午", "今天上午", "今天晚上", "今天", "今日", "明天", "明日", "后天", "现在", "目前",
            "中国", "中國", "一下", "一下下", "怎么", "为什么",
        )
        zhCityRegex.findAll(prompt).forEach { m ->
            var cand = m.groupValues[1]
            var changed = true
            while (changed) {
                changed = false
                for (filler in leadingFillers) {
                    if (cand.startsWith(filler) && cand.length > filler.length) {
                        cand = cand.removePrefix(filler)
                        changed = true
                    }
                }
            }
            if (cand.length in 2..6 && cand !in nonCityWords) return cand
        }

        var stripped = prompt
        val stripTokens = listOf(
            "请问", "帮我查一下", "帮我看看", "查一下", "查查", "看看", "告诉我", "想知道", "给我查", "给我看",
            "中国", "中國", "省", "市", "区", "縣", "县",
            "今天下午", "今天上午", "今天晚上", "今天", "今日", "明天", "明日", "后天", "现在", "目前", "这会儿", "下午", "上午", "晚上",
            "天气预报", "天氣預報", "天气怎么样", "天气如何", "的天气", "天气", "天氣", "气温", "氣溫", "温度", "溫度",
            "当前位置", "当前", "这里", "这边", "本地", "附近", "会下雨", "下雨", "会下雪", "下雪", "会刮风", "刮风", "冷不冷", "热不热",
            "怎么样", "如何", "吗", "呢", "啊", "吧", "的", "?", "？", "。", "，", ",", "!", "！",
        )
        for (tok in stripTokens) stripped = stripped.replace(tok, "")
        stripped = stripped.trim()
        return stripped.takeIf { it.length in 2..8 && it !in nonCityWords }
    }
}

object LiveWeatherService {
    private val json = Json { ignoreUnknownKeys = true }
    private val http = OkHttpClient.Builder()
        .connectTimeout(7, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build()

    @Serializable
    private data class GeoResponse(val results: List<Item>? = null) {
        @Serializable
        data class Item(
            val name: String,
            val admin1: String? = null,
            val country: String? = null,
            val latitude: Double,
            val longitude: Double,
        )
    }

    @Serializable
    private data class IpGeoResponse(
        val city: String? = null,
        val region: String? = null,
        val country: String? = null,
        val latitude: Double? = null,
        val longitude: Double? = null,
    )

    @Serializable
    private data class ForecastResponse(
        val timezone: String? = null,
        val utc_offset_seconds: Int? = null,
        val current: Current,
        val hourly: Hourly,
        val daily: Daily,
    ) {
        @Serializable
        data class Current(
            val time: String? = null,
            val temperature_2m: Double,
            val weather_code: Int,
            val wind_speed_10m: Double? = null,
            val is_day: Int? = null,
        )

        @Serializable
        data class Hourly(
            val time: List<String>,
            val temperature_2m: List<Double>,
            val precipitation_probability: List<Int>? = null,
            val weather_code: List<Int>,
            val wind_speed_10m: List<Double>? = null,
        )

        @Serializable
        data class Daily(
            val temperature_2m_max: List<Double>,
            val temperature_2m_min: List<Double>,
            val precipitation_probability_max: List<Int>? = null,
            val weather_code: List<Int>? = null,
        )
    }

    /** Polyphone Chinese cities & world city exonyms where Open-Meteo needs exact names. */
    private val canonicalEnglishOverrides: Map<String, String> = mapOf(
        "厦门" to "Xiamen", "重庆" to "Chongqing", "长沙" to "Changsha", "长春" to "Changchun",
        "东莞" to "Dongguan", "蚌埠" to "Bengbu", "六安" to "Lu'an", "丽水" to "Lishui",
        "北京" to "Beijing", "上海" to "Shanghai", "广州" to "Guangzhou", "深圳" to "Shenzhen",
        "杭州" to "Hangzhou", "成都" to "Chengdu", "武汉" to "Wuhan", "南京" to "Nanjing",
        "西安" to "Xi'an", "苏州" to "Suzhou", "天津" to "Tianjin", "福州" to "Fuzhou",
        "泉州" to "Quanzhou", "青岛" to "Qingdao", "大连" to "Dalian", "宁波" to "Ningbo",
        "哈尔滨" to "Harbin", "乌鲁木齐" to "Urumqi", "呼和浩特" to "Hohhot", "拉萨" to "Lhasa",
        "香港" to "Hong Kong", "澳门" to "Macau", "台北" to "Taipei", "高雄" to "Kaohsiung",
        "台中" to "Taichung", "台南" to "Tainan", "新竹" to "Hsinchu", "花莲" to "Hualien",
        "东京" to "Tokyo", "東京" to "Tokyo", "大阪" to "Osaka", "京都" to "Kyoto",
        "名古屋" to "Nagoya", "札幌" to "Sapporo", "福冈" to "Fukuoka", "福岡" to "Fukuoka",
        "横滨" to "Yokohama", "横浜" to "Yokohama", "冲绳" to "Naha", "沖縄" to "Naha",
        "首尔" to "Seoul", "釜山" to "Busan", "济州" to "Jeju", "新加坡" to "Singapore",
        "曼谷" to "Bangkok", "清迈" to "Chiang Mai", "普吉" to "Phuket", "吉隆坡" to "Kuala Lumpur",
        "雅加达" to "Jakarta", "巴厘岛" to "Denpasar", "马尼拉" to "Manila", "河内" to "Hanoi",
        "胡志明" to "Ho Chi Minh City", "伦敦" to "London", "巴黎" to "Paris", "柏林" to "Berlin",
        "慕尼黑" to "Munich", "罗马" to "Rome", "米兰" to "Milan", "马德里" to "Madrid",
        "巴塞罗那" to "Barcelona", "阿姆斯特丹" to "Amsterdam", "苏黎世" to "Zurich",
        "维也纳" to "Vienna", "布拉格" to "Prague", "莫斯科" to "Moscow", "纽约" to "New York",
        "洛杉矶" to "Los Angeles", "旧金山" to "San Francisco", "西雅图" to "Seattle",
        "芝加哥" to "Chicago", "波士顿" to "Boston", "华盛顿" to "Washington", "迈阿密" to "Miami",
        "拉斯维加斯" to "Las Vegas", "多伦多" to "Toronto", "温哥华" to "Vancouver",
        "蒙特利尔" to "Montreal", "悉尼" to "Sydney", "墨尔本" to "Melbourne",
        "布里斯班" to "Brisbane", "奥克兰" to "Auckland", "迪拜" to "Dubai",
    )

    fun geocodingCandidates(rawCity: String): List<String> {
        val trimmed = rawCity.trim()
        if (trimmed.isEmpty()) return emptyList()
        val out = mutableListOf<String>()
        fun push(value: String) {
            val clean = value.trim()
            if (clean.isNotEmpty() && out.none { it.equals(clean, ignoreCase = true) }) {
                out += clean
            }
        }
        val hasHan = trimmed.any { it.code in 0x4E00..0x9FFF }
        if (hasHan) {
            val bare = if (trimmed.endsWith("市") && trimmed.length > 2) trimmed.dropLast(1) else trimmed
            val hasAdminSuffix = listOf("市", "县", "区", "州", "盟", "省", "岛", "港", "澳").any { trimmed.endsWith(it) }
            val override = canonicalEnglishOverrides[bare]
            if (override != null) {
                if (!hasAdminSuffix) push("${trimmed}市")
                push(override)
                push(trimmed)
                return out
            }
            if (!hasAdminSuffix) push("${trimmed}市")
            push(trimmed)
        } else {
            push(trimmed)
        }
        return out
    }

    data class DeviceLocationHint(
        val latitude: Double,
        val longitude: Double,
        val city: String,
        val region: String,
        val country: String? = null,
        val district: String? = null,
        val street: String? = null,
    )

    suspend fun fetchForDevice(
        context: android.content.Context, city: String?, tomorrow: Boolean, language: LiveDetectedLanguage,
        approvedPrivacy: LocationPrivacyLevel,
    ): LiveWeatherCardSnapshot? {
        val store = NativeCapabilitySettingsStore(context)
        val settings = store.load()
        if (!settings.locationAndWeather) return null
        if (!city.isNullOrBlank()) return fetchWeather(city, tomorrow, language)
        if (!settings.allowsDeviceLocation || settings.locationPrivacy != approvedPrivacy) return null
        val hint = AndroidLivePlaceService.resolveCurrentDeviceLocationHint(context, language, approvedPrivacy) ?: return null
        if (settings.effectiveLocationPrivacy != store.load().effectiveLocationPrivacy) return null
        val deviceCity = if (settings.locationPrivacy == LocationPrivacyLevel.CITY) {
            hint.city.ifBlank { return null }
        } else null
        return fetchWeather(deviceCity, tomorrow, language, hint) {
            AndroidLivePlaceService.locationStillAllowed(context, store, approvedPrivacy)
        }
    }

    internal fun deviceWeatherClient(allowDeviceLocation: () -> Boolean) =
        http.newBuilder().retryOnConnectionFailure(false).addNetworkInterceptor { chain ->
            if (!allowDeviceLocation()) throw java.io.IOException("定位授权已变更")
            chain.proceed(chain.request())
        }.build()

    suspend fun fetchWeather(
        cityQuery: String?,
        asksTomorrow: Boolean = false,
        language: LiveDetectedLanguage = LiveDetectedLanguage.ZH,
        deviceLocation: DeviceLocationHint? = null,
        allowDeviceLocation: () -> Boolean = { false },
    ): LiveWeatherCardSnapshot? = withContext(Dispatchers.IO) {
        val client = if (deviceLocation == null) http else deviceWeatherClient(allowDeviceLocation)
        val coords = resolveCoordinates(cityQuery, language, deviceLocation, client) ?: return@withContext null
        val url = "https://api.open-meteo.com/v1/forecast".toHttpUrl().newBuilder()
            .addQueryParameter("latitude", String.format(Locale.US, "%.4f", coords.lat))
            .addQueryParameter("longitude", String.format(Locale.US, "%.4f", coords.lon))
            .addQueryParameter("current", "temperature_2m,weather_code,wind_speed_10m,is_day")
            .addQueryParameter("hourly", "temperature_2m,precipitation_probability,weather_code,wind_speed_10m")
            .addQueryParameter("daily", "temperature_2m_max,temperature_2m_min,precipitation_probability_max,weather_code")
            .addQueryParameter("timezone", "auto")
            .addQueryParameter("forecast_days", "2")
            .build()

        val forecast = runCatching {
            client.newCall(Request.Builder().url(url).get().build()).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val body = resp.body?.string().orEmpty()
                json.decodeFromString<ForecastResponse>(body)
            }
        }.getOrNull() ?: return@withContext null

        val dayIdx = if (asksTomorrow && forecast.daily.temperature_2m_max.size > 1) 1 else 0
        val highTemp = (forecast.daily.temperature_2m_max.getOrNull(dayIdx) ?: forecast.current.temperature_2m).roundToInt()
        val lowTemp = (forecast.daily.temperature_2m_min.getOrNull(dayIdx) ?: forecast.current.temperature_2m).roundToInt()
        val precipMax = forecast.daily.precipitation_probability_max?.getOrNull(dayIdx) ?: 0
        val effectiveWmo = if (asksTomorrow) {
            forecast.daily.weather_code?.getOrNull(dayIdx) ?: forecast.current.weather_code
        } else {
            forecast.current.weather_code
        }
        val isDay = if (asksTomorrow) true else (forecast.current.is_day ?: 1) == 1
        val (condText, condIcon) = describeWmo(effectiveWmo, isDay, language)

        val startHourOffset = if (asksTomorrow) 24 + 8 else currentCityHourIndex(forecast.current.time, forecast.hourly.time)
        val slots = mutableListOf<LiveWeatherHourlySlot>()
        for (offset in 0 until 7) {
            val idx = startHourOffset + offset
            if (idx >= forecast.hourly.time.size || idx >= forecast.hourly.temperature_2m.size || idx >= forecast.hourly.weather_code.size) break
            val iso = forecast.hourly.time[idx]
            val hourInt = parseHour(iso)
            val hourLabel = when (language) {
                LiveDetectedLanguage.ZH -> "${hourInt}时"
                LiveDetectedLanguage.JA -> "${hourInt}時"
                LiveDetectedLanguage.KO -> "${hourInt}시"
                else -> "${hourInt}:00"
            }
            val slotIsDay = hourInt in 6..18
            val (_, slotIcon) = describeWmo(forecast.hourly.weather_code[idx], slotIsDay, language)
            slots += LiveWeatherHourlySlot(
                id = iso,
                hourLabel = hourLabel,
                tempC = forecast.hourly.temperature_2m[idx].roundToInt(),
                precipProbability = forecast.hourly.precipitation_probability?.getOrNull(idx) ?: 0,
                windKmh = (forecast.hourly.wind_speed_10m?.getOrNull(idx) ?: 0.0).roundToInt(),
                iconKind = slotIcon,
            )
        }

        val displayTemp = if (asksTomorrow) {
            slots.getOrNull(slots.size / 2)?.tempC ?: highTemp
        } else {
            forecast.current.temperature_2m.roundToInt()
        }
        val weekdayStr = formattedWeekday(asksTomorrow, language, forecast.timezone)
        val locHeader = if (coords.region.isEmpty()) "$weekdayStr · ${coords.city}" else "$weekdayStr · ${coords.region}，${coords.city}"
        val spoken = when (language) {
            LiveDetectedLanguage.ZH -> {
                if (asksTomorrow) {
                    "${coords.city}明天预计${condText}，最高${spokenZhTemp(highTemp)}，最低${spokenZhTemp(lowTemp)}，降水概率百分之${precipMax}。详细信息已经呈现在屏幕上了。"
                } else {
                    "${coords.city}今天${condText}，当前${spokenZhTemp(displayTemp)}，最高${spokenZhTemp(highTemp)}，最低${spokenZhTemp(lowTemp)}，降水概率百分之${precipMax}。详细信息已经呈现在屏幕上了。"
                }
            }
            LiveDetectedLanguage.JA -> {
                if (asksTomorrow) {
                    "${coords.city}の明日の天気は${condText}の予報です。最高${highTemp}度、最低${lowTemp}度、降水確率は${precipMax}パーセントです。"
                } else {
                    "${coords.city}の今日の天気は${condText}です。現在の気温は${displayTemp}度、最高${highTemp}度、最低${lowTemp}度、降水確率は${precipMax}パーセントです。"
                }
            }
            LiveDetectedLanguage.KO -> {
                if (asksTomorrow) {
                    "${coords.city}의 내일 날씨는 ${condText} 예상이며, 최고 ${highTemp}도, 최저 ${lowTemp}도입니다."
                } else {
                    "${coords.city}의 오늘 날씨는 ${condText}이며, 현재 ${displayTemp}도, 최고 ${highTemp}도, 최저 ${lowTemp}도입니다."
                }
            }
            else -> {
                if (asksTomorrow) {
                    "Tomorrow in ${coords.city}, expect ${condText.lowercase(Locale.US)} with a high of $highTemp and a low of $lowTemp. Full details are on your screen."
                } else {
                    "In ${coords.city} today, it's ${condText.lowercase(Locale.US)} at $displayTemp degrees, with a high of $highTemp and a low of $lowTemp. Full details are on your screen."
                }
            }
        }

        LiveWeatherCardSnapshot(
            locationHeader = locHeader,
            cityDisplayName = coords.city,
            currentTempC = displayTemp,
            highTempC = highTemp,
            lowTempC = lowTemp,
            precipProbability = precipMax,
            conditionText = condText,
            iconKind = condIcon,
            hourlySlots = slots,
            spokenSummary = spoken,
            languageCode = language.bcp47.substringBefore('-').lowercase(Locale.ROOT),
        )
    }

    private data class ResolvedCoords(val city: String, val region: String, val lat: Double, val lon: Double)

    private fun resolveCoordinates(
        cityQuery: String?,
        language: LiveDetectedLanguage,
        deviceLocation: DeviceLocationHint?,
        client: OkHttpClient,
    ): ResolvedCoords? {
        val geoLang = when (language) {
            LiveDetectedLanguage.ZH -> "zh"
            LiveDetectedLanguage.JA -> "ja"
            LiveDetectedLanguage.KO -> "ko"
            LiveDetectedLanguage.ES -> "es"
            LiveDetectedLanguage.FR -> "fr"
            LiveDetectedLanguage.EN -> "en"
        }
        if (!cityQuery.isNullOrBlank()) {
            for (candidate in geocodingCandidates(cityQuery)) {
                val url = "https://geocoding-api.open-meteo.com/v1/search".toHttpUrl().newBuilder()
                    .addQueryParameter("name", candidate)
                    .addQueryParameter("count", "3")
                    .addQueryParameter("language", geoLang)
                    .addQueryParameter("format", "json")
                    .build()
                val first = runCatching {
                    client.newCall(Request.Builder().url(url).get().build()).execute().use { resp ->
                        if (!resp.isSuccessful) return@use null
                        json.decodeFromString<GeoResponse>(resp.body?.string().orEmpty()).results?.firstOrNull()
                    }
                }.getOrNull()
                if (first != null) {
                    val region = listOfNotNull(first.country, first.admin1)
                        .filter { it.isNotBlank() && it != first.name }
                        .joinToString(" ")
                    return ResolvedCoords(first.name, region, first.latitude, first.longitude)
                }
            }
            // NEVER fall back to VPN/proxy IP when the user explicitly asked for a named city!
            return null
        }

        // Priority 1: Real device GPS coordinates + reverse-geocoded city (immune to VPN/proxy IP mislocation!)
        if (deviceLocation != null) {
            val fallbackCity = when (language) {
                LiveDetectedLanguage.ZH -> "当前位置"
                LiveDetectedLanguage.JA -> "現在地"
                LiveDetectedLanguage.KO -> "현재 위치"
                else -> "Current Location"
            }
            val city = deviceLocation.city.trim().ifEmpty { fallbackCity }
            return ResolvedCoords(city, deviceLocation.region.trim(), deviceLocation.latitude, deviceLocation.longitude)
        }

        val ip = runCatching {
            http.newCall(Request.Builder().url("https://ipwho.is/").get().build()).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                json.decodeFromString<IpGeoResponse>(resp.body?.string().orEmpty())
            }
        }.getOrNull() ?: return null
        val lat = ip.latitude ?: return null
        val lon = ip.longitude ?: return null
        val city = ip.city?.takeIf { it.isNotBlank() } ?: if (language == LiveDetectedLanguage.ZH) "当前位置" else "Current Location"
        val region = listOfNotNull(ip.country, ip.region).filter { it.isNotBlank() && it != city }.joinToString(" ")
        return ResolvedCoords(city, region, lat, lon)
    }

    private fun spokenZhTemp(c: Int): String = if (c < 0) "零下${abs(c)}度" else "${c}度"

    private fun currentCityHourIndex(currentTime: String?, times: List<String>): Int {
        if (!currentTime.isNullOrBlank() && currentTime.length >= 13) {
            val prefix = currentTime.take(13)
            val idx = times.indexOfFirst { it.startsWith(prefix) }
            if (idx >= 0) return idx
        }
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        return hour.coerceIn(0, (times.size - 1).coerceAtLeast(0))
    }

    private fun parseHour(iso: String): Int =
        iso.substringAfter('T', "").take(2).toIntOrNull() ?: 0

    private fun formattedWeekday(
        asksTomorrow: Boolean,
        language: LiveDetectedLanguage,
        cityTimeZoneId: String? = null,
    ): String {
        val tz = cityTimeZoneId?.takeIf { it.isNotBlank() }?.let { java.util.TimeZone.getTimeZone(it) }
            ?: java.util.TimeZone.getDefault()
        val cal = Calendar.getInstance(tz).apply {
            if (asksTomorrow) add(Calendar.DAY_OF_YEAR, 1)
        }
        return SimpleDateFormat("EEEE", language.ttsLocale).apply { timeZone = tz }.format(cal.time)
    }

    private fun describeWmo(code: Int, isDay: Boolean, language: LiveDetectedLanguage): Pair<String, WeatherIconKind> {
        val isZh = language == LiveDetectedLanguage.ZH
        val isJa = language == LiveDetectedLanguage.JA
        val isKo = language == LiveDetectedLanguage.KO
        return when (code) {
            0 -> (if (isZh) "晴朗" else if (isJa) "晴れ" else if (isKo) "맑음" else "Clear") to
                (if (isDay) WeatherIconKind.SUN else WeatherIconKind.MOON)
            1, 2 -> (if (isZh) "晴间多云" else if (isJa) "晴れ時々曇り" else if (isKo) "구름 조금" else "Partly Cloudy") to
                (if (isDay) WeatherIconKind.PARTLY_CLOUDY_DAY else WeatherIconKind.PARTLY_CLOUDY_NIGHT)
            3 -> (if (isZh) "多云" else if (isJa) "曇り" else if (isKo) "흐림" else "Cloudy") to WeatherIconKind.CLOUD
            45, 48 -> (if (isZh) "有雾" else if (isJa) "霧" else if (isKo) "안개" else "Foggy") to WeatherIconKind.FOG
            51, 53, 55, 56, 57 -> (if (isZh) "细雨" else if (isJa) "霧雨" else if (isKo) "이슬비" else "Drizzle") to WeatherIconKind.DRIZZLE
            61, 63, 65, 66, 67, 80, 81, 82 -> (if (isZh) "降雨" else if (isJa) "雨" else if (isKo) "비" else "Rain") to WeatherIconKind.RAIN
            71, 73, 75, 77, 85, 86 -> (if (isZh) "降雪" else if (isJa) "雪" else if (isKo) "눈" else "Snow") to WeatherIconKind.SNOW
            95, 96, 99 -> (if (isZh) "雷阵雨" else if (isJa) "雷雨" else if (isKo) "뇌우" else "Thunderstorm") to WeatherIconKind.THUNDER
            else -> (if (isZh) "多云" else if (isJa) "曇り" else if (isKo) "흐림" else "Cloudy") to
                (if (isDay) WeatherIconKind.PARTLY_CLOUDY_DAY else WeatherIconKind.PARTLY_CLOUDY_NIGHT)
        }
    }
}
