package io.github.hakunm.deepseekharness.markdown

import kotlinx.serialization.Serializable
import java.util.UUID

@Serializable
data class AttachedFormula(
    val id: String = UUID.randomUUID().toString(),
    val latex: String,
)

sealed class MathInlineSegment {
    data class Text(val text: String) : MathInlineSegment()
    data class InlineMath(val latex: String) : MathInlineSegment()
    data class DisplayMath(val latex: String) : MathInlineSegment()
}

data class ExtractedFormulaAttachment(
    val latex: String,
    val remainingText: String,
)

sealed class MarkdownBlock {
    data class Prose(val text: String) : MarkdownBlock()
    data class Heading(val level: Int, val text: String) : MarkdownBlock()
    data class Blockquote(val text: String) : MarkdownBlock()
    data class Details(val summary: String, val body: String) : MarkdownBlock()
    data class BulletItem(val indent: Int, val text: String) : MarkdownBlock()
    data class TaskItem(val indent: Int, val checked: Boolean, val text: String) : MarkdownBlock()
    data class NumberedItem(val marker: String, val text: String, val indent: Int = 0) : MarkdownBlock()
    data class MathBlock(val latex: String) : MarkdownBlock()
    data class Image(val alt: String, val url: String) : MarkdownBlock()
    data class Code(val language: String, val code: String) : MarkdownBlock()
    data class Table(
        val rows: List<List<String>>,
        val alignments: List<MarkdownTableColumnAlignment> = emptyList(),
    ) : MarkdownBlock()
    data object Divider : MarkdownBlock()

    val kindTag: String
        get() = when (this) {
            is Prose -> "p"
            is Heading -> "h$level"
            is Blockquote -> "bq"
            is Details -> "det"
            is BulletItem -> "ul$indent"
            is TaskItem -> "chk$indent"
            is NumberedItem -> "ol$indent"
            is MathBlock -> "math"
            is Image -> "img"
            is Code -> "code"
            is Table -> "tbl"
            Divider -> "hr"
        }
}

private fun Char.isAsciiLetter(): Boolean = this in 'a'..'z' || this in 'A'..'Z'
private fun Char.isAsciiDigit(): Boolean = this in '0'..'9'
private fun Char.isAscii(): Boolean = this.code < 128

object MathMarkdownParser {
    private val bareMathEnvironments = setOf(
        "equation", "equation*", "align", "align*", "aligned",
        "gather", "gather*", "gathered", "cases", "dcases", "rcases",
        "matrix", "pmatrix", "bmatrix", "Bmatrix", "vmatrix", "Vmatrix",
        "smallmatrix", "split", "array", "multline", "multline*",
    )

    private val bareMathCommands = setOf(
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
    )

    private val displayTokens = listOf(
        "\\frac", "\\dfrac", "\\tfrac", "\\cfrac", "\\int", "\\iint", "\\oint",
        "\\sum", "\\prod", "\\binom", "\\lim", "\\sqrt", "\\begin{",
    )

    private val allowedMathWords = setOf(
        "sin", "cos", "tan", "cot", "sec", "csc", "log", "ln", "exp",
        "lim", "max", "min", "sup", "inf", "det", "mod",
        "dx", "dy", "dt", "dz", "du", "dv", "dr",
    )

    private val trailingPrefixStopWords = setOf(
        "is", "in", "of", "to", "by", "at", "on", "or", "as", "if", "an", "be", "do", "so", "we", "it", "no", "up",
        "the", "and", "for", "are", "but", "not", "you", "all", "can", "has", "was", "one", "our", "out",
        "get", "let", "use", "set", "see", "may", "via", "per", "any", "two", "now", "how", "why", "its",
    )

    private val allowedUnicodeMath = setOf(
        '±', '×', '÷', '·', '≤', '≥', '≠', '≈', '∞', 'π', 'α', 'β', 'γ',
        'θ', 'λ', 'μ', 'σ', 'ω', 'Δ', 'Σ', 'Ω', '√', '∫', '∑', '→', '⇒', '∂', '∇', '∈',
    )

    private val mathTriggers = setOf('\\', '^', '_', '=', '+', '-', '*', '/', '<', '>', '{', '}')
    private val currencyIndicators = setOf('\\', '^', '_', '=', '+', '*', '/', '<', '>', '{', '}', '[', ']', '|', '(', ')')
    private val trailingStopChars = setOf(' ', '\t', '\n', '\r', ',', '.', ';', ':', '?', '!')
    private val multiSpaceRegex = Regex("[ \\t]{2,}")
    private val newlineRegex = Regex("\\r\\n|\\r|\\n")

    fun containsMath(
        text: String,
        allowUnclosedTrailing: Boolean = false,
        detectBareLaTeX: Boolean = false,
    ): Boolean {
        val hasStandardTrigger = text.contains('$') || text.contains("\\(") || text.contains("\\[") || text.contains("\\begin{")
        val hasBareTrigger = detectBareLaTeX && (text.contains('\\') || text.contains("^{") || text.contains("_{"))
        if (!hasStandardTrigger && !hasBareTrigger) return false
        return parseInlineSegments(
            input = text,
            allowUnclosedTrailing = allowUnclosedTrailing,
            detectBareLaTeX = detectBareLaTeX,
        ).any { it is MathInlineSegment.InlineMath || it is MathInlineSegment.DisplayMath }
    }

    fun parseInlineSegments(
        input: String,
        allowUnclosedTrailing: Boolean = false,
        detectBareLaTeX: Boolean = false,
    ): List<MathInlineSegment> {
        if (input.isEmpty()) return emptyList()
        val chars = input.toCharArray()
        val n = chars.size
        val segments = mutableListOf<MathInlineSegment>()
        val textBuf = StringBuilder()

        fun flushText() {
            if (textBuf.isNotEmpty()) {
                val flushed = textBuf.toString()
                val last = segments.lastOrNull()
                if (last is MathInlineSegment.Text) {
                    segments[segments.lastIndex] = MathInlineSegment.Text(last.text + flushed)
                } else {
                    segments += MathInlineSegment.Text(flushed)
                }
                textBuf.setLength(0)
            }
        }

        var i = 0
        while (i < n) {
            val ch = chars[i]

            // 1. Inline code spans (`...` or ``...``)
            if (ch == '`') {
                var tickCount = 0
                while (i + tickCount < n && chars[i + tickCount] == '`') tickCount++
                var search = i + tickCount
                var foundClose: Int? = null
                while (search < n) {
                    if (chars[search] == '`') {
                        var run = 0
                        while (search + run < n && chars[search + run] == '`') run++
                        if (run == tickCount) {
                            foundClose = search + run
                            break
                        }
                        search += run
                    } else {
                        search++
                    }
                }
                if (foundClose != null) {
                    textBuf.append(chars, i, foundClose - i)
                    i = foundClose
                } else {
                    textBuf.append(chars, i, tickCount)
                    i += tickCount
                }
                continue
            }

            // 2. Backslash escapes, \(...\), \[...\], \begin{...}...\end{...}, and bare LaTeX
            if (ch == '\\' && i + 1 < n) {
                val next = chars[i + 1]
                if (next == '$') {
                    textBuf.append("\\$")
                    i += 2
                    continue
                }
                if (next == '[') {
                    val closeIdx = findClosingBackslashDelimiter(chars, i + 2, ']')
                    if (closeIdx != null) {
                        val inner = String(chars, i + 2, closeIdx - (i + 2)).trim()
                        if (inner.isNotEmpty()) {
                            flushText()
                            segments += MathInlineSegment.DisplayMath(inner)
                            i = closeIdx + 2
                            continue
                        }
                    } else if (allowUnclosedTrailing) {
                        val inner = String(chars, i + 2, n - (i + 2)).trim()
                        if (inner.isNotEmpty()) {
                            flushText()
                            segments += MathInlineSegment.DisplayMath(inner)
                            i = n
                            continue
                        }
                    }
                }
                if (next == '(') {
                    val closeIdx = findClosingBackslashDelimiter(chars, i + 2, ')')
                    if (closeIdx != null) {
                        val inner = String(chars, i + 2, closeIdx - (i + 2)).trim()
                        if (inner.isNotEmpty()) {
                            flushText()
                            segments += MathInlineSegment.InlineMath(inner)
                            i = closeIdx + 2
                            continue
                        }
                    } else if (allowUnclosedTrailing) {
                        val inner = String(chars, i + 2, n - (i + 2)).trim()
                        if (inner.isNotEmpty()) {
                            flushText()
                            segments += MathInlineSegment.InlineMath(inner)
                            i = n
                            continue
                        }
                    }
                }
                val envMatch = matchBareMathEnvironment(chars, i, allowUnclosedTrailing)
                if (envMatch != null) {
                    flushText()
                    segments += MathInlineSegment.DisplayMath(envMatch.first)
                    i = envMatch.second
                    continue
                }
                if (detectBareLaTeX) {
                    val bare = matchBareLaTeXExpression(chars, i, textBuf)
                    if (bare != null) {
                        flushText()
                        val normalized = normalizeHorizontalDisplayLaTeX(bare.first)
                        segments += if (bare.third) {
                            MathInlineSegment.DisplayMath(normalized)
                        } else {
                            MathInlineSegment.InlineMath(normalized)
                        }
                        i = bare.second
                        continue
                    }
                }
                textBuf.append(ch)
                i++
                continue
            }

            // 2b. Optional bare brace-script algebra (x^{2} + y^{2} = r^{2})
            if (detectBareLaTeX && (ch == '^' || ch == '_') && i + 1 < n && chars[i + 1] == '{') {
                val bareScript = matchBareBraceScriptExpression(chars, i, textBuf)
                if (bareScript != null) {
                    flushText()
                    val normalized = normalizeHorizontalDisplayLaTeX(bareScript.first)
                    segments += if (bareScript.third) {
                        MathInlineSegment.DisplayMath(normalized)
                    } else {
                        MathInlineSegment.InlineMath(normalized)
                    }
                    i = bareScript.second
                    continue
                }
            }

            // 3. Dollar delimiters: $$ ... $$ or $ ... $
            if (ch == '$') {
                if (i + 1 < n && chars[i + 1] == '$') {
                    val closeIdx = findClosingDoubleDollar(chars, i + 2)
                    if (closeIdx != null) {
                        val inner = String(chars, i + 2, closeIdx - (i + 2)).trim()
                        if (inner.isNotEmpty()) {
                            flushText()
                            segments += MathInlineSegment.DisplayMath(inner)
                            i = closeIdx + 2
                            continue
                        }
                    } else if (allowUnclosedTrailing) {
                        val inner = String(chars, i + 2, n - (i + 2)).trim()
                        if (inner.isNotEmpty()) {
                            flushText()
                            segments += MathInlineSegment.DisplayMath(inner)
                            i = n
                            continue
                        }
                    }
                    textBuf.append("$$")
                    i += 2
                    continue
                }

                val closeIdx = findClosingSingleDollar(chars, i)
                if (closeIdx != null) {
                    val inner = String(chars, i + 1, closeIdx - (i + 1)).trim { it == ' ' || it == '\t' }
                    if (inner.isNotEmpty()) {
                        flushText()
                        segments += MathInlineSegment.InlineMath(inner)
                        i = closeIdx + 1
                        continue
                    }
                } else if (allowUnclosedTrailing && i + 1 < n) {
                    val candidate = String(chars, i + 1, n - (i + 1)).trim()
                    if (looksLikeUnclosedInlineMath(candidate)) {
                        flushText()
                        segments += MathInlineSegment.InlineMath(candidate)
                        i = n
                        continue
                    }
                }
            }

            textBuf.append(ch)
            i++
        }

        flushText()

        if (detectBareLaTeX) {
            val meaningfulIndices = segments.indices.filter { idx ->
                when (val s = segments[idx]) {
                    is MathInlineSegment.Text -> s.text.isNotBlank()
                    else -> true
                }
            }
            if (meaningfulIndices.size == 1) {
                val only = segments[meaningfulIndices[0]]
                if (only is MathInlineSegment.InlineMath && looksLikeStandaloneDisplayFormula(only.latex)) {
                    return listOf(MathInlineSegment.DisplayMath(normalizeHorizontalDisplayLaTeX(only.latex)))
                }
            }
        }
        return segments
    }

    fun extractFormulaAttachment(raw: String): ExtractedFormulaAttachment? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null

        if (trimmed.startsWith("$$") && trimmed.endsWith("$$") && trimmed.length > 4) {
            val inner = trimmed.substring(2, trimmed.length - 2).trim()
            if (inner.isNotEmpty() && !inner.contains("$$")) {
                return ExtractedFormulaAttachment(normalizeHorizontalDisplayLaTeX(inner), "")
            }
        }
        if (trimmed.startsWith("\\[") && trimmed.endsWith("\\]") && trimmed.length > 4) {
            val inner = trimmed.substring(2, trimmed.length - 2).trim()
            if (inner.isNotEmpty() && !inner.contains("\\]")) {
                return ExtractedFormulaAttachment(normalizeHorizontalDisplayLaTeX(inner), "")
            }
        }
        if (trimmed.startsWith("\\(") && trimmed.endsWith("\\)") && trimmed.length > 4) {
            val inner = trimmed.substring(2, trimmed.length - 2).trim()
            if (inner.isNotEmpty() && !inner.contains("\\)")) {
                return ExtractedFormulaAttachment(normalizeHorizontalDisplayLaTeX(inner), "")
            }
        }

