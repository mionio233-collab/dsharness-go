package io.github.hakunm.deepseekharness.markdown

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownTableLayoutTest {

    @Test
    fun parsesSeparatorAlignmentsAccurately() {
        val aligns = MarkdownTableFormatting.parseSeparatorAlignments(
            listOf(":---", ":---:", "---:", "---", "  :---:  ", ":--"),
        )
        assertEquals(
            listOf(
                MarkdownTableColumnAlignment.LEADING,
                MarkdownTableColumnAlignment.CENTER,
                MarkdownTableColumnAlignment.TRAILING,
                MarkdownTableColumnAlignment.UNSPECIFIED,
                MarkdownTableColumnAlignment.CENTER,
                MarkdownTableColumnAlignment.LEADING,
            ),
            aligns,
        )
    }

    @Test
    fun convertsBrTagsOutsideInlineCodeOnly() {
        val raw = "Line 1<br>Line 2<BR />Line 3 and code `<br>` plus ``a<br/>b``"
        val converted = MarkdownTableFormatting.convertLineBreakTagsOutsideCode(raw)
        assertEquals("Line 1\nLine 2\nLine 3 and code `<br>` plus ``a<br/>b``", converted)
        assertEquals("—", MarkdownTableFormatting.displayCellText("   "))
        assertEquals("", MarkdownTableFormatting.plainCellCopyText("   "))
    }

    @Test
    fun markdownStringPreservesAlignmentsEscapesPipesAndNewlines() {
        val rows = listOf(
            listOf("Name", "Score", "Note"),
            listOf("A | B", "98.5%", "First\nSecond"),
        )
        val aligns = listOf(
            MarkdownTableColumnAlignment.LEADING,
            MarkdownTableColumnAlignment.TRAILING,
            MarkdownTableColumnAlignment.CENTER,
        )
        val md = MarkdownTableFormatting.markdownString(rows, aligns)
        val expected = """
            | Name | Score | Note |
            | :--- | ---: | :---: |
            | A \| B | 98.5% | First<br>Second |
        """.trimIndent()
        assertEquals(expected, md)
    }

    @Test
    fun csvStringFollowsRfc4180AndConvertsBrTags() {
        val rows = listOf(
            listOf("Item", "Desc", "Price"),
            listOf("Widget, Pro", "Line1<br>Line2 \"quoted\"", "$19.99"),
        )
        val csv = MarkdownTableFormatting.csvString(rows)
        val expected = "Item,Desc,Price\n\"Widget, Pro\",\"Line1\nLine2 \"\"quoted\"\"\",$19.99"
        assertEquals(expected, csv)
    }

    @Test
    fun resolvedAlignmentsRespectExplicitAndFallbackToNumericRightAlign() {
        val rows = listOf(
            listOf("Model", "Latency", "CenterCol"),
            listOf("GPT", "120ms", "100"),
            listOf("Claude", "95ms", "200"),
            listOf("DeepSeek", "80ms", "300"),
        )
        val resolved = MarkdownTableFormatting.resolvedColumnAlignments(
            rows = rows,
            explicit = listOf(
                MarkdownTableColumnAlignment.UNSPECIFIED,
                MarkdownTableColumnAlignment.UNSPECIFIED,
                MarkdownTableColumnAlignment.CENTER,
            ),
        )
        assertEquals(
            listOf(
                MarkdownTableColumnAlignment.LEADING,
                MarkdownTableColumnAlignment.TRAILING,
                MarkdownTableColumnAlignment.CENTER,
            ),
            resolved,
        )
    }

    @Test
    fun containsMarkdownTableDetectsTablesAndIgnoresPlainPipes() {
        val withTable = """
            Summary:
            | A | B |
            | --- | ---: |
            | 1 | 2 |
        """.trimIndent()
        assertTrue(MarkdownTableFormatting.containsMarkdownTable(withTable))
        assertFalse(MarkdownTableFormatting.containsMarkdownTable("just a | pipe and - dash"))
    }

    @Test
    fun columnSizingStretchesNarrowTablesCapsFrozenCol0AndSamplesLargeTables() {
        val measure: (String, Boolean) -> Float = { text, isHeader -> text.length * if (isHeader) 8.5f else 8f }

        // 1. Inline max height clamped to 320..400
        assertEquals(320f, MarkdownTableColumnSizing.inlineMaxTableHeight(600f))
        assertEquals(400f, MarkdownTableColumnSizing.inlineMaxTableHeight(1200f))
        assertEquals(383f, MarkdownTableColumnSizing.inlineMaxTableHeight(852f))

        // 2. Narrow 2-col table stretches to containerWidth
        val narrow = listOf(listOf("K", "V"), listOf("a", "1"))
        val stretched = MarkdownTableColumnSizing.computeColumnWidths(
            rows = narrow,
            containerWidthDp = 320f,
            isExpanded = false,
            freezeFirstColumn = false,
            measureLineWidth = measure,
        )
        assertFalse(stretched.isHorizontallyScrollable)
        assertEquals(320f, stretched.totalWidth, 1f)

        // 3. Wide 5-col table with freezeFirstColumn caps col 0 <= 124dp inline
        val wide = listOf(
            listOf("VeryLongIdentifierColumnZeroName", "Col1", "Col2", "Col3", "Col4"),
            listOf("A".repeat(40), "Value 123456", "Value 234567", "Value 345678", "Value 456789"),
        )
        val frozen = MarkdownTableColumnSizing.computeColumnWidths(
            rows = wide,
            containerWidthDp = 340f,
            isExpanded = false,
            freezeFirstColumn = true,
            measureLineWidth = measure,
        )
        assertTrue(frozen.isHorizontallyScrollable)
        assertTrue("Frozen col 0 width (${frozen.widths[0]}) must be <= 124dp", frozen.widths[0] <= 124f)

        // 4. Massive 120-row table samples cleanly without throwing
        val massive = listOf(listOf("ID", "Name", "Metric")) +
            (1..120).map { listOf("#$it", "Row $it", "${it * 10}ms") }
        val massiveMetrics = MarkdownTableColumnSizing.computeColumnWidths(
            rows = massive,
            containerWidthDp = 360f,
            isExpanded = false,
            freezeFirstColumn = false,
            measureLineWidth = measure,
        )
        assertEquals(3, massiveMetrics.widths.size)
    }

    @Test
    fun markdownBlockParserAndStreamingCursorPreserveTableAlignments() {
        val md = """
            | Left | Center | Right | Default |
            | :--- | :---: | ---: | --- |
            | a | b | 10 | x |
        """.trimIndent()
        val expectedAligns = listOf(
            MarkdownTableColumnAlignment.LEADING,
            MarkdownTableColumnAlignment.CENTER,
            MarkdownTableColumnAlignment.TRAILING,
            MarkdownTableColumnAlignment.UNSPECIFIED,
        )

        val oneShot = MarkdownBlockParser.parse(md, isStreaming = false)
        assertEquals(1, oneShot.size)
        val tbl = oneShot[0] as MarkdownBlock.Table
        assertEquals(expectedAligns, tbl.alignments)

        val cursor = MarkdownBlockParser.StreamingCursor()
        var streamed: List<MarkdownBlock> = emptyList()
        for (i in 1..md.length) {
            streamed = cursor.update(md.substring(0, i), isStreaming = i < md.length)
        }
        assertEquals(oneShot, streamed)
        assertEquals(expectedAligns, (streamed[0] as MarkdownBlock.Table).alignments)
    }
}
