package io.github.hakunm.deepseekharness.local

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

// MARK: - Parsed Office Models

enum class OfficeDocumentType { WORD, PRESENTATION, SPREADSHEET }

sealed interface OfficeWordBlock {
    data class Heading(val level: Int, val text: String) : OfficeWordBlock
    data class Paragraph(val text: String) : OfficeWordBlock
    data class Bullet(val text: String) : OfficeWordBlock
    data class Table(val rows: List<List<String>>) : OfficeWordBlock
    data object Divider : OfficeWordBlock
}

data class OfficeSlide(
    val index: Int,
    val title: String,
    val bullets: List<String>,
    val tables: List<List<List<String>>> = emptyList(),
    val notes: String? = null,
)

data class OfficeSheet(
    val name: String,
    val rows: List<List<String>>,
) {
    val columnCount: Int get() = rows.maxOfOrNull { it.size } ?: 0
}

data class ParsedOfficeDocument(
    val type: OfficeDocumentType,
    val formatBadge: String,
    val title: String,
    val htmlSource: String? = null,
    val wordBlocks: List<OfficeWordBlock> = emptyList(),
    val slides: List<OfficeSlide> = emptyList(),
    val sheets: List<OfficeSheet> = emptyList(),
    val plainText: String,
)

// MARK: - Pure Kotlin OOXML Document Generator (.docx, .pptx, .xlsx)

object OfficeDocumentGenerator {

    data class WordSectionSpec(
        val heading: String? = null,
        val level: Int = 1,
        val paragraphs: List<String> = emptyList(),
        val bullets: List<String> = emptyList(),
        val tableHeaders: List<String> = emptyList(),
        val tableRows: List<List<String>> = emptyList(),
    )

    data class SlideSpec(
        val title: String,
        val subtitle: String? = null,
        val bullets: List<String> = emptyList(),
        val notes: String? = null,
    )

    data class SheetSpec(
        val name: String,
        val headers: List<String> = emptyList(),
        val rows: List<List<String>> = emptyList(),
    )

