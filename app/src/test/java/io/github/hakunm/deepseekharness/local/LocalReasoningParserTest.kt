package io.github.hakunm.deepseekharness.local

import org.junit.Assert.*
import org.junit.Test
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json

class LocalReasoningParserTest {
    private fun verify(template: String, raw: String, thought: String?, answer: String) {
        for (split in 0..raw.length) {
            val body = StringBuilder()
            val reasoning = StringBuilder()
            val parser = LocalReasoningParser(template, { body.append(it) }, { reasoning.append(it) })
            parser.accept(raw.take(split))
            assertTrue(answer.startsWith(body.toString()))
            parser.accept(raw.drop(split))
            parser.finish()
            parser.finish()
            assertEquals(answer, parser.text)
            assertEquals(thought, parser.reasoningContent)
            assertEquals(answer, body.toString())
            assertEquals(thought, reasoning.toString().takeIf { it.isNotBlank() })
        }
    }

    @Test fun everyBoundaryAndSingleCharacterDeltas() {
        verify("chatml", "<think>private</think>answer", "private", "answer")
        verify(LocalChatTemplates.GEMMA4, "<|channel>thought\nprivate<channel|>answer", "\nprivate", "answer")
        verify(LocalChatTemplates.GEMMA4, "<|channel>thought<channel|>answer", null, "answer")
        val body = StringBuilder()
        val parser = LocalReasoningParser("chatml", { body.append(it) })
        "<think>private</think>answer".forEach { parser.accept(it.toString()); assertTrue("answer".startsWith(body.toString())) }
        parser.finish()
        assertEquals("answer", body.toString())
    }

    @Test fun prefilledAndEmptyThinking() {
        verify(LocalChatTemplates.DEEPSEEK_R1, "private</think>answer", "private", "answer")
        verify("chatml", "<think>\n\n</think>answer", null, "answer")
        for (template in listOf(LocalChatTemplates.QWEN35, LocalChatTemplates.SMOLLM3)) {
            verify(template, "answer", null, "answer")
            verify(template, "<think>private</think>answer", "private", "answer")
            verify(template, "<think></think>answer", null, "answer")
        }
    }

    @Test fun ordinaryProseQuotesAndCodeStayLiteral() {
        for (text in listOf("首先，打开设置。", "Use <think> and </think> tags.", "\"<think>quoted</think>\"", "```xml\n<think>code</think>\n```", "<thing>literal")) {
            verify("chatml", text, null, text)
        }
        verify("chatml", "<think>private</think>Example: </think> <think>code</think>", "private", "Example: </think> <think>code</think>")
    }

    @Test fun cancellationRetainsBothChannelsIncludingIncompleteBoundaries() {
        verify(LocalChatTemplates.DEEPSEEK_R1, "unfinished</thi", "unfinished</thi", "")
        verify("chatml", "<think>unfinished", "unfinished", "")
        verify("chatml", "<thi", null, "<thi")
        var partial = LocalMessage("assistant", "")
        val parser = LocalReasoningParser("chatml",
            { partial = partial.copy(content = partial.content + it) },
            { partial = partial.copy(reasoningContent = partial.reasoningContent.orEmpty() + it) })
        parser.accept("<think>private</thi")
        assertEquals("", partial.content)
        parser.accept("nk>partial answer")
        parser.finish()
        val retained = retainedPartialHistory(emptyList(), partial, 100, 200).single()
        assertEquals("private", retained.reasoningContent)
        assertEquals("partial answer", retained.content)
        val final = LocalInferenceResult(parser.text, reasoningContent = parser.reasoningContent)
        val saved = LocalMessage("assistant", final.text, reasoningContent = final.reasoningContent)
        assertEquals(saved, Json.decodeFromString<LocalMessage>(Json.encodeToString(saved)))
        assertEquals(partial, saved)
    }

    @Test fun historyUsesFinalBodyAndPreservesLiteralTags() {
        val body = "Example: <think>literal</think> and <|channel>thought literal<channel|>"
        for (template in listOf(LocalChatTemplates.DEEPSEEK_R1, LocalChatTemplates.GEMMA4, LocalChatTemplates.QWEN35, LocalChatTemplates.SMOLLM3)) {
            val prompt = LocalLlamaCppClient().buildPrompt(template, listOf(
                LocalMessage("user", "question"), LocalMessage("assistant", body, reasoningContent = "private trace"),
                LocalMessage("user", "next")))
            assertTrue(prompt.contains(body))
            assertFalse(prompt.contains("private trace"))
        }
    }
}
