import Foundation

/// Separates Phone (local iOS sandbox + local API providers) from Desktop (paired Mac/PC Harness).
public enum AppWorkspaceEnvironment: String, Codable, Sendable, CaseIterable, Equatable {
    case phone
    case desktop
}

public struct DesktopCredential: Codable, Sendable, Equatable {
    public let origin: String
    public let instanceId: String
    public let deviceId: String
    public let deviceToken: String
    public let deviceExpiresAt: Int64
    public let caBase64: String?
    public var sessionCookie: String?
    public var csrfToken: String?
    public var sessionExpiresAt: Int64?
    public var computerName: String?
    public var relay: AccountRelayTarget?

    public init(
        origin: String,
        instanceId: String,
        deviceId: String,
        deviceToken: String,
        deviceExpiresAt: Int64,
        caBase64: String? = nil,
        sessionCookie: String? = nil,
        csrfToken: String? = nil,
        sessionExpiresAt: Int64? = nil,
        computerName: String? = nil,
        relay: AccountRelayTarget? = nil
    ) {
        self.origin = origin
        self.instanceId = instanceId
        self.deviceId = deviceId
        self.deviceToken = deviceToken
        self.deviceExpiresAt = deviceExpiresAt
        self.caBase64 = caBase64
        self.sessionCookie = sessionCookie
        self.csrfToken = csrfToken
        self.sessionExpiresAt = sessionExpiresAt
        self.computerName = computerName
        self.relay = relay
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
        sessionExpiresAt = try c.decodeIfPresent(Int64.self, forKey: .sessionExpiresAt)
        computerName = try c.decodeIfPresent(String.self, forKey: .computerName)
        relay = try c.decodeIfPresent(AccountRelayTarget.self, forKey: .relay)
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
    public let id: String
    public let header: String
    public let question: String
    public let detail: String?
    public let multiSelect: Bool
    public let options: [PendingQuestionOption]

    private enum CodingKeys: String, CodingKey {
        case id, header, question, detail, multiSelect, options
    }

    public init(id: String? = nil, header: String, question: String, detail: String? = nil, multiSelect: Bool = false, options: [PendingQuestionOption]) {
        self.id = id ?? (header.isEmpty ? question : "\(header):\(question)")
        self.header = header
        self.question = question
        self.detail = detail
        self.multiSelect = multiSelect
        self.options = options
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        let hdr = try c.decodeIfPresent(String.self, forKey: .header) ?? ""
        let q = try c.decode(String.self, forKey: .question)
        id = try c.decodeIfPresent(String.self, forKey: .id) ?? (hdr.isEmpty ? q : "\(hdr):\(q)")
        header = hdr
        question = q
        detail = try c.decodeIfPresent(String.self, forKey: .detail)
        multiSelect = try c.decodeIfPresent(Bool.self, forKey: .multiSelect) ?? false
        options = try c.decodeIfPresent([PendingQuestionOption].self, forKey: .options) ?? []
    }
}

public struct PendingQuestion: Codable, Sendable, Equatable, Identifiable {
    public let id: String
    public let sessionId: String?
    public let callId: String?
    public let questions: [PendingQuestionPrompt]

    private enum CodingKeys: String, CodingKey {
        case id, questionId, sessionId, callId, questions
    }

    public init(id: String, sessionId: String? = nil, callId: String? = nil, questions: [PendingQuestionPrompt]) {
        self.id = id
        self.sessionId = sessionId
        self.callId = callId
        self.questions = questions
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decodeIfPresent(String.self, forKey: .questionId)
            ?? (try c.decode(String.self, forKey: .id))
        sessionId = try c.decodeIfPresent(String.self, forKey: .sessionId)
        callId = try c.decodeIfPresent(String.self, forKey: .callId)
        questions = try c.decodeIfPresent([PendingQuestionPrompt].self, forKey: .questions) ?? []
    }

    public func encode(to encoder: Encoder) throws {
        var c = encoder.container(keyedBy: CodingKeys.self)
        try c.encode(id, forKey: .questionId)
        try c.encodeIfPresent(sessionId, forKey: .sessionId)
        try c.encodeIfPresent(callId, forKey: .callId)
        try c.encode(questions, forKey: .questions)
    }
}

/// Wire format required by `router.ts` (`POST /api/v1/chat/sessions/:id/questions/:qid/answer`):
/// `{ "id": "<questionItemId>", "selected": [...], "custom": "..." }`
public struct UserQuestionAnswerItem: Codable, Sendable, Equatable {
    public let id: String
    public let header: String
    public let question: String
    public let selected: [String]
    public let customText: String?

    private enum CodingKeys: String, CodingKey {
        case id, selected, custom
    }

    public init(id: String? = nil, header: String, question: String, selected: [String], customText: String? = nil) {
        self.id = id ?? (header.isEmpty ? question : "\(header):\(question)")
        self.header = header
        self.question = question
        self.selected = selected
        self.customText = customText
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id)
        header = id
        question = id
        selected = try c.decodeIfPresent([String].self, forKey: .selected) ?? []
        customText = try c.decodeIfPresent(String.self, forKey: .custom)
    }

