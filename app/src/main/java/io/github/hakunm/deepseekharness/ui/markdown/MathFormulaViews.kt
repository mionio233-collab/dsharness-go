package io.github.hakunm.deepseekharness.ui.markdown

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Functions
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.hakunm.deepseekharness.markdown.AttachedFormula
import io.github.hakunm.deepseekharness.markdown.MathInlineSegment
import io.github.hakunm.deepseekharness.markdown.MathMarkdownParser
import io.github.hakunm.deepseekharness.ui.theme.DswTheme

internal fun copyMathLatex(context: Context, latex: String, onCopied: ((String) -> Unit)? = null) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    cm?.setPrimaryClip(ClipData.newPlainText("LaTeX Formula", latex))
    val msg = context.getString(io.github.hakunm.deepseekharness.R.string.math_copied_toast)
    if (onCopied != null) {
        onCopied(msg)
    } else {
        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MathDisplayBlock(
    latex: String,
    inkColor: Color,
    modifier: Modifier = Modifier,
    fontSizeSp: Float = 18.5f,
    compact: Boolean = false,
    cacheable: Boolean = true,
    synchronousExport: Boolean = false,
    onCopied: ((String) -> Unit)? = null,
) {
    val density = LocalDensity.current.density
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val inkArgb = inkColor.toArgb()

    val styleKey = remember(fontSizeSp, inkArgb, density) { "$fontSizeSp|$inkArgb|$density" }
    val renderKey = remember(latex, fontSizeSp, inkArgb, density) {
        NativeMathTypesetter.cacheKey(
            latex = latex,
            fontSizeSp = fontSizeSp,
            isDisplay = true,
            inkColorArgb = inkArgb,
            density = density,
        )
    }
    val cached = remember(renderKey, cacheable, synchronousExport) {
        if (synchronousExport) {
            NativeMathTypesetter.render(
                latex = latex,
                fontSizeSp = fontSizeSp,
                isDisplay = true,
                inkColorArgb = inkArgb,
                density = density,
                cacheable = cacheable,
            )
        } else {
            NativeMathTypesetter.getCached(
                latex = latex,
                fontSizeSp = fontSizeSp,
                isDisplay = true,
                inkColorArgb = inkArgb,
                density = density,
                cacheable = cacheable,
            )
        }
    }
    var asyncRendered by remember { mutableStateOf<RenderedMathFormula?>(null) }
    var loadedKey by remember { mutableStateOf("") }
    var loadedStyleKey by remember { mutableStateOf("") }
    LaunchedEffect(renderKey, cacheable, synchronousExport) {
        if (cached != null) {
            asyncRendered = cached
            loadedKey = renderKey
            loadedStyleKey = styleKey
        } else if (!synchronousExport) {
            val result = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                NativeMathTypesetter.render(
                    latex = latex,
                    fontSizeSp = fontSizeSp,
                    isDisplay = true,
                    inkColorArgb = inkArgb,
                    density = density,
                    cacheable = cacheable,
                )
            }
            asyncRendered = result
            loadedKey = renderKey
            loadedStyleKey = styleKey
        }
    }
    val rendered = cached ?: if (loadedKey == renderKey || (!cacheable && loadedStyleKey == styleKey)) asyncRendered else null

    if (synchronousExport) {
        Box(
            modifier = modifier
                .then(if (compact) Modifier else Modifier.fillMaxWidth())
                .padding(vertical = if (compact) 2.dp else 5.dp, horizontal = if (compact) 2.dp else 4.dp),
            contentAlignment = if (compact) Alignment.CenterStart else Alignment.Center,
        ) {
            if (rendered != null) {
                Image(
                    bitmap = rendered.imageBitmap,
                    contentDescription = latex,
                    modifier = Modifier
                        .widthIn(max = rendered.widthDp.dp)
                        .heightIn(max = rendered.heightDp.dp),
                    contentScale = ContentScale.Fit,
                    filterQuality = FilterQuality.High,
                )
            }
        }
        return
    }

    val scroll = rememberScrollState()
    Box(
        modifier = modifier
            .then(if (compact) Modifier else Modifier.fillMaxWidth())
            .combinedClickable(
                onClick = {},
                onLongClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    copyMathLatex(context, latex, onCopied)
                },
            )
            .horizontalScroll(scroll)
            .padding(vertical = if (compact) 2.dp else 6.dp, horizontal = if (compact) 2.dp else 6.dp),
        contentAlignment = if (compact) Alignment.CenterStart else Alignment.Center,
    ) {
        if (rendered != null) {
            Image(
                bitmap = rendered.imageBitmap,
                contentDescription = latex,
                modifier = Modifier.size(rendered.widthDp.dp, rendered.heightDp.dp),
                contentScale = ContentScale.Fit,
                filterQuality = FilterQuality.High,
            )
        } else {
            Text(
                text = latex,
                color = inkColor.copy(alpha = 0.72f),
                fontSize = (fontSizeSp * 0.88f).sp,
                fontStyle = androidx.compose.ui.text.font.FontStyle.Italic,
                maxLines = 2,
            )
        }
    }
}

