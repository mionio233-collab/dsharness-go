package io.github.hakunm.deepseekharness.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.key
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import io.github.hakunm.deepseekharness.R
import io.github.hakunm.deepseekharness.local.CustomApi
import io.github.hakunm.deepseekharness.local.CustomApiClient
import io.github.hakunm.deepseekharness.local.LocalImageModelCatalog
import io.github.hakunm.deepseekharness.local.LocalProtocol
import io.github.hakunm.deepseekharness.local.LocalProviderStore
import io.github.hakunm.deepseekharness.local.MediaModelFilter
import io.github.hakunm.deepseekharness.local.MultimodalSettings
import io.github.hakunm.deepseekharness.local.ModelFetchResult
import io.github.hakunm.deepseekharness.local.VideoProtocol
import io.github.hakunm.deepseekharness.local.generate
import io.github.hakunm.deepseekharness.ui.theme.DswTheme
import kotlinx.coroutines.launch

/** 生图来源。由 [io.github.hakunm.deepseekharness.local.ImageSetting] 的两个布尔字段推导，存储格式不变。 */
private enum class ImageMode { Provider, Local, Custom }
enum class MediaCapability { Image, Music, Video }

/**
 * 设置 → 多模态。
 *
 * 版式：生图 / 音乐 / 视频各占一张卡片。生图的三种来源用纵向单选列表（标题 + 一行说明），
 * 选中项的具体配置紧跟在列表下方，避免窄屏上横排按钮被挤压、文字竖排或被截断。
 */
