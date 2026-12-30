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
        case let .table(rows, alignments):
            MarkdownTableCard(
                rows: rows,
                explicitAlignments: alignments,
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

// MARK: - Editorial Markdown Table Card (Deterministic Column Layout, Bounded 2D Scroll, Sticky Header & Optional Frozen First Column)

/// Deterministic row layout that proposes exact finite width + nil height to each cell during
/// `sizeThatFits`, then places every cell with the exact max wrapped row height in `placeSubviews`.
/// This eliminates SwiftUI `Grid` multi-line height collapse and guarantees zero vertical overlap.
private struct TableRowLayout: Layout {
    let columnWidths: [CGFloat]

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let count = min(subviews.count, columnWidths.count)
        let totalWidth = columnWidths.reduce(0, +)
        var maxHeight: CGFloat = 0
        for i in 0..<count {
            let sz = subviews[i].sizeThatFits(ProposedViewSize(width: columnWidths[i], height: nil))
            if sz.height > maxHeight {
                maxHeight = sz.height
            }
        }
        return CGSize(width: totalWidth, height: maxHeight)
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        let count = min(subviews.count, columnWidths.count)
        var x = bounds.minX
        for i in 0..<count {
            let w = columnWidths[i]
            subviews[i].place(
                at: CGPoint(x: x, y: bounds.minY),
                anchor: .topLeading,
                proposal: ProposedViewSize(width: w, height: bounds.height)
            )
            x += w
        }
    }
}

private struct StickyHeaderVisualModifier: ViewModifier {
    let enabled: Bool
    let spaceName: String

    func body(content: Content) -> some View {
        if enabled {
            content.visualEffect { view, proxy in
                let minY = proxy.frame(in: .named(spaceName)).minY
                return view.offset(y: minY < 0 ? -minY : 0)
            }
        } else {
            content
        }
    }
}

private struct FrozenColumnVisualModifier: ViewModifier {
    let enabled: Bool
    let spaceName: String

    func body(content: Content) -> some View {
        if enabled {
            content.visualEffect { view, proxy in
                let minX = proxy.frame(in: .named(spaceName)).minX
                return view.offset(x: minX < 0 ? -minX : 0)
            }
        } else {
            content
        }
    }
}

private struct MarkdownTableCard: View {
    @Environment(AppStore.self) private var store
    let rows: [[String]]
    let explicitAlignments: [MarkdownTableColumnAlignment]
    let accentColor: Color
    let bodyInk: Color
    let isStreaming: Bool
    let onOpenLink: (URL) -> Void
    let onShowToast: ((String) -> Void)?

    @Environment(\.colorScheme) private var colorScheme
    @State private var copied = false
    @State private var showFullscreen = false
    @State private var freezeFirstColumn = false
    @State private var fullscreenFreezeFirstColumn = false
    @State private var cardWidth: CGFloat = 0
    @State private var measuredInlineHeight: CGFloat = 0

    private var normalizedRows: [[String]] {
        MarkdownTableFormatting.normalizeRows(rows)
    }

    private var columnCount: Int {
        max(1, normalizedRows.first?.count ?? 1)
    }

    private var dataRowCount: Int {
        max(0, normalizedRows.count - 1)
    }

    private var resolvedAlignments: [MarkdownTableColumnAlignment] {
        MarkdownTableFormatting.resolvedColumnAlignments(rows: normalizedRows, explicit: explicitAlignments)
    }

    private var inlineMaxHeight: CGFloat {
        MarkdownTableColumnSizing.inlineMaxTableHeight(viewportHeight: Self.activeViewportHeight())
    }

