import Foundation

/// Supported TTS synthesis backends for Real-Time Live Voice mode.
/// Prioritizes true on-device neural TTS & zero-shot cloning (Sherpa-ONNX Kokoro/ZipVoice + OmniVoice Metal GPU),
/// complemented by cloud / self-hosted expressive APIs and an always-ready iOS system fallback.
public enum TTSEngineKind: String, Codable, Sendable, CaseIterable, Identifiable {
    case onDeviceKokoro = "ondevice_kokoro"
    case onDeviceZipVoice = "ondevice_zipvoice"
    case onDeviceOmniVoice = "ondevice_omnivoice"
    case siliconFlow = "siliconflow"
    case fishAudio = "fish_audio"
    case minimax = "minimax"
    case openAICompatible = "openai_compatible"
    case system = "system"

    public var id: String { rawValue }

    public var isOnDevice: Bool {
        switch self {
        case .onDeviceKokoro, .onDeviceZipVoice, .onDeviceOmniVoice: return true
        default: return false
        }
    }

    public var isCloudOrSelfHosted: Bool {
        !isOnDevice && self != .system
    }

    public var displayNameZh: String {
        switch self {
        case .onDeviceKokoro: return "本机离线 · Kokoro 中英 103 音色（免 Key）"
        case .onDeviceZipVoice: return "本机离线 · ZipVoice 中英克隆（免 Key）"
        case .onDeviceOmniVoice: return "本机离线 · OmniVoice Metal 旗舰（免 Key）"
        case .siliconFlow: return "云端 · 硅基流动 CosyVoice2 / IndexTTS2"
        case .fishAudio: return "云端/自建 · Fish Audio / Fish Speech"
        case .minimax: return "云端 · MiniMax Speech（海螺）"
        case .openAICompatible: return "云端/自建 · OpenAI 兼容 / 开源 TTS"
        case .system: return "系统原生（兜底）"
        }
    }

    public var shortLabelZh: String {
        switch self {
        case .onDeviceKokoro: return "本机 Kokoro"
        case .onDeviceZipVoice: return "本机 ZipVoice 克隆"
        case .onDeviceOmniVoice: return "本机 OmniVoice Metal"
        case .siliconFlow: return "硅基流动 CosyVoice2"
        case .fishAudio: return "Fish Speech"
        case .minimax: return "MiniMax Speech"
        case .openAICompatible: return "OpenAI / 自建 TTS"
        case .system: return "系统原生"
        }
    }

    public var descriptionZh: String {
        switch self {
        case .onDeviceKokoro:
            return "基于 sherpa-onnx 在 iPhone 本地纯离线运行，仅 177 MB、内置 103 个自然中英神经音色，免 API Key、极速响应。"
        case .onDeviceZipVoice:
            return "基于 sherpa-onnx + k2-fsa/ZipVoice（Apache-2.0），仅 187 MB，直接上传 MP3/WAV 或录音即可在手机本地纯离线零样本克隆中英声音。"
        case .onDeviceOmniVoice:
            return "基于 omnivoice.cpp + Apple Metal GPU 硬件加速，646 语种旗舰级真人情感，支持上传 MP3/WAV 秒级高拟真克隆与文字描述「捏声音」。"
        case .siliconFlow:
            return "国内直连极快、价格极低；原生支持 CosyVoice2 / IndexTTS2 上传参考音频永久克隆音色。"
        case .fishAudio:
            return "中英自然口语与呼吸感表现顶尖；兼容 Fish Audio 云端及 GitHub 开源 fish-speech 自建服务，支持上传参考音频克隆。"
        case .minimax:
            return "海螺 Speech-2.8 HD 等自定义模型，低延迟流式情感语音，支持 voice_clone 上传参考音频克隆。"
        case .openAICompatible:
            return "兼容 OpenAI gpt-4o-mini-tts（支持语气指令）以及自建 CosyVoice / Qwen3-TTS / IndexTTS2 / VoiceStudio 网关。"
        case .system:
            return "使用 iOS 内置语音引擎，免下载零配置，但情感表现力较弱（建议下载上方本机神经语音包以获得真人对话质感）。"
        }
    }

    public var defaultBaseURL: String {
        switch self {
        case .onDeviceKokoro, .onDeviceZipVoice, .onDeviceOmniVoice, .system: return ""
        case .siliconFlow: return "https://api.siliconflow.cn/v1"
        case .fishAudio: return "https://api.fish.audio"
        case .minimax: return "https://api.minimaxi.com/v1"
        case .openAICompatible: return "https://api.openai.com/v1"
        }
    }

    public var defaultModel: String {
        switch self {
        case .onDeviceKokoro: return "kokoro-zh-en-int8"
        case .onDeviceZipVoice: return "zipvoice-zh-en-int8"
        case .onDeviceOmniVoice: return "omnivoice-q4-metal"
        case .system: return "apple-neural"
        case .siliconFlow: return "FunAudioLLM/CosyVoice2-0.5B"
        case .fishAudio: return "s3-pro"
        case .minimax: return "speech-2.8-hd"
        case .openAICompatible: return "gpt-4o-mini-tts"
        }
    }

    public var recommendedModels: [String] {
        switch self {
        case .onDeviceKokoro, .onDeviceZipVoice, .onDeviceOmniVoice, .system: return []
        case .siliconFlow: return ["FunAudioLLM/CosyVoice2-0.5B", "IndexTeam/IndexTTS-2", "fnlp/MOSS-TTSD-v0.5"]
        case .fishAudio: return ["s3-pro", "s2.1-pro", "s3-pro-free"]
        case .minimax: return ["speech-2.8-hd", "speech-2.8-turbo"]
        case .openAICompatible: return ["gpt-4o-mini-tts", "tts-1", "cosyvoice2", "qwen3-tts"]
        }
    }

    public var supportsVoiceCloning: Bool {
        self != .system && self != .onDeviceKokoro
    }

    public var requiresApiKeyByDefault: Bool {
        isCloudOrSelfHosted
    }
}

/// Single downloadable file inside an on-device neural voice pack.
public struct OnDeviceVoiceModelFile: Identifiable, Codable, Sendable, Equatable, Hashable {
    public var id: String { relativePath }
    public let relativePath: String
    public let repoId: String
    public let remotePath: String
    public let directURL: String?
    public let bundledResourceName: String?
    public let approxBytes: Int64

    public init(
        relativePath: String,
        repoId: String = "",
        remotePath: String = "",
        directURL: String? = nil,
        bundledResourceName: String? = nil,
        approxBytes: Int64 = 0
    ) {
        self.relativePath = relativePath
        self.repoId = repoId
        self.remotePath = remotePath.isEmpty ? relativePath : remotePath
        self.directURL = directURL
        self.bundledResourceName = bundledResourceName
        self.approxBytes = approxBytes
    }

