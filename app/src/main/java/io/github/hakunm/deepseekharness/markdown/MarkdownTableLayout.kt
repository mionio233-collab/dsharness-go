package io.github.hakunm.deepseekharness.markdown

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// MARK: - Markdown Table Alignment, Formatting & Deterministic Column Layout Engine (1:1 port of iOS MarkdownTableLayout.swift)

enum class MarkdownTableColumnAlignment {
    UNSPECIFIED,
    LEADING,
    CENTER,
    TRAILING,
}

data class MarkdownTableColumnMetrics(
    val widths: List<Float>,
    val totalWidth: Float,
    val isHorizontallyScrollable: Boolean,
)

object MarkdownTableFormatting {
    private const val NUMERIC_ALLOWED_CHARS = "+-.,:%¥$€£~–—() /msKBMBGBHz次秒行ms/s"

    /** Parses Markdown pipe table separator cells (`:---`, `:---:`, `---:`, `---`) into column alignments. */
    fun parseSeparatorAlignments(separatorCells: List<String>): List<MarkdownTableColumnAlignment> =
        separatorCells.map { raw ->
            val trimmed = raw.trim()
            val leftColon = trimmed.startsWith(':')
            val rightColon = trimmed.endsWith(':') && trimmed.length >= 2
            when {
                leftColon && rightColon -> MarkdownTableColumnAlignment.CENTER
                rightColon -> MarkdownTableColumnAlignment.TRAILING
                leftColon -> MarkdownTableColumnAlignment.LEADING
                else -> MarkdownTableColumnAlignment.UNSPECIFIED
            }
        }

    /** Normalizes ragged table rows into a rectangular matrix with at least 1 column. */
    fun normalizeRows(rows: List<List<String>>): List<List<String>> {
        val cols = max(1, rows.maxOfOrNull { it.size } ?: 0)
        return rows.map { row ->
            if (row.size >= cols) row.take(cols)
            else row + List(cols - row.size) { "" }
        }
    }

    /** Converts HTML `<br>`, `<br/>`, `<br />` tags outside inline code backticks into newlines. */
    fun convertLineBreakTagsOutsideCode(raw: String): String {
        if (!raw.contains('<') || !raw.contains('>')) return raw
        val n = raw.length
        val out = StringBuilder(n)
        var i = 0
        var inBacktickTicks = 0

        while (i < n) {
            val ch = raw[i]
            if (ch == '`') {
                var run = 0
                while (i + run < n && raw[i + run] == '`') run++
                if (inBacktickTicks == 0) {
                    inBacktickTicks = run
                } else if (inBacktickTicks == run) {
                    inBacktickTicks = 0
                }
                out.append(raw, i, i + run)
                i += run
                continue
            }

            if (inBacktickTicks == 0 && ch == '<') {
                var j = i + 1
                if (j + 1 < n && (raw[j] == 'b' || raw[j] == 'B') && (raw[j + 1] == 'r' || raw[j + 1] == 'R')) {
                    j += 2
                    while (j < n && (raw[j] == ' ' || raw[j] == '\t')) j++
                    if (j < n && raw[j] == '/') {
                        j++
                        while (j < n && (raw[j] == ' ' || raw[j] == '\t')) j++
                    }
                    if (j < n && raw[j] == '>') {
                        out.append('\n')
                        i = j + 1
                        continue
                    }
                }
            }

            out.append(ch)
            i++
        }
        return out.toString()
    }

    /** Returns cleaned cell text for display inside a rendered table cell (empty becomes `"—"`). */
    fun displayCellText(raw: String): String {
        val converted = convertLineBreakTagsOutsideCode(raw).trim()
        return converted.ifEmpty { "—" }
    }

    /** Returns clean cell text suitable for copying a single cell to the clipboard. */
    fun plainCellCopyText(raw: String): String =
        convertLineBreakTagsOutsideCode(raw).trim()

    /**
     * Serializes normalized rows and column alignments back into a valid Markdown pipe table
     * (escapes `|` and preserves line breaks as `<br>` so copied Markdown never breaks row syntax).
     */
    fun markdownString(
        rows: List<List<String>>,
        alignments: List<MarkdownTableColumnAlignment> = emptyList(),
    ): String {
        val norm = normalizeRows(rows)
        val header = norm.firstOrNull() ?: return ""
        val colCount = header.size

        fun escapeCell(raw: String): String = raw
            .replace("\r\n", "<br>")
            .replace("\n", "<br>")
            .replace("\r", "<br>")
            .replace("|", "\\|")

        val sep = List(colCount) { idx ->
            when (alignments.getOrElse(idx) { MarkdownTableColumnAlignment.UNSPECIFIED }) {
                MarkdownTableColumnAlignment.LEADING -> ":---"
                MarkdownTableColumnAlignment.CENTER -> ":---:"
                MarkdownTableColumnAlignment.TRAILING -> "---:"
                MarkdownTableColumnAlignment.UNSPECIFIED -> "---"
            }
        }

        val headerLine = "| " + header.joinToString(" | ", transform = ::escapeCell) + " |"
        val sepLine = "| " + sep.joinToString(" | ") + " |"
        val bodyLines = norm.drop(1).map { row ->
            "| " + row.joinToString(" | ", transform = ::escapeCell) + " |"
        }
        return (listOf(headerLine, sepLine) + bodyLines).joinToString("\n")
    }

