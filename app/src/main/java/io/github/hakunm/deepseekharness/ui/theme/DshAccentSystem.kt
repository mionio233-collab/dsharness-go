package io.github.hakunm.deepseekharness.ui.theme

import android.content.Context
import android.os.Build
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * OKLab / OKLCH perceptual color space ported directly from ccch1mneyyy/dsh-go (`oklch.dart` & `accent.dart`).
 * Keeps lightness & contrast uniform across all 6 curated accents, custom hue picks, and Monet wallpaper extraction.
 */
@Immutable
data class DshOklch(val l: Double, val c: Double, val h: Double) {
    fun toColor(alpha: Float = 1f): Color {
        val cl = l.coerceIn(0.0, 1.0)
        var cc = max(0.0, c)
        var rgb = toLinearRgb(cl, cc, h)
        if (!inGamut(rgb)) {
            var lo = 0.0
            var hi = cc
            repeat(24) {
                val mid = (lo + hi) / 2.0
                if (inGamut(toLinearRgb(cl, mid, h))) lo = mid else hi = mid
            }
            cc = lo
            rgb = toLinearRgb(cl, cc, h)
        }
        val r = (toGamma(rgb.first.coerceIn(0.0, 1.0)) * 255.0).roundToInt().coerceIn(0, 255)
        val g = (toGamma(rgb.second.coerceIn(0.0, 1.0)) * 255.0).roundToInt().coerceIn(0, 255)
        val b = (toGamma(rgb.third.coerceIn(0.0, 1.0)) * 255.0).roundToInt().coerceIn(0, 255)
        val a = (alpha.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
        return Color(red = r, green = g, blue = b, alpha = a)
    }

    companion object {
        fun fromColor(color: Color): DshOklch {
            val r = toLinear(color.red.toDouble())
            val g = toLinear(color.green.toDouble())
            val b = toLinear(color.blue.toDouble())
            val lp = cbrt(0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b)
            val mp = cbrt(0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b)
            val sp = cbrt(0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b)
            val l = 0.2104542553 * lp + 0.7936177850 * mp - 0.0040720468 * sp
            val a = 1.9779984951 * lp - 2.4285922050 * mp + 0.4505937099 * sp
            val bb = 0.0259040371 * lp + 0.7827717662 * mp - 0.8086757660 * sp
            val c = sqrt(a * a + bb * bb)
            val h = ((atan2(bb, a) * 180.0 / Math.PI) % 360.0 + 360.0) % 360.0
            return DshOklch(l, c, h)
        }

        fun retint(color: Color, hueShift: Double, chromaScale: Double): Color {
            if (hueShift == 0.0 && chromaScale == 1.0) return color
            val o = fromColor(color)
            val nextH = ((o.h + hueShift) % 360.0 + 360.0) % 360.0
            return DshOklch(o.l, o.c * chromaScale, nextH).toColor(color.alpha)
        }

        private fun toLinearRgb(l: Double, c: Double, h: Double): Triple<Double, Double, Double> {
            val rad = h * Math.PI / 180.0
            val a = c * cos(rad)
            val b = c * sin(rad)
            val lp = l + 0.3963377774 * a + 0.2158037573 * b
            val mp = l - 0.1055613458 * a - 0.0638541728 * b
            val sp = l - 0.0894841775 * a - 1.2914855480 * b
            val l3 = lp * lp * lp
            val m3 = mp * mp * mp
            val s3 = sp * sp * sp
            return Triple(
                4.0767416621 * l3 - 3.3077115913 * m3 + 0.2309699292 * s3,
                -1.2684380046 * l3 + 2.6097574011 * m3 - 0.3413193965 * s3,
                -0.0041960863 * l3 - 0.7034186147 * m3 + 1.7076147010 * s3,
            )
        }

        private fun inGamut(rgb: Triple<Double, Double, Double>): Boolean {
            val eps = 1e-4
            return rgb.first in -eps..(1.0 + eps) &&
                rgb.second in -eps..(1.0 + eps) &&
                rgb.third in -eps..(1.0 + eps)
        }

        private fun cbrt(v: Double): Double = if (v < 0.0) -(-v).pow(1.0 / 3.0) else v.pow(1.0 / 3.0)
        private fun toLinear(v: Double): Double = if (v <= 0.04045) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
        private fun toGamma(v: Double): Double = if (v <= 0.0031308) 12.92 * v else 1.055 * v.pow(1.0 / 2.4) - 0.055
    }
}

/**
 * Curated accent palette ported directly from ccch1mneyyy/dsh-go `accent.dart`.
 * Includes all 6 curated palettes + OKLCH custom derivation + Android 12+ Monet wallpaper extraction.
 */
@Immutable
data class DshAccent(
    val id: String,
    val labelZh: String,
    val seed: Color,
    val pressed: Color,
    val container: Color,
    val onContainer: Color,
    val bubble: Color,
    val glow: Color,
    val seedDark: Color,
    val pressedDark: Color,
    val onSeedDark: Color,
    val containerDark: Color,
    val onContainerDark: Color,
    val bubbleDark: Color,
    val glowDark: Color,
    val tintHue: Double,
    val tintChroma: Double,
    val haze: Color,
    val hazeDark: Color,
) {
    fun seedFor(dark: Boolean): Color = if (dark) seedDark else seed
    fun containerFor(dark: Boolean): Color = if (dark) containerDark else container
    fun bubbleFor(dark: Boolean): Color = if (dark) bubbleDark else bubble
    fun glowFor(dark: Boolean): Color = if (dark) glowDark else glow
    fun hazeFor(dark: Boolean): Color = if (dark) hazeDark else haze

    fun backdropTop(dark: Boolean): Color {
        val base = if (dark) Color(0xFF1D222C) else Color(0xFFEBF1FE)
        return DshOklch.retint(base, hueShift = tintHue - BASE_HUE, chromaScale = tintChroma)
    }

    fun backdropBottom(dark: Boolean): Color {
        val base = if (dark) Color(0xFF171921) else Color(0xFFF6F7FC)
        return DshOklch.retint(base, hueShift = tintHue - BASE_HUE, chromaScale = tintChroma)
    }

    companion object {
        const val BASE_HUE = 264.0
        const val CUSTOM_ID = "custom"
        const val WALLPAPER_ID = "wallpaper"

        val MIST = DshAccent(
            id = "mist",
            labelZh = "雾蓝",
            seed = Color(0xFF4B67B4),
            pressed = Color(0xFF3D569D),
            container = Color(0xFFDEE8FF),
            onContainer = Color(0xFF213262),
            bubble = Color(0xFFD9E4FD),
            glow = Color(0xFFABC3FC),
            seedDark = Color(0xFF97B1F0),
            pressedDark = Color(0xFF859EDC),
            onSeedDark = Color(0xFF121C34),
            containerDark = Color(0xFF2E3C5F),
            onContainerDark = Color(0xFFD8E1F6),
            bubbleDark = Color(0xFF293144),
            glowDark = Color(0xFF51679D),
            tintHue = BASE_HUE,
            tintChroma = 1.0,
            haze = Color(0xFFD5CBEB),
            hazeDark = Color(0xFF514765),
        )

        val DAIQING = DshAccent(
            id = "daiqing",
            labelZh = "黛青",
            seed = Color(0xFF236185),
            pressed = Color(0xFF145071),
            container = Color(0xFFDBEAF5),
            onContainer = Color(0xFF123950),
            bubble = Color(0xFFD6E7F3),
            glow = Color(0xFFA2CAE5),
            seedDark = Color(0xFF8CB9D7),
            pressedDark = Color(0xFF79A6C4),
            onSeedDark = Color(0xFF0D1F2B),
            containerDark = Color(0xFF274152),
            onContainerDark = Color(0xFFD5E3ED),
            bubbleDark = Color(0xFF26333C),
            glowDark = Color(0xFF466E88),
            tintHue = 238.0,
            tintChroma = 0.9,
            haze = Color(0xFFC7D0EC),
            hazeDark = Color(0xFF444C66),
        )

        val DUSK = DshAccent(
            id = "dusk",
            labelZh = "暮紫",
            seed = Color(0xFF726291),
            pressed = Color(0xFF61517D),
            container = Color(0xFFEAE5F4),
            onContainer = Color(0xFF392F4C),
            bubble = Color(0xFFE6E1F1),
            glow = Color(0xFFC8BDE1),
            seedDark = Color(0xFFB8ABD2),
            pressedDark = Color(0xFFA598BF),
            onSeedDark = Color(0xFF1F1A29),
            containerDark = Color(0xFF40394F),
            onContainerDark = Color(0xFFE2DEEC),
            bubbleDark = Color(0xFF332F3B),
            glowDark = Color(0xFF6D6284),
            tintHue = 295.0,
            tintChroma = 0.85,
            haze = Color(0xFFE6C7D7),
            hazeDark = Color(0xFF5F4353),
        )

        val TURQUOISE = DshAccent(
            id = "turquoise",
            labelZh = "松石",
            seed = Color(0xFF34766F),
            pressed = Color(0xFF296760),
            container = Color(0xFFDBECE9),
            onContainer = Color(0xFF123D39),
            bubble = Color(0xFFD6E8E6),
            glow = Color(0xFFA3CEC8),
            seedDark = Color(0xFF8DBEB7),
            pressedDark = Color(0xFF7BABA4),
            onSeedDark = Color(0xFF0D211F),
            containerDark = Color(0xFF274340),
            onContainerDark = Color(0xFFD6E5E2),
            bubbleDark = Color(0xFF263533),
            glowDark = Color(0xFF47726D),
            tintHue = 190.0,
            tintChroma = 0.7,
            haze = Color(0xFFB9D7E3),
            hazeDark = Color(0xFF34525E),
        )

        val AMBER = DshAccent(
            id = "amber",
            labelZh = "琥珀",
            seed = Color(0xFF8D6636),
            pressed = Color(0xFF7A5528),
            container = Color(0xFFF2E6D9),
            onContainer = Color(0xFF483011),
            bubble = Color(0xFFEEE2D3),
            glow = Color(0xFFDCBE9D),
            seedDark = Color(0xFFCCAC87),
            pressedDark = Color(0xFFB99975),
            onSeedDark = Color(0xFF271A0C),
            containerDark = Color(0xFF4C3A25),
            onContainerDark = Color(0xFFEADFD3),
            bubbleDark = Color(0xFF392F24),
            glowDark = Color(0xFF7F6343),
            tintHue = 75.0,
            tintChroma = 0.75,
            haze = Color(0xFFEAC8C1),
            hazeDark = Color(0xFF64443D),
        )

        val GRAPHITE = DshAccent(
            id = "graphite",
            labelZh = "石墨",
            seed = Color(0xFF2C2E32),
            pressed = Color(0xFF1D1F23),
            container = Color(0xFFE3E6EC),
            onContainer = Color(0xFF2C2E32),
            bubble = Color(0xFFE0E3E8),
            glow = Color(0xFFBBBEC3),
            seedDark = Color(0xFFE5E8ED),
            pressedDark = Color(0xFFCED1D6),
            onSeedDark = Color(0xFF191B1E),
            containerDark = Color(0xFF3B3D41),
            onContainerDark = Color(0xFFDEE1E7),
            bubbleDark = Color(0xFF2E3034),
            glowDark = Color(0xFF616368),
            tintHue = 262.0,
            tintChroma = 0.25,
            haze = Color(0xFFCED1D6),
            hazeDark = Color(0xFF4A4D52),
        )

        val presets: List<DshAccent> = listOf(MIST, DAIQING, DUSK, TURQUOISE, AMBER, GRAPHITE)

        fun presetById(id: String?): DshAccent = presets.firstOrNull { it.id == id } ?: MIST

        fun hueColor(hue: Double, chroma: Double = 0.11): Color = DshOklch(0.53, chroma, hue).toColor()

        fun contrastRatio(a: Color, b: Color): Double {
            val la = a.luminance().toDouble()
            val lb = b.luminance().toDouble()
            return (max(la, lb) + 0.05) / (min(la, lb) + 0.05)
        }

        private fun guard(start: DshOklch, dark: Boolean, surface: Color, onAccent: Color): Color {
            fun ok(c: Color) = contrastRatio(c, surface) >= 3.0 && contrastRatio(onAccent, c) >= 4.5
            val first = start.toColor()
            if (ok(first)) return first
            var pass = if (dark) 1.0 else 0.0
            var fail = start.l
            repeat(24) {
                val mid = (pass + fail) / 2.0
                if (ok(start.copy(l = mid).toColor())) pass = mid else fail = mid
            }
            return start.copy(l = pass).toColor()
        }

        fun derive(pick: Color, id: String = CUSTOM_ID, labelZh: String = "自定义"): DshAccent {
            val o = DshOklch.fromColor(pick)
            val c = min(o.c, 0.13)
            val h = o.h
            val k = min(1.0, c / 0.1255)
            val tintChroma = 0.8 * k
            fun tone(l: Double, ratio: Double) = DshOklch(l, c * ratio, h).toColor()
            val onSeedDark = tone(0.231, 0.39)
            val lightL = o.l.coerceIn(0.30, 0.60)
            val seed = guard(DshOklch(lightL, c, h), dark = false, surface = Color(0xFFDFE4EE), onAccent = Color.White)
            val seedDark = guard(
                DshOklch(min(0.93, lightL + 0.234), c * 0.76, h),
                dark = true,
                surface = Color(0xFF343944),
                onAccent = onSeedDark,
            )
            val sl = DshOklch.fromColor(seed).l
            val sdl = DshOklch.fromColor(seedDark).l
            return DshAccent(
                id = id,
                labelZh = labelZh,
                seed = seed,
                pressed = tone(sl - 0.06, 0.95),
                container = tone(0.93, 0.26),
                onContainer = tone(0.33, 0.70),
                bubble = tone(0.918, 0.29),
                glow = tone(0.819, 0.68),
                seedDark = seedDark,
                pressedDark = tone(sdl - 0.06, 0.76),
                onSeedDark = onSeedDark,
                containerDark = tone(0.361, 0.51),
                onContainerDark = tone(0.909, 0.24),
                bubbleDark = tone(0.314, 0.29),
                glowDark = tone(0.52, 0.72),
                tintHue = h,
                tintChroma = tintChroma,
                haze = DshOklch(0.86, 0.045 * k, (h + 33.0) % 360.0).toColor(),
                hazeDark = DshOklch(0.42, 0.05 * k, (h + 33.0) % 360.0).toColor(),
            )
        }

        fun guardedSeed(pick: Color, dark: Boolean): Color = derive(pick).seedFor(dark)

        fun hueWheelColors(dark: Boolean): List<Color> =
            (0..360 step 15).map { h -> guardedSeed(hueColor((h % 360).toDouble()), dark) }

        /** Custom accent suggestions ported from dsh-go `CustomAccentPanel`. */
        val customSuggestions: List<Triple<Double, Double, String>> = listOf(
            Triple(22.0, 0.10, "珊瑚"),
            Triple(355.0, 0.10, "绯红"),
            Triple(52.0, 0.075, "赭黄"),
            Triple(135.0, 0.075, "苔绿"),
            Triple(215.0, 0.09, "湖蓝"),
            Triple(282.0, 0.12, "靛紫"),
        )

        /** Android 12+ Monet wallpaper seed matching dsh-go `DynamicColorPlugin.kt`. */
        fun wallpaperSeedColor(context: Context): Color? {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
            return runCatching {
                Color(context.getColor(android.R.color.system_accent1_500))
            }.getOrNull()
        }

        fun resolve(
            source: String,
            presetId: String,
            customColorArgb: Int,
            context: Context,
        ): DshAccent = when (source) {
            WALLPAPER_ID -> {
                val wp = wallpaperSeedColor(context)
                if (wp != null) derive(wp, id = WALLPAPER_ID, labelZh = "壁纸") else presetById(presetId)
            }
            CUSTOM_ID -> derive(Color(customColorArgb), id = CUSTOM_ID, labelZh = "自定义")
            else -> presetById(presetId)
        }

        fun argbOf(color: Color): Int = color.toArgb()
    }
}
