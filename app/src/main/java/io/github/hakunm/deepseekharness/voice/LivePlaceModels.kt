package io.github.hakunm.deepseekharness.voice

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.location.Geocoder
import io.github.hakunm.deepseekharness.local.NativeCapabilitySettingsStore
import io.github.hakunm.deepseekharness.local.LocationPrivacyLevel
import android.location.Location
import android.location.LocationManager
import android.net.Uri
import android.os.CancellationSignal
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import io.github.hakunm.deepseekharness.local.LocalChatClient
import io.github.hakunm.deepseekharness.local.LocalMessage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Strips leading conversational barge-in / interrupt preambles ("好了不要说了", "等一下", "stop talking")
 * so a user who interrupts AI and immediately asks a new question ("好了不要说了附近的奶茶店在哪")
 * is routed cleanly instead of treating the interrupt phrase as a city or store name.
 */
object LiveUtteranceSanitizer {
    private val leadingPreambles = listOf(
        "好了不要说了", "好了别说了", "好了不用说了", "好了停一下", "好了等一下", "好了打住", "好了停",
        "行了不要说了", "行了别说了", "行了不用说了", "算了不要说了", "算了别说了", "算了不用说了",
        "够了不要说了", "够了别说了", "先不要说了", "先别说了", "先停一下", "先等一下", "先等等",
        "不要再说了", "别再说了", "不要说了", "不用说了", "别说了", "停一下", "停下来", "等一下", "等等", "打住", "闭嘴",
        "好了", "行了", "算了", "够了", "停", "喂",
        "okay stop talking", "ok stop talking", "stop talking", "never mind", "nevermind", "hold on",
        "wait a second", "wait a minute", "wait", "stop", "be quiet", "quiet",
        "もういいから", "もういいよ", "もういい", "ちょっと待って", "待って", "止めて", "やめて",
    ).sortedByDescending { it.length }

    private val trimChars = charArrayOf(' ', '\t', '\n', '\r', '，', ',', '。', '！', '!', '、', '；', ';', '：', ':', '.', '?', '？')

    private fun hasBoundary(prefix: String, next: Char): Boolean = when (prefix) {
        "stop", "quiet" -> next in trimChars && !next.isWhitespace()
        "停", "喂" -> next in trimChars || next.isWhitespace()
        else -> !prefix.first().isLowerCase() || next in trimChars || next.isWhitespace()
    }

    fun recognizedInput(raw: String, interrupted: Boolean): String {
        val text = raw.trim()
        val stop = leadingPreambles.firstOrNull {
            text.startsWith(it, ignoreCase = true) && text.length > it.length && hasBoundary(it, text[it.length]) &&
                LiveVoiceBargeInFilter.isPureStopCommand(it)
        }
        if (stop != null) {
            val question = text.drop(stop.length).trimStart { it in trimChars || it.isWhitespace() }
            if (question.any { it.isLetterOrDigit() }) return question
        }
        return if (interrupted) stripInterruptPreamble(text) else text
    }

    fun stripInterruptPreamble(raw: String): String {
        var s = raw.trim()
        if (s.isEmpty()) return ""
        var changed = true
        while (changed) {
            changed = false
            val lower = s.lowercase(Locale.ROOT)
            for (pre in leadingPreambles) {
                if (lower.startsWith(pre) && s.length > pre.length) {
                    if (pre == "wait" && lower.startsWith("wait for ")) continue
                    if (!hasBoundary(pre, s[pre.length])) continue
                    val next = s.substring(pre.length).trimStart { it in trimChars || it.isWhitespace() }
                    if (next.length >= 2) {
                        s = next
                        changed = true
                        break
                    }
                }
            }
        }
        return s
    }
}

/** Structured ChatGPT-parity place card item with multi-map navigation support. */
@kotlinx.serialization.Serializable
data class PlaceCardItem(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val address: String,
    val latitude: Double,
    val longitude: Double,
    val category: String = "",
    val summary: String = "",
    val subtitleHint: String? = null,
    val rating: Double? = null,
    val reviewCount: Int? = null,
    val sourceName: String? = null,
    val sourceUrl: String? = null,
    val thumbnailUrl: String? = null,
    val phoneNumber: String? = null,
    val distanceMeters: Double? = null,
    val isGCJ02: Boolean = false,
) {
    val formattedDistance: String?
        get() {
            val d = distanceMeters ?: return null
            if (d < 0 || d >= 500_000) return null
            return if (d < 1000) {
                "${((d / 10.0).roundToInt() * 10).coerceAtLeast(10)}m"
            } else {
                String.format(Locale.US, "%.1fkm", d / 1000.0)
            }
        }

    val sourceDomainLabel: String?
        get() {
            sourceName?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
            val raw = sourceUrl ?: return null
            val host = runCatching { raw.toHttpUrl().host.lowercase(Locale.ROOT) }.getOrNull() ?: return null
            return host.removePrefix("www.")
        }
}

enum class AndroidMapAppKind(
    val displayNameZh: String,
    val packageName: String?,
) {
    AMAP("高德地图", "com.autonavi.minimap"),
    BAIDU("百度地图", "com.baidu.BaiduMap"),
    TENCENT("腾讯地图", "com.tencent.map"),
    GOOGLE("Google 地图", "com.google.android.apps.maps"),
    SYSTEM_GEO("系统地图", null),
}

/** Pure zero-offset WGS-84 / GCJ-02 converter + Android map deep-link URI builder. */
object MapNavigationUriBuilder {
    private const val EARTH_A = 6378245.0
    private const val EARTH_EE = 0.00669342162296594323

    fun isLikelyMainlandChina(latitude: Double, longitude: Double): Boolean {
        if (latitude !in 18.15..53.55 || longitude !in 73.50..135.10) return false
        // Exclude Taiwan
        if (latitude in 21.8..25.4 && longitude in 119.9..122.1) return false
        // Exclude Hong Kong (tight northern bound 22.50 keeps Shenzhen Futian 22.54°N in mainland)
        if (latitude in 22.13..22.50 && longitude in 113.83..114.44) return false
        // Exclude Macau
        if (latitude in 22.10..22.22 && longitude in 113.52..113.60) return false
        // Exclude South Korea / southern Korean Peninsula
        if (latitude in 33.0..38.8 && longitude in 124.5..131.0) return false
        // Exclude Okinawa / Ryukyu Islands
        if (latitude in 24.0..28.5 && longitude in 122.5..131.5) return false
        // Exclude Japan (Honshu/Kyushu/Shikoku/Hokkaido south of Heilongjiang border)
        if (longitude > 128.0 && latitude < 42.5) return false
        return true
    }

    fun wgs84ToGCJ02(latitude: Double, longitude: Double): Pair<Double, Double> {
        if (!isLikelyMainlandChina(latitude, longitude)) return latitude to longitude
        val (dLat, dLon) = delta(latitude, longitude)
        return (latitude + dLat) to (longitude + dLon)
    }

    fun gcj02ToWGS84(latitude: Double, longitude: Double): Pair<Double, Double> {
        if (!isLikelyMainlandChina(latitude, longitude)) return latitude to longitude
        val (dLat, dLon) = delta(latitude, longitude)
        return (latitude - dLat) to (longitude - dLon)
    }

