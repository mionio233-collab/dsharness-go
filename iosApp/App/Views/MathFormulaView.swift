import CoreText
import DSHarnessCore
import SwiftUI
#if canImport(UIKit)
import UIKit
#endif

// MARK: - Native Offline CoreGraphics + CoreText LaTeX Math Renderer

#if canImport(UIKit)
struct RenderedMathFormula: @unchecked Sendable {
    let image: UIImage
    let size: CGSize
    let ascent: CGFloat
    let descent: CGFloat
}

private final class CachedMathFormulaEntry: NSObject {
    let value: RenderedMathFormula
    let cost: Int
    init(_ value: RenderedMathFormula, cost: Int) {
        self.value = value
        self.cost = cost
    }
}

/// High-speed, 100% offline LaTeX math typesetter backed by CoreText & CoreGraphics.
/// Thread-safe via NSCache so views can hit cache synchronously on frame 0 and rasterize
/// cache misses off the main thread without janking 120Hz scrolling or composer typing.
final class NativeMathTypesetter: @unchecked Sendable {
    static let shared = NativeMathTypesetter()

    private let cache: NSCache<NSString, CachedMathFormulaEntry> = {
        let c = NSCache<NSString, CachedMathFormulaEntry>()
        c.countLimit = 420
        c.totalCostLimit = 28 * 1024 * 1024
        return c
    }()

    private let draftCache: NSCache<NSString, CachedMathFormulaEntry> = {
        let c = NSCache<NSString, CachedMathFormulaEntry>()
        c.countLimit = 48
        c.totalCostLimit = 4 * 1024 * 1024
        return c
    }()

    private var memoryWarningObserver: NSObjectProtocol?

    private init() {
        memoryWarningObserver = NotificationCenter.default.addObserver(
            forName: UIApplication.didReceiveMemoryWarningNotification,
            object: nil,
            queue: nil
        ) { [weak self] _ in
            self?.cache.removeAllObjects()
            self?.draftCache.removeAllObjects()
        }
    }

    func cacheKey(
        latex: String,
        fontSize: CGFloat,
        isDisplay: Bool,
        inkColor: UIColor,
        scale: CGFloat = 3.0
    ) -> String {
        let trimmed = latex.trimmingCharacters(in: .whitespacesAndNewlines)
        let effectiveScale = max(2.0, min(3.0, scale > 0 ? scale : 3.0))
        let colorKey = Self.colorCacheKey(inkColor)
        return "\(trimmed)|\(Int((fontSize * 10).rounded()))|\(isDisplay ? 1 : 0)|\(colorKey)|\(Int(effectiveScale))"
    }

    func cachedRender(
        latex: String,
        fontSize: CGFloat,
        isDisplay: Bool,
        inkColor: UIColor,
        scale: CGFloat = 3.0
    ) -> RenderedMathFormula? {
        let key = cacheKey(latex: latex, fontSize: fontSize, isDisplay: isDisplay, inkColor: inkColor, scale: scale) as NSString
        if let hit = cache.object(forKey: key) {
            return hit.value
        }
        if let draftHit = draftCache.object(forKey: key) {
            return draftHit.value
        }
        return nil
    }

    func renderAsync(
        latex: String,
        fontSize: CGFloat,
        isDisplay: Bool,
        inkColor: UIColor,
        scale: CGFloat = 3.0,
        allowUnclosedTrailing: Bool = false
    ) async -> RenderedMathFormula {
        if let hit = cachedRender(latex: latex, fontSize: fontSize, isDisplay: isDisplay, inkColor: inkColor, scale: scale) {
            return hit
        }
        let concreteColor = Self.concreteColor(inkColor)
        return await Task.detached(priority: .userInitiated) {
            self.render(
                latex: latex,
                fontSize: fontSize,
                isDisplay: isDisplay,
                inkColor: concreteColor,
                scale: scale,
                allowUnclosedTrailing: allowUnclosedTrailing
            )
        }.value
    }

    func render(
        latex: String,
        fontSize: CGFloat,
        isDisplay: Bool,
        inkColor: UIColor,
        scale: CGFloat = 3.0,
        allowUnclosedTrailing: Bool = false
    ) -> RenderedMathFormula {
        let trimmed = latex.trimmingCharacters(in: .whitespacesAndNewlines)
        let effectiveScale = max(2.0, min(3.0, scale > 0 ? scale : 3.0))
        let colorKey = Self.colorCacheKey(inkColor)
        let key = "\(trimmed)|\(Int((fontSize * 10).rounded()))|\(isDisplay ? 1 : 0)|\(colorKey)|\(Int(effectiveScale))" as NSString

        if let hit = cache.object(forKey: key) {
            return hit.value
        }
        if let draftHit = draftCache.object(forKey: key) {
            if !allowUnclosedTrailing && draftHit.cost <= 28 * 1024 * 1024 {
                cache.setObject(draftHit, forKey: key, cost: draftHit.cost)
            }
            return draftHit.value
        }

        let concrete = Self.concreteColor(inkColor)
        let ast = LaTeXMathParser.parse(trimmed)
        let ctx = LayoutContext(inkColor: concrete)
        let box = ctx.layoutRoot(ast, fontSize: fontSize, isDisplay: isDisplay)

        let padX: CGFloat = isDisplay ? 4.0 : 1.5
        let padY: CGFloat = isDisplay ? 3.0 : 1.0
        let totalW = max(2.0, ceil(box.width + padX * 2))
        let ascent = max(1.0, ceil(box.ascent + padY))
        let descent = max(0.0, ceil(box.descent + padY))
        let totalH = max(2.0, ascent + descent)
        let size = CGSize(width: totalW, height: totalH)

        let format = UIGraphicsImageRendererFormat()
        format.scale = min(effectiveScale, 4096 / totalW, 2048 / totalH)
        format.opaque = false
        let renderer = UIGraphicsImageRenderer(size: size, format: format)
        let img = renderer.image { rendererCtx in
            let cg = rendererCtx.cgContext
            cg.setAllowsAntialiasing(true)
            cg.setShouldAntialias(true)
            cg.setAllowsFontSmoothing(true)
            cg.setShouldSmoothFonts(true)
            box.draw(cg, CGPoint(x: padX, y: ascent))
        }

        let rendered = RenderedMathFormula(image: img, size: size, ascent: ascent, descent: descent)
        let pixelCost = max(1024, Int(totalW * format.scale * totalH * format.scale * 4))
        let entry = CachedMathFormulaEntry(rendered, cost: pixelCost)
        if allowUnclosedTrailing {
            if pixelCost <= 4 * 1024 * 1024 {
                draftCache.setObject(entry, forKey: key, cost: pixelCost)
            }
        } else {
            if pixelCost <= 28 * 1024 * 1024 {
                cache.setObject(entry, forKey: key, cost: pixelCost)
            }
        }
        return rendered
    }

    static func concreteColor(_ color: UIColor) -> UIColor {
        var r: CGFloat = 0, g: CGFloat = 0, b: CGFloat = 0, a: CGFloat = 1
        if color.getRed(&r, green: &g, blue: &b, alpha: &a) {
            return UIColor(red: r, green: g, blue: b, alpha: a)
        }
        var w: CGFloat = 0
        if color.getWhite(&w, alpha: &a) {
            return UIColor(white: w, alpha: a)
        }
        return color
    }

    /// Pre-rasterizes every display/inline/table-cell LaTeX formula inside a Markdown document into `cache`
    /// (safe to invoke off the main thread) so `ImageRenderer` snapshot export hits 100% cache synchronously.
    func prewarm(
        markdown: String,
        inkColor: UIColor,
        baseFontSize: CGFloat = 14.5,
        scale: CGFloat = 3.0,
        detectBareLaTeX: Bool = false
    ) {
        let concrete = Self.concreteColor(inkColor)
        var baseAlpha: CGFloat = 1.0
        var r: CGFloat = 0, g: CGFloat = 0, b: CGFloat = 0
        if concrete.getRed(&r, green: &g, blue: &b, alpha: &baseAlpha) {
            // baseAlpha extracted
        } else {
            var w: CGFloat = 0
            concrete.getWhite(&w, alpha: &baseAlpha)
        }
        func scaledInk(_ factor: CGFloat) -> UIColor {
            concrete.withAlphaComponent(baseAlpha * factor)
        }
        let blocks = MarkdownBlockParser.parse(markdown, isStreaming: false)
        func prewarmInline(_ text: String, fontSize: CGFloat, ink: UIColor) {
            guard MathMarkdownParser.containsMath(text, detectBareLaTeX: detectBareLaTeX) else { return }
            let segs = MathMarkdownParser.parseInlineSegments(text, allowUnclosedTrailing: false, detectBareLaTeX: detectBareLaTeX)
            for seg in segs {
                switch seg {
                case .text: break
                case let .inlineMath(latex):
                    _ = render(latex: latex, fontSize: fontSize, isDisplay: false, inkColor: ink, scale: scale)
                case let .displayMath(latex):
                    _ = render(latex: latex, fontSize: max(15.5, fontSize + 1.5), isDisplay: true, inkColor: ink, scale: scale)
                }
            }
        }
        func prewarmBlocks(_ blocks: [MarkdownBlock], depth: Int) {
            for block in blocks {
                switch block {
                case let .mathBlock(latex):
                    _ = render(latex: latex, fontSize: max(16.0, baseFontSize + 2.0), isDisplay: true, inkColor: concrete, scale: scale)
                case let .heading(level, text):
                    let sz: CGFloat = level == 1 ? 18 : (level == 2 ? 16.5 : (level <= 4 ? 15 : 14))
                    let ink = level >= 5 ? scaledInk(0.86) : concrete
                    prewarmInline(text, fontSize: sz, ink: ink)
                case let .blockquote(text):
                    if depth < 3 {
                        prewarmBlocks(MarkdownBlockParser.parse(text, isStreaming: false), depth: depth + 1)
                    } else {
                        prewarmInline(text, fontSize: max(13, baseFontSize - 0.5), ink: scaledInk(0.84))
                    }
                case let .details(_, body):
                    if depth < 3 {
                        prewarmBlocks(MarkdownBlockParser.parse(body, isStreaming: false), depth: depth + 1)
                    }
                case let .taskItem(_, checked, text):
                    prewarmInline(text, fontSize: baseFontSize, ink: checked ? scaledInk(0.62) : concrete)
                case let .bulletItem(_, text), let .numberedItem(_, _, text), let .prose(text):
                    prewarmInline(text, fontSize: baseFontSize, ink: concrete)
                case let .table(rows, _):
                    for (rIdx, row) in rows.enumerated() {
                        let cellSize: CGFloat = rIdx == 0 ? 12.5 : 13.0
                        let cellInk = rIdx == 0 ? concrete : scaledInk(0.94)
                        for cell in row {
                            prewarmInline(MarkdownTableFormatting.displayCellText(cell), fontSize: cellSize, ink: cellInk)
                        }
                    }
                case .code, .image, .divider:
                    break
                }
            }
        }
        prewarmBlocks(blocks, depth: 0)
    }

    private static func colorCacheKey(_ color: UIColor) -> String {
        var r: CGFloat = 0, g: CGFloat = 0, b: CGFloat = 0, a: CGFloat = 1
        if color.getRed(&r, green: &g, blue: &b, alpha: &a) {
            return String(format: "%02X%02X%02X%02X", Int(r * 255), Int(g * 255), Int(b * 255), Int(a * 255))
        }
        var w: CGFloat = 0
        if color.getWhite(&w, alpha: &a) {
            let v = Int(w * 255)
            return String(format: "%02X%02X%02X%02X", v, v, v, Int(a * 255))
        }
        return "000000FF"
    }

    // MARK: - TeX Box Model & Recursive Layout Engine

    private struct MathBox {
        let width: CGFloat
        let ascent: CGFloat
        let descent: CGFloat
        let visualAscent: CGFloat
        let draw: (CGContext, CGPoint) -> Void

        var height: CGFloat { ascent + descent }