    private static func activeViewportHeight() -> CGFloat {
        #if canImport(UIKit)
        let scenes = UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }
        if let scene = scenes.first(where: { $0.activationState == .foregroundActive }) ?? scenes.first {
            let h = scene.screen.bounds.height
            if h > 200 { return h }
        }
        #endif
        return 852
    }

    private static func measureSingleLineWidth(_ text: String, isHeader: Bool) -> CGFloat {
        #if canImport(UIKit)
        let font = UIFont.systemFont(ofSize: isHeader ? 13.5 : 14, weight: isHeader ? .semibold : .regular)
        let size = (text as NSString).size(withAttributes: [.font: font])
        return ceil(size.width)
        #else
        return CGFloat(text.count) * (isHeader ? 8.5 : 8.8)
        #endif
    }

    private func copyMarkdown() {
        let md = MarkdownTableFormatting.markdownString(rows: normalizedRows, alignments: explicitAlignments)
        #if canImport(UIKit)
        UIPasteboard.general.string = md
        UIImpactFeedbackGenerator(style: .light).impactOccurred()
        #endif
        copied = true
        onShowToast?(store.t("已复制 Markdown 表格"))
        Task {
            try? await Task.sleep(for: .seconds(1.5))
            copied = false
        }
    }

    private func copyCSV() {
        let csv = MarkdownTableFormatting.csvString(rows: normalizedRows)
        #if canImport(UIKit)
        UIPasteboard.general.string = csv
        UIImpactFeedbackGenerator(style: .light).impactOccurred()
        #endif
        copied = true
        onShowToast?(store.t("已复制 CSV 表格"))
        Task {
            try? await Task.sleep(for: .seconds(1.5))
            copied = false
        }
    }

    var body: some View {
        let dark = colorScheme == .dark
        let cardFill = dark ? Color.white.opacity(0.055) : Color.white.opacity(0.76)
        let borderColor = dark ? Color.white.opacity(0.12) : Color.black.opacity(0.085)
        let toolbarBg = dark ? Color.white.opacity(0.045) : accentColor.opacity(0.055)
        let norm = normalizedRows
        let alignments = resolvedAlignments
        let effectiveFreeze = freezeFirstColumn && columnCount >= 4
        let inlineMetrics = MarkdownTableColumnSizing.computeColumnWidths(
            rows: norm,
            containerWidth: cardWidth,
            isExpanded: false,
            freezeFirstColumn: effectiveFreeze,
            measureLineWidth: Self.measureSingleLineWidth
        )
        let estimatedH = MarkdownTableColumnSizing.estimateContentHeight(
            rows: norm,
            widths: inlineMetrics.widths,
            measureLineWidth: Self.measureSingleLineWidth
        )
        let isInlineVerticallyScrollable = (measuredInlineHeight > 0 ? measuredInlineHeight : estimatedH) > inlineMaxHeight + 1
        let showFullscreenButton = columnCount >= 3 || dataRowCount >= 4 || inlineMetrics.isHorizontallyScrollable || isInlineVerticallyScrollable

        VStack(alignment: .leading, spacing: 0) {
            // Zero-height width probe so cardWidth strictly reflects parent's proposed width
            // and can NEVER be inflated by wide child table content on frame 0.
            Color.clear
                .frame(height: 0)
                .onGeometryChange(for: CGFloat.self) { proxy in
                    proxy.size.width
                } action: { newWidth in
                    if newWidth > 40, abs(newWidth - cardWidth) > 0.5 {
                        cardWidth = newWidth
                    }
                }

            // Sleek Editorial Table Header Bar (preserves original CodeBlockCard / MarkdownTableCard design language)
            HStack(spacing: 6) {
                Image(systemName: "tablecells")
                    .font(.system(size: 11.5, weight: .semibold))
                    .foregroundStyle(accentColor)
                Text(dataRowCount > 0 ? String(format: store.t("表格 · %@ 行 × %@ 列"), "\(dataRowCount)", "\(columnCount)") : String(format: store.t("表格 · %@ 列"), "\(columnCount)"))
                    .font(.system(size: 11.5, weight: .semibold))
                    .foregroundStyle(.secondary)
                    .monospacedDigit()
                    .lineLimit(1)
                    .minimumScaleFactor(0.82)
                Spacer(minLength: 4)

                if columnCount >= 4 {
                    Button {
                        #if canImport(UIKit)
                        UISelectionFeedbackGenerator().selectionChanged()
                        #endif
                        freezeFirstColumn.toggle()
                    } label: {
                        HStack(spacing: 3.5) {
                            Image(systemName: freezeFirstColumn ? "pin.fill" : "pin")
                                .font(.system(size: 10.5, weight: .semibold))
                            Text(store.t("冻结首列"))
                        }
                        .font(.system(size: 11, weight: .semibold))
                        .foregroundStyle(freezeFirstColumn ? accentColor : Color.secondary)
                        .padding(.horizontal, 8)
                        .padding(.vertical, 4)
                        .background(
                            Capsule().fill(
                                freezeFirstColumn
                                    ? accentColor.opacity(dark ? 0.20 : 0.12)
                                    : (dark ? Color.white.opacity(0.07) : Color.black.opacity(0.045))
                            )
                        )
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(freezeFirstColumn ? store.t("取消冻结首列") : store.t("冻结首列"))
                    .accessibilityIdentifier("btn_table_freeze_first_col")
                }

                Button {
                    copyMarkdown()
                } label: {
                    HStack(spacing: 4) {
                        Image(systemName: copied ? "checkmark" : "doc.on.doc")
                        Text(copied ? store.t("已复制") : store.t("复制"))
                    }
                    .font(.system(size: 11.5, weight: .semibold))
                    .foregroundStyle(copied ? Color.green : Color.secondary)
                    .padding(.horizontal, 8)
                    .padding(.vertical, 4)
                    .background(Capsule().fill(dark ? Color.white.opacity(0.07) : Color.black.opacity(0.045)))
                }
                .buttonStyle(.plain)
                .contextMenu {
                    Button {
                        copyMarkdown()
                    } label: {
                        Label(store.t("复制 Markdown"), systemImage: "doc.on.doc")
                    }
                    Button {
                        copyCSV()
                    } label: {
                        Label(store.t("复制 CSV"), systemImage: "tablecells")
                    }
                }

                if showFullscreenButton {
                    Button {
                        fullscreenFreezeFirstColumn = freezeFirstColumn
                        showFullscreen = true
                    } label: {
                        Image(systemName: "arrow.up.left.and.arrow.down.right")
                            .font(.system(size: 11, weight: .semibold))
                            .foregroundStyle(.secondary)
                            .frame(width: 26, height: 24)
                            .background(Capsule().fill(dark ? Color.white.opacity(0.07) : Color.black.opacity(0.045)))
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(store.t("全屏查看表格"))
                    .accessibilityIdentifier("btn_table_fullscreen")
                }
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 8)
            .background(toolbarBg)

            Rectangle()
                .fill(borderColor)
                .frame(height: 0.6)

            MarkdownTableViewport(
                normalizedRows: norm,
                alignments: alignments,
                metrics: inlineMetrics,
                accentColor: accentColor,
                bodyInk: bodyInk,
                isStreaming: isStreaming,
                expanded: false,
                freezeFirstColumn: effectiveFreeze,
                inlineMaxHeight: inlineMaxHeight,
                estimatedContentHeight: estimatedH,
                onMeasuredHeightChange: { h in
                    if abs(h - measuredInlineHeight) > 0.5 {
                        measuredInlineHeight = h
                    }
                },
                onOpenLink: onOpenLink,
                onShowToast: onShowToast
            )
            .frame(minWidth: 0, maxWidth: .infinity, alignment: .leading)
        }
        .frame(minWidth: 0, maxWidth: .infinity, alignment: .leading)
        .background(cardFill)
        .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: 16, style: .continuous)
                .strokeBorder(borderColor, lineWidth: 0.7)
        )
        .shadow(color: Color.black.opacity(dark ? 0.18 : 0.04), radius: 8, y: 2)
        .sheet(isPresented: $showFullscreen) {
            MarkdownTableFullscreenSheet(
                normalizedRows: norm,
                alignments: alignments,
                columnCount: columnCount,
                dataRowCount: dataRowCount,
                accentColor: accentColor,
                bodyInk: bodyInk,
                isStreaming: isStreaming,
                freezeFirstColumn: $fullscreenFreezeFirstColumn,
                onCopyMarkdown: copyMarkdown,
                onCopyCSV: copyCSV,
                onDismiss: { showFullscreen = false },
                onOpenLink: onOpenLink,
                onShowToast: onShowToast
            )
        }
    }
}

