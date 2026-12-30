package io.github.hakunm.deepseekharness.ui.glass

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.scale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import io.github.hakunm.deepseekharness.shared.design.DswBuiltInThemes
import io.github.hakunm.deepseekharness.shared.design.DswGlassDefaults
import io.github.hakunm.deepseekharness.shared.design.GlassIntensity
import io.github.hakunm.deepseekharness.shared.design.GlassMaterialSpec
import io.github.hakunm.deepseekharness.shared.design.GlassPluginOverride
import io.github.hakunm.deepseekharness.shared.design.GlassTier
import io.github.hakunm.deepseekharness.shared.design.GlassVariant
import io.github.hakunm.deepseekharness.shared.design.ThemePreset
import io.github.hakunm.deepseekharness.shared.platform.GlassRenderTier
import io.github.hakunm.deepseekharness.ui.theme.DswTheme

@Immutable
data class GlassEnvironment(
    val selectedThemeId: String = DswBuiltInThemes.LIQUID_GLASS_CLEAR,
    val themePreset: ThemePreset = ThemePreset.LIQUID_GLASS,
    val intensity: GlassIntensity = GlassIntensity.BALANCED,
    val renderTier: GlassRenderTier = GlassRenderTier.OPTICAL_REFRACTION,
    val isLight: Boolean = true,
    val slimMode: Boolean = false,
    val reduceMotion: Boolean = false,
    val reduceTransparency: Boolean = false,
    val hasDynamicBackdrop: Boolean = false,
    val pluginOverride: GlassPluginOverride? = null,
    val pluginTintLight: Color? = null,
    val pluginTintDark: Color? = null,
    val pluginRimLight: Color? = null,
    val pluginRimDark: Color? = null,
    val activeAccent: io.github.hakunm.deepseekharness.ui.theme.DshAccent = io.github.hakunm.deepseekharness.ui.theme.DshAccent.MIST,
    val tileStyle: io.github.hakunm.deepseekharness.ui.theme.DshTileStyle = io.github.hakunm.deepseekharness.ui.theme.DshTileStyle.DUOTONE,
) {
    val isLiquidGlassActive: Boolean get() = themePreset == ThemePreset.LIQUID_GLASS

    val effectiveRenderTier: GlassRenderTier
        get() = when {
            !isLiquidGlassActive -> GlassRenderTier.LIGHTWEIGHT_FALLBACK
            reduceTransparency || slimMode -> GlassRenderTier.LIGHTWEIGHT_FALLBACK
            else -> renderTier
        }

    fun resolveSpec(tier: GlassTier, variantOverride: GlassVariant? = null): GlassMaterialSpec {
        val base = DswGlassDefaults.specFor(tier)
        val builtInOverride = DswBuiltInThemes.findById(selectedThemeId).glassOverride
        val afterBuiltIn = builtInOverride?.applyTo(base) ?: base
        val afterPlugin = pluginOverride?.applyTo(afterBuiltIn) ?: afterBuiltIn
        val scaled = afterPlugin.scaled(intensity = intensity, hasBusyBackdrop = hasDynamicBackdrop)
        return if (variantOverride != null) scaled.copy(variant = variantOverride) else scaled
    }

    fun resolveTint(defaultLight: Color, defaultDark: Color): Color {
        return if (isLight) pluginTintLight ?: defaultLight else pluginTintDark ?: defaultDark
    }

    fun resolveRim(): Color {
        return if (isLight) {
            pluginRimLight ?: Color(0xFFFFFFFF)
        } else {
            pluginRimDark ?: Color(0xFFEAF3FF)
        }
    }
}

val LocalGlassEnvironment = staticCompositionLocalOf { GlassEnvironment() }

/** Ambient backdrop mood synced with iOS DshBackdropMood (Chat cobalt / Task indigo-violet / Live sapphire). */
enum class DshBackdropMood {
    CHAT,
    TASK,
    LIVE,
}

