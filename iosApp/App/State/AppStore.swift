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

public enum WorkspaceBindingTarget: Sendable, Equatable {
    case activeConversation
    case explicit(String?)
}

public struct WorkspaceFileEntry: Identifiable, Sendable, Equatable {
    public var id: String { relativePath }
    public let name: String
    public let relativePath: String
    public let isDirectory: Bool
    public let sizeBytes: Int64
    public let modifiedAt: Date?
    public let url: URL
}

@Observable
@MainActor
final class ComposerDraftModel {
    var text: String = ""
}

@Observable
@MainActor
final class AppStore {
    static let automationBGTaskId = "top.dsharnessgo.ios.automation"
    static weak var sharedLiveInstance: AppStore?

    nonisolated static var savedLanguage: AppLanguagePreference {
        UserDefaults.standard.string(forKey: Keys.language).flatMap(AppLanguagePreference.init(rawValue:)) ?? .system
    }

    enum Keys {
        static let conversations = "dsh.ios.conversations.v1"
        static let folders = "dsh.ios.folders.v1"
        static let providers = "dsh.ios.providers.v1"
        static let activeProviderId = "dsh.ios.activeProviderId"
        static let visualTheme = "dsh.ios.visualTheme"
        static let glassIntensity = "dsh.ios.glassIntensity"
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
        static let liveVoiceSettings = "dsh.ios.liveVoice.v1"
        static let permissionMode = "dsh.ios.permissionMode"
        static let taskMode = "dsh.ios.taskMode"
        static let language = "dsh.ios.language"
        static let mobileSkills = "dsh.ios.mobileSkills.v1"
        static let nativeCapabilities = "dsh.ios.nativeCapabilities.v1"
        static let systemToolsEnabled = "dsh.ios.systemToolsEnabled"
        static let petPositionX = "dsh.ios.petPosX"
        static let petPositionY = "dsh.ios.petPosY"
        static let workspaceEnvironment = "dsh.ios.workspaceEnvironment"
    }

    // MARK: - Services
    let secrets: SecretStorage
    let conversationDiskStore: ConversationDiskStore
    let userDefaults: UserDefaults
    let storageRootURL: URL?
    let enableSystemSideEffects: Bool
    let chatClient = OpenAIChatClient()
    let desktopClient: DesktopGatewayClient
    let accountClient: AccountClient
    let mediaClient = MediaGenerationClient()
    let ttsClient = ExpressiveTTSClient()

    // MARK: - Conversations, Workspace & Attachments
    var conversations: [ChatConversation] = []
    var unhydratedConversationIds: Set<String> = []
    var folders: [WorkspaceFolder] = []
    var activeConversationId: String? {
        didSet {
            if activeConversationId != oldValue {
                syncActiveComposerDraft()
            }
        }
    }
    var temporaryConversationId: String?
    var isTemporaryChat: Bool {
        !isDesktopMode && temporaryConversationId != nil && activeConversationId == temporaryConversationId
    }
    /// Local Phone-only conversation history (cleanly separated from Desktop sessions).
    var historyConversations: [ChatConversation] {
        conversations.filter { !$0.isRemote && $0.id != temporaryConversationId }
    }
    var permissionMode: LocalPermissionMode = .auto
    let composerDraft = ComposerDraftModel()
    @ObservationIgnored private var draftTextsByConv: [String: String] = [:]
    var composerStatesByConv: [String: ConversationComposerState] = [:]
    var messageQueuesByConv: [String: [QueuedPrompt]] = [:]
    var timelinesByConv: [String: ExecutionTimelineSnapshot] = [:]
    var conversationStepHistory: [String: [ToolCallRecord]] = [:]
    var streamingConversationIds: Set<String> = []
    var isAppInBackground = false
    var refreshSystemPermissionsTrigger = 0
    @ObservationIgnored var activeStreamTasksByConv: [String: Task<Void, Never>] = [:]
    @ObservationIgnored var activeStreamTokensByConv: [String: UUID] = [:]
    @ObservationIgnored var streamStartDatesByConv: [String: Date] = [:]

    // Per-conversation suspended approval gates for Ask/Auto write/delete/network/system tool calls
    var pendingLocalApprovalsByConv: [String: LocalToolApprovalRequest] = [:]
    @ObservationIgnored var localApprovalContinuationsByConv: [String: CheckedContinuation<Bool, Never>] = [:]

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
    @ObservationIgnored var downloadTasks: [String: Task<Void, Never>] = [:]
    @ObservationIgnored var downloadTokensByModelId: [String: UUID] = [:]
    var multimodalSettings = MultimodalSettings()
    var liveVoiceSettings = LiveVoiceSettings()
    /// Transient override within an active Live Voice session if the user manually picks another route.
    var liveVoiceSessionRouteOverride: LiveVoiceModelRouteCandidate?
    var installedVoicePackIds: Set<String> = []
    var voicePackDownloadProgress: [String: Double] = [:]
    var voicePackDownloadStatus: [String: String] = [:]
    var voicePackDownloadErrors: [String: String] = [:]
    var voicePackDownloadTasks: [String: Task<Void, Never>] = [:]