    /** Serializes table rows into RFC-4180 compliant CSV (with `<br>` converted to real cell newlines). */
    fun csvString(rows: List<List<String>>): String {
        val norm = normalizeRows(rows)
        return norm.joinToString("\n") { row ->
            row.joinToString(",") { raw ->
                val value = convertLineBreakTagsOutsideCode(raw)
                val needsQuotes = value.contains(',') || value.contains('"') || value.contains('\n') || value.contains('\r')
                if (needsQuotes) {
                    "\"${value.replace("\"", "\"\"")}\""
                } else {
                    value
                }
            }
        }
    }

    /** Detects predominantly numeric/percentage/currency/unit cells for smart right-alignment fallback. */
    fun isNumericValueCell(raw: String): Boolean {
        val stripped = raw
            .replace("**", "")
            .replace("`", "")
            .trim()
        if (stripped.isEmpty() || stripped.length > 24) return false
        if (stripped.contains('$') && !stripped.startsWith('$')) return false
        var hasDigit = false
        for (ch in stripped) {
            when {
                ch.isDigit() -> hasDigit = true
                ch in NUMERIC_ALLOWED_CHARS -> continue
                else -> return false
            }
        }
        return hasDigit
    }

    /**
     * Resolves final alignment per column: explicit Markdown alignment takes precedence;
     * `UNSPECIFIED` falls back to `TRAILING` when >= 72% of non-empty body cells are numeric.
     */
    fun resolvedColumnAlignments(
        rows: List<List<String>>,
        explicit: List<MarkdownTableColumnAlignment>,
    ): List<MarkdownTableColumnAlignment> {
        val norm = normalizeRows(rows)
        val cols = norm.firstOrNull()?.size ?: 1
        return List(cols) { cIdx ->
            val exp = explicit.getOrElse(cIdx) { MarkdownTableColumnAlignment.UNSPECIFIED }
            if (exp != MarkdownTableColumnAlignment.UNSPECIFIED) return@List exp
            if (norm.size <= 1) return@List MarkdownTableColumnAlignment.LEADING
            val samples = norm.drop(1)
                .map { it[cIdx].trim() }
                .filter { it.isNotEmpty() }
            if (samples.isEmpty()) return@List MarkdownTableColumnAlignment.LEADING
            val numericCount = samples.count(::isNumericValueCell)
            if (numericCount.toDouble() / samples.size.toDouble() >= 0.72) {
                MarkdownTableColumnAlignment.TRAILING
            } else {
                MarkdownTableColumnAlignment.LEADING
            }
        }
    }

    /** Fast detector used for user chat bubbles to determine whether a message contains a Markdown pipe table. */
    fun containsMarkdownTable(text: String): Boolean {
        if (!text.contains('|') || !text.contains('-')) return false
        return MarkdownBlockParser.parse(text, isStreaming = false).any { it is MarkdownBlock.Table }
    }
}

object MarkdownTableColumnSizing {
    /** Computes the maximum inline viewport height (~45% of screen height, clamped to 320–400dp). */
    fun inlineMaxTableHeight(viewportHeightDp: Float): Float {
        val safeHeight = if (viewportHeightDp > 200f) viewportHeightDp else 852f
        return min(400f, max(320f, (safeHeight * 0.45f).roundToInt().toFloat()))
    }

