package io.github.hakunm.deepseekharness.local

import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Connection
import okhttp3.EventListener
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import java.io.EOFException
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** 只传递能力不兼容这一事实，避免把中转返回的请求内容带入错误提示。 */
internal class UnsupportedToolCalling(code: Int) : IllegalStateException("Provider HTTP $code")

internal class InvalidToolArguments : IllegalArgumentException("工具参数必须是有效的 JSON 对象")

internal fun requireToolArgumentsObject(raw: String) {
    val parsed = try {
        Json.parseToJsonElement(raw)
    } catch (_: kotlinx.serialization.SerializationException) {
        throw InvalidToolArguments()
    }
    if (parsed !is JsonObject) throw InvalidToolArguments()
}

internal fun rejectsToolCalling(code: Int, body: String): Boolean {
    if (code != 400 && code != 422) return false
    val root = runCatching { Json.parseToJsonElement(body).jsonObject }.getOrNull()
    val error = root?.get("error") as? JsonObject ?: root
    val param = (error?.get("param") as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
    if (param != null && param.lowercase() !in setOf("tools", "tool_choice", "functions", "function_call")) return false

    val codeText = (error?.get("code") as? JsonPrimitive)?.contentOrNull.orEmpty().lowercase()
    val message = listOf(error?.get("message"), error?.get("detail"), root?.get("message"), root?.get("detail"))
        .firstNotNullOfOrNull { (it as? JsonPrimitive)?.contentOrNull } ?: body
    val detail = "$message $codeText".lowercase().replace(Regex("""["'`’_:=-]+"""), " ")
        .replace(Regex("""\s+"""), " ").trim().removePrefix("request schema validation failed ")
    val quantityOrSchema = Regex(
        """\b(?:tools\s*(?:\[|\.\w)|in\s+tools\b|strict|invalid\s+schema|additionalproperties|additional\s+properties|invalid\s+type|required\s+property|missing\s+required|malformed|too\s+many(?:\s+tools?)?|at\s+most\s+\d+|exceeds?\s+(?:the\s+)?(?:max(?:imum)?|limit)|maximum\s+(?:number\s+of\s+)?tools?|tool\s+limit|rate\s+limit|empty|duplicate)\b|数量|上限|不能为空|重复""",
    )
    if (quantityOrSchema.containsMatchIn(detail)) return false
    if (param != null && codeText in setOf("unsupported_parameter", "unsupported", "unknown_parameter")) return true
    val nonToolErrors = listOf(
        "tool schema", "tools schema", "function schema", "parameter schema", "invalid schema", "json schema",
        "context length", "max tokens", "invalid model", "model not found", "invalid api key", "api key",
        "quota", "balance", "tool call id", "tool arguments", "function arguments", "invalid arguments",
        "temperature", "enable thinking", "reasoning effort", "不合法", "上下文", "余额", "配额",
        "when using tools", "alongside tools", "together with tools", "combined with tools", "not supported with tools",
        "stream options", "response format", "parallel tool calls", "logprobs", "tool name", "in messages",
    )
    val unknownTool = Regex("""\bunknown\s+tool\b(?!\s*(?:field|parameter|argument|option|key)\b)""")
    if (nonToolErrors.any(detail::contains) || unknownTool.containsMatchIn(detail)) return false
    val hasRejection = Regex(
        """\b(?:not\s+(?:currently\s+|yet\s+)?(?:support(?:ed|s)?|enabled|available|allowed)|(?:can\s*not|can\s*t|unable\s+to|fail(?:s|ed)?\s+to)\s+(?:use|call|handle|accept|process|support)|unsupported|doesn\s*t\s+(?:support|allow|accept)|does\s+not\s+(?:support|allow|accept)|no\s+support|unknown|unrecognized|unexpected|disallowed|disabled|incompatible|forbidden|prohibited|rejected)\b|不支持|不可用|未开放|不识别|无法使用|不能使用""",
    ).containsMatchIn(detail)
    if (param != null) return hasRejection
    return hasRejection && Regex(
        """\b(?:tools?|tool\s+choice|tool\s+calling|tool\s+use|functions?|function\s+call(?:ing)?)\b|工具(?:调用)?|函数调用""",
    ).containsMatchIn(detail)
}

internal interface StreamProtocolAdapter {
    val finished: Boolean
    val stopWhenFinished: Boolean get() = false
    val acceptDoneSentinel: Boolean get() = true
    fun httpError(code: Int, body: ResponseBody): Nothing
    fun acceptEvent(eventType: String, root: JsonObject)
    fun acceptJson(root: JsonObject)
    fun result(): LocalCompletion
}

/**
 * Shared single-POST SSE / buffered-JSON transport for OpenAI-compatible and Anthropic providers.
 * Cancellation closes the socket immediately, even while headers or an SSE line are pending.
 */
internal suspend fun executeProviderStream(
    http: OkHttpClient,
    request: Request,
    guard: (() -> Boolean)?,
    progress: (LocalMessage) -> Unit,
    requestBodySent: () -> Unit = {},
    adapterFactory: ((LocalMessage) -> Unit) -> StreamProtocolAdapter,
): LocalCompletion = suspendCancellableCoroutine { continuation ->
    var connectionAcquired = false
    val call = http.newBuilder().eventListener(object : EventListener() {
        override fun connectionAcquired(call: Call, connection: Connection) {
            connectionAcquired = true
        }

        override fun requestBodyEnd(call: Call, byteCount: Long) {
            if (byteCount > 0) requestBodySent()
        }
    }).addNetworkInterceptor { chain ->
        // Recheck after connection setup/queueing, immediately before sending hydrated pixels.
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
                    val adapter = adapterFactory { partial ->
                        partialReceived = partialReceived || partial.content.isNotEmpty() || !partial.reasoningContent.isNullOrEmpty()
                        progress(partial)
                    }
                    if (!it.isSuccessful) {
                        if (it.code in listOf(400, 422) && rejectsToolCalling(it.code, it.peekBody(8192).string())) {
                            throw UnsupportedToolCalling(it.code)
                        }
                        adapter.httpError(it.code, body)
                    }
                    val source = body.source()
                    // Some compatible providers ignore stream=true. Parse that same response, never replay.
                    val peek = source.peek()
                    var first: Byte? = null
                    while (!peek.exhausted()) {
                        val byte = peek.readByte()
                        if (byte.toInt().toChar() !in " \r\n\t") {
                            first = byte
                            break
                        }
                    }
                    val isJson = first?.toInt()?.toChar() == '{'
                    if (isJson) {
                        adapter.acceptJson(Json.parseToJsonElement(body.string()).jsonObject)
                    } else {
                        var currentEvent = ""
                        val dataBuf = StringBuilder()
                        var done = false
                        fun dispatch() {
                            val payload = dataBuf.toString().trim()
                            val eventName = currentEvent.trim()
                            dataBuf.setLength(0)
                            currentEvent = ""
                            if (payload.isEmpty()) return
                            if (payload == "[DONE]") {
                                if (adapter.acceptDoneSentinel) done = true
                                return
                            }
                            adapter.acceptEvent(eventName, Json.parseToJsonElement(payload).jsonObject)
                        }
                        while (!done && !(adapter.stopWhenFinished && adapter.finished) && continuation.isActive) {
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
                        if (!done && !(adapter.stopWhenFinished && adapter.finished) && dataBuf.isNotEmpty()) dispatch()
                        if (!done && !adapter.finished) throw EOFException("Incomplete provider stream")
                    }
                    adapter.result()
                }
                if (continuation.isActive) continuation.resume(completion)
            } catch (e: Exception) {
                fail(e)
            }
        }
    })
}