        init(
            width: CGFloat,
            ascent: CGFloat,
            descent: CGFloat,
            visualAscent: CGFloat? = nil,
            draw: @escaping (CGContext, CGPoint) -> Void
        ) {
            self.width = width
            self.ascent = ascent
            self.descent = descent
            self.visualAscent = visualAscent ?? ascent
            self.draw = draw
        }

        static var empty: MathBox { MathBox(width: 0, ascent: 0, descent: 0, visualAscent: 0) { _, _ in } }
    }

    private final class LayoutContext {
        private var depth = 0
        init(inkColor: UIColor) { self.inkColor = inkColor }
        let inkColor: UIColor

        func layoutRoot(_ node: MathNode, fontSize: CGFloat, isDisplay: Bool) -> MathBox {
            // Split top-level `\\` line breaks into neatly stacked centered lines
            if case let .group(items) = node, items.contains(.lineBreak) {
                var lines: [[MathNode]] = [[]]
                for item in items {
                    if item == .lineBreak {
                        lines.append([])
                    } else {
                        lines[lines.count - 1].append(item)
                    }
                }
                let nonEmpty = lines.filter { !$0.isEmpty }
                if nonEmpty.count > 1 {
                    let rows = nonEmpty.map { [MathNode.group($0)] }
                    return layoutMatrix(kind: .gathered, rows: rows, fontSize: fontSize, isDisplay: isDisplay, color: inkColor)
                }
            }
            return layout(node, fontSize: fontSize, isDisplay: isDisplay, color: inkColor)
        }

        private func mathFont(size: CGFloat, style: MathFontStyle) -> UIFont {
            switch style {
            case .italic:
                return UIFont(name: "TimesNewRomanPS-ItalicMT", size: size)
                    ?? UIFont(name: "Georgia-Italic", size: size)
                    ?? UIFont.italicSystemFont(ofSize: size)
            case .bold:
                return UIFont(name: "TimesNewRomanPS-BoldMT", size: size)
                    ?? UIFont.boldSystemFont(ofSize: size)
            case .sansSerif:
                return UIFont.systemFont(ofSize: size, weight: .regular)
            case .monospace:
                return UIFont.monospacedSystemFont(ofSize: size * 0.92, weight: .regular)
            case .roman, .blackboard, .calligraphic, .fraktur:
                return UIFont(name: "TimesNewRomanPSMT", size: size)
                    ?? UIFont(name: "Georgia", size: size)
                    ?? UIFont.systemFont(ofSize: size)
            }
        }

        private func axisHeight(fontSize: CGFloat) -> CGFloat {
            let f = mathFont(size: fontSize, style: .roman)
            return max(fontSize * 0.24, f.xHeight * 0.56)
        }

        private func textBox(_ text: String, font: UIFont, color: UIColor) -> MathBox {
            guard !text.isEmpty else { return .empty }
            let attrs: [NSAttributedString.Key: Any] = [
                .font: font,
                .foregroundColor: color,
            ]
            let attrStr = NSAttributedString(string: text, attributes: attrs)
            let line = CTLineCreateWithAttributedString(attrStr)
            var a: CGFloat = 0
            var d: CGFloat = 0
            var l: CGFloat = 0
            let w = CGFloat(CTLineGetTypographicBounds(line, &a, &d, &l))
            let width = max(0, w)
            let ascent = max(0, a)
            let descent = max(0, d)
            let glyphBounds = CTLineGetBoundsWithOptions(line, .useGlyphPathBounds)
            let visAscent = glyphBounds.height > 0.5 ? max(0, glyphBounds.maxY) : ascent
            return MathBox(width: width, ascent: ascent, descent: descent, visualAscent: visAscent) { cg, origin in
                cg.saveGState()
                cg.translateBy(x: origin.x, y: origin.y)
                cg.scaleBy(x: 1, y: -1)
                cg.textMatrix = .identity
                cg.textPosition = .zero
                CTLineDraw(line, cg)
                cg.restoreGState()
            }
        }

        private func layout(_ node: MathNode, fontSize: CGFloat, isDisplay: Bool, color: UIColor) -> MathBox {
            guard depth < 48 else {
                return textBox("…", font: mathFont(size: fontSize, style: .roman), color: color)
            }
            depth += 1
            defer { depth -= 1 }
            switch node {
            case let .group(children):
                return layoutHorizontal(children, fontSize: fontSize, isDisplay: isDisplay, color: color)

            case let .number(s):
                return textBox(s, font: mathFont(size: fontSize, style: .roman), color: color)

            case let .variable(v):
                let isAsciiLatin = v.unicodeScalars.allSatisfy { $0.isASCII && CharacterSet.letters.contains($0) }
                let font = mathFont(size: fontSize, style: isAsciiLatin ? .italic : .roman)
                let box = textBox(v, font: font, color: color)
                // Subtle italic correction on trailing edge so `f(` or `x^2` never collides without gapping
                let italicCorr: CGFloat = isAsciiLatin ? fontSize * 0.028 : 0
                return MathBox(width: box.width + italicCorr, ascent: box.ascent, descent: box.descent, visualAscent: box.visualAscent, draw: box.draw)

            case let .symbol(sym, cls):
                if cls == .bigOperator {
                    let scale: CGFloat = isDisplay ? 1.48 : 1.18
                    let opFont = mathFont(size: fontSize * scale, style: .roman)
                    let raw = textBox(sym, font: opFont, color: color)
                    let axis = axisHeight(fontSize: fontSize)
                    let rawMidAboveBaseline = (raw.ascent - raw.descent) / 2
                    let shiftDown = rawMidAboveBaseline - axis
                    return MathBox(
                        width: raw.width,
                        ascent: max(0, raw.ascent - shiftDown),
                        descent: max(0, raw.descent + shiftDown)
                    ) { cg, pt in
                        raw.draw(cg, CGPoint(x: pt.x, y: pt.y + shiftDown))
                    }
                }
                let isLowerGreek = Self.italicGreekSet.contains(sym)
                let font: UIFont
                if sym.unicodeScalars.contains(where: { $0.value > 0x2E80 }) {
                    font = UIFont.systemFont(ofSize: fontSize * 0.92)
                } else {
                    font = mathFont(size: fontSize, style: isLowerGreek ? .italic : .roman)
                }
                return textBox(sym, font: font, color: color)

            case let .function(fn):
                return textBox(fn, font: mathFont(size: fontSize, style: .roman), color: color)

            case let .text(str, style):
                let font: UIFont
                if str.unicodeScalars.contains(where: { $0.value > 0x2E80 }) {
                    // CJK text inside `\text{...}` renders cleanly with native system font weight
                    font = style == .bold ? UIFont.boldSystemFont(ofSize: fontSize * 0.92) : UIFont.systemFont(ofSize: fontSize * 0.92)
                } else {
                    font = mathFont(size: fontSize, style: style)
                }
                return textBox(str, font: font, color: color)

            case let .space(em):
                return MathBox(width: CGFloat(em) * fontSize, ascent: 0, descent: 0) { _, _ in }

            case .lineBreak:
                return .empty

            case let .fraction(numerator, denominator, hasRule, displayHint):
                return layoutFraction(
                    numerator: numerator,
                    denominator: denominator,
                    hasRule: hasRule,
                    displayHint: displayHint,
                    fontSize: fontSize,
                    isDisplay: isDisplay,
                    color: color
                )

            case let .sqrt(index, radicand):
                return layoutSqrt(index: index, radicand: radicand, fontSize: fontSize, isDisplay: isDisplay, color: color)

            case let .script(base, sub, sup, limits):
                return layoutScript(base: base, sub: sub, sup: sup, limits: limits, fontSize: fontSize, isDisplay: isDisplay, color: color)

            case let .delimited(left, body, right):
                let inner = layout(body, fontSize: fontSize, isDisplay: isDisplay, color: color)
                return wrapDelimiters(left: left, body: inner, right: right, fontSize: fontSize, color: color)

            case let .accent(kind, body):
                return layoutAccent(kind: kind, body: body, fontSize: fontSize, isDisplay: isDisplay, color: color)

            case let .matrix(kind, rows):
                return layoutMatrix(kind: kind, rows: rows, fontSize: fontSize, isDisplay: isDisplay, color: color)

            case let .boxed(body):
                let inner = layout(body, fontSize: fontSize, isDisplay: isDisplay, color: color)
                let pad: CGFloat = max(4.0, fontSize * 0.24)
                let strokeW = max(0.85, fontSize * 0.055)
                let w = inner.width + pad * 2
                let a = inner.ascent + pad
                let d = inner.descent + pad
                return MathBox(width: w, ascent: a, descent: d) { cg, pt in
                    inner.draw(cg, CGPoint(x: pt.x + pad, y: pt.y))
                    cg.saveGState()
                    cg.setStrokeColor(color.cgColor)
                    cg.setLineWidth(strokeW)
                    let rect = CGRect(x: pt.x + strokeW / 2, y: pt.y - a + strokeW / 2, width: w - strokeW, height: a + d - strokeW)
                    cg.stroke(rect)
                    cg.restoreGState()
                }

            case let .colored(name, body):
                let resolved = Self.resolveColor(name, isDarkInk: isDarkBackground) ?? color
                return layout(body, fontSize: fontSize, isDisplay: isDisplay, color: resolved)
            }
        }

        private func spacingClass(of node: MathNode) -> MathSpacingClass {
            switch node {
            case let .symbol(_, cls): return cls
            case .function: return .bigOperator
            case let .script(base, _, _, _): return spacingClass(of: base)
            case .delimited: return .ordinary
            default: return .ordinary
            }
        }

        private func isUnaryLeadingClass(_ cls: MathSpacingClass?) -> Bool {
            guard let cls else { return true }
            switch cls {
            case .binary, .relation, .open, .punctuation, .bigOperator: return true
            case .ordinary, .close: return false
            }
        }

        private func layoutHorizontal(_ nodes: [MathNode], fontSize: CGFloat, isDisplay: Bool, color: UIColor) -> MathBox {
            guard !nodes.isEmpty else { return .empty }
            var placed: [(box: MathBox, x: CGFloat)] = []
            var cursorX: CGFloat = 0
            var maxRight: CGFloat = 0
            var maxAscent: CGFloat = 0
            var maxDescent: CGFloat = 0
            var maxVisualAscent: CGFloat = 0
            var prevClass: MathSpacingClass? = nil

            for (idx, node) in nodes.enumerated() {
                var curClass = spacingClass(of: node)
                // Treat leading `+` / `−` / `±` right after start, open delimiter, relation, binary op, or comma as unary (tight!)
                if curClass == .binary && isUnaryLeadingClass(prevClass) {
                    curClass = .ordinary
                }

                // TeX inter-atom spacing before current atom
                if let prev = prevClass {
                    var gap: CGFloat = 0
                    if curClass == .relation || prev == .relation {
                        gap = fontSize * 0.25
                    } else if curClass == .binary || prev == .binary {
                        gap = fontSize * 0.20
                    } else if prev == .punctuation {
                        gap = fontSize * 0.17
                    } else if prev == .bigOperator && curClass != .close && curClass != .punctuation {
                        gap = fontSize * 0.15
                    } else if curClass == .bigOperator && prev != .open {
                        gap = fontSize * 0.15
                    }
                    // Keep space inside `f(x)` tight
                    if prev == .ordinary && curClass == .open {
                        gap = 0
                    }
                    if idx > 0 {
                        cursorX += gap
                    }
                }

                let box = layout(node, fontSize: fontSize, isDisplay: isDisplay, color: color)
                placed.append((box, cursorX))
                if box.width > 0 {
                    maxRight = max(maxRight, cursorX + box.width)
                }
                cursorX = max(0, cursorX + box.width)
                maxAscent = max(maxAscent, box.ascent)
                maxDescent = max(maxDescent, box.descent)
                maxVisualAscent = max(maxVisualAscent, box.visualAscent)

                if case .space = node {
                    // Explicit space does not clobber unary detection
                } else {
                    prevClass = curClass
                }
            }

            let finalWidth = max(cursorX, maxRight)
            return MathBox(width: finalWidth, ascent: maxAscent, descent: maxDescent, visualAscent: maxVisualAscent) { cg, pt in
                for item in placed {
                    item.box.draw(cg, CGPoint(x: pt.x + item.x, y: pt.y))
                }
            }
        }

