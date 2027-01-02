package io.github.hakunm.deepseekharness.local

import kotlinx.serialization.json.*

private val sensitiveReads = setOf("get_current_location", "search_contacts", "read_clipboard", "read_calendar_events")

/** 落盘和新轮请求共用，保留调用协议。本轮工具循环仍使用原始结果。 */
internal fun phoneStorageMessages(source: List<LocalMessage>): List<LocalMessage> {
    fun calls(message: LocalMessage): JsonArray? = message.toolCallsJson?.let {
        runCatching { Json.parseToJsonElement(it).jsonArray }.getOrNull()
    }
    fun name(call: JsonElement) = call.jsonObject["function"]?.jsonObject?.get("name")?.jsonPrimitive?.contentOrNull
    fun isPhone(call: JsonElement) = name(call)?.startsWith("phone_") == true
    val phoneIds = mutableSetOf<String>()
    val sensitiveIds = mutableSetOf<String>()
    return source.map { message ->
        val raw = calls(message)
        // 工具 ID 只在同一批调用内有效，跨轮或切换供应商后可能复用。
        if (message.role != "tool") {
            phoneIds.clear()
            sensitiveIds.clear()
            for (call in raw.orEmpty()) {
                val id = call.jsonObject["id"]?.jsonPrimitive?.contentOrNull ?: continue
                when {
                    name(call) in sensitiveReads -> sensitiveIds.add(id)
                    isPhone(call) -> phoneIds.add(id)
                }
            }
        }
        when {
            message.role == "tool" && message.toolCallId in sensitiveIds ->
                message.copy(content = "[redacted sensitive local tool result]", reasoningContent = null)
            message.toolCallId in phoneIds -> message.copy(content = "[Ephemeral phone result removed; observe again]", reasoningContent = null)
            raw?.any(::isPhone) == true -> message.copy(content = "", reasoningContent = null,
                toolCallsJson = JsonArray(raw.map { element ->
                    if (!isPhone(element)) element else {
                        val call = element.jsonObject
                        val function = call.getValue("function").jsonObject
                        JsonObject(call + ("function" to JsonObject(function + ("arguments" to JsonPrimitive("{}")))))
                    }
                }).toString())
            else -> message
        }
    }
}
