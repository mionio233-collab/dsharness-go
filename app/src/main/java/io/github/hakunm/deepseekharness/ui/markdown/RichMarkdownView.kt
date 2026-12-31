package io.github.hakunm.deepseekharness.ui.markdown

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Paint
import android.graphics.Typeface
import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.ScrollableDefaults
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.OpenInFull
import androidx.compose.material.icons.outlined.TableChart
import androidx.compose.material.icons.outlined.UnfoldMore
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.hakunm.deepseekharness.R
import io.github.hakunm.deepseekharness.markdown.MarkdownBlock
import io.github.hakunm.deepseekharness.markdown.MarkdownBlockParser
import io.github.hakunm.deepseekharness.markdown.MarkdownTableColumnAlignment
import io.github.hakunm.deepseekharness.markdown.MarkdownTableColumnSizing
import io.github.hakunm.deepseekharness.markdown.MarkdownTableFormatting
import io.github.hakunm.deepseekharness.ui.RemoteImagePreviews
import io.github.hakunm.deepseekharness.ui.theme.DswTheme
import kotlinx.coroutines.delay
import java.io.File

private const val MAX_COLLAPSED_MARKDOWN_CHARS = 24_000

/**
 * Thread-safe block cache mirroring iOS `MarkdownBlockCache`:
 * - Bounded 180-entry final cache with structural key + exact source match
 * - Per-`streamKey` isolated `StreamingCursor` LRU map capped at 12 concurrent streams
 *   so interleaved sessions / edit-resend / similar replies NEVER leak cursor state.
 */
object MarkdownBlockCache {
    private data class CacheEntry(val source: String, val blocks: List<MarkdownBlock>)

    private val lock = Any()
    private val finalCache = object : LinkedHashMap<String, CacheEntry>(192, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CacheEntry>?): Boolean = size > 180
    }
    private val streamingCursors = LinkedHashMap<String, MarkdownBlockParser.StreamingCursor>(16, 0.75f, true)
    private const val MAX_CONCURRENT_CURSORS = 12

    private fun structuralKey(prefix: String, text: String): String {
        val len = text.length
        val head = text.take(20)
        val tail = text.takeLast(20)
        val q1 = if (len > 96) text[len / 4].code else 0
        val mid = if (len > 48) text[len / 2].code else 0
        val q3 = if (len > 96) text[(len * 3) / 4].code else 0
        return "$prefix|$len|$q1:$mid:$q3|$head|$tail"
    }

    fun blocks(markdown: String, isStreaming: Boolean, streamKey: String? = null): List<MarkdownBlock> {
        synchronized(lock) {
            if (markdown.isEmpty()) {
                if (streamKey != null) streamingCursors.remove(streamKey)
                return emptyList()
            }
            if (!isStreaming) {
                if (streamKey != null) streamingCursors.remove(streamKey)
                val key = structuralKey("F", markdown)
                val hit = finalCache[key]
                if (hit != null && hit.source == markdown) return hit.blocks
                val parsed = MarkdownBlockParser.parse(markdown, isStreaming = false)
                finalCache[key] = CacheEntry(markdown, parsed)
                return parsed
            }
            val bucket = streamKey ?: "__default_stream__"
            val cursor = streamingCursors.getOrPut(bucket) { MarkdownBlockParser.StreamingCursor() }
            val result = cursor.update(markdown, isStreaming = true)
            while (streamingCursors.size > MAX_CONCURRENT_CURSORS) {
                val eldest = streamingCursors.keys.firstOrNull() ?: break
                streamingCursors.remove(eldest)
            }
            return result
        }
    }

    fun clearStream(streamKey: String) {
        synchronized(lock) {
            streamingCursors.remove(streamKey)
        }
    }

    fun clearAll() {
        synchronized(lock) {
            finalCache.clear()
            streamingCursors.clear()
        }
    }
}

