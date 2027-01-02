package io.github.hakunm.deepseekharness.local

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/**
 * 本地 llama.cpp 模型的文本工具调用协议。
 *
 * 端侧推理没有 OpenAI 的 tools 字段，这里把工具 schema 写进 system 提示词，
 * 让模型输出 `<tool_call>{"name":...,"arguments":{...}}</tool_call>`（Qwen/Hermes 风格），
 * 再解析成 [LocalToolCall]。历史里仍按 OpenAI 格式保存 toolCallsJson，
 * 这样切回远端服务商时同一会话依旧可用。
 */
object LlamaToolProtocol {
    private const val OPEN = "<tool_call>"
    private const val CLOSE = "</tool_call>"
    private const val MAX_CALLS = 4
    private const val MAX_RESULT_CHARS = 4_000

    data class Parsed(val visible: String, val calls: List<LocalToolCall>)

    fun systemPrompt(tools: List<LocalTool>, notes: List<String> = emptyList()): String = buildString {
        append("You are a helpful assistant running on the user's phone. Respond in the user's language.\n\n")
        append("# Tools\n\nYou may call the following tools when they help with the user's request. ")
        append("Tool schemas (JSON):\n<tools>\n")
        tools.forEach { tool ->
            append("""{"name":${JsonPrimitive(tool.name)},"description":${JsonPrimitive(tool.description)},"parameters":${tool.parametersJson}}""")
            append('\n')
        }
        append("</tools>\n\n")
        append("To call a tool, reply with one block per call and nothing after it:\n")
        append("$OPEN\n{\"name\": \"<tool name>\", \"arguments\": {<JSON arguments>}}\n$CLOSE\n")
        append("Tool results come back in <tool_response> blocks. Never invent a tool result and never claim success ")
        append("unless the tool response confirms it. When the user asks for an image, music or video, call the matching ")
        append("generate_* tool instead of describing it. If no tool is needed, answer normally without any $OPEN block.")
        notes.forEach { append("\n").append(it) }
    }

    /** 流式展示用：从第一个 `<tool_call>` 起的内容不显示给用户。 */
    fun visibleText(raw: String): String {
        val index = raw.indexOf(OPEN)
        return (if (index >= 0) raw.substring(0, index) else raw).trimEnd()
    }

    fun parse(text: String, idPrefix: String): Parsed {
        val start = text.indexOf(OPEN)
        if (start < 0) return Parsed(text.trim(), emptyList())
        val calls = mutableListOf<LocalToolCall>()
        var cursor = start
        while (cursor >= 0 && calls.size < MAX_CALLS) {
            val bodyStart = cursor + OPEN.length
            val end = text.indexOf(CLOSE, bodyStart)
            // 模型常在结束标签前就停在 EOS，缺失的结束标签视为到文本末尾。
            val body = text.substring(bodyStart, if (end >= 0) end else text.length)
            parseCall(body, "$idPrefix-${calls.size}")?.let(calls::add)
            cursor = if (end >= 0) text.indexOf(OPEN, end + CLOSE.length) else -1
        }
        return Parsed(text.substring(0, start).trim(), calls)
    }

    private fun parseCall(body: String, id: String): LocalToolCall? {
        val cleaned = body.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        val objectStart = cleaned.indexOf('{')
        val objectEnd = cleaned.lastIndexOf('}')
        if (objectStart < 0 || objectEnd <= objectStart) return null
        val root = runCatching { Json.parseToJsonElement(cleaned.substring(objectStart, objectEnd + 1)).jsonObject }
            .getOrNull() ?: return null
        val name = (root["name"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        if (name.isEmpty()) return null
        val arguments = when (val raw = root["arguments"] ?: root["parameters"]) {
            is JsonObject -> raw.toString()
            is JsonPrimitive -> raw.contentOrNull
                ?.let { runCatching { Json.parseToJsonElement(it) as? JsonObject }.getOrNull() }
                ?.toString() ?: return null
            null -> "{}"
            else -> return null
        }
        return LocalToolCall(id, name, arguments)
    }

    /** 与远端路径一致的 OpenAI tool_calls 数组。 */
    fun toolCallsJson(calls: List<LocalToolCall>): String? = calls.takeIf { it.isNotEmpty() }?.let { list ->
        JsonArray(list.map {
            buildJsonObject {
                put("id", it.id); put("type", "function")
                putJsonObject("function") { put("name", it.name); put("arguments", it.arguments) }
            }
        }).toString()
    }

    /**
     * llama 的模板只认 system/user/assistant：把助手的 tool_calls 还原成 `<tool_call>` 文本，
     * 把 tool 结果包装成 `<tool_response>` 的 user 轮次。
     */
    fun promptHistory(messages: List<LocalMessage>): List<LocalMessage> = messages.map { message ->
        when {
            message.role == "user" && message.attachedFormulas.isNotEmpty() -> {
                val formulaBlocks = message.attachedFormulas.joinToString("\n\n") { "$$\n${it.latex.trim()}\n$$" }
                val body = message.content.trim()
                val enriched = if (body.isEmpty()) formulaBlocks else "$formulaBlocks\n\n$body"
                message.copy(content = enriched, attachedFormulas = emptyList())
            }
            message.role == "assistant" && message.toolCallsJson != null -> {
                val calls = runCatching { Json.parseToJsonElement(message.toolCallsJson).jsonArray }.getOrNull()
                    ?.mapNotNull { element ->
                        val function = element.jsonObject["function"]?.jsonObject ?: return@mapNotNull null
                        val name = (function["name"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
                        val args = (function["arguments"] as? JsonPrimitive)?.contentOrNull ?: "{}"
                        "$OPEN\n{\"name\": ${JsonPrimitive(name)}, \"arguments\": $args}\n$CLOSE"
                    }.orEmpty()
                message.copy(content = (listOf(message.content.trim()) + calls).filter { it.isNotBlank() }.joinToString("\n"),
                    toolCallsJson = null)
            }
            message.role == "tool" -> message.copy(role = "user", toolCallId = null,
                content = "<tool_response>\n${summarizeResult(message.content)}\n</tool_response>")
            else -> message
        }
    }

    private fun summarizeResult(output: String): String = when {
        output.startsWith("image_generated_json:") -> "Image generated successfully and is already shown to the user."
        output.startsWith(MEDIA_GENERATED_PREFIX) -> "Media generated successfully and is already shown to the user."
        else -> output.take(MAX_RESULT_CHARS)
    }
}
