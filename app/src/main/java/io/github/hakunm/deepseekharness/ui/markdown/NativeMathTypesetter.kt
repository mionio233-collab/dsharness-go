package io.github.hakunm.deepseekharness.ui.markdown

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.Typeface
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import io.github.hakunm.deepseekharness.markdown.LaTeXMathParser
import io.github.hakunm.deepseekharness.markdown.MathAccentKind
import io.github.hakunm.deepseekharness.markdown.MathDisplayHint
import io.github.hakunm.deepseekharness.markdown.MathFontStyle
import io.github.hakunm.deepseekharness.markdown.MathLimitsStyle
import io.github.hakunm.deepseekharness.markdown.MathMatrixKind
import io.github.hakunm.deepseekharness.markdown.MathNode
import io.github.hakunm.deepseekharness.markdown.MathSpacingClass
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class RenderedMathFormula(
    val imageBitmap: ImageBitmap,
    val widthDp: Float,
    val heightDp: Float,
    val ascentDp: Float,
    val descentDp: Float,
    val byteSize: Int,
)

/**
 * High-speed, 100% offline, synchronous Android Canvas/Paint LaTeX math typesetter.
 * Mirrors iOS NativeMathTypesetter with TeX box metrics (width, ascent, descent, visualAscent),
 * stretchy vector delimiters, radical/vinculum paths, horizontal/vertical braces, matrix/cases/aligned
 * layouts, and a 24 MiB byte-bounded LruCache.
 */
object NativeMathTypesetter {
    private const val MAX_CACHE_BYTES = 24 * 1024 * 1024
    private const val MAX_DRAFT_CACHE_BYTES = 4 * 1024 * 1024
    private const val MAX_SINGLE_BITMAP_BYTES = 12L * 1024L * 1024L
    private const val MAX_BITMAP_WIDTH_PX = 4096
    private const val MAX_BITMAP_HEIGHT_PX = 2048
    private const val MAX_LAYOUT_DEPTH = 48

    private val cache = object : LruCache<String, RenderedMathFormula>(MAX_CACHE_BYTES) {
        override fun sizeOf(key: String, value: RenderedMathFormula): Int = max(1024, value.byteSize)
    }

    private val draftCache = object : LruCache<String, RenderedMathFormula>(MAX_DRAFT_CACHE_BYTES) {
        override fun sizeOf(key: String, value: RenderedMathFormula): Int = max(1024, value.byteSize)
    }

    fun clearCache() {
        cache.evictAll()
        draftCache.evictAll()
    }

    fun cacheKey(
        latex: String,
        fontSizeSp: Float,
        isDisplay: Boolean,
        inkColorArgb: Int,
        density: Float,
    ): String {
        val trimmed = latex.trim()
        val effDensity = density.coerceIn(1.5f, 4.0f)
        return "$trimmed|${(fontSizeSp * 10).roundToInt()}|${if (isDisplay) 1 else 0}|$inkColorArgb|${(effDensity * 10).roundToInt()}"
    }

    fun getCached(
        latex: String,
        fontSizeSp: Float,
        isDisplay: Boolean,
        inkColorArgb: Int,
        density: Float,
        cacheable: Boolean = true,
    ): RenderedMathFormula? {
        val key = cacheKey(latex, fontSizeSp, isDisplay, inkColorArgb, density)
        return cache.get(key) ?: draftCache.get(key)
    }

    fun render(
        latex: String,
        fontSizeSp: Float,
        isDisplay: Boolean,
        inkColorArgb: Int,
        density: Float,
        cacheable: Boolean = true,
    ): RenderedMathFormula {
        val trimmed = latex.trim()
        val effDensity = density.coerceIn(1.5f, 4.0f)
        val key = cacheKey(trimmed, fontSizeSp, isDisplay, inkColorArgb, effDensity)
        cache.get(key)?.let { return it }
        draftCache.get(key)?.let { hit ->
            if (cacheable) {
                cache.put(key, hit)
            }
            return hit
        }

        val ast = LaTeXMathParser.parse(trimmed)
        val fontSizePx = fontSizeSp * effDensity
        val layoutCtx = LayoutContext(inkColorArgb)
        val box = layoutCtx.layoutRoot(ast, fontSizePx, isDisplay)

        val padX = (if (isDisplay) 4f else 1.5f) * effDensity
        val padY = (if (isDisplay) 3f else 1f) * effDensity
        val rawW = max(2f, ceil(box.width + padX * 2f))
        val rawAscent = max(1f, ceil(box.ascent + padY))
        val rawDescent = max(0f, ceil(box.descent + padY))
        val rawH = max(2f, rawAscent + rawDescent)

        var downscale = min(1f, min(MAX_BITMAP_WIDTH_PX / rawW, MAX_BITMAP_HEIGHT_PX / rawH))
        val estBytes = ceil(rawW * downscale).toLong() * ceil(rawH * downscale).toLong() * 4L
        if (estBytes > MAX_SINGLE_BITMAP_BYTES) {
            val areaScale = kotlin.math.sqrt(MAX_SINGLE_BITMAP_BYTES.toDouble() / estBytes.toDouble()).toFloat()
            downscale *= areaScale.coerceIn(0.05f, 1f)
        }
        val bmpW = max(2, min(MAX_BITMAP_WIDTH_PX, ceil(rawW * downscale).toInt()))
        val bmpH = max(2, min(MAX_BITMAP_HEIGHT_PX, ceil(rawH * downscale).toInt()))

        val bitmap = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        if (downscale != 1f) {
            canvas.scale(downscale, downscale)
        }
        box.draw(canvas, padX, rawAscent)

        val rendered = RenderedMathFormula(
            imageBitmap = bitmap.asImageBitmap(),
            widthDp = rawW / effDensity,
            heightDp = rawH / effDensity,
            ascentDp = rawAscent / effDensity,
            descentDp = rawDescent / effDensity,
            byteSize = bitmap.allocationByteCount,
        )
        if (cacheable) {
            if (rendered.byteSize <= MAX_CACHE_BYTES) {
                cache.put(key, rendered)
            }
        } else {
            if (rendered.byteSize <= MAX_DRAFT_CACHE_BYTES) {
                draftCache.put(key, rendered)
            }
        }
        return rendered
    }

