import DSHarnessCore
import ImageIO
import SwiftUI
#if canImport(UIKit)
import UIKit
#endif

// MARK: - Block Markdown & LaTeX Math Renderer (Cached Block Parsing + Native Inline/Display Math + Code Cards + Tables)

@MainActor
private final class MarkdownBlockCache {
    static let shared = MarkdownBlockCache()
    private let finalCache = NSCache<NSString, CacheBox>()

    // Per-stream-ID isolated incremental streaming cursors (bounded to 12 concurrent streams)
    // so interleaved sessions, edit-resend, or similar replies NEVER share cursor state!
    private var streamingCursors: [String: MarkdownBlockParser.StreamingCursor] = [:]
    private var cursorOrder: [String] = []
    private let maxConcurrentCursors = 12

    private final class CacheBox: NSObject {
        let source: String
        let blocks: [MarkdownBlock]
        init(source: String, blocks: [MarkdownBlock]) {
            self.source = source
            self.blocks = blocks
        }
    }

    init() {
        finalCache.countLimit = 180
    }

    private static func structuralKey(prefix: String, for text: String) -> NSString {
        let utf8 = text.utf8
        let len = utf8.count
        let head = text.prefix(20)
        let tail = text.suffix(20)
        let q1: UInt8 = len > 96 ? utf8[utf8.index(utf8.startIndex, offsetBy: len / 4)] : 0
        let mid: UInt8 = len > 48 ? utf8[utf8.index(utf8.startIndex, offsetBy: len / 2)] : 0
        let q3: UInt8 = len > 96 ? utf8[utf8.index(utf8.startIndex, offsetBy: (len * 3) / 4)] : 0
        return "\(prefix)|\(len)|\(q1):\(mid):\(q3)|\(head)|\(tail)" as NSString
    }

    func blocks(for markdown: String, isStreaming: Bool, streamKey: String? = nil) -> [MarkdownBlock] {
        guard !markdown.isEmpty else {
            if let streamKey {
                streamingCursors.removeValue(forKey: streamKey)
                cursorOrder.removeAll { $0 == streamKey }
            }
            return []
        }
        if !isStreaming {
            if let streamKey {
                streamingCursors.removeValue(forKey: streamKey)
                cursorOrder.removeAll { $0 == streamKey }
            }
            let key = Self.structuralKey(prefix: "F", for: markdown)
            if let hit = finalCache.object(forKey: key), hit.source == markdown {
                return hit.blocks
            }
            let parsed = MarkdownBlockParser.parse(markdown, isStreaming: false)
            finalCache.setObject(CacheBox(source: markdown, blocks: parsed), forKey: key)
            return parsed
        }

        let bucketKey = streamKey ?? "__default_stream__"
        var cursor = streamingCursors[bucketKey] ?? MarkdownBlockParser.StreamingCursor()
        let result = cursor.update(with: markdown, isStreaming: true)
        streamingCursors[bucketKey] = cursor
        cursorOrder.removeAll { $0 == bucketKey }
        cursorOrder.append(bucketKey)
        while cursorOrder.count > maxConcurrentCursors {
            let oldest = cursorOrder.removeFirst()
            streamingCursors.removeValue(forKey: oldest)
        }
        return result
    }
}

struct RichMarkdownView: View {
    let markdown: String
    let theme: AppVisualTheme
    let accentColor: Color
    var isStreaming: Bool = false
    var streamKey: String? = nil
    var boundWorkspaceName: String? = nil
    let onOpenLink: (URL) -> Void
    var onOpenFile: ((DeliveredFile) -> Void)? = nil
    var onSaveImageToWorkspace: ((Data, String) -> String?)? = nil
    var onShowToast: ((String) -> Void)? = nil
    @Environment(\.colorScheme) private var colorScheme

    var body: some View {
        let bodyInk: Color = colorScheme == .dark ? Color.white.opacity(0.92) : Color(hex: 0x1F2937)
        let blocks = MarkdownBlockCache.shared.blocks(for: markdown, isStreaming: isStreaming, streamKey: streamKey)

        VStack(alignment: .leading, spacing: 11) {
            ForEach(Array(blocks.enumerated()), id: \.offset) { idx, block in
                blockView(block, bodyInk: bodyInk)
                    .id("\(idx)-\(block.kindTag)")
            }
        }
    }

