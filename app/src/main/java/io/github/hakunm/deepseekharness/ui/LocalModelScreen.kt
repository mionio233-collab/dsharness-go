package io.github.hakunm.deepseekharness.ui

import android.app.ActivityManager
import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.hakunm.deepseekharness.R
import io.github.hakunm.deepseekharness.local.CatalogModel
import io.github.hakunm.deepseekharness.local.DownloadState
import io.github.hakunm.deepseekharness.local.GGUFIntegrityValidator
import io.github.hakunm.deepseekharness.local.LlamaCppBridge
import io.github.hakunm.deepseekharness.local.LocalImageModelCatalog
import io.github.hakunm.deepseekharness.local.LocalModel
import io.github.hakunm.deepseekharness.local.LocalModelCatalog
import io.github.hakunm.deepseekharness.local.LocalModelKind
import io.github.hakunm.deepseekharness.local.LocalModelStore
import io.github.hakunm.deepseekharness.local.LocalVisionCatalog
import io.github.hakunm.deepseekharness.local.ModelDownloadSource
import io.github.hakunm.deepseekharness.local.ModelDownloader
import io.github.hakunm.deepseekharness.local.MultimodalSettings
import io.github.hakunm.deepseekharness.local.SafeFileImportPolicy
import io.github.hakunm.deepseekharness.local.SafeFileImporter
import io.github.hakunm.deepseekharness.local.StableDiffusionBridge
import io.github.hakunm.deepseekharness.ui.theme.DswTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

// ── Helpers ──────────────────────────────────────────────────────────────────

private fun formatSize(bytes: Long): String = when {
    bytes <= 0L -> "—"
    bytes < 1_048_576L -> "${bytes / 1_024} KiB"
    bytes < 1_073_741_824L -> "${"%.0f".format(bytes / 1_048_576f)} MiB"
    else -> "${"%.2f".format(bytes / 1_073_741_824f)} GiB"
}

private fun displayName(uri: Uri, context: Context): String =
    context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
        val index = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
        if (cursor.moveToFirst() && index >= 0) cursor.getString(index) else null
    } ?: uri.lastPathSegment ?: "model.gguf"

/** 设备总内存（GB，四舍五入）。 */
private fun deviceRamGb(context: Context): Int {
    val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
    val info = ActivityManager.MemoryInfo().also(am::getMemoryInfo)
    return ((info.totalMem + 536_870_912L) / 1_073_741_824L).toInt()
}

/** 例如「官方 HF 官方 · 国内 魔搭 / HF 镜像」。 */
private fun sourcesLine(model: CatalogModel): String {
    val (official, china) = model.sources.partition { it.official }
    return buildString {
        append("下载源：官方 ")
        append(official.joinToString(" / ") { it.shortLabel.removeSuffix(" 官方") })
        if (china.isNotEmpty()) append(" · 国内 ").append(china.joinToString(" / ") { it.shortLabel })
    }
}

@Composable
private fun SectionCard(content: @Composable () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
        shape = MaterialTheme.shapes.large,
        color = DswTheme.colors.bgLayer1,
        border = BorderStroke(1.dp, DswTheme.colors.borderL2),
    ) { Column { content() } }
}

