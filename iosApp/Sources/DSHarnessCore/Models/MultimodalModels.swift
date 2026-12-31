import Foundation

public enum MultimodalSourceKind: String, Codable, Sendable, CaseIterable, Identifiable {
    case unconfigured
    case apiProvider
    case customApi
    case localModel

    public var id: String { rawValue }
    public var labelZh: String {
        switch self {
        case .unconfigured: return "未配置"
        case .apiProvider: return "已有 API 供应商"
        case .customApi: return "独立自定义 API"
        case .localModel: return "本机离线"
        }
    }
}

public enum MediaProtocolStyle: String, Codable, Sendable, CaseIterable, Identifiable {
    case openAI = "openai"
    case minimax = "minimax"
    case seedance = "seedance"

    public var id: String { rawValue }
    public var labelZh: String {
        switch self {
        case .openAI: return "OpenAI 兼容"
        case .minimax: return "MiniMax / 海螺"
        case .seedance: return "火山 Seedance"
        }
    }
}

public struct MultimodalCapabilityConfig: Codable, Sendable, Equatable {
    public var source: MultimodalSourceKind
    public var providerId: String?
    public var modelId: String?
    public var customBaseURL: String?
    public var mediaProtocol: MediaProtocolStyle

    public init(
        source: MultimodalSourceKind = .unconfigured,
        providerId: String? = nil,
        modelId: String? = nil,
        customBaseURL: String? = nil,
        mediaProtocol: MediaProtocolStyle = .openAI
    ) {
        self.source = source
        self.providerId = providerId
        self.modelId = modelId
        self.customBaseURL = customBaseURL
        self.mediaProtocol = mediaProtocol
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        source = try c.decodeIfPresent(MultimodalSourceKind.self, forKey: .source) ?? .unconfigured
        providerId = try c.decodeIfPresent(String.self, forKey: .providerId)
        modelId = try c.decodeIfPresent(String.self, forKey: .modelId)
        customBaseURL = try c.decodeIfPresent(String.self, forKey: .customBaseURL)
        mediaProtocol = try c.decodeIfPresent(MediaProtocolStyle.self, forKey: .mediaProtocol) ?? .openAI
    }

    public var isConfigured: Bool {
        switch source {
        case .unconfigured: return false
        case .apiProvider: return !(providerId ?? "").isEmpty && !(modelId ?? "").trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        case .customApi: return !(customBaseURL ?? "").trimmingCharacters(in: .whitespacesAndNewlines).isEmpty && !(modelId ?? "").trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        case .localModel: return false // iOS on-device SD/media engine not yet bundled
        }
    }

    public var summaryLabel: String {
        switch source {
        case .unconfigured: return "未配置 · 选择来源与模型"
        case .apiProvider: return "云端 · \(modelId?.isEmpty == false ? modelId! : "未选模型")"
        case .customApi:
            let host = URL(string: customBaseURL ?? "")?.host ?? "自定义接口"
            return "独立 API · \(host) · \(modelId?.isEmpty == false ? modelId! : "未填模型")"
        case .localModel: return "本机离线（iOS 推理引擎接入中）"
        }
    }
}

public struct MultimodalSettings: Codable, Sendable, Equatable {
    public var image: MultimodalCapabilityConfig
    public var music: MultimodalCapabilityConfig
    public var video: MultimodalCapabilityConfig

    public init(
        image: MultimodalCapabilityConfig = .init(mediaProtocol: .openAI),
        music: MultimodalCapabilityConfig = .init(mediaProtocol: .minimax),
        video: MultimodalCapabilityConfig = .init(mediaProtocol: .seedance)
    ) {
        self.image = image
        self.music = music
        self.video = video
    }
}

public enum LocalPermissionMode: String, Codable, Sendable, CaseIterable, Identifiable {
    case readOnly = "ReadOnly"
    case ask = "Ask"
    case auto = "Auto"
    case fullAccess = "FullAccess"

    public var id: String { rawValue }
    public var labelZh: String {
        switch self {
        case .readOnly: return "只读"
        case .ask: return "询问"
        case .auto: return "工作区自动"
        case .fullAccess: return "完全访问"
        }
    }

    public var subtitleZh: String {
        switch self {
        case .readOnly: return "仅允许只读查询，拦截文件写入、删除与外部请求"
        case .ask: return "写入、删除或访问网页前询问，搜索和地点查询除外"
        case .auto: return "工作区内文件与网络自动执行，高危删除仍提示"
        case .fullAccess: return "允许全部工作区、网络、多模态与系统能力免确认执行"
        }
    }
}