    @ViewBuilder
    private func blockView(_ block: MarkdownBlock, bodyInk: Color) -> some View {
        switch block {
        case let .image(alt, urlString):
            MarkdownGeneratedImageCard(
                alt: alt,
                urlString: urlString,
                accentColor: accentColor,
                boundWorkspaceName: boundWorkspaceName,
                onOpenFile: onOpenFile,
                onSaveToWorkspace: onSaveImageToWorkspace,
                onShowToast: onShowToast
            )
        case let .mathBlock(latex):
            MathDisplayBlockView(
                latex: latex,
                fontSize: 18.5,
                inkColor: bodyInk,
                compact: false,
                onCopied: onShowToast
            )
            .padding(.vertical, 2)
        case let .heading(level, text):
            let headingFont: Font = switch level {
            case 1: .title3.weight(.semibold)
            case 2: .headline.weight(.semibold)
            case 3: .subheadline.weight(.semibold)
            default: .subheadline.weight(.medium)
            }
            let headingSize: CGFloat = switch level {
            case 1: 20
            case 2: 18
            default: 16
            }
            MathRichTextView(
                text: text,
                font: headingFont,
                basePointSize: headingSize,
                lineSpacing: 4,
                inkColor: bodyInk,
                interpretMarkdown: true,
                allowUnclosedTrailing: isStreaming,
                onOpenLink: onOpenLink,
                onShowToast: onShowToast
            )
            .padding(.top, 4)
        case let .blockquote(text):
            HStack(alignment: .top, spacing: 10) {
                RoundedRectangle(cornerRadius: 2, style: .continuous)
                    .fill(accentColor.opacity(0.55))
                    .frame(width: 3)
                MathRichTextView(
                    text: text,
                    font: .body,
                    basePointSize: 16,
                    lineSpacing: 5,
                    inkColor: bodyInk.opacity(0.84),
                    interpretMarkdown: true,
                    allowUnclosedTrailing: isStreaming,
                    onOpenLink: onOpenLink,
                    onShowToast: onShowToast
                )
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            .padding(.vertical, 2)
        case let .bulletItem(indent, text):
            HStack(alignment: .firstTextBaseline, spacing: 13) {
                Circle()
                    .strokeBorder(bodyInk.opacity(0.85), lineWidth: 1.25)
                    .frame(width: 6, height: 6)
                    .offset(y: -1.5)
                MathRichTextView(
                    text: text,
                    font: .body,
                    basePointSize: 17,
                    lineSpacing: 5.5,
                    inkColor: bodyInk,
                    interpretMarkdown: true,
                    allowUnclosedTrailing: isStreaming,
                    onOpenLink: onOpenLink,
                    onShowToast: onShowToast
                )
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            .padding(.leading, CGFloat(indent * 16 + 4))
        case let .numberedItem(marker, text):
            HStack(alignment: .firstTextBaseline, spacing: 10) {
                Text(marker)
                    .font(.body.weight(.medium).monospacedDigit())
                    .foregroundStyle(bodyInk.opacity(0.82))
                    .frame(minWidth: 20, alignment: .leading)
                MathRichTextView(
                    text: text,
                    font: .body,
                    basePointSize: 17,
                    lineSpacing: 5.5,
                    inkColor: bodyInk,
                    interpretMarkdown: true,
                    allowUnclosedTrailing: isStreaming,
                    onOpenLink: onOpenLink,
                    onShowToast: onShowToast
                )
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            .padding(.leading, 2)
        case let .code(lang, code):
            CodeBlockCard(language: lang, code: code, accentColor: accentColor)
        case let .table(rows):
            MarkdownTableCard(
                rows: rows,
                accentColor: accentColor,
                bodyInk: bodyInk,
                isStreaming: isStreaming,
                onOpenLink: onOpenLink,
                onShowToast: onShowToast
            )
        case .divider:
            Divider()
                .padding(.vertical, 4)
        case let .prose(text):
            MathRichTextView(
                text: text,
                font: .body,
                basePointSize: 17,
                lineSpacing: 5.5,
                inkColor: bodyInk,
                interpretMarkdown: true,
                allowUnclosedTrailing: isStreaming,
                onOpenLink: onOpenLink,
                onShowToast: onShowToast
            )
            .frame(maxWidth: .infinity, alignment: .leading)
        }
    }
}

// MARK: - Editorial Markdown Table Card (Aligned SwiftUI Grid, Smart Column Sizing, Zebra Striping, Copy & Fullscreen)

private struct MarkdownTableCard: View {
    let rows: [[String]]
    let accentColor: Color
    let bodyInk: Color
    let isStreaming: Bool
    let onOpenLink: (URL) -> Void
    let onShowToast: ((String) -> Void)?

    @Environment(\.colorScheme) private var colorScheme
    @State private var copied = false
    @State private var showFullscreen = false

    private var columnCount: Int {
        max(1, rows.map(\.count).max() ?? 0)
    }

    private var normalizedRows: [[String]] {
        let cols = columnCount
        return rows.map { row in
            if row.count >= cols { return Array(row.prefix(cols)) }
            return row + Array(repeating: "", count: cols - row.count)
        }
    }

    private var dataRowCount: Int {
        max(0, normalizedRows.count - 1)
    }

    /// Detects predominantly numeric/percentage/currency columns so numbers right-align neatly with tabular digits.
    private var columnAlignments: [Alignment] {
        let norm = normalizedRows
        let cols = columnCount
        guard norm.count > 1 else { return Array(repeating: .leading, count: cols) }
        return (0..<cols).map { cIdx in
            let samples = norm.dropFirst().map { $0[cIdx].trimmingCharacters(in: .whitespacesAndNewlines) }.filter { !$0.isEmpty }
            guard !samples.isEmpty else { return .leading }
            let numericCount = samples.filter(Self.isNumericValueCell).count
            return (Double(numericCount) / Double(samples.count) >= 0.72) ? .trailing : .leading
        }
    }

    private static func isNumericValueCell(_ raw: String) -> Bool {
        let stripped = raw
            .replacingOccurrences(of: "**", with: "")
            .replacingOccurrences(of: "`", with: "")
            .trimmingCharacters(in: .whitespacesAndNewlines)
        guard !stripped.isEmpty, stripped.count <= 24, !stripped.contains("$") || stripped.hasPrefix("$") else { return false }
        var hasDigit = false
        for ch in stripped {
            if ch.isNumber {
                hasDigit = true
            } else if "+-.,:%¥$€£~–—() /msKBMBGBHz次秒行ms/s".contains(ch) {
                continue
            } else {
                return false
            }
        }
        return hasDigit
    }

    /// Computes comfortable column min/max bounds so compact status/number columns stay crisp while long prose wraps cleanly.
    private func columnWidthBounds(for colIndex: Int, expanded: Bool) -> (minW: CGFloat, maxW: CGFloat) {
        let norm = normalizedRows
        let maxVisualChars = norm.map { row -> Int in
            let s = row[colIndex]
            // Estimate rendered length (Chinese chars ~1.7x ASCII width, strip common Markdown markers)
            let cleaned = s.replacingOccurrences(of: "**", with: "").replacingOccurrences(of: "`", with: "")
            return cleaned.reduce(0) { acc, c in acc + (c.isASCII ? 1 : 2) }
        }.max() ?? 6
        if expanded {
            let minW = max(72, min(220, CGFloat(maxVisualChars) * 8.0 + 28))
            return (minW, 340)
        }
        let minW = max(62, min(148, CGFloat(maxVisualChars) * 7.2 + 24))
        let maxW: CGFloat = columnCount <= 2 ? 250 : (columnCount == 3 ? 215 : 195)
        return (minW, max(minW, maxW))
    }

    private var markdownClipboardText: String {
        let norm = normalizedRows
        guard let header = norm.first else { return "" }
        let sep = Array(repeating: "---", count: columnCount)
        let allLines = ([header, sep] + norm.dropFirst()).map { row in
            "| " + row.map { $0.replacingOccurrences(of: "|", with: "\\|") }.joined(separator: " | ") + " |"
        }
        return allLines.joined(separator: "\n")
    }

    var body: some View {
        let dark = colorScheme == .dark
        let cardFill = dark ? Color.white.opacity(0.055) : Color.white.opacity(0.76)
        let borderColor = dark ? Color.white.opacity(0.12) : Color.black.opacity(0.085)
        let toolbarBg = dark ? Color.white.opacity(0.045) : accentColor.opacity(0.055)

        VStack(alignment: .leading, spacing: 0) {
            // Sleek Editorial Table Header Bar (matches CodeBlockCard design language)
            HStack(spacing: 8) {
                Image(systemName: "tablecells")
                    .font(.system(size: 11.5, weight: .semibold))
                    .foregroundStyle(accentColor)
                Text(dataRowCount > 0 ? "表格 · \(dataRowCount) 行 × \(columnCount) 列" : "表格 · \(columnCount) 列")
                    .font(.system(size: 11.5, weight: .semibold))
                    .foregroundStyle(.secondary)
                    .monospacedDigit()
                Spacer()
                Button {
                    #if canImport(UIKit)
                    UIPasteboard.general.string = markdownClipboardText
                    UIImpactFeedbackGenerator(style: .light).impactOccurred()
                    #endif
                    copied = true
                    onShowToast?("已复制 Markdown 表格")
                    Task {
                        try? await Task.sleep(for: .seconds(1.5))
                        copied = false
                    }
                } label: {
                    HStack(spacing: 4) {
                        Image(systemName: copied ? "checkmark" : "doc.on.doc")
                        Text(copied ? "已复制" : "复制")
                    }
                    .font(.system(size: 11.5, weight: .semibold))
                    .foregroundStyle(copied ? Color.green : Color.secondary)
                    .padding(.horizontal, 8)
                    .padding(.vertical, 4)
                    .background(Capsule().fill(dark ? Color.white.opacity(0.07) : Color.black.opacity(0.045)))
                }
                .buttonStyle(.plain)

                if columnCount >= 3 || dataRowCount >= 5 {
                    Button {
                        showFullscreen = true
                    } label: {
                        Image(systemName: "arrow.up.left.and.arrow.down.right")
                            .font(.system(size: 11, weight: .semibold))
                            .foregroundStyle(.secondary)
                            .frame(width: 26, height: 24)
                            .background(Capsule().fill(dark ? Color.white.opacity(0.07) : Color.black.opacity(0.045)))
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel("全屏查看表格")
                }
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 8)
            .background(toolbarBg)

            Rectangle()
                .fill(borderColor)
                .frame(height: 0.6)

            // Adaptive Table Body: compact 2-3 column tables fit full card width cleanly; wide/4+ column tables scroll smoothly!
            if columnCount <= 3 {
                ViewThatFits(in: .horizontal) {
                    alignedGrid(expanded: false, stretchToWidth: true)
                        .frame(maxWidth: .infinity, alignment: .leading)

                    ScrollView(.horizontal, showsIndicators: true) {
                        alignedGrid(expanded: false, stretchToWidth: false)
                    }
                    .scrollBounceBehavior(.basedOnSize, axes: .horizontal)
                }
            } else {
                ScrollView(.horizontal, showsIndicators: true) {
                    alignedGrid(expanded: false, stretchToWidth: false)
                }
                .scrollBounceBehavior(.basedOnSize, axes: .horizontal)
            }
        }
        .background(cardFill)
        .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: 16, style: .continuous)
                .strokeBorder(borderColor, lineWidth: 0.7)
        )
        .shadow(color: Color.black.opacity(dark ? 0.18 : 0.04), radius: 8, y: 2)
        .sheet(isPresented: $showFullscreen) {
            NavigationStack {
                ScrollView([.horizontal, .vertical], showsIndicators: true) {
                    alignedGrid(expanded: true, stretchToWidth: false)
                        .background(cardFill)
                        .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
                        .overlay(
                            RoundedRectangle(cornerRadius: 16, style: .continuous)
                                .strokeBorder(borderColor, lineWidth: 0.7)
                        )
                        .padding(16)
                }
                .navigationTitle("表格详情（\(dataRowCount) 行 × \(columnCount) 列）")
                .navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .topBarLeading) {
                        Button("复制") {
                            #if canImport(UIKit)
                            UIPasteboard.general.string = markdownClipboardText
                            #endif
                            onShowToast?("已复制 Markdown 表格")
                        }
                    }
                    ToolbarItem(placement: .topBarTrailing) {
                        Button("完成") { showFullscreen = false }
                            .bold()
                    }
                }
            }
        }
    }