        private func layoutFraction(
            numerator: MathNode,
            denominator: MathNode,
            hasRule: Bool,
            displayHint: MathDisplayHint?,
            fontSize: CGFloat,
            isDisplay: Bool,
            color: UIColor
        ) -> MathBox {
            let effectiveDisplay: Bool = {
                switch displayHint {
                case .display: return true
                case .text: return false
                case nil: return isDisplay
                }
            }()
            let childScale: CGFloat = effectiveDisplay ? 0.88 : 0.76
            let childSize = max(9.5, fontSize * childScale)
            let numBox = layout(numerator, fontSize: childSize, isDisplay: false, color: color)
            let denBox = layout(denominator, fontSize: childSize, isDisplay: false, color: color)

            let axis = axisHeight(fontSize: fontSize)
            let ruleH: CGFloat = hasRule ? max(0.85, fontSize * 0.055) : 0
            let gapTop: CGFloat = max(1.8, fontSize * (effectiveDisplay ? 0.16 : 0.12))
            let gapBot: CGFloat = max(1.8, fontSize * (effectiveDisplay ? 0.16 : 0.12))
            let sidePad: CGFloat = max(2.0, fontSize * 0.14)

            let innerW = max(numBox.width, denBox.width)
            let totalW = innerW + sidePad * 2

            let numBaselineAbove = axis + ruleH / 2 + gapTop + numBox.descent
            let denBaselineBelow = (ruleH / 2 + gapBot + denBox.ascent) - axis
            let ascent = max(axis + ruleH / 2, numBaselineAbove + numBox.ascent)
            let descent = max(0, denBaselineBelow + denBox.descent)

            return MathBox(width: totalW, ascent: ascent, descent: descent) { cg, pt in
                let numX = pt.x + (totalW - numBox.width) / 2
                let denX = pt.x + (totalW - denBox.width) / 2
                numBox.draw(cg, CGPoint(x: numX, y: pt.y - numBaselineAbove))
                denBox.draw(cg, CGPoint(x: denX, y: pt.y + denBaselineBelow))

                if hasRule {
                    cg.saveGState()
                    cg.setFillColor(color.cgColor)
                    let ruleY = pt.y - axis - ruleH / 2
                    cg.fill(CGRect(x: pt.x + sidePad * 0.35, y: ruleY, width: totalW - sidePad * 0.7, height: ruleH))
                    cg.restoreGState()
                }
            }
        }

        private func layoutSqrt(
            index: MathNode?,
            radicand: MathNode,
            fontSize: CGFloat,
            isDisplay: Bool,
            color: UIColor
        ) -> MathBox {
            let radBox = layout(radicand, fontSize: fontSize, isDisplay: isDisplay, color: color)
            let ruleH = max(0.95, fontSize * 0.058)
            let clearance = max(2.0, fontSize * 0.15)
            let hookW = max(9.0, fontSize * 0.56)
            let padL = max(1.5, fontSize * 0.08)
            let padR = max(2.0, fontSize * 0.12)

            let topAboveBaseline = max(radBox.ascent, fontSize * 0.62) + clearance + ruleH
            let bottomBelowBaseline = max(radBox.descent, fontSize * 0.10)

            var idxBox: MathBox?
            var idxLead: CGFloat = 0
            if let index {
                let ib = layout(index, fontSize: max(8.5, fontSize * 0.56), isDisplay: false, color: color)
                idxBox = ib
                idxLead = max(0, ib.width - hookW * 0.35)
            }

            let totalW = idxLead + hookW + padL + radBox.width + padR
            let idxAscentNeed: CGFloat = idxBox.map {
                let tickHeight = (topAboveBaseline + bottomBelowBaseline) * 0.48
                return max(0, tickHeight - bottomBelowBaseline + $0.descent + $0.ascent + 2)
            } ?? 0
            let ascent = max(topAboveBaseline + ruleH * 0.5, idxAscentNeed)
            let descent = bottomBelowBaseline

            return MathBox(width: totalW, ascent: ascent, descent: descent) { cg, pt in
                let hookX = pt.x + idxLead
                let topY = pt.y - topAboveBaseline + ruleH * 0.5
                let botY = pt.y + bottomBelowBaseline
                let radHeight = max(8, botY - topY)
                let tickY = botY - radHeight * 0.42

                cg.saveGState()
                cg.setStrokeColor(color.cgColor)
                cg.setLineCap(.round)
                cg.setLineJoin(.round)

                // Upward-left small tick + thicker downward stroke
                let downPath = CGMutablePath()
                downPath.move(to: CGPoint(x: hookX + 0.8, y: tickY + 1.5))
                downPath.addLine(to: CGPoint(x: hookX + hookW * 0.24, y: tickY))
                downPath.addLine(to: CGPoint(x: hookX + hookW * 0.50, y: botY - ruleH * 0.4))
                cg.setLineWidth(ruleH * 1.45)
                cg.addPath(downPath)
                cg.strokePath()

                // Crisp thin upward diagonal + horizontal vinculum
                let upPath = CGMutablePath()
                upPath.move(to: CGPoint(x: hookX + hookW * 0.50, y: botY - ruleH * 0.4))
                upPath.addLine(to: CGPoint(x: hookX + hookW, y: topY))
                upPath.addLine(to: CGPoint(x: pt.x + totalW - padR * 0.3, y: topY))
                cg.setLineWidth(ruleH)
                cg.addPath(upPath)
                cg.strokePath()
                cg.restoreGState()

                if let ib = idxBox {
                    let ix = hookX + hookW * 0.36 - ib.width
                    let iy = tickY - ib.descent - 2.2
                    ib.draw(cg, CGPoint(x: max(pt.x, ix), y: iy))
                }

                radBox.draw(cg, CGPoint(x: hookX + hookW + padL, y: pt.y))
            }
        }

        private func isLimitsBase(_ base: MathNode) -> Bool {
            switch base {
            case let .symbol(sym, cls):
                if cls == .bigOperator {
                    // Integrals look cleaner with side scripts; sums, products, union/intersection take above/below limits
                    return !["∫", "∬", "∭", "∮"].contains(sym)
                }
                return false
            case let .function(fn):
                return ["lim", "limsup", "liminf", "max", "min", "sup", "inf", "argmax", "argmin", "Pr", "det", "gcd"].contains(fn)
            default:
                return false
            }
        }

        private func layoutScript(
            base: MathNode,
            sub: MathNode?,
            sup: MathNode?,
            limits: MathLimitsStyle,
            fontSize: CGFloat,
            isDisplay: Bool,
            color: UIColor
        ) -> MathBox {
            let baseBox = layout(base, fontSize: fontSize, isDisplay: isDisplay, color: color)
            let scriptSize = max(8.8, fontSize * 0.68)
            let subBox = sub.map { layout($0, fontSize: scriptSize, isDisplay: false, color: color) }
            let supBox = sup.map { layout($0, fontSize: scriptSize, isDisplay: false, color: color) }

            let useAboveBelow: Bool = {
                switch limits {
                case .aboveBelow: return true
                case .side: return false
                case .automatic: return isDisplay && isLimitsBase(base)
                }
            }()

            if useAboveBelow {
                let gap: CGFloat = max(2.0, fontSize * 0.13)
                let totalW = max(baseBox.width, subBox?.width ?? 0, supBox?.width ?? 0)
                let supBaseAbove = supBox.map { baseBox.ascent + gap + $0.descent } ?? 0
                let subBaseBelow = subBox.map { baseBox.descent + gap + $0.ascent } ?? 0
                let ascent = supBox.map { supBaseAbove + $0.ascent } ?? baseBox.ascent
                let descent = subBox.map { subBaseBelow + $0.descent } ?? baseBox.descent

                return MathBox(width: totalW, ascent: ascent, descent: descent) { cg, pt in
                    baseBox.draw(cg, CGPoint(x: pt.x + (totalW - baseBox.width) / 2, y: pt.y))
                    if let supBox {
                        supBox.draw(cg, CGPoint(x: pt.x + (totalW - supBox.width) / 2, y: pt.y - supBaseAbove))
                    }
                    if let subBox {
                        subBox.draw(cg, CGPoint(x: pt.x + (totalW - subBox.width) / 2, y: pt.y + subBaseBelow))
                    }
                }
            }

            // Standard side superscript / subscript using exact glyph visualAscent (Knuth-grade x^2, e^{iπ}, k^2!)
            let f = mathFont(size: fontSize, style: .roman)
            let scriptGap: CGFloat = max(0.35, fontSize * 0.022)
            var supShift = max(f.xHeight * 0.62, baseBox.visualAscent - scriptSize * 0.24)
            var subShift = max(f.xHeight * 0.34, baseBox.descent + scriptSize * 0.16)

            if let supBox, let subBox {
                // Prevent vertical overlap between stacked superscript & subscript
                let supBottomAboveBase = supShift - supBox.descent
                let subTopAboveBase = -(subShift - subBox.visualAscent)
                let minClearance: CGFloat = max(1.4, fontSize * 0.09)
                let overlap = (subTopAboveBase + minClearance) - supBottomAboveBase
                if overlap > 0 {
                    supShift += overlap * 0.55
                    subShift += overlap * 0.45
                }
            }

            let scriptsW = max(supBox?.width ?? 0, subBox?.width ?? 0)
            let totalW = baseBox.width + scriptGap + scriptsW
            let ascent = max(baseBox.ascent, supBox.map { supShift + $0.ascent } ?? 0)
            let visualAscent = max(baseBox.visualAscent, supBox.map { supShift + $0.visualAscent } ?? 0)
            let descent = max(baseBox.descent, subBox.map { subShift + $0.descent } ?? 0)

            return MathBox(width: totalW, ascent: ascent, descent: descent, visualAscent: visualAscent) { cg, pt in
                baseBox.draw(cg, pt)
                let sx = pt.x + baseBox.width + scriptGap
                if let supBox {
                    supBox.draw(cg, CGPoint(x: sx, y: pt.y - supShift))
                }
                if let subBox {
                    subBox.draw(cg, CGPoint(x: sx, y: pt.y + subShift))
                }
            }
        }

        private func wrapDelimiters(
            left: String,
            body: MathBox,
            right: String,
            fontSize: CGFloat,
            color: UIColor
        ) -> MathBox {
            let axis = axisHeight(fontSize: fontSize)
            let halfH = max(body.ascent - axis, body.descent + axis, fontSize * 0.58) + max(1.5, fontSize * 0.10)
            let totalH = halfH * 2
            let leftBox = delimiterBox(left, targetHeight: totalH, fontSize: fontSize, axis: axis, color: color)
            let rightBox = delimiterBox(right, targetHeight: totalH, fontSize: fontSize, axis: axis, color: color)
            let pad: CGFloat = max(1.2, fontSize * 0.08)

            let hasL = !left.isEmpty
            let hasR = !right.isEmpty
            let w = leftBox.width + (hasL ? pad : 0) + body.width + (hasR ? pad : 0) + rightBox.width
            let ascent = max(body.ascent, leftBox.ascent, rightBox.ascent)
            let descent = max(body.descent, leftBox.descent, rightBox.descent)

            return MathBox(width: w, ascent: ascent, descent: descent) { cg, pt in
                var x = pt.x
                if hasL {
                    leftBox.draw(cg, CGPoint(x: x, y: pt.y))
                    x += leftBox.width + pad
                }
                body.draw(cg, CGPoint(x: x, y: pt.y))
                x += body.width + (hasR ? pad : 0)
                if hasR {
                    rightBox.draw(cg, CGPoint(x: x, y: pt.y))
                }
            }
        }

