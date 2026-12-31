import DSHarnessCore
import ImageIO
import PhotosUI
import SwiftUI
import UniformTypeIdentifiers
#if canImport(UIKit)
import UIKit
#endif

struct ChatView: View {
    @Environment(AppStore.self) var store
    @Environment(\.colorScheme) var colorScheme
    @Environment(\.scenePhase) private var scenePhase
    @Environment(\.accessibilityReduceMotion) var reduceMotion
    @Namespace var modePillNamespace
    @Namespace var topChromeGlassNamespace
    @Binding var showDrawer: Bool
    @Binding var showInspector: Bool
    var onOpenAccount: () -> Void = {}
    var onOpenDesktopConnect: () -> Void = {}
    var onOpenAutomation: () -> Void = {}
    var onOpenPlugins: () -> Void = {}

    @State var showModelPopover = false
    @State var showModelPicker = false
    @State var showThemeSheet = false
    @State var showLiveVoiceSettings = false
    @State var showQuickKeyEditor = false
    @State var showPlusSheet = false
    @State var showLiveVoice = false
    @State var showWorkspaceQuick = false
    @State var showTaskFolderPicker = false
    @State var showPhotoPicker = false
    @State var showCameraPicker = false
    @State private var selectedPhotoItems: [PhotosPickerItem] = []
    @State var showDocImporter = false
    @State private var showScrollToBottomButton = false
    @State private var scrollPosition = ScrollPosition(edge: .top)
    @State private var scrollTracker = ChatScrollTracker()
    @State private var lastHapticConversationId: String? = nil
    @State var isComposerMathPreviewCollapsed = false
    @State var showComposerMathQuickBar = false
    @State var inspectedAttachedFormula: AttachedFormula? = nil
    @State var voiceRecorder = NativeVoiceRecorder()
    @State var speechSpeaker = NativeSpeechSpeaker()
    @State var dictationPhase: DictationPhase = .idle
    @State var dictationTargetConversationId: String? = nil
    @State var dictationFinishTask: Task<Void, Never>?

    enum DictationPhase: Equatable {
        case idle
        case recording
        case transcribing(autoSend: Bool)
    }

    /// Non-Observable reference box holding scroll tracking bookkeeping so 120Hz scrolling
    /// NEVER mutates `@State` or invalidates `ChatView.body`.
    @MainActor
    final class ChatScrollTracker {
        var isAutoFollowEnabled = true
        var isUserInteractingWithScroll = false
        var needsInitialScrollSync = false
        var lastTopClampFlag = false
        var lastAutoScrollAt: Date = .distantPast
        var pendingAutoScrollTask: Task<Void, Never>?
        var settleUntil: Date = .distantPast
        var settleConvId: String = ""
        var settleTask: Task<Void, Never>?
        var pendingTurnId: String?
        var latestState = ChatScrollEdgeState.empty

        func cancelScrollSync() {
            pendingTurnId = nil
            needsInitialScrollSync = false
            settleTask?.cancel()
            settleTask = nil
            settleUntil = .distantPast
            settleConvId = ""
        }
    }

    /// Minimal Equatable projection from `ScrollGeometry` that intentionally OMITS per-pixel
    /// `visibleMinY`/`visibleMaxY` during normal scrollable motion, reducing `onScrollGeometryChange`
    /// action invocations from 120/sec down to ~0/sec while scrolling long replies!
    struct ChatScrollEdgeState: Equatable {
        let conversationId: String
        let contentHeight: CGFloat
        let visibleHeight: CGFloat
        let canScroll: Bool
        let isNearBottom: Bool
        let needsAutoFollow: Bool
        let needsTopClamp: Bool

        static let empty = ChatScrollEdgeState(
            conversationId: "",
            contentHeight: 0,
            visibleHeight: 0,
            canScroll: false,
            isNearBottom: true,
            needsAutoFollow: false,
            needsTopClamp: false
        )
    }

    var isAutoFollowEnabled: Bool {
        get { scrollTracker.isAutoFollowEnabled }
        nonmutating set { scrollTracker.isAutoFollowEnabled = newValue }
    }

    /// Per-conversation composer text backed directly by `AppStore.composerStatesByConv[activeConversation.id]`.
    var composerText: String {
        store.activeComposerText
    }

    var composerTextBinding: Binding<String> {
        Binding(
            get: { store.activeComposerText },
            set: { store.setComposerText($0) }
        )
    }

    private func scheduleStreamingScrollToBottom() {
        let now = Date()
        let elapsed = now.timeIntervalSince(scrollTracker.lastAutoScrollAt)
        if elapsed >= 0.085 {
            scrollTracker.pendingAutoScrollTask?.cancel()
            scrollTracker.pendingAutoScrollTask = nil
            scrollTracker.lastAutoScrollAt = now
            var tx = Transaction()
            tx.disablesAnimations = true
            withTransaction(tx) {
                scrollPosition.scrollTo(edge: .bottom)
            }
        } else if scrollTracker.pendingAutoScrollTask == nil {
            let delayMs = max(20, Int(((0.09 - elapsed) * 1000).rounded()))
            let tracker = scrollTracker
            tracker.pendingAutoScrollTask = Task { @MainActor in
                try? await Task.sleep(for: .milliseconds(delayMs))
                tracker.pendingAutoScrollTask = nil
                guard !Task.isCancelled,
                      store.isCurrentlyStreaming,
                      tracker.isAutoFollowEnabled,
                      !tracker.isUserInteractingWithScroll,
                      tracker.latestState.canScroll,
                      tracker.latestState.needsAutoFollow else { return }
                tracker.lastAutoScrollAt = Date()
                var tx = Transaction()
                tx.disablesAnimations = true
                withTransaction(tx) {
                    scrollPosition.scrollTo(edge: .bottom)
                }
            }
        }
    }

    private func jumpToTurn(_ id: String, using proxy: ScrollViewProxy) {
        let tracker = scrollTracker
        tracker.cancelScrollSync()
        tracker.isAutoFollowEnabled = false
        tracker.pendingTurnId = id
        let anchor = UnitPoint(x: 0.5, y: 0.10)
        withAnimation(.snappy(duration: 0.30), completionCriteria: .removed) {
            proxy.scrollTo(id, anchor: anchor)
        } completion: {
            // 长会话先按估算行高滚动。动画结束后，按实测高度校准仍有效的目标。
            guard tracker.pendingTurnId == id else { return }
            tracker.pendingTurnId = nil
            proxy.scrollTo(id, anchor: anchor)
        }
    }

    @State var showTodosExpanded = false
    @State private var expandTimelineDetails = false
    @State var starterPrompts: [ChatStarterPrompt] = []
    @State private var lastStarterRefreshAt: Date = .distantPast
    @State var taskWaveTrigger: Int = 0
    @State var heroLogoPulse: Bool = false
    @State var topRightBlurPulse: Bool = false
    @State var isTopChromeMorphing: Bool = false
    @State private var topChromeMorphTask: Task<Void, Never>?
    @State var showMentionHintPlaceholder: Bool = false
    @FocusState var composerFocused: Bool

