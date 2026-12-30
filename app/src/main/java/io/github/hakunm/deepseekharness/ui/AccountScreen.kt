package io.github.hakunm.deepseekharness.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import io.github.hakunm.deepseekharness.ui.theme.DswTheme
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.hakunm.deepseekharness.R
import io.github.hakunm.deepseekharness.data.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

private enum class AccountPage { Home, Login, Register, RegisterAvatar, Reset, Profile, Security, Devices, Email, Verify, Password, Delete }

private val sharedAccountClient: AccountClient by lazy { AccountClient() }

@Composable
internal fun rememberAccountRepository(): AccountRepository {
    val context = LocalContext.current
    return remember(context.applicationContext) {
        AccountRepository(sharedAccountClient, AccountStore(context.applicationContext))
    }
}

@Composable
internal fun AccountAvatar(modifier: Modifier = Modifier) {
    val repo = rememberAccountRepository()
    val credential by AccountStore.current.collectAsState()
    val authState by AccountStore.authState.collectAsState()
    val confirmedAvatar by AccountAvatarCache.current.collectAsState()
    val expired = authState == AccountAuthState.ExpiredReauthRequired
    val identity = "${credential?.serverUrl}:${credential?.userId}:${credential?.user?.avatarVersion}"
    val bitmap by produceState<Bitmap?>(null, identity, confirmedAvatar, expired) {
        value = null
        if (!expired && credential?.user?.hasAvatar == true) {
            try {
                val cached = confirmedAvatar?.takeIf { it.matches(credential) }
                val bytes = cached?.bytes ?: repo.avatar()
                val current = AccountStore.current.value
                if ("${current?.serverUrl}:${current?.userId}:${current?.user?.avatarVersion}" == identity) {
                    value = withContext(Dispatchers.Default) { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }
                }
            } catch (failure: CancellationException) { throw failure }
            catch (_: Exception) { value = null }
        }
    }
    Surface(
        modifier.size(40.dp).clip(CircleShape),
        color = if (expired) androidx.compose.ui.graphics.Color(0x22F59E0B) else MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        val image = bitmap
        if (expired) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Icon(Icons.Outlined.WarningAmber, null, Modifier.fillMaxSize(.52f), tint = androidx.compose.ui.graphics.Color(0xFFF59E0B))
            }
        } else if (image != null) Image(image.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Icon(Icons.Outlined.Person, null, Modifier.fillMaxSize(.48f))
        }
    }
}