private sealed class MathRun {
    data class Inline(val segments: List<MathInlineSegment>) : MathRun()
    data class Display(val latex: String) : MathRun()
}

private fun groupMathRuns(segments: List<MathInlineSegment>): List<MathRun> {
    val runs = mutableListOf<MathRun>()
    val buf = mutableListOf<MathInlineSegment>()
    fun flush() {
        val meaningful = buf.any {
            when (it) {
                is MathInlineSegment.Text -> it.text.isNotBlank()
                else -> true
            }
        }
        if (meaningful) runs += MathRun.Inline(buf.toList())
        buf.clear()
    }
    for (seg in segments) {
        if (seg is MathInlineSegment.DisplayMath) {
            flush()
            runs += MathRun.Display(seg.latex)
        } else {
            buf += seg
        }
    }
    flush()
    return runs
}

/**
 * Renders inline Markdown + inline LaTeX math (`$...$`, `\(...\)`, optional bare LaTeX)
 * seamlessly inside flowing text, automatically splitting embedded display math into blocks.
 */
@Composable
fun MathRichText(
    text: String,
    inkColor: Color,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.bodyLarge,
    baseFontSizeSp: Float = if (style.fontSize != TextUnit.Unspecified) style.fontSize.value else 16f,
    lineHeight: TextUnit = if (style.lineHeight != TextUnit.Unspecified) style.lineHeight else (baseFontSizeSp * 1.42f).sp,
    textAlign: TextAlign? = null,
    interpretMarkdown: Boolean = true,
    allowUnclosedTrailing: Boolean = false,
    detectBareLaTeX: Boolean = false,
    allowSelection: Boolean = false,
    compactDisplayMath: Boolean = false,
    synchronousExport: Boolean = false,
    accentColor: Color = DswTheme.colors.accent,
    onOpenLink: ((String) -> Unit)? = null,
    onShowToast: ((String) -> Unit)? = null,
) {
    val segments = remember(text, allowUnclosedTrailing, detectBareLaTeX) {
        MathMarkdownParser.parseInlineSegments(
            input = text,
            allowUnclosedTrailing = allowUnclosedTrailing,
            detectBareLaTeX = detectBareLaTeX,
        )
    }
    val hasDisplay = remember(segments) { segments.any { it is MathInlineSegment.DisplayMath } }

    if (hasDisplay) {
        val runs = remember(segments) { groupMathRuns(segments) }
        Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            runs.forEach { run ->
                when (run) {
                    is MathRun.Inline -> InlineMathTextBlock(
                        segments = run.segments,
                        inkColor = inkColor,
                        style = style,
                        baseFontSizeSp = baseFontSizeSp,
                        lineHeight = lineHeight,
                        textAlign = textAlign,
                        interpretMarkdown = interpretMarkdown,
                        allowSelection = allowSelection,
                        cacheable = !allowUnclosedTrailing,
                        synchronousExport = synchronousExport,
                        accentColor = accentColor,
                        onOpenLink = onOpenLink,
                    )
                    is MathRun.Display -> MathDisplayBlock(
                        latex = run.latex,
                        inkColor = inkColor,
                        fontSizeSp = maxOf(15.5f, baseFontSizeSp + 1.5f),
                        compact = compactDisplayMath || baseFontSizeSp <= 15f,
                        cacheable = !allowUnclosedTrailing,
                        synchronousExport = synchronousExport,
                        onCopied = onShowToast,
                    )
                }
            }
        }
    } else {
        InlineMathTextBlock(
            segments = segments,
            inkColor = inkColor,
            modifier = modifier,
            style = style,
            baseFontSizeSp = baseFontSizeSp,
            lineHeight = lineHeight,
            textAlign = textAlign,
            interpretMarkdown = interpretMarkdown,
            allowSelection = allowSelection,
            cacheable = !allowUnclosedTrailing,
            synchronousExport = synchronousExport,
            accentColor = accentColor,
            onOpenLink = onOpenLink,
        )
    }
}

