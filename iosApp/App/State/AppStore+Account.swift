import DSHarnessCore
import Foundation
#if canImport(UIKit)
import UIKit
#endif

extension AppStore {
    // MARK: - Unified Account Auth State Machine & Computers (401 Refresh, Generation Guards, QR Approval & Same-Account Relay)

    private var installationStableId: String {
        let key = "dsh.ios.stableDeviceId"
        if let existing = userDefaults.string(forKey: key), !existing.isEmpty {
            return existing
        }
        let fresh = UUID().uuidString.lowercased()
        userDefaults.set(fresh, forKey: key)
        return fresh
    }

    private func isExplicitAccountAuthRejection(_ error: Error) -> Bool {
        if let accErr = error as? AccountClientError {
            return accErr.isExplicitAuthRejection
        }
        return false
    }

    /// Commits a freshly authenticated or refreshed credential only if the login generation,
    /// server URL, and user ID still match, AND strictly enforces monotonic `accountTokenVersion`
    /// so a slow concurrent request started with token V1 can NEVER overwrite a newer rotated token V2!
    @discardableResult
    func applyVerifiedAccountCredential(
        _ cred: AccountCredential,
        expectedGeneration: UInt64,
        expectedTokenVersion: UInt64? = nil,
        sourceTokens: (access: String, refresh: String)? = nil,
        expectedUserId: String? = nil,
        expectedServerUrl: String? = nil
    ) -> Bool {
        guard accountAuthGeneration == expectedGeneration else { return false }
        if let expectedUserId, cred.userId != expectedUserId { return false }
        if let expectedServerUrl, cred.serverUrl != expectedServerUrl { return false }

        // Monotonic token-version guard: if another concurrent request already rotated tokens to V2
        // while this request was still in flight with V1, NEVER regress tokens back to V1!
        // Merge ONLY allowed non-token profile fields onto the newer credential.
        if let expectedTokenVersion,
           accountTokenVersion > expectedTokenVersion,
           var current = accountCredential {
            let incomingLooksUnrotated = sourceTokens.map {
                cred.accessToken == $0.access && cred.refreshToken == $0.refresh
            } ?? true
            if incomingLooksUnrotated {
                if let freshUser = cred.user {
                    current.user = freshUser
                    accountCredential = current
                    if let data = try? JSONEncoder().encode(current), let str = String(data: data, encoding: .utf8) {
                        try? secrets.save(secret: str, account: Keys.accountCredentialKey)
                    }
                }
                accountAuthState = .authenticated
                expiredAccountDisplayHint = nil
                accountSyncError = nil
                return true
            }
        }

        let tokensChanged = accountCredential?.accessToken != cred.accessToken
            || accountCredential?.refreshToken != cred.refreshToken
        if tokensChanged {
            accountTokenVersion &+= 1
        }
        accountCredential = cred
        accountAuthState = .authenticated
        expiredAccountDisplayHint = nil
        accountSyncError = nil
        if let data = try? JSONEncoder().encode(cred), let str = String(data: data, encoding: .utf8) {
            try? secrets.save(secret: str, account: Keys.accountCredentialKey)
        }
        return true
    }

    /// Unified single-path transition into `.expiredReauthRequired`.
    /// Immediately stops relay & desktop sessions tied to the expired account, clears stale in-memory
    /// credentials, cached avatar display, Keychain tokens, and AccountClient caches while preserving local chats & files.
    func expireAccountSession(reason: String? = nil, expectedGeneration: UInt64? = nil) async {
        if let expectedGeneration, accountAuthGeneration != expectedGeneration {
            return
        }
        let oldCred = accountCredential
        accountAuthGeneration &+= 1
        accountTokenVersion &+= 1
        activeDevicesRefreshTask?.cancel()
        activeDevicesRefreshTask = nil
        activeRelayCredentialTask?.cancel()
        activeRelayCredentialTask = nil
        lastRelayAccountCheckAt = nil

        if let oldCred {
            expiredAccountDisplayHint = AccountDisplayHint(from: oldCred)
        }

        // Stop any active desktop relay / event streams and drop desktop access while keeping local chats & files.
        disconnectDesktop()

        accountCredential = nil
        accountAvatarData = nil
        accountDevices = []
        accountAuthState = .expiredReauthRequired
        accountSyncError = reason ?? t("登录已过期，请重新登录")
        secrets.delete(account: Keys.accountCredentialKey)

        if let oldCred {
            await accountClient.clearCachedSession(for: oldCred.userId, serverUrl: oldCred.serverUrl)
        } else {
            await accountClient.clearAllCachedSessions()
        }
    }

