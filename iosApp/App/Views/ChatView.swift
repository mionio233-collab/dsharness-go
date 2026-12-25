import DSHarnessCore
import PhotosUI
import SwiftUI
import UniformTypeIdentifiers
#if canImport(UIKit)
import UIKit
#endif

struct ChatView: View {
    @Environment(AppStore.self) private var store
    @Environment(\.colorScheme) private var colorScheme
    @Binding var showDrawer: Bool
    @Binding var showInspector: Bool

    @State private var composerText = ""
    @State private var showModelPicker = false
    @State private var showThemeSheet = false
    @State private var showQuickKeyEditor = false
    @State private var showPlusSheet = false
    @State private var showWorkspaceQuick = false
    @State private var showPhotoPicker = false
    @State private var selectedPhotoItems: [PhotosPickerItem] = []
    @State private var showDocImporter = false
    @State private var isNearBottom = true
    @State private var hasScrolledUnderHeader = false
    @State private var voiceRecorder = NativeVoiceRecorder()
    @State private var voiceHoldTimerTask: Task<Void, Never>?
    @State private var voiceCancelHover = false
    @State private var voicePressStartDate: Date?
    @State private var editingMessage: ChatMessage?
    @State private var savedDraftBeforeEdit = ""
    @State private var showTodosExpanded = false
    @State private var expandTimelineDetails = false
    @FocusState private var composerFocused: Bool

    private var emptyPrompts: [(String, String)] {
        [
            ("pencil", store.t("整理当前工作区并总结项目结构")),
            ("sparkles", store.t("换种思路重构并优化这段代码")),
            ("globe", store.t("做个可交互的星空地球单页")),
        ]
    }

