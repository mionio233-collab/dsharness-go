import Foundation

public enum ApiProtocolKind: String, Codable, Sendable, CaseIterable, Identifiable {
    case openAICompatible = "openai"
    case anthropic = "anthropic"

    public var id: String { rawValue }
    public var label: String {
        switch self {
        case .openAICompatible: return "OpenAI 兼容"
        case .anthropic: return "Anthropic Messages"
        }
    }
}

public enum ModelVendorBrand: String, Codable, Sendable, CaseIterable {
    case deepseek
    case openai
    case claude
    case anthropic
    case google
    case qwen
    case zhipu
    case kimi
    case minimax
    case meta
    case microsoft
    case huggingface
    case mistral
    case xai
    case generic

    /// Detects brand from `modelId` FIRST so relay/multi-vendor providers (e.g. Claude + DeepSeek + GLM under one endpoint)
    /// always show each model's authentic vendor logo instead of being overridden by the provider's name.
    public static func detect(modelId: String, providerName: String = "") -> ModelVendorBrand {
        if let fromModel = detectSingle(modelId) {
            return fromModel
        }
        if let fromProvider = detectSingle(providerName) {
            return fromProvider
        }
        return .generic
    }

    /// Detects brand solely from a provider's own host/name (host first, matching Android BrandLogo).
    public static func detectProvider(name: String, baseURL: String = "") -> ModelVendorBrand {
        if let host = URL(string: baseURL)?.host, let byHost = detectSingle(host) { return byHost }
        if let byName = detectSingle(name) { return byName }
        if let byURL = detectSingle(baseURL) { return byURL }
        return .generic
    }

    private static func detectSingle(_ raw: String) -> ModelVendorBrand? {
        let lower = raw.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        guard !lower.isEmpty else { return nil }
        if lower.contains("claude") || lower.contains("haiku") || lower.contains("sonnet") || lower.contains("opus") { return .claude }
        if lower.contains("anthropic") { return .anthropic }
        if lower.contains("glm") || lower.contains("zhipu") || lower.contains("chatglm") || lower.contains("bigmodel") { return .zhipu }
        if lower.contains("deepseek") || lower.contains("v4.1") || lower.contains("v3.1") || lower.contains("r1") { return .deepseek }
        if lower.contains("gpt") || lower.contains("openai") || lower.contains("chatgpt") || lower.contains("codex")
            || lower.hasPrefix("o1") || lower.hasPrefix("o3") || lower.hasPrefix("o4")
            || lower.contains("/o1") || lower.contains("/o3") || lower.contains("/o4") { return .openai }
        if lower.contains("gemini") || lower.contains("gemma") || lower.contains("google") { return .google }
        if lower.contains("qwen") || lower.contains("qwq") || lower.contains("tongyi") || lower.contains("dashscope") { return .qwen }
        if lower.contains("kimi") || lower.contains("moonshot") { return .kimi }
        if lower.contains("minimax") || lower.contains("abab") || lower.contains("hailuo") { return .minimax }
        if lower.contains("llama") || lower.contains("meta") { return .meta }
        if lower.contains("phi-") || lower.contains("phi3") || lower.contains("phi4") || lower.contains("microsoft") || lower.contains("azure") { return .microsoft }
        if lower.contains("huggingface") || lower.contains("hf.co") || lower.contains("hf-mirror") { return .huggingface }
        if lower.contains("mistral") || lower.contains("mixtral") || lower.contains("codestral") || lower.contains("pixtral") { return .mistral }
        if lower.contains("grok") || lower.contains("x.ai") || lower.contains("xai") { return .xai }
        return nil
    }

    public var displayName: String {
        switch self {
        case .deepseek: return "DeepSeek"
        case .openai: return "OpenAI"
        case .claude: return "Claude"
        case .anthropic: return "Anthropic"
        case .google: return "Google"
        case .qwen: return "Qwen"
        case .zhipu: return "Zhipu GLM"
        case .kimi: return "Kimi"
        case .minimax: return "MiniMax"
        case .meta: return "Meta"
        case .microsoft: return "Microsoft"
        case .huggingface: return "Hugging Face"
        case .mistral: return "Mistral"
        case .xai: return "xAI"
        case .generic: return "其他"
        }
    }

