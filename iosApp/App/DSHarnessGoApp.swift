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
            await MainActor.run {
                NotificationCenter.default.post(name: .dshRunAutomationNotification, object: taskId)
            }
        }
    }
}

@main
struct DSHarnessGoApp: App {
    @State private var store = AppStore()
    @Environment(\.scenePhase) private var scenePhase

    init() {
        UNUserNotificationCenter.current().delegate = DshNotificationDelegate.shared
        BGTaskScheduler.shared.register(
            forTaskWithIdentifier: AppStore.automationBGTaskId,
            using: nil
        ) { task in
            task.expirationHandler = { task.setTaskCompleted(success: false) }
            Task { @MainActor in
                NotificationCenter.default.post(name: .dshRunAutomationNotification, object: "__DUE__")
                task.setTaskCompleted(success: true)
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
                    } else if phase == .background {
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
                    store.createNewConversation()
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
                    } else if let found = store.automationTasks.first(where: { $0.id == taskId }) {
                        Task { await store.runAutomationNow(found) }
                    }
                }
        }
    }
}
