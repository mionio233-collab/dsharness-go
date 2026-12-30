import CryptoKit
import Foundation

public struct AccountUser: Codable, Sendable, Equatable {
    public let id: String
    public let username: String
    public let email: String
    public let nickname: String
    public let bio: String
    public let createdAt: Int64
    public let updatedAt: Int64
    public let emailVerified: Bool
    public let hasAvatar: Bool
    public let avatarVersion: String

    public init(
        id: String,
        username: String,
        email: String,
        nickname: String,
        bio: String = "",
        createdAt: Int64 = 0,
        updatedAt: Int64 = 0,
        emailVerified: Bool = false,
        hasAvatar: Bool = false,
        avatarVersion: String = ""
    ) {
        self.id = id
        self.username = username
        self.email = email
        self.nickname = nickname
        self.bio = bio
        self.createdAt = createdAt
        self.updatedAt = updatedAt
        self.emailVerified = emailVerified
        self.hasAvatar = hasAvatar
        self.avatarVersion = avatarVersion
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id)
        username = try c.decode(String.self, forKey: .username)
        email = try c.decodeIfPresent(String.self, forKey: .email) ?? ""
        nickname = try c.decodeIfPresent(String.self, forKey: .nickname) ?? username
        bio = try c.decodeIfPresent(String.self, forKey: .bio) ?? ""
        createdAt = try c.decodeIfPresent(Int64.self, forKey: .createdAt) ?? 0
        updatedAt = try c.decodeIfPresent(Int64.self, forKey: .updatedAt) ?? 0
        emailVerified = try c.decodeIfPresent(Bool.self, forKey: .emailVerified) ?? false
        hasAvatar = try c.decodeIfPresent(Bool.self, forKey: .hasAvatar) ?? false
        avatarVersion = try c.decodeIfPresent(String.self, forKey: .avatarVersion) ?? ""
    }
}

public struct AccountRemoteComputer: Codable, Sendable, Equatable {
    public let origin: String
    public let instanceId: String
    public let ca: String

    public var safetyCode: String {
        let clean = instanceId.uppercased()
        let prefix = String(clean.prefix(12))
        var groups: [String] = []
        var idx = prefix.startIndex
        while idx < prefix.endIndex {
            let next = prefix.index(idx, offsetBy: 4, limitedBy: prefix.endIndex) ?? prefix.endIndex
            groups.append(String(prefix[idx..<next]))
            idx = next
        }
        return groups.joined(separator: "-")
    }
}

public struct AccountDevice: Codable, Sendable, Equatable, Identifiable {
    public let id: String
    public let kind: String
    public let name: String
    public let platform: String
    public let createdAt: Int64
    public let lastSeenAt: Int64
    public let online: Bool
    public let remote: AccountRemoteComputer?

    public init(
        id: String,
        kind: String,
        name: String,
        platform: String,
        createdAt: Int64 = 0,
        lastSeenAt: Int64 = 0,
        online: Bool = false,
        remote: AccountRemoteComputer? = nil
    ) {
        self.id = id
        self.kind = kind
        self.name = name
        self.platform = platform
        self.createdAt = createdAt
        self.lastSeenAt = lastSeenAt
        self.online = online
        self.remote = remote
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id)
        kind = try c.decodeIfPresent(String.self, forKey: .kind) ?? "android"
        name = try c.decodeIfPresent(String.self, forKey: .name) ?? ""
        platform = try c.decodeIfPresent(String.self, forKey: .platform) ?? ""
        createdAt = try c.decodeIfPresent(Int64.self, forKey: .createdAt) ?? 0
        lastSeenAt = try c.decodeIfPresent(Int64.self, forKey: .lastSeenAt) ?? 0
        online = try c.decodeIfPresent(Bool.self, forKey: .online) ?? false
        remote = try c.decodeIfPresent(AccountRemoteComputer.self, forKey: .remote)
    }

    public var isComputer: Bool {
        let k = kind.lowercased()
        let p = platform.lowercased()
        return k == "pc" || k == "desktop" || remote != nil
            || p.contains("win") || p.contains("mac") || p.contains("darwin") || p.contains("linux") || p.contains("desktop")
    }
}

public struct AccountCredential: Codable, Sendable, Equatable {
    public let serverUrl: String
    public var accessToken: String
    public var refreshToken: String
    public let userId: String
    public let username: String
    public let deviceId: String
    public var user: AccountUser?

    public init(
        serverUrl: String,
        accessToken: String,
        refreshToken: String,
        userId: String,
        username: String,
        deviceId: String,
        user: AccountUser? = nil
    ) {
        self.serverUrl = serverUrl
        self.accessToken = accessToken
        self.refreshToken = refreshToken
        self.userId = userId
        self.username = username
        self.deviceId = deviceId
        self.user = user
    }
}

