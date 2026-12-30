package io.github.hakunm.deepseekharness.ui.glass

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import io.github.hakunm.deepseekharness.shared.design.GlassMaterialSpec
import io.github.hakunm.deepseekharness.shared.design.GlassVariant
import io.github.hakunm.deepseekharness.shared.platform.GlassRenderTier
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Apple iOS 26 / Gemini-grade Crystal Liquid Glass Optical Engine.
 *
 * Key visual calibration principles (matching real Apple Liquid Glass):
 * 1. Crystal-clear interior (low tint alpha, high vibrancy) so ambient light & scrolled content
 *    glow cleanly through the lens rather than looking like a milky white/gray card.
 * 2. True GPU backdrop refraction (`TRUE_BACKDROP_GLASS_AGSL` chained after platform blur) with
 *    surround padding `uPad` so curved glass rims visibly bend and focus adjacent light.
 * 3. Precision double-ring specular rim: razor-sharp bright top-left & bottom-right Fresnel specular
 *    arcs + ultra-delicate hairline outer edge (`0.065` alpha in light mode) so white-on-white
 *    floating glass circles look jewel-crisp.
 * 4. Gossamer outer-only elevation shadow (`ClipOp.Difference`, never muddy gray halos!).
 */
object LiquidGlassShaders {

