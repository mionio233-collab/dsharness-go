import DSHarnessCore
import SwiftUI
import UniformTypeIdentifiers
#if canImport(UIKit)
import UIKit
#endif

struct MainShellView: View {
    @Environment(AppStore.self) private var store
    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    @State private var showLeftDrawer = false
    @State private var keepDrawerMounted = false
    @State private var drawerDragOffset: CGFloat? = nil
    @State private var drawerDragMode: DrawerDragMode = .none
    @State private var drawerUnmountTask: Task<Void, Never>?
    @State private var showRightInspector = false

    private enum DrawerDragMode {
        case none
        case opening
        case closing
    }
    @State private var inspectorTab = 0 // 0=快捷, 1=终端, 2=时间线, 3=插件
    @State private var terminalInput = ""
    @State private var historyCursor: Int = -1
    @State private var activeDestination: ShellDestination?
    @State private var showDesktopConnect = false
    @State private var showDeepSeekImporter = false
    @State private var showSearchField = false
    @State private var searchQuery = ""
    @State private var sortByTitle = false
    @State private var showArchived = false
    @State private var selectedFolderFilterId: String?
    @State private var expandedRemoteWorkspaceIds: Set<String> = []
    @State private var showAllRemoteWorkspaceIds: Set<String> = []
    @State private var expandedPhoneFolderIds: Set<String> = []
    @State private var showNewFolderAlert = false
    @State private var newFolderName = ""
    @State private var renamingConv: ChatConversation?
    @State private var renameText = ""
    @State private var renamingFolder: WorkspaceFolder?
    @State private var renameFolderText = ""
    @State private var pendingDeleteConv: ChatConversation?
    @State private var renamingRemoteSession: RemoteSessionSummary?
    @State private var renameRemoteSessionText = ""
    @State private var renamingRemoteWorkspace: RemoteChatWorkspace?
    @State private var renameRemoteWorkspaceText = ""
    @State private var pendingArchiveRemoteSession: RemoteSessionSummary?
    @State private var pendingDeleteRemoteWorkspace: RemoteChatWorkspace?

    enum ShellDestination: Identifiable {
        case settings
        case files
        case plugins
        case automation
        case theme
        case account
        case multimodal
        case desktopFeatures

        var id: Int {
            switch self {
            case .settings: return 0
            case .files: return 1
            case .plugins: return 2
            case .automation: return 3
            case .theme: return 4
            case .account: return 5
            case .multimodal: return 6
            case .desktopFeatures: return 7
            }
        }
    }

    private var shouldBlurMainCanvas: Bool {
        showRightInspector || store.isModalOverlayActive
    }

    private func drawerProgress(screenWidth: CGFloat) -> CGFloat {
        let w = max(1, screenWidth)
        if let drag = drawerDragOffset {
            switch drawerDragMode {
            case .opening:
                return min(1, max(0, drag / w))
            case .closing:
                return min(1, max(0, 1 + drag / w))
            case .none:
                break
            }
        }
        return showLeftDrawer ? 1 : 0
    }

    var body: some View {
        GeometryReader { geo in
            let screenW = max(1, geo.size.width)
            let progress = drawerProgress(screenWidth: screenW)
            let isScrubbing = drawerDragOffset != nil
            let drawerActive = keepDrawerMounted || showLeftDrawer || progress > 0.001
            let cardCornerRadius: CGFloat = reduceMotion ? 0 : (progress > 0.002 ? min(44, progress * 180) : 0)
            let mainOffsetX: CGFloat = reduceMotion ? 0 : (screenW * progress)
            let drawerParallaxX: CGFloat = reduceMotion ? 0 : (-26 * (1 - progress))
            let drawerDimOpacity: Double = reduceMotion ? 0 : (0.16 * Double(1 - progress))
            let drawerSpring: Animation = .spring(response: 0.38, dampingFraction: 0.88)

            ZStack {
                // Underlay Layer: Full-Screen Drawer sitting behind the rounded Main Chat Card (Gemini 00:01.6 / 00:04.5)
                if drawerActive {
                    leftDrawerContent
                        .frame(maxWidth: .infinity, maxHeight: .infinity)
                        .offset(x: drawerParallaxX)
                        .overlay(
                            Color.black.opacity(drawerDimOpacity)
                                .ignoresSafeArea()
                                .allowsHitTesting(false)
                        )
                        .animation(isScrubbing ? nil : drawerSpring, value: progress)
                        .allowsHitTesting(showLeftDrawer && !isScrubbing)
                        .zIndex(0)
                }

                // Foreground Layer: Main Chat Canvas sliding as a full-bleed 44pt rounded iOS card with ambient drop shadow
                ZStack {
                    ChatView(
                        showDrawer: $showLeftDrawer,
                        showInspector: $showRightInspector,
                        onOpenAccount: { activeDestination = .account },
                        onOpenDesktopConnect: { showDesktopConnect = true },
                        onOpenAutomation: { activeDestination = .automation },
                        onOpenPlugins: { activeDestination = .plugins }
                    )
                    .blur(radius: shouldBlurMainCanvas ? 12 : 0)
                    .scaleEffect(shouldBlurMainCanvas ? 0.985 : 1.0)
                    .animation(.easeOut(duration: 0.22), value: shouldBlurMainCanvas)

                    // Full-frame draggable & edge-snapping companion pet overlay (respects slimMode & pluginSafeMode)
                    PetOverlayView()
                        .allowsHitTesting(!showLeftDrawer && !showRightInspector)
                }
                .background((colorScheme == .dark ? Color.black : Color.white).ignoresSafeArea())
                .modifier(DshConditionalDrawerCardChrome(cornerRadius: cardCornerRadius, isDark: colorScheme == .dark))
                .offset(x: mainOffsetX)
                .opacity(reduceMotion && showLeftDrawer ? 0 : 1)
                .allowsHitTesting(!showLeftDrawer && !isScrubbing)
                .animation(isScrubbing ? nil : drawerSpring, value: progress)
                .zIndex(10)

                if showRightInspector {
                    Color.black.opacity(0.24)
                        .ignoresSafeArea()
                        .onTapGesture {
                            withAnimation(.spring(response: 0.3, dampingFraction: 0.86)) {
                                showRightInspector = false
                            }
                        }
                        .transition(.opacity)
                        .zIndex(18)
                }

                if showRightInspector {
                    HStack(spacing: 0) {
                        Spacer()
                        rightInspectorContent
                            .frame(width: 316)
                            .padding(.vertical, 10)
                            .padding(.trailing, 10)
                    }
                    .transition(.move(edge: .trailing))
                    .zIndex(21)
                }

                if let toast = store.bannerToast {
                    VStack {
                        Text(toast)
                            .font(.caption.weight(.semibold))
                            .padding(.horizontal, 16)
                            .padding(.vertical, 10)
                            .dshGlassCapsule(spec: DswGlassTokens.floating, theme: store.visualTheme, intensity: store.glassIntensity)
                            .padding(.top, 58)
                        Spacer()
                    }
                    .transition(.move(edge: .top).combined(with: .opacity))
                    .zIndex(30)
                }
            }
            .simultaneousGesture(
                DragGesture(minimumDistance: 16, coordinateSpace: .local)
                    .onChanged { value in
                        guard !showRightInspector, !store.isModalOverlayActive, activeDestination == nil else { return }
                        let dx = value.translation.width
                        let dy = value.translation.height

                        if drawerDragMode == .none {
                            guard abs(dx) > abs(dy) * 1.25 else { return }
                            if !showLeftDrawer && value.startLocation.x <= 36 && dx > 10 {
                                drawerDragMode = .opening
                                drawerUnmountTask?.cancel()
                                keepDrawerMounted = true
                                DshKeyboardDismiss.dismiss()
                                #if canImport(UIKit)
                                UIImpactFeedbackGenerator(style: .light).impactOccurred()
                                #endif
                            } else if showLeftDrawer && dx < -10 {
                                drawerDragMode = .closing
                                drawerUnmountTask?.cancel()
                                keepDrawerMounted = true
                            } else {
                                return
                            }
                        }

                        if drawerDragMode == .opening {
                            drawerDragOffset = max(0, dx)
                        } else if drawerDragMode == .closing {
                            drawerDragOffset = min(0, dx)
                        }
                    }
                    .onEnded { value in
                        let dx = value.translation.width
                        let dy = value.translation.height
                        let predictedDx = value.predictedEndTranslation.width

                        if drawerDragMode != .none {
                            let mode = drawerDragMode
                            let projectedProgress: CGFloat = mode == .opening
                                ? min(1, max(0, predictedDx / screenW))
                                : min(1, max(0, 1 + predictedDx / screenW))
                            let shouldOpen = mode == .opening ? (projectedProgress > 0.28) : (projectedProgress > 0.68)
                            #if canImport(UIKit)
                            if shouldOpen != showLeftDrawer {
                                UIImpactFeedbackGenerator(style: .light).impactOccurred()
                            }
                            #endif
                            withAnimation(drawerSpring) {
                                drawerDragMode = .none
                                drawerDragOffset = nil
                                showLeftDrawer = shouldOpen
                            }
                            if !shouldOpen {
                                scheduleDrawerUnmount()
                            }
                            return
                        }

                        // Right-edge Inspector swipe (unchanged)
                        guard abs(dx) > 56, abs(dx) > abs(dy) * 1.4 else { return }
                        if showRightInspector && dx > 56 {
                            withAnimation(.spring(response: 0.3, dampingFraction: 0.86)) {
                                showRightInspector = false
                            }
                            return
                        }
                        guard !showLeftDrawer, !showRightInspector, !store.isModalOverlayActive, activeDestination == nil else { return }
                        if value.startLocation.x >= screenW - 34 && dx < -56 {
                            #if canImport(UIKit)
                            UIImpactFeedbackGenerator(style: .light).impactOccurred()
                            #endif
                            withAnimation(.spring(response: 0.32, dampingFraction: 0.85)) {
                                showRightInspector = true
                            }
                        }
                    }
            )
        }
        .sheet(item: $activeDestination) { dest in
            NavigationStack {
                Group {
                    switch dest {
                    case .settings: SettingsView()
                    case .files: WorkspaceFilesView()
                    case .plugins: PluginHubView()
                    case .automation: AutomationTasksView()
                    case .theme: ThemeSettingsView()
                    case .account: AccountView()
                    case .multimodal: MultimodalSettingsView()
                    case .desktopFeatures: DesktopFeaturesView()
                    }
                }
                .environment(store)
                .toolbar {
                    ToolbarItem(placement: .topBarLeading) {
                        Button(store.t("关闭")) { activeDestination = nil }
                    }
                }
            }
        }
        .sheet(isPresented: $showDesktopConnect) {
            DesktopConnectSheet().environment(store)
        }
        .sheet(item: Binding(get: { store.activeDeliveredFile }, set: { store.activeDeliveredFile = $0 })) { file in
            DeliveredFileViewer(file: file).environment(store)
        }
        .sheet(item: Binding(get: { store.activeBrowserURL }, set: { store.activeBrowserURL = $0 })) { url in
            InAppBrowserView(initialURL: url).environment(store)
        }
        .sheet(item: Binding(get: { store.activeShareConversation }, set: { store.activeShareConversation = $0 })) { conv in
            ShareCardSheet(conversation: conv).environment(store)
        }
        .sheet(item: Binding(get: { store.activeReplayConversation }, set: { store.activeReplayConversation = $0 })) { conv in
            ConversationReplaySheet(conversation: conv).environment(store)
        }
        .sheet(isPresented: Binding(get: { store.showUpdateSheet && store.latestRelease != nil }, set: { store.showUpdateSheet = $0 })) {
            if let rel = store.latestRelease {
                AppUpdateGlassSheet(release: rel).environment(store)
            }
        }
        .background(phoneAlertsHost)
        .background(desktopAlertsHost)
        .onReceive(NotificationCenter.default.publisher(for: .dshOpenDeepLinkNotification)) { note in
            guard let route = note.object as? DshDeepLinkRoute else { return }
            showLeftDrawer = false
            showRightInspector = false
            switch route {
            case let .chat(prompt):
                activeDestination = nil
                showDesktopConnect = false
                if let prompt, !prompt.isEmpty {
                    store.setComposerText(prompt)
                }
            case .newChat:
                activeDestination = nil
                showDesktopConnect = false
                store.createNewConversation()
            case .theme:
                showDesktopConnect = false
                activeDestination = .theme
            case .plugins:
                showDesktopConnect = false
                activeDestination = .plugins
            case .files:
                showDesktopConnect = false
                activeDestination = .files
            case .automation:
                showDesktopConnect = false
                activeDestination = .automation
            case .settings:
                showDesktopConnect = false
                activeDestination = .settings
            case .desktopConnect:
                activeDestination = nil
                showDesktopConnect = true
            }
        }
        .background(drawerSyncObserversHost)
        #if canImport(UIKit)
        .background(
            DshKeyboardDismissWindowInstaller()
                .frame(width: 0, height: 0)
                .allowsHitTesting(false)
        )
        #endif
    }

