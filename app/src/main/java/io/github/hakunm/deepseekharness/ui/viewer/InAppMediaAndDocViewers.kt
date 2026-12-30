package io.github.hakunm.deepseekharness.ui.viewer

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Color as AndroidColor
import android.graphics.pdf.PdfRenderer
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.VideoView
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.automirrored.outlined.RotateRight
import androidx.compose.material.icons.automirrored.outlined.VolumeOff
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Contrast
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Forward10
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Repeat
import androidx.compose.material.icons.outlined.Replay10
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.ZoomIn
import androidx.compose.material.icons.outlined.ZoomOut
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.mikepenz.markdown.m3.Markdown
import com.mikepenz.markdown.m3.markdownTypography
import io.github.hakunm.deepseekharness.local.WorkspaceBrowserServer
import io.github.hakunm.deepseekharness.shared.design.GlassVariant
import io.github.hakunm.deepseekharness.ui.glass.DswGlassButton
import io.github.hakunm.deepseekharness.ui.theme.DswTheme
import java.io.File
import java.util.Locale
import java.util.zip.ZipFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

internal fun formatMediaTime(millis: Long): String {
    val totalSec = (millis / 1000L).coerceAtLeast(0L)
    val h = totalSec / 3600L
    val m = (totalSec % 3600L) / 60L
    val s = totalSec % 60L
    return if (h > 0L) String.format(Locale.US, "%d:%02d:%02d", h, m, s)
    else String.format(Locale.US, "%02d:%02d", m, s)
}

// ============================================================================
// 1. BUILT-IN BROWSER & INTERACTIVE HTML / SVG VIEWER
// ============================================================================

private enum class SvgBackdropMode(val label: String, val cssClass: String) {
    LIGHT("浅底", "light"),
    DARK("深底", "dark"),
    CHECKER("透明格", "checker"),
}

private fun buildSvgWrapperHtml(svgUrl: String, backdrop: SvgBackdropMode): String {
    val escaped = svgUrl.replace("&", "&amp;").replace("\"", "&quot;")
    return """
        <!doctype html>
        <html>
        <head>
        <meta charset="utf-8">
        <meta name="viewport" content="width=device-width,initial-scale=1,minimum-scale=0.5,maximum-scale=10,user-scalable=yes">
        <style>
          html, body { margin: 0; width: 100%; height: 100%; }
          body { display: flex; align-items: center; justify-content: center; background: #ffffff; }
          body.dark { background: #14171f; }
          body.checker {
            background-color: #ffffff;
            background-image:
              linear-gradient(45deg, #e4e4e7 25%, transparent 25%),
              linear-gradient(-45deg, #e4e4e7 25%, transparent 25%),
              linear-gradient(45deg, transparent 75%, #e4e4e7 75%),
              linear-gradient(-45deg, transparent 75%, #e4e4e7 75%);
            background-size: 18px 18px;
            background-position: 0 0, 0 9px, 9px -9px, -9px 0;
          }
          img { max-width: 100%; max-height: 100%; object-fit: contain; box-sizing: border-box; padding: 20px; }
        </style>
        </head>
        <body class="${backdrop.cssClass}"><img src="$escaped" alt="SVG Preview"></body>
        </html>
    """.trimIndent()
}

private val BLOCKED_BROWSER_SCHEMES = setOf("file", "javascript", "content", "data", "blob", "intent")
private val ALLOWED_EXTERNAL_SCHEMES = setOf("mailto", "tel", "geo", "androidamap", "baidumap", "qqmap")

private fun normalizeBrowserUrl(input: String): String {
    val trimmed = input.trim()
    if (trimmed.isEmpty()) return ""
    val colonIdx = trimmed.indexOf(':')
    if (colonIdx > 0) {
        val scheme = trimmed.substring(0, colonIdx).lowercase(Locale.ROOT)
        if (scheme == "http" || scheme == "https") return trimmed
        if (scheme in BLOCKED_BROWSER_SCHEMES || scheme.all { it.isLetterOrDigit() || it in "+-." }) {
            return ""
        }
    }
    return if ('.' in trimmed && ' ' !in trimmed) {
        "https://$trimmed"
    } else {
        "https://www.bing.com/search?q=${Uri.encode(trimmed)}"
    }
}

