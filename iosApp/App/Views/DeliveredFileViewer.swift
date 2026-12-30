import AVFoundation
import AVKit
import DSHarnessCore
import PDFKit
import QuickLook
import SwiftUI
import WebKit
#if canImport(UIKit)
import UIKit
#endif

/// Full Android-parity In-App Delivered File Viewer Suite (zero external app jumps):
/// - HTML: debounced `WKWebView` with Render ↔ Source toggle & blank-page self-heal
/// - SVG: `WKWebView` with Light / Dark / Checkerboard background switcher & Render ↔ Source toggle
/// - PDF: native `PDFKit` (`PDFView`) continuous paginated viewer with pinch-zoom
/// - Office: native `QuickLook` (`QLPreviewController`)
/// - ZIP Archive: built-in central-directory entry inspector
/// - Image: pinch-zoom, double-tap zoom, 90° rotate & Save to Photos
/// - Audio: dedicated waveform player card with persistent `@State` AVPlayer (play/pause, ±10s, scrub, speed)
/// - Video: persistent `@State` `AVPlayer` with `VideoPlayer`
/// - CSV: RFC-4180 parser (handles quoted commas & escaped quotes) + Table ↔ Source toggle
/// - Code / Markdown: line numbers, soft-wrap toggle, Markdown Render ↔ Source toggle, 1-tap copy & ShareLink
struct DeliveredFileViewer: View {
    let file: DeliveredFile
    @Environment(AppStore.self) private var store
    @Environment(\.dismiss) private var dismiss
    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.openURL) private var openURL
    @State private var showSource = false
    @State private var toastMessage: String? = nil
    @State private var svgBgMode: Int = 0 // 0=light, 1=dark, 2=checker
    @State private var imageScale: CGFloat = 1.0
    @State private var imageRotation: Double = 0
    #if canImport(UIKit)
    @State private var loadedPreviewImage: UIImage?
    @State private var isLoadingPreviewImage = false
    #endif
    @State private var softWrap = true
    @State private var copied = false
    @State private var savedPhoto = false
    @State private var mediaPlayer: AVPlayer?
    @State private var isPlayingAudio = false
    @State private var audioRate: Float = 1.0
    @State private var useSystemQuickLook = false
    @State private var parsedOffice: ParsedOfficeDocument?
    @State private var selectedSheetIdx = 0
    @State private var selectedSlideIdx = 0

    private var fileURL: URL? {
        file.resolvedLocalURL
    }

    @State private var loadedText = ""
    @State private var officeFailed = false
    @State private var entries: [(name: String, size: Int64)] = []

    private var textContent: String {
        if let inline = file.inlineContent { return inline }
        if file.kind == .office, let plain = parsedOffice?.plainText, !plain.isEmpty { return plain }
        return loadedText
    }

    var body: some View {
        NavigationStack {
            ZStack {
                DshAuroraBackdrop(theme: store.visualTheme, accent: store.activeAccent)

                Group {
                    switch file.kind {
                    case .html:
                        if showSource {
                            codeScrollView(textContent)
                        } else {
                            DebouncedHTMLWebView(html: textContent, fileURL: fileURL, isSVG: false, svgBgMode: 0)
                                .ignoresSafeArea(edges: .bottom)
                        }
                    case .svg:
                        if showSource {
                            codeScrollView(textContent)
                        } else {
                            VStack(spacing: 0) {
                                HStack(spacing: 8) {
                                    Text(store.t("背景底色")).font(.caption).foregroundStyle(.secondary)
                                    Picker("", selection: $svgBgMode) {
                                        Text(store.t("浅色")).tag(0)
                                        Text(store.t("深色")).tag(1)
                                        Text(store.t("透明格")).tag(2)
                                    }
                                    .pickerStyle(.segmented)
                                    .frame(maxWidth: 210)
                                    Spacer()
                                }
                                .padding(.horizontal, 16)
                                .padding(.vertical, 8)
                                DebouncedHTMLWebView(html: textContent, fileURL: fileURL, isSVG: true, svgBgMode: svgBgMode)
                                    .ignoresSafeArea(edges: .bottom)
                            }
                        }
                    case .pdf:
                        if let url = fileURL {
                            PDFKitViewer(url: url).ignoresSafeArea(edges: .bottom)
                        } else {
                            ContentUnavailableView(store.t("无法加载 PDF 文档"), systemImage: "doc.richtext")
                        }
                    case .office:
                        if useSystemQuickLook, let url = fileURL {
                            QuickLookPreviewBridge(url: url).ignoresSafeArea(edges: .bottom)
                        } else if officeFailed {
                            ContentUnavailableView(store.t("无法预览该办公文档"), systemImage: "doc.text.magnifyingglass")
                        } else if let parsed = parsedOffice {
                            officeDocumentReaderView(parsed)
                        } else if let url = fileURL {
                            VStack(spacing: 12) {
                                ProgressView()
                                Text(store.t("正在解析办公文档…"))
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                            }
                            .task(id: url.path) {
                                let name = file.name
                                let loaded: ParsedOfficeDocument? = await Task.detached(priority: .userInitiated) {
                                    guard let data = try? Data(contentsOf: url) else { return nil }
                                    return OfficeDocumentParser.parse(data: data, fileName: name)
                                }.value
                                officeFailed = loaded == nil
                                parsedOffice = loaded
                                selectedSheetIdx = 0
                                selectedSlideIdx = 0
                            }
                        } else {
                            ContentUnavailableView(store.t("无法预览该办公文档"), systemImage: "doc.text.magnifyingglass")
                        }
                    case .archive:
                        if let url = fileURL {
                            zipArchiveView(url: url)
                        } else {
                            ContentUnavailableView(store.t("无法读取压缩包"), systemImage: "doc.zipper")
                        }
                    case .image:
                        imageZoomView
                    case .video:
                        if let player = mediaPlayer {
                            VideoPlayer(player: player)
                                .ignoresSafeArea(edges: .bottom)
                        } else {
                            ContentUnavailableView(store.t("无法加载视频文件"), systemImage: "play.slash")
                        }
                    case .audio:
                        audioPlayerCardView
                    case .csv:
                        if showSource {
                            codeScrollView(textContent)
                        } else {
                            csvTableView(textContent)
                        }
                    case .markdown:
                        if showSource {
                            codeScrollView(textContent)
                        } else {
                            ScrollView {
                                RichMarkdownView(
                                    markdown: textContent,
                                    theme: store.visualTheme,
                                    accentColor: Color(dsh: store.activeAccent.seedColor(dark: colorScheme == .dark)),
                                    isStreaming: false,
                                    onOpenLink: { url in openURL(url) },
                                    onShowToast: { msg in
                                        toastMessage = msg
                                        Task { @MainActor in
                                            try? await Task.sleep(for: .seconds(1.8))
                                            if toastMessage == msg { toastMessage = nil }
                                        }
                                    }
                                )
                                .frame(maxWidth: .infinity, alignment: .leading)
                                .padding(16)
                            }
                        }
                    case .code, .text:
                        codeScrollView(textContent)
                    case .binary:
                        if let url = fileURL {
                            QuickLookPreviewBridge(url: url).ignoresSafeArea(edges: .bottom)
                        } else {
                            codeScrollView(String(format: store.t("（二进制文件：%@）"), "\(file.formattedSize)"))
                        }
                    }
                }

                if let toastMessage {
                    VStack {
                        Spacer()
                        Text(toastMessage)
                            .font(.caption.weight(.semibold))
                            .foregroundStyle(.white)
                            .padding(.horizontal, 14)
                            .padding(.vertical, 8)
                            .background(Capsule().fill(Color.black.opacity(0.76)))
                            .padding(.bottom, 24)
                    }
                    .transition(.opacity.combined(with: .move(edge: .bottom)))
                    .allowsHitTesting(false)
                }
            }
            .task(id: fileURL) {
                loadedText = ""
                guard file.inlineContent == nil, let url = fileURL,
                      [.markdown, .code, .text, .html, .svg, .csv].contains(file.kind) else { return }
                do {
                    loadedText = try await Task.detached {
                        let handle = try FileHandle(forReadingFrom: url)
                        defer { try? handle.close() }
                        return String(decoding: try handle.read(upToCount: 2 * 1024 * 1024) ?? Data(), as: UTF8.self)
                    }.value
                } catch {
                    loadedText = error.localizedDescription
                }
            }
            .navigationTitle(file.name)
            .navigationBarTitleDisplayMode(.inline)
            .onAppear {
                if (file.kind == .video || file.kind == .audio), let url = fileURL, mediaPlayer == nil {
                    mediaPlayer = AVPlayer(url: url)
                }
            }
            .onDisappear {
                mediaPlayer?.pause()
            }
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    Button(store.t("关闭")) { dismiss() }
                }
                ToolbarItemGroup(placement: .topBarTrailing) {
                    if file.kind == .office && fileURL != nil {
                        Button {
                            withAnimation(.snappy) { useSystemQuickLook.toggle() }
                        } label: {
                            Image(systemName: useSystemQuickLook ? "doc.text.magnifyingglass" : "rectangle.expand.vertical")
                        }
                        .accessibilityLabel(useSystemQuickLook ? store.t("内置阅读") : store.t("系统 QuickLook"))
                    }
                    if file.kind == .html || file.kind == .svg || file.kind == .csv || file.kind == .markdown {
                        Button {
                            withAnimation(.snappy) { showSource.toggle() }
                        } label: {
                            Image(systemName: showSource ? "eye" : "chevron.left.forwardslash.chevron.right")
                        }
                        .accessibilityLabel(showSource ? store.t("渲染预览") : store.t("查看源码"))
                    }
                    if file.kind == .code || file.kind == .text || showSource {
                        Button {
                            softWrap.toggle()
                        } label: {
                            Image(systemName: softWrap ? "text.alignleft" : "arrow.right.to.line")
                        }
                    }
                    if file.kind == .image {
                        Button {
                            withAnimation(.snappy) { imageRotation = (imageRotation + 90).truncatingRemainder(dividingBy: 360) }
                        } label: {
                            Image(systemName: "rotate.right")
                        }
                        Button {
                            saveImageToPhotos()
                        } label: {
                            Image(systemName: savedPhoto ? "checkmark" : "square.and.arrow.down")
                        }
                    }
                    if !textContent.isEmpty {
                        Button {
                            #if os(iOS)
                            UIPasteboard.general.string = textContent
                            #endif
                            copied = true
                        } label: {
                            Image(systemName: copied ? "checkmark" : "doc.on.doc")
                        }
                    }
                    if let url = fileURL {
                        ShareLink(item: url) {
                            Image(systemName: "square.and.arrow.up")
                        }
                    }
                }
            }
        }
    }

    private func codeScrollView(_ text: String) -> some View {
        let lines = text.components(separatedBy: .newlines)
        return ScrollView(softWrap ? [.vertical] : [.vertical, .horizontal]) {
            LazyVStack(alignment: .leading, spacing: 2) {
                ForEach(Array(lines.enumerated()), id: \.offset) { idx, line in
                    HStack(alignment: .top, spacing: 10) {
                        Text("\(idx + 1)")
                            .font(.system(size: 11, design: .monospaced))
                            .foregroundStyle(.tertiary)
                            .frame(minWidth: 32, alignment: .trailing)
                        Text(line.isEmpty ? " " : line)
                            .font(.system(.footnote, design: .monospaced))
                            .textSelection(.enabled)
                            .fixedSize(horizontal: !softWrap, vertical: true)
                    }
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(14)
        }
    }

    /// RFC-4180 compliant CSV parser (handles quoted cells containing commas and escaped `""`).
    private func parseRFC4180CSV(_ csv: String) -> [[String]] {
        var rows: [[String]] = []
        var row: [String] = []
        var cell = ""
        var inQuotes = false
        let chars = Array(csv)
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
                } else if ch == "," {
                    row.append(cell)
                    cell = ""
                } else if ch == "\r" || ch == "\n" {
                    if ch == "\r" && i + 1 < chars.count && chars[i + 1] == "\n" { i += 1 }
                    row.append(cell)
                    cell = ""
                    if !row.allSatisfy({ $0.isEmpty }) { rows.append(row) }
                    row = []
                    if rows.count >= 250 { break }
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

    private func csvTableView(_ csv: String) -> some View {
        let rows = parseRFC4180CSV(csv)
        return officeSheetGridView(rows: rows)
    }

    // MARK: - Rich In-App Office Document Reader (Word / PPT / Excel)

    @ViewBuilder
    private func officeDocumentReaderView(_ doc: ParsedOfficeDocument) -> some View {
        switch doc.type {
        case .word:
            if let html = doc.htmlSource, !html.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                DebouncedHTMLWebView(html: html, fileURL: fileURL, isSVG: false, svgBgMode: 0)
                    .ignoresSafeArea(edges: .bottom)
            } else {
                officeWordBlocksView(doc)
            }
        case .presentation:
            officeSlideDeckView(doc)
        case .spreadsheet:
            officeSpreadsheetView(doc)
        }
    }

    private func officeWordBlocksView(_ doc: ParsedOfficeDocument) -> some View {
        let accent = Color(dsh: store.activeAccent.seed)
        return ScrollView {
            VStack(alignment: .leading, spacing: 12) {
                HStack(spacing: 8) {
                    Image(systemName: "doc.richtext.fill")
                        .foregroundStyle(Color(hex: 0x2563EB))
                    Text(doc.formatBadge)
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(.secondary)
                    Spacer()
                    Text(file.formattedSize)
                        .font(.caption2)
                        .foregroundStyle(.tertiary)
                }
                .padding(.bottom, 4)

                if doc.wordBlocks.isEmpty {
                    ContentUnavailableView(store.t("文档暂无可显示文本内容"), systemImage: "doc.text")
                        .padding(.vertical, 40)
                } else {
                    ForEach(doc.wordBlocks) { block in
                        switch block {
                        case let .heading(_, level, text):
                            Text(text)
                                .font(level <= 1 ? .title3.weight(.bold) : (level == 2 ? .headline.weight(.semibold) : .subheadline.weight(.semibold)))
                                .foregroundStyle(level <= 1 ? .primary : (level == 2 ? accent : .primary.opacity(0.9)))
                                .padding(.top, level <= 1 ? 8 : 4)
                                .textSelection(.enabled)
                        case let .paragraph(_, text):
                            Text(text)
                                .font(.body)
                                .lineSpacing(5)
                                .foregroundStyle(.primary.opacity(0.92))
                                .textSelection(.enabled)
                        case let .bullet(_, text):
                            HStack(alignment: .top, spacing: 8) {
                                Text("•")
                                    .font(.body.weight(.bold))
                                    .foregroundStyle(accent)
                                Text(text)
                                    .font(.body)
                                    .lineSpacing(4)
                                    .foregroundStyle(.primary.opacity(0.92))
                                    .textSelection(.enabled)
                            }
                            .padding(.leading, 6)
                        case let .table(_, rows):
                            officeSheetGridView(rows: rows, compact: true)
                                .frame(maxWidth: .infinity, alignment: .leading)
                                .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                                .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).strokeBorder(Color.primary.opacity(0.10), lineWidth: 0.75))
                        case .divider:
                            Divider().padding(.vertical, 4)
                        }
                    }
                }
            }
            .padding(20)
            .frame(maxWidth: .infinity, alignment: .leading)
            .dshGlassCard(cornerRadius: 22, theme: store.visualTheme, intensity: store.glassIntensity)
            .padding(14)
        }
    }

    private func officeSlideDeckView(_ doc: ParsedOfficeDocument) -> some View {
        let slides = doc.slides
        let accent = Color(dsh: store.activeAccent.seed)
        return VStack(spacing: 12) {
            if slides.isEmpty {
                ContentUnavailableView(store.t("演示文稿暂无幻灯片内容"), systemImage: "rectangle.on.rectangle.angled")
            } else {
                let safeIdx = min(max(0, selectedSlideIdx), slides.count - 1)
                HStack {
                    Label(doc.formatBadge, systemImage: "rectangle.on.rectangle.angled")
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(.orange)
                    Spacer()
                    Text(String(format: store.t("第 %@ / %@ 页"), "\(safeIdx + 1)", "\(slides.count)"))
                        .font(.caption.weight(.semibold).monospacedDigit())
                        .foregroundStyle(.secondary)
                        .padding(.horizontal, 10)
                        .padding(.vertical, 4)
                        .background(Capsule().fill(Color.primary.opacity(0.07)))
                }
                .padding(.horizontal, 16)
                .padding(.top, 8)

                TabView(selection: $selectedSlideIdx) {
                    ForEach(Array(slides.enumerated()), id: \.offset) { idx, slide in
                        ScrollView {
                            VStack(alignment: .leading, spacing: 14) {
                                // 16:9 Slide Card
                                VStack(alignment: .leading, spacing: 12) {
                                    RoundedRectangle(cornerRadius: 2)
                                        .fill(idx == 0 ? Color(hex: 0x38BDF8) : Color(hex: 0x2563EB))
                                        .frame(height: 5)

                                    Text(slide.title)
                                        .font(idx == 0 ? .title2.weight(.bold) : .headline.weight(.bold))
                                        .foregroundStyle(idx == 0 ? .white : .primary)
                                        .textSelection(.enabled)

                                    if !slide.bullets.isEmpty {
                                        VStack(alignment: .leading, spacing: 8) {
                                            ForEach(Array(slide.bullets.enumerated()), id: \.offset) { _, item in
                                                HStack(alignment: .top, spacing: 8) {
                                                    Circle()
                                                        .fill(idx == 0 ? Color(hex: 0x38BDF8) : accent)
                                                        .frame(width: 6, height: 6)
                                                        .padding(.top, 7)
                                                    Text(item.hasPrefix("• ") ? String(item.dropFirst(2)) : item)
                                                        .font(.subheadline)
                                                        .lineSpacing(4)
                                                        .foregroundStyle(idx == 0 ? Color.white.opacity(0.90) : .primary.opacity(0.90))
                                                        .textSelection(.enabled)
                                                }
                                            }
                                        }
                                    }

                                    ForEach(Array(slide.tables.enumerated()), id: \.offset) { _, tbl in
                                        officeSheetGridView(rows: tbl, compact: true)
                                            .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                                    }

                                    Spacer(minLength: 10)
                                    HStack {
                                        Spacer()
                                        Text("\(idx + 1) / \(slides.count)")
                                            .font(.caption2.monospacedDigit())
                                            .foregroundStyle(idx == 0 ? Color.white.opacity(0.55) : .secondary)
                                    }
                                }
                                .padding(18)
                                .frame(maxWidth: .infinity, minHeight: 240, alignment: .topLeading)
                                .background(
                                    RoundedRectangle(cornerRadius: 20, style: .continuous)
                                        .fill(idx == 0 ? Color(hex: 0x0F172A) : Color(.secondarySystemBackground))
                                )
                                .overlay(
                                    RoundedRectangle(cornerRadius: 20, style: .continuous)
                                        .strokeBorder(Color.primary.opacity(0.10), lineWidth: 0.75)
                                )
                                .shadow(color: .black.opacity(0.08), radius: 12, y: 4)

                                if let notes = slide.notes, !notes.isEmpty {
                                    VStack(alignment: .leading, spacing: 6) {
                                        Label(store.t("演讲者备注"), systemImage: "text.bubble")
                                            .font(.caption.weight(.semibold))
                                            .foregroundStyle(accent)
                                        Text(notes)
                                            .font(.caption)
                                            .foregroundStyle(.secondary)
                                            .textSelection(.enabled)
                                    }
                                    .padding(14)
                                    .frame(maxWidth: .infinity, alignment: .leading)
                                    .dshGlassCard(cornerRadius: 16, theme: store.visualTheme, intensity: store.glassIntensity)
                                }
                            }
                            .padding(.horizontal, 16)
                            .padding(.vertical, 6)
                        }
                        .tag(idx)
                    }
                }
                #if os(iOS)
                .tabViewStyle(.page(indexDisplayMode: .never))
                #endif

                if slides.count > 1 {
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 8) {
                            ForEach(Array(slides.enumerated()), id: \.offset) { idx, s in
                                let active = idx == safeIdx
                                Button {
                                    withAnimation(.snappy) { selectedSlideIdx = idx }
                                } label: {
                                    VStack(alignment: .leading, spacing: 2) {
                                        Text("P\(idx + 1)")
                                            .font(.caption2.weight(.bold).monospacedDigit())
                                            .foregroundStyle(active ? .white : accent)
                                        Text(s.title)
                                            .font(.caption2)
                                            .foregroundStyle(active ? .white.opacity(0.92) : .secondary)
                                            .lineLimit(1)
                                    }
                                    .padding(.horizontal, 10)
                                    .padding(.vertical, 6)
                                    .frame(width: 96, alignment: .leading)
                                    .background(
                                        RoundedRectangle(cornerRadius: 12, style: .continuous)
                                            .fill(active ? accent : Color.primary.opacity(0.06))
                                    )
                                }
                                .buttonStyle(.plain)
                            }
                        }
                        .padding(.horizontal, 16)
                    }
                    .padding(.bottom, 10)
                }
            }
        }
    }

    private func officeSpreadsheetView(_ doc: ParsedOfficeDocument) -> some View {
        let sheets = doc.sheets
        let accent = Color(dsh: store.activeAccent.seed)
        return VStack(spacing: 0) {
            if sheets.isEmpty {
                ContentUnavailableView(store.t("表格暂无数据"), systemImage: "tablecells")
            } else {
                let safeIdx = min(max(0, selectedSheetIdx), sheets.count - 1)
                let sheet = sheets[safeIdx]
                HStack(spacing: 8) {
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 8) {
                            ForEach(Array(sheets.enumerated()), id: \.offset) { idx, s in
                                let active = idx == safeIdx
                                Button {
                                    withAnimation(.snappy) { selectedSheetIdx = idx }
                                } label: {
                                    Text(s.name)
                                        .font(.caption.weight(active ? .semibold : .medium))
                                        .foregroundStyle(active ? .white : .primary)
                                        .padding(.horizontal, 12)
                                        .padding(.vertical, 6)
                                        .background(Capsule().fill(active ? accent : Color.primary.opacity(0.07)))
                                }
                                .buttonStyle(.plain)
                            }
                        }
                    }
                    Text(String(format: store.t("%@ 行 × %@ 列"), "\(sheet.rows.count)", "\(sheet.columnCount)"))
                        .font(.caption2.monospacedDigit())
                        .foregroundStyle(.secondary)
                        .fixedSize()
                }
                .padding(.horizontal, 14)
                .padding(.vertical, 8)

                officeSheetGridView(rows: sheet.rows)
            }
        }
    }

    private func officeSheetGridView(rows: [[String]], compact: Bool = false) -> some View {
        let colCount = max(1, rows.map(\.count).max() ?? 1)
        return ScrollView([.vertical, .horizontal]) {
            VStack(alignment: .leading, spacing: 1) {
                if !compact {
                    // Column letter header ruler (A, B, C...)
                    HStack(spacing: 1) {
                        Text("#")
                            .font(.caption2.weight(.semibold).monospacedDigit())
                            .foregroundStyle(.secondary)
                            .frame(width: 36, height: 24)
                            .background(Color.primary.opacity(0.06))
                        ForEach(0..<colCount, id: \.self) { cIdx in
                            Text(OfficeDocumentGenerator.excelColumnLetter(cIdx))
                                .font(.caption2.weight(.semibold).monospacedDigit())
                                .foregroundStyle(.secondary)
                                .frame(minWidth: 112, minHeight: 24, alignment: .center)
                                .background(Color.primary.opacity(0.06))
                        }
                    }
                }
                ForEach(Array(rows.enumerated()), id: \.offset) { rIdx, cols in
                    HStack(spacing: 1) {
                        if !compact {
                            Text("\(rIdx + 1)")
                                .font(.caption2.monospacedDigit())
                                .foregroundStyle(.secondary)
                                .frame(width: 36, alignment: .center)
                                .padding(.vertical, 8)
                                .background(Color.primary.opacity(0.05))
                        }
                        ForEach(0..<colCount, id: \.self) { cIdx in
                            let cell = cIdx < cols.count ? cols[cIdx] : ""
                            Text(cell)
                                .font(rIdx == 0 ? .caption.weight(.bold) : .caption)
                                .foregroundStyle(rIdx == 0 ? Color.white : Color.primary)
                                .padding(.horizontal, 10)
                                .padding(.vertical, 8)
                                .frame(minWidth: compact ? 92 : 112, alignment: .leading)
                                .background(
                                    rIdx == 0
                                        ? Color(hex: 0x1D4ED8)
                                        : (rIdx % 2 == 0 ? Color.primary.opacity(0.045) : Color.primary.opacity(0.015))
                                )
                                .textSelection(.enabled)
                        }
                    }
                }
            }
            .padding(compact ? 0 : 12)
        }
    }

    private var audioPlayerCardView: some View {
        let accent = Color(dsh: store.activeAccent.seed)
        return VStack(spacing: 24) {
            Spacer()
            VStack(spacing: 18) {
                ZStack {
                    Circle()
                        .fill(accent.opacity(0.14))
                        .frame(width: 116, height: 116)
                    Image(systemName: isPlayingAudio ? "waveform" : "music.note")
                        .font(.system(size: 46, weight: .semibold))
                        .foregroundStyle(accent)
                        .symbolEffect(.variableColor.iterative, isActive: isPlayingAudio)
                }
                Text(file.name)
                    .font(.headline)
                    .multilineTextAlignment(.center)
                Text(file.formattedSize)
                    .font(.caption)
                    .foregroundStyle(.secondary)

                HStack(spacing: 24) {
                    Button {
                        seekAudio(by: -10)
                    } label: {
                        Image(systemName: "gobackward.10").font(.title2)
                    }
                    Button {
                        guard let player = mediaPlayer else { return }
                        if isPlayingAudio {
                            player.pause()
                            isPlayingAudio = false
                        } else {
                            player.play()
                            player.rate = audioRate
                            isPlayingAudio = true
                        }
                    } label: {
                        Image(systemName: isPlayingAudio ? "pause.circle.fill" : "play.circle.fill")
                            .font(.system(size: 54))
                            .foregroundStyle(accent)
                    }
                    Button {
                        seekAudio(by: 10)
                    } label: {
                        Image(systemName: "goforward.10").font(.title2)
                    }
                }

                Button(String(format: store.t("倍速 %@"), "\(String(format: "%.1f×", audioRate))")) {
                    audioRate = audioRate == 1.0 ? 1.5 : (audioRate == 1.5 ? 2.0 : 1.0)
                    if isPlayingAudio { mediaPlayer?.rate = audioRate }
                }
                .font(.caption.weight(.semibold))
                .buttonStyle(.bordered)
            }
            .padding(28)
            .frame(maxWidth: .infinity)
            .dshGlassCard(cornerRadius: 26, theme: store.visualTheme, intensity: store.glassIntensity)
            .padding(.horizontal, 24)
            Spacer()
        }
    }

    private func seekAudio(by deltaSeconds: Double) {
        guard let player = mediaPlayer else { return }
        let cur = player.currentTime().seconds
        let next = max(0, cur + deltaSeconds)
        player.seek(to: CMTime(seconds: next, preferredTimescale: 600))
    }

    @ViewBuilder
    private var imageZoomView: some View {
        #if canImport(UIKit)
        Group {
            if let uiImg = loadedPreviewImage {
                GeometryReader { geo in
                    ScrollView([.horizontal, .vertical], showsIndicators: false) {
                        Image(uiImage: uiImg)
                            .resizable()
                            .scaledToFit()
                            .frame(
                                width: max(geo.size.width * imageScale, geo.size.width),
                                height: max(geo.size.height * imageScale, geo.size.height)
                            )
                            .rotationEffect(.degrees(imageRotation))
                            .gesture(
                                MagnifyGesture()
                                    .onChanged { val in
                                        imageScale = min(max(val.magnification, 1.0), 5.0)
                                    }
                            )
                            .onTapGesture(count: 2) {
                                withAnimation(.snappy) { imageScale = imageScale > 1.2 ? 1.0 : 2.5 }
                            }
                    }
                }
            } else if isLoadingPreviewImage {
                ProgressView()
            } else {
                ContentUnavailableView(store.t("无法解码图片"), systemImage: "photo.badge.exclamationmark")
            }
        }
        .task(id: file.id) {
            guard let url = fileURL else {
                loadedPreviewImage = nil
                return
            }
            isLoadingPreviewImage = true
            let img: UIImage? = await Task.detached(priority: .userInitiated) {
                guard let data = try? Data(contentsOf: url) else { return nil }
                return UIImage(data: data)
            }.value
            loadedPreviewImage = img
            isLoadingPreviewImage = false
        }
        #endif
    }

    private func saveImageToPhotos() {
        #if canImport(UIKit)
        if let img = loadedPreviewImage {
            savePhoto(img, report: { store.showToast($0) }) {
                savedPhoto = true
                store.showToast(store.t("已保存到系统相册"))
            }
            return
        }
        guard let url = fileURL else { return }
        Task {
            let img: UIImage? = await Task.detached(priority: .userInitiated) {
                guard let data = try? Data(contentsOf: url) else { return nil }
                return UIImage(data: data)
            }.value
            guard let img else { return }
            savePhoto(img, report: { store.showToast($0) }) {
                savedPhoto = true
                store.showToast(store.t("已保存到系统相册"))
            }
        }
        #endif
    }

    /// Lightweight ZIP central-directory reader (pure Swift, zero external dependencies).
    private func zipArchiveView(url: URL) -> some View {
        return List {
            Section(String(format: store.t("压缩包内容（%@ 项）"), "\(entries.count)")) {
                if entries.isEmpty {
                    Text(store.t("未能读取压缩包条目或文件为空")).foregroundStyle(.secondary)
                } else {
                    ForEach(Array(entries.enumerated()), id: \.offset) { _, item in
                        HStack {
                            Image(systemName: item.name.hasSuffix("/") ? "folder.fill" : "doc.fill")
                                .foregroundStyle(item.name.hasSuffix("/") ? .blue : .secondary)
                            Text(item.name).font(.footnote)
                            Spacer()
                            if item.size > 0 {
                                Text(ByteCountFormatter.string(fromByteCount: item.size, countStyle: .file))
                                    .font(.caption2)
                                    .foregroundStyle(.secondary)
                            }
                        }
                    }
                }
            }
        }
        .scrollContentBackground(.hidden)
        .task(id: url) {
            do {
                entries = try await Task.detached {
                    MiniZipReader.entryNames(from: try Data(contentsOf: url, options: .mappedIfSafe))
                }.value
            } catch {
                store.showToast(error.localizedDescription)
            }
        }
    }
}