    private func scheduleDrawerUnmount() {
        drawerUnmountTask?.cancel()
        drawerUnmountTask = Task { @MainActor in
            try? await Task.sleep(for: .milliseconds(440))
            guard !Task.isCancelled else { return }
            if !showLeftDrawer && drawerDragOffset == nil {
                keepDrawerMounted = false
            }
        }
    }

    private var drawerSyncObserversHost: some View {
        Color.clear
            .onChange(of: showLeftDrawer) { _, opened in
                if opened {
                    drawerUnmountTask?.cancel()
                    keepDrawerMounted = true
                    DshKeyboardDismiss.dismiss()
                } else {
                    scheduleDrawerUnmount()
                }
                if opened && store.isDesktopMode {
                    syncDefaultExpandedDesktopWorkspace()
                    Task {
                        await store.refreshRemoteSessions()
                        syncDefaultExpandedDesktopWorkspace()
                    }
                }
            }
            .onChange(of: store.activeRemoteSessionId) { _, _ in
                syncDefaultExpandedDesktopWorkspace()
            }
            .onChange(of: store.remoteWorkspaces.count) { _, _ in
                syncDefaultExpandedDesktopWorkspace()
            }
            .fileImporter(isPresented: $showDeepSeekImporter, allowedContentTypes: [.json]) { result in
                if case let .success(url) = result, url.startAccessingSecurityScopedResource() {
                    defer { url.stopAccessingSecurityScopedResource() }
                    if let data = try? Data(contentsOf: url) {
                        store.importDeepSeekExport(data: data)
                    }
                }
            }
    }

    private var phoneAlertsHost: some View {
        Color.clear
            .alert(store.t("新建工作区文件夹"), isPresented: $showNewFolderAlert) {
                TextField(store.t("文件夹名称"), text: $newFolderName)
                Button(store.t("创建")) {
                    store.createFolder(name: newFolderName)
                    newFolderName = ""
                }
                Button(store.t("取消"), role: .cancel) { newFolderName = "" }
            }
            .alert(store.t("重命名会话"), isPresented: Binding(get: { renamingConv != nil }, set: { if !$0 { renamingConv = nil } })) {
                TextField(store.t("新标题"), text: $renameText)
                Button(store.t("保存")) {
                    if let c = renamingConv { store.renameConversation(c.id, title: renameText) }
                    renamingConv = nil
                }
                Button(store.t("取消"), role: .cancel) { renamingConv = nil }
            }
            .alert(store.t("重命名工作区"), isPresented: Binding(get: { renamingFolder != nil }, set: { if !$0 { renamingFolder = nil } })) {
                TextField(store.t("工作区名称"), text: $renameFolderText)
                Button(store.t("保存")) {
                    if let f = renamingFolder { store.renameFolder(f.id, name: renameFolderText) }
                    renamingFolder = nil
                }
                Button(store.t("取消"), role: .cancel) { renamingFolder = nil }
            }
            .alert(store.t("删除会话"), isPresented: Binding(get: { pendingDeleteConv != nil }, set: { if !$0 { pendingDeleteConv = nil } })) {
                Button(store.t("取消"), role: .cancel) { pendingDeleteConv = nil }
                Button(store.t("删除"), role: .destructive) {
                    if let c = pendingDeleteConv { store.deleteConversation(c.id) }
                    pendingDeleteConv = nil
                }
            } message: {
                if let c = pendingDeleteConv { Text(String(format: store.t("确定要删除「%@」吗？此操作无法撤销。"), "\(store.displayTitle(for: c))")) }
            }
    }

    private var desktopAlertsHost: some View {
        Color.clear
            .alert(store.t("重命名桌面会话"), isPresented: Binding(get: { renamingRemoteSession != nil }, set: { if !$0 { renamingRemoteSession = nil } })) {
                TextField(store.t("新标题"), text: $renameRemoteSessionText)
                Button(store.t("保存")) {
                    if let s = renamingRemoteSession { store.renameRemoteSession(s.id, title: renameRemoteSessionText) }
                    renamingRemoteSession = nil
                }
                Button(store.t("取消"), role: .cancel) { renamingRemoteSession = nil }
            }
            .alert(store.t("重命名电脑工作区"), isPresented: Binding(get: { renamingRemoteWorkspace != nil }, set: { if !$0 { renamingRemoteWorkspace = nil } })) {
                TextField(store.t("工作区名称"), text: $renameRemoteWorkspaceText)
                Button(store.t("保存")) {
                    if let w = renamingRemoteWorkspace { store.renameRemoteWorkspace(w.id, title: renameRemoteWorkspaceText) }
                    renamingRemoteWorkspace = nil
                }
                Button(store.t("取消"), role: .cancel) { renamingRemoteWorkspace = nil }
            }
            .alert(store.t("归档桌面会话"), isPresented: Binding(get: { pendingArchiveRemoteSession != nil }, set: { if !$0 { pendingArchiveRemoteSession = nil } })) {
                Button(store.t("取消"), role: .cancel) { pendingArchiveRemoteSession = nil }
                Button(store.t("归档"), role: .destructive) {
                    if let s = pendingArchiveRemoteSession { store.archiveRemoteSession(s.id) }
                    pendingArchiveRemoteSession = nil
                }
            } message: {
                if let s = pendingArchiveRemoteSession { Text(String(format: store.t("确定要归档电脑端会话「%@」吗？"), "\(s.title)")) }
            }
            .alert(store.t("移除电脑工作区"), isPresented: Binding(get: { pendingDeleteRemoteWorkspace != nil }, set: { if !$0 { pendingDeleteRemoteWorkspace = nil } })) {
                Button(store.t("取消"), role: .cancel) { pendingDeleteRemoteWorkspace = nil }
                Button(store.t("删除"), role: .destructive) {
                    if let w = pendingDeleteRemoteWorkspace { store.deleteRemoteWorkspace(w.id) }
                    pendingDeleteRemoteWorkspace = nil
                }
            } message: {
                if let w = pendingDeleteRemoteWorkspace { Text(String(format: store.t("仅从工作区列表移除「%@」，不会删除电脑磁盘文件。"), "\(w.title)")) }
            }
    }

    // MARK: - Full-Screen Minimalist Left Drawer (Fig. 6: Pure OLED Dark / Light + Merged 🔍|✕ Capsule + Floating Bottom Bar)