@OptIn(ExperimentalLayoutApi::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun InAppWebBrowserView(
    target: InAppViewerTarget,
    isSvg: Boolean,
    onPageMetaChanged: (title: String?, url: String?) -> Unit,
    onOpenExternalUrl: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val isLight = DswTheme.colors.isLight
    val accent = DswTheme.colors.accent

    val isLocalDelivery = target is InAppViewerTarget.LocalFile
    var localServer by remember(target) { mutableStateOf<WorkspaceBrowserServer?>(null) }
    var activeUrl by remember(target) {
        mutableStateOf(
            when (target) {
                is InAppViewerTarget.WebUrl -> normalizeBrowserUrl(target.url)
                is InAppViewerTarget.BrowserHome -> normalizeBrowserUrl(target.initialUrl)
                else -> ""
            },
        )
    }
    var addressInput by remember(target) { mutableStateOf(activeUrl) }
    var serverError by remember(target) { mutableStateOf<String?>(null) }
    var loadingProgress by remember(target) { mutableIntStateOf(0) }
    var canGoBack by remember(target) { mutableStateOf(false) }
    var canGoForward by remember(target) { mutableStateOf(false) }
    var svgBackdrop by remember(target) { mutableStateOf(SvgBackdropMode.LIGHT) }
    var webViewRef by remember(target) { mutableStateOf<WebView?>(null) }

    // Spin up scoped loopback HTTP server for local HTML / SVG files so relative CSS/JS/assets work seamlessly
    LaunchedEffect(target) {
        if (target !is InAppViewerTarget.LocalFile) return@LaunchedEffect
        serverError = null
        val result = withContext(Dispatchers.IO) {
            runCatching {
                val canonical = target.file.canonicalFile
                require(canonical.isFile) { "文件不存在或已被移除" }
                val pocket = File(context.filesDir, "pocket").canonicalFile
                val imports = File(context.filesDir, "chat_attachments").canonicalFile
                val root = when {
                    target.workspaceRoot != null &&
                        canonical.path.startsWith(target.workspaceRoot.canonicalFile.path + File.separator) ->
                        target.workspaceRoot.canonicalFile
                    canonical.path.startsWith(pocket.path + File.separator) -> {
                        val segments = canonical.relativeTo(pocket).invariantSeparatorsPath.split('/')
                        if (segments.size > 1) File(pocket, segments.first()) else pocket
                    }
                    else -> canonical.parentFile ?: error("无法确定文件目录")
                }
                val allowSubdirs = root != pocket && root != imports && root != context.cacheDir.canonicalFile
                WorkspaceBrowserServer(root, canonical, includeSubdirectories = allowSubdirs)
            }
        }
        result.onSuccess { srv ->
            localServer?.close()
            localServer = srv
            activeUrl = srv.url
        }.onFailure { err ->
            serverError = err.message ?: "无法启动本地预览服务"
        }
    }

    DisposableEffect(target) {
        onDispose {
            runCatching { localServer?.close() }
            localServer = null
        }
    }

    BackHandler(enabled = canGoBack) {
        webViewRef?.goBack()
    }

    Column(modifier = modifier.fillMaxSize()) {
        // Standalone Browser / Web URL Address Bar
        if (!isLocalDelivery) {
            val barBg = if (isLight) Color.White.copy(alpha = 0.78f) else Color.White.copy(alpha = 0.08f)
            val barBorder = if (isLight) Color(0xFF0F172A).copy(alpha = 0.09f) else Color.White.copy(alpha = 0.14f)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .height(40.dp)
                        .clip(CircleShape)
                        .background(barBg)
                        .border(0.75.dp, barBorder, CircleShape)
                        .padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        Icons.Outlined.Search,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = DswTheme.colors.labelTertiary,
                    )
                    BasicTextField(
                        value = addressInput,
                        onValueChange = { addressInput = it },
                        singleLine = true,
                        textStyle = TextStyle(
                            color = DswTheme.colors.labelPrimary,
                            fontSize = 13.5.sp,
                        ),
                        cursorBrush = SolidColor(accent),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Uri,
                            imeAction = ImeAction.Go,
                        ),
                        keyboardActions = KeyboardActions(
                            onGo = {
                                val next = normalizeBrowserUrl(addressInput)
                                if (next.isNotBlank()) {
                                    activeUrl = next
                                    addressInput = next
                                    webViewRef?.loadUrl(next)
                                    focusManager.clearFocus()
                                }
                            },
                        ),
                        decorationBox = { inner ->
                            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterStart) {
                                if (addressInput.isEmpty()) {
                                    Text(
                                        "输入网址或搜索关键词…",
                                        color = DswTheme.colors.labelTertiary,
                                        fontSize = 13.5.sp,
                                    )
                                }
                                inner()
                            }
                        },
                        modifier = Modifier.weight(1f),
                    )
                    if (addressInput.isNotEmpty()) {
                        Icon(
                            Icons.Outlined.Close,
                            contentDescription = "清空",
                            modifier = Modifier
                                .size(16.dp)
                                .clickable { addressInput = "" },
                            tint = DswTheme.colors.labelTertiary,
                        )
                    }
                }
            }
        }

        // Thin loading progress strip
        if (loadingProgress in 1..99) {
            LinearProgressIndicator(
                progress = { loadingProgress / 100f },
                modifier = Modifier.fillMaxWidth().height(2.dp),
                color = accent,
                trackColor = Color.Transparent,
            )
        }

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when {
                serverError != null -> {
                    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                        Text(
                            text = "无法加载页面：$serverError",
                            color = DswTheme.colors.danger,
                            fontSize = 14.sp,
                        )
                    }
                }
                activeUrl.isBlank() && target is InAppViewerTarget.BrowserHome -> {
                    // Built-in Browser Start Page with Liquid Glass quick-launch chips
                    val quickSites = remember {
                        listOf(
                            "DeepSeek" to "https://www.deepseek.com",
                            "GitHub" to "https://github.com",
                            "MDN Web Docs" to "https://developer.mozilla.org",
                            "Wikipedia" to "https://zh.wikipedia.org",
                            "Bing 搜索" to "https://www.bing.com",
                        )
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 24.dp, vertical = 32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(18.dp),
                    ) {
                        Spacer(Modifier.height(24.dp))
                        Box(
                            modifier = Modifier
                                .size(64.dp)
                                .clip(RoundedCornerShape(20.dp))
                                .background(Brush.linearGradient(listOf(accent, Color(0xFF38BDF8)))),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Outlined.Language, null, Modifier.size(34.dp), tint = Color.White)
                        }
                        Text(
                            "DSH 内置浏览器",
                            color = DswTheme.colors.labelPrimary,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            "支持交互式 HTML / SVG 交付网页实时渲染与直接上网浏览，无需跳出应用。",
                            color = DswTheme.colors.labelSecondary,
                            fontSize = 13.sp,
                            textAlign = TextAlign.Center,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.padding(top = 8.dp),
                        ) {
                            val chipBg = if (isLight) Color.White.copy(alpha = 0.80f) else Color.White.copy(alpha = 0.08f)
                            val chipBorder = if (isLight) Color(0xFF0F172A).copy(alpha = 0.08f) else Color.White.copy(alpha = 0.14f)
                            quickSites.forEach { (label, siteUrl) ->
                                Row(
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(chipBg)
                                        .border(0.75.dp, chipBorder, CircleShape)
                                        .clickable {
                                            activeUrl = siteUrl
                                            addressInput = siteUrl
                                        }
                                        .padding(horizontal = 14.dp, vertical = 9.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Icon(Icons.Outlined.Language, null, Modifier.size(15.dp), tint = accent)
                                    Text(label, color = DswTheme.colors.labelPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                }
                            }
                        }
                    }
                }
                activeUrl.isBlank() -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = accent, strokeWidth = 2.5.dp)
                    }
                }
                else -> {
                    val loadedKey = "$activeUrl|${if (isSvg) svgBackdrop.name else "html"}"
                    AndroidView(
                        factory = { ctx ->
                            WebView(ctx).apply {
                                layoutParams = ViewGroup.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                )
                                settings.apply {
                                    javaScriptEnabled = true
                                    domStorageEnabled = true
                                    useWideViewPort = true
                                    loadWithOverviewMode = true
                                    builtInZoomControls = true
                                    displayZoomControls = false
                                    setSupportZoom(true)
                                    allowFileAccess = false
                                    allowContentAccess = false
                                    mediaPlaybackRequiresUserGesture = false
                                    mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                                }
                                webChromeClient = object : WebChromeClient() {
                                    override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                        loadingProgress = newProgress
                                    }

                                    override fun onReceivedTitle(view: WebView?, title: String?) {
                                        onPageMetaChanged(title, view?.url)
                                    }
                                }
                                webViewClient = object : WebViewClient() {
                                    override fun shouldOverrideUrlLoading(
                                        view: WebView?,
                                        request: WebResourceRequest?,
                                    ): Boolean {
                                        val uri = request?.url ?: return false
                                        val nextUrl = uri.toString()
                                        if (nextUrl.isBlank()) return false
                                        val scheme = uri.scheme?.lowercase(Locale.ROOT).orEmpty()
                                        if (scheme == "http" || scheme == "https" || nextUrl.equals("about:blank", ignoreCase = true)) {
                                            return false // Keep safe navigation inside our built-in browser.
                                        }
                                        if (scheme in BLOCKED_BROWSER_SCHEMES) {
                                            return true // Block file/javascript/content/data/blob/intent schemes.
                                        }
                                        if (scheme in ALLOWED_EXTERNAL_SCHEMES) {
                                            onOpenExternalUrl(nextUrl)
                                        }
                                        return true
                                    }

                                    override fun onPageFinished(view: WebView?, url: String?) {
                                        canGoBack = view?.canGoBack() == true
                                        canGoForward = view?.canGoForward() == true
                                        loadingProgress = 100
                                        if (!isLocalDelivery && !url.isNullOrBlank()) {
                                            addressInput = url
                                            onPageMetaChanged(view?.title, url)
                                        }
                                    }
                                }
                                webViewRef = this
                            }
                        },
                        update = { webView ->
                            if (webView.tag != loadedKey) {
                                webView.tag = loadedKey
                                if (isSvg) {
                                    webView.loadDataWithBaseURL(
                                        activeUrl,
                                        buildSvgWrapperHtml(activeUrl, svgBackdrop),
                                        "text/html",
                                        "UTF-8",
                                        null,
                                    )
                                } else {
                                    webView.loadUrl(activeUrl)
                                }
                            }
                        },
                        onRelease = { webView ->
                            webView.stopLoading()
                            webView.loadUrl("about:blank")
                            webView.destroy()
                        },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }

        // Floating Safari-style Liquid Glass Bottom Navigation Capsule
        if (activeUrl.isNotBlank()) {
            val dockBg = if (isLight) Color(0xECF7FAFF) else Color(0xEA141A26)
            val dockBorder = if (isLight) Color(0xFF0F172A).copy(alpha = 0.08f) else Color.White.copy(alpha = 0.14f)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(dockBg)
                    .border(0.75.dp, dockBorder)
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                BrowserNavIconButton(
                    icon = Icons.AutoMirrored.Outlined.ArrowBack,
                    description = "后退",
                    enabled = canGoBack,
                    onClick = { webViewRef?.goBack() },
                )
                BrowserNavIconButton(
                    icon = Icons.AutoMirrored.Outlined.ArrowForward,
                    description = "前进",
                    enabled = canGoForward,
                    onClick = { webViewRef?.goForward() },
                )
                Spacer(Modifier.weight(1f))
                if (isSvg) {
                    val chipBg = if (isLight) Color(0xFF0F172A).copy(alpha = 0.06f) else Color.White.copy(alpha = 0.10f)
                    Row(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(chipBg)
                            .clickable {
                                val entries = SvgBackdropMode.entries
                                svgBackdrop = entries[(svgBackdrop.ordinal + 1) % entries.size]
                            }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Icon(Icons.Outlined.Contrast, null, Modifier.size(15.dp), tint = accent)
                        Text(
                            "底色：${svgBackdrop.label}",
                            color = DswTheme.colors.labelPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                } else {
                    Text(
                        text = if (isLocalDelivery) "本地沙箱安全预览" else runCatching {
                            Uri.parse(activeUrl).host.orEmpty()
                        }.getOrDefault("内置浏览器"),
                        color = DswTheme.colors.labelSecondary,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.weight(1f))
                BrowserNavIconButton(
                    icon = Icons.Outlined.Refresh,
                    description = "刷新",
                    enabled = true,
                    onClick = { webViewRef?.reload() },
                )
            }
        }
    }
}

