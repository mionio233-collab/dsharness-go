package io.github.hakunm.deepseekharness.local

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test
import io.github.hakunm.deepseekharness.data.displayItems
import io.github.hakunm.deepseekharness.data.conversationStats

class LocalPresentationTest {
    private val call = """[{"id":"a","function":{"name":"read_file","arguments":"{}"}}]"""
    @Test fun toolProseAndReasoningStayInsideOneReplyPerTurn() {
        val history = listOf(LocalMessage("user", "one"),
            LocalMessage("assistant", "checking", toolCallsJson = call, reasoningContent = "reason"),
            LocalMessage("tool", "result", toolCallId = "a"), LocalMessage("assistant", "final"),
            LocalMessage("user", "two"), LocalMessage("assistant", "next"))
        val display = history.localDisplayItems()
        assertEquals(4, display.size)
        assertEquals("checking\n\nfinal", display[1].message.content)
        assertFalse(display[1].process.contains("checking"))
        assertTrue(display[1].process.contains("reason"))
        assertTrue(display[1].process.contains("result"))
        assertFalse(display[1].process.contains("final"))
        assertEquals(
            listOf(io.github.hakunm.deepseekharness.data.ProcessEntryKind.THINK,
                io.github.hakunm.deepseekharness.data.ProcessEntryKind.READ),
            display[1].processEntries.map { it.kind },
        )
        assertEquals("next", display[3].message.content)
        assertEquals("", display[3].process)
        assertEquals(call, history[1].toolCallsJson)
    }
    @Test fun pendingTurnKeepsKeyAndProgressAcrossToolRounds() {
        val user = LocalMessage("user", "one")
        val pending = listOf(user).localDisplayItems(true).last()
        val tool = listOf(user, LocalMessage("assistant", "checking", toolCallsJson = call)).localDisplayItems(true).last()
        val done = listOf(user, LocalMessage("assistant", "checking", toolCallsJson = call),
            LocalMessage("tool", "ok", toolCallId = "a"), LocalMessage("assistant", "done")).localDisplayItems().last()
        assertEquals(pending.index, tool.index)
        assertEquals(tool.index, done.index)
        assertEquals(pending.key, tool.key)
        assertEquals(tool.key, done.key)
        assertEquals("checking", tool.message.content)
        assertEquals("checking\n\ndone", done.message.content)
        assertTrue(tool.process.contains("执行中"))
        assertTrue(done.process.contains("完成"))
        assertFalse(done.streaming)
    }
    @Test fun usageAggregatesOncePerRoundAndSurvivesRestore() {
        val detail = responseUsageDetails(Json.parseToJsonElement("""{"model":"actual","usage":{"prompt_tokens":20,"completion_tokens":10,"prompt_tokens_details":{"cached_tokens":12}}}""").jsonObject, false)
        assertEquals(30L, detail.total)
        assertEquals(8L, detail.uncachedInput)
        val accumulator = ReplyUsageAccumulator()
        accumulator.add(detail); accumulator.add(detail)
        val usage = accumulator.snapshot("provider", "requested")
        assertEquals(60L, usage.total)
        assertEquals(24L, usage.cacheRead)
        assertNull(usage.cacheWrite)
        assertEquals("actual", usage.model)
        val message = LocalMessage("assistant", "done", usage = usage)
        assertEquals(message, Json.decodeFromString<LocalMessage>(Json.encodeToString(message)))
        accumulator.add(ReplyUsage())
        assertNull(accumulator.snapshot("provider", "requested").total)
    }
    @Test fun remoteReasoningOnlyAndUnknownTotalsAreNotFabricated() {
        val event = io.github.hakunm.deepseekharness.data.SessionEvent("assistant/message", 1, 1234,
            Json.parseToJsonElement("""{"usage":{"outputTokens":7,"cacheReadTokens":12},"message":{"content":[{"type":"reasoning","text":"thinking"}]}}"""))
        val history = io.github.hakunm.deepseekharness.data.ChatHistory(
            listOf(io.github.hakunm.deepseekharness.data.HistoryEntry(event)), false)
        val items = history.displayItems()
        assertEquals("", items.single().body)
        assertEquals("thinking", items.single().reasoningBody)
        val stats = history.conversationStats()!!
        assertNull(stats.totalTokens)
        assertNull(stats.provider)
        assertNull(stats.model)
        assertEquals(7L, stats.outputTokens)
    }
    @Test fun emptyToolArraysKeepProgressivePublicTextInMainBody() {
        for (raw in listOf(null, "[]", " [ ] ")) {
            val user = LocalMessage("user", "one")
            val pending = listOf(user).localDisplayItems(true).last()
            for (text in listOf("H", "Hello", "Hello world")) {
                val assistant = LocalMessage("assistant", text, toolCallsJson = raw, reasoningContent = "provider reasoning")
                val display = listOf(user, assistant).localDisplayItems(true).last()
                assertEquals(pending.index, display.index)
                assertEquals(text, display.message.content)
                assertFalse(display.process.contains(text))
                assertTrue(display.process.contains("provider reasoning"))
                assertTrue(display.streaming)
                assertEquals(raw, assistant.toolCallsJson)
            }
        }
    }

    @Test fun actionsFollowOnlyTheSubmittedTurnFromQueueThroughTermination() {
        val previous = listOf(LocalMessage("user", "old"), LocalMessage("assistant", "done", runStatus = "completed"))
        // A queued task has not appended its user message yet; the previous reply stays usable.
        assertTrue(previous.localDisplayItems(true, activeTurnIndex = 2).all { it.actionsVisible })
        val waiting = previous + LocalMessage("user", "new", timestampMillis = 1234)
        val beforeChunk = waiting.localDisplayItems(true, activeTurnIndex = 2)
        assertEquals(listOf(true, true, false, false), beforeChunk.map { it.actionsVisible })
        assertEquals(1234L, beforeChunk[2].message.timestampMillis)
        val partial = waiting + LocalMessage("assistant", "partial", runStatus = "running", toolCallsJson = call)
        assertEquals(listOf(true, true, false, false), partial.localDisplayItems(true, 2).map { it.actionsVisible })
        for (status in listOf("completed", "cancelled", "interrupted", "failed")) {
            val ended = waiting + partial.last().copy(runStatus = status)
            assertTrue(ended.localDisplayItems(false, null).all { it.actionsVisible })
        }
        // Editing/retrying an existing turn hides both sides at admission.
        assertTrue(previous.localDisplayItems(true, 0).none { it.actionsVisible })
        // A busy session with no submitted turn must not hide historical controls.
        assertTrue(previous.localDisplayItems(true, null).all { it.actionsVisible })
    }

    @Test fun reasoningOnlyReplyIsRetained() {
        val display = listOf(LocalMessage("user", "one"), LocalMessage("assistant", "", reasoningContent = "thinking")).localDisplayItems()
        assertEquals(2, display.size)
        assertEquals("thinking", display.last().process)
    }
}