        val segments = parseInlineSegments(trimmed, allowUnclosedTrailing = true, detectBareLaTeX = true)
        val formulas = mutableListOf<String>()
        val textParts = mutableListOf<String>()
        for (seg in segments) {
            when (seg) {
                is MathInlineSegment.DisplayMath -> {
                    val cleaned = normalizeHorizontalDisplayLaTeX(seg.latex)
                    if (cleaned.isNotEmpty()) formulas += cleaned
                }
                is MathInlineSegment.InlineMath -> {
                    val cleaned = normalizeHorizontalDisplayLaTeX(seg.latex)
                    if (cleaned.isNotEmpty()) formulas += cleaned
                }
                is MathInlineSegment.Text -> textParts += seg.text
            }
        }
        if (formulas.isEmpty()) return null
        val joinedMath = formulas.joinToString(" ")
        val remaining = textParts.joinToString(" ")
            .replace(multiSpaceRegex, " ")
            .trim()
        val trivialOnly = remaining.all { it in ":：;；,，.。=" || it.isWhitespace() }
        return ExtractedFormulaAttachment(
            latex = joinedMath,
            remainingText = if (trivialOnly) "" else remaining,
        )
    }

    fun normalizeHorizontalDisplayLaTeX(raw: String): String {
        val trimmed = raw.trim()
        if (!trimmed.contains('\n') && !trimmed.contains('\r')) return trimmed
        if (trimmed.contains("\\\\") || trimmed.contains("\\begin{")) return trimmed
        return trimmed
            .replace(newlineRegex, " ")
            .replace(multiSpaceRegex, " ")
            .trim()
    }

    private fun looksLikeStandaloneDisplayFormula(latex: String): Boolean {
        if (latex.length >= 24) return true
        return displayTokens.any { latex.contains(it) }
    }

    private fun matchBareMathEnvironment(
        chars: CharArray,
        start: Int,
        allowUnclosedTrailing: Boolean,
    ): Pair<String, Int>? {
        val prefix = "\\begin{"
        val n = chars.size
        if (start + prefix.length >= n) return null
        for (k in prefix.indices) {
            if (chars[start + k] != prefix[k]) return null
        }
        var nameEnd = start + prefix.length
        while (nameEnd < n && chars[nameEnd] != '}' && chars[nameEnd] != '\n') nameEnd++
        if (nameEnd >= n || chars[nameEnd] != '}') return null
        val envName = String(chars, start + prefix.length, nameEnd - (start + prefix.length)).trim()
        if (envName !in bareMathEnvironments) return null

        val endToken = "\\end{$envName}"
        var search = nameEnd + 1
        while (search + endToken.length <= n) {
            var matched = true
            for (k in endToken.indices) {
                if (chars[search + k] != endToken[k]) {
                    matched = false
                    break
                }
            }
            if (matched) {
                val endIdx = search + endToken.length
                val body = String(chars, start, endIdx - start).trim()
                return body to endIdx
            }
            search++
        }
        if (allowUnclosedTrailing) {
            val body = String(chars, start, n - start).trim()
            if (body.isNotEmpty()) return body to n
        }
        return null
    }

    private fun matchBareLaTeXExpression(
        chars: CharArray,
        backslashIdx: Int,
        textBuf: StringBuilder,
    ): Triple<String, Int, Boolean>? {
        val n = chars.size
        var cmdEnd = backslashIdx + 1
        while (cmdEnd < n && chars[cmdEnd].isAsciiLetter()) cmdEnd++
        if (cmdEnd <= backslashIdx + 1) return null
        val cmd = String(chars, backslashIdx + 1, cmdEnd - (backslashIdx + 1))
        if (cmd !in bareMathCommands) return null

        if (isInsideFilesystemOrNetworkPath(chars, backslashIdx, cmdEnd)) {
            return null
        }

        val prefix = popTrailingMathPrefix(textBuf)
        val endIdx = scanBareMathForward(chars, backslashIdx)
        val core = String(chars, backslashIdx, endIdx - backslashIdx)
        val combined = (prefix + core).trim()
        if (combined.isEmpty()) {
            textBuf.append(prefix)
            return null
        }
        return Triple(combined, endIdx, combined.contains('\n'))
    }

    private fun isInsideFilesystemOrNetworkPath(chars: CharArray, backslashIdx: Int, cmdEnd: Int): Boolean {
        val n = chars.size
        var tokStart = backslashIdx
        while (tokStart > 0) {
            val prev = chars[tokStart - 1]
            if (prev.isWhitespace() || prev == '$' || prev == '`' || prev == '"' || prev == '\'' || prev == '(' || prev == '[') {
                break
            }
            if (!prev.isAscii()) break
            tokStart--
        }

        // 1a. Windows drive prefix (`C:\...`, `D:\...`)
        if (tokStart + 2 < n && chars[tokStart].isAsciiLetter() && chars[tokStart + 1] == ':' && chars[tokStart + 2] == '\\') {
            return true
        }
        // 1b. UNC network path (`\\server\share\...`)
        if (tokStart + 2 < n && chars[tokStart] == '\\' && chars[tokStart + 1] == '\\' &&
            (chars[tokStart + 2].isAsciiLetter() || chars[tokStart + 2].isAsciiDigit())
        ) {
            return true
        }
        // 1c. Relative Windows path (`.\...` or `..\...`)
        if (tokStart + 1 < n && chars[tokStart] == '.' && chars[tokStart + 1] == '\\') return true
        if (tokStart + 2 < n && chars[tokStart] == '.' && chars[tokStart + 1] == '.' && chars[tokStart + 2] == '\\') return true

        // 1d. URL scheme (`https://...`, `file://...`)
        if (backslashIdx > tokStart) {
            val prefixToken = String(chars, tokStart, backslashIdx - tokStart)
            if (prefixToken.contains("://")) return true
        }

        // 2. Single-backslash path segment after `\cmd` followed by `.ext` or another `\`
        if (cmdEnd + 1 < n && chars[cmdEnd] == '\\' &&
            (chars[cmdEnd + 1].isAsciiLetter() || chars[cmdEnd + 1].isAsciiDigit() || chars[cmdEnd + 1] == '.' || chars[cmdEnd + 1] == '_')
        ) {
            var scan = cmdEnd + 1
            while (scan < n && !chars[scan].isWhitespace() && chars[scan].isAscii()) {
                val c = chars[scan]
                if (c == '.' || c == '\\') return true
                if (c == '{' || c == '^' || c == '_' || c == '=') break
                scan++
            }
        }
        return false
    }

    private fun matchBareBraceScriptExpression(
        chars: CharArray,
        scriptIndex: Int,
        textBuf: StringBuilder,
    ): Triple<String, Int, Boolean>? {
        if (textBuf.isEmpty()) return null
        val last = textBuf[textBuf.length - 1]
        if (!(last.isAsciiLetter() || last.isAsciiDigit() || last == ')' || last == ']' || last == '}')) return null
        if (textBuf.endsWith("://")) return null

        val prefix = popTrailingMathPrefix(textBuf)
        if (prefix.isBlank()) {
            textBuf.append(prefix)
            return null
        }
        val endIdx = scanBareMathForward(chars, scriptIndex)
        val core = String(chars, scriptIndex, endIdx - scriptIndex)
        val combined = (prefix + core).trim()
        if (combined.isEmpty()) {
            textBuf.append(prefix)
            return null
        }
        return Triple(combined, endIdx, combined.contains('\n'))
    }

    private fun popTrailingMathPrefix(textBuf: StringBuilder): String {
        if (textBuf.isEmpty()) return ""
        val buf = textBuf.toString()
        var idx = buf.length
        while (idx > 0) {
            val c = buf[idx - 1]
            if (isBareMathChar(c) || c == ' ') {
                if (c.isAsciiLetter()) {
                    var wordStart = idx - 1
                    while (wordStart > 0 && buf[wordStart - 1].isAsciiLetter()) wordStart--
                    val word = buf.substring(wordStart, idx)
                    val lower = word.lowercase()
                    if ((word.length >= 4 || lower in trailingPrefixStopWords) && lower !in allowedMathWords) break
                    idx = wordStart
                    continue
                }
                idx--
            } else {
                break
            }
        }
        while (idx < buf.length && buf[idx] == ' ') idx++
        if (idx >= buf.length) return ""
        val prefix = buf.substring(idx)
        textBuf.setLength(idx)
        return prefix
    }

    private fun scanBareMathForward(chars: CharArray, start: Int): Int {
        val n = chars.size
        var i = start
        var braceDepth = 0
        var parenDepth = 0
        var bracketDepth = 0

        while (i < n) {
            val c = chars[i]
            if (c == '\\') {
                i++
                if (i < n) {
                    if (chars[i].isAsciiLetter()) {
                        while (i < n && chars[i].isAsciiLetter()) i++
                    } else {
                        i++
                    }
                }
                continue
            }
            when (c) {
                '{' -> { braceDepth++; i++; continue }
                '}' -> if (braceDepth > 0) { braceDepth--; i++; continue } else break
                '(' -> { parenDepth++; i++; continue }
                ')' -> if (parenDepth > 0) { parenDepth--; i++; continue } else break
                '[' -> { bracketDepth++; i++; continue }
                ']' -> if (bracketDepth > 0) { bracketDepth--; i++; continue } else break
            }
            if (braceDepth > 0) {
                if (c == '\n' && i + 1 < n && chars[i + 1] == '\n') break
                i++
                continue
            }
            if (c == '\r') { i++; continue }
            if (c == '\n') {
                var nextIdx = i + 1
                while (nextIdx < n && (chars[nextIdx] == ' ' || chars[nextIdx] == '\t' || chars[nextIdx] == '\r')) {
                    nextIdx++
                }
                if (nextIdx < n && chars[nextIdx] != '\n' && shouldContinueBareMathOnNextLine(chars, nextIdx)) {
                    i = nextIdx
                    continue
                }
                break
            }
            if (c == '$' || c == '`') break
            if (!c.isAscii()) {
                if (c !in allowedUnicodeMath) break
                i++
                continue
            }
            if (c.isAsciiLetter()) {
                var wEnd = i
                while (wEnd < n && chars[wEnd].isAsciiLetter()) wEnd++
                val word = String(chars, i, wEnd - i)
                if (word.length >= 3 && word.lowercase() !in allowedMathWords) break
                i = wEnd
                continue
            }
            if (isBareMathChar(c) || c == ' ') {
                i++
                continue
            }
            break
        }

        // Preserve escaped TeX spacing/punctuation commands (`\!`, `\;`, `\,`, `\:`)
        while (i > start && chars[i - 1] in trailingStopChars) {
            var bsCount = 0
            var k = i - 2
            while (k >= start && chars[k] == '\\') {
                bsCount++
                k--
            }
            if (bsCount % 2 == 1) break
            i--
        }
        return i
    }

    private fun shouldContinueBareMathOnNextLine(chars: CharArray, lineStart: Int): Boolean {
        val n = chars.size
        if (lineStart >= n) return false
        val first = chars[lineStart]
        if (first == '\\' && lineStart + 1 < n) {
            val next = chars[lineStart + 1]
            if (next in ";,:! ") return true
            if (next.isAsciiLetter()) {
                var end = lineStart + 1
                while (end < n && chars[end].isAsciiLetter()) end++
                val cmd = String(chars, lineStart + 1, end - (lineStart + 1))
                if (cmd in bareMathCommands || cmd == "begin" || cmd == "end") {
                    return !isInsideFilesystemOrNetworkPath(chars, lineStart, end)
                }
            }
            return false
        }
        if (first == '{') return true
        if (first in "+-=<>^_([|±×÷·≤≥≠≈→⇒") return true
        return false
    }

    private fun isBareMathChar(c: Char): Boolean {
        if (c.isAsciiLetter() || c.isAsciiDigit()) return true
        return c in "+-*/=<>^_{}()[]|',.!;: &" && c != ' '
    }

    private fun findClosingBackslashDelimiter(chars: CharArray, start: Int, closingChar: Char): Int? {
        val n = chars.size
        var j = start
        while (j + 1 < n) {
            if (chars[j] == '\\') {
                if (chars[j + 1] == closingChar) return j
                j += 2
                continue
            }
            j++
        }
        return null
    }

    private fun findClosingDoubleDollar(chars: CharArray, start: Int): Int? {
        val n = chars.size
        var j = start
        while (j + 1 < n) {
            if (chars[j] == '\\' && j + 1 < n) {
                j += 2
                continue
            }
            if (chars[j] == '$' && chars[j + 1] == '$') return j
            j++
        }
        return null
    }

    private fun findClosingSingleDollar(chars: CharArray, openIndex: Int): Int? {
        val n = chars.size
        val start = openIndex + 1
        if (start >= n || chars[start] == '$') return null
        val hasLeadingSpace = chars[start].isWhitespace()

        var j = start
        while (j < n) {
            val c = chars[j]
            if (c == '\\') {
                j += 2
                continue
            }
            if (c == '\n' && j + 1 < n && chars[j + 1] == '\n') return null
            if (c == '$') {
                if (j + 1 < n && (chars[j + 1] == '$' || chars[j + 1].isAsciiDigit())) return null
                val rawInner = String(chars, start, j - start)
                val trimmedInner = rawInner.trim()
                if (trimmedInner.isEmpty()) return null
                if (isLikelyCurrencySpan(trimmedInner)) return null
                val hasTrailingSpace = chars[j - 1].isWhitespace()
                if (hasLeadingSpace || hasTrailingSpace) {
                    if (!looksLikeSpacedInlineMath(trimmedInner)) return null
                }
                return j
            }
            j++
        }
        return null
    }

    private fun looksLikeSpacedInlineMath(candidate: String): Boolean {
        if (candidate.any { it in mathTriggers }) return true
        val stripped = candidate.replace(",", "").replace(".", "")
        if (stripped.isNotEmpty() && stripped.all { it.isAsciiDigit() }) return false
        val words = candidate.split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.size > 2 && words.all { w -> w.length >= 3 && w.all { it.isLetter() } }) return false
        return candidate.length <= 48 && candidate.any { it.isAsciiLetter() }
    }

    private fun isLikelyCurrencySpan(inner: String): Boolean {
        val first = inner.firstOrNull() ?: return false
        if (!first.isAsciiDigit()) return false
        if (inner.any { it in currencyIndicators }) return false
        return inner.contains(' ') && inner.any { it.isLetter() }
    }

    private fun looksLikeUnclosedInlineMath(candidate: String): Boolean {
        if (candidate.isEmpty()) return false
        if (candidate.any { it in mathTriggers }) return true
        val stripped = candidate.replace(",", "").replace(".", "")
        if (stripped.isNotEmpty() && stripped.all { it.isAsciiDigit() }) return false
        return candidate.length <= 40 && candidate.any { it.isAsciiLetter() }
    }
}