@Composable
private fun BrowserNavIconButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    description: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val tint = if (enabled) DswTheme.colors.labelPrimary else DswTheme.colors.labelTertiary.copy(alpha = 0.35f)
    Box(
        modifier = Modifier
            .size(36.dp)
            .clip(CircleShape)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = description, modifier = Modifier.size(19.dp), tint = tint)
    }
}

// ============================================================================
// 2. BUILT-IN ZOOMABLE IMAGE VIEWER (Pinch-Zoom, Pan, Double-Tap, Rotate 90°)
// ============================================================================

private data class DecodedImageInfo(
    val bitmap: Bitmap,
    val origWidth: Int,
    val origHeight: Int,
    val fileBytes: Long,
)

@Composable
internal fun InAppImageViewerView(
    target: InAppViewerTarget,
    chromeVisible: Boolean,
    onToggleChrome: () -> Unit,
    onDimensionsLoaded: (width: Int, height: Int, bytes: Long) -> Unit,
    onSave: () -> Unit,
    onShare: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val imageInfo by produceState<DecodedImageInfo?>(initialValue = null, key1 = target) {
        value = when (target) {
            is InAppViewerTarget.MemoryBitmap -> DecodedImageInfo(
                bitmap = target.bitmap,
                origWidth = target.bitmap.width,
                origHeight = target.bitmap.height,
                fileBytes = 0L,
            )
            is InAppViewerTarget.LocalFile -> withContext(Dispatchers.IO) {
                runCatching {
                    val file = target.file
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(file.absolutePath, bounds)
                    val maxEdge = maxOf(bounds.outWidth, bounds.outHeight)
                    var sample = 1
                    while (maxEdge / sample > 4096) sample *= 2
                    val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
                    val bmp = BitmapFactory.decodeFile(file.absolutePath, decodeOpts) ?: return@runCatching null
                    DecodedImageInfo(
                        bitmap = bmp,
                        origWidth = bounds.outWidth.takeIf { it > 0 } ?: bmp.width,
                        origHeight = bounds.outHeight.takeIf { it > 0 } ?: bmp.height,
                        fileBytes = file.length(),
                    )
                }.getOrNull()
            }
            else -> null
        }
    }

    LaunchedEffect(imageInfo) {
        imageInfo?.let { onDimensionsLoaded(it.origWidth, it.origHeight, it.fileBytes) }
    }

    var scale by remember(target) { mutableFloatStateOf(1f) }
    var offset by remember(target) { mutableStateOf(Offset.Zero) }
    var rotationDeg by remember(target) { mutableFloatStateOf(0f) }
    val animatedRotation by animateFloatAsState(targetValue = rotationDeg, animationSpec = tween(220), label = "img-rot")

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFF090C13)),
        contentAlignment = Alignment.Center,
    ) {
        val loaded = imageInfo
        if (loaded == null) {
            CircularProgressIndicator(color = Color.White, strokeWidth = 2.5.dp)
        } else {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(target) {
                        detectTapGestures(
                            onTap = { onToggleChrome() },
                            onDoubleTap = {
                                if (scale > 1.2f) {
                                    scale = 1f
                                    offset = Offset.Zero
                                } else {
                                    scale = 2.5f
                                }
                            },
                        )
                    }
                    .pointerInput(target) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            val newScale = (scale * zoom).coerceIn(1f, 5f)
                            if (newScale <= 1.02f) {
                                scale = 1f
                                offset = Offset.Zero
                            } else {
                                val maxX = (size.width * (newScale - 1f)) / 2f
                                val maxY = (size.height * (newScale - 1f)) / 2f
                                scale = newScale
                                offset = Offset(
                                    x = (offset.x + pan.x).coerceIn(-maxX, maxX),
                                    y = (offset.y + pan.y).coerceIn(-maxY, maxY),
                                )
                            }
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Image(
                    bitmap = loaded.bitmap.asImageBitmap(),
                    contentDescription = target.displayTitle,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            scaleX = scale
                            scaleY = scale
                            translationX = offset.x
                            translationY = offset.y
                            rotationZ = animatedRotation
                        },
                )
            }
        }

        // Floating Liquid Glass Bottom Tool Capsule
        AnimatedVisibility(
            visible = chromeVisible && loaded != null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 18.dp, start = 18.dp, end = 18.dp),
        ) {
            Row(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(Color(0xCC141A26))
                    .border(0.75.dp, Color.White.copy(alpha = 0.20f), CircleShape)
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // Zoom pill (tap to reset to 100%)
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.12f))
                        .clickable {
                            scale = 1f
                            offset = Offset.Zero
                        }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Text(
                        text = "${(scale * 100).toInt()}%",
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }

                CinemaActionPill(
                    icon = Icons.AutoMirrored.Outlined.RotateRight,
                    label = "旋转",
                    onClick = { rotationDeg += 90f },
                )
                CinemaActionPill(
                    icon = Icons.Outlined.Download,
                    label = "保存",
                    onClick = onSave,
                )
                CinemaActionPill(
                    icon = Icons.Outlined.Share,
                    label = "分享",
                    onClick = onShare,
                )
            }
        }
    }
}