        private func delimiterBox(
            _ delim: String,
            targetHeight: CGFloat,
            fontSize: CGFloat,
            axis: CGFloat,
            color: UIColor
        ) -> MathBox {
            guard !delim.isEmpty else { return .empty }
            // Short delimiters use native crisp font glyphs; tall delimiters use smooth vector curves!
            if targetHeight <= fontSize * 1.38 {
                return textBox(delim, font: mathFont(size: fontSize, style: .roman), color: color)
            }

            let halfH = targetHeight / 2
            let ascent = axis + halfH
            let descent = max(0, halfH - axis)
            let strokeW = max(1.05, min(1.85, fontSize * 0.068))

            let width: CGFloat
            switch delim {
            case "(", ")": width = max(6.5, min(13.0, targetHeight * 0.16 + 3.5))
            case "[", "]", "⌊", "⌋", "⌈", "⌉": width = max(5.5, min(10.0, fontSize * 0.36))
            case "{", "}": width = max(8.5, min(15.0, targetHeight * 0.14 + 5.0))
            case "|": width = max(4.0, fontSize * 0.24)
            case "‖": width = max(6.5, fontSize * 0.38)
            case "⟨", "⟩": width = max(7.0, min(13.0, targetHeight * 0.16 + 3.5))
            default:
                return textBox(delim, font: mathFont(size: min(fontSize * 1.4, targetHeight * 0.72), style: .roman), color: color)
            }

            return MathBox(width: width, ascent: ascent, descent: descent) { cg, pt in
                let topY = pt.y - ascent + 1
                let botY = pt.y + descent - 1
                let midY = (topY + botY) / 2
                cg.saveGState()
                cg.setStrokeColor(color.cgColor)
                cg.setLineWidth(strokeW)
                cg.setLineCap(.round)
                cg.setLineJoin(.round)

                let p = CGMutablePath()
                switch delim {
                case "(":
                    let xOut = pt.x + width - 1.5
                    let xIn = pt.x + 1.5
                    p.move(to: CGPoint(x: xOut, y: topY))
                    p.addCurve(
                        to: CGPoint(x: xOut, y: botY),
                        control1: CGPoint(x: xIn, y: topY + (botY - topY) * 0.22),
                        control2: CGPoint(x: xIn, y: topY + (botY - topY) * 0.78)
                    )
                case ")":
                    let xOut = pt.x + 1.5
                    let xIn = pt.x + width - 1.5
                    p.move(to: CGPoint(x: xOut, y: topY))
                    p.addCurve(
                        to: CGPoint(x: xOut, y: botY),
                        control1: CGPoint(x: xIn, y: topY + (botY - topY) * 0.22),
                        control2: CGPoint(x: xIn, y: topY + (botY - topY) * 0.78)
                    )
                case "[":
                    p.move(to: CGPoint(x: pt.x + width - 1.2, y: topY))
                    p.addLine(to: CGPoint(x: pt.x + 1.6, y: topY))
                    p.addLine(to: CGPoint(x: pt.x + 1.6, y: botY))
                    p.addLine(to: CGPoint(x: pt.x + width - 1.2, y: botY))
                case "]":
                    p.move(to: CGPoint(x: pt.x + 1.2, y: topY))
                    p.addLine(to: CGPoint(x: pt.x + width - 1.6, y: topY))
                    p.addLine(to: CGPoint(x: pt.x + width - 1.6, y: botY))
                    p.addLine(to: CGPoint(x: pt.x + 1.2, y: botY))
                case "⌊":
                    p.move(to: CGPoint(x: pt.x + 1.6, y: topY))
                    p.addLine(to: CGPoint(x: pt.x + 1.6, y: botY))
                    p.addLine(to: CGPoint(x: pt.x + width - 1.2, y: botY))
                case "⌋":
                    p.move(to: CGPoint(x: pt.x + width - 1.6, y: topY))
                    p.addLine(to: CGPoint(x: pt.x + width - 1.6, y: botY))
                    p.addLine(to: CGPoint(x: pt.x + 1.2, y: botY))
                case "⌈":
                    p.move(to: CGPoint(x: pt.x + width - 1.2, y: topY))
                    p.addLine(to: CGPoint(x: pt.x + 1.6, y: topY))
                    p.addLine(to: CGPoint(x: pt.x + 1.6, y: botY))
                case "⌉":
                    p.move(to: CGPoint(x: pt.x + 1.2, y: topY))
                    p.addLine(to: CGPoint(x: pt.x + width - 1.6, y: topY))
                    p.addLine(to: CGPoint(x: pt.x + width - 1.6, y: botY))
                case "{":
                    let xR = pt.x + width - 1.2
                    let xM = pt.x + width * 0.48
                    let xL = pt.x + 1.2
                    let r = min(7.0, (botY - topY) * 0.18)
                    p.move(to: CGPoint(x: xR, y: topY))
                    p.addQuadCurve(to: CGPoint(x: xM, y: topY + r), control: CGPoint(x: xM, y: topY))
                    p.addLine(to: CGPoint(x: xM, y: midY - r))
                    p.addQuadCurve(to: CGPoint(x: xL, y: midY), control: CGPoint(x: xM, y: midY))
                    p.addQuadCurve(to: CGPoint(x: xM, y: midY + r), control: CGPoint(x: xM, y: midY))
                    p.addLine(to: CGPoint(x: xM, y: botY - r))
                    p.addQuadCurve(to: CGPoint(x: xR, y: botY), control: CGPoint(x: xM, y: botY))
                case "}":
                    let xL = pt.x + 1.2
                    let xM = pt.x + width * 0.52
                    let xR = pt.x + width - 1.2
                    let r = min(7.0, (botY - topY) * 0.18)
                    p.move(to: CGPoint(x: xL, y: topY))
                    p.addQuadCurve(to: CGPoint(x: xM, y: topY + r), control: CGPoint(x: xM, y: topY))
                    p.addLine(to: CGPoint(x: xM, y: midY - r))
                    p.addQuadCurve(to: CGPoint(x: xR, y: midY), control: CGPoint(x: xM, y: midY))
                    p.addQuadCurve(to: CGPoint(x: xM, y: midY + r), control: CGPoint(x: xM, y: midY))
                    p.addLine(to: CGPoint(x: xM, y: botY - r))
                    p.addQuadCurve(to: CGPoint(x: xL, y: botY), control: CGPoint(x: xM, y: botY))
                case "|":
                    let cx = pt.x + width / 2
                    p.move(to: CGPoint(x: cx, y: topY))
                    p.addLine(to: CGPoint(x: cx, y: botY))
                case "‖":
                    let x1 = pt.x + width * 0.32
                    let x2 = pt.x + width * 0.68
                    p.move(to: CGPoint(x: x1, y: topY))
                    p.addLine(to: CGPoint(x: x1, y: botY))
                    p.move(to: CGPoint(x: x2, y: topY))
                    p.addLine(to: CGPoint(x: x2, y: botY))
                case "⟨":
                    p.move(to: CGPoint(x: pt.x + width - 1.2, y: topY))
                    p.addLine(to: CGPoint(x: pt.x + 1.4, y: midY))
                    p.addLine(to: CGPoint(x: pt.x + width - 1.2, y: botY))
                case "⟩":
                    p.move(to: CGPoint(x: pt.x + 1.2, y: topY))
                    p.addLine(to: CGPoint(x: pt.x + width - 1.4, y: midY))
                    p.addLine(to: CGPoint(x: pt.x + 1.2, y: botY))
                default:
                    break
                }
                cg.addPath(p)
                cg.strokePath()
                cg.restoreGState()
            }
        }

        private func layoutAccent(
            kind: MathAccentKind,
            body: MathNode,
            fontSize: CGFloat,
            isDisplay: Bool,
            color: UIColor
        ) -> MathBox {
            let inner = layout(body, fontSize: fontSize, isDisplay: isDisplay, color: color)
            let strokeW = max(0.85, fontSize * 0.055)
            let gap = max(1.6, fontSize * 0.12)

            switch kind {
            case .underline:
                let extraD = gap + strokeW + 1
                return MathBox(width: inner.width, ascent: inner.ascent, descent: inner.descent + extraD) { cg, pt in
                    inner.draw(cg, pt)
                    cg.saveGState()
                    cg.setStrokeColor(color.cgColor)
                    cg.setLineWidth(strokeW)
                    let y = pt.y + inner.descent + gap
                    cg.move(to: CGPoint(x: pt.x, y: y))
                    cg.addLine(to: CGPoint(x: pt.x + inner.width, y: y))
                    cg.strokePath()
                    cg.restoreGState()
                }

            case .underbrace:
                let braceH: CGFloat = max(5.0, fontSize * 0.30)
                return MathBox(width: inner.width, ascent: inner.ascent, descent: inner.descent + gap + braceH) { cg, pt in
                    inner.draw(cg, pt)
                    Self.drawHorizontalBrace(cg: cg, x: pt.x, y: pt.y + inner.descent + gap, width: inner.width, height: braceH, pointingDown: true, strokeW: strokeW, color: color)
                }

            case .overbrace:
                let braceH: CGFloat = max(5.0, fontSize * 0.30)
                return MathBox(width: inner.width, ascent: inner.ascent + gap + braceH, descent: inner.descent) { cg, pt in
                    inner.draw(cg, pt)
                    Self.drawHorizontalBrace(cg: cg, x: pt.x, y: pt.y - inner.ascent - gap - braceH, width: inner.width, height: braceH, pointingDown: false, strokeW: strokeW, color: color)
                }

            case .cancel:
                return MathBox(width: inner.width, ascent: inner.ascent, descent: inner.descent) { cg, pt in
                    inner.draw(cg, pt)
                    cg.saveGState()
                    cg.setStrokeColor(color.withAlphaComponent(0.78).cgColor)
                    cg.setLineWidth(strokeW)
                    cg.move(to: CGPoint(x: pt.x, y: pt.y + inner.descent))
                    cg.addLine(to: CGPoint(x: pt.x + inner.width, y: pt.y - inner.ascent))
                    cg.strokePath()
                    cg.restoreGState()
                }

            default:
                let accentH: CGFloat = {
                    switch kind {
                    case .bar, .overline: return strokeW + 1.0
                    case .dot, .ddot: return max(2.4, fontSize * 0.14)
                    default: return max(3.6, fontSize * 0.22)
                    }
                }()
                let topGap = max(1.5, fontSize * 0.11)
                let anchorTop = max(inner.visualAscent, fontSize * 0.38)
                let newVisualAscent = anchorTop + topGap + accentH
                let newAscent = max(inner.ascent, newVisualAscent)

                return MathBox(width: inner.width, ascent: newAscent, descent: inner.descent, visualAscent: newVisualAscent) { cg, pt in
                    inner.draw(cg, pt)
                    let baseTopY = pt.y - anchorTop - topGap
                    let x0 = pt.x + 0.5
                    let x1 = pt.x + max(4.0, inner.width) - 0.5
                    let midX = (x0 + x1) / 2

                    cg.saveGState()
                    cg.setStrokeColor(color.cgColor)
                    cg.setFillColor(color.cgColor)
                    cg.setLineWidth(strokeW)
                    cg.setLineCap(.round)
                    cg.setLineJoin(.round)

                    switch kind {
                    case .bar, .overline:
                        let y = baseTopY - strokeW * 0.5
                        cg.move(to: CGPoint(x: x0, y: y))
                        cg.addLine(to: CGPoint(x: x1, y: y))
                        cg.strokePath()

                    case .vec, .overrightarrow:
                        let y = baseTopY - accentH * 0.5
                        let head = max(2.6, fontSize * 0.16)
                        cg.move(to: CGPoint(x: x0, y: y))
                        cg.addLine(to: CGPoint(x: x1, y: y))
                        cg.move(to: CGPoint(x: x1 - head, y: y - head * 0.65))
                        cg.addLine(to: CGPoint(x: x1, y: y))
                        cg.addLine(to: CGPoint(x: x1 - head, y: y + head * 0.65))
                        cg.strokePath()

                    case .overleftarrow:
                        let y = baseTopY - accentH * 0.5
                        let head = max(2.6, fontSize * 0.16)
                        cg.move(to: CGPoint(x: x0, y: y))
                        cg.addLine(to: CGPoint(x: x1, y: y))
                        cg.move(to: CGPoint(x: x0 + head, y: y - head * 0.65))
                        cg.addLine(to: CGPoint(x: x0, y: y))
                        cg.addLine(to: CGPoint(x: x0 + head, y: y + head * 0.65))
                        cg.strokePath()

                    case .hat, .widehat:
                        let span = kind == .widehat ? (x1 - x0) : min(x1 - x0, max(6.5, fontSize * 0.42))
                        let hx0 = midX - span / 2
                        let hx1 = midX + span / 2
                        cg.move(to: CGPoint(x: hx0, y: baseTopY))
                        cg.addLine(to: CGPoint(x: midX, y: baseTopY - accentH))
                        cg.addLine(to: CGPoint(x: hx1, y: baseTopY))
                        cg.strokePath()

                    case .tilde, .widetilde:
                        let span = kind == .widetilde ? (x1 - x0) : min(x1 - x0, max(7.0, fontSize * 0.45))
                        let tx0 = midX - span / 2
                        let tx1 = midX + span / 2
                        let yMid = baseTopY - accentH * 0.5
                        cg.move(to: CGPoint(x: tx0, y: yMid + accentH * 0.35))
                        cg.addCurve(
                            to: CGPoint(x: tx1, y: yMid - accentH * 0.35),
                            control1: CGPoint(x: tx0 + span * 0.33, y: yMid - accentH * 0.85),
                            control2: CGPoint(x: tx0 + span * 0.67, y: yMid + accentH * 0.85)
                        )
                        cg.strokePath()

                    case .dot:
                        let r = max(1.1, fontSize * 0.068)
                        cg.fillEllipse(in: CGRect(x: midX - r, y: baseTopY - r * 2, width: r * 2, height: r * 2))

                    case .ddot:
                        let r = max(1.05, fontSize * 0.064)
                        let sep = max(2.6, fontSize * 0.16)
                        cg.fillEllipse(in: CGRect(x: midX - sep / 2 - r, y: baseTopY - r * 2, width: r * 2, height: r * 2))
                        cg.fillEllipse(in: CGRect(x: midX + sep / 2 - r, y: baseTopY - r * 2, width: r * 2, height: r * 2))

                    default:
                        break
                    }
                    cg.restoreGState()
                }
            }
        }