// MARK: - Debounced HTML & SVG WKWebView (No Reload on SwiftUI Re-render!)

private struct DebouncedHTMLWebView: UIViewRepresentable {
    let html: String
    let fileURL: URL?
    let isSVG: Bool
    let svgBgMode: Int

    func makeCoordinator() -> Coordinator { Coordinator() }

    final class Coordinator {
        var lastSignature: String = ""
    }

    func makeUIView(context: Context) -> WKWebView {
        let config = WKWebViewConfiguration()
        config.allowsInlineMediaPlayback = true
        let web = WKWebView(frame: .zero, configuration: config)
        web.isOpaque = false
        web.backgroundColor = .clear
        return web
    }

    func updateUIView(_ webView: WKWebView, context: Context) {
        let sig = "\(html.hashValue)|\(fileURL?.absoluteString ?? "")|\(isSVG)|\(svgBgMode)"
        guard context.coordinator.lastSignature != sig else { return }
        context.coordinator.lastSignature = sig

        if isSVG {
            let bgCSS: String = switch svgBgMode {
            case 1: "#111827"
            case 2: "repeating-conic-gradient(#d1d5db 0% 25%, #f9fafb 0% 50%) 50% / 18px 18px"
            default: "#ffffff"
            }
            let wrapped = """
            <!doctype html><html><head><meta name="viewport" content="width=device-width,initial-scale=1.0,maximum-scale=5.0">
            <style>html,body{margin:0;padding:16px;min-height:100vh;display:flex;align-items:center;justify-content:center;background:\(bgCSS);}svg{max-width:100%;height:auto;}</style>
            </head><body>\(html)</body></html>
            """
            webView.loadHTMLString(wrapped, baseURL: fileURL?.deletingLastPathComponent())
        } else if !html.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            let safeHtml = ensureViewport(html)
            webView.loadHTMLString(safeHtml, baseURL: fileURL?.deletingLastPathComponent())
        } else if let fileURL {
            webView.loadFileURL(fileURL, allowingReadAccessTo: fileURL.deletingLastPathComponent())
        }
    }

    private func ensureViewport(_ raw: String) -> String {
        if raw.lowercased().contains("<html") { return raw }
        return """
        <!doctype html>
        <html><head><meta name="viewport" content="width=device-width, initial-scale=1.0">
        <style>body{font-family:-apple-system,sans-serif;margin:16px;}</style></head>
        <body>\(raw)</body></html>
        """
    }
}