private struct MarkdownTableFullscreenSheet: View {
    @Environment(AppStore.self) private var store
    @Environment(\.colorScheme) private var colorScheme
    let normalizedRows: [[String]]
    let alignments: [MarkdownTableColumnAlignment]
    let columnCount: Int
    let dataRowCount: Int
    let accentColor: Color
    let bodyInk: Color
    let isStreaming: Bool
    @Binding var freezeFirstColumn: Bool
    let onCopyMarkdown: () -> Void
    let onCopyCSV: () -> Void
    let onDismiss: () -> Void
    let onOpenLink: (URL) -> Void
    let onShowToast: ((String) -> Void)?

    @State private var sheetWidth: CGFloat = 0

    private static func measureSingleLineWidth(_ text: String, isHeader: Bool) -> CGFloat {
        #if canImport(UIKit)
        let font = UIFont.systemFont(ofSize: isHeader ? 13.5 : 14, weight: isHeader ? .semibold : .regular)
        return ceil((text as NSString).size(withAttributes: [.font: font]).width)
        #else
        return CGFloat(text.count) * (isHeader ? 8.5 : 8.8)
        #endif
    }

    var body: some View {
        let dark = colorScheme == .dark
        let cardFill = dark ? Color.white.opacity(0.055) : Color.white.opacity(0.92)
        let borderColor = dark ? Color.white.opacity(0.12) : Color.black.opacity(0.085)
        let effectiveFreeze = freezeFirstColumn && columnCount >= 4
        let availableW = max(0, sheetWidth - 24)
        let metrics = MarkdownTableColumnSizing.computeColumnWidths(
            rows: normalizedRows,
            containerWidth: availableW,
            isExpanded: true,
            freezeFirstColumn: effectiveFreeze,
            measureLineWidth: Self.measureSingleLineWidth
        )
        let estimatedH = MarkdownTableColumnSizing.estimateContentHeight(
            rows: normalizedRows,
            widths: metrics.widths,
            measureLineWidth: Self.measureSingleLineWidth
        )

        NavigationStack {
            ZStack(alignment: .topLeading) {
                (dark ? Color(hex: 0x0D1117) : Color(hex: 0xF5F7FA))
                    .ignoresSafeArea()

                MarkdownTableViewport(
                    normalizedRows: normalizedRows,
                    alignments: alignments,
                    metrics: metrics,
                    accentColor: accentColor,
                    bodyInk: bodyInk,
                    isStreaming: isStreaming,
                    expanded: true,
                    freezeFirstColumn: effectiveFreeze,
                    inlineMaxHeight: .greatestFiniteMagnitude,
                    estimatedContentHeight: estimatedH,
                    onMeasuredHeightChange: { _ in },
                    onOpenLink: onOpenLink,
                    onShowToast: onShowToast
                )
                .background(cardFill)
                .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
                .overlay(
                    RoundedRectangle(cornerRadius: 16, style: .continuous)
                        .strokeBorder(borderColor, lineWidth: 0.7)
                )
                .padding(.horizontal, 12)
                .padding(.vertical, 10)
            }
            .onGeometryChange(for: CGFloat.self) { proxy in
                proxy.size.width
            } action: { w in
                if w > 40, abs(w - sheetWidth) > 0.5 {
                    sheetWidth = w
                }
            }
            .navigationTitle(String(format: store.t("表格详情（%@ 行 × %@ 列）"), "\(dataRowCount)", "\(columnCount)"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    Menu {
                        Button {
                            onCopyMarkdown()
                        } label: {
                            Label(store.t("复制 Markdown"), systemImage: "doc.on.doc")
                        }
                        Button {
                            onCopyCSV()
                        } label: {
                            Label(store.t("复制 CSV"), systemImage: "tablecells")
                        }
                    } label: {
                        Text(store.t("复制"))
                    }
                }
                ToolbarItemGroup(placement: .topBarTrailing) {
                    if columnCount >= 4 {
                        Button {
                            #if canImport(UIKit)
                            UISelectionFeedbackGenerator().selectionChanged()
                            #endif
                            freezeFirstColumn.toggle()
                        } label: {
                            Image(systemName: freezeFirstColumn ? "pin.fill" : "pin")
                                .foregroundStyle(freezeFirstColumn ? accentColor : Color.secondary)
                        }
                        .accessibilityLabel(freezeFirstColumn ? store.t("取消冻结首列") : store.t("冻结首列"))
                        .accessibilityIdentifier("btn_fullscreen_freeze_first_col")
                    }
                    Button(store.t("完成")) { onDismiss() }
                        .bold()
                }
            }
        }
    }
}

