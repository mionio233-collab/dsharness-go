import BackgroundTasks
import DSHarnessCore
import EventKit
import Foundation
import SwiftUI
import UserNotifications
#if canImport(UIKit)
import UIKit
#endif

public struct TerminalTabState: Identifiable, Sendable {
    public let id: String
    public var title: String
    public var currentSubpath: String
    public var commandHistory: [String]
    public var lines: [TerminalLine]

    public init(
        id: String = UUID().uuidString,
        title: String,
        currentSubpath: String = "",
        commandHistory: [String] = [],
        lines: [TerminalLine] = []
    ) {
        self.id = id
        self.title = title
        self.currentSubpath = currentSubpath
        self.commandHistory = commandHistory
        self.lines = lines
    }
}

@Observable
@MainActor
final class AppStore {
    static let automationBGTaskId = "top.dsharnessgo.ios.automation"

    private enum Keys {
        static let conversations = "dsh.ios.conversations.v1"
        static let folders = "dsh.ios.folders.v1"
        static let providers = "dsh.ios.providers.v1"
        static let activeProviderId = "dsh.ios.activeProviderId"
        static let visualTheme = "dsh.ios.visualTheme"
        static let glassIntensity = "dsh.ios.glassIntensity"
        static let featureTileIconStyle = "dsh.ios.featureTileIconStyle"
        static let colorScheme = "dsh.ios.colorScheme"
        static let accentId = "dsh.ios.accentId"
        static let customAccentHex = "dsh.ios.customAccentHex"
        static let appIcon = "dsh.ios.appIcon"
        static let slimMode = "dsh.ios.slimMode"
        static let effort = "dsh.ios.effort"
        static let fastBoost = "dsh.ios.fastBoost"
        static let autoCheckUpdate = "dsh.ios.autoCheckUpdate"
        static let updateRepo = "dsh.ios.updateRepo"
        static let ignoredUpdateTag = "dsh.ios.ignoredUpdateTag"
        static let lastUpdatePromptAt = "dsh.ios.lastUpdatePromptAt"
        static let installedPlugins = "dsh.ios.installedPlugins.v1"
        static let enabledPluginIds = "dsh.ios.enabledPluginIds.v1"
        static let pluginSafeMode = "dsh.ios.pluginSafeMode"
        static let customMarketplaceURL = "dsh.ios.customMarketplaceURL"
        static let desktopCredentialAccount = "desktop.gateway.credential"
        static let accountCredentialKey = "dsh.go.account.credential"
        static let automationTasks = "dsh.ios.automation.tasks.v1"
        static let automationRuns = "dsh.ios.automation.runs.v1"
        static let localModelSource = "dsh.ios.localModel.source"
        static let activeLocalChatModel = "dsh.ios.localModel.chat"
        static let activeLocalImageModel = "dsh.ios.localModel.image"
        static let multimodalSettings = "dsh.ios.multimodal.v1"
        static let permissionMode = "dsh.ios.permissionMode"
        static let taskMode = "dsh.ios.taskMode"
        static let language = "dsh.ios.language"
        static let mobileSkills = "dsh.ios.mobileSkills.v1"
        static let systemToolsEnabled = "dsh.ios.systemToolsEnabled"
        static let petPositionX = "dsh.ios.petPosX"
        static let petPositionY = "dsh.ios.petPosY"
    }

    // MARK: - Services
    let secrets: SecretStorage
    let chatClient = OpenAIChatClient()
    let desktopClient = DesktopGatewayClient()
    let accountClient = AccountClient()
    let mediaClient = MediaGenerationClient()

    // MARK: - Conversations, Workspace & Attachments
    var conversations: [ChatConversation] = []
    var folders: [WorkspaceFolder] = []
    var activeConversationId: String?
    var taskMode: ChatTaskMode = .smart
    var permissionMode: LocalPermissionMode = .auto
    var pendingAttachments: [ChatAttachment] = []
    var messageQueuesByConv: [String: [QueuedPrompt]] = [:]
    var timeline: ExecutionTimelineSnapshot = .idle
    var conversationStepHistory: [String: [ToolCallRecord]] = [:]
    var isStreaming = false
    var streamingConversationId: String?
    var isAppInBackground = false
    var refreshSystemPermissionsTrigger = 0
    private var activeStreamTask: Task<Void, Never>?
    private var streamStartDate: Date?

    // Local suspended approval gate for Ask/Auto write/delete/network/system tool calls
    var pendingLocalApproval: LocalToolApprovalRequest?
    private var localApprovalContinuation: CheckedContinuation<Bool, Never>?

    // MARK: - Built-in Multi-Tab Terminal
    var terminalTabs: [TerminalTabState] = [
        TerminalTabState(title: "主工作区", lines: [
            TerminalLine(text: "DSHarness Go iOS 沙箱终端就绪。输入 help 查看可用命令（支持 ls/cd/grep/find/cat/write/rm）。", isCommand: false)
        ])
    ]
    var activeTerminalTabId: String = ""

    // MARK: - Providers & Models
    var providers: [ApiProviderProfile] = []
    var desktopProviders: [ApiProviderProfile] = []
    var activeProviderId: String = ApiProviderProfile.defaultDeepSeek.id
    var configuredKeyProviderIds: Set<String> = []
    var reasoningEffort: ReasoningEffort = .high
    var fastBoost: Bool = false
    var deepSeekBalance: DeepSeekBalanceInfo?
    var isLoadingBalance = false

    // MARK: - Local Offline Models & Multimodal
    var localModelSource: ModelDownloadSource = .modelScope
    var activeLocalChatModelId: String?
    var activeLocalImageModelId: String?
    var downloadedModelFiles: [String: URL] = [:]
    var activeDownloads: [String: ModelDownloadProgress] = [:]
    var pausedResumeData: [String: Data] = [:]
    private var downloadTasks: [String: Task<Void, Never>] = [:]
    var multimodalSettings = MultimodalSettings()

    // MARK: - Account & Computers & Desktop DSH
    var accountCredential: AccountCredential?
    var accountAvatarData: Data?
    var accountDevices: [AccountDevice] = []
    var desktopCredential: DesktopCredential?
    var remoteSessions: [RemoteSessionSummary] = []
    var remoteTodos: [RemoteTodoItem] = []
    var remoteCommands: [RemoteSlashCommand] = []
    var pendingQuestions: [PendingQuestion] = []
    var pendingApprovals: [PendingApproval] = []
    var desktopPlugins: [DesktopExtensionItem] = []
    var desktopAutomations: [DesktopExtensionItem] = []
    var remoteRoots: [RemoteWorkspaceRoot] = []
    var desktopStatusMessage: String?

    // MARK: - Automations & Mobile Skills & System Actions
    var automationTasks: [AutomationTaskItem] = []
    var automationRuns: [AutomationRunRecord] = []
    var mobileSkills: [MobileSkill] = []
    var systemToolsEnabled: Bool = true

    // MARK: - Appearance, Language & Plugins
    var visualTheme: AppVisualTheme = .liquidClear
    var glassIntensity: GlassIntensityPreference = .balanced
    var featureTileIconStyle: FeatureTileIconStyle = .flatDuotone
    var colorSchemePreference: AppColorSchemePreference = .system
    var languagePreference: AppLanguagePreference = .system
    var accentId: String = DshAccent.mist.id
    var customAccentRGB: DshRGB = DshRGB(hex: 0x4B67B4)
    var selectedAppIcon: OfficialAppIcon = .mist
    var slimMode: Bool = false
    var installedPlugins: [GoPlugin] = []
    var enabledPluginIds: Set<String> = []
    var pluginSafeMode: Bool = false
    var customMarketplaceURL: String = ""
    var marketplaceEntries: [MarketplaceCatalogEntry] = []
    var isRefreshingMarketplace = false

    // MARK: - Updates, Viewers, Browser, Replay & Modal Blur State
    var autoCheckUpdates: Bool = true
    var updateRepo: String = AppUpdateChecker.defaultRepo
    var ignoredUpdateTag: String = ""
    var latestRelease: AppReleaseInfo?
    var showUpdateSheet: Bool = false
    var updateCheckMessage: String?
    var isCheckingUpdate = false
    var activeDeliveredFile: DeliveredFile?
    var activeBrowserURL: URL?
    var activeShareConversation: ChatConversation?
    var activeReplayConversation: ChatConversation?
    var isModalOverlayActive: Bool = false
    var bannerToast: String?

    init(secrets: SecretStorage = AppleKeychainStore()) {
        self.secrets = secrets
        self.activeTerminalTabId = terminalTabs[0].id
        loadPersistedState()
        seedBundledPluginsIfNeeded()
        scanDownloadedLocalModels()
        if conversations.isEmpty {
            let welcome = ChatConversation(title: "新会话")
            conversations = [welcome]
            activeConversationId = welcome.id
        } else {
            activeConversationId = conversations.first(where: { !$0.isArchived })?.id ?? conversations.first?.id
        }
        // Restore persisted desktop credentials into DesktopGatewayClient actor immediately so cold launch never 401s
        if let cred = desktopCredential {
            Task {
                await desktopClient.restore(credential: cred)
                await refreshRemoteSessions()
            }
        }
        if let acc = accountCredential {
            Task {
                accountAvatarData = await accountClient.fetchAvatarData(credential: acc)
            }
        }
    }

    // MARK: - Localization Helper

    func t(_ zh: String) -> String {
        L10n.t(zh, lang: languagePreference)
    }

    // MARK: - Computed Properties

    var activeConversation: ChatConversation {
        if let id = activeConversationId, let found = conversations.first(where: { $0.id == id }) {
            return found
        }
        return conversations.first ?? ChatConversation(title: "新会话")
    }

    var messageQueue: [QueuedPrompt] {
        messageQueuesByConv[activeConversation.id] ?? []
    }

    var turnStepHistory: [ToolCallRecord] {
        conversationStepHistory[activeConversation.id] ?? []
    }

    var activeProvider: ApiProviderProfile {
        providers.first(where: { $0.id == activeProviderId }) ?? providers.first ?? .defaultDeepSeek
    }

    func resolvedAccent(dark: Bool) -> DshAccent {
        if accentId == DshAccent.customId {
            return DshAccent.derive(from: customAccentRGB)
        }
        if !pluginSafeMode,
           let pluginTheme = enabledPlugins.compactMap(\.theme).first {
            let hexStr = dark ? pluginTheme.darkAccent : pluginTheme.lightAccent
            if let rgb = DshRGB(hexString: hexStr) ?? DshRGB(hexString: pluginTheme.lightAccent) {
                return DshAccent.derive(from: rgb, id: "plugin", labelZh: "插件主题")
            }
        }
        return DshAccent.preset(id: accentId)
    }

    var activeAccent: DshAccent {
        resolvedAccent(dark: colorSchemePreference == .dark)
    }

    var activeGlassPreset: GoGlassPreset? {
        guard !pluginSafeMode else { return nil }
        return enabledPlugins.compactMap(\.glassPreset).first
    }

    var activePluginBackground: GoBackground? {
        guard !pluginSafeMode else { return nil }
        return enabledPlugins.compactMap(\.background).first
    }

    var activeThinkingStatus: GoThinkingStatus? {
        guard !pluginSafeMode else { return nil }
        return enabledPlugins.compactMap(\.thinking).first
    }

    var activeComposerChips: [GoComposerChip] {
        guard !pluginSafeMode else { return [] }
        return enabledPlugins.flatMap { $0.composerChips ?? [] }
    }

    var activePetPlugin: GoPlugin? {
        guard !pluginSafeMode, !slimMode else { return nil }
        return enabledPlugins.first(where: { $0.pet != nil })
    }

    var activePetPack: String? {
        activePetPlugin?.pet?.packAsset
    }

    var enabledPlugins: [GoPlugin] {
        guard !pluginSafeMode else { return [] }
        return installedPlugins.filter { enabledPluginIds.contains($0.id) }
    }

    var preferredSwiftUIColorScheme: ColorScheme? {
        switch colorSchemePreference {
        case .system: return nil
        case .light: return .light
        case .dark: return .dark
        }
    }

    var resolvedLocale: Locale {
        switch languagePreference {
        case .system: return .current
        case .zhHans: return Locale(identifier: "zh-Hans")
        case .en: return Locale(identifier: "en")
        }
    }

    var currentAppVersionString: String {
        Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "1.2.0"
    }

