import Foundation
#if canImport(Compression)
import Compression
#endif

// MARK: - Parsed Office Document Models (shared by In-App Viewers & read_file)

public enum OfficeDocumentType: String, Sendable, Equatable {
    case word
    case presentation
    case spreadsheet
}

public enum OfficeWordBlock: Sendable, Equatable, Identifiable {
    case heading(id: Int, level: Int, text: String)
    case paragraph(id: Int, text: String)
    case bullet(id: Int, text: String)
    case table(id: Int, rows: [[String]])
    case divider(id: Int)

    public var id: Int {
        switch self {
        case let .heading(id, _, _): return id
        case let .paragraph(id, _): return id
        case let .bullet(id, _): return id
        case let .table(id, _): return id
        case let .divider(id): return id
        }
    }
}

public struct OfficeSlide: Sendable, Equatable, Identifiable {
    public let id: Int
    public let title: String
    public let bullets: [String]
    public let tables: [[[String]]]
    public let notes: String?

    public init(id: Int, title: String, bullets: [String], tables: [[[String]]] = [], notes: String? = nil) {
        self.id = id
        self.title = title
        self.bullets = bullets
        self.tables = tables
        self.notes = notes
    }
}

public struct OfficeSheet: Sendable, Equatable, Identifiable {
    public var id: String { name }
    public let name: String
    public let rows: [[String]]

    public init(name: String, rows: [[String]]) {
        self.name = name
        self.rows = rows
    }

    public var columnCount: Int {
        rows.map(\.count).max() ?? 0
    }
}

public struct ParsedOfficeDocument: Sendable, Equatable {
    public let type: OfficeDocumentType
    public let formatBadge: String
    public let title: String
    public let htmlSource: String?
    public let wordBlocks: [OfficeWordBlock]
    public let slides: [OfficeSlide]
    public let sheets: [OfficeSheet]
    public let plainText: String

    public init(
        type: OfficeDocumentType,
        formatBadge: String,
        title: String,
        htmlSource: String? = nil,
        wordBlocks: [OfficeWordBlock] = [],
        slides: [OfficeSlide] = [],
        sheets: [OfficeSheet] = [],
        plainText: String
    ) {
        self.type = type
        self.formatBadge = formatBadge
        self.title = title
        self.htmlSource = htmlSource
        self.wordBlocks = wordBlocks
        self.slides = slides
        self.sheets = sheets
        self.plainText = plainText
    }
}

// MARK: - Pure Swift Spec-Compliant ZIP Writer (STORE + IEEE CRC-32 + UTF-8 Flag)

public struct MiniZipEntry: Sendable {
    public let path: String
    public let data: Data

    public init(path: String, data: Data) {
        self.path = path
        self.data = data
    }

    public init(path: String, utf8: String) {
        self.path = path
        self.data = Data(utf8.utf8)
    }
}

public enum MiniZipWriter {
    private static let crc32Table: [UInt32] = {
        (0..<256).map { i -> UInt32 in
            var c = UInt32(i)
            for _ in 0..<8 {
                c = (c & 1) != 0 ? (0xEDB88320 ^ (c >> 1)) : (c >> 1)
            }
            return c
        }
    }()

    public static func crc32(_ data: Data) -> UInt32 {
        var crc: UInt32 = 0xFFFF_FFFF
        for b in data {
            let idx = Int((crc ^ UInt32(b)) & 0xFF)
            crc = crc32Table[idx] ^ (crc >> 8)
        }
        return crc ^ 0xFFFF_FFFF
    }

    public static func buildArchive(entries: [MiniZipEntry]) -> Data {
        var output = Data()
        var centralDir = Data()
        var offsets: [UInt32] = []
        offsets.reserveCapacity(entries.count)

        let dosTime: UInt16 = 0
        let dosDate: UInt16 = 0x5821 // 2024-01-01
        let utf8Flag: UInt16 = 0x0800

        for entry in entries {
            let nameData = Data(entry.path.utf8)
            let crc = crc32(entry.data)
            let size = UInt32(entry.data.count)
            let localOffset = UInt32(output.count)
            offsets.append(localOffset)

            // Local file header
            appendLE32(&output, 0x0403_4B50)
            appendLE16(&output, 20) // version needed: 2.0
            appendLE16(&output, utf8Flag)
            appendLE16(&output, 0) // compression: STORE
            appendLE16(&output, dosTime)
            appendLE16(&output, dosDate)
            appendLE32(&output, crc)
            appendLE32(&output, size)
            appendLE32(&output, size)
            appendLE16(&output, UInt16(nameData.count))
            appendLE16(&output, 0) // extra length
            output.append(nameData)
            output.append(entry.data)

            // Central directory header
            appendLE32(&centralDir, 0x0201_4B50)
            appendLE16(&centralDir, 20) // version made by
            appendLE16(&centralDir, 20) // version needed
            appendLE16(&centralDir, utf8Flag)
            appendLE16(&centralDir, 0) // STORE
            appendLE16(&centralDir, dosTime)
            appendLE16(&centralDir, dosDate)
            appendLE32(&centralDir, crc)
            appendLE32(&centralDir, size)
            appendLE32(&centralDir, size)
            appendLE16(&centralDir, UInt16(nameData.count))
            appendLE16(&centralDir, 0) // extra
            appendLE16(&centralDir, 0) // comment
            appendLE16(&centralDir, 0) // disk start
            appendLE16(&centralDir, 0) // internal attrs
            appendLE32(&centralDir, 0) // external attrs
            appendLE32(&centralDir, localOffset)
            centralDir.append(nameData)
        }

        let cdOffset = UInt32(output.count)
        let cdSize = UInt32(centralDir.count)
        output.append(centralDir)

        // End of Central Directory (EOCD)
        appendLE32(&output, 0x0605_4B50)
        appendLE16(&output, 0) // disk number
        appendLE16(&output, 0) // disk with CD
        appendLE16(&output, UInt16(entries.count))
        appendLE16(&output, UInt16(entries.count))
        appendLE32(&output, cdSize)
        appendLE32(&output, cdOffset)
        appendLE16(&output, 0) // comment length
        return output
    }

    private static func appendLE16(_ data: inout Data, _ v: UInt16) {
        data.append(UInt8(v & 0xFF))
        data.append(UInt8((v >> 8) & 0xFF))
    }

    private static func appendLE32(_ data: inout Data, _ v: UInt32) {
        data.append(UInt8(v & 0xFF))
        data.append(UInt8((v >> 8) & 0xFF))
        data.append(UInt8((v >> 16) & 0xFF))
        data.append(UInt8((v >> 24) & 0xFF))
    }
}

// MARK: - Pure Swift ZIP Reader (STORE + DEFLATE via Apple Compression framework)

public enum MiniZipReader {
    public static func entryNames(from data: Data) -> [(name: String, size: Int64)] {
        var names: [(String, Int64)] = []
        let entries = readEntries(from: data, metadata: { names.append(($0, Int64($1))) })
        return entries.count == names.count ? names : []
    }

    public static func readEntries(from data: Data) -> [String: Data] {
        readEntries(from: data, metadata: nil)
    }

    private static func readEntries(from data: Data, metadata: ((String, Int) -> Void)?) -> [String: Data] {
        let bytes = data
        guard bytes.count >= 22 else { return [:] }

        var eocdOffset = -1
        let minStart = max(0, bytes.count - 65_557)
        for i in stride(from: bytes.count - 22, through: minStart, by: -1) {
            if bytes[i] == 0x50, bytes[i + 1] == 0x4B, bytes[i + 2] == 0x05, bytes[i + 3] == 0x06 {
                eocdOffset = i
                break
            }
        }
        guard eocdOffset >= 0 else { return [:] }

        func u16(_ pos: Int) -> Int {
            Int(bytes[pos]) | (Int(bytes[pos + 1]) << 8)
        }
        func u32(_ pos: Int) -> Int {
            Int(bytes[pos]) | (Int(bytes[pos + 1]) << 8) | (Int(bytes[pos + 2]) << 16) | (Int(bytes[pos + 3]) << 24)
        }

        let cdOffset = u32(eocdOffset + 16)
        let cdCount = u16(eocdOffset + 10)
        guard cdCount <= 2048, cdOffset + u32(eocdOffset + 12) <= eocdOffset else { return [:] }
        var remaining = 64 * 1024 * 1024

        var result: [String: Data] = [:]
        var pos = cdOffset
        var read = 0
        while read < cdCount, pos + 46 <= bytes.count {
            guard bytes[pos] == 0x50, bytes[pos + 1] == 0x4B, bytes[pos + 2] == 0x01, bytes[pos + 3] == 0x02 else { break }
            let method = u16(pos + 10)
            let compSize = u32(pos + 20)
            let uncompSize = u32(pos + 24)
            let nameLen = u16(pos + 28)
            let extraLen = u16(pos + 30)
            let commentLen = u16(pos + 32)
            let localOffset = u32(pos + 42)
            let nameStart = pos + 46
            let nameEnd = nameStart + nameLen
            guard nameEnd + extraLen + commentLen <= eocdOffset else { return [:] }
            let entryName = String(decoding: bytes[nameStart..<nameEnd], as: UTF8.self)
            pos = nameStart + nameLen + extraLen + commentLen
            read += 1

            guard !entryName.hasPrefix("/"), !entryName.contains("..") else { return [:] }
            if let metadata {
                metadata(entryName, uncompSize)
                result[entryName] = Data()
                continue
            }
            guard uncompSize <= remaining else { return [:] }
            remaining -= uncompSize
            guard !entryName.hasSuffix("/"), localOffset + 30 <= bytes.count,
                  bytes[localOffset] == 0x50, bytes[localOffset + 1] == 0x4B,
                  bytes[localOffset + 2] == 0x03, bytes[localOffset + 3] == 0x04 else { continue }
            let localNameLen = u16(localOffset + 26)
            let localExtraLen = u16(localOffset + 28)
            let dataStart = localOffset + 30 + localNameLen + localExtraLen
            let dataEnd = dataStart + compSize
            guard dataStart >= 0, dataEnd <= bytes.count, compSize >= 0 else { continue }

            guard compSize <= 64 * 1024 * 1024, method != 0 || compSize == uncompSize else { return [:] }
            let payload = Data(bytes[dataStart..<dataEnd])
            if method == 0 {
                result[entryName] = payload
            } else if method == 8 {
                if let inflated = inflateRawDeflate(payload, expectedSize: uncompSize), inflated.count == uncompSize {
                    result[entryName] = inflated
                }
            }
        }
        return result
    }

    private static func inflateRawDeflate(_ compressed: Data, expectedSize: Int) -> Data? {
        #if canImport(Compression)
        let cap = min(max(expectedSize + 256, compressed.count * 4, 4096), 24 * 1024 * 1024)
        var dst = Data(count: cap)
        let decodedCount = dst.withUnsafeMutableBytes { dstBuf in
            compressed.withUnsafeBytes { srcBuf in
                guard let dstPtr = dstBuf.bindMemory(to: UInt8.self).baseAddress,
                      let srcPtr = srcBuf.bindMemory(to: UInt8.self).baseAddress else { return 0 }
                return compression_decode_buffer(dstPtr, cap, srcPtr, compressed.count, nil, COMPRESSION_ZLIB)
            }
        }
        guard decodedCount > 0 else { return nil }
        dst.count = decodedCount
        return dst
        #else
        return nil
        #endif
    }
}

// MARK: - OOXML Document Generator (.docx, .pptx, .xlsx)

