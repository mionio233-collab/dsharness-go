package io.github.hakunm.deepseekharness.ui.markdown

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.hakunm.deepseekharness.markdown.MarkdownBlock
import io.github.hakunm.deepseekharness.markdown.MarkdownBlockParser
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
    workspaceDir: File? = null,
    onOpenLink: ((String) -> Unit)? = null,
    onOpenFile: ((File) -> Unit)? = null,
    onShowToast: ((String) -> Unit)? = null,
) {
    val isDark = !DswTheme.colors.isLight
    val bodyInk = if (isDark) Color.White.copy(alpha = 0.92f) else Color(0xFF1F2937)
    var expandedLongContent by remember(streamKey) { mutableStateOf(false) }

    val isOverLimit = !isStreaming && !expandedLongContent && markdown.length > MAX_COLLAPSED_MARKDOWN_CHARS
    val displaySource = remember(markdown, isOverLimit) {
        if (isOverLimit) markdown.take(MAX_COLLAPSED_MARKDOWN_CHARS) + "\n\n…" else markdown
    }

    val blocks = remember(displaySource, isStreaming, streamKey) {
        MarkdownBlockCache.blocks(displaySource, isStreaming = isStreaming, streamKey = streamKey)
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        blocks.forEachIndexed { idx, block ->
            key("$idx-${block.kindTag}") {
                RichMarkdownBlockItem(
                    block = block,
                    bodyInk = bodyInk,
                    accentColor = accentColor,
                    isStreaming = isStreaming,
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
                        text = "展开完整内容（共 ${markdown.length} 字）",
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
    workspaceDir: File?,
    onOpenLink: ((String) -> Unit)?,
    onOpenFile: ((File) -> Unit)?,
    onShowToast: ((String) -> Unit)?,
) {
    when (block) {
        is MarkdownBlock.Image -> {
            RemoteImagePreviews(
                content = "![${block.alt}](${block.url})",
                workspaceDir = workspaceDir,
            )
        }
        is MarkdownBlock.MathBlock -> {
            MathDisplayBlock(
                latex = block.latex,
                inkColor = bodyInk,
                fontSizeSp = 18.5f,
                compact = false,
                onCopied = onShowToast,
                modifier = Modifier.padding(vertical = 2.dp),
            )
        }
        is MarkdownBlock.Heading -> {
            val sizeSp = when (block.level) {
                1 -> 20f
                2 -> 18f
                else -> 16f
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
                allowSelection = !isStreaming,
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
                    baseFontSizeSp = 15.5f,
                    lineHeight = 22.sp,
                    interpretMarkdown = true,
                    allowUnclosedTrailing = isStreaming,
                    allowSelection = !isStreaming,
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
                    baseFontSizeSp = 16.5f,
                    lineHeight = 25.sp,
                    interpretMarkdown = true,
                    allowUnclosedTrailing = isStreaming,
                    allowSelection = !isStreaming,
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
                        fontSize = 16.sp,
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
                    baseFontSizeSp = 16.5f,
                    lineHeight = 25.sp,
                    interpretMarkdown = true,
                    allowUnclosedTrailing = isStreaming,
                    allowSelection = !isStreaming,
                    accentColor = accentColor,
                    onOpenLink = onOpenLink,
                    onShowToast = onShowToast,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        is MarkdownBlock.Code -> {
            CodeBlockCard(language = block.language, code = block.code, onShowToast = onShowToast)
        }
        is MarkdownBlock.Table -> {
            MarkdownTableCard(
                rows = block.rows,
                accentColor = accentColor,
                bodyInk = bodyInk,
                isStreaming = isStreaming,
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
                baseFontSizeSp = 16.5f,
                lineHeight = 25.sp,
                interpretMarkdown = true,
                allowUnclosedTrailing = isStreaming,
                allowSelection = !isStreaming,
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
            Row(
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        cm?.setPrimaryClip(ClipData.newPlainText("Code", code))
                        copied = true
                        onShowToast?.invoke("已复制代码")
                    }
                    .padding(horizontal = 6.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(
                    imageVector = if (copied) Icons.Outlined.Check else Icons.Outlined.ContentCopy,
                    contentDescription = "复制代码",
                    tint = if (copied) Color(0xFF4ADE80) else Color(0xFFCBD5E1),
                    modifier = Modifier.size(13.dp),
                )
                Text(
                    text = if (copied) "已复制" else "复制",
                    color = if (copied) Color(0xFF4ADE80) else Color(0xFFCBD5E1),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }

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

private fun isNumericTableCell(raw: String): Boolean {
    val stripped = raw.replace("**", "").replace("`", "").trim()
    if (stripped.isEmpty() || stripped.length > 24) return false
    if (stripped.contains('$') && !stripped.startsWith('$')) return false
    var hasDigit = false
    for (ch in stripped) {
        when {
            ch.isDigit() -> hasDigit = true
            ch in "+-.,:%¥$€£~–—() /msKBMBGBHz次秒行" -> continue
            else -> return false
        }
    }
    return hasDigit
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MarkdownTableCard(
    rows: List<List<String>>,
    accentColor: Color,
    bodyInk: Color,
    isStreaming: Boolean,
    onOpenLink: ((String) -> Unit)?,
    onShowToast: ((String) -> Unit)?,
) {
    val context = LocalContext.current
    val isDark = !DswTheme.colors.isLight
    var copied by remember { mutableStateOf(false) }
    var showFullscreen by remember { mutableStateOf(false) }

    LaunchedEffect(copied) {
        if (copied) {
            delay(1500)
            copied = false
        }
    }

    val colCount = remember(rows) { maxOf(1, rows.maxOfOrNull { it.size } ?: 1) }
    val normalized = remember(rows, colCount) {
        rows.map { row ->
            if (row.size >= colCount) row.take(colCount)
            else row + List(colCount - row.size) { "" }
        }
    }
    val dataRowCount = maxOf(0, normalized.size - 1)

    val numericColumns = remember(normalized, colCount) {
        if (normalized.size <= 1) BooleanArray(colCount)
        else BooleanArray(colCount) { c ->
            val samples = normalized.drop(1).map { it[c].trim() }.filter { it.isNotEmpty() }
            samples.isNotEmpty() && (samples.count(::isNumericTableCell).toDouble() / samples.size) >= 0.72
        }
    }

    val markdownClipboard = remember(normalized, colCount) {
        val header = normalized.firstOrNull() ?: return@remember ""
        val sep = List(colCount) { "---" }
        (listOf(header, sep) + normalized.drop(1)).joinToString("\n") { row ->
            "| " + row.joinToString(" | ") { it.replace("|", "\\|") } + " |"
        }
    }

    val cardFill = if (isDark) Color.White.copy(alpha = 0.055f) else Color.White.copy(alpha = 0.80f)
    val borderColor = if (isDark) Color.White.copy(alpha = 0.12f) else Color.Black.copy(alpha = 0.085f)
    val toolbarBg = if (isDark) Color.White.copy(alpha = 0.045f) else accentColor.copy(alpha = 0.055f)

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
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = Icons.Outlined.TableChart,
                contentDescription = null,
                tint = accentColor,
                modifier = Modifier.size(14.dp),
            )
            Text(
                text = if (dataRowCount > 0) "表格 · $dataRowCount 行 × $colCount 列" else "表格 · $colCount 列",
                style = MaterialTheme.typography.labelSmall.copy(
                    fontWeight = FontWeight.SemiBold,
                    fontFeatureSettings = "tnum",
                ),
                color = DswTheme.colors.labelSecondary,
                modifier = Modifier.weight(1f),
            )
            Row(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(if (isDark) Color.White.copy(alpha = 0.07f) else Color.Black.copy(alpha = 0.045f))
                    .clickable {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        cm?.setPrimaryClip(ClipData.newPlainText("Markdown Table", markdownClipboard))
                        copied = true
                        if (onShowToast != null) onShowToast("已复制 Markdown 表格")
                        else Toast.makeText(context, "已复制 Markdown 表格", Toast.LENGTH_SHORT).show()
                    }
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(
                    imageVector = if (copied) Icons.Outlined.Check else Icons.Outlined.ContentCopy,
                    contentDescription = "复制表格",
                    tint = if (copied) Color(0xFF22C55E) else DswTheme.colors.labelSecondary,
                    modifier = Modifier.size(12.dp),
                )
                Text(
                    text = if (copied) "已复制" else "复制",
                    color = if (copied) Color(0xFF22C55E) else DswTheme.colors.labelSecondary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            if (colCount >= 3 || dataRowCount >= 5) {
                Box(
                    modifier = Modifier
                        .size(26.dp, 24.dp)
                        .clip(CircleShape)
                        .background(if (isDark) Color.White.copy(alpha = 0.07f) else Color.Black.copy(alpha = 0.045f))
                        .clickable { showFullscreen = true },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.OpenInFull,
                        contentDescription = "全屏查看表格",
                        tint = DswTheme.colors.labelSecondary,
                        modifier = Modifier.size(12.dp),
                    )
                }
            }
        }

        HorizontalDivider(thickness = 0.6.dp, color = borderColor)

        androidx.compose.foundation.layout.BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val containerWidth = maxWidth
            Box(modifier = Modifier.horizontalScroll(rememberScrollState())) {
                AlignedTableGrid(
                    rows = normalized,
                    colCount = colCount,
                    numericColumns = numericColumns,
                    accentColor = accentColor,
                    bodyInk = bodyInk,
                    isStreaming = isStreaming,
                    expanded = false,
                    minStretchWidth = containerWidth,
                    onOpenLink = onOpenLink,
                    onShowToast = onShowToast,
                )
            }
        }
    }

    if (showFullscreen) {
        Dialog(
            onDismissRequest = { showFullscreen = false },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Scaffold(
                topBar = {
                    TopAppBar(
                        title = { Text("表格详情（$dataRowCount 行 × $colCount 列）", fontSize = 16.sp) },
                        navigationIcon = {
                            IconButton(onClick = { showFullscreen = false }) {
                                Icon(Icons.Outlined.Close, contentDescription = "关闭")
                            }
                        },
                        actions = {
                            TextButton(onClick = {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                cm?.setPrimaryClip(ClipData.newPlainText("Markdown Table", markdownClipboard))
                                onShowToast?.invoke("已复制 Markdown 表格")
                            }) {
                                Text("复制")
                            }
                        },
                    )
                },
            ) { pad ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(pad)
                        .verticalScroll(rememberScrollState())
                        .horizontalScroll(rememberScrollState())
                        .padding(16.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(16.dp))
                            .background(cardFill)
                            .border(0.7.dp, borderColor, RoundedCornerShape(16.dp)),
                    ) {
                        AlignedTableGrid(
                            rows = normalized,
                            colCount = colCount,
                            numericColumns = numericColumns,
                            accentColor = accentColor,
                            bodyInk = bodyInk,
                            isStreaming = isStreaming,
                            expanded = true,
                            onOpenLink = onOpenLink,
                            onShowToast = onShowToast,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AlignedTableGrid(
    rows: List<List<String>>,
    colCount: Int,
    numericColumns: BooleanArray,
    accentColor: Color,
    bodyInk: Color,
    isStreaming: Boolean,
    expanded: Boolean,
    minStretchWidth: androidx.compose.ui.unit.Dp = 0.dp,
    onOpenLink: ((String) -> Unit)?,
    onShowToast: ((String) -> Unit)?,
) {
    val isDark = !DswTheme.colors.isLight
    val headerBg = accentColor.copy(alpha = if (isDark) 0.16f else 0.085f)
    val zebraBg = if (isDark) Color.White.copy(alpha = 0.035f) else Color.Black.copy(alpha = 0.022f)
    val rowDivider = if (isDark) Color.White.copy(alpha = 0.09f) else Color.Black.copy(alpha = 0.07f)
    val colDivider = if (isDark) Color.White.copy(alpha = 0.05f) else Color.Black.copy(alpha = 0.045f)

    val colWidths = remember(rows, colCount, expanded, minStretchWidth) {
        val raw = List(colCount) { cIdx ->
            val maxVisualChars = rows.maxOfOrNull { row ->
                val cleaned = row[cIdx].replace("**", "").replace("`", "")
                cleaned.sumOf { ch -> if (ch.code < 128) 1 else 2 }
            } ?: 6
            if (expanded) {
                (maxVisualChars * 8f + 28f).coerceIn(82f, 320f).dp
            } else {
                val cap = when {
                    colCount <= 2 -> 240f
                    colCount == 3 -> 195f
                    else -> 175f
                }
                (maxVisualChars * 7.2f + 26f).coerceIn(70f, cap).dp
            }
        }
        // Exact iOS ViewThatFits parity: stretch compact 2-3 column tables cleanly to fill 100% card width
        if (!expanded && colCount in 1..3 && minStretchWidth > 0.dp) {
            val total = raw.fold(0.dp) { acc, w -> acc + w }
            if (total > 0.dp && total < minStretchWidth) {
                val ratio = minStretchWidth.value / total.value
                raw.map { (it.value * ratio).dp }
            } else raw
        } else raw
    }

    Column {
        rows.forEachIndexed { rIdx, cols ->
            val isHeader = rIdx == 0
            val rowBg = when {
                isHeader -> headerBg
                rIdx % 2 == 0 -> zebraBg
                else -> Color.Transparent
            }
            Row(
                modifier = Modifier
                    .height(IntrinsicSize.Min)
                    .background(rowBg),
            ) {
                cols.forEachIndexed { cIdx, cell ->
                    val isNumeric = numericColumns[cIdx]
                    Box(
                        modifier = Modifier
                            .width(colWidths[cIdx])
                            .fillMaxHeight()
                            .padding(horizontal = 12.dp, vertical = if (isHeader) 10.dp else 9.dp),
                        contentAlignment = if (isNumeric) Alignment.TopEnd else Alignment.TopStart,
                    ) {
                        MathRichText(
                            text = cell.ifEmpty { "—" },
                            inkColor = if (isHeader) bodyInk else if (cell.isEmpty()) DswTheme.colors.labelSecondary else bodyInk.copy(alpha = 0.94f),
                            style = TextStyle(
                                fontWeight = if (isHeader) FontWeight.SemiBold else FontWeight.Normal,
                                fontFeatureSettings = "tnum",
                            ),
                            baseFontSizeSp = if (isHeader) 13.5f else 14f,
                            lineHeight = 19.sp,
                            textAlign = if (isNumeric) TextAlign.End else TextAlign.Start,
                            interpretMarkdown = true,
                            allowUnclosedTrailing = isStreaming,
                            allowSelection = expanded,
                            compactDisplayMath = true,
                            accentColor = accentColor,
                            onOpenLink = onOpenLink,
                            onShowToast = onShowToast,
                        )
                    }
                    if (cIdx < cols.lastIndex) {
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
                    color = if (isHeader) accentColor.copy(alpha = if (isDark) 0.28f else 0.18f) else rowDivider,
                )
            }
        }
    }
}