        private static func drawHorizontalBrace(
            cg: CGContext,
            x: CGFloat,
            y: CGFloat,
            width: CGFloat,
            height: CGFloat,
            pointingDown: Bool,
            strokeW: CGFloat,
            color: UIColor
        ) {
            let midX = x + width / 2
            let yBase = pointingDown ? y : (y + height)
            let yTip = pointingDown ? (y + height) : y
            let yMid = (yBase + yTip) / 2
            let r = min(6.0, width * 0.18)

            cg.saveGState()
            cg.setStrokeColor(color.cgColor)
            cg.setLineWidth(strokeW)
            cg.setLineCap(.round)
            let p = CGMutablePath()
            p.move(to: CGPoint(x: x + 1, y: yBase))
            p.addQuadCurve(to: CGPoint(x: x + 1 + r, y: yMid), control: CGPoint(x: x + 1, y: yMid))
            p.addLine(to: CGPoint(x: midX - r, y: yMid))
            p.addQuadCurve(to: CGPoint(x: midX, y: yTip), control: CGPoint(x: midX, y: yMid))
            p.addQuadCurve(to: CGPoint(x: midX + r, y: yMid), control: CGPoint(x: midX, y: yMid))
            p.addLine(to: CGPoint(x: x + width - 1 - r, y: yMid))
            p.addQuadCurve(to: CGPoint(x: x + width - 1, y: yBase), control: CGPoint(x: x + width - 1, y: yMid))
            cg.addPath(p)
            cg.strokePath()
            cg.restoreGState()
        }

        private func layoutMatrix(
            kind: MathMatrixKind,
            rows: [[MathNode]],
            fontSize: CGFloat,
            isDisplay: Bool,
            color: UIColor
        ) -> MathBox {
            guard !rows.isEmpty else { return .empty }
            let cellSize: CGFloat = kind == .smallmatrix ? max(9.0, fontSize * 0.72) : (isDisplay ? fontSize : fontSize * 0.88)
            let cellDisplay = (kind == .aligned || kind == .gathered || kind == .cases || kind == .rcases) ? isDisplay : false

            let numCols = rows.map(\.count).max() ?? 0
            guard numCols > 0 else { return .empty }

            var cellBoxes: [[MathBox]] = []
            var colWidths = Array(repeating: CGFloat(0), count: numCols)
            var rowAscents = Array(repeating: CGFloat(0), count: rows.count)
            var rowDescents = Array(repeating: CGFloat(0), count: rows.count)

            for (rIdx, row) in rows.enumerated() {
                var boxRow: [MathBox] = []
                for cIdx in 0..<numCols {
                    let node = cIdx < row.count ? row[cIdx] : .group([])
                    let b = layout(node, fontSize: cellSize, isDisplay: cellDisplay, color: color)
                    boxRow.append(b)
                    colWidths[cIdx] = max(colWidths[cIdx], b.width)
                    rowAscents[rIdx] = max(rowAscents[rIdx], max(b.ascent, cellSize * 0.58))
                    rowDescents[rIdx] = max(rowDescents[rIdx], max(b.descent, cellSize * 0.22))
                }
                cellBoxes.append(boxRow)
            }

            let colGap: CGFloat = {
                switch kind {
                case .aligned: return max(4.0, cellSize * 0.24)
                case .cases, .rcases: return max(12.0, cellSize * 0.85)
                case .smallmatrix: return max(6.0, cellSize * 0.45)
                default: return max(10.0, cellSize * 0.72)
                }
            }()
            let rowGap: CGFloat = max(4.5, cellSize * (kind == .smallmatrix ? 0.24 : 0.36))

            let totalW = colWidths.reduce(0, +) + colGap * CGFloat(max(0, numCols - 1))
            let totalH = zip(rowAscents, rowDescents).map { $0 + $1 }.reduce(0, +) + rowGap * CGFloat(max(0, rows.count - 1))

            let axis = axisHeight(fontSize: fontSize)
            let ascent = totalH / 2 + axis
            let descent = max(0, totalH / 2 - axis)

            let bodyBox = MathBox(width: totalW, ascent: ascent, descent: descent) { cg, pt in
                var curTopY = pt.y - ascent
                for rIdx in 0..<rows.count {
                    let baselineY = curTopY + rowAscents[rIdx]
                    var curX = pt.x
                    for cIdx in 0..<numCols {
                        let b = cellBoxes[rIdx][cIdx]
                        let cw = colWidths[cIdx]
                        let offsetX: CGFloat
                        switch kind {
                        case .aligned:
                            // TeX `aligned`: even columns right-aligned (`LHS`), odd columns left-aligned (`= RHS`)
                            offsetX = (cIdx % 2 == 0) ? (cw - b.width) : 0
                        case .cases, .rcases:
                            offsetX = 0
                        default:
                            offsetX = (cw - b.width) / 2
                        }
                        b.draw(cg, CGPoint(x: curX + offsetX, y: baselineY))
                        curX += cw + colGap
                    }
                    curTopY += rowAscents[rIdx] + rowDescents[rIdx] + rowGap
                }
            }

            switch kind {
            case .pmatrix: return wrapDelimiters(left: "(", body: bodyBox, right: ")", fontSize: fontSize, color: color)
            case .bmatrix: return wrapDelimiters(left: "[", body: bodyBox, right: "]", fontSize: fontSize, color: color)
            case .Bmatrix: return wrapDelimiters(left: "{", body: bodyBox, right: "}", fontSize: fontSize, color: color)
            case .vmatrix: return wrapDelimiters(left: "|", body: bodyBox, right: "|", fontSize: fontSize, color: color)
            case .Vmatrix: return wrapDelimiters(left: "‖", body: bodyBox, right: "‖", fontSize: fontSize, color: color)
            case .cases: return wrapDelimiters(left: "{", body: bodyBox, right: "", fontSize: fontSize, color: color)
            case .rcases: return wrapDelimiters(left: "", body: bodyBox, right: "}", fontSize: fontSize, color: color)
            case .matrix, .smallmatrix, .aligned, .gathered, .array:
                return bodyBox
            }
        }

        private static let italicGreekSet: Set<String> = [
            "α", "β", "γ", "δ", "ϵ", "ε", "ζ", "η", "θ", "ϑ", "ι", "κ", "ϰ",
            "λ", "μ", "ν", "ξ", "ο", "π", "ϖ", "ρ", "ϱ", "σ", "ς", "τ", "υ",
            "ϕ", "φ", "χ", "ψ", "ω"
        ]

        private var isDarkBackground: Bool {
            var r: CGFloat = 0, g: CGFloat = 0, b: CGFloat = 0, a: CGFloat = 1
            if inkColor.getRed(&r, green: &g, blue: &b, alpha: &a) {
                return (0.299 * r + 0.587 * g + 0.114 * b) > 0.55
            }
            var w: CGFloat = 0
            if inkColor.getWhite(&w, alpha: &a) {
                return w > 0.55
            }
            return false
        }

        private static func resolveColor(_ raw: String, isDarkInk: Bool) -> UIColor? {
            let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
            func rgb(_ r: CGFloat, _ g: CGFloat, _ b: CGFloat, _ a: CGFloat = 1) -> UIColor {
                UIColor(red: r / 255.0, green: g / 255.0, blue: b / 255.0, alpha: a)
            }
            switch trimmed {
            case "red": return isDarkInk ? rgb(255, 69, 58) : rgb(255, 59, 48)
            case "blue": return isDarkInk ? rgb(10, 132, 255) : rgb(0, 122, 255)
            case "green": return isDarkInk ? rgb(48, 209, 88) : rgb(52, 199, 89)
            case "orange": return isDarkInk ? rgb(255, 159, 10) : rgb(255, 149, 0)
            case "purple": return isDarkInk ? rgb(191, 90, 242) : rgb(175, 82, 222)
            case "pink": return isDarkInk ? rgb(255, 55, 95) : rgb(255, 45, 85)
            case "teal", "cyan": return isDarkInk ? rgb(100, 210, 255) : rgb(48, 176, 199)
            case "gray", "grey": return isDarkInk ? rgb(152, 152, 157) : rgb(110, 110, 115)
            case "yellow", "gold": return isDarkInk ? rgb(255, 214, 10) : rgb(204, 154, 0)
            case "brown": return isDarkInk ? rgb(172, 142, 104) : rgb(162, 132, 94)
            case "indigo": return isDarkInk ? rgb(94, 92, 230) : rgb(88, 86, 214)
            default:
                if trimmed.hasPrefix("#") && trimmed.count == 7,
                   let val = UInt32(trimmed.dropFirst(), radix: 16) {
                    return UIColor(
                        red: CGFloat((val >> 16) & 0xFF) / 255.0,
                        green: CGFloat((val >> 8) & 0xFF) / 255.0,
                        blue: CGFloat(val & 0xFF) / 255.0,
                        alpha: 1
                    )
                }
                return nil
            }
        }
    }
}
#endif

// MARK: - SwiftUI Math Display & Inline Rich Text Views

