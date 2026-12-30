package io.github.hakunm.deepseekharness.local

import kotlinx.serialization.json.Json
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import org.junit.Assert.*
import org.junit.Test

class LocalGgufStatsTest {
    private fun measured() = LocalInferenceStats(inputTokens = 28, outputTokens = 24,
        totalTokens = 52, elapsedMs = 4000, promptMs = 500, completionMs = 2000,
        countsKnown = true, modelName = "Qwen")
    private fun messages(usage: ReplyUsage?, duration: Long? = 4000, interrupted: Boolean = false) = listOf(
        LocalMessage("user", "hello"), LocalMessage("assistant", "reply", usage = usage,
            elapsedMillis = duration, interrupted = interrupted))

    @Test fun freshContextMappingAndPersistence() {
        val usage = measured().toReplyUsage()
        assertEquals(52L, usage.total)
        assertEquals(28L, usage.uncachedInput)
        assertEquals(0L, usage.cacheRead)
        assertEquals(0, usage.cacheHitPercent)
        assertNull(usage.cacheWrite)
        assertEquals(2000L, usage.generationMillis)
        assertEquals(usage, Json.decodeFromString<ReplyUsage>(Json.encodeToString(usage)))
        assertTrue(usage.localFreshContext)
    }

    @Test fun requestAverageUsesWholeRequestAndSurvivesReload() {
        val saved = Json.decodeFromString<List<LocalMessage>>(Json.encodeToString(messages(measured().toReplyUsage())))
        assertEquals(6.0, runStats(saved, null, 2048).tokensPerSecond!!, 0.000001)
        val live = LiveLocalStats(elapsedMillis = 4000, partial = saved.last())
        val stats = runStats(saved, live, 2048)
        assertEquals(6.0, stats.tokensPerSecond!!, 0.000001)
        assertEquals(24L, stats.liveOutputTokens)
        assertFalse(stats.speedEstimated)
        assertFalse(stats.tokensEstimated)
    }

    @Test fun unknownOldDataAndZeroDurationStayUnknown() {
        assertNull(runStats(messages(null, null), null, null).tokensPerSecond)
        assertNull(runStats(messages(measured().toReplyUsage(), 0), null, null).tokensPerSecond)
        val old = Json.decodeFromString<ReplyUsage>("{\"total\":52}")
        assertFalse(old.localFreshContext)
        assertNull(old.requestMillis)
        assertNull(old.cacheRead)
        assertNull(LocalInferenceStats().toReplyUsage(true).input)
        assertNull(LocalInferenceStats().toReplyUsage(true).cacheRead)
    }

    @Test fun cancelledKnownOutputUsesElapsedAndDoesNotReusePreviousTurn() {
        val usage = measured().toReplyUsage(incomplete = true)
        val history = messages(measured().toReplyUsage()) + messages(usage, 8000, true)
        assertEquals(3.0, runStats(history, null, null).tokensPerSecond!!, 0.000001)
        assertTrue(runStats(history, null, null).usageIncomplete)
        assertNull(usage.cacheHitPercent)
    }
}
