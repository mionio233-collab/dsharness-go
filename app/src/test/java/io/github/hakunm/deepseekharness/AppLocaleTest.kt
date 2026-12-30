package io.github.hakunm.deepseekharness

import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class AppLocaleTest {
    private val context: Context
        get() = RuntimeEnvironment.getApplication()

    @Test
    fun supportedLanguageTagParsingHandlesAllSevenLanguagesAndRegions() {
        assertEquals(8, AppLocale.SupportedLanguage.entries.size)
        assertEquals(AppLocale.SupportedLanguage.SYSTEM, AppLocale.SupportedLanguage.fromTag("system"))
        assertEquals(AppLocale.SupportedLanguage.SYSTEM, AppLocale.SupportedLanguage.fromTag(""))
        assertEquals(AppLocale.SupportedLanguage.ZH_HANS, AppLocale.SupportedLanguage.fromTag("zh-CN"))
        assertEquals(AppLocale.SupportedLanguage.ZH_HANS, AppLocale.SupportedLanguage.fromTag("zh-Hans"))
        assertEquals(AppLocale.SupportedLanguage.ZH_HANT, AppLocale.SupportedLanguage.fromTag("zh-Hant"))
        assertEquals(AppLocale.SupportedLanguage.ZH_HANT, AppLocale.SupportedLanguage.fromTag("zh-TW"))
        assertEquals(AppLocale.SupportedLanguage.ZH_HANT, AppLocale.SupportedLanguage.fromTag("zh-HK"))
        assertEquals(AppLocale.SupportedLanguage.EN, AppLocale.SupportedLanguage.fromTag("en-US"))
        assertEquals(AppLocale.SupportedLanguage.JA, AppLocale.SupportedLanguage.fromTag("ja-JP"))
        assertEquals(AppLocale.SupportedLanguage.KO, AppLocale.SupportedLanguage.fromTag("ko-KR"))
        assertEquals(AppLocale.SupportedLanguage.ES, AppLocale.SupportedLanguage.fromTag("es-MX"))
        assertEquals(AppLocale.SupportedLanguage.FR, AppLocale.SupportedLanguage.fromTag("fr-CA"))
        assertEquals(AppLocale.SupportedLanguage.EN, AppLocale.SupportedLanguage.fromTag("de-DE"))
    }

    @Test
    fun wrapLoadsRealTranslatedAndroidResourcesForAllSevenLanguages() {
        val explicitTags = listOf("zh-CN", "zh-Hant", "en", "ja", "ko", "es", "fr")
        val settingsByLang = mutableMapOf<String, String>()
        val followSystemByLang = mutableMapOf<String, String>()

        for (tag in explicitTags) {
            AppLocale.set(context, tag)
            val wrapped = AppLocale.wrap(context)
            val settings = wrapped.getString(R.string.settings)
            val followSystem = wrapped.getString(R.string.language_system)
            val connection = wrapped.getString(R.string.connection)
            assertTrue("settings blank for $tag", settings.isNotBlank())
            assertTrue("language_system blank for $tag", followSystem.isNotBlank())
            assertTrue("connection blank for $tag", connection.isNotBlank())
            settingsByLang[tag] = settings
            followSystemByLang[tag] = followSystem
        }

        // Verify distinct localized values across languages
        AppLocale.set(context, "zh-CN")
        assertEquals("语言", AppLocale.wrap(context).getString(R.string.language))
        AppLocale.set(context, "en")
        assertEquals("Language", AppLocale.wrap(context).getString(R.string.language))
        assertNotEquals(settingsByLang["zh-CN"], settingsByLang["zh-Hant"])
        assertNotEquals(settingsByLang["en"], settingsByLang["ja"])
        assertNotEquals(settingsByLang["en"], settingsByLang["ko"])
        assertNotEquals(settingsByLang["en"], settingsByLang["es"])
        assertNotEquals(settingsByLang["en"], settingsByLang["fr"])
        assertEquals(7, followSystemByLang.values.toSet().size)

        // isChinese is true only for Simplified & Traditional Chinese
        AppLocale.set(context, "zh-CN")
        assertTrue(AppLocale.isChinese(context))
        AppLocale.set(context, "zh-Hant")
        assertTrue(AppLocale.isChinese(context))
        AppLocale.set(context, "ja")
        assertFalse(AppLocale.isChinese(context))
        AppLocale.set(context, "en")
        assertFalse(AppLocale.isChinese(context))
    }
}