    func loginAccount(serverUrl: String, account: String, password: String) async throws {
        // Bump generation and cancel any prior session's tasks before authenticating.
        accountAuthGeneration &+= 1
        let targetGen = accountAuthGeneration
        let deviceName = currentDeviceName()
        let cred = try await accountClient.login(
            serverUrl: serverUrl,
            account: account,
            password: password,
            deviceName: deviceName,
            stableId: installationStableId
        )
        guard targetGen == accountAuthGeneration else { return }
        activeDevicesRefreshTask?.cancel()
        activeDevicesRefreshTask = nil
        activeRelayCredentialTask?.cancel()
        activeRelayCredentialTask = nil
        if let previous = accountCredential {
            disconnectDesktop()
            await accountClient.clearCachedSession(for: previous.userId, serverUrl: previous.serverUrl)
        }
        guard applyVerifiedAccountCredential(cred, expectedGeneration: targetGen) else { return }
        accountAvatarData = loadCachedAvatar(userId: cred.userId)
        await refreshAccountDevices()
        await refreshAccountAvatar()
    }

    func registerAccount(serverUrl: String, username: String, email: String, password: String, nickname: String?, proof: String) async throws {
        accountAuthGeneration &+= 1
        let targetGen = accountAuthGeneration
        let cred = try await accountClient.register(
            serverUrl: serverUrl,
            username: username,
            email: email,
            password: password,
            nickname: nickname,
            proof: proof,
            deviceName: currentDeviceName(),
            stableId: installationStableId
        )
        guard targetGen == accountAuthGeneration else { return }
        activeDevicesRefreshTask?.cancel()
        activeDevicesRefreshTask = nil
        activeRelayCredentialTask?.cancel()
        activeRelayCredentialTask = nil
        if let previous = accountCredential {
            disconnectDesktop()
            await accountClient.clearCachedSession(for: previous.userId, serverUrl: previous.serverUrl)
        }
        guard applyVerifiedAccountCredential(cred, expectedGeneration: targetGen) else { return }
        await refreshAccountDevices()
    }