public enum OfficeDocumentGenerator {

    // MARK: XML Escaping & Column Letter Helpers

    public static func xmlEscape(_ raw: String) -> String {
        var out = ""
        out.reserveCapacity(raw.count + 16)
        for scalar in raw.unicodeScalars {
            // Strip illegal XML 1.0 control characters (keep tab, LF, CR)
            if scalar.value < 0x20 && scalar.value != 0x09 && scalar.value != 0x0A && scalar.value != 0x0D {
                continue
            }
            switch scalar {
            case "&": out.append("&amp;")
            case "<": out.append("&lt;")
            case ">": out.append("&gt;")
            case "\"": out.append("&quot;")
            case "'": out.append("&apos;")
            default: out.unicodeScalars.append(scalar)
            }
        }
        return out
    }

    public static func excelColumnLetter(_ zeroBasedIndex: Int) -> String {
        var n = max(0, zeroBasedIndex) + 1
        var chars: [Character] = []
        while n > 0 {
            let rem = (n - 1) % 26
            chars.append(Character(UnicodeScalar(65 + rem)!))
            n = (n - 1) / 26
        }
        return String(chars.reversed())
    }

    public static func sanitizeFileName(_ raw: String, expectedExt: String) -> String {
        var name = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        if name.isEmpty { name = "document" }
        // Keep nested directory path segments safe, sanitize basename characters
        let invalid = CharacterSet(charactersIn: ":*?\"<>|\\")
        name = name.components(separatedBy: invalid).joined(separator: "_")
        let lower = name.lowercased()
        let extWithDot = expectedExt.hasPrefix(".") ? expectedExt.lowercased() : ".\(expectedExt.lowercased())"
        if !lower.hasSuffix(extWithDot) {
            // Replace legacy ext like .doc -> .docx, .ppt -> .pptx, .xls -> .xlsx
            let legacyExts = [".doc", ".ppt", ".xls", ".md", ".txt", ".csv"]
            for legacy in legacyExts where lower.hasSuffix(legacy) {
                name = String(name.dropLast(legacy.count))
                break
            }
            name += extWithDot
        }
        return name
    }

    // MARK: 1. Word (.docx) Generator

    public struct WordSectionSpec: Sendable {
        public let heading: String?
        public let level: Int
        public let paragraphs: [String]
        public let bullets: [String]
        public let tableHeaders: [String]
        public let tableRows: [[String]]

        public init(
            heading: String? = nil,
            level: Int = 1,
            paragraphs: [String] = [],
            bullets: [String] = [],
            tableHeaders: [String] = [],
            tableRows: [[String]] = []
        ) {
            self.heading = heading
            self.level = level
            self.paragraphs = paragraphs
            self.bullets = bullets
            self.tableHeaders = tableHeaders
            self.tableRows = tableRows
        }
    }