@Composable
fun MultimodalSettingsSection(
    modifier: Modifier = Modifier,
    onOpenLocalModels: (() -> Unit)? = null,
    onConfigurationChanged: () -> Unit = {},
    capability: MediaCapability? = null,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val settings = remember { MultimodalSettings(context) }
    val providerStore = remember { LocalProviderStore(context) }
    var providers by remember { mutableStateOf(providerStore.load().filter { it.protocol == LocalProtocol.OpenAI && it.apiKey.isNotBlank() }) }
    val scope = rememberCoroutineScope()
    val apiClient = remember { CustomApiClient() }
    val imageClient = remember { io.github.hakunm.deepseekharness.local.LocalImageClient() }
    val inAppViewer = io.github.hakunm.deepseekharness.ui.viewer.LocalInAppViewer.current
    var refreshingProviders by remember { mutableStateOf(false) }
    var providerNotice by remember { mutableStateOf<String?>(null) }
    var testingImage by remember { mutableStateOf(false) }
    var imageTestNotice by remember { mutableStateOf<String?>(null) }
    var config by remember { mutableStateOf(settings.config) }
    val options = providers.flatMap { p -> p.models.map { m -> p to m } }

    Column(modifier.fillMaxWidth().padding(bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        // ── 生图 ────────────────────────────────────────────────────────────
        if (capability == null || capability == MediaCapability.Image) {
        MediaCard(stringResource(R.string.mm_image), stringResource(R.string.mm_image_section_desc)) {
            val image = config.image
            val mode = when {
                image.useLocal -> ImageMode.Local
                image.useCustom -> ImageMode.Custom
                else -> ImageMode.Provider
            }
            Column(Modifier.fillMaxWidth().selectableGroup()) {
                listOf(
                    Triple(ImageMode.Provider, R.string.mm_image_builtin, R.string.mm_image_mode_provider_desc),
                    Triple(ImageMode.Local, R.string.mm_image_local, R.string.mm_image_mode_local_desc),
                    Triple(ImageMode.Custom, R.string.mm_source_custom, R.string.mm_image_mode_custom_desc),
                ).forEach { (option, title, desc) ->
                    ChoiceRow(
                        title = stringResource(title),
                        description = stringResource(desc),
                        selected = mode == option,
                        onClick = {
                            val updated = when (option) {
                                ImageMode.Provider -> image.copy(useCustom = false, useLocal = false)
                                ImageMode.Local -> image.copy(useCustom = false, useLocal = true)
                                ImageMode.Custom -> image.copy(useCustom = true, useLocal = false)
                            }
                            settings.updateImage(updated); config = settings.config
                        },
                    )
                }
            }
            HorizontalDivider(Modifier.padding(vertical = 4.dp), color = DswTheme.colors.borderL2)

            when (mode) {
                ImageMode.Local -> {
                    val installed = remember { LocalImageModelCatalog.installed(context) }
                    val current = installed.firstOrNull { it.id == image.localModelId }
                    // 只装了一个模型时直接选中，省一步。
                    if (current == null && installed.size == 1) {
                        LaunchedEffect(Unit) {
                            settings.updateImage(image.copy(localModelId = installed.first().id)); config = settings.config
                        }
                    }
                    if (installed.isEmpty()) {
                        Hint(stringResource(R.string.mm_image_local_none))
                    } else {
                        FieldLabel(stringResource(R.string.mm_image_model_label))
                        SelectorField(
                            title = current?.name ?: stringResource(R.string.mm_image_local_pick),
                            subtitle = current?.let { "${it.quantization} · ${it.params}" },
                            items = installed.map { model ->
                                SelectorItem(model.name, "${model.quantization} · ${model.params}", current?.id == model.id) {
                                    settings.updateImage(image.copy(localModelId = model.id)); config = settings.config
                                }
                            },
                        )
                        Hint(stringResource(R.string.mm_image_local_hint))
                        Hint("聊天里的生图统一使用这里的设置；API 供应商的图片生成模型不会出现在聊天模型列表，避免绕过本机生图。")
                    }
                    onOpenLocalModels?.let { open ->
                        OutlinedButton(onClick = open, modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.mm_manage_local_models))
                        }
                    }
                }
                ImageMode.Custom -> {
                    CustomApiCard(image.custom, stringResource(R.string.mm_image), "https://api.openai.com/v1", "gpt-image-1",
                        modelFilter = MediaModelFilter.image) {
                        settings.updateImage(image.copy(custom = it)); config = settings.config
                    }
                    Hint(stringResource(R.string.mm_image_custom_hint))
                }
                ImageMode.Provider -> {
                    OutlinedButton(onClick = {
                        scope.launch {
                            refreshingProviders = true
                            providerNotice = null
                            var updated = 0
                            var failed = 0
                            try {
                                for (provider in providers) {
                                    when (val result = apiClient.discoverModels(provider.baseUrl, provider.apiKey)) {
                                        is ModelFetchResult.Success -> {
                                            // Never overwrite a service edited while this request was in flight.
                                            if (result.allModels.isNotEmpty() && providerStore.load().find { it.id == provider.id } == provider) {
                                                providerStore.upsert(provider.copy(models = (provider.models + result.allModels).distinct()))
                                                updated++
                                            } else failed++
                                        }
                                        is ModelFetchResult.Failure -> failed++
                                    }
                                }
                                providers = providerStore.load().filter { it.protocol == LocalProtocol.OpenAI && it.apiKey.isNotBlank() }
                                onConfigurationChanged()
                                providerNotice = if (failed == 0) resources.getString(R.string.mm_fetch_provider_success, updated)
                                    else resources.getString(R.string.mm_fetch_provider_partial, updated, failed)
                            } finally { refreshingProviders = false }
                        }
                    }, enabled = providers.isNotEmpty() && !refreshingProviders, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(if (refreshingProviders) R.string.mm_api_fetching else R.string.mm_fetch_models))
                    }
                    providerNotice?.let { Hint(it) }
                    val providerId = image.providerId ?: config.imageProvider
                    val model = image.model ?: config.imageModel
                    val current = options.find { (p, m) -> p.id == providerId && m == model }
                    val autoTitle = stringResource(R.string.mm_image_auto_short)
                    val autoDesc = stringResource(R.string.mm_image_auto_desc)
                    FieldLabel(stringResource(R.string.mm_image_model_label))
                    SelectorField(
                        title = current?.second ?: autoTitle,
                        subtitle = current?.first?.name ?: autoDesc,
                        items = listOf(
                            SelectorItem(autoTitle, autoDesc, current == null) {
                                settings.updateImage(image.copy(providerId = null, model = null)); config = settings.config
                            },
                        ) + options.map { (p, m) ->
                            SelectorItem(m, p.name, current?.first?.id == p.id && current.second == m) {
                                settings.updateImage(image.copy(providerId = p.id, model = m)); config = settings.config
                            }
                        },
                    )
                    Hint(stringResource(if (options.isEmpty()) R.string.mm_image_no_provider else R.string.mm_image_hint))
                }
            }

            // Quick connectivity test: writes strictly into app cache (NEVER into active bound workspace!)
            HorizontalDivider(Modifier.padding(vertical = 4.dp), color = DswTheme.colors.borderL2)
            OutlinedButton(
                onClick = {
                    val target = settings.resolveImage(providerStore.load(), LocalModeController.get(context).provider)
                    if (target == null) {
                        imageTestNotice = "当前未配置可用的生图模型，请先选择或配置。"
                        return@OutlinedButton
                    }
                    scope.launch {
                        testingImage = true
                        imageTestNotice = null
                        try {
                            val bytes = target.generate(
                                imageClient,
                                "A cute minimalist blue whale sitting on a frosted aurora glass desk, studio lighting, crisp illustration",
                            )
                            val testFile = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                val dir = java.io.File(context.cacheDir, "dsh-connectivity-tests").apply { mkdirs() }
                                val out = java.io.File(dir, "image-test-${System.currentTimeMillis()}.png")
                                io.github.hakunm.deepseekharness.local.SafeFileImporter.writeBytesAtomically(out, bytes)
                                out
                            }
                            imageTestNotice = "生图连通性测试成功（仅保存在临时缓存，不写入工作区）"
                            inAppViewer.openFile(testFile, "生图连通性测试.png", "image/png")
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            imageTestNotice = "测试失败：${e.message ?: "请检查 API Key、网络或本地模型"}"
                        } finally {
                            testingImage = false
                        }
                    }
                },
                enabled = !testingImage,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(if (testingImage) "正在测试生图连通性…" else "测试当前生图配置")
            }
            imageTestNotice?.let { Hint(it) }
        }

        }
        // ── 音乐 ────────────────────────────────────────────────────────────
        if (capability == null || capability == MediaCapability.Music) {
        MediaCard(stringResource(R.string.mm_music), null) {
            CustomApiCard(config.music.api, stringResource(R.string.mm_music), "https://api.minimaxi.com/v1", "music-2.6",
                modelFilter = MediaModelFilter.music) {
                settings.updateMusic(config.music.copy(api = it)); config = settings.config
            }
            Hint(stringResource(R.string.mm_music_hint))
        }

        }
        // ── 视频 ────────────────────────────────────────────────────────────
        if (capability == null || capability == MediaCapability.Video) {
        MediaCard(stringResource(R.string.mm_video), null) {
            val video = config.video
            FieldLabel(stringResource(R.string.mm_video_protocol))
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                VideoProtocol.entries.forEachIndexed { index, protocol ->
                    SegmentedButton(
                        selected = video.protocol == protocol,
                        onClick = { settings.updateVideo(video.copy(protocol = protocol)); config = settings.config },
                        shape = SegmentedButtonDefaults.itemShape(index, VideoProtocol.entries.size),
                        icon = {},
                    ) {
                        Text(
                            stringResource(if (protocol == VideoProtocol.Seedance) R.string.mm_video_seedance else R.string.mm_video_minimax),
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            key(video.protocol) {
            CustomApiCard(video.api, stringResource(R.string.mm_video), video.protocol.defaultBaseUrl, video.protocol.modelHint,
                modelFilter = MediaModelFilter.video(video.protocol)) {
                settings.updateVideo(video.copy(api = it)); config = settings.config
            }
            }
            Hint(stringResource(R.string.mm_video_hint))
        }
        }
    }
}

// ── 版式组件 ─────────────────────────────────────────────────────────────────

@Composable
private fun MediaCard(title: String, description: String?, content: @Composable ColumnScope.() -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = DswTheme.colors.bgLayer1,
        border = BorderStroke(1.dp, DswTheme.colors.borderL2),
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                if (description != null) Hint(description)
            }
            content()
        }
    }
}