    func triggerModeSwitchMicroMotion(enteringTask: Bool) {
        #if canImport(UIKit)
        UISelectionFeedbackGenerator().selectionChanged()
        #endif
        guard !reduceMotion else { return }
        if enteringTask {
            taskWaveTrigger += 1
        }
        topChromeMorphTask?.cancel()
        isTopChromeMorphing = true
        withAnimation(.spring(response: 0.22, dampingFraction: 0.64)) {
            heroLogoPulse = true
            topRightBlurPulse = true
        }
        topChromeMorphTask = Task { @MainActor in
            try? await Task.sleep(for: .milliseconds(220))
            guard !Task.isCancelled else { return }
            withAnimation(.spring(response: 0.34, dampingFraction: 0.78)) {
                heroLogoPulse = false
                topRightBlurPulse = false
            }
            // Snap the Liquid Glass droplet bridge cleanly apart right as the button lands,
            // so at rest the two circles are 100% separated with zero peanut merge!
            withAnimation(.easeOut(duration: 0.16)) {
                isTopChromeMorphing = false
            }
        }
    }

    private func refreshStarterPrompts(avoidPrevious: Bool = true) {
        let excluded = avoidPrevious ? Set(starterPrompts.map(\.id)) : []
        let next = ChatStarterPromptEngine.sample(
            count: 3,
            language: store.languagePreference,
            excludingIds: excluded
        )
        withAnimation(.easeInOut(duration: 0.22)) {
            starterPrompts = next
        }
        lastStarterRefreshAt = Date()
    }

    private var backdropMood: DshBackdropMood {
        if showLiveVoice { return .live }
        return store.taskMode == .chat ? .chat : .task
    }

    func triggerCameraOrPhotos() {
        #if canImport(UIKit)
        if NativeCameraPicker.isAvailable {
            showCameraPicker = true
        } else {
            store.showToast(store.t("当前设备无可用相机，已切换至相册"))
            showPhotoPicker = true
        }
        #else
        showPhotoPicker = true
        #endif
    }

