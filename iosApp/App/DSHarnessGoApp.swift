import BackgroundTasks
import DSHarnessCore
import SwiftUI
import UserNotifications

final class DshNotificationDelegate: NSObject, UNUserNotificationCenterDelegate, Sendable {
    static let shared = DshNotificationDelegate()

    func userNotificationCenter(
        _ center: UNUserNotificationCenter,
        willPresent notification: UNNotification
    ) async -> UNNotificationPresentationOptions {
        [.banner, .sound]
    }

    func userNotificationCenter(
        _ center: UNUserNotificationCenter,
        didReceive response: UNNotificationResponse
    ) async {
        let userInfo = response.notification.request.content.userInfo
        if let convId = userInfo["conversationId"] as? String, !convId.isEmpty {
            await MainActor.run {
                NotificationCenter.default.post(name: .dshOpenConversationNotification, object: convId)
            }
        } else if let taskId = userInfo["automationTaskId"] as? String, !taskId.isEmpty {
            let scheduledTs = userInfo["scheduledAt"] as? TimeInterval
            let explicitRun = (response.actionIdentifier == "DSH_AUTOMATION_RUN_AGAIN")
            await MainActor.run {
                var payload: [String: Any] = [
                    "taskId": taskId,
                    "explicitRun": explicitRun,
                ]
                if let scheduledTs { payload["scheduledAt"] = scheduledTs }
                NotificationCenter.default.post(name: .dshRunAutomationNotification, object: taskId, userInfo: payload)
            }
        }
    }
}

private final class DshBGTaskCompletionBox: @unchecked Sendable {
    private let lock = NSLock()
    private let task: BGTask
    private var completed = false

    init(_ task: BGTask) {
        self.task = task
    }

    func complete(success: Bool) {
        lock.lock()
        guard !completed else {
            lock.unlock()
            return
        }
        completed = true
        lock.unlock()
        task.setTaskCompleted(success: success)
    }
}

@main
struct DSHarnessGoApp: App {
    @State private var store = AppStore()
    @Environment(\.scenePhase) private var scenePhase

    init() {
        let center = UNUserNotificationCenter.current()
        center.delegate = DshNotificationDelegate.shared
        let runAgainAction = UNNotificationAction(
            identifier: "DSH_AUTOMATION_RUN_AGAIN",
            title: "立即执行",
            options: [.foreground]
        )
        let autoCategory = UNNotificationCategory(
            identifier: "DSH_AUTOMATION_REMINDER",
            actions: [runAgainAction],
            intentIdentifiers: [],
            options: []
        )
        center.setNotificationCategories([autoCategory])
        BGTaskScheduler.shared.register(
            forTaskWithIdentifier: AppStore.automationBGTaskId,
            using: nil
        ) { task in
            let completion = DshBGTaskCompletionBox(task)
            let runner = Task { @MainActor in
                if let liveStore = AppStore.sharedLiveInstance {
                    await liveStore.runDueBackgroundAutomations()
                    liveStore.flushConversationPersistence()
                }
                completion.complete(success: !Task.isCancelled)
            }
            task.expirationHandler = {
                runner.cancel()
                completion.complete(success: false)
            }
        }
    }

