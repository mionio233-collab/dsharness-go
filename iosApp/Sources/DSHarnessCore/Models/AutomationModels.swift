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

/// Evaluates whether a scheduled automation task is actually due at `now`, honoring `.once` date+time,
/// `.daily` wallTime, `.weekly` ISO weekdays+wallTime, and `.interval` cadence without premature or duplicate runs.
public enum AutomationScheduleEvaluator {
    public static func parseWallTime(_ wallTime: String) -> (hour: Int, minute: Int) {
        let parts = wallTime.split(separator: ":").compactMap { Int($0) }
        let h = parts.first.map { min(max($0, 0), 23) } ?? 9
        let m = parts.count > 1 ? min(max(parts[1], 0), 59) : 0
        return (h, m)
    }

    public static func isDue(
        _ task: AutomationTaskItem,
        lastRunAt: Date?,
        now: Date = Date(),
        calendar: Calendar = .current
    ) -> Bool {
        guard task.enabled else { return false }
        switch task.schedule {
        case .manual:
            return false

        case .interval:
            let intervalSec = TimeInterval(max(15, task.intervalMinutes) * 60)
            guard let lastRunAt else {
                return now.timeIntervalSince(task.createdAt) >= intervalSec
            }
            return now.timeIntervalSince(lastRunAt) >= intervalSec

        case .once:
            // One-shot tasks run at most once and never before their exact scheduled date + wallTime.
            guard lastRunAt == nil else { return false }
            guard let scheduled = scheduledOnceDate(for: task, calendar: calendar) else { return false }
            return now >= scheduled

        case .daily:
            guard let slot = mostRecentDailySlot(for: task, atOrBefore: now, calendar: calendar) else { return false }
            // Never fire retroactively for a slot that occurred before the task was created.
            guard slot >= task.createdAt else { return false }
            if let lastRunAt, lastRunAt >= slot { return false }
            return true

        case .weekly:
            guard let slot = mostRecentWeeklySlot(for: task, atOrBefore: now, calendar: calendar) else { return false }
            guard slot >= task.createdAt else { return false }
            if let lastRunAt, lastRunAt >= slot { return false }
            return true
        }
    }

    public static func nextScheduledDate(
        for task: AutomationTaskItem,
        lastRunAt: Date?,
        after now: Date = Date(),
        calendar: Calendar = .current
    ) -> Date? {
        guard task.enabled else { return nil }
        switch task.schedule {
        case .manual:
            return nil

        case .interval:
            let intervalSec = TimeInterval(max(15, task.intervalMinutes) * 60)
            let anchor = lastRunAt ?? task.createdAt
            let candidate = anchor.addingTimeInterval(intervalSec)
            return max(candidate, now)

        case .once:
            guard lastRunAt == nil, let scheduled = scheduledOnceDate(for: task, calendar: calendar) else { return nil }
            return max(scheduled, now)

        case .daily:
            let (hour, minute) = parseWallTime(task.wallTime)
            var dc = calendar.dateComponents([.year, .month, .day], from: now)
            dc.hour = hour
            dc.minute = minute
            dc.second = 0
            guard let todaySlot = calendar.date(from: dc) else { return nil }
            if todaySlot > now {
                return todaySlot
            }
            return calendar.date(byAdding: .day, value: 1, to: todaySlot)

        case .weekly:
            let (hour, minute) = parseWallTime(task.wallTime)
            let isoSet = Set(task.weekdays.filter { (1...7).contains($0) })
            let effectiveISO = isoSet.isEmpty ? Set([1]) : isoSet
            for dayOffset in 0...7 {
                guard let dayDate = calendar.date(byAdding: .day, value: dayOffset, to: now) else { continue }
                let calWeekday = calendar.component(.weekday, from: dayDate) // 1=Sun, 2=Mon...7=Sat
                let isoWeekday = (calWeekday == 1) ? 7 : (calWeekday - 1)
                guard effectiveISO.contains(isoWeekday) else { continue }
                var dc = calendar.dateComponents([.year, .month, .day], from: dayDate)
                dc.hour = hour
                dc.minute = minute
                dc.second = 0
                if let slot = calendar.date(from: dc), slot > now {
                    return slot
                }
            }
            return nil
        }
    }

    public static func scheduledOnceDate(for task: AutomationTaskItem, calendar: Calendar = .current) -> Date? {
        let baseDate = task.onceDate ?? task.createdAt
        let (hour, minute) = parseWallTime(task.wallTime)
        var dc = calendar.dateComponents([.year, .month, .day], from: baseDate)
        dc.hour = hour
        dc.minute = minute
        dc.second = 0
        return calendar.date(from: dc)
    }

    private static func mostRecentDailySlot(for task: AutomationTaskItem, atOrBefore now: Date, calendar: Calendar) -> Date? {
        let (hour, minute) = parseWallTime(task.wallTime)
        var dc = calendar.dateComponents([.year, .month, .day], from: now)
        dc.hour = hour
        dc.minute = minute
        dc.second = 0
        guard let todaySlot = calendar.date(from: dc) else { return nil }
        if todaySlot <= now {
            return todaySlot
        }
        return calendar.date(byAdding: .day, value: -1, to: todaySlot)
    }

    private static func mostRecentWeeklySlot(for task: AutomationTaskItem, atOrBefore now: Date, calendar: Calendar) -> Date? {
        let (hour, minute) = parseWallTime(task.wallTime)
        let isoSet = Set(task.weekdays.filter { (1...7).contains($0) })
        let effectiveISO = isoSet.isEmpty ? Set([1]) : isoSet
        for dayOffset in 0...7 {
            guard let dayDate = calendar.date(byAdding: .day, value: -dayOffset, to: now) else { continue }
            let calWeekday = calendar.component(.weekday, from: dayDate)
            let isoWeekday = (calWeekday == 1) ? 7 : (calWeekday - 1)
            guard effectiveISO.contains(isoWeekday) else { continue }
            var dc = calendar.dateComponents([.year, .month, .day], from: dayDate)
            dc.hour = hour
            dc.minute = minute
            dc.second = 0
            if let slot = calendar.date(from: dc), slot <= now {
                return slot
            }
        }
        return nil
    }
}