/// Centered, horizontally scrollable display equation (`$$ ... $$` / `\[ ... \]`) with synchronous cache hits
/// and off-main-thread rasterization on cache misses (or direct synchronous fit-to-width rendering during static image export).
struct MathDisplayBlockView: View {
    @Environment(AppStore.self) private var store
    let latex: String
    var allowUnclosedTrailing = false
    var fontSize: CGFloat = 18.5
    var inkColor: Color
    var compact: Bool = false
    var synchronousExport: Bool = false
    var exportMaxWidth: CGFloat? = nil
    var onCopied: ((String) -> Void)? = nil

    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.displayScale) private var displayScale
    #if canImport(UIKit)
    @State private var asyncRendered: RenderedMathFormula? = nil
    @State private var loadedKey: String = ""
    @State private var loadedStyleKey: String = ""
    #endif

    var body: some View {
        #if canImport(UIKit)
        let uiColor = NativeMathTypesetter.concreteColor(
            UIColor(inkColor).resolvedColor(with: UITraitCollection(userInterfaceStyle: colorScheme == .dark ? .dark : .light))
        )
        if synchronousExport {
            let rendered = NativeMathTypesetter.shared.render(
                latex: latex,
                fontSize: fontSize,
                isDisplay: true,
                inkColor: uiColor,
                scale: max(2.0, displayScale),
                allowUnclosedTrailing: allowUnclosedTrailing
            )
            let padH: CGFloat = compact ? 2 : 4
            let maxW = exportMaxWidth.map { max(8, $0 - padH * 2) }
            let fitScale: CGFloat = {
                guard let maxW, rendered.size.width > maxW else { return 1.0 }
                return maxW / max(1, rendered.size.width)
            }()
            Image(uiImage: rendered.image)
                .resizable()
                .interpolation(.high)
                .frame(width: rendered.size.width * fitScale, height: rendered.size.height * fitScale)
                .padding(.vertical, compact ? 2 : 5)
                .padding(.horizontal, padH)
                .frame(maxWidth: compact ? nil : .infinity, alignment: .center)
        } else {
            let styleKey = "\(colorScheme == .dark ? 1 : 0)|\(Int((fontSize * 10).rounded()))|\(Int(displayScale))"
            let renderKey = NativeMathTypesetter.shared.cacheKey(
                latex: latex,
                fontSize: fontSize,
                isDisplay: true,
                inkColor: uiColor,
                scale: displayScale
            )
            let cached = NativeMathTypesetter.shared.cachedRender(
                latex: latex,
                fontSize: fontSize,
                isDisplay: true,
                inkColor: uiColor,
                scale: displayScale
            )
            let activeRendered: RenderedMathFormula? = cached ?? (
                (loadedKey == renderKey || (allowUnclosedTrailing && loadedStyleKey == styleKey)) ? asyncRendered : nil
            )

            Group {
                if let rendered = activeRendered {
                    let formulaImage = Image(uiImage: rendered.image)
                        .interpolation(.high)
                        .frame(width: rendered.size.width, height: rendered.size.height)
                        .padding(.vertical, compact ? 2 : 6)
                        .padding(.horizontal, compact ? 2 : 6)

                    ViewThatFits(in: .horizontal) {
                        if compact {
                            formulaImage
                        } else {
                            formulaImage
                                .frame(maxWidth: .infinity, alignment: .center)
                        }
                        ScrollView(.horizontal, showsIndicators: false) {
                            formulaImage
                        }
                        .scrollBounceBehavior(.basedOnSize, axes: .horizontal)
                    }
                } else {
                    Text(latex)
                        .font(.system(size: max(13, fontSize * 0.85), design: .serif).italic())
                        .foregroundStyle(inkColor.opacity(0.68))
                        .lineLimit(2)
                        .padding(.vertical, compact ? 4 : 8)
                        .padding(.horizontal, compact ? 4 : 6)
                        .frame(maxWidth: compact ? nil : .infinity, alignment: .center)
                }
            }
            .task(id: renderKey) {
                if let hit = cached {
                    asyncRendered = hit
                    loadedKey = renderKey
                    loadedStyleKey = styleKey
                    return
                }
                let result = await NativeMathTypesetter.shared.renderAsync(
                    latex: latex,
                    fontSize: fontSize,
                    isDisplay: true,
                    inkColor: uiColor,
                    scale: displayScale,
                    allowUnclosedTrailing: allowUnclosedTrailing
                )
                if !Task.isCancelled {
                    asyncRendered = result
                    loadedKey = renderKey
                    loadedStyleKey = styleKey
                }
            }
            .contextMenu {
                Button {
                    UIPasteboard.general.string = latex
                    onCopied?(store.t("已复制公式 LaTeX"))
                } label: {
                    Label(store.t("复制 LaTeX 公式"), systemImage: "doc.on.doc")
                }
            }
            .accessibilityLabel(latex)
        }
        #else
        Text(latex)
            .font(.system(size: fontSize, design: .serif).italic())
            .foregroundStyle(inkColor)
        #endif
    }
}

private final class CachedAttributedMarkdownEntry: NSObject {
    let attributed: AttributedString
    init(_ attributed: AttributedString) {
        self.attributed = attributed
    }
}

@MainActor
private enum AttributedMarkdownSegmentCache {
    static let shared: NSCache<NSString, CachedAttributedMarkdownEntry> = {
        let c = NSCache<NSString, CachedAttributedMarkdownEntry>()
        c.countLimit = 512
        return c
    }()

    static func parse(_ raw: String) -> AttributedString? {
        let key = raw as NSString
        if let hit = shared.object(forKey: key) {
            return hit.attributed
        }
        let opts = AttributedString.MarkdownParsingOptions(
            allowsExtendedAttributes: true,
            interpretedSyntax: .inlineOnlyPreservingWhitespace,
            failurePolicy: .returnPartiallyParsedIfPossible
        )
        guard let attributed = try? AttributedString(markdown: raw, options: opts) else {
            return nil
        }
        shared.setObject(CachedAttributedMarkdownEntry(attributed), forKey: key)
        return attributed
    }
}

private final class CachedInlineMathSegments: NSObject {
    let segments: [MathInlineSegment]
    init(_ segments: [MathInlineSegment]) {
        self.segments = segments
    }
}

@MainActor
private enum InlineMathSegmentCache {
    static let shared: NSCache<NSString, CachedInlineMathSegments> = {
        let c = NSCache<NSString, CachedInlineMathSegments>()
        c.countLimit = 256
        return c
    }()

    static func parse(
        _ text: String,
        allowUnclosedTrailing: Bool,
        detectBareLaTeX: Bool
    ) -> [MathInlineSegment] {
        let key = "\(allowUnclosedTrailing ? 1 : 0)|\(detectBareLaTeX ? 1 : 0)|\(text.count)|\(text)" as NSString
        if let hit = shared.object(forKey: key) {
            return hit.segments
        }
        let parsed = MathMarkdownParser.parseInlineSegments(
            text,
            allowUnclosedTrailing: allowUnclosedTrailing,
            detectBareLaTeX: detectBareLaTeX
        )
        shared.setObject(CachedInlineMathSegments(parsed), forKey: key)
        return parsed
    }
}