    public func encode(to encoder: Encoder) throws {
        var c = encoder.container(keyedBy: CodingKeys.self)
        try c.encode(id, forKey: .id)
        try c.encode(selected, forKey: .selected)
        if let custom = customText, !custom.isEmpty {
            try c.encode(custom, forKey: .custom)
        }
    }
}

public struct UserQuestionAnswerBatch: Codable, Sendable, Equatable {
    public let answers: [UserQuestionAnswerItem]

    public init(answers: [UserQuestionAnswerItem]) {
        self.answers = answers
    }

    public init(answersMap: [String: [String]]) {
        self.answers = answersMap.map { UserQuestionAnswerItem(id: $0.key, header: $0.key, question: $0.key, selected: $0.value) }
    }
}

public struct PendingApproval: Codable, Sendable, Equatable, Identifiable {
    public let id: String
    public let sessionId: String?
    public let toolName: String
    public let summary: String
    public let commandPreview: String?
    public let risk: String?

    private enum CodingKeys: String, CodingKey {
        case id, approvalId, sessionId, toolName, summary, reason, commandPreview, detail, risk
    }

    public init(id: String, sessionId: String? = nil, toolName: String, summary: String, commandPreview: String? = nil, risk: String? = nil) {
        self.id = id
        self.sessionId = sessionId
        self.toolName = toolName
        self.summary = summary
        self.commandPreview = commandPreview
        self.risk = risk
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decodeIfPresent(String.self, forKey: .approvalId)
            ?? (try c.decode(String.self, forKey: .id))
        sessionId = try c.decodeIfPresent(String.self, forKey: .sessionId)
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
        try c.encodeIfPresent(sessionId, forKey: .sessionId)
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

/// Matches `ChatSession` from `GET /mobile-access/native/api/v1/chat/sessions`.
public struct RemoteSessionSummary: Codable, Sendable, Equatable, Identifiable {
    public let id: String
    public let rootId: String?
    public let cwd: String?
    public let updatedAtMs: Int64
    public var running: Bool
    public let blank: Bool
    public var title: String
    public let rawTitle: String?
    public let workspaceId: String?
    public let workspaceTitle: String?
    public let agentPreset: String?
    public let parentSessionId: String?
    public let origin: String?
    public let pendingInteraction: String?

    public var isSubagent: Bool { origin == "subagent" }

    public var updatedAtDate: Date {
        Date(timeIntervalSince1970: TimeInterval(updatedAtMs) / 1000.0)
    }

    private enum CodingKeys: String, CodingKey {
        case id, rootId, cwd, updatedAt, running, blank, title, workspaceId, workspaceTitle, agentPreset, parentSessionId, origin, pendingInteraction
    }

    public init(
        id: String,
        title: String,
        workspaceId: String? = nil,
        workspaceTitle: String? = nil,
        rootId: String? = nil,
        cwd: String? = nil,
        updatedAtMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000),
        running: Bool = false,
        blank: Bool = false,
        agentPreset: String? = nil,
        parentSessionId: String? = nil,
        origin: String? = nil,
        pendingInteraction: String? = nil
    ) {
        self.id = id
        self.rootId = rootId
        self.cwd = cwd
        self.updatedAtMs = updatedAtMs
        self.running = running
        self.blank = blank
        self.rawTitle = title
        self.title = title.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? "新会话" : title
        self.workspaceId = workspaceId
        self.workspaceTitle = workspaceTitle
        self.agentPreset = agentPreset
        self.parentSessionId = parentSessionId
        self.origin = origin
        self.pendingInteraction = pendingInteraction
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id)
        rootId = try c.decodeIfPresent(String.self, forKey: .rootId)
        cwd = try c.decodeIfPresent(String.self, forKey: .cwd)
        if let ms = try? c.decode(Int64.self, forKey: .updatedAt) {
            updatedAtMs = ms
        } else if let dbl = try? c.decode(Double.self, forKey: .updatedAt) {
            updatedAtMs = Int64(dbl)
        } else if let str = try? c.decode(String.self, forKey: .updatedAt),
                  let iso = ISO8601DateFormatter().date(from: str) {
            updatedAtMs = Int64(iso.timeIntervalSince1970 * 1000)
        } else {
            updatedAtMs = 0
        }
        running = try c.decodeIfPresent(Bool.self, forKey: .running) ?? false
        blank = try c.decodeIfPresent(Bool.self, forKey: .blank) ?? false
        let decodedTitle = try c.decodeIfPresent(String.self, forKey: .title)
        rawTitle = decodedTitle
        workspaceId = try c.decodeIfPresent(String.self, forKey: .workspaceId)
        workspaceTitle = try c.decodeIfPresent(String.self, forKey: .workspaceTitle)
        agentPreset = try c.decodeIfPresent(String.self, forKey: .agentPreset)
        parentSessionId = try c.decodeIfPresent(String.self, forKey: .parentSessionId)
        origin = try c.decodeIfPresent(String.self, forKey: .origin)
        pendingInteraction = try c.decodeIfPresent(String.self, forKey: .pendingInteraction)
        let trimmed = decodedTitle?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        title = trimmed.isEmpty ? "新会话" : trimmed
    }