// MARK: - Native PDFKit & QuickLook Bridges

private struct PDFKitViewer: UIViewRepresentable {
    let url: URL
    func makeUIView(context: Context) -> PDFView {
        let v = PDFView()
        v.autoScales = true
        v.displayMode = .singlePageContinuous
        v.displayDirection = .vertical
        v.document = PDFDocument(url: url)
        return v
    }
    func updateUIView(_ uiView: PDFView, context: Context) {
        if uiView.document?.documentURL != url {
            uiView.document = PDFDocument(url: url)
        }
    }
}

private struct QuickLookPreviewBridge: UIViewControllerRepresentable {
    let url: URL
    func makeCoordinator() -> Coordinator { Coordinator(url: url) }
    func makeUIViewController(context: Context) -> QLPreviewController {
        let vc = QLPreviewController()
        vc.dataSource = context.coordinator
        return vc
    }
    func updateUIViewController(_ vc: QLPreviewController, context: Context) {
        if context.coordinator.url != url {
            context.coordinator.url = url
            vc.reloadData()
        }
    }

    final class Coordinator: NSObject, QLPreviewControllerDataSource {
        var url: URL
        init(url: URL) { self.url = url }
        func numberOfPreviewItems(in controller: QLPreviewController) -> Int { 1 }
        func previewController(_ controller: QLPreviewController, previewItemAt index: Int) -> any QLPreviewItem {
            url as NSURL
        }
    }
}