    public func resolvedURL(source: ModelDownloadSource) -> URL? {
        if let directURL, !directURL.isEmpty {
            return URL(string: directURL)
        }
        guard !repoId.isEmpty else { return nil }
        let host: String = switch source {
        case .huggingFace: "https://huggingface.co"
        case .hfMirror, .modelScope: "https://hf-mirror.com"
        }
        let encodedPath = remotePath
            .split(separator: "/")
            .map { String($0).addingPercentEncoding(withAllowedCharacters: .urlPathAllowed) ?? String($0) }
            .joined(separator: "/")
        return URL(string: "\(host)/\(repoId)/resolve/main/\(encodedPath)")
    }
}

/// Downloadable on-device neural TTS / voice-cloning model pack (Sherpa-ONNX Kokoro, ZipVoice, OmniVoice GGUF Metal).
public struct OnDeviceVoiceModelPack: Identifiable, Sendable, Equatable {
    public let id: String
    public let name: String
    public let subtitleZh: String
    public let engine: TTSEngineKind
    public let sizeLabel: String
    public let totalBytes: Int64
    public let minRamGB: Int
    public let supportsCloning: Bool
    public let supportsVoiceDesign: Bool
    public let licenseId: String
    public let requiresNonCommercialConsent: Bool
    /// True for speech-recognition (ASR) packs such as SenseVoice so downloading them never mutates the user's TTS engine.
    public let isASRPack: Bool
    public let files: [OnDeviceVoiceModelFile]

    public init(
        id: String,
        name: String,
        subtitleZh: String,
        engine: TTSEngineKind,
        sizeLabel: String,
        totalBytes: Int64,
        minRamGB: Int,
        supportsCloning: Bool,
        supportsVoiceDesign: Bool,
        licenseId: String,
        requiresNonCommercialConsent: Bool,
        isASRPack: Bool = false,
        files: [OnDeviceVoiceModelFile]
    ) {
        self.id = id
        self.name = name
        self.subtitleZh = subtitleZh
        self.engine = engine
        self.sizeLabel = sizeLabel
        self.totalBytes = totalBytes
        self.minRamGB = minRamGB
        self.supportsCloning = supportsCloning
        self.supportsVoiceDesign = supportsVoiceDesign
        self.licenseId = licenseId
        self.requiresNonCommercialConsent = requiresNonCommercialConsent
        self.isASRPack = isASRPack
        self.files = files
    }

    /// Verifies every file in the pack exists on disk, meets at least 90% of expected manifest bytes (for large model files),
    /// and starts with the `GGUF` magic header when `.gguf`.
    public func meetsIntegrityCheck(at directoryURL: URL) -> Bool {
        let fm = FileManager.default
        return files.allSatisfy { file in
            let fileURL = directoryURL.appendingPathComponent(file.relativePath)
            guard let attrs = try? fm.attributesOfItem(atPath: fileURL.path),
                  let sizeNum = attrs[.size] as? NSNumber else { return false }
            let size = sizeNum.int64Value
            guard size > 0 else { return false }
            if file.approxBytes >= 100_000 {
                let minExpected = Int64(Double(file.approxBytes) * 0.90)
                guard size >= minExpected else { return false }
            }
            if file.relativePath.lowercased().hasSuffix(".gguf") {
                return GGUFIntegrityValidator.hasValidGGUFHeader(at: fileURL)
            }
            return true
        }
    }
}

public enum OnDeviceVoiceModelCatalog {
    private static let kokoroRepo = "csukuangfj/kokoro-int8-multi-lang-v1_1"
    private static let zipVoiceRepo = "k2-fsa/ZipVoice"
    private static let omniVoiceRepo = "Serveurperso/OmniVoice-GGUF"

    private static let espeakCoreFiles: [OnDeviceVoiceModelFile] = [
        .init(relativePath: "espeak-ng-data/phondata", repoId: kokoroRepo, approxBytes: 550_424),
        .init(relativePath: "espeak-ng-data/phonindex", repoId: kokoroRepo, approxBytes: 39_074),
        .init(relativePath: "espeak-ng-data/phontab", repoId: kokoroRepo, approxBytes: 55_796),
        .init(relativePath: "espeak-ng-data/intonations", repoId: kokoroRepo, approxBytes: 2_040),
        .init(relativePath: "espeak-ng-data/en_dict", repoId: kokoroRepo, approxBytes: 166_944),
        .init(relativePath: "espeak-ng-data/cmn_dict", repoId: kokoroRepo, approxBytes: 1_560_000),
        .init(relativePath: "espeak-ng-data/lang/gmw/en", repoId: kokoroRepo, approxBytes: 140),
        .init(relativePath: "espeak-ng-data/lang/gmw/en-US", repoId: kokoroRepo, approxBytes: 257),
    ]

    public static let kokoroZhEn = OnDeviceVoiceModelPack(
        id: "kokoro-zh-en-int8",
        name: "Kokoro 中英 103 音色",
        subtitleZh: "177 MB · 极速自然中英神经人声 · 100 名中文播音员 + 3 英语声线 · 开箱告别机械音",
        engine: .onDeviceKokoro,
        sizeLabel: "177 MB",
        totalBytes: 178_750_000,
        minRamGB: 3,
        supportsCloning: false,
        supportsVoiceDesign: false,
        licenseId: "Apache-2.0",
        requiresNonCommercialConsent: false,
        files: [
            .init(relativePath: "model.int8.onnx", repoId: kokoroRepo, approxBytes: 114_299_010),
            .init(relativePath: "voices.bin", repoId: kokoroRepo, approxBytes: 53_790_720),
            .init(relativePath: "tokens.txt", repoId: kokoroRepo, approxBytes: 1_111),
            .init(relativePath: "lexicon-us-en.txt", repoId: kokoroRepo, approxBytes: 5_956_885),
            .init(relativePath: "lexicon-zh.txt", repoId: kokoroRepo, approxBytes: 2_119_465),
            .init(relativePath: "date-zh.fst", repoId: kokoroRepo, approxBytes: 59_154),
            .init(relativePath: "number-zh.fst", repoId: kokoroRepo, approxBytes: 64_482),
            .init(relativePath: "phone-zh.fst", repoId: kokoroRepo, approxBytes: 88_630),
        ] + espeakCoreFiles
    )

    public static let zipVoiceZhEn = OnDeviceVoiceModelPack(
        id: "zipvoice-zh-en-int8",
        name: "ZipVoice 中英零样本克隆",
        subtitleZh: "187 MB · 上传 MP3/WAV/M4A 离线秒级克隆任意中英音色 · Apache-2.0",
        engine: .onDeviceZipVoice,
        sizeLabel: "187 MB",
        totalBytes: 187_000_000,
        minRamGB: 3,
        supportsCloning: true,
        supportsVoiceDesign: false,
        licenseId: "Apache-2.0",
        requiresNonCommercialConsent: false,
        files: [
            .init(relativePath: "text_encoder_int8.onnx", repoId: zipVoiceRepo, remotePath: "zipvoice_distill/text_encoder_int8.onnx", approxBytes: 5_570_211),
            .init(relativePath: "fm_decoder_int8.onnx", repoId: zipVoiceRepo, remotePath: "zipvoice_distill/fm_decoder_int8.onnx", approxBytes: 124_657_100),
            .init(relativePath: "tokens.txt", repoId: zipVoiceRepo, remotePath: "zipvoice_distill/tokens.txt", approxBytes: 2_570),
            .init(relativePath: "vocos_24khz.onnx", directURL: "https://github.com/k2-fsa/sherpa-onnx/releases/download/vocoder-models/vocos_24khz.onnx", approxBytes: 54_157_409),
            .init(relativePath: "lexicon.txt", bundledResourceName: "zipvoice-lexicon.txt", approxBytes: 1_727_147),
        ] + espeakCoreFiles
    )

