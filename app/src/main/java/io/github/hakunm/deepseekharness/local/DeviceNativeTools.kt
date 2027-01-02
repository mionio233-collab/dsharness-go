package io.github.hakunm.deepseekharness.local

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.provider.CalendarContract.Instances
import android.provider.ContactsContract.CommonDataKinds.Phone
import io.github.hakunm.deepseekharness.voice.AndroidLivePlaceService
import io.github.hakunm.deepseekharness.voice.LiveDetectedLanguage
import io.github.hakunm.deepseekharness.voice.LiveWeatherCardSnapshot
import io.github.hakunm.deepseekharness.voice.LiveWeatherService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import java.time.Instant
import java.time.ZonedDateTime

/** 在审批前解析一次，执行时沿用已核准的参数和定位精度。 */
class NativeInvocation(
    val preciseRead: Boolean = false,
    val permission: String? = null,
    val run: suspend () -> String,
)

abstract class DeviceNativeTool(
    protected val context: Context,
    override val name: String,
    override val description: String,
    override val parametersJson: String = """{"type":"object","properties":{}}""",
) : LocalTool {
    private val store = NativeCapabilitySettingsStore(context)
    protected abstract fun parse(args: JsonObject, settings: NativeCapabilitySettings): NativeInvocation

    fun prepare(raw: String): NativeInvocation {
        val settings = store.load()
        require(settings.allows(name)) { if (name == "get_current_location") "请先开启定位" else "请先在手机能力中开启对应开关" }
        val args = Json.parseToJsonElement(raw).jsonObject
        require(args.values.all { it is JsonPrimitive && it != JsonNull }) { "参数不能为 null、对象或数组" }
        val call = parse(args, settings)
        return NativeInvocation(call.preciseRead, call.permission) {
            val latest = store.load()
            if (!latest.allows(name) || (name == "phone_system_action" && args.string("action") !in latest.actions) ||
                (name in setOf("get_current_location", "get_weather", "search_places") &&
                    latest.effectiveLocationPrivacy != settings.effectiveLocationPrivacy)
            ) "error: 手机能力设置已更改，请重新请求"
            else try {
                call.run()
            } catch (_: SecurityException) {
                "error: 系统权限不足，请在手机能力中授权"
            }
        }
    }

    final override suspend fun execute(argumentsJson: String): String {
        val call = try { prepare(argumentsJson) } catch (e: IllegalArgumentException) {
            return "error: 参数或设置无效，${e.message}"
        }
        return call.run()
    }
}

internal fun JsonObject.string(key: String): String? = get(key)?.jsonPrimitive?.let {
    require(it.isString) { "$key 必须是字符串" }
    it.content
}

internal fun JsonObject.required(key: String) = requireNotNull(string(key)?.takeIf { it.isNotBlank() }) { "请提供非空 $key" }

internal fun JsonObject.number(key: String): Long? = get(key)?.jsonPrimitive?.let {
    requireNotNull(if (it.isString) null else it.longOrNull) { "$key 必须是整数" }
}

internal const val LOCATION_DISABLED = "定位已关闭，请开启定位或指定城市"
internal const val LOCATION_DENIED = "error: 请在手机能力中授权定位，或指定城市"

internal fun runtimePermissions(required: String) =
    if (required == Manifest.permission.ACCESS_FINE_LOCATION)
        arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, required)
    else arrayOf(required)

internal fun locationInvocation(
    context: Context, privacy: LocationPrivacyLevel, useDevice: Boolean,
    run: suspend () -> String,
): NativeInvocation {
    if (!useDevice) return NativeInvocation(run = run)
    val precise = privacy == LocationPrivacyLevel.PRECISE
    val required = if (precise) Manifest.permission.ACCESS_FINE_LOCATION else Manifest.permission.ACCESS_COARSE_LOCATION
    return NativeInvocation(precise, required) {
        if (AndroidLivePlaceService.hasLocationPermission(context, privacy)) run()
        else if (precise) "error: 请在手机能力中授权精确位置权限"
        else LOCATION_DENIED
    }
}