    var body: some View {
        let dark = colorScheme == .dark
        let accent = store.resolvedAccent(dark: dark)
        let accentColor = Color(dsh: accent.seedColor(dark: dark))
        let conversation = store.activeConversation

        ZStack(alignment: .bottom) {
            DshAuroraBackdrop(theme: store.visualTheme, accent: accent, pluginBackground: store.activePluginBackground)

            // Main Conversation ScrollView
            ScrollViewReader { proxy in
                ScrollView {
                    LazyVStack(spacing: 16) {
                        Color.clear
                            .frame(height: 68)
                            .onAppear { hasScrolledUnderHeader = false }
                            .onDisappear { hasScrolledUnderHeader = true }

                        // Remote Todo Progress Panel (collapsible, matching Android ChatDetail)
                        if conversation.isRemote && !store.remoteTodos.isEmpty {
                            remoteTodoPanel(accentColor: accentColor)
                        }

                        if conversation.messages.isEmpty {
                            emptyHeroSection(accentColor: accentColor)
                        } else {
                            let lastAssistantId = conversation.messages.last(where: { $0.role == .assistant })?.id
                            let lastUserId = conversation.messages.last(where: { $0.role == .user })?.id
                            ForEach(conversation.messages) { message in
                                ChatMessageRow(
                                    message: message,
                                    isLatestAssistant: message.id == lastAssistantId,
                                    isLatestUser: message.id == lastUserId,
                                    isActivelyStreaming: store.isStreaming && message.id == lastAssistantId,
                                    theme: store.visualTheme,
                                    intensity: store.glassIntensity,
                                    accent: accent,
                                    thinkingPlugin: store.activeThinkingStatus,
                                    onOpenFile: { store.activeDeliveredFile = $0 },
                                    onOpenLink: { store.activeBrowserURL = $0 },
                                    onInstallPluginFile: { file in
                                        if let urlStr = file.localURLString, let u = URL(string: urlStr),
                                           let raw = try? String(contentsOf: u, encoding: .utf8) {
                                            do { try store.installPluginJSON(raw) }
                                            catch { store.showToast("安装失败：\(error.localizedDescription)") }
                                        }
                                    },
                                    onShare: { store.activeShareConversation = conversation },
                                    onReplay: { store.activeReplayConversation = conversation },
                                    onFeedback: { store.setMessageFeedback(messageId: message.id, feedback: $0) },
                                    onRegenerate: { store.regenerateLastResponse() },
                                    onEdit: {
                                        savedDraftBeforeEdit = composerText
                                        editingMessage = message
                                        composerText = message.content
                                        store.pendingAttachments = message.attachments
                                        composerFocused = true
                                    }
                                )
                                .id(message.id)
                            }
                        }

                        Color.clear
                            .frame(height: conversation.messages.isEmpty ? 150 : 185)
                            .id("BOTTOM_ANCHOR")
                            .onAppear { isNearBottom = true }
                            .onDisappear { isNearBottom = false }
                    }
                    .padding(.horizontal, 16)
                }
                .scrollDismissesKeyboard(.interactively)
                .onAppear {
                    if !conversation.messages.isEmpty {
                        DispatchQueue.main.async {
                            proxy.scrollTo("BOTTOM_ANCHOR", anchor: .bottom)
                        }
                    }
                }
                .onChange(of: conversation.id) { _, _ in
                    if !conversation.messages.isEmpty {
                        DispatchQueue.main.async {
                            proxy.scrollTo("BOTTOM_ANCHOR", anchor: .bottom)
                        }
                    }
                }
                .onChange(of: conversation.messages.last?.content.count ?? 0) { _, _ in
                    if isNearBottom {
                        proxy.scrollTo("BOTTOM_ANCHOR", anchor: .bottom)
                    }
                }
                .onChange(of: conversation.messages.count) { _, _ in
                    if isNearBottom {
                        withAnimation(.easeOut(duration: 0.25)) {
                            proxy.scrollTo("BOTTOM_ANCHOR", anchor: .bottom)
                        }
                    }
                }
                .overlay(alignment: .trailing) {
                    // Right-edge Turn Index Dots (matching Android ConversationScrollbar)
                    let userMsgs = conversation.messages.filter { $0.role == .user }
                    if userMsgs.count >= 3 {
                        VStack(spacing: 5) {
                            ForEach(userMsgs.suffix(12)) { um in
                                Button {
                                    withAnimation(.snappy) { proxy.scrollTo(um.id, anchor: .top) }
                                } label: {
                                    Capsule()
                                        .fill(accentColor.opacity(0.45))
                                        .frame(width: 4, height: 10)
                                }
                                .buttonStyle(.plain)
                            }
                        }
                        .padding(.trailing, 4)
                    }
                }
                .overlay(alignment: .bottom) {
                    if !isNearBottom && !conversation.messages.isEmpty {
                        DshGlassCircleButton(systemImage: "chevron.down", theme: store.visualTheme, size: 40) {
                            withAnimation(DswGlassTokens.lensTravelSpring.swiftUIAnimation) {
                                proxy.scrollTo("BOTTOM_ANCHOR", anchor: .bottom)
                                isNearBottom = true
                            }
                        }
                        .padding(.bottom, 114)
                        .transition(.scale(scale: 0.7).combined(with: .opacity))
                    }
                }
            }

            // Progressive Top Gaussian Blur Header
            VStack(spacing: 0) {
                topChromeBar(conversation: conversation, accentColor: accentColor)
                Spacer()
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
                    }
                    ForEach(store.pendingApprovals) { a in
                        PendingApprovalCard(approval: a, sessionId: rid)
                            .padding(.horizontal, 14)
                    }
                }

                // Inline Expandable Execution Timeline Bar (only shown when tools / approvals / failures occur!)
                if store.timeline.phase == .toolRunning || store.timeline.phase == .waitingDecision || (!store.timeline.activeSteps.isEmpty && store.isStreaming) {
                    ExpandableTimelineBar(
                        snapshot: store.timeline,
                        isExpanded: $expandTimelineDetails,
                        theme: store.visualTheme,
                        accent: accentColor
                    )
                    .padding(.horizontal, 14)
                    .transition(.move(edge: .bottom).combined(with: .opacity))
                }

                // Remote `/` Slash Command Autocomplete Popover
                if conversation.isRemote && composerText.hasPrefix("/") && !store.remoteCommands.isEmpty {
                    let query = String(composerText.dropFirst()).lowercased()
                    let matches = store.remoteCommands.filter { query.isEmpty || $0.name.lowercased().contains(query) }
                    if !matches.isEmpty {
                        VStack(alignment: .leading, spacing: 4) {
                            ForEach(matches.prefix(5)) { cmd in
                                Button {
                                    composerText = "/\(cmd.name) "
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

                // 1-Tap Missing API Key Liquid Glass CTA
                if !conversation.isRemote && !store.hasApiKey(for: store.activeProvider.id) {
                    let host = URL(string: store.activeProvider.baseURL)?.host ?? store.activeProvider.name
                    Button {
                        showQuickKeyEditor = true
                    } label: {
                        HStack(spacing: 8) {
                            Image(systemName: "key.fill")
                                .font(.caption.weight(.bold))
                                .foregroundStyle(.orange)
                            Text("尚未配置「\(host)」API Key · 点此 1 步填写")
                                .font(.caption.weight(.semibold))
                                .foregroundStyle(.primary)
                                .lineLimit(1)
                            Spacer()
                            Image(systemName: "chevron.right")
                                .font(.caption2.weight(.semibold))
                                .foregroundStyle(.secondary)
                        }
                        .padding(.horizontal, 14)
                        .padding(.vertical, 9)
                        .dshGlassCapsule(theme: store.visualTheme, intensity: store.glassIntensity, tint: .orange)
                    }
                    .buttonStyle(.plain)
                    .padding(.horizontal, 14)
                    .accessibilityIdentifier("btn_quick_config_key")
                }

                // Inline Editing Banner (replaces single-line system Alert!)
                if editingMessage != nil {
                    HStack(spacing: 8) {
                        Image(systemName: "pencil.line").font(.caption).foregroundStyle(accentColor)
                        Text("正在编辑历史提问 · 发送后将重新生成后续回复")
                            .font(.caption.weight(.medium))
                            .foregroundStyle(.secondary)
                            .lineLimit(1)
                        Spacer()
                        Button("取消") {
                            editingMessage = nil
                            composerText = savedDraftBeforeEdit
                            store.pendingAttachments = []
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

                if !store.pendingAttachments.isEmpty {
                    attachmentPreviewStrip(accentColor: accentColor)
                }

                if voiceRecorder.isRecording {
                    voiceLiveBanner(accentColor: accentColor)
                        .transition(.move(edge: .bottom).combined(with: .opacity))
                } else if let voiceErr = voiceRecorder.errorMessage {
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

                // Clean Mode Pill (Empty state only, matching Android 90_polish_launch; tap "任务" cycles or opens 4 modes)
                if conversation.messages.isEmpty {
                    HStack(spacing: 0) {
                        let isChatOnly = store.taskMode == .chat
                        Button {
                            withAnimation(.snappy) { store.setTaskMode(.chat) }
                        } label: {
                            Text(store.t("聊天"))
                                .font(.subheadline.weight(isChatOnly ? .semibold : .regular))
                                .foregroundStyle(isChatOnly ? .primary : .secondary)
                                .padding(.horizontal, 20)
                                .padding(.vertical, 7)
                                .background(
                                    Group {
                                        if isChatOnly {
                                            Capsule().fill(dark ? Color.white.opacity(0.16) : Color.white)
                                                .shadow(color: .black.opacity(0.06), radius: 4, y: 1)
                                        }
                                    }
                                )
                        }
                        .buttonStyle(.plain)

                        Menu {
                            ForEach([ChatTaskMode.smart, .workspace, .phone]) { m in
                                Button {
                                    withAnimation(.snappy) { store.setTaskMode(m) }
                                } label: {
                                    Label(m.label + " · " + m.subtitleZh, systemImage: store.taskMode == m ? "checkmark" : "")
                                }
                            }
                        } label: {
                            Text(isChatOnly ? store.t("任务") : store.taskMode.shortLabel)
                                .font(.subheadline.weight(!isChatOnly ? .semibold : .regular))
                                .foregroundStyle(!isChatOnly ? .primary : .secondary)
                                .padding(.horizontal, 20)
                                .padding(.vertical, 7)
                                .background(
                                    Group {
                                        if !isChatOnly {
                                            Capsule().fill(dark ? Color.white.opacity(0.16) : Color.white)
                                                .shadow(color: .black.opacity(0.06), radius: 4, y: 1)
                                        }
                                    }
                                )
                        } primaryAction: {
                            withAnimation(.snappy) {
                                store.setTaskMode(store.taskMode == .chat ? .smart : store.taskMode)
                            }
                        }
                    }
                    .padding(3)
                    .dshGlassCapsule(theme: store.visualTheme, intensity: store.glassIntensity, interactive: false)

                    // Plugin Composer Chips below mode pill (only if user explicitly enabled a chip plugin; click fills draft instead of auto-sending!)
                    if !store.slimMode && !store.activeComposerChips.isEmpty {
                        ScrollView(.horizontal, showsIndicators: false) {
                            HStack(spacing: 8) {
                                ForEach(store.activeComposerChips) { chip in
                                    Button {
                                        composerText = composerText.isEmpty ? chip.prompt : "\(composerText)\n\(chip.prompt)"
                                        composerFocused = true
                                    } label: {
                                        HStack(spacing: 5) {
                                            Image(systemName: "sparkles").font(.caption2).foregroundStyle(accentColor)
                                            Text(chip.label).font(.caption.weight(.medium))
                                        }
                                        .padding(.horizontal, 12)
                                        .padding(.vertical, 7)
                                        .dshGlassCapsule(theme: store.visualTheme, intensity: store.glassIntensity)
                                    }
                                    .buttonStyle(.plain)
                                }
                            }
                            .padding(.horizontal, 16)
                        }
                    }
                }

                composerPill(accentColor: accentColor)
                    .padding(.horizontal, 14)
                    .padding(.bottom, 8)
            }
            .background(
                LinearGradient(
                    colors: [
                        Color.clear,
                        (dark ? Color(hex: 0x070C17) : Color(hex: 0xF5F8FF)).opacity(0.86),
                    ],
                    startPoint: .top,
                    endPoint: .bottom
                )
                .ignoresSafeArea(edges: .bottom)
            )
        }
        .sheet(isPresented: $showModelPicker) {
            ModelPickerSheet().environment(store)
        }
        .sheet(isPresented: $showQuickKeyEditor) {
            ProviderEditorSheet(
                existing: store.activeProvider,
                initialApiKey: store.loadApiKey(for: store.activeProvider.id)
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
        .sheet(isPresented: $showPlusSheet) {
            DshPlusActionSheet(
                onPickPhotos: { showPlusSheet = false; showPhotoPicker = true },
                onOpenWorkspace: { showPlusSheet = false; showWorkspaceQuick = true },
                onPickFile: { showPlusSheet = false; showDocImporter = true },
                onOpenModelPicker: { showPlusSheet = false; showModelPicker = true },
                onOpenTheme: { showPlusSheet = false; showThemeSheet = true },
                onOpenWorkbench: { showPlusSheet = false; showInspector = true }
            )
            .environment(store)
        }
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
            Task {
                for (i, item) in items.enumerated() {
                    if let data = try? await item.loadTransferable(type: Data.self) {
                        store.attachImageData(data, filename: "image-\(Int(Date().timeIntervalSince1970))-\(i + 1).jpg")
                    }
                }
                selectedPhotoItems = []
            }
        }
        .fileImporter(isPresented: $showDocImporter, allowedContentTypes: [.item], allowsMultipleSelection: true) { result in
            if case let .success(urls) = result {
                for url in urls.prefix(4) {
                    if url.startAccessingSecurityScopedResource() {
                        defer { url.stopAccessingSecurityScopedResource() }
                        store.attachDocumentURL(url)
                    }
                }
            }
        }
    }

    // MARK: - Top Header Bar with Real Progressive Gaussian Blur Mask

    private func topChromeBar(conversation: ChatConversation, accentColor: Color) -> some View {
        let provider = store.activeProvider
        let brand = ModelVendorBrand.detect(modelId: provider.selectedModel, providerName: provider.name)

        return HStack(spacing: 10) {
            DshGlassCircleButton(systemImage: "line.3.horizontal", theme: store.visualTheme, useTwoLineMenu: true) {
                withAnimation(.spring(response: 0.32, dampingFraction: 0.84)) { showDrawer = true }
            }
            .accessibilityIdentifier("btn_drawer")

            Button { showModelPicker = true } label: {
                VStack(alignment: .leading, spacing: 2) {
                    if !conversation.messages.isEmpty {
                        HStack(spacing: 5) {
                            Text(conversation.title)
                                .font(.subheadline.weight(.bold))
                                .foregroundStyle(.primary)
                                .lineLimit(1)
                            // 4-state status dot: Streaming blue pulse / Desktop green / Local accent / Offline gray
                            Circle()
                                .fill(store.isStreaming ? Color.blue : (conversation.isRemote ? (store.desktopCredential != nil ? Color.green : Color.gray) : accentColor))
                                .frame(width: 6.5, height: 6.5)
                        }
                    }
                    HStack(spacing: 5) {
                        VendorIconView(brand: brand, size: 16)
                        Text("\(ModelNameFormatter.displayTitle(for: provider.selectedModel)) · \(store.reasoningEffort.labelZh)")
                            .font(.subheadline.weight(.medium))
                            .foregroundStyle(.primary.opacity(0.86))
                            .lineLimit(1)
                        Image(systemName: "chevron.down")
                            .font(.caption2.weight(.semibold))
                            .foregroundStyle(.secondary)
                    }
                }
            }
            .buttonStyle(.plain)
            .accessibilityIdentifier("btn_model_picker")

            Spacer(minLength: 6)

            DshGlassCluster(spacing: 8) {
                if conversation.messages.isEmpty {
                    DshGlassCircleButton(systemImage: "paintpalette", theme: store.visualTheme) {
                        showThemeSheet = true
                    }
                    .accessibilityIdentifier("btn_theme")
                }
                DshGlassCircleButton(systemImage: "slider.horizontal.3", theme: store.visualTheme) {
                    withAnimation(.spring(response: 0.32, dampingFraction: 0.84)) { showInspector = true }
                }
                .accessibilityIdentifier("btn_inspector")
            }
        }
        .padding(.horizontal, 14)
        .padding(.top, 8)
        .padding(.bottom, 18)
        .background(
            // Real progressive top-to-bottom Gaussian blur + soft tint veil matching Android `drawProgressiveTopBlurMask`
            ZStack {
                Rectangle().fill(.regularMaterial)
                (colorScheme == .dark ? Color(hex: 0x070C17) : Color(hex: 0xF7FAFF))
                    .opacity(colorScheme == .dark ? 0.52 : 0.62)
            }
            .opacity(hasScrolledUnderHeader || !conversation.messages.isEmpty ? 1.0 : 0.0)
            .mask(
                LinearGradient(
                    stops: [
                        .init(color: .black, location: 0.0),
                        .init(color: .black, location: 0.72),
                        .init(color: .black.opacity(0.55), location: 0.86),
                        .init(color: .clear, location: 1.0),
                    ],
                    startPoint: .top,
                    endPoint: .bottom
                )
            )
            .ignoresSafeArea(edges: .top)
            .animation(.easeOut(duration: 0.2), value: hasScrolledUnderHeader)
        )
    }

    private func remoteTodoPanel(accentColor: Color) -> some View {
        let done = store.remoteTodos.filter { $0.status == "completed" }.count
        return DisclosureGroup(isExpanded: $showTodosExpanded) {
            VStack(alignment: .leading, spacing: 6) {
                ForEach(store.remoteTodos) { item in
                    HStack(spacing: 8) {
                        Image(systemName: item.status == "completed" ? "checkmark.circle.fill" : (item.status == "in_progress" ? "arrow.triangle.2.circlepath.circle.fill" : "circle"))
                            .font(.caption)
                            .foregroundStyle(item.status == "completed" ? .green : (item.status == "in_progress" ? accentColor : .secondary))
                        Text(item.content).font(.caption).foregroundStyle(.primary)
                        Spacer()
                    }
                }
            }
            .padding(.top, 6)
        } label: {
            Label("电脑端任务清单（\(done)/\(store.remoteTodos.count)）", systemImage: "checklist")
                .font(.caption.weight(.semibold))
                .foregroundStyle(accentColor)
        }
        .padding(12)
        .dshGlassCard(cornerRadius: 16, theme: store.visualTheme, intensity: store.glassIntensity)
    }

    private func emptyHeroSection(accentColor: Color) -> some View {
        VStack(spacing: 18) {
            Spacer().frame(height: 62)
            Image("BrandLogo")
                .resizable()
                .scaledToFit()
                .foregroundStyle(
                    LinearGradient(
                        colors: [Color(hex: 0x0EA5E9), Color(hex: 0x2563EB)],
                        startPoint: .topLeading,
                        endPoint: .bottomTrailing
                    )
                )
                .frame(width: 42, height: 42)

            Text(store.t("探索未至之境"))
                .font(.title2.weight(.bold))
                .foregroundStyle(.primary)

            VStack(alignment: .leading, spacing: 12) {
                ForEach(emptyPrompts, id: \.1) { icon, prompt in
                    Button {
                        composerText = prompt
                        composerFocused = true
                    } label: {
                        HStack(spacing: 12) {
                            Image(systemName: icon)
                                .font(.subheadline)
                                .foregroundStyle(.secondary)
                                .frame(width: 22)
                            Text(prompt)
                                .font(.subheadline)
                                .foregroundStyle(.primary.opacity(0.88))
                                .lineLimit(1)
                            Spacer()
                        }
                        .padding(.horizontal, 14)
                        .padding(.vertical, 9)
                    }
                    .buttonStyle(.plain)
                }
            }
            .padding(.top, 10)
        }
        .padding(.horizontal, 12)
    }

    private func attachmentPreviewStrip(accentColor: Color) -> some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 8) {
                ForEach(store.pendingAttachments) { att in
                    HStack(spacing: 6) {
                        #if canImport(UIKit)
                        if att.isImage, let uiImg = UIImage(contentsOfFile: att.localPath) {
                            Image(uiImage: uiImg)
                                .resizable()
                                .scaledToFill()
                                .frame(width: 26, height: 26)
                                .clipShape(RoundedRectangle(cornerRadius: 6))
                        } else {
                            Image(systemName: "doc.fill")
                                .font(.caption)
                                .foregroundStyle(accentColor)
                        }
                        #endif
                        Text(att.name)
                            .font(.caption)
                            .lineLimit(1)
                            .frame(maxWidth: 120)
                        Button { store.removePendingAttachment(att.id) } label: {
                            Image(systemName: "xmark.circle.fill")
                                .font(.caption)
                                .foregroundStyle(.secondary)
                        }
                        .buttonStyle(.plain)
                    }
                    .padding(.horizontal, 10)
                    .padding(.vertical, 6)
                    .dshGlassCapsule(theme: store.visualTheme, intensity: store.glassIntensity)
                }
            }
            .padding(.horizontal, 16)
        }
    }

    private func composerPill(accentColor: Color) -> some View {
        let trimmedText = composerText.trimmingCharacters(in: .whitespacesAndNewlines)
        let hasText = !trimmedText.isEmpty
        let canSend = hasText || !store.pendingAttachments.isEmpty

        return HStack(spacing: 8) {
            // `+` morphs into red `✕` cancel button while recording voice!
            Button {
                if voiceRecorder.isRecording {
                    voiceRecorder.cancelRecording()
                    voiceCancelHover = false
                } else {
                    showPlusSheet = true
                }
            } label: {
                Image(systemName: voiceRecorder.isRecording ? "xmark" : "plus")
                    .font(.system(size: 18, weight: .semibold))
                    .foregroundStyle(voiceRecorder.isRecording ? .red : .primary.opacity(0.78))
                    .frame(width: 34, height: 34)
            }
            .buttonStyle(.plain)
            .accessibilityIdentifier("btn_composer_plus")

            TextField(store.t("给 DSH 发消息..."), text: $composerText, axis: .vertical)
                .lineLimit(1...5)
                .font(.body)
                .focused($composerFocused)
                .onSubmit { submitComposer() }

            // Hide microphone while user is typing (frees width & matches Android ChatScreen)
            if !hasText {
                Image(systemName: voiceRecorder.isRecording ? "waveform" : "mic")
                    .font(.system(size: 17, weight: .semibold))
                    .foregroundStyle(voiceRecorder.isRecording ? (voiceCancelHover ? .red : accentColor) : .secondary)
                    .frame(width: 34, height: 34)
                    .contentShape(Circle())
                    .gesture(
                        DragGesture(minimumDistance: 0)
                            .onChanged { value in
                                if voicePressStartDate == nil {
                                    voicePressStartDate = Date()
                                    voiceHoldTimerTask?.cancel()
                                    voiceHoldTimerTask = Task {
                                        try? await Task.sleep(for: .milliseconds(140))
                                        if !Task.isCancelled && voicePressStartDate != nil && !voiceRecorder.isRecording {
                                            #if canImport(UIKit)
                                            UIImpactFeedbackGenerator(style: .medium).impactOccurred()
                                            #endif
                                            voiceRecorder.startRecording()
                                        }
                                    }
                                }
                                if voiceRecorder.isRecording {
                                    let isCancelling = value.translation.height < -52
                                    if isCancelling != voiceCancelHover {
                                        voiceCancelHover = isCancelling
                                        #if canImport(UIKit)
                                        UISelectionFeedbackGenerator().selectionChanged()
                                        #endif
                                    }
                                }
                            }
                            .onEnded { _ in
                                voiceHoldTimerTask?.cancel()
                                let heldMs = voicePressStartDate.map { Date().timeIntervalSince($0) * 1000 } ?? 0
                                voicePressStartDate = nil
                                if voiceRecorder.isRecording {
                                    if voiceCancelHover {
                                        voiceRecorder.cancelRecording()
                                        store.showToast("已取消本次语音输入")
                                    } else {
                                        let spoken = voiceRecorder.stopRecording()
                                        if !spoken.isEmpty {
                                            composerText = composerText.isEmpty ? spoken : "\(composerText) \(spoken)"
                                        }
                                    }
                                    voiceCancelHover = false
                                } else if heldMs < 140 {
                                    store.showToast("请长按麦克风说话，上滑取消")
                                }
                            }
                    )
                    .accessibilityLabel("长按语音输入")
            }

            // While streaming + typing: show BOTH Queue button AND red Stop button side-by-side!
            if store.isStreaming {
                if canSend {
                    Button(action: submitComposer) {
                        Image(systemName: "text.append")
                            .font(.system(size: 14, weight: .bold))
                            .foregroundStyle(.white)
                            .frame(width: 34, height: 34)
                            .background(Circle().fill(accentColor))
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel("加入发送队列")
                }
                Button { store.stopStreaming() } label: {
                    Image(systemName: "stop.fill")
                        .font(.system(size: 13, weight: .bold))
                        .foregroundStyle(.white)
                        .frame(width: 34, height: 34)
                        .background(Circle().fill(Color.red.opacity(0.88)))
                }
                .buttonStyle(.plain)
                .accessibilityLabel("停止生成")
            } else {
                Button(action: submitComposer) {
                    Image(systemName: editingMessage != nil ? "checkmark" : "arrow.up")
                        .font(.system(size: 15, weight: .bold))
                        .foregroundStyle(canSend ? .white : .secondary)
                        .frame(width: 34, height: 34)
                        .background(Circle().fill(canSend ? accentColor : Color.primary.opacity(0.08)))
                }
                .buttonStyle(.plain)
                .disabled(!canSend)
            }
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 8)
        .dshGlassCapsule(spec: DswGlassTokens.floating, theme: store.visualTheme, intensity: store.glassIntensity, pluginOverride: store.activeGlassPreset, interactive: false)
    }

    private func submitComposer() {
        let text = composerText.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !text.isEmpty || !store.pendingAttachments.isEmpty else { return }
        composerText = ""
        if let editing = editingMessage {
            editingMessage = nil
            store.editAndResend(messageId: editing.id, newText: text, newAttachments: store.pendingAttachments)
            return
        }
        store.enqueueOrSend(text)
    }

    private func messageQueueStrip(accentColor: Color, isRemote: Bool) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            ForEach(Array(store.messageQueue.enumerated()), id: \.element.id) { idx, item in
                HStack(spacing: 8) {
                    Text("#\(idx + 1)")
                        .font(.caption2.monospacedDigit().weight(.bold))
                        .foregroundStyle(accentColor)
                    Text(item.text)
                        .font(.caption)
                        .lineLimit(1)
                    if !item.attachments.isEmpty {
                        Label("\(item.attachments.count)", systemImage: "paperclip")
                            .font(.caption2)
                            .foregroundStyle(.secondary)
                    }
                    Spacer()
                    if isRemote {
                        Button("插话") {
                            store.removeQueuedPrompt(item.id)
                            store.enqueueOrSend(item.text, steerRemote: true)
                        }
                        .font(.caption2.weight(.semibold))
                        .foregroundStyle(accentColor)
                    }
                    if idx > 0 {
                        Button { store.moveQueuedPromptUp(item.id) } label: {
                            Image(systemName: "arrow.up").font(.caption2).foregroundStyle(.secondary)
                        }
                        .buttonStyle(.plain)
                    }
                    Button { store.removeQueuedPrompt(item.id) } label: {
                        Image(systemName: "xmark").font(.caption2.weight(.bold)).foregroundStyle(.secondary)
                    }
                    .buttonStyle(.plain)
                }
                .padding(.horizontal, 12)
                .padding(.vertical, 7)
                .dshGlassCapsule(theme: store.visualTheme, intensity: store.glassIntensity)
            }
        }
        .padding(.horizontal, 14)
    }

    private func voiceLiveBanner(accentColor: Color) -> some View {
        let tint = voiceCancelHover ? Color.red : accentColor
        return HStack(spacing: 10) {
            // 5-Bar Live RMS Waveform
            HStack(spacing: 3) {
                ForEach(Array(voiceRecorder.waveformLevels.enumerated()), id: \.offset) { _, lvl in
                    Capsule()
                        .fill(tint)
                        .frame(width: 3, height: 6 + lvl * 18)
                        .animation(.easeOut(duration: 0.1), value: lvl)
                }
            }
            .frame(height: 24)

            Text(voiceCancelHover ? "松开手指即可取消发送" : (voiceRecorder.liveTranscript.isEmpty ? "正在聆听，松开发送 · 上滑取消…" : voiceRecorder.liveTranscript))
                .font(.subheadline)
                .foregroundStyle(voiceCancelHover ? .red : .primary)
                .lineLimit(2)
            Spacer()
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 10)
        .dshGlassCapsule(theme: store.visualTheme, intensity: store.glassIntensity, tint: tint)
        .padding(.horizontal, 14)
    }
}

// MARK: - Custom Liquid Glass `+` Floating Action Sheet (Replacing System `.confirmationDialog`!)

private struct DshPlusActionSheet: View {
    let onPickPhotos: () -> Void
    let onOpenWorkspace: () -> Void
    let onPickFile: () -> Void
    let onOpenModelPicker: () -> Void
    let onOpenTheme: () -> Void
    let onOpenWorkbench: () -> Void

    @Environment(AppStore.self) private var store
    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        let dark = colorScheme == .dark
        let accent = Color(dsh: store.resolvedAccent(dark: dark).seedColor(dark: dark))
        let conv = store.activeConversation
        let totalTokens = conv.messages.compactMap(\.tokenCount).reduce(0, +)
        let totalTools = conv.messages.reduce(0) { $0 + $1.toolCalls.count }

        ZStack {
            DshAuroraBackdrop(theme: store.visualTheme, accent: store.resolvedAccent(dark: dark))

            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    // 3 Big Glass Action Tiles: 照片 / 工作区 / 文件
                    HStack(spacing: 10) {
                        plusTile(icon: "photo.on.rectangle.angled", label: "照片", tint: .blue, action: onPickPhotos)
                        plusTile(icon: "folder.fill", label: "工作区", tint: .orange, action: onOpenWorkspace)
                        plusTile(icon: "doc.badge.plus", label: "文件", tint: .teal, action: onPickFile)
                    }

                    // 5 Structured Subtitle Rows (Task Mode / Permission Mode / Model / Theme / Workbench)
                    VStack(spacing: 0) {
                        HStack(spacing: 12) {
                            Image(systemName: "wand.and.stars").foregroundStyle(accent).frame(width: 24)
                            VStack(alignment: .leading, spacing: 2) {
                                Text("任务模式").font(.subheadline.weight(.semibold))
                                Text(store.taskMode.subtitleZh).font(.caption2).foregroundStyle(.secondary).lineLimit(1)
                            }
                            Spacer()
                            Picker("", selection: Binding(get: { store.taskMode }, set: { store.setTaskMode($0) })) {
                                ForEach(ChatTaskMode.allCases) { mode in
                                    Text(mode.label).tag(mode)
                                }
                            }
                            .pickerStyle(.menu)
                        }
                        .padding(13)

                        Divider().padding(.leading, 48)

                        HStack(spacing: 12) {
                            Image(systemName: "lock.shield").foregroundStyle(.orange).frame(width: 24)
                            VStack(alignment: .leading, spacing: 2) {
                                Text("沙箱与工具权限").font(.subheadline.weight(.semibold))
                                Text(store.permissionMode.subtitleZh).font(.caption2).foregroundStyle(.secondary).lineLimit(1)
                            }
                            Spacer()
                            Picker("", selection: Binding(get: { store.permissionMode }, set: { store.setPermissionMode($0) })) {
                                ForEach(LocalPermissionMode.allCases) { p in
                                    Text(p.labelZh).tag(p)
                                }
                            }
                            .pickerStyle(.menu)
                        }
                        .padding(13)

                        Divider().padding(.leading, 48)

                        plusRow(icon: "cpu", tint: .blue, title: "选择模型与推理等级", subtitle: "\(ModelNameFormatter.displayTitle(for: store.activeProvider.selectedModel)) · \(store.reasoningEffort.labelZh)", action: onOpenModelPicker)
                        Divider().padding(.leading, 48)
                        plusRow(icon: "paintpalette", tint: .purple, title: "主题与液态玻璃", subtitle: "\(store.visualTheme.displayName) · \(store.glassIntensity.labelZh)", action: onOpenTheme)
                        Divider().padding(.leading, 48)
                        plusRow(icon: "slider.horizontal.3", tint: .indigo, title: "打开工作台", subtitle: "终端、实时时间线、内置浏览器与插件", action: onOpenWorkbench)
                    }
                    .dshGlassCard(cornerRadius: 20, theme: store.visualTheme, intensity: store.glassIntensity)

                    // Bottom ConversationStatsRow
                    HStack(spacing: 12) {
                        Label("\(conv.messages.count) 条消息", systemImage: "bubble.left.and.bubble.right")
                        Label("\(totalTools) 次工具", systemImage: "wrench.and.screwdriver")
                        Spacer()
                        Label(formatCompactTokens(totalTokens), systemImage: "gauge.with.dots.needle.33percent")
                    }
                    .font(.caption2.weight(.medium))
                    .foregroundStyle(.secondary)
                    .padding(.horizontal, 14)
                    .padding(.vertical, 10)
                    .dshGlassCapsule(theme: store.visualTheme, intensity: store.glassIntensity)
                }
                .padding(18)
            }
        }
        .onAppear { store.isModalOverlayActive = true }
        .onDisappear { store.isModalOverlayActive = false }
        .presentationDetents([.medium, .large])
        .presentationDragIndicator(.visible)
    }

    private func plusTile(icon: String, label: String, tint: Color, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            VStack(spacing: 8) {
                Image(systemName: icon).font(.title2).foregroundStyle(tint)
                Text(label).font(.subheadline.weight(.semibold)).foregroundStyle(.primary)
            }
            .frame(maxWidth: .infinity)
            .padding(.vertical, 16)
            .dshGlassCard(cornerRadius: 18, theme: store.visualTheme, intensity: store.glassIntensity, interactive: true)
        }
        .buttonStyle(.plain)
    }