@Composable
private fun InlineMathTextBlock(
    segments: List<MathInlineSegment>,
    inkColor: Color,
    modifier: Modifier = Modifier,
    style: TextStyle,
    baseFontSizeSp: Float,
    lineHeight: TextUnit,
    textAlign: TextAlign?,
    interpretMarkdown: Boolean,
    allowSelection: Boolean,
    cacheable: Boolean,
    synchronousExport: Boolean,
    accentColor: Color,
    onOpenLink: ((String) -> Unit)?,
) {
    val density = LocalDensity.current.density
    val fontScale = LocalDensity.current.fontScale
    val context = LocalContext.current
    val inkArgb = inkColor.toArgb()
    val isDarkInkBg = if (synchronousExport) inkColor.luminance() > 0.5f else !DswTheme.colors.isLight
    val codeBg = if (isDarkInkBg) Color.White.copy(alpha = 0.10f) else Color.Black.copy(alpha = 0.06f)

    var localRendered by remember { mutableStateOf<Map<String, RenderedMathFormula>>(emptyMap()) }
    val (activeKeys, missingSpecs) = remember(segments, inkArgb, density, fontScale, baseFontSizeSp, cacheable, synchronousExport, localRendered) {
        if (synchronousExport) return@remember emptySet<String>() to emptyList<Triple<String, String, Boolean>>()
        val active = LinkedHashSet<String>()
        val missing = ArrayList<Triple<String, String, Boolean>>()
        for (seg in segments) {
            val (latex, isDisplay) = when (seg) {
                is MathInlineSegment.InlineMath -> seg.latex to false
                is MathInlineSegment.DisplayMath -> seg.latex to true
                else -> continue
            }
            val key = NativeMathTypesetter.cacheKey(
                latex = latex,
                fontSizeSp = baseFontSizeSp * fontScale,
                isDisplay = isDisplay,
                inkColorArgb = inkArgb,
                density = density,
            )
            if (active.add(key) &&
                !localRendered.containsKey(key) &&
                NativeMathTypesetter.getCached(
                    latex = latex,
                    fontSizeSp = baseFontSizeSp * fontScale,
                    isDisplay = isDisplay,
                    inkColorArgb = inkArgb,
                    density = density,
                    cacheable = cacheable,
                ) == null
            ) {
                missing.add(Triple(key, latex, isDisplay))
            }
        }
        active to missing
    }
    LaunchedEffect(missingSpecs, inkArgb, density, fontScale, baseFontSizeSp, cacheable, synchronousExport) {
        if (!synchronousExport && missingSpecs.isNotEmpty()) {
            val batch = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                LinkedHashMap<String, RenderedMathFormula>(missingSpecs.size).apply {
                    for ((key, latex, isDisplay) in missingSpecs) {
                        put(
                            key,
                            NativeMathTypesetter.render(
                                latex = latex,
                                fontSizeSp = baseFontSizeSp * fontScale,
                                isDisplay = isDisplay,
                                inkColorArgb = inkArgb,
                                density = density,
                                cacheable = cacheable,
                            ),
                        )
                    }
                }
            }
            if (batch.isNotEmpty()) {
                val merged = LinkedHashMap<String, RenderedMathFormula>(activeKeys.size)
                for ((k, v) in localRendered) {
                    if (k in activeKeys) merged[k] = v
                }
                merged.putAll(batch)
                localRendered = merged
            }
        }
    }

    val (annotated, inlineContent) = remember(
        segments, inkArgb, density, fontScale, baseFontSizeSp, interpretMarkdown, cacheable, synchronousExport, accentColor, codeBg, localRendered,
    ) {
        val inlineMap = LinkedHashMap<String, InlineTextContent>()
        var formulaIdx = 0
        val built = buildAnnotatedString {
            for (seg in segments) {
                when (seg) {
                    is MathInlineSegment.Text -> {
                        if (interpretMarkdown) {
                            appendInlineMarkdown(
                                source = seg.text,
                                codeBg = codeBg,
                                linkColor = accentColor,
                                onOpenLink = { url ->
                                    if (onOpenLink != null) {
                                        onOpenLink(url)
                                    } else {
                                        runCatching {
                                            context.startActivity(
                                                Intent(Intent.ACTION_VIEW, Uri.parse(url))
                                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                            )
                                        }
                                    }
                                },
                            )
                        } else {
                            append(seg.text)
                        }
                    }
                    is MathInlineSegment.InlineMath -> {
                        val key = NativeMathTypesetter.cacheKey(
                            latex = seg.latex,
                            fontSizeSp = baseFontSizeSp * fontScale,
                            isDisplay = false,
                            inkColorArgb = inkArgb,
                            density = density,
                        )
                        val rendered = if (synchronousExport) {
                            NativeMathTypesetter.render(
                                latex = seg.latex,
                                fontSizeSp = baseFontSizeSp * fontScale,
                                isDisplay = false,
                                inkColorArgb = inkArgb,
                                density = density,
                                cacheable = cacheable,
                            )
                        } else {
                            NativeMathTypesetter.getCached(
                                latex = seg.latex,
                                fontSizeSp = baseFontSizeSp * fontScale,
                                isDisplay = false,
                                inkColorArgb = inkArgb,
                                density = density,
                                cacheable = cacheable,
                            ) ?: localRendered[key]
                        }
                        if (rendered != null) {
                            val id = "math_${formulaIdx++}"
                            val widthSp = (rendered.widthDp / fontScale).sp
                            val heightSp = (rendered.heightDp / fontScale).sp
                            inlineMap[id] = InlineTextContent(
                                placeholder = Placeholder(
                                    width = widthSp,
                                    height = heightSp,
                                    placeholderVerticalAlign = PlaceholderVerticalAlign.TextCenter,
                                ),
                            ) {
                                Image(
                                    bitmap = rendered.imageBitmap,
                                    contentDescription = seg.latex,
                                    modifier = Modifier.size(rendered.widthDp.dp, rendered.heightDp.dp),
                                    contentScale = ContentScale.Fit,
                                    filterQuality = FilterQuality.High,
                                )
                            }
                            appendInlineContent(id, "[${seg.latex}]")
                        } else {
                            pushStyle(SpanStyle(fontStyle = androidx.compose.ui.text.font.FontStyle.Italic))
                            append(seg.latex)
                            pop()
                        }
                    }
                    is MathInlineSegment.DisplayMath -> {
                        val key = NativeMathTypesetter.cacheKey(
                            latex = seg.latex,
                            fontSizeSp = baseFontSizeSp * fontScale,
                            isDisplay = true,
                            inkColorArgb = inkArgb,
                            density = density,
                        )
                        val rendered = if (synchronousExport) {
                            NativeMathTypesetter.render(
                                latex = seg.latex,
                                fontSizeSp = baseFontSizeSp * fontScale,
                                isDisplay = true,
                                inkColorArgb = inkArgb,
                                density = density,
                                cacheable = cacheable,
                            )
                        } else {
                            NativeMathTypesetter.getCached(
                                latex = seg.latex,
                                fontSizeSp = baseFontSizeSp * fontScale,
                                isDisplay = true,
                                inkColorArgb = inkArgb,
                                density = density,
                                cacheable = cacheable,
                            ) ?: localRendered[key]
                        }
                        if (rendered != null) {
                            val id = "math_${formulaIdx++}"
                            val widthSp = (rendered.widthDp / fontScale).sp
                            val heightSp = (rendered.heightDp / fontScale).sp
                            inlineMap[id] = InlineTextContent(
                                placeholder = Placeholder(
                                    width = widthSp,
                                    height = heightSp,
                                    placeholderVerticalAlign = PlaceholderVerticalAlign.TextCenter,
                                ),
                            ) {
                                Image(
                                    bitmap = rendered.imageBitmap,
                                    contentDescription = seg.latex,
                                    modifier = Modifier.size(rendered.widthDp.dp, rendered.heightDp.dp),
                                    contentScale = ContentScale.Fit,
                                    filterQuality = FilterQuality.High,
                                )
                            }
                            appendInlineContent(id, "[${seg.latex}]")
                        } else {
                            pushStyle(SpanStyle(fontStyle = androidx.compose.ui.text.font.FontStyle.Italic))
                            append(seg.latex)
                            pop()
                        }
                    }
                }
            }
        }
        built to inlineMap
    }

    val effectiveStyle = style.copy(
        color = inkColor,
        fontSize = baseFontSizeSp.sp,
        lineHeight = lineHeight,
        textAlign = textAlign ?: style.textAlign,
    )
    if (allowSelection) {
        SelectionContainer {
            Text(
                text = annotated,
                inlineContent = inlineContent,
                style = effectiveStyle,
                modifier = modifier,
            )
        }
    } else {
        Text(
            text = annotated,
            inlineContent = inlineContent,
            style = effectiveStyle,
            modifier = modifier,
        )
    }
}

