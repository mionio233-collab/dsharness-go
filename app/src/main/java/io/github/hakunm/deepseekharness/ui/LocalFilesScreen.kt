package io.github.hakunm.deepseekharness.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.provider.OpenableColumns
import android.util.LruCache
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.launch
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Slideshow
import androidx.compose.material.icons.outlined.TableChart
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.hakunm.deepseekharness.local.*
import io.github.hakunm.deepseekharness.shared.design.GlassTier
import io.github.hakunm.deepseekharness.shared.design.GlassVariant
import io.github.hakunm.deepseekharness.ui.glass.DswGlassButton
import io.github.hakunm.deepseekharness.ui.glass.DswGlassIconButton
import io.github.hakunm.deepseekharness.ui.glass.DswGlassSurface
import io.github.hakunm.deepseekharness.ui.theme.DswTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Local file paths and web subresources stay inside the selected workspace. */
internal fun workspaceFile(root: File, path: String): File? = runCatching {
    val base = root.canonicalFile
    File(base, path).canonicalFile.takeIf { it == base || it.path.startsWith(base.path + File.separator) }
}.getOrNull()

private fun formatFileSizeBytes(bytes: Long): String = when {
    bytes < 1024L -> "$bytes B"
    bytes < 1024L * 1024L -> "${bytes / 1024L} KB"
    bytes < 1024L * 1024L * 1024L -> String.format(Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024.0))
    else -> String.format(Locale.ROOT, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
}

private val workspaceThumbCache = LruCache<String, Bitmap>(48)

private fun isBitmapThumbnailCandidate(entry: File): Boolean =
    !entry.isDirectory && entry.extension.lowercase(Locale.ROOT) in setOf("png", "jpg", "jpeg", "webp", "gif", "bmp")

private fun decodeWorkspaceThumbnail(entry: File, maxPx: Int = 120): Bitmap? {
    val key = "${entry.absolutePath}:${entry.lastModified()}:${entry.length()}"
    workspaceThumbCache.get(key)?.let { return it }
    return runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(entry.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= maxPx && bounds.outHeight / (sample * 2) >= maxPx) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        BitmapFactory.decodeFile(entry.absolutePath, opts)?.also { workspaceThumbCache.put(key, it) }
    }.getOrNull()
}

private fun fileBadgeStyle(entry: File, accent: Color): Pair<ImageVector, Color> {
    if (entry.isDirectory) return Icons.Outlined.Folder to Color(0xFFF59E0B)
    return when (entry.extension.lowercase(Locale.ROOT)) {
        "doc", "docx", "rtf", "odt" -> Icons.Outlined.Description to Color(0xFF2563EB)
        "xls", "xlsx", "csv", "tsv", "numbers" -> Icons.Outlined.TableChart to Color(0xFF22C55E)
        "ppt", "pptx", "key" -> Icons.Outlined.Slideshow to Color(0xFFF97316)
        "pdf" -> Icons.Outlined.PictureAsPdf to Color(0xFFEF4444)
        "html", "htm" -> Icons.Outlined.Language to Color(0xFF3B82F6)
        "png", "jpg", "jpeg", "webp", "gif", "bmp", "svg" -> Icons.Outlined.Image to Color(0xFFEC4899)
        "mp4", "mov", "mkv", "webm", "avi" -> Icons.Outlined.Movie to Color(0xFF8B5CF6)
        "mp3", "wav", "m4a", "aac", "ogg", "flac" -> Icons.Outlined.MusicNote to Color(0xFF14B8A6)
        "kt", "java", "py", "js", "ts", "tsx", "jsx", "json", "xml", "yaml", "yml", "md", "css", "sh", "sql" ->
            Icons.Outlined.Code to Color(0xFF6366F1)
        else -> Icons.Outlined.Description to accent
    }
}