    private class MathBox(
        val width: Float,
        val ascent: Float,
        val descent: Float,
        val visualAscent: Float = ascent,
        val draw: (Canvas, Float, Float) -> Unit,
    ) {
        companion object {
            val EMPTY = MathBox(0f, 0f, 0f, 0f) { _, _, _ -> }
        }
    }

    private class LayoutContext(private val inkColor: Int) {
        private var depth = 0
        private val serifRegular = Typeface.SERIF
        private val serifItalic = Typeface.create(Typeface.SERIF, Typeface.ITALIC)
        private val serifBold = Typeface.create(Typeface.SERIF, Typeface.BOLD)
        private val sansRegular = Typeface.SANS_SERIF
        private val sansBold = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        private val monoRegular = Typeface.MONOSPACE

        fun layoutRoot(node: MathNode, fontSize: Float, isDisplay: Boolean): MathBox {
            if (node is MathNode.Group && node.children.any { it === MathNode.LineBreak }) {
                val lines = mutableListOf(mutableListOf<MathNode>())
                for (item in node.children) {
                    if (item === MathNode.LineBreak) {
                        lines += mutableListOf<MathNode>()
                    } else {
                        lines.last() += item
                    }
                }
                val nonEmpty = lines.filter { it.isNotEmpty() }
                if (nonEmpty.size > 1) {
                    return layoutMatrix(
                        kind = MathMatrixKind.GATHERED,
                        rows = nonEmpty.map { listOf(MathNode.Group(it)) },
                        fontSize = fontSize,
                        isDisplay = isDisplay,
                        color = inkColor,
                    )
                }
            }
            return layout(node, fontSize, isDisplay, inkColor)
        }

        private fun makeTextPaint(size: Float, style: MathFontStyle, color: Int, isCjk: Boolean = false): Paint =
            Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
                textSize = if (isCjk) size * 0.92f else if (style == MathFontStyle.MONOSPACE) size * 0.92f else size
                this.color = color
                typeface = if (isCjk) {
                    if (style == MathFontStyle.BOLD) sansBold else sansRegular
                } else {
                    when (style) {
                        MathFontStyle.ITALIC -> serifItalic
                        MathFontStyle.BOLD -> serifBold
                        MathFontStyle.SANS_SERIF -> sansRegular
                        MathFontStyle.MONOSPACE -> monoRegular
                        else -> serifRegular
                    }
                }
            }

