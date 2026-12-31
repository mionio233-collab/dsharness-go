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

enum MarkdownRenderMode: Equatable {
    case interactive
    case staticExport(contentWidth: CGFloat, inkColor: Color, isDark: Bool, scale: CGFloat)
}

struct RichMarkdownView: View {
    let markdown: String
    let theme: AppVisualTheme
    let accentColor: Color
    var isStreaming: Bool = false
    var streamKey: String? = nil
    var boundWorkspaceName: String? = nil
    var renderMode: MarkdownRenderMode = .interactive
    var compactSecondary: Bool = false
    var quoteDepth: Int = 0
    let onOpenLink: (URL) -> Void
    var onOpenFile: ((DeliveredFile) -> Void)? = nil
    var onSaveImageToWorkspace: ((Data, String) -> String?)? = nil
    var onShowToast: ((String) -> Void)? = nil
    @Environment(\.colorScheme) private var colorScheme

    var body: some View {
        let resolved: (isStaticExport: Bool, exportWidth: CGFloat?, exportDark: Bool, bodyInk: Color) = {
            switch renderMode {
            case .interactive:
                let dark = colorScheme == .dark
                let ink: Color = compactSecondary
                    ? Color.secondary
                    : (dark ? Color.white.opacity(0.92) : Color(hex: 0x1F2937))
                return (false, nil, dark, ink)
            case let .staticExport(contentWidth, inkColor, isDark, _):
                return (true, contentWidth, isDark, inkColor)
            }
        }()
        let isStaticExport = resolved.isStaticExport
        let exportWidth = resolved.exportWidth
        let exportDark = resolved.exportDark
        let bodyInk = resolved.bodyInk
        let blocks = MarkdownBlockCache.shared.blocks(for: markdown, isStreaming: isStaticExport ? false : isStreaming, streamKey: isStaticExport ? nil : streamKey)

        VStack(alignment: .leading, spacing: compactSecondary ? 6 : (isStaticExport ? 9 : 11)) {
            ForEach(Array(blocks.enumerated()), id: \.offset) { idx, block in
                blockView(
                    block,
                    bodyInk: bodyInk,
                    isStaticExport: isStaticExport,
                    exportWidth: exportWidth,
                    exportDark: exportDark
                )
                .id("\(idx)-\(block.kindTag)")
            }
        }
    }

    private func childRenderMode(inset: CGFloat) -> MarkdownRenderMode {
        switch renderMode {
        case .interactive:
            return .interactive
        case let .staticExport(contentWidth, inkColor, isDark, scale):
            return .staticExport(contentWidth: max(80, contentWidth - inset), inkColor: inkColor, isDark: isDark, scale: scale)
        }
    }

