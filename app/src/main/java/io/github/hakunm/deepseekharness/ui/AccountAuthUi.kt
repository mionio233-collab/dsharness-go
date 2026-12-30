package io.github.hakunm.deepseekharness.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.Laptop
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.hakunm.deepseekharness.R
import io.github.hakunm.deepseekharness.ui.theme.DswTheme

@Composable
internal fun AccountAuthHeader(title: Int, description: Int, step: Int? = null) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.padding(top = 8.dp, bottom = 16.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            GoBrandMark(Modifier.size(42.dp))
            GoBrandTitle()
        }
        Text(stringResource(title), style = MaterialTheme.typography.headlineMedium,
            fontSize = 28.sp, lineHeight = 36.sp, fontWeight = FontWeight.SemiBold)
        Text(stringResource(description), color = DswTheme.colors.labelSecondary,
            style = MaterialTheme.typography.bodyMedium)
        if (step != null) {
            Row(Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(R.string.auth_step_email, R.string.auth_step_account, R.string.auth_step_avatar).forEachIndexed { index, label ->
                    val selected = step == index + 1
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Surface(Modifier.size(24.dp), shape = CircleShape,
                            color = if (selected) DswTheme.colors.brand else DswTheme.colors.bgModule,
                            contentColor = if (selected) DswTheme.colors.onBrand else DswTheme.colors.labelSecondary) {
                            Box(contentAlignment = Alignment.Center) { Text("${index + 1}", fontSize = 12.sp, fontWeight = FontWeight.Medium) }
                        }
                        Text(stringResource(label), fontSize = 12.sp, lineHeight = 18.sp,
                            textAlign = TextAlign.Center, color = if (selected) DswTheme.colors.labelPrimary else DswTheme.colors.labelSecondary)
                    }
                }
            }
        } else Spacer(Modifier.height(6.dp))
    }
}

@Composable
internal fun AccountAuthFooter() {
    Column(Modifier.fillMaxWidth().padding(top = 26.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        HorizontalDivider(color = DswTheme.colors.borderL2)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
            Icon(Icons.Outlined.Laptop, null, Modifier.size(16.dp), tint = DswTheme.colors.labelSecondary)
            Text(stringResource(R.string.auth_footer), style = MaterialTheme.typography.bodySmall, color = DswTheme.colors.labelSecondary)
        }
    }
}

@Composable
internal fun AccountAuthButton(label: Int, busy: Boolean, tag: String, onClick: () -> Unit) {
    io.github.hakunm.deepseekharness.ui.glass.DswGlassButton(
        onClick = onClick,
        enabled = !busy,
        variant = io.github.hakunm.deepseekharness.shared.design.GlassVariant.TINTED,
        cornerRadius = 16.dp,
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag(tag),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 14.dp),
    ) {
        Text(stringResource(label), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
        Icon(Icons.AutoMirrored.Outlined.ArrowForward, null, Modifier.size(18.dp))
    }
}

@Composable
private fun AccountAuthField(label: Int, value: String, onChange: (String) -> Unit, busy: Boolean,
    placeholder: Int = label, password: Boolean = false, error: Int? = null, hint: Int? = null,
    keyboard: KeyboardType = KeyboardType.Text, done: (() -> Unit)? = null, action: (@Composable () -> Unit)? = null,
    endAction: (@Composable () -> Unit)? = null) {
    var visible by remember(label) { mutableStateOf(false) }
    LaunchedEffect(value.isEmpty()) { if (value.isEmpty()) visible = false }
    val colors = DswTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 24.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(label), Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
            action?.invoke()
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(value, onChange, modifier = Modifier.weight(1f).heightIn(min = 54.dp).testTag("account-field-$label"),
            enabled = !busy, singleLine = true, shape = RoundedCornerShape(13.dp),
            placeholder = { Text(stringResource(placeholder), style = MaterialTheme.typography.bodyMedium) },
            textStyle = MaterialTheme.typography.bodyLarge.copy(fontSize = 16.sp), isError = error != null,
            visualTransformation = if (password && !visible) PasswordVisualTransformation() else VisualTransformation.None,
            keyboardOptions = KeyboardOptions(keyboardType = if (password) KeyboardType.Password else keyboard,
                imeAction = if (done != null) ImeAction.Done else ImeAction.Next),
            keyboardActions = KeyboardActions(onDone = { if (!busy) done?.invoke() }),
            trailingIcon = if (password) { {
                IconButton(onClick = { visible = !visible }, enabled = !busy, modifier = Modifier.size(48.dp)) {
                    Icon(if (visible) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                        stringResource(if (visible) R.string.account_hide_password else R.string.account_show_password),
                        Modifier.size(21.dp), tint = colors.labelSecondary)
                }
            } } else null,
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = if (colors.isLight) androidx.compose.ui.graphics.Color.White.copy(alpha = 0.78f) else androidx.compose.ui.graphics.Color.White.copy(alpha = 0.08f),
                unfocusedContainerColor = if (colors.isLight) androidx.compose.ui.graphics.Color.White.copy(alpha = 0.64f) else androidx.compose.ui.graphics.Color.White.copy(alpha = 0.06f),
                disabledContainerColor = colors.bgModule,
                focusedBorderColor = colors.accent,
                unfocusedBorderColor = colors.borderL3))
        endAction?.invoke()
        }
        val supporting = error ?: hint
        if (supporting != null) Text(stringResource(supporting), style = MaterialTheme.typography.bodySmall,
            color = if (error != null) MaterialTheme.colorScheme.error else colors.labelSecondary)
    }
}

