package io.github.hakunm.deepseekharness.local

import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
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
                    if (!it.isSuccessful) adapter.httpError(it.code, body)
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
