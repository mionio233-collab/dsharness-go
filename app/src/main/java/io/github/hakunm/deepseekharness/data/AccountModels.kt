package io.github.hakunm.deepseekharness.data

import kotlinx.serialization.Serializable

/** Account device label: the phone model (e.g. V2118A) beats a generic app name. */
internal fun androidDeviceLabel(): String =
    android.os.Build.MODEL?.trim()?.takeIf(String::isNotEmpty) ?: "Android"

@Serializable
data class AccountCredential(
    val serverUrl: String,
    val accessToken: String,
    val refreshToken: String,
    val userId: String,
    val username: String,
    val deviceId: String,
    val user: AccountUser? = null,
)

@Serializable
data class AccountUser(
    val id: String,
    val username: String,
    val email: String,
    val nickname: String,
    val bio: String,
    val createdAt: Long,
    val updatedAt: Long,
    val emailVerified: Boolean = false,
    val hasAvatar: Boolean = false,
    val avatarVersion: String = "",
)

@Serializable
data class AccountChallenge(val challengeId: String, val retryAfter: Int)

@Serializable
data class AccountProof(val proof: String, val expiresIn: Int)

@Serializable
data class AccountDevice(
    val id: String,
    val kind: String,
    val name: String,
    val platform: String,
    val createdAt: Long,
    val lastSeenAt: Long,
    val online: Boolean = false,
    val remote: AccountRemoteComputer? = null,
)

@Serializable
data class AccountRemoteComputer(val origin: String, val instanceId: String, val ca: String)

@Serializable
data class AccountRelayTarget(val serverUrl: String, val computerId: String, val accountUserId: String)

@Serializable
data class AccountSession(
    val user: AccountUser,
    val accessToken: String,
    val refreshToken: String,
    val device: AccountDevice,
)

/** Unified single-source-of-truth login state mirroring iOS `AccountAuthState`. */
enum class AccountAuthState {
    SignedOut,
    Restoring,
    Authenticated,
    OfflineUnverified,
    ExpiredReauthRequired,
}

/** Display-only hint retained after session expiry so UI can show re-login banner & pre-fill username without granting session capability. */
@Serializable
data class AccountDisplayHint(
    val serverUrl: String,
    val userId: String,
    val username: String,
    val nickname: String,
    val email: String = "",
)

@Serializable
data class AccountResponse<T>(
    val user: T? = null,
)