    @ViewBuilder
    private func alignedGrid(expanded: Bool, stretchToWidth: Bool) -> some View {
        let dark = colorScheme == .dark
        let norm = normalizedRows
        let alignments = columnAlignments
        let headerBg = dark ? accentColor.opacity(0.16) : accentColor.opacity(0.085)
        let zebraBg = dark ? Color.white.opacity(0.035) : Color.black.opacity(0.022)
        let rowDivider = dark ? Color.white.opacity(0.09) : Color.black.opacity(0.07)
        let colDivider = dark ? Color.white.opacity(0.05) : Color.black.opacity(0.045)

        Grid(alignment: .leading, horizontalSpacing: 0, verticalSpacing: 0) {
            ForEach(Array(norm.enumerated()), id: \.offset) { rIdx, cols in
                let isHeader = (rIdx == 0)
                let rowBg: Color = isHeader ? headerBg : (rIdx % 2 == 0 ? zebraBg : .clear)

                GridRow(alignment: .top) {
                    ForEach(Array(cols.enumerated()), id: \.offset) { cIdx, cell in
                        let colAlign = alignments[cIdx]
                        let bounds = columnWidthBounds(for: cIdx, expanded: expanded)
                        let textAlign: TextAlignment = (colAlign == .trailing) ? .trailing : .leading

                        MathRichTextView(
                            text: cell.isEmpty ? "—" : cell,
                            font: isHeader ? .system(size: 13.5, weight: .semibold) : .system(size: 14, weight: .regular),
                            basePointSize: isHeader ? 13.5 : 14,
                            lineSpacing: 3.5,
                            inkColor: isHeader ? bodyInk : (cell.isEmpty ? .secondary : bodyInk.opacity(0.94)),
                            interpretMarkdown: true,
                            allowUnclosedTrailing: isStreaming,
                            allowSelection: expanded,
                            compactDisplayMath: true,
                            onOpenLink: onOpenLink,
                            onShowToast: onShowToast
                        )
                        .multilineTextAlignment(textAlign)
                        .monospacedDigit()
                        .padding(.horizontal, 13)
                        .padding(.vertical, isHeader ? 10 : 9.5)
                        .frame(
                            minWidth: bounds.minW,
                            maxWidth: stretchToWidth ? .infinity : bounds.maxW,
                            maxHeight: .infinity,
                            alignment: Alignment(horizontal: colAlign.horizontal, vertical: .top)
                        )
                        .background(rowBg)
                        .overlay(alignment: .trailing) {
                            if cIdx < cols.count - 1 {
                                Rectangle()
                                    .fill(colDivider)
                                    .frame(width: 0.5)
                            }
                        }
                    }
                }

                if rIdx < norm.count - 1 {
                    Rectangle()
                        .fill(isHeader ? accentColor.opacity(dark ? 0.28 : 0.18) : rowDivider)
                        .frame(height: isHeader ? 0.9 : 0.5)
                        .gridCellUnsizedAxes(.horizontal)
                }
            }
        }
    }
}

