package io.github.hakunm.deepseekharness

import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.os.LocaleList
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import java.util.Locale

/**
 * 应用内多语言管理（跟随系统 + 7 种语言：简体中文 / 繁體中文 / English / 日本語 / 한국어 / Español / Français）。
 *
 * 背景：项目在 `attachBaseContext` 与 Compose `LocalContext` 中直接覆盖 Configuration 的 locale，
 * 不依赖系统 per-app language，任何 Android 版本（API 26+）都可实时生效且无需重启进程。
 */
object AppLocale {
    /** 支持的应用语言选项（使用原生语言自称，便于用户随时切回母语）。 */
    enum class SupportedLanguage(val tag: String, val nativeName: String) {
        SYSTEM("system", "System"),
        ZH_HANS("zh-CN", "简体中文"),
        ZH_HANT("zh-Hant", "繁體中文"),
        EN("en", "English"),
        JA("ja", "日本語"),
        KO("ko", "한국어"),
        ES("es", "Español"),
        FR("fr", "Français"),
        ;

        companion object {
            fun fromTag(tag: String): SupportedLanguage {
                val lower = tag.trim().lowercase(Locale.ROOT)
                return when {
                    lower.isEmpty() || lower == "system" -> SYSTEM
                    lower == "zh-hant" || lower.startsWith("zh-tw") || lower.startsWith("zh-hk") || lower.startsWith("zh-mo") -> ZH_HANT
                    lower.startsWith("zh") -> ZH_HANS
                    lower.startsWith("ja") -> JA
                    lower.startsWith("ko") -> KO
                    lower.startsWith("es") -> ES
                    lower.startsWith("fr") -> FR
                    lower.startsWith("en") -> EN
                    else -> EN
                }
            }
        }
    }

    var revision by mutableIntStateOf(0)
        private set

    /** 首次启动（用户未手动切换过）时的默认语言标签。 */
    const val DEFAULT_TAG = "zh-CN"

    private const val PREFS = "app_locale"
    private const val KEY_TAG = "tag"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** 当前保存的语言标签（可能是 "system" 或具体 BCP-47 标签）。 */
    fun currentTag(context: Context): String =
        prefs(context).getString(KEY_TAG, null)?.takeIf { it.isNotBlank() } ?: DEFAULT_TAG

    /** 当前选中的语言枚举项。 */
    fun currentLanguage(context: Context): SupportedLanguage =
        SupportedLanguage.fromTag(currentTag(context))

    /** 解析后的实际生效语言（若选择 SYSTEM，则按系统首选语言匹配 7 种之一，非支持语言回退至 English）。 */
    fun resolvedLanguage(context: Context): SupportedLanguage {
        val selected = currentLanguage(context)
        if (selected != SupportedLanguage.SYSTEM) return selected
        val sysLocale = Resources.getSystem().configuration.locales.let { list ->
            if (list.isEmpty) Locale.getDefault() else list[0]
        } ?: Locale.getDefault()
        return SupportedLanguage.fromTag(sysLocale.toLanguageTag())
    }

    /** 当前生效语言是否为中文（简体或繁体）。 */
    fun isChinese(context: Context): Boolean {
        val resolved = resolvedLanguage(context)
        return resolved == SupportedLanguage.ZH_HANS || resolved == SupportedLanguage.ZH_HANT
    }

    /** 用当前语言包一层 Context，供 Activity.attachBaseContext 与 Compose LocalContext 使用。 */
    fun wrap(base: Context): Context {
        val resolved = resolvedLanguage(base)
        val locale = when (resolved) {
            SupportedLanguage.ZH_HANT -> Locale.forLanguageTag("zh-Hant")
            SupportedLanguage.ZH_HANS -> Locale.forLanguageTag("zh-CN")
            else -> Locale.forLanguageTag(resolved.tag)
        }
        if (locale.language.isEmpty()) return base
        val config = Configuration(base.resources.configuration)
        config.setLocales(LocaleList(locale))
        config.setLayoutDirection(locale)
        return base.createConfigurationContext(config)
    }

    /** 保存语言并触发 Compose 刷新（传入 "system" 表示跟随系统）。 */
    fun set(context: Context, tag: String) {
        val normalized = if (tag.equals("system", ignoreCase = true) || tag.isBlank()) {
            SupportedLanguage.SYSTEM.tag
        } else {
            SupportedLanguage.fromTag(tag).tag
        }
        if (normalized.equals(currentTag(context), ignoreCase = true)) return
        prefs(context).edit().putString(KEY_TAG, normalized).apply()
        revision++
    }

    /** 兼容旧调用：在简体中文与英文之间快速切换。 */
    fun toggle(context: Context): String {
        val next = if (resolvedLanguage(context) == SupportedLanguage.EN) "zh-CN" else "en"
        set(context, next)
        return next
    }
}