public enum AppLanguagePreference: String, Codable, Sendable, CaseIterable, Identifiable {
    case system
    case zhHans = "zh-Hans"
    case zhHant = "zh-Hant"
    case en
    case ja
    case ko
    case es
    case fr

    public var id: String { rawValue }

    /// Native autonym label (always recognizable even when switching away from another script).
    public var label: String {
        switch self {
        case .system: return "跟随系统"
        case .zhHans: return "简体中文"
        case .zhHant: return "繁體中文"
        case .en: return "English"
        case .ja: return "日本語"
        case .ko: return "한국어"
        case .es: return "Español"
        case .fr: return "Français"
        }
    }

    /// Localized label for pickers: translates `.system` into the active language while keeping autonyms intact.
    public func displayName(in current: AppLanguagePreference) -> String {
        if self == .system {
            return L10n.t("跟随系统", lang: current)
        }
        return label
    }

    /// BCP-47 locale identifier for SwiftUI `.environment(\.locale, ...)` and formatting.
    public var localeIdentifier: String? {
        switch self {
        case .system: return nil
        case .zhHans: return "zh-Hans"
        case .zhHant: return "zh-Hant"
        case .en: return "en"
        case .ja: return "ja"
        case .ko: return "ko"
        case .es: return "es"
        case .fr: return "fr"
        }
    }

    /// Preferred BCP-47 locale identifier for `SFSpeechRecognizer`.
    public var speechLocaleIdentifier: String? {
        switch self {
        case .system: return nil
        case .zhHans: return "zh-CN"
        case .zhHant: return "zh-TW"
        case .en: return "en-US"
        case .ja: return "ja-JP"
        case .ko: return "ko-KR"
        case .es: return "es-ES"
        case .fr: return "fr-FR"
        }
    }
}

public struct MobileSkill: Identifiable, Codable, Sendable, Equatable {
    public let id: String
    public var name: String
    public var description: String
    public var content: String
    public var enabled: Bool

    public init(id: String = UUID().uuidString, name: String, description: String, content: String, enabled: Bool = true) {
        self.id = id
        self.name = name
        self.description = description
        self.content = content
        self.enabled = enabled
    }
}

public struct ChatAttachment: Identifiable, Codable, Sendable, Equatable {
    public let id: String
    public let name: String
    public let mimeType: String
    public let isImage: Bool
    public let localPath: String
    public let sizeBytes: Int64

    public init(id: String = UUID().uuidString, name: String, mimeType: String, isImage: Bool, localPath: String, sizeBytes: Int64) {
        self.id = id
        self.name = name
        self.mimeType = mimeType
        self.isImage = isImage
        self.localPath = localPath
        self.sizeBytes = sizeBytes
    }

    /// Live file path automatically re-based across iOS container UUID rotations so thumbnails never disappear!
    public var resolvedLocalPath: String {
        SandboxPathResolver.resolvePath(localPath)
    }

    public var resolvedLocalURL: URL {
        URL(fileURLWithPath: resolvedLocalPath)
    }
}

public struct DeepSeekCurrencyBalance: Sendable, Equatable, Identifiable {
    public var id: String { currency }
    public let currency: String
    public let totalBalance: String
    public let grantedBalance: String
    public let toppedUpBalance: String

    public init(currency: String, totalBalance: String, grantedBalance: String, toppedUpBalance: String) {
        self.currency = currency
        self.totalBalance = totalBalance
        self.grantedBalance = grantedBalance
        self.toppedUpBalance = toppedUpBalance
    }

    public var numericTotal: Double { Double(totalBalance) ?? 0 }
}

public struct DeepSeekBalanceInfo: Sendable, Equatable {
    public let isAvailable: Bool
    public let currency: String
    public let totalBalance: String
    public let grantedBalance: String
    public let toppedUpBalance: String
    public let allBalances: [DeepSeekCurrencyBalance]
    public let updatedAt: Date

    public init(
        isAvailable: Bool,
        currency: String,
        totalBalance: String,
        grantedBalance: String,
        toppedUpBalance: String,
        allBalances: [DeepSeekCurrencyBalance] = [],
        updatedAt: Date = Date()
    ) {
        self.isAvailable = isAvailable
        self.currency = currency
        self.totalBalance = totalBalance
        self.grantedBalance = grantedBalance
        self.toppedUpBalance = toppedUpBalance
        self.allBalances = allBalances.isEmpty
            ? [DeepSeekCurrencyBalance(currency: currency, totalBalance: totalBalance, grantedBalance: grantedBalance, toppedUpBalance: toppedUpBalance)]
            : allBalances
        self.updatedAt = updatedAt
    }