    private var leftDrawerContent: some View {
        let dark = colorScheme == .dark
        let accentColor = Color(dsh: store.resolvedAccent(dark: dark).seedColor(dark: dark))
        let surfaceBg = dark ? Color.black : Color.white
        let baseConvs = store.historyConversations.filter { conv in
            (showArchived ? true : !conv.isArchived) &&
            (selectedFolderFilterId == nil || conv.folderId == selectedFolderFilterId) &&
            (searchQuery.isEmpty || store.displayTitle(for: conv).localizedCaseInsensitiveContains(searchQuery))
        }
        let filtered = baseConvs.sorted { a, b in
            if a.isPinned != b.isPinned { return a.isPinned }
            return sortByTitle
                ? store.displayTitle(for: a).localizedCaseInsensitiveCompare(store.displayTitle(for: b)) == .orderedAscending
                : a.updatedAt > b.updatedAt
        }
        let sortedFolders = store.folders.sorted { a, b in
            if a.isPinned != b.isPinned { return a.isPinned }
            return a.createdAt < b.createdAt
        }
        let activeFolderName = sortedFolders.first(where: { $0.id == selectedFolderFilterId })?.name

        return ZStack(alignment: .bottom) {
            surfaceBg.ignoresSafeArea()

            VStack(spacing: 0) {
                // Top Bar: Brand Logo + Bold DSHarness [GO] left + Merged 2-Button Liquid Glass Capsule (🔍 | ✕) right
                HStack(alignment: .center) {
                    HStack(spacing: 8) {
                        Image("BrandLogo")
                            .resizable()
                            .scaledToFit()
                            .foregroundStyle(.primary)
                            .frame(width: 24, height: 24)
                        Text("DSHarness")
                            .font(.system(size: 22, weight: .semibold))
                            .foregroundStyle(.primary)
                        Text("GO")
                            .font(.system(size: 12, weight: .semibold, design: .monospaced))
                            .tracking(0.5)
                            .foregroundStyle(dark ? Color(hex: 0x0B1120) : .white)
                            .padding(.horizontal, 7.5)
                            .padding(.vertical, 3.5)
                            .background(
                                RoundedRectangle(cornerRadius: 7, style: .continuous)
                                    .fill(dark ? Color.white : Color(hex: 0x111827))
                            )
                    }

                    Spacer()

                    HStack(spacing: 0) {
                        Button {
                            withAnimation(.snappy(duration: 0.22)) {
                                showSearchField.toggle()
                                if !showSearchField { searchQuery = "" }
                            }
                        } label: {
                            Image(systemName: "magnifyingglass")
                                .font(.system(size: 16.5, weight: .regular))
                                .foregroundStyle(showSearchField ? accentColor : .primary)
                                .frame(width: 46, height: 42)
                                .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel(store.t("搜索会话..."))

                        Button {
                            withAnimation(.spring(response: 0.3, dampingFraction: 0.86)) {
                                showLeftDrawer = false
                            }
                        } label: {
                            Image(systemName: "xmark")
                                .font(.system(size: 15.5, weight: .regular))
                                .foregroundStyle(.primary)
                                .frame(width: 46, height: 42)
                                .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                        .accessibilityIdentifier("btn_close_drawer")
                    }
                    .dshGlassCapsule(spec: DswGlassTokens.floating, theme: store.visualTheme, intensity: store.glassIntensity)
                }
                .padding(.horizontal, 20)
                .padding(.top, 10)
                .padding(.bottom, 10)

                // Clean Desktop status strip (no toggle pill; automatically enters Desktop UI when connected)
                if store.isDesktopMode {
                    desktopStatusStrip(dark: dark)
                        .padding(.horizontal, 20)
                        .padding(.bottom, 10)
                }

                if showSearchField {
                    HStack(spacing: 8) {
                        Image(systemName: "magnifyingglass")
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                        TextField(store.t("搜索会话..."), text: $searchQuery)
                            .font(.subheadline)
                            .textInputAutocapitalization(.never)
                        if !searchQuery.isEmpty {
                            Button { searchQuery = "" } label: {
                                Image(systemName: "xmark.circle.fill")
                                    .font(.subheadline)
                                    .foregroundStyle(.tertiary)
                            }
                            .buttonStyle(.plain)
                        }
                    }
                    .padding(.horizontal, 14)
                    .padding(.vertical, 10)
                    .background(
                        RoundedRectangle(cornerRadius: 14, style: .continuous)
                            .fill(Color.primary.opacity(dark ? 0.08 : 0.05))
                    )
                    .padding(.horizontal, 20)
                    .padding(.bottom, 10)
                    .transition(.opacity.combined(with: .move(edge: .top)))
                }

                // Scrollable Minimalist Navigation + Workspaces + All Conversations (STRICTLY separated by Phone vs Desktop!)
                ScrollView(showsIndicators: false) {
                    VStack(alignment: .leading, spacing: 0) {
                        if store.isDesktopMode {
                            desktopDrawerBody(accentColor: accentColor, dark: dark)
                        } else {
                            phoneDrawerBody(
                                filtered: filtered,
                                sortedFolders: sortedFolders,
                                activeFolderName: activeFolderName,
                                accentColor: accentColor,
                                dark: dark
                            )
                        }
                    }
                    .padding(.horizontal, 20)
                    .padding(.bottom, 108)
                }
            }

            // Bottom Soft Fade Scrim + Floating Thumb Bar (Left ⚙️ Glass Circle + Right Primary Capsule)
            VStack(spacing: 0) {
                LinearGradient(
                    colors: [surfaceBg.opacity(0), surfaceBg.opacity(0.86), surfaceBg],
                    startPoint: .top,
                    endPoint: .bottom
                )
                .frame(height: 36)
                .allowsHitTesting(false)

                HStack(alignment: .center) {
                    DshGlassCircleButton(systemImage: "gearshape", theme: store.visualTheme, size: 48) {
                        showLeftDrawer = false
                        activeDestination = .settings
                    }
                    .accessibilityIdentifier("btn_settings")

                    Spacer()

                    Button {
                        if store.isDesktopMode {
                            store.startNewDesktopSession(workspaceId: store.selectedRemoteWorkspaceId)
                        } else {
                            store.createNewConversation(folderId: selectedFolderFilterId, taskMode: .chat)
                        }
                        withAnimation(.spring(response: 0.3, dampingFraction: 0.86)) {
                            showLeftDrawer = false
                        }
                    } label: {
                        HStack(spacing: 8) {
                            Image(systemName: store.isDesktopMode ? "desktopcomputer" : "square.and.pencil")
                                .font(.system(size: 16, weight: .semibold))
                            Text(store.isDesktopMode ? store.t("新桌面会话") : store.t("聊天"))
                                .font(.system(size: 16.5, weight: .semibold))
                        }
                        .foregroundStyle(.white)
                        .padding(.horizontal, 22)
                        .frame(height: 48)
                        .background(
                            Capsule()
                                .fill(
                                    LinearGradient(
                                        colors: store.isDesktopMode
                                            ? [Color(hex: 0x10B981), Color(hex: 0x059669)]
                                            : [Color(hex: 0x398DFF), Color(hex: 0x2472F5)],
                                        startPoint: .top,
                                        endPoint: .bottom
                                    )
                                )
                        )
                        .overlay(
                            Capsule()
                                .strokeBorder(
                                    LinearGradient(
                                        colors: [Color.white.opacity(0.45), Color.white.opacity(0.08)],
                                        startPoint: .top,
                                        endPoint: .bottom
                                    ),
                                    lineWidth: 0.7
                                )
                        )
                        .shadow(color: (store.isDesktopMode ? Color(hex: 0x059669) : Color(hex: 0x2472F5)).opacity(dark ? 0.42 : 0.28), radius: 14, y: 6)
                    }
                    .buttonStyle(.plain)
                    .accessibilityIdentifier("btn_new_chat")
                }
                .padding(.horizontal, 20)
                .padding(.bottom, 12)
                .background(surfaceBg.ignoresSafeArea(edges: .bottom))
            }
        }
    }

    private func desktopStatusStrip(dark: Bool) -> some View {
        HStack(spacing: 8) {
            Circle()
                .fill(store.desktopEventsConnected ? Color(hex: 0x22C55E) : Color.orange)
                .frame(width: 7, height: 7)
            Image(systemName: "desktopcomputer")
                .font(.caption.weight(.semibold))
                .foregroundStyle(Color(hex: 0x10B981))
            Text(store.desktopDisplayName)
                .font(.caption.weight(.semibold))
                .foregroundStyle(.primary)
                .lineLimit(1)
            Text(store.desktopEventsConnected ? "· \(store.t("实时在线"))" : "· \(store.t("连接中"))")
                .font(.caption2)
                .foregroundStyle(.secondary)
            Spacer()
            Button {
                Task {
                    await store.refreshRemoteSessions()
                    await store.refreshDesktopCatalogs()
                }
            } label: {
                if store.isRefreshingDesktopSessions {
                    ProgressView().controlSize(.mini)
                } else {
                    Image(systemName: "arrow.clockwise")
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(.secondary)
                }
            }
            .buttonStyle(.plain)
            .disabled(store.isRefreshingDesktopSessions)

            Button {
                showLeftDrawer = false
                showDesktopConnect = true
            } label: {
                Image(systemName: "slider.horizontal.3")
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(.secondary)
            }
            .buttonStyle(.plain)
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 8)
        .background(
            RoundedRectangle(cornerRadius: 12, style: .continuous)
                .fill(Color(hex: 0x10B981).opacity(dark ? 0.14 : 0.10))
        )
    }

    private func syncDefaultExpandedDesktopWorkspace() {
        if let activeWsId = store.activeRemoteSession?.workspaceId, !activeWsId.isEmpty {
            expandedRemoteWorkspaceIds.insert(activeWsId)
            return
        }
        if let selectedId = store.selectedRemoteWorkspaceId, !selectedId.isEmpty {
            expandedRemoteWorkspaceIds.insert(selectedId)
            return
        }
        if expandedRemoteWorkspaceIds.isEmpty,
           let firstNonEmpty = store.remoteWorkspaces.first(where: { ws in
               store.visibleRemoteSessions.contains { $0.workspaceId == ws.id }
           }) ?? store.remoteWorkspaces.first {
            expandedRemoteWorkspaceIds.insert(firstNonEmpty.id)
        }
    }

    @ViewBuilder
    private func desktopDrawerBody(accentColor: Color, dark: Bool) -> some View {
        let desktopAccent = Color(hex: 0x10B981)
        let workspaces = store.remoteWorkspaces
        let workspaceIds = Set(workspaces.map(\.id))
        let isSearching = !searchQuery.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        let allVisible = store.visibleRemoteSessions
        let sortSessions: ([RemoteSessionSummary]) -> [RemoteSessionSummary] = { list in
            sortByTitle
                ? list.sorted { $0.title.localizedCaseInsensitiveCompare($1.title) == .orderedAscending }
                : list.sorted { $0.updatedAtMs > $1.updatedAtMs }
        }
        let matchesQuery: (RemoteSessionSummary) -> Bool = { s in
            !isSearching ||
            s.title.localizedCaseInsensitiveContains(searchQuery) ||
            (s.workspaceTitle ?? "").localizedCaseInsensitiveContains(searchQuery)
        }
        let ungroupedSessions = sortSessions(
            allVisible.filter { s in
                (s.workspaceId == nil || !workspaceIds.contains(s.workspaceId!)) && matchesQuery(s)
            }
        )

        // Desktop-specific Quick Rows (with clean 1-tap "切回手机端")
        VStack(spacing: 2) {
            drawerNavRow(icon: "folder", label: store.t("电脑端文件")) {
                showLeftDrawer = false
                activeDestination = .files
            }
            .accessibilityIdentifier("btn_drawer_desktop_files")

            drawerNavRow(icon: "puzzlepiece.extension", label: store.t("电脑端插件与任务")) {
                showLeftDrawer = false
                activeDestination = .desktopFeatures
            }
            .accessibilityIdentifier("btn_drawer_desktop_features")

            drawerNavRow(icon: "desktopcomputer", label: store.t("切换或管理电脑连接"), statusDot: store.desktopEventsConnected ? Color(hex: 0x22C55E) : .orange) {
                showLeftDrawer = false
                showDesktopConnect = true
            }
            .accessibilityIdentifier("btn_drawer_desktop_manage")

            drawerNavRow(icon: "iphone", label: store.t("切回手机端")) {
                withAnimation(.snappy(duration: 0.22)) {
                    store.switchWorkspaceEnvironment(.phone)
                }
            }
            .accessibilityIdentifier("btn_switch_to_phone")
        }
        .padding(.top, 4)

        if let err = store.desktopSyncError {
            HStack(spacing: 8) {
                Image(systemName: "exclamationmark.triangle.fill")
                    .font(.caption)
                    .foregroundStyle(.orange)
                Text(err)
                    .font(.caption)
                    .foregroundStyle(.orange)
                    .lineLimit(3)
                Spacer()
                Button(store.t("重试")) {
                    Task { await store.refreshRemoteSessions() }
                }
                .font(.caption.weight(.semibold))
                .buttonStyle(.bordered)
                .controlSize(.mini)
            }
            .padding(10)
            .background(RoundedRectangle(cornerRadius: 12).fill(Color.orange.opacity(0.12)))
            .padding(.top, 10)
        }

        // Desktop Workspaces Nested Tree (sessions expand directly under their parent workspace folder!)
        HStack {
            HStack(spacing: 6) {
                Text(store.t("电脑工作区"))
                    .font(.system(size: 14, weight: .medium))
                    .foregroundStyle(.secondary)
                if !workspaces.isEmpty {
                    Text("\(workspaces.count)")
                        .font(.caption2.monospacedDigit())
                        .foregroundStyle(.tertiary)
                }
            }
            Spacer()
            Menu {
                Button { sortByTitle = false } label: {
                    Label(store.t("按最近活跃排序"), systemImage: sortByTitle ? "" : "checkmark")
                }
                Button { sortByTitle = true } label: {
                    Label(store.t("按会话标题排序"), systemImage: sortByTitle ? "checkmark" : "")
                }
                Divider()
                Button(store.t("全部展开")) {
                    withAnimation(.snappy(duration: 0.2)) {
                        expandedRemoteWorkspaceIds = Set(workspaces.map(\.id))
                    }
                }
                Button(store.t("全部折叠")) {
                    withAnimation(.snappy(duration: 0.2)) {
                        expandedRemoteWorkspaceIds.removeAll()
                    }
                }
            } label: {
                DshFunnelIcon()
                    .frame(width: 16, height: 16)
                    .foregroundStyle(.secondary)
                    .frame(width: 30, height: 30)
                    .contentShape(Rectangle())
            }
            .tint(.secondary)
            .buttonStyle(.plain)

            Button {
                Task { await store.refreshRemoteSessions() }
            } label: {
                if store.isRefreshingDesktopSessions {
                    ProgressView().controlSize(.mini).frame(width: 30, height: 30)
                } else {
                    Image(systemName: "arrow.clockwise")
                        .font(.system(size: 14, weight: .regular))
                        .foregroundStyle(.secondary)
                        .frame(width: 30, height: 30)
                        .contentShape(Rectangle())
                }
            }
            .buttonStyle(.plain)
        }
        .padding(.top, 18)
        .padding(.bottom, 6)

        if workspaces.isEmpty && store.isRefreshingDesktopSessions {
            HStack(spacing: 10) {
                ProgressView().controlSize(.small)
                Text(store.t("正在同步电脑端会话…"))
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
            }
            .padding(.vertical, 14)
        } else if workspaces.isEmpty && ungroupedSessions.isEmpty {
            Text(store.t("暂未同步到电脑工作区，请在电脑端 DeepSeek Harness 打开目录后点刷新。"))
                .font(.caption)
                .foregroundStyle(.tertiary)
                .padding(.vertical, 6)
        } else {
            LazyVStack(alignment: .leading, spacing: 4) {
                ForEach(workspaces) { ws in
                    let wsAllSessions = sortSessions(allVisible.filter { $0.workspaceId == ws.id })
                    let wsFilteredSessions = wsAllSessions.filter(matchesQuery)
                    let wsTitleMatches = isSearching && ws.title.localizedCaseInsensitiveContains(searchQuery)
                    let shouldShowWorkspace = !isSearching || wsTitleMatches || !wsFilteredSessions.isEmpty

                    if shouldShowWorkspace {
                        let displayedSessions = isSearching ? (wsTitleMatches && wsFilteredSessions.isEmpty ? wsAllSessions : wsFilteredSessions) : wsAllSessions
                        let isExpanded = isSearching ? true : expandedRemoteWorkspaceIds.contains(ws.id)
                        let hasActiveSession = displayedSessions.contains { $0.id == store.activeRemoteSessionId }
                        let isSelectedFolder = store.selectedRemoteWorkspaceId == ws.id || hasActiveSession
                        let limit = 8
                        let showAll = isSearching || showAllRemoteWorkspaceIds.contains(ws.id)
                        let visibleSlice = showAll ? displayedSessions : Array(displayedSessions.prefix(limit))
                        let hiddenCount = max(0, displayedSessions.count - visibleSlice.count)

                        VStack(alignment: .leading, spacing: 2) {
                            HStack(spacing: 4) {
                                Button {
                                    withAnimation(.snappy(duration: 0.22)) {
                                        if expandedRemoteWorkspaceIds.contains(ws.id) {
                                            expandedRemoteWorkspaceIds.remove(ws.id)
                                        } else {
                                            expandedRemoteWorkspaceIds.insert(ws.id)
                                        }
                                        store.selectedRemoteWorkspaceId = ws.id
                                    }
                                } label: {
                                    HStack(spacing: 9) {
                                        Image(systemName: isExpanded ? "chevron.down" : "chevron.right")
                                            .font(.system(size: 10.5, weight: .semibold))
                                            .foregroundStyle(.secondary)
                                            .frame(width: 14, alignment: .center)
                                        Image(systemName: isExpanded ? "folder.fill" : "folder")
                                            .font(.system(size: 15.5, weight: .regular))
                                            .foregroundStyle(isSelectedFolder ? desktopAccent : .primary.opacity(0.85))
                                            .frame(width: 20, alignment: .center)
                                        Text(ws.title)
                                            .font(.system(size: 15.5, weight: isSelectedFolder || isExpanded ? .semibold : .regular))
                                            .foregroundStyle(isSelectedFolder ? desktopAccent : .primary)
                                            .lineLimit(1)
                                        Spacer()
                                        if wsAllSessions.count > 0 {
                                            Text("\(wsAllSessions.count)")
                                                .font(.caption2.monospacedDigit())
                                                .foregroundStyle(isSelectedFolder ? desktopAccent : .secondary)
                                        }
                                    }
                                    .padding(.vertical, 9)
                                    .contentShape(Rectangle())
                                }
                                .buttonStyle(.plain)

                                Button {
                                    store.selectedRemoteWorkspaceId = ws.id
                                    expandedRemoteWorkspaceIds.insert(ws.id)
                                    store.startNewDesktopSession(workspaceId: ws.id)
                                    withAnimation(.spring(response: 0.3, dampingFraction: 0.86)) { showLeftDrawer = false }
                                } label: {
                                    Image(systemName: "plus")
                                        .font(.system(size: 12, weight: .medium))
                                        .foregroundStyle(.secondary.opacity(0.7))
                                        .frame(width: 26, height: 28)
                                        .contentShape(Rectangle())
                                }
                                .buttonStyle(.plain)
                                .accessibilityLabel(store.t("在此工作区新建会话"))
                            }
                            .padding(.horizontal, 8)
                            .background(
                                RoundedRectangle(cornerRadius: 12, style: .continuous)
                                    .fill(isSelectedFolder ? desktopAccent.opacity(dark ? 0.14 : 0.09) : .clear)
                            )
                            .contextMenu {
                                Button(store.t("在此工作区新建会话"), systemImage: "plus.bubble") {
                                    store.startNewDesktopSession(workspaceId: ws.id)
                                    withAnimation(.spring(response: 0.3, dampingFraction: 0.86)) { showLeftDrawer = false }
                                }
                                Button(store.t("重命名工作区"), systemImage: "pencil") {
                                    renameRemoteWorkspaceText = ws.title
                                    renamingRemoteWorkspace = ws
                                }
                                Button(store.t("删除工作区"), systemImage: "trash", role: .destructive) {
                                    pendingDeleteRemoteWorkspace = ws
                                }
                            }

                            if isExpanded {
                                VStack(alignment: .leading, spacing: 2) {
                                    if visibleSlice.isEmpty {
                                        Text(store.t("暂无会话，点右侧 + 新建"))
                                            .font(.caption)
                                            .foregroundStyle(.tertiary)
                                            .padding(.vertical, 6)
                                            .padding(.leading, 10)
                                    } else {
                                        ForEach(visibleSlice) { session in
                                            remoteSessionRow(
                                                session,
                                                showWorkspaceSubtitle: false,
                                                desktopAccent: desktopAccent,
                                                dark: dark
                                            )
                                        }
                                        if hiddenCount > 0 {
                                            Button {
                                                withAnimation(.snappy(duration: 0.2)) {
                                                    showAllRemoteWorkspaceIds.insert(ws.id)
                                                }
                                            } label: {
                                                Text(String(format: store.t("展开其余 %@ 个会话"), "\(hiddenCount)"))
                                                    .font(.caption.weight(.medium))
                                                    .foregroundStyle(.secondary)
                                                    .padding(.horizontal, 10)
                                                    .padding(.vertical, 6)
                                            }
                                            .buttonStyle(.plain)
                                        }
                                    }
                                }
                                .padding(.leading, 16)
                                .overlay(alignment: .leading) {
                                    Rectangle()
                                        .fill(Color.primary.opacity(dark ? 0.12 : 0.08))
                                        .frame(width: 1)
                                        .padding(.leading, 15)
                                        .padding(.vertical, 4)
                                }
                                .transition(.opacity.combined(with: .move(edge: .top)))
                            }
                        }
                    }
                }
            }
            .padding(.horizontal, -8)

            if !ungroupedSessions.isEmpty {
                HStack {
                    Text(store.t("其他会话"))
                        .font(.system(size: 14, weight: .medium))
                        .foregroundStyle(.secondary)
                    Spacer()
                }
                .padding(.top, 16)
                .padding(.bottom, 6)

                LazyVStack(alignment: .leading, spacing: 2) {
                    ForEach(ungroupedSessions) { session in
                        remoteSessionRow(
                            session,
                            showWorkspaceSubtitle: false,
                            desktopAccent: desktopAccent,
                            dark: dark
                        )
                    }
                }
                .padding(.horizontal, -10)
            }
        }
    }

    private func remoteSessionRow(
        _ session: RemoteSessionSummary,
        showWorkspaceSubtitle: Bool,
        desktopAccent: Color,
        dark: Bool
    ) -> some View {
        let selected = session.id == store.activeRemoteSessionId
        let wsName = session.workspaceTitle
            ?? store.remoteWorkspaces.first(where: { $0.id == session.workspaceId })?.title

        return HStack(spacing: 6) {
            Button {
                store.selectRemoteSession(session.id)
                withAnimation(.spring(response: 0.3, dampingFraction: 0.86)) { showLeftDrawer = false }
            } label: {
                HStack(spacing: 8) {
                    if session.running {
                        ProgressView().controlSize(.mini).tint(desktopAccent)
                    }
                    VStack(alignment: .leading, spacing: 2) {
                        Text(session.title)
                            .font(.system(size: 15.5, weight: selected ? .semibold : .regular))
                            .foregroundStyle(.primary.opacity(selected ? 1.0 : 0.92))
                            .lineLimit(1)
                        if showWorkspaceSubtitle, let wsName, !wsName.isEmpty {
                            Text(wsName)
                                .font(.caption2)
                                .foregroundStyle(.tertiary)
                                .lineLimit(1)
                        }
                    }
                    Spacer()
                    if session.pendingInteraction != nil {
                        Circle()
                            .fill(Color.orange)
                            .frame(width: 7, height: 7)
                    }
                }
                .padding(.vertical, 10)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)

            Menu {
                Button(store.t("重命名"), systemImage: "pencil") {
                    renameRemoteSessionText = session.title
                    renamingRemoteSession = session
                }
                Button(store.t("创建分支"), systemImage: "arrow.triangle.branch") {
                    store.forkRemoteSession(session.id)
                }
                Divider()
                Button(store.t("归档"), systemImage: "archivebox", role: .destructive) {
                    pendingArchiveRemoteSession = session
                }
            } label: {
                Image(systemName: "ellipsis")
                    .font(.system(size: 12))
                    .foregroundStyle(.secondary.opacity(selected ? 0.85 : 0.35))
                    .frame(width: 28, height: 32)
                    .contentShape(Rectangle())
            }
            .tint(.secondary)
            .buttonStyle(.plain)
        }
        .padding(.horizontal, 10)
        .background(
            RoundedRectangle(cornerRadius: 12, style: .continuous)
                .fill(selected ? desktopAccent.opacity(dark ? 0.16 : 0.10) : .clear)
        )
        .contextMenu {
            Button(store.t("重命名"), systemImage: "pencil") {
                renameRemoteSessionText = session.title
                renamingRemoteSession = session
            }
            Button(store.t("创建分支"), systemImage: "arrow.triangle.branch") {
                store.forkRemoteSession(session.id)
            }
            Divider()
            Button(store.t("归档"), systemImage: "archivebox", role: .destructive) {
                pendingArchiveRemoteSession = session
            }
        }
    }

    @ViewBuilder
    private func phoneDrawerBody(
        filtered: [ChatConversation],
        sortedFolders: [WorkspaceFolder],
        activeFolderName: String?,
        accentColor: Color,
        dark: Bool
    ) -> some View {
        // Top 4 Clean Monochrome Rows (matching Fig. 6: 文件库 / 已排定 / 插件广场 / 多模态)
        VStack(spacing: 2) {
            drawerNavRow(icon: "square.grid.2x2", label: store.t("文件库")) {
                showLeftDrawer = false
                activeDestination = .files
            }
            .accessibilityIdentifier("btn_drawer_files")

            drawerNavRow(icon: "clock", label: store.t("已排定")) {
                showLeftDrawer = false
                activeDestination = .automation
            }
            .accessibilityIdentifier("btn_drawer_automation")

            drawerNavRow(icon: "puzzlepiece.extension", label: store.t("插件广场")) {
                showLeftDrawer = false
                activeDestination = .plugins
            }
            .accessibilityIdentifier("btn_drawer_plugins")

            drawerNavRow(icon: "movieclapper", label: store.t("多模态")) {
                showLeftDrawer = false
                activeDestination = .multimodal
            }
            .accessibilityIdentifier("btn_drawer_multimodal")

            if store.hasActiveDesktopConnection {
                drawerNavRow(
                    icon: "desktopcomputer",
                    label: "\(store.t("回到电脑端")) · \(store.desktopDisplayName)",
                    statusDot: store.desktopEventsConnected ? Color(hex: 0x22C55E) : .orange
                ) {
                    withAnimation(.snappy(duration: 0.22)) {
                        store.switchWorkspaceEnvironment(.desktop)
                    }
                }
                .accessibilityIdentifier("btn_return_to_desktop")
            } else if store.hasUsableAccountSession {
                drawerNavRow(
                    icon: "desktopcomputer",
                    label: store.t("连接电脑端")
                ) {
                    showLeftDrawer = false
                    showDesktopConnect = true
                }
                .accessibilityIdentifier("btn_drawer_desktop")
            }
        }
        .padding(.top, 6)

        // Phone Local Workspaces Section (Nested accordion: folder's sessions expand directly beneath it!)
        let isSearchingPhone = !searchQuery.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        let allPhoneConvs = store.historyConversations
            .filter { conv in
                (showArchived ? true : !conv.isArchived) &&
                (!isSearchingPhone || store.displayTitle(for: conv).localizedCaseInsensitiveContains(searchQuery))
            }
            .sorted { a, b in
                if a.isPinned != b.isPinned { return a.isPinned }
                return sortByTitle
                    ? store.displayTitle(for: a).localizedCaseInsensitiveCompare(store.displayTitle(for: b)) == .orderedAscending
                    : a.updatedAt > b.updatedAt
            }
        let folderIds = Set(sortedFolders.map(\.id))
        let ungroupedPhoneConvs = allPhoneConvs.filter { $0.folderId == nil || !folderIds.contains($0.folderId!) }

        HStack {
            Text(store.hasActiveDesktopConnection ? store.t("手机工作区") : store.t("工作区"))
                .font(.system(size: 14, weight: .medium))
                .foregroundStyle(.secondary)
            Spacer()
            Button { showNewFolderAlert = true } label: {
                Image(systemName: "plus")
                    .font(.system(size: 18, weight: .light))
                    .foregroundStyle(.secondary)
                    .frame(width: 32, height: 32)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
        }
        .padding(.top, 20)
        .padding(.bottom, 6)

        if !sortedFolders.isEmpty {
            VStack(alignment: .leading, spacing: 4) {
                ForEach(sortedFolders) { folder in
                    let folderConvs = allPhoneConvs.filter { $0.folderId == folder.id }
                    let isExpanded = isSearchingPhone ? !folderConvs.isEmpty : expandedPhoneFolderIds.contains(folder.id)
                    let isSelectedFolder = selectedFolderFilterId == folder.id || folderConvs.contains { $0.id == store.activeConversation.id }

                    VStack(alignment: .leading, spacing: 2) {
                        HStack(spacing: 4) {
                            Button {
                                withAnimation(.snappy(duration: 0.22)) {
                                    if expandedPhoneFolderIds.contains(folder.id) {
                                        expandedPhoneFolderIds.remove(folder.id)
                                        if selectedFolderFilterId == folder.id { selectedFolderFilterId = nil }
                                    } else {
                                        expandedPhoneFolderIds.insert(folder.id)
                                        selectedFolderFilterId = folder.id
                                    }
                                }
                            } label: {
                                HStack(spacing: 9) {
                                    Image(systemName: isExpanded ? "chevron.down" : "chevron.right")
                                        .font(.system(size: 10.5, weight: .semibold))
                                        .foregroundStyle(.secondary)
                                        .frame(width: 14, alignment: .center)
                                    Image(systemName: folder.isExternal ? "externaldrive.fill" : (isExpanded ? "folder.fill" : "folder"))
                                        .font(.system(size: 15.5, weight: .regular))
                                        .foregroundStyle(folder.isExternal ? Color.blue : (isSelectedFolder ? accentColor : .primary.opacity(0.85)))
                                        .frame(width: 20, alignment: .center)
                                    Text(folder.name)
                                        .font(.system(size: 15.5, weight: isSelectedFolder || isExpanded ? .semibold : .regular))
                                        .foregroundStyle(isSelectedFolder ? accentColor : .primary)
                                        .lineLimit(1)
                                    Spacer()
                                    if folder.isPinned {
                                        Image(systemName: "pin.fill")
                                            .font(.caption2)
                                            .foregroundStyle(.tertiary)
                                    }
                                    if !folderConvs.isEmpty {
                                        Text("\(folderConvs.count)")
                                            .font(.caption2.monospacedDigit())
                                            .foregroundStyle(isSelectedFolder ? accentColor : .secondary)
                                    }
                                }
                                .padding(.vertical, 9)
                                .contentShape(Rectangle())
                            }
                            .buttonStyle(.plain)

                            Button {
                                expandedPhoneFolderIds.insert(folder.id)
                                selectedFolderFilterId = folder.id
                                store.createNewConversation(folderId: folder.id, taskMode: .chat)
                                withAnimation(.spring(response: 0.3, dampingFraction: 0.86)) { showLeftDrawer = false }
                            } label: {
                                Image(systemName: "plus")
                                    .font(.system(size: 12, weight: .medium))
                                    .foregroundStyle(.secondary.opacity(0.7))
                                    .frame(width: 26, height: 28)
                                    .contentShape(Rectangle())
                            }
                            .buttonStyle(.plain)
                        }
                        .padding(.horizontal, 8)
                        .background(
                            RoundedRectangle(cornerRadius: 12, style: .continuous)
                                .fill(isSelectedFolder ? accentColor.opacity(dark ? 0.14 : 0.09) : .clear)
                        )
                        .contextMenu {
                            Button(store.t("在此工作区新建会话"), systemImage: "plus.bubble") {
                                expandedPhoneFolderIds.insert(folder.id)
                                store.createNewConversation(folderId: folder.id, taskMode: .chat)
                                withAnimation(.spring(response: 0.3, dampingFraction: 0.86)) { showLeftDrawer = false }
                            }
                            Button(store.t("重命名工作区"), systemImage: "pencil") {
                                renameFolderText = folder.name
                                renamingFolder = folder
                            }
                            Button(folder.isPinned ? store.t("取消置顶") : store.t("置顶工作区"), systemImage: "pin") {
                                store.togglePinFolder(folder.id)
                            }
                            Button(store.t("删除工作区"), systemImage: "trash", role: .destructive) {
                                if selectedFolderFilterId == folder.id { selectedFolderFilterId = nil }
                                expandedPhoneFolderIds.remove(folder.id)
                                store.deleteFolder(folder.id)
                            }
                        }

                        if isExpanded {
                            VStack(alignment: .leading, spacing: 2) {
                                if folderConvs.isEmpty {
                                    Text(store.t("暂无会话，点右侧 + 新建"))
                                        .font(.caption)
                                        .foregroundStyle(.tertiary)
                                        .padding(.vertical, 6)
                                        .padding(.leading, 10)
                                } else {
                                    ForEach(folderConvs) { conv in
                                        conversationRow(conv, accentColor: accentColor, dark: dark)
                                    }
                                }
                            }
                            .padding(.leading, 16)
                            .overlay(alignment: .leading) {
                                Rectangle()
                                    .fill(Color.primary.opacity(dark ? 0.12 : 0.08))
                                    .frame(width: 1)
                                    .padding(.leading, 15)
                                    .padding(.vertical, 4)
                            }
                            .transition(.opacity.combined(with: .move(edge: .top)))
                        }
                    }
                }
            }
            .padding(.horizontal, -8)
        }

        // Phone Local Unfiled Conversations Section
        HStack {
            Text(sortedFolders.isEmpty ? (store.hasActiveDesktopConnection ? store.t("手机端会话") : store.t("全部")) : store.t("未分组"))
                .font(.system(size: 14, weight: .medium))
                .foregroundStyle(.secondary)
            Spacer()
            Menu {
                Button { sortByTitle = false } label: {
                    Label(store.t("按最近活跃排序"), systemImage: sortByTitle ? "" : "checkmark")
                }
                Button { sortByTitle = true } label: {
                    Label(store.t("按会话标题排序"), systemImage: sortByTitle ? "checkmark" : "")
                }
                Divider()
                Button { showArchived.toggle() } label: {
                    Label(showArchived ? store.t("隐藏已归档会话") : store.t("显示已归档会话"), systemImage: "archivebox")
                }
            } label: {
                DshFunnelIcon()
                    .frame(width: 17, height: 17)
                    .foregroundStyle(.secondary)
                    .frame(width: 32, height: 32)
                    .contentShape(Rectangle())
            }
            .tint(.secondary)
            .buttonStyle(.plain)
        }
        .padding(.top, 20)
        .padding(.bottom, 6)

        LazyVStack(alignment: .leading, spacing: 2) {
            ForEach(ungroupedPhoneConvs) { conv in
                conversationRow(conv, accentColor: accentColor, dark: dark)
            }
        }
        .padding(.horizontal, -10)
    }

    private func drawerNavRow(icon: String, label: String, statusDot: Color? = nil, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack(spacing: 14) {
                Image(systemName: icon)
                    .font(.system(size: 18, weight: .regular))
                    .foregroundStyle(.primary.opacity(0.9))
                    .frame(width: 26, alignment: .leading)
                Text(label)
                    .font(.system(size: 16.5, weight: .regular))
                    .foregroundStyle(.primary)
                Spacer()
                if let dot = statusDot {
                    Circle().fill(dot).frame(width: 7, height: 7)
                }
            }
            .padding(.vertical, 11)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }

    private func conversationRow(_ conv: ChatConversation, accentColor: Color, dark: Bool) -> some View {
        let selected = conv.id == store.activeConversation.id && !store.isTemporaryChat
        let isRunning = store.isConversationStreaming(conv.id)
        return HStack(spacing: 6) {
            Button {
                store.selectConversation(conv.id)
                withAnimation(.spring(response: 0.3, dampingFraction: 0.86)) { showLeftDrawer = false }
            } label: {
                HStack(spacing: 8) {
                    if isRunning {
                        ProgressView().controlSize(.mini).tint(accentColor)
                    }
                    Text(store.displayTitle(for: conv))
                        .font(.system(size: 16, weight: selected ? .medium : .regular))
                        .foregroundStyle(.primary.opacity(selected ? 1.0 : 0.92))
                        .lineLimit(1)
                    Spacer()
                    if conv.isPinned {
                        Image(systemName: "pin.fill")
                            .font(.system(size: 10))
                            .foregroundStyle(.tertiary)
                    } else if conv.isRemote {
                        Image(systemName: "desktopcomputer")
                            .font(.system(size: 11))
                            .foregroundStyle(.tertiary)
                    }
                }
                .padding(.vertical, 11)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)

            Menu {
                Button(conv.isPinned ? store.t("取消置顶") : store.t("置顶会话"), systemImage: "pin") { store.togglePinConversation(conv.id) }
                Button(store.t("重命名"), systemImage: "pencil") {
                    renameText = conv.title == "新会话" ? "" : conv.title
                    renamingConv = conv
                }
                Button(store.t("创建分支"), systemImage: "arrow.triangle.branch") { store.branchConversation(conv.id) }
                Button(conv.isArchived ? store.t("取消归档") : store.t("归档"), systemImage: "archivebox") { store.toggleArchiveConversation(conv.id) }
                if !store.folders.isEmpty {
                    Menu(store.t("移动到工作区")) {
                        Button(store.t("未分组")) { store.moveConversation(conv.id, toFolder: nil) }
                        ForEach(store.folders) { f in
                            Button(f.name) { store.moveConversation(conv.id, toFolder: f.id) }
                        }
                    }
                }
                Button(store.t("对话回放"), systemImage: "play.circle") {
                    showLeftDrawer = false
                    store.activeReplayConversation = conv
                }
                Divider()
                Button(store.t("删除会话"), systemImage: "trash", role: .destructive) { pendingDeleteConv = conv }
            } label: {
                Image(systemName: "ellipsis")
                    .font(.system(size: 12))
                    .foregroundStyle(.secondary.opacity(selected ? 0.85 : 0.35))
                    .frame(width: 28, height: 32)
                    .contentShape(Rectangle())
            }
            .tint(.secondary)
            .buttonStyle(.plain)
        }
        .padding(.horizontal, 10)
        .background(
            RoundedRectangle(cornerRadius: 12, style: .continuous)
                .fill(selected ? Color.primary.opacity(dark ? 0.11 : 0.06) : .clear)
        )
        .contextMenu {
            Button(conv.isPinned ? store.t("取消置顶") : store.t("置顶会话"), systemImage: "pin") { store.togglePinConversation(conv.id) }
            Button(store.t("重命名"), systemImage: "pencil") {
                renameText = conv.title == "新会话" ? "" : conv.title
                renamingConv = conv
            }
            Button(store.t("创建分支"), systemImage: "arrow.triangle.branch") { store.branchConversation(conv.id) }
            Button(conv.isArchived ? store.t("取消归档") : store.t("归档"), systemImage: "archivebox") { store.toggleArchiveConversation(conv.id) }
            Button(store.t("对话回放"), systemImage: "play.circle") {
                showLeftDrawer = false
                store.activeReplayConversation = conv
            }
            Divider()
            Button(store.t("删除会话"), systemImage: "trash", role: .destructive) { pendingDeleteConv = conv }
        }
    }

    // MARK: - 4-Tab Right Workbench Inspector (hides Plugins in Slim Mode, Dark Terminal Console, Per-Conversation Timeline)

    private var rightInspectorContent: some View {
        let dark = colorScheme == .dark
        let accentColor = Color(dsh: store.resolvedAccent(dark: dark).seedColor(dark: dark))

        return VStack(alignment: .leading, spacing: 14) {
            HStack {
                VStack(alignment: .leading, spacing: 1) {
                    Text(store.t("工作台")).font(.headline.weight(.bold))
                    Text(store.isDesktopMode ? store.t("电脑端联机工作区") : store.t("本机沙箱工作区"))
                        .font(.caption2)
                        .foregroundStyle(.secondary)
                }
                Spacer()
                DshGlassCircleButton(systemImage: "xmark", theme: store.visualTheme, size: 32) {
                    withAnimation(.snappy) { showRightInspector = false }
                }
                .accessibilityIdentifier("btn_close_inspector")
            }

            Picker("", selection: $inspectorTab) {
                Text(store.t("快捷")).tag(0)
                Text(store.t("终端")).tag(1)
                Text(store.t("时间线")).tag(2)
                if !store.slimMode {
                    Text(store.t("插件")).tag(3)
                }
            }
            .pickerStyle(.segmented)
            .onChange(of: store.slimMode) { _, slim in
                if slim && inspectorTab == 3 { inspectorTab = 0 }
            }

            if inspectorTab == 0 {
                inspectorQuickTab(dark: dark, accentColor: accentColor)
            } else if inspectorTab == 1 {
                inspectorTerminalTab(accentColor: accentColor)
            } else if inspectorTab == 2 {
                inspectorTimelineTab(accentColor: accentColor)
            } else {
                inspectorPluginsTab(accentColor: accentColor)
            }
        }
        .padding(16)
        .dshDrawerSurface(theme: store.visualTheme, cornerRadius: 28)
    }

    private func inspectorQuickTab(dark: Bool, accentColor: Color) -> some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                // Control Center Dual Tiles (Appearance & Slim Mode)
                HStack(spacing: 10) {
                    Button {
                        store.setColorSchemePreference(dark ? .light : .dark)
                    } label: {
                        VStack(alignment: .leading, spacing: 6) {
                            Image(systemName: dark ? "sun.max.fill" : "moon.stars.fill")
                                .font(.title3)
                                .foregroundStyle(dark ? .yellow : accentColor)
                            Text(dark ? store.t("切换浅色") : store.t("切换深色"))
                                .font(.caption.weight(.semibold))
                                .foregroundStyle(.primary)
                        }
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .padding(12)
                        .dshGlassCard(cornerRadius: 16, theme: store.visualTheme, intensity: store.glassIntensity, interactive: true)
                    }
                    .buttonStyle(.plain)

                    Button { store.setSlimMode(!store.slimMode) } label: {
                        VStack(alignment: .leading, spacing: 6) {
                            Image(systemName: "bolt.circle.fill")
                                .font(.title3)
                                .foregroundStyle(store.slimMode ? accentColor : .secondary)
                            Text(store.slimMode ? store.t("极简已开") : store.t("极简省电"))
                                .font(.caption.weight(.semibold))
                                .foregroundStyle(store.slimMode ? accentColor : .primary)
                        }
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .padding(12)
                        .dshGlassCard(cornerRadius: 16, theme: store.visualTheme, intensity: store.glassIntensity, tint: store.slimMode ? accentColor : nil, interactive: true)
                    }
                    .buttonStyle(.plain)
                }

                // Quiet Grouped Action Rows (matching Android 46)
                VStack(spacing: 0) {
                    quietInspectorRow(icon: "paintpalette", tint: accentColor, title: store.t("主题与液态玻璃"), subtitle: store.t(store.visualTheme.displayName)) {
                        showRightInspector = false
                        activeDestination = .theme
                    }
                    Divider().padding(.leading, 44)
                    quietInspectorRow(icon: "globe", tint: .blue, title: store.t("内置浏览器"), subtitle: store.t("不跳外部 App 直接浏览网页")) {
                        showRightInspector = false
                        store.activeBrowserURL = URL(string: "https://www.bing.com")
                    }
                    Divider().padding(.leading, 44)
                    quietInspectorRow(icon: "square.and.arrow.up", tint: .teal, title: store.t("生成分享快照卡"), subtitle: store.t("多轮卡片 + 二维码 + 存相册")) {
                        showRightInspector = false
                        store.activeShareConversation = store.activeConversation
                    }
                    Divider().padding(.leading, 44)
                    quietInspectorRow(icon: "play.circle", tint: .purple, title: store.t("对话回放播放器"), subtitle: store.t("1X/2X/4X 过程回放")) {
                        showRightInspector = false
                        store.activeReplayConversation = store.activeConversation
                    }
                    Divider().padding(.leading, 44)
                    quietInspectorRow(icon: "folder", tint: .orange, title: store.t("工作区文件管理"), subtitle: store.t("查看代码、HTML、PDF 与媒体")) {
                        showRightInspector = false
                        activeDestination = .files
                    }
                    Divider().padding(.leading, 44)
                    quietInspectorRow(icon: "square.and.arrow.down", tint: .indigo, title: store.t("导入 DeepSeek 聊天"), subtitle: store.t("支持官方 conversations.json")) {
                        showRightInspector = false
                        showDeepSeekImporter = true
                    }
                }
                .dshGlassCard(cornerRadius: 18, theme: store.visualTheme, intensity: store.glassIntensity)
            }
        }
    }

