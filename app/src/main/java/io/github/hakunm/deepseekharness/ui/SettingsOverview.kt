package io.github.hakunm.deepseekharness.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.hakunm.deepseekharness.ConnectionMode
import io.github.hakunm.deepseekharness.HarnessState
import io.github.hakunm.deepseekharness.R
import io.github.hakunm.deepseekharness.local.LocalProviderStore
import io.github.hakunm.deepseekharness.local.MultimodalSettings
import io.github.hakunm.deepseekharness.local.LocalModelStore
import io.github.hakunm.deepseekharness.local.LocalProtocol
import io.github.hakunm.deepseekharness.data.AccountStore
import io.github.hakunm.deepseekharness.data.SecureConnectionStore
import io.github.hakunm.deepseekharness.agent.PhoneControlService
import io.github.hakunm.deepseekharness.agent.PhoneOverlaySettings
import androidx.compose.ui.platform.testTag
import io.github.hakunm.deepseekharness.ui.theme.DswTheme
import io.github.neoruaa.glasmio.ui.GlasmioCardTitle
import io.github.neoruaa.glasmio.ui.GlasmioGroupedList
import io.github.neoruaa.glasmio.ui.GlasmioListRow

@Composable
internal fun settingsPageTitle(page: String): String = stringResource(when (page) {
    "connection" -> R.string.settings_current_connection
    "computers" -> R.string.settings_computers
    "pairing" -> R.string.settings_pairing
    "media_image" -> R.string.mm_image
    "media_music" -> R.string.mm_music
    "media_video" -> R.string.mm_video
    "live_voice" -> R.string.live_voice_settings_title
    "local_api" -> R.string.settings_phone_api
    "models" -> R.string.settings_remote_providers
    "local_llm" -> R.string.settings_local_models
    "downloads" -> R.string.settings_downloads
    "model_storage" -> R.string.settings_model_storage
    "multimodal" -> R.string.mm_section
    "phone" -> R.string.phone_control_title
    "appearance" -> R.string.settings_appearance
    "general" -> R.string.settings_section_general
    "about" -> R.string.about
    else -> R.string.settings
})

@Composable
internal fun SettingsScopeNote(text: String) {
    Text(text, Modifier.padding(bottom = 16.dp), style = MaterialTheme.typography.bodySmall,
        color = DswTheme.colors.labelSecondary)
}

@Composable
internal fun SettingsGroup(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().padding(bottom = 22.dp)) {
        if (DswTheme.glass.isLiquidGlassActive) {
            GlasmioCardTitle(title = title)
            GlasmioGroupedList(modifier = Modifier.fillMaxWidth()) {
                content()
            }
        } else {
            Text(title, Modifier.padding(bottom = 12.dp), color = DswTheme.colors.labelSecondary,
                style = MaterialTheme.typography.titleMedium.copy(fontSize = 16.sp, lineHeight = 24.sp))
            Surface(shape = RoundedCornerShape(16.dp), color = DswTheme.colors.bgLayer1,
                border = BorderStroke(1.dp, DswTheme.colors.borderL2)) {
                Column(Modifier.fillMaxWidth(), content = content)
            }
        }
    }
}

private fun settingsIconTintFor(systemName: String, fallback: androidx.compose.ui.graphics.Color): androidx.compose.ui.graphics.Color = when (systemName) {
    "desktopcomputer" -> androidx.compose.ui.graphics.Color(0xFF10B981)
    "qrcode.viewfinder" -> androidx.compose.ui.graphics.Color(0xFF0EA5E9)
    "link" -> androidx.compose.ui.graphics.Color(0xFF3B82F6)
    "server.rack" -> androidx.compose.ui.graphics.Color(0xFF6366F1)
    "key" -> androidx.compose.ui.graphics.Color(0xFFF59E0B)
    "internaldrive" -> androidx.compose.ui.graphics.Color(0xFF14B8A6)
    "photo.on.rectangle" -> androidx.compose.ui.graphics.Color(0xFFEC4899)
    "waveform" -> androidx.compose.ui.graphics.Color(0xFF8B5CF6)
    "hand.tap" -> androidx.compose.ui.graphics.Color(0xFF22C55E)
    "sparkles" -> androidx.compose.ui.graphics.Color(0xFFA855F7)
    "globe" -> androidx.compose.ui.graphics.Color(0xFF06B6D4)
    "arrow.down.circle" -> androidx.compose.ui.graphics.Color(0xFF2563EB)
    "info.circle" -> androidx.compose.ui.graphics.Color(0xFF64748B)
    else -> fallback
}