    var currentBuildNumber: String {
        Bundle.main.infoDictionary?["CFBundleVersion"] as? String ?? "10200"
    }

    var deviceMemoryGB: Int {
        max(4, Int((Double(ProcessInfo.processInfo.physicalMemory) / 1_073_741_824.0).rounded()))
    }

    /// Approximate Jetsam-available app memory headroom on iOS in GiB.
    var availableAppMemoryGB: Double {
        #if os(iOS)
        let bytes = os_proc_available_memory()
        if bytes > 0 { return Double(bytes) / 1_073_741_824.0 }
        #endif
        return max(2.0, Double(deviceMemoryGB) * 0.55)
    }

    var sandboxEngine: LocalSandboxToolEngine {
        LocalSandboxToolEngine(workspaceRoot: workspaceDirectoryURL())
    }

    func drainPendingIntents() {
        if let prompt = DshIntentInbox.drainPrompt() {
            createNewConversation()
            enqueueOrSend(prompt)
        }
        if let autoTitle = DshIntentInbox.drainAutomationTitle(),
           let found = automationTasks.first(where: { $0.title.localizedCaseInsensitiveContains(autoTitle) }) {
            Task { await runAutomationNow(found) }
        }
    }

    // MARK: - Conversation, Attachments & Message Actions

    func createNewConversation(folderId: String? = nil) {
        let conv = ChatConversation(title: "新会话", folderId: folderId)
        conversations.insert(conv, at: 0)
        activeConversationId = conv.id
        pendingAttachments = []
        persistConversations()
    }

    func selectConversation(_ id: String) {
        activeConversationId = id
        if let conv = conversations.first(where: { $0.id == id }), conv.isRemote, let sid = conv.remoteSessionId {
            Task { await syncRemoteConversation(localConvId: id, sessionId: sid) }
        }
    }

    func deleteConversation(_ id: String) {
        conversations.removeAll { $0.id == id }
        messageQueuesByConv.removeValue(forKey: id)
        conversationStepHistory.removeValue(forKey: id)
        if conversations.isEmpty {
            createNewConversation()
        } else if activeConversationId == id {
            activeConversationId = conversations.first(where: { !$0.isArchived })?.id ?? conversations.first?.id
        }
        persistConversations()
    }

