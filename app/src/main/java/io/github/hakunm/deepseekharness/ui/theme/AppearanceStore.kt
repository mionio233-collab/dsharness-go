package io.github.hakunm.deepseekharness.ui.theme

import android.content.Context
import android.provider.Settings
import io.github.hakunm.deepseekharness.data.AndroidPlatformBridge
import io.github.hakunm.deepseekharness.shared.design.DarkModePolicy
import io.github.hakunm.deepseekharness.shared.design.DswBuiltInThemes
import io.github.hakunm.deepseekharness.shared.design.GlassIntensity
import io.github.hakunm.deepseekharness.shared.design.ThemePreset
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class AppearancePreferences(
    /** Extensible theme ID from DswBuiltInThemes or "plugin:<pluginId>". */
    val selectedThemeId: String = DswBuiltInThemes.LIQUID_GLASS_CLEAR,
    /** Legacy compatibility flag mirrored from selectedThemeId. */
    val themePreset: ThemePreset = ThemePreset.LIQUID_GLASS,
    val darkModePolicy: DarkModePolicy = DarkModePolicy.SYSTEM,
    val glassIntensity: GlassIntensity = GlassIntensity.BALANCED,
    /** Slim Mode (inspired by ccch1mneyyy/dsh-Go): hides pets, Live2D, and heavy visual effects. */
    val slimMode: Boolean = false,
    val reduceMotion: Boolean = false,
    val reduceTransparency: Boolean = false,
    /** OKLCH accent source from dsh-go: "preset" | "custom" | "wallpaper". */
    val accentSource: String = "preset",
    /** Curated dsh-go palette id: mist | daiqing | dusk | turquoise | amber | graphite. */
    val accentPresetId: String = "mist",
    /** Custom OKLCH color ARGB when accentSource == "custom". */
    val customAccentArgb: Int = 0xFF4B67B4.toInt(),
    /** Feature icon style: duotone (扁平双色) | geometric (极简几何) | glassy (玻璃渐变). */
    val tileStyleId: String = "duotone",
    /** Active Android launcher icon variant: mist | night | frost | ink. */
    val launcherIconId: String = "mist",
) {
    fun resolveDarkTheme(systemDark: Boolean): Boolean = when (darkModePolicy) {
        DarkModePolicy.SYSTEM -> systemDark
        DarkModePolicy.LIGHT -> false
        DarkModePolicy.DARK -> true
    }

    val isLiquidGlass: Boolean
        get() = selectedThemeId != DswBuiltInThemes.CLASSIC_MINIMAL && themePreset == ThemePreset.LIQUID_GLASS
}

class AppearanceStore private constructor(context: Context) {
    private val vault = AndroidPlatformBridge.preferencesVault(context, PREFS_NAME)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val mutable = MutableStateFlow(load())
    val state: StateFlow<AppearancePreferences> = mutable.asStateFlow()

    private fun load(): AppearancePreferences {
        val raw = vault.getString(KEY_STATE) ?: return AppearancePreferences()
        val parsed = runCatching { json.decodeFromString<AppearancePreferences>(raw) }
            .getOrDefault(AppearancePreferences())
        // Migrate legacy prefs saved before selectedThemeId existed
        return if (parsed.themePreset == ThemePreset.CLASSIC_MINIMAL &&
            parsed.selectedThemeId == DswBuiltInThemes.LIQUID_GLASS_CLEAR
        ) {
            parsed.copy(selectedThemeId = DswBuiltInThemes.CLASSIC_MINIMAL)
        } else parsed
    }

    fun update(transform: (AppearancePreferences) -> AppearancePreferences) {
        val next = transform(mutable.value)
        if (next == mutable.value) return
        mutable.value = next
        vault.putString(KEY_STATE, json.encodeToString(next))
    }

    fun selectTheme(themeId: String) = update {
        val isClassic = themeId == DswBuiltInThemes.CLASSIC_MINIMAL
        it.copy(
            selectedThemeId = themeId,
            themePreset = if (isClassic) ThemePreset.CLASSIC_MINIMAL else ThemePreset.LIQUID_GLASS,
        )
    }

    fun setThemePreset(preset: ThemePreset) = selectTheme(
        if (preset == ThemePreset.CLASSIC_MINIMAL) DswBuiltInThemes.CLASSIC_MINIMAL
        else DswBuiltInThemes.LIQUID_GLASS_CLEAR,
    )

    fun setDarkModePolicy(policy: DarkModePolicy) = update { it.copy(darkModePolicy = policy) }
    fun setGlassIntensity(intensity: GlassIntensity) = update { it.copy(glassIntensity = intensity) }
    fun setSlimMode(enabled: Boolean) = update { it.copy(slimMode = enabled) }
    fun setReduceMotion(enabled: Boolean) = update { it.copy(reduceMotion = enabled) }
    fun setReduceTransparency(enabled: Boolean) = update { it.copy(reduceTransparency = enabled) }
    fun selectAccentPreset(presetId: String) = update { it.copy(accentSource = "preset", accentPresetId = presetId) }
    fun selectCustomAccent(argb: Int? = null) = update {
        it.copy(accentSource = DshAccent.CUSTOM_ID, customAccentArgb = argb ?: it.customAccentArgb)
    }
    fun setFollowWallpaper(enabled: Boolean) = update {
        it.copy(accentSource = if (enabled) DshAccent.WALLPAPER_ID else "preset")
    }
    fun setTileStyle(style: DshTileStyle) = update { it.copy(tileStyleId = style.id) }
    fun setLauncherIcon(icon: DshLauncherIcon) = update { it.copy(launcherIconId = icon.id) }

    companion object {
        private const val PREFS_NAME = "dsh_appearance_v1"
        private const val KEY_STATE = "preferences_json"
        @Volatile private var instance: AppearanceStore? = null

        fun get(context: Context): AppearanceStore =
            instance ?: synchronized(this) {
                instance ?: AppearanceStore(context.applicationContext).also { instance = it }
            }

        fun systemPrefersReducedMotion(context: Context): Boolean = runCatching {
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
        }.getOrDefault(false)
    }
}
