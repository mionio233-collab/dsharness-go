package io.github.hakunm.deepseekharness.shared.design

import kotlinx.serialization.Serializable

/**
 * Platform-independent Liquid Glass design tokens & extensible Theme Catalog.
 * Mirrors design-tokens/glass-tokens.json and ios-contract/DswGlassTokens.swift 1:1
 * so Android Compose (AGSL/RenderEffect) and future iOS SwiftUI (.glassEffect/Metal)
 * share one authoritative optical & theme specification.
 */
@Serializable
enum class ThemePreset {
    LIQUID_GLASS,
    CLASSIC_MINIMAL,
}

@Serializable
enum class DarkModePolicy {
    SYSTEM,
    LIGHT,
    DARK,
}

@Serializable
enum class GlassIntensity(
    val tintScale: Float,
    val refractionScale: Float,
    val blurScale: Float,
) {
    AIRY(tintScale = 0.78f, refractionScale = 1.20f, blurScale = 0.80f),
    BALANCED(tintScale = 1.0f, refractionScale = 1.0f, blurScale = 1.0f),
    FROSTED(tintScale = 1.24f, refractionScale = 0.70f, blurScale = 1.35f),
}

@Serializable
enum class GlassVariant {
    CLEAR,
    TINTED,
}

@Serializable
enum class GlassTier {
    CHROME,
    FLOATING,
    CARD,
    SHEET,
    PILL,
}

/**
 * Extensible built-in theme descriptor.
 * Designed as an open selectable catalog (not a 2-way switch) so future built-in themes
 * and installed schemaVersion = 2 plugins share one unified Theme Picker on Android & iOS.
 */
@Serializable
data class DswThemeOption(
    val id: String,
    val nameZh: String,
    val nameEn: String,
    val subtitleZh: String,
    val subtitleEn: String,
    val badgeZh: String,
    val isLiquidGlass: Boolean,
    val previewAccentHex: String,
    val previewGlowHex: String,
    val previewBgLightHex: String,
    val previewBgDarkHex: String,
    val glassOverride: GlassPluginOverride? = null,
    val isPlugin: Boolean = false,
    val pluginId: String? = null,
)

@Serializable
data class GlassMaterialSpec(
    val variant: GlassVariant,
    val blurDp: Float,
    val bevelDp: Float,
    val ior: Float,
    val dispersion: Float,
    val rimOpacityLight: Float,
    val rimOpacityDark: Float,
    val specularLight: Float,
    val specularDark: Float,
    val tintAlphaLight: Float,
    val tintAlphaDark: Float,
    val saturation: Float,
    val cornerRadiusDp: Float,
) {
    fun scaled(intensity: GlassIntensity, hasBusyBackdrop: Boolean = false): GlassMaterialSpec {
        val boost = if (hasBusyBackdrop) DswGlassDefaults.BUSY_BACKDROP_TINT_BOOST else 0f
        return copy(
            blurDp = (blurDp * intensity.blurScale).coerceIn(0f, 44f),
            ior = (1f + (ior - 1f) * intensity.refractionScale).coerceIn(1.0f, 1.95f),
            dispersion = (dispersion * intensity.refractionScale).coerceIn(0f, 0.05f),
            tintAlphaLight = (tintAlphaLight * intensity.tintScale + boost).coerceIn(0.18f, 0.94f),
            tintAlphaDark = (tintAlphaDark * intensity.tintScale + boost).coerceIn(0.10f, 0.92f),
        )
    }
}

@Serializable
data class GlassSpringSpec(
    val stiffness: Float,
    val dampingRatio: Float,
    val pressedScale: Float = 1f,
)

/**
 * Plugin schemaVersion = 2 optical override specification.
 * Validated fail-closed before ever reaching shader uniforms.
 */
@Serializable
data class GlassPluginOverride(
    val variant: GlassVariant? = null,
    val ior: Float? = null,
    val refraction: Float? = null,
    val frost: Float? = null,
    val blurDp: Float? = null,
    val bevelDp: Float? = null,
    val dispersion: Float? = null,
    val specular: Float? = null,
    val rimLightHex: String? = null,
    val rimDarkHex: String? = null,
    val rimOpacity: Float? = null,
    val tintLightHex: String? = null,
    val tintDarkHex: String? = null,
    val tintAlpha: Float? = null,
    val saturation: Float? = null,
) {
    fun applyTo(base: GlassMaterialSpec): GlassMaterialSpec {
        val resolvedIor = ior ?: refraction?.let { 1.05f + it.coerceIn(0f, 1f) * 0.65f } ?: base.ior
        val resolvedBlur = blurDp ?: frost?.let { 4f + it.coerceIn(0f, 1f) * 28f } ?: base.blurDp
        val resolvedTintLight = tintAlpha?.coerceIn(0.18f, 0.94f) ?: base.tintAlphaLight
        val resolvedTintDark = tintAlpha?.let { (it * 0.72f).coerceIn(0.10f, 0.90f) } ?: base.tintAlphaDark
        return base.copy(
            variant = variant ?: base.variant,
            blurDp = resolvedBlur.coerceIn(0f, 44f),
            bevelDp = (bevelDp ?: base.bevelDp).coerceIn(2f, 28f),
            ior = resolvedIor.coerceIn(1.0f, 2.0f),
            dispersion = (dispersion ?: base.dispersion).coerceIn(0f, 0.05f),
            specularLight = (specular ?: base.specularLight).coerceIn(0f, 1f),
            specularDark = (specular?.let { it * 0.85f } ?: base.specularDark).coerceIn(0f, 1f),
            rimOpacityLight = (rimOpacity ?: base.rimOpacityLight).coerceIn(0f, 1f),
            rimOpacityDark = (rimOpacity?.let { it * 0.75f } ?: base.rimOpacityDark).coerceIn(0f, 1f),
            tintAlphaLight = resolvedTintLight,
            tintAlphaDark = resolvedTintDark,
            saturation = (saturation ?: base.saturation).coerceIn(0.6f, 2.0f),
        )
    }
}