    public func encode(to encoder: Encoder) throws {
        var c = encoder.container(keyedBy: CodingKeys.self)
        try c.encode(id, forKey: .id)
        try c.encodeIfPresent(rootId, forKey: .rootId)
        try c.encodeIfPresent(cwd, forKey: .cwd)
        try c.encode(updatedAtMs, forKey: .updatedAt)
        try c.encode(running, forKey: .running)
        try c.encode(blank, forKey: .blank)
        try c.encodeIfPresent(rawTitle ?? title, forKey: .title)
        try c.encodeIfPresent(workspaceId, forKey: .workspaceId)
        try c.encodeIfPresent(workspaceTitle, forKey: .workspaceTitle)
        try c.encodeIfPresent(agentPreset, forKey: .agentPreset)
        try c.encodeIfPresent(parentSessionId, forKey: .parentSessionId)
        try c.encodeIfPresent(origin, forKey: .origin)
        try c.encodeIfPresent(pendingInteraction, forKey: .pendingInteraction)
    }
}

/// Matches `ChatWorkspace` from `GET /mobile-access/native/api/v1/chat/workspaces`.
public struct RemoteChatWorkspace: Codable, Sendable, Equatable, Identifiable, Hashable {
    public let id: String
    public var title: String
    public let rootId: String
    public let path: String
    public let createdAt: String?
    public let updatedAt: String?

    public init(id: String, title: String, rootId: String, path: String, createdAt: String? = nil, updatedAt: String? = nil) {
        self.id = id
        self.title = title
        self.rootId = rootId
        self.path = path
        self.createdAt = createdAt
        self.updatedAt = updatedAt
    }
}

/// Matches `ModelSelection` / `SessionModels` from `GET /chat/models` and `GET /chat/sessions/:id/models`.
public struct RemoteModelSelection: Codable, Sendable, Equatable {
    public let provider: String
    public let model: String
    public let reasoningEffort: String?

    public init(provider: String, model: String, reasoningEffort: String? = nil) {
        self.provider = provider
        self.model = model
        self.reasoningEffort = reasoningEffort
    }

    /// Builds a valid `RemoteModelSelection` for `model` that NEVER carries an unsupported
    /// `reasoningEffort` (such as `"high"`) from a previously active model onto a model that does not support it.
    public static func resolved(
        provider: String,
        model: RemoteModelView,
        preferredEffort: String? = nil
    ) -> RemoteModelSelection {
        guard let reasoning = model.reasoning, !reasoning.efforts.isEmpty else {
            return RemoteModelSelection(provider: provider, model: model.id, reasoningEffort: nil)
        }
        let validIds = Set(reasoning.efforts.map(\.id))
        if let def = reasoning.defaultEffort, validIds.contains(def) {
            if let pref = preferredEffort, validIds.contains(pref) {
                return RemoteModelSelection(provider: provider, model: model.id, reasoningEffort: pref)
            }
            return RemoteModelSelection(provider: provider, model: model.id, reasoningEffort: def)
        }
        if let pref = preferredEffort, validIds.contains(pref) {
            return RemoteModelSelection(provider: provider, model: model.id, reasoningEffort: pref)
        }
        return RemoteModelSelection(provider: provider, model: model.id, reasoningEffort: reasoning.efforts.first?.id)
    }
}

public struct RemoteModelReasoningEffort: Codable, Sendable, Equatable, Identifiable {
    public let id: String
    public let name: String
    public let description: String?

    public init(id: String, name: String, description: String? = nil) {
        self.id = id
        self.name = name
        self.description = description
    }
}

public struct RemoteModelReasoning: Codable, Sendable, Equatable {
    public let efforts: [RemoteModelReasoningEffort]
    public let defaultEffort: String?

    public init(efforts: [RemoteModelReasoningEffort], defaultEffort: String? = nil) {
        self.efforts = efforts
        self.defaultEffort = defaultEffort
    }
}

public struct RemoteModelView: Codable, Sendable, Equatable, Identifiable {
    public let id: String
    public let name: String
    public let description: String?
    public let contextWindow: Int64?
    public let maxTokens: Int64?
    public let reasoning: RemoteModelReasoning?

    public init(
        id: String,
        name: String? = nil,
        description: String? = nil,
        contextWindow: Int64? = nil,
        maxTokens: Int64? = nil,
        reasoning: RemoteModelReasoning? = nil
    ) {
        self.id = id
        self.name = (name?.isEmpty == false) ? name! : id
        self.description = description
        self.contextWindow = contextWindow
        self.maxTokens = maxTokens
        self.reasoning = reasoning
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id)
        let decodedName = try c.decodeIfPresent(String.self, forKey: .name)
        name = (decodedName?.isEmpty == false) ? decodedName! : id
        description = try c.decodeIfPresent(String.self, forKey: .description)
        if let cw = try? c.decodeIfPresent(Int64.self, forKey: .contextWindow) {
            contextWindow = cw
        } else if let cwD = try? c.decodeIfPresent(Double.self, forKey: .contextWindow) {
            contextWindow = Int64(cwD)
        } else {
            contextWindow = nil
        }
        if let mt = try? c.decodeIfPresent(Int64.self, forKey: .maxTokens) {
            maxTokens = mt
        } else if let mtD = try? c.decodeIfPresent(Double.self, forKey: .maxTokens) {
            maxTokens = Int64(mtD)
        } else {
            maxTokens = nil
        }
        reasoning = try c.decodeIfPresent(RemoteModelReasoning.self, forKey: .reasoning)
    }
}

