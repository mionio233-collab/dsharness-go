package io.github.hakunm.deepseekharness.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.hakunm.deepseekharness.R
import io.github.hakunm.deepseekharness.local.*
import io.github.hakunm.deepseekharness.ui.theme.DswTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

private data class ModelFileSnapshot(val name: String, val bytes: Long)
private data class ModelStorageSnapshot(val files: List<ModelFileSnapshot>, val free: Long)

private fun modelBytes(bytes: Long): String = when {
    bytes >= 1_073_741_824 -> String.format(Locale.ROOT, "%.2f GiB", bytes / 1_073_741_824.0)
    bytes >= 1_048_576 -> String.format(Locale.ROOT, "%.1f MiB", bytes / 1_048_576.0)
    else -> "$bytes B"
}

@Composable
internal fun SettingsModelManagement(storage: Boolean, onOpenCatalog: (LocalModelKind) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember { LocalModelStore(context) }
    val states by ModelDownloader.states.collectAsState()
    val catalog = remember { (LocalModelCatalog.models + LocalVisionCatalog.projectors + LocalImageModelCatalog.models).distinctBy { it.id } }
    var version by remember { mutableIntStateOf(0) }
    var confirmClear by remember { mutableStateOf(false) }
    var clearing by remember { mutableStateOf(false) }
    var clearedResult by remember { mutableStateOf<ModelDownloader.CacheClearResult?>(null) }
    val snapshot by produceState<ModelStorageSnapshot?>(null, states, version) {
        value = withContext(Dispatchers.IO) {
            val directory = store.modelsDir
            val free = (directory.takeIf { it.exists() } ?: directory.parentFile ?: context.filesDir).usableSpace
            ModelStorageSnapshot(directory.listFiles().orEmpty().filter { it.isFile }.map { ModelFileSnapshot(it.name, it.length()) }, free)
        }
    }
    val files = snapshot?.files.orEmpty()
    val partials = files.filter { it.name.endsWith(".part") }.associateBy { it.name }
    Column(Modifier.fillMaxWidth().testTag(if (storage) "settings-model-storage-page" else "settings-downloads-page"),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (snapshot == null) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
        if (storage) {
            SettingsGroup(stringResource(R.string.settings_model_space)) {
                Text(stringResource(R.string.settings_model_space_used, modelBytes(files.filter { it.name.endsWith(".gguf") }.sumOf { it.bytes })), Modifier.padding(16.dp))
                Text(stringResource(R.string.settings_model_space_cache, modelBytes(partials.values.sumOf { it.bytes })), Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                Text(stringResource(R.string.settings_model_space_free, modelBytes(snapshot?.free ?: 0)), Modifier.padding(16.dp))
            }
            OutlinedButton(onClick = { confirmClear = true }, enabled = !clearing && partials.isNotEmpty(), modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.settings_clear_paused_downloads))
            }
            clearedResult?.let { res ->
                val detail = buildString {
                    append(stringResource(R.string.settings_cache_cleared, res.removed))
                    if (res.skippedActive > 0) append("（已跳过 ${res.skippedActive} 个正在下载的任务）")
                    if (res.failed > 0) append("（${res.failed} 个清理失败）")
                }
                Text(detail, style = MaterialTheme.typography.bodySmall)
            }
            SettingsScopeNote(stringResource(R.string.settings_cache_clear_hint))
            files.filter { it.name.endsWith(".gguf") }.forEach { file ->
                val model = catalog.find { it.storageFileName == file.name }
                Surface(shape = MaterialTheme.shapes.medium, color = DswTheme.colors.bgModule) {
                    Column(Modifier.fillMaxWidth().padding(16.dp)) {
                        Text(model?.name ?: file.name, style = MaterialTheme.typography.bodyLarge)
                        Text(modelBytes(file.bytes), style = MaterialTheme.typography.bodySmall)
                        TextButton(onClick = { onOpenCatalog(model?.let(LocalModelCatalog::kindOf) ?: LocalModelKind.Language) }) {
                            Text(stringResource(R.string.settings_manage_in_catalog))
                        }
                    }
                }
            }
        } else {
            val tasks = catalog.filter { it.id in states || "${it.storageFileName}.part" in partials }
            if (tasks.isEmpty() && snapshot != null) SettingsScopeNote(stringResource(R.string.settings_downloads_empty))
            val source = ModelDownloadSource.fromName(context.getSharedPreferences("local_model_download", 0).getString("source", null))
            tasks.forEach { model ->
                val state = states[model.id]
                val running = state as? DownloadState.Running
                val part = partials["${model.storageFileName}.part"]
                Surface(shape = MaterialTheme.shapes.medium, color = DswTheme.colors.bgModule) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("${model.name} · ${model.quantization}", style = MaterialTheme.typography.bodyLarge)
                        Text(when {
                            running?.verifying == true -> stringResource(R.string.settings_download_verifying)
                            running != null -> "${running.percent}% · ${modelBytes(running.downloaded)} / ${modelBytes(running.total)}"
                            state is DownloadState.Failed -> state.message
                            else -> stringResource(R.string.settings_download_paused, modelBytes(part?.bytes ?: 0))
                        }, style = MaterialTheme.typography.bodySmall)
                        if (running != null) LinearProgressIndicator(progress = { running.percent / 100f }, modifier = Modifier.fillMaxWidth())
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (running != null) TextButton(onClick = { ModelDownloader.cancel(model.id); version++ }) {
                                Text(stringResource(R.string.settings_pause_download))
                            } else {
                                TextButton(onClick = { ModelDownloader.start(context, model, source) }) {
                                    Text(stringResource(R.string.settings_resume_download))
                                }
                            }
                            TextButton(onClick = { onOpenCatalog(LocalModelCatalog.kindOf(model)) }) {
                                Text(stringResource(R.string.settings_manage_in_catalog))
                            }
                        }
                    }
                }
            }
        }
    }
    if (confirmClear) AlertDialog(onDismissRequest = { confirmClear = false },
        title = { Text(stringResource(R.string.settings_clear_paused_downloads)) },
        text = { Text(stringResource(R.string.settings_cache_clear_hint)) },
        confirmButton = { TextButton(onClick = {
            confirmClear = false
            clearing = true
            scope.launch {
                try { clearedResult = ModelDownloader.clearPausedCacheDetailed(context); version++ }
                finally { clearing = false }
            }
        }) { Text(stringResource(R.string.settings_clear_paused_downloads)) } },
        dismissButton = { TextButton(onClick = { confirmClear = false }) { Text(stringResource(R.string.cancel)) } })
}
