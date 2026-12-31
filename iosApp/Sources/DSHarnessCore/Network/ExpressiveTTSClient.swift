import Foundation

public enum ExpressiveTTSError: LocalizedError, Sendable {
    case missingApiKey(engine: String)
    case invalidEndpoint
    case httpStatus(Int, String)
    case invalidAudioResponse
    case uploadFailed(String)

    public var errorDescription: String? {
        switch self {
        case let .missingApiKey(engine):
            return "尚未配置 \(engine) 的语音 API Key"
        case .invalidEndpoint:
            return "TTS 服务地址格式无效"
        case let .httpStatus(code, detail):
            let clipped = String(detail.prefix(180)).trimmingCharacters(in: .whitespacesAndNewlines)
            return clipped.isEmpty ? "语音合成失败（HTTP \(code)）" : "语音合成失败（HTTP \(code)）：\(clipped)"
        case .invalidAudioResponse:
            return "语音服务未返回有效音频数据"
        case let .uploadFailed(reason):
            return "参考声音上传失败：\(reason)"
        }
    }
}

public struct ExpressiveTTSRequest: Sendable {
    public let text: String
    public let voice: VoiceProfile
    public let settings: LiveVoiceSettings
    public let apiKey: String
    /// Optional local reference audio bytes (used by inline zero-shot engines like Fish Speech if no cloud `reference_id` exists).
    public let referenceAudioData: Data?
    /// Real-time Live Voice turn: prefer the engine's lowest-latency mode (e.g. Fish Audio `latency: low`).
    public let lowLatency: Bool
    /// Context-driven sustained emotion cue for this specific sentence chunk (e.g. `"empathetic"`, `"excited"`, `"apologetic"`).
    public let dynamicEmotionCue: String?

    public init(
        text: String,
        voice: VoiceProfile,
        settings: LiveVoiceSettings,
        apiKey: String,
        referenceAudioData: Data? = nil,
        lowLatency: Bool = false,
        dynamicEmotionCue: String? = nil
    ) {
        self.text = text
        self.voice = voice
        self.settings = settings
        self.apiKey = apiKey
        self.referenceAudioData = referenceAudioData
        self.lowLatency = lowLatency
        self.dynamicEmotionCue = dynamicEmotionCue
    }
}