    public static let omniVoiceQ4 = OnDeviceVoiceModelPack(
        id: "omnivoice-q4-metal",
        name: "OmniVoice Q4 · Metal GPU",
        subtitleZh: "659 MB · Apple Metal GPU 硬件加速 · 646 语种超拟真克隆 + 文字捏声音 + 情感表达",
        engine: .onDeviceOmniVoice,
        sizeLabel: "659 MB",
        totalBytes: 659_959_328,
        minRamGB: 6,
        supportsCloning: true,
        supportsVoiceDesign: true,
        licenseId: "CC-BY-NC-4.0 (非商用)",
        requiresNonCommercialConsent: true,
        files: [
            .init(relativePath: "omnivoice-base-Q4_K_M.gguf", repoId: omniVoiceRepo, approxBytes: 407_485_216),
            .init(relativePath: "omnivoice-tokenizer-Q4_K_M.gguf", repoId: omniVoiceRepo, approxBytes: 252_474_112),
        ]
    )

    public static let omniVoiceQ8 = OnDeviceVoiceModelPack(
        id: "omnivoice-q8-metal",
        name: "OmniVoice Q8 · Metal 最高音质",
        subtitleZh: "1.39 GB · Q8 + F32 无损声码器 · 推荐 8GB+ 内存 iPhone 旗舰真人级体验",
        engine: .onDeviceOmniVoice,
        sizeLabel: "1.39 GB",
        totalBytes: 1_390_695_712,
        minRamGB: 8,
        supportsCloning: true,
        supportsVoiceDesign: true,
        licenseId: "CC-BY-NC-4.0 (非商用)",
        requiresNonCommercialConsent: true,
        files: [
            .init(relativePath: "omnivoice-base-Q8_0.gguf", repoId: omniVoiceRepo, approxBytes: 656_395_008),
            .init(relativePath: "omnivoice-tokenizer-F32.gguf", repoId: omniVoiceRepo, approxBytes: 734_300_704),
        ]
    )

    private static let senseVoiceRepo = "csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17"

    /// Offline 5-language (ZH / EN / JA / KO / Cantonese) CTC speech recognition pack powered by official FunAudioLLM SenseVoiceSmall.
    /// Enables GPT-4o / Gemini Live style zero-switch multilingual voice recognition + far-field high sensitivity.
    public static let senseVoiceMultilingualASR = OnDeviceVoiceModelPack(
        id: "sensevoice-multilingual-int8",
        name: "SenseVoice 五语种离线听写",
        subtitleZh: "228 MB · 官方多语种模型 · 中/英/日/韩/粤自动秒辨 · 远场高灵敏度收音 · MIT",
        engine: .system,
        sizeLabel: "228 MB",
        totalBytes: 239_549_735,
        minRamGB: 3,
        supportsCloning: false,
        supportsVoiceDesign: false,
        licenseId: "MIT",
        requiresNonCommercialConsent: false,
        isASRPack: true,
        files: [
            .init(relativePath: "model.int8.onnx", repoId: senseVoiceRepo, approxBytes: 239_233_841),
            .init(relativePath: "tokens.txt", repoId: senseVoiceRepo, approxBytes: 315_894),
        ]
    )

    /// TTS synthesis model packs displayed in the voice engine selector.
    public static let all: [OnDeviceVoiceModelPack] = [
        kokoroZhEn,
        zipVoiceZhEn,
        omniVoiceQ4,
        omniVoiceQ8,
    ]

    /// All installable on-device voice & ASR packs (TTS packs + SenseVoice multilingual ASR).
    public static let allInstallable: [OnDeviceVoiceModelPack] = all + [senseVoiceMultilingualASR]

    public static func pack(id: String) -> OnDeviceVoiceModelPack? {
        allInstallable.first(where: { $0.id == id })
    }
}

/// Conversational speaking persona applied to both the Live Voice LLM prompt and emotional TTS cues.
public enum VoicePersonaStyle: String, Codable, Sendable, CaseIterable, Identifiable {
    case warm
    case playful
    case concise
    case gentle

    public var id: String { rawValue }

    public var labelZh: String {
        switch self {
        case .warm: return "自然亲切"
        case .playful: return "轻松幽默"
        case .concise: return "沉稳干练"
        case .gentle: return "温柔治愈"
        }
    }

    public var subtitleZh: String {
        switch self {
        case .warm: return "像熟络的朋友实时语音聊天，有情绪温度"
        case .playful: return "轻快活泼、带点笑意与机智接梗"
        case .concise: return "播客主播质感，利落直接、重点先行"
        case .gentle: return "细腻舒缓、耐心温柔的陪伴感"
        }
    }

    public var iconName: String {
        switch self {
        case .warm: return "sun.max.fill"
        case .playful: return "sparkles"
        case .concise: return "bolt.fill"
        case .gentle: return "moon.stars.fill"
        }
    }

    public var llmStyleInstruction: String {
        switch self {
        case .warm:
            return "Speak like a warm, genuine close friend on a real phone call. Use natural conversational phrasing and subtle human transitions (like '好呀', '嗯我看看', 'Sure', 'Got it') without sounding robotic."
        case .playful:
            return "Speak in an upbeat, witty, relaxed conversational tone with light warmth and playful energy, while still answering accurately and immediately."
        case .concise:
            return "Speak like a sharp, calm, studio-grade voice assistant: clear, composed, zero fluff, delivering the sharpest insight right away."
        case .gentle:
            return "Speak with a soft, patient, comforting warmth—unhurried, empathetic, and reassuring like a late-night companion."
        }
    }

    public var ttsStyleInstruction: String {
        switch self {
        case .warm:
            return "Speak in a warm, natural, friendly conversational tone like a real human friend talking on the phone, with natural breathing and gentle pitch variation."
        case .playful:
            return "Speak in a lively, cheerful, upbeat conversational tone with light smiling inflection and natural pacing."
        case .concise:
            return "Speak in a calm, confident, crisp studio voice with clear articulation and steady pacing."
        case .gentle:
            return "Speak softly and warmly in a soothing, comforting, unhurried tone with gentle emotional resonance."
        }
    }

    public var minimaxEmotion: String {
        switch self {
        case .warm: return "happy"
        case .playful: return "happy"
        case .concise: return "neutral"
        case .gentle: return "calm"
        }
    }

