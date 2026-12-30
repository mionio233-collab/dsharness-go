import CryptoKit
import Foundation
import Network
import Security

enum PinnedEventWebSocketError: Error {
    case invalidEndpoint
    case unauthorized
    case handshakeFailed(Int)
    case protocolViolation
    case connectionClosed(UInt16?)
}

/// Minimal, strict RFC 6455 read-only WebSocket client over `NWConnection` + `NWProtocolTLS` with private-CA pinning.
///
/// Why this exists instead of `URLSession.webSocketTask(with:)`:
/// Apple's `URLSessionWebSocketTask` ignores/overwrites user-specified `Host` headers on WebSocket upgrades,
/// sending `Host: 127.0.0.1:<ephemeralRelayPort>` instead of the desktop gateway's canonical `Host: 127.0.0.1`.
/// `dsh-go-workspace`'s `assertExternalTrust` rejects any non-canonical `Host` with HTTP 403 `forbidden`.
/// Sending the RFC 6455 Upgrade directly over pinned TLS preserves the exact `Host`, `Origin`, and `Cookie` headers
/// over both `AccountRelayProxy` loopback tunnels and direct LAN gateways.
enum PinnedEventWebSocket {
    private static let rfc6455GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"
    private static let maxHeaderBytes = 16 * 1024
    private static let maxFramePayloadBytes = 4 * 1024 * 1024

    static func expectedAccept(for key: String) -> String {
        let digest = Insecure.SHA1.hash(data: Data((key + rfc6455GUID).utf8))
        return Data(digest).base64EncodedString()
    }

    static func buildUpgradeRequest(
        path: String,
        hostHeader: String,
        origin: String,
        cookie: String?,
        key: String
    ) -> Data {
        var lines = [
            "GET \(path) HTTP/1.1",
            "Host: \(hostHeader)",
            "Upgrade: websocket",
            "Connection: Upgrade",
            "Sec-WebSocket-Key: \(key)",
            "Sec-WebSocket-Version: 13",
            "Origin: \(origin)",
        ]
        if let cookie, !cookie.isEmpty {
            let formatted = cookie.contains("=") ? cookie : "dsh_ma_session=\(cookie)"
            lines.append("Cookie: \(formatted)")
        }
        lines.append("")
        lines.append("")
        return Data(lines.joined(separator: "\r\n").utf8)
    }

    static func buildMaskedControlFrame(opcode: UInt8, payload: Data = Data()) -> Data {
        let clamped = payload.prefix(125)
        var mask = [UInt8](repeating: 0, count: 4)
        _ = SecRandomCopyBytes(kSecRandomDefault, 4, &mask)
        var out = Data()
        out.append(0x80 | (opcode & 0x0F))
        out.append(0x80 | UInt8(clamped.count))
        out.append(contentsOf: mask)
        for (i, byte) in clamped.enumerated() {
            out.append(byte ^ mask[i & 3])
        }
        return out
    }