    public static func generateDocx(
        title: String? = nil,
        subtitle: String? = nil,
        markdown: String? = nil,
        sections: [WordSectionSpec] = []
    ) -> Data {
        var bodyXML = ""

        if let title = title?.trimmingCharacters(in: .whitespacesAndNewlines), !title.isEmpty {
            bodyXML += docxParagraph(text: title, style: "Title")
        }
        if let subtitle = subtitle?.trimmingCharacters(in: .whitespacesAndNewlines), !subtitle.isEmpty {
            bodyXML += docxParagraph(text: subtitle, style: "Subtitle")
        }

        if let md = markdown?.trimmingCharacters(in: .whitespacesAndNewlines), !md.isEmpty {
            bodyXML += markdownToDocxBody(md)
        }

        for sec in sections {
            if let heading = sec.heading?.trimmingCharacters(in: .whitespacesAndNewlines), !heading.isEmpty {
                let hStyle = sec.level <= 1 ? "Heading1" : (sec.level == 2 ? "Heading2" : "Heading3")
                bodyXML += docxParagraph(text: heading, style: hStyle)
            }
            for p in sec.paragraphs where !p.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                bodyXML += docxFormattedParagraph(p, style: nil)
            }
            for b in sec.bullets where !b.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                bodyXML += docxBulletParagraph(b)
            }
            if !sec.tableHeaders.isEmpty || !sec.tableRows.isEmpty {
                var allRows: [[String]] = []
                if !sec.tableHeaders.isEmpty { allRows.append(sec.tableHeaders) }
                allRows.append(contentsOf: sec.tableRows)
                bodyXML += docxTable(rows: allRows, hasHeader: !sec.tableHeaders.isEmpty)
            }
        }

        if bodyXML.isEmpty {
            bodyXML = docxParagraph(text: title ?? "文档", style: "Title")
        }

        let contentTypes = """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
          <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
          <Default Extension="xml" ContentType="application/xml"/>
          <Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>
          <Override PartName="/word/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml"/>
        </Types>
        """

        let rootRels = """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
          <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/>
        </Relationships>
        """

        let docRels = """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
          <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>
        </Relationships>
        """

        let stylesXML = """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <w:styles xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
          <w:docDefaults>
            <w:rPrDefault>
              <w:rPr>
                <w:rFonts w:ascii="Calibri" w:hAnsi="Calibri" w:eastAsia="PingFang SC" w:cs="Calibri"/>
                <w:sz w:val="22"/>
                <w:szCs w:val="22"/>
                <w:color w:val="1F2937"/>
              </w:rPr>
            </w:rPrDefault>
            <w:pPrDefault>
              <w:pPr>
                <w:spacing w:after="140" w:line="320" w:lineRule="auto"/>
              </w:pPr>
            </w:pPrDefault>
          </w:docDefaults>
          <w:style w:type="paragraph" w:default="1" w:styleId="Normal">
            <w:name w:val="Normal"/>
          </w:style>
          <w:style w:type="paragraph" w:styleId="Title">
            <w:name w:val="Title"/>
            <w:pPr><w:spacing w:before="60" w:after="180"/></w:pPr>
            <w:rPr><w:b/><w:sz w:val="44"/><w:color w:val="0F172A"/></w:rPr>
          </w:style>
          <w:style w:type="paragraph" w:styleId="Subtitle">
            <w:name w:val="Subtitle"/>
            <w:pPr><w:spacing w:after="240"/></w:pPr>
            <w:rPr><w:sz w:val="24"/><w:color w:val="64748B"/></w:rPr>
          </w:style>
          <w:style w:type="paragraph" w:styleId="Heading1">
            <w:name w:val="heading 1"/>
            <w:pPr><w:spacing w:before="280" w:after="120"/><w:keepNext/></w:pPr>
            <w:rPr><w:b/><w:sz w:val="32"/><w:color w:val="1E3A8A"/></w:rPr>
          </w:style>
          <w:style w:type="paragraph" w:styleId="Heading2">
            <w:name w:val="heading 2"/>
            <w:pPr><w:spacing w:before="220" w:after="100"/><w:keepNext/></w:pPr>
            <w:rPr><w:b/><w:sz w:val="26"/><w:color w:val="2563EB"/></w:rPr>
          </w:style>
          <w:style w:type="paragraph" w:styleId="Heading3">
            <w:name w:val="heading 3"/>
            <w:pPr><w:spacing w:before="160" w:after="80"/><w:keepNext/></w:pPr>
            <w:rPr><w:b/><w:sz w:val="23"/><w:color w:val="334155"/></w:rPr>
          </w:style>
        </w:styles>
        """

        let documentXML = """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
          <w:body>
            \(bodyXML)
            <w:sectPr>
              <w:pgSz w:w="11906" w:h="16838"/>
              <w:pgMar w:top="1440" w:right="1440" w:bottom="1440" w:left="1440" w:header="708" w:footer="708" w:gutter="0"/>
            </w:sectPr>
          </w:body>
        </w:document>
        """

        return MiniZipWriter.buildArchive(entries: [
            MiniZipEntry(path: "[Content_Types].xml", utf8: contentTypes),
            MiniZipEntry(path: "_rels/.rels", utf8: rootRels),
            MiniZipEntry(path: "word/_rels/document.xml.rels", utf8: docRels),
            MiniZipEntry(path: "word/styles.xml", utf8: stylesXML),
            MiniZipEntry(path: "word/document.xml", utf8: documentXML),
        ])
    }

    private static func docxParagraph(text: String, style: String?) -> String {
        let pPr = style.map { "<w:pPr><w:pStyle w:val=\"\($0)\"/></w:pPr>" } ?? ""
        return "<w:p>\(pPr)<w:r><w:t xml:space=\"preserve\">\(xmlEscape(text))</w:t></w:r></w:p>\n"
    }

    private static func docxBulletParagraph(_ text: String) -> String {
        let runs = docxInlineRuns(text)
        return """
        <w:p><w:pPr><w:ind w:left="420" w:hanging="220"/><w:spacing w:after="80" w:line="300" w:lineRule="auto"/></w:pPr><w:r><w:rPr><w:color w:val="2563EB"/><w:b/></w:rPr><w:t xml:space="preserve">• </w:t></w:r>\(runs)</w:p>\n
        """
    }

    private static func docxFormattedParagraph(_ text: String, style: String?, quote: Bool = false) -> String {
        var pPrInner = ""
        if let style { pPrInner += "<w:pStyle w:val=\"\(style)\"/>" }
        if quote {
            pPrInner += "<w:ind w:left=\"360\"/><w:pBdr><w:left w:val=\"single\" w:sz=\"18\" w:space=\"12\" w:color=\"3B82F6\"/></w:pBdr><w:shd w:val=\"clear\" w:color=\"auto\" w:fill=\"F1F5F9\"/>"
        }
        let pPr = pPrInner.isEmpty ? "" : "<w:pPr>\(pPrInner)</w:pPr>"
        return "<w:p>\(pPr)\(docxInlineRuns(text))</w:p>\n"
    }

    private static func docxInlineRuns(_ text: String) -> String {
        // Parse **bold**, `code`, and plain runs cleanly
        var xml = ""
        let pattern = #"(\*\*[^*]+\*\*|`[^`]+`|\*[^*]+\*)"#
        guard let regex = try? NSRegularExpression(pattern: pattern) else {
            return "<w:r><w:t xml:space=\"preserve\">\(xmlEscape(text))</w:t></w:r>"
        }
        let ns = text as NSString
        let matches = regex.matches(in: text, range: NSRange(location: 0, length: ns.length))
        var cursor = 0
        for m in matches {
            if m.range.location > cursor {
                let plain = ns.substring(with: NSRange(location: cursor, length: m.range.location - cursor))
                xml += "<w:r><w:t xml:space=\"preserve\">\(xmlEscape(plain))</w:t></w:r>"
            }
            let tok = ns.substring(with: m.range)
            if tok.hasPrefix("**") && tok.hasSuffix("**") && tok.count > 4 {
                let inner = String(tok.dropFirst(2).dropLast(2))
                xml += "<w:r><w:rPr><w:b/></w:rPr><w:t xml:space=\"preserve\">\(xmlEscape(inner))</w:t></w:r>"
            } else if tok.hasPrefix("`") && tok.hasSuffix("`") && tok.count > 2 {
                let inner = String(tok.dropFirst().dropLast())
                xml += "<w:r><w:rPr><w:rFonts w:ascii=\"Menlo\" w:hAnsi=\"Menlo\"/><w:shd w:val=\"clear\" w:color=\"auto\" w:fill=\"EEF2F7\"/><w:color w:val=\"0F172A\"/></w:rPr><w:t xml:space=\"preserve\">\(xmlEscape(inner))</w:t></w:r>"
            } else if tok.hasPrefix("*") && tok.hasSuffix("*") && tok.count > 2 {
                let inner = String(tok.dropFirst().dropLast())
                xml += "<w:r><w:rPr><w:i/></w:rPr><w:t xml:space=\"preserve\">\(xmlEscape(inner))</w:t></w:r>"
            } else {
                xml += "<w:r><w:t xml:space=\"preserve\">\(xmlEscape(tok))</w:t></w:r>"
            }
            cursor = m.range.location + m.range.length
        }
        if cursor < ns.length {
            let tail = ns.substring(from: cursor)
            xml += "<w:r><w:t xml:space=\"preserve\">\(xmlEscape(tail))</w:t></w:r>"
        }
        return xml
    }

    private static func docxTable(rows: [[String]], hasHeader: Bool) -> String {
        guard !rows.isEmpty else { return "" }
        let maxCols = max(1, rows.map(\.count).max() ?? 1)
        let colWidth = max(1200, 9026 / maxCols)
        var grid = "<w:tblGrid>"
        for _ in 0..<maxCols { grid += "<w:gridCol w:w=\"\(colWidth)\"/>" }
        grid += "</w:tblGrid>"

        var rowsXML = ""
        for (rIdx, row) in rows.enumerated() {
            let isHeader = hasHeader && rIdx == 0
            let fill = isHeader ? "1D4ED8" : (rIdx % 2 == 0 ? "F8FAFC" : "FFFFFF")
            var cellsXML = ""
            for cIdx in 0..<maxCols {
                let val = cIdx < row.count ? row[cIdx] : ""
                let textRun: String
                if isHeader {
                    textRun = "<w:r><w:rPr><w:b/><w:color w:val=\"FFFFFF\"/><w:sz w:val=\"20\"/></w:rPr><w:t xml:space=\"preserve\">\(xmlEscape(val))</w:t></w:r>"
                } else {
                    textRun = "<w:r><w:rPr><w:sz w:val=\"20\"/></w:rPr><w:t xml:space=\"preserve\">\(xmlEscape(val))</w:t></w:r>"
                }
                cellsXML += """
                <w:tc><w:tcPr><w:tcW w:w="\(colWidth)" w:type="dxa"/><w:shd w:val="clear" w:color="auto" w:fill="\(fill)"/><w:tcMar><w:top w:w="90" w:type="dxa"/><w:bottom w:w="90" w:type="dxa"/><w:left w:w="120" w:type="dxa"/><w:right w:w="120" w:type="dxa"/></w:tcMar></w:tcPr><w:p><w:pPr><w:spacing w:after="0" w:line="260" w:lineRule="auto"/></w:pPr>\(textRun)</w:p></w:tc>
                """
            }
            let trPr = isHeader ? "<w:trPr><w:tblHeader/></w:trPr>" : ""
            rowsXML += "<w:tr>\(trPr)\(cellsXML)</w:tr>\n"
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
          \(grid)
          \(rowsXML)
        </w:tbl>
        <w:p><w:pPr><w:spacing w:after="100"/></w:pPr></w:p>\n
        """
    }

    private static func markdownToDocxBody(_ markdown: String) -> String {
        let lines = markdown.replacingOccurrences(of: "\r\n", with: "\n").components(separatedBy: "\n")
        var xml = ""
        var i = 0
        while i < lines.count {
            let trimmed = lines[i].trimmingCharacters(in: .whitespaces)
            if trimmed.isEmpty {
                i += 1
                continue
            }
            // Fenced code block
            if trimmed.hasPrefix("```") {
                var codeLines: [String] = []
                i += 1
                while i < lines.count && !lines[i].trimmingCharacters(in: .whitespaces).hasPrefix("```") {
                    codeLines.append(lines[i])
                    i += 1
                }
                i += 1
                let codeText = codeLines.map { xmlEscape($0) }.joined(separator: "</w:t><w:br/><w:t xml:space=\"preserve\">")
                xml += """
                <w:p><w:pPr><w:shd w:val="clear" w:color="auto" w:fill="F1F5F9"/><w:ind w:left="200" w:right="200"/><w:spacing w:before="80" w:after="120"/></w:pPr><w:r><w:rPr><w:rFonts w:ascii="Menlo" w:hAnsi="Menlo"/><w:sz w:val="18"/><w:color w:val="0F172A"/></w:rPr><w:t xml:space="preserve">\(codeText)</w:t></w:r></w:p>\n
                """
                continue
            }
            // Markdown pipe table
            if trimmed.contains("|"), i + 1 < lines.count, isMarkdownTableSeparator(lines[i + 1]) {
                var tableRows: [[String]] = [parsePipeRow(trimmed)]
                i += 2
                while i < lines.count {
                    let rowLine = lines[i].trimmingCharacters(in: .whitespaces)
                    if rowLine.isEmpty || !rowLine.contains("|") { break }
                    tableRows.append(parsePipeRow(rowLine))
                    i += 1
                }
                xml += docxTable(rows: tableRows, hasHeader: true)
                continue
            }
            // Headings
            if trimmed.hasPrefix("### ") {
                xml += docxParagraph(text: String(trimmed.dropFirst(4)), style: "Heading3")
            } else if trimmed.hasPrefix("## ") {
                xml += docxParagraph(text: String(trimmed.dropFirst(3)), style: "Heading2")
            } else if trimmed.hasPrefix("# ") {
                xml += docxParagraph(text: String(trimmed.dropFirst(2)), style: "Heading1")
            } else if trimmed == "---" || trimmed == "***" || trimmed == "___" {
                xml += "<w:p><w:pPr><w:pBdr><w:bottom w:val=\"single\" w:sz=\"6\" w:space=\"4\" w:color=\"CBD5E1\"/></w:pBdr></w:pPr></w:p>\n"
            } else if trimmed.hasPrefix("- ") || trimmed.hasPrefix("* ") || trimmed.hasPrefix("• ") {
                xml += docxBulletParagraph(String(trimmed.dropFirst(2)))
            } else if let numRange = trimmed.range(of: #"^\d+[\.\)、]\s+"#, options: .regularExpression) {
                let prefix = String(trimmed[numRange]).trimmingCharacters(in: .whitespaces)
                let body = String(trimmed[numRange.upperBound...])
                xml += """
                <w:p><w:pPr><w:ind w:left="420" w:hanging="240"/><w:spacing w:after="80"/></w:pPr><w:r><w:rPr><w:b/><w:color w:val="1D4ED8"/></w:rPr><w:t xml:space="preserve">\(xmlEscape(prefix)) </w:t></w:r>\(docxInlineRuns(body))</w:p>\n
                """
            } else if trimmed.hasPrefix("> ") {
                xml += docxFormattedParagraph(String(trimmed.dropFirst(2)), style: nil, quote: true)
            } else {
                xml += docxFormattedParagraph(trimmed, style: nil)
            }
            i += 1
        }
        return xml
    }

    private static func isMarkdownTableSeparator(_ line: String) -> Bool {
        let t = line.trimmingCharacters(in: .whitespaces)
        guard t.contains("-") && t.contains("|") else { return false }
        let allowed = CharacterSet(charactersIn: "|-: \t")
        return t.unicodeScalars.allSatisfy { allowed.contains($0) }
    }

    private static func parsePipeRow(_ line: String) -> [String] {
        var s = line.trimmingCharacters(in: .whitespaces)
        if s.hasPrefix("|") { s = String(s.dropFirst()) }
        if s.hasSuffix("|") { s = String(s.dropLast()) }
        return s.components(separatedBy: "|").map { $0.trimmingCharacters(in: .whitespaces) }
    }

    // MARK: 2. PowerPoint (.pptx) Generator (16:9 Widescreen)

    public struct SlideSpec: Sendable {
        public let title: String
        public let subtitle: String?
        public let bullets: [String]
        public let notes: String?

        public init(title: String, subtitle: String? = nil, bullets: [String] = [], notes: String? = nil) {
            self.title = title
            self.subtitle = subtitle
            self.bullets = bullets
            self.notes = notes
        }
    }

    public static func generatePptx(
        title: String? = nil,
        subtitle: String? = nil,
        slides rawSlides: [SlideSpec] = [],
        markdown: String? = nil
    ) -> Data {
        var slides = rawSlides
        if slides.isEmpty, let md = markdown?.trimmingCharacters(in: .whitespacesAndNewlines), !md.isEmpty {
            slides = slidesFromMarkdown(md, defaultTitle: title)
        }
        if slides.isEmpty {
            slides = [SlideSpec(title: title ?? "演示文稿", subtitle: subtitle, bullets: [])]
        } else if let t = title?.trimmingCharacters(in: .whitespacesAndNewlines), !t.isEmpty,
                  slides.first?.title != t && slides.count > 1 && !(slides.first?.bullets.isEmpty ?? true) {
            slides.insert(SlideSpec(title: t, subtitle: subtitle, bullets: []), at: 0)
        }

        var entries: [MiniZipEntry] = []
        var contentTypeOverrides = """
          <Override PartName="/ppt/presentation.xml" ContentType="application/vnd.openxmlformats-officedocument.presentationml.presentation.main+xml"/>
          <Override PartName="/ppt/slideMasters/slideMaster1.xml" ContentType="application/vnd.openxmlformats-officedocument.presentationml.slideMaster+xml"/>
          <Override PartName="/ppt/slideLayouts/slideLayout1.xml" ContentType="application/vnd.openxmlformats-officedocument.presentationml.slideLayout+xml"/>
          <Override PartName="/ppt/theme/theme1.xml" ContentType="application/vnd.openxmlformats-officedocument.theme+xml"/>
        """
        var presRels = """
          <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideMaster" Target="slideMasters/slideMaster1.xml"/>
        """
        var sldIdList = ""

        let hasNotes = slides.contains { $0.notes?.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty == false }
        if hasNotes {
            contentTypeOverrides += #"<Override PartName="/ppt/notesMasters/notesMaster1.xml" ContentType="application/vnd.openxmlformats-officedocument.presentationml.notesMaster+xml"/>"#
            presRels += #"<Relationship Id="rIdNotes" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/notesMaster" Target="notesMasters/notesMaster1.xml"/>"#
            entries.append(MiniZipEntry(path: "ppt/notesMasters/notesMaster1.xml", utf8: """
            <p:notesMaster xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main">
              <p:cSld><p:spTree><p:nvGrpSpPr><p:cNvPr id="1" name=""/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr><p:grpSpPr/></p:spTree></p:cSld>
              <p:clrMap bg1="lt1" tx1="dk1" bg2="lt2" tx2="dk2" accent1="accent1" accent2="accent2" accent3="accent3" accent4="accent4" accent5="accent5" accent6="accent6" hlink="hlink" folHlink="folHlink"/>
            </p:notesMaster>
            """))
            entries.append(MiniZipEntry(path: "ppt/notesMasters/_rels/notesMaster1.xml.rels", utf8: """
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/theme" Target="../theme/theme1.xml"/>
            </Relationships>
            """))
        }
        let notesList = hasNotes ? #"<p:notesMasterIdLst><p:notesMasterId r:id="rIdNotes"/></p:notesMasterIdLst>"# : ""
        for (idx, slide) in slides.enumerated() {
            let slideNum = idx + 1
            let rId = "rId\(slideNum + 1)"
            let sldId = 256 + idx
            contentTypeOverrides += "\n  <Override PartName=\"/ppt/slides/slide\(slideNum).xml\" ContentType=\"application/vnd.openxmlformats-officedocument.presentationml.slide+xml\"/>"
            presRels += "\n  <Relationship Id=\"\(rId)\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/slide\" Target=\"slides/slide\(slideNum).xml\"/>"
            sldIdList += "\n    <p:sldId id=\"\(sldId)\" r:id=\"\(rId)\"/>"

            let isCover = (idx == 0 && slide.bullets.isEmpty)
            let slideXML = buildPptxSlideXML(slide: slide, index: slideNum, total: slides.count, isCover: isCover)
            entries.append(MiniZipEntry(path: "ppt/slides/slide\(slideNum).xml", utf8: slideXML))

            var slideRelXML = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideLayout" Target="../slideLayouts/slideLayout1.xml"/>
            """
            if let notes = slide.notes?.trimmingCharacters(in: .whitespacesAndNewlines), !notes.isEmpty {
                contentTypeOverrides += "\n  <Override PartName=\"/ppt/notesSlides/notesSlide\(slideNum).xml\" ContentType=\"application/vnd.openxmlformats-officedocument.presentationml.notesSlide+xml\"/>"
                slideRelXML += "\n  <Relationship Id=\"rId2\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/notesSlide\" Target=\"../notesSlides/notesSlide\(slideNum).xml\"/>"
                entries.append(MiniZipEntry(path: "ppt/notesSlides/notesSlide\(slideNum).xml", utf8: buildPptxNotesXML(notes: notes)))
                let notesRels = """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slide" Target="../slides/slide\(slideNum).xml"/>
                  <Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/notesMaster" Target="../notesMasters/notesMaster1.xml"/>
                </Relationships>
                """
                entries.append(MiniZipEntry(path: "ppt/notesSlides/_rels/notesSlide\(slideNum).xml.rels", utf8: notesRels))
            }
            slideRelXML += "\n</Relationships>"
            entries.append(MiniZipEntry(path: "ppt/slides/_rels/slide\(slideNum).xml.rels", utf8: slideRelXML))
        }

        let contentTypes = """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
          <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
          <Default Extension="xml" ContentType="application/xml"/>
        \(contentTypeOverrides)
        </Types>
        """

        let rootRels = """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
          <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="ppt/presentation.xml"/>
        </Relationships>
        """

        let presentationXML = """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <p:presentation xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships" xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main">
          <p:sldMasterIdLst><p:sldMasterId id="2147483648" r:id="rId1"/></p:sldMasterIdLst>\(notesList)
          <p:sldIdLst>\(sldIdList)
          </p:sldIdLst>
          <p:sldSz cx="12192000" cy="6858000"/>
          <p:notesSz cx="6858000" cy="9144000"/>
        </p:presentation>
        """

        let presentationRelsXML = """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
        \(presRels)
        </Relationships>
        """

        let slideMasterXML = """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <p:sldMaster xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships" xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main">
          <p:cSld><p:bg><p:bgPr><a:solidFill><a:srgbClr val="FFFFFF"/></a:solidFill><a:effectLst/></p:bgPr></p:bg><p:spTree><p:nvGrpSpPr><p:cNvPr id="1" name=""/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr><p:grpSpPr/></p:spTree></p:cSld>
          <p:clrMap bg1="lt1" tx1="dk1" bg2="lt2" tx2="dk2" accent1="accent1" accent2="accent2" accent3="accent3" accent4="accent4" accent5="accent5" accent6="accent6" hlink="hlink" folHlink="folHlink"/>
          <p:sldLayoutIdLst><p:sldLayoutId id="2147483649" r:id="rId1"/></p:sldLayoutIdLst>
        </p:sldMaster>
        """

        let slideMasterRels = """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
          <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideLayout" Target="../slideLayouts/slideLayout1.xml"/>
          <Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/theme" Target="../theme/theme1.xml"/>
        </Relationships>
        """

        let slideLayoutXML = """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <p:sldLayout xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships" xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main" type="blank">
          <p:cSld name="Blank"><p:spTree><p:nvGrpSpPr><p:cNvPr id="1" name=""/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr><p:grpSpPr/></p:spTree></p:cSld>
        </p:sldLayout>
        """

        let slideLayoutRels = """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
          <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideMaster" Target="../slideMasters/slideMaster1.xml"/>
        </Relationships>
        """

        let themeXML = """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <a:theme xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" name="DSHarness Theme">
          <a:themeElements>
            <a:clrScheme name="DSHarness">
              <a:dk1><a:srgbClr val="0F172A"/></a:dk1>
              <a:lt1><a:srgbClr val="FFFFFF"/></a:lt1>
              <a:dk2><a:srgbClr val="1E3A8A"/></a:dk2>
              <a:lt2><a:srgbClr val="F1F5F9"/></a:lt2>
              <a:accent1><a:srgbClr val="2563EB"/></a:accent1>
              <a:accent2><a:srgbClr val="0EA5E9"/></a:accent2>
              <a:accent3><a:srgbClr val="6366F1"/></a:accent3>
              <a:accent4><a:srgbClr val="10B981"/></a:accent4>
              <a:accent5><a:srgbClr val="F59E0B"/></a:accent5>
              <a:accent6><a:srgbClr val="EC4899"/></a:accent6>
              <a:hlink><a:srgbClr val="2563EB"/></a:hlink>
              <a:folHlink><a:srgbClr val="6366F1"/></a:folHlink>
            </a:clrScheme>
            <a:fontScheme name="DSHarnessFonts">
              <a:majorFont><a:latin typeface="Calibri"/><a:ea typeface="PingFang SC"/><a:cs typeface="Calibri"/></a:majorFont>
              <a:minorFont><a:latin typeface="Calibri"/><a:ea typeface="PingFang SC"/><a:cs typeface="Calibri"/></a:minorFont>
            </a:fontScheme>
            <a:fmtScheme name="DSHarnessFmt">
              <a:fillStyleLst><a:solidFill><a:schemeClr val="phClr"/></a:solidFill><a:solidFill><a:schemeClr val="phClr"/></a:solidFill><a:solidFill><a:schemeClr val="phClr"/></a:solidFill></a:fillStyleLst>
              <a:lnStyleLst><a:ln w="9525"><a:solidFill><a:schemeClr val="phClr"/></a:solidFill></a:ln><a:ln w="19050"><a:solidFill><a:schemeClr val="phClr"/></a:solidFill></a:ln><a:ln w="28575"><a:solidFill><a:schemeClr val="phClr"/></a:solidFill></a:ln></a:lnStyleLst>
              <a:effectStyleLst><a:effectStyle><a:effectLst/></a:effectStyle><a:effectStyle><a:effectLst/></a:effectStyle><a:effectStyle><a:effectLst/></a:effectStyle></a:effectStyleLst>
              <a:bgFillStyleLst><a:solidFill><a:schemeClr val="phClr"/></a:solidFill><a:solidFill><a:schemeClr val="phClr"/></a:solidFill><a:solidFill><a:schemeClr val="phClr"/></a:solidFill></a:bgFillStyleLst>
            </a:fmtScheme>
          </a:themeElements>
        </a:theme>
        """

        let fixedEntries = [
            MiniZipEntry(path: "[Content_Types].xml", utf8: contentTypes),
            MiniZipEntry(path: "_rels/.rels", utf8: rootRels),
            MiniZipEntry(path: "ppt/presentation.xml", utf8: presentationXML),
            MiniZipEntry(path: "ppt/_rels/presentation.xml.rels", utf8: presentationRelsXML),
            MiniZipEntry(path: "ppt/slideMasters/slideMaster1.xml", utf8: slideMasterXML),
            MiniZipEntry(path: "ppt/slideMasters/_rels/slideMaster1.xml.rels", utf8: slideMasterRels),
            MiniZipEntry(path: "ppt/slideLayouts/slideLayout1.xml", utf8: slideLayoutXML),
            MiniZipEntry(path: "ppt/slideLayouts/_rels/slideLayout1.xml.rels", utf8: slideLayoutRels),
            MiniZipEntry(path: "ppt/theme/theme1.xml", utf8: themeXML),
        ]
        return MiniZipWriter.buildArchive(entries: fixedEntries + entries)
    }

    private static func buildPptxSlideXML(slide: SlideSpec, index: Int, total: Int, isCover: Bool) -> String {
        let bgHex = isCover ? "0F172A" : "FFFFFF"
        let accentBar = isCover
            ? pptxRectShape(id: 2, x: 0, y: 0, cx: 12192000, cy: 180000, fillHex: "38BDF8")
            : pptxRectShape(id: 2, x: 0, y: 0, cx: 12192000, cy: 140000, fillHex: "2563EB")

        if isCover {
            let titleShape = pptxTextBox(
                id: 3, x: 914400, y: 2050000, cx: 10363200, cy: 1600000,
                paragraphs: [(text: slide.title, fontSizePt: 40, bold: true, colorHex: "FFFFFF", spaceAfterPt: 12)]
            )
            let subShape = slide.subtitle.map { sub in
                pptxTextBox(
                    id: 4, x: 914400, y: 3750000, cx: 10363200, cy: 1000000,
                    paragraphs: [(text: sub, fontSizePt: 20, bold: false, colorHex: "94A3B8", spaceAfterPt: 0)]
                )
            } ?? ""
            return """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <p:sld xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships" xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main">
              <p:cSld>
                <p:bg><p:bgPr><a:solidFill><a:srgbClr val="\(bgHex)"/></a:solidFill><a:effectLst/></p:bgPr></p:bg>
                <p:spTree>
                  <p:nvGrpSpPr><p:cNvPr id="1" name=""/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr>
                  <p:grpSpPr/>
                  \(accentBar)
                  \(titleShape)
                  \(subShape)
                </p:spTree>
              </p:cSld>
            </p:sld>
            """
        }

        let titleShape = pptxTextBox(
            id: 3, x: 762000, y: 420000, cx: 10668000, cy: 900000,
            paragraphs: [(text: slide.title, fontSizePt: 28, bold: true, colorHex: "0F172A", spaceAfterPt: 6)]
        )
        var bodyParas: [(text: String, fontSizePt: Int, bold: Bool, colorHex: String, spaceAfterPt: Int)] = []
        if let sub = slide.subtitle?.trimmingCharacters(in: .whitespacesAndNewlines), !sub.isEmpty {
            bodyParas.append((text: sub, fontSizePt: 16, bold: false, colorHex: "475569", spaceAfterPt: 14))
        }
        let bulletFont = slide.bullets.count > 6 ? 16 : 20
        for b in slide.bullets {
            bodyParas.append((text: "• \(b)", fontSizePt: bulletFont, bold: false, colorHex: "1E293B", spaceAfterPt: 12))
        }
        let bodyShape = bodyParas.isEmpty ? "" : pptxTextBox(
            id: 4, x: 762000, y: 1480000, cx: 10668000, cy: 4600000,
            paragraphs: bodyParas
        )
        let footerShape = pptxTextBox(
            id: 5, x: 10200000, y: 6280000, cx: 1400000, cy: 360000,
            paragraphs: [(text: "\(index) / \(total)", fontSizePt: 12, bold: false, colorHex: "94A3B8", spaceAfterPt: 0)]
        )
        return """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <p:sld xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships" xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main">
          <p:cSld>
            <p:bg><p:bgPr><a:solidFill><a:srgbClr val="\(bgHex)"/></a:solidFill><a:effectLst/></p:bgPr></p:bg>
            <p:spTree>
              <p:nvGrpSpPr><p:cNvPr id="1" name=""/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr>
              <p:grpSpPr/>
              \(accentBar)
              \(titleShape)
              \(bodyShape)
              \(footerShape)
            </p:spTree>
          </p:cSld>
        </p:sld>
        """
    }

    private static func pptxRectShape(id: Int, x: Int, y: Int, cx: Int, cy: Int, fillHex: String) -> String {
        """
        <p:sp>
          <p:nvSpPr><p:cNvPr id="\(id)" name="Bar\(id)"/><p:cNvSpPr/><p:nvPr/></p:nvSpPr>
          <p:spPr>
            <a:xfrm><a:off x="\(x)" y="\(y)"/><a:ext cx="\(cx)" cy="\(cy)"/></a:xfrm>
            <a:prstGeom prst="rect"><a:avLst/></a:prstGeom>
            <a:solidFill><a:srgbClr val="\(fillHex)"/></a:solidFill>
            <a:ln><a:noFill/></a:ln>
          </p:spPr>
        </p:sp>
        """
    }

    private static func pptxTextBox(
        id: Int, x: Int, y: Int, cx: Int, cy: Int,
        paragraphs: [(text: String, fontSizePt: Int, bold: Bool, colorHex: String, spaceAfterPt: Int)]
    ) -> String {
        var parasXML = ""
        for p in paragraphs {
            let sz = p.fontSizePt * 100
            let bAttr = p.bold ? " b=\"1\"" : ""
            let spc = p.spaceAfterPt > 0 ? "<a:pPr><a:spcAft><a:spcPts val=\"\(p.spaceAfterPt * 100)\"/></a:spcAft></a:pPr>" : ""
            for line in p.text.components(separatedBy: "\n") {
                parasXML += """
                <a:p>\(spc)<a:r><a:rPr lang="zh-CN" sz="\(sz)"\(bAttr)><a:solidFill><a:srgbClr val="\(p.colorHex)"/></a:solidFill><a:latin typeface="Calibri"/><a:ea typeface="PingFang SC"/></a:rPr><a:t>\(xmlEscape(line))</a:t></a:r></a:p>
                """
            }
        }
        return """
        <p:sp>
          <p:nvSpPr><p:cNvPr id="\(id)" name="TextBox\(id)"/><p:cNvSpPr txBox="1"/><p:nvPr/></p:nvSpPr>
          <p:spPr>
            <a:xfrm><a:off x="\(x)" y="\(y)"/><a:ext cx="\(cx)" cy="\(cy)"/></a:xfrm>
            <a:prstGeom prst="rect"><a:avLst/></a:prstGeom>
            <a:noFill/>
          </p:spPr>
          <p:txBody>
            <a:bodyPr wrap="square" lIns="91440" tIns="45720" rIns="91440" bIns="45720"><a:normAutofit/></a:bodyPr>
            <a:lstStyle/>
            \(parasXML)
          </p:txBody>
        </p:sp>
        """
    }

    private static func buildPptxNotesXML(notes: String) -> String {
        """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <p:notes xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships" xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main">
          <p:cSld>
            <p:spTree>
              <p:nvGrpSpPr><p:cNvPr id="1" name=""/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr>
              <p:grpSpPr/>
              \(pptxTextBox(id: 2, x: 457200, y: 457200, cx: 5943600, cy: 7000000, paragraphs: [(text: notes, fontSizePt: 14, bold: false, colorHex: "1E293B", spaceAfterPt: 6)]))
            </p:spTree>
          </p:cSld>
        </p:notes>
        """
    }

    private static func slidesFromMarkdown(_ md: String, defaultTitle: String?) -> [SlideSpec] {
        let lines = md.replacingOccurrences(of: "\r\n", with: "\n").components(separatedBy: "\n")
        var result: [SlideSpec] = []
        var curTitle = defaultTitle ?? ""
        var curBullets: [String] = []

        func flush() {
            let t = curTitle.trimmingCharacters(in: .whitespacesAndNewlines)
            if !t.isEmpty || !curBullets.isEmpty {
                result.append(SlideSpec(title: t.isEmpty ? "第 \(result.count + 1) 页" : t, bullets: curBullets))
            }
            curTitle = ""
            curBullets = []
        }

        for raw in lines {
            let line = raw.trimmingCharacters(in: .whitespaces)
            if line.isEmpty { continue }
            if line == "---" || line == "***" {
                flush()
                continue
            }
            if line.hasPrefix("# ") || line.hasPrefix("## ") || line.hasPrefix("### ") {
                if !curTitle.isEmpty || !curBullets.isEmpty { flush() }
                curTitle = line.replacingOccurrences(of: #"^#+\s+"#, with: "", options: .regularExpression)
            } else if line.hasPrefix("- ") || line.hasPrefix("* ") || line.hasPrefix("• ") {
                curBullets.append(String(line.dropFirst(2)))
            } else {
                curBullets.append(line)
            }
        }
        flush()
        return result
    }

    // MARK: 3. Excel (.xlsx) Generator (Multi-Sheet Workbook)

    public struct SheetSpec: Sendable {
        public let name: String
        public let headers: [String]
        public let rows: [[String]]

        public init(name: String, headers: [String] = [], rows: [[String]] = []) {
            self.name = name
            self.headers = headers
            self.rows = rows
        }
    }

    public static func generateXlsx(sheets rawSheets: [SheetSpec], fallbackMarkdownOrCsv: String? = nil) -> Data {
        var sheets = rawSheets
        if sheets.isEmpty, let text = fallbackMarkdownOrCsv?.trimmingCharacters(in: .whitespacesAndNewlines), !text.isEmpty {
            sheets = sheetsFromMarkdownOrCSV(text)
        }
        if sheets.isEmpty {
            sheets = [SheetSpec(name: "Sheet1", headers: ["内容"], rows: [])]
        }

        var entries: [MiniZipEntry] = []
        var sheetOverrides = ""
        var workbookSheets = ""
        var workbookRels = ""
        var usedNames = Set<String>()

        for (idx, sheet) in sheets.enumerated() {
            let num = idx + 1
            let baseName = sanitizeExcelSheetName(sheet.name, fallbackIndex: num)
            var safeName = baseName
            var counter = 1
            while !usedNames.insert(safeName.lowercased()).inserted {
                counter += 1
                let suffix = " (\(counter))"
                safeName = String(baseName.prefix(31 - suffix.count)) + suffix
            }
            sheetOverrides += "\n  <Override PartName=\"/xl/worksheets/sheet\(num).xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>"
            workbookSheets += "\n    <sheet name=\"\(xmlEscape(safeName))\" sheetId=\"\(num)\" r:id=\"rId\(num + 1)\"/>"
            workbookRels += "\n  <Relationship Id=\"rId\(num + 1)\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" Target=\"worksheets/sheet\(num).xml\"/>"
            entries.append(MiniZipEntry(path: "xl/worksheets/sheet\(num).xml", utf8: buildWorksheetXML(sheet: sheet)))
        }

        let contentTypes = """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
          <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
          <Default Extension="xml" ContentType="application/xml"/>
          <Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>
          <Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/>\(sheetOverrides)
        </Types>
        """

        let rootRels = """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
          <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>
        </Relationships>
        """

        let workbookXML = """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
          <sheets>\(workbookSheets)
          </sheets>
        </workbook>
        """

        let workbookRelsXML = """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
          <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>\(workbookRels)
        </Relationships>
        """

        let stylesXML = """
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
              <left style="thin"><color rgb="FFE2E8F0"/></left>
              <right style="thin"><color rgb="FFE2E8F0"/></right>
              <top style="thin"><color rgb="FFE2E8F0"/></top>
              <bottom style="thin"><color rgb="FFE2E8F0"/></bottom>
              <diagonal/>
            </border>
          </borders>
          <cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs>
          <cellXfs count="3">
            <xf numFmtId="0" fontId="0" fillId="0" borderId="1" xfId="0" applyBorder="1" applyAlignment="1"><alignment vertical="center" wrapText="1"/></xf>
            <xf numFmtId="0" fontId="1" fillId="2" borderId="1" xfId="0" applyFont="1" applyFill="1" applyBorder="1" applyAlignment="1"><alignment horizontal="center" vertical="center" wrapText="1"/></xf>
            <xf numFmtId="0" fontId="0" fillId="3" borderId="1" xfId="0" applyFill="1" applyBorder="1" applyAlignment="1"><alignment vertical="center" wrapText="1"/></xf>
          </cellXfs>
        </styleSheet>
        """

        let fixedEntries = [
            MiniZipEntry(path: "[Content_Types].xml", utf8: contentTypes),
            MiniZipEntry(path: "_rels/.rels", utf8: rootRels),
            MiniZipEntry(path: "xl/workbook.xml", utf8: workbookXML),
            MiniZipEntry(path: "xl/_rels/workbook.xml.rels", utf8: workbookRelsXML),
            MiniZipEntry(path: "xl/styles.xml", utf8: stylesXML),
        ]
        return MiniZipWriter.buildArchive(entries: fixedEntries + entries)
    }

    private static func sanitizeExcelSheetName(_ raw: String, fallbackIndex: Int) -> String {
        let forbidden = CharacterSet(charactersIn: "[]:*?/\\")
        let cleaned = raw.components(separatedBy: forbidden).joined(separator: " ").trimmingCharacters(in: .whitespacesAndNewlines)
        let trimmed = String(cleaned.prefix(31)).trimmingCharacters(in: CharacterSet(charactersIn: "' "))
        if trimmed.isEmpty { return "Sheet\(fallbackIndex)" }
        return trimmed
    }

    private static func buildWorksheetXML(sheet: SheetSpec) -> String {
        var allRows: [[String]] = []
        if !sheet.headers.isEmpty { allRows.append(sheet.headers) }
        allRows.append(contentsOf: sheet.rows)
        let hasHeader = !sheet.headers.isEmpty
        let colCount = max(1, allRows.map(\.count).max() ?? 1)

        // Auto-compute comfortable column widths accounting for double-width CJK glyphs
        var colWidths = [Double](repeating: 12.0, count: colCount)
        for row in allRows {
            for (cIdx, cell) in row.enumerated() where cIdx < colCount {
                var visualLen = 0.0
                for scalar in cell.unicodeScalars {
                    visualLen += scalar.value > 0x2E7F ? 2.1 : 1.05
                }
                colWidths[cIdx] = min(46.0, max(colWidths[cIdx], visualLen + 4.0))
            }
        }

        var colsXML = "<cols>"
        for i in 0..<colCount {
            colsXML += "<col min=\"\(i + 1)\" max=\"\(i + 1)\" width=\"\(String(format: "%.1f", colWidths[i]))\" customWidth=\"1\"/>"
        }
        colsXML += "</cols>"

        var rowsXML = ""
        for (rIdx, row) in allRows.enumerated() {
            let rowNum = rIdx + 1
            let isHeader = hasHeader && rIdx == 0
            let styleId = isHeader ? 1 : (rIdx % 2 == 0 ? 2 : 0)
            let htAttr = isHeader ? " ht=\"24\" customHeight=\"1\"" : ""
            var cellsXML = ""
            for (cIdx, val) in row.enumerated() {
                let ref = "\(excelColumnLetter(cIdx))\(rowNum)"
                let trimmed = val.trimmingCharacters(in: .whitespacesAndNewlines)
                if !isHeader, isStrictNumber(trimmed) {
                    cellsXML += "<c r=\"\(ref)\" s=\"\(styleId)\"><v>\(trimmed)</v></c>"
                } else {
                    cellsXML += "<c r=\"\(ref)\" s=\"\(styleId)\" t=\"inlineStr\"><is><t xml:space=\"preserve\">\(xmlEscape(val))</t></is></c>"
                }
            }
            rowsXML += "<row r=\"\(rowNum)\"\(htAttr)>\(cellsXML)</row>\n"
        }

        return """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
          \(colsXML)
          <sheetData>
            \(rowsXML)
          </sheetData>
        </worksheet>
        """
    }

    private static func isStrictNumber(_ s: String) -> Bool {
        s.wholeMatch(of: /-?(?:0|[1-9][0-9]*)(?:\.[0-9]+)?(?:[eE][+-]?[0-9]+)?/) != nil
    }

    private static func sheetsFromMarkdownOrCSV(_ text: String) -> [SheetSpec] {
        let lines = text.replacingOccurrences(of: "\r\n", with: "\n")
            .components(separatedBy: "\n")
            .map { $0.trimmingCharacters(in: .whitespaces) }
            .filter { !$0.isEmpty }
        guard !lines.isEmpty else { return [] }
        if lines.first?.contains("|") == true {
            var rows: [[String]] = []
            for line in lines where line.contains("|") && !isMarkdownTableSeparator(line) {
                rows.append(parsePipeRow(line))
            }
            if !rows.isEmpty {
                return [SheetSpec(name: "数据表", headers: rows[0], rows: Array(rows.dropFirst()))]
            }
        }
        // RFC-4180 CSV fallback
        let parsed = OfficeDocumentParser.parseDelimitedRows(text, delimiter: text.contains("\t") ? "\t" : ",")
        if !parsed.isEmpty {
            return [SheetSpec(name: "Sheet1", headers: parsed[0], rows: Array(parsed.dropFirst()))]
        }
        return []
    }
}