    public func previewSentence(in lang: AppLanguagePreference) -> String {
        switch L10n.resolve(lang) {
        case .en:
            switch self {
            case .warm: return "Hey there! I'm right here with you—what's on your mind today?"
            case .playful: return "Ooh, sounds fun! Tell me what we're cooking up right now."
            case .concise: return "Ready when you are. Give me the question and I'll get straight to the point."
            case .gentle: return "Take your time, I'm listening quietly whenever you feel like talking."
            }
        case .ja:
            return "こんにちは！いつでも話しかけてくださいね、今日はどんなことをお手伝いしましょうか？"
        case .ko:
            return "안녕하세요! 편하게 말씀해 주세요, 지금 어떤 이야기를 나눠볼까요?"
        case .es:
            return "¡Hola! Aquí estoy contigo, cuéntame en qué te puedo ayudar hoy."
        case .fr:
            return "Salut ! Je suis là avec toi, dis-moi de quoi tu as envie de parler aujourd'hui."
        case .zhHant:
            return "嗨，我就在這兒呢！今天想聊點什麼，直接說就好。"
        case .zhHans:
            switch self {
            case .warm: return "嗨，我就在这儿呢！今天想聊点什么，或者有什么事要我帮忙，直接说就好。"
            case .playful: return "哈哈，来啦！说吧，今天咱们准备整点什么有意思的？"
            case .concise: return "已就绪，你直接说问题，我第一时间给你最核心的答案。"
            case .gentle: return "别着急，慢慢说就好，我一直都在认真听着呢。"
            }
        }
    }
}

/// Visual gradient orb palette for ChatGPT / Gemini-style voice cards.
public enum VoiceOrbPalette: String, Codable, Sendable, CaseIterable, Identifiable {
    case sapphire
    case emerald
    case amber
    case violet
    case rose
    case aurora

    public var id: String { rawValue }

    public var colorsHex: (UInt32, UInt32, UInt32) {
        switch self {
        case .sapphire: return (0x38BDF8, 0x2563EB, 0x6366F1)
        case .emerald: return (0x34D399, 0x059669, 0x0EA5E9)
        case .amber: return (0xFBBF24, 0xF97316, 0xEC4899)
        case .violet: return (0xA78BFA, 0x6366F1, 0x3B82F6)
        case .rose: return (0xFB7185, 0xEC4899, 0xA855F7)
        case .aurora: return (0x2DD4BF, 0x38BDF8, 0x818CF8)
        }
    }
}

/// Model auto-routing mode used exclusively during Real-Time Live Voice sessions.
public enum LiveVoiceRoutingMode: String, Codable, Sendable, CaseIterable, Identifiable {
    case autoFastestFlash
    case pinnedModel
    case followActiveChat

    public var id: String { rawValue }

    public var labelZh: String {
        switch self {
        case .autoFastestFlash: return "自动优选最快 Flash"
        case .pinnedModel: return "指定固定语音模型"
        case .followActiveChat: return "跟随主界面当前模型"
        }
    }
}

/// A selectable voice preset or user-cloned custom voice profile stored in the voice gallery.
public struct VoiceProfile: Identifiable, Codable, Sendable, Equatable, Hashable {
    public let id: String
    public var name: String
    public var subtitle: String
    public var isCustom: Bool
    public var orbPalette: VoiceOrbPalette
    public var languageTag: String
    public var recommendedPersona: VoicePersonaStyle
    public var siliconFlowVoiceId: String
    public var fishReferenceId: String
    public var minimaxVoiceId: String
    public var openAIVoiceId: String
    public var systemVoiceHint: String
    /// Built-in Kokoro Multi-Lang v1.1 speaker index (0=af_maple, 3=zf_001, 4=zf_002, 5=zf_003, 58=zm_009, 59=zm_010).
    public var kokoroSpeakerId: Int
    /// Natural-language Voice Design / style traits for OmniVoice Metal when no reference audio is attached.
    public var omniVoiceInstruct: String
    /// Relative filename inside `Documents/dsh-voices/<id>/` for custom cloned reference audio.
    public var referenceAudioFileName: String?
    /// Spoken transcript matching the uploaded/recorded reference audio (dramatically improves CosyVoice2/ZipVoice/OmniVoice fidelity).
    public var referenceTranscript: String?
    public var referenceDurationSeconds: Double?
    /// Per-engine registered remote voice IDs (keyed by `TTSEngineKind.rawValue`).
    public var remoteVoiceIdsByEngine: [String: String]
    public var createdAt: Date

