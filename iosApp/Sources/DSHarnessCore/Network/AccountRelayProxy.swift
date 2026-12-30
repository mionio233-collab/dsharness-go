import Foundation
import Network

/// Persistent metadata describing a same-account encrypted relay target computer,
/// matching Android `AccountRelayTarget` in `AccountModels.kt`.
public struct AccountRelayTarget: Codable, Sendable, Equatable {
    public let serverUrl: String
    public let computerId: String
    public let accountUserId: String

    public init(serverUrl: String, computerId: String, accountUserId: String) {
        self.serverUrl = serverUrl
        self.computerId = computerId
        self.accountUserId = accountUserId
    }
}

public enum AccountRelayError: Error, LocalizedError {
    case invalidOrigin
    case listenerFailed(String)
    case accountMismatch
    case computerUnavailable

    public var errorDescription: String? {
        switch self {
        case .invalidOrigin: return "电脑连接地址无效（仅支持本机安全隧道）。"
        case let .listenerFailed(msg): return "本机中继代理启动失败：\(msg)"
        case .accountMismatch: return "账号已更换或已退出，请重新登录连接电脑。"
        case .computerUnavailable: return "电脑未授权或已离线，请确认电脑端已在线并允许连接。"
        }
    }
}

/// Native iOS/macOS direct loopback TLS-over-WebSocket tunnel matching Android `AccountRelayProxy.kt`:
/// - Binds exclusively to `127.0.0.1:<ephemeralPort>` using `Network.NWListener`.
/// - `URLSession` connects directly to `https://127.0.0.1:<localPort>` (avoiding iOS `ProxyConfiguration`
///   bypassing loopback hosts!) with `Host` & `Origin` set to the computer's canonical origin (`https://127.0.0.1`)
///   and `SecTrust` strictly pinned to the computer's private CA certificate.
/// - Each accepted TCP socket opens an authenticated WebSocket to `wss://<accountServer>/api/v1/relay/phone?pc=<computerId>`,
///   waits for `{"type":"ready"}` (tolerating `{"type":"waiting"}` while user approves on desktop),
///   and forwards raw end-to-end TLS ciphertext bi-directionally.
public final class AccountRelayProxy: @unchecked Sendable {
    public let target: AccountRelayTarget
    private let credentialProvider: @Sendable (_ forceRefresh: Bool) async -> AccountCredential?

    private let queue = DispatchQueue(label: "top.dsharnessgo.account-relay", qos: .userInitiated)
    private let lock = NSLock()
    private var listener: NWListener?
    private var activeConnections: [ObjectIdentifier: NWConnection] = [:]
    private var activeTasks: [ObjectIdentifier: Task<Void, Never>] = [:]
    private var isStopped = false
    private var listenerReady = false
    public private(set) var boundPort: UInt16 = 0

    /// Live health flag: flips `false` immediately if iOS reclaims the loopback `NWListener` during background suspend.
    public var isAlive: Bool {
        lock.lock()
        defer { lock.unlock() }
        return !isStopped && listenerReady && listener != nil && boundPort > 0
    }

    public init(
        target: AccountRelayTarget,
        destinationOrigin: String,
        credentialProvider: @escaping @Sendable (_ forceRefresh: Bool) async -> AccountCredential?
    ) throws {
        guard let url = URL(string: destinationOrigin),
              url.scheme?.lowercased() == "https",
              url.host == "127.0.0.1" else {
            throw AccountRelayError.invalidOrigin
        }
        self.target = target
        self.credentialProvider = credentialProvider
    }