private struct MarkdownTableViewport: View {
    @Environment(AppStore.self) private var store
    @Environment(\.colorScheme) private var colorScheme

    let normalizedRows: [[String]]
    let alignments: [MarkdownTableColumnAlignment]
    let metrics: MarkdownTableColumnMetrics
    let accentColor: Color
    let bodyInk: Color
    let isStreaming: Bool
    let expanded: Bool
    let freezeFirstColumn: Bool
    let inlineMaxHeight: CGFloat
    let estimatedContentHeight: CGFloat
    let onMeasuredHeightChange: (CGFloat) -> Void
    let onOpenLink: (URL) -> Void
    let onShowToast: ((String) -> Void)?

    @State private var spaceID = UUID()
    @State private var measuredHeight: CGFloat = 0
    @State private var hasScrolledDown = false
    @State private var hasScrolledRight = false

    private var scrollSpaceName: String {
        "dsh_tbl_\(spaceID.uuidString)"
    }

    private var effectiveContentHeight: CGFloat {
        measuredHeight > 0 ? measuredHeight : estimatedContentHeight
    }

    private var isVerticallyScrollable: Bool {
        if expanded { return true }
        return effectiveContentHeight > inlineMaxHeight + 1
    }

    private var isHorizontallyScrollable: Bool {
        metrics.isHorizontallyScrollable
    }