    fun xmlEscape(raw: String): String = buildString(raw.length + 16) {
        for (ch in raw) {
            val code = ch.code
            if (code < 0x20 && code != 0x09 && code != 0x0A && code != 0x0D) continue
            when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&apos;")
                else -> append(ch)
            }
        }
    }

    fun excelColumnLetter(zeroBasedIndex: Int): String {
        var n = zeroBasedIndex.coerceAtLeast(0) + 1
        val sb = StringBuilder()
        while (n > 0) {
            val rem = (n - 1) % 26
            sb.append(('A'.code + rem).toChar())
            n = (n - 1) / 26
        }
        return sb.reverse().toString()
    }

    fun sanitizeFileName(raw: String, expectedExt: String): String {
        var name = raw.trim().ifEmpty { "document" }
        name = name.replace(Regex("[:*?\"<>|\\\\]"), "_")
        val extWithDot = if (expectedExt.startsWith(".")) expectedExt.lowercase(Locale.ROOT) else ".${expectedExt.lowercase(Locale.ROOT)}"
        val lower = name.lowercase(Locale.ROOT)
        if (!lower.endsWith(extWithDot)) {
            for (legacy in listOf(".doc", ".ppt", ".xls", ".md", ".txt", ".csv")) {
                if (lower.endsWith(legacy)) {
                    name = name.dropLast(legacy.length)
                    break
                }
            }
            name += extWithDot
        }
        return name
    }

    private fun buildZip(entries: List<Pair<String, String>>): ByteArray {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            for ((path, content) in entries) {
                val entry = ZipEntry(path)
                zos.putNextEntry(entry)
                zos.write(content.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
        }
        return baos.toByteArray()
    }

    // 1. Word (.docx)
    fun generateDocx(
        title: String? = null,
        subtitle: String? = null,
        markdown: String? = null,
        sections: List<WordSectionSpec> = emptyList(),
    ): ByteArray {
        val body = StringBuilder()
        title?.trim()?.takeIf { it.isNotEmpty() }?.let { body.append(docxParagraph(it, "Title")) }
        subtitle?.trim()?.takeIf { it.isNotEmpty() }?.let { body.append(docxParagraph(it, "Subtitle")) }
        markdown?.trim()?.takeIf { it.isNotEmpty() }?.let { body.append(markdownToDocxBody(it)) }

        for (sec in sections) {
            sec.heading?.trim()?.takeIf { it.isNotEmpty() }?.let { h ->
                val st = when {
                    sec.level <= 1 -> "Heading1"
                    sec.level == 2 -> "Heading2"
                    else -> "Heading3"
                }
                body.append(docxParagraph(h, st))
            }
            for (p in sec.paragraphs) {
                if (p.isNotBlank()) body.append(docxFormattedParagraph(p))
            }
            for (b in sec.bullets) {
                if (b.isNotBlank()) body.append(docxBulletParagraph(b))
            }
            if (sec.tableHeaders.isNotEmpty() || sec.tableRows.isNotEmpty()) {
                val rows = buildList {
                    if (sec.tableHeaders.isNotEmpty()) add(sec.tableHeaders)
                    addAll(sec.tableRows)
                }
                body.append(docxTable(rows, hasHeader = sec.tableHeaders.isNotEmpty()))
            }
        }
        if (body.isEmpty()) body.append(docxParagraph(title ?: "文档", "Title"))

        val contentTypes = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
              <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
              <Default Extension="xml" ContentType="application/xml"/>
              <Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>
              <Override PartName="/word/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml"/>
            </Types>
        """.trimIndent()

        val rootRels = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/>
            </Relationships>
        """.trimIndent()

        val docRels = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>
            </Relationships>
        """.trimIndent()

        val stylesXml = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <w:styles xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
              <w:docDefaults>
                <w:rPrDefault>
                  <w:rPr>
                    <w:rFonts w:ascii="Calibri" w:hAnsi="Calibri" w:eastAsia="Microsoft YaHei" w:cs="Calibri"/>
                    <w:sz w:val="22"/><w:szCs w:val="22"/><w:color w:val="1F2937"/>
                  </w:rPr>
                </w:rPrDefault>
                <w:pPrDefault><w:pPr><w:spacing w:after="140" w:line="320" w:lineRule="auto"/></w:pPr></w:pPrDefault>
              </w:docDefaults>
              <w:style w:type="paragraph" w:default="1" w:styleId="Normal"><w:name w:val="Normal"/></w:style>
              <w:style w:type="paragraph" w:styleId="Title"><w:name w:val="Title"/><w:pPr><w:spacing w:before="60" w:after="180"/></w:pPr><w:rPr><w:b/><w:sz w:val="44"/><w:color w:val="0F172A"/></w:rPr></w:style>
              <w:style w:type="paragraph" w:styleId="Subtitle"><w:name w:val="Subtitle"/><w:pPr><w:spacing w:after="240"/></w:pPr><w:rPr><w:sz w:val="24"/><w:color w:val="64748B"/></w:rPr></w:style>
              <w:style w:type="paragraph" w:styleId="Heading1"><w:name w:val="heading 1"/><w:pPr><w:spacing w:before="280" w:after="120"/><w:keepNext/></w:pPr><w:rPr><w:b/><w:sz w:val="32"/><w:color w:val="1E3A8A"/></w:rPr></w:style>
              <w:style w:type="paragraph" w:styleId="Heading2"><w:name w:val="heading 2"/><w:pPr><w:spacing w:before="220" w:after="100"/><w:keepNext/></w:pPr><w:rPr><w:b/><w:sz w:val="26"/><w:color w:val="2563EB"/></w:rPr></w:style>
              <w:style w:type="paragraph" w:styleId="Heading3"><w:name w:val="heading 3"/><w:pPr><w:spacing w:before="160" w:after="80"/><w:keepNext/></w:pPr><w:rPr><w:b/><w:sz w:val="23"/><w:color w:val="334155"/></w:rPr></w:style>
            </w:styles>
        """.trimIndent()

        val documentXml = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
              <w:body>
                $body
                <w:sectPr>
                  <w:pgSz w:w="11906" w:h="16838"/>
                  <w:pgMar w:top="1440" w:right="1440" w:bottom="1440" w:left="1440" w:header="708" w:footer="708" w:gutter="0"/>
                </w:sectPr>
              </w:body>
            </w:document>
        """.trimIndent()

        return buildZip(
            listOf(
                "[Content_Types].xml" to contentTypes,
                "_rels/.rels" to rootRels,
                "word/_rels/document.xml.rels" to docRels,
                "word/styles.xml" to stylesXml,
                "word/document.xml" to documentXml,
            ),
        )
    }

    private fun docxParagraph(text: String, style: String?): String {
        val pPr = style?.let { "<w:pPr><w:pStyle w:val=\"$it\"/></w:pPr>" }.orEmpty()
        return "<w:p>$pPr<w:r><w:t xml:space=\"preserve\">${xmlEscape(text)}</w:t></w:r></w:p>\n"
    }

    private fun docxBulletParagraph(text: String): String =
        "<w:p><w:pPr><w:ind w:left=\"420\" w:hanging=\"220\"/><w:spacing w:after=\"80\" w:line=\"300\" w:lineRule=\"auto\"/></w:pPr>" +
            "<w:r><w:rPr><w:color w:val=\"2563EB\"/><w:b/></w:rPr><w:t xml:space=\"preserve\">• </w:t></w:r>" +
            "${docxInlineRuns(text)}</w:p>\n"

    private fun docxFormattedParagraph(text: String, style: String? = null, quote: Boolean = false): String {
        val pPrInner = buildString {
            if (style != null) append("<w:pStyle w:val=\"$style\"/>")
            if (quote) {
                append("<w:ind w:left=\"360\"/><w:pBdr><w:left w:val=\"single\" w:sz=\"18\" w:space=\"12\" w:color=\"3B82F6\"/></w:pBdr><w:shd w:val=\"clear\" w:color=\"auto\" w:fill=\"F1F5F9\"/>")
            }
        }
        val pPr = if (pPrInner.isEmpty()) "" else "<w:pPr>$pPrInner</w:pPr>"
        return "<w:p>$pPr${docxInlineRuns(text)}</w:p>\n"
    }

    private val INLINE_TOKEN_REGEX = Regex("""(\*\*[^*]+\*\*|`[^`]+`|\*[^*]+\*)""")

    private fun docxInlineRuns(text: String): String = buildString {
        var cursor = 0
        for (m in INLINE_TOKEN_REGEX.findAll(text)) {
            if (m.range.first > cursor) {
                append("<w:r><w:t xml:space=\"preserve\">${xmlEscape(text.substring(cursor, m.range.first))}</w:t></w:r>")
            }
            val tok = m.value
            when {
                tok.startsWith("**") && tok.endsWith("**") && tok.length > 4 ->
                    append("<w:r><w:rPr><w:b/></w:rPr><w:t xml:space=\"preserve\">${xmlEscape(tok.substring(2, tok.length - 2))}</w:t></w:r>")
                tok.startsWith("`") && tok.endsWith("`") && tok.length > 2 ->
                    append("<w:r><w:rPr><w:rFonts w:ascii=\"Consolas\" w:hAnsi=\"Consolas\"/><w:shd w:val=\"clear\" w:color=\"auto\" w:fill=\"EEF2F7\"/></w:rPr><w:t xml:space=\"preserve\">${xmlEscape(tok.substring(1, tok.length - 1))}</w:t></w:r>")
                tok.startsWith("*") && tok.endsWith("*") && tok.length > 2 ->
                    append("<w:r><w:rPr><w:i/></w:rPr><w:t xml:space=\"preserve\">${xmlEscape(tok.substring(1, tok.length - 1))}</w:t></w:r>")
                else -> append("<w:r><w:t xml:space=\"preserve\">${xmlEscape(tok)}</w:t></w:r>")
            }
            cursor = m.range.last + 1
        }
        if (cursor < text.length) {
            append("<w:r><w:t xml:space=\"preserve\">${xmlEscape(text.substring(cursor))}</w:t></w:r>")
        }
    }

    private fun docxTable(rows: List<List<String>>, hasHeader: Boolean): String {
        if (rows.isEmpty()) return ""
        val maxCols = (rows.maxOfOrNull { it.size } ?: 1).coerceAtLeast(1)
        val colWidth = (9026 / maxCols).coerceAtLeast(1200)
        val grid = (0 until maxCols).joinToString("", "<w:tblGrid>", "</w:tblGrid>") { "<w:gridCol w:w=\"$colWidth\"/>" }
        val rowsXml = buildString {
            rows.forEachIndexed { rIdx, row ->
                val isHeader = hasHeader && rIdx == 0
                val fill = when {
                    isHeader -> "1D4ED8"
                    rIdx % 2 == 0 -> "F8FAFC"
                    else -> "FFFFFF"
                }
                val trPr = if (isHeader) "<w:trPr><w:tblHeader/></w:trPr>" else ""
                append("<w:tr>$trPr")
                for (cIdx in 0 until maxCols) {
                    val v = row.getOrElse(cIdx) { "" }
                    val run = if (isHeader) {
                        "<w:r><w:rPr><w:b/><w:color w:val=\"FFFFFF\"/><w:sz w:val=\"20\"/></w:rPr><w:t xml:space=\"preserve\">${xmlEscape(v)}</w:t></w:r>"
                    } else {
                        "<w:r><w:rPr><w:sz w:val=\"20\"/></w:rPr><w:t xml:space=\"preserve\">${xmlEscape(v)}</w:t></w:r>"
                    }
                    append("<w:tc><w:tcPr><w:tcW w:w=\"$colWidth\" w:type=\"dxa\"/><w:shd w:val=\"clear\" w:color=\"auto\" w:fill=\"$fill\"/><w:tcMar><w:top w:w=\"90\" w:type=\"dxa\"/><w:bottom w:w=\"90\" w:type=\"dxa\"/><w:left w:w=\"120\" w:type=\"dxa\"/><w:right w:w=\"120\" w:type=\"dxa\"/></w:tcMar></w:tcPr><w:p><w:pPr><w:spacing w:after=\"0\" w:line=\"260\" w:lineRule=\"auto\"/></w:pPr>$run</w:p></w:tc>")
                }
                append("</w:tr>\n")
            }
        }
        return """
            <w:tbl>
              <w:tblPr>
                <w:tblW w:w="9026" w:type="dxa"/>
                <w:tblBorders>
                  <w:top w:val="single" w:sz="6" w:space="0" w:color="CBD5E1"/>
                  <w:bottom w:val="single" w:sz="6" w:space="0" w:color="CBD5E1"/>
                  <w:left w:val="single" w:sz="4" w:space="0" w:color="E2E8F0"/>
                  <w:right w:val="single" w:sz="4" w:space="0" w:color="E2E8F0"/>
                  <w:insideH w:val="single" w:sz="4" w:space="0" w:color="E2E8F0"/>
                  <w:insideV w:val="single" w:sz="4" w:space="0" w:color="E2E8F0"/>
                </w:tblBorders>
              </w:tblPr>
              $grid
              $rowsXml
            </w:tbl>
            <w:p><w:pPr><w:spacing w:after="100"/></w:pPr></w:p>
        """.trimIndent() + "\n"
    }

    private fun markdownToDocxBody(markdown: String): String {
        val lines = markdown.replace("\r\n", "\n").split('\n')
        val sb = StringBuilder()
        var i = 0
        while (i < lines.size) {
            val trimmed = lines[i].trim()
            if (trimmed.isEmpty()) {
                i++
                continue
            }
            if (trimmed.startsWith("```")) {
                val codeLines = mutableListOf<String>()
                i++
                while (i < lines.size && !lines[i].trim().startsWith("```")) {
                    codeLines += lines[i]
                    i++
                }
                i++
                val runsXml = if (codeLines.isEmpty()) {
                    "<w:r><w:rPr><w:rFonts w:ascii=\"Consolas\" w:hAnsi=\"Consolas\"/><w:sz w:val=\"18\"/></w:rPr><w:t xml:space=\"preserve\"></w:t></w:r>"
                } else {
                    codeLines.joinToString("<w:r><w:br/></w:r>") { codeLine ->
                        "<w:r><w:rPr><w:rFonts w:ascii=\"Consolas\" w:hAnsi=\"Consolas\"/><w:sz w:val=\"18\"/></w:rPr><w:t xml:space=\"preserve\">${xmlEscape(codeLine)}</w:t></w:r>"
                    }
                }
                sb.append("<w:p><w:pPr><w:shd w:val=\"clear\" w:color=\"auto\" w:fill=\"F1F5F9\"/><w:ind w:left=\"200\" w:right=\"200\"/><w:spacing w:before=\"80\" w:after=\"120\"/></w:pPr>$runsXml</w:p>\n")
                continue
            }
            if (trimmed.contains('|') && i + 1 < lines.size && isMarkdownTableSeparator(lines[i + 1])) {
                val tableRows = mutableListOf(parsePipeRow(trimmed))
                i += 2
                while (i < lines.size) {
                    val rl = lines[i].trim()
                    if (rl.isEmpty() || !rl.contains('|')) break
                    tableRows += parsePipeRow(rl)
                    i++
                }
                sb.append(docxTable(tableRows, hasHeader = true))
                continue
            }
            val numMatch = Regex("""^(\d+[.)、])\s+(.*)$""").find(trimmed)
            when {
                trimmed.startsWith("### ") -> sb.append(docxParagraph(trimmed.drop(4), "Heading3"))
                trimmed.startsWith("## ") -> sb.append(docxParagraph(trimmed.drop(3), "Heading2"))
                trimmed.startsWith("# ") -> sb.append(docxParagraph(trimmed.drop(2), "Heading1"))
                trimmed == "---" || trimmed == "***" || trimmed == "___" ->
                    sb.append("<w:p><w:pPr><w:pBdr><w:bottom w:val=\"single\" w:sz=\"6\" w:space=\"4\" w:color=\"CBD5E1\"/></w:pBdr></w:pPr></w:p>\n")
                trimmed.startsWith("- ") || trimmed.startsWith("* ") || trimmed.startsWith("• ") ->
                    sb.append(docxBulletParagraph(trimmed.drop(2)))
                numMatch != null -> {
                    val prefix = numMatch.groupValues[1]
                    val rest = numMatch.groupValues[2]
                    sb.append("<w:p><w:pPr><w:ind w:left=\"420\" w:hanging=\"240\"/><w:spacing w:after=\"80\"/></w:pPr><w:r><w:rPr><w:b/><w:color w:val=\"1D4ED8\"/></w:rPr><w:t xml:space=\"preserve\">${xmlEscape(prefix)} </w:t></w:r>${docxInlineRuns(rest)}</w:p>\n")
                }
                trimmed.startsWith("> ") -> sb.append(docxFormattedParagraph(trimmed.drop(2), quote = true))
                else -> sb.append(docxFormattedParagraph(trimmed))
            }
            i++
        }
        return sb.toString()
    }

    private fun isMarkdownTableSeparator(line: String): Boolean {
        val t = line.trim()
        return t.contains('-') && t.contains('|') && t.all { it in "|-: \t" }
    }

    private fun parsePipeRow(line: String): List<String> =
        line.trim().removePrefix("|").removeSuffix("|").split('|').map { it.trim() }

    // 2. PowerPoint (.pptx)
    fun generatePptx(
        title: String? = null,
        subtitle: String? = null,
        rawSlides: List<SlideSpec> = emptyList(),
        markdown: String? = null,
    ): ByteArray {
        val slides = rawSlides.toMutableList()
        if (slides.isEmpty() && !markdown.isNullOrBlank()) {
            slides += slidesFromMarkdown(markdown, title)
        }
        if (slides.isEmpty()) {
            slides += SlideSpec(title = title ?: "演示文稿", subtitle = subtitle)
        } else if (!title.isNullOrBlank() && slides.first().title != title && slides.size > 1 && slides.first().bullets.isNotEmpty()) {
            slides.add(0, SlideSpec(title = title, subtitle = subtitle))
        }

        val hasAnyNotes = slides.any { !it.notes.isNullOrBlank() }
        val dynamicEntries = mutableListOf<Pair<String, String>>()
        val overrides = StringBuilder(
            """
              <Override PartName="/ppt/presentation.xml" ContentType="application/vnd.openxmlformats-officedocument.presentationml.presentation.main+xml"/>
              <Override PartName="/ppt/slideMasters/slideMaster1.xml" ContentType="application/vnd.openxmlformats-officedocument.presentationml.slideMaster+xml"/>
              <Override PartName="/ppt/slideLayouts/slideLayout1.xml" ContentType="application/vnd.openxmlformats-officedocument.presentationml.slideLayout+xml"/>
              <Override PartName="/ppt/theme/theme1.xml" ContentType="application/vnd.openxmlformats-officedocument.theme+xml"/>
            """.trimIndent(),
        )
        val presRels = StringBuilder(
            """  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideMaster" Target="slideMasters/slideMaster1.xml"/>""",
        )
        if (hasAnyNotes) {
            overrides.append("\n  <Override PartName=\"/ppt/notesMasters/notesMaster1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.presentationml.notesMaster+xml\"/>")
            presRels.append("\n  <Relationship Id=\"rIdNotesMaster\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/notesMaster\" Target=\"notesMasters/notesMaster1.xml\"/>")
            dynamicEntries += "ppt/notesMasters/notesMaster1.xml" to """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <p:notesMaster xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships" xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main">
                  <p:cSld><p:bg><p:bgPr><a:solidFill><a:srgbClr val="FFFFFF"/></a:solidFill><a:effectLst/></p:bgPr></p:bg><p:spTree><p:nvGrpSpPr><p:cNvPr id="1" name=""/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr><p:grpSpPr/></p:spTree></p:cSld>
                  <p:clrMap bg1="lt1" tx1="dk1" bg2="lt2" tx2="dk2" accent1="accent1" accent2="accent2" accent3="accent3" accent4="accent4" accent5="accent5" accent6="accent6" hlink="hlink" folHlink="folHlink"/>
                </p:notesMaster>
            """.trimIndent()
            dynamicEntries += "ppt/notesMasters/_rels/notesMaster1.xml.rels" to """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/theme" Target="../theme/theme1.xml"/>
                </Relationships>
            """.trimIndent()
        }
        val sldIdLst = StringBuilder()

        slides.forEachIndexed { idx, slide ->
            val num = idx + 1
            val rId = "rId${num + 1}"
            overrides.append("\n  <Override PartName=\"/ppt/slides/slide$num.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.presentationml.slide+xml\"/>")
            presRels.append("\n  <Relationship Id=\"$rId\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/slide\" Target=\"slides/slide$num.xml\"/>")
            sldIdLst.append("\n    <p:sldId id=\"${256 + idx}\" r:id=\"$rId\"/>")

            val isCover = idx == 0 && slide.bullets.isEmpty()
            dynamicEntries += "ppt/slides/slide$num.xml" to buildPptxSlideXml(slide, num, slides.size, isCover)
            val sRel = StringBuilder(
                """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideLayout" Target="../slideLayouts/slideLayout1.xml"/>
                """.trimIndent(),
            )
            if (!slide.notes.isNullOrBlank()) {
                overrides.append("\n  <Override PartName=\"/ppt/notesSlides/notesSlide$num.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.presentationml.notesSlide+xml\"/>")
                sRel.append("\n  <Relationship Id=\"rId2\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/notesSlide\" Target=\"../notesSlides/notesSlide$num.xml\"/>")
                dynamicEntries += "ppt/notesSlides/notesSlide$num.xml" to buildPptxNotesXml(slide.notes)
                dynamicEntries += "ppt/notesSlides/_rels/notesSlide$num.xml.rels" to """
                    <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                    <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                      <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slide" Target="../slides/slide$num.xml"/>
                      <Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/notesMaster" Target="../notesMasters/notesMaster1.xml"/>
                    </Relationships>
                """.trimIndent()
            }
            sRel.append("\n</Relationships>")
            dynamicEntries += "ppt/slides/_rels/slide$num.xml.rels" to sRel.toString()
        }

        val notesMasterIdLstXml = if (hasAnyNotes) {
            "\n  <p:notesMasterIdLst><p:notesMasterId r:id=\"rIdNotesMaster\"/></p:notesMasterIdLst>"
        } else {
            ""
        }

        val fixed = listOf(
            "[Content_Types].xml" to """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
                  <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
                  <Default Extension="xml" ContentType="application/xml"/>
                $overrides
                </Types>
            """.trimIndent(),
            "_rels/.rels" to """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="ppt/presentation.xml"/>
                </Relationships>
            """.trimIndent(),
            "ppt/presentation.xml" to """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <p:presentation xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships" xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main">
                  <p:sldMasterIdLst><p:sldMasterId id="2147483648" r:id="rId1"/></p:sldMasterIdLst>$notesMasterIdLstXml
                  <p:sldIdLst>$sldIdLst
                  </p:sldIdLst>
                  <p:sldSz cx="12192000" cy="6858000"/>
                  <p:notesSz cx="6858000" cy="9144000"/>
                </p:presentation>
            """.trimIndent(),
            "ppt/_rels/presentation.xml.rels" to """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                $presRels
                </Relationships>
            """.trimIndent(),
            "ppt/slideMasters/slideMaster1.xml" to """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <p:sldMaster xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships" xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main">
                  <p:cSld><p:bg><p:bgPr><a:solidFill><a:srgbClr val="FFFFFF"/></a:solidFill><a:effectLst/></p:bgPr></p:bg><p:spTree><p:nvGrpSpPr><p:cNvPr id="1" name=""/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr><p:grpSpPr/></p:spTree></p:cSld>
                  <p:clrMap bg1="lt1" tx1="dk1" bg2="lt2" tx2="dk2" accent1="accent1" accent2="accent2" accent3="accent3" accent4="accent4" accent5="accent5" accent6="accent6" hlink="hlink" folHlink="folHlink"/>
                  <p:sldLayoutIdLst><p:sldLayoutId id="2147483649" r:id="rId1"/></p:sldLayoutIdLst>
                </p:sldMaster>
            """.trimIndent(),
            "ppt/slideMasters/_rels/slideMaster1.xml.rels" to """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideLayout" Target="../slideLayouts/slideLayout1.xml"/>
                  <Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/theme" Target="../theme/theme1.xml"/>
                </Relationships>
            """.trimIndent(),
            "ppt/slideLayouts/slideLayout1.xml" to """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <p:sldLayout xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships" xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main" type="blank">
                  <p:cSld name="Blank"><p:spTree><p:nvGrpSpPr><p:cNvPr id="1" name=""/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr><p:grpSpPr/></p:spTree></p:cSld>
                </p:sldLayout>
            """.trimIndent(),
            "ppt/slideLayouts/_rels/slideLayout1.xml.rels" to """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideMaster" Target="../slideMasters/slideMaster1.xml"/>
                </Relationships>
            """.trimIndent(),
            "ppt/theme/theme1.xml" to """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <a:theme xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" name="DSHarness Theme">
                  <a:themeElements>
                    <a:clrScheme name="DSHarness">
                      <a:dk1><a:srgbClr val="0F172A"/></a:dk1><a:lt1><a:srgbClr val="FFFFFF"/></a:lt1>
                      <a:dk2><a:srgbClr val="1E3A8A"/></a:dk2><a:lt2><a:srgbClr val="F1F5F9"/></a:lt2>
                      <a:accent1><a:srgbClr val="2563EB"/></a:accent1><a:accent2><a:srgbClr val="0EA5E9"/></a:accent2>
                      <a:accent3><a:srgbClr val="6366F1"/></a:accent3><a:accent4><a:srgbClr val="10B981"/></a:accent4>
                      <a:accent5><a:srgbClr val="F59E0B"/></a:accent5><a:accent6><a:srgbClr val="EC4899"/></a:accent6>
                      <a:hlink><a:srgbClr val="2563EB"/></a:hlink><a:folHlink><a:srgbClr val="6366F1"/></a:folHlink>
                    </a:clrScheme>
                    <a:fontScheme name="DSHarnessFonts">
                      <a:majorFont><a:latin typeface="Calibri"/><a:ea typeface="Microsoft YaHei"/><a:cs typeface="Calibri"/></a:majorFont>
                      <a:minorFont><a:latin typeface="Calibri"/><a:ea typeface="Microsoft YaHei"/><a:cs typeface="Calibri"/></a:minorFont>
                    </a:fontScheme>
                    <a:fmtScheme name="DSHarnessFmt">
                      <a:fillStyleLst><a:solidFill><a:schemeClr val="phClr"/></a:solidFill><a:solidFill><a:schemeClr val="phClr"/></a:solidFill><a:solidFill><a:schemeClr val="phClr"/></a:solidFill></a:fillStyleLst>
                      <a:lnStyleLst><a:ln w="9525"><a:solidFill><a:schemeClr val="phClr"/></a:solidFill></a:ln><a:ln w="19050"><a:solidFill><a:schemeClr val="phClr"/></a:solidFill></a:ln><a:ln w="28575"><a:solidFill><a:schemeClr val="phClr"/></a:solidFill></a:ln></a:lnStyleLst>
                      <a:effectStyleLst><a:effectStyle><a:effectLst/></a:effectStyle><a:effectStyle><a:effectLst/></a:effectStyle><a:effectStyle><a:effectLst/></a:effectStyle></a:effectStyleLst>
                      <a:bgFillStyleLst><a:solidFill><a:schemeClr val="phClr"/></a:solidFill><a:solidFill><a:schemeClr val="phClr"/></a:solidFill><a:solidFill><a:schemeClr val="phClr"/></a:solidFill></a:bgFillStyleLst>
                    </a:fmtScheme>
                  </a:themeElements>
                </a:theme>
            """.trimIndent(),
        )
        return buildZip(fixed + dynamicEntries)
    }

    private data class PptxPara(val text: String, val sizePt: Int, val bold: Boolean, val colorHex: String, val spaceAfterPt: Int)

    private fun buildPptxSlideXml(slide: SlideSpec, index: Int, total: Int, isCover: Boolean): String {
        val bgHex = if (isCover) "0F172A" else "FFFFFF"
        val bar = pptxRectShape(2, 0, 0, 12192000, if (isCover) 180000 else 140000, if (isCover) "38BDF8" else "2563EB")
        if (isCover) {
            val titleBox = pptxTextBox(3, 914400, 2050000, 10363200, 1600000, listOf(PptxPara(slide.title, 40, true, "FFFFFF", 12)))
            val subBox = slide.subtitle?.takeIf { it.isNotBlank() }?.let {
                pptxTextBox(4, 914400, 3750000, 10363200, 1000000, listOf(PptxPara(it, 20, false, "94A3B8", 0)))
            }.orEmpty()
            return """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <p:sld xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships" xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main">
                  <p:cSld><p:bg><p:bgPr><a:solidFill><a:srgbClr val="$bgHex"/></a:solidFill><a:effectLst/></p:bgPr></p:bg>
                    <p:spTree><p:nvGrpSpPr><p:cNvPr id="1" name=""/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr><p:grpSpPr/>$bar$titleBox$subBox</p:spTree>
                  </p:cSld>
                </p:sld>
            """.trimIndent()
        }
        val titleBox = pptxTextBox(3, 762000, 420000, 10668000, 900000, listOf(PptxPara(slide.title, 28, true, "0F172A", 6)))
        val bodyParas = buildList {
            slide.subtitle?.trim()?.takeIf { it.isNotEmpty() }?.let { add(PptxPara(it, 16, false, "475569", 14)) }
            val bSize = if (slide.bullets.size > 6) 16 else 20
            slide.bullets.forEach { add(PptxPara("• $it", bSize, false, "1E293B", 12)) }
        }
        val bodyBox = if (bodyParas.isEmpty()) "" else pptxTextBox(4, 762000, 1480000, 10668000, 4600000, bodyParas)
        val footerBox = pptxTextBox(5, 10200000, 6280000, 1400000, 360000, listOf(PptxPara("$index / $total", 12, false, "94A3B8", 0)))
        return """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <p:sld xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships" xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main">
              <p:cSld><p:bg><p:bgPr><a:solidFill><a:srgbClr val="$bgHex"/></a:solidFill><a:effectLst/></p:bgPr></p:bg>
                <p:spTree><p:nvGrpSpPr><p:cNvPr id="1" name=""/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr><p:grpSpPr/>$bar$titleBox$bodyBox$footerBox</p:spTree>
              </p:cSld>
            </p:sld>
        """.trimIndent()
    }

    private fun pptxRectShape(id: Int, x: Int, y: Int, cx: Int, cy: Int, fillHex: String): String =
        "<p:sp><p:nvSpPr><p:cNvPr id=\"$id\" name=\"Bar$id\"/><p:cNvSpPr/><p:nvPr/></p:nvSpPr><p:spPr><a:xfrm><a:off x=\"$x\" y=\"$y\"/><a:ext cx=\"$cx\" cy=\"$cy\"/></a:xfrm><a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom><a:solidFill><a:srgbClr val=\"$fillHex\"/></a:solidFill><a:ln><a:noFill/></a:ln></p:spPr></p:sp>"

    private fun pptxTextBox(id: Int, x: Int, y: Int, cx: Int, cy: Int, paras: List<PptxPara>): String {
        val pXml = paras.joinToString("") { p ->
            val b = if (p.bold) " b=\"1\"" else ""
            val spc = if (p.spaceAfterPt > 0) "<a:pPr><a:spcAft><a:spcPts val=\"${p.spaceAfterPt * 100}\"/></a:spcAft></a:pPr>" else ""
            val splitLines = p.text.replace("\r\n", "\n").replace('\r', '\n').split('\n')
            splitLines.joinToString("") { lineText ->
                "<a:p>$spc<a:r><a:rPr lang=\"zh-CN\" sz=\"${p.sizePt * 100}\"$b><a:solidFill><a:srgbClr val=\"${p.colorHex}\"/></a:solidFill><a:latin typeface=\"Calibri\"/><a:ea typeface=\"Microsoft YaHei\"/></a:rPr><a:t>${xmlEscape(lineText)}</a:t></a:r></a:p>"
            }
        }
        return "<p:sp><p:nvSpPr><p:cNvPr id=\"$id\" name=\"TextBox$id\"/><p:cNvSpPr txBox=\"1\"/><p:nvPr/></p:nvSpPr><p:spPr><a:xfrm><a:off x=\"$x\" y=\"$y\"/><a:ext cx=\"$cx\" cy=\"$cy\"/></a:xfrm><a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom><a:noFill/></p:spPr><p:txBody><a:bodyPr wrap=\"square\" lIns=\"91440\" tIns=\"45720\" rIns=\"91440\" bIns=\"45720\"><a:normAutofit/></a:bodyPr><a:lstStyle/>$pXml</p:txBody></p:sp>"
    }

    private fun buildPptxNotesXml(notes: String): String = """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <p:notes xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships" xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main">
          <p:cSld><p:spTree><p:nvGrpSpPr><p:cNvPr id="1" name=""/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr><p:grpSpPr/>${pptxTextBox(2, 457200, 457200, 5943600, 7000000, listOf(PptxPara(notes, 14, false, "1E293B", 6)))}</p:spTree></p:cSld>
        </p:notes>
    """.trimIndent()

    private fun slidesFromMarkdown(md: String, defaultTitle: String?): List<SlideSpec> {
        val result = mutableListOf<SlideSpec>()
        var curTitle = defaultTitle.orEmpty()
        val curBullets = mutableListOf<String>()
        fun flush() {
            if (curTitle.isNotBlank() || curBullets.isNotEmpty()) {
                result += SlideSpec(title = curTitle.ifBlank { "第 ${result.size + 1} 页" }, bullets = curBullets.toList())
            }
            curTitle = ""
            curBullets.clear()
        }
        for (raw in md.replace("\r\n", "\n").split('\n')) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            if (line == "---" || line == "***") { flush(); continue }
            if (line.startsWith("# ") || line.startsWith("## ") || line.startsWith("### ")) {
                if (curTitle.isNotBlank() || curBullets.isNotEmpty()) flush()
                curTitle = line.replace(Regex("^#+\\s+"), "")
            } else if (line.startsWith("- ") || line.startsWith("* ") || line.startsWith("• ")) {
                curBullets += line.drop(2)
            } else {
                curBullets += line
            }
        }
        flush()
        return result
    }

    // 3. Excel (.xlsx)
    fun generateXlsx(rawSheets: List<SheetSpec>, fallbackMarkdownOrCsv: String? = null): ByteArray {
        val sheets = rawSheets.ifEmpty {
            fallbackMarkdownOrCsv?.trim()?.takeIf { it.isNotEmpty() }?.let { sheetsFromMarkdownOrCsv(it) }.orEmpty()
        }.ifEmpty { listOf(SheetSpec("Sheet1", listOf("内容"), emptyList())) }

        val dynamic = mutableListOf<Pair<String, String>>()
        val overrides = StringBuilder()
        val wbSheets = StringBuilder()
        val wbRels = StringBuilder()

        val usedSheetNames = mutableSetOf<String>()
        sheets.forEachIndexed { idx, sheet ->
            val num = idx + 1
            val baseName = sheet.name
                .replace(Regex("[\\[\\]:*?/\\\\]"), " ")
                .trim { it.isWhitespace() || it == '\'' }
                .take(31)
                .trim { it.isWhitespace() || it == '\'' }
                .ifEmpty { "Sheet$num" }
            var safeName = baseName
            var suffix = 2
            while (!usedSheetNames.add(safeName.lowercase(Locale.ROOT))) {
                val tag = " ($suffix)"
                val stem = baseName.take((31 - tag.length).coerceAtLeast(1)).trimEnd { it.isWhitespace() || it == '\'' }
                safeName = "$stem$tag"
                suffix++
            }
            overrides.append("\n  <Override PartName=\"/xl/worksheets/sheet$num.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>")
            wbSheets.append("\n    <sheet name=\"${xmlEscape(safeName)}\" sheetId=\"$num\" r:id=\"rId${num + 1}\"/>")
            wbRels.append("\n  <Relationship Id=\"rId${num + 1}\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" Target=\"worksheets/sheet$num.xml\"/>")
            dynamic += "xl/worksheets/sheet$num.xml" to buildWorksheetXml(sheet)
        }

        val fixed = listOf(
            "[Content_Types].xml" to """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
                  <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
                  <Default Extension="xml" ContentType="application/xml"/>
                  <Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>
                  <Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/>$overrides
                </Types>
            """.trimIndent(),
            "_rels/.rels" to """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>
                </Relationships>
            """.trimIndent(),
            "xl/workbook.xml" to """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
                  <sheets>$wbSheets
                  </sheets>
                </workbook>
            """.trimIndent(),
            "xl/_rels/workbook.xml.rels" to """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>$wbRels
                </Relationships>
            """.trimIndent(),
            "xl/styles.xml" to """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
                  <fonts count="2">
                    <font><sz val="11"/><color rgb="FF1F2937"/><name val="Calibri"/></font>
                    <font><b/><sz val="11"/><color rgb="FFFFFFFF"/><name val="Calibri"/></font>
                  </fonts>
                  <fills count="4">
                    <fill><patternFill patternType="none"/></fill>
                    <fill><patternFill patternType="gray125"/></fill>
                    <fill><patternFill patternType="solid"><fgColor rgb="FF1D4ED8"/><bgColor indexed="64"/></patternFill></fill>
                    <fill><patternFill patternType="solid"><fgColor rgb="FFF8FAFC"/><bgColor indexed="64"/></patternFill></fill>
                  </fills>
                  <borders count="2">
                    <border><left/><right/><top/><bottom/><diagonal/></border>
                    <border>
                      <left style="thin"><color rgb="FFE2E8F0"/></left><right style="thin"><color rgb="FFE2E8F0"/></right>
                      <top style="thin"><color rgb="FFE2E8F0"/></top><bottom style="thin"><color rgb="FFE2E8F0"/></bottom><diagonal/>
                    </border>
                  </borders>
                  <cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs>
                  <cellXfs count="3">
                    <xf numFmtId="0" fontId="0" fillId="0" borderId="1" xfId="0" applyBorder="1" applyAlignment="1"><alignment vertical="center" wrapText="1"/></xf>
                    <xf numFmtId="0" fontId="1" fillId="2" borderId="1" xfId="0" applyFont="1" applyFill="1" applyBorder="1" applyAlignment="1"><alignment horizontal="center" vertical="center" wrapText="1"/></xf>
                    <xf numFmtId="0" fontId="0" fillId="3" borderId="1" xfId="0" applyFill="1" applyBorder="1" applyAlignment="1"><alignment vertical="center" wrapText="1"/></xf>
                  </cellXfs>
                </styleSheet>
            """.trimIndent(),
        )
        return buildZip(fixed + dynamic)
    }

    private fun buildWorksheetXml(sheet: SheetSpec): String {
        val allRows = buildList {
            if (sheet.headers.isNotEmpty()) add(sheet.headers)
            addAll(sheet.rows)
        }
        val hasHeader = sheet.headers.isNotEmpty()
        val colCount = (allRows.maxOfOrNull { it.size } ?: 1).coerceAtLeast(1)
        val colWidths = DoubleArray(colCount) { 12.0 }
        for (row in allRows) {
            row.forEachIndexed { cIdx, cell ->
                if (cIdx < colCount) {
                    var vis = 0.0
                    for (ch in cell) vis += if (ch.code > 0x2E7F) 2.1 else 1.05
                    colWidths[cIdx] = (vis + 4.0).coerceIn(colWidths[cIdx], 46.0)
                }
            }
        }
        val colsXml = (0 until colCount).joinToString("", "<cols>", "</cols>") { i ->
            "<col min=\"${i + 1}\" max=\"${i + 1}\" width=\"${String.format(Locale.US, "%.1f", colWidths[i])}\" customWidth=\"1\"/>"
        }
        val rowsXml = buildString {
            allRows.forEachIndexed { rIdx, row ->
                val rowNum = rIdx + 1
                val isHeader = hasHeader && rIdx == 0
                val styleId = when {
                    isHeader -> 1
                    rIdx % 2 == 0 -> 2
                    else -> 0
                }
                val ht = if (isHeader) " ht=\"24\" customHeight=\"1\"" else ""
                append("<row r=\"$rowNum\"$ht>")
                row.forEachIndexed { cIdx, v ->
                    val ref = "${excelColumnLetter(cIdx)}$rowNum"
                    val trimmed = v.trim()
                    if (!isHeader && isStrictNumber(trimmed)) {
                        append("<c r=\"$ref\" s=\"$styleId\"><v>$trimmed</v></c>")
                    } else {
                        append("<c r=\"$ref\" s=\"$styleId\" t=\"inlineStr\"><is><t xml:space=\"preserve\">${xmlEscape(v)}</t></is></c>")
                    }
                }
                append("</row>\n")
            }
        }
        return """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
              $colsXml
              <sheetData>
                $rowsXml
              </sheetData>
            </worksheet>
        """.trimIndent()
    }

    private val STRICT_DECIMAL_REGEX = Regex("""^-?(?:0|[1-9]\d*)(?:\.\d+)?$""")

    private fun isStrictNumber(s: String): Boolean {
        if (s.isEmpty() || s.length > 15) return false
        if (!STRICT_DECIMAL_REGEX.matches(s)) return false
        val d = s.toDoubleOrNull() ?: return false
        return d.isFinite()
    }

    private fun sheetsFromMarkdownOrCsv(text: String): List<SheetSpec> {
        val lines = text.replace("\r\n", "\n").split('\n').map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.isEmpty()) return emptyList()
        if (lines.first().contains('|')) {
            val rows = lines.filter { it.contains('|') && !isMarkdownTableSeparator(it) }.map { parsePipeRow(it) }
            if (rows.isNotEmpty()) return listOf(SheetSpec("数据表", rows.first(), rows.drop(1)))
        }
        val parsed = OfficeDocumentParser.parseDelimitedRows(text, if (text.contains('\t')) '\t' else ',')
        return if (parsed.isNotEmpty()) listOf(SheetSpec("Sheet1", parsed.first(), parsed.drop(1))) else emptyList()
    }
}

