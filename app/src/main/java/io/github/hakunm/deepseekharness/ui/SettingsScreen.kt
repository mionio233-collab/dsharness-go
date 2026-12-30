package io.github.hakunm.deepseekharness.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.DeleteForever
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Email
import androidx.compose.material.icons.outlined.ModelTraining
import androidx.compose.material3.Button
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.hakunm.deepseekharness.AppLocale
import io.github.hakunm.deepseekharness.HarnessState
import io.github.hakunm.deepseekharness.HarnessViewModel
import io.github.hakunm.deepseekharness.BuildConfig
import io.github.hakunm.deepseekharness.R
import io.github.hakunm.deepseekharness.data.CustomProviderCreate
import io.github.hakunm.deepseekharness.data.ProviderModel
import io.github.hakunm.deepseekharness.data.ProviderPatch
import io.github.hakunm.deepseekharness.data.ProviderView
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    state: HarnessState,
    viewModel: HarnessViewModel,
    onBack: (() -> Unit)? = null,
    connectionMode: io.github.hakunm.deepseekharness.ConnectionMode,
    onLocalConfigurationChanged: () -> Unit = {},
    onSwitchToLocal: (() -> Unit)? = null,
    onSwitchToComputer: (() -> Unit)? = null,
    navigation: SettingsNavigation = rememberSettingsNavigation(),
) {
    val context = LocalContext.current
    val local = remember { LocalModeController.get(context) }
    var editedProvider by remember { mutableStateOf<ProviderView?>(null) }
    var creatingProvider by remember { mutableStateOf(false) }
    val section = navigation.current
    var localModelKind by rememberSaveable { mutableStateOf(io.github.hakunm.deepseekharness.local.LocalModelKind.Language) }
    var activateOfflineAfterSelection by rememberSaveable { mutableStateOf(false) }
    var confirmDisconnect by remember { mutableStateOf(false) }
    var runtimeNotice by remember { mutableStateOf<Int?>(null) }
    fun open(page: String) { runtimeNotice = null; navigation.open(page) }
    fun back() {
        if (section == "local_llm") activateOfflineAfterSelection = false
        if (!navigation.back()) onBack?.invoke()
    }
    androidx.activity.compose.BackHandler(enabled = section != "home" || onBack != null) { back() }
    fun connected() {
        if (navigation.current == "computers" || navigation.current == "pairing") {
            open("connection")
            onSwitchToComputer?.invoke()
        }
    }
    if (section == "computers") {
        SettingsComputersScreen(state.busy, state.error, onBack = { back() },
            connectedComputerId = state.connectedComputerId,
            eventsConnected = state.eventsConnected,
            onReconnect = if (state.connected) viewModel::reconnectDesktop else null,
            onConnectComputer = { viewModel.connectAccountComputer(it, ::connected) })
        return
    }
    if (section == "pairing") {
        ConnectScreen(state, viewModel, onBack = { back() }, entry = ConnectionEntry.LanPairing, onConnected = ::connected)
        return
    }
    val scroll = rememberScrollState()
    LaunchedEffect(section) { scroll.scrollTo(0) }
    val scopes = state.device?.scopes.orEmpty()
    val showRootSetup = state.rootSetupRequired && section == "connection"
    val isLight = io.github.hakunm.deepseekharness.ui.theme.DswTheme.colors.isLight
    Column(
        modifier = Modifier
            .fillMaxSize()
            .testTag("settings-page-$section"),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .widthIn(max = 720.dp)
                .padding(horizontal = 18.dp)
                .padding(top = 14.dp, bottom = 10.dp),
        ) {
            if (onBack != null || section != "home") {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    io.github.hakunm.deepseekharness.ui.glass.DswGlassButton(
                        onClick = { back() },
                        modifier = Modifier.size(40.dp),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp),
                    ) {
                        io.github.neoruaa.glasmio.icons.SfIcon(
                            systemName = "chevron.left",
                            contentDescription = stringResource(R.string.back),
                            size = 17.dp,
                            tint = io.github.hakunm.deepseekharness.ui.theme.DswTheme.colors.labelPrimary,
                        )
                    }
                    Text(
                        settingsPageTitle(section),
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
                        color = io.github.hakunm.deepseekharness.ui.theme.DswTheme.colors.labelPrimary,
                    )
                }
            } else {
                Text(
                    stringResource(R.string.settings),
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
                )
            }
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(scroll)
                .padding(horizontal = 18.dp, vertical = 6.dp)
                .navigationBarsPadding(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
        Column(Modifier.fillMaxWidth().widthIn(max = 720.dp)) {
            if (section == "home") {
                SettingsOverview(state, connectionMode, onNavigate = {
                    if (it == "local_llm") localModelKind = io.github.hakunm.deepseekharness.local.LocalModelKind.Language
                    open(it)
                }, onDisconnectRequested = { confirmDisconnect = true })
            }
            if (section == "connection") {
                SettingsConnectionSection(state, connectionMode,
                    onUsePhoneApi = {
                        if (local.busy) runtimeNotice = R.string.settings_runtime_busy
                        else if (local.selectableModels().isEmpty()) {
                            open("local_api"); runtimeNotice = R.string.settings_api_setup_required
                        } else {
                            local.selectLocalModel(null)
                            onSwitchToLocal?.invoke()
                        }
                    },
                    onUseOfflineModel = {
                        if (local.busy) runtimeNotice = R.string.settings_runtime_busy
                        else if (local.localModel != null) onSwitchToLocal?.invoke()
                        else {
                            localModelKind = io.github.hakunm.deepseekharness.local.LocalModelKind.Language
                            activateOfflineAfterSelection = true
                            open("local_llm")
                            runtimeNotice = R.string.settings_offline_setup_required
                        }
                    },
                    onUseComputer = {
                        if (state.connected) onSwitchToComputer?.invoke() else open("computers")
                    },
                    onDisconnectRequested = { confirmDisconnect = true },
                    onOpenComputers = { open("computers") },
                    onOpenPairing = { open("pairing") },
                    onOpenProviders = { open("models") },
                    onOpenLocalApi = { open("local_api") },
                    onOpenLocalModels = {
                        localModelKind = io.github.hakunm.deepseekharness.local.LocalModelKind.Language
                        open("local_llm")
                    })
            }
            runtimeNotice?.let { SettingsScopeNote(stringResource(it)) }
            if (showRootSetup) {
                Surface(
                    modifier = Modifier.fillMaxWidth().padding(bottom = 18.dp),
                    shape = MaterialTheme.shapes.large,
                    color = io.github.hakunm.deepseekharness.ui.theme.DswTheme.colors.accentSoft,
                    border = BorderStroke(1.dp, io.github.hakunm.deepseekharness.ui.theme.DswTheme.colors.borderL2),
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(stringResource(R.string.root_access_title), style = MaterialTheme.typography.titleMedium)
                        Text(stringResource(R.string.root_access_description), style = MaterialTheme.typography.bodyMedium)
                        Text(stringResource(R.string.root_access_steps), style = MaterialTheme.typography.bodySmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = viewModel::refreshDashboard, enabled = !state.busy) {
                                Text(stringResource(R.string.root_access_retry))
                            }
                            TextButton(onClick = viewModel::disconnect) {
                                Text(stringResource(R.string.root_access_pair_again))
                            }
                        }
                    }
                }
            }
            if (section == "local_api") {
                SettingsScopeNote(stringResource(R.string.settings_scope_phone))
                LocalModeScreen(onExit = {}, onConfigurationChanged = onLocalConfigurationChanged, embedded = true)
            }

            if (section == "models") {
                SettingsScopeNote(stringResource(R.string.settings_scope_remote))
                if (!state.connected) {
                    Text(stringResource(R.string.settings_remote_disconnected), style = MaterialTheme.typography.bodyMedium)
                    Button(onClick = { open("computers") }) { Text(stringResource(R.string.settings_computers)) }
                    TextButton(onClick = { open("pairing") }) { Text(stringResource(R.string.settings_pairing)) }
                }
                if (state.connected) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.large,
                    color = io.github.hakunm.deepseekharness.ui.theme.DswTheme.colors.bgLayer1,
                    border = BorderStroke(1.dp, io.github.hakunm.deepseekharness.ui.theme.DswTheme.colors.borderL2),
                ) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp)) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            SettingsHeading(stringResource(R.string.model_providers), Modifier.weight(1f))
                            if (state.providerSettings?.customProvider?.available == true) {
                                TextButton(
                                    onClick = { creatingProvider = true },
                                    enabled = "settings.write" in scopes && state.providerSettings.writable,
                                ) {
                                    Icon(Icons.Outlined.Add, null)
                                    Text(stringResource(R.string.add_custom_provider), Modifier.padding(start = 5.dp))
                                }
                            }
                        }
                        if ("settings.read" !in scopes) {
                            WarningBanner(stringResource(R.string.settings_permission_required), Modifier.padding(bottom = 22.dp))
                        } else if (state.providerSettings == null) {
                            Row(
                                Modifier.fillMaxWidth().height(92.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically,
                            ) { CircularProgressIndicator(strokeWidth = 2.dp) }
                        } else {
                            val configuredProviders = state.providerSettings.providers.filter {
                                it.removable || it.credential.configured || (it.configured && it.active)
                            }
                            configuredProviders.forEachIndexed { index, provider ->
                                ProviderRow(
                                    provider = provider,
                                    canEdit = "settings.write" in scopes && state.providerSettings.writable && provider.configurable,
                                    onClick = {
                                        viewModel.clearDiscoveredModels()
                                        editedProvider = provider
                                    },
                                )
                                if (index != configuredProviders.lastIndex) {
                                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                                }
                            }
                            Text(
                                stringResource(R.string.provider_secret_note),
                                modifier = Modifier.padding(top = 10.dp, bottom = 16.dp),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
            }
            }

            if (section == "local_llm") {
                val localContext = androidx.compose.ui.platform.LocalContext.current
                val localController = remember { LocalModeController.get(localContext) }
                LocalModelScreen(
                    initialKind = localModelKind,
                    onKindChanged = { localModelKind = it },
                    onOpenDownloads = { open("downloads") },
                    onOpenStorage = { open("model_storage") },
                    selectedId = localController.localModel?.id,
                    onSelect = { selected ->
                        if (localController.busy) runtimeNotice = R.string.settings_runtime_busy
                        else {
                            localController.selectLocalModel(selected)
                            onLocalConfigurationChanged()
                            if (activateOfflineAfterSelection && selected != null) {
                                activateOfflineAfterSelection = false
                                navigation.back()
                                onSwitchToLocal?.invoke()
                            }
                        }
                    },
                )
            }
            if (section == "downloads" || section == "model_storage") {
                SettingsModelManagement(storage = section == "model_storage", onOpenCatalog = {
                    localModelKind = it
                    // Return to the existing catalog when opened from there, instead of duplicating it.
                    navigation.back()
                })
            }
            if (section == "multimodal") {
                MultimodalOverview(onNavigate = ::open)
            }
            if (section == "live_voice") {
                io.github.hakunm.deepseekharness.ui.voice.LiveVoiceSettingsSection()
            }
            if (section in listOf("media_image", "media_music", "media_video")) {
                MultimodalSettingsSection(onOpenLocalModels = {
                    localModelKind = io.github.hakunm.deepseekharness.local.LocalModelKind.Image
                    open("local_llm")
                },
                    onConfigurationChanged = onLocalConfigurationChanged,
                    capability = when (section) {
                        "media_image" -> MediaCapability.Image
                        "media_music" -> MediaCapability.Music
                        else -> MediaCapability.Video
                    })
            }

            if (section == "phone") {
                val ctx = LocalContext.current
                val phoneOverlayPrefs = remember(ctx) { io.github.hakunm.deepseekharness.agent.PhoneOverlaySettings(ctx) }
                var showDisclosure by remember { mutableStateOf(false) }
                val phoneCardBg = if (isLight) androidx.compose.ui.graphics.Color.White.copy(alpha = 0.78f)
                else androidx.compose.ui.graphics.Color.White.copy(alpha = 0.065f)
                val phoneCardBorder = if (isLight) androidx.compose.ui.graphics.Color(0xFF0F172A).copy(alpha = 0.07f)
                else androidx.compose.ui.graphics.Color.White.copy(alpha = 0.10f)
                val phoneCardShape = androidx.compose.foundation.shape.RoundedCornerShape(20.dp)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 12.dp)
                        .clip(phoneCardShape)
                        .background(phoneCardBg)
                        .border(0.75.dp, phoneCardBorder, phoneCardShape)
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).padding(end = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                stringResource(R.string.task_phone_consent),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
                                color = io.github.hakunm.deepseekharness.ui.theme.DswTheme.colors.labelPrimary,
                            )
                            Text(
                                stringResource(local.taskModeIssue(io.github.hakunm.deepseekharness.local.LocalTaskMode.Phone) ?: R.string.task_phone_ready),
                                style = MaterialTheme.typography.bodySmall,
                                color = io.github.hakunm.deepseekharness.ui.theme.DswTheme.colors.labelSecondary,
                            )
                        }
                        io.github.hakunm.deepseekharness.ui.glass.DshSwitch(
                            checked = local.phoneAgentEnabled,
                            onCheckedChange = { enable ->
                                if (enable && !phoneOverlayPrefs.disclosureAccepted) {
                                    showDisclosure = true
                                } else {
                                    local.enablePhoneAgent(enable)
                                }
                            },
                            enabled = !local.busy || local.phoneAgentEnabled,
                        )
                    }
                }
                if (showDisclosure) {
                    PhoneControlDisclosureSheet(
                        onAgree = {
                            phoneOverlayPrefs.markDisclosureAccepted(true)
                            showDisclosure = false
                            local.enablePhoneAgent(true)
                        },
                        onDismiss = { showDisclosure = false },
                    )
                }
                PhoneControlSection(Modifier.padding(bottom = 28.dp),
                    onServiceStatusChanged = local::refreshPhoneStatus, visualAllowed = local.visualAllowed)
            }


            if (section == "appearance") {
                SettingsAppearanceSection()
            }

            if (section == "general") {
                val context = LocalContext.current
                val selectedLang = AppLocale.currentLanguage(context)
                val resolvedLang = AppLocale.resolvedLanguage(context)
                val themeColors = io.github.hakunm.deepseekharness.ui.theme.DswTheme.colors
                io.github.hakunm.deepseekharness.ui.glass.DswGlassSurface(
                    modifier = Modifier.fillMaxWidth().padding(bottom = 24.dp),
                    tier = io.github.hakunm.deepseekharness.shared.design.GlassTier.CARD,
                    cornerRadius = 20.dp,
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(bottom = 4.dp),
                        ) {
                            Icon(
                                Icons.Outlined.Language,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                                tint = themeColors.accent,
                            )
                            Text(
                                stringResource(R.string.language),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
                                color = themeColors.labelPrimary,
                            )
                        }
                        AppLocale.SupportedLanguage.entries.forEach { lang ->
                            val isSelected = lang == selectedLang
                            val title = if (lang == AppLocale.SupportedLanguage.SYSTEM) {
                                stringResource(R.string.language_system)
                            } else {
                                lang.nativeName
                            }
                            val subtitle = if (lang == AppLocale.SupportedLanguage.SYSTEM) {
                                resolvedLang.nativeName
                            } else {
                                lang.tag
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(androidx.compose.foundation.shape.RoundedCornerShape(14.dp))
                                    .background(
                                        if (isSelected) themeColors.accent.copy(alpha = 0.14f)
                                        else themeColors.labelPrimary.copy(alpha = 0.03f),
                                    )
                                    .border(
                                        width = if (isSelected) 1.dp else 0.5.dp,
                                        color = if (isSelected) themeColors.accent.copy(alpha = 0.5f)
                                        else themeColors.labelPrimary.copy(alpha = 0.1f),
                                        shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp),
                                    )
                                    .clickable { AppLocale.set(context, lang.tag) }
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = title,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = if (isSelected) androidx.compose.ui.text.font.FontWeight.SemiBold else androidx.compose.ui.text.font.FontWeight.Medium,
                                        color = if (isSelected) themeColors.accent else themeColors.labelPrimary,
                                    )
                                    Text(
                                        text = subtitle,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = themeColors.labelSecondary,
                                    )
                                }
                                if (isSelected) {
                                    Icon(
                                        Icons.Outlined.CheckCircle,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                        tint = themeColors.accent,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (section == "about") {
                io.github.hakunm.deepseekharness.ui.update.DshAboutSettingsPage()
            }
            Spacer(Modifier.height(24.dp))
        }
        }
    }
    editedProvider?.let { provider ->
        ProviderEditor(state, viewModel, provider) { editedProvider = null }
    }
    if (creatingProvider) {
        CustomProviderEditor(state, viewModel) { creatingProvider = false }
    }
    if (confirmDisconnect) {
        AlertDialog(onDismissRequest = { confirmDisconnect = false },
            title = { Text(stringResource(R.string.settings_forget_connection)) },
            text = { Text(stringResource(R.string.settings_forget_connection_hint)) },
            confirmButton = { TextButton(onClick = { confirmDisconnect = false; viewModel.disconnect() }) {
                Text(stringResource(R.string.settings_forget_connection), color = MaterialTheme.colorScheme.error)
            } }, dismissButton = { TextButton(onClick = { confirmDisconnect = false }) { Text(stringResource(R.string.cancel)) } })
    }
}