public struct RemoteModelProviderGroup: Codable, Sendable, Equatable, Identifiable {
    public let id: String
    public let name: String
    public let models: [RemoteModelView]

    public init(id: String, name: String, models: [RemoteModelView]) {
        self.id = id
        self.name = name
        self.models = models
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id)
        name = try c.decodeIfPresent(String.self, forKey: .name) ?? id
        models = try c.decodeIfPresent([RemoteModelView].self, forKey: .models) ?? []
    }
}

public struct RemoteSessionModels: Codable, Sendable, Equatable {
    public let current: RemoteModelSelection
    public let routable: Bool
    public let groups: [RemoteModelProviderGroup]

    public init(current: RemoteModelSelection, routable: Bool = true, groups: [RemoteModelProviderGroup] = []) {
        self.current = current
        self.routable = routable
        self.groups = groups
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        let decodedGroups = try c.decodeIfPresent([RemoteModelProviderGroup].self, forKey: .groups) ?? []
        groups = decodedGroups
        routable = try c.decodeIfPresent(Bool.self, forKey: .routable) ?? !decodedGroups.isEmpty
        if let cur = try c.decodeIfPresent(RemoteModelSelection.self, forKey: .current) {
            current = cur
        } else if let firstGroup = decodedGroups.first(where: { !$0.models.isEmpty }),
                  let firstModel = firstGroup.models.first {
            current = RemoteModelSelection(
                provider: firstGroup.id,
                model: firstModel.id,
                reasoningEffort: firstModel.reasoning?.defaultEffort
            )
        } else {
            current = RemoteModelSelection(provider: "", model: "", reasoningEffort: nil)
        }
    }
}

public struct RemoteAgentPreset: Codable, Sendable, Equatable, Identifiable {
    public let id: String
    public let name: String
    public let description: String?
    public let trust: String?
    public let isDefault: Bool
    public let available: Bool

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id)
        name = try c.decodeIfPresent(String.self, forKey: .name) ?? id
        description = try c.decodeIfPresent(String.self, forKey: .description)
        trust = try c.decodeIfPresent(String.self, forKey: .trust)
        isDefault = try c.decodeIfPresent(Bool.self, forKey: .isDefault) ?? false
        available = try c.decodeIfPresent(Bool.self, forKey: .available) ?? true
    }
}

/// Parsed desktop conversation history from `GET /chat/sessions/:id/messages` (event log + projections).
public struct RemoteHistoryPayload: Sendable, Equatable {
    public let messages: [ChatMessage]
    public let todos: [RemoteTodoItem]
    public let hasMore: Bool
    public let earliestSeq: Int?
    public let latestSeq: Int?

    public init(messages: [ChatMessage], todos: [RemoteTodoItem] = [], hasMore: Bool = false, earliestSeq: Int? = nil, latestSeq: Int? = nil) {
        self.messages = messages
        self.todos = todos
        self.hasMore = hasMore
        self.earliestSeq = earliestSeq
        self.latestSeq = latestSeq
    }
}

/// Live events pushed by desktop WebSocket `/mobile-access/native/api/v1/events`.
public enum RemoteStreamEvent: Sendable {
    case connected(Bool)
    case delta(sessionId: String, turn: Int, step: Int, index: Int, isReasoning: Bool, text: String)
    case toolCall(sessionId: String, turn: Int, step: Int, name: String, summary: String)
    case toolResult(sessionId: String, turn: Int, step: Int, isError: Bool, text: String)
    case messageCommitted(sessionId: String, role: String?, turn: Int?, step: Int?)
    case turnStart(sessionId: String)
    case turnEnd(sessionId: String)
    case sessionStatus(sessionId: String)
    case approvalChanged(sessionId: String)
    case questionRequested(sessionId: String, question: PendingQuestion)
    case questionResolved(sessionId: String, questionId: String)
    case other(type: String, sessionId: String?)
}