@Composable
internal fun SettingsSfLink(
    systemName: String,
    title: String,
    subtitle: String,
    showTopSeparator: Boolean = true,
    onClick: () -> Unit,
) {
    if (DswTheme.glass.isLiquidGlassActive) {
        val badgeTint = settingsIconTintFor(systemName, DswTheme.colors.accent)
        val isDark = !DswTheme.colors.isLight
        // Exact iOS SettingsView.swift:325-330 Apple 34×34dp cornerRadius(10dp) colored-squircle icon badge!
        GlasmioListRow(
            title = title,
            subtitle = subtitle,
            leading = {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(badgeTint.copy(alpha = if (isDark) 0.22f else 0.14f)),
                    contentAlignment = Alignment.Center,
                ) {
                    io.github.neoruaa.glasmio.icons.SfIcon(
                        systemName = systemName,
                        contentDescription = null,
                        size = 17.dp,
                        tint = badgeTint,
                    )
                }
            },
            onClick = onClick,
            showTopSeparator = showTopSeparator,
            showDisclosure = true,
        )
    } else {
        SettingsLink(Icons.Outlined.Settings, title, subtitle, onClick)
    }
}

@Composable
internal fun SettingsLink(icon: ImageVector, title: String, subtitle: String, onClick: () -> Unit) {
    if (DswTheme.glass.isLiquidGlassActive) {
        GlasmioListRow(
            title = title,
            subtitle = subtitle,
            leading = {
                Icon(icon, null, Modifier.size(21.dp), tint = DswTheme.colors.accent)
            },
            onClick = onClick,
            showTopSeparator = false,
            showDisclosure = true,
        )
        return
    }
    Surface(
        onClick = onClick,
        color = DswTheme.colors.bgLayer1,
    ) {
        Row(Modifier.fillMaxWidth().heightIn(min = 80.dp).padding(horizontal = 20.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Icon(icon, null, Modifier.size(24.dp), tint = DswTheme.colors.labelSecondary)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, style = MaterialTheme.typography.bodyLarge.copy(fontSize = 17.sp, lineHeight = 26.sp))
                Text(subtitle, style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp, lineHeight = 22.sp), color = DswTheme.colors.labelSecondary,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, Modifier.size(24.dp),
                tint = DswTheme.colors.labelTertiary)
        }
    }
}

@Composable
internal fun SettingsDivider() {
    if (DswTheme.glass.isLiquidGlassActive) {
        HorizontalDivider(
            modifier = Modifier.padding(start = 54.dp),
            thickness = 0.5.dp,
            color = DswTheme.colors.borderL1,
        )
    } else {
        HorizontalDivider(color = DswTheme.colors.borderL1)
    }
}

