package io.github.hakunm.deepseekharness.local

import io.github.hakunm.deepseekharness.ui.LocalSession
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class CancelledUsageTest {
    private val round = ReplyUsage(total = 30, input = 20, output = 10, cacheRead = 8,
        cacheWrite = 2, uncachedInput = 12, model = "actual")

    @Test fun multipleRoundsThenToolCancellationSurviveSessionRestartWithoutDoubleCounting() {
        val accumulator = ReplyUsageAccumulator()
        accumulator.add(round)
        val first = LocalMessage("assistant", "checking", usage = accumulator.checkpoint("provider", "requested"), toolCallsJson = "[]")
        accumulator.add(round)
        val second = LocalMessage("assistant", "observing", usage = accumulator.checkpoint("provider", "requested"), interrupted = true, toolCallsJson = "[]")
        val history = listOf(LocalMessage("user", "task"), first, LocalMessage("tool", "masked", toolCallId = "a"), second)
        val session = LocalSession("id", "title", "requested", messages = history)
        val restored = Json.decodeFromString<LocalSession>(Json.encodeToString(session))
        assertTrue(restored.messages.last().interrupted)
        assertEquals(60L, restored.messages.localDisplayItems().last().message.usage!!.total)
        val stats = runStats(restored.messages, null, 1000)
        assertEquals(60L, stats.totalTokens)
        assertEquals(40L, stats.inputTokens)
        assertEquals(20L, stats.outputTokens)
        assertEquals(16L, stats.cacheReadTokens)
        assertEquals(4L, stats.cacheWriteTokens)
        assertEquals("provider", stats.provider)
        assertEquals("actual", stats.model)
    }

    @Test fun cancellationFlushesNewestPartialExactUsageEvenWhenLaterCallbackOmitsUsage() {
        val accumulator = ReplyUsageAccumulator()
        accumulator.add(round); accumulator.add(round)
        val checkpoint = accumulator.checkpoint("provider", "requested")
        val history = listOf(LocalMessage("user", "task"), LocalMessage("assistant", "done tools", usage = checkpoint))
        val preview = LocalRoundPreview(1, 3)
        preview.accept(LocalMessage("assistant", "search", usage = ReplyUsage(total = 9, input = 5, output = 4)))
        preview.accept(LocalMessage("assistant", "searching more", reasoningContent = "private"))
        val raw = preview.close()!! // No throttled consumer has run.
        assertEquals(9L, raw.usage!!.total)
        val usage = accumulator.checkpoint("provider", "requested", raw.usage, pending = true)
        val retained = retainedPartialHistory(history, raw.copy(usage = usage, interrupted = true), 10, 100)
        assertFalse(preview.accept(LocalMessage("assistant", "late", usage = round)))
        val restored = Json.decodeFromString<List<LocalMessage>>(Json.encodeToString(retained))
        val display = restored.localDisplayItems().last()
        assertEquals(69L, display.message.usage!!.total)
        assertEquals(24L, display.message.usage!!.output)
        assertEquals(16L, display.message.usage!!.cacheRead)
        assertTrue(display.message.interrupted)
        assertTrue(display.message.usage!!.incomplete)
        assertEquals(69L, runStats(restored, null, null).totalTokens)
        // Preview snapshots never mutate completed rounds.
        assertEquals(60L, accumulator.checkpoint("provider", "requested").total)
    }

    @Test fun sparsePartialUsageKeepsReportedFieldsAndExplicitZero() {
        val preview = LocalRoundPreview(1, 1)
        preview.accept(LocalMessage("assistant", "", usage = round))
        preview.accept(LocalMessage("assistant", "", usage = ReplyUsage(output = 0)))
        preview.accept(LocalMessage("assistant", "", usage = ReplyUsage()))
        val latest = preview.close()!!
        assertEquals(30L, latest.usage!!.total)
        assertEquals(0L, latest.usage!!.output)
        assertEquals(8L, latest.usage!!.cacheRead)
        assertEquals(2, retainedPartialHistory(listOf(LocalMessage("user", "task")), latest, 1, 1).size)
    }

    @Test fun phoneDiskProjectionMasksObservationsAndArgumentsButKeepsStoppedUsage() {
        val usage = ReplyUsageAccumulator().apply { add(round); add(round) }.checkpoint("provider", "requested")
        val calls = """[{"id":"phone","function":{"name":"phone_action","arguments":"sensitive-input"}},{"id":"file","function":{"name":"read_file","arguments":"{}"}}]"""
        val source = listOf(LocalMessage("user", "task"),
            LocalMessage("assistant", "ephemeral-screen", reasoningContent = "private-screen", toolCallsJson = calls, usage = usage, interrupted = true),
            LocalMessage("tool", "sensitive-screen", toolCallId = "phone"), LocalMessage("tool", "file-result", toolCallId = "file"))
        val projected = phoneStorageMessages(source)
        val encoded = Json.encodeToString(LocalSession("id", "title", "requested", messages = projected))
        for (secret in listOf("ephemeral-screen", "private-screen", "sensitive-screen", "sensitive-input")) assertFalse(encoded.contains(secret))
        val restored = Json.decodeFromString<LocalSession>(encoded)
        assertEquals("file-result", restored.messages.last().content)
        assertTrue(restored.messages[1].interrupted)
        assertEquals(60L, runStats(restored.messages, null, null).totalTokens)
        assertEquals("provider", restored.messages.localDisplayItems().last().message.usage!!.provider)
    }

    @Test fun absentPartialUsagePreservesCompletedCountsAndUnknowns() {
        val accumulator = ReplyUsageAccumulator()
        accumulator.add(round.copy(cacheWrite = null))
        val checkpoint = accumulator.checkpoint("provider", "requested", pending = true)
        assertEquals(30L, checkpoint.total)
        assertNull(checkpoint.cacheWrite)
        val history = listOf(LocalMessage("user", "task"), LocalMessage("assistant", "tools", usage = checkpoint),
            LocalMessage("assistant", "later partial", interrupted = true))
        assertEquals(30L, history.localDisplayItems().last().message.usage!!.total)
        assertEquals(30L, runStats(history, null, null).totalTokens)
        val unknown = ReplyUsageAccumulator().checkpoint("provider", "requested", pending = true)
        assertNull(unknown.total); assertNull(unknown.input); assertNull(unknown.output)
        assertNull(unknown.cacheRead); assertEquals("provider", unknown.provider); assertEquals("requested", unknown.model)
        val unknownStats = runStats(listOf(LocalMessage("user", "pending"), LocalMessage("assistant", "", usage = unknown)), LiveLocalStats(elapsedMillis = 1000), null)
        assertNull(unknownStats.totalTokens); assertNull(unknownStats.tokensPerSecond)
        assertEquals("provider", unknownStats.provider)
        val laterCancelled = history + LocalMessage("user", "next") + LocalMessage("assistant", "", usage = unknown, interrupted = true)
        val stats = runStats(laterCancelled, null, null)
        assertEquals(30L, stats.totalTokens)
        assertEquals(10L, stats.outputTokens)
        assertNull(stats.cacheWriteTokens)
        assertEquals("provider", stats.provider)
    }
}