/// Parses desktop event-sourced `ChatHistory` JSON (`{ events: [{ event, view }], hasMore, projections }`)
/// into iOS `ChatMessage` rows matching Android `ChatPresentation.kt` & `RemoteChatPresentation.kt`.
public enum RemoteHistoryParser {
    public static func parse(data: Data, sessionId: String) -> RemoteHistoryPayload {
        guard let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else {
            return RemoteHistoryPayload(messages: [])
        }

        // Legacy fallback if a proxy ever returns `{ items: [{ role, content }] }`
        if root["events"] == nil,
           let rawItems = (root["items"] as? [[String: Any]]) ?? (root["messages"] as? [[String: Any]]) {
            let msgs: [ChatMessage] = rawItems.compactMap { raw in
                let roleStr = (raw["role"] as? String ?? "").lowercased()
                let role: ChatRole = roleStr == "user" ? .user : (roleStr == "system" ? .system : .assistant)
                let content = (raw["content"] as? String) ?? (raw["text"] as? String) ?? ""
                let reasoning = (raw["reasoning"] as? String) ?? (raw["thinking"] as? String)
                let id = (raw["id"] as? String) ?? UUID().uuidString
                let model = raw["model"] as? String
                return ChatMessage(id: id, role: role, content: content, reasoning: reasoning, modelLabel: model)
            }
            return RemoteHistoryPayload(messages: msgs)
        }

        let entries = (root["events"] as? [[String: Any]]) ?? []
        let hasMore = (root["hasMore"] as? Bool) ?? false

        // Extract projections.values.todos
        var todos: [RemoteTodoItem] = []
        if let projections = root["projections"] as? [String: Any],
           let values = projections["values"] as? [String: Any],
           let rawTodos = values["todos"] as? [[String: Any]] {
            for (idx, item) in rawTodos.enumerated() {
                if let content = item["content"] as? String, !content.isEmpty,
                   let status = item["status"] as? String {
                    todos.append(RemoteTodoItem(id: "todo-\(idx)-\(content.prefix(16))", content: content, status: status))
                }
            }
        }

        var earliestSeq: Int?
        var latestSeq: Int?
        var toolNamesByCallId: [String: String] = [:]
        for entry in entries {
            guard let ev = entry["event"] as? [String: Any] else { continue }
            if let seq = ev["seq"] as? Int {
                earliestSeq = earliestSeq.map { min($0, seq) } ?? seq
                latestSeq = latestSeq.map { max($0, seq) } ?? seq
            }
            if (ev["type"] as? String) == "tool/call",
               let evData = ev["data"] as? [String: Any],
               let callId = evData["callId"] as? String,
               let name = evData["name"] as? String {
                toolNamesByCallId[callId] = name
            }
        }

        // Group events into conversational turns (each user/message starts a new turn; assistant steps, reasoning, tools, deliverables fold cleanly into the assistant reply)
        var messages: [ChatMessage] = []
        var turnStarts: [Int: Int64] = [:]
        var currentTurn: Int?
        var pendingReasoning: [String] = []
        var pendingToolCalls: [ToolCallRecord] = []
        var pendingDelivered: [DeliveredFile] = []
        var pendingAssistantParts: [String] = []
        var pendingAssistantModel: String?
        var pendingAssistantTokens: Int?
        var pendingPromptTokens: Int?
        var pendingCompletionTokens: Int?
        var pendingCachedTokens: Int?
        var pendingAssistantSeq: Int?
        var pendingAssistantTime: Int64?
        var pendingDuration: Double?
        var pendingInterrupted = false

        func flushAssistant() {
            let content = pendingAssistantParts.joined(separator: "\n\n").trimmingCharacters(in: .whitespacesAndNewlines)
            let reasoningText = pendingReasoning.joined(separator: "\n\n").trimmingCharacters(in: .whitespacesAndNewlines)
            guard !content.isEmpty || !reasoningText.isEmpty || !pendingToolCalls.isEmpty || !pendingDelivered.isEmpty else {
                return
            }
            let msgId = pendingAssistantSeq.map { "remote-\(sessionId)-a-\($0)" } ?? "remote-\(sessionId)-a-\(messages.count)"
            let created = pendingAssistantTime.map { Date(timeIntervalSince1970: TimeInterval($0) / 1000.0) } ?? Date()
            let formattedModel = pendingAssistantModel.map { ModelNameFormatter.displayTitle(for: $0) }
            messages.append(ChatMessage(
                id: msgId,
                role: .assistant,
                content: content,
                reasoning: reasoningText.isEmpty ? nil : reasoningText,
                modelLabel: formattedModel,
                durationSeconds: pendingDuration,
                tokenCount: pendingAssistantTokens,
                promptTokens: pendingPromptTokens,
                completionTokens: pendingCompletionTokens,
                cachedTokens: pendingCachedTokens,
                deliveredFiles: pendingDelivered,
                toolCalls: pendingToolCalls,
                createdAt: created,
                isInterrupted: pendingInterrupted
            ))
            pendingReasoning = []
            pendingToolCalls = []
            pendingDelivered = []
            pendingAssistantParts = []
            pendingAssistantModel = nil
            pendingAssistantTokens = nil
            pendingPromptTokens = nil
            pendingCompletionTokens = nil
            pendingCachedTokens = nil
            pendingAssistantSeq = nil
            pendingAssistantTime = nil
            pendingDuration = nil
            pendingInterrupted = false
        }

        for entry in entries {
            guard let ev = entry["event"] as? [String: Any],
                  let type = ev["type"] as? String else { continue }
            let seq = (ev["seq"] as? Int) ?? 0
            let timeMs = (ev["time"] as? Int64) ?? Int64((ev["time"] as? Double) ?? 0)
            let evData = (ev["data"] as? [String: Any]) ?? [:]
            let turn = evData["turn"] as? Int

            switch type {
            case "turn/start":
                if let t = turn {
                    currentTurn = t
                    if timeMs > 0 { turnStarts[t] = timeMs }
                }

            case "turn/end":
                let t = turn ?? currentTurn
                if let t, let start = turnStarts[t], timeMs > start {
                    pendingDuration = max(1.0, Double(timeMs - start) / 1000.0)
                }
                let reasonKind = ((evData["reason"] as? [String: Any])?["kind"] as? String) ?? (evData["kind"] as? String)
                if reasonKind == "aborted" || reasonKind == "interrupted" || reasonKind == "cancelled" || reasonKind == "canceled" {
                    pendingInterrupted = true
                }
                flushAssistant()
                if turn == nil || currentTurn == turn { currentTurn = nil }

            case "user/message":
                let source = evData["source"] as? [String: Any]
                let kind = source?["kind"] as? String
                // Only actual user prompts create user bubbles (skip injected agent-instructions / skill context)
                guard kind == "user" || source == nil else { continue }
                let text = extractContentText(evData["content"])
                guard !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { continue }
                flushAssistant()
                let created = timeMs > 0 ? Date(timeIntervalSince1970: TimeInterval(timeMs) / 1000.0) : Date()
                messages.append(ChatMessage(
                    id: "remote-\(sessionId)-u-\(seq)",
                    role: .user,
                    content: text,
                    createdAt: created
                ))

            case "assistant/message":
                let messageObj = (evData["message"] as? [String: Any]) ?? evData
                if let m = (evData["model"] as? String) ?? (messageObj["model"] as? String), !m.isEmpty {
                    pendingAssistantModel = m
                }
                if let usage = (evData["usage"] as? [String: Any]) ?? (messageObj["usage"] as? [String: Any]) {
                    if let tot = intFromAny(usage["totalTokens"]) { pendingAssistantTokens = (pendingAssistantTokens ?? 0) + tot }
                    if let inp = intFromAny(usage["inputTokens"] ?? usage["promptTokens"]) { pendingPromptTokens = (pendingPromptTokens ?? 0) + inp }
                    if let out = intFromAny(usage["outputTokens"] ?? usage["completionTokens"]) { pendingCompletionTokens = (pendingCompletionTokens ?? 0) + out }
                    if let cr = intFromAny(usage["cacheReadTokens"]) { pendingCachedTokens = (pendingCachedTokens ?? 0) + cr }
                }
                pendingAssistantSeq = seq
                if timeMs > 0 { pendingAssistantTime = timeMs }

                if let blocks = messageObj["content"] as? [[String: Any]] {
                    for block in blocks {
                        let bType = (block["type"] as? String) ?? ""
                        if bType == "text", let txt = block["text"] as? String, !txt.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                            pendingAssistantParts.append(txt)
                        } else if bType == "reasoning", let txt = block["text"] as? String, !txt.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                            pendingReasoning.append(txt)
                        } else if bType == "image", let md = extractImageMarkdown(block) {
                            pendingAssistantParts.append(md)
                        }
                    }
                } else {
                    let txt = extractContentText(messageObj["content"])
                    if !txt.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                        pendingAssistantParts.append(txt)
                    }
                }