@Composable
internal fun AccountDrawerEntry(onClick: () -> Unit, modifier: Modifier = Modifier, showStatus: Boolean = false,
    prominent: Boolean = false) {
    rememberAccountRepository()
    val credential by AccountStore.current.collectAsState()
    val authState by AccountStore.authState.collectAsState()
    val expiredHint by AccountStore.expiredHint.collectAsState()
    val isExpired = authState == AccountAuthState.ExpiredReauthRequired
    val titleText = when {
        credential != null -> credential?.user?.nickname?.ifBlank { credential?.username.orEmpty() }
            ?: credential?.username.orEmpty()
        isExpired && expiredHint != null -> expiredHint!!.nickname.ifBlank { expiredHint!!.username }
        else -> stringResource(R.string.account_sign_in_register)
    }
    val statusText = when (authState) {
        AccountAuthState.Restoring -> "正在验证登录状态…"
        AccountAuthState.Authenticated -> credential?.let { stringResource(R.string.account_signed_in_as, it.username) }
            ?: stringResource(R.string.account_signed_out)
        AccountAuthState.OfflineUnverified -> "离线待验证 · ${credential?.username.orEmpty()}"
        AccountAuthState.ExpiredReauthRequired -> "登录已过期，请重新登录"
        AccountAuthState.SignedOut -> stringResource(R.string.account_signed_out)
    }
    Row(modifier.fillMaxWidth().heightIn(min = if (prominent) 96.dp else 52.dp).testTag("account-entry")
        .clickable(onClick = onClick).padding(horizontal = if (prominent) 16.dp else 12.dp, vertical = if (prominent) 16.dp else 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(if (prominent) 16.dp else 12.dp)) {
        AccountAvatar(Modifier.size(if (prominent) 56.dp else 32.dp).testTag("account-entry-avatar"))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(if (prominent) 4.dp else 0.dp)) {
            Text(titleText,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = if (prominent) MaterialTheme.typography.titleLarge.copy(fontSize = 18.sp, lineHeight = 26.sp)
                    else MaterialTheme.typography.bodyMedium)
            if (showStatus || credential != null || isExpired) {
                Text(statusText, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = if (isExpired) androidx.compose.ui.graphics.Color(0xFFD97706) else MaterialTheme.colorScheme.onSurfaceVariant,
                    style = if (prominent) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodySmall)
            }
        }
        Icon(Icons.Outlined.ChevronRight, null, Modifier.size(if (prominent) 24.dp else 18.dp))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountScreen(onBack: () -> Unit, repositoryOverride: AccountRepository? = null) {
    val context = LocalContext.current
    val repository = repositoryOverride ?: rememberAccountRepository()
    val credential by AccountStore.current.collectAsState()
    val authState by AccountStore.authState.collectAsState()
    val expiredHint by AccountStore.expiredHint.collectAsState()
    val user = credential?.user
    var page by rememberSaveable { mutableStateOf(if (credential == null) AccountPage.Login else AccountPage.Home) }
    var devices by remember { mutableStateOf<List<AccountDevice>>(emptyList()) }
    var account by rememberSaveable { mutableStateOf(expiredHint?.username.orEmpty()) }
    var email by rememberSaveable { mutableStateOf("") }
    var nickname by rememberSaveable { mutableStateOf("") }
    var bio by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var currentPassword by remember { mutableStateOf("") }
    var confirmation by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var challenge by remember { mutableStateOf("") }
    var proof by remember { mutableStateOf("") }
    var proofExpiresAtMillis by remember { mutableLongStateOf(0L) }
    var verifiedEmail by remember { mutableStateOf("") }
    var countdown by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<Int?>(null) }
    var selectedDevice by remember { mutableStateOf<AccountDevice?>(null) }
    var pendingAvatar by remember { mutableStateOf<Uri?>(null) }
    var avatarOwner by remember { mutableStateOf<String?>(null) }
    val cropStore = remember(credential?.userId) { AvatarStore(context, "account_avatar_${credential?.userId ?: "none"}") }
    val scope = rememberCoroutineScope()

    fun navigate(next: AccountPage) {
        page = next; password = ""; currentPassword = ""; confirmation = ""
        code = ""; challenge = ""; proof = ""; proofExpiresAtMillis = 0L; verifiedEmail = ""; notice = null
        email = if (next == AccountPage.Verify) user?.email.orEmpty() else ""
        pendingAvatar = null
        if (next == AccountPage.Register) account = ""
    }
    fun back() {
        if (busy) return
        when (page) {
            AccountPage.Home, AccountPage.Login -> onBack()
            AccountPage.RegisterAvatar -> navigate(AccountPage.Home)
            AccountPage.Register -> {
                if (proof.isNotEmpty()) {
                    // Keep valid non-expired proof if user returns to edit email only when email actually changes.
                    proof = ""; proofExpiresAtMillis = 0L; challenge = ""; code = ""; verifiedEmail = ""; password = ""; confirmation = ""; notice = null
                } else navigate(AccountPage.Login)
            }
            AccountPage.Reset -> navigate(AccountPage.Login)
            AccountPage.Email, AccountPage.Verify, AccountPage.Password, AccountPage.Delete -> navigate(AccountPage.Security)
            else -> navigate(AccountPage.Home)
        }
    }
    fun run(operation: suspend () -> Unit) {
        if (busy) return
        busy = true; notice = null
        scope.launch {
            try { operation() }
            catch (failure: CancellationException) { throw failure }
            catch (failure: Exception) {
                notice = accountError(failure)
                if ((failure as? AccountHttpException)?.errorCode == "verification_required") {
                    proof = ""; proofExpiresAtMillis = 0L; challenge = ""; verifiedEmail = ""
                }
            }
            finally { busy = false }
        }
    }
    LaunchedEffect(expiredHint?.username) {
        if (account.isBlank() && !expiredHint?.username.isNullOrBlank()) {
            account = expiredHint!!.username
        }
    }
    LaunchedEffect(credential?.userId, authState) {
        if (credential != null) {
            val capturedGen = AccountStore.authGeneration.get()
            val capturedUserId = credential?.userId
            run {
                val overview = repository.overview()
                if (AccountStore.authGeneration.get() == capturedGen && AccountStore.current.value?.userId == capturedUserId) {
                    devices = overview.devices
                    nickname = overview.user.nickname; bio = overview.user.bio
                }
            }
        } else if (page !in setOf(AccountPage.Register, AccountPage.Reset)) navigate(AccountPage.Login)
    }
    LaunchedEffect(countdown) { if (countdown > 0) { delay(1000); countdown-- } }
    BackHandler { back() }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null && !busy && avatarOwner != null && avatarOwner == AccountStore.current.value?.userId) pendingAvatar = uri
    }
    fun chooseAvatar() {
        avatarOwner = AccountStore.current.value?.userId
        if (avatarOwner != null) picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }
    pendingAvatar?.let { source ->
        AvatarCropDialog(source, cropStore, onCancel = { pendingAvatar = null }, onSaved = { saved ->
            pendingAvatar = null
            run {
                check(avatarOwner != null && avatarOwner == AccountStore.current.value?.userId)
                val bytes = withContext(Dispatchers.IO) {
                    val bitmap = cropStore.decode(saved)
                    val resized = Bitmap.createScaledBitmap(bitmap, 256, 256, true)
                    try { ByteArrayOutputStream().use { output ->
                        check(resized.compress(Bitmap.CompressFormat.JPEG, 85, output))
                        output.toByteArray()
                    } } finally { if (resized !== bitmap) resized.recycle(); bitmap.recycle() }
                }
                repository.uploadAvatar(bytes)
                notice = R.string.account_avatar_saved
            }
        })
    }

    val title = when (page) {
        AccountPage.Home -> R.string.account_center
        AccountPage.Login -> R.string.account_login
        AccountPage.Register -> R.string.account_register
        AccountPage.RegisterAvatar -> R.string.auth_registered
        AccountPage.Reset -> R.string.account_reset_password
        AccountPage.Profile -> R.string.account_profile
        AccountPage.Security -> R.string.account_security
        AccountPage.Devices -> R.string.account_login_devices
        AccountPage.Email -> R.string.account_change_email
        AccountPage.Verify -> R.string.account_verify_email
        AccountPage.Password -> R.string.account_change_password
        AccountPage.Delete -> R.string.account_delete
    }
    val authPage = page in setOf(AccountPage.Login, AccountPage.Register, AccountPage.RegisterAvatar)
    Scaffold(
        containerColor = androidx.compose.ui.graphics.Color.Transparent,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = androidx.compose.ui.graphics.Color.Transparent),
                title = {
                    if (!authPage) Text(
                        stringResource(title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                },
                actions = {
                    if (authPage) Text(
                        stringResource(title),
                        Modifier.padding(end = 20.dp),
                        color = DswTheme.colors.labelSecondary,
                        style = MaterialTheme.typography.bodySmall,
                    )
                },
                navigationIcon = {
                    Box(Modifier.padding(start = 14.dp, end = 6.dp)) {
                        io.github.hakunm.deepseekharness.ui.glass.DswGlassIconButton(
                            icon = Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = stringResource(R.string.back),
                            enabled = !busy,
                            onClick = { back() },
                        )
                    }
                },
            )
        },
    ) { insets ->
        Box(Modifier.fillMaxSize().padding(insets).imePadding(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = if (authPage) 480.dp else 640.dp).fillMaxWidth().verticalScroll(rememberScrollState())
            .padding(horizontal = if (authPage) 24.dp else 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            notice?.let { Text(stringResource(it), style = MaterialTheme.typography.bodySmall,
                color = if (it in setOf(R.string.account_code_sent, R.string.account_recovery_sent, R.string.account_password_updated, R.string.account_avatar_saved))
                    DswTheme.colors.labelSecondary else MaterialTheme.colorScheme.error) }

            when (page) {
                AccountPage.Home -> {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        AccountAvatar(Modifier.size(64.dp))
                        Column(Modifier.weight(1f)) {
                            Text(user?.nickname ?: credential?.username.orEmpty(), style = MaterialTheme.typography.titleLarge)
                            Text("@${credential?.username.orEmpty()}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    AccountLink(R.string.account_profile, Icons.Outlined.Person, !busy) {
                        nickname = user?.nickname.orEmpty(); bio = user?.bio.orEmpty(); navigate(AccountPage.Profile)
                    }
                    AccountLink(R.string.account_security, Icons.Outlined.Security, !busy) { navigate(AccountPage.Security) }
                    AccountLink(R.string.account_login_devices, Icons.Outlined.Devices, !busy) {
                        navigate(AccountPage.Devices)
                        run { devices = repository.overview().devices }
                    }
                    TextButton(onClick = { run { repository.logout(); devices = emptyList(); navigate(AccountPage.Login) } }, enabled = !busy) {
                        Text(stringResource(R.string.account_logout))
                    }
                }
                AccountPage.Login -> {
                    if (authState == AccountAuthState.ExpiredReauthRequired) {
                        Surface(
                            shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp),
                            color = androidx.compose.ui.graphics.Color(0x1CF59E0B),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(Icons.Outlined.WarningAmber, null, tint = androidx.compose.ui.graphics.Color(0xFFD97706))
                                Text(
                                    text = buildString {
                                        append("登录已过期，请重新登录")
                                        expiredHint?.let { h ->
                                            append("（${h.nickname.ifBlank { h.username }}）")
                                        }
                                        append("。本地聊天记录与工作区文件均已保留。")
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = DswTheme.colors.labelPrimary,
                                )
                            }
                        }
                    }
                    AccountLoginContent(account, password, busy, onAccount = { account = it }, onPassword = { password = it },
                        onLogin = { run { val result = repository.login(account, password); devices = result.devices; navigate(AccountPage.Home) } },
                        onRegister = { navigate(AccountPage.Register) }, onForgot = { navigate(AccountPage.Reset) })
                }
                AccountPage.Register -> {
                    val hasValidProof = proof.isNotEmpty() && (proofExpiresAtMillis == 0L || System.currentTimeMillis() < proofExpiresAtMillis)
                    AccountRegistrationContent(RegistrationDraft(email, code, account, password, confirmation,
                        hasValidProof, challenge.isNotEmpty(), countdown), busy,
                        onEmail = { nextEmail ->
                            if (nextEmail.trim() != verifiedEmail) {
                                proof = ""; proofExpiresAtMillis = 0L; challenge = ""; code = ""; verifiedEmail = ""; countdown = 0
                            }
                            email = nextEmail
                        },
                        onCode = { code = it.filter { char -> char in '0'..'9' }.take(6) }, onUsername = { account = it.take(20) },
                        onPassword = { password = it }, onConfirmation = { confirmation = it },
                        onSend = {
                            if (!AccountAuthValidation.email(email.trim())) {
                                notice = R.string.account_fields_error
                            } else {
                                run {
                                    val result = repository.sendCode(email.trim(), "register")
                                    challenge = result.challengeId; countdown = result.retryAfter; code = ""
                                }
                            }
                        },
                        onVerify = {
                            run {
                                val verified = repository.verifyCode(challenge, code)
                                proof = verified.proof
                                proofExpiresAtMillis = if (verified.expiresIn > 0) {
                                    System.currentTimeMillis() + (verified.expiresIn * 1000L)
                                } else 0L
                                verifiedEmail = email.trim()
                            }
                        },
                        onCreate = {
                            val activeProof = proof.takeIf { proofExpiresAtMillis == 0L || System.currentTimeMillis() < proofExpiresAtMillis }.orEmpty()
                            if (activeProof.isEmpty()) {
                                proof = ""; proofExpiresAtMillis = 0L; verifiedEmail = ""
                                notice = R.string.account_code_error
                            } else if (!AccountAuthValidation.registration(account.trim(), password, confirmation)) {
                                notice = R.string.account_fields_error
                            } else {
                                run {
                                    devices = repository.register(account.trim(), verifiedEmail, password, account.trim(), activeProof).devices
                                    navigate(AccountPage.RegisterAvatar)
                                }
                            }
                        }, onLogin = { navigate(AccountPage.Login) })
                }
                AccountPage.RegisterAvatar -> {
                    AccountAuthHeader(R.string.auth_avatar_title, R.string.auth_avatar_description, 3)
                    Column(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        val avatarLabel = stringResource(R.string.change_avatar)
                        Box(Modifier.size(116.dp).testTag("account-choose-avatar")
                            .semantics(mergeDescendants = true) { contentDescription = avatarLabel }
                            .clickable(enabled = !busy, role = Role.Button) {
                                chooseAvatar()
                            }, contentAlignment = Alignment.Center) {
                            AccountAvatar(Modifier.size(108.dp))
                            Surface(Modifier.align(Alignment.BottomEnd).size(32.dp), shape = CircleShape,
                                color = DswTheme.colors.brand, contentColor = DswTheme.colors.onBrand) {
                                Box(contentAlignment = Alignment.Center) { Icon(Icons.Outlined.PhotoCamera, null, Modifier.size(17.dp)) }
                            }
                        }
                        Text("@${credential?.username.orEmpty()}", fontSize = 17.sp, fontWeight = FontWeight.Medium)
                        Text(stringResource(R.string.auth_avatar_choose), color = DswTheme.colors.labelSecondary, style = MaterialTheme.typography.bodySmall)
                        Spacer(Modifier.height(8.dp))
                        AccountAuthButton(R.string.auth_finish, busy, "account-avatar-finish") { navigate(AccountPage.Home) }
                        TextButton(onClick = { navigate(AccountPage.Home) }, enabled = !busy, modifier = Modifier.testTag("account-avatar-skip")) {
                            Text(stringResource(R.string.auth_skip))
                        }
                        Text(stringResource(R.string.auth_avatar_later), color = DswTheme.colors.labelSecondary, style = MaterialTheme.typography.bodySmall)
                    }
                    AccountAuthFooter()
                }
                AccountPage.Reset, AccountPage.Email, AccountPage.Verify -> {
                    val purpose = when (page) {
                        AccountPage.Reset -> "reset"
                        AccountPage.Email -> "email"
                        else -> "verify"
                    }
                    AccountField(R.string.account_email, email, {
                        email = it; proof = ""; challenge = ""; verifiedEmail = ""
                    }, busy || page == AccountPage.Verify || proof.isNotEmpty(), KeyboardType.Email)
                    if (proof.isEmpty()) {
                        Button(onClick = { run {
                            val result = repository.sendCode(email, purpose)
                            challenge = result.challengeId; countdown = result.retryAfter; code = ""
                            notice = if (page == AccountPage.Reset) R.string.account_recovery_sent else R.string.account_code_sent
                        } }, enabled = !busy && countdown == 0 && email.isNotBlank(), modifier = Modifier.testTag("account-send-code")) {
                            Text(if (countdown > 0) stringResource(R.string.account_resend_seconds, countdown) else stringResource(R.string.account_send_code))
                        }
                        if (challenge.isNotEmpty()) {
                            AccountField(R.string.account_code, code, { code = it.filter(Char::isDigit).take(6) }, busy, KeyboardType.Number)
                            Button(onClick = { run {
                                proof = repository.verifyCode(challenge, code).proof; verifiedEmail = email
                                if (page == AccountPage.Verify) {
                                    repository.verifyEmail(proof); navigate(AccountPage.Security)
                                }
                            } }, enabled = !busy && code.length == 6, modifier = Modifier.testTag("account-verify-code")) { Text(stringResource(R.string.account_verify_email)) }
                        }
                    } else {
                        Text(stringResource(R.string.account_email_verified), color = MaterialTheme.colorScheme.primary)
                        AccountPassword(if (page == AccountPage.Email) R.string.account_password else R.string.account_new_password,
                            password, { password = it }, busy)
                        if (page != AccountPage.Email) AccountPassword(R.string.account_confirm_password, confirmation, { confirmation = it }, busy)
                        Button(onClick = { run {
                            when (page) {
                                AccountPage.Reset -> {
                                    repository.resetPassword(verifiedEmail, password, proof)
                                    navigate(AccountPage.Login); notice = R.string.account_password_updated
                                }
                                AccountPage.Email -> {
                                    repository.changeEmail(verifiedEmail, password, proof); navigate(AccountPage.Security)
                                }
                                else -> Unit
                            }
                        } }, enabled = !busy && password.isNotBlank() &&
                            (page == AccountPage.Email || password == confirmation), modifier = Modifier.fillMaxWidth().testTag("account-submit")) {
                            Text(stringResource(R.string.confirm))
                        }
                    }
                }
                AccountPage.Profile -> {
                    AccountAvatar(Modifier.size(80.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { chooseAvatar() }, enabled = !busy) {
                            Text(stringResource(R.string.change_avatar))
                        }
                        if (user?.hasAvatar == true) TextButton(onClick = { run { repository.removeAvatar() } }, enabled = !busy) {
                            Text(stringResource(R.string.account_remove_avatar))
                        }
                    }
                    Text("@${credential?.username.orEmpty()}")
                    Text(stringResource(R.string.account_id, credential?.userId.orEmpty()), style = MaterialTheme.typography.bodySmall)
                    AccountField(R.string.account_nickname, nickname, { nickname = it.take(80) }, busy)
                    OutlinedTextField(bio, { bio = it.take(500) }, Modifier.fillMaxWidth(), enabled = !busy,
                        label = { Text(stringResource(R.string.account_bio)) }, minLines = 3)
                    Button(onClick = { run {
                        repository.updateProfile(user?.email.orEmpty(), nickname, bio); navigate(AccountPage.Home)
                    } }, enabled = !busy && user != null) { Text(stringResource(R.string.account_save)) }
                }
                AccountPage.Security -> {
                    Text(user?.email.orEmpty())
                    Text(stringResource(if (user?.emailVerified == true) R.string.account_email_verified else R.string.account_email_unverified))
                    if (user?.emailVerified != true) AccountLink(R.string.account_verify_email, Icons.Outlined.MarkEmailRead, !busy) { navigate(AccountPage.Verify) }
                    AccountLink(R.string.account_change_email, Icons.Outlined.Email, !busy) { navigate(AccountPage.Email) }
                    AccountLink(R.string.account_change_password, Icons.Outlined.Lock, !busy) { navigate(AccountPage.Password) }
                    AccountLink(R.string.account_delete, Icons.Outlined.DeleteForever, !busy) { navigate(AccountPage.Delete) }
                }
                AccountPage.Password -> {
                    AccountPassword(R.string.account_current_password, currentPassword, { currentPassword = it }, busy)
                    AccountPassword(R.string.account_new_password, password, { password = it }, busy)
                    AccountPassword(R.string.account_confirm_password, confirmation, { confirmation = it }, busy)
                    Button(onClick = { run {
                        repository.changePassword(currentPassword, password); devices = emptyList()
                        navigate(AccountPage.Login); notice = R.string.account_password_updated
                    } }, enabled = !busy && password.isNotBlank() && currentPassword.isNotBlank() && password == confirmation) {
                        Text(stringResource(R.string.account_change_password))
                    }
                }
                AccountPage.Delete -> {
                    Text(stringResource(R.string.account_delete_warning))
                    AccountPassword(R.string.account_password, password, { password = it }, busy)
                    var confirmed by remember { mutableStateOf(false) }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(confirmed, { confirmed = it }, enabled = !busy)
                        Text(stringResource(R.string.account_delete_confirm), Modifier.weight(1f))
                    }
                    Button(onClick = { run {
                        repository.deleteAccount(password); devices = emptyList(); navigate(AccountPage.Login)
                    } }, enabled = !busy && password.isNotBlank() && confirmed,
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)) {
                        Text(stringResource(R.string.account_delete))
                    }
                }
                AccountPage.Devices -> {
                    AccountQrScannerButton(repository, enabled = !busy && user?.emailVerified == true,
                        onSignedIn = {
                            // QR approval has already succeeded. A stale or unavailable devices
                            // refresh must not make that successful approval look like a failure.
                            scope.launch {
                                try { devices = repository.overview().devices }
                                catch (failure: CancellationException) { throw failure }
                                catch (_: Exception) { /* keep the list already on screen */ }
                            }
                        })
                    if (user?.emailVerified != true) Text(stringResource(R.string.account_email_unverified))
                    else if (devices.isEmpty()) Text(stringResource(R.string.account_no_devices))
                    devices.forEach { device ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Icon(if (device.kind == "pc") Icons.Outlined.Computer else Icons.Outlined.PhoneAndroid, null)
                            Column(Modifier.weight(1f)) {
                                Text(device.name)
                                Text(if (device.id == credential?.deviceId) stringResource(R.string.account_current_device)
                                    else stringResource(R.string.account_registered_device), style = MaterialTheme.typography.bodySmall)
                            }
                            IconButton(onClick = { selectedDevice = device }, enabled = !busy) {
                                Icon(Icons.Outlined.DeleteForever, stringResource(R.string.account_remove_device, device.name))
                            }
                        }
                    }
                }
            }
        }
    }
    }
    selectedDevice?.let { device ->
        AlertDialog(onDismissRequest = { selectedDevice = null },
            title = { Text(stringResource(R.string.account_remove_device, device.name)) },
            text = { Text(stringResource(R.string.account_remove_device_warning)) },
            confirmButton = { TextButton(onClick = { selectedDevice = null; run {
                devices = repository.removeDevice(device.id)?.devices.orEmpty()
            } }) { Text(stringResource(R.string.confirm)) } },
            dismissButton = { TextButton(onClick = { selectedDevice = null }) { Text(stringResource(R.string.cancel)) } })
    }
}

