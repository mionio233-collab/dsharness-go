package io.github.hakunm.deepseekharness.ui.glass

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.IntSize
import io.github.neoruaa.glasmio.glass.GlasmioBackdropProvider
import io.github.neoruaa.glasmio.glass.LocalBlurBackdrop
import io.github.neoruaa.glasmio.glass.glassBackdropSource
import io.github.neoruaa.glasmio.glass.render.Backdrop
import io.github.neoruaa.glasmio.glass.render.backdrops.rememberLayerBackdrop
import io.github.neoruaa.glasmio.glass.trackBackdropPosition

/**
 * Which recorded backdrop layer a Liquid Glass surface should sample & refract:
 * - [AUTO]: Uses [LocalForegroundBackdrop] if outside foreground recording (floating chrome, composer,
 *   drawers, popovers), and gracefully falls back to [LocalAmbientBackdrop] for cards living INSIDE
 *   the scrolling chat/settings canvas (zero recursion).
 * - [AMBIENT]: Always refracts the ambient mesh / wallpaper layer behind the entire app.
 * - [FOREGROUND]: Always prefers the live scrolling content + ambient layer (top islands, composer, sheets).
 */
enum class GlassBackdropScope {
    AUTO,
    AMBIENT,
    FOREGROUND,
}

@Stable
class GlassBackdropState(
    val layer: GraphicsLayer,
) {
    var originInRoot by mutableStateOf(Offset.Zero)
    var sizePx by mutableStateOf(IntSize.Zero)
    var baseColor by mutableStateOf(Color(0xFF0B111E))

    /** Non-snapshot flags read synchronously during the draw pass to prevent self-recursion. */
    var isRecording: Boolean = false
    var hasRecorded: Boolean = false
}

val LocalAmbientBackdrop = staticCompositionLocalOf<GlassBackdropState?> { null }
val LocalForegroundBackdrop = staticCompositionLocalOf<GlassBackdropState?> { null }

/** Native Glasmio 0.1.7 backdrop locals for ambient-only vs full live foreground refraction. */
val LocalGlasmioAmbientBackdrop = staticCompositionLocalOf<Backdrop?> { null }
val LocalGlasmioForegroundBackdrop = staticCompositionLocalOf<Backdrop?> { null }

/**
 * Global reference-counted coordinator that drives real GPU RenderEffect frosted blur
 * on the root app canvas whenever any ModalBottomSheet, Dialog, or popup window opens.
 * Guarantees crisp frosted bokeh behind every modal even on devices/emulators where
 * WindowManager cross-window blur is disabled.
 */
object ModalBackdropBlurHost {
    private val activeCount = mutableIntStateOf(0)

    val isBlurred: Boolean
        get() = activeCount.intValue > 0

    @Composable
    fun RegisterBlur(enabled: Boolean = true) {
        DisposableEffect(enabled) {
            if (enabled) activeCount.intValue++
            onDispose {
                if (enabled) activeCount.intValue = (activeCount.intValue - 1).coerceAtLeast(0)
            }
        }
    }
}

/**
 * Records a GPU GraphicsLayer of its children so sibling/overlay Liquid Glass surfaces
 * can capture, blur, bend (Snell refraction), and chromatically disperse the real pixels underneath.
 */
fun Modifier.recordGlassBackdrop(
    state: GlassBackdropState,
    baseColor: Color,
    enabled: Boolean = true,
): Modifier {
    if (!enabled) return this
    return this
        .onGloballyPositioned { coords ->
            state.originInRoot = coords.positionInRoot()
            state.sizePx = coords.size
        }
        .drawWithContent {
            state.baseColor = baseColor
            if (size.width >= 2f && size.height >= 2f) {
                state.isRecording = true
                try {
                    state.layer.record {
                        this@drawWithContent.drawContent()
                    }
                    state.hasRecorded = true
                } finally {
                    state.isRecording = false
                }
                drawLayer(state.layer)
            } else {
                drawContent()
            }
        }
}

