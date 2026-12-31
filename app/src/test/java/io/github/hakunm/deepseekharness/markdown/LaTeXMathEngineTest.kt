package io.github.hakunm.deepseekharness.markdown

import io.github.hakunm.deepseekharness.ui.markdown.MarkdownBlockCache
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LaTeXMathEngineTest {
    @Test
    fun parsesInlineAndDisplayMathWhileProtectingCurrencyAndCode() {
        val segs = MathMarkdownParser.parseInlineSegments(
            "Price is \$100 and \$5 to \$10, code `\$x^2\$`, inline \$E=mc^2\$ and \\(a+b\\), plus \$\$\\frac{1}{2}\$\$.",
        )
        assertTrue(segs.any { it == MathInlineSegment.InlineMath("E=mc^2") })
        assertTrue(segs.any { it == MathInlineSegment.InlineMath("a+b") })
        assertTrue(segs.any { it == MathInlineSegment.DisplayMath("\\frac{1}{2}") })
        val textJoined = segs.filterIsInstance<MathInlineSegment.Text>().joinToString("") { it.text }
        assertTrue(textJoined.contains("\$100"))
        assertTrue(textJoined.contains("\$5 to \$10"))
        assertTrue(textJoined.contains("`\$x^2\$`"))
    }

    @Test
    fun spacedInlineMathAllowedWhileSpacedCurrencyRejected() {
        val ok = MathMarkdownParser.parseInlineSegments("Formula \$ x^2 + 1 \$ here")
        assertTrue(ok.any { it == MathInlineSegment.InlineMath("x^2 + 1") })

        val currency = MathMarkdownParser.parseInlineSegments("Cost is \$ 100 per item \$ today")
        assertTrue(currency.none { it is MathInlineSegment.InlineMath || it is MathInlineSegment.DisplayMath })
    }

    @Test
    fun round3P2ExcludesWindowsUncAndRelativeFilePathsFromBareMath() {
        val samples = listOf(
            """C:\log\test.txt""",
            """C:\temp\alpha\report.docx""",
            """D:\sin\cos\data.csv""",
            """\\server\share\alpha\file.txt""",
            """.\log\debug.txt""",
            """..\beta\notes.md""",
        )
        for (sample in samples) {
            assertFalse(
                "Filesystem path must NOT be misparsed as bare LaTeX: $sample",
                MathMarkdownParser.containsMath(sample, allowUnclosedTrailing = true, detectBareLaTeX = true),
            )
        }
        assertTrue(
            "Real bare fraction must still be detected",
            MathMarkdownParser.containsMath("""\frac{1}{2} + \alpha""", allowUnclosedTrailing = true, detectBareLaTeX = true),
        )
    }

    @Test
    fun unifiesMultilineBareLatexAndExtractsCleanAttachment() {
        val pasted = """
            \mathcal{Z}(s)
            \;=\;
            \frac{1}{1 + t^2}
            \;dt
        """.trimIndent()
        val extracted = MathMarkdownParser.extractFormulaAttachment(pasted)
        assertNotNull(extracted)
        assertEquals("", extracted!!.remainingText)
        assertFalse(extracted.latex.contains('\n'))
        assertTrue(extracted.latex.contains("\\frac{1}{1 + t^2}"))
        assertTrue(extracted.latex.contains("\\;dt"))
    }

    @Test
    fun preservesPipeInsideMathAndCodeInMarkdownTables() {
        val md = """
            | Expr | Meaning |
            | --- | --- |
            | ${'$'}|x| \le 1${'$'} | Bounded by `a|b` |
        """.trimIndent()
        val blocks = MarkdownBlockParser.parse(md)
        assertEquals(1, blocks.size)
        val tbl = blocks[0] as MarkdownBlock.Table
        assertEquals(2, tbl.rows.size)
        assertEquals(listOf("Expr", "Meaning"), tbl.rows[0])
        assertEquals(listOf("${'$'}|x| \\le 1${'$'}", "Bounded by `a|b`"), tbl.rows[1])
    }

    @Test
    fun round3P1StreamingCursorNeverBleedsAcrossSimilarMessagesAndMatchesOneShot() {
        val msg1 = "Header line\n" + "Prefix ".repeat(10) + "Alice" + " suffix.\nFinal line."
        val msg2 = "Header line\n" + "Prefix ".repeat(10) + "Bob!!" + " suffix.\nFinal line."
        assertEquals(msg1.length, msg2.length)

        val cursor = MarkdownBlockParser.StreamingCursor()
        val out1 = cursor.update(msg1, isStreaming = true)
        val out2 = cursor.update(msg2, isStreaming = true)

        assertEquals(MarkdownBlockParser.parse(msg1, isStreaming = true), out1)
        assertEquals(MarkdownBlockParser.parse(msg2, isStreaming = true), out2)
        val serialized2 = out2.joinToString("\n")
        assertTrue(serialized2.contains("Bob!!"))
        assertFalse(serialized2.contains("Alice"))
    }

    @Test
    fun streamingCursorMatchesOneShotIncrementallyOnLongMixedDocument() {
        val full = """
            # Title with ${'$'}\alpha^2${'$'}

            Paragraph with inline ${'$'}x + y = z${'$'} and text.

            $$
            \sum_{i=1}^{n} i^2 = \frac{n(n+1)(2n+1)}{6}
            $$

            ```kotlin
            val x = 1 + 2
            ```

            | Col A | Col B |
            | --- | --- |
            | 1 | 2 |

            > Quote line 1
            > Quote line 2
        """.trimIndent()

        val cursor = MarkdownBlockParser.StreamingCursor()
        var i = 1
        while (i <= full.length) {
            val slice = full.substring(0, i)
            val inc = cursor.update(slice, isStreaming = true)
            val expected = MarkdownBlockParser.parse(slice, isStreaming = true)
            assertEquals("Mismatch at prefix length $i", expected, inc)
            i += 7
        }
        val finalBlocks = cursor.update(full, isStreaming = false)
        assertEquals(MarkdownBlockParser.parse(full, isStreaming = false), finalBlocks)
    }

    @Test
    fun markdownBlockCacheIsolatesConcurrentStreamsByStreamKey() {
        MarkdownBlockCache.clearAll()
        val a1 = "Shared head\nStream Alpha content\nShared tail"
        val b1 = "Shared head\nStream Bravo content\nShared tail"
        val resA = MarkdownBlockCache.blocks(a1, isStreaming = true, streamKey = "conv-A:msg-1")
        val resB = MarkdownBlockCache.blocks(b1, isStreaming = true, streamKey = "conv-B:msg-1")
        assertTrue(resA.joinToString().contains("Alpha"))
        assertFalse(resA.joinToString().contains("Bravo"))
        assertTrue(resB.joinToString().contains("Bravo"))
        assertFalse(resB.joinToString().contains("Alpha"))
    }

    @Test
    fun latexAstParsesFractionsRootsMatricesAccentsAndScripts() {
        val node = LaTeXMathParser.parse("""\frac{-b \pm \sqrt{b^2 - 4ac}}{2a}""")
        assertTrue(node is MathNode.Fraction)

        val cases = LaTeXMathParser.parse("""\begin{cases} x^2 & x \ge 0 \\ -x & x < 0 \end{cases}""")
        assertTrue(cases is MathNode.Matrix)
        assertEquals(MathMatrixKind.CASES, (cases as MathNode.Matrix).kind)
        assertEquals(2, cases.rows.size)

        val vec = LaTeXMathParser.parse("""\vec{v} + \hat{u}""")
        assertTrue(vec is MathNode.Group)
        assertTrue((vec as MathNode.Group).children.any { it is MathNode.Accent && it.kind == MathAccentKind.VEC })
        assertTrue(vec.children.any { it is MathNode.Accent && it.kind == MathAccentKind.HAT })
    }

    @Test
    fun deeplyNestedLatexDoesNotStackOverflow() {
        val nestedBraces = "{".repeat(500) + "x" + "}".repeat(500)
        val parsedBraces = LaTeXMathParser.parse(nestedBraces)
        assertNotNull(parsedBraces)

        val nestedFracs = "\\frac{1}{".repeat(200) + "x" + "}".repeat(200)
        val parsedFracs = LaTeXMathParser.parse(nestedFracs)
        assertNotNull(parsedFracs)
    }

    @Test
    fun extractFormulaAttachmentPreservesTextBetweenMultipleBackslashDelimiters() {
        val paren = MathMarkdownParser.extractFormulaAttachment("""\(a\) plus \(b\)""")
        assertNotNull(paren)
        assertEquals("a b", paren!!.latex)
        assertEquals("plus", paren.remainingText)

        val bracket = MathMarkdownParser.extractFormulaAttachment("""\[a\] plus \[b\]""")
        assertNotNull(bracket)
        assertEquals("a b", bracket!!.latex)
        assertEquals("plus", bracket.remainingText)
    }

    @Test
    fun bareLatexDoesNotSwallowShortEnglishStopwords() {
        val segs1 = MathMarkdownParser.parseInlineSegments("""the \alpha""", detectBareLaTeX = true)
        assertTrue(segs1.any { it is MathInlineSegment.Text && it.text.trim() == "the" })
        assertTrue(segs1.any { it is MathInlineSegment.InlineMath && it.latex == """\alpha""" })

        val segs2 = MathMarkdownParser.parseInlineSegments("""is \pi""", detectBareLaTeX = true)
        assertTrue(segs2.any { it is MathInlineSegment.Text && it.text.trim() == "is" })
        assertTrue(segs2.any { it is MathInlineSegment.InlineMath && it.latex == """\pi""" })
    }

    @Test
    fun multipleDisplayMathBlocksOnSameLineSplitCleanly() {
        val md = """$$ a $$ + $$ b $$"""
        val blocks = MarkdownBlockParser.parse(md)
        assertEquals(
            listOf(
                MarkdownBlock.MathBlock("a"),
                MarkdownBlock.Prose("+"),
                MarkdownBlock.MathBlock("b"),
            ),
            blocks,
        )
        val cursor = MarkdownBlockParser.StreamingCursor()
        assertEquals(blocks, cursor.update(md, isStreaming = false))
    }

    @Test
    fun atopHasNoParensWhileChooseWrapsInParens() {
        val atop = LaTeXMathParser.parse("""{a \atop b}""")
        assertTrue("Expected plain Fraction for \\atop, got $atop", atop is MathNode.Fraction)
        assertFalse((atop as MathNode.Fraction).hasRule)

        val choose = LaTeXMathParser.parse("""{n \choose k}""")
        assertTrue("Expected Delimited Fraction for \\choose, got $choose", choose is MathNode.Delimited)
        val inner = (choose as MathNode.Delimited).body
        assertTrue(inner is MathNode.Fraction && !inner.hasRule)
    }

    @Test
    fun unclosedLeftStopsAtMatrixAndEnvironmentBoundaries() {
        val cases = LaTeXMathParser.parse("""\begin{cases} \left( x & x > 0 \\ y & x \le 0 \end{cases}""")
        assertTrue(cases is MathNode.Matrix)
        val matrix = cases as MathNode.Matrix
        assertEquals(2, matrix.rows.size)
        assertEquals(2, matrix.rows[0].size)
        assertEquals(2, matrix.rows[1].size)
    }

    @Test
    fun p1MarkdownParityAndStreamingCursorEquivalence() {
        val md = """
            ##### 五级标题
            ###### 六级标题

            >无空格引用
            > > 嵌套引用

            > [!NOTE]
            > ### 提示内标题
            > - 提示内列表项

            <details>
            <summary>展开详情</summary>
            内部 **正文** 与 ${'$'}x^2${'$'}
            </details>

            - [ ] 待完成任务
            - [x] 已完成任务
              * [X] 嵌套完成项
            + 加号列表项
              缩进续行文字
            1. 一级有序
               1. 二级有序
            1) 括号有序项

            ~~~python
            print("tilde")
            ~~~

            ````markdown
            ```swift
            let nested = true
            ```
            ````

            - ![图标](https://dsharnessgo.top/assets/app-icon-tile.png)

            ![相对图](demo.png)
        """.trimIndent()

        val oneShot = MarkdownBlockParser.parse(md, isStreaming = false)
        assertTrue(oneShot.contains(MarkdownBlock.Heading(5, "五级标题")))
        assertTrue(oneShot.contains(MarkdownBlock.Heading(6, "六级标题")))
        assertTrue(oneShot.contains(MarkdownBlock.Blockquote("无空格引用\n> 嵌套引用")))
        assertTrue(oneShot.contains(MarkdownBlock.Blockquote("[!NOTE]\n### 提示内标题\n- 提示内列表项")))
        assertTrue(oneShot.contains(MarkdownBlock.Details("展开详情", "内部 **正文** 与 \$x^2\$")))
        assertTrue(oneShot.contains(MarkdownBlock.TaskItem(0, false, "待完成任务")))
        assertTrue(oneShot.contains(MarkdownBlock.TaskItem(0, true, "已完成任务")))
        assertTrue(oneShot.contains(MarkdownBlock.TaskItem(1, true, "嵌套完成项")))
        assertTrue(oneShot.contains(MarkdownBlock.BulletItem(0, "加号列表项\n缩进续行文字")))
        assertTrue(oneShot.contains(MarkdownBlock.NumberedItem("1.", "一级有序", indent = 0)))
        assertTrue(oneShot.contains(MarkdownBlock.NumberedItem("1.", "二级有序", indent = 1)))
        assertTrue(oneShot.contains(MarkdownBlock.NumberedItem("1)", "括号有序项", indent = 0)))
        assertTrue(oneShot.contains(MarkdownBlock.Code("python", "print(\"tilde\")")))
        assertTrue(oneShot.contains(MarkdownBlock.Code("markdown", "```swift\nlet nested = true\n```")))
        assertTrue(oneShot.contains(MarkdownBlock.Image("图标", "https://dsharnessgo.top/assets/app-icon-tile.png")))
        assertFalse(oneShot.contains(MarkdownBlock.Prose("-")))
        assertTrue(oneShot.contains(MarkdownBlock.Image("相对图", "demo.png")))

        val cursor = MarkdownBlockParser.StreamingCursor()
        var pos = 0
        while (pos < md.length) {
            val next = minOf(md.length, pos + 9)
            cursor.update(md.substring(0, next), isStreaming = next < md.length)
            pos = next
        }
        assertEquals(oneShot, cursor.update(md, isStreaming = false))
    }
}