object DswBuiltInThemes {
    const val LIQUID_GLASS_CLEAR = "liquid_glass_clear"
    const val LIQUID_GLASS_AURORA = "liquid_glass_aurora"
    const val LIQUID_GLASS_OBSIDIAN = "liquid_glass_obsidian"
    const val LIQUID_GLASS_GLACIER = "liquid_glass_glacier"
    const val CLASSIC_MINIMAL = "classic_minimal"

    val all: List<DswThemeOption> = listOf(
        DswThemeOption(
            id = LIQUID_GLASS_CLEAR,
            nameZh = "液态玻璃 · 澄澈",
            nameEn = "Liquid Glass",
            subtitleZh = "默认光学折射、通透透镜与柔和环境光",
            subtitleEn = "Default optical refraction & luminous ambient glass",
            badgeZh = "默认",
            isLiquidGlass = true,
            previewAccentHex = "#3B82F6",
            previewGlowHex = "#56CCF2",
            previewBgLightHex = "#EBF2FC",
            previewBgDarkHex = "#0B111E",
            glassOverride = null,
        ),
        DswThemeOption(
            id = LIQUID_GLASS_AURORA,
            nameZh = "极光琉璃",
            nameEn = "Aurora Prism",
            subtitleZh = "强色散虹彩边缘、冰蓝极光底景",
            subtitleEn = "Prismatic edge dispersion & icy aurora bloom",
            badgeZh = "虹彩折射",
            isLiquidGlass = true,
            previewAccentHex = "#0EA5E9",
            previewGlowHex = "#8B5CF6",
            previewBgLightHex = "#E7F4FF",
            previewBgDarkHex = "#081224",
            glassOverride = GlassPluginOverride(
                variant = GlassVariant.CLEAR,
                ior = 1.56f,
                blurDp = 3.6f,
                bevelDp = 16f,
                dispersion = 0.032f,
                specular = 0.92f,
                rimLightHex = "#FFFFFF",
                rimDarkHex = "#A5E8FF",
                rimOpacity = 0.94f,
                tintLightHex = "#F7FBFF",
                tintDarkHex = "#102138",
                tintAlpha = 0.14f,
                saturation = 1.48f,
            ),
        ),
        DswThemeOption(
            id = LIQUID_GLASS_OBSIDIAN,
            nameZh = "黑曜光学",
            nameEn = "Obsidian Optics",
            subtitleZh = "低饱和墨镜质感、锐利银白高光边，适合编码",
            subtitleEn = "Smoked high-contrast glass tuned for coding",
            badgeZh = "开发者",
            isLiquidGlass = true,
            previewAccentHex = "#6366F1",
            previewGlowHex = "#94A3B8",
            previewBgLightHex = "#ECEFF5",
            previewBgDarkHex = "#0A0C12",
            glassOverride = GlassPluginOverride(
                variant = GlassVariant.TINTED,
                ior = 1.42f,
                blurDp = 16f,
                bevelDp = 11f,
                dispersion = 0.012f,
                specular = 0.68f,
                rimLightHex = "#FFFFFF",
                rimDarkHex = "#E2E8F0",
                rimOpacity = 0.72f,
                tintLightHex = "#F8FAFC",
                tintDarkHex = "#151923",
                tintAlpha = 0.44f,
                saturation = 1.18f,
            ),
        ),
        DswThemeOption(
            id = LIQUID_GLASS_GLACIER,
            nameZh = "冰川磨砂",
            nameEn = "Glacier Frost",
            subtitleZh = "更厚实的磨砂雾面与高可读性，强光更稳",
            subtitleEn = "Heavier frosted diffusion for bright readability",
            badgeZh = "高可读",
            isLiquidGlass = true,
            previewAccentHex = "#2563EB",
            previewGlowHex = "#38BDF8",
            previewBgLightHex = "#F1F5FA",
            previewBgDarkHex = "#101622",
            glassOverride = GlassPluginOverride(
                variant = GlassVariant.TINTED,
                ior = 1.32f,
                blurDp = 24f,
                bevelDp = 10f,
                dispersion = 0.008f,
                specular = 0.56f,
                rimLightHex = "#FFFFFF",
                rimDarkHex = "#CBD5E1",
                rimOpacity = 0.64f,
                tintLightHex = "#FFFFFF",
                tintDarkHex = "#1A2232",
                tintAlpha = 0.62f,
                saturation = 1.12f,
            ),
        ),
        DswThemeOption(
            id = CLASSIC_MINIMAL,
            nameZh = "经典极简",
            nameEn = "Classic Minimal",
            subtitleZh = "零玻璃折射、纯平面低干扰阅读体验",
            subtitleEn = "Pure flat surfaces without optical glass effects",
            badgeZh = "极简平面",
            isLiquidGlass = false,
            previewAccentHex = "#4D6BFE",
            previewGlowHex = "#94A3B8",
            previewBgLightHex = "#F9FAFB",
            previewBgDarkHex = "#111214",
            glassOverride = null,
        ),
    )