object MarkdownBlockParser {
    private val imageRegex = Regex(
        """!\[([^\]]*)\]\(((?:https?://|data:image/|file://)[^\s)]+|(?:\./)?[^\s)]+\.(?:png|jpe?g|webp|gif|svg))\)""",
        RegexOption.IGNORE_CASE,
    )

    fun parse(raw: String, isStreaming: Boolean = false): List<MarkdownBlock> {
        if (raw.isEmpty()) return emptyList()
        val lines = raw.split("\r\n", "\n", "\r")
        return parseLines(lines, isStreaming = isStreaming)
    }

    /**
     * O(delta) stateful incremental streaming cursor with exact full-prefix verification
     * (zero cross-talk between similar conversations) and trailing-offset tracking
     * (zero O(N^2) rescanning on 24,000-char zero-newline replies).
     */
    class StreamingCursor {
        private sealed class Mode {
            data object Normal : Mode()
            data class CodeFence(
                val lang: String,
                val fenceChar: Char,
                val fenceCount: Int,
                val body: StringBuilder,
                var hasLines: Boolean,
            ) : Mode()
            data class MultilineMath(
                val closingToken: String,
                val rawLines: MutableList<String>,
                val collectedBody: StringBuilder,
                var hasCollected: Boolean,
            ) : Mode()
            data class Details(
                val rawLines: MutableList<String>,
                val collectedBody: StringBuilder,
                var hasCollected: Boolean,
            ) : Mode()
        }

        private val committedBlocks = mutableListOf<MarkdownBlock>()
        private var mode: Mode = Mode.Normal
        private var canContinueLastListItem = false
        private val proseBuffer = StringBuilder()
        private var proseMayContainDisplayMath = false
        private var blockquoteLines: MutableList<String>? = null
        private var pendingPipeHeaderLine: String? = null
        private var tableRows: MutableList<List<String>>? = null
        private var tableAlignments: List<MarkdownTableColumnAlignment> = emptyList()

        private var consumedCharOffset = 0
        private var lastScannedTrailingOffset = 0
        private val consumedPrefixSnapshot = StringBuilder()

        fun reset() {
            committedBlocks.clear()
            mode = Mode.Normal
            canContinueLastListItem = false
            proseBuffer.setLength(0)
            proseMayContainDisplayMath = false
            blockquoteLines = null
            pendingPipeHeaderLine = null
            tableRows = null
            tableAlignments = emptyList()
            consumedCharOffset = 0
            lastScannedTrailingOffset = 0
            consumedPrefixSnapshot.setLength(0)
        }

        fun replace(markdown: String, isStreaming: Boolean): List<MarkdownBlock> {
            reset()
            return update(markdown, isStreaming)
        }

        fun update(markdown: String, isStreaming: Boolean): List<MarkdownBlock> {
            if (markdown.isEmpty()) {
                reset()
                return emptyList()
            }

            val totalLen = markdown.length
            if (consumedCharOffset > 0) {
                val canContinue = totalLen >= consumedCharOffset &&
                    markdown.regionMatches(0, consumedPrefixSnapshot, 0, consumedCharOffset)
                if (!canContinue) {
                    reset()
                }
            }
            if (totalLen < lastScannedTrailingOffset) {
                lastScannedTrailingOffset = consumedCharOffset
            }

            var lineStart = consumedCharOffset
            var searchStart = maxOf(consumedCharOffset, lastScannedTrailingOffset)
            val prevConsumed = consumedCharOffset

            while (searchStart < totalLen) {
                val newlineIdx = markdown.indexOf('\n', searchStart)
                if (newlineIdx < 0) break
                val lineEnd = if (newlineIdx > lineStart && markdown[newlineIdx - 1] == '\r') newlineIdx - 1 else newlineIdx
                consumeCompleteLine(markdown.substring(lineStart, lineEnd))
                consumedCharOffset = newlineIdx + 1
                lineStart = consumedCharOffset
                searchStart = consumedCharOffset
            }

            lastScannedTrailingOffset = totalLen
            if (consumedCharOffset > prevConsumed) {
                consumedPrefixSnapshot.append(markdown, prevConsumed, consumedCharOffset)
            }

            val trailing = if (lineStart < totalLen) markdown.substring(lineStart) else null
            return snapshotBlocks(trailing, isStreaming)
        }

        private fun deepCopy(): StreamingCursor {
            val copy = StreamingCursor()
            copy.committedBlocks.addAll(committedBlocks)
            copy.mode = when (val m = mode) {
                Mode.Normal -> Mode.Normal
                is Mode.CodeFence -> Mode.CodeFence(m.lang, m.fenceChar, m.fenceCount, StringBuilder(m.body), m.hasLines)
                is Mode.MultilineMath -> Mode.MultilineMath(
                    m.closingToken,
                    m.rawLines.toMutableList(),
                    StringBuilder(m.collectedBody),
                    m.hasCollected,
                )
                is Mode.Details -> Mode.Details(
                    m.rawLines.toMutableList(),
                    StringBuilder(m.collectedBody),
                    m.hasCollected,
                )
            }
            copy.canContinueLastListItem = canContinueLastListItem
            copy.proseBuffer.append(proseBuffer)
            copy.proseMayContainDisplayMath = proseMayContainDisplayMath
            copy.blockquoteLines = blockquoteLines?.toMutableList()
            copy.pendingPipeHeaderLine = pendingPipeHeaderLine
            copy.tableRows = tableRows?.toMutableList()
            copy.tableAlignments = tableAlignments
            copy.consumedCharOffset = consumedCharOffset
            copy.lastScannedTrailingOffset = lastScannedTrailingOffset
            return copy
        }

        private fun flushProseIntoCommitted() {
            val trimmed = proseBuffer.toString().trim()
            if (trimmed.isNotEmpty()) {
                if (proseMayContainDisplayMath) {
                    appendProseSplittingInlineDisplayMath(trimmed, committedBlocks, isStreaming = false)
                } else {
                    committedBlocks += MarkdownBlock.Prose(trimmed)
                }
            }
            proseBuffer.setLength(0)
            proseMayContainDisplayMath = false
        }

        private fun flushBlockquoteIntoCommitted() {
            val ql = blockquoteLines ?: return
            val joined = ql.joinToString("\n").trim()
            if (joined.isNotEmpty()) {
                committedBlocks += MarkdownBlock.Blockquote(joined)
            }
            blockquoteLines = null
        }

        private fun flushTableIntoCommitted() {
            val rows = tableRows
            if (rows != null) {
                if (rows.isNotEmpty()) {
                    committedBlocks += MarkdownBlock.Table(rows.toList(), tableAlignments)
                }
                tableRows = null
                tableAlignments = emptyList()
            }
            val pendingHeader = pendingPipeHeaderLine
            if (pendingHeader != null) {
                pendingPipeHeaderLine = null
                appendProseLine(pendingHeader)
            }
        }

        private fun appendProseLine(line: String) {
            if (proseBuffer.isNotEmpty()) proseBuffer.append('\n')
            proseBuffer.append(line)
            if (!proseMayContainDisplayMath && (line.contains("$$") || line.contains("\\[") || line.contains("\\begin{"))) {
                proseMayContainDisplayMath = true
            }
        }

        private fun consumeCompleteLine(line: String) {
            val trimmed = line.trim()

            when (val m = mode) {
                is Mode.CodeFence -> {
                    if (isFenceClosing(trimmed, m.fenceChar, m.fenceCount)) {
                        val body = m.body.toString()
                        if (m.lang.equals("math", ignoreCase = true)) {
                            val mathTrimmed = body.trim()
                            if (mathTrimmed.isNotEmpty()) committedBlocks += MarkdownBlock.MathBlock(mathTrimmed)
                        } else {
                            committedBlocks += MarkdownBlock.Code(m.lang.ifEmpty { "code" }, body)
                        }
                        mode = Mode.Normal
                    } else {
                        if (m.hasLines) m.body.append('\n')
                        m.body.append(line)
                        m.hasLines = true
                    }
                    return
                }
                is Mode.MultilineMath -> {
                    val closeIdx = line.indexOf(m.closingToken)
                    if (closeIdx >= 0) {
                        val before = line.substring(0, closeIdx)
                        if (before.isNotBlank()) {
                            if (m.hasCollected) m.collectedBody.append('\n')
                            m.collectedBody.append(before)
                        }
                        val finalMath = m.collectedBody.toString().trim()
                        if (finalMath.isNotEmpty()) committedBlocks += MarkdownBlock.MathBlock(finalMath)
                        mode = Mode.Normal
                    } else {
                        m.rawLines += line
                        if (m.hasCollected) m.collectedBody.append('\n')
                        m.collectedBody.append(line)
                        m.hasCollected = true
                    }
                    return
                }
                is Mode.Details -> {
                    val closeIdx = line.indexOf("</details>", ignoreCase = true)
                    if (closeIdx >= 0) {
                        val before = line.substring(0, closeIdx)
                        if (before.isNotBlank()) {
                            if (m.hasCollected) m.collectedBody.append('\n')
                            m.collectedBody.append(before)
                        }
                        committedBlocks += makeDetailsBlock(m.collectedBody.toString())
                        mode = Mode.Normal
                    } else {
                        m.rawLines += line
                        if (m.hasCollected) m.collectedBody.append('\n')
                        m.collectedBody.append(line)
                        m.hasCollected = true
                    }
                    return
                }
                Mode.Normal -> Unit
            }

            if (blockquoteLines != null) {
                val quoteBody = parseBlockquoteLine(trimmed)
                if (quoteBody != null) {
                    blockquoteLines?.add(quoteBody)
                    return
                } else {
                    flushBlockquoteIntoCommitted()
                }
            }

            if (tableRows != null) {
                if (looksLikePipeTableRow(trimmed)) {
                    val cells = splitTableRowCells(trimmed)
                    if (!isTableSeparatorCells(cells)) {
                        tableRows?.add(cells)
                    }
                    return
                } else {
                    flushTableIntoCommitted()
                }
            }

            val pendingHeader = pendingPipeHeaderLine
            if (pendingHeader != null) {
                pendingPipeHeaderLine = null
                if (isTableSeparatorRow(trimmed)) {
                    flushProseIntoCommitted()
                    val headerCells = splitTableRowCells(pendingHeader.trim())
                    val rows = mutableListOf<List<String>>()
                    if (headerCells.isNotEmpty() && !isTableSeparatorCells(headerCells)) {
                        rows += headerCells
                    }
                    tableRows = rows
                    tableAlignments = MarkdownTableFormatting.parseSeparatorAlignments(splitTableRowCells(trimmed))
                    return
                } else {
                    appendProseLine(pendingHeader)
                }
            }

            if (trimmed.isEmpty()) {
                canContinueLastListItem = false
                flushProseIntoCommitted()
                return
            }

            val fence = fenceOpening(trimmed)
            if (fence != null) {
                canContinueLastListItem = false
                flushProseIntoCommitted()
                mode = Mode.CodeFence(fence.lang, fence.char, fence.count, StringBuilder(), false)
                return
            }

            val detailsRemainder = detailsOpeningRemainder(trimmed)
            if (detailsRemainder != null) {
                canContinueLastListItem = false
                flushProseIntoCommitted()
                val closeIdx = detailsRemainder.indexOf("</details>", ignoreCase = true)
                if (closeIdx >= 0) {
                    committedBlocks += makeDetailsBlock(detailsRemainder.substring(0, closeIdx))
                    return
                }
                val hasFirst = detailsRemainder.isNotBlank()
                mode = Mode.Details(
                    rawLines = mutableListOf(line),
                    collectedBody = StringBuilder(if (hasFirst) detailsRemainder else ""),
                    hasCollected = hasFirst,
                )
                return
            }

            if (trimmed.startsWith("$$")) {
                canContinueLastListItem = false
                val afterOpen = trimmed.substring(2)
                val firstClose = afterOpen.indexOf("$$")
                if (firstClose >= 0) {
                    if (firstClose == afterOpen.length - 2) {
                        val body = afterOpen.substring(0, firstClose).trim()
                        if (body.isNotEmpty()) {
                            flushProseIntoCommitted()
                            committedBlocks += MarkdownBlock.MathBlock(body)
                            return
                        }
                    }
                    // Multiple $$...$$ blocks or trailing text on the same line: split via inline display-math pass.
                    appendProseLine(line)
                    return
                }
                flushProseIntoCommitted()
                val firstHas = afterOpen.isNotBlank()
                mode = Mode.MultilineMath(
                    closingToken = "$$",
                    rawLines = mutableListOf(line),
                    collectedBody = StringBuilder(if (firstHas) afterOpen else ""),
                    hasCollected = firstHas,
                )
                return
            }

            if (trimmed.startsWith("\\[")) {
                canContinueLastListItem = false
                val afterOpen = trimmed.substring(2)
                val firstClose = afterOpen.indexOf("\\]")
                if (firstClose >= 0) {
                    if (firstClose == afterOpen.length - 2) {
                        val body = afterOpen.substring(0, firstClose).trim()
                        if (body.isNotEmpty()) {
                            flushProseIntoCommitted()
                            committedBlocks += MarkdownBlock.MathBlock(body)
                            return
                        }
                    }
                    appendProseLine(line)
                    return
                }
                flushProseIntoCommitted()
                val firstHas = afterOpen.isNotBlank()
                mode = Mode.MultilineMath(
                    closingToken = "\\]",
                    rawLines = mutableListOf(line),
                    collectedBody = StringBuilder(if (firstHas) afterOpen else ""),
                    hasCollected = firstHas,
                )
                return
            }

            if (isHorizontalRule(trimmed)) {
                canContinueLastListItem = false
                flushProseIntoCommitted()
                committedBlocks += MarkdownBlock.Divider
                return
            }

            val heading = parseHeading(trimmed)
            if (heading != null) {
                canContinueLastListItem = false
                flushProseIntoCommitted()
                committedBlocks += MarkdownBlock.Heading(heading.first, heading.second)
                return
            }

            val quoteStart = parseBlockquoteLine(trimmed)
            if (quoteStart != null) {
                canContinueLastListItem = false
                flushProseIntoCommitted()
                blockquoteLines = mutableListOf(quoteStart)
                return
            }

            val listBlock = parseListLine(line, trimmed)
            if (listBlock != null) {
                flushProseIntoCommitted()
                val singleImg = if (listBlock is MarkdownBlock.BulletItem) extractSingleImage(listBlock.text) else null
                if (singleImg != null) {
                    committedBlocks += singleImg
                    canContinueLastListItem = false
                } else {
                    committedBlocks += listBlock
                    canContinueLastListItem = true
                }
                return
            }

            val ordered = parseOrderedListLine(line, trimmed)
            if (ordered != null) {
                flushProseIntoCommitted()
                val singleImg = extractSingleImage(ordered.text)
                if (singleImg != null) {
                    committedBlocks += singleImg
                    canContinueLastListItem = false
                } else {
                    committedBlocks += ordered
                    canContinueLastListItem = true
                }
                return
            }

            if (trimmed.contains("![") && trimmed.contains("](")) {
                val matches = imageRegex.findAll(line).toList()
                if (matches.isNotEmpty()) {
                    canContinueLastListItem = false
                    flushProseIntoCommitted()
                    var cursor = 0
                    for (m in matches) {
                        val before = line.substring(cursor, m.range.first).trim()
                        if (before.isNotEmpty()) {
                            appendProseSplittingInlineDisplayMath(before, committedBlocks, isStreaming = false)
                        }
                        committedBlocks += MarkdownBlock.Image(
                            alt = m.groupValues[1].trim(),
                            url = m.groupValues[2].trim(),
                        )
                        cursor = m.range.last + 1
                    }
                    val after = line.substring(cursor).trim()
                    if (after.isNotEmpty()) {
                        appendProseSplittingInlineDisplayMath(after, committedBlocks, isStreaming = false)
                    }
                    return
                }
            }

            if (looksLikePipeTableRow(trimmed)) {
                canContinueLastListItem = false
                pendingPipeHeaderLine = line
                return
            }

            if (canContinueLastListItem &&
                proseBuffer.isEmpty() &&
                hasListContinuationIndent(line) &&
                appendContinuation(trimmed, committedBlocks)
            ) {
                return
            }

            canContinueLastListItem = false
            appendProseLine(line)
        }