    private var pinHeaderVertically: Bool {
        expanded || isVerticallyScrollable
    }

    private var pinFirstColumnHorizontally: Bool {
        freezeFirstColumn && metrics.widths.count >= 4 && isHorizontallyScrollable
    }

    var body: some View {
        if expanded {
            ScrollView([.horizontal, .vertical], showsIndicators: true) {
                tableRowsStack
                    .frame(minWidth: metrics.totalWidth, alignment: .topLeading)
            }
            .coordinateSpace(.named(scrollSpaceName))
            .scrollBounceBehavior(.basedOnSize)
            .onScrollGeometryChange(for: CGPoint.self) { geo in
                CGPoint(
                    x: geo.contentOffset.x + geo.contentInsets.leading,
                    y: geo.contentOffset.y + geo.contentInsets.top
                )
            } action: { _, offset in
                let down = offset.y > 2
                if down != hasScrolledDown { hasScrolledDown = down }
                let right = offset.x > 2
                if right != hasScrolledRight { hasScrolledRight = right }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        } else if isVerticallyScrollable {
            ScrollView(isHorizontallyScrollable ? [.horizontal, .vertical] : [.vertical], showsIndicators: true) {
                tableRowsStack
            }
            .coordinateSpace(.named(scrollSpaceName))
            .scrollBounceBehavior(.basedOnSize)
            .onScrollGeometryChange(for: CGPoint.self) { geo in
                CGPoint(
                    x: geo.contentOffset.x + geo.contentInsets.leading,
                    y: geo.contentOffset.y + geo.contentInsets.top
                )
            } action: { _, offset in
                let down = offset.y > 2
                if down != hasScrolledDown { hasScrolledDown = down }
                let right = offset.x > 2
                if right != hasScrolledRight { hasScrolledRight = right }
            }
            .frame(height: inlineMaxHeight)
        } else if isHorizontallyScrollable {
            ScrollView(.horizontal, showsIndicators: true) {
                tableRowsStack
            }
            .coordinateSpace(.named(scrollSpaceName))
            .scrollBounceBehavior(.basedOnSize, axes: .horizontal)
            .onScrollGeometryChange(for: CGFloat.self) { geo in
                geo.contentOffset.x + geo.contentInsets.leading
            } action: { _, offsetX in
                let right = offsetX > 2
                if right != hasScrolledRight { hasScrolledRight = right }
            }
        } else {
            tableRowsStack
        }
    }

    private var tableRowsStack: some View {
        let dark = colorScheme == .dark
        let solidSurface: Color = dark ? Color(hex: 0x161B25) : Color(hex: 0xFAFBFD)
        let headerTint = dark ? accentColor.opacity(0.18) : accentColor.opacity(0.09)
        let zebraTint = dark ? Color.white.opacity(0.038) : Color.black.opacity(0.024)
        let rowDivider = dark ? Color.white.opacity(0.09) : Color.black.opacity(0.07)
        let headerDivider = accentColor.opacity(dark ? 0.30 : 0.20)
        let colDivider = dark ? Color.white.opacity(0.055) : Color.black.opacity(0.048)
        let frozenDivider = dark ? Color.white.opacity(0.16) : Color.black.opacity(0.12)

        return VStack(alignment: .leading, spacing: 0) {
            if let headerCols = normalizedRows.first {
                VStack(alignment: .leading, spacing: 0) {
                    TableRowLayout(columnWidths: metrics.widths) {
                        ForEach(Array(headerCols.enumerated()), id: \.offset) { cIdx, rawCell in
                            let isFrozenCol = pinFirstColumnHorizontally && cIdx == 0
                            cellView(
                                rawCell: rawCell,
                                isHeader: true,
                                colIndex: cIdx,
                                totalCols: headerCols.count,
                                alignment: cIdx < alignments.count ? alignments[cIdx] : .leading,
                                solidSurface: solidSurface,
                                rowTint: headerTint,
                                useOpaqueBackground: true,
                                colDivider: isFrozenCol ? frozenDivider : colDivider,
                                showFrozenRightShadow: isFrozenCol && hasScrolledRight
                            )
                            .modifier(FrozenColumnVisualModifier(enabled: isFrozenCol, spaceName: scrollSpaceName))
                            .zIndex(isFrozenCol ? 10 : 0)
                        }
                    }

                    if normalizedRows.count > 1 {
                        Rectangle()
                            .fill(headerDivider)
                            .frame(height: 0.9)
                    }
                }
                .overlay(alignment: .bottom) {
                    if pinHeaderVertically && hasScrolledDown {
                        LinearGradient(
                            colors: [Color.black.opacity(dark ? 0.30 : 0.08), .clear],
                            startPoint: .top,
                            endPoint: .bottom
                        )
                        .frame(height: 6)
                        .offset(y: 6)
                        .allowsHitTesting(false)
                    }
                }
                .modifier(StickyHeaderVisualModifier(enabled: pinHeaderVertically, spaceName: scrollSpaceName))
                .zIndex(20)
            }

            ForEach(Array(normalizedRows.dropFirst().enumerated()), id: \.offset) { bodyOffset, cols in
                let rIdx = bodyOffset + 1
                let isEvenBodyRow = (rIdx % 2 == 0)
                let rowTint: Color = isEvenBodyRow ? zebraTint : .clear

                VStack(alignment: .leading, spacing: 0) {
                    TableRowLayout(columnWidths: metrics.widths) {
                        ForEach(Array(cols.enumerated()), id: \.offset) { cIdx, rawCell in
                            let isFrozenCol = pinFirstColumnHorizontally && cIdx == 0
                            cellView(
                                rawCell: rawCell,
                                isHeader: false,
                                colIndex: cIdx,
                                totalCols: cols.count,
                                alignment: cIdx < alignments.count ? alignments[cIdx] : .leading,
                                solidSurface: solidSurface,
                                rowTint: rowTint,
                                useOpaqueBackground: isFrozenCol,
                                colDivider: isFrozenCol ? frozenDivider : colDivider,
                                showFrozenRightShadow: isFrozenCol && hasScrolledRight
                            )
                            .modifier(FrozenColumnVisualModifier(enabled: isFrozenCol, spaceName: scrollSpaceName))
                            .zIndex(isFrozenCol ? 10 : 0)
                        }
                    }

                    if rIdx < normalizedRows.count - 1 {
                        Rectangle()
                            .fill(rowDivider)
                            .frame(height: 0.5)
                    }
                }
            }
        }
        .frame(width: metrics.totalWidth, alignment: .leading)
        .onGeometryChange(for: CGFloat.self) { proxy in
            proxy.size.height
        } action: { newHeight in
            if newHeight > 0, abs(newHeight - measuredHeight) > 0.5 {
                measuredHeight = newHeight
                onMeasuredHeightChange(newHeight)
            }
        }
    }

    @ViewBuilder
    private func cellView(
        rawCell: String,
        isHeader: Bool,
        colIndex: Int,
        totalCols: Int,
        alignment: MarkdownTableColumnAlignment,
        solidSurface: Color,
        rowTint: Color,
        useOpaqueBackground: Bool,
        colDivider: Color,
        showFrozenRightShadow: Bool
    ) -> some View {
        let dark = colorScheme == .dark
        let displayText = MarkdownTableFormatting.displayCellText(rawCell)
        let isEmptyCell = displayText == "—" && rawCell.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        let textAlign: TextAlignment = switch alignment {
        case .trailing: .trailing
        case .center: .center
        case .leading, .unspecified: .leading
        }
        let horizontalAlign: HorizontalAlignment = switch alignment {
        case .trailing: .trailing
        case .center: .center
        case .leading, .unspecified: .leading
        }

        MathRichTextView(
            text: displayText,
            font: isHeader ? .system(size: 13.5, weight: .semibold) : .system(size: 14, weight: .regular),
            basePointSize: isHeader ? 13.5 : 14,
            lineSpacing: isHeader ? 2.5 : 3.5,
            inkColor: isHeader ? bodyInk : (isEmptyCell ? .secondary : bodyInk.opacity(0.94)),
            interpretMarkdown: true,
            allowUnclosedTrailing: isStreaming,
            allowSelection: expanded,
            compactDisplayMath: true,
            lineLimit: isHeader ? 2 : nil,
            onOpenLink: onOpenLink,
            onShowToast: onShowToast
        )
        .multilineTextAlignment(textAlign)
        .monospacedDigit()
        .padding(.horizontal, 12)
        .padding(.vertical, isHeader ? 10 : 9)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: Alignment(horizontal: horizontalAlign, vertical: .top))
        .background {
            if useOpaqueBackground {
                ZStack {
                    solidSurface
                    rowTint
                }
            } else {
                rowTint
            }
        }
        .clipped()
        .overlay(alignment: .trailing) {
            if colIndex < totalCols - 1 {
                ZStack(alignment: .leading) {
                    Rectangle()
                        .fill(colDivider)
                        .frame(width: showFrozenRightShadow ? 0.8 : 0.5)
                    if showFrozenRightShadow {
                        LinearGradient(
                            colors: [Color.black.opacity(dark ? 0.28 : 0.08), .clear],
                            startPoint: .leading,
                            endPoint: .trailing
                        )
                        .frame(width: 6)
                        .offset(x: 0.8)
                        .allowsHitTesting(false)
                    }
                }
            }
        }
        .contextMenu {
            Button {
                let text = MarkdownTableFormatting.plainCellCopyText(rawCell)
                #if canImport(UIKit)
                UIPasteboard.general.string = text
                UIImpactFeedbackGenerator(style: .light).impactOccurred()
                #endif
                onShowToast?(store.t("已复制单元格内容"))
            } label: {
                Label(store.t("复制单元格"), systemImage: "doc.on.doc")
            }
        }
    }
}