private struct CodeBlockCard: View {
    let language: String
    let code: String
    let accentColor: Color
    @State private var copied = false

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            HStack {
                Text(language.uppercased())
                    .font(.system(size: 10, weight: .bold, design: .monospaced))
                    .foregroundStyle(Color(hex: 0x94A3B8))
                Spacer()
                Button {
                    #if canImport(UIKit)
                    UIPasteboard.general.string = code
                    #endif
                    copied = true
                    Task { try? await Task.sleep(for: .seconds(1.5)); copied = false }
                } label: {
                    HStack(spacing: 4) {
                        Image(systemName: copied ? "checkmark" : "doc.on.doc")
                        Text(copied ? "已复制" : "复制")
                    }
                    .font(.system(size: 11, weight: .semibold))
                    .foregroundStyle(copied ? .green : Color(hex: 0xCBD5E1))
                }
                .buttonStyle(.plain)
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 8)
            .background(Color.white.opacity(0.06))

            ScrollView(.horizontal, showsIndicators: false) {
                Text(code)
                    .font(.system(size: 12, design: .monospaced))
                    .foregroundStyle(Color(hex: 0xE2E8F0))
                    .textSelection(.enabled)
                    .padding(12)
            }
        }
        .background(Color(hex: 0x0B101C))
        .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).strokeBorder(Color.white.opacity(0.10), lineWidth: 0.8))
    }
}