// MARK: - Rich In-App Office Parser (.docx, .doc, .pptx, .ppt, .xlsx, .xls, .rtf, .csv)

object OfficeDocumentParser {

    private const val MAX_OFFICE_FILE_BYTES = 64L * 1024L * 1024L
    private const val MAX_ZIP_ENTRIES = 2048
    private const val MAX_ZIP_ENTRY_BYTES = 16 * 1024 * 1024
    private const val MAX_ZIP_TOTAL_BYTES = 64 * 1024 * 1024

    fun parse(file: File): ParsedOfficeDocument {
        require(file.length() <= MAX_OFFICE_FILE_BYTES) { "Office file exceeds 64 MB limit" }
        return parse(file.readBytes(), file.name)
    }

    fun extractPlainText(file: File, maxChars: Int = 60_000): String {
        require(file.length() <= MAX_OFFICE_FILE_BYTES) { "Office file exceeds 64 MB limit" }
        return extractPlainText(file.readBytes(), file.name, maxChars)
    }

    fun extractPlainText(bytes: ByteArray, fileName: String, maxChars: Int = 60_000): String {
        val text = parse(bytes, fileName).plainText.trim()
        return if (text.length <= maxChars) text else text.take(maxChars) + "\n… (truncated)"
    }

    fun parse(bytes: ByteArray, fileName: String): ParsedOfficeDocument {
        val lower = fileName.lowercase(Locale.ROOT)
        val title = fileName.substringBeforeLast('.')
        return when {
            lower.endsWith(".docx") -> parseDocx(bytes, title)
            lower.endsWith(".doc") || lower.endsWith(".rtf") -> parseLegacyDocOrRtf(bytes, fileName, title)
            lower.endsWith(".pptx") -> parsePptx(bytes, title)
            lower.endsWith(".ppt") -> parseLegacyPpt(bytes, title)
            lower.endsWith(".xlsx") -> parseXlsx(bytes, title)
            lower.endsWith(".xls") -> parseLegacyXls(bytes, title)
            lower.endsWith(".csv") || lower.endsWith(".tsv") -> {
                val text = decodeBestText(bytes)
                val rows = parseDelimitedRows(text, if (lower.endsWith(".tsv")) '\t' else ',')
                ParsedOfficeDocument(
                    type = OfficeDocumentType.SPREADSHEET,
                    formatBadge = if (lower.endsWith(".tsv")) "TSV 表格" else "CSV 表格",
                    title = title,
                    sheets = listOf(OfficeSheet(title.ifEmpty { "Sheet1" }, rows)),
                    plainText = text,
                )
            }
            else -> {
                val text = decodeBestText(bytes)
                val blocks = text.lines().map { it.trim() }.filter { it.isNotEmpty() }.map { OfficeWordBlock.Paragraph(it) }
                ParsedOfficeDocument(OfficeDocumentType.WORD, "办公文档", title, wordBlocks = blocks, plainText = text)
            }
        }
    }