private struct CodeBlockCard: View {
    @Environment(AppStore.self) private var store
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
                        Text(copied ? store.t("已复制") : store.t("复制"))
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

    private func cache(_ img: UIImage, key: NSString) {
        guard let cg = img.cgImage else { return }
        memCache.setObject(img, forKey: key, cost: cg.bytesPerRow * cg.height)
    }

    @MainActor
    private func cacheDirectory() -> URL {
        if let store = AppStore.sharedLiveInstance { return store.generatedImageCacheDirectoryURL() }
        return URL.applicationSupportDirectory.appending(path: "DSHarnessGo/.generated-cache")
    }

    @MainActor
    func cacheFileURL(for urlString: String) -> URL {
        let fileName = LocalDeliveryExtractor.imageCacheFileName(for: urlString)
        return cacheDirectory().appendingPathComponent(fileName)
    }

    func loadImage(for urlString: String) async throws -> (image: UIImage, data: Data, fileURL: URL) {
        let key = urlString as NSString
        let local = URL(string: urlString).flatMap { $0.isFileURL ? URL(fileURLWithPath: SandboxPathResolver.resolvePath($0.path)) : nil }
        let diskURL = await cacheFileURL(for: urlString)
        let source = local ?? diskURL
        let diskData = try await Task.detached(priority: .utility) {
            guard FileManager.default.fileExists(atPath: source.path) else { return Data?.none }
            return try Data(contentsOf: source)
        }.value
        if let hit = memCache.object(forKey: key), let diskData { return (hit, diskData, source) }
        if let diskData, let img = UIImage(data: diskData) {
            cache(img, key: key)
            return (img, diskData, source)
        }
        if local != nil { throw URLError(.cannotOpenFile) }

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
                throw NSError(domain: "DSHImage", code: code, userInfo: [NSLocalizedDescriptionKey: String(format: L10n.t("图片加载失败 (HTTP %@)", lang: AppStore.savedLanguage), "\(code)")])
            }
            data = fetched
        } else {
            throw URLError(.badURL)
        }

        guard let img = UIImage(data: data) else {
            throw URLError(.cannotDecodeContentData)
        }
        try? data.write(to: diskURL, options: .atomic)
        cache(img, key: key)
        return (img, data, diskURL)
    }
}

