import CoreGraphics
import Foundation

// MARK: - Markdown Table Alignment, Formatting & Deterministic Column Layout Engine

public enum MarkdownTableColumnAlignment: Equatable, Sendable {
    case unspecified
    case leading
    case center
    case trailing
}

public struct MarkdownTableColumnMetrics: Equatable, Sendable {
    public let widths: [CGFloat]
    public let totalWidth: CGFloat
    public let isHorizontallyScrollable: Bool

    public init(widths: [CGFloat], totalWidth: CGFloat, isHorizontallyScrollable: Bool) {
        self.widths = widths
        self.totalWidth = totalWidth
        self.isHorizontallyScrollable = isHorizontallyScrollable
    }
}

public enum MarkdownTableFormatting {
    /// Parses Markdown pipe table separator cells (`:---`, `:---:`, `---:`, `---`) into column alignments.
    public static func parseSeparatorAlignments(_ separatorCells: [String]) -> [MarkdownTableColumnAlignment] {
        separatorCells.map { raw in
            let trimmed = raw.trimmingCharacters(in: .whitespaces)
            let leftColon = trimmed.hasPrefix(":")
            let rightColon = trimmed.hasSuffix(":") && trimmed.count >= 2
            if leftColon && rightColon { return .center }
            if rightColon { return .trailing }
            if leftColon { return .leading }
            return .unspecified
        }
    }

    /// Normalizes ragged table rows into a rectangular matrix with at least 1 column.
    public static func normalizeRows(_ rows: [[String]]) -> [[String]] {
        let cols = max(1, rows.map(\.count).max() ?? 0)
        return rows.map { row in
            if row.count >= cols { return Array(row.prefix(cols)) }
            return row + Array(repeating: "", count: cols - row.count)
        }
    }

    /// Converts HTML `<br>`, `<br/>`, `<br />` tags outside inline code backticks into newlines.
    public static func convertLineBreakTagsOutsideCode(_ raw: String) -> String {
        guard raw.contains("<"), raw.contains(">") else { return raw }
        let chars = Array(raw)
        let n = chars.count
        var out = ""
        out.reserveCapacity(raw.count)
        var i = 0
        var inBacktickTicks = 0

        while i < n {
            let ch = chars[i]
            if ch == "`" {
                var run = 0
                while i + run < n && chars[i + run] == "`" { run += 1 }
                if inBacktickTicks == 0 {
                    inBacktickTicks = run
                } else if inBacktickTicks == run {
                    inBacktickTicks = 0
                }
                out.append(contentsOf: chars[i..<(i + run)])
                i += run
                continue
            }

            if inBacktickTicks == 0 && ch == "<" {
                // Match case-insensitive `<br>`, `<br/>`, `<br />`, `<br  />`
                var j = i + 1
                if j + 1 < n,
                   (chars[j] == "b" || chars[j] == "B"),
                   (chars[j + 1] == "r" || chars[j + 1] == "R") {
                    j += 2
                    while j < n && (chars[j] == " " || chars[j] == "\t") { j += 1 }
                    if j < n && chars[j] == "/" {
                        j += 1
                        while j < n && (chars[j] == " " || chars[j] == "\t") { j += 1 }
                    }
                    if j < n && chars[j] == ">" {
                        out.append("\n")
                        i = j + 1
                        continue
                    }
                }
            }

            out.append(ch)
            i += 1
        }
        return out
    }

    /// Returns cleaned cell text for display inside a rendered table cell (empty becomes `"—"`).
    public static func displayCellText(_ raw: String) -> String {
        let converted = convertLineBreakTagsOutsideCode(raw)
            .trimmingCharacters(in: .whitespacesAndNewlines)
        return converted.isEmpty ? "—" : converted
    }

    /// Returns clean cell text suitable for copying a single cell to the clipboard.
    public static func plainCellCopyText(_ raw: String) -> String {
        convertLineBreakTagsOutsideCode(raw)
            .trimmingCharacters(in: .whitespacesAndNewlines)
    }

    /// Serializes normalized rows and column alignments back into a valid Markdown pipe table
    /// (escapes `|` and preserves line breaks as `<br>` so copied Markdown never breaks row syntax).
    public static func markdownString(
        rows: [[String]],
        alignments: [MarkdownTableColumnAlignment] = []
    ) -> String {
        let norm = normalizeRows(rows)
        guard let header = norm.first else { return "" }
        let colCount = header.count

        func escapeCell(_ raw: String) -> String {
            raw
                .replacingOccurrences(of: "\r\n", with: "<br>")
                .replacingOccurrences(of: "\n", with: "<br>")
                .replacingOccurrences(of: "\r", with: "<br>")
                .replacingOccurrences(of: "|", with: "\\|")
        }

        let sep: [String] = (0..<colCount).map { idx in
            let align = idx < alignments.count ? alignments[idx] : .unspecified
            switch align {
            case .leading: return ":---"
            case .center: return ":---:"
            case .trailing: return "---:"
            case .unspecified: return "---"
            }
        }

        let headerLine = "| " + header.map(escapeCell).joined(separator: " | ") + " |"
        let sepLine = "| " + sep.joined(separator: " | ") + " |"
        let bodyLines = norm.dropFirst().map { row in
            "| " + row.map(escapeCell).joined(separator: " | ") + " |"
        }
        return ([headerLine, sepLine] + bodyLines).joined(separator: "\n")
    }