    var body: some View {
        let dark = colorScheme == .dark
        let accent = store.resolvedAccent(dark: dark)
        let accentColor = Color(dsh: accent.seedColor(dark: dark))
        let conversation = store.activeConversation

        ZStack(alignment: .bottom) {
            DshAuroraBackdrop(
                theme: store.visualTheme,
                accent: accent,
                pluginBackground: store.activePluginBackground,
                mood: backdropMood,
                showBottomAura: conversation.messages.isEmpty,
                taskWaveTrigger: taskWaveTrigger
            )

            // Main Conversation Canvas wrapped in ONE stable top header safeAreaInset so sending the first
            // message in a new conversation never tears down/doubles the top inset or shifts content down.
            let isEmptyCanvas = conversation.messages.isEmpty
                && !store.isLoadingRemoteHistory
                && store.remoteHistoryError == nil
                && !(conversation.isRemote && !store.remoteTodos.isEmpty)

            ZStack {
                if isEmptyCanvas {
                    ChatComposerDockScope {
                        emptyHeroSection(accentColor: accentColor)
                    }
                    .contentShape(Rectangle())
                    .onTapGesture {
                            composerFocused = false
                            DshKeyboardDismiss.dismiss()
                            if showModelPopover {
                                withAnimation(.snappy) { showModelPopover = false }
                            }
                        }
                } else {
                    let isStreamingNow = store.isCurrentlyStreaming
                    let currentConvId = conversation.id
                    let tracker = scrollTracker
                    ScrollViewReader { proxy in
                        ScrollView {
                            Group {
                                if conversation.messages.count <= 16 {
                                    VStack(spacing: 16) {
                                        chatScrollContent(conversation: conversation, accent: accent, accentColor: accentColor)
                                    }
                                } else {
                                    LazyVStack(spacing: 16) {
                                        chatScrollContent(conversation: conversation, accent: accent, accentColor: accentColor)
                                    }
                                }
                            }
                            .padding(.horizontal, 16)
                        }
                        .scrollPosition($scrollPosition)
                        .scrollDismissesKeyboard(.interactively)
                        .onScrollPhaseChange { oldPhase, newPhase in
                            let interacting = (newPhase == .interacting || newPhase == .tracking)
                            scrollTracker.isUserInteractingWithScroll = interacting
                            if interacting {
                                scrollTracker.cancelScrollSync()
                            }
                            if (oldPhase == .interacting || oldPhase == .decelerating), newPhase == .idle {
                                if scrollTracker.latestState.canScroll {
                                    scrollTracker.isAutoFollowEnabled = scrollTracker.latestState.isNearBottom
                                } else {
                                    scrollTracker.isAutoFollowEnabled = true
                                }
                            } else if interacting && scrollTracker.latestState.canScroll && !scrollTracker.latestState.isNearBottom {
                                scrollTracker.isAutoFollowEnabled = false
                            }
                        }
                        .onScrollGeometryChange(for: ChatScrollEdgeState.self) { geo in
                            let contentH = geo.contentSize.height.rounded()
                            let visibleH = max(1, geo.visibleRect.height).rounded()
                            let canScroll = (contentH - visibleH) > 8
                            let distBottom = max(0, contentH - geo.visibleRect.maxY)
                            let nearBottom = !canScroll || distBottom <= 84
                            let needsFollow = canScroll && distBottom > 2
                            let needsClamp = !canScroll && abs(geo.visibleRect.minY) > 4
                            // Track fine-grained contentHeight during streaming or initial settle window;
                            // during steady 120Hz scrolling it stays 0 so geometry refinements fire 0 callbacks.
                            let trackedContentH: CGFloat = (isStreamingNow || Date() < tracker.settleUntil) ? contentH : 0
                            return ChatScrollEdgeState(
                                conversationId: currentConvId,
                                contentHeight: trackedContentH,
                                visibleHeight: visibleH,
                                canScroll: canScroll,
                                isNearBottom: nearBottom,
                                needsAutoFollow: needsFollow,
                                needsTopClamp: needsClamp
                            )
                        } action: { oldState, newState in
                            scrollTracker.latestState = newState
                            let shouldShowBtn = newState.canScroll && !newState.isNearBottom
                            if showScrollToBottomButton != shouldShowBtn {
                                showScrollToBottomButton = shouldShowBtn
                            }

                            // 1. Handle initial open / conversation switch cleanly AFTER real geometry is measured:
                            //    - Long conversation (`canScroll`): jump straight to BOTTOM_ANCHOR + settle-window re-pins
                            //    - Short / brand-new conversation (`!canScroll`): stay cleanly pinned to top (zero blank void!)
                            if scrollTracker.needsInitialScrollSync && newState.visibleHeight > 120 {
                                scrollTracker.needsInitialScrollSync = false
                                if newState.canScroll {
                                    let convId = conversation.id
                                    scrollTracker.settleUntil = Date().addingTimeInterval(1.0)
                                    scrollTracker.settleConvId = convId
                                    scrollTracker.settleTask?.cancel()
                                    var tx = Transaction()
                                    tx.disablesAnimations = true
                                    withTransaction(tx) {
                                        proxy.scrollTo("BOTTOM_ANCHOR", anchor: .bottom)
                                    }
                                    scrollTracker.settleTask = Task { @MainActor in
                                        for deltaMs in [60, 120, 220, 400] {
                                            try? await Task.sleep(for: .milliseconds(deltaMs))
                                            guard !Task.isCancelled,
                                                  tracker.settleConvId == convId,
                                                  !tracker.isUserInteractingWithScroll,
                                                  Date() < tracker.settleUntil.addingTimeInterval(0.1) else { return }
                                            var rtx = Transaction()
                                            rtx.disablesAnimations = true
                                            withTransaction(rtx) {
                                                proxy.scrollTo("BOTTOM_ANCHOR", anchor: .bottom)
                                            }
                                        }
                                    }
                                } else if newState.needsTopClamp {
                                    var tx = Transaction()
                                    tx.disablesAnimations = true
                                    withTransaction(tx) {
                                        scrollPosition.scrollTo(edge: .top)
                                    }
                                }
                                return
                            }

                            // 1b. During initial settle window, re-pin immediately if async layout (tables/math) changes height
                            if Date() < scrollTracker.settleUntil
                                && scrollTracker.settleConvId == conversation.id
                                && !scrollTracker.isUserInteractingWithScroll
                                && newState.canScroll
                                && newState.contentHeight != oldState.contentHeight {
                                var tx = Transaction()
                                tx.disablesAnimations = true
                                withTransaction(tx) {
                                    proxy.scrollTo("BOTTOM_ANCHOR", anchor: .bottom)
                                }
                                return
                            }

                            // 2. Short-conversation top-pinning guard (prevents Image 1 top blank gap during keyboard dismissal!)
                            if !newState.canScroll {
                                if !scrollTracker.isUserInteractingWithScroll && newState.needsTopClamp {
                                    if !scrollTracker.lastTopClampFlag {
                                        scrollTracker.lastTopClampFlag = true
                                        var tx = Transaction()
                                        tx.disablesAnimations = true
                                        withTransaction(tx) {
                                            scrollPosition.scrollTo(edge: .top)
                                        }
                                    }
                                } else if !newState.needsTopClamp {
                                    scrollTracker.lastTopClampFlag = false
                                }
                                return
                            }
                            scrollTracker.lastTopClampFlag = false

                            // 3. Smooth, layout-synchronized streaming auto-follow (only after real contentHeight growth!)
                            if store.isCurrentlyStreaming
                                && scrollTracker.isAutoFollowEnabled
                                && !scrollTracker.isUserInteractingWithScroll
                                && newState.contentHeight > oldState.contentHeight
                                && newState.needsAutoFollow {
                                scheduleStreamingScrollToBottom()
                            }
                        }
                        .onAppear {
                            scrollTracker.isAutoFollowEnabled = true
                            scrollTracker.isUserInteractingWithScroll = false
                            scrollTracker.lastTopClampFlag = false
                            // Only sync to bottom for existing conversations; a freshly sent 1st turn stays flush at top!
                            if conversation.messages.count > 2 {
                                scrollTracker.needsInitialScrollSync = true
                            } else {
                                scrollTracker.needsInitialScrollSync = false
                                var tx = Transaction()
                                tx.disablesAnimations = true
                                withTransaction(tx) {
                                    scrollPosition.scrollTo(edge: .top)
                                }
                            }
                        }
                        .onDisappear { scrollTracker.cancelScrollSync() }
                        .onChange(of: conversation.id) { _, _ in
                            scrollTracker.pendingAutoScrollTask?.cancel()
                            scrollTracker.pendingAutoScrollTask = nil
                            scrollTracker.cancelScrollSync()
                            scrollTracker.isAutoFollowEnabled = true
                            scrollTracker.isUserInteractingWithScroll = false
                            scrollTracker.lastTopClampFlag = false
                            if showScrollToBottomButton { showScrollToBottomButton = false }
                            if !conversation.messages.isEmpty {
                                scrollTracker.needsInitialScrollSync = true
                            }
                        }
                        .onChange(of: conversation.messages.count) { oldCount, newCount in
                            if newCount > oldCount
                                && scrollTracker.isAutoFollowEnabled
                                && !scrollTracker.isUserInteractingWithScroll
                                && scrollTracker.latestState.canScroll {
                                withAnimation(.easeOut(duration: 0.22)) {
                                    scrollPosition.scrollTo(edge: .bottom)
                                }
                            }
                        }
                        .overlay(alignment: .trailing) {
                            // Right-edge Interactive Turn Rail (long-press / tap opens turn list; drag scrubs live!)
                            let userMsgs = conversation.messages.filter { $0.role == .user }
                            if userMsgs.count >= 2 {
                                DshConversationTurnRail(
                                    turns: userMsgs,
                                    accentColor: accentColor,
                                    theme: store.visualTheme,
                                    dark: dark,
                                    onJumpToMessage: { jumpToTurn($0, using: proxy) }
                                )
                            }
                        }
                        .overlay(alignment: .bottom) {
                            if showScrollToBottomButton && !conversation.messages.isEmpty {
                                DshGlassCircleButton(systemImage: "chevron.down", theme: store.visualTheme, size: 40) {
                                    scrollTracker.pendingTurnId = nil
                                    scrollTracker.isAutoFollowEnabled = true
                                    withAnimation(DswGlassTokens.lensTravelSpring.swiftUIAnimation) {
                                        scrollPosition.scrollTo(edge: .bottom)
                                        showScrollToBottomButton = false
                                    }
                                }
                                .padding(.bottom, 114)
                                .transition(.scale(scale: 0.7).combined(with: .opacity))
                            }
                        }
                    }
                }
            }
            .modifier(
                DshChatTopEdgeBlurModifier(
                    isScrollView: !isEmptyCanvas,
                    showFallbackBlur: !conversation.messages.isEmpty,
                    isDark: dark
                ) {
                    topChromeBar(conversation: conversation, accentColor: accentColor)
                }
            )

            // Gemini-style Centered Floating Workspace Capsule anchored cleanly beneath the top variable-blur bar
            if (store.isDesktopMode || store.taskMode != .chat) && !showModelPopover {
                VStack(spacing: 0) {
                    topFloatingWorkspacePill
                        .padding(.top, 64)
                    Spacer()
                }
                .transition(.opacity.combined(with: .scale(scale: 0.94)))
            }

            // Fig. 7: Floating Liquid Glass Model Quick-Switcher Overlay anchored directly beneath top bar
            if showModelPopover {
                Color.black.opacity(colorScheme == .dark ? 0.24 : 0.08)
                    .ignoresSafeArea()
                    .onTapGesture {
                        withAnimation(.snappy(duration: 0.22)) { showModelPopover = false }
                    }
                    .transition(.opacity)
                    .zIndex(25)

                VStack {
                    HStack {
                        FloatingModelPopover(
                            accentColor: accentColor,
                            onSelectModel: { modelId, providerId in
                                withAnimation(.snappy) {
                                    if !store.isDesktopMode {
                                        store.selectModel(modelId, providerId: providerId)
                                    }
                                    showModelPopover = false
                                }
                            },
                            onDismissPopover: {
                                withAnimation(.snappy) { showModelPopover = false }
                            },
                            onOpenFullThinkingSheet: {
                                withAnimation(.snappy(duration: 0.2)) { showModelPopover = false }
                                showModelPicker = true
                            },
                            onOpenConfigureApi: {
                                withAnimation(.snappy(duration: 0.2)) { showModelPopover = false }
                                showQuickKeyEditor = true
                            }
                        )
                        .padding(.leading, 56)
                        .padding(.top, 52)
                        Spacer()
                    }
                    Spacer()
                }
                .transition(.scale(scale: 0.94, anchor: .topLeading).combined(with: .opacity))
                .zIndex(26)
            }

            // Bottom Floating Stack: Approvals / Questions / Timeline / Slash Commands / Queue / Missing Key CTA / Editing Banner / Voice / Mode / Composer
            VStack(spacing: 8) {
                // Bottom-docked Local or Remote Approvals & Questions (never scrolls out of sight!)
                if let localReq = store.pendingLocalApproval {
                    LocalToolApprovalCard(request: localReq)
                        .padding(.horizontal, 14)
                        .transition(.move(edge: .bottom).combined(with: .opacity))
                }
                if conversation.isRemote, let rid = conversation.remoteSessionId {
                    ForEach(store.pendingQuestions) { q in
                        PendingQuestionCard(question: q, sessionId: rid)
                            .padding(.horizontal, 14)
                            .transition(.move(edge: .bottom).combined(with: .opacity))
                    }
                    ForEach(store.pendingApprovals) { a in
                        PendingApprovalCard(approval: a, sessionId: rid)
                            .padding(.horizontal, 14)
                            .transition(.move(edge: .bottom).combined(with: .opacity))
                    }
                }

                // Inline Expandable Execution Timeline Bar (hidden while the sleek Liquid Glass local approval card is active)
                if store.pendingLocalApproval == nil,
                   (store.timeline.phase == .toolRunning || store.timeline.phase == .waitingDecision || (!store.timeline.activeSteps.isEmpty && store.isStreaming)) {
                    ExpandableTimelineBar(
                        snapshot: store.timeline,
                        isExpanded: $expandTimelineDetails,
                        theme: store.visualTheme,
                        accent: accentColor
                    )
                    .padding(.horizontal, 14)
                    .transition(.move(edge: .bottom).combined(with: .opacity))
                }

                // `@` Quick Tool Mention Popover & Remote `/` Slash Command Popover
                // Isolated inside `ChatComposerDockScope` so typing never invalidates `ChatView.body`.
                ChatComposerDockScope {
                    VStack(spacing: 8) {
                        if composerText.hasPrefix("@") {
                            let mentionQuery = String(composerText.dropFirst()).lowercased()
                            let quickTools: [(icon: String, name: String, desc: String, action: () -> Void)] = [
                                ("photo.badge.plus", store.t("生成图片"), store.t("做图与修图"), {
                                    DshKeyboardDismiss.suppressBriefly()
                                    store.setComposerText("\(store.t("帮我生成一张图片"))：")
                                    composerFocused = true
                                }),
                                ("rectangle.stack.badge.plus", "Canvas", store.t("编写代码、撰写内容或制作网页"), {
                                    DshKeyboardDismiss.suppressBriefly()
                                    store.setTaskMode(.workspace)
                                    store.setComposerText("\(store.t("用 Canvas 帮我制作"))：")
                                    composerFocused = true
                                }),
                                ("sparkles", "Deep Research", store.t("获取详细报告"), {
                                    DshKeyboardDismiss.suppressBriefly()
                                    store.setReasoningEffort(.high)
                                    store.setComposerText("\(store.t("深度研究并撰写报告"))：")
                                    composerFocused = true
                                }),
                                ("laptopcomputer", store.t("电脑"), store.t("在电脑端开始任务"), {
                                    store.setComposerText("")
                                    onOpenDesktopConnect()
                                }),
                                ("folder", store.t("工作区"), store.t("查看或引用工作区文件"), {
                                    store.setComposerText("")
                                    showWorkspaceQuick = true
                                }),
                            ]
                            let filteredTools = quickTools.filter {
                                mentionQuery.isEmpty || $0.name.lowercased().contains(mentionQuery) || $0.desc.lowercased().contains(mentionQuery)
                            }
                            if !filteredTools.isEmpty {
                                VStack(alignment: .leading, spacing: 2) {
                                    ForEach(Array(filteredTools.enumerated()), id: \.offset) { _, tool in
                                        Button(action: tool.action) {
                                            HStack(spacing: 10) {
                                                Image(systemName: tool.icon)
                                                    .font(.subheadline)
                                                    .foregroundStyle(accentColor)
                                                    .frame(width: 22)
                                                VStack(alignment: .leading, spacing: 1) {
                                                    Text("@\(tool.name)").font(.subheadline.weight(.semibold)).foregroundStyle(.primary)
                                                    Text(tool.desc).font(.caption2).foregroundStyle(.secondary).lineLimit(1)
                                                }
                                                Spacer()
                                            }
                                            .padding(.horizontal, 12)
                                            .padding(.vertical, 8)
                                            .contentShape(Rectangle())
                                        }
                                        .buttonStyle(.plain)
                                    }
                                }
                                .padding(6)
                                .dshGlassCard(cornerRadius: 20, theme: store.visualTheme, intensity: store.glassIntensity)
                                .padding(.horizontal, 14)
                                .transition(.move(edge: .bottom).combined(with: .opacity))
                            }
                        }

                        if conversation.isRemote && composerText.hasPrefix("/") && !store.remoteCommands.isEmpty {
                            let query = String(composerText.dropFirst()).lowercased()
                            let matches = store.remoteCommands.filter { query.isEmpty || $0.name.lowercased().contains(query) }
                            if !matches.isEmpty {
                                VStack(alignment: .leading, spacing: 4) {
                                    ForEach(matches.prefix(5)) { cmd in
                                        Button {
                                            store.setComposerText("/\(cmd.name) ")
                                        } label: {
                                            HStack {
                                                Text("/\(cmd.name)").font(.caption.monospaced().weight(.bold)).foregroundStyle(accentColor)
                                                Text(cmd.description).font(.caption2).foregroundStyle(.secondary).lineLimit(1)
                                                Spacer()
                                            }
                                            .padding(.horizontal, 10)
                                            .padding(.vertical, 6)
                                        }
                                        .buttonStyle(.plain)
                                    }
                                }
                                .padding(6)
                                .dshGlassCard(cornerRadius: 16, theme: store.visualTheme, intensity: store.glassIntensity)
                                .padding(.horizontal, 14)
                            }
                        }
                    }
                }

                // 1-Tap Missing API Key / Missing Models Liquid Glass CTA (harmonized cool translucent glass)
                if !conversation.isRemote && !store.hasUsablePhoneModel {
                    let missingKey = store.configuredPhoneProviders.isEmpty
                    Button {
                        showQuickKeyEditor = true
                    } label: {
                        HStack(spacing: 8) {
                            Image(systemName: missingKey ? "key.fill" : "cpu")
                                .font(.caption2.weight(.semibold))
                                .foregroundStyle(dark ? Color(hex: 0x93C5FD) : accentColor)
                            Text(store.t(missingKey ? "尚未配置 API Key · 点此 1 步填写" : "尚未添加可用模型 · 点此拉取模型"))
                                .font(.caption.weight(.medium))
                                .foregroundStyle(.primary.opacity(0.86))
                                .lineLimit(1)
                            Spacer()
                            Image(systemName: "chevron.right")
                                .font(.caption2.weight(.semibold))
                                .foregroundStyle(.secondary)
                        }
                        .padding(.horizontal, 14)
                        .padding(.vertical, 8)
                        .dshGlassCapsule(theme: store.visualTheme, intensity: store.glassIntensity, interactive: false)
                    }
                    .buttonStyle(.plain)
                    .padding(.horizontal, 18)
                    .accessibilityIdentifier("btn_quick_config_key")
                }

                // Inline Editing Banner (scoped strictly per conversation!)
                if store.activeEditingMessage != nil {
                    HStack(spacing: 8) {
                        Image(systemName: "pencil.line").font(.caption).foregroundStyle(accentColor)
                        Text(store.t("正在编辑历史提问 · 发送后将重新生成后续回复"))
                            .font(.caption.weight(.medium))
                            .foregroundStyle(.secondary)
                            .lineLimit(1)
                        Spacer()
                        Button(store.t("取消")) {
                            store.cancelEditingMessage()
                        }
                        .font(.caption.weight(.bold))
                        .foregroundStyle(accentColor)
                    }
                    .padding(.horizontal, 14)
                    .padding(.vertical, 7)
                    .dshGlassCapsule(theme: store.visualTheme, intensity: store.glassIntensity, tint: accentColor)
                    .padding(.horizontal, 14)
                }

                // Per-conversation Vertical Queue Strip (#1, #2, reorder, remove, remote steer)
                if !store.messageQueue.isEmpty {
                    messageQueueStrip(accentColor: accentColor, isRemote: conversation.isRemote)
                }

                if let voiceErr = voiceRecorder.errorMessage, dictationPhase == .idle {
                    HStack(spacing: 8) {
                        Image(systemName: "mic.slash.fill").foregroundStyle(.orange).font(.caption)
                        Text(voiceErr).font(.caption).foregroundStyle(.primary)
                        Spacer()
                        Button { voiceRecorder.errorMessage = nil } label: {
                            Image(systemName: "xmark").font(.caption2).foregroundStyle(.secondary)
                        }
                        .buttonStyle(.plain)
                    }
                    .padding(.horizontal, 14)
                    .padding(.vertical, 8)
                    .dshGlassCapsule(theme: store.visualTheme, tint: .orange)
                    .padding(.horizontal, 14)
                }

                // Clean Mode Pill (Phone Empty Mode ONLY; smoothly hides while recording & reappears on transcribe, matching Gemini)
                if !store.isDesktopMode && conversation.messages.isEmpty && dictationPhase != .recording {
                    let isChatOnly = store.taskMode == .chat
                    let modeSelection = Binding<Bool>(
                        get: { store.taskMode == .chat },
                        set: { selectChat in
                            let currentlyChat = store.taskMode == .chat
                            guard selectChat != currentlyChat else { return }
                            triggerModeSwitchMicroMotion(enteringTask: !selectChat)
                            withAnimation(.spring(response: 0.44, dampingFraction: 0.76)) {
                                store.setTaskMode(selectChat ? .chat : .smart)
                            }
                            if !selectChat && store.activeBoundWorkspace == nil {
                                // Let the native Liquid Glass bubble & dot-matrix wave play cleanly before presenting the folder picker
                                Task { @MainActor in
                                    try? await Task.sleep(for: .milliseconds(460))
                                    if store.taskMode != .chat && store.activeBoundWorkspace == nil {
                                        showTaskFolderPicker = true
                                    }
                                }
                            }
                        }
                    )

                    Group {
                        if #available(iOS 26.0, *), store.visualTheme.isLiquidGlass {
                            Picker("", selection: modeSelection) {
                                Text(store.t("聊天")).tag(true)
                                Text(store.t("任务")).tag(false)
                            }
                            .pickerStyle(.segmented)
                            .labelsHidden()
                            .controlSize(.regular)
                            .frame(width: 132)
                            .contextMenu {
                                ForEach([ChatTaskMode.smart, .workspace, .phone]) { m in
                                    Button {
                                        let wasChat = store.taskMode == .chat
                                        withAnimation(.spring(response: 0.44, dampingFraction: 0.76)) {
                                            store.setTaskMode(m)
                                        }
                                        if wasChat {
                                            triggerModeSwitchMicroMotion(enteringTask: true)
                                        }
                                        if store.activeBoundWorkspace == nil {
                                            showTaskFolderPicker = true
                                        }
                                    } label: {
                                        Label(store.t(m.label), systemImage: store.taskMode == m ? "checkmark" : "")
                                    }
                                }
                                Divider()
                                Button {
                                    showTaskFolderPicker = true
                                } label: {
                                    Label(store.t("绑定任务文件夹与权限"), systemImage: "folder.badge.gearshape")
                                }
                            }
                            .accessibilityIdentifier("picker_mode_chat_task")
                        } else {
                            HStack(spacing: 2) {
                                Button {
                                    modeSelection.wrappedValue = true
                                } label: {
                                    Text(store.t("聊天"))
                                        .font(.system(size: 13.5, weight: isChatOnly ? .semibold : .regular))
                                        .foregroundStyle(isChatOnly ? (dark ? .white : .black) : (dark ? Color.white.opacity(0.76) : Color.black.opacity(0.58)))
                                        .padding(.horizontal, 15)
                                        .padding(.vertical, 6)
                                        .background {
                                            if isChatOnly {
                                                Capsule()
                                                    .fill(dark ? Color.black : Color.white)
                                                    .shadow(color: .black.opacity(dark ? 0.36 : 0.10), radius: 4, y: 1)
                                                    .matchedGeometryEffect(id: "mode_pill_thumb", in: modePillNamespace)
                                            }
                                        }
                                }
                                .buttonStyle(.plain)
                                .accessibilityIdentifier("btn_mode_chat")

                                Button {
                                    modeSelection.wrappedValue = false
                                } label: {
                                    Text(store.t("任务"))
                                        .font(.system(size: 13.5, weight: !isChatOnly ? .semibold : .regular))
                                        .foregroundStyle(!isChatOnly ? (dark ? .white : .black) : (dark ? Color.white.opacity(0.76) : Color.black.opacity(0.58)))
                                        .padding(.horizontal, 15)
                                        .padding(.vertical, 6)
                                        .background {
                                            if !isChatOnly {
                                                Capsule()
                                                    .fill(dark ? Color.black : Color.white)
                                                    .shadow(color: .black.opacity(dark ? 0.36 : 0.10), radius: 4, y: 1)
                                                    .matchedGeometryEffect(id: "mode_pill_thumb", in: modePillNamespace)
                                            }
                                        }
                                }
                                .buttonStyle(.plain)
                                .accessibilityIdentifier("btn_mode_task")
                            }
                            .padding(3)
                            .dshGlassCapsule(theme: store.visualTheme, intensity: store.glassIntensity, interactive: false)
                        }
                    }
                    .padding(.bottom, 6)
                }

                ChatComposerDockScope {
                    composerPill(accentColor: accentColor, hasMessages: !conversation.messages.isEmpty)
                }
                .padding(.horizontal, 16)
                .padding(.bottom, 10)
            }
            .background {
                if !conversation.messages.isEmpty {
                    LinearGradient(
                        colors: [
                            Color.clear,
                            (dark ? Color(hex: 0x070C17) : Color.white).opacity(0.92),
                        ],
                        startPoint: .top,
                        endPoint: .bottom
                    )
                    .ignoresSafeArea(edges: .bottom)
                }
            }
        }
        .onChange(of: store.isCurrentlyStreaming) { wasStreaming, nowStreaming in
            let currentId = store.activeConversation.id
            defer { lastHapticConversationId = currentId }
            guard lastHapticConversationId == currentId else { return }
            #if canImport(UIKit)
            if !wasStreaming && nowStreaming {
                UIImpactFeedbackGenerator(style: .soft).impactOccurred()
            } else if wasStreaming && !nowStreaming {
                UINotificationFeedbackGenerator().notificationOccurred(.success)
            }
            #endif
        }
        .onChange(of: store.isDesktopMode) { _, isDesktop in
            if isDesktop && showLiveVoice {
                showLiveVoice = false
            }
        }
        .onChange(of: store.taskMode) { _, nextMode in
            if nextMode != .chat && showLiveVoice {
                showLiveVoice = false
            }
        }
        .onDisappear {
            speechSpeaker.stop()
            dictationFinishTask?.cancel()
            scrollTracker.pendingAutoScrollTask?.cancel()
            scrollTracker.pendingAutoScrollTask = nil
            if dictationPhase != .idle {
                voiceRecorder.cancelRecording()
                dictationPhase = .idle
                dictationTargetConversationId = nil
            }
        }
        .onChange(of: voiceRecorder.errorMessage) { _, err in
            if err != nil && dictationPhase == .recording {
                withAnimation(.easeOut(duration: 0.2)) {
                    dictationPhase = .idle
                }
            }
        }
        .sheet(isPresented: $showModelPicker) {
            ModelPickerSheet().environment(store)
        }
        .sheet(isPresented: $showQuickKeyEditor) {
            let target = store.providerForQuickKeyEditor
            ProviderEditorSheet(
                existing: target,
                initialApiKey: store.loadApiKey(for: target.id)
            )
            .environment(store)
        }
        .sheet(isPresented: $showThemeSheet) {
            NavigationStack {
                ThemeSettingsView()
                    .environment(store)
                    .toolbar {
                        ToolbarItem(placement: .topBarTrailing) { Button(store.t("完成")) { showThemeSheet = false } }
                    }
            }
            .onAppear { store.isModalOverlayActive = true }
            .onDisappear { store.isModalOverlayActive = false }
        }
        .sheet(isPresented: $showLiveVoiceSettings) {
            NavigationStack {
                LiveVoiceSettingsView()
                    .environment(store)
                    .toolbar {
                        ToolbarItem(placement: .topBarTrailing) { Button(store.t("完成")) { showLiveVoiceSettings = false } }
                    }
            }
            .onAppear { store.isModalOverlayActive = true }
            .onDisappear { store.isModalOverlayActive = false }
        }
        .sheet(isPresented: $showTaskFolderPicker) {
            TaskFolderPickerSheet().environment(store)
        }
        .sheet(item: $inspectedAttachedFormula) { formula in
            NavigationStack {
                VStack(alignment: .leading, spacing: 16) {
                    Text(store.t("公式预览（可左右滑动查看完整公式）"))
                        .font(.caption.weight(.medium))
                        .foregroundStyle(.secondary)
                    ScrollView(.horizontal, showsIndicators: true) {
                        MathDisplayBlockView(
                            latex: formula.latex,
                            fontSize: 20,
                            inkColor: colorScheme == .dark ? .white : Color(hex: 0x111827),
                            compact: true,
                            onCopied: { store.showToast($0) }
                        )
                        .padding(.vertical, 12)
                        .padding(.horizontal, 14)
                    }
                    .frame(maxWidth: .infinity)
                    .background(
                        RoundedRectangle(cornerRadius: 18, style: .continuous)
                            .fill(colorScheme == .dark ? Color.white.opacity(0.08) : Color(hex: 0xF1F5F9))
                    )

                    Text(store.t("LaTeX 原文"))
                        .font(.caption.weight(.medium))
                        .foregroundStyle(.secondary)
                    ScrollView {
                        Text(formula.latex)
                            .font(.system(.footnote, design: .monospaced))
                            .textSelection(.enabled)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .padding(12)
                    }
                    .frame(maxHeight: 160)
                    .background(
                        RoundedRectangle(cornerRadius: 14, style: .continuous)
                            .fill(colorScheme == .dark ? Color.white.opacity(0.06) : Color(hex: 0xF8FAFC))
                    )

                    HStack(spacing: 12) {
                        Button {
                            #if canImport(UIKit)
                            UIPasteboard.general.string = formula.latex
                            #endif
                            store.showToast(store.t("已复制 LaTeX 公式"))
                        } label: {
                            Label(store.t("复制 LaTeX"), systemImage: "doc.on.doc")
                                .frame(maxWidth: .infinity)
                        }
                        .buttonStyle(.bordered)

                        Button(role: .destructive) {
                            store.removePendingFormula(formula.id)
                            inspectedAttachedFormula = nil
                        } label: {
                            Label(store.t("移除公式"), systemImage: "trash")
                                .frame(maxWidth: .infinity)
                        }
                        .buttonStyle(.bordered)
                    }
                    Spacer(minLength: 0)
                }
                .padding(20)
                .navigationTitle(store.t("已附加公式"))
                .navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .topBarTrailing) {
                        Button(store.t("完成")) { inspectedAttachedFormula = nil }
                    }
                }
            }
            .presentationDetents([.medium, .large])
        }
        .onChange(of: showTaskFolderPicker) { wasPresented, isPresented in
            if wasPresented && !isPresented && store.taskMode != .chat && store.activeConversation.messages.isEmpty {
                taskWaveTrigger += 1
            }
        }
        .sheet(isPresented: $showPlusSheet) {
            DshPlusActionSheet(
                onCaptureCamera: { showPlusSheet = false; triggerCameraOrPhotos() },
                onPickPhotos: { showPlusSheet = false; showPhotoPicker = true },
                onOpenWorkspace: { showPlusSheet = false; showWorkspaceQuick = true },
                onOpenTaskFolderPicker: { showPlusSheet = false; showTaskFolderPicker = true },
                onPickFile: { showPlusSheet = false; showDocImporter = true },
                onInsertPrompt: { prompt in
                    DshKeyboardDismiss.suppressBriefly()
                    showPlusSheet = false
                    store.setComposerText(prompt)
                    composerFocused = true
                },
                onOpenDesktopConnect: { showPlusSheet = false; onOpenDesktopConnect() },
                onOpenAutomation: { showPlusSheet = false; onOpenAutomation() },
                onOpenModelPicker: { showPlusSheet = false; showModelPicker = true },
                onOpenTheme: { showPlusSheet = false; showThemeSheet = true },
                onOpenWorkbench: { showPlusSheet = false; showInspector = true }
            )
            .environment(store)
        }
        .fullScreenCover(isPresented: $showLiveVoice) {
            DSHLiveVoiceView(
                onOpenDrawer: {
                    showLiveVoice = false
                    DispatchQueue.main.asyncAfter(deadline: .now() + 0.25) {
                        withAnimation(.spring(response: 0.32, dampingFraction: 0.84)) { showDrawer = true }
                    }
                },
                onOpenModelPicker: {
                    showLiveVoice = false
                    DispatchQueue.main.asyncAfter(deadline: .now() + 0.25) {
                        showModelPicker = true
                    }
                },
                onTriggerPhoto: {
                    showLiveVoice = false
                    DispatchQueue.main.asyncAfter(deadline: .now() + 0.25) {
                        showPhotoPicker = true
                    }
                },
                onTriggerCamera: {
                    showLiveVoice = false
                    DispatchQueue.main.asyncAfter(deadline: .now() + 0.25) {
                        triggerCameraOrPhotos()
                    }
                },
                onOpenVoiceSettings: {
                    showLiveVoice = false
                    DispatchQueue.main.asyncAfter(deadline: .now() + 0.25) {
                        showLiveVoiceSettings = true
                    }
                }
            )
            .environment(store)
        }
        #if canImport(UIKit)
        .fullScreenCover(isPresented: $showCameraPicker) {
            let capturedConvId = store.activeConversation.id
            NativeCameraPicker { data in
                store.attachImageData(
                    data,
                    filename: "camera-\(Int(Date().timeIntervalSince1970)).jpg",
                    conversationId: capturedConvId
                )
            }
            .ignoresSafeArea()
        }
        #endif
        .sheet(isPresented: $showWorkspaceQuick) {
            NavigationStack {
                WorkspaceFilesView()
                    .environment(store)
                    .toolbar {
                        ToolbarItem(placement: .topBarLeading) { Button(store.t("关闭")) { showWorkspaceQuick = false } }
                    }
            }
        }
        .photosPicker(isPresented: $showPhotoPicker, selection: $selectedPhotoItems, maxSelectionCount: 4, matching: .images)
        .onChange(of: selectedPhotoItems) { _, items in
            guard !items.isEmpty else { return }
            // Capture target conversation ID BEFORE async image transfer so switching chats never bleeds attachments!
            let targetConvId = store.activeConversation.id
            Task {
                for (i, item) in items.enumerated() {
                    if let data = try? await item.loadTransferable(type: Data.self) {
                        store.attachImageData(
                            data,
                            filename: "image-\(Int(Date().timeIntervalSince1970))-\(i + 1).jpg",
                            conversationId: targetConvId
                        )
                    }
                }
                selectedPhotoItems = []
            }
        }
        .fileImporter(isPresented: $showDocImporter, allowedContentTypes: [.item], allowsMultipleSelection: true) { result in
            if case let .success(urls) = result {
                let targetConvId = store.activeConversation.id
                let picked = Array(urls.prefix(4))
                Task {
                    for url in picked {
                        await store.attachDocumentURLAsync(url, conversationId: targetConvId)
                    }
                }
            }
        }
        .onAppear {
            lastHapticConversationId = store.activeConversation.id
            if starterPrompts.isEmpty {
                refreshStarterPrompts(avoidPrevious: false)
            }
            if store.taskMode != .chat && store.activeConversation.messages.isEmpty {
                taskWaveTrigger += 1
            }
        }
        .task(id: "\(store.activeConversation.id)-\(store.taskMode.rawValue)-\(composerFocused)") {
            showMentionHintPlaceholder = false
            guard !reduceMotion,
                  !store.isDesktopMode,
                  store.taskMode == .chat,
                  store.activeConversation.messages.isEmpty,
                  !composerFocused else { return }
            try? await Task.sleep(for: .seconds(4.2))
            guard !Task.isCancelled else { return }
            if store.composerDraft.text.isEmpty && !composerFocused {
                withAnimation(.easeInOut(duration: 0.30)) {
                    showMentionHintPlaceholder = true
                }
            }
        }
        .onChange(of: store.activeConversation.id) { _, newConvId in
            lastHapticConversationId = newConvId
            expandTimelineDetails = false
            isComposerMathPreviewCollapsed = false
            if showModelPopover {
                showModelPopover = false
            }
            if dictationPhase == .recording {
                dictationFinishTask?.cancel()
                voiceRecorder.cancelRecording()
                dictationPhase = .idle
                dictationTargetConversationId = nil
            }
            if store.activeConversation.messages.isEmpty {
                refreshStarterPrompts(avoidPrevious: true)
                if store.taskMode != .chat {
                    taskWaveTrigger += 1
                }
            }
        }
        .onChange(of: showDrawer) { wasOpen, isOpen in
            if wasOpen && !isOpen && store.taskMode != .chat && store.activeConversation.messages.isEmpty {
                taskWaveTrigger += 1
            }
        }
        .onChange(of: store.languagePreference) { _, _ in
            refreshStarterPrompts(avoidPrevious: false)
        }
        .onChange(of: store.taskMode) { _, newMode in
            if newMode == .chat && store.activeConversation.messages.isEmpty {
                refreshStarterPrompts(avoidPrevious: true)
            }
        }
        .onChange(of: scenePhase) { _, phase in
            if phase == .active,
               store.activeConversation.messages.isEmpty,
               Date().timeIntervalSince(lastStarterRefreshAt) > 20 {
                refreshStarterPrompts(avoidPrevious: true)
            }
        }
    }

    @ViewBuilder
    private func chatScrollContent(
        conversation: ChatConversation,
        accent: DshAccent,
        accentColor: Color
    ) -> some View {
        let hasFloatingWorkspacePill = store.isDesktopMode || store.taskMode != .chat
        Color.clear
            .frame(height: hasFloatingWorkspacePill ? 48 : 8)

        if store.isDesktopMode && store.activeRemoteHasMore {
            Button {
                Task { await store.loadOlderRemoteMessages() }
            } label: {
                HStack(spacing: 6) {
                    if store.isLoadingOlderRemoteHistory {
                        ProgressView().controlSize(.mini)
                    } else {
                        Image(systemName: "clock.arrow.circlepath").font(.caption)
                    }
                    Text(store.isLoadingOlderRemoteHistory ? store.t("正在加载更早消息…") : store.t("加载更早消息"))
                        .font(.caption.weight(.medium))
                }
                .foregroundStyle(.secondary)
                .padding(.horizontal, 14)
                .padding(.vertical, 7)
                .dshGlassCapsule(theme: store.visualTheme, intensity: store.glassIntensity)
            }
            .buttonStyle(.plain)
            .disabled(store.isLoadingOlderRemoteHistory)
        }

        // Remote Todo Progress Panel (collapsible, matching Android ChatDetail)
        if conversation.isRemote && !store.remoteTodos.isEmpty {
            remoteTodoPanel(accentColor: accentColor)
        }

        if store.isLoadingRemoteHistory && conversation.messages.isEmpty {
            VStack(spacing: 12) {
                ProgressView()
                Text(store.t("正在同步电脑端会话记录…"))
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
            }
            .frame(maxWidth: .infinity)
            .padding(.top, 120)
        } else if store.isDesktopMode, let err = store.remoteHistoryError, conversation.messages.isEmpty {
            VStack(spacing: 12) {
                Image(systemName: "exclamationmark.triangle.fill")
                    .font(.title2)
                    .foregroundStyle(.orange)
                Text(store.t("拉取电脑端会话失败"))
                    .font(.headline)
                Text(err)
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .multilineTextAlignment(.center)
                if let sid = store.activeRemoteSessionId {
                    Button {
                        Task {
                            await store.loadRemoteSessionHistory(sessionId: sid, silent: false)
                            await store.loadRemoteSessionExtras(sessionId: sid)
                        }
                    } label: {
                        Label(store.t("重新拉取"), systemImage: "arrow.clockwise")
                            .font(.subheadline.weight(.semibold))
                            .padding(.horizontal, 18)
                            .padding(.vertical, 9)
                    }
                    .buttonStyle(.borderedProminent)
                    .tint(Color(hex: 0x10B981))
                }
            }
            .padding(20)
            .dshGlassCard(cornerRadius: 20, theme: store.visualTheme, intensity: store.glassIntensity)
            .padding(.top, 90)
        } else if conversation.messages.isEmpty {
            ChatComposerDockScope {
                emptyHeroSection(accentColor: accentColor)
            }
        } else {
            let messages = conversation.messages
            let lastAssistantId = messages.last(where: { $0.role == .assistant })?.id
            let lastUserId = messages.last(where: { $0.role == .user })?.id
            let actionBarIds: Set<String> = {
                var ids = Set<String>()
                ids.reserveCapacity(messages.count / 2 + 1)
                for idx in messages.indices where ChatMessageActionBarPolicy.shouldShowActionBar(
                    messages: messages,
                    at: idx,
                    isCurrentlyStreaming: store.isCurrentlyStreaming
                ) {
                    ids.insert(messages[idx].id)
                }
                return ids
            }()
            ForEach(messages) { message in
                let showActionBar = actionBarIds.contains(message.id)
                ChatMessageRow(
                    message: message,
                    isLatestAssistant: message.id == lastAssistantId,
                    isLatestUser: message.id == lastUserId,
                    isActivelyStreaming: store.isCurrentlyStreaming && message.id == lastAssistantId,
                    shouldShowActionBar: showActionBar,
                    isSpeaking: speechSpeaker.speakingMessageId == message.id,
                    language: store.languagePreference,
                    theme: store.visualTheme,
                    intensity: store.glassIntensity,
                    accent: accent,
                    thinkingPlugin: store.activeThinkingStatus,
                    boundWorkspaceName: store.activeBoundWorkspace?.name,
                    onOpenFile: { store.openDeliveredFile($0) },
                    onOpenLink: { store.activeBrowserURL = $0 },
                    onSaveImageToWorkspace: { data, name in
                        if let saved = store.saveImageDataToBoundWorkspace(data, suggestedName: name) {
                            let targetLabel = store.activeBoundWorkspace?.name ?? store.t("默认沙箱工作区")
                            store.showToast(String(format: store.t("已保存到「%@」：%@"), "\(targetLabel)", "\(saved)"))
                            return saved
                        }
                        store.showToast(store.t("保存到工作区失败，请检查目录权限"))
                        return nil
                    },
                    onShowToast: { store.showToast($0) },
                    onInstallPluginFile: { file in
                        if let u = file.resolvedLocalURL,
                           let raw = try? String(contentsOf: u, encoding: .utf8) {
                            do { try store.installPluginJSON(raw) }
                            catch { store.showToast(String(format: store.t("安装失败：%@"), "\(error.localizedDescription)")) }
                        }
                    },
                    onShare: { store.activeShareConversation = conversation },
                    onReplay: { store.activeReplayConversation = conversation },
                    onFeedback: { store.setMessageFeedback(messageId: message.id, feedback: $0) },
                    onRegenerate: { store.regenerateLastResponse() },
                    onToggleSpeak: {
                        speechSpeaker.toggleSpeak(
                            messageId: message.id,
                            markdown: message.content,
                            locale: store.resolvedSpeechLocale
                        )
                    },
                    onModifyResponse: { style in
                        speechSpeaker.stop()
                        store.enqueueOrSend(style.instruction(in: store.languagePreference))
                    },
                    onFollowUpTap: { prompt in
                        speechSpeaker.stop()
                        store.enqueueOrSend(prompt)
                    },
                    onEdit: {
                        DshKeyboardDismiss.suppressBriefly()
                        store.beginEditingMessage(message)
                        composerFocused = true
                    }
                )
                .id(message.id)
            }
            if store.isCurrentlyStreaming && conversation.messages.last?.role != .assistant {
                DshSeekingStatusView(
                    startedAt: conversation.messages.last?.createdAt ?? Date(),
                    language: store.languagePreference,
                    accentColor: accentColor,
                    thinkingPlugin: store.activeThinkingStatus
                )
                .id("SEEKING_TAIL_PENDING")
            }
        }

        Color.clear
            .frame(height: 1)
            .padding(.top, conversation.messages.isEmpty ? 140 : 168)
            .id("BOTTOM_ANCHOR")
    }

}
