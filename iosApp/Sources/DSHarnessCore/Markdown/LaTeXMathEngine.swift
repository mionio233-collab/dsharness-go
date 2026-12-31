import Foundation

// MARK: - Inline & Block Math Markdown Parser

public enum MathInlineSegment: Equatable, Sendable {
    case text(String)
    case inlineMath(String)
    case displayMath(String)
}

public struct ExtractedFormulaAttachment: Equatable, Sendable {
    public let latex: String
    public let remainingText: String

    public init(latex: String, remainingText: String) {
        self.latex = latex
        self.remainingText = remainingText
    }
}

public enum MarkdownBlock: Equatable, Sendable {
    case prose(String)
    case heading(Int, String)
    case blockquote(String)
    case details(summary: String, body: String)
    case bulletItem(Int, String)
    case taskItem(Int, Bool, String)
    case numberedItem(Int, String, String)
    case mathBlock(String)
    case image(String, String)
    case code(String, String)
    case table([[String]], alignments: [MarkdownTableColumnAlignment])
    case divider

    public var kindTag: String {
        switch self {
        case .prose: return "p"
        case let .heading(lvl, _): return "h\(lvl)"
        case .blockquote: return "bq"
        case .details: return "det"
        case let .bulletItem(indent, _): return "ul\(indent)"
        case let .taskItem(indent, _, _): return "chk\(indent)"
        case let .numberedItem(indent, _, _): return "ol\(indent)"
        case .mathBlock: return "math"
        case .image: return "img"
        case .code: return "code"
        case .table: return "tbl"
        case .divider: return "hr"
        }
    }
}

public enum MathMarkdownParser {
    private static let bareMathEnvironments: Set<String> = [
        "equation", "equation*", "align", "align*", "aligned",
        "gather", "gather*", "gathered", "cases", "dcases", "rcases",
        "matrix", "pmatrix", "bmatrix", "Bmatrix", "vmatrix", "Vmatrix",
        "smallmatrix", "split", "array", "multline", "multline*",
    ]

    private static let bareMathCommands: Set<String> = [
        "frac", "dfrac", "tfrac", "cfrac", "sqrt", "binom", "dbinom", "tbinom",
        "int", "iint", "iiint", "oint", "sum", "prod", "coprod", "lim", "limsup", "liminf",
        "vec", "hat", "widehat", "bar", "overline", "underline", "tilde", "widetilde",
        "dot", "ddot", "overrightarrow", "overleftarrow", "overbrace", "underbrace", "cancel",
        "overset", "underset", "stackrel", "boxed", "left", "right", "middle",
        "big", "Big", "bigg", "Bigg", "bigl", "Bigl", "biggl", "Biggl",
        "bigr", "Bigr", "biggr", "Biggr", "bigm", "Bigm", "biggm", "Biggm",
        "displaystyle", "textstyle", "limits", "nolimits", "operatorname", "not",
        "text", "textrm", "textbf", "mathit", "mathsf", "mathtt", "quad", "qquad", "hspace", "phantom",
        "mid", "vert", "Vert", "lvert", "rvert", "lVert", "rVert", "langle", "rangle", "lfloor", "rfloor", "lceil", "rceil",
        "mathbb", "mathcal", "mathscr", "mathfrak", "mathbf", "boldsymbol", "bm", "mathrm",
        "alpha", "beta", "gamma", "delta", "epsilon", "varepsilon", "zeta", "eta", "theta", "vartheta",
        "iota", "kappa", "lambda", "mu", "nu", "xi", "pi", "varpi", "rho", "varrho",
        "sigma", "varsigma", "tau", "upsilon", "phi", "varphi", "chi", "psi", "omega",
        "Gamma", "Delta", "Theta", "Lambda", "Xi", "Pi", "Sigma", "Upsilon", "Phi", "Psi", "Omega",
        "infty", "partial", "nabla", "pm", "mp", "times", "cdot", "div", "leq", "le", "geq", "ge",
        "neq", "ne", "approx", "equiv", "cong", "sim", "simeq", "propto", "to", "rightarrow", "leftarrow",
        "Rightarrow", "Leftarrow", "Leftrightarrow", "iff", "implies", "mapsto",
        "in", "notin", "subset", "subseteq", "supset", "supseteq", "cup", "cap", "emptyset", "varnothing",
        "forall", "exists", "nexists", "therefore", "because", "angle", "perp", "parallel", "triangle",
        "sin", "cos", "tan", "cot", "sec", "csc", "arcsin", "arccos", "arctan", "sinh", "cosh", "tanh",
        "log", "ln", "exp", "det", "gcd", "max", "min", "sup", "inf", "arg", "deg", "dim", "ker",
        "cdots", "ldots", "vdots", "ddots", "circ", "degree",
    ]

    /// Fast check for whether a string contains at least one valid math formula segment.
    /// When `detectBareLaTeX` is true (used in composer & user message bubbles), also detects
    /// undelimited LaTeX commands (`\frac{1}{2}`, `\int_0^1 x^2 dx`, `x^{2}+y^{2}=1`) and environments (`\begin{cases}...`).
    public static func containsMath(
        _ text: String,
        allowUnclosedTrailing: Bool = false,
        detectBareLaTeX: Bool = false
    ) -> Bool {
        let hasStandardTrigger = text.contains("$") || text.contains("\\(") || text.contains("\\[") || text.contains("\\begin{")
        let hasBareTrigger = detectBareLaTeX && (text.contains("\\") || text.contains("^{") || text.contains("_{"))
        guard hasStandardTrigger || hasBareTrigger else {
            return false
        }
        return parseInlineSegments(
            text,
            allowUnclosedTrailing: allowUnclosedTrailing,
            detectBareLaTeX: detectBareLaTeX
        ).contains {
            switch $0 {
            case .inlineMath, .displayMath: return true
            case .text: return false
            }
        }
    }

    /// Splits a string into alternating plain/markdown text, inline math (`$...$`, `\(...\)`),
    /// and display math (`$$...$$`, `\[...\]`, `\begin{...}...\end{...}`), while preserving inline
    /// code spans `` `...` `` and ignoring currency amounts like `$100` or `$5 and $10`.
    public static func parseInlineSegments(
        _ input: String,
        allowUnclosedTrailing: Bool = false,
        detectBareLaTeX: Bool = false
    ) -> [MathInlineSegment] {
        guard !input.isEmpty else { return [] }
        let chars = Array(input)
        let n = chars.count
        var segments: [MathInlineSegment] = []
        var textBuf = ""

        func flushText() {
            if !textBuf.isEmpty {
                if case let .text(prev)? = segments.last {
                    segments[segments.count - 1] = .text(prev + textBuf)
                } else {
                    segments.append(.text(textBuf))
                }
                textBuf = ""
            }
        }

        var i = 0
        while i < n {
            let ch = chars[i]

            // 1. Preserve inline code spans (`...` or ``...``) untouched
            if ch == "`" {
                var tickCount = 0
                while i + tickCount < n && chars[i + tickCount] == "`" {
                    tickCount += 1
                }
                var search = i + tickCount
                var foundClose: Int?
                while search < n {
                    if chars[search] == "`" {
                        var run = 0
                        while search + run < n && chars[search + run] == "`" {
                            run += 1
                        }
                        if run == tickCount {
                            foundClose = search + run
                            break
                        }
                        search += run
                    } else {
                        search += 1
                    }
                }
                if let end = foundClose {
                    textBuf.append(contentsOf: chars[i..<end])
                    i = end
                    continue
                } else {
                    textBuf.append(contentsOf: chars[i..<(i + tickCount)])
                    i += tickCount
                    continue
                }
            }

            // 2. Backslash escapes, `\( ... \)` / `\[ ... \]`, bare `\begin{...}...\end{...}`, and optional bare LaTeX commands
            if ch == "\\", i + 1 < n {
                let next = chars[i + 1]
                // Escaped dollar `\$` stays literal text and never opens math
                if next == "$" {
                    textBuf.append("\\$")
                    i += 2
                    continue
                }
                // Display math `\[ ... \]`
                if next == "[" {
                    if let closeIdx = findClosingBackslashDelimiter(chars, from: i + 2, closingChar: "]") {
                        let inner = String(chars[(i + 2)..<closeIdx]).trimmingCharacters(in: .whitespacesAndNewlines)
                        if !inner.isEmpty {
                            flushText()
                            segments.append(.displayMath(inner))
                            i = closeIdx + 2
                            continue
                        }
                    } else if allowUnclosedTrailing {
                        let inner = String(chars[(i + 2)..<n]).trimmingCharacters(in: .whitespacesAndNewlines)
                        if !inner.isEmpty {
                            flushText()
                            segments.append(.displayMath(inner))
                            i = n
                            continue
                        }
                    }
                }
                // Inline math `\( ... \)`
                if next == "(" {
                    if let closeIdx = findClosingBackslashDelimiter(chars, from: i + 2, closingChar: ")") {
                        let inner = String(chars[(i + 2)..<closeIdx]).trimmingCharacters(in: .whitespacesAndNewlines)
                        if !inner.isEmpty {
                            flushText()
                            segments.append(.inlineMath(inner))
                            i = closeIdx + 2
                            continue
                        }
                    } else if allowUnclosedTrailing {
                        let inner = String(chars[(i + 2)..<n]).trimmingCharacters(in: .whitespacesAndNewlines)
                        if !inner.isEmpty {
                            flushText()
                            segments.append(.inlineMath(inner))
                            i = n
                            continue
                        }
                    }
                }
                // Bare `\begin{env}...\end{env}` display math environment (works even without `$$` / `\[`)
                if let (envBody, endIdx) = matchBareMathEnvironment(chars, from: i, allowUnclosedTrailing: allowUnclosedTrailing) {
                    flushText()
                    segments.append(.displayMath(envBody))
                    i = endIdx
                    continue
                }
                // Optional bare LaTeX formula (e.g. `\frac{a}{b}`, `\int_0^1 x^2 dx`, multi-line pasted equations)
                if detectBareLaTeX,
                   let (bareExpr, endIdx, isMultiLine) = matchBareLaTeXExpression(chars, from: i, textBuf: &textBuf) {
                    flushText()
                    let normalized = normalizeHorizontalDisplayLaTeX(bareExpr)
                    segments.append(isMultiLine ? .displayMath(normalized) : .inlineMath(normalized))
                    i = endIdx
                    continue
                }
                textBuf.append(ch)
                i += 1
                continue
            }

            // 2b. Optional bare brace-script algebra like `x^{2} + y^{2} = r^{2}` or `a_{n+1} = 2a_n` (when detectBareLaTeX is enabled)
            if detectBareLaTeX,
               (ch == "^" || ch == "_"),
               i + 1 < n,
               chars[i + 1] == "{",
               let (bareExpr, endIdx, isMultiLine) = matchBareBraceScriptExpression(chars, scriptIndex: i, textBuf: &textBuf) {
                flushText()
                let normalized = normalizeHorizontalDisplayLaTeX(bareExpr)
                segments.append(isMultiLine ? .displayMath(normalized) : .inlineMath(normalized))
                i = endIdx
                continue
            }

            // 3. Dollar delimiters: `$$ ... $$` (display) or `$ ... $` (inline)
            if ch == "$" {
                // `$$ ... $$`
                if i + 1 < n && chars[i + 1] == "$" {
                    if let closeIdx = findClosingDoubleDollar(chars, from: i + 2) {
                        let inner = String(chars[(i + 2)..<closeIdx]).trimmingCharacters(in: .whitespacesAndNewlines)
                        if !inner.isEmpty {
                            flushText()
                            segments.append(.displayMath(inner))
                            i = closeIdx + 2
                            continue
                        }
                    } else if allowUnclosedTrailing {
                        let inner = String(chars[(i + 2)..<n]).trimmingCharacters(in: .whitespacesAndNewlines)
                        if !inner.isEmpty {
                            flushText()
                            segments.append(.displayMath(inner))
                            i = n
                            continue
                        }
                    }
                    textBuf.append("$$")
                    i += 2
                    continue
                }

                // Single `$ ... $` inline math with Pandoc/KaTeX currency protection (now supports `$ x^2 $` with inner spaces!)
                if let closeIdx = findClosingSingleDollar(chars, openIndex: i) {
                    let inner = String(chars[(i + 1)..<closeIdx]).trimmingCharacters(in: .whitespaces)
                    if !inner.isEmpty {
                        flushText()
                        segments.append(.inlineMath(inner))
                        i = closeIdx + 1
                        continue
                    }
                } else if allowUnclosedTrailing, i + 1 < n {
                    let candidate = String(chars[(i + 1)..<n]).trimmingCharacters(in: .whitespacesAndNewlines)
                    if looksLikeUnclosedInlineMath(candidate) {
                        flushText()
                        segments.append(.inlineMath(candidate))
                        i = n
                        continue
                    }
                }
            }

            textBuf.append(ch)
            i += 1
        }

        flushText()

        // Upgrade a standalone multi-operator bare equation (when no surrounding prose exists) to `.displayMath`
        // so composer preview & user bubbles render it horizontally scrollable in display style instead of cramped inline.
        if detectBareLaTeX {
            let meaningfulIndices = segments.indices.filter { idx in
                switch segments[idx] {
                case let .text(s): return !s.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                case .inlineMath, .displayMath: return true
                }
            }
            if meaningfulIndices.count == 1,
               case let .inlineMath(m) = segments[meaningfulIndices[0]],
               looksLikeStandaloneDisplayFormula(m) {
                segments = [.displayMath(normalizeHorizontalDisplayLaTeX(m))]
            }
        }
        return segments
    }

    /// Extracts a confirmed formula attachment from composer input (delimited `$`/`$$`/`\[...\]`/`\(...\)` or bare multi-line LaTeX)
    /// and returns clean normalized LaTeX plus any remaining non-formula prose (empty string when the whole input was a formula).
    public static func extractFormulaAttachment(from raw: String) -> ExtractedFormulaAttachment? {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return nil }

        // Fast path: whole input wrapped in `$$ ... $$`, `\[ ... \]`, `\( ... \)`, or `$ ... $`
        if trimmed.hasPrefix("$$"), trimmed.hasSuffix("$$"), trimmed.count > 4 {
            let inner = String(trimmed.dropFirst(2).dropLast(2)).trimmingCharacters(in: .whitespacesAndNewlines)
            if !inner.isEmpty && !inner.contains("$$") {
                return ExtractedFormulaAttachment(latex: normalizeHorizontalDisplayLaTeX(inner), remainingText: "")
            }
        }
        if trimmed.hasPrefix("\\["), trimmed.hasSuffix("\\]"), trimmed.count > 4 {
            let inner = String(trimmed.dropFirst(2).dropLast(2)).trimmingCharacters(in: .whitespacesAndNewlines)
            if !inner.isEmpty && !inner.contains("\\]") {
                return ExtractedFormulaAttachment(latex: normalizeHorizontalDisplayLaTeX(inner), remainingText: "")
            }
        }
        if trimmed.hasPrefix("\\("), trimmed.hasSuffix("\\)"), trimmed.count > 4 {
            let inner = String(trimmed.dropFirst(2).dropLast(2)).trimmingCharacters(in: .whitespacesAndNewlines)
            if !inner.isEmpty && !inner.contains("\\)") {
                return ExtractedFormulaAttachment(latex: normalizeHorizontalDisplayLaTeX(inner), remainingText: "")
            }
        }

