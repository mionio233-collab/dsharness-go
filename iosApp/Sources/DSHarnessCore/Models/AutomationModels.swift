import Foundation

public enum AutomationScheduleKind: String, Codable, Sendable, CaseIterable, Identifiable {
    case manual = "Manual"
    case once = "Once"
    case interval = "Interval"
    case daily = "Daily"
    case weekly = "Weekly"

    public var id: String { rawValue }

    public var labelZh: String {
        switch self {
        case .manual: return "手动执行"
        case .once: return "单次定时"
        case .interval: return "按间隔循环"
        case .daily: return "每日定时"
        case .weekly: return "每周定时"
        }
    }
}

public enum AutomationRunStatus: String, Codable, Sendable {
    case running = "Running"
    case succeeded = "Succeeded"
    case failed = "Failed"
    case interrupted = "Interrupted"

    public var labelZh: String {
        switch self {
        case .running: return "运行中"
        case .succeeded: return "已完成"
        case .failed: return "失败"
        case .interrupted: return "已中断"
        }
    }
}

public struct AutomationTaskItem: Identifiable, Codable, Sendable, Equatable {
    public let id: String
    public var title: String
    public var prompt: String
    public var providerId: String
    public var model: String
    public var schedule: AutomationScheduleKind
    public var intervalMinutes: Int
    public var wallTime: String
    public var weekdays: [Int] // ISO: 1=Mon ... 7=Sun
    public var allowWrite: Bool
    public var allowNetwork: Bool
    public var allowImageGeneration: Bool
    public var workspaceFolderId: String?
    public var onceDate: Date?
    public var enabled: Bool
    public var createdAt: Date

    public init(
        id: String = UUID().uuidString,
        title: String,
        prompt: String,
        providerId: String,
        model: String,
        schedule: AutomationScheduleKind = .daily,
        intervalMinutes: Int = 60,
        wallTime: String = "09:00",
        weekdays: [Int] = [1, 2, 3, 4, 5],
        allowWrite: Bool = true,
        allowNetwork: Bool = true,
        allowImageGeneration: Bool = false,
        workspaceFolderId: String? = nil,
        onceDate: Date? = nil,
        enabled: Bool = true,
        createdAt: Date = Date()
    ) {
        self.id = id
        self.title = title
        self.prompt = prompt
        self.providerId = providerId
        self.model = model
        self.schedule = schedule
        self.intervalMinutes = max(15, intervalMinutes)
        self.wallTime = wallTime
        self.weekdays = weekdays
        self.allowWrite = allowWrite
        self.allowNetwork = allowNetwork
        self.allowImageGeneration = allowImageGeneration
        self.workspaceFolderId = workspaceFolderId
        self.onceDate = onceDate
        self.enabled = enabled
        self.createdAt = createdAt
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id)
        title = try c.decode(String.self, forKey: .title)
        prompt = try c.decode(String.self, forKey: .prompt)
        providerId = try c.decode(String.self, forKey: .providerId)
        model = try c.decode(String.self, forKey: .model)
        schedule = try c.decodeIfPresent(AutomationScheduleKind.self, forKey: .schedule) ?? .daily
        intervalMinutes = max(15, try c.decodeIfPresent(Int.self, forKey: .intervalMinutes) ?? 60)
        wallTime = try c.decodeIfPresent(String.self, forKey: .wallTime) ?? "09:00"
        weekdays = try c.decodeIfPresent([Int].self, forKey: .weekdays) ?? [1, 2, 3, 4, 5]
        allowWrite = try c.decodeIfPresent(Bool.self, forKey: .allowWrite) ?? true
        allowNetwork = try c.decodeIfPresent(Bool.self, forKey: .allowNetwork) ?? true
        allowImageGeneration = try c.decodeIfPresent(Bool.self, forKey: .allowImageGeneration) ?? false
        workspaceFolderId = try c.decodeIfPresent(String.self, forKey: .workspaceFolderId)
        onceDate = try c.decodeIfPresent(Date.self, forKey: .onceDate)
        enabled = try c.decodeIfPresent(Bool.self, forKey: .enabled) ?? true
        createdAt = try c.decodeIfPresent(Date.self, forKey: .createdAt) ?? Date()
    }

    public var scheduleSummary: String {
        switch schedule {
        case .manual: return "仅手动触发"
        case .once: return "单次 · \(wallTime)"
        case .interval: return "每 \(intervalMinutes) 分钟"
        case .daily: return "每天 \(wallTime)"
        case .weekly:
            let names = ["", "周一", "周二", "周三", "周四", "周五", "周六", "周日"]
            let picked = weekdays.sorted().compactMap { (1...7).contains($0) ? names[$0] : nil }.joined(separator: "、")
            return "每周 \(picked.isEmpty ? "周一" : picked) \(wallTime)"
        }
    }
}

public struct AutomationRunRecord: Identifiable, Codable, Sendable, Equatable {
    public let id: String
    public let taskId: String
    public let title: String
    public let model: String
    public let startedAt: Date
    public var finishedAt: Date?
    public var status: AutomationRunStatus
    public var outputPreview: String
    public var conversationId: String?

    public init(
        id: String = UUID().uuidString,
        taskId: String,
        title: String,
        model: String,
        startedAt: Date = Date(),
        finishedAt: Date? = nil,
        status: AutomationRunStatus = .running,
        outputPreview: String = "",
        conversationId: String? = nil
    ) {
        self.id = id
        self.taskId = taskId
        self.title = title
        self.model = model
        self.startedAt = startedAt
        self.finishedAt = finishedAt
        self.status = status
        self.outputPreview = outputPreview
        self.conversationId = conversationId
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id)
        taskId = try c.decode(String.self, forKey: .taskId)
        title = try c.decode(String.self, forKey: .title)
        model = try c.decode(String.self, forKey: .model)
        startedAt = try c.decodeIfPresent(Date.self, forKey: .startedAt) ?? Date()
        finishedAt = try c.decodeIfPresent(Date.self, forKey: .finishedAt)
        status = try c.decodeIfPresent(AutomationRunStatus.self, forKey: .status) ?? .succeeded
        outputPreview = try c.decodeIfPresent(String.self, forKey: .outputPreview) ?? ""
        conversationId = try c.decodeIfPresent(String.self, forKey: .conversationId)
    }
}

public enum AutomationValidationError: Error, LocalizedError, Equatable {
    case emptyTitleOrPrompt
    case missingModel
    case invalidInterval
    case invalidWallTime

    public var errorDescription: String? {
        switch self {
        case .emptyTitleOrPrompt: return "请填写任务名称和执行指令。"
        case .missingModel: return "请先选择执行此任务的 API 模型。"
        case .invalidInterval: return "循环间隔最短为 15 分钟。"
        case .invalidWallTime: return "定时时间须采用 HH:mm 格式（例如 09:00）。"
        }
    }
}

public enum AutomationValidator {
    public static func validate(_ task: AutomationTaskItem) throws {
        guard !task.title.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty,
              !task.prompt.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else {
            throw AutomationValidationError.emptyTitleOrPrompt
        }
        guard !task.providerId.isEmpty, !task.model.isEmpty else {
            throw AutomationValidationError.missingModel
        }
        if task.schedule == .interval && task.intervalMinutes < 15 {
            throw AutomationValidationError.invalidInterval
        }
        if task.schedule == .daily || task.schedule == .weekly || task.schedule == .once {
            let parts = task.wallTime.split(separator: ":").compactMap { Int($0) }
            guard parts.count == 2, (0...23).contains(parts[0]), (0...59).contains(parts[1]) else {
                throw AutomationValidationError.invalidWallTime
            }
        }
    }
}