@Composable
fun RichMarkdownView(
    markdown: String,
    modifier: Modifier = Modifier,
    isStreaming: Boolean = false,
    streamKey: String? = null,
    accentColor: Color = DswTheme.colors.accent,
    bodyInkOverride: Color? = null,
    staticExport: Boolean = false,
    workspaceDir: File? = null,
    onOpenLink: ((String) -> Unit)? = null,
    onOpenFile: ((File) -> Unit)? = null,
    onShowToast: ((String) -> Unit)? = null,
) {
    val isDark = !DswTheme.colors.isLight
    val bodyInk = bodyInkOverride ?: if (isDark) Color.White.copy(alpha = 0.92f) else Color(0xFF1F2937)
    var expandedLongContent by remember(streamKey) { mutableStateOf(false) }

    val isOverLimit = !isStreaming && !staticExport && !expandedLongContent && markdown.length > MAX_COLLAPSED_MARKDOWN_CHARS
    val displaySource = remember(markdown, isOverLimit) {
        if (isOverLimit) markdown.take(MAX_COLLAPSED_MARKDOWN_CHARS) + "\n\n…" else markdown
    }

    val blocks = remember(displaySource, isStreaming, streamKey, staticExport) {
        MarkdownBlockCache.blocks(displaySource, isStreaming = if (staticExport) false else isStreaming, streamKey = if (staticExport) null else streamKey)
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(if (staticExport) 8.dp else 10.dp),
    ) {
        blocks.forEachIndexed { idx, block ->
            key("$idx-${block.kindTag}") {
                RichMarkdownBlockItem(
                    block = block,
                    bodyInk = bodyInk,
                    accentColor = accentColor,
                    isStreaming = if (staticExport) false else isStreaming,
                    staticExport = staticExport,
                    workspaceDir = workspaceDir,
                    onOpenLink = onOpenLink,
                    onOpenFile = onOpenFile,
                    onShowToast = onShowToast,
                )
            }
        }

        if (isOverLimit) {
            Surface(
                shape = CircleShape,
                color = accentColor.copy(alpha = if (isDark) 0.18f else 0.10f),
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable { expandedLongContent = true },
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.UnfoldMore,
                        contentDescription = null,
                        tint = accentColor,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = stringResource(R.string.md_expand_full_content, markdown.length),
                        color = accentColor,
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    )
                }
            }
        }
    }
}