/**
 * Serene Apple iOS 26 / Gemini-inspired ambient backdrop (synced with iOS DshAuroraBackdrop):
 * - Upper reading canvas stays pure luminous white (Light) or deep calm obsidian (Dark) for zero visual fatigue.
 * - Bottom-anchored living ambient aurora adapts smoothly across Chat (ice-blue/cobalt),
 *   Task (diagonal cornflower-indigo-violet dual cloud), and Live (electric sapphire).
 * - Entering Task mode triggers a 1.85s Lime-Emerald-Cyan Halftone Dot-Matrix entry wave
 *   that dissolves cleanly into the Task indigo aurora (zero steady-state CPU usage).
 */
@Composable
fun LiquidGlassAmbientBackdrop(
    modifier: Modifier = Modifier,
    accent: Color = DswTheme.colors.accent,
    mood: DshBackdropMood = DshBackdropMood.CHAT,
    showBottomAura: Boolean = true,
    taskWaveTrigger: Int = 0,
) {
    val env = LocalGlassEnvironment.current
    val base = DswTheme.colors.bgBase
    if (!env.isLiquidGlassActive) {
        Box(modifier.fillMaxSize().background(base))
        return
    }

    val isLight = env.isLight
    val isDark = !isLight
    val themeId = env.selectedThemeId
    val palette = env.activeAccent
    val isDefaultMist = palette.id == io.github.hakunm.deepseekharness.ui.theme.DshAccent.MIST.id

    val canvasTop = when {
        isLight && themeId == DswBuiltInThemes.LIQUID_GLASS_GLACIER -> Color(0xFFF8FBFF)
        isLight && isDefaultMist -> Color(0xFFFFFFFF)
        isLight -> palette.backdropTop(dark = false)
        themeId == DswBuiltInThemes.LIQUID_GLASS_GLACIER -> Color(0xFF030712)
        else -> Color(0xFF000000)
    }
    val canvasBottom = when {
        isLight && themeId == DswBuiltInThemes.LIQUID_GLASS_AURORA -> Color(0xFFF1F5FF)
        isLight && themeId == DswBuiltInThemes.LIQUID_GLASS_GLACIER -> Color(0xFFEAF2FC)
        isLight && isDefaultMist -> Color(0xFFFFFFFF)
        isLight -> palette.backdropBottom(dark = false)
        themeId == DswBuiltInThemes.LIQUID_GLASS_AURORA -> Color(0xFF060B1A)
        themeId == DswBuiltInThemes.LIQUID_GLASS_GLACIER -> Color(0xFF0B1528)
        else -> Color(0xFF000000)
    }

    val auraScale = if (showBottomAura) 1f else 0.28f
    val targetPrimary = when {
        mood == DshBackdropMood.TASK ->
            (if (isDark) Color(0xFF4338CA).copy(alpha = 0.40f) else Color(0xFF6366F1).copy(alpha = 0.32f))
        mood == DshBackdropMood.LIVE ->
            (if (isDark) Color(0xFF2563EB).copy(alpha = 0.44f) else Color(0xFF0284C7).copy(alpha = 0.28f))
        isDark && isDefaultMist -> Color(0xFF1D4ED8).copy(alpha = 0.32f)
        isLight && isDefaultMist -> Color(0xFF93C5FD).copy(alpha = 0.24f)
        isLight -> palette.glow.copy(alpha = 0.28f)
        else -> palette.glowDark.copy(alpha = 0.34f)
    }.let { it.copy(alpha = it.alpha * auraScale) }

    val targetSecondary = when {
        mood == DshBackdropMood.TASK ->
            (if (isDark) Color(0xFF6D28D9).copy(alpha = 0.30f) else Color(0xFF60A5FA).copy(alpha = 0.28f))
        mood == DshBackdropMood.LIVE ->
            (if (isDark) Color(0xFF0EA5E9).copy(alpha = 0.30f) else Color(0xFF38BDF8).copy(alpha = 0.24f))
        isDark && isDefaultMist -> Color(0xFF1E3A8A).copy(alpha = 0.22f)
        isLight && isDefaultMist -> Color(0xFFBAE6FD).copy(alpha = 0.19f)
        isLight -> palette.haze.copy(alpha = 0.22f)
        else -> palette.hazeDark.copy(alpha = 0.24f)
    }.let { it.copy(alpha = it.alpha * auraScale) }

    val targetAccent = when {
        mood == DshBackdropMood.TASK ->
            (if (isDark) Color(0xFF4F46E5).copy(alpha = 0.18f) else Color(0xFFA5B4FC).copy(alpha = 0.22f))
        mood == DshBackdropMood.LIVE ->
            (if (isDark) Color(0xFF38BDF8).copy(alpha = 0.22f) else Color(0xFF7DD3FC).copy(alpha = 0.18f))
        isDark && isDefaultMist -> Color(0xFF0284C7).copy(alpha = 0.18f)
        isLight && isDefaultMist -> Color(0xFFDBEAFE).copy(alpha = 0.14f)
        isLight -> palette.container.copy(alpha = 0.18f)
        else -> palette.containerDark.copy(alpha = 0.20f)
    }.let { it.copy(alpha = it.alpha * auraScale) }

    val bottomPrimary by animateColorAsState(targetPrimary, tween(550), label = "aurora-primary")
    val bottomSecondary by animateColorAsState(targetSecondary, tween(550), label = "aurora-secondary")
    val subtleAccent by animateColorAsState(targetAccent, tween(550), label = "aurora-accent")

    // Zero steady-state idle animations! Only the 1.85s self-terminating Task-mode Halftone Dot-Matrix Wave runs on entry.
    var waveProgress by remember { mutableFloatStateOf(1f) }
    var waveActive by remember { mutableStateOf(false) }
    var lastWaveTrigger by remember { mutableStateOf(taskWaveTrigger) }
    var lastMood by remember { mutableStateOf(mood) }

    LaunchedEffect(taskWaveTrigger, mood) {
        val triggered = (taskWaveTrigger != lastWaveTrigger) || (mood == DshBackdropMood.TASK && lastMood != DshBackdropMood.TASK)
        lastWaveTrigger = taskWaveTrigger
        lastMood = mood
        if (mood != DshBackdropMood.TASK) {
            waveActive = false
            waveProgress = 1f
            return@LaunchedEffect
        }
        if (!triggered || !showBottomAura || env.reduceMotion || env.slimMode || env.reduceTransparency) {
            return@LaunchedEffect
        }
        waveActive = true
        waveProgress = 0f
        val durationNanos = 1_850_000_000L
        var startNanos = -1L
        while (waveProgress < 1f) {
            withFrameNanos { frameNanos ->
                if (startNanos < 0L) startNanos = frameNanos
                waveProgress = ((frameNanos - startNanos).toFloat() / durationNanos).coerceIn(0f, 1f)
            }
        }
        waveActive = false
    }

    val isTask = mood == DshBackdropMood.TASK

    Box(modifier.fillMaxSize()) {
        // Exact iOS DshAuroraBackdrop: pure upper canvas + 5-stop vertical horizon wash +
        // 3 elliptically-stretched bottom-anchored 7-stop Gaussian clouds (zero steady-state allocations!)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .drawWithCache {
                    val bgBrush = Brush.verticalGradient(listOf(canvasTop, canvasBottom))
                    val w = size.width
                    val h = size.height
                    val verticalWash = Brush.verticalGradient(
                        0.00f to Color.Transparent,
                        0.34f to Color.Transparent,
                        0.62f to subtleAccent.copy(alpha = (subtleAccent.alpha * 0.45f).coerceIn(0f, 1f)),
                        0.84f to bottomSecondary.copy(alpha = (bottomSecondary.alpha * 0.72f).coerceIn(0f, 1f)),
                        1.00f to bottomPrimary.copy(alpha = (bottomPrimary.alpha * 0.85f).coerceIn(0f, 1f)),
                    )
                    val sx = if (isTask) 1.32f else 1.24f
                    val sy = if (isTask) 0.84f else 0.76f

                    val primaryCenter = Offset(w * (if (isTask) 0.74f else 0.84f), h * (if (isTask) 0.88f else 0.94f))
                    val primaryRadius = (w * (if (isTask) 1.18f else 1.08f)).coerceAtLeast(1f)
                    val primaryBrush = gaussianRadialBrush(bottomPrimary, primaryCenter, primaryRadius)

                    val secondaryCenter = Offset(w * (if (isTask) 0.20f else 0.14f), h * (if (isTask) 0.92f else 0.86f))
                    val secondaryRadius = (w * (if (isTask) 0.98f else 0.94f)).coerceAtLeast(1f)
                    val secondaryBrush = gaussianRadialBrush(bottomSecondary, secondaryCenter, secondaryRadius)

                    val liftCenter = Offset(w * (if (isTask) 0.82f else 0.52f), h * (if (isTask) 0.70f else 0.88f))
                    val liftRadius = (w * (if (isTask) 0.90f else 0.86f)).coerceAtLeast(1f)
                    val liftBrush = gaussianRadialBrush(subtleAccent, liftCenter, liftRadius)

                    onDrawBehind {
                        drawRect(bgBrush)
                        if (!env.slimMode && !env.reduceTransparency) {
                            drawRect(verticalWash)
                            scale(scaleX = sx, scaleY = sy, pivot = primaryCenter) {
                                drawCircle(brush = primaryBrush, radius = primaryRadius, center = primaryCenter)
                            }
                            scale(scaleX = sx, scaleY = sy, pivot = secondaryCenter) {
                                drawCircle(brush = secondaryBrush, radius = secondaryRadius, center = secondaryCenter)
                            }
                            scale(scaleX = sx, scaleY = sy, pivot = liftCenter) {
                                drawCircle(brush = liftBrush, radius = liftRadius, center = liftCenter)
                            }
                        }
                    }
                },
        )

        // Task Mode Entry Signature: Lime-Emerald-Cyan Halftone Dot-Matrix Wave dissolving into Indigo Aurora
        if (waveActive && waveProgress < 0.999f && !env.slimMode && !env.reduceTransparency) {
            Canvas(Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                val t = waveProgress.toDouble()
                val origin = Offset(w * 0.5f, h * 0.90f)
                val fadeIn = smoothstep(0.0, 0.20, t)
                val washFadeOut = 1.0 - smoothstep(0.62, 1.0, t)
                val dotsFadeOut = 1.0 - smoothstep(0.46, 0.88, t)
                val washLife = (fadeIn * washFadeOut).toFloat()
                val dotsLife = (fadeIn * dotsFadeOut).toFloat()
                val hueMix = smoothstep(0.32, 0.80, t).toFloat()

                val innerColor = lerpRgb(
                    if (isDark) Triple(0.29f, 0.87f, 0.50f) else Triple(0.76f, 0.96f, 0.44f),
                    if (isDark) Triple(0.22f, 0.74f, 0.97f) else Triple(0.38f, 0.68f, 0.98f),
                    hueMix,
                )
                val midColor = lerpRgb(
                    if (isDark) Triple(0.06f, 0.72f, 0.51f) else Triple(0.34f, 0.88f, 0.56f),
                    if (isDark) Triple(0.39f, 0.40f, 0.95f) else Triple(0.50f, 0.55f, 0.97f),
                    hueMix,
                )

                if (washLife > 0.005f) {
                    val bloomRadius = max(w, h * 0.66f) * (0.72f + 0.34f * smoothstep(0.0, 0.75, t).toFloat())
                    drawRect(
                        brush = Brush.radialGradient(
                            0.0f to innerColor.copy(alpha = (if (isDark) 0.44f else 0.54f) * washLife),
                            0.46f to midColor.copy(alpha = (if (isDark) 0.30f else 0.38f) * washLife),
                            1.0f to midColor.copy(alpha = 0f),
                            center = origin,
                            radius = bloomRadius,
                        ),
                    )
                }

                if (dotsLife > 0.005f) {
                    val spacing = 10.5f * density
                    val topBound = h * 0.40f
                    val startY = floor(topBound / spacing) * spacing
                    val cols = ceil(w / spacing).toInt() + 1
                    val offsetX = (w - (cols - 1) * spacing) * 0.5f
                    val maxReach = max(w * 0.78f, h * 0.52f)
                    val waveFront = maxReach * (0.24f + 0.92f * smoothstep(0.0, 0.82, t).toFloat())
                    val dotTint = if (isDark) {
                        lerpRgb(Triple(0.65f, 0.98f, 0.78f), Triple(0.65f, 0.85f, 1.0f), hueMix)
                    } else {
                        Color.White
                    }

                    var y = startY
                    while (y <= h + spacing) {
                        val dy = origin.y - y
                        val vertFactor = (1f - max(0f, h * 0.82f - y) / (h * 0.40f)).coerceIn(0f, 1f)
                        if (vertFactor > 0.01f) {
                            for (c in 0 until cols) {
                                val x = offsetX + c * spacing
                                val dx = x - origin.x
                                val dist = hypot(dx, dy * 1.08f)
                                val radialEnv = (1f - dist / maxReach).coerceIn(0f, 1f)
                                if (radialEnv <= 0.02f) continue

                                val bandDist = abs(dist - waveFront)
                                val ringBoost = exp(-(bandDist / (maxReach * 0.24f)).toDouble().pow(2.0))
                                val coreFill = smoothstep(
                                    (waveFront + maxReach * 0.14f).toDouble(),
                                    (waveFront - maxReach * 0.18f).toDouble(),
                                    dist.toDouble(),
                                )
                                val strength = radialEnv * vertFactor * (0.42 * coreFill + 0.78 * ringBoost) * dotsLife
                                if (strength <= 0.03) continue

                                val radius = (0.65f + min(1.0, strength).toFloat() * 2.55f) * density
                                val alpha = min(if (isDark) 0.62f else 0.76f, strength.toFloat() * (if (isDark) 0.78f else 0.92f))
                                drawCircle(
                                    color = dotTint.copy(alpha = alpha),
                                    radius = radius,
                                    center = Offset(x, y),
                                )
                            }
                        }
                        y += spacing
                    }
                }
            }
        }
    }
}