    const val TRUE_BACKDROP_GLASS_AGSL = """
        uniform shader uBackdrop;
        uniform float2 uResolution;
        uniform float uPad;
        uniform float uDensity;
        uniform float uCornerRadius;
        uniform float uBevelWidth;
        uniform float uRefractPx;
        uniform float uMag;
        uniform float uDispersion;
        uniform float uSaturation;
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

        float glassHeight(float inset, float bevel) {
            float t = pow(clamp(inset / max(bevel, 1.0), 0.0, 1.0), 1.0 / 1.4);
            return sqrt(max(1.0 - (1.0 - t) * (1.0 - t), 0.0));
        }

        float dimGamma(float k) {
            return pow(clamp(k, 0.0, 1.0), 0.454545);
        }

        half4 main(float2 fragCoord) {
            float2 boxCoord = fragCoord - float2(uPad, uPad);
            float2 halfSize = uResolution * 0.5;
            float r = min(uCornerRadius, min(halfSize.x, halfSize.y));
            float2 p = boxCoord - halfSize;
            float dist = sdRoundedBox(p, halfSize, r);

            if (dist > 1.0) {
                return half4(0.0);
            }

            float aa = clamp(0.75 - dist, 0.0, 1.0);
            float inset = max(-dist, 0.0);
            float minHalf = max(min(halfSize.x, halfSize.y), 4.0);
            float bevel = clamp(uBevelWidth, 6.0, minHalf * 0.92);

            // Analytical outward SDF unit normal (dir points outward from shape)
            float2 q = abs(p) - halfSize + float2(r);
            float2 dir;
            if (q.x > 0.0 && q.y > 0.0) {
                dir = normalize(q) * sign(p);
            } else if (q.x > q.y) {
                dir = float2(sign(p.x), 0.0);
            } else {
                dir = float2(0.0, sign(p.y));
            }

            // Physical convex lens height field + dome curvature (liquidglass.onemorethink.dev v4.0)
            float h = glassHeight(inset, bevel);
            float depth = clamp(1.0 - h, 0.0, 1.0);
            float x = clamp(inset / bevel, 0.0, 1.0);
            float bezelCurve = 1.0 - sqrt(max(x * (2.0 - x), 0.0));

            // Rim lens refraction + center dome magnification
            float rimPull = min(uRefractPx * bezelCurve, uPad * 0.94 + uRefractPx * 0.35);
            float2 domeMag = -p * (uMag * h);
            float2 bend = -dir * rimPull + domeMag;

            float2 minCoord = float2(1.5, 1.5);
            float2 maxCoord = uResolution + float2(uPad * 2.0 - 1.5);
            float2 spread = -dir * (rimPull * uDispersion);
            float spreadLen2 = dot(spread, spread);

            float3 refracted;
            if (spreadLen2 >= 0.16) {
                // Smooth 7-tap spectral chromatic dispersion along the curved bevel (zero harsh ghosting!)
                float3 a = float3(uBackdrop.eval(clamp(fragCoord + bend + spread, minCoord, maxCoord)).rgb);
                float3 b = float3(uBackdrop.eval(clamp(fragCoord + bend + spread * 0.6667, minCoord, maxCoord)).rgb);
                float3 c = float3(uBackdrop.eval(clamp(fragCoord + bend + spread * 0.3333, minCoord, maxCoord)).rgb);
                float3 d = float3(uBackdrop.eval(clamp(fragCoord + bend, minCoord, maxCoord)).rgb);
                float3 f = float3(uBackdrop.eval(clamp(fragCoord + bend - spread * 0.3333, minCoord, maxCoord)).rgb);
                float3 g = float3(uBackdrop.eval(clamp(fragCoord + bend - spread * 0.6667, minCoord, maxCoord)).rgb);
                float3 k = float3(uBackdrop.eval(clamp(fragCoord + bend - spread, minCoord, maxCoord)).rgb);
                refracted = float3(
                    (a.r + b.r * 0.6667 + c.r * 0.3333) * 0.5,
                    (b.g * 0.3333 + c.g * 0.6667 + d.g + f.g * 0.6667 + g.g * 0.3333) / 3.0,
                    (f.b * 0.3333 + g.b * 0.6667 + k.b) * 0.5
                );
            } else {
                refracted = float3(uBackdrop.eval(clamp(fragCoord + bend, minCoord, maxCoord)).rgb);
            }

            // Optical vibrancy boost so refracted color stays luminous and wet
            float luma = dot(refracted, float3(0.2126, 0.7152, 0.0722));
            float3 glass = max(mix(float3(luma), refracted, uSaturation), float3(0.0));

            // Subtle top studio attenuation / reflection balance
            float ny = p.y / max(halfSize.y, 1.0);
            float nx = p.x / max(halfSize.x, 1.0);
            float topFactor = (1.0 - smoothstep(-0.08, 0.72, ny)) * (1.0 - nx * 0.10) * (uIsLight > 0.5 ? 0.018 : 0.024);
            glass *= float3(dimGamma(1.0 - topFactor), dimGamma(1.0 - topFactor), dimGamma(1.0 - topFactor * 0.72));

            // Clean translucent tint blend
            glass = mix(glass, uTintColor.rgb, uTintColor.a);

            // Multi-band Inner Thickness / Depth Refraction Shading (gives solid 3D crystal volume on white!)
            float up = clamp(-dir.y, 0.0, 1.0);
            float right = clamp(dir.x, 0.0, 1.0);
            float left = clamp(-dir.x, 0.0, 1.0);
            float down = clamp(dir.y, 0.0, 1.0);
            float innerAmt = uIsLight > 0.5 ? 0.052 : 0.085;
            float innerBand = smoothstep(bevel * 0.24, bevel * 0.024, inset);
            glass *= dimGamma(1.0 - innerBand * (up + left * 0.62 + right * 0.34 + down * 0.18) * innerAmt * 2.15);
            float deepBand = smoothstep(bevel * 0.72, bevel * 0.14, inset);
            glass *= dimGamma(1.0 - deepBand * left * innerAmt * 1.45);
            float hx = (inset - bevel * 0.44) / max(bevel * 0.27, 1.5);
            float ring = exp(-hx * hx);
            glass *= dimGamma(1.0 - ring * (right * 0.85 + up * 0.48 + left * 0.38 + down * 0.28) * innerAmt * 1.35);

            // Surround color mirror bounce: sample real backdrop right outside the glass edge!
            float reachPx = min(uPad * 0.78, 16.0 * uDensity);
            float2 rimAt = fragCoord - dir * dist;
            float3 seen = float3(uBackdrop.eval(clamp(rimAt + dir * (reachPx * 0.65), minCoord, maxCoord)).rgb);
            float seenMax = max(max(seen.r, seen.g), seen.b);
            float3 bounce = mix(float3(1.0), seen / max(seenMax, 0.001), smoothstep(0.08, 0.52, seenMax) * 0.55);
            float3 rimCol = mix(uRimColor.rgb, bounce, down * 0.55 + left * 0.35);

            // Studio directional Fresnel + crisp outer specular rim line
            float fresnel = pow(depth, 3.6);
            float rimW = max(1.15 * uDensity, 1.2);
            float rimLine = 1.0 - smoothstep(0.0, rimW * 1.55, abs(inset - rimW * 0.95));
            float studio = up * 0.68 + right * 0.55 + down * 0.42 + left * 0.28;
            float topSheen = pow(clamp(1.0 - (boxCoord.y / max(uResolution.y, 1.0)) * 2.1, 0.0, 1.0), 2.8)
                * uSpecular * (uIsLight > 0.5 ? 0.24 : 0.15);

            glass += rimCol * (rimLine * studio * uRimColor.a * (uIsLight > 0.5 ? 0.52 : 0.62)
                + fresnel * (right * 0.55 + up * 0.55) * uSpecular * (uIsLight > 0.5 ? 0.22 : 0.28)
                + topSheen);

            // Warm subtle bottom caustic glow (blown glass lens focus)
            glass += float3(1.0, 0.93, 0.86) * smoothstep(0.70, 0.98, depth) * down * (uIsLight > 0.5 ? 0.065 : 0.09);

            // Signature 45-degree Diagonal Crystal Bezel Shine (top-left & bottom-right liquid glint!)
            float toLight = abs(dir.x + dir.y);
            float along = inset / max(1.42 * uDensity * sqrt(max(1.0, toLight)), 1.0);
            if (along < 1.0 && uBezelShine > 0.001) {
                float glint = uBezelShine * pow(min(1.0, toLight), 1.5) * (1.0 - pow(along, 1.5));
                glass = mix(glass, uRimColor.rgb, glint);
            }

            // Ultra-fine optical edge contour hairline (keeps clear glass jewel-crisp over pure white)
            float outerHairline = smoothstep(1.25 * uDensity, 0.0, inset);
            float3 contourColor = uIsLight > 0.5 ? float3(0.58, 0.66, 0.78) : float3(0.86, 0.93, 1.0);
            float contourStrength = outerHairline * (uIsLight > 0.5 ? (0.17 + down * 0.08) : (0.14 + up * 0.08));
            glass = mix(glass, contourColor, contourStrength);

            // Pointer press optical swell light
            float2 deltaPtr = (boxCoord - uPointerPos) / max(min(uResolution.x, uResolution.y), 1.0);
            float ptrGlow = exp(-dot(deltaPtr, deltaPtr) * 2.6) * uPressProgress * (uIsLight > 0.5 ? 0.28 : 0.22);
            glass += uRimColor.rgb * ptrGlow;

            glass = clamp(glass, 0.0, 1.0);
            return half4(half3(glass * aa), half(aa));
        }
    """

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