    public func start() async throws -> UInt16 {
        let params = NWParameters.tcp
        params.requiredLocalEndpoint = NWEndpoint.hostPort(host: .ipv4(.loopback), port: .any)
        let nwListener = try NWListener(using: params)

        let port: UInt16 = try await withCheckedThrowingContinuation { continuation in
            let resumed = LockedFlag()
            nwListener.stateUpdateHandler = { [weak self] state in
                switch state {
                case .ready:
                    if let p = nwListener.port?.rawValue, p > 0 {
                        self?.lock.lock()
                        self?.listenerReady = true
                        self?.boundPort = p
                        self?.lock.unlock()
                        if resumed.trySet() { continuation.resume(returning: p) }
                    } else if resumed.trySet() {
                        continuation.resume(throwing: AccountRelayError.listenerFailed("no bound port"))
                    }
                case let .failed(err):
                    self?.lock.lock()
                    self?.listenerReady = false
                    self?.boundPort = 0
                    self?.lock.unlock()
                    if resumed.trySet() {
                        continuation.resume(throwing: AccountRelayError.listenerFailed(err.localizedDescription))
                    }
                case .cancelled:
                    self?.lock.lock()
                    self?.listenerReady = false
                    self?.boundPort = 0
                    self?.lock.unlock()
                    if resumed.trySet() {
                        continuation.resume(throwing: AccountRelayError.listenerFailed("cancelled"))
                    }
                default:
                    break
                }
            }
            nwListener.newConnectionHandler = { [weak self] conn in
                self?.handleIncoming(conn)
            }
            self.lock.lock()
            self.listener = nwListener
            self.lock.unlock()
            nwListener.start(queue: self.queue)
        }
        return port
    }

    public func stop() {
        lock.lock()
        isStopped = true
        listenerReady = false
        boundPort = 0
        let l = listener
        listener = nil
        let conns = Array(activeConnections.values)
        activeConnections.removeAll()
        let tasks = Array(activeTasks.values)
        activeTasks.removeAll()
        lock.unlock()

        l?.cancel()
        for t in tasks { t.cancel() }
        for c in conns { c.cancel() }
    }

    deinit {
        stop()
    }

    private func handleIncoming(_ conn: NWConnection) {
        let id = ObjectIdentifier(conn)
        lock.lock()
        if isStopped {
            lock.unlock()
            conn.cancel()
            return
        }
        activeConnections[id] = conn
        lock.unlock()

        let task = Task { [weak self] in
            guard let self else { conn.cancel(); return }
            let becameReady = await Self.startAndAwaitReady(conn, queue: self.queue)
            if becameReady {
                await self.runDirectTunnel(conn: conn)
            }
            self.cleanupConnection(id: id, conn: conn)
        }
        lock.lock()
        activeTasks[id] = task
        lock.unlock()
    }

    private func cleanupConnection(id: ObjectIdentifier, conn: NWConnection) {
        conn.cancel()
        lock.lock()
        activeConnections.removeValue(forKey: id)
        activeTasks.removeValue(forKey: id)
        lock.unlock()
    }

    private static func startAndAwaitReady(_ conn: NWConnection, queue: DispatchQueue) async -> Bool {
        await withCheckedContinuation { continuation in
            let settled = LockedFlag()
            conn.stateUpdateHandler = { state in
                switch state {
                case .ready:
                    if settled.trySet() { continuation.resume(returning: true) }
                case .failed, .cancelled:
                    if settled.trySet() { continuation.resume(returning: false) }
                default:
                    break
                }
            }
            conn.start(queue: queue)
        }
    }

    private func openReadyRelaySocket(forceRefresh: Bool) async -> (URLSession, URLSessionWebSocketTask)? {
        guard let account = await credentialProvider(forceRefresh),
              account.userId == target.accountUserId,
              account.serverUrl.trimmingCharacters(in: CharacterSet(charactersIn: "/")) ==
              target.serverUrl.trimmingCharacters(in: CharacterSet(charactersIn: "/")) else {
            return nil
        }

        let baseClean = target.serverUrl.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        guard var comps = URLComponents(string: "\(baseClean)/api/v1/relay/phone") else { return nil }
        comps.scheme = (comps.scheme?.lowercased() == "http") ? "ws" : "wss"
        comps.queryItems = [URLQueryItem(name: "pc", value: target.computerId)]
        guard let wsURL = comps.url else { return nil }

        var req = URLRequest(url: wsURL)
        req.timeoutInterval = 120
        req.setValue("Bearer \(account.accessToken)", forHTTPHeaderField: "Authorization")

        let wsConfig = URLSessionConfiguration.ephemeral
        wsConfig.waitsForConnectivity = false
        wsConfig.httpShouldSetCookies = false
        wsConfig.httpCookieStorage = nil
        wsConfig.urlCache = nil
        let wsSession = URLSession(configuration: wsConfig)
        let ws = wsSession.webSocketTask(with: req)
        ws.maximumMessageSize = 4 * 1024 * 1024
        ws.resume()

        var ready = false
        let deadline = Date().addingTimeInterval(120)
        while !Task.isCancelled && Date() < deadline {
            do {
                let msg = try await ws.receive()
                if case let .string(text) = msg,
                   let data = text.data(using: .utf8),
                   let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
                   let type = obj["type"] as? String {
                    if type == "ready" {
                        ready = true
                        break
                    } else if type == "waiting" {
                        continue
                    } else {
                        break
                    }
                } else {
                    break
                }
            } catch {
                break
            }
        }

        if ready {
            return (wsSession, ws)
        }
        ws.cancel(with: .normalClosure, reason: nil)
        wsSession.invalidateAndCancel()
        return nil
    }