    /// Re-verifies account session and loads bound devices.
    /// - First 401 is coalesced & refreshed once inside `AccountClient`.
    /// - Explicit auth rejection (refresh 401 or post-refresh 401) immediately expires the session
    ///   and clears Keychain/memory/relay credentials (eliminating fake logged-in state).
    /// - Transient network / timeout / 429 / 5xx errors preserve credentials in `.offlineUnverified`
    ///   for retry without overwriting an already-expired state.
    func refreshAccountDevices() async {
        guard accountAuthState != .expiredReauthRequired,
              accountAuthState != .signedOut,
              accountCredential != nil else { return }
        if let inFlight = activeDevicesRefreshTask {
            await inFlight.value
            return
        }
        let capturedGen = accountAuthGeneration
        let capturedTokenVer = accountTokenVersion
        guard let capturedCred = accountCredential else { return }
        let startTokens = (capturedCred.accessToken, capturedCred.refreshToken)

        let task = Task { [weak self] in
            guard let self else { return }
            do {
                let (devs, refreshed1) = try await self.accountClient.devices(credential: capturedCred)
                guard self.applyVerifiedAccountCredential(
                    refreshed1,
                    expectedGeneration: capturedGen,
                    expectedTokenVersion: capturedTokenVer,
                    sourceTokens: startTokens,
                    expectedUserId: capturedCred.userId,
                    expectedServerUrl: capturedCred.serverUrl
                ) else { return }
                self.accountDevices = devs
                self.lastRelayAccountCheckAt = Date()

                // Refresh user profile independently using the latest non-regressing credential
                let profileStartCred = self.accountCredential ?? refreshed1
                let profileTokenVer = self.accountTokenVersion
                do {
                    let (user, refreshed2) = try await self.accountClient.profile(credential: profileStartCred)
                    var updated = refreshed2
                    updated.user = user
                    _ = self.applyVerifiedAccountCredential(
                        updated,
                        expectedGeneration: capturedGen,
                        expectedTokenVersion: profileTokenVer,
                        sourceTokens: (profileStartCred.accessToken, profileStartCred.refreshToken),
                        expectedUserId: capturedCred.userId,
                        expectedServerUrl: capturedCred.serverUrl
                    )
                } catch {
                    if self.accountAuthGeneration == capturedGen, self.isExplicitAccountAuthRejection(error) {
                        await self.expireAccountSession(reason: self.t("登录已过期，请重新登录"), expectedGeneration: capturedGen)
                        self.showToast(self.t("登录已过期，请重新登录"))
                    }
                }
            } catch is CancellationError {
                return
            } catch {
                guard self.accountAuthGeneration == capturedGen else { return }
                if self.isExplicitAccountAuthRejection(error) {
                    await self.expireAccountSession(reason: self.t("登录已过期，请重新登录"), expectedGeneration: capturedGen)
                    self.showToast(self.t("登录已过期，请重新登录"))
                } else {
                    let msg = error.localizedDescription
                    self.accountSyncError = msg
                    if self.accountAuthState != .expiredReauthRequired && self.accountAuthState != .signedOut {
                        self.accountAuthState = .offlineUnverified
                    }
                    self.showToast("同步设备失败：\(msg)")
                }
            }
        }
        activeDevicesRefreshTask = task
        await task.value
        if activeDevicesRefreshTask == task {
            activeDevicesRefreshTask = nil
        }
    }

    func updateAccountProfile(nickname: String, bio: String) async throws {
        guard hasUsableAccountSession, let cred = accountCredential else {
            throw AccountClientError.sessionExpired
        }
        let gen = accountAuthGeneration
        let tokVer = accountTokenVersion
        let startTokens = (cred.accessToken, cred.refreshToken)
        do {
            let (user, updatedCred) = try await accountClient.updateProfile(credential: cred, nickname: nickname, bio: bio)
            var next = updatedCred
            next.user = user
            _ = applyVerifiedAccountCredential(
                next,
                expectedGeneration: gen,
                expectedTokenVersion: tokVer,
                sourceTokens: startTokens,
                expectedUserId: cred.userId,
                expectedServerUrl: cred.serverUrl
            )
            showToast("已更新个人资料")
        } catch {
            if isExplicitAccountAuthRejection(error) {
                await expireAccountSession(reason: t("登录已过期，请重新登录"), expectedGeneration: gen)
            }
            throw error
        }
    }

    func uploadAccountAvatar(jpegData: Data) async throws {
        guard hasUsableAccountSession, let cred = accountCredential else {
            throw AccountClientError.sessionExpired
        }
        let gen = accountAuthGeneration
        let tokVer = accountTokenVersion
        let startTokens = (cred.accessToken, cred.refreshToken)
        do {
            let updatedCred = try await accountClient.uploadAvatar(credential: cred, jpegData: jpegData)
            guard applyVerifiedAccountCredential(
                updatedCred,
                expectedGeneration: gen,
                expectedTokenVersion: tokVer,
                sourceTokens: startTokens,
                expectedUserId: cred.userId,
                expectedServerUrl: cred.serverUrl
            ) else { return }
            accountAvatarData = jpegData
            saveCachedAvatar(jpegData, userId: updatedCred.userId)
            showToast("头像已上传")
        } catch {
            if isExplicitAccountAuthRejection(error) {
                await expireAccountSession(reason: t("登录已过期，请重新登录"), expectedGeneration: gen)
            }
            throw error
        }
    }

