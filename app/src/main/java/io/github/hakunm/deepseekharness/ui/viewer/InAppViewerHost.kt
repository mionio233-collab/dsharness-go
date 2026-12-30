package io.github.hakunm.deepseekharness.ui.viewer

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.provider.MediaStore
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.automirrored.outlined.WrapText
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Preview
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import io.github.hakunm.deepseekharness.local.deliveryMime
import io.github.hakunm.deepseekharness.ui.LocalFileOpener
import io.github.hakunm.deepseekharness.ui.theme.DswTheme
import java.io.File
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Target opened inside DSHarness Go's built-in viewer suite (browser, image viewer,
 * video/audio player, PDF reader, markdown/table/code/archive inspector).
 */
@Immutable
sealed interface InAppViewerTarget {
    val displayTitle: String

    data class LocalFile(
        val file: File,
        override val displayTitle: String = file.name,
        val mimeType: String = "",
        val workspaceRoot: File? = null,
    ) : InAppViewerTarget

    data class WebUrl(
        val url: String,
        override val displayTitle: String = url,
    ) : InAppViewerTarget

    data class BrowserHome(
        val initialUrl: String = "",
        override val displayTitle: String = "内置浏览器",
    ) : InAppViewerTarget

    data class MemoryBitmap(
        val bitmap: Bitmap,
        override val displayTitle: String = "图片预览",
    ) : InAppViewerTarget
}

enum class InAppViewerKind(val badgeLabel: String) {
    WEB_BROWSER("内置浏览器"),
    SVG("SVG 矢量图"),
    IMAGE("看图工具"),
    VIDEO("视频播放器"),
    AUDIO("音频播放器"),
    PDF("PDF 阅读器"),
    MARKDOWN("Markdown 文档"),
    TABLE("表格预览"),
    OFFICE_WORD("Word 文档"),
    OFFICE_PPT("PPT 演示文稿"),
    OFFICE_SHEET("电子表格"),
    ARCHIVE("压缩包预览"),
    CODE_TEXT("代码 / 文本"),
    UNSUPPORTED("文件预览"),
}

private val IMAGE_EXTS = setOf("png", "jpg", "jpeg", "webp", "gif", "bmp", "heic", "heif", "ico")
private val VIDEO_EXTS = setOf("mp4", "webm", "mov", "mkv", "m4v", "3gp", "avi")
private val AUDIO_EXTS = setOf("mp3", "wav", "m4a", "aac", "ogg", "flac", "opus", "amr")
private val TABLE_EXTS = setOf("csv", "tsv")
private val WORD_EXTS = setOf("doc", "docx", "rtf", "odt", "wps")
private val PPT_EXTS = setOf("ppt", "pptx", "odp", "dps")
private val SHEET_EXTS = setOf("xls", "xlsx", "ods", "et")
private val ARCHIVE_EXTS = setOf("zip", "jar", "apk", "epub", "whl")
private val TEXT_CODE_EXTS = setOf(
    "txt", "log", "json", "jsonl", "xml", "yaml", "yml", "toml", "ini", "cfg", "conf", "properties",
    "kt", "kts", "java", "py", "js", "mjs", "cjs", "ts", "tsx", "jsx", "css", "scss", "less",
    "sh", "bash", "zsh", "fish", "bat", "ps1", "sql", "go", "rs", "c", "cc", "cpp", "h", "hpp",
    "swift", "dart", "rb", "php", "lua", "r", "gradle", "cmake", "dockerfile", "makefile",
    "gitignore", "env", "diff", "patch", "tex", "rst", "adoc", "proto", "graphql",
)

