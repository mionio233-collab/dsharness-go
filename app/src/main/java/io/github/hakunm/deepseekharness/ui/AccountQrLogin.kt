package io.github.hakunm.deepseekharness.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.google.zxing.client.android.Intents
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import io.github.hakunm.deepseekharness.R
import io.github.hakunm.deepseekharness.data.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
internal fun AccountQrScannerButton(repository: AccountRepository, enabled: Boolean, onSignedIn: () -> Unit = {}) {
    val context = LocalContext.current
    var payload by remember { mutableStateOf<String?>(null) }
    var cameraError by remember { mutableStateOf<Int?>(null) }
    val prompt = stringResource(R.string.account_qr_scan)
    val scanner = rememberLauncherForActivityResult(ScanContract()) { result ->
        when {
            result.originalIntent?.getBooleanExtra(Intents.Scan.MISSING_CAMERA_PERMISSION, false) == true -> cameraError = R.string.mobile_camera_permission
            result.originalIntent?.getBooleanExtra(MobilePairingCaptureActivity.EXTRA_CAMERA_ERROR, false) == true -> cameraError = R.string.mobile_camera_unavailable
            result.contents != null -> payload = result.contents
        }
    }
    val launchScanner = {
        cameraError = null
        scanner.launch(ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE)
            .setCaptureActivity(MobilePairingCaptureActivity::class.java).setOrientationLocked(true)
            .setBeepEnabled(false).setBarcodeImageEnabled(false).setPrompt(prompt))
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) launchScanner() else cameraError = R.string.mobile_camera_permission
    }
    OutlinedButton(onClick = {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) launchScanner()
        else permission.launch(Manifest.permission.CAMERA)
    }, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
        Icon(Icons.Outlined.QrCodeScanner, contentDescription = null)
        Spacer(Modifier.width(8.dp)); Text(prompt)
    }
    cameraError?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error) }
    payload?.let { AccountQrLoginDialog(it, repository, onApproved = onSignedIn) { payload = null } }
}

@Composable
internal fun AccountQrLoginDialog(payload: String, repository: AccountRepository, onApproved: () -> Unit = {}, onDismiss: () -> Unit) {
    var approval by remember(payload) { mutableStateOf<AccountQrApproval?>(null) }
    var error by remember(payload) { mutableStateOf<Int?>(null) }
    var busy by remember(payload) { mutableStateOf(true) }
    var expired by remember(payload) { mutableStateOf(false) }
    val account by AccountStore.current.collectAsState()
    val scope = rememberCoroutineScope()
    LaunchedEffect(payload) {
        try { approval = repository.previewQrLogin(payload) }
        catch (failure: CancellationException) { throw failure }
        catch (failure: Exception) { error = qrLoginError(failure) }
        finally { busy = false }
    }
    LaunchedEffect(approval) {
        val deadline = approval?.preview?.expiresAt ?: return@LaunchedEffect
        while (System.currentTimeMillis() < deadline) delay(1000)
        expired = true
    }
    fun finish(approve: Boolean) {
        if (busy) return
        val request = approval
        if (request == null) { onDismiss(); return }
        busy = true
        scope.launch {
            val confirmed = try {
                repository.confirmQrLogin(request, approve)
                true
            }
            catch (failure: CancellationException) { throw failure }
            catch (failure: Exception) {
                if (!approve) onDismiss() else error = qrLoginError(failure)
                false
            }
            finally { busy = false }
            if (confirmed) {
                onDismiss()
                if (approve) onApproved()
            }
        }
    }
    AlertDialog(onDismissRequest = { if (!busy) finish(false) },
        title = { Text(stringResource(R.string.account_qr_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (busy && approval == null) CircularProgressIndicator()
                approval?.let {
                    Text(stringResource(R.string.account_qr_computer, it.preview.computerName))
                    Text(stringResource(R.string.account_qr_account, account?.username.orEmpty()))
                    Text(stringResource(R.string.account_qr_code, it.preview.confirmationCode), style = MaterialTheme.typography.titleLarge)
                    Text(stringResource(R.string.account_qr_hint))
                }
                if (expired) Text(stringResource(R.string.account_qr_expired), color = MaterialTheme.colorScheme.error)
                error?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(onClick = { finish(true) }, enabled = !busy && !expired && error == null && approval != null && account?.userId == approval?.userId) {
                Text(stringResource(R.string.account_qr_confirm))
            }
        },
        dismissButton = { TextButton(onClick = { finish(false) }, enabled = !busy) { Text(stringResource(R.string.cancel)) } })
}

private fun qrLoginError(error: Exception): Int = when ((error as? AccountHttpException)?.errorCode) {
    "authentication_required", "refresh_expired", "email_unverified", "phone_required", "qr_account_changed" -> R.string.account_qr_login_required
    "qr_expired", "qr_used", "qr_invalid" -> R.string.account_qr_expired
    "qr_server_mismatch" -> R.string.account_qr_server_mismatch
    "not_found" -> R.string.account_qr_unavailable
    else -> if (error is IllegalArgumentException) R.string.mobile_invalid_qr else R.string.account_network_error
}