    /// Fetches user avatar with automatic 401 refresh and disk caching so expired tokens never erase valid avatars,
    /// while rotated tokens are persisted and explicit auth rejection expires the session consistently.
    func refreshAccountAvatar() async {
        guard hasUsableAccountSession, let cred = accountCredential else { return }
        let gen = accountAuthGeneration
        let tokVer = accountTokenVersion
        let startTokens = (cred.accessToken, cred.refreshToken)
        let result = await accountClient.fetchAvatarDataWithRefresh(credential: cred)
        guard accountAuthGeneration == gen else { return }
        if result.sessionExpired {
            await expireAccountSession(reason: t("登录已过期，请重新登录"), expectedGeneration: gen)
            return
        }
        if result.updatedCredential.accessToken != cred.accessToken ||
           result.updatedCredential.refreshToken != cred.refreshToken {
            _ = applyVerifiedAccountCredential(
                result.updatedCredential,
                expectedGeneration: gen,
                expectedTokenVersion: tokVer,
                sourceTokens: startTokens,
                expectedUserId: cred.userId,
                expectedServerUrl: cred.serverUrl
            )
        }
        if let data = result.data, !data.isEmpty {
            accountAvatarData = data
            saveCachedAvatar(data, userId: result.updatedCredential.userId)
        } else if result.notFound && (accountCredential?.user?.avatarVersion.isEmpty ?? true) {
            accountAvatarData = nil
            clearCachedAvatar(userId: result.updatedCredential.userId)
        }
    }

    /// Previews a desktop QR login and immediately persists any rotated credential returned by `AccountClient`.
    func previewAccountQRLogin(_ qr: AccountLoginQR) async throws -> AccountQRLoginPreview {
        guard hasUsableAccountSession, let cred = accountCredential else {
            throw AccountClientError.sessionExpired
        }
        let gen = accountAuthGeneration
        let tokVer = accountTokenVersion
        let startTokens = (cred.accessToken, cred.refreshToken)
        do {
            let res = try await accountClient.previewQRLogin(credential: cred, qr: qr)
            _ = applyVerifiedAccountCredential(
                res.updatedCredential,
                expectedGeneration: gen,
                expectedTokenVersion: tokVer,
                sourceTokens: startTokens,
                expectedUserId: cred.userId,
                expectedServerUrl: cred.serverUrl
            )
            return res.preview
        } catch {
            if isExplicitAccountAuthRejection(error) {
                await expireAccountSession(reason: t("登录已过期，请重新登录"), expectedGeneration: gen)
            }
            throw error
        }
    }

    /// Approves or rejects a desktop QR login and immediately persists any rotated credential returned by `AccountClient`.
    func confirmAccountQRLogin(qrId: String, scanToken: String, approve: Bool = true) async throws {
        guard hasUsableAccountSession, let cred = accountCredential else {
            throw AccountClientError.sessionExpired
        }
        let gen = accountAuthGeneration
        let tokVer = accountTokenVersion
        let startTokens = (cred.accessToken, cred.refreshToken)
        do {
            let updated = try await accountClient.confirmQRLogin(
                credential: cred,
                qrId: qrId,
                scanToken: scanToken,
                approve: approve
            )
            _ = applyVerifiedAccountCredential(
                updated,
                expectedGeneration: gen,
                expectedTokenVersion: tokVer,
                sourceTokens: startTokens,
                expectedUserId: cred.userId,
                expectedServerUrl: cred.serverUrl
            )
        } catch {
            if isExplicitAccountAuthRejection(error) {
                await expireAccountSession(reason: t("登录已过期，请重新登录"), expectedGeneration: gen)
            }
            throw error
        }
    }