        private fun snapshotBlocks(trailingIncompleteLine: String?, isStreaming: Boolean): List<MarkdownBlock> {
            val copy = deepCopy()
            if (trailingIncompleteLine != null) {
                val cleaned = if (trailingIncompleteLine.endsWith('\r')) {
                    trailingIncompleteLine.dropLast(1)
                } else {
                    trailingIncompleteLine
                }
                copy.consumeCompleteLine(cleaned)
            }

            when (val m = copy.mode) {
                is Mode.CodeFence -> {
                    val body = m.body.toString()
                    if (m.lang.equals("math", ignoreCase = true)) {
                        val mathTrimmed = body.trim()
                        if (mathTrimmed.isNotEmpty()) copy.committedBlocks += MarkdownBlock.MathBlock(mathTrimmed)
                    } else {
                        copy.committedBlocks += MarkdownBlock.Code(m.lang.ifEmpty { "code" }, body)
                    }
                }
                is Mode.MultilineMath -> {
                    if (isStreaming) {
                        val trimmed = m.collectedBody.toString().trim()
                        if (trimmed.isNotEmpty()) copy.committedBlocks += MarkdownBlock.MathBlock(trimmed)
                    } else {
                        copy.committedBlocks += parseLines(m.rawLines, isStreaming = false)
                    }
                }
                is Mode.Details -> {
                    copy.committedBlocks += makeDetailsBlock(m.collectedBody.toString())
                }
                Mode.Normal -> {
                    copy.flushBlockquoteIntoCommitted()
                    copy.flushTableIntoCommitted()
                    val trimmedProse = copy.proseBuffer.toString().trim()
                    if (trimmedProse.isNotEmpty()) {
                        if (copy.proseMayContainDisplayMath) {
                            appendProseSplittingInlineDisplayMath(trimmedProse, copy.committedBlocks, isStreaming = isStreaming)
                        } else {
                            copy.committedBlocks += MarkdownBlock.Prose(trimmedProse)
                        }
                    }
                }
            }
            return copy.committedBlocks.toList()
        }
    }

    fun splitStablePrefixAndTail(raw: String): Pair<String, String> {
        if (raw.isEmpty()) return "" to ""
        var openFenceChar: Char? = null
        var openFenceCount = 0
        var inDoubleDollar = false
        var inBracketMath = false
        var lastSafeSplit: Int? = null

        var lineStart = 0
        val n = raw.length
        while (lineStart < n) {
            val nl = raw.indexOf('\n', lineStart)
            val lineEnd = if (nl >= 0) nl else n
            val nextStart = if (nl >= 0) nl + 1 else n
            val trimmed = raw.substring(lineStart, lineEnd).trim()

            val fChar = openFenceChar
            if (fChar != null) {
                if (isFenceClosing(trimmed, fChar, openFenceCount)) {
                    openFenceChar = null
                    openFenceCount = 0
                }
            } else {
                val fence = fenceOpening(trimmed)
                if (fence != null) {
                    openFenceChar = fence.char
                    openFenceCount = fence.count
                } else if (!inBracketMath && trimmed.startsWith("$$")) {
                    val rest = trimmed.substring(2)
                    if (!rest.contains("$$")) {
                        inDoubleDollar = !inDoubleDollar
                    }
                } else if (inDoubleDollar && trimmed.contains("$$")) {
                    inDoubleDollar = false
                } else if (!inDoubleDollar && trimmed.startsWith("\\[")) {
                    val rest = trimmed.substring(2)
                    if (!rest.contains("\\]")) {
                        inBracketMath = true
                    }
                } else if (inBracketMath && trimmed.contains("\\]")) {
                    inBracketMath = false
                } else if (trimmed.isEmpty() && !inDoubleDollar && !inBracketMath && nextStart < n) {
                    lastSafeSplit = nextStart
                }
            }
            lineStart = nextStart
        }

        val split = lastSafeSplit ?: return "" to raw
        if (split <= 0 || split >= n) return "" to raw
        return raw.substring(0, split) to raw.substring(split)
    }

    private fun parseLines(lines: List<String>, isStreaming: Boolean): List<MarkdownBlock> {
        val blocks = mutableListOf<MarkdownBlock>()
        val proseBuf = mutableListOf<String>()
        var canContinueLastListItem = false
        var i = 0

        fun flushProse() {
            val joined = proseBuf.joinToString("\n").trim()
            if (joined.isNotEmpty()) {
                appendProseSplittingInlineDisplayMath(joined, blocks, isStreaming)
            }
            proseBuf.clear()
        }

        while (i < lines.size) {
            val line = lines[i]
            val trimmed = line.trim()

            if (trimmed.isEmpty()) {
                canContinueLastListItem = false
                flushProse()
                i++
                continue
            }

            val fence = fenceOpening(trimmed)
            if (fence != null) {
                canContinueLastListItem = false
                flushProse()
                val codeLines = mutableListOf<String>()
                i++
                while (i < lines.size) {
                    if (isFenceClosing(lines[i].trim(), fence.char, fence.count)) {
                        i++
                        break
                    }
                    codeLines += lines[i]
                    i++
                }
                val body = codeLines.joinToString("\n")
                if (fence.lang.equals("math", ignoreCase = true)) {
                    val mathTrimmed = body.trim()
                    if (mathTrimmed.isNotEmpty()) blocks += MarkdownBlock.MathBlock(mathTrimmed)
                } else {
                    blocks += MarkdownBlock.Code(fence.lang.ifEmpty { "code" }, body)
                }
                continue
            }

            val detailsRemainder = detailsOpeningRemainder(trimmed)
            if (detailsRemainder != null) {
                canContinueLastListItem = false
                flushProse()
                val inlineClose = detailsRemainder.indexOf("</details>", ignoreCase = true)
                if (inlineClose >= 0) {
                    blocks += makeDetailsBlock(detailsRemainder.substring(0, inlineClose))
                    i++
                    continue
                }
                val collected = mutableListOf<String>()
                if (detailsRemainder.isNotBlank()) collected += detailsRemainder
                i++
                while (i < lines.size) {
                    val cur = lines[i]
                    val closeIdx = cur.indexOf("</details>", ignoreCase = true)
                    if (closeIdx >= 0) {
                        val before = cur.substring(0, closeIdx)
                        if (before.isNotBlank()) collected += before
                        i++
                        break
                    }
                    collected += cur
                    i++
                }
                blocks += makeDetailsBlock(collected.joinToString("\n"))
                continue
            }

            if (trimmed.startsWith("$$")) {
                canContinueLastListItem = false
                val afterOpen = trimmed.substring(2)
                val firstClose = afterOpen.indexOf("$$")
                if (firstClose >= 0) {
                    if (firstClose == afterOpen.length - 2) {
                        val body = afterOpen.substring(0, firstClose).trim()
                        if (body.isNotEmpty()) {
                            flushProse()
                            blocks += MarkdownBlock.MathBlock(body)
                            i++
                            continue
                        }
                    }
                    proseBuf += line
                    i++
                    continue
                }
                val multi = collectMultilineMathBlock(lines, i, afterOpen, "$$", isStreaming)
                if (multi != null) {
                    flushProse()
                    if (multi.first.isNotEmpty()) blocks += MarkdownBlock.MathBlock(multi.first)
                    i = multi.second
                    continue
                }
            }

            if (trimmed.startsWith("\\[")) {
                canContinueLastListItem = false
                val afterOpen = trimmed.substring(2)
                val firstClose = afterOpen.indexOf("\\]")
                if (firstClose >= 0) {
                    if (firstClose == afterOpen.length - 2) {
                        val body = afterOpen.substring(0, firstClose).trim()
                        if (body.isNotEmpty()) {
                            flushProse()
                            blocks += MarkdownBlock.MathBlock(body)
                            i++
                            continue
                        }
                    }
                    proseBuf += line
                    i++
                    continue
                }
                val multi = collectMultilineMathBlock(lines, i, afterOpen, "\\]", isStreaming)
                if (multi != null) {
                    flushProse()
                    if (multi.first.isNotEmpty()) blocks += MarkdownBlock.MathBlock(multi.first)
                    i = multi.second
                    continue
                }
            }

            if (isHorizontalRule(trimmed)) {
                canContinueLastListItem = false
                flushProse()
                blocks += MarkdownBlock.Divider
                i++
                continue
            }

            val heading = parseHeading(trimmed)
            if (heading != null) {
                canContinueLastListItem = false
                flushProse()
                blocks += MarkdownBlock.Heading(heading.first, heading.second)
                i++
                continue
            }

            val firstQuote = parseBlockquoteLine(trimmed)
            if (firstQuote != null) {
                canContinueLastListItem = false
                flushProse()
                val quoteLines = mutableListOf(firstQuote)
                i++
                while (i < lines.size) {
                    val qt = parseBlockquoteLine(lines[i].trim())
                    if (qt != null) {
                        quoteLines += qt
                        i++
                    } else {
                        break
                    }
                }
                val joined = quoteLines.joinToString("\n").trim()
                if (joined.isNotEmpty()) blocks += MarkdownBlock.Blockquote(joined)
                continue
            }

            val listBlock = parseListLine(line, trimmed)
            if (listBlock != null) {
                flushProse()
                val singleImg = if (listBlock is MarkdownBlock.BulletItem) extractSingleImage(listBlock.text) else null
                if (singleImg != null) {
                    blocks += singleImg
                    canContinueLastListItem = false
                } else {
                    blocks += listBlock
                    canContinueLastListItem = true
                }
                i++
                continue
            }

            val ordered = parseOrderedListLine(line, trimmed)
            if (ordered != null) {
                flushProse()
                val singleImg = extractSingleImage(ordered.text)
                if (singleImg != null) {
                    blocks += singleImg
                    canContinueLastListItem = false
                } else {
                    blocks += ordered
                    canContinueLastListItem = true
                }
                i++
                continue
            }

            if (trimmed.contains("![") && trimmed.contains("](")) {
                val matches = imageRegex.findAll(line).toList()
                if (matches.isNotEmpty()) {
                    canContinueLastListItem = false
                    flushProse()
                    var cursor = 0
                    for (m in matches) {
                        val before = line.substring(cursor, m.range.first).trim()
                        if (before.isNotEmpty()) appendProseSplittingInlineDisplayMath(before, blocks, isStreaming)
                        blocks += MarkdownBlock.Image(m.groupValues[1].trim(), m.groupValues[2].trim())
                        cursor = m.range.last + 1
                    }
                    val after = line.substring(cursor).trim()
                    if (after.isNotEmpty()) appendProseSplittingInlineDisplayMath(after, blocks, isStreaming)
                    i++
                    continue
                }
            }

            if (looksLikePipeTableRow(trimmed) &&
                i + 1 < lines.size &&
                isTableSeparatorRow(lines[i + 1].trim())
            ) {
                canContinueLastListItem = false
                flushProse()
                val alignments = MarkdownTableFormatting.parseSeparatorAlignments(
                    splitTableRowCells(lines[i + 1].trim()),
                )
                val rows = mutableListOf<List<String>>()
                while (i < lines.size) {
                    val rowLine = lines[i].trim()
                    if (!looksLikePipeTableRow(rowLine)) break
                    val cells = splitTableRowCells(rowLine)
                    if (!isTableSeparatorCells(cells)) rows += cells
                    i++
                }
                if (rows.isNotEmpty()) blocks += MarkdownBlock.Table(rows, alignments)
                continue
            }

            if (canContinueLastListItem &&
                proseBuf.isEmpty() &&
                hasListContinuationIndent(line) &&
                appendContinuation(trimmed, blocks)
            ) {
                i++
                continue
            }

            canContinueLastListItem = false
            proseBuf += line
            i++
        }

        flushProse()
        return blocks
    }