    private func plusRow(icon: String, tint: Color, title: String, subtitle: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack(spacing: 12) {
                Image(systemName: icon).foregroundStyle(tint).frame(width: 24)
                VStack(alignment: .leading, spacing: 2) {
                    Text(title).font(.subheadline.weight(.semibold)).foregroundStyle(.primary)
                    Text(subtitle).font(.caption2).foregroundStyle(.secondary).lineLimit(1)
                }
                Spacer()
                Image(systemName: "chevron.right").font(.caption2).foregroundStyle(.tertiary)
            }
            .padding(13)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }
}

// MARK: - Expandable Execution Timeline Bar

private struct ExpandableTimelineBar: View {
    let snapshot: ExecutionTimelineSnapshot
    @Binding var isExpanded: Bool
    let theme: AppVisualTheme
    let accent: Color

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            Button {
                withAnimation(.snappy) { isExpanded.toggle() }
            } label: {
                HStack(spacing: 8) {
                    ProgressView().controlSize(.mini).tint(accent)
                    Text(snapshot.statusLabel).font(.caption.weight(.semibold)).foregroundStyle(.primary)
                    if snapshot.stepCount > 0 {
                        Text("· \(snapshot.stepCount) 步").font(.caption2).foregroundStyle(.secondary)
                    }
                    Spacer()
                    Image(systemName: isExpanded ? "chevron.down" : "chevron.up")
                        .font(.caption2)
                        .foregroundStyle(.secondary)
                }
            }
            .buttonStyle(.plain)

