import DSHarnessCore
import SwiftUI
import UniformTypeIdentifiers
#if canImport(UIKit)
import UIKit
#endif

struct MainShellView: View {
    @Environment(AppStore.self) private var store
    @Environment(\.colorScheme) private var colorScheme

    @State private var showLeftDrawer = false
    @State private var showRightInspector = false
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
    @State private var showNewFolderAlert = false
    @State private var newFolderName = ""
    @State private var renamingConv: ChatConversation?
    @State private var renameText = ""
    @State private var renamingFolder: WorkspaceFolder?
    @State private var renameFolderText = ""
    @State private var pendingDeleteConv: ChatConversation?

    enum ShellDestination: Identifiable {
        case settings
        case files
        case plugins
        case automation
        case theme
        case account

        var id: Int {
            switch self {
            case .settings: return 0
            case .files: return 1
            case .plugins: return 2
            case .automation: return 3
            case .theme: return 4
            case .account: return 5
            }
        }
    }

    private var shouldBlurMainCanvas: Bool {
        showLeftDrawer || showRightInspector || store.isModalOverlayActive || activeDestination != nil
    }

    var body: some View {
        ZStack {
            ChatView(showDrawer: $showLeftDrawer, showInspector: $showRightInspector)
                .blur(radius: shouldBlurMainCanvas ? 12 : 0)
                .scaleEffect(shouldBlurMainCanvas ? 0.985 : 1.0)
                .animation(.easeOut(duration: 0.22), value: shouldBlurMainCanvas)

            // Full-frame draggable & edge-snapping companion pet overlay (respects slimMode & pluginSafeMode)
            PetOverlayView()
                .allowsHitTesting(!showLeftDrawer && !showRightInspector)

            if showLeftDrawer || showRightInspector {
                Color.black.opacity(0.24)
                    .ignoresSafeArea()
                    .onTapGesture {
                        withAnimation(.spring(response: 0.3, dampingFraction: 0.86)) {
                            showLeftDrawer = false
                            showRightInspector = false
                        }
                    }
                    .transition(.opacity)
            }

            if showLeftDrawer {
                HStack(spacing: 0) {
                    leftDrawerContent
                        .frame(width: 310)
                        .padding(.vertical, 10)
                        .padding(.leading, 10)
                    Spacer()
                }
                .transition(.move(edge: .leading))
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
            }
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
        .fileImporter(isPresented: $showDeepSeekImporter, allowedContentTypes: [.json]) { result in
            if case let .success(url) = result, url.startAccessingSecurityScopedResource() {
                defer { url.stopAccessingSecurityScopedResource() }
                if let data = try? Data(contentsOf: url) {
                    store.importDeepSeekExport(data: data)
                }
            }
        }
        .alert("新建工作区文件夹", isPresented: $showNewFolderAlert) {
            TextField("文件夹名称", text: $newFolderName)
            Button("创建") {
                store.createFolder(name: newFolderName)
                newFolderName = ""
            }
            Button("取消", role: .cancel) { newFolderName = "" }
        }
        .alert("重命名会话", isPresented: Binding(get: { renamingConv != nil }, set: { if !$0 { renamingConv = nil } })) {
            TextField("新标题", text: $renameText)
            Button("保存") {
                if let c = renamingConv { store.renameConversation(c.id, title: renameText) }
                renamingConv = nil
            }
            Button("取消", role: .cancel) { renamingConv = nil }
        }
        .alert("重命名工作区", isPresented: Binding(get: { renamingFolder != nil }, set: { if !$0 { renamingFolder = nil } })) {
            TextField("工作区名称", text: $renameFolderText)
            Button("保存") {
                if let f = renamingFolder { store.renameFolder(f.id, name: renameFolderText) }
                renamingFolder = nil
            }
            Button("取消", role: .cancel) { renamingFolder = nil }
        }
        .alert("删除会话", isPresented: Binding(get: { pendingDeleteConv != nil }, set: { if !$0 { pendingDeleteConv = nil } })) {
            Button("取消", role: .cancel) { pendingDeleteConv = nil }
            Button("删除", role: .destructive) {
                if let c = pendingDeleteConv { store.deleteConversation(c.id) }
                pendingDeleteConv = nil
            }
        } message: {
            if let c = pendingDeleteConv { Text("确定要删除「\(c.title)」吗？此操作无法撤销。") }
        }
    }

    // MARK: - Left Frosted Porcelain Drawer (1:1 Android Parity: collapsible search, sort, visible ⋮ menu, streaming ring)

    private var leftDrawerContent: some View {
        let dark = colorScheme == .dark
        let accentColor = Color(dsh: store.resolvedAccent(dark: dark).seedColor(dark: dark))
        let baseConvs = store.conversations.filter { conv in
            (showArchived ? true : !conv.isArchived) &&
            (searchQuery.isEmpty || conv.title.localizedCaseInsensitiveContains(searchQuery))
        }
        let filtered = baseConvs.sorted { a, b in
            if a.isPinned != b.isPinned { return a.isPinned }
            return sortByTitle
                ? a.title.localizedCaseInsensitiveCompare(b.title) == .orderedAscending
                : a.updatedAt > b.updatedAt
        }
        let sortedFolders = store.folders.sorted { a, b in
            if a.isPinned != b.isPinned { return a.isPinned }
            return a.createdAt < b.createdAt
        }

        return VStack(alignment: .leading, spacing: 12) {
            // Brand Header + Settings Gear
            HStack(spacing: 10) {
                Image("BrandLogo")
                    .resizable()
                    .scaledToFit()
                    .foregroundStyle(.primary)
                    .frame(width: 28, height: 28)
                VStack(alignment: .leading, spacing: 1) {
                    HStack(spacing: 5) {
                        Text("DSHarness").font(.headline.weight(.bold))
                        Text("GO")
                            .font(.caption2.weight(.black))
                            .foregroundStyle(.white)
                            .padding(.horizontal, 6)
                            .padding(.vertical, 2)
                            .background(RoundedRectangle(cornerRadius: 5).fill(dark ? accentColor : Color(hex: 0x111827)))
                    }
                    HStack(spacing: 4) {
                        Circle().fill(store.desktopCredential != nil ? Color.green : accentColor).frame(width: 6, height: 6)
                        Text(store.desktopCredential != nil ? store.t("电脑端已连接") : store.t("本地 API 模式"))
                            .font(.caption2)
                            .foregroundStyle(.secondary)
                    }
                }
                Spacer()
                DshGlassCircleButton(systemImage: "gearshape", theme: store.visualTheme, size: 36) {
                    showLeftDrawer = false
                    activeDestination = .settings
                }
                .accessibilityIdentifier("btn_settings")
            }

            // New Chat Button
            Button {
                store.createNewConversation()
                withAnimation(.snappy) { showLeftDrawer = false }
            } label: {
                Label(store.t("新建会话"), systemImage: "plus")
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(accentColor)
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 10)
                    .dshGlassCapsule(theme: store.visualTheme, intensity: store.glassIntensity, tint: accentColor)
            }
            .buttonStyle(.plain)
            .accessibilityIdentifier("btn_new_chat")

            // Exact 3 Android Drawer Tiles: 文件 / 插件 / 自动化 (adapts to FeatureTileIconStyle!)
            HStack(spacing: 8) {
                drawerTile(icon: "folder", label: store.t("文件"), tint: .blue) {
                    showLeftDrawer = false
                    activeDestination = .files
                }
                .accessibilityIdentifier("btn_drawer_files")
                drawerTile(icon: "puzzlepiece.extension", label: store.t("插件"), tint: .indigo) {
                    showLeftDrawer = false
                    activeDestination = .plugins
                }
                .accessibilityIdentifier("btn_drawer_plugins")
                drawerTile(icon: "clock", label: store.t("自动化"), tint: .orange) {
                    showLeftDrawer = false
                    activeDestination = .automation
                }
                .accessibilityIdentifier("btn_drawer_automation")
            }

            // Workspace Header with Collapsible Search Icon + Sort Menu + New Folder (matching Android 85b_audit_left_sidebar)
            HStack(spacing: 12) {
                Text(store.t("工作区")).font(.caption.weight(.semibold)).foregroundStyle(.secondary)
                Spacer()
                Button {
                    withAnimation(.snappy) {
                        showSearchField.toggle()
                        if !showSearchField { searchQuery = "" }
                    }
                } label: {
                    Image(systemName: showSearchField ? "xmark.circle.fill" : "magnifyingglass")
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(showSearchField ? accentColor : .secondary)
                }
                .buttonStyle(.plain)

                Menu {
                    Button { sortByTitle = false } label: {
                        Label("按最近活跃排序", systemImage: sortByTitle ? "" : "checkmark")
                    }
                    Button { sortByTitle = true } label: {
                        Label("按会话标题排序", systemImage: sortByTitle ? "checkmark" : "")
                    }
                    Divider()
                    Button { showArchived.toggle() } label: {
                        Label(showArchived ? "隐藏已归档会话" : "显示已归档会话", systemImage: "archivebox")
                    }
                } label: {
                    Image(systemName: "line.3.horizontal.decrease")
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(.secondary)
                }

                Button { showNewFolderAlert = true } label: {
                    Image(systemName: "folder.badge.plus").font(.caption.weight(.semibold)).foregroundStyle(.secondary)
                }
                .buttonStyle(.plain)
            }

            if showSearchField {
                TextField(store.t("搜索会话..."), text: $searchQuery)
                    .font(.caption)
                    .padding(.horizontal, 10)
                    .padding(.vertical, 7)
                    .background(RoundedRectangle(cornerRadius: 10).fill(Color.primary.opacity(0.06)))
                    .transition(.opacity.combined(with: .move(edge: .top)))
            }

            // Folders + Conversations
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 6) {
                    ForEach(sortedFolders) { folder in
                        let folderConvs = filtered.filter { $0.folderId == folder.id }
                        HStack(spacing: 6) {
                            Image(systemName: "folder").font(.caption2).foregroundStyle(.secondary)
                            Text(folder.name).font(.caption.weight(.semibold)).foregroundStyle(.secondary)
                            Spacer()
                            Button { store.togglePinFolder(folder.id) } label: {
                                Image(systemName: folder.isPinned ? "pin.fill" : "pin")
                                    .font(.caption2)
                                    .foregroundStyle(folder.isPinned ? AnyShapeStyle(accentColor) : AnyShapeStyle(.tertiary))
                            }
                            .buttonStyle(.plain)
                            Button {
                                renameFolderText = folder.name
                                renamingFolder = folder
                            } label: {
                                Image(systemName: "pencil").font(.caption2).foregroundStyle(.tertiary)
                            }
                            .buttonStyle(.plain)
                        }
                        .padding(.top, 4)
                        .contextMenu {
                            Button("重命名工作区") {
                                renameFolderText = folder.name
                                renamingFolder = folder
                            }
                            Button(folder.isPinned ? "取消置顶" : "置顶工作区") { store.togglePinFolder(folder.id) }
                            Button("删除工作区", role: .destructive) { store.deleteFolder(folder.id) }
                        }
                        ForEach(folderConvs) { conv in
                            conversationRow(conv, accentColor: accentColor, dark: dark)
                        }
                    }

                    let ungrouped = filtered.filter { $0.folderId == nil }
                    if !ungrouped.isEmpty {
                        HStack(spacing: 6) {
                            Image(systemName: "tray").font(.caption2).foregroundStyle(.secondary)
                            Text(store.t("未分组")).font(.caption.weight(.semibold)).foregroundStyle(.secondary)
                        }
                        .padding(.top, 2)
                        ForEach(ungrouped) { conv in
                            conversationRow(conv, accentColor: accentColor, dark: dark)
                        }
                    }
                }
            }