    public var shortBadge: String {
        switch self {
        case .deepseek: return "DS"
        case .openai: return "OA"
        case .claude: return "Cl"
        case .anthropic: return "A\\"
        case .google: return "G"
        case .qwen: return "Q"
        case .zhipu: return "Z"
        case .kimi: return "K"
        case .minimax: return "M"
        case .meta: return "∞"
        case .microsoft: return "MS"
        case .huggingface: return "HF"
        case .mistral: return "Mi"
        case .xai: return "X"
        case .generic: return "AI"
        }
    }

    public var accentHex: UInt32 {
        switch self {
        case .deepseek: return 0x3B82F6
        case .openai: return 0x10A37F
        case .claude: return 0xD97757
        case .anthropic: return 0xD97757
        case .google: return 0x4285F4
        case .qwen: return 0x6366F1
        case .zhipu: return 0x2563EB
        case .kimi: return 0x0EA5E9
        case .minimax: return 0xEC4899
        case .meta: return 0x0668E1
        case .microsoft: return 0x00A4EF
        case .huggingface: return 0xF59E0B
        case .mistral: return 0xF97316
        case .xai: return 0x111827
        case .generic: return 0x64748B
        }
    }
}

public struct ApiProviderProfile: Identifiable, Codable, Sendable, Equatable, Hashable {
    public let id: String
    public var name: String
    public var baseURL: String
    public var protocolKind: ApiProtocolKind
    public var models: [String]
    public var selectedModel: String
    public var contextWindowLabel: String
    public var modelContextWindows: [String: Int]

    public var isBuiltInDeepSeek: Bool {
        id == Self.defaultDeepSeek.id
    }

    public init(
        id: String = UUID().uuidString,
        name: String,
        baseURL: String,
        protocolKind: ApiProtocolKind = .openAICompatible,
        models: [String],
        selectedModel: String? = nil,
        contextWindowLabel: String = "128K 上下文",
        modelContextWindows: [String: Int] = [:]
    ) {
        self.id = id
        self.name = name
        self.baseURL = baseURL
        self.protocolKind = protocolKind
        self.models = models
        self.selectedModel = selectedModel ?? models.first ?? ""
        self.contextWindowLabel = contextWindowLabel
        self.modelContextWindows = modelContextWindows
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id)
        name = try c.decode(String.self, forKey: .name)
        baseURL = try c.decode(String.self, forKey: .baseURL)
        protocolKind = try c.decodeIfPresent(ApiProtocolKind.self, forKey: .protocolKind) ?? .openAICompatible
        models = try c.decodeIfPresent([String].self, forKey: .models) ?? []
        selectedModel = try c.decodeIfPresent(String.self, forKey: .selectedModel) ?? models.first ?? ""
        contextWindowLabel = try c.decodeIfPresent(String.self, forKey: .contextWindowLabel) ?? "128K 上下文"
        modelContextWindows = try c.decodeIfPresent([String: Int].self, forKey: .modelContextWindows) ?? [:]
    }

    public func resolvedContextWindowTokens(for modelId: String) -> Int? {
        if let explicit = modelContextWindows[modelId], explicit > 0 { return explicit }
        let lower = modelId.lowercased()
        if lower.contains("v4.1") || lower.contains("gemini-2") || lower.contains("gemini-1.5") || lower.contains("qwen4") {
            return 1_000_000
        }
        if lower.contains("gpt-5") { return 400_000 }
        if lower.contains("claude") || lower.contains("o3") || lower.contains("o4") { return 200_000 }
        if lower.contains("deepseek") || lower.contains("glm") || lower.contains("kimi") { return 128_000 }
        return nil
    }

    public func resolvedContextWindowLabel(for modelId: String) -> String {
        if let tokens = resolvedContextWindowTokens(for: modelId) {
            return Self.formatContextTokens(tokens)
        }
        return contextWindowLabel
    }

    public static func formatContextTokens(_ tokens: Int) -> String {
        if tokens >= 1_000_000 {
            let m = Double(tokens) / 1_000_000.0
            return m == floor(m) ? "\(Int(m))M 上下文" : String(format: "%.1fM 上下文", m)
        }
        let k = max(1, tokens / 1000)
        return "\(k)K 上下文"
    }

    /// Built-in DeepSeek placeholder matching Android `LocalProvider.kt`:
    /// only provides official URL & protocol — NO hardcoded unusable models until the user enters an API Key and fetches/adds models.
    public static let defaultDeepSeek = ApiProviderProfile(
        id: "provider-deepseek-official",
        name: "DeepSeek",
        baseURL: "https://api.deepseek.com/v1",
        protocolKind: .openAICompatible,
        models: [],
        selectedModel: "",
        contextWindowLabel: "128K 上下文"
    )

    public static let presetTemplates: [ApiProviderProfile] = [
        defaultDeepSeek,
        ApiProviderProfile(
            id: "provider-openai-template",
            name: "OpenAI",
            baseURL: "https://api.openai.com/v1",
            protocolKind: .openAICompatible,
            models: [],
            selectedModel: "",
            contextWindowLabel: "400K 上下文"
        ),
        ApiProviderProfile(
            id: "provider-anthropic-template",
            name: "Anthropic",
            baseURL: "https://api.anthropic.com/v1",
            protocolKind: .anthropic,
            models: [],
            selectedModel: "",
            contextWindowLabel: "200K 上下文"
        ),
        ApiProviderProfile(
            id: "provider-openrouter-template",
            name: "OpenRouter",
            baseURL: "https://openrouter.ai/api/v1",
            protocolKind: .openAICompatible,
            models: [],
            selectedModel: "",
            contextWindowLabel: "1M 上下文"
        ),
    ]
}

