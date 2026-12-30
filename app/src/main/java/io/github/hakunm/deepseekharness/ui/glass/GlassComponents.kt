package io.github.hakunm.deepseekharness.ui.glass

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Search
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kyant.capsule.ContinuousCapsule
import com.kyant.capsule.ContinuousRoundedRectangle
import io.github.hakunm.deepseekharness.shared.design.DswGlassDefaults
import io.github.hakunm.deepseekharness.shared.design.GlassIntensity
import io.github.hakunm.deepseekharness.shared.design.GlassTier
import io.github.hakunm.deepseekharness.shared.design.GlassVariant
import io.github.hakunm.deepseekharness.ui.theme.DswTheme
import io.github.neoruaa.glasmio.glass.GlassEmphasis
import io.github.neoruaa.glasmio.glass.GlassSurface
import io.github.neoruaa.glasmio.glass.GlassSurfaceStyle
import io.github.neoruaa.glasmio.glass.LocalGlassBackdrop
import io.github.neoruaa.glasmio.glass.NavigationGlassMaterial
import io.github.neoruaa.glasmio.ui.GlasmioSwitch
import kotlin.math.roundToInt

/**
 * Verb-driven Liquid Glass component suite modeled after https://liquidglass.onemorethink.dev/docs:
 * - Hold:  [DswGlassSurface] / [DswGlassCard]
 * - Press: [DswGlassButton]
 * - Merge: [DswGlassActionButton]
 * - Travel:[DswGlassTabs] / [DswGlassLens]
 * - Flow:  [DswGlassBadge]
 * - Drag:  [DswGlassSlideToConfirm]
 * - Share: [DswGlassPillGroup]
 *
 * Every component degrades gracefully when Classic Minimal mode, Reduce Transparency,
 * Reduced Motion, or Slim Mode is active.
 */

// ---------------------------------------------------------------------------
// 1. HOLD — DswGlassSurface / DswGlassCard
// ---------------------------------------------------------------------------
@Composable
internal fun resolveGlasmioBackdrop(scope: GlassBackdropScope): io.github.neoruaa.glasmio.glass.render.Backdrop? {
    val ambient = LocalGlasmioAmbientBackdrop.current
    val foreground = LocalGlasmioForegroundBackdrop.current
    val local = LocalGlassBackdrop.current
    return when (scope) {
        GlassBackdropScope.FOREGROUND -> foreground ?: local ?: ambient
        GlassBackdropScope.AMBIENT -> ambient ?: local
        GlassBackdropScope.AUTO -> local ?: foreground ?: ambient
    }
}

private fun resolveGlasmioMaterial(tier: GlassTier, intensity: GlassIntensity): NavigationGlassMaterial = when (tier) {
    GlassTier.PILL -> NavigationGlassMaterial.RegularSmall
    GlassTier.CHROME -> NavigationGlassMaterial.RegularSmall
    GlassTier.FLOATING -> NavigationGlassMaterial.RegularMedium
    GlassTier.SHEET -> NavigationGlassMaterial.RegularLarge
    GlassTier.CARD -> if (intensity == GlassIntensity.AIRY) NavigationGlassMaterial.Clear else NavigationGlassMaterial.RegularMedium
}