#if canImport(UIKit)
/// Thread-safe memory + persistent disk cache for Markdown remote/base64 generated images so signed
/// image URLs remain visible offline even after remote links expire.
private final class DshRemoteImageCache: @unchecked Sendable {
    static let shared = DshRemoteImageCache()
    private let memCache: NSCache<NSString, UIImage> = {
        let c = NSCache<NSString, UIImage>()
        c.countLimit = 40
        c.totalCostLimit = 48 * 1024 * 1024
        return c
    }()

    private func cacheDirectory() -> URL {
        let base = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask).first!
        let dir = base.appendingPathComponent("DSHWorkspace/.generated-cache", isDirectory: true)
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        return dir
    }

    func cacheFileURL(for urlString: String) -> URL {
        let fileName = LocalDeliveryExtractor.imageCacheFileName(for: urlString)
        return cacheDirectory().appendingPathComponent(fileName)
    }

    func cachedImageSync(for urlString: String) -> (image: UIImage, fileURL: URL)? {
        let key = urlString as NSString
        let diskURL = cacheFileURL(for: urlString)
        if let hit = memCache.object(forKey: key) {
            return (hit, diskURL)
        }
        if urlString.hasPrefix("file://"), let u = URL(string: urlString) {
            let resolvedPath = SandboxPathResolver.resolvePath(u.path)
            if let img = UIImage(contentsOfFile: resolvedPath) {
                memCache.setObject(img, forKey: key)
                return (img, URL(fileURLWithPath: resolvedPath))
            }
        }
        if let data = try? Data(contentsOf: diskURL), let img = UIImage(data: data) {
            memCache.setObject(img, forKey: key)
            return (img, diskURL)
        }
        return nil
    }

    func loadImage(for urlString: String) async throws -> (image: UIImage, data: Data, fileURL: URL) {
        let key = urlString as NSString
        let diskURL = cacheFileURL(for: urlString)

        if urlString.hasPrefix("file://"), let u = URL(string: urlString) {
            let resolvedURL = URL(fileURLWithPath: SandboxPathResolver.resolvePath(u.path))
            let data = try Data(contentsOf: resolvedURL)
            guard let img = UIImage(data: data) else { throw URLError(.cannotDecodeContentData) }
            memCache.setObject(img, forKey: key)
            return (img, data, resolvedURL)
        }

        if let data = try? Data(contentsOf: diskURL), !data.isEmpty, let img = UIImage(data: data) {
            memCache.setObject(img, forKey: key)
            return (img, data, diskURL)
        }

        let data: Data
        if urlString.hasPrefix("data:image/"), let comma = urlString.firstIndex(of: ",") {
            let payload = String(urlString[urlString.index(after: comma)...])
            guard let decoded = Data(base64Encoded: payload, options: .ignoreUnknownCharacters), !decoded.isEmpty else {
                throw URLError(.cannotDecodeContentData)
            }
            data = decoded
        } else if let remoteURL = URL(string: urlString), (remoteURL.scheme == "https" || remoteURL.scheme == "http") {
            var req = URLRequest(url: remoteURL)
            req.timeoutInterval = 35
            let (fetched, resp) = try await URLSession.shared.data(for: req)
            guard let http = resp as? HTTPURLResponse, (200..<300).contains(http.statusCode), !fetched.isEmpty else {
                let code = (resp as? HTTPURLResponse)?.statusCode ?? 0
                throw NSError(domain: "DSHImage", code: code, userInfo: [NSLocalizedDescriptionKey: "图片加载失败 (HTTP \(code))"])
            }
            data = fetched
        } else {
            throw URLError(.badURL)
        }

        guard let img = UIImage(data: data) else {
            throw URLError(.cannotDecodeContentData)
        }
        try? data.write(to: diskURL, options: .atomic)
        memCache.setObject(img, forKey: key)
        return (img, data, diskURL)
    }
}