public enum ModelNameFormatter {
    private static let uppercaseAcronyms: Set<String> = [
        "glm", "gpt", "r1", "v2", "v3", "v4", "vl", "oss", "ai", "api", "moe", "sd", "sdxl", "lcm", "hf"
    ]

    /// Returns true if a model ID looks like an image/audio/video generation model that should be hidden in chat model picker.
    public static func isImageOrMediaModel(_ modelId: String) -> Bool {
        let lower = modelId.lowercased()
        let markers = ["dall-e", "gpt-image", "imagen", "flux", "sdxl", "sd3", "stable-diffusion", "midjourney", "kolors", "cogview", "wanx", "seedance", "hailuo", "minimax-music", "tts-", "whisper", "embedding", "rerank"]
        return markers.contains(where: { lower.contains($0) })
    }

    public static func displayTitle(for modelId: String) -> String {
        let raw = modelId.split(separator: "/").last.map(String.init) ?? modelId
        if raw.lowercased() == "deepseek-flash" {
            return "V4.1 Flash"
        }
        let trimmed: String
        if raw.lowercased().hasPrefix("deepseek-") {
            trimmed = String(raw.dropFirst("deepseek-".count))
        } else {
            trimmed = raw
        }

        // Split on '-', drop trailing 4–8 digit release date/version badge (e.g. 1017 / 20250514)
        var tokens = trimmed.split(separator: "-").map(String.init)
        if let last = tokens.last, (4...8).contains(last.count), last.allSatisfy(\.isNumber) {
            tokens.removeLast()
        }

        // Merge consecutive short numeric version segments like ["5", "5"] -> "5.5" or ["3", "7"] -> "3.7"
        var merged: [String] = []
        var i = 0
        while i < tokens.count {
            let cur = tokens[i]
            if i + 1 < tokens.count,
               cur.count <= 2, cur.allSatisfy(\.isNumber),
               tokens[i + 1].count <= 2, tokens[i + 1].allSatisfy(\.isNumber) {
                merged.append("\(cur).\(tokens[i + 1])")
                i += 2
            } else {
                merged.append(cur)
                i += 1
            }
        }

        return merged.map { token -> String in
            let lower = token.lowercased()
            if uppercaseAcronyms.contains(lower) { return token.uppercased() }
            if lower.hasPrefix("v"), lower.dropFirst().first?.isNumber == true { return token.uppercased() }
            if lower.hasPrefix("r"), lower.count <= 3, lower.dropFirst().allSatisfy(\.isNumber) { return token.uppercased() }
            if lower == "o1" || lower == "o3" || lower == "o4" { return lower }
            return token.prefix(1).uppercased() + token.dropFirst()
        }.joined(separator: " ")
    }

    public static func catalogDisplayName(for modelId: String) -> String {
        let raw = modelId.split(separator: "/").last.map(String.init) ?? modelId
        let short = displayTitle(for: modelId)
        if raw.lowercased().hasPrefix("deepseek-") && !short.lowercased().contains("deepseek") {
            return "DeepSeek \(short)"
        }
        return short
    }

    public static func dateBadge(for modelId: String) -> String? {
        let raw = modelId.split(separator: "/").last.map(String.init) ?? modelId
        if raw.lowercased() == "deepseek-flash" { return "1017" }
        let parts = raw.split(separator: "-")
        guard let last = parts.last, (4...8).contains(last.count), last.allSatisfy(\.isNumber) else { return nil }
        return String(last)
    }
}