    private func quietInspectorRow(icon: String, tint: Color, title: String, subtitle: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack(spacing: 10) {
                Image(systemName: icon)
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(tint)
                    .frame(width: 24)
                VStack(alignment: .leading, spacing: 1) {
                    Text(title).font(.subheadline.weight(.medium)).foregroundStyle(.primary)
                    Text(subtitle).font(.caption2).foregroundStyle(.secondary).lineLimit(1)
                }
                Spacer()
                Image(systemName: "chevron.right").font(.caption2).foregroundStyle(.tertiary)
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 10)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }

    // Dark High-Contrast Terminal Console matching Android `07_workbench_terminal_live.png`
    private func inspectorTerminalTab(accentColor: Color) -> some View {
        let activeTab = store.terminalTabs.first(where: { $0.id == store.activeTerminalTabId }) ?? store.terminalTabs[0]
        return VStack(spacing: 9) {
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 6) {
                    ForEach(store.terminalTabs) { tab in
                        let sel = tab.id == activeTab.id
                        HStack(spacing: 4) {
                            Button { store.activeTerminalTabId = tab.id } label: {
                                Text(tab.title)
                                    .font(.caption2.weight(sel ? .bold : .regular))
                            }
                            .buttonStyle(.plain)
                            if store.terminalTabs.count > 1 {
                                Button { store.closeTerminalTab(tab.id) } label: {
                                    Image(systemName: "xmark").font(.system(size: 8, weight: .bold))
                                }
                                .buttonStyle(.plain)
                            }
                        }
                        .padding(.horizontal, 10)
                        .padding(.vertical, 5)
                        .dshGlassCapsule(theme: store.visualTheme, tint: sel ? accentColor : nil)
                    }
                    Button { store.addTerminalTab() } label: {
                        Image(systemName: "plus")
                            .font(.caption2.weight(.bold))
                            .frame(width: 24, height: 24)
                            .dshGlass(in: Circle(), theme: store.visualTheme)
                    }
                    .buttonStyle(.plain)
                }
            }
            .fixedSize(horizontal: false, vertical: true)

