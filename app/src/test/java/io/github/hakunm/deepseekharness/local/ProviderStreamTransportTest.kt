package io.github.hakunm.deepseekharness.local

import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.EOFException

class ProviderStreamTransportTest {
    private val client = OkHttpClient()
    private val jsonMediaType = "application/json".toMediaType()

    private fun post(server: MockWebServer): Request =
        Request.Builder()
            .url(server.url("/v1/chat/completions"))
            .post("{}".toRequestBody(jsonMediaType))
            .build()

    @Test
    fun openAiReadsTrailingUsageChunkAfterFinishReason() = runBlocking {
        MockWebServer().use { server ->
            val sse = listOf(
                """data: {"choices":[{"delta":{"content":"Hello"}}]}""",
                "",
                """data: {"choices":[{"delta":{"content":" world"},"finish_reason":"stop"}]}""",
                "",
                """data: {"choices":[],"usage":{"prompt_tokens":11,"completion_tokens":7,"total_tokens":18}}""",
                "",
                "data: [DONE]",
                "",
            ).joinToString("\n")
            server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream").setBody(sse))
            server.start()

            val partials = mutableListOf<LocalMessage>()
            val completion = streamingCompletion(client, post(server), guard = null, progress = { partials += it })

            assertEquals("Hello world", completion.content)
            assertEquals(18L, completion.usageTokens)
            assertEquals(11L, completion.usage.input)
            assertEquals(7L, completion.usage.output)
            assertTrue(partials.any { it.content == "Hello" })
        }
    }

    @Test
    fun openAiHttpErrorPreservesProviderPrefix() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(429).setBody("""{"error":{"message":"rate limited"}}"""))
            server.start()

            val error = runCatching {
                streamingCompletion(client, post(server), guard = null, progress = {})
            }.exceptionOrNull()

            assertTrue(error is IllegalStateException)
            assertEquals("Provider HTTP 429", error?.message)
        }
    }

    @Test
    fun anthropicIgnoresStrayDoneSentinelAndRequiresMessageStop() = runBlocking {
        MockWebServer().use { server ->
            val sse = listOf(
                "event: content_block_delta",
                """data: {"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"Partial"}}""",
                "",
                "data: [DONE]",
                "",
            ).joinToString("\n")
            server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream").setBody(sse))
            server.start()

            val error = runCatching {
                anthropicStreamingCompletion(client, post(server), guard = null, progress = {})
            }.exceptionOrNull()

            assertTrue("Expected wrapped EOFException, got $error", error?.cause is EOFException)
            assertTrue(error?.message.orEmpty().contains("partial output retained"))
        }
    }

    @Test
    fun anthropicHttpErrorExtractsErrorDetail() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(400).setBody("""{"error":{"message":"invalid model"}}"""))
            server.start()

            val error = runCatching {
                anthropicStreamingCompletion(client, post(server), guard = null, progress = {})
            }.exceptionOrNull()

            assertTrue(error is IllegalStateException)
            assertEquals("HTTP 400: invalid model", error?.message)
        }
    }

    @Test
    fun bufferedJsonFallbackWorksForBothProtocols() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(
                MockResponse().setBody(
                    """  {"choices":[{"message":{"content":"Buffered OpenAI"},"finish_reason":"stop"}],"usage":{"total_tokens":9}}""",
                ),
            )
            server.enqueue(
                MockResponse().setBody(
                    """{"content":[{"type":"text","text":"Buffered Anthropic"}],"usage":{"input_tokens":4,"output_tokens":5}}""",
                ),
            )
            server.start()

            val openAi = streamingCompletion(client, post(server), guard = null, progress = {})
            val anthropic = anthropicStreamingCompletion(client, post(server), guard = null, progress = {})

            assertEquals("Buffered OpenAI", openAi.content)
            assertTrue(openAi.assistant.bufferedResponse)
            assertEquals(9L, openAi.usageTokens)

            assertEquals("Buffered Anthropic", anthropic.content)
            assertTrue(anthropic.assistant.bufferedResponse)
            assertEquals(9L, anthropic.usageTokens)
        }
    }

    @Test
    fun incompleteOpenAiStreamMapsToNetworkFailureWithPartialRetained() = runBlocking {
        MockWebServer().use { server ->
            val sse = """data: {"choices":[{"delta":{"content":"Cut off"}}]}""" + "\n\n"
            server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream").setBody(sse))
            server.start()

            val error = runCatching {
                streamingCompletion(client, post(server), guard = null, progress = {})
            }.exceptionOrNull()

            assertTrue("Expected wrapped EOFException, got $error", error?.cause is EOFException)
            assertTrue(error?.message.orEmpty().contains("partial output retained"))
        }
    }
}
