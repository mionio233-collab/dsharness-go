package io.github.hakunm.deepseekharness.ui

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Preview
import androidx.compose.material.icons.outlined.TableChart
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import io.github.hakunm.deepseekharness.HarnessViewModel
import io.github.hakunm.deepseekharness.R
import io.github.hakunm.deepseekharness.data.RemoteDeliveredFile
import io.github.hakunm.deepseekharness.local.WorkspaceBrowserServer
import io.github.hakunm.deepseekharness.local.deliveryMime
import io.github.hakunm.deepseekharness.shared.design.GlassTier
import io.github.hakunm.deepseekharness.ui.glass.DswGlassSurface
import io.github.hakunm.deepseekharness.ui.glass.GlassBackdropScope
import io.github.hakunm.deepseekharness.ui.theme.DswTheme
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One transient loopback server for HTML/SVG deliveries; process death revokes it. */
private object RemoteFileOpener {
    private var server: WorkspaceBrowserServer? = null

    @Synchronized private fun close() {
        server?.close()
        server = null
    }

    suspend fun open(context: Context, file: File) {
        val browser = file.extension.lowercase() in setOf("html", "htm", "svg")
        val intent = withContext(Dispatchers.IO) {
            if (browser) {
                val url = synchronized(this@RemoteFileOpener) {
                    close()
                    WorkspaceBrowserServer(
                        file.parentFile ?: error("Missing delivery directory"),
                        file,
                        includeSubdirectories = false,
                    ).also { server = it }.url
                }
                Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE)
            } else {
                val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                Intent(Intent.ACTION_VIEW).setDataAndType(uri, deliveryMime(file)).apply {
                    clipData = ClipData.newRawUri(file.name, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
            }
        }
        try {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (failure: Exception) {
            if (browser) synchronized(this) { close() }
            throw failure
        }
    }
}

private fun remoteFileName(path: String): String = path
    .substringAfterLast('/')
    .substringAfterLast('\\')
    .filterNot { it.code < 0x20 || it.code in 0x7f..0x9f }
    .trim()
    .takeIf { it.isNotEmpty() && it != "." && it != ".." }
    ?: "file"

private fun fileBadgeStyle(ext: String): Pair<ImageVector, Color> = when (ext.lowercase()) {
    "xlsx", "xls", "csv", "tsv" -> Icons.Outlined.TableChart to Color(0xFF22C55E)
    "png", "jpg", "jpeg", "webp", "gif", "svg" -> Icons.Outlined.Image to Color(0xFF38BDF8)
    "kt", "java", "py", "ts", "tsx", "js", "json", "xml", "yml", "yaml", "html", "css", "sh" ->
        Icons.Outlined.Code to Color(0xFFA78BFA)
    else -> Icons.Outlined.Description to Color(0xFF60A5FA)
}

/**
 * Grouped Liquid Glass Delivered Files card modeled after ccch1mneyyy/dsh-Go (`交付了 N 个文件`).
 */
@Composable
internal fun RemoteDeliveryFiles(
    files: List<RemoteDeliveredFile>,
    sessionId: String?,
    viewModel: HarnessViewModel?,
) {
    if (files.isEmpty() || sessionId == null || viewModel == null) return
    val context = LocalContext.current
    val inAppViewer = io.github.hakunm.deepseekharness.ui.viewer.LocalInAppViewer.current

    DswGlassSurface(
        modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
        tier = GlassTier.CARD,
        cornerRadius = 20.dp,
        backdropScope = GlassBackdropScope.AMBIENT,
    ) {
        val tileSurface = if (DswTheme.colors.isLight) Color(0xFF0F172A).copy(alpha = 0.055f) else Color.White.copy(alpha = 0.075f)
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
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
                    "交付了 ${files.size} 个文件",
                    color = DswTheme.colors.labelPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }

            files.forEach { delivered ->
                val scope = rememberCoroutineScope()
                var opening by remember(sessionId, delivered.path) { mutableStateOf(false) }
                var error by remember(sessionId, delivered.path) { mutableStateOf<String?>(null) }
                var transferred by remember(sessionId, delivered.path) { mutableStateOf(0L) }
                var totalBytes by remember(sessionId, delivered.path) { mutableStateOf<Long?>(null) }
                var menuOpen by remember(sessionId, delivered.path) { mutableStateOf(false) }
                val name = remoteFileName(delivered.path)
                val extension = name.substringAfterLast('.', "").uppercase()
                val (fileIcon, badgeColor) = remember(extension) { fileBadgeStyle(extension) }

                fun downloadAndOpen(external: Boolean) {
                    if (opening) return
                    opening = true
                    error = null
                    transferred = 0L
                    totalBytes = null
                    scope.launch {
                        error = runCatching {
                            val folder = File(
                                context.cacheDir,
                                "delivered_files/remote-${UUID.randomUUID()}",
                            ).apply { mkdirs() }
                            val target = File(folder, name)
                            viewModel.downloadChatFile(sessionId, delivered.path, target) { done, total ->
                                scope.launch {
                                    transferred = done
                                    totalBytes = total
                                }
                            }
                            if (external) {
                                RemoteFileOpener.open(context, target)
                            } else {
                                inAppViewer.openFile(target, name, deliveryMime(target))
                            }
                        }.exceptionOrNull()?.message
                        opening = false
                    }
                }

                Column(Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable(enabled = !opening) { downloadAndOpen(external = false) }
                            .padding(horizontal = 6.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(tileSurface),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                fileIcon,
                                contentDescription = null,
                                modifier = Modifier.size(22.dp),
                                tint = badgeColor,
                            )
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                name,
                                color = DswTheme.colors.labelPrimary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            val progress = totalBytes?.takeIf { it > 0 }?.let {
                                (transferred.toFloat() / it).coerceIn(0f, 1f)
                            }
                            Text(
                                when {
                                    opening && progress != null -> stringResource(
                                        R.string.remote_file_transferring_progress,
                                        (progress * 100).toInt(),
                                    )
                                    opening -> stringResource(R.string.remote_file_transferring)
                                    error != null -> stringResource(R.string.remote_file_open_failed)
                                    else -> delivered.description ?: extension.ifBlank {
                                        stringResource(R.string.remote_file_kind)
                                    }
                                },
                                color = if (error != null) DswTheme.colors.danger else DswTheme.colors.labelSecondary,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (opening) {
                            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        } else {
                            Box {
                                IconButton(
                                    onClick = { menuOpen = true },
                                    modifier = Modifier.size(34.dp),
                                ) {
                                    Icon(
                                        Icons.Outlined.MoreHoriz,
                                        contentDescription = stringResource(R.string.remote_file_open),
                                        modifier = Modifier.size(18.dp),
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
                                        onClick = { menuOpen = false; downloadAndOpen(external = false) },
                                    )
                                    DropdownMenuItem(
                                        text = { Text("用外部应用打开") },
                                        leadingIcon = { Icon(Icons.Outlined.OpenInNew, null, Modifier.size(18.dp)) },
                                        onClick = { menuOpen = false; downloadAndOpen(external = true) },
                                    )
                                }
                            }
                        }
                    }
                    if (opening) {
                        val progress = totalBytes?.takeIf { it > 0 }?.let {
                            (transferred.toFloat() / it).coerceIn(0f, 1f)
                        }
                        if (progress != null) {
                            LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
                        } else {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
                        }
                    }
                    error?.let {
                        Text(
                            it,
                            modifier = Modifier.padding(start = 8.dp, top = 3.dp),
                            color = DswTheme.colors.danger,
                            fontSize = 11.sp,
                        )
                    }
                }
            }
        }
    }
}
