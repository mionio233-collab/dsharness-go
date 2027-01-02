import Foundation

public struct ToolCallPayload: Identifiable, Codable, Sendable, Equatable {
    public let id: String
    public let name: String
    public let arguments: String

    public init(id: String, name: String, arguments: String) {
        self.id = id
        self.name = name
        self.arguments = arguments
    }
}

public enum AgentWireMessage: Sendable, Equatable {
    case user(content: String)
    case assistant(content: String, reasoning: String?, toolCalls: [ToolCallPayload])
    case toolResult(toolCallId: String, name: String, content: String)
}

public struct StreamDelta: Sendable, Equatable {
    public let contentDelta: String
    public let reasoningDelta: String
    public let promptTokens: Int?
    public let completionTokens: Int?
    public let cachedTokens: Int?
    public let totalTokens: Int?
    public let toolCalls: [ToolCallPayload]
    public let isDone: Bool

    public init(
        contentDelta: String = "",
        reasoningDelta: String = "",
        promptTokens: Int? = nil,
        completionTokens: Int? = nil,
        cachedTokens: Int? = nil,
        totalTokens: Int? = nil,
        toolCalls: [ToolCallPayload] = [],
        isDone: Bool = false
    ) {
        self.contentDelta = contentDelta
        self.reasoningDelta = reasoningDelta
        self.promptTokens = promptTokens
        self.completionTokens = completionTokens
        self.cachedTokens = cachedTokens
        self.totalTokens = totalTokens
        self.toolCalls = toolCalls
        self.isDone = isDone
    }
}

public struct DiscoveredModelCatalog: Sendable, Equatable {
    public let modelIds: [String]
    public let contextWindows: [String: Int]

    public init(modelIds: [String], contextWindows: [String: Int] = [:]) {
        self.modelIds = modelIds
        self.contextWindows = contextWindows
    }
}

/// Parses `<think>...</think>` blocks embedded inside regular assistant content streams
/// as well as native `reasoning_content` fields (DeepSeek R1 / V4.1 / QwQ / OpenAI o-series).
public struct ThinkTagStreamSplitter: Sendable {
    private var inThink = false
    private var pending = ""

    public init() {}

    public mutating func ingest(_ chunk: String) -> (content: String, reasoning: String) {
        guard !chunk.isEmpty else { return ("", "") }
        pending += chunk
        var outContent = ""
        var outReasoning = ""

        while !pending.isEmpty {
            if !inThink {
                if let range = pending.range(of: "<think>") {
                    outContent += pending[..<range.lowerBound]
                    pending = String(pending[range.upperBound...])
                    inThink = true
                } else {
                    let keep = trailingPartialMatch(pending, tag: "<think>")
                    let emitEnd = pending.index(pending.endIndex, offsetBy: -keep)
                    outContent += pending[..<emitEnd]
                    pending = String(pending[emitEnd...])
                    break
                }
            } else {
                if let range = pending.range(of: "</think>") {
                    outReasoning += pending[..<range.lowerBound]
                    pending = String(pending[range.upperBound...])
                    inThink = false
                } else {
                    let keep = trailingPartialMatch(pending, tag: "</think>")
                    let emitEnd = pending.index(pending.endIndex, offsetBy: -keep)
                    outReasoning += pending[..<emitEnd]
                    pending = String(pending[emitEnd...])
                    break
                }
            }
        }
        return (outContent, outReasoning)
    }

    public mutating func flush() -> (content: String, reasoning: String) {
        let rest = pending
        pending = ""
        return inThink ? ("", rest) : (rest, "")
    }

    private func trailingPartialMatch(_ text: String, tag: String) -> Int {
        let maxLen = min(text.count, tag.count - 1)
        guard maxLen > 0 else { return 0 }
        for len in stride(from: maxLen, through: 1, by: -1) {
            if text.hasSuffix(String(tag.prefix(len))) {
                return len
            }
        }
        return 0
    }
}

