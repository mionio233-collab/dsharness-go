package io.github.hakunm.deepseekharness.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.github.hakunm.deepseekharness.local.MobileSkillStore
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun MobileSkillsPanel() {
    val context = LocalContext.current
    val store = remember { MobileSkillStore(context) }
    val scope = rememberCoroutineScope()
    var source by remember { mutableStateOf("") }
    var installed by remember { mutableStateOf(store.installed()) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    fun install() { scope.launch {
        busy = true
        status = try { store.install(source); installed = store.installed(); "技能已安装，下次模型请求生效" }
        catch (error: Exception) { error.message.orEmpty() }
        finally { busy = false }
    } }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            status = try {
                withContext(Dispatchers.IO) {
                    val text = context.contentResolver.openInputStream(uri)?.use { input ->
                        val buffer = java.io.ByteArrayOutputStream()
                        val chunk = ByteArray(4096)
                        while (buffer.size() <= 65536) {
                            val count = input.read(chunk, 0, minOf(chunk.size, 65537 - buffer.size()))
                            if (count < 0) break
                            buffer.write(chunk, 0, count)
                        }
                        val bytes = buffer.toByteArray()
                        require(bytes.size <= 65536)
                        bytes.toString(Charsets.UTF_8)
                    } ?: error("无法读取技能")
                    val root = java.io.File(context.filesDir, "mobile_skills").apply { mkdirs() }
                    java.io.File(root, "local-${java.util.UUID.randomUUID()}.md").writeText(text)
                }
                installed = store.installed(); "本地技能已安装"
            } catch (error: Exception) { "安装失败：${error.message}" }
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("手机技能插件", style = MaterialTheme.typography.titleMedium)
        Text("安装 SKILL.md 后，本机模型会读取技能说明；不运行桌面 npm 脚本。")
        OutlinedTextField(value = source, onValueChange = { source = it }, label = { Text("GitHub 仓库或 SKILL.md HTTPS 地址") }, modifier = Modifier.fillMaxWidth())
        Row {
            Button(onClick = { install() }, enabled = !busy && source.isNotBlank()) { Text(if (busy) "安装中…" else "一键安装") }
            TextButton(onClick = { picker.launch(arrayOf("text/*", "application/octet-stream")) }, enabled = !busy) { Text("安装本地 SKILL.md") }
        }
        Text("示例：https://github.com/作者/仓库/blob/main/skills/技能/SKILL.md")
        Text(status)
        installed.forEach { file -> Row(Modifier.fillMaxWidth()) {
            Text(file.name, Modifier.weight(1f))
            TextButton(onClick = { store.remove(file); installed = store.installed() }) { Text("卸载") }
        } }
    }
}
