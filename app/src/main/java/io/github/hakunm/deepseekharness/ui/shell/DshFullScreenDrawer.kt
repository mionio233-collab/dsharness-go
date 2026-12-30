package io.github.hakunm.deepseekharness.ui.shell

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.kyant.capsule.ContinuousRoundedRectangle
import io.github.hakunm.deepseekharness.ConnectionMode
import io.github.hakunm.deepseekharness.HarnessState
import io.github.hakunm.deepseekharness.HarnessViewModel
import io.github.hakunm.deepseekharness.R
import io.github.hakunm.deepseekharness.data.AccountStore
import io.github.hakunm.deepseekharness.data.ChatSession
import io.github.hakunm.deepseekharness.shared.design.GlassTier
import io.github.hakunm.deepseekharness.ui.GoBrandMark
import io.github.hakunm.deepseekharness.ui.LocalModeController
import io.github.hakunm.deepseekharness.ui.LocalSession
import io.github.hakunm.deepseekharness.ui.LocalWorkspaceSheet
import io.github.hakunm.deepseekharness.ui.glass.DswGlassButton
import io.github.hakunm.deepseekharness.ui.glass.DswGlassSurface
import io.github.hakunm.deepseekharness.ui.glass.GlassBackdropScope
import io.github.hakunm.deepseekharness.ui.theme.DswTheme
import io.github.hakunm.deepseekharness.ui.workspace.WorkspaceOrganizerStore
import io.github.neoruaa.glasmio.icons.SfIcon
import kotlinx.coroutines.delay

/**
 * Exact iOS `MainShellView.swift` full-screen interactive push-card drawer host:
 * - Underlay Layer (`zIndex 0`): Full-screen OLED `#000000` (dark) / `#FFFFFF` (light) drawer with `-26dp` parallax
 * - Foreground Layer (`zIndex 10`): Full-bleed Main Chat Canvas sliding smoothly right as a `44dp` rounded iOS card
 *   with ambient drop shadow + live left-edge (`<= 36dp`) drag scrub and velocity-projected spring settle!
 */