@Composable
internal fun SettingsHeading(title: String, modifier: Modifier = Modifier) {
    Text(
        title,
        modifier = modifier.fillMaxWidth().padding(bottom = 8.dp),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.labelLarge,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CustomProviderEditor(
    state: HarnessState,
    viewModel: HarnessViewModel,
    onClose: () -> Unit,
) {
    val capability = state.providerSettings?.customProvider ?: return
    var id by remember { mutableStateOf("") }
    var displayName by remember { mutableStateOf("") }
    var baseUrl by remember { mutableStateOf("") }
    var protocol by remember(capability.protocols) { mutableStateOf(capability.protocols.firstOrNull().orEmpty()) }
    var apiKey by remember { mutableStateOf("") }
    var modelIds by remember { mutableStateOf("") }
    var protocolMenu by remember { mutableStateOf(false) }
    val models = parseModelIds(modelIds)
    val routeValid = id.matches(Regex("^[a-z][a-z0-9]*(?:-[a-z0-9]+)*$"))
    val ready = routeValid && baseUrl.isNotBlank() && protocol.isNotBlank() && models.isNotEmpty()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            Modifier.fillMaxWidth().fillMaxHeight(0.92f).verticalScroll(rememberScrollState())
                .imePadding().padding(horizontal = 22.dp).padding(bottom = 30.dp),
            verticalArrangement = Arrangement.spacedBy(13.dp),
        ) {
            Text(stringResource(R.string.add_custom_provider), style = MaterialTheme.typography.headlineSmall)
            Text(
                stringResource(R.string.custom_provider_subtitle),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
            )
            OutlinedTextField(
                value = id,
                onValueChange = { id = it.trim().lowercase() },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.provider_id)) },
                supportingText = { Text(stringResource(R.string.provider_id_hint)) },
                isError = id.isNotEmpty() && !routeValid,
                singleLine = true,
            )
            OutlinedTextField(
                value = displayName,
                onValueChange = { displayName = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.provider_display_name)) },
                singleLine = true,
            )
            OutlinedTextField(
                value = baseUrl,
                onValueChange = { baseUrl = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.base_url)) },
                leadingIcon = { Icon(Icons.Outlined.Link, null) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                singleLine = true,
            )
            Box(Modifier.fillMaxWidth()) {
                OutlinedButton(
                    onClick = { protocolMenu = true },
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.medium,
                ) {
                    Text(
                        protocol.ifBlank { stringResource(R.string.provider_protocol) },
                        modifier = Modifier.weight(1f),
                    )
                    Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null)
                }
                DropdownMenu(expanded = protocolMenu, onDismissRequest = { protocolMenu = false }) {
                    capability.protocols.forEach { choice ->
                        DropdownMenuItem(
                            text = { Text(choice) },
                            onClick = { protocol = choice; protocolMenu = false },
                        )
                    }
                }
            }
            OutlinedTextField(
                value = apiKey,
                onValueChange = { apiKey = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.api_key_optional)) },
                leadingIcon = { Icon(Icons.Outlined.Key, null) },
                visualTransformation = PasswordVisualTransformation(),
                singleLine = true,
            )
            OutlinedTextField(
                value = modelIds,
                onValueChange = { modelIds = it },
                modifier = Modifier.fillMaxWidth().height(150.dp),
                label = { Text(stringResource(R.string.model_ids)) },
                supportingText = { Text(stringResource(R.string.model_ids_required_hint)) },
            )
            Button(
                onClick = {
                    viewModel.createCustomProvider(
                        CustomProviderCreate(
                            id = id,
                            displayName = displayName.trim().takeIf(String::isNotEmpty),
                            baseURL = baseUrl.trim(),
                            api = protocol,
                            apiKey = apiKey.trim().takeIf(String::isNotEmpty),
                            models = models,
                            expectedRevision = capability.revision,
                        ),
                    )
                    onClose()
                },
                enabled = ready && !state.busy,
                modifier = Modifier.fillMaxWidth().height(52.dp),
                shape = CircleShape,
            ) { Text(stringResource(R.string.create_provider)) }
        }
    }
}

