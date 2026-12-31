import DSHarnessCore
import SwiftUI
#if canImport(UIKit)
import UIKit
#endif

/// Isolates `@Observable` reads of `ComposerDraftModel.text` inside its own `body`
/// so typing in the composer does not invalidate the outer `ChatView` hierarchy.
struct ChatComposerDockScope<Content: View>: View {
    private let content: () -> Content

    init(@ViewBuilder content: @escaping () -> Content) {
        self.content = content
    }

    var body: some View {
        content()
    }
}

extension ChatView {
    /// Gemini-style centered floating neutral Liquid Glass workspace pill anchored cleanly beneath the top header bar.
    @ViewBuilder
    var topFloatingWorkspacePill: some View {
        if store.isDesktopMode {
            let activeWs = store.activeRemoteWorkspace
            Menu {
                ForEach(store.remoteWorkspaces) { ws in
                    Button {
                        store.selectedRemoteWorkspaceId = ws.id
                    } label: {
                        Label(ws.title, systemImage: activeWs?.id == ws.id ? "checkmark" : "folder")
                    }
                }
                if !store.remoteWorkspaces.isEmpty {
                    Divider()
                }
                Button {
                    Task { await store.refreshRemoteSessions() }
                } label: {
                    Label(store.t("刷新电脑工作区"), systemImage: "arrow.clockwise")
                }
            } label: {
                HStack(spacing: 7) {
                    Image(systemName: "doc.on.doc")
                        .font(.system(size: 14, weight: .regular))
                        .foregroundStyle(.primary.opacity(0.85))
                    Text(activeWs?.title ?? store.t("选择电脑工作区"))
                        .font(.system(size: 14.5, weight: .medium))
                        .foregroundStyle(.primary)
                        .lineLimit(1)
                }
                .padding(.horizontal, 15)
                .padding(.vertical, 8.5)
                .dshGlassCapsule(spec: DswGlassTokens.floating, theme: store.visualTheme, intensity: store.glassIntensity, interactive: false)
                .frame(maxWidth: 260)
            }
            .buttonStyle(.plain)
            .accessibilityIdentifier("btn_top_desktop_workspace")
        } else {
            let bound = store.activeBoundWorkspace
            Button {
                showTaskFolderPicker = true
            } label: {
                HStack(spacing: 7) {
                    Image(systemName: bound == nil ? "folder.badge.plus" : (bound!.isExternal ? "folder" : "doc.on.doc"))
                        .font(.system(size: 14, weight: .regular))
                        .foregroundStyle(bound == nil ? Color.secondary : Color.primary.opacity(0.85))
                    Text(bound?.name ?? store.t("绑定任务文件夹"))
                        .font(.system(size: 14.5, weight: .medium))
                        .foregroundStyle(bound == nil ? Color.secondary : Color.primary)
                        .lineLimit(1)
                }
                .padding(.horizontal, 15)
                .padding(.vertical, 8.5)
                .dshGlassCapsule(spec: DswGlassTokens.floating, theme: store.visualTheme, intensity: store.glassIntensity, interactive: false)
                .frame(maxWidth: 260)
            }
            .buttonStyle(.plain)
            .accessibilityIdentifier("btn_task_bound_folder")
        }
    }

    // MARK: - Top Header Bar (Exact Fig. 1 & Fig. 4: `=` + VendorIcon Model Effort ⌄ | Temporary Chat + Avatar)