/** 7-stop iOS Gaussian bell-curve radial gradient preventing 8-bit OLED banding without offscreen blur passes. */
private fun gaussianRadialBrush(color: Color, center: Offset, radius: Float): Brush {
    val a = color.alpha
    return Brush.radialGradient(
        0.00f to color.copy(alpha = a),
        0.18f to color.copy(alpha = a * 0.80f),
        0.36f to color.copy(alpha = a * 0.50f),
        0.54f to color.copy(alpha = a * 0.24f),
        0.72f to color.copy(alpha = a * 0.08f),
        0.88f to color.copy(alpha = a * 0.015f),
        1.00f to Color.Transparent,
        center = center,
        radius = radius,
    )
}

private fun smoothstep(edge0: Double, edge1: Double, x: Double): Double {
    if (edge1 == edge0) return if (x >= edge1) 1.0 else 0.0
    val u = ((x - edge0) / (edge1 - edge0)).coerceIn(0.0, 1.0)
    return u * u * (3.0 - 2.0 * u)
}

private fun lerpRgb(a: Triple<Float, Float, Float>, b: Triple<Float, Float, Float>, t: Float): Color = Color(
    red = a.first + (b.first - a.first) * t,
    green = a.second + (b.second - a.second) * t,
    blue = a.third + (b.third - a.third) * t,
)
