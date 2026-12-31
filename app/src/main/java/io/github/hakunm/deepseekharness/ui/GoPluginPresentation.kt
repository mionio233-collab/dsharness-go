package io.github.hakunm.deepseekharness.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.hakunm.deepseekharness.plugins.*
import io.github.hakunm.deepseekharness.shared.design.GlassTier
import io.github.hakunm.deepseekharness.shared.design.GlassVariant
import io.github.hakunm.deepseekharness.ui.glass.DswGlassButton
import io.github.hakunm.deepseekharness.ui.glass.DswGlassIconButton
import io.github.hakunm.deepseekharness.ui.glass.DswGlassSurface
import io.github.hakunm.deepseekharness.ui.glass.LiquidGlassAmbientBackdrop
import io.github.hakunm.deepseekharness.ui.theme.DswTheme

private val CATEGORY_LABELS_ZH = mapOf(
    "glass" to "液态玻璃",
    "pet" to "宠物",
    "background" to "背景",
    "theme" to "主题",
    "skill" to "技能",
    "thinking" to "思考",
)

internal data class GoMarketCard(val entry: GoCatalogEntry, val source: String, val preview: GoPlugin? = null) {
    fun categories(): List<String> = preview?.let { p -> buildList {
        if (p.glassPreset != null) add("液态玻璃")
        if (p.pet != null) add("宠物")
        if (p.background != null) add("背景")
        if (p.theme != null) add("主题")
        if (p.instructions != null) add("技能")
        if (p.thinking != null) add("思考")
    } } ?: entry.categories.mapNotNull { CATEGORY_LABELS_ZH[it] }
    fun matches(query: String, category: String): Boolean {
        if (category != "全部" && category !in categories()) return false
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return true
        return entry.name.contains(trimmed, ignoreCase = true) ||
            entry.author.contains(trimmed, ignoreCase = true) ||
            entry.description.contains(trimmed, ignoreCase = true)
    }
}

internal fun mergeMarketCards(builtin: List<GoMarketCard>, remote: List<GoCatalogEntry>, source: String): List<GoMarketCard> {
    val result = builtin.associateBy { it.entry.id }.toMutableMap()
    val retired = setOf("go.sample.cat", "go.sample.mist", "go.sample.forest")
    remote.filterNot { it.id in retired }.forEach { entry ->
        val local = result[entry.id]
        if (local == null || entry.version > local.entry.version) result[entry.id] = GoMarketCard(entry, source)
    }
    return result.values.sortedWith(
        compareBy<GoMarketCard>(
            { if (!it.preview?.pet?.packAsset.isNullOrBlank()) 0 else 1 },
            {
                val cats = it.categories()
                when {
                    "液态玻璃" in cats -> 0
                    "宠物" in cats -> 1
                    "思考" in cats -> 2
                    else -> 3
                }
            },
            { it.entry.id },
        ),
    )
}

