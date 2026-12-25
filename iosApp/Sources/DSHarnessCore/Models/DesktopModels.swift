import Foundation

public struct DesktopCredential: Codable, Sendable, Equatable {
    public let origin: String
    public let instanceId: String
    public let deviceId: String
    public let deviceToken: String
    public let deviceExpiresAt: Int64
    public let caBase64: String?
    public var sessionCookie: String?
    public var csrfToken: String?
    public var computerName: String?

    public init(
        origin: String,
        instanceId: String,
        deviceId: String,
        deviceToken: String,
        deviceExpiresAt: Int64,
        caBase64: String? = nil,
        sessionCookie: String? = nil,
        csrfToken: String? = nil,
        computerName: String? = nil
    ) {
        self.origin = origin
        self.instanceId = instanceId
        self.deviceId = deviceId
        self.deviceToken = deviceToken
        self.deviceExpiresAt = deviceExpiresAt
        self.caBase64 = caBase64
        self.sessionCookie = sessionCookie
        self.csrfToken = csrfToken
        self.computerName = computerName
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        origin = try c.decode(String.self, forKey: .origin)
        instanceId = try c.decode(String.self, forKey: .instanceId)
        deviceId = try c.decode(String.self, forKey: .deviceId)
        deviceToken = try c.decode(String.self, forKey: .deviceToken)
        deviceExpiresAt = try c.decode(Int64.self, forKey: .deviceExpiresAt)
        caBase64 = try c.decodeIfPresent(String.self, forKey: .caBase64)
        sessionCookie = try c.decodeIfPresent(String.self, forKey: .sessionCookie)
        csrfToken = try c.decodeIfPresent(String.self, forKey: .csrfToken)
        computerName = try c.decodeIfPresent(String.self, forKey: .computerName)
    }

    public var nativeApiBase: String {
        origin.trimmingCharacters(in: CharacterSet(charactersIn: "/")) + "/mobile-access/native/api/v1"
    }
}

public struct DesktopPairingPayload: Sendable, Equatable {
    public let origin: String
    public let instanceId: String
    public let token: String
    public let caBase64: String?
    public let requiresPrivateCA: Bool

    public init(origin: String, instanceId: String, token: String, caBase64: String?, requiresPrivateCA: Bool) {
        self.origin = origin
        self.instanceId = instanceId
        self.token = token
        self.caBase64 = caBase64
        self.requiresPrivateCA = requiresPrivateCA
    }
}

public enum DesktopPairingError: Error, LocalizedError, Equatable {
    case invalidPairingInput
    case missingOriginForShortKey
    case invalidOriginScheme

    public var errorDescription: String? {
        switch self {
        case .invalidPairingInput:
            return "移动访问配对信息无效，请从电脑端「DSHarness Go 互联插件」复制完整配对链接或密钥。"
        case .missingOriginForShortKey:
            return "短密钥模式需要同时填写电脑端网关地址（https://...）。"
        case .invalidOriginScheme:
            return "网关地址必须使用 HTTPS 协议。"
        }
    }
}

