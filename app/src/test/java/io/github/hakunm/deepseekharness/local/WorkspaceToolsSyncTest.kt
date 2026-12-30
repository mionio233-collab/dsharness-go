package io.github.hakunm.deepseekharness.local

import io.github.hakunm.deepseekharness.ui.imageCacheKey
import io.github.hakunm.deepseekharness.ui.imageUrlsInReply
import io.github.hakunm.deepseekharness.ui.stripInlineDataUriImagesForDisplay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.charset.Charset
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class WorkspaceToolsSyncTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun resolveStripsRedundantWorkspaceRootPrefixAndBlocksEscape() = runBlocking {
        val downloadRoot = tempFolder.newFolder("Download")
        File(downloadRoot, "notes.txt").writeText("Hello from Download")
        val registry = LocalToolRegistry(downloadRoot)

        val readViaRedundant = registry.find("read_file")!!.execute("""{"path":"Download/notes.txt"}""")
        assertEquals("Hello from Download", readViaRedundant)

        val readDirect = registry.find("read_file")!!.execute("""{"path":"notes.txt"}""")
        assertEquals("Hello from Download", readDirect)

        var escaped = false
        try {
            registry.find("read_file")!!.execute("""{"path":"../secret.txt"}""")
        } catch (_: IllegalArgumentException) {
            escaped = true
        }
        assertTrue("Path traversal must be blocked", escaped)
    }

    @Test
    fun readFileSupportsGbkHtmlDocDocxXlsxPdfAndBinary() = runBlocking {
        val root = tempFolder.newFolder("Workspace")
        val registry = LocalToolRegistry(root)
        val readTool = registry.find("read_file")!!

        // 1. GBK / GB18030 Chinese text
        val gbkFile = File(root, "legacy_gbk.txt")
        gbkFile.writeBytes("你好，厦门工作区测试！".toByteArray(Charset.forName("GB18030")))
        assertTrue(readTool.execute("""{"path":"legacy_gbk.txt"}""").contains("厦门工作区测试"))

        // 2. HTML-disguised .doc file
        File(root, "report.doc").writeText("<html><body><h1>季度报告</h1><p>核心指标达成 &amp; 超额完成</p></body></html>")
        val docText = readTool.execute("""{"path":"report.doc"}""")
        assertTrue(docText.contains("季度报告"))
        assertTrue(docText.contains("核心指标达成 & 超额完成"))
        assertFalse(docText.contains("<h1>"))

        // 3. Real ZIP .docx file
        val docx = File(root, "spec.docx")
        ZipOutputStream(docx.outputStream()).use { zos ->
            zos.putNextEntry(ZipEntry("word/document.xml"))
            zos.write("""<w:document><w:body><w:p><w:r><w:t>第一段需求说明</w:t></w:r></w:p><w:p><w:r><w:t>第二段验收标准</w:t></w:r></w:p></w:body></w:document>""".toByteArray())
            zos.closeEntry()
        }
        val docxText = readTool.execute("""{"path":"spec.docx"}""")
        assertTrue(docxText.contains("第一段需求说明"))
        assertTrue(docxText.contains("第二段验收标准"))

        // 4. Real ZIP .xlsx file
        val xlsx = File(root, "budget.xlsx")
        ZipOutputStream(xlsx.outputStream()).use { zos ->
            zos.putNextEntry(ZipEntry("xl/sharedStrings.xml"))
            zos.write("""<sst><si><t>项目</t></si><si><t>预算</t></si></sst>""".toByteArray())
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("xl/worksheets/sheet1.xml"))
            zos.write("""<worksheet><sheetData><row><c t="s"><v>0</v></c><c t="s"><v>1</v></c></row><row><c><v>100</v></c></row></sheetData></worksheet>""".toByteArray())
            zos.closeEntry()
        }
        val xlsxText = readTool.execute("""{"path":"budget.xlsx"}""")
        assertTrue(xlsxText.contains("项目"))
        assertTrue(xlsxText.contains("预算"))
        assertTrue(xlsxText.contains("100"))

        // 5. PDF literal text
        File(root, "sample.pdf").writeText("%PDF-1.4\n1 0 obj << /Type /Page >> endobj\nBT (DSHarness PDF Content) Tj ET")
        val pdfText = readTool.execute("""{"path":"sample.pdf"}""")
        assertTrue(pdfText.contains("DSHarness PDF Content"))

        // 6. Binary file clean summary
        File(root, "blob.bin").writeBytes(byteArrayOf(0x00, 0x01, 0x7F, 0x00, 0x42))
        val binText = readTool.execute("""{"path":"blob.bin"}""")
        assertTrue(binText.startsWith("[Binary file: blob.bin"))
    }

    @Test
    fun listSearchDeleteAndSummaryCoverNestedWorkspace() = runBlocking {
        val root = tempFolder.newFolder("ProjectA")
        val sub = File(root, "docs").apply { mkdirs() }
        File(root, "README.md").writeText("# ProjectA\nKey token: alpha-42")
        File(sub, "guide.md").writeText("Run gradle assembleDebug")

        val registry = LocalToolRegistry(root)
        val summary = registry.buildWorkspaceSummary(maxEntries = 60, maxDepth = 2)
        assertTrue(summary.contains("Bound workspace folder: ProjectA"))
        assertTrue(summary.contains("docs/guide.md"))

        val listed = registry.find("list_files")!!.execute("""{}""")
        assertTrue(listed.contains("docs/guide.md"))

        val searchHit = registry.find("search_files")!!.execute("""{"query":"alpha-42"}""")
        assertTrue(searchHit.contains("README.md:2"))

        val delRes = registry.find("delete_file")!!.execute("""{"path":"docs/guide.md"}""")
        assertEquals("deleted docs/guide.md", delRes)
        assertFalse(File(sub, "guide.md").exists())

        val delRootErr = registry.find("delete_file")!!.execute("""{"path":"."}""")
        assertTrue(delRootErr.startsWith("error:"))
    }

    @Test
    fun imageExtractorParsesHttpsMarkdownDataUriAndStripsBase64Blob() {
        val reply = """
            已为你生成两张配图：
            ![Cat](https://cdn.example.com/images/cat.png?sig=abc)
            ![Inline](data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==)
            另外可访问 https://img.example.com/hero.webp。
        """.trimIndent()
        val urls = imageUrlsInReply(reply)
        assertEquals(3, urls.size)
        assertEquals("https://cdn.example.com/images/cat.png?sig=abc", urls[0])
        assertTrue(urls[1].startsWith("data:image/png;base64,"))
        assertEquals("https://img.example.com/hero.webp", urls[2])

        val display = stripInlineDataUriImagesForDisplay(reply)
        assertFalse(display.contains("data:image/png;base64,"))
        assertTrue(display.contains("已为你生成两张配图"))
        assertEquals(32, imageCacheKey(urls[0]).length)
    }
}
