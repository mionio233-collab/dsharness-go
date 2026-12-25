import Foundation

public enum ReasoningEffort: String, Codable, Sendable, CaseIterable, Identifiable {
    case off
    case low
    case medium
    case high
    case xhigh

    public var id: String { rawValue }

    public var labelZh: String {
        switch self {
        case .off: return "关闭"
        case .low: return "低"
        case .medium: return "中"
        case .high: return "高"
        case .xhigh: return "Ultra"
        }
    }

    public var sliderIndex: Int {
        switch self {
        case .off: return 0
        case .low: return 1
        case .medium: return 2
        case .high: return 3
        case .xhigh: return 4
        }
    }

    public static func from(index: Int) -> ReasoningEffort {
        switch index {
        case ...0: return .off
        case 1: return .low
        case 2: return .medium
        case 3: return .high
        default: return .xhigh
        }
    }
}

public enum ChatRole: String, Codable, Sendable {
    case user
    case assistant
    case system
}

public enum DeliveredFileKind: String, Codable, Sendable {
    case html
    case svg
    case image
    case video
    case audio
    case pdf
    case archive
    case office
    case code
    case markdown
    case csv
    case text
    case binary

    public static func infer(from filename: String, mimeType: String? = nil) -> DeliveredFileKind {
        let lower = filename.lowercased()
        let mime = mimeType?.lowercased() ?? ""
        if lower.hasSuffix(".html") || lower.hasSuffix(".htm") || mime.contains("text/html") { return .html }
        if lower.hasSuffix(".svg") || mime.contains("image/svg") { return .svg }
        if lower.hasSuffix(".pdf") || mime == "application/pdf" { return .pdf }
        if lower.hasSuffix(".zip") || lower.hasSuffix(".tar") || lower.hasSuffix(".gz") || lower.hasSuffix(".tgz") || mime.contains("zip") {
            return .archive
        }
        let officeExts = [".doc", ".docx", ".xls", ".xlsx", ".ppt", ".pptx", ".pages", ".numbers", ".key", ".rtf"]
        if officeExts.contains(where: { lower.hasSuffix($0) }) { return .office }
        if lower.hasSuffix(".png") || lower.hasSuffix(".jpg") || lower.hasSuffix(".jpeg") ||
           lower.hasSuffix(".webp") || lower.hasSuffix(".gif") || lower.hasSuffix(".heic") ||
           mime.hasPrefix("image/") { return .image }
        if lower.hasSuffix(".mp4") || lower.hasSuffix(".mov") || lower.hasSuffix(".m4v") ||
           lower.hasSuffix(".webm") || mime.hasPrefix("video/") { return .video }
        if lower.hasSuffix(".mp3") || lower.hasSuffix(".m4a") || lower.hasSuffix(".wav") ||
           lower.hasSuffix(".aac") || lower.hasSuffix(".ogg") || lower.hasSuffix(".flac") ||
           mime.hasPrefix("audio/") { return .audio }
        if lower.hasSuffix(".md") || lower.hasSuffix(".markdown") { return .markdown }
        if lower.hasSuffix(".csv") || lower.hasSuffix(".tsv") { return .csv }
        let codeExts = [".swift", ".kt", ".ts", ".tsx", ".js", ".jsx", ".py", ".go", ".rs", ".json", ".yaml", ".yml", ".css", ".sh", ".sql", ".xml", ".c", ".cpp", ".h", ".java", ".rb"]
        if codeExts.contains(where: { lower.hasSuffix($0) }) { return .code }
        if lower.hasSuffix(".txt") || lower.hasSuffix(".log") || mime.hasPrefix("text/") { return .text }
        return .binary
    }

    public var badgeLabel: String {
        switch self {
        case .html: return "HTML 网页 · 内置浏览器"
        case .svg: return "SVG 矢量 · 内置预览"
        case .image: return "图片 · 内置看图"
        case .video: return "视频 · 内置播放器"
        case .audio: return "音频 · 内置播放"
        case .pdf: return "PDF 文档 · 分页阅读"
        case .archive: return "压缩包 · 目录浏览"
        case .office: return "办公文档 · 快速预览"
        case .code: return "源码 · 内置阅读"
        case .markdown: return "Markdown 文档"
        case .csv: return "表格 · 数据预览"
        case .text: return "文本文件"
        case .binary: return "交付文件"
        }
    }
}

public struct DeliveredFile: Identifiable, Codable, Sendable, Equatable, Hashable {
    public let id: String
    public let name: String
    public let relativePath: String
    public let sizeBytes: Int64
    public let kind: DeliveredFileKind
    public let localURLString: String?
    public let inlineContent: String?

    public init(
        id: String = UUID().uuidString,
        name: String,
        relativePath: String,
        sizeBytes: Int64,
        kind: DeliveredFileKind? = nil,
        localURLString: String? = nil,
        inlineContent: String? = nil
    ) {
        self.id = id
        self.name = name
        self.relativePath = relativePath
        self.sizeBytes = sizeBytes
        self.kind = kind ?? DeliveredFileKind.infer(from: name)
        self.localURLString = localURLString
        self.inlineContent = inlineContent
    }