struct MarkdownGeneratedImageCard: View {
    let alt: String
    let urlString: String
    let accentColor: Color
    var boundWorkspaceName: String? = nil
    var onOpenFile: ((DeliveredFile) -> Void)? = nil
    var onSaveToWorkspace: ((Data, String) -> String?)? = nil
    var onShowToast: ((String) -> Void)? = nil

    @Environment(\.colorScheme) private var colorScheme
    @State private var loadedImage: UIImage?
    @State private var loadedData: Data?
    @State private var localFileURL: URL?
    @State private var loadError: String?
    @State private var isLoading = false
    @State private var savedToPhotos = false
    @State private var savedToWorkspace = false
    @State private var retryNonce = 0

    var body: some View {
        let dark = colorScheme == .dark
        VStack(alignment: .leading, spacing: 6) {
            if let img = loadedImage {
                ZStack(alignment: .bottomTrailing) {
                    Button {
                        if let fileURL = localFileURL {
                            let fileName = fileURL.lastPathComponent
                            onOpenFile?(
                                DeliveredFile(
                                    name: alt.isEmpty ? fileName : String(alt.prefix(28)) + "." + (fileURL.pathExtension.isEmpty ? "png" : fileURL.pathExtension),
                                    relativePath: fileName,
                                    sizeBytes: Int64(loadedData?.count ?? 0),
                                    kind: .image,
                                    localURLString: fileURL.absoluteString
                                )
                            )
                        }
                    } label: {
                        Image(uiImage: img)
                            .resizable()
                            .scaledToFit()
                            .frame(maxWidth: .infinity, maxHeight: 420)
                            .clipShape(RoundedRectangle(cornerRadius: 18, style: .continuous))
                            .overlay(
                                RoundedRectangle(cornerRadius: 18, style: .continuous)
                                    .strokeBorder(Color.primary.opacity(dark ? 0.14 : 0.08), lineWidth: 0.7)
                            )
                            .shadow(color: .black.opacity(dark ? 0.32 : 0.08), radius: 10, y: 3)
                    }
                    .buttonStyle(.plain)

                    // Floating Glass Quick Actions: Save to Photos & Save to Bound Workspace
                    HStack(spacing: 6) {
                        if let onSaveToWorkspace {
                            Button {
                                guard let data = loadedData ?? img.pngData() else { return }
                                let ext = localFileURL?.pathExtension.isEmpty == false ? localFileURL!.pathExtension : "png"
                                let name = "gen-\(Int(Date().timeIntervalSince1970)).\(ext)"
                                if onSaveToWorkspace(data, name) != nil {
                                    savedToWorkspace = true
                                    Task { try? await Task.sleep(for: .seconds(2.0)); savedToWorkspace = false }
                                }
                            } label: {
                                HStack(spacing: 4) {
                                    Image(systemName: savedToWorkspace ? "checkmark" : "folder.badge.plus")
                                        .font(.system(size: 11.5, weight: .semibold))
                                    Text(savedToWorkspace ? "已存入" : (boundWorkspaceName ?? "存工作区"))
                                        .font(.system(size: 11, weight: .semibold))
                                        .lineLimit(1)
                                }
                                .foregroundStyle(.white)
                                .padding(.horizontal, 10)
                                .padding(.vertical, 6)
                                .background(Capsule().fill(Color.black.opacity(0.62)))
                            }
                            .buttonStyle(.plain)
                        }

                        Button {
                            UIImageWriteToSavedPhotosAlbum(img, nil, nil, nil)
                            savedToPhotos = true
                            onShowToast?("已保存到系统相册")
                            Task { try? await Task.sleep(for: .seconds(2.0)); savedToPhotos = false }
                        } label: {
                            HStack(spacing: 4) {
                                Image(systemName: savedToPhotos ? "checkmark" : "square.and.arrow.down")
                                    .font(.system(size: 11.5, weight: .semibold))
                                Text(savedToPhotos ? "已保存" : "存相册")
                                    .font(.system(size: 11, weight: .semibold))
                            }
                            .foregroundStyle(.white)
                            .padding(.horizontal, 10)
                            .padding(.vertical, 6)
                            .background(Capsule().fill(Color.black.opacity(0.62)))
                        }
                        .buttonStyle(.plain)
                    }
                    .padding(10)
                }
            } else if let err = loadError {
                HStack(spacing: 10) {
                    Image(systemName: "photo.badge.exclamationmark")
                        .font(.title3)
                        .foregroundStyle(.orange)
                    VStack(alignment: .leading, spacing: 2) {
                        Text(alt.isEmpty ? "生成的图片暂不可用" : alt)
                            .font(.caption.weight(.medium))
                            .foregroundStyle(.primary)
                            .lineLimit(2)
                        Text(err)
                            .font(.caption2)
                            .foregroundStyle(.secondary)
                    }
                    Spacer()
                    Button("重试") {
                        loadError = nil
                        retryNonce += 1
                    }
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(accentColor)
                }
                .padding(12)
                .background(
                    RoundedRectangle(cornerRadius: 16, style: .continuous)
                        .fill(dark ? Color.white.opacity(0.06) : Color(hex: 0xF3F4F6))
                )
            } else {
                HStack(spacing: 10) {
                    ProgressView().controlSize(.small)
                    Text(alt.isEmpty ? "正在加载生成的图片…" : "正在加载图片：\(String(alt.prefix(24)))…")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                    Spacer()
                }
                .padding(.horizontal, 14)
                .padding(.vertical, 24)
                .background(
                    RoundedRectangle(cornerRadius: 16, style: .continuous)
                        .fill(dark ? Color.white.opacity(0.06) : Color(hex: 0xF3F4F6))
                )
            }
        }
        .task(id: "\(urlString)#\(retryNonce)") {
            if let hit = DshRemoteImageCache.shared.cachedImageSync(for: urlString) {
                loadedImage = hit.image
                localFileURL = hit.fileURL
                loadedData = try? Data(contentsOf: hit.fileURL)
                return
            }
            isLoading = true
            defer { isLoading = false }
            do {
                let res = try await DshRemoteImageCache.shared.loadImage(for: urlString)
                loadedImage = res.image
                loadedData = res.data
                localFileURL = res.fileURL
                loadError = nil
            } catch {
                loadError = error.localizedDescription
            }
        }
    }
}
#endif