    func topChromeBar(conversation: ChatConversation, accentColor: Color) -> some View {
        let isDesktop = store.isDesktopMode
        let desktopGreen = Color(hex: 0x10B981)
        let activePhone = store.activeSelectablePhoneModel
        let displayedModelId: String = isDesktop ? store.activeRemoteModelId : (activePhone?.modelId ?? "")
        let displayedProviderName: String = isDesktop ? store.activeRemoteProviderName : (activePhone?.provider.name ?? "")
        let hasDisplayedModel = !displayedModelId.isEmpty
        let brand = hasDisplayedModel ? ModelVendorBrand.detect(modelId: displayedModelId, providerName: displayedProviderName) : nil
        let effortLabel: String = {
            if isDesktop { return hasDisplayedModel ? (store.activeRemoteEffortLabel ?? "") : "" }
            return activePhone != nil ? store.t(store.reasoningEffort.labelZh) : ""
        }()
        let isTaskEmpty = !isDesktop && store.taskMode != .chat && conversation.messages.isEmpty

        return HStack(spacing: 12) {
            DshGlassCircleButton(systemImage: "line.3.horizontal", theme: store.visualTheme, size: 42, useTwoLineMenu: true, interactive: false) {
                if showModelPopover { showModelPopover = false }
                withAnimation(.spring(response: 0.32, dampingFraction: 0.84)) { showDrawer = true }
            }
            .accessibilityIdentifier("btn_drawer")

            Button {
                withAnimation(.snappy(duration: 0.22)) {
                    showModelPopover.toggle()
                }
            } label: {
                VStack(alignment: .leading, spacing: 2) {
                    if isDesktop {
                        HStack(spacing: 5) {
                            Image(systemName: "desktopcomputer")
                                .font(.system(size: 10, weight: .semibold))
                                .foregroundStyle(desktopGreen)
                            Text(conversation.messages.isEmpty ? "\(store.t("电脑端")) · \(store.desktopDisplayName)" : conversation.title)
                                .font(.caption.weight(.semibold))
                                .foregroundStyle(conversation.messages.isEmpty ? desktopGreen : .secondary)
                                .lineLimit(1)
                            Circle()
                                .fill(store.isCurrentlyStreaming ? Color.blue : (store.desktopEventsConnected ? desktopGreen : Color.orange))
                                .frame(width: 6, height: 6)
                        }
                    } else if store.isTemporaryChat {
                        HStack(spacing: 4) {
                            DshTemporaryChatIcon(isActive: true, accent: accentColor)
                                .scaleEffect(0.62)
                                .frame(width: 12, height: 12)
                            Text(store.t("临时对话 · 不保存记录"))
                                .font(.caption2.weight(.semibold))
                                .foregroundStyle(accentColor)
                                .lineLimit(1)
                        }
                    }
                    HStack(spacing: 6) {
                        if let brand {
                            VendorIconView(brand: brand, size: 17)
                            Text(ModelNameFormatter.displayTitle(for: displayedModelId))
                                .font(.body.weight(.medium))
                                .foregroundStyle(.primary)
                                .lineLimit(1)
                        } else {
                            Text(store.t("选择模型"))
                                .font(.body.weight(.medium))
                                .foregroundStyle(.primary)
                                .lineLimit(1)
                        }
                        if !effortLabel.isEmpty {
                            Text(effortLabel)
                                .font(.subheadline)
                                .foregroundStyle(.secondary)
                                .lineLimit(1)
                        }
                        Image(systemName: "chevron.down")
                            .font(.system(size: 10, weight: .semibold))
                            .foregroundStyle(.secondary)
                            .rotationEffect(.degrees(showModelPopover ? 180 : 0))
                    }
                }
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityIdentifier("btn_model_picker")

            Spacer(minLength: 6)

            if !isDesktop && !conversation.messages.isEmpty {
                // Gemini Fig. 2 Active Conversation Top-Right Merged Pill: `( New Chat / Active Temporary ✎ | More ⋯ )`
                HStack(spacing: 4) {
                    if store.isTemporaryChat {
                        Button {
                            #if canImport(UIKit)
                            UIImpactFeedbackGenerator(style: .light).impactOccurred()
                            #endif
                            speechSpeaker.stop()
                            store.toggleTemporaryChat()
                        } label: {
                            DshTemporaryChatIcon(isActive: true, accent: accentColor)
                                .frame(width: 40, height: 40)
                        }
                        .buttonStyle(.plain)
                        .accessibilityIdentifier("btn_temporary_chat")
                        .accessibilityLabel(store.t("退出临时对话"))
                    } else {
                        Button {
                            #if canImport(UIKit)
                            UIImpactFeedbackGenerator(style: .light).impactOccurred()
                            #endif
                            speechSpeaker.stop()
                            store.createNewConversation()
                        } label: {
                            Image(systemName: "square.and.pencil")
                                .font(.system(size: 16.5, weight: .regular))
                                .foregroundStyle(.primary.opacity(0.88))
                                .frame(width: 40, height: 40)
                        }
                        .buttonStyle(.plain)
                        .accessibilityIdentifier("btn_top_new_chat")
                        .accessibilityLabel(store.t("新建对话"))
                    }

                    Menu {
                        Button(store.t("分享会话卡"), systemImage: "square.and.arrow.up") {
                            store.activeShareConversation = conversation
                        }
                        Button(store.t("回放思考过程"), systemImage: "play.circle") {
                            store.activeReplayConversation = conversation
                        }
                        Button(
                            store.isTemporaryChat ? store.t("退出临时对话") : store.t("临时对话"),
                            systemImage: store.isTemporaryChat ? "xmark.circle" : "bubble.left.and.exclamationmark.bubble.right"
                        ) {
                            speechSpeaker.stop()
                            store.toggleTemporaryChat()
                        }
                        if store.taskMode != .chat {
                            Button(store.t("工作区文件夹"), systemImage: "folder") {
                                showTaskFolderPicker = true
                            }
                        }
                        if !isDesktop {
                            Menu {
                                ForEach(LocalPermissionMode.allCases) { mode in
                                    Button {
                                        store.setPermissionMode(mode)
                                    } label: {
                                        if store.permissionMode == mode {
                                            Label(store.t(mode.labelZh), systemImage: "checkmark")
                                        } else {
                                            Text(store.t(mode.labelZh))
                                        }
                                    }
                                }
                            } label: {
                                Label(
                                    "\(store.t("权限模式")) · \(store.t(store.permissionMode.labelZh))",
                                    systemImage: store.permissionMode == .readOnly ? "lock.shield" : "checkmark.shield"
                                )
                            }
                        }
                        Divider()
                        Button(store.t("账号与设置"), systemImage: "person.crop.circle") {
                            if showModelPopover { showModelPopover = false }
                            onOpenAccount()
                        }
                    } label: {
                        Image(systemName: "ellipsis")
                            .font(.system(size: 16.5, weight: .medium))
                            .foregroundStyle(.primary.opacity(0.88))
                            .frame(width: 40, height: 40)
                    }
                    .tint(.primary)
                    .accessibilityIdentifier("btn_top_more")
                }
                .padding(.horizontal, 4)
                .frame(height: 42)
                .dshGlass(
                    in: Capsule(),
                    spec: DswGlassTokens.chrome,
                    theme: store.visualTheme,
                    tint: store.isTemporaryChat ? accentColor : nil,
                    interactive: false
                )
            } else {
                topRightChromeGlassCluster(
                    isDesktop: isDesktop,
                    isTaskEmpty: isTaskEmpty,
                    desktopGreen: desktopGreen,
                    accentColor: accentColor
                )
            }
        }
        .padding(.horizontal, 16)
        .padding(.top, 6)
        .padding(.bottom, 10)
    }

    /// Top-right circular Liquid Glass chrome cluster (`临时对话` + `头像`).
    /// On iOS 26+, wraps both glass orbs inside ONE `GlassEffectContainer(spacing: 11)` with
    /// `.glassEffectID` + `.glassEffectTransition(.matchedGeometry)` so switching `聊天 ↔ 任务`
    /// physically merges/pops the Temporary Chat bubble INTO & OUT OF the Avatar bubble with real
    /// Apple Liquid Glass droplet tension (matching Gemini video 00:14.45–00:14.70 & 00:15.65–00:15.80).
    @ViewBuilder
    private func topRightChromeGlassCluster(
        isDesktop: Bool,
        isTaskEmpty: Bool,
        desktopGreen: Color,
        accentColor: Color
    ) -> some View {
        let dropletTransition: AnyTransition = reduceMotion
            ? .opacity
            : .offset(x: 54).combined(with: .scale(scale: 0.28)).combined(with: .opacity)

        let avatarInnerContent = Group {
            #if canImport(UIKit)
            if let data = store.accountAvatarData {
                DshCachedThumbnail(
                    source: .data(data, cacheKey: MediaAssetCache.stableDataKey(prefix: "avatar", data: data)),
                    maxPixelSize: 120
                ) { img in
                    Image(uiImage: img)
                        .resizable()
                        .scaledToFill()
                        .frame(width: 36, height: 36)
                        .clipShape(Circle())
                } placeholder: {
                    if let name = store.accountCredential?.user?.nickname ?? store.accountCredential?.username,
                       let first = name.first {
                        Text(String(first).uppercased())
                            .font(.system(size: 14, weight: .bold))
                            .foregroundStyle(accentColor)
                    } else {
                        Image(systemName: "person.fill")
                            .font(.system(size: 15, weight: .semibold))
                            .foregroundStyle(.primary.opacity(0.84))
                    }
                }
            } else if let name = store.accountCredential?.user?.nickname ?? store.accountCredential?.username,
                      let first = name.first {
                Text(String(first).uppercased())
                    .font(.subheadline.weight(.bold))
                    .foregroundStyle(.white)
                    .frame(width: 36, height: 36)
                    .background(
                        Circle().fill(
                            LinearGradient(
                                colors: [accentColor, Color.indigo],
                                startPoint: .topLeading,
                                endPoint: .bottomTrailing
                            )
                        )
                    )
            } else {
                Image(systemName: "person.fill")
                    .font(.system(size: 16, weight: .semibold))
                    .foregroundStyle(.primary.opacity(0.85))
                    .frame(width: 36, height: 36)
                    .background(Circle().fill(Color.primary.opacity(0.08)))
            }
            #else
            Image(systemName: "person.fill")
                .frame(width: 36, height: 36)
            #endif
        }
        .blur(radius: topRightBlurPulse ? 4.8 : 0)
        .frame(width: 42, height: 42)

        if #available(iOS 26.0, *), store.visualTheme.isLiquidGlass {
            let baseGlass: Glass = .regular
            let tempGlass: Glass = (store.isTemporaryChat ? baseGlass.tint(accentColor.opacity(0.26)) : baseGlass).interactive()
            let desktopGlass: Glass = baseGlass.tint(desktopGreen.opacity(0.26)).interactive()
            let avatarGlass: Glass = baseGlass.interactive()

            // Official Apple iOS 26 Liquid Glass droplet morphing:
            // At rest (`isTopChromeMorphing == false`), spacing is `0` so the two circles stay 100% separate
            // with zero peanut bridge; during the mode-switch pop-in/pop-out (`spacing = 24`), native
            // `.matchedGeometry` melts/buds Temporary Chat straight into & out of the Avatar glass orb,
            // then snaps cleanly apart as it lands!
            GlassEffectContainer(spacing: isTopChromeMorphing ? 24 : 0) {
                HStack(spacing: 10) {
                    if isDesktop {
                        Button {
                            #if canImport(UIKit)
                            UIImpactFeedbackGenerator(style: .light).impactOccurred()
                            #endif
                            Task {
                                if let sid = store.activeRemoteSessionId {
                                    await store.loadRemoteSessionHistory(sessionId: sid, silent: false)
                                    await store.loadRemoteSessionExtras(sessionId: sid)
                                } else {
                                    await store.refreshRemoteSessions()
                                }
                            }
                        } label: {
                            Group {
                                if store.isRefreshingDesktopSessions || store.isLoadingRemoteHistory {
                                    ProgressView().controlSize(.mini)
                                } else {
                                    Image(systemName: "arrow.clockwise")
                                        .font(.system(size: 15.5, weight: .medium))
                                        .foregroundStyle(.primary)
                                }
                            }
                            .frame(width: 42, height: 42)
                        }
                        .buttonStyle(.plain)
                        .glassEffect(desktopGlass, in: Circle())
                        .glassEffectID("top_desktop_sync", in: topChromeGlassNamespace)
                        .glassEffectTransition(reduceMotion ? .materialize : .matchedGeometry)
                        .accessibilityLabel(store.t("同步桌面会话"))
                    } else if !isTaskEmpty {
                        Button {
                            #if canImport(UIKit)
                            UIImpactFeedbackGenerator(style: .light).impactOccurred()
                            #endif
                            speechSpeaker.stop()
                            store.toggleTemporaryChat()
                        } label: {
                            DshTemporaryChatIcon(isActive: store.isTemporaryChat, accent: accentColor)
                                .frame(width: 42, height: 42)
                        }
                        .buttonStyle(.plain)
                        .glassEffect(tempGlass, in: Circle())
                        .glassEffectID("top_temp_chat", in: topChromeGlassNamespace)
                        .glassEffectTransition(reduceMotion ? .materialize : .matchedGeometry)
                        .accessibilityIdentifier("btn_temporary_chat")
                        .accessibilityLabel(store.t("临时对话"))
                    }

                    Button {
                        if showModelPopover { showModelPopover = false }
                        onOpenAccount()
                    } label: {
                        avatarInnerContent
                    }
                    .buttonStyle(.plain)
                    .glassEffect(avatarGlass, in: Circle())
                    .glassEffectID("top_avatar", in: topChromeGlassNamespace)
                    .accessibilityIdentifier("btn_top_avatar")
                    .accessibilityLabel(store.t("账号与设置"))
                }
            }
            .animation(.spring(response: 0.44, dampingFraction: 0.76), value: isTaskEmpty)
            .animation(.spring(response: 0.44, dampingFraction: 0.76), value: isDesktop)
        } else {
            HStack(spacing: 10) {
                if isDesktop {
                    Button {
                        #if canImport(UIKit)
                        UIImpactFeedbackGenerator(style: .light).impactOccurred()
                        #endif
                        Task {
                            if let sid = store.activeRemoteSessionId {
                                await store.loadRemoteSessionHistory(sessionId: sid, silent: false)
                                await store.loadRemoteSessionExtras(sessionId: sid)
                            } else {
                                await store.refreshRemoteSessions()
                            }
                        }
                    } label: {
                        Group {
                            if store.isRefreshingDesktopSessions || store.isLoadingRemoteHistory {
                                ProgressView().controlSize(.mini)
                            } else {
                                Image(systemName: "arrow.clockwise")
                                    .font(.system(size: 15.5, weight: .medium))
                                    .foregroundStyle(.primary)
                            }
                        }
                        .frame(width: 42, height: 42)
                        .dshGlass(
                            in: Circle(),
                            spec: DswGlassTokens.chrome,
                            theme: store.visualTheme,
                            tint: desktopGreen,
                            interactive: false
                        )
                    }
                    .buttonStyle(.plain)
                    .transition(dropletTransition)
                    .zIndex(1)
                    .accessibilityLabel(store.t("同步桌面会话"))
                } else if !isTaskEmpty {
                    Button {
                        #if canImport(UIKit)
                        UIImpactFeedbackGenerator(style: .light).impactOccurred()
                        #endif
                        speechSpeaker.stop()
                        store.toggleTemporaryChat()
                    } label: {
                        DshTemporaryChatIcon(isActive: store.isTemporaryChat, accent: accentColor)
                            .frame(width: 42, height: 42)
                            .dshGlass(
                                in: Circle(),
                                spec: DswGlassTokens.chrome,
                                theme: store.visualTheme,
                                tint: store.isTemporaryChat ? accentColor : nil,
                                interactive: false
                            )
                    }
                    .buttonStyle(.plain)
                    .transition(dropletTransition)
                    .zIndex(1)
                    .accessibilityIdentifier("btn_temporary_chat")
                    .accessibilityLabel(store.t("临时对话"))
                }

                Button {
                    if showModelPopover { showModelPopover = false }
                    onOpenAccount()
                } label: {
                    avatarInnerContent
                        .dshGlass(in: Circle(), spec: DswGlassTokens.chrome, theme: store.visualTheme, interactive: false)
                }
                .buttonStyle(.plain)
                .scaleEffect(topRightBlurPulse ? 1.07 : 1.0)
                .zIndex(2)
                .accessibilityIdentifier("btn_top_avatar")
                .accessibilityLabel(store.t("账号与设置"))
            }
            .animation(.spring(response: 0.44, dampingFraction: 0.74), value: isTaskEmpty)
        }
    }

