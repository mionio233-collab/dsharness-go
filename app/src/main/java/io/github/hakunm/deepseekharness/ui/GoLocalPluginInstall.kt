package io.github.hakunm.deepseekharness.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.github.hakunm.deepseekharness.BuildConfig
import io.github.hakunm.deepseekharness.plugins.*
import kotlinx.coroutines.*
import java.io.File

/** Lets an AI-produced workspace artifact enter the same reviewed installer as an imported package. */
@Composable
internal fun GoLocalPluginInstall(file: File) {
    val context = LocalContext.current
    val store = remember { GoPluginStore.get(context) }
    val ready by store.ready.collectAsState()
    val scope = rememberCoroutineScope()
    var preview by remember(file) { mutableStateOf<GoPlugin?>(null) }
    var message by remember(file) { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    TextButton(enabled = !busy && ready, onClick = {
        scope.launch {
            busy = true
            try {
                preview = withContext(Dispatchers.IO) {
                    val path = file.canonicalFile
                    require(listOf("pocket", "chat_attachments").any { path.path.startsWith(File(context.filesDir, it).canonicalPath + File.separator) }) { "插件文件不在授权目录" }
                    path.inputStream().use { GoPluginFormat.decode(GoPluginFormat.read(it).toString(Charsets.UTF_8), BuildConfig.VERSION_CODE) }.also(GoPluginStore::validate)
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { message = e.message.orEmpty() }
            finally { busy = false }
        }
    }) { Text("预览并安装 ${file.name}") }
    if (message.isNotEmpty()) Text(message, style = MaterialTheme.typography.bodySmall)
    preview?.let { plugin -> AlertDialog(onDismissRequest = { if (!busy) preview = null }, title = { Text(plugin.name) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("${plugin.author} · v${plugin.version}\n${plugin.id}")
            Text(plugin.capabilities().joinToString(" · "))
            Text(plugin.description)
            Box(Modifier.fillMaxWidth().height(120.dp)) {
                PluginBackground(plugin.background, Modifier.matchParentSize())
                plugin.pet?.let { PetSprite(it, false) }
                plugin.thinking?.let { SeekingStatusContent("6 分 13 秒", it) }
            }
            plugin.instructions?.let { Text("本机模型技能（需在插件库另行启用）：\n$it") }
            Text("同 ID 插件会被替换并保留上一版本。安装后在“插件 → 已安装”启用。")
        }
    }, confirmButton = { TextButton(enabled = !busy, onClick = {
        scope.launch {
            busy = true
            try { withContext(Dispatchers.IO) { store.install(plugin) }; preview = null; message = "已安装，请到插件商城的已安装页启用" }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { message = e.message.orEmpty() }
            finally { busy = false }
        }
    }) { Text("安装到插件库") } }, dismissButton = { TextButton(onClick = { preview = null }, enabled = !busy) { Text("取消") } }) }
}