#if canImport(UIKit)
/// Downsampled thumbnail cache backed by ImageIO (`CGImageSourceCreateThumbnailAtIndex`) so SwiftUI
/// never decodes full 12-48 MP camera JPEGs synchronously on the main thread inside `body`.
final class DshThumbnailCache: @unchecked Sendable {
    static let shared = DshThumbnailCache()
    private let cache: NSCache<NSString, UIImage> = {
        let c = NSCache<NSString, UIImage>()
        c.countLimit = 80
        c.totalCostLimit = 24 * 1024 * 1024
        return c
    }()

    func thumbnail(forPath path: String, maxPixelSize: CGFloat = 320) -> UIImage? {
        guard !path.isEmpty else { return nil }
        let key = "\(path)#\(Int(maxPixelSize))" as NSString
        if let hit = cache.object(forKey: key) { return hit }
        let url = URL(fileURLWithPath: path)
        guard let source = CGImageSourceCreateWithURL(url as CFURL, nil) else {
            return nil
        }
        let img = decodeThumbnail(from: source, maxPixelSize: maxPixelSize)
        if let img {
            cache.setObject(img, forKey: key, cost: estimatedBytes(img))
        }
        return img
    }

    func cachedThumbnail(forKey cacheKey: String, maxPixelSize: CGFloat = 144) -> UIImage? {
        let key = "\(cacheKey)#\(Int(maxPixelSize))" as NSString
        return cache.object(forKey: key)
    }

