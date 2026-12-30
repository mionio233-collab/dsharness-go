package io.github.hakunm.deepseekharness.local

import io.github.hakunm.deepseekharness.ui.LocalPermission
import io.github.hakunm.deepseekharness.ui.viewer.InAppViewerKind
import io.github.hakunm.deepseekharness.ui.viewer.InAppViewerTarget
import io.github.hakunm.deepseekharness.ui.viewer.detectViewerKind
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class OfficeDocumentKitTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun docxGenerateAndParseRoundTrip() {
        val bytes = OfficeDocumentGenerator.generateDocx(
            title = "季度产品评审报告",
            subtitle = "2026 Q4 · DSHarness Go",
            markdown = """
                # 核心成果
                本季度完成了 **iOS** 与 **Android** 双端办公文档兼容。
                - 支持原生 Word (.docx / .doc)
                - 支持原生 PPT (.pptx / .ppt)

                | 平台 | 格式支持 | 状态 |
                | --- | --- | --- |
                | iOS | DOCX/PPTX/XLSX | 已完成 |
                | Android | DOCX/PPTX/XLSX | 已完成 |
            """.trimIndent(),
        )
        assertTrue(bytes.size > 200)
        assertEquals(0x50.toByte(), bytes[0])
        assertEquals(0x4B.toByte(), bytes[1])

        val parsed = OfficeDocumentParser.parse(bytes, "季度产品评审报告.docx")
        assertEquals(OfficeDocumentType.WORD, parsed.type)
        assertTrue(parsed.plainText.contains("季度产品评审报告"))
        assertTrue(parsed.plainText.contains("支持原生 Word"))
        assertTrue(parsed.wordBlocks.any { it is OfficeWordBlock.Table })
    }

    @Test
    fun legacyHtmlDocDetectedAndParsedAsWord() {
        val htmlDoc = """
            <html xmlns:w="urn:schemas-microsoft-com:office:word">
            <body><h1>会话记录</h1><p>这是一份从聊天导出的 Word 文档。</p></body>
            </html>
        """.trimIndent()
        val f = File(tmp.root, "会话记录.doc").apply { writeText(htmlDoc) }

        assertEquals(
            InAppViewerKind.OFFICE_WORD,
            detectViewerKind(InAppViewerTarget.LocalFile(f, f.name, deliveryMime(f))),
        )
        val parsed = OfficeDocumentParser.parse(f)
        assertEquals(OfficeDocumentType.WORD, parsed.type)
        assertTrue(parsed.htmlSource?.contains("会话记录") == true)
        assertTrue(parsed.plainText.contains("这是一份从聊天导出的 Word 文档"))
    }

    @Test
    fun pptxAndXlsxGenerateParseAndDetectKind() {
        val pptxBytes = OfficeDocumentGenerator.generatePptx(
            title = "AI 产品路线图",
            subtitle = "移动端与桌面端",
            rawSlides = listOf(
                OfficeDocumentGenerator.SlideSpec("AI 产品路线图", "移动端与桌面端"),
                OfficeDocumentGenerator.SlideSpec("核心能力", bullets = listOf("原生多端协同", "内置 PPT 翻页"), notes = "演示备注"),
            ),
        )
        val pptFile = File(tmp.root, "路线图.pptx").apply { writeBytes(pptxBytes) }
        assertEquals(InAppViewerKind.OFFICE_PPT, detectViewerKind(InAppViewerTarget.LocalFile(pptFile, pptFile.name)))
        val parsedPpt = OfficeDocumentParser.parse(pptFile)
        assertEquals(OfficeDocumentType.PRESENTATION, parsedPpt.type)
        assertEquals(2, parsedPpt.slides.size)
        assertEquals("核心能力", parsedPpt.slides[1].title)
        assertTrue(parsedPpt.slides[1].notes?.contains("演示备注") == true)

        val xlsxBytes = OfficeDocumentGenerator.generateXlsx(
            listOf(
                OfficeDocumentGenerator.SheetSpec("营收汇总", listOf("月份", "收入(万元)", "增长率"), listOf(listOf("10月", "128.5", "18%"), listOf("11月", "156", "21.4%"))),
                OfficeDocumentGenerator.SheetSpec("成本明细", listOf("项目", "金额"), listOf(listOf("算力", "42"))),
            ),
        )
        val xlsFile = File(tmp.root, "财务报表.xlsx").apply { writeBytes(xlsxBytes) }
        assertEquals(InAppViewerKind.OFFICE_SHEET, detectViewerKind(InAppViewerTarget.LocalFile(xlsFile, xlsFile.name)))
        val parsedXls = OfficeDocumentParser.parse(xlsFile)
        assertEquals(OfficeDocumentType.SPREADSHEET, parsedXls.type)
        assertEquals(2, parsedXls.sheets.size)
        assertEquals("营收汇总", parsedXls.sheets[0].name)
        assertEquals(listOf("10月", "128.5", "18%"), parsedXls.sheets[0].rows[1])
    }

    @Test
    fun createOfficeDocumentToolWorksInSmartModeAndStaysBlockedInChatOnly() = runBlocking {
        // ChatOnly must stay strictly tool-free even when officeReady=true; Smart/Workspace offer create_office_document
        assertTrue(LocalTaskScope.offered(LocalTaskMode.ChatOnly, LocalPermission.Auto, true, false, officeReady = true).isEmpty())
        assertTrue(LocalTaskScope.officeTool in LocalTaskScope.offered(LocalTaskMode.Smart, LocalPermission.Auto, true, false, officeReady = true))
        assertTrue(LocalTaskScope.officeTool in LocalTaskScope.offered(LocalTaskMode.Workspace, LocalPermission.Auto, true, false, officeReady = true))

        val registry = LocalToolRegistry(tmp.root)
        val tool = registry.find(LocalTaskScope.officeTool)!!
        val args = """{"format":"docx","filename":"星空地球说明","title":"星空地球","content_markdown":"## 简介\n支持三维地球交互。"}"""
        val out = tool.execute(args)
        assertTrue(out, out.startsWith("wrote 星空地球说明.docx"))
        val attachment = registry.writtenAttachment(args, out)
        assertNotNull(attachment)
        assertEquals("星空地球说明.docx", attachment!!.name)
        assertEquals("application/vnd.openxmlformats-officedocument.wordprocessingml.document", attachment.mimeType)

        val readOut = registry.find("read_file")!!.execute("""{"path":"星空地球说明.docx"}""")
        assertTrue(readOut, readOut.contains("支持三维地球交互"))
    }

    @Test
    fun ooxmlSpecHardeningZipSlipCorruptErrorsAndXmlUnescape() {
        // 1. Corrupt .docx / .pptx / .xlsx throw instead of silently returning empty docs
        val garbage = byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x00, 0x01, 0x02)
        assertThrows(IllegalArgumentException::class.java) { OfficeDocumentParser.parse(garbage, "broken.docx") }
        assertThrows(IllegalArgumentException::class.java) { OfficeDocumentParser.parse(garbage, "broken.pptx") }
        assertThrows(IllegalArgumentException::class.java) { OfficeDocumentParser.parse(garbage, "broken.xlsx") }

        // 2. Zip-slip entry rejected
        val slipBaos = java.io.ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(slipBaos).use { zos ->
            zos.putNextEntry(java.util.zip.ZipEntry("../evil.xml"))
            zos.write("<x/>".toByteArray())
            zos.closeEntry()
        }
        assertThrows(IllegalArgumentException::class.java) {
            OfficeDocumentParser.parse(slipBaos.toByteArray(), "slip.docx")
        }

        // 3. PPTX with notes emits notesMaster1.xml, normAutofit, and multiline <a:p>
        val pptxBytes = OfficeDocumentGenerator.generatePptx(
            title = "Deck",
            rawSlides = listOf(
                OfficeDocumentGenerator.SlideSpec("Slide 1", bullets = listOf("Line A\nLine B"), notes = "Speaker note"),
            ),
        )
        val pptEntries = mutableMapOf<String, String>()
        java.util.zip.ZipInputStream(java.io.ByteArrayInputStream(pptxBytes)).use { zis ->
            var e = zis.nextEntry
            while (e != null) {
                pptEntries[e.name] = zis.readBytes().toString(Charsets.UTF_8)
                e = zis.nextEntry
            }
        }
        assertTrue(pptEntries.containsKey("ppt/notesMasters/notesMaster1.xml"))
        assertTrue(pptEntries.containsKey("ppt/notesMasters/_rels/notesMaster1.xml.rels"))
        assertTrue(pptEntries["ppt/presentation.xml"]!!.contains("notesMasterIdLst"))
        assertTrue(pptEntries["ppt/slides/slide1.xml"]!!.contains("<a:normAutofit/>"))
        assertTrue(pptEntries["ppt/slides/slide1.xml"]!!.contains(">Line B<"))

        // 4. XLSX dedups 31-char names case-insensitively, trims apostrophes, strict decimals, applyAlignment=1
        val longName = "VeryLongSheetNameExceeding31Chars_Alpha"
        val xlsxBytes = OfficeDocumentGenerator.generateXlsx(
            listOf(
                OfficeDocumentGenerator.SheetSpec("'$longName'", listOf("Code", "Num", "NaNVal", "Plus"), listOf(listOf("00123", "42.5", "NaN", "+5"))),
                OfficeDocumentGenerator.SheetSpec(longName.lowercase(), listOf("K"), listOf(listOf("1"))),
            ),
        )
        val xlsEntries = mutableMapOf<String, String>()
        java.util.zip.ZipInputStream(java.io.ByteArrayInputStream(xlsxBytes)).use { zis ->
            var e = zis.nextEntry
            while (e != null) {
                xlsEntries[e.name] = zis.readBytes().toString(Charsets.UTF_8)
                e = zis.nextEntry
            }
        }
        val wb = xlsEntries["xl/workbook.xml"]!!
        val sheetNames = Regex("""name="([^"]+)"""").findAll(wb).map { it.groupValues[1] }.toList()
        assertEquals(2, sheetNames.size)
        assertTrue(sheetNames.all { it.length <= 31 && !it.startsWith("'") && !it.endsWith("'") })
        assertEquals(2, sheetNames.map { it.lowercase() }.distinct().size)
        val sheet1 = xlsEntries["xl/worksheets/sheet1.xml"]!!
        assertTrue("00123 must remain inlineStr", sheet1.contains("""t="inlineStr"><is><t xml:space="preserve">00123</t>"""))
        assertTrue("42.5 must be numeric", sheet1.contains("""<v>42.5</v>"""))
        assertTrue("NaN must remain inlineStr", sheet1.contains("""t="inlineStr"><is><t xml:space="preserve">NaN</t>"""))
        assertTrue("+5 must remain inlineStr", sheet1.contains("""t="inlineStr"><is><t xml:space="preserve">+5</t>"""))
        val styles = xlsEntries["xl/styles.xml"]!!
        assertEquals(3, Regex("""applyAlignment="1"""").findAll(styles).count())

        // 5. DOCX code blocks emit <w:br/> between lines
        val docxBytes = OfficeDocumentGenerator.generateDocx(markdown = "```kt\nline1\nline2\n```")
        var docXml = ""
        java.util.zip.ZipInputStream(java.io.ByteArrayInputStream(docxBytes)).use { zis ->
            var e = zis.nextEntry
            while (e != null) {
                if (e.name == "word/document.xml") docXml = zis.readBytes().toString(Charsets.UTF_8)
                e = zis.nextEntry
            }
        }
        assertTrue(docXml.contains("<w:br/>"))

        // 6. xmlUnescape decodes numeric entities and &amp; last
        assertEquals("&lt;AB", OfficeDocumentParser.xmlUnescape("&amp;lt;&#65;&#x42;"))
    }
}
