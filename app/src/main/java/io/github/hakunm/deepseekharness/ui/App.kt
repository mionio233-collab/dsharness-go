package io.github.hakunm.deepseekharness.ui

import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.TextButton
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.NavigationDrawerItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.hakunm.deepseekharness.HarnessState
import io.github.hakunm.deepseekharness.HarnessViewModel
import io.github.hakunm.deepseekharness.R
import io.github.hakunm.deepseekharness.ConnectionMode
import io.github.hakunm.deepseekharness.ui.theme.DswTheme
import io.github.neoruaa.glasmio.glass.GlasmioBackdropHost
import io.github.neoruaa.glasmio.glass.LocalBlurBackdrop
import io.github.neoruaa.glasmio.glass.glassBackdropSource
import io.github.neoruaa.glasmio.glass.render.backdrops.rememberLayerBackdrop
import io.github.neoruaa.glasmio.glass.trackBackdropPosition
import kotlinx.coroutines.launch

private enum class MainSection(val label: Int) {
    Chat(R.string.chat), Files(R.string.files), Settings(R.string.settings), Plugins(R.string.community_plugins), DesktopPlugins(R.string.community_plugins), Automations(R.string.sidebar_panel_automation),
}

internal val LocalAccountNavigation = androidx.compose.runtime.staticCompositionLocalOf<() -> Unit> { {} }