@Composable
private fun CinemaActionPill(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .clip(CircleShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Icon(icon, contentDescription = label, modifier = Modifier.size(16.dp), tint = Color.White)
        Text(label, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium)
    }
}

// ============================================================================
// 3. BUILT-IN VIDEO PLAYER (Scrubber, ±10s, Speed 0.5x..2x, Mute, Loop)
// ============================================================================

@Composable
internal fun InAppVideoPlayerView(
    file: File,
    chromeVisible: Boolean,
    onToggleChrome: () -> Unit,
    onVideoMetaLoaded: (width: Int, height: Int, durationMs: Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    var videoViewRef by remember(file) { mutableStateOf<VideoView?>(null) }
    var mediaPlayerRef by remember(file) { mutableStateOf<MediaPlayer?>(null) }
    var isPlaying by remember(file) { mutableStateOf(false) }
    var isPrepared by remember(file) { mutableStateOf(false) }
    var positionMs by remember(file) { mutableLongStateOf(0L) }
    var durationMs by remember(file) { mutableLongStateOf(0L) }
    var aspectRatio by remember(file) { mutableFloatStateOf(16f / 9f) }
    var playbackSpeed by remember(file) { mutableFloatStateOf(1f) }
    var isMuted by remember(file) { mutableStateOf(false) }
    var isLooping by remember(file) { mutableStateOf(true) }
    var errorText by remember(file) { mutableStateOf<String?>(null) }

    val speeds = remember { listOf(0.5f, 1.0f, 1.5f, 2.0f) }

    LaunchedEffect(isPrepared, isPlaying, videoViewRef) {
        while (isActive && isPrepared) {
            val vv = videoViewRef
            if (vv != null) {
                runCatching {
                    positionMs = vv.currentPosition.toLong().coerceAtLeast(0L)
                    if (durationMs <= 0L) durationMs = vv.duration.toLong().coerceAtLeast(0L)
                }
            }
            delay(200L)
        }
    }

    fun applySpeed(speed: Float) {
        playbackSpeed = speed
        val mp = mediaPlayerRef ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            runCatching {
                val params = mp.playbackParams
                params.speed = speed
                mp.playbackParams = params
                if (!isPlaying) mp.pause()
            }
        }
    }

    fun seekBy(deltaMs: Long) {
        val vv = videoViewRef ?: return
        val target = (positionMs + deltaMs).coerceIn(0L, durationMs.coerceAtLeast(1L))
        runCatching {
            vv.seekTo(target.toInt())
            positionMs = target
        }
    }

    fun seekToFraction(fraction: Float) {
        val vv = videoViewRef ?: return
        if (durationMs <= 0L) return
        val target = (durationMs * fraction.coerceIn(0f, 1f)).toLong()
        runCatching {
            vv.seekTo(target.toInt())
            positionMs = target
        }
    }

    fun togglePlay() {
        val vv = videoViewRef ?: return
        if (isPlaying) {
            vv.pause()
            isPlaying = false
        } else {
            vv.start()
            isPlaying = true
            applySpeed(playbackSpeed)
        }
    }

    DisposableEffect(file) {
        onDispose {
            runCatching { videoViewRef?.stopPlayback() }
            mediaPlayerRef = null
            videoViewRef = null
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFF06080D))
            .clickable(onClick = onToggleChrome),
        contentAlignment = Alignment.Center,
    ) {
        if (errorText != null) {
            Text(errorText.orEmpty(), color = DswTheme.colors.danger, fontSize = 14.sp)
        } else {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(aspectRatio.coerceIn(0.4f, 2.6f)),
                contentAlignment = Alignment.Center,
            ) {
                AndroidView(
                    factory = { ctx ->
                        VideoView(ctx).apply {
                            layoutParams = ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT,
                            )
                            setOnPreparedListener { mp ->
                                mediaPlayerRef = mp
                                isPrepared = true
                                mp.isLooping = isLooping
                                val w = mp.videoWidth
                                val h = mp.videoHeight
                                if (w > 0 && h > 0) aspectRatio = w.toFloat() / h.toFloat()
                                durationMs = mp.duration.toLong().coerceAtLeast(0L)
                                onVideoMetaLoaded(w, h, durationMs)
                                start()
                                isPlaying = true
                            }
                            setOnCompletionListener {
                                if (!isLooping) isPlaying = false
                            }
                            setOnErrorListener { _, what, extra ->
                                errorText = "无法播放此视频格式 ($what/$extra)"
                                true
                            }
                            videoViewRef = this
                            if (file.exists() && file.canRead()) {
                                setVideoPath(file.absolutePath)
                            } else {
                                errorText = "视频文件不存在"
                            }
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }

        if (!isPrepared && errorText == null) {
            CircularProgressIndicator(color = Color.White, strokeWidth = 2.5.dp)
        }

        // Liquid Glass Playback Controls Dock
        AnimatedVisibility(
            visible = chromeVisible && isPrepared,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 16.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(24.dp))
                    .background(Color(0xCC121722))
                    .border(0.75.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(24.dp))
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // Thin Liquid Glass Scrubber with Crisp Circular Dot Thumb
                val fraction = if (durationMs > 0L) (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f
                ThinCircularScrubber(
                    progress = fraction,
                    onSeek = { seekToFraction(it) },
                    activeColor = Color(0xFF60A5FA),
                    trackColor = Color.White.copy(alpha = 0.24f),
                    thumbColor = Color.White,
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(formatMediaTime(positionMs), color = Color.White.copy(alpha = 0.85f), fontSize = 11.5.sp)
                    Text(formatMediaTime(durationMs), color = Color.White.copy(alpha = 0.65f), fontSize = 11.5.sp)
                }

                // Transport Controls Row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    // Speed Pill
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.12f))
                            .clickable {
                                val next = speeds[(speeds.indexOf(playbackSpeed) + 1) % speeds.size]
                                applySpeed(next)
                            }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                    ) {
                        Text(
                            text = if (playbackSpeed == 1f) "1.0×" else "${playbackSpeed}×",
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .clickable { seekBy(-10_000L) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Outlined.Replay10, "快退10秒", Modifier.size(22.dp), tint = Color.White)
                        }
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.22f))
                                .border(1.dp, Color.White.copy(alpha = 0.35f), CircleShape)
                                .clickable { togglePlay() },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                contentDescription = if (isPlaying) "暂停" else "播放",
                                modifier = Modifier.size(26.dp),
                                tint = Color.White,
                            )
                        }
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .clickable { seekBy(10_000L) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Outlined.Forward10, "快进10秒", Modifier.size(22.dp), tint = Color.White)
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .clickable {
                                    isMuted = !isMuted
                                    val vol = if (isMuted) 0f else 1f
                                    runCatching { mediaPlayerRef?.setVolume(vol, vol) }
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                if (isMuted) Icons.AutoMirrored.Outlined.VolumeOff else Icons.AutoMirrored.Outlined.VolumeUp,
                                contentDescription = "静音切换",
                                modifier = Modifier.size(19.dp),
                                tint = if (isMuted) Color(0xFFFCA5A5) else Color.White,
                            )
                        }
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .clickable {
                                    isLooping = !isLooping
                                    runCatching { mediaPlayerRef?.isLooping = isLooping }
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                Icons.Outlined.Repeat,
                                contentDescription = "循环播放",
                                modifier = Modifier.size(18.dp),
                                tint = if (isLooping) Color(0xFF60A5FA) else Color.White.copy(alpha = 0.45f),
                            )
                        }
                    }
                }
            }
        }
    }
}