/// Renders inline Markdown + inline LaTeX math (`$...$`, `\(...\)`) seamlessly inside flowing text,
/// and automatically splits any embedded display math (`$$...$$`, `\[...\]`) into centered equation blocks.
struct MathRichTextView: View {
    let text: String
    var font: Font = .body
    var basePointSize: CGFloat = 17
    var lineSpacing: CGFloat = 5.5
    var inkColor: Color
    var accentColor: Color? = nil
    var interpretMarkdown: Bool = true
    var allowUnclosedTrailing: Bool = false
    var detectBareLaTeX: Bool = false
    var allowSelection: Bool = true
    var compactDisplayMath: Bool = false
    var synchronousExport: Bool = false
    var exportMaxWidth: CGFloat? = nil
    var lineLimit: Int? = nil
    var onOpenLink: ((URL) -> Void)? = nil
    var onShowToast: ((String) -> Void)? = nil

    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.displayScale) private var displayScale
    #if canImport(UIKit)
    @State private var renderedByKey: [String: RenderedMathFormula] = [:]
    #endif

    var body: some View {
        let segments = InlineMathSegmentCache.parse(
            text,
            allowUnclosedTrailing: allowUnclosedTrailing,
            detectBareLaTeX: detectBareLaTeX
        )
        let hasDisplay = segments.contains {
            if case .displayMath = $0 { return true }
            return false
        }
        #if canImport(UIKit)
        let uiColor = NativeMathTypesetter.concreteColor(
            UIColor(inkColor).resolvedColor(with: UITraitCollection(userInterfaceStyle: colorScheme == .dark ? .dark : .light))
        )
        let activeKeysAndMissing = synchronousExport
            ? (activeKeys: Set<String>(), missing: [InlineRenderSpec]())
            : collectInlineSpecs(segments: segments, uiColor: uiColor)
        let uncachedInline = activeKeysAndMissing.missing
        let activeKeys = activeKeysAndMissing.activeKeys
        let pendingTaskId = uncachedInline.isEmpty ? "" : "\(colorScheme == .dark ? 1 : 0)|\(Int(displayScale))|\(Int((basePointSize * 10).rounded()))|\(uncachedInline.map(\.key).joined(separator: "\u{1E}"))"
        #endif

        Group {
            if hasDisplay {
                VStack(alignment: .leading, spacing: 6) {
                    ForEach(Array(groupRuns(segments).enumerated()), id: \.offset) { _, run in
                        switch run {
                        case let .inline(segs):
                            inlineTextView(for: segs)
                        case let .display(latex):
                            MathDisplayBlockView(
                                latex: latex,
                                allowUnclosedTrailing: allowUnclosedTrailing,
                                fontSize: max(15.5, basePointSize + 1.5),
                                inkColor: inkColor,
                                compact: compactDisplayMath || basePointSize <= 15,
                                synchronousExport: synchronousExport,
                                exportMaxWidth: exportMaxWidth,
                                onCopied: onShowToast
                            )
                        }
                    }
                }
            } else {
                inlineTextView(for: segments)
            }
        }
        #if canImport(UIKit)
        .task(id: pendingTaskId) {
            guard !synchronousExport, !uncachedInline.isEmpty else { return }
            let specs = uncachedInline
            let size = basePointSize
            let scale = displayScale
            let allowDraft = allowUnclosedTrailing
            let batch = await Task.detached(priority: .userInitiated) { () -> [String: RenderedMathFormula] in
                var out: [String: RenderedMathFormula] = [:]
                out.reserveCapacity(specs.count)
                for spec in specs {
                    if Task.isCancelled { return out }
                    out[spec.key] = NativeMathTypesetter.shared.render(
                        latex: spec.latex,
                        fontSize: size,
                        isDisplay: spec.isDisplay,
                        inkColor: spec.color,
                        scale: scale,
                        allowUnclosedTrailing: allowDraft
                    )
                }
                return out
            }.value
            if !Task.isCancelled && !batch.isEmpty {
                var merged = renderedByKey.filter { activeKeys.contains($0.key) }
                for (k, v) in batch {
                    merged[k] = v
                }
                renderedByKey = merged
            }
        }
        #endif
        .environment(\.openURL, OpenURLAction { url in
            if let onOpenLink, url.scheme == "https" || url.scheme == "http" {
                onOpenLink(url)
                return .handled
            }
            return .systemAction
        })
    }

    #if canImport(UIKit)
    private struct InlineRenderSpec: @unchecked Sendable {
        let key: String
        let latex: String
        let isDisplay: Bool
        let color: UIColor
    }

    private func collectInlineSpecs(
        segments: [MathInlineSegment],
        uiColor: UIColor
    ) -> (activeKeys: Set<String>, missing: [InlineRenderSpec]) {
        var active = Set<String>()
        var missing: [InlineRenderSpec] = []
        for seg in segments {
            let latex: String
            let isDisplay: Bool
            switch seg {
            case .text: continue
            case let .inlineMath(l):
                latex = l
                isDisplay = false
            case .displayMath:
                // Display segments are split into MathDisplayBlockView when hasDisplay is true.
                continue
            }
            let key = NativeMathTypesetter.shared.cacheKey(
                latex: latex,
                fontSize: basePointSize,
                isDisplay: isDisplay,
                inkColor: uiColor,
                scale: displayScale
            )
            if active.insert(key).inserted,
               renderedByKey[key] == nil,
               NativeMathTypesetter.shared.cachedRender(
                   latex: latex,
                   fontSize: basePointSize,
                   isDisplay: isDisplay,
                   inkColor: uiColor,
                   scale: displayScale
               ) == nil {
                missing.append(InlineRenderSpec(key: key, latex: latex, isDisplay: isDisplay, color: uiColor))
            }
        }
        return (active, missing)
    }
    #endif

    private enum Run {
        case inline([MathInlineSegment])
        case display(String)
    }

    private func groupRuns(_ segments: [MathInlineSegment]) -> [Run] {
        var runs: [Run] = []
        var buf: [MathInlineSegment] = []
        func flush() {
            let meaningful = buf.contains {
                switch $0 {
                case let .text(s): return !s.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                case .inlineMath, .displayMath: return true
                }
            }
            if meaningful {
                runs.append(.inline(buf))
            }
            buf.removeAll(keepingCapacity: true)
        }
        for seg in segments {
            if case let .displayMath(latex) = seg {
                flush()
                runs.append(.display(latex))
            } else {
                buf.append(seg)
            }
        }
        flush()
        return runs
    }

    @ViewBuilder
    private func inlineTextView(for segments: [MathInlineSegment]) -> some View {
        let combined = buildCombinedText(segments: segments)
        if allowSelection {
            combined
                .font(font)
                .lineSpacing(lineSpacing)
                .foregroundStyle(inkColor)
                .lineLimit(lineLimit)
                .truncationMode(.tail)
                .textSelection(.enabled)
                .fixedSize(horizontal: false, vertical: true)
        } else {
            combined
                .font(font)
                .lineSpacing(lineSpacing)
                .foregroundStyle(inkColor)
                .lineLimit(lineLimit)
                .truncationMode(.tail)
                .fixedSize(horizontal: false, vertical: true)
        }
    }

    private func buildCombinedText(segments: [MathInlineSegment]) -> Text {
        #if canImport(UIKit)
        let uiColor = NativeMathTypesetter.concreteColor(
            UIColor(inkColor).resolvedColor(with: UITraitCollection(userInterfaceStyle: colorScheme == .dark ? .dark : .light))
        )
        #endif
        var result: Text?

        for seg in segments {
            let piece: Text
            switch seg {
            case let .text(raw):
                piece = markdownSegmentText(raw)
            case let .inlineMath(latex):
                #if canImport(UIKit)
                let rendered: RenderedMathFormula? = if synchronousExport {
                    NativeMathTypesetter.shared.render(
                        latex: latex,
                        fontSize: basePointSize,
                        isDisplay: false,
                        inkColor: uiColor,
                        scale: max(2.0, displayScale),
                        allowUnclosedTrailing: allowUnclosedTrailing
                    )
                } else {
                    NativeMathTypesetter.shared.cachedRender(
                        latex: latex,
                        fontSize: basePointSize,
                        isDisplay: false,
                        inkColor: uiColor,
                        scale: displayScale
                    ) ?? renderedByKey[NativeMathTypesetter.shared.cacheKey(
                        latex: latex,
                        fontSize: basePointSize,
                        isDisplay: false,
                        inkColor: uiColor,
                        scale: displayScale
                    )]
                }
                if let rendered {
                    piece = Text(Image(uiImage: rendered.image))
                        .baselineOffset(-rendered.descent)
                } else {
                    piece = Text(latex).italic()
                }
                #else
                piece = Text(latex).italic()
                #endif
            case let .displayMath(latex):
                #if canImport(UIKit)
                let rendered: RenderedMathFormula? = if synchronousExport {
                    NativeMathTypesetter.shared.render(
                        latex: latex,
                        fontSize: basePointSize,
                        isDisplay: true,
                        inkColor: uiColor,
                        scale: max(2.0, displayScale),
                        allowUnclosedTrailing: allowUnclosedTrailing
                    )
                } else {
                    NativeMathTypesetter.shared.cachedRender(
                        latex: latex,
                        fontSize: basePointSize,
                        isDisplay: true,
                        inkColor: uiColor,
                        scale: displayScale
                    ) ?? renderedByKey[NativeMathTypesetter.shared.cacheKey(
                        latex: latex,
                        fontSize: basePointSize,
                        isDisplay: true,
                        inkColor: uiColor,
                        scale: displayScale
                    )]
                }
                if let rendered {
                    piece = Text(Image(uiImage: rendered.image))
                        .baselineOffset(-rendered.descent)
                } else {
                    piece = Text(latex).italic()
                }
                #else
                piece = Text(latex).italic()
                #endif
            }

            if let existing = result {
                result = existing + piece
            } else {
                result = piece
            }
        }
        return result ?? Text("")
    }

    private static func containsInlineMarkdownSyntax(_ raw: String) -> Bool {
        for scalar in raw.unicodeScalars {
            switch scalar {
            case "*", "_", "`", "[", "~", "\\", "<", "&", "@":
                return true
            default:
                continue
            }
        }
        return raw.contains("://") || raw.contains("www.")
    }

    private func markdownSegmentText(_ raw: String) -> Text {
        guard !raw.isEmpty else { return Text("") }
        guard interpretMarkdown, Self.containsInlineMarkdownSyntax(raw) else {
            return Text(verbatim: raw)
        }
        let prepared = Self.preprocessInlineHTML(raw)
        if var attributed = AttributedMarkdownSegmentCache.parse(prepared.markdown) {
            let codeBg = inkColor.opacity(colorScheme == .dark ? 0.14 : 0.08)
            let codeFont = Font.system(size: max(11, basePointSize - 1.5), design: .monospaced)
            for run in attributed.runs {
                if let intent = run.inlinePresentationIntent, intent.contains(.code) {
                    attributed[run.range].font = codeFont
                    attributed[run.range].backgroundColor = codeBg
                }
                if run.link != nil, let accentColor {
                    attributed[run.range].foregroundColor = accentColor
                }
            }
            if prepared.hasStyledHTML {
                Self.applyHTMLSentinelStyles(
                    to: &attributed,
                    codeFont: codeFont,
                    kbdBg: inkColor.opacity(colorScheme == .dark ? 0.18 : 0.10),
                    markBg: Color.yellow.opacity(colorScheme == .dark ? 0.28 : 0.36)
                )
            }
            return Text(attributed)
        }
        return Text(verbatim: prepared.markdown)
    }

    private static let htmlSentinelOpenU = "\u{E001}"
    private static let htmlSentinelCloseU = "\u{E002}"
    private static let htmlSentinelOpenKbd = "\u{E003}"
    private static let htmlSentinelCloseKbd = "\u{E004}"
    private static let htmlSentinelOpenMark = "\u{E005}"
    private static let htmlSentinelCloseMark = "\u{E006}"

    private static let superscriptMap: [Character: Character] = [
        "0": "⁰", "1": "¹", "2": "²", "3": "³", "4": "⁴", "5": "⁵", "6": "⁶", "7": "⁷", "8": "⁸", "9": "⁹",
        "+": "⁺", "-": "⁻", "=": "⁼", "(": "⁽", ")": "⁾", "n": "ⁿ", "i": "ⁱ",
    ]
    private static let subscriptMap: [Character: Character] = [
        "0": "₀", "1": "₁", "2": "₂", "3": "₃", "4": "₄", "5": "₅", "6": "₆", "7": "₇", "8": "₈", "9": "₉",
        "+": "₊", "-": "₋", "=": "₌", "(": "₍", ")": "₎",
        "a": "ₐ", "e": "ₑ", "h": "ₕ", "k": "ₖ", "l": "ₗ", "m": "ₘ", "n": "ₙ", "o": "ₒ", "p": "ₚ", "s": "ₛ", "t": "ₜ", "x": "ₓ",
    ]

    private static func mapScript(_ text: String, table: [Character: Character], fallbackPrefix: String) -> String {
        guard !text.isEmpty else { return "" }
        var out = ""
        for ch in text {
            guard let mapped = table[ch] else {
                return "\(fallbackPrefix)(\(text))"
            }
            out.append(mapped)
        }
        return out
    }

    private static func preprocessInlineHTML(_ raw: String) -> (markdown: String, hasStyledHTML: Bool) {
        guard raw.contains("<") else { return (raw, false) }
        var out = ""
        out.reserveCapacity(raw.count)
        var hasStyled = false
        var idx = raw.startIndex

        while idx < raw.endIndex {
            let ch = raw[idx]
            // Preserve inline code spans verbatim so `<br>` or `<u>` inside backticks is never rewritten.
            if ch == "`" {
                var tickEnd = idx
                while tickEnd < raw.endIndex && raw[tickEnd] == "`" {
                    tickEnd = raw.index(after: tickEnd)
                }
                let fence = String(raw[idx..<tickEnd])
                if let close = raw.range(of: fence, range: tickEnd..<raw.endIndex) {
                    out.append(contentsOf: raw[idx..<close.upperBound])
                    idx = close.upperBound
                    continue
                }
                out.append(contentsOf: raw[idx..<tickEnd])
                idx = tickEnd
                continue
            }

            if ch == "<", let gt = raw[idx...].firstIndex(of: ">") {
                let tagContent = raw[raw.index(after: idx)..<gt].trimmingCharacters(in: .whitespaces).lowercased()
                let afterTag = raw.index(after: gt)
                if tagContent == "br" || tagContent == "br/" || tagContent == "br /" {
                    out.append("\n")
                    idx = afterTag
                    continue
                }
                if tagContent == "sup", let close = raw.range(of: "</sup>", options: .caseInsensitive, range: afterTag..<raw.endIndex) {
                    out.append(mapScript(String(raw[afterTag..<close.lowerBound]), table: superscriptMap, fallbackPrefix: "^"))
                    idx = close.upperBound
                    continue
                }
                if tagContent == "sub", let close = raw.range(of: "</sub>", options: .caseInsensitive, range: afterTag..<raw.endIndex) {
                    out.append(mapScript(String(raw[afterTag..<close.lowerBound]), table: subscriptMap, fallbackPrefix: "_"))
                    idx = close.upperBound
                    continue
                }
                if tagContent == "u", let close = raw.range(of: "</u>", options: .caseInsensitive, range: afterTag..<raw.endIndex) {
                    hasStyled = true
                    out.append(htmlSentinelOpenU)
                    out.append(contentsOf: raw[afterTag..<close.lowerBound])
                    out.append(htmlSentinelCloseU)
                    idx = close.upperBound
                    continue
                }
                if tagContent == "kbd", let close = raw.range(of: "</kbd>", options: .caseInsensitive, range: afterTag..<raw.endIndex) {
                    hasStyled = true
                    out.append(htmlSentinelOpenKbd)
                    out.append(contentsOf: raw[afterTag..<close.lowerBound])
                    out.append(htmlSentinelCloseKbd)
                    idx = close.upperBound
                    continue
                }
                if tagContent == "mark", let close = raw.range(of: "</mark>", options: .caseInsensitive, range: afterTag..<raw.endIndex) {
                    hasStyled = true
                    out.append(htmlSentinelOpenMark)
                    out.append(contentsOf: raw[afterTag..<close.lowerBound])
                    out.append(htmlSentinelCloseMark)
                    idx = close.upperBound
                    continue
                }
            }

            out.append(ch)
            idx = raw.index(after: idx)
        }
        return (out, hasStyled)
    }

    private static func applyHTMLSentinelStyles(
        to attributed: inout AttributedString,
        codeFont: Font,
        kbdBg: Color,
        markBg: Color
    ) {
        let specs: [(open: String, close: String, apply: (inout AttributedString, Range<AttributedString.Index>) -> Void)] = [
            (htmlSentinelOpenU, htmlSentinelCloseU, { attr, range in
                attr[range].underlineStyle = .single
            }),
            (htmlSentinelOpenKbd, htmlSentinelCloseKbd, { attr, range in
                attr[range].font = codeFont
                attr[range].backgroundColor = kbdBg
            }),
            (htmlSentinelOpenMark, htmlSentinelCloseMark, { attr, range in
                attr[range].backgroundColor = markBg
            }),
        ]
        for spec in specs {
            while let openRange = attributed.range(of: spec.open),
                  let closeRange = attributed[openRange.upperBound...].range(of: spec.close) {
                attributed.removeSubrange(closeRange)
                let contentRange = openRange.upperBound..<closeRange.lowerBound
                if contentRange.lowerBound < contentRange.upperBound {
                    spec.apply(&attributed, contentRange)
                }
                attributed.removeSubrange(openRange)
            }
        }
    }
}

