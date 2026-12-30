package io.github.hakunm.deepseekharness.ui.glass

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import io.github.neoruaa.glasmio.glass.GlasmioBackdropProvider
import io.github.neoruaa.glasmio.glass.LocalBlurBackdrop
import io.github.neoruaa.glasmio.glass.glassBackdropSource
import io.github.neoruaa.glasmio.glass.render.Backdrop
import io.github.neoruaa.glasmio.glass.render.backdrops.rememberLayerBackdrop
import io.github.neoruaa.glasmio.glass.trackBackdropPosition

/**
 * Which recorded Glasmio backdrop a Liquid Glass surface should sample & refract:
 * - [AUTO]: Uses [LocalGlasmioForegroundBackdrop] for floating chrome, composer, drawers, popovers,
 *   falling back to [LocalGlasmioAmbientBackdrop] for cards living inside scrolling content.
 * - [AMBIENT]: Always refracts the ambient mesh / wallpaper behind the scene.
 * - [FOREGROUND]: Always prefers the live scrolling content + ambient scene.
 */
enum class GlassBackdropScope {
    AUTO,
    AMBIENT,
    FOREGROUND,
}

/** Native Glasmio 0.1.7 backdrop locals for ambient-only vs full live foreground refraction. */
val LocalGlasmioAmbientBackdrop = staticCompositionLocalOf<Backdrop?> { null }
val LocalGlasmioForegroundBackdrop = staticCompositionLocalOf<Backdrop?> { null }

/**
 * Global reference-counted coordinator that drives real GPU RenderEffect frosted blur
 * on the root app canvas whenever any ModalBottomSheet, Dialog, or popup window opens.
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
 * Two-tier Glasmio optical backdrop host:
 * 1. [ambientBackdrop] is recorded into [LocalGlasmioAmbientBackdrop].
 * 2. [ambientBackdrop] + [sceneContent] are recorded together into [LocalGlasmioForegroundBackdrop]
 *    for floating top islands, bottom composer capsule, popovers, and sheets.
 * 3. [overlayChrome] draws above the recorded scene with zero recursion.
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
    val glasmioAmbient = rememberLayerBackdrop()
    val glasmioForeground = rememberLayerBackdrop()

    Box(modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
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
                    LocalGlasmioAmbientBackdrop provides glasmioAmbient,
                ) {
                    Box(Modifier.fillMaxSize(), content = sceneContent)
                }
            }
        }

        GlasmioBackdropProvider(glasmioForeground) {
            CompositionLocalProvider(
                LocalGlasmioAmbientBackdrop provides glasmioAmbient,
                LocalGlasmioForegroundBackdrop provides glasmioForeground,
                LocalBlurBackdrop provides glasmioForeground,
            ) {
                overlayChrome()
            }
        }
    }
}