            // Bottom Card: 只有登录账号后才展示「连接电脑端 / 切回本地 API 模式」
            VStack(spacing: 0) {
                if store.accountCredential != nil {
                    if store.desktopCredential != nil {
                        Button {
                            store.disconnectDesktop()
                            store.showToast("已切回手机本地 API 模式")
                        } label: {
                            HStack(spacing: 10) {
                                Image(systemName: "iphone.radiowaves.left.and.right").foregroundStyle(accentColor)
                                Text(store.t("切回本地 API 模式"))
                                    .font(.subheadline.weight(.medium))
                                    .foregroundStyle(.primary)
                                Spacer()
                            }
                            .padding(11)
                            .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                        Divider().padding(.horizontal, 10)
                    }

                    Button {
                        showLeftDrawer = false
                        showDesktopConnect = true
                    } label: {
                        HStack(spacing: 10) {
                            Image(systemName: "link").foregroundStyle(store.desktopCredential != nil ? .green : accentColor)
                            Text(store.desktopCredential != nil ? store.t("电脑端已连接") : store.t("连接电脑端"))
                                .font(.subheadline.weight(.medium))
                                .foregroundStyle(.primary)
                            Spacer()
                            Image(systemName: "chevron.right").font(.caption).foregroundStyle(.tertiary)
                        }
                        .padding(11)
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)

                    Divider().padding(.horizontal, 10)
                }

                Button {
                    showLeftDrawer = false
                    activeDestination = .account
                } label: {
                    HStack(spacing: 10) {
                        #if canImport(UIKit)
                        if let data = store.accountAvatarData, let img = UIImage(data: data) {
                            Image(uiImage: img).resizable().scaledToFill().frame(width: 24, height: 24).clipShape(Circle())
                        } else {
                            Image(systemName: "person.circle.fill")
                                .font(.body)
                                .foregroundStyle(store.accountCredential != nil ? accentColor : .secondary)
                        }
                        #endif
                        VStack(alignment: .leading, spacing: 1) {
                            Text(store.accountCredential?.user?.nickname ?? store.accountCredential?.username ?? store.t("登录 / 注册"))
                                .font(.subheadline.weight(.medium))
                                .foregroundStyle(.primary)
                                .lineLimit(1)
                            if store.accountCredential == nil {
                                Text("登录后可连接电脑端")
                                    .font(.caption2)
                                    .foregroundStyle(.secondary)
                            }
                        }
                        Spacer()
                        Image(systemName: "chevron.right").font(.caption).foregroundStyle(.tertiary)
                    }
                    .padding(11)
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityIdentifier("btn_drawer_account")
            }
            .dshGlassCard(cornerRadius: 16, theme: store.visualTheme, intensity: store.glassIntensity, interactive: false)
        }
        .padding(16)
        .dshDrawerSurface(theme: store.visualTheme, cornerRadius: 28)
    }