    public var isLowBalance: Bool {
        allBalances.allSatisfy { $0.numericTotal < 5.0 }
    }
}

private final class NoRedirectDelegate: NSObject, URLSessionTaskDelegate, Sendable {
    func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse, newRequest request: URLRequest) async -> URLRequest? {
        nil
    }
}

/// Calls OpenAI-compatible `/images/generations`, MiniMax `/music_generation`,
/// Seedance/MiniMax video generation (with async polling), and official DeepSeek `/user/balance` (no-redirect guarded).
public actor MediaGenerationClient {
    private let session: URLSession
    private let noRedirectSession: URLSession

    public init(session: URLSession = .shared) {
        self.session = session
        self.noRedirectSession = URLSession(configuration: .ephemeral, delegate: NoRedirectDelegate(), delegateQueue: nil)
    }

    private func downloadMedia(_ url: URL, token: String? = nil) async throws -> Data {
        var request = URLRequest(url: url)
        if let token { request.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization") }
        let (data, response) = try await session.data(for: request)
        guard let http = response as? HTTPURLResponse, (200..<300).contains(http.statusCode) else {
            throw ChatClientError.httpStatus((response as? HTTPURLResponse)?.statusCode ?? 0, String(decoding: data.prefix(512), as: UTF8.self))
        }
        guard !data.isEmpty, http.mimeType != "application/json", http.mimeType != "text/html",
              let first = data.first(where: { $0 > 32 }), ![123, 91, 60].contains(first) else {
            throw URLError(.cannotDecodeContentData)
        }
        return data
    }

    public func generateImage(baseURL: String, apiKey: String, model: String, prompt: String, size: String = "1024x1024") async throws -> Data {
        let root = OpenAIStreamParser.normalizeApiRoot(baseURL)
        guard let url = URL(string: root + "/images/generations") else { throw ChatClientError.invalidEndpoint }
        var req = URLRequest(url: url)
        req.httpMethod = "POST"
        req.timeoutInterval = 90
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        req.setValue("Bearer \(apiKey.trimmingCharacters(in: .whitespacesAndNewlines))", forHTTPHeaderField: "Authorization")
        var imageBody: [String: Any] = [
            "model": model,
            "prompt": prompt,
            "n": 1,
            "size": size,
        ]
        if !model.hasPrefix("gpt-image-1") { imageBody["response_format"] = "b64_json" }
        req.httpBody = try JSONSerialization.data(withJSONObject: imageBody)
        let (data, response) = try await session.data(for: req)
        guard let http = response as? HTTPURLResponse, (200..<300).contains(http.statusCode) else {
            let code = (response as? HTTPURLResponse)?.statusCode ?? 0
            throw ChatClientError.httpStatus(code, String(data: data, encoding: .utf8) ?? "")
        }
        guard let obj = try JSONSerialization.jsonObject(with: data) as? [String: Any],
              let list = obj["data"] as? [[String: Any]],
              let first = list.first else {
            throw URLError(.cannotDecodeContentData)
        }
        if let b64 = first["b64_json"] as? String, let decoded = Data(base64Encoded: b64) {
            return decoded
        }
        if let imgUrlStr = first["url"] as? String, let imgUrl = URL(string: imgUrlStr) {
            let imgData = try await downloadMedia(imgUrl)
            return imgData
        }
        throw URLError(.cannotDecodeContentData)
    }

    public func generateMusic(baseURL: String, apiKey: String, model: String, prompt: String, lyrics: String? = nil) async throws -> (data: Data, ext: String) {
        let root = OpenAIStreamParser.normalizeApiRoot(baseURL)
        let endpoint = root.hasSuffix("/music_generation") ? root : (root + "/music_generation")
        guard let url = URL(string: endpoint) else { throw ChatClientError.invalidEndpoint }
        var req = URLRequest(url: url)
        req.httpMethod = "POST"
        req.timeoutInterval = 180
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        req.setValue("Bearer \(apiKey.trimmingCharacters(in: .whitespacesAndNewlines))", forHTTPHeaderField: "Authorization")
        var body: [String: Any] = [
            "model": model,
            "prompt": prompt,
            "output_format": "url",
            "audio_setting": ["sample_rate": 44100, "bitrate": 128000, "format": "mp3"]
        ]
        if let lyrics, !lyrics.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            body["lyrics"] = lyrics
        } else {
            body["lyrics"] = "[Instrumental]\n\(prompt)"
        }
        req.httpBody = try JSONSerialization.data(withJSONObject: body)
        let (data, response) = try await session.data(for: req)
        guard let http = response as? HTTPURLResponse, (200..<300).contains(http.statusCode) else {
            throw ChatClientError.httpStatus((response as? HTTPURLResponse)?.statusCode ?? 0, String(data: data, encoding: .utf8) ?? "")
        }
        if let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any] {
            if let base = obj["base_resp"] as? [String: Any], let code = base["status_code"] as? Int, code != 0 {
                throw ChatClientError.httpStatus(code, base["status_msg"] as? String ?? "MiniMax")
            }
            let nested = obj["data"] as? [String: Any]
            if let audioUrlStr = (nested?["audio"] as? String) ?? (nested?["audio_url"] as? String) ?? (obj["audio_url"] as? String),
               audioUrlStr.hasPrefix("http"),
               let audioURL = URL(string: audioUrlStr) {
                let audioData = try await downloadMedia(audioURL)
                return (audioData, "mp3")
            }
            if let hexStr = (nested?["audio"] as? String) ?? (obj["audio"] as? String),
               let hexData = Self.decodeHex(hexStr), !hexData.isEmpty {
                return (hexData, "mp3")
            }
        }
        if http.mimeType?.hasPrefix("audio/") == true, data.count > 1024, data.first != 123 { return (data, "mp3") }
        throw URLError(.cannotDecodeContentData)
    }

    public func generateVideo(
        baseURL: String,
        apiKey: String,
        model: String,
        prompt: String,
        protocolStyle: MediaProtocolStyle,
        onProgress: (@Sendable (String) -> Void)? = nil
    ) async throws -> (data: Data, ext: String) {
        let root = OpenAIStreamParser.normalizeApiRoot(baseURL)
        let token = apiKey.trimmingCharacters(in: .whitespacesAndNewlines)

        if protocolStyle == .minimax {
            guard let createURL = URL(string: root + "/video_generation") else { throw ChatClientError.invalidEndpoint }
            var req = URLRequest(url: createURL)
            req.httpMethod = "POST"
            req.timeoutInterval = 60
            req.setValue("application/json", forHTTPHeaderField: "Content-Type")
            req.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
            req.httpBody = try JSONSerialization.data(withJSONObject: ["model": model, "prompt": prompt])
            let (data, resp) = try await session.data(for: req)
            guard let http = resp as? HTTPURLResponse, (200..<300).contains(http.statusCode),
                  let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
                  let taskId = obj["task_id"] as? String else {
                throw ChatClientError.httpStatus((resp as? HTTPURLResponse)?.statusCode ?? 0, String(data: data, encoding: .utf8) ?? "")
            }
            for attempt in 1...45 {
                try await Task.sleep(for: .seconds(4))
                onProgress?("视频生成中（第 \(attempt) 次轮询）…")
                guard let qURL = URL(string: "\(root)/query/video_generation?task_id=\(taskId)") else { continue }
                var qReq = URLRequest(url: qURL)
                qReq.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
                let (qData, _) = try await session.data(for: qReq)
                guard let qObj = try? JSONSerialization.jsonObject(with: qData) as? [String: Any] else { continue }
                let status = (qObj["status"] as? String ?? "").lowercased()
                if status == "success" || status == "succeeded" {
                    if let fileId = qObj["file_id"] as? String,
                       let fURL = URL(string: "\(root)/files/retrieve?file_id=\(fileId)") {
                        var fReq = URLRequest(url: fURL)
                        fReq.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
                        let (fData, _) = try await session.data(for: fReq)
                        if let fObj = try? JSONSerialization.jsonObject(with: fData) as? [String: Any],
                           let fileDict = fObj["file"] as? [String: Any],
                           let dl = fileDict["download_url"] as? String,
                           let dlURL = URL(string: dl) {
                            let vidData = try await downloadMedia(dlURL)
                            return (vidData, "mp4")
                        }
                    }
                    if let dl = qObj["video_url"] as? String, let dlURL = URL(string: dl) {
                        let vidData = try await downloadMedia(dlURL)
                        return (vidData, "mp4")
                    }
                    throw URLError(.cannotDecodeContentData)
                } else if status == "fail" || status == "failed" {
                    throw ChatClientError.httpStatus(500, "视频生成任务失败")
                }
            }
            throw URLError(.timedOut)
        } else {
            let openAI = protocolStyle == .openAI
            let endpoint = root + (openAI ? "/videos" : "/contents/generations/tasks")
            guard let createURL = URL(string: endpoint) else { throw ChatClientError.invalidEndpoint }
            var req = URLRequest(url: createURL)
            req.httpMethod = "POST"
            req.timeoutInterval = 60
            req.setValue("application/json", forHTTPHeaderField: "Content-Type")
            req.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
            var videoBody: [String: Any] = ["model": model]
            if openAI { videoBody["prompt"] = prompt }
            else { videoBody["content"] = [["type": "text", "text": prompt]] }
            req.httpBody = try JSONSerialization.data(withJSONObject: videoBody)
            let (data, resp) = try await session.data(for: req)
            guard let http = resp as? HTTPURLResponse, (200..<300).contains(http.statusCode),
                  let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
                  let taskId = obj["id"] as? String else {
                throw ChatClientError.httpStatus((resp as? HTTPURLResponse)?.statusCode ?? 0, String(data: data, encoding: .utf8) ?? "")
            }
            for attempt in 1...45 {
                try await Task.sleep(for: .seconds(4))
                onProgress?("视频任务处理中（\(attempt * 4)s）…")
                let qURL = createURL.appendingPathComponent(taskId)
                var qReq = URLRequest(url: qURL)
                qReq.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
                let (qData, _) = try await session.data(for: qReq)
                guard let qObj = try? JSONSerialization.jsonObject(with: qData) as? [String: Any] else { continue }
                let status = (qObj["status"] as? String ?? "").lowercased()
                if status == "succeeded" || status == "completed" {
                    let content = qObj["content"] as? [String: Any]
                    if let vidUrlStr = (content?["video_url"] as? String) ?? (qObj["video_url"] as? String),
                       let dlURL = URL(string: vidUrlStr) {
                        let vidData = try await downloadMedia(dlURL)
                        return (vidData, "mp4")
                    }
                    if openAI { return (try await downloadMedia(qURL.appendingPathComponent("content"), token: token), "mp4") }
                    throw URLError(.cannotDecodeContentData)
                } else if status == "failed" || status == "cancelled" {
                    throw ChatClientError.httpStatus(500, "视频生成任务失败")
                }
            }
            throw URLError(.timedOut)
        }
    }

    public func fetchDeepSeekBalance(apiKey: String) async throws -> DeepSeekBalanceInfo {
        guard let url = URL(string: "https://api.deepseek.com/user/balance") else { throw ChatClientError.invalidEndpoint }
        var req = URLRequest(url: url)
        req.timeoutInterval = 15
        req.setValue("Bearer \(apiKey.trimmingCharacters(in: .whitespacesAndNewlines))", forHTTPHeaderField: "Authorization")
        let (data, response) = try await noRedirectSession.data(for: req)
        guard let http = response as? HTTPURLResponse, (200..<300).contains(http.statusCode) else {
            throw ChatClientError.httpStatus((response as? HTTPURLResponse)?.statusCode ?? 0, "余额查询失败")
        }
        struct BalanceItem: Decodable {
            let currency: String
            let total_balance: String
            let granted_balance: String
            let topped_up_balance: String
        }
        struct BalanceResp: Decodable {
            let is_available: Bool
            let balance_infos: [BalanceItem]
        }
        let decoded = try JSONDecoder().decode(BalanceResp.self, from: data)
        let items = decoded.balance_infos.map {
            DeepSeekCurrencyBalance(
                currency: $0.currency,
                totalBalance: $0.total_balance,
                grantedBalance: $0.granted_balance,
                toppedUpBalance: $0.topped_up_balance
            )
        }
        let primary = items.first(where: { $0.currency.uppercased() == "CNY" }) ?? items.first
        return DeepSeekBalanceInfo(
            isAvailable: decoded.is_available,
            currency: primary?.currency ?? "CNY",
            totalBalance: primary?.totalBalance ?? "0.00",
            grantedBalance: primary?.grantedBalance ?? "0.00",
            toppedUpBalance: primary?.toppedUpBalance ?? "0.00",
            allBalances: items
        )
    }

    private static func decodeHex(_ hex: String) -> Data? {
        let clean = hex.trimmingCharacters(in: .whitespacesAndNewlines)
        guard clean.count % 2 == 0, !clean.isEmpty else { return nil }
        var bytes = Data()
        bytes.reserveCapacity(clean.count / 2)
        var idx = clean.startIndex
        while idx < clean.endIndex {
            let next = clean.index(idx, offsetBy: 2)
            guard let b = UInt8(clean[idx..<next], radix: 16) else { return nil }
            bytes.append(b)
            idx = next
        }
        return bytes
    }
}