    // MARK: - Account & Computers & Desktop DSH
    var accountCredential: AccountCredential?
    var accountAuthState: AccountAuthState = .signedOut
    var expiredAccountDisplayHint: AccountDisplayHint?
    var accountAuthGeneration: UInt64 = 0
    /// Monotonic token rotation revision within a login generation — prevents slow concurrent V1 responses from overwriting V2!
    var accountTokenVersion: UInt64 = 0
    var accountAvatarData: Data?
    var accountDevices: [AccountDevice] = []
    var accountSyncError: String?
    /// Single-source-of-truth convenience flag derived directly from `accountAuthState`.
    var accountSessionExpired: Bool {
        accountAuthState == .expiredReauthRequired
    }
    var hasUsableAccountSession: Bool {
        accountCredential != nil
            && accountAuthState != .signedOut
            && accountAuthState != .expiredReauthRequired
    }
    var activeDevicesRefreshTask: Task<Void, Never>?
    var desktopCredential: DesktopCredential?
    var workspaceEnvironment: AppWorkspaceEnvironment = .phone {
        didSet {
            if workspaceEnvironment != oldValue {
                syncActiveComposerDraft()
            }
        }
    }
    var remoteWorkspaces: [RemoteChatWorkspace] = []
    var selectedRemoteWorkspaceId: String?
    var activeRemoteSessionId: String? {
        didSet {
            if activeRemoteSessionId != oldValue {
                syncActiveComposerDraft()
            }
        }
    }
    var remoteSessions: [RemoteSessionSummary] = []
    var remoteMessagesBySessionId: [String: [ChatMessage]] = [:]
    var remoteHasMoreBySessionId: [String: Bool] = [:]
    var remoteEarliestSeqBySessionId: [String: Int] = [:]
    var remoteTodosBySessionId: [String: [RemoteTodoItem]] = [:]
    var remoteSyncedUpdatedAtBySessionId: [String: Int64] = [:]
    var remoteHistoryVerifiedAtBySessionId: [String: Date] = [:]
    var remoteExtrasSyncedAtBySessionId: [String: Date] = [:]
    var hasSyncedDesktopListInSession: Bool = false
    var liveRemoteStreamMessagesBySessionId: [String: ChatMessage] = [:]
    var remoteSessionModels: RemoteSessionModels?
    var remoteModelCatalog: RemoteSessionModels?
    var remoteAgentPresets: [RemoteAgentPreset] = []
    var remoteTodos: [RemoteTodoItem] = []
    var remoteCommands: [RemoteSlashCommand] = []
    var pendingQuestions: [PendingQuestion] = []
    var pendingApprovals: [PendingApproval] = []
    var desktopPlugins: [DesktopExtensionItem] = []
    var desktopAutomations: [DesktopExtensionItem] = []
    var remoteRoots: [RemoteWorkspaceRoot] = []
    var desktopStatusMessage: String?
    var desktopSyncError: String?
    var remoteHistoryError: String?
    var desktopEventsConnected: Bool = false
    var isRefreshingDesktopSessions: Bool = false
    var isLoadingRemoteHistory: Bool = false
    var isLoadingOlderRemoteHistory: Bool = false
    var desktopEventsTask: Task<Void, Never>?
    var desktopDebounceRefreshTask: Task<Void, Never>?
    var desktopDebounceRefreshTasksBySessionId: [String: Task<Void, Never>] = [:]
    var pendingRemoteModelTask: Task<Void, Never>?
    var preferredRemoteModelBySessionId: [String: RemoteModelSelection] = [:]
    var lastRelayAccountCheckAt: Date?
    var activeRelayCredentialTask: Task<AccountCredential?, Never>?
    var remoteLiveTurnKeysBySessionId: [String: (turn: Int, step: Int)] = [:]
    @ObservationIgnored var remoteLiveBlocksBySessionId: [String: [Int: (isReasoning: Bool, text: String)]] = [:]
    var remoteLiveToolCallsBySessionId: [String: [ToolCallRecord]] = [:]
    @ObservationIgnored var remoteLiveCoalescersBySessionId: [String: StreamingDeltaCoalescer] = [:]
    /// Per-session active outbound desktop send request IDs so failed sends only roll back their own request.
    var activeDesktopSendRequestIdsBySessionId: [String: Set<String>] = [:]

    // MARK: - Automations & Mobile Skills & System Actions
    var automationTasks: [AutomationTaskItem] = []
    var automationRuns: [AutomationRunRecord] = []
    var mobileSkills: [MobileSkill] = []
    var nativeCapabilitySettings = NativeCapabilitySettings() {
        didSet {
            userDefaults.set(try? JSONEncoder().encode(nativeCapabilitySettings), forKey: Keys.nativeCapabilities)
            userDefaults.set(systemToolsEnabled, forKey: Keys.systemToolsEnabled)
        }
    }
    var systemToolsEnabled: Bool {
        nativeCapabilitySettings.systemActions || nativeCapabilitySettings.calendarAndReminders
    }

    // MARK: - Appearance, Language & Plugins
    var visualTheme: AppVisualTheme = .liquidClear
    var glassIntensity: GlassIntensityPreference = .balanced
    var colorSchemePreference: AppColorSchemePreference = .system
    var languagePreference: AppLanguagePreference = .system
    var accentId: String = DshAccent.mist.id
    var customAccentRGB: DshRGB = DshRGB(hex: 0x4B67B4)
    var selectedAppIcon: OfficialAppIcon = .mist
    var slimMode: Bool = false
    var installedPlugins: [GoPlugin] = []
    var pluginMutationRevision: Int = 0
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