@Composable
internal fun SettingsOverview(state: HarnessState, mode: ConnectionMode, onNavigate: (String) -> Unit,
    onDisconnectRequested: () -> Unit = {}) {
    val context = LocalContext.current
    val local = remember { LocalModeController.get(context) }
    val providers = LocalProviderStore(context).load()
    val repository = rememberAccountRepository()
    val account by AccountStore.current.collectAsState()
    val authState by AccountStore.authState.collectAsState()
    val directory = rememberComputerDirectory(repository)
    val phoneConnected by PhoneControlService.connected.collectAsState()
    val computersSummary = when {
        authState == io.github.hakunm.deepseekharness.data.AccountAuthState.ExpiredReauthRequired -> "登录已过期，请重新登录"
        authState == io.github.hakunm.deepseekharness.data.AccountAuthState.Restoring -> "正在验证登录状态…"
        authState == io.github.hakunm.deepseekharness.data.AccountAuthState.OfflineUnverified -> "离线待验证"
        account == null -> stringResource(R.string.mobile_account_login_hint)
        account?.user?.emailVerified != true -> stringResource(R.string.account_email_unverified)
        directory.loading -> stringResource(R.string.settings_loading_computers)
        directory.failed -> stringResource(R.string.mobile_computers_error)
        else -> stringResource(R.string.settings_computer_count, directory.computers.count { it.online }, directory.computers.size)
    }
    if (DswTheme.glass.isLiquidGlassActive) {
        GlasmioGroupedList(modifier = Modifier.fillMaxWidth().padding(bottom = 20.dp)) {
            AccountDrawerEntry(onClick = LocalAccountNavigation.current, showStatus = true, prominent = true)
        }
    } else {
        Surface(Modifier.fillMaxWidth().padding(bottom = 24.dp), shape = RoundedCornerShape(16.dp),
            color = DswTheme.colors.bgModule) {
            AccountDrawerEntry(onClick = LocalAccountNavigation.current, showStatus = true, prominent = true)
        }
    }
    SettingsGroup(stringResource(R.string.settings_connections)) {
        SettingsSfLink("desktopcomputer", stringResource(R.string.settings_computers),
            computersSummary, showTopSeparator = false) { onNavigate("computers") }
        if (account != null || state.connected) {
            SettingsSfLink("qrcode.viewfinder", stringResource(R.string.settings_pairing),
                stringResource(R.string.settings_pairing_hint)) { onNavigate("pairing") }
            SettingsSfLink("link", stringResource(R.string.settings_current_connection),
                if (mode != ConnectionMode.ONLINE && local.localModel != null) stringResource(R.string.settings_offline_runtime)
                else stringResource(mode.labelRes)) { onNavigate("connection") }
        }
        if (state.connected) {
            SettingsDivider()
            TextButton(onClick = onDisconnectRequested, modifier = Modifier.fillMaxWidth().padding(4.dp)) {
                Icon(Icons.Outlined.LinkOff, null, Modifier.size(20.dp), tint = DswTheme.colors.danger)
                Text(stringResource(R.string.settings_forget_connection), Modifier.padding(start = 12.dp), color = DswTheme.colors.danger)
            }
        }
    }
    SettingsGroup(stringResource(R.string.settings_models_group)) {
        // The entry remains visible across connection changes; its ownership never changes.
        SettingsSfLink("server.rack", stringResource(R.string.settings_remote_providers),
            stringResource(if (state.connected) R.string.settings_scope_remote else R.string.settings_remote_disconnected),
            showTopSeparator = false) { onNavigate("models") }
        SettingsSfLink("key", stringResource(R.string.settings_phone_api),
            stringResource(R.string.settings_api_count, providers.size)) { onNavigate("local_api") }
        SettingsSfLink("internaldrive", stringResource(R.string.settings_local_models),
            stringResource(R.string.settings_local_models_hint)) { onNavigate("local_llm") }
        SettingsSfLink("photo.on.rectangle", stringResource(R.string.mm_section),
            stringResource(R.string.settings_media_hint)) { onNavigate("multimodal") }
        val liveVoiceState by remember(context) {
            io.github.hakunm.deepseekharness.voice.LiveVoiceSettingsStore.get(context)
        }.state.collectAsState()
        SettingsSfLink(
            "waveform",
            stringResource(R.string.live_voice_settings_title),
            "${liveVoiceState.activeVoice.name} · ${liveVoiceState.routingMode.labelZh}",
        ) { onNavigate("live_voice") }
    }
    SettingsGroup(stringResource(R.string.settings_this_phone)) {
        SettingsSfLink("hand.tap", stringResource(R.string.phone_control_title),
            if (!PhoneControlService.isEnabled(context)) stringResource(R.string.accessibility_not_enabled)
            else if (!phoneConnected) stringResource(R.string.phone_service_connecting)
            else stringResource(if (PhoneOverlaySettings(context).enabled) R.string.settings_phone_overlay_on else R.string.settings_phone_overlay_off),
            showTopSeparator = false) { onNavigate("phone") }
    }
    SettingsGroup(stringResource(R.string.settings_app_group)) {
        val appearance by remember { io.github.hakunm.deepseekharness.ui.theme.AppearanceStore.get(context) }.state.collectAsState()
        val themeSummary = buildString {
            append(
                stringResource(
                    if (appearance.isLiquidGlass) R.string.appearance_preset_glass
                    else R.string.appearance_preset_classic,
                ),
            )
            if (appearance.slimMode) append(" · Slim")
        }
        SettingsSfLink("sparkles", stringResource(R.string.settings_appearance),
            themeSummary, showTopSeparator = false) { onNavigate("appearance") }
        val selectedLang = io.github.hakunm.deepseekharness.AppLocale.currentLanguage(context)
        val langSummary = if (selectedLang == io.github.hakunm.deepseekharness.AppLocale.SupportedLanguage.SYSTEM) {
            "${stringResource(R.string.language_system)} · ${io.github.hakunm.deepseekharness.AppLocale.resolvedLanguage(context).nativeName}"
        } else {
            selectedLang.nativeName
        }
        SettingsSfLink("globe", stringResource(R.string.language),
            langSummary) { onNavigate("general") }
        val updateState by remember(context) {
            io.github.hakunm.deepseekharness.ui.update.AppUpdateManager.get(context)
        }.state.collectAsState()
        val aboutSubtitle = if (updateState.hasUpdate) {
            "发现新版本 v${updateState.latest?.version?.name} · 点击一键更新"
        } else {
            "v${io.github.hakunm.deepseekharness.BuildConfig.VERSION_NAME} · 检查更新与软件信息"
        }
        SettingsSfLink(
            if (updateState.hasUpdate) "arrow.down.circle" else "info.circle",
            stringResource(R.string.about),
            aboutSubtitle,
        ) { onNavigate("about") }
    }
}