    /**
     * Computes deterministic per-column widths that keep short tokens crisp, cap long prose columns,
     * constrain frozen column 0 on narrow screens, and stretch narrow tables cleanly to container width.
     */
    fun computeColumnWidths(
        rows: List<List<String>>,
        containerWidthDp: Float,
        isExpanded: Boolean,
        freezeFirstColumn: Boolean,
        measureLineWidth: (text: String, isHeader: Boolean) -> Float,
    ): MarkdownTableColumnMetrics {
        val norm = MarkdownTableFormatting.normalizeRows(rows)
        val colCount = norm.firstOrNull()?.size ?: 1
        if (colCount <= 0) {
            val fallback = max(120f, containerWidthDp)
            return MarkdownTableColumnMetrics(listOf(fallback), fallback, isHorizontallyScrollable = false)
        }

        val horizontalChrome = 30f // 12dp leading + 12dp trailing + 6dp safety buffer
        val minColWidth = if (isExpanded) 68f else 60f
        val normalMaxColWidth = if (isExpanded) {
            310f
        } else {
            when {
                colCount <= 2 -> 240f
                colCount == 3 -> 220f
                else -> 210f
            }
        }
        val safeContainer = if (containerWidthDp > 40f) containerWidthDp else if (isExpanded) 390f else 340f
        val frozenCol0MaxWidth = if (isExpanded) {
            min(156f, max(100f, (safeContainer * 0.34f).roundToInt().toFloat()))
        } else {
            min(124f, max(88f, (safeContainer * 0.34f).roundToInt().toFloat()))
        }

        // Sample rows for O(1) layout cost on massive tables (> 80 rows)
        val sampledIndices = if (norm.size <= 80) {
            norm.indices.toList()
        } else {
            (0 until 60).toList() + ((norm.size - 20) until norm.size).toList()
        }

        val naturalWidths = MutableList(colCount) { minColWidth }
        for (cIdx in 0 until colCount) {
            val isFrozenCol0 = freezeFirstColumn && cIdx == 0 && colCount >= 4
            val maxW = if (isFrozenCol0) frozenCol0MaxWidth else normalMaxColWidth
            var widestLine = 0f

            for (rIdx in sampledIndices) {
                val isHeader = rIdx == 0
                val display = MarkdownTableFormatting.displayCellText(norm[rIdx][cIdx])
                val cleaned = stripMeasurementMarkdown(display)
                for (line in cleaned.split('\n')) {
                    if (line.isEmpty()) continue
                    val measured = measureLineWidth(line, isHeader)
                    if (measured > widestLine) {
                        widestLine = measured
                        if (widestLine + horizontalChrome >= maxW) break
                    }
                }
                if (widestLine + horizontalChrome >= maxW) break
            }

            val rawWidth = ceil(widestLine + horizontalChrome)
            naturalWidths[cIdx] = max(minColWidth, min(maxW, rawWidth))
        }

        val naturalTotal = naturalWidths.sum()
        if (containerWidthDp > 40f && naturalTotal < containerWidthDp && !freezeFirstColumn) {
            val extra = containerWidthDp - naturalTotal
            val stretched = naturalWidths.toMutableList()
            val weightSum = max(1f, naturalTotal)
            var assigned = 0f
            for (i in 0 until colCount) {
                if (i == colCount - 1) {
                    stretched[i] = max(minColWidth, naturalWidths[i] + (extra - assigned))
                } else {
                    val share = floor(extra * (naturalWidths[i] / weightSum))
                    stretched[i] = naturalWidths[i] + share
                    assigned += share
                }
            }
            return MarkdownTableColumnMetrics(
                widths = stretched,
                totalWidth = stretched.sum(),
                isHorizontallyScrollable = false,
            )
        }

        val scrollable = naturalTotal > safeContainer + 0.5f
        return MarkdownTableColumnMetrics(
            widths = naturalWidths,
            totalWidth = naturalTotal,
            isHorizontallyScrollable = scrollable,
        )
    }

    /** Fast conservative content height estimate used when pre-calculating bounded table height. */
    fun estimateContentHeight(
        rows: List<List<String>>,
        widths: List<Float>,
        measureLineWidth: (text: String, isHeader: Boolean) -> Float,
    ): Float {
        val norm = MarkdownTableFormatting.normalizeRows(rows)
        if (norm.isEmpty()) return 0f
        val padH = 24f
        var total = 0f

        norm.forEachIndexed { rIdx, row ->
            val isHeader = rIdx == 0
            val lineHeight = if (isHeader) 20f else 21.5f
            val padV = if (isHeader) 20f else 18f
            var maxLines = 1
            for (cIdx in 0 until min(row.size, widths.size)) {
                val innerW = max(24f, widths[cIdx] - padH)
                val display = MarkdownTableFormatting.displayCellText(row[cIdx])
                val cleaned = stripMeasurementMarkdown(display)
                var cellLines = 0
                for (seg in cleaned.split('\n')) {
                    val w = measureLineWidth(seg, isHeader)
                    cellLines += max(1, ceil(w / innerW).toInt())
                }
                if (isHeader) cellLines = min(2, cellLines)
                maxLines = max(maxLines, cellLines)
            }
            total += maxLines * lineHeight + padV + if (isHeader) 1.0f else 0.5f
        }
        return total
    }

    private fun stripMeasurementMarkdown(text: String): String = text
        .replace("**", "")
        .replace("__", "")
        .replace("`", "")
}