    init(
        secrets: SecretStorage = AppleKeychainStore(),
        conversationDiskStore: ConversationDiskStore? = nil,
        userDefaults: UserDefaults = .standard,
        storageRootURL: URL? = nil,
        accountClient: AccountClient = AccountClient(),
        desktopClient: DesktopGatewayClient = DesktopGatewayClient(),
        enableSystemSideEffects: Bool = true,
        autoRunLaunchTasks: Bool = true
    ) {
        self.secrets = secrets
        self.userDefaults = userDefaults
        self.storageRootURL = storageRootURL
        self.enableSystemSideEffects = enableSystemSideEffects
        self.accountClient = accountClient
        self.desktopClient = desktopClient
        if let conversationDiskStore {
            self.conversationDiskStore = conversationDiskStore
        } else if let storageRootURL {
            self.conversationDiskStore = ConversationDiskStore(
                directoryURL: storageRootURL.appendingPathComponent("conversations", isDirectory: true)
            )
        } else {
            self.conversationDiskStore = ConversationDiskStore()
        }
        self.activeTerminalTabId = terminalTabs[0].id
        if enableSystemSideEffects {
            Self.sharedLiveInstance = self
        }
        loadPersistedState()
        if enableSystemSideEffects {
            applyPendingVoiceBootstrapIfNeeded()
        }
        if enableSystemSideEffects {
            seedBundledPluginsIfNeeded()
        }
        scanDownloadedLocalModels()
        scanInstalledVoicePacks()
        let localConvs = conversations.filter { !$0.isRemote }
        if localConvs.isEmpty {
            let welcome = ChatConversation(title: "新会话")
            conversations.insert(welcome, at: 0)
            activeConversationId = welcome.id
        } else {
            activeConversationId = localConvs.first(where: { !$0.isArchived })?.id ?? localConvs.first?.id
        }
        if !unhydratedConversationIds.isEmpty {
            hydrateRemainingConversationsInBackground()
        }
        if accountCredential == nil && desktopCredential != nil {
            // Defense-in-depth: never leave a stale desktop pairing active when logged out.
            disconnectDesktop()
        } else if desktopCredential == nil {
            workspaceEnvironment = .phone
        }
        // Hydrate disk desktop cache immediately (< 10ms) if both credentials exist,
        // then serialize account verification BEFORE desktop relay recovery so expired tokens never race ahead!
        if let acc = accountCredential {
            accountAvatarData = loadCachedAvatar(userId: acc.userId)
            if let cred = desktopCredential {
                restoreDesktopCacheFromDisk(instanceId: cred.instanceId)
            }
            if autoRunLaunchTasks {
                let launchGen = accountAuthGeneration
                Task { [weak self] in
                    guard let self else { return }
                    await self.refreshAccountDevices()
                    guard self.accountAuthGeneration == launchGen, self.hasUsableAccountSession else { return }
                    await self.refreshAccountAvatar()
                    if let cred = self.desktopCredential,
                       self.accountAuthGeneration == launchGen,
                       self.hasUsableAccountSession {
                        await self.desktopClient.restore(credential: cred) { [weak self] forceRefresh in
                            guard let self else { return nil }
                            return await self.freshAccountCredentialForRelay(forceRefresh: forceRefresh)
                        }
                        if let renewed = try? await self.desktopClient.renewSession() {
                            self.persistDesktopCredential(renewed)
                        }
                        guard self.accountAuthGeneration == launchGen, self.hasActiveDesktopConnection else { return }
                        await self.refreshRemoteSessions()
                        await self.refreshDesktopCatalogs()
                        await self.refreshDesktopProviders()
                        await self.refreshDesktopExtensions()
                        self.startDesktopEventsLoop()
                    }
                }
            }
        }
    }

    // MARK: - Localization Helper

    func t(_ zh: String) -> String {
        L10n.t(zh, lang: languagePreference)
    }

    // MARK: - Computed Properties

    var hasActiveDesktopConnection: Bool {
        hasUsableAccountSession && desktopCredential != nil
    }

    var isDesktopMode: Bool {
        hasActiveDesktopConnection && workspaceEnvironment == .desktop
    }

    var desktopDisplayName: String {
        let name = desktopCredential?.computerName?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        if !name.isEmpty { return name }
        if let origin = desktopCredential?.origin, !origin.isEmpty { return origin }
        return t("电脑端")
    }

    /// Official Desktop visible sessions (excludes subagent child sessions & other blank drafts).
    var visibleRemoteSessions: [RemoteSessionSummary] {
        remoteSessions
            .filter { !$0.isSubagent && (!$0.blank || $0.id == activeRemoteSessionId) }
            .sorted { $0.updatedAtMs > $1.updatedAtMs }
    }

    var activeRemoteSession: RemoteSessionSummary? {
        guard let sid = activeRemoteSessionId else { return nil }
        return remoteSessions.first(where: { $0.id == sid })
    }

    var activeRemoteHasMore: Bool {
        guard let sid = activeRemoteSessionId else { return false }
        return remoteHasMoreBySessionId[sid] == true
    }

    var activeRemoteWorkspace: RemoteChatWorkspace? {
        if let wid = activeRemoteSession?.workspaceId ?? selectedRemoteWorkspaceId,
           let found = remoteWorkspaces.first(where: { $0.id == wid }) {
            return found
        }
        return remoteWorkspaces.first
    }

    var effectiveRemoteModels: RemoteSessionModels? {
        if let sm = remoteSessionModels, !sm.groups.isEmpty { return sm }
        if let cat = remoteModelCatalog, !cat.groups.isEmpty {
            if let cur = remoteSessionModels?.current, !cur.model.isEmpty {
                return RemoteSessionModels(current: cur, routable: cat.routable, groups: cat.groups)
            }
            return cat
        }
        if !desktopProviders.isEmpty {
            let groups = desktopProviders.compactMap { p -> RemoteModelProviderGroup? in
                let ms = p.models.filter { !$0.isEmpty }.map { RemoteModelView(id: $0, name: $0) }
                guard !ms.isEmpty else { return nil }
                return RemoteModelProviderGroup(id: p.id, name: p.name, models: ms)
            }
            if let firstG = groups.first, let firstM = firstG.models.first {
                let cur = remoteSessionModels?.current ?? RemoteModelSelection(provider: firstG.id, model: firstM.id)
                return RemoteSessionModels(current: cur, routable: true, groups: groups)
            }
        }
        return remoteSessionModels ?? remoteModelCatalog
    }

    var activeRemoteModelId: String {
        effectiveRemoteModels?.current.model.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
    }

    var activeRemoteProviderName: String {
        let pid = effectiveRemoteModels?.current.provider ?? ""
        return effectiveRemoteModels?.groups.first(where: { $0.id == pid })?.name ?? pid
    }

    var activeRemoteEffortLabel: String? {
        guard let eff = effectiveRemoteModels?.current.reasoningEffort, !eff.isEmpty else { return nil }
        switch eff.lowercased() {
        case "off", "none": return t("关闭")
        case "low": return t("低")
        case "medium": return t("中")
        case "high": return t("高")
        case "xhigh", "max", "ultra": return "Ultra"
        default: return eff
        }
    }

    /// True iff the *currently visible* conversation/session is actively streaming.
    var isCurrentlyStreaming: Bool {
        if isDesktopMode {
            guard let sid = activeRemoteSessionId else { return false }
            return liveRemoteStreamMessagesBySessionId[sid] != nil
                || remoteSessions.first(where: { $0.id == sid })?.running == true
        }
        return streamingConversationIds.contains(activeConversation.id)
    }

    /// Active-conversation local streaming status (scoped strictly to the active conversation so other tasks never bleed in).
    var isStreaming: Bool {
        isConversationStreaming(activeConversation.id)
    }