    func renameConversation(_ id: String, title: String) {
        guard let idx = conversations.firstIndex(where: { $0.id == id }) else { return }
        let trimmed = title.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return }
        conversations[idx].title = trimmed
        persistConversations()
    }

    func togglePinConversation(_ id: String) {
        guard let idx = conversations.firstIndex(where: { $0.id == id }) else { return }
        conversations[idx].isPinned.toggle()
        persistConversations()
    }

    func toggleArchiveConversation(_ id: String) {
        guard let idx = conversations.firstIndex(where: { $0.id == id }) else { return }
        conversations[idx].isArchived.toggle()
        if conversations[idx].isArchived && activeConversationId == id {
            activeConversationId = conversations.first(where: { !$0.isArchived })?.id
            if activeConversationId == nil { createNewConversation() }
        }
        persistConversations()
    }

    func branchConversation(_ id: String) {
        guard let src = conversations.first(where: { $0.id == id }) else { return }
        let copy = ChatConversation(
            title: "\(src.title) · 分支",
            folderId: src.folderId,
            messages: src.messages
        )
        conversations.insert(copy, at: 0)
        activeConversationId = copy.id
        persistConversations()
        showToast("已创建会话分支")
    }

    func moveConversation(_ id: String, toFolder folderId: String?) {
        guard let idx = conversations.firstIndex(where: { $0.id == id }) else { return }
        conversations[idx].folderId = folderId
        persistConversations()
    }

    func createFolder(name: String) {
        let trimmed = name.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return }
        folders.append(WorkspaceFolder(name: trimmed))
        persistFolders()
    }

    func renameFolder(_ id: String, name: String) {
        guard let idx = folders.firstIndex(where: { $0.id == id }) else { return }
        let trimmed = name.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return }
        folders[idx].name = trimmed
        persistFolders()
    }

    func togglePinFolder(_ id: String) {
        guard let idx = folders.firstIndex(where: { $0.id == id }) else { return }
        folders[idx].isPinned.toggle()
        persistFolders()
    }

    func deleteFolder(_ id: String) {
        folders.removeAll { $0.id == id }
        for i in conversations.indices where conversations[i].folderId == id {
            conversations[i].folderId = nil
        }
        persistFolders()
        persistConversations()
    }

    func attachImageData(_ data: Data, filename: String = "photo.jpg") {
        guard pendingAttachments.count < 4 else {
            showToast("单次最多附加 4 个图片或文件")
            return
        }
        let dir = workspaceDirectoryURL().appendingPathComponent(".attachments", isDirectory: true)
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        let dest = dir.appendingPathComponent("\(UUID().uuidString.prefix(8))-\(filename)")
        try? data.write(to: dest, options: .atomic)
        let mime = filename.lowercased().hasSuffix(".png") ? "image/png" : "image/jpeg"
        pendingAttachments.append(ChatAttachment(name: filename, mimeType: mime, isImage: true, localPath: dest.path, sizeBytes: Int64(data.count)))
    }

    func attachDocumentURL(_ url: URL) {
        guard pendingAttachments.count < 4 else {
            showToast("单次最多附加 4 个图片或文件")
            return
        }
        let dir = workspaceDirectoryURL()
        let dest = dir.appendingPathComponent(url.lastPathComponent)
        if let data = try? Data(contentsOf: url) {
            try? data.write(to: dest, options: .atomic)
            let isImg = DeliveredFileKind.infer(from: url.lastPathComponent) == .image
            pendingAttachments.append(ChatAttachment(name: url.lastPathComponent, mimeType: isImg ? "image/png" : "text/plain", isImage: isImg, localPath: dest.path, sizeBytes: Int64(data.count)))
            showToast("已附加并存入工作区：\(url.lastPathComponent)")
        }
    }

    /// Imports a file directly into a workspace subdirectory WITHOUT polluting active chat attachments.
    func importFileToWorkspace(_ url: URL, subpath: String) {
        do {
            let dir = try sandboxEngine.resolveSafePath(subpath)
            let dest = dir.appendingPathComponent(url.lastPathComponent)
            let data = try Data(contentsOf: url)
            try data.write(to: dest, options: .atomic)
            showToast("已导入至工作区：\(url.lastPathComponent)")
        } catch {
            showToast("导入失败：\(error.localizedDescription)")
        }
    }

    func removePendingAttachment(_ id: String) {
        pendingAttachments.removeAll { $0.id == id }
    }

    func setMessageFeedback(messageId: String, feedback: Int) {
        guard let cIdx = conversations.firstIndex(where: { $0.id == activeConversation.id }),
              let mIdx = conversations[cIdx].messages.firstIndex(where: { $0.id == messageId }) else { return }
        conversations[cIdx].messages[mIdx].feedback = conversations[cIdx].messages[mIdx].feedback == feedback ? 0 : feedback
        persistConversations()
    }

    func regenerateLastResponse() {
        guard !isStreaming,
              let cIdx = conversations.firstIndex(where: { $0.id == activeConversation.id }),
              let lastUserIdx = conversations[cIdx].messages.lastIndex(where: { $0.role == .user }) else { return }
        let prompt = conversations[cIdx].messages[lastUserIdx].content
        let atts = conversations[cIdx].messages[lastUserIdx].attachments
        conversations[cIdx].messages.removeSubrange(lastUserIdx...)
        pendingAttachments = atts
        sendMessage(prompt)
    }

    func editAndResend(messageId: String, newText: String, newAttachments: [ChatAttachment]? = nil) {
        guard !isStreaming,
              let cIdx = conversations.firstIndex(where: { $0.id == activeConversation.id }),
              let mIdx = conversations[cIdx].messages.firstIndex(where: { $0.id == messageId }) else { return }
        if conversations[cIdx].isRemote, let remoteId = conversations[cIdx].remoteSessionId {
            let convId = conversations[cIdx].id
            Task {
                do {
                    try await desktopClient.editSessionMessage(sessionId: remoteId, messageId: messageId, text: newText)
                    await syncRemoteConversation(localConvId: convId, sessionId: remoteId)
                } catch {
                    showToast("远程编辑失败：\(error.localizedDescription)")
                }
            }
            return
        }
        let atts = newAttachments ?? conversations[cIdx].messages[mIdx].attachments
        conversations[cIdx].messages.removeSubrange(mIdx...)
        pendingAttachments = atts
        sendMessage(newText)
    }

    func enqueueOrSend(_ rawText: String, steerRemote: Bool = false) {
        let text = rawText.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !text.isEmpty || !pendingAttachments.isEmpty else { return }
        let conv = activeConversation
        if isStreaming {
            if steerRemote, conv.isRemote, let remoteId = conv.remoteSessionId {
                Task {
                    try? await desktopClient.sendMessage(sessionId: remoteId, text: text, steer: true)
                    showToast("已向电脑端实时插话")
                }
                return
            }
            var q = messageQueuesByConv[conv.id] ?? []
            q.append(QueuedPrompt(text: text, attachments: pendingAttachments))
            pendingAttachments = []
            messageQueuesByConv[conv.id] = q
            showToast("已加入本会话队列（共 \(q.count) 条）")
            return
        }
        sendMessage(text.isEmpty ? "请分析我附加的文件" : text)
    }

    func removeQueuedPrompt(_ id: String) {
        let cid = activeConversation.id
        messageQueuesByConv[cid]?.removeAll { $0.id == id }
    }

    func moveQueuedPromptUp(_ id: String) {
        let cid = activeConversation.id
        guard var q = messageQueuesByConv[cid],
              let idx = q.firstIndex(where: { $0.id == id }), idx > 0 else { return }
        q.swapAt(idx, idx - 1)
        messageQueuesByConv[cid] = q
    }

    func resolveLocalApproval(approved: Bool) {
        pendingLocalApproval = nil
        localApprovalContinuation?.resume(returning: approved)
        localApprovalContinuation = nil
    }

    private func requestLocalToolApproval(toolName: String, arguments: String) async -> Bool {
        let isHighRisk = toolName == "delete_file" || toolName == "ios_system_action"
        let req = LocalToolApprovalRequest(
            toolName: toolName,
            summary: isHighRisk ? "高危本地操作需要你的确认" : "本机 Agent 请求执行工具：\(toolName)",
            detail: String(arguments.prefix(320)),
            isHighRisk: isHighRisk
        )
        pendingLocalApproval = req
        timeline = ExecutionTimelineSnapshot(phase: .waitingDecision, statusLabel: "等待确认 \(toolName)…", elapsedSeconds: Int(Date().timeIntervalSince(streamStartDate ?? Date())), stepCount: turnStepHistory.count, activeSteps: turnStepHistory)
        return await withCheckedContinuation { cont in
            self.localApprovalContinuation = cont
        }
    }

    func stopStreaming() {
        if let cont = localApprovalContinuation {
            pendingLocalApproval = nil
            cont.resume(returning: false)
            localApprovalContinuation = nil
        }
        let elapsed = streamStartDate.map { Date().timeIntervalSince($0) }
        activeStreamTask?.cancel()
        activeStreamTask = nil
        isStreaming = false
        streamingConversationId = nil
        timeline = .idle

        if activeConversation.isRemote, let rid = activeConversation.remoteSessionId {
            Task { try? await desktopClient.cancelSession(sessionId: rid) }
        }

        if let idx = conversations.firstIndex(where: { $0.id == activeConversation.id }),
           !conversations[idx].messages.isEmpty,
           conversations[idx].messages[conversations[idx].messages.count - 1].role == .assistant {
            conversations[idx].messages[conversations[idx].messages.count - 1].isInterrupted = true
            if let elapsed {
                conversations[idx].messages[conversations[idx].messages.count - 1].durationSeconds = elapsed
            }
            persistConversations()
        }
    }

    func sendMessage(_ text: String) {
        guard let convIndex = conversations.firstIndex(where: { $0.id == activeConversation.id }) else { return }
        let convId = conversations[convIndex].id
        let attached = pendingAttachments
        pendingAttachments = []

        // Remote Desktop Conversation (real history + live SSE streaming)
        if conversations[convIndex].isRemote, let remoteId = conversations[convIndex].remoteSessionId {
            conversations[convIndex].messages.append(ChatMessage(role: .user, content: text, attachments: attached))
            let assistantId = UUID().uuidString
            conversations[convIndex].messages.append(ChatMessage(id: assistantId, role: .assistant, content: "", modelLabel: "桌面端"))
            conversations[convIndex].updatedAt = Date()
            persistConversations()
            isStreaming = true
            streamingConversationId = convId
            streamStartDate = Date()
            activeStreamTask?.cancel()
            activeStreamTask = Task {
                do {
                    try await desktopClient.sendMessage(sessionId: remoteId, text: text)
                    let stream = await desktopClient.streamSessionEvents(sessionId: remoteId)
                    for try await delta in stream {
                        if Task.isCancelled { break }
                        updateAssistantMessage(convId: convId, messageId: assistantId) { msg in
                            if !delta.reasoningDelta.isEmpty { msg.reasoning = (msg.reasoning ?? "") + delta.reasoningDelta }
                            if !delta.contentDelta.isEmpty { msg.content += delta.contentDelta }
                        }
                    }
                    await syncRemoteConversation(localConvId: convId, sessionId: remoteId)
                } catch {
                    updateAssistantMessage(convId: convId, messageId: assistantId) { msg in
                        msg.errorBanner = error.localizedDescription
                        msg.isInterrupted = true
                    }
                }
                isStreaming = false
                streamingConversationId = nil
                persistConversations()
            }
            return
        }

        // Keep user message clean (attachments stay in `attachments`; OpenAIChatClient injects document text only into HTTP payload!)
        if conversations[convIndex].messages.isEmpty {
            conversations[convIndex].title = String(text.prefix(24))
        }
        conversations[convIndex].messages.append(ChatMessage(role: .user, content: text, attachments: attached))
        let history = conversations[convIndex].messages

        let assistantId = UUID().uuidString
        let provider = activeProvider
        let apiKey = loadApiKey(for: provider.id)
        conversations[convIndex].messages.append(
            ChatMessage(
                id: assistantId,
                role: .assistant,
                content: "",
                modelLabel: ModelNameFormatter.displayTitle(for: provider.selectedModel)
            )
        )
        conversations[convIndex].updatedAt = Date()
        persistConversations()

        isStreaming = true
        streamingConversationId = convId
        let startDate = Date()
        streamStartDate = startDate
        timeline = ExecutionTimelineSnapshot(phase: .thinking, statusLabel: "正在连接 \(provider.name)…", elapsedSeconds: 0, stepCount: 0)

        var sysParts: [String] = [
            "You are DSHarness Go on iOS (task mode: \(taskMode.label), permission: \(permissionMode.labelZh)). Answer concisely in the user's language. When tools are provided and helpful (reading/writing workspace files, fetching web pages, generating media, or running iOS system actions), call them directly. When creating interactive HTML/SVG/CSV deliverables without write_file, provide a self-contained fenced block."
        ]
        for skill in mobileSkills where skill.enabled {
            sysParts.append("## Skill: \(skill.name)\n\(skill.content)")
        }
        for inst in enabledPlugins.compactMap(\.instructions) {
            sysParts.append(inst)
        }
        let systemPrompt = sysParts.joined(separator: "\n\n")

        let allowWrite = permissionMode != .readOnly
        let allowNetwork = permissionMode != .readOnly
        let toolsPayloadData = LocalSandboxToolEngine.toolsSchemaData(
            taskMode: taskMode,
            allowWrite: allowWrite,
            allowNetwork: allowNetwork,
            allowImage: multimodalSettings.image.isConfigured,
            allowMusic: multimodalSettings.music.isConfigured,
            allowVideo: multimodalSettings.video.isConfigured,
            allowSystemActions: systemToolsEnabled && permissionMode != .readOnly
        )

        #if canImport(UIKit)
        var bgTaskId: UIBackgroundTaskIdentifier = .invalid
        bgTaskId = UIApplication.shared.beginBackgroundTask(withName: "DSHChatStream") {
            if bgTaskId != .invalid {
                UIApplication.shared.endBackgroundTask(bgTaskId)
                bgTaskId = .invalid
            }
        }
        #endif

        activeStreamTask?.cancel()
        activeStreamTask = Task {
            defer {
                #if canImport(UIKit)
                if bgTaskId != .invalid {
                    UIApplication.shared.endBackgroundTask(bgTaskId)
                    bgTaskId = .invalid
                }
                #endif
            }
            do {
                var extraTurns: [AgentWireMessage] = []
                var turnDeliveredFiles: [DeliveredFile] = []
                var turnToolRecords: [ToolCallRecord] = []

                // Multi-turn Agent Tool-Calling Loop (up to 16 rounds)
                for _ in 0..<16 {
                    if Task.isCancelled { break }
                    var roundContent = ""
                    var roundReasoning = ""
                    var roundTools: [ToolCallPayload] = []

                    let stream = await chatClient.streamCompletion(
                        provider: provider,
                        apiKey: apiKey,
                        messages: history,
                        extraToolTurns: extraTurns,
                        toolsJSONData: toolsPayloadData,
                        systemPrompt: systemPrompt,
                        effort: reasoningEffort,
                        fastBoost: fastBoost
                    )
                    for try await delta in stream {
                        if Task.isCancelled { break }
                        let elapsed = max(1, Int(Date().timeIntervalSince(startDate)))
                        if !delta.reasoningDelta.isEmpty {
                            roundReasoning += delta.reasoningDelta
                            timeline = ExecutionTimelineSnapshot(phase: .thinking, statusLabel: "深度思考中 · \(elapsed)s", elapsedSeconds: elapsed, stepCount: turnToolRecords.count, activeSteps: turnToolRecords)
                        }
                        if !delta.contentDelta.isEmpty {
                            roundContent += delta.contentDelta
                            timeline = ExecutionTimelineSnapshot(phase: .streaming, statusLabel: "生成回复中 · \(elapsed)s", elapsedSeconds: elapsed, stepCount: turnToolRecords.count, activeSteps: turnToolRecords)
                        }
                        if !delta.toolCalls.isEmpty {
                            roundTools = delta.toolCalls
                        }
                        updateAssistantMessage(convId: convId, messageId: assistantId) { msg in
                            if !delta.reasoningDelta.isEmpty {
                                msg.reasoning = (msg.reasoning ?? "") + delta.reasoningDelta
                            }
                            if !delta.contentDelta.isEmpty {
                                msg.content += delta.contentDelta
                            }
                            if let p = delta.promptTokens { msg.promptTokens = p }
                            if let c = delta.completionTokens { msg.completionTokens = c }
                            if let k = delta.cachedTokens { msg.cachedTokens = k }
                            if let tokens = delta.totalTokens { msg.tokenCount = tokens }
                        }
                    }

                    if Task.isCancelled || roundTools.isEmpty {
                        break
                    }

                    // Append assistant tool_calls turn and execute each requested tool
                    extraTurns.append(.assistant(content: roundContent, reasoning: roundReasoning.isEmpty ? nil : roundReasoning, toolCalls: roundTools))

                    for call in roundTools {
                        if Task.isCancelled { break }
                        let toolStart = Date()
                        let elapsed = max(1, Int(Date().timeIntervalSince(startDate)))
                        timeline = ExecutionTimelineSnapshot(phase: .toolRunning, statusLabel: "调用工具 \(call.name)…", elapsedSeconds: elapsed, stepCount: turnToolRecords.count + 1, activeSteps: turnToolRecords)

                        let result = await executeAgentTool(call: call, permission: permissionMode, allowWrite: allowWrite, allowNetwork: allowNetwork, allowImage: multimodalSettings.image.isConfigured)
                        let durationMs = max(1, Int(Date().timeIntervalSince(toolStart) * 1000))
                        let rec = ToolCallRecord(
                            id: call.id,
                            name: call.name,
                            arguments: String(call.arguments.prefix(180)),
                            output: String(result.output.prefix(320)),
                            succeeded: result.succeeded,
                            durationMs: durationMs
                        )
                        turnToolRecords.append(rec)
                        var convSteps = conversationStepHistory[convId] ?? []
                        convSteps.insert(rec, at: 0)
                        conversationStepHistory[convId] = convSteps
                        if let file = result.deliveredFile {
                            turnDeliveredFiles.append(file)
                        }
                        updateAssistantMessage(convId: convId, messageId: assistantId) { msg in
                            msg.toolCalls.append(rec)
                            if let file = result.deliveredFile, !msg.deliveredFiles.contains(where: { $0.relativePath == file.relativePath }) {
                                msg.deliveredFiles.append(file)
                            }
                        }
                        extraTurns.append(.toolResult(toolCallId: call.id, name: call.name, content: result.output))
                    }
                }

                let duration = Date().timeIntervalSince(startDate)
                updateAssistantMessage(convId: convId, messageId: assistantId) { msg in
                    msg.durationSeconds = duration
                    let extracted = LocalDeliveryExtractor.extract(from: msg.content, messageId: msg.id, workspaceDir: workspaceDirectoryURL())
                    for f in extracted where !msg.deliveredFiles.contains(where: { $0.name == f.name }) {
                        msg.deliveredFiles.append(f)
                    }
                    for f in turnDeliveredFiles where !msg.deliveredFiles.contains(where: { $0.name == f.name }) {
                        msg.deliveredFiles.append(f)
                    }
                }
                timeline = ExecutionTimelineSnapshot(phase: .completed, statusLabel: "已完成", elapsedSeconds: Int(duration), stepCount: turnToolRecords.count, activeSteps: turnToolRecords)

                if isAppInBackground {
                    postBackgroundChatNotification(convId: convId, title: "回复已完成", body: String((conversations.first(where: { $0.id == convId })?.messages.last?.content ?? "").prefix(90)))
                }
            } catch {
                let duration = Date().timeIntervalSince(startDate)
                updateAssistantMessage(convId: convId, messageId: assistantId) { msg in
                    msg.errorBanner = error.localizedDescription
                    msg.durationSeconds = duration
                    msg.isInterrupted = true
                }
                timeline = ExecutionTimelineSnapshot(phase: .failed, statusLabel: "请求失败")
                if isAppInBackground {
                    postBackgroundChatNotification(convId: convId, title: "回复请求失败", body: error.localizedDescription)
                }
            }

            isStreaming = false
            streamingConversationId = nil
            persistConversations()
            try? await Task.sleep(for: .seconds(1.5))
            if !isStreaming { timeline = .idle }

            if var q = messageQueuesByConv[convId], !q.isEmpty {
                let next = q.removeFirst()
                messageQueuesByConv[convId] = q
                pendingAttachments = next.attachments
                sendMessage(next.text)
            }
        }
    }

    private func executeAgentTool(
        call: ToolCallPayload,
        permission: LocalPermissionMode,
        allowWrite: Bool,
        allowNetwork: Bool,
        allowImage: Bool
    ) async -> (output: String, deliveredFile: DeliveredFile?, succeeded: Bool) {
        if sandboxEngine.isBlockedByReadOnly(toolName: call.name, permission: permission) {
            return ("error: 当前权限模式为「只读」，已拦截 \(call.name)。", nil, false)
        }
        if !allowWrite && (call.name == "write_file" || call.name == "delete_file") {
            return ("error: 当前任务未开启文件写入权限。", nil, false)
        }
        if !allowNetwork && call.name == "http_get" {
            return ("error: 当前任务未开启联网权限。", nil, false)
        }
        if sandboxEngine.requiresUserApproval(toolName: call.name, permission: permission) {
            let approved = await requestLocalToolApproval(toolName: call.name, arguments: call.arguments)
            guard approved else {
                return ("error: 用户拒绝执行工具 \(call.name)。", nil, false)
            }
        }

        let args = (try? JSONSerialization.jsonObject(with: Data(call.arguments.utf8)) as? [String: Any]) ?? [:]
        switch call.name {
        case "generate_image":
            guard allowImage else { return ("error: 尚未配置生图模型或未开启生图权限", nil, false) }
            let prompt = (args["prompt"] as? String) ?? ""
            let size = (args["size"] as? String) ?? "1024x1024"
            do {
                let file = try await generateImageToWorkspace(prompt: prompt, size: size)
                return ("Generated image saved to workspace: \(file.name)", file, true)
            } catch {
                return ("error: \(error.localizedDescription)", nil, false)
            }

        case "generate_music":
            let prompt = (args["prompt"] as? String) ?? ""
            let lyrics = args["lyrics"] as? String
            do {
                let file = try await generateMusicToWorkspace(prompt: prompt, lyrics: lyrics)
                return ("Generated music track saved to workspace: \(file.name)", file, true)
            } catch {
                return ("error: \(error.localizedDescription)", nil, false)
            }

        case "generate_video":
            let prompt = (args["prompt"] as? String) ?? ""
            do {
                let file = try await generateVideoToWorkspace(prompt: prompt)
                return ("Generated video saved to workspace: \(file.name)", file, true)
            } catch {
                return ("error: \(error.localizedDescription)", nil, false)
            }

        case "ios_system_action":
            guard systemToolsEnabled else { return ("error: 系统动作总开关未启用", nil, false) }
            return await executeIOSSystemAction(args: args)

        default:
            return await sandboxEngine.executeTool(name: call.name, argumentsJSON: call.arguments, permission: permission)
        }
    }

    private func executeIOSSystemAction(args: [String: Any]) async -> (output: String, deliveredFile: DeliveredFile?, succeeded: Bool) {
        let action = (args["action"] as? String) ?? ""
        let title = (args["title"] as? String) ?? ""
        let notes = (args["notes"] as? String) ?? ""
        let isoDate = args["iso_date"] as? String

        switch action {
        case "create_calendar_event":
            let eventStore = EKEventStore()
            let granted = (try? await eventStore.requestFullAccessToEvents()) ?? false
            guard granted else { return ("error: 日历权限未授予，请在「设置 → 手机能力」开启日历权限。", nil, false) }
            let ev = EKEvent(eventStore: eventStore)
            ev.title = title.isEmpty ? "DSHarness 日程" : title
            ev.notes = notes
            let start = isoDate.flatMap { ISO8601DateFormatter().date(from: $0) } ?? Date().addingTimeInterval(3600)
            ev.startDate = start
            ev.endDate = start.addingTimeInterval(3600)
            ev.calendar = eventStore.defaultCalendarForNewEvents
            do {
                try eventStore.save(ev, span: .thisEvent)
                return ("已成功创建日历日程「\(ev.title ?? "")」", nil, true)
            } catch {
                return ("error: 创建日程失败：\(error.localizedDescription)", nil, false)
            }

        case "create_reminder":
            let eventStore = EKEventStore()
            let granted = (try? await eventStore.requestFullAccessToReminders()) ?? false
            guard granted else { return ("error: 提醒事项权限未授予，请在「设置 → 手机能力」开启提醒事项权限。", nil, false) }
            let rem = EKReminder(eventStore: eventStore)
            rem.title = title.isEmpty ? "DSHarness 提醒" : title
            rem.notes = notes
            rem.calendar = eventStore.defaultCalendarForNewReminders()
            if let due = isoDate.flatMap({ ISO8601DateFormatter().date(from: $0) }) {
                rem.dueDateComponents = Calendar.current.dateComponents([.year, .month, .day, .hour, .minute], from: due)
            }
            do {
                try eventStore.save(rem, commit: true)
                return ("已成功创建系统提醒「\(rem.title ?? "")」", nil, true)
            } catch {
                return ("error: 创建提醒失败：\(error.localizedDescription)", nil, false)
            }

        case "navigate_maps":
            let q = title.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? ""
            #if canImport(UIKit)
            if let url = URL(string: "maps://?q=\(q)") {
                await UIApplication.shared.open(url)
                return ("已唤起 Apple 地图搜索/导航：\(title)", nil, true)
            }
            #endif
            return ("error: 无法构造地图导航链接", nil, false)

        case "run_shortcut":
            let nameEnc = title.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? ""
            let inputEnc = notes.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? ""
            let urlStr = inputEnc.isEmpty
                ? "shortcuts://run-shortcut?name=\(nameEnc)"
                : "shortcuts://run-shortcut?name=\(nameEnc)&input=text&text=\(inputEnc)"
            #if canImport(UIKit)
            if let url = URL(string: urlStr) {
                await UIApplication.shared.open(url)
                return ("已唤起快捷指令「\(title)」", nil, true)
            }
            #endif
            return ("error: 无法唤起快捷指令", nil, false)

        case "share_text":
            let payload = notes.isEmpty ? title : notes
            #if canImport(UIKit)
            UIPasteboard.general.string = payload
            #endif
            showToast("已复制到剪贴板并准备分享")
            return ("已写入剪贴板供分享：\(String(payload.prefix(80)))", nil, true)

        default:
            return ("error: 不支持的系统动作 \(action)", nil, false)
        }
    }

    private func postBackgroundChatNotification(convId: String, title: String, body: String) {
        let content = UNMutableNotificationContent()
        content.title = "DSHarness Go · \(title)"
        content.body = body.isEmpty ? "点击查看完整内容" : body
        content.sound = .default
        content.userInfo = ["conversationId": convId]
        let req = UNNotificationRequest(identifier: "dsh-chat-\(UUID().uuidString)", content: content, trigger: nil)
        UNUserNotificationCenter.current().add(req)
    }

    private func updateAssistantMessage(convId: String, messageId: String, mutate: (inout ChatMessage) -> Void) {
        guard let cIdx = conversations.firstIndex(where: { $0.id == convId }),
              let mIdx = conversations[cIdx].messages.firstIndex(where: { $0.id == messageId }) else { return }
        mutate(&conversations[cIdx].messages[mIdx])
    }

    // MARK: - Workspace Files & Multi-Tab Terminal

    func workspaceDirectoryURL() -> URL {
        let base = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask).first!
        let dir = base.appendingPathComponent("DSHWorkspace", isDirectory: true)
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        return dir
    }

    func localModelsDirectoryURL() -> URL {
        let base = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask).first!
        let dir = base.appendingPathComponent("DSHLocalModels", isDirectory: true)
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        return dir
    }

    func listWorkspaceEntries(subpath: String = "") -> [(name: String, relativePath: String, isDirectory: Bool, sizeBytes: Int64, modifiedAt: Date?, url: URL)] {
        guard let dir = try? sandboxEngine.resolveSafePath(subpath),
              let urls = try? FileManager.default.contentsOfDirectory(
                  at: dir,
                  includingPropertiesForKeys: [.isDirectoryKey, .fileSizeKey, .contentModificationDateKey],
                  options: [.skipsHiddenFiles]
              ) else { return [] }
        return urls
            .sorted { a, b in
                let ad = (try? a.resourceValues(forKeys: [.isDirectoryKey]).isDirectory) ?? false
                let bd = (try? b.resourceValues(forKeys: [.isDirectoryKey]).isDirectory) ?? false
                if ad != bd { return ad }
                return a.lastPathComponent.localizedCaseInsensitiveCompare(b.lastPathComponent) == .orderedAscending
            }
            .map { url in
                let rv = try? url.resourceValues(forKeys: [.isDirectoryKey, .fileSizeKey, .contentModificationDateKey])
                let rel = subpath.isEmpty ? url.lastPathComponent : "\(subpath)/\(url.lastPathComponent)"
                return (url.lastPathComponent, rel, rv?.isDirectory == true, Int64(rv?.fileSize ?? 0), rv?.contentModificationDate, url)
            }
    }

    func addTerminalTab() {
        let tab = TerminalTabState(title: "终端 \(terminalTabs.count + 1)", lines: [
            TerminalLine(text: "已创建新沙箱终端会话，输入 help 查看命令。")
        ])
        terminalTabs.append(tab)
        activeTerminalTabId = tab.id
    }

    func closeTerminalTab(_ id: String) {
        guard terminalTabs.count > 1 else { return }
        terminalTabs.removeAll { $0.id == id }
        if activeTerminalTabId == id {
            activeTerminalTabId = terminalTabs[0].id
        }
    }

    func runTerminalCommand(_ command: String) async {
        let trimmed = command.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return }
        guard let idx = terminalTabs.firstIndex(where: { $0.id == activeTerminalTabId }) else { return }
        terminalTabs[idx].commandHistory.append(trimmed)
        if trimmed.lowercased() == "clear" {
            terminalTabs[idx].lines = []
            return
        }
        let promptPrefix = terminalTabs[idx].currentSubpath.isEmpty ? "$" : "/\(terminalTabs[idx].currentSubpath) $"
        terminalTabs[idx].lines.append(TerminalLine(text: "\(promptPrefix) \(trimmed)", isCommand: true))
        if trimmed.hasPrefix("/"), let remoteId = activeConversation.remoteSessionId ?? remoteSessions.first?.id, desktopCredential != nil {
            do {
                let res = try await desktopClient.executeSessionCommand(sessionId: remoteId, line: trimmed)
                terminalTabs[idx].lines.append(TerminalLine(text: res))
                return
            } catch {
                terminalTabs[idx].lines.append(TerminalLine(text: error.localizedDescription, isError: true))
                return
            }
        }
        let result = await sandboxEngine.runTerminalCommand(trimmed, currentSubpath: terminalTabs[idx].currentSubpath, permission: permissionMode)
        terminalTabs[idx].currentSubpath = result.newSubpath
        if !result.output.isEmpty {
            terminalTabs[idx].lines.append(TerminalLine(text: result.output, isError: result.isError))
        }
    }

    // MARK: - Local Offline Models & Multimodal

    func setLocalModelSource(_ source: ModelDownloadSource) {
        localModelSource = source
        UserDefaults.standard.set(source.rawValue, forKey: Keys.localModelSource)
    }

    func scanDownloadedLocalModels() {
        let dir = localModelsDirectoryURL()
        guard let urls = try? FileManager.default.contentsOfDirectory(at: dir, includingPropertiesForKeys: nil) else { return }
        var map: [String: URL] = [:]
        for url in urls where url.pathExtension.lowercased() == "gguf" {
            let name = url.lastPathComponent
            if let match = LocalModelCatalog.all.first(where: { $0.storageFileName == name || $0.fileName == name }) {
                map[match.id] = url
            } else {
                map[name] = url
            }
        }
        downloadedModelFiles = map
    }

    func localModelStorageSummary() -> (modelsBytes: Int64, cacheBytes: Int64, freeBytes: Int64) {
        let dir = localModelsDirectoryURL()
        let urls = (try? FileManager.default.contentsOfDirectory(at: dir, includingPropertiesForKeys: [.fileSizeKey])) ?? []
        var modelsBytes: Int64 = 0
        var cacheBytes: Int64 = 0
        for u in urls {
            let sz = Int64((try? u.resourceValues(forKeys: [.fileSizeKey]).fileSize) ?? 0)
            if u.pathExtension.lowercased() == "part" { cacheBytes += sz } else { modelsBytes += sz }
        }
        let free = Int64((try? dir.resourceValues(forKeys: [.volumeAvailableCapacityForImportantUsageKey]).volumeAvailableCapacityForImportantUsage) ?? 0)
        return (modelsBytes, cacheBytes, free)
    }

    func clearIncompleteModelCaches() {
        let dir = localModelsDirectoryURL()
        let urls = (try? FileManager.default.contentsOfDirectory(at: dir, includingPropertiesForKeys: nil)) ?? []
        var removed = 0
        for u in urls where u.pathExtension.lowercased() == "part" {
            try? FileManager.default.removeItem(at: u)
            removed += 1
        }
        pausedResumeData.removeAll()
        showToast(removed > 0 ? "已清理 \(removed) 个未完成缓存文件" : "没有未完成的下载缓存")
    }

    func startDownloadLocalModel(_ model: LocalCatalogModel) {
        guard activeDownloads[model.id] == nil else { return }
        let candidates = model.candidateDownloadURLs(preferred: localModelSource)
        guard !candidates.isEmpty else { return }
        activeDownloads[model.id] = ModelDownloadProgress(modelId: model.id, bytesReceived: 0, totalBytes: model.sizeBytes)
        let dest = localModelsDirectoryURL().appendingPathComponent(model.storageFileName)
        let partURL = dest.appendingPathExtension("part")

        let task = Task.detached(priority: .utility) { [weak self] in
            guard let self else { return }
            var lastError: Error = URLError(.cannotConnectToHost)
            for url in candidates {
                if Task.isCancelled { return }
                do {
                    var existingSize: Int64 = 0
                    if FileManager.default.fileExists(atPath: partURL.path),
                       let attrs = try? FileManager.default.attributesOfItem(atPath: partURL.path),
                       let sz = attrs[.size] as? Int64 {
                        existingSize = sz
                    }
                    var req = URLRequest(url: url)
                    req.timeoutInterval = 120
                    if existingSize > 0 {
                        req.setValue("bytes=\(existingSize)-", forHTTPHeaderField: "Range")
                    }
                    let (bytes, response) = try await URLSession.shared.bytes(for: req)
                    guard let http = response as? HTTPURLResponse, (200...206).contains(http.statusCode) else {
                        throw URLError(.badServerResponse)
                    }
                    let resumed = (http.statusCode == 206 && existingSize > 0)
                    let totalExpected = max(
                        resumed ? existingSize + max(0, response.expectedContentLength) : response.expectedContentLength,
                        model.sizeBytes
                    )
                    if !resumed {
                        FileManager.default.createFile(atPath: partURL.path, contents: nil)
                        existingSize = 0
                    }
                    let handle = try FileHandle(forWritingTo: partURL)
                    defer { try? handle.close() }
                    if resumed { try handle.seekToEnd() }
                    var received = existingSize
                    var buffer = Data()
                    buffer.reserveCapacity(131_072)
                    var lastUIUpdate = Date()

                    for try await byte in bytes {
                        if Task.isCancelled { return }
                        buffer.append(byte)
                        if buffer.count >= 131_072 {
                            try handle.write(contentsOf: buffer)
                            received += Int64(buffer.count)
                            buffer.removeAll(keepingCapacity: true)
                            if Date().timeIntervalSince(lastUIUpdate) > 0.25 {
                                lastUIUpdate = Date()
                                let prog = ModelDownloadProgress(modelId: model.id, bytesReceived: received, totalBytes: totalExpected)
                                await MainActor.run { self.activeDownloads[model.id] = prog }
                            }
                        }
                    }
                    if !buffer.isEmpty {
                        try handle.write(contentsOf: buffer)
                        received += Int64(buffer.count)
                    }
                    if FileManager.default.fileExists(atPath: dest.path) {
                        try FileManager.default.removeItem(at: dest)
                    }
                    try FileManager.default.moveItem(at: partURL, to: dest)
                    await MainActor.run {
                        self.activeDownloads.removeValue(forKey: model.id)
                        self.downloadedModelFiles[model.id] = dest
                        if model.category == .image {
                            self.selectLocalImageModel(model.id)
                        } else {
                            self.selectLocalChatModel(model.id)
                        }
                        self.showToast("离线权重「\(model.name)」下载完成（\(model.quantization)）")
                    }
                    return
                } catch {
                    lastError = error
                }
            }
            await MainActor.run {
                self.activeDownloads.removeValue(forKey: model.id)
                self.showToast("所有下载源均失败：\(lastError.localizedDescription)")
            }
        }
        downloadTasks[model.id] = task
    }

    /// Pauses download while preserving `.part` file for HTTP Range resume.
    func cancelDownloadLocalModel(_ modelId: String) {
        downloadTasks[modelId]?.cancel()
        downloadTasks.removeValue(forKey: modelId)
        activeDownloads.removeValue(forKey: modelId)
        showToast("已暂停下载（已保留 .part 断点缓存，可随时续传）")
    }

    func importLocalGGUF(url: URL) {
        let dest = localModelsDirectoryURL().appendingPathComponent(url.lastPathComponent)
        do {
            if FileManager.default.fileExists(atPath: dest.path) {
                try FileManager.default.removeItem(at: dest)
            }
            try FileManager.default.copyItem(at: url, to: dest)
            scanDownloadedLocalModels()
            selectLocalChatModel(url.lastPathComponent)
            showToast("已导入本地 GGUF 模型：\(url.lastPathComponent)")
        } catch {
            showToast("导入失败：\(error.localizedDescription)")
        }
    }

    func deleteDownloadedModel(_ id: String) {
        if let url = downloadedModelFiles[id] {
            try? FileManager.default.removeItem(at: url)
        }
        downloadedModelFiles.removeValue(forKey: id)
        if activeLocalChatModelId == id { activeLocalChatModelId = nil }
        if activeLocalImageModelId == id { activeLocalImageModelId = nil }
    }

    func selectLocalChatModel(_ id: String?) {
        activeLocalChatModelId = id
        UserDefaults.standard.set(id, forKey: Keys.activeLocalChatModel)
    }

    func selectLocalImageModel(_ id: String?) {
        activeLocalImageModelId = id
        UserDefaults.standard.set(id, forKey: Keys.activeLocalImageModel)
    }

    func updateMultimodalSettings(_ next: MultimodalSettings) {
        multimodalSettings = next
        if let data = try? JSONEncoder().encode(next) {
            UserDefaults.standard.set(data, forKey: Keys.multimodalSettings)
        }
    }

    func loadMultimodalCustomApiKey(kind: String) -> String {
        secrets.load(account: "multimodal.custom.\(kind)") ?? ""
    }

    func saveMultimodalCustomApiKey(_ key: String, kind: String) {
        let trimmed = key.trimmingCharacters(in: .whitespacesAndNewlines)
        if trimmed.isEmpty {
            secrets.delete(account: "multimodal.custom.\(kind)")
        } else {
            try? secrets.save(secret: trimmed, account: "multimodal.custom.\(kind)")
        }
    }

    private func resolveMediaEndpoint(for cfg: MultimodalCapabilityConfig, customKind: String) throws -> (baseURL: String, apiKey: String, model: String) {
        let model = (cfg.modelId ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        guard !model.isEmpty else {
            throw ChatClientError.missingApiKey(providerName: "多模态模型名称")
        }
        switch cfg.source {
        case .apiProvider:
            let pid = cfg.providerId ?? providers.first?.id ?? ""
            guard let provider = providers.first(where: { $0.id == pid }) else {
                throw ChatClientError.missingApiKey(providerName: "多模态供应商")
            }
            let key = loadApiKey(for: provider.id)
            guard !key.isEmpty else { throw ChatClientError.missingApiKey(providerName: provider.name) }
            return (provider.baseURL, key, model)
        case .customApi:
            let url = (cfg.customBaseURL ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            let key = loadMultimodalCustomApiKey(kind: customKind)
            guard !url.isEmpty, !key.isEmpty else {
                throw ChatClientError.missingApiKey(providerName: "独立自定义多模态 API")
            }
            return (url, key, model)
        case .localModel, .unconfigured:
            throw ChatClientError.missingApiKey(providerName: "请先选择云端或独立自定义 API")
        }
    }

    func generateImageToWorkspace(prompt: String, size: String = "1024x1024") async throws -> DeliveredFile {
        let ep = try resolveMediaEndpoint(for: multimodalSettings.image, customKind: "image")
        let data = try await mediaClient.generateImage(baseURL: ep.baseURL, apiKey: ep.apiKey, model: ep.model, prompt: prompt, size: size)
        let name = "gen-\(Int(Date().timeIntervalSince1970)).png"
        let dest = workspaceDirectoryURL().appendingPathComponent(name)
        try data.write(to: dest, options: .atomic)
        return DeliveredFile(name: name, relativePath: name, sizeBytes: Int64(data.count), kind: .image, localURLString: dest.absoluteString)
    }

    func generateMusicToWorkspace(prompt: String, lyrics: String? = nil) async throws -> DeliveredFile {
        let ep = try resolveMediaEndpoint(for: multimodalSettings.music, customKind: "music")
        let res = try await mediaClient.generateMusic(baseURL: ep.baseURL, apiKey: ep.apiKey, model: ep.model, prompt: prompt, lyrics: lyrics)
        let name = "music-\(Int(Date().timeIntervalSince1970)).\(res.ext)"
        let dest = workspaceDirectoryURL().appendingPathComponent(name)
        try res.data.write(to: dest, options: .atomic)
        return DeliveredFile(name: name, relativePath: name, sizeBytes: Int64(res.data.count), kind: .audio, localURLString: dest.absoluteString)
    }

    func generateVideoToWorkspace(prompt: String) async throws -> DeliveredFile {
        let ep = try resolveMediaEndpoint(for: multimodalSettings.video, customKind: "video")
        let res = try await mediaClient.generateVideo(baseURL: ep.baseURL, apiKey: ep.apiKey, model: ep.model, prompt: prompt, protocolStyle: multimodalSettings.video.mediaProtocol) { [weak self] msg in
            Task { @MainActor in
                self?.timeline = ExecutionTimelineSnapshot(phase: .toolRunning, statusLabel: msg)
            }
        }
        let name = "video-\(Int(Date().timeIntervalSince1970)).\(res.ext)"
        let dest = workspaceDirectoryURL().appendingPathComponent(name)
        try res.data.write(to: dest, options: .atomic)
        return DeliveredFile(name: name, relativePath: name, sizeBytes: Int64(res.data.count), kind: .video, localURLString: dest.absoluteString)
    }

    // MARK: - Account & Computers (with 401 Refresh, Profile/Avatar, QR Approval & Same-Account Relay)

    func loginAccount(serverUrl: String, account: String, password: String) async throws {
        let deviceName = currentDeviceName()
        let cred = try await accountClient.login(serverUrl: serverUrl, account: account, password: password, deviceName: deviceName)
        saveAccountCredential(cred)
        accountAvatarData = await accountClient.fetchAvatarData(credential: cred)
        await refreshAccountDevices()
    }

    func registerAccount(serverUrl: String, username: String, email: String, password: String, nickname: String?, proof: String) async throws {
        let cred = try await accountClient.register(serverUrl: serverUrl, username: username, email: email, password: password, nickname: nickname, proof: proof, deviceName: currentDeviceName())
        saveAccountCredential(cred)
        await refreshAccountDevices()
    }

    func refreshAccountDevices() async {
        guard let cred = accountCredential else { return }
        do {
            let (user, refreshed1) = try await accountClient.profile(credential: cred)
            let (devs, refreshed2) = try await accountClient.devices(credential: refreshed1)
            var updated = refreshed2
            updated.user = user
            saveAccountCredential(updated)
            accountDevices = devs
        } catch {
            showToast("同步设备失败：\(error.localizedDescription)")
        }
    }

    func updateAccountProfile(nickname: String, bio: String) async throws {
        guard let cred = accountCredential else { throw AccountClientError.sessionExpired }
        let (user, updatedCred) = try await accountClient.updateProfile(credential: cred, nickname: nickname, bio: bio)
        var next = updatedCred
        next.user = user
        saveAccountCredential(next)
        showToast("已更新个人资料")
    }

    func uploadAccountAvatar(jpegData: Data) async throws {
        guard let cred = accountCredential else { throw AccountClientError.sessionExpired }
        let updatedCred = try await accountClient.uploadAvatar(credential: cred, jpegData: jpegData)
        saveAccountCredential(updatedCred)
        accountAvatarData = jpegData
        showToast("头像已上传")
    }

    func removeAccountDevice(_ deviceId: String) async {
        guard let cred = accountCredential else { return }
        do {
            let updated = try await accountClient.removeDevice(credential: cred, deviceId: deviceId)
            saveAccountCredential(updated)
            accountDevices.removeAll { $0.id == deviceId }
            showToast("已移除该设备")
        } catch {
            showToast("移除失败：\(error.localizedDescription)")
        }
    }

    func connectAccountRelayComputer(_ device: AccountDevice) async throws {
        guard let cred = accountCredential, let remote = device.remote else {
            throw DesktopPairingError.invalidPairingInput
        }
        let relay = try await accountClient.issueRelayPairingToken(credential: cred, targetDeviceId: device.id)
        saveAccountCredential(relay.updatedCredential)
        let origin = relay.relayOrigin ?? remote.origin
        let payload = DesktopPairingPayload(
            origin: origin,
            instanceId: remote.instanceId,
            token: relay.token,
            caBase64: remote.ca.isEmpty ? nil : remote.ca,
            requiresPrivateCA: !remote.ca.isEmpty
        )
        let deskCred = try await desktopClient.pair(payload: payload, deviceName: currentDeviceName(), computerName: device.name)
        persistDesktopCredential(deskCred)
        desktopStatusMessage = "已通过同账号中继连接：\(device.name)"
        await refreshRemoteSessions()
        await refreshDesktopExtensions()
        showToast("已连接电脑端：\(device.name)")
    }

    func logoutAccount() async {
        if let cred = accountCredential {
            await accountClient.logout(credential: cred)
        }
        accountCredential = nil
        accountAvatarData = nil
        accountDevices = []
        secrets.delete(account: Keys.accountCredentialKey)
    }

    /// Guideline 5.1.1(v): Permanently deletes account (or wipes local credentials & disconnects desktop when server deletion completes).
    func deleteAccount(password: String) async throws -> Bool {
        guard let cred = accountCredential else { return true }
        let serverDeleted = try await accountClient.deleteAccount(credential: cred, password: password)
        accountCredential = nil
        accountAvatarData = nil
        accountDevices = []
        secrets.delete(account: Keys.accountCredentialKey)
        disconnectDesktop()
        return serverDeleted
    }

    private func saveAccountCredential(_ cred: AccountCredential) {
        accountCredential = cred
        if let data = try? JSONEncoder().encode(cred), let str = String(data: data, encoding: .utf8) {
            try? secrets.save(secret: str, account: Keys.accountCredentialKey)
        }
    }

    func currentDeviceName() -> String {
        #if canImport(UIKit)
        return UIDevice.current.name
        #else
        return "iPhone"
        #endif
    }

    // MARK: - Automations & Background Execution & Mobile Skills

    func saveAutomationTask(_ task: AutomationTaskItem) throws {
        try AutomationValidator.validate(task)
        if let idx = automationTasks.firstIndex(where: { $0.id == task.id }) {
            automationTasks[idx] = task
        } else {
            automationTasks.insert(task, at: 0)
        }
        persistAutomations()
        scheduleLocalNotificationIfNeeded(for: task)
        scheduleNextBackgroundAutomationRefresh()
    }

    func deleteAutomationTask(_ id: String) {
        automationTasks.removeAll { $0.id == id }
        removeAutomationNotifications(for: id)
        persistAutomations()
    }

    func toggleAutomationTask(_ id: String) {
        guard let idx = automationTasks.firstIndex(where: { $0.id == id }) else { return }
        automationTasks[idx].enabled.toggle()
        persistAutomations()
        scheduleLocalNotificationIfNeeded(for: automationTasks[idx])
        scheduleNextBackgroundAutomationRefresh()
    }

    func scheduleNextBackgroundAutomationRefresh() {
        let enabledTasks = automationTasks.filter { $0.enabled && $0.schedule != .manual }
        guard !enabledTasks.isEmpty else { return }
        let req = BGAppRefreshTaskRequest(identifier: Self.automationBGTaskId)
        req.earliestBeginDate = Date(timeIntervalSinceNow: 15 * 60)
        try? BGTaskScheduler.shared.submit(req)
    }

    func runDueBackgroundAutomations() async {
        let now = Date()
        for task in automationTasks where task.enabled && task.schedule != .manual {
            let lastRun = automationRuns.first(where: { $0.taskId == task.id })?.startedAt
            let minGap: TimeInterval = task.schedule == .interval ? TimeInterval(max(15, task.intervalMinutes) * 60) : 12 * 3600
            if lastRun == nil || now.timeIntervalSince(lastRun!) >= minGap {
                await runAutomationNow(task)
            }
        }
        scheduleNextBackgroundAutomationRefresh()
    }

    /// Runs an automation task through the REAL multi-turn tool loop, enforcing allowWrite / allowNetwork / allowImageGeneration,
    /// injecting mobileSkills, saving a real navigable conversation, and posting a completion notification.
    func runAutomationNow(_ task: AutomationTaskItem) async {
        let conv = ChatConversation(title: "⏰ \(task.title)", folderId: task.workspaceFolderId, messages: [
            ChatMessage(role: .user, content: task.prompt)
        ])
        conversations.insert(conv, at: 0)
        persistConversations()

        let run = AutomationRunRecord(taskId: task.id, title: task.title, model: task.model, conversationId: conv.id)
        automationRuns.insert(run, at: 0)
        persistAutomations()

        guard let provider = providers.first(where: { $0.id == task.providerId }) else {
            finishAutomationRun(run.id, status: .failed, output: "未找到关联的 API 供应商")
            return
        }
        var targetProvider = provider
        targetProvider.selectedModel = task.model
        let key = loadApiKey(for: provider.id)

        var sysParts = [
            "You are executing a scheduled automation task titled '\(task.title)'. Deliver a concise actionable report."
        ]
        for skill in mobileSkills where skill.enabled {
            sysParts.append("## Skill: \(skill.name)\n\(skill.content)")
        }
        let toolsPayloadData = LocalSandboxToolEngine.toolsSchemaData(
            taskMode: .smart,
            allowWrite: task.allowWrite,
            allowNetwork: task.allowNetwork,
            allowImage: task.allowImageGeneration && multimodalSettings.image.isConfigured,
            allowMusic: false,
            allowVideo: false,
            allowSystemActions: false
        )

        var collected = ""
        var extraTurns: [AgentWireMessage] = []
        var toolRecords: [ToolCallRecord] = []
        var delivered: [DeliveredFile] = []

        do {
            for _ in 0..<12 {
                var roundText = ""
                var roundReasoning = ""
                var roundTools: [ToolCallPayload] = []

                let stream = await chatClient.streamCompletion(
                    provider: targetProvider,
                    apiKey: key,
                    messages: [ChatMessage(role: .user, content: task.prompt)],
                    extraToolTurns: extraTurns,
                    toolsJSONData: toolsPayloadData,
                    systemPrompt: sysParts.joined(separator: "\n\n"),
                    effort: .medium,
                    fastBoost: false
                )
                for try await delta in stream {
                    roundText += delta.contentDelta
                    roundReasoning += delta.reasoningDelta
                    if !delta.toolCalls.isEmpty { roundTools = delta.toolCalls }
                }
                collected += roundText
                if roundTools.isEmpty { break }

                extraTurns.append(.assistant(content: roundText, reasoning: roundReasoning.isEmpty ? nil : roundReasoning, toolCalls: roundTools))
                for call in roundTools {
                    let t0 = Date()
                    let res = await executeAgentTool(
                        call: call,
                        permission: task.allowWrite ? .auto : .readOnly,
                        allowWrite: task.allowWrite,
                        allowNetwork: task.allowNetwork,
                        allowImage: task.allowImageGeneration && multimodalSettings.image.isConfigured
                    )
                    toolRecords.append(ToolCallRecord(id: call.id, name: call.name, arguments: call.arguments, output: res.output, succeeded: res.succeeded, durationMs: Int(Date().timeIntervalSince(t0) * 1000)))
                    if let f = res.deliveredFile { delivered.append(f) }
                    extraTurns.append(.toolResult(toolCallId: call.id, name: call.name, content: res.output))
                }
            }
            let extracted = LocalDeliveryExtractor.extract(from: collected, messageId: run.id, workspaceDir: workspaceDirectoryURL())
            delivered.append(contentsOf: extracted)
            if let cIdx = conversations.firstIndex(where: { $0.id == conv.id }) {
                conversations[cIdx].messages.append(ChatMessage(
                    role: .assistant,
                    content: collected.isEmpty ? "执行成功" : collected,
                    modelLabel: ModelNameFormatter.displayTitle(for: task.model),
                    deliveredFiles: delivered,
                    toolCalls: toolRecords
                ))
                persistConversations()
            }
            let preview = collected.isEmpty ? "执行成功" : collected
            finishAutomationRun(run.id, status: .succeeded, output: preview)
            postBackgroundChatNotification(convId: conv.id, title: "自动化「\(task.title)」已完成", body: String(preview.prefix(90)))
            showToast("自动化任务「\(task.title)」执行完成")
        } catch {
            finishAutomationRun(run.id, status: .failed, output: error.localizedDescription)
            postBackgroundChatNotification(convId: conv.id, title: "自动化「\(task.title)」失败", body: error.localizedDescription)
            showToast("自动化任务失败：\(error.localizedDescription)")
        }
    }

    private func finishAutomationRun(_ runId: String, status: AutomationRunStatus, output: String) {
        guard let idx = automationRuns.firstIndex(where: { $0.id == runId }) else { return }
        automationRuns[idx].status = status
        automationRuns[idx].finishedAt = Date()
        automationRuns[idx].outputPreview = output
        persistAutomations()
    }

    private func removeAutomationNotifications(for taskId: String) {
        var ids = ["dsh-auto-\(taskId)"]
        for d in 1...7 { ids.append("dsh-auto-\(taskId)-wd-\(d)") }
        UNUserNotificationCenter.current().removePendingNotificationRequests(withIdentifiers: ids)
    }

    private func scheduleLocalNotificationIfNeeded(for task: AutomationTaskItem) {
        removeAutomationNotifications(for: task.id)
        guard task.enabled, task.schedule != .manual else { return }
        let taskId = task.id
        let title = task.title
        let schedule = task.schedule
        let intervalMinutes = task.intervalMinutes
        let wallTime = task.wallTime
        let weekdays = task.weekdays.isEmpty ? [1] : task.weekdays
        let onceDate = task.onceDate

        Task { @MainActor in
            let center = UNUserNotificationCenter.current()
            let granted = (try? await center.requestAuthorization(options: [.alert, .sound])) ?? false
            guard granted else { return }
            let parts = wallTime.split(separator: ":").compactMap { Int($0) }
            let hour = parts.first ?? 9
            let minute = parts.count > 1 ? parts[1] : 0

            func makeContent() -> UNMutableNotificationContent {
                let c = UNMutableNotificationContent()
                c.title = "DSHarness 定时任务"
                c.body = "点击立即执行：\(title)"
                c.sound = .default
                c.userInfo = ["automationTaskId": taskId]
                return c
            }

            switch schedule {
            case .manual:
                break
            case .interval:
                let trigger = UNTimeIntervalNotificationTrigger(timeInterval: TimeInterval(max(15, intervalMinutes) * 60), repeats: true)
                try? await center.add(UNNotificationRequest(identifier: "dsh-auto-\(taskId)", content: makeContent(), trigger: trigger))
            case .once:
                var dc: DateComponents
                if let onceDate {
                    dc = Calendar.current.dateComponents([.year, .month, .day], from: onceDate)
                } else {
                    dc = Calendar.current.dateComponents([.year, .month, .day], from: Date())
                }
                dc.hour = hour
                dc.minute = minute
                let trigger = UNCalendarNotificationTrigger(dateMatching: dc, repeats: false)
                try? await center.add(UNNotificationRequest(identifier: "dsh-auto-\(taskId)", content: makeContent(), trigger: trigger))
            case .daily:
                var dc = DateComponents()
                dc.hour = hour
                dc.minute = minute
                let trigger = UNCalendarNotificationTrigger(dateMatching: dc, repeats: true)
                try? await center.add(UNNotificationRequest(identifier: "dsh-auto-\(taskId)", content: makeContent(), trigger: trigger))
            case .weekly:
                // Fix: convert ISO weekday (1=Mon..7=Sun) to Apple Calendar weekday (1=Sun, 2=Mon..7=Sat)
                for iso in Set(weekdays) where (1...7).contains(iso) {
                    var dc = DateComponents()
                    dc.weekday = (iso == 7) ? 1 : (iso + 1)
                    dc.hour = hour
                    dc.minute = minute
                    let trigger = UNCalendarNotificationTrigger(dateMatching: dc, repeats: true)
                    try? await center.add(UNNotificationRequest(identifier: "dsh-auto-\(taskId)-wd-\(iso)", content: makeContent(), trigger: trigger))
                }
            }
        }
    }

    func upsertMobileSkill(_ skill: MobileSkill) {
        if let idx = mobileSkills.firstIndex(where: { $0.id == skill.id }) {
            mobileSkills[idx] = skill
        } else {
            mobileSkills.insert(skill, at: 0)
        }
        persistSkills()
    }

    func deleteMobileSkill(_ id: String) {
        mobileSkills.removeAll { $0.id == id }
        persistSkills()
    }

    /// Downloads a `SKILL.md` directly from GitHub/HTTPS URL (converting github.com/blob to raw.githubusercontent.com, 64KB cap).
    func installMobileSkillFromURL(_ rawURLString: String) async throws {
        var resolved = rawURLString.trimmingCharacters(in: .whitespacesAndNewlines)
        if resolved.contains("github.com") && resolved.contains("/blob/") {
            resolved = resolved
                .replacingOccurrences(of: "https://github.com/", with: "https://raw.githubusercontent.com/")
                .replacingOccurrences(of: "/blob/", with: "/")
        }
        guard let url = URL(string: resolved), url.scheme == "https" else {
            throw NSError(domain: "DSHSkill", code: 400, userInfo: [NSLocalizedDescriptionKey: "技能链接必须使用 HTTPS 地址"])
        }
        let (data, resp) = try await URLSession.shared.data(from: url)
        guard let http = resp as? HTTPURLResponse, (200..<300).contains(http.statusCode), data.count <= 65_536,
              let text = String(data: data, encoding: .utf8), !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else {
            throw NSError(domain: "DSHSkill", code: 422, userInfo: [NSLocalizedDescriptionKey: "技能文件无效或超过 64KB 上限"])
        }
        let name = url.deletingPathExtension().lastPathComponent
        upsertMobileSkill(MobileSkill(name: name.isEmpty ? "远程技能" : name, description: url.host ?? "HTTPS 技能", content: text))
        showToast("已安装技能：\(name)")
    }

    // MARK: - Provider & Keychain & Balance

    func hasApiKey(for providerId: String) -> Bool {
        configuredKeyProviderIds.contains(providerId) || !(secrets.load(account: "api.key.\(providerId)") ?? "").isEmpty
    }

    func loadApiKey(for providerId: String) -> String {
        secrets.load(account: "api.key.\(providerId)") ?? ""
    }

    @discardableResult
    func saveApiKey(_ key: String, for providerId: String) -> Bool {
        let trimmed = key.trimmingCharacters(in: .whitespacesAndNewlines)
        if trimmed.isEmpty {
            secrets.delete(account: "api.key.\(providerId)")
            configuredKeyProviderIds.remove(providerId)
            return true
        }
        do {
            try secrets.save(secret: trimmed, account: "api.key.\(providerId)")
            let verified = secrets.load(account: "api.key.\(providerId)") == trimmed
            if verified {
                configuredKeyProviderIds.insert(providerId)
                return true
            } else {
                showToast("API Key 保存校验失败，请重试")
                return false
            }
        } catch {
            showToast("API Key 保存失败：\(error.localizedDescription)")
            return false
        }
    }

    func refreshConfiguredKeyFlags() {
        configuredKeyProviderIds = Set(providers.compactMap { p in
            let k = secrets.load(account: "api.key.\(p.id)") ?? ""
            return k.isEmpty ? nil : p.id
        })
    }

    @discardableResult
    func upsertProvider(_ profile: ApiProviderProfile, apiKey: String) -> Bool {
        if let idx = providers.firstIndex(where: { $0.id == profile.id }) {
            providers[idx] = profile
        } else {
            providers.append(profile)
        }
        activeProviderId = profile.id
        let keySaved = saveApiKey(apiKey, for: profile.id)
        persistProviders()
        return keySaved
    }

    func deleteProvider(_ id: String) {
        guard id != ApiProviderProfile.defaultDeepSeek.id else {
            showToast("内置 DeepSeek 官方供应商不可删除")
            return
        }
        providers.removeAll { $0.id == id }
        secrets.delete(account: "api.key.\(id)")
        configuredKeyProviderIds.remove(id)
        if providers.isEmpty { providers = [.defaultDeepSeek] }
        if activeProviderId == id { activeProviderId = providers[0].id }
        persistProviders()
    }

    func selectModel(_ modelId: String, providerId: String) {
        activeProviderId = providerId
        if let idx = providers.firstIndex(where: { $0.id == providerId }) {
            providers[idx].selectedModel = modelId
            if !providers[idx].models.contains(modelId) {
                providers[idx].models.insert(modelId, at: 0)
            }
        }
        persistProviders()
    }

    /// Strict official DeepSeek balance query: only uses keys belonging strictly to `api.deepseek.com` so relay keys never leak.
    func refreshDeepSeekBalance() async {
        guard let ds = providers.first(where: {
            URL(string: $0.baseURL)?.host?.lowercased() == "api.deepseek.com"
        }) else {
            showToast("请先在官方 DeepSeek（api.deepseek.com）供应商配置 API Key")
            return
        }
        let key = loadApiKey(for: ds.id)
        guard !key.isEmpty else {
            showToast("请先填写官方 DeepSeek API Key")
            return
        }
        isLoadingBalance = true
        defer { isLoadingBalance = false }
        do {
            let info = try await mediaClient.fetchDeepSeekBalance(apiKey: key)
            deepSeekBalance = info
            if info.isLowBalance {
                showToast("⚠️ DeepSeek 余额较低（\(info.currency) \(info.totalBalance)）")
            }
        } catch {
            showToast("余额查询失败：\(error.localizedDescription)")
        }
    }

    func setReasoningEffort(_ effort: ReasoningEffort) {
        reasoningEffort = effort
        UserDefaults.standard.set(effort.rawValue, forKey: Keys.effort)
    }

    func toggleFastBoost() {
        fastBoost.toggle()
        UserDefaults.standard.set(fastBoost, forKey: Keys.fastBoost)
    }

    func setTaskMode(_ mode: ChatTaskMode) {
        taskMode = mode
        UserDefaults.standard.set(mode.rawValue, forKey: Keys.taskMode)
    }

    func setPermissionMode(_ mode: LocalPermissionMode) {
        permissionMode = mode
        UserDefaults.standard.set(mode.rawValue, forKey: Keys.permissionMode)
    }

    func setLanguagePreference(_ lang: AppLanguagePreference) {
        languagePreference = lang
        UserDefaults.standard.set(lang.rawValue, forKey: Keys.language)
    }

    func setSystemToolsEnabled(_ enabled: Bool) {
        systemToolsEnabled = enabled
        UserDefaults.standard.set(enabled, forKey: Keys.systemToolsEnabled)
    }

    // MARK: - Desktop Pairing, Extensions, Remote Sessions & Questions

    func pairDesktop(source: String, gatewayOrigin: String?, deviceName: String? = nil) async throws {
        let payload = try DesktopPairingParser.parse(source, gatewayOrigin: gatewayOrigin)
        let label = (deviceName?.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty == false)
            ? deviceName!.trimmingCharacters(in: .whitespacesAndNewlines)
            : currentDeviceName()
        let cred = try await desktopClient.pair(payload: payload, deviceName: label)
        persistDesktopCredential(cred)
        desktopStatusMessage = "已连接电脑端：\(cred.origin)"
        await refreshRemoteSessions()
        await refreshDesktopExtensions()
        await refreshDesktopProviders()
    }

    private func persistDesktopCredential(_ cred: DesktopCredential) {
        desktopCredential = cred
        if let data = try? JSONEncoder().encode(cred), let str = String(data: data, encoding: .utf8) {
            try? secrets.save(secret: str, account: Keys.desktopCredentialAccount)
        }
    }

    func disconnectDesktop() {
        Task { await desktopClient.disconnect() }
        desktopCredential = nil
        remoteSessions = []
        remoteTodos = []
        remoteCommands = []
        desktopProviders = []
        pendingQuestions = []
        pendingApprovals = []
        desktopPlugins = []
        desktopAutomations = []
        remoteRoots = []
        secrets.delete(account: Keys.desktopCredentialAccount)
        desktopStatusMessage = nil
    }

    func openRemoteSession(_ summary: RemoteSessionSummary) {
        if let existing = conversations.first(where: { $0.remoteSessionId == summary.id }) {
            selectConversation(existing.id)
        } else {
            let conv = ChatConversation(title: summary.title, isRemote: true, remoteSessionId: summary.id)
            conversations.insert(conv, at: 0)
            activeConversationId = conv.id
            persistConversations()
            Task { await syncRemoteConversation(localConvId: conv.id, sessionId: summary.id) }
        }
    }

    func syncRemoteConversation(localConvId: String, sessionId: String) async {
        async let msgs = try? desktopClient.fetchSessionMessages(sessionId: sessionId)
        async let q = try? desktopClient.pendingQuestions(sessionId: sessionId)
        async let a = try? desktopClient.pendingApprovals(sessionId: sessionId)
        async let todos = try? desktopClient.fetchSessionTodos(sessionId: sessionId)
        async let cmds = try? desktopClient.fetchSessionCommands(sessionId: sessionId)
        if let fetchedMsgs = await msgs, !fetchedMsgs.isEmpty,
           let idx = conversations.firstIndex(where: { $0.id == localConvId }) {
            conversations[idx].messages = fetchedMsgs
            persistConversations()
        }
        pendingQuestions = await q ?? []
        pendingApprovals = await a ?? []
        remoteTodos = await todos ?? []
        remoteCommands = await cmds ?? []
    }

    func refreshRemoteSessions() async {
        guard desktopCredential != nil else { return }
        do {
            remoteSessions = try await desktopClient.fetchSessions()
            remoteRoots = (try? await desktopClient.fetchRemoteRoots()) ?? []
            if let first = remoteSessions.first {
                await refreshRemoteSessionState(sessionId: first.id)
            }
        } catch {
            desktopStatusMessage = error.localizedDescription
        }
    }

    func refreshDesktopExtensions() async {
        guard desktopCredential != nil else { return }
        async let p = try? desktopClient.fetchDesktopExtensions(kind: "plugins")
        async let a = try? desktopClient.fetchDesktopExtensions(kind: "automations")
        desktopPlugins = await p ?? []
        desktopAutomations = await a ?? []
    }

    func refreshDesktopProviders() async {
        guard desktopCredential != nil else { return }
        desktopProviders = (try? await desktopClient.fetchDesktopProviders()) ?? []
    }

    func refreshRemoteSessionState(sessionId: String) async {
        async let q = try? desktopClient.pendingQuestions(sessionId: sessionId)
        async let a = try? desktopClient.pendingApprovals(sessionId: sessionId)
        async let todos = try? desktopClient.fetchSessionTodos(sessionId: sessionId)
        pendingQuestions = await q ?? []
        pendingApprovals = await a ?? []
        remoteTodos = await todos ?? []
    }

    func submitQuestionAnswer(sessionId: String, questionId: String, items: [UserQuestionAnswerItem]) async {
        do {
            try await desktopClient.answerQuestion(sessionId: sessionId, questionId: questionId, batch: UserQuestionAnswerBatch(answers: items))
            pendingQuestions.removeAll { $0.id == questionId }
            showToast("已提交回答给电脑端 Agent")
        } catch {
            showToast(error.localizedDescription)
        }
    }

    func submitQuestionAnswer(sessionId: String, questionId: String, answers: [String: [String]]) async {
        let items = answers.map { UserQuestionAnswerItem(header: $0.key, question: $0.key, selected: $0.value) }
        await submitQuestionAnswer(sessionId: sessionId, questionId: questionId, items: items)
    }

    func submitApproval(sessionId: String, approvalId: String, allowOnce: Bool) async {
        do {
            try await desktopClient.decideApproval(sessionId: sessionId, approvalId: approvalId, allowOnce: allowOnce)
            pendingApprovals.removeAll { $0.id == approvalId }
            showToast(allowOnce ? "已允许本次执行" : "已拒绝操作")
        } catch {
            showToast(error.localizedDescription)
        }
    }

    // MARK: - Plugins & DeepSeek Import

    func setPluginSafeMode(_ enabled: Bool) {
        pluginSafeMode = enabled
        UserDefaults.standard.set(enabled, forKey: Keys.pluginSafeMode)
        showToast(enabled ? "已开启安全模式（暂挂全部插件）" : "已退出安全模式")
    }

    func setCustomMarketplaceURL(_ urlString: String) {
        customMarketplaceURL = urlString.trimmingCharacters(in: .whitespacesAndNewlines)
        UserDefaults.standard.set(customMarketplaceURL, forKey: Keys.customMarketplaceURL)
    }

    func refreshMarketplace() async {
        isRefreshingMarketplace = true
        defer { isRefreshingMarketplace = false }
        do {
            let targetURL = URL(string: customMarketplaceURL) ?? GoPluginMarketplace.officialCatalogURL
            let doc = try await GoPluginMarketplace.fetchCatalog(from: targetURL)
            marketplaceEntries = doc.plugins
        } catch {
            showToast("拉取远程插件目录失败，已展示内置精选插件")
        }
    }

    func installPluginJSON(_ raw: String) throws {
        let plugin = try GoPluginCodec.decode(raw)
        if let idx = installedPlugins.firstIndex(where: { $0.id == plugin.id }) {
            installedPlugins[idx] = plugin
        } else {
            installedPlugins.insert(plugin, at: 0)
        }
        // Exclusive pet activation when installing a pet plugin
        if plugin.pet != nil {
            for other in installedPlugins where other.pet != nil && other.id != plugin.id {
                enabledPluginIds.remove(other.id)
            }
        }
        enabledPluginIds.insert(plugin.id)
        persistPlugins()
        showToast("已安装并启用「\(plugin.name)」")
    }

    func togglePlugin(_ id: String) {
        if enabledPluginIds.contains(id) {
            enabledPluginIds.remove(id)
        } else {
            if let target = installedPlugins.first(where: { $0.id == id }) {
                if target.pet != nil {
                    for other in installedPlugins where other.pet != nil && other.id != id {
                        enabledPluginIds.remove(other.id)
                    }
                }
                if target.theme != nil {
                    for other in installedPlugins where other.theme != nil && other.id != id {
                        enabledPluginIds.remove(other.id)
                    }
                }
            }
            enabledPluginIds.insert(id)
        }
        persistPlugins()
    }

    func uninstallPlugin(_ id: String) {
        installedPlugins.removeAll { $0.id == id }
        enabledPluginIds.remove(id)
        persistPlugins()
    }

    func importDeepSeekExport(data: Data) {
        do {
            let imported = try DeepSeekChatImporter.importConversations(from: data)
            guard !imported.isEmpty else {
                showToast("未在文件中识别到可导入的 DeepSeek 会话")
                return
            }
            conversations.insert(contentsOf: imported, at: 0)
            activeConversationId = imported.first?.id
            persistConversations()
            showToast("成功导入 \(imported.count) 条 DeepSeek 对话")
        } catch {
            showToast("导入失败：\(error.localizedDescription)")
        }
    }

    // MARK: - Appearance & Updates

    func setVisualTheme(_ theme: AppVisualTheme) {
        visualTheme = theme
        UserDefaults.standard.set(theme.rawValue, forKey: Keys.visualTheme)
    }

    func setGlassIntensity(_ intensity: GlassIntensityPreference) {
        glassIntensity = intensity
        UserDefaults.standard.set(intensity.rawValue, forKey: Keys.glassIntensity)
    }

    func setFeatureTileIconStyle(_ style: FeatureTileIconStyle) {
        featureTileIconStyle = style
        UserDefaults.standard.set(style.rawValue, forKey: Keys.featureTileIconStyle)
    }

    func setColorSchemePreference(_ pref: AppColorSchemePreference) {
        colorSchemePreference = pref
        UserDefaults.standard.set(pref.rawValue, forKey: Keys.colorScheme)
    }

    /// Selecting an official OKLCH preset disables conflicting accent-overriding theme plugins so the user's pick ALWAYS takes effect immediately!
    func selectAccent(id: String) {
        accentId = id
        UserDefaults.standard.set(id, forKey: Keys.accentId)
        for p in installedPlugins where p.theme != nil && enabledPluginIds.contains(p.id) {
            enabledPluginIds.remove(p.id)
        }
        persistPlugins()
    }

    func setCustomAccent(_ rgb: DshRGB) {
        customAccentRGB = rgb
        accentId = DshAccent.customId
        UserDefaults.standard.set(accentId, forKey: Keys.accentId)
        UserDefaults.standard.set(rgb.hexString, forKey: Keys.customAccentHex)
        for p in installedPlugins where p.theme != nil && enabledPluginIds.contains(p.id) {
            enabledPluginIds.remove(p.id)
        }
        persistPlugins()
    }

    func setAppIcon(_ icon: OfficialAppIcon) {
        selectedAppIcon = icon
        UserDefaults.standard.set(icon.rawValue, forKey: Keys.appIcon)
    }

    func setSlimMode(_ enabled: Bool) {
        slimMode = enabled
        UserDefaults.standard.set(enabled, forKey: Keys.slimMode)
    }

    func setAutoCheckUpdates(_ enabled: Bool) {
        autoCheckUpdates = enabled
        UserDefaults.standard.set(enabled, forKey: Keys.autoCheckUpdate)
    }

    func setUpdateRepo(_ repo: String) {
        let trimmed = repo.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return }
        updateRepo = trimmed
        UserDefaults.standard.set(trimmed, forKey: Keys.updateRepo)
    }

    func ignoreUpdateTag(_ tag: String) {
        ignoredUpdateTag = tag
        UserDefaults.standard.set(tag, forKey: Keys.ignoredUpdateTag)
        showUpdateSheet = false
    }

    func checkForUpdates(silentIfLatest: Bool = false) async {
        #if APPSTORE
        if !silentIfLatest {
            updateCheckMessage = "当前版本 v\(currentAppVersionString) 通过 App Store / TestFlight 分发与更新"
        }
        return
        #else
        isCheckingUpdate = true
        defer { isCheckingUpdate = false }
        do {
            let info = try await AppUpdateChecker.checkLatest(repo: updateRepo, currentVersion: currentAppVersionString)
            latestRelease = info
            if info.isUpdateAvailable {
                updateCheckMessage = "发现新版本 \(info.tagName)"
                let lastPrompt = UserDefaults.standard.double(forKey: Keys.lastUpdatePromptAt)
                let cooledDown = Date().timeIntervalSince1970 - lastPrompt > 6 * 3600
                if !silentIfLatest || (info.tagName != ignoredUpdateTag && cooledDown) {
                    UserDefaults.standard.set(Date().timeIntervalSince1970, forKey: Keys.lastUpdatePromptAt)
                    showUpdateSheet = true
                }
            } else if !silentIfLatest {
                updateCheckMessage = "当前已是最新版本 v\(currentAppVersionString)"
            }
        } catch {
            if !silentIfLatest {
                updateCheckMessage = "检查更新失败：\(error.localizedDescription)"
            }
        }
        #endif
    }

    func showToast(_ message: String) {
        bannerToast = message
        Task {
            try? await Task.sleep(for: .seconds(2.6))
            if bannerToast == message { bannerToast = nil }
        }
    }

    // MARK: - Persistence Helpers

    private func loadPersistedState() {
        let ud = UserDefaults.standard
        if let data = ud.data(forKey: Keys.conversations), let decoded = try? JSONDecoder().decode([ChatConversation].self, from: data) { conversations = decoded }
        if let data = ud.data(forKey: Keys.folders), let decoded = try? JSONDecoder().decode([WorkspaceFolder].self, from: data) { folders = decoded }
        if let data = ud.data(forKey: Keys.providers), let decoded = try? JSONDecoder().decode([ApiProviderProfile].self, from: data), !decoded.isEmpty {
            providers = decoded
        } else {
            providers = [.defaultDeepSeek]
        }
        activeProviderId = ud.string(forKey: Keys.activeProviderId) ?? providers[0].id
        refreshConfiguredKeyFlags()
        if let raw = ud.string(forKey: Keys.visualTheme), let t = AppVisualTheme(rawValue: raw) { visualTheme = t }
        if let raw = ud.string(forKey: Keys.glassIntensity), let g = GlassIntensityPreference(rawValue: raw) { glassIntensity = g }
        if let raw = ud.string(forKey: Keys.featureTileIconStyle), let f = FeatureTileIconStyle(rawValue: raw) { featureTileIconStyle = f }
        if let raw = ud.string(forKey: Keys.colorScheme), let c = AppColorSchemePreference(rawValue: raw) { colorSchemePreference = c }
        if let raw = ud.string(forKey: Keys.language), let l = AppLanguagePreference(rawValue: raw) { languagePreference = l }
        if let acc = ud.string(forKey: Keys.accentId) { accentId = acc }
        if let hex = ud.string(forKey: Keys.customAccentHex), let rgb = DshRGB(hexString: hex) { customAccentRGB = rgb }
        if let raw = ud.string(forKey: Keys.appIcon), let ic = OfficialAppIcon(rawValue: raw) { selectedAppIcon = ic }
        slimMode = ud.bool(forKey: Keys.slimMode)
        pluginSafeMode = ud.bool(forKey: Keys.pluginSafeMode)
        customMarketplaceURL = ud.string(forKey: Keys.customMarketplaceURL) ?? ""
        ignoredUpdateTag = ud.string(forKey: Keys.ignoredUpdateTag) ?? ""
        if let raw = ud.string(forKey: Keys.effort), let e = ReasoningEffort(rawValue: raw) { reasoningEffort = e }
        fastBoost = ud.bool(forKey: Keys.fastBoost)
        if let raw = ud.string(forKey: Keys.permissionMode), let p = LocalPermissionMode(rawValue: raw) { permissionMode = p }
        if let raw = ud.string(forKey: Keys.taskMode), let tm = ChatTaskMode(rawValue: raw) { taskMode = tm }
        if ud.object(forKey: Keys.autoCheckUpdate) != nil { autoCheckUpdates = ud.bool(forKey: Keys.autoCheckUpdate) }
        if ud.object(forKey: Keys.systemToolsEnabled) != nil { systemToolsEnabled = ud.bool(forKey: Keys.systemToolsEnabled) }
        if let repo = ud.string(forKey: Keys.updateRepo), !repo.isEmpty { updateRepo = repo }
        if let raw = ud.string(forKey: Keys.localModelSource), let s = ModelDownloadSource(rawValue: raw) { localModelSource = s }
        activeLocalChatModelId = ud.string(forKey: Keys.activeLocalChatModel)
        activeLocalImageModelId = ud.string(forKey: Keys.activeLocalImageModel)
        if let data = ud.data(forKey: Keys.multimodalSettings), let m = try? JSONDecoder().decode(MultimodalSettings.self, from: data) { multimodalSettings = m }
        if let data = ud.data(forKey: Keys.automationTasks), let t = try? JSONDecoder().decode([AutomationTaskItem].self, from: data) { automationTasks = t }
        if let data = ud.data(forKey: Keys.automationRuns), let r = try? JSONDecoder().decode([AutomationRunRecord].self, from: data) { automationRuns = r }
        if let data = ud.data(forKey: Keys.mobileSkills), let s = try? JSONDecoder().decode([MobileSkill].self, from: data) { mobileSkills = s }
        if let data = ud.data(forKey: Keys.installedPlugins), let decoded = try? JSONDecoder().decode([GoPlugin].self, from: data) { installedPlugins = decoded }
        if let ids = ud.array(forKey: Keys.enabledPluginIds) as? [String] { enabledPluginIds = Set(ids) }
        if let rawCred = secrets.load(account: Keys.desktopCredentialAccount), let credData = rawCred.data(using: .utf8),
           let cred = try? JSONDecoder().decode(DesktopCredential.self, from: credData) { desktopCredential = cred }
        if let rawAcc = secrets.load(account: Keys.accountCredentialKey), let accData = rawAcc.data(using: .utf8),
           let acc = try? JSONDecoder().decode(AccountCredential.self, from: accData) { accountCredential = acc }
    }

    private func seedBundledPluginsIfNeeded() {
        guard installedPlugins.isEmpty else { return }
        let names = ["go.official.liquid.aurora", "dsh.pet.deepy.whale", "dsh.pet.whale.girl"]
        for name in names {
            if let url = Bundle.main.url(forResource: name, withExtension: "json", subdirectory: "Marketplace")
                ?? Bundle.main.url(forResource: name, withExtension: "json"),
               let text = try? String(contentsOf: url, encoding: .utf8),
               let plugin = try? GoPluginCodec.decode(text) {
                installedPlugins.append(plugin)
            }
        }
        // Do NOT auto-enable go.official.liquid.aurora so all 6 OKLCH official accents work cleanly and home bottom bar stays uncluttered (matching Android 40_chat_default_bottom_no_chips)
        persistPlugins()
    }

    private func persistConversations() {
        if let data = try? JSONEncoder().encode(conversations) { UserDefaults.standard.set(data, forKey: Keys.conversations) }
    }

    private func persistFolders() {
        if let data = try? JSONEncoder().encode(folders) { UserDefaults.standard.set(data, forKey: Keys.folders) }
    }

    private func persistProviders() {
        if let data = try? JSONEncoder().encode(providers) { UserDefaults.standard.set(data, forKey: Keys.providers) }
        UserDefaults.standard.set(activeProviderId, forKey: Keys.activeProviderId)
    }

    private func persistPlugins() {
        if let data = try? JSONEncoder().encode(installedPlugins) { UserDefaults.standard.set(data, forKey: Keys.installedPlugins) }
        UserDefaults.standard.set(Array(enabledPluginIds), forKey: Keys.enabledPluginIds)
    }

    private func persistAutomations() {
        if let data = try? JSONEncoder().encode(automationTasks) { UserDefaults.standard.set(data, forKey: Keys.automationTasks) }
        if let data = try? JSONEncoder().encode(automationRuns) { UserDefaults.standard.set(data, forKey: Keys.automationRuns) }
    }

    private func persistSkills() {
        if let data = try? JSONEncoder().encode(mobileSkills) { UserDefaults.standard.set(data, forKey: Keys.mobileSkills) }
    }
}
