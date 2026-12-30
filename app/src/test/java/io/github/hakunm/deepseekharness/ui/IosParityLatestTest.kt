package io.github.hakunm.deepseekharness.ui

import io.github.hakunm.deepseekharness.AppLocale
import io.github.hakunm.deepseekharness.ui.chat.ChatStarterPromptEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class IosParityLatestTest {
    @Test
    fun starterPromptEngineRotatesDiverseCategoriesIconsAndAllSevenLanguages() {
        // 1. Every batch of 3 must contain 3 distinct categories, icons, and IDs
        for (seed in 1UL..25UL) {
            val batch = ChatStarterPromptEngine.sample(
                count = 3,
                language = AppLocale.SupportedLanguage.ZH_HANS,
                hour = 14,
                seed = seed,
            )
            assertEquals(3, batch.size)
            assertEquals(3, batch.map { it.category }.toSet().size)
            assertEquals(3, batch.map { it.iconKey }.toSet().size)
            assertEquals(3, batch.map { it.id }.toSet().size)
        }

        // 2. Refreshing with excludingIds must yield zero overlap with previous batch
        val first = ChatStarterPromptEngine.sample(
            count = 3,
            language = AppLocale.SupportedLanguage.ZH_HANS,
            hour = 10,
            seed = 42UL,
        )
        val second = ChatStarterPromptEngine.sample(
            count = 3,
            language = AppLocale.SupportedLanguage.ZH_HANS,
            hour = 10,
            excludingIds = first.map { it.id }.toSet(),
            seed = 42UL,
        )
        assertTrue(first.map { it.id }.toSet().intersect(second.map { it.id }.toSet()).isEmpty())

        // 3. Hot pelican prompt appears in rotations with bicycle icon and hot flag
        var sawPelican = false
        for (seed in 1UL..80UL) {
            val batch = ChatStarterPromptEngine.sample(
                count = 3,
                language = AppLocale.SupportedLanguage.ZH_HANS,
                hour = 14,
                seed = seed,
            )
            if (batch.any { it.id == "hot_pelican_bike" && it.title == "写一个鹈鹕骑自行车" && it.iconKey == "bicycle" && it.isHot }) {
                sawPelican = true
                break
            }
        }
        assertTrue("Expected featured hot pelican prompt to appear in rotations", sawPelican)

        // 4. All 7 built-in languages produce native non-empty titles and greetings
        val langs = listOf(
            AppLocale.SupportedLanguage.ZH_HANS,
            AppLocale.SupportedLanguage.ZH_HANT,
            AppLocale.SupportedLanguage.EN,
            AppLocale.SupportedLanguage.JA,
            AppLocale.SupportedLanguage.KO,
            AppLocale.SupportedLanguage.ES,
            AppLocale.SupportedLanguage.FR,
        )
        for (lang in langs) {
            val items = ChatStarterPromptEngine.sample(count = 3, language = lang, hour = 18, seed = 99UL)
            assertEquals(3, items.size)
            assertTrue(items.all { it.title.isNotBlank() && it.iconKey.isNotBlank() })
            assertTrue(ChatStarterPromptEngine.heroGreeting("Alex", lang).isNotBlank())
            assertTrue(ChatStarterPromptEngine.hotBadgeLabel(lang).isNotBlank())
        }
    }

    @Test
    fun brandResolverSeparatesClaudeStarburstFromAnthropicProvider() {
        assertEquals(
            Brand.Claude,
            BrandResolver.forModel(modelId = "claude-haiku-5.5", providerName = "Anthropic"),
        )
        assertEquals(
            Brand.Claude,
            BrandResolver.forModel(modelId = "claude-3-7-sonnet", providerName = "OpenRouter"),
        )
        assertEquals(
            Brand.Anthropic,
            BrandResolver.provider(id = "anthropic", name = "Anthropic", endpoint = "https://api.anthropic.com"),
        )
        assertEquals(
            Brand.DeepSeek,
            BrandResolver.forModel(modelId = "v4.1-flash", providerName = "CustomRelay"),
        )
    }
}