/** 单选行：整行可点，标题一行、说明最多两行，窄屏下不会挤压。 */
@Composable
private fun ChoiceRow(title: String, description: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .selectable(selected = selected, onClick = onClick, role = Role.RadioButton)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                description, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun FieldLabel(text: String) {
    Text(text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

private class SelectorItem(val title: String, val subtitle: String?, val selected: Boolean, val onClick: () -> Unit)

/** 下拉选择框：主标题 + 副标题两行显示，长名称不会把说明挤掉。 */
@Composable
private fun SelectorField(title: String, subtitle: String?, items: List<SelectorItem>) {
    var expanded by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth()) {
        Surface(
            onClick = { expanded = true },
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        ) {
            Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (!subtitle.isNullOrBlank()) Text(
                        subtitle, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                }
                Icon(Icons.Outlined.ExpandMore, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            items.forEach { item ->
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(item.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (!item.subtitle.isNullOrBlank()) Text(
                                item.subtitle, style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                    },
                    trailingIcon = { if (item.selected) Icon(Icons.Outlined.Check, null) },
                    onClick = { item.onClick(); expanded = false },
                )
            }
        }
    }
}

private fun hostOf(url: String): String =
    runCatching { java.net.URI(url.trim()).host }.getOrNull()?.takeIf { it.isNotBlank() } ?: url.trim()

@Composable
private fun CustomApiCard(
    api: CustomApi,
    label: String,
    baseUrlHint: String,
    modelHint: String,
    /** 获取模型后只保留匹配的模型（如视频只留 Seedance / 海螺）。 */
    modelFilter: (String) -> Boolean = { true },
    onUpdate: (CustomApi) -> Unit,
) {
    var showDialog by remember { mutableStateOf(false) }
    var fetchOnOpen by remember { mutableStateOf(false) }
    val apiClient = remember { CustomApiClient() }

    if (api.model.isBlank()) {
        OutlinedButton(onClick = { showDialog = true }, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.mm_api_add, label), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    } else {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surfaceVariant,
        ) {
            Row(Modifier.padding(start = 14.dp, top = 6.dp, bottom = 6.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(api.model, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        hostOf(api.baseUrl), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(onClick = { showDialog = true }) {
                    Icon(Icons.Outlined.Edit, stringResource(R.string.mm_api_edit, label), Modifier.size(20.dp))
                }
                IconButton(onClick = { onUpdate(CustomApi()) }) {
                    Icon(Icons.Outlined.Close, stringResource(R.string.delete), Modifier.size(20.dp))
                }
            }
        }
    }

    if (api.baseUrl.isNotBlank() && api.apiKey.isNotBlank()) {
        OutlinedButton(onClick = { fetchOnOpen = true; showDialog = true }, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.mm_fetch_models))
        }
    }
    if (showDialog) {
        val scope = rememberCoroutineScope()
        var tempApi by remember { mutableStateOf(api) }
        var fetchingInDialog by remember { mutableStateOf(false) }
        var dialogModels by remember { mutableStateOf(api.availableModels.filter(modelFilter)) }
        var allModels by remember { mutableStateOf(api.availableModels) }
        var fetchFailure by remember { mutableStateOf<ModelFetchResult.Failure?>(null) }
        var fetchedOnce by remember { mutableStateOf(false) }
        fun fetchModels() {
            if (fetchingInDialog) return
            fetchingInDialog = true
            fetchFailure = null
            scope.launch {
                try {
                    when (val result = apiClient.discoverModels(tempApi.baseUrl, tempApi.apiKey, modelFilter)) {
                        is ModelFetchResult.Success -> {
                            dialogModels = result.models
                            allModels = result.allModels
                            tempApi = tempApi.copy(availableModels = result.allModels)
                        }
                        is ModelFetchResult.Failure -> fetchFailure = result
                    }
                    fetchedOnce = true
                } finally { fetchingInDialog = false }
            }
        }
        LaunchedEffect(Unit) {
            if (fetchOnOpen) { fetchOnOpen = false; fetchModels() }
        }
        Dialog(onDismissRequest = { showDialog = false }) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.extraLarge,
                color = MaterialTheme.colorScheme.surface,
            ) {
                Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(stringResource(R.string.mm_api_edit, label), style = MaterialTheme.typography.titleMedium)
                    OutlinedTextField(tempApi.baseUrl, { tempApi = tempApi.copy(baseUrl = it, availableModels = emptyList()); dialogModels = emptyList(); allModels = emptyList(); fetchedOnce = false; fetchFailure = null }, Modifier.fillMaxWidth(),
                        enabled = !fetchingInDialog,
                        label = { Text("Base URL") }, placeholder = { Text(baseUrlHint) }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                    OutlinedTextField(tempApi.apiKey, { tempApi = tempApi.copy(apiKey = it, availableModels = emptyList()); dialogModels = emptyList(); allModels = emptyList(); fetchedOnce = false; fetchFailure = null }, Modifier.fillMaxWidth(),
                        enabled = !fetchingInDialog,
                        label = { Text("API Key") }, singleLine = true, visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
                    OutlinedTextField(tempApi.model, { tempApi = tempApi.copy(model = it) }, Modifier.fillMaxWidth(),
                        label = { Text(stringResource(R.string.mm_model)) }, placeholder = { Text(modelHint) }, singleLine = true)
                            OutlinedButton(
                                onClick = { fetchModels() },
                                enabled = tempApi.baseUrl.isNotBlank() && tempApi.apiKey.isNotBlank() && !fetchingInDialog,
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text(stringResource(if (fetchingInDialog) R.string.mm_api_fetching else R.string.mm_fetch_models)) }
                    fetchFailure?.let { failure -> Hint(when {
                        failure.status == 401 || failure.status == 403 -> stringResource(R.string.mm_fetch_auth_error)
                        failure.status != null -> stringResource(R.string.mm_fetch_http_error, failure.status)
                        failure.invalidResponse -> stringResource(R.string.mm_fetch_invalid_response)
                        else -> stringResource(R.string.mm_fetch_network_error)
                    }) }
                    if (fetchedOnce && fetchFailure == null && dialogModels.isEmpty() && !fetchingInDialog) {
                        Hint(stringResource(R.string.mm_api_no_models))
                    }
                    if (allModels.size > dialogModels.size) {
                        TextButton(onClick = { dialogModels = allModels }) { Text(stringResource(R.string.mm_fetch_all_models)) }
                    }
                    if (dialogModels.isNotEmpty()) {
                        FieldLabel(stringResource(R.string.mm_api_available))
                        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 180.dp)) {
                            items(dialogModels.size) { index ->
                                val name = dialogModels[index]
                                DropdownMenuItem(
                                    text = { Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                    trailingIcon = { if (tempApi.model == name) Icon(Icons.Outlined.Check, null) },
                                    onClick = { tempApi = tempApi.copy(model = name) },
                                )
                            }
                        }
                    }
                    Row(Modifier.align(Alignment.End), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { showDialog = false }) { Text(stringResource(R.string.cancel)) }
                        Button(onClick = { onUpdate(tempApi); showDialog = false },
                            enabled = !fetchingInDialog && tempApi.baseUrl.isNotBlank() && tempApi.apiKey.isNotBlank() && tempApi.model.isNotBlank()) {
                            Text(stringResource(R.string.save))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Hint(text: String) {
    Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
}