// ============================================================================
// 4. BUILT-IN AUDIO PLAYER (Liquid Glass Acoustic Visualizer + Speed + Seek)
// ============================================================================

@Composable
internal fun InAppAudioPlayerView(
    file: File,
    title: String,
    onDurationLoaded: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val isLight = DswTheme.colors.isLight
    val accent = DswTheme.colors.accent
    var player by remember(file) { mutableStateOf<MediaPlayer?>(null) }
    var isPrepared by remember(file) { mutableStateOf(false) }
    var isPlaying by remember(file) { mutableStateOf(false) }
    var positionMs by remember(file) { mutableLongStateOf(0L) }
    var durationMs by remember(file) { mutableLongStateOf(0L) }
    var speed by remember(file) { mutableFloatStateOf(1f) }
    var errorMsg by remember(file) { mutableStateOf<String?>(null) }
    val speeds = remember { listOf(1.0f, 1.25f, 1.5f, 2.0f) }

    LaunchedEffect(file) {
        val result = withContext(Dispatchers.IO) {
            runCatching {
                MediaPlayer().apply {
                    setDataSource(file.absolutePath)
                    prepare()
                }
            }
        }
        result.onSuccess { mp ->
            player = mp
            isPrepared = true
            durationMs = mp.duration.toLong().coerceAtLeast(0L)
            onDurationLoaded(durationMs)
            mp.setOnCompletionListener {
                isPlaying = false
                positionMs = durationMs
            }
            mp.start()
            isPlaying = true
        }.onFailure { err ->
            errorMsg = "无法解码此音频文件：${err.message}"
        }
    }

    LaunchedEffect(isPrepared, isPlaying, player) {
        while (isActive && isPrepared) {
            player?.let { mp ->
                runCatching { positionMs = mp.currentPosition.toLong().coerceAtLeast(0L) }
            }
            delay(200L)
        }
    }

    DisposableEffect(file) {
        onDispose {
            runCatching {
                player?.stop()
                player?.release()
            }
            player = null
        }
    }

    val waveAnim = rememberInfiniteTransition(label = "audio-bars")
    val wavePhase by waveAnim.animateFloat(
        initialValue = 0f,
        targetValue = (Math.PI * 2).toFloat(),
        animationSpec = infiniteRepeatable(tween(1400, easing = LinearEasing), RepeatMode.Restart),
        label = "audio-phase",
    )

    Box(
        modifier = modifier.fillMaxSize().padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        val cardBg = if (isLight) Color.White.copy(alpha = 0.80f) else Color.White.copy(alpha = 0.08f)
        val cardBorder = if (isLight) Color.White.copy(alpha = 0.92f) else Color.White.copy(alpha = 0.16f)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 420.dp)
                .clip(RoundedCornerShape(28.dp))
                .background(cardBg)
                .border(1.dp, cardBorder, RoundedCornerShape(28.dp))
                .padding(horizontal = 24.dp, vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            // Acoustic Emblem + Live Equalizer Bars
            Box(
                modifier = Modifier
                    .size(92.dp)
                    .clip(RoundedCornerShape(26.dp))
                    .background(Brush.linearGradient(listOf(accent, Color(0xFF7C3AED)))),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Outlined.MusicNote, null, Modifier.size(44.dp), tint = Color.White)
            }

            // 9-bar animated equalizer
            Row(
                modifier = Modifier.height(28.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                for (i in 0 until 9) {
                    val hFraction = if (isPlaying) {
                        0.28f + 0.72f * kotlin.math.abs(kotlin.math.sin((wavePhase + i * 0.65f).toDouble())).toFloat()
                    } else {
                        0.22f
                    }
                    Box(
                        modifier = Modifier
                            .width(4.dp)
                            .fillMaxHeight(hFraction)
                            .clip(CircleShape)
                            .background(accent.copy(alpha = if (isPlaying) 0.85f else 0.32f)),
                    )
                }
            }

            Text(
                text = title,
                color = DswTheme.colors.labelPrimary,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )

            if (errorMsg != null) {
                Text(errorMsg.orEmpty(), color = DswTheme.colors.danger, fontSize = 13.sp)
            } else if (!isPrepared) {
                CircularProgressIndicator(color = accent, strokeWidth = 2.dp, modifier = Modifier.size(26.dp))
            } else {
                val frac = if (durationMs > 0L) (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f
                ThinCircularScrubber(
                    progress = frac,
                    onSeek = { p ->
                        val ms = (durationMs * p.coerceIn(0f, 1f)).toInt()
                        runCatching { player?.seekTo(ms); positionMs = ms.toLong() }
                    },
                    activeColor = accent,
                    trackColor = DswTheme.colors.labelTertiary.copy(alpha = 0.25f),
                    thumbColor = accent,
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(formatMediaTime(positionMs), color = DswTheme.colors.labelSecondary, fontSize = 12.sp)
                    Text(formatMediaTime(durationMs), color = DswTheme.colors.labelSecondary, fontSize = 12.sp)
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceEvenly,
                ) {
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(accent.copy(alpha = 0.14f))
                            .clickable {
                                val next = speeds[(speeds.indexOf(speed) + 1) % speeds.size]
                                speed = next
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                                    runCatching {
                                        player?.let { mp ->
                                            val p = mp.playbackParams
                                            p.speed = next
                                            mp.playbackParams = p
                                            if (!isPlaying) mp.pause()
                                        }
                                    }
                                }
                            }
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                    ) {
                        Text("${speed}×", color = accent, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                    }

                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .clickable {
                                val targetMs = (positionMs - 10_000L).coerceAtLeast(0L).toInt()
                                runCatching { player?.seekTo(targetMs); positionMs = targetMs.toLong() }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Outlined.Replay10, "快退10秒", Modifier.size(22.dp), tint = DswTheme.colors.labelPrimary)
                    }

                    Box(
                        modifier = Modifier
                            .size(56.dp)
                            .clip(CircleShape)
                            .background(accent)
                            .clickable {
                                player?.let { mp ->
                                    if (isPlaying) {
                                        mp.pause()
                                        isPlaying = false
                                    } else {
                                        mp.start()
                                        isPlaying = true
                                    }
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                            contentDescription = if (isPlaying) "暂停" else "播放",
                            modifier = Modifier.size(28.dp),
                            tint = Color.White,
                        )
                    }

                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .clickable {
                                val targetMs = (positionMs + 10_000L).coerceAtMost(durationMs).toInt()
                                runCatching { player?.seekTo(targetMs); positionMs = targetMs.toLong() }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Outlined.Forward10, "快进10秒", Modifier.size(22.dp), tint = DswTheme.colors.labelPrimary)
                    }
                }
            }
        }
    }
}