            // Dedicated crisp dark terminal surface with auto-scroll
            ScrollViewReader { proxy in
                ScrollView {
                    LazyVStack(alignment: .leading, spacing: 4) {
                        ForEach(activeTab.lines) { line in
                            Text(line.text)
                                .font(.system(size: 11.5, design: .monospaced))
                                .foregroundStyle(
                                    line.isError ? Color(hex: 0xF87171) :
                                    (line.isCommand ? Color(hex: 0x60A5FA) : Color(hex: 0xE2E8F0))
                                )
                                .textSelection(.enabled)
                                .frame(maxWidth: .infinity, alignment: .leading)
                                .id(line.id)
                        }
                    }
                    .padding(12)
                }
                .onChange(of: activeTab.lines.count) { _, _ in
                    if let last = activeTab.lines.last {
                        withAnimation(.easeOut(duration: 0.15)) { proxy.scrollTo(last.id, anchor: .bottom) }
                    }
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(Color(hex: 0x0A0F1A)))
            .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).strokeBorder(Color.white.opacity(0.12), lineWidth: 0.8))
            .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))

            // Extended Terminal Control Bar (↑ / ↓ history, Clear, ls, pwd, help, Paste)
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 6) {
                    termKeyBtn("↑") {
                        let hist = activeTab.commandHistory
                        guard !hist.isEmpty else { return }
                        historyCursor = historyCursor < 0 ? hist.count - 1 : max(0, historyCursor - 1)
                        terminalInput = hist[historyCursor]
                    }
                    termKeyBtn("↓") {
                        let hist = activeTab.commandHistory
                        guard !hist.isEmpty, historyCursor >= 0 else { return }
                        if historyCursor + 1 < hist.count {
                            historyCursor += 1
                            terminalInput = hist[historyCursor]
                        } else {
                            historyCursor = -1
                            terminalInput = ""
                        }
                    }
                    ForEach(["ls", "pwd", "help", "clear"], id: \.self) { quick in
                        termKeyBtn(quick) {
                            Task { await store.runTerminalCommand(quick) }
                        }
                        .accessibilityIdentifier("btn_term_\(quick)")
                    }
                    #if canImport(UIKit)
                    termKeyBtn(store.t("粘贴")) {
                        if let s = UIPasteboard.general.string { terminalInput += s }
                    }
                    #endif
                }
            }
            .fixedSize(horizontal: false, vertical: true)

            HStack(spacing: 6) {
                TextField(store.t("输入 ls / cd / grep / cat / help …"), text: $terminalInput)
                    .font(.caption.monospaced())
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                    .padding(8)
                    .background(RoundedRectangle(cornerRadius: 10).fill(Color.primary.opacity(0.06)))
                    .accessibilityIdentifier("field_terminal_cmd")
                    .onSubmit { runDraftCommand() }
                Button(store.t("执行")) { runDraftCommand() }
                    .buttonStyle(.borderedProminent)
                    .tint(accentColor)
                    .controlSize(.small)
            }
        }
    }

    private func termKeyBtn(_ label: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(label)
                .font(.caption2.monospaced().weight(.semibold))
                .foregroundStyle(.primary)
                .padding(.horizontal, 9)
                .padding(.vertical, 5)
                .dshGlassCapsule(theme: store.visualTheme)
        }
        .buttonStyle(.plain)
    }

    private func runDraftCommand() {
        let cmd = terminalInput
        terminalInput = ""
        historyCursor = -1
        Task { await store.runTerminalCommand(cmd) }
    }

    // Per-Conversation Structured Real Timeline (Questions / Reasoning / Real Tools / Deliverables / Replies)
    private func inspectorTimelineTab(accentColor: Color) -> some View {
        let msgs = store.activeConversation.messages
        return ScrollView {
            VStack(alignment: .leading, spacing: 10) {
                if msgs.isEmpty {
                    Text(store.t("当前会话尚未开始。发送问题或触发工具后，这里会按当前会话展示真实的提问、思考、工具调用、交付与回复竖轴时间线。"))
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .padding(14)
                        .dshGlassCard(cornerRadius: 16, theme: store.visualTheme, intensity: store.glassIntensity)
                } else {
                    ForEach(msgs) { msg in
                        if msg.role == .user {
                            timelineNode(color: accentColor, title: store.t("用户提问"), detail: String(msg.content.prefix(64)), meta: msg.createdAt.formatted(date: .omitted, time: .shortened))
                        } else {
                            if let r = msg.reasoning, !r.isEmpty {
                                timelineNode(color: .purple, title: store.t("深度思考"), detail: String(format: store.t("思考过程约 %@ 字"), "\(r.count)"), meta: msg.modelLabel ?? "")
                            }
                            ForEach(msg.toolCalls) { tool in
                                timelineNode(color: tool.succeeded ? .green : .red, title: String(format: store.t("工具 · %@"), "\(tool.name)"), detail: tool.output, meta: "\(tool.durationMs) ms")
                            }
                            if !msg.deliveredFiles.isEmpty {
                                timelineNode(color: .teal, title: store.t("交付产物"), detail: msg.deliveredFiles.map(\.name).joined(separator: "、"), meta: String(format: store.t("%@ 个文件"), "\(msg.deliveredFiles.count)"))
                            }
                            let replyMeta: String = {
                                var parts: [String] = []
                                if let s = msg.durationSeconds { parts.append(String(format: "%.1fs", s)) }
                                if let t = msg.tokenCount { parts.append("\(t) tok") }
                                if msg.isInterrupted { parts.append(store.t("已中断")) }
                                return parts.joined(separator: " · ")
                            }()
                            timelineNode(
                                color: msg.isInterrupted ? .orange : .blue,
                                title: msg.isInterrupted ? store.t("已中断/失败") : store.t("助手回复"),
                                detail: msg.errorBanner ?? String(msg.content.prefix(64)),
                                meta: replyMeta
                            )
                        }
                    }
                }
            }
        }
    }

    private func timelineNode(color: Color, title: String, detail: String, meta: String) -> some View {
        HStack(alignment: .top, spacing: 10) {
            Circle().fill(color).frame(width: 8, height: 8).padding(.top, 5)
            VStack(alignment: .leading, spacing: 2) {
                HStack {
                    Text(title).font(.caption.weight(.bold))
                    Spacer()
                    if !meta.isEmpty {
                        Text(meta).font(.caption2).foregroundStyle(.tertiary)
                    }
                }
                if !detail.isEmpty {
                    Text(detail).font(.caption2).foregroundStyle(.secondary).lineLimit(2)
                }
            }
        }
        .padding(10)
        .dshGlassCard(cornerRadius: 14, theme: store.visualTheme, intensity: store.glassIntensity)
    }

    private func inspectorPluginsTab(accentColor: Color) -> some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 12) {
                // DeepSeek Official Multi-Currency Balance Widget
                VStack(alignment: .leading, spacing: 8) {
                    HStack {
                        VendorIconView(brand: .deepseek, size: 18)
                        Text(store.t("DeepSeek 官方余额")).font(.caption.weight(.bold))
                        Spacer()
                        Button {
                            Task { await store.refreshDeepSeekBalance() }
                        } label: {
                            if store.isLoadingBalance { ProgressView().controlSize(.mini) }
                            else { Image(systemName: "arrow.clockwise").font(.caption) }
                        }
                        .buttonStyle(.plain)
                    }
                    if let bal = store.deepSeekBalance {
                        ForEach(bal.allBalances) { item in
                            HStack(alignment: .firstTextBaseline) {
                                Text("\(item.currency) \(item.totalBalance)")
                                    .font(.title3.weight(.bold).monospacedDigit())
                                    .foregroundStyle(bal.isLowBalance ? .orange : accentColor)
                                Spacer()
                                Text(String(format: store.t("充值 %@ · 赠金 %@"), "\(item.toppedUpBalance)", "\(item.grantedBalance)"))
                                    .font(.caption2)
                                    .foregroundStyle(.secondary)
                            }
                        }
                    } else {
                        Text(store.t("仅向 api.deepseek.com 官方接口查询（不外泄中转站密钥）"))
                            .font(.caption2)
                            .foregroundStyle(.secondary)
                    }
                }
                .padding(12)
                .dshGlassCard(cornerRadius: 16, theme: store.visualTheme, intensity: store.glassIntensity)

                ForEach(store.installedPlugins) { plugin in
                    HStack {
                        VStack(alignment: .leading, spacing: 2) {
                            Text(plugin.name).font(.caption.weight(.semibold)).lineLimit(1)
                            Text(plugin.capabilities.joined(separator: " · ")).font(.caption2).foregroundStyle(.secondary).lineLimit(1)
                        }
                        Spacer()
                        Toggle("", isOn: Binding(
                            get: { store.enabledPluginIds.contains(plugin.id) },
                            set: { _ in store.togglePlugin(plugin.id) }
                        ))
                        .labelsHidden()
                    }
                    .padding(10)
                    .dshGlassCard(cornerRadius: 14, theme: store.visualTheme, intensity: store.glassIntensity)
                }

                quietInspectorRow(icon: "puzzlepiece.extension", tint: accentColor, title: store.t("打开插件广场与桌宠"), subtitle: store.t("发现、安装与安全模式")) {
                    showRightInspector = false
                    activeDestination = .plugins
                }
                .accessibilityIdentifier("btn_open_plugin_hub")
                .dshGlassCard(cornerRadius: 14, theme: store.visualTheme, intensity: store.glassIntensity)
            }
        }
    }
}