@Composable
fun DeepSeekHarnessApp(viewModel: HarnessViewModel) {
    val state by viewModel.state.collectAsState()
    val snackbar = remember { SnackbarHostState() }
    val errorMessage = state.error?.let { localError(it) }
    LaunchedEffect(errorMessage) {
        if (errorMessage != null) {
            snackbar.showSnackbar(errorMessage)
            viewModel.clearError()
        }
    }
    var localConfig by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    val local = remember { LocalModeController.get(context.applicationContext) }
    // 用户主动“切回本地 API 模式”后保留电脑端配对，只是不再走联机界面；重启后仍保持本地。
    val modePrefs = remember { context.getSharedPreferences("connection_mode", android.content.Context.MODE_PRIVATE) }
    var preferLocal by remember { mutableStateOf(modePrefs.getBoolean(KEY_PREFER_LOCAL, false)) }
    val setPreferLocal = { value: Boolean ->
        preferLocal = value
        modePrefs.edit().putBoolean(KEY_PREFER_LOCAL, value).apply()
    }
    var showConnection by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(state.connected) { if (state.connected) showConnection = false }
    val signedInAccount by io.github.hakunm.deepseekharness.data.AccountStore.current.collectAsState()
    LaunchedEffect(signedInAccount) {
        // Logging out automatically returns to phone-local mode and closes desktop connect sheets.
        if (signedInAccount == null) {
            showConnection = false
            setPreferLocal(true)
        }
    }

    var localPlugins by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    var showSettings by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    val settingsNavigation = rememberSettingsNavigation()
    val connectedScreens = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    var showFiles by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    var showAccount by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    var showLiveVoice by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    var showLocalAutomation by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    val resultSession by io.github.hakunm.deepseekharness.agent.PhoneConversationReturn.requested.collectAsState()
    var returningLocal by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    val onlineActive = state.connected && !preferLocal && !returningLocal
    val connectionMode = ConnectionMode.derive(onlineActive, local.hasUsableApi)
    val switchToLocal = {
        setPreferLocal(true)
        if (!local.hasUsableApi) localConfig = true
    }
    // 本地界面里点“连接电脑端”：已有配对就直接切回联机，否则进入配对页。
    val connectDesktop = {
        setPreferLocal(false)
        returningLocal = false
        if (!state.connected) showConnection = true
    }
    // 点按电脑端会话的完成通知：回到联机界面并打开该会话。
    val desktopSession by io.github.hakunm.deepseekharness.ChatNotifications.desktopRequested.collectAsState()
    LaunchedEffect(desktopSession, state.connected) {
        val id = desktopSession ?: return@LaunchedEffect
        if (!state.connected) return@LaunchedEffect
        connectDesktop()
        localConfig = false; localPlugins = false; showSettings = false; showFiles = false
        viewModel.selectSession(id)
        io.github.hakunm.deepseekharness.ChatNotifications.desktopRequested.value = null
    }
    // 首次开始生成时申请通知权限（Android 13+），用于后台生成完成提醒；只问一次。
    val notificationPermission = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { }
    val generating = local.busy || state.liveChat != null
    LaunchedEffect(generating) {
        if (!generating || android.os.Build.VERSION.SDK_INT < 33) return@LaunchedEffect
        if (io.github.hakunm.deepseekharness.ChatNotifications.canNotify(context)) return@LaunchedEffect
        if (modePrefs.getBoolean(KEY_NOTIFICATION_ASKED, false)) return@LaunchedEffect
        modePrefs.edit().putBoolean(KEY_NOTIFICATION_ASKED, true).apply()
        notificationPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
    }
    LaunchedEffect(resultSession) {
        val id = resultSession ?: return@LaunchedEffect
        if (local.sessions.any { it.id == id }) {
            local.switchSession(id)
            returningLocal = true
            localConfig = false; localPlugins = false; showSettings = false; showFiles = false; showConnection = false; showAccount = false
        }
        io.github.hakunm.deepseekharness.agent.PhoneConversationReturn.requested.value = null
    }
    // Hoisted global Automation notification tap handler: works from Desktop mode, Settings, Files, or Local mode
    // and strictly defaults to viewing the completed run without silently re-running!
    val pendingAutomationRunId by io.github.hakunm.deepseekharness.automation.AutomationNavigation.pendingRun.collectAsState()
    LaunchedEffect(pendingAutomationRunId) {
        val runId = pendingAutomationRunId ?: return@LaunchedEffect
        val run = io.github.hakunm.deepseekharness.automation.AutomationStore.get(context).state.value.runs.find { it.id == runId }
        if (run != null) {
            returningLocal = true
            setPreferLocal(true)
            localConfig = false; localPlugins = false; showSettings = false; showFiles = false; showConnection = false; showAccount = false; showLocalAutomation = false
            local.openAutomationRun(run)
        }
        io.github.hakunm.deepseekharness.automation.AutomationNavigation.pendingRun.value = null
    }
    // Global `dsharnessgo://` deep link router (1:1 parity with iOS DeepLinkRouter)
    val pendingDeepLink by io.github.hakunm.deepseekharness.DeepLinkNavigation.pendingRoute.collectAsState()
    LaunchedEffect(pendingDeepLink) {
        val route = pendingDeepLink ?: return@LaunchedEffect
        fun clearOverlays() {
            showAccount = false
            showLiveVoice = false
            localConfig = false
            showConnection = false
            showFiles = false
            localPlugins = false
            showSettings = false
            showLocalAutomation = false
        }
        when (route) {
            io.github.hakunm.deepseekharness.DshDeepLinkRoute.NewChat -> {
                clearOverlays()
                returningLocal = true
                setPreferLocal(true)
                local.newSession()
                if (state.connected) viewModel.selectSession(null)
            }
            is io.github.hakunm.deepseekharness.DshDeepLinkRoute.Chat -> {
                clearOverlays()
                returningLocal = true
                setPreferLocal(true)
                route.prompt?.let { prompt ->
                    local.updateDraft(local.draftKey()) { it.copy(text = prompt) }
                }
            }
            io.github.hakunm.deepseekharness.DshDeepLinkRoute.Theme -> {
                clearOverlays()
                settingsNavigation.reset()
                settingsNavigation.open("appearance")
                showSettings = true
            }
            io.github.hakunm.deepseekharness.DshDeepLinkRoute.Plugins -> {
                clearOverlays()
                localPlugins = true
            }
            io.github.hakunm.deepseekharness.DshDeepLinkRoute.Files -> {
                clearOverlays()
                showFiles = true
            }
            io.github.hakunm.deepseekharness.DshDeepLinkRoute.Automation -> {
                clearOverlays()
                showLocalAutomation = true
            }
            io.github.hakunm.deepseekharness.DshDeepLinkRoute.Settings -> {
                clearOverlays()
                settingsNavigation.reset()
                showSettings = true
            }
            io.github.hakunm.deepseekharness.DshDeepLinkRoute.DesktopConnect -> {
                clearOverlays()
                connectDesktop()
            }
        }
        io.github.hakunm.deepseekharness.DeepLinkNavigation.pendingRoute.value = null
    }
    val wideLocal = LocalConfiguration.current.screenWidthDp >= 840
    val showingOwnChatScene = !state.restoring && !showAccount && !showLiveVoice && !localConfig &&
        !showConnection && !showFiles && !localPlugins && !showSettings && !showLocalAutomation && connectionMode != ConnectionMode.ONLINE
    val modalBlurActive = io.github.hakunm.deepseekharness.ui.glass.ModalBackdropBlurHost.isBlurred &&
        !DswTheme.glass.reduceTransparency &&
        !DswTheme.glass.slimMode
    val rootBlurRadius by animateDpAsState(
        targetValue = if (modalBlurActive) 12.dp else 0.dp,
        animationSpec = tween(durationMillis = 220),
        label = "root-modal-frosted-blur",
    )
    val rootModalScale by animateFloatAsState(
        targetValue = if (modalBlurActive && !DswTheme.glass.reduceMotion) 0.985f else 1f,
        animationSpec = tween(durationMillis = 220),
        label = "root-modal-recede-scale",
    )
    val inAppViewer = remember { io.github.hakunm.deepseekharness.ui.viewer.InAppViewerController() }
    val defaultUriHandler = androidx.compose.ui.platform.LocalUriHandler.current
    val inAppUriHandler = remember(inAppViewer, defaultUriHandler) {
        io.github.hakunm.deepseekharness.ui.viewer.InAppUriHandler(inAppViewer, defaultUriHandler)
    }
    val rootPageBackdrop = rememberLayerBackdrop()
    val appFocusManager = androidx.compose.ui.platform.LocalFocusManager.current
    val appKeyboardController = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    androidx.compose.runtime.CompositionLocalProvider(
        LocalAccountNavigation provides { showAccount = true },
        io.github.hakunm.deepseekharness.ui.viewer.LocalInAppViewer provides inAppViewer,
        androidx.compose.ui.platform.LocalUriHandler provides inAppUriHandler,
    ) {
    Box(
        Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    var downPos = androidx.compose.ui.geometry.Offset.Zero
                    var downConsumed = false
                    while (true) {
                        val event = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Final)
                        val change = event.changes.firstOrNull() ?: continue
                        if (change.pressed && !change.previousPressed) {
                            downPos = change.position
                            downConsumed = event.changes.any { it.isConsumed }
                        } else if (!change.pressed && change.previousPressed) {
                            val moved = (change.position - downPos).getDistance()
                            if (!downConsumed && event.changes.all { !it.isConsumed } && moved < 24f) {
                                appFocusManager.clearFocus()
                                appKeyboardController?.hide()
                            }
                        }
                    }
                }
            },
    ) {
    GlasmioBackdropHost(
        modifier = Modifier.fillMaxSize(),
        sampledContent = { _ ->
            // Avoid double-drawing LiquidGlassAmbientBackdrop when ChatScreen owns its own mood-aware backdrop.
            if (!showingOwnChatScene) {
                io.github.hakunm.deepseekharness.ui.glass.LiquidGlassAmbientBackdrop(Modifier.fillMaxSize())
            } else {
                Box(Modifier.fillMaxSize())
            }
        },
        overlayContent = { _ ->
        androidx.compose.runtime.CompositionLocalProvider(
            LocalBlurBackdrop provides rootPageBackdrop,
        ) {
        val recordRootBackdrop = !showingOwnChatScene || io.github.hakunm.deepseekharness.ui.glass.ModalBackdropBlurHost.isBlurred
        Box(
            Modifier
                .fillMaxSize()
                .then(
                    if (recordRootBackdrop) {
                        Modifier
                            .glassBackdropSource(rootPageBackdrop)
                            .trackBackdropPosition(rootPageBackdrop)
                    } else Modifier,
                )
                .graphicsLayer {
                    scaleX = rootModalScale
                    scaleY = rootModalScale
                }
                .then(
                    if (rootBlurRadius > 0.5.dp) Modifier.blur(rootBlurRadius, BlurredEdgeTreatment.Rectangle)
                    else Modifier,
                ),
        ) {
    when {
        state.restoring -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(strokeWidth = 2.dp)
        }
        showAccount -> AccountScreen(onBack = { showAccount = false })
        showLiveVoice -> io.github.hakunm.deepseekharness.ui.voice.LiveVoiceExperienceScreen(
            local = local,
            onDismiss = { showLiveVoice = false },
            onOpenVoiceSettings = {
                showLiveVoice = false
                settingsNavigation.reset()
                settingsNavigation.open("live_voice")
                showSettings = true
            },
        )
        localConfig -> LocalModeScreen(
            onExit = { local.reload(); localConfig = false },
            onConfigurationChanged = local::reload,
        )
        showConnection -> {
            androidx.activity.compose.BackHandler { showConnection = false }
            Box(Modifier.fillMaxSize()) {
                ConnectScreen(state, viewModel, onBack = { showConnection = false })
                SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(16.dp))
            }
        }
        showFiles -> {
            androidx.activity.compose.BackHandler { showFiles = false }
            LocalFilesScreen(local, onBack = { showFiles = false })
        }
        showLocalAutomation -> {
            androidx.activity.compose.BackHandler { showLocalAutomation = false }
            AutomationTasksScreen(local, onBack = { showLocalAutomation = false }, onOpenChat = { showLocalAutomation = false })
        }
        localPlugins -> CommunityPluginsScreen(onBack = { localPlugins = false })
        showSettings -> Box(Modifier.fillMaxSize().statusBarsPadding()) {
            SettingsScreen(
                state, viewModel, onBack = { showSettings = false },
                connectionMode = connectionMode,
                onLocalConfigurationChanged = local::reload,
                onSwitchToLocal = switchToLocal,
                onSwitchToComputer = connectDesktop,
                navigation = settingsNavigation,
            )
        }
        connectionMode == ConnectionMode.ONLINE -> connectedScreens.SaveableStateProvider("connected") {
            ConnectedApp(state, viewModel, snackbar,
            onOpenLocalConfig = { localConfig = true },
            onConnect = { showConnection = true },
            onSwitchToLocal = switchToLocal,
            onSwitchToComputer = connectDesktop,
            settingsNavigation = settingsNavigation,
            onLocalConfigurationChanged = local::reload)
        }
        else -> Box(Modifier.fillMaxSize()) {
            ChatScreen(
                // A phone result, or an explicit switch back to local API mode, belongs to the
                // local session even while the server connection remains alive. Keep ChatScreen's mode checks local.
                state = if (state.connected) state.copy(connected = false) else state,
                viewModel = viewModel,
                wide = wideLocal,
                onOpenSettings = { settingsNavigation.reset(); showSettings = true },
                onOpenAppearanceSettings = { settingsNavigation.reset(); settingsNavigation.open("appearance"); showSettings = true },
                onOpenMultimodalSettings = { settingsNavigation.reset(); settingsNavigation.open("multimodal"); showSettings = true },
                onOpenFiles = { showFiles = true },
                onOpenPlugins = { localPlugins = true },
                local = local,
                onOpenLocalConfig = { localConfig = true },
                onConnect = connectDesktop,
                onOpenLiveVoice = { showLiveVoice = true },
            )
            SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(16.dp))
        }
    }
    if (state.syncing) androidx.compose.material3.AlertDialog(
        onDismissRequest = {},
        confirmButton = {},
        title = { Text(stringResource(R.string.remote_sync_title)) },
        text = { Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val percent = if (state.syncTotal == 0) 0 else (state.syncCompleted * 100) / state.syncTotal
            Text(stringResource(R.string.remote_sync_progress, state.syncCompleted, state.syncTotal, percent))
            androidx.compose.material3.LinearProgressIndicator(
                progress = { if (state.syncTotal == 0) 0f else state.syncCompleted.toFloat() / state.syncTotal },
                modifier = Modifier.fillMaxWidth(),
            )
        } },
    )
    }
        }
        },
    )
    io.github.hakunm.deepseekharness.ui.viewer.DshInAppFileViewerHost(inAppViewer)
    io.github.hakunm.deepseekharness.ui.update.DshUpdateLaunchHost()
    }
    }
}

