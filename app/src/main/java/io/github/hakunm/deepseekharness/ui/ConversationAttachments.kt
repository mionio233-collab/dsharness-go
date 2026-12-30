package io.github.hakunm.deepseekharness.ui

import android.content.ClipData
import android.content.Intent
import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.AudioFile
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Preview
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.TableChart
import androidx.compose.material.icons.outlined.VideoFile
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.core.content.FileProvider
import io.github.hakunm.deepseekharness.R
import io.github.hakunm.deepseekharness.local.LocalAttachment
import io.github.hakunm.deepseekharness.local.LocalAttachmentStore
import io.github.hakunm.deepseekharness.shared.design.GlassTier
import io.github.hakunm.deepseekharness.shared.design.GlassVariant
import io.github.hakunm.deepseekharness.ui.glass.DswGlassButton
import io.github.hakunm.deepseekharness.ui.glass.DswGlassSurface
import io.github.hakunm.deepseekharness.ui.glass.GlassBackdropScope
import io.github.hakunm.deepseekharness.ui.theme.ApplySheetWindowBlur
import io.github.hakunm.deepseekharness.ui.theme.DswTheme
import java.io.File
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
private fun attachmentBitmap(store: LocalAttachmentStore, attachment: LocalAttachment, dimension: Int): Bitmap? {
    val bitmap by produceState<Bitmap?>(null, store, attachment.localPath, dimension) {
        value = store.loadPreview(attachment, dimension)
    }
    return bitmap
}

private fun formatFileSizeCompact(bytes: Long): String = when {
    bytes >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
    bytes >= 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
    bytes > 0L -> "$bytes B"
    else -> ""
}

private fun localFileVisualMeta(attachment: LocalAttachment): Triple<ImageVector, Color, String> {
    val ext = attachment.name.substringAfterLast('.', "").lowercase(Locale.ROOT)
    return when {
        ext in setOf("xlsx", "xls", "csv", "tsv") ->
            Triple(Icons.Outlined.TableChart, Color(0xFF34D399), "表格文件 · 内置预览")
        ext in setOf("html", "htm") ->
            Triple(Icons.Outlined.Language, Color(0xFF38BDF8), "HTML 网页 · 内置浏览器")
        ext == "svg" ->
            Triple(Icons.Outlined.Code, Color(0xFFA78BFA), "SVG 矢量图 · 应用内预览")
        attachment.isImage || ext in setOf("png", "jpg", "jpeg", "webp", "gif", "bmp", "heic") ->
            Triple(Icons.Outlined.Image, Color(0xFF60A5FA), "图片 · 内置看图")
        attachment.isVideo || ext in setOf("mp4", "webm", "mov", "mkv", "m4v") ->
            Triple(Icons.Outlined.VideoFile, Color(0xFFF472B6), "视频 · 内置播放器")
        attachment.isAudio || ext in setOf("mp3", "wav", "m4a", "ogg", "flac", "aac") ->
            Triple(Icons.Outlined.AudioFile, Color(0xFFFBBF24), "音频 · 内置播放器")
        ext == "pdf" ->
            Triple(Icons.Outlined.Description, Color(0xFFFB7185), "PDF · 内置阅读器")
        ext in setOf("zip", "jar", "apk", "epub") ->
            Triple(Icons.Outlined.Inventory2, Color(0xFFF59E0B), "压缩包 · 目录预览")
        ext in setOf("kt", "java", "py", "ts", "tsx", "js", "json", "xml", "yml", "yaml", "css", "sh", "go", "rs") ->
            Triple(Icons.Outlined.Code, Color(0xFFA78BFA), "${ext.uppercase(Locale.ROOT)} 代码 · 内置查看")
        ext in setOf("md", "markdown", "txt", "log") ->
            Triple(Icons.Outlined.Description, Color(0xFF60A5FA), "${ext.uppercase(Locale.ROOT)} 文档 · 内置阅读")
        else ->
            Triple(Icons.Outlined.Description, Color(0xFF94A3B8), "交付文件 · 点击查看")
    }
}

/**
 * Grouped Liquid Glass Delivered Files Card for Local chats, matching ccch1mneyyy/dsh-Go (`交付了 N 个文件`) 1:1:
 * - Outer frosted glass card with package icon + `交付了 N 个文件` header
 * - Per-file row with 44dp rounded-square live thumbnail (images/videos) or color-coded type tile,
 *   filename + descriptive size/type subtitle, direct click-to-open/preview, and `⋯` action menu
 *   (打开预览 / 保存到本地 / 分享文件).
 */