    var body: some Scene {
        WindowGroup {
            MainShellView()
                .environment(store)
                .environment(\.locale, store.resolvedLocale)
                .preferredColorScheme(store.preferredSwiftUIColorScheme)
                .task {
                    store.drainPendingIntents()
                    #if DEBUG
                    if ProcessInfo.processInfo.arguments.contains("-dsh-preview-thinking-plugin") {
                        if let url = Bundle.main.url(forResource: "go.official.rice.thinking", withExtension: "json", subdirectory: "Marketplace")
                            ?? Bundle.main.url(forResource: "go.official.rice.thinking", withExtension: "json"),
                           let raw = try? String(contentsOf: url, encoding: .utf8) {
                            try? store.installPluginJSON(raw)
                        }
                    }
                    if ProcessInfo.processInfo.arguments.contains("-dsh-preview-seeking") {
                        let convId = "preview-seeking-conv"
                        let userMsg = ChatMessage(
                            role: .user,
                            content: "帮我深度分析一下 Swift 6 并发与 Android 协程的核心差异",
                            createdAt: Date().addingTimeInterval(-4)
                        )
                        let streamingAssistant = ChatMessage(
                            role: .assistant,
                            content: "",
                            createdAt: Date().addingTimeInterval(-3)
                        )
                        let previewConv = ChatConversation(
                            id: convId,
                            title: "Swift 6 与 Kotlin 协程对比",
                            messages: [userMsg, streamingAssistant],
                            updatedAt: Date()
                        )
                        store.conversations.removeAll { $0.id == convId }
                        store.conversations.insert(previewConv, at: 0)
                        store.activeConversationId = convId
                        store.setDebugPreviewStreaming(conversationId: convId, active: true)
                    }
                    if ProcessInfo.processInfo.arguments.contains("-dsh-preview-math") {
                        let bgTaskId = "preview-bg-task"
                        let bgConv = ChatConversation(
                            id: bgTaskId,
                            title: "后台运行中的任务",
                            taskMode: .smart,
                            messages: [
                                ChatMessage(role: .user, content: "帮我分析工作区代码"),
                                ChatMessage(role: .assistant, content: "正在分析中…"),
                            ],
                            updatedAt: Date()
                        )
                        let mathConvId = "preview-math-conv"
                        let mathConv = ChatConversation(
                            id: mathConvId,
                            title: "数学公式渲染测试",
                            taskMode: .chat,
                            messages: [
                                ChatMessage(
                                    role: .user,
                                    content: "求解一元二次方程 $ax^2 + bx + c = 0$，并计算 $$\\int_0^{\\infty} e^{-x^2}\\,dx$$"
                                ),
                                ChatMessage(
                                    role: .assistant,
                                    content: """
                                    当 $\\Delta = b^2 - 4ac \\ge 0$ 时，一元二次方程的求根公式为：

                                    $$
                                    x = \\frac{-b \\pm \\sqrt{b^2 - 4ac}}{2a}
                                    $$

                                    高斯积分与分段函数、矩阵：

                                    \\[
                                    \\int_{0}^{\\infty} e^{-x^2}\\,dx = \\frac{\\sqrt{\\pi}}{2}, \\quad \\sum_{k=1}^{n} k^2 = \\frac{n(n+1)(2n+1)}{6}
                                    \\]

                                    $$
                                    f(x) = \\begin{cases} x^2 + 1 & x \\ge 0 \\\\ -x & x < 0 \\end{cases}, \\quad A = \\begin{pmatrix} \\alpha & \\beta \\\\ \\gamma & \\delta \\end{pmatrix}
                                    $$

                                    - 欧拉恒等式：$e^{i\\pi} + 1 = 0$，其中 $i = \\sqrt{-1}$ 且 $x \\in \\mathbb{R}$。
                                    """
                                ),
                            ],
                            updatedAt: Date()
                        )
                        store.conversations.removeAll { $0.id == bgTaskId || $0.id == mathConvId }
                        store.conversations.insert(bgConv, at: 0)
                        store.conversations.insert(mathConv, at: 0)
                        store.activeConversationId = mathConvId
                        // Background task is streaming, yet active mathConv composer MUST stay completely independent!
                        store.setDebugPreviewStreaming(conversationId: bgTaskId, active: true)
                        store.setComposerText("验证 $\\vec{F} = m\\vec{a}$ 与 $$\\lim_{x \\to 0} \\frac{\\sin x}{x} = 1$$", for: mathConvId)
                    }
                    #endif
                    #if !APPSTORE
                    if store.autoCheckUpdates {
                        await store.checkForUpdates(silentIfLatest: true)
                    }
                    #endif
                }
                .onChange(of: scenePhase) { _, phase in
                    store.isAppInBackground = (phase != .active)
                    if phase == .active {
                        store.drainPendingIntents()
                        store.refreshSystemPermissionsTrigger += 1
                        store.handleAppReturnedToForeground()
                    } else if phase == .background {
                        store.flushConversationPersistence()
                        store.scheduleNextBackgroundAutomationRefresh()
                    }
                }
                .onReceive(NotificationCenter.default.publisher(for: .dshShortcutAskPrompt)) { note in
                    if let prompt = note.object as? String, !prompt.isEmpty {
                        _ = DshIntentInbox.drainPrompt()
                        store.createNewConversation()
                        store.enqueueOrSend(prompt)
                    }
                }
                .onReceive(NotificationCenter.default.publisher(for: .dshShortcutNewChat)) { _ in
                    if DshIntentInbox.drainNewChat() { store.createNewConversation() }
                }
                .onReceive(NotificationCenter.default.publisher(for: .dshShortcutRunAutomation)) { note in
                    if let title = note.object as? String, !title.isEmpty {
                        _ = DshIntentInbox.drainAutomationTitle()
                        if let found = store.automationTasks.first(where: { $0.title.localizedCaseInsensitiveContains(title) }) {
                            Task { await store.runAutomationNow(found) }
                        }
                    }
                }
                .onReceive(NotificationCenter.default.publisher(for: .dshOpenConversationNotification)) { note in
                    if let convId = note.object as? String {
                        store.selectConversation(convId)
                    }
                }
                .onReceive(NotificationCenter.default.publisher(for: .dshRunAutomationNotification)) { note in
                    guard let taskId = note.object as? String else { return }
                    if taskId == "__DUE__" {
                        Task { await store.runDueBackgroundAutomations() }
                    } else {
                        let scheduledAt = (note.userInfo?["scheduledAt"] as? TimeInterval).map(Date.init(timeIntervalSince1970:))
                        let explicitRun = (note.userInfo?["explicitRun"] as? Bool) ?? false
                        Task {
                            await store.handleAutomationNotificationTap(
                                taskId: taskId,
                                scheduledAt: scheduledAt,
                                explicitRunAction: explicitRun
                            )
                        }
                    }
                }
        }
    }
}