            if isExpanded && !snapshot.activeSteps.isEmpty {
                Divider()
                ForEach(snapshot.activeSteps.prefix(6)) { step in
                    HStack(spacing: 6) {
                        Circle().fill(step.succeeded ? Color.green : Color.red).frame(width: 6, height: 6)
                        Text(step.name).font(.caption2.monospaced().weight(.semibold))
                        Text(step.output).font(.caption2).foregroundStyle(.secondary).lineLimit(1)
                        Spacer()
                        Text("\(step.durationMs)ms").font(.system(size: 10, design: .monospaced)).foregroundStyle(.tertiary)
                    }
                }
            }
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 9)
        .dshGlassCard(cornerRadius: 16, theme: theme)
    }
}

// MARK: - Rich Message Row (Block Markdown, Code Cards, Tool Cards, Grouped Deliverables, Error Card, ReplyUsageBadge)

private struct ChatMessageRow: View {
    let message: ChatMessage
    let isLatestAssistant: Bool
    let isLatestUser: Bool
    let isActivelyStreaming: Bool
    let theme: AppVisualTheme
    let intensity: GlassIntensityPreference
    let accent: DshAccent
    let thinkingPlugin: GoThinkingStatus?
    let onOpenFile: (DeliveredFile) -> Void
    let onOpenLink: (URL) -> Void
    let onInstallPluginFile: (DeliveredFile) -> Void
    let onShare: () -> Void
    let onReplay: () -> Void
    let onFeedback: (Int) -> Void
    let onRegenerate: () -> Void
    let onEdit: () -> Void