    const val PROGRESSIVE_TOP_BLUR_AGSL = """
        uniform shader uBackdrop;
        uniform float2 uResolution;
        uniform float uIntensity;
        uniform float4 uScrimColor;

        half4 main(float2 fragCoord) {
            float ny = clamp(fragCoord.y / max(uResolution.y, 1.0), 0.0, 1.0);
            // Full-strength frosted blur over status bar & header (0..62%), feathering smoothly to 0 at bottom
            float mask = (1.0 - smoothstep(0.56, 1.0, ny)) * uIntensity;
            if (mask <= 0.004) {
                return half4(0.0);
            }
            half4 bg = uBackdrop.eval(fragCoord);
            float3 rgb = mix(float3(bg.rgb), uScrimColor.rgb, uScrimColor.a);
            return half4(half3(rgb * mask), half(mask));
        }
    """

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    fun createBackdropRefractionShader(): RuntimeShader = RuntimeShader(TRUE_BACKDROP_GLASS_AGSL)

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    fun createGlassLensShader(): RuntimeShader = RuntimeShader(GLASS_SHELL_ONLY_AGSL)

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    fun createProgressiveTopBlurShader(): RuntimeShader = RuntimeShader(PROGRESSIVE_TOP_BLUR_AGSL)

    fun Modifier.backdropBlurIfSupported(
        blurRadius: Dp,
        enabled: Boolean,
    ): Modifier {
        if (!enabled || Build.VERSION.SDK_INT < Build.VERSION_CODES.S || blurRadius <= 0.dp) {
            return this
        }
        return this.graphicsLayer {
            val px = blurRadius.toPx().coerceIn(1f, 64f)
            renderEffect = RenderEffect.createBlurEffect(px, px, Shader.TileMode.CLAMP).asComposeRenderEffect()
        }
    }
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
    val ambientBackdrop = LocalAmbientBackdrop.current
    val foregroundBackdrop = LocalForegroundBackdrop.current
    val refractionLayer = rememberGraphicsLayer()
    var myPositionInRoot by remember { mutableStateOf(Offset.Unspecified) }