    func remoteTodoPanel(accentColor: Color) -> some View {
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
            Label(String(format: store.t("电脑端任务清单（%@/%@）"), "\(done)", "\(store.remoteTodos.count)"), systemImage: "checklist")
                .font(.caption.weight(.semibold))
                .foregroundStyle(accentColor)
        }
        .padding(12)
        .dshGlassCard(cornerRadius: 16, theme: store.visualTheme, intensity: store.glassIntensity)
    }

    func emptyHeroSection(accentColor: Color) -> some View {
        let isDesktop = store.isDesktopMode
        let desktopGreen = Color(hex: 0x10B981)
        let isChatMode = store.taskMode == .chat
        let nickname = store.accountCredential?.user?.nickname ?? store.accountCredential?.username
        let heroHeadline: String = {
            if isDesktop {
                if let name = nickname, !name.isEmpty {
                    return "\(name)，\(store.t("电脑端已就绪"))"
                }
                return store.t("电脑端已就绪，开始远程协作")
            }
            if store.isTemporaryChat {
                return store.t("临时对话，不保存记录")
            }
            if !isChatMode {
                return store.t("让我们完成一个待办事项吧")
            }
            return ChatStarterPromptEngine.heroGreeting(nickname: nickname, language: store.languagePreference)
        }()

        let hasTypedDraft = !composerText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        // Keep Logo & Headline floating smoothly above the keyboard when empty (matching Gemini 00:04.9–00:06.3 & 00:13.0)!
        // Only hide hero once user attaches files/formulas or begins typing a draft.
        let hideHero = !store.pendingAttachments.isEmpty || !store.pendingFormulas.isEmpty || hasTypedDraft
        let isKeyboardOpen = composerFocused
        let showStarterRows = !hideHero && !isDesktop && isChatMode && !store.isTemporaryChat
        let bottomClearance: CGFloat = {
            if !store.activeConversation.isRemote && !store.hasUsablePhoneModel {
                return isKeyboardOpen ? 142 : 186
            }
            return isKeyboardOpen ? 106 : 144
        }()

        return VStack(spacing: 0) {
            // 1 : 2 golden vertical rhythm places BrandLogo + Greeting cleanly at Gemini's ~33% optical height,
            // and compresses gracefully when keyboard rises so Hero floats cleanly centered above keyboard!
            Spacer(minLength: isKeyboardOpen ? 18 : 48)

            // Centered Brand Emblem + Optical Blur-Dissolve Greeting
            if !hideHero {
                VStack(spacing: isKeyboardOpen ? 11 : 14) {
                    if isDesktop {
                        Button {
                            onOpenDesktopConnect()
                        } label: {
                            HStack(spacing: 7) {
                                Circle()
                                    .fill(store.desktopEventsConnected ? desktopGreen : Color.orange)
                                    .frame(width: 7, height: 7)
                                Image(systemName: "desktopcomputer")
                                    .font(.caption.weight(.semibold))
                                    .foregroundStyle(desktopGreen)
                                Text("\(store.t("电脑端")) · \(store.desktopDisplayName)")
                                    .font(.caption.weight(.semibold))
                                    .foregroundStyle(.primary)
                                    .lineLimit(1)
                            }
                            .padding(.horizontal, 13)
                            .padding(.vertical, 6)
                            .dshGlassCapsule(theme: store.visualTheme, intensity: store.glassIntensity, tint: desktopGreen)
                        }
                        .buttonStyle(.plain)
                    }

                    Image("BrandLogo")
                        .resizable()
                        .scaledToFit()
                        .foregroundStyle(
                            LinearGradient(
                                colors: isDesktop
                                    ? [Color(hex: 0x34D399), Color(hex: 0x10B981), Color(hex: 0x38BDF8)]
                                    : (isChatMode
                                        ? [Color(hex: 0x38BDF8), Color(hex: 0x3B82F6), Color(hex: 0x818CF8)]
                                        : [Color(hex: 0x818CF8), Color(hex: 0x6366F1), Color(hex: 0x38BDF8)]),
                                startPoint: .topLeading,
                                endPoint: .bottomTrailing
                            )
                        )
                        .shadow(color: (isDesktop ? desktopGreen : (isChatMode ? Color(hex: 0x3B82F6) : Color(hex: 0x6366F1))).opacity(0.38), radius: 12, y: 2)
                        .frame(width: isKeyboardOpen ? 34 : 38, height: isKeyboardOpen ? 34 : 38)
                        .scaleEffect(heroLogoPulse ? 1.09 : 1.0)
                        .rotationEffect(.degrees(heroLogoPulse ? 8 : 0))

                    ZStack {
                        Text(heroHeadline)
                            .font(.system(size: isKeyboardOpen ? 25 : 28, weight: .regular))
                            .tracking(-0.2)
                            .lineSpacing(isKeyboardOpen ? 3 : 5)
                            .foregroundStyle(.primary.opacity(0.94))
                            .multilineTextAlignment(.center)
                            .padding(.horizontal, 40)
                            .id(heroHeadline)
                            .transition(reduceMotion ? .opacity : .dshBlurDissolve)
                    }
                    .animation(.easeInOut(duration: 0.28), value: heroHeadline)

                    if isDesktop {
                        Text(store.t("打开左上角抽屉可浏览同步的电脑工作区与全部历史会话"))
                            .font(.footnote)
                            .foregroundStyle(.secondary)
                            .multilineTextAlignment(.center)
                            .padding(.horizontal, 36)
                    }
                }
                .transition(reduceMotion ? .opacity : .dshBlurDissolve)
            }

            Spacer(minLength: isKeyboardOpen ? 16 : 48)
            if !isKeyboardOpen {
                Spacer(minLength: 24)
            }

            // Fig. 1 Chat Mode ONLY: 3 dynamic, diverse-icon borderless left-aligned prompt rows with staggered cascade
            if !hideHero && !isDesktop && !store.isTemporaryChat {
                let displayedPrompts = starterPrompts.isEmpty
                    ? ChatStarterPromptEngine.sample(count: 3, language: store.languagePreference)
                    : starterPrompts
                VStack(alignment: .leading, spacing: isKeyboardOpen ? 14 : 22) {
                    ForEach(Array(displayedPrompts.enumerated()), id: \.element.id) { idx, item in
                        Button {
                            #if canImport(UIKit)
                            UIImpactFeedbackGenerator(style: .light).impactOccurred()
                            #endif
                            DshKeyboardDismiss.suppressBriefly()
                            store.setComposerText(item.promptText)
                            composerFocused = true
                        } label: {
                            HStack(spacing: 18) {
                                Image(systemName: item.icon)
                                    .font(.system(size: 17, weight: .light))
                                    .foregroundStyle(.primary.opacity(0.84))
                                    .frame(width: 22, alignment: .center)
                                Text(item.title)
                                    .font(.system(size: isKeyboardOpen ? 15.5 : 16, weight: .regular))
                                    .foregroundStyle(.primary.opacity(0.88))
                                    .lineLimit(1)
                                if item.isHot {
                                    Text(ChatStarterPromptEngine.hotBadgeLabel(language: store.languagePreference))
                                        .font(.system(size: 10, weight: .medium))
                                        .foregroundStyle(Color(hex: 0xEA580C))
                                        .padding(.horizontal, 6)
                                        .padding(.vertical, 2)
                                        .background(Capsule().fill(Color(hex: 0xF97316).opacity(colorScheme == .dark ? 0.20 : 0.10)))
                                }
                            }
                            .padding(.vertical, 2)
                            .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                        .opacity(showStarterRows ? 1 : 0)
                        .offset(y: showStarterRows ? 0 : (reduceMotion ? 0 : 12))
                        .blur(radius: (showStarterRows || reduceMotion) ? 0 : 4)
                        .animation(
                            reduceMotion
                                ? .easeInOut(duration: 0.18)
                                : .spring(response: 0.34, dampingFraction: 0.86).delay(Double(idx) * 0.035),
                            value: showStarterRows
                        )
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.horizontal, 34)
                .padding(.bottom, isKeyboardOpen ? 14 : 34)
                .frame(height: showStarterRows ? nil : 0, alignment: .bottom)
                .clipped()
                .allowsHitTesting(showStarterRows)
                .animation(.spring(response: 0.36, dampingFraction: 0.88), value: showStarterRows)
            }

            Spacer().frame(height: bottomClearance)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .animation(.spring(response: 0.36, dampingFraction: 0.88), value: isKeyboardOpen)
        .animation(.easeInOut(duration: 0.30), value: isChatMode)
        .animation(.easeInOut(duration: 0.22), value: hideHero)
    }

    private func inlineAttachmentStrip(accentColor: Color, dark: Bool) -> some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 10) {
                ForEach(store.pendingFormulas) { formula in
                    ComposerFormulaAttachmentChip(
                        formula: formula,
                        accentColor: accentColor,
                        dark: dark,
                        onTapInspect: { inspectedAttachedFormula = formula },
                        onRemove: {
                            withAnimation(.snappy) {
                                store.removePendingFormula(formula.id)
                            }
                        }
                    )
                }

                ForEach(store.pendingAttachments) { att in
                    #if canImport(UIKit)
                    if att.isImage, !att.resolvedLocalPath.isEmpty {
                        // Exact Gemini Fig. 1 sleek pill-rounded inline photo preview with floating circular `✕`
                        ZStack(alignment: .trailing) {
                            DshCachedThumbnail(
                                source: .path(att.resolvedLocalPath),
                                maxPixelSize: 320
                            ) { uiImg in
                                Image(uiImage: uiImg)
                                    .resizable()
                                    .scaledToFill()
                                    .frame(width: 112, height: 46)
                                    .clipShape(Capsule())
                                    .overlay(
                                        Capsule().strokeBorder(Color.white.opacity(dark ? 0.18 : 0.72), lineWidth: 0.8)
                                    )
                            } placeholder: {
                                HStack(spacing: 5) {
                                    Image(systemName: "photo")
                                        .font(.caption)
                                        .foregroundStyle(accentColor)
                                    Text(att.name)
                                        .font(.caption2.weight(.medium))
                                        .lineLimit(1)
                                }
                                .padding(.leading, 12)
                                .padding(.trailing, 34)
                                .frame(minWidth: 112, minHeight: 46, maxHeight: 46)
                                .background(Capsule().fill(Color.primary.opacity(dark ? 0.10 : 0.06)))
                            }
                            Button {
                                withAnimation(.snappy) { store.removePendingAttachment(att.id) }
                            } label: {
                                Image(systemName: "xmark")
                                    .font(.system(size: 11, weight: .bold))
                                    .foregroundStyle(Color(hex: 0x1F2937))
                                    .frame(width: 24, height: 24)
                                    .background(Circle().fill(Color.white.opacity(0.92)))
                                    .shadow(color: .black.opacity(0.14), radius: 4, y: 1)
                            }
                            .buttonStyle(.plain)
                            .padding(.trailing, 8)
                        }
                    } else {
                        HStack(spacing: 6) {
                            Image(systemName: "doc.fill")
                                .font(.caption)
                                .foregroundStyle(accentColor)
                            Text(att.name)
                                .font(.caption.weight(.medium))
                                .lineLimit(1)
                                .frame(maxWidth: 120)
                            Button {
                                withAnimation(.snappy) { store.removePendingAttachment(att.id) }
                            } label: {
                                Image(systemName: "xmark.circle.fill")
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                            }
                            .buttonStyle(.plain)
                        }
                        .padding(.horizontal, 12)
                        .padding(.vertical, 8)
                        .background(Capsule().fill(dark ? Color.white.opacity(0.10) : Color.white.opacity(0.85)))
                    }
                    #endif
                }
            }
        }
    }

    private func startInlineDictation() {
        guard dictationPhase == .idle, !store.isCurrentlyStreaming else { return }
        #if canImport(UIKit)
        UIImpactFeedbackGenerator(style: .light).impactOccurred()
        #endif
        speechSpeaker.stop()
        composerFocused = false
        DshKeyboardDismiss.dismiss()
        voiceRecorder.senseVoiceModelDir = store.resolvedSenseVoiceModelDir
        dictationTargetConversationId = store.activeConversation.id
        withAnimation(.spring(response: 0.34, dampingFraction: 0.84)) {
            dictationPhase = .recording
        }
        voiceRecorder.startRecording(
            locale: store.resolvedSpeechLocale,
            language: store.languagePreference,
            continuousLive: false
        )
    }

    private func finishInlineDictation(autoSend: Bool) {
        guard dictationPhase == .recording else { return }
        let targetConvId = dictationTargetConversationId ?? store.activeConversation.id
        #if canImport(UIKit)
        UIImpactFeedbackGenerator(style: autoSend ? .medium : .light).impactOccurred()
        #endif
        withAnimation(.spring(response: 0.30, dampingFraction: 0.86)) {
            dictationPhase = .transcribing(autoSend: autoSend)
        }
        dictationFinishTask?.cancel()
        dictationFinishTask = Task { @MainActor in
            let spoken = await voiceRecorder.finishDictationAndTranscribe()
            guard !Task.isCancelled else { return }
            let existing = store.composerText(for: targetConvId)
            let merged = DictationTextMerger.merge(existing: existing, spoken: spoken)
            withAnimation(.spring(response: 0.32, dampingFraction: 0.86)) {
                store.setComposerText(merged, for: targetConvId)
                dictationPhase = .idle
                dictationTargetConversationId = nil
            }
            if autoSend && store.activeConversation.id == targetConvId {
                let hasContent = !merged.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                    || !store.pendingAttachments.isEmpty
                    || !store.pendingFormulas.isEmpty
                if hasContent {
                    submitComposer()
                }
            }
        }
    }

    private func composerMicControl(accentColor: Color) -> some View {
        Button {
            startInlineDictation()
        } label: {
            Image(systemName: "mic")
                .font(.system(size: 17.5, weight: .regular))
                .foregroundStyle(.primary.opacity(0.82))
                .frame(width: 36, height: 36)
                .contentShape(Circle())
        }
        .buttonStyle(.plain)
        .disabled(store.isCurrentlyStreaming)
        .accessibilityIdentifier("btn_composer_mic")
        .accessibilityLabel(store.t("语音输入"))
    }

    func composerPill(accentColor: Color, hasMessages: Bool) -> some View {
        let dark = colorScheme == .dark
        let isDesktop = store.isDesktopMode
        let desktopGreen = Color(hex: 0x10B981)
        let activeTint = isDesktop ? desktopGreen : accentColor
        let trimmedText = composerText.trimmingCharacters(in: .whitespacesAndNewlines)
        let hasText = !trimmedText.isEmpty
        let hasAttachments = !store.pendingAttachments.isEmpty || !store.pendingFormulas.isEmpty
        let canSend = hasText || hasAttachments
        let isRecordingInline = dictationPhase == .recording
        let isTranscribingInline: Bool = {
            if case .transcribing = dictationPhase { return true }
            return false
        }()
        let hasComposerMath = dictationPhase == .idle && MathMarkdownParser.containsMath(
            composerText,
            allowUnclosedTrailing: true,
            detectBareLaTeX: true
        )
        // Stay sleek single-row capsule while keyboard opens empty or during inline dictation (matching Gemini);
        // expand into tall card when user attaches media/files, has live math formula preview, opens math bar, or types text while focused.
        let isExpandedCard = hasAttachments || hasComposerMath || showComposerMathQuickBar || (composerFocused && hasText && dictationPhase == .idle)
        let placeholder: String = {
            if isDesktop {
                return store.isCurrentlyStreaming
                    ? store.t("电脑端运行中，发送可实时插话")
                    : store.t("向电脑端发消息，输入 / 执行命令")
            }
            if hasMessages {
                return store.t("接下来做什么？")
            }
            if store.taskMode == .chat {
                return showMentionHintPlaceholder
                    ? store.t("输入 @ 可选择更多工具")
                    : store.t("问问 DSH")
            }
            return store.t("描述任务")
        }()

        // Keep `+` always active so user can attach photos/files via Plus sheet even while recording continues!
        let plusButton = Button {
            #if canImport(UIKit)
            UIImpactFeedbackGenerator(style: .light).impactOccurred()
            #endif
            showPlusSheet = true
        } label: {
            Image(systemName: "plus")
                .font(.system(size: 20, weight: .light))
                .foregroundStyle(.primary.opacity(0.84))
                .frame(width: 34, height: 34)
        }
        .buttonStyle(.plain)
        .accessibilityIdentifier("btn_composer_plus")

        let trailingControls = Group {
            if isRecordingInline {
                HStack(spacing: 8) {
                    // Stop & transcribe into composer (does not auto-send)
                    Button {
                        finishInlineDictation(autoSend: false)
                    } label: {
                        ZStack {
                            Circle()
                                .fill(dark ? Color.white.opacity(0.14) : Color.black.opacity(0.075))
                                .frame(width: 38, height: 38)
                            RoundedRectangle(cornerRadius: 3.5, style: .continuous)
                                .stroke(Color.primary.opacity(0.84), lineWidth: 1.65)
                                .frame(width: 12.5, height: 12.5)
                        }
                    }
                    .buttonStyle(.plain)
                    .accessibilityIdentifier("btn_dictation_stop")
                    .accessibilityLabel(store.t("停止录音并转为文字"))

                    // Stop, transcribe & send immediately
                    Button {
                        finishInlineDictation(autoSend: true)
                    } label: {
                        Image(systemName: "arrow.up")
                            .font(.system(size: 15.5, weight: .semibold))
                            .foregroundStyle(dark ? Color.white : (isDesktop ? Color.white : Color(hex: 0x0F172A)))
                            .frame(width: 38, height: 38)
                            .background(
                                Circle().fill(
                                    dark
                                        ? activeTint
                                        : (isDesktop ? desktopGreen : Color(hex: 0x99AEFA))
                                )
                            )
                    }
                    .buttonStyle(.plain)
                    .accessibilityIdentifier("btn_dictation_send")
                    .accessibilityLabel(store.t("停止录音并立即发送"))
                }
                .transition(.scale(scale: 0.90).combined(with: .opacity))
            } else if isTranscribingInline {
                DshDictationSpinner(dark: dark, accent: activeTint)
                    .transition(.scale(scale: 0.88).combined(with: .opacity))
            } else {
                HStack(spacing: 8) {
                    composerMicControl(accentColor: accentColor)

                    if store.isCurrentlyStreaming {
                        if canSend {
                            Button(action: submitComposer) {
                                Image(systemName: isDesktop ? "paperplane.fill" : "text.append")
                                    .font(.system(size: 14, weight: .bold))
                                    .foregroundStyle(.white)
                                    .frame(width: 36, height: 36)
                                    .background(Circle().fill(activeTint))
                            }
                            .buttonStyle(.plain)
                            .accessibilityLabel(isDesktop ? store.t("插话") : store.t("排队"))
                        }
                        Button { store.stopStreaming() } label: {
                            Image(systemName: "stop.fill")
                                .font(.system(size: 13, weight: .bold))
                                .foregroundStyle(.white)
                                .frame(width: 36, height: 36)
                                .background(Circle().fill(Color.red.opacity(0.88)))
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel(store.t("停止"))
                    } else if canSend {
                        Button(action: submitComposer) {
                            Image(systemName: store.activeEditingMessage != nil ? "checkmark" : "arrow.up")
                                .font(.system(size: 15.5, weight: .semibold))
                                .foregroundStyle(dark ? Color.white : (isDesktop ? Color.white : Color(hex: 0x0F172A)))
                                .frame(width: 38, height: 38)
                                .background(
                                    Circle().fill(
                                        dark
                                            ? activeTint
                                            : (isDesktop ? desktopGreen : Color(hex: 0x99AEFA))
                                    )
                                )
                        }
                        .buttonStyle(.plain)
                        .accessibilityIdentifier("btn_composer_send")
                    } else if !isDesktop && store.taskMode == .chat {
                        Button {
                            #if canImport(UIKit)
                            UIImpactFeedbackGenerator(style: .light).impactOccurred()
                            #endif
                            speechSpeaker.stop()
                            showLiveVoice = true
                        } label: {
                            DshLiveVoiceIcon()
                                .foregroundStyle(.primary.opacity(0.84))
                                .frame(width: 36, height: 36)
                                .contentShape(Circle())
                        }
                        .buttonStyle(.plain)
                        .accessibilityIdentifier("btn_live_voice")
                        .accessibilityLabel(store.t("实时会话"))
                    }
                }
                .transition(.opacity)
            }
        }

        // Keep ONE single TextField in a stable structural view tree across BOTH collapsed capsule
        // and expanded card states! Swapping `if isExpandedCard { TextField } else { TextField }`
        // destroys the active UITextView on focus -> resigns first responder -> flips isExpandedCard
        // back to false -> recreates UITextView in an infinite 100%-CPU / 2.6GB-RAM layout freeze!
        return VStack(alignment: .leading, spacing: isExpandedCard ? 10 : 0) {
            if hasAttachments {
                inlineAttachmentStrip(accentColor: accentColor, dark: dark)
            }

            if hasComposerMath {
                ComposerMathPreviewStrip(
                    text: composerText,
                    accentColor: activeTint,
                    dark: dark,
                    isCollapsed: $isComposerMathPreviewCollapsed,
                    onConfirmAsAttachment: {
                        withAnimation(.snappy(duration: 0.24)) {
                            _ = store.confirmComposerFormula()
                            isComposerMathPreviewCollapsed = false
                        }
                        composerFocused = true
                    }
                )
            }

            if showComposerMathQuickBar && dictationPhase == .idle {
                ComposerMathQuickBar(accentColor: activeTint, dark: dark) { snippet in
                    let convId = store.activeConversation.id
                    let current = store.composerText(for: convId)
                    let nextText = current.isEmpty ? snippet : (current + snippet)
                    store.setComposerText(nextText, for: convId)
                    isComposerMathPreviewCollapsed = false
                    composerFocused = true
                }
            }

            HStack(spacing: isExpandedCard ? 8 : 11) {
                if !isExpandedCard {
                    plusButton
                }

                ZStack(alignment: .leading) {
                    if isRecordingInline {
                        DshInlineDictationWaveform(
                            recorder: voiceRecorder,
                            isDark: dark
                        )
                        .frame(maxWidth: .infinity, minHeight: 34, maxHeight: 34, alignment: .center)
                        .transition(.opacity)
                    }

                    Group {
                        if composerText.isEmpty {
                            Text(placeholder)
                                .font(.system(size: 17, weight: .regular))
                                .foregroundStyle(dark ? Color.white.opacity(0.42) : Color(hex: 0x5F6368).opacity(0.84))
                                .lineLimit(1)
                                .id(placeholder)
                                .transition(.opacity)
                                .allowsHitTesting(false)
                                .padding(.horizontal, isExpandedCard ? 4 : 0)
                                .padding(.top, isExpandedCard ? (hasAttachments ? 2 : 4) : 0)
                        }
                        TextField("", text: composerTextBinding, axis: .vertical)
                            .lineLimit(1...6)
                            .font(.system(size: 17, weight: .regular))
                            .autocorrectionDisabled(hasComposerMath)
                            #if canImport(UIKit)
                            .textInputAutocapitalization(hasComposerMath ? .never : .sentences)
                            #endif
                            .focused($composerFocused)
                            .onSubmit { submitComposer() }
                            .padding(.horizontal, isExpandedCard ? 4 : 0)
                            .padding(.top, isExpandedCard ? (hasAttachments ? 2 : 4) : 0)
                    }
                    .opacity(isRecordingInline ? 0 : 1)
                    .allowsHitTesting(!isRecordingInline && !isTranscribingInline)
                }
                .animation(.easeInOut(duration: 0.22), value: placeholder)
                .animation(.easeInOut(duration: 0.20), value: isRecordingInline)

                if !isExpandedCard {
                    trailingControls
                }
            }

            if isExpandedCard {
                HStack(spacing: 8) {
                    plusButton
                    if dictationPhase == .idle {
                        Button {
                            #if canImport(UIKit)
                            UIImpactFeedbackGenerator(style: .light).impactOccurred()
                            #endif
                            withAnimation(.snappy(duration: 0.22)) {
                                showComposerMathQuickBar.toggle()
                                if showComposerMathQuickBar {
                                    isComposerMathPreviewCollapsed = false
                                }
                            }
                        } label: {
                            Image(systemName: "function")
                                .font(.system(size: 15, weight: .medium))
                                .foregroundStyle(showComposerMathQuickBar || hasComposerMath ? activeTint : .primary.opacity(0.72))
                                .frame(width: 32, height: 32)
                                .background(
                                    Circle()
                                        .fill((showComposerMathQuickBar || hasComposerMath) ? activeTint.opacity(dark ? 0.20 : 0.12) : Color.clear)
                                )
                        }
                        .buttonStyle(.plain)
                        .accessibilityIdentifier("btn_composer_math_bar")
                        .accessibilityLabel(store.t("数学公式键盘"))
                    }
                    Spacer()
                    trailingControls
                }
            }
        }
        .animation(.spring(response: 0.30, dampingFraction: 0.86), value: dictationPhase)
        .padding(.horizontal, isExpandedCard ? 14 : 15)
        .padding(.vertical, isExpandedCard ? 12 : 11)
        .background {
            if isExpandedCard {
                RoundedRectangle(cornerRadius: 28, style: .continuous)
                    .fill(
                        dark
                            ? AnyShapeStyle(.ultraThinMaterial)
                            : AnyShapeStyle(
                                LinearGradient(
                                    colors: [Color(hex: 0xECF8FF).opacity(0.92), Color(hex: 0xE2F3FE).opacity(0.90)],
                                    startPoint: .topLeading,
                                    endPoint: .bottomTrailing
                                )
                            )
                    )
                    .overlay(
                        RoundedRectangle(cornerRadius: 28, style: .continuous)
                            .strokeBorder(dark ? Color.white.opacity(0.16) : Color.white.opacity(0.92), lineWidth: 1.0)
                    )
                    .shadow(color: (dark ? Color.black : Color(hex: 0x3B82F6)).opacity(dark ? 0.35 : 0.10), radius: 16, y: 4)
            } else {
                Capsule()
                    .fill(Color.clear)
                    .dshGlassCapsule(
                        spec: DswGlassTokens.floating,
                        theme: store.visualTheme,
                        intensity: store.glassIntensity,
                        pluginOverride: store.activeGlassPreset,
                        tint: dark ? (isDesktop ? desktopGreen : (store.taskMode == .chat ? Color(hex: 0x3B82F6) : Color(hex: 0x6366F1))) : nil,
                        interactive: false
                    )
            }
        }
        .animation(.snappy(duration: 0.24), value: isExpandedCard)
    }

    private func submitComposer() {
        let text = store.activeComposerText.trimmingCharacters(in: .whitespacesAndNewlines)
        let attachments = store.pendingAttachments
        let formulas = store.pendingFormulas
        guard !text.isEmpty || !attachments.isEmpty || !formulas.isEmpty else { return }
        let editing = store.activeEditingMessage
        let accepted: Bool
        if let editing {
            accepted = store.editAndResend(messageId: editing.id, newText: text, newAttachments: attachments, newFormulas: formulas)
        } else {
            accepted = store.enqueueOrSend(text)
        }
        guard accepted else { return }
        composerFocused = false
        DshKeyboardDismiss.dismiss()
        isAutoFollowEnabled = true
    }

    func messageQueueStrip(accentColor: Color, isRemote: Bool) -> some View {
        let dark = colorScheme == .dark
        let inkColor: Color = dark ? Color.white.opacity(0.92) : Color(hex: 0x1F2937)
        return VStack(alignment: .leading, spacing: 6) {
            ForEach(Array(store.messageQueue.enumerated()), id: \.element.id) { idx, item in
                HStack(spacing: 8) {
                    Text("#\(idx + 1)")
                        .font(.caption2.monospacedDigit().weight(.bold))
                        .foregroundStyle(accentColor)
                    if MathMarkdownParser.containsMath(item.text, detectBareLaTeX: true) {
                        MathRichTextView(
                            text: item.text,
                            font: .caption,
                            basePointSize: 12.5,
                            lineSpacing: 2,
                            inkColor: inkColor,
                            interpretMarkdown: false,
                            detectBareLaTeX: true,
                            allowSelection: false,
                            compactDisplayMath: true
                        )
                        .lineLimit(2)
                    } else {
                        Text(item.text)
                            .font(.caption)
                            .lineLimit(1)
                    }
                    if !item.attachedFormulas.isEmpty {
                        Label("\(item.attachedFormulas.count)", systemImage: "function")
                            .font(.caption2)
                            .foregroundStyle(accentColor)
                    }
                    if !item.attachments.isEmpty {
                        Label("\(item.attachments.count)", systemImage: "paperclip")
                            .font(.caption2)
                            .foregroundStyle(.secondary)
                    }
                    Spacer()
                    if isRemote {
                        Button(store.t("插话")) {
                            if store.sendDesktopMessage(item.text, steer: true, queued: item) {
                                store.removeQueuedPrompt(item.id)
                            }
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
}