    public init(
        id: String = UUID().uuidString,
        name: String,
        subtitle: String,
        isCustom: Bool = false,
        orbPalette: VoiceOrbPalette = .sapphire,
        languageTag: String = "zh-CN",
        recommendedPersona: VoicePersonaStyle = .warm,
        siliconFlowVoiceId: String = "FunAudioLLM/CosyVoice2-0.5B:claire",
        fishReferenceId: String = "",
        minimaxVoiceId: String = "female-shaonv",
        openAIVoiceId: String = "coral",
        systemVoiceHint: String = "zh-CN",
        kokoroSpeakerId: Int = 3,
        omniVoiceInstruct: String = "female, young adult, moderate pitch",
        referenceAudioFileName: String? = nil,
        referenceTranscript: String? = nil,
        referenceDurationSeconds: Double? = nil,
        remoteVoiceIdsByEngine: [String: String] = [:],
        createdAt: Date = Date()
    ) {
        self.id = id
        self.name = name
        self.subtitle = subtitle
        self.isCustom = isCustom
        self.orbPalette = orbPalette
        self.languageTag = languageTag
        self.recommendedPersona = recommendedPersona
        self.siliconFlowVoiceId = siliconFlowVoiceId
        self.fishReferenceId = fishReferenceId
        self.minimaxVoiceId = minimaxVoiceId
        self.openAIVoiceId = openAIVoiceId
        self.systemVoiceHint = systemVoiceHint
        self.kokoroSpeakerId = kokoroSpeakerId
        self.omniVoiceInstruct = omniVoiceInstruct
        self.referenceAudioFileName = referenceAudioFileName
        self.referenceTranscript = referenceTranscript
        self.referenceDurationSeconds = referenceDurationSeconds
        self.remoteVoiceIdsByEngine = remoteVoiceIdsByEngine
        self.createdAt = createdAt
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id)
        name = try c.decode(String.self, forKey: .name)
        subtitle = try c.decodeIfPresent(String.self, forKey: .subtitle) ?? ""
        isCustom = try c.decodeIfPresent(Bool.self, forKey: .isCustom) ?? false
        orbPalette = try c.decodeIfPresent(VoiceOrbPalette.self, forKey: .orbPalette) ?? .sapphire
        languageTag = try c.decodeIfPresent(String.self, forKey: .languageTag) ?? "zh-CN"
        recommendedPersona = try c.decodeIfPresent(VoicePersonaStyle.self, forKey: .recommendedPersona) ?? .warm
        siliconFlowVoiceId = try c.decodeIfPresent(String.self, forKey: .siliconFlowVoiceId) ?? "FunAudioLLM/CosyVoice2-0.5B:claire"
        fishReferenceId = try c.decodeIfPresent(String.self, forKey: .fishReferenceId) ?? ""
        minimaxVoiceId = try c.decodeIfPresent(String.self, forKey: .minimaxVoiceId) ?? "female-shaonv"
        openAIVoiceId = try c.decodeIfPresent(String.self, forKey: .openAIVoiceId) ?? "coral"
        systemVoiceHint = try c.decodeIfPresent(String.self, forKey: .systemVoiceHint) ?? "zh-CN"
        kokoroSpeakerId = try c.decodeIfPresent(Int.self, forKey: .kokoroSpeakerId) ?? 3
        omniVoiceInstruct = try c.decodeIfPresent(String.self, forKey: .omniVoiceInstruct) ?? "female, young adult, moderate pitch"
        referenceAudioFileName = try c.decodeIfPresent(String.self, forKey: .referenceAudioFileName)
        referenceTranscript = try c.decodeIfPresent(String.self, forKey: .referenceTranscript)
        referenceDurationSeconds = try c.decodeIfPresent(Double.self, forKey: .referenceDurationSeconds)
        remoteVoiceIdsByEngine = try c.decodeIfPresent([String: String].self, forKey: .remoteVoiceIdsByEngine) ?? [:]
        createdAt = try c.decodeIfPresent(Date.self, forKey: .createdAt) ?? Date()
    }

    /// Resolves the concrete remote voice ID for a given engine, prioritizing uploaded custom clone registrations.
    public func resolvedVoiceId(for engine: TTSEngineKind, modelId: String = "") -> String {
        if let cloned = remoteVoiceIdsByEngine[engine.rawValue], !cloned.isEmpty {
            return cloned
        }
        switch engine {
        case .onDeviceKokoro:
            return String(kokoroSpeakerId)
        case .onDeviceZipVoice, .onDeviceOmniVoice:
            return referenceAudioFileName ?? omniVoiceInstruct
        case .system:
            return systemVoiceHint
        case .siliconFlow:
            let base = siliconFlowVoiceId
            // If user picked another SiliconFlow TTS model (e.g. IndexTTS-2), swap model prefix cleanly for built-in presets
            if !isCustom, !modelId.isEmpty, let colonIdx = base.firstIndex(of: ":") {
                let speaker = String(base[base.index(after: colonIdx)...])
                return "\(modelId):\(speaker)"
            }
            return base
        case .fishAudio:
            return fishReferenceId
        case .minimax:
            return minimaxVoiceId
        case .openAICompatible:
            return openAIVoiceId
        }
    }

    public static let builtInPresets: [VoiceProfile] = [
        VoiceProfile(
            id: "preset-xinglan",
            name: "星澜",
            subtitle: "温暖亲切 · 朋友聊天感",
            orbPalette: .sapphire,
            languageTag: "zh-CN",
            recommendedPersona: .warm,
            siliconFlowVoiceId: "FunAudioLLM/CosyVoice2-0.5B:claire",
            fishReferenceId: "fbe02f8306fc4d3d915e9871722a39d5",
            minimaxVoiceId: "female-shaonv",
            openAIVoiceId: "coral",
            systemVoiceHint: "zh-CN",
            kokoroSpeakerId: 3,
            omniVoiceInstruct: "female, young adult, moderate pitch"
        ),
        VoiceProfile(
            id: "preset-chengyu",
            name: "澄宇",
            subtitle: "松弛磁性 · 低沉有质感",
            orbPalette: .emerald,
            languageTag: "zh-CN",
            recommendedPersona: .concise,
            siliconFlowVoiceId: "FunAudioLLM/CosyVoice2-0.5B:alex",
            fishReferenceId: "b4bdf5dc66004241a21ff2df165bf442",
            minimaxVoiceId: "male-qn-qingse",
            openAIVoiceId: "ash",
            systemVoiceHint: "zh-CN",
            kokoroSpeakerId: 58,
            omniVoiceInstruct: "male, young adult, low pitch"
        ),
        VoiceProfile(
            id: "preset-xiaoyue",
            name: "小悦",
            subtitle: "灵动元气 · 轻快带笑意",
            orbPalette: .amber,
            languageTag: "zh-CN",
            recommendedPersona: .playful,
            siliconFlowVoiceId: "FunAudioLLM/CosyVoice2-0.5B:bella",
            fishReferenceId: "5c353fdb312f4888836a9a5680099ef0",
            minimaxVoiceId: "female-tianmei",
            openAIVoiceId: "shimmer",
            systemVoiceHint: "zh-CN",
            kokoroSpeakerId: 4,
            omniVoiceInstruct: "female, teenager, high pitch"
        ),
        VoiceProfile(
            id: "preset-chenzhou",
            name: "沉舟",
            subtitle: "沉稳专业 · 播客主播感",
            orbPalette: .violet,
            languageTag: "zh-CN",
            recommendedPersona: .concise,
            siliconFlowVoiceId: "FunAudioLLM/CosyVoice2-0.5B:benjamin",
            fishReferenceId: "bbfff76fd7c74f35a04a33366574f2d6",
            minimaxVoiceId: "presenter_male",
            openAIVoiceId: "onyx",
            systemVoiceHint: "zh-CN",
            kokoroSpeakerId: 59,
            omniVoiceInstruct: "male, middle-aged, low pitch"
        ),
        VoiceProfile(
            id: "preset-qingqian",
            name: "清浅",
            subtitle: "温柔治愈 · 夜间陪伴感",
            orbPalette: .rose,
            languageTag: "zh-CN",
            recommendedPersona: .gentle,
            siliconFlowVoiceId: "FunAudioLLM/CosyVoice2-0.5B:anna",
            fishReferenceId: "faccba1a8ac54016bcfc02761285e67f",
            minimaxVoiceId: "female-yujie",
            openAIVoiceId: "sage",
            systemVoiceHint: "zh-CN",
            kokoroSpeakerId: 5,
            omniVoiceInstruct: "female, young adult, low pitch"
        ),
        VoiceProfile(
            id: "preset-nova",
            name: "Nova",
            subtitle: "双语自然 · 清晰流畅",
            orbPalette: .aurora,
            languageTag: "en-US",
            recommendedPersona: .warm,
            siliconFlowVoiceId: "FunAudioLLM/CosyVoice2-0.5B:diana",
            fishReferenceId: "933563129e564b19a115bedd57b7406a",
            minimaxVoiceId: "English_Graceful_Lady",
            openAIVoiceId: "nova",
            systemVoiceHint: "en-US",
            kokoroSpeakerId: 0,
            omniVoiceInstruct: "female, young adult, moderate pitch"
        ),
    ]
}

/// User-configurable voice barge-in sensitivity during Real-Time Live Voice playback.
public enum VoiceBargeInSensitivity: String, Codable, Sendable, CaseIterable, Identifiable {
    case standard
    case sensitive
    case tapOnly

