package io.github.hakunm.deepseekharness.ui.glass

import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.hakunm.deepseekharness.shared.design.GlassMaterialSpec
import io.github.hakunm.deepseekharness.shared.platform.GlassRenderTier
import kotlin.math.min

/**
 * Fallback optical glass shell renderer for Classic Minimal mode or headless unit tests
 * where [io.github.neoruaa.glasmio.glass.GlasmioBackdropHost] is not mounted.
 */
object LiquidGlassShaders {

    const val GLASS_SHELL_ONLY_AGSL = """
        uniform float2 uResolution;
        uniform float uDensity;
        uniform float uCornerRadius;
        uniform float uBevelWidth;
        uniform float uIor;
        uniform float uDispersion;
        uniform float uRimOpacity;
        uniform float uSpecular;
        uniform float uBezelShine;
        uniform float4 uTintColor;
        uniform float4 uRimColor;
        uniform float2 uPointerPos;
        uniform float uPressProgress;
        uniform float uIsLight;

        float sdRoundedBox(float2 p, float2 b, float r) {
            float2 q = abs(p) - b + float2(r);
            return min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - r;
        }

        float dimGamma(float k) {
            return pow(clamp(k, 0.0, 1.0), 0.454545);
        }

        half4 main(float2 fragCoord) {
            float2 halfSize = uResolution * 0.5;
            float r = min(uCornerRadius, min(halfSize.x, halfSize.y));
            float2 p = fragCoord - halfSize;
            float dist = sdRoundedBox(p, halfSize, r);
            if (dist > 0.85) return half4(0.0);

            float aa = clamp(0.75 - dist, 0.0, 1.0);
            float inset = max(-dist, 0.0);
            float bevel = clamp(uBevelWidth, 6.0, max(min(halfSize.x, halfSize.y) * 0.9, 6.0));
            float edgeRatio = clamp(1.0 - inset / bevel, 0.0, 1.0);
            float bevelCurve = edgeRatio * edgeRatio * (3.0 - 2.0 * edgeRatio);

            float2 q = abs(p) - halfSize + float2(r);
            float2 dir;
            if (q.x > 0.0 && q.y > 0.0) dir = normalize(q) * sign(p);
            else if (q.x > q.y) dir = float2(sign(p.x), 0.0);
            else dir = float2(0.0, sign(p.y));

            float up = clamp(-dir.y, 0.0, 1.0);
            float right = clamp(dir.x, 0.0, 1.0);
            float left = clamp(-dir.x, 0.0, 1.0);
            float down = clamp(dir.y, 0.0, 1.0);

            // Sculpted glass base with inner thickness depth shading (matches TRUE_BACKDROP_GLASS_AGSL!)
            float3 glass = uTintColor.rgb;
            float innerAmt = uIsLight > 0.5 ? 0.048 : 0.075;
            float innerBand = smoothstep(bevel * 0.24, bevel * 0.025, inset);
            glass *= dimGamma(1.0 - innerBand * (up + left * 0.62 + right * 0.34 + down * 0.18) * innerAmt * 2.0);
            float hx = (inset - bevel * 0.44) / max(bevel * 0.27, 1.5);
            float ring = exp(-hx * hx);
            glass *= dimGamma(1.0 - ring * (right * 0.80 + up * 0.48 + left * 0.36 + down * 0.26) * innerAmt * 1.3);

            // Top studio crystal sheen + rim Fresnel
            float topSheen = pow(clamp(1.0 - (fragCoord.y / max(uResolution.y, 1.0)) * 2.2, 0.0, 1.0), 2.6)
                * uSpecular * (uIsLight > 0.5 ? 0.24 : 0.14);
            float rimW = max(1.15 * uDensity, 1.2);
            float rimLine = 1.0 - smoothstep(0.0, rimW * 1.6, abs(inset - rimW * 0.95));
            float studio = up * 0.72 + right * 0.55 + down * 0.40 + left * 0.28;
            glass += uRimColor.rgb * (rimLine * studio * uRimOpacity * 0.55 + bevelCurve * uSpecular * 0.14 + topSheen);

            // 45-degree Diagonal Crystal Bezel Shine
            float toLight = abs(dir.x + dir.y);
            float along = inset / max(1.42 * uDensity * sqrt(max(1.0, toLight)), 1.0);
            if (along < 1.0 && uBezelShine > 0.001) {
                float glint = uBezelShine * pow(min(1.0, toLight), 1.5) * (1.0 - pow(along, 1.5));
                glass = mix(glass, uRimColor.rgb, glint);
            }

            // Delicate outer edge hairline
            float outerHairline = smoothstep(1.2 * uDensity, 0.0, inset);
            float3 contour = uIsLight > 0.5 ? float3(0.60, 0.68, 0.80) : float3(0.86, 0.93, 1.0);
            glass = mix(glass, contour, outerHairline * (uIsLight > 0.5 ? 0.18 : 0.14));

            float2 deltaPtr = (fragCoord - uPointerPos) / max(min(uResolution.x, uResolution.y), 1.0);
            float ptrGlow = exp(-dot(deltaPtr, deltaPtr) * 2.8) * uPressProgress * (uIsLight > 0.5 ? 0.24 : 0.18);
            glass += uRimColor.rgb * ptrGlow;

            glass = clamp(glass, 0.0, 1.0);
            float finalAlpha = clamp(uTintColor.a + rimLine * uRimOpacity * 0.22 + outerHairline * 0.14 + ptrGlow * 0.18, 0.0, 0.98) * aa;
            return half4(half3(glass * finalAlpha), half(finalAlpha));
        }
    """

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    fun createGlassLensShader(): RuntimeShader = RuntimeShader(GLASS_SHELL_ONLY_AGSL)
}