private fun AnnotatedString.Builder.appendInlineMarkdown(
    source: String,
    codeBg: Color,
    linkColor: Color,
    onOpenLink: (String) -> Unit,
) {
    val n = source.length
    var i = 0
    while (i < n) {
        val c = source[i]

        // Escaped punctuation (`\$`, `\*`, `\_`, etc.)
        if (c == '\\' && i + 1 < n && source[i + 1] in "\\`*_~[]()#+-!.$") {
            append(source[i + 1])
            i += 2
            continue
        }

        // Inline code: `code`
        if (c == '`') {
            var ticks = 0
            while (i + ticks < n && source[i + ticks] == '`') ticks++
            val end = source.indexOf("`".repeat(ticks), i + ticks)
            if (end > i + ticks) {
                val code = source.substring(i + ticks, end)
                withStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = codeBg, fontSize = 0.92f.sp.let { TextUnit.Unspecified })) {
                    append(" $code ")
                }
                i = end + ticks
                continue
            }
        }

        // Link: [label](https://...)
        if (c == '[') {
            val closeBracket = source.indexOf(']', i + 1)
            if (closeBracket > i + 1 && closeBracket + 1 < n && source[closeBracket + 1] == '(') {
                val closeParen = source.indexOf(')', closeBracket + 2)
                if (closeParen > closeBracket + 2) {
                    val label = source.substring(i + 1, closeBracket)
                    val url = source.substring(closeBracket + 2, closeParen).trim()
                    if (url.startsWith("http://") || url.startsWith("https://")) {
                        withLink(
                            LinkAnnotation.Clickable(
                                tag = url,
                                styles = TextLinkStyles(
                                    style = SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline),
                                ),
                                linkInteractionListener = { onOpenLink(url) },
                            ),
                        ) {
                            append(label)
                        }
                        i = closeParen + 1
                        continue
                    }
                }
            }
        }

        // Bold + Italic: ***text***
        if (i + 2 < n && source[i] == '*' && source[i + 1] == '*' && source[i + 2] == '*') {
            val end = source.indexOf("***", i + 3)
            if (end > i + 3) {
                withStyle(SpanStyle(fontWeight = FontWeight.Bold, fontStyle = FontStyle.Italic)) {
                    appendInlineMarkdown(source.substring(i + 3, end), codeBg, linkColor, onOpenLink)
                }
                i = end + 3
                continue
            }
        }

        // Bold: **text** or __text__
        if (i + 1 < n && ((source[i] == '*' && source[i + 1] == '*') || (source[i] == '_' && source[i + 1] == '_'))) {
            val delim = if (source[i] == '*') "**" else "__"
            val end = source.indexOf(delim, i + 2)
            if (end > i + 2) {
                withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) {
                    appendInlineMarkdown(source.substring(i + 2, end), codeBg, linkColor, onOpenLink)
                }
                i = end + 2
                continue
            }
        }

        // Strikethrough: ~~text~~
        if (i + 1 < n && source[i] == '~' && source[i + 1] == '~') {
            val end = source.indexOf("~~", i + 2)
            if (end > i + 2) {
                withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)) {
                    appendInlineMarkdown(source.substring(i + 2, end), codeBg, linkColor, onOpenLink)
                }
                i = end + 2
                continue
            }
        }

        // Inline HTML tags: <br>, <u>, <kbd>, <mark>, <sup>, <sub>
        if (c == '<') {
            val gt = source.indexOf('>', i + 1)
            if (gt > i + 1) {
                val tag = source.substring(i + 1, gt).trim().lowercase()
                val afterTag = gt + 1
                if (tag == "br" || tag == "br/" || tag == "br /") {
                    append('\n')
                    i = afterTag
                    continue
                }
                if (tag == "u") {
                    val close = source.indexOf("</u>", afterTag, ignoreCase = true)
                    if (close >= afterTag) {
                        withStyle(SpanStyle(textDecoration = TextDecoration.Underline)) {
                            appendInlineMarkdown(source.substring(afterTag, close), codeBg, linkColor, onOpenLink)
                        }
                        i = close + "</u>".length
                        continue
                    }
                }
                if (tag == "kbd") {
                    val close = source.indexOf("</kbd>", afterTag, ignoreCase = true)
                    if (close >= afterTag) {
                        withStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = codeBg)) {
                            append(" ${source.substring(afterTag, close)} ")
                        }
                        i = close + "</kbd>".length
                        continue
                    }
                }
                if (tag == "mark") {
                    val close = source.indexOf("</mark>", afterTag, ignoreCase = true)
                    if (close >= afterTag) {
                        withStyle(SpanStyle(background = Color(0x55FACC15))) {
                            appendInlineMarkdown(source.substring(afterTag, close), codeBg, linkColor, onOpenLink)
                        }
                        i = close + "</mark>".length
                        continue
                    }
                }
                if (tag == "sup") {
                    val close = source.indexOf("</sup>", afterTag, ignoreCase = true)
                    if (close >= afterTag) {
                        append(mapHtmlScript(source.substring(afterTag, close), HTML_SUPERSCRIPT_MAP, "^"))
                        i = close + "</sup>".length
                        continue
                    }
                }
                if (tag == "sub") {
                    val close = source.indexOf("</sub>", afterTag, ignoreCase = true)
                    if (close >= afterTag) {
                        append(mapHtmlScript(source.substring(afterTag, close), HTML_SUBSCRIPT_MAP, "_"))
                        i = close + "</sub>".length
                        continue
                    }
                }
            }
        }

        // Italic: *text* (avoid matching standalone `* ` bullets or spaces)
        if (c == '*' && i + 1 < n && !source[i + 1].isWhitespace()) {
            val end = source.indexOf('*', i + 1)
            if (end > i + 1 && !source[end - 1].isWhitespace()) {
                withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
                    appendInlineMarkdown(source.substring(i + 1, end), codeBg, linkColor, onOpenLink)
                }
                i = end + 1
                continue
            }
        }

        // Underscore italic: _text_ (require non-alphanumeric boundaries so snake_case_var is preserved)
        if (c == '_' &&
            (i == 0 || !source[i - 1].isLetterOrDigit()) &&
            i + 1 < n && !source[i + 1].isWhitespace() && source[i + 1] != '_'
        ) {
            val end = source.indexOf('_', i + 1)
            if (end > i + 1 && !source[end - 1].isWhitespace() &&
                (end + 1 >= n || !source[end + 1].isLetterOrDigit())
            ) {
                withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
                    appendInlineMarkdown(source.substring(i + 1, end), codeBg, linkColor, onOpenLink)
                }
                i = end + 1
                continue
            }
        }

        append(c)
        i++
    }
}