@Composable
internal fun DshPushCardDrawerHost(
    isOpen: Boolean,
    onOpenChange: (Boolean) -> Unit,
    gesturesEnabled: Boolean = true,
    drawerContent: @Composable () -> Unit,
    mainContent: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    val reduceMotion = DswTheme.glass.reduceMotion
    val isLight = DswTheme.colors.isLight
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current

    var keepDrawerMounted by remember { mutableStateOf(isOpen) }
    var isDragging by remember { mutableStateOf(false) }
    var dragProgress by remember { mutableFloatStateOf(if (isOpen) 1f else 0f) }

    LaunchedEffect(isOpen, isDragging) {
        if (isOpen || isDragging) {
            keepDrawerMounted = true
        } else {
            delay(420L)
            if (!isOpen && !isDragging) {
                keepDrawerMounted = false
            }
        }
    }

    val animatedProgress by animateFloatAsState(
        targetValue = if (isDragging) dragProgress else if (isOpen) 1f else 0f,
        animationSpec = if (isDragging) spring(stiffness = 10_000f)
        else spring(dampingRatio = 0.88f, stiffness = 275f),
        label = "push-drawer-progress",
    )

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .pointerInput(gesturesEnabled, isOpen) {
                if (!gesturesEnabled) return@pointerInput
                val edgeZonePx = with(density) { 36.dp.toPx() }
                val widthPx = size.width.toFloat().coerceAtLeast(1f)
                var mode = 0 // 0=none, 1=opening, 2=closing
                var accumulated = 0f
                var lastDelta = 0f
                detectHorizontalDragGestures(
                    onDragStart = { startOffset ->
                        accumulated = 0f
                        lastDelta = 0f
                        mode = when {
                            !isOpen && startOffset.x <= edgeZonePx -> 1
                            isOpen -> 2
                            else -> 0
                        }
                        if (mode != 0) {
                            keepDrawerMounted = true
                            isDragging = true
                            dragProgress = if (isOpen) 1f else 0f
                            if (mode == 1) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        }
                    },
                    onHorizontalDrag = { change, dragAmount ->
                        if (mode == 0) return@detectHorizontalDragGestures
                        if (mode == 1 && accumulated + dragAmount < 0f && dragProgress <= 0f) return@detectHorizontalDragGestures
                        if (mode == 2 && accumulated + dragAmount > 0f && dragProgress >= 1f) return@detectHorizontalDragGestures
                        change.consume()
                        accumulated += dragAmount
                        lastDelta = dragAmount
                        dragProgress = if (mode == 1) {
                            (accumulated / widthPx).coerceIn(0f, 1f)
                        } else {
                            (1f + accumulated / widthPx).coerceIn(0f, 1f)
                        }
                    },
                    onDragEnd = {
                        if (mode != 0) {
                            val projected = (dragProgress + (lastDelta * 8f) / widthPx).coerceIn(0f, 1f)
                            val shouldOpen = if (mode == 1) projected > 0.28f else projected > 0.68f
                            if (shouldOpen != isOpen) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                            isDragging = false
                            mode = 0
                            onOpenChange(shouldOpen)
                        }
                    },
                    onDragCancel = {
                        if (mode != 0) {
                            isDragging = false
                            mode = 0
                        }
                    },
                )
            },
    ) {
        val screenWPx = with(density) { maxWidth.toPx().coerceAtLeast(1f) }
        val progress = if (reduceMotion) (if (isOpen) 1f else 0f) else animatedProgress.coerceIn(0f, 1f)
        val drawerActive = keepDrawerMounted || isOpen || progress > 0.001f
        val cardRadiusDp = if (reduceMotion || progress <= 0.002f) 0.dp else minOf(44f, progress * 180f).dp
        val mainOffsetPx = if (reduceMotion) 0f else screenWPx * progress
        val parallaxPx = if (reduceMotion) 0f else with(density) { (-26.dp * (1f - progress)).toPx() }
        val dimAlpha = if (reduceMotion) 0f else 0.16f * (1f - progress)

        // Underlay Layer: Full-Screen Minimalist Drawer
        if (drawerActive) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .zIndex(0f)
                    .graphicsLayer { translationX = parallaxPx },
            ) {
                drawerContent()
                if (dimAlpha > 0.003f) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = dimAlpha)),
                    )
                }
            }
        }

        // Foreground Layer: Full-bleed 44pt rounded Main Chat Canvas sliding right
        val cardShape = remember(cardRadiusDp) {
            if (cardRadiusDp > 0.dp) ContinuousRoundedRectangle(cardRadiusDp) else RoundedCornerShape(0.dp)
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .zIndex(10f)
                .graphicsLayer {
                    translationX = mainOffsetPx
                    alpha = if (reduceMotion && isOpen) 0f else 1f
                    if (cardRadiusDp > 0.dp) {
                        shape = cardShape
                        clip = true
                        shadowElevation = with(density) { 22.dp.toPx() }
                    }
                }
                .background(if (isLight) Color.White else Color.Black),
        ) {
            mainContent()
            // Absorb stray taps on the peeking edge while drawer is open
            if (isOpen && !isDragging) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .clickable(onClick = { onOpenChange(false) }),
                )
            }
        }
    }
}

/**
 * Exact iOS `MainShellView.swift:468-660` full-screen minimalist drawer:
 * - Pure OLED `#000000` (dark) / `#FFFFFF` (light) surface
 * - Top: `BrandLogo(24)` + `DSHarness` (`22sp SemiBold`) + `[GO]` mono badge + Merged Liquid Glass `( 🔍 | ✕ )` capsule
 * - Clean full-width monochrome nav rows (`文件库`, `已排定`, `插件广场`, `多模态`, desktop connection)
 * - Collapsible workspace accordion with `1dp` tree guide line + airy `15.5sp` session rows
 * - Bottom `36dp` fade scrim + Left `48dp` glass `gearshape` circle + Right `48dp` blue/emerald gradient `✎ 聊天` capsule!
 */