    private func avatarCacheURL(userId: String) -> URL? {
        let safeId = userId.unicodeScalars.map { CharacterSet.alphanumerics.contains($0) ? Character($0) : "_" }
        let fileName = "dsh-account-avatar-\(String(safeId)).dat"
        if let storageRootURL {
            let dir = storageRootURL.appendingPathComponent("Caches", isDirectory: true)
            try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
            return dir.appendingPathComponent(fileName)
        }
        return FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask).first?
            .appendingPathComponent(fileName)
    }

    func loadCachedAvatar(userId: String) -> Data? {
        guard let url = avatarCacheURL(userId: userId),
              let data = try? Data(contentsOf: url), !data.isEmpty else { return nil }
        return data
    }

    private func saveCachedAvatar(_ data: Data, userId: String) {
        guard let url = avatarCacheURL(userId: userId) else { return }
        try? data.write(to: url, options: .atomic)
    }

    private func clearCachedAvatar(userId: String) {
        guard let url = avatarCacheURL(userId: userId) else { return }
        try? FileManager.default.removeItem(at: url)
    }

    func removeAccountDevice(_ deviceId: String) async {
        guard hasUsableAccountSession, let cred = accountCredential else { return }
        let gen = accountAuthGeneration
        let tokVer = accountTokenVersion
        let startTokens = (cred.accessToken, cred.refreshToken)
        do {
            let updated = try await accountClient.removeDevice(credential: cred, deviceId: deviceId)
            guard applyVerifiedAccountCredential(
                updated,
                expectedGeneration: gen,
                expectedTokenVersion: tokVer,
                sourceTokens: startTokens,
                expectedUserId: cred.userId,
                expectedServerUrl: cred.serverUrl
            ) else { return }
            accountDevices.removeAll { $0.id == deviceId }
            showToast("已移除该设备")
        } catch {
            if isExplicitAccountAuthRejection(error) {
                await expireAccountSession(reason: t("登录已过期，请重新登录"), expectedGeneration: gen)
                showToast(t("登录已过期，请重新登录"))
            } else {
                showToast("移除失败：\(error.localizedDescription)")
            }
        }
    }

    /// Returns a guaranteed-fresh verified account credential for `AccountRelayProxy`.
    /// NEVER returns stale/old credentials when the session is expired, signed out, or refresh fails!
    func freshAccountCredentialForRelay(forceRefresh: Bool = false) async -> AccountCredential? {
        guard hasUsableAccountSession, let cred = accountCredential else { return nil }
        if !forceRefresh,
           accountAuthState == .authenticated,
           let last = lastRelayAccountCheckAt,
           Date().timeIntervalSince(last) < 240 {
            return cred
        }
        if let inFlight = activeRelayCredentialTask {
            return await inFlight.value
        }
        let capturedGen = accountAuthGeneration
        let capturedTokenVer = accountTokenVersion
        let capturedCred = cred
        let startTokens = (capturedCred.accessToken, capturedCred.refreshToken)
        let task = Task<AccountCredential?, Never> { [weak self] in
            guard let self else { return nil }
            do {
                let (user, updated) = try await self.accountClient.profile(credential: capturedCred)
                var next = updated
                next.user = user
                guard self.applyVerifiedAccountCredential(
                    next,
                    expectedGeneration: capturedGen,
                    expectedTokenVersion: capturedTokenVer,
                    sourceTokens: startTokens,
                    expectedUserId: capturedCred.userId,
                    expectedServerUrl: capturedCred.serverUrl
                ) else { return nil }
                self.lastRelayAccountCheckAt = Date()
                return self.accountCredential
            } catch is CancellationError {
                return nil
            } catch {
                guard self.accountAuthGeneration == capturedGen else { return nil }
                if self.isExplicitAccountAuthRejection(error) {
                    await self.expireAccountSession(reason: self.t("登录已过期，请重新登录"), expectedGeneration: capturedGen)
                    return nil
                }
                // Transient network/429/5xx error: mark offline-unverified; NEVER fall back to unverified stale tokens on forceRefresh.
                if self.accountAuthState != .expiredReauthRequired && self.accountAuthState != .signedOut {
                    self.accountAuthState = .offlineUnverified
                    self.accountSyncError = error.localizedDescription
                }
                return nil
            }
        }
        activeRelayCredentialTask = task
        let result = await task.value
        if activeRelayCredentialTask == task {
            activeRelayCredentialTask = nil
        }
        return result
    }

    func connectAccountRelayComputer(_ device: AccountDevice) async throws {
        guard hasUsableAccountSession, accountCredential != nil else {
            throw AccountClientError.sessionExpired
        }
        // Strictly require a verified fresh credential before opening relay WebSocket (zero stale-token fallback).
        guard let refreshedCred = await freshAccountCredentialForRelay(forceRefresh: true) else {
            throw accountSessionExpired ? AccountClientError.sessionExpired : DesktopGatewayError.httpError(503, "无法验证账号登录状态，请检查网络或重新登录。")
        }

        // Always prefer the freshest remote metadata (CA cert / instanceId) if available from accountDevices
        var targetDevice = device
        if targetDevice.remote == nil || !targetDevice.online {
            await refreshAccountDevices()
            guard hasUsableAccountSession else { throw AccountClientError.sessionExpired }
            if let fresh = accountDevices.first(where: { $0.id == device.id }) {
                targetDevice = fresh
            }
        }
        guard let remote = targetDevice.remote else {
            throw DesktopGatewayError.httpError(400, "电脑未开启远程连接或当前不在线，请刷新在线电脑列表后重试。")
        }

        let tokenProvider: @Sendable (_ forceRefresh: Bool) async -> AccountCredential? = { [weak self] forceRefresh in
            guard let self else { return nil }
            return await self.freshAccountCredentialForRelay(forceRefresh: forceRefresh)
        }

        // Reuse existing saved credential for the same computer if valid; otherwise run native-account-pair
        let deskCred: DesktopCredential
        if let saved = desktopCredential,
           saved.relay?.computerId == targetDevice.id,
           saved.relay?.accountUserId == refreshedCred.userId,
           saved.instanceId == remote.instanceId,
           saved.origin == remote.origin {
            await desktopClient.restore(credential: saved, accountCredentialProvider: tokenProvider)
            if (try? await desktopClient.renewSession()) != nil,
               let renewed = await desktopClient.currentCredential() {
                deskCred = renewed
            } else {
                deskCred = try await desktopClient.pairAccount(
                    computer: targetDevice,
                    account: refreshedCred,
                    accountCredentialProvider: tokenProvider
                )
            }
        } else {
            deskCred = try await desktopClient.pairAccount(
                computer: targetDevice,
                account: refreshedCred,
                accountCredentialProvider: tokenProvider
            )
        }

        persistDesktopCredential(deskCred)
        desktopStatusMessage = "已通过同账号中继连接：\(targetDevice.name)"
        desktopSyncError = nil
        // Pass autoSync: false so we execute ONE clean sequential sync instead of double-firing 14+ relay tunnels!
        switchWorkspaceEnvironment(.desktop, autoSync: false)
        await refreshRemoteSessions()
        await refreshDesktopCatalogs()
        await refreshDesktopProviders()
        await refreshDesktopExtensions()
        startDesktopEventsLoop()
        showToast("已切换到电脑端：\(targetDevice.name)")
    }

    /// Recovers desktop relay connectivity automatically after iOS background suspension (when iOS kills NWListener)
    /// or when the user taps manual reconnect / sync in DesktopConnectSheet.
    /// Note: a standalone LAN desktop gateway 401 only invalidates desktop pairing and NEVER signs out the user's account!
    func reconnectDesktop(forceRestartTunnel: Bool = false) async {
        guard hasUsableAccountSession, let cred = desktopCredential else { return }
        if cred.relay != nil {
            guard await freshAccountCredentialForRelay(forceRefresh: forceRestartTunnel) != nil else { return }
            await desktopClient.ensureRelayHealthy(forceRestart: forceRestartTunnel)
        }
        do {
            let renewed = try await desktopClient.renewSession()
            persistDesktopCredential(renewed)
        } catch {
            if let relay = cred.relay {
                // If the desktop restarted and rotated its CA cert or revoked the old device, re-pair automatically!
                await refreshAccountDevices()
                guard hasUsableAccountSession else { return }
                if let freshDev = accountDevices.first(where: { $0.id == relay.computerId && $0.online && $0.remote != nil }) {
                    try? await connectAccountRelayComputer(freshDev)
                    return
                }
            } else {
                switch error {
                case DesktopGatewayError.unauthorized, DesktopGatewayError.httpError(401, _), DesktopGatewayError.httpError(403, _): break
                default: return
                }
                // Direct LAN desktop authorization revoked: disconnect desktop pairing only, keep phone account signed in!
                desktopSyncError = t("电脑端配对授权已失效，请重新扫码配对")
                disconnectDesktop()
                showToast(t("电脑端配对授权已失效，请重新配对"))
                return
            }
        }
        await refreshRemoteSessions()
        if !desktopEventsConnected || forceRestartTunnel {
            startDesktopEventsLoop()
        }
    }

    /// Called when the iOS app returns to foreground (`scenePhase == .active`).
    /// Always re-verifies phone-only logged-in accounts too (does NOT require `desktopCredential != nil`).
    func handleAppReturnedToForeground() {
        guard hasUsableAccountSession else { return }
        let gen = accountAuthGeneration
        Task { [weak self] in
            guard let self else { return }
            await self.refreshAccountDevices()
            guard self.accountAuthGeneration == gen, self.hasUsableAccountSession else { return }
            if self.desktopCredential != nil {
                await self.reconnectDesktop(forceRestartTunnel: true)
            }
        }
    }

    func logoutAccount() async {
        let cred = accountCredential
        accountAuthGeneration &+= 1
        activeDevicesRefreshTask?.cancel()
        activeDevicesRefreshTask = nil
        activeRelayCredentialTask?.cancel()
        activeRelayCredentialTask = nil
        lastRelayAccountCheckAt = nil

        // Immediately drop desktop pairing & switch back to Phone mode before network teardown.
        disconnectDesktop()
        accountCredential = nil
        accountAuthState = .signedOut
        expiredAccountDisplayHint = nil
        accountAvatarData = nil
        accountDevices = []
        accountSyncError = nil
        secrets.delete(account: Keys.accountCredentialKey)
        if let cred {
            clearCachedAvatar(userId: cred.userId)
            await accountClient.clearCachedSession(for: cred.userId, serverUrl: cred.serverUrl)
            await accountClient.logout(credential: cred)
        } else {
            await accountClient.clearAllCachedSessions()
        }
        showToast(t("已退出账号并切回手机端"))
    }

    /// Guideline 5.1.1(v): Permanently deletes account (or wipes local credentials & disconnects desktop when server deletion completes).
    func deleteAccount(password: String) async throws -> Bool {
        guard let cred = accountCredential else { return true }
        let gen = accountAuthGeneration
        let version = accountTokenVersion
        let serverDeleted: Bool
        do {
            serverDeleted = try await accountClient.deleteAccount(credential: cred, password: password) { [weak self] updated in
                _ = await self?.applyVerifiedAccountCredential(updated, expectedGeneration: gen,
                    expectedTokenVersion: version, sourceTokens: (cred.accessToken, cred.refreshToken))
            }
        } catch {
            if isExplicitAccountAuthRejection(error) {
                await expireAccountSession(expectedGeneration: gen)
            }
            throw error
        }
        guard gen == accountAuthGeneration else { return serverDeleted }
        accountAuthGeneration &+= 1
        activeDevicesRefreshTask?.cancel()
        activeDevicesRefreshTask = nil
        activeRelayCredentialTask?.cancel()
        activeRelayCredentialTask = nil
        lastRelayAccountCheckAt = nil
        clearCachedAvatar(userId: cred.userId)
        await accountClient.clearCachedSession(for: cred.userId, serverUrl: cred.serverUrl)
        accountCredential = nil
        accountAuthState = .signedOut
        expiredAccountDisplayHint = nil
        accountAvatarData = nil
        accountDevices = []
        accountSyncError = nil
        secrets.delete(account: Keys.accountCredentialKey)
        disconnectDesktop()
        return serverDeleted
    }

    func currentDeviceName() -> String {
        #if canImport(UIKit)
        return UIDevice.current.name
        #else
        return "iPhone"
        #endif
    }
}
