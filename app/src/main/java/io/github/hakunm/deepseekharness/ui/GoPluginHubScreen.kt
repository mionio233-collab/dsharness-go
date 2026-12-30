package io.github.hakunm.deepseekharness.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.hakunm.deepseekharness.BuildConfig
import io.github.hakunm.deepseekharness.plugins.*
import io.github.hakunm.deepseekharness.shared.design.GlassTier
import io.github.hakunm.deepseekharness.shared.design.GlassVariant
import io.github.hakunm.deepseekharness.ui.glass.DswGlassButton
import io.github.hakunm.deepseekharness.ui.glass.DswGlassIconButton
import io.github.hakunm.deepseekharness.ui.glass.DswGlassSearchBar
import io.github.hakunm.deepseekharness.ui.glass.DswGlassSurface
import io.github.hakunm.deepseekharness.ui.glass.DswGlassTabs
import io.github.hakunm.deepseekharness.ui.theme.DswTheme
import kotlinx.coroutines.*

private class PluginReview(plugin: GoPlugin, source: String, enable: Boolean = false, readOnly: Boolean = false) {
    val plugin = plugin
    val source = source
    val enable = enable
    val readOnly = readOnly
}

@Composable
fun GoPluginHubScreen(onBack: (() -> Unit)? = null, onOpenDesktop: (() -> Unit)? = null) {
    val colors = DswTheme.colors
    val context = LocalContext.current
    val store = remember { GoPluginStore.get(context) }
    val state by store.state.collectAsState()
    val ready by store.ready.collectAsState()
    val loadError by store.loadError.collectAsState()
    val market = remember { GoMarketplace(context.applicationContext) }
    val scope = rememberCoroutineScope()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var query by rememberSaveable { mutableStateOf("") }
    var source by rememberSaveable { mutableStateOf<String?>(null) }
    var sourceInput by rememberSaveable { mutableStateOf("") }
    val catalogSource = source ?: state.catalogUrl.ifBlank { GoMarketplace.PUBLIC_CATALOG }
    var cards by remember { mutableStateOf<List<GoMarketCard>>(emptyList()) }
    var category by rememberSaveable { mutableStateOf("全部") }
    var showSources by rememberSaveable { mutableStateOf(false) }
    var loadNotice by remember { mutableStateOf("") }
    var activation by remember { mutableStateOf<GoPlugin?>(null) }
    var repositories by remember { mutableStateOf<List<GoRepository>>(emptyList()) }
    var page by rememberSaveable { mutableIntStateOf(1) }
    var revision by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var review by remember { mutableStateOf<PluginReview?>(null) }
    var remove by remember { mutableStateOf<InstalledGoPlugin?>(null) }
    val listState = rememberLazyListState()
    var pauseSprites by remember { mutableStateOf(false) }
    LaunchedEffect(listState.isScrollInProgress) {
        if (listState.isScrollInProgress) {
            pauseSprites = true
        } else {
            delay(180L)
            pauseSprites = false
        }
    }
    val pendingPreviewKey = remember(cards) {
        cards.filter { it.preview == null && it.source.isNotBlank() }.joinToString("|") { it.entry.id }
    }
    LaunchedEffect(pendingPreviewKey, tab) {
        if (tab != 0 || pendingPreviewKey.isEmpty()) return@LaunchedEffect
        val targets = cards.filter { it.preview == null && it.source.isNotBlank() }
        if (targets.isEmpty()) return@LaunchedEffect
        val semaphore = kotlinx.coroutines.sync.Semaphore(3)
        val batchMutex = kotlinx.coroutines.sync.Mutex()
        val fetched = linkedMapOf<String, GoPlugin>()
        coroutineScope {
            targets.map { card ->
                async(Dispatchers.IO) {
                    semaphore.acquire()
                    val plugin = try {
                        runCatching { market.fetch(card.entry, card.source) }.getOrNull()
                    } finally {
                        semaphore.release()
                    }
                    if (plugin != null) {
                        var commitBatch: Map<String, GoPlugin>? = null
                        batchMutex.lock()
                        try {
                            fetched[card.entry.id] = plugin
                            if (fetched.size >= 3) {
                                commitBatch = fetched.toMap()
                                fetched.clear()
                            }
                        } finally {
                            batchMutex.unlock()
                        }
                        if (commitBatch != null) {
                            withContext(Dispatchers.Main.immediate) {
                                cards = cards.map { cur ->
                                    val p = commitBatch!![cur.entry.id]
                                    if (p != null && cur.preview == null) cur.copy(preview = p) else cur
                                }
                            }
                        }
                    }
                }
            }.awaitAll()
        }
        val remaining = batchMutex.let {
            it.lock()
            try { fetched.toMap().also { fetched.clear() } } finally { it.unlock() }
        }
        if (remaining.isNotEmpty()) {
            cards = cards.map { cur ->
                val p = remaining[cur.entry.id]
                if (p != null && cur.preview == null) cur.copy(preview = p) else cur
            }
        }
    }
    val filteredCards = remember(cards, query, category) { cards.filter { it.matches(query, category) } }
    val exportFile = remember { java.io.File(context.cacheDir, "go-plugin-export.json") }
    fun action(block: suspend () -> Unit) {
        if (busy) return
        scope.launch {
            busy = true; message = ""
            try { block() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { message = e.message ?: "操作失败" }
            finally { busy = false }
        }
    }
    val inAppViewer = io.github.hakunm.deepseekharness.ui.viewer.LocalInAppViewer.current
    fun decode(text: String): GoPlugin = GoPluginFormat.decode(text, BuildConfig.VERSION_CODE).also(GoPluginStore::validate)
    fun open(url: String) { inAppViewer.openUrl(url) }
    fun enable(plugin: GoPlugin) {
        val conflicts = state.active().filter { it.id != plugin.id && GoPluginStore.overlaps(it, plugin) }
        if (conflicts.isNotEmpty()) activation = plugin
        else action { withContext(Dispatchers.IO) { store.setEnabled(plugin.id, true) }; message = "已启用 ${plugin.name}" }
    }
    BackHandler(enabled = review != null || tab == 1 || tab == 4 || onBack != null) {
        if (!busy) when { review != null -> review = null; tab == 1 -> tab = 0; tab == 4 -> tab = 2; else -> onBack?.invoke() }
    }
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) action {
            withContext(Dispatchers.IO) {
                val bytes = exportFile.inputStream().use { GoPluginFormat.read(it) }
                context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) } ?: error("无法写入文件")
            }
            message = "已导出，可分享给其他手机或发布到 GitHub"
        }
    }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) action {
            val plugin = withContext(Dispatchers.IO) {
                context.contentResolver.openInputStream(uri)?.use { decode(GoPluginFormat.read(it).toString(Charsets.UTF_8)) } ?: error("无法读取文件")
            }
            review = PluginReview(plugin, "local")
        }
    }
    LaunchedEffect(tab, catalogSource, page, revision, ready) {
        if (!ready || tab !in 0..1) return@LaunchedEffect
        loading = true; loadNotice = ""
        try {
            if (tab == 0) {
                cards = emptyList()
                val builtin = if (catalogSource.isBlank() || catalogSource == GoMarketplace.PUBLIC_CATALOG) {
                    market.catalog("").map { GoMarketCard(it, "", market.fetch(it, "")) }
                } else emptyList()
                cards = builtin
                if (catalogSource.isNotBlank()) {
                    val cached = market.cachedCatalog(catalogSource)
                    if (cached != null) {
                        cards = mergeMarketCards(builtin, cached.entries, catalogSource)
                        loadNotice = "当前为缓存内容（${java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT).format(java.util.Date(cached.savedAt))}），正在检查更新"
                    } else loadNotice = if (builtin.isNotEmpty()) "内置插件可离线安装，正在检查在线更新" else "正在连接插件目录"
                    try {
                        cards = mergeMarketCards(builtin, market.catalog(catalogSource), catalogSource)
                        loadNotice = "在线目录已更新 · 标有内置的插件可离线安装"
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) {
                        loadNotice = if (cached != null) "更新失败，当前为缓存内容；未下载的插件仍需联网安装"
                            else if (builtin.isNotEmpty()) "暂时无法连接插件广场，已显示内置插件，可离线安装"
                            else "无法连接此目录，请检查网络或地址后重试"
                    }
                } else loadNotice = "内置插件 · 无需网络即可安装"
            } else {
                repositories = emptyList()
                repositories = market.discover(page)
            }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { loadNotice = context.getString(io.github.hakunm.deepseekharness.R.string.plugins_load_failed) }
        finally { loading = false }
    }
    val topTabMapping = listOf(0, 2, 3)
    Column(
        Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .imePadding()
            .padding(horizontal = 18.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Liquid Glass Header Bar
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (tab == 1 || tab == 4) {
                DswGlassIconButton(
                    icon = Icons.AutoMirrored.Outlined.ArrowBack,
                    contentDescription = "返回",
                    onClick = { tab = if (tab == 1) 0 else 2 },
                )
            } else if (onBack != null) {
                DswGlassIconButton(
                    icon = Icons.AutoMirrored.Outlined.ArrowBack,
                    contentDescription = "返回",
                    enabled = !busy,
                    onClick = onBack,
                )
            }
            Text(
                text = when (tab) {
                    1 -> "社区插件"
                    4 -> "本机技能"
                    else -> androidx.compose.ui.res.stringResource(io.github.hakunm.deepseekharness.R.string.plugins_title)
                },
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
                color = colors.labelPrimary,
                modifier = Modifier.weight(1f),
            )
            if (tab == 0 || tab == 1) {
                DswGlassIconButton(
                    icon = Icons.Outlined.Refresh,
                    contentDescription = "刷新",
                    enabled = !loading,
                    onClick = { revision++ },
                )
            }
        }

        // Apple Liquid Glass Traveling Lens Tabs
        if (tab != 1 && tab != 4) {
            val selectedTabIdx = topTabMapping.indexOf(tab).coerceAtLeast(0)
            DswGlassTabs(
                options = listOf(
                    androidx.compose.ui.res.stringResource(io.github.hakunm.deepseekharness.R.string.plugins_tab_discover),
                    androidx.compose.ui.res.stringResource(io.github.hakunm.deepseekharness.R.string.plugins_tab_installed),
                    androidx.compose.ui.res.stringResource(io.github.hakunm.deepseekharness.R.string.plugins_tab_create),
                ),
                selectedIndex = selectedTabIdx,
                onSelect = { idx ->
                    if (!busy) {
                        tab = topTabMapping[idx]
                        query = ""
                        message = ""
                    }
                },
            )
        }

        if (busy || loading || !ready) {
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.5.dp)
                    .clip(CircleShape),
                color = colors.accent,
                trackColor = colors.accent.copy(alpha = 0.14f),
            )
        }
        if (loadError != null) Text(loadError!!, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        if (message.isNotBlank()) Text(message, style = MaterialTheme.typography.bodySmall, color = colors.accent)
        if (state.safeMode) Text(
            androidx.compose.ui.res.stringResource(io.github.hakunm.deepseekharness.R.string.plugins_safe_mode_banner),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
        )

        // Frosted Pill Search Capsule
        if (tab <= 2) {
            DswGlassSearchBar(
                query = query,
                onQueryChange = { query = it },
                placeholder = "搜索插件、功能或作者",
            )
        }

        // Circular Frosted Category Pills
        if (tab == 0) {
            Row(
                Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                listOf("全部", "液态玻璃", "思考", "宠物", "主题", "背景", "技能").forEach { title ->
                    val selected = category == title
                    DswGlassSurface(
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable { category = title },
                        tier = GlassTier.PILL,
                        variant = if (selected) GlassVariant.TINTED else GlassVariant.CLEAR,
                        cornerRadius = 100.dp,
                        tintOverride = if (selected) colors.accent else null,
                        contentColor = if (selected) Color.White else colors.labelPrimary,
                    ) {
                        Text(
                            text = title,
                            fontSize = 13.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                        )
                    }
                }
            }
        }

        CompositionLocalProvider(LocalPauseSpriteAnimations provides pauseSprites) {
        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).testTag("go-plugin-list"),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(top = 2.dp, bottom = 24.dp),
        ) {
            when (tab) {
                0 -> {
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                "给你的聊天空间一点个性",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.labelPrimary,
                            )
                            if (loadNotice.isNotBlank()) {
                                Text(
                                    loadNotice,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.labelSecondary,
                                )
                            }
                            Row(
                                Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                DswGlassButton(
                                    onClick = { tab = 1; query = "" },
                                    variant = GlassVariant.CLEAR,
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                ) {
                                    Icon(Icons.Outlined.Explore, null, modifier = Modifier.size(15.dp), tint = colors.accent)
                                    Text("更多社区插件", fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                }
                                DswGlassButton(
                                    onClick = { showSources = !showSources },
                                    variant = GlassVariant.CLEAR,
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                ) {
                                    Icon(Icons.Outlined.Tune, null, modifier = Modifier.size(15.dp), tint = colors.labelSecondary)
                                    Text("目录设置", fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                }
                            }
                            if (showSources) {
                                DswGlassSurface(
                                    modifier = Modifier.fillMaxWidth(),
                                    tier = GlassTier.CARD,
                                    cornerRadius = 18.dp,
                                ) {
                                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Text(
                                            "当前目录：${catalogSource.ifBlank { "内置插件" }}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = colors.labelSecondary,
                                        )
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            DswGlassButton(
                                                onClick = { source = "" },
                                                variant = GlassVariant.CLEAR,
                                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                            ) { Text("只看内置", fontSize = 12.sp) }
                                            DswGlassButton(
                                                onClick = { source = GoMarketplace.PUBLIC_CATALOG },
                                                variant = GlassVariant.CLEAR,
                                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                            ) { Text("插件广场", fontSize = 12.sp) }
                                        }
                                        OutlinedTextField(
                                            sourceInput,
                                            { sourceInput = it },
                                            modifier = Modifier.fillMaxWidth(),
                                            singleLine = true,
                                            shape = RoundedCornerShape(14.dp),
                                            label = { Text("自定义 HTTPS 目录地址") },
                                        )
                                        DswGlassButton(
                                            enabled = !busy,
                                            variant = GlassVariant.TINTED,
                                            onClick = {
                                                action {
                                                    val url = GoMarketplace.validateUrl(sourceInput)
                                                    market.catalog(url)
                                                    withContext(Dispatchers.IO) { store.catalog(url) }
                                                    source = url; showSources = false
                                                }
                                            },
                                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                                        ) { Text("连接并保存", fontSize = 13.sp, fontWeight = FontWeight.Medium) }
                                    }
                                }
                            }
                        }
                    }
                    items(filteredCards, key = { it.entry.id }) { card ->
                        val entry = card.entry
                        val installed = state.installed.find { it.plugin.id == entry.id }
                        GoDiscoveryCard(card, installed, enabled = !busy && ready && loadError == null) {
                            action {
                                val plugin = card.preview ?: market.fetch(entry, card.source)
                                review = PluginReview(plugin, card.source.ifBlank { "builtin" })
                            }
                        }
                    }
                    if (!loading && filteredCards.isEmpty()) item {
                        DswGlassSurface(
                            modifier = Modifier.fillMaxWidth(),
                            tier = GlassTier.CARD,
                            cornerRadius = 20.dp,
                        ) {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(20.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Text(
                                    if (cards.isEmpty()) "暂时没有可显示的插件" else "没有找到匹配的插件，试试其他关键词或分类",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = colors.labelSecondary,
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    DswGlassButton(onClick = { query = ""; category = "全部" }) { Text("查看全部", fontSize = 13.sp) }
                                    DswGlassButton(onClick = { source = "" }) { Text("查看内置插件", fontSize = 13.sp) }
                                }
                            }
                        }
                    }
                    if (category != "全部" && cards.any { it.categories().isEmpty() }) item {
                        Text("部分社区插件尚未提供分类，可在“全部”中查看。", style = MaterialTheme.typography.bodySmall, color = colors.labelSecondary)
                    }
                }
                1 -> {
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("由社区开发者发布", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = colors.labelPrimary)
                            Text("选择仓库查看可安装插件。GitHub 收录可能延迟；标签不代表审核或作者认证。", style = MaterialTheme.typography.bodySmall, color = colors.labelSecondary)
                            if (loadNotice.isNotBlank()) Text(loadNotice, style = MaterialTheme.typography.bodySmall, color = colors.labelSecondary)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                DswGlassButton(onClick = { revision++ }, enabled = !loading, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)) {
                                    Text("重试 / 刷新", fontSize = 12.sp)
                                }
                                DswGlassButton(onClick = { open("https://github.com/mionio233-collab/dsh-go-plugins") }, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)) {
                                    Text("打开插件广场", fontSize = 12.sp)
                                }
                            }
                        }
                    }
                    items(repositories.filter { "${it.name} ${it.description}".contains(query, true) }, key = { it.name }) { repo ->
                        PluginCard(repo.name, "社区仓库", 0, repo.description) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                DswGlassButton(
                                    variant = GlassVariant.TINTED,
                                    onClick = { source = repo.catalog; tab = 0; query = ""; category = "全部" },
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 7.dp),
                                ) { Text("查看插件", fontSize = 13.sp, fontWeight = FontWeight.Medium) }
                                DswGlassButton(
                                    onClick = { open(repo.url) },
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 7.dp),
                                ) { Text("源码", fontSize = 13.sp) }
                            }
                        }
                    }
                    if (!loading && repositories.isEmpty()) item {
                        Text("暂未发现仓库。你仍可在插件广场安装现有插件，或在目录设置中添加直链。", style = MaterialTheme.typography.bodySmall, color = colors.labelSecondary)
                    }
                    item {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            DswGlassButton(onClick = { page-- }, enabled = page > 1 && !loading, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)) { Text("上一页", fontSize = 12.sp) }
                            Text("第 $page 页", style = MaterialTheme.typography.bodySmall, color = colors.labelSecondary, modifier = Modifier.padding(horizontal = 6.dp))
                            DswGlassButton(onClick = { page++ }, enabled = repositories.size == 20 && page < 50 && !loading, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)) { Text("下一页", fontSize = 12.sp) }
                        }
                    }
                }
                2 -> {
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            DswGlassSurface(
                                modifier = Modifier.fillMaxWidth(),
                                tier = GlassTier.CARD,
                                cornerRadius = 20.dp,
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text("暂停所有插件", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium, color = colors.labelPrimary)
                                        Text("临时恢复默认界面与外观，不卸载数据", style = MaterialTheme.typography.bodySmall, color = colors.labelSecondary)
                                    }
                                    io.github.hakunm.deepseekharness.ui.glass.DshSwitch(
                                        checked = state.safeMode,
                                        onCheckedChange = { action { withContext(Dispatchers.IO) { store.safeMode(it) } } },
                                        modifier = Modifier.testTag("go-plugin-safe-mode"),
                                        enabled = ready && !busy && loadError == null,
                                    )
                                }
                            }
                            Row(
                                Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                DswGlassButton(
                                    onClick = { importer.launch(arrayOf("application/json", "text/*", "application/octet-stream")) },
                                    enabled = !busy,
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 7.dp),
                                ) { Text("从文件安装", fontSize = 12.sp) }
                                DswGlassButton(
                                    onClick = { tab = 4 },
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 7.dp),
                                ) { Text("管理本机技能", fontSize = 12.sp) }
                                if (onOpenDesktop != null) {
                                    DswGlassButton(
                                        onClick = onOpenDesktop,
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 7.dp),
                                    ) { Text("电脑插件", fontSize = 12.sp) }
                                }
                            }
                        }
                    }
                    val selected = state.installed.filter { "${it.plugin.name} ${it.plugin.author}".contains(query, true) }
                    listOf(true, false).forEach { active ->
                        val group = selected.filter { (it.enabled && !state.safeMode) == active }
                        if (group.isNotEmpty()) item {
                            Text(
                                if (active) "正在使用 · ${group.size}" else "未启用 / 已暂停 · ${group.size}",
                                style = MaterialTheme.typography.labelLarge,
                                color = colors.labelSecondary,
                                modifier = Modifier.padding(start = 4.dp, top = 4.dp),
                            )
                        }
                        items(group, key = { it.plugin.id }) { entry ->
                            val plugin = entry.plugin
                            PluginCard(plugin.name, plugin.author, plugin.version, "") {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    GoPluginPreview(plugin, Modifier.size(76.dp).clip(RoundedCornerShape(14.dp)))
                                    Column(Modifier.weight(1f).padding(start = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text(plugin.capabilities().joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = colors.labelSecondary)
                                        Text(
                                            if (state.safeMode && entry.enabled) "已暂停" else if (entry.enabled) "已启用" else "未启用",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.Medium,
                                            color = if (entry.enabled && !state.safeMode) colors.accent else colors.labelSecondary,
                                        )
                                    }
                                    io.github.hakunm.deepseekharness.ui.glass.DshSwitch(
                                        checked = entry.enabled,
                                        onCheckedChange = { enabled ->
                                            if (enabled) review = PluginReview(plugin, entry.source, enable = true, readOnly = true)
                                            else action { withContext(Dispatchers.IO) { store.setEnabled(plugin.id, false) } }
                                        },
                                        modifier = Modifier.testTag("go-plugin-toggle-${plugin.id}"),
                                        enabled = !busy && !state.safeMode && loadError == null,
                                    )
                                }
                                var more by remember { mutableStateOf(false) }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    TextButton(onClick = { review = PluginReview(plugin, entry.source, readOnly = true) }) { Text("详情与使用") }
                                    if (entry.source != "local") TextButton(enabled = !busy, onClick = { action {
                                        val origin = if (entry.source == "builtin") "" else entry.source
                                        val update = market.catalog(origin).firstOrNull { it.id == plugin.id && it.version > plugin.version }
                                        if (update == null) message = "当前来源没有更新版本"
                                        else review = PluginReview(market.fetch(update, origin), entry.source)
                                    } }) { Text("检查更新") }
                                    Box {
                                        TextButton(onClick = { more = true }) { Text("更多") }
                                        DropdownMenu(expanded = more, onDismissRequest = { more = false }) {
                                            DropdownMenuItem(text = { Text("导出分享") }, enabled = !busy, onClick = {
                                                more = false; action {
                                                    withContext(Dispatchers.IO) { exportFile.writeText(GoPluginFormat.encode(plugin)) }
                                                    exporter.launch("${plugin.id}.dshgo.json")
                                                }
                                            })
                                            if (entry.previous != null) DropdownMenuItem(text = { Text("回退上一版本") }, enabled = !busy, onClick = {
                                                more = false; action { withContext(Dispatchers.IO) { store.rollback(plugin.id) }; message = "已回退，请重新启用" }
                                            })
                                            DropdownMenuItem(text = { Text("卸载") }, enabled = !busy, onClick = { more = false; remove = entry })
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (selected.isEmpty()) item {
                        DswGlassSurface(
                            modifier = Modifier.fillMaxWidth(),
                            tier = GlassTier.CARD,
                            cornerRadius = 20.dp,
                        ) {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Text(
                                    androidx.compose.ui.res.stringResource(
                                        if (state.installed.isEmpty()) io.github.hakunm.deepseekharness.R.string.plugins_empty_installed
                                        else io.github.hakunm.deepseekharness.R.string.plugins_no_matching_installed,
                                    ),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = colors.labelSecondary,
                                )
                                DswGlassButton(
                                    variant = GlassVariant.TINTED,
                                    onClick = { tab = 0; query = "" },
                                ) {
                                    Text(
                                        androidx.compose.ui.res.stringResource(io.github.hakunm.deepseekharness.R.string.plugins_go_discover),
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Medium,
                                    )
                                }
                            }
                        }
                    }
                }
                4 -> item { MobileSkillsPanel() }
            }
            if (tab == 3) item {
                PluginCard("开发者入口", "开放发布", 0, "使用模板发布到自己的仓库，或向插件广场申请收录。") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
                        DswGlassButton(
                            variant = GlassVariant.TINTED,
                            modifier = Modifier.fillMaxWidth(),
                            onClick = { open("https://github.com/mionio233-collab/dsh-go-plugins/generate") },
                        ) { Text("使用仓库模板", fontSize = 13.sp, fontWeight = FontWeight.Medium) }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            DswGlassButton(
                                modifier = Modifier.weight(1f),
                                onClick = { open("https://github.com/mionio233-collab/dsh-go-plugins/blob/main/CONTRIBUTING.md") },
                            ) { Text("开发指南", fontSize = 13.sp) }
                            DswGlassButton(
                                modifier = Modifier.weight(1f),
                                onClick = { open("https://github.com/mionio233-collab/dsh-go-plugins/issues/new?template=submit-plugin.yml") },
                            ) { Text("提交收录", fontSize = 13.sp) }
                        }
                    }
                }
            }
        }
        }
    }
    review?.let { pending ->
        val plugin = pending.plugin
        val installed = state.installed.firstOrNull { it.plugin.id == plugin.id }
        val sameInstalled = installed?.plugin == plugin
        GoPluginDetails(plugin, pending.source, installed = sameInstalled, enabled = sameInstalled && installed?.enabled == true,
            paused = state.safeMode, busy = busy, available = ready && loadError == null, message = message,
            onBack = { if (!busy) { review = null; message = "" } }, onOpen = ::open,
            onInstall = { action {
                withContext(Dispatchers.IO) { store.install(plugin, pending.source) }
                message = "安装成功，现在可以启用"; tab = 2
            } },
            onEnable = { enable(plugin) },
            onDisable = { action { withContext(Dispatchers.IO) { store.setEnabled(plugin.id, false) }; message = "已停用" } })
    }
    activation?.let { plugin ->
        val names = state.active().filter { it.id != plugin.id && GoPluginStore.overlaps(it, plugin) }.joinToString("、") { it.name }
        AlertDialog(onDismissRequest = { if (!busy) activation = null }, title = { Text("切换插件？") },
            text = { Text("启用 ${plugin.name} 后，将停用 $names。原插件仍保留在已安装列表中。") },
            confirmButton = { TextButton(enabled = !busy && !state.safeMode, onClick = { action {
                withContext(Dispatchers.IO) { store.setEnabled(plugin.id, true) }; activation = null; message = "已启用 ${plugin.name}"
            } }) { Text("切换并启用") } }, dismissButton = { TextButton(enabled = !busy, onClick = { activation = null }) { Text("取消") } })
    }
    remove?.let { entry -> AlertDialog(onDismissRequest = { remove = null }, title = { Text("卸载 ${entry.plugin.name}？") },
        text = { Text("将删除当前插件及回退版本，界面恢复默认；已导出的文件保留。") },
        confirmButton = { TextButton(enabled = !busy, onClick = { action { withContext(Dispatchers.IO) { store.uninstall(entry.plugin.id) }; remove = null } }) { Text("卸载") } },
        dismissButton = { TextButton(onClick = { remove = null }) { Text("取消") } }) }
}

@Composable
private fun PluginCard(name: String, author: String, version: Int, description: String, content: @Composable ColumnScope.() -> Unit) {
    val colors = DswTheme.colors
    DswGlassSurface(
        modifier = Modifier.fillMaxWidth(),
        tier = GlassTier.CARD,
        cornerRadius = 20.dp,
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = colors.labelPrimary)
            Text(
                if (version > 0) "$author · v$version" else author,
                style = MaterialTheme.typography.labelMedium,
                color = colors.labelSecondary,
            )
            if (description.isNotBlank()) Text(description, style = MaterialTheme.typography.bodySmall, color = colors.labelSecondary)
            content()
        }
    }
}