    fun haversineMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6_371_000.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2).pow(2) + cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).pow(2)
        return 2 * r * atan2(sqrt(a), sqrt(1 - a))
    }

    private fun delta(lat: Double, lon: Double): Pair<Double, Double> {
        var dLat = transformLat(lon - 105.0, lat - 35.0)
        var dLon = transformLon(lon - 105.0, lat - 35.0)
        val radLat = lat / 180.0 * PI
        var magic = sin(radLat)
        magic = 1.0 - EARTH_EE * magic * magic
        val sqrtMagic = sqrt(magic)
        dLat = (dLat * 180.0) / ((EARTH_A * (1.0 - EARTH_EE)) / (magic * sqrtMagic) * PI)
        dLon = (dLon * 180.0) / (EARTH_A / sqrtMagic * cos(radLat) * PI)
        return dLat to dLon
    }

    private fun transformLat(x: Double, y: Double): Double {
        var ret = -100.0 + 2.0 * x + 3.0 * y + 0.2 * y * y + 0.1 * x * y + 0.2 * sqrt(abs(x))
        ret += (20.0 * sin(6.0 * x * PI) + 20.0 * sin(2.0 * x * PI)) * 2.0 / 3.0
        ret += (20.0 * sin(y * PI) + 40.0 * sin(y / 3.0 * PI)) * 2.0 / 3.0
        ret += (160.0 * sin(y / 12.0 * PI) + 320.0 * sin(y * PI / 30.0)) * 2.0 / 3.0
        return ret
    }

    private fun transformLon(x: Double, y: Double): Double {
        var ret = 300.0 + x + 2.0 * y + 0.1 * x * x + 0.1 * x * y + 0.1 * sqrt(abs(x))
        ret += (20.0 * sin(6.0 * x * PI) + 20.0 * sin(2.0 * x * PI)) * 2.0 / 3.0
        ret += (20.0 * sin(x * PI) + 40.0 * sin(x / 3.0 * PI)) * 2.0 / 3.0
        ret += (150.0 * sin(x / 12.0 * PI) + 300.0 * sin(x / 30.0 * PI)) * 2.0 / 3.0
        return ret
    }

    private fun encodeUriPart(value: String): String =
        URLEncoder.encode(value, "UTF-8")
            .replace("+", "%20")
            .replace("(", "%28")
            .replace(")", "%29")

    fun buildUriString(place: PlaceCardItem, app: AndroidMapAppKind): String {
        val encName = encodeUriPart(place.name)
        val encAddr = encodeUriPart(place.address)
        val (gLat, gLon) = if (place.isGCJ02) place.latitude to place.longitude else wgs84ToGCJ02(place.latitude, place.longitude)
        val (wLat, wLon) = if (place.isGCJ02) gcj02ToWGS84(place.latitude, place.longitude) else place.latitude to place.longitude
        val gLatStr = String.format(Locale.US, "%.6f", gLat)
        val gLonStr = String.format(Locale.US, "%.6f", gLon)
        val wLatStr = String.format(Locale.US, "%.6f", wLat)
        val wLonStr = String.format(Locale.US, "%.6f", wLon)

        return when (app) {
            AndroidMapAppKind.AMAP ->
                "androidamap://viewMap?sourceApplication=DSHarnessGo&poiname=$encName&lat=$gLatStr&lon=$gLonStr&dev=0"
            AndroidMapAppKind.BAIDU -> {
                val coordType = if (isLikelyMainlandChina(gLat, gLon)) "gcj02" else "wgs84"
                "baidumap://map/marker?location=$gLatStr,$gLonStr&title=$encName&content=$encAddr&coord_type=$coordType&src=io.github.hakunm.deepseekharness"
            }
            AndroidMapAppKind.TENCENT ->
                "qqmap://map/marker?marker=coord:$gLatStr,$gLonStr;title:$encName;addr:$encAddr&referer=DSHarnessGo"
            AndroidMapAppKind.GOOGLE ->
                "geo:$wLatStr,$wLonStr?q=$wLatStr,$wLonStr($encName)"
            AndroidMapAppKind.SYSTEM_GEO ->
                "geo:$wLatStr,$wLonStr?q=$wLatStr,$wLonStr($encName)"
        }
    }

    fun availableApps(context: Context): List<AndroidMapAppKind> {
        val pm = context.packageManager
        val list = mutableListOf<AndroidMapAppKind>()
        for (app in AndroidMapAppKind.entries) {
            val pkg = app.packageName
            if (pkg == null) {
                list += app
            } else {
                val installed = runCatching { pm.getPackageInfo(pkg, 0) }.isSuccess
                if (installed) list += app
            }
        }
        return list
    }

    fun openInMapApp(context: Context, place: PlaceCardItem, app: AndroidMapAppKind): Boolean {
        val uri = Uri.parse(buildUriString(place, app))
        val intent = Intent(Intent.ACTION_VIEW, uri).apply {
            app.packageName?.let { setPackage(it) }
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (runCatching { context.startActivity(intent) }.isSuccess) return true
        // Graceful web fallback
        val (wLat, wLon) = if (place.isGCJ02) gcj02ToWGS84(place.latitude, place.longitude) else place.latitude to place.longitude
        val webUrl = if (isLikelyMainlandChina(wLat, wLon)) {
            val (gLat, gLon) = wgs84ToGCJ02(wLat, wLon)
            "https://uri.amap.com/marker?position=${String.format(Locale.US, "%.6f,%.6f", gLon, gLat)}&name=${URLEncoder.encode(place.name, "UTF-8")}"
        } else {
            "https://www.google.com/maps/search/?api=1&query=${String.format(Locale.US, "%.6f,%.6f", wLat, wLon)}"
        }
        return runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(webUrl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.isSuccess
    }
}

/** Detects natural-language food, nightlife, brand, and nearby attraction queries (full iOS parity). */
object LivePlaceQueryDetector {
    data class Detection(
        val locationQuery: String?,
        val searchKeyword: String,
        val categoryLabel: String,
        val isNearbyQuery: Boolean,
    )

    private data class IntentRule(
        val keywords: List<String>,
        val searchQuery: String,
        val categoryLabel: String,
    )

    private val intentRules = listOf(
        IntentRule(listOf("肯德基", "kfc"), "肯德基", "美食"),
        IntentRule(listOf("麦当劳", "金拱门", "mcdonald"), "麦当劳", "美食"),
        IntentRule(listOf("星巴克", "starbucks"), "星巴克", "咖啡"),
        IntentRule(listOf("瑞幸", "luckin"), "瑞幸咖啡", "咖啡"),
        IntentRule(listOf("霸王茶姬", "喜茶", "奈雪", "蜜雪冰城", "茶颜悦色", "一点点", "古茗", "沪上阿姨"), "奶茶", "甜品"),
        IntentRule(listOf("海底捞", "汉堡王", "必胜客", "萨莉亚", "塔斯汀", "华莱士", "吉野家", "味千"), "餐厅", "美食"),
        IntentRule(listOf("加油站", "充电桩", "gas station", "charging"), "加油站", "出行"),
        IntentRule(listOf("药店", "药房", "医院", "诊所", "pharmacy", "hospital"), "药店", "生活"),
        IntentRule(listOf("便利店", "超市", "711", "7-11", "全家", "罗森", "沃尔玛", "山姆", "盒马", "convenience store", "supermarket"), "超市", "购物"),
        IntentRule(listOf("地铁站", "公交站", "高铁站", "火车站", "停车场", "subway", "parking"), "地铁站", "出行"),
        IntentRule(listOf("银行", "atm", "bank"), "银行", "生活"),
        IntentRule(listOf("火锅", "麻辣烫", "串串", "hotpot", "hot pot"), "火锅", "美食"),
        IntentRule(listOf("烧烤", "烤肉", "烤串", "bbq", "yakiniku", "焼肉"), "烧烤", "美食"),
        IntentRule(listOf("日料", "寿司", "刺身", "居酒屋", "sushi", "izakaya"), "日料", "美食"),
        IntentRule(listOf("拉面", "面馆", "ramen", "ラーメン"), "拉面", "美食"),
        IntentRule(listOf("咖啡", "咖啡馆", "咖啡厅", "cafe", "coffee", "カフェ", "카페"), "咖啡", "咖啡"),
        IntentRule(listOf("奶茶", "甜品", "蛋糕", "面包", "dessert", "bakery", "スイーツ"), "奶茶", "甜品"),
        IntentRule(listOf("海鲜", "沙茶面", "小吃", "夜市", "宵夜", "夜宵", "大排档"), "美食", "美食"),
        IntentRule(listOf("酒吧", "清吧", "夜生活", "喝酒", "bar", "pub", "nightlife", "バー"), "酒吧", "夜生活"),
        IntentRule(listOf("ktv", "唱k", "卡拉ok", "karaoke", "カラオケ", "电玩", "游戏厅", "arcade"), "娱乐", "娱乐"),
        IntentRule(listOf("博物馆", "美术馆", "展览", "museum", "gallery", "美術館"), "博物馆", "景点"),
        IntentRule(listOf("公园", "海边", "沙滩", "爬山", "park", "beach"), "公园", "景点"),
        IntentRule(listOf("酒店", "民宿", "住宿", "hotel", "ホテル"), "酒店", "住宿"),
        IntentRule(listOf("商场", "逛街", "购物", "shopping", "mall", "ショッピング"), "商场", "购物"),
        IntentRule(
            listOf(
                "好吃的", "美食", "餐厅", "饭店", "馆子", "吃什么", "去哪吃", "哪里吃", "哪有吃", "吃饭", "聚餐", "早茶", "午饭", "晚饭",
                "restaurant", "food", "eat", "dining", "tasty",
                "美味しい", "おいしい", "グルメ", "レストラン", "食べ",
                "맛집", "음식점", "먹을",
            ),
            "餐厅",
            "美食",
        ),
        IntentRule(
            listOf(
                "好玩的", "好玩", "景点", "旅游", "逛逛", "去哪玩", "哪里玩", "哪有玩", "打卡", "游玩", "玩的地方", "约会",
                "things to do", "fun places", "attractions", "places to visit", "sightseeing", "hang out",
                "遊ぶ", "遊び", "観光", "スポット", "おすすめ",
                "놀거리", "갈만한", "명소",
            ),
            "景点",
            "游玩",
        ),
    )

    private val nonPlaceBlockers = listOf(
        "代码", "写一个", "写段", "算法", "函数", "报错", "bug", "swift", "python", "java", "json", "sql",
        "天气", "气温", "下雨", "翻译", "英语怎么说", "什么意思", "原理", "历史背景", "食谱", "怎么做", "做法", "教程",
        "游戏推荐", "手游", "switch", "ps5", "steam", "nsr", "黑帝斯", "丝之歌", "电影", "动漫", "小说", "电视剧",
        "调查", "调研", "这家公司", "什么公司", "公司背景", "企查查", "天眼查", "工商", "融资", "创始人", "官网",
        "财报", "股价", "新闻", "百科", "论文", "简历", "简介", "联网搜索", "网页搜索",
    )

    private val mapNegationCues = listOf(
        "不要调用地图", "别调用地图", "不要用地图", "不用地图", "别用地图", "不要地图", "别开地图",
        "别跳地图", "不要跳地图", "不要显示地图", "别显示地图", "不要地图卡片", "别出地图",
        "禁止地图", "禁用地图", "关闭地图", "不要搜地图", "不用高德", "别用高德", "只联网搜索", "仅联网搜索",
        "只搜网页", "只用网页搜索", "don't use map", "do not use map", "no map", "without map", "web search only",
    )

    /** Returns true when the user explicitly asks NOT to invoke map / place tools or requests web-search-only mode. */
    fun isMapToolExplicitlyDisallowed(rawPrompt: String): Boolean {
        val lower = rawPrompt.trim().lowercase(Locale.ROOT)
        if (lower.isEmpty()) return false
        return mapNegationCues.any { lower.contains(it) }
    }

    /**
     * Strict gate for exposing `search_places` in text chat mode so the model NEVER calls maps
     * during company research, general web queries, or whenever the user forbids map tools.
     */
    fun shouldEnablePlaceSearchTool(rawPrompt: String): Boolean {
        val trimmed = rawPrompt.trim()
        if (trimmed.isEmpty() || isMapToolExplicitlyDisallowed(trimmed)) return false
        if (detect(trimmed) != null) return true

        val lower = trimmed.lowercase(Locale.ROOT)
        val explicitMapNavCues = listOf(
            "地图", "导航", "怎么走", "路线", "高德", "百度地图", "腾讯地图", "苹果地图",
            "附近", "周边", "离我最近", "在哪儿", "在哪里", "具体地址", "门店地址",
            "directions", "navigate", "nearby", "nearest", "google maps", "apple maps",
        )
        if (explicitMapNavCues.none { lower.contains(it) }) return false
        val hardNonPlace = listOf("代码", "报错", "bug", "swift", "python", "json", "sql", "论文", "财报", "股价")
        return hardNonPlace.none { lower.contains(it) }
    }

    private val knownAreas = listOf(
        "新宿歌舞伎町", "歌舞伎町", "秋叶原", "秋葉原", "涩谷", "渋谷", "原宿", "银座", "銀座", "浅草", "淺草", "新宿", "池袋", "上野", "六本木", "道顿堀", "心斋桥", "心斎橋", "梅田", "难波", "難波",
        "中山路", "鼓浪屿", "曾厝垵", "沙坡尾", "八市", "太古里", "春熙路", "宽窄巷子", "解放碑", "洪崖洞", "观音桥", "三里屯", "国贸", "王府井", "南锣鼓巷", "后海", "中关村", "望京",
        "陆家嘴", "静安寺", "新天地", "外滩", "武康路", "田子坊", "徐家汇", "南京西路", "西湖", "湖滨", "河坊街", "夫子庙", "新街口", "大唐不夜城", "回民街", "五一广场", "橘子洲",
        "南山", "福田", "罗湖", "车公庙", "海岸城", "天河", "珠江新城", "北京路", "上下九", "永庆坊", "明洞", "弘大", "江南", "圣水洞", "梨泰院",
        "北京", "上海", "广州", "深圳", "杭州", "成都", "重庆", "武汉", "南京", "西安", "苏州", "天津", "长沙", "郑州", "青岛", "大连", "宁波", "厦门", "福州", "泉州",
        "合肥", "昆明", "贵阳", "南宁", "海口", "三亚", "沈阳", "长春", "哈尔滨", "济南", "太原", "石家庄", "南昌", "兰州", "拉萨", "乌鲁木齐", "无锡", "佛山", "东莞", "珠海",
        "温州", "嘉兴", "绍兴", "常州", "烟台", "威海", "大理", "丽江", "桂林", "张家界", "香港", "澳门", "台北", "高雄", "台中",
        "东京", "東京", "大阪", "京都", "名古屋", "札幌", "福冈", "福岡", "横滨", "横浜", "冲绳", "沖縄", "首尔", "釜山", "新加坡", "曼谷", "伦敦", "巴黎", "纽约", "洛杉矶", "旧金山", "悉尼",
        "shinjuku", "shibuya", "ginza", "akihabara", "asakusa", "tokyo", "osaka", "kyoto", "seoul", "xiamen", "shanghai", "beijing", "chengdu", "shenzhen", "hangzhou", "guangzhou", "new york", "london", "paris",
    )

    private val zhVenueRegexes = listOf(
        Regex("""(?:附近|周边|周围|离我最近|最近的|最近)(?:的|有没有|哪里有|哪儿有|哪有|哪家|有)?([A-Za-z0-9\u4E00-\u9FFF\-]{2,16}?)(?:在哪里|在哪儿|在哪|位置|地址|怎么走|有吗|吗|呢|$)"""),
        Regex("""(?:请问|帮我找一下|帮我找|帮我查一下|帮我查|找一下|查一下)?([A-Za-z0-9\u4E00-\u9FFF\-]{2,14}?)(?:在哪里|在哪儿|在哪|怎么走|地址是什么)$"""),
    )
    private val enVenueRegexes = listOf(
        Regex("""(?:where(?:'s| is)\s+(?:the\s+)?(?:nearest|closest)\s+|(?:nearest|closest)\s+)([A-Za-z0-9][A-Za-z0-9\s'&\-]{1,28})""", RegexOption.IGNORE_CASE),
        Regex("""^([A-Za-z0-9][A-Za-z0-9\s'&\-]{1,24})\s+(?:near me|nearby|around here)$""", RegexOption.IGNORE_CASE),
    )
    private val jaVenueRegex = Regex("""(?:近くの|周辺の|最寄りの)([^\s、。？?]{2,16}?)(?:はどこ|を教えて|ありますか|ある|$)""")
    private val zhLocRegex = Regex("""([\u4E00-\u9FFF]{2,6}?)(?:市|区|县|路|街|广场|商圈|地铁站|站)?(?:附近|周边|周围|一带|这边|有什么|哪里有|哪有|推荐|好吃|好玩)""")
    private val enLocRegex = Regex("""(?:in|around|near)\s+([A-Za-z][A-Za-z\s\-]{1,26})""", RegexOption.IGNORE_CASE)

    fun isKnownAreaName(name: String): Boolean {
        val low = name.trim().lowercase(Locale.ROOT)
        if (low.isEmpty()) return false
        return knownAreas.any { low.contains(it.lowercase(Locale.ROOT)) }
    }

    fun detect(rawPrompt: String): Detection? {
        if (isMapToolExplicitlyDisallowed(rawPrompt)) return null
        val trimmed = LiveUtteranceSanitizer.stripInterruptPreamble(rawPrompt)
        if (trimmed.isEmpty() || trimmed.length > 80) return null
        val lower = trimmed.lowercase(Locale.ROOT)
        if (nonPlaceBlockers.any { lower.contains(it) }) return null

        val explicitArea = extractLocationQuery(trimmed)

        extractSpecificVenueQuery(trimmed, explicitArea)?.let { specific ->
            val cat = intentRules.firstOrNull { rule ->
                rule.keywords.any { specific.lowercase(Locale.ROOT).contains(it) }
            }?.categoryLabel ?: "地点"
            return Detection(
                locationQuery = explicitArea,
                searchKeyword = specific,
                categoryLabel = cat,
                isNearbyQuery = explicitArea == null,
            )
        }

        val matchedRule = intentRules.firstOrNull { rule ->
            rule.keywords.any { lower.contains(it) }
        } ?: return null

        val spatialCues = listOf(
            "哪里", "哪儿", "哪有", "哪家", "几家", "附近", "周边", "周围", "这边", "这里", "最近", "在哪", "地址", "怎么走", "推荐", "去哪", "好玩", "好吃的", "店", "馆", "地方", "夜市", "打卡", "逛",
            "near", "nearest", "closest", "around", "where", "in ", "at ", "recommend", "best", "places", "spots",
            "近く", "周辺", "最寄り", "どこ", "で遊", "で食", "おすすめ", "場所", "店",
            "근처", "주변", "어디", "추천",
        )
        if (spatialCues.none { lower.contains(it) } && explicitArea == null) return null

        val exactBrandSet = setOf(
            "肯德基", "kfc", "麦当劳", "星巴克", "瑞幸", "海底捞", "霸王茶姬", "喜茶", "奈雪", "蜜雪冰城", "茶颜悦色", "一点点",
            "古茗", "沪上阿姨", "汉堡王", "必胜客", "萨莉亚", "塔斯汀", "华莱士", "吉野家", "味千", "711", "7-11", "全家",
            "罗森", "沃尔玛", "山姆", "盒马", "充电桩", "药店", "药房", "医院", "诊所", "地铁站", "公交站", "高铁站", "火车站", "停车场",
        )
        val exactBrand = matchedRule.keywords.firstOrNull { lower.contains(it) && it in exactBrandSet }
        return Detection(
            locationQuery = explicitArea,
            searchKeyword = exactBrand ?: matchedRule.searchQuery,
            categoryLabel = matchedRule.categoryLabel,
            isNearbyQuery = explicitArea == null,
        )
    }

    private fun extractSpecificVenueQuery(prompt: String, explicitArea: String?): String? {
        val trimmed = prompt.trim(' ', '\t', '\n', '\r', '？', '?', '。', '！', '!', '，', ',')
        val lower = trimmed.lowercase(Locale.ROOT)
        val genericBlockers = setOf(
            "好吃", "好吃的", "好玩", "好玩的", "什么", "什么好吃", "什么好玩", "有什么", "有什么好吃", "有什么好玩",
            "吃的", "玩的", "地方", "推荐", "去处", "美食", "景点", "餐厅", "哪里", "哪儿", "这边", "这里", "位置", "地址",
            "我", "我们", "你", "现在", "今天", "天气", "时间", "几点",
        )
        val pattern2Cues = listOf("附近", "周边", "周围", "最近", "店", "馆", "站", "场", "院", "行", "肯德基", "麦当劳", "星巴克", "瑞幸", "海底捞", "全家", "罗森", "超市", "医院", "药店", "银行", "kfc", "starbucks")
        zhVenueRegexes.forEachIndexed { idx, re ->
            if (idx == 1 && pattern2Cues.none { lower.contains(it) } && explicitArea == null) return@forEachIndexed
            val match = re.find(trimmed) ?: return@forEachIndexed
            var venue = match.groupValues[1].trim()
            if (explicitArea != null && venue.startsWith(explicitArea) && venue.length > explicitArea.length) {
                venue = venue.removePrefix(explicitArea)
            }
            for (pfx in listOf("的", "有", "一家", "个", "家", "最近", "附近")) {
                if (venue.startsWith(pfx) && venue.length > pfx.length) venue = venue.removePrefix(pfx)
            }
            if (venue.length >= 2 &&
                venue !in genericBlockers &&
                !venue.contains("什么") &&
                !venue.contains("好吃") &&
                !venue.contains("好玩") &&
                !venue.contains("哪里") &&
                !venue.contains("哪儿") &&
                !venue.equals(explicitArea, ignoreCase = true)
            ) {
                return venue
            }
        }

        val enGeneric = setOf("food", "restaurant", "restaurants", "places", "place", "things to do", "fun", "good food", "best food", "eat", "dining", "cafe", "coffee")
        for (re in enVenueRegexes) {
            val m = re.find(trimmed) ?: continue
            var venue = m.groupValues[1].trim()
            for (tail in listOf("near me", "nearby", "around here")) {
                if (venue.lowercase(Locale.ROOT).endsWith(tail)) {
                    venue = venue.dropLast(tail.length).trim()
                }
            }
            if (venue.length >= 2 && venue.lowercase(Locale.ROOT) !in enGeneric) return venue
        }

        jaVenueRegex.find(trimmed)?.let { m ->
            val venue = m.groupValues[1].trim()
            if (venue.length >= 2 && venue !in setOf("レストラン", "お店", "店", "美味しい店", "遊び場")) return venue
        }
        return null
    }

    private fun extractLocationQuery(prompt: String): String? {
        val lower = prompt.lowercase(Locale.ROOT)
        val sortedAreas = knownAreas.sortedByDescending { it.length }
        val matchedSpans = mutableListOf<Pair<IntRange, String>>()
        for (area in sortedAreas) {
            val idx = lower.indexOf(area.lowercase(Locale.ROOT))
            if (idx >= 0) {
                val range = idx until (idx + area.length)
                if (matchedSpans.none { (r, _) -> r.first <= range.last && range.first <= r.last }) {
                    matchedSpans += range to prompt.substring(range.first, range.last + 1)
                }
                if (matchedSpans.size >= 2) break
            }
        }
        if (matchedSpans.isNotEmpty()) {
            val ordered = matchedSpans.sortedBy { it.first.first }
            if (ordered.size == 1) return ordered[0].second
            val pieces = ordered.map { it.second }
            val allAscii = pieces.all { p -> p.all { it.code < 128 } }
            return pieces.joinToString(if (allAscii) " " else "")
        }

        val blockedSubstrings = listOf(
            "附近", "周边", "周围", "这边", "这里", "哪里", "哪儿", "什么", "怎么", "有没有",
            "今天", "今晚", "明天", "现在", "晚上", "周末", "请问", "推荐", "我们",
            "好了", "行了", "算了", "够了", "不要", "不用", "别说", "停", "等等", "打住",
        )
        val blockedChars = setOf(
            '了', '不', '别', '要', '说', '吧', '呢', '吗', '啊', '的', '我', '你', '他', '她',
            '给', '帮', '想', '找', '行', '算', '停', '等', '问', '请', '再', '又', '也', '还', '就', '都', '吃', '喝', '玩',
        )
        zhLocRegex.findAll(prompt).forEach { m ->
            var cand = m.groupValues[1]
            for (pfx in listOf("请问", "帮我查一下", "帮我看看", "帮我找", "帮我", "给我推荐", "给我", "看看", "查一下", "现在", "今晚", "今天", "晚上", "去", "在")) {
                if (cand.startsWith(pfx) && cand.length > pfx.length) cand = cand.removePrefix(pfx)
            }
            val blocked = blockedSubstrings.any { cand.contains(it) } || cand.any { it in blockedChars }
            if (cand.length in 2..6 && !blocked) return cand
        }

        enLocRegex.find(prompt)?.let { m ->
            var place = m.groupValues[1].trim()
            for (stop in listOf("tonight", "today", "now", "please", "right now")) {
                if (place.lowercase(Locale.ROOT).endsWith(stop)) place = place.dropLast(stop.length).trim()
            }
            val pLow = place.lowercase(Locale.ROOT)
            if (place.length >= 2 && pLow !in setOf("me", "here", "my location")) return place
        }
        return null
    }
}

data class LivePlaceSearchResult(
    val introText: String,
    val spokenSummary: String,
    val places: List<PlaceCardItem>,
)

/**
 * Android Zero-API-Key Real POI Search + GPS Location + Flash LLM Localized Enrichment + Direct Map-Tile Thumbnail Loader.
 * Mirrors iOS `LivePlaceSearchService`:
 * - 指定区域不读 GPS，设备定位仅按用户允许的精度检索。
 * - Applies >150 km GPS geo-sanity guard against bogus ASR area names
 * - Enriches top 4 places with the user's Flash model in the locked target language (script-validated)
 * - Unifies `introText == spokenSummary` naturally naming the #1 closest venue (zero end-of-speech text snap!)
 * - Loads place thumbnails via Wikipedia -> AutoNavi/OSM direct retina street-map tile + red pin -> offline vector map card
 */
object AndroidLivePlaceService {
    private val json = Json { ignoreUnknownKeys = true }
    private const val MAX_THUMBNAIL_BYTES = 5 * 1024 * 1024
    private const val MAX_THUMBNAIL_DIM_PX = 640
    private val http = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(7, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()
    private val thumbnailCacheLock = Any()
    private val thumbnailCache = object : android.util.LruCache<String, Bitmap>(8 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = maxOf(1024, value.allocationByteCount)
    }

    fun hasLocationPermission(context: Context, privacy: LocationPrivacyLevel): Boolean =
        privacy != LocationPrivacyLevel.OFF &&
            (ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                (privacy == LocationPrivacyLevel.CITY &&
                    ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED))

    internal fun locationStillAllowed(
        context: Context,
        store: NativeCapabilitySettingsStore,
        approvedPrivacy: LocationPrivacyLevel,
    ) = store.load().effectiveLocationPrivacy == approvedPrivacy && hasLocationPermission(context, approvedPrivacy)

    @SuppressLint("MissingPermission")
    private suspend fun fetchCurrentGpsLocation(context: Context, allowLocation: () -> Boolean): Location? {
        if (!allowLocation()) return null
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
        val providers = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER)
        fun cachedLocations(): List<Location> = providers.mapNotNull { provider ->
            if (!allowLocation()) return emptyList()
            runCatching { lm.getLastKnownLocation(provider) }.getOrNull()
        }
        val freshCached = cachedLocations()
            .filter { System.currentTimeMillis() - it.time < 300_000L }
            .minByOrNull { it.accuracy }
        if (freshCached != null) return freshCached

        val activeProvider = providers.firstOrNull { p -> runCatching { lm.isProviderEnabled(p) }.getOrDefault(false) }
            ?: return cachedLocations().minByOrNull { it.accuracy }

        if (!allowLocation()) return null
        val live = withTimeoutOrNull(3_600L) {
            suspendCancellableCoroutine<Location?> { cont ->
                val signal = CancellationSignal()
                cont.invokeOnCancellation { signal.cancel() }
                runCatching {
                    LocationManagerCompat.getCurrentLocation(
                        lm,
                        activeProvider,
                        signal,
                        ContextCompat.getMainExecutor(context),
                    ) { loc ->
                        if (cont.isActive) cont.resume(loc)
                    }
                }.onFailure {
                    if (cont.isActive) cont.resume(null)
                }
            }
        }
        return afterLocationWait(live, allowLocation) { cachedLocations().minByOrNull { it.accuracy } }
    }

    internal fun afterLocationWait(live: Location?, allowLocation: () -> Boolean, fallback: () -> Location?): Location? {
        if (!allowLocation()) return null
        return live ?: fallback()
    }

    /** Resolves phone's real GPS + localized city/region for weather & place grounding (immune to VPN!). */
    suspend fun resolveCurrentDeviceLocationHint(
        context: Context,
        language: LiveDetectedLanguage,
        approvedPrivacy: LocationPrivacyLevel,
    ): LiveWeatherService.DeviceLocationHint? = withContext(Dispatchers.IO) {
        val store = NativeCapabilitySettingsStore(context)
        fun allowLocation() = locationStillAllowed(context, store, approvedPrivacy)
        val loc = fetchCurrentGpsLocation(context, ::allowLocation) ?: return@withContext null
        // 城市档在反地理编码前即降低精度，天气服务只接收城市名。
        fun coordinate(value: Double) = if (approvedPrivacy == LocationPrivacyLevel.CITY)
            (value * 10).roundToInt() / 10.0 else value
        val latitude = coordinate(loc.latitude)
        val longitude = coordinate(loc.longitude)
        if (!allowLocation()) return@withContext null
        val addr = runCatching {
            val geocoder = Geocoder(context, language.ttsLocale)
            @Suppress("DEPRECATION")
            geocoder.getFromLocation(latitude, longitude, 1)?.firstOrNull()
        }.getOrNull()
        LiveWeatherService.DeviceLocationHint(
            latitude = latitude,
            longitude = longitude,
            city = addr?.locality ?: addr?.subAdminArea ?: addr?.adminArea.orEmpty(),
            region = addr?.adminArea.orEmpty(),
            country = addr?.countryName,
            district = addr?.subAdminArea,
            street = addr?.thoroughfare,
        )
    }

    suspend fun searchAndEnrichPlaces(
        context: Context,
        userPrompt: String,
        query: String,
        locationQuery: String?,
        categoryLabel: String,
        replyLanguage: LiveDetectedLanguage,
        flashRoute: LiveVoiceModelRouteCandidate?,
        chatClient: LocalChatClient,
        approvedPrivacy: LocationPrivacyLevel,
    ): LivePlaceSearchResult? = coroutineScope {
        val rawPlaces = searchRealPlaces(
            context = context,
            query = query,
            locationQuery = locationQuery,
            fallbackCategory = categoryLabel,
            maxCount = 4,
            approvedPrivacy = approvedPrivacy,
        )
        if (rawPlaces.isEmpty()) return@coroutineScope null

        val wikiDeferred = async(Dispatchers.IO) { fetchWikipediaThumbnails(rawPlaces) }
        val aiDeferred = async(Dispatchers.IO) {
            if (flashRoute == null) null
            else enrichWithFlashModel(userPrompt, rawPlaces, replyLanguage, flashRoute, chatClient)
        }
        val wikiMap = wikiDeferred.await()
        val aiCopy = aiDeferred.await()

        val enriched = rawPlaces.mapIndexed { idx, item ->
            var summary = item.summary
            var hint = item.subtitleHint
            aiCopy?.items?.get(idx)?.let { (aiSum, aiTip) ->
                if (aiSum.isNotBlank() && LiveDetectedLanguage.matchesExpectedLanguage(aiSum, replyLanguage)) {
                    summary = aiSum
                }
                if (!aiTip.isNullOrBlank() && LiveDetectedLanguage.matchesExpectedLanguage(aiTip, replyLanguage)) {
                    hint = aiTip
                }
            }
            if (summary.isBlank() || (replyLanguage != LiveDetectedLanguage.ZH && !LiveDetectedLanguage.matchesExpectedLanguage(summary, replyLanguage))) {
                summary = defaultSummary(item, replyLanguage)
            }
            if (hint != null && replyLanguage != LiveDetectedLanguage.ZH && !LiveDetectedLanguage.matchesExpectedLanguage(hint, replyLanguage)) {
                hint = null
            }
            item.copy(
                thumbnailUrl = wikiMap[item.id] ?: item.thumbnailUrl,
                summary = summary,
                subtitleHint = hint,
            )
        }

        val validAIIntro = aiCopy?.intro?.trim()
            ?.takeIf { it.isNotEmpty() && LiveDetectedLanguage.matchesExpectedLanguage(it, replyLanguage) }

        val topPlace = enriched.first()
        val spokenTopName = cleanVenueNameForSpeech(topPlace.name, replyLanguage)
        val unified = buildUnifiedIntroMentioningTopPlace(
            aiIntro = validAIIntro,
            topPlace = topPlace,
            spokenTopName = spokenTopName,
            locationQuery = locationQuery,
            categoryLabel = categoryLabel,
            count = enriched.size,
            language = replyLanguage,
        )
        LivePlaceSearchResult(introText = unified, spokenSummary = unified, places = enriched)
    }

    private fun cleanVenueNameForSpeech(raw: String, language: LiveDetectedLanguage): String {
        val trimmed = raw.trim()
        if (language == LiveDetectedLanguage.ZH) return trimmed
        val stripped = trimmed.replace(Regex("""[（(][^）)]{2,18}[）)]"""), "").trim()
        return stripped.ifEmpty { trimmed }
    }

    internal fun buildUnifiedIntroMentioningTopPlace(
        aiIntro: String?,
        topPlace: PlaceCardItem,
        spokenTopName: String,
        locationQuery: String?,
        categoryLabel: String,
        count: Int,
        language: LiveDetectedLanguage,
    ): String {
        if (aiIntro != null && topPlace.distanceMeters == null) {
            val baseName = cleanVenueNameForSpeech(topPlace.name, LiveDetectedLanguage.EN)
            if (aiIntro.contains(spokenTopName, ignoreCase = true) || aiIntro.contains(baseName, ignoreCase = true)) {
                return aiIntro
            }
            return when (language) {
                LiveDetectedLanguage.EN -> {
                    "$aiIntro The closest spot is $spokenTopName — tap any card below to navigate."
                }
                LiveDetectedLanguage.JA -> {
                    "$aiIntro 一番近いのは${spokenTopName}です。下のカードから地図で開けます。"
                }
                LiveDetectedLanguage.KO -> {
                    "$aiIntro 가장 가까운 곳은 ${spokenTopName}입니다. 아래 카드를 눌러 지도로 이동하세요."
                }
                else -> {
                    "$aiIntro 最近的是${topPlace.name}，点击下方卡片即可直接导航。"
                }
            }
        }
        val loc = locationQuery?.trim().orEmpty()
        return when (language) {
            LiveDetectedLanguage.EN -> {
                val area = if (loc.isEmpty()) "nearby" else "around $loc"
                "Found $count great spots $area. The closest one is $spokenTopName — tap any card below to open in maps."
            }
            LiveDetectedLanguage.JA -> {
                val area = if (loc.isEmpty()) "近く" else "${loc}周辺"
                "${area}でおすすめを${count}件見つけました。一番近いのは${spokenTopName}です。下のカードをタップして地図で開けます。"
            }
            LiveDetectedLanguage.KO -> {
                val area = if (loc.isEmpty()) "근처" else "$loc 주변"
                "${area}에서 ${count}곳을 찾았어요. 가장 가까운 곳은 ${spokenTopName}입니다."
            }
            else -> {
                val area = if (loc.isEmpty()) "你附近" else "${loc}一带"
                val cat = categoryLabel.ifBlank { "地点" }
                "为你找到${area}${count}个不错的${cat}，最近的是${topPlace.name}，点击下方卡片即可跳转高德或系统地图。"
            }
        }
    }

    private fun defaultSummary(place: PlaceCardItem, language: LiveDetectedLanguage): String {
        return when (language) {
            LiveDetectedLanguage.EN -> "Popular spot nearby. Tap to open in maps."
            LiveDetectedLanguage.JA -> "周辺のおすすめスポットです。タップして地図で開けます。"
            LiveDetectedLanguage.KO -> "주변 추천 장소입니다."
            else -> place.address.ifBlank { "附近热门好去处，点击可直接跳转地图导航。" }
        }
    }

    fun explicitArea(value: String?) = value?.trim()?.takeUnless {
        it.lowercase(Locale.ROOT) in setOf("", "附近", "当前位置", "我附近", "这里", "nearby", "near me", "current location")
    }

    suspend fun searchRealPlaces(
        context: Context,
        query: String,
        locationQuery: String?,
        fallbackCategory: String,
        maxCount: Int,
        approvedPrivacy: LocationPrivacyLevel,
    ): List<PlaceCardItem> = withContext(Dispatchers.IO) {
        val store = NativeCapabilitySettingsStore(context)
        val settings = store.load()
        if (!settings.locationAndWeather) return@withContext emptyList()
        val explicit = explicitArea(locationQuery)
        val hint = if (explicit == null) {
            if (!settings.allowsDeviceLocation || settings.locationPrivacy != approvedPrivacy)
                return@withContext emptyList()
            resolveCurrentDeviceLocationHint(context, LiveDetectedLanguage.ZH, approvedPrivacy) ?: return@withContext emptyList()
        } else null
        fun allowed() = if (explicit != null) store.load().locationAndWeather
            else locationStillAllowed(context, store, approvedPrivacy)
        // 每次实际发送（含 OkHttp 自动重试）都复核。一旦撤权，整轮搜索作废。
        var revoked = false
        val searchHttp = http.newBuilder().addNetworkInterceptor { chain ->
            if (!allowed()) {
                revoked = true
                throw java.net.ProtocolException("定位授权已变更")
            }
            chain.proceed(chain.request())
        }.build()
        val userGps = hint?.takeIf { settings.locationPrivacy == LocationPrivacyLevel.PRECISE }
        val trimmedLoc = explicit ?: if (userGps == null) hint?.city.orEmpty() else ""
        val (centerLat, centerLon) = when {
            userGps != null -> userGps.latitude to userGps.longitude
            trimmedLoc.isNotBlank() -> geocodeArea(searchHttp, trimmedLoc) ?: return@withContext emptyList()
            else -> return@withContext emptyList()
        }

        val cleanQuery = query.trim()
        val brandAliases = mapOf(
            "肯德基" to listOf("肯德基", "KFC"),
            "kfc" to listOf("KFC", "肯德基"),
            "麦当劳" to listOf("麦当劳", "McDonald's"),
            "星巴克" to listOf("星巴克", "Starbucks"),
            "瑞幸" to listOf("瑞幸咖啡", "Luckin Coffee"),
            "瑞幸咖啡" to listOf("瑞幸咖啡", "Luckin Coffee"),
            "奶茶" to listOf("奶茶", "茶饮", "bubble tea"),
            "咖啡" to listOf("咖啡", "cafe"),
            "餐厅" to listOf("餐厅", "美食", "restaurant"),
            "景点" to listOf("景点", "公园", "attraction"),
        )
        val terms = buildList {
            if (trimmedLoc.isNotEmpty() && !cleanQuery.contains(trimmedLoc, ignoreCase = true)) {
                add("$trimmedLoc $cleanQuery")
            }
            add(cleanQuery)
            brandAliases[cleanQuery.lowercase(Locale.ROOT)]?.forEach { if (it !in this) add(it) }
        }

        val collected = mutableListOf<PlaceCardItem>()
        val seen = hashSetOf<String>()

        // Expand search box: ~5km tight radius first, then ~18km wider radius
        val spans = listOf(0.05, 0.18)
        for (span in spans) {
            for (term in terms) {
                if (!allowed()) return@withContext emptyList()
                val photon = queryPhoton(searchHttp, term, centerLat, centerLon)
                if (revoked || !allowed()) return@withContext emptyList()
                val hits = photon + queryNominatim(searchHttp, term, centerLat, centerLon, span)
                if (revoked || !allowed()) return@withContext emptyList()
                for (hit in hits) {
                    val key = "${hit.name.lowercase(Locale.ROOT)}::${(hit.latitude * 1000).toInt()}::${(hit.longitude * 1000).toInt()}"
                    if (!seen.add(key)) continue
                    val dist = if (userGps != null) {
                        MapNavigationUriBuilder.haversineMeters(userGps.latitude, userGps.longitude, hit.latitude, hit.longitude)
                    } else null
                    // Ignore distant noise (>45km away) when doing a nearby search
                    if (trimmedLoc.isEmpty() && dist != null && dist > 45_000.0) continue
                    collected += hit.copy(
                        category = hit.category.ifBlank { fallbackCategory },
                        distanceMeters = dist,
                    )
                }
                if (collected.size >= maxCount * 2) break
            }
            if (collected.size >= maxCount) break
        }

        collected
            .sortedBy { it.distanceMeters ?: Double.MAX_VALUE }
            .take(maxCount)
    }

    private fun geocodeArea(http: OkHttpClient, area: String): Pair<Double, Double>? {
        val url = "https://nominatim.openstreetmap.org/search".toHttpUrl().newBuilder()
            .addQueryParameter("q", area)
            .addQueryParameter("format", "json")
            .addQueryParameter("limit", "1")
            .build()
        return runCatching {
            val req = Request.Builder().url(url).header("User-Agent", "DSHarnessGo-Android/1.2").get().build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val arr = json.parseToJsonElement(resp.body?.string().orEmpty()).jsonArray
                val first = arr.firstOrNull()?.jsonObject ?: return@use null
                val lat = first["lat"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull() ?: return@use null
                val lon = first["lon"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull() ?: return@use null
                lat to lon
            }
        }.getOrNull()
    }

    private fun queryPhoton(http: OkHttpClient, query: String, lat: Double?, lon: Double?): List<PlaceCardItem> = runCatching {
        val builder = "https://photon.komoot.io/api/".toHttpUrl().newBuilder()
            .addQueryParameter("q", query)
            .addQueryParameter("limit", "8")
        if (lat != null && lon != null) {
            builder.addQueryParameter("lat", String.format(Locale.US, "%.5f", lat))
            builder.addQueryParameter("lon", String.format(Locale.US, "%.5f", lon))
        }
        val req = Request.Builder().url(builder.build()).header("User-Agent", "DSHarnessGo-Android/1.2").get().build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@use emptyList()
            val root = json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
            val features = root["features"] as? JsonArray ?: return@use emptyList()
            features.mapNotNull { el ->
                val obj = el.jsonObject
                val coords = obj["geometry"]?.jsonObject?.get("coordinates")?.jsonArray ?: return@mapNotNull null
                val pLon = coords.getOrNull(0)?.jsonPrimitive?.doubleOrNull ?: return@mapNotNull null
                val pLat = coords.getOrNull(1)?.jsonPrimitive?.doubleOrNull ?: return@mapNotNull null
                val props = obj["properties"]?.jsonObject ?: return@mapNotNull null
                val name = props["name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                if (name.isEmpty()) return@mapNotNull null
                val addr = listOfNotNull(
                    props["city"]?.jsonPrimitive?.contentOrNull,
                    props["district"]?.jsonPrimitive?.contentOrNull,
                    props["street"]?.jsonPrimitive?.contentOrNull,
                    props["housenumber"]?.jsonPrimitive?.contentOrNull,
                ).distinct().joinToString(" ")
                PlaceCardItem(
                    name = name,
                    address = addr,
                    latitude = pLat,
                    longitude = pLon,
                    category = props["osm_value"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    summary = addr,
                    isGCJ02 = false,
                )
            }
        }
    }.getOrDefault(emptyList())

    private fun queryNominatim(http: OkHttpClient, query: String, lat: Double?, lon: Double?, spanDeg: Double): List<PlaceCardItem> = runCatching {
        val builder = "https://nominatim.openstreetmap.org/search".toHttpUrl().newBuilder()
            .addQueryParameter("q", query)
            .addQueryParameter("format", "jsonv2")
            .addQueryParameter("addressdetails", "1")
            .addQueryParameter("limit", "8")
        if (lat != null && lon != null) {
            val viewbox = String.format(
                Locale.US,
                "%.5f,%.5f,%.5f,%.5f",
                lon - spanDeg,
                lat + spanDeg,
                lon + spanDeg,
                lat - spanDeg,
            )
            builder.addQueryParameter("viewbox", viewbox)
            builder.addQueryParameter("bounded", "1")
        }
        val req = Request.Builder().url(builder.build()).header("User-Agent", "DSHarnessGo-Android/1.2").get().build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@use emptyList()
            val arr = json.parseToJsonElement(resp.body?.string().orEmpty()).jsonArray
            arr.mapNotNull { el ->
                val obj = el.jsonObject
                val pLat = obj["lat"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull() ?: return@mapNotNull null
                val pLon = obj["lon"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull() ?: return@mapNotNull null
                val displayName = obj["display_name"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val name = obj["name"]?.jsonPrimitive?.contentOrNull?.trim()
                    ?.takeIf { it.isNotEmpty() }
                    ?: displayName.substringBefore(',').trim()
                if (name.isEmpty()) return@mapNotNull null
                val shortAddr = displayName.split(',').take(3).joinToString(" ").trim()
                PlaceCardItem(
                    name = name,
                    address = shortAddr,
                    latitude = pLat,
                    longitude = pLon,
                    category = obj["type"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    summary = shortAddr,
                    isGCJ02 = false,
                )
            }
        }
    }.getOrDefault(emptyList())

    private suspend fun fetchWikipediaThumbnails(places: List<PlaceCardItem>): Map<String, String> = coroutineScope {
        places.map { place ->
            async(Dispatchers.IO) {
                val baseName = place.name.replace(Regex("""[（(][^）)]{1,24}[）)]"""), "").trim()
                val candidates = listOf(place.name, baseName).filter { it.length >= 2 }.distinct()
                for (title in candidates) {
                    val hasHan = title.any { it.code in 0x4E00..0x9FFF }
                    val host = if (hasHan) "zh.wikipedia.org" else "en.wikipedia.org"
                    val enc = URLEncoder.encode(title.replace(" ", "_"), "UTF-8")
                    val url = "https://$host/api/rest_v1/page/summary/$enc"
                    val img = runCatching {
                        val req = Request.Builder().url(url).header("User-Agent", "DSHarnessGo-Android/1.2").get().build()
                        http.newCall(req).execute().use { resp ->
                            if (!resp.isSuccessful) return@use null
                            val obj = json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
                            obj["thumbnail"]?.jsonObject?.get("source")?.jsonPrimitive?.contentOrNull
                        }
                    }.getOrNull()
                    if (!img.isNullOrBlank()) return@async place.id to img
                }
                null
            }
        }.awaitAll().filterNotNull().toMap()
    }

    private data class FlashEnrichment(
        val intro: String,
        val items: Map<Int, Pair<String, String?>>,
    )

    private suspend fun enrichWithFlashModel(
        userPrompt: String,
        places: List<PlaceCardItem>,
        replyLanguage: LiveDetectedLanguage,
        route: LiveVoiceModelRouteCandidate,
        chatClient: LocalChatClient,
    ): FlashEnrichment? {
        val listBlock = places.mapIndexed { idx, p ->
            "[$idx] ${p.name} | ${p.address}"
        }.joinToString("\n")

        val schemaExample = when (replyLanguage) {
            LiveDetectedLanguage.JA -> """{"intro":"自然な日本語のひとこと（一番近いお店の名前を含む）","items":[{"i":0,"summary":"日本語で1〜2文の特徴紹介","tip":"営業時間"}]}"""
            LiveDetectedLanguage.EN -> """{"intro":"Natural 1-sentence intro in English mentioning the closest venue","items":[{"i":0,"summary":"1-2 crisp sentences in English","tip":"Opening hours"}]}"""
            LiveDetectedLanguage.KO -> """{"intro":"가장 가까운 곳 이름을 포함한 자연스러운 한국어 한 문장","items":[{"i":0,"summary":"한국어로 1~2문장 특징 소개","tip":"영업시간"}]}"""
            else -> """{"intro":"一句自然的中文口语开场（顺带点出最近的那家店名）","items":[{"i":0,"summary":"1-2句中文特色介绍","tip":"营业提示"}]}"""
        }

        val langName = when (replyLanguage) {
            LiveDetectedLanguage.ZH -> "Simplified Chinese"
            LiveDetectedLanguage.JA -> "Japanese"
            LiveDetectedLanguage.KO -> "Korean"
            LiveDetectedLanguage.ES -> "Spanish"
            LiveDetectedLanguage.FR -> "French"
            LiveDetectedLanguage.EN -> "English"
        }

        val sysPrompt = """
            You are a concise local travel & dining concierge.
            CRITICAL: Write EVERY SINGLE string inside the JSON strictly in $langName only.
            Return ONLY strict minified JSON matching: $schemaExample
            No Markdown fences, no extra prose.
        """.trimIndent()

        val userMsg = "User asked: \"$userPrompt\"\nVerified nearby places (sorted nearest-first):\n$listBlock\nWrite ALL JSON values strictly in $langName."
        return withTimeoutOrNull(4_500L) {
            val res = chatClient.completeWithTools(
                provider = route.provider,
                model = route.modelId,
                messages = listOf(LocalMessage("system", sysPrompt), LocalMessage("user", userMsg)),
                effort = "none",
                toolsJson = null,
            ).getOrNull() ?: return@withTimeoutOrNull null

            val raw = res.content.trim()
            val start = raw.indexOf('{')
            val end = raw.lastIndexOf('}')
            if (start < 0 || end <= start) return@withTimeoutOrNull null
            val obj = runCatching { json.parseToJsonElement(raw.substring(start, end + 1)).jsonObject }.getOrNull()
                ?: return@withTimeoutOrNull null
            val intro = obj["intro"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val map = mutableMapOf<Int, Pair<String, String?>>()
            (obj["items"] as? JsonArray)?.forEach { itemEl ->
                val itemObj = itemEl as? JsonObject ?: return@forEach
                val idx = itemObj["i"]?.jsonPrimitive?.intOrNull ?: return@forEach
                val sum = itemObj["summary"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                val tip = itemObj["tip"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
                if (sum.isNotEmpty()) map[idx] = sum to tip
            }
            FlashEnrichment(intro, map)
        }
    }

    /**
     * Multi-tier place card thumbnail loader:
     * 1) In-memory bitmap cache
     * 2) Wikipedia / web photo (`place.thumbnailUrl`)
     * 3) Direct retina AutoNavi street-map tile (China) / OSM Slippy tile (Global) with crimson location pin
     */
    suspend fun loadThumbnailBitmap(place: PlaceCardItem): Bitmap? = withContext(Dispatchers.IO) {
        val photoUrl = place.thumbnailUrl?.takeIf { it.startsWith("https://", ignoreCase = true) }
        if (photoUrl != null) {
            val photoKey = "photo::$photoUrl"
            synchronized(thumbnailCacheLock) { thumbnailCache.get(photoKey) }?.let { return@withContext it }
            fetchBitmap(photoUrl)?.let { bmp ->
                synchronized(thumbnailCacheLock) { thumbnailCache.put(photoKey, bmp) }
                return@withContext bmp
            }
        }

        // Tier 2: Standard OpenStreetMap Slippy tile (WGS-84) with crisp red map pin, cached by stable tile coords
        fetchDirectMapTileWithPin(place)
    }

    private fun fetchBitmap(url: String): Bitmap? = runCatching {
        val safeUrl = io.github.hakunm.deepseekharness.local.NetworkSafety.validateSafeHttpUrl(url, requireHttps = true)
        val req = Request.Builder()
            .url(safeUrl)
            .header("User-Agent", "DSHarnessGo-Android/1.3 (+https://github.com/mionio233-collab/dsharness-go)")
            .get()
            .build()
        io.github.hakunm.deepseekharness.local.NetworkSafety.executeWithSafeRedirects(http, req, requireHttps = true).use { resp ->
            if (!resp.isSuccessful) return@use null
            val bytes = io.github.hakunm.deepseekharness.local.NetworkSafety.readBoundedBytes(
                resp,
                maxBytes = MAX_THUMBNAIL_BYTES,
                failOnExceed = true,
            )
            decodeDownsampledBitmap(bytes, MAX_THUMBNAIL_DIM_PX)
        }
    }.getOrNull()

    private fun decodeDownsampledBitmap(bytes: ByteArray, maxDim: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / sample > maxDim || bounds.outHeight / sample > maxDim) {
            sample *= 2
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    private fun fetchDirectMapTileWithPin(place: PlaceCardItem): Bitmap? {
        val zoom = 16
        val n = 2.0.pow(zoom)
        val (tileLat, tileLon) = if (place.isGCJ02) {
            MapNavigationUriBuilder.gcj02ToWGS84(place.latitude, place.longitude)
        } else {
            place.latitude to place.longitude
        }
        val xFloat = (tileLon + 180.0) / 360.0 * n
        val latRad = Math.toRadians(tileLat.coerceIn(-85.0, 85.0))
        val yFloat = (1.0 - ln(tan(latRad) + 1.0 / cos(latRad)) / PI) / 2.0 * n
        val tileX = floor(xFloat).toInt()
        val tileY = floor(yFloat).toInt()
        val fracX = (xFloat - tileX).toFloat()
        val fracY = (yFloat - tileY).toFloat()

        val cacheKey = "tile::$zoom:$tileX:$tileY:${(fracX * 16).toInt()}:${(fracY * 16).toInt()}"
        synchronized(thumbnailCacheLock) { thumbnailCache.get(cacheKey) }?.let { return it }

        val tileUrl = "https://tile.openstreetmap.org/$zoom/$tileX/$tileY.png"
        val tile = fetchBitmap(tileUrl) ?: return null
        return runCatching {
            val outW = 318
            val outH = 264
            val out = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(out)
            val pinSrcX = fracX * tile.width
            val pinSrcY = fracY * tile.height
            val drawLeft = (outW / 2f - pinSrcX).coerceIn((outW - tile.width).toFloat(), 0f)
            val drawTop = (outH / 2f - pinSrcY).coerceIn((outH - tile.height).toFloat(), 0f)
            canvas.drawBitmap(tile, drawLeft, drawTop, null)

            val px = (drawLeft + pinSrcX).coerceIn(28f, outW - 28f)
            val py = (drawTop + pinSrcY).coerceIn(28f, outH - 28f)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            paint.color = Color.argb(65, 239, 68, 68)
            canvas.drawCircle(px, py, 24f, paint)
            paint.color = Color.WHITE
            canvas.drawCircle(px, py, 14f, paint)
            paint.color = Color.rgb(239, 68, 68)
            canvas.drawCircle(px, py, 10f, paint)
            paint.color = Color.WHITE
            canvas.drawCircle(px, py, 3.6f, paint)
            synchronized(thumbnailCacheLock) { thumbnailCache.put(cacheKey, out) }
            out
        }.getOrNull()
    }
}
