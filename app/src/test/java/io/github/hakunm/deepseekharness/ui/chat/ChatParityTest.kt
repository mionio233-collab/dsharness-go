package io.github.hakunm.deepseekharness.ui.chat

import io.github.hakunm.deepseekharness.AppLocale
import io.github.hakunm.deepseekharness.data.ChatDisplayItem
import io.github.hakunm.deepseekharness.data.ChatItemKind
import io.github.hakunm.deepseekharness.local.LocalChatClient
import io.github.hakunm.deepseekharness.local.LocalMessage
import io.github.hakunm.deepseekharness.local.LocalProtocol
import io.github.hakunm.deepseekharness.local.LocalProvider
import io.github.hakunm.deepseekharness.local.reasoningRequestFields
import io.github.hakunm.deepseekharness.markdown.AttachedFormula
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatParityTest {

    @Test
    fun dictationMergerIsCjkAwareAndPreservesDraftOnSilentStop() {
        assertEquals("已有草稿", DictationTextMerger.merge("已有草稿", "   "))
        assertEquals("你好世界", DictationTextMerger.merge("你好", "世界"))
        assertEquals("hello world", DictationTextMerger.merge("hello", "world"))
        assertEquals("hello，世界", DictationTextMerger.merge("hello", "，世界"))
        assertEquals("计算结果(x)", DictationTextMerger.merge("计算结果(", "x)"))
    }

    @Test
    fun followUpAdvisorAdaptsToCodeStructuredAndGeneralReplies() {
        val codeChips = ChatFollowUpAdvisor.suggestions("```kotlin\nfun a() {}\n```", AppLocale.SupportedLanguage.ZH_HANS)
        assertTrue(codeChips.any { it.contains("代码") || it.contains("测试") })

        val structChips = ChatFollowUpAdvisor.suggestions("## 方案\n- 第一步\n- 第二步", AppLocale.SupportedLanguage.ZH_HANS)
        assertTrue(structChips.any { it.contains("3 条") || it.contains("下一步") })

        val enChips = ChatFollowUpAdvisor.suggestions("Simple explanation.", AppLocale.SupportedLanguage.EN)
        assertTrue(enChips.isNotEmpty() && enChips.all { it.all { c -> c.code < 128 } })
    }

    @Test
    fun actionBarPolicyShowsActionsOnlyOnFinalCompletedAssistantInTurn() {
        val items = listOf(
            ChatDisplayItem(id = "u1", seq = 1, kind = ChatItemKind.USER, body = "Q1"),
            ChatDisplayItem(id = "a1", seq = 2, kind = ChatItemKind.ASSISTANT, body = "Step 1", actionsVisible = true),
            ChatDisplayItem(id = "a2", seq = 3, kind = ChatItemKind.ASSISTANT, body = "Final 1", actionsVisible = true),
            ChatDisplayItem(id = "u2", seq = 4, kind = ChatItemKind.USER, body = "Q2"),
            ChatDisplayItem(id = "a3", seq = 5, kind = ChatItemKind.ASSISTANT, body = "Tail", actionsVisible = true),
        )
        val streaming = ChatMessageActionBarPolicy.applyToRemoteItems(items, isCurrentlyStreaming = true)
        assertFalse(streaming[1].actionsVisible)
        assertTrue(streaming[2].actionsVisible)
        assertFalse(streaming[4].actionsVisible)

        val idle = ChatMessageActionBarPolicy.applyToRemoteItems(items, isCurrentlyStreaming = false)
        assertFalse(idle[1].actionsVisible)
        assertTrue(idle[2].actionsVisible)
        assertTrue(idle[4].actionsVisible)
    }

    @Test
    fun toolMentionMatchesPrefixAndAppliesSelection() {
        val all = ToolMentionOption.matchQuery("请帮我 @")
        assertTrue(all.size >= 4)
        val filtered = ToolMentionOption.matchQuery("试试 @can")
        assertEquals(1, filtered.size)
        assertEquals("canvas", filtered.first().trigger)
        assertEquals("试试 @Canvas ", ToolMentionOption.applySelection("试试 @can", filtered.first()))
        // Email address must NOT trigger mention popup
        assertTrue(ToolMentionOption.matchQuery("email foo@bar.com").isEmpty())
    }

    @Test
    fun offReasoningEffortMapsBroadlyAcrossModelFamilies() {
        val ds = LocalProvider("ds", "DeepSeek", LocalProtocol.OpenAI, "https://api.deepseek.com/v1", "k")
        assertEquals("disabled", ds.reasoningRequestFields("deepseek-v4", "off")["thinking"]?.jsonObject?.get("type")?.jsonPrimitive?.content)
        assertEquals("disabled", ds.reasoningRequestFields("glm-5", "off")["thinking"]?.jsonObject?.get("type")?.jsonPrimitive?.content)
        assertEquals("none", ds.reasoningRequestFields("glm-5", "off")["reasoning_effort"]?.jsonPrimitive?.content)
        assertEquals(false, ds.reasoningRequestFields("qwen3-235b", "off")["enable_thinking"]?.jsonPrimitive?.booleanOrNull)
        assertEquals("none", ds.reasoningRequestFields("gemini-2.5-pro", "off")["reasoning_effort"]?.jsonPrimitive?.content)
        assertEquals("none", ds.reasoningRequestFields("gpt-5", "off")["reasoning_effort"]?.jsonPrimitive?.content)
    }

    @Test
    fun chatClientSerializesAttachedFormulasAndFastBoost() = runBlocking {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody("""{"choices":[{"message":{"content":"ok"}}]}"""))
        server.start()
        try {
            val provider = LocalProvider("p", "Test", LocalProtocol.OpenAI, server.url("/v1").toString(), "k")
            val userMsg = LocalMessage(
                role = "user",
                content = "请化简",
                attachedFormulas = listOf(AttachedFormula(latex = "\\frac{x^2-1}{x-1}")),
            )
            val result = LocalChatClient().completeWithTools(
                provider = provider,
                model = "gpt-4o",
                messages = listOf(userMsg),
                fastBoost = true,
            )
            assertTrue(result.isSuccess)
            val body = Json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
            assertEquals(0.35, body["temperature"]?.jsonPrimitive?.doubleOrNull ?: -1.0, 0.01)
            assertNull(body["stream_options"])
            val sentContent = body["messages"]!!.jsonArray
                .last { it.jsonObject["role"]!!.jsonPrimitive.content == "user" }
                .jsonObject["content"]!!.jsonPrimitive.content
            assertTrue(sentContent.contains("请化简"))
            assertTrue(sentContent.contains("$$\n\\frac{x^2-1}{x-1}\n$$"))
        } finally {
            server.shutdown()
        }
    }
}
