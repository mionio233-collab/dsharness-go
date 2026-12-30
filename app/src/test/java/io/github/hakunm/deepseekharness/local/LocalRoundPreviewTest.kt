package io.github.hakunm.deepseekharness.local

import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class LocalRoundPreviewTest {
    private val user = LocalMessage("user", "check")
    private val calls = """[{"id":"a","function":{"name":"read_file","arguments":"{}"}}]"""

    @Test fun queuedWakeupCannotOverwriteCompletedRoundOrNextRound() = runBlocking {
        val owner = LocalRoundPreview(7, 1)
        val updates = Channel<Unit>(Channel.CONFLATED)
        val readGate = CompletableDeferred<Unit>()
        val received = CompletableDeferred<Unit>()
        var displayed = listOf(user)
        val consumer = launch {
            for (ignored in updates) {
                received.complete(Unit)
                readGate.await() // Completion wins while a wakeup is already queued/dequeued.
                owner.preview(7, 1)?.let { displayed = listOf(user, it) }
            }
        }
        owner.accept(LocalMessage("assistant", "prefix", reasoningContent = "plan"))
        updates.send(Unit)
        received.await()
        owner.accept(LocalMessage("assistant", "prefix complete", reasoningContent = "plan complete"))
        val final = LocalMessage("assistant", "prefix complete", reasoningContent = "plan complete", toolCallsJson = calls)
        owner.close()
        displayed = listOf(user, final, LocalMessage("tool", "result", toolCallId = "a"))
        assertFalse(owner.accept(LocalMessage("assistant", "late stale callback")))
        readGate.complete(Unit)
        updates.close()
        consumer.join()
        assertEquals(final, displayed[1])
        assertEquals("tool", displayed.last().role)
        assertNull(owner.preview(7, 1))
        val next = LocalRoundPreview(7, 2)
        next.accept(LocalMessage("assistant", "next"))
        assertNull(next.preview(6, 2))
        assertNull(next.preview(7, 1))
        assertEquals("next", next.preview(7, 2)?.content)
    }

    @Test fun cumulativeTextAndReasoningSurviveShorterAndUsageOnlySnapshots() {
        val owner = LocalRoundPreview(1, 1)
        owner.accept(LocalMessage("assistant", "public prefix", reasoningContent = "separate reasoning"))
        owner.accept(LocalMessage("assistant", "public", reasoningContent = "separate"))
        owner.accept(LocalMessage("assistant", "", usage = ReplyUsage(total = 12, input = 8, output = 4)))
        val partial = owner.preview(1, 1)!!
        assertEquals("public prefix", partial.content)
        assertEquals("separate reasoning", partial.reasoningContent)
        assertEquals(12L, partial.usage?.total)
        assertEquals(partial, owner.close())
        assertNull(owner.preview(1, 1))
    }

    @Test fun publicPrefixReasoningAndKeyRemainThroughToolBoundaryAndNextRound() {
        val partial = LocalMessage("assistant", "Checking file", reasoningContent = "provider reasoning")
        val completed = partial.copy(toolCallsJson = calls)
        val toolHistory = listOf(user, completed, LocalMessage("tool", "file result", toolCallId = "a"))
        val snapshots = listOf(
            listOf(user, partial), listOf(user, completed), toolHistory,
            toolHistory + LocalMessage("assistant", "", reasoningContent = "next reasoning"),
            toolHistory + LocalMessage("assistant", "Done", reasoningContent = "next reasoning"),
        )
        val key = listOf(user).localDisplayItems(true).last().key
        snapshots.forEachIndexed { index, history ->
            val display = history.localDisplayItems(index != snapshots.lastIndex).last()
            assertEquals(key, display.key)
            assertTrue(display.message.content.startsWith("Checking file"))
            assertTrue(display.process.contains("provider reasoning"))
            assertFalse(display.message.content.contains("reasoning"))
            assertFalse(display.process.contains("Checking file"))
        }
        val final = snapshots.last().localDisplayItems().last()
        assertEquals("Checking file\n\nDone", final.message.content)
        assertTrue(final.process.contains("完成"))
        assertEquals(calls, toolHistory[1].toolCallsJson)
        assertEquals(listOf("user", "assistant", "tool"), toolHistory.map { it.role })
        assertEquals("file result", toolHistory[2].content)
        assertEquals("Done", snapshots.last().last().content) // No display aggregation in transport.
    }

    @Test fun realAssemblerUsageOnlyPacketPreservesStreamedPrefix() {
        val owner = LocalRoundPreview(1, 1)
        val displayed = mutableListOf<LocalMessage>()
        val assembler = OpenAiAssembler {
            owner.accept(it)
            displayed += owner.preview(1, 1)!!
        }
        fun packet(raw: String) = assembler.accept(Json.parseToJsonElement(raw).jsonObject)
        packet("""{"choices":[{"delta":{"content":"Hello","reasoning_content":"plan"}}]}""")
        packet("""{"choices":[],"usage":{"prompt_tokens":8}}""")
        packet("""{"choices":[{"delta":{"content":" world"},"finish_reason":"stop"}]}""")
        packet("""{"choices":[],"usage":{"completion_tokens":4,"total_tokens":12}}""")
        assertEquals(listOf("Hello", "Hello", "Hello world", "Hello world"), displayed.map { it.content })
        assertTrue(displayed.all { it.reasoningContent == "plan" })
        assertEquals("Hello world", assembler.result().assistant.content)
        assertEquals(12L, displayed.last().usage?.total)
        owner.close()
        assertNull(owner.preview(1, 1))
    }
}