public enum OpenAIStreamParser {
    /// Parses a single `data: ...` SSE line from OpenAI-compatible chat completions.
    public static func parseOpenAILine(_ rawLine: String) -> StreamDelta? {
        let line = rawLine.trimmingCharacters(in: .whitespacesAndNewlines)
        guard line.hasPrefix("data:") else { return nil }
        let payload = line.dropFirst(5).trimmingCharacters(in: .whitespaces)
        if payload == "[DONE]" { return StreamDelta(isDone: true) }
        guard let data = payload.data(using: .utf8),
              let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else {
            return nil
        }
        var promptTokens: Int?
        var completionTokens: Int?
        var cachedTokens: Int?
        var totalTokens: Int?
        if let usage = json["usage"] as? [String: Any] {
            promptTokens = usage["prompt_tokens"] as? Int
            completionTokens = usage["completion_tokens"] as? Int
            totalTokens = usage["total_tokens"] as? Int
            if let details = usage["prompt_tokens_details"] as? [String: Any],
               let cached = details["cached_tokens"] as? Int {
                cachedTokens = cached
            } else if let cacheHit = usage["prompt_cache_hit_tokens"] as? Int {
                cachedTokens = cacheHit
            }
            if totalTokens == nil, let p = promptTokens, let c = completionTokens {
                totalTokens = p + c
            }
        }
        var content = ""
        var reasoning = ""
        if let choices = json["choices"] as? [[String: Any]], let first = choices.first,
           let delta = first["delta"] as? [String: Any] {
            if let c = delta["content"] as? String { content = c }
            if let r = delta["reasoning_content"] as? String {
                reasoning = r
            } else if let r = delta["reasoning"] as? String {
                reasoning = r
            }
        }
        if content.isEmpty && reasoning.isEmpty && totalTokens == nil && promptTokens == nil && completionTokens == nil {
            return nil
        }
        return StreamDelta(
            contentDelta: content,
            reasoningDelta: reasoning,
            promptTokens: promptTokens,
            completionTokens: completionTokens,
            cachedTokens: cachedTokens,
            totalTokens: totalTokens
        )
    }

    /// Parses a single `data: ...` SSE line from Anthropic Messages API.
    public static func parseAnthropicLine(_ rawLine: String) -> StreamDelta? {
        let line = rawLine.trimmingCharacters(in: .whitespacesAndNewlines)
        guard line.hasPrefix("data:") else { return nil }
        let payload = line.dropFirst(5).trimmingCharacters(in: .whitespaces)
        guard let data = payload.data(using: .utf8),
              let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let type = json["type"] as? String else {
            return nil
        }
        if type == "message_stop" { return StreamDelta(isDone: true) }
        if type == "message_start",
           let msg = json["message"] as? [String: Any],
           let usage = msg["usage"] as? [String: Any] {
            let inp = usage["input_tokens"] as? Int
            let cached = usage["cache_read_input_tokens"] as? Int
            return StreamDelta(promptTokens: inp, cachedTokens: cached, totalTokens: inp)
        }
        if type == "message_delta", let usage = json["usage"] as? [String: Any] {
            let out = usage["output_tokens"] as? Int
            return StreamDelta(completionTokens: out)
        }
        if type == "content_block_delta", let delta = json["delta"] as? [String: Any] {
            if let text = delta["text"] as? String {
                return StreamDelta(contentDelta: text)
            }
            if let thinking = delta["thinking"] as? String {
                return StreamDelta(reasoningDelta: thinking)
            }
        }
        return nil
    }

    public static func normalizeApiRoot(_ baseURL: String) -> String {
        var root = baseURL.trimmingCharacters(in: .whitespacesAndNewlines)
        while root.hasSuffix("/") { root.removeLast() }
        for suffix in ["/chat/completions", "/messages", "/models"] {
            if root.hasSuffix(suffix) {
                root = String(root.dropLast(suffix.count))
            }
        }
        while root.hasSuffix("/") { root.removeLast() }
        if let url = URL(string: root), let host = url.host, !host.isEmpty {
            let path = url.path.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
            if path.isEmpty {
                root += "/v1"
            }
        }
        return root
    }

    public static func parseModelCatalog(data: Data) -> [String] {
        parseModelCatalogWithContext(data: data).modelIds
    }

    public static func parseModelCatalogWithContext(data: Data) -> DiscoveredModelCatalog {
        guard let root = try? JSONSerialization.jsonObject(with: data) else {
            return DiscoveredModelCatalog(modelIds: [])
        }
        let items: [Any]
        if let arr = root as? [Any] {
            items = arr
        } else if let obj = root as? [String: Any] {
            items = (obj["data"] as? [Any]) ?? (obj["models"] as? [Any]) ?? []
        } else {
            return DiscoveredModelCatalog(modelIds: [])
        }
        var seen = Set<String>()
        var result: [String] = []
        var ctxMap: [String: Int] = [:]
        for item in items {
            let id: String?
            if let s = item as? String {
                id = s
            } else if let obj = item as? [String: Any] {
                id = (obj["id"] as? String) ?? (obj["model_name"] as? String) ?? (obj["model"] as? String) ?? (obj["name"] as? String)
                if let resolvedId = id {
                    let ctx = (obj["context_length"] as? Int)
                        ?? (obj["max_context_length"] as? Int)
                        ?? (obj["context_window"] as? Int)
                        ?? (obj["max_input_tokens"] as? Int)
                        ?? (obj["input_token_limit"] as? Int)
                    if let ctx, ctx > 0 {
                        ctxMap[resolvedId] = ctx
                    }
                }
            } else {
                id = nil
            }
            if let id, !id.isEmpty, seen.insert(id).inserted {
                result.append(id)
            }
        }
        return DiscoveredModelCatalog(modelIds: result.sorted(), contextWindows: ctxMap)
    }
}