fun Modifier.drawTrueLiquidGlass(
    spec: GlassMaterialSpec,
    renderTier: GlassRenderTier,
    isLight: Boolean,
    tintColor: Color,
    rimColor: Color,
    cornerRadiusDp: Dp,
    backdropScope: GlassBackdropScope = GlassBackdropScope.AUTO,
    pointerOffset: Offset = Offset.Unspecified,
    pressProgress: Float = 0f,
    classicFallback: Boolean = false,
    drawShadow: Boolean = true,
): Modifier = composed {
    val shellShader = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching { LiquidGlassShaders.createGlassLensShader() }.getOrNull()
        } else null
    }

    this.drawWithContent {
        if (size.width <= 1f || size.height <= 1f) {
            drawContent()
            return@drawWithContent
        }

        val radiusPx = min(cornerRadiusDp.toPx(), min(size.width, size.height) * 0.5f)
        val glassPath = Path().apply {
            addRoundRect(
                RoundRect(
                    left = 0f,
                    top = 0f,
                    right = size.width,
                    bottom = size.height,
                    cornerRadius = CornerRadius(radiusPx, radiusPx),
                ),
            )
        }

        if (classicFallback) {
            drawRoundRect(color = tintColor, cornerRadius = CornerRadius(radiusPx, radiusPx))
            drawRoundRect(
                color = rimColor.copy(alpha = if (isLight) 0.10f else 0.14f),
                cornerRadius = CornerRadius(radiusPx, radiusPx),
                style = Stroke(width = 0.85.dp.toPx()),
            )
            drawContent()
            return@drawWithContent
        }

        if (drawShadow) {
            drawGossamerOuterShadow(glassPath, radiusPx, isLight)
        }

        val effectiveTintAlpha = if (isLight) spec.tintAlphaLight else spec.tintAlphaDark
        val effectiveRimOpacity = if (isLight) spec.rimOpacityLight else spec.rimOpacityDark
        val effectiveSpecular = if (isLight) spec.specularLight else spec.specularDark

        if (shellShader != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && renderTier == GlassRenderTier.OPTICAL_REFRACTION) {
            val ptr = if (pointerOffset == Offset.Unspecified) Offset(size.width * 0.5f, size.height * 0.35f) else pointerOffset
            val fallbackAlpha = (effectiveTintAlpha + if (isLight) 0.22f else 0.34f).coerceIn(0.24f, 0.94f)
            shellShader.setFloatUniform("uResolution", size.width, size.height)
            shellShader.setFloatUniform("uDensity", density)
            shellShader.setFloatUniform("uCornerRadius", radiusPx)
            shellShader.setFloatUniform("uBevelWidth", spec.bevelDp.dp.toPx())
            shellShader.setFloatUniform("uIor", spec.ior)
            shellShader.setFloatUniform("uDispersion", spec.dispersion)
            shellShader.setFloatUniform("uRimOpacity", effectiveRimOpacity)
            shellShader.setFloatUniform("uSpecular", effectiveSpecular)
            shellShader.setFloatUniform("uBezelShine", if (isLight) 0.62f else 0.44f)
            shellShader.setFloatUniform("uTintColor", tintColor.red, tintColor.green, tintColor.blue, fallbackAlpha)
            shellShader.setFloatUniform("uRimColor", rimColor.red, rimColor.green, rimColor.blue, 1f)
            shellShader.setFloatUniform("uPointerPos", ptr.x, ptr.y)
            shellShader.setFloatUniform("uPressProgress", pressProgress.coerceIn(0f, 1f))
            shellShader.setFloatUniform("uIsLight", if (isLight) 1f else 0f)
            drawRect(brush = ShaderBrush(shellShader), size = size)
        } else {
            drawFallbackGlassOverlay(
                radiusPx = radiusPx,
                tintColor = tintColor.copy(alpha = (effectiveTintAlpha + 0.24f).coerceIn(0.28f, 0.94f)),
                rimColor = rimColor,
                rimOpacity = effectiveRimOpacity,
                specular = effectiveSpecular,
                isLight = isLight,
                pointerOffset = pointerOffset,
                pressProgress = pressProgress,
            )
        }

        drawContent()
    }
}

