package io.github.hakunm.deepseekharness.local

import io.github.hakunm.deepseekharness.ui.testLocalProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Live end-to-end verification of Android's Kotlin LocalChatClient, ModelDiscovery,
 * reasoning efforts, tool calling, and LocalImageClient against an OpenAI-compatible endpoint.
 * Gated behind VISION_TEST_BASE_URL + VISION_TEST_API_KEY env vars so CI & offline builds stay clean.
 */
class VisionApiLiveVerificationTest {

    private fun configuredProvider(): LocalProvider? {
        val baseUrl = System.getenv("VISION_TEST_BASE_URL")?.trim().orEmpty()
        val apiKey = System.getenv("VISION_TEST_API_KEY")?.trim().orEmpty()
        if (baseUrl.isEmpty() || apiKey.isEmpty()) return null
        return LocalProvider(
            id = "vision-live",
            name = "Vision",
            protocol = LocalProtocol.OpenAI,
            baseUrl = normalizeBaseUrl(baseUrl),
            apiKey = apiKey,
        )
    }

    @Test
    fun liveModelsDiscoveryStreamingReasoningToolsAndImageClient() = runBlocking {
        val base = configuredProvider()
        assumeTrue("Set VISION_TEST_BASE_URL and VISION_TEST_API_KEY to run live API verification", base != null)
        val initial = base!!

        // 1. Model Discovery & metadata parsing (/v1/models)
        val discovery = testLocalProvider(initial).getOrThrow()
        assertTrue("Expected >= 10 models from /v1/models", discovery.ids.size >= 10)
        val provider = initial.withDiscovery(discovery).copy(models = discovery.ids, defaultModel = discovery.ids.first())
        val chatModel = discovery.ids.firstOrNull { it.contains("deepseek-v4.1-flash", ignoreCase = true) }
            ?: discovery.ids.first { !MediaModelFilter.image(it) }
        val efforts = provider.reasoningEfforts(chatModel)
        assertTrue("Expected 5-tier efforts including Off & Max, got $efforts", "Off" in efforts && "Max" in efforts)
        assertNotNull("Expected context limit metadata for $chatModel", provider.resolveContextLimit(chatModel))

        val client = LocalChatClient()

        // 2. Streaming SSE + reasoning_content + LaTeX + usage (effort=Low)
        var progressEvents = 0
        val streamResult = client.completeWithTools(
            provider = provider,
            model = chatModel,
            messages = listOf(LocalMessage("user", "用一句话解释欧拉公式，并给出 LaTeX 行内公式。")),
            effort = "Low",
            maxTokensOverride = 200,
            onProgress = { progressEvents++ },
        ).getOrThrow()
        assertTrue("Expected streaming progress callbacks", progressEvents >= 1)
        assertTrue("Expected non-empty content", streamResult.content.isNotBlank())
        assertFalse("Expected true SSE streaming, not buffered JSON", streamResult.assistant.bufferedResponse)

        // 3. Effort = Off
        val offResult = client.completeWithTools(
            provider = provider,
            model = chatModel,
            messages = listOf(LocalMessage("user", "Reply with OK only.")),
            effort = "Off",
            maxTokensOverride = 40,
        ).getOrThrow()
        assertTrue("Expected reply with effort=Off", offResult.content.isNotBlank())

        // 4. Effort = Max with reasoning_content
        val maxResult = client.completeWithTools(
            provider = provider,
            model = chatModel,
            messages = listOf(LocalMessage("user", "17 * 23 = ? Only give the number.")),
            effort = "Max",
            maxTokensOverride = 160,
        ).getOrThrow()
        assertTrue("Expected answer containing 391, got: ${maxResult.content}", maxResult.content.contains("391"))
        assertTrue("Expected reasoning_content at effort=Max", !maxResult.assistant.reasoningContent.isNullOrBlank())

        // 5. Function Tool Calling + Tool Roundtrip
        val toolsSchema = """[{"type":"function","function":{"name":"search_places","description":"Search nearby places","parameters":{"type":"object","properties":{"query":{"type":"string"},"city":{"type":"string"}},"required":["query"]}}}]"""
        val toolTurn = client.completeWithTools(
            provider = provider,
            model = chatModel,
            messages = listOf(LocalMessage("user", "帮我调用 search_places 搜索上海陆家嘴附近的咖啡馆")),
            effort = "Low",
            toolsJson = toolsSchema,
            maxTokensOverride = 180,
        ).getOrThrow()
        assertTrue("Expected search_places tool call, got ${toolTurn.toolCalls}", toolTurn.toolCalls.any { it.name == "search_places" })
        val firstCall = toolTurn.toolCalls.first()
        val followUpTurn = client.completeWithTools(
            provider = provider,
            model = chatModel,
            messages = listOf(
                LocalMessage("user", "帮我调用 search_places 搜索上海陆家嘴附近的咖啡馆"),
                toolTurn.assistant,
                LocalMessage("tool", """{"places":[{"name":"Manner Coffee 陆家嘴店","rating":4.8}]}""", toolCallId = firstCall.id),
            ),
            effort = "Low",
            toolsJson = toolsSchema,
            maxTokensOverride = 160,
        ).getOrThrow()
        assertTrue("Expected synthesized final answer after tool call", followUpTurn.content.contains("Manner"))

        // 6. Multimodal Image Generation via LocalImageClient (if image model available)
        val imageModel = discovery.ids.firstOrNull { MediaModelFilter.image(it) }
        if (imageModel != null && System.getenv("VISION_TEST_SKIP_IMAGE") != "1") {
            val imageBytes = LocalImageClient().generate(provider, imageModel, "Minimalist glass blue whale icon on pure white background")
            assertTrue("Expected valid non-empty image bytes (> 4KB), got ${imageBytes.size}", imageBytes.size > 4096)
            assertEquals("Expected PNG/JPEG/WEBP magic bytes", true,
                (imageBytes[0] == 0x89.toByte() && imageBytes[1] == 0x50.toByte()) ||
                    (imageBytes[0] == 0xFF.toByte() && imageBytes[1] == 0xD8.toByte()) ||
                    (imageBytes[0] == 0x52.toByte() && imageBytes[1] == 0x49.toByte()),
            )
        }
    }
}