    val backdropShader = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching { LiquidGlassShaders.createBackdropRefractionShader() }.getOrNull()
        } else null
    }
    val shellShader = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching { LiquidGlassShaders.createGlassLensShader() }.getOrNull()
        } else null
    }

    this
        .onGloballyPositioned { coords ->
            val pos = coords.positionInRoot()
            if (pos != myPositionInRoot) {
                myPositionInRoot = pos
            }
        }
        .drawWithContent {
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

            // Ultra-delicate Apple gossamer outer-only elevation shadow (zero muddy gray halos!)
            if (drawShadow) {
                drawGossamerOuterShadow(glassPath, radiusPx, isLight)
            }

            val sourceBackdrop: GlassBackdropState? = when (backdropScope) {
                GlassBackdropScope.AMBIENT -> ambientBackdrop?.takeIf { it.hasRecorded && !it.isRecording }
                GlassBackdropScope.FOREGROUND -> foregroundBackdrop?.takeIf { it.hasRecorded && !it.isRecording }
                    ?: ambientBackdrop?.takeIf { it.hasRecorded && !it.isRecording }
                GlassBackdropScope.AUTO -> foregroundBackdrop?.takeIf { it.hasRecorded && !it.isRecording }
                    ?: ambientBackdrop?.takeIf { it.hasRecorded && !it.isRecording }
            }

            val effectiveTintAlpha = if (isLight) spec.tintAlphaLight else spec.tintAlphaDark
            val effectiveRimOpacity = if (isLight) spec.rimOpacityLight else spec.rimOpacityDark
            val effectiveSpecular = if (isLight) spec.specularLight else spec.specularDark

            val canTrueRefract = renderTier == GlassRenderTier.OPTICAL_REFRACTION &&
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                backdropShader != null &&
                sourceBackdrop != null &&
                myPositionInRoot != Offset.Unspecified

            val canBlurOnly = renderTier != GlassRenderTier.LIGHTWEIGHT_FALLBACK &&
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                sourceBackdrop != null &&
                myPositionInRoot != Offset.Unspecified

            if (canTrueRefract && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && backdropShader != null && sourceBackdrop != null) {
                val isClearGlass = spec.variant == GlassVariant.CLEAR
                val blurPx = spec.blurDp.dp.toPx().coerceIn(0f, 36f)
                val refractPx = ((spec.ior - 1f) * 36.dp.toPx() * if (isClearGlass) 1.32f else 0.78f)
                    .coerceIn(0f, 28.dp.toPx())
                val padPx = maxOf(blurPx * 0.78f, refractPx * 1.25f, 16.dp.toPx()).roundToInt().coerceIn(14, 46)

                val w = size.width.roundToInt().coerceAtLeast(1)
                val h = size.height.roundToInt().coerceAtLeast(1)
                val recW = w + padPx * 2
                val recH = h + padPx * 2
                val dx = myPositionInRoot.x - sourceBackdrop.originInRoot.x
                val dy = myPositionInRoot.y - sourceBackdrop.originInRoot.y
                val ptr = if (pointerOffset == Offset.Unspecified) {
                    Offset(size.width * 0.5f, size.height * 0.35f)
                } else pointerOffset

                backdropShader.setFloatUniform("uResolution", size.width, size.height)
                backdropShader.setFloatUniform("uPad", padPx.toFloat())
                backdropShader.setFloatUniform("uDensity", density)
                backdropShader.setFloatUniform("uCornerRadius", radiusPx)
                backdropShader.setFloatUniform("uBevelWidth", spec.bevelDp.dp.toPx())
                backdropShader.setFloatUniform("uRefractPx", refractPx)
                backdropShader.setFloatUniform("uMag", if (isClearGlass) 0.042f else 0.016f)
                backdropShader.setFloatUniform("uDispersion", (spec.dispersion * 14f).coerceIn(0f, 0.55f))
                backdropShader.setFloatUniform("uSaturation", spec.saturation)
                backdropShader.setFloatUniform("uSpecular", effectiveSpecular)
                backdropShader.setFloatUniform("uBezelShine", if (isLight) (if (isClearGlass) 0.72f else 0.48f) else (if (isClearGlass) 0.52f else 0.34f))
                backdropShader.setFloatUniform(
                    "uTintColor",
                    tintColor.red,
                    tintColor.green,
                    tintColor.blue,
                    effectiveTintAlpha.coerceIn(0.05f, 0.92f),
                )
                backdropShader.setFloatUniform(
                    "uRimColor",
                    rimColor.red,
                    rimColor.green,
                    rimColor.blue,
                    effectiveRimOpacity.coerceIn(0.10f, 0.98f),
                )
                backdropShader.setFloatUniform("uPointerPos", ptr.x, ptr.y)
                backdropShader.setFloatUniform("uPressProgress", pressProgress.coerceIn(0f, 1f))
                backdropShader.setFloatUniform("uIsLight", if (isLight) 1f else 0f)

                val shaderEffect = RenderEffect.createRuntimeShaderEffect(backdropShader, "uBackdrop")
                val chained = if (blurPx >= 1.2f) {
                    RenderEffect.createChainEffect(
                        shaderEffect,
                        RenderEffect.createBlurEffect(blurPx, blurPx, Shader.TileMode.CLAMP),
                    )
                } else shaderEffect

                refractionLayer.renderEffect = chained.asComposeRenderEffect()
                refractionLayer.record(size = IntSize(recW, recH)) {
                    drawRect(color = sourceBackdrop.baseColor)
                    translate(left = -dx + padPx.toFloat(), top = -dy + padPx.toFloat()) {
                        drawLayer(sourceBackdrop.layer)
                    }
                }

                clipPath(glassPath) {
                    translate(left = -padPx.toFloat(), top = -padPx.toFloat()) {
                        drawLayer(refractionLayer)
                    }
                }
            } else if (canBlurOnly && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && sourceBackdrop != null) {
                val blurPx = spec.blurDp.dp.toPx().coerceIn(2f, 40f)
                val padPx = (blurPx * 0.7f).roundToInt().coerceIn(8, 28)
                val w = size.width.roundToInt().coerceAtLeast(1)
                val h = size.height.roundToInt().coerceAtLeast(1)
                val dx = myPositionInRoot.x - sourceBackdrop.originInRoot.x
                val dy = myPositionInRoot.y - sourceBackdrop.originInRoot.y

                refractionLayer.renderEffect =
                    RenderEffect.createBlurEffect(blurPx, blurPx, Shader.TileMode.CLAMP).asComposeRenderEffect()
                refractionLayer.record(size = IntSize(w + padPx * 2, h + padPx * 2)) {
                    drawRect(color = sourceBackdrop.baseColor)
                    translate(left = -dx + padPx.toFloat(), top = -dy + padPx.toFloat()) {
                        drawLayer(sourceBackdrop.layer)
                    }
                }

                clipPath(glassPath) {
                    translate(left = -padPx.toFloat(), top = -padPx.toFloat()) {
                        drawLayer(refractionLayer)
                    }
                    drawFallbackGlassOverlay(
                        radiusPx = radiusPx,
                        tintColor = tintColor.copy(alpha = effectiveTintAlpha.coerceIn(0.14f, 0.90f)),
                        rimColor = rimColor,
                        rimOpacity = effectiveRimOpacity,
                        specular = effectiveSpecular,
                        isLight = isLight,
                        pointerOffset = pointerOffset,
                        pressProgress = pressProgress,
                    )
                }
            } else if (shellShader != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && renderTier == GlassRenderTier.OPTICAL_REFRACTION) {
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

/**
 * Progressive top-to-bottom frosted blur veil (Apple iOS 26 variable blur mask) for floating top headers.
 * Captures the real scrolling chat pixels from [LocalForegroundBackdrop], blurs them via hardware
 * RenderEffect, and feathers the frosted mask smoothly from 100% over the status bar & title down
 * to 0% at the bottom edge so scrolling messages NEVER clash with the header text or status bar.
 */
fun Modifier.drawProgressiveTopBlurMask(
    scrimColor: Color,
    intensity: Float,
    blurRadiusDp: Dp = 20.dp,
    scrimAlpha: Float = 0.58f,
    enableBlur: Boolean = true,
): Modifier = composed {
    val foregroundBackdrop = LocalForegroundBackdrop.current
    val maskLayer = rememberGraphicsLayer()
    var myPositionInRoot by remember { mutableStateOf(Offset.Unspecified) }
    val maskShader = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching { LiquidGlassShaders.createProgressiveTopBlurShader() }.getOrNull()
        } else null
    }

    this
        .onGloballyPositioned { coords ->
            val pos = coords.positionInRoot()
            if (pos != myPositionInRoot) myPositionInRoot = pos
        }
        .drawWithContent {
            val clampedIntensity = intensity.coerceIn(0f, 1f)
            if (clampedIntensity > 0.01f && size.width > 1f && size.height > 1f) {
                val canBlur = enableBlur &&
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    maskShader != null &&
                    foregroundBackdrop != null &&
                    foregroundBackdrop.hasRecorded &&
                    !foregroundBackdrop.isRecording &&
                    myPositionInRoot != Offset.Unspecified

                if (canBlur) {
                    val backdrop = foregroundBackdrop!!
                    val wInt = size.width.roundToInt().coerceAtLeast(2)
                    val hInt = size.height.roundToInt().coerceAtLeast(2)
                    val localX = myPositionInRoot.x - backdrop.originInRoot.x
                    val localY = myPositionInRoot.y - backdrop.originInRoot.y

                    maskLayer.record(size = IntSize(wInt, hInt)) {
                        drawRect(backdrop.baseColor, size = Size(wInt.toFloat(), hInt.toFloat()))
                        translate(left = -localX, top = -localY) {
                            drawLayer(backdrop.layer)
                        }
                    }

                    val blurPx = blurRadiusDp.toPx().coerceIn(4f, 44f)
                    maskShader!!.setFloatUniform("uResolution", size.width, size.height)
                    maskShader.setFloatUniform("uIntensity", clampedIntensity)
                    maskShader.setFloatUniform(
                        "uScrimColor",
                        scrimColor.red,
                        scrimColor.green,
                        scrimColor.blue,
                        scrimAlpha,
                    )
                    val blurEffect = RenderEffect.createBlurEffect(blurPx, blurPx, Shader.TileMode.CLAMP)
                    val shaderEffect = RenderEffect.createRuntimeShaderEffect(maskShader, "uBackdrop")
                    maskLayer.renderEffect = RenderEffect.createChainEffect(shaderEffect, blurEffect).asComposeRenderEffect()
                    drawLayer(maskLayer)
                }

                // Whisper-light vertical veil matching Gemini/iOS 26 optical blur: keeps scrolled
                // dark text silhouettes optically frosted while guaranteeing crisp header legibility.
                val veilStrength = if (canBlur) 0.38f else 0.88f
                drawRect(
                    brush = Brush.verticalGradient(
                        colorStops = arrayOf(
                            0.0f to scrimColor.copy(alpha = veilStrength * clampedIntensity),
                            0.52f to scrimColor.copy(alpha = veilStrength * 0.72f * clampedIntensity),
                            0.82f to scrimColor.copy(alpha = veilStrength * 0.18f * clampedIntensity),
                            1.0f to Color.Transparent,
                        ),
                    ),
                    size = size,
                )
            }
            drawContent()
        }
}
