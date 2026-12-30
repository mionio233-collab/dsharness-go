package io.github.hakunm.deepseekharness.local

import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Connection
import okhttp3.EventListener
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.EOFException
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal suspend fun anthropicStreamingCompletion(
    http: OkHttpClient,
    request: Request,
    guard: (() -> Boolean)?,
    progress: (LocalMessage) -> Unit,
    requestBodySent: () -> Unit = {},
): LocalCompletion = suspendCancellableCoroutine { continuation ->
    var connectionAcquired = false
    val call = http.newBuilder().eventListener(object : EventListener() {
        override fun connectionAcquired(call: Call, connection: Connection) { connectionAcquired = true }
        override fun requestBodyEnd(call: Call, byteCount: Long) { if (byteCount > 0) requestBodySent() }
    }).addNetworkInterceptor { chain ->
        if (guard != null && !guard()) throw IOException("visual_authorization_or_window_changed")
        chain.proceed(chain.request())
    }.build().newCall(request)
    continuation.invokeOnCancellation { call.cancel() }
    if (guard != null && !guard()) {
        continuation.resumeWithException(IllegalStateException("visual_authorization_or_window_changed"))
        return@suspendCancellableCoroutine
    }
    var headersReceived = false
    var partialReceived = false
    fun fail(e: Exception) {
        val failure = if (e is IOException) providerNetworkFailure(e, connectionAcquired, headersReceived, partialReceived) else e
        if (continuation.isActive) continuation.resumeWithException(failure)
    }
    call.enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) = fail(e)
        override fun onResponse(call: Call, response: Response) {
            headersReceived = true
            try {
                val completion = response.use {
                    val body = it.body ?: error("No response body")
                    if (!it.isSuccessful) {
                        val errBody = runCatching { body.string() }.getOrDefault("")
                        val detail = runCatching {
                            val err = Json.parseToJsonElement(errBody).jsonObject["error"]
                            when (err) {
                                is JsonObject -> (err["message"] as? JsonPrimitive)?.contentOrNull
                                is JsonPrimitive -> err.contentOrNull
                                else -> null
                            }
                        }.getOrNull()
                        error("HTTP ${it.code}${detail?.let { d -> ": $d" } ?: ""}")
                    }
                    val source = body.source()
                    val peek = source.peek()
                    var first: Byte? = null
                    while (!peek.exhausted()) {
                        val byte = peek.readByte()
                        if (byte.toInt().toChar() !in " \r\n\t") { first = byte; break }
                    }
                    val isJson = first?.toInt()?.toChar() == '{'
                    val assembler = AnthropicAssembler { partial ->
                        partialReceived = partialReceived || partial.content.isNotEmpty() || !partial.reasoningContent.isNullOrEmpty()
                        progress(partial)
                    }
                    if (isJson) {
                        assembler.acceptJson(Json.parseToJsonElement(body.string()).jsonObject)
                    } else {
                        var currentEvent = ""
                        val dataBuf = StringBuilder()
                        fun dispatch() {
                            val payload = dataBuf.toString().trim()
                            val eventName = currentEvent.trim()
                            dataBuf.setLength(0)
                            currentEvent = ""
                            if (payload.isEmpty() || payload == "[DONE]") return
                            val obj = Json.parseToJsonElement(payload).jsonObject
                            assembler.acceptEvent(eventName.ifEmpty { (obj["type"] as? JsonPrimitive)?.contentOrNull.orEmpty() }, obj)
                        }
                        while (!assembler.finished && continuation.isActive) {
                            val line = source.readUtf8Line() ?: break
                            when {
                                line.isEmpty() -> dispatch()
                                line.startsWith("event:") -> currentEvent = line.removePrefix("event:").trim()
                                line.startsWith("data:") -> {
                                    if (dataBuf.isNotEmpty()) dataBuf.append('\n')
                                    dataBuf.append(line.removePrefix("data:").trimStart())
                                }
                            }
                        }
                        if (!assembler.finished && dataBuf.isNotEmpty()) dispatch()
                        if (!assembler.finished) throw EOFException("Incomplete provider stream")
                    }
                    assembler.result()
                }
                if (continuation.isActive) continuation.resume(completion)
            } catch (e: Exception) {
                fail(e)
            }
        }
    })
}

internal class AnthropicAssembler(private val progress: (LocalMessage) -> Unit) {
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
    var finished = false
        private set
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

    fun acceptEvent(eventType: String, root: JsonObject) {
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

    fun acceptJson(root: JsonObject) {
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
                    val inputObj = block["input"] as? JsonObject ?: JsonObject(emptyMap())
                    toolBlocks[toolIdx++] = ToolUsePart(id = id, name = name, initialInputObject = inputObj)
                }
            }
        }
        emitProgress()
        finished = true
    }

    fun result(): LocalCompletion {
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