extension URL: @retroactive Identifiable {
    public var id: String { absoluteString }
}

/// Crisp outline funnel filter glyph matching iOS 26 Fig. 6 drawer header.
private struct DshFunnelIcon: View {
    var body: some View {
        Canvas { ctx, size in
            let w = size.width
            let h = size.height
            var path = Path()
            path.move(to: CGPoint(x: w * 0.10, y: h * 0.14))
            path.addLine(to: CGPoint(x: w * 0.90, y: h * 0.14))
            path.addLine(to: CGPoint(x: w * 0.59, y: h * 0.52))
            path.addLine(to: CGPoint(x: w * 0.59, y: h * 0.86))
            path.addLine(to: CGPoint(x: w * 0.41, y: h * 0.78))
            path.addLine(to: CGPoint(x: w * 0.41, y: h * 0.52))
            path.closeSubpath()
            ctx.stroke(
                path,
                with: .foreground,
                style: StrokeStyle(lineWidth: 1.45, lineCap: .round, lineJoin: .round)
            )
        }
    }
}

/// Applies rounded card mask + ambient drop shadow ONLY while the left drawer is dragging/open (`cornerRadius > 0.5`),
/// avoiding a permanent full-screen offscreen mask+shadow GPU render pass during normal 120 Hz chat scrolling.
private struct DshConditionalDrawerCardChrome: ViewModifier {
    let cornerRadius: CGFloat
    let isDark: Bool

    func body(content: Content) -> some View {
        if cornerRadius > 0.5 {
            content
                .clipShape(RoundedRectangle(cornerRadius: cornerRadius, style: .continuous))
                .shadow(
                    color: Color.black.opacity(isDark ? 0.42 : 0.16),
                    radius: 22,
                    x: -6,
                    y: 0
                )
        } else {
            content
        }
    }
}