public struct AccountSessionResponse: Codable, Sendable {
    public let user: AccountUser
    public let accessToken: String
    public let refreshToken: String
    public let device: AccountDevice
}

public struct AccountChallenge: Codable, Sendable {
    public let challengeId: String
    public let retryAfter: Int
}

public struct AccountProof: Codable, Sendable {
    public let proof: String
    public let expiresIn: Int
}

public struct AccountLoginQR: Sendable, Equatable {
    public let serverUrl: String
    public let id: String
    public let scanToken: String

    public init(serverUrl: String, id: String, scanToken: String) {
        self.serverUrl = serverUrl
        self.id = id
        self.scanToken = scanToken
    }

    /// Parses desktop account login QR (`dsharness-go://account-login?v=1&id=...&token=...&server=...`).
    public static func parse(_ raw: String) -> AccountLoginQR? {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard trimmed.count <= 2048,
              trimmed.hasPrefix("dsharness-go://account-login?"),
              let comps = URLComponents(string: trimmed),
              comps.fragment == nil,
              comps.user == nil,
              comps.password == nil,
              comps.port == nil,
              comps.path.isEmpty,
              let items = comps.queryItems else {
            return nil
        }
        var map: [String: String] = [:]
        for item in items {
            guard let val = item.value, map[item.name] == nil else { return nil }
            map[item.name] = val
        }
        guard Set(map.keys) == Set(["v", "id", "token", "server"]),
              map["v"] == "1",
              let id = map["id"], !id.isEmpty,
              let token = map["token"], !token.isEmpty,
              let serverRaw = map["server"],
              let server = try? AccountClient.normalizeServerURL(serverRaw) else {
            return nil
        }
        return AccountLoginQR(serverUrl: server, id: id, scanToken: token)
    }
}

public struct AccountQRLoginPreview: Codable, Sendable, Equatable, Identifiable {
    public var id: String { "\(qrId):\(token)" }
    public let qrId: String
    public let token: String
    public let deviceName: String
    public let platform: String
    public let confirmCode: String
    public let expiresIn: Int

    enum CodingKeys: String, CodingKey {
        case qrId, id, token, deviceName, computerName, platform, confirmCode, confirmationCode, expiresIn, expiresAt
    }

    public init(qrId: String = "", token: String, deviceName: String, platform: String = "Desktop", confirmCode: String, expiresIn: Int = 120) {
        self.qrId = qrId
        self.token = token
        self.deviceName = deviceName
        self.platform = platform
        self.confirmCode = confirmCode
        self.expiresIn = expiresIn
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        qrId = try c.decodeIfPresent(String.self, forKey: .qrId)
            ?? (try c.decodeIfPresent(String.self, forKey: .id))
            ?? ""
        token = try c.decodeIfPresent(String.self, forKey: .token) ?? ""
        deviceName = try c.decodeIfPresent(String.self, forKey: .computerName)
            ?? (try c.decodeIfPresent(String.self, forKey: .deviceName))
            ?? "桌面端设备"
        platform = try c.decodeIfPresent(String.self, forKey: .platform) ?? "Desktop"
        confirmCode = try c.decodeIfPresent(String.self, forKey: .confirmationCode)
            ?? (try c.decodeIfPresent(String.self, forKey: .confirmCode))
            ?? "----"
        if let expIn = try c.decodeIfPresent(Int.self, forKey: .expiresIn) {
            expiresIn = expIn
        } else if let expAt = try c.decodeIfPresent(Int64.self, forKey: .expiresAt) {
            let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
            expiresIn = max(0, Int((expAt - nowMs) / 1000))
        } else {
            expiresIn = 120
        }
    }

    public func encode(to encoder: Encoder) throws {
        var c = encoder.container(keyedBy: CodingKeys.self)
        try c.encode(qrId, forKey: .qrId)
        try c.encode(token, forKey: .token)
        try c.encode(deviceName, forKey: .deviceName)
        try c.encode(platform, forKey: .platform)
        try c.encode(confirmCode, forKey: .confirmCode)
        try c.encode(expiresIn, forKey: .expiresIn)
    }
}

public enum AccountAuthState: String, Codable, Sendable, Equatable {
    case signedOut
    case restoring
    case authenticated
    case offlineUnverified
    case expiredReauthRequired
}

/// Display-only identity metadata retained after expiry so the UI can remind the user which
/// account needs re-authentication without conferring any authenticated capability.
public struct AccountDisplayHint: Codable, Sendable, Equatable {
    public let serverUrl: String
    public let userId: String
    public let username: String
    public let nickname: String
    public let email: String