    public var formattedSize: String {
        if sizeBytes < 1024 { return "\(sizeBytes) B" }
        if sizeBytes < 1024 * 1024 { return String(format: "%.1f KB", Double(sizeBytes) / 1024.0) }
        return String(format: "%.1f MB", Double(sizeBytes) / (1024.0 * 1024.0))
    }
}

public struct ChatMessage: Identifiable, Codable, Sendable, Equatable {
    public let id: String
    public let role: ChatRole
    public var content: String
    public var reasoning: String?
    public var modelLabel: String?
    public var durationSeconds: Double?
    public var tokenCount: Int?
    public var promptTokens: Int?
    public var completionTokens: Int?
    public var cachedTokens: Int?
    public var errorBanner: String?
    public var deliveredFiles: [DeliveredFile]
    public var attachments: [ChatAttachment]
    public var toolCalls: [ToolCallRecord]
    public var feedback: Int // -1 = down, 0 = none, 1 = up
    public let createdAt: Date
    public var isInterrupted: Bool

    public init(
        id: String = UUID().uuidString,
        role: ChatRole,
        content: String,
        reasoning: String? = nil,
        modelLabel: String? = nil,
        durationSeconds: Double? = nil,
        tokenCount: Int? = nil,
        promptTokens: Int? = nil,
        completionTokens: Int? = nil,
        cachedTokens: Int? = nil,
        errorBanner: String? = nil,
        deliveredFiles: [DeliveredFile] = [],
        attachments: [ChatAttachment] = [],
        toolCalls: [ToolCallRecord] = [],
        feedback: Int = 0,
        createdAt: Date = Date(),
        isInterrupted: Bool = false
    ) {
        self.id = id
        self.role = role
        self.content = content
        self.reasoning = reasoning
        self.modelLabel = modelLabel
        self.durationSeconds = durationSeconds
        self.tokenCount = tokenCount
        self.promptTokens = promptTokens
        self.completionTokens = completionTokens
        self.cachedTokens = cachedTokens
        self.errorBanner = errorBanner
        self.deliveredFiles = deliveredFiles
        self.attachments = attachments
        self.toolCalls = toolCalls
        self.feedback = feedback
        self.createdAt = createdAt
        self.isInterrupted = isInterrupted
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id)
        role = try c.decode(ChatRole.self, forKey: .role)
        content = try c.decode(String.self, forKey: .content)
        reasoning = try c.decodeIfPresent(String.self, forKey: .reasoning)
        modelLabel = try c.decodeIfPresent(String.self, forKey: .modelLabel)
        durationSeconds = try c.decodeIfPresent(Double.self, forKey: .durationSeconds)
        tokenCount = try c.decodeIfPresent(Int.self, forKey: .tokenCount)
        promptTokens = try c.decodeIfPresent(Int.self, forKey: .promptTokens)
        completionTokens = try c.decodeIfPresent(Int.self, forKey: .completionTokens)
        cachedTokens = try c.decodeIfPresent(Int.self, forKey: .cachedTokens)
        errorBanner = try c.decodeIfPresent(String.self, forKey: .errorBanner)
        deliveredFiles = try c.decodeIfPresent([DeliveredFile].self, forKey: .deliveredFiles) ?? []
        attachments = try c.decodeIfPresent([ChatAttachment].self, forKey: .attachments) ?? []
        toolCalls = try c.decodeIfPresent([ToolCallRecord].self, forKey: .toolCalls) ?? []
        feedback = try c.decodeIfPresent(Int.self, forKey: .feedback) ?? 0
        createdAt = try c.decodeIfPresent(Date.self, forKey: .createdAt) ?? Date()
        isInterrupted = try c.decodeIfPresent(Bool.self, forKey: .isInterrupted) ?? false
    }
}

public struct WorkspaceFolder: Identifiable, Codable, Sendable, Equatable, Hashable {
    public let id: String
    public var name: String
    public var isPinned: Bool
    public let createdAt: Date

    public init(id: String = UUID().uuidString, name: String, isPinned: Bool = false, createdAt: Date = Date()) {
        self.id = id
        self.name = name
        self.isPinned = isPinned
        self.createdAt = createdAt
    }
}

public struct ChatConversation: Identifiable, Codable, Sendable, Equatable {
    public let id: String
    public var title: String
    public var folderId: String?
    public var isRemote: Bool
    public var remoteSessionId: String?
    public var isPinned: Bool
    public var isArchived: Bool
    public var messages: [ChatMessage]
    public var updatedAt: Date