    private data class FenceSpec(val char: Char, val count: Int, val lang: String)

    private fun fenceOpening(trimmed: String): FenceSpec? {
        val first = trimmed.firstOrNull() ?: return null
        if (first != '`' && first != '~') return null
        var count = 0
        while (count < trimmed.length && trimmed[count] == first) count++
        if (count < 3) return null
        val rest = trimmed.substring(count)
        if (first == '`' && rest.contains('`')) return null
        return FenceSpec(first, count, rest.trim())
    }

    private fun isFenceClosing(trimmed: String, char: Char, minCount: Int): Boolean {
        if (trimmed.firstOrNull() != char) return false
        var count = 0
        while (count < trimmed.length && trimmed[count] == char) count++
        if (count < minCount) return false
        return trimmed.substring(count).isBlank()
    }

    private fun parseHeading(trimmed: String): Pair<Int, String>? {
        if (!trimmed.startsWith('#')) return null
        var hashes = 0
        while (hashes < trimmed.length && trimmed[hashes] == '#') hashes++
        if (hashes !in 1..6) return null
        if (hashes >= trimmed.length || trimmed[hashes] != ' ') return null
        val text = trimmed.substring(hashes + 1).trim()
        return if (text.isEmpty()) null else hashes to text
    }

    private fun parseBlockquoteLine(trimmed: String): String? {
        if (!trimmed.startsWith('>')) return null
        val rest = trimmed.substring(1)
        return if (rest.startsWith(' ')) rest.substring(1) else rest
    }

    private fun detailsOpeningRemainder(trimmed: String): String? {
        val lower = trimmed.lowercase()
        if (!lower.startsWith("<details")) return null
        val afterTag = lower.substring("<details".length)
        if (afterTag.isEmpty() || (afterTag[0] != '>' && afterTag[0] != ' ')) return null
        val gt = trimmed.indexOf('>')
        if (gt < 0) return null
        return trimmed.substring(gt + 1)
    }

    private fun makeDetailsBlock(rawBody: String): MarkdownBlock.Details {
        val trimmed = rawBody.trim()
        val openStart = trimmed.indexOf("<summary>", ignoreCase = true)
        if (openStart >= 0) {
            val contentStart = openStart + "<summary>".length
            val closeStart = trimmed.indexOf("</summary>", contentStart, ignoreCase = true)
            if (closeStart >= 0) {
                val summary = trimmed.substring(contentStart, closeStart).trim()
                val before = trimmed.substring(0, openStart).trim()
                val after = trimmed.substring(closeStart + "</summary>".length).trim()
                val body = listOf(before, after).filter { it.isNotEmpty() }.joinToString("\n")
                return MarkdownBlock.Details(summary.ifEmpty { "详情" }, body)
            }
        }
        return MarkdownBlock.Details("详情", trimmed)
    }

    private fun leadingIndentUnits(line: String): Int {
        var units = 0
        for (ch in line) {
            when (ch) {
                ' ' -> units += 1
                '\t' -> units += 2
                else -> break
            }
        }
        return units
    }

    private fun hasListContinuationIndent(line: String): Boolean = leadingIndentUnits(line) >= 2

    private fun appendContinuation(trimmed: String, blocks: MutableList<MarkdownBlock>): Boolean {
        if (blocks.isEmpty()) return false
        val lastIdx = blocks.lastIndex
        return when (val last = blocks[lastIdx]) {
            is MarkdownBlock.BulletItem -> {
                blocks[lastIdx] = last.copy(text = "${last.text}\n$trimmed")
                true
            }
            is MarkdownBlock.TaskItem -> {
                blocks[lastIdx] = last.copy(text = "${last.text}\n$trimmed")
                true
            }
            is MarkdownBlock.NumberedItem -> {
                blocks[lastIdx] = last.copy(text = "${last.text}\n$trimmed")
                true
            }
            else -> false
        }
    }

    private fun extractSingleImage(text: String): MarkdownBlock.Image? {
        val trimmed = text.trim()
        if (!trimmed.startsWith("![") || !trimmed.endsWith(")")) return null
        val match = imageRegex.matchEntire(trimmed) ?: return null
        return MarkdownBlock.Image(match.groupValues[1].trim(), match.groupValues[2].trim())
    }

    private fun parseListLine(line: String, trimmed: String): MarkdownBlock? {
        if (!(trimmed.startsWith("- ") || trimmed.startsWith("* ") || trimmed.startsWith("+ ") ||
                trimmed.startsWith("• ") || trimmed.startsWith("◦ "))
        ) return null
        val indent = minOf(4, leadingIndentUnits(line) / 2)
        val afterMarker = trimmed.substring(2).trim()
        if (afterMarker.isEmpty()) return null
        if (afterMarker.startsWith("[ ] ")) {
            val content = afterMarker.substring(4).trim()
            if (content.isNotEmpty()) return MarkdownBlock.TaskItem(indent, false, content)
        } else if (afterMarker.startsWith("[x] ") || afterMarker.startsWith("[X] ")) {
            val content = afterMarker.substring(4).trim()
            if (content.isNotEmpty()) return MarkdownBlock.TaskItem(indent, true, content)
        }
        return MarkdownBlock.BulletItem(indent, afterMarker)
    }

    private fun parseOrderedListLine(line: String, trimmed: String): MarkdownBlock.NumberedItem? {
        var digitsEnd = 0
        while (digitsEnd < trimmed.length && digitsEnd < 3 && trimmed[digitsEnd].isAsciiDigit()) digitsEnd++
        if (digitsEnd == 0 || digitsEnd + 1 >= trimmed.length) return null
        val delim = trimmed[digitsEnd]
        if ((delim != '.' && delim != ')') || trimmed[digitsEnd + 1] != ' ') return null
        val content = trimmed.substring(digitsEnd + 2).trim()
        if (content.isEmpty()) return null
        val indent = minOf(4, leadingIndentUnits(line) / 2)
        return MarkdownBlock.NumberedItem(
            marker = trimmed.substring(0, digitsEnd + 1),
            text = content,
            indent = indent,
        )
    }

    internal fun looksLikePipeTableRow(trimmed: String): Boolean {
        if (trimmed.isEmpty() || !trimmed.contains('|')) return false
        if (parseHeading(trimmed) != null || trimmed.startsWith("$$") || trimmed.startsWith("\\[")) {
            return false
        }
        return splitTableRowCells(trimmed).size >= 2
    }

    internal fun isTableSeparatorRow(trimmed: String): Boolean {
        if (!trimmed.contains('-') || !trimmed.contains('|')) return false
        val cells = splitTableRowCells(trimmed)
        return cells.size >= 2 && isTableSeparatorCells(cells)
    }

    internal fun isTableSeparatorCells(cells: List<String>): Boolean {
        if (cells.isEmpty()) return false
        return cells.all { cell ->
            val t = cell.trim()
            t.isNotEmpty() && t.contains('-') && t.all { it == '-' || it == ':' }
        }
    }

    /**
     * Splits a Markdown table row while protecting `\|`, inline code `` `a|b` ``,
     * and math delimiters `$|x| \le 1$` / `\(...\)`.
     */
    fun splitTableRowCells(rawLine: String): List<String> {
        var line = rawLine.trim()
        if (line.startsWith('|')) line = line.substring(1)
        if (line.endsWith('|') && !line.endsWith("\\|")) line = line.dropLast(1)

        val chars = line.toCharArray()
        val n = chars.size
        val cells = mutableListOf<String>()
        val buf = StringBuilder()
        var inCode = false
        var inDollarMath = false
        var inParenMath = false
        var i = 0

        while (i < n) {
            val c = chars[i]
            if (c == '\\' && i + 1 < n) {
                val nxt = chars[i + 1]
                if (nxt == '|' && !inCode && !inDollarMath && !inParenMath) {
                    buf.append('|')
                    i += 2
                    continue
                }
                if (nxt == '(' && !inCode) inParenMath = true
                if (nxt == ')' && !inCode) inParenMath = false
                buf.append(c).append(nxt)
                i += 2
                continue
            }
            if (c == '`') {
                inCode = !inCode
                buf.append(c)
                i++
                continue
            }
            if (c == '$' && !inCode) {
                if (i + 1 < n && chars[i + 1] == '$') {
                    buf.append("$$")
                    i += 2
                    continue
                }
                inDollarMath = !inDollarMath
                buf.append(c)
                i++
                continue
            }
            if (c == '|' && !inCode && !inDollarMath && !inParenMath) {
                cells += buf.toString().trim()
                buf.setLength(0)
                i++
                continue
            }
            buf.append(c)
            i++
        }
        cells += buf.toString().trim()
        return cells
    }

    private fun isHorizontalRule(trimmed: String): Boolean {
        if (trimmed.length < 3) return false
        val noSpaces = trimmed.filterNot { it.isWhitespace() }
        if (noSpaces.length < 3) return false
        val first = noSpaces[0]
        return (first == '-' || first == '*' || first == '_') && noSpaces.all { it == first }
    }

    private fun collectMultilineMathBlock(
        lines: List<String>,
        startLine: Int,
        firstLineRemainder: String,
        closingToken: String,
        isStreaming: Boolean,
    ): Pair<String, Int>? {
        val collected = mutableListOf<String>()
        if (firstLineRemainder.isNotBlank()) collected += firstLineRemainder
        var j = startLine + 1
        while (j < lines.size) {
            val line = lines[j]
            val closeIdx = line.indexOf(closingToken)
            if (closeIdx >= 0) {
                val before = line.substring(0, closeIdx)
                if (before.isNotBlank()) collected += before
                return collected.joinToString("\n").trim() to (j + 1)
            }
            collected += line
            j++
        }
        if (isStreaming) {
            return collected.joinToString("\n").trim() to lines.size
        }
        return null
    }

    private fun appendProseSplittingInlineDisplayMath(
        prose: String,
        blocks: MutableList<MarkdownBlock>,
        isStreaming: Boolean,
    ) {
        val segments = MathMarkdownParser.parseInlineSegments(prose, allowUnclosedTrailing = isStreaming)
        if (segments.none { it is MathInlineSegment.DisplayMath }) {
            blocks += MarkdownBlock.Prose(prose)
            return
        }
        val inlineAccum = StringBuilder()
        fun flushInline() {
            val trimmed = inlineAccum.toString().trim()
            if (trimmed.isNotEmpty()) blocks += MarkdownBlock.Prose(trimmed)
            inlineAccum.setLength(0)
        }
        for (seg in segments) {
            when (seg) {
                is MathInlineSegment.Text -> inlineAccum.append(seg.text)
                is MathInlineSegment.InlineMath -> inlineAccum.append('$').append(seg.latex).append('$')
                is MathInlineSegment.DisplayMath -> {
                    flushInline()
                    blocks += MarkdownBlock.MathBlock(seg.latex)
                }
            }
        }
        flushInline()
    }
}

// MARK: - Recursive-Descent LaTeX Math AST & Parser

enum class MathSpacingClass {
    ORDINARY, BINARY, RELATION, PUNCTUATION, OPEN, CLOSE, BIG_OPERATOR
}

enum class MathFontStyle {
    ROMAN, BOLD, ITALIC, BLACKBOARD, CALLIGRAPHIC, FRAKTUR, SANS_SERIF, MONOSPACE
}

enum class MathDisplayHint {
    DISPLAY, TEXT
}

enum class MathLimitsStyle {
    AUTOMATIC, ABOVE_BELOW, SIDE
}

enum class MathAccentKind {
    VEC, HAT, WIDEHAT, BAR, OVERLINE, UNDERLINE, TILDE, WIDETILDE,
    DOT, DDOT, OVERRIGHTARROW, OVERLEFTARROW, OVERBRACE, UNDERBRACE, CANCEL
}

enum class MathMatrixKind {
    MATRIX, PMATRIX, BMATRIX, BRACE_MATRIX, VMATRIX, DOUBLE_VMATRIX,
    SMALLMATRIX, CASES, RCASES, ALIGNED, GATHERED, ARRAY
}

sealed class MathNode {
    data class Group(val children: List<MathNode>) : MathNode()
    data class Number(val value: String) : MathNode()
    data class Variable(val name: String) : MathNode()
    data class Symbol(val glyph: String, val spacing: MathSpacingClass) : MathNode()
    data class Function(val name: String) : MathNode()
    data class Text(val text: String, val style: MathFontStyle) : MathNode()
    data class Fraction(
        val numerator: MathNode,
        val denominator: MathNode,
        val hasRule: Boolean,
        val displayHint: MathDisplayHint?,
    ) : MathNode()
    data class Sqrt(val index: MathNode?, val radicand: MathNode) : MathNode()
    data class Script(
        val base: MathNode,
        val sub: MathNode?,
        val sup: MathNode?,
        val limits: MathLimitsStyle,
    ) : MathNode()
    data class Delimited(val left: String, val body: MathNode, val right: String) : MathNode()
    data class Accent(val kind: MathAccentKind, val body: MathNode) : MathNode()
    data class Matrix(val kind: MathMatrixKind, val rows: List<List<MathNode>>) : MathNode()
    data class Boxed(val body: MathNode) : MathNode()
    data class Colored(val colorName: String, val body: MathNode) : MathNode()
    data class Space(val em: Double) : MathNode()
    data object LineBreak : MathNode()
}

object LaTeXMathParser {
    fun parse(latex: String): MathNode {
        val parser = Parser(latex)
        return collapseGroup(parser.parseSequence(emptySet()))
    }

    private fun collapseGroup(nodes: List<MathNode>): MathNode =
        if (nodes.size == 1) nodes[0] else MathNode.Group(nodes)

    private sealed class Token {
        data class Command(val name: String) : Token()
        data object LeftBrace : Token()
        data object RightBrace : Token()
        data object LeftBracket : Token()
        data object RightBracket : Token()
        data object Caret : Token()
        data object Underscore : Token()
        data object Ampersand : Token()
        data object Prime : Token()
        data class Number(val value: String) : Token()
        data class CharTok(val ch: Char) : Token()
        data object Whitespace : Token()
    }