// MARK: - Rich In-App Office Document Parser (.docx, .doc, .pptx, .ppt, .xlsx, .xls, .rtf)

public enum OfficeDocumentParser {

    public static func parse(data: Data, fileName: String) -> ParsedOfficeDocument {
        let lower = fileName.lowercased()
        let title = (fileName as NSString).deletingPathExtension

        if lower.hasSuffix(".docx") {
            return parseDocx(data: data, title: title)
        }
        if lower.hasSuffix(".doc") || lower.hasSuffix(".rtf") {
            return parseLegacyDocOrRtf(data: data, fileName: fileName, title: title)
        }
        if lower.hasSuffix(".pptx") {
            return parsePptx(data: data, title: title)
        }
        if lower.hasSuffix(".ppt") {
            return parseLegacyPpt(data: data, title: title)
        }
        if lower.hasSuffix(".xlsx") {
            return parseXlsx(data: data, title: title)
        }
        if lower.hasSuffix(".xls") {
            return parseLegacyXls(data: data, title: title)
        }
        if lower.hasSuffix(".csv") || lower.hasSuffix(".tsv") {
            let text = decodeBestText(data)
            let rows = parseDelimitedRows(text, delimiter: lower.hasSuffix(".tsv") ? "\t" : ",")
            return ParsedOfficeDocument(
                type: .spreadsheet,
                formatBadge: lower.hasSuffix(".tsv") ? "TSV 表格" : "CSV 表格",
                title: title,
                sheets: [OfficeSheet(name: title.isEmpty ? "Sheet1" : title, rows: rows)],
                plainText: text
            )
        }

        // Generic fallback
        let text = decodeBestText(data)
        let blocks = text.components(separatedBy: .newlines)
            .map { $0.trimmingCharacters(in: .whitespaces) }
            .filter { !$0.isEmpty }
            .enumerated()
            .map { OfficeWordBlock.paragraph(id: $0.offset, text: $0.element) }
        return ParsedOfficeDocument(type: .word, formatBadge: "办公文档", title: title, wordBlocks: blocks, plainText: text)
    }

