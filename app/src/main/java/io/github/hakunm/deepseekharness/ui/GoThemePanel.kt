package io.github.hakunm.deepseekharness.ui

import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.hakunm.deepseekharness.plugins.*
import kotlinx.coroutines.*

@Composable
internal fun GoThemePanel(plugin: GoPlugin, onBack: () -> Unit) {
    val context = LocalContext.current
    val companion = remember { GoCompanion.get(context) }
    val state by companion.state.collectAsState()
    val scope = rememberCoroutineScope()
    val store = remember { GoThemeMediaStore(context) }
    val saved = state.themes[plugin.id]
    var opacity by remember(saved?.opacity) { mutableFloatStateOf(saved?.opacity ?: plugin.background?.opacity ?: 0.28f) }
    var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    fun action(block: suspend () -> Unit) {
        if (busy) return
        scope.launch {
            busy = true; message = ""
            try { block() } catch (e: CancellationException) { throw e }
            catch (e: Exception) { message = e.message ?: "操作失败" }
            finally { busy = false }
        }
    }
    fun displayName(uri: android.net.Uri): String = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) cursor.getString(0) else null
    } ?: uri.lastPathSegment.orEmpty()
    val dynamicPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) action {
            val name = displayName(uri)
            val extension = when (context.contentResolver.getType(uri)) {
                "video/mp4" -> "mp4"; "video/webm" -> "webm"; "video/quicktime" -> "mov"
                "image/gif" -> "gif"; "image/webp" -> "webp"; "image/png" -> "png"
                "image/jpeg" -> "jpg"; "image/avif" -> "avif"
                else -> name.substringAfterLast('.', "").lowercase()
            }
            val key = withContext(Dispatchers.IO) {
                context.contentResolver.openInputStream(uri)?.use { store.importMedia(it, extension) } ?: error("无法读取背景文件")
            }
            companion.theme(plugin.id) { it.copy(media = key, opacity = opacity) }
            message = "动态背景已导入并启用"
        }
    }
    val webPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) action {
            val key = withContext(Dispatchers.IO) {
                context.contentResolver.openInputStream(uri)?.use(store::importWeb) ?: error("无法读取 Web 壁纸")
            }
            companion.theme(plugin.id) { it.copy(media = key, opacity = opacity) }
            message = "Web 壁纸包已导入，断网也可运行"
        }
    }
    Dialog(onDismissRequest = { if (!busy) onBack() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row {
                    TextButton(onClick = onBack, enabled = !busy) { Text("返回") }
                    Text("动态背景", style = MaterialTheme.typography.titleLarge)
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    PluginBackground(plugin.background, Modifier.fillMaxWidth().height(230.dp), plugin.id)
                    Text(plugin.name, style = MaterialTheme.typography.headlineSmall)
                    Text("支持 MP4 / WebM / MOV、GIF、动态 WebP，以及含 index.html 的 Web 壁纸 ZIP。导入文件保存在 App 私有目录并离线播放。")
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(enabled = !busy, onClick = { dynamicPicker.launch(arrayOf("image/*", "video/*")) }) { Text("导入动态媒体") }
                        if (plugin.background?.allowLocalMedia == true) TextButton(enabled = !busy, onClick = { webPicker.launch(arrayOf("application/zip", "application/octet-stream")) }) { Text("导入 Web 壁纸") }
                        if (saved?.media != null) TextButton(enabled = !busy, onClick = { action {
                            companion.theme(plugin.id) { it.copy(media = null) }; message = "已恢复插件自带背景"
                        } }) { Text("恢复默认") }
                    }
                    Text("动态效果", style = MaterialTheme.typography.titleMedium)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("none" to "无", "rain" to "雨层", "bubbles" to "深海气泡", "scan" to "扫描光", "drift" to "漂浮微光").forEach { (value, label) ->
                            FilterChip(selected = (saved?.motion ?: plugin.background?.motion ?: "none") == value, onClick = { action {
                                companion.theme(plugin.id) { it.copy(motion = value, opacity = opacity) }
                            } }, label = { Text(label) })
                        }
                    }
                    Text("画面透明度 ${(opacity * 100).toInt()}%")
                    Slider(opacity, { opacity = it }, valueRange = 0f..0.4f, onValueChangeFinished = {
                        action { companion.theme(plugin.id) { it.copy(opacity = opacity) } }
                    })
                    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                    if (message.isNotBlank()) Text(message)
                    Text("Wallpaper Engine 的 Scene（SceneScript/WebWallGL）和 Application 类型依赖桌面引擎或可执行程序，手机端会明确拒绝；Web、视频和图片壁纸可按动态资源导入。Deep Whale 的页面级 CSS 动画与 beautiCode 的雨/水波通过本机动态层适配。", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}
