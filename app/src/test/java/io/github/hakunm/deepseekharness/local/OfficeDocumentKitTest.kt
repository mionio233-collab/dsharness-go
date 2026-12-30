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
    fun createOfficeDocumentToolWorksInChatAndDeliversAttachment() = runBlocking {
        // Default officeReady=false keeps legacy ChatOnly scope empty; officeReady=true offers create_office_document
        assertTrue(LocalTaskScope.offered(LocalTaskMode.ChatOnly, LocalPermission.Auto, true, false).isEmpty())
        assertEquals(
            setOf(LocalTaskScope.officeTool),
            LocalTaskScope.offered(LocalTaskMode.ChatOnly, LocalPermission.Auto, true, false, officeReady = true),
        )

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
}