    /// Connects, performs RFC 6455 handshake, notifies `onConnected()`, and streams incoming UTF-8 text frames
    /// until cancelled or closed. Returns the WebSocket close code if the server sent a Close frame (e.g. `4001`).
    static func run(
        connectHost: String,
        connectPort: UInt16,
        useTLS: Bool,
        sniHost: String,
        expectedInstanceHex: String?,
        caBase64: String?,
        path: String,
        hostHeader: String,
        origin: String,
        cookie: String?,
        onConnected: @escaping @Sendable () -> Void,
        onMessage: @escaping @Sendable (String) -> Void
    ) async throws -> UInt16? {
        guard let nwPort = NWEndpoint.Port(rawValue: connectPort) else {
            throw PinnedEventWebSocketError.invalidEndpoint
        }
        let queue = DispatchQueue(label: "top.dsharnessgo.pinned-ws", qos: .userInitiated)
        let params: NWParameters
        if useTLS {
            let tls = NWProtocolTLS.Options()
            let secOpts = tls.securityProtocolOptions
            sec_protocol_options_set_tls_server_name(secOpts, sniHost)
            let expectedLower = expectedInstanceHex?.lowercased()
            let pinnedCADER: Data? = {
                guard let caBase64, let der = Data(base64Encoded: caBase64), der.count <= 16_384 else { return nil }
                let digest = SHA256.hash(data: der).map { String(format: "%02x", $0) }.joined()
                if expectedLower == nil || digest == expectedLower { return der }
                return nil
            }()
            sec_protocol_options_set_verify_block(secOpts, { _, secTrustRef, complete in
                let trust = sec_trust_copy_ref(secTrustRef).takeRetainedValue()
                if let der = pinnedCADER, let caCert = SecCertificateCreateWithData(nil, der as CFData) {
                    SecTrustSetAnchorCertificates(trust, [caCert] as CFArray)
                    SecTrustSetAnchorCertificatesOnly(trust, true)
                    var err: CFError?
                    complete(SecTrustEvaluateWithError(trust, &err))
                    return
                }
                if let expectedLower, let chain = SecTrustCopyCertificateChain(trust) as? [SecCertificate] {
                    let matched = chain.contains { cert in
                        let der = SecCertificateCopyData(cert) as Data
                        return SHA256.hash(data: der).map { String(format: "%02x", $0) }.joined() == expectedLower
                    }
                    complete(matched)
                    return
                }
                var err: CFError?
                complete(SecTrustEvaluateWithError(trust, &err))
            }, queue)
            params = NWParameters(tls: tls)
        } else {
            params = .tcp
        }

        let conn = NWConnection(host: NWEndpoint.Host(connectHost), port: nwPort, using: params)
        defer { conn.cancel() }

        return try await withTaskCancellationHandler {
            try await awaitReady(conn, queue: queue)

            var keyBytes = [UInt8](repeating: 0, count: 16)
            _ = SecRandomCopyBytes(kSecRandomDefault, 16, &keyBytes)
            let wsKey = Data(keyBytes).base64EncodedString()
            let upgradeReq = buildUpgradeRequest(
                path: path,
                hostHeader: hostHeader,
                origin: origin,
                cookie: cookie,
                key: wsKey
            )
            try await sendAll(conn, data: upgradeReq)

            var buffer = Data()
            let headerEndMarker = Data("\r\n\r\n".utf8)
            var headerRange: Range<Data.Index>?
            while headerRange == nil {
                if buffer.count > maxHeaderBytes { throw PinnedEventWebSocketError.protocolViolation }
                let chunk = try await receiveChunk(conn)
                if chunk.isEmpty { throw PinnedEventWebSocketError.connectionClosed(nil) }
                buffer.append(chunk)
                headerRange = buffer.range(of: headerEndMarker)
            }
            guard let range = headerRange else { throw PinnedEventWebSocketError.protocolViolation }
            let headerData = buffer.subdata(in: buffer.startIndex..<range.lowerBound)
            buffer.removeSubrange(buffer.startIndex..<range.upperBound)

            guard let headerStr = String(data: headerData, encoding: .utf8) else {
                throw PinnedEventWebSocketError.protocolViolation
            }
            let lines = headerStr.components(separatedBy: "\r\n")
            guard let statusLine = lines.first else { throw PinnedEventWebSocketError.protocolViolation }
            let statusParts = statusLine.split(separator: " ")
            let statusCode = statusParts.count >= 2 ? Int(statusParts[1]) ?? 0 : 0
            if statusCode == 401 { throw PinnedEventWebSocketError.unauthorized }
            guard statusCode == 101 else { throw PinnedEventWebSocketError.handshakeFailed(statusCode) }

            var headers: [String: String] = [:]
            for line in lines.dropFirst() {
                if let colon = line.firstIndex(of: ":") {
                    let k = line[..<colon].trimmingCharacters(in: .whitespaces).lowercased()
                    let v = line[line.index(after: colon)...].trimmingCharacters(in: .whitespaces)
                    headers[k] = v
                }
            }
            guard headers["sec-websocket-accept"] == expectedAccept(for: wsKey) else {
                throw PinnedEventWebSocketError.protocolViolation
            }

            onConnected()

            // Periodic RFC 6455 masked Ping keepalive (25s) to keep NATs and relay sockets warm.
            let pingTask = Task {
                while !Task.isCancelled {
                    try? await Task.sleep(nanoseconds: 25_000_000_000)
                    if Task.isCancelled { break }
                    let pingFrame = buildMaskedControlFrame(opcode: 0x9)
                    if (try? await sendAll(conn, data: pingFrame)) == nil { break }
                }
            }
            defer { pingTask.cancel() }

            var fragmentedOpcode: UInt8?
            var fragmentedPayload = Data()

            while !Task.isCancelled {
                try await ensureBytes(&buffer, count: 2, from: conn)
                let b0 = buffer[buffer.startIndex]
                let b1 = buffer[buffer.index(buffer.startIndex, offsetBy: 1)]
                let fin = (b0 & 0x80) != 0
                let opcode = b0 & 0x0F
                let masked = (b1 & 0x80) != 0
                var payloadLen = Int(b1 & 0x7F)
                var headerLen = 2

                if payloadLen == 126 {
                    headerLen += 2
                    try await ensureBytes(&buffer, count: headerLen, from: conn)
                    let hi = UInt16(buffer[buffer.index(buffer.startIndex, offsetBy: 2)])
                    let lo = UInt16(buffer[buffer.index(buffer.startIndex, offsetBy: 3)])
                    payloadLen = Int((hi << 8) | lo)
                } else if payloadLen == 127 {
                    headerLen += 8
                    try await ensureBytes(&buffer, count: headerLen, from: conn)
                    var len64: UInt64 = 0
                    for i in 0..<8 {
                        len64 = (len64 << 8) | UInt64(buffer[buffer.index(buffer.startIndex, offsetBy: 2 + i)])
                    }
                    guard len64 <= UInt64(maxFramePayloadBytes) else {
                        throw PinnedEventWebSocketError.protocolViolation
                    }
                    payloadLen = Int(len64)
                }
                guard payloadLen <= maxFramePayloadBytes else {
                    throw PinnedEventWebSocketError.protocolViolation
                }

                let maskOffset = headerLen
                if masked { headerLen += 4 }
                let totalLen = headerLen + payloadLen
                try await ensureBytes(&buffer, count: totalLen, from: conn)

                var payload = buffer.subdata(in: buffer.index(buffer.startIndex, offsetBy: headerLen)..<buffer.index(buffer.startIndex, offsetBy: totalLen))
                if masked {
                    let m0 = buffer[buffer.index(buffer.startIndex, offsetBy: maskOffset)]
                    let m1 = buffer[buffer.index(buffer.startIndex, offsetBy: maskOffset + 1)]
                    let m2 = buffer[buffer.index(buffer.startIndex, offsetBy: maskOffset + 2)]
                    let m3 = buffer[buffer.index(buffer.startIndex, offsetBy: maskOffset + 3)]
                    let maskBytes = [m0, m1, m2, m3]
                    var unmasked = Data(count: payload.count)
                    for i in 0..<payload.count {
                        unmasked[i] = payload[i] ^ maskBytes[i & 3]
                    }
                    payload = unmasked
                }
                buffer.removeSubrange(buffer.startIndex..<buffer.index(buffer.startIndex, offsetBy: totalLen))

                switch opcode {
                case 0x8: // Close
                    let code: UInt16? = payload.count >= 2
                        ? (UInt16(payload[payload.startIndex]) << 8) | UInt16(payload[payload.index(after: payload.startIndex)])
                        : nil
                    return code
                case 0x9: // Ping -> send Pong
                    let pong = buildMaskedControlFrame(opcode: 0xA, payload: payload)
                    _ = try? await sendAll(conn, data: pong)
                case 0xA: // Pong
                    break
                case 0x1, 0x2: // Text / Binary
                    if fin {
                        if let text = String(data: payload, encoding: .utf8) {
                            onMessage(text)
                        }
                    } else {
                        fragmentedOpcode = opcode
                        fragmentedPayload = payload
                    }
                case 0x0: // Continuation
                    guard fragmentedOpcode != nil else { continue }
                    guard fragmentedPayload.count + payload.count <= maxFramePayloadBytes else {
                        throw PinnedEventWebSocketError.protocolViolation
                    }
                    fragmentedPayload.append(payload)
                    if fin {
                        if let text = String(data: fragmentedPayload, encoding: .utf8) {
                            onMessage(text)
                        }
                        fragmentedOpcode = nil
                        fragmentedPayload = Data()
                    }
                default:
                    break
                }
            }
            return nil
        } onCancel: {
            conn.cancel()
        }
    }