@Composable
private fun RichMarkdownBlockItem(
    block: MarkdownBlock,
    bodyInk: Color,
    accentColor: Color,
    isStreaming: Boolean,
    staticExport: Boolean,
    workspaceDir: File?,
    onOpenLink: ((String) -> Unit)?,
    onOpenFile: ((File) -> Unit)?,
    onShowToast: ((String) -> Unit)?,
) {
    val baseProseSp = if (staticExport) 14.5f else 16.5f
    val baseLineHeight = if (staticExport) 22.sp else 25.sp
    when (block) {
        is MarkdownBlock.Image -> {
            RemoteImagePreviews(
                content = "![${block.alt}](${block.url})",
                workspaceDir = workspaceDir,
                staticExport = staticExport,
            )
        }
        is MarkdownBlock.MathBlock -> {
            MathDisplayBlock(
                latex = block.latex,
                inkColor = bodyInk,
                fontSizeSp = if (staticExport) 16.5f else 18.5f,
                compact = false,
                synchronousExport = staticExport,
                onCopied = onShowToast,
                modifier = Modifier.padding(vertical = 2.dp),
            )
        }
        is MarkdownBlock.Heading -> {
            val sizeSp = when (block.level) {
                1 -> if (staticExport) 18f else 20f
                2 -> if (staticExport) 16.5f else 18f
                else -> if (staticExport) 15f else 16f
            }
            val weight = if (block.level <= 3) FontWeight.SemiBold else FontWeight.Medium
            MathRichText(
                text = block.text,
                inkColor = bodyInk,
                style = TextStyle(fontWeight = weight),
                baseFontSizeSp = sizeSp,
                lineHeight = (sizeSp + 6f).sp,
                interpretMarkdown = true,
                allowUnclosedTrailing = isStreaming,
                allowSelection = !isStreaming && !staticExport,
                synchronousExport = staticExport,
                accentColor = accentColor,
                onOpenLink = onOpenLink,
                onShowToast = onShowToast,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
            )
        }
        is MarkdownBlock.Blockquote -> {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Min)
                    .padding(vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .width(3.dp)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(2.dp))
                        .background(accentColor.copy(alpha = 0.55f)),
                )
                MathRichText(
                    text = block.text,
                    inkColor = bodyInk.copy(alpha = 0.84f),
                    baseFontSizeSp = if (staticExport) 14f else 15.5f,
                    lineHeight = if (staticExport) 20.sp else 22.sp,
                    interpretMarkdown = true,
                    allowUnclosedTrailing = isStreaming,
                    allowSelection = !isStreaming && !staticExport,
                    synchronousExport = staticExport,
                    accentColor = accentColor,
                    onOpenLink = onOpenLink,
                    onShowToast = onShowToast,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        is MarkdownBlock.BulletItem -> {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = (block.indent * 16 + 4).dp),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(11.dp),
            ) {
                Box(
                    modifier = Modifier
                        .padding(top = 9.dp)
                        .size(6.dp)
                        .border(1.25.dp, bodyInk.copy(alpha = 0.85f), CircleShape),
                )
                MathRichText(
                    text = block.text,
                    inkColor = bodyInk,
                    baseFontSizeSp = baseProseSp,
                    lineHeight = baseLineHeight,
                    interpretMarkdown = true,
                    allowUnclosedTrailing = isStreaming,
                    allowSelection = !isStreaming && !staticExport,
                    synchronousExport = staticExport,
                    accentColor = accentColor,
                    onOpenLink = onOpenLink,
                    onShowToast = onShowToast,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        is MarkdownBlock.NumberedItem -> {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 2.dp),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(9.dp),
            ) {
                Text(
                    text = block.marker,
                    color = bodyInk.copy(alpha = 0.82f),
                    style = TextStyle(
                        fontSize = if (staticExport) 14.sp else 16.sp,
                        fontWeight = FontWeight.Medium,
                        fontFeatureSettings = "tnum",
                    ),
                    modifier = Modifier
                        .widthIn(min = 20.dp)
                        .padding(top = 1.dp),
                )
                MathRichText(
                    text = block.text,
                    inkColor = bodyInk,
                    baseFontSizeSp = baseProseSp,
                    lineHeight = baseLineHeight,
                    interpretMarkdown = true,
                    allowUnclosedTrailing = isStreaming,
                    allowSelection = !isStreaming && !staticExport,
                    synchronousExport = staticExport,
                    accentColor = accentColor,
                    onOpenLink = onOpenLink,
                    onShowToast = onShowToast,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        is MarkdownBlock.Code -> {
            CodeBlockCard(language = block.language, code = block.code, staticExport = staticExport, onShowToast = onShowToast)
        }
        is MarkdownBlock.Table -> {
            MarkdownTableCard(
                rows = block.rows,
                alignments = block.alignments,
                accentColor = accentColor,
                bodyInk = bodyInk,
                isStreaming = isStreaming,
                staticExport = staticExport,
                onOpenLink = onOpenLink,
                onShowToast = onShowToast,
            )
        }
        MarkdownBlock.Divider -> {
            HorizontalDivider(
                modifier = Modifier.padding(vertical = 4.dp),
                color = bodyInk.copy(alpha = 0.14f),
            )
        }
        is MarkdownBlock.Prose -> {
            MathRichText(
                text = block.text,
                inkColor = bodyInk,
                baseFontSizeSp = baseProseSp,
                lineHeight = baseLineHeight,
                interpretMarkdown = true,
                allowUnclosedTrailing = isStreaming,
                allowSelection = !isStreaming && !staticExport,
                synchronousExport = staticExport,
                accentColor = accentColor,
                onOpenLink = onOpenLink,
                onShowToast = onShowToast,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun CodeBlockCard(
    language: String,
    code: String,
    staticExport: Boolean = false,
    onShowToast: ((String) -> Unit)?,
) {
    val context = LocalContext.current
    var copied by remember { mutableStateOf(false) }

    LaunchedEffect(copied) {
        if (copied) {
            delay(1500)
            copied = false
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Color(0xFF0B101C))
            .border(0.8.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(14.dp)),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color.White.copy(alpha = 0.06f))
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = language.uppercase(),
                color = Color(0xFF94A3B8),
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier.weight(1f),
            )
            if (!staticExport) {
                Row(
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            cm?.setPrimaryClip(ClipData.newPlainText("Code", code))
                            copied = true
                            onShowToast?.invoke(context.getString(R.string.md_code_copied_toast))
                        }
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        imageVector = if (copied) Icons.Outlined.Check else Icons.Outlined.ContentCopy,
                        contentDescription = stringResource(R.string.md_copy_code),
                        tint = if (copied) Color(0xFF4ADE80) else Color(0xFFCBD5E1),
                        modifier = Modifier.size(13.dp),
                    )
                    Text(
                        text = if (copied) stringResource(R.string.md_copied) else stringResource(R.string.md_copy),
                        color = if (copied) Color(0xFF4ADE80) else Color(0xFFCBD5E1),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }

        if (staticExport) {
            Text(
                text = code,
                color = Color(0xFFE2E8F0),
                fontSize = 11.5.sp,
                lineHeight = 17.sp,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
            )
        } else {
            SelectionContainer {
                Text(
                    text = code,
                    color = Color(0xFFE2E8F0),
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(12.dp),
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MarkdownTableCard(
    rows: List<List<String>>,
    alignments: List<MarkdownTableColumnAlignment>,
    accentColor: Color,
    bodyInk: Color,
    isStreaming: Boolean,
    staticExport: Boolean = false,
    onOpenLink: ((String) -> Unit)?,
    onShowToast: ((String) -> Unit)?,
) {
    val context = LocalContext.current
    val isDark = !DswTheme.colors.isLight
    var copiedKind by remember { mutableStateOf<String?>(null) }
    var showFullscreen by remember { mutableStateOf(false) }

    LaunchedEffect(copiedKind) {
        if (copiedKind != null) {
            delay(1500)
            copiedKind = null
        }
    }

    val normalized = remember(rows) { MarkdownTableFormatting.normalizeRows(rows) }
    val colCount = normalized.firstOrNull()?.size ?: 1
    val dataRowCount = maxOf(0, normalized.size - 1)
    val resolvedAlignments = remember(normalized, alignments) {
        MarkdownTableFormatting.resolvedColumnAlignments(normalized, alignments)
    }
    val markdownClipboard = remember(normalized, alignments) {
        MarkdownTableFormatting.markdownString(normalized, alignments)
    }
    val csvClipboard = remember(normalized) {
        MarkdownTableFormatting.csvString(normalized)
    }

    fun copyPayload(label: String, text: String, kind: String, toastMessage: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText(label, text))
        copiedKind = kind
        if (onShowToast != null) onShowToast(toastMessage)
        else Toast.makeText(context, toastMessage, Toast.LENGTH_SHORT).show()
    }

    val cardFill = if (isDark) Color.White.copy(alpha = 0.055f) else Color.White.copy(alpha = 0.80f)
    val borderColor = if (isDark) Color.White.copy(alpha = 0.12f) else Color.Black.copy(alpha = 0.085f)
    val toolbarBg = if (isDark) Color.White.copy(alpha = 0.045f) else accentColor.copy(alpha = 0.055f)
    val chipBg = if (isDark) Color.White.copy(alpha = 0.07f) else Color.Black.copy(alpha = 0.045f)

    if (staticExport) {
        ExportStaticMarkdownTable(
            rows = normalized,
            resolvedAlignments = resolvedAlignments,
            accentColor = accentColor,
            bodyInk = bodyInk,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(if (bodyInk.luminance() > 0.5f) Color.White.copy(alpha = 0.06f) else Color.White.copy(alpha = 0.86f))
                .border(0.7.dp, if (bodyInk.luminance() > 0.5f) Color.White.copy(alpha = 0.14f) else Color.Black.copy(alpha = 0.10f), RoundedCornerShape(12.dp)),
        )
        return
    }

    var inlineScrollable by remember(normalized) { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(cardFill)
            .border(0.7.dp, borderColor, RoundedCornerShape(16.dp)),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(toolbarBg)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                imageVector = Icons.Outlined.TableChart,
                contentDescription = null,
                tint = accentColor,
                modifier = Modifier.size(14.dp),
            )
            Text(
                text = if (dataRowCount > 0) stringResource(R.string.md_table_summary_rows_cols, dataRowCount, colCount)
                else stringResource(R.string.md_table_summary_cols, colCount),
                style = MaterialTheme.typography.labelSmall.copy(
                    fontWeight = FontWeight.SemiBold,
                    fontFeatureSettings = "tnum",
                ),
                color = DswTheme.colors.labelSecondary,
                modifier = Modifier.weight(1f),
            )
            val mdToast = stringResource(R.string.md_table_copied_md_toast)
            val csvToast = stringResource(R.string.md_table_copied_csv_toast)
            Row(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(chipBg)
                    .clickable { copyPayload("Markdown Table", markdownClipboard, "md", mdToast) }
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(
                    imageVector = if (copiedKind == "md") Icons.Outlined.Check else Icons.Outlined.ContentCopy,
                    contentDescription = stringResource(R.string.md_table_copy_md_long),
                    tint = if (copiedKind == "md") Color(0xFF22C55E) else DswTheme.colors.labelSecondary,
                    modifier = Modifier.size(12.dp),
                )
                Text(
                    text = if (copiedKind == "md") stringResource(R.string.md_copied) else "MD",
                    color = if (copiedKind == "md") Color(0xFF22C55E) else DswTheme.colors.labelSecondary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Row(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(chipBg)
                    .clickable { copyPayload("CSV Table", csvClipboard, "csv", csvToast) }
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(
                    imageVector = if (copiedKind == "csv") Icons.Outlined.Check else Icons.Outlined.ContentCopy,
                    contentDescription = stringResource(R.string.md_table_copy_csv_long),
                    tint = if (copiedKind == "csv") Color(0xFF22C55E) else DswTheme.colors.labelSecondary,
                    modifier = Modifier.size(12.dp),
                )
                Text(
                    text = if (copiedKind == "csv") stringResource(R.string.md_copied) else "CSV",
                    color = if (copiedKind == "csv") Color(0xFF22C55E) else DswTheme.colors.labelSecondary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            if (inlineScrollable || colCount >= 3 || dataRowCount >= 5) {
                Box(
                    modifier = Modifier
                        .size(26.dp, 24.dp)
                        .clip(CircleShape)
                        .background(chipBg)
                        .clickable { showFullscreen = true },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.OpenInFull,
                        contentDescription = stringResource(R.string.md_table_fullscreen_desc),
                        tint = DswTheme.colors.labelSecondary,
                        modifier = Modifier.size(12.dp),
                    )
                }
            }
        }

        HorizontalDivider(thickness = 0.6.dp, color = borderColor)

        StickyFreezeTableGrid(
            rows = normalized,
            resolvedAlignments = resolvedAlignments,
            accentColor = accentColor,
            bodyInk = bodyInk,
            isStreaming = isStreaming,
            expanded = false,
            onScrollableDetected = { inlineScrollable = it },
            onOpenLink = onOpenLink,
            onShowToast = onShowToast,
            modifier = Modifier.fillMaxWidth(),
        )
    }

    if (showFullscreen) {
        Dialog(
            onDismissRequest = { showFullscreen = false },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Scaffold(
                topBar = {
                    TopAppBar(
                        title = { Text(stringResource(R.string.md_table_fullscreen_title, dataRowCount, colCount), fontSize = 16.sp) },
                        navigationIcon = {
                            IconButton(onClick = { showFullscreen = false }) {
                                Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.md_close))
                            }
                        },
                        actions = {
                            val mdCopiedToast = stringResource(R.string.md_table_copied_md_toast)
                            val csvCopiedToast = stringResource(R.string.md_table_copied_csv_toast)
                            TextButton(onClick = {
                                copyPayload("Markdown Table", markdownClipboard, "md", mdCopiedToast)
                            }) {
                                Text(stringResource(R.string.md_table_copy_md_long))
                            }
                            TextButton(onClick = {
                                copyPayload("CSV Table", csvClipboard, "csv", csvCopiedToast)
                            }) {
                                Text(stringResource(R.string.md_table_copy_csv_long))
                            }
                        },
                    )
                },
            ) { pad ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(pad)
                        .padding(12.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(cardFill)
                        .border(0.7.dp, borderColor, RoundedCornerShape(16.dp)),
                ) {
                    StickyFreezeTableGrid(
                        rows = normalized,
                        resolvedAlignments = resolvedAlignments,
                        accentColor = accentColor,
                        bodyInk = bodyInk,
                        isStreaming = isStreaming,
                        expanded = true,
                        onOpenLink = onOpenLink,
                        onShowToast = onShowToast,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
    }
}

@Composable
private fun ExportStaticMarkdownTable(
    rows: List<List<String>>,
    resolvedAlignments: List<MarkdownTableColumnAlignment>,
    accentColor: Color,
    bodyInk: Color,
    modifier: Modifier = Modifier,
) {
    if (rows.isEmpty()) return
    val isDarkCard = bodyInk.luminance() > 0.5f
    val density = LocalDensity.current.density
    val fontScale = LocalDensity.current.fontScale
    val headerBg = accentColor.copy(alpha = if (isDarkCard) 0.20f else 0.10f)
    val zebraBg = if (isDarkCard) Color.White.copy(alpha = 0.04f) else Color.Black.copy(alpha = 0.025f)
    val rowDivider = if (isDarkCard) Color.White.copy(alpha = 0.10f) else Color.Black.copy(alpha = 0.08f)
    val colDivider = if (isDarkCard) Color.White.copy(alpha = 0.07f) else Color.Black.copy(alpha = 0.06f)
    val headerDivider = accentColor.copy(alpha = if (isDarkCard) 0.32f else 0.22f)

    val headerPaint = remember(density, fontScale) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 12.5f * density * fontScale
            typeface = Typeface.DEFAULT_BOLD
        }
    }
    val bodyPaint = remember(density, fontScale) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 13f * density * fontScale
            typeface = Typeface.DEFAULT
        }
    }

    BoxWithConstraints(modifier = modifier) {
        val containerWidthDp = maxWidth.value.coerceAtLeast(120f)
        val colCount = rows.first().size.coerceAtLeast(1)
        val rawMetrics = remember(rows, containerWidthDp, density, fontScale) {
            MarkdownTableColumnSizing.computeColumnWidths(
                rows = rows,
                containerWidthDp = containerWidthDp,
                isExpanded = false,
                freezeFirstColumn = false,
                measureLineWidth = { text, isHeader ->
                    (if (isHeader) headerPaint else bodyPaint).measureText(text) / density
                },
            )
        }
        val totalNatural = rawMetrics.widths.sum().coerceAtLeast(1f)
        val shrink = if (totalNatural > containerWidthDp + 0.5f) (containerWidthDp / totalNatural) else 1f
        val fontFactor = shrink.coerceAtLeast(0.76f)
        val headerSp = (12.5f * fontFactor).coerceAtLeast(10.5f)
        val cellSp = (13f * fontFactor).coerceAtLeast(10.5f)
        val padH = if (shrink < 0.85f) 6.dp else 9.dp

        Column(modifier = Modifier.fillMaxWidth()) {
            rows.forEachIndexed { rIdx, cols ->
                val isHeader = rIdx == 0
                val rowBg = when {
                    isHeader -> headerBg
                    rIdx % 2 == 0 -> zebraBg
                    else -> Color.Transparent
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(IntrinsicSize.Min)
                        .background(rowBg),
                ) {
                    for (cIdx in 0 until colCount) {
                        val rawCell = cols.getOrElse(cIdx) { "" }
                        val weight = rawMetrics.widths.getOrElse(cIdx) { 60f }.coerceAtLeast(24f)
                        val align = resolvedAlignments.getOrElse(cIdx) { MarkdownTableColumnAlignment.LEADING }
                        val boxAlign = when (align) {
                            MarkdownTableColumnAlignment.CENTER -> Alignment.TopCenter
                            MarkdownTableColumnAlignment.TRAILING -> Alignment.TopEnd
                            else -> Alignment.TopStart
                        }
                        val textAlign = when (align) {
                            MarkdownTableColumnAlignment.CENTER -> TextAlign.Center
                            MarkdownTableColumnAlignment.TRAILING -> TextAlign.End
                            else -> TextAlign.Start
                        }
                        val displayText = MarkdownTableFormatting.displayCellText(rawCell)
                        val isEmpty = displayText == "—" && rawCell.isBlank()
                        Box(
                            modifier = Modifier
                                .weight(weight)
                                .fillMaxHeight()
                                .padding(horizontal = padH, vertical = if (isHeader) 8.dp else 7.dp),
                            contentAlignment = boxAlign,
                        ) {
                            MathRichText(
                                text = displayText,
                                inkColor = if (isHeader) bodyInk else if (isEmpty) bodyInk.copy(alpha = 0.5f) else bodyInk.copy(alpha = 0.94f),
                                style = TextStyle(
                                    fontWeight = if (isHeader) FontWeight.SemiBold else FontWeight.Normal,
                                    fontFeatureSettings = "tnum",
                                ),
                                baseFontSizeSp = if (isHeader) headerSp else cellSp,
                                lineHeight = ((if (isHeader) headerSp else cellSp) + 4.5f).sp,
                                textAlign = textAlign,
                                interpretMarkdown = true,
                                allowSelection = false,
                                compactDisplayMath = true,
                                synchronousExport = true,
                                accentColor = accentColor,
                            )
                        }
                        if (cIdx < colCount - 1) {
                            Box(
                                modifier = Modifier
                                    .width(0.5.dp)
                                    .fillMaxHeight()
                                    .background(colDivider),
                            )
                        }
                    }
                }
                if (rIdx < rows.lastIndex) {
                    HorizontalDivider(
                        thickness = if (isHeader) 0.9.dp else 0.5.dp,
                        color = if (isHeader) headerDivider else rowDivider,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun StickyFreezeTableGrid(
    rows: List<List<String>>,
    resolvedAlignments: List<MarkdownTableColumnAlignment>,
    accentColor: Color,
    bodyInk: Color,
    isStreaming: Boolean,
    expanded: Boolean,
    onScrollableDetected: ((Boolean) -> Unit)? = null,
    onOpenLink: ((String) -> Unit)?,
    onShowToast: ((String) -> Unit)?,
    modifier: Modifier = Modifier,
) {
    if (rows.isEmpty()) return
    val isDark = !DswTheme.colors.isLight
    val density = LocalDensity.current.density
    val fontScale = LocalDensity.current.fontScale
    val screenHeightDp = LocalConfiguration.current.screenHeightDp.toFloat()
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current

    val headerBg = accentColor.copy(alpha = if (isDark) 0.16f else 0.085f)
    val frozenColBg = if (isDark) Color(0xFF141923) else Color(0xFFF8FAFC)
    val frozenHeaderBg = if (isDark) Color(0xFF1B2332) else Color(0xFFEEF2FF)
    val zebraBg = if (isDark) Color.White.copy(alpha = 0.035f) else Color.Black.copy(alpha = 0.022f)
    val rowDivider = if (isDark) Color.White.copy(alpha = 0.09f) else Color.Black.copy(alpha = 0.07f)
    val colDivider = if (isDark) Color.White.copy(alpha = 0.055f) else Color.Black.copy(alpha = 0.05f)
    val headerBottomDivider = accentColor.copy(alpha = if (isDark) 0.28f else 0.18f)

    val headerPaint = remember(density, fontScale) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 13.5f * density * fontScale
            typeface = Typeface.DEFAULT_BOLD
        }
    }
    val bodyPaint = remember(density, fontScale) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 14f * density * fontScale
            typeface = Typeface.DEFAULT
        }
    }

    val colCount = rows.first().size
    val headerRow = rows.first()
    val bodyRows = remember(rows) { rows.drop(1) }
    val inlineMaxBodyHeight = remember(screenHeightDp) {
        MarkdownTableColumnSizing.inlineMaxTableHeight(screenHeightDp).dp
    }

    fun copyCell(rawCell: String) {
        val plain = MarkdownTableFormatting.plainCellCopyText(rawCell)
        if (plain.isEmpty()) return
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText("Table Cell", plain))
        val cellCopied = context.getString(R.string.md_table_copied_cell_toast)
        if (onShowToast != null) onShowToast(cellCopied)
        else Toast.makeText(context, cellCopied, Toast.LENGTH_SHORT).show()
    }

    BoxWithConstraints(modifier = modifier) {
        val containerWidthDp = maxWidth.value.coerceAtLeast(120f)
        val layoutInfo = remember(rows, containerWidthDp, expanded, density, fontScale) {
            val measure: (String, Boolean) -> Float = { text, isHeader ->
                (if (isHeader) headerPaint else bodyPaint).measureText(text) / density
            }
            val prelim = MarkdownTableColumnSizing.computeColumnWidths(
                rows = rows,
                containerWidthDp = containerWidthDp,
                isExpanded = expanded,
                freezeFirstColumn = false,
                measureLineWidth = measure,
            )
            val shouldFreeze = colCount >= 4 && prelim.isHorizontallyScrollable
            val finalMetrics = if (shouldFreeze) {
                MarkdownTableColumnSizing.computeColumnWidths(
                    rows = rows,
                    containerWidthDp = containerWidthDp,
                    isExpanded = expanded,
                    freezeFirstColumn = true,
                    measureLineWidth = measure,
                )
            } else {
                prelim
            }
            finalMetrics to shouldFreeze
        }
        val metrics = layoutInfo.first
        val freezeCol0 = layoutInfo.second
        val colWidths = metrics.widths
        val isHorizontallyScrollable = metrics.isHorizontallyScrollable

        LaunchedEffect(isHorizontallyScrollable) {
            onScrollableDetected?.invoke(isHorizontallyScrollable)
        }

        val hScroll = rememberScrollState()
        val vScroll = rememberScrollState()
        val scrollableStartCol = if (freezeCol0) 1 else 0
        val scrollableWidthDp = remember(colWidths, scrollableStartCol) {
            colWidths.drop(scrollableStartCol).sum().dp
        }
        val showFreezeShadow by remember(freezeCol0, hScroll) {
            derivedStateOf { freezeCol0 && hScroll.value > 0 }
        }

        @Composable
        fun TableCellBox(
            rawCell: String,
            colIdx: Int,
            isHeader: Boolean,
            cellBg: Color = Color.Transparent,
        ) {
            val align = resolvedAlignments.getOrElse(colIdx) { MarkdownTableColumnAlignment.LEADING }
            val boxAlignment = when (align) {
                MarkdownTableColumnAlignment.CENTER -> Alignment.TopCenter
                MarkdownTableColumnAlignment.TRAILING -> Alignment.TopEnd
                else -> Alignment.TopStart
            }
            val textAlign = when (align) {
                MarkdownTableColumnAlignment.CENTER -> TextAlign.Center
                MarkdownTableColumnAlignment.TRAILING -> TextAlign.End
                else -> TextAlign.Start
            }
            val displayText = MarkdownTableFormatting.displayCellText(rawCell)
            val isEmptyDash = displayText == "—" && rawCell.isBlank()
            Box(
                modifier = Modifier
                    .width(colWidths[colIdx].dp)
                    .fillMaxHeight()
                    .background(cellBg)
                    .combinedClickable(
                        onClick = {},
                        onLongClick = { copyCell(rawCell) },
                    )
                    .padding(horizontal = 12.dp, vertical = if (isHeader) 10.dp else 9.dp),
                contentAlignment = boxAlignment,
            ) {
                MathRichText(
                    text = displayText,
                    inkColor = when {
                        isHeader -> bodyInk
                        isEmptyDash -> DswTheme.colors.labelSecondary
                        else -> bodyInk.copy(alpha = 0.94f)
                    },
                    style = TextStyle(
                        fontWeight = if (isHeader) FontWeight.SemiBold else FontWeight.Normal,
                        fontFeatureSettings = "tnum",
                    ),
                    baseFontSizeSp = if (isHeader) 13.5f else 14f,
                    lineHeight = 19.sp,
                    textAlign = textAlign,
                    interpretMarkdown = true,
                    allowUnclosedTrailing = isStreaming,
                    allowSelection = false,
                    compactDisplayMath = true,
                    accentColor = accentColor,
                    onOpenLink = onOpenLink,
                    onShowToast = onShowToast,
                )
            }
        }

        @Composable
        fun FreezeEdgeShadow() {
            Box(
                modifier = Modifier
                    .width(if (showFreezeShadow) 5.dp else 0.7.dp)
                    .fillMaxHeight()
                    .background(
                        if (showFreezeShadow) {
                            Brush.horizontalGradient(
                                colors = listOf(
                                    Color.Black.copy(alpha = if (isDark) 0.32f else 0.12f),
                                    Color.Transparent,
                                ),
                            )
                        } else {
                            Brush.horizontalGradient(colors = listOf(colDivider, colDivider))
                        },
                    ),
            )
        }

        @Composable
        fun TableBodyRow(rowIndex: Int, cols: List<String>) {
            val rowBg = if (rowIndex % 2 == 1) zebraBg else Color.Transparent
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Min)
                    .background(rowBg),
            ) {
                if (freezeCol0) {
                    TableCellBox(
                        rawCell = cols.getOrElse(0) { "" },
                        colIdx = 0,
                        isHeader = false,
                        cellBg = if (rowIndex % 2 == 1) frozenColBg else frozenColBg.copy(alpha = 0.96f),
                    )
                    FreezeEdgeShadow()
                }
                if (isHorizontallyScrollable) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clipToBounds(),
                        contentAlignment = Alignment.TopStart,
                    ) {
                        Row(
                            modifier = Modifier
                                .wrapContentWidth(align = Alignment.Start, unbounded = true)
                                .width(scrollableWidthDp)
                                .fillMaxHeight()
                                .offset { IntOffset(-hScroll.value, 0) },
                        ) {
                            for (cIdx in scrollableStartCol until colCount) {
                                TableCellBox(rawCell = cols.getOrElse(cIdx) { "" }, colIdx = cIdx, isHeader = false)
                                if (cIdx < colCount - 1) {
                                    Box(
                                        modifier = Modifier
                                            .width(0.5.dp)
                                            .fillMaxHeight()
                                            .background(colDivider),
                                    )
                                }
                            }
                        }
                    }
                } else {
                    for (cIdx in scrollableStartCol until colCount) {
                        TableCellBox(rawCell = cols.getOrElse(cIdx) { "" }, colIdx = cIdx, isHeader = false)
                        if (cIdx < colCount - 1) {
                            Box(
                                modifier = Modifier
                                    .width(0.5.dp)
                                    .fillMaxHeight()
                                    .background(colDivider),
                            )
                        }
                    }
                }
            }
            if (rowIndex < bodyRows.lastIndex) {
                HorizontalDivider(thickness = 0.5.dp, color = rowDivider)
            }
        }

        Column(modifier = if (expanded) Modifier.fillMaxSize() else Modifier.fillMaxWidth()) {
            // 1. Sticky Header Row (owns the single horizontalScroll state when scrollable)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Min)
                    .background(headerBg),
            ) {
                if (freezeCol0) {
                    TableCellBox(
                        rawCell = headerRow.getOrElse(0) { "" },
                        colIdx = 0,
                        isHeader = true,
                        cellBg = frozenHeaderBg,
                    )
                    FreezeEdgeShadow()
                }
                if (isHorizontallyScrollable) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .horizontalScroll(hScroll),
                    ) {
                        for (cIdx in scrollableStartCol until colCount) {
                            TableCellBox(rawCell = headerRow.getOrElse(cIdx) { "" }, colIdx = cIdx, isHeader = true)
                            if (cIdx < colCount - 1) {
                                Box(
                                    modifier = Modifier
                                        .width(0.5.dp)
                                        .fillMaxHeight()
                                        .background(colDivider),
                                )
                            }
                        }
                    }
                } else {
                    for (cIdx in scrollableStartCol until colCount) {
                        TableCellBox(rawCell = headerRow.getOrElse(cIdx) { "" }, colIdx = cIdx, isHeader = true)
                        if (cIdx < colCount - 1) {
                            Box(
                                modifier = Modifier
                                    .width(0.5.dp)
                                    .fillMaxHeight()
                                    .background(colDivider),
                            )
                        }
                    }
                }
            }

            if (bodyRows.isNotEmpty()) {
                HorizontalDivider(thickness = 0.9.dp, color = headerBottomDivider)

                val bodyHorizontalDrag = if (isHorizontallyScrollable) {
                    Modifier.scrollable(
                        state = hScroll,
                        orientation = Orientation.Horizontal,
                        reverseDirection = true,
                        flingBehavior = ScrollableDefaults.flingBehavior(),
                    )
                } else {
                    Modifier
                }

                if (expanded || bodyRows.size > 35) {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(if (expanded) Modifier.weight(1f) else Modifier.height(inlineMaxBodyHeight))
                            .then(bodyHorizontalDrag),
                    ) {
                        itemsIndexed(bodyRows, key = { idx, _ -> idx }, contentType = { _, _ -> "table_row" }) { rIdx, row ->
                            TableBodyRow(rIdx, row)
                        }
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = inlineMaxBodyHeight)
                            .then(bodyHorizontalDrag)
                            .verticalScroll(vScroll),
                    ) {
                        bodyRows.forEachIndexed { rIdx, row ->
                            TableBodyRow(rIdx, row)
                        }
                    }
                }
            }
        }
    }
}