    /// Serializes table rows into RFC-4180 compliant CSV (with `<br>` converted to real cell newlines).
    public static func csvString(rows: [[String]]) -> String {
        let norm = normalizeRows(rows)
        return norm.map { row in
            row.map { raw in
                let value = convertLineBreakTagsOutsideCode(raw)
                let needsQuotes = value.contains(",") || value.contains("\"") || value.contains("\n") || value.contains("\r")
                if needsQuotes {
                    let escaped = value.replacingOccurrences(of: "\"", with: "\"\"")
                    return "\"\(escaped)\""
                }
                return value
            }.joined(separator: ",")
        }.joined(separator: "\n")
    }

    /// Detects predominantly numeric/percentage/currency/unit cells for smart right-alignment fallback.
    public static func isNumericValueCell(_ raw: String) -> Bool {
        let stripped = raw
            .replacingOccurrences(of: "**", with: "")
            .replacingOccurrences(of: "`", with: "")
            .trimmingCharacters(in: .whitespacesAndNewlines)
        guard !stripped.isEmpty, stripped.count <= 24, !stripped.contains("$") || stripped.hasPrefix("$") else {
            return false
        }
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

    /// Resolves final alignment per column: explicit Markdown alignment takes precedence;
    /// `.unspecified` falls back to right-alignment when >= 72% of non-empty body cells are numeric.
    public static func resolvedColumnAlignments(
        rows: [[String]],
        explicit: [MarkdownTableColumnAlignment]
    ) -> [MarkdownTableColumnAlignment] {
        let norm = normalizeRows(rows)
        let cols = norm.first?.count ?? 1
        return (0..<cols).map { cIdx in
            if cIdx < explicit.count, explicit[cIdx] != .unspecified {
                return explicit[cIdx]
            }
            guard norm.count > 1 else { return .leading }
            let samples = norm.dropFirst()
                .map { $0[cIdx].trimmingCharacters(in: .whitespacesAndNewlines) }
                .filter { !$0.isEmpty }
            guard !samples.isEmpty else { return .leading }
            let numericCount = samples.filter(isNumericValueCell).count
            return (Double(numericCount) / Double(samples.count) >= 0.72) ? .trailing : .leading
        }
    }

    /// Fast detector used for user chat bubbles to determine whether a message contains a Markdown pipe table.
    public static func containsMarkdownTable(_ text: String) -> Bool {
        guard text.contains("|"), text.contains("-") else { return false }
        var prevHadPipe = false
        var hasSeparatorCandidate = false
        for rawLine in text.split(omittingEmptySubsequences: false, whereSeparator: \.isNewline) {
            let trimmed = rawLine.trimmingCharacters(in: .whitespaces)
            if trimmed.isEmpty {
                prevHadPipe = false
                continue
            }
            if prevHadPipe && isPipeSeparatorCandidate(trimmed) {
                hasSeparatorCandidate = true
                break
            }
            prevHadPipe = trimmed.contains("|")
        }
        guard hasSeparatorCandidate else { return false }
        return MarkdownBlockParser.parse(text, isStreaming: false).contains { block in
            if case .table = block { return true }
            return false
        }
    }

    private static func isPipeSeparatorCandidate(_ trimmed: String) -> Bool {
        var dashCount = 0
        var hasPipe = false
        for scalar in trimmed.unicodeScalars {
            switch scalar {
            case "-": dashCount += 1
            case "|": hasPipe = true
            case ":", " ", "\t": break
            default: return false
            }
        }
        return hasPipe && dashCount >= 2
    }
}

public enum MarkdownTableColumnSizing {
    /// Computes the maximum inline viewport height (~45% of screen height, clamped to 320–400pt).
    public static func inlineMaxTableHeight(viewportHeight: CGFloat) -> CGFloat {
        let safeHeight = viewportHeight > 200 ? viewportHeight : 852
        return min(400, max(320, (safeHeight * 0.45).rounded()))
    }

