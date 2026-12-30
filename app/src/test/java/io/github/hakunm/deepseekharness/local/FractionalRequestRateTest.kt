package io.github.hakunm.deepseekharness.local

import io.github.hakunm.deepseekharness.ui.formatTokenRate
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import java.util.Locale

class FractionalRequestRateTest {
    private fun messages(output: Long, elapsed: Long) = listOf(
        LocalMessage("user", "old"),
        LocalMessage("assistant", "old", usage = ReplyUsage(output = 9000), elapsedMillis = 1000),
        LocalMessage("user", "now"),
        LocalMessage("assistant", "reply", elapsedMillis = elapsed,
            usage = ReplyUsage(output = output, requestMillis = elapsed, generationMillis = elapsed / 2)),
    )

    @Test fun fractionalRequestAverageSurvivesLiveAndSavedHistory() {
        for ((output, elapsed, expected) in listOf(
            Triple(3L, 10000L, 0.3), Triple(1L, 100000L, 0.01),
            Triple(123L, 10000L, 12.3), Triple(0L, 1000L, 0.0),
        )) {
            val history = messages(output, elapsed)
            val live = LiveLocalStats(elapsedMillis = elapsed, partial = history.last())
            assertEquals(expected, runStats(history, live, null).tokensPerSecond!!, 0.000001)
            val encoded = Json.encodeToString(history)
            val restored = Json.decodeFromString<List<LocalMessage>>(encoded)
            assertEquals(expected, runStats(restored, null, null).tokensPerSecond!!, 0.000001)
            assertEquals(expected, restored.liveLocalConversationStats(null, null).tokensPerSecond!!, 0.000001)
            assertEquals(history, restored)
            assertFalse(encoded.contains("tokensPerSecond"))
        }
    }

    @Test fun estimatedAndCompletedLiveOutputKeepFractionalPrecision() {
        val history = messages(3, 10000).dropLast(1)
        val live = LiveLocalStats(elapsedMillis = 10000, completedOutput = 2,
            partial = LocalMessage("assistant", "abcd"))
        val stats = runStats(history, live, null)
        assertEquals(0.3, stats.tokensPerSecond!!, 0.000001)
        assertTrue(stats.speedEstimated)
        assertEquals(0.2, runStats(history, live.copy(partial = null, pendingRound = false), null).tokensPerSecond!!, 0.000001)
    }

    @Test fun invalidDurationStaysUnknownAndLargeCountsDoNotOverflow() {
        for (elapsed in listOf(0L, -1L)) {
            val history = messages(3, elapsed)
            assertNull(runStats(history, LiveLocalStats(elapsedMillis = elapsed, partial = history.last()), null).tokensPerSecond)
            assertNull(runStats(history, null, null).tokensPerSecond)
        }
        val history = messages(Long.MAX_VALUE, 1000)
        assertEquals(Long.MAX_VALUE.toDouble(), runStats(history, null, null).tokensPerSecond!!, 1.0)
        assertTrue(runStats(history, LiveLocalStats(elapsedMillis = 1000, partial = history.last()), null).tokensPerSecond!!.isFinite())
    }

    @Test fun legacyMessagesWithoutTimingMetadataStillUseElapsedRequestTime() {
        val restored = Json.decodeFromString<List<LocalMessage>>("""[
            {"role":"user","content":"hello"},
            {"role":"assistant","content":"reply","elapsedMillis":10000,"usage":{"output":3,"total":10}}
        ]""")
        assertNull(restored.last().usage!!.requestMillis)
        assertEquals(0.3, runStats(restored, null, null).tokensPerSecond!!, 0.000001)
    }

    @Test fun sharedDisplayUsesOneDecimalAndNeverRoundsTinyPositiveToZero() {
        val original = Locale.getDefault()
        try {
            for (locale in listOf(Locale.US, Locale.GERMANY)) {
                Locale.setDefault(locale)
                for ((rate, expected) in listOf(0.3 to "0.3", 0.6 to "0.6", 12.34 to "12.3",
                    12.36 to "12.4", 0.01 to "<0.1", 0.049 to "<0.1", 0.05 to "0.1", 0.0 to "0.0")) {
                    assertEquals(expected, formatTokenRate(rate))
                }
                assertNull(formatTokenRate(null))
                assertNull(formatTokenRate(Double.NaN))
                assertNull(formatTokenRate(Double.POSITIVE_INFINITY))
            }
        } finally { Locale.setDefault(original) }
    }
}