private const val KEY_PREFER_LOCAL = "prefer_local"
private const val KEY_NOTIFICATION_ASKED = "notification_permission_asked"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ConnectedApp(
    state: HarnessState,
    viewModel: HarnessViewModel,
    snackbar: SnackbarHostState,
    onOpenLocalConfig: () -> Unit,
    onConnect: () -> Unit,
    onSwitchToLocal: () -> Unit,
    onSwitchToComputer: () -> Unit,
    settingsNavigation: SettingsNavigation,
    onLocalConfigurationChanged: () -> Unit,
) {
    val scopes = state.device?.scopes.orEmpty()
    var section by androidx.compose.runtime.saveable.rememberSaveable(scopes) {
        mutableStateOf(
            when {
                state.rootSetupRequired -> MainSection.Settings
                "chat.read" in scopes -> MainSection.Chat
                "files.read" in scopes -> MainSection.Files
                else -> MainSection.Settings
            },
        )
    }
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 840.dp
        val content: @Composable () -> Unit = {
            Scaffold(
                containerColor = if (DswTheme.glass.isLiquidGlassActive) androidx.compose.ui.graphics.Color.Transparent else DswTheme.colors.bgBase,
                snackbarHost = { SnackbarHost(snackbar) },
                topBar = {
                    if (!wide && section == MainSection.Files) {
                        TopAppBar(
                            navigationIcon = {
                                IconButton(onClick = { scope.launch { drawerState.open() } }) {
                                    Icon(Icons.Outlined.Menu, stringResource(R.string.navigation))
                                }
                            },
                            title = {
                                Column {
                                    Text(
                                        stringResource(R.string.app_name),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        style = MaterialTheme.typography.titleMedium,
                                    )
                                    Text(
                                        stringResource(section.label),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        style = MaterialTheme.typography.labelSmall,
                                    )
                                }
                            },
                            actions = {
                                if (state.busy) {
                                    CircularProgressIndicator(Modifier.padding(14.dp).size(20.dp), strokeWidth = 2.dp)
                                } else {
                                    IconButton(onClick = viewModel::refreshDashboard) {
                                        Icon(Icons.Outlined.Refresh, stringResource(R.string.refresh))
                                    }
                                }
                            },
                            colors = TopAppBarDefaults.topAppBarColors(
                                containerColor = if (DswTheme.glass.isLiquidGlassActive) androidx.compose.ui.graphics.Color.Transparent else MaterialTheme.colorScheme.background,
                                scrolledContainerColor = if (DswTheme.glass.isLiquidGlassActive) DswTheme.colors.bgLayer1 else MaterialTheme.colorScheme.surfaceContainerLow,
                            ),
                        )
                    }
                },
            ) { padding ->
                Row(
                    Modifier
                        .fillMaxSize()
                        .padding(padding)
                        .consumeWindowInsets(padding),
                ) {
                    AnimatedVisibility(
                        visible = wide && section != MainSection.Chat,
                        enter = fadeIn() + slideInHorizontally { -it / 3 },
                        exit = fadeOut() + slideOutHorizontally { -it / 3 },
                    ) {
                        androidx.compose.runtime.CompositionLocalProvider(LocalSessionDrawerSelected provides { section = MainSection.Chat }) {
                        SessionPane(state, viewModel,
                            onCreate = { viewModel.selectSession(null); section = MainSection.Chat },
                            onManageWorkspaces = { section = MainSection.Chat },
                            modifier = Modifier.width(288.dp).fillMaxHeight(),
                            onOpenSettings = { settingsNavigation.reset(); section = MainSection.Settings },
                            onOpenFiles = { section = MainSection.Files },
                            onOpenPlugins = { section = MainSection.Plugins },
                            onOpenAutomation = { section = MainSection.Automations },
                            onConnect = onConnect, onSwitchToLocal = onSwitchToLocal,
                        )
                        }
                    }
                    if (wide && section != MainSection.Chat) {
                        VerticalDivider(Modifier.fillMaxHeight(), color = MaterialTheme.colorScheme.outlineVariant)
                    }
                    AnimatedContent(
                        targetState = section,
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                        transitionSpec = {
                            (fadeIn() + slideInHorizontally { it / 14 }) togetherWith
                                (fadeOut() + slideOutHorizontally { -it / 14 })
                        },
                        label = "main-section",
                    ) { target ->
                        when (target) {
                            MainSection.Chat -> ChatScreen(
                                state = state,
                                viewModel = viewModel,
                                wide = wide,
                                onOpenSettings = { settingsNavigation.reset(); section = MainSection.Settings },
                                onOpenAppearanceSettings = { settingsNavigation.reset(); settingsNavigation.open("appearance"); section = MainSection.Settings },
                                onOpenFiles = { section = MainSection.Files },
                                onOpenPlugins = { section = MainSection.Plugins },
                                onOpenLocalConfig = onOpenLocalConfig,
                                onConnect = onConnect,
                                onSwitchToLocal = onSwitchToLocal,
                            )
                            MainSection.Files -> FilesScreen(state, viewModel, wide)
                            MainSection.Settings -> SettingsScreen(state, viewModel,
                                onBack = { section = MainSection.Chat },
                                connectionMode = ConnectionMode.ONLINE,
                                onSwitchToLocal = onSwitchToLocal,
                                onSwitchToComputer = onSwitchToComputer,
                                onLocalConfigurationChanged = onLocalConfigurationChanged,
                                navigation = settingsNavigation)
                            MainSection.Plugins -> CommunityPluginsScreen(onBack = { section = MainSection.Chat }, onOpenDesktop = { section = MainSection.DesktopPlugins })
                            MainSection.DesktopPlugins, MainSection.Automations -> DesktopFeaturesScreen(viewModel,
                                if (target == MainSection.DesktopPlugins) "plugins" else "automations",
                                onBack = { section = MainSection.Chat }, onMenu = { scope.launch { drawerState.open() } },
                                onOpenSession = { viewModel.selectSession(it); section = MainSection.Chat })
                        }
                    }
                }
            }
        }

        if (wide || section == MainSection.Chat) {
            content()
        } else {
            Box(Modifier.fillMaxSize()) {
                content()
                if (drawerState.isOpen) SidebarDrawer(
                    state, viewModel,
                    onCreate = { viewModel.selectSession(null); section = MainSection.Chat; scope.launch { drawerState.close() } },
                    onManageWorkspaces = { section = MainSection.Chat; scope.launch { drawerState.close() } },
                    onOpenSettings = { settingsNavigation.reset(); section = MainSection.Settings; scope.launch { drawerState.close() } },
                    onOpenFiles = { section = MainSection.Files; scope.launch { drawerState.close() } },
                    onOpenPlugins = { section = MainSection.Plugins; scope.launch { drawerState.close() } },
                    onOpenAutomation = { section = MainSection.Automations; scope.launch { drawerState.close() } },
                    onConnect = onConnect, onSwitchToLocal = onSwitchToLocal,
                    onClose = { scope.launch { drawerState.close() } },
                    onSessionSelected = { section = MainSection.Chat; scope.launch { drawerState.close() } },
                )
                androidx.activity.compose.BackHandler(drawerState.isOpen) { scope.launch { drawerState.close() } }
            }
        }
    }
}

@Composable
private fun localError(value: String): String = when {
    value == "FILE_TOO_LARGE" -> stringResource(R.string.file_too_large)
    value == "BINARY_FILE" -> stringResource(R.string.binary_file)
    value.startsWith("ETAG_MISMATCH") || value.startsWith("HTTP 412") -> stringResource(R.string.etag_conflict)
    value.startsWith("RATE_LIMITED") -> stringResource(R.string.rate_limited)
    value.startsWith("AGENT_PRESET_LOCKED") || value.startsWith("DSH_AGENT_PRESET_LOCKED") ->
        stringResource(R.string.agent_preset_locked)
    else -> value
}