    @ViewBuilder
    private func blockView(
        _ block: MarkdownBlock,
        bodyInk: Color,
        isStaticExport: Bool,
        exportWidth: CGFloat?,
        exportDark: Bool
    ) -> some View {
        let proseFont: Font = compactSecondary ? .caption : (isStaticExport ? .system(size: 14.5) : .body)
        let proseSize: CGFloat = compactSecondary ? 13 : (isStaticExport ? 14.5 : 17)
        let proseSpacing: CGFloat = compactSecondary ? 4 : (isStaticExport ? 4 : 5.5)
        let allowSelection = !isStaticExport

        switch block {
        case let .image(alt, urlString):
            MarkdownGeneratedImageCard(
                alt: alt,
                urlString: urlString,
                accentColor: accentColor,
                boundWorkspaceName: boundWorkspaceName,
                staticExport: isStaticExport,
                onOpenFile: onOpenFile,
                onSaveToWorkspace: onSaveImageToWorkspace,
                onShowToast: onShowToast
            )
        case let .mathBlock(latex):
            MathDisplayBlockView(
                latex: latex,
                fontSize: isStaticExport ? 16.5 : 18.5,
                inkColor: bodyInk,
                compact: false,
                synchronousExport: isStaticExport,
                exportMaxWidth: exportWidth,
                onCopied: onShowToast
            )
            .padding(.vertical, 2)
        case let .heading(level, text):
            let headingFont: Font = switch level {
            case 1: isStaticExport ? .system(size: 18, weight: .bold) : .title3.weight(.semibold)
            case 2: isStaticExport ? .system(size: 16.5, weight: .semibold) : .headline.weight(.semibold)
            case 3: isStaticExport ? .system(size: 15, weight: .semibold) : .subheadline.weight(.semibold)
            case 4: .subheadline.weight(.medium)
            case 5: .footnote.weight(.semibold)
            default: .footnote.weight(.medium)
            }
            let headingSize: CGFloat = switch level {
            case 1: isStaticExport ? 18 : 20
            case 2: isStaticExport ? 16.5 : 18
            case 3, 4: isStaticExport ? 15 : 16
            default: 14
            }
            MathRichTextView(
                text: text,
                font: headingFont,
                basePointSize: headingSize,
                lineSpacing: 4,
                inkColor: level >= 5 ? bodyInk.opacity(0.86) : bodyInk,
                accentColor: accentColor,
                interpretMarkdown: true,
                allowUnclosedTrailing: !isStaticExport && isStreaming,
                allowSelection: allowSelection,
                synchronousExport: isStaticExport,
                exportMaxWidth: exportWidth,
                onOpenLink: onOpenLink,
                onShowToast: onShowToast
            )
            .padding(.top, 4)
        case let .blockquote(text):
            if let alert = GitHubAlertKind.parse(from: text) {
                VStack(alignment: .leading, spacing: 6) {
                    HStack(spacing: 6) {
                        Image(systemName: alert.kind.iconName)
                            .font(.system(size: isStaticExport ? 12.5 : 13.5, weight: .semibold))
                        Text(alert.kind.title)
                            .font(.system(size: isStaticExport ? 12.5 : 13.5, weight: .semibold))
                    }
                    .foregroundStyle(alert.kind.tintColor)

                    if !alert.body.isEmpty {
                        if quoteDepth < 3 {
                            RichMarkdownView(
                                markdown: alert.body,
                                theme: theme,
                                accentColor: accentColor,
                                isStreaming: !isStaticExport && isStreaming,
                                streamKey: nil,
                                boundWorkspaceName: boundWorkspaceName,
                                renderMode: childRenderMode(inset: 24),
                                compactSecondary: compactSecondary,
                                quoteDepth: quoteDepth + 1,
                                onOpenLink: onOpenLink,
                                onOpenFile: onOpenFile,
                                onSaveImageToWorkspace: onSaveImageToWorkspace,
                                onShowToast: onShowToast
                            )
                        } else {
                            MathRichTextView(
                                text: alert.body,
                                font: proseFont,
                                basePointSize: proseSize,
                                lineSpacing: proseSpacing,
                                inkColor: bodyInk.opacity(0.9),
                                accentColor: accentColor,
                                interpretMarkdown: true,
                                allowUnclosedTrailing: !isStaticExport && isStreaming,
                                allowSelection: allowSelection,
                                synchronousExport: isStaticExport,
                                exportMaxWidth: exportWidth.map { max(60, $0 - 24) },
                                onOpenLink: onOpenLink,
                                onShowToast: onShowToast
                            )
                        }
                    }
                }
                .padding(.horizontal, 12)
                .padding(.vertical, 10)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(
                    RoundedRectangle(cornerRadius: 12, style: .continuous)
                        .fill(alert.kind.tintColor.opacity(exportDark ? 0.14 : 0.08))
                )
                .overlay(alignment: .leading) {
                    RoundedRectangle(cornerRadius: 2, style: .continuous)
                        .fill(alert.kind.tintColor)
                        .frame(width: 3.5)
                        .padding(.vertical, 6)
                }
                .padding(.vertical, 2)
            } else {
                HStack(alignment: .top, spacing: 10) {
                    RoundedRectangle(cornerRadius: 2, style: .continuous)
                        .fill(accentColor.opacity(0.55))
                        .frame(width: 3)
                    if quoteDepth < 3 {
                        RichMarkdownView(
                            markdown: text,
                            theme: theme,
                            accentColor: accentColor,
                            isStreaming: !isStaticExport && isStreaming,
                            streamKey: nil,
                            boundWorkspaceName: boundWorkspaceName,
                            renderMode: childRenderMode(inset: 14),
                            compactSecondary: compactSecondary,
                            quoteDepth: quoteDepth + 1,
                            onOpenLink: onOpenLink,
                            onOpenFile: onOpenFile,
                            onSaveImageToWorkspace: onSaveImageToWorkspace,
                            onShowToast: onShowToast
                        )
                        .opacity(0.88)
                        .frame(maxWidth: .infinity, alignment: .leading)
                    } else {
                        MathRichTextView(
                            text: text,
                            font: isStaticExport ? .system(size: 14) : .body,
                            basePointSize: isStaticExport ? 14 : 16,
                            lineSpacing: isStaticExport ? 4 : 5,
                            inkColor: bodyInk.opacity(0.84),
                            accentColor: accentColor,
                            interpretMarkdown: true,
                            allowUnclosedTrailing: !isStaticExport && isStreaming,
                            allowSelection: allowSelection,
                            synchronousExport: isStaticExport,
                            exportMaxWidth: exportWidth.map { max(60, $0 - 14) },
                            onOpenLink: onOpenLink,
                            onShowToast: onShowToast
                        )
                        .frame(maxWidth: .infinity, alignment: .leading)
                    }
                }
                .padding(.vertical, 2)
            }
        case let .details(summary, body):
            DetailsDisclosureCard(
                summary: summary,
                bodyMarkdown: body,
                theme: theme,
                accentColor: accentColor,
                bodyInk: bodyInk,
                isStreaming: !isStaticExport && isStreaming,
                staticExport: isStaticExport,
                isDark: exportDark,
                boundWorkspaceName: boundWorkspaceName,
                childRenderMode: childRenderMode(inset: 24),
                compactSecondary: compactSecondary,
                quoteDepth: quoteDepth + 1,
                onOpenLink: onOpenLink,
                onOpenFile: onOpenFile,
                onSaveImageToWorkspace: onSaveImageToWorkspace,
                onShowToast: onShowToast
            )
        case let .bulletItem(indent, text):
            HStack(alignment: .firstTextBaseline, spacing: 11) {
                Group {
                    switch indent % 3 {
                    case 0:
                        Circle()
                            .fill(bodyInk.opacity(0.85))
                            .frame(width: 5.5, height: 5.5)
                    case 1:
                        Circle()
                            .strokeBorder(bodyInk.opacity(0.85), lineWidth: 1.25)
                            .frame(width: 6, height: 6)
                    default:
                        RoundedRectangle(cornerRadius: 1, style: .continuous)
                            .fill(bodyInk.opacity(0.8))
                            .frame(width: 5.5, height: 5.5)
                    }
                }
                .offset(y: -1.5)
                MathRichTextView(
                    text: text,
                    font: proseFont,
                    basePointSize: proseSize,
                    lineSpacing: proseSpacing,
                    inkColor: bodyInk,
                    accentColor: accentColor,
                    interpretMarkdown: true,
                    allowUnclosedTrailing: !isStaticExport && isStreaming,
                    allowSelection: allowSelection,
                    synchronousExport: isStaticExport,
                    exportMaxWidth: exportWidth.map { max(60, $0 - CGFloat(indent * 16 + 24)) },
                    onOpenLink: onOpenLink,
                    onShowToast: onShowToast
                )
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            .padding(.leading, CGFloat(indent * 16 + 4))
        case let .taskItem(indent, checked, text):
            HStack(alignment: .firstTextBaseline, spacing: 9) {
                Image(systemName: checked ? "checkmark.square.fill" : "square")
                    .font(.system(size: isStaticExport ? 13.5 : 15, weight: .semibold))
                    .foregroundStyle(checked ? accentColor : bodyInk.opacity(0.55))
                MathRichTextView(
                    text: text,
                    font: proseFont,
                    basePointSize: proseSize,
                    lineSpacing: proseSpacing,
                    inkColor: checked ? bodyInk.opacity(0.62) : bodyInk,
                    accentColor: accentColor,
                    interpretMarkdown: true,
                    allowUnclosedTrailing: !isStaticExport && isStreaming,
                    allowSelection: allowSelection,
                    synchronousExport: isStaticExport,
                    exportMaxWidth: exportWidth.map { max(60, $0 - CGFloat(indent * 16 + 28)) },
                    onOpenLink: onOpenLink,
                    onShowToast: onShowToast
                )
                .strikethrough(checked, color: bodyInk.opacity(0.45))
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            .padding(.leading, CGFloat(indent * 16 + 4))
        case let .numberedItem(indent, marker, text):
            HStack(alignment: .firstTextBaseline, spacing: 10) {
                Text(marker)
                    .font(proseFont.weight(.medium).monospacedDigit())
                    .foregroundStyle(bodyInk.opacity(0.82))
                    .frame(minWidth: 20, alignment: .leading)
                MathRichTextView(
                    text: text,
                    font: proseFont,
                    basePointSize: proseSize,
                    lineSpacing: proseSpacing,
                    inkColor: bodyInk,
                    accentColor: accentColor,
                    interpretMarkdown: true,
                    allowUnclosedTrailing: !isStaticExport && isStreaming,
                    allowSelection: allowSelection,
                    synchronousExport: isStaticExport,
                    exportMaxWidth: exportWidth.map { max(60, $0 - CGFloat(indent * 16 + 32)) },
                    onOpenLink: onOpenLink,
                    onShowToast: onShowToast
                )
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            .padding(.leading, CGFloat(indent * 16 + 2))
        case let .code(lang, code):
            CodeBlockCard(language: lang, code: code, accentColor: accentColor, staticExport: isStaticExport)
        case let .table(rows, alignments):
            if let exportWidth, isStaticExport {
                ExportMarkdownTableView(
                    rows: rows,
                    explicitAlignments: alignments,
                    contentWidth: exportWidth,
                    accentColor: accentColor,
                    bodyInk: bodyInk,
                    isDark: exportDark
                )
            } else {
                MarkdownTableCard(
                    rows: rows,
                    explicitAlignments: alignments,
                    accentColor: accentColor,
                    bodyInk: bodyInk,
                    isStreaming: isStreaming,
                    onOpenLink: onOpenLink,
                    onShowToast: onShowToast
                )
            }
        case .divider:
            Divider()
                .padding(.vertical, 4)
        case let .prose(text):
            MathRichTextView(
                text: text,
                font: proseFont,
                basePointSize: proseSize,
                lineSpacing: proseSpacing,
                inkColor: bodyInk,
                accentColor: accentColor,
                interpretMarkdown: true,
                allowUnclosedTrailing: !isStaticExport && isStreaming,
                allowSelection: allowSelection,
                synchronousExport: isStaticExport,
                exportMaxWidth: exportWidth,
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

private final class CachedTableLayoutEntry: NSObject {
    let metrics: MarkdownTableColumnMetrics
    let estimatedHeight: CGFloat

    init(metrics: MarkdownTableColumnMetrics, estimatedHeight: CGFloat) {
        self.metrics = metrics
        self.estimatedHeight = estimatedHeight
    }
}

@MainActor
private enum MarkdownTableLayoutCache {
    private static let cache: NSCache<NSString, CachedTableLayoutEntry> = {
        let c = NSCache<NSString, CachedTableLayoutEntry>()
        c.countLimit = 96
        return c
    }()

    static func layout(
        rows: [[String]],
        containerWidth: CGFloat,
        isExpanded: Bool,
        freezeFirstColumn: Bool,
        measureLineWidth: (_ text: String, _ isHeader: Bool) -> CGFloat
    ) -> (metrics: MarkdownTableColumnMetrics, estimatedHeight: CGFloat) {
        let key = makeKey(
            rows: rows,
            containerWidth: containerWidth,
            isExpanded: isExpanded,
            freezeFirstColumn: freezeFirstColumn
        ) as NSString
        if let hit = cache.object(forKey: key) {
            return (hit.metrics, hit.estimatedHeight)
        }
        let metrics = MarkdownTableColumnSizing.computeColumnWidths(
            rows: rows,
            containerWidth: containerWidth,
            isExpanded: isExpanded,
            freezeFirstColumn: freezeFirstColumn,
            measureLineWidth: measureLineWidth
        )
        let estimatedHeight = MarkdownTableColumnSizing.estimateContentHeight(
            rows: rows,
            widths: metrics.widths,
            measureLineWidth: measureLineWidth
        )
        cache.setObject(CachedTableLayoutEntry(metrics: metrics, estimatedHeight: estimatedHeight), forKey: key)
        return (metrics, estimatedHeight)
    }

    private static func makeKey(
        rows: [[String]],
        containerWidth: CGFloat,
        isExpanded: Bool,
        freezeFirstColumn: Bool
    ) -> String {
        var h: UInt64 = 14_695_981_039_346_656_037
        let prime: UInt64 = 1_099_511_628_211
        var totalChars = 0
        for row in rows {
            for cell in row {
                totalChars &+= cell.utf8.count
                for byte in cell.utf8 {
                    h ^= UInt64(byte)
                    h &*= prime
                }
                h ^= 0x1F
                h &*= prime
            }
            h ^= 0x1E
            h &*= prime
        }
        let cols = rows.first?.count ?? 0
        return "\(rows.count)x\(cols)|\(totalChars)|\(Int(containerWidth.rounded()))|\(isExpanded ? 1 : 0)|\(freezeFirstColumn ? 1 : 0)|\(String(h, radix: 16))"
    }
}

/// Static, non-scrolling, fit-to-width table renderer for `ImageRenderer` share-card snapshots:
/// avoids frame-0 geometry probes, `ScrollView` clipping, `LazyVStack`, and interactive toolbar buttons.
private struct ExportMarkdownTableView: View {
    let rows: [[String]]
    let explicitAlignments: [MarkdownTableColumnAlignment]
    let contentWidth: CGFloat
    let accentColor: Color
    let bodyInk: Color
    let isDark: Bool

    private static func measureSingleLineWidth(_ text: String, isHeader: Bool) -> CGFloat {
        #if canImport(UIKit)
        let font = UIFont.systemFont(ofSize: isHeader ? 12.5 : 13, weight: isHeader ? .semibold : .regular)
        return ceil((text as NSString).size(withAttributes: [.font: font]).width)
        #else
        return CGFloat(text.count) * (isHeader ? 7.8 : 8.1)
        #endif
    }

    var body: some View {
        let norm = MarkdownTableFormatting.normalizeRows(rows)
        let alignments = MarkdownTableFormatting.resolvedColumnAlignments(rows: norm, explicit: explicitAlignments)
        let safeW = max(120, contentWidth)
        let rawMetrics = MarkdownTableColumnSizing.computeColumnWidths(
            rows: norm,
            containerWidth: safeW,
            isExpanded: false,
            freezeFirstColumn: false,
            measureLineWidth: Self.measureSingleLineWidth
        )
        let shrink = rawMetrics.totalWidth > safeW + 0.5 ? (safeW / max(1, rawMetrics.totalWidth)) : 1.0
        let fittedWidths: [CGFloat] = {
            guard shrink < 1.0 else { return rawMetrics.widths }
            let count = max(1, rawMetrics.widths.count)
            let floorW = min(24.0, (safeW / CGFloat(count)).rounded(.down))
            let surplus = max(0.0, safeW - floorW * CGFloat(count))
            let excessWeights = rawMetrics.widths.map { max(0.0, $0 - floorW) }
            let excessSum = excessWeights.reduce(0, +)
            var assigned: CGFloat = 0
            return rawMetrics.widths.enumerated().map { idx, _ in
                if idx == count - 1 {
                    return max(floorW, safeW - assigned)
                }
                let share = excessSum > 0 ? (surplus * (excessWeights[idx] / excessSum)).rounded(.down) : 0
                let w = floorW + share
                assigned += w
                return w
            }
        }()
        let fontScale = max(0.76, shrink)
        let headerSize = max(10.5, 12.5 * fontScale)
        let cellSize = max(10.5, 13.0 * fontScale)
        let cellPadH: CGFloat = shrink < 0.85 ? 6 : 9
        let cardFill = isDark ? Color.white.opacity(0.06) : Color.white.opacity(0.84)
        let borderColor = isDark ? Color.white.opacity(0.14) : Color.black.opacity(0.10)
        let headerTint = isDark ? accentColor.opacity(0.20) : accentColor.opacity(0.10)
        let zebraTint = isDark ? Color.white.opacity(0.04) : Color.black.opacity(0.025)
        let rowDivider = isDark ? Color.white.opacity(0.10) : Color.black.opacity(0.08)
        let headerDivider = accentColor.opacity(isDark ? 0.32 : 0.22)
        let colDivider = isDark ? Color.white.opacity(0.07) : Color.black.opacity(0.06)

        VStack(alignment: .leading, spacing: 0) {
            ForEach(Array(norm.enumerated()), id: \.offset) { rIdx, cols in
                let isHeader = (rIdx == 0)
                let rowBg: Color = isHeader ? headerTint : (rIdx % 2 == 0 ? zebraTint : .clear)
                TableRowLayout(columnWidths: fittedWidths) {
                    ForEach(Array(cols.enumerated()), id: \.offset) { cIdx, rawCell in
                        let align = cIdx < alignments.count ? alignments[cIdx] : .leading
                        let textAlign: TextAlignment = align == .trailing ? .trailing : (align == .center ? .center : .leading)
                        let hAlign: HorizontalAlignment = align == .trailing ? .trailing : (align == .center ? .center : .leading)
                        let displayText = MarkdownTableFormatting.displayCellText(rawCell)
                        let isEmptyCell = displayText == "—" && rawCell.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty

                        MathRichTextView(
                            text: displayText,
                            font: .system(size: isHeader ? headerSize : cellSize, weight: isHeader ? .semibold : .regular),
                            basePointSize: isHeader ? headerSize : cellSize,
                            lineSpacing: 2.5,
                            inkColor: isHeader ? bodyInk : (isEmptyCell ? bodyInk.opacity(0.5) : bodyInk.opacity(0.94)),
                            accentColor: accentColor,
                            interpretMarkdown: true,
                            allowSelection: false,
                            compactDisplayMath: true,
                            synchronousExport: true,
                            exportMaxWidth: max(8, fittedWidths[cIdx] - cellPadH * 2)
                        )
                        .multilineTextAlignment(textAlign)
                        .monospacedDigit()
                        .padding(.horizontal, cellPadH)
                        .padding(.vertical, isHeader ? 8 : 7)
                        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: Alignment(horizontal: hAlign, vertical: .top))
                        .background(rowBg)
                        .clipped()
                        .overlay(alignment: .trailing) {
                            if cIdx < cols.count - 1 {
                                Rectangle().fill(colDivider).frame(width: 0.5)
                            }
                        }
                    }
                }
                if rIdx < norm.count - 1 {
                    Rectangle()
                        .fill(isHeader ? headerDivider : rowDivider)
                        .frame(height: isHeader ? 0.9 : 0.5)
                }
            }
        }
        .frame(width: fittedWidths.reduce(0, +), alignment: .leading)
        .background(cardFill)
        .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: 12, style: .continuous)
                .strokeBorder(borderColor, lineWidth: 0.7)
        )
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

    private func copyMarkdown(normalized: [[String]]) {
        let md = MarkdownTableFormatting.markdownString(rows: normalized, alignments: explicitAlignments)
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

    private func copyCSV(normalized: [[String]]) {
        let csv = MarkdownTableFormatting.csvString(rows: normalized)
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
        let norm = MarkdownTableFormatting.normalizeRows(rows)
        let columnCount = max(1, norm.first?.count ?? 1)
        let dataRowCount = max(0, norm.count - 1)
        let alignments = MarkdownTableFormatting.resolvedColumnAlignments(rows: norm, explicit: explicitAlignments)
        let effectiveFreeze = freezeFirstColumn && columnCount >= 4
        let cachedLayout = MarkdownTableLayoutCache.layout(
            rows: norm,
            containerWidth: cardWidth,
            isExpanded: false,
            freezeFirstColumn: effectiveFreeze,
            measureLineWidth: Self.measureSingleLineWidth
        )
        let inlineMetrics = cachedLayout.metrics
        let estimatedH = cachedLayout.estimatedHeight
        let isInlineVerticallyScrollable = ((norm.count > 36 || measuredInlineHeight <= 0) ? estimatedH : measuredInlineHeight) > inlineMaxHeight + 1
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
                    copyMarkdown(normalized: norm)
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
                        copyMarkdown(normalized: norm)
                    } label: {
                        Label(store.t("复制 Markdown"), systemImage: "doc.on.doc")
                    }
                    Button {
                        copyCSV(normalized: norm)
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
                onCopyMarkdown: { copyMarkdown(normalized: norm) },
                onCopyCSV: { copyCSV(normalized: norm) },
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
        let cachedLayout = MarkdownTableLayoutCache.layout(
            rows: normalizedRows,
            containerWidth: availableW,
            isExpanded: true,
            freezeFirstColumn: effectiveFreeze,
            measureLineWidth: Self.measureSingleLineWidth
        )
        let metrics = cachedLayout.metrics
        let estimatedH = cachedLayout.estimatedHeight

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
        (normalizedRows.count > 36 || measuredHeight <= 0) ? estimatedContentHeight : measuredHeight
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

            if normalizedRows.count > 36 {
                LazyVStack(alignment: .leading, spacing: 0) {
                    bodyRowsView(
                        solidSurface: solidSurface,
                        zebraTint: zebraTint,
                        rowDivider: rowDivider,
                        colDivider: colDivider,
                        frozenDivider: frozenDivider
                    )
                }
            } else {
                bodyRowsView(
                    solidSurface: solidSurface,
                    zebraTint: zebraTint,
                    rowDivider: rowDivider,
                    colDivider: colDivider,
                    frozenDivider: frozenDivider
                )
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
    private func bodyRowsView(
        solidSurface: Color,
        zebraTint: Color,
        rowDivider: Color,
        colDivider: Color,
        frozenDivider: Color
    ) -> some View {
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
    var staticExport: Bool = false
    @State private var copied = false

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            HStack {
                Text(language.uppercased())
                    .font(.system(size: 10, weight: .bold, design: .monospaced))
                    .foregroundStyle(Color(hex: 0x94A3B8))
                Spacer()
                if !staticExport {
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
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 8)
            .background(Color.white.opacity(0.06))

            if staticExport {
                Text(code)
                    .font(.system(size: 11.5, design: .monospaced))
                    .foregroundStyle(Color(hex: 0xE2E8F0))
                    .fixedSize(horizontal: false, vertical: true)
                    .padding(12)
            } else {
                ScrollView(.horizontal, showsIndicators: false) {
                    Text(code)
                        .font(.system(size: 12, design: .monospaced))
                        .foregroundStyle(Color(hex: 0xE2E8F0))
                        .textSelection(.enabled)
                        .padding(12)
                }
            }
        }
        .background(Color(hex: 0x0B101C))
        .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).strokeBorder(Color.white.opacity(0.10), lineWidth: 0.8))
    }
}


#if canImport(UIKit)
/// Thread-safe memory + persistent disk cache for Markdown remote/base64 generated images so signed
struct MarkdownGeneratedImageCard: View {
    @Environment(AppStore.self) private var store
    let alt: String
    let urlString: String
    let accentColor: Color
    var boundWorkspaceName: String? = nil
    var staticExport: Bool = false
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
        let resolvedImage: UIImage? = loadedImage ?? {
            guard staticExport else { return nil }
            if !isRemoteOrDataURL, let local = resolveRelativeWorkspaceImage(urlString) {
                return UIImage(contentsOfFile: local.path)
            }
            return MediaAssetCache.shared.cachedRemoteImage(for: urlString)
        }()
        if staticExport {
            if let img = resolvedImage {
                Image(uiImage: img)
                    .resizable()
                    .scaledToFit()
                    .frame(maxWidth: .infinity, maxHeight: 340)
                    .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
                    .overlay(
                        RoundedRectangle(cornerRadius: 14, style: .continuous)
                            .strokeBorder(Color.primary.opacity(dark ? 0.14 : 0.08), lineWidth: 0.7)
                    )
            } else if !alt.isEmpty {
                Text("[\(alt)]")
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }
        } else {
        VStack(alignment: .leading, spacing: 6) {
            if let img = resolvedImage {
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
                if !isRemoteOrDataURL {
                    HStack(spacing: 8) {
                        Image(systemName: "photo")
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                        Text(alt.isEmpty ? urlString : alt)
                            .font(.caption.weight(.medium))
                            .foregroundStyle(.secondary)
                            .lineLimit(2)
                    }
                    .padding(.horizontal, 12)
                    .padding(.vertical, 8)
                    .background(
                        RoundedRectangle(cornerRadius: 12, style: .continuous)
                            .fill(dark ? Color.white.opacity(0.06) : Color(hex: 0xF3F4F6))
                    )
                } else {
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
                }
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
            let targetURLString: String
            if !isRemoteOrDataURL {
                guard let resolvedFile = resolveRelativeWorkspaceImage(urlString) else {
                    loadError = "missing"
                    return
                }
                targetURLString = resolvedFile.absoluteString
            } else {
                targetURLString = urlString
            }
            do {
                let res = try await MediaAssetCache.shared.loadRemoteImage(for: targetURLString)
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

    private var isRemoteOrDataURL: Bool {
        let lower = urlString.lowercased()
        return lower.hasPrefix("http://") || lower.hasPrefix("https://")
            || lower.hasPrefix("data:image/") || lower.hasPrefix("file://")
    }

    private func resolveRelativeWorkspaceImage(_ relative: String) -> URL? {
        let cleaned = relative.hasPrefix("./") ? String(relative.dropFirst(2)) : relative
        guard !cleaned.isEmpty, !cleaned.hasPrefix("/"), !cleaned.contains("..") else { return nil }
        let root = store.defaultSandboxDirectoryURL().standardizedFileURL
        let candidate = root.appendingPathComponent(cleaned).standardizedFileURL
        guard candidate.path.hasPrefix(root.path + "/"),
              FileManager.default.fileExists(atPath: candidate.path) else {
            return nil
        }
        return candidate
    }
}

private enum GitHubAlertKind {
    case note, tip, important, warning, caution

    var title: String {
        switch self {
        case .note: return "NOTE"
        case .tip: return "TIP"
        case .important: return "IMPORTANT"
        case .warning: return "WARNING"
        case .caution: return "CAUTION"
        }
    }

    var iconName: String {
        switch self {
        case .note: return "info.circle.fill"
        case .tip: return "lightbulb.fill"
        case .important: return "exclamationmark.bubble.fill"
        case .warning: return "exclamationmark.triangle.fill"
        case .caution: return "octagon.fill"
        }
    }

    var tintColor: Color {
        switch self {
        case .note: return Color(hex: 0x3B82F6)
        case .tip: return Color(hex: 0x10B981)
        case .important: return Color(hex: 0x8B5CF6)
        case .warning: return Color(hex: 0xF59E0B)
        case .caution: return Color(hex: 0xEF4444)
        }
    }

    static func parse(from text: String) -> (kind: GitHubAlertKind, body: String)? {
        let lines = text.components(separatedBy: .newlines)
        guard let first = lines.first?.trimmingCharacters(in: .whitespaces).uppercased() else { return nil }
        let kind: GitHubAlertKind
        switch first {
        case "[!NOTE]": kind = .note
        case "[!TIP]": kind = .tip
        case "[!IMPORTANT]": kind = .important
        case "[!WARNING]": kind = .warning
        case "[!CAUTION]": kind = .caution
        default: return nil
        }
        let body = lines.dropFirst().joined(separator: "\n").trimmingCharacters(in: .whitespacesAndNewlines)
        return (kind, body)
    }
}

private struct DetailsDisclosureCard: View {
    let summary: String
    let bodyMarkdown: String
    let theme: AppVisualTheme
    let accentColor: Color
    let bodyInk: Color
    let isStreaming: Bool
    let staticExport: Bool
    let isDark: Bool
    let boundWorkspaceName: String?
    let childRenderMode: MarkdownRenderMode
    let compactSecondary: Bool
    let quoteDepth: Int
    let onOpenLink: (URL) -> Void
    let onOpenFile: ((DeliveredFile) -> Void)?
    let onSaveImageToWorkspace: ((Data, String) -> String?)?
    let onShowToast: ((String) -> Void)?

    @State private var isExpanded = false

    var body: some View {
        let expanded = staticExport || isExpanded
        VStack(alignment: .leading, spacing: 8) {
            Button {
                guard !staticExport else { return }
                withAnimation(.snappy(duration: 0.2)) { isExpanded.toggle() }
            } label: {
                HStack(spacing: 7) {
                    Image(systemName: "chevron.right")
                        .font(.system(size: 11, weight: .semibold))
                        .foregroundStyle(accentColor)
                        .rotationEffect(.degrees(expanded ? 90 : 0))
                    Text(summary)
                        .font(.system(size: staticExport ? 13.5 : 14.5, weight: .semibold))
                        .foregroundStyle(bodyInk)
                        .multilineTextAlignment(.leading)
                    Spacer(minLength: 0)
                }
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)

            if expanded && !bodyMarkdown.isEmpty {
                if quoteDepth < 3 {
                    RichMarkdownView(
                        markdown: bodyMarkdown,
                        theme: theme,
                        accentColor: accentColor,
                        isStreaming: isStreaming,
                        streamKey: nil,
                        boundWorkspaceName: boundWorkspaceName,
                        renderMode: childRenderMode,
                        compactSecondary: compactSecondary,
                        quoteDepth: quoteDepth,
                        onOpenLink: onOpenLink,
                        onOpenFile: onOpenFile,
                        onSaveImageToWorkspace: onSaveImageToWorkspace,
                        onShowToast: onShowToast
                    )
                } else {
                    Text(bodyMarkdown)
                        .font(.footnote)
                        .foregroundStyle(bodyInk.opacity(0.88))
                }
            }
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 10)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(
            RoundedRectangle(cornerRadius: 12, style: .continuous)
                .fill(isDark ? Color.white.opacity(0.055) : Color.black.opacity(0.035))
        )
        .overlay(
            RoundedRectangle(cornerRadius: 12, style: .continuous)
                .strokeBorder(isDark ? Color.white.opacity(0.10) : Color.black.opacity(0.07), lineWidth: 0.6)
        )
    }
}
#endif

func formatCompactTokens(_ tokens: Int) -> String {
    if tokens >= 1_000_000 { return String(format: "%.1fM tok", Double(tokens) / 1_000_000.0) }
    if tokens >= 1_000 { return String(format: "%.1fK tok", Double(tokens) / 1_000.0) }
    return "\(tokens) tok"
}