internal fun detectViewerKind(target: InAppViewerTarget): InAppViewerKind = when (target) {
    is InAppViewerTarget.WebUrl, is InAppViewerTarget.BrowserHome -> InAppViewerKind.WEB_BROWSER
    is InAppViewerTarget.MemoryBitmap -> InAppViewerKind.IMAGE
    is InAppViewerTarget.LocalFile -> {
        val ext = target.file.extension.lowercase(Locale.ROOT)
        val mime = target.mimeType.ifBlank { deliveryMime(target.file) }.lowercase(Locale.ROOT)
        when {
            ext in setOf("html", "htm") || mime == "text/html" -> InAppViewerKind.WEB_BROWSER
            ext == "svg" || mime == "image/svg+xml" -> InAppViewerKind.SVG
            ext in IMAGE_EXTS || mime.startsWith("image/") -> InAppViewerKind.IMAGE
            ext in VIDEO_EXTS || mime.startsWith("video/") -> InAppViewerKind.VIDEO
            ext in AUDIO_EXTS || mime.startsWith("audio/") -> InAppViewerKind.AUDIO
            ext == "pdf" || mime == "application/pdf" -> InAppViewerKind.PDF
            ext in setOf("md", "markdown") || mime == "text/markdown" -> InAppViewerKind.MARKDOWN
            ext in TABLE_EXTS || mime in setOf("text/csv", "text/tab-separated-values") -> InAppViewerKind.TABLE
            ext in WORD_EXTS || mime.contains("msword") || mime.contains("wordprocessingml") || mime == "application/rtf" -> InAppViewerKind.OFFICE_WORD
            ext in PPT_EXTS || mime.contains("ms-powerpoint") || mime.contains("presentationml") -> InAppViewerKind.OFFICE_PPT
            ext in SHEET_EXTS || mime.contains("ms-excel") || mime.contains("spreadsheetml") -> InAppViewerKind.OFFICE_SHEET
            ext in ARCHIVE_EXTS || mime == "application/zip" -> InAppViewerKind.ARCHIVE
            ext in TEXT_CODE_EXTS || mime.startsWith("text/") ||
                mime in setOf("application/json", "application/javascript", "application/xml") ->
                InAppViewerKind.CODE_TEXT
            else -> InAppViewerKind.UNSUPPORTED
        }
    }
}

/**
 * App-wide state holder controlling the built-in viewer overlay.
 */
class InAppViewerController {
    var activeTarget by mutableStateOf<InAppViewerTarget?>(null)
        private set

    fun openFile(
        file: File,
        displayName: String = file.name,
        mimeType: String = "",
        workspaceRoot: File? = null,
    ) {
        activeTarget = InAppViewerTarget.LocalFile(
            file = file,
            displayTitle = displayName.ifBlank { file.name },
            mimeType = mimeType,
            workspaceRoot = workspaceRoot,
        )
    }

    fun openUrl(url: String, title: String? = null) {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) {
            openBrowserHome()
            return
        }
        activeTarget = InAppViewerTarget.WebUrl(
            url = trimmed,
            displayTitle = title?.takeIf { it.isNotBlank() } ?: trimmed,
        )
    }

    fun openBrowserHome(initialUrl: String = "") {
        activeTarget = InAppViewerTarget.BrowserHome(initialUrl = initialUrl.trim())
    }

    fun openBitmap(bitmap: Bitmap, title: String = "图片预览") {
        activeTarget = InAppViewerTarget.MemoryBitmap(
            bitmap = bitmap,
            displayTitle = title.ifBlank { "图片预览" },
        )
    }

    fun close() {
        activeTarget = null
    }
}

val LocalInAppViewer = staticCompositionLocalOf<InAppViewerController> {
    error("LocalInAppViewer must be provided at the app root")
}

/**
 * Intercepts http/https links clicked anywhere in Compose Markdown or AnnotatedStrings
 * and routes them to the built-in Liquid Glass browser instead of jumping out of the app.
 */
internal class InAppUriHandler(
    private val viewer: InAppViewerController,
    private val fallback: UriHandler,
) : UriHandler {
    override fun openUri(uri: String) {
        val trimmed = uri.trim()
        if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        ) {
            viewer.openUrl(trimmed)
        } else {
            runCatching { fallback.openUri(trimmed) }
        }
    }
}