    /// True if ANY phone conversation or active desktop session is running (used by ambient companion pet).
    var isAnyConversationStreaming: Bool {
        !streamingConversationIds.isEmpty
            || (isDesktopMode && isCurrentlyStreaming)
    }

    var hasAnyPendingApproval: Bool {
        !pendingQuestions.isEmpty || !pendingApprovals.isEmpty || !pendingLocalApprovalsByConv.isEmpty
    }

    func isConversationStreaming(_ conversationId: String) -> Bool {
        if conversationId.hasPrefix("desktop-") {
            let sid = String(conversationId.dropFirst("desktop-".count))
            guard !sid.isEmpty, sid != "draft" else { return false }
            return liveRemoteStreamMessagesBySessionId[sid] != nil
                || remoteSessions.first(where: { $0.id == sid })?.running == true
        }
        return streamingConversationIds.contains(conversationId)
    }

    /// Per-conversation task mode for the active phone conversation (always `.chat` in Desktop mode).
    var taskMode: ChatTaskMode {
        get {
            guard !isDesktopMode else { return .chat }
            return activeConversation.taskMode
        }
        set {
            setTaskMode(newValue)
        }
    }

    /// Per-conversation timeline strictly scoped to the currently viewed conversation.
    var timeline: ExecutionTimelineSnapshot {
        timelinesByConv[activeConversation.id] ?? .idle
    }

    /// Per-conversation local approval card strictly scoped to the currently viewed conversation.
    var pendingLocalApproval: LocalToolApprovalRequest? {
        guard !isDesktopMode else { return nil }
        return pendingLocalApprovalsByConv[activeConversation.id]
    }

    /// Per-conversation composer state (attachments, formulas, editing target) strictly scoped to `activeConversation.id`.
    /// Draft text is isolated in `composerDraft` so keystrokes never invalidate `ChatView.body`.
    var activeComposerState: ConversationComposerState {
        composerStatesByConv[activeConversation.id] ?? ConversationComposerState()
    }

    func composerText(for conversationId: String) -> String {
        if conversationId == activeConversation.id {
            return composerDraft.text
        }
        return draftTextsByConv[conversationId] ?? ""
    }

    func syncActiveComposerDraft() {
        let next = draftTextsByConv[activeConversation.id] ?? ""
        if composerDraft.text != next {
            composerDraft.text = next
        }
    }

    var activeComposerText: String {
        get { composerDraft.text }
        set { setComposerText(newValue, for: activeConversation.id) }
    }

    var pendingAttachments: [ChatAttachment] {
        get { activeComposerState.attachments }
        set { setPendingAttachments(newValue, for: activeConversation.id) }
    }

    var pendingFormulas: [AttachedFormula] {
        get { activeComposerState.attachedFormulas }
        set { setPendingFormulas(newValue, for: activeConversation.id) }
    }

    var activeEditingMessage: ChatMessage? {
        guard let editId = activeComposerState.editingMessageId else { return nil }
        return activeConversation.messages.first(where: { $0.id == editId })
    }

    func setComposerText(_ text: String, for conversationId: String? = nil) {
        let key = conversationId ?? activeConversation.id
        let previous = draftTextsByConv[key] ?? ""
        if previous != text {
            if text.isEmpty {
                draftTextsByConv.removeValue(forKey: key)
            } else {
                draftTextsByConv[key] = text
            }
        }
        if key == activeConversation.id, composerDraft.text != text {
            composerDraft.text = text
        }
    }

    func setPendingAttachments(_ attachments: [ChatAttachment], for conversationId: String? = nil) {
        let key = conversationId ?? activeConversation.id
        var state = composerStatesByConv[key] ?? ConversationComposerState()
        state.attachments = attachments
        if state.isEmpty {
            composerStatesByConv.removeValue(forKey: key)
        } else {
            composerStatesByConv[key] = state
        }
    }

    func setPendingFormulas(_ formulas: [AttachedFormula], for conversationId: String? = nil) {
        let key = conversationId ?? activeConversation.id
        var state = composerStatesByConv[key] ?? ConversationComposerState()
        state.attachedFormulas = formulas
        if state.isEmpty {
            composerStatesByConv.removeValue(forKey: key)
        } else {
            composerStatesByConv[key] = state
        }
    }

    func addPendingFormula(_ latex: String, for conversationId: String? = nil) {
        let cleaned = MathMarkdownParser.normalizeHorizontalDisplayLaTeX(latex)
        guard !cleaned.isEmpty else { return }
        let key = conversationId ?? activeConversation.id
        var existing = composerStatesByConv[key]?.attachedFormulas ?? []
        guard existing.count < 4 else {
            showToast(t("单条消息最多附加 4 个公式"))
            return
        }
        existing.append(AttachedFormula(latex: cleaned))
        setPendingFormulas(existing, for: key)
    }

    func removePendingFormula(_ id: String, for conversationId: String? = nil) {
        let key = conversationId ?? activeConversation.id
        var existing = composerStatesByConv[key]?.attachedFormulas ?? []
        existing.removeAll { $0.id == id }
        setPendingFormulas(existing, for: key)
    }

    /// Confirms the LaTeX formula currently pasted/typed in the composer, converts it into a
    /// photo-style formula attachment chip for this conversation, and clears the formula text from
    /// the input box so the user can type their question freely.
    @discardableResult
    func confirmComposerFormula(for conversationId: String? = nil) -> Bool {
        let key = conversationId ?? activeConversation.id
        let raw = composerText(for: key)
        guard let extracted = MathMarkdownParser.extractFormulaAttachment(from: raw) else {
            return false
        }
        var state = composerStatesByConv[key] ?? ConversationComposerState()
        guard state.attachedFormulas.count < 4 else {
            showToast(t("单条消息最多附加 4 个公式"))
            return false
        }
        state.attachedFormulas.append(AttachedFormula(latex: extracted.latex))
        state.text = ""
        if state.isEmpty {
            composerStatesByConv.removeValue(forKey: key)
        } else {
            composerStatesByConv[key] = state
        }
        setComposerText(extracted.remainingText, for: key)
        return true
    }