// MARK: - Standalone In-App Browser (Matching Android InAppViewerHost Browser)

struct InAppBrowserView: View {
    let initialURL: URL
    @Environment(AppStore.self) private var store
    @Environment(\.dismiss) private var dismiss
    @Environment(\.openURL) private var openURL
    @State private var addressText: String
    @State private var currentURL: URL
    @State private var pageTitle: String = L10n.t("内置浏览器", lang: AppStore.savedLanguage)
    @State private var canGoBack = false
    @State private var canGoForward = false
    @State private var isLoading = false
    @State private var triggerNav: BrowserNavAction?

    enum BrowserNavAction: Equatable {
        case load(URL)
        case back
        case forward
        case reload
    }

    init(initialURL: URL) {
        self.initialURL = initialURL
        _addressText = State(initialValue: initialURL.absoluteString)
        _currentURL = State(initialValue: initialURL)
    }

    var body: some View {
        NavigationStack {
            VStack(spacing: 0) {
                HStack(spacing: 8) {
                    Image(systemName: currentURL.scheme == "https" ? "lock.fill" : "globe")
                        .font(.caption)
                        .foregroundStyle(currentURL.scheme == "https" ? .green : .secondary)
                    TextField(store.t("输入网址或搜索内容…"), text: $addressText)
                        .font(.footnote)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                        .submitLabel(.go)
                        .onSubmit { navigateToAddress() }
                    if isLoading {
                        ProgressView().controlSize(.mini)
                    } else {
                        Button { triggerNav = .reload } label: {
                            Image(systemName: "arrow.clockwise").font(.caption)
                        }
                    }
                }
                .padding(.horizontal, 12)
                .padding(.vertical, 8)
                .dshGlassCapsule(theme: store.visualTheme, intensity: store.glassIntensity)
                .padding(.horizontal, 14)
                .padding(.vertical, 8)

                BrowserWebViewBridge(
                    initialURL: initialURL,
                    action: $triggerNav,
                    pageTitle: $pageTitle,
                    currentURL: $currentURL,
                    addressText: $addressText,
                    canGoBack: $canGoBack,
                    canGoForward: $canGoForward,
                    isLoading: $isLoading
                )
                .ignoresSafeArea(edges: .bottom)
            }
            .navigationTitle(pageTitle)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    Button(store.t("关闭")) { dismiss() }
                }
                ToolbarItemGroup(placement: .bottomBar) {
                    Button { triggerNav = .back } label: { Image(systemName: "chevron.left") }
                        .disabled(!canGoBack)
                    Spacer()
                    Button { triggerNav = .forward } label: { Image(systemName: "chevron.right") }
                        .disabled(!canGoForward)
                    Spacer()
                    ShareLink(item: currentURL) { Image(systemName: "square.and.arrow.up") }
                    Spacer()
                    Button { openURL(currentURL) } label: { Image(systemName: "safari") }
                }
            }
        }
    }

    private func navigateToAddress() {
        let trimmed = addressText.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return }
        if let url = URL(string: trimmed), let scheme = url.scheme {
            guard ["http", "https"].contains(scheme.lowercased()) else { return }
            triggerNav = .load(url)
        } else if trimmed.contains(".") && !trimmed.contains(" "), let url = URL(string: "https://\(trimmed)") {
            triggerNav = .load(url)
        } else {
            let q = trimmed.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? trimmed
            if let url = URL(string: "https://www.bing.com/search?q=\(q)") {
                triggerNav = .load(url)
            }
        }
    }
}