internal fun formatViewerFileSize(bytes: Long): String = when {
    bytes >= 1024L * 1024L * 1024L -> String.format(Locale.US, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
    bytes >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
    bytes >= 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
    bytes > 0L -> "$bytes B"
    else -> ""
}

/**
 * Root full-screen overlay hosting all built-in viewers directly inside the Activity window
 * so WebView keyboard input, SurfaceView video playback, and back navigation work seamlessly.
 */
@Composable
internal fun DshInAppFileViewerHost(controller: InAppViewerController) {
    val target = controller.activeTarget
    AnimatedVisibility(
        visible = target != null,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = Modifier.fillMaxSize(),
    ) {
        val active = target ?: return@AnimatedVisibility
        DshInAppFileViewerScreen(
            target = active,
            onDismiss = { controller.close() },
        )
    }
}

@Composable
private fun DshInAppFileViewerScreen(
    target: InAppViewerTarget,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val kind = remember(target) { detectViewerKind(target) }
    val isDarkCanvas = kind == InAppViewerKind.IMAGE || kind == InAppViewerKind.VIDEO
    val isLight = DswTheme.colors.isLight && !isDarkCanvas

    var showSource by remember(target) { mutableStateOf(false) }
    var softWrap by remember(target) { mutableStateOf(true) }
    var headerTitle by remember(target) { mutableStateOf(target.displayTitle) }
    var headerSubtitle by remember(target) {
        mutableStateOf(
            when (target) {
                is InAppViewerTarget.LocalFile -> {
                    val size = runCatching { formatViewerFileSize(target.file.length()) }.getOrDefault("")
                    if (size.isNotBlank()) "${kind.badgeLabel} · $size" else kind.badgeLabel
                }
                is InAppViewerTarget.WebUrl -> {
                    val host = runCatching { Uri.parse(target.url).host.orEmpty() }.getOrDefault("")
                    if (host.isNotBlank()) "${kind.badgeLabel} · $host" else kind.badgeLabel
                }
                is InAppViewerTarget.BrowserHome -> "输入网址或选择快捷入口"
                is InAppViewerTarget.MemoryBitmap ->
                    "${kind.badgeLabel} · ${target.bitmap.width} × ${target.bitmap.height}"
            },
        )
    }
    var chromeVisible by remember(target) { mutableStateOf(true) }
    var menuExpanded by remember { mutableStateOf(false) }
    var toastMessage by remember(target) { mutableStateOf<String?>(null) }
    var copyableSourceText by remember(target) { mutableStateOf<String?>(null) }
    var browserCurrentUrl by remember(target) {
        mutableStateOf(
            when (target) {
                is InAppViewerTarget.WebUrl -> target.url
                is InAppViewerTarget.BrowserHome -> target.initialUrl
                else -> ""
            },
        )
    }

    LaunchedEffect(toastMessage) {
        if (toastMessage != null) {
            delay(2400L)
            toastMessage = null
        }
    }

    val saveFileLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val out = context.contentResolver.openOutputStream(uri) ?: error("无法写入目标路径")
                    when (target) {
                        is InAppViewerTarget.LocalFile -> out.use { dst ->
                            target.file.inputStream().use { it.copyTo(dst) }
                        }
                        is InAppViewerTarget.MemoryBitmap -> out.use { dst ->
                            target.bitmap.compress(Bitmap.CompressFormat.PNG, 100, dst)
                        }
                        else -> error("当前内容不支持导出文件")
                    }
                }
            }
            toastMessage = if (result.isSuccess) "已保存到本地" else "保存失败：${result.exceptionOrNull()?.message}"
        }
    }

    fun saveToGalleryOrDocument() {
        when {
            target is InAppViewerTarget.MemoryBitmap -> {
                scope.launch {
                    val ok = withContext(Dispatchers.IO) {
                        runCatching { saveBitmapToGallery(context, target.bitmap, target.displayTitle) }
                    }
                    toastMessage = if (ok.isSuccess) "已保存到系统相册" else "保存失败：${ok.exceptionOrNull()?.message}"
                }
            }
            target is InAppViewerTarget.LocalFile && kind == InAppViewerKind.IMAGE -> {
                scope.launch {
                    val ok = withContext(Dispatchers.IO) {
                        runCatching { saveImageFileToGallery(context, target.file, target.displayTitle) }
                    }
                    toastMessage = if (ok.isSuccess) "已保存到系统相册" else "保存失败：${ok.exceptionOrNull()?.message}"
                }
            }
            target is InAppViewerTarget.LocalFile -> {
                saveFileLauncher.launch(target.displayTitle)
            }
        }
    }

    fun shareCurrentTarget() {
        scope.launch {
            val err = runCatching {
                when (target) {
                    is InAppViewerTarget.LocalFile -> {
                        val shared = withContext(Dispatchers.IO) {
                            val dir = File(context.cacheDir, "shared_deliveries").apply { mkdirs() }.canonicalFile
                            val safeName = target.displayTitle
                                .substringAfterLast('/')
                                .substringAfterLast('\\')
                                .replace(Regex("[^\\p{L}\\p{N}._ -]"), "_")
                                .replace("..", "_")
                                .trim()
                                .take(96)
                                .ifBlank { target.file.name.ifBlank { "shared-file" } }
                            val dest = File(dir, safeName).canonicalFile
                            require(dest.parentFile == dir) { "Invalid share filename" }
                            dest.also { target.file.copyTo(it, overwrite = true) }
                        }
                        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", shared)
                        val intent = Intent(Intent.ACTION_SEND).apply {
                            type = target.mimeType.ifBlank { deliveryMime(target.file) }
                            putExtra(Intent.EXTRA_STREAM, uri)
                            clipData = ClipData.newRawUri(target.displayTitle, uri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        context.startActivity(Intent.createChooser(intent, "分享 ${target.displayTitle}"))
                    }
                    is InAppViewerTarget.MemoryBitmap -> {
                        val shared = withContext(Dispatchers.IO) {
                            val dir = File(context.cacheDir, "shared_deliveries").apply { mkdirs() }
                            File(dir, "image-${System.currentTimeMillis()}.png").also { out ->
                                out.outputStream().use { target.bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                            }
                        }
                        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", shared)
                        val intent = Intent(Intent.ACTION_SEND).apply {
                            type = "image/png"
                            putExtra(Intent.EXTRA_STREAM, uri)
                            clipData = ClipData.newRawUri(target.displayTitle, uri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        context.startActivity(Intent.createChooser(intent, "分享图片"))
                    }
                    is InAppViewerTarget.WebUrl, is InAppViewerTarget.BrowserHome -> {
                        val link = browserCurrentUrl.ifBlank { (target as? InAppViewerTarget.WebUrl)?.url.orEmpty() }
                        require(link.isNotBlank()) { "当前没有可分享的网址" }
                        val intent = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_SUBJECT, headerTitle)
                            putExtra(Intent.EXTRA_TEXT, link)
                        }
                        context.startActivity(Intent.createChooser(intent, "分享链接"))
                    }
                }
            }.exceptionOrNull()
            if (err != null) toastMessage = "分享失败：${err.message}"
        }
    }

    fun openInExternalApp() {
        scope.launch {
            val err = runCatching {
                when (target) {
                    is InAppViewerTarget.LocalFile -> openFileExternally(context, target.file, target.workspaceRoot)
                    is InAppViewerTarget.WebUrl, is InAppViewerTarget.BrowserHome -> {
                        val link = browserCurrentUrl.ifBlank { (target as? InAppViewerTarget.WebUrl)?.url.orEmpty() }
                        require(link.startsWith("http://", true) || link.startsWith("https://", true)) {
                            "请输入有效网址"
                        }
                        context.startActivity(
                            Intent(Intent.ACTION_VIEW, Uri.parse(link)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    }
                    is InAppViewerTarget.MemoryBitmap -> shareCurrentTarget()
                }
            }.exceptionOrNull()
            if (err != null) toastMessage = "无法调用外部应用：${err.message}"
        }
    }

    fun copyTextToClipboard(text: String, label: String = "已复制到剪贴板") {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText(headerTitle, text))
        toastMessage = label
    }

    BackHandler(onBack = onDismiss)

    val rootBg = when {
        isDarkCanvas -> Color(0xFF090C13)
        isLight -> Color(0xFFF3F6FC)
        else -> Color(0xFF0E121B)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(rootBg)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {},
            ),
    ) {
        // Subtle ambient Liquid Glass gradient behind document viewers
        if (!isDarkCanvas) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            if (isLight) {
                                listOf(Color(0xFFEEF4FF), Color(0xFFF6F8FC), Color(0xFFEAF2FF))
                            } else {
                                listOf(Color(0xFF0D1220), Color(0xFF101624), Color(0xFF0B0F19))
                            },
                        ),
                    ),
            )
        }

        Column(Modifier.fillMaxSize()) {
            // Top Liquid Glass Chrome Bar (hidden on single-tap in cinema image/video mode)
            val showTopBar = !isDarkCanvas || chromeVisible
            if (!isDarkCanvas) {
                ViewerTopBar(
                    title = headerTitle,
                    subtitle = headerSubtitle,
                    kind = kind,
                    target = target,
                    darkSurface = false,
                    showSource = showSource,
                    onToggleSource = { showSource = !showSource },
                    softWrap = softWrap,
                    onToggleSoftWrap = { softWrap = !softWrap },
                    hasCopyText = !copyableSourceText.isNullOrEmpty(),
                    onCopyText = { copyableSourceText?.let { copyTextToClipboard(it) } },
                    menuExpanded = menuExpanded,
                    onToggleMenu = { menuExpanded = it },
                    onDismiss = onDismiss,
                    onSave = { saveToGalleryOrDocument() },
                    onShare = { shareCurrentTarget() },
                    onOpenExternal = { openInExternalApp() },
                    onCopyLink = if (browserCurrentUrl.isNotBlank()) {
                        { copyTextToClipboard(browserCurrentUrl, "已复制网址") }
                    } else null,
                )
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .then(if (!isDarkCanvas) Modifier.navigationBarsPadding() else Modifier),
            ) {
                val supportsSourceToggle = target is InAppViewerTarget.LocalFile &&
                    kind in setOf(InAppViewerKind.WEB_BROWSER, InAppViewerKind.SVG, InAppViewerKind.MARKDOWN, InAppViewerKind.TABLE)

                if (supportsSourceToggle && showSource) {
                    InAppCodeTextViewerView(
                        file = target.file,
                        softWrap = softWrap,
                        onTextLoaded = { copyableSourceText = it },
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    when (kind) {
                        InAppViewerKind.WEB_BROWSER, InAppViewerKind.SVG -> {
                            InAppWebBrowserView(
                                target = target,
                                isSvg = kind == InAppViewerKind.SVG,
                                onPageMetaChanged = { pageTitle, pageUrl ->
                                    if (!pageTitle.isNullOrBlank() && target !is InAppViewerTarget.LocalFile) {
                                        headerTitle = pageTitle
                                    }
                                    if (!pageUrl.isNullOrBlank()) {
                                        browserCurrentUrl = pageUrl
                                        if (target !is InAppViewerTarget.LocalFile) {
                                            val host = runCatching { Uri.parse(pageUrl).host.orEmpty() }.getOrDefault("")
                                            headerSubtitle = if (host.isNotBlank()) "内置浏览器 · $host" else "内置浏览器"
                                        }
                                    }
                                },
                                onOpenExternalUrl = { url ->
                                    runCatching {
                                        context.startActivity(
                                            Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                        )
                                    }
                                },
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                        InAppViewerKind.IMAGE -> {
                            InAppImageViewerView(
                                target = target,
                                chromeVisible = chromeVisible,
                                onToggleChrome = { chromeVisible = !chromeVisible },
                                onDimensionsLoaded = { w, h, bytes ->
                                    val size = formatViewerFileSize(bytes)
                                    headerSubtitle = if (size.isNotBlank()) "$w × $h · $size" else "$w × $h"
                                },
                                onSave = { saveToGalleryOrDocument() },
                                onShare = { shareCurrentTarget() },
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                        InAppViewerKind.VIDEO -> {
                            val fileTarget = target as InAppViewerTarget.LocalFile
                            InAppVideoPlayerView(
                                file = fileTarget.file,
                                chromeVisible = chromeVisible,
                                onToggleChrome = { chromeVisible = !chromeVisible },
                                onVideoMetaLoaded = { w, h, durMs ->
                                    val size = formatViewerFileSize(fileTarget.file.length())
                                    val dims = if (w > 0 && h > 0) "${w}×${h}" else ""
                                    val dur = formatMediaTime(durMs)
                                    headerSubtitle = listOf(dims, dur, size).filter { it.isNotBlank() }.joinToString(" · ")
                                },
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                        InAppViewerKind.AUDIO -> {
                            val fileTarget = target as InAppViewerTarget.LocalFile
                            InAppAudioPlayerView(
                                file = fileTarget.file,
                                title = target.displayTitle,
                                onDurationLoaded = { durMs ->
                                    val size = formatViewerFileSize(fileTarget.file.length())
                                    val dur = formatMediaTime(durMs)
                                    headerSubtitle = listOf("音频播放器", dur, size).filter { it.isNotBlank() }.joinToString(" · ")
                                },
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                        InAppViewerKind.PDF -> {
                            val fileTarget = target as InAppViewerTarget.LocalFile
                            InAppPdfViewerView(
                                file = fileTarget.file,
                                onPageInfo = { page, total ->
                                    val size = formatViewerFileSize(fileTarget.file.length())
                                    headerSubtitle = if (size.isNotBlank()) "第 $page / $total 页 · $size" else "第 $page / $total 页"
                                },
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                        InAppViewerKind.MARKDOWN -> {
                            val fileTarget = target as InAppViewerTarget.LocalFile
                            InAppMarkdownViewerView(
                                file = fileTarget.file,
                                onTextLoaded = { copyableSourceText = it },
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                        InAppViewerKind.TABLE -> {
                            val fileTarget = target as InAppViewerTarget.LocalFile
                            InAppTableViewerView(
                                file = fileTarget.file,
                                onMetaLoaded = { rows, cols, raw ->
                                    copyableSourceText = raw
                                    headerSubtitle = "$rows 行 · $cols 列"
                                },
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                        InAppViewerKind.OFFICE_WORD, InAppViewerKind.OFFICE_PPT, InAppViewerKind.OFFICE_SHEET -> {
                            val fileTarget = target as InAppViewerTarget.LocalFile
                            InAppOfficeDocumentViewerView(
                                file = fileTarget.file,
                                onMetaLoaded = { sub, plain ->
                                    copyableSourceText = plain
                                    headerSubtitle = sub
                                },
                                onOpenExternal = { openInExternalApp() },
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                        InAppViewerKind.ARCHIVE -> {
                            val fileTarget = target as InAppViewerTarget.LocalFile
                            InAppArchiveViewerView(
                                file = fileTarget.file,
                                onCountLoaded = { count ->
                                    val size = formatViewerFileSize(fileTarget.file.length())
                                    headerSubtitle = "压缩包 · $count 项 · $size"
                                },
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                        InAppViewerKind.CODE_TEXT -> {
                            val fileTarget = target as InAppViewerTarget.LocalFile
                            InAppCodeTextViewerView(
                                file = fileTarget.file,
                                softWrap = softWrap,
                                onTextLoaded = { copyableSourceText = it },
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                        InAppViewerKind.UNSUPPORTED -> {
                            val fileTarget = target as InAppViewerTarget.LocalFile
                            InAppUnsupportedViewerView(
                                file = fileTarget.file,
                                displayName = target.displayTitle,
                                onSave = { saveToGalleryOrDocument() },
                                onShare = { shareCurrentTarget() },
                                onOpenExternal = { openInExternalApp() },
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }
                }

                // Cinema Overlay Top Bar for fullscreen Image & Video viewers
                if (isDarkCanvas) {
                    androidx.compose.animation.AnimatedVisibility(
                        visible = showTopBar,
                        enter = fadeIn(),
                        exit = fadeOut(),
                        modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth(),
                    ) {
                        ViewerTopBar(
                            title = headerTitle,
                            subtitle = headerSubtitle,
                            kind = kind,
                            target = target,
                            darkSurface = true,
                            showSource = false,
                            onToggleSource = {},
                            softWrap = softWrap,
                            onToggleSoftWrap = {},
                            hasCopyText = false,
                            onCopyText = {},
                            menuExpanded = menuExpanded,
                            onToggleMenu = { menuExpanded = it },
                            onDismiss = onDismiss,
                            onSave = { saveToGalleryOrDocument() },
                            onShare = { shareCurrentTarget() },
                            onOpenExternal = { openInExternalApp() },
                            onCopyLink = null,
                        )
                    }
                }
            }
        }

        // Floating Liquid Glass Toast Feedback Pill
        AnimatedVisibility(
            visible = toastMessage != null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 86.dp, start = 24.dp, end = 24.dp),
        ) {
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(Color(0xE6151B28))
                    .border(0.75.dp, Color.White.copy(alpha = 0.20f), CircleShape)
                    .padding(horizontal = 16.dp, vertical = 9.dp),
            ) {
                Text(
                    text = toastMessage.orEmpty(),
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
    }
}

@Composable
private fun ViewerTopBar(
    title: String,
    subtitle: String,
    kind: InAppViewerKind,
    target: InAppViewerTarget,
    darkSurface: Boolean,
    showSource: Boolean,
    onToggleSource: () -> Unit,
    softWrap: Boolean,
    onToggleSoftWrap: () -> Unit,
    hasCopyText: Boolean,
    onCopyText: () -> Unit,
    menuExpanded: Boolean,
    onToggleMenu: (Boolean) -> Unit,
    onDismiss: () -> Unit,
    onSave: () -> Unit,
    onShare: () -> Unit,
    onOpenExternal: () -> Unit,
    onCopyLink: (() -> Unit)?,
) {
    val isLight = DswTheme.colors.isLight && !darkSurface
    val accent = DswTheme.colors.accent
    val barBg = when {
        darkSurface -> Brush.verticalGradient(
            listOf(Color(0xD8090C13), Color(0x88090C13), Color.Transparent),
        )
        isLight -> Brush.verticalGradient(
            listOf(Color(0xECF7FAFF), Color(0xDCF2F6FF)),
        )
        else -> Brush.verticalGradient(
            listOf(Color(0xEC121722), Color(0xDC0F141F)),
        )
    }
    val primaryText = if (darkSurface) Color.White else DswTheme.colors.labelPrimary
    val secondaryText = if (darkSurface) Color.White.copy(alpha = 0.72f) else DswTheme.colors.labelSecondary
    val pillBg = when {
        darkSurface -> Color.White.copy(alpha = 0.14f)
        isLight -> Color(0xFF0F172A).copy(alpha = 0.06f)
        else -> Color.White.copy(alpha = 0.09f)
    }
    val pillBorder = if (darkSurface || !isLight) Color.White.copy(alpha = 0.16f) else Color.White.copy(alpha = 0.85f)

    val supportsSourceToggle = target is InAppViewerTarget.LocalFile &&
        kind in setOf(InAppViewerKind.WEB_BROWSER, InAppViewerKind.SVG, InAppViewerKind.MARKDOWN, InAppViewerKind.TABLE)
    val isCodeVisible = kind == InAppViewerKind.CODE_TEXT || (supportsSourceToggle && showSource)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(barBg)
            .statusBarsPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // Back / Close Glass Circle Button
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(pillBg)
                    .border(0.75.dp, pillBorder, CircleShape)
                    .clickable(onClick = onDismiss),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.AutoMirrored.Outlined.ArrowBack,
                    contentDescription = "关闭预览",
                    modifier = Modifier.size(19.dp),
                    tint = primaryText,
                )
            }

            // File Title & Metadata Subtitle
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(
                    text = title,
                    color = primaryText,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = subtitle,
                    color = secondaryText,
                    fontSize = 11.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            // Contextual Quick Action Pills
            if (supportsSourceToggle) {
                Row(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(if (showSource) accent.copy(alpha = 0.18f) else pillBg)
                        .border(
                            0.75.dp,
                            if (showSource) accent.copy(alpha = 0.55f) else pillBorder,
                            CircleShape,
                        )
                        .clickable(onClick = onToggleSource)
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        imageVector = if (showSource) Icons.Outlined.Preview else Icons.Outlined.Code,
                        contentDescription = null,
                        modifier = Modifier.size(15.dp),
                        tint = if (showSource) accent else primaryText,
                    )
                    Text(
                        text = if (showSource) "渲染" else "源码",
                        color = if (showSource) accent else primaryText,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }

            if (isCodeVisible) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(if (softWrap) accent.copy(alpha = 0.16f) else pillBg)
                        .border(0.75.dp, if (softWrap) accent.copy(alpha = 0.45f) else pillBorder, CircleShape)
                        .clickable(onClick = onToggleSoftWrap),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.AutoMirrored.Outlined.WrapText,
                        contentDescription = "自动换行",
                        modifier = Modifier.size(17.dp),
                        tint = if (softWrap) accent else primaryText,
                    )
                }
                if (hasCopyText) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(pillBg)
                            .border(0.75.dp, pillBorder, CircleShape)
                            .clickable(onClick = onCopyText),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Outlined.ContentCopy,
                            contentDescription = "复制源码",
                            modifier = Modifier.size(16.dp),
                            tint = primaryText,
                        )
                    }
                }
            }

            // Overflow Action Menu (Save / Share / Open Externally)
            Box {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(pillBg)
                        .border(0.75.dp, pillBorder, CircleShape)
                        .clickable { onToggleMenu(true) },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Outlined.MoreVert,
                        contentDescription = "更多操作",
                        modifier = Modifier.size(19.dp),
                        tint = primaryText,
                    )
                }

                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { onToggleMenu(false) },
                ) {
                    if (target is InAppViewerTarget.LocalFile || target is InAppViewerTarget.MemoryBitmap) {
                        DropdownMenuItem(
                            text = { Text(if (kind == InAppViewerKind.IMAGE) "保存到相册" else "保存到本地") },
                            leadingIcon = { Icon(Icons.Outlined.Download, null, Modifier.size(18.dp)) },
                            onClick = { onToggleMenu(false); onSave() },
                        )
                    }
                    if (onCopyLink != null) {
                        DropdownMenuItem(
                            text = { Text("复制当前网址") },
                            leadingIcon = { Icon(Icons.Outlined.ContentCopy, null, Modifier.size(18.dp)) },
                            onClick = { onToggleMenu(false); onCopyLink() },
                        )
                    }
                    DropdownMenuItem(
                        text = { Text(if (target is InAppViewerTarget.WebUrl || target is InAppViewerTarget.BrowserHome) "分享链接" else "分享文件") },
                        leadingIcon = { Icon(Icons.Outlined.Share, null, Modifier.size(18.dp)) },
                        onClick = { onToggleMenu(false); onShare() },
                    )
                    if (target !is InAppViewerTarget.MemoryBitmap) {
                        DropdownMenuItem(
                            text = { Text(if (kind == InAppViewerKind.WEB_BROWSER) "在外部浏览器打开" else "用外部应用打开") },
                            leadingIcon = { Icon(Icons.AutoMirrored.Outlined.OpenInNew, null, Modifier.size(18.dp)) },
                            onClick = { onToggleMenu(false); onOpenExternal() },
                        )
                    }
                }
            }
        }
        if (!darkSurface) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(0.75.dp)
                    .background(if (isLight) Color(0xFF0F172A).copy(alpha = 0.07f) else Color.White.copy(alpha = 0.09f)),
            )
        }
    }
}

private suspend fun openFileExternally(context: Context, file: File, workspaceRoot: File?) {
    val canonical = file.canonicalFile
    val pocket = File(context.filesDir, "pocket").canonicalFile
    val imports = File(context.filesDir, "chat_attachments").canonicalFile
    if (canonical.path.startsWith(pocket.path + File.separator) ||
        canonical.path.startsWith(imports.path + File.separator)
    ) {
        LocalFileOpener.open(context, canonical, workspaceRoot)
        return
    }
    val intent = withContext(Dispatchers.IO) {
        val folder = File(context.cacheDir, "delivered_files/ext-${java.util.UUID.randomUUID()}").apply { mkdirs() }
        val copy = File(folder, canonical.name)
        canonical.copyTo(copy, overwrite = true)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", copy)
        Intent(Intent.ACTION_VIEW).setDataAndType(uri, deliveryMime(copy)).apply {
            clipData = ClipData.newRawUri(copy.name, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }
    context.startActivity(intent)
}

private fun saveBitmapToGallery(context: Context, bitmap: Bitmap, displayName: String) {
    val cleanName = displayName.substringBeforeLast('.').ifBlank { "dsh-image-${System.currentTimeMillis()}" }
    val values = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, "$cleanName.png")
        put(MediaStore.Images.Media.MIME_TYPE, "image/png")
        put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/DSHarnessGo")
        put(MediaStore.Images.Media.IS_PENDING, 1)
    }
    val resolver = context.contentResolver
    val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: error("无法创建相册条目")
    try {
        resolver.openOutputStream(uri)?.use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        values.clear()
        values.put(MediaStore.Images.Media.IS_PENDING, 0)
        resolver.update(uri, values, null, null)
    } catch (t: Throwable) {
        resolver.delete(uri, null, null)
        throw t
    }
}

private fun saveImageFileToGallery(context: Context, file: File, displayName: String) {
    val mime = deliveryMime(file).takeIf { it.startsWith("image/") } ?: "image/png"
    val values = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, displayName.ifBlank { file.name })
        put(MediaStore.Images.Media.MIME_TYPE, mime)
        put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/DSHarnessGo")
        put(MediaStore.Images.Media.IS_PENDING, 1)
    }
    val resolver = context.contentResolver
    val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: error("无法创建相册条目")
    try {
        val dst = resolver.openOutputStream(uri) ?: error("无法打开相册输出流")
        dst.use { out -> file.inputStream().use { it.copyTo(out) } }
        values.clear()
        values.put(MediaStore.Images.Media.IS_PENDING, 0)
        resolver.update(uri, values, null, null)
    } catch (t: Throwable) {
        resolver.delete(uri, null, null)
        throw t
    }
}
