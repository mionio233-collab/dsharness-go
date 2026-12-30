package io.github.hakunm.deepseekharness.ui

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import io.github.hakunm.deepseekharness.local.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Retained while an external browser is in front; replaces/revokes the previous capability.
 * Each server also closes itself after fifteen minutes, and process death revokes it.
 */
internal object LocalFileOpener {
    private var server: WorkspaceBrowserServer? = null
    @Synchronized fun close() { server?.close(); server = null }
    suspend fun open(context: Context, file: File, workspace: File? = null) {
        val intent = withContext(Dispatchers.IO) {
            val target = file.canonicalFile
            val pocket = File(context.filesDir, "pocket").canonicalFile
            val imports = File(context.filesDir, "chat_attachments").canonicalFile
            require(listOf(pocket, imports).any { target.path.startsWith(it.path + File.separator) } && target.isFile) { "File is unavailable" }
            if (target.extension.lowercase() in setOf("html", "htm", "svg")) {
                // Ungrouped sandbox files must not expose sibling named workspaces.
                val inferred = if (target.path.startsWith(pocket.path + File.separator)) {
                    val segments = target.relativeTo(pocket).invariantSeparatorsPath.split('/')
                    if (segments.size > 1) File(pocket, segments.first()) else pocket
                } else target.parentFile!!
                val root = workspace?.canonicalFile?.takeIf { it == pocket || it.path.startsWith(pocket.path + File.separator) }
                    ?: inferred
                val url = synchronized(this@LocalFileOpener) {
                    close()
                    WorkspaceBrowserServer(root, target, includeSubdirectories = root != pocket && root != imports).also { server = it }.url
                }
                Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE)
            } else {
                val folder = File(context.cacheDir, "delivered_files/${java.util.UUID.randomUUID()}").apply { mkdirs() }
                val copy = File(folder, target.name)
                target.copyTo(copy)
                val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", copy)
                Intent(Intent.ACTION_VIEW).setDataAndType(uri, deliveryMime(target)).apply {
                    clipData = ClipData.newRawUri(target.name, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
            }
        }
        try { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        catch (failure: Exception) { if (file.extension.lowercase() in setOf("html", "htm", "svg")) close(); throw failure }
    }
}

@Composable
internal fun LocalDeliveryLink(attachment: LocalAttachment, workspace: File? = null) {
    if (attachment.localPath.endsWith(".dshgo.json", ignoreCase = true)) {
        GoLocalPluginInstall(File(attachment.localPath))
        return
    }
    val viewer = io.github.hakunm.deepseekharness.ui.viewer.LocalInAppViewer.current
    var error by remember(attachment.localPath) { mutableStateOf<String?>(null) }
    val blue = Color(0xFF1677FF)
    Text(attachment.name, color = blue, fontWeight = FontWeight.SemiBold,
        style = MaterialTheme.typography.titleMedium,
        modifier = Modifier.padding(vertical = 8.dp).clickable {
            val file = File(attachment.localPath)
            if (!file.isFile) {
                error = "文件不存在或已被移除"
            } else {
                error = null
                viewer.openFile(
                    file = file,
                    displayName = attachment.name,
                    mimeType = attachment.mimeType,
                    workspaceRoot = workspace ?: attachment.workspacePath?.let(::File),
                )
            }
        }.drawBehind {
            drawLine(blue, Offset(0f, size.height), Offset(size.width, size.height),
                strokeWidth = 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 3.dp.toPx())))
        })
    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
}