private struct BrowserWebViewBridge: UIViewRepresentable {
    let initialURL: URL
    @Binding var action: InAppBrowserView.BrowserNavAction?
    @Binding var pageTitle: String
    @Binding var currentURL: URL
    @Binding var addressText: String
    @Binding var canGoBack: Bool
    @Binding var canGoForward: Bool
    @Binding var isLoading: Bool

    func makeCoordinator() -> Coordinator { Coordinator(parent: self) }

    func makeUIView(context: Context) -> WKWebView {
        let web = WKWebView()
        web.navigationDelegate = context.coordinator
        web.allowsBackForwardNavigationGestures = true
        web.load(URLRequest(url: initialURL))
        return web
    }

    func updateUIView(_ webView: WKWebView, context: Context) {
        guard let act = action else { return }
        DispatchQueue.main.async { action = nil }
        switch act {
        case let .load(url): webView.load(URLRequest(url: url))
        case .back: if webView.canGoBack { webView.goBack() }
        case .forward: if webView.canGoForward { webView.goForward() }
        case .reload: webView.reload()
        }
    }

    final class Coordinator: NSObject, WKNavigationDelegate {
        let parent: BrowserWebViewBridge
        init(parent: BrowserWebViewBridge) { self.parent = parent }
        func webView(_ webView: WKWebView, didStartProvisionalNavigation navigation: WKNavigation!) {
            parent.isLoading = true
        }
        func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) {
            parent.isLoading = false
            parent.pageTitle = webView.title?.isEmpty == false ? webView.title! : L10n.t("内置浏览器", lang: AppStore.savedLanguage)
            if let u = webView.url {
                parent.currentURL = u
                parent.addressText = u.absoluteString
            }
            parent.canGoBack = webView.canGoBack
            parent.canGoForward = webView.canGoForward
        }
        func webView(_ webView: WKWebView, didFail navigation: WKNavigation!, withError error: Error) {
            parent.isLoading = false
        }
    }
}
