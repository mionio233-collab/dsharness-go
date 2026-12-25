import CryptoKit
import Foundation
import Security

/// TLS pinning delegate matching Android `MobileGateway.kt` SHA-256 certificate identity verification.
final class DesktopGatewayTLSDelegate: NSObject, URLSessionDelegate, Sendable {
    private let expectedInstanceHex: String?
    private let allowBootstrapCAFetch: Bool

    init(expectedInstanceHex: String?, allowBootstrapCAFetch: Bool = false) {
        self.expectedInstanceHex = expectedInstanceHex?.lowercased()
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
        if allowBootstrapCAFetch {
            completionHandler(.useCredential, URLCredential(trust: trust))
            return
        }
        guard let expectedHex = expectedInstanceHex else {
            completionHandler(.performDefaultHandling, nil)
            return
        }
        guard let chain = SecTrustCopyCertificateChain(trust) as? [SecCertificate] else {
            completionHandler(.cancelAuthenticationChallenge, nil)
            return
        }
        for cert in chain {
            let der = SecCertificateCopyData(cert) as Data
            let digest = SHA256.hash(data: der).map { String(format: "%02x", $0) }.joined()
            if digest == expectedHex {
                completionHandler(.useCredential, URLCredential(trust: trust))
                return
            }
        }
        completionHandler(.performDefaultHandling, nil)
    }
}

public enum DesktopGatewayError: Error, LocalizedError {
    case unauthorized
    case unsupportedGateway
    case httpError(Int, String)

    public var errorDescription: String? {
        switch self {
        case .unauthorized: return "电脑端配对已失效（HTTP 401），请在电脑「DSHarness Go 互联插件」重新配对。"
        case .unsupportedGateway: return "电脑端未开启原生移动访问接口，请升级至 dsh-go-workspace@0.6.4-desktop.15+。"
        case let .httpError(code, body): return "电脑端请求失败（HTTP \(code)）：\(body.prefix(140))"
        }
    }
}