    func beginEditingMessage(_ message: ChatMessage, for conversationId: String? = nil) {
        let key = conversationId ?? activeConversation.id
        var state = composerStatesByConv[key] ?? ConversationComposerState()
        if state.editingMessageId == nil {
            state.editingOriginalDraft = composerText(for: key)
            state.editingOriginalAttachments = state.attachments
            state.editingOriginalFormulas = state.attachedFormulas
        }
        state.editingMessageId = message.id
        state.text = ""
        state.attachments = message.attachments
        state.attachedFormulas = message.attachedFormulas
        composerStatesByConv[key] = state
        setComposerText(message.content, for: key)
    }

    func cancelEditingMessage(for conversationId: String? = nil) {
        let key = conversationId ?? activeConversation.id
        var state = composerStatesByConv[key] ?? ConversationComposerState()
        guard state.editingMessageId != nil else { return }
        let restoredDraft = state.editingOriginalDraft
        state.text = ""
        state.editingMessageId = nil
        state.editingOriginalDraft = ""
        state.attachments = state.editingOriginalAttachments
        state.attachedFormulas = state.editingOriginalFormulas
        state.editingOriginalAttachments = []
        state.editingOriginalFormulas = []
        if state.isEmpty {
            composerStatesByConv.removeValue(forKey: key)
        } else {
            composerStatesByConv[key] = state
        }
        setComposerText(restoredDraft, for: key)
    }

    func clearComposerState(for conversationId: String) {
        composerStatesByConv.removeValue(forKey: conversationId)
        draftTextsByConv.removeValue(forKey: conversationId)
        if conversationId == activeConversation.id, !composerDraft.text.isEmpty {
            composerDraft.text = ""
        }
    }

    func clearDesktopComposerDrafts() {
        composerStatesByConv = composerStatesByConv.filter { !$0.key.hasPrefix("desktop-") }
        draftTextsByConv = draftTextsByConv.filter { !$0.key.hasPrefix("desktop-") }
        syncActiveComposerDraft()
    }

    func setDebugPreviewStreaming(conversationId: String, active: Bool) {
        if active {
            streamingConversationIds.insert(conversationId)
        } else {
            streamingConversationIds.remove(conversationId)
        }
    }

    func setTimeline(_ snapshot: ExecutionTimelineSnapshot, for convId: String) {
        if snapshot == .idle {
            if timelinesByConv[convId] != nil {
                timelinesByConv.removeValue(forKey: convId)
            }
            return
        }
        if timelinesByConv[convId] != snapshot {
            timelinesByConv[convId] = snapshot
        }
    }

    var activeConversation: ChatConversation {
        if isDesktopMode {
            if let sid = activeRemoteSessionId {
                let summary = remoteSessions.first(where: { $0.id == sid })
                var msgs = remoteMessagesBySessionId[sid] ?? []
                if let live = liveRemoteStreamMessagesBySessionId[sid] {
                    msgs.append(live)
                }
                return ChatConversation(
                    id: "desktop-\(sid)",
                    title: summary?.title ?? t("新会话"),
                    folderId: summary?.workspaceId,
                    isRemote: true,
                    remoteSessionId: sid,
                    messages: msgs,
                    updatedAt: summary?.updatedAtDate ?? Date()
                )
            }
            return ChatConversation(
                id: "desktop-draft",
                title: t("新桌面会话"),
                folderId: selectedRemoteWorkspaceId ?? remoteWorkspaces.first?.id,
                isRemote: true,
                remoteSessionId: nil,
                messages: []
            )
        }
        if let id = activeConversationId,
           let found = conversations.first(where: { $0.id == id && !$0.isRemote }) {
            return found
        }
        return conversations.first(where: { !$0.isRemote }) ?? ChatConversation(title: "新会话")
    }