    public init(
        id: String = UUID().uuidString,
        title: String = "新会话",
        folderId: String? = nil,
        isRemote: Bool = false,
        remoteSessionId: String? = nil,
        isPinned: Bool = false,
        isArchived: Bool = false,
        messages: [ChatMessage] = [],
        updatedAt: Date = Date()
    ) {
        self.id = id
        self.title = title
        self.folderId = folderId
        self.isRemote = isRemote
        self.remoteSessionId = remoteSessionId
        self.isPinned = isPinned
        self.isArchived = isArchived
        self.messages = messages
        self.updatedAt = updatedAt
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id)
        title = try c.decode(String.self, forKey: .title)
        folderId = try c.decodeIfPresent(String.self, forKey: .folderId)
        isRemote = try c.decodeIfPresent(Bool.self, forKey: .isRemote) ?? false
        remoteSessionId = try c.decodeIfPresent(String.self, forKey: .remoteSessionId)
        isPinned = try c.decodeIfPresent(Bool.self, forKey: .isPinned) ?? false
        isArchived = try c.decodeIfPresent(Bool.self, forKey: .isArchived) ?? false
        messages = try c.decodeIfPresent([ChatMessage].self, forKey: .messages) ?? []
        updatedAt = try c.decodeIfPresent(Date.self, forKey: .updatedAt) ?? Date()
    }
}

public struct QueuedPrompt: Identifiable, Codable, Sendable, Equatable {
    public let id: String
    public let text: String
    public let attachments: [ChatAttachment]
    public let createdAt: Date

    public init(id: String = UUID().uuidString, text: String, attachments: [ChatAttachment] = [], createdAt: Date = Date()) {
        self.id = id
        self.text = text
        self.attachments = attachments
        self.createdAt = createdAt
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id)
        text = try c.decode(String.self, forKey: .text)
        attachments = try c.decodeIfPresent([ChatAttachment].self, forKey: .attachments) ?? []
        createdAt = try c.decodeIfPresent(Date.self, forKey: .createdAt) ?? Date()
    }
}

public enum TurnPhase: String, Codable, Sendable {
    case idle
    case thinking
    case streaming
    case toolRunning
    case waitingDecision
    case completed
    case failed
}

public struct ExecutionTimelineSnapshot: Sendable, Equatable {
    public let phase: TurnPhase
    public let statusLabel: String
    public let elapsedSeconds: Int
    public let stepCount: Int
    public let activeSteps: [ToolCallRecord]

    public init(
        phase: TurnPhase,
        statusLabel: String,
        elapsedSeconds: Int = 0,
        stepCount: Int = 0,
        activeSteps: [ToolCallRecord] = []
    ) {
        self.phase = phase
        self.statusLabel = statusLabel
        self.elapsedSeconds = elapsedSeconds
        self.stepCount = stepCount
        self.activeSteps = activeSteps
    }

    public static let idle = ExecutionTimelineSnapshot(phase: .idle, statusLabel: "")
}

public struct LocalToolApprovalRequest: Identifiable, Sendable, Equatable {
    public let id: String
    public let toolName: String
    public let summary: String
    public let detail: String
    public let isHighRisk: Bool

    public init(
        id: String = UUID().uuidString,
        toolName: String,
        summary: String,
        detail: String,
        isHighRisk: Bool = false
    ) {
        self.id = id
        self.toolName = toolName
        self.summary = summary
        self.detail = detail
        self.isHighRisk = isHighRisk
    }
}

public enum ChatTaskMode: String, Codable, Sendable, CaseIterable, Identifiable {
    case chat
    case smart
    case workspace
    case phone

    public var id: String { rawValue }

    public var label: String {
        switch self {
        case .chat: return "纯聊天"
        case .smart: return "智能任务"
        case .workspace: return "工作区"
        case .phone: return "手机能力"
        }
    }

    public var shortLabel: String {
        switch self {
        case .chat: return "聊天"
        case .smart: return "任务"
        case .workspace: return "工作区"
        case .phone: return "手机"
        }
    }

    public var subtitleZh: String {
        switch self {
        case .chat: return "纯对话交流，不下发任何工具"
        case .smart: return "自动按需调用工作区、联网、多模态与系统能力"
        case .workspace: return "聚焦读写沙箱代码/文档与交付产物"
        case .phone: return "聚焦 Siri 快捷指令、日历/提醒/导航等系统动作"
        }
    }

    public var allowsTools: Bool { self != .chat }
    public var allowsWorkspaceTools: Bool { self == .smart || self == .workspace }
    public var allowsNetworkTools: Bool { self == .smart || self == .workspace }
    public var allowsSystemActions: Bool { self == .smart || self == .phone }
    public var allowsMediaTools: Bool { self == .smart || self == .workspace }

    public init(from decoder: Decoder) throws {
        let raw = (try? decoder.singleValueContainer().decode(String.self)) ?? "smart"
        if raw == "task" {
            self = .smart
        } else {
            self = ChatTaskMode(rawValue: raw) ?? .smart
        }
    }
}