    public static func extractPlainText(data: Data, fileName: String, maxChars: Int = 60_000) -> String {
        let parsed = parse(data: data, fileName: fileName)
        let text = parsed.plainText.trimmingCharacters(in: .whitespacesAndNewlines)
        if text.count <= maxChars { return text }
        return String(text.prefix(maxChars)) + "\n… (truncated)"
    }

    // MARK: Parse .docx

    private static func parseDocx(data: Data, title: String) -> ParsedOfficeDocument {
        let entries = MiniZipReader.readEntries(from: data)
        guard let docData = entries["word/document.xml"],
              let xml = String(data: docData, encoding: .utf8) else {
            return parseLegacyDocOrRtf(data: data, fileName: "\(title).doc", title: title)
        }

        var blocks: [OfficeWordBlock] = []
        var plainLines: [String] = []
        var nextId = 0

        // Walk top-level <w:p> and <w:tbl> elements inside <w:body>
        let bodyRangeStart = xml.range(of: "<w:body")?.upperBound ?? xml.startIndex
        let bodyRangeEnd = xml.range(of: "</w:body>")?.lowerBound ?? xml.endIndex
        let body = String(xml[bodyRangeStart..<bodyRangeEnd])

        let tokenRegex = try? NSRegularExpression(pattern: #"<w:tbl\b[\s\S]*?</w:tbl>|<w:p\b[\s\S]*?</w:p>"#)
        let ns = body as NSString
        let matches = tokenRegex?.matches(in: body, range: NSRange(location: 0, length: ns.length)) ?? []

        for m in matches {
            let chunk = ns.substring(with: m.range)
            if chunk.hasPrefix("<w:tbl") {
                let tableRows = extractDocxTableRows(chunk)
                if !tableRows.isEmpty {
                    blocks.append(.table(id: nextId, rows: tableRows))
                    nextId += 1
                    for r in tableRows { plainLines.append(r.joined(separator: " | ")) }
                }
            } else {
                let text = extractXMLTextNodes(chunk, tagName: "w:t").trimmingCharacters(in: .whitespacesAndNewlines)
                guard !text.isEmpty else { continue }
                let styleVal = firstAttribute(in: chunk, pattern: #"w:pStyle\s+w:val="([^"]+)""#)?.lowercased() ?? ""
                if styleVal.contains("title") && !styleVal.contains("subtitle") {
                    blocks.append(.heading(id: nextId, level: 1, text: text))
                } else if styleVal.contains("heading1") || styleVal == "1" {
                    blocks.append(.heading(id: nextId, level: 1, text: text))
                } else if styleVal.contains("heading2") || styleVal == "2" {
                    blocks.append(.heading(id: nextId, level: 2, text: text))
                } else if styleVal.contains("heading3") || styleVal.contains("heading") {
                    blocks.append(.heading(id: nextId, level: 3, text: text))
                } else if chunk.contains("<w:numPr") || text.hasPrefix("• ") {
                    let cleanBullet = text.hasPrefix("• ") ? String(text.dropFirst(2)) : text
                    blocks.append(.bullet(id: nextId, text: cleanBullet))
                } else {
                    blocks.append(.paragraph(id: nextId, text: text))
                }
                nextId += 1
                plainLines.append(text)
            }
        }

        return ParsedOfficeDocument(
            type: .word,
            formatBadge: "Word 文档 (.docx)",
            title: title,
            wordBlocks: blocks,
            plainText: plainLines.joined(separator: "\n")
        )
    }

    private static func extractDocxTableRows(_ tblXML: String) -> [[String]] {
        let rowRegex = try? NSRegularExpression(pattern: #"<w:tr\b[\s\S]*?</w:tr>"#)
        let cellRegex = try? NSRegularExpression(pattern: #"<w:tc\b[\s\S]*?</w:tc>"#)
        let ns = tblXML as NSString
        var rows: [[String]] = []
        for rm in rowRegex?.matches(in: tblXML, range: NSRange(location: 0, length: ns.length)) ?? [] {
            let rowStr = ns.substring(with: rm.range)
            let rns = rowStr as NSString
            var cells: [String] = []
            for cm in cellRegex?.matches(in: rowStr, range: NSRange(location: 0, length: rns.length)) ?? [] {
                let cellStr = rns.substring(with: cm.range)
                let cellText = extractXMLTextNodes(cellStr, tagName: "w:t").trimmingCharacters(in: .whitespacesAndNewlines)
                cells.append(cellText)
            }
            if !cells.isEmpty { rows.append(cells) }
        }
        return rows
    }

    // MARK: Parse .doc / .rtf

    private static func parseLegacyDocOrRtf(data: Data, fileName: String, title: String) -> ParsedOfficeDocument {
        // Check if this .doc is actually a ZIP/.docx renamed to .doc!
        if data.count >= 4 && data[0] == 0x50 && data[1] == 0x4B {
            return parseDocx(data: data, title: title)
        }
        let decoded = decodeBestText(data)
        let lowerHead = String(decoded.prefix(1200)).lowercased()

        // 1. HTML-based Word .doc (like `会话记录.doc`!)
        if lowerHead.contains("<html") || lowerHead.contains("<!doctype html") || lowerHead.contains("<body") || lowerHead.contains("word.document") {
            let plain = stripHTMLToPlainText(decoded)
            let blocks = plain.components(separatedBy: .newlines)
                .map { $0.trimmingCharacters(in: .whitespaces) }
                .filter { !$0.isEmpty }
                .enumerated()
                .map { OfficeWordBlock.paragraph(id: $0.offset, text: $0.element) }
            return ParsedOfficeDocument(
                type: .word,
                formatBadge: "Word 文档 (.doc)",
                title: title,
                htmlSource: decoded,
                wordBlocks: blocks,
                plainText: plain
            )
        }

        // 2. WordprocessingML XML (.doc saved as XML)
        if lowerHead.contains("<?xml") && decoded.contains("<w:t") {
            let paragraphs = extractXMLParagraphs(decoded, paraTag: "w:p", textTag: "w:t")
            let blocks = paragraphs.enumerated().map { OfficeWordBlock.paragraph(id: $0.offset, text: $0.element) }
            return ParsedOfficeDocument(
                type: .word,
                formatBadge: "Word XML (.doc)",
                title: title,
                wordBlocks: blocks,
                plainText: paragraphs.joined(separator: "\n")
            )
        }

        // 3. RTF (.rtf or RTF-based .doc)
        if lowerHead.hasPrefix("{\\rtf") {
            let plain = stripRTF(decoded)
            let blocks = plain.components(separatedBy: .newlines)
                .map { $0.trimmingCharacters(in: .whitespaces) }
                .filter { !$0.isEmpty }
                .enumerated()
                .map { OfficeWordBlock.paragraph(id: $0.offset, text: $0.element) }
            return ParsedOfficeDocument(
                type: .word,
                formatBadge: fileName.lowercased().hasSuffix(".rtf") ? "RTF 文档" : "Word 文档 (.doc)",
                title: title,
                wordBlocks: blocks,
                plainText: plain
            )
        }

        // 4. Legacy OLE2 binary .doc (extract UTF-16LE + printable runs)
        let extracted = extractReadableTextFromOLEBinary(data)
        let lines = extracted.components(separatedBy: .newlines)
            .map { $0.trimmingCharacters(in: .whitespaces) }
            .filter { !$0.isEmpty }
        let blocks = lines.enumerated().map { OfficeWordBlock.paragraph(id: $0.offset, text: $0.element) }
        return ParsedOfficeDocument(
            type: .word,
            formatBadge: "Word 文档 (.doc)",
            title: title,
            wordBlocks: blocks,
            plainText: lines.joined(separator: "\n")
        )
    }

    // MARK: Parse .pptx & .ppt

    private static func parsePptx(data: Data, title: String) -> ParsedOfficeDocument {
        let entries = MiniZipReader.readEntries(from: data)
        let slideKeys = entries.keys
            .filter { $0.hasPrefix("ppt/slides/slide") && $0.hasSuffix(".xml") }
            .sorted { slideNumber(from: $0) < slideNumber(from: $1) }

        var slides: [OfficeSlide] = []
        var plainParts: [String] = []

        for key in slideKeys {
            let num = slideNumber(from: key)
            guard let sData = entries[key], let xml = String(data: sData, encoding: .utf8) else { continue }
            let paras = extractXMLParagraphs(xml, paraTag: "a:p", textTag: "a:t")
            let tables = extractPptxTables(xml)
            let slideTitle = paras.first ?? "第 \(num) 页"
            let bullets = Array(paras.dropFirst()).filter { !$0.isEmpty && $0 != "\(num) / \(slideKeys.count)" }

            var notesText: String? = nil
            if let nData = entries["ppt/notesSlides/notesSlide\(num).xml"],
               let nXML = String(data: nData, encoding: .utf8) {
                let np = extractXMLParagraphs(nXML, paraTag: "a:p", textTag: "a:t").joined(separator: "\n").trimmingCharacters(in: .whitespacesAndNewlines)
                if !np.isEmpty { notesText = np }
            }

            slides.append(OfficeSlide(id: num, title: slideTitle, bullets: bullets, tables: tables, notes: notesText))
            var block = "[Slide \(num)] \(slideTitle)"
            if !bullets.isEmpty { block += "\n" + bullets.map { "- \($0)" }.joined(separator: "\n") }
            if let notesText { block += "\n备注: \(notesText)" }
            plainParts.append(block)
        }

        return ParsedOfficeDocument(
            type: .presentation,
            formatBadge: "PPT 演示文稿 (.pptx)",
            title: title,
            slides: slides,
            plainText: plainParts.joined(separator: "\n\n")
        )
    }

    private static func parseLegacyPpt(data: Data, title: String) -> ParsedOfficeDocument {
        if data.count >= 4 && data[0] == 0x50 && data[1] == 0x4B {
            return parsePptx(data: data, title: title)
        }
        let extracted = extractReadableTextFromOLEBinary(data)
        let lines = extracted.components(separatedBy: .newlines).map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty }
        let slide = OfficeSlide(id: 1, title: lines.first ?? title, bullets: Array(lines.dropFirst()))
        return ParsedOfficeDocument(
            type: .presentation,
            formatBadge: "PPT 演示文稿 (.ppt)",
            title: title,
            slides: [slide],
            plainText: lines.joined(separator: "\n")
        )
    }

    private static func extractPptxTables(_ xml: String) -> [[[String]]] {
        let tblRegex = try? NSRegularExpression(pattern: #"<a:tbl\b[\s\S]*?</a:tbl>"#)
        let rowRegex = try? NSRegularExpression(pattern: #"<a:tr\b[\s\S]*?</a:tr>"#)
        let cellRegex = try? NSRegularExpression(pattern: #"<a:tc\b[\s\S]*?</a:tc>"#)
        let ns = xml as NSString
        var tables: [[[String]]] = []
        for tm in tblRegex?.matches(in: xml, range: NSRange(location: 0, length: ns.length)) ?? [] {
            let tStr = ns.substring(with: tm.range)
            let tns = tStr as NSString
            var rows: [[String]] = []
            for rm in rowRegex?.matches(in: tStr, range: NSRange(location: 0, length: tns.length)) ?? [] {
                let rStr = tns.substring(with: rm.range)
                let rns = rStr as NSString
                var cells: [String] = []
                for cm in cellRegex?.matches(in: rStr, range: NSRange(location: 0, length: rns.length)) ?? [] {
                    let cStr = rns.substring(with: cm.range)
                    cells.append(extractXMLTextNodes(cStr, tagName: "a:t").trimmingCharacters(in: .whitespacesAndNewlines))
                }
                if !cells.isEmpty { rows.append(cells) }
            }
            if !rows.isEmpty { tables.append(rows) }
        }
        return tables
    }

    private static func slideNumber(from path: String) -> Int {
        let digits = path.components(separatedBy: CharacterSet.decimalDigits.inverted).joined()
        return Int(digits) ?? 0
    }

    // MARK: Parse .xlsx & .xls

    private static func parseXlsx(data: Data, title: String) -> ParsedOfficeDocument {
        let entries = MiniZipReader.readEntries(from: data)

        // 1. Parse sharedStrings.xml
        var sharedStrings: [String] = []
        if let ssData = entries["xl/sharedStrings.xml"], let ssXML = String(data: ssData, encoding: .utf8) {
            let siRegex = try? NSRegularExpression(pattern: #"<si\b[\s\S]*?</si>"#)
            let ns = ssXML as NSString
            for m in siRegex?.matches(in: ssXML, range: NSRange(location: 0, length: ns.length)) ?? [] {
                let si = ns.substring(with: m.range)
                sharedStrings.append(extractXMLTextNodes(si, tagName: "t"))
            }
        }

        // 2. Map sheet names from workbook.xml + workbook.xml.rels
        var relTargetById: [String: String] = [:]
        if let relData = entries["xl/_rels/workbook.xml.rels"], let relXML = String(data: relData, encoding: .utf8) {
            let relRegex = try? NSRegularExpression(pattern: #"<Relationship\b[^>]+>"#)
            let ns = relXML as NSString
            for m in relRegex?.matches(in: relXML, range: NSRange(location: 0, length: ns.length)) ?? [] {
                let tag = ns.substring(with: m.range)
                if let rid = firstAttribute(in: tag, pattern: #"Id="([^"]+)""#),
                   let target = firstAttribute(in: tag, pattern: #"Target="([^"]+)""#) {
                    let norm = target.hasPrefix("/") ? String(target.dropFirst()) : (target.hasPrefix("xl/") ? target : "xl/\(target)")
                    relTargetById[rid] = String(URL(fileURLWithPath: "/" + norm).standardizedFileURL.path.dropFirst())
                }
            }
        }

        var orderedSheets: [(name: String, path: String)] = []
        if let wbData = entries["xl/workbook.xml"], let wbXML = String(data: wbData, encoding: .utf8) {
            let sheetRegex = try? NSRegularExpression(pattern: #"<sheet\b[^>]+>"#)
            let ns = wbXML as NSString
            for m in sheetRegex?.matches(in: wbXML, range: NSRange(location: 0, length: ns.length)) ?? [] {
                let tag = ns.substring(with: m.range)
                let sName = xmlUnescape(firstAttribute(in: tag, pattern: #"name="([^"]+)""#) ?? "Sheet\(orderedSheets.count + 1)")
                if let rid = firstAttribute(in: tag, pattern: #"r:id="([^"]+)""#),
                   let path = relTargetById[rid], entries[path] != nil {
                    orderedSheets.append((sName, path))
                }
            }
        }
        if orderedSheets.isEmpty {
            let fallbackKeys = entries.keys
                .filter { $0.hasPrefix("xl/worksheets/sheet") && $0.hasSuffix(".xml") }
                .sorted { slideNumber(from: $0) < slideNumber(from: $1) }
            for (idx, k) in fallbackKeys.enumerated() {
                orderedSheets.append(("Sheet\(idx + 1)", k))
            }
        }

        var sheets: [OfficeSheet] = []
        var plainParts: [String] = []

        for item in orderedSheets {
            guard let wData = entries[item.path], let xml = String(data: wData, encoding: .utf8) else { continue }
            let rows = parseXlsxWorksheetRows(xml: xml, sharedStrings: sharedStrings)
            sheets.append(OfficeSheet(name: item.name, rows: rows))
            let preview = rows.prefix(120).map { $0.joined(separator: "\t") }.joined(separator: "\n")
            plainParts.append("=== \(item.name) ===\n\(preview)")
        }

        return ParsedOfficeDocument(
            type: .spreadsheet,
            formatBadge: "Excel 表格 (.xlsx)",
            title: title,
            sheets: sheets,
            plainText: plainParts.joined(separator: "\n\n")
        )
    }

    private static func parseXlsxWorksheetRows(xml: String, sharedStrings: [String]) -> [[String]] {
        let rowRegex = try? NSRegularExpression(pattern: #"<row\b[\s\S]*?</row>"#)
        let cellRegex = try? NSRegularExpression(pattern: #"<c\b([^>]*?)(?:/>|>([\s\S]*?)</c>)"#)
        let vRegex = try? NSRegularExpression(pattern: #"<v\b[^>]*>([\s\S]*?)</v>"#)
        let ns = xml as NSString
        var rows: [[String]] = []

        for rm in rowRegex?.matches(in: xml, range: NSRange(location: 0, length: ns.length)) ?? [] {
            let rStr = ns.substring(with: rm.range)
            let rns = rStr as NSString
            var sparseCells: [(col: Int, value: String)] = []
            var nextCol = 0

            for cm in cellRegex?.matches(in: rStr, range: NSRange(location: 0, length: rns.length)) ?? [] {
                let attrs = rns.substring(with: cm.range(at: 1))
                let body = cm.range(at: 2).location != NSNotFound ? rns.substring(with: cm.range(at: 2)) : ""
                let colIdx: Int
                if let ref = firstAttribute(in: attrs, pattern: #"r="([A-Za-z]+)\d+""#) {
                    colIdx = columnIndex(fromLetters: ref)
                } else {
                    colIdx = nextCol
                }
                nextCol = colIdx + 1

                let typeAttr = firstAttribute(in: attrs, pattern: #"t="([^"]+)""#) ?? ""
                var val = ""
                if typeAttr == "inlineStr" {
                    val = extractXMLTextNodes(body, tagName: "t")
                } else if let vm = vRegex?.firstMatch(in: body, range: NSRange(location: 0, length: (body as NSString).length)) {
                    let rawV = (body as NSString).substring(with: vm.range(at: 1))
                    if typeAttr == "s", let idx = Int(rawV), idx >= 0 && idx < sharedStrings.count {
                        val = sharedStrings[idx]
                    } else if typeAttr == "b" {
                        val = rawV == "1" ? "TRUE" : "FALSE"
                    } else {
                        val = xmlUnescape(rawV)
                    }
                }
                sparseCells.append((colIdx, val))
            }

            if !sparseCells.isEmpty {
                let maxCol = min(200, (sparseCells.map(\.col).max() ?? 0) + 1)
                var dense = [String](repeating: "", count: maxCol)
                for c in sparseCells where c.col >= 0 && c.col < maxCol {
                    dense[c.col] = c.value
                }
                if !dense.allSatisfy({ $0.isEmpty }) {
                    rows.append(dense)
                }
            }
            if rows.count >= 500 { break }
        }
        return rows
    }

    private static func parseLegacyXls(data: Data, title: String) -> ParsedOfficeDocument {
        if data.count >= 4 && data[0] == 0x50 && data[1] == 0x4B {
            return parseXlsx(data: data, title: title)
        }
        let text = decodeBestText(data)
        let lowerHead = String(text.prefix(1200)).lowercased()

        // HTML-based .xls (very common export from web/ERP systems!)
        if lowerHead.contains("<table") || lowerHead.contains("<html") {
            let rows = extractHTMLTableRows(text)
            if !rows.isEmpty {
                let plain = rows.map { $0.joined(separator: "\t") }.joined(separator: "\n")
                return ParsedOfficeDocument(
                    type: .spreadsheet,
                    formatBadge: "Excel 表格 (.xls)",
                    title: title,
                    htmlSource: text,
                    sheets: [OfficeSheet(name: title.isEmpty ? "Sheet1" : title, rows: rows)],
                    plainText: plain
                )
            }
        }
        // SpreadsheetML XML .xls
        if lowerHead.contains("<?xml") && text.contains("<Row") {
            let rows = extractSpreadsheetMLRows(text)
            if !rows.isEmpty {
                let plain = rows.map { $0.joined(separator: "\t") }.joined(separator: "\n")
                return ParsedOfficeDocument(
                    type: .spreadsheet,
                    formatBadge: "Excel XML (.xls)",
                    title: title,
                    sheets: [OfficeSheet(name: title.isEmpty ? "Sheet1" : title, rows: rows)],
                    plainText: plain
                )
            }
        }
        // Binary OLE2 .xls fallback
        let extracted = extractReadableTextFromOLEBinary(data)
        let rows = extracted.components(separatedBy: .newlines)
            .map { $0.trimmingCharacters(in: .whitespaces) }
            .filter { !$0.isEmpty }
            .map { [$0] }
        return ParsedOfficeDocument(
            type: .spreadsheet,
            formatBadge: "Excel 表格 (.xls)",
            title: title,
            sheets: [OfficeSheet(name: title.isEmpty ? "Sheet1" : title, rows: rows)],
            plainText: extracted
        )
    }

    // MARK: Shared Text / XML / HTML / CSV Helpers

    public static func parseDelimitedRows(_ raw: String, delimiter: Character) -> [[String]] {
        var rows: [[String]] = []
        var row: [String] = []
        var cell = ""
        var inQuotes = false
        let chars = Array(raw)
        var i = 0
        while i < chars.count {
            let ch = chars[i]
            if inQuotes {
                if ch == "\"" {
                    if i + 1 < chars.count && chars[i + 1] == "\"" {
                        cell.append("\"")
                        i += 1
                    } else {
                        inQuotes = false
                    }
                } else {
                    cell.append(ch)
                }
            } else {
                if ch == "\"" {
                    inQuotes = true
                } else if ch == delimiter {
                    row.append(cell)
                    cell = ""
                } else if ch == "\r" || ch == "\n" {
                    if ch == "\r" && i + 1 < chars.count && chars[i + 1] == "\n" { i += 1 }
                    row.append(cell)
                    cell = ""
                    if !row.allSatisfy({ $0.isEmpty }) { rows.append(row) }
                    row = []
                    if rows.count >= 500 { break }
                } else {
                    cell.append(ch)
                }
            }
            i += 1
        }
        if !cell.isEmpty || !row.isEmpty {
            row.append(cell)
            rows.append(row)
        }
        return rows
    }

    private static func columnIndex(fromLetters letters: String) -> Int {
        var idx = 0
        for scalar in letters.uppercased().unicodeScalars {
            guard scalar.value >= 65 && scalar.value <= 90 else { continue }
            idx = idx * 26 + Int(scalar.value - 64)
        }
        return max(0, idx - 1)
    }

    private static func extractXMLTextNodes(_ xml: String, tagName: String) -> String {
        let escapedTag = NSRegularExpression.escapedPattern(for: tagName)
        guard let regex = try? NSRegularExpression(pattern: "<\(escapedTag)\\b[^>]*>([\\s\\S]*?)</\(escapedTag)>") else { return "" }
        let ns = xml as NSString
        var out = ""
        for m in regex.matches(in: xml, range: NSRange(location: 0, length: ns.length)) {
            out += xmlUnescape(ns.substring(with: m.range(at: 1)))
        }
        return out
    }

    private static func extractXMLParagraphs(_ xml: String, paraTag: String, textTag: String) -> [String] {
        let ep = NSRegularExpression.escapedPattern(for: paraTag)
        guard let pRegex = try? NSRegularExpression(pattern: "<\(ep)\\b[\\s\\S]*?</\(ep)>") else { return [] }
        let ns = xml as NSString
        var lines: [String] = []
        for m in pRegex.matches(in: xml, range: NSRange(location: 0, length: ns.length)) {
            let chunk = ns.substring(with: m.range)
            let text = extractXMLTextNodes(chunk, tagName: textTag).trimmingCharacters(in: .whitespacesAndNewlines)
            if !text.isEmpty { lines.append(text) }
        }
        return lines
    }

    private static func extractHTMLTableRows(_ html: String) -> [[String]] {
        let rowRegex = try? NSRegularExpression(pattern: #"(?is)<tr\b[^>]*>([\s\S]*?)</tr>"#)
        let cellRegex = try? NSRegularExpression(pattern: #"(?is)<t[hd]\b[^>]*>([\s\S]*?)</t[hd]>"#)
        let ns = html as NSString
        var rows: [[String]] = []
        for rm in rowRegex?.matches(in: html, range: NSRange(location: 0, length: ns.length)) ?? [] {
            let rBody = ns.substring(with: rm.range(at: 1))
            let rns = rBody as NSString
            var cells: [String] = []
            for cm in cellRegex?.matches(in: rBody, range: NSRange(location: 0, length: rns.length)) ?? [] {
                let cBody = rns.substring(with: cm.range(at: 1))
                cells.append(stripHTMLToPlainText(cBody).trimmingCharacters(in: .whitespacesAndNewlines))
            }
            if !cells.isEmpty { rows.append(cells) }
        }
        return rows
    }

    private static func extractSpreadsheetMLRows(_ xml: String) -> [[String]] {
        let rowRegex = try? NSRegularExpression(pattern: #"<Row\b[\s\S]*?</Row>"#)
        let cellRegex = try? NSRegularExpression(pattern: #"<Data\b[^>]*>([\s\S]*?)</Data>"#)
        let ns = xml as NSString
        var rows: [[String]] = []
        for rm in rowRegex?.matches(in: xml, range: NSRange(location: 0, length: ns.length)) ?? [] {
            let rStr = ns.substring(with: rm.range)
            let rns = rStr as NSString
            var cells: [String] = []
            for cm in cellRegex?.matches(in: rStr, range: NSRange(location: 0, length: rns.length)) ?? [] {
                cells.append(xmlUnescape(rns.substring(with: cm.range(at: 1))))
            }
            if !cells.isEmpty { rows.append(cells) }
        }
        return rows
    }

    private static func firstAttribute(in str: String, pattern: String) -> String? {
        guard let regex = try? NSRegularExpression(pattern: pattern) else { return nil }
        let ns = str as NSString
        guard let m = regex.firstMatch(in: str, range: NSRange(location: 0, length: ns.length)),
              m.numberOfRanges > 1, m.range(at: 1).location != NSNotFound else { return nil }
        return ns.substring(with: m.range(at: 1))
    }

    public static func xmlUnescape(_ s: String) -> String {
        let decoded = s.replacing(/&#(x[0-9a-fA-F]+|[0-9]+);/) { match in
            let digits = match.1
            let hex = digits.first == "x"
            guard let value = UInt32(digits.dropFirst(hex ? 1 : 0), radix: hex ? 16 : 10),
                  let scalar = Unicode.Scalar(value) else { return String(match.0) }
            return String(scalar)
        }
        return decoded.replacingOccurrences(of: "&lt;", with: "<")
            .replacingOccurrences(of: "&gt;", with: ">")
            .replacingOccurrences(of: "&quot;", with: "\"")
            .replacingOccurrences(of: "&apos;", with: "'")
            .replacingOccurrences(of: "&nbsp;", with: " ")
            .replacingOccurrences(of: "&amp;", with: "&")
    }

    private static func stripHTMLToPlainText(_ html: String) -> String {
        var s = html
        s = s.replacingOccurrences(of: #"(?is)<(script|style|head|xml)[^>]*>[\s\S]*?</\1>"#, with: "", options: .regularExpression)
        s = s.replacingOccurrences(of: #"(?i)</(p|div|h[1-6]|tr|li|blockquote)>"#, with: "\n", options: .regularExpression)
        s = s.replacingOccurrences(of: #"(?i)<br\s*/?>"#, with: "\n", options: .regularExpression)
        s = s.replacingOccurrences(of: #"(?i)</t[hd]>"#, with: "\t", options: .regularExpression)
        s = s.replacingOccurrences(of: #"<[^>]+>"#, with: "", options: .regularExpression)
        s = xmlUnescape(s)
        s = s.replacingOccurrences(of: #"\n{3,}"#, with: "\n\n", options: .regularExpression)
        return s.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    private static func stripRTF(_ rtf: String) -> String {
        var out = ""
        var s = rtf
        // Decode \uN? unicode escapes
        if let uRegex = try? NSRegularExpression(pattern: #"\\u(-?\d+)\??"#) {
            let ns = s as NSString
            let matches = uRegex.matches(in: s, range: NSRange(location: 0, length: ns.length)).reversed()
            for m in matches {
                if let code = Int(ns.substring(with: m.range(at: 1))) {
                    let u16 = UInt32(bitPattern: Int32(code < 0 ? code + 65536 : code))
                    if let scalar = UnicodeScalar(u16), let r = Range(m.range, in: s) {
                        s.replaceSubrange(r, with: String(scalar))
                    }
                }
            }
        }
        s = s.replacingOccurrences(of: #"\\par\b"#, with: "\n", options: .regularExpression)
        s = s.replacingOccurrences(of: #"\\line\b"#, with: "\n", options: .regularExpression)
        s = s.replacingOccurrences(of: #"\\[a-zA-Z]+-?\d*\s?"#, with: "", options: .regularExpression)
        s = s.replacingOccurrences(of: #"[{}]"#, with: "", options: .regularExpression)
        out = s.replacingOccurrences(of: #"\n{3,}"#, with: "\n\n", options: .regularExpression)
            .trimmingCharacters(in: .whitespacesAndNewlines)
        return out
    }

    private static func decodeBestText(_ data: Data) -> String {
        if let s = String(data: data, encoding: .utf8) { return s }
        if let s = String(data: data, encoding: .utf16) { return s }
        let gbEncoding = CFStringConvertEncodingToNSStringEncoding(CFStringEncoding(CFStringEncodings.GB_18030_2000.rawValue))
        if let s = String(data: data, encoding: String.Encoding(rawValue: gbEncoding)) { return s }
        return String(decoding: data, as: UTF8.self)
    }

    private static func extractReadableTextFromOLEBinary(_ data: Data) -> String {
        // Scan UTF-16LE runs (used by Microsoft Word 97-2003 / PowerPoint / Excel BIFF8)
        let bytes = [UInt8](data)
        var runs: [String] = []
        var cur = ""
        var i = 0
        while i + 1 < bytes.count {
            let u = UInt16(bytes[i]) | (UInt16(bytes[i + 1]) << 8)
            let isPrintableASCII = (u >= 0x20 && u <= 0x7E) || u == 0x09 || u == 0x0A || u == 0x0D
            let isCJK = (u >= 0x4E00 && u <= 0x9FFF) || (u >= 0x3000 && u <= 0x303F) || (u >= 0xFF00 && u <= 0xFFEF)
            if isPrintableASCII || isCJK {
                if let scalar = UnicodeScalar(u) {
                    cur.append(Character(scalar))
                }
            } else {
                let t = cur.trimmingCharacters(in: .whitespacesAndNewlines)
                if t.count >= 4 { runs.append(t) }
                cur = ""
            }
            i += 2
        }
        let tail = cur.trimmingCharacters(in: .whitespacesAndNewlines)
        if tail.count >= 4 { runs.append(tail) }
        return runs.prefix(200).joined(separator: "\n")
    }
}