@Composable
private fun SmallHint(text: String, modifier: Modifier = Modifier) {
    Text(
        text, modifier = modifier,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

// ── Edit Dialog ───────────────────────────────────────────────────────────────

@Composable
private fun EditModelDialog(model: LocalModel, onDismiss: () -> Unit, onSave: (LocalModel) -> Unit) {
    var name by remember { mutableStateOf(model.name) }
    var contextSize by remember { mutableStateOf(model.contextSize.toString()) }
    var nThreads by remember { mutableStateOf(model.nThreads.toString()) }
    var cpuOnly by remember { mutableStateOf(model.cpuOnly) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.local_model_edit_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.name)) }, singleLine = true)
                OutlinedTextField(contextSize, { contextSize = it.filter(Char::isDigit) }, Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.local_model_context_size)) }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.material3.Switch(checked = cpuOnly, onCheckedChange = { cpuOnly = it })
                    Spacer(Modifier.width(12.dp))
                    Text(if (cpuOnly) "CPU" else "Auto · GPU / CPU")
                }
                OutlinedTextField(nThreads, { nThreads = it.filter(Char::isDigit) }, Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.local_model_threads)) }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            }
        },
        confirmButton = {
            Button(onClick = {
                val ctx = contextSize.toIntOrNull()?.coerceIn(512, 32_768) ?: model.contextSize
                val thr = nThreads.toIntOrNull()?.coerceIn(1, 16) ?: model.nThreads
                onSave(model.copy(name = name.trim().ifBlank { model.name }, contextSize = ctx, nThreads = thr, cpuOnly = cpuOnly))
            }, enabled = name.isNotBlank()) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

// ── Installed model row ──────────────────────────────────────────────────────

@Composable
private fun InstalledRow(
    model: LocalModel,
    selected: Boolean,
    onSelect: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        val family = LocalModelCatalog.models.firstOrNull { it.id == model.catalogId }?.familyName
        BrandLogo(BrandResolver.family(family.orEmpty()), size = 28.dp)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(model.name, style = MaterialTheme.typography.bodyMedium)
            Text(
                "${formatSize(model.sizeBytes)} · ${model.contextSize} ctx · ${model.nThreads} 线程",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                model.path,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (selected) {
            Icon(Icons.Outlined.CheckCircle, null, Modifier.size(20.dp), tint = DswTheme.colors.accent)
            Spacer(Modifier.width(6.dp))
        } else {
            TextButton(onClick = onSelect) { Text(stringResource(R.string.local_llm_use)) }
        }
        IconButton(onClick = onEdit) {
            Icon(Icons.Outlined.Edit, stringResource(R.string.local_edit), Modifier.size(18.dp))
        }
        IconButton(onClick = onDelete) {
            Icon(Icons.Outlined.Delete, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.error)
        }
    }
}

// ── Catalog row ───────────────────────────────────────────────────────────────

@Composable
private fun CatalogRow(
    model: CatalogModel,
    state: DownloadState?,
    installed: Boolean,
    lowRam: Boolean,
    partialBytes: Long,
    /** 未完成分片所属的下载源；继续下载时会沿用它。 */
    partialSource: ModelDownloadSource?,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onDiscard: () -> Unit,
    onUse: () -> Unit,
    /** 下载/使用所需的推理引擎是否可用（聊天模型看 llama.cpp，生图模型看 stable-diffusion.cpp）。 */
    engineAvailable: Boolean = LlamaCppBridge.available,
    useLabel: String? = null,
) {
    val running = state as? DownloadState.Running
    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("${model.name} · ${model.params}", style = MaterialTheme.typography.bodyMedium)
                SmallHint(model.note)
                Text(
                    "${model.quantization} · ${formatSize(if (model.isImageModel) model.totalDownloadBytes else model.sizeBytes)} · 设备内存估计 ${model.minRamGb}GB",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    "${model.repo} / ${model.fileName}",
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    sourcesLine(model),
                    style = MaterialTheme.typography.labelSmall,
                    color = DswTheme.colors.accent,
                )
                Text(
                    model.unavailableReason ?: when {
                        model.isImageModel -> "stable-diffusion.cpp · 本机离线生图 · 未逐模型实机验证"
                        model.isProjector -> "视觉投影 · 与对应聊天模型配对使用"
                        else -> "引擎含架构支持 · 文本模板已适配 · 未逐模型实机验证"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            when {
                model.unavailableReason != null -> Text("暂不可用", style = MaterialTheme.typography.labelSmall)
                installed -> {
                    Icon(Icons.Outlined.CheckCircle, null, Modifier.size(20.dp), tint = DswTheme.colors.accent)
                    Spacer(Modifier.width(6.dp))
                    TextButton(onClick = onUse, enabled = engineAvailable) { Text(useLabel ?: stringResource(R.string.local_llm_use)) }
                }
                running != null -> TextButton(onClick = onCancel, enabled = !running.verifying) {
                    Text(stringResource(R.string.local_llm_cancel))
                }
                else -> Button(onClick = onDownload, enabled = engineAvailable) {
                    Icon(Icons.Outlined.Download, null, Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        if (partialBytes > 0) stringResource(R.string.local_llm_resume, formatSize(partialBytes))
                        else stringResource(R.string.local_llm_download)
                    )
                }
            }
        }

        if (lowRam) {
            Text(
                stringResource(R.string.local_llm_ram_warning),
                modifier = Modifier.padding(top = 4.dp),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        if (running == null && partialBytes > 0 && partialSource != null && !installed) {
            Text(
                "已下载 ${formatSize(partialBytes)}，继续时沿用「${partialSource.shortLabel}」断点续传",
                modifier = Modifier.padding(top = 4.dp),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        when (state) {
            is DownloadState.Running -> {
                if (state.verifying) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                } else {
                    LinearProgressIndicator(
                        progress = { state.percent / 100f },
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    )
                }
                Text(
                    if (state.verifying) "正在校验 SHA-256…"
                    else "${state.percent}% · ${formatSize(state.downloaded)} / ${formatSize(state.total)}" +
                        (state.source?.let { " · 来自 ${it.shortLabel}" } ?: ""),
                    modifier = Modifier.padding(top = 4.dp),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            is DownloadState.Failed -> {
                Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.local_llm_download_failed, state.message),
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                    TextButton(onClick = onDiscard) { Text(stringResource(R.string.local_llm_discard)) }
                }
            }
            null -> Unit
        }
    }
}

// Collapsed headers summarize status without keeping child rows composed.
private fun catalogStatus(
    variants: List<CatalogModel>,
    installed: List<LocalModel>,
    selectedId: String?,
    states: Map<String, DownloadState>,
): String {
    val ids = variants.map { it.id }.toSet()
    val localModels = installed.filter { it.catalogId in ids }
    val downloads = (variants + variants.mapNotNull { LocalVisionCatalog.forModel(it) })
        .distinctBy { it.id }
    return buildString {
        if (localModels.isNotEmpty()) append(" · 已安装 ${localModels.size}")
        if (localModels.any { it.id == selectedId }) append(" · 使用中")
        downloads.forEach { model ->
            when (val state = states[model.id]) {
                is DownloadState.Running -> append(" · ${model.name} ${model.quantization} 下载 ${state.percent}%")
                is DownloadState.Failed -> append(" · ${model.name} ${model.quantization} 下载失败")
                null -> Unit
            }
        }
    }
}

// ── Main screen ───────────────────────────────────────────────────────────────

/**
 * 本地大模型：分「语言模型 / 视觉模型 / 生图模型」三个栏目。
 *
 * - 语言模型：纯文本对话（llama.cpp），含手动导入的 .gguf。
 * - 视觉模型：可配对视觉投影（mmproj）理解图片的对话模型。
 * - 生图模型：本机离线生图（stable-diffusion.cpp）。
 *
 * 每个模型都有 Hugging Face 官方源，以及魔搭 ModelScope / HF 镜像等中国大陆可用的下载源；
 * 首选源失败时自动兜底，所有源都按官方 SHA-256 校验。
 *
 * @param selectedId 当前已启用的本地模型 id（用于打勾）
 * @param onSelect   选择/取消选择一个本地模型；传入 null 表示退出本地大模型模式
 */
@Composable
fun LocalModelScreen(
    modifier: Modifier = Modifier,
    selectedId: String? = null,
    onSelect: (LocalModel?) -> Unit = {},
    initialKind: LocalModelKind = LocalModelKind.Language,
    onKindChanged: (LocalModelKind) -> Unit = {},
    onOpenDownloads: (() -> Unit)? = null,
    onOpenStorage: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember { LocalModelStore(context) }
    val prefs = remember { context.getSharedPreferences("local_model_download", Context.MODE_PRIVATE) }

    var tab by rememberSaveable { mutableStateOf(initialKind) }
    var installed by remember { mutableStateOf(emptyList<LocalModel>()) }
    var editing by remember { mutableStateOf<LocalModel?>(null) }
    var deleting by remember { mutableStateOf<LocalModel?>(null) }
    var importError by remember { mutableStateOf<String?>(null) }
    var importing by remember { mutableStateOf(false) }
    var catalogQuery by rememberSaveable { mutableStateOf("") }
    var smallDownloadsOnly by rememberSaveable { mutableStateOf(false) }
    var expandedGroups by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var expandedFamilies by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var expandedImports by rememberSaveable { mutableStateOf(false) }
    val catalogIds = remember { LocalModelCatalog.models.map { it.id }.toSet() }
    val importedModels = installed.filter { it.catalogId !in catalogIds }
    var source by remember { mutableStateOf(ModelDownloadSource.fromName(prefs.getString("source", null))) }

    // 加载原生库，使 available 状态在首次组合时就准确。
    remember { LlamaCppBridge.tryLoad() }
    val sdAvailable = remember { StableDiffusionBridge.tryLoad() }
    val multimodal = remember { MultimodalSettings(context) }
    var selectedImageModel by remember {
        mutableStateOf(multimodal.config.image.takeIf { it.useLocal }?.localModelId)
    }
    var deletingImage by remember { mutableStateOf<CatalogModel?>(null) }
    var imageModelsVersion by remember { mutableStateOf(0) }
    val states by ModelDownloader.states.collectAsState()
    val ramGb = remember { deviceRamGb(context) }

    // 首次进入以及每次下载状态变化（含完成）后刷新已安装列表。
    LaunchedEffect(states) {
        installed = withContext(Dispatchers.IO) { store.scanDir() }
    }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        val fileName = displayName(uri, context)
        if (!fileName.endsWith(".gguf", ignoreCase = true)) {
            importError = "请选择 .gguf 格式的文件（当前选中：$fileName）"
            return@rememberLauncherForActivityResult
        }
        if (LocalVisionCatalog.isProjectorFile(fileName)) {
            importError = "请选择聊天模型；视觉投影请到「视觉模型」栏目下载，以保证与模型配对正确。"
            return@rememberLauncherForActivityResult
        }
        if (LocalImageModelCatalog.isImageModelFile(fileName)) {
            importError = "请选择聊天模型；生图模型请到「生图模型」栏目下载。"
            return@rememberLauncherForActivityResult
        }
        importError = null
        importing = true
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val imported = SafeFileImporter.importUri(
                        context = context,
                        uri = uri,
                        destDir = store.modelsDir,
                        preferredFileName = fileName,
                        policy = SafeFileImportPolicy.SAVE_AS_UNIQUE_COPY,
                        validateStaged = { staged -> GGUFIntegrityValidator.requireValidGgufFile(staged) },
                    )
                    store.add(imported.destination.absolutePath)
                }
            }
            importing = false
            result.fold(
                onSuccess = { installed = withContext(Dispatchers.IO) { store.scanDir() } },
                onFailure = { importError = "导入失败：${it.message}" },
            )
        }
    }

    // ── 可复用的目录渲染 ──────────────────────────────────────────────────

    /** 一个模型组（同一模型的多种量化），可展开；视觉模型组额外显示视觉投影。 */
    val groupCard: @Composable (String, List<CatalogModel>) -> Unit = { groupId, variants ->
        val expanded = groupId in expandedGroups
        val defaultVariant = variants.firstOrNull { it.quantization == "Q4_K_M" } ?: variants.first()
        val rows = if (expanded) variants else emptyList()
        SectionCard {
            TextButton(onClick = {
                expandedGroups = if (expanded) expandedGroups - groupId else expandedGroups + groupId
            }) {
                Text("${defaultVariant.name} · ${variants.size} 种量化" +
                    catalogStatus(variants, installed, selectedId, states) +
                    " · ${if (expanded) "收起" else "展开"}")
            }
            rows.forEachIndexed { index, model ->
                CatalogRow(
                    model = model,
                    state = states[model.id],
                    installed = installed.any { it.catalogId == model.id },
                    lowRam = ramGb < model.minRamGb,
                    // states 变化时重新读取，取消/失败后能显示断点进度。
                    partialBytes = remember(states, model.id) { ModelDownloader.partialBytes(context, model) },
                    partialSource = remember(states, model.id) { ModelDownloader.partialSource(context, model) },
                    onDownload = {
                        ModelDownloader.clearState(model.id)
                        ModelDownloader.start(context, model, source)
                    },
                    onCancel = { ModelDownloader.cancel(model.id) },
                    onDiscard = { ModelDownloader.discard(context, model) },
                    onUse = {
                        installed.firstOrNull { it.catalogId == model.id }?.let(onSelect)
                    },
                )
                installed.filter { it.catalogId == model.id }.forEach { local ->
                    InstalledRow(
                        model = local,
                        selected = local.id == selectedId,
                        onSelect = { onSelect(local) },
                        onEdit = { editing = local },
                        onDelete = { deleting = local },
                    )
                }
                if (index != rows.lastIndex) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
            if (expanded) LocalVisionCatalog.forModel(defaultVariant)?.let { projector ->
                val ready = remember(states, projector.id) {
                    File(store.modelsDir, projector.storageFileName).let { it.isFile && it.length() == projector.sizeBytes }
                }
                HorizontalDivider()
                if (ready) Text("视觉投影已安装 · ${projector.name}", Modifier.padding(14.dp))
                else CatalogRow(
                    model = projector, state = states[projector.id], installed = false,
                    lowRam = ramGb < projector.minRamGb,
                    partialBytes = remember(states, projector.id) { ModelDownloader.partialBytes(context, projector) },
                    partialSource = remember(states, projector.id) { ModelDownloader.partialSource(context, projector) },
                    onDownload = {
                        ModelDownloader.clearState(projector.id)
                        ModelDownloader.start(context, projector, source)
                    },
                    onCancel = { ModelDownloader.cancel(projector.id) },
                    onDiscard = { ModelDownloader.discard(context, projector) }, onUse = {},
                )
            }
        }
    }

    /** 家族卡片（可折叠），展开后列出该家族的模型组。 */
    val familyList: @Composable (Map<String, Map<String, List<CatalogModel>>>) -> Unit = { families ->
        families.forEach { (family, groups) ->
            val familyExpanded = family in expandedFamilies
            Surface(
                onClick = {
                    expandedFamilies = if (familyExpanded) expandedFamilies - family else expandedFamilies + family
                },
                modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp).semantics {
                    stateDescription = if (familyExpanded) "已展开" else "已收起"
                },
                shape = MaterialTheme.shapes.large,
                color = DswTheme.colors.bgLayer1,
                border = BorderStroke(1.dp, DswTheme.colors.borderL2),
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    BrandLogo(BrandResolver.family(family))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(family, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Text(
                            "${groups.size} 个模型 · ${groups.values.sumOf { it.size }} 种量化" +
                                catalogStatus(groups.values.flatten(), installed, selectedId, states),
                            style = MaterialTheme.typography.bodySmall,
                            color = DswTheme.colors.labelSecondary,
                        )
                    }
                    Icon(
                        if (familyExpanded) Icons.Outlined.KeyboardArrowDown else Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                        contentDescription = null,
                        modifier = Modifier.size(22.dp),
                        tint = DswTheme.colors.labelTertiary,
                    )
                }
            }
            if (familyExpanded) groups.forEach { (groupId, variants) -> groupCard(groupId, variants) }
        }
    }

    Column(modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            onOpenDownloads?.let { open -> OutlinedButton(onClick = open, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.settings_downloads)) } }
            onOpenStorage?.let { open -> OutlinedButton(onClick = open, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.settings_model_storage)) } }
        }

        if (!LlamaCppBridge.available) {
            Surface(
                modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.secondaryContainer,
            ) {
                Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(
                        Icons.Outlined.Warning, null,
                        Modifier.size(18.dp).padding(top = 2.dp),
                        tint = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                    Text(
                        stringResource(R.string.local_models_native_warning),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                }
            }
        }

        SettingsHeading(stringResource(R.string.local_llm_title))
        SmallHint(stringResource(R.string.local_llm_subtitle, ramGb), Modifier.padding(bottom = 12.dp))

        // 当前使用中的模型一目了然，不必翻栏目查找。
        SectionCard {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                val chat = installed.firstOrNull { it.id == selectedId }
                val chatKind = chat?.let { m -> LocalModelCatalog.find(m.catalogId)?.let(LocalModelCatalog::kindOf) }
                Text(
                    "对话模型：" + (chat?.let { it.name + if (chatKind == LocalModelKind.Vision) "（支持图片理解）" else "" } ?: "未选择"),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    "生图模型：" + (LocalImageModelCatalog.find(selectedImageModel)?.let { "${it.name} · ${it.quantization}" } ?: "未使用本机模型"),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }

        // 下载源：所有栏目共用。
        Text(
            stringResource(R.string.local_llm_source),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 6.dp)) {
            val options = ModelDownloadSource.pickerOrder
            options.forEachIndexed { index, option ->
                SegmentedButton(
                    selected = source == option,
                    onClick = {
                        source = option
                        prefs.edit().putString("source", option.name).apply()
                    },
                    shape = SegmentedButtonDefaults.itemShape(index, options.size),
                    icon = {},
                ) { Text(option.shortLabel, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
        }
        SmallHint(
            "当前首选：${source.label}。" + stringResource(R.string.local_source_hint),
            Modifier.padding(bottom = 16.dp),
        )

        // 栏目切换
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(bottom = 14.dp)) {
            val tabs = listOf(
                LocalModelKind.Language to stringResource(R.string.local_tab_language),
                LocalModelKind.Vision to stringResource(R.string.local_tab_vision),
                LocalModelKind.Image to stringResource(R.string.local_tab_image),
            )
            tabs.forEachIndexed { index, (kind, label) ->
                SegmentedButton(
                    selected = tab == kind,
                    onClick = { tab = kind; onKindChanged(kind) },
                    shape = SegmentedButtonDefaults.itemShape(index, tabs.size),
                    icon = {},
                ) { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
        }

        when (tab) {
            LocalModelKind.Language -> {
                val visibleFamilies = remember(catalogQuery, smallDownloadsOnly) {
                    LocalModelCatalog.families(catalogQuery, smallDownloadsOnly, LocalModelKind.Language)
                }
                val visibleGroupCount = visibleFamilies.values.sumOf { it.size }
                val allLanguage = remember { LocalModelCatalog.models.filter { LocalModelCatalog.kindOf(it) == LocalModelKind.Language } }
                OutlinedTextField(
                    value = catalogQuery, onValueChange = { catalogQuery = it },
                    modifier = Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text("搜索模型 / 仓库 / 量化（如 Qwen、Q3_K_M）") },
                )
                FilterChip(
                    selected = smallDownloadsOnly, onClick = { smallDownloadsOnly = !smallDownloadsOnly },
                    label = { Text("仅显示文件 ≤ 2 GiB") },
                )
                SmallHint(
                    "共 ${allLanguage.map { it.groupId }.distinct().size} 个语言模型 / ${allLanguage.size} 个量化，" +
                        "当前显示 $visibleGroupCount 个。内存为粗略设备总内存估计，不保证可运行；上下文、KV 缓存、系统及其他应用另占空间。" +
                        "工具调用通过文本协议提供；较低位数量化可能降低质量。需要看图请到「视觉模型」。",
                    Modifier.padding(vertical = 8.dp),
                )
                if (visibleGroupCount == 0) SmallHint("没有匹配的模型，请调整搜索或筛选。", Modifier.padding(bottom = 8.dp))
                familyList(visibleFamilies)

                // 无目录关联的导入模型也收纳在可折叠组内。
                if (importedModels.isNotEmpty()) {
                    SectionCard {
                        TextButton(onClick = { expandedImports = !expandedImports }) {
                            Text("导入模型 · 已安装 ${importedModels.size}" +
                                (if (importedModels.any { it.id == selectedId }) " · 使用中" else "") +
                                " · ${if (expandedImports) "收起" else "展开"}")
                        }
                        if (expandedImports) importedModels.forEach { model ->
                            InstalledRow(
                                model = model,
                                selected = model.id == selectedId,
                                onSelect = { onSelect(model) },
                                onEdit = { editing = model },
                                onDelete = { deleting = model },
                            )
                        }
                    }
                }

                OutlinedButton(
                    onClick = { launcher.launch(arrayOf("*/*")) }, enabled = !importing,
                    modifier = Modifier.padding(top = 4.dp, bottom = 8.dp),
                ) {
                    if (importing) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(stringResource(R.string.local_llm_import))
                }
                importError?.let { msg ->
                    Text(
                        msg,
                        modifier = Modifier.padding(bottom = 8.dp),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }

            LocalModelKind.Vision -> {
                val visionGroups = remember {
                    LocalModelCatalog.families(kind = LocalModelKind.Vision).values.flatMap { it.entries }
                }
                SmallHint(
                    "视觉模型 = 聊天模型 + 视觉投影（mmproj）。两者都下载后选用该模型，在对话里发送图片即可让模型识图；" +
                        "不发图片时它也能当普通语言模型使用。视觉投影按模型固定配对、各量化通用，额外占用内存。音频、视频暂未接入。",
                    Modifier.padding(bottom = 12.dp),
                )
                visionGroups.forEach { (groupId, variants) -> groupCard(groupId, variants) }
            }

            LocalModelKind.Image -> {
                // 本机生图模型：下载与否由用户决定，下载后可在这里或「多模态」中选用。
                SmallHint(
                    "在手机上离线生成图片（stable-diffusion.cpp，仅 CPU）。下载后点「设为生图模型」，或在「设置 → 多模态 → 生图模型」选择「本机模型」，" +
                        "对话里的生图工具就会调用它。蒸馏模型（SDXS、SD-Turbo）只需 1～4 步，适合手机；SD1.5 需要 20 步，CPU 上会很慢。",
                    Modifier.padding(bottom = 8.dp),
                )
                if (!sdAvailable) Text(
                    "本机生图引擎不可用（需要 arm64-v8a 设备）。",
                    modifier = Modifier.padding(bottom = 8.dp), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
                LocalImageModelCatalog.models.forEach { model ->
                    val imageInstalled = remember(states, imageModelsVersion, model.id) { LocalImageModelCatalog.isInstalled(context, model) }
                    SectionCard {
                        CatalogRow(
                            model = model,
                            state = states[model.id],
                            installed = imageInstalled,
                            lowRam = ramGb < model.minRamGb,
                            partialBytes = remember(states, model.id) { ModelDownloader.partialBytes(context, model) },
                            partialSource = remember(states, model.id) { ModelDownloader.partialSource(context, model) },
                            onDownload = {
                                ModelDownloader.clearState(model.id)
                                ModelDownloader.start(context, model, source)
                            },
                            onCancel = { ModelDownloader.cancel(model.id) },
                            onDiscard = { ModelDownloader.discard(context, model) },
                            onUse = {
                                multimodal.updateImage(multimodal.config.image.copy(useLocal = true, useCustom = false, localModelId = model.id))
                                selectedImageModel = model.id
                            },
                            engineAvailable = sdAvailable,
                            useLabel = if (selectedImageModel == model.id) "生图使用中" else "设为生图模型",
                        )
                        if (imageInstalled) Row(
                            Modifier.fillMaxWidth().padding(horizontal = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                if (selectedImageModel == model.id) "已在「多模态」中选为生图模型" else "已下载",
                                modifier = Modifier.weight(1f), style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            TextButton(onClick = { deletingImage = model }) { Text(stringResource(R.string.delete)) }
                        }
                    }
                }
            }
        }

        Text(
            stringResource(R.string.local_llm_storage_dir, store.modelsDir.absolutePath),
            modifier = Modifier.padding(top = 4.dp),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
    }

    editing?.let { model ->
        EditModelDialog(
            model = model,
            onDismiss = { editing = null },
            onSave = { updated ->
                store.update(updated)
                installed = store.list()
                editing = null
            },
        )
    }

    deletingImage?.let { model ->
        AlertDialog(
            onDismissRequest = { deletingImage = null },
            title = { Text("删除生图模型？") },
            text = { Text("将删除 ${model.name} · ${model.quantization}（${formatSize(if (model.isImageModel) model.totalDownloadBytes else model.sizeBytes)}）。之后可以重新下载。") },
            confirmButton = {
                Button(onClick = {
                    ModelDownloader.cancel(model.id)
                    LocalImageModelCatalog.delete(context, model)
                    if (selectedImageModel == model.id) {
                        multimodal.updateImage(multimodal.config.image.copy(localModelId = null))
                        selectedImageModel = null
                    }
                    imageModelsVersion++
                    deletingImage = null
                }) { Text(stringResource(R.string.delete)) }
            },
            dismissButton = { TextButton(onClick = { deletingImage = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }

    deleting?.let { model ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.local_llm_delete_title)) },
            text = { Text(stringResource(R.string.local_llm_delete_message, model.name, formatSize(model.sizeBytes))) },
            confirmButton = {
                Button(onClick = {
                    val wasSelected = model.id == selectedId
                    store.remove(model.id, deleteFile = true)
                    installed = store.list()
                    deleting = null
                    if (wasSelected) onSelect(null)
                }) { Text(stringResource(R.string.delete)) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}