struct MarkdownGeneratedImageCard: View {
    @Environment(AppStore.self) private var store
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
                                    Text(savedToWorkspace ? store.t("已存入") : (boundWorkspaceName ?? store.t("存工作区")))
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
                            savePhoto(img, report: { onShowToast?($0) }) {
                                savedToPhotos = true
                                onShowToast?(store.t("已保存到系统相册"))
                                Task { try? await Task.sleep(for: .seconds(2.0)); savedToPhotos = false }
                            }
                        } label: {
                            HStack(spacing: 4) {
                                Image(systemName: savedToPhotos ? "checkmark" : "square.and.arrow.down")
                                    .font(.system(size: 11.5, weight: .semibold))
                                Text(savedToPhotos ? store.t("已保存") : store.t("存相册"))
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
                        Text(alt.isEmpty ? store.t("生成的图片暂不可用") : alt)
                            .font(.caption.weight(.medium))
                            .foregroundStyle(.primary)
                            .lineLimit(2)
                        Text(err)
                            .font(.caption2)
                            .foregroundStyle(.secondary)
                    }
                    Spacer()
                    Button(store.t("重试")) {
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
                    Text(alt.isEmpty ? store.t("正在加载生成的图片…") : String(format: store.t("正在加载图片：%@…"), "\(String(alt.prefix(24)))"))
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