/**
 * Smooth 6-step Gaussian outer elevation shadow (matching liquidglass.onemorethink.dev `near + far` shadow):
 * Tight contact definition + airy downward-weighted diffused lift, clipped cleanly outside the glass lens.
 */
private fun DrawScope.drawGossamerOuterShadow(
    glassPath: Path,
    radiusPx: Float,
    isLight: Boolean,
) {
    val shadowTint = if (isLight) Color(0xFF0A1B38) else Color.Black
    val steps = 6
    val maxSpread = (if (isLight) 11f else 14f).dp.toPx()
    val baseY = (if (isLight) 1.5f else 2.2f).dp.toPx()
    val totalAlpha = if (isLight) 0.085f else 0.30f
    clipPath(glassPath, clipOp = ClipOp.Difference) {
        for (i in 0 until steps) {
            val f = (i + 1).toFloat() / steps.toFloat()
            val spread = maxSpread * f * f
            val yOff = baseY + spread * 0.55f
            val weight = kotlin.math.exp(-2.6 * f * f).toFloat()
            val alpha = (totalAlpha / steps) * weight * 2.15f
            drawRoundRect(
                color = shadowTint.copy(alpha = alpha.coerceIn(0f, 0.25f)),
                topLeft = Offset(-spread * 0.52f, yOff - spread * 0.28f),
                size = Size(size.width + spread * 1.04f, size.height + spread * 0.94f),
                cornerRadius = CornerRadius(radiusPx + spread * 0.52f, radiusPx + spread * 0.52f),
            )
        }
    }
}

private fun DrawScope.drawFallbackGlassOverlay(
    radiusPx: Float,
    tintColor: Color,
    rimColor: Color,
    rimOpacity: Float,
    specular: Float,
    isLight: Boolean,
    pointerOffset: Offset,
    pressProgress: Float,
) {
    val corner = CornerRadius(radiusPx, radiusPx)
    drawRoundRect(color = tintColor, cornerRadius = corner)
    val topSheen = Brush.verticalGradient(
        colors = listOf(
            rimColor.copy(alpha = (specular * if (isLight) 0.36f else 0.20f).coerceIn(0f, 0.60f)),
            Color.Transparent,
        ),
    )
    drawRoundRect(brush = topSheen, cornerRadius = corner)
    if (pressProgress > 0.01f) {
        val center = if (pointerOffset == Offset.Unspecified) Offset(size.width * 0.5f, size.height * 0.5f) else pointerOffset
        drawRoundRect(
            brush = Brush.radialGradient(
                colors = listOf(rimColor.copy(alpha = 0.22f * pressProgress), Color.Transparent),
                center = center,
                radius = maxOf(size.width, size.height) * 0.65f,
            ),
            cornerRadius = corner,
        )
    }
    val strokePx = 0.9.dp.toPx()
    drawRoundRect(
        color = if (isLight) Color(0xFF0F172A).copy(alpha = 0.08f) else rimColor.copy(alpha = rimOpacity * 0.45f),
        topLeft = Offset(strokePx * 0.5f, strokePx * 0.5f),
        size = Size((size.width - strokePx).coerceAtLeast(0f), (size.height - strokePx).coerceAtLeast(0f)),
        cornerRadius = CornerRadius((radiusPx - strokePx * 0.5f).coerceAtLeast(0f)),
        style = Stroke(width = strokePx),
    )
}