    private func conversationRow(_ conv: ChatConversation, accentColor: Color, dark: Bool) -> some View {
        let selected = conv.id == store.activeConversation.id
        let isRunning = store.isStreaming && store.streamingConversationId == conv.id
        return HStack(spacing: 4) {
            Button {
                store.selectConversation(conv.id)
                withAnimation(.snappy) { showLeftDrawer = false }
            } label: {
                HStack(spacing: 8) {
                    if isRunning {
                        ProgressView().controlSize(.mini).tint(accentColor)
                    } else if conv.isPinned {
                        Image(systemName: "pin.fill").font(.caption2).foregroundStyle(accentColor)
                    } else {
                        Image(systemName: conv.isRemote ? "desktopcomputer" : "bubble.left")
                            .font(.caption)
                            .foregroundStyle(selected ? accentColor : .secondary)
                    }
                    Text(conv.title)
                        .font(.subheadline.weight(selected ? .semibold : .regular))
                        .foregroundStyle(.primary)
                        .lineLimit(1)
                    Spacer()
                }
                .padding(.vertical, 8)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)

            // Visible ⋮ action menu matching Android 85b_audit_left_sidebar
            Menu {
                Button(conv.isPinned ? "取消置顶" : "置顶会话", systemImage: "pin") { store.togglePinConversation(conv.id) }
                Button("重命名", systemImage: "pencil") {
                    renameText = conv.title
                    renamingConv = conv
                }
                Button("创建分支", systemImage: "arrow.triangle.branch") { store.branchConversation(conv.id) }
                Button(conv.isArchived ? "取消归档" : "归档", systemImage: "archivebox") { store.toggleArchiveConversation(conv.id) }
                if !store.folders.isEmpty {
                    Menu("移动到工作区") {
                        Button("未分组") { store.moveConversation(conv.id, toFolder: nil) }
                        ForEach(store.folders) { f in
                            Button(f.name) { store.moveConversation(conv.id, toFolder: f.id) }
                        }
                    }
                }
                Button("对话回放", systemImage: "play.circle") {
                    showLeftDrawer = false
                    store.activeReplayConversation = conv
                }
                Divider()
                Button("删除会话", systemImage: "trash", role: .destructive) { pendingDeleteConv = conv }
            } label: {
                Image(systemName: "ellipsis")
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .rotationEffect(.degrees(90))
                    .frame(width: 26, height: 28)
                    .contentShape(Rectangle())
            }
        }
        .padding(.horizontal, 10)
        .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(selected ? accentColor.opacity(dark ? 0.22 : 0.14) : .clear))
    }

    private func drawerTile(icon: String, label: String, tint: Color, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            VStack(spacing: 5) {
                Group {
                    switch store.featureTileIconStyle {
                    case .flatDuotone:
                        Image(systemName: icon).font(.body).foregroundStyle(tint)
                    case .minimalGeometric:
                        Image(systemName: icon).font(.body).foregroundStyle(.primary)
                    case .glassGradient:
                        Image(systemName: icon)
                            .font(.body)
                            .foregroundStyle(LinearGradient(colors: [tint, tint.opacity(0.55)], startPoint: .topLeading, endPoint: .bottomTrailing))
                    }
                }
                Text(label).font(.caption2.weight(.medium))
            }
            .foregroundStyle(.primary)
            .frame(maxWidth: .infinity)
            .padding(.vertical, 10)
            .dshGlassCard(cornerRadius: 14, theme: store.visualTheme, intensity: store.glassIntensity, interactive: true)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }

    // MARK: - 4-Tab Right Workbench Inspector (hides Plugins in Slim Mode, Dark Terminal Console, Per-Conversation Timeline)

    private var rightInspectorContent: some View {
        let dark = colorScheme == .dark
        let accentColor = Color(dsh: store.resolvedAccent(dark: dark).seedColor(dark: dark))

        return VStack(alignment: .leading, spacing: 14) {
            HStack {
                VStack(alignment: .leading, spacing: 1) {
                    Text(store.t("工作台")).font(.headline.weight(.bold))
                    Text(store.desktopCredential != nil ? "电脑端联机工作区" : "本机沙箱工作区")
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
                            Text(dark ? "切换浅色" : "切换深色")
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
                            Text(store.slimMode ? "极简已开" : "极简省电")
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
                    quietInspectorRow(icon: "paintpalette", tint: accentColor, title: "主题与液态玻璃", subtitle: store.visualTheme.displayName) {
                        showRightInspector = false
                        activeDestination = .theme
                    }
                    Divider().padding(.leading, 44)
                    quietInspectorRow(icon: "globe", tint: .blue, title: store.t("内置浏览器"), subtitle: "不跳外部 App 直接浏览网页") {
                        showRightInspector = false
                        store.activeBrowserURL = URL(string: "https://www.bing.com")
                    }
                    Divider().padding(.leading, 44)
                    quietInspectorRow(icon: "square.and.arrow.up", tint: .teal, title: "生成分享快照卡", subtitle: "多轮卡片 + 二维码 + 存相册") {
                        showRightInspector = false
                        store.activeShareConversation = store.activeConversation
                    }
                    Divider().padding(.leading, 44)
                    quietInspectorRow(icon: "play.circle", tint: .purple, title: "对话回放播放器", subtitle: "1X/2X/4X 过程回放") {
                        showRightInspector = false
                        store.activeReplayConversation = store.activeConversation
                    }
                    Divider().padding(.leading, 44)
                    quietInspectorRow(icon: "folder", tint: .orange, title: "工作区文件管理", subtitle: "查看代码、HTML、PDF 与媒体") {
                        showRightInspector = false
                        activeDestination = .files
                    }
                    Divider().padding(.leading, 44)
                    quietInspectorRow(icon: "square.and.arrow.down", tint: .indigo, title: "导入 DeepSeek 聊天", subtitle: "支持官方 conversations.json") {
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
                    termKeyBtn("粘贴") {
                        if let s = UIPasteboard.general.string { terminalInput += s }
                    }
                    #endif
                }
            }
            .fixedSize(horizontal: false, vertical: true)

            HStack(spacing: 6) {
                TextField("输入 ls / cd / grep / cat / help …", text: $terminalInput)
                    .font(.caption.monospaced())
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                    .padding(8)
                    .background(RoundedRectangle(cornerRadius: 10).fill(Color.primary.opacity(0.06)))
                    .accessibilityIdentifier("field_terminal_cmd")
                    .onSubmit { runDraftCommand() }
                Button("执行") { runDraftCommand() }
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
                    Text("当前会话尚未开始。发送问题或触发工具后，这里会按当前会话展示真实的提问、思考、工具调用、交付与回复竖轴时间线。")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .padding(14)
                        .dshGlassCard(cornerRadius: 16, theme: store.visualTheme, intensity: store.glassIntensity)
                } else {
                    ForEach(msgs) { msg in
                        if msg.role == .user {
                            timelineNode(color: accentColor, title: "用户提问", detail: String(msg.content.prefix(64)), meta: msg.createdAt.formatted(date: .omitted, time: .shortened))
                        } else {
                            if let r = msg.reasoning, !r.isEmpty {
                                timelineNode(color: .purple, title: "深度思考", detail: "思考过程约 \(r.count) 字", meta: msg.modelLabel ?? "")
                            }
                            ForEach(msg.toolCalls) { tool in
                                timelineNode(color: tool.succeeded ? .green : .red, title: "工具 · \(tool.name)", detail: tool.output, meta: "\(tool.durationMs) ms")
                            }
                            if !msg.deliveredFiles.isEmpty {
                                timelineNode(color: .teal, title: "交付产物", detail: msg.deliveredFiles.map(\.name).joined(separator: "、"), meta: "\(msg.deliveredFiles.count) 个文件")
                            }
                            let replyMeta: String = {
                                var parts: [String] = []
                                if let s = msg.durationSeconds { parts.append(String(format: "%.1fs", s)) }
                                if let t = msg.tokenCount { parts.append("\(t) tok") }
                                if msg.isInterrupted { parts.append("已中断") }
                                return parts.joined(separator: " · ")
                            }()
                            timelineNode(
                                color: msg.isInterrupted ? .orange : .blue,
                                title: msg.isInterrupted ? "已中断/失败" : "助手回复",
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
                        Text("DeepSeek 官方余额").font(.caption.weight(.bold))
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
                                Text("充值 \(item.toppedUpBalance) · 赠金 \(item.grantedBalance)")
                                    .font(.caption2)
                                    .foregroundStyle(.secondary)
                            }
                        }
                    } else {
                        Text("仅向 api.deepseek.com 官方接口查询（不外泄中转站密钥）")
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

                quietInspectorRow(icon: "puzzlepiece.extension", tint: accentColor, title: "打开插件广场与桌宠", subtitle: "发现、安装与安全模式") {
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