@Composable
private fun AccountField(label: Int, value: String, change: (String) -> Unit, disabled: Boolean, keyboard: KeyboardType = KeyboardType.Text) {
    OutlinedTextField(value, change, Modifier.fillMaxWidth().testTag("account-field-$label"), enabled = !disabled, label = { Text(stringResource(label)) },
        singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = keyboard))
}

@Composable
private fun AccountPassword(label: Int, value: String, change: (String) -> Unit, disabled: Boolean) {
    var visible by remember { mutableStateOf(false) }
    OutlinedTextField(value, change, Modifier.fillMaxWidth().testTag("account-field-$label"), enabled = !disabled, label = { Text(stringResource(label)) },
        singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        trailingIcon = { IconButton(onClick = { visible = !visible }) {
            Icon(if (visible) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                stringResource(if (visible) R.string.account_hide_password else R.string.account_show_password))
        } })
}

@Composable
private fun AccountLink(label: Int, icon: androidx.compose.ui.graphics.vector.ImageVector, enabled: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable(enabled = enabled, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(icon, null)
        Text(stringResource(label), Modifier.weight(1f))
        Icon(Icons.Outlined.ChevronRight, null)
    }
    HorizontalDivider()
}

private fun accountError(error: Exception): Int = when ((error as? AccountHttpException)?.errorCode) {
    "code_invalid", "verification_required" -> R.string.account_code_error
    "authentication_failed", "authentication_required", "refresh_expired", "password_incorrect" -> R.string.account_auth_error
    "account_exists" -> R.string.account_exists_error
    "username_invalid", "email_invalid", "password_invalid", "field_invalid" -> R.string.account_fields_error
    "rate_limited", "code_rate_limited", "login_locked" -> R.string.account_rate_error
    "mail_unavailable" -> R.string.account_mail_error
    "avatar_invalid", "avatar_too_large" -> R.string.avatar_crop_error
    "request_too_large" -> R.string.account_avatar_too_large
    "email_unverified" -> R.string.account_email_unverified
    else -> R.string.account_network_error
}