@Composable
internal fun DshFullScreenDrawerContent(
    state: HarnessState,
    viewModel: HarnessViewModel,
    onCreate: () -> Unit,
    onManageWorkspaces: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenFiles: () -> Unit,
    onOpenPlugins: () -> Unit,
    onOpenAutomation: () -> Unit,
    onOpenMultimodal: () -> Unit,
    onConnect: () -> Unit,
    onSwitchToLocal: (() -> Unit)? = null,
    onClose: () -> Unit,
    local: LocalModeController? = null,
) {
    val isLight = DswTheme.colors.isLight
    val surfaceBg = if (isLight) Color.White else Color.Black
    val accent = DswTheme.colors.accent
    val colors = DswTheme.colors
    val context = LocalContext.current
    val connectionMode = ConnectionMode.derive(state.connected, local?.hasUsableApi == true)
    val isDesktopMode = connectionMode == ConnectionMode.ONLINE && local == null
    val signedInAccount by AccountStore.current.collectAsState()

    var showSearch by rememberSaveable { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var sortByTitle by rememberSaveable { mutableStateOf(false) }
    var showNewWsSheet by remember { mutableStateOf(false) }
    var renameWorkspace by remember { mutableStateOf<String?>(null) }
    var localSessionMenu by remember { mutableStateOf<LocalSession?>(null) }
    var renameSession by remember { mutableStateOf<LocalSession?>(null) }
    var confirmDeleteSession by remember { mutableStateOf<LocalSession?>(null) }
    var onlineMenu by remember { mutableStateOf<ChatSession?>(null) }
    var onlineRename by remember { mutableStateOf<ChatSession?>(null) }
    val expandedFolders = remember { mutableStateMapOf<String, Boolean>() }

    val normalizedQuery = searchQuery.trim().lowercase()
    val localWorkspaceMode = local != null && (local.active || !state.connected)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(surfaceBg),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding(),
        ) {
            // 1. Top Bar: BrandLogo + DSHarness [GO] left + Merged 2-Button Liquid Glass Capsule (🔍 | ✕) right
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(top = 10.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    GoBrandMark(Modifier.size(24.dp), tint = colors.labelPrimary)
                    Text(
                        text = "DSHarness",
                        color = colors.labelPrimary,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(7.dp))
                            .background(if (isLight) Color(0xFF111827) else Color.White)
                            .padding(horizontal = 7.5.dp, vertical = 3.dp),
                    ) {
                        Text(
                            text = "GO",
                            color = if (isLight) Color.White else Color(0xFF0B1120),
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            fontFamily = FontFamily.Monospace,
                            letterSpacing = 0.5.sp,
                        )
                    }
                }

                // Merged 2-Button Frosted iOS Pill (🔍 | ✕) styled for pure OLED #FFFFFF/#000000 drawer surface
                val drawerPillBg = if (isLight) Color(0xFFF3F5F8) else Color(0xFF1A1E26)
                val drawerPillBorder = if (isLight) {
                    Brush.linearGradient(listOf(Color.White, Color(0xFF0F172A).copy(alpha = 0.10f)))
                } else {
                    Brush.linearGradient(listOf(Color.White.copy(alpha = 0.28f), Color.White.copy(alpha = 0.08f)))
                }
                Box(
                    modifier = Modifier
                        .shadow(
                            elevation = if (isLight) 10.dp else 6.dp,
                            shape = CircleShape,
                            ambientColor = Color.Black.copy(alpha = if (isLight) 0.10f else 0.35f),
                            spotColor = Color.Black.copy(alpha = if (isLight) 0.12f else 0.35f),
                        )
                        .clip(CircleShape)
                        .background(drawerPillBg)
                        .border(0.8.dp, drawerPillBorder, CircleShape),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(width = 46.dp, height = 42.dp)
                                .clip(CircleShape)
                                .clickable {
                                    showSearch = !showSearch
                                    if (!showSearch) searchQuery = ""
                                }
                                .semantics { contentDescription = "搜索会话" },
                            contentAlignment = Alignment.Center,
                        ) {
                            SfIcon(
                                systemName = "magnifyingglass",
                                contentDescription = null,
                                size = 16.5.dp,
                                tint = if (showSearch) accent else colors.labelPrimary,
                            )
                        }
                        Box(
                            modifier = Modifier
                                .size(width = 46.dp, height = 42.dp)
                                .clip(CircleShape)
                                .clickable(onClick = onClose)
                                .semantics { contentDescription = "关闭侧栏" },
                            contentAlignment = Alignment.Center,
                        ) {
                            SfIcon(
                                systemName = "xmark",
                                contentDescription = null,
                                size = 15.5.dp,
                                tint = colors.labelPrimary,
                            )
                        }
                    }
                }
            }

            // Expandable Search Bar
            AnimatedVisibility(
                visible = showSearch,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp)
                        .padding(bottom = 10.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(colors.labelPrimary.copy(alpha = if (isLight) 0.05f else 0.08f))
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SfIcon("magnifyingglass", null, size = 14.dp, tint = colors.labelSecondary)
                    Box(Modifier.weight(1f)) {
                        if (searchQuery.isEmpty()) {
                            Text(
                                "搜索会话…",
                                color = colors.labelTertiary,
                                fontSize = 14.5.sp,
                            )
                        }
                        BasicTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            singleLine = true,
                            textStyle = TextStyle(color = colors.labelPrimary, fontSize = 14.5.sp),
                            cursorBrush = SolidColor(accent),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    if (searchQuery.isNotEmpty()) {
                        Box(
                            modifier = Modifier
                                .size(22.dp)
                                .clip(CircleShape)
                                .clickable { searchQuery = "" },
                            contentAlignment = Alignment.Center,
                        ) {
                            SfIcon("xmark", null, size = 12.dp, tint = colors.labelSecondary)
                        }
                    }
                }
            }

            // 2. Scrollable Clean Minimalist Navigation + Collapsible Workspaces + Conversations
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 112.dp),
            ) {
                // Monochrome Minimalist Navigation Rows (exact iOS MainShellView.swift:998-1051)
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    DrawerMinimalNavRow("folder", if (isDesktopMode) "电脑端文件" else "文件库") {
                        onClose(); onOpenFiles()
                    }
                    DrawerMinimalNavRow("clock", "已排定") {
                        onClose(); onOpenAutomation()
                    }
                    DrawerMinimalNavRow("puzzlepiece.extension", "插件广场") {
                        onClose(); onOpenPlugins()
                    }
                    if (!isDesktopMode) {
                        DrawerMinimalNavRow("photo.on.rectangle", "多模态") {
                            onClose(); onOpenMultimodal()
                        }
                    }
                    if (isDesktopMode && onSwitchToLocal != null) {
                        DrawerMinimalNavRow("iphone", "切回手机端") {
                            onClose(); onSwitchToLocal()
                        }
                    } else if (signedInAccount != null || state.connected) {
                        DrawerMinimalNavRow(
                            sfSymbol = "desktopcomputer",
                            label = if (state.connected) "回到电脑端" else "连接电脑端",
                            statusDot = if (state.connected) Color(0xFF22C55E) else null,
                        ) {
                            onClose(); onConnect()
                        }
                    }
                }

                Spacer(Modifier.height(18.dp))

                // Workspaces & Conversations Section Header
                Row(
                    modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (isDesktopMode) "电脑工作区" else "工作区与对话",
                        color = colors.labelSecondary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f),
                    )
                    Box(
                        modifier = Modifier
                            .size(30.dp)
                            .clip(CircleShape)
                            .clickable { sortByTitle = !sortByTitle }
                            .semantics { contentDescription = "切换排序" },
                        contentAlignment = Alignment.Center,
                    ) {
                        SfIcon(
                            "arrow.up.arrow.down",
                            null,
                            size = 14.dp,
                            tint = if (sortByTitle) accent else colors.labelSecondary,
                        )
                    }
                    if (localWorkspaceMode && local != null) {
                        Box(
                            modifier = Modifier
                                .size(30.dp)
                                .clip(CircleShape)
                                .clickable { showNewWsSheet = true }
                                .semantics { contentDescription = "新建工作区文件夹" },
                            contentAlignment = Alignment.Center,
                        ) {
                            SfIcon("folder.badge.plus", null, size = 15.dp, tint = colors.labelSecondary)
                        }
                    }
                }

                if (localWorkspaceMode && local != null) {
                    val localSessions = local.sessions
                        .filterNot { it.archived }
                        .filter { s ->
                            normalizedQuery.isBlank() ||
                                s.title.contains(normalizedQuery, ignoreCase = true) ||
                                (s.workspace ?: "").contains(normalizedQuery, ignoreCase = true)
                        }
                        .let { list ->
                            if (sortByTitle) list.sortedWith(compareByDescending<LocalSession> { it.pinned }.thenBy { it.title.lowercase() })
                            else list.sortedWith(compareByDescending<LocalSession> { it.pinned }.thenByDescending { it.updatedAt })
                        }

                    val orgStore = remember(context) { WorkspaceOrganizerStore.get(context) }
                    val orgState by orgStore.state.collectAsState()
                    val sessionGroups = localSessions.groupBy { it.workspace ?: "" }
                    val namedWorkspaces = orgState.ordered((local.workspaces + sessionGroups.keys).filter { it.isNotBlank() }.distinct())
                    val ungrouped = sessionGroups[""].orEmpty()

                    // Named Workspace Folders (collapsible accordion with 1dp tree guide line)
                    namedWorkspaces.forEach { wsName ->
                        val wsSessions = sessionGroups[wsName].orEmpty()
                        val expanded = expandedFolders[wsName] ?: (wsName == local.activeWorkspace || normalizedQuery.isNotBlank())
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { expandedFolders[wsName] = !expanded }
                                .padding(horizontal = 6.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            SfIcon(
                                systemName = if (expanded) "chevron.down" else "chevron.right",
                                contentDescription = null,
                                size = 11.dp,
                                tint = colors.labelTertiary,
                            )
                            SfIcon("folder", null, size = 16.dp, tint = colors.labelSecondary)
                            Text(
                                text = wsName,
                                color = colors.labelPrimary,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            if (wsSessions.isNotEmpty()) {
                                Text(
                                    text = "${wsSessions.size}",
                                    color = colors.labelTertiary,
                                    fontSize = 12.sp,
                                )
                            }
                        }
                        if (expanded && wsSessions.isNotEmpty()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(IntrinsicSize.Min)
                                    .padding(start = 15.dp, bottom = 6.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .width(1.dp)
                                        .fillMaxHeight()
                                        .background(colors.labelPrimary.copy(alpha = if (isLight) 0.10f else 0.14f)),
                                )
                                Column(
                                    modifier = Modifier.weight(1f).padding(start = 12.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    wsSessions.forEach { session ->
                                        DrawerLocalSessionRow(
                                            session = session,
                                            selected = session.id == local.currentId,
                                            running = session.id in local.runningSessionIds,
                                            menuOpen = localSessionMenu?.id == session.id,
                                            busy = local.busy,
                                            onSelect = { local.switchSession(session.id); onClose() },
                                            onOpenMenu = { localSessionMenu = session },
                                            onDismissMenu = { localSessionMenu = null },
                                            onPin = { local.togglePinned(session.id); localSessionMenu = null },
                                            onRename = { renameSession = session; localSessionMenu = null },
                                            onFork = { local.forkSession(session.id); localSessionMenu = null },
                                            onArchive = { local.archiveSession(session.id); localSessionMenu = null },
                                            onDelete = { confirmDeleteSession = session; localSessionMenu = null },
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Ungrouped / All Recent Conversations
                    if (ungrouped.isNotEmpty()) {
                        if (namedWorkspaces.isNotEmpty()) {
                            Spacer(Modifier.height(10.dp))
                            Text(
                                text = "最近对话",
                                color = colors.labelSecondary,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.padding(bottom = 6.dp),
                            )
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            ungrouped.forEach { session ->
                                DrawerLocalSessionRow(
                                    session = session,
                                    selected = session.id == local.currentId,
                                    running = session.id in local.runningSessionIds,
                                    menuOpen = localSessionMenu?.id == session.id,
                                    busy = local.busy,
                                    onSelect = { local.switchSession(session.id); onClose() },
                                    onOpenMenu = { localSessionMenu = session },
                                    onDismissMenu = { localSessionMenu = null },
                                    onPin = { local.togglePinned(session.id); localSessionMenu = null },
                                    onRename = { renameSession = session; localSessionMenu = null },
                                    onFork = { local.forkSession(session.id); localSessionMenu = null },
                                    onArchive = { local.archiveSession(session.id); localSessionMenu = null },
                                    onDelete = { confirmDeleteSession = session; localSessionMenu = null },
                                )
                            }
                        }
                    }

                    if (localSessions.isEmpty() && namedWorkspaces.isEmpty()) {
                        Text(
                            text = if (normalizedQuery.isBlank()) "暂无对话记录" else "未找到匹配会话",
                            color = colors.labelTertiary,
                            fontSize = 14.sp,
                            modifier = Modifier.padding(vertical = 18.dp),
                        )
                    }
                } else {
                    // Remote Desktop Sessions grouped by workspace
                    val visibleRemote = state.sessions.filter { s ->
                        s.origin != "subagent" &&
                            (!s.blank || s.id == state.selectedSessionId) &&
                            (normalizedQuery.isBlank() || listOfNotNull(s.title, s.workspaceTitle, s.cwd)
                                .any { it.contains(normalizedQuery, ignoreCase = true) })
                    }.let { list ->
                        if (sortByTitle) list.sortedBy { (it.title ?: "").lowercase() }
                        else list.sortedByDescending { it.updatedAt }
                    }
                    val groupedRemote = visibleRemote.groupBy { s ->
                        s.workspaceTitle ?: state.chatWorkspaces.firstOrNull { it.id == s.workspaceId }?.title ?: "未分组"
                    }
                    if (visibleRemote.isEmpty()) {
                        Text(
                            text = if (normalizedQuery.isBlank()) "暂无桌面会话" else "未找到匹配会话",
                            color = colors.labelTertiary,
                            fontSize = 14.sp,
                            modifier = Modifier.padding(vertical = 18.dp),
                        )
                    } else {
                        groupedRemote.forEach { (wsTitle, sessions) ->
                            val expanded = expandedFolders[wsTitle] ?: true
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable { expandedFolders[wsTitle] = !expanded }
                                    .padding(horizontal = 6.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                SfIcon(if (expanded) "chevron.down" else "chevron.right", null, size = 11.dp, tint = colors.labelTertiary)
                                SfIcon("folder", null, size = 16.dp, tint = Color(0xFF10B981))
                                Text(
                                    text = wsTitle,
                                    color = colors.labelPrimary,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Text("${sessions.size}", color = colors.labelTertiary, fontSize = 12.sp)
                            }
                            if (expanded) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(IntrinsicSize.Min)
                                        .padding(start = 15.dp, bottom = 6.dp),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .width(1.dp)
                                            .fillMaxHeight()
                                            .background(colors.labelPrimary.copy(alpha = if (isLight) 0.10f else 0.14f)),
                                    )
                                    Column(
                                        modifier = Modifier.weight(1f).padding(start = 12.dp),
                                        verticalArrangement = Arrangement.spacedBy(2.dp),
                                    ) {
                                        sessions.forEach { s ->
                                            val isCurrent = s.id == state.selectedSessionId
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clip(RoundedCornerShape(12.dp))
                                                    .background(
                                                        if (isCurrent) colors.labelPrimary.copy(alpha = if (isLight) 0.06f else 0.12f)
                                                        else Color.Transparent,
                                                    )
                                                    .clickable {
                                                        viewModel.selectSession(s.id)
                                                        onClose()
                                                    }
                                                    .padding(horizontal = 10.dp, vertical = 10.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            ) {
                                                if (s.running) {
                                                    Box(Modifier.size(7.dp).clip(CircleShape).background(Color(0xFF10B981)))
                                                }
                                                Text(
                                                    text = s.title?.takeIf { it.isNotBlank() } ?: "未命名会话",
                                                    color = colors.labelPrimary,
                                                    fontSize = 15.5.sp,
                                                    fontWeight = if (isCurrent) FontWeight.Medium else FontWeight.Normal,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f),
                                                )
                                                Box {
                                                    Box(
                                                        modifier = Modifier
                                                            .size(28.dp)
                                                            .clip(CircleShape)
                                                            .clickable { onlineMenu = s },
                                                        contentAlignment = Alignment.Center,
                                                    ) {
                                                        Icon(Icons.Outlined.MoreHoriz, null, Modifier.size(17.dp), tint = colors.labelTertiary)
                                                    }
                                                    DropdownMenu(
                                                        expanded = onlineMenu?.id == s.id,
                                                        onDismissRequest = { onlineMenu = null },
                                                    ) {
                                                        DropdownMenuItem(text = { Text("重命名") }, onClick = { onlineRename = s; onlineMenu = null })
                                                        DropdownMenuItem(text = { Text("分支对话") }, onClick = { viewModel.forkSession(s.id); onlineMenu = null })
                                                        DropdownMenuItem(text = { Text("归档") }, onClick = { viewModel.archiveSession(s.id); onlineMenu = null })
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // 3. Bottom 36dp Soft Fade Scrim + Floating Thumb Bar (Left 48dp ⚙️ Glass Circle + Right Primary Blue/Emerald Capsule)
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth(),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(36.dp)
                    .background(
                        Brush.verticalGradient(
                            0.0f to surfaceBg.copy(alpha = 0f),
                            0.65f to surfaceBg.copy(alpha = 0.86f),
                            1.0f to surfaceBg,
                        ),
                    ),
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(surfaceBg)
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 14.dp, top = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val gearBg = if (isLight) Color(0xFFF3F5F8) else Color(0xFF1A1E26)
                val gearBorder = if (isLight) {
                    Brush.linearGradient(listOf(Color.White, Color(0xFF0F172A).copy(alpha = 0.10f)))
                } else {
                    Brush.linearGradient(listOf(Color.White.copy(alpha = 0.28f), Color.White.copy(alpha = 0.08f)))
                }
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .shadow(
                            elevation = if (isLight) 10.dp else 6.dp,
                            shape = CircleShape,
                            ambientColor = Color.Black.copy(alpha = if (isLight) 0.10f else 0.35f),
                            spotColor = Color.Black.copy(alpha = if (isLight) 0.12f else 0.35f),
                        )
                        .clip(CircleShape)
                        .background(gearBg)
                        .border(0.8.dp, gearBorder, CircleShape)
                        .clickable { onClose(); onOpenSettings() }
                        .semantics { contentDescription = "设置" },
                    contentAlignment = Alignment.Center,
                ) {
                    SfIcon("gearshape", null, size = 19.dp, tint = colors.labelPrimary)
                }

                Spacer(Modifier.weight(1f))

                val gradColors = if (isDesktopMode) {
                    listOf(Color(0xFF10B981), Color(0xFF059669))
                } else {
                    listOf(Color(0xFF398DFF), Color(0xFF2472F5))
                }
                val glowShadow = if (isDesktopMode) Color(0xFF059669) else Color(0xFF2472F5)
                Row(
                    modifier = Modifier
                        .height(48.dp)
                        .shadow(
                            elevation = 14.dp,
                            shape = CircleShape,
                            ambientColor = glowShadow.copy(alpha = if (isLight) 0.28f else 0.45f),
                            spotColor = glowShadow.copy(alpha = if (isLight) 0.28f else 0.45f),
                        )
                        .clip(CircleShape)
                        .background(Brush.verticalGradient(gradColors))
                        .border(
                            width = 0.7.dp,
                            brush = Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.45f), Color.White.copy(alpha = 0.08f))),
                            shape = CircleShape,
                        )
                        .clickable {
                            onCreate()
                            onClose()
                        }
                        .padding(horizontal = 22.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SfIcon(
                        systemName = if (isDesktopMode) "desktopcomputer" else "square.and.pencil",
                        contentDescription = null,
                        size = 16.5.dp,
                        tint = Color.White,
                    )
                    Text(
                        text = if (isDesktopMode) "新桌面会话" else "聊天",
                        color = Color.White,
                        fontSize = 16.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }

    // Dialogs for session/workspace management
    if (showNewWsSheet && local != null) {
        LocalWorkspaceSheet(local) { showNewWsSheet = false }
    }
    renameWorkspace?.let { old ->
        if (local != null) {
            var name by remember(old) { mutableStateOf(old) }
            var err by remember(old) { mutableStateOf<String?>(null) }
            AlertDialog(
                onDismissRequest = { renameWorkspace = null },
                title = { Text("重命名工作区") },
                text = {
                    Column {
                        OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true)
                        err?.let { Text(it, color = colors.danger, fontSize = 12.sp) }
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        err = local.renameWorkspace(old, name)
                        if (err == null) renameWorkspace = null
                    }) { Text("保存") }
                },
                dismissButton = { TextButton(onClick = { renameWorkspace = null }) { Text("取消") } },
            )
        }
    }
    renameSession?.let { s ->
        var title by remember(s.id) { mutableStateOf(s.title) }
        AlertDialog(
            onDismissRequest = { renameSession = null },
            title = { Text("重命名会话") },
            text = { OutlinedTextField(value = title, onValueChange = { title = it }, singleLine = true) },
            confirmButton = {
                TextButton(onClick = {
                    local?.renameSession(s.id, title)
                    renameSession = null
                }) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { renameSession = null }) { Text("取消") } },
        )
    }
    confirmDeleteSession?.let { s ->
        AlertDialog(
            onDismissRequest = { confirmDeleteSession = null },
            title = { Text("删除会话") },
            text = { Text("确定要删除「${s.title}」吗？此操作无法撤销。") },
            confirmButton = {
                TextButton(onClick = {
                    local?.deleteSession(s.id)
                    confirmDeleteSession = null
                }) { Text("删除", color = colors.danger) }
            },
            dismissButton = { TextButton(onClick = { confirmDeleteSession = null }) { Text("取消") } },
        )
    }
    onlineRename?.let { s ->
        var title by remember(s.id) { mutableStateOf(s.title.orEmpty()) }
        AlertDialog(
            onDismissRequest = { onlineRename = null },
            title = { Text("重命名桌面会话") },
            text = { OutlinedTextField(value = title, onValueChange = { title = it }, singleLine = true) },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.renameSession(s.id, title.ifBlank { s.title.orEmpty() })
                    onlineRename = null
                }) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { onlineRename = null }) { Text("取消") } },
        )
    }
}

@Composable
private fun DrawerMinimalNavRow(
    sfSymbol: String,
    label: String,
    statusDot: Color? = null,
    onClick: () -> Unit,
) {
    val colors = DswTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        SfIcon(
            systemName = sfSymbol,
            contentDescription = null,
            size = 19.dp,
            tint = colors.labelPrimary.copy(alpha = 0.86f),
        )
        Text(
            text = label,
            color = colors.labelPrimary,
            fontSize = 16.sp,
            fontWeight = FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (statusDot != null) {
            Box(Modifier.size(7.dp).clip(CircleShape).background(statusDot))
        }
    }
}

@Composable
private fun DrawerLocalSessionRow(
    session: LocalSession,
    selected: Boolean,
    running: Boolean,
    menuOpen: Boolean,
    busy: Boolean,
    onSelect: () -> Unit,
    onOpenMenu: () -> Unit,
    onDismissMenu: () -> Unit,
    onPin: () -> Unit,
    onRename: () -> Unit,
    onFork: () -> Unit,
    onArchive: () -> Unit,
    onDelete: () -> Unit,
) {
    val colors = DswTheme.colors
    val isLight = colors.isLight
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(
                if (selected) colors.labelPrimary.copy(alpha = if (isLight) 0.06f else 0.12f)
                else Color.Transparent,
            )
            .clickable(onClick = onSelect)
            .padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (running) {
            Box(Modifier.size(7.dp).clip(CircleShape).background(colors.accent))
        } else if (session.pinned) {
            SfIcon("pin.fill", null, size = 12.dp, tint = colors.accent)
        }
        Text(
            text = session.title.ifBlank { "未命名对话" },
            color = colors.labelPrimary,
            fontSize = 15.5.sp,
            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Box {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .clickable(enabled = !busy, onClick = onOpenMenu),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Outlined.MoreHoriz, null, Modifier.size(17.dp), tint = colors.labelTertiary)
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = onDismissMenu) {
                DropdownMenuItem(
                    text = { Text(stringResource(if (session.pinned) R.string.unpin_session else R.string.pin_session)) },
                    onClick = onPin,
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.rename_session)) },
                    onClick = onRename,
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.fork_session)) },
                    onClick = onFork,
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.archive_session)) },
                    enabled = !busy,
                    onClick = onArchive,
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.delete_session), color = colors.danger) },
                    onClick = onDelete,
                )
            }
        }
    }
}