@Composable
fun DswGlassSurface(
    modifier: Modifier = Modifier,
    tier: GlassTier = GlassTier.CARD,
    variant: GlassVariant? = null,
    cornerRadius: Dp? = null,
    tintOverride: Color? = null,
    contentColor: Color = DswTheme.colors.labelPrimary,
    contentAlignment: Alignment = Alignment.TopStart,
    backdropScope: GlassBackdropScope = GlassBackdropScope.AUTO,
    drawShadow: Boolean = tier != GlassTier.SHEET,
    pointerOffset: Offset = Offset.Unspecified,
    pressProgress: Float = 0f,
    content: @Composable BoxScope.() -> Unit,
) {
    val env = LocalGlassEnvironment.current
    val baseSpec = env.resolveSpec(tier, variant)
    val radius = cornerRadius ?: baseSpec.cornerRadiusDp.dp
    val isProminent = variant == GlassVariant.TINTED && tintOverride != null && tintOverride.alpha >= 0.45f

    // 120 Hz scrolling fast-path for standard CARD tier (mirrors iOS DshLiquidGlassSurfaceModifier):
    // single-pass translucent surface + crisp hairline rim avoids per-card offscreen GPU blur passes.
    if (env.isLiquidGlassActive && tier == GlassTier.CARD && !isProminent) {
        val shape = if (radius >= 90.dp) ContinuousCapsule else ContinuousRoundedRectangle(radius)
        val isLight = env.isLight
        val lightAlpha = when (env.intensity) {
            GlassIntensity.AIRY -> 0.72f
            GlassIntensity.BALANCED -> 0.84f
            GlassIntensity.FROSTED -> 0.92f
        }
        val darkAlpha = when (env.intensity) {
            GlassIntensity.AIRY -> 0.42f
            GlassIntensity.BALANCED -> 0.56f
            GlassIntensity.FROSTED -> 0.78f
        }
        val cardFill = tintOverride?.takeIf { it.alpha > 0f }?.let {
            it.copy(alpha = it.alpha.coerceAtMost(if (isLight) 0.78f else 0.52f))
        } ?: if (isLight) {
            Color.White.copy(alpha = if (env.reduceTransparency) 0.96f else lightAlpha)
        } else {
            Color(0xFF1C2436).copy(alpha = if (env.reduceTransparency) 0.92f else darkAlpha)
        }
        val rimColor = (if (isLight) env.pluginRimLight ?: Color.Black else env.pluginRimDark ?: Color.White)
            .copy(alpha = if (isLight) 0.06f else 0.16f)
        Box(
            modifier = modifier
                .clip(shape)
                .background(cardFill)
                .border(0.75.dp, rimColor, shape),
            contentAlignment = contentAlignment,
        ) {
            CompositionLocalProvider(LocalContentColor provides contentColor) {
                content()
            }
        }
        return
    }

    val glasmioBackdrop = if (env.isLiquidGlassActive) resolveGlasmioBackdrop(backdropScope) else null
    if (env.isLiquidGlassActive && glasmioBackdrop != null) {
        val shape = if (radius >= 90.dp) ContinuousCapsule else ContinuousRoundedRectangle(radius)
        val surfaceColor = when {
            isProminent -> tintOverride
            tintOverride != null && tintOverride.alpha < 0.45f -> tintOverride
            else -> null
        }
        // iOS LiquidGlassKit optical rim overlays: Aurora prismatic sweep, Plugin custom rim, or Dark 45° Fresnel rim.
        val isAurora = env.selectedThemeId == io.github.hakunm.deepseekharness.shared.design.DswBuiltInThemes.LIQUID_GLASS_AURORA ||
            baseSpec.dispersion > 0.03f
        val pluginRim = if (env.isLight) env.pluginRimLight else env.pluginRimDark
        val rimModifier = when {
            isAurora -> Modifier.border(
                width = 1.dp,
                brush = androidx.compose.ui.graphics.Brush.sweepGradient(
                    colors = listOf(
                        Color.White.copy(alpha = if (env.isLight) 0.78f else 0.62f),
                        Color(0xFF22D3EE).copy(alpha = 0.45f),
                        Color(0xFFA855F7).copy(alpha = 0.35f),
                        Color.White.copy(alpha = if (env.isLight) 0.52f else 0.40f),
                        Color.White.copy(alpha = if (env.isLight) 0.78f else 0.62f),
                    ),
                ),
                shape = shape,
            )
            pluginRim != null -> Modifier.border(
                width = 0.9.dp,
                color = pluginRim.copy(alpha = if (env.isLight) 0.52f else 0.46f),
                shape = shape,
            )
            !env.isLight -> Modifier.border(
                width = 0.85.dp,
                brush = androidx.compose.ui.graphics.Brush.linearGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.34f),
                        Color.White.copy(alpha = 0.08f),
                        Color(0xFF60A5FA).copy(alpha = 0.22f),
                    ),
                ),
                shape = shape,
            )
            else -> Modifier
        }
        GlassSurface(
            modifier = modifier.then(rimModifier),
            backdrop = glasmioBackdrop,
            shape = shape,
            style = GlassSurfaceStyle.Navigation,
            navigationSurfaceColor = surfaceColor,
            emphasis = if (isProminent) GlassEmphasis.Prominent else GlassEmphasis.Regular,
            material = resolveGlasmioMaterial(tier, env.intensity),
            contentAlignment = contentAlignment,
        ) {
            CompositionLocalProvider(LocalContentColor provides contentColor) {
                content()
            }
        }
        return
    }

    // Fallback path: Classic Minimal mode or headless unit tests without GlasmioBackdropHost
    val spec = if (tintOverride != null && variant == GlassVariant.TINTED) {
        baseSpec.copy(
            tintAlphaLight = maxOf(baseSpec.tintAlphaLight, 0.80f),
            tintAlphaDark = maxOf(baseSpec.tintAlphaDark, 0.76f),
        )
    } else baseSpec
    val isLight = env.isLight
    val defaultTint = env.resolveTint(
        defaultLight = Color(0xFFFFFFFF),
        defaultDark = if (spec.variant == GlassVariant.TINTED) Color(0xFF141C2B) else Color(0xFF162238),
    )
    val classicTint = when (tier) {
        GlassTier.CHROME, GlassTier.FLOATING -> DswTheme.colors.inputFill
        GlassTier.SHEET -> DswTheme.colors.bgLayer1
        GlassTier.PILL -> DswTheme.colors.selectorFill
        GlassTier.CARD -> DswTheme.colors.bgLayer1
    }
    val tint = tintOverride ?: if (env.isLiquidGlassActive) defaultTint else classicTint
    val rim = if (env.isLiquidGlassActive) env.resolveRim() else DswTheme.colors.labelPrimary

    Box(
        modifier = modifier
            .drawTrueLiquidGlass(
                spec = spec,
                renderTier = env.effectiveRenderTier,
                isLight = isLight,
                tintColor = tint,
                rimColor = rim,
                cornerRadiusDp = radius,
                backdropScope = backdropScope,
                pointerOffset = pointerOffset,
                pressProgress = pressProgress,
                classicFallback = !env.isLiquidGlassActive,
                drawShadow = drawShadow && env.isLiquidGlassActive,
            ),
        contentAlignment = contentAlignment,
        content = {
            CompositionLocalProvider(LocalContentColor provides contentColor) {
                content()
            }
        },
    )
}