    public init(from credential: AccountCredential) {
        self.serverUrl = credential.serverUrl
        self.userId = credential.userId
        self.username = credential.username
        self.nickname = credential.user?.nickname ?? credential.username
        self.email = credential.user?.email ?? ""
    }
}

public enum AccountClientError: Error, LocalizedError, Equatable {
    case invalidServerURL
    case sessionExpired
    case httpError(Int, String)

    public var isExplicitAuthRejection: Bool {
        switch self {
        case .sessionExpired:
            return true
        case let .httpError(status, code):
            if status == 401 { return true }
            if status == 403 {
                let lower = code.lowercased()
                return lower.contains("token") || lower.contains("session") || lower.contains("auth") || lower.contains("revoked")
            }
            return false
        case .invalidServerURL:
            return false
        }
    }

    public var errorDescription: String? {
        switch self {
        case .invalidServerURL: return "账号服务器地址必须使用有效的 HTTPS 地址。"
        case .sessionExpired: return "登录已过期，请重新登录"
        case let .httpError(status, code):
            switch code {
            case "authentication_failed", "invalid_credentials": return "账号或密码不正确，请核对后重试。"
            case "username_invalid": return "用户名须为 4–20 位英文字母、数字或下划线。"
            case "password_invalid": return "密码须为 8–256 位，且包含英文字母和数字。"
            case "email_invalid": return "请输入有效的邮箱地址。"
            case "account_exists", "user_exists", "email_taken", "username_taken": return "该用户名或邮箱已被注册。"
            case "code_invalid", "invalid_code", "code_expired", "verification_required": return "验证码无效、未验证或已过期，请重新获取。"
            case "field_invalid": return "输入格式不符合要求，请检查用户名、邮箱或密码。"
            case "code_rate_limited", "rate_limited", "too_many_requests": return "操作过于频繁，请稍后再试。"
            case "email_unverified": return "该账号尚未完成邮箱验证。"
            case "qr_expired": return "登录二维码已过期，请在电脑端刷新后重试。"
            case "qr_invalid": return "无法识别该登录二维码。"
            case "qr_server_mismatch": return "该二维码属于其他账号服务器，已拒绝批准。"
            case "account_not_found", "user_not_found": return "该账号不存在，请检查或先注册。"
            default: return "账号服务返回错误（HTTP \(status) · \(code)）"
            }
        }
    }
}