    func displayTitle(for conv: ChatConversation) -> String {
        conv.title == "新会话" ? t("新会话") : conv.title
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

    /// Phone-mode providers that have a real non-empty API Key and valid base URL (matching Android `LocalModeController.selectableModels`).
    var configuredPhoneProviders: [ApiProviderProfile] {
        providers.filter { p in
            hasApiKey(for: p.id) &&
                URL(string: p.baseURL.trimmingCharacters(in: .whitespacesAndNewlines))?.host != nil
        }
    }

    /// All actually usable chat `(provider, modelId)` pairs on phone (strictly requires API Key + non-media model ID).
    var selectablePhoneModels: [(provider: ApiProviderProfile, modelId: String)] {
        configuredPhoneProviders.flatMap { p -> [(ApiProviderProfile, String)] in
            var unique: [String] = []
            var seen: Set<String> = []
            let candidates = p.models + (p.selectedModel.isEmpty ? [] : [p.selectedModel])
            for raw in candidates {
                let m = raw.trimmingCharacters(in: .whitespacesAndNewlines)
                guard !m.isEmpty, !ModelNameFormatter.isImageOrMediaModel(m), seen.insert(m).inserted else { continue }
                unique.append(m)
            }
            return unique.map { (p, $0) }
        }
    }

    /// Currently active usable phone model, or `nil` when no API Key + model has been configured yet.
    var activeSelectablePhoneModel: (provider: ApiProviderProfile, modelId: String)? {
        let all = selectablePhoneModels
        guard !all.isEmpty else { return nil }
        if let exact = all.first(where: { $0.provider.id == activeProviderId && $0.modelId == activeProvider.selectedModel }) {
            return exact
        }
        if let sameProvider = all.first(where: { $0.provider.id == activeProviderId }) {
            return sameProvider
        }
        return all.first
    }

    /// True iff at least one phone chat model is genuinely callable via the active chat client (requires configured API model).
    var hasUsablePhoneModel: Bool {
        activeSelectablePhoneModel != nil
    }

    /// Best provider to open when the user taps the quick API configuration CTA.
    var providerForQuickKeyEditor: ApiProviderProfile {
        if let keyWithoutModels = configuredPhoneProviders.first(where: { p in
            p.models.allSatisfy { $0.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || ModelNameFormatter.isImageOrMediaModel($0) }
        }) {
            return keyWithoutModels
        }
        return activeProvider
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

    var activePluginBackground: GoPlugin? {
        guard !pluginSafeMode else { return nil }
        return enabledPlugins.first { $0.background != nil }
    }

    var activeThinkingStatus: GoThinkingStatus? {
        guard !pluginSafeMode else { return nil }
        return enabledPlugins.compactMap(\.thinking).first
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
        if let id = languagePreference.localeIdentifier {
            return Locale(identifier: id)
        }
        return .current
    }

    var resolvedSpeechLocale: Locale {
        if let id = languagePreference.speechLocaleIdentifier {
            return Locale(identifier: id)
        }
        // Always map .system to a canonical SFSpeechRecognizer-supported BCP-47 locale
        // (avoids hybrid locales like zh_US or en_CN causing "Failed to initialize recognizer")
        switch L10n.resolve(languagePreference) {
        case .zhHans: return Locale(identifier: "zh-CN")
        case .zhHant: return Locale(identifier: "zh-TW")
        case .en: return Locale(identifier: "en-US")
        case .ja: return Locale(identifier: "ja-JP")
        case .ko: return Locale(identifier: "ko-KR")
        case .es: return Locale(identifier: "es-ES")
        case .fr: return Locale(identifier: "fr-FR")
        }
    }

    var currentAppVersionString: String {
        Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "1.3.2"
    }

    var currentBuildNumber: String {
        Bundle.main.infoDictionary?["CFBundleVersion"] as? String ?? "10312"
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

    struct BoundWorkspaceDisplay: Equatable {
        let id: String
        let name: String
        let isExternal: Bool
        let subtitle: String
    }

    /// Currently bound local folder for the active Phone conversation (`nil` means not bound yet -> prompts on Task mode).
    var activeBoundWorkspace: BoundWorkspaceDisplay? {
        guard !isDesktopMode else { return nil }
        return boundWorkspaceDisplay(for: activeConversation.boundFolderId)
    }

    func boundWorkspaceDisplay(for target: WorkspaceBindingTarget) -> BoundWorkspaceDisplay? {
        switch target {
        case .activeConversation:
            return boundWorkspaceDisplay(for: activeConversation.boundFolderId)
        case let .explicit(folderId):
            return boundWorkspaceDisplay(for: folderId)
        }
    }

    func boundWorkspaceDisplay(for boundId: String?) -> BoundWorkspaceDisplay? {
        guard let boundId, !boundId.isEmpty else { return nil }
        if boundId == ChatConversation.defaultSandboxBindingId {
            return BoundWorkspaceDisplay(
                id: boundId,
                name: t("默认沙箱工作区"),
                isExternal: false,
                subtitle: "DSHWorkspace"
            )
        }
        guard let folder = folders.first(where: { $0.id == boundId }) else { return nil }
        if folder.isExternal {
            return BoundWorkspaceDisplay(
                id: folder.id,
                name: folder.name,
                isExternal: true,
                subtitle: folder.displayPath ?? t("手机真实目录 · 已授权读写")
            )
        }
        return BoundWorkspaceDisplay(
            id: folder.id,
            name: folder.name,
            isExternal: false,
            subtitle: "DSHWorkspace/Workspaces/\(folder.name)"
        )
    }

    var sandboxEngine: LocalSandboxToolEngine {
        LocalSandboxToolEngine(workspaceRoot: workspaceDirectoryURL())
    }

    func drainPendingIntents() {
        if DshIntentInbox.drainNewChat() { createNewConversation() }
        if let prompt = DshIntentInbox.drainPrompt() {
            createNewConversation()
            enqueueOrSend(prompt)
        }
        if let autoTitle = DshIntentInbox.drainAutomationTitle(),
           let found = automationTasks.first(where: { $0.title.localizedCaseInsensitiveContains(autoTitle) }) {
            Task { await runAutomationNow(found) }
        }
    }


    // MARK: - Persistence Helpers

    /// Hydrates an unhydrated startup shell from disk.
    /// STRICT WRITE-PROTECTION: `id` is removed from `unhydratedConversationIds` ONLY AFTER
    /// reading & verifying `loaded.id == id` succeeds! If disk read fails transiently, `id` stays
    /// protected so subsequent pin/rename/archive operations NEVER overwrite real history with `[]`!
    @discardableResult
    func hydrateConversationIfNeeded(_ id: String) -> Bool {
        guard unhydratedConversationIds.contains(id) else { return true }
        guard let loaded = conversationDiskStore.loadConversation(id: id),
              loaded.id == id else {
            return false
        }
        unhydratedConversationIds.remove(id)
        if let idx = conversations.firstIndex(where: { $0.id == id }) {
            // Preserve any newer in-memory metadata (title/pin/archive/folder) while restoring full messages.
            mergeHistory(loaded, at: idx)
        }
        return true
    }

    private func mergeHistory(_ loaded: ChatConversation, at index: Int) {
        var ids = Set(conversations[index].messages.map(\.id))
        conversations[index].messages.insert(contentsOf: loaded.messages.filter { ids.insert($0.id).inserted }, at: 0)
    }

    private func hydrateRemainingConversationsInBackground() {
        let ids = Array(unhydratedConversationIds)
        guard !ids.isEmpty else { return }
        Task { [weak self] in
            guard let self else { return }
            let loadedList = await self.conversationDiskStore.loadConversationsAsync(ids: ids)
            for loaded in loadedList {
                guard self.unhydratedConversationIds.contains(loaded.id) else { continue }
                self.unhydratedConversationIds.remove(loaded.id)
                if let idx = self.conversations.firstIndex(where: { $0.id == loaded.id }) {
                    self.mergeHistory(loaded, at: idx)
                }
            }
        }
    }

    private func loadPersistedState() {
        let ud = userDefaults
        let loadResult = conversationDiskStore.loadForStartup(legacyUserDefaultsData: ud.data(forKey: Keys.conversations))
        conversations = loadResult.conversations
        unhydratedConversationIds = loadResult.unhydratedIds
        if loadResult.migratedFromLegacy {
            ud.removeObject(forKey: Keys.conversations)
        }
        if let data = ud.data(forKey: Keys.folders), let decoded = try? JSONDecoder().decode([WorkspaceFolder].self, from: data) { folders = decoded }
        if let data = ud.data(forKey: Keys.providers), let decoded = try? JSONDecoder().decode([ApiProviderProfile].self, from: data), !decoded.isEmpty {
            providers = decoded
        } else {
            providers = [.defaultDeepSeek]
        }
        activeProviderId = ud.string(forKey: Keys.activeProviderId) ?? providers[0].id
        refreshConfiguredKeyFlags()
        // One-time migration matching Android `LocalProviderStore.migrateLegacyDefaults()`:
        // strip legacy hardcoded `deepseek-chat` / `deepseek-reasoner` placeholders on unconfigured DeepSeek profiles (no API Key).
        var cleanedLegacyPlaceholders = false
        for idx in providers.indices {
            let p = providers[idx]
            if p.isBuiltInDeepSeek && !hasApiKey(for: p.id) {
                let legacySet: Set<String> = ["deepseek-chat", "deepseek-reasoner"]
                if !p.models.isEmpty && Set(p.models).isSubset(of: legacySet) {
                    providers[idx].models = []
                    providers[idx].selectedModel = ""
                    cleanedLegacyPlaceholders = true
                }
            }
        }
        if !hasApiKey(for: activeProviderId), let configured = activeSelectablePhoneModel {
            activeProviderId = configured.provider.id
            cleanedLegacyPlaceholders = true
        }
        if cleanedLegacyPlaceholders {
            persistProviders()
        }
        if let raw = ud.string(forKey: Keys.visualTheme), let t = AppVisualTheme(rawValue: raw) { visualTheme = t }
        if let raw = ud.string(forKey: Keys.glassIntensity), let g = GlassIntensityPreference(rawValue: raw) { glassIntensity = g }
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
        if ud.object(forKey: Keys.autoCheckUpdate) != nil { autoCheckUpdates = ud.bool(forKey: Keys.autoCheckUpdate) }
        if let data = ud.data(forKey: Keys.nativeCapabilities),
           let settings = try? JSONDecoder().decode(NativeCapabilitySettings.self, from: data) {
            nativeCapabilitySettings = settings
        } else if ud.object(forKey: Keys.systemToolsEnabled) != nil {
            setSystemToolsEnabled(ud.bool(forKey: Keys.systemToolsEnabled))
        }
        if let repo = ud.string(forKey: Keys.updateRepo), !repo.isEmpty { updateRepo = repo }
        if let raw = ud.string(forKey: Keys.localModelSource), let s = ModelDownloadSource(rawValue: raw) { localModelSource = s }
        activeLocalChatModelId = ud.string(forKey: Keys.activeLocalChatModel)
        activeLocalImageModelId = ud.string(forKey: Keys.activeLocalImageModel)
        if let data = ud.data(forKey: Keys.multimodalSettings), let m = try? JSONDecoder().decode(MultimodalSettings.self, from: data) { multimodalSettings = m }
        if let data = ud.data(forKey: Keys.liveVoiceSettings), let v = try? JSONDecoder().decode(LiveVoiceSettings.self, from: data) { liveVoiceSettings = v }
        if let data = ud.data(forKey: Keys.automationTasks), let t = try? JSONDecoder().decode([AutomationTaskItem].self, from: data) { automationTasks = t }
        if let data = ud.data(forKey: Keys.automationRuns), let r = try? JSONDecoder().decode([AutomationRunRecord].self, from: data) {
            automationRuns = r.prefix(50).map { run in
                var record = run
                if record.status == .running { record.status = .interrupted }
                record.outputPreview = String(record.outputPreview.prefix(2000))
                return record
            }
            if r != automationRuns { persistAutomations() }
        }
        if let data = ud.data(forKey: Keys.mobileSkills), let s = try? JSONDecoder().decode([MobileSkill].self, from: data) { mobileSkills = s }
        if let fileData = try? Data(contentsOf: installedPluginsFileURL),
           let decoded = try? JSONDecoder().decode([GoPlugin].self, from: fileData) {
            installedPlugins = decoded
        } else if let legacyData = ud.data(forKey: Keys.installedPlugins),
                  let decoded = try? JSONDecoder().decode([GoPlugin].self, from: legacyData) {
            installedPlugins = decoded
            // Migrate large base64 plugin payloads out of UserDefaults into Application Support file storage
            persistPlugins()
            ud.removeObject(forKey: Keys.installedPlugins)
        }
        if let ids = ud.array(forKey: Keys.enabledPluginIds) as? [String] { enabledPluginIds = Set(ids) }
        if let rawCred = secrets.load(account: Keys.desktopCredentialAccount), let credData = rawCred.data(using: .utf8),
           let cred = try? JSONDecoder().decode(DesktopCredential.self, from: credData) { desktopCredential = cred }
        if desktopCredential != nil {
            if let rawEnv = ud.string(forKey: Keys.workspaceEnvironment), let env = AppWorkspaceEnvironment(rawValue: rawEnv) {
                workspaceEnvironment = env
            } else {
                // Default to Desktop UI automatically whenever a computer is connected unless user explicitly switched back to Phone
                workspaceEnvironment = .desktop
            }
        }
        if let rawAcc = secrets.load(account: Keys.accountCredentialKey), let accData = rawAcc.data(using: .utf8),
           let acc = try? JSONDecoder().decode(AccountCredential.self, from: accData) {
            accountCredential = acc
            accountAuthState = .restoring
        } else {
            accountCredential = nil
            accountAuthState = .signedOut
        }
    }

    private func seedBundledPluginsIfNeeded() {
        let names = ["go.official.liquid.aurora", "dsh.pet.deepy.whale", "dsh.pet.whale.girl"]
        if installedPlugins.isEmpty {
            for name in names {
                if let url = Bundle.main.url(forResource: name, withExtension: "json", subdirectory: "Marketplace")
                    ?? Bundle.main.url(forResource: name, withExtension: "json"),
                   let text = try? String(contentsOf: url, encoding: .utf8),
                   let plugin = try? GoPluginCodec.decode(text) {
                    installedPlugins.append(plugin)
                }
            }
            // Do NOT auto-enable go.official.liquid.aurora so all 6 OKLCH official accents work cleanly and home bottom bar stays uncluttered
            persistPlugins()
            return
        }

        // Refresh already-installed `go.official.liquid.aurora` if it still carries legacy Android `composerChips`
        if let idx = installedPlugins.firstIndex(where: { $0.id == "go.official.liquid.aurora" }),
           (installedPlugins[idx].composerChips != nil || (installedPlugins[idx].version ?? 1) < 2),
           let url = Bundle.main.url(forResource: "go.official.liquid.aurora", withExtension: "json", subdirectory: "Marketplace")
               ?? Bundle.main.url(forResource: "go.official.liquid.aurora", withExtension: "json"),
           let text = try? String(contentsOf: url, encoding: .utf8),
           let updated = try? GoPluginCodec.decode(text) {
            installedPlugins[idx] = updated
            persistPlugins()
        }
    }

    private var historyConversationIds: [String] {
        historyConversations.map(\.id)
    }

    /// Persists lightweight metadata changes (title, pin, archive, folder binding) safely:
    /// if the conversation is still unhydrated (e.g., transient read failure), ONLY updates `index.json`
    /// catalog metadata and NEVER writes an empty shell over `conv-<id>.json`!
    func persistConversationMetadata(_ id: String) {
        guard id != temporaryConversationId,
              let conv = conversations.first(where: { $0.id == id && !$0.isRemote }) else { return }
        if unhydratedConversationIds.contains(id) {
            if !hydrateConversationIfNeeded(id) {
                conversationDiskStore.updateMetadataOnlyAsync(
                    ConversationCatalogEntry(from: conv),
                    orderedIds: historyConversationIds
                )
                return
            }
        }
        guard let hydratedConv = conversations.first(where: { $0.id == id && !$0.isRemote }) else { return }
        conversationDiskStore.saveConversationAsync(hydratedConv, orderedIds: historyConversationIds)
    }

    func persistConversation(_ id: String) {
        guard id != temporaryConversationId,
              let conv = conversations.first(where: { $0.id == id && !$0.isRemote }) else { return }
        // Never overwrite an unhydrated on-disk conversation with an empty shell if hydration failed!
        if unhydratedConversationIds.contains(id) {
            if !hydrateConversationIfNeeded(id) {
                conversationDiskStore.updateMetadataOnlyAsync(
                    ConversationCatalogEntry(from: conv),
                    orderedIds: historyConversationIds
                )
                return
            }
        }
        guard let hydratedConv = conversations.first(where: { $0.id == id && !$0.isRemote }) else { return }
        conversationDiskStore.saveConversationAsync(hydratedConv, orderedIds: historyConversationIds)
    }

    func persistConversations(ids: [String]) {
        let idSet = Set(ids)
        var safeToWriteFull: [ChatConversation] = []
        for conv in historyConversations where idSet.contains(conv.id) {
            if unhydratedConversationIds.contains(conv.id) {
                if !hydrateConversationIfNeeded(conv.id) {
                    conversationDiskStore.updateMetadataOnlyAsync(
                        ConversationCatalogEntry(from: conv),
                        orderedIds: historyConversationIds
                    )
                    continue
                }
            }
            if let latest = conversations.first(where: { $0.id == conv.id && !$0.isRemote }) {
                safeToWriteFull.append(latest)
            }
        }
        guard !safeToWriteFull.isEmpty else { return }
        conversationDiskStore.saveConversationsAsync(safeToWriteFull, orderedIds: historyConversationIds)
    }

    func persistDeletedConversation(_ id: String) {
        guard id != temporaryConversationId else { return }
        unhydratedConversationIds.remove(id)
        conversationDiskStore.deleteConversationAsync(id: id, orderedIds: historyConversationIds)
    }

    func flushConversationPersistence() {
        conversationDiskStore.flush()
    }

    func persistConversations() {
        var safeToWriteFull: [ChatConversation] = []
        for conv in historyConversations {
            if unhydratedConversationIds.contains(conv.id) {
                if !hydrateConversationIfNeeded(conv.id) {
                    conversationDiskStore.updateMetadataOnlyAsync(
                        ConversationCatalogEntry(from: conv),
                        orderedIds: historyConversationIds
                    )
                    continue
                }
            }
            if let latest = conversations.first(where: { $0.id == conv.id && !$0.isRemote }) {
                safeToWriteFull.append(latest)
            }
        }
        guard !safeToWriteFull.isEmpty else { return }
        conversationDiskStore.saveConversationsAsync(safeToWriteFull, orderedIds: historyConversationIds)
    }

    func persistFolders() {
        if let data = try? JSONEncoder().encode(folders) { userDefaults.set(data, forKey: Keys.folders) }
    }

    func persistProviders() {
        if let data = try? JSONEncoder().encode(providers) { userDefaults.set(data, forKey: Keys.providers) }
        userDefaults.set(activeProviderId, forKey: Keys.activeProviderId)
    }

    private var installedPluginsFileURL: URL {
        let dir: URL
        if let storageRootURL {
            dir = storageRootURL.appendingPathComponent("AppSupport", isDirectory: true)
        } else {
            let base = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first
                ?? FileManager.default.urls(for: .documentDirectory, in: .userDomainMask).first
                ?? FileManager.default.temporaryDirectory
            dir = base.appendingPathComponent("DSHarnessGo", isDirectory: true)
        }
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        return dir.appendingPathComponent("installed_plugins.json")
    }

    func persistPlugins() {
        userDefaults.set(Array(enabledPluginIds), forKey: Keys.enabledPluginIds)
        if let data = try? JSONEncoder().encode(installedPlugins) {
            try? data.write(to: installedPluginsFileURL, options: [.atomic])
            userDefaults.removeObject(forKey: Keys.installedPlugins)
        }
    }

    func persistAutomations() {
        if let data = try? JSONEncoder().encode(automationTasks) { userDefaults.set(data, forKey: Keys.automationTasks) }
        if let data = try? JSONEncoder().encode(automationRuns) { userDefaults.set(data, forKey: Keys.automationRuns) }
    }

    func persistSkills() {
        if let data = try? JSONEncoder().encode(mobileSkills) { userDefaults.set(data, forKey: Keys.mobileSkills) }
    }
}