// Shared thin 4dp track + crisp circular dot scrubber (tappable & draggable)
@Composable
private fun ThinCircularScrubber(
    progress: Float,
    onSeek: (Float) -> Unit,
    activeColor: Color,
    trackColor: Color,
    thumbColor: Color,
    modifier: Modifier = Modifier,
) {
    val clamped = progress.coerceIn(0f, 1f)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(26.dp)
            .pointerInput(Unit) {
                detectTapGestures { pos ->
                    if (size.width > 0) onSeek((pos.x / size.width.toFloat()).coerceIn(0f, 1f))
                }
            }
            .pointerInput(Unit) {
                detectDragGestures { change, _ ->
                    change.consume()
                    if (size.width > 0) onSeek((change.position.x / size.width.toFloat()).coerceIn(0f, 1f))
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxWidth().height(20.dp)) {
            val trackH = 4.dp.toPx()
            val cy = size.height / 2f
            val r = trackH / 2f
            drawRoundRect(
                color = trackColor,
                topLeft = Offset(0f, cy - r),
                size = Size(size.width, trackH),
                cornerRadius = CornerRadius(r, r),
            )
            val activeW = (size.width * clamped).coerceIn(0f, size.width)
            if (activeW > 0f) {
                drawRoundRect(
                    color = activeColor,
                    topLeft = Offset(0f, cy - r),
                    size = Size(activeW, trackH),
                    cornerRadius = CornerRadius(r, r),
                )
            }
            val thumbRadius = 6.5.dp.toPx()
            val cx = activeW.coerceIn(thumbRadius, (size.width - thumbRadius).coerceAtLeast(thumbRadius))
            drawCircle(color = activeColor.copy(alpha = 0.28f), radius = thumbRadius + 3.dp.toPx(), center = Offset(cx, cy))
            drawCircle(color = thumbColor, radius = thumbRadius, center = Offset(cx, cy))
        }
    }
}

// ============================================================================
// 5. BUILT-IN NATIVE PDF READER (android.graphics.pdf.PdfRenderer)
// ============================================================================

@Composable
internal fun InAppPdfViewerView(
    file: File,
    onPageInfo: (currentPage: Int, totalPages: Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val accent = DswTheme.colors.accent
    var pfd by remember(file) { mutableStateOf<ParcelFileDescriptor?>(null) }
    var renderer by remember(file) { mutableStateOf<PdfRenderer?>(null) }
    var pageCount by remember(file) { mutableIntStateOf(0) }
    var errorMsg by remember(file) { mutableStateOf<String?>(null) }
    var zoomFactor by remember(file) { mutableFloatStateOf(1f) }
    val listState = rememberLazyListState()
    val renderMutex = remember(file) { Any() }

    LaunchedEffect(file) {
        val opened = withContext(Dispatchers.IO) {
            runCatching {
                val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
                val pdf = PdfRenderer(descriptor)
                descriptor to pdf
            }
        }
        opened.onSuccess { (descriptor, pdf) ->
            pfd = descriptor
            renderer = pdf
            pageCount = pdf.pageCount
            if (pdf.pageCount > 0) onPageInfo(1, pdf.pageCount)
        }.onFailure { err ->
            errorMsg = "无法解析 PDF 文件：${err.message}"
        }
    }

    DisposableEffect(file) {
        onDispose {
            synchronized(renderMutex) {
                runCatching { renderer?.close() }
                runCatching { pfd?.close() }
                renderer = null
                pfd = null
            }
        }
    }

    val currentPage by remember {
        derivedStateOf { (listState.firstVisibleItemIndex + 1).coerceAtLeast(1) }
    }
    LaunchedEffect(currentPage, pageCount) {
        if (pageCount > 0) onPageInfo(currentPage.coerceAtMost(pageCount), pageCount)
    }

    Box(modifier = modifier.fillMaxSize()) {
        when {
            errorMsg != null -> {
                Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                    Text(errorMsg.orEmpty(), color = DswTheme.colors.danger, fontSize = 14.sp)
                }
            }
            renderer == null -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = accent, strokeWidth = 2.5.dp)
                }
            }
            pageCount == 0 -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("空白 PDF 文档", color = DswTheme.colors.labelSecondary)
                }
            }
            else -> {
                val activePdf = renderer!!
                val hScroll = rememberScrollState()
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    val pageWidthDp = maxWidth * zoomFactor
                    val targetPxWidth = with(LocalDensity.current) {
                        (maxWidth * 1.8f).roundToPx().coerceIn(720, 1800)
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .then(if (zoomFactor > 1.01f) Modifier.horizontalScroll(hScroll) else Modifier),
                    ) {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.width(pageWidthDp).fillMaxHeight(),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            items(pageCount) { pageIndex ->
                                PdfPageTile(
                                    renderer = activePdf,
                                    renderMutex = renderMutex,
                                    pageIndex = pageIndex,
                                    targetWidthPx = targetPxWidth,
                                )
                            }
                        }
                    }
                }

                // Floating Liquid Glass Page + Zoom Pill
                val isLight = DswTheme.colors.isLight
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 16.dp)
                        .clip(CircleShape)
                        .background(if (isLight) Color(0xECF7FAFF) else Color(0xE6141A26))
                        .border(
                            0.75.dp,
                            if (isLight) Color.White.copy(alpha = 0.90f) else Color.White.copy(alpha = 0.18f),
                            CircleShape,
                        )
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        Icons.Outlined.ZoomOut,
                        contentDescription = "缩小",
                        modifier = Modifier
                            .size(18.dp)
                            .clickable { zoomFactor = (zoomFactor - 0.35f).coerceAtLeast(1f) },
                        tint = DswTheme.colors.labelPrimary,
                    )
                    Text(
                        text = "$currentPage / $pageCount · ${(zoomFactor * 100).toInt()}%",
                        color = DswTheme.colors.labelPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Icon(
                        Icons.Outlined.ZoomIn,
                        contentDescription = "放大",
                        modifier = Modifier
                            .size(18.dp)
                            .clickable { zoomFactor = (zoomFactor + 0.35f).coerceAtMost(2.05f) },
                        tint = DswTheme.colors.labelPrimary,
                    )
                }
            }
        }
    }
}

