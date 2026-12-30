package io.github.hakunm.deepseekharness.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BrandResolverTest {
    @Test fun endpointOverridesNamesAndProtocolAssumptions() {
        assertEquals(Brand.DeepSeek, BrandResolver.provider("custom", "OpenAI", "https://API.DEEPSEEK.COM/v1"))
        assertEquals(Brand.OpenAI, BrandResolver.provider("custom", "Work", "https://api.openai.com/v1"))
        assertEquals(Brand.Anthropic, BrandResolver.provider("custom", "Work", "https://api.anthropic.com"))
        listOf("https://example.org/v1", "https://api.openai.com.example.org", "https://api.openai.com@example.org", "not a URL", "https://").forEach {
            assertNull(it, BrandResolver.provider("openai", "OpenAI", it))
        }
    }

    @Test fun aliasesApplyOnlyWithoutAnEndpoint() {
        assertEquals(Brand.OpenAI, BrandResolver.provider("custom", "Open AI", ""))
        assertNull(BrandResolver.provider("custom", "My OpenAI proxy", ""))
    }

    @Test fun familiesUseExplicitOwners() {
        assertEquals(Brand.HuggingFace, BrandResolver.family("SmolLM"))
        assertEquals(Brand.Meta, BrandResolver.family("Llama"))
        assertEquals(Brand.Microsoft, BrandResolver.family("Phi"))
        assertEquals(Brand.DeepSeek, BrandResolver.family("DeepSeek"))
        assertEquals(Brand.Qwen, BrandResolver.family("Qwen"))
        assertEquals(Brand.Gemma, BrandResolver.family("Gemma"))
        assertEquals(Brand.Mistral, BrandResolver.family("Mistral"))
        assertNull(BrandResolver.family("Custom"))
    }
}