private val HTML_SUPERSCRIPT_MAP = mapOf(
    '0' to '⁰', '1' to '¹', '2' to '²', '3' to '³', '4' to '⁴', '5' to '⁵', '6' to '⁶', '7' to '⁷', '8' to '⁸', '9' to '⁹',
    '+' to '⁺', '-' to '⁻', '=' to '⁼', '(' to '⁽', ')' to '⁾', 'n' to 'ⁿ', 'i' to 'ⁱ',
)

private val HTML_SUBSCRIPT_MAP = mapOf(
    '0' to '₀', '1' to '₁', '2' to '₂', '3' to '₃', '4' to '₄', '5' to '₅', '6' to '₆', '7' to '₇', '8' to '₈', '9' to '₉',
    '+' to '₊', '-' to '₋', '=' to '₌', '(' to '₍', ')' to '₎',
    'a' to 'ₐ', 'e' to 'ₑ', 'h' to 'ₕ', 'k' to 'ₖ', 'l' to 'ₗ', 'm' to 'ₘ', 'n' to 'ₙ', 'o' to 'ₒ', 'p' to 'ₚ', 's' to 'ₛ', 't' to 'ₜ', 'x' to 'ₓ',
)

private fun mapHtmlScript(text: String, table: Map<Char, Char>, fallbackPrefix: String): String {
    if (text.isEmpty()) return ""
    val sb = StringBuilder(text.length)
    for (ch in text) {
        val mapped = table[ch] ?: return "$fallbackPrefix($text)"
        sb.append(mapped)
    }
    return sb.toString()
}

