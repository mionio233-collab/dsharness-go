import CryptoKit
import Foundation
import Network
import Security

/// TLS pinning delegate matching Android `MobileGateway.kt` SHA-256 CA certificate identity verification.
/// When `caBase64` is supplied, pins the `SecTrust` anchor strictly to that DER CA certificate after
/// verifying its SHA-256 fingerprint equals `expectedInstanceHex` (so self-signed desktop leaf certs validate cleanly).
final class DesktopGatewayTLSDelegate: NSObject, URLSessionDelegate, Sendable {
    private let expectedInstanceHex: String?
    private let pinnedCADER: Data?
    let hasPin: Bool
    private let allowBootstrapCAFetch: Bool

    init(expectedInstanceHex: String?, caBase64: String? = nil, allowBootstrapCAFetch: Bool = false) {
        hasPin = caBase64 != nil || expectedInstanceHex != nil
        self.expectedInstanceHex = caBase64 == nil ? expectedInstanceHex?.lowercased() : nil
        if let caBase64, let der = Data(base64Encoded: caBase64), der.count <= 16_384 {
            let digest = SHA256.hash(data: der).map { String(format: "%02x", $0) }.joined()
            if expectedInstanceHex == nil || digest == expectedInstanceHex?.lowercased() {
                self.pinnedCADER = der
            } else {
                self.pinnedCADER = nil
            }
        } else {
            self.pinnedCADER = nil
        }
        self.allowBootstrapCAFetch = allowBootstrapCAFetch
    }

    func urlSession(
        _ session: URLSession,
        didReceive challenge: URLAuthenticationChallenge,
        completionHandler: @escaping (URLSession.AuthChallengeDisposition, URLCredential?) -> Void
    ) {
        guard challenge.protectionSpace.authenticationMethod == NSURLAuthenticationMethodServerTrust,
              let trust = challenge.protectionSpace.serverTrust else {
            completionHandler(.performDefaultHandling, nil)
            return
        }
        if !hasPin && !allowBootstrapCAFetch {
            completionHandler(.performDefaultHandling, nil)
        } else if hasPin ? accepts(trust) : allowBootstrapCAFetch {
            completionHandler(.useCredential, URLCredential(trust: trust))
        } else {
            completionHandler(.cancelAuthenticationChallenge, nil)
        }
    }

    func accepts(_ trust: SecTrust) -> Bool {
        guard hasPin else { return SecTrustEvaluateWithError(trust, nil) }
        let anchor: SecCertificate?
        if let pinnedCADER {
            anchor = SecCertificateCreateWithData(nil, pinnedCADER as CFData)
        } else if let expectedInstanceHex,
                  let chain = SecTrustCopyCertificateChain(trust) as? [SecCertificate] {
            anchor = chain.first {
                let der = SecCertificateCopyData($0) as Data
                return SHA256.hash(data: der).map { String(format: "%02x", $0) }.joined() == expectedInstanceHex
            }
        } else {
            return false
        }
        guard let anchor,
              SecTrustSetAnchorCertificates(trust, [anchor] as CFArray) == errSecSuccess,
              SecTrustSetAnchorCertificatesOnly(trust, true) == errSecSuccess else { return false }
        return SecTrustEvaluateWithError(trust, nil)
    }
}

public enum DesktopGatewayError: Error, LocalizedError {
    case unauthorized
    case approvalRequired
    case unsupportedGateway
    case httpError(Int, String)

    public var errorDescription: String? {
        switch self {
        case .unauthorized: return "电脑端连接授权已失效（HTTP 401），请确认电脑在线并重试或重新配对。"
        case .approvalRequired: return "电脑尚未允许这台手机连接（HTTP 403）：请在电脑插件「同账号远程连接」里点击待处理的「请求连接」→「安全码一致，允许连接」，然后重试。"
        case .unsupportedGateway: return "电脑端未开启原生移动访问接口，请升级至 dsh-go-workspace@0.6.4-desktop.16+。"
        case let .httpError(code, body): return "电脑端请求失败（HTTP \(code)）：\(body.prefix(140))"
        }
    }
}