/// Native iOS client matching Android `AccountClient.kt` & `AccountRepository.kt` (with serialized 401 refresh & QR approval).
public actor AccountClient {
    public static func isValidUsername(_ value: String) -> Bool {
        let name = value.trimmingCharacters(in: .whitespacesAndNewlines)
        return name.range(of: #"^[A-Za-z0-9_]{4,20}$"#, options: .regularExpression) != nil
    }

    public static let defaultServer = "https://api.azusan.art/dsh-go-account"
    private let session: URLSession
    /// Serializes single-use refresh token rotation per `(serverUrl, userId)` so concurrent calls never double-spend a refresh token.
    private var latestCredentials: [String: AccountCredential] = [:]
    private var inFlightRefresh: [String: (id: UUID, task: Task<AccountCredential, Error>)] = [:]
    /// Monotonic invalidation epoch per session key so late in-flight responses from before logout/switch can never write back stale tokens.
    private var sessionEpochs: [String: UInt64] = [:]
    /// Monotonic token rotation revision per session key so a slow concurrent request started with token V1
    /// can NEVER overwrite a newer token V2 rotated by another request in the same login session!
    private var tokenRevisions: [String: UInt64] = [:]
    private var globalEpoch: UInt64 = 0

    public init(session: URLSession = .shared) {
        self.session = session
    }

    private func sessionKey(serverUrl: String, userId: String) -> String {
        "\(serverUrl)|\(userId)"
    }

    private func sessionKey(for credential: AccountCredential) -> String {
        sessionKey(serverUrl: credential.serverUrl, userId: credential.userId)
    }

    public func clearCachedSession(for userId: String, serverUrl: String? = nil) {
        if let serverUrl {
            let key = sessionKey(serverUrl: serverUrl, userId: userId)
            sessionEpochs[key, default: 0] &+= 1
            tokenRevisions[key, default: 0] &+= 1
            latestCredentials.removeValue(forKey: key)
            inFlightRefresh.removeValue(forKey: key)?.task.cancel()
        } else {
            let suffix = "|\(userId)"
            let matchingKeys = Set(latestCredentials.keys)
                .union(inFlightRefresh.keys)
                .union(sessionEpochs.keys)
                .filter { $0.hasSuffix(suffix) }
            for key in matchingKeys {
                sessionEpochs[key, default: 0] &+= 1
                tokenRevisions[key, default: 0] &+= 1
                latestCredentials.removeValue(forKey: key)
                inFlightRefresh.removeValue(forKey: key)?.task.cancel()
            }
        }
    }

    public func clearAllCachedSessions() {
        globalEpoch &+= 1
        for key in Set(latestCredentials.keys).union(inFlightRefresh.keys).union(sessionEpochs.keys) {
            sessionEpochs[key, default: 0] &+= 1
            tokenRevisions[key, default: 0] &+= 1
        }
        latestCredentials.removeAll()
        for task in inFlightRefresh.values { task.task.cancel() }
        inFlightRefresh.removeAll()
    }

    /// Commits or resolves the authoritative non-regressing credential for `key`.
    /// If another concurrent request rotated the token to a newer revision (`tokenRevisions[key] != startTokenRevision`)
    /// while this non-refresh request was in flight, preserves the newer tokens and only merges updated profile fields.
    private func resolveNonRegressingCredential(
        key: String,
        candidate: AccountCredential,
        startEpoch: UInt64,
        startGlobal: UInt64,
        startTokenRevision: UInt64,
        didRotate: Bool
    ) -> AccountCredential {
        guard sessionEpochs[key, default: 0] == startEpoch && globalEpoch == startGlobal else {
            return candidate
        }
        if !didRotate,
           tokenRevisions[key, default: 0] != startTokenRevision,
           var newer = latestCredentials[key] {
            if let user = candidate.user {
                newer.user = user
                latestCredentials[key] = newer
            }
            return newer
        }
        if didRotate {
            tokenRevisions[key, default: 0] &+= 1
        }
        latestCredentials[key] = candidate
        return candidate
    }

    public static func normalizeServerURL(_ value: String) throws -> String {
        let trimmed = value.trimmingCharacters(in: .whitespacesAndNewlines).trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        guard let comps = URLComponents(string: trimmed),
              let scheme = comps.scheme?.lowercased(),
              let host = comps.host, !host.isEmpty,
              comps.user == nil, comps.password == nil,
              comps.query == nil, comps.fragment == nil,
              (scheme == "https" || (scheme == "http" && (host == "127.0.0.1" || host == "localhost"))) else {
            throw AccountClientError.invalidServerURL
        }
        return trimmed
    }

    /// Extracts an account QR login token from a scanned string (URL `.../qr?token=...` or `dsh-qr:...`).
    public static func extractQRLoginToken(from scanned: String) -> String? {
        let raw = scanned.trimmingCharacters(in: .whitespacesAndNewlines)
        if raw.hasPrefix("dsh-qr:") {
            let tok = String(raw.dropFirst("dsh-qr:".count)).trimmingCharacters(in: .whitespacesAndNewlines)
            return tok.isEmpty ? nil : tok
        }
        if let comps = URLComponents(string: raw),
           let items = comps.queryItems,
           let tok = items.first(where: { $0.name == "token" || $0.name == "qrToken" })?.value,
           !tok.isEmpty,
           (comps.path.contains("qr") || comps.path.contains("account-login")) {
            return tok
        }
        return nil
    }

    public func login(
        serverUrl: String = defaultServer,
        account: String,
        password: String,
        deviceName: String = "iPhone",
        stableId: String? = nil
    ) async throws -> AccountCredential {
        let base = try Self.normalizeServerURL(serverUrl)
        // Server & desktop plugin strictly enforce kind in ("pc", "android") for mobile/PC devices.
        var payload: [String: Any] = [
            "account": account.trimmingCharacters(in: .whitespacesAndNewlines),
            "password": password,
            "deviceName": deviceName,
            "kind": "android",
            "platform": "ios",
        ]
        if let stableId, !stableId.isEmpty {
            payload["stableId"] = stableId
        }
        let data: Data
        do {
            data = try await send(base: base, path: "/api/v1/auth/login", method: "POST", token: nil, body: payload)
        } catch let AccountClientError.httpError(status, code) where status == 400 && code == "field_invalid" {
            // Fallback in case server also restricts platform string to "android"
            payload["platform"] = "android"
            data = try await send(base: base, path: "/api/v1/auth/login", method: "POST", token: nil, body: payload)
        }
        let res = try JSONDecoder().decode(AccountSessionResponse.self, from: data)
        let cred = AccountCredential(
            serverUrl: base,
            accessToken: res.accessToken,
            refreshToken: res.refreshToken,
            userId: res.user.id,
            username: res.user.username,
            deviceId: res.device.id,
            user: res.user
        )
        let key = sessionKey(for: cred)
        sessionEpochs[key, default: 0] &+= 1
        tokenRevisions[key, default: 0] &+= 1
        latestCredentials[key] = cred
        return cred
    }

    public func refresh(credential: AccountCredential) async throws -> AccountCredential {
        let data = try await send(base: credential.serverUrl, path: "/api/v1/auth/refresh", method: "POST", token: nil, body: [
            "refreshToken": credential.refreshToken,
        ])
        struct RefreshResp: Decodable {
            let accessToken: String
            let refreshToken: String?
            let user: AccountUser?
        }
        let res = try JSONDecoder().decode(RefreshResp.self, from: data)
        return AccountCredential(
            serverUrl: credential.serverUrl,
            accessToken: res.accessToken,
            refreshToken: res.refreshToken ?? credential.refreshToken,
            userId: credential.userId,
            username: credential.username,
            deviceId: credential.deviceId,
            user: res.user ?? credential.user
        )
    }

    public func sendVerificationCode(serverUrl: String = defaultServer, email: String, purpose: String) async throws -> AccountChallenge {
        let base = try Self.normalizeServerURL(serverUrl)
        let data = try await send(base: base, path: "/api/v1/auth/verification/send", method: "POST", token: nil, body: [
            "email": email.trimmingCharacters(in: .whitespacesAndNewlines),
            "purpose": purpose,
        ])
        return try JSONDecoder().decode(AccountChallenge.self, from: data)
    }

    public func verifyCode(serverUrl: String = defaultServer, challengeId: String, code: String) async throws -> AccountProof {
        let base = try Self.normalizeServerURL(serverUrl)
        let data = try await send(base: base, path: "/api/v1/auth/verification/verify", method: "POST", token: nil, body: [
            "challengeId": challengeId,
            "code": code.trimmingCharacters(in: .whitespacesAndNewlines),
        ])
        return try JSONDecoder().decode(AccountProof.self, from: data)
    }

    public func register(
        serverUrl: String = defaultServer,
        username: String,
        email: String,
        password: String,
        nickname: String?,
        proof: String,
        deviceName: String = "iPhone",
        stableId: String? = nil
    ) async throws -> AccountCredential {
        let base = try Self.normalizeServerURL(serverUrl)
        var payload: [String: Any] = [
            "username": username.trimmingCharacters(in: .whitespacesAndNewlines),
            "email": email.trimmingCharacters(in: .whitespacesAndNewlines),
            "password": password,
            "proof": proof,
            "kind": "android",
            "platform": "ios",
            "deviceName": deviceName,
        ]
        if let stableId, !stableId.isEmpty {
            payload["stableId"] = stableId
        }
        if let nickname, !nickname.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            payload["nickname"] = nickname.trimmingCharacters(in: .whitespacesAndNewlines)
        }
        let data: Data
        do {
            data = try await send(base: base, path: "/api/v1/auth/register", method: "POST", token: nil, body: payload)
        } catch let AccountClientError.httpError(status, code) where status == 400 && code == "field_invalid" {
            payload["platform"] = "android"
            data = try await send(base: base, path: "/api/v1/auth/register", method: "POST", token: nil, body: payload)
        }
        let res = try JSONDecoder().decode(AccountSessionResponse.self, from: data)
        let cred = AccountCredential(
            serverUrl: base,
            accessToken: res.accessToken,
            refreshToken: res.refreshToken,
            userId: res.user.id,
            username: res.user.username,
            deviceId: res.device.id,
            user: res.user
        )
        let key = sessionKey(for: cred)
        sessionEpochs[key, default: 0] &+= 1
        tokenRevisions[key, default: 0] &+= 1
        latestCredentials[key] = cred
        return cred
    }

    public func resetPassword(serverUrl: String = defaultServer, email: String, password: String, proof: String) async throws {
        let base = try Self.normalizeServerURL(serverUrl)
        _ = try await send(base: base, path: "/api/v1/auth/reset-password", method: "POST", token: nil, body: [
            "email": email.trimmingCharacters(in: .whitespacesAndNewlines),
            "password": password,
            "proof": proof,
        ])
    }

    public func profile(credential: AccountCredential) async throws -> (user: AccountUser, updatedCredential: AccountCredential) {
        struct Envelope: Decodable { let user: AccountUser }
        let (data, updated) = try await authedSend(credential: credential, path: "/api/v1/me", method: "GET", body: nil)
        return (try JSONDecoder().decode(Envelope.self, from: data).user, updated)
    }

    public func updateProfile(credential: AccountCredential, nickname: String, bio: String) async throws -> (user: AccountUser, updatedCredential: AccountCredential) {
        struct Envelope: Decodable { let user: AccountUser }
        let (data, updated) = try await authedSend(credential: credential, path: "/api/v1/me", method: "PATCH", body: [
            "nickname": nickname.trimmingCharacters(in: .whitespacesAndNewlines),
            "bio": bio.trimmingCharacters(in: .whitespacesAndNewlines),
        ])
        return (try JSONDecoder().decode(Envelope.self, from: data).user, updated)
    }

    public func uploadAvatar(credential: AccountCredential, jpegData: Data) async throws -> AccountCredential {
        // Wire protocol matches Android AccountClient.kt: PUT /api/v1/me/avatar with JSON {"data": "<base64>"}
        struct Envelope: Decodable { let user: AccountUser? }
        let (data, updated) = try await authedSend(credential: credential, path: "/api/v1/me/avatar", method: "PUT", body: [
            "data": jpegData.base64EncodedString(),
        ])
        var result = updated
        if let user = (try? JSONDecoder().decode(Envelope.self, from: data))?.user {
            result.user = user
        }
        return result
    }

    public struct AvatarFetchResult: Sendable {
        public let data: Data?
        public let updatedCredential: AccountCredential
        public let notFound: Bool
        public let sessionExpired: Bool

        public init(data: Data?, updatedCredential: AccountCredential, notFound: Bool, sessionExpired: Bool = false) {
            self.data = data
            self.updatedCredential = updatedCredential
            self.notFound = notFound
            self.sessionExpired = sessionExpired
        }
    }

    /// Fetches the user's avatar image with automatic single-flight 401 token refresh so avatars never disappear after 15-min access token expiry.
    public func fetchAvatarDataWithRefresh(credential: AccountCredential) async -> AvatarFetchResult {
        let key = sessionKey(for: credential)
        let startEpoch = sessionEpochs[key, default: 0]
        let startGlobal = globalEpoch
        var startTokenRev = tokenRevisions[key, default: 0]
        var effective = latestCredentials[key] ?? credential
        for attempt in 0..<2 {
            var urlStr = effective.serverUrl + "/api/v1/me/avatar"
            if let v = effective.user?.avatarVersion, !v.isEmpty,
               let encoded = v.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) {
                urlStr += "?v=\(encoded)"
            }
            guard let url = URL(string: urlStr) else {
                return AvatarFetchResult(data: nil, updatedCredential: effective, notFound: false)
            }
            var req = URLRequest(url: url)
            req.timeoutInterval = 15
            req.setValue("Bearer \(effective.accessToken)", forHTTPHeaderField: "Authorization")
            req.setValue("no-cache", forHTTPHeaderField: "Cache-Control")
            guard let (data, resp) = try? await session.data(for: req),
                  let http = resp as? HTTPURLResponse else {
                return AvatarFetchResult(data: nil, updatedCredential: effective, notFound: false)
            }
            if http.statusCode == 401 {
                if attempt == 0 {
                    do {
                        let refreshed = try await serializedRefresh(
                            for: effective,
                            key: key,
                            startEpoch: startEpoch,
                            startGlobal: startGlobal,
                            startTokenRevision: startTokenRev
                        )
                        effective = refreshed
                        startTokenRev = tokenRevisions[key, default: 0]
                        continue
                    } catch let err as AccountClientError where err.isExplicitAuthRejection {
                        return AvatarFetchResult(data: nil, updatedCredential: effective, notFound: false, sessionExpired: true)
                    } catch {
                        return AvatarFetchResult(data: nil, updatedCredential: effective, notFound: false, sessionExpired: false)
                    }
                } else {
                    if sessionEpochs[key, default: 0] == startEpoch && globalEpoch == startGlobal {
                        latestCredentials.removeValue(forKey: key)
                    }
                    return AvatarFetchResult(data: nil, updatedCredential: effective, notFound: false, sessionExpired: true)
                }
            }
            if http.statusCode == 404 {
                let latest = resolveNonRegressingCredential(
                    key: key,
                    candidate: effective,
                    startEpoch: startEpoch,
                    startGlobal: startGlobal,
                    startTokenRevision: startTokenRev,
                    didRotate: false
                )
                return AvatarFetchResult(data: nil, updatedCredential: latest, notFound: true)
            }
            if (200..<300).contains(http.statusCode), !data.isEmpty {
                let latest = resolveNonRegressingCredential(
                    key: key,
                    candidate: effective,
                    startEpoch: startEpoch,
                    startGlobal: startGlobal,
                    startTokenRevision: startTokenRev,
                    didRotate: false
                )
                return AvatarFetchResult(data: data, updatedCredential: latest, notFound: false)
            }
            return AvatarFetchResult(data: nil, updatedCredential: effective, notFound: false)
        }
        return AvatarFetchResult(data: nil, updatedCredential: effective, notFound: false)
    }

    public func fetchAvatarData(credential: AccountCredential) async -> Data? {
        await fetchAvatarDataWithRefresh(credential: credential).data
    }

    public func changePassword(credential: AccountCredential, currentPassword: String, newPassword: String) async throws -> AccountCredential {
        let (_, updated) = try await authedSend(credential: credential, path: "/api/v1/me/password", method: "POST", body: [
            "currentPassword": currentPassword,
            "password": newPassword,
        ])
        return updated
    }

    public func devices(credential: AccountCredential) async throws -> (devices: [AccountDevice], updatedCredential: AccountCredential) {
        struct DeviceList: Decodable { let devices: [AccountDevice] }
        let (data, updated) = try await authedSend(credential: credential, path: "/api/v1/devices", method: "GET", body: nil)
        return (try JSONDecoder().decode(DeviceList.self, from: data).devices, updated)
    }

    public func removeDevice(credential: AccountCredential, deviceId: String) async throws -> AccountCredential {
        let encoded = deviceId.addingPercentEncoding(withAllowedCharacters: .urlPathAllowed.subtracting(CharacterSet(charactersIn: "/"))) ?? deviceId
        let (_, updated) = try await authedSend(credential: credential, path: "/api/v1/devices/\(encoded)", method: "DELETE", body: nil)
        return updated
    }

    public func previewQRLogin(credential: AccountCredential, qr: AccountLoginQR) async throws -> (preview: AccountQRLoginPreview, updatedCredential: AccountCredential) {
        guard qr.serverUrl == credential.serverUrl else {
            throw AccountClientError.httpError(400, "qr_server_mismatch")
        }
        let (data, updated) = try await authedSend(credential: credential, path: "/api/v1/auth/qr/preview", method: "POST", body: [
            "id": qr.id,
            "scanToken": qr.scanToken,
        ])
        let decoded = try JSONDecoder().decode(AccountQRLoginPreview.self, from: data)
        let preview = AccountQRLoginPreview(
            qrId: qr.id,
            token: qr.scanToken,
            deviceName: decoded.deviceName,
            platform: decoded.platform,
            confirmCode: decoded.confirmCode,
            expiresIn: decoded.expiresIn
        )
        return (preview, updated)
    }

    public func confirmQRLogin(credential: AccountCredential, qrId: String, scanToken: String, approve: Bool = true) async throws -> AccountCredential {
        let (_, updated) = try await authedSend(credential: credential, path: "/api/v1/auth/qr/confirm", method: "POST", body: [
            "id": qrId,
            "scanToken": scanToken,
            "approve": approve,
        ])
        return updated
    }

    public func issueRelayPairingToken(credential: AccountCredential, targetDeviceId: String) async throws -> (token: String, relayOrigin: String?, updatedCredential: AccountCredential) {
        let encoded = targetDeviceId.addingPercentEncoding(withAllowedCharacters: .urlPathAllowed.subtracting(CharacterSet(charactersIn: "/"))) ?? targetDeviceId
        let (data, updated) = try await authedSend(credential: credential, path: "/api/v1/devices/\(encoded)/relay-pair", method: "POST", body: [
            "deviceId": credential.deviceId,
            "platform": "ios"
        ])
        struct RelayPairResp: Decodable {
            let token: String?
            let pairToken: String?
            let relayOrigin: String?
            let origin: String?
        }
        let decoded = try JSONDecoder().decode(RelayPairResp.self, from: data)
        return (decoded.token ?? decoded.pairToken ?? updated.accessToken, decoded.relayOrigin ?? decoded.origin, updated)
    }

    public func logout(credential: AccountCredential) async {
        _ = try? await send(base: credential.serverUrl, path: "/api/v1/auth/logout", method: "POST", token: nil, body: [
            "refreshToken": credential.refreshToken,
        ])
    }

    /// App Store Guideline 5.1.1(v) in-app account deletion.
    /// Attempts `DELETE /api/v1/me` (with password confirmation) and falls back to `POST /api/v1/me/delete`.
    /// Returns `true` if server confirmed immediate deletion, or `false` if backend does not yet expose self-delete (caller clears local session & guides support confirmation).
    public func deleteAccount(credential: AccountCredential, password: String, onRefresh: @Sendable (AccountCredential) async -> Void = { _ in }) async throws -> Bool {
        let body: [String: Any] = ["password": password]
        do {
            _ = try await authedSend(credential: credential, path: "/api/v1/me", method: "DELETE", body: body, onRefresh: onRefresh)
            return true
        } catch let AccountClientError.httpError(status, _) where status == 404 || status == 405 {
            do {
                _ = try await authedSend(credential: credential, path: "/api/v1/me/delete", method: "POST", body: body, onRefresh: onRefresh)
                return true
            } catch let AccountClientError.httpError(s2, _) where s2 == 404 || s2 == 405 {
                await logout(credential: credential)
                return false
            }
        }
    }

    private func serializedRefresh(
        for credential: AccountCredential,
        key: String,
        startEpoch: UInt64,
        startGlobal: UInt64,
        startTokenRevision: UInt64
    ) async throws -> AccountCredential {
        if tokenRevisions[key, default: 0] > startTokenRevision,
           let cached = latestCredentials[key],
           !cached.accessToken.isEmpty {
            return cached
        }
        if let cached = latestCredentials[key],
           cached.accessToken != credential.accessToken,
           !cached.accessToken.isEmpty {
            return cached
        }
        if let existingTask = inFlightRefresh[key] {
            return try await existingTask.task.value
        }
        let task = Task<AccountCredential, Error> {
            do {
                return try await self.refresh(credential: credential)
            } catch let err as AccountClientError where err.isExplicitAuthRejection {
                throw AccountClientError.sessionExpired
            }
        }
        let id = UUID()
        inFlightRefresh[key] = (id, task)
        defer {
            if inFlightRefresh[key]?.id == id { inFlightRefresh.removeValue(forKey: key) }
        }
        do {
            let refreshed = try await task.value
            return resolveNonRegressingCredential(
                key: key,
                candidate: refreshed,
                startEpoch: startEpoch,
                startGlobal: startGlobal,
                startTokenRevision: startTokenRevision,
                didRotate: true
            )
        } catch let err as AccountClientError where err.isExplicitAuthRejection {
            if sessionEpochs[key, default: 0] == startEpoch && globalEpoch == startGlobal && tokenRevisions[key, default: 0] == startTokenRevision {
                latestCredentials.removeValue(forKey: key)
            }
            throw AccountClientError.sessionExpired
        }
    }

    private func authedSend(credential: AccountCredential, path: String, method: String, body: [String: Any]?, onRefresh: @Sendable (AccountCredential) async -> Void = { _ in }) async throws -> (Data, AccountCredential) {
        let key = sessionKey(for: credential)
        let startEpoch = sessionEpochs[key, default: 0]
        let startGlobal = globalEpoch
        let startTokenRev = tokenRevisions[key, default: 0]
        let effective = latestCredentials[key] ?? credential
        do {
            let data = try await send(base: effective.serverUrl, path: path, method: method, token: effective.accessToken, body: body)
            // Never overwrite a newer token V2 rotated concurrently by another request!
            let authoritative = resolveNonRegressingCredential(
                key: key,
                candidate: effective,
                startEpoch: startEpoch,
                startGlobal: startGlobal,
                startTokenRevision: startTokenRev,
                didRotate: false
            )
            return (data, authoritative)
        } catch let AccountClientError.httpError(status, _) where status == 401 {
            let refreshed = try await serializedRefresh(
                for: effective,
                key: key,
                startEpoch: startEpoch,
                startGlobal: startGlobal,
                startTokenRevision: startTokenRev
            )
            let postRefreshRev = tokenRevisions[key, default: 0]
            await onRefresh(refreshed)
            do {
                let data = try await send(base: refreshed.serverUrl, path: path, method: method, token: refreshed.accessToken, body: body)
                let authoritative = resolveNonRegressingCredential(
                    key: key,
                    candidate: refreshed,
                    startEpoch: startEpoch,
                    startGlobal: startGlobal,
                    startTokenRevision: postRefreshRev,
                    didRotate: false
                )
                return (data, authoritative)
            } catch let retryErr as AccountClientError where retryErr.isExplicitAuthRejection {
                if sessionEpochs[key, default: 0] == startEpoch && globalEpoch == startGlobal && tokenRevisions[key, default: 0] == postRefreshRev {
                    latestCredentials.removeValue(forKey: key)
                }
                throw AccountClientError.sessionExpired
            }
        }
    }

    private func send(base: String, path: String, method: String, token: String?, body: [String: Any]?) async throws -> Data {
        guard let url = URL(string: base + path) else { throw AccountClientError.invalidServerURL }
        var req = URLRequest(url: url)
        req.httpMethod = method
        req.timeoutInterval = 15
        if let token { req.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization") }
        if let body {
            req.setValue("application/json; charset=utf-8", forHTTPHeaderField: "Content-Type")
            req.httpBody = try JSONSerialization.data(withJSONObject: body)
        }
        let (data, response) = try await session.data(for: req)
        guard let http = response as? HTTPURLResponse else { throw URLError(.badServerResponse) }
        guard (200..<300).contains(http.statusCode) else {
            var code = "request_failed"
            if let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
               let err = obj["error"] as? String {
                code = err
            }
            throw AccountClientError.httpError(http.statusCode, code)
        }
        return data
    }
}