@Composable
internal fun GoPluginPreview(plugin: GoPlugin, modifier: Modifier = Modifier, working: Boolean = false) {
    val dark = isSystemInDarkTheme()
    val previewBg = if (DswTheme.colors.isLight) Color(0xFFEFF4FB) else Color(0xFF161F31)
    BoxWithConstraints(modifier.background(previewBg), contentAlignment = Alignment.Center) {
        plugin.background?.let { PluginBackground(it, Modifier.matchParentSize(), plugin.id) }
        if (plugin.thinking != null) {
            if (maxWidth < 220.dp) ThinkingStatusSprite(plugin.thinking)
            else SeekingStatusContent("6 分 13 秒", plugin.thinking)
        }
        else if (plugin.pet != null) {
            val packId = plugin.pet.packAsset
            if (!packId.isNullOrBlank() && maxWidth >= 220.dp) {
                io.github.hakunm.deepseekharness.ui.pet.DshPetFourStateShowcase(
                    packId = packId,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                )
            } else {
                PetSprite(plugin.pet, working, Modifier.size(plugin.pet.sizeDp.dp))
            }
        }
        else if (plugin.glassPreset != null) {
            val preset = plugin.glassPreset
            val accent = plugin.theme?.let { pluginColor(if (dark) it.darkAccent else it.lightAccent) } ?: MaterialTheme.colorScheme.secondary
            val rim = (if (dark) preset.rimDark else preset.rimLight)?.let(::pluginColor) ?: Color.White
            val tint = (if (dark) preset.tintDark else preset.tintLight)?.let(::pluginColor) ?: accent
            Box(
                Modifier
                    .fillMaxSize()
                    .background(
                        androidx.compose.ui.graphics.Brush.linearGradient(
                            colors = if (dark) {
                                listOf(accent.copy(alpha = 0.28f), tint.copy(alpha = 0.16f), Color(0xFF0F172A))
                            } else {
                                listOf(accent.copy(alpha = 0.22f), tint.copy(alpha = 0.12f), Color(0xFFF1F5F9))
                            },
                        ),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                DswGlassSurface(
                    tier = GlassTier.CARD,
                    cornerRadius = 20.dp,
                    tintOverride = tint,
                    modifier = Modifier.padding(16.dp),
                ) {
                    Column(Modifier.padding(horizontal = 18.dp, vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("Liquid Glass v2", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "IOR ${preset.ior ?: 1.45f} · 磨砂 ${(preset.blurDp ?: 24f).toInt()}dp · ${preset.variant}",
                            style = MaterialTheme.typography.labelSmall,
                            color = rim.copy(alpha = 0.85f).takeIf { dark } ?: MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
        else if (plugin.theme != null) {
            val lightAcc = pluginColor(plugin.theme.lightAccent)
            val darkAcc = pluginColor(plugin.theme.darkAccent)
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(12.dp),
            ) {
                Box(
                    Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(lightAcc),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("浅", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = if (lightAcc.luminance() > 0.45f) Color.Black else Color.White)
                }
                Box(
                    Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(darkAcc),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("深", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = if (darkAcc.luminance() > 0.45f) Color.Black else Color.White)
                }
            }
        } else Text(if (plugin.instructions != null) "✦ 技能" else "背景预览", style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
internal fun GoDiscoveryCard(card: GoMarketCard, installed: InstalledGoPlugin?, enabled: Boolean, onClick: () -> Unit) {
    val colors = DswTheme.colors
    DswGlassSurface(
        modifier = Modifier.fillMaxWidth(),
        tier = GlassTier.CARD,
        cornerRadius = 22.dp,
    ) {
        Column(Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 8.dp, end = 8.dp, top = 8.dp)
                    .clip(RoundedCornerShape(16.dp)),
            ) {
                if (card.preview != null) {
                    GoPluginPreview(card.preview, Modifier.fillMaxWidth().height(124.dp))
                } else {
                    val cats = card.categories()
                    val catGradient = when {
                        "液态玻璃" in cats -> listOf(Color(0xFF38BDF8), Color(0xFF6366F1))
                        "宠物" in cats -> listOf(Color(0xFF34D399), Color(0xFF0EA5E9))
                        "思考" in cats -> listOf(Color(0xFF818CF8), Color(0xFFA855F7))
                        else -> listOf(Color(0xFF60A5FA), Color(0xFF3B82F6))
                    }
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(124.dp)
                            .background(
                                androidx.compose.ui.graphics.Brush.linearGradient(
                                    catGradient.map { it.copy(alpha = if (colors.isLight) 0.18f else 0.28f) },
                                ),
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Box(
                                Modifier
                                    .size(38.dp)
                                    .clip(CircleShape)
                                    .background(catGradient.first().copy(alpha = 0.22f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                io.github.neoruaa.glasmio.icons.SfIcon(
                                    systemName = when {
                                        "液态玻璃" in cats -> "sparkles"
                                        "宠物" in cats -> "pawprint.fill"
                                        "思考" in cats -> "brain"
                                        else -> "puzzlepiece.extension"
                                    },
                                    contentDescription = null,
                                    size = 18.dp,
                                    tint = catGradient.first(),
                                )
                            }
                            Text(
                                card.entry.name,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.labelPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                cats.joinToString(" · ").ifBlank { "社区插件" },
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.labelSecondary,
                            )
                        }
                    }
                }
            }
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        card.entry.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.labelPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if ((card.preview?.schemaVersion ?: 1) >= 2 || "液态玻璃" in card.categories()) {
                        Text(
                            "Schema v2",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFF9333EA),
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(Color(0xFF9333EA).copy(alpha = if (colors.isLight) 0.12f else 0.24f))
                                .padding(horizontal = 7.dp, vertical = 3.dp),
                        )
                    }
                    Text(
                        "v${card.entry.version}",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.labelSecondary,
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(colors.accent.copy(alpha = 0.10f))
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
                Text(
                    card.entry.author,
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.labelSecondary,
                )
                Text(
                    card.entry.description,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.labelSecondary,
                )
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        (listOf(if (card.source.isBlank()) "内置 · 离线可用" else "社区") + card.categories()).joinToString(" · "),
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.labelCaption,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).padding(end = 10.dp),
                    )
                    DswGlassButton(
                        onClick = onClick,
                        enabled = enabled,
                        variant = if (installed == null || installed.plugin.version < card.entry.version) GlassVariant.TINTED else GlassVariant.CLEAR,
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                        modifier = Modifier.testTag("go-plugin-install-${card.entry.id}"),
                    ) {
                        Text(
                            text = when {
                                installed == null -> "查看与安装"
                                installed.plugin.version < card.entry.version -> "查看更新"
                                else -> "查看详情"
                            },
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun GoPluginDetails(
    plugin: GoPlugin, source: String, installed: Boolean, enabled: Boolean, paused: Boolean,
    busy: Boolean, available: Boolean, message: String, onBack: () -> Unit, onOpen: (String) -> Unit,
    onInstall: () -> Unit, onEnable: () -> Unit, onDisable: () -> Unit,
) {
    val colors = DswTheme.colors
    var working by remember(plugin.id) { mutableStateOf(false) }
    var companionOpen by remember(plugin.id) { mutableStateOf(false) }
    if (companionOpen) GoCompanionPanel(plugin) { companionOpen = false }
    var themeOpen by remember(plugin.id) { mutableStateOf(false) }
    if (themeOpen) GoThemePanel(plugin) { themeOpen = false }
    var showLicense by remember(plugin.id) { mutableStateOf(false) }
    Dialog(onDismissRequest = { if (!busy) onBack() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(colors.bgBase)) {
            LiquidGlassAmbientBackdrop(Modifier.matchParentSize())
            Column(
                Modifier
                    .fillMaxSize()
                    .safeDrawingPadding()
                    .imePadding()
                    .padding(horizontal = 18.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    DswGlassIconButton(
                        icon = Icons.AutoMirrored.Outlined.ArrowBack,
                        contentDescription = "返回插件页",
                        enabled = !busy,
                        onClick = onBack,
                    )
                    Text(
                        "插件详情",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.labelPrimary,
                    )
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp))) {
                        GoPluginPreview(plugin, Modifier.fillMaxWidth().height(if (plugin.pet?.packAsset != null) 142.dp else 200.dp), working)
                    }
                    val packId = plugin.pet?.packAsset
                    if (plugin.pet != null && !packId.isNullOrBlank()) {
                        val ctx = androidx.compose.ui.platform.LocalContext.current
                        val activeOverlayPack by io.github.hakunm.deepseekharness.ui.pet.DesktopPetOverlayService.activePackId.collectAsState()
                        val overlayOn = activeOverlayPack == packId
                        Text(
                            "干活时敲代码，做完来个空翻，等你确认会举手。打开「App 外显示」，它还会跟你到桌面。",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.labelSecondary,
                        )
                        if (installed && plugin.pet.supportsDesktopOverlay) {
                            DswGlassSurface(modifier = Modifier.fillMaxWidth(), tier = GlassTier.CARD, cornerRadius = 18.dp) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Column(Modifier.weight(1f).padding(end = 10.dp)) {
                                        Text("App 外显示（悬浮到桌面）", style = MaterialTheme.typography.titleSmall, color = colors.labelPrimary)
                                        Text(
                                            if (io.github.hakunm.deepseekharness.ui.pet.DesktopPetOverlayService.canDrawOverlays(ctx))
                                                "开启后切出应用也能在桌面拖动陪伴，双击返回"
                                            else "首次开启需授权悬浮窗权限",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = colors.labelSecondary,
                                        )
                                    }
                                    Switch(
                                        checked = overlayOn,
                                        onCheckedChange = { enableOverlay ->
                                            if (enableOverlay) io.github.hakunm.deepseekharness.ui.pet.DesktopPetOverlayService.start(ctx, packId)
                                            else io.github.hakunm.deepseekharness.ui.pet.DesktopPetOverlayService.stop(ctx)
                                        },
                                        colors = SwitchDefaults.colors(
                                            checkedThumbColor = Color.White,
                                            checkedTrackColor = colors.accent,
                                        ),
                                    )
                                }
                            }
                        }
                    } else if (plugin.pet != null) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(selected = !working, onClick = { working = false }, label = { Text("待机") })
                            FilterChip(selected = working, onClick = { working = true }, label = { Text("工作中") })
                        }
                        Text("点击宠物可预览互动动画。这里的预览不会改变当前设置。", style = MaterialTheme.typography.bodySmall, color = colors.labelSecondary)
                    }
                    DswGlassSurface(modifier = Modifier.fillMaxWidth(), tier = GlassTier.CARD, cornerRadius = 20.dp) {
                        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(plugin.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, color = colors.labelPrimary)
                            Text("${plugin.author} · v${plugin.version}", style = MaterialTheme.typography.labelMedium, color = colors.labelSecondary)
                            if (plugin.description.isNotBlank()) Text(plugin.description, style = MaterialTheme.typography.bodyMedium, color = colors.labelPrimary)
                            Text("提供功能：${plugin.capabilities().joinToString("、")}", style = MaterialTheme.typography.bodySmall, color = colors.labelSecondary)
                            if (plugin.thinking != null) Text("启用后替换聊天输入框上方的思考动画和文案；保留实时计时和深蓝文字扫描。停用或暂停插件后恢复原来的尾巴。", style = MaterialTheme.typography.bodySmall, color = colors.labelSecondary)
                            plugin.glassPreset?.let { preset ->
                                Text(
                                    "液态玻璃预设（schemaVersion ${plugin.schemaVersion}）：材质 ${preset.variant} · 折射率 ${preset.ior ?: 1.45f} · 磨砂 ${(preset.blurDp ?: 24f).toInt()}dp · 边缘高光 ${preset.rimLight ?: "默认"} / ${preset.rimDark ?: "默认"}。",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.labelSecondary,
                                )
                            }
                            plugin.composerChips?.takeIf { it.isNotEmpty() }?.let { chips ->
                                Text(
                                    "输入栏快捷胶囊（${chips.size} 个）：${chips.joinToString("、") { it.label }}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.labelSecondary,
                                )
                            }
                            if (installed && plugin.pet != null) {
                                DswGlassButton(onClick = { companionOpen = true }) { Text("陪伴、Live2D 与账本设置", fontSize = 13.sp) }
                            }
                            if (installed && plugin.background != null) {
                                DswGlassButton(onClick = { themeOpen = true }) { Text("动态背景与效果", fontSize = 13.sp) }
                            }
                            if (plugin.pet?.showDeepSeekBalance == true) {
                                Text("启用后使用你在本机配置的 DeepSeek 官方 API 密钥查询余额；预览不发送请求。需要先配置官方服务商密钥。", style = MaterialTheme.typography.bodySmall, color = colors.labelSecondary)
                            }
                            plugin.instructions?.let {
                                Text("此插件会向 AI 请求加入以下技能指令，请确认内容后启用：", style = MaterialTheme.typography.titleSmall, color = colors.labelPrimary)
                                Text(it, style = MaterialTheme.typography.bodySmall, color = colors.labelSecondary)
                            }
                            HorizontalDivider(thickness = 0.6.dp, color = colors.borderL3)
                            Text("来源：${when(source) { "builtin", "" -> "App 内置"; "local" -> "本机导入 / 创作"; else -> source }}", style = MaterialTheme.typography.bodySmall, color = colors.labelSecondary)
                            Text("插件 ID：${plugin.id}", style = MaterialTheme.typography.bodySmall, color = colors.labelSecondary)
                            plugin.sourceUrl?.let { url -> TextButton(onClick = { onOpen(url) }) { Text("查看原作者项目") } }
                            plugin.licenseNotice?.let {
                                TextButton(onClick = { showLicense = !showLicense }) { Text(if (showLicense) "收起许可说明" else "作者与许可说明") }
                                if (showLicense) Text(it, style = MaterialTheme.typography.bodySmall, color = colors.labelSecondary)
                            }
                            Text("安装后可在已安装页停用、导出或卸载。插件只使用 App 支持的声明式功能。", style = MaterialTheme.typography.bodySmall, color = colors.labelCaption)
                        }
                    }
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().height(2.5.dp).clip(CircleShape), color = colors.accent)
                if (message.isNotBlank()) Text(message, style = MaterialTheme.typography.bodySmall, color = colors.accent)
                if (paused) Text("所有插件已暂停，请先在已安装页关闭暂停。", style = MaterialTheme.typography.bodySmall, color = colors.labelSecondary)
                DswGlassButton(
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                    enabled = available && !busy && (!installed || !paused),
                    variant = if (enabled) GlassVariant.CLEAR else GlassVariant.TINTED,
                    onClick = { if (!installed) onInstall() else if (enabled) onDisable() else onEnable() },
                ) {
                    Text(
                        if (!installed) "确认安装" else if (enabled) "停用插件" else "立即启用",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}
