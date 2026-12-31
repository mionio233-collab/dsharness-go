package io.github.hakunm.deepseekharness.ui.viewer

import android.annotation.SuppressLint
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Slideshow
import androidx.compose.material.icons.outlined.TableChart
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import io.github.hakunm.deepseekharness.local.OfficeDocumentGenerator
import io.github.hakunm.deepseekharness.local.OfficeDocumentParser
import io.github.hakunm.deepseekharness.local.OfficeDocumentType
import io.github.hakunm.deepseekharness.local.OfficeWordBlock
import io.github.hakunm.deepseekharness.local.ParsedOfficeDocument
import io.github.hakunm.deepseekharness.ui.theme.DswTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Rich built-in Android viewer for Microsoft Office documents:
 * - Word (`.docx`, `.doc`, HTML-based `.doc`, `.rtf`): offline styled HTML WebView or structured Compose document cards with tables
 * - PowerPoint (`.pptx`, `.ppt`): interactive 16:9 HorizontalPager slide deck with bottom thumbnail jumper & speaker notes
 * - Excel (`.xlsx`, `.xls`): multi-sheet selector tabs, column letter ruler (A, B, C…), row numbers, and 2D scrollable grid
 */
@Composable
internal fun InAppOfficeDocumentViewerView(
    file: File,
    onMetaLoaded: (subtitle: String, plainText: String) -> Unit,
    onOpenExternal: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var doc by remember(file.path) { mutableStateOf<ParsedOfficeDocument?>(null) }
    var loadError by remember(file.path) { mutableStateOf<String?>(null) }

    LaunchedEffect(file.path, file.lastModified()) {
        doc = null
        loadError = null
        val res = withContext(Dispatchers.IO) {
            runCatching { OfficeDocumentParser.parse(file) }
        }
        res.onSuccess { parsed ->
            doc = parsed
            val size = formatViewerFileSize(file.length())
            val detail = when (parsed.type) {
                OfficeDocumentType.WORD -> parsed.formatBadge
                OfficeDocumentType.PRESENTATION -> "${parsed.formatBadge} · ${parsed.slides.size} 页"
                OfficeDocumentType.SPREADSHEET -> {
                    val s = parsed.sheets.firstOrNull()
                    if (s != null) "${parsed.formatBadge} · ${parsed.sheets.size} 表 · ${s.rows.size} 行"
                    else parsed.formatBadge
                }
            }
            val subtitle = if (size.isNotBlank()) "$detail · $size" else detail
            onMetaLoaded(subtitle, parsed.plainText)
        }.onFailure { err ->
            loadError = err.message ?: ""
        }
    }

    when {
        loadError != null -> {
            Box(modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        loadError!!.ifBlank { androidx.compose.ui.res.stringResource(io.github.hakunm.deepseekharness.R.string.office_parse_error) },
                        color = DswTheme.colors.labelSecondary,
                        fontSize = 13.sp,
                        textAlign = TextAlign.Center,
                    )
                    Surface(
                        onClick = onOpenExternal,
                        shape = CircleShape,
                        color = DswTheme.colors.accentSoft,
                    ) {
                        Row(
                            Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(Icons.AutoMirrored.Outlined.OpenInNew, null, Modifier.size(15.dp), tint = DswTheme.colors.accent)
                            Text(
                                androidx.compose.ui.res.stringResource(io.github.hakunm.deepseekharness.R.string.office_open_external),
                                color = DswTheme.colors.accent,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }
        }
        doc == null -> {
            Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 2.5.dp, color = DswTheme.colors.accent)
                    Text(
                        androidx.compose.ui.res.stringResource(io.github.hakunm.deepseekharness.R.string.office_loading),
                        color = DswTheme.colors.labelSecondary,
                        fontSize = 13.sp,
                    )
                }
            }
        }
        else -> {
            val loaded = doc!!
            when (loaded.type) {
                OfficeDocumentType.WORD -> InAppWordContentView(loaded, file, modifier)
                OfficeDocumentType.PRESENTATION -> InAppPptContentView(loaded, modifier)
                OfficeDocumentType.SPREADSHEET -> InAppSheetContentView(loaded, modifier)
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun InAppWordContentView(
    doc: ParsedOfficeDocument,
    file: File,
    modifier: Modifier = Modifier,
) {
    // HTML-backed Word `.doc` (like `会话记录.doc`) renders faithfully in offline WebView with viewport polish!
    val html = doc.htmlSource
    if (!html.isNullOrBlank()) {
        val isLight = DswTheme.colors.isLight
        val wrappedHtml = remember(html, isLight) {
            val bg = if (isLight) "#FFFFFF" else "#111827"
            val fg = if (isLight) "#1F2937" else "#F1F5F9"
            val tblBorder = if (isLight) "#CBD5E1" else "#334155"
            val injectCss = """
                <meta name="viewport" content="width=device-width,initial-scale=1.0,maximum-scale=4.0">
                <style>
                  html,body{background:$bg !important;color:$fg !important;font-family:-apple-system,BlinkMacSystemFont,'Noto Sans CJK SC','PingFang SC',sans-serif;line-height:1.68;padding:16px 18px 40px;margin:0;word-break:break-word;font-size:15px;}
                  img{max-width:100%;height:auto;}
                  table{border-collapse:collapse;max-width:100%;display:block;overflow-x:auto;}
                  th,td{border:1px solid $tblBorder;padding:6px 10px;}
                  pre,code{white-space:pre-wrap;word-break:break-word;}
                </style>
            """.trimIndent()
            if (html.contains("</head>", ignoreCase = true)) {
                html.replace(Regex("</head>", RegexOption.IGNORE_CASE), "$injectCss</head>")
            } else {
                "<!doctype html><html><head>$injectCss</head><body>$html</body></html>"
            }
        }
        val baseUrl = remember(file.parentFile?.path) {
            file.parentFile?.toURI()?.toString() ?: "file:///"
        }
        AndroidView(
            factory = { ctx ->
                WebView(ctx).apply {
                    settings.javaScriptEnabled = false
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    settings.builtInZoomControls = true
                    settings.displayZoomControls = false
                    settings.useWideViewPort = false
                    settings.loadWithOverviewMode = true
                    settings.cacheMode = WebSettings.LOAD_NO_CACHE
                    webViewClient = object : android.webkit.WebViewClient() {
                        override fun shouldOverrideUrlLoading(
                            view: WebView?,
                            request: android.webkit.WebResourceRequest?,
                        ): Boolean = true
                    }
                    setBackgroundColor(if (isLight) android.graphics.Color.WHITE else android.graphics.Color.parseColor("#111827"))
                }
            },
            update = { web ->
                web.loadDataWithBaseURL(baseUrl, wrappedHtml, "text/html", "UTF-8", null)
            },
            modifier = modifier.fillMaxSize(),
        )
        return
    }

    val isLight = DswTheme.colors.isLight
    val paperBg = if (isLight) Color.White.copy(alpha = 0.94f) else Color(0xFF151C2B)
    val paperBorder = if (isLight) Color(0xFFCBD5E1).copy(alpha = 0.65f) else Color.White.copy(alpha = 0.12f)
    val accent = DswTheme.colors.accent

    SelectionContainer {
        LazyColumn(
            modifier = modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item("paper-card") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp))
                        .background(paperBg)
                        .border(0.75.dp, paperBorder, RoundedCornerShape(20.dp))
                        .padding(horizontal = 18.dp, vertical = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(Icons.Outlined.Description, null, Modifier.size(18.dp), tint = Color(0xFF2563EB))
                        Text(doc.formatBadge, color = DswTheme.colors.labelSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                    HorizontalDivider(color = paperBorder, thickness = 0.6.dp)

                    if (doc.wordBlocks.isEmpty()) {
                        Text(
                            "该文档暂未提取到可显示的文本内容，可点击右上角「用外部应用打开」。",
                            color = DswTheme.colors.labelSecondary,
                            fontSize = 13.sp,
                        )
                    } else {
                        doc.wordBlocks.forEach { block ->
                            when (block) {
                                is OfficeWordBlock.Heading -> {
                                    Text(
                                        text = block.text,
                                        color = when {
                                            block.level <= 1 -> DswTheme.colors.labelPrimary
                                            block.level == 2 -> accent
                                            else -> DswTheme.colors.labelPrimary.copy(alpha = 0.9f)
                                        },
                                        fontSize = when {
                                            block.level <= 1 -> 19.sp
                                            block.level == 2 -> 16.sp
                                            else -> 14.5.sp
                                        },
                                        fontWeight = FontWeight.Bold,
                                        lineHeight = 25.sp,
                                        modifier = Modifier.padding(top = if (block.level <= 1) 6.dp else 3.dp),
                                    )
                                }
                                is OfficeWordBlock.Paragraph -> {
                                    Text(
                                        text = block.text,
                                        color = DswTheme.colors.labelPrimary.copy(alpha = 0.92f),
                                        fontSize = 14.sp,
                                        lineHeight = 22.sp,
                                    )
                                }
                                is OfficeWordBlock.Bullet -> {
                                    Row(
                                        modifier = Modifier.padding(start = 6.dp),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.Top,
                                    ) {
                                        Text("•", color = accent, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                                        Text(
                                            text = block.text,
                                            color = DswTheme.colors.labelPrimary.copy(alpha = 0.92f),
                                            fontSize = 14.sp,
                                            lineHeight = 22.sp,
                                            modifier = Modifier.weight(1f),
                                        )
                                    }
                                }
                                is OfficeWordBlock.Table -> {
                                    OfficeCompactTableGrid(block.rows, compact = true)
                                }
                                OfficeWordBlock.Divider -> {
                                    HorizontalDivider(color = paperBorder, thickness = 0.75.dp, modifier = Modifier.padding(vertical = 4.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun InAppPptContentView(
    doc: ParsedOfficeDocument,
    modifier: Modifier = Modifier,
) {
    val slides = doc.slides
    if (slides.isEmpty()) {
        Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("演示文稿暂无可显示的幻灯片", color = DswTheme.colors.labelSecondary, fontSize = 14.sp)
        }
        return
    }
    val pagerState = rememberPagerState(initialPage = 0, pageCount = { slides.size })
    val scope = rememberCoroutineScope()
    val accent = DswTheme.colors.accent
    val isLight = DswTheme.colors.isLight

    Column(modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Outlined.Slideshow, null, Modifier.size(18.dp), tint = Color(0xFFF97316))
                Text(doc.formatBadge, color = DswTheme.colors.labelSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
            Surface(shape = CircleShape, color = DswTheme.colors.accentSoft) {
                Text(
                    "第 ${pagerState.currentPage + 1} / ${slides.size} 页",
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                    color = accent,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }

        HorizontalPager(
            state = pagerState,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 16.dp),
            pageSpacing = 12.dp,
        ) { idx ->
            val slide = slides[idx]
            val isCover = idx == 0
            val cardBg = when {
                isCover -> Color(0xFF0F172A)
                isLight -> Color.White
                else -> Color(0xFF162033)
            }
            val titleColor = if (isCover) Color.White else DswTheme.colors.labelPrimary
            val bodyColor = if (isCover) Color.White.copy(alpha = 0.88f) else DswTheme.colors.labelPrimary.copy(alpha = 0.90f)
            val borderCol = if (isLight && !isCover) Color(0xFFCBD5E1) else Color.White.copy(alpha = 0.14f)

            SelectionContainer {
                Column(
                    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 240.dp)
                            .clip(RoundedCornerShape(22.dp))
                            .background(cardBg)
                            .border(0.85.dp, borderCol, RoundedCornerShape(22.dp))
                            .padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(4.dp)
                                .clip(CircleShape)
                                .background(if (isCover) Color(0xFF38BDF8) else Color(0xFF2563EB)),
                        )
                        Text(
                            text = slide.title,
                            color = titleColor,
                            fontSize = if (isCover) 22.sp else 18.sp,
                            fontWeight = FontWeight.Bold,
                            lineHeight = if (isCover) 30.sp else 25.sp,
                        )
                        if (slide.bullets.isNotEmpty()) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                slide.bullets.forEach { b ->
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
                                        Box(
                                            modifier = Modifier
                                                .padding(top = 8.dp)
                                                .size(6.dp)
                                                .clip(CircleShape)
                                                .background(if (isCover) Color(0xFF38BDF8) else accent),
                                        )
                                        Text(
                                            text = b.removePrefix("• "),
                                            color = bodyColor,
                                            fontSize = 14.sp,
                                            lineHeight = 21.sp,
                                            modifier = Modifier.weight(1f),
                                        )
                                    }
                                }
                            }
                        }
                        slide.tables.forEach { tbl ->
                            OfficeCompactTableGrid(tbl, compact = true)
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "${idx + 1} / ${slides.size}",
                            color = if (isCover) Color.White.copy(alpha = 0.55f) else DswTheme.colors.labelSecondary,
                            fontSize = 11.sp,
                            modifier = Modifier.align(Alignment.End),
                        )
                    }

                    if (!slide.notes.isNullOrBlank()) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(if (isLight) Color.White.copy(alpha = 0.85f) else Color.White.copy(alpha = 0.06f))
                                .border(0.65.dp, borderCol, RoundedCornerShape(16.dp))
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text("演讲者备注", color = accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            Text(slide.notes, color = DswTheme.colors.labelSecondary, fontSize = 13.sp, lineHeight = 19.sp)
                        }
                    }
                }
            }
        }

        if (slides.size > 1) {
            LazyRow(
                modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                itemsIndexed(slides) { idx, s ->
                    val active = idx == pagerState.currentPage
                    Column(
                        modifier = Modifier
                            .width(104.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (active) accent else if (isLight) Color.White.copy(alpha = 0.8f) else Color.White.copy(alpha = 0.08f))
                            .clickable { scope.launch { pagerState.animateScrollToPage(idx) } }
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            "P${idx + 1}",
                            color = if (active) Color.White else accent,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            s.title,
                            color = if (active) Color.White.copy(alpha = 0.92f) else DswTheme.colors.labelSecondary,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun InAppSheetContentView(
    doc: ParsedOfficeDocument,
    modifier: Modifier = Modifier,
) {
    val sheets = doc.sheets
    if (sheets.isEmpty()) {
        Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("表格暂无数据", color = DswTheme.colors.labelSecondary, fontSize = 14.sp)
        }
        return
    }
    var selectedSheet by remember(doc) { mutableIntStateOf(0) }
    val safeIdx = selectedSheet.coerceIn(0, sheets.lastIndex)
    val sheet = sheets[safeIdx]
    val accent = DswTheme.colors.accent
    val isLight = DswTheme.colors.isLight

    Column(modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(Icons.Outlined.TableChart, null, Modifier.size(18.dp), tint = Color(0xFF16A34A))
            LazyRow(
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                itemsIndexed(sheets) { idx, s ->
                    val active = idx == safeIdx
                    Surface(
                        onClick = { selectedSheet = idx },
                        shape = CircleShape,
                        color = if (active) accent else if (isLight) Color.White.copy(alpha = 0.85f) else Color.White.copy(alpha = 0.08f),
                    ) {
                        Text(
                            s.name,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            color = if (active) Color.White else DswTheme.colors.labelPrimary,
                            fontSize = 12.sp,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                        )
                    }
                }
            }
            Text(
                "${sheet.rows.size} 行 × ${sheet.columnCount} 列",
                color = DswTheme.colors.labelSecondary,
                fontSize = 11.5.sp,
            )
        }

        Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp)) {
            OfficeCompactTableGrid(sheet.rows, compact = false)
        }
    }
}

@Composable
private fun OfficeCompactTableGrid(
    rows: List<List<String>>,
    compact: Boolean,
) {
    if (rows.isEmpty()) return
    val isLight = DswTheme.colors.isLight
    val colCount = (rows.maxOfOrNull { it.size } ?: 1).coerceAtLeast(1)
    val colWidths = remember(rows, compact, colCount) {
        val metrics = io.github.hakunm.deepseekharness.markdown.MarkdownTableColumnSizing.computeColumnWidths(
            rows = rows,
            containerWidthDp = if (compact) 320f else 400f,
            isExpanded = !compact,
            freezeFirstColumn = false,
            measureLineWidth = { line, isHeader -> line.length * (if (isHeader) 8.2f else 7.6f) },
        )
        List(colCount) { idx -> metrics.widths.getOrElse(idx) { if (compact) 104f else 124f }.coerceIn(72f, 240f).dp }
    }
    val gridBorder = if (isLight) Color(0xFFCBD5E1) else Color.White.copy(alpha = 0.14f)
    val headerBg = Color(0xFF1D4ED8)
    val zebraBg = if (isLight) Color(0xFFF8FAFC) else Color.White.copy(alpha = 0.045f)
    val evenBg = if (isLight) Color.White else Color.White.copy(alpha = 0.015f)
    val rulerBg = if (isLight) Color(0xFFE2E8F0).copy(alpha = 0.7f) else Color.White.copy(alpha = 0.08f)

    val hScroll = rememberScrollState()
    @Composable
    fun OfficeRowItem(rIdx: Int, row: List<String>) {
        val isHeader = rIdx == 0
        val rowBg = when {
            isHeader -> headerBg
            rIdx % 2 == 0 -> zebraBg
            else -> evenBg
        }
        Row(
            modifier = Modifier.background(rowBg),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (!compact) {
                Text(
                    "${rIdx + 1}",
                    color = if (isHeader) Color.White.copy(alpha = 0.85f) else DswTheme.colors.labelSecondary,
                    fontSize = 11.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.width(38.dp).padding(vertical = 8.dp),
                )
            }
            for (c in 0 until colCount) {
                val cell = row.getOrElse(c) { "" }
                Text(
                    text = cell,
                    color = if (isHeader) Color.White else DswTheme.colors.labelPrimary,
                    fontSize = 12.5.sp,
                    fontWeight = if (isHeader) FontWeight.Bold else FontWeight.Normal,
                    lineHeight = 17.sp,
                    modifier = Modifier
                        .width(colWidths[c])
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                )
            }
        }
        if (rIdx < rows.lastIndex) {
            HorizontalDivider(color = gridBorder, thickness = 0.5.dp)
        }
    }

    val tableHeader: @Composable () -> Unit = {
        if (!compact) {
            Row(Modifier.background(rulerBg)) {
                Text(
                    "#",
                    color = DswTheme.colors.labelSecondary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.width(38.dp).padding(vertical = 6.dp),
                )
                for (c in 0 until colCount) {
                    Text(
                        OfficeDocumentGenerator.excelColumnLetter(c),
                        color = DswTheme.colors.labelSecondary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.width(colWidths[c]).padding(vertical = 6.dp),
                    )
                }
            }
            HorizontalDivider(color = gridBorder, thickness = 0.5.dp)
        }
    }

    if (compact) {
        SelectionContainer {
            Column(
                modifier = Modifier
                    .horizontalScroll(hScroll)
                    .clip(RoundedCornerShape(12.dp))
                    .border(0.75.dp, gridBorder, RoundedCornerShape(12.dp)),
            ) {
                rows.forEachIndexed { rIdx, row -> OfficeRowItem(rIdx, row) }
            }
        }
    } else {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .horizontalScroll(hScroll)
                .clip(RoundedCornerShape(12.dp))
                .border(0.75.dp, gridBorder, RoundedCornerShape(12.dp)),
        ) {
            tableHeader()
            androidx.compose.foundation.lazy.LazyColumn(modifier = Modifier.weight(1f)) {
                items(rows.size, key = { it }, contentType = { if (it == 0) "office_header" else "office_row" }) { rIdx ->
                    SelectionContainer {
                        OfficeRowItem(rIdx, rows[rIdx])
                    }
                }
            }
        }
    }
}