@Composable
private fun PdfPageTile(
    renderer: PdfRenderer,
    renderMutex: Any,
    pageIndex: Int,
    targetWidthPx: Int,
) {
    val bitmap by produceState<Bitmap?>(initialValue = null, renderer, pageIndex, targetWidthPx) {
        value = withContext(Dispatchers.IO) {
            synchronized(renderMutex) {
                runCatching {
                    renderer.openPage(pageIndex).use { page ->
                        val ratio = page.height.toFloat() / page.width.coerceAtLeast(1).toFloat()
                        val w = targetWidthPx
                        val h = (w * ratio).toInt().coerceIn(200, 3200)
                        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                        AndroidCanvas(bmp).drawColor(AndroidColor.WHITE)
                        page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        bmp
                    }
                }.getOrNull()
            }
        }
    }

    val shape = RoundedCornerShape(14.dp)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Color.White)
            .border(0.75.dp, Color(0xFF0F172A).copy(alpha = 0.08f), shape),
        contentAlignment = Alignment.Center,
    ) {
        val rendered = bitmap
        if (rendered != null) {
            Image(
                bitmap = rendered.asImageBitmap(),
                contentDescription = "PDF 第 ${pageIndex + 1} 页",
                contentScale = ContentScale.FillWidth,
                modifier = Modifier.fillMaxWidth(),
            )
        } else {
            Box(
                modifier = Modifier.fillMaxWidth().height(340.dp),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(22.dp))
            }
        }
    }
}

// ============================================================================
// 6. BUILT-IN MARKDOWN, CSV TABLE, CODE/TEXT, ZIP ARCHIVE & FALLBACK VIEWERS
// ============================================================================

@Composable
internal fun InAppMarkdownViewerView(
    file: File,
    onTextLoaded: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val content by produceState<Result<String>?>(initialValue = null, file) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                require(file.length() <= 2 * 1024 * 1024L) { "文档超过 2 MB，请使用源码或外部应用查看" }
                file.readText()
            }
        }
    }

    val loaded = content
    when {
        loaded == null -> Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(strokeWidth = 2.5.dp)
        }
        loaded.isFailure -> Box(modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
            Text(loaded.exceptionOrNull()?.message ?: "读取失败", color = DswTheme.colors.danger)
        }
        else -> {
            val md = loaded.getOrThrow()
            LaunchedEffect(md) { onTextLoaded(md) }
            val isLight = DswTheme.colors.isLight
            val cardBg = if (isLight) Color.White.copy(alpha = 0.84f) else Color.White.copy(alpha = 0.06f)
            val cardBorder = if (isLight) Color(0xFF0F172A).copy(alpha = 0.07f) else Color.White.copy(alpha = 0.11f)
            Column(
                modifier = modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(14.dp),
            ) {
                SelectionContainer {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(20.dp))
                            .background(cardBg)
                            .border(0.75.dp, cardBorder, RoundedCornerShape(20.dp))
                            .padding(18.dp),
                    ) {
                        Markdown(
                            content = md,
                            typography = markdownTypography(
                                h1 = MaterialTheme.typography.headlineMedium.copy(color = DswTheme.colors.labelPrimary),
                                h2 = MaterialTheme.typography.headlineSmall.copy(color = DswTheme.colors.labelPrimary),
                                h3 = MaterialTheme.typography.titleLarge.copy(color = DswTheme.colors.labelPrimary),
                                text = MaterialTheme.typography.bodyMedium.copy(
                                    color = DswTheme.colors.labelPrimary,
                                    lineHeight = 23.sp,
                                ),
                                paragraph = MaterialTheme.typography.bodyMedium.copy(
                                    color = DswTheme.colors.labelPrimary,
                                    lineHeight = 23.sp,
                                ),
                                code = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                inlineCode = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }
}

private fun parseDelimitedRows(text: String, delimiter: Char, maxRows: Int = 500): List<List<String>> {
    val rows = mutableListOf<List<String>>()
    val row = mutableListOf<String>()
    val cell = StringBuilder()
    var inQuotes = false
    var i = 0
    while (i < text.length && rows.size < maxRows) {
        val ch = text[i]
        when {
            inQuotes -> {
                if (ch == '"') {
                    if (i + 1 < text.length && text[i + 1] == '"') {
                        cell.append('"')
                        i++
                    } else {
                        inQuotes = false
                    }
                } else {
                    cell.append(ch)
                }
            }
            ch == '"' -> inQuotes = true
            ch == delimiter -> {
                row += cell.toString()
                cell.clear()
            }
            ch == '\n' -> {
                row += cell.toString().trimEnd('\r')
                cell.clear()
                if (row.any { it.isNotEmpty() }) rows += row.toList()
                row.clear()
            }
            else -> cell.append(ch)
        }
        i++
    }
    if (rows.size < maxRows && (cell.isNotEmpty() || row.isNotEmpty())) {
        row += cell.toString().trimEnd('\r')
        if (row.any { it.isNotEmpty() }) rows += row.toList()
    }
    return rows
}

@Composable
internal fun InAppTableViewerView(
    file: File,
    onMetaLoaded: (rows: Int, cols: Int, rawText: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val parsed by produceState<Result<Pair<String, List<List<String>>>>?>(initialValue = null, file) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                require(file.length() <= 3 * 1024 * 1024L) { "表格文件超过 3 MB" }
                val raw = file.readText()
                val delimiter = if (file.extension.equals("tsv", ignoreCase = true)) '\t' else ','
                raw to parseDelimitedRows(raw, delimiter)
            }
        }
    }
    val res = parsed
    when {
        res == null -> Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(strokeWidth = 2.5.dp)
        }
        res.isFailure -> Box(modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
            Text(res.exceptionOrNull()?.message ?: "解析失败", color = DswTheme.colors.danger)
        }
        else -> {
            val (raw, rows) = res.getOrThrow()
            val colCount = rows.maxOfOrNull { it.size } ?: 0
            LaunchedEffect(rows.size, colCount) { onMetaLoaded(rows.size, colCount, raw) }
            if (rows.isEmpty()) {
                Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("空表格文件", color = DswTheme.colors.labelSecondary)
                }
                return
            }
            val isLight = DswTheme.colors.isLight
            val headerBg = if (isLight) DswTheme.colors.accent.copy(alpha = 0.12f) else DswTheme.colors.accent.copy(alpha = 0.22f)
            val zebraBg = if (isLight) Color(0xFF0F172A).copy(alpha = 0.03f) else Color.White.copy(alpha = 0.04f)
            val borderColor = if (isLight) Color(0xFF0F172A).copy(alpha = 0.09f) else Color.White.copy(alpha = 0.11f)
            val hScroll = rememberScrollState()

            Box(
                modifier = modifier
                    .fillMaxSize()
                    .padding(12.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(if (isLight) Color.White.copy(alpha = 0.85f) else Color.White.copy(alpha = 0.05f))
                    .border(0.75.dp, borderColor, RoundedCornerShape(18.dp))
                    .horizontalScroll(hScroll),
            ) {
                LazyColumn(modifier = Modifier.fillMaxHeight()) {
                    itemsIndexed(rows) { rowIndex, cells ->
                        val bg = when {
                            rowIndex == 0 -> headerBg
                            rowIndex % 2 == 0 -> zebraBg
                            else -> Color.Transparent
                        }
                        Row(modifier = Modifier.background(bg)) {
                            for (c in 0 until colCount) {
                                Text(
                                    text = cells.getOrNull(c).orEmpty(),
                                    color = DswTheme.colors.labelPrimary,
                                    fontSize = if (rowIndex == 0) 13.sp else 12.5.sp,
                                    fontWeight = if (rowIndex == 0) FontWeight.SemiBold else FontWeight.Normal,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .width(142.dp)
                                        .padding(horizontal = 12.dp, vertical = 9.dp),
                                )
                            }
                        }
                        HorizontalDivider(color = borderColor, thickness = 0.5.dp)
                    }
                }
            }
        }
    }
}

