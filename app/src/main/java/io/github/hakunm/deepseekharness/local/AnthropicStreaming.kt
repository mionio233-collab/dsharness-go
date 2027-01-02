package io.github.hakunm.deepseekharness.local

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.ResponseBody

internal suspend fun anthropicStreamingCompletion(
    http: OkHttpClient,
    request: Request,
    guard: (() -> Boolean)?,
    progress: (LocalMessage) -> Unit,
    requestBodySent: () -> Unit = {},
): LocalCompletion = executeProviderStream(http, request, guard, progress, requestBodySent) { AnthropicAssembler(it) }

internal class AnthropicAssembler(private val progress: (LocalMessage) -> Unit) : StreamProtocolAdapter {
    private val content = StringBuilder()
    private val reasoning = StringBuilder()

    private data class ToolUsePart(
        val id: String,
        val name: String,
        val inputJson: StringBuilder = StringBuilder(),
        var initialInputObject: JsonObject? = null,
    )

    private val toolBlocks = sortedMapOf<Int, ToolUsePart>()
    private var usageMap = linkedMapOf<String, JsonElement>()
    override var finished = false
        private set
    override val stopWhenFinished: Boolean get() = true
    override val acceptDoneSentinel: Boolean get() = false
    override fun httpError(code: Int, body: ResponseBody): Nothing {
        val errBody = runCatching { body.string() }.getOrDefault("")
        val detail = runCatching {
            val err = Json.parseToJsonElement(errBody).jsonObject["error"]
            when (err) {
                is JsonObject -> (err["message"] as? JsonPrimitive)?.contentOrNull
                is JsonPrimitive -> err.contentOrNull
                else -> null
            }
        }.getOrNull()
        error("HTTP $code${detail?.let { d -> ": $d" } ?: ""}")
    }
    private var bufferedResponse = false

    private fun JsonObject.str(key: String): String = (get(key) as? JsonPrimitive)?.contentOrNull.orEmpty()

    private fun currentUsageRoot(): JsonObject =
        if (usageMap.isEmpty()) JsonObject(emptyMap()) else JsonObject(mapOf("usage" to JsonObject(usageMap)))

    private fun mergeUsage(obj: JsonObject?) {
        if (obj == null) return
        obj.forEach { (k, v) -> usageMap[k] = v }
    }

    private fun emitProgress() {
        val root = currentUsageRoot()
        progress(
            LocalMessage(
                role = "assistant",
                content = content.toString(),
                reasoningContent = reasoning.toString().takeIf { it.isNotEmpty() },
                usage = responseUsageDetails(root, anthropic = true),
                bufferedResponse = bufferedResponse,
            ),
        )
    }

    override fun acceptEvent(eventType: String, root: JsonObject) {
        val type = eventType.ifEmpty { root.str("type") }
        when (type) {
            "error" -> {
                val errObj = root["error"] as? JsonObject
                val msg = errObj?.str("message")?.takeIf { it.isNotBlank() } ?: "Anthropic stream error"
                error(msg)
            }
            "message_start" -> {
                val message = root["message"] as? JsonObject
                mergeUsage(message?.get("usage") as? JsonObject)
                if (usageMap.isNotEmpty()) emitProgress()
            }
            "content_block_start" -> {
                val index = (root["index"] as? JsonPrimitive)?.intOrNull ?: toolBlocks.size
                val block = root["content_block"] as? JsonObject ?: return
                when (block.str("type")) {
                    "text" -> {
                        val initial = block.str("text")
                        if (initial.isNotEmpty()) {
                            content.append(initial)
                            emitProgress()
                        }
                    }
                    "thinking" -> {
                        val initial = block.str("thinking")
                        if (initial.isNotEmpty()) {
                            reasoning.append(initial)
                            emitProgress()
                        }
                    }
                    "tool_use" -> {
                        require(toolBlocks.size < 12) { "Too many tool calls" }
                        val id = block.str("id")
                        val name = block.str("name")
                        require("input" !in block || block["input"] is JsonObject) { "工具参数必须是对象" }
                        val initInput = (block["input"] as? JsonObject)?.takeIf { it.isNotEmpty() }
                        toolBlocks[index] = ToolUsePart(id = id, name = name, initialInputObject = initInput)
                    }
                }
            }
            "content_block_delta" -> {
                val index = (root["index"] as? JsonPrimitive)?.intOrNull ?: -1
                val delta = root["delta"] as? JsonObject ?: return
                when (delta.str("type")) {
                    "text_delta" -> {
                        val text = delta.str("text")
                        if (text.isNotEmpty()) {
                            content.append(text)
                            emitProgress()
                        }
                    }
                    "thinking_delta" -> {
                        val thinking = delta.str("thinking")
                        if (thinking.isNotEmpty()) {
                            reasoning.append(thinking)
                            emitProgress()
                        }
                    }
                    "input_json_delta" -> {
                        val partial = delta.str("partial_json")
                        if (partial.isNotEmpty()) {
                            toolBlocks[index]?.inputJson?.append(partial)
                        }
                    }
                }
            }
            "message_delta" -> {
                mergeUsage(root["usage"] as? JsonObject)
                if (usageMap.isNotEmpty()) emitProgress()
            }
            "message_stop" -> {
                finished = true
            }
        }
    }