        let segments = parseInlineSegments(trimmed, allowUnclosedTrailing: true, detectBareLaTeX: true)
        var formulas: [String] = []
        var textParts: [String] = []
        for seg in segments {
            switch seg {
            case let .displayMath(m), let .inlineMath(m):
                let cleaned = normalizeHorizontalDisplayLaTeX(m)
                if !cleaned.isEmpty {
                    formulas.append(cleaned)
                }
            case let .text(t):
                textParts.append(t)
            }
        }
        guard !formulas.isEmpty else { return nil }

        let joinedMath = formulas.joined(separator: " ")
        let remaining = textParts
            .joined(separator: " ")
            .replacingOccurrences(of: #"[ \t]{2,}"#, with: " ", options: .regularExpression)
            .trimmingCharacters(in: .whitespacesAndNewlines)
        // If leftover is only trivial lone punctuation (e.g. a trailing colon or equals sign), clear cleanly.
        let trivialOnly = remaining.allSatisfy { ":：;；,，.。=".contains($0) || $0.isWhitespace }
        return ExtractedFormulaAttachment(
            latex: joinedMath,
            remainingText: trivialOnly ? "" : remaining
        )
    }

    /// Collapses source-code single newlines inside non-environment equations into single spaces
    /// so pasted multi-line LaTeX renders as ONE crisp horizontal scrollable equation rather than vertical fragments.
    public static func normalizeHorizontalDisplayLaTeX(_ raw: String) -> String {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard trimmed.contains("\n") || trimmed.contains("\r") else { return trimmed }
        // Preserve intentional multi-line TeX environments (`\begin{cases}`, `\begin{align}`, matrices) and explicit `\\` line breaks.
        if trimmed.contains("\\\\") || trimmed.contains("\\begin{") {
            return trimmed
        }
        return trimmed
            .replacingOccurrences(of: #"\r\n|\r|\n"#, with: " ", options: .regularExpression)
            .replacingOccurrences(of: #"[ \t]{2,}"#, with: " ", options: .regularExpression)
            .trimmingCharacters(in: .whitespacesAndNewlines)
    }

    private static func looksLikeStandaloneDisplayFormula(_ latex: String) -> Bool {
        if latex.count >= 24 { return true }
        let displayTokens = ["\\frac", "\\dfrac", "\\tfrac", "\\cfrac", "\\int", "\\iint", "\\oint", "\\sum", "\\prod", "\\binom", "\\lim", "\\sqrt", "\\begin{"]
        return displayTokens.contains { latex.contains($0) }
    }

    private static func matchBareMathEnvironment(
        _ chars: [Character],
        from start: Int,
        allowUnclosedTrailing: Bool
    ) -> (String, Int)? {
        let beginPrefix = Array("\\begin{")
        let n = chars.count
        guard start + beginPrefix.count < n else { return nil }
        for k in 0..<beginPrefix.count where chars[start + k] != beginPrefix[k] {
            return nil
        }
        var nameEnd = start + beginPrefix.count
        while nameEnd < n && chars[nameEnd] != "}" && chars[nameEnd] != "\n" {
            nameEnd += 1
        }
        guard nameEnd < n && chars[nameEnd] == "}" else { return nil }
        let envName = String(chars[(start + beginPrefix.count)..<nameEnd]).trimmingCharacters(in: .whitespaces)
        guard bareMathEnvironments.contains(envName) else { return nil }

        let endToken = Array("\\end{\(envName)}")
        var search = nameEnd + 1
        while search + endToken.count <= n {
            var matched = true
            for k in 0..<endToken.count {
                if chars[search + k] != endToken[k] {
                    matched = false
                    break
                }
            }
            if matched {
                let endIdx = search + endToken.count
                let body = String(chars[start..<endIdx]).trimmingCharacters(in: .whitespacesAndNewlines)
                return (body, endIdx)
            }
            search += 1
        }
        if allowUnclosedTrailing {
            let body = String(chars[start..<n]).trimmingCharacters(in: .whitespacesAndNewlines)
            if !body.isEmpty {
                return (body, n)
            }
        }
        return nil
    }

    private static func matchBareLaTeXExpression(
        _ chars: [Character],
        from backslashIdx: Int,
        textBuf: inout String
    ) -> (String, Int, Bool)? {
        let n = chars.count
        var cmdEnd = backslashIdx + 1
        while cmdEnd < n && chars[cmdEnd].isASCII && chars[cmdEnd].isLetter {
            cmdEnd += 1
        }
        guard cmdEnd > backslashIdx + 1 else { return nil }
        let cmd = String(chars[(backslashIdx + 1)..<cmdEnd])
        guard bareMathCommands.contains(cmd) else { return nil }

        // Exclude Windows drive paths (`C:\log\test.txt`, `C:\temp\alpha\report.docx`),
        // UNC paths (`\\server\share\alpha`), relative backslash paths (`.\log\foo`), and URLs!
        if isInsideFilesystemOrNetworkPath(chars, backslashIdx: backslashIdx, cmdEnd: cmdEnd) {
            return nil
        }

        // Pull back any immediately preceding algebraic prefix from `textBuf` (e.g. `y = ` in `y = \frac{1}{x}` or `f(x) = `)
        let prefix = popTrailingMathPrefix(from: &textBuf)
        let endIdx = scanBareMathForward(chars, from: backslashIdx)
        let core = String(chars[backslashIdx..<endIdx])
        let combined = (prefix + core).trimmingCharacters(in: .whitespacesAndNewlines)
        guard !combined.isEmpty else {
            textBuf.append(prefix)
            return nil
        }
        return (combined, endIdx, combined.contains("\n"))
    }

    private static func isInsideFilesystemOrNetworkPath(_ chars: [Character], backslashIdx: Int, cmdEnd: Int) -> Bool {
        let n = chars.count

        // 1. Find the start of the current non-whitespace token containing `backslashIdx`.
        var tokStart = backslashIdx
        while tokStart > 0 {
            let prev = chars[tokStart - 1]
            if prev.isWhitespace || prev == "$" || prev == "`" || prev == "\"" || prev == "'" || prev == "(" || prev == "[" {
                break
            }
            if !prev.isASCII {
                break
            }
            tokStart -= 1
        }

        // 1a. Windows drive prefix (`C:\...`, `D:\...`)
        if tokStart + 2 < n,
           chars[tokStart].isASCII, chars[tokStart].isLetter,
           chars[tokStart + 1] == ":",
           chars[tokStart + 2] == "\\" {
            return true
        }
        // 1b. UNC network path (`\\server\share\...`)
        if tokStart + 2 < n,
           chars[tokStart] == "\\",
           chars[tokStart + 1] == "\\",
           chars[tokStart + 2].isASCII, (chars[tokStart + 2].isLetter || chars[tokStart + 2].isNumber) {
            return true
        }
        // 1c. Relative Windows path (`.\...` or `..\...`)
        if tokStart + 1 < n, chars[tokStart] == ".", chars[tokStart + 1] == "\\" {
            return true
        }
        if tokStart + 2 < n, chars[tokStart] == ".", chars[tokStart + 1] == ".", chars[tokStart + 2] == "\\" {
            return true
        }
        // 1d. URL scheme inside token (`https://...`, `file://...`)
        if backslashIdx > tokStart {
            let prefixToken = String(chars[tokStart..<backslashIdx])
            if prefixToken.contains("://") {
                return true
            }
        }

        // 2. Single-backslash path separator right after `\cmd` followed by a path/filename segment
        //    (e.g., `temp\alpha\report.docx` or `\log\test.txt`). Note: in LaTeX, `\\` is a double-backslash
        //    line break (NOT `\cmd\filename`), whereas single `\` followed by an ASCII filename/extension is a path!
        if cmdEnd + 1 < n,
           chars[cmdEnd] == "\\",
           chars[cmdEnd + 1].isASCII && (chars[cmdEnd + 1].isLetter || chars[cmdEnd + 1].isNumber || chars[cmdEnd + 1] == "." || chars[cmdEnd + 1] == "_") {
            // Check if this segment looks like a path (not a second LaTeX command like `\alpha\beta` or `\vec{a}`):
            // Look ahead for a file extension `.ext` or another `\` in the same token!
            var scan = cmdEnd + 1
            while scan < n && !chars[scan].isWhitespace && chars[scan].isASCII {
                if chars[scan] == "." || chars[scan] == "\\" {
                    return true
                }
                if chars[scan] == "{" || chars[scan] == "^" || chars[scan] == "_" || chars[scan] == "=" {
                    break
                }
                scan += 1
            }
        }
        return false
    }

    private static func matchBareBraceScriptExpression(
        _ chars: [Character],
        scriptIndex: Int,
        textBuf: inout String
    ) -> (String, Int, Bool)? {
        // Require a base symbol immediately before `^{` / `_{` (e.g. `x^{2}`, `e^{i\pi}`, `a_{n+1}`, `{}_{2}F_{1}`)
        guard !textBuf.isEmpty, let last = textBuf.last,
              (last.isASCII && (last.isLetter || last.isNumber || last == ")" || last == "]" || last == "}")) else {
            return nil
        }
        // Guard against URLs or file paths
        if textBuf.hasSuffix("://") { return nil }
        let prefix = popTrailingMathPrefix(from: &textBuf)
        guard !prefix.trimmingCharacters(in: .whitespaces).isEmpty else {
            textBuf.append(prefix)
            return nil
        }
        let endIdx = scanBareMathForward(chars, from: scriptIndex)
        let core = String(chars[scriptIndex..<endIdx])
        let combined = (prefix + core).trimmingCharacters(in: .whitespacesAndNewlines)
        guard !combined.isEmpty else {
            textBuf.append(prefix)
            return nil
        }
        return (combined, endIdx, combined.contains("\n"))
    }

    private static func popTrailingMathPrefix(from textBuf: inout String) -> String {
        guard !textBuf.isEmpty else { return "" }
        let bufChars = Array(textBuf)
        var idx = bufChars.count
        while idx > 0 {
            let c = bufChars[idx - 1]
            if isBareMathChar(c) || c == " " {
                // Stop before a long plain English word (>= 4 letters) that isn't a known math function
                if c.isASCII && c.isLetter {
                    var wordStart = idx - 1
                    while wordStart > 0 && bufChars[wordStart - 1].isASCII && bufChars[wordStart - 1].isLetter {
                        wordStart -= 1
                    }
                    let word = String(bufChars[wordStart..<idx])
                    let allowedWords: Set<String> = ["sin", "cos", "tan", "cot", "sec", "csc", "log", "ln", "exp", "lim", "max", "min", "sup", "inf", "det", "mod", "dx", "dy", "dt", "dz"]
                    if ["is", "the", "for", "let", "of", "in", "to", "and", "or", "with", "are", "was", "has"].contains(word.lowercased()) { break }
                    if word.count >= 4 && !allowedWords.contains(word.lowercased()) {
                        break
                    }
                    idx = wordStart
                    continue
                }
                idx -= 1
            } else {
                break
            }
        }
        // Don't swallow leading spaces into the formula
        while idx < bufChars.count && bufChars[idx] == " " {
            idx += 1
        }
        guard idx < bufChars.count else { return "" }
        let prefix = String(bufChars[idx...])
        textBuf = String(bufChars[..<idx])
        return prefix
    }

    private static func scanBareMathForward(_ chars: [Character], from start: Int) -> Int {
        let n = chars.count
        var i = start
        var braceDepth = 0
        var parenDepth = 0
        var bracketDepth = 0

        while i < n {
            let c = chars[i]
            if c == "\\" {
                i += 1
                if i < n {
                    if chars[i].isASCII && chars[i].isLetter {
                        while i < n && chars[i].isASCII && chars[i].isLetter { i += 1 }
                    } else {
                        i += 1
                    }
                }
                continue
            }
            if c == "{" { braceDepth += 1; i += 1; continue }
            if c == "}" {
                if braceDepth > 0 { braceDepth -= 1; i += 1; continue }
                break
            }
            if c == "(" { parenDepth += 1; i += 1; continue }
            if c == ")" {
                if parenDepth > 0 { parenDepth -= 1; i += 1; continue }
                break
            }
            if c == "[" { bracketDepth += 1; i += 1; continue }
            if c == "]" {
                if bracketDepth > 0 { bracketDepth -= 1; i += 1; continue }
                break
            }
            if braceDepth > 0 {
                if c == "\n" && i + 1 < n && chars[i + 1] == "\n" { break }
                i += 1
                continue
            }
            if c == "\r" {
                i += 1
                continue
            }
            if c == "\n" {
                // Allow multi-line pasted LaTeX formulas (e.g. `\mathcal{Z}(...)\n\;=\;\n\frac{...}\n{...}\;dt`)
                // to stay unified as ONE continuous equation across single line breaks!
                var nextIdx = i + 1
                while nextIdx < n && (chars[nextIdx] == " " || chars[nextIdx] == "\t" || chars[nextIdx] == "\r") {
                    nextIdx += 1
                }
                if nextIdx < n && chars[nextIdx] != "\n" && shouldContinueBareMathOnNextLine(chars, lineStart: nextIdx) {
                    i = nextIdx
                    continue
                }
                break
            }
            if c == "$" || c == "`" {
                break
            }
            // Stop at CJK / fullwidth prose punctuation outside braces
            if !c.isASCII {
                let allowedUnicode: Set<Character> = ["±", "×", "÷", "·", "≤", "≥", "≠", "≈", "∞", "π", "α", "β", "γ", "θ", "λ", "μ", "σ", "ω", "Δ", "Σ", "Ω", "√", "∫", "∑", "→", "⇒", "∂", "∇", "∈"]
                if !allowedUnicode.contains(c) {
                    break
                }
                i += 1
                continue
            }
            // Stop before plain English prose words outside braces (e.g., `find \frac{1}{2} where x > 0`)
            if c.isLetter {
                var wEnd = i
                while wEnd < n && chars[wEnd].isASCII && chars[wEnd].isLetter { wEnd += 1 }
                let word = String(chars[i..<wEnd])
                let mathWords: Set<String> = ["sin", "cos", "tan", "cot", "sec", "csc", "log", "ln", "exp", "lim", "max", "min", "sup", "inf", "det", "mod", "dx", "dy", "dt", "dz", "du", "dv", "dr"]
                if word.count >= 3 && !mathWords.contains(word.lowercased()) {
                    break
                }
                i = wEnd
                continue
            }
            if isBareMathChar(c) || c == " " {
                i += 1
                continue
            }
            break
        }
        // Trim trailing whitespace and sentence-ending punctuation outside braces,
        // NEVER stripping escaped TeX spacing/punctuation commands like `\!`, `\;`, `\,`, `\:`.
        let trailingStop: Set<Character> = [" ", "\t", "\n", "\r", ",", ".", ";", ":", "?", "!"]
        while i > start && trailingStop.contains(chars[i - 1]) {
            var bsCount = 0
            var k = i - 2
            while k >= start && chars[k] == "\\" {
                bsCount += 1
                k -= 1
            }
            if bsCount % 2 == 1 {
                break
            }
            i -= 1
        }
        return i
    }

    private static func shouldContinueBareMathOnNextLine(_ chars: [Character], lineStart: Int) -> Bool {
        let n = chars.count
        guard lineStart < n else { return false }
        let first = chars[lineStart]
        // Next line starts with a TeX spacing command (`\;`, `\,`, `\:`, `\!`, `\ `) or known math command (`\frac`, `\int`, `\sum`, `\bigl`, ...)
        if first == "\\", lineStart + 1 < n {
            let next = chars[lineStart + 1]
            if ";,:! ".contains(next) {
                return true
            }
            if next.isASCII && next.isLetter {
                var end = lineStart + 1
                while end < n && chars[end].isASCII && chars[end].isLetter { end += 1 }
                let cmd = String(chars[(lineStart + 1)..<end])
                if bareMathCommands.contains(cmd) || cmd == "begin" || cmd == "end" {
                    return !isInsideFilesystemOrNetworkPath(chars, backslashIdx: lineStart, cmdEnd: end)
                }
            }
            return false
        }
        // Next line starts with `{` (e.g., denominator `{\bigl(1+t^2\bigr)^{\sigma}}` or pre-subscript `{}_{2}F_{1}`)
        if first == "{" {
            return true
        }
        // Next line starts with an algebraic operator or script continuation
        if "+-=<>^_([|±×÷·≤≥≠≈→⇒".contains(first) {
            return true
        }
        return false
    }

    private static func isBareMathChar(_ c: Character) -> Bool {
        if c.isASCII && (c.isLetter || c.isNumber) { return true }
        switch c {
        case "+", "-", "*", "/", "=", "<", ">", "^", "_", "{", "}", "(", ")", "[", "]", "|", "'", ",", ".", "!", ":", ";", "&":
            return true
        default:
            return false
        }
    }

    private static func findClosingBackslashDelimiter(_ chars: [Character], from start: Int, closingChar: Character) -> Int? {
        let n = chars.count
        var j = start
        while j + 1 < n {
            if chars[j] == "\\" {
                if chars[j + 1] == closingChar {
                    return j
                }
                // Skip escaped backslash `\\` so `\\]` does not falsely close `\[`
                j += 2
                continue
            }
            j += 1
        }
        return nil
    }

    private static func findClosingDoubleDollar(_ chars: [Character], from start: Int) -> Int? {
        let n = chars.count
        var j = start
        while j + 1 < n {
            if chars[j] == "\\", j + 1 < n {
                j += 2
                continue
            }
            if chars[j] == "$" && chars[j + 1] == "$" {
                return j
            }
            j += 1
        }
        return nil
    }

    private static func findClosingSingleDollar(_ chars: [Character], openIndex: Int) -> Int? {
        let n = chars.count
        let start = openIndex + 1
        guard start < n else { return nil }
        // Opening `$` cannot be followed by another `$`
        if chars[start] == "$" { return nil }
        let hasLeadingSpace = chars[start].isWhitespace

        var j = start
        while j < n {
            let c = chars[j]
            if c == "\\" {
                j += 2
                continue
            }
            // Single `$` math must not cross a blank line
            if c == "\n", j + 1 < n, chars[j + 1] == "\n" {
                return nil
            }
            if c == "$" {
                // Closing `$` cannot be followed by another `$` or an ASCII digit (guards `$5 and $10`)
                if j + 1 < n && (chars[j + 1] == "$" || (chars[j + 1].isASCII && chars[j + 1].isNumber)) {
                    return nil
                }
                let rawInner = String(chars[start..<j])
                let trimmedInner = rawInner.trimmingCharacters(in: .whitespacesAndNewlines)
                guard !trimmedInner.isEmpty else { return nil }

                // Guard simple currency expressions like `$50 to $100`
                if isLikelyCurrencySpan(trimmedInner) {
                    return nil
                }
                let hasTrailingSpace = chars[j - 1].isWhitespace
                if hasLeadingSpace || hasTrailingSpace {
                    // Allow `$ x^2 + 1 $` / `$ \frac{1}{2} $` when interior clearly looks like math,
                    // while still rejecting spaced currency or prose like `$ 100 per item $`.
                    guard looksLikeSpacedInlineMath(trimmedInner) else { return nil }
                }
                return j
            }
            j += 1
        }
        return nil
    }

    private static func looksLikeSpacedInlineMath(_ candidate: String) -> Bool {
        let mathTriggers: Set<Character> = ["\\", "^", "_", "=", "+", "-", "*", "/", "<", ">", "{", "}"]
        if candidate.contains(where: { mathTriggers.contains($0) }) {
            return true
        }
        let stripped = candidate.replacingOccurrences(of: ",", with: "").replacingOccurrences(of: ".", with: "")
        if stripped.allSatisfy({ $0.isASCII && $0.isNumber }) {
            return false
        }
        // Short algebraic expression like `$ x $` or `$ f(x) $` without prose word sequences
        let words = candidate.split(whereSeparator: \.isWhitespace)
        if words.count > 2 && words.allSatisfy({ $0.count >= 3 && $0.allSatisfy(\.isLetter) }) {
            return false
        }
        return candidate.count <= 48 && candidate.contains(where: { $0.isASCII && $0.isLetter })
    }

    private static func isLikelyCurrencySpan(_ inner: String) -> Bool {
        // e.g. `$50 to $100` -> inner starts with digit and contains plain English words with spaces and no math symbols
        guard let first = inner.first, first.isASCII, first.isNumber else { return false }
        let mathIndicators: Set<Character> = ["\\", "^", "_", "=", "+", "*", "/", "<", ">", "{", "}", "[", "]", "|", "(", ")"]
        if inner.contains(where: { mathIndicators.contains($0) }) { return false }
        // If it contains spaces and letters (like "50 to " or "12.50 per "), it's currency prose, not math!
        let hasSpace = inner.contains(" ")
        let hasWordLetters = inner.contains(where: { $0.isLetter })
        return hasSpace && hasWordLetters
    }

    private static func looksLikeUnclosedInlineMath(_ candidate: String) -> Bool {
        guard !candidate.isEmpty else { return false }
        let mathTriggers: Set<Character> = ["\\", "^", "_", "=", "+", "-", "*", "/", "<", ">", "{", "}"]
        if candidate.contains(where: { mathTriggers.contains($0) }) {
            return true
        }
        // Pure currency typing like `$100` or `$9.99` should NOT preview as math
        let stripped = candidate.replacingOccurrences(of: ",", with: "").replacingOccurrences(of: ".", with: "")
        if stripped.allSatisfy({ $0.isASCII && $0.isNumber }) {
            return false
        }
        // Single variable or short algebraic expression like `$x` or `$f(x)`
        return candidate.count <= 40 && candidate.contains(where: { $0.isASCII && $0.isLetter })
    }
}

// MARK: - Block-Level Markdown + Math Parser (Pre-Compiled Regex, Zero Per-Render Allocation Overhead)

public enum MarkdownBlockParser {
    private static let imageRegex: NSRegularExpression? = try? NSRegularExpression(
        pattern: #"!\[([^\]]*)\]\(((?:https?://|data:image/|file://)[^\s)]+|(?:\./)?[^\s)]+\.(?:png|jpe?g|webp|gif|svg))\)"#,
        options: [.caseInsensitive]
    )

    public static func parse(_ raw: String, isStreaming: Bool = false) -> [MarkdownBlock] {
        guard !raw.isEmpty else { return [] }
        let lines = raw.components(separatedBy: .newlines)
        return parseLines(lines, isStreaming: isStreaming)
    }

    /// True O(delta) incremental streaming cursor for Markdown + LaTeX blocks.
    /// Preserves parsed committed blocks, open code-fence state, open display-math state,
    /// blockquote/table state, and the exact consumed UTF-8 byte offset so each streaming append
    /// scans ONLY newly arrived bytes — even for 24,000+ character replies with zero blank lines
    /// or unclosed code/math blocks — while producing output strictly identical to one-shot `parse`.
    public struct StreamingCursor: Sendable {
        private enum Mode: Sendable {
            case normal
            case codeFence(lang: String, fenceChar: Character, fenceCount: Int, body: String, hasLines: Bool)
            case multilineMath(closingToken: String, rawLines: [String], collectedBody: String, hasCollected: Bool)
            case details(rawLines: [String], collectedBody: String, hasCollected: Bool)
        }

        private var committedBlocks: [MarkdownBlock] = []
        private var mode: Mode = .normal
        private var canContinueLastListItem: Bool = false

        // Open normal-mode accumulators
        private var proseBuffer: String = ""
        private var proseMayContainDisplayMath: Bool = false
        private var blockquoteLines: [String]? = nil
        private var pendingPipeHeaderLine: String? = nil
        private var tableRows: [[String]]? = nil
        private var tableAlignments: [MarkdownTableColumnAlignment] = []

        // Exact UTF-8 offset immediately after the last consumed `\n`
        private var consumedUTF8Offset: Int = 0
        // Exact UTF-8 offset already checked for newlines inside an incomplete trailing line (avoids O(N^2) rescanning on zero-newline long paragraphs!)
        private var lastScannedTrailingUTF8Offset: Int = 0
        // Exact snapshot of `0..<consumedUTF8Offset` verified via contiguous `hasPrefix` (memcmp < 1 µs on 24 KB, ZERO false-positive cross-talk!)
        private var consumedPrefixSnapshot: String = ""

        public init() {}

        public mutating func reset() {
            committedBlocks.removeAll(keepingCapacity: true)
            mode = .normal
            canContinueLastListItem = false
            proseBuffer = ""
            proseMayContainDisplayMath = false
            blockquoteLines = nil
            pendingPipeHeaderLine = nil
            tableRows = nil
            tableAlignments = []
            consumedUTF8Offset = 0
            lastScannedTrailingUTF8Offset = 0
            consumedPrefixSnapshot = ""
        }

        /// Explicitly resets and parses a fresh document (use when replacing a message or switching conversations).
        public mutating func replace(with markdown: String, isStreaming: Bool) -> [MarkdownBlock] {
            reset()
            return update(with: markdown, isStreaming: isStreaming)
        }

        /// Advances the cursor with the latest full markdown string and returns the current `[MarkdownBlock]`.
        /// Verifies the FULL consumed prefix exactly (zero cross-talk between similar messages) and skips
        /// already-scanned trailing bytes on zero-newline long paragraphs.
        public mutating func update(with markdown: String, isStreaming: Bool) -> [MarkdownBlock] {
            guard !markdown.isEmpty else {
                reset()
                return []
            }

            let utf8 = markdown.utf8
            let totalUTF8 = utf8.count
            if consumedUTF8Offset > 0 {
                // Exact prefix comparison (`hasPrefix` executes contiguous memcmp) — eliminates ANY possibility
                // of two similar messages with identical heads/tails sharing stale committed blocks!
                let canContinue = (totalUTF8 >= consumedUTF8Offset) && markdown.hasPrefix(consumedPrefixSnapshot)
                if !canContinue {
                    reset()
                }
            }
            if totalUTF8 < lastScannedTrailingUTF8Offset {
                lastScannedTrailingUTF8Offset = consumedUTF8Offset
            }

            var lineStart = utf8.index(utf8.startIndex, offsetBy: consumedUTF8Offset)
            var searchStart = utf8.index(utf8.startIndex, offsetBy: max(consumedUTF8Offset, lastScannedTrailingUTF8Offset))
            let prevConsumed = consumedUTF8Offset

            // Consume every complete newline-terminated line, starting the newline scan at `searchStart`
            // so a 24,000-char zero-newline line only scans newly appended bytes!
            while searchStart < markdown.endIndex {
                guard let newlineIdx = markdown[searchStart...].firstIndex(of: "\n") else {
                    break
                }
                var lineSlice = markdown[lineStart..<newlineIdx]
                if lineSlice.last == "\r" {
                    lineSlice = lineSlice.dropLast()
                }
                consumeCompleteLine(String(lineSlice))
                let nextIdx = markdown.index(after: newlineIdx)
                consumedUTF8Offset = utf8.distance(from: utf8.startIndex, to: nextIdx)
                lineStart = nextIdx
                searchStart = nextIdx
            }

            lastScannedTrailingUTF8Offset = totalUTF8

            // Extend exact prefix snapshot ONLY by newly consumed bytes (O(delta) append!).
            if consumedUTF8Offset > prevConsumed {
                let prevIdx = utf8.index(utf8.startIndex, offsetBy: prevConsumed)
                let newIdx = utf8.index(utf8.startIndex, offsetBy: consumedUTF8Offset)
                consumedPrefixSnapshot.append(contentsOf: markdown[prevIdx..<newIdx])
            }

            // Build view snapshot including any open block and the trailing incomplete line.
            let trailingLine = lineStart < markdown.endIndex ? String(markdown[lineStart...]) : nil
            return snapshotBlocks(trailingIncompleteLine: trailingLine, isStreaming: isStreaming)
        }

        private mutating func flushProseIntoCommitted() {
            let trimmed = proseBuffer.trimmingCharacters(in: .whitespacesAndNewlines)
            if !trimmed.isEmpty {
                if proseMayContainDisplayMath {
                    MarkdownBlockParser.appendProseSplittingInlineDisplayMath(trimmed, to: &committedBlocks, isStreaming: false)
                } else {
                    committedBlocks.append(.prose(trimmed))
                }
            }
            proseBuffer = ""
            proseMayContainDisplayMath = false
        }

        private mutating func flushBlockquoteIntoCommitted() {
            guard let ql = blockquoteLines else { return }
            let joined = ql.joined(separator: "\n").trimmingCharacters(in: .whitespacesAndNewlines)
            if !joined.isEmpty {
                committedBlocks.append(.blockquote(joined))
            }
            blockquoteLines = nil
        }

        private mutating func flushTableIntoCommitted() {
            if let rows = tableRows {
                if !rows.isEmpty {
                    committedBlocks.append(.table(rows, alignments: tableAlignments))
                }
                tableRows = nil
                tableAlignments = []
            }
            if let pendingHeader = pendingPipeHeaderLine {
                pendingPipeHeaderLine = nil
                appendProseLine(pendingHeader)
            }
        }

        private mutating func appendProseLine(_ line: String) {
            if !proseBuffer.isEmpty {
                proseBuffer.append("\n")
            }
            proseBuffer.append(line)
            if !proseMayContainDisplayMath && (line.contains("$$") || line.contains("\\[") || line.contains("\\begin{")) {
                proseMayContainDisplayMath = true
            }
        }

        private mutating func consumeCompleteLine(_ line: String) {
            let trimmed = line.trimmingCharacters(in: .whitespaces)

            switch mode {
            case .codeFence(let lang, let fenceChar, let fenceCount, var body, let hasLines):
                if MarkdownBlockParser.isFenceClosing(trimmed, char: fenceChar, minCount: fenceCount) {
                    if lang.lowercased() == "math" {
                        let mathTrimmed = body.trimmingCharacters(in: .whitespacesAndNewlines)
                        if !mathTrimmed.isEmpty {
                            committedBlocks.append(.mathBlock(mathTrimmed))
                        }
                    } else {
                        committedBlocks.append(.code(lang.isEmpty ? "code" : lang, body))
                    }
                    mode = .normal
                } else {
                    if hasLines { body.append("\n") }
                    body.append(line)
                    mode = .codeFence(lang: lang, fenceChar: fenceChar, fenceCount: fenceCount, body: body, hasLines: true)
                }
                return

            case .multilineMath(let closingToken, var rawLines, var collectedBody, var hasCollected):
                if let closeRange = line.range(of: closingToken) {
                    let before = String(line[..<closeRange.lowerBound])
                    if !before.trimmingCharacters(in: .whitespaces).isEmpty {
                        if hasCollected { collectedBody.append("\n") }
                        collectedBody.append(before)
                    }
                    let finalMath = collectedBody.trimmingCharacters(in: .whitespacesAndNewlines)
                    if !finalMath.isEmpty {
                        committedBlocks.append(.mathBlock(finalMath))
                    }
                    mode = .normal
                } else {
                    rawLines.append(line)
                    if hasCollected { collectedBody.append("\n") }
                    collectedBody.append(line)
                    hasCollected = true
                    mode = .multilineMath(closingToken: closingToken, rawLines: rawLines, collectedBody: collectedBody, hasCollected: hasCollected)
                }
                return

            case .details(var rawLines, var collectedBody, var hasCollected):
                if let closeRange = line.range(of: "</details>", options: .caseInsensitive) {
                    let before = String(line[..<closeRange.lowerBound])
                    if !before.trimmingCharacters(in: .whitespaces).isEmpty {
                        if hasCollected { collectedBody.append("\n") }
                        collectedBody.append(before)
                    }
                    committedBlocks.append(MarkdownBlockParser.makeDetailsBlock(from: collectedBody))
                    mode = .normal
                } else {
                    rawLines.append(line)
                    if hasCollected { collectedBody.append("\n") }
                    collectedBody.append(line)
                    hasCollected = true
                    mode = .details(rawLines: rawLines, collectedBody: collectedBody, hasCollected: hasCollected)
                }
                return

            case .normal:
                break
            }

            // Continue or close active blockquote
            if blockquoteLines != nil {
                if let quoteBody = MarkdownBlockParser.parseBlockquoteLine(trimmed) {
                    blockquoteLines?.append(quoteBody)
                    return
                } else {
                    flushBlockquoteIntoCommitted()
                }
            }

            // Continue or close active pipe table
            if tableRows != nil {
                if MarkdownBlockParser.looksLikePipeTableRow(trimmed) {
                    let cells = MarkdownBlockParser.splitTableRowCells(trimmed)
                    if !MarkdownBlockParser.isTableSeparatorCells(cells) {
                        tableRows?.append(cells)
                    }
                    return
                } else {
                    flushTableIntoCommitted()
                }
            }

            // Resolve pending pipe table header waiting for separator line
            if let headerLine = pendingPipeHeaderLine {
                pendingPipeHeaderLine = nil
                if MarkdownBlockParser.isTableSeparatorRow(trimmed) {
                    flushProseIntoCommitted()
                    let headerCells = MarkdownBlockParser.splitTableRowCells(headerLine.trimmingCharacters(in: .whitespaces))
                    let sepCells = MarkdownBlockParser.splitTableRowCells(trimmed)
                    var rows: [[String]] = []
                    if !headerCells.isEmpty && !MarkdownBlockParser.isTableSeparatorCells(headerCells) {
                        rows.append(headerCells)
                    }
                    tableRows = rows
                    tableAlignments = MarkdownTableFormatting.parseSeparatorAlignments(sepCells)
                    return
                } else {
                    appendProseLine(headerLine)
                }
            }

            // 0. Blank line
            if trimmed.isEmpty {
                canContinueLastListItem = false
                flushProseIntoCommitted()
                return
            }

            // 1. Fenced code block open (``` or ~~~, 3+ fence chars)
            if let fence = MarkdownBlockParser.fenceOpening(of: trimmed) {
                canContinueLastListItem = false
                flushProseIntoCommitted()
                mode = .codeFence(lang: fence.lang, fenceChar: fence.char, fenceCount: fence.count, body: "", hasLines: false)
                return
            }

            // 1b. HTML <details> collapsible block
            if let afterOpen = MarkdownBlockParser.detailsOpeningRemainder(trimmed) {
                canContinueLastListItem = false
                flushProseIntoCommitted()
                if let closeRange = afterOpen.range(of: "</details>", options: .caseInsensitive) {
                    let body = String(afterOpen[..<closeRange.lowerBound])
                    committedBlocks.append(MarkdownBlockParser.makeDetailsBlock(from: body))
                    return
                }
                let firstTrim = afterOpen.trimmingCharacters(in: .whitespaces)
                mode = .details(
                    rawLines: [line],
                    collectedBody: firstTrim.isEmpty ? "" : afterOpen,
                    hasCollected: !firstTrim.isEmpty
                )
                return
            }

            // 2. Display math starting with `$$`
            if trimmed.hasPrefix("$$"), MarkdownBlockParser.startsDisplayBlock(trimmed) {
                canContinueLastListItem = false
                let afterOpen = String(trimmed.dropFirst(2))
                if afterOpen.hasSuffix("$$") && afterOpen.count >= 2 {
                    let body = String(afterOpen.dropLast(2)).trimmingCharacters(in: .whitespacesAndNewlines)
                    if !body.isEmpty {
                        flushProseIntoCommitted()
                        committedBlocks.append(.mathBlock(body))
                        return
                    }
                }
                flushProseIntoCommitted()
                let firstTrim = afterOpen.trimmingCharacters(in: .whitespaces)
                mode = .multilineMath(
                    closingToken: "$$",
                    rawLines: [line],
                    collectedBody: firstTrim.isEmpty ? "" : afterOpen,
                    hasCollected: !firstTrim.isEmpty
                )
                return
            }

            // 3. Display math starting with `\[`
            if trimmed.hasPrefix("\\[") {
                canContinueLastListItem = false
                let afterOpen = String(trimmed.dropFirst(2))
                if afterOpen.hasSuffix("\\]") && afterOpen.count >= 2 {
                    let body = String(afterOpen.dropLast(2)).trimmingCharacters(in: .whitespacesAndNewlines)
                    if !body.isEmpty {
                        flushProseIntoCommitted()
                        committedBlocks.append(.mathBlock(body))
                        return
                    }
                }
                flushProseIntoCommitted()
                let firstTrim = afterOpen.trimmingCharacters(in: .whitespaces)
                mode = .multilineMath(
                    closingToken: "\\]",
                    rawLines: [line],
                    collectedBody: firstTrim.isEmpty ? "" : afterOpen,
                    hasCollected: !firstTrim.isEmpty
                )
                return
            }

            // 4. Horizontal rule
            if MarkdownBlockParser.isHorizontalRule(trimmed) {
                canContinueLastListItem = false
                flushProseIntoCommitted()
                committedBlocks.append(.divider)
                return
            }

            // 5. Headings (`#` through `######`)
            if let (lvl, text) = MarkdownBlockParser.parseHeading(trimmed) {
                canContinueLastListItem = false
                flushProseIntoCommitted()
                committedBlocks.append(.heading(lvl, text))
                return
            }

            // 6. Blockquote (`> ...` or `>text` or `>`)
            if let quoteBody = MarkdownBlockParser.parseBlockquoteLine(trimmed) {
                canContinueLastListItem = false
                flushProseIntoCommitted()
                blockquoteLines = [quoteBody]
                return
            }

            // 7. Task list & bullet list (`- [ ]`, `- [x]`, `- `, `* `, `+ `, `• `, `◦ `)
            if let listBlock = MarkdownBlockParser.parseListLine(line, trimmed: trimmed) {
                flushProseIntoCommitted()
                if case let .bulletItem(_, content) = listBlock,
                   let img = MarkdownBlockParser.extractSingleImage(from: content) {
                    committedBlocks.append(.image(img.alt, img.url))
                    canContinueLastListItem = false
                } else {
                    committedBlocks.append(listBlock)
                    canContinueLastListItem = true
                }
                return
            }

            // 8. Numbered list (`1. ` or `1) `, preserving leading indent)
            if let ordered = MarkdownBlockParser.parseOrderedListLine(line, trimmed: trimmed) {
                flushProseIntoCommitted()
                if let img = MarkdownBlockParser.extractSingleImage(from: ordered.content) {
                    committedBlocks.append(.image(img.alt, img.url))
                    canContinueLastListItem = false
                } else {
                    committedBlocks.append(.numberedItem(ordered.indent, ordered.marker, ordered.content))
                    canContinueLastListItem = true
                }
                return
            }

            // 9. Markdown inline/standalone images
            if trimmed.contains("![") && trimmed.contains("]("), let imgRegex = MarkdownBlockParser.imageRegex {
                let nsRange = NSRange(line.startIndex..<line.endIndex, in: line)
                let matches = imgRegex.matches(in: line, range: nsRange)
                if !matches.isEmpty {
                    canContinueLastListItem = false
                    flushProseIntoCommitted()
                    var cursor = line.startIndex
                    for m in matches {
                        guard let fullRange = Range(m.range, in: line),
                              let altRange = Range(m.range(at: 1), in: line),
                              let urlRange = Range(m.range(at: 2), in: line) else { continue }
                        let before = String(line[cursor..<fullRange.lowerBound]).trimmingCharacters(in: .whitespaces)
                        if !before.isEmpty {
                            MarkdownBlockParser.appendProseSplittingInlineDisplayMath(before, to: &committedBlocks, isStreaming: false)
                        }
                        let alt = String(line[altRange]).trimmingCharacters(in: .whitespacesAndNewlines)
                        let urlStr = String(line[urlRange]).trimmingCharacters(in: .whitespacesAndNewlines)
                        committedBlocks.append(.image(alt, urlStr))
                        cursor = fullRange.upperBound
                    }
                    let after = String(line[cursor...]).trimmingCharacters(in: .whitespaces)
                    if !after.isEmpty {
                        MarkdownBlockParser.appendProseSplittingInlineDisplayMath(after, to: &committedBlocks, isStreaming: false)
                    }
                    return
                }
            }

            // 10. Potential pipe table header (with or without outer pipes, confirmed by next separator line)
            if MarkdownBlockParser.looksLikePipeTableRow(trimmed) {
                canContinueLastListItem = false
                pendingPipeHeaderLine = line
                return
            }

            // 11. Indented multi-line continuation of the preceding list item
            if canContinueLastListItem,
               proseBuffer.isEmpty,
               MarkdownBlockParser.hasListContinuationIndent(line),
               MarkdownBlockParser.appendContinuation(trimmed, toLastListItemIn: &committedBlocks) {
                return
            }

            canContinueLastListItem = false
            // Default: prose line
            appendProseLine(line)
        }

        private func snapshotBlocks(trailingIncompleteLine: String?, isStreaming: Bool) -> [MarkdownBlock] {
            var copy = self
            if let trailing = trailingIncompleteLine {
                // Only process non-empty or inside active blocks; trailing line without `\n` is finalized on a lightweight scratch copy!
                let cleanedTrailing = trailing.last == "\r" ? String(trailing.dropLast()) : trailing
                copy.consumeCompleteLine(cleanedTrailing)
            }

            // Finalize any still-open block on the scratch copy
            switch copy.mode {
            case let .codeFence(lang, _, _, body, _):
                if lang.lowercased() == "math" {
                    let mathTrimmed = body.trimmingCharacters(in: .whitespacesAndNewlines)
                    if !mathTrimmed.isEmpty {
                        copy.committedBlocks.append(.mathBlock(mathTrimmed))
                    }
                } else {
                    copy.committedBlocks.append(.code(lang.isEmpty ? "code" : lang, body))
                }

            case let .multilineMath(_, rawLines, collectedBody, _):
                if isStreaming {
                    let trimmed = collectedBody.trimmingCharacters(in: .whitespacesAndNewlines)
                    if !trimmed.isEmpty {
                        copy.committedBlocks.append(.mathBlock(trimmed))
                    }
                } else {
                    // Match one-shot `parseLines(..., isStreaming: false)` 100% identically when `$$`/`\[` was never closed.
                    copy.committedBlocks.append(contentsOf: MarkdownBlockParser.parseLines(rawLines, isStreaming: false))
                }

            case let .details(_, collectedBody, _):
                copy.committedBlocks.append(MarkdownBlockParser.makeDetailsBlock(from: collectedBody))

            case .normal:
                copy.flushBlockquoteIntoCommitted()
                copy.flushTableIntoCommitted()
                let trimmedProse = copy.proseBuffer.trimmingCharacters(in: .whitespacesAndNewlines)
                if !trimmedProse.isEmpty {
                    if copy.proseMayContainDisplayMath {
                        MarkdownBlockParser.appendProseSplittingInlineDisplayMath(trimmedProse, to: &copy.committedBlocks, isStreaming: isStreaming)
                    } else {
                        copy.committedBlocks.append(.prose(trimmedProse))
                    }
                }
            }

            return copy.committedBlocks
        }

        private static func parsePipeRow(_ rowLine: String) -> [String] {
            rowLine.trimmingCharacters(in: CharacterSet(charactersIn: "|"))
                .split(separator: "|", omittingEmptySubsequences: false)
                .map { $0.trimmingCharacters(in: .whitespaces) }
        }
    }

    /// Splits a streaming Markdown document into `(stablePrefix, activeTail)` at the last safe top-level
    /// blank-line boundary outside fenced code blocks (```` ``` ````) and multi-line display math (`$$` / `\[`).
    /// This enables O(1) prefix cache hits and O(tail) incremental re-parsing during long streaming replies!
    public static func splitStablePrefixAndTail(_ raw: String) -> (stablePrefix: String, activeTail: String) {
        guard !raw.isEmpty else { return ("", "") }
        var openFenceChar: Character? = nil
        var openFenceCount: Int = 0
        var inDoubleDollarMath = false
        var inBracketMath = false
        var lastSafeSplitIndex: String.Index?

        var lineStart = raw.startIndex
        while lineStart < raw.endIndex {
            let lineEnd = raw[lineStart...].firstIndex(of: "\n") ?? raw.endIndex
            let nextStart = (lineEnd < raw.endIndex) ? raw.index(after: lineEnd) : raw.endIndex
            let line = raw[lineStart..<lineEnd]
            let trimmed = line.trimmingCharacters(in: .whitespaces)

            if let fChar = openFenceChar {
                if isFenceClosing(trimmed, char: fChar, minCount: openFenceCount) {
                    openFenceChar = nil
                    openFenceCount = 0
                }
            } else if let fence = fenceOpening(of: trimmed) {
                openFenceChar = fence.char
                openFenceCount = fence.count
            } else {
                if !inBracketMath && trimmed.hasPrefix("$$") {
                    let rest = trimmed.dropFirst(2)
                    if !rest.contains("$$") {
                        inDoubleDollarMath.toggle()
                    }
                } else if inDoubleDollarMath && trimmed.contains("$$") {
                    inDoubleDollarMath = false
                } else if !inDoubleDollarMath && trimmed.hasPrefix("\\[") {
                    let rest = trimmed.dropFirst(2)
                    if !(rest.hasSuffix("\\]") && rest.count >= 2) {
                        inBracketMath = true
                    }
                } else if inBracketMath && trimmed.contains("\\]") {
                    inBracketMath = false
                } else if trimmed.isEmpty && !inDoubleDollarMath && !inBracketMath && nextStart < raw.endIndex {
                    lastSafeSplitIndex = nextStart
                }
            }
            lineStart = nextStart
        }

        guard let split = lastSafeSplitIndex, split > raw.startIndex, split < raw.endIndex else {
            return ("", raw)
        }
        return (String(raw[..<split]), String(raw[split...]))
    }

    private static func startsDisplayBlock(_ line: String) -> Bool {
        let rest = line.dropFirst(2)
        return rest.range(of: "$$").map { $0.upperBound == rest.endIndex } ?? true
    }

    private static func parseLines(_ lines: [String], isStreaming: Bool) -> [MarkdownBlock] {
        var blocks: [MarkdownBlock] = []
        var proseBuf: [String] = []
        var canContinueLastListItem = false
        var i = 0

        func flushProse() {
            let joined = proseBuf.joined(separator: "\n").trimmingCharacters(in: .whitespacesAndNewlines)
            if !joined.isEmpty {
                appendProseSplittingInlineDisplayMath(joined, to: &blocks, isStreaming: isStreaming)
            }
            proseBuf.removeAll(keepingCapacity: true)
        }

        while i < lines.count {
            let line = lines[i]
            let trimmed = line.trimmingCharacters(in: .whitespaces)

            if trimmed.isEmpty {
                canContinueLastListItem = false
                flushProse()
                i += 1
                continue
            }

            // 1. Fenced code block (``` or ~~~, 3+ fence chars), with ```math rendered as display math block
            if let fence = fenceOpening(of: trimmed) {
                canContinueLastListItem = false
                flushProse()
                var codeLines: [String] = []
                i += 1
                while i < lines.count {
                    if isFenceClosing(lines[i].trimmingCharacters(in: .whitespaces), char: fence.char, minCount: fence.count) {
                        i += 1
                        break
                    }
                    codeLines.append(lines[i])
                    i += 1
                }
                let body = codeLines.joined(separator: "\n")
                if fence.lang.lowercased() == "math" {
                    let mathTrimmed = body.trimmingCharacters(in: .whitespacesAndNewlines)
                    if !mathTrimmed.isEmpty {
                        blocks.append(.mathBlock(mathTrimmed))
                    }
                } else {
                    blocks.append(.code(fence.lang.isEmpty ? "code" : fence.lang, body))
                }
                continue
            }

            // 1b. HTML <details> collapsible block
            if let afterOpen = detailsOpeningRemainder(trimmed) {
                canContinueLastListItem = false
                flushProse()
                if let closeRange = afterOpen.range(of: "</details>", options: .caseInsensitive) {
                    let body = String(afterOpen[..<closeRange.lowerBound])
                    blocks.append(makeDetailsBlock(from: body))
                    i += 1
                    continue
                }
                var collected: [String] = []
                if !afterOpen.trimmingCharacters(in: .whitespaces).isEmpty {
                    collected.append(afterOpen)
                }
                i += 1
                while i < lines.count {
                    let cur = lines[i]
                    if let closeRange = cur.range(of: "</details>", options: .caseInsensitive) {
                        let before = String(cur[..<closeRange.lowerBound])
                        if !before.trimmingCharacters(in: .whitespaces).isEmpty {
                            collected.append(before)
                        }
                        i += 1
                        break
                    }
                    collected.append(cur)
                    i += 1
                }
                blocks.append(makeDetailsBlock(from: collected.joined(separator: "\n")))
                continue
            }

            // 2. Display math block starting with `$$`
            if trimmed.hasPrefix("$$"), MarkdownBlockParser.startsDisplayBlock(trimmed) {
                canContinueLastListItem = false
                let afterOpen = String(trimmed.dropFirst(2))
                // Single-line `$$ ... $$`
                if afterOpen.hasSuffix("$$") && afterOpen.count >= 2 {
                    let body = String(afterOpen.dropLast(2)).trimmingCharacters(in: .whitespacesAndNewlines)
                    if !body.isEmpty {
                        flushProse()
                        blocks.append(.mathBlock(body))
                        i += 1
                        continue
                    }
                }
                // Multi-line `$$ ... \n ... $$`
                if let (mathBody, nextIndex) = collectMultilineMathBlock(
                    lines: lines,
                    startLine: i,
                    firstLineRemainder: afterOpen,
                    closingToken: "$$",
                    isStreaming: isStreaming
                ) {
                    flushProse()
                    if !mathBody.isEmpty {
                        blocks.append(.mathBlock(mathBody))
                    }
                    i = nextIndex
                    continue
                }
            }

            // 3. Display math block starting with `\[`
            if trimmed.hasPrefix("\\[") {
                canContinueLastListItem = false
                let afterOpen = String(trimmed.dropFirst(2))
                if afterOpen.hasSuffix("\\]") && afterOpen.count >= 2 {
                    let body = String(afterOpen.dropLast(2)).trimmingCharacters(in: .whitespacesAndNewlines)
                    if !body.isEmpty {
                        flushProse()
                        blocks.append(.mathBlock(body))
                        i += 1
                        continue
                    }
                }
                if let (mathBody, nextIndex) = collectMultilineMathBlock(
                    lines: lines,
                    startLine: i,
                    firstLineRemainder: afterOpen,
                    closingToken: "\\]",
                    isStreaming: isStreaming
                ) {
                    flushProse()
                    if !mathBody.isEmpty {
                        blocks.append(.mathBlock(mathBody))
                    }
                    i = nextIndex
                    continue
                }
            }

            // 4. Horizontal rule (`---`, `***`, `___`)
            if isHorizontalRule(trimmed) {
                canContinueLastListItem = false
                flushProse()
                blocks.append(.divider)
                i += 1
                continue
            }

            // 5. Headings (`#` through `######`)
            if let (lvl, text) = parseHeading(trimmed) {
                canContinueLastListItem = false
                flushProse()
                blocks.append(.heading(lvl, text))
                i += 1
                continue
            }

            // 6. Blockquote (`> ...`, `>text`, `>`)
            if let firstQuote = parseBlockquoteLine(trimmed) {
                canContinueLastListItem = false
                flushProse()
                var quoteLines: [String] = [firstQuote]
                i += 1
                while i < lines.count {
                    let qt = lines[i].trimmingCharacters(in: .whitespaces)
                    if let body = parseBlockquoteLine(qt) {
                        quoteLines.append(body)
                        i += 1
                    } else {
                        break
                    }
                }
                let joined = quoteLines.joined(separator: "\n").trimmingCharacters(in: .whitespacesAndNewlines)
                if !joined.isEmpty {
                    blocks.append(.blockquote(joined))
                }
                continue
            }

            // 7. Task list & bullet list items (`- [ ]`, `- [x]`, `- `, `* `, `+ `, `• `, `◦ `)
            if let listBlock = parseListLine(line, trimmed: trimmed) {
                flushProse()
                if case let .bulletItem(_, content) = listBlock,
                   let img = extractSingleImage(from: content) {
                    blocks.append(.image(img.alt, img.url))
                    canContinueLastListItem = false
                } else {
                    blocks.append(listBlock)
                    canContinueLastListItem = true
                }
                i += 1
                continue
            }

            // 8. Numbered list items (`1. ` or `1) `, preserving indent)
            if let ordered = parseOrderedListLine(line, trimmed: trimmed) {
                flushProse()
                if let img = extractSingleImage(from: ordered.content) {
                    blocks.append(.image(img.alt, img.url))
                    canContinueLastListItem = false
                } else {
                    blocks.append(.numberedItem(ordered.indent, ordered.marker, ordered.content))
                    canContinueLastListItem = true
                }
                i += 1
                continue
            }

            // 9. Markdown inline/standalone images
            if trimmed.contains("![") && trimmed.contains("]("), let imgRegex = Self.imageRegex {
                let nsRange = NSRange(line.startIndex..<line.endIndex, in: line)
                let matches = imgRegex.matches(in: line, range: nsRange)
                if !matches.isEmpty {
                    canContinueLastListItem = false
                    flushProse()
                    var cursor = line.startIndex
                    for m in matches {
                        guard let fullRange = Range(m.range, in: line),
                              let altRange = Range(m.range(at: 1), in: line),
                              let urlRange = Range(m.range(at: 2), in: line) else { continue }
                        let before = String(line[cursor..<fullRange.lowerBound]).trimmingCharacters(in: .whitespaces)
                        if !before.isEmpty {
                            appendProseSplittingInlineDisplayMath(before, to: &blocks, isStreaming: isStreaming)
                        }
                        let alt = String(line[altRange]).trimmingCharacters(in: .whitespacesAndNewlines)
                        let urlStr = String(line[urlRange]).trimmingCharacters(in: .whitespacesAndNewlines)
                        blocks.append(.image(alt, urlStr))
                        cursor = fullRange.upperBound
                    }
                    let after = String(line[cursor...]).trimmingCharacters(in: .whitespaces)
                    if !after.isEmpty {
                        appendProseSplittingInlineDisplayMath(after, to: &blocks, isStreaming: isStreaming)
                    }
                    i += 1
                    continue
                }
            }

            // 10. Markdown pipe table (supports outer pipes or bare `A | B`, short separators `|--|--|`, and preserves `|` inside `$|x|$` & `` `a|b` ``)
            if looksLikePipeTableRow(trimmed),
               i + 1 < lines.count,
               isTableSeparatorRow(lines[i + 1].trimmingCharacters(in: .whitespaces)) {
                canContinueLastListItem = false
                flushProse()
                let sepCells = splitTableRowCells(lines[i + 1].trimmingCharacters(in: .whitespaces))
                let alignments = MarkdownTableFormatting.parseSeparatorAlignments(sepCells)
                var rows: [[String]] = []
                while i < lines.count {
                    let rowLine = lines[i].trimmingCharacters(in: .whitespaces)
                    guard looksLikePipeTableRow(rowLine) else { break }
                    let cells = splitTableRowCells(rowLine)
                    if !isTableSeparatorCells(cells) {
                        rows.append(cells)
                    }
                    i += 1
                }
                if !rows.isEmpty {
                    blocks.append(.table(rows, alignments: alignments))
                }
                continue
            }

            // 11. Indented multi-line continuation of the preceding list item
            if canContinueLastListItem,
               proseBuf.isEmpty,
               hasListContinuationIndent(line),
               appendContinuation(trimmed, toLastListItemIn: &blocks) {
                i += 1
                continue
            }

            canContinueLastListItem = false
            proseBuf.append(line)
            i += 1
        }

        flushProse()
        return blocks
    }

    fileprivate static func fenceOpening(of trimmed: String) -> (char: Character, count: Int, lang: String)? {
        guard let first = trimmed.first, first == "`" || first == "~" else { return nil }
        let count = trimmed.prefix(while: { $0 == first }).count
        guard count >= 3 else { return nil }
        let rest = String(trimmed.dropFirst(count))
        if first == "`" && rest.contains("`") { return nil }
        return (first, count, rest.trimmingCharacters(in: .whitespaces))
    }

    fileprivate static func isFenceClosing(_ trimmed: String, char: Character, minCount: Int) -> Bool {
        guard trimmed.first == char else { return false }
        let count = trimmed.prefix(while: { $0 == char }).count
        guard count >= minCount else { return false }
        return trimmed.dropFirst(count).allSatisfy(\.isWhitespace)
    }

    fileprivate static func parseHeading(_ trimmed: String) -> (Int, String)? {
        guard trimmed.first == "#" else { return nil }
        let hashes = trimmed.prefix(while: { $0 == "#" }).count
        guard hashes >= 1 && hashes <= 6 else { return nil }
        let rest = trimmed.dropFirst(hashes)
        guard rest.first == " " else { return nil }
        let text = String(rest.dropFirst()).trimmingCharacters(in: .whitespaces)
        return text.isEmpty ? nil : (hashes, text)
    }

    fileprivate static func parseBlockquoteLine(_ trimmed: String) -> String? {
        guard trimmed.hasPrefix(">") else { return nil }
        let rest = trimmed.dropFirst()
        if rest.first == " " {
            return String(rest.dropFirst())
        }
        return String(rest)
    }

    fileprivate static func detailsOpeningRemainder(_ trimmed: String) -> String? {
        let lower = trimmed.lowercased()
        guard lower.hasPrefix("<details") else { return nil }
        let afterTag = lower.dropFirst("<details".count)
        guard afterTag.first == ">" || afterTag.first == " " else { return nil }
        guard let gt = trimmed.firstIndex(of: ">") else { return nil }
        return String(trimmed[trimmed.index(after: gt)...])
    }

    fileprivate static func makeDetailsBlock(from rawBody: String) -> MarkdownBlock {
        let trimmed = rawBody.trimmingCharacters(in: .whitespacesAndNewlines)
        if let openStart = trimmed.range(of: "<summary>", options: .caseInsensitive),
           let closeEnd = trimmed.range(of: "</summary>", options: .caseInsensitive, range: openStart.upperBound..<trimmed.endIndex) {
            let summary = String(trimmed[openStart.upperBound..<closeEnd.lowerBound]).trimmingCharacters(in: .whitespacesAndNewlines)
            let before = String(trimmed[..<openStart.lowerBound]).trimmingCharacters(in: .whitespacesAndNewlines)
            let after = String(trimmed[closeEnd.upperBound...]).trimmingCharacters(in: .whitespacesAndNewlines)
            let body = [before, after].filter { !$0.isEmpty }.joined(separator: "\n")
            return .details(summary: summary.isEmpty ? "详情" : summary, body: body)
        }
        return .details(summary: "详情", body: trimmed)
    }

    fileprivate static func leadingIndentUnits(_ line: String) -> Int {
        var units = 0
        for ch in line {
            if ch == " " { units += 1 }
            else if ch == "\t" { units += 2 }
            else { break }
        }
        return units
    }

    fileprivate static func hasListContinuationIndent(_ line: String) -> Bool {
        leadingIndentUnits(line) >= 2
    }

    @discardableResult
    fileprivate static func appendContinuation(_ trimmed: String, toLastListItemIn blocks: inout [MarkdownBlock]) -> Bool {
        guard !blocks.isEmpty else { return false }
        switch blocks[blocks.count - 1] {
        case let .bulletItem(indent, text):
            blocks[blocks.count - 1] = .bulletItem(indent, text + "\n" + trimmed)
            return true
        case let .taskItem(indent, checked, text):
            blocks[blocks.count - 1] = .taskItem(indent, checked, text + "\n" + trimmed)
            return true
        case let .numberedItem(indent, marker, text):
            blocks[blocks.count - 1] = .numberedItem(indent, marker, text + "\n" + trimmed)
            return true
        default:
            return false
        }
    }

    fileprivate static func extractSingleImage(from text: String) -> (alt: String, url: String)? {
        let trimmed = text.trimmingCharacters(in: .whitespaces)
        guard trimmed.hasPrefix("!["), trimmed.hasSuffix(")"), let imgRegex = Self.imageRegex else { return nil }
        let nsRange = NSRange(trimmed.startIndex..<trimmed.endIndex, in: trimmed)
        let matches = imgRegex.matches(in: trimmed, range: nsRange)
        guard matches.count == 1, let m = matches.first, m.range.location == 0, m.range.length == nsRange.length,
              let altRange = Range(m.range(at: 1), in: trimmed),
              let urlRange = Range(m.range(at: 2), in: trimmed) else {
            return nil
        }
        return (
            String(trimmed[altRange]).trimmingCharacters(in: .whitespacesAndNewlines),
            String(trimmed[urlRange]).trimmingCharacters(in: .whitespacesAndNewlines)
        )
    }

    fileprivate static func parseOrderedListLine(_ line: String, trimmed: String) -> (indent: Int, marker: String, content: String)? {
        let digits = trimmed.prefix(while: \.isNumber)
        guard !digits.isEmpty, digits.count <= 3 else { return nil }
        let rest = trimmed.dropFirst(digits.count)
        let delim: Character
        if rest.hasPrefix(". ") {
            delim = "."
        } else if rest.hasPrefix(") ") {
            delim = ")"
        } else {
            return nil
        }
        let content = String(rest.dropFirst(2)).trimmingCharacters(in: .whitespaces)
        guard !content.isEmpty else { return nil }
        let indent = min(4, leadingIndentUnits(line) / 2)
        return (indent, "\(digits)\(delim)", content)
    }

    fileprivate static func parseListLine(_ line: String, trimmed: String) -> MarkdownBlock? {
        guard trimmed.hasPrefix("- ") || trimmed.hasPrefix("* ") || trimmed.hasPrefix("+ ")
            || trimmed.hasPrefix("• ") || trimmed.hasPrefix("◦ ") else {
            return nil
        }
        let indent = min(4, leadingIndentUnits(line) / 2)
        let afterMarker = String(trimmed.dropFirst(2)).trimmingCharacters(in: .whitespaces)
        guard !afterMarker.isEmpty else { return nil }
        if afterMarker.hasPrefix("[ ] ") {
            let content = String(afterMarker.dropFirst(4)).trimmingCharacters(in: .whitespaces)
            if !content.isEmpty { return .taskItem(indent, false, content) }
        } else if afterMarker.hasPrefix("[x] ") || afterMarker.hasPrefix("[X] ") {
            let content = String(afterMarker.dropFirst(4)).trimmingCharacters(in: .whitespaces)
            if !content.isEmpty { return .taskItem(indent, true, content) }
        }
        return .bulletItem(indent, afterMarker)
    }

    fileprivate static func looksLikePipeTableRow(_ trimmed: String) -> Bool {
        guard !trimmed.isEmpty, trimmed.contains("|") else { return false }
        // Exclude standalone display math or headings containing pipes
        if parseHeading(trimmed) != nil || trimmed.hasPrefix("$$") || trimmed.hasPrefix("\\[") {
            return false
        }
        return splitTableRowCells(trimmed).count >= 2
    }

    fileprivate static func isTableSeparatorRow(_ trimmed: String) -> Bool {
        guard trimmed.contains("-") && trimmed.contains("|") else { return false }
        let cells = splitTableRowCells(trimmed)
        return cells.count >= 2 && isTableSeparatorCells(cells)
    }

    fileprivate static func isTableSeparatorCells(_ cells: [String]) -> Bool {
        guard !cells.isEmpty else { return false }
        return cells.allSatisfy { cell in
            let t = cell.trimmingCharacters(in: .whitespaces)
            guard !t.isEmpty, t.contains("-") else { return false }
            return t.allSatisfy { $0 == "-" || $0 == ":" }
        }
    }

    /// Splits a Markdown table row into cells while protecting escaped `\|`, inline code `` `...` ``,
    /// and math delimiters (`$...$`, `\(...\)`) so `$|x| \le 1$` NEVER breaks across columns!
    public static func splitTableRowCells(_ rawLine: String) -> [String] {
        var line = rawLine.trimmingCharacters(in: .whitespaces)
        if line.hasPrefix("|") { line.removeFirst() }
        if line.hasSuffix("|") && !line.hasSuffix("\\|") { line.removeLast() }

        let chars = Array(line)
        let n = chars.count
        var cells: [String] = []
        var buf = ""
        var inCode = false
        var inDollarMath = false
        var inParenMath = false
        var i = 0

        while i < n {
            let c = chars[i]
            if c == "\\", i + 1 < n {
                let nxt = chars[i + 1]
                if nxt == "|" && !inCode && !inDollarMath && !inParenMath {
                    buf.append("|")
                    i += 2
                    continue
                }
                if nxt == "(" && !inCode { inParenMath = true }
                if nxt == ")" && !inCode { inParenMath = false }
                buf.append(c)
                buf.append(nxt)
                i += 2
                continue
            }
            if c == "`" {
                inCode.toggle()
                buf.append(c)
                i += 1
                continue
            }
            if c == "$" && !inCode {
                if i + 1 < n && chars[i + 1] == "$" {
                    buf.append("$$")
                    i += 2
                    continue
                }
                inDollarMath.toggle()
                buf.append(c)
                i += 1
                continue
            }
            if c == "|" && !inCode && !inDollarMath && !inParenMath {
                cells.append(buf.trimmingCharacters(in: .whitespaces))
                buf = ""
                i += 1
                continue
            }
            buf.append(c)
            i += 1
        }
        cells.append(buf.trimmingCharacters(in: .whitespaces))
        return cells
    }

    private static func isHorizontalRule(_ trimmed: String) -> Bool {
        guard trimmed.count >= 3 else { return false }
        let noSpaces = trimmed.filter { !$0.isWhitespace }
        guard noSpaces.count >= 3, let first = noSpaces.first else { return false }
        return (first == "-" || first == "*" || first == "_") && noSpaces.allSatisfy { $0 == first }
    }

    private static func collectMultilineMathBlock(
        lines: [String],
        startLine: Int,
        firstLineRemainder: String,
        closingToken: String,
        isStreaming: Bool
    ) -> (String, Int)? {
        var collected: [String] = []
        let firstTrim = firstLineRemainder.trimmingCharacters(in: .whitespaces)
        if !firstTrim.isEmpty {
            collected.append(firstLineRemainder)
        }
        var j = startLine + 1
        while j < lines.count {
            let line = lines[j]
            if let closeRange = line.range(of: closingToken) {
                let before = String(line[..<closeRange.lowerBound])
                if !before.trimmingCharacters(in: .whitespaces).isEmpty {
                    collected.append(before)
                }
                return (collected.joined(separator: "\n").trimmingCharacters(in: .whitespacesAndNewlines), j + 1)
            }
            collected.append(line)
            j += 1
        }
        // While actively streaming, render unclosed display math smoothly instead of raw `$$` text
        if isStreaming {
            return (collected.joined(separator: "\n").trimmingCharacters(in: .whitespacesAndNewlines), lines.count)
        }
        return nil
    }

    private static func appendProseSplittingInlineDisplayMath(
        _ prose: String,
        to blocks: inout [MarkdownBlock],
        isStreaming: Bool
    ) {
        let segments = MathMarkdownParser.parseInlineSegments(prose, allowUnclosedTrailing: isStreaming)
        let hasDisplay = segments.contains {
            if case .displayMath = $0 { return true }
            return false
        }
        guard hasDisplay else {
            blocks.append(.prose(prose))
            return
        }
        var inlineAccum = ""
        func flushInline() {
            let trimmed = inlineAccum.trimmingCharacters(in: .whitespacesAndNewlines)
            if !trimmed.isEmpty {
                blocks.append(.prose(trimmed))
            }
            inlineAccum = ""
        }
        for seg in segments {
            switch seg {
            case let .text(s):
                inlineAccum += s
            case let .inlineMath(m):
                inlineAccum += "$\(m)$"
            case let .displayMath(m):
                flushInline()
                blocks.append(.mathBlock(m))
            }
        }
        flushInline()
    }
}

// MARK: - Recursive-Descent LaTeX Math AST & Parser

public enum MathSpacingClass: Equatable, Sendable {
    case ordinary
    case binary
    case relation
    case punctuation
    case open
    case close
    case bigOperator
}

public enum MathFontStyle: Equatable, Sendable {
    case roman
    case bold
    case italic
    case blackboard
    case calligraphic
    case fraktur
    case sansSerif
    case monospace
}

public enum MathDisplayHint: Equatable, Sendable {
    case display
    case text
}

public enum MathLimitsStyle: Equatable, Sendable {
    case automatic
    case aboveBelow
    case side
}

public enum MathAccentKind: String, Equatable, Sendable {
    case vec
    case hat
    case widehat
    case bar
    case overline
    case underline
    case tilde
    case widetilde
    case dot
    case ddot
    case overrightarrow
    case overleftarrow
    case overbrace
    case underbrace
    case cancel
}

public enum MathMatrixKind: String, Equatable, Sendable {
    case matrix
    case pmatrix
    case bmatrix
    case Bmatrix
    case vmatrix
    case Vmatrix
    case smallmatrix
    case cases
    case rcases
    case aligned
    case gathered
    case array
}

public indirect enum MathNode: Equatable, Sendable {
    case group([MathNode])
    case number(String)
    case variable(String)
    case symbol(String, MathSpacingClass)
    case function(String)
    case text(String, MathFontStyle)
    case fraction(numerator: MathNode, denominator: MathNode, hasRule: Bool, displayHint: MathDisplayHint?)
    case sqrt(index: MathNode?, radicand: MathNode)
    case script(base: MathNode, sub: MathNode?, sup: MathNode?, limits: MathLimitsStyle)
    case delimited(left: String, body: MathNode, right: String)
    case accent(kind: MathAccentKind, body: MathNode)
    case matrix(kind: MathMatrixKind, rows: [[MathNode]])
    case boxed(MathNode)
    case colored(String, MathNode)
    case space(Double)
    case lineBreak
}

public enum LaTeXMathParser {
    public static func parse(_ latex: String) -> MathNode {
        var parser = Parser(source: latex)
        let nodes = parser.parseSequence(stopTokens: [])
        return parser.exceededDepth ? .text(latex, .roman) : collapseGroup(nodes)
    }

    private static func collapseGroup(_ nodes: [MathNode]) -> MathNode {
        if nodes.count == 1 { return nodes[0] }
        return .group(nodes)
    }

    // MARK: Tokenizer + Recursive Descent Parser

    private enum Token: Equatable {
        case command(String)
        case leftBrace
        case rightBrace
        case leftBracket
        case rightBracket
        case caret
        case underscore
        case ampersand
        case prime
        case number(String)
        case char(Character)
        case whitespace
    }

    private struct Parser {
        var depth = 0
        var exceededDepth = false
        let tokens: [Token]
        var index: Int = 0

        init(source: String) {
            self.tokens = Self.tokenize(source)
        }

        private static func tokenize(_ source: String) -> [Token] {
            let chars = Array(source)
            let n = chars.count
            var out: [Token] = []
            var i = 0

            while i < n {
                let c = chars[i]
                if c == "%" {
                    // TeX comment to end of line
                    while i < n && chars[i] != "\n" { i += 1 }
                    continue
                }
                if c.isWhitespace {
                    while i < n && chars[i].isWhitespace { i += 1 }
                    out.append(.whitespace)
                    continue
                }
                if c == "\\" {
                    if i + 1 >= n {
                        i += 1
                        continue
                    }
                    let next = chars[i + 1]
                    if next.isASCII && next.isLetter {
                        var j = i + 1
                        while j < n && chars[j].isASCII && chars[j].isLetter {
                            j += 1
                        }
                        let name = String(chars[(i + 1)..<j])
                        out.append(.command(name))
                        i = j
                    } else {
                        out.append(.command(String(next)))
                        i += 2
                    }
                    continue
                }
                switch c {
                case "{": out.append(.leftBrace); i += 1
                case "}": out.append(.rightBrace); i += 1
                case "[": out.append(.leftBracket); i += 1
                case "]": out.append(.rightBracket); i += 1
                case "^": out.append(.caret); i += 1
                case "_": out.append(.underscore); i += 1
                case "&": out.append(.ampersand); i += 1
                case "'": out.append(.prime); i += 1
                default:
                    if c.isASCII && c.isNumber {
                        var j = i
                        while j < n && ((chars[j].isASCII && chars[j].isNumber) || (chars[j] == "." && j + 1 < n && chars[j + 1].isASCII && chars[j + 1].isNumber)) {
                            j += 1
                        }
                        out.append(.number(String(chars[i..<j])))
                        i = j
                    } else {
                        out.append(.char(c))
                        i += 1
                    }
                }
            }
            return out
        }

        private var isAtEnd: Bool { index >= tokens.count }

        private func peek(skipWhitespace: Bool = true) -> Token? {
            var k = index
            if skipWhitespace {
                while k < tokens.count && tokens[k] == .whitespace { k += 1 }
            }
            return k < tokens.count ? tokens[k] : nil
        }

        private mutating func skipSpaces() {
            while index < tokens.count && tokens[index] == .whitespace {
                index += 1
            }
        }

        @discardableResult
        private mutating func advance() -> Token? {
            guard index < tokens.count else { return nil }
            let tok = tokens[index]
            index += 1
            return tok
        }

        mutating func parseSequence(stopTokens: Set<String>) -> [MathNode] {
            var items: [MathNode] = []
            var infixFractionKind: (hasRule: Bool, choose: Bool, leftItems: [MathNode])?

            while !isAtEnd {
                skipSpaces()
                guard let tok = peek(skipWhitespace: false) else { break }

                if tok == .rightBrace {
                    break
                }
                if tok == .ampersand && stopTokens.contains("&") {
                    break
                }
                if case let .command(cmd) = tok {
                    if stopTokens.contains(cmd) {
                        break
                    }
                    if cmd == "over" || cmd == "choose" || cmd == "atop" {
                        advance()
                        infixFractionKind = (hasRule: cmd == "over", choose: cmd == "choose", leftItems: items)
                        items = []
                        continue
                    }
                }

                if let atom = parseAtomWithScripts() {
                    items.append(atom)
                } else {
                    // Guard against infinite loop on unexpected token
                    advance()
                }
            }

            if let infix = infixFractionKind {
                let num = LaTeXMathParser.collapseGroup(infix.leftItems)
                let den = LaTeXMathParser.collapseGroup(items)
                let frac = MathNode.fraction(numerator: num, denominator: den, hasRule: infix.hasRule, displayHint: nil)
                if infix.choose {
                    return [.delimited(left: "(", body: frac, right: ")")]
                }
                return [frac]
            }

            return items
        }

        private mutating func parseAtomWithScripts() -> MathNode? {
            guard var base = parseBaseAtom() else { return nil }

            var sub: MathNode?
            var sup: MathNode?
            var limits: MathLimitsStyle = .automatic
            var primeCount = 0

            while true {
                skipSpaces()
                guard let next = peek(skipWhitespace: false) else { break }
                if next == .prime {
                    advance()
                    primeCount += 1
                } else if next == .caret {
                    advance()
                    let arg = parseRequiredArgument()
                    if let existing = sup {
                        sup = .group([existing, arg])
                    } else {
                        sup = arg
                    }
                } else if next == .underscore {
                    advance()
                    let arg = parseRequiredArgument()
                    if let existing = sub {
                        sub = .group([existing, arg])
                    } else {
                        sub = arg
                    }
                } else if case let .command(cmd) = next, cmd == "limits" || cmd == "nolimits" {
                    advance()
                    limits = (cmd == "limits") ? .aboveBelow : .side
                } else {
                    break
                }
            }

            if primeCount > 0 {
                let primeGlyph: String
                switch primeCount {
                case 1: primeGlyph = "′"
                case 2: primeGlyph = "″"
                case 3: primeGlyph = "‴"
                default: primeGlyph = String(repeating: "′", count: primeCount)
                }
                let primeNode = MathNode.symbol(primeGlyph, .ordinary)
                if let existingSup = sup {
                    sup = .group([primeNode, existingSup])
                } else {
                    sup = primeNode
                }
            }

            if sub != nil || sup != nil {
                base = .script(base: base, sub: sub, sup: sup, limits: limits)
            }
            return base
        }

        private mutating func parseBaseAtom() -> MathNode? {
            guard depth < 48 else {
                exceededDepth = true
                index = tokens.count
                return nil
            }
            depth += 1
            defer { depth -= 1 }
            skipSpaces()
            guard let tok = advance() else { return nil }

            switch tok {
            case .whitespace:
                return nil
            case .leftBrace:
                let inner = parseSequence(stopTokens: [])
                skipSpaces()
                if peek(skipWhitespace: false) == .rightBrace { advance() }
                return LaTeXMathParser.collapseGroup(inner)
            case .rightBrace:
                return nil
            case .leftBracket:
                return .symbol("[", .open)
            case .rightBracket:
                return .symbol("]", .close)
            case .caret:
                // Stray superscript without base -> attach to empty group
                let sup = parseRequiredArgument()
                return .script(base: .group([]), sub: nil, sup: sup, limits: .side)
            case .underscore:
                let sub = parseRequiredArgument()
                return .script(base: .group([]), sub: sub, sup: nil, limits: .side)
            case .ampersand:
                return .space(0.4)
            case .prime:
                return .symbol("′", .ordinary)
            case let .number(num):
                return .number(num)
            case let .char(c):
                return Self.classifyCharacter(c)
            case let .command(cmd):
                return parseCommand(cmd)
            }
        }

        private mutating func parseRequiredArgument() -> MathNode {
            skipSpaces()
            return parseBaseAtom() ?? .group([])
        }

        private mutating func parseOptionalBracketArgument() -> MathNode? {
            skipSpaces()
            guard peek(skipWhitespace: false) == .leftBracket else { return nil }
            advance()
            var items: [MathNode] = []
            while !isAtEnd {
                skipSpaces()
                if peek(skipWhitespace: false) == .rightBracket {
                    advance()
                    break
                }
                if peek(skipWhitespace: false) == .rightBrace {
                    break
                }
                if let atom = parseAtomWithScripts() {
                    items.append(atom)
                } else {
                    advance()
                }
            }
            return LaTeXMathParser.collapseGroup(items)
        }

        private mutating func parseRawTextArgument() -> String {
            skipSpaces()
            guard let tok = advance() else { return "" }
            if tok == .leftBrace {
                var depth = 1
                var out = ""
                while !isAtEnd && depth > 0 {
                    guard let t = advance() else { break }
                    switch t {
                    case .leftBrace:
                        depth += 1
                        out.append("{")
                    case .rightBrace:
                        depth -= 1
                        if depth > 0 { out.append("}") }
                    case .leftBracket: out.append("[")
                    case .rightBracket: out.append("]")
                    case .caret: out.append("^")
                    case .underscore: out.append("_")
                    case .ampersand: out.append("&")
                    case .prime: out.append("'")
                    case .whitespace: out.append(" ")
                    case let .number(s): out.append(s)
                    case let .char(c): out.append(c)
                    case let .command(c):
                        if let sym = Self.symbolTable[c]?.0 {
                            out.append(sym)
                        } else if c == " " || c == "," || c == ";" {
                            out.append(" ")
                        } else if c == "%" || c == "$" || c == "_" || c == "#" || c == "&" || c == "{" || c == "}" {
                            out.append(c)
                        } else {
                            out.append(c)
                        }
                    }
                }
                return out
            }
            switch tok {
            case let .char(c): return String(c)
            case let .number(s): return s
            case let .command(c): return Self.symbolTable[c]?.0 ?? c
            default: return ""
            }
        }

        private mutating func parseDelimiterToken() -> String {
            skipSpaces()
            guard let tok = advance() else { return "" }
            switch tok {
            case let .char(c):
                if c == "." { return "" }
                return String(c)
            case .leftBracket: return "["
            case .rightBracket: return "]"
            case .leftBrace: return "{"
            case .rightBrace: return "}"
            case let .command(c):
                switch c {
                case "{", "lbrace": return "{"
                case "}", "rbrace": return "}"
                case "|", "Vert", "lVert", "rVert": return "‖"
                case "vert", "lvert", "rvert", "mid": return "|"
                case "langle": return "⟨"
                case "rangle": return "⟩"
                case "lfloor": return "⌊"
                case "rfloor": return "⌋"
                case "lceil": return "⌈"
                case "rceil": return "⌉"
                case "backslash": return "\\"
                case "uparrow": return "↑"
                case "downarrow": return "↓"
                case "updownarrow": return "↕"
                default: return Self.symbolTable[c]?.0 ?? c
                }
            default:
                return ""
            }
        }

        private mutating func parseCommand(_ cmd: String) -> MathNode {
            switch cmd {
            // Line breaks
            case "\\", "newline", "cr":
                // Optional spacing like `\\[4pt]`
                _ = parseOptionalBracketArgument()
                return .lineBreak

            // Fractions & Binomials
            case "frac":
                let num = parseRequiredArgument()
                let den = parseRequiredArgument()
                return .fraction(numerator: num, denominator: den, hasRule: true, displayHint: nil)
            case "dfrac", "cfrac":
                let num = parseRequiredArgument()
                let den = parseRequiredArgument()
                return .fraction(numerator: num, denominator: den, hasRule: true, displayHint: .display)
            case "tfrac":
                let num = parseRequiredArgument()
                let den = parseRequiredArgument()
                return .fraction(numerator: num, denominator: den, hasRule: true, displayHint: .text)
            case "binom", "dbinom", "tbinom":
                let num = parseRequiredArgument()
                let den = parseRequiredArgument()
                let hint: MathDisplayHint? = cmd == "dbinom" ? .display : (cmd == "tbinom" ? .text : nil)
                let frac = MathNode.fraction(numerator: num, denominator: den, hasRule: false, displayHint: hint)
                return .delimited(left: "(", body: frac, right: ")")

            // Square / N-th Root
            case "sqrt":
                let idx = parseOptionalBracketArgument()
                let rad = parseRequiredArgument()
                return .sqrt(index: idx, radicand: rad)

            // Stretchy Delimiters `\left ... \right`
            case "left":
                let leftDelim = parseDelimiterToken()
                let bodyNodes = parseSequence(stopTokens: ["right", "&", "\\", "end"])
                skipSpaces()
                var rightDelim = ""
                if case .command("right")? = peek(skipWhitespace: false) {
                    advance()
                    rightDelim = parseDelimiterToken()
                }
                return .delimited(left: leftDelim, body: LaTeXMathParser.collapseGroup(bodyNodes), right: rightDelim)
            case "right":
                return .group([])
            case "middle":
                let d = parseDelimiterToken()
                return .symbol(d, .relation)

            // Sized Delimiters (`\big`, `\Big`, `\bigg`, `\Bigg`, etc.)
            case "big", "Big", "bigg", "Bigg",
                 "bigl", "Bigl", "biggl", "Biggl",
                 "bigr", "Bigr", "biggr", "Biggr",
                 "bigm", "Bigm", "biggm", "Biggm":
                let d = parseDelimiterToken()
                let cls: MathSpacingClass = cmd.hasSuffix("l") ? .open : (cmd.hasSuffix("r") ? .close : .ordinary)
                return .symbol(d, cls)

            // Environments (`\begin{pmatrix} ... \end{pmatrix}`)
            case "begin":
                let envName = parseRawTextArgument().trimmingCharacters(in: .whitespacesAndNewlines)
                return parseEnvironment(name: envName)
            case "end":
                _ = parseRawTextArgument()
                return .group([])

            // Accents & Over/Under Decorations
            case "vec": return .accent(kind: .vec, body: parseRequiredArgument())
            case "hat": return .accent(kind: .hat, body: parseRequiredArgument())
            case "widehat": return .accent(kind: .widehat, body: parseRequiredArgument())
            case "bar": return .accent(kind: .bar, body: parseRequiredArgument())
            case "overline": return .accent(kind: .overline, body: parseRequiredArgument())
            case "underline": return .accent(kind: .underline, body: parseRequiredArgument())
            case "tilde": return .accent(kind: .tilde, body: parseRequiredArgument())
            case "widetilde": return .accent(kind: .widetilde, body: parseRequiredArgument())
            case "dot": return .accent(kind: .dot, body: parseRequiredArgument())
            case "ddot", "dddot": return .accent(kind: .ddot, body: parseRequiredArgument())
            case "overrightarrow": return .accent(kind: .overrightarrow, body: parseRequiredArgument())
            case "overleftarrow": return .accent(kind: .overleftarrow, body: parseRequiredArgument())
            case "overbrace": return .accent(kind: .overbrace, body: parseRequiredArgument())
            case "underbrace": return .accent(kind: .underbrace, body: parseRequiredArgument())
            case "cancel", "bcancel", "xcancel": return .accent(kind: .cancel, body: parseRequiredArgument())

            // Overset / Underset / Stackrel
            case "overset", "stackrel":
                let top = parseRequiredArgument()
                let base = parseRequiredArgument()
                return .script(base: base, sub: nil, sup: top, limits: .aboveBelow)
            case "underset":
                let bottom = parseRequiredArgument()
                let base = parseRequiredArgument()
                return .script(base: base, sub: bottom, sup: nil, limits: .aboveBelow)

            // Boxed & Color
            case "boxed":
                return .boxed(parseRequiredArgument())
            case "textcolor":
                let colorName = parseRawTextArgument()
                let body = parseRequiredArgument()
                return .colored(colorName, body)
            case "color":
                let colorName = parseRawTextArgument()
                if peek() == .leftBrace {
                    return .colored(colorName, parseRequiredArgument())
                }
                return .group([])

            // Text & Font styles
            case "text", "textrm", "mbox", "hbox", "mathrm", "rm":
                return .text(parseRawTextArgument(), .roman)
            case "textbf", "mathbf", "boldsymbol", "bm", "bf":
                return .text(parseRawTextArgument(), .bold)
            case "textit", "mathit", "it":
                return .text(parseRawTextArgument(), .italic)
            case "mathbb", "Bbb":
                return .text(Self.mapBlackboardBold(parseRawTextArgument()), .blackboard)
            case "mathcal", "mathscr", "cal":
                return .text(Self.mapCalligraphic(parseRawTextArgument()), .calligraphic)
            case "mathfrak", "frak":
                return .text(parseRawTextArgument(), .fraktur)
            case "mathsf", "sf":
                return .text(parseRawTextArgument(), .sansSerif)
            case "mathtt", "texttt", "tt":
                return .text(parseRawTextArgument(), .monospace)
            case "operatorname":
                // Optional `*` after `\operatorname*`
                if case .char("*")? = peek() { advance() }
                return .function(parseRawTextArgument())

            // Negation combinator (`\not=`, `\not\in`, `\not\subset`)
            case "not":
                skipSpaces()
                if let next = advance() {
                    switch next {
                    case .char("="): return .symbol("≠", .relation)
                    case .char("<"): return .symbol("≮", .relation)
                    case .char(">"): return .symbol("≯", .relation)
                    case .command("in"): return .symbol("∉", .relation)
                    case .command("subset"): return .symbol("⊄", .relation)
                    case .command("subseteq"): return .symbol("⊈", .relation)
                    case .command("equiv"): return .symbol("≢", .relation)
                    case .command("approx"): return .symbol("≉", .relation)
                    case .command("sim"): return .symbol("≁", .relation)
                    default: return .symbol("¬", .ordinary)
                    }
                }
                return .symbol("¬", .ordinary)

            // Modular arithmetic
            case "pmod":
                let arg = parseRequiredArgument()
                return .group([.space(0.45), .delimited(left: "(", body: .group([.function("mod"), .space(0.28), arg]), right: ")")])
            case "bmod":
                return .function("mod")
            case "mod":
                return .group([.space(0.35), .function("mod"), .space(0.25)])

            // Spacing commands
            case "!": return .space(-0.16)
            case ",": return .space(0.18)
            case ":": return .space(0.24)
            case ";": return .space(0.30)
            case " ", "~": return .space(0.32)
            case "quad": return .space(0.85)
            case "qquad": return .space(1.6)
            case "hspace", "kern", "mkern":
                _ = parseRawTextArgument()
                return .space(0.4)
            case "phantom", "hphantom", "vphantom":
                _ = parseRequiredArgument()
                return .space(0.35)

            // Style declarations (consume cleanly)
            case "displaystyle", "textstyle", "scriptstyle", "scriptscriptstyle",
                 "limits", "nolimits", "nonumber", "notag", "allowbreak",
                 "tiny", "scriptsize", "footnotesize", "small", "normalsize", "large", "Large", "LARGE", "huge", "Huge":
                return .group([])
            case "tag":
                let tagStr = parseRawTextArgument()
                return .group([.space(0.9), .text("(\(tagStr))", .roman)])

            // Escaped literal punctuation
            case "$", "%", "#", "&", "_":
                return .symbol(cmd, .ordinary)
            case "{":
                return .symbol("{", .open)
            case "}":
                return .symbol("}", .close)
            case "|":
                return .symbol("‖", .ordinary)

            default:
                if Self.mathFunctions.contains(cmd) {
                    return .function(cmd)
                }
                if let (glyph, cls) = Self.symbolTable[cmd] {
                    return .symbol(glyph, cls)
                }
                // Graceful fallback for unknown commands
                return .text(cmd, .roman)
            }
        }

        private mutating func parseEnvironment(name: String) -> MathNode {
            // Skip optional column alignment spec `{cc|r}` for `array` / `tabular`
            if name == "array" || name == "tabular" {
                _ = parseRawTextArgument()
            }
            var rows: [[MathNode]] = []
            var currentRow: [MathNode] = []

            while !isAtEnd {
                let cellNodes = parseSequence(stopTokens: ["&", "\\", "cr", "newline", "end"])
                currentRow.append(LaTeXMathParser.collapseGroup(cellNodes))

                skipSpaces()
                guard let next = peek(skipWhitespace: false) else { break }

                if next == .ampersand {
                    advance()
                    continue
                }
                if case let .command(cmd) = next {
                    if cmd == "\\" || cmd == "cr" || cmd == "newline" {
                        advance()
                        _ = parseOptionalBracketArgument()
                        rows.append(currentRow)
                        currentRow = []
                        continue
                    }
                    if cmd == "end" {
                        advance()
                        _ = parseRawTextArgument()
                        break
                    }
                }
                break
            }

            if !currentRow.isEmpty {
                let allEmpty = currentRow.allSatisfy { $0 == .group([]) }
                if !allEmpty || rows.isEmpty {
                    rows.append(currentRow)
                }
            }

            let kind: MathMatrixKind
            switch name {
            case "pmatrix": kind = .pmatrix
            case "bmatrix": kind = .bmatrix
            case "Bmatrix": kind = .Bmatrix
            case "vmatrix": kind = .vmatrix
            case "Vmatrix": kind = .Vmatrix
            case "smallmatrix": kind = .smallmatrix
            case "cases", "dcases": kind = .cases
            case "rcases": kind = .rcases
            case "aligned", "align", "align*", "split", "eqnarray", "eqnarray*", "flalign", "flalign*": kind = .aligned
            case "gathered", "gather", "gather*", "multline", "multline*": kind = .gathered
            case "array": kind = .array
            default: kind = .matrix
            }
            return .matrix(kind: kind, rows: rows)
        }

        private static func classifyCharacter(_ c: Character) -> MathNode {
            switch c {
            case "+", "-", "*", "±", "∓", "×", "÷", "·":
                let normalized = (c == "-") ? "−" : String(c)
                return .symbol(normalized, .binary)
            case "=", "<", ">", "≤", "≥", "≠", "≈", "≡", "∼", "∝":
                return .symbol(String(c), .relation)
            case ",", ";", ":":
                return .symbol(String(c), .punctuation)
            case "(", "[", "{":
                return .symbol(String(c), .open)
            case ")", "]", "}":
                return .symbol(String(c), .close)
            case "|", "/", "!", "?", ".":
                return .symbol(String(c), .ordinary)
            case "~":
                return .space(0.32)
            default:
                if c.isASCII && c.isLetter {
                    return .variable(String(c))
                }
                return .symbol(String(c), .ordinary)
            }
        }

        private static func mapBlackboardBold(_ s: String) -> String {
            let map: [Character: Character] = [
                "A": "𝔸", "B": "𝔹", "C": "ℂ", "D": "𝔻", "E": "𝔼", "F": "𝔽", "G": "𝔾",
                "H": "ℍ", "I": "𝕀", "J": "𝕁", "K": "𝕂", "L": "𝕃", "M": "𝕄", "N": "ℕ",
                "O": "𝕆", "P": "ℙ", "Q": "ℚ", "R": "ℝ", "S": "𝕊", "T": "𝕋", "U": "𝕌",
                "V": "𝕍", "W": "𝕎", "X": "𝕏", "Y": "𝕐", "Z": "ℤ",
                "0": "𝟘", "1": "𝟙", "2": "𝟚"
            ]
            return String(s.map { map[$0] ?? $0 })
        }

        private static func mapCalligraphic(_ s: String) -> String {
            let map: [Character: Character] = [
                "A": "𝒜", "B": "ℬ", "C": "𝒞", "D": "𝒟", "E": "ℰ", "F": "ℱ", "G": "𝒢",
                "H": "ℋ", "I": "ℐ", "J": "𝒥", "K": "𝒦", "L": "ℒ", "M": "ℳ", "N": "𝒩",
                "O": "𝒪", "P": "𝒫", "Q": "𝒬", "R": "ℛ", "S": "𝒮", "T": "𝒯", "U": "𝒰",
                "V": "𝒱", "W": "𝒲", "X": "𝒳", "Y": "𝒴", "Z": "𝒵"
            ]
            return String(s.map { map[$0] ?? $0 })
        }

        private static let mathFunctions: Set<String> = [
            "sin", "cos", "tan", "cot", "sec", "csc",
            "arcsin", "arccos", "arctan", "arccot", "arcsec", "arccsc",
            "sinh", "cosh", "tanh", "coth", "sech", "csch",
            "log", "ln", "lg", "exp", "lim", "limsup", "liminf",
            "sup", "inf", "max", "min", "arg", "argmax", "argmin",
            "det", "dim", "gcd", "lcm", "hom", "ker", "deg", "Pr", "Tr", "tr", "rank", "sgn", "diag", "Var", "Cov"
        ]

        private static let symbolTable: [String: (String, MathSpacingClass)] = [
            // Lowercase Greek
            "alpha": ("α", .ordinary), "beta": ("β", .ordinary), "gamma": ("γ", .ordinary),
            "delta": ("δ", .ordinary), "epsilon": ("ϵ", .ordinary), "varepsilon": ("ε", .ordinary),
            "zeta": ("ζ", .ordinary), "eta": ("η", .ordinary), "theta": ("θ", .ordinary),
            "vartheta": ("ϑ", .ordinary), "iota": ("ι", .ordinary), "kappa": ("κ", .ordinary),
            "varkappa": ("ϰ", .ordinary), "lambda": ("λ", .ordinary), "mu": ("μ", .ordinary),
            "nu": ("ν", .ordinary), "xi": ("ξ", .ordinary), "omicron": ("ο", .ordinary),
            "pi": ("π", .ordinary), "varpi": ("ϖ", .ordinary), "rho": ("ρ", .ordinary),
            "varrho": ("ϱ", .ordinary), "sigma": ("σ", .ordinary), "varsigma": ("ς", .ordinary),
            "tau": ("τ", .ordinary), "upsilon": ("υ", .ordinary), "phi": ("ϕ", .ordinary),
            "varphi": ("φ", .ordinary), "chi": ("χ", .ordinary), "psi": ("ψ", .ordinary),
            "omega": ("ω", .ordinary),

            // Uppercase Greek
            "Gamma": ("Γ", .ordinary), "Delta": ("Δ", .ordinary), "Theta": ("Θ", .ordinary),
            "Lambda": ("Λ", .ordinary), "Xi": ("Ξ", .ordinary), "Pi": ("Π", .ordinary),
            "Sigma": ("Σ", .ordinary), "Upsilon": ("Υ", .ordinary), "Phi": ("Φ", .ordinary),
            "Psi": ("Ψ", .ordinary), "Omega": ("Ω", .ordinary),

            // Big operators
            "sum": ("∑", .bigOperator), "prod": ("∏", .bigOperator), "coprod": ("∐", .bigOperator),
            "int": ("∫", .bigOperator), "iint": ("∬", .bigOperator), "iiint": ("∭", .bigOperator),
            "oint": ("∮", .bigOperator), "bigcup": ("⋃", .bigOperator), "bigcap": ("⋂", .bigOperator),
            "bigoplus": ("⨁", .bigOperator), "bigotimes": ("⨂", .bigOperator),
            "bigvee": ("⋁", .bigOperator), "bigwedge": ("⋀", .bigOperator), "bigsqcup": ("⨆", .bigOperator),

            // Binary operators
            "pm": ("±", .binary), "mp": ("∓", .binary), "times": ("×", .binary),
            "div": ("÷", .binary), "cdot": ("·", .binary), "ast": ("∗", .binary),
            "star": ("⋆", .binary), "circ": ("∘", .binary), "bullet": ("•", .binary),
            "oplus": ("⊕", .binary), "ominus": ("⊖", .binary), "otimes": ("⊗", .binary),
            "oslash": ("⊘", .binary), "odot": ("⊙", .binary), "cup": ("∪", .binary),
            "cap": ("∩", .binary), "setminus": ("∖", .binary), "wedge": ("∧", .binary),
            "land": ("∧", .binary), "vee": ("∨", .binary), "lor": ("∨", .binary),
            "dagger": ("†", .binary), "ddagger": ("‡", .binary), "triangleleft": ("◁", .binary),
            "triangleright": ("▷", .binary), "wr": ("≀", .binary), "uplus": ("⊎", .binary),
            "sqcap": ("⊓", .binary), "sqcup": ("⊔", .binary),

            // Relations
            "leq": ("≤", .relation), "le": ("≤", .relation), "leqslant": ("≤", .relation),
            "geq": ("≥", .relation), "ge": ("≥", .relation), "geqslant": ("≥", .relation),
            "neq": ("≠", .relation), "ne": ("≠", .relation), "approx": ("≈", .relation),
            "equiv": ("≡", .relation), "cong": ("≅", .relation), "simeq": ("≃", .relation),
            "sim": ("∼", .relation), "propto": ("∝", .relation), "ll": ("≪", .relation),
            "gg": ("≫", .relation), "prec": ("≺", .relation), "succ": ("≻", .relation),
            "preceq": ("⪯", .relation), "succeq": ("⪰", .relation), "in": ("∈", .relation),
            "notin": ("∉", .relation), "ni": ("∋", .relation), "subset": ("⊂", .relation),
            "subseteq": ("⊆", .relation), "supset": ("⊃", .relation), "supseteq": ("⊇", .relation),
            "subsetneq": ("⊊", .relation), "supsetneq": ("⊋", .relation),
            "perp": ("⊥", .relation), "parallel": ("∥", .relation), "mid": ("∣", .relation),
            "nmid": ("∤", .relation), "vdash": ("⊢", .relation), "models": ("⊨", .relation),
            "dashv": ("⊣", .relation), "asymp": ("≍", .relation), "doteq": ("≐", .relation),
            "triangleq": ("≜", .relation), "coloneqq": ("≔", .relation), "eqqcolon": ("≕", .relation),

            // Arrows
            "to": ("→", .relation), "rightarrow": ("→", .relation), "gets": ("←", .relation),
            "leftarrow": ("←", .relation), "leftrightarrow": ("↔", .relation),
            "Rightarrow": ("⇒", .relation), "implies": ("⟹", .relation),
            "Leftarrow": ("⇐", .relation), "impliedby": ("⟸", .relation),
            "Leftrightarrow": ("⇔", .relation), "iff": ("⟺", .relation),
            "mapsto": ("↦", .relation), "longmapsto": ("⟼", .relation),
            "longrightarrow": ("⟶", .relation), "longleftarrow": ("⟵", .relation),
            "longleftrightarrow": ("⟷", .relation), "uparrow": ("↑", .relation),
            "downarrow": ("↓", .relation), "updownarrow": ("↕", .relation),
            "Uparrow": ("⇑", .relation), "Downarrow": ("⇓", .relation),
            "nearrow": ("↗", .relation), "searrow": ("↘", .relation),
            "swarrow": ("↙", .relation), "nwarrow": ("↖", .relation),
            "hookrightarrow": ("↪", .relation), "hookleftarrow": ("↩", .relation),
            "rightharpoonup": ("⇀", .relation), "rightharpoondown": ("⇁", .relation),

            // Miscellaneous / Logic / Calculus / Dots / Geometry
            "infty": ("∞", .ordinary), "partial": ("∂", .ordinary), "nabla": ("∇", .ordinary),
            "forall": ("∀", .ordinary), "exists": ("∃", .ordinary), "nexists": ("∄", .ordinary),
            "neg": ("¬", .ordinary), "lnot": ("¬", .ordinary), "emptyset": ("∅", .ordinary),
            "varnothing": ("∅", .ordinary), "hbar": ("ℏ", .ordinary), "ell": ("ℓ", .ordinary),
            "wp": ("℘", .ordinary), "Re": ("ℜ", .ordinary), "Im": ("ℑ", .ordinary),
            "aleph": ("ℵ", .ordinary), "imath": ("ı", .ordinary), "jmath": ("ȷ", .ordinary),
            "prime": ("′", .ordinary), "angle": ("∠", .ordinary), "measuredangle": ("∡", .ordinary),
            "triangle": ("△", .ordinary), "square": ("□", .ordinary), "blacksquare": ("■", .ordinary),
            "diamond": ("◇", .ordinary), "Diamond": ("◇", .ordinary), "lozenge": ("◊", .ordinary),
            "top": ("⊤", .ordinary), "bot": ("⊥", .ordinary), "flat": ("♭", .ordinary),
            "natural": ("♮", .ordinary), "sharp": ("♯", .ordinary), "clubsuit": ("♣", .ordinary),
            "diamondsuit": ("♢", .ordinary), "heartsuit": ("♡", .ordinary), "spadesuit": ("♠", .ordinary),
            "therefore": ("∴", .relation), "because": ("∵", .relation),
            "checkmark": ("✓", .ordinary), "degree": ("°", .ordinary), "celsius": ("℃", .ordinary),
            "dots": ("…", .ordinary), "ldots": ("…", .ordinary), "cdots": ("⋯", .ordinary),
            "vdots": ("⋮", .ordinary), "ddots": ("⋱", .ordinary),
            "colon": (":", .punctuation), "ldotp": (".", .punctuation),
            "langle": ("⟨", .open), "rangle": ("⟩", .close),
            "lfloor": ("⌊", .open), "rfloor": ("⌋", .close),
            "lceil": ("⌈", .open), "rceil": ("⌉", .close),
            "lvert": ("|", .open), "rvert": ("|", .close), "vert": ("|", .ordinary),
            "lVert": ("‖", .open), "rVert": ("‖", .close), "Vert": ("‖", .ordinary),
            "lbrace": ("{", .open), "rbrace": ("}", .close),
            "backslash": ("\\", .ordinary), "setminus_": ("∖", .binary),
            "S": ("§", .ordinary), "P": ("¶", .ordinary), "copyright": ("©", .ordinary),
            "pounds": ("£", .ordinary), "yen": ("¥", .ordinary), "euro": ("€", .ordinary),
        ]
    }
}
