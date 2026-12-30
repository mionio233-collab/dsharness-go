package io.github.hakunm.deepseekharness.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Only server-confirmed uploads are displayed optimistically, scoped to account and version. */
internal data class ConfirmedAccountAvatar(
    val serverUrl: String,
    val userId: String,
    val version: String,
    val bytes: ByteArray,
) {
    fun matches(credential: AccountCredential?): Boolean = credential?.user?.hasAvatar == true &&
        serverUrl == credential.serverUrl && userId == credential.userId && version == credential.user.avatarVersion
}

internal object AccountAvatarCache {
    private val mutable = MutableStateFlow<ConfirmedAccountAvatar?>(null)
    val current = mutable.asStateFlow()

    fun uploaded(credential: AccountCredential, bytes: ByteArray) {
        mutable.value = ConfirmedAccountAvatar(credential.serverUrl, credential.userId,
            credential.user?.avatarVersion.orEmpty(), bytes.copyOf())
    }

    fun clear() { mutable.value = null }
}