            case "tool/call":
                let name = (evData["name"] as? String) ?? "tool"
                let args = (evData["arguments"] as? String) ?? ""
                let callId = (evData["callId"] as? String) ?? "tc-\(seq)"
                let viewDesc = ((entry["view"] as? [String: Any])?["view"] as? [String: Any])?["description"] as? String
                let summary = viewDesc ?? summarizeArguments(args) ?? name
                pendingToolCalls.append(ToolCallRecord(
                    id: callId,
                    name: name,
                    arguments: String(summary.prefix(200)),
                    output: "",
                    succeeded: true,
                    durationMs: 0
                ))
                pendingAssistantSeq = pendingAssistantSeq ?? seq
                if timeMs > 0 { pendingAssistantTime = pendingAssistantTime ?? timeMs }

            case "tool/result":
                let msgObj = (evData["message"] as? [String: Any]) ?? evData
                let isError = (msgObj["isError"] as? Bool) ?? false
                let callId = (msgObj["toolCallId"] as? String) ?? (evData["callId"] as? String)
                let output = extractContentText(msgObj["content"])
                if let callId, let idx = pendingToolCalls.firstIndex(where: { $0.id == callId }) {
                    let prev = pendingToolCalls[idx]
                    pendingToolCalls[idx] = ToolCallRecord(
                        id: prev.id,
                        name: prev.name,
                        arguments: prev.arguments,
                        output: String(output.prefix(320)),
                        succeeded: !isError,
                        durationMs: prev.durationMs
                    )
                } else if isError {
                    let name = callId.flatMap { toolNamesByCallId[$0] } ?? "tool"
                    pendingToolCalls.append(ToolCallRecord(
                        id: "err-\(seq)",
                        name: name,
                        arguments: "",
                        output: String(output.prefix(320)),
                        succeeded: false,
                        durationMs: 0
                    ))
                }