    /// Computes deterministic per-column widths that keep short tokens crisp, cap long prose columns,
    /// constrain frozen column 0 on narrow screens, and stretch narrow tables cleanly to container width.
    public static func computeColumnWidths(
        rows: [[String]],
        containerWidth: CGFloat,
        isExpanded: Bool,
        freezeFirstColumn: Bool,
        measureLineWidth: (_ text: String, _ isHeader: Bool) -> CGFloat
    ) -> MarkdownTableColumnMetrics {
        let norm = MarkdownTableFormatting.normalizeRows(rows)
        let colCount = norm.first?.count ?? 1
        guard colCount > 0 else {
            return MarkdownTableColumnMetrics(widths: [max(120, containerWidth)], totalWidth: max(120, containerWidth), isHorizontallyScrollable: false)
        }

        let horizontalChrome: CGFloat = 30 // 12pt leading + 12pt trailing + 6pt safety buffer
        let minColWidth: CGFloat = isExpanded ? 68 : 60
        let normalMaxColWidth: CGFloat = isExpanded
            ? 310
            : (colCount <= 2 ? 240 : (colCount == 3 ? 220 : 210))
        let safeContainer = containerWidth > 40 ? containerWidth : (isExpanded ? 390 : 340)
        let frozenCol0MaxWidth: CGFloat = isExpanded
            ? min(156, max(100, (safeContainer * 0.34).rounded()))
            : min(124, max(88, (safeContainer * 0.34).rounded()))

        // Sample rows for O(1) layout cost on massive tables (> 80 rows)
        let sampledIndices: [Int]
        if norm.count <= 80 {
            sampledIndices = Array(0..<norm.count)
        } else {
            sampledIndices = Array(0..<60) + Array((norm.count - 20)..<norm.count)
        }

        var naturalWidths = Array(repeating: minColWidth, count: colCount)
        for cIdx in 0..<colCount {
            let isFrozenCol0 = freezeFirstColumn && cIdx == 0 && colCount >= 4
            let maxW = isFrozenCol0 ? frozenCol0MaxWidth : normalMaxColWidth
            var widestLine: CGFloat = 0

            for rIdx in sampledIndices {
                let isHeader = (rIdx == 0)
                let display = MarkdownTableFormatting.displayCellText(norm[rIdx][cIdx])
                let cleaned = stripMeasurementMarkdown(display)
                for line in cleaned.split(separator: "\n", omittingEmptySubsequences: false) {
                    let lineStr = String(line)
                    guard !lineStr.isEmpty else { continue }
                    let measured = measureLineWidth(lineStr, isHeader)
                    if measured > widestLine {
                        widestLine = measured
                        if widestLine + horizontalChrome >= maxW {
                            break
                        }
                    }
                }
                if widestLine + horizontalChrome >= maxW {
                    break
                }
            }

            let rawWidth = ceil(widestLine + horizontalChrome)
            naturalWidths[cIdx] = max(minColWidth, min(maxW, rawWidth))
        }

        let naturalTotal = naturalWidths.reduce(0, +)
        if containerWidth > 40 && naturalTotal < containerWidth && !freezeFirstColumn {
            let extra = containerWidth - naturalTotal
            var stretched = naturalWidths
            let weightSum = max(1, naturalTotal)
            var assigned: CGFloat = 0
            for i in 0..<colCount {
                if i == colCount - 1 {
                    stretched[i] = max(minColWidth, naturalWidths[i] + (extra - assigned))
                } else {
                    let share = (extra * (naturalWidths[i] / weightSum)).rounded(.down)
                    stretched[i] = naturalWidths[i] + share
                    assigned += share
                }
            }
            let total = stretched.reduce(0, +)
            return MarkdownTableColumnMetrics(widths: stretched, totalWidth: total, isHorizontallyScrollable: false)
        }

        let scrollable = naturalTotal > safeContainer + 0.5
        return MarkdownTableColumnMetrics(widths: naturalWidths, totalWidth: naturalTotal, isHorizontallyScrollable: scrollable)
    }

    /// Fast conservative content height estimate used only before `.onGeometryChange` reports exact height.
    public static func estimateContentHeight(
        rows: [[String]],
        widths: [CGFloat],
        measureLineWidth: (_ text: String, _ isHeader: Bool) -> CGFloat
    ) -> CGFloat {
        let norm = MarkdownTableFormatting.normalizeRows(rows)
        guard !norm.isEmpty else { return 0 }
        let padH: CGFloat = 24
        let sampleLimit = min(norm.count, 80)
        var total: CGFloat = 0

        for rIdx in 0..<sampleLimit {
            let row = norm[rIdx]
            let isHeader = (rIdx == 0)
            let lineHeight: CGFloat = isHeader ? 20 : 21.5
            let padV: CGFloat = isHeader ? 20 : 18
            var maxLines = 1
            for cIdx in 0..<min(row.count, widths.count) {
                let innerW = max(24, widths[cIdx] - padH)
                let display = MarkdownTableFormatting.displayCellText(row[cIdx])
                let cleaned = stripMeasurementMarkdown(display)
                var cellLines = 0
                for seg in cleaned.split(separator: "\n", omittingEmptySubsequences: false) {
                    let w = measureLineWidth(String(seg), isHeader)
                    cellLines += max(1, Int(ceil(w / innerW)))
                }
                if isHeader {
                    cellLines = min(2, cellLines)
                }
                maxLines = max(maxLines, cellLines)
            }
            total += CGFloat(maxLines) * lineHeight + padV + (isHeader ? 1.0 : 0.5)
        }
        if norm.count > sampleLimit {
            return total * CGFloat(norm.count) / CGFloat(sampleLimit)
        }
        return total
    }

    private static func stripMeasurementMarkdown(_ text: String) -> String {
        text
            .replacingOccurrences(of: "**", with: "")
            .replacingOccurrences(of: "__", with: "")
            .replacingOccurrences(of: "`", with: "")
    }
}