    private fun isZipHeader(bytes: ByteArray): Boolean =
        bytes.size >= 4 && bytes[0] == 0x50.toByte() && bytes[1] == 0x4B.toByte() &&
            ((bytes[2] == 0x03.toByte() && bytes[3] == 0x04.toByte()) ||
                (bytes[2] == 0x05.toByte() && bytes[3] == 0x06.toByte()) ||
                (bytes[2] == 0x07.toByte() && bytes[3] == 0x08.toByte()))

    private fun readZipEntries(bytes: ByteArray): Map<String, ByteArray> {
        require(isZipHeader(bytes)) { "办公文档不是有效的 OOXML/ZIP 归档" }
        val map = linkedMapOf<String, ByteArray>()
        var totalDecompressed = 0L
        var entryCount = 0
        try {
            ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    entryCount++
                    if (entryCount > MAX_ZIP_ENTRIES) {
                        throw IllegalArgumentException("Office archive exceeds $MAX_ZIP_ENTRIES entries limit")
                    }
                    val normalizedName = entry.name.replace('\\', '/')
                    if (normalizedName.startsWith("/") || normalizedName.split('/').any { it == ".." }) {
                        throw IllegalArgumentException("Unsafe zip entry path: ${entry.name}")
                    }
                    if (!entry.isDirectory) {
                        val out = ByteArrayOutputStream()
                        val buf = ByteArray(8192)
                        var entryBytes = 0
                        while (true) {
                            val n = zis.read(buf)
                            if (n <= 0) break
                            entryBytes += n
                            totalDecompressed += n
                            if (entryBytes > MAX_ZIP_ENTRY_BYTES || totalDecompressed > MAX_ZIP_TOTAL_BYTES) {
                                throw IllegalArgumentException("Office archive exceeds safe decompressed size limit")
                            }
                            out.write(buf, 0, n)
                        }
                        map[normalizedName] = out.toByteArray()
                    }
                    entry = zis.nextEntry
                }
            }
        } catch (e: IllegalArgumentException) {
            throw e
        } catch (e: Exception) {
            throw IllegalArgumentException("办公文档压缩包已损坏或无法读取: ${e.message}", e)
        }
        if (map.isEmpty()) {
            throw IllegalArgumentException("办公文档压缩包为空或已损坏")
        }
        return map
    }

    private fun normalizeArchiveRelativePath(baseDir: String, target: String): String? {
        val raw = target.replace('\\', '/').trim()
        if (raw.isEmpty()) return null
        val combined = if (raw.startsWith("/")) {
            raw.drop(1)
        } else if (baseDir.isNotEmpty() && !raw.startsWith("$baseDir/")) {
            "$baseDir/$raw"
        } else {
            raw
        }
        val stack = ArrayDeque<String>()
        for (segment in combined.split('/')) {
            when (segment) {
                "", "." -> continue
                ".." -> {
                    if (stack.isEmpty()) return null
                    stack.removeLast()
                }
                else -> stack.addLast(segment)
            }
        }
        return stack.joinToString("/")
    }

    private fun parseDocx(bytes: ByteArray, title: String): ParsedOfficeDocument {
        if (!isZipHeader(bytes)) {
            val head = decodeBestText(bytes).take(1200).lowercase(Locale.ROOT)
            if (head.contains("<html") || head.contains("<!doctype html") || head.startsWith("{\\rtf") ||
                (bytes.size >= 8 && bytes[0] == 0xD0.toByte() && bytes[1] == 0xCF.toByte())
            ) {
                return parseLegacyDocOrRtf(bytes, "$title.doc", title)
            }
        }
        val entries = readZipEntries(bytes)
        val xml = entries["word/document.xml"]?.toString(Charsets.UTF_8)
            ?: throw IllegalArgumentException("无效的 Word 文档：缺少 word/document.xml")

        val bodyStart = xml.indexOf("<w:body").let { if (it >= 0) xml.indexOf('>', it) + 1 else 0 }
        val bodyEnd = xml.lastIndexOf("</w:body>").let { if (it > bodyStart) it else xml.length }
        val body = xml.substring(bodyStart, bodyEnd)

        val blocks = mutableListOf<OfficeWordBlock>()
        val plain = mutableListOf<String>()
        val tokenRegex = Regex("""<w:tbl\b[\s\S]*?</w:tbl>|<w:p\b[\s\S]*?</w:p>""")

        for (m in tokenRegex.findAll(body)) {
            val chunk = m.value
            if (chunk.startsWith("<w:tbl")) {
                val rows = extractDocxTableRows(chunk)
                if (rows.isNotEmpty()) {
                    blocks += OfficeWordBlock.Table(rows)
                    rows.forEach { plain += it.joinToString(" | ") }
                }
            } else {
                val text = extractXmlTextNodes(chunk, "w:t").trim()
                if (text.isEmpty()) continue
                val style = Regex("""w:pStyle\s+w:val="([^"]+)"""").find(chunk)?.groupValues?.getOrNull(1)?.lowercase(Locale.ROOT).orEmpty()
                when {
                    style.contains("title") && !style.contains("subtitle") -> blocks += OfficeWordBlock.Heading(1, text)
                    style.contains("heading1") || style == "1" -> blocks += OfficeWordBlock.Heading(1, text)
                    style.contains("heading2") || style == "2" -> blocks += OfficeWordBlock.Heading(2, text)
                    style.contains("heading3") || style.contains("heading") -> blocks += OfficeWordBlock.Heading(3, text)
                    chunk.contains("<w:numPr") || text.startsWith("• ") -> blocks += OfficeWordBlock.Bullet(text.removePrefix("• "))
                    else -> blocks += OfficeWordBlock.Paragraph(text)
                }
                plain += text
            }
        }
        return ParsedOfficeDocument(OfficeDocumentType.WORD, "Word 文档 (.docx)", title, wordBlocks = blocks, plainText = plain.joinToString("\n"))
    }

    private fun extractDocxTableRows(tblXml: String): List<List<String>> {
        val rowRegex = Regex("""<w:tr\b[\s\S]*?</w:tr>""")
        val cellRegex = Regex("""<w:tc\b[\s\S]*?</w:tc>""")
        return rowRegex.findAll(tblXml).mapNotNull { rm ->
            val cells = cellRegex.findAll(rm.value).map { cm -> extractXmlTextNodes(cm.value, "w:t").trim() }.toList()
            cells.takeIf { it.isNotEmpty() }
        }.toList()
    }

    private fun parseLegacyDocOrRtf(bytes: ByteArray, fileName: String, title: String): ParsedOfficeDocument {
        if (bytes.size >= 4 && bytes[0] == 0x50.toByte() && bytes[1] == 0x4B.toByte()) {
            return parseDocx(bytes, title)
        }
        val decoded = decodeBestText(bytes)
        val head = decoded.take(1200).lowercase(Locale.ROOT)
        if (head.contains("<html") || head.contains("<!doctype html") || head.contains("<body") || head.contains("word.document")) {
            val plain = stripHtmlToPlainText(decoded)
            val blocks = plain.lines().map { it.trim() }.filter { it.isNotEmpty() }.map { OfficeWordBlock.Paragraph(it) }
            return ParsedOfficeDocument(OfficeDocumentType.WORD, "Word 文档 (.doc)", title, htmlSource = decoded, wordBlocks = blocks, plainText = plain)
        }
        if (head.contains("<?xml") && decoded.contains("<w:t")) {
            val paras = extractXmlParagraphs(decoded, "w:p", "w:t")
            return ParsedOfficeDocument(OfficeDocumentType.WORD, "Word XML (.doc)", title, wordBlocks = paras.map { OfficeWordBlock.Paragraph(it) }, plainText = paras.joinToString("\n"))
        }
        if (head.startsWith("{\\rtf")) {
            val plain = stripRtf(decoded)
            val blocks = plain.lines().map { it.trim() }.filter { it.isNotEmpty() }.map { OfficeWordBlock.Paragraph(it) }
            return ParsedOfficeDocument(
                OfficeDocumentType.WORD,
                if (fileName.lowercase(Locale.ROOT).endsWith(".rtf")) "RTF 文档" else "Word 文档 (.doc)",
                title,
                wordBlocks = blocks,
                plainText = plain,
            )
        }
        val extracted = extractReadableTextFromOleBinary(bytes)
        val lines = extracted.lines().map { it.trim() }.filter { it.isNotEmpty() }
        return ParsedOfficeDocument(OfficeDocumentType.WORD, "Word 文档 (.doc)", title, wordBlocks = lines.map { OfficeWordBlock.Paragraph(it) }, plainText = lines.joinToString("\n"))
    }

    private fun parsePptx(bytes: ByteArray, title: String): ParsedOfficeDocument {
        val entries = readZipEntries(bytes)
        val slideKeys = entries.keys.filter { it.startsWith("ppt/slides/slide") && it.endsWith(".xml") }
            .sortedBy { slideNumber(it) }
        if (slideKeys.isEmpty()) {
            throw IllegalArgumentException("无效的 PPTX 文档：未找到幻灯片")
        }
        val slides = mutableListOf<OfficeSlide>()
        val plainParts = mutableListOf<String>()

        for (key in slideKeys) {
            val num = slideNumber(key)
            val xml = entries[key]?.toString(Charsets.UTF_8) ?: continue
            val paras = extractXmlParagraphs(xml, "a:p", "a:t")
            val tables = extractPptxTables(xml)
            val sTitle = paras.firstOrNull() ?: "第 $num 页"
            val bullets = paras.drop(1).filter { it.isNotEmpty() && it != "$num / ${slideKeys.size}" }
            val notes = entries["ppt/notesSlides/notesSlide$num.xml"]?.toString(Charsets.UTF_8)
                ?.let { extractXmlParagraphs(it, "a:p", "a:t").joinToString("\n").trim() }
                ?.takeIf { it.isNotEmpty() }
            slides += OfficeSlide(num, sTitle, bullets, tables, notes)
            plainParts += buildString {
                append("[Slide $num] $sTitle")
                if (bullets.isNotEmpty()) append("\n").append(bullets.joinToString("\n") { "- $it" })
                if (!notes.isNullOrBlank()) append("\n备注: $notes")
            }
        }
        return ParsedOfficeDocument(OfficeDocumentType.PRESENTATION, "PPT 演示文稿 (.pptx)", title, slides = slides, plainText = plainParts.joinToString("\n\n"))
    }

    private fun parseLegacyPpt(bytes: ByteArray, title: String): ParsedOfficeDocument {
        if (bytes.size >= 4 && bytes[0] == 0x50.toByte() && bytes[1] == 0x4B.toByte()) {
            return parsePptx(bytes, title)
        }
        val lines = extractReadableTextFromOleBinary(bytes).lines().map { it.trim() }.filter { it.isNotEmpty() }
        val slide = OfficeSlide(1, lines.firstOrNull() ?: title, lines.drop(1))
        return ParsedOfficeDocument(OfficeDocumentType.PRESENTATION, "PPT 演示文稿 (.ppt)", title, slides = listOf(slide), plainText = lines.joinToString("\n"))
    }

    private fun extractPptxTables(xml: String): List<List<List<String>>> {
        val tblRegex = Regex("""<a:tbl\b[\s\S]*?</a:tbl>""")
        val rowRegex = Regex("""<a:tr\b[\s\S]*?</a:tr>""")
        val cellRegex = Regex("""<a:tc\b[\s\S]*?</a:tc>""")
        return tblRegex.findAll(xml).mapNotNull { tm ->
            val rows = rowRegex.findAll(tm.value).mapNotNull { rm ->
                val cells = cellRegex.findAll(rm.value).map { cm -> extractXmlTextNodes(cm.value, "a:t").trim() }.toList()
                cells.takeIf { it.isNotEmpty() }
            }.toList()
            rows.takeIf { it.isNotEmpty() }
        }.toList()
    }

    private fun parseXlsx(bytes: ByteArray, title: String): ParsedOfficeDocument {
        val entries = readZipEntries(bytes)
        val sharedStrings = entries["xl/sharedStrings.xml"]?.toString(Charsets.UTF_8)?.let { ssXml ->
            Regex("""<si\b[\s\S]*?</si>""").findAll(ssXml).map { extractXmlTextNodes(it.value, "t") }.toList()
        }.orEmpty()

        val relMap = mutableMapOf<String, String>()
        entries["xl/_rels/workbook.xml.rels"]?.toString(Charsets.UTF_8)?.let { relXml ->
            Regex("""<Relationship\b[^>]+>""").findAll(relXml).forEach { m ->
                val id = Regex("""Id="([^"]+)"""").find(m.value)?.groupValues?.getOrNull(1)
                val target = Regex("""Target="([^"]+)"""").find(m.value)?.groupValues?.getOrNull(1)
                if (id != null && target != null) {
                    val norm = normalizeArchiveRelativePath("xl", target)
                    if (norm != null) {
                        relMap[id] = norm
                    }
                }
            }
        }

        val ordered = mutableListOf<Pair<String, String>>()
        entries["xl/workbook.xml"]?.toString(Charsets.UTF_8)?.let { wbXml ->
            Regex("""<sheet\b[^>]+>""").findAll(wbXml).forEach { m ->
                val name = xmlUnescape(Regex("""name="([^"]+)"""").find(m.value)?.groupValues?.getOrNull(1) ?: "Sheet${ordered.size + 1}")
                val rid = Regex("""r:id="([^"]+)"""").find(m.value)?.groupValues?.getOrNull(1)
                val path = rid?.let { relMap[it] }
                if (path != null && entries.containsKey(path)) ordered += name to path
            }
        }
        if (ordered.isEmpty()) {
            entries.keys.filter { it.startsWith("xl/worksheets/sheet") && it.endsWith(".xml") }
                .sortedBy { slideNumber(it) }
                .forEachIndexed { idx, p -> ordered += "Sheet${idx + 1}" to p }
        }
        if (ordered.isEmpty()) {
            throw IllegalArgumentException("无效的 XLSX 文档：未找到工作表")
        }

        val sheets = mutableListOf<OfficeSheet>()
        val plainParts = mutableListOf<String>()
        for ((sName, path) in ordered) {
            val xml = entries[path]?.toString(Charsets.UTF_8) ?: continue
            val rows = parseXlsxWorksheetRows(xml, sharedStrings)
            sheets += OfficeSheet(sName, rows)
            plainParts += "=== $sName ===\n" + rows.take(120).joinToString("\n") { it.joinToString("\t") }
        }
        return ParsedOfficeDocument(OfficeDocumentType.SPREADSHEET, "Excel 表格 (.xlsx)", title, sheets = sheets, plainText = plainParts.joinToString("\n\n"))
    }

    private fun parseXlsxWorksheetRows(xml: String, sharedStrings: List<String>): List<List<String>> {
        val rowRegex = Regex("""<row\b[\s\S]*?</row>""")
        val cellRegex = Regex("""<c\b([^>]*?)(?:/>|>([\s\S]*?)</c>)""")
        val vRegex = Regex("""<v\b[^>]*>([\s\S]*?)</v>""")
        val refRegex = Regex("""r="([A-Za-z]+)\d+"""")
        val typeRegex = Regex("""t="([^"]+)"""")
        val rows = mutableListOf<List<String>>()

        for (rm in rowRegex.findAll(xml)) {
            val sparse = mutableListOf<Pair<Int, String>>()
            var nextCol = 0
            for (cm in cellRegex.findAll(rm.value)) {
                val attrs = cm.groupValues[1]
                val body = cm.groupValues[2]
                val colIdx = refRegex.find(attrs)?.groupValues?.getOrNull(1)?.let(::columnIndex) ?: nextCol
                nextCol = colIdx + 1
                val t = typeRegex.find(attrs)?.groupValues?.getOrNull(1).orEmpty()
                val value = when {
                    t == "inlineStr" -> extractXmlTextNodes(body, "t")
                    else -> {
                        val rawV = vRegex.find(body)?.groupValues?.getOrNull(1).orEmpty()
                        when (t) {
                            "s" -> rawV.toIntOrNull()?.let { sharedStrings.getOrNull(it) }.orEmpty()
                            "b" -> if (rawV == "1") "TRUE" else "FALSE"
                            else -> xmlUnescape(rawV)
                        }
                    }
                }
                sparse += colIdx to value
            }
            if (sparse.isNotEmpty()) {
                val maxCol = ((sparse.maxOfOrNull { it.first } ?: 0) + 1).coerceAtMost(200)
                val dense = MutableList(maxCol) { "" }
                for ((c, v) in sparse) if (c in 0 until maxCol) dense[c] = v
                if (dense.any { it.isNotEmpty() }) rows += dense
            }
            if (rows.size >= 500) break
        }
        return rows
    }

    private fun parseLegacyXls(bytes: ByteArray, title: String): ParsedOfficeDocument {
        if (bytes.size >= 4 && bytes[0] == 0x50.toByte() && bytes[1] == 0x4B.toByte()) {
            return parseXlsx(bytes, title)
        }
        val text = decodeBestText(bytes)
        val head = text.take(1200).lowercase(Locale.ROOT)
        if (head.contains("<table") || head.contains("<html")) {
            val rows = extractHtmlTableRows(text)
            if (rows.isNotEmpty()) {
                return ParsedOfficeDocument(
                    OfficeDocumentType.SPREADSHEET, "Excel 表格 (.xls)", title,
                    htmlSource = text,
                    sheets = listOf(OfficeSheet(title.ifEmpty { "Sheet1" }, rows)),
                    plainText = rows.joinToString("\n") { it.joinToString("\t") },
                )
            }
        }
        if (head.contains("<?xml") && text.contains("<Row")) {
            val rows = Regex("""<Row\b[\s\S]*?</Row>""").findAll(text).mapNotNull { rm ->
                val cells = Regex("""<Data\b[^>]*>([\s\S]*?)</Data>""").findAll(rm.value)
                    .map { xmlUnescape(it.groupValues[1]) }.toList()
                cells.takeIf { it.isNotEmpty() }
            }.toList()
            if (rows.isNotEmpty()) {
                return ParsedOfficeDocument(
                    OfficeDocumentType.SPREADSHEET, "Excel XML (.xls)", title,
                    sheets = listOf(OfficeSheet(title.ifEmpty { "Sheet1" }, rows)),
                    plainText = rows.joinToString("\n") { it.joinToString("\t") },
                )
            }
        }
        val extracted = extractReadableTextFromOleBinary(bytes)
        val rows = extracted.lines().map { it.trim() }.filter { it.isNotEmpty() }.map { listOf(it) }
        return ParsedOfficeDocument(OfficeDocumentType.SPREADSHEET, "Excel 表格 (.xls)", title, sheets = listOf(OfficeSheet(title.ifEmpty { "Sheet1" }, rows)), plainText = extracted)
    }

    fun parseDelimitedRows(raw: String, delimiter: Char): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        val row = mutableListOf<String>()
        val cell = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < raw.length) {
            val ch = raw[i]
            if (inQuotes) {
                if (ch == '"') {
                    if (i + 1 < raw.length && raw[i + 1] == '"') { cell.append('"'); i++ } else inQuotes = false
                } else cell.append(ch)
            } else {
                when (ch) {
                    '"' -> inQuotes = true
                    delimiter -> { row += cell.toString(); cell.setLength(0) }
                    '\r', '\n' -> {
                        if (ch == '\r' && i + 1 < raw.length && raw[i + 1] == '\n') i++
                        row += cell.toString(); cell.setLength(0)
                        if (row.any { it.isNotEmpty() }) rows += row.toList()
                        row.clear()
                        if (rows.size >= 500) break
                    }
                    else -> cell.append(ch)
                }
            }
            i++
        }
        if (cell.isNotEmpty() || row.isNotEmpty()) {
            row += cell.toString()
            rows += row.toList()
        }
        return rows
    }

    private fun slideNumber(path: String): Int = path.filter { it.isDigit() }.toIntOrNull() ?: 0

    private fun columnIndex(letters: String): Int {
        var idx = 0
        for (ch in letters.uppercase(Locale.ROOT)) {
            if (ch in 'A'..'Z') idx = idx * 26 + (ch - 'A' + 1)
        }
        return (idx - 1).coerceAtLeast(0)
    }

    private fun extractXmlTextNodes(xml: String, tagName: String): String {
        val esc = Regex.escape(tagName)
        return Regex("<$esc\\b[^>]*>([\\s\\S]*?)</$esc>").findAll(xml)
            .joinToString("") { xmlUnescape(it.groupValues[1]) }
    }

    private fun extractXmlParagraphs(xml: String, paraTag: String, textTag: String): List<String> {
        val ep = Regex.escape(paraTag)
        return Regex("<$ep\\b[\\s\\S]*?</$ep>").findAll(xml)
            .map { extractXmlTextNodes(it.value, textTag).trim() }
            .filter { it.isNotEmpty() }
            .toList()
    }

    private fun extractHtmlTableRows(html: String): List<List<String>> {
        val rowRegex = Regex("""(?is)<tr\b[^>]*>([\s\S]*?)</tr>""")
        val cellRegex = Regex("""(?is)<t[hd]\b[^>]*>([\s\S]*?)</t[hd]>""")
        return rowRegex.findAll(html).mapNotNull { rm ->
            val cells = cellRegex.findAll(rm.groupValues[1]).map { stripHtmlToPlainText(it.groupValues[1]).trim() }.toList()
            cells.takeIf { it.isNotEmpty() }
        }.toList()
    }

    private val HEX_ENTITY_REGEX = Regex("""&#[xX]([0-9a-fA-F]{1,6});""")
    private val DEC_ENTITY_REGEX = Regex("""&#(\d{1,7});""")

    fun xmlUnescape(s: String): String {
        val withHex = HEX_ENTITY_REGEX.replace(s) { m ->
            val cp = m.groupValues[1].toIntOrNull(16)
            if (cp != null && cp in 1..0x10FFFF && Character.isValidCodePoint(cp)) String(Character.toChars(cp)) else m.value
        }
        val withDec = DEC_ENTITY_REGEX.replace(withHex) { m ->
            val cp = m.groupValues[1].toIntOrNull()
            if (cp != null && cp in 1..0x10FFFF && Character.isValidCodePoint(cp)) String(Character.toChars(cp)) else m.value
        }
        return withDec
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
    }

    private fun stripHtmlToPlainText(html: String): String = html
        .replace(Regex("""(?is)<(script|style|head|xml)[^>]*>[\s\S]*?</\1>"""), "")
        .replace(Regex("""(?i)</(p|div|h[1-6]|tr|li|blockquote)>"""), "\n")
        .replace(Regex("""(?i)<br\s*/?>"""), "\n")
        .replace(Regex("""(?i)</t[hd]>"""), "\t")
        .replace(Regex("""<[^>]+>"""), "")
        .let(::xmlUnescape)
        .replace(Regex("""\n{3,}"""), "\n\n")
        .trim()

    private fun stripRtf(rtf: String): String {
        var s = Regex("""\\u(-?\d+)\??""").replace(rtf) { m ->
            val code = m.groupValues[1].toIntOrNull() ?: return@replace ""
            val u16 = if (code < 0) code + 65536 else code
            u16.toChar().toString()
        }
        s = s.replace(Regex("""\\par\b"""), "\n")
            .replace(Regex("""\\line\b"""), "\n")
            .replace(Regex("""\\[a-zA-Z]+-?\d*\s?"""), "")
            .replace(Regex("""[{}]"""), "")
            .replace(Regex("""\n{3,}"""), "\n\n")
        return s.trim()
    }

    private fun decodeBestText(bytes: ByteArray): String {
        if (bytes.size >= 2 && ((bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) || (bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()))) {
            return bytes.toString(Charsets.UTF_16)
        }
        for (csName in listOf("UTF-8", "GB18030")) {
            val decoded = runCatching {
                val dec = Charset.forName(csName).newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                dec.decode(ByteBuffer.wrap(bytes)).toString()
            }.getOrNull()
            if (decoded != null) return decoded
        }
        return bytes.toString(Charsets.UTF_8)
    }

    private fun extractReadableTextFromOleBinary(bytes: ByteArray): String {
        val runs = mutableListOf<String>()
        val cur = StringBuilder()
        var i = 0
        while (i + 1 < bytes.size) {
            val u = (bytes[i].toInt() and 0xFF) or ((bytes[i + 1].toInt() and 0xFF) shl 8)
            val isAscii = (u in 0x20..0x7E) || u == 0x09 || u == 0x0A || u == 0x0D
            val isCjk = (u in 0x4E00..0x9FFF) || (u in 0x3000..0x303F) || (u in 0xFF00..0xFFEF)
            if (isAscii || isCjk) {
                cur.append(u.toChar())
            } else {
                val t = cur.toString().trim()
                if (t.length >= 4) runs += t
                cur.setLength(0)
            }
            i += 2
        }
        val tail = cur.toString().trim()
        if (tail.length >= 4) runs += tail
        return runs.take(200).joinToString("\n")
    }
}

// MARK: - LocalTool for AI Agent: `create_office_document`

internal class CreateOfficeDocumentTool(
    private val resolvePath: (String) -> File,
    private val rootDir: () -> File,
) : LocalTool {
    override val name = LocalTaskScope.officeTool
    override val description = "Generate a real, standard Microsoft Office binary deliverable file (.docx Word document, .pptx PowerPoint deck, or .xlsx Excel workbook) saved to the workspace and delivered immediately as a previewable/downloadable attachment card. ALWAYS use this tool whenever the user asks for Word, PPT, or Excel files."
    override val parametersJson = """{"type":"object","properties":{"format":{"type":"string","enum":["docx","pptx","xlsx"],"description":"Target format: docx (Word), pptx (PowerPoint), or xlsx (Excel)."},"filename":{"type":"string","description":"Output filename e.g. 季度总结.docx, 产品发布.pptx, 销售明细.xlsx"},"title":{"type":"string","description":"Document or presentation title"},"subtitle":{"type":"string","description":"Optional subtitle, author, or date"},"content_markdown":{"type":"string","description":"For docx: Markdown body (#/##/### headings, **bold**, lists, quotes, code, | tables |). Also accepted as fallback for pptx and xlsx."},"sections":{"type":"array","items":{"type":"object","properties":{"heading":{"type":"string"},"level":{"type":"integer"},"paragraphs":{"type":"array","items":{"type":"string"}},"bullets":{"type":"array","items":{"type":"string"}},"table":{"type":"object","properties":{"headers":{"type":"array","items":{"type":"string"}},"rows":{"type":"array","items":{"type":"array","items":{"type":"string"}}}}}}}},"slides":{"type":"array","items":{"type":"object","properties":{"title":{"type":"string"},"subtitle":{"type":"string"},"bullets":{"type":"array","items":{"type":"string"}},"notes":{"type":"string"}},"required":["title"]}},"sheets":{"type":"array","items":{"type":"object","properties":{"name":{"type":"string"},"headers":{"type":"array","items":{"type":"string"}},"rows":{"type":"array","items":{"type":"array","items":{"type":"string"}}}}}}},"required":["format","filename"]}"""

    override suspend fun execute(argumentsJson: String): String = withContext(Dispatchers.IO) {
        val obj = runCatching { Json.parseToJsonElement(argumentsJson).jsonObject }.getOrNull()
            ?: return@withContext "error: invalid JSON arguments"
        val rawFormat = obj["format"]?.jsonPrimitive?.contentOrNull?.trim()?.lowercase(Locale.ROOT).orEmpty()
        val rawName = (obj["filename"] ?: obj["path"])?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val title = obj["title"]?.jsonPrimitive?.contentOrNull?.trim()
        val subtitle = obj["subtitle"]?.jsonPrimitive?.contentOrNull?.trim()
        val markdown = (obj["content_markdown"] ?: obj["content"])?.jsonPrimitive?.contentOrNull

        val inferred = when {
            rawFormat.isNotEmpty() -> rawFormat
            rawName.lowercase(Locale.ROOT).endsWith(".pptx") || rawName.lowercase(Locale.ROOT).endsWith(".ppt") -> "pptx"
            rawName.lowercase(Locale.ROOT).endsWith(".xlsx") || rawName.lowercase(Locale.ROOT).endsWith(".xls") -> "xlsx"
            else -> "docx"
        }

        val (ext, formatLabel, payload) = when (inferred) {
            "pptx", "ppt", "powerpoint", "slides" -> {
                val slides = (obj["slides"] as? JsonArray)?.mapNotNull { el ->
                    val s = el as? JsonObject ?: return@mapNotNull null
                    val sTitle = s["title"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    val sSub = s["subtitle"]?.jsonPrimitive?.contentOrNull
                    val sNotes = s["notes"]?.jsonPrimitive?.contentOrNull
                    val bullets = (s["bullets"] as? JsonArray)?.mapNotNull { it.jsonPrimitive.contentOrNull?.takeIf(String::isNotBlank) }
                        ?: s["body"]?.jsonPrimitive?.contentOrNull?.lines()?.map { it.trim() }?.filter { it.isNotEmpty() }
                        ?: emptyList()
                    OfficeDocumentGenerator.SlideSpec(sTitle, sSub, bullets, sNotes)
                }.orEmpty()
                Triple("pptx", "PowerPoint (.pptx)", OfficeDocumentGenerator.generatePptx(title, subtitle, slides, markdown))
            }
            "xlsx", "xls", "excel", "spreadsheet" -> {
                val sheets = (obj["sheets"] as? JsonArray)?.mapIndexedNotNull { idx, el ->
                    val s = el as? JsonObject ?: return@mapIndexedNotNull null
                    val sName = s["name"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() } ?: "Sheet${idx + 1}"
                    val headers = (s["headers"] as? JsonArray)?.map { it.jsonPrimitive.content } ?: emptyList()
                    val rows = (s["rows"] as? JsonArray)?.mapNotNull { r ->
                        (r as? JsonArray)?.map { it.jsonPrimitive.content }
                    }.orEmpty()
                    OfficeDocumentGenerator.SheetSpec(sName, headers, rows)
                }.orEmpty().ifEmpty {
                    val h = (obj["headers"] as? JsonArray)?.map { it.jsonPrimitive.content }
                    val r = (obj["rows"] as? JsonArray)?.mapNotNull { row -> (row as? JsonArray)?.map { it.jsonPrimitive.content } }
                    if (h != null || r != null) listOf(OfficeDocumentGenerator.SheetSpec(title?.ifBlank { "Sheet1" } ?: "Sheet1", h.orEmpty(), r.orEmpty())) else emptyList()
                }
                val csvOrMd = obj["csv"]?.jsonPrimitive?.contentOrNull ?: markdown
                Triple("xlsx", "Excel (.xlsx)", OfficeDocumentGenerator.generateXlsx(sheets, csvOrMd))
            }
            else -> {
                val sections = (obj["sections"] as? JsonArray)?.mapNotNull { el ->
                    val s = el as? JsonObject ?: return@mapNotNull null
                    val tbl = s["table"] as? JsonObject
                    OfficeDocumentGenerator.WordSectionSpec(
                        heading = s["heading"]?.jsonPrimitive?.contentOrNull,
                        level = s["level"]?.jsonPrimitive?.intOrNull ?: 1,
                        paragraphs = (s["paragraphs"] as? JsonArray)?.map { it.jsonPrimitive.content }.orEmpty(),
                        bullets = (s["bullets"] as? JsonArray)?.map { it.jsonPrimitive.content }.orEmpty(),
                        tableHeaders = (tbl?.get("headers") as? JsonArray)?.map { it.jsonPrimitive.content }.orEmpty(),
                        tableRows = (tbl?.get("rows") as? JsonArray)?.mapNotNull { r -> (r as? JsonArray)?.map { it.jsonPrimitive.content } }.orEmpty(),
                    )
                }.orEmpty()
                Triple("docx", "Word (.docx)", OfficeDocumentGenerator.generateDocx(title, subtitle, markdown, sections))
            }
        }

        val relName = OfficeDocumentGenerator.sanitizeFileName(rawName.ifEmpty { title?.ifBlank { "document" } ?: "document" }, ext)
        val dest = resolvePath(relName)
        dest.parentFile?.mkdirs()
        dest.writeBytes(payload)
        val relPath = dest.canonicalFile.relativeTo(rootDir().canonicalFile).path.replace(File.separatorChar, '/')
        "wrote $relPath (${payload.size} bytes, $formatLabel)"
    }
}