    public var id: String { rawValue }

    public var labelZh: String {
        switch self {
        case .standard: return "标准防误触"
        case .sensitive: return "灵敏打断"
        case .tapOnly: return "仅点击打断"
        }
    }

    public var subtitleZh: String {
        switch self {
        case .standard: return "外放推荐 · 硬件消回声 + 降音比值校验，零自打断"
        case .sensitive: return "耳机推荐 · 轻声开口即可秒级插话"
        case .tapOnly: return "播报时暂停监听，仅点屏幕或麦克风按钮打断"
        }
    }
}

public enum VoiceTurnPace: String, Codable, Sendable, CaseIterable, Identifiable {
    case fast, standard, relaxed
    public var id: String { rawValue }
    public var labelZh: String {
        switch self { case .fast: "快速"; case .standard: "标准"; case .relaxed: "从容" }
    }
    public var silenceSeconds: Double {
        switch self { case .fast: 0.65; case .standard: 0.90; case .relaxed: 1.25 }
    }
}

public struct LiveVoiceSettings: Codable, Sendable, Equatable {
    public var engine: TTSEngineKind
    public var customBaseURL: String
    public var modelId: String
    /// Optional existing chat `ApiProviderProfile.id` whose API Key should be reused for TTS.
    public var reuseProviderId: String?
    public var selectedVoiceId: String
    public var customVoices: [VoiceProfile]
    public var personaStyle: VoicePersonaStyle
    public var speechRate: Double
    public var routingMode: LiveVoiceRoutingMode
    public var pinnedProviderId: String?
    public var pinnedModelId: String?
    /// Historical EWMA first-token latency (ms) keyed by `"\(providerId)::\(modelId)"`.
    public var ttftHistoryMs: [String: Int]
    public var autoFallbackToSystemVoice: Bool
    /// Explicit user acceptance for non-commercial on-device weights (e.g. OmniVoice GGUF CC-BY-NC-4.0).
    public var acceptedNonCommercialVoiceTerms: Bool
    /// Preferred downloaded OmniVoice GGUF pack (`omnivoice-q4-metal` or `omnivoice-q8-metal`).
    public var preferredOmniVoicePackId: String
    /// When true (Gemini-parity default), reveals spoken reply text word-by-word strictly synchronized to TTS playback progress.
    public var syncTextWithSpeech: Bool
    /// Subtle crystalline audio chimes on thinking start, live card ready, and session exit.
    public var playLiveChimes: Bool
    public var turnPace: VoiceTurnPace
    public var diagnosticsEnabled: Bool
    public var bargeInSensitivity: VoiceBargeInSensitivity

    public init(
        engine: TTSEngineKind = .onDeviceKokoro,
        customBaseURL: String = "",
        modelId: String = "",
        reuseProviderId: String? = nil,
        selectedVoiceId: String = VoiceProfile.builtInPresets[0].id,
        customVoices: [VoiceProfile] = [],
        personaStyle: VoicePersonaStyle = .warm,
        speechRate: Double = 1.04,
        routingMode: LiveVoiceRoutingMode = .autoFastestFlash,
        pinnedProviderId: String? = nil,
        pinnedModelId: String? = nil,
        ttftHistoryMs: [String: Int] = [:],
        autoFallbackToSystemVoice: Bool = true,
        acceptedNonCommercialVoiceTerms: Bool = false,
        preferredOmniVoicePackId: String = OnDeviceVoiceModelCatalog.omniVoiceQ4.id,
        syncTextWithSpeech: Bool = true,
        playLiveChimes: Bool = true,
        bargeInSensitivity: VoiceBargeInSensitivity = .standard,
        turnPace: VoiceTurnPace = .standard,
        diagnosticsEnabled: Bool = false
    ) {
        self.engine = engine
        self.customBaseURL = customBaseURL
        self.modelId = modelId
        self.reuseProviderId = reuseProviderId
        self.selectedVoiceId = selectedVoiceId
        self.customVoices = customVoices
        self.personaStyle = personaStyle
        self.speechRate = speechRate
        self.routingMode = routingMode
        self.pinnedProviderId = pinnedProviderId
        self.pinnedModelId = pinnedModelId
        self.ttftHistoryMs = ttftHistoryMs
        self.autoFallbackToSystemVoice = autoFallbackToSystemVoice
        self.acceptedNonCommercialVoiceTerms = acceptedNonCommercialVoiceTerms
        self.preferredOmniVoicePackId = preferredOmniVoicePackId
        self.syncTextWithSpeech = syncTextWithSpeech
        self.playLiveChimes = playLiveChimes
        self.turnPace = turnPace
        self.diagnosticsEnabled = diagnosticsEnabled
        self.bargeInSensitivity = bargeInSensitivity
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        engine = try c.decodeIfPresent(TTSEngineKind.self, forKey: .engine) ?? .onDeviceKokoro
        customBaseURL = try c.decodeIfPresent(String.self, forKey: .customBaseURL) ?? ""
        modelId = try c.decodeIfPresent(String.self, forKey: .modelId) ?? ""
        reuseProviderId = try c.decodeIfPresent(String.self, forKey: .reuseProviderId)
        selectedVoiceId = try c.decodeIfPresent(String.self, forKey: .selectedVoiceId) ?? VoiceProfile.builtInPresets[0].id
        customVoices = try c.decodeIfPresent([VoiceProfile].self, forKey: .customVoices) ?? []
        personaStyle = try c.decodeIfPresent(VoicePersonaStyle.self, forKey: .personaStyle) ?? .warm
        speechRate = try c.decodeIfPresent(Double.self, forKey: .speechRate) ?? 1.04
        routingMode = try c.decodeIfPresent(LiveVoiceRoutingMode.self, forKey: .routingMode) ?? .autoFastestFlash
        pinnedProviderId = try c.decodeIfPresent(String.self, forKey: .pinnedProviderId)
        pinnedModelId = try c.decodeIfPresent(String.self, forKey: .pinnedModelId)
        ttftHistoryMs = try c.decodeIfPresent([String: Int].self, forKey: .ttftHistoryMs) ?? [:]
        autoFallbackToSystemVoice = try c.decodeIfPresent(Bool.self, forKey: .autoFallbackToSystemVoice) ?? true
        acceptedNonCommercialVoiceTerms = try c.decodeIfPresent(Bool.self, forKey: .acceptedNonCommercialVoiceTerms) ?? false
        preferredOmniVoicePackId = try c.decodeIfPresent(String.self, forKey: .preferredOmniVoicePackId) ?? OnDeviceVoiceModelCatalog.omniVoiceQ4.id
        syncTextWithSpeech = try c.decodeIfPresent(Bool.self, forKey: .syncTextWithSpeech) ?? true
        playLiveChimes = try c.decodeIfPresent(Bool.self, forKey: .playLiveChimes) ?? true
        turnPace = try c.decodeIfPresent(VoiceTurnPace.self, forKey: .turnPace) ?? .standard
        diagnosticsEnabled = try c.decodeIfPresent(Bool.self, forKey: .diagnosticsEnabled) ?? false
        bargeInSensitivity = try c.decodeIfPresent(VoiceBargeInSensitivity.self, forKey: .bargeInSensitivity) ?? .standard
    }

