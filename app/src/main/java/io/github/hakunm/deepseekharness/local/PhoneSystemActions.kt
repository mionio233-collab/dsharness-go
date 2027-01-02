package io.github.hakunm.deepseekharness.local

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.AlarmClock
import android.provider.CalendarContract
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/**
 * Accessibility-free Android system intent actions (matching dsh-go's system actions:
 * set alarm, set timer, create calendar event, open map navigation, system share).
 * Works cleanly even when Accessibility Service is disabled.
 */
class PhoneSystemActionTool(
    context: Context,
    private val offeredActions: List<String> = NativeCapabilitySettingsStore(context).load().actions,
) : DeviceNativeTool(context, "phone_system_action", "通过系统界面执行 action 枚举中的操作",
    """
        {
          "type": "object",
          "additionalProperties": false,
          "properties": {
            "action": {
              "type": "string",
              "enum": ${offeredActions.joinToString(",", "[", "]") { "\"$it\"" }}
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
    """.trimIndent(),
) {
    private val json = Json

    override fun parse(args: JsonObject, settings: NativeCapabilitySettings): NativeInvocation {
        val action = args.required("action")
        for ((key, value) in args) {
            val limit = when (key) {
                "text" -> 2000
                "description" -> 1000
                "message", "title", "location", "destination", "subject" -> 200
                "action", "hour", "minute", "seconds", "beginMillis", "endMillis" -> continue
                else -> throw IllegalArgumentException("未知系统操作参数 $key")
            }
            require(value is kotlinx.serialization.json.JsonPrimitive && value.isString && value.content.length <= limit) {
                "$key 应为不超过 $limit 字的文本"
            }
        }
        require(action in offeredActions && action in settings.actions) { "系统操作未开启或不支持" }
        val message = args.string("message")?.trim().orEmpty()
        return when (action) {
            "set_alarm" -> {
                val hour = args.number("hour")
                val minute = args.number("minute") ?: 0L
                require(hour != null && hour in 0L..23L && minute in 0L..59L) { "闹钟时间无效" }
                NativeInvocation { setAlarm(hour.toInt(), minute.toInt(), message) }
            }
            "set_timer" -> {
                val seconds = args.number("seconds")
                require(seconds != null && seconds in 1L..86400L) { "计时秒数应为 1 到 86400" }
                NativeInvocation { setTimer(seconds.toInt(), message) }
            }
            "create_calendar_event" -> {
                val title = args.required("title").trim()
                val description = args.string("description").orEmpty()
                val location = args.string("location").orEmpty()
                val begin = args.number("beginMillis")
                val end = args.number("endMillis")
                require((begin == null || begin > 0) && (end == null || end > (begin ?: 0L))) { "日程起止时间无效" }
                NativeInvocation { createCalendarEvent(title, description, location, begin, end) }
            }
            "navigate" -> {
                val destination = args.required("destination").trim()
                NativeInvocation { navigate(destination) }
            }
            else -> {
                val text = args.required("text")
                val subject = args.string("subject").orEmpty()
                NativeInvocation { shareText(text, subject) }
            }
        }
    }

    private fun setAlarm(hour: Int, minute: Int, message: String): String {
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

    private fun setTimer(seconds: Int, message: String): String {
        val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
            putExtra(AlarmClock.EXTRA_LENGTH, seconds)
            if (message.isNotEmpty()) putExtra(AlarmClock.EXTRA_MESSAGE, message)
            putExtra(AlarmClock.EXTRA_SKIP_UI, false)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        launchIntent(intent, "未找到系统计时器应用")
        return """{"status":"launched","action":"set_timer","seconds":$seconds}"""
    }

    private fun createCalendarEvent(title: String, description: String, location: String, begin: Long?, end: Long?): String {
        val intent = Intent(Intent.ACTION_INSERT).apply {
            data = CalendarContract.Events.CONTENT_URI
            putExtra(CalendarContract.Events.TITLE, title)
            if (description.isNotEmpty()) putExtra(CalendarContract.Events.DESCRIPTION, description)
            if (location.isNotEmpty()) putExtra(CalendarContract.Events.EVENT_LOCATION, location)
            if (begin != null) putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, begin)
            if (end != null) putExtra(CalendarContract.EXTRA_EVENT_END_TIME, end)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        launchIntent(intent, "未找到系统日历应用")
        return """{"status":"launched","action":"create_calendar_event","title":${json.encodeToString(kotlinx.serialization.serializer<String>(), title)}}"""
    }

    private fun navigate(destination: String): String {
        val uri = Uri.parse("geo:0,0?q=${Uri.encode(destination)}")
        val intent = Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        launchIntent(intent, "未找到可用的地图导航应用")
        return """{"status":"launched","action":"navigate","destination":${json.encodeToString(kotlinx.serialization.serializer<String>(), destination)}}"""
    }

    private fun shareText(text: String, subject: String): String {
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
            .getOrElse { if (it is SecurityException) throw it else error(unavailableMessage) }
    }
}