    private class Parser(source: String) {
        private val tokens: List<Token> = tokenize(source)
        private var index = 0
        private var depth = 0

        private data class InfixFraction(
            val hasRule: Boolean,
            val wrapParens: Boolean,
            val numerator: List<MathNode>,
        )

        private inline fun <T> withDepth(fallback: T, block: () -> T): T {
            if (depth >= MAX_DEPTH) return fallback
            depth++
            return try {
                block()
            } finally {
                depth--
            }
        }

        private val isAtEnd: Boolean get() = index >= tokens.size

        private fun peek(skipWhitespace: Boolean = true): Token? {
            var k = index
            if (skipWhitespace) {
                while (k < tokens.size && tokens[k] === Token.Whitespace) k++
            }
            return tokens.getOrNull(k)
        }

        private fun skipSpaces() {
            while (index < tokens.size && tokens[index] === Token.Whitespace) index++
        }

        private fun advance(): Token? {
            if (index >= tokens.size) return null
            return tokens[index++]
        }

        fun parseSequence(stopTokens: Set<String>): List<MathNode> = withDepth(emptyList()) {
            val items = mutableListOf<MathNode>()
            var infixFraction: InfixFraction? = null

            while (!isAtEnd) {
                skipSpaces()
                val tok = peek(skipWhitespace = false) ?: break
                if (tok === Token.RightBrace) break
                if (tok === Token.Ampersand && "&" in stopTokens) break
                if (tok is Token.Command) {
                    if (tok.name in stopTokens) break
                    if (tok.name == "over" || tok.name == "choose" || tok.name == "atop") {
                        advance()
                        infixFraction = InfixFraction(
                            hasRule = tok.name == "over",
                            wrapParens = tok.name == "choose",
                            numerator = items.toList(),
                        )
                        items.clear()
                        continue
                    }
                }
                val atom = parseAtomWithScripts()
                if (atom != null) {
                    items += atom
                } else {
                    advance()
                }
            }

            val infix = infixFraction
            if (infix != null) {
                val frac = MathNode.Fraction(
                    numerator = collapseGroup(infix.numerator),
                    denominator = collapseGroup(items),
                    hasRule = infix.hasRule,
                    displayHint = null,
                )
                return@withDepth if (infix.wrapParens) listOf(MathNode.Delimited("(", frac, ")")) else listOf(frac)
            }
            items
        }

        private fun parseAtomWithScripts(): MathNode? {
            var base = parseBaseAtom() ?: return null
            var sub: MathNode? = null
            var sup: MathNode? = null
            var limits = MathLimitsStyle.AUTOMATIC
            var primeCount = 0

            while (true) {
                skipSpaces()
                val next = peek(skipWhitespace = false) ?: break
                when {
                    next === Token.Prime -> {
                        advance()
                        primeCount++
                    }
                    next === Token.Caret -> {
                        advance()
                        val arg = parseRequiredArgument()
                        sup = if (sup != null) MathNode.Group(listOf(sup, arg)) else arg
                    }
                    next === Token.Underscore -> {
                        advance()
                        val arg = parseRequiredArgument()
                        sub = if (sub != null) MathNode.Group(listOf(sub, arg)) else arg
                    }
                    next is Token.Command && (next.name == "limits" || next.name == "nolimits") -> {
                        advance()
                        limits = if (next.name == "limits") MathLimitsStyle.ABOVE_BELOW else MathLimitsStyle.SIDE
                    }
                    else -> break
                }
            }

            if (primeCount > 0) {
                val primeGlyph = when (primeCount) {
                    1 -> "′"
                    2 -> "″"
                    3 -> "‴"
                    else -> "′".repeat(primeCount)
                }
                val primeNode = MathNode.Symbol(primeGlyph, MathSpacingClass.ORDINARY)
                sup = if (sup != null) MathNode.Group(listOf(primeNode, sup)) else primeNode
            }

            if (sub != null || sup != null) {
                base = MathNode.Script(base, sub, sup, limits)
            }
            return base
        }

        private fun parseBaseAtom(): MathNode? = withDepth(null) {
            skipSpaces()
            when (val tok = advance() ?: return@withDepth null) {
                Token.Whitespace -> null
                Token.LeftBrace -> {
                    val inner = parseSequence(emptySet())
                    skipSpaces()
                    if (peek(skipWhitespace = false) === Token.RightBrace) advance()
                    collapseGroup(inner)
                }
                Token.RightBrace -> null
                Token.LeftBracket -> MathNode.Symbol("[", MathSpacingClass.OPEN)
                Token.RightBracket -> MathNode.Symbol("]", MathSpacingClass.CLOSE)
                Token.Caret -> MathNode.Script(MathNode.Group(emptyList()), null, parseRequiredArgument(), MathLimitsStyle.SIDE)
                Token.Underscore -> MathNode.Script(MathNode.Group(emptyList()), parseRequiredArgument(), null, MathLimitsStyle.SIDE)
                Token.Ampersand -> MathNode.Space(0.4)
                Token.Prime -> MathNode.Symbol("′", MathSpacingClass.ORDINARY)
                is Token.Number -> MathNode.Number(tok.value)
                is Token.CharTok -> classifyCharacter(tok.ch)
                is Token.Command -> parseCommand(tok.name)
            }
        }

        private fun parseRequiredArgument(): MathNode = withDepth(MathNode.Group(emptyList())) {
            skipSpaces()
            val tok = peek(skipWhitespace = false) ?: return@withDepth MathNode.Group(emptyList())
            if (tok === Token.LeftBrace) {
                advance()
                val inner = parseSequence(emptySet())
                skipSpaces()
                if (peek(skipWhitespace = false) === Token.RightBrace) advance()
                return@withDepth collapseGroup(inner)
            }
            parseBaseAtom() ?: MathNode.Group(emptyList())
        }

        private fun parseOptionalBracketArgument(): MathNode? = withDepth(null) {
            skipSpaces()
            if (peek(skipWhitespace = false) !== Token.LeftBracket) return@withDepth null
            advance()
            val items = mutableListOf<MathNode>()
            while (!isAtEnd) {
                skipSpaces()
                val p = peek(skipWhitespace = false)
                if (p === Token.RightBracket) {
                    advance()
                    break
                }
                if (p === Token.RightBrace) break
                val atom = parseAtomWithScripts()
                if (atom != null) items += atom else advance()
            }
            collapseGroup(items)
        }

        private fun parseRawTextArgument(): String {
            skipSpaces()
            val tok = advance() ?: return ""
            if (tok === Token.LeftBrace) {
                var depth = 1
                val out = StringBuilder()
                while (!isAtEnd && depth > 0) {
                    when (val t = advance() ?: break) {
                        Token.LeftBrace -> { depth++; out.append('{') }
                        Token.RightBrace -> { depth--; if (depth > 0) out.append('}') }
                        Token.LeftBracket -> out.append('[')
                        Token.RightBracket -> out.append(']')
                        Token.Caret -> out.append('^')
                        Token.Underscore -> out.append('_')
                        Token.Ampersand -> out.append('&')
                        Token.Prime -> out.append('\'')
                        Token.Whitespace -> out.append(' ')
                        is Token.Number -> out.append(t.value)
                        is Token.CharTok -> out.append(t.ch)
                        is Token.Command -> {
                            val sym = symbolTable[t.name]?.first
                            when {
                                sym != null -> out.append(sym)
                                t.name == " " || t.name == "," || t.name == ";" -> out.append(' ')
                                t.name in setOf("%", "$", "_", "#", "&", "{", "}") -> out.append(t.name)
                                else -> out.append(t.name)
                            }
                        }
                    }
                }
                return out.toString()
            }
            return when (tok) {
                is Token.CharTok -> tok.ch.toString()
                is Token.Number -> tok.value
                is Token.Command -> symbolTable[tok.name]?.first ?: tok.name
                else -> ""
            }
        }

        private fun parseDelimiterToken(): String {
            skipSpaces()
            return when (val tok = advance() ?: return "") {
                is Token.CharTok -> if (tok.ch == '.') "" else tok.ch.toString()
                Token.LeftBracket -> "["
                Token.RightBracket -> "]"
                Token.LeftBrace -> "{"
                Token.RightBrace -> "}"
                is Token.Command -> when (tok.name) {
                    "{", "lbrace" -> "{"
                    "}", "rbrace" -> "}"
                    "|", "Vert", "lVert", "rVert" -> "‖"
                    "vert", "lvert", "rvert", "mid" -> "|"
                    "langle" -> "⟨"
                    "rangle" -> "⟩"
                    "lfloor" -> "⌊"
                    "rfloor" -> "⌋"
                    "lceil" -> "⌈"
                    "rceil" -> "⌉"
                    "backslash" -> "\\"
                    "uparrow" -> "↑"
                    "downarrow" -> "↓"
                    "updownarrow" -> "↕"
                    else -> symbolTable[tok.name]?.first ?: tok.name
                }
                else -> ""
            }
        }

        private fun parseCommand(cmd: String): MathNode = when (cmd) {
            "\\", "newline", "cr" -> {
                parseOptionalBracketArgument()
                MathNode.LineBreak
            }
            "frac" -> MathNode.Fraction(parseRequiredArgument(), parseRequiredArgument(), true, null)
            "dfrac", "cfrac" -> MathNode.Fraction(parseRequiredArgument(), parseRequiredArgument(), true, MathDisplayHint.DISPLAY)
            "tfrac" -> MathNode.Fraction(parseRequiredArgument(), parseRequiredArgument(), true, MathDisplayHint.TEXT)
            "binom", "dbinom", "tbinom" -> {
                val num = parseRequiredArgument()
                val den = parseRequiredArgument()
                val hint = when (cmd) {
                    "dbinom" -> MathDisplayHint.DISPLAY
                    "tbinom" -> MathDisplayHint.TEXT
                    else -> null
                }
                MathNode.Delimited("(", MathNode.Fraction(num, den, false, hint), ")")
            }
            "sqrt" -> MathNode.Sqrt(parseOptionalBracketArgument(), parseRequiredArgument())
            "left" -> {
                val leftDelim = parseDelimiterToken()
                val bodyNodes = parseSequence(setOf("right", "&", "\\", "cr", "newline", "end"))
                skipSpaces()
                var rightDelim = ""
                val p = peek(skipWhitespace = false)
                if (p is Token.Command && p.name == "right") {
                    advance()
                    rightDelim = parseDelimiterToken()
                }
                MathNode.Delimited(leftDelim, collapseGroup(bodyNodes), rightDelim)
            }
            "right" -> MathNode.Group(emptyList())
            "middle" -> MathNode.Symbol(parseDelimiterToken(), MathSpacingClass.RELATION)
            "big", "Big", "bigg", "Bigg",
            "bigl", "Bigl", "biggl", "Biggl",
            "bigr", "Bigr", "biggr", "Biggr",
            "bigm", "Bigm", "biggm", "Biggm" -> {
                val d = parseDelimiterToken()
                val cls = when {
                    cmd.endsWith("l") -> MathSpacingClass.OPEN
                    cmd.endsWith("r") -> MathSpacingClass.CLOSE
                    else -> MathSpacingClass.ORDINARY
                }
                MathNode.Symbol(d, cls)
            }
            "begin" -> parseEnvironment(parseRawTextArgument().trim())
            "end" -> { parseRawTextArgument(); MathNode.Group(emptyList()) }
            "vec" -> MathNode.Accent(MathAccentKind.VEC, parseRequiredArgument())
            "hat" -> MathNode.Accent(MathAccentKind.HAT, parseRequiredArgument())
            "widehat" -> MathNode.Accent(MathAccentKind.WIDEHAT, parseRequiredArgument())
            "bar" -> MathNode.Accent(MathAccentKind.BAR, parseRequiredArgument())
            "overline" -> MathNode.Accent(MathAccentKind.OVERLINE, parseRequiredArgument())
            "underline" -> MathNode.Accent(MathAccentKind.UNDERLINE, parseRequiredArgument())
            "tilde" -> MathNode.Accent(MathAccentKind.TILDE, parseRequiredArgument())
            "widetilde" -> MathNode.Accent(MathAccentKind.WIDETILDE, parseRequiredArgument())
            "dot" -> MathNode.Accent(MathAccentKind.DOT, parseRequiredArgument())
            "ddot", "dddot" -> MathNode.Accent(MathAccentKind.DDOT, parseRequiredArgument())
            "overrightarrow" -> MathNode.Accent(MathAccentKind.OVERRIGHTARROW, parseRequiredArgument())
            "overleftarrow" -> MathNode.Accent(MathAccentKind.OVERLEFTARROW, parseRequiredArgument())
            "overbrace" -> MathNode.Accent(MathAccentKind.OVERBRACE, parseRequiredArgument())
            "underbrace" -> MathNode.Accent(MathAccentKind.UNDERBRACE, parseRequiredArgument())
            "cancel", "bcancel", "xcancel" -> MathNode.Accent(MathAccentKind.CANCEL, parseRequiredArgument())
            "overset", "stackrel" -> {
                val top = parseRequiredArgument()
                val base = parseRequiredArgument()
                MathNode.Script(base, null, top, MathLimitsStyle.ABOVE_BELOW)
            }
            "underset" -> {
                val bottom = parseRequiredArgument()
                val base = parseRequiredArgument()
                MathNode.Script(base, bottom, null, MathLimitsStyle.ABOVE_BELOW)
            }
            "boxed" -> MathNode.Boxed(parseRequiredArgument())
            "textcolor" -> MathNode.Colored(parseRawTextArgument(), parseRequiredArgument())
            "color" -> {
                val colorName = parseRawTextArgument()
                if (peek() === Token.LeftBrace) MathNode.Colored(colorName, parseRequiredArgument()) else MathNode.Group(emptyList())
            }
            "text", "textrm", "mbox", "hbox", "mathrm", "rm" -> MathNode.Text(parseRawTextArgument(), MathFontStyle.ROMAN)
            "textbf", "mathbf", "boldsymbol", "bm", "bf" -> MathNode.Text(parseRawTextArgument(), MathFontStyle.BOLD)
            "textit", "mathit", "it" -> MathNode.Text(parseRawTextArgument(), MathFontStyle.ITALIC)
            "mathbb", "Bbb" -> MathNode.Text(mapBlackboardBold(parseRawTextArgument()), MathFontStyle.BLACKBOARD)
            "mathcal", "mathscr", "cal" -> MathNode.Text(mapCalligraphic(parseRawTextArgument()), MathFontStyle.CALLIGRAPHIC)
            "mathfrak", "frak" -> MathNode.Text(parseRawTextArgument(), MathFontStyle.FRAKTUR)
            "mathsf", "sf" -> MathNode.Text(parseRawTextArgument(), MathFontStyle.SANS_SERIF)
            "mathtt", "texttt", "tt" -> MathNode.Text(parseRawTextArgument(), MathFontStyle.MONOSPACE)
            "operatorname" -> {
                val p = peek()
                if (p is Token.CharTok && p.ch == '*') advance()
                MathNode.Function(parseRawTextArgument())
            }
            "not" -> {
                skipSpaces()
                when (val next = advance()) {
                    is Token.CharTok -> when (next.ch) {
                        '=' -> MathNode.Symbol("≠", MathSpacingClass.RELATION)
                        '<' -> MathNode.Symbol("≮", MathSpacingClass.RELATION)
                        '>' -> MathNode.Symbol("≯", MathSpacingClass.RELATION)
                        else -> MathNode.Symbol("¬", MathSpacingClass.ORDINARY)
                    }
                    is Token.Command -> when (next.name) {
                        "in" -> MathNode.Symbol("∉", MathSpacingClass.RELATION)
                        "subset" -> MathNode.Symbol("⊄", MathSpacingClass.RELATION)
                        "subseteq" -> MathNode.Symbol("⊈", MathSpacingClass.RELATION)
                        "equiv" -> MathNode.Symbol("≢", MathSpacingClass.RELATION)
                        "approx" -> MathNode.Symbol("≉", MathSpacingClass.RELATION)
                        "sim" -> MathNode.Symbol("≁", MathSpacingClass.RELATION)
                        else -> MathNode.Symbol("¬", MathSpacingClass.ORDINARY)
                    }
                    else -> MathNode.Symbol("¬", MathSpacingClass.ORDINARY)
                }
            }
            "pmod" -> {
                val arg = parseRequiredArgument()
                MathNode.Group(listOf(
                    MathNode.Space(0.45),
                    MathNode.Delimited("(", MathNode.Group(listOf(MathNode.Function("mod"), MathNode.Space(0.28), arg)), ")"),
                ))
            }
            "bmod" -> MathNode.Function("mod")
            "mod" -> MathNode.Group(listOf(MathNode.Space(0.35), MathNode.Function("mod"), MathNode.Space(0.25)))
            "!" -> MathNode.Space(-0.16)
            "," -> MathNode.Space(0.18)
            ":" -> MathNode.Space(0.24)
            ";" -> MathNode.Space(0.30)
            " ", "~" -> MathNode.Space(0.32)
            "quad" -> MathNode.Space(0.85)
            "qquad" -> MathNode.Space(1.6)
            "hspace", "kern", "mkern" -> { parseRawTextArgument(); MathNode.Space(0.4) }
            "phantom", "hphantom", "vphantom" -> { parseRequiredArgument(); MathNode.Space(0.35) }
            "displaystyle", "textstyle", "scriptstyle", "scriptscriptstyle",
            "limits", "nolimits", "nonumber", "notag", "allowbreak",
            "tiny", "scriptsize", "footnotesize", "small", "normalsize", "large", "Large", "LARGE", "huge", "Huge" ->
                MathNode.Group(emptyList())
            "tag" -> MathNode.Group(listOf(MathNode.Space(0.9), MathNode.Text("(${parseRawTextArgument()})", MathFontStyle.ROMAN)))
            "$", "%", "#", "&", "_" -> MathNode.Symbol(cmd, MathSpacingClass.ORDINARY)
            "{" -> MathNode.Symbol("{", MathSpacingClass.OPEN)
            "}" -> MathNode.Symbol("}", MathSpacingClass.CLOSE)
            "|" -> MathNode.Symbol("‖", MathSpacingClass.ORDINARY)
            else -> when {
                cmd in mathFunctions -> MathNode.Function(cmd)
                symbolTable.containsKey(cmd) -> {
                    val (glyph, cls) = symbolTable.getValue(cmd)
                    MathNode.Symbol(glyph, cls)
                }
                else -> MathNode.Text(cmd, MathFontStyle.ROMAN)
            }
        }