public enum ChatClientError: Error, LocalizedError {
    case missingApiKey(providerName: String)
    case missingModel(providerName: String)
    case invalidEndpoint
    case httpStatus(Int, String)
    case outputLimit
    case contentFiltered
    case incompleteStream
    case streamError(String)

    public var errorDescription: String? {
        switch self {
        case let .missingApiKey(name):
            return "当前供应商「\(name)」尚未配置 API Key，请前往「设置 → 模型 → \(name)」填写并保存 API Key。"
        case let .missingModel(name):
            return "当前供应商「\(name)」尚未选择可用模型，请前往「设置 → 模型 → \(name)」自动拉取或手动添加模型。"
        case .invalidEndpoint: return "API 地址格式无效，请检查 Base URL。"
        case .contentFiltered: return "服务商因内容过滤停止了回复"
        case .outputLimit: return "回复已达到输出上限，可要求继续"
        case .incompleteStream: return "回复中途断开，已保留收到的内容"
        case let .streamError(message): return String(message.prefix(180))
        case let .httpStatus(code, body): return "API 请求失败（HTTP \(code)）：\(body.prefix(180))"
        }
    }
}

public actor OpenAIChatClient {
    private let session: URLSession

    public static func makeResilientStreamingSession() -> URLSession {
        let cfg = URLSessionConfiguration.default
        cfg.waitsForConnectivity = true
        cfg.timeoutIntervalForRequest = 300
        cfg.timeoutIntervalForResource = 900
        cfg.allowsCellularAccess = true
        cfg.allowsExpensiveNetworkAccess = true
        cfg.allowsConstrainedNetworkAccess = true
        #if os(iOS)
        cfg.multipathServiceType = .handover
        #endif
        return URLSession(configuration: cfg)
    }

    private static func isRequestValidationError(_ message: String) -> Bool {
        ["invalid schema for function", "additionalproperties", "parameters", "context_length_exceeded", "invalid model",
         "invalid_model", "invalid_api_key"].contains(where: message.contains)
    }

    private static func mentionsOptionalField(_ message: String) -> Bool {
        ["temperature", "enable_thinking", "reasoning_effort", "max_tokens"].contains(where: message.contains)
    }

    public static func isToolUnsupportedError(_ error: Error) -> Bool {
        let body: String
        switch error {
        case let ChatClientError.httpStatus(status, text) where status == 400 || status == 422: body = text
        case let ChatClientError.streamError(text): body = text
        default: return false
        }
        let message = body.lowercased()
        guard !mentionsOptionalField(message), !isRequestValidationError(message) else { return false }
        let tool = #"(?:\b(?:tools?|tool_choice|function_call|function calling)\b|工具|函数调用)"#
        let rejection = #"(?:not support(?:ed)?|unsupported|doesn[’']t support|not available|not allowed|unknown|unrecognized|不支持)"#
        let separator = #"[\s:"'`]*"#
        let before = rejection + "(?: field| parameter| argument)?" + separator + tool
        let after = tool + separator + "(?:(?:is|are) )?" + rejection
        return message.range(of: before + "|" + after, options: .regularExpression) != nil
    }

    /// Returns true for transient socket resets / background-transition drops (e.g. -1005 connection lost,
    /// -1001 timeout, -1009 brief offline handoff, POSIX ECONNABORTED/ECONNRESET) that can be safely retried.
    public static func isTransientNetworkDrop(_ error: Error) -> Bool {
        if error is CancellationError { return false }
        let ns = error as NSError
        if ns.domain == NSURLErrorDomain {
            switch ns.code {
            case NSURLErrorNetworkConnectionLost,      // -1005 ("网络连接已中断")
                 NSURLErrorTimedOut,                   // -1001
                 NSURLErrorNotConnectedToInternet,     // -1009
                 NSURLErrorCannotConnectToHost,        // -1004
                 NSURLErrorCannotFindHost,             // -1003
                 NSURLErrorDNSLookupFailed,            // -1006
                 NSURLErrorInternationalRoamingOff,    // -1018
                 NSURLErrorCallIsActive,               // -1019
                 NSURLErrorDataNotAllowed:             // -1020
                return true
            default:
                return false
            }
        }
        if ns.domain == NSPOSIXErrorDomain && (ns.code == 53 || ns.code == 54 || ns.code == 60) {
            return true
        }
        return false
    }

    public init(session: URLSession = OpenAIChatClient.makeResilientStreamingSession()) {
        self.session = session
    }

    public func discoverModels(baseURL: String, apiKey: String, protocolKind: ApiProtocolKind = .openAICompatible) async throws -> [String] {
        try await discoverModelsWithContext(baseURL: baseURL, apiKey: apiKey, protocolKind: protocolKind).modelIds
    }

    public func discoverModelsWithContext(baseURL: String, apiKey: String, protocolKind: ApiProtocolKind = .openAICompatible) async throws -> DiscoveredModelCatalog {
        let root = OpenAIStreamParser.normalizeApiRoot(baseURL)
        guard let url = URL(string: root + "/models") else { throw ChatClientError.invalidEndpoint }
        var req = URLRequest(url: url)
        req.httpMethod = "GET"
        req.timeoutInterval = 20
        let trimmedKey = apiKey.trimmingCharacters(in: .whitespacesAndNewlines)
        if protocolKind == .anthropic {
            req.setValue(trimmedKey, forHTTPHeaderField: "x-api-key")
            req.setValue("2023-06-01", forHTTPHeaderField: "anthropic-version")
        } else {
            req.setValue("Bearer \(trimmedKey)", forHTTPHeaderField: "Authorization")
        }
        let (data, response) = try await session.data(for: req)
        guard let http = response as? HTTPURLResponse else { throw URLError(.badServerResponse) }
        guard (200..<300).contains(http.statusCode) else {
            throw ChatClientError.httpStatus(http.statusCode, String(data: data, encoding: .utf8) ?? "")
        }
        return OpenAIStreamParser.parseModelCatalogWithContext(data: data)
    }

    public func streamCompletion(
        provider: ApiProviderProfile,
        apiKey: String,
        messages: [ChatMessage],
        extraToolTurns: [AgentWireMessage] = [],
        toolsJSONData: Data? = nil,
        systemPrompt: String?,
        effort: ReasoningEffort,
        fastBoost: Bool,
        maxTokensOverride: Int? = nil,
        requireExplicitEnd: Bool = false,
        retryWithoutOptionalFields: Bool = true,
        liveVoiceMode: Bool = false
    ) -> AsyncThrowingStream<StreamDelta, Error> {
        let trimmedKey = apiKey.trimmingCharacters(in: .whitespacesAndNewlines)
        let toolsData = toolsJSONData
        return AsyncThrowingStream { continuation in
            let task = Task {
                do {
                    guard !trimmedKey.isEmpty else {
                        let host = URL(string: provider.baseURL)?.host ?? provider.baseURL
                        throw ChatClientError.missingApiKey(providerName: "\(provider.name) (\(host))")
                    }
                    guard !provider.selectedModel.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else {
                        throw ChatClientError.missingModel(providerName: provider.name)
                    }
                    let root = OpenAIStreamParser.normalizeApiRoot(provider.baseURL)
                    let endpointPath = provider.protocolKind == .anthropic ? "/messages" : "/chat/completions"
                    guard let url = URL(string: root + endpointPath) else { throw ChatClientError.invalidEndpoint }

                    let cleanMessages = messages.filter { msg in
                        if msg.role == .assistant {
                            let c = msg.content.trimmingCharacters(in: .whitespacesAndNewlines)
                            if c.isEmpty || c.hasPrefix("⚠️ ") { return false }
                        }
                        return true
                    }

                    let resolvedTools: [[String: Any]]? = toolsData.flatMap {
                        try? JSONSerialization.jsonObject(with: $0) as? [[String: Any]]
                    }

                    func enrichUserText(_ msg: ChatMessage) -> String {
                        var parts: [String] = []
                        if !msg.attachedFormulas.isEmpty {
                            let formulaBlocks = msg.attachedFormulas.map { "$$\n\($0.latex)\n$$" }.joined(separator: "\n\n")
                            parts.append(formulaBlocks)
                        }
                        let trimmedBody = msg.content.trimmingCharacters(in: .whitespacesAndNewlines)
                        if !trimmedBody.isEmpty {
                            parts.append(msg.content)
                        }
                        var text = parts.joined(separator: "\n\n")
                        for att in msg.attachments where !att.isImage {
                            if let docText = try? String(contentsOfFile: att.resolvedLocalPath, encoding: .utf8) {
                                text += "\n\n[附加文件: \(att.name)]\n\(String(docText.prefix(8000)))"
                            }
                        }
                        return text
                    }

                    func buildRequest(includeOptionalFields: Bool) throws -> URLRequest {
                        var request = URLRequest(url: url)
                        request.httpMethod = "POST"
                        request.timeoutInterval = 300
                        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
                        request.setValue("text/event-stream", forHTTPHeaderField: "Accept")

                        if provider.protocolKind == .anthropic {
                            request.setValue(trimmedKey, forHTTPHeaderField: "x-api-key")
                            request.setValue("2023-06-01", forHTTPHeaderField: "anthropic-version")

                            var anthropicMsgs: [[String: Any]] = []
                            for msg in cleanMessages where msg.role != .system {
                                if msg.role == .user {
                                    let enriched = enrichUserText(msg)
                                    let images = msg.attachments.filter(\.isImage)
                                    if images.isEmpty {
                                        anthropicMsgs.append(["role": "user", "content": enriched])
                                    } else {
                                        var blocks: [[String: Any]] = [["type": "text", "text": enriched]]
                                        for att in images {
                                            if let data = try? Data(contentsOf: att.resolvedLocalURL) {
                                                blocks.append([
                                                    "type": "image",
                                                    "source": [
                                                        "type": "base64",
                                                        "media_type": att.mimeType,
                                                        "data": data.base64EncodedString()
                                                    ]
                                                ])
                                            }
                                        }
                                        anthropicMsgs.append(["role": "user", "content": blocks])
                                    }
                                } else {
                                    anthropicMsgs.append(["role": "assistant", "content": msg.content])
                                }
                            }
                            for turn in extraToolTurns {
                                switch turn {
                                case let .user(content):
                                    anthropicMsgs.append(["role": "user", "content": content])
                                case let .assistant(content, _, calls):
                                    var blocks: [[String: Any]] = []
                                    if !content.isEmpty {
                                        blocks.append(["type": "text", "text": content])
                                    }
                                    for c in calls {
                                        let inputObj = (try? JSONSerialization.jsonObject(with: Data(c.arguments.utf8))) ?? [String: Any]()
                                        blocks.append(["type": "tool_use", "id": c.id, "name": c.name, "input": inputObj])
                                    }
                                    anthropicMsgs.append(["role": "assistant", "content": blocks])
                                case let .toolResult(callId, _, content):
                                    let result = ["type": "tool_result", "tool_use_id": callId, "content": content]
                                    if var blocks = anthropicMsgs.last?["content"] as? [[String: String]],
                                       blocks.last?["type"] == "tool_result" {
                                        blocks.append(result)
                                        anthropicMsgs[anthropicMsgs.count - 1]["content"] = blocks
                                    } else {
                                        anthropicMsgs.append(["role": "user", "content": [result]])
                                    }
                                }
                            }

                            var payload: [String: Any] = [
                                "model": provider.selectedModel,
                                "max_tokens": maxTokensOverride ?? (fastBoost ? 4096 : 8192),
                                "stream": true,
                                "messages": anthropicMsgs
                            ]
                            if let systemPrompt, !systemPrompt.isEmpty {
                                payload["system"] = systemPrompt
                            }
                            if includeOptionalFields && effort != .off {
                                let budget: Int = switch effort {
                                case .low: 1024
                                case .medium: 2048
                                case .high: 4096
                                case .xhigh: 6144
                                case .off: 0
                                }
                                let lower = provider.selectedModel.lowercased()
                                if lower.contains("claude-3-7") || lower.contains("claude-sonnet-4") || lower.contains("claude-opus-4") || lower.contains("claude-haiku-4") || lower.contains("5-5") {
                                    payload["max_tokens"] = max(payload["max_tokens"] as? Int ?? 0, budget + 2048)
                                    payload["thinking"] = ["type": "enabled", "budget_tokens": budget]
                                }
                            }
                            if let resolvedTools, !resolvedTools.isEmpty {
                                let converted: [[String: Any]] = resolvedTools.compactMap { entry in
                                    guard let fn = entry["function"] as? [String: Any],
                                          let name = fn["name"] as? String else { return nil }
                                    return [
                                        "name": name,
                                        "description": (fn["description"] as? String) ?? "",
                                        "input_schema": fn["parameters"] ?? ["type": "object", "properties": [String: Any]()]
                                    ]
                                }
                                if !converted.isEmpty { payload["tools"] = converted }
                            }
                            request.httpBody = try JSONSerialization.data(withJSONObject: payload)
                        } else {
                            request.setValue("Bearer \(trimmedKey)", forHTTPHeaderField: "Authorization")
                            var apiMessages: [[String: Any]] = []
                            if let systemPrompt, !systemPrompt.isEmpty {
                                apiMessages.append(["role": "system", "content": systemPrompt])
                            }
                            for msg in cleanMessages {
                                if msg.role == .user {
                                    let enriched = enrichUserText(msg)
                                    let imageAttachments = msg.attachments.filter(\.isImage)
                                    if !imageAttachments.isEmpty {
                                        var parts: [[String: Any]] = [["type": "text", "text": enriched]]
                                        for att in imageAttachments {
                                            if let data = try? Data(contentsOf: att.resolvedLocalURL) {
                                                let b64 = data.base64EncodedString()
                                                parts.append([
                                                    "type": "image_url",
                                                    "image_url": ["url": "data:\(att.mimeType);base64,\(b64)"]
                                                ])
                                            }
                                        }
                                        apiMessages.append(["role": "user", "content": parts])
                                    } else {
                                        apiMessages.append(["role": "user", "content": enriched])
                                    }
                                } else {
                                    apiMessages.append(["role": msg.role.rawValue, "content": msg.content])
                                }
                            }
                            for turn in extraToolTurns {
                                switch turn {
                                case let .user(content):
                                    apiMessages.append(["role": "user", "content": content])
                                case let .assistant(content, reasoning, calls):
                                    var m: [String: Any] = ["role": "assistant", "content": content]
                                    if let reasoning, !reasoning.isEmpty {
                                        m["reasoning_content"] = reasoning
                                    }
                                    if !calls.isEmpty {
                                        m["tool_calls"] = calls.map { c -> [String: Any] in
                                            [
                                                "id": c.id,
                                                "type": "function",
                                                "function": ["name": c.name, "arguments": c.arguments]
                                            ]
                                        }
                                    }
                                    apiMessages.append(m)
                                case let .toolResult(callId, name, content):
                                    apiMessages.append([
                                        "role": "tool",
                                        "tool_call_id": callId,
                                        "name": name,
                                        "content": content
                                    ])
                                }
                            }

                            var payload: [String: Any] = [
                                "model": provider.selectedModel,
                                "stream": true,
                                "messages": apiMessages,
                            ]
                            if let resolvedTools, !resolvedTools.isEmpty {
                                payload["tools"] = resolvedTools
                                payload["tool_choice"] = "auto"
                            }
                            if includeOptionalFields {
                                if !fastBoost {
                                    payload["stream_options"] = ["include_usage": true]
                                }
                                if let maxTokensOverride, maxTokensOverride > 0 {
                                    payload["max_tokens"] = maxTokensOverride
                                }
                                let modelLower = provider.selectedModel.lowercased()
                                let isDeepSeekOfficial = provider.baseURL.lowercased().contains("api.deepseek.com")
                                let supportsThinkingToggle = isDeepSeekOfficial
                                    || modelLower.contains("deepseek")
                                    || modelLower.contains("v4")
                                    || modelLower.contains("glm-4.5")
                                    || modelLower.contains("glm-5")
                                    || modelLower.contains("doubao")
                                    || modelLower.contains("seed")
                                if effort == .off {
                                    if supportsThinkingToggle {
                                        payload["thinking"] = ["type": "disabled"]
                                    }
                                    if modelLower.contains("qwen") {
                                        payload["enable_thinking"] = false
                                    }
                                    if modelLower.contains("gemini-2.5")
                                        || modelLower.contains("gemini-3")
                                        || modelLower.contains("v4.1")
                                        || modelLower.contains("glm-5")
                                        || modelLower.contains("gpt-5") {
                                        payload["reasoning_effort"] = "none"
                                    }
                                } else {
                                    if isDeepSeekOfficial && (modelLower.contains("reasoner") || modelLower.contains("v4") || modelLower.contains("r1")) {
                                        payload["thinking"] = ["type": "enabled"]
                                    }
                                    if modelLower.contains("o1") || modelLower.contains("o3") || modelLower.contains("o4") || modelLower.contains("gpt-5") || modelLower.contains("reasoner") || modelLower.contains("v4.1") || modelLower.contains("glm-5") {
                                        payload["reasoning_effort"] = effort == .xhigh ? "high" : effort.rawValue
                                    }
                                }
                                if fastBoost {
                                    payload["temperature"] = 0.35
                                }
                            } else if let maxTokensOverride, maxTokensOverride > 0 {
                                // Preserve compact max_tokens even on proxy compatibility fallback so Live Voice stays snappy.
                                payload["max_tokens"] = maxTokensOverride
                            }
                            request.httpBody = try JSONSerialization.data(withJSONObject: payload)
                        }
                        return request
                    }

                    var (bytes, response) = try await session.bytes(for: try buildRequest(includeOptionalFields: true))
                    guard var http = response as? HTTPURLResponse else {
                        throw URLError(.badServerResponse)
                    }
                    func errorBody(_ bytes: URLSession.AsyncBytes) async throws -> String {
                        var text = ""
                        for try await line in bytes.lines {
                            text += line
                            if text.count > 400 { break }
                        }
                        return text
                    }
                    if retryWithoutOptionalFields && (http.statusCode == 400 || http.statusCode == 422) {
                        if liveVoiceMode {
                            // 工具兼容由外层按轮次处理，参数校验失败也不重复发送相同请求。
                            let body = try await errorBody(bytes)
                            let error = ChatClientError.httpStatus(http.statusCode, body)
                            let message = body.lowercased()
                            if !Self.mentionsOptionalField(message) && (Self.isRequestValidationError(message) || Self.isToolUnsupportedError(error)) {
                                throw error
                            }
                        }
                        (bytes, response) = try await session.bytes(for: try buildRequest(includeOptionalFields: false))
                        guard let retryHTTP = response as? HTTPURLResponse else { throw URLError(.badServerResponse) }
                        http = retryHTTP
                    }
                    guard (200..<300).contains(http.statusCode) else {
                        throw ChatClientError.httpStatus(http.statusCode, try await errorBody(bytes))
                    }

                    var splitter = ThinkTagStreamSplitter()
                    var receivedSSE = false
                    var bufferedLines: [String] = []
                    var receivedEnd = false
                    var failure: ChatClientError?

                    // 结束原因可能和最后一段正文同帧。先保存状态，交付正文后再报告错误。
                    func readFinishReason(_ obj: [String: Any]) {
                        if let error = obj["error"] as? [String: Any] {
                            let detail = error["message"] ?? error["code"] ?? error["type"]
                            failure = detail.map { .streamError(String(describing: $0)) } ?? .incompleteStream
                            return
                        }
                        if let message = obj["error"] as? String, !message.isEmpty {
                            failure = .streamError(message)
                            return
                        }
                        let reason = (obj["choices"] as? [[String: Any]])?.first?["finish_reason"] as? String
                            ?? (obj["delta"] as? [String: Any])?["stop_reason"] as? String
                            ?? obj["stop_reason"] as? String
                        guard let reason, !reason.isEmpty else { return }
                        receivedEnd = true
                        if reason == "length" || reason == "max_tokens" { failure = .outputLimit }
                        if reason == "content_filter" { failure = .contentFiltered }
                    }

                    // OpenAI streaming tool_calls accumulator keyed by index
                    var openAIToolAccum: [Int: (id: String, name: String, args: String)] = [:]
                    // Anthropic streaming tool_use accumulator keyed by block index
                    var anthropicToolAccum: [Int: (id: String, name: String, args: String)] = [:]
                    var accumPromptTokens: Int?
                    var accumCompletionTokens: Int?
                    var accumCachedTokens: Int?

                    func collectAccumulatedTools() -> [ToolCallPayload] {
                        let oai = openAIToolAccum.keys.sorted().compactMap { idx -> ToolCallPayload? in
                            guard let item = openAIToolAccum[idx], !item.name.isEmpty else { return nil }
                            return ToolCallPayload(
                                id: item.id.isEmpty ? "call_\(idx)_\(UUID().uuidString.prefix(6))" : item.id,
                                name: item.name,
                                arguments: item.args.isEmpty ? "{}" : item.args
                            )
                        }
                        let ant = anthropicToolAccum.keys.sorted().compactMap { idx -> ToolCallPayload? in
                            guard let item = anthropicToolAccum[idx], !item.name.isEmpty else { return nil }
                            return ToolCallPayload(
                                id: item.id.isEmpty ? "toolu_\(idx)_\(UUID().uuidString.prefix(6))" : item.id,
                                name: item.name,
                                arguments: item.args.isEmpty ? "{}" : item.args
                            )
                        }
                        return oai + ant
                    }

                    for try await line in bytes.lines {
                        if Task.isCancelled { break }
                        let trimmedLine = line.trimmingCharacters(in: .whitespacesAndNewlines)
                        if trimmedLine.isEmpty { continue }
                        if !trimmedLine.hasPrefix("data:") && !receivedSSE {
                            if trimmedLine.hasPrefix("event:") {
                                receivedSSE = true
                                continue
                            }
                            bufferedLines.append(trimmedLine)
                            continue
                        }
                        if !trimmedLine.hasPrefix("data:") { continue }
                        receivedSSE = true

                        let payloadStr = trimmedLine.dropFirst(5).trimmingCharacters(in: .whitespaces)
                        if payloadStr == "[DONE]" {
                            receivedEnd = true
                            break
                        }

                        // Accumulate streaming tool_calls / tool_use blocks
                        if let rawData = payloadStr.data(using: .utf8),
                           let rawObj = try? JSONSerialization.jsonObject(with: rawData) as? [String: Any] {
                            readFinishReason(rawObj)
                            if provider.protocolKind == .openAICompatible,
                               let choices = rawObj["choices"] as? [[String: Any]],
                               let delta = choices.first?["delta"] as? [String: Any],
                               let tcList = delta["tool_calls"] as? [[String: Any]] {
                                for tc in tcList {
                                    let idx = (tc["index"] as? Int) ?? 0
                                    var cur = openAIToolAccum[idx] ?? (id: "", name: "", args: "")
                                    if let id = tc["id"] as? String, !id.isEmpty { cur.id = id }
                                    if let fn = tc["function"] as? [String: Any] {
                                        if let n = fn["name"] as? String, !n.isEmpty { cur.name += n }
                                        if let a = fn["arguments"] as? String { cur.args += a }
                                    }
                                    openAIToolAccum[idx] = cur
                                }
                            } else if provider.protocolKind == .anthropic {
                                let evType = rawObj["type"] as? String ?? ""
                                if evType == "content_block_start",
                                   let idx = rawObj["index"] as? Int,
                                   let block = rawObj["content_block"] as? [String: Any],
                                   (block["type"] as? String) == "tool_use" {
                                    let id = block["id"] as? String ?? ""
                                    let name = block["name"] as? String ?? ""
                                    anthropicToolAccum[idx] = (id: id, name: name, args: "")
                                } else if evType == "content_block_delta",
                                          let idx = rawObj["index"] as? Int,
                                          let delta = rawObj["delta"] as? [String: Any],
                                          (delta["type"] as? String) == "input_json_delta",
                                          let partial = delta["partial_json"] as? String,
                                          var cur = anthropicToolAccum[idx] {
                                    cur.args += partial
                                    anthropicToolAccum[idx] = cur
                                }
                            }
                        }

                        let parsed = provider.protocolKind == .anthropic
                            ? OpenAIStreamParser.parseAnthropicLine(trimmedLine)
                            : OpenAIStreamParser.parseOpenAILine(trimmedLine)
                        guard let parsed else {
                            if failure != nil { break }
                            continue
                        }
                        if let p = parsed.promptTokens { accumPromptTokens = p }
                        if let c = parsed.completionTokens { accumCompletionTokens = c }
                        if let k = parsed.cachedTokens { accumCachedTokens = k }

                        if parsed.isDone {
                            receivedEnd = true
                            break
                        }

                        let split = splitter.ingest(parsed.contentDelta)
                        let combinedReasoning = parsed.reasoningDelta + split.reasoning
                        if !split.content.isEmpty || !combinedReasoning.isEmpty || parsed.totalTokens != nil || parsed.promptTokens != nil || parsed.completionTokens != nil {
                            let resolvedTotal = parsed.totalTokens ?? {
                                let sum = (accumPromptTokens ?? 0) + (accumCompletionTokens ?? 0)
                                return sum > 0 ? sum : nil
                            }()
                            continuation.yield(StreamDelta(
                                contentDelta: split.content,
                                reasoningDelta: combinedReasoning,
                                promptTokens: accumPromptTokens,
                                completionTokens: accumCompletionTokens,
                                cachedTokens: accumCachedTokens,
                                totalTokens: resolvedTotal
                            ))
                        }
                        if failure != nil { break }
                    }

                    if receivedSSE {
                        let tail = splitter.flush()
                        let tools = collectAccumulatedTools()
                        if requireExplicitEnd && !receivedEnd && failure == nil { failure = .incompleteStream }
                        if receivedEnd || !tools.isEmpty || !tail.content.isEmpty || !tail.reasoning.isEmpty {
                            let sum = (accumPromptTokens ?? 0) + (accumCompletionTokens ?? 0)
                            continuation.yield(StreamDelta(
                                contentDelta: tail.content,
                                reasoningDelta: tail.reasoning,
                                promptTokens: accumPromptTokens,
                                completionTokens: accumCompletionTokens,
                                cachedTokens: accumCachedTokens,
                                totalTokens: sum > 0 ? sum : nil,
                                toolCalls: failure == nil ? tools : [],
                                isDone: failure == nil
                            ))
                        }
                    }

                    // Non-SSE JSON fallback
                    if !receivedSSE && !bufferedLines.isEmpty {
                        let rawJSON = bufferedLines.joined(separator: "\n")
                        if let data = rawJSON.data(using: .utf8),
                           let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any] {
                            readFinishReason(obj)
                            var fallbackContent = ""
                            var fallbackReasoning = ""
                            var fallbackTools: [ToolCallPayload] = []
                            if let choices = obj["choices"] as? [[String: Any]],
                               let first = choices.first,
                               let msg = first["message"] as? [String: Any] {
                                fallbackContent = msg["content"] as? String ?? ""
                                fallbackReasoning = (msg["reasoning_content"] as? String) ?? (msg["reasoning"] as? String) ?? ""
                                if let tcArr = msg["tool_calls"] as? [[String: Any]] {
                                    for tc in tcArr {
                                        if let fn = tc["function"] as? [String: Any], let name = fn["name"] as? String {
                                            fallbackTools.append(ToolCallPayload(
                                                id: (tc["id"] as? String) ?? UUID().uuidString,
                                                name: name,
                                                arguments: (fn["arguments"] as? String) ?? "{}"
                                            ))
                                        }
                                    }
                                }
                            } else if let blocks = obj["content"] as? [[String: Any]] {
                                for b in blocks {
                                    if let txt = b["text"] as? String { fallbackContent += txt }
                                    if let th = b["thinking"] as? String { fallbackReasoning += th }
                                    if (b["type"] as? String) == "tool_use", let name = b["name"] as? String {
                                        let argData = (try? JSONSerialization.data(withJSONObject: b["input"] ?? [:])) ?? Data("{}".utf8)
                                        fallbackTools.append(ToolCallPayload(
                                            id: (b["id"] as? String) ?? UUID().uuidString,
                                            name: name,
                                            arguments: String(data: argData, encoding: .utf8) ?? "{}"
                                        ))
                                    }
                                }
                            }
                            if !fallbackContent.isEmpty || !fallbackReasoning.isEmpty || !fallbackTools.isEmpty {
                                let split = splitter.ingest(fallbackContent)
                                let tail = splitter.flush()
                                continuation.yield(StreamDelta(
                                    contentDelta: split.content + tail.content,
                                    reasoningDelta: fallbackReasoning + split.reasoning + tail.reasoning,
                                    toolCalls: failure == nil ? fallbackTools : [],
                                    isDone: failure == nil
                                ))
                            }
                        }
                    }
                    if let failure { throw failure }
                    continuation.finish()
                } catch {
                    continuation.finish(throwing: error)
                }
            }
            continuation.onTermination = { _ in task.cancel() }
        }
    }
}