    func thumbnailAsync(
        forURL url: URL,
        scopeRoot: URL? = nil,
        isSecurityScoped: Bool = false,
        cacheKey: String,
        maxPixelSize: CGFloat = 144
    ) async -> UIImage? {
        let key = "\(cacheKey)#\(Int(maxPixelSize))" as NSString
        if let hit = cache.object(forKey: key) { return hit }
        return await Task.detached(priority: .utility) { [weak self] in
            guard let self else { return nil }
            let scopeTarget = scopeRoot ?? url
            let started = isSecurityScoped ? scopeTarget.startAccessingSecurityScopedResource() : false
            defer { if started { scopeTarget.stopAccessingSecurityScopedResource() } }
            guard let source = CGImageSourceCreateWithURL(url as CFURL, nil) else {
                return nil
            }
            let img = self.decodeThumbnail(from: source, maxPixelSize: maxPixelSize)
            if let img {
                self.cache.setObject(img, forKey: key, cost: self.estimatedBytes(img))
            }
            return img
        }.value
    }

    func thumbnail(forData data: Data, cacheKey: String, maxPixelSize: CGFloat = 144) -> UIImage? {
        guard !data.isEmpty else { return nil }
        let key = "\(cacheKey)#\(Int(maxPixelSize))" as NSString
        if let hit = cache.object(forKey: key) { return hit }
        guard let source = CGImageSourceCreateWithData(data as CFData, nil) else {
            return nil
        }
        let img = decodeThumbnail(from: source, maxPixelSize: maxPixelSize)
        if let img {
            cache.setObject(img, forKey: key, cost: estimatedBytes(img))
        }
        return img
    }

    private func decodeThumbnail(from source: CGImageSource, maxPixelSize: CGFloat) -> UIImage? {
        let options: [CFString: Any] = [
            kCGImageSourceCreateThumbnailFromImageAlways: true,
            kCGImageSourceCreateThumbnailWithTransform: true,
            kCGImageSourceShouldCacheImmediately: true,
            kCGImageSourceThumbnailMaxPixelSize: max(32, Int(maxPixelSize)),
        ]
        guard let cgImage = CGImageSourceCreateThumbnailAtIndex(source, 0, options as CFDictionary) else {
            return nil
        }
        return UIImage(cgImage: cgImage)
    }

    private func estimatedBytes(_ img: UIImage) -> Int {
        guard let cg = img.cgImage else { return 64 * 1024 }
        return max(16 * 1024, cg.bytesPerRow * cg.height)
    }
}
#endif

func formatCompactTokens(_ tokens: Int) -> String {
    if tokens >= 1_000_000 { return String(format: "%.1fM tok", Double(tokens) / 1_000_000.0) }
    if tokens >= 1_000 { return String(format: "%.1fK tok", Double(tokens) / 1_000.0) }
    return "\(tokens) tok"
}