class GetCurrentLocationTool(context: Context) : DeviceNativeTool(context, "get_current_location", "按用户选择的精度获取当前位置，仅在用户要求时调用") {
    override fun parse(args: JsonObject, settings: NativeCapabilitySettings) =
        locationInvocation(context, settings.effectiveLocationPrivacy, useDevice = true) {
            val hint = AndroidLivePlaceService.resolveCurrentDeviceLocationHint(context, LiveDetectedLanguage.ZH, settings.effectiveLocationPrivacy)
            val current = NativeCapabilitySettingsStore(context).load()
            if (current.effectiveLocationPrivacy != settings.effectiveLocationPrivacy) return@locationInvocation "error: 定位设置已更改"
            hint?.let(settings::redactLocation) ?: "error: 暂时无法获取位置"
        }
}

class GetWeatherTool(context: Context, private val onWeather: (LiveWeatherCardSnapshot) -> Unit = {}) :
    DeviceNativeTool(context, "get_weather", "查询天气，省略 city 使用本机位置",
        """{"type":"object","properties":{"city":{"type":"string"},"day":{"type":"string","enum":["today","tomorrow"]}}}""") {
    override fun parse(args: JsonObject, settings: NativeCapabilitySettings): NativeInvocation {
        val city = args.string("city")?.trim()?.ifEmpty { null }
        val day = args.string("day") ?: "today"
        require(day == "today" || day == "tomorrow") { "day 只能为 today 或 tomorrow" }
        require(city != null || settings.allowsDeviceLocation) { LOCATION_DISABLED }
        return locationInvocation(context, settings.effectiveLocationPrivacy, city == null) {
            val card = LiveWeatherService.fetchForDevice(context, city, day == "tomorrow", LiveDetectedLanguage.ZH, settings.effectiveLocationPrivacy)
                ?: return@locationInvocation "error: 暂时无法获得天气，请指定城市重试"
            onWeather(card)
            card.spokenSummary
        }
    }
}

private fun JsonObject.instant(key: String) = string(key)?.let {
    requireNotNull(runCatching { Instant.parse(it).toEpochMilli() }.getOrNull()) { "$key 需要 ISO 8601 日期时间及时区" }
}