/**
 * Two-tier GPU backdrop host:
 * 1. [ambientBackdrop] is recorded into [LocalAmbientBackdrop] (refracted by Hero card, bubbles, workshop cards).
 * 2. [ambientBackdrop] + [sceneContent] are recorded together into [LocalForegroundBackdrop]
 *    (refracted in real time by floating top islands, bottom composer capsule, popovers, and drawers!).
 * 3. [overlayChrome] draws above the recorded scene with zero recursion and full optical refraction.
 */
@Composable
fun LiquidGlassSceneHost(
    baseColor: Color,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    ambientBackdrop: @Composable BoxScope.() -> Unit,
    sceneContent: @Composable BoxScope.() -> Unit,
    overlayChrome: @Composable BoxScope.() -> Unit = {},
) {
    // Glasmio 0.1.7 native iOS 27 optical mip-pyramid backdrop sources.
    // IMPORTANT (120Hz Perf): When Glasmio is enabled, DO NOT double-record the entire screen
    // into legacy custom GraphicsLayers (`recordGlassBackdrop`) — skipping the redundant layers
    // cuts per-frame GPU/EGL memory (~40MB) and eliminates slow UI-thread frame stalls!
    val glasmioAmbient = rememberLayerBackdrop()
    val glasmioForeground = rememberLayerBackdrop()
    val legacyAmbientLayer = if (!enabled) null else rememberGraphicsLayer()
    val legacyForegroundLayer = if (!enabled) null else rememberGraphicsLayer()
    val ambientState = remember(legacyAmbientLayer) { legacyAmbientLayer?.let { GlassBackdropState(it) } }
    val foregroundState = remember(legacyForegroundLayer) { legacyForegroundLayer?.let { GlassBackdropState(it) } }
    val useLegacyRecorder = false // Glasmio handles all optical refraction in Liquid Glass mode.

    Box(modifier.fillMaxSize()) {
        // Layer 1 + 2 combined into foreground so chrome sees BOTH ambient mesh AND scrolling content.
        Box(
            Modifier
                .fillMaxSize()
                .then(
                    if (enabled && useLegacyRecorder && foregroundState != null) {
                        Modifier.recordGlassBackdrop(foregroundState, baseColor = baseColor, enabled = true)
                    } else Modifier,
                )
                .then(
                    if (enabled) {
                        Modifier
                            .glassBackdropSource(glasmioForeground)
                            .trackBackdropPosition(glasmioForeground)
                    } else Modifier,
                ),
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .then(
                        if (enabled && useLegacyRecorder && ambientState != null) {
                            Modifier.recordGlassBackdrop(ambientState, baseColor = baseColor, enabled = true)
                        } else Modifier,
                    )
                    .then(
                        if (enabled) {
                            Modifier
                                .glassBackdropSource(glasmioAmbient)
                                .trackBackdropPosition(glasmioAmbient)
                        } else Modifier,
                    ),
                content = ambientBackdrop,
            )
            GlasmioBackdropProvider(glasmioAmbient) {
                CompositionLocalProvider(
                    LocalAmbientBackdrop provides if (useLegacyRecorder) ambientState else null,
                    LocalGlasmioAmbientBackdrop provides glasmioAmbient,
                ) {
                    Box(Modifier.fillMaxSize(), content = sceneContent)
                }
            }
        }

        // Layer 3: Floating chrome, top islands, bottom capsule composer, workbench & popovers.
        GlasmioBackdropProvider(glasmioForeground) {
            CompositionLocalProvider(
                LocalAmbientBackdrop provides if (useLegacyRecorder) ambientState else null,
                LocalForegroundBackdrop provides if (useLegacyRecorder) foregroundState else null,
                LocalGlasmioAmbientBackdrop provides glasmioAmbient,
                LocalGlasmioForegroundBackdrop provides glasmioForeground,
                LocalBlurBackdrop provides glasmioForeground,
            ) {
                overlayChrome()
            }
        }
    }
}