        private fun parseEnvironment(name: String): MathNode = withDepth(MathNode.Group(emptyList())) {
            if (name == "array" || name == "tabular") {
                parseRawTextArgument()
            }
            val rows = mutableListOf<List<MathNode>>()
            var currentRow = mutableListOf<MathNode>()

            while (!isAtEnd) {
                val cellNodes = parseSequence(setOf("&", "\\", "cr", "newline", "end"))
                currentRow += collapseGroup(cellNodes)
                skipSpaces()
                val next = peek(skipWhitespace = false) ?: break
                if (next === Token.Ampersand) {
                    advance()
                    continue
                }
                if (next is Token.Command) {
                    if (next.name == "\\" || next.name == "cr" || next.name == "newline") {
                        advance()
                        parseOptionalBracketArgument()
                        rows += currentRow
                        currentRow = mutableListOf()
                        continue
                    }
                    if (next.name == "end") {
                        advance()
                        parseRawTextArgument()
                        break
                    }
                }
                break
            }
            if (currentRow.isNotEmpty()) {
                val allEmpty = currentRow.all { it == MathNode.Group(emptyList()) }
                if (!allEmpty || rows.isEmpty()) rows += currentRow
            }

            val kind = when (name) {
                "pmatrix" -> MathMatrixKind.PMATRIX
                "bmatrix" -> MathMatrixKind.BMATRIX
                "Bmatrix" -> MathMatrixKind.BRACE_MATRIX
                "vmatrix" -> MathMatrixKind.VMATRIX
                "Vmatrix" -> MathMatrixKind.DOUBLE_VMATRIX
                "smallmatrix" -> MathMatrixKind.SMALLMATRIX
                "cases", "dcases" -> MathMatrixKind.CASES
                "rcases" -> MathMatrixKind.RCASES
                "aligned", "align", "align*", "split", "eqnarray", "eqnarray*", "flalign", "flalign*" -> MathMatrixKind.ALIGNED
                "gathered", "gather", "gather*", "multline", "multline*" -> MathMatrixKind.GATHERED
                "array" -> MathMatrixKind.ARRAY
                else -> MathMatrixKind.MATRIX
            }
            MathNode.Matrix(kind, rows)
        }