            case "deliverables/presented":
                if let files = evData["files"] as? [[String: Any]] {
                    for f in files {
                        guard let rawPath = (f["path"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines),
                              !rawPath.isEmpty else { continue }
                        let fileName = (rawPath as NSString).lastPathComponent
                        if !pendingDelivered.contains(where: { $0.relativePath == rawPath }) {
                            pendingDelivered.append(DeliveredFile(
                                id: "remote-asset-\(sessionId)-\(rawPath)",
                                name: fileName.isEmpty ? rawPath : fileName,
                                relativePath: rawPath,
                                sizeBytes: 0,
                                kind: DeliveredFileKind.infer(from: fileName),
                                localURLString: "dsh-remote-asset://\(sessionId)/\(rawPath.addingPercentEncoding(withAllowedCharacters: .urlPathAllowed) ?? rawPath)"
                            ))
                        }
                    }
                }

            default:
                break
            }
        }
        flushAssistant()

        return RemoteHistoryPayload(
            messages: messages,
            todos: todos,
            hasMore: hasMore,
            earliestSeq: earliestSeq,
            latestSeq: latestSeq
        )
    }

    private static func extractContentText(_ raw: Any?) -> String {
        if let s = raw as? String { return s }
        if let arr = raw as? [[String: Any]] {
            return arr.compactMap { block -> String? in
                let type = (block["type"] as? String) ?? ""
                if type == "text" || type == "reasoning" { return block["text"] as? String }
                if type == "image" { return extractImageMarkdown(block) }
                return nil
            }.filter { !$0.isEmpty }.joined(separator: "\n\n")
        }
        return ""
    }

    private static func extractImageMarkdown(_ block: [String: Any]) -> String? {
        if let ref = block["attachment"] as? [String: Any],
           let id = ref["attachmentId"] as? String, !id.isEmpty {
            let mt = (ref["mediaType"] as? String) ?? "image/png"
            let ext: String = mt == "image/jpeg" ? "jpg" : (mt == "image/webp" ? "webp" : (mt == "image/gif" ? "gif" : "png"))
            return "![image](attachment:\(id).\(ext))"
        }
        if let url = block["url"] as? String, !url.isEmpty {
            return "![image](\(url))"
        }
        return nil
    }

    private static func summarizeArguments(_ raw: String) -> String? {
        guard !raw.isEmpty,
              let data = raw.data(using: .utf8),
              let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else { return nil }
        for key in ["description", "path", "file_path", "query", "pattern", "url", "command", "name", "package"] {
            if let v = obj[key] as? String, !v.isEmpty {
                return v.components(separatedBy: .newlines).first
            }
        }
        return nil
    }

    private static func intFromAny(_ value: Any?) -> Int? {
        if let i = value as? Int { return i }
        if let i64 = value as? Int64 { return Int(i64) }
        if let d = value as? Double { return Int(d) }
        if let s = value as? String { return Int(s) }
        return nil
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

/// Matches `RootView` from `GET /mobile-access/native/api/v1/roots` (`{ id, label, createdAt }`).
public struct RemoteWorkspaceRoot: Codable, Sendable, Equatable, Identifiable {
    public let id: String
    public let label: String
    public let createdAt: Int64?
    public let path: String?

    public var name: String { label }

    private enum CodingKeys: String, CodingKey {
        case id, label, name, createdAt, path
    }

    public init(id: String, name: String, path: String? = nil, createdAt: Int64? = nil) {
        self.id = id
        self.label = name
        self.path = path
        self.createdAt = createdAt
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id)
        label = try c.decodeIfPresent(String.self, forKey: .label)
            ?? (try c.decodeIfPresent(String.self, forKey: .name))
            ?? id
        createdAt = try c.decodeIfPresent(Int64.self, forKey: .createdAt)
        path = try c.decodeIfPresent(String.self, forKey: .path)
    }

    public func encode(to encoder: Encoder) throws {
        var c = encoder.container(keyedBy: CodingKeys.self)
        try c.encode(id, forKey: .id)
        try c.encode(label, forKey: .label)
        try c.encodeIfPresent(createdAt, forKey: .createdAt)
        try c.encodeIfPresent(path, forKey: .path)
    }
}

public struct RemoteDirectoryEntry: Codable, Sendable, Equatable, Identifiable {
    public var id: String { path }
    public let name: String
    public let path: String
    public let kind: String
    public let size: Int64?
    public let modifiedAt: Double?
    public let writable: Bool?

    public var isDirectory: Bool { kind == "directory" }

    public init(name: String, path: String, kind: String, size: Int64? = nil, modifiedAt: Double? = nil, writable: Bool? = nil) {
        self.name = name
        self.path = path
        self.kind = kind
        self.size = size
        self.modifiedAt = modifiedAt
        self.writable = writable
    }
}

/// Resolves exact session asset paths & workspace root-relative fallback candidates for desktop delivered files.
/// Preserves leading `/` on macOS/Linux absolute paths (fixing `split(omittingEmptySubsequences: true)` eating `/`)
/// and handles relative paths, `./` prefixes, Windows backslashes, and `root.path` prefix stripping.
public enum RemoteAssetPathResolver {
    public struct ResolvedTarget: Sendable, Equatable {
        public let sessionId: String
        public let primaryPath: String
        public let assetPathCandidates: [String]
        public let rootFallbacks: [(rootId: String, path: String)]

        public static func == (lhs: ResolvedTarget, rhs: ResolvedTarget) -> Bool {
            lhs.sessionId == rhs.sessionId
                && lhs.primaryPath == rhs.primaryPath
                && lhs.assetPathCandidates == rhs.assetPathCandidates
                && lhs.rootFallbacks.count == rhs.rootFallbacks.count
                && zip(lhs.rootFallbacks, rhs.rootFallbacks).allSatisfy { $0.rootId == $1.rootId && $0.path == $1.path }
        }
    }

