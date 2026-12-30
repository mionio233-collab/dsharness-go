package io.github.hakunm.deepseekharness.ui.shell

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.AccountTree
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.FileUpload
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Psychology
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.hakunm.deepseekharness.R
import io.github.hakunm.deepseekharness.plugins.GoPluginStore
import io.github.hakunm.deepseekharness.shared.chat.SubagentNode
import io.github.hakunm.deepseekharness.shared.design.DarkModePolicy
import io.github.hakunm.deepseekharness.shared.design.GlassVariant
import io.github.hakunm.deepseekharness.ui.glass.DswGlassBadge
import io.github.hakunm.deepseekharness.ui.glass.DswGlassButton
import io.github.hakunm.deepseekharness.ui.terminal.ConversationTerminalPanel
import io.github.hakunm.deepseekharness.ui.theme.AppearanceStore
import io.github.hakunm.deepseekharness.ui.theme.DswTheme
import io.github.hakunm.deepseekharness.ui.theme.DswThemePickerSheet
import io.github.hakunm.deepseekharness.ui.theme.activeThemeDisplayName

internal enum class WorkbenchTimelineKind {
    USER,
    THINKING,
    TOOL,
    FILE,
    REPLY,
    ERROR,
}

internal data class WorkbenchTimelineEvent(
    val id: String,
    val kind: WorkbenchTimelineKind,
    val title: String,
    val detail: String = "",
    val timestampMillis: Long? = null,
    val durationMillis: Long? = null,
    val statusBadge: String? = null,
    val active: Boolean = false,
)

/**
 * Shared Apple iOS 26 / iPadOS 26 Floating Liquid Glass Panel shell used by BOTH
 * the Left Session Sidebar and the Right Workbench Drawer:
 * - Inset floating geometry with 28dp corners on all 4 corners (not a harsh 0dp flat slab)
 * - Clean translucent frosted body floating over the live Gaussian-blurred chat canvas
 * - Crisp top Apple specular sheen + soft corner ambient luminance
 * - Zero glass-on-glass border soup!
 */
@Composable
internal fun AppleFloatingGlassDrawerShell(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 28.dp,
    glowAtLeft: Boolean = false,
    content: @Composable BoxScope.() -> Unit,
) {
    val isLight = DswTheme.colors.isLight
    val isGlass = DswTheme.glass.isLiquidGlassActive
    val shape = RoundedCornerShape(cornerRadius)
    val bgBase = if (isGlass) {
        if (isLight) Color(0xDEF7FAFF) else Color(0xD4121722)
    } else {
        if (isLight) Color(0xFFFFFFFF) else Color(0xFF171A21)
    }
    val border = if (isLight) Color.White.copy(alpha = 0.90f) else Color.White.copy(alpha = 0.14f)

    Box(
        modifier = modifier
            .clip(shape)
            .background(bgBase)
            .border(1.dp, border, shape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {},
            ),
    ) {
        if (isGlass && !DswTheme.glass.reduceTransparency) {
            Canvas(Modifier.matchParentSize()) {
                // Soft Apple specular top sheen
                drawRect(
                    brush = Brush.verticalGradient(
                        colors = listOf(
                            Color.White.copy(alpha = if (isLight) 0.42f else 0.07f),
                            Color.Transparent,
                        ),
                        startY = 0f,
                        endY = size.height * 0.16f,
                    ),
                    size = Size(size.width, size.height * 0.16f),
                )
                // Gentle sky/sapphire corner bloom matching our + sheet & hero horizon
                val cx = if (glowAtLeft) size.width * 0.12f else size.width * 0.88f
                val cy = size.height * 0.92f
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            (if (isLight) Color(0xFF9AC9FF) else Color(0xFF2563EB))
                                .copy(alpha = if (isLight) 0.22f else 0.16f),
                            Color.Transparent,
                        ),
                        center = Offset(cx, cy),
                        radius = size.width * 1.1f,
                    ),
                    radius = size.width * 1.1f,
                    center = Offset(cx, cy),
                )
            }
        }
        content()
    }
}

/**
 * Right-hand Workbench / Inspector Floating Apple Liquid Glass Drawer.
 */