@Composable
internal fun InAppCodeTextViewerView(
    file: File,
    softWrap: Boolean,
    onTextLoaded: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val result by produceState<Result<String>?>(initialValue = null, file) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                require(file.length() <= 2 * 1024 * 1024L) { "文件超过 2 MB，暂不支持全文源码预览" }
                file.readText().also { require('\u0000' !in it) { "此文件为二进制格式，无法以文本预览" } }
            }
        }
    }
    val loaded = result
    when {
        loaded == null -> Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(strokeWidth = 2.5.dp)
        }
        loaded.isFailure -> Box(modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
            Text(loaded.exceptionOrNull()?.message ?: "读取失败", color = DswTheme.colors.danger)
        }
        else -> {
            val raw = loaded.getOrThrow()
            LaunchedEffect(raw) { onTextLoaded(raw) }
            val lines = remember(raw) { raw.lines() }
            val isLight = DswTheme.colors.isLight
            val cardBg = if (isLight) Color.White.copy(alpha = 0.84f) else Color(0xFF0D1119)
            val cardBorder = if (isLight) Color(0xFF0F172A).copy(alpha = 0.08f) else Color.White.copy(alpha = 0.11f)
            val gutterColor = DswTheme.colors.labelTertiary.copy(alpha = 0.65f)
            val hScroll = rememberScrollState()

            SelectionContainer {
                LazyColumn(
                    modifier = modifier
                        .fillMaxSize()
                        .padding(12.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(cardBg)
                        .border(0.75.dp, cardBorder, RoundedCornerShape(18.dp))
                        .then(if (!softWrap) Modifier.horizontalScroll(hScroll) else Modifier),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
                ) {
                    itemsIndexed(lines) { index, line ->
                        Row(
                            modifier = Modifier.padding(vertical = 1.5.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                text = (index + 1).toString().padStart(4, ' '),
                                color = gutterColor,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.5.sp,
                                lineHeight = 19.sp,
                            )
                            Text(
                                text = line,
                                color = DswTheme.colors.labelPrimary,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 12.5.sp,
                                lineHeight = 19.sp,
                                softWrap = softWrap,
                            )
                        }
                    }
                }
            }
        }
    }
}

private data class ArchiveEntryRow(
    val name: String,
    val isDir: Boolean,
    val sizeBytes: Long,
)

@Composable
internal fun InAppArchiveViewerView(
    file: File,
    onCountLoaded: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val entriesResult by produceState<Result<List<ArchiveEntryRow>>?>(initialValue = null, file) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                ZipFile(file).use { zip ->
                    val list = mutableListOf<ArchiveEntryRow>()
                    val e = zip.entries()
                    while (e.hasMoreElements() && list.size < 600) {
                        val item = e.nextElement()
                        list += ArchiveEntryRow(
                            name = item.name,
                            isDir = item.isDirectory,
                            sizeBytes = item.size.coerceAtLeast(0L),
                        )
                    }
                    list.sortedWith(compareBy<ArchiveEntryRow> { !it.isDir }.thenBy { it.name })
                }
            }
        }
    }
    val res = entriesResult
    when {
        res == null -> Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(strokeWidth = 2.5.dp)
        }
        res.isFailure -> Box(modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
            Text("无法解析压缩包：${res.exceptionOrNull()?.message}", color = DswTheme.colors.danger)
        }
        else -> {
            val entries = res.getOrThrow()
            LaunchedEffect(entries.size) { onCountLoaded(entries.size) }
            val isLight = DswTheme.colors.isLight
            val cardBg = if (isLight) Color.White.copy(alpha = 0.82f) else Color.White.copy(alpha = 0.06f)
            val cardBorder = if (isLight) Color(0xFF0F172A).copy(alpha = 0.08f) else Color.White.copy(alpha = 0.11f)
            LazyColumn(
                modifier = modifier
                    .fillMaxSize()
                    .padding(12.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(cardBg)
                    .border(0.75.dp, cardBorder, RoundedCornerShape(20.dp)),
                contentPadding = PaddingValues(vertical = 8.dp),
            ) {
                itemsIndexed(entries) { idx, item ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(
                            imageVector = if (item.isDir) Icons.Outlined.Folder else Icons.Outlined.Description,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                            tint = if (item.isDir) Color(0xFFF59E0B) else DswTheme.colors.accent,
                        )
                        Text(
                            text = item.name,
                            color = DswTheme.colors.labelPrimary,
                            fontSize = 13.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (!item.isDir && item.sizeBytes > 0L) {
                            Text(
                                text = formatViewerFileSize(item.sizeBytes),
                                color = DswTheme.colors.labelSecondary,
                                fontSize = 11.5.sp,
                            )
                        }
                    }
                    if (idx < entries.lastIndex) {
                        HorizontalDivider(
                            color = cardBorder,
                            thickness = 0.5.dp,
                            modifier = Modifier.padding(start = 46.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun InAppUnsupportedViewerView(
    file: File,
    displayName: String,
    onSave: () -> Unit,
    onShare: () -> Unit,
    onOpenExternal: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isLight = DswTheme.colors.isLight
    val cardBg = if (isLight) Color.White.copy(alpha = 0.82f) else Color.White.copy(alpha = 0.07f)
    val cardBorder = if (isLight) Color.White.copy(alpha = 0.90f) else Color.White.copy(alpha = 0.14f)
    Box(modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 380.dp)
                .clip(RoundedCornerShape(26.dp))
                .background(cardBg)
                .border(1.dp, cardBorder, RoundedCornerShape(26.dp))
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(Icons.Outlined.Inventory2, null, Modifier.size(46.dp), tint = DswTheme.colors.accent)
            Text(
                text = displayName,
                color = DswTheme.colors.labelPrimary,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
            )
            Text(
                text = "此文件格式暂不支持应用内直接渲染，可保存、分享或使用本机应用打开。",
                color = DswTheme.colors.labelSecondary,
                fontSize = 13.sp,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(4.dp))
            DswGlassButton(
                onClick = onOpenExternal,
                variant = GlassVariant.TINTED,
                modifier = Modifier.fillMaxWidth().height(44.dp),
            ) {
                Icon(Icons.AutoMirrored.Outlined.OpenInNew, null, Modifier.size(17.dp))
                Text("用外部应用打开", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                DswGlassButton(
                    onClick = onSave,
                    modifier = Modifier.weight(1f).height(42.dp),
                ) {
                    Icon(Icons.Outlined.Download, null, Modifier.size(16.dp))
                    Text("保存", fontSize = 13.sp)
                }
                DswGlassButton(
                    onClick = onShare,
                    modifier = Modifier.weight(1f).height(42.dp),
                ) {
                    Icon(Icons.Outlined.Share, null, Modifier.size(16.dp))
                    Text("分享", fontSize = 13.sp)
                }
            }
        }
    }
}
