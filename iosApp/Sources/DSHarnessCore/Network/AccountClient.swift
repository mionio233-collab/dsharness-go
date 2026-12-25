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

    public var isComputer: Bool {
        kind.lowercased() == "desktop" || remote != nil || platform.lowercased().contains("win") || platform.lowercased().contains("mac") || platform.lowercased().contains("linux")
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

public struct AccountQRLoginPreview: Codable, Sendable, Equatable, Identifiable {
    public var id: String { token }
    public let token: String
    public let deviceName: String
    public let platform: String
    public let confirmCode: String
    public let expiresIn: Int

    public init(token: String, deviceName: String, platform: String, confirmCode: String, expiresIn: Int) {
        self.token = token
        self.deviceName = deviceName
        self.platform = platform
        self.confirmCode = confirmCode
        self.expiresIn = expiresIn
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        token = try c.decodeIfPresent(String.self, forKey: .token) ?? ""
        deviceName = try c.decodeIfPresent(String.self, forKey: .deviceName) ?? "桌面端设备"
        platform = try c.decodeIfPresent(String.self, forKey: .platform) ?? "Desktop"
        confirmCode = try c.decodeIfPresent(String.self, forKey: .confirmCode) ?? "----"
        expiresIn = try c.decodeIfPresent(Int.self, forKey: .expiresIn) ?? 120
    }
}

public enum AccountClientError: Error, LocalizedError, Equatable {
    case invalidServerURL
    case sessionExpired
    case httpError(Int, String)

    public var errorDescription: String? {
        switch self {
        case .invalidServerURL: return "账号服务器地址必须使用有效的 HTTPS 地址。"
        case .sessionExpired: return "登录状态已过期，请重新登录账号。"
        case let .httpError(status, code):
            switch code {
            case "invalid_credentials": return "账号或密码不正确，请核对后重试。"
            case "user_exists", "email_taken", "username_taken": return "该用户名或邮箱已被注册。"
            case "invalid_code", "code_expired": return "验证码无效或已过期，请重新获取。"
            default: return "账号服务返回错误（HTTP \(status) · \(code)）"
            }
        }
    }
}

/// Native iOS client matching Android `AccountClient.kt` & `AccountRepository.kt` (with 401 refresh & QR approval).
public actor AccountClient {
    public static let defaultServer = "https://api.azusan.art/dsh-go-account"
    private let session: URLSession

    public init(session: URLSession = .shared) {
        self.session = session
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

    public func login(serverUrl: String = defaultServer, account: String, password: String, deviceName: String = "iPhone") async throws -> AccountCredential {
        let base = try Self.normalizeServerURL(serverUrl)
        let data = try await send(base: base, path: "/api/v1/auth/login", method: "POST", token: nil, body: [
            "account": account.trimmingCharacters(in: .whitespacesAndNewlines),
            "password": password,
            "deviceName": deviceName,
            "kind": "ios",
            "platform": "ios",
        ])
        let res = try JSONDecoder().decode(AccountSessionResponse.self, from: data)
        return AccountCredential(
            serverUrl: base,
            accessToken: res.accessToken,
            refreshToken: res.refreshToken,
            userId: res.user.id,
            username: res.user.username,
            deviceId: res.device.id,
            user: res.user
        )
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

    public func register(serverUrl: String = defaultServer, username: String, email: String, password: String, nickname: String?, proof: String, deviceName: String = "iPhone") async throws -> AccountCredential {
        let base = try Self.normalizeServerURL(serverUrl)
        var payload: [String: Any] = [
            "username": username.trimmingCharacters(in: .whitespacesAndNewlines),
            "email": email.trimmingCharacters(in: .whitespacesAndNewlines),
            "password": password,
            "proof": proof,
            "kind": "ios",
            "platform": "ios",
            "deviceName": deviceName,
        ]
        if let nickname, !nickname.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            payload["nickname"] = nickname.trimmingCharacters(in: .whitespacesAndNewlines)
        }
        let data = try await send(base: base, path: "/api/v1/auth/register", method: "POST", token: nil, body: payload)
        let res = try JSONDecoder().decode(AccountSessionResponse.self, from: data)
        return AccountCredential(
            serverUrl: base,
            accessToken: res.accessToken,
            refreshToken: res.refreshToken,
            userId: res.user.id,
            username: res.user.username,
            deviceId: res.device.id,
            user: res.user
        )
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
        guard let url = URL(string: credential.serverUrl + "/api/v1/me/avatar") else { throw AccountClientError.invalidServerURL }
        var cred = credential
        for attempt in 0..<2 {
            var req = URLRequest(url: url)
            req.httpMethod = "PUT"
            req.timeoutInterval = 20
            req.setValue("Bearer \(cred.accessToken)", forHTTPHeaderField: "Authorization")
            req.setValue("image/jpeg", forHTTPHeaderField: "Content-Type")
            req.httpBody = jpegData
            let (data, resp) = try await session.data(for: req)
            guard let http = resp as? HTTPURLResponse else { throw URLError(.badServerResponse) }
            if http.statusCode == 401 && attempt == 0 {
                cred = try await refresh(credential: cred)
                continue
            }
            guard (200..<300).contains(http.statusCode) else {
                throw AccountClientError.httpError(http.statusCode, String(data: data, encoding: .utf8) ?? "upload_failed")
            }
            return cred
        }
        throw AccountClientError.sessionExpired
    }

    public func fetchAvatarData(credential: AccountCredential) async -> Data? {
        guard let url = URL(string: credential.serverUrl + "/api/v1/me/avatar") else { return nil }
        var req = URLRequest(url: url)
        req.timeoutInterval = 15
        req.setValue("Bearer \(credential.accessToken)", forHTTPHeaderField: "Authorization")
        guard let (data, resp) = try? await session.data(for: req),
              let http = resp as? HTTPURLResponse,
              (200..<300).contains(http.statusCode),
              !data.isEmpty else { return nil }
        return data
    }

    public func changePassword(credential: AccountCredential, currentPassword: String, newPassword: String) async throws -> AccountCredential {
        let (_, updated) = try await authedSend(credential: credential, path: "/api/v1/me/password", method: "POST", body: [
            "currentPassword": currentPassword,
            "newPassword": newPassword,
        ])
        return updated
    }

    public func devices(credential: AccountCredential) async throws -> (devices: [AccountDevice], updatedCredential: AccountCredential) {
        struct DeviceList: Decodable { let devices: [AccountDevice] }
        let (data, updated) = try await authedSend(credential: credential, path: "/api/v1/devices", method: "GET", body: nil)
        return (try JSONDecoder().decode(DeviceList.self, from: data).devices, updated)
    }

    public func removeDevice(credential: AccountCredential, deviceId: String) async throws -> AccountCredential {
        let encoded = deviceId.addingPercentEncoding(withAllowedCharacters: .urlPathAllowed) ?? deviceId
        let (_, updated) = try await authedSend(credential: credential, path: "/api/v1/devices/\(encoded)", method: "DELETE", body: nil)
        return updated
    }

    public func previewQRLogin(credential: AccountCredential, qrToken: String) async throws -> (preview: AccountQRLoginPreview, updatedCredential: AccountCredential) {
        let (data, updated) = try await authedSend(credential: credential, path: "/api/v1/auth/qr/preview", method: "POST", body: ["token": qrToken])
        var preview = try JSONDecoder().decode(AccountQRLoginPreview.self, from: data)
        if preview.token.isEmpty {
            preview = AccountQRLoginPreview(token: qrToken, deviceName: preview.deviceName, platform: preview.platform, confirmCode: preview.confirmCode, expiresIn: preview.expiresIn)
        }
        return (preview, updated)
    }

    public func confirmQRLogin(credential: AccountCredential, qrToken: String) async throws -> AccountCredential {
        let (_, updated) = try await authedSend(credential: credential, path: "/api/v1/auth/qr/confirm", method: "POST", body: ["token": qrToken])
        return updated
    }

    public func issueRelayPairingToken(credential: AccountCredential, targetDeviceId: String) async throws -> (token: String, relayOrigin: String?, updatedCredential: AccountCredential) {
        let (data, updated) = try await authedSend(credential: credential, path: "/api/v1/devices/\(targetDeviceId)/relay-pair", method: "POST", body: [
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
    public func deleteAccount(credential: AccountCredential, password: String) async throws -> Bool {
        let body: [String: Any] = ["password": password]
        do {
            _ = try await authedSend(credential: credential, path: "/api/v1/me", method: "DELETE", body: body)
            return true
        } catch let AccountClientError.httpError(status, _) where status == 404 || status == 405 {
            do {
                _ = try await authedSend(credential: credential, path: "/api/v1/me/delete", method: "POST", body: body)
                return true
            } catch let AccountClientError.httpError(s2, _) where s2 == 404 || s2 == 405 {
                await logout(credential: credential)
                return false
            }
        }
    }

    private func authedSend(credential: AccountCredential, path: String, method: String, body: [String: Any]?) async throws -> (Data, AccountCredential) {
        do {
            let data = try await send(base: credential.serverUrl, path: path, method: method, token: credential.accessToken, body: body)
            return (data, credential)
        } catch let AccountClientError.httpError(status, _) where status == 401 {
            let refreshed = try await refresh(credential: credential)
            let data = try await send(base: refreshed.serverUrl, path: path, method: method, token: refreshed.accessToken, body: body)
            return (data, refreshed)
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