@Composable
internal fun SettingsConnectionSection(
    state: HarnessState,
    mode: ConnectionMode,
    onUsePhoneApi: () -> Unit,
    onUseOfflineModel: () -> Unit,
    onUseComputer: () -> Unit,
    onDisconnectRequested: () -> Unit,
    onOpenComputers: () -> Unit,
    onOpenPairing: () -> Unit,
    onOpenProviders: () -> Unit,
    onOpenLocalApi: () -> Unit,
    onOpenLocalModels: () -> Unit,
) {
    val context = LocalContext.current
    val local = remember { LocalModeController.get(context) }
    val offline = mode != ConnectionMode.ONLINE && local.localModel != null
    Column(Modifier.testTag("settings-connection-page")) {
    SettingsGroup(stringResource(R.string.settings_runtime)) {
        SettingsLink(if (mode == ConnectionMode.ONLINE) Icons.Outlined.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
            stringResource(R.string.settings_runtime_computer),
            stringResource(if (state.connected) R.string.settings_computer_connected else R.string.settings_remote_disconnected), onUseComputer)
        SettingsDivider()
        SettingsLink(if (mode == ConnectionMode.LOCAL_API && !offline) Icons.Outlined.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
            stringResource(R.string.settings_runtime_api), local.provider?.name ?: stringResource(R.string.settings_api_setup_required), onUsePhoneApi)
        SettingsDivider()
        SettingsLink(if (offline) Icons.Outlined.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
            stringResource(R.string.settings_offline_runtime), local.localModel?.name ?: stringResource(R.string.settings_offline_setup_required), onUseOfflineModel)
    }
    SettingsScopeNote(stringResource(R.string.settings_switch_preserves_pairing))
    if (state.connected) {
        val saved = remember(state.endpoint, state.connected) { SecureConnectionStore(context).load()?.mobile }
        SettingsGroup(stringResource(R.string.settings_connected_service)) {
            ConnectionDetail(stringResource(R.string.settings_service_address), saved?.origin ?: state.endpoint)
            ConnectionDetail(stringResource(R.string.settings_connection_kind),
                stringResource(if (saved?.relay != null) R.string.settings_connection_account else R.string.settings_connection_direct))
            ConnectionDetail(stringResource(R.string.settings_event_status),
                stringResource(if (state.eventsConnected) R.string.settings_events_connected else R.string.settings_events_reconnecting))
            ConnectionDetail(stringResource(R.string.settings_permissions), state.device?.scopes.orEmpty().joinToString(" · "))
        }
        OutlinedButton(onClick = onDisconnectRequested, modifier = Modifier.fillMaxWidth().padding(bottom = 24.dp)) {
            Text(stringResource(R.string.settings_forget_connection), color = DswTheme.colors.danger)
        }
    }
    SettingsGroup(stringResource(R.string.settings_manage_connection)) {
        SettingsLink(Icons.Outlined.Computer, stringResource(R.string.settings_computers), stringResource(R.string.settings_computer_manage), onOpenComputers)
        SettingsDivider()
        SettingsLink(Icons.Outlined.QrCodeScanner, stringResource(R.string.settings_pairing), stringResource(R.string.settings_pairing_hint), onOpenPairing)
        SettingsDivider()
        SettingsLink(Icons.Outlined.Dns, stringResource(R.string.settings_remote_providers), stringResource(R.string.settings_scope_remote), onOpenProviders)
    }
    SettingsGroup(stringResource(R.string.settings_this_phone)) {
        SettingsLink(Icons.Outlined.Key, stringResource(R.string.settings_phone_api),
            stringResource(R.string.settings_scope_phone), onOpenLocalApi)
        SettingsDivider()
        SettingsLink(Icons.Outlined.Storage, stringResource(R.string.settings_local_models),
            stringResource(R.string.settings_local_models_hint), onOpenLocalModels)
    }
    }
}

@Composable
private fun ConnectionDetail(label: String, value: String) {
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = DswTheme.colors.labelSecondary)
        Text(value.ifBlank { "—" }, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
internal fun MultimodalOverview(onNavigate: (String) -> Unit) {
    val context = LocalContext.current
    val settings = remember { MultimodalSettings(context) }
    val local = remember { LocalModeController.get(context) }
    val config = settings.config
    val image = settings.resolveImage(LocalProviderStore(context).load(), local.provider)
    Column(Modifier.testTag("settings-multimodal-page")) {
        SettingsGroup(stringResource(R.string.settings_capability_sources)) {
            SettingsLink(Icons.Outlined.Image, stringResource(R.string.mm_image),
                image?.label ?: stringResource(R.string.settings_not_configured)) { onNavigate("media_image") }
            SettingsDivider()
            SettingsLink(Icons.Outlined.MusicNote, stringResource(R.string.mm_music),
                config.music.api.takeIf { it.ready }?.model ?: stringResource(R.string.settings_not_configured)) { onNavigate("media_music") }
            SettingsDivider()
            SettingsLink(Icons.Outlined.Videocam, stringResource(R.string.mm_video),
                config.video.api.takeIf { it.ready }?.model ?: stringResource(R.string.settings_not_configured)) { onNavigate("media_video") }
        }
    }
}