@Composable
internal fun ConversationAttachments(attachments: List<LocalAttachment>) {
    if (attachments.isEmpty()) return
    val context = LocalContext.current
    val store = remember(context) { LocalAttachmentStore(context) }
    val inAppViewer = io.github.hakunm.deepseekharness.ui.viewer.LocalInAppViewer.current
    var exporting by remember { mutableStateOf<LocalAttachment?>(null) }
    var feedbackNotice by remember { mutableStateOf<String?>(null) }
    var feedbackIsError by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    val saveLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        val attachment = exporting
        if (uri != null && attachment != null) scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val output = context.contentResolver.openOutputStream(uri) ?: error("无法打开保存目标")
                    output.use { destination -> File(attachment.localPath).inputStream().use { it.copyTo(destination) } }
                }
            }.onSuccess {
                feedbackIsError = false
                feedbackNotice = "已保存 ${attachment.name}"
            }.onFailure { err ->
                feedbackIsError = true
                feedbackNotice = "保存失败：${err.message}"
            }
        }
    }

    fun shareAttachment(attachment: LocalAttachment) {
        scope.launch {
            runCatching {
                val shared = withContext(Dispatchers.IO) {
                    val folder = File(context.cacheDir, "shared_deliveries").apply { mkdirs() }
                    File(folder, attachment.name).also { File(attachment.localPath).copyTo(it, overwrite = true) }
                }
                val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", shared)
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = attachment.mimeType.ifBlank { "*/*" }
                    putExtra(Intent.EXTRA_STREAM, uri)
                    clipData = ClipData.newRawUri(attachment.name, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(Intent.createChooser(intent, "分享 ${attachment.name}"))
            }.onFailure { err ->
                feedbackIsError = true
                feedbackNotice = "分享失败：${err.message}"
            }
        }
    }

    fun openAttachmentInApp(attachment: LocalAttachment) {
        val file = File(attachment.localPath)
        if (!file.isFile) {
            feedbackIsError = true
            feedbackNotice = "文件不存在或已被清理：${attachment.name}"
            return
        }
        feedbackNotice = null
        inAppViewer.openFile(
            file = file,
            displayName = attachment.name,
            mimeType = attachment.mimeType,
            workspaceRoot = attachment.workspacePath?.let(::File),
        )
    }

    fun openAttachmentExternally(attachment: LocalAttachment) {
        scope.launch {
            feedbackNotice = null
            runCatching {
                LocalFileOpener.open(
                    context,
                    File(attachment.localPath),
                    attachment.workspacePath?.let(::File),
                )
            }.onFailure { err ->
                feedbackIsError = true
                feedbackNotice = "无法调用外部应用：${err.message}"
            }
        }
    }

    val pluginDeliveries = attachments.filter { it.localPath.endsWith(".dshgo.json", ignoreCase = true) }
    val fileDeliveries = attachments.filterNot { it.localPath.endsWith(".dshgo.json", ignoreCase = true) }

    Column(
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        pluginDeliveries.forEach { pluginAtt ->
            key(pluginAtt.id, pluginAtt.localPath) {
                GoLocalPluginInstall(File(pluginAtt.localPath))
            }
        }

        if (fileDeliveries.isNotEmpty()) {
            val isLight = DswTheme.colors.isLight
            val tileSurface = if (isLight) Color(0xFF0F172A).copy(alpha = 0.055f) else Color.White.copy(alpha = 0.075f)

            DswGlassSurface(
                modifier = Modifier.fillMaxWidth(),
                tier = GlassTier.CARD,
                cornerRadius = 20.dp,
                backdropScope = GlassBackdropScope.AMBIENT,
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    // Header: Cube package icon + `交付了 N 个文件` (exact match to dsh-Go Image 5!)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(horizontal = 2.dp),
                    ) {
                        Icon(
                            Icons.Outlined.Inventory2,
                            contentDescription = null,
                            modifier = Modifier.size(17.dp),
                            tint = DswTheme.colors.labelSecondary,
                        )
                        Text(
                            text = "交付了 ${fileDeliveries.size} 个文件",
                            color = DswTheme.colors.labelPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }

                    fileDeliveries.forEach { attachment ->
                        key(attachment.id, attachment.localPath) {
                            val (fileIcon, tintColor, typeDesc) = remember(attachment.name, attachment.mimeType) {
                                localFileVisualMeta(attachment)
                            }
                            val sizeText = remember(attachment.sizeBytes, attachment.localPath) {
                                val bytes = attachment.sizeBytes.takeIf { it > 0L }
                                    ?: runCatching { File(attachment.localPath).length() }.getOrDefault(0L)
                                formatFileSizeCompact(bytes)
                            }
                            val subtitle = remember(typeDesc, sizeText) {
                                if (sizeText.isNotBlank()) "$typeDesc · $sizeText" else typeDesc
                            }
                            val thumbBitmap = if (attachment.isImage || attachment.isVideo) {
                                attachmentBitmap(store, attachment, 192)
                            } else null

                            var menuOpen by remember(attachment.id) { mutableStateOf(false) }

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .clickable { openAttachmentInApp(attachment) }
                                    .padding(horizontal = 4.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                // Left 44dp rounded-square live thumbnail or file-type badge (Image 5!)
                                Box(
                                    modifier = Modifier
                                        .size(44.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(tileSurface),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (thumbBitmap != null) {
                                        Image(
                                            bitmap = thumbBitmap.asImageBitmap(),
                                            contentDescription = attachment.name,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize(),
                                        )
                                        if (attachment.isVideo) {
                                            Box(
                                                modifier = Modifier
                                                    .size(22.dp)
                                                    .clip(CircleShape)
                                                    .background(Color.Black.copy(alpha = 0.55f)),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                Icon(
                                                    Icons.Filled.PlayArrow,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(14.dp),
                                                    tint = Color.White,
                                                )
                                            }
                                        }
                                    } else {
                                        Icon(
                                            imageVector = fileIcon,
                                            contentDescription = null,
                                            modifier = Modifier.size(22.dp),
                                            tint = tintColor,
                                        )
                                    }
                                }

                                // Middle: filename + type/size subtitle
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Text(
                                        text = attachment.name,
                                        color = DswTheme.colors.labelPrimary,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = subtitle,
                                        color = DswTheme.colors.labelSecondary,
                                        fontSize = 12.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }

                                // Right: `⋯` More action menu (exact match to dsh-Go Image 5!)
                                Box {
                                    IconButton(
                                        onClick = { menuOpen = true },
                                        modifier = Modifier.size(34.dp),
                                    ) {
                                        Icon(
                                            Icons.Outlined.MoreHoriz,
                                            contentDescription = "更多操作",
                                            modifier = Modifier.size(20.dp),
                                            tint = DswTheme.colors.labelTertiary,
                                        )
                                    }
                                    DropdownMenu(
                                        expanded = menuOpen,
                                        onDismissRequest = { menuOpen = false },
                                    ) {
                                        DropdownMenuItem(
                                            text = { Text("应用内预览") },
                                            leadingIcon = { Icon(Icons.Outlined.Preview, null, Modifier.size(18.dp)) },
                                            onClick = { menuOpen = false; openAttachmentInApp(attachment) },
                                        )
                                        DropdownMenuItem(
                                            text = { Text("保存到本地") },
                                            leadingIcon = { Icon(Icons.Outlined.Download, null, Modifier.size(18.dp)) },
                                            onClick = {
                                                menuOpen = false
                                                exporting = attachment
                                                saveLauncher.launch(attachment.name)
                                            },
                                        )
                                        DropdownMenuItem(
                                            text = { Text("分享文件") },
                                            leadingIcon = { Icon(Icons.Outlined.Share, null, Modifier.size(18.dp)) },
                                            onClick = { menuOpen = false; shareAttachment(attachment) },
                                        )
                                        DropdownMenuItem(
                                            text = { Text("用外部应用打开") },
                                            leadingIcon = { Icon(Icons.Outlined.OpenInNew, null, Modifier.size(18.dp)) },
                                            onClick = { menuOpen = false; openAttachmentExternally(attachment) },
                                        )
                                    }
                                }
                            }
                        }
                    }

                    feedbackNotice?.let { note ->
                        Text(
                            text = note,
                            color = if (feedbackIsError) DswTheme.colors.danger else DswTheme.colors.accent,
                            fontSize = 11.sp,
                            modifier = Modifier.padding(horizontal = 4.dp),
                        )
                    }
                }
            }
        }
    }
}
