package io.github.hakunm.deepseekharness.local

import io.github.hakunm.deepseekharness.data.*
import io.github.hakunm.deepseekharness.ui.compactTokens
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import java.util.Locale

class ConversationStatsTest {
    @Test fun compactUnitsRoundPromoteAndRemoveTrailingZeroAcrossLocales() {
        val original = Locale.getDefault()
        try {
            Locale.setDefault(Locale.GERMANY)
            assertEquals("999", compactTokens(999))
            assertEquals("1K", compactTokens(1000))
            assertEquals("999.9K", compactTokens(999_949))
            assertEquals("1M", compactTokens(999_999))
            assertEquals("1M", compactTokens(1_000_000))
            assertEquals("3.3M", compactTokens(3_271_793))
            assertEquals("1.9M", compactTokens(1_900_000))
        } finally { Locale.setDefault(original) }
    }
    @Test fun localSessionUsesFinalSnapshotsAndCompletedToolsOnly() {
        val intermediate = ReplyUsage(total = 10, input = 8, cacheRead = 4)
        val final = ReplyUsage(total = 30, input = 20, cacheRead = 10)
        val history = listOf(
            LocalMessage("user", "one"),
            LocalMessage("assistant", "checking", toolCallsJson = "[]", usage = intermediate),
            LocalMessage("tool", "done", toolCallId = "a"),
            LocalMessage("assistant", "first", usage = final),
            LocalMessage("user", "two"), LocalMessage("assistant", "second", usage = final),
            LocalMessage("user", "pending"),
            LocalMessage("assistant", "checking", toolCallsJson = "[]", usage = intermediate),
        )
        val stats = history.localConversationStats(busy = true)
        assertEquals(70L, history.localConversationStats(busy = false).totalTokens)
        assertEquals(3, stats.rounds)
        assertEquals(1, stats.steps)
        assertEquals(60L, stats.totalTokens)
        assertEquals(50, stats.cacheHitPercent)
        assertNull(stats.contextPercent)
        assertNull(stats.tokensPerSecond)
    }
    @Test fun missingTurnUsageDoesNotBecomePartialTotal() {
        val stats = listOf(LocalMessage("user", "one"), LocalMessage("assistant", "done", usageTokens = 30),
            LocalMessage("user", "two"), LocalMessage("assistant", "unknown")).localConversationStats()
        assertNull(stats.totalTokens)
        assertNull(stats.cacheHitPercent)
    }
    private fun event(seq: Int, type: String, body: String) = HistoryEntry(SessionEvent(type, seq, seq * 1000L, Json.parseToJsonElement(body)))
    @Test fun remoteSessionCountsCommittedRequestsWithoutStreamDuplication() {
        val usage = """{"turn":1,"step":1,"usage":{"totalTokens":30,"inputTokens":10,"outputTokens":10,"cacheReadTokens":10,"cacheWriteTokens":0}}"""
        val history = ChatHistory(listOf(
            event(1, "user/message", """{"source":{"kind":"user"}}"""),
            event(2, "request/context", """{"contextWindow":100}"""),
            event(3, "assistant/attempt", usage),
            event(4, "assistant/message", usage),
            event(5, "assistant/message", usage),
            event(6, "user/message", """{"source":{"kind":"user"}}"""),
            event(7, "assistant/message", usage.replace("\"turn\":1", "\"turn\":2")),
        ), false)
        val stats = history.sessionStats()!!
        assertEquals(2, stats.rounds)
        assertEquals(60L, stats.totalTokens)
        assertEquals(50, stats.cacheHitPercent)
        assertEquals(20, stats.contextPercent)
        assertNull(stats.tokensPerSecond)
        assertNull(history.copy(hasMore = true).sessionStats()!!.totalTokens)
    }
}
