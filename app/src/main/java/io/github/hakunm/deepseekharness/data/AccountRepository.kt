package io.github.hakunm.deepseekharness.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException

data class AccountOverview(val credential: AccountCredential, val user: AccountUser, val devices: List<AccountDevice>)

/**
 * Hardened AccountRepository mirroring iOS `AccountClient.swift` + `AppStore+Account.swift` (Round-3 P1-2):
 * - Single-flight token refresh under `refreshMutex` (NEVER blocks `logout()` behind a slow 15s profile/device call).
 * - Monotonic `authGeneration` + `tokenVersion` guards so a slow V1 request NEVER overwrites a rotated V2 token and a late pre-logout completion NEVER resurrects a signed-out/expired session.
 * - Explicit 401/403 auth rejection handling on BOTH refresh AND post-refresh retry transitions cleanly to `AccountAuthState.ExpiredReauthRequired` with `AccountDisplayHint`.
 * - 240s cached + single-flight `freshRelayCredential(forceRefresh)` for AccountRelayProxy without stale credential fallback.
 */
class AccountRepository(
    private val client: AccountClient,
    private val store: AccountCredentialStore,
    private val server: String = AccountClient.DEFAULT_SERVER,
) {
    suspend fun login(account: String, password: String) = login(server, account, password)
    suspend fun register(username: String, email: String, password: String, nickname: String, proof: String) =
        register(server, username, email, password, nickname, proof)

    suspend fun login(server: String, account: String, password: String): AccountOverview =
        withContext(NonCancellable + Dispatchers.IO) {
            val session = client.login(server, account, password, androidDeviceLabel(), store.installationId())
            val gen = synchronized(credentialCommitLock) {
                val nextGen = AccountStore.authGeneration.incrementAndGet()
                commitSession(server, session, expectedGen = nextGen, forceNewSession = true)
                nextGen
            }
            overviewForGeneration(gen)
        }

    suspend fun register(
        server: String,
        username: String,
        email: String,
        password: String,
        nickname: String,
        proof: String = "",
    ): AccountOverview = withContext(NonCancellable + Dispatchers.IO) {
        val session = client.register(server, username, email, password, nickname, store.installationId(), proof)
        val gen = synchronized(credentialCommitLock) {
            val nextGen = AccountStore.authGeneration.incrementAndGet()
            commitSession(server, session, expectedGen = nextGen, forceNewSession = true)
            nextGen
        }
        overviewForGeneration(gen)
    }

    suspend fun overview(): AccountOverview = withContext(Dispatchers.IO) {
        val gen = AccountStore.authGeneration.get()
        overviewForGeneration(gen)
    }

    /**
     * Single-flight startup & foreground session verification (also covers phone-only signed-in accounts).
     * Returns true iff verified authenticated; transitions to `OfflineUnverified` on transient network/5xx errors
     * and `ExpiredReauthRequired` on explicit auth rejection.
     */
    suspend fun verifySession(): Boolean = withContext(Dispatchers.IO) {
        if (store.load() == null) {
            if (AccountStore.authState.value != AccountAuthState.ExpiredReauthRequired) {
                AccountStore.authState.value = AccountAuthState.SignedOut
            }
            return@withContext false
        }
        verifyMutex.withLock {
            val gen = AccountStore.authGeneration.get()
            if (store.load() == null) return@withLock false
            try {
                refreshProfile(gen)
                val latest = store.load()
                if (latest != null && AccountStore.authGeneration.get() == gen) {
                    AccountStore.markAuthenticated(latest)
                    true
                } else {
                    false
                }
            } catch (e: AccountHttpException) {
                if (e.isExplicitAuthRejection) {
                    false
                } else {
                    // 429 / 5xx -> keep credential for retry
                    if (AccountStore.authGeneration.get() == gen) AccountStore.markOfflineUnverified()
                    false
                }
            } catch (_: IOException) {
                if (AccountStore.authGeneration.get() == gen) AccountStore.markOfflineUnverified()
                false
            } catch (_: Exception) {
                false
            }
        }
    }

    suspend fun remoteComputers(): List<AccountDevice> = withContext(Dispatchers.IO) {
        val gen = AccountStore.authGeneration.get()
        refreshProfile(gen)
        authorized(gen) { client.devices(it) }.filter { it.kind == "pc" }
    }

    suspend fun previewQrLogin(payload: String): AccountQrApproval {
        val qr = AccountLoginQr.parse(payload)
        val gen = AccountStore.authGeneration.get()
        return authorized(gen) { credential ->
            checkQrAccount(credential, qr)
            AccountQrApproval(qr, client.previewQrLogin(credential, qr), credential.userId, credential.deviceId)
        }
    }

    suspend fun confirmQrLogin(approval: AccountQrApproval, approve: Boolean) {
        val gen = AccountStore.authGeneration.get()
        authorized(gen) { credential ->
            checkQrAccount(credential, approval.request)
            if (credential.userId != approval.userId || credential.deviceId != approval.deviceId) {
                throw AccountHttpException(409, "qr_account_changed")
            }
            client.confirmQrLogin(credential, approval.request, approve)
        }
    }

    private fun checkQrAccount(credential: AccountCredential, qr: AccountLoginQr) {
        if (AccountClient.normalizeServerUrl(credential.serverUrl) != qr.serverUrl) {
            throw AccountHttpException(400, "qr_server_mismatch")
        }
    }

    /**
     * 240s cached + single-flight relay credential fetch; returns null on failure/expiry (never falls back to stale token).
     */
    suspend fun freshRelayCredential(forceRefresh: Boolean = false): AccountCredential? = withContext(Dispatchers.IO) {
        val gen = AccountStore.authGeneration.get()
        val stored = store.load() ?: return@withContext null
        val now = System.currentTimeMillis()
        if (!forceRefresh) {
            val cached = synchronized(relayCacheLock) {
                relayCache?.takeIf {
                    it.generation == gen &&
                        it.credential.userId == stored.userId &&
                        it.credential.accessToken == stored.accessToken &&
                        (now - it.verifiedAtMs) < RELAY_CACHE_TTL_MS &&
                        it.credential.user?.emailVerified == true
                }
            }
            if (cached != null) return@withContext cached.credential
        }
        relayMutex.withLock {
            val currentGen = AccountStore.authGeneration.get()
            if (currentGen != gen) return@withLock null
            val currentStored = store.load() ?: return@withLock null
            if (!forceRefresh) {
                val rechecked = synchronized(relayCacheLock) {
                    relayCache?.takeIf {
                        it.generation == currentGen &&
                            it.credential.userId == currentStored.userId &&
                            it.credential.accessToken == currentStored.accessToken &&
                            (System.currentTimeMillis() - it.verifiedAtMs) < RELAY_CACHE_TTL_MS &&
                            it.credential.user?.emailVerified == true
                    }
                }
                if (rechecked != null) return@withLock rechecked.credential
            }
            try {
                val user = refreshProfile(currentGen)
                if (!user.emailVerified) return@withLock null
                val latest = store.load()?.takeIf { AccountStore.authGeneration.get() == currentGen } ?: return@withLock null
                synchronized(relayCacheLock) {
                    relayCache = CachedRelayEntry(currentGen, latest, System.currentTimeMillis())
                }
                latest
            } catch (e: AccountHttpException) {
                if (!e.isExplicitAuthRejection && AccountStore.authGeneration.get() == currentGen) {
                    AccountStore.markOfflineUnverified()
                }
                null
            } catch (_: IOException) {
                if (AccountStore.authGeneration.get() == currentGen) AccountStore.markOfflineUnverified()
                null
            } catch (_: Exception) {
                null
            }
        }
    }

    suspend fun relayCredential(): AccountCredential = withContext(Dispatchers.IO) {
        val gen = AccountStore.authGeneration.get()
        val user = refreshProfile(gen)
        check(user.emailVerified) { "请先验证账号邮箱" }
        val latest = requireNotNull(store.load())
        synchronized(relayCacheLock) {
            relayCache = CachedRelayEntry(gen, latest, System.currentTimeMillis())
        }
        latest
    }

    suspend fun sendCode(email: String, purpose: String): AccountChallenge {
        val gen = AccountStore.authGeneration.get()
        return if (purpose == "verify" || purpose == "email") {
            authorized(gen) { client.sendCode(email, purpose, it) }
        } else {
            client.sendCode(email, purpose, server = server)
        }
    }

    suspend fun verifyCode(challenge: String, code: String): AccountProof =
        client.verifyCode(challenge, code, store.load()?.serverUrl ?: server)

    suspend fun resetPassword(email: String, password: String, proof: String) {
        client.resetPassword(email, password, proof, server)
    }

    suspend fun verifyEmail(proof: String): AccountOverview {
        val gen = AccountStore.authGeneration.get()
        authorized(gen) { client.verifyEmail(it, proof) }
        return overviewForGeneration(gen)
    }

    suspend fun changeEmail(email: String, password: String, proof: String): AccountOverview {
        val gen = AccountStore.authGeneration.get()
        authorized(gen) { client.changeEmail(it, email, password, proof) }
        return overviewForGeneration(gen)
    }

    suspend fun changePassword(current: String, password: String) = withContext(NonCancellable + Dispatchers.IO) {
        val gen = AccountStore.authGeneration.get()
        authorized(gen) { client.changePassword(it, current, password) }
        clearAllOnSignOut()
    }

    suspend fun deleteAccount(password: String) = withContext(NonCancellable + Dispatchers.IO) {
        val gen = AccountStore.authGeneration.get()
        authorized(gen) { client.deleteAccount(it, password) }
        clearAllOnSignOut()
    }

    suspend fun uploadAvatar(bytes: ByteArray): AccountUser = withContext(NonCancellable + Dispatchers.IO) {
        val gen = AccountStore.authGeneration.get()
        val user = saveMergedProfile(authorized(gen) { client.uploadAvatar(it, bytes) }, expectedGen = gen, errorCode = "avatar_account_changed")
        store.load()?.takeIf { AccountStore.authGeneration.get() == gen }?.let { AccountAvatarCache.uploaded(it, bytes) }
        user
    }

    suspend fun removeAvatar(): AccountUser = withContext(NonCancellable + Dispatchers.IO) {
        val gen = AccountStore.authGeneration.get()
        val user = saveMergedProfile(authorized(gen) { client.removeAvatar(it) }, expectedGen = gen, errorCode = "avatar_account_changed")
        AccountAvatarCache.clear()
        user
    }

    suspend fun avatar(): ByteArray {
        val gen = AccountStore.authGeneration.get()
        return authorized(gen) { client.avatar(it) }
    }

    suspend fun updateProfile(email: String, nickname: String, bio: String): AccountOverview = withContext(Dispatchers.IO) {
        val gen = AccountStore.authGeneration.get()
        val updated = authorized(gen) { client.updateProfile(it, email, nickname, bio) }
        // Merge ONLY non-token profile fields onto the latest stored token (never regressing V2 back to V1!).
        saveMergedProfile(updated, expectedGen = gen, errorCode = "account_changed")
        overviewForGeneration(gen)
    }

    suspend fun removeDevice(id: String): AccountOverview? = withContext(Dispatchers.IO) {
        val gen = AccountStore.authGeneration.get()
        val current = requireNotNull(store.load())
        authorized(gen) { client.removeDevice(it, id) }
        if (current.deviceId == id) {
            clearAllOnSignOut()
            null
        } else {
            overviewForGeneration(gen)
        }
    }

    /** Immediately clears local credentials and bumps authGeneration without waiting on slow HTTP calls. */
    suspend fun logout() = withContext(NonCancellable + Dispatchers.IO) {
        val credential = synchronized(credentialCommitLock) {
            val existing = store.load()
            store.clear()
            invalidateRelayCache()
            AccountStore.markSignedOut()
            existing
        }
        if (credential != null) {
            runCatching { client.logout(credential) }
        }
    }

    private suspend fun overviewForGeneration(gen: Long): AccountOverview {
        val user = refreshProfile(gen)
        val devices = if (user.emailVerified) authorized(gen) { client.devices(it) } else emptyList()
        val latest = store.load()?.takeIf { AccountStore.authGeneration.get() == gen }
            ?: throw AccountHttpException(401, "session_expired")
        AccountStore.markAuthenticated(latest)
        return AccountOverview(latest, user, devices)
    }

    /** Refreshes server-owned profile fields without ever regressing rotated access/refresh tokens. */
    private suspend fun refreshProfile(gen: Long): AccountUser {
        val expectedUserId = store.load()?.userId ?: throw AccountHttpException(401, "authentication_required")
        val user = authorized(gen) { client.profile(it) }
        return saveMergedProfile(user, expectedGen = gen, expectedUserId = expectedUserId, errorCode = "account_changed")
    }

    private fun saveMergedProfile(
        user: AccountUser,
        expectedGen: Long,
        expectedUserId: String? = null,
        errorCode: String,
    ): AccountUser = synchronized(credentialCommitLock) {
        check(AccountStore.authGeneration.get() == expectedGen) { errorCode }
        val latest = store.load() ?: throw AccountHttpException(401, "authentication_required")
        check((expectedUserId == null || user.id == expectedUserId) && user.id == latest.userId) { errorCode }
        // Always keep latest.accessToken / latest.refreshToken intact when merging profile fields!
        if (latest.user != user) {
            val merged = latest.copy(user = user)
            store.save(merged)
            AccountStore.markAuthenticated(merged)
        } else {
            AccountStore.markAuthenticated(latest)
        }
        user
    }

    private suspend fun <T> authorized(gen: Long, operation: suspend (AccountCredential) -> T): T {
        val credential = store.load() ?: throw AccountHttpException(401, "authentication_required")
        if (AccountStore.authGeneration.get() != gen) throw AccountHttpException(401, "session_changed")
        val startTokenVersion = AccountStore.tokenVersion.get()
        try {
            return operation(credential)
        } catch (failure: AccountHttpException) {
            if (!failure.isExplicitAuthRejection) throw failure
            // Explicit 403 revocation expires immediately without attempting refresh.
            if (failure.status == 403) {
                expireSessionIfSameGeneration(credential, gen)
                throw failure
            }
            // Single-flight refresh for HTTP 401
            val freshCredential = withContext(NonCancellable + Dispatchers.IO) {
                refreshMutex.withLock {
                    if (AccountStore.authGeneration.get() != gen) {
                        throw AccountHttpException(401, "session_changed")
                    }
                    val current = store.load()
                    // Another concurrent coroutine already rotated the token to V2 -> reuse V2 directly!
                    if (current != null &&
                        current.userId == credential.userId &&
                        (AccountStore.tokenVersion.get() > startTokenVersion || current.accessToken != credential.accessToken)
                    ) {
                        return@withLock current
                    }
                    val refreshed = try {
                        client.refresh(credential)
                    } catch (refreshFailure: AccountHttpException) {
                        if (refreshFailure.isExplicitAuthRejection) {
                            expireSessionIfSameGeneration(credential, gen)
                        }
                        throw refreshFailure
                    }
                    commitSession(credential.serverUrl, refreshed, expectedGen = gen, forceNewSession = false)
                        ?: throw AccountHttpException(401, "session_changed")
                }
            }
            // Retry operation ONCE with rotated V2 credential; explicit auth rejection here expires session!
            return try {
                operation(freshCredential)
            } catch (retryFailure: AccountHttpException) {
                if (retryFailure.isExplicitAuthRejection) {
                    expireSessionIfSameGeneration(freshCredential, gen)
                }
                throw retryFailure
            }
        }
    }

    private fun commitSession(
        server: String,
        session: AccountSession,
        expectedGen: Long,
        forceNewSession: Boolean,
    ): AccountCredential? = synchronized(credentialCommitLock) {
        if (!forceNewSession && AccountStore.authGeneration.get() != expectedGen) return null
        val updated = AccountCredential(
            serverUrl = AccountClient.normalizeServerUrl(server),
            accessToken = session.accessToken,
            refreshToken = session.refreshToken,
            userId = session.user.id,
            username = session.user.username,
            deviceId = session.device.id,
            user = session.user,
        )
        AccountStore.tokenVersion.incrementAndGet()
        store.save(updated)
        invalidateRelayCache()
        AccountStore.markAuthenticated(updated)
        updated
    }

    private fun expireSessionIfSameGeneration(oldCredential: AccountCredential, expectedGen: Long) {
        synchronized(credentialCommitLock) {
            if (AccountStore.authGeneration.get() != expectedGen) return
            val current = store.load()
            if (current != null && current.accessToken != oldCredential.accessToken) return
            store.clear()
            invalidateRelayCache()
            AccountStore.markExpired(oldCredential)
        }
    }

    private fun clearAllOnSignOut() {
        synchronized(credentialCommitLock) {
            store.clear()
            invalidateRelayCache()
            AccountStore.markSignedOut()
        }
    }

    private fun invalidateRelayCache() {
        synchronized(relayCacheLock) { relayCache = null }
    }

    private data class CachedRelayEntry(
        val generation: Long,
        val credential: AccountCredential,
        val verifiedAtMs: Long,
    )

    private companion object {
        const val RELAY_CACHE_TTL_MS = 240_000L
        val refreshMutex = Mutex()
        val verifyMutex = Mutex()
        val relayMutex = Mutex()
        val credentialCommitLock = Any()
        val relayCacheLock = Any()
        var relayCache: CachedRelayEntry? = null
    }
}
