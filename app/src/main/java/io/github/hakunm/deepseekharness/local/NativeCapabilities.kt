package io.github.hakunm.deepseekharness.local

import android.content.Context
import io.github.hakunm.deepseekharness.voice.LiveWeatherCardSnapshot
import io.github.hakunm.deepseekharness.voice.LiveWeatherService.DeviceLocationHint
import io.github.hakunm.deepseekharness.voice.PlaceCardItem
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
enum class LocationPrivacyLevel { OFF, CITY, PRECISE }

@Serializable
enum class NativeToolCapability {
    LOCATION_AND_WEATHER, DEVICE_STATUS, CALENDAR_AND_REMINDERS, SYSTEM_ACTIONS, CONTACTS, CLIPBOARD
    // Health Connect 待审核后接入。
}

@Serializable
data class NativeCapabilitySettings(
    val locationAndWeather: Boolean = true,
    val locationPrivacy: LocationPrivacyLevel = LocationPrivacyLevel.CITY,
    val deviceStatus: Boolean = true,
    val calendarAndReminders: Boolean = true,
    val systemActions: Boolean = true,
    val contacts: Boolean = false,
    val clipboard: Boolean = false,
) {
    val effectiveLocationPrivacy get() = if (locationAndWeather) locationPrivacy else LocationPrivacyLevel.OFF
    val allowsDeviceLocation get() = effectiveLocationPrivacy != LocationPrivacyLevel.OFF

    fun redactLocation(hint: DeviceLocationHint): String? {
        if (!allowsDeviceLocation) return null
        val precise = locationPrivacy == LocationPrivacyLevel.PRECISE
        return listOfNotNull(hint.country, hint.region, hint.city, hint.district,
            hint.street.takeIf { precise }, "${hint.latitude}, ${hint.longitude}".takeIf { precise })
            .filter { it.isNotBlank() }.distinct().joinToString(" ").ifBlank { null }
    }

    fun isEnabled(capability: NativeToolCapability) = when (capability) {
        NativeToolCapability.LOCATION_AND_WEATHER -> locationAndWeather
        NativeToolCapability.DEVICE_STATUS -> deviceStatus
        NativeToolCapability.CALENDAR_AND_REMINDERS -> calendarAndReminders
        NativeToolCapability.SYSTEM_ACTIONS -> systemActions
        NativeToolCapability.CONTACTS -> contacts
        NativeToolCapability.CLIPBOARD -> clipboard
    }

    val actions get() = buildList {
        if (isEnabled(NativeToolCapability.CALENDAR_AND_REMINDERS)) add("create_calendar_event")
        if (isEnabled(NativeToolCapability.SYSTEM_ACTIONS)) addAll(listOf("set_alarm", "set_timer", "navigate", "share_text"))
    }

    fun allows(name: String) = when (name) {
        "get_current_location" -> allowsDeviceLocation
        "get_weather", "search_places" -> isEnabled(NativeToolCapability.LOCATION_AND_WEATHER)
        "get_device_status" -> isEnabled(NativeToolCapability.DEVICE_STATUS)
        "read_calendar_events" -> isEnabled(NativeToolCapability.CALENDAR_AND_REMINDERS)
        "phone_system_action" -> actions.isNotEmpty()
        "search_contacts" -> isEnabled(NativeToolCapability.CONTACTS)
        "read_clipboard", "write_clipboard" -> isEnabled(NativeToolCapability.CLIPBOARD)
        else -> false
    }
}

class NativeCapabilitySettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("native_capabilities", Context.MODE_PRIVATE)
    fun load() = decode(prefs.all["settings"] as? String)
    fun save(settings: NativeCapabilitySettings) {
        prefs.edit().putString("settings", Json.encodeToString(settings)).apply()
    }

    companion object {
        private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }
        internal fun decode(raw: String?): NativeCapabilitySettings =
            raw?.let { runCatching { json.decodeFromString<NativeCapabilitySettings>(it) }.getOrNull() }
                ?: NativeCapabilitySettings()
    }
}

/** 提供本轮可用的本机工具。卡片仅交给当前会话，不随工具结果上传。 */
interface AgentToolProvider {
    val providerId: String
    fun tools(
        settings: NativeCapabilitySettings,
        onWeather: (LiveWeatherCardSnapshot) -> Unit,
        onPlaces: (List<PlaceCardItem>) -> Unit,
        allowNavigation: Boolean = true,
    ): List<LocalTool>
}

class AndroidToolProvider(private val context: Context) : AgentToolProvider {
    override val providerId = "android"
    override fun tools(
        settings: NativeCapabilitySettings,
        onWeather: (LiveWeatherCardSnapshot) -> Unit,
        onPlaces: (List<PlaceCardItem>) -> Unit,
        allowNavigation: Boolean,
    ) = listOfNotNull(
        GetCurrentLocationTool(context), GetWeatherTool(context, onWeather),
        GetDeviceStatusTool(context), ReadCalendarEventsTool(context),
        SearchContactsTool(context), ReadClipboardTool(context), WriteClipboardTool(context),
        settings.actions.filter { allowNavigation || it != "navigate" }.takeIf { it.isNotEmpty() }
            ?.let { PhoneSystemActionTool(context, it) },
        SearchPlacesTool(context, onPlaces),
    ).filter { settings.allows(it.name) }
}