    /// Custom cloned voices appear first so users can switch to their own voices with one tap.
    public var allVoices: [VoiceProfile] {
        customVoices + VoiceProfile.builtInPresets
    }

    public var activeVoice: VoiceProfile {
        allVoices.first(where: { $0.id == selectedVoiceId }) ?? VoiceProfile.builtInPresets[0]
    }

    public var effectiveBaseURL: String {
        let trimmed = customBaseURL.trimmingCharacters(in: .whitespacesAndNewlines)
        return trimmed.isEmpty ? engine.defaultBaseURL : trimmed
    }

    public var effectiveModel: String {
        let trimmed = modelId.trimmingCharacters(in: .whitespacesAndNewlines)
        return trimmed.isEmpty ? engine.defaultModel : trimmed
    }

    /// True when the selected engine supports context-adaptive emotional control driven by LLM inline `[bracket]` cues:
    /// - Fish Audio S2/S3: performs verbatim inline cues + sustained per-chunk carryover
    /// - MiniMax Speech: maps active chunk cue dynamically to `voice_setting.emotion` (cues stripped from text)
    /// - OpenAI/Qwen instruct TTS (`gpt-4o-mini-tts` / `instruct` / `qwen`): injects active chunk cue into `instructions` (cues stripped from text)
    public var supportsInlineEmotionCues: Bool {
        switch engine {
        case .fishAudio:
            return effectiveModel.lowercased() != "s1"
        case .minimax:
            return true
        case .openAICompatible:
            let lower = effectiveModel.lowercased()
            return lower.contains("gpt-4o-mini-tts") || lower.contains("instruct") || lower.contains("qwen")
        default:
            return false
        }
    }

    public static func latencyKey(providerId: String, modelId: String) -> String {
        "\(providerId)::\(modelId)"
    }

    /// Updates EWMA first-token latency (70% previous, 30% newest sample) for adaptive Flash routing.
    public mutating func recordTTFT(providerId: String, modelId: String, ms: Int) {
        let clamped = min(max(ms, 50), 30_000)
        let key = Self.latencyKey(providerId: providerId, modelId: modelId)
        if let prev = ttftHistoryMs[key] {
            ttftHistoryMs[key] = Int(Double(prev) * 0.7 + Double(clamped) * 0.3)
        } else {
            ttftHistoryMs[key] = clamped
        }
    }

    /// Builds a natural, low-latency spoken-conversation system prompt tailored to Real-Time Live Voice mode,
    /// enforcing ChatGPT / Gemini Live parity turn-by-turn language matching AND honoring explicit user reply-language rules
    /// (e.g. "我说中文，你说英文").
    public func buildLiveVoiceSystemPrompt(
        turnLanguage: LiveDetectedLanguage? = nil,
        isUserLocked: Bool = false
    ) -> String {
        let languageRule: String = {
            if let lang = turnLanguage {
                return lang.llmReplyDirective(isUserLocked: isUserLocked)
            }
            return "LANGUAGE RULE: Always prioritize any explicit reply language requested by the user (e.g. if they speak Chinese and ask you to reply in English, reply ONLY in English). Otherwise, match the exact language of the user's latest utterance (English -> English, Japanese -> Japanese, Korean -> Korean, Chinese -> Chinese)."
        }()
        let nowFmt = DateFormatter()
        nowFmt.dateFormat = "yyyy-MM-dd HH:mm (EEEE)"
        let currentLocalTimeStr = nowFmt.string(from: Date())
        return """
        \(languageRule)
        Current local date & time: \(currentLocalTimeStr).
        You are DSHarness Go in live real-time voice conversation mode (voice persona: \(activeVoice.name)).
        Baseline personality (always adapt your actual tone & emotion dynamically to the conversation context — never stay cheerful when the user is upset, serious, or correcting you): \(personaStyle.llmStyleInstruction)
        CRITICAL REAL-TIME VOICE RULES:
        - \(languageRule)
        - This is a live spoken phone-like conversation. Respond immediately without long internal deliberation or chain-of-thought.
        - Start with a crisp short opening clause (6 to 12 CJK characters or 4 to 8 English words) ending with a natural comma so speech playback begins instantaneously.
        - Give the direct answer in the very first sentence with zero robotic preamble.
        - Keep replies natural, human, and concise (typically 1 to 3 short spoken sentences, roughly 30 to 90 CJK characters or 25 to 60 English words) unless the user explicitly asks you to elaborate.
        - Speak numbers naturally in words when comfortable for TTS.
        - Output pure spoken prose only: NEVER use Markdown headings, bold/italic asterisks, bullet lists, numbered lists, tables, or code blocks.
        \(supportsInlineEmotionCues ? LiveEmotionCue.llmActingDirective : "- Never write stage directions, emotion tags or bracketed cues; express feelings only through natural wording and punctuation (such as \"……\").")
        \(isUserLocked ? "FINAL REMINDER: \(languageRule)" : "")
        """
    }
}

/// Candidate returned by `LiveVoiceModelRouter` with transparent speed tier & historical latency info.
public struct LiveVoiceModelRouteCandidate: Identifiable, Sendable, Equatable {
    public var id: String { "\(provider.id)::\(modelId)" }
    public let provider: ApiProviderProfile
    public let modelId: String
    public let speedScore: Int
    public let tierLabelZh: String
    public let averageTTFTMs: Int?
    public let isFlashTier: Bool

    public var displayTitle: String {
        let trimmed = modelId.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return "未配置模型" }
        return ModelNameFormatter.displayTitle(for: trimmed)
    }

    public init(
        provider: ApiProviderProfile,
        modelId: String,
        speedScore: Int,
        tierLabelZh: String,
        averageTTFTMs: Int?,
        isFlashTier: Bool
    ) {
        self.provider = provider
        self.modelId = modelId
        self.speedScore = speedScore
        self.tierLabelZh = tierLabelZh
        self.averageTTFTMs = averageTTFTMs
        self.isFlashTier = isFlashTier
    }
}