/// Parses the exact pairing links & `dsh1./dsh2.` keys emitted by `dsh-go-workspace@0.6.4-desktop.15`
/// and Android `MobileGateway.kt`.
public enum DesktopPairingParser {
    private static let officialKeyRegex = try! NSRegularExpression(pattern: #"^dsh([12])\.([a-f0-9]{64})\.([A-Za-z0-9_-]{43})$"#)
    private static let hex64Regex = try! NSRegularExpression(pattern: #"^[a-f0-9]{64}$"#)
    private static let token43Regex = try! NSRegularExpression(pattern: #"^[A-Za-z0-9_-]{43}$"#)

    public static func needsOrigin(_ source: String) -> Bool {
        let raw = source.trimmingCharacters(in: .whitespacesAndNewlines)
        return match(officialKeyRegex, in: raw) != nil
    }

    public static func parse(_ source: String, gatewayOrigin: String? = nil) throws -> DesktopPairingPayload {
        guard source.utf8.count <= 65_536 else { throw DesktopPairingError.invalidPairingInput }
        let raw = source.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !raw.isEmpty else { throw DesktopPairingError.invalidPairingInput }

        var parsedOrigin: String?
        var fragmentParams: [String: String] = [:]

        if raw.hasPrefix("https://") || raw.hasPrefix("http://") {
            guard let comps = URLComponents(string: raw),
                  comps.scheme?.lowercased() == "https",
                  comps.user == nil, comps.password == nil,
                  comps.query == nil,
                  comps.path == "/mobile-access/pair",
                  let host = comps.host, !host.isEmpty else {
                throw DesktopPairingError.invalidPairingInput
            }
            parsedOrigin = canonicalOrigin(host: host, port: comps.port)
            if let fragment = comps.fragment {
                for part in fragment.split(separator: "&") {
                    let kv = part.split(separator: "=", maxSplits: 1)
                    if kv.count == 2 {
                        let k = String(kv[0])
                        let v = String(kv[1]).removingPercentEncoding ?? String(kv[1])
                        fragmentParams[k] = v
                    }
                }
            }
        } else if let gatewayOrigin, !gatewayOrigin.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            parsedOrigin = try normalizeOrigin(gatewayOrigin)
        }

        if let origin = parsedOrigin,
           let instance = fragmentParams["instance"],
           let token = fragmentParams["token"] {
            guard match(hex64Regex, in: instance) != nil,
                  match(token43Regex, in: token) != nil else {
                throw DesktopPairingError.invalidPairingInput
            }
            let trust = fragmentParams["trust"]
            let host = URLComponents(string: origin)?.host ?? ""
            let requiresCA: Bool
            switch trust {
            case "system": requiresCA = false
            case "private-ca": requiresCA = true
            case nil: requiresCA = isPrivateHost(host)
            default: throw DesktopPairingError.invalidPairingInput
            }
            return DesktopPairingPayload(origin: origin, instanceId: instance, token: token, caBase64: nil, requiresPrivateCA: requiresCA)
        }

        let candidate = fragmentParams["token"] ?? fragmentParams["key"] ?? raw
        if let m = match(officialKeyRegex, in: candidate) {
            guard let origin = parsedOrigin else { throw DesktopPairingError.missingOriginForShortKey }
            let version = substring(candidate, range: m.range(at: 1))
            let instance = substring(candidate, range: m.range(at: 2))
            let token = substring(candidate, range: m.range(at: 3))
            let host = URLComponents(string: origin)?.host ?? ""
            return DesktopPairingPayload(
                origin: origin,
                instanceId: instance,
                token: token,
                caBase64: nil,
                requiresPrivateCA: version == "2" || isPrivateHost(host)
            )
        }

        let jsonData: Data
        if candidate.hasPrefix("{") {
            jsonData = Data(candidate.utf8)
        } else {
            let b64 = candidate.hasPrefix("dsh-mobile:") ? String(candidate.dropFirst("dsh-mobile:".count)) : candidate
            guard let decoded = decodeBase64URL(b64) else { throw DesktopPairingError.invalidPairingInput }
            jsonData = decoded
        }

        struct LegacyPayload: Decodable {
            let origin: String
            let instanceId: String
            let token: String
            let ca: String?
        }
        guard let legacy = try? JSONDecoder().decode(LegacyPayload.self, from: jsonData) else {
            throw DesktopPairingError.invalidPairingInput
        }
        let normalizedLegacyOrigin = try normalizeOrigin(legacy.origin)
        if let parsedOrigin, parsedOrigin != normalizedLegacyOrigin {
            throw DesktopPairingError.invalidPairingInput
        }
        guard match(hex64Regex, in: legacy.instanceId) != nil,
              match(token43Regex, in: legacy.token) != nil else {
            throw DesktopPairingError.invalidPairingInput
        }
        let host = URLComponents(string: normalizedLegacyOrigin)?.host ?? ""
        return DesktopPairingPayload(
            origin: normalizedLegacyOrigin,
            instanceId: legacy.instanceId,
            token: legacy.token,
            caBase64: legacy.ca?.isEmpty == true ? nil : legacy.ca,
            requiresPrivateCA: legacy.ca != nil || isPrivateHost(host)
        )
    }

    public static func normalizeOrigin(_ raw: String) throws -> String {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard let comps = URLComponents(string: trimmed),
              comps.scheme?.lowercased() == "https",
              comps.user == nil, comps.password == nil,
              comps.query == nil, comps.fragment == nil,
              (comps.path.isEmpty || comps.path == "/"),
              let host = comps.host, !host.isEmpty else {
            throw DesktopPairingError.invalidOriginScheme
        }
        return canonicalOrigin(host: host, port: comps.port)
    }

    private static func canonicalOrigin(host: String, port: Int?) -> String {
        if let port, port != 443 {
            return "https://\(host.lowercased()):\(port)"
        }
        return "https://\(host.lowercased())"
    }

    private static func isPrivateHost(_ host: String) -> Bool {
        let lower = host.lowercased()
        if lower == "localhost" || lower.hasSuffix(".local") || lower == "::1" ||
           lower.hasPrefix("fc") || lower.hasPrefix("fd") || lower.hasPrefix("fe80:") {
            return true
        }
        let parts = lower.split(separator: ".").compactMap { Int($0) }
        guard parts.count == 4, parts.allSatisfy({ (0...255).contains($0) }) else { return false }
        return parts[0] == 10 || parts[0] == 127 ||
               (parts[0] == 192 && parts[1] == 168) ||
               (parts[0] == 172 && (16...31).contains(parts[1]))
    }

    private static func match(_ regex: NSRegularExpression, in text: String) -> NSTextCheckingResult? {
        let range = NSRange(text.startIndex..<text.endIndex, in: text)
        return regex.firstMatch(in: text, options: [], range: range)
    }

    private static func substring(_ text: String, range: NSRange) -> String {
        guard let r = Range(range, in: text) else { return "" }
        return String(text[r])
    }

    private static func decodeBase64URL(_ input: String) -> Data? {
        var s = input.replacingOccurrences(of: "-", with: "+").replacingOccurrences(of: "_", with: "/")
        let rem = s.count % 4
        if rem != 0 { s += String(repeating: "=", count: 4 - rem) }
        return Data(base64Encoded: s)
    }
}

// MARK: - Interactive Questions & Approvals Protocol (`dsh-go-workspace@0.6.4-desktop.15`)

public struct PendingQuestionOption: Codable, Sendable, Equatable, Hashable, Identifiable {
    public var id: String { label }
    public let label: String
    public let description: String?

    public init(label: String, description: String? = nil) {
        self.label = label
        self.description = description
    }
}

public struct PendingQuestionPrompt: Codable, Sendable, Equatable, Identifiable {
    public var id: String { header + ":" + question }
    public let header: String
    public let question: String
    public let multiSelect: Bool
    public let options: [PendingQuestionOption]

    public init(header: String, question: String, multiSelect: Bool = false, options: [PendingQuestionOption]) {
        self.header = header
        self.question = question
        self.multiSelect = multiSelect
        self.options = options
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        header = try c.decodeIfPresent(String.self, forKey: .header) ?? ""
        question = try c.decode(String.self, forKey: .question)
        multiSelect = try c.decodeIfPresent(Bool.self, forKey: .multiSelect) ?? false
        options = try c.decodeIfPresent([PendingQuestionOption].self, forKey: .options) ?? []
    }
}

public struct PendingQuestion: Codable, Sendable, Equatable, Identifiable {
    public let id: String
    public let sessionId: String?
    public let questions: [PendingQuestionPrompt]

    private enum CodingKeys: String, CodingKey {
        case id, questionId, sessionId, questions
    }

    public init(id: String, sessionId: String? = nil, questions: [PendingQuestionPrompt]) {
        self.id = id
        self.sessionId = sessionId
        self.questions = questions
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decodeIfPresent(String.self, forKey: .questionId)
            ?? (try c.decode(String.self, forKey: .id))
        sessionId = try c.decodeIfPresent(String.self, forKey: .sessionId)
        questions = try c.decodeIfPresent([PendingQuestionPrompt].self, forKey: .questions) ?? []
    }

    public func encode(to encoder: Encoder) throws {
        var c = encoder.container(keyedBy: CodingKeys.self)
        try c.encode(id, forKey: .questionId)
        try c.encodeIfPresent(sessionId, forKey: .sessionId)
        try c.encode(questions, forKey: .questions)
    }
}

public struct UserQuestionAnswerItem: Codable, Sendable, Equatable {
    public let header: String
    public let question: String
    public let selected: [String]
    public let customText: String?

    public init(header: String, question: String, selected: [String], customText: String? = nil) {
        self.header = header
        self.question = question
        self.selected = selected
        self.customText = customText
    }
}

public struct UserQuestionAnswerBatch: Codable, Sendable, Equatable {
    public let answers: [UserQuestionAnswerItem]

    public init(answers: [UserQuestionAnswerItem]) {
        self.answers = answers
    }

    public init(answersMap: [String: [String]]) {
        self.answers = answersMap.map { UserQuestionAnswerItem(header: $0.key, question: $0.key, selected: $0.value) }
    }
}

public struct PendingApproval: Codable, Sendable, Equatable, Identifiable {
    public let id: String
    public let toolName: String
    public let summary: String
    public let commandPreview: String?
    public let risk: String?

    private enum CodingKeys: String, CodingKey {
        case id, approvalId, toolName, summary, reason, commandPreview, detail, risk
    }

    public init(id: String, toolName: String, summary: String, commandPreview: String? = nil, risk: String? = nil) {
        self.id = id
        self.toolName = toolName
        self.summary = summary
        self.commandPreview = commandPreview
        self.risk = risk
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decodeIfPresent(String.self, forKey: .approvalId)
            ?? (try c.decode(String.self, forKey: .id))
        toolName = try c.decodeIfPresent(String.self, forKey: .toolName) ?? "tool"
        summary = try c.decodeIfPresent(String.self, forKey: .reason)
            ?? (try c.decodeIfPresent(String.self, forKey: .summary))
            ?? "电脑端请求执行操作"
        commandPreview = try c.decodeIfPresent(String.self, forKey: .detail)
            ?? (try c.decodeIfPresent(String.self, forKey: .commandPreview))
        risk = try c.decodeIfPresent(String.self, forKey: .risk)
    }

    public func encode(to encoder: Encoder) throws {
        var c = encoder.container(keyedBy: CodingKeys.self)
        try c.encode(id, forKey: .approvalId)
        try c.encode(toolName, forKey: .toolName)
        try c.encode(summary, forKey: .reason)
        try c.encodeIfPresent(commandPreview, forKey: .detail)
        try c.encodeIfPresent(risk, forKey: .risk)
    }

    public var isHighRisk: Bool {
        let r = (risk ?? "").lowercased()
        return r == "high" || r == "critical" || r == "full-access" || toolName.lowercased().contains("shell") || toolName.lowercased().contains("delete")
    }
}

public struct RemoteSessionSummary: Codable, Sendable, Equatable, Identifiable {
    public let id: String
    public let title: String
    public let workspaceId: String?
    public let updatedAt: String?

    public init(id: String, title: String, workspaceId: String? = nil, updatedAt: String? = nil) {
        self.id = id
        self.title = title
        self.workspaceId = workspaceId
        self.updatedAt = updatedAt
    }
}

public struct RemoteTodoItem: Codable, Sendable, Equatable, Identifiable {
    public let id: String
    public let content: String
    public let status: String // pending / in_progress / completed

    public init(id: String = UUID().uuidString, content: String, status: String) {
        self.id = id
        self.content = content
        self.status = status
    }
}

public struct RemoteSlashCommand: Codable, Sendable, Equatable, Identifiable {
    public var id: String { name }
    public let name: String
    public let description: String

    public init(name: String, description: String) {
        self.name = name
        self.description = description
    }
}

public struct DesktopExtensionItem: Identifiable, Sendable, Equatable {
    public let id: String
    public let name: String
    public let description: String
    public let enabled: Bool
    public let statusText: String
    public let version: String?
    public let sessionId: String?

    public init(
        id: String,
        name: String,
        description: String,
        enabled: Bool,
        statusText: String,
        version: String? = nil,
        sessionId: String? = nil
    ) {
        self.id = id
        self.name = name
        self.description = description
        self.enabled = enabled
        self.statusText = statusText
        self.version = version
        self.sessionId = sessionId
    }
}

public struct RemoteWorkspaceRoot: Codable, Sendable, Equatable, Identifiable {
    public let id: String
    public let name: String
    public let path: String?

    public init(id: String, name: String, path: String? = nil) {
        self.id = id
        self.name = name
        self.path = path
    }
}

public struct RemoteDirectoryEntry: Codable, Sendable, Equatable, Identifiable {
    public var id: String { path }
    public let name: String
    public let path: String
    public let kind: String
    public let size: Int64?

    public var isDirectory: Bool { kind == "directory" }

    public init(name: String, path: String, kind: String, size: Int64? = nil) {
        self.name = name
        self.path = path
        self.kind = kind
        self.size = size
    }
}