/// Native iOS client speaking the exact `dsh-go-workspace@0.6.4-desktop.15` protocol:
/// `/mobile-access/auth/native-pair` + Cookie/Origin/CSRF + `native-renew` + startup restore +
/// remote session history, SSE streaming, remote file read/write, and desktop providers/extensions.
public actor DesktopGatewayClient {
    private var credential: DesktopCredential?
    private var session: URLSession

    public init(credential: DesktopCredential? = nil) {
        self.credential = credential
        let delegate = DesktopGatewayTLSDelegate(expectedInstanceHex: credential?.instanceId)
        self.session = URLSession(configuration: .default, delegate: delegate, delegateQueue: nil)
    }

    public func currentCredential() -> DesktopCredential? { credential }

    /// Restores persisted credentials at app cold launch so all APIs work immediately without re-pairing.
    public func restore(credential: DesktopCredential) {
        self.credential = credential
        let delegate = DesktopGatewayTLSDelegate(expectedInstanceHex: credential.caBase64 != nil ? credential.instanceId : nil)
        self.session = URLSession(configuration: .default, delegate: delegate, delegateQueue: nil)
    }

    public func pair(payload: DesktopPairingPayload, deviceName: String, computerName: String? = nil) async throws -> DesktopCredential {
        let caBase64: String?
        if let provided = payload.caBase64 {
            caBase64 = provided
        } else if payload.requiresPrivateCA {
            caBase64 = try await fetchAndVerifyCA(origin: payload.origin, expectedInstance: payload.instanceId)
        } else {
            caBase64 = nil
        }

        let pinnedSession = URLSession(
            configuration: .default,
            delegate: DesktopGatewayTLSDelegate(expectedInstanceHex: payload.requiresPrivateCA ? payload.instanceId : nil),
            delegateQueue: nil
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
            req.setValue(payload.origin, forHTTPHeaderField: "Origin")
            req.httpBody = try JSONSerialization.data(withJSONObject: [
                "token": payload.token,
                "label": deviceName.trimmingCharacters(in: .whitespacesAndNewlines),
                "deviceName": deviceName.trimmingCharacters(in: .whitespacesAndNewlines),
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

        struct NativePairResponse: Decodable {
            let deviceId: String?
            let deviceToken: String?
            let token: String?
            let csrfToken: String?
            let expiresAt: Int64?
        }
        let decoded = try JSONDecoder().decode(NativePairResponse.self, from: data)
        let cookieHeader = Self.extractCookieHeader(from: http)
        let token = decoded.deviceToken ?? decoded.token ?? payload.token
        let cred = DesktopCredential(
            origin: payload.origin,
            instanceId: payload.instanceId,
            deviceId: decoded.deviceId ?? UUID().uuidString,
            deviceToken: token,
            deviceExpiresAt: decoded.expiresAt ?? Int64(Date().addingTimeInterval(30 * 86400).timeIntervalSince1970 * 1000),
            caBase64: caBase64,
            sessionCookie: cookieHeader,
            csrfToken: decoded.csrfToken,
            computerName: computerName
        )
        self.credential = cred
        self.session = pinnedSession
        return cred
    }

    /// Renews desktop native session cookie / CSRF token when approaching expiry or receiving 401.
    public func renewSession() async throws -> DesktopCredential {
        guard var cred = credential else { throw DesktopGatewayError.unauthorized }
        guard let url = URL(string: "\(cred.origin)/mobile-access/auth/native-renew") else {
            throw DesktopPairingError.invalidOriginScheme
        }
        var req = URLRequest(url: url)
        req.httpMethod = "POST"
        req.timeoutInterval = 15
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        req.setValue(cred.origin, forHTTPHeaderField: "Origin")
        req.httpBody = try JSONSerialization.data(withJSONObject: [
            "deviceId": cred.deviceId,
            "deviceToken": cred.deviceToken,
        ])
        let (data, response) = try await session.data(for: req)
        guard let http = response as? HTTPURLResponse, (200..<300).contains(http.statusCode) else {
            throw DesktopGatewayError.unauthorized
        }
        if let cookie = Self.extractCookieHeader(from: http), !cookie.isEmpty {
            cred.sessionCookie = cookie
        }
        if let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
           let csrf = obj["csrfToken"] as? String {
            cred.csrfToken = csrf
        }
        self.credential = cred
        return cred
    }

    public func disconnect() {
        credential = nil
    }

    // MARK: - Remote Sessions & Messages

    public func fetchSessions() async throws -> [RemoteSessionSummary] {
        struct SessionList: Decodable { let items: [RemoteSessionSummary] }
        let list: SessionList = try await get(path: "chat/sessions")
        return list.items
    }

    public func fetchSessionMessages(sessionId: String) async throws -> [ChatMessage] {
        let data = try await request(method: "GET", path: "chat/sessions/\(sessionId)/messages", body: nil)
        guard let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else { return [] }
        let rawItems = (obj["items"] as? [[String: Any]]) ?? (obj["messages"] as? [[String: Any]]) ?? []
        return rawItems.compactMap { raw -> ChatMessage? in
            let roleStr = (raw["role"] as? String ?? "").lowercased()
            let role: ChatRole = roleStr == "user" ? .user : (roleStr == "system" ? .system : .assistant)
            let content = (raw["content"] as? String) ?? (raw["text"] as? String) ?? ""
            let reasoning = (raw["reasoning"] as? String) ?? (raw["thinking"] as? String)
            let id = (raw["id"] as? String) ?? UUID().uuidString
            let model = raw["model"] as? String
            return ChatMessage(id: id, role: role, content: content, reasoning: reasoning, modelLabel: model)
        }
    }

    public func sendMessage(sessionId: String, text: String, steer: Bool = false) async throws {
        let body: [String: Any] = [
            "text": text,
            "steer": steer,
            "clientMessageId": UUID().uuidString,
        ]
        _ = try await post(path: "chat/sessions/\(sessionId)/messages", jsonObject: body)
    }

    public func cancelSession(sessionId: String) async throws {
        _ = try await post(path: "chat/sessions/\(sessionId)/cancel", jsonObject: [:])
    }

    public func editSessionMessage(sessionId: String, messageId: String, text: String) async throws {
        _ = try await post(path: "chat/sessions/\(sessionId)/messages/\(messageId)/edit", jsonObject: ["text": text])
    }

    public func fetchSessionTodos(sessionId: String) async throws -> [RemoteTodoItem] {
        struct TodoEnvelope: Decodable { let items: [RemoteTodoItem] }
        let res: TodoEnvelope = try await get(path: "chat/sessions/\(sessionId)/todos")
        return res.items
    }

    public func fetchSessionCommands(sessionId: String) async throws -> [RemoteSlashCommand] {
        struct CmdEnvelope: Decodable { let items: [RemoteSlashCommand] }
        let res: CmdEnvelope = try await get(path: "chat/sessions/\(sessionId)/commands")
        return res.items
    }

    /// Subscribes to desktop session SSE delta events so remote replies stream live in iOS ChatView.
    public func streamSessionEvents(sessionId: String) -> AsyncThrowingStream<StreamDelta, Error> {
        AsyncThrowingStream { continuation in
            let task = Task {
                do {
                    guard let cred = credential else { throw DesktopGatewayError.unauthorized }
                    guard let url = URL(string: "\(cred.nativeApiBase)/chat/sessions/\(sessionId)/events") else {
                        throw DesktopPairingError.invalidOriginScheme
                    }
                    var req = makeAuthorizedRequest(url: url, method: "GET", cred: cred, body: nil)
                    req.setValue("text/event-stream", forHTTPHeaderField: "Accept")
                    req.timeoutInterval = 300
                    let (bytes, resp) = try await session.bytes(for: req)
                    guard let http = resp as? HTTPURLResponse, (200..<300).contains(http.statusCode) else {
                        throw DesktopGatewayError.httpError((resp as? HTTPURLResponse)?.statusCode ?? 0, "SSE 订阅失败")
                    }
                    for try await line in bytes.lines {
                        if Task.isCancelled { break }
                        let trimmed = line.trimmingCharacters(in: .whitespacesAndNewlines)
                        guard trimmed.hasPrefix("data:") else { continue }
                        let payload = trimmed.dropFirst(5).trimmingCharacters(in: .whitespaces)
                        if payload == "[DONE]" {
                            continuation.yield(StreamDelta(isDone: true))
                            break
                        }
                        if let d = payload.data(using: .utf8),
                           let obj = try? JSONSerialization.jsonObject(with: d) as? [String: Any] {
                            let evType = (obj["type"] as? String ?? "").lowercased()
                            if evType == "done" || evType == "completed" || evType == "idle" {
                                continuation.yield(StreamDelta(isDone: true))
                                break
                            }
                            let text = (obj["delta"] as? String) ?? (obj["text"] as? String) ?? (obj["content"] as? String) ?? ""
                            let reasoning = (obj["reasoning"] as? String) ?? (obj["thinking"] as? String) ?? ""
                            if !text.isEmpty || !reasoning.isEmpty {
                                continuation.yield(StreamDelta(contentDelta: text, reasoningDelta: reasoning))
                            }
                        }
                    }
                    continuation.finish()
                } catch {
                    continuation.finish(throwing: error)
                }
            }
            continuation.onTermination = { _ in task.cancel() }
        }
    }

    // MARK: - Questions & Approvals

    public func pendingQuestions(sessionId: String) async throws -> [PendingQuestion] {
        struct ListEnvelope: Decodable { let items: [PendingQuestion] }
        let res: ListEnvelope = try await get(path: "chat/sessions/\(sessionId)/questions")
        return res.items
    }

    public func answerQuestion(sessionId: String, questionId: String, batch: UserQuestionAnswerBatch) async throws {
        let encoded = try JSONEncoder().encode(batch)
        _ = try await request(method: "POST", path: "chat/sessions/\(sessionId)/questions/\(questionId)/answer", body: encoded)
    }

    public func pendingApprovals(sessionId: String) async throws -> [PendingApproval] {
        struct ListEnvelope: Decodable { let items: [PendingApproval] }
        let res: ListEnvelope = try await get(path: "chat/sessions/\(sessionId)/approvals")
        return res.items
    }

    public func decideApproval(sessionId: String, approvalId: String, allowOnce: Bool) async throws {
        _ = try await post(
            path: "chat/sessions/\(sessionId)/approvals/\(approvalId)/decision",
            jsonObject: ["decision": allowOnce ? "allowed-once" : "rejected"]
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
        var body = payload
        body["id"] = id
        body["action"] = action
        _ = try await post(path: "desktop/\(kind)/action", jsonObject: body)
    }

    public func fetchDesktopProviders() async throws -> [ApiProviderProfile] {
        let data = try await request(method: "GET", path: "desktop/providers", body: nil)
        guard let obj = try JSONSerialization.jsonObject(with: data) as? [String: Any],
              let items = obj["items"] as? [[String: Any]] else { return [] }
        return items.compactMap { raw -> ApiProviderProfile? in
            guard let id = raw["id"] as? String,
                  let name = raw["name"] as? String else { return nil }
            let baseURL = (raw["baseUrl"] as? String) ?? (raw["baseURL"] as? String) ?? ""
            let models = (raw["models"] as? [String]) ?? []
            let selected = (raw["selectedModel"] as? String) ?? models.first ?? ""
            let protoRaw = (raw["protocol"] as? String ?? "").lowercased()
            let proto: ApiProtocolKind = protoRaw.contains("anthropic") ? .anthropic : .openAICompatible
            return ApiProviderProfile(id: id, name: name, baseURL: baseURL, protocolKind: proto, models: models.isEmpty ? [selected] : models, selectedModel: selected)
        }
    }

    public func executeSessionCommand(sessionId: String, line: String) async throws -> String {
        let data = try await post(path: "chat/sessions/\(sessionId)/commands", jsonObject: ["line": line])
        return String(data: data, encoding: .utf8) ?? "ok"
    }

    // MARK: - Remote Workspace Files

    public func fetchRemoteRoots() async throws -> [RemoteWorkspaceRoot] {
        struct RootList: Decodable { let items: [RemoteWorkspaceRoot] }
        let res: RootList = try await get(path: "roots")
        return res.items
    }

    public func fetchRemoteEntries(rootId: String, path: String = "") async throws -> [RemoteDirectoryEntry] {
        struct EntryPage: Decodable { let items: [RemoteDirectoryEntry] }
        let encoded = path.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? ""
        let res: EntryPage = try await get(path: "roots/\(rootId)/entries?path=\(encoded)")
        return res.items
    }

    public func readRemoteFile(rootId: String, path: String) async throws -> Data {
        let encoded = path.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? ""
        return try await request(method: "GET", path: "roots/\(rootId)/file?path=\(encoded)", body: nil)
    }

    public func writeRemoteFile(rootId: String, path: String, content: String) async throws {
        let encoded = path.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? ""
        _ = try await request(method: "PUT", path: "roots/\(rootId)/file?path=\(encoded)", body: Data(content.utf8))
    }

    public func deleteRemoteEntry(rootId: String, path: String) async throws {
        let encoded = path.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? ""
        _ = try await request(method: "DELETE", path: "roots/\(rootId)/file?path=\(encoded)", body: nil)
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
        req.timeoutInterval = 30
        req.setValue(cred.origin, forHTTPHeaderField: "Origin")
        req.setValue("Bearer \(cred.deviceToken)", forHTTPHeaderField: "Authorization")
        if let cookie = cred.sessionCookie, !cookie.isEmpty {
            req.setValue(cookie, forHTTPHeaderField: "Cookie")
        }
        if let csrf = cred.csrfToken, !csrf.isEmpty {
            req.setValue(csrf, forHTTPHeaderField: "X-CSRF-Token")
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
        guard var cred = credential else { throw DesktopGatewayError.unauthorized }
        guard let url = URL(string: "\(cred.nativeApiBase)/\(path)") else {
            throw DesktopPairingError.invalidOriginScheme
        }
        for attempt in 0..<2 {
            let req = makeAuthorizedRequest(url: url, method: method, cred: cred, body: body)
            let (data, response) = try await session.data(for: req)
            guard let http = response as? HTTPURLResponse else { throw URLError(.badServerResponse) }
            if http.statusCode == 401 && attempt == 0 {
                if let renewed = try? await renewSession() {
                    cred = renewed
                    continue
                }
                throw DesktopGatewayError.unauthorized
            }
            if http.statusCode == 401 { throw DesktopGatewayError.unauthorized }
            guard (200..<300).contains(http.statusCode) else {
                throw DesktopGatewayError.httpError(http.statusCode, String(data: data, encoding: .utf8) ?? "")
            }
            return data
        }
        throw DesktopGatewayError.unauthorized
    }
}
