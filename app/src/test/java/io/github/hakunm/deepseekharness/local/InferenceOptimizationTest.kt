package io.github.hakunm.deepseekharness.local

import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class InferenceOptimizationTest {
    @Test fun cachedUsageSeparatesPrefillAndRequestTiming() {
        val usage = LocalInferenceStats(inputTokens = 120, outputTokens = 10, totalTokens = 130,
            countsKnown = true, cacheReadTokens = 100, loadMs = 0, promptMs = 20,
            completionMs = 200, elapsedMs = 300, backend = "Vulkan + CPU").toReplyUsage()
        assertEquals(100L, usage.cacheRead)
        assertEquals(20L, usage.uncachedInput)
        assertEquals(83, usage.cacheHitPercent)
        assertFalse(usage.localFreshContext)
        assertEquals(200L, usage.generationMillis)
        assertEquals(300L, usage.requestMillis)
        assertEquals(0L, usage.loadMillis)
    }
    @Test fun oldRecordsRemainReadableAndUnknownCountsStayUnknown() {
        val old = Json.decodeFromString<LocalInferenceStats>("""{"inputTokens":40,"countsKnown":true}""")
        assertEquals(0L, old.toReplyUsage().cacheRead)
        assertEquals(40L, old.toReplyUsage().uncachedInput)
        assertNull(old.toReplyUsage().localBackend)
        assertNull(LocalInferenceStats().toReplyUsage().cacheRead)
    }
    @Test fun visualReasonAndFallbackSurvivePersistence() {
        val usage = LocalInferenceStats(countsKnown = true, inputTokens = 50, backend = "CPU",
            fallbackReason = "No usable GPU backend device",
            cacheDisabledReason = "Image prompts require full multimodal prefill").toReplyUsage()
        val restored = Json.decodeFromString<ReplyUsage>(Json.encodeToString(usage))
        assertEquals(usage, restored)
        assertEquals(0L, restored.cacheRead)
        assertEquals(50L, restored.uncachedInput)
    }
    @Test fun conversationSwitchInvalidatesPrefixWhileModelCanStayResident() {
        assertFalse(SessionReusePolicy.replaceResident("model:4096:4", "model:4096:4"))
        assertTrue(SessionReusePolicy.clearPrefix("chat-A", "chat-B"))
        assertFalse(SessionReusePolicy.clearPrefix("chat-A", String(charArrayOf('c','h','a','t','-','A'))))
        assertTrue(SessionReusePolicy.replaceResident("model:4096:4", "model:2048:4"))
        assertTrue(SessionReusePolicy.clearPrefix(Any(), Any()))
        assertTrue(SessionReusePolicy.replaceResident(null, "model"))
    }
}