    private static func ensureBytes(_ buffer: inout Data, count: Int, from conn: NWConnection) async throws {
        while buffer.count < count {
            let chunk = try await receiveChunk(conn)
            if chunk.isEmpty { throw PinnedEventWebSocketError.connectionClosed(nil) }
            buffer.append(chunk)
        }
    }

    private final class ReadyGate: @unchecked Sendable {
        private let lock = NSLock()
        private var finished = false
        private let continuation: CheckedContinuation<Void, Error>
        init(_ continuation: CheckedContinuation<Void, Error>) {
            self.continuation = continuation
        }
        func complete(_ result: Result<Void, Error>) {
            lock.lock()
            let shouldResume = !finished
            finished = true
            lock.unlock()
            if shouldResume {
                continuation.resume(with: result)
            }
        }
    }

    private static func awaitReady(_ conn: NWConnection, queue: DispatchQueue) async throws {
        try await withCheckedThrowingContinuation { (cont: CheckedContinuation<Void, Error>) in
            let gate = ReadyGate(cont)
            conn.stateUpdateHandler = { state in
                switch state {
                case .ready:
                    gate.complete(.success(()))
                case let .failed(err):
                    gate.complete(.failure(err))
                case .cancelled:
                    gate.complete(.failure(CancellationError()))
                default:
                    break
                }
            }
            conn.start(queue: queue)
        }
    }

    private static func sendAll(_ conn: NWConnection, data: Data) async throws {
        try await withCheckedThrowingContinuation { (cont: CheckedContinuation<Void, Error>) in
            conn.send(content: data, completion: .contentProcessed { err in
                if let err { cont.resume(throwing: err) }
                else { cont.resume() }
            })
        }
    }

    private static func receiveChunk(_ conn: NWConnection) async throws -> Data {
        try await withCheckedThrowingContinuation { (cont: CheckedContinuation<Data, Error>) in
            conn.receive(minimumIncompleteLength: 1, maximumLength: 65_536) { data, _, isComplete, err in
                if let err {
                    cont.resume(throwing: err)
                    return
                }
                if let data, !data.isEmpty {
                    cont.resume(returning: data)
                    return
                }
                if isComplete {
                    cont.resume(returning: Data())
                    return
                }
                // Ignore empty non-EOF callbacks by returning cleanly? Wait: re-issue receive!
                conn.receive(minimumIncompleteLength: 1, maximumLength: 65_536) { d2, _, complete2, err2 in
                    if let err2 { cont.resume(throwing: err2) }
                    else if let d2, !d2.isEmpty { cont.resume(returning: d2) }
                    else { cont.resume(returning: Data()) }
                }
            }
        }
    }
}
