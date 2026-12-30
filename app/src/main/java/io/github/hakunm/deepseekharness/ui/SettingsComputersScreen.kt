package io.github.hakunm.deepseekharness.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Computer
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.hakunm.deepseekharness.R
import io.github.hakunm.deepseekharness.data.AccountCredential
import io.github.hakunm.deepseekharness.data.AccountDevice
import io.github.hakunm.deepseekharness.data.AccountRepository
import io.github.hakunm.deepseekharness.data.AccountStore
import io.github.hakunm.deepseekharness.ui.theme.DswTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

internal fun accountDirectoryIdentity(account: AccountCredential?): String =
    "${account?.serverUrl}:${account?.userId}:${account?.user?.emailVerified}"

internal data class ComputerDirectory(
    val identity: String,
    val computers: List<AccountDevice> = emptyList(),
    val loading: Boolean = true,
    val failed: Boolean = false,
)

@Composable
internal fun rememberComputerDirectory(
    repository: AccountRepository,
    refresh: Int = 0,
    poll: Boolean = false,
): ComputerDirectory {
    val account by AccountStore.current.collectAsState()
    val identity = accountDirectoryIdentity(account)
    val directory by produceState(ComputerDirectory(identity), identity, refresh) {
        value = ComputerDirectory(identity)
        if (account?.user?.emailVerified != true) {
            value = ComputerDirectory(identity, loading = false)
            return@produceState
        }
        do {
            try {
                val computers = repository.remoteComputers()
                if (accountDirectoryIdentity(AccountStore.current.value) != identity) return@produceState
                value = ComputerDirectory(identity, computers, loading = false)
            } catch (failure: CancellationException) { throw failure }
            catch (_: Exception) { value = value.copy(loading = false, failed = true) }
            if (poll) delay(10_000)
        } while (poll)
    }
    // Do not briefly display another account's directory while a new effect starts.
    return directory.takeIf { it.identity == identity } ?: ComputerDirectory(identity)
}

@Composable
internal fun SettingsComputersScreen(
    busy: Boolean,
    error: String?,
    onBack: () -> Unit,
    onConnectComputer: (AccountDevice) -> Unit,
    connectedComputerId: String? = null,
    eventsConnected: Boolean = true,
    onReconnect: (() -> Unit)? = null,
    repositoryOverride: AccountRepository? = null,
) {
    val repository = repositoryOverride ?: rememberAccountRepository()
    val account by AccountStore.current.collectAsState()
    val identity = accountDirectoryIdentity(account)
    var refresh by remember { mutableIntStateOf(0) }
    val directory = rememberComputerDirectory(repository, refresh, poll = true)
    var selected by remember(identity) { mutableStateOf<AccountDevice?>(null) }
    Column(Modifier.fillMaxSize().testTag("settings-computers-page").padding(horizontal = 20.dp, vertical = 24.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.back)) }
            Text(stringResource(R.string.settings_computers), Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium)
            IconButton(onClick = { refresh++ }, enabled = !directory.loading && !busy) {
                Icon(Icons.Outlined.Refresh, stringResource(R.string.settings_refresh_computers))
            }
        }
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SettingsScopeNote(stringResource(R.string.settings_computers_only_hint))
            AccountDrawerEntry(onClick = LocalAccountNavigation.current, showStatus = true)
            when {
                account == null -> Text(stringResource(R.string.mobile_account_login_hint))
                account?.user?.emailVerified != true -> Text(stringResource(R.string.account_email_unverified))
                directory.loading -> CircularProgressIndicator(Modifier.padding(16.dp).size(24.dp), strokeWidth = 2.dp)
                directory.failed -> {
                    Text(stringResource(R.string.mobile_computers_error), color = DswTheme.colors.danger)
                    OutlinedButton(onClick = { refresh++ }) { Text(stringResource(R.string.settings_retry)) }
                }
                directory.computers.isEmpty() -> Text(stringResource(R.string.mobile_no_computers))
            }
            directory.computers.forEach { computer ->
                Surface(shape = RoundedCornerShape(12.dp), color = DswTheme.colors.bgLayer1,
                    border = BorderStroke(1.dp, DswTheme.colors.borderL2), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Icon(Icons.Outlined.Computer, null, tint = DswTheme.colors.labelSecondary)
                            Column(Modifier.weight(1f)) {
                                Text(computer.name, style = MaterialTheme.typography.titleMedium)
                                Text(stringResource(if (computer.online) R.string.settings_computer_online else R.string.mobile_computer_offline),
                                    style = MaterialTheme.typography.bodySmall, color = DswTheme.colors.labelSecondary)
                            }
                            if (computer.id == connectedComputerId) {
                                val tunnelHealthy = eventsConnected && error == null
                                if (tunnelHealthy) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Text(
                                            stringResource(R.string.settings_computer_status_connected),
                                            color = androidx.compose.ui.graphics.Color(0xFF16A34A),
                                            style = MaterialTheme.typography.labelLarge,
                                        )
                                        if (onReconnect != null) {
                                            TextButton(
                                                onClick = onReconnect,
                                                enabled = !busy,
                                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                            ) {
                                                Text("重连同步", style = MaterialTheme.typography.labelMedium)
                                            }
                                        }
                                    }
                                } else {
                                    Button(
                                        onClick = {
                                            if (onReconnect != null) onReconnect() else onConnectComputer(computer)
                                        },
                                        enabled = computer.online && computer.remote != null && !busy,
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = androidx.compose.ui.graphics.Color(0xFFF59E0B),
                                            contentColor = androidx.compose.ui.graphics.Color.White,
                                        ),
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                    ) {
                                        Text("重新连接")
                                    }
                                }
                            } else {
                                OutlinedButton(onClick = { selected = computer },
                                    enabled = computer.online && computer.remote != null && !busy,
                                    modifier = Modifier.testTag("settings-connect-computer-${computer.id}")) {
                                    Text(stringResource(R.string.settings_connect_computer))
                                }
                            }
                        }
                        if (computer.online && computer.remote == null) Text(stringResource(R.string.settings_computer_remote_disabled),
                            style = MaterialTheme.typography.bodySmall, color = DswTheme.colors.labelSecondary)
                    }
                }
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            error?.let { Text(it, color = DswTheme.colors.danger) }
        }
    }
    selected?.let { computer ->
        ComputerConnectionConfirmation(computer, onDismiss = { selected = null }, onConfirm = {
            selected = null
            if (accountDirectoryIdentity(AccountStore.current.value) == identity) onConnectComputer(computer)
        })
    }
}

@Composable
internal fun ComputerConnectionConfirmation(computer: AccountDevice, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    val securityCode = computer.remote?.instanceId?.take(16)?.chunked(4)?.joinToString("-").orEmpty()
    AlertDialog(onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.mobile_verify_computer)) },
        text = { Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(computer.name)
            Text(securityCode, style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.mobile_verify_computer_help))
        } },
        confirmButton = { TextButton(onClick = onConfirm) { Text(stringResource(R.string.mobile_security_code_matches)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } })
}