        private fun makeStrokePaint(strokeW: Float, color: Int): Paint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.color = color
                this.style = Paint.Style.STROKE
                strokeWidth = strokeW
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
            }

        private fun makeFillPaint(color: Int): Paint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.color = color
                this.style = Paint.Style.FILL
            }

        private fun xHeight(fontSize: Float): Float {
            val p = makeTextPaint(fontSize, MathFontStyle.ROMAN, inkColor)
            val bounds = Rect()
            p.getTextBounds("x", 0, 1, bounds)
            return if (bounds.height() > 1) bounds.height().toFloat() else fontSize * 0.48f
        }

        private fun axisHeight(fontSize: Float): Float = max(fontSize * 0.24f, xHeight(fontSize) * 0.56f)

        private fun textBox(text: String, paint: Paint): MathBox {
            if (text.isEmpty()) return MathBox.EMPTY
            val width = max(0f, paint.measureText(text))
            val fm = paint.fontMetrics
            val ascent = max(0f, -fm.ascent)
            val descent = max(0f, fm.descent)
            val bounds = Rect()
            paint.getTextBounds(text, 0, text.length, bounds)
            val visAscent = if (bounds.height() > 0) max(0f, -bounds.top.toFloat()) else ascent
            return MathBox(width, ascent, descent, visAscent) { canvas, x, baselineY ->
                canvas.drawText(text, x, baselineY, paint)
            }
        }

        private fun hasCjk(s: String): Boolean = s.any { it.code > 0x2E80 }

        private fun layout(node: MathNode, fontSize: Float, isDisplay: Boolean, color: Int): MathBox {
            if (depth >= MAX_LAYOUT_DEPTH) {
                return textBox("…", makeTextPaint(fontSize, MathFontStyle.ROMAN, color))
            }
            depth++
            return try {
                layoutInternal(node, fontSize, isDisplay, color)
            } finally {
                depth--
            }
        }

        private fun layoutInternal(node: MathNode, fontSize: Float, isDisplay: Boolean, color: Int): MathBox = when (node) {
            is MathNode.Group -> layoutHorizontal(node.children, fontSize, isDisplay, color)
            is MathNode.Number -> textBox(node.value, makeTextPaint(fontSize, MathFontStyle.ROMAN, color))
            is MathNode.Variable -> {
                val isAsciiLatin = node.name.all { it in 'a'..'z' || it in 'A'..'Z' }
                val paint = makeTextPaint(fontSize, if (isAsciiLatin) MathFontStyle.ITALIC else MathFontStyle.ROMAN, color)
                val box = textBox(node.name, paint)
                val italicCorr = if (isAsciiLatin) fontSize * 0.032f else 0f
                MathBox(box.width + italicCorr, box.ascent, box.descent, box.visualAscent, box.draw)
            }
            is MathNode.Symbol -> {
                if (node.spacing == MathSpacingClass.BIG_OPERATOR) {
                    val scale = if (isDisplay) 1.48f else 1.18f
                    val raw = textBox(node.glyph, makeTextPaint(fontSize * scale, MathFontStyle.ROMAN, color))
                    val axis = axisHeight(fontSize)
                    val rawMidAboveBase = (raw.ascent - raw.descent) / 2f
                    val shiftDown = rawMidAboveBase - axis
                    MathBox(
                        width = raw.width,
                        ascent = max(0f, raw.ascent - shiftDown),
                        descent = max(0f, raw.descent + shiftDown),
                    ) { canvas, x, y ->
                        raw.draw(canvas, x, y + shiftDown)
                    }
                } else {
                    val isLowerGreek = node.glyph in italicGreekSet
                    val cjk = hasCjk(node.glyph)
                    val style = if (isLowerGreek) MathFontStyle.ITALIC else MathFontStyle.ROMAN
                    textBox(node.glyph, makeTextPaint(fontSize, style, color, isCjk = cjk))
                }
            }
            is MathNode.Function -> textBox(node.name, makeTextPaint(fontSize, MathFontStyle.ROMAN, color))
            is MathNode.Text -> textBox(node.text, makeTextPaint(fontSize, node.style, color, isCjk = hasCjk(node.text)))
            is MathNode.Space -> MathBox(node.em.toFloat() * fontSize, 0f, 0f, 0f) { _, _, _ -> }
            MathNode.LineBreak -> MathBox.EMPTY
            is MathNode.Fraction -> layoutFraction(
                node.numerator, node.denominator, node.hasRule, node.displayHint, fontSize, isDisplay, color,
            )
            is MathNode.Sqrt -> layoutSqrt(node.index, node.radicand, fontSize, isDisplay, color)
            is MathNode.Script -> layoutScript(node.base, node.sub, node.sup, node.limits, fontSize, isDisplay, color)
            is MathNode.Delimited -> {
                val inner = layout(node.body, fontSize, isDisplay, color)
                wrapDelimiters(node.left, inner, node.right, fontSize, color)
            }
            is MathNode.Accent -> layoutAccent(node.kind, node.body, fontSize, isDisplay, color)
            is MathNode.Matrix -> layoutMatrix(node.kind, node.rows, fontSize, isDisplay, color)
            is MathNode.Boxed -> {
                val inner = layout(node.body, fontSize, isDisplay, color)
                val pad = max(4f, fontSize * 0.24f)
                val strokeW = max(1f, fontSize * 0.055f)
                val w = inner.width + pad * 2f
                val a = inner.ascent + pad
                val d = inner.descent + pad
                val strokePaint = makeStrokePaint(strokeW, color)
                MathBox(w, a, d) { canvas, x, y ->
                    inner.draw(canvas, x + pad, y)
                    canvas.drawRect(
                        x + strokeW / 2f,
                        y - a + strokeW / 2f,
                        x + w - strokeW / 2f,
                        y + d - strokeW / 2f,
                        strokePaint,
                    )
                }
            }
            is MathNode.Colored -> layout(node.body, fontSize, isDisplay, resolveColor(node.colorName) ?: color)
        }

        private fun spacingClass(node: MathNode): MathSpacingClass = when (node) {
            is MathNode.Symbol -> node.spacing
            is MathNode.Function -> MathSpacingClass.BIG_OPERATOR
            is MathNode.Script -> spacingClass(node.base)
            else -> MathSpacingClass.ORDINARY
        }

        private fun isUnaryLeading(cls: MathSpacingClass?): Boolean = when (cls) {
            null, MathSpacingClass.BINARY, MathSpacingClass.RELATION,
            MathSpacingClass.OPEN, MathSpacingClass.PUNCTUATION, MathSpacingClass.BIG_OPERATOR -> true
            MathSpacingClass.ORDINARY, MathSpacingClass.CLOSE -> false
        }

        private fun layoutHorizontal(nodes: List<MathNode>, fontSize: Float, isDisplay: Boolean, color: Int): MathBox {
            if (nodes.isEmpty()) return MathBox.EMPTY
            val placed = mutableListOf<Pair<MathBox, Float>>()
            var cursorX = 0f
            var maxRight = 0f
            var maxAscent = 0f
            var maxDescent = 0f
            var maxVisualAscent = 0f
            var prevClass: MathSpacingClass? = null

            nodes.forEachIndexed { idx, node ->
                var curClass = spacingClass(node)
                if (curClass == MathSpacingClass.BINARY && isUnaryLeading(prevClass)) {
                    curClass = MathSpacingClass.ORDINARY
                }
                if (prevClass != null && idx > 0) {
                    var gap = when {
                        curClass == MathSpacingClass.RELATION || prevClass == MathSpacingClass.RELATION -> fontSize * 0.25f
                        curClass == MathSpacingClass.BINARY || prevClass == MathSpacingClass.BINARY -> fontSize * 0.20f
                        prevClass == MathSpacingClass.PUNCTUATION -> fontSize * 0.17f
                        prevClass == MathSpacingClass.BIG_OPERATOR &&
                            curClass != MathSpacingClass.CLOSE && curClass != MathSpacingClass.PUNCTUATION -> fontSize * 0.15f
                        curClass == MathSpacingClass.BIG_OPERATOR && prevClass != MathSpacingClass.OPEN -> fontSize * 0.15f
                        else -> 0f
                    }
                    if (prevClass == MathSpacingClass.ORDINARY && curClass == MathSpacingClass.OPEN) gap = 0f
                    cursorX += gap
                }
                val box = layout(node, fontSize, isDisplay, color)
                placed += box to cursorX
                if (box.width > 0f) maxRight = max(maxRight, cursorX + box.width)
                cursorX = max(0f, cursorX + box.width)
                maxAscent = max(maxAscent, box.ascent)
                maxDescent = max(maxDescent, box.descent)
                maxVisualAscent = max(maxVisualAscent, box.visualAscent)
                if (node !is MathNode.Space) prevClass = curClass
            }

            val finalWidth = max(cursorX, maxRight)
            return MathBox(finalWidth, maxAscent, maxDescent, maxVisualAscent) { canvas, x, y ->
                for ((box, bx) in placed) {
                    box.draw(canvas, x + bx, y)
                }
            }
        }

        private fun layoutFraction(
            numerator: MathNode,
            denominator: MathNode,
            hasRule: Boolean,
            displayHint: MathDisplayHint?,
            fontSize: Float,
            isDisplay: Boolean,
            color: Int,
        ): MathBox {
            val effectiveDisplay = when (displayHint) {
                MathDisplayHint.DISPLAY -> true
                MathDisplayHint.TEXT -> false
                null -> isDisplay
            }
            val childScale = if (effectiveDisplay) 0.88f else 0.76f
            val childSize = max(9.5f, fontSize * childScale)
            val numBox = layout(numerator, childSize, false, color)
            val denBox = layout(denominator, childSize, false, color)

            val axis = axisHeight(fontSize)
            val ruleH = if (hasRule) max(1f, fontSize * 0.055f) else 0f
            val gapTop = max(2f, fontSize * (if (effectiveDisplay) 0.16f else 0.12f))
            val gapBot = max(2f, fontSize * (if (effectiveDisplay) 0.16f else 0.12f))
            val sidePad = max(2.2f, fontSize * 0.14f)

            val innerW = max(numBox.width, denBox.width)
            val totalW = innerW + sidePad * 2f
            val numBaselineAbove = axis + ruleH / 2f + gapTop + numBox.descent
            val denBaselineBelow = (ruleH / 2f + gapBot + denBox.ascent) - axis
            val ascent = max(axis + ruleH / 2f, numBaselineAbove + numBox.ascent)
            val descent = max(0f, denBaselineBelow + denBox.descent)
            val fillPaint = if (hasRule) makeFillPaint(color) else null

            return MathBox(totalW, ascent, descent) { canvas, x, y ->
                numBox.draw(canvas, x + (totalW - numBox.width) / 2f, y - numBaselineAbove)
                denBox.draw(canvas, x + (totalW - denBox.width) / 2f, y + denBaselineBelow)
                if (fillPaint != null) {
                    val ruleY = y - axis - ruleH / 2f
                    canvas.drawRect(
                        x + sidePad * 0.35f,
                        ruleY,
                        x + totalW - sidePad * 0.35f,
                        ruleY + ruleH,
                        fillPaint,
                    )
                }
            }
        }

        private fun layoutSqrt(index: MathNode?, radicand: MathNode, fontSize: Float, isDisplay: Boolean, color: Int): MathBox {
            val radBox = layout(radicand, fontSize, isDisplay, color)
            val ruleH = max(1f, fontSize * 0.058f)
            val clearance = max(2f, fontSize * 0.15f)
            val hookW = max(9f, fontSize * 0.56f)
            val padL = max(1.5f, fontSize * 0.08f)
            val padR = max(2f, fontSize * 0.12f)

            val topAbove = max(radBox.ascent, fontSize * 0.62f) + clearance + ruleH
            val botBelow = max(radBox.descent, fontSize * 0.10f)

            var idxBox: MathBox? = null
            var idxLead = 0f
            if (index != null) {
                val ib = layout(index, max(8.5f, fontSize * 0.56f), false, color)
                idxBox = ib
                idxLead = max(0f, ib.width - hookW * 0.35f)
            }

            val totalW = idxLead + hookW + padL + radBox.width + padR
            val idxAscentNeed = idxBox?.let {
                val tickHeight = (topAbove + botBelow) * 0.48f
                max(0f, tickHeight - botBelow + it.descent + it.ascent + 2f)
            } ?: 0f
            val ascent = max(topAbove + ruleH * 0.5f, idxAscentNeed)
            val downPaint = makeStrokePaint(ruleH * 1.45f, color)
            val upPaint = makeStrokePaint(ruleH, color)

            return MathBox(totalW, ascent, botBelow) { canvas, x, y ->
                val hookX = x + idxLead
                val topY = y - topAbove + ruleH * 0.5f
                val botY = y + botBelow
                val radHeight = max(8f, botY - topY)
                val tickY = botY - radHeight * 0.42f

                val downPath = Path().apply {
                    moveTo(hookX + 0.8f, tickY + 1.5f)
                    lineTo(hookX + hookW * 0.24f, tickY)
                    lineTo(hookX + hookW * 0.50f, botY - ruleH * 0.4f)
                }
                canvas.drawPath(downPath, downPaint)

                val upPath = Path().apply {
                    moveTo(hookX + hookW * 0.50f, botY - ruleH * 0.4f)
                    lineTo(hookX + hookW, topY)
                    lineTo(x + totalW - padR * 0.3f, topY)
                }
                canvas.drawPath(upPath, upPaint)

                if (idxBox != null) {
                    val ix = max(x, hookX + hookW * 0.36f - idxBox.width)
                    val iy = tickY - idxBox.descent - 2.2f
                    idxBox.draw(canvas, ix, iy)
                }
                radBox.draw(canvas, hookX + hookW + padL, y)
            }
        }

        private fun isLimitsBase(base: MathNode): Boolean = when (base) {
            is MathNode.Symbol -> base.spacing == MathSpacingClass.BIG_OPERATOR && base.glyph !in setOf("∫", "∬", "∭", "∮")
            is MathNode.Function -> base.name in setOf("lim", "limsup", "liminf", "max", "min", "sup", "inf", "argmax", "argmin", "Pr", "det", "gcd")
            else -> false
        }

        private fun layoutScript(
            base: MathNode,
            sub: MathNode?,
            sup: MathNode?,
            limits: MathLimitsStyle,
            fontSize: Float,
            isDisplay: Boolean,
            color: Int,
        ): MathBox {
            val baseBox = layout(base, fontSize, isDisplay, color)
            val scriptSize = max(8.8f, fontSize * 0.68f)
            val subBox = sub?.let { layout(it, scriptSize, false, color) }
            val supBox = sup?.let { layout(it, scriptSize, false, color) }

            val useAboveBelow = when (limits) {
                MathLimitsStyle.ABOVE_BELOW -> true
                MathLimitsStyle.SIDE -> false
                MathLimitsStyle.AUTOMATIC -> isDisplay && isLimitsBase(base)
            }

            if (useAboveBelow) {
                val gap = max(2f, fontSize * 0.13f)
                val totalW = max(baseBox.width, max(subBox?.width ?: 0f, supBox?.width ?: 0f))
                val supBaseAbove = supBox?.let { baseBox.ascent + gap + it.descent } ?: 0f
                val subBaseBelow = subBox?.let { baseBox.descent + gap + it.ascent } ?: 0f
                val ascent = supBox?.let { supBaseAbove + it.ascent } ?: baseBox.ascent
                val descent = subBox?.let { subBaseBelow + it.descent } ?: baseBox.descent
                return MathBox(totalW, ascent, descent) { canvas, x, y ->
                    baseBox.draw(canvas, x + (totalW - baseBox.width) / 2f, y)
                    supBox?.draw(canvas, x + (totalW - supBox.width) / 2f, y - supBaseAbove)
                    subBox?.draw(canvas, x + (totalW - subBox.width) / 2f, y + subBaseBelow)
                }
            }

            val xh = xHeight(fontSize)
            val scriptGap = max(0.5f, fontSize * 0.022f)
            var supShift = max(xh * 0.62f, baseBox.visualAscent - scriptSize * 0.24f)
            var subShift = max(xh * 0.34f, baseBox.descent + scriptSize * 0.16f)

            if (supBox != null && subBox != null) {
                val supBottomAboveBase = supShift - supBox.descent
                val subTopAboveBase = -(subShift - subBox.visualAscent)
                val minClearance = max(1.5f, fontSize * 0.09f)
                val overlap = (subTopAboveBase + minClearance) - supBottomAboveBase
                if (overlap > 0f) {
                    supShift += overlap * 0.55f
                    subShift += overlap * 0.45f
                }
            }

            val scriptsW = max(supBox?.width ?: 0f, subBox?.width ?: 0f)
            val totalW = baseBox.width + scriptGap + scriptsW
            val ascent = max(baseBox.ascent, supBox?.let { supShift + it.ascent } ?: 0f)
            val visualAscent = max(baseBox.visualAscent, supBox?.let { supShift + it.visualAscent } ?: 0f)
            val descent = max(baseBox.descent, subBox?.let { subShift + it.descent } ?: 0f)

            return MathBox(totalW, ascent, descent, visualAscent) { canvas, x, y ->
                baseBox.draw(canvas, x, y)
                val sx = x + baseBox.width + scriptGap
                supBox?.draw(canvas, sx, y - supShift)
                subBox?.draw(canvas, sx, y + subShift)
            }
        }

        private fun wrapDelimiters(left: String, body: MathBox, right: String, fontSize: Float, color: Int): MathBox {
            val axis = axisHeight(fontSize)
            val halfH = max(max(body.ascent - axis, body.descent + axis), fontSize * 0.58f) + max(1.5f, fontSize * 0.10f)
            val totalH = halfH * 2f
            val leftBox = delimiterBox(left, totalH, fontSize, axis, color)
            val rightBox = delimiterBox(right, totalH, fontSize, axis, color)
            val pad = max(1.2f, fontSize * 0.08f)
            val hasL = left.isNotEmpty()
            val hasR = right.isNotEmpty()
            val w = leftBox.width + (if (hasL) pad else 0f) + body.width + (if (hasR) pad else 0f) + rightBox.width
            val ascent = max(body.ascent, max(leftBox.ascent, rightBox.ascent))
            val descent = max(body.descent, max(leftBox.descent, rightBox.descent))
            return MathBox(w, ascent, descent) { canvas, x, y ->
                var cx = x
                if (hasL) {
                    leftBox.draw(canvas, cx, y)
                    cx += leftBox.width + pad
                }
                body.draw(canvas, cx, y)
                cx += body.width + (if (hasR) pad else 0f)
                if (hasR) rightBox.draw(canvas, cx, y)
            }
        }

        private fun delimiterBox(delim: String, targetHeight: Float, fontSize: Float, axis: Float, color: Int): MathBox {
            if (delim.isEmpty()) return MathBox.EMPTY
            if (targetHeight <= fontSize * 1.38f) {
                return textBox(delim, makeTextPaint(fontSize, MathFontStyle.ROMAN, color))
            }
            val halfH = targetHeight / 2f
            val ascent = axis + halfH
            val descent = max(0f, halfH - axis)
            val strokeW = max(1.2f, min(fontSize * 0.075f, targetHeight * 0.055f))
            val width = when (delim) {
                "(", ")" -> max(fontSize * 0.36f, min(fontSize * 0.72f, targetHeight * 0.16f + fontSize * 0.2f))
                "[", "]", "⌊", "⌋", "⌈", "⌉" -> fontSize * 0.38f
                "{", "}" -> max(fontSize * 0.48f, min(fontSize * 0.85f, targetHeight * 0.14f + fontSize * 0.28f))
                "|" -> fontSize * 0.24f
                "‖" -> fontSize * 0.38f
                "⟨", "⟩" -> max(fontSize * 0.40f, min(fontSize * 0.75f, targetHeight * 0.16f + fontSize * 0.2f))
                else -> return textBox(delim, makeTextPaint(min(fontSize * 1.4f, targetHeight * 0.72f), MathFontStyle.ROMAN, color))
            }
            val strokePaint = makeStrokePaint(strokeW, color)
            return MathBox(width, ascent, descent) { canvas, x, y ->
                val topY = y - ascent + strokeW
                val botY = y + descent - strokeW
                val midY = (topY + botY) / 2f
                val p = Path()
                when (delim) {
                    "(" -> {
                        val xOut = x + width - strokeW
                        val xIn = x + strokeW
                        p.moveTo(xOut, topY)
                        p.cubicTo(xIn, topY + (botY - topY) * 0.22f, xIn, topY + (botY - topY) * 0.78f, xOut, botY)
                    }
                    ")" -> {
                        val xOut = x + strokeW
                        val xIn = x + width - strokeW
                        p.moveTo(xOut, topY)
                        p.cubicTo(xIn, topY + (botY - topY) * 0.22f, xIn, topY + (botY - topY) * 0.78f, xOut, botY)
                    }
                    "[" -> {
                        p.moveTo(x + width - strokeW, topY)
                        p.lineTo(x + strokeW, topY)
                        p.lineTo(x + strokeW, botY)
                        p.lineTo(x + width - strokeW, botY)
                    }
                    "]" -> {
                        p.moveTo(x + strokeW, topY)
                        p.lineTo(x + width - strokeW, topY)
                        p.lineTo(x + width - strokeW, botY)
                        p.lineTo(x + strokeW, botY)
                    }
                    "⌊" -> {
                        p.moveTo(x + strokeW, topY); p.lineTo(x + strokeW, botY); p.lineTo(x + width - strokeW, botY)
                    }
                    "⌋" -> {
                        p.moveTo(x + width - strokeW, topY); p.lineTo(x + width - strokeW, botY); p.lineTo(x + strokeW, botY)
                    }
                    "⌈" -> {
                        p.moveTo(x + width - strokeW, topY); p.lineTo(x + strokeW, topY); p.lineTo(x + strokeW, botY)
                    }
                    "⌉" -> {
                        p.moveTo(x + strokeW, topY); p.lineTo(x + width - strokeW, topY); p.lineTo(x + width - strokeW, botY)
                    }
                    "{" -> {
                        val xR = x + width - strokeW
                        val xM = x + width * 0.48f
                        val xL = x + strokeW
                        val r = min(fontSize * 0.35f, (botY - topY) * 0.18f)
                        p.moveTo(xR, topY)
                        p.quadTo(xM, topY, xM, topY + r)
                        p.lineTo(xM, midY - r)
                        p.quadTo(xM, midY, xL, midY)
                        p.quadTo(xM, midY, xM, midY + r)
                        p.lineTo(xM, botY - r)
                        p.quadTo(xM, botY, xR, botY)
                    }
                    "}" -> {
                        val xL = x + strokeW
                        val xM = x + width * 0.52f
                        val xR = x + width - strokeW
                        val r = min(fontSize * 0.35f, (botY - topY) * 0.18f)
                        p.moveTo(xL, topY)
                        p.quadTo(xM, topY, xM, topY + r)
                        p.lineTo(xM, midY - r)
                        p.quadTo(xM, midY, xR, midY)
                        p.quadTo(xM, midY, xM, midY + r)
                        p.lineTo(xM, botY - r)
                        p.quadTo(xM, botY, xL, botY)
                    }
                    "|" -> {
                        val cx = x + width / 2f
                        p.moveTo(cx, topY); p.lineTo(cx, botY)
                    }
                    "‖" -> {
                        val x1 = x + width * 0.32f
                        val x2 = x + width * 0.68f
                        p.moveTo(x1, topY); p.lineTo(x1, botY)
                        p.moveTo(x2, topY); p.lineTo(x2, botY)
                    }
                    "⟨" -> {
                        p.moveTo(x + width - strokeW, topY); p.lineTo(x + strokeW, midY); p.lineTo(x + width - strokeW, botY)
                    }
                    "⟩" -> {
                        p.moveTo(x + strokeW, topY); p.lineTo(x + width - strokeW, midY); p.lineTo(x + strokeW, botY)
                    }
                }
                canvas.drawPath(p, strokePaint)
            }
        }

        private fun layoutAccent(kind: MathAccentKind, body: MathNode, fontSize: Float, isDisplay: Boolean, color: Int): MathBox {
            val inner = layout(body, fontSize, isDisplay, color)
            val strokeW = max(1f, fontSize * 0.055f)
            val gap = max(1.8f, fontSize * 0.12f)
            val strokePaint = makeStrokePaint(strokeW, color)
            val fillPaint = makeFillPaint(color)

            return when (kind) {
                MathAccentKind.UNDERLINE -> {
                    val extraD = gap + strokeW + 1f
                    MathBox(inner.width, inner.ascent, inner.descent + extraD) { canvas, x, y ->
                        inner.draw(canvas, x, y)
                        val ly = y + inner.descent + gap
                        canvas.drawLine(x, ly, x + inner.width, ly, strokePaint)
                    }
                }
                MathAccentKind.UNDERBRACE -> {
                    val braceH = max(5f, fontSize * 0.30f)
                    MathBox(inner.width, inner.ascent, inner.descent + gap + braceH) { canvas, x, y ->
                        inner.draw(canvas, x, y)
                        drawHorizontalBrace(canvas, x, y + inner.descent + gap, inner.width, braceH, true, strokePaint)
                    }
                }
                MathAccentKind.OVERBRACE -> {
                    val braceH = max(5f, fontSize * 0.30f)
                    MathBox(inner.width, inner.ascent + gap + braceH, inner.descent) { canvas, x, y ->
                        inner.draw(canvas, x, y)
                        drawHorizontalBrace(canvas, x, y - inner.ascent - gap - braceH, inner.width, braceH, false, strokePaint)
                    }
                }
                MathAccentKind.CANCEL -> {
                    val cancelPaint = makeStrokePaint(strokeW, AndroidColor.argb(
                        (AndroidColor.alpha(color) * 0.78f).roundToInt(),
                        AndroidColor.red(color), AndroidColor.green(color), AndroidColor.blue(color),
                    ))
                    MathBox(inner.width, inner.ascent, inner.descent) { canvas, x, y ->
                        inner.draw(canvas, x, y)
                        canvas.drawLine(x, y + inner.descent, x + inner.width, y - inner.ascent, cancelPaint)
                    }
                }
                else -> {
                    val accentH = when (kind) {
                        MathAccentKind.BAR, MathAccentKind.OVERLINE -> strokeW + 1f
                        MathAccentKind.DOT, MathAccentKind.DDOT -> max(2.4f, fontSize * 0.14f)
                        else -> max(3.6f, fontSize * 0.22f)
                    }
                    val topGap = max(1.5f, fontSize * 0.11f)
                    val anchorTop = max(inner.visualAscent, fontSize * 0.38f)
                    val newVisualAscent = anchorTop + topGap + accentH
                    val newAscent = max(inner.ascent, newVisualAscent)

                    MathBox(inner.width, newAscent, inner.descent, newVisualAscent) { canvas, x, y ->
                        inner.draw(canvas, x, y)
                        val baseTopY = y - anchorTop - topGap
                        val x0 = x + 0.5f
                        val x1 = x + max(4f, inner.width) - 0.5f
                        val midX = (x0 + x1) / 2f

                        when (kind) {
                            MathAccentKind.BAR, MathAccentKind.OVERLINE -> {
                                val ly = baseTopY - strokeW * 0.5f
                                canvas.drawLine(x0, ly, x1, ly, strokePaint)
                            }
                            MathAccentKind.VEC, MathAccentKind.OVERRIGHTARROW -> {
                                val ly = baseTopY - accentH * 0.5f
                                val head = max(2.6f, fontSize * 0.16f)
                                canvas.drawLine(x0, ly, x1, ly, strokePaint)
                                val p = Path().apply {
                                    moveTo(x1 - head, ly - head * 0.65f)
                                    lineTo(x1, ly)
                                    lineTo(x1 - head, ly + head * 0.65f)
                                }
                                canvas.drawPath(p, strokePaint)
                            }
                            MathAccentKind.OVERLEFTARROW -> {
                                val ly = baseTopY - accentH * 0.5f
                                val head = max(2.6f, fontSize * 0.16f)
                                canvas.drawLine(x0, ly, x1, ly, strokePaint)
                                val p = Path().apply {
                                    moveTo(x0 + head, ly - head * 0.65f)
                                    lineTo(x0, ly)
                                    lineTo(x0 + head, ly + head * 0.65f)
                                }
                                canvas.drawPath(p, strokePaint)
                            }
                            MathAccentKind.HAT, MathAccentKind.WIDEHAT -> {
                                val span = if (kind == MathAccentKind.WIDEHAT) (x1 - x0) else min(x1 - x0, max(6.5f, fontSize * 0.42f))
                                val p = Path().apply {
                                    moveTo(midX - span / 2f, baseTopY)
                                    lineTo(midX, baseTopY - accentH)
                                    lineTo(midX + span / 2f, baseTopY)
                                }
                                canvas.drawPath(p, strokePaint)
                            }
                            MathAccentKind.TILDE, MathAccentKind.WIDETILDE -> {
                                val span = if (kind == MathAccentKind.WIDETILDE) (x1 - x0) else min(x1 - x0, max(7f, fontSize * 0.45f))
                                val tx0 = midX - span / 2f
                                val tx1 = midX + span / 2f
                                val yMid = baseTopY - accentH * 0.5f
                                val p = Path().apply {
                                    moveTo(tx0, yMid + accentH * 0.35f)
                                    cubicTo(
                                        tx0 + span * 0.33f, yMid - accentH * 0.85f,
                                        tx0 + span * 0.67f, yMid + accentH * 0.85f,
                                        tx1, yMid - accentH * 0.35f,
                                    )
                                }
                                canvas.drawPath(p, strokePaint)
                            }
                            MathAccentKind.DOT -> {
                                val r = max(1.2f, fontSize * 0.068f)
                                canvas.drawCircle(midX, baseTopY - r, r, fillPaint)
                            }
                            MathAccentKind.DDOT -> {
                                val r = max(1.1f, fontSize * 0.064f)
                                val sep = max(2.8f, fontSize * 0.16f)
                                canvas.drawCircle(midX - sep / 2f, baseTopY - r, r, fillPaint)
                                canvas.drawCircle(midX + sep / 2f, baseTopY - r, r, fillPaint)
                            }
                            else -> Unit
                        }
                    }
                }
            }
        }

        private fun drawHorizontalBrace(
            canvas: Canvas,
            x: Float,
            y: Float,
            width: Float,
            height: Float,
            pointingDown: Boolean,
            paint: Paint,
        ) {
            val midX = x + width / 2f
            val yBase = if (pointingDown) y else y + height
            val yTip = if (pointingDown) y + height else y
            val yMid = (yBase + yTip) / 2f
            val r = min(height * 1.1f, width * 0.18f)
            val p = Path().apply {
                moveTo(x + 1f, yBase)
                quadTo(x + 1f, yMid, x + 1f + r, yMid)
                lineTo(midX - r, yMid)
                quadTo(midX, yMid, midX, yTip)
                quadTo(midX, yMid, midX + r, yMid)
                lineTo(x + width - 1f - r, yMid)
                quadTo(x + width - 1f, yMid, x + width - 1f, yBase)
            }
            canvas.drawPath(p, paint)
        }

        private fun layoutMatrix(
            kind: MathMatrixKind,
            rows: List<List<MathNode>>,
            fontSize: Float,
            isDisplay: Boolean,
            color: Int,
        ): MathBox {
            if (rows.isEmpty()) return MathBox.EMPTY
            val cellSize = when {
                kind == MathMatrixKind.SMALLMATRIX -> max(9f, fontSize * 0.72f)
                isDisplay -> fontSize
                else -> fontSize * 0.88f
            }
            val cellDisplay = if (kind in setOf(MathMatrixKind.ALIGNED, MathMatrixKind.GATHERED, MathMatrixKind.CASES, MathMatrixKind.RCASES)) {
                isDisplay
            } else {
                false
            }
            val numCols = rows.maxOfOrNull { it.size } ?: 0
            if (numCols == 0) return MathBox.EMPTY

            val cellBoxes = ArrayList<List<MathBox>>(rows.size)
            val colWidths = FloatArray(numCols)
            val rowAscents = FloatArray(rows.size)
            val rowDescents = FloatArray(rows.size)

            rows.forEachIndexed { rIdx, row ->
                val boxRow = ArrayList<MathBox>(numCols)
                for (cIdx in 0 until numCols) {
                    val node = row.getOrElse(cIdx) { MathNode.Group(emptyList()) }
                    val b = layout(node, cellSize, cellDisplay, color)
                    boxRow += b
                    colWidths[cIdx] = max(colWidths[cIdx], b.width)
                    rowAscents[rIdx] = max(rowAscents[rIdx], max(b.ascent, cellSize * 0.58f))
                    rowDescents[rIdx] = max(rowDescents[rIdx], max(b.descent, cellSize * 0.22f))
                }
                cellBoxes += boxRow
            }

            val colGap = when (kind) {
                MathMatrixKind.ALIGNED -> max(4f, cellSize * 0.24f)
                MathMatrixKind.CASES, MathMatrixKind.RCASES -> max(12f, cellSize * 0.85f)
                MathMatrixKind.SMALLMATRIX -> max(6f, cellSize * 0.45f)
                else -> max(10f, cellSize * 0.72f)
            }
            val rowGap = max(4.5f, cellSize * (if (kind == MathMatrixKind.SMALLMATRIX) 0.24f else 0.36f))
            val totalW = colWidths.sum() + colGap * max(0, numCols - 1)
            val totalH = (0 until rows.size).sumOf { (rowAscents[it] + rowDescents[it]).toDouble() }.toFloat() +
                rowGap * max(0, rows.size - 1)

            val axis = axisHeight(fontSize)
            val ascent = totalH / 2f + axis
            val descent = max(0f, totalH / 2f - axis)

            val bodyBox = MathBox(totalW, ascent, descent) { canvas, x, y ->
                var curTopY = y - ascent
                for (rIdx in rows.indices) {
                    val baselineY = curTopY + rowAscents[rIdx]
                    var curX = x
                    for (cIdx in 0 until numCols) {
                        val b = cellBoxes[rIdx][cIdx]
                        val cw = colWidths[cIdx]
                        val offsetX = when (kind) {
                            MathMatrixKind.ALIGNED -> if (cIdx % 2 == 0) (cw - b.width) else 0f
                            MathMatrixKind.CASES, MathMatrixKind.RCASES -> 0f
                            else -> (cw - b.width) / 2f
                        }
                        b.draw(canvas, curX + offsetX, baselineY)
                        curX += cw + colGap
                    }
                    curTopY += rowAscents[rIdx] + rowDescents[rIdx] + rowGap
                }
            }

            return when (kind) {
                MathMatrixKind.PMATRIX -> wrapDelimiters("(", bodyBox, ")", fontSize, color)
                MathMatrixKind.BMATRIX -> wrapDelimiters("[", bodyBox, "]", fontSize, color)
                MathMatrixKind.BRACE_MATRIX -> wrapDelimiters("{", bodyBox, "}", fontSize, color)
                MathMatrixKind.VMATRIX -> wrapDelimiters("|", bodyBox, "|", fontSize, color)
                MathMatrixKind.DOUBLE_VMATRIX -> wrapDelimiters("‖", bodyBox, "‖", fontSize, color)
                MathMatrixKind.CASES -> wrapDelimiters("{", bodyBox, "", fontSize, color)
                MathMatrixKind.RCASES -> wrapDelimiters("", bodyBox, "}", fontSize, color)
                MathMatrixKind.MATRIX,
                MathMatrixKind.SMALLMATRIX,
                MathMatrixKind.ALIGNED,
                MathMatrixKind.GATHERED,
                MathMatrixKind.ARRAY -> bodyBox
            }
        }

        companion object {
            private val italicGreekSet = setOf(
                "α", "β", "γ", "δ", "ϵ", "ε", "ζ", "η", "θ", "ϑ", "ι", "κ", "ϰ",
                "λ", "μ", "ν", "ξ", "ο", "π", "ϖ", "ρ", "ϱ", "σ", "ς", "τ", "υ",
                "ϕ", "φ", "χ", "ψ", "ω",
            )

            private fun resolveColor(raw: String): Int? = when (val t = raw.trim().lowercase()) {
                "red" -> 0xFFEF4444.toInt()
                "blue" -> 0xFF2563EB.toInt()
                "green" -> 0xFF16A34A.toInt()
                "orange" -> 0xFFF97316.toInt()
                "purple" -> 0xFF9333EA.toInt()
                "pink" -> 0xFFEC4899.toInt()
                "teal", "cyan" -> 0xFF0D9488.toInt()
                "gray", "grey" -> 0xFF6B7280.toInt()
                "yellow", "gold" -> 0xFFEAB308.toInt()
                "brown" -> 0xFF92400E.toInt()
                "indigo" -> 0xFF4F46E5.toInt()
                else -> if (t.startsWith("#") && t.length == 7) {
                    runCatching { AndroidColor.parseColor(t) }.getOrNull()
                } else {
                    null
                }
            }
        }
    }
}