@Composable
internal fun LocalFilesScreen(
    local: LocalModeController,
    onBack: (() -> Unit)? = null,
) {
    val colors = DswTheme.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val root = remember(local) { local.sandboxRoot.canonicalFile.apply { mkdirs() } }
    val inAppViewer = io.github.hakunm.deepseekharness.ui.viewer.LocalInAppViewer.current
    var path by remember(root) { mutableStateOf("") }
    var selectedImage by remember { mutableStateOf<LocalAttachment?>(null) }
    var importStatus by remember { mutableStateOf<String?>(null) }
    val workspace = path.takeIf { it.isNotBlank() && !it.contains(File.separator) }

    // 收集所有媒体附件：图片、视频、音频
    val mediaAttachments = remember(local.sessions, local.messages, local.currentId, path) {
        val sessions = local.sessions.filter { it.workspace == workspace }
        sessions.flatMap { session ->
            val messages = if (session.id == local.currentId) local.messages else session.messages
            var prompt = ""
            messages.flatMap { message ->
                if (message.role == "user") prompt = message.content
                if (message.role == "assistant") {
                    message.attachments.filter { it.isImage || it.isVideo || it.isAudio }.map {
                        it.copy(name = if (it.isImage) imageDisplayName(it.name, prompt) else it.name)
                    }
                } else emptyList()
            }
        }.distinctBy { it.localPath }
    }

    var selected by remember(root) { mutableStateOf<File?>(null) }
    var source by remember(selected) { mutableStateOf(false) }
    var refresh by remember { mutableIntStateOf(0) }
    var entries by remember(root) { mutableStateOf<List<File>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var directoryError by remember { mutableStateOf<String?>(null) }
    val dir = if (path.isBlank()) root else workspaceFile(root, path) ?: root
    var importTargetDir by remember { mutableStateOf<File?>(null) }

    val importFileLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val destDir = importTargetDir ?: return@rememberLauncherForActivityResult
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            val fileName = runCatching {
                context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) c.getString(0) else null
                }
            }.getOrNull()?.takeIf { it.isNotBlank() } ?: "imported-${System.currentTimeMillis()}"
            runCatching {
                SafeFileImporter.importUri(
                    context = context,
                    uri = uri,
                    destDir = destDir,
                    preferredFileName = fileName,
                    policy = SafeFileImportPolicy.SAVE_AS_UNIQUE_COPY,
                )
            }.fold(
                onSuccess = { res ->
                    importStatus = if (res.wasSameFile) "已在当前目录：${res.destination.name}" else "已导入：${res.destination.name}"
                    refresh++
                },
                onFailure = { err ->
                    importStatus = "导入失败：${err.message}"
                },
            )
        }
    }

    fun navigateUp() {
        when {
            selectedImage != null -> selectedImage = null
            selected != null -> selected = null
            path.isNotBlank() -> {
                path = dir.parentFile?.takeIf { it.path.startsWith(root.path) }?.relativeTo(root)?.path.orEmpty()
            }
            else -> onBack?.invoke()
        }
    }

    BackHandler(enabled = selectedImage != null || selected != null || path.isNotBlank()) {
        navigateUp()
    }

    LaunchedEffect(root, path, refresh, local.busy, local.workspaces) {
        // Clear stale rows immediately on directory switch to prevent clicking/acting on previous folder items.
        entries = emptyList()
        loading = true
        val capturedDir = dir
        try {
            entries = withContext(Dispatchers.IO) {
                val children = capturedDir.listFiles() ?: error("无法读取目录：${capturedDir.name}")
                children.filter { child ->
                    val canonical = child.canonicalFile
                    canonical.path.startsWith(root.path + File.separator)
                }.sortedWith(compareBy<File> { !it.isDirectory }.thenBy { it.name.lowercase(Locale.ROOT) })
            }
            directoryError = null
        } catch (failure: Exception) {
            directoryError = failure.message
        } finally {
            loading = false
        }
    }

    val dateFormatter = remember { SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.ROOT) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 18.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Liquid Glass Header Bar
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            DswGlassIconButton(
                icon = Icons.AutoMirrored.Outlined.ArrowBack,
                contentDescription = "返回",
                onClick = ::navigateUp,
            )
            Column(Modifier.weight(1f)) {
                Text(
                    text = selected?.name ?: if (path.isBlank()) "工作区文件" else dir.name,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.labelPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (selected == null && selectedImage == null) {
                DswGlassIconButton(
                    icon = Icons.Outlined.UploadFile,
                    contentDescription = "导入文件",
                    onClick = {
                        importTargetDir = dir
                        importFileLauncher.launch(arrayOf("*/*"))
                    },
                )
            }
            DswGlassIconButton(
                icon = Icons.Outlined.Refresh,
                contentDescription = "刷新",
                onClick = { refresh++ },
            )
        }

        importStatus?.let { msg ->
            Text(msg, style = MaterialTheme.typography.bodySmall, color = colors.accent)
        }

        // Frosted Breadcrumb Pill
        DswGlassSurface(
            modifier = Modifier.fillMaxWidth(),
            tier = GlassTier.PILL,
            cornerRadius = 14.dp,
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.FolderOpen,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = colors.accent,
                )
                Text(
                    text = if (path.isBlank()) "本机沙箱" else "本机沙箱 / ${path.replace(File.separator, " / ")}",
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.labelSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (path.isNotBlank() && selected == null && selectedImage == null) {
                    Row(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(colors.accent.copy(alpha = 0.12f))
                            .clickable {
                                path = dir.parentFile?.takeIf { it.path.startsWith(root.path) }?.relativeTo(root)?.path.orEmpty()
                            }
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.ArrowUpward,
                            contentDescription = "上级目录",
                            modifier = Modifier.size(13.dp),
                            tint = colors.accent,
                        )
                        Text(
                            text = "上级",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            color = colors.accent,
                        )
                    }
                }
            }
        }

        local.error?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }

        val file = selected
        if (selectedImage != null) {
            ConversationAttachments(listOfNotNull(selectedImage))
            Spacer(Modifier.weight(1f))
        } else if (file == null) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                if (loading && entries.isEmpty()) {
                    DswGlassSurface(
                        modifier = Modifier.fillMaxWidth(),
                        tier = GlassTier.CARD,
                        cornerRadius = 20.dp,
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(20.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = colors.accent,
                            )
                            Text(
                                "正在读取工作区目录…",
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.labelSecondary,
                            )
                        }
                    }
                }

                directoryError?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }

                if (!loading && directoryError == null && entries.isEmpty() && mediaAttachments.isEmpty()) {
                    DswGlassSurface(
                        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                        tier = GlassTier.CARD,
                        cornerRadius = 22.dp,
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 34.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(54.dp)
                                    .clip(CircleShape)
                                    .background(colors.accent.copy(alpha = 0.12f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.FolderOpen,
                                    contentDescription = null,
                                    modifier = Modifier.size(26.dp),
                                    tint = colors.accent,
                                )
                            }
                            Text(
                                text = "此文件夹暂无文件",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.labelPrimary,
                            )
                            Text(
                                text = "模型交付的网页、代码、文档或图片会自动保存在工作区中",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.labelSecondary,
                            )
                        }
                    }
                }

                if (entries.isNotEmpty()) {
                    DswGlassSurface(
                        modifier = Modifier.fillMaxWidth(),
                        tier = GlassTier.CARD,
                        cornerRadius = 20.dp,
                    ) {
                        Column(Modifier.fillMaxWidth()) {
                            entries.forEachIndexed { index, entry ->
                                val date = dateFormatter.format(Date(entry.lastModified()))
                                val (icon, badgeTint) = fileBadgeStyle(entry, colors.accent)
                                val subtitle = if (entry.isDirectory) {
                                    "文件夹 · $date"
                                } else {
                                    "${formatFileSizeBytes(entry.length())} · $date"
                                }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            if (entry.isDirectory) {
                                                path = entry.relativeTo(root).path
                                            } else if (entry.name.endsWith(".dshgo.json", ignoreCase = true)) {
                                                selected = entry
                                            } else {
                                                val wsRoot = entry.relativeTo(root).path.substringBefore(File.separator, "")
                                                    .takeIf { it.isNotBlank() && File(root, it).isDirectory }
                                                    ?.let { File(root, it) }
                                                inAppViewer.openFile(
                                                    file = entry,
                                                    displayName = entry.name,
                                                    mimeType = deliveryMime(entry),
                                                    workspaceRoot = wsRoot ?: root,
                                                )
                                            }
                                        }
                                        .padding(horizontal = 14.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    val thumb by produceState<Bitmap?>(null, entry.absolutePath, entry.lastModified()) {
                                        value = if (isBitmapThumbnailCandidate(entry)) {
                                            withContext(Dispatchers.IO) { decodeWorkspaceThumbnail(entry) }
                                        } else {
                                            null
                                        }
                                    }
                                    val loadedThumb = thumb
                                    if (loadedThumb != null) {
                                        Image(
                                            bitmap = loadedThumb.asImageBitmap(),
                                            contentDescription = entry.name,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier
                                                .size(42.dp)
                                                .clip(RoundedCornerShape(12.dp))
                                                .border(
                                                    0.6.dp,
                                                    colors.labelPrimary.copy(alpha = 0.08f),
                                                    RoundedCornerShape(12.dp),
                                                ),
                                        )
                                    } else {
                                        Box(
                                            modifier = Modifier
                                                .size(42.dp)
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(badgeTint.copy(alpha = if (colors.isLight) 0.14f else 0.22f)),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Icon(
                                                imageVector = icon,
                                                contentDescription = null,
                                                modifier = Modifier.size(22.dp),
                                                tint = badgeTint,
                                            )
                                        }
                                    }
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(
                                            text = entry.name,
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Medium,
                                            color = colors.labelPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = subtitle,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = colors.labelSecondary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                                        contentDescription = "打开",
                                        modifier = Modifier.size(18.dp),
                                        tint = colors.labelCaption,
                                    )
                                }
                                if (index < entries.lastIndex) {
                                    HorizontalDivider(
                                        modifier = Modifier.padding(start = 68.dp, end = 14.dp),
                                        thickness = 0.6.dp,
                                        color = colors.borderL3,
                                    )
                                }
                            }
                        }
                    }
                }

                // 会话媒体附件（图片、视频、音频）
                if (mediaAttachments.isNotEmpty()) {
                    Text(
                        text = "会话媒体 · ${mediaAttachments.size}",
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.labelSecondary,
                        modifier = Modifier.padding(start = 4.dp, top = 2.dp),
                    )
                    DswGlassSurface(
                        modifier = Modifier.fillMaxWidth(),
                        tier = GlassTier.CARD,
                        cornerRadius = 20.dp,
                    ) {
                        Column(Modifier.fillMaxWidth()) {
                            mediaAttachments.forEachIndexed { index, media ->
                                val typeLabel = when {
                                    media.isImage -> "图片"
                                    media.isVideo -> "视频"
                                    media.isAudio -> "音频"
                                    else -> "文件"
                                }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            val mediaFile = File(media.localPath)
                                            if (mediaFile.isFile) {
                                                inAppViewer.openFile(
                                                    file = mediaFile,
                                                    displayName = media.name,
                                                    mimeType = media.mimeType,
                                                    workspaceRoot = media.workspacePath?.let(::File),
                                                )
                                            } else {
                                                selectedImage = media
                                            }
                                        }
                                        .padding(horizontal = 14.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    if (media.isImage) {
                                        Box(Modifier.size(42.dp).clip(RoundedCornerShape(12.dp))) {
                                            LocalFileThumbnail(media.localPath)
                                        }
                                    } else {
                                        val tint = if (media.isVideo) Color(0xFF8B5CF6) else Color(0xFFEC4899)
                                        Box(
                                            modifier = Modifier
                                                .size(42.dp)
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(tint.copy(alpha = if (colors.isLight) 0.14f else 0.22f)),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Icon(
                                                imageVector = if (media.isVideo) Icons.Filled.PlayArrow else Icons.Outlined.MusicNote,
                                                contentDescription = null,
                                                modifier = Modifier.size(22.dp),
                                                tint = tint,
                                            )
                                        }
                                    }
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(
                                            text = media.name,
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Medium,
                                            color = colors.labelPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = "本地会话$typeLabel · ${formatFileSizeBytes(media.sizeBytes)}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = colors.labelSecondary,
                                        )
                                    }
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                                        contentDescription = "预览",
                                        modifier = Modifier.size(18.dp),
                                        tint = colors.labelCaption,
                                    )
                                }
                                if (index < mediaAttachments.lastIndex) {
                                    HorizontalDivider(
                                        modifier = Modifier.padding(start = 68.dp, end = 14.dp),
                                        thickness = 0.6.dp,
                                        color = colors.borderL3,
                                    )
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
            }
        } else {
            DswGlassSurface(
                modifier = Modifier.fillMaxWidth().weight(1f),
                tier = GlassTier.CARD,
                cornerRadius = 20.dp,
            ) {
                Column(
                    modifier = Modifier.fillMaxSize().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (file.name.endsWith(".dshgo.json", ignoreCase = true)) GoLocalPluginInstall(file)
                    val html = file.extension.lowercase(Locale.ROOT) in setOf("html", "htm")
                    if (html) {
                        LocalDeliveryLink(
                            LocalAttachment(file.path, file.name, "text/html", file.length(), file.path),
                            file.relativeTo(root).path.substringBefore(File.separator, "")
                                .takeIf { it.isNotBlank() }?.let { File(root, it) },
                        )
                        DswGlassButton(
                            onClick = { source = !source },
                            variant = GlassVariant.CLEAR,
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                        ) {
                            Text(if (source) "隐藏源码" else "查看源码", fontSize = 13.sp)
                        }
                    }
                    if (html && !source) {
                        Text(
                            "点击上方交付卡片即可在内置浏览器中查看网页。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.labelSecondary,
                            modifier = Modifier.weight(1f),
                        )
                    } else {
                        val text by produceState("正在读取…", file, refresh) {
                            value = withContext(Dispatchers.IO) {
                                runCatching {
                                    require(file.length() <= 2 * 1024 * 1024) { "文件较大，暂不提供文本预览" }
                                    file.readText().also { require('\u0000' !in it) { "该文件为二进制文件" } }
                                }.getOrElse { it.message ?: "文件读取失败" }
                            }
                        }
                        Text(
                            text = text,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.labelPrimary,
                            modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()),
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun ImageGenerationDialog(local: LocalModeController, onDismiss: () -> Unit) {
    val target = remember { local.multimodalSettings.resolveImage(local.providers, local.provider) }
    val imageModel = target?.model
    var prompt by remember { mutableStateOf("") }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("生成图片") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("生图模型在「设置 → 多模态」中选择。")
            if (target == null) Text("请先在「设置 → 多模态」中选择生图模型。")
            else Text("当前：${target.label}")
            if (target is io.github.hakunm.deepseekharness.local.OnDeviceImageTarget) {
                Text(
                    "本机生图模型只支持英文提示词（CLIP 不支持中文）；中文描述会被忽略并生成无关画面。",
                    color = MaterialTheme.colorScheme.error,
                )
            }
            OutlinedTextField(value = prompt, onValueChange = { prompt = it }, label = { Text("描述要生成的图片") })
        }
    }, confirmButton = {
        TextButton(enabled = imageModel != null && prompt.isNotBlank() && !local.busy,
            onClick = { local.generateImage(prompt); onDismiss() }) { Text("生成") }
    }, dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } })
}