/// Native iOS client speaking the exact `dsh-go-workspace@0.6.4-desktop.16` protocol:
/// - Same-account end-to-end encrypted WebSocket-to-TLS `AccountRelayProxy` + `/mobile-access/auth/native-account-pair`
/// - LAN `/mobile-access/auth/native-pair` + Cookie (`dsh_ma_session`) + `x-dsh-mobile-csrf` + `native-renew`
/// - Remote session history, SSE streaming, remote file read/write, and desktop providers/extensions.
public actor DesktopGatewayClient {
    private var credential: DesktopCredential?
    private var session: URLSession
    private var relayProxy: AccountRelayProxy?
    private var relayPort: UInt16?
    private var accountCredentialProvider: (@Sendable (_ forceRefresh: Bool) async -> AccountCredential?)?
    private var inFlightRenew: Task<DesktopCredential, Error>?
    private var inFlightRelayRestart: Task<Void, Never>?

    public init(credential: DesktopCredential? = nil) {
        self.credential = credential
        let delegate = DesktopGatewayTLSDelegate(expectedInstanceHex: credential?.instanceId, caBase64: credential?.caBase64)
        self.session = Self.makeSession(delegate: delegate, relay: credential?.relay != nil)
    }

    private static func makeSession(delegate: DesktopGatewayTLSDelegate, relay: Bool) -> URLSession {
        let config = URLSessionConfiguration.ephemeral
        config.httpShouldSetCookies = false
        config.httpCookieStorage = nil
        config.urlCache = nil
        config.requestCachePolicy = .reloadIgnoringLocalCacheData
        config.timeoutIntervalForRequest = relay ? 90 : 45
        config.timeoutIntervalForResource = 300
        // Cap parallel relay TCP connections to 2 so URLSession reuses HTTP/1.1 Keep-Alive tunnels
        // instead of opening 6-14 simultaneous WebSockets + TLS handshakes and tripping desktop busy limits.
        if relay {
            config.httpMaximumConnectionsPerHost = 2
        }
        return URLSession(configuration: config, delegate: delegate, delegateQueue: nil)
    }

    public func currentCredential() -> DesktopCredential? { credential }

    private func transportBaseOrigin(for cred: DesktopCredential) -> String {
        if let port = relayPort {
            return "https://127.0.0.1:\(port)"
        }
        return cred.origin.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
    }

    private func transportNativeApiBase(for cred: DesktopCredential) -> String {
        transportBaseOrigin(for: cred) + "/mobile-access/native/api/v1"
    }

    private static func canonicalHostHeader(for origin: String) -> String? {
        guard let url = URL(string: origin), let host = url.host else { return nil }
        if let port = url.port, port != 443 {
            return "\(host):\(port)"
        }
        return host
    }

    /// Restores persisted credentials at app cold launch (including restarting same-account direct TLS relay tunnel).
    public func restore(
        credential: DesktopCredential,
        accountCredentialProvider: (@Sendable (_ forceRefresh: Bool) async -> AccountCredential?)? = nil
    ) async {
        relayProxy?.stop()
        relayProxy = nil
        relayPort = nil
        inFlightRenew = nil
        inFlightRelayRestart = nil
        self.credential = credential
        if let accountCredentialProvider {
            self.accountCredentialProvider = accountCredentialProvider
        }

        let delegate = DesktopGatewayTLSDelegate(
            expectedInstanceHex: credential.caBase64 != nil ? credential.instanceId : nil,
            caBase64: credential.caBase64
        )
        if let target = credential.relay, let provider = self.accountCredentialProvider {
            do {
                let proxy = try AccountRelayProxy(target: target, destinationOrigin: credential.origin, credentialProvider: provider)
                let port = try await proxy.start()
                self.relayProxy = proxy
                self.relayPort = port
                self.session.invalidateAndCancel()
                self.session = Self.makeSession(delegate: delegate, relay: true)
                return
            } catch {
                // Fall through to direct session; next ensureRelayHealthy() call will retry restarting relay
            }
        }
        self.session.invalidateAndCancel()
        self.session = Self.makeSession(delegate: delegate, relay: false)
    }

    /// Ensures the loopback `AccountRelayProxy` listener and `URLSession` pool are alive (recovers seamlessly
    /// after iOS background suspension reclaims `NWListener` or after the desktop's 8-minute relay rotation).
    public func ensureRelayHealthy(forceRestart: Bool = false) async {
        guard let cred = self.credential,
              let target = cred.relay,
              let provider = self.accountCredentialProvider else { return }
        if !forceRestart, let proxy = self.relayProxy, proxy.isAlive, self.relayPort != nil {
            return
        }
        if let existing = inFlightRelayRestart {
            await existing.value
            return
        }
        let task = Task<Void, Never> {
            self.relayProxy?.stop()
            self.relayProxy = nil
            self.relayPort = nil
            let oldSession = self.session
            do {
                let proxy = try AccountRelayProxy(target: target, destinationOrigin: cred.origin, credentialProvider: provider)
                let port = try await proxy.start()
                let delegate = DesktopGatewayTLSDelegate(
                    expectedInstanceHex: cred.caBase64 != nil ? cred.instanceId : nil,
                    caBase64: cred.caBase64
                )
                self.relayProxy = proxy
                self.relayPort = port
                self.session.invalidateAndCancel()
                self.session = Self.makeSession(delegate: delegate, relay: true)
                oldSession.invalidateAndCancel()
            } catch {
                // Keep state clean so subsequent calls can retry starting the listener
            }
        }
        inFlightRelayRestart = task
        await task.value
        inFlightRelayRestart = nil
    }

    /// Connects to an online same-account computer over the end-to-end TLS WebSocket tunnel
    /// matching Android `MobileGateway.pairAccount` (`POST /mobile-access/auth/native-account-pair`).
    public func pairAccount(
        computer: AccountDevice,
        account: AccountCredential,
        accountCredentialProvider: @escaping @Sendable (_ forceRefresh: Bool) async -> AccountCredential?
    ) async throws -> DesktopCredential {
        guard let remote = computer.remote else {
            throw DesktopGatewayError.httpError(400, "电脑未开启远程连接")
        }
        let origin = remote.origin.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        guard let originURL = URL(string: origin),
              originURL.scheme?.lowercased() == "https",
              originURL.host == "127.0.0.1" else {
            throw AccountRelayError.invalidOrigin
        }
        guard let caData = Data(base64Encoded: remote.ca), caData.count <= 16_384 else {
            throw DesktopPairingError.invalidPairingInput
        }
        let caDigest = SHA256.hash(data: caData).map { String(format: "%02x", $0) }.joined()
        guard caDigest == remote.instanceId.lowercased() else {
            throw DesktopGatewayError.httpError(400, "电脑安全证书指纹不匹配")
        }

        let target = AccountRelayTarget(serverUrl: account.serverUrl, computerId: computer.id, accountUserId: account.userId)
        let proxy = try AccountRelayProxy(target: target, destinationOrigin: origin, credentialProvider: accountCredentialProvider)
        let localPort: UInt16
        do {
            localPort = try await proxy.start()
        } catch {
            proxy.stop()
            throw error
        }

        let delegate = DesktopGatewayTLSDelegate(expectedInstanceHex: remote.instanceId, caBase64: remote.ca)
        let relaySession = Self.makeSession(delegate: delegate, relay: true)

        do {
            guard let pairURL = URL(string: "https://127.0.0.1:\(localPort)/mobile-access/auth/native-account-pair") else {
                throw DesktopPairingError.invalidOriginScheme
            }
            var req = URLRequest(url: pairURL)
            req.httpMethod = "POST"
            req.timeoutInterval = 120
            req.setValue("application/json", forHTTPHeaderField: "Content-Type")
            req.setValue("application/json", forHTTPHeaderField: "Accept")
            req.setValue(origin, forHTTPHeaderField: "Origin")
            if let hostHeader = Self.canonicalHostHeader(for: origin) {
                req.setValue(hostHeader, forHTTPHeaderField: "Host")
            }
            req.httpBody = Data("{}".utf8)

            let (data, response) = try await relaySession.data(for: req)
            guard let http = response as? HTTPURLResponse else { throw URLError(.badServerResponse) }
            if http.statusCode == 403 { throw DesktopGatewayError.approvalRequired }
            if http.statusCode == 401 { throw DesktopGatewayError.unauthorized }
            if http.statusCode == 409 { throw DesktopGatewayError.httpError(409, "桌面配对设备数量已达上限，请在电脑端移除不用的设备。") }
            if http.statusCode == 429 { throw DesktopGatewayError.httpError(429, "连接尝试过于频繁，请稍后再试。") }
            guard (200..<300).contains(http.statusCode) else {
                throw DesktopGatewayError.httpError(http.statusCode, String(data: data, encoding: .utf8) ?? "")
            }

            let decoded = try JSONDecoder().decode(NativeAuthSessionResponse.self, from: data)
            let sessionCookie = decoded.sessionToken.map { "dsh_ma_session=\($0)" } ?? Self.extractCookieHeader(from: http)
            let cred = DesktopCredential(
                origin: origin,
                instanceId: remote.instanceId,
                deviceId: decoded.deviceId ?? UUID().uuidString,
                deviceToken: decoded.deviceToken ?? decoded.token ?? "",
                deviceExpiresAt: decoded.deviceExpiresAt ?? decoded.expiresAt ?? Int64(Date().addingTimeInterval(30 * 86400).timeIntervalSince1970 * 1000),
                caBase64: remote.ca,
                sessionCookie: sessionCookie,
                csrfToken: decoded.csrfToken,
                sessionExpiresAt: decoded.sessionExpiresAt,
                computerName: computer.name,
                relay: target
            )
            self.relayProxy?.stop()
            self.relayProxy = proxy
            self.relayPort = localPort
            self.accountCredentialProvider = accountCredentialProvider
            self.inFlightRenew = nil
            self.inFlightRelayRestart = nil
            self.credential = cred
            self.session.invalidateAndCancel()
            self.session = relaySession
            return cred
        } catch {
            proxy.stop()
            relaySession.invalidateAndCancel()
            throw error
        }
    }

    private struct NativeAuthSessionResponse: Decodable {
        let instanceId: String?
        let deviceId: String?
        let sessionToken: String?
        let csrfToken: String?
        let sessionExpiresAt: Int64?
        let deviceToken: String?
        let token: String?
        let deviceExpiresAt: Int64?
        let expiresAt: Int64?
    }

    public func pair(payload: DesktopPairingPayload, deviceName: String, computerName: String? = nil) async throws -> DesktopCredential {
        relayProxy?.stop()
        relayProxy = nil
        let caBase64: String?
        if let provided = payload.caBase64 {
            caBase64 = provided
        } else if payload.requiresPrivateCA {
            caBase64 = try await fetchAndVerifyCA(origin: payload.origin, expectedInstance: payload.instanceId)
        } else {
            caBase64 = nil
        }

        let pinnedSession = Self.makeSession(
            delegate: DesktopGatewayTLSDelegate(
                expectedInstanceHex: payload.requiresPrivateCA ? payload.instanceId : nil,
                caBase64: caBase64
            ),
            relay: false
        )

        // Match Android MobileGateway.kt: `/mobile-access/auth/native-pair` (with legacy fallback `/mobile-access/api/auth/native-pair`)
        let candidatePaths = ["/mobile-access/auth/native-pair", "/mobile-access/api/auth/native-pair"]
        var responseData: Data?
        var responseHTTP: HTTPURLResponse?
        var lastError: Error = DesktopGatewayError.unsupportedGateway

        for path in candidatePaths {
            guard let pairURL = URL(string: "\(payload.origin)\(path)") else { continue }
            var req = URLRequest(url: pairURL)
            req.httpMethod = "POST"
            req.timeoutInterval = 15
            req.setValue("application/json", forHTTPHeaderField: "Content-Type")
            req.setValue("application/json", forHTTPHeaderField: "Accept")
            req.setValue(payload.origin, forHTTPHeaderField: "Origin")
            req.httpBody = try JSONSerialization.data(withJSONObject: [
                "token": payload.token,
                "label": deviceName.trimmingCharacters(in: .whitespacesAndNewlines),
            ])
            do {
                let (data, response) = try await pinnedSession.data(for: req)
                guard let http = response as? HTTPURLResponse else { continue }
                if http.statusCode == 404 { continue }
                if http.statusCode == 401 { throw DesktopGatewayError.unauthorized }
                guard (200..<300).contains(http.statusCode) else {
                    throw DesktopGatewayError.httpError(http.statusCode, String(data: data, encoding: .utf8) ?? "")
                }
                responseData = data
                responseHTTP = http
                break
            } catch {
                lastError = error
            }
        }

        guard let data = responseData, let http = responseHTTP else { throw lastError }

        let decoded = try JSONDecoder().decode(NativeAuthSessionResponse.self, from: data)
        let cookieHeader = decoded.sessionToken.map { "dsh_ma_session=\($0)" } ?? Self.extractCookieHeader(from: http)
        let token = decoded.deviceToken ?? decoded.token ?? payload.token
        let cred = DesktopCredential(
            origin: payload.origin,
            instanceId: payload.instanceId,
            deviceId: decoded.deviceId ?? UUID().uuidString,
            deviceToken: token,
            deviceExpiresAt: decoded.deviceExpiresAt ?? decoded.expiresAt ?? Int64(Date().addingTimeInterval(30 * 86400).timeIntervalSince1970 * 1000),
            caBase64: caBase64,
            sessionCookie: cookieHeader,
            csrfToken: decoded.csrfToken,
            sessionExpiresAt: decoded.sessionExpiresAt,
            computerName: computerName
        )
        self.inFlightRenew = nil
        self.credential = cred
        self.session.invalidateAndCancel()
        self.session = pinnedSession
        return cred
    }

    /// Serialized session renewal matching Android `MobileGateway.authenticate` — prevents concurrent 401 storms from tripping `renewLimiter` (HTTP 429).
    public func renewSession() async throws -> DesktopCredential {
        if let existing = inFlightRenew {
            return try await existing.value
        }
        let task = Task<DesktopCredential, Error> {
            guard var cred = self.credential else { throw DesktopGatewayError.unauthorized }
            await self.ensureRelayHealthy(forceRestart: false)

            var lastTransportError: Error?
            var responseTuple: (Data, URLResponse)?
            for attempt in 0..<2 {
                guard let url = URL(string: "\(self.transportBaseOrigin(for: cred))/mobile-access/auth/native-renew") else {
                    throw DesktopPairingError.invalidOriginScheme
                }
                var req = URLRequest(url: url)
                req.httpMethod = "POST"
                req.timeoutInterval = cred.relay != nil ? 45 : 30
                req.setValue("application/json", forHTTPHeaderField: "Content-Type")
                req.setValue("application/json", forHTTPHeaderField: "Accept")
                req.setValue(cred.origin, forHTTPHeaderField: "Origin")
                if self.relayPort != nil, let hostHeader = Self.canonicalHostHeader(for: cred.origin) {
                    req.setValue(hostHeader, forHTTPHeaderField: "Host")
                }
                req.httpBody = try JSONSerialization.data(withJSONObject: [
                    "deviceToken": cred.deviceToken,
                ])
                do {
                    responseTuple = try await self.session.data(for: req)
                    break
                } catch let urlErr as URLError where attempt == 0 && cred.relay != nil {
                    lastTransportError = urlErr
                    await self.ensureRelayHealthy(forceRestart: true)
                }
            }
            guard let (data, response) = responseTuple else {
                throw lastTransportError ?? URLError(.cannotConnectToHost)
            }
            guard let http = response as? HTTPURLResponse, (200..<300).contains(http.statusCode) else {
                let code = (response as? HTTPURLResponse)?.statusCode ?? 0
                if code == 429 {
                    throw DesktopGatewayError.httpError(429, "刷新会话过于频繁，请稍后再试。")
                }
                throw DesktopGatewayError.unauthorized
            }
            if let decoded = try? JSONDecoder().decode(NativeAuthSessionResponse.self, from: data) {
                if let st = decoded.sessionToken, !st.isEmpty {
                    cred.sessionCookie = "dsh_ma_session=\(st)"
                }
                if let csrf = decoded.csrfToken, !csrf.isEmpty {
                    cred.csrfToken = csrf
                }
                if let exp = decoded.sessionExpiresAt {
                    cred.sessionExpiresAt = exp
                }
            } else if let cookie = Self.extractCookieHeader(from: http), !cookie.isEmpty {
                cred.sessionCookie = cookie
            }
            self.credential = cred
            return cred
        }
        inFlightRenew = task
        defer { inFlightRenew = nil }
        return try await task.value
    }

    public func disconnect() {
        inFlightRenew?.cancel()
        inFlightRenew = nil
        inFlightRelayRestart?.cancel()
        inFlightRelayRestart = nil
        relayProxy?.stop()
        relayProxy = nil
        relayPort = nil
        credential = nil
    }

    // MARK: - Health, Workspaces & Remote Sessions

    public func fetchHealth() async throws {
        _ = try await request(method: "GET", path: "healthz", body: nil)
    }

    public func fetchChatWorkspaces() async throws -> [RemoteChatWorkspace] {
        struct WorkspaceList: Decodable { let items: [RemoteChatWorkspace] }
        let list: WorkspaceList = try await get(path: "chat/workspaces")
        return list.items
    }

    public func createChatWorkspace(rootId: String, path: String) async throws -> RemoteChatWorkspace {
        struct CreatedEnvelope: Decodable { let workspace: RemoteChatWorkspace }
        let body = try JSONSerialization.data(withJSONObject: [
            "rootId": rootId.trimmingCharacters(in: .whitespacesAndNewlines),
            "path": path.trimmingCharacters(in: CharacterSet(charactersIn: "/ ")),
        ])
        let data = try await request(method: "POST", path: "chat/workspaces", body: body)
        return try JSONDecoder().decode(CreatedEnvelope.self, from: data).workspace
    }

    public func renameChatWorkspace(workspaceId: String, title: String) async throws -> RemoteChatWorkspace {
        struct RenamedEnvelope: Decodable { let workspace: RemoteChatWorkspace }
        let body = try JSONSerialization.data(withJSONObject: ["title": title])
        let data = try await request(method: "PATCH", path: "chat/workspaces/\(encodeSegment(workspaceId))", body: body)
        return try JSONDecoder().decode(RenamedEnvelope.self, from: data).workspace
    }

    public func deleteChatWorkspace(workspaceId: String) async throws {
        _ = try await request(method: "DELETE", path: "chat/workspaces/\(encodeSegment(workspaceId))", body: nil)
    }

    public func fetchSessions() async throws -> [RemoteSessionSummary] {
        struct SessionList: Decodable { let items: [RemoteSessionSummary] }
        let list: SessionList = try await get(path: "chat/sessions")
        return list.items
    }

    public func createSession(workspaceId: String, agentPreset: String? = nil) async throws -> String {
        struct CreatedSessionBody: Decodable { let id: String }
        struct CreatedEnvelope: Decodable { let session: CreatedSessionBody }
        var obj: [String: Any] = [
            "workspaceId": workspaceId,
            "clientRequestId": UUID().uuidString,
        ]
        if let preset = agentPreset, !preset.isEmpty {
            obj["agentPreset"] = preset
        }
        let data = try await post(path: "chat/sessions", jsonObject: obj)
        return try JSONDecoder().decode(CreatedEnvelope.self, from: data).session.id
    }

    public func renameSession(sessionId: String, title: String) async throws {
        let body = try JSONSerialization.data(withJSONObject: ["title": title])
        _ = try await request(method: "PATCH", path: "chat/sessions/\(encodeSegment(sessionId))", body: body)
    }

    public func forkSession(sessionId: String, atSeq: Int? = nil) async throws -> String {
        struct ForkedEnvelope: Decodable { let sessionId: String }
        var obj: [String: Any] = [:]
        if let atSeq { obj["atSeq"] = atSeq }
        let data = try await post(path: "chat/sessions/\(encodeSegment(sessionId))/fork", jsonObject: obj)
        return try JSONDecoder().decode(ForkedEnvelope.self, from: data).sessionId
    }

    public func archiveSession(sessionId: String) async throws {
        _ = try await post(path: "chat/sessions/\(encodeSegment(sessionId))/archive", jsonObject: [:])
    }

    public func fetchSessionHistory(sessionId: String, beforeSeq: Int? = nil, maxMessages: Int = 100) async throws -> RemoteHistoryPayload {
        // Mirror Android fallback page sizes (100 -> 50 -> 25 -> default) so very large desktop sessions still load cleanly
        let candidates: [Int?] = beforeSeq == nil ? [maxMessages, 50, 25, nil] : [maxMessages]
        var lastError: Error = URLError(.badServerResponse)
        for size in candidates {
            var queryParts: [String] = []
            if let size { queryParts.append("maxMessages=\(size)") }
            if let beforeSeq { queryParts.append("beforeSeq=\(beforeSeq)") }
            let querySuffix = queryParts.isEmpty ? "" : "?\(queryParts.joined(separator: "&"))"
            let path = "chat/sessions/\(encodeSegment(sessionId))/messages\(querySuffix)"
            do {
                let data = try await request(method: "GET", path: path, body: nil)
                return RemoteHistoryParser.parse(data: data, sessionId: sessionId)
            } catch {
                lastError = error
                if case DesktopGatewayError.unauthorized = error { throw error }
            }
        }
        throw lastError
    }

    public func fetchSessionMessages(sessionId: String) async throws -> [ChatMessage] {
        try await fetchSessionHistory(sessionId: sessionId).messages
    }

    public func sendMessage(sessionId: String, text: String, steer: Bool = false) async throws {
        let body: [String: Any] = [
            "text": text,
            "mode": steer ? "steer" : "queue",
            "clientTimeZone": TimeZone.current.identifier,
            "clientRequestId": UUID().uuidString,
        ]
        _ = try await post(path: "chat/sessions/\(encodeSegment(sessionId))/messages", jsonObject: body)
    }

    public func cancelSession(sessionId: String) async throws {
        _ = try await post(path: "chat/runs/\(encodeSegment(sessionId))/cancel", jsonObject: [:])
    }

    public func editLatestMessage(sessionId: String, seq: Int, text: String) async throws -> String {
        struct ForkedEnvelope: Decodable { let sessionId: String }
        let body: [String: Any] = [
            "seq": seq,
            "text": text,
            "clientTimeZone": TimeZone.current.identifier,
            "clientRequestId": UUID().uuidString,
        ]
        let data = try await post(path: "chat/sessions/\(encodeSegment(sessionId))/edit-latest", jsonObject: body)
        return try JSONDecoder().decode(ForkedEnvelope.self, from: data).sessionId
    }

    public func editSessionMessage(sessionId: String, messageId: String, text: String) async throws {
        if let seqStr = messageId.split(separator: "-").last, let seq = Int(seqStr) {
            _ = try await editLatestMessage(sessionId: sessionId, seq: seq, text: text)
            return
        }
        try await sendMessage(sessionId: sessionId, text: text, steer: false)
    }

    public func fetchSessionTodos(sessionId: String) async throws -> [RemoteTodoItem] {
        try await fetchSessionHistory(sessionId: sessionId, maxMessages: 30).todos
    }

    public func fetchSessionCommands(sessionId: String) async throws -> [RemoteSlashCommand] {
        struct CmdEnvelope: Decodable { let items: [RemoteSlashCommand] }
        let res: CmdEnvelope = try await get(path: "chat/sessions/\(encodeSegment(sessionId))/commands")
        return res.items
    }

    /// Desktop plugin `router.ts` serves the global model catalog at `GET /api/v1/settings/models` (with optional `chat/models` fallback).
    public func fetchModelCatalog() async throws -> RemoteSessionModels {
        do {
            return try await get(path: "settings/models")
        } catch let DesktopGatewayError.httpError(code, _) where code == 404 {
            return try await get(path: "chat/models")
        }
    }

    public func fetchSessionModels(sessionId: String) async throws -> RemoteSessionModels {
        try await get(path: "chat/sessions/\(encodeSegment(sessionId))/models")
    }

    public func selectSessionModel(sessionId: String, selection: RemoteModelSelection) async throws -> RemoteModelSelection {
        struct SelectedEnvelope: Decodable { let selected: RemoteModelSelection }
        let encoded = try JSONEncoder().encode(selection)
        let data = try await request(method: "PUT", path: "chat/sessions/\(encodeSegment(sessionId))/model", body: encoded)
        return try JSONDecoder().decode(SelectedEnvelope.self, from: data).selected
    }

    public func fetchAgentPresets() async throws -> [RemoteAgentPreset] {
        struct PresetEnvelope: Decodable { let items: [RemoteAgentPreset] }
        let res: PresetEnvelope = try await get(path: "chat/agent-presets")
        return res.items
    }

    public func readChatAsset(sessionId: String, path: String) async throws -> (data: Data, contentType: String?) {
        let encodedPath = encodeQueryValue(path)
        return try await requestWithContentType(method: "GET", path: "chat/sessions/\(encodeSegment(sessionId))/asset?path=\(encodedPath)", body: nil)
    }

    /// Real-time desktop event WebSocket (`/mobile-access/native/api/v1/events`) matching `DshClient.kt`.
    /// Uses `PinnedEventWebSocket` so exact `Host`, `Origin`, and `Cookie` headers survive `AccountRelayProxy` loopback tunnels!
    public func subscribeWorkspaceEvents() -> AsyncStream<RemoteStreamEvent> {
        AsyncStream { continuation in
            let loopTask = Task {
                var backoffSeconds: UInt64 = 1
                while !Task.isCancelled {
                    guard var cred = self.credential else {
                        continuation.yield(.connected(false))
                        break
                    }
                    await self.ensureRelayHealthy(forceRestart: false)
                    let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
                    if cred.sessionCookie == nil || cred.sessionCookie?.isEmpty == true ||
                       (cred.sessionExpiresAt != nil && cred.sessionExpiresAt! <= nowMs + 30_000) {
                        if let renewed = try? await self.renewSession() {
                            cred = renewed
                        }
                    }

                    guard let originURL = URL(string: cred.origin),
                          let originHost = originURL.host else { break }
                    let useTLS = originURL.scheme?.lowercased() != "http"
                    let connectHost: String
                    let connectPort: UInt16
                    if let port = self.relayPort {
                        connectHost = "127.0.0.1"
                        connectPort = port
                    } else {
                        connectHost = originHost
                        connectPort = UInt16(originURL.port ?? (useTLS ? 443 : 80))
                    }
                    let hostHeader = Self.canonicalHostHeader(for: cred.origin) ?? originHost

                    final class BoolBox: @unchecked Sendable {
                        private let lock = NSLock()
                        private var val = false
                        func setTrue() { lock.lock(); val = true; lock.unlock() }
                        var value: Bool { lock.lock(); defer { lock.unlock() }; return val }
                    }
                    let openedBox = BoolBox()
                    var needsRenew = false
                    do {
                        let closeCode = try await PinnedEventWebSocket.run(
                            connectHost: connectHost,
                            connectPort: connectPort,
                            useTLS: useTLS,
                            sniHost: originHost,
                            expectedInstanceHex: cred.caBase64 != nil ? cred.instanceId : nil,
                            caBase64: cred.caBase64,
                            path: "/mobile-access/native/api/v1/events",
                            hostHeader: hostHeader,
                            origin: cred.origin,
                            cookie: cred.sessionCookie,
                            onConnected: {
                                openedBox.setTrue()
                                continuation.yield(.connected(true))
                            },
                            onMessage: { text in
                                if let event = Self.parseWorkspaceEvent(text: text) {
                                    continuation.yield(event)
                                }
                            }
                        )
                        if closeCode == 4001 {
                            needsRenew = true
                        }
                    } catch PinnedEventWebSocketError.unauthorized {
                        needsRenew = true
                    } catch {
                        // Transient drop or tunnel restart: retry with bounded exponential backoff.
                    }

                    let opened = openedBox.value
                    if opened { backoffSeconds = 1 }
                    continuation.yield(.connected(false))
                    if Task.isCancelled { break }
                    if !opened && cred.relay != nil {
                        await self.ensureRelayHealthy(forceRestart: true)
                    }
                    if needsRenew || !opened {
                        _ = try? await self.renewSession()
                    }
                    try? await Task.sleep(nanoseconds: backoffSeconds * 1_000_000_000)
                    backoffSeconds = min(backoffSeconds * 2, 16)
                }
                continuation.finish()
            }
            continuation.onTermination = { _ in loopTask.cancel() }
        }
    }

    private static func parseWorkspaceEvent(text: String) -> RemoteStreamEvent? {
        guard let data = text.data(using: .utf8),
              let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let type = root["type"] as? String else { return nil }
        let payload = (root["data"] as? [String: Any]) ?? [:]
        let sessionId = payload["sessionId"] as? String

        switch type {
        case "chat.message.delta":
            guard let sid = sessionId,
                  let kind = payload["kind"] as? String,
                  let deltaText = payload["text"] as? String else { return nil }
            let isReasoning = kind == "reasoning"
            guard isReasoning || kind == "text" else { return nil }
            let turn = (payload["turn"] as? Int) ?? 0
            let step = (payload["step"] as? Int) ?? 0
            let idx = (payload["index"] as? Int) ?? 0
            return .delta(sessionId: sid, turn: turn, step: step, index: idx, isReasoning: isReasoning, text: deltaText)

        case "chat.tool.call":
            guard let sid = sessionId else { return nil }
            let name = (payload["name"] as? String) ?? "tool"
            let args = (payload["arguments"] as? String) ?? ""
            return .toolCall(sessionId: sid, turn: (payload["turn"] as? Int) ?? 0, step: (payload["step"] as? Int) ?? 0, name: name, summary: args)

        case "chat.tool.result":
            guard let sid = sessionId else { return nil }
            return .toolResult(sessionId: sid, turn: (payload["turn"] as? Int) ?? 0, step: (payload["step"] as? Int) ?? 0, isError: (payload["isError"] as? Bool) ?? false, text: (payload["text"] as? String) ?? "")

        case "chat.message.committed":
            guard let sid = sessionId else { return nil }
            return .messageCommitted(sessionId: sid, role: payload["role"] as? String, turn: payload["turn"] as? Int, step: payload["step"] as? Int)

        case "chat.turn.start":
            guard let sid = sessionId else { return nil }
            return .turnStart(sessionId: sid)

        case "chat.turn.end":
            guard let sid = sessionId else { return nil }
            return .turnEnd(sessionId: sid)

        case "chat.session.status", "chat.agent-preset.selected":
            guard let sid = sessionId else { return nil }
            return .sessionStatus(sessionId: sid)

        case "chat.approval.requested", "chat.approval.resolved":
            guard let sid = sessionId else { return nil }
            return .approvalChanged(sessionId: sid)

        case "chat.question.requested":
            guard let sid = sessionId,
                  let qid = payload["questionId"] as? String else { return nil }
            var prompts: [PendingQuestionPrompt] = []
            if let qArr = payload["questions"],
               let qData = try? JSONSerialization.data(withJSONObject: qArr),
               let decoded = try? JSONDecoder().decode([PendingQuestionPrompt].self, from: qData) {
                prompts = decoded
            }
            return .questionRequested(sessionId: sid, question: PendingQuestion(id: qid, sessionId: sid, callId: payload["callId"] as? String, questions: prompts))

        case "chat.question.resolved":
            guard let sid = sessionId, let qid = payload["questionId"] as? String else { return nil }
            return .questionResolved(sessionId: sid, questionId: qid)

        default:
            return .other(type: type, sessionId: sessionId)
        }
    }

    // MARK: - Questions & Approvals

    public func pendingQuestions(sessionId: String) async throws -> [PendingQuestion] {
        struct ListEnvelope: Decodable { let items: [PendingQuestion] }
        let res: ListEnvelope = try await get(path: "chat/sessions/\(encodeSegment(sessionId))/questions")
        return res.items
    }

    public func answerQuestion(sessionId: String, questionId: String, batch: UserQuestionAnswerBatch) async throws {
        let encoded = try JSONEncoder().encode(batch)
        _ = try await request(method: "POST", path: "chat/sessions/\(encodeSegment(sessionId))/questions/\(encodeSegment(questionId))/answer", body: encoded)
    }

    public func pendingApprovals(sessionId: String) async throws -> [PendingApproval] {
        struct ListEnvelope: Decodable { let items: [PendingApproval] }
        let res: ListEnvelope = try await get(path: "chat/sessions/\(encodeSegment(sessionId))/approvals")
        return res.items
    }

    public func decideApproval(sessionId: String, approvalId: String, allowOnce: Bool) async throws {
        _ = try await post(
            path: "chat/sessions/\(encodeSegment(sessionId))/approvals/\(encodeSegment(approvalId))/decision",
            jsonObject: ["outcome": allowOnce ? "allowed-once" : "rejected"]
        )
    }

    // MARK: - Desktop Extensions & Providers

    public func fetchDesktopExtensions(kind: String) async throws -> [DesktopExtensionItem] {
        let data = try await request(method: "GET", path: "desktop/\(kind)", body: nil)
        guard let obj = try JSONSerialization.jsonObject(with: data) as? [String: Any],
              let items = obj["items"] as? [[String: Any]] else { return [] }
        return items.enumerated().map { idx, raw in
            DesktopExtensionItem(
                id: (raw["id"] as? String) ?? "\(kind)-\(idx)",
                name: (raw["name"] as? String) ?? (raw["title"] as? String) ?? "未命名项",
                description: (raw["description"] as? String) ?? (raw["prompt"] as? String) ?? "",
                enabled: (raw["enabled"] as? Bool) ?? true,
                statusText: (raw["status"] as? String) ?? (raw["schedule"] as? String) ?? "",
                version: raw["version"] as? String,
                sessionId: raw["sessionId"] as? String
            )
        }
    }

    public func performDesktopExtensionAction(kind: String, id: String, action: String, payload: [String: Any] = [:]) async throws {
        var reqObj = payload
        reqObj["id"] = id
        let body: [String: Any] = [
            "action": action,
            "request": reqObj,
        ]
        _ = try await post(path: "desktop/\(kind)/action", jsonObject: body)
    }

    public func fetchDesktopProviders() async throws -> [ApiProviderProfile] {
        let data = try await request(method: "GET", path: "settings/providers", body: nil)
        guard let obj = try JSONSerialization.jsonObject(with: data) as? [String: Any] else { return [] }
        let items = (obj["providers"] as? [[String: Any]]) ?? (obj["items"] as? [[String: Any]]) ?? []
        return items.compactMap { raw -> ApiProviderProfile? in
            guard let id = raw["id"] as? String else { return nil }
            let cfg = (raw["config"] as? [String: Any]) ?? [:]
            let name = (raw["displayName"] as? String) ?? (cfg["displayName"] as? String) ?? (raw["name"] as? String) ?? id
            let baseURL = (cfg["baseURL"] as? String) ?? (raw["baseUrl"] as? String) ?? (raw["baseURL"] as? String) ?? ""
            var models: [String] = []
            if let modelObjs = cfg["models"] as? [[String: Any]] {
                models = modelObjs.compactMap { $0["id"] as? String }
            } else if let strModels = raw["models"] as? [String] {
                models = strModels
            }
            let selected = (raw["selectedModel"] as? String) ?? models.first ?? ""
            let protoRaw = ((cfg["api"] as? String) ?? (raw["protocol"] as? String) ?? "").lowercased()
            let proto: ApiProtocolKind = protoRaw.contains("anthropic") ? .anthropic : .openAICompatible
            return ApiProviderProfile(
                id: id,
                name: name,
                baseURL: baseURL,
                protocolKind: proto,
                models: models.isEmpty ? (selected.isEmpty ? [] : [selected]) : models,
                selectedModel: selected
            )
        }
    }

    public func executeSessionCommand(sessionId: String, line: String) async throws -> String {
        let data = try await post(path: "chat/sessions/\(encodeSegment(sessionId))/commands", jsonObject: ["line": line])
        if let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
           let exec = obj["execution"] as? [String: Any],
           let res = exec["result"] as? [String: Any],
           let txt = res["text"] as? String {
            return txt
        }
        return String(data: data, encoding: .utf8) ?? "ok"
    }

    // MARK: - Remote Workspace Files

    public func fetchRemoteRoots() async throws -> [RemoteWorkspaceRoot] {
        struct RootList: Decodable { let items: [RemoteWorkspaceRoot] }
        let res: RootList = try await get(path: "roots")
        return res.items
    }

    public func fetchRemoteEntries(rootId: String, path: String = "") async throws -> [RemoteDirectoryEntry] {
        struct EntryPage: Decodable {
            let entries: [RemoteDirectoryEntry]?
            let items: [RemoteDirectoryEntry]?
        }
        let encoded = encodeQueryValue(path)
        let res: EntryPage = try await get(path: "roots/\(encodeSegment(rootId))/entries?path=\(encoded)")
        return res.entries ?? res.items ?? []
    }

    public func readRemoteFile(rootId: String, path: String) async throws -> Data {
        try await readRemoteFileWithMetadata(rootId: rootId, path: path).data
    }

    public func readRemoteFileWithMetadata(rootId: String, path: String) async throws -> (data: Data, contentType: String?) {
        let encoded = encodeQueryValue(path)
        return try await requestWithContentType(method: "GET", path: "roots/\(encodeSegment(rootId))/content?path=\(encoded)", body: nil)
    }

    public func writeRemoteFile(rootId: String, path: String, content: String) async throws {
        let encoded = encodeQueryValue(path)
        _ = try await request(method: "PUT", path: "roots/\(encodeSegment(rootId))/content?path=\(encoded)", body: Data(content.utf8))
    }

    public func deleteRemoteEntry(rootId: String, path: String) async throws {
        let encoded = encodeQueryValue(path)
        _ = try await request(method: "DELETE", path: "roots/\(encodeSegment(rootId))/entries?path=\(encoded)", body: nil)
    }

    private func encodeSegment(_ segment: String) -> String {
        segment.addingPercentEncoding(withAllowedCharacters: .urlPathAllowed.subtracting(CharacterSet(charactersIn: "/"))) ?? segment
    }

    /// Strict RFC 3986 query value encoder so paths containing `&`, `+`, `=`, `?`, `#`, spaces, or CJK characters never corrupt query strings.
    private func encodeQueryValue(_ value: String) -> String {
        var allowed = CharacterSet.alphanumerics
        allowed.insert(charactersIn: "-._~/")
        return value.addingPercentEncoding(withAllowedCharacters: allowed) ?? value
    }

    // MARK: - Helpers

    private static func extractCookieHeader(from http: HTTPURLResponse) -> String? {
        guard let url = http.url else { return nil }
        var headers: [String: String] = [:]
        for (k, v) in http.allHeaderFields {
            if let ks = k as? String, let vs = v as? String {
                headers[ks] = vs
            }
        }
        let cookies = HTTPCookie.cookies(withResponseHeaderFields: headers, for: url)
        guard !cookies.isEmpty else { return nil }
        return cookies.map { "\($0.name)=\($0.value)" }.joined(separator: "; ")
    }

    private func fetchAndVerifyCA(origin: String, expectedInstance: String) async throws -> String {
        guard let url = URL(string: "\(origin)/mobile-access/ca.cer") else {
            throw DesktopPairingError.invalidOriginScheme
        }
        let bootstrap = URLSession(
            configuration: .ephemeral,
            delegate: DesktopGatewayTLSDelegate(expectedInstanceHex: nil, allowBootstrapCAFetch: true),
            delegateQueue: nil
        )
        defer { bootstrap.invalidateAndCancel() }
        let (der, response) = try await bootstrap.data(from: url)
        guard let http = response as? HTTPURLResponse, (200..<300).contains(http.statusCode), der.count <= 16_384 else {
            throw DesktopGatewayError.unsupportedGateway
        }
        let digest = SHA256.hash(data: der).map { String(format: "%02x", $0) }.joined()
        guard digest == expectedInstance.lowercased() else {
            throw DesktopPairingError.invalidPairingInput
        }
        return der.base64EncodedString()
    }

    private func makeAuthorizedRequest(url: URL, method: String, cred: DesktopCredential, body: Data?) -> URLRequest {
        var req = URLRequest(url: url)
        req.httpMethod = method
        req.timeoutInterval = cred.relay != nil ? 90 : 30
        req.setValue("application/json", forHTTPHeaderField: "Accept")
        req.setValue(cred.origin, forHTTPHeaderField: "Origin")
        if relayPort != nil, let hostHeader = Self.canonicalHostHeader(for: cred.origin) {
            req.setValue(hostHeader, forHTTPHeaderField: "Host")
        }
        if let cookie = cred.sessionCookie, !cookie.isEmpty {
            let formatted = cookie.contains("=") ? cookie : "dsh_ma_session=\(cookie)"
            req.setValue(formatted, forHTTPHeaderField: "Cookie")
        }
        if !["GET", "HEAD", "OPTIONS"].contains(method.uppercased()),
           let csrf = cred.csrfToken, !csrf.isEmpty {
            req.setValue(csrf, forHTTPHeaderField: "x-dsh-mobile-csrf")
        }
        if let body {
            req.setValue("application/json", forHTTPHeaderField: "Content-Type")
            req.httpBody = body
        }
        return req
    }

    private func get<T: Decodable>(path: String) async throws -> T {
        let data = try await request(method: "GET", path: path, body: nil)
        return try JSONDecoder().decode(T.self, from: data)
    }

    private func post(path: String, jsonObject: [String: Any]) async throws -> Data {
        let body = try JSONSerialization.data(withJSONObject: jsonObject)
        return try await request(method: "POST", path: path, body: body)
    }

    private func request(method: String, path: String, body: Data?) async throws -> Data {
        try await requestWithContentType(method: method, path: path, body: body).data
    }

    private func requestWithContentType(method: String, path: String, body: Data?) async throws -> (data: Data, contentType: String?) {
        guard var cred = credential else { throw DesktopGatewayError.unauthorized }
        await ensureRelayHealthy(forceRestart: false)
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        // Proactively renew if session cookie is missing or within 30s of expiry (matches MobileGateway.kt)
        if cred.sessionCookie == nil || cred.sessionCookie?.isEmpty == true ||
           (cred.sessionExpiresAt != nil && cred.sessionExpiresAt! <= nowMs + 30_000) {
            if let renewed = try? await renewSession() {
                cred = renewed
            }
        }

        let isReadOnly = ["GET", "HEAD"].contains(method.uppercased())
        // Allow 1 automatic relay-tunnel recovery retry even for mutating requests when the dead socket
        // failed before reaching the desktop (e.g. iOS background reclaimed NWListener or PC 8-min rotation).
        let maxTransportAttempts = isReadOnly ? 3 : (cred.relay != nil ? 2 : 1)
        var renewedAfter401 = false
        var lastError: Error = DesktopGatewayError.unauthorized

        for transportAttempt in 0..<maxTransportAttempts {
            guard let url = URL(string: "\(transportNativeApiBase(for: cred))/\(path)") else {
                throw DesktopPairingError.invalidOriginScheme
            }
            do {
                let req = makeAuthorizedRequest(url: url, method: method, cred: cred, body: body)
                let (data, response) = try await session.data(for: req)
                guard let http = response as? HTTPURLResponse else { throw URLError(.badServerResponse) }
                if http.statusCode == 401 && !renewedAfter401 {
                    renewedAfter401 = true
                    cred = try await renewSession()
                    guard let retryURL = URL(string: "\(transportNativeApiBase(for: cred))/\(path)") else {
                        throw DesktopPairingError.invalidOriginScheme
                    }
                    let retryReq = makeAuthorizedRequest(url: retryURL, method: method, cred: cred, body: body)
                    let (retryData, retryResp) = try await session.data(for: retryReq)
                    guard let retryHttp = retryResp as? HTTPURLResponse else { throw URLError(.badServerResponse) }
                    if retryHttp.statusCode == 401 { throw DesktopGatewayError.unauthorized }
                    guard (200..<300).contains(retryHttp.statusCode) else {
                        throw DesktopGatewayError.httpError(retryHttp.statusCode, Self.extractErrorMessage(from: retryData))
                    }
                    return (retryData, retryHttp.value(forHTTPHeaderField: "Content-Type"))
                }
                if http.statusCode == 401 { throw DesktopGatewayError.unauthorized }
                guard (200..<300).contains(http.statusCode) else {
                    throw DesktopGatewayError.httpError(http.statusCode, Self.extractErrorMessage(from: data))
                }
                return (data, http.value(forHTTPHeaderField: "Content-Type"))
            } catch let urlErr as URLError where transportAttempt + 1 < maxTransportAttempts {
                lastError = urlErr
                if cred.relay != nil {
                    await ensureRelayHealthy(forceRestart: true)
                }
                try? await Task.sleep(for: .milliseconds(250 * (transportAttempt + 1)))
                continue
            } catch {
                throw error
            }
        }
        throw lastError
    }

    private static func extractErrorMessage(from data: Data) -> String {
        if let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any] {
            if let errObj = obj["error"] as? [String: Any] {
                let code = errObj["code"] as? String
                let msg = errObj["message"] as? String
                if let msg, !msg.isEmpty {
                    return code.map { "\($0): \(msg)" } ?? msg
                }
            } else if let errStr = obj["error"] as? String, !errStr.isEmpty {
                return errStr
            }
        }
        return String(data: data, encoding: .utf8) ?? ""
    }
}
