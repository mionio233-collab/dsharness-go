package io.github.hakunm.deepseekharness.local

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.AlarmClock
import android.provider.CalendarContract
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * Accessibility-free Android system intent actions (matching dsh-go's system actions:
 * set alarm, set timer, create calendar event, open map navigation, system share).
 * Works cleanly even when Accessibility Service is disabled.
 */
class PhoneSystemActionTool(private val context: Context) : LocalTool {
    private val json = Json { ignoreUnknownKeys = true }

    override val name = "phone_system_action"

    override val description =
        "Execute standard Android system actions directly via system intents without requiring Accessibility service. " +
            "Supports: set_alarm (hour 0..23, minute 0..59, optional message), " +
            "set_timer (seconds >= 1, optional message), " +
            "create_calendar_event (title, optional description/location/beginMillis/endMillis), " +
            "navigate (destination address or place name), " +
            "share_text (text, optional subject). Always opens the system UI for user visibility."

    override val parametersJson = """
        {
          "type": "object",
          "additionalProperties": false,
          "properties": {
            "action": {
              "type": "string",
              "enum": ["set_alarm", "set_timer", "create_calendar_event", "navigate", "share_text"]
            },
            "hour": { "type": "integer", "minimum": 0, "maximum": 23 },
            "minute": { "type": "integer", "minimum": 0, "maximum": 59 },
            "seconds": { "type": "integer", "minimum": 1, "maximum": 86400 },
            "message": { "type": "string", "maxLength": 200 },
            "title": { "type": "string", "maxLength": 200 },
            "description": { "type": "string", "maxLength": 1000 },
            "location": { "type": "string", "maxLength": 200 },
            "beginMillis": { "type": "integer" },
            "endMillis": { "type": "integer" },
            "destination": { "type": "string", "maxLength": 200 },
            "text": { "type": "string", "maxLength": 2000 },
            "subject": { "type": "string", "maxLength": 200 }
          },
          "required": ["action"]
        }
    """.trimIndent()

    override suspend fun execute(argumentsJson: String): String {
        val obj = json.parseToJsonElement(argumentsJson) as? JsonObject ?: error("Expected JSON object")
        val action = obj["action"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        return when (action) {
            "set_alarm" -> setAlarm(obj)
            "set_timer" -> setTimer(obj)
            "create_calendar_event" -> createCalendarEvent(obj)
            "navigate" -> navigate(obj)
            "share_text" -> shareText(obj)
            else -> error("Unsupported system action: $action")
        }
    }

    private fun setAlarm(obj: JsonObject): String {
        val hour = obj["hour"]?.jsonPrimitive?.intOrNull ?: error("hour (0..23) is required")
        val minute = obj["minute"]?.jsonPrimitive?.intOrNull ?: 0
        require(hour in 0..23 && minute in 0..59) { "Invalid alarm time $hour:$minute" }
        val message = obj["message"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, hour)
            putExtra(AlarmClock.EXTRA_MINUTES, minute)
            if (message.isNotEmpty()) putExtra(AlarmClock.EXTRA_MESSAGE, message)
            putExtra(AlarmClock.EXTRA_SKIP_UI, false)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        launchIntent(intent, "未找到系统时钟应用")
        val formatted = "%02d:%02d".format(hour, minute)
        return """{"status":"launched","action":"set_alarm","time":"$formatted","message":${json.encodeToString(kotlinx.serialization.serializer<String>(), message)}}"""
    }

    private fun setTimer(obj: JsonObject): String {
        val seconds = obj["seconds"]?.jsonPrimitive?.intOrNull ?: error("seconds (>=1) is required")
        require(seconds in 1..86400) { "seconds must be between 1 and 86400" }
        val message = obj["message"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
            putExtra(AlarmClock.EXTRA_LENGTH, seconds)
            if (message.isNotEmpty()) putExtra(AlarmClock.EXTRA_MESSAGE, message)
            putExtra(AlarmClock.EXTRA_SKIP_UI, false)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        launchIntent(intent, "未找到系统计时器应用")
        return """{"status":"launched","action":"set_timer","seconds":$seconds}"""
    }

    private fun createCalendarEvent(obj: JsonObject): String {
        val title = obj["title"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        require(title.isNotEmpty()) { "title is required" }
        val description = obj["description"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val location = obj["location"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val begin = obj["beginMillis"]?.jsonPrimitive?.longOrNull
        val end = obj["endMillis"]?.jsonPrimitive?.longOrNull
        val intent = Intent(Intent.ACTION_INSERT).apply {
            data = CalendarContract.Events.CONTENT_URI
            putExtra(CalendarContract.Events.TITLE, title)
            if (description.isNotEmpty()) putExtra(CalendarContract.Events.DESCRIPTION, description)
            if (location.isNotEmpty()) putExtra(CalendarContract.Events.EVENT_LOCATION, location)
            if (begin != null && begin > 0L) putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, begin)
            if (end != null && end > 0L) putExtra(CalendarContract.EXTRA_EVENT_END_TIME, end)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        launchIntent(intent, "未找到系统日历应用")
        return """{"status":"launched","action":"create_calendar_event","title":${json.encodeToString(kotlinx.serialization.serializer<String>(), title)}}"""
    }

    private fun navigate(obj: JsonObject): String {
        val destination = obj["destination"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        require(destination.isNotEmpty()) { "destination is required" }
        val uri = Uri.parse("geo:0,0?q=${Uri.encode(destination)}")
        val intent = Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        launchIntent(intent, "未找到可用的地图导航应用")
        return """{"status":"launched","action":"navigate","destination":${json.encodeToString(kotlinx.serialization.serializer<String>(), destination)}}"""
    }

    private fun shareText(obj: JsonObject): String {
        val text = obj["text"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        require(text.isNotEmpty()) { "text is required" }
        val subject = obj["subject"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
            if (subject.isNotEmpty()) putExtra(Intent.EXTRA_SUBJECT, subject)
        }
        val chooser = Intent.createChooser(send, "分享内容").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        launchIntent(chooser, "无法打开系统分享面板")
        return """{"status":"launched","action":"share_text"}"""
    }

    private fun launchIntent(intent: Intent, unavailableMessage: String) {
        runCatching { context.startActivity(intent) }
            .getOrElse { error("$unavailableMessage：${it.message}") }
    }
}