/**
 * Native Apple iOS 27 tactile switch backed by Glasmio's [GlasmioSwitch]
 * (with automatic reduced-transparency fallback and live control-lens refraction).
 */
@Composable
fun DshSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val backdrop = LocalGlassBackdrop.current
    if (backdrop != null) {
        GlasmioSwitch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = modifier,
            enabled = enabled,
            backdrop = backdrop,
            onTintColor = Color(0xFF34C759),
        )
    } else {
        androidx.compose.material3.Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = modifier,
            enabled = enabled,
        )
    }
}

@Composable
fun DswGlassCard(
    modifier: Modifier = Modifier,
    tier: GlassTier = GlassTier.CARD,
    cornerRadius: Dp = 20.dp,
    tintOverride: Color? = null,
    contentPadding: PaddingValues = PaddingValues(16.dp),
    content: @Composable BoxScope.() -> Unit,
) {
    DswGlassSurface(
        modifier = modifier,
        tier = tier,
        cornerRadius = cornerRadius,
        tintOverride = tintOverride,
    ) {
        Box(Modifier.padding(contentPadding), content = content)
    }
}

// ---------------------------------------------------------------------------
// 2. PRESS — DswGlassButton (clear / tinted, spring swell under pointer)
// ---------------------------------------------------------------------------
@Composable
fun DswGlassButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    variant: GlassVariant = GlassVariant.CLEAR,
    tier: GlassTier = GlassTier.PILL,
    cornerRadius: Dp = 100.dp,
    backdropScope: GlassBackdropScope = GlassBackdropScope.AUTO,
    tintColor: Color? = null,
    contentColor: Color? = null,
    contentPadding: PaddingValues = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
    content: @Composable RowScope.() -> Unit,
) {
    val env = LocalGlassEnvironment.current
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    var pointerPos by remember { mutableStateOf(Offset.Unspecified) }

    val pressSpec = DswGlassDefaults.pressSpring
    val targetScale = if (pressed && enabled && !env.reduceMotion) pressSpec.pressedScale else 1f
    val scale by animateFloatAsState(
        targetValue = targetScale,
        animationSpec = if (env.reduceMotion) tween(90) else spring(
            dampingRatio = pressSpec.dampingRatio,
            stiffness = pressSpec.stiffness,
        ),
        label = "glass-button-scale",
    )
    val pressGlow by animateFloatAsState(
        targetValue = if (pressed && enabled) 1f else 0f,
        animationSpec = tween(130),
        label = "glass-button-glow",
    )

    val resolvedTint = tintColor ?: when (variant) {
        GlassVariant.TINTED -> DswTheme.colors.accent
        GlassVariant.CLEAR -> null
    }
    val resolvedContentColor = contentColor ?: when {
        variant == GlassVariant.TINTED -> Color.White
        !enabled -> DswTheme.colors.labelCaption
        else -> DswTheme.colors.labelPrimary
    }

    val glasmioBackdrop = resolveGlasmioBackdrop(backdropScope)
    if (env.isLiquidGlassActive && glasmioBackdrop != null) {
        val shape = if (cornerRadius >= 90.dp) ContinuousCapsule else ContinuousRoundedRectangle(cornerRadius)
        GlassSurface(
            modifier = modifier.graphicsLayer { alpha = if (enabled) 1f else 0.52f },
            backdrop = glasmioBackdrop,
            shape = shape,
            style = GlassSurfaceStyle.Navigation,
            navigationSurfaceColor = if (variant == GlassVariant.TINTED) resolvedTint else null,
            emphasis = if (variant == GlassVariant.TINTED) GlassEmphasis.Prominent else GlassEmphasis.Regular,
            enabled = enabled,
            nativeNavigationFlex = !env.reduceMotion,
            onClick = onClick,
            contentAlignment = Alignment.Center,
            material = resolveGlasmioMaterial(tier, env.intensity),
        ) {
            CompositionLocalProvider(LocalContentColor provides resolvedContentColor) {
                Row(
                    modifier = Modifier.padding(contentPadding),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                    content = content,
                )
            }
        }
        return
    }

    DswGlassSurface(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                alpha = if (enabled) 1f else 0.52f
            }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        if (event.type == PointerEventType.Press || event.type == PointerEventType.Move) {
                            event.changes.firstOrNull()?.position?.let { pointerPos = it }
                        }
                    }
                }
            }
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            ),
        tier = tier,
        variant = variant,
        cornerRadius = cornerRadius,
        tintOverride = resolvedTint,
        contentColor = resolvedContentColor,
        contentAlignment = Alignment.Center,
        backdropScope = backdropScope,
        pointerOffset = pointerPos,
        pressProgress = pressGlow,
    ) {
        Row(
            modifier = Modifier.padding(contentPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            content = content,
        )
    }
}

