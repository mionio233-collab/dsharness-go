package io.github.hakunm.deepseekharness.data

import android.content.Context
import android.util.Base64
import androidx.core.content.edit
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

interface AccountCredentialStore {
    fun load(): AccountCredential?
    fun save(credential: AccountCredential)
    fun clear()
    fun installationId(): String
}

class AccountStore(context: Context) : AccountCredentialStore {
    private val preferences = context.getSharedPreferences("dsh_account", Context.MODE_PRIVATE)
    init {
        val loaded = load()
        current.value = loaded
        if (loaded != null && authState.value == AccountAuthState.SignedOut) {
            authState.value = AccountAuthState.Restoring
        } else if (loaded == null && authState.value != AccountAuthState.ExpiredReauthRequired) {
            authState.value = AccountAuthState.SignedOut
        }
    }

    override fun installationId(): String {
        preferences.getString("installation_id", null)?.let { return it }
        return java.util.UUID.randomUUID().toString().also { id -> preferences.edit(commit = true) { putString("installation_id", id) } }
    }

    override fun save(credential: AccountCredential) {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val encrypted = cipher.doFinal(kotlinx.serialization.json.Json.encodeToString(AccountCredential.serializer(), credential).toByteArray())
        check(preferences.edit().apply {
            putString("iv", Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
            putString("ciphertext", Base64.encodeToString(encrypted, Base64.NO_WRAP))
        }.commit())
        current.value = credential
    }

    override fun load(): AccountCredential? {
        return runCatching {
            val iv = preferences.getString("iv", null)?.let { Base64.decode(it, Base64.NO_WRAP) } ?: return null
            val ciphertext = preferences.getString("ciphertext", null)?.let { Base64.decode(it, Base64.NO_WRAP) } ?: return null
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
            kotlinx.serialization.json.Json.decodeFromString(
                AccountCredential.serializer(),
                cipher.doFinal(ciphertext).toString(Charsets.UTF_8),
            )
        }.getOrNull()
    }

    override fun clear() {
        check(preferences.edit().remove("iv").remove("ciphertext").commit())
        current.value = null
        AccountAvatarCache.clear()
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance("AES", "AndroidKeyStore").run {
            init(
                android.security.keystore.KeyGenParameterSpec.Builder(
                    KEY_ALIAS,
                    android.security.keystore.KeyProperties.PURPOSE_ENCRYPT or android.security.keystore.KeyProperties.PURPOSE_DECRYPT,
                ).setBlockModes(android.security.keystore.KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(android.security.keystore.KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .setRandomizedEncryptionRequired(true)
                    .build(),
            )
            generateKey()
        }
    }

    companion object {
        val current = kotlinx.coroutines.flow.MutableStateFlow<AccountCredential?>(null)
        val authState = kotlinx.coroutines.flow.MutableStateFlow(AccountAuthState.SignedOut)
        val expiredHint = kotlinx.coroutines.flow.MutableStateFlow<AccountDisplayHint?>(null)
        val authGeneration = java.util.concurrent.atomic.AtomicLong(0L)
        val tokenVersion = java.util.concurrent.atomic.AtomicLong(0L)

        val hasUsableSession: Boolean
            get() = current.value != null && authState.value == AccountAuthState.Authenticated

        fun markAuthenticated(credential: AccountCredential) {
            current.value = credential
            expiredHint.value = null
            authState.value = AccountAuthState.Authenticated
        }

        fun markOfflineUnverified() {
            if (current.value != null && authState.value != AccountAuthState.ExpiredReauthRequired) {
                authState.value = AccountAuthState.OfflineUnverified
            }
        }

        fun markExpired(oldCredential: AccountCredential?) {
            authGeneration.incrementAndGet()
            tokenVersion.incrementAndGet()
            if (oldCredential != null) {
                expiredHint.value = AccountDisplayHint(
                    serverUrl = oldCredential.serverUrl,
                    userId = oldCredential.userId,
                    username = oldCredential.username,
                    nickname = oldCredential.user?.nickname?.ifBlank { oldCredential.username } ?: oldCredential.username,
                    email = oldCredential.user?.email.orEmpty(),
                )
            }
            current.value = null
            AccountAvatarCache.clear()
            authState.value = AccountAuthState.ExpiredReauthRequired
        }

        fun markSignedOut() {
            authGeneration.incrementAndGet()
            tokenVersion.incrementAndGet()
            expiredHint.value = null
            current.value = null
            AccountAvatarCache.clear()
            authState.value = AccountAuthState.SignedOut
        }

        const val KEY_ALIAS = "dsharness-go-account-v1"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}
