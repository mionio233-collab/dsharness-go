package io.github.hakunm.deepseekharness.local

import io.github.hakunm.deepseekharness.markdown.AttachedFormula
import io.github.hakunm.deepseekharness.ui.chat.ChatQueueController
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AnthropicAndLlamaParityTest {

    private fun anthropicProvider(baseUrl: String) = LocalProvider(
        id = "anthropic-test",
        name = "Anthropic",
        protocol = LocalProtocol.Anthropic,
        baseUrl = baseUrl,
        apiKey = "sk-ant-test",
    )

    @Test
    fun anthropicCompleteWithToolsStreamsThinkingTextToolUseAndMergesToolResults() = runBlocking {
        MockWebServer().use { server ->
            val sseBody = listOf(
                "event: message_start",
                """data: {"type":"message_start","message":{"id":"msg_1","usage":{"input_tokens":120,"cache_read_input_tokens":10}}}""",
                "",
                "event: content_block_start",
                """data: {"type":"content_block_start","index":0,"content_block":{"type":"thinking","thinking":""}}""",
                "",
                "event: content_block_delta",
                """data: {"type":"content_block_delta","index":0,"delta":{"type":"thinking_delta","thinking":"Step 1. "}}""",
                "",
                "event: content_block_start",
                """data: {"type":"content_block_start","index":1,"content_block":{"type":"text","text":""}}""",
                "",
                "event: content_block_delta",
                """data: {"type":"content_block_delta","index":1,"delta":{"type":"text_delta","text":"Checking file."}}""",
                "",
                "event: content_block_start",
                """data: {"type":"content_block_start","index":2,"content_block":{"type":"tool_use","id":"toolu_01","name":"read_file","input":{}}}""",
                "",
                "event: content_block_delta",
                """data: {"type":"content_block_delta","index":2,"delta":{"type":"input_json_delta","partial_json":"{\"path\":\"a.txt\"}"}}""",
                "",
                "event: message_delta",
                """data: {"type":"message_delta","delta":{"stop_reason":"tool_use"},"usage":{"output_tokens":45}}""",
                "",
                "event: message_stop",
                """data: {"type":"message_stop"}""",
                "",
            ).joinToString("\n")
            server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream").setBody(sseBody))
            server.start()

            val toolsJson = """[{"type":"function","function":{"name":"read_file","description":"Read file","parameters":{"type":"object","properties":{"path":{"type":"string"}},"required":["path"]}}}]"""
            val messages = listOf(
                LocalMessage("system", "Be precise."),
                LocalMessage(
                    role = "user",
                    content = "Solve this",
                    attachedFormulas = listOf(AttachedFormula(id = "f1", latex = """\int_0^1 x^2 dx""")),
                ),
                LocalMessage(
                    role = "assistant",
                    content = "Running tools",
                    toolCallsJson = """[{"id":"t1","type":"function","function":{"name":"read_file","arguments":"{\"path\":\"x\"}"}},{"id":"t2","type":"function","function":{"name":"read_file","arguments":"{\"path\":\"y\"}"}}]""",
                ),
                LocalMessage("tool", "result-1", toolCallId = "t1"),
                LocalMessage("tool", "result-2", toolCallId = "t2"),
            )

            val progressUpdates = mutableListOf<LocalMessage>()
            val result = LocalChatClient().completeWithTools(
                provider = anthropicProvider(server.url("/v1").toString().trimEnd('/')),
                model = "claude-sonnet-4-5",
                messages = messages,
                effort = "high",
                toolsJson = toolsJson,
                onProgress = { progressUpdates += it },
            ).getOrThrow()

            assertEquals("Checking file.", result.content)
            assertEquals("Step 1. ", result.assistant.reasoningContent)
            assertEquals(1, result.toolCalls.size)
            assertEquals("toolu_01", result.toolCalls[0].id)
            assertEquals("read_file", result.toolCalls[0].name)
            assertEquals("""{"path":"a.txt"}""", result.toolCalls[0].arguments)
            assertNotNull(result.assistant.toolCallsJson)
            assertEquals(175L, result.usageTokens)
            assertTrue(progressUpdates.any { it.content == "Checking file." })

            val recorded = server.takeRequest()
            val reqJson = Json.parseToJsonElement(recorded.body.readUtf8()).jsonObject
            assertEquals(true, reqJson["stream"]?.jsonPrimitive?.content?.toBoolean())

            // Thinking budget & max_tokens > budget_tokens
            val thinking = reqJson["thinking"]!!.jsonObject
            assertEquals("enabled", thinking["type"]!!.jsonPrimitive.content)
            val budgetTokens = thinking["budget_tokens"]!!.jsonPrimitive.int
            val maxTokens = reqJson["max_tokens"]!!.jsonPrimitive.int
            assertTrue("max_tokens ($maxTokens) must exceed budget_tokens ($budgetTokens)", maxTokens > budgetTokens)

            // Tools translated to Anthropic format
            val reqTools = reqJson["tools"]!!.jsonArray
            assertEquals(1, reqTools.size)
            assertEquals("read_file", reqTools[0].jsonObject["name"]!!.jsonPrimitive.content)
            assertNotNull(reqTools[0].jsonObject["input_schema"])

            // User attachedFormulas expanded & consecutive tool_result messages merged into single user message
            val reqMsgs = reqJson["messages"]!!.jsonArray
            assertEquals(3, reqMsgs.size)
            val firstUserText = reqMsgs[0].jsonObject["content"]!!.jsonPrimitive.content
            assertTrue(firstUserText.contains("""\int_0^1 x^2 dx"""))
            assertTrue(firstUserText.contains("Solve this"))

            val toolResultTurn = reqMsgs[2].jsonObject
            assertEquals("user", toolResultTurn["role"]!!.jsonPrimitive.content)
            val resultBlocks = toolResultTurn["content"]!!.jsonArray
            assertEquals(2, resultBlocks.size)
            assertEquals("tool_result", resultBlocks[0].jsonObject["type"]!!.jsonPrimitive.content)
            assertEquals("t1", resultBlocks[0].jsonObject["tool_use_id"]!!.jsonPrimitive.content)
            assertEquals("t2", resultBlocks[1].jsonObject["tool_use_id"]!!.jsonPrimitive.content)
        }
    }

    @Test
    fun llamaToolProtocolExpandsAttachedFormulasForOnDeviceModels() {
        val formulaOnly = LocalMessage(
            role = "user",
            content = "",
            attachedFormulas = listOf(AttachedFormula(id = "f1", latex = "E = mc^2")),
        )
        val withPrompt = LocalMessage(
            role = "user",
            content = "Explain this",
            attachedFormulas = listOf(AttachedFormula(id = "f2", latex = "a^2 + b^2 = c^2")),
        )
        val expanded = LlamaToolProtocol.promptHistory(listOf(formulaOnly, withPrompt))
        assertEquals("$$\nE = mc^2\n$$", expanded[0].content)
        assertTrue(expanded[0].attachedFormulas.isEmpty())
        assertEquals("$$\na^2 + b^2 = c^2\n$$\n\nExplain this", expanded[1].content)
        assertTrue(expanded[1].attachedFormulas.isEmpty())
    }

    @Test
    fun chatQueuePreservesRawTextAndMigratesDraftSession() {
        val draftKey = "local:draft-test-migrate"
        val realKey = "local:real-session-123"
        assertTrue(
            ChatQueueController.enqueue(
                sessionKey = draftKey,
                text = "[公式 ×2] 请帮我化简",
                attachedFormulas = listOf(AttachedFormula(id = "f1", latex = "x^2")),
            ),
        )
        assertTrue(
            ChatQueueController.enqueue(
                sessionKey = draftKey,
                text = "",
                attachedFormulas = listOf(AttachedFormula(id = "f2", latex = "y^2")),
            ),
        )

        ChatQueueController.migrateSession(draftKey, realKey)
        assertTrue(ChatQueueController.state.value.forSession(draftKey).isEmpty())
        val migrated = ChatQueueController.state.value.forSession(realKey)
        assertEquals(2, migrated.size)

        val p1 = ChatQueueController.peekPayload(migrated[0].id)
        val p2 = ChatQueueController.peekPayload(migrated[1].id)
        assertEquals("[公式 ×2] 请帮我化简", p1?.rawText)
        assertEquals("", p2?.rawText)
        assertEquals(1, p2?.attachedFormulas?.size)

        ChatQueueController.remove(realKey, migrated[0].id)
        ChatQueueController.remove(realKey, migrated[1].id)
    }
}