// ---------------------------------------------------------------------------
// 3. MERGE — DswGlassActionButton (detached droplet merges into body while active)
// ---------------------------------------------------------------------------
enum class GlassActionPhase {
    IDLE,
    LOADING,
    DONE,
}

@Composable
fun DswGlassActionButton(
    label: String,
    phase: GlassActionPhase,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    loadingLabel: String = label,
    doneLabel: String = label,
    enabled: Boolean = true,
    icon: ImageVector = Icons.AutoMirrored.Outlined.ArrowForward,
) {
    val env = LocalGlassEnvironment.current
    val merged = phase != GlassActionPhase.IDLE
    val mergeSpec = DswGlassDefaults.mergeSpring
    val dropletGap by animateDpAsState(
        targetValue = if (merged) 0.dp else 8.dp,
        animationSpec = if (env.reduceMotion) tween(100) else spring(
            dampingRatio = mergeSpec.dampingRatio,
            stiffness = mergeSpec.stiffness,
        ),
        label = "glass-action-merge-gap",
    )
    val dropletSize by animateDpAsState(
        targetValue = if (merged) 0.dp else 40.dp,
        animationSpec = if (env.reduceMotion) tween(100) else spring(
            dampingRatio = mergeSpec.dampingRatio,
            stiffness = mergeSpec.stiffness,
        ),
        label = "glass-action-droplet-size",
    )
    val tint by animateColorAsState(
        targetValue = when (phase) {
            GlassActionPhase.DONE -> DswTheme.colors.success
            else -> DswTheme.colors.accent
        },
        animationSpec = tween(220),
        label = "glass-action-tint",
    )

    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        DswGlassButton(
            onClick = onClick,
            enabled = enabled && phase != GlassActionPhase.LOADING,
            variant = GlassVariant.TINTED,
            tintColor = tint,
            contentColor = Color.White,
            modifier = Modifier.height(42.dp),
            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 8.dp),
        ) {
            if (phase == GlassActionPhase.LOADING) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                    color = Color.White,
                )
            } else if (phase == GlassActionPhase.DONE) {
                Icon(Icons.Outlined.Check, contentDescription = null, modifier = Modifier.size(17.dp))
            }
            AnimatedContent(
                targetState = when (phase) {
                    GlassActionPhase.IDLE -> label
                    GlassActionPhase.LOADING -> loadingLabel
                    GlassActionPhase.DONE -> doneLabel
                },
                transitionSpec = { fadeIn(tween(150)) togetherWith fadeOut(tween(120)) },
                label = "glass-action-label",
            ) { text ->
                Text(
                    text = text,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        if (dropletGap > 0.dp) Spacer(Modifier.width(dropletGap))

        if (dropletSize > 1.dp) {
            DswGlassButton(
                onClick = onClick,
                enabled = enabled && !merged,
                variant = GlassVariant.CLEAR,
                modifier = Modifier.size(dropletSize),
                contentPadding = PaddingValues(0.dp),
            ) {
                Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
            }
        }
    }
}