/// Automatically scans ALL configured providers (with API keys) and picks the lowest-latency Flash / Fast model
/// for Real-Time Live Voice without altering the user's main chat model selection.
public enum LiveVoiceModelRouter {
    public static func rankedCandidates(
        providers: [ApiProviderProfile],
        configuredKeyProviderIds: Set<String>,
        activeProviderId: String,
        ttftHistoryMs: [String: Int]
    ) -> [LiveVoiceModelRouteCandidate] {
        var candidates: [LiveVoiceModelRouteCandidate] = []
        var seen = Set<String>()

        for provider in providers where configuredKeyProviderIds.contains(provider.id) {
            var modelPool = provider.models
            if !provider.selectedModel.isEmpty && !modelPool.contains(provider.selectedModel) {
                modelPool.insert(provider.selectedModel, at: 0)
            }
            // DeepSeek official API keys always have access to fast `deepseek-chat` alongside `deepseek-reasoner`
            if provider.baseURL.lowercased().contains("api.deepseek.com"),
               !modelPool.contains(where: { $0.lowercased() == "deepseek-chat" }) {
                modelPool.append("deepseek-chat")
            }

            for modelId in modelPool {
                let trimmed = modelId.trimmingCharacters(in: .whitespacesAndNewlines)
                guard !trimmed.isEmpty, !ModelNameFormatter.isImageOrMediaModel(trimmed) else { continue }
                let dedupeKey = "\(provider.id)::\(trimmed.lowercased())"
                guard seen.insert(dedupeKey).inserted else { continue }

                let ttft = ttftHistoryMs[LiveVoiceSettings.latencyKey(providerId: provider.id, modelId: trimmed)]
                let scored = score(
                    modelId: trimmed,
                    isActiveProvider: provider.id == activeProviderId,
                    averageTTFTMs: ttft
                )
                candidates.append(
                    LiveVoiceModelRouteCandidate(
                        provider: provider,
                        modelId: trimmed,
                        speedScore: scored.score,
                        tierLabelZh: scored.tierLabelZh,
                        averageTTFTMs: ttft,
                        isFlashTier: scored.isFlashTier
                    )
                )
            }
        }

        return candidates.sorted { lhs, rhs in
            if lhs.speedScore != rhs.speedScore {
                return lhs.speedScore > rhs.speedScore
            }
            let lMs = lhs.averageTTFTMs ?? Int.max
            let rMs = rhs.averageTTFTMs ?? Int.max
            if lMs != rMs {
                return lMs < rMs
            }
            return lhs.modelId.localizedCaseInsensitiveCompare(rhs.modelId) == .orderedAscending
        }
    }

    public static func resolveRoute(
        providers: [ApiProviderProfile],
        configuredKeyProviderIds: Set<String>,
        activeProvider: ApiProviderProfile,
        settings: LiveVoiceSettings
    ) -> LiveVoiceModelRouteCandidate {
        let ranked = rankedCandidates(
            providers: providers,
            configuredKeyProviderIds: configuredKeyProviderIds,
            activeProviderId: activeProvider.id,
            ttftHistoryMs: settings.ttftHistoryMs
        )

        switch settings.routingMode {
        case .autoFastestFlash:
            if let best = ranked.first {
                return best
            }
        case .pinnedModel:
            if let pid = settings.pinnedProviderId,
               let mid = settings.pinnedModelId,
               let matched = ranked.first(where: { $0.provider.id == pid && $0.modelId == mid }) {
                return matched
            }
            if let best = ranked.first {
                return best
            }
        case .followActiveChat:
            var model = activeProvider.selectedModel
            if activeProvider.baseURL.lowercased().contains("api.deepseek.com") && model.lowercased() == "deepseek-reasoner" {
                model = "deepseek-chat"
            }
            let ttft = settings.ttftHistoryMs[LiveVoiceSettings.latencyKey(providerId: activeProvider.id, modelId: model)]
            let scored = score(modelId: model, isActiveProvider: true, averageTTFTMs: ttft)
            return LiveVoiceModelRouteCandidate(
                provider: activeProvider,
                modelId: model,
                speedScore: scored.score,
                tierLabelZh: scored.tierLabelZh,
                averageTTFTMs: ttft,
                isFlashTier: scored.isFlashTier
            )
        }

        // Fallback if user has not entered any API key yet
        var fallbackModel = activeProvider.selectedModel
        if activeProvider.baseURL.lowercased().contains("api.deepseek.com") && fallbackModel.lowercased() == "deepseek-reasoner" {
            fallbackModel = "deepseek-chat"
        }
        let scored = score(modelId: fallbackModel, isActiveProvider: true, averageTTFTMs: nil)
        return LiveVoiceModelRouteCandidate(
            provider: activeProvider,
            modelId: fallbackModel,
            speedScore: scored.score,
            tierLabelZh: scored.tierLabelZh,
            averageTTFTMs: nil,
            isFlashTier: scored.isFlashTier
        )
    }

    private static func score(
        modelId: String,
        isActiveProvider: Bool,
        averageTTFTMs: Int?
    ) -> (score: Int, tierLabelZh: String, isFlashTier: Bool) {
        let lower = modelId.lowercased()
        var points = 50
        var tier = "标准对话"
        var isFlash = false

        // 1. Primary Flash / Ultra-fast tier
        if lower.contains("flash-lite") || lower.contains("flash_lite") {
            points = 132
            tier = "极速 Flash"
            isFlash = true
        } else if lower.contains("flash-eco") || lower.contains("flash_eco") {
            points = 128
            tier = "极速 Flash"
            isFlash = true
        } else if lower.contains("flash") {
            points = 122
            tier = "极速 Flash"
            isFlash = true
        } else if lower.contains("haiku") {
            points = 108
            tier = "高速轻量"
            isFlash = true
        } else if lower.contains("nano") {
            points = 104
            tier = "高速轻量"
            isFlash = true
        } else if lower.contains("mini") || lower.contains("lite") || lower.contains("turbo") || lower.contains("instant") || lower.contains("fast") || lower.contains("air") {
            points = 96
            tier = "高速轻量"
            isFlash = true
        } else if lower == "deepseek-chat" || lower.hasSuffix("/deepseek-chat") {
            points = 90
            tier = "高速对话"
            isFlash = true
        } else if lower.contains("gpt-4o") || lower.contains("sonnet") || lower.contains("plus") {
            points = 64
            tier = "标准对话"
        }

        // 2. Heavy reasoning / slow tier penalties
        if lower.contains("reasoner") || lower.contains("-r1") || lower.hasSuffix("r1") || lower.contains("/r1") {
            points -= 75
            tier = "推理模型"
            isFlash = false
        } else if lower.contains("thinking") || lower.contains("qwq") {
            points -= 65
            tier = "推理模型"
            isFlash = false
        } else if lower.hasPrefix("o1") || lower.hasPrefix("o3") || lower.contains("/o1") || lower.contains("/o3") {
            points -= 65
            tier = "推理模型"
            isFlash = false
        } else if lower.contains("opus") || lower.contains("ultra") {
            points -= 55
            if !isFlash { tier = "旗舰模型" }
        } else if lower.contains("max") && !isFlash {
            points -= 40
            tier = "旗舰模型"
        } else if lower.contains("pro") && !isFlash {
            points -= 24
            tier = "旗舰模型"
        }

        // Slight preference for active provider among equal-speed models
        if isActiveProvider {
            points += 6
        }

        // Adaptive empirical TTFT adjustment from real past voice turns
        if let ms = averageTTFTMs {
            if ms <= 550 {
                points += 14
            } else if ms <= 950 {
                points += 8
            } else if ms <= 1600 {
                points += 2
            } else if ms >= 3000 {
                points -= 16
            }
        }

        return (points, tier, isFlash)
    }
}