/// Sleek live formula confirmation & horizontal preview banner embedded inside the composer
/// whenever the user pastes or types LaTeX math. Tapping "确认公式" converts the pasted formula
/// into a photo-style attachment chip and clears the input box so the user can ask questions freely.
struct ComposerMathPreviewStrip: View {
    @Environment(AppStore.self) private var store
    let text: String
    let accentColor: Color
    let dark: Bool
    @Binding var isCollapsed: Bool
    var onConfirmAsAttachment: (() -> Void)? = nil

    var body: some View {
        let inkColor: Color = dark ? Color.white.opacity(0.95) : Color(hex: 0x0F172A)
        let extracted = MathMarkdownParser.extractFormulaAttachment(from: text)

        VStack(alignment: .leading, spacing: 7) {
            HStack(spacing: 6) {
                Image(systemName: "function")
                    .font(.system(size: 11.5, weight: .semibold))
                    .foregroundStyle(accentColor)
                Text(store.t("公式实时预览"))
                    .font(.system(size: 11.5, weight: .semibold))
                    .foregroundStyle(.secondary)
                Spacer()
                if let onConfirmAsAttachment, extracted != nil {
                    Button {
                        #if canImport(UIKit)
                        UIImpactFeedbackGenerator(style: .medium).impactOccurred()
                        #endif
                        onConfirmAsAttachment()
                    } label: {
                        HStack(spacing: 4) {
                            Image(systemName: "checkmark.circle.fill")
                                .font(.system(size: 11.5, weight: .semibold))
                            Text(store.t("确认公式"))
                                .font(.system(size: 11.5, weight: .semibold))
                        }
                        .foregroundStyle(.white)
                        .padding(.horizontal, 10)
                        .padding(.vertical, 4)
                        .background(Capsule().fill(accentColor))
                    }
                    .buttonStyle(.plain)
                    .accessibilityIdentifier("btn_confirm_composer_formula")
                }
                Button {
                    withAnimation(.snappy(duration: 0.2)) {
                        isCollapsed.toggle()
                    }
                } label: {
                    Image(systemName: isCollapsed ? "chevron.down" : "chevron.up")
                        .font(.system(size: 10.5, weight: .semibold))
                        .foregroundStyle(.secondary)
                        .frame(width: 24, height: 20)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel(isCollapsed ? store.t("展开公式预览") : store.t("收起公式预览"))
            }

            if !isCollapsed {
                if let extracted, extracted.remainingText.isEmpty {
                    // Pure formula: render as ONE crisp horizontally scrollable display equation (never stacked vertically!)
                    ScrollView(.horizontal, showsIndicators: false) {
                        MathDisplayBlockView(
                            latex: extracted.latex,
                            allowUnclosedTrailing: true,
                            fontSize: 16.5,
                            inkColor: inkColor,
                            compact: true
                        )
                        .padding(.vertical, 2)
                    }
                    .frame(maxHeight: 112)
                } else {
                    ScrollView(.vertical, showsIndicators: false) {
                        MathRichTextView(
                            text: text,
                            font: .system(size: 15),
                            basePointSize: 15,
                            lineSpacing: 4,
                            inkColor: inkColor,
                            interpretMarkdown: false,
                            allowUnclosedTrailing: true,
                            detectBareLaTeX: true,
                            allowSelection: false,
                            compactDisplayMath: true
                        )
                        .frame(maxWidth: .infinity, alignment: .leading)
                    }
                    .frame(maxHeight: 112)
                }
            }
        }
        .padding(.horizontal, 11)
        .padding(.vertical, 7)
        .background(
            RoundedRectangle(cornerRadius: 16, style: .continuous)
                .fill(dark ? Color.white.opacity(0.08) : Color.white.opacity(0.84))
        )
        .overlay(
            RoundedRectangle(cornerRadius: 16, style: .continuous)
                .strokeBorder(dark ? Color.white.opacity(0.14) : accentColor.opacity(0.20), lineWidth: 0.8)
        )
        .accessibilityIdentifier("composer_math_preview")
    }
}

/// Photo-attachment style formula chip displayed in the composer attachment strip after the user
/// confirms a pasted LaTeX formula. Keeps the input field completely empty so they can ask questions about it.
struct ComposerFormulaAttachmentChip: View {
    @Environment(AppStore.self) private var store
    let formula: AttachedFormula
    let accentColor: Color
    let dark: Bool
    let onTapInspect: () -> Void
    let onRemove: () -> Void

    @Environment(\.displayScale) private var displayScale
    #if canImport(UIKit)
    @State private var asyncRendered: RenderedMathFormula? = nil
    @State private var loadedKey: String = ""
    #endif

    var body: some View {
        let inkColor: Color = dark ? Color.white.opacity(0.95) : Color(hex: 0x0F172A)
        #if canImport(UIKit)
        let uiColor = UIColor(inkColor).resolvedColor(with: UITraitCollection(userInterfaceStyle: dark ? .dark : .light))
        let renderKey = NativeMathTypesetter.shared.cacheKey(
            latex: formula.latex,
            fontSize: 13.5,
            isDisplay: true,
            inkColor: uiColor,
            scale: displayScale
        )
        let cached = NativeMathTypesetter.shared.cachedRender(
            latex: formula.latex,
            fontSize: 13.5,
            isDisplay: true,
            inkColor: uiColor,
            scale: displayScale
        )
        let activeRendered = cached ?? (loadedKey == renderKey ? asyncRendered : nil)
        #endif
        ZStack(alignment: .topTrailing) {
            Button(action: onTapInspect) {
                HStack(spacing: 8) {
                    Image(systemName: "function")
                        .font(.system(size: 12, weight: .semibold))
                        .foregroundStyle(accentColor)
                        .frame(width: 24, height: 24)
                        .background(Circle().fill(accentColor.opacity(dark ? 0.22 : 0.12)))

                    #if canImport(UIKit)
                    if let rendered = activeRendered {
                        let maxChipH: CGFloat = 34
                        let fitScale = min(1.0, maxChipH / max(1, rendered.size.height))
                        let displayW = min(184, max(36, rendered.size.width * fitScale))
                        let displayH = max(16, rendered.size.height * fitScale)
                        ScrollView(.horizontal, showsIndicators: false) {
                            Image(uiImage: rendered.image)
                                .resizable()
                                .interpolation(.high)
                                .frame(width: rendered.size.width * fitScale, height: displayH)
                        }
                        .frame(width: displayW, height: displayH)
                        .allowsHitTesting(false)
                    } else {
                        Text(formula.latex)
                            .font(.caption.italic())
                            .foregroundStyle(inkColor.opacity(0.72))
                            .lineLimit(1)
                            .frame(minWidth: 36, maxWidth: 160, alignment: .leading)
                    }
                    #else
                    Text(formula.latex)
                        .font(.caption.italic())
                        .lineLimit(1)
                        .frame(maxWidth: 160)
                    #endif
                }
                .padding(.leading, 8)
                .padding(.trailing, 32)
                .frame(height: 46)
                .background(
                    Capsule()
                        .fill(dark ? Color.white.opacity(0.11) : Color.white.opacity(0.92))
                )
                .overlay(
                    Capsule()
                        .strokeBorder(dark ? Color.white.opacity(0.18) : accentColor.opacity(0.24), lineWidth: 0.9)
                )
                .shadow(color: .black.opacity(dark ? 0.22 : 0.06), radius: 5, y: 1)
            }
            .buttonStyle(.plain)

            Button(action: onRemove) {
                Image(systemName: "xmark")
                    .font(.system(size: 10.5, weight: .bold))
                    .foregroundStyle(Color(hex: 0x1F2937))
                    .frame(width: 22, height: 22)
                    .background(Circle().fill(Color.white.opacity(0.94)))
                    .shadow(color: .black.opacity(0.14), radius: 3, y: 1)
            }
            .buttonStyle(.plain)
            .padding(.top, 12)
            .padding(.trailing, 7)
            .accessibilityLabel(store.t("移除已附加公式"))
        }
        #if canImport(UIKit)
        .task(id: renderKey) {
            if cached != nil { return }
            let result = await NativeMathTypesetter.shared.renderAsync(
                latex: formula.latex,
                fontSize: 13.5,
                isDisplay: true,
                inkColor: uiColor,
                scale: displayScale
            )
            if !Task.isCancelled {
                asyncRendered = result
                loadedKey = renderKey
            }
        }
        #endif
        .accessibilityIdentifier("composer_formula_chip")
    }
}

/// Right-aligned horizontal scrollable formula attachment card rendered above a user's message bubble
/// (exact photo-attachment parity for confirmed formulas).
struct UserMessageFormulaCardView: View {
    @Environment(AppStore.self) private var store
    let formula: AttachedFormula
    let dark: Bool
    var onShowToast: ((String) -> Void)? = nil

    var body: some View {
        let inkColor: Color = dark ? Color.white.opacity(0.95) : Color(hex: 0x111827)
        VStack(alignment: .leading, spacing: 6) {
            HStack(spacing: 5) {
                Image(systemName: "function")
                    .font(.system(size: 11, weight: .semibold))
                    .foregroundStyle(.secondary)
                Text(store.t("数学公式"))
                    .font(.system(size: 11, weight: .medium))
                    .foregroundStyle(.secondary)
            }
            MathDisplayBlockView(
                latex: formula.latex,
                fontSize: 17.5,
                inkColor: inkColor,
                compact: true,
                onCopied: onShowToast
            )
        }
        .padding(.horizontal, 15)
        .padding(.vertical, 11)
        .background(
            RoundedRectangle(cornerRadius: 20, style: .continuous)
                .fill(dark ? Color.white.opacity(0.11) : Color(hex: 0xF1F3F5))
        )
        .overlay(
            RoundedRectangle(cornerRadius: 20, style: .continuous)
                .strokeBorder(dark ? Color.white.opacity(0.12) : Color.black.opacity(0.05), lineWidth: 0.7)
        )
    }
}

/// Compact 1-tap LaTeX quick-insert bar for effortlessly typing formulas on iPhone keyboards.
struct ComposerMathQuickBar: View {
    let accentColor: Color
    let dark: Bool
    let onInsert: (String) -> Void

    private static let templates: [(label: String, snippet: String)] = [
        ("$…$", "$ $"),
        ("$$…$$", "$$\n\n$$"),
        ("a/b", "\\frac{}{}"),
        ("√", "\\sqrt{}"),
        ("xⁿ", "^{}"),
        ("xₙ", "_{}"),
        ("∫", "\\int_{}^{} "),
        ("∑", "\\sum_{i=1}^{n} "),
        ("lim", "\\lim_{x \\to 0} "),
        ("±", "\\pm "),
        ("α", "\\alpha"),
        ("π", "\\pi"),
        ("≤", "\\le "),
        ("≥", "\\ge "),
        ("→", "\\to "),
        (L10n.t("分段", lang: AppStore.savedLanguage), "\\begin{cases}  &  \\\\  &  \\end{cases}"),
    ]

    var body: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 6) {
                ForEach(Self.templates, id: \.label) { item in
                    Button {
                        #if canImport(UIKit)
                        UIImpactFeedbackGenerator(style: .light).impactOccurred()
                        #endif
                        onInsert(item.snippet)
                    } label: {
                        Text(item.label)
                            .font(.system(size: 12.5, weight: .medium, design: .serif))
                            .foregroundStyle(dark ? Color.white.opacity(0.92) : Color(hex: 0x1E293B))
                            .padding(.horizontal, 10)
                            .padding(.vertical, 5)
                            .background(
                                Capsule()
                                    .fill(dark ? Color.white.opacity(0.10) : Color.white.opacity(0.86))
                            )
                            .overlay(
                                Capsule()
                                    .strokeBorder(dark ? Color.white.opacity(0.14) : accentColor.opacity(0.18), lineWidth: 0.6)
                            )
                    }
                    .buttonStyle(.plain)
                }
            }
            .padding(.horizontal, 2)
        }
        .accessibilityIdentifier("composer_math_quickbar")
    }
}
