package io.github.hakunm.deepseekharness.ui

import android.os.Build
import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.material.icons.outlined.QrCodeScanner
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import com.google.zxing.client.android.Intents
import io.github.hakunm.deepseekharness.data.MobilePairing
import io.github.hakunm.deepseekharness.data.AccountLoginQr
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.WifiFind
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.AlertDialog
import androidx.compose.ui.platform.testTag
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.hakunm.deepseekharness.HarnessState
import io.github.hakunm.deepseekharness.HarnessViewModel
import io.github.hakunm.deepseekharness.R
import io.github.hakunm.deepseekharness.data.AccountDevice
import io.github.hakunm.deepseekharness.data.AccountStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

enum class ConnectionEntry { All, LanPairing }

@Composable
fun ConnectScreen(
    state: HarnessState,
    viewModel: HarnessViewModel,
    onBack: (() -> Unit)? = null,
    entry: ConnectionEntry = ConnectionEntry.All,
    onConnected: (() -> Unit)? = null,
) {
    // 只保留移动访问配对：扫码，或粘贴完整配对密钥。旧版 Workspace 地址 + 配对码连接已移除。
    var code by rememberSaveable { mutableStateOf("") }
    var mobileOrigin by rememberSaveable { mutableStateOf("") }
    var deviceName by rememberSaveable { mutableStateOf(Build.MODEL.ifBlank { "Android" }) }
    var scanning by rememberSaveable { mutableStateOf(false) }
    var scanError by remember { mutableStateOf<String?>(null) }
    var accountLoginQr by remember { mutableStateOf<String?>(null) }
    var showHelp by rememberSaveable { mutableStateOf(false) }
    val accountRepository = rememberAccountRepository()
    val account by AccountStore.current.collectAsState()
    var computers by remember { mutableStateOf<List<AccountDevice>>(emptyList()) }
    var computerError by remember { mutableStateOf(false) }
    var selectedComputer by remember { mutableStateOf<AccountDevice?>(null) }
    LaunchedEffect(entry, account?.serverUrl, account?.userId, account?.user?.emailVerified) {
        computers = emptyList()
        if (entry != ConnectionEntry.All || account?.user?.emailVerified != true) return@LaunchedEffect
        while (true) {
            try { computers = accountRepository.remoteComputers(); computerError = false }
            catch (failure: CancellationException) { throw failure }
            catch (_: Exception) { computerError = true }
            delay(10_000)
        }
    }
    val context = LocalContext.current
    val currentBusy by rememberUpdatedState(state.busy)
    val currentDeviceName by rememberUpdatedState(deviceName)
    val scanPrompt = stringResource(R.string.mobile_scan_prompt)
    val permissionError = stringResource(R.string.mobile_camera_permission)
    val cameraError = stringResource(R.string.mobile_camera_unavailable)
    val invalidQr = stringResource(R.string.mobile_invalid_qr)
    val scanner = rememberLauncherForActivityResult(ScanContract()) { result ->
        scanning = false
        if (result.originalIntent?.getBooleanExtra(Intents.Scan.MISSING_CAMERA_PERMISSION, false) == true) {
            scanError = permissionError
        } else if (result.originalIntent?.getBooleanExtra(MobilePairingCaptureActivity.EXTRA_CAMERA_ERROR, false) == true) {
            scanError = cameraError
        } else if (result.contents != null && !currentBusy) {
            val scanned = result.contents
            // Validate a complete pairing payload before changing the user's draft or sending credentials.
            if (AccountLoginQr.matches(scanned) && entry == ConnectionEntry.All) {
                accountLoginQr = scanned
                scanError = null
            } else if (runCatching { MobilePairing.parse(scanned) }.isSuccess) {
                code = scanned
                scanError = null
                viewModel.clearError()
                viewModel.pairMobile(scanned, currentDeviceName, onConnected = onConnected)
            } else {
                scanError = invalidQr
            }
        }
    }
    val launchScanner = {
        scanner.launch(ScanOptions()
            .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
            .setCaptureActivity(MobilePairingCaptureActivity::class.java)
            .setOrientationLocked(true)
            .setBeepEnabled(false)
            .setBarcodeImageEnabled(false)
            .setPrompt(scanPrompt))
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted && !currentBusy) launchScanner()
        else {
            scanning = false
            if (!granted) scanError = permissionError
        }
    }
    val needsOrigin = MobilePairing.needsOrigin(code)

    accountLoginQr?.let { AccountQrLoginDialog(it, accountRepository) { accountLoginQr = null } }

    Column(Modifier.fillMaxSize().safeDrawingPadding().testTag(if (entry == ConnectionEntry.LanPairing) "settings-pairing-page" else "connect-page")) {
        if (onBack != null) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.back))
                }
                if (entry == ConnectionEntry.LanPairing) Text(stringResource(R.string.settings_pairing), style = MaterialTheme.typography.headlineMedium)
            }
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (entry == ConnectionEntry.All) GoBrandMark(Modifier.size(36.dp))
            if (entry == ConnectionEntry.All) {
            Text(
                stringResource(R.string.connect_desktop_title),
                modifier = Modifier.padding(top = 16.dp),
                style = MaterialTheme.typography.titleLarge,
                textAlign = TextAlign.Center,
                fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
            )
            Text(
                stringResource(R.string.mobile_connect_help),
                modifier = Modifier.widthIn(max = 360.dp).padding(top = 8.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
                textAlign = TextAlign.Center,
            )
            } else {
                SettingsScopeNote(stringResource(R.string.settings_lan_only_hint))
            }

            if (entry == ConnectionEntry.All) {
            AccountDrawerEntry(
                onClick = LocalAccountNavigation.current,
                modifier = Modifier.widthIn(max = 520.dp).padding(top = 16.dp),
                showStatus = true,
            )
            HorizontalDivider(Modifier.widthIn(max = 520.dp), color = MaterialTheme.colorScheme.outlineVariant)

            Column(Modifier.widthIn(max = 520.dp).fillMaxWidth().padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.mobile_account_computers), style = MaterialTheme.typography.titleSmall)
                if (account == null) {
                    Text(stringResource(R.string.mobile_account_login_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else if (account?.user?.emailVerified != true) {
                    Text(stringResource(R.string.account_email_unverified), style = MaterialTheme.typography.bodySmall)
                } else {
                    if (computerError) Text(stringResource(R.string.mobile_computers_error), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    else if (computers.isEmpty()) Text(stringResource(R.string.mobile_no_computers), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    computers.forEach { computer ->
                        OutlinedButton(onClick = { selectedComputer = computer }, enabled = computer.online && computer.remote != null && !state.busy,
                            modifier = Modifier.fillMaxWidth().testTag("remote-computer-${computer.id}")) {
                            Text(computer.name, Modifier.weight(1f), textAlign = TextAlign.Start)
                            Text(stringResource(if (computer.online) R.string.mobile_computer_online else R.string.mobile_computer_offline), style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    if (state.busy) Text(stringResource(R.string.mobile_wait_computer_approval), style = MaterialTheme.typography.bodySmall)
                }
            }
            }

            Column(
                Modifier.widthIn(max = 520.dp).fillMaxWidth().padding(top = 24.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                // 错误提示
                AnimatedVisibility(
                    visible = scanError != null || state.error != null,
                    enter = fadeIn() + slideInVertically { it / 2 },
                ) {
                    Surface(color = MaterialTheme.colorScheme.errorContainer, shape = MaterialTheme.shapes.medium) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 13.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Outlined.WifiFind, null, tint = MaterialTheme.colorScheme.error)
                            Text(
                                scanError ?: state.error ?: "",
                                modifier = Modifier.padding(start = 10.dp),
                                color = MaterialTheme.colorScheme.onErrorContainer,
                            )
                        }
                    }
                }

                Button(
                    onClick = {
                        scanning = true
                        scanError = null
                        viewModel.clearError()
                        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                            launchScanner()
                        } else {
                            permission.launch(Manifest.permission.CAMERA)
                        }
                    },
                    enabled = !state.busy && !scanning && deviceName.isNotBlank(),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp),
                    shape = CircleShape,
                ) {
                    Icon(Icons.Outlined.QrCodeScanner, null)
                    Text(stringResource(R.string.mobile_scan_pair), modifier = Modifier.padding(start = 8.dp))
                }

                Row(
                    Modifier.fillMaxWidth().padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    HorizontalDivider(Modifier.weight(1f), color = MaterialTheme.colorScheme.outlineVariant)
                    Text(
                        stringResource(R.string.connect_or_enter_key),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.labelLarge,
                    )
                    HorizontalDivider(Modifier.weight(1f), color = MaterialTheme.colorScheme.outlineVariant)
                }
                OutlinedTextField(
                    value = code,
                    onValueChange = { code = it; scanError = null },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.mobile_pairing_key)) },
                    leadingIcon = { Icon(Icons.Outlined.Key, null) },
                    singleLine = true,
                    shape = MaterialTheme.shapes.medium,
                )
                if (needsOrigin) {
                    OutlinedTextField(
                        value = mobileOrigin,
                        onValueChange = { mobileOrigin = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(stringResource(R.string.mobile_gateway_address)) },
                        placeholder = { Text("https://192.168.1.20:3443") },
                        leadingIcon = { Icon(Icons.Outlined.Dns, null) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                        shape = MaterialTheme.shapes.medium,
                    )
                }
                OutlinedTextField(
                    value = deviceName,
                    onValueChange = { deviceName = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.device_name)) },
                    leadingIcon = { Icon(Icons.Outlined.PhoneAndroid, null) },
                    singleLine = true,
                    shape = MaterialTheme.shapes.medium,
                )
                OutlinedButton(
                    onClick = { scanError = null; viewModel.pairMobile(code, deviceName, mobileOrigin.takeIf { it.isNotBlank() }, onConnected) },
                    enabled = !state.busy && !scanning && code.isNotBlank() && deviceName.isNotBlank() &&
                        (!needsOrigin || mobileOrigin.isNotBlank()),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp),
                    shape = CircleShape,
                ) {
                    Icon(Icons.Outlined.Link, null)
                    Text(stringResource(R.string.connect), modifier = Modifier.padding(start = 8.dp))
                }
                Text(
                    stringResource(if (entry == ConnectionEntry.LanPairing) R.string.settings_lan_footer else R.string.mobile_remote_hint),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
                TextButton(onClick = { showHelp = !showHelp }, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                    Text(stringResource(if (showHelp) R.string.mobile_hide_help else if (entry == ConnectionEntry.LanPairing) R.string.settings_lan_help else R.string.mobile_connection_help))
                }
                if (showHelp) {
                    Text(
                        stringResource(if (entry == ConnectionEntry.LanPairing) R.string.settings_lan_details else R.string.mobile_connection_details),
                        modifier = Modifier.testTag("connection-help"),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            Spacer(Modifier.height(28.dp))
        }
    }
    selectedComputer?.let { computer ->
        ComputerConnectionConfirmation(computer, onDismiss = { selectedComputer = null }, onConfirm = {
            selectedComputer = null
            viewModel.connectAccountComputer(computer, onConnected)
        })
    }
}