    private func runDirectTunnel(conn: NWConnection) async {
        // 1. Open authenticated relay WebSocket.
        //    Retry once after a brief 650ms backoff with force-refreshed token so BOTH expired 15-min
        //    phone tokens AND the desktop plugin's 8-minute relay token rotation reconnect seamlessly.
        let opened: (URLSession, URLSessionWebSocketTask)?
        if let first = await openReadyRelaySocket(forceRefresh: false) {
            opened = first
        } else if !Task.isCancelled {
            try? await Task.sleep(for: .milliseconds(650))
            if !Task.isCancelled {
                opened = await openReadyRelaySocket(forceRefresh: true)
            } else {
                opened = nil
            }
        } else {
            opened = nil
        }
        guard let (wsSession, ws) = opened else { return }
        defer {
            ws.cancel(with: .normalClosure, reason: nil)
            wsSession.invalidateAndCancel()
        }

        // 2. Keepalive ping every 15s (matches Android AccountRelayProxy.kt pingInterval) so idle sockets never silently die
        let pingTask = Task {
            while !Task.isCancelled {
                try? await Task.sleep(for: .seconds(15))
                if Task.isCancelled { break }
                let alive = await withCheckedContinuation { (cont: CheckedContinuation<Bool, Never>) in
                    ws.sendPing { err in cont.resume(returning: err == nil) }
                }
                if !alive {
                    ws.cancel(with: .goingAway, reason: nil)
                    break
                }
            }
        }
        defer { pingTask.cancel() }

        // 3. Pipe raw TLS ciphertext bi-directionally.
        // Do NOT kill the download direction when the upload task finishes a clean TCP half-close;
        // only tear down both sides when the download loop ends or an upload write error happens.
        let uploadTask = Task {
            while !Task.isCancelled {
                let chunk = await Self.receiveTCPStatic(conn, maxLength: 16 * 1024)
                switch chunk {
                case let .data(bytes):
                    do {
                        try await ws.send(.data(bytes))
                    } catch {
                        ws.cancel(with: .goingAway, reason: nil)
                        return
                    }
                case .emptyContinue:
                    continue
                case .eof:
                    return
                }
            }
        }
        defer { uploadTask.cancel() }

        while !Task.isCancelled {
            do {
                let msg = try await ws.receive()
                switch msg {
                case let .data(bytes):
                    guard bytes.count <= 2 * 1024 * 1024 else { return }
                    guard await Self.sendTCPStatic(conn, bytes) else { return }
                case .string:
                    continue
                @unknown default:
                    return
                }
            } catch {
                break
            }
        }
        conn.cancel()
    }

    private enum TCPReadResult: Sendable {
        case data(Data)
        case emptyContinue
        case eof
    }

    private static func receiveTCPStatic(_ conn: NWConnection, maxLength: Int) async -> TCPReadResult {
        await withCheckedContinuation { continuation in
            conn.receive(minimumIncompleteLength: 1, maximumLength: maxLength) { content, _, isComplete, error in
                if let content, !content.isEmpty {
                    continuation.resume(returning: .data(content))
                } else if isComplete || error != nil {
                    continuation.resume(returning: .eof)
                } else {
                    continuation.resume(returning: .emptyContinue)
                }
            }
        }
    }

    private static func sendTCPStatic(_ conn: NWConnection, _ data: Data) async -> Bool {
        await withCheckedContinuation { continuation in
            conn.send(content: data, completion: .contentProcessed { error in
                continuation.resume(returning: error == nil)
            })
        }
    }
}

private final class LockedFlag: @unchecked Sendable {
    private let lock = NSLock()
    private var flag = false

    func trySet() -> Bool {
        lock.lock()
        defer { lock.unlock() }
        if flag { return false }
        flag = true
        return true
    }
}