    fun findById(id: String?): DswThemeOption =
        all.firstOrNull { it.id == id } ?: all.first()
}

object DswGlassDefaults {
    const val MIN_TEXT_CONTRAST_AA = 4.5f
    const val BUSY_BACKDROP_TINT_BOOST = 0.10f
    const val IDLE_SHUTDOWN_DELAY_MS = 320L

    /** Top floating buttons & bottom capsule composer: crystal-clear Apple iOS 26 / liquidglass v4.0 refraction. */
    val chrome = GlassMaterialSpec(
        variant = GlassVariant.CLEAR,
        blurDp = 3.2f,
        bevelDp = 16f,
        ior = 1.54f,
        dispersion = 0.022f,
        rimOpacityLight = 0.96f,
        rimOpacityDark = 0.64f,
        specularLight = 0.92f,
        specularDark = 0.72f,
        tintAlphaLight = 0.10f,
        tintAlphaDark = 0.14f,
        saturation = 1.38f,
        cornerRadiusDp = 28f,
    )

    /** Popovers, interactive lenses, floating cards: silky light frost with strong convex rim lensing. */
    val floating = GlassMaterialSpec(
        variant = GlassVariant.CLEAR,
        blurDp = 10f,
        bevelDp = 16f,
        ior = 1.52f,
        dispersion = 0.020f,
        rimOpacityLight = 0.95f,
        rimOpacityDark = 0.62f,
        specularLight = 0.88f,
        specularDark = 0.68f,
        tintAlphaLight = 0.32f,
        tintAlphaDark = 0.28f,
        saturation = 1.34f,
        cornerRadiusDp = 28f,
    )

    /** User bubbles, delivered file cards, setting groups: calm sculpted translucent glass. */
    val card = GlassMaterialSpec(
        variant = GlassVariant.TINTED,
        blurDp = 12f,
        bevelDp = 12f,
        ior = 1.40f,
        dispersion = 0.010f,
        rimOpacityLight = 0.86f,
        rimOpacityDark = 0.46f,
        specularLight = 0.68f,
        specularDark = 0.48f,
        tintAlphaLight = 0.40f,
        tintAlphaDark = 0.24f,
        saturation = 1.24f,
        cornerRadiusDp = 20f,
    )

    /** Drawers, workbench overlay, floating sheets: smooth deep bokeh + high contrast legibility. */
    val sheet = GlassMaterialSpec(
        variant = GlassVariant.TINTED,
        blurDp = 26f,
        bevelDp = 16f,
        ior = 1.38f,
        dispersion = 0.008f,
        rimOpacityLight = 0.88f,
        rimOpacityDark = 0.48f,
        specularLight = 0.62f,
        specularDark = 0.44f,
        tintAlphaLight = 0.74f,
        tintAlphaDark = 0.72f,
        saturation = 1.20f,
        cornerRadiusDp = 28f,
    )

    /** Segmented switcher pills & action buttons: jewel-clear droplet optics. */
    val pill = GlassMaterialSpec(
        variant = GlassVariant.CLEAR,
        blurDp = 2.8f,
        bevelDp = 15f,
        ior = 1.54f,
        dispersion = 0.022f,
        rimOpacityLight = 0.96f,
        rimOpacityDark = 0.64f,
        specularLight = 0.90f,
        specularDark = 0.70f,
        tintAlphaLight = 0.11f,
        tintAlphaDark = 0.15f,
        saturation = 1.38f,
        cornerRadiusDp = 100f,
    )

    fun specFor(tier: GlassTier): GlassMaterialSpec = when (tier) {
        GlassTier.CHROME -> chrome
        GlassTier.FLOATING -> floating
        GlassTier.CARD -> card
        GlassTier.SHEET -> sheet
        GlassTier.PILL -> pill
    }

    val pressSpring = GlassSpringSpec(stiffness = 520f, dampingRatio = 0.64f, pressedScale = 1.05f)
    val lensTravelSpring = GlassSpringSpec(stiffness = 380f, dampingRatio = 0.74f)
    val mergeSpring = GlassSpringSpec(stiffness = 320f, dampingRatio = 0.72f)
    val dragReturnSpring = GlassSpringSpec(stiffness = 420f, dampingRatio = 0.60f)
}