        companion object {
            private const val MAX_DEPTH = 48
            private fun tokenize(source: String): List<Token> {
                val chars = source.toCharArray()
                val n = chars.size
                val out = mutableListOf<Token>()
                var i = 0
                while (i < n) {
                    val c = chars[i]
                    if (c == '%') {
                        while (i < n && chars[i] != '\n') i++
                        continue
                    }
                    if (c.isWhitespace()) {
                        while (i < n && chars[i].isWhitespace()) i++
                        out += Token.Whitespace
                        continue
                    }
                    if (c == '\\') {
                        if (i + 1 >= n) { i++; continue }
                        val next = chars[i + 1]
                        if (next.isAsciiLetter()) {
                            var j = i + 1
                            while (j < n && chars[j].isAsciiLetter()) j++
                            out += Token.Command(String(chars, i + 1, j - (i + 1)))
                            i = j
                        } else {
                            out += Token.Command(next.toString())
                            i += 2
                        }
                        continue
                    }
                    when (c) {
                        '{' -> { out += Token.LeftBrace; i++ }
                        '}' -> { out += Token.RightBrace; i++ }
                        '[' -> { out += Token.LeftBracket; i++ }
                        ']' -> { out += Token.RightBracket; i++ }
                        '^' -> { out += Token.Caret; i++ }
                        '_' -> { out += Token.Underscore; i++ }
                        '&' -> { out += Token.Ampersand; i++ }
                        '\'' -> { out += Token.Prime; i++ }
                        else -> if (c.isAsciiDigit()) {
                            var j = i
                            while (j < n && (chars[j].isAsciiDigit() || (chars[j] == '.' && j + 1 < n && chars[j + 1].isAsciiDigit()))) {
                                j++
                            }
                            out += Token.Number(String(chars, i, j - i))
                            i = j
                        } else {
                            out += Token.CharTok(c)
                            i++
                        }
                    }
                }
                return out
            }

            private fun classifyCharacter(c: Char): MathNode = when (c) {
                '+', '-', '*', '±', '∓', '×', '÷', '·' ->
                    MathNode.Symbol(if (c == '-') "−" else c.toString(), MathSpacingClass.BINARY)
                '=', '<', '>', '≤', '≥', '≠', '≈', '≡', '∼', '∝' ->
                    MathNode.Symbol(c.toString(), MathSpacingClass.RELATION)
                ',', ';', ':' -> MathNode.Symbol(c.toString(), MathSpacingClass.PUNCTUATION)
                '(', '[', '{' -> MathNode.Symbol(c.toString(), MathSpacingClass.OPEN)
                ')', ']', '}' -> MathNode.Symbol(c.toString(), MathSpacingClass.CLOSE)
                '|', '/', '!', '?', '.' -> MathNode.Symbol(c.toString(), MathSpacingClass.ORDINARY)
                '~' -> MathNode.Space(0.32)
                else -> if (c.isAsciiLetter()) MathNode.Variable(c.toString()) else MathNode.Symbol(c.toString(), MathSpacingClass.ORDINARY)
            }

            private val blackboardMap = mapOf(
                'A' to "𝔸", 'B' to "𝔹", 'C' to "ℂ", 'D' to "𝔻", 'E' to "𝔼", 'F' to "𝔽", 'G' to "𝔾",
                'H' to "ℍ", 'I' to "𝕀", 'J' to "𝕁", 'K' to "𝕂", 'L' to "𝕃", 'M' to "𝕄", 'N' to "ℕ",
                'O' to "𝕆", 'P' to "ℙ", 'Q' to "ℚ", 'R' to "ℝ", 'S' to "𝕊", 'T' to "𝕋", 'U' to "𝕌",
                'V' to "𝕍", 'W' to "𝕎", 'X' to "𝕏", 'Y' to "𝕐", 'Z' to "ℤ",
                '0' to "𝟘", '1' to "𝟙", '2' to "𝟚",
            )

            private val calligraphicMap = mapOf(
                'A' to "𝒜", 'B' to "ℬ", 'C' to "𝒞", 'D' to "𝒟", 'E' to "ℰ", 'F' to "ℱ", 'G' to "𝒢",
                'H' to "ℋ", 'I' to "ℐ", 'J' to "𝒥", 'K' to "𝒦", 'L' to "ℒ", 'M' to "ℳ", 'N' to "𝒩",
                'O' to "𝒪", 'P' to "𝒫", 'Q' to "𝒬", 'R' to "ℛ", 'S' to "𝒮", 'T' to "𝒯", 'U' to "𝒰",
                'V' to "𝒱", 'W' to "𝒲", 'X' to "𝒳", 'Y' to "𝒴", 'Z' to "𝒵",
            )

            private fun mapBlackboardBold(s: String): String = buildString {
                for (ch in s) append(blackboardMap[ch] ?: ch)
            }

            private fun mapCalligraphic(s: String): String = buildString {
                for (ch in s) append(calligraphicMap[ch] ?: ch)
            }

            private val mathFunctions = setOf(
                "sin", "cos", "tan", "cot", "sec", "csc",
                "arcsin", "arccos", "arctan", "arccot", "arcsec", "arccsc",
                "sinh", "cosh", "tanh", "coth", "sech", "csch",
                "log", "ln", "lg", "exp", "lim", "limsup", "liminf",
                "sup", "inf", "max", "min", "arg", "argmax", "argmin",
                "det", "dim", "gcd", "lcm", "hom", "ker", "deg", "Pr", "Tr", "tr", "rank", "sgn", "diag", "Var", "Cov",
            )

            private val symbolTable: Map<String, Pair<String, MathSpacingClass>> = mapOf(
                "alpha" to ("α" to MathSpacingClass.ORDINARY), "beta" to ("β" to MathSpacingClass.ORDINARY),
                "gamma" to ("γ" to MathSpacingClass.ORDINARY), "delta" to ("δ" to MathSpacingClass.ORDINARY),
                "epsilon" to ("ϵ" to MathSpacingClass.ORDINARY), "varepsilon" to ("ε" to MathSpacingClass.ORDINARY),
                "zeta" to ("ζ" to MathSpacingClass.ORDINARY), "eta" to ("η" to MathSpacingClass.ORDINARY),
                "theta" to ("θ" to MathSpacingClass.ORDINARY), "vartheta" to ("ϑ" to MathSpacingClass.ORDINARY),
                "iota" to ("ι" to MathSpacingClass.ORDINARY), "kappa" to ("κ" to MathSpacingClass.ORDINARY),
                "varkappa" to ("ϰ" to MathSpacingClass.ORDINARY), "lambda" to ("λ" to MathSpacingClass.ORDINARY),
                "mu" to ("μ" to MathSpacingClass.ORDINARY), "nu" to ("ν" to MathSpacingClass.ORDINARY),
                "xi" to ("ξ" to MathSpacingClass.ORDINARY), "omicron" to ("ο" to MathSpacingClass.ORDINARY),
                "pi" to ("π" to MathSpacingClass.ORDINARY), "varpi" to ("ϖ" to MathSpacingClass.ORDINARY),
                "rho" to ("ρ" to MathSpacingClass.ORDINARY), "varrho" to ("ϱ" to MathSpacingClass.ORDINARY),
                "sigma" to ("σ" to MathSpacingClass.ORDINARY), "varsigma" to ("ς" to MathSpacingClass.ORDINARY),
                "tau" to ("τ" to MathSpacingClass.ORDINARY), "upsilon" to ("υ" to MathSpacingClass.ORDINARY),
                "phi" to ("ϕ" to MathSpacingClass.ORDINARY), "varphi" to ("φ" to MathSpacingClass.ORDINARY),
                "chi" to ("χ" to MathSpacingClass.ORDINARY), "psi" to ("ψ" to MathSpacingClass.ORDINARY),
                "omega" to ("ω" to MathSpacingClass.ORDINARY),
                "Gamma" to ("Γ" to MathSpacingClass.ORDINARY), "Delta" to ("Δ" to MathSpacingClass.ORDINARY),
                "Theta" to ("Θ" to MathSpacingClass.ORDINARY), "Lambda" to ("Λ" to MathSpacingClass.ORDINARY),
                "Xi" to ("Ξ" to MathSpacingClass.ORDINARY), "Pi" to ("Π" to MathSpacingClass.ORDINARY),
                "Sigma" to ("Σ" to MathSpacingClass.ORDINARY), "Upsilon" to ("Υ" to MathSpacingClass.ORDINARY),
                "Phi" to ("Φ" to MathSpacingClass.ORDINARY), "Psi" to ("Ψ" to MathSpacingClass.ORDINARY),
                "Omega" to ("Ω" to MathSpacingClass.ORDINARY),
                "sum" to ("∑" to MathSpacingClass.BIG_OPERATOR), "prod" to ("∏" to MathSpacingClass.BIG_OPERATOR),
                "coprod" to ("∐" to MathSpacingClass.BIG_OPERATOR), "int" to ("∫" to MathSpacingClass.BIG_OPERATOR),
                "iint" to ("∬" to MathSpacingClass.BIG_OPERATOR), "iiint" to ("∭" to MathSpacingClass.BIG_OPERATOR),
                "oint" to ("∮" to MathSpacingClass.BIG_OPERATOR), "bigcup" to ("⋃" to MathSpacingClass.BIG_OPERATOR),
                "bigcap" to ("⋂" to MathSpacingClass.BIG_OPERATOR), "bigoplus" to ("⨁" to MathSpacingClass.BIG_OPERATOR),
                "bigotimes" to ("⨂" to MathSpacingClass.BIG_OPERATOR), "bigvee" to ("⋁" to MathSpacingClass.BIG_OPERATOR),
                "bigwedge" to ("⋀" to MathSpacingClass.BIG_OPERATOR), "bigsqcup" to ("⨆" to MathSpacingClass.BIG_OPERATOR),
                "pm" to ("±" to MathSpacingClass.BINARY), "mp" to ("∓" to MathSpacingClass.BINARY),
                "times" to ("×" to MathSpacingClass.BINARY), "div" to ("÷" to MathSpacingClass.BINARY),
                "cdot" to ("·" to MathSpacingClass.BINARY), "ast" to ("∗" to MathSpacingClass.BINARY),
                "star" to ("⋆" to MathSpacingClass.BINARY), "circ" to ("∘" to MathSpacingClass.BINARY),
                "bullet" to ("•" to MathSpacingClass.BINARY), "oplus" to ("⊕" to MathSpacingClass.BINARY),
                "ominus" to ("⊖" to MathSpacingClass.BINARY), "otimes" to ("⊗" to MathSpacingClass.BINARY),
                "oslash" to ("⊘" to MathSpacingClass.BINARY), "odot" to ("⊙" to MathSpacingClass.BINARY),
                "cup" to ("∪" to MathSpacingClass.BINARY), "cap" to ("∩" to MathSpacingClass.BINARY),
                "setminus" to ("∖" to MathSpacingClass.BINARY), "wedge" to ("∧" to MathSpacingClass.BINARY),
                "land" to ("∧" to MathSpacingClass.BINARY), "vee" to ("∨" to MathSpacingClass.BINARY),
                "lor" to ("∨" to MathSpacingClass.BINARY), "dagger" to ("†" to MathSpacingClass.BINARY),
                "ddagger" to ("‡" to MathSpacingClass.BINARY), "triangleleft" to ("◁" to MathSpacingClass.BINARY),
                "triangleright" to ("▷" to MathSpacingClass.BINARY), "wr" to ("≀" to MathSpacingClass.BINARY),
                "uplus" to ("⊎" to MathSpacingClass.BINARY), "sqcap" to ("⊓" to MathSpacingClass.BINARY),
                "sqcup" to ("⊔" to MathSpacingClass.BINARY),
                "leq" to ("≤" to MathSpacingClass.RELATION), "le" to ("≤" to MathSpacingClass.RELATION),
                "leqslant" to ("≤" to MathSpacingClass.RELATION), "geq" to ("≥" to MathSpacingClass.RELATION),
                "ge" to ("≥" to MathSpacingClass.RELATION), "geqslant" to ("≥" to MathSpacingClass.RELATION),
                "neq" to ("≠" to MathSpacingClass.RELATION), "ne" to ("≠" to MathSpacingClass.RELATION),
                "approx" to ("≈" to MathSpacingClass.RELATION), "equiv" to ("≡" to MathSpacingClass.RELATION),
                "cong" to ("≅" to MathSpacingClass.RELATION), "simeq" to ("≃" to MathSpacingClass.RELATION),
                "sim" to ("∼" to MathSpacingClass.RELATION), "propto" to ("∝" to MathSpacingClass.RELATION),
                "ll" to ("≪" to MathSpacingClass.RELATION), "gg" to ("≫" to MathSpacingClass.RELATION),
                "prec" to ("≺" to MathSpacingClass.RELATION), "succ" to ("≻" to MathSpacingClass.RELATION),
                "preceq" to ("⪯" to MathSpacingClass.RELATION), "succeq" to ("⪰" to MathSpacingClass.RELATION),
                "in" to ("∈" to MathSpacingClass.RELATION), "notin" to ("∉" to MathSpacingClass.RELATION),
                "ni" to ("∋" to MathSpacingClass.RELATION), "subset" to ("⊂" to MathSpacingClass.RELATION),
                "subseteq" to ("⊆" to MathSpacingClass.RELATION), "supset" to ("⊃" to MathSpacingClass.RELATION),
                "supseteq" to ("⊇" to MathSpacingClass.RELATION), "subsetneq" to ("⊊" to MathSpacingClass.RELATION),
                "supsetneq" to ("⊋" to MathSpacingClass.RELATION), "perp" to ("⊥" to MathSpacingClass.RELATION),
                "parallel" to ("∥" to MathSpacingClass.RELATION), "mid" to ("∣" to MathSpacingClass.RELATION),
                "nmid" to ("∤" to MathSpacingClass.RELATION), "vdash" to ("⊢" to MathSpacingClass.RELATION),
                "models" to ("⊨" to MathSpacingClass.RELATION), "dashv" to ("⊣" to MathSpacingClass.RELATION),
                "asymp" to ("≍" to MathSpacingClass.RELATION), "doteq" to ("≐" to MathSpacingClass.RELATION),
                "triangleq" to ("≜" to MathSpacingClass.RELATION), "coloneqq" to ("≔" to MathSpacingClass.RELATION),
                "eqqcolon" to ("≕" to MathSpacingClass.RELATION),
                "to" to ("→" to MathSpacingClass.RELATION), "rightarrow" to ("→" to MathSpacingClass.RELATION),
                "gets" to ("←" to MathSpacingClass.RELATION), "leftarrow" to ("←" to MathSpacingClass.RELATION),
                "leftrightarrow" to ("↔" to MathSpacingClass.RELATION), "Rightarrow" to ("⇒" to MathSpacingClass.RELATION),
                "implies" to ("⟹" to MathSpacingClass.RELATION), "Leftarrow" to ("⇐" to MathSpacingClass.RELATION),
                "impliedby" to ("⟸" to MathSpacingClass.RELATION), "Leftrightarrow" to ("⇔" to MathSpacingClass.RELATION),
                "iff" to ("⟺" to MathSpacingClass.RELATION), "mapsto" to ("↦" to MathSpacingClass.RELATION),
                "longmapsto" to ("⟼" to MathSpacingClass.RELATION), "longrightarrow" to ("⟶" to MathSpacingClass.RELATION),
                "longleftarrow" to ("⟵" to MathSpacingClass.RELATION), "longleftrightarrow" to ("⟷" to MathSpacingClass.RELATION),
                "uparrow" to ("↑" to MathSpacingClass.RELATION), "downarrow" to ("↓" to MathSpacingClass.RELATION),
                "updownarrow" to ("↕" to MathSpacingClass.RELATION), "Uparrow" to ("⇑" to MathSpacingClass.RELATION),
                "Downarrow" to ("⇓" to MathSpacingClass.RELATION), "nearrow" to ("↗" to MathSpacingClass.RELATION),
                "searrow" to ("↘" to MathSpacingClass.RELATION), "swarrow" to ("↙" to MathSpacingClass.RELATION),
                "nwarrow" to ("↖" to MathSpacingClass.RELATION), "hookrightarrow" to ("↪" to MathSpacingClass.RELATION),
                "hookleftarrow" to ("↩" to MathSpacingClass.RELATION), "rightharpoonup" to ("⇀" to MathSpacingClass.RELATION),
                "rightharpoondown" to ("⇁" to MathSpacingClass.RELATION),
                "infty" to ("∞" to MathSpacingClass.ORDINARY), "partial" to ("∂" to MathSpacingClass.ORDINARY),
                "nabla" to ("∇" to MathSpacingClass.ORDINARY), "forall" to ("∀" to MathSpacingClass.ORDINARY),
                "exists" to ("∃" to MathSpacingClass.ORDINARY), "nexists" to ("∄" to MathSpacingClass.ORDINARY),
                "neg" to ("¬" to MathSpacingClass.ORDINARY), "lnot" to ("¬" to MathSpacingClass.ORDINARY),
                "emptyset" to ("∅" to MathSpacingClass.ORDINARY), "varnothing" to ("∅" to MathSpacingClass.ORDINARY),
                "hbar" to ("ℏ" to MathSpacingClass.ORDINARY), "ell" to ("ℓ" to MathSpacingClass.ORDINARY),
                "wp" to ("℘" to MathSpacingClass.ORDINARY), "Re" to ("ℜ" to MathSpacingClass.ORDINARY),
                "Im" to ("ℑ" to MathSpacingClass.ORDINARY), "aleph" to ("ℵ" to MathSpacingClass.ORDINARY),
                "imath" to ("ı" to MathSpacingClass.ORDINARY), "jmath" to ("ȷ" to MathSpacingClass.ORDINARY),
                "prime" to ("′" to MathSpacingClass.ORDINARY), "angle" to ("∠" to MathSpacingClass.ORDINARY),
                "measuredangle" to ("∡" to MathSpacingClass.ORDINARY), "triangle" to ("△" to MathSpacingClass.ORDINARY),
                "square" to ("□" to MathSpacingClass.ORDINARY), "blacksquare" to ("■" to MathSpacingClass.ORDINARY),
                "diamond" to ("◇" to MathSpacingClass.ORDINARY), "Diamond" to ("◇" to MathSpacingClass.ORDINARY),
                "lozenge" to ("◊" to MathSpacingClass.ORDINARY), "top" to ("⊤" to MathSpacingClass.ORDINARY),
                "bot" to ("⊥" to MathSpacingClass.ORDINARY), "flat" to ("♭" to MathSpacingClass.ORDINARY),
                "natural" to ("♮" to MathSpacingClass.ORDINARY), "sharp" to ("♯" to MathSpacingClass.ORDINARY),
                "clubsuit" to ("♣" to MathSpacingClass.ORDINARY), "diamondsuit" to ("♢" to MathSpacingClass.ORDINARY),
                "heartsuit" to ("♡" to MathSpacingClass.ORDINARY), "spadesuit" to ("♠" to MathSpacingClass.ORDINARY),
                "therefore" to ("∴" to MathSpacingClass.RELATION), "because" to ("∵" to MathSpacingClass.RELATION),
                "checkmark" to ("✓" to MathSpacingClass.ORDINARY), "degree" to ("°" to MathSpacingClass.ORDINARY),
                "celsius" to ("℃" to MathSpacingClass.ORDINARY), "dots" to ("…" to MathSpacingClass.ORDINARY),
                "ldots" to ("…" to MathSpacingClass.ORDINARY), "cdots" to ("⋯" to MathSpacingClass.ORDINARY),
                "vdots" to ("⋮" to MathSpacingClass.ORDINARY), "ddots" to ("⋱" to MathSpacingClass.ORDINARY),
                "colon" to (":" to MathSpacingClass.PUNCTUATION), "ldotp" to ("." to MathSpacingClass.PUNCTUATION),
                "langle" to ("⟨" to MathSpacingClass.OPEN), "rangle" to ("⟩" to MathSpacingClass.CLOSE),
                "lfloor" to ("⌊" to MathSpacingClass.OPEN), "rfloor" to ("⌋" to MathSpacingClass.CLOSE),
                "lceil" to ("⌈" to MathSpacingClass.OPEN), "rceil" to ("⌉" to MathSpacingClass.CLOSE),
                "lvert" to ("|" to MathSpacingClass.OPEN), "rvert" to ("|" to MathSpacingClass.CLOSE),
                "vert" to ("|" to MathSpacingClass.ORDINARY), "lVert" to ("‖" to MathSpacingClass.OPEN),
                "rVert" to ("‖" to MathSpacingClass.CLOSE), "Vert" to ("‖" to MathSpacingClass.ORDINARY),
                "lbrace" to ("{" to MathSpacingClass.OPEN), "rbrace" to ("}" to MathSpacingClass.CLOSE),
                "backslash" to ("\\" to MathSpacingClass.ORDINARY), "S" to ("§" to MathSpacingClass.ORDINARY),
                "P" to ("¶" to MathSpacingClass.ORDINARY), "copyright" to ("©" to MathSpacingClass.ORDINARY),
                "pounds" to ("£" to MathSpacingClass.ORDINARY), "yen" to ("¥" to MathSpacingClass.ORDINARY),
                "euro" to ("€" to MathSpacingClass.ORDINARY),
            )
        }
    }
}