    public static func resolve(
        file: DeliveredFile,
        sessions: [RemoteSessionSummary],
        roots: [RemoteWorkspaceRoot]
    ) -> ResolvedTarget? {
        guard let urlStr = file.localURLString, urlStr.hasPrefix("dsh-remote-asset://") else {
            return nil
        }
        let trimmed = String(urlStr.dropFirst("dsh-remote-asset://".count))
        let parts = trimmed.split(separator: "/", maxSplits: 1, omittingEmptySubsequences: false)
        guard parts.count == 2 else { return nil }
        let sid = String(parts[0])
        let decodedURLPath = String(parts[1]).removingPercentEncoding ?? String(parts[1])
        // Prefer verbatim `file.relativePath` (unmodified from `deliverables/presented`); only fall back to URL suffix.
        let primary = file.relativePath.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
            ? decodedURLPath
            : file.relativePath.trimmingCharacters(in: .whitespacesAndNewlines)

        let matchedSession = sessions.first(where: { $0.id == sid })
        let cwd = (matchedSession?.cwd ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        let normCwd = stripTrailingSlashes(cwd.replacingOccurrences(of: "\\", with: "/"))
        let normPrimary = primary.replacingOccurrences(of: "\\", with: "/")

        var assetCandidates: [String] = []
        func pushAsset(_ candidate: String) {
            let c = candidate.trimmingCharacters(in: .whitespacesAndNewlines)
            if !c.isEmpty && !assetCandidates.contains(c) {
                assetCandidates.append(c)
            }
        }

        // 1. Exact verbatim path (matches Android `downloadChatAsset(sessionId, delivered.path)`)
        pushAsset(primary)
        if normPrimary != primary { pushAsset(normPrimary) }

        // 2. If `./relative`, also try stripped `relative` and absolute `cwd/relative`
        if normPrimary.hasPrefix("./") {
            let stripped = String(normPrimary.dropFirst(2))
            pushAsset(stripped)
            if !normCwd.isEmpty { pushAsset("\(normCwd)/\(stripped)") }
        } else if !normPrimary.hasPrefix("/") && !normCwd.isEmpty && !isWindowsAbsolute(normPrimary) {
            pushAsset("\(normCwd)/\(normPrimary)")
        }

        // 3. If absolute path inside `cwd`, also try cwd-relative path (some desktop builds expect cwd-relative)
        if let relToCwd = stripDirectoryPrefix(normPrimary, directory: normCwd) {
            pushAsset(relToCwd)
        }

        // 4. Compute `(rootId, rootRelativePath)` fallbacks for `roots/:id/content` (in case `/asset` returns 415/404)
        var rootFallbacks: [(rootId: String, path: String)] = []
        func pushRoot(_ rootId: String, _ path: String) {
            let clean = path.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
            guard !rootId.isEmpty, !clean.isEmpty else { return }
            if !rootFallbacks.contains(where: { $0.rootId == rootId && $0.path == clean }) {
                rootFallbacks.append((rootId, clean))
            }
        }

        // Priority A: Exact root whose `root.path` is a prefix of `normPrimary` (or `normCwd`)
        for root in roots {
            let normRootPath = stripTrailingSlashes((root.path ?? "").replacingOccurrences(of: "\\", with: "/"))
            guard !normRootPath.isEmpty else { continue }
            if let rel = stripDirectoryPrefix(normPrimary, directory: normRootPath) {
                pushRoot(root.id, rel)
            } else if !normPrimary.hasPrefix("/") && !isWindowsAbsolute(normPrimary) {
                let relTrim = normPrimary.hasPrefix("./") ? String(normPrimary.dropFirst(2)) : normPrimary
                if let cwdSub = stripDirectoryPrefix(normCwd, directory: normRootPath) {
                    pushRoot(root.id, cwdSub.isEmpty ? relTrim : "\(cwdSub)/\(relTrim)")
                } else if normCwd == normRootPath {
                    pushRoot(root.id, relTrim)
                }
            }
        }

        // Priority B: Session's declared `rootId` (or first root) with relative path variants
        let preferredRootIds = [matchedSession?.rootId, roots.first?.id].compactMap { $0 }.filter { !$0.isEmpty }
        let fileNameOnly = (normPrimary as NSString).lastPathComponent
        for rid in preferredRootIds {
            if let relToCwd = stripDirectoryPrefix(normPrimary, directory: normCwd) {
                pushRoot(rid, relToCwd)
            }
            if !normPrimary.hasPrefix("/") && !isWindowsAbsolute(normPrimary) {
                let relTrim = normPrimary.hasPrefix("./") ? String(normPrimary.dropFirst(2)) : normPrimary
                pushRoot(rid, relTrim)
            }
            if !fileNameOnly.isEmpty && fileNameOnly != normPrimary {
                pushRoot(rid, fileNameOnly)
            }
        }

        return ResolvedTarget(
            sessionId: sid,
            primaryPath: primary,
            assetPathCandidates: assetCandidates,
            rootFallbacks: rootFallbacks
        )
    }

    private static func stripTrailingSlashes(_ path: String) -> String {
        var s = path
        while s.count > 1 && s.hasSuffix("/") { s.removeLast() }
        return s
    }

    private static func isWindowsAbsolute(_ path: String) -> Bool {
        let chars = Array(path)
        return chars.count >= 2 && chars[0].isLetter && chars[1] == ":"
    }

    private static func stripDirectoryPrefix(_ path: String, directory: String) -> String? {
        guard !directory.isEmpty else { return nil }
        if path == directory { return "" }
        let prefix = directory.hasSuffix("/") ? directory : "\(directory)/"
        if path.hasPrefix(prefix) {
            return String(path.dropFirst(prefix.count))
        }
        return nil
    }
}