@Composable
private fun ProviderRow(provider: ProviderView, canEdit: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = canEdit, onClick = onClick)
            .padding(horizontal = 2.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BrandLogo(BrandResolver.provider(provider.id, provider.displayName, provider.config.baseURL.orEmpty()))
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(provider.displayName, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                if (provider.active) {
                    Text(
                        stringResource(R.string.active),
                        modifier = Modifier.padding(start = 8.dp),
                        color = MaterialTheme.colorScheme.secondary,
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
            Text(
                if (provider.credential.configured) stringResource(R.string.credential_configured)
                else stringResource(R.string.credential_missing),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        if (provider.credential.configured) {
            Icon(Icons.Outlined.CheckCircle, null, tint = MaterialTheme.colorScheme.secondary)
        }
        if (canEdit) {
            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProviderEditor(
    state: HarnessState,
    viewModel: HarnessViewModel,
    provider: ProviderView,
    onClose: () -> Unit,
) {
    var displayName by remember(provider.id) { mutableStateOf(provider.config.displayName ?: provider.displayName) }
    var baseUrl by remember(provider.id) { mutableStateOf(provider.config.baseURL.orEmpty()) }
    var protocol by remember(provider.id) { mutableStateOf(provider.config.api.orEmpty()) }
    var apiKey by remember(provider.id) { mutableStateOf("") }
    var modelIds by remember(provider.id) { mutableStateOf(provider.config.models.joinToString("\n") { it.id }) }
    val discovered = state.discoveredModels
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.9f)
                .verticalScroll(rememberScrollState())
                .imePadding()
                .padding(horizontal = 22.dp)
                .padding(bottom = 30.dp),
            verticalArrangement = Arrangement.spacedBy(13.dp),
        ) {
            Text(provider.displayName, style = MaterialTheme.typography.headlineSmall)
            Text(
                provider.id,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
            )
            Text(
                if (provider.credential.configured) {
                    stringResource(R.string.credential_reference, provider.credential.ref)
                } else {
                    stringResource(R.string.credential_missing)
                },
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
            )
            OutlinedTextField(
                value = displayName,
                onValueChange = { displayName = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.provider_display_name)) },
                singleLine = true,
            )
            OutlinedTextField(
                value = baseUrl,
                onValueChange = { baseUrl = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.base_url)) },
                placeholder = { Text(stringResource(R.string.server_default)) },
                leadingIcon = { Icon(Icons.Outlined.Link, null) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                singleLine = true,
            )
            OutlinedTextField(
                value = protocol,
                onValueChange = { protocol = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.provider_protocol)) },
                placeholder = { Text(stringResource(R.string.server_default)) },
                singleLine = true,
            )
            OutlinedTextField(
                value = apiKey,
                onValueChange = { apiKey = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.api_key)) },
                placeholder = {
                    Text(
                        if (provider.credential.configured) stringResource(R.string.keep_existing_secret)
                        else stringResource(R.string.enter_api_key),
                    )
                },
                leadingIcon = { Icon(Icons.Outlined.Key, null) },
                visualTransformation = PasswordVisualTransformation(),
                singleLine = true,
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                OutlinedButton(
                    onClick = { viewModel.discoverModels(provider.id, baseUrl, protocol, apiKey) },
                    enabled = !state.busy,
                    shape = CircleShape,
                ) {
                    if (state.busy) CircularProgressIndicator(Modifier.padding(end = 8.dp).height(18.dp), strokeWidth = 2.dp)
                    Icon(Icons.Outlined.ModelTraining, null)
                    Text(stringResource(R.string.discover_models), Modifier.padding(start = 7.dp))
                }
            }
            if (discovered.isNotEmpty()) {
                Text(
                    stringResource(R.string.discovered_models, discovered.size),
                    color = MaterialTheme.colorScheme.secondary,
                    style = MaterialTheme.typography.labelLarge,
                )
                TextButton(onClick = { modelIds = discovered.joinToString("\n") { it.id } }) {
                    Text(stringResource(R.string.use_discovered_models))
                }
            }
            OutlinedTextField(
                value = modelIds,
                onValueChange = { modelIds = it },
                modifier = Modifier.fillMaxWidth().height(150.dp),
                label = { Text(stringResource(R.string.model_ids)) },
                supportingText = {
                    Text(
                        stringResource(
                            if (provider.config.modelsInherited) R.string.inherited_model_ids_hint
                            else R.string.model_ids_hint,
                        ),
                    )
                },
            )
            Button(
                onClick = {
                    viewModel.updateProvider(
                        provider.id,
                        ProviderPatch(
                            displayName = displayName.trim(),
                            baseURL = baseUrl.trim(),
                            api = protocol.trim(),
                            apiKey = apiKey.takeIf { it.isNotBlank() },
                            models = parseModelIds(modelIds).takeUnless { models ->
                                provider.config.modelsInherited &&
                                    models.map { it.id } == provider.config.models.map { it.id }
                            },
                        ),
                    )
                    onClose()
                },
                enabled = !state.busy,
                modifier = Modifier.fillMaxWidth().height(52.dp),
                shape = CircleShape,
            ) { Text(stringResource(R.string.save_provider)) }
        }
    }
}

private fun parseModelIds(value: String): List<ProviderModel> = value
    .split('\n', ',')
    .map(String::trim)
    .filter(String::isNotEmpty)
    .distinct()
    .map(::ProviderModel)