@Composable
internal fun AccountLoginContent(account: String, password: String, busy: Boolean,
    onAccount: (String) -> Unit, onPassword: (String) -> Unit, onLogin: () -> Unit,
    onRegister: () -> Unit, onForgot: () -> Unit) {
    var submitted by remember { mutableStateOf(false) }
    fun submit() { if (!busy) { submitted = true; if (account.isNotBlank() && password.isNotEmpty()) onLogin() } }
    AccountAuthHeader(R.string.auth_welcome, R.string.auth_tagline)
    AccountAuthField(R.string.account_username_or_email, account, onAccount, busy,
        placeholder = R.string.auth_account_placeholder, error = if (submitted && account.isBlank()) R.string.auth_account_required else null)
    AccountAuthField(R.string.account_password, password, onPassword, busy, password = true, done = ::submit,
        placeholder = R.string.auth_password_placeholder, error = if (submitted && password.isEmpty()) R.string.auth_password_required else null,
        action = { TextButton(onClick = onForgot, enabled = !busy, contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp)) {
            Text(stringResource(R.string.account_forgot_password), style = MaterialTheme.typography.labelMedium)
        } })
    Spacer(Modifier.height(2.dp))
    AccountAuthButton(R.string.account_login, busy, "account-login", ::submit)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
        Text(stringResource(R.string.auth_no_account), style = MaterialTheme.typography.bodySmall, color = DswTheme.colors.labelSecondary)
        TextButton(onClick = onRegister, enabled = !busy, modifier = Modifier.testTag("account-open-register")) { Text(stringResource(R.string.account_register)) }
    }
    AccountAuthFooter()
}

internal data class RegistrationDraft(val email: String, val code: String, val username: String,
    val password: String, val confirmation: String, val verified: Boolean, val codeSent: Boolean, val countdown: Int)

@Composable
internal fun AccountRegistrationContent(draft: RegistrationDraft, busy: Boolean,
    onEmail: (String) -> Unit, onCode: (String) -> Unit, onUsername: (String) -> Unit,
    onPassword: (String) -> Unit, onConfirmation: (String) -> Unit,
    onSend: () -> Unit, onVerify: () -> Unit, onCreate: () -> Unit, onLogin: () -> Unit) {
    var submitted by remember(draft.verified) { mutableStateOf(false) }
    var sendAttempt by remember { mutableStateOf(false) }
    fun submit() {
        if (busy) return
        submitted = true
        if (draft.verified) {
            if (AccountAuthValidation.registration(draft.username, draft.password, draft.confirmation)) onCreate()
        } else if (AccountAuthValidation.email(draft.email) && draft.codeSent && AccountAuthValidation.code(draft.code)) onVerify()
    }
    AccountAuthHeader(if (draft.verified) R.string.auth_setup_title else R.string.auth_register_title,
        if (draft.verified) R.string.auth_setup_description else R.string.auth_register_description, if (draft.verified) 2 else 1)
    if (!draft.verified) {
        AccountAuthField(R.string.account_email, draft.email, onEmail, busy, placeholder = R.string.auth_email_placeholder,
            keyboard = KeyboardType.Email, error = if ((submitted || sendAttempt) && !AccountAuthValidation.email(draft.email)) R.string.auth_email_invalid else null)
        AccountAuthField(R.string.account_code, draft.code, onCode, busy, placeholder = R.string.auth_code_placeholder,
            keyboard = KeyboardType.Number, done = ::submit,
            error = if (submitted && !draft.codeSent) R.string.auth_code_required else if (submitted && !AccountAuthValidation.code(draft.code)) R.string.account_code_error else null,
            hint = if (draft.codeSent) R.string.account_code_sent else R.string.auth_code_hint,
            endAction = {
                OutlinedButton(onClick = { sendAttempt = true; if (AccountAuthValidation.email(draft.email)) onSend() },
                    enabled = !busy && draft.countdown == 0, modifier = Modifier.heightIn(min = 54.dp).testTag("account-send-code"),
                    shape = RoundedCornerShape(10.dp), contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    border = BorderStroke(1.dp, DswTheme.colors.borderL3)) {
                    Text(if (draft.countdown > 0) stringResource(R.string.auth_resend_short, draft.countdown) else stringResource(R.string.account_send_code), style = MaterialTheme.typography.labelMedium)
                }
            })
        AccountAuthButton(R.string.auth_verify_continue, busy, "account-verify-code", ::submit)
    } else {
        AccountAuthField(R.string.account_username, draft.username, onUsername, busy, placeholder = R.string.auth_username_placeholder,
            hint = R.string.auth_username_hint, error = if (submitted && !AccountAuthValidation.username(draft.username)) R.string.auth_username_hint else null)
        AccountAuthField(R.string.account_new_password, draft.password, onPassword, busy, password = true,
            placeholder = R.string.auth_password_placeholder, hint = R.string.auth_password_hint,
            error = if (submitted && !AccountAuthValidation.password(draft.password)) R.string.auth_password_hint else null)
        AccountAuthField(R.string.account_confirm_password, draft.confirmation, onConfirmation, busy, password = true,
            placeholder = R.string.auth_confirm_placeholder, done = ::submit,
            error = if (submitted && draft.confirmation != draft.password) R.string.auth_password_mismatch else null)
        AccountAuthButton(R.string.auth_create_account, busy, "account-submit", ::submit)
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
        Text(stringResource(R.string.auth_have_account), style = MaterialTheme.typography.bodySmall, color = DswTheme.colors.labelSecondary)
        TextButton(onClick = onLogin, enabled = !busy) { Text(stringResource(R.string.auth_back_login)) }
    }
    AccountAuthFooter()
}
