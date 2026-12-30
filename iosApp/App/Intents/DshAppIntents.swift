import AppIntents
import Foundation

/// Persisted shortcut inbox so cold-start Siri / Shortcuts triggers never get dropped before SwiftUI subscribes.
public enum DshIntentInbox {
    static let newChatKey = "dsh.ios.pendingNewChat"

    static func drainNewChat() -> Bool {
        let pending = UserDefaults.standard.bool(forKey: newChatKey)
        UserDefaults.standard.removeObject(forKey: newChatKey)
        return pending
    }

    private static let promptKey = "dsh.ios.pendingIntentPrompt"
    private static let automationKey = "dsh.ios.pendingIntentAutomation"

    public static func enqueuePrompt(_ text: String) {
        UserDefaults.standard.set(text, forKey: promptKey)
    }

    public static func drainPrompt() -> String? {
        guard let v = UserDefaults.standard.string(forKey: promptKey), !v.isEmpty else { return nil }
        UserDefaults.standard.removeObject(forKey: promptKey)
        return v
    }

    public static func enqueueAutomationTitle(_ title: String) {
        UserDefaults.standard.set(title, forKey: automationKey)
    }

    public static func drainAutomationTitle() -> String? {
        guard let v = UserDefaults.standard.string(forKey: automationKey), !v.isEmpty else { return nil }
        UserDefaults.standard.removeObject(forKey: automationKey)
        return v
    }
}

/// Native iOS Siri & Shortcuts integration replacing Android Accessibility automation.
struct AskDSHarnessIntent: AppIntent {
    static let title: LocalizedStringResource = "向 DSHarness 提问"
    static let description = IntentDescription("通过语音或快捷指令立即向 DSHarness Go 发送指令，支持冷启动安全入队。")
    static let openAppWhenRun: Bool = true

    @Parameter(title: "问题或指令")
    var prompt: String

    @MainActor
    func perform() async throws -> some IntentResult & ProvidesDialog {
        DshIntentInbox.enqueuePrompt(prompt)
        NotificationCenter.default.post(name: .dshShortcutAskPrompt, object: prompt)
        return .result(dialog: "已在 DSHarness Go 中发送：\(prompt)")
    }
}

struct NewDSHarnessChatIntent: AppIntent {
    static let title: LocalizedStringResource = "新建 DSHarness 对话"
    static let description = IntentDescription("快速打开 DSHarness Go 并创建新会话。")
    static let openAppWhenRun: Bool = true

    @MainActor
    func perform() async throws -> some IntentResult {
        UserDefaults.standard.set(true, forKey: DshIntentInbox.newChatKey)
        NotificationCenter.default.post(name: .dshShortcutNewChat, object: nil)
        return .result()
    }
}

struct RunDSHarnessAutomationIntent: AppIntent {
    static let title: LocalizedStringResource = "运行 DSHarness 自动化任务"
    static let description = IntentDescription("按名称立即触发一条已配置的 DSHarness 自动化任务（可配合 iOS 个人自动化实现精准定时）。")
    static let openAppWhenRun: Bool = true

    @Parameter(title: "任务名称")
    var taskTitle: String

    @MainActor
    func perform() async throws -> some IntentResult & ProvidesDialog {
        DshIntentInbox.enqueueAutomationTitle(taskTitle)
        NotificationCenter.default.post(name: .dshShortcutRunAutomation, object: taskTitle)
        return .result(dialog: "正在运行自动化任务：\(taskTitle)")
    }
}

struct DshShortcutsProvider: AppShortcutsProvider {
    static var appShortcuts: [AppShortcut] {
        AppShortcut(
            intent: AskDSHarnessIntent(),
            phrases: [
                "用 \(.applicationName) 提问",
                "问 \(.applicationName)",
            ],
            shortTitle: "向 DSH 提问",
            systemImageName: "sparkles"
        )
        AppShortcut(
            intent: NewDSHarnessChatIntent(),
            phrases: [
                "在 \(.applicationName) 新建会话",
            ],
            shortTitle: "新建会话",
            systemImageName: "plus.bubble"
        )
        AppShortcut(
            intent: RunDSHarnessAutomationIntent(),
            phrases: [
                "用 \(.applicationName) 运行自动化",
            ],
            shortTitle: "运行自动化",
            systemImageName: "clock.arrow.circlepath"
        )
    }
}

extension Notification.Name {
    static let dshShortcutAskPrompt = Notification.Name("dsh.shortcut.askPrompt")
    static let dshShortcutNewChat = Notification.Name("dsh.shortcut.newChat")
    static let dshShortcutRunAutomation = Notification.Name("dsh.shortcut.runAutomation")
    static let dshOpenConversationNotification = Notification.Name("dsh.notification.openConversation")
    static let dshRunAutomationNotification = Notification.Name("dsh.notification.runAutomation")
    static let dshOpenDeepLinkNotification = Notification.Name("dsh.deepLink.open")
}