/**
 * Live formula preview & confirmation banner embedded inside the composer
 * whenever the user pastes or types LaTeX math.
 */
@Composable
fun ComposerMathPreviewStrip(
    text: String,
    accentColor: Color,
    isDark: Boolean,
    isCollapsed: Boolean,
    onToggleCollapsed: () -> Unit,
    onConfirmAsAttachment: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val inkColor = if (isDark) Color.White.copy(alpha = 0.95f) else Color(0xFF0F172A)
    val extracted = remember(text) { MathMarkdownParser.extractFormulaAttachment(text) }
    val haptic = LocalHapticFeedback.current
    val bg = if (isDark) Color.White.copy(alpha = 0.08f) else Color.White.copy(alpha = 0.86f)
    val border = if (isDark) Color.White.copy(alpha = 0.14f) else accentColor.copy(alpha = 0.22f)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(bg)
            .border(0.8.dp, border, RoundedCornerShape(16.dp))
            .padding(horizontal = 11.dp, vertical = 7.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                imageVector = Icons.Outlined.Functions,
                contentDescription = null,
                tint = accentColor,
                modifier = Modifier.size(15.dp),
            )
            Text(
                text = "公式实时预览",
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                color = DswTheme.colors.labelSecondary,
                modifier = Modifier.weight(1f),
            )
            if (onConfirmAsAttachment != null && extracted != null) {
                Row(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(accentColor)
                        .clickable {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onConfirmAsAttachment()
                        }
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.CheckCircle,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(13.dp),
                    )
                    Text(
                        text = "确认公式",
                        color = Color.White,
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                    )
                }
            }
            Box(
                modifier = Modifier
                    .size(24.dp, 20.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onToggleCollapsed),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = if (isCollapsed) Icons.Outlined.KeyboardArrowDown else Icons.Outlined.KeyboardArrowUp,
                    contentDescription = if (isCollapsed) "展开公式预览" else "收起公式预览",
                    tint = DswTheme.colors.labelSecondary,
                    modifier = Modifier.size(16.dp),
                )
            }
        }

        AnimatedVisibility(visible = !isCollapsed) {
            if (extracted != null && extracted.remainingText.isEmpty()) {
                Box(modifier = Modifier.heightIn(max = 112.dp)) {
                    MathDisplayBlock(
                        latex = extracted.latex,
                        inkColor = inkColor,
                        fontSizeSp = 16.5f,
                        compact = true,
                    )
                }
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 112.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    MathRichText(
                        text = text,
                        inkColor = inkColor,
                        baseFontSizeSp = 15f,
                        lineHeight = 20.sp,
                        interpretMarkdown = false,
                        allowUnclosedTrailing = true,
                        detectBareLaTeX = true,
                        allowSelection = false,
                        compactDisplayMath = true,
                    )
                }
            }
        }
    }
}

