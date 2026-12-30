package io.github.hakunm.deepseekharness.local

import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.snapshots.SnapshotStateObserver
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class LiveRunStatsTest {
    private val oldUsage = ReplyUsage(input = 40, output = 20, total = 60,
        provider = "DeepSeek", model = "deepseek-v4-pro")
    private val history = listOf(LocalMessage("user", "old"),
        LocalMessage("assistant", "done", usage = oldUsage), LocalMessage("user", "now"))

    @Test fun reasoningOnlyPacketsAndTickerExposeEstimatesWithoutInventingKnownUsage() {
        val preview = LocalRoundPreview(1, 1)
        preview.accept(LocalMessage("assistant", "", reasoningContent = "思考".repeat(20)))
        val first = LiveLocalStats(elapsedMillis = 1000, promptEstimate = 100,
            partial = preview.preview(1, 1))
        val stats = runStats(history, first, 1000)
        assertEquals(40L, stats.liveOutputTokens)
        assertEquals(140L, stats.liveTotalTokens)
        assertEquals(40.0, stats.tokensPerSecond!!, 0.000001)
        assertTrue(stats.speedEstimated); assertTrue(stats.tokensEstimated)
        assertEquals(60L, stats.totalTokens); assertEquals(20L, stats.outputTokens)
        assertEquals(100L, stats.contextTokens); assertTrue(stats.contextEstimated)
        val tick = runStats(history, first.copy(elapsedMillis = 2000), 1000)
        assertEquals(20.0, tick.tokensPerSecond!!, 0.000001)
        assertEquals(stats.liveTotalTokens, tick.liveTotalTokens)
        preview.accept(LocalMessage("assistant", "", reasoningContent = "思考".repeat(30)))
        assertEquals(60L, runStats(history, first.copy(partial = preview.preview(1, 1)), null).liveOutputTokens)
        assertEquals(1L, estimatedTextTokens("a"))
    }

    @Test fun providerSnapshotsOverrideHeuristicAndSurviveSparseCallbacks() {
        val preview = LocalRoundPreview(1, 1)
        preview.accept(LocalMessage("assistant", "", reasoningContent = "思考".repeat(30)))
        preview.accept(LocalMessage("assistant", "", usage = ReplyUsage(input = 80, output = 7, total = 87)))
        preview.accept(LocalMessage("assistant", "answer", usage = ReplyUsage(output = 9)))
        preview.accept(LocalMessage("assistant", "answer"))
        val stats = runStats(history, LiveLocalStats(elapsedMillis = 1000,
            promptEstimate = 100, partial = preview.preview(1, 1)), 1000)
        assertEquals(9L, stats.liveOutputTokens); assertEquals(87L, stats.liveTotalTokens)
        assertEquals(9.0, stats.tokensPerSecond!!, 0.000001)
        assertEquals(80L, stats.contextTokens); assertFalse(stats.contextEstimated)
        assertFalse(stats.tokensEstimated); assertFalse(stats.speedEstimated)
        assertEquals(60L, stats.totalTokens)
    }

    @Test fun authoritativeCompletionAndSerializationContainExactUsageOnly() {
        val actual = ReplyUsage(input = 80, output = 7, total = 87,
            provider = "DeepSeek", model = "deepseek-v4-pro")
        val messages = history + LocalMessage("assistant", "answer", reasoningContent = "思考".repeat(100),
            usage = actual, usageTokens = actual.total, contextInputTokens = actual.input, elapsedMillis = 1000)
        val encoded = Json.encodeToString(messages)
        val restored = Json.decodeFromString<List<LocalMessage>>(encoded)
        val stats = runStats(restored, null, 1000)
        assertEquals(actual, restored.last().usage)
        assertEquals(147L, stats.totalTokens); assertEquals(27L, stats.outputTokens)
        assertEquals(7.0, stats.tokensPerSecond!!, 0.000001)
        assertFalse(stats.tokensEstimated); assertFalse(stats.speedEstimated)
        assertNull(stats.liveOutputTokens); assertNull(stats.liveTotalTokens)
        assertFalse(encoded.contains("liveTotalTokens")); assertFalse(encoded.contains("Estimated"))
    }

    @Test fun toolBoundariesAccumulateEachRoundOnceAndNeverRepeatPromptBetweenRounds() {
        val usage = ReplyUsageAccumulator().apply { add(ReplyUsage(input = 100, output = 10, total = 110)) }
        val messages = history + LocalMessage("assistant", "tool", toolCallsJson = "[]",
            usage = usage.checkpoint("DeepSeek", "deepseek-v4-pro")) + LocalMessage("tool", "result", toolCallId = "c")
        val between = LiveLocalStats(elapsedMillis = 1000, completedOutput = 10, completedTotal = 110,
            promptEstimate = 100, pendingRound = false)
        assertEquals(110L, runStats(messages, between, null).liveTotalTokens)
        val second = between.copy(pendingRound = true, promptEstimate = 120,
            partial = LocalMessage("assistant", "abcdefgh", reasoningContent = "思考"))
        val stats = runStats(messages, second, null)
        assertEquals(234L, stats.liveTotalTokens); assertEquals(14L, stats.liveOutputTokens)
        assertEquals(170L, stats.totalTokens) // Prior user 60 + current known round 110.
        assertEquals(14.0, stats.tokensPerSecond!!, 0.000001); assertEquals(1, stats.steps)
        val actual = ReplyUsage(input = 120, output = 6, total = 126)
        usage.add(actual)
        val completed = messages + LocalMessage("assistant", "final", usage = usage.checkpoint("DeepSeek", "deepseek-v4-pro"), elapsedMillis = 2000)
        val final = runStats(completed, null, null)
        assertEquals(296L, final.totalTokens); assertEquals(36L, final.outputTokens)
        assertEquals(8.0, final.tokensPerSecond!!, 0.000001)
    }

    @Test fun cancellationDropsDisplayEstimateAndRetainsOnlyReportedCheckpoint() {
        val accumulator = ReplyUsageAccumulator()
        val pending = accumulator.checkpoint("DeepSeek", "deepseek-v4-pro", pending = true)
        val partial = LocalMessage("assistant", "", reasoningContent = "思考".repeat(100), usage = pending, interrupted = true)
        val live = runStats(history + partial, LiveLocalStats(elapsedMillis = 1000, promptEstimate = 100,
            partial = partial.copy(usage = null)), null)
        assertEquals(200.0, live.tokensPerSecond!!, 0.000001); assertEquals(300L, live.liveTotalTokens)
        val restored = Json.decodeFromString<List<LocalMessage>>(Json.encodeToString(history + partial))
        val stopped = runStats(restored, null, null)
        assertEquals(60L, stopped.totalTokens); assertEquals(20L, stopped.outputTokens)
        assertNull(stopped.tokensPerSecond); assertNull(stopped.liveTotalTokens)
        assertNull(restored.last().usage!!.output); assertNull(restored.last().usage!!.total)
        assertTrue(stopped.usageIncomplete)
    }

    @Test fun getterReadsObserveTickerAndLatestPreviewState() {
        val live = mutableStateOf<LiveLocalStats?>(LiveLocalStats(elapsedMillis = 1000, promptEstimate = 100,
            partial = LocalMessage("assistant", "", reasoningContent = "思考".repeat(20))))
        val busy = mutableStateOf(true)
        val getter = { runStats(history, live.value.takeIf { busy.value }, 1000) }
        val observer = SnapshotStateObserver { it() }
        var invalidations = 0
        val scope = Any()
        val onChanged: (Any) -> Unit = { invalidations++ }
        observer.start()
        try {
            observer.observeReads(scope, onChanged) { assertEquals(40.0, getter().tokensPerSecond!!, 0.000001) }
            live.value = live.value!!.copy(elapsedMillis = 2000)
            Snapshot.sendApplyNotifications()
            assertEquals(1, invalidations)
            observer.observeReads(scope, onChanged) { assertEquals(20.0, getter().tokensPerSecond!!, 0.000001) }
            busy.value = false
            Snapshot.sendApplyNotifications()
            assertEquals(2, invalidations)
            assertNull(getter().liveTotalTokens); assertNull(getter().tokensPerSecond)
        } finally { observer.stop(); observer.clear() }
    }
}