@Composable
internal fun RightInspectorOverlay(
    workspaceName: String?,
    remoteConnected: Boolean,
    subagents: List<SubagentNode>,
    timelineEvents: List<WorkbenchTimelineEvent> = emptyList(),
    onClose: () -> Unit,
    onOpenFiles: () -> Unit,
    onOpenPlugins: () -> Unit,
    onOpenAppearanceSettings: () -> Unit,
    onShareSnapshot: () -> Unit,
    onImportDeepSeekChat: () -> Unit,
    onSendRemoteTerminalCommand: ((String) -> Unit)? = null,
    onSelectSubagent: ((String) -> Unit)? = null,
) {
    val isLight = DswTheme.colors.isLight
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val drawerWidth = minOf(344.dp, maxWidth * 0.86f)
        Box(
            Modifier
                .fillMaxSize()
                .background(if (isLight) Color(0xFF0F172A).copy(alpha = 0.16f) else Color.Black.copy(alpha = 0.30f))
                .clickable(onClick = onClose),
        )
        Box(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(top = 8.dp, bottom = 8.dp, end = 10.dp)
                .width(drawerWidth)
                .fillMaxHeight(),
        ) {
            RightInspectorPane(
                workspaceName = workspaceName,
                remoteConnected = remoteConnected,
                subagents = subagents,
                timelineEvents = timelineEvents,
                onClose = onClose,
                onOpenFiles = onOpenFiles,
                onOpenPlugins = onOpenPlugins,
                onOpenAppearanceSettings = onOpenAppearanceSettings,
                onShareSnapshot = onShareSnapshot,
                onImportDeepSeekChat = onImportDeepSeekChat,
                onSendRemoteTerminalCommand = onSendRemoteTerminalCommand,
                onSelectSubagent = onSelectSubagent,
                floatingRounded = true,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@Composable
internal fun RightInspectorPane(
    workspaceName: String?,
    remoteConnected: Boolean,
    subagents: List<SubagentNode>,
    timelineEvents: List<WorkbenchTimelineEvent> = emptyList(),
    onClose: (() -> Unit)?,
    onOpenFiles: () -> Unit,
    onOpenPlugins: () -> Unit,
    onOpenAppearanceSettings: () -> Unit,
    onShareSnapshot: () -> Unit,
    onImportDeepSeekChat: () -> Unit,
    onSendRemoteTerminalCommand: ((String) -> Unit)? = null,
    onSelectSubagent: ((String) -> Unit)? = null,
    floatingRounded: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val appearanceStore = remember { AppearanceStore.get(context) }
    val appearance by appearanceStore.state.collectAsState()
    val pluginStore = remember { GoPluginStore.get(context) }
    val pluginState by pluginStore.state.collectAsState()
    val inAppViewer = io.github.hakunm.deepseekharness.ui.viewer.LocalInAppViewer.current
    val isLight = DswTheme.colors.isLight
    val accent = DswTheme.colors.accent

    val tabs = if (appearance.slimMode) {
        listOf(
            stringResource(R.string.workbench_tab_quick),
            stringResource(R.string.workbench_tab_terminal),
            stringResource(R.string.workbench_tab_agents),
        )
    } else {
        listOf(
            stringResource(R.string.workbench_tab_quick),
            stringResource(R.string.workbench_tab_terminal),
            stringResource(R.string.workbench_tab_agents),
            stringResource(R.string.workbench_tab_plugins),
        )
    }
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    var showThemePicker by remember { mutableStateOf(false) }
    val activeThemeLabel = activeThemeDisplayName()
    val activeTab = selectedTab.coerceIn(0, tabs.lastIndex)

    AppleFloatingGlassDrawerShell(
        modifier = modifier,
        cornerRadius = if (floatingRounded) 28.dp else 0.dp,
        glowAtLeft = false,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .then(if (!floatingRounded) Modifier.statusBarsPadding().navigationBarsPadding() else Modifier)
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // 1. Clean Apple-style Header
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                        Text(
                            stringResource(R.string.workbench_title),
                            fontSize = 18.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = DswTheme.colors.labelPrimary,
                        )
                        if (appearance.slimMode) {
                            DswGlassBadge(text = "极简", dotColor = accent)
                        }
                    }
                    Text(
                        workspaceName?.takeIf { it.isNotBlank() } ?: "本机沙箱",
                        fontSize = 12.sp,
                        color = DswTheme.colors.labelSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (onClose != null) {
                    val closeBg = if (isLight) Color(0xFF0F172A).copy(alpha = 0.06f) else Color.White.copy(alpha = 0.08f)
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(closeBg)
                            .clickable(onClick = onClose),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Outlined.Close, stringResource(R.string.close), Modifier.size(17.dp), tint = DswTheme.colors.labelPrimary)
                    }
                }
            }

            // 2. Clean iOS-style Segmented Control (NO heavy nested glass rims!)
            WorkbenchSegmentedTabs(
                options = tabs,
                selectedIndex = activeTab,
                onSelect = { selectedTab = it },
            )

            // 3. Tab Content with Quiet Apple HIG Surfaces (ZERO glass-on-glass clutter!)
            when (activeTab) {
                0 -> {
                    val tileBg = if (isLight) Color.White.copy(alpha = 0.72f) else Color.White.copy(alpha = 0.065f)
                    val tileBorder = if (isLight) Color(0xFF0F172A).copy(alpha = 0.07f) else Color.White.copy(alpha = 0.09f)
                    val dividerColor = if (isLight) Color(0xFF0F172A).copy(alpha = 0.07f) else Color.White.copy(alpha = 0.08f)

                    Column(
                        Modifier.weight(1f).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        // A. Hero Theme Picker Card (crisp high-contrast typography!)
                        val themeShape = RoundedCornerShape(20.dp)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(themeShape)
                                .background(tileBg)
                                .border(0.75.dp, tileBorder, themeShape)
                                .clickable { showThemePicker = true }
                                .padding(horizontal = 14.dp, vertical = 13.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(RoundedCornerShape(11.dp))
                                    .background(
                                        Brush.linearGradient(
                                            listOf(accent, Color(0xFF7C3AED)),
                                        ),
                                    ),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(Icons.Outlined.Palette, null, Modifier.size(19.dp), tint = Color.White)
                            }
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text("主题与配色", fontSize = 11.sp, color = DswTheme.colors.labelSecondary)
                                Text(
                                    "${DswTheme.glass.activeAccent.labelZh} · $activeThemeLabel",
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = DswTheme.colors.labelPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Icon(
                                Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                                tint = DswTheme.colors.labelTertiary,
                            )
                        }

                        // B. Control Center 2-Tile Quick Toggles (Light/Dark + Slim Mode)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            ControlCenterTile(
                                icon = if (isLight) Icons.Outlined.DarkMode else Icons.Outlined.LightMode,
                                title = if (isLight) "深色外观" else "浅色外观",
                                subtitle = if (isLight) "切换夜间" else "切换日间",
                                active = false,
                                tileBg = tileBg,
                                tileBorder = tileBorder,
                                onClick = {
                                    val next = when (appearance.darkModePolicy) {
                                        DarkModePolicy.SYSTEM -> if (isLight) DarkModePolicy.DARK else DarkModePolicy.LIGHT
                                        DarkModePolicy.LIGHT -> DarkModePolicy.DARK
                                        DarkModePolicy.DARK -> DarkModePolicy.LIGHT
                                    }
                                    appearanceStore.setDarkModePolicy(next)
                                },
                                modifier = Modifier.weight(1f),
                            )
                            ControlCenterTile(
                                icon = Icons.Outlined.Bolt,
                                title = "极简模式",
                                subtitle = if (appearance.slimMode) "已开启" else "标准光学",
                                active = appearance.slimMode,
                                tileBg = tileBg,
                                tileBorder = tileBorder,
                                onClick = { appearanceStore.setSlimMode(!appearance.slimMode) },
                                modifier = Modifier.weight(1f),
                            )
                        }

                        // C. Clean Apple Inset Grouped List (ZERO stacked pill buttons!)
                        Text(
                            "工作区与工具",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = DswTheme.colors.labelSecondary,
                            modifier = Modifier.padding(start = 4.dp, top = 2.dp),
                        )
                        val groupShape = RoundedCornerShape(20.dp)
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(groupShape)
                                .background(tileBg)
                                .border(0.75.dp, tileBorder, groupShape),
                        ) {
                            WorkbenchGroupedRow(
                                icon = Icons.Outlined.AutoAwesome,
                                iconTint = Color(0xFF8B5CF6),
                                title = "外观与主题设置",
                                subtitle = "配色方案、功能图标与桌面图标",
                                featureKind = io.github.hakunm.deepseekharness.ui.theme.DshFeatureKind.MODELS,
                                onClick = { onClose?.invoke(); onOpenAppearanceSettings() },
                            )
                            HorizontalDivider(color = dividerColor, modifier = Modifier.padding(start = 56.dp))
                            WorkbenchGroupedRow(
                                icon = Icons.Outlined.Share,
                                iconTint = Color(0xFF38BDF8),
                                title = "分享卡与对话回放",
                                subtitle = "5套海报模板、对话回放与加密链接",
                                featureKind = io.github.hakunm.deepseekharness.ui.theme.DshFeatureKind.COMMUNITY,
                                onClick = { onClose?.invoke(); onShareSnapshot() },
                            )
                            HorizontalDivider(color = dividerColor, modifier = Modifier.padding(start = 56.dp))
                            WorkbenchGroupedRow(
                                icon = Icons.Outlined.FileUpload,
                                iconTint = Color(0xFF34D399),
                                title = stringResource(R.string.import_deepseek_chat),
                                subtitle = "导入 JSON / ZIP 对话归档",
                                featureKind = io.github.hakunm.deepseekharness.ui.theme.DshFeatureKind.PLUGINS,
                                onClick = onImportDeepSeekChat,
                            )
                            HorizontalDivider(color = dividerColor, modifier = Modifier.padding(start = 56.dp))
                            WorkbenchGroupedRow(
                                icon = Icons.Outlined.FolderOpen,
                                iconTint = Color(0xFFF59E0B),
                                title = "工作区文件",
                                subtitle = "管理本地沙箱与交付文件",
                                featureKind = io.github.hakunm.deepseekharness.ui.theme.DshFeatureKind.FILES,
                                onClick = { onClose?.invoke(); onOpenFiles() },
                            )
                            HorizontalDivider(color = dividerColor, modifier = Modifier.padding(start = 56.dp))
                            WorkbenchGroupedRow(
                                icon = Icons.Outlined.Language,
                                iconTint = Color(0xFF0EA5E9),
                                title = "内置浏览器",
                                subtitle = "应用内直接浏览网页与交付产物",
                                onClick = { onClose?.invoke(); inAppViewer.openBrowserHome() },
                            )
                        }
                    }
                }
                1 -> {
                    ConversationTerminalPanel(
                        workspaceName = workspaceName,
                        remoteConnected = remoteConnected,
                        onSendRemoteCommand = onSendRemoteTerminalCommand,
                        modifier = Modifier.weight(1f),
                    )
                }
                2 -> {
                    val timeFmt = remember { java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault()) }
                    val cardBg = if (isLight) Color.White.copy(alpha = 0.72f) else Color.White.copy(alpha = 0.06f)
                    val cardBorder = if (isLight) Color(0xFF0F172A).copy(alpha = 0.07f) else Color.White.copy(alpha = 0.09f)

                    Column(
                        Modifier.weight(1f).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text("当前会话实时时间线", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = DswTheme.colors.labelPrimary)
                            if (timelineEvents.isNotEmpty()) {
                                Text("${timelineEvents.size} 条记录", fontSize = 11.sp, color = accent, fontWeight = FontWeight.Medium)
                            }
                        }

                        if (timelineEvents.isEmpty()) {
                            QuietSurfaceCard(bg = cardBg, border = cardBorder) {
                                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                    Text("暂无执行记录", fontSize = 14.sp, fontWeight = FontWeight.Medium, color = DswTheme.colors.labelPrimary)
                                    Text(
                                        "发送第一条消息后，这里会按真实时间戳逐条记录每轮提问、深度思考、工具调用、文件交付与响应耗时。",
                                        fontSize = 12.sp,
                                        lineHeight = 18.sp,
                                        color = DswTheme.colors.labelSecondary,
                                    )
                                }
                            }
                        } else {
                            timelineEvents.forEachIndexed { idx, ev ->
                                val (icon, dotColor) = when (ev.kind) {
                                    WorkbenchTimelineKind.USER -> Icons.Outlined.Person to accent
                                    WorkbenchTimelineKind.THINKING -> Icons.Outlined.Psychology to Color(0xFF8B5CF6)
                                    WorkbenchTimelineKind.TOOL -> Icons.Outlined.Build to Color(0xFFF59E0B)
                                    WorkbenchTimelineKind.FILE -> Icons.Outlined.Inventory2 to Color(0xFF10B981)
                                    WorkbenchTimelineKind.REPLY -> Icons.Outlined.CheckCircle to DswTheme.colors.success
                                    WorkbenchTimelineKind.ERROR -> Icons.Outlined.WarningAmber to DswTheme.colors.danger
                                }
                                val timeText = ev.timestampMillis?.takeIf { it > 0L }?.let { timeFmt.format(java.util.Date(it)) }
                                val durText = ev.durationMillis?.takeIf { it >= 500L }?.let { ms ->
                                    val s = ms / 1000L
                                    if (s < 60L) "${s}s" else "${s / 60L}m${s % 60L}s"
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        modifier = Modifier.width(14.dp).padding(top = 8.dp),
                                    ) {
                                        Box(
                                            Modifier
                                                .size(if (ev.active) 9.dp else 7.dp)
                                                .clip(CircleShape)
                                                .background(dotColor),
                                        )
                                        if (idx < timelineEvents.lastIndex) {
                                            Box(
                                                Modifier
                                                    .width(1.dp)
                                                    .height(48.dp)
                                                    .padding(top = 5.dp)
                                                    .background(cardBorder),
                                            )
                                        }
                                    }
                                    QuietSurfaceCard(bg = cardBg, border = cardBorder, modifier = Modifier.weight(1f)) {
                                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            ) {
                                                Icon(icon, null, Modifier.size(14.dp), tint = dotColor)
                                                Text(
                                                    ev.title,
                                                    fontSize = 13.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = DswTheme.colors.labelPrimary,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f),
                                                )
                                                if (!durText.isNullOrBlank()) {
                                                    Text(durText, fontSize = 11.sp, color = dotColor, fontWeight = FontWeight.Medium)
                                                }
                                                if (!timeText.isNullOrBlank()) {
                                                    Text(timeText, fontSize = 10.sp, color = DswTheme.colors.labelTertiary)
                                                }
                                            }
                                            if (ev.detail.isNotBlank()) {
                                                Text(
                                                    ev.detail,
                                                    fontSize = 12.sp,
                                                    lineHeight = 17.sp,
                                                    color = DswTheme.colors.labelSecondary,
                                                    maxLines = 2,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                            if (!ev.statusBadge.isNullOrBlank()) {
                                                Text(
                                                    ev.statusBadge,
                                                    fontSize = 10.sp,
                                                    color = DswTheme.colors.labelTertiary,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        if (subagents.isNotEmpty()) {
                            Spacer(Modifier.height(4.dp))
                            Text("子代理协作分支（${subagents.size}）", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            subagents.forEach { child ->
                                QuietSurfaceCard(bg = cardBg, border = cardBorder) {
                                    Row(
                                        Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        Box(
                                            Modifier
                                                .size(8.dp)
                                                .clip(CircleShape)
                                                .background(if (child.running) accent else DswTheme.colors.success),
                                        )
                                        Column(Modifier.weight(1f)) {
                                            Text(
                                                child.title.ifBlank { child.sessionId },
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.Medium,
                                                color = DswTheme.colors.labelPrimary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            Text(
                                                if (child.running) "运行中" else "已完成",
                                                fontSize = 11.sp,
                                                color = DswTheme.colors.labelSecondary,
                                            )
                                        }
                                        if (onSelectSubagent != null) {
                                            Row(
                                                modifier = Modifier
                                                    .clip(CircleShape)
                                                    .background(accent.copy(alpha = 0.14f))
                                                    .clickable { onSelectSubagent(child.sessionId); onClose?.invoke() }
                                                    .padding(horizontal = 10.dp, vertical = 5.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                            ) {
                                                Icon(Icons.Outlined.AccountTree, null, Modifier.size(13.dp), tint = accent)
                                                Text("进入", fontSize = 11.sp, color = accent, fontWeight = FontWeight.Medium)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                else -> {
                    val cardBg = if (isLight) Color.White.copy(alpha = 0.72f) else Color.White.copy(alpha = 0.06f)
                    val cardBorder = if (isLight) Color(0xFF0F172A).copy(alpha = 0.07f) else Color.White.copy(alpha = 0.09f)

                    Column(
                        Modifier.weight(1f).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        val active = pluginState.active()
                        Text("已启用扩展（${active.size}）", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = DswTheme.colors.labelPrimary)
                        if (active.isEmpty()) {
                            QuietSurfaceCard(bg = cardBg, border = cardBorder) {
                                Text(
                                    "当前未启用任何社区插件。前往插件广场可安装液态玻璃 v2 预设、动态壁纸、鲸鱼娘陪伴或干饭思考动画。",
                                    fontSize = 12.sp,
                                    lineHeight = 18.sp,
                                    color = DswTheme.colors.labelSecondary,
                                )
                            }
                        } else {
                            active.forEach { plugin ->
                                QuietSurfaceCard(bg = cardBg, border = cardBorder) {
                                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Text(plugin.name, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = DswTheme.colors.labelPrimary, modifier = Modifier.weight(1f))
                                            Text(
                                                "v${plugin.schemaVersion}",
                                                fontSize = 11.sp,
                                                color = accent,
                                                fontWeight = FontWeight.Medium,
                                            )
                                        }
                                        Text(
                                            plugin.capabilities().joinToString(" · "),
                                            fontSize = 12.sp,
                                            color = DswTheme.colors.labelSecondary,
                                        )
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                        DswGlassButton(
                            onClick = { onClose?.invoke(); onOpenPlugins() },
                            variant = GlassVariant.TINTED,
                            modifier = Modifier.fillMaxWidth().height(44.dp),
                        ) {
                            Icon(Icons.Outlined.Extension, null, Modifier.size(16.dp))
                            Text("打开插件广场与玻璃预设", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                }
            }
        }
    }
    if (showThemePicker) {
        DswThemePickerSheet(
            onDismiss = { showThemePicker = false },
            onOpenFullWorkshop = {
                onClose?.invoke()
                onOpenAppearanceSettings()
            },
        )
    }
}

@Composable
private fun WorkbenchSegmentedTabs(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
) {
    if (options.isEmpty()) return
    val isLight = DswTheme.colors.isLight
    val clamped = selectedIndex.coerceIn(0, options.lastIndex)
    val railBg = if (isLight) Color(0xFF0F172A).copy(alpha = 0.055f) else Color.White.copy(alpha = 0.07f)
    val pillBg = if (isLight) Color.White else Color.White.copy(alpha = 0.16f)

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .height(38.dp)
            .clip(CircleShape)
            .background(railBg)
            .padding(3.dp),
    ) {
        val segW = maxWidth / options.size
        val offsetX by animateDpAsState(
            targetValue = segW * clamped,
            animationSpec = spring(dampingRatio = 0.78f, stiffness = 440f),
            label = "workbench-tab-offset",
        )
        Box(
            modifier = Modifier
                .offset(x = offsetX)
                .width(segW)
                .fillMaxHeight()
                .clip(CircleShape)
                .background(pillBg),
        )
        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            options.forEachIndexed { idx, label ->
                val active = idx == clamped
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(CircleShape)
                        .clickable { onSelect(idx) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = label,
                        color = if (active) DswTheme.colors.labelPrimary else DswTheme.colors.labelSecondary,
                        fontSize = 12.sp,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun ControlCenterTile(
    icon: ImageVector,
    title: String,
    subtitle: String,
    active: Boolean,
    tileBg: Color,
    tileBorder: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val accent = DswTheme.colors.accent
    val shape = RoundedCornerShape(20.dp)
    val bg = if (active) accent.copy(alpha = 0.16f) else tileBg
    val border = if (active) accent.copy(alpha = 0.55f) else tileBorder

    Column(
        modifier = modifier
            .clip(shape)
            .background(bg)
            .border(if (active) 1.dp else 0.75.dp, border, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 13.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            icon,
            contentDescription = null,
            modifier = Modifier.size(20.dp),
            tint = if (active) accent else DswTheme.colors.labelPrimary,
        )
        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(
                title,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = DswTheme.colors.labelPrimary,
                maxLines = 1,
            )
            Text(
                subtitle,
                fontSize = 11.sp,
                color = if (active) accent else DswTheme.colors.labelSecondary,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun WorkbenchGroupedRow(
    icon: ImageVector,
    iconTint: Color,
    title: String,
    subtitle: String,
    featureKind: io.github.hakunm.deepseekharness.ui.theme.DshFeatureKind? = null,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (featureKind != null) {
            io.github.hakunm.deepseekharness.ui.theme.DshFeatureTileIcon(
                kind = featureKind,
                size = 32.dp,
            )
        } else {
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(iconTint.copy(alpha = 0.15f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, null, Modifier.size(16.dp), tint = iconTint)
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(
                title,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                color = DswTheme.colors.labelPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                subtitle,
                fontSize = 11.sp,
                color = DswTheme.colors.labelSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(
            Icons.AutoMirrored.Outlined.KeyboardArrowRight,
            contentDescription = null,
            modifier = Modifier.size(17.dp),
            tint = DswTheme.colors.labelTertiary,
        )
    }
}

@Composable
private fun QuietSurfaceCard(
    bg: Color,
    border: Color,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val shape = RoundedCornerShape(18.dp)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(bg)
            .border(0.75.dp, border, shape)
            .padding(12.dp),
    ) {
        content()
    }
}