/**
 * Photo-attachment style formula chip in the composer attachment strip.
 */
@Composable
fun ComposerFormulaAttachmentChip(
    formula: AttachedFormula,
    accentColor: Color,
    isDark: Boolean,
    onTapInspect: () -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val inkColor = if (isDark) Color.White.copy(alpha = 0.95f) else Color(0xFF0F172A)
    val inkArgb = inkColor.toArgb()
    val density = LocalDensity.current.density
    val cached = remember(formula.latex, inkArgb, density) {
        NativeMathTypesetter.getCached(
            latex = formula.latex,
            fontSizeSp = 13.5f,
            isDisplay = true,
            inkColorArgb = inkArgb,
            density = density,
        )
    }
    var asyncRendered by remember(formula.latex, inkArgb, density) { mutableStateOf(cached) }
    LaunchedEffect(formula.latex, inkArgb, density) {
        if (cached == null) {
            asyncRendered = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                NativeMathTypesetter.render(
                    latex = formula.latex,
                    fontSizeSp = 13.5f,
                    isDisplay = true,
                    inkColorArgb = inkArgb,
                    density = density,
                )
            }
        }
    }
    val rendered = cached ?: asyncRendered
    val maxChipH = 34f
    val fitScale = if (rendered != null) minOf(1f, maxChipH / maxOf(1f, rendered.heightDp)) else 1f
    val displayW = if (rendered != null) (rendered.widthDp * fitScale).coerceIn(36f, 184f) else 72f
    val displayH = if (rendered != null) (rendered.heightDp * fitScale).coerceAtLeast(16f) else 22f

    val chipBg = if (isDark) Color.White.copy(alpha = 0.11f) else Color.White.copy(alpha = 0.94f)
    val chipBorder = if (isDark) Color.White.copy(alpha = 0.18f) else accentColor.copy(alpha = 0.24f)

    Box(modifier = modifier) {
        Row(
            modifier = Modifier
                .height(46.dp)
                .clip(CircleShape)
                .background(chipBg)
                .border(0.9.dp, chipBorder, CircleShape)
                .clickable(onClick = onTapInspect)
                .padding(start = 8.dp, end = 34.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(24.dp)
                    .clip(CircleShape)
                    .background(accentColor.copy(alpha = if (isDark) 0.22f else 0.12f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Outlined.Functions,
                    contentDescription = null,
                    tint = accentColor,
                    modifier = Modifier.size(14.dp),
                )
            }
            Box(
                modifier = Modifier
                    .width(displayW.dp)
                    .height(displayH.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (rendered != null) {
                    Image(
                        bitmap = rendered.imageBitmap,
                        contentDescription = formula.latex,
                        modifier = Modifier.size((rendered.widthDp * fitScale).dp, displayH.dp),
                        contentScale = ContentScale.Fit,
                        filterQuality = FilterQuality.High,
                    )
                } else {
                    Text(
                        text = formula.latex,
                        color = inkColor.copy(alpha = 0.72f),
                        fontSize = 12.sp,
                        fontStyle = FontStyle.Italic,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        Box(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(end = 7.dp)
                .size(22.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.94f))
                .clickable(onClick = onRemove),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Outlined.Close,
                contentDescription = "移除已附加公式",
                tint = Color(0xFF1F2937),
                modifier = Modifier.size(13.dp),
            )
        }
    }
}

/**
 * Right-aligned scrollable formula card rendered above a user message bubble.
 */
@Composable
fun UserMessageFormulaCard(
    formula: AttachedFormula,
    isDark: Boolean,
    modifier: Modifier = Modifier,
    onShowToast: ((String) -> Unit)? = null,
) {
    val inkColor = if (isDark) Color.White.copy(alpha = 0.95f) else Color(0xFF111827)
    val bg = if (isDark) Color.White.copy(alpha = 0.11f) else Color(0xFFF1F3F5)
    val border = if (isDark) Color.White.copy(alpha = 0.12f) else Color.Black.copy(alpha = 0.05f)

    Column(
        modifier = modifier
            .widthIn(max = 316.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(bg)
            .border(0.7.dp, border, RoundedCornerShape(20.dp))
            .padding(horizontal = 15.dp, vertical = 11.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Icon(
                imageVector = Icons.Outlined.Functions,
                contentDescription = null,
                tint = DswTheme.colors.labelSecondary,
                modifier = Modifier.size(13.dp),
            )
            Text(
                text = "数学公式",
                style = MaterialTheme.typography.labelSmall,
                color = DswTheme.colors.labelSecondary,
            )
        }
        MathDisplayBlock(
            latex = formula.latex,
            inkColor = inkColor,
            fontSizeSp = 17.5f,
            compact = true,
            onCopied = onShowToast,
        )
    }
}

private val mathQuickTemplates: List<Pair<String, String>> = listOf(
    "\$…\$" to "$ $",
    "\$\$…\$\$" to "$$\n\n$$",
    "a/b" to "\\frac{}{}",
    "√" to "\\sqrt{}",
    "xⁿ" to "^{}",
    "xₙ" to "_{}",
    "∫" to "\\int_{}^{} ",
    "∑" to "\\sum_{i=1}^{n} ",
    "lim" to "\\lim_{x \\to 0} ",
    "±" to "\\pm ",
    "α" to "\\alpha",
    "π" to "\\pi",
    "≤" to "\\le ",
    "≥" to "\\ge ",
    "→" to "\\to ",
    "分段" to "\\begin{cases}  &  \\\\  &  \\end{cases}",
)

/**
 * Compact 16-pill 1-tap LaTeX quick-insert bar for mobile keyboards.
 */
@Composable
fun ComposerMathQuickBar(
    accentColor: Color,
    isDark: Boolean,
    onInsert: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptic = LocalHapticFeedback.current
    val pillBg = if (isDark) Color.White.copy(alpha = 0.10f) else Color.White.copy(alpha = 0.88f)
    val pillBorder = if (isDark) Color.White.copy(alpha = 0.14f) else accentColor.copy(alpha = 0.18f)
    val pillInk = if (isDark) Color.White.copy(alpha = 0.92f) else Color(0xFF1E293B)

    LazyRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        contentPadding = PaddingValues(horizontal = 2.dp),
    ) {
        items(mathQuickTemplates, key = { it.first }) { (label, snippet) ->
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(pillBg)
                    .border(0.6.dp, pillBorder, CircleShape)
                    .clickable {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onInsert(snippet)
                    }
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    color = pillInk,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium,
                    fontFamily = FontFamily.Serif,
                )
            }
        }
    }
}

/**
 * Modal bottom sheet to inspect a confirmed formula attachment (preview + raw selectable LaTeX + Copy + Remove).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FormulaInspectSheet(
    formula: AttachedFormula,
    onDismiss: () -> Unit,
    onRemove: () -> Unit,
    onShowToast: ((String) -> Unit)? = null,
) {
    val context = LocalContext.current
    val isDark = !DswTheme.colors.isLight
    val inkColor = if (isDark) Color.White.copy(alpha = 0.95f) else Color(0xFF0F172A)
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Color.Transparent,
        scrimColor = if (isDark) Color.Black.copy(alpha = 0.36f) else Color(0xFF0F172A).copy(alpha = 0.18f),
        dragHandle = null,
    ) {
        io.github.hakunm.deepseekharness.ui.theme.ApplySheetWindowBlur()
        io.github.hakunm.deepseekharness.ui.chat.AppleFloatingGlassSheetBody {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Outlined.Functions,
                    contentDescription = null,
                    tint = DswTheme.colors.accent,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "公式预览",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = DswTheme.colors.labelPrimary,
                    modifier = Modifier.weight(1f),
                )
            }

            Surface(
                shape = RoundedCornerShape(16.dp),
                color = if (isDark) Color.White.copy(alpha = 0.06f) else Color(0xFFF8FAFC),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Box(modifier = Modifier.padding(14.dp)) {
                    MathDisplayBlock(
                        latex = formula.latex,
                        inkColor = inkColor,
                        fontSizeSp = 19f,
                        compact = false,
                        onCopied = onShowToast,
                    )
                }
            }

            Surface(
                shape = RoundedCornerShape(12.dp),
                color = Color(0xFF0B101C),
                modifier = Modifier.fillMaxWidth(),
            ) {
                SelectionContainer {
                    Text(
                        text = formula.latex,
                        color = Color(0xFFE2E8F0),
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(12.dp),
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    onClick = {
                        copyMathLatex(context, formula.latex, onShowToast)
                    },
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("复制 LaTeX")
                }
                Button(
                    onClick = {
                        onRemove()
                        onDismiss()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Outlined.DeleteOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("移除公式")
                }
            }
        }
        }
    }
}
