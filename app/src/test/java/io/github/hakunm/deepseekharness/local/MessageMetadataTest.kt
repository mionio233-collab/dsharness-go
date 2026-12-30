package io.github.hakunm.deepseekharness.local

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.encodeToString
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test
import io.github.hakunm.deepseekharness.data.*

class MessageMetadataTest {
    @Test fun legacyMetadataIsUnknownAndNewMetadataRoundTrips() {
        val old = Json.decodeFromString<LocalMessage>("""{"role":"user","content":"old"}""")
        assertNull(old.timestampMillis)
        assertNull(old.elapsedMillis)
        assertNull(old.usageTokens)
        val updated = old.copy(timestampMillis = 123L, elapsedMillis = 26_000L, usageTokens = 1_500_000L, feedback = "like")
        assertEquals(updated, Json.decodeFromString<LocalMessage>(Json.encodeToString(updated)))
    }

    @Test fun exactUsageDoesNotDoubleCountOpenAiCacheOrInventMissingCounts() {
        fun parse(raw: String, anthropic: Boolean = false) = responseUsage(Json.parseToJsonElement(raw).jsonObject, anthropic)
        assertEquals(30L, parse("""{"usage":{"prompt_tokens":20,"completion_tokens":10,"prompt_tokens_details":{"cached_tokens":12}}}"""))
        assertNull(parse("""{"usage":{"prompt_tokens":20}}"""))
        assertNull(parse("""{}"""))
        assertEquals(42L, parse("""{"usage":{"input_tokens":20,"output_tokens":10,"cache_read_input_tokens":8,"cache_creation_input_tokens":4}}""", true))
        val total = TaskUsage()
        total.add(30); total.add(42)
        assertEquals(72L, total.tokens)
        total.add(null)
        assertNull(total.tokens)
    }

    @Test fun editingRemovesEntireLatestTurnButPreservesEarlierToolPairs() {
        val first = listOf(LocalMessage("user", "one"), LocalMessage("assistant", "", toolCallsJson = "[]"),
            LocalMessage("tool", "result", toolCallId = "a"), LocalMessage("assistant", "done"))
        val attachment = LocalAttachment("a", "note.txt", "text/plain", 3, "/local/note.txt")
        val history = first + listOf(LocalMessage("user", "two", attachments = listOf(attachment)), LocalMessage("assistant", "", toolCallsJson = "[]"),
            LocalMessage("tool", "result", toolCallId = "b"), LocalMessage("assistant", "old answer"))
        val replacement = history[4].copy(content = "edited")
        assertEquals(first + replacement, replaceLatestTurn(history, 4, replacement))
        assertEquals(8, history.size) // Merely preparing an edit does not mutate history.
        assertThrows(IllegalArgumentException::class.java) { replaceLatestTurn(history, 0, replacement) }
    }

    @Test fun actualCompletionPathsExposeProviderUsage() = runBlocking {
        for (protocol in LocalProtocol.entries) {
            MockWebServer().use { server ->
                val body = if (protocol == LocalProtocol.OpenAI)
                    """{"choices":[{"message":{"content":"hello"}}],"usage":{"total_tokens":99}}"""
                else """{"content":[{"type":"text","text":"hello"}],"usage":{"input_tokens":80,"output_tokens":19}}"""
                server.enqueue(MockResponse().setBody(body))
                server.start()
                val provider = LocalProvider(id = "test", name = "test", protocol = protocol,
                    baseUrl = server.url("/v1").toString(), apiKey = "test")
                val result = LocalChatClient().completeWithTools(provider, "test", listOf(LocalMessage("user", "hi"))).getOrThrow()
                assertEquals(99L, result.usageTokens)
                assertEquals("hello", result.content)
                assertEquals("hello", result.assistant.content)
            }
        }
    }

    @Test fun remoteUsageBelongsToTheMergedAssistantReply() {
        val event = SessionEvent("assistant/message", 1, 1234, Json.parseToJsonElement("""{"usage":{"totalTokens":55},"message":{"content":[{"type":"text","text":"first"},{"type":"reasoning","text":"private"},{"type":"text","text":"last"}]}}"""))
        val items = ChatHistory(listOf(HistoryEntry(event)), false).displayItems()
        assertEquals(listOf(55L), items.map { it.usageTokens })
        assertEquals("first\n\nlast", items.single().body)
        assertEquals("private", items.single().reasoningBody)
        assertTrue(items.all { it.timestampMillis == 1234L })
    }
}