class ReadCalendarEventsTool(context: Context) : DeviceNativeTool(context, "read_calendar_events", "查询指定时间段内最多 20 条日程，默认未来 7 天",
    """{"type":"object","properties":{"days_ahead":{"type":"integer","minimum":1,"maximum":90},"start_iso":{"type":"string","format":"date-time"},"end_iso":{"type":"string","format":"date-time"}}}""") {
    override fun parse(args: JsonObject, settings: NativeCapabilitySettings): NativeInvocation {
        val days = args.number("days_ahead") ?: 7L
        require(days in 1L..90L) { "days_ahead 应为 1 到 90" }
        val start = args.instant("start_iso") ?: System.currentTimeMillis()
        val end = args.instant("end_iso") ?: Instant.ofEpochMilli(start).atZone(java.time.ZoneId.systemDefault())
            .plusDays(days).toInstant().let { requireNotNull(runCatching { it.toEpochMilli() }.getOrNull()) { "日期超出范围" } }
        require(end > start) { "结束时间应晚于开始时间" }
        return NativeInvocation(permission = Manifest.permission.READ_CALENDAR) {
            if (context.checkSelfPermission(Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED)
                return@NativeInvocation "error: 请在手机能力中授权读取日历"
            withContext(Dispatchers.IO) {
                Instances.query(context.contentResolver, arrayOf(Instances.TITLE, Instances.BEGIN, Instances.END), start, end)
                    ?.use { cursor ->
                        buildList {
                            while (size < 20 && cursor.moveToNext()) {
                                val until = if (cursor.isNull(2)) "" else " 至 ${Instant.ofEpochMilli(cursor.getLong(2))}"
                                add("${Instant.ofEpochMilli(cursor.getLong(1))}$until ${cursor.getString(0).orEmpty()}")
                            }
                        }.joinToString("\n").ifEmpty { "没有匹配的日程" }
                    } ?: "error: 日历暂不可用"
            }
        }
    }
}

class SearchContactsTool(context: Context) : DeviceNativeTool(context, "search_contacts", "按姓名或号码关键词检索最多 10 条联系人，禁止列出全部",
    """{"type":"object","properties":{"query":{"type":"string","minLength":1}},"required":["query"]}""") {
    override fun parse(args: JsonObject, settings: NativeCapabilitySettings): NativeInvocation {
        val query = args.required("query").trim()
        require(query.any { it.isLetterOrDigit() }) { "请提供具体姓名或号码" }
        return NativeInvocation(permission = Manifest.permission.READ_CONTACTS) {
            if (context.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED)
                return@NativeInvocation "error: 请在手机能力中授权读取通讯录"
            withContext(Dispatchers.IO) {
                context.contentResolver.query(Phone.CONTENT_URI, arrayOf(Phone.DISPLAY_NAME, Phone.NUMBER),
                    "instr(lower(${Phone.DISPLAY_NAME}),lower(?)) > 0 OR instr(${Phone.NUMBER},?) > 0",
                    arrayOf(query, query), Phone.DISPLAY_NAME)
                    ?.use { cursor -> contactSummary(generateSequence {
                        if (cursor.moveToNext()) "${cursor.getString(0)} · ${cursor.getString(1)}" else null
                    }) } ?: "error: 通讯录暂不可用"
            }
        }
    }
}

internal fun contactSummary(matches: Sequence<String>) =
    matches.take(10).joinToString("\n").ifEmpty { "没有匹配的联系人" }

class GetDeviceStatusTool(context: Context) : DeviceNativeTool(context, "get_device_status", "读取本地时间、时区、电量、充电、网络类型和深浅色模式") {
    override fun parse(args: JsonObject, settings: NativeCapabilitySettings) = NativeInvocation {
        val battery = context.getSystemService(BatteryManager::class.java)
        val power = battery?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        val network = context.getSystemService(ConnectivityManager::class.java)
        val caps = network?.getNetworkCapabilities(network.activeNetwork)
        val type = when {
            caps == null -> "离线"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "VPN"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "移动网络"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "以太网"
            else -> "其他"
        }
        val dark = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        val now = ZonedDateTime.now()
        "时间 ${now.toLocalDateTime()}，时区 ${now.zone}，电量 ${power ?: "未知"}%，充电中 ${battery?.isCharging}，网络 $type，${if (dark) "深色" else "浅色"}模式"
    }
}

class ReadClipboardTool(context: Context) : DeviceNativeTool(context, "read_clipboard", "读取剪贴板纯文本") {
    override fun parse(args: JsonObject, settings: NativeCapabilitySettings) = NativeInvocation {
        context.getSystemService(ClipboardManager::class.java)?.primaryClip?.getItemAt(0)?.text?.toString()
            ?: "剪贴板没有可读取的文本，请确认应用在前台"
    }
}

class WriteClipboardTool(context: Context) : DeviceNativeTool(context, "write_clipboard", "替换剪贴板文本",
    """{"type":"object","properties":{"text":{"type":"string","minLength":1}},"required":["text"]}""") {
    override fun parse(args: JsonObject, settings: NativeCapabilitySettings): NativeInvocation {
        val text = args.required("text")
        return NativeInvocation {
            val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return@NativeInvocation "error: 剪贴板不可用"
            clipboard.setPrimaryClip(ClipData.newPlainText("", text))
            "已写入剪贴板"
        }
    }
}