    @Environment(\.colorScheme) private var colorScheme
    @State private var expandReasoning = false
    @State private var copied = false
    @State private var userCopied = false
    @State private var showUsageDetail = false
    @State private var expandLongMessage = false

    var body: some View {
        let dark = colorScheme == .dark
        let accentColor = Color(dsh: accent.seedColor(dark: dark))

        if message.role == .user {
            VStack(alignment: .trailing, spacing: 6) {
                if !message.attachments.isEmpty {
                    HStack(spacing: 6) {
                        ForEach(message.attachments) { att in
                            #if canImport(UIKit)
                            if att.isImage, let uiImg = UIImage(contentsOfFile: att.localPath) {
                                Image(uiImage: uiImg)
                                    .resizable()
                                    .scaledToFill()
                                    .frame(width: 72, height: 72)
                                    .clipShape(RoundedRectangle(cornerRadius: 12))
                            } else {
                                Label(att.name, systemImage: "doc.fill")
                                    .font(.caption2)
                                    .padding(.horizontal, 8)
                                    .padding(.vertical, 4)
                                    .dshGlassCapsule(theme: theme, intensity: intensity)
                            }
                            #endif
                        }
                    }
                }
                HStack {
                    Spacer(minLength: 44)
                    Text(message.content)
                        .font(.body)
                        .foregroundStyle(.primary)
                        .padding(.horizontal, 15)
                        .padding(.vertical, 11)
                        .dshGlassCard(cornerRadius: 20, spec: DswGlassTokens.card, theme: theme, intensity: intensity, tint: Color(dsh: accent.bubbleColor(dark: dark)))
                }
                HStack(spacing: 12) {
                    Text(message.createdAt.formatted(date: .omitted, time: .shortened))
                        .font(.system(size: 10))
                        .foregroundStyle(.tertiary)
                    Button {
                        #if os(iOS)
                        UIPasteboard.general.string = message.content
                        #endif
                        userCopied = true
                        Task { try? await Task.sleep(for: .seconds(1.4)); userCopied = false }
                    } label: {
                        Image(systemName: userCopied ? "checkmark" : "doc.on.doc")
                            .font(.caption2)
                            .foregroundStyle(userCopied ? .green : .secondary)
                    }
                    .buttonStyle(.plain)

                    if isLatestUser {
                        Button(action: onEdit) {
                            Image(systemName: "pencil").font(.caption2).foregroundStyle(.secondary)
                        }
                        .buttonStyle(.plain)
                    }
                }
            }
        } else {
            VStack(alignment: .leading, spacing: 10) {
                // 1. Streaming / Completed Reasoning Block (with live single-line preview when collapsed!)
                if let reasoning = message.reasoning, !reasoning.isEmpty {
                    DisclosureGroup(isExpanded: $expandReasoning) {
                        Text(reasoning)
                            .font(.caption)
                            .foregroundStyle(.secondary)
                            .padding(12)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .dshGlassCard(cornerRadius: 14, theme: theme, intensity: intensity)
                    } label: {
                        HStack(spacing: 6) {
                            Image(systemName: message.isInterrupted ? "exclamationmark.triangle.fill" : (isActivelyStreaming ? "sparkles" : "checkmark.circle"))
                                .font(.caption)
                                .foregroundStyle(message.isInterrupted ? .orange : (isActivelyStreaming ? accentColor : .secondary))
                            if message.isInterrupted {
                                let secStr = message.durationSeconds.map { String(format: "，用时 %.1f 秒", $0) } ?? ""
                                Text("已中断\(secStr) · 深度思考").font(.caption).foregroundStyle(.orange)
                            } else if isActivelyStreaming {
                                let previewLine = reasoning.split(whereSeparator: \.isNewline).last.map(String.init) ?? "深度思考中…"
                                Text("思考中：\(previewLine)").font(.caption).foregroundStyle(.secondary).lineLimit(1)
                            } else if let sec = message.durationSeconds {
                                Text(String(format: "已完成，用时 %.1f 秒 · 深度思考", sec)).font(.caption).foregroundStyle(.secondary)
                            } else {
                                Text("深度思考过程").font(.caption).foregroundStyle(.secondary)
                            }
                        }
                    }
                    .tint(.secondary)
                } else if message.isInterrupted && message.errorBanner == nil {
                    HStack(spacing: 6) {
                        Image(systemName: "exclamationmark.triangle.fill").font(.caption).foregroundStyle(.orange)
                        let secStr = message.durationSeconds.map { String(format: " · 用时 %.1f 秒", $0) } ?? ""
                        Text("已中断\(secStr)").font(.caption.weight(.medium)).foregroundStyle(.orange)
                    }
                }

                // 2. Real Tool Call Result Cards
                if !message.toolCalls.isEmpty {
                    VStack(alignment: .leading, spacing: 6) {
                        ForEach(message.toolCalls) { tool in
                            HStack(spacing: 8) {
                                Image(systemName: tool.succeeded ? "checkmark.circle.fill" : "xmark.circle.fill")
                                    .font(.caption)
                                    .foregroundStyle(tool.succeeded ? .green : .red)
                                VStack(alignment: .leading, spacing: 1) {
                                    Text(tool.name).font(.caption.monospaced().weight(.semibold))
                                    Text(tool.output).font(.caption2).foregroundStyle(.secondary).lineLimit(2)
                                }
                                Spacer()
                                Text("\(tool.durationMs)ms").font(.system(size: 10, design: .monospaced)).foregroundStyle(.tertiary)
                            }
                            .padding(.horizontal, 10)
                            .padding(.vertical, 8)
                            .dshGlassCard(cornerRadius: 12, theme: theme, intensity: intensity)
                        }
                    }
                }

                // 3. Dedicated Error Glass Card (separates failures from assistant prose!)
                if let err = message.errorBanner, !err.isEmpty {
                    VStack(alignment: .leading, spacing: 8) {
                        HStack(spacing: 6) {
                            Image(systemName: "exclamationmark.triangle.fill").foregroundStyle(.orange)
                            Text("请求未能完成").font(.subheadline.weight(.bold))
                            Spacer()
                            if isLatestAssistant {
                                Button("重试") { onRegenerate() }
                                    .font(.caption.weight(.bold))
                                    .foregroundStyle(accentColor)
                            }
                        }
                        Text(err).font(.caption).foregroundStyle(.secondary)
                    }
                    .padding(12)
                    .dshGlassCard(cornerRadius: 16, theme: theme, intensity: intensity, tint: .orange)
                }

                // 4. Rich Block Markdown Body (hides giant delivered HTML/SVG code walls + 24KB fold protection + code block cards + tables!)
                let displayBody = LocalDeliveryExtractor.displayMarkdown(from: message.content, deliveredFiles: message.deliveredFiles)
                if !displayBody.isEmpty {
                    let isHuge = displayBody.count > 24_000 && !expandLongMessage
                    let shownText = isHuge ? String(displayBody.prefix(24_000)) + "\n\n…" : displayBody
                    RichMarkdownView(
                        markdown: shownText,
                        theme: theme,
                        accentColor: accentColor,
                        onOpenLink: onOpenLink
                    )
                    if isHuge {
                        Button("展开完整内容（共 \(displayBody.count) 字）") {
                            expandLongMessage = true
                        }
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(accentColor)
                    }
                }

                // 5. SeekingStatus Shimmer while actively generating
                if isActivelyStreaming {
                    HStack(spacing: 8) {
                        Image("BrandDeepSeek")
                            .resizable()
                            .scaledToFit()
                            .frame(width: 16, height: 16)
                        let label = thinkingPlugin?.labelTemplate.replacingOccurrences(of: "{duration}", with: "").replacingOccurrences(of: "{elapsed}", with: "") ?? "DSHarness 思考与生成中…"
                        Text(label)
                            .font(.caption.weight(.medium))
                            .foregroundStyle(.secondary)
                        ProgressView().controlSize(.mini).tint(accentColor)
                    }
                    .padding(.top, 2)
                }

                // 6. Single Outer Grouped Delivery File Card (with image thumbnail & `⋯` action menu)
                if !message.deliveredFiles.isEmpty {
                    VStack(alignment: .leading, spacing: 8) {
                        HStack(spacing: 6) {
                            Image(systemName: "shippingbox.fill").font(.caption).foregroundStyle(accentColor)
                            Text("交付了 \(message.deliveredFiles.count) 个文件")
                                .font(.caption.weight(.semibold))
                                .foregroundStyle(.secondary)
                        }
                        .padding(.horizontal, 4)

                        ForEach(message.deliveredFiles) { file in
                            HStack(spacing: 10) {
                                Button { onOpenFile(file) } label: {
                                    HStack(spacing: 10) {
                                        deliveryThumbnail(file: file, accentColor: accentColor)
                                        VStack(alignment: .leading, spacing: 2) {
                                            Text(file.name).font(.subheadline.weight(.semibold)).foregroundStyle(.primary).lineLimit(1)
                                            Text("\(file.kind.badgeLabel) · \(file.formattedSize)").font(.caption2).foregroundStyle(.secondary)
                                        }
                                        Spacer()
                                    }
                                    .contentShape(Rectangle())
                                }
                                .buttonStyle(.plain)

                                Menu {
                                    Button("应用内预览", systemImage: "eye") { onOpenFile(file) }
                                    if file.name.lowercased().hasSuffix(".dshgo.json") {
                                        Button("安装为 DSH 插件", systemImage: "puzzlepiece.extension") { onInstallPluginFile(file) }
                                    }
                                    if let uStr = file.localURLString, let u = URL(string: uStr) {
                                        ShareLink(item: u) { Label("分享 / 导出", systemImage: "square.and.arrow.up") }
                                    }
                                } label: {
                                    Image(systemName: "ellipsis")
                                        .font(.caption)
                                        .foregroundStyle(.secondary)
                                        .frame(width: 28, height: 28)
                                }
                            }
                            .padding(10)
                            .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(Color.primary.opacity(0.04)))
                        }
                    }
                    .padding(12)
                    .dshGlassCard(cornerRadius: 18, theme: theme, intensity: intensity)
                }

                // 7. Message Action Row (HH:mm + Copy + Latest Like/Dislike/Regen + Replay + Share + ReplyUsageBadge Popover)
                if !message.content.isEmpty && !isActivelyStreaming {
                    HStack(spacing: 13) {
                        Button {
                            #if os(iOS)
                            UIPasteboard.general.string = message.content
                            #endif
                            copied = true
                            Task { try? await Task.sleep(for: .seconds(1.5)); copied = false }
                        } label: {
                            Image(systemName: copied ? "checkmark" : "doc.on.doc")
                                .font(.caption)
                                .foregroundStyle(copied ? .green : .secondary)
                        }
                        .buttonStyle(.plain)

                        if isLatestAssistant {
                            Button { onFeedback(1) } label: {
                                Image(systemName: message.feedback == 1 ? "hand.thumbsup.fill" : "hand.thumbsup")
                                    .font(.caption)
                                    .foregroundStyle(message.feedback == 1 ? accentColor : .secondary)
                            }
                            .buttonStyle(.plain)

                            Button { onFeedback(-1) } label: {
                                Image(systemName: message.feedback == -1 ? "hand.thumbsdown.fill" : "hand.thumbsdown")
                                    .font(.caption)
                                    .foregroundStyle(message.feedback == -1 ? .orange : .secondary)
                            }
                            .buttonStyle(.plain)

                            Button(action: onRegenerate) {
                                Image(systemName: "arrow.clockwise").font(.caption).foregroundStyle(.secondary)
                            }
                            .buttonStyle(.plain)
                        }

                        Button(action: onReplay) {
                            Image(systemName: "play.circle").font(.caption).foregroundStyle(.secondary)
                        }
                        .buttonStyle(.plain)

                        Button(action: onShare) {
                            Image(systemName: "square.and.arrow.up").font(.caption).foregroundStyle(.secondary)
                        }
                        .buttonStyle(.plain)

                        Spacer()

                        Text(message.createdAt.formatted(date: .omitted, time: .shortened))
                            .font(.system(size: 10))
                            .foregroundStyle(.tertiary)

                        if let tokens = message.tokenCount, tokens > 0 {
                            Button {
                                showUsageDetail.toggle()
                            } label: {
                                HStack(spacing: 4) {
                                    Image(systemName: "chart.bar.fill").font(.system(size: 9))
                                    Text(formatCompactTokens(tokens)).font(.caption2.monospacedDigit())
                                }
                                .foregroundStyle(.secondary)
                                .padding(.horizontal, 7)
                                .padding(.vertical, 3)
                                .background(Capsule().fill(Color.primary.opacity(0.06)))
                            }
                            .buttonStyle(.plain)
                            .popover(isPresented: $showUsageDetail) {
                                VStack(alignment: .leading, spacing: 6) {
                                    Text("回复用量详情").font(.caption.weight(.bold))
                                    Divider()
                                    if let p = message.promptTokens { LabeledContent("输入 Token", value: "\(p)") }
                                    if let c = message.completionTokens { LabeledContent("输出 Token", value: "\(c)") }
                                    if let k = message.cachedTokens, k > 0 { LabeledContent("缓存命中", value: "\(k)") }
                                    LabeledContent("总计", value: "\(tokens) tok")
                                    if let sec = message.durationSeconds, sec > 0 {
                                        let out = Double(message.completionTokens ?? tokens)
                                        LabeledContent("吞吐速率", value: String(format: "%.1f tok/s", out / sec))
                                    }
                                }
                                .font(.caption2.monospacedDigit())
                                .padding(14)
                                .frame(minWidth: 200)
                                .presentationCompactAdaptation(.popover)
                            }
                        }
                    }
                    .padding(.top, 2)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
    }

    @ViewBuilder
    private func deliveryThumbnail(file: DeliveredFile, accentColor: Color) -> some View {
        #if canImport(UIKit)
        if file.kind == .image, let uStr = file.localURLString, let u = URL(string: uStr),
           let data = try? Data(contentsOf: u), let ui = UIImage(data: data) {
            Image(uiImage: ui)
                .resizable()
                .scaledToFill()
                .frame(width: 40, height: 40)
                .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
        } else {
            Image(systemName: iconName(for: file.kind))
                .font(.title3)
                .foregroundStyle(accentColor)
                .frame(width: 40, height: 40)
                .background(RoundedRectangle(cornerRadius: 10, style: .continuous).fill(accentColor.opacity(0.13)))
        }
        #endif
    }

    private func iconName(for kind: DeliveredFileKind) -> String {
        switch kind {
        case .html: return "globe"
        case .svg: return "scribble.variable"
        case .pdf: return "doc.richtext.fill"
        case .archive: return "doc.zipper"
        case .office: return "doc.text.fill"
        case .image: return "photo"
        case .video: return "play.rectangle.fill"
        case .audio: return "waveform"
        case .code: return "chevron.left.forwardslash.chevron.right"
        case .markdown: return "doc.richtext"
        case .csv: return "tablecells"
        case .text, .binary: return "doc.text"
        }
    }
}

// MARK: - Block Markdown Renderer (Fenced Code Cards + 1-Tap Copy + Headings + Tables + In-App Link Interception)

private struct RichMarkdownView: View {
    let markdown: String
    let theme: AppVisualTheme
    let accentColor: Color
    let onOpenLink: (URL) -> Void

    enum Block: Identifiable {
        case prose(Int, String)
        case heading(Int, Int, String)
        case code(Int, String, String)
        case table(Int, [[String]])

        var id: Int {
            switch self {
            case let .prose(i, _), let .heading(i, _, _), let .code(i, _, _), let .table(i, _): return i
            }
        }
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            ForEach(parseBlocks(markdown)) { block in
                switch block {
                case let .heading(_, level, text):
                    Text(LocalizedStringKey(text))
                        .font(level == 1 ? .title3.weight(.bold) : (level == 2 ? .headline.weight(.bold) : .subheadline.weight(.bold)))
                        .foregroundStyle(.primary)
                        .padding(.top, 4)
                case let .code(_, lang, code):
                    CodeBlockCard(language: lang, code: code, accentColor: accentColor)
                case let .table(_, rows):
                    ScrollView(.horizontal, showsIndicators: false) {
                        VStack(alignment: .leading, spacing: 1) {
                            ForEach(Array(rows.enumerated()), id: \.offset) { rIdx, cols in
                                HStack(spacing: 1) {
                                    ForEach(Array(cols.enumerated()), id: \.offset) { _, cell in
                                        Text(cell)
                                            .font(rIdx == 0 ? .caption.weight(.bold) : .caption)
                                            .padding(.horizontal, 10)
                                            .padding(.vertical, 6)
                                            .frame(minWidth: 92, alignment: .leading)
                                            .background(rIdx == 0 ? Color.primary.opacity(0.09) : Color.primary.opacity(0.03))
                                    }
                                }
                            }
                        }
                        .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                    }
                case let .prose(_, text):
                    Text(LocalizedStringKey(text))
                        .font(.body)
                        .foregroundStyle(.primary)
                        .textSelection(.enabled)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .environment(\.openURL, OpenURLAction { url in
                            if url.scheme == "https" || url.scheme == "http" {
                                onOpenLink(url)
                                return .handled
                            }
                            return .systemAction
                        })
                }
            }
        }
    }

    private func parseBlocks(_ raw: String) -> [Block] {
        let lines = raw.components(separatedBy: .newlines)
        var blocks: [Block] = []
        var proseBuf: [String] = []
        var i = 0
        var nextId = 0

        func flushProse() {
            let joined = proseBuf.joined(separator: "\n").trimmingCharacters(in: .whitespacesAndNewlines)
            if !joined.isEmpty {
                blocks.append(.prose(nextId, joined))
                nextId += 1
            }
            proseBuf.removeAll()
        }

        while i < lines.count {
            let line = lines[i]
            let trimmed = line.trimmingCharacters(in: .whitespaces)

            // Fenced code block
            if trimmed.hasPrefix("```") {
                flushProse()
                let lang = String(trimmed.dropFirst(3)).trimmingCharacters(in: .whitespaces)
                var codeLines: [String] = []
                i += 1
                while i < lines.count {
                    if lines[i].trimmingCharacters(in: .whitespaces).hasPrefix("```") {
                        i += 1
                        break
                    }
                    codeLines.append(lines[i])
                    i += 1
                }
                blocks.append(.code(nextId, lang.isEmpty ? "code" : lang, codeLines.joined(separator: "\n")))
                nextId += 1
                continue
            }

            // Markdown heading (# / ## / ###)
            if trimmed.hasPrefix("### ") {
                flushProse()
                blocks.append(.heading(nextId, 3, String(trimmed.dropFirst(4))))
                nextId += 1
                i += 1
                continue
            } else if trimmed.hasPrefix("## ") {
                flushProse()
                blocks.append(.heading(nextId, 2, String(trimmed.dropFirst(3))))
                nextId += 1
                i += 1
                continue
            } else if trimmed.hasPrefix("# ") {
                flushProse()
                blocks.append(.heading(nextId, 1, String(trimmed.dropFirst(2))))
                nextId += 1
                i += 1
                continue
            }

            // Markdown pipe table (header + separator row)
            if trimmed.hasPrefix("|") && trimmed.hasSuffix("|"),
               i + 1 < lines.count,
               lines[i + 1].trimmingCharacters(in: .whitespaces).contains("---") {
                flushProse()
                var rows: [[String]] = []
                while i < lines.count {
                    let rowLine = lines[i].trimmingCharacters(in: .whitespaces)
                    guard rowLine.hasPrefix("|") else { break }
                    let cells = rowLine.trimmingCharacters(in: CharacterSet(charactersIn: "|"))
                        .split(separator: "|", omittingEmptySubsequences: false)
                        .map { $0.trimmingCharacters(in: .whitespaces) }
                    if !cells.allSatisfy({ $0.allSatisfy({ $0 == "-" || $0 == ":" }) }) {
                        rows.append(cells)
                    }
                    i += 1
                }
                if !rows.isEmpty {
                    blocks.append(.table(nextId, rows))
                    nextId += 1
                }
                continue
            }

            proseBuf.append(line)
            i += 1
        }
        flushProse()
        return blocks
    }
}

private struct CodeBlockCard: View {
    let language: String
    let code: String
    let accentColor: Color
    @State private var copied = false

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            HStack {
                Text(language.uppercased())
                    .font(.system(size: 10, weight: .bold, design: .monospaced))
                    .foregroundStyle(Color(hex: 0x94A3B8))
                Spacer()
                Button {
                    #if canImport(UIKit)
                    UIPasteboard.general.string = code
                    #endif
                    copied = true
                    Task { try? await Task.sleep(for: .seconds(1.5)); copied = false }
                } label: {
                    HStack(spacing: 4) {
                        Image(systemName: copied ? "checkmark" : "doc.on.doc")
                        Text(copied ? "已复制" : "复制")
                    }
                    .font(.system(size: 11, weight: .semibold))
                    .foregroundStyle(copied ? .green : Color(hex: 0xCBD5E1))
                }
                .buttonStyle(.plain)
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 8)
            .background(Color.white.opacity(0.06))

            ScrollView(.horizontal, showsIndicators: false) {
                Text(code)
                    .font(.system(size: 12, design: .monospaced))
                    .foregroundStyle(Color(hex: 0xE2E8F0))
                    .textSelection(.enabled)
                    .padding(12)
            }
        }
        .background(Color(hex: 0x0B101C))
        .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).strokeBorder(Color.white.opacity(0.10), lineWidth: 0.8))
    }
}

private func formatCompactTokens(_ tokens: Int) -> String {
    if tokens >= 1_000_000 { return String(format: "%.1fM tok", Double(tokens) / 1_000_000.0) }
    if tokens >= 1_000 { return String(format: "%.1fK tok", Double(tokens) / 1_000.0) }
    return "\(tokens) tok"
}