/// Multi-engine Expressive TTS & Zero-Shot Voice Cloning client supporting:
/// - SiliconFlow (`FunAudioLLM/CosyVoice2-0.5B` & `IndexTeam/IndexTTS-2` + `/v1/uploads/audio/voice`)
/// - Fish Audio Cloud & self-hosted `fishaudio/fish-speech` (`/v1/tts` JSON & inline MessagePack zero-shot + `/model` clone)
/// - MiniMax Speech (`t2a_v2` `speech-02-turbo` / `speech-2.5-turbo` + `/files/upload` + `/voice_clone`)
/// - OpenAI-compatible & self-hosted open-source gateways (`gpt-4o-mini-tts` with `instructions`, CosyVoice / Qwen3-TTS / UNITTS)
public actor ExpressiveTTSClient {
    public static func isFishCloud(_ base: String) -> Bool {
        guard let host = URL(string: base)?.host?.lowercased() else { return false }
        return host == "fish.audio" || host.hasSuffix(".fish.audio")
    }

    public static func isLocal(_ base: String) -> Bool {
        guard let host = URL(string: base)?.host?.lowercased() else { return false }
        if ["localhost", "[::1]", "::1"].contains(host) { return true }
        let parts = host.split(separator: ".", omittingEmptySubsequences: false)
        guard parts.count == 4, parts.allSatisfy({ UInt8($0) != nil }) else { return false }
        return parts[0] == "127" || parts[0] == "10" || (parts[0] == "192" && parts[1] == "168")
    }

    private func validateAudio(_ data: Data, _ response: URLResponse) throws {
        guard let http = response as? HTTPURLResponse, (200..<300).contains(http.statusCode),
              data.count > 128, !["application/json", "text/html"].contains(http.mimeType?.lowercased() ?? ""),
              let first = data.first(where: { $0 > 32 }), ![123, 91, 60].contains(first) else {
            throw ExpressiveTTSError.invalidAudioResponse
        }
    }

    private let session: URLSession

    public init(session: URLSession = .shared) {
        self.session = session
    }

    /// Synthesizes one sentence/clause into playable MP3/WAV audio data.
    public func synthesizeSpeech(_ req: ExpressiveTTSRequest) async throws -> Data {
        let trimmedText = req.text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmedText.isEmpty else { throw ExpressiveTTSError.invalidAudioResponse }
        let token = req.apiKey.trimmingCharacters(in: .whitespacesAndNewlines)
        let baseURL = req.settings.effectiveBaseURL
        let model = req.settings.effectiveModel
        let speed = min(max(req.settings.speechRate, 0.75), 1.40)

        switch req.settings.engine {
        case .onDeviceKokoro, .onDeviceZipVoice, .onDeviceOmniVoice, .system:
            throw ExpressiveTTSError.invalidEndpoint

        case .siliconFlow:
            guard !token.isEmpty else { throw ExpressiveTTSError.missingApiKey(engine: req.settings.engine.shortLabelZh) }
            let root = OpenAIStreamParser.normalizeApiRoot(baseURL)
            guard let url = URL(string: root + "/audio/speech") else { throw ExpressiveTTSError.invalidEndpoint }
            let voiceId = req.voice.resolvedVoiceId(for: .siliconFlow, modelId: model)
            let cleanInput = LiveEmotionCue.stripCues(trimmedText)
            let body: [String: Any] = [
                "model": model,
                "input": cleanInput.isEmpty ? trimmedText : cleanInput,
                "voice": voiceId,
                "response_format": "mp3",
                "speed": speed,
            ]
            // SiliconFlow returns MP3 audio stream directly
            return try await postAudioRequest(url: url, token: token, body: body)

        case .fishAudio:
            let base = baseURL.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
            let isCloud = Self.isFishCloud(base)
            if isCloud && token.isEmpty {
                throw ExpressiveTTSError.missingApiKey(engine: "Fish Audio")
            }
            let endpoint = base.hasSuffix("/v1/tts") ? base : (base.hasSuffix("/v1") ? "\(base)/tts" : "\(base)/v1/tts")
            guard let url = URL(string: endpoint) else { throw ExpressiveTTSError.invalidEndpoint }
            let refId = req.voice.resolvedVoiceId(for: .fishAudio, modelId: model)
            let latencyMode = req.lowLatency ? "low" : "balanced"
            // S1 uses legacy `(paren)` tags and cannot perform `[bracket]` cues: strip them so they are never read aloud.
            let fishText = model.lowercased() == "s1" ? LiveEmotionCue.stripCues(trimmedText) : trimmedText

            // If custom voice has local reference audio and no cloud reference_id (or self-hosted fish-speech), use inline MessagePack zero-shot!
            if (refId.isEmpty || refId == "inline"), let refBytes = req.referenceAudioData, !refBytes.isEmpty {
                var request = URLRequest(url: url)
                request.httpMethod = "POST"
                request.timeoutInterval = 30
                request.setValue("application/msgpack", forHTTPHeaderField: "Content-Type")
                if !token.isEmpty {
                    request.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
                }
                if !model.isEmpty {
                    request.setValue(model, forHTTPHeaderField: "model")
                }
                let transcript = req.voice.referenceTranscript ?? ""
                request.httpBody = MiniMsgPack.encodeFishInlineTTS(
                    text: fishText,
                    referenceAudio: refBytes,
                    referenceText: transcript,
                    format: "wav",
                    sampleRate: 24_000,
                    latency: latencyMode,
                    speed: speed,
                    normalize: true,
                    temperature: 0.75
                )
                return try await sendWithRateLimitRetry(request)
            }

            var body: [String: Any] = [
                "text": fishText,
                // 24 kHz 16-bit WAV feeds the VPIO playback graph directly (no MP3 decode, no temp files)
                "format": "wav",
                "sample_rate": 24_000,
                "latency": latencyMode,
                "normalize": true,
                "temperature": 0.75,
                "prosody": ["speed": speed, "volume": 0],
            ]
            if !refId.isEmpty && refId != "inline" {
                body["reference_id"] = refId
            }
            var request = URLRequest(url: url)
            request.httpMethod = "POST"
            request.timeoutInterval = 25
            request.setValue("application/json", forHTTPHeaderField: "Content-Type")
            if !token.isEmpty {
                request.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
            }
            if !model.isEmpty {
                request.setValue(model, forHTTPHeaderField: "model")
            }
            request.httpBody = try JSONSerialization.data(withJSONObject: body)
            return try await sendWithRateLimitRetry(request)

        case .minimax:
            guard !token.isEmpty else { throw ExpressiveTTSError.missingApiKey(engine: "MiniMax Speech") }
            let root = OpenAIStreamParser.normalizeApiRoot(baseURL)
            let endpoint = root.hasSuffix("/t2a_v2") ? root : (root + "/t2a_v2")
            guard let url = URL(string: endpoint) else { throw ExpressiveTTSError.invalidEndpoint }
            let voiceId = req.voice.resolvedVoiceId(for: .minimax, modelId: model)

            var voiceSetting: [String: Any] = [
                "voice_id": voiceId.isEmpty ? "female-shaonv" : voiceId,
                "speed": speed,
                "vol": 1.0,
                "pitch": 0,
            ]
            let resolvedMinimaxEmotion = LiveEmotionCue.minimaxEmotion(forToneCue: req.dynamicEmotionCue)
                ?? req.settings.personaStyle.minimaxEmotion
            if !resolvedMinimaxEmotion.isEmpty {
                voiceSetting["emotion"] = resolvedMinimaxEmotion
            }
            let cleanMinimaxText = LiveEmotionCue.stripCues(trimmedText)
            let body: [String: Any] = [
                "model": model,
                "text": cleanMinimaxText.isEmpty ? trimmedText : cleanMinimaxText,
                "stream": false,
                "voice_setting": voiceSetting,
                "audio_setting": [
                    "sample_rate": 32000,
                    "bitrate": 128000,
                    "format": "mp3",
                    "channel": 1,
                ],
            ]

            var request = URLRequest(url: url)
            request.httpMethod = "POST"
            request.timeoutInterval = 25
            request.setValue("application/json", forHTTPHeaderField: "Content-Type")
            request.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
            request.httpBody = try JSONSerialization.data(withJSONObject: body)

            let (data, response) = try await session.data(for: request)
            guard let http = response as? HTTPURLResponse else { throw URLError(.badServerResponse) }
            guard (200..<300).contains(http.statusCode) else {
                throw ExpressiveTTSError.httpStatus(http.statusCode, String(data: data, encoding: .utf8) ?? "")
            }
            if let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any] {
                if let baseResp = obj["base_resp"] as? [String: Any],
                   let statusCode = baseResp["status_code"] as? Int, statusCode != 0 {
                    let msg = (baseResp["status_msg"] as? String) ?? "status \(statusCode)"
                    throw ExpressiveTTSError.httpStatus(statusCode, msg)
                }
                let nested = obj["data"] as? [String: Any]
                if let hexAudio = nested?["audio"] as? String,
                   let decoded = Self.decodeHex(hexAudio), decoded.count > 128 {
                    return decoded
                }
                if let audioURLStr = (nested?["audio_url"] as? String) ?? (obj["audio_url"] as? String),
                   let dlURL = URL(string: audioURLStr) {
                    guard dlURL.scheme?.lowercased() == "https" else { throw ExpressiveTTSError.invalidEndpoint }
                    let (audioData, download) = try await session.data(from: dlURL)
                    guard download.url?.scheme?.lowercased() == "https" else { throw ExpressiveTTSError.invalidEndpoint }
                    try validateAudio(audioData, download)
                    return audioData
                }
            }
            try validateAudio(data, response)
            return data

        case .openAICompatible:
            let root = OpenAIStreamParser.normalizeApiRoot(baseURL)
            let isLocalHost = Self.isLocal(root)
            if !isLocalHost && token.isEmpty {
                throw ExpressiveTTSError.missingApiKey(engine: "OpenAI / TTS")
            }
            guard let url = URL(string: root + "/audio/speech") else { throw ExpressiveTTSError.invalidEndpoint }
            let voiceId = req.voice.resolvedVoiceId(for: .openAICompatible, modelId: model)

            let cleanOpenAIText = LiveEmotionCue.stripCues(trimmedText)
            var body: [String: Any] = [
                "model": model,
                "input": cleanOpenAIText.isEmpty ? trimmedText : cleanOpenAIText,
                "voice": voiceId.isEmpty ? "coral" : voiceId,
                "response_format": "mp3",
                "speed": speed,
            ]
            let lowerModel = model.lowercased()
            let supportsInstructions = lowerModel.contains("gpt-4o-mini-tts") || lowerModel.contains("instruct") || lowerModel.contains("qwen")
            if supportsInstructions {
                body["instructions"] = LiveEmotionCue.openAIInstruction(
                    base: req.settings.personaStyle.ttsStyleInstruction,
                    toneCue: req.dynamicEmotionCue
                )
            }
            do {
                return try await postAudioRequest(url: url, token: token, body: body)
            } catch let ExpressiveTTSError.httpStatus(code, _) where (code == 400 || code == 422) && supportsInstructions {
                // Retry gracefully without `instructions` if a third-party OpenAI relay rejects unknown optional fields
                body.removeValue(forKey: "instructions")
                return try await postAudioRequest(url: url, token: token, body: body)
            }
        }
    }

    /// Uploads a user-recorded or imported reference audio sample to register a reusable cloned voice ID.
    /// Returns the persistent remote voice ID (e.g. SiliconFlow `speech:...` URI, Fish `reference_id` / `"inline"`, or MiniMax `voice_id`).
    public func registerCustomVoice(
        displayName: String,
        transcript: String,
        audioData: Data,
        fileName: String,
        mimeType: String,
        settings: LiveVoiceSettings,
        apiKey: String
    ) async throws -> String {
        let token = apiKey.trimmingCharacters(in: .whitespacesAndNewlines)
        let baseURL = settings.effectiveBaseURL
        let model = settings.effectiveModel
        let safeSlug = Self.sanitizedVoiceSlug(from: displayName)

        switch settings.engine {
        case .onDeviceKokoro, .onDeviceZipVoice, .onDeviceOmniVoice, .system:
            return "local"

        case .siliconFlow:
            guard !token.isEmpty else { throw ExpressiveTTSError.missingApiKey(engine: "硅基流动") }
            let root = OpenAIStreamParser.normalizeApiRoot(baseURL)
            guard let url = URL(string: root + "/uploads/audio/voice") else { throw ExpressiveTTSError.invalidEndpoint }
            let dataURI = "data:\(mimeType);base64,\(audioData.base64EncodedString())"
            let body: [String: Any] = [
                "model": model,
                "customName": safeSlug,
                "audio": dataURI,
                "text": transcript.isEmpty ? "你好，这是一段用于声音克隆的参考语音样本。" : transcript,
            ]
            var req = URLRequest(url: url)
            req.httpMethod = "POST"
            req.timeoutInterval = 45
            req.setValue("application/json", forHTTPHeaderField: "Content-Type")
            req.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
            req.httpBody = try JSONSerialization.data(withJSONObject: body)

            let (data, response) = try await session.data(for: req)
            guard let http = response as? HTTPURLResponse else { throw URLError(.badServerResponse) }
            guard (200..<300).contains(http.statusCode),
                  let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
                  let uri = (obj["uri"] as? String) ?? (obj["voice"] as? String), !uri.isEmpty else {
                throw ExpressiveTTSError.uploadFailed("HTTP \(http.statusCode) \(String(data: data, encoding: .utf8) ?? "")")
            }
            return uri

        case .fishAudio:
            let base = baseURL.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
            let isCloud = Self.isFishCloud(base)
            if !isCloud {
                // Self-hosted fish-speech supports direct zero-shot inline MessagePack references without cloud model registration!
                return "inline"
            }
            guard !token.isEmpty else { throw ExpressiveTTSError.missingApiKey(engine: "Fish Audio") }
            let root = base.hasSuffix("/v1") ? String(base.dropLast(3)) : base
            guard let url = URL(string: root + "/model") else { throw ExpressiveTTSError.invalidEndpoint }
            let boundary = "DSHFish-\(UUID().uuidString.replacingOccurrences(of: "-", with: ""))"
            var req = URLRequest(url: url)
            req.httpMethod = "POST"
            req.timeoutInterval = 60
            req.setValue("multipart/form-data; boundary=\(boundary)", forHTTPHeaderField: "Content-Type")
            req.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
            var fields: [(String, String)] = [
                ("visibility", "private"),
                ("type", "tts"),
                ("title", displayName),
                ("train_mode", "fast"),
                ("enhance_audio_quality", "true"),
            ]
            if !transcript.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                fields.append(("texts", transcript))
            }
            req.httpBody = Self.buildMultipartBody(
                boundary: boundary,
                fields: fields,
                fileFieldName: "voices",
                fileName: fileName,
                mimeType: mimeType,
                fileData: audioData
            )
            let (data, response) = try await session.data(for: req)
            guard let http = response as? HTTPURLResponse else { throw URLError(.badServerResponse) }
            if (200..<300).contains(http.statusCode),
               let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
               let refId = (obj["_id"] as? String) ?? (obj["id"] as? String), !refId.isEmpty {
                return refId
            }
            // If Fish cloud endpoint rejects model creation because the API key lacks `models:write` scope (HTTP 403)
            // or the endpoint is unavailable (404/405), gracefully fall back to `"inline"` zero-shot MessagePack cloning on `/v1/tts`!
            let bodyText = String(data: data, encoding: .utf8) ?? ""
            let lowerBody = bodyText.lowercased()
            let isScopeOrPlanReject = http.statusCode == 403
                && (lowerBody.contains("models:write") || lowerBody.contains("scope") || lowerBody.contains("quota") || lowerBody.contains("limit") || lowerBody.contains("plan"))
            if isScopeOrPlanReject || http.statusCode == 404 || http.statusCode == 405 {
                return "inline"
            }
            throw ExpressiveTTSError.uploadFailed("HTTP \(http.statusCode) \(bodyText)")

        case .minimax:
            guard !token.isEmpty else { throw ExpressiveTTSError.missingApiKey(engine: "MiniMax Speech") }
            let root = OpenAIStreamParser.normalizeApiRoot(baseURL)
            guard let uploadURL = URL(string: root + "/files/upload"),
                  let cloneURL = URL(string: root + "/voice_clone") else {
                throw ExpressiveTTSError.invalidEndpoint
            }
            // Step 1: Upload reference audio file (`purpose = voice_clone`)
            let boundary = "DSHMiniMax-\(UUID().uuidString.replacingOccurrences(of: "-", with: ""))"
            var uploadReq = URLRequest(url: uploadURL)
            uploadReq.httpMethod = "POST"
            uploadReq.timeoutInterval = 60
            uploadReq.setValue("multipart/form-data; boundary=\(boundary)", forHTTPHeaderField: "Content-Type")
            uploadReq.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
            uploadReq.httpBody = Self.buildMultipartBody(
                boundary: boundary,
                fields: [("purpose", "voice_clone")],
                fileFieldName: "file",
                fileName: fileName,
                mimeType: mimeType,
                fileData: audioData
            )
            let (uData, uResp) = try await session.data(for: uploadReq)
            guard let uHttp = uResp as? HTTPURLResponse, (200..<300).contains(uHttp.statusCode),
                  let uObj = try? JSONSerialization.jsonObject(with: uData) as? [String: Any] else {
                throw ExpressiveTTSError.uploadFailed("MiniMax 上传音频失败（HTTP \((uResp as? HTTPURLResponse)?.statusCode ?? 0)）")
            }
            let fileDict = uObj["file"] as? [String: Any]
            let fileIdAny = fileDict?["file_id"] ?? uObj["file_id"]
            let fileIdInt: Int64? = (fileIdAny as? Int64) ?? (fileIdAny as? Int).map(Int64.init) ?? (fileIdAny as? String).flatMap(Int64.init)
            guard let fileId = fileIdInt else {
                throw ExpressiveTTSError.uploadFailed("MiniMax 未返回 file_id")
            }

            // Step 2: Register custom voice_id
            let minimaxVoiceId = "dshv\(safeSlug.replacingOccurrences(of: "_", with: "").prefix(20))"
            var cloneReq = URLRequest(url: cloneURL)
            cloneReq.httpMethod = "POST"
            cloneReq.timeoutInterval = 45
            cloneReq.setValue("application/json", forHTTPHeaderField: "Content-Type")
            cloneReq.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
            cloneReq.httpBody = try JSONSerialization.data(withJSONObject: [
                "file_id": fileId,
                "voice_id": minimaxVoiceId,
                "need_noise_reduction": true,
                "need_volume_normalization": true,
            ])
            let (cData, cResp) = try await session.data(for: cloneReq)
            guard let cHttp = cResp as? HTTPURLResponse, (200..<300).contains(cHttp.statusCode) else {
                throw ExpressiveTTSError.uploadFailed("MiniMax 克隆失败（HTTP \((cResp as? HTTPURLResponse)?.statusCode ?? 0)）：\(String(data: cData, encoding: .utf8) ?? "")")
            }
            if let cObj = try? JSONSerialization.jsonObject(with: cData) as? [String: Any],
               let baseResp = cObj["base_resp"] as? [String: Any],
               let code = baseResp["status_code"] as? Int, code != 0 {
                throw ExpressiveTTSError.uploadFailed((baseResp["status_msg"] as? String) ?? "status \(code)")
            }
            return minimaxVoiceId

        case .openAICompatible:
            // Attempt SiliconFlow/UNITTS-compatible `/uploads/audio/voice`; if server doesn't expose it, save voice with slug cleanly
            let root = OpenAIStreamParser.normalizeApiRoot(baseURL)
            guard let url = URL(string: root + "/uploads/audio/voice") else { return safeSlug }
            var req = URLRequest(url: url)
            req.httpMethod = "POST"
            req.timeoutInterval = 30
            req.setValue("application/json", forHTTPHeaderField: "Content-Type")
            if !token.isEmpty {
                req.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
            }
            req.httpBody = try JSONSerialization.data(withJSONObject: [
                "model": model,
                "customName": safeSlug,
                "audio": "data:\(mimeType);base64,\(audioData.base64EncodedString())",
                "text": transcript,
            ])
            if let (data, resp) = try? await session.data(for: req),
               let http = resp as? HTTPURLResponse, (200..<300).contains(http.statusCode),
               let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
               let uri = (obj["uri"] as? String) ?? (obj["voice_id"] as? String) ?? (obj["id"] as? String), !uri.isEmpty {
                return uri
            }
            return safeSlug
        }
    }

    private func postAudioRequest(
        url: URL,
        token: String,
        body: [String: Any],
        extraHeaders: [String: String] = [:]
    ) async throws -> Data {
        var req = URLRequest(url: url)
        req.httpMethod = "POST"
        req.timeoutInterval = 25
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        if !token.isEmpty {
            req.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
        }
        for (k, v) in extraHeaders {
            req.setValue(v, forHTTPHeaderField: k)
        }
        req.httpBody = try JSONSerialization.data(withJSONObject: body)
        let (data, response) = try await session.data(for: req)
        guard let http = response as? HTTPURLResponse else { throw URLError(.badServerResponse) }
        guard (200..<300).contains(http.statusCode) else {
            throw ExpressiveTTSError.httpStatus(http.statusCode, String(data: data, encoding: .utf8) ?? "")
        }
        try validateAudio(data, http)
        return data
    }

    /// Sends a prepared TTS request, retrying once after a short back-off on HTTP 429 (plan concurrency limit),
    /// which can happen when several Live Voice sentences are synthesized in parallel.
    private func sendWithRateLimitRetry(_ request: URLRequest) async throws -> Data {
        var attempt = 0
        while true {
            let (data, response) = try await session.data(for: request)
            guard let http = response as? HTTPURLResponse else { throw URLError(.badServerResponse) }
            if http.statusCode == 429 && attempt < 2 {
                attempt += 1
                try await Task.sleep(for: .milliseconds(280 * attempt))
                continue
            }
            guard (200..<300).contains(http.statusCode) else {
                throw ExpressiveTTSError.httpStatus(http.statusCode, String(data: data, encoding: .utf8) ?? "")
            }
            try validateAudio(data, http)
            return data
        }
    }

    /// Generates an ASCII-safe voice slug (`^[a-zA-Z0-9_-]{4,48}$`) compatible with SiliconFlow & MiniMax APIs
    /// even when the user's display name is in Chinese/Japanese/Korean.
    public static func sanitizedVoiceSlug(from displayName: String) -> String {
        let ascii = displayName.unicodeScalars.filter {
            ($0.value >= 48 && $0.value <= 57) || ($0.value >= 65 && $0.value <= 90) || ($0.value >= 97 && $0.value <= 122) || $0 == "_" || $0 == "-"
        }
        let stem = String(String.UnicodeScalarView(ascii)).prefix(24)
        let suffix = String(UUID().uuidString.replacingOccurrences(of: "-", with: "").prefix(8)).lowercased()
        return stem.isEmpty ? "dsh_voice_\(suffix)" : "dsh_\(stem)_\(suffix)"
    }

    private static func buildMultipartBody(
        boundary: String,
        fields: [(String, String)],
        fileFieldName: String,
        fileName: String,
        mimeType: String,
        fileData: Data
    ) -> Data {
        func clean(_ value: String) -> String {
            value.components(separatedBy: CharacterSet(charactersIn: "\r\n\"")).joined()
        }
        var body = Data()
        for (name, value) in fields {
            body.append(Data("--\(boundary)\r\n".utf8))
            body.append(Data("Content-Disposition: form-data; name=\"\(clean(name))\"\r\n\r\n".utf8))
            body.append(Data("\(value)\r\n".utf8))
        }
        body.append(Data("--\(boundary)\r\n".utf8))
        body.append(Data("Content-Disposition: form-data; name=\"\(clean(fileFieldName))\"; filename=\"\(clean(fileName))\"\r\n".utf8))
        body.append(Data("Content-Type: \(clean(mimeType))\r\n\r\n".utf8))
        body.append(fileData)
        body.append(Data("\r\n--\(boundary)--\r\n".utf8))
        return body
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

/// Zero-dependency compact MessagePack encoder for Fish Audio / self-hosted `fish-speech` inline zero-shot TTS (`references`).
public enum MiniMsgPack {
    public static func encodeFishInlineTTS(
        text: String,
        referenceAudio: Data,
        referenceText: String,
        format: String = "mp3",
        sampleRate: Int? = nil,
        latency: String = "balanced",
        speed: Double = 1.0,
        normalize: Bool = true,
        temperature: Double = 0.75
    ) -> Data {
        var out = Data()
        // Root map: text, format, latency, normalize, temperature, prosody, references (+ optional sample_rate)
        out.append(sampleRate == nil ? 0x87 : 0x88)
        appendString("text", to: &out)
        appendString(text, to: &out)
        appendString("format", to: &out)
        appendString(format, to: &out)
        if let sampleRate {
            appendString("sample_rate", to: &out)
            appendUInt32(UInt32(max(0, sampleRate)), to: &out)
        }
        appendString("latency", to: &out)
        appendString(latency, to: &out)
        appendString("normalize", to: &out)
        out.append(normalize ? 0xC3 : 0xC2)
        appendString("temperature", to: &out)
        appendFloat64(temperature, to: &out)
        appendString("prosody", to: &out)
        out.append(0x82) // map(2): speed, volume
        appendString("speed", to: &out)
        appendFloat64(speed, to: &out)
        appendString("volume", to: &out)
        out.append(0x00) // fixint 0
        appendString("references", to: &out)
        out.append(0x91) // array(1)
        out.append(0x82) // map(2): audio, text
        appendString("audio", to: &out)
        appendBinary(referenceAudio, to: &out)
        appendString("text", to: &out)
        appendString(referenceText, to: &out)
        return out
    }

    private static func appendString(_ s: String, to out: inout Data) {
        let bytes = Data(s.utf8)
        let len = bytes.count
        if len <= 31 {
            out.append(UInt8(0xA0 | len))
        } else if len <= 0xFF {
            out.append(0xD9)
            out.append(UInt8(len))
        } else if len <= 0xFFFF {
            out.append(0xDA)
            var be = UInt16(len).bigEndian
            out.append(Data(bytes: &be, count: 2))
        } else {
            out.append(0xDB)
            var be = UInt32(len).bigEndian
            out.append(Data(bytes: &be, count: 4))
        }
        out.append(bytes)
    }

    private static func appendBinary(_ data: Data, to out: inout Data) {
        let len = data.count
        if len <= 0xFF {
            out.append(0xC4)
            out.append(UInt8(len))
        } else if len <= 0xFFFF {
            out.append(0xC5)
            var be = UInt16(len).bigEndian
            out.append(Data(bytes: &be, count: 2))
        } else {
            out.append(0xC6)
            var be = UInt32(len).bigEndian
            out.append(Data(bytes: &be, count: 4))
        }
        out.append(data)
    }

    private static func appendFloat64(_ value: Double, to out: inout Data) {
        out.append(0xCB)
        var bits = value.bitPattern.bigEndian
        out.append(Data(bytes: &bits, count: 8))
    }

    private static func appendUInt32(_ value: UInt32, to out: inout Data) {
        out.append(0xCE)
        var be = value.bigEndian
        out.append(Data(bytes: &be, count: 4))
    }
}