    override fun acceptJson(root: JsonObject) {
        bufferedResponse = true
        mergeUsage(root["usage"] as? JsonObject)
        val blocks = root["content"] as? JsonArray ?: error("Empty completion")
        var toolIdx = 0
        for (el in blocks) {
            val block = el as? JsonObject ?: continue
            when (block.str("type")) {
                "text", "" -> {
                    val t = block.str("text")
                    if (t.isNotEmpty()) content.append(t)
                }
                "thinking" -> {
                    val t = block.str("thinking")
                    if (t.isNotEmpty()) reasoning.append(t)
                }
                "tool_use" -> {
                    require(toolIdx < 12) { "Too many tool calls" }
                    val id = block.str("id")
                    val name = block.str("name")
                    require("input" !in block || block["input"] is JsonObject) { "工具参数必须是对象" }
                    val inputObj = block["input"] as? JsonObject ?: JsonObject(emptyMap())
                    toolBlocks[toolIdx++] = ToolUsePart(id = id, name = name, initialInputObject = inputObj)
                }
            }
        }
        emitProgress()
        finished = true
    }

    override fun result(): LocalCompletion {
        val tools = toolBlocks.values.map { part ->
            require(part.id.isNotEmpty() && part.name.isNotEmpty()) { "Incomplete tool call; tools were not executed" }
            val rawArgs = part.inputJson.toString().trim().ifEmpty {
                part.initialInputObject?.toString() ?: "{}"
            }
            val parsed = Json.parseToJsonElement(rawArgs)
            require(parsed is JsonObject) { "Invalid tool arguments; tools were not executed" }
            LocalToolCall(part.id, part.name, rawArgs)
        }
        require(content.isNotEmpty() || reasoning.isNotEmpty() || tools.isNotEmpty()) { "Empty completion" }
        val toolCallsJson = tools.takeIf { it.isNotEmpty() }?.let { list ->
            JsonArray(list.map { call ->
                buildJsonObject {
                    put("id", call.id)
                    put("type", "function")
                    putJsonObject("function") {
                        put("name", call.name)
                        put("arguments", call.arguments)
                    }
                }
            }).toString()
        }
        val usageRoot = currentUsageRoot()
        return LocalCompletion(
            content = content.toString(),
            toolCalls = tools,
            assistant = LocalMessage(
                role = "assistant",
                content = content.toString(),
                toolCallsJson = toolCallsJson,
                reasoningContent = reasoning.toString().takeIf { it.isNotEmpty() },
                bufferedResponse = bufferedResponse,
            ),
            usageTokens = responseUsage(usageRoot, anthropic = true),
            usage = responseUsageDetails(usageRoot, anthropic = true),
        )
    }
}