// ---------------------------------------------------------------------------
// 4. TRAVEL — DswGlassTabs & DswGlassLens (refractive lens gliding across options)
// ---------------------------------------------------------------------------
@Composable
fun DswGlassTabs(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = 42.dp,
) {
    if (options.isEmpty()) return
    val clampedIndex = selectedIndex.coerceIn(0, options.lastIndex)
    val env = LocalGlassEnvironment.current
    val travelSpec = DswGlassDefaults.lensTravelSpring

    DswGlassSurface(
        modifier = modifier.fillMaxWidth().height(height),
        tier = GlassTier.CHROME,
        variant = GlassVariant.CLEAR,
        cornerRadius = 100.dp,
    ) {
        BoxWithConstraints(Modifier.fillMaxSize().padding(3.dp)) {
            val itemWidth = maxWidth / options.size
            val lensOffset by animateDpAsState(
                targetValue = itemWidth * clampedIndex,
                animationSpec = if (env.reduceMotion) tween(80) else spring(
                    dampingRatio = travelSpec.dampingRatio,
                    stiffness = travelSpec.stiffness,
                ),
                label = "glass-lens-travel",
            )

            // Traveling refractive lens indicator
            DswGlassLens(
                modifier = Modifier
                    .offset(x = lensOffset)
                    .width(itemWidth)
                    .fillMaxHeight(),
            )

            Row(Modifier.fillMaxSize()) {
                options.forEachIndexed { index, title ->
                    val selected = index == clampedIndex
                    val textColor by animateColorAsState(
                        targetValue = if (selected) DswTheme.colors.labelPrimary else DswTheme.colors.labelSecondary,
                        animationSpec = tween(160),
                        label = "glass-tab-text",
                    )
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(CircleShape)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                role = Role.Tab,
                                onClick = { if (!selected) onSelect(index) },
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = title,
                            color = textColor,
                            fontSize = 13.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun DswGlassLens(modifier: Modifier = Modifier) {
    val env = LocalGlassEnvironment.current
    val lensTint = if (env.isLiquidGlassActive) {
        if (env.isLight) Color(0xFFFFFFFF) else Color(0xFF2B3B58)
    } else {
        if (env.isLight) Color.White else DswTheme.colors.bgLayer3
    }
    DswGlassSurface(
        modifier = modifier,
        tier = GlassTier.FLOATING,
        variant = GlassVariant.CLEAR,
        cornerRadius = 100.dp,
        tintOverride = lensTint,
    ) {}
}

// ---------------------------------------------------------------------------
// 5. FLOW — DswGlassBadge (lightweight status capsule)
// ---------------------------------------------------------------------------
@Composable
fun DswGlassBadge(
    text: String,
    modifier: Modifier = Modifier,
    dotColor: Color? = null,
    tintColor: Color? = null,
    contentColor: Color = DswTheme.colors.labelPrimary,
) {
    DswGlassSurface(
        modifier = modifier,
        tier = GlassTier.PILL,
        variant = if (tintColor != null) GlassVariant.TINTED else GlassVariant.CLEAR,
        cornerRadius = 100.dp,
        tintOverride = tintColor,
        contentColor = contentColor,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            if (dotColor != null) {
                Box(Modifier.size(6.dp).clip(CircleShape).background(dotColor))
            }
            Text(
                text = text,
                fontSize = 11.sp,
                lineHeight = 15.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

// ---------------------------------------------------------------------------
// 6. DRAG — DswGlassSlideToConfirm (deliberate action track with spring-back)
// ---------------------------------------------------------------------------
@Composable
fun DswGlassSlideToConfirm(
    label: String,
    onConfirmed: () -> Unit,
    modifier: Modifier = Modifier,
    confirmedLabel: String = "已确认",
    enabled: Boolean = true,
    accentColor: Color = DswTheme.colors.warning,
) {
    val env = LocalGlassEnvironment.current
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    var dragging by remember { mutableStateOf(false) }
    var confirmed by remember { mutableStateOf(false) }
    var rawOffsetPx by remember { mutableFloatStateOf(0f) }

    val returnSpec = DswGlassDefaults.dragReturnSpring
    val animatedOffset by animateFloatAsState(
        targetValue = rawOffsetPx,
        animationSpec = if (dragging || env.reduceMotion) tween(16) else spring(
            dampingRatio = returnSpec.dampingRatio,
            stiffness = returnSpec.stiffness,
        ),
        label = "glass-slide-thumb",
    )

    DswGlassSurface(
        modifier = modifier.fillMaxWidth().height(50.dp),
        tier = GlassTier.CHROME,
        variant = GlassVariant.TINTED,
        cornerRadius = 100.dp,
        tintOverride = if (confirmed) DswTheme.colors.success.copy(alpha = 0.24f) else accentColor.copy(alpha = 0.16f),
    ) {
        BoxWithConstraints(Modifier.fillMaxSize().padding(4.dp)) {
            val thumbDp = 42.dp
            val maxDragPx = with(density) { (maxWidth - thumbDp).coerceAtLeast(1.dp).toPx() }
            val progress = (animatedOffset / maxDragPx).coerceIn(0f, 1f)

            // Progress fill track
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .fillMaxWidth((progress * 0.85f + 0.15f).coerceIn(0f, 1f))
                    .clip(CircleShape)
                    .background(
                        (if (confirmed) DswTheme.colors.success else accentColor)
                            .copy(alpha = (0.14f + progress * 0.24f).coerceIn(0f, 0.45f)),
                    ),
            )

            // Centered prompt label fades out as user slides
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = if (confirmed) confirmedLabel else label,
                    color = if (confirmed) DswTheme.colors.success else DswTheme.colors.labelPrimary.copy(alpha = (1f - progress * 0.7f).coerceIn(0.25f, 1f)),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                )
            }

            // Draggable glass lens thumb
            DswGlassSurface(
                modifier = Modifier
                    .offset { IntOffset(animatedOffset.roundToInt(), 0) }
                    .size(thumbDp)
                    .draggable(
                        enabled = enabled && !confirmed,
                        orientation = Orientation.Horizontal,
                        state = rememberDraggableState { delta ->
                            rawOffsetPx = (rawOffsetPx + delta).coerceIn(0f, maxDragPx)
                        },
                        onDragStarted = { dragging = true },
                        onDragStopped = {
                            dragging = false
                            if (rawOffsetPx >= maxDragPx * 0.84f) {
                                rawOffsetPx = maxDragPx
                                confirmed = true
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                onConfirmed()
                            } else {
                                rawOffsetPx = 0f
                            }
                        },
                    ),
                tier = GlassTier.FLOATING,
                variant = GlassVariant.TINTED,
                cornerRadius = 100.dp,
                tintOverride = if (confirmed) DswTheme.colors.success else accentColor,
                contentColor = Color.White,
                pressProgress = if (dragging) 0.9f else 0f,
            ) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = if (confirmed) Icons.Outlined.Check else Icons.AutoMirrored.Outlined.ArrowForward,
                        contentDescription = label,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// 7. SHARE — DswGlassPillGroup (unified glass body sharing related actions)
// ---------------------------------------------------------------------------
@Composable
fun DswGlassPillGroup(
    modifier: Modifier = Modifier,
    tier: GlassTier = GlassTier.PILL,
    content: @Composable RowScope.() -> Unit,
) {
    DswGlassSurface(
        modifier = modifier,
        tier = tier,
        variant = GlassVariant.CLEAR,
        cornerRadius = 100.dp,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            content = content,
        )
    }
}

@Composable
fun DswGlassHairlineDivider(modifier: Modifier = Modifier) {
    Box(
        modifier
            .width(0.75.dp)
            .height(18.dp)
            .background(DswTheme.colors.borderL3),
    )
}

// ---------------------------------------------------------------------------
// 8. CHROME HELPERS — DswGlassIconButton & DswGlassSearchBar
// ---------------------------------------------------------------------------
@Composable
fun DswGlassIconButton(
    icon: ImageVector,
    contentDescription: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    size: Dp = 38.dp,
    iconSize: Dp = 19.dp,
    tint: Color = DswTheme.colors.labelPrimary,
) {
    DswGlassButton(
        onClick = onClick,
        modifier = modifier.size(size),
        enabled = enabled,
        variant = GlassVariant.CLEAR,
        tier = GlassTier.PILL,
        cornerRadius = 100.dp,
        contentColor = tint,
        contentPadding = PaddingValues(0.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            modifier = Modifier.size(iconSize),
            tint = if (enabled) tint else tint.copy(alpha = 0.45f),
        )
    }
}

@Composable
fun DswGlassSearchBar(
    query: String,
    onQueryChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
) {
    val colors = DswTheme.colors
    DswGlassSurface(
        modifier = modifier.fillMaxWidth().height(44.dp),
        tier = GlassTier.PILL,
        variant = GlassVariant.CLEAR,
        cornerRadius = 16.dp,
    ) {
        Row(
            modifier = Modifier.fillMaxSize().padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = Icons.Outlined.Search,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = colors.labelSecondary,
            )
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (query.isEmpty()) {
                    Text(
                        text = placeholder,
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.labelCaption,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                BasicTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    singleLine = true,
                    textStyle = TextStyle(
                        color = colors.labelPrimary,
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                    ),
                    cursorBrush = SolidColor(colors.accent),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (query.isNotEmpty()) {
                Box(
                    modifier = Modifier
                        .size(22.dp)
                        .clip(CircleShape)
                        .background(colors.labelSecondary.copy(alpha = 0.14f))
                        .clickable { onQueryChange("") },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = "清除",
                        modifier = Modifier.size(13.dp),
                        tint = colors.labelSecondary,
                    )
                }
            }
        }
    }
}
