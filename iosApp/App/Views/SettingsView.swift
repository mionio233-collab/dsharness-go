import DSHarnessCore
import SwiftUI
import UniformTypeIdentifiers
#if canImport(UIKit)
import UIKit
#endif

/// Full Android-parity Settings screen:
/// Account Card (with real avatar) → 连接（我的电脑 / 局域网配对 / 当前连接 / 电脑端插件与任务）
/// → 模型（电脑端模型供应商 / 本地模型 / 多模态 / 手机端 API 供应商）
/// → 能力与自动化 → 外观与生态 → 关于与更新（含 Markdown 更新日志弹窗与可点外链）
struct SettingsView: View {
    @Environment(AppStore.self) private var store
    @Environment(\.colorScheme) private var colorScheme
    @State private var showDesktopConnect = false
    @State private var showAddProvider = false
    @State private var editingProvider: ApiProviderProfile?
    @State private var showDeepSeekImporter = false

    var body: some View {
        let dark = colorScheme == .dark
        let accentColor = Color(dsh: store.resolvedAccent(dark: dark).seedColor(dark: dark))

        ZStack {
            DshAuroraBackdrop(theme: store.visualTheme, accent: store.resolvedAccent(dark: dark), pluginBackground: store.activePluginBackground)

            ScrollView {
                VStack(alignment: .leading, spacing: 18) {
                    // 0. Top Account Card
                    NavigationLink {
                        AccountView().environment(store)
                    } label: {
                        HStack(spacing: 14) {
                            #if canImport(UIKit)
                            if store.hasUsableAccountSession, let data = store.accountAvatarData {
                                DshCachedThumbnail(
                                    source: .data(data, cacheKey: MediaAssetCache.stableDataKey(prefix: "avatar", data: data)),
                                    maxPixelSize: 144
                                ) { img in
                                    Image(uiImage: img)
                                        .resizable()
                                        .scaledToFill()
                                        .frame(width: 48, height: 48)
                                        .clipShape(Circle())
                                } placeholder: {
                                    Circle()
                                        .fill(accentColor.opacity(0.18))
                                        .frame(width: 48, height: 48)
                                        .overlay(
                                            Image(systemName: "person.fill")
                                                .font(.title3)
                                                .foregroundStyle(accentColor)
                                        )
                                }
                            } else if store.accountAuthState == .expiredReauthRequired {
                                Circle()
                                    .fill(Color.orange.opacity(0.18))
                                    .frame(width: 48, height: 48)
                                    .overlay(
                                        Image(systemName: "exclamationmark.triangle.fill")
                                            .font(.title3)
                                            .foregroundStyle(.orange)
                                    )
                            } else {
                                Circle()
                                    .fill(accentColor.opacity(0.18))
                                    .frame(width: 48, height: 48)
                                    .overlay(
                                        Image(systemName: "person.fill")
                                            .font(.title3)
                                            .foregroundStyle(accentColor)
                                    )
                            }
                            #endif
                            VStack(alignment: .leading, spacing: 2) {
                                let titleText: String = {
                                    if store.hasUsableAccountSession {
                                        return store.accountCredential?.user?.nickname ?? store.accountCredential?.username ?? store.t("我的账号")
                                    }
                                    if store.accountAuthState == .expiredReauthRequired, let hint = store.expiredAccountDisplayHint {
                                        return "\(hint.nickname)（\(store.t("需重新登录"))）"
                                    }
                                    return store.t("登录 / 注册")
                                }()
                                let subtitleText: String = {
                                    switch store.accountAuthState {
                                    case .authenticated:
                                        return store.t("已登录 · 点击管理我的电脑、资料与扫码审批")
                                    case .restoring:
                                        return store.t("正在验证登录状态…")
                                    case .offlineUnverified:
                                        return store.t("离线待验证 · 网络恢复后将自动同步")
                                    case .expiredReauthRequired:
                                        return store.t("登录已过期，请重新登录")
                                    case .signedOut:
                                        return store.t("未登录 · 登录后可同账号中继连电脑")
                                    }
                                }()
                                Text(titleText)
                                    .font(.headline)
                                    .foregroundStyle(.primary)
                                Text(subtitleText)
                                    .font(.caption)
                                    .foregroundStyle(store.accountAuthState == .expiredReauthRequired ? .orange : .secondary)
                            }
                            Spacer()
                            Image(systemName: "chevron.right").font(.caption).foregroundStyle(.tertiary)
                        }
                        .padding(14)
                        .contentShape(Rectangle())
                        .dshGlassCard(cornerRadius: 20, theme: store.visualTheme, intensity: store.glassIntensity, interactive: true)
                    }
                    .buttonStyle(.plain)

                    // 1. 连接
                    sectionLabel(store.t("连接"))
                    VStack(spacing: 0) {
                        NavigationLink {
                            AccountView().environment(store)
                        } label: {
                            settingsRow(
                                icon: "laptopcomputer",
                                tint: store.accountAuthState == .expiredReauthRequired ? .orange : accentColor,
                                title: store.t("我的电脑"),
                                subtitle: store.hasUsableAccountSession
                                    ? String(format: store.t("%@ 台已绑定设备"), "\(store.accountDevices.filter(\.isComputer).count)")
                                    : (store.accountAuthState == .expiredReauthRequired ? store.t("登录已过期，请重新登录") : store.t("请先登录账号后再连接电脑端"))
                            )
                        }
                        .buttonStyle(.plain)

                        if store.hasUsableAccountSession {
                            Divider().padding(.leading, 56)

                            Button { showDesktopConnect = true } label: {
                                settingsRow(icon: "qrcode.viewfinder", tint: store.desktopCredential != nil ? .green : accentColor, title: store.t("局域网配对"), subtitle: store.desktopCredential?.origin ?? store.t("扫码或粘贴配对链接，续聊桌面会话与问答卡片"))
                            }
                            .buttonStyle(.plain)

                            Divider().padding(.leading, 56)

                            NavigationLink {
                                CurrentConnectionView().environment(store)
                            } label: {
                                settingsRow(icon: "link.circle.fill", tint: store.desktopCredential != nil ? .green : .secondary, title: store.t("当前连接"), subtitle: store.desktopCredential != nil ? String(format: store.t("已连接：%@"), "\(store.desktopCredential!.computerName ?? store.desktopCredential!.origin)") : store.t("本地 API 模式"))
                            }
                            .buttonStyle(.plain)

                            Divider().padding(.leading, 56)

                            NavigationLink {
                                DesktopFeaturesView().environment(store)
                            } label: {
                                settingsRow(icon: "puzzlepiece.fill", tint: .teal, title: store.t("电脑端插件与任务"), subtitle: store.desktopCredential != nil ? String(format: store.t("已同步 %@ 插件 · %@ 任务"), "\(store.desktopPlugins.count)", "\(store.desktopAutomations.count)") : store.t("连接电脑后可查看与管理桌面插件和自动化"))
                            }
                            .buttonStyle(.plain)
                        }
                    }
                    .dshGlassCard(cornerRadius: 20, theme: store.visualTheme, intensity: store.glassIntensity)

                    // 2. 模型
                    sectionLabel(store.t("模型"))
                    VStack(spacing: 10) {
                        VStack(spacing: 0) {
                            if store.desktopCredential != nil {
                                NavigationLink {
                                    DesktopProvidersView().environment(store)
                                } label: {
                                    settingsRow(icon: "server.rack", tint: .indigo, title: store.t("电脑端模型供应商"), subtitle: String(format: store.t("已同步 %@ 个桌面模型供应商"), "\(store.desktopProviders.count)"))
                                }
                                .buttonStyle(.plain)

                                Divider().padding(.leading, 56)
                            }

                            NavigationLink {
                                LocalModelsView().environment(store)
                            } label: {
                                settingsRow(icon: "cpu.fill", tint: .blue, title: store.t("本地模型"), subtitle: store.t("语言 · 视觉 · 生图 · 魔搭/HF 镜像断点下载与导入 GGUF"))
                            }
                            .buttonStyle(.plain)

                            Divider().padding(.leading, 56)

                            NavigationLink {
                                LiveVoiceSettingsView().environment(store)
                            } label: {
                                let activeVoice = store.liveVoiceSettings.activeVoice
                                let routeLabel = store.rankedLiveVoiceRoutes.isEmpty
                                    ? store.t("尚未配置模型")
                                    : "⚡ \(store.resolvedLiveVoiceRoute.displayTitle)"
                                settingsRow(
                                    icon: "waveform.and.mic",
                                    tint: .cyan,
                                    title: store.t("实时语音与音色"),
                                    subtitle: "\(activeVoice.name) · \(store.t(store.liveVoiceSettings.engine.shortLabelZh)) · \(routeLabel)"
                                )
                            }
                            .buttonStyle(.plain)

                            Divider().padding(.leading, 56)

                            NavigationLink {
                                MultimodalSettingsView().environment(store)
                            } label: {
                                settingsRow(icon: "photo.stack.fill", tint: .purple, title: store.t("多模态"), subtitle: String(format: store.t("图片（%@）· 音乐 · 视频"), "\(store.t(store.multimodalSettings.image.source.labelZh))"))
                            }
                            .buttonStyle(.plain)
                        }
                        .dshGlassCard(cornerRadius: 20, theme: store.visualTheme, intensity: store.glassIntensity)

                        ForEach(store.providers) { provider in
                            providerRow(provider)
                        }

                        Button { showAddProvider = true } label: {
                            Label(store.t("添加手机端 API 供应商（Keychain 加密）"), systemImage: "plus.circle.fill")
                                .font(.subheadline.weight(.semibold))
                                .foregroundStyle(accentColor)
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 12)
                                .dshGlassCard(cornerRadius: 16, theme: store.visualTheme, intensity: store.glassIntensity, interactive: true)
                        }
                        .buttonStyle(.plain)
                    }

                    // 3. 能力与自动化
                    sectionLabel(store.t("能力与自动化"))
                    VStack(spacing: 0) {
                        HStack(spacing: 12) {
                            Image(systemName: store.permissionMode == .readOnly ? "lock.shield.fill" : "checkmark.shield.fill")
                                .font(.system(size: 16, weight: .semibold))
                                .foregroundStyle(.white)
                                .frame(width: 34, height: 34)
                                .background(
                                    RoundedRectangle(cornerRadius: 9, style: .continuous)
                                        .fill(store.permissionMode == .readOnly ? Color.orange.gradient : accentColor.gradient)
                                )
                            VStack(alignment: .leading, spacing: 2) {
                                Text(store.t("工作区权限"))
                                    .font(.subheadline.weight(.semibold))
                                    .foregroundStyle(.primary)
                                Text(store.t(store.permissionMode.subtitleZh))
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                                    .lineLimit(2)
                            }
                            Spacer(minLength: 6)
                            Picker("", selection: Binding(get: { store.permissionMode }, set: { store.setPermissionMode($0) })) {
                                ForEach(LocalPermissionMode.allCases) { mode in
                                    Text(store.t(mode.labelZh)).tag(mode)
                                }
                            }
                            .labelsHidden()
                            .pickerStyle(.menu)
                            .tint(store.permissionMode == .readOnly ? .orange : accentColor)
                        }
                        .padding(.horizontal, 14)
                        .padding(.vertical, 12)

                        Divider().padding(.leading, 56)

                        NavigationLink {
                            SystemCapabilitiesView().environment(store)
                        } label: {
                            settingsRow(icon: "iphone.gen3.radiowaves.left.and.right", tint: .indigo, title: store.t("手机能力、权限与 AI 技能"), subtitle: String(format: store.t("Siri 快捷指令 · 系统权限 · 沙箱模式（%@）· %@ 个 SKILL.md"), "\(store.t(store.permissionMode.labelZh))", "\(store.mobileSkills.count)"))
                        }
                        .buttonStyle(.plain)

                        Divider().padding(.leading, 56)

                        NavigationLink {
                            AutomationTasksView().environment(store)
                        } label: {
                            settingsRow(icon: "clock.badge.checkmark.fill", tint: .orange, title: store.t("自动化任务"), subtitle: String(format: store.t("已配置 %@ 个定时任务 · %@ 条运行记录"), "\(store.automationTasks.count)", "\(store.automationRuns.count)"))
                        }
                        .buttonStyle(.plain)
                    }
                    .dshGlassCard(cornerRadius: 20, theme: store.visualTheme, intensity: store.glassIntensity)

                    // 4. 外观与生态
                    sectionLabel(store.t("外观与生态"))
                    VStack(spacing: 0) {
                        NavigationLink {
                            ThemeSettingsView().environment(store)
                        } label: {
                            settingsRow(icon: "paintpalette.fill", tint: accentColor, title: store.t("主题与液态玻璃"), subtitle: "\(store.t(store.visualTheme.displayName)) · \(store.t(store.glassIntensity.labelZh)) · \(store.t(store.resolvedAccent(dark: dark).labelZh))")
                        }
                        .buttonStyle(.plain)

                        Divider().padding(.leading, 56)

                        NavigationLink {
                            PluginHubView().environment(store)
                        } label: {
                            settingsRow(icon: "puzzlepiece.extension.fill", tint: .indigo, title: store.t("插件广场"), subtitle: String(format: store.t("已启用 %@ 个 · Deepy / 鲸娘桌宠与材质预设"), "\(store.enabledPluginIds.count)"))
                        }
                        .buttonStyle(.plain)

                        Divider().padding(.leading, 56)

                        HStack(spacing: 14) {
                            Image(systemName: "globe")
                                .font(.body.weight(.semibold))
                                .foregroundStyle(.cyan)
                                .frame(width: 34, height: 34)
                                .background(RoundedRectangle(cornerRadius: 10).fill(Color.cyan.opacity(0.14)))
                            Text(store.t("应用语言"))
                                .font(.subheadline.weight(.semibold))
                            Spacer()
                            Picker(store.t("应用语言"), selection: Binding(get: { store.languagePreference }, set: { store.setLanguagePreference($0) })) {
                                ForEach(AppLanguagePreference.allCases) { lang in
                                    Text(lang.displayName(in: store.languagePreference)).tag(lang)
                                }
                            }
                            .pickerStyle(.menu)
                        }
                        .padding(14)

                        Divider().padding(.leading, 56)

                        Button { showDeepSeekImporter = true } label: {
                            settingsRow(icon: "square.and.arrow.down.fill", tint: .teal, title: store.t("导入 DeepSeek 聊天记录"), subtitle: store.t("支持官方导出的 conversations.json"))
                        }
                        .buttonStyle(.plain)
                    }
                    .dshGlassCard(cornerRadius: 20, theme: store.visualTheme, intensity: store.glassIntensity)

                    // 5. 关于与版本更新
                    sectionLabel(store.t("关于与更新"))
                    NavigationLink {
                        AboutUpdateView().environment(store)
                    } label: {
                        settingsRow(icon: "info.circle.fill", tint: accentColor, title: store.t("关于 DSHarness Go"), subtitle: "v\(store.currentAppVersionString) (\(store.currentBuildNumber)) · \(store.t("检查版本更新"))")
                    }
                    .buttonStyle(.plain)
                    .dshGlassCard(cornerRadius: 20, theme: store.visualTheme, intensity: store.glassIntensity)
                }
                .padding(16)
            }
        }
        .navigationTitle(store.t("设置"))
        .navigationBarTitleDisplayMode(.inline)
        .sheet(isPresented: $showDesktopConnect) {
            DesktopConnectSheet().environment(store)
        }
        .sheet(isPresented: $showAddProvider) {
            ProviderEditorSheet(existing: nil, initialApiKey: "").environment(store)
        }
        .sheet(item: $editingProvider) { provider in
            ProviderEditorSheet(existing: provider, initialApiKey: store.loadApiKey(for: provider.id)).environment(store)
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

    private func sectionLabel(_ title: String) -> some View {
        Text(title)
            .font(.footnote.weight(.semibold))
            .foregroundStyle(.secondary)
            .padding(.horizontal, 4)
    }

    private func providerRow(_ provider: ApiProviderProfile) -> some View {
        let hasKey = store.hasApiKey(for: provider.id)
        let host = URL(string: provider.baseURL)?.host ?? provider.baseURL
        let providerBrand = ModelVendorBrand.detectProvider(name: provider.name, baseURL: provider.baseURL)
        let accent = Color(dsh: store.resolvedAccent(dark: colorScheme == .dark).seedColor(dark: colorScheme == .dark))
        return Button { editingProvider = provider } label: {
            HStack(spacing: 12) {
                if providerBrand == .generic {
                    Image(systemName: "sparkles")
                        .font(.system(size: 18, weight: .semibold))
                        .foregroundStyle(accent)
                        .frame(width: 22, height: 22)
                } else {
                    VendorIconView(brand: providerBrand, size: 22)
                }
                VStack(alignment: .leading, spacing: 2) {
                    HStack(spacing: 6) {
                        Text(provider.name).font(.subheadline.weight(.semibold)).foregroundStyle(.primary)
                        if store.activeSelectablePhoneModel?.provider.id == provider.id {
                            Text(store.t("当前"))
                                .font(.caption2.weight(.semibold))
                                .foregroundStyle(accent)
                                .padding(.horizontal, 6)
                                .padding(.vertical, 1)
                                .background(Capsule().fill(accent.opacity(0.14)))
                        }
                    }
                    Text(provider.selectedModel.isEmpty ? "\(host) · \(store.t("尚未拉取模型"))" : "\(host) · \(ModelNameFormatter.displayTitle(for: provider.selectedModel))")
                        .font(.caption2)
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                    Text(hasKey ? store.t("✓ 已配置 API Key") : store.t("未配置 API Key（点击填写）"))
                        .font(.caption)
                        .foregroundStyle(hasKey ? Color.green : Color.orange)
                }
                Spacer()
                Image(systemName: "chevron.right").font(.caption).foregroundStyle(.tertiary)
            }
            .padding(14)
            .contentShape(Rectangle())
            .dshGlassCard(cornerRadius: 18, theme: store.visualTheme, intensity: store.glassIntensity, interactive: true)
        }
        .buttonStyle(.plain)
    }

    private func settingsRow(icon: String, tint: Color, title: String, subtitle: String, showChevron: Bool = true) -> some View {
        HStack(spacing: 14) {
            Image(systemName: icon)
                .font(.body.weight(.semibold))
                .foregroundStyle(tint)
                .frame(width: 34, height: 34)
                .background(RoundedRectangle(cornerRadius: 10, style: .continuous).fill(tint.opacity(0.14)))
            VStack(alignment: .leading, spacing: 2) {
                Text(title).font(.subheadline.weight(.semibold)).foregroundStyle(.primary)
                Text(subtitle).font(.caption).foregroundStyle(.secondary).lineLimit(2)
            }
            Spacer()
            if showChevron {
                Image(systemName: "chevron.right").font(.caption.weight(.semibold)).foregroundStyle(.tertiary)
            }
        }
        .padding(14)
        .contentShape(Rectangle())
    }
}

// MARK: - Current Connection & Desktop Providers Subpages

private struct CurrentConnectionView: View {
    @Environment(AppStore.self) private var store
    @State private var confirmDisconnect = false
    @State private var showConnect = false

    var body: some View {
        ZStack {
            DshAuroraBackdrop(theme: store.visualTheme, accent: store.activeAccent)
            ScrollView {
                VStack(spacing: 16) {
                    if let cred = store.desktopCredential {
                        VStack(alignment: .leading, spacing: 10) {
                            Label(store.t("已连接电脑端 DeepSeek Harness"), systemImage: "checkmark.circle.fill")
                                .font(.headline)
                                .foregroundStyle(.green)
                            LabeledContent(store.t("主机地址"), value: cred.origin)
                            LabeledContent(store.t("设备 ID"), value: String(cred.deviceId.prefix(12)))
                            LabeledContent(store.t("CA 指纹"), value: String(cred.instanceId.prefix(16)) + "…")
                            Divider()
                            Button(store.t("断开电脑连接并切回本地 API 模式"), role: .destructive) {
                                confirmDisconnect = true
                            }
                            .buttonStyle(.bordered)
                        }
                        .font(.caption)
                        .padding(16)
                        .dshGlassCard(cornerRadius: 20, theme: store.visualTheme, intensity: store.glassIntensity)
                    } else {
                        VStack(spacing: 12) {
                            Image(systemName: "iphone").font(.largeTitle).foregroundStyle(Color(dsh: store.activeAccent.seed))
                            Text(store.t("当前处于本地 API 模式")).font(.headline)
                            Text(store.t("对话直接从手机访问你配置的 API 供应商，不经过电脑端。")).font(.caption).foregroundStyle(.secondary).multilineTextAlignment(.center)
                            Button(store.t("连接电脑端")) { showConnect = true }
                                .buttonStyle(.borderedProminent)
                        }
                        .padding(24)
                        .frame(maxWidth: .infinity)
                        .dshGlassCard(cornerRadius: 20, theme: store.visualTheme, intensity: store.glassIntensity)
                    }
                }
                .padding(16)
            }
        }
        .navigationTitle(store.t("当前连接"))
        .navigationBarTitleDisplayMode(.inline)
        .sheet(isPresented: $showConnect) { DesktopConnectSheet().environment(store) }
        .alert(store.t("断开电脑端连接？"), isPresented: $confirmDisconnect) {
            Button(store.t("取消"), role: .cancel) {}
            Button(store.t("确认断开"), role: .destructive) { store.disconnectDesktop() }
        } message: {
            Text(store.t("断开后将清除本地保存的桌面配对凭证，并切回手机本地 API 模式。"))
        }
    }
}

private struct DesktopProvidersView: View {
    @Environment(AppStore.self) private var store

    var body: some View {
        ZStack {
            DshAuroraBackdrop(theme: store.visualTheme, accent: store.activeAccent)
            ScrollView {
                LazyVStack(spacing: 10) {
                    if store.desktopProviders.isEmpty {
                        ContentUnavailableView(store.t("暂未读取到电脑端供应商"), systemImage: "server.rack", description: Text(store.t("点击右上角刷新同步电脑端模型供应商列表。")))
                            .padding(.top, 48)
                    } else {
                        ForEach(store.desktopProviders) { p in
                            VStack(alignment: .leading, spacing: 6) {
                                HStack {
                                    VendorIconView(brand: ModelVendorBrand.detectProvider(name: p.name, baseURL: p.baseURL), size: 20)
                                    Text(p.name).font(.subheadline.weight(.bold))
                                    Spacer()
                                    Text(p.protocolKind.label).font(.caption2).foregroundStyle(.secondary)
                                }
                                Text(p.baseURL).font(.caption2.monospaced()).foregroundStyle(.secondary)
                                Text(String(format: store.t("可用模型：%@"), "\(p.models.joined(separator: ", "))"))
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                                    .lineLimit(3)
                            }
                            .padding(14)
                            .dshGlassCard(cornerRadius: 18, theme: store.visualTheme, intensity: store.glassIntensity)
                        }
                    }
                }
                .padding(16)
            }
        }
        .navigationTitle(store.t("电脑端模型供应商"))
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                Button { Task { await store.refreshDesktopProviders() } } label: { Image(systemName: "arrow.clockwise") }
            }
        }
        .task { await store.refreshDesktopProviders() }
    }
}

// MARK: - Provider Editor Sheet (Visual Icon + Name Model List, Always-Selectable Discovery Picker, Vendor Filters & Context Metadata)

struct ProviderEditorSheet: View {
    let existing: ApiProviderProfile?
    @Environment(AppStore.self) private var store
    @Environment(\.dismiss) private var dismiss
    @Environment(\.colorScheme) private var colorScheme

    @State private var name: String
    @State private var baseURL: String
    @State private var apiKey: String
    @State private var showApiKey = false
    @State private var protocolKind: ApiProtocolKind
    @State private var configuredModels: [String]
    @State private var manualModelDraft = ""
    @State private var modelContextWindows: [String: Int]
    @State private var isDiscovering = false
    @State private var statusText: String?
    @State private var discoveredPickerModels: [String] = []
    @State private var selectedDiscovered: Set<String> = []
    @State private var selectedVendorFilter: ModelVendorBrand? = nil
    @State private var hideMediaModels = false
    @State private var discoveredSearch = ""
    @State private var showDiscoveredPicker = false
    @State private var confirmDelete = false

    init(existing: ApiProviderProfile?, initialApiKey: String = "") {
        self.existing = existing
        _name = State(initialValue: existing?.name ?? "")
        _baseURL = State(initialValue: existing?.baseURL ?? "")
        _apiKey = State(initialValue: initialApiKey)
        _showApiKey = State(initialValue: initialApiKey.isEmpty)
        _protocolKind = State(initialValue: existing?.protocolKind ?? .openAICompatible)
        _configuredModels = State(initialValue: existing?.models ?? [])
        _modelContextWindows = State(initialValue: existing?.modelContextWindows ?? [:])
    }

    private var accentColor: Color {
        Color(dsh: store.resolvedAccent(dark: colorScheme == .dark).seedColor(dark: colorScheme == .dark))
    }

    var body: some View {
        NavigationStack {
            Form {
                if existing == nil {
                    Section(store.t("快速模板")) {
                        ScrollView(.horizontal, showsIndicators: false) {
                            HStack(spacing: 8) {
                                ForEach(ApiProviderProfile.presetTemplates) { tpl in
                                    let brand = ModelVendorBrand.detectProvider(name: tpl.name, baseURL: tpl.baseURL)
                                    Button {
                                        name = tpl.name
                                        baseURL = tpl.baseURL
                                        protocolKind = tpl.protocolKind
                                        configuredModels = tpl.models
                                    } label: {
                                        HStack(spacing: 6) {
                                            VendorIconView(brand: brand, size: 15)
                                            Text(tpl.name)
                                        }
                                    }
                                    .buttonStyle(.bordered)
                                    .controlSize(.small)
                                }
                            }
                        }
                    }
                }
                Section(store.t("接口配置")) {
                    TextField(store.t("供应商名称（留空将自动按域名命名）"), text: $name)
                        .accessibilityIdentifier("field_provider_name")
                    TextField(store.t("Base URL（如 https://api.deepseek.com/v1）"), text: $baseURL)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                        .accessibilityIdentifier("field_provider_url")
                    Picker(store.t("协议类型"), selection: $protocolKind) {
                        ForEach(ApiProtocolKind.allCases) { kind in
                            Text(kind.label).tag(kind)
                        }
                    }
                    HStack(spacing: 8) {
                        Group {
                            if showApiKey {
                                TextField("API Key（sk-…）", text: $apiKey)
                            } else {
                                SecureField("API Key（sk-…）", text: $apiKey)
                            }
                        }
                        .textContentType(.none)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                        .accessibilityIdentifier("field_provider_apikey")

                        #if canImport(UIKit)
                        Button(store.t("粘贴")) {
                            if let clip = UIPasteboard.general.string?.trimmingCharacters(in: .whitespacesAndNewlines), !clip.isEmpty {
                                apiKey = clip
                                showApiKey = true
                            }
                        }
                        .buttonStyle(.bordered)
                        .controlSize(.mini)
                        #endif

                        Button {
                            showApiKey.toggle()
                        } label: {
                            Image(systemName: showApiKey ? "eye.slash" : "eye")
                                .foregroundStyle(.secondary)
                        }
                        .buttonStyle(.plain)
                    }
                    let keyLen = apiKey.trimmingCharacters(in: .whitespacesAndNewlines).count
                    Text(keyLen > 0 ? String(format: store.t("✓ 已填入 %@ 位 API Key（保存后本地持久化）"), "\(keyLen)") : store.t("尚未填入 API Key"))
                        .font(.caption2)
                        .foregroundStyle(keyLen > 0 ? Color.green : Color.orange)
                }

                // Auto-Discover Models Section (always opens interactive visual selector with icons & names)
                Section(store.t("自动探测模型")) {
                    Button { Task { await discover() } } label: {
                        HStack(spacing: 8) {
                            if isDiscovering {
                                ProgressView().controlSize(.small)
                            } else {
                                Image(systemName: "sparkle.magnifyingglass")
                                    .foregroundStyle(accentColor)
                            }
                            Text(isDiscovering ? store.t("正在探测可用模型…") : store.t("自动探测 /models 可用模型"))
                                .fontWeight(.medium)
                                .foregroundStyle(.primary)
                            Spacer()
                        }
                    }
                    .disabled(isDiscovering || baseURL.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                    .accessibilityIdentifier("btn_discover_models")

                    if !discoveredPickerModels.isEmpty {
                        Button {
                            selectedDiscovered = Set(configuredModels).intersection(discoveredPickerModels)
                            selectedVendorFilter = nil
                            showDiscoveredPicker = true
                        } label: {
                            HStack(spacing: 8) {
                                Image(systemName: "checklist")
                                    .foregroundStyle(accentColor)
                                Text("\(store.t("浏览已探测模型并选择加入"))（\(discoveredPickerModels.count)）")
                                    .font(.subheadline.weight(.medium))
                                    .foregroundStyle(accentColor)
                                Spacer()
                                Image(systemName: "chevron.right")
                                    .font(.caption)
                                    .foregroundStyle(.tertiary)
                            }
                        }
                        .accessibilityIdentifier("btn_open_discovered_picker")
                    }

                    if let statusText {
                        Text(statusText)
                            .font(.caption)
                            .foregroundStyle(statusText.hasPrefix(store.t("已发现")) ? Color.green : Color.orange)
                    }
                }

                // Visual Configured Models List (Vendor Icon + Display Name + Raw ID + Context + Remove)
                Section("\(store.t("已加入的模型"))（\(configuredModels.count)）") {
                    if configuredModels.isEmpty {
                        Text(store.t("暂未加入模型，可点击上方「自动探测」勾选或手动添加"))
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    } else {
                        ForEach(configuredModels, id: \.self) { mid in
                            let brand = ModelVendorBrand.detect(modelId: mid, providerName: name)
                            HStack(spacing: 11) {
                                VendorIconView(brand: brand, size: 22)
                                VStack(alignment: .leading, spacing: 2) {
                                    HStack(spacing: 6) {
                                        Text(ModelNameFormatter.catalogDisplayName(for: mid))
                                            .font(.subheadline.weight(.semibold))
                                            .foregroundStyle(.primary)
                                            .lineLimit(1)
                                        if let badge = ModelNameFormatter.dateBadge(for: mid) {
                                            Text(badge)
                                                .font(.caption2.weight(.semibold))
                                                .foregroundStyle(accentColor)
                                                .padding(.horizontal, 6)
                                                .padding(.vertical, 1)
                                                .background(Capsule().fill(accentColor.opacity(0.14)))
                                        }
                                    }
                                    HStack(spacing: 6) {
                                        Text(mid)
                                            .font(.caption2.monospaced())
                                            .foregroundStyle(.secondary)
                                            .lineLimit(1)
                                        if let ctx = modelContextWindows[mid] {
                                            Text("· \(ApiProviderProfile.formatContextTokens(ctx))")
                                                .font(.caption2)
                                                .foregroundStyle(.tertiary)
                                        }
                                    }
                                }
                                Spacer(minLength: 4)
                                Button {
                                    withAnimation(.snappy) {
                                        configuredModels.removeAll { $0 == mid }
                                    }
                                } label: {
                                    Image(systemName: "minus.circle.fill")
                                        .font(.body)
                                        .foregroundStyle(.secondary.opacity(0.75))
                                }
                                .buttonStyle(.plain)
                                .accessibilityLabel(store.t("移除"))
                            }
                            .padding(.vertical, 2)
                        }
                        .onDelete { offsets in
                            configuredModels.remove(atOffsets: offsets)
                        }
                    }

                    HStack(spacing: 8) {
                        TextField(store.t("手动添加模型 ID（支持逗号批量粘贴）"), text: $manualModelDraft)
                            .font(.subheadline)
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                            .onSubmit { addManualModels() }
                        Button {
                            addManualModels()
                        } label: {
                            Image(systemName: "plus.circle.fill")
                                .font(.title3)
                                .foregroundStyle(manualModelDraft.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? Color.secondary.opacity(0.4) : accentColor)
                        }
                        .buttonStyle(.plain)
                        .disabled(manualModelDraft.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                    }
                }

                if let existing, !existing.isBuiltInDeepSeek {
                    Section {
                        Button(store.t("删除此供应商"), role: .destructive) {
                            confirmDelete = true
                        }
                    }
                }
            }
            .navigationTitle(existing == nil ? store.t("添加 API 供应商") : String(format: store.t("编辑 %@"), "\(existing!.name)"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) { Button(store.t("取消")) { dismiss() } }
                ToolbarItem(placement: .topBarTrailing) {
                    Button(store.t("保存")) { save() }
                        .bold()
                        .disabled(baseURL.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                        .accessibilityIdentifier("btn_save_provider")
                }
            }
            .alert(store.t("确认删除供应商？"), isPresented: $confirmDelete) {
                Button(store.t("取消"), role: .cancel) {}
                Button(store.t("删除"), role: .destructive) {
                    if let existing {
                        store.deleteProvider(existing.id)
                        dismiss()
                    }
                }
            } message: {
                Text(store.t("删除后将同步移除保存在本地的对应 API Key。"))
            }
            .sheet(isPresented: $showDiscoveredPicker) {
                discoveredModelPickerSheet
            }
        }
    }

    private func addManualModels() {
        let parts = manualModelDraft
            .split(whereSeparator: { $0 == "," || $0 == "\n" || $0 == "，" })
            .map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
            .filter { !$0.isEmpty }
        guard !parts.isEmpty else { return }
        withAnimation(.snappy) {
            for mid in parts where !configuredModels.contains(mid) {
                configuredModels.append(mid)
            }
        }
        manualModelDraft = ""
    }

    private var discoveredModelPickerSheet: some View {
        let dark = colorScheme == .dark
        let q = discoveredSearch.trimmingCharacters(in: .whitespacesAndNewlines)
        let vendorCounts: [(brand: ModelVendorBrand, count: Int)] = {
            var map: [ModelVendorBrand: Int] = [:]
            for mid in discoveredPickerModels {
                let b = ModelVendorBrand.detect(modelId: mid, providerName: name)
                map[b, default: 0] += 1
            }
            return map.map { ($0.key, $0.value) }.sorted { a, b in
                if a.brand == .generic { return false }
                if b.brand == .generic { return true }
                return a.count != b.count ? a.count > b.count : a.brand.displayName < b.brand.displayName
            }
        }()
        let hasMediaModels = discoveredPickerModels.contains(where: ModelNameFormatter.isImageOrMediaModel)

        let filtered = discoveredPickerModels.filter { mid in
            if hideMediaModels && ModelNameFormatter.isImageOrMediaModel(mid) { return false }
            let brand = ModelVendorBrand.detect(modelId: mid, providerName: name)
            if let vf = selectedVendorFilter, brand != vf { return false }
            if q.isEmpty { return true }
            let display = ModelNameFormatter.catalogDisplayName(for: mid)
            return mid.localizedCaseInsensitiveContains(q)
                || display.localizedCaseInsensitiveContains(q)
                || brand.displayName.localizedCaseInsensitiveContains(q)
        }
        let allFilteredSelected = !filtered.isEmpty && filtered.allSatisfy { selectedDiscovered.contains($0) }
        let existingSet = Set(configuredModels)

        return NavigationStack {
            VStack(spacing: 0) {
                // Vendor Filter Strip + Quick Controls (when multiple vendors or media models exist)
                if vendorCounts.count > 1 || hasMediaModels {
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 8) {
                            Button {
                                withAnimation(.snappy) { selectedVendorFilter = nil }
                            } label: {
                                Text("\(store.t("全部")) (\(discoveredPickerModels.count))")
                                    .font(.caption.weight(selectedVendorFilter == nil ? .semibold : .regular))
                                    .foregroundStyle(selectedVendorFilter == nil ? .white : .primary)
                                    .padding(.horizontal, 12)
                                    .padding(.vertical, 6)
                                    .background(Capsule().fill(selectedVendorFilter == nil ? accentColor : Color.primary.opacity(dark ? 0.10 : 0.06)))
                            }
                            .buttonStyle(.plain)

                            if vendorCounts.count > 1 {
                                ForEach(vendorCounts, id: \.brand) { item in
                                    let sel = selectedVendorFilter == item.brand
                                    Button {
                                        withAnimation(.snappy) { selectedVendorFilter = sel ? nil : item.brand }
                                    } label: {
                                        HStack(spacing: 5) {
                                            VendorIconView(brand: item.brand, size: 14)
                                            Text("\(item.brand.displayName) (\(item.count))")
                                                .font(.caption.weight(sel ? .semibold : .regular))
                                                .foregroundStyle(sel ? .white : .primary)
                                        }
                                        .padding(.horizontal, 11)
                                        .padding(.vertical, 6)
                                        .background(Capsule().fill(sel ? accentColor : Color.primary.opacity(dark ? 0.10 : 0.06)))
                                    }
                                    .buttonStyle(.plain)
                                }
                            }

                            if hasMediaModels {
                                Button {
                                    withAnimation(.snappy) { hideMediaModels.toggle() }
                                } label: {
                                    Label(store.t("仅对话模型"), systemImage: hideMediaModels ? "checkmark.circle.fill" : "line.3.horizontal.decrease.circle")
                                        .font(.caption.weight(.medium))
                                        .foregroundStyle(hideMediaModels ? accentColor : .secondary)
                                        .padding(.horizontal, 11)
                                        .padding(.vertical, 6)
                                        .background(Capsule().fill(hideMediaModels ? accentColor.opacity(0.16) : Color.primary.opacity(dark ? 0.08 : 0.05)))
                                }
                                .buttonStyle(.plain)
                            }
                        }
                        .padding(.horizontal, 16)
                        .padding(.vertical, 10)
                    }
                    Divider()
                }

                List {
                    ForEach(filtered, id: \.self) { mid in
                        let isSel = selectedDiscovered.contains(mid)
                        let alreadyAdded = existingSet.contains(mid)
                        let brand = ModelVendorBrand.detect(modelId: mid, providerName: name)
                        let displayName = ModelNameFormatter.catalogDisplayName(for: mid)
                        Button {
                            #if canImport(UIKit)
                            UISelectionFeedbackGenerator().selectionChanged()
                            #endif
                            if isSel { selectedDiscovered.remove(mid) } else { selectedDiscovered.insert(mid) }
                        } label: {
                            HStack(spacing: 12) {
                                VendorIconView(brand: brand, size: 24)

                                VStack(alignment: .leading, spacing: 3) {
                                    HStack(spacing: 6) {
                                        Text(displayName)
                                            .font(.subheadline.weight(.semibold))
                                            .foregroundStyle(.primary)
                                            .lineLimit(1)
                                        if let badge = ModelNameFormatter.dateBadge(for: mid) {
                                            Text(badge)
                                                .font(.caption2.weight(.semibold))
                                                .foregroundStyle(accentColor)
                                                .padding(.horizontal, 6)
                                                .padding(.vertical, 1)
                                                .background(Capsule().fill(accentColor.opacity(dark ? 0.22 : 0.12)))
                                        }
                                        if alreadyAdded && isSel {
                                            Text(store.t("已加入"))
                                                .font(.system(size: 10, weight: .semibold))
                                                .foregroundStyle(.green)
                                                .padding(.horizontal, 5)
                                                .padding(.vertical, 1)
                                                .background(Capsule().fill(Color.green.opacity(0.14)))
                                        }
                                    }
                                    HStack(spacing: 6) {
                                        Text(mid)
                                            .font(.caption2.monospaced())
                                            .foregroundStyle(.secondary)
                                            .lineLimit(1)
                                        if let ctx = modelContextWindows[mid] {
                                            Text("· \(ApiProviderProfile.formatContextTokens(ctx))")
                                                .font(.caption2)
                                                .foregroundStyle(.tertiary)
                                        }
                                    }
                                }

                                Spacer(minLength: 6)

                                HStack(spacing: 4) {
                                    Image(systemName: isSel ? "checkmark.circle.fill" : "plus.circle")
                                        .font(.system(size: 15, weight: .semibold))
                                    Text(isSel ? store.t("已选") : store.t("加入"))
                                        .font(.caption.weight(.semibold))
                                }
                                .foregroundStyle(isSel ? .white : accentColor)
                                .padding(.horizontal, 10)
                                .padding(.vertical, 5)
                                .background(
                                    Capsule().fill(isSel ? accentColor : accentColor.opacity(dark ? 0.18 : 0.10))
                                )
                            }
                            .padding(.vertical, 4)
                            .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                    }
                }
                .listStyle(.plain)
            }
            .searchable(text: $discoveredSearch, prompt: store.t("搜索模型名称、厂商或 ID…"))
            .navigationTitle("\(store.t("选择要加入的模型"))（\(selectedDiscovered.count)/\(discoveredPickerModels.count)）")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    Button(allFilteredSelected ? store.t("取消全选") : store.t("全选")) {
                        if allFilteredSelected {
                            selectedDiscovered.subtract(filtered)
                        } else {
                            selectedDiscovered.formUnion(filtered)
                        }
                    }
                }
                ToolbarItem(placement: .topBarTrailing) {
                    Button("\(store.t("确认加入"))（\(selectedDiscovered.count)）") {
                        applySelectedDiscoveredModels()
                        showDiscoveredPicker = false
                    }
                    .bold()
                    .disabled(selectedDiscovered.isEmpty && configuredModels.isEmpty)
                    .accessibilityIdentifier("btn_confirm_discovered_models")
                }
            }
        }
    }

    private func applySelectedDiscoveredModels() {
        let probedSet = Set(discoveredPickerModels)
        // Keep manually entered models not in this probe, keep previously added probed models that remain checked,
        // and append any newly checked probed models in their discovered order.
        var next = configuredModels.filter { !probedSet.contains($0) || selectedDiscovered.contains($0) }
        for mid in discoveredPickerModels where selectedDiscovered.contains(mid) && !next.contains(mid) {
            next.append(mid)
        }
        configuredModels = next
    }

    private func discover() async {
        isDiscovering = true
        statusText = nil
        defer { isDiscovering = false }
        let cleanURL = baseURL.trimmingCharacters(in: .whitespacesAndNewlines)
        if name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty,
           let host = URL(string: cleanURL)?.host?.lowercased() {
            let parts = host.split(separator: ".").map(String.init)
            let derived = parts.count >= 3 ? parts[parts.count - 2] : (parts.first ?? host)
            if !derived.isEmpty { name = derived }
        }
        do {
            let catalog = try await store.chatClient.discoverModelsWithContext(baseURL: cleanURL, apiKey: apiKey, protocolKind: protocolKind)
            if !catalog.modelIds.isEmpty {
                for (k, v) in catalog.contextWindows { modelContextWindows[k] = v }
                if let existing, !apiKey.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                    store.saveApiKey(apiKey, for: existing.id)
                }
                discoveredPickerModels = catalog.modelIds
                let existingSet = Set(configuredModels)
                // Always pre-check models already added; for brand-new empty providers pre-check recommended chat models
                let alreadySelected = existingSet.intersection(catalog.modelIds)
                if !alreadySelected.isEmpty {
                    selectedDiscovered = alreadySelected
                } else {
                    let chatOnly = catalog.modelIds.filter { !ModelNameFormatter.isImageOrMediaModel($0) }
                    let seed = chatOnly.isEmpty ? catalog.modelIds : chatOnly
                    selectedDiscovered = Set(seed.prefix(min(seed.count, 4)))
                }
                selectedVendorFilter = nil
                discoveredSearch = ""
                statusText = String(format: store.t("已发现 %@ 个模型（请勾选要加入的模型）"), "\(catalog.modelIds.count)")
                showDiscoveredPicker = true
            } else {
                statusText = store.t("接口返回空列表，请手动填写模型 ID")
            }
        } catch {
            statusText = error.localizedDescription
        }
    }

    private func save() {
        let cleanURL = baseURL.trimmingCharacters(in: .whitespacesAndNewlines)
        let derivedName: String = {
            let trimmed = name.trimmingCharacters(in: .whitespacesAndNewlines)
            if !trimmed.isEmpty { return trimmed }
            if let host = URL(string: cleanURL)?.host?.lowercased() {
                let parts = host.split(separator: ".").map(String.init)
                let short = parts.count >= 3 ? parts[parts.count - 2] : (parts.first ?? host)
                if !short.isEmpty { return short }
            }
            return store.t("自定义 API")
        }()
        // Commit any unsubmitted draft model text before saving
        addManualModels()
        let models = configuredModels
        let selectedModel = existing.flatMap { models.contains($0.selectedModel) ? $0.selectedModel : nil } ?? models.first ?? ""
        let profile = ApiProviderProfile(
            id: existing?.id ?? UUID().uuidString,
            name: derivedName,
            baseURL: cleanURL,
            protocolKind: protocolKind,
            models: models,
            selectedModel: selectedModel,
            contextWindowLabel: existing?.contextWindowLabel ?? store.t("128K 上下文"),
            modelContextWindows: modelContextWindows
        )
        let saved = store.upsertProvider(profile, apiKey: apiKey)
        let hasKey = !apiKey.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        if saved {
            if hasKey && models.isEmpty {
                store.showToast(String(format: store.t("已保存 %@（请点击「自动拉取模型」或手动添加模型）"), "\(derivedName)"))
            } else {
                store.showToast(hasKey ? String(format: store.t("已保存 %@（✓ API Key 已就绪）"), "\(derivedName)") : String(format: store.t("已保存 %@（未填 Key）"), "\(derivedName)"))
            }
            dismiss()
        }
    }
}

// MARK: - About & Update View + Liquid Glass Update Sheet

struct AboutUpdateView: View {
    @Environment(AppStore.self) private var store
    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.openURL) private var openURL
    @State private var showRepoEditor = false
    @State private var repoDraft = ""

    var body: some View {
        let dark = colorScheme == .dark
        let accentColor = Color(dsh: store.resolvedAccent(dark: dark).seedColor(dark: dark))

        ZStack {
            DshAuroraBackdrop(theme: store.visualTheme, accent: store.resolvedAccent(dark: dark))

            ScrollView {
                VStack(spacing: 18) {
                    VStack(spacing: 12) {
                        ZStack {
                            RoundedRectangle(cornerRadius: 20, style: .continuous)
                                .fill(LinearGradient(colors: [Color(hex: 0x4B67B4), Color(hex: 0x2563EB)], startPoint: .topLeading, endPoint: .bottomTrailing))
                            Image("BrandLogo")
                                .resizable()
                                .scaledToFit()
                                .foregroundStyle(.white)
                                .padding(12)
                        }
                        .frame(width: 72, height: 72)
                        .shadow(color: Color(hex: 0x2563EB).opacity(0.28), radius: 12, y: 5)
                        Text("DSHarness Go").font(.title2.weight(.bold))
                        Text("v\(store.currentAppVersionString) (\(store.currentBuildNumber))")
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(accentColor)
                            .padding(.horizontal, 14)
                            .padding(.vertical, 5)
                            .background(Capsule().fill(accentColor.opacity(dark ? 0.24 : 0.14)))
                        Text(store.t("独立第三方多模型 AI 工作台 · Apple Liquid Glass 原生体验"))
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 24)
                    .dshGlassCard(cornerRadius: 24, theme: store.visualTheme, intensity: store.glassIntensity)

                    #if !APPSTORE
                    VStack(spacing: 0) {
                        Button {
                            Task { await store.checkForUpdates(silentIfLatest: false) }
                        } label: {
                            HStack(spacing: 14) {
                                Image(systemName: "arrow.down.circle.fill").font(.title3).foregroundStyle(accentColor)
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(store.t("检查版本更新")).font(.subheadline.weight(.semibold)).foregroundStyle(.primary)
                                    Text(store.updateCheckMessage ?? store.t("点击检测 GitHub Releases 新版本与更新日志")).font(.caption).foregroundStyle(.secondary)
                                }
                                Spacer()
                                if store.isCheckingUpdate { ProgressView() }
                                else { Image(systemName: "arrow.clockwise").foregroundStyle(.secondary) }
                            }
                            .padding(16)
                        }
                        .buttonStyle(.plain)

                        if let rel = store.latestRelease, rel.isUpdateAvailable {
                            Divider()
                            Button { store.showUpdateSheet = true } label: {
                                Label(String(format: store.t("查看 %@ 更新日志与下载"), "\(rel.tagName)"), systemImage: "sparkles")
                                    .font(.subheadline.weight(.semibold))
                                    .foregroundStyle(.white)
                                    .frame(maxWidth: .infinity)
                                    .padding(.vertical, 10)
                                    .background(Capsule().fill(accentColor))
                                    .padding(14)
                            }
                            .buttonStyle(.plain)
                        }

                        Divider()

                        Toggle(isOn: Binding(get: { store.autoCheckUpdates }, set: { store.setAutoCheckUpdates($0) })) {
                            VStack(alignment: .leading, spacing: 2) {
                                Text(store.t("打开软件时自动检查更新")).font(.subheadline.weight(.semibold))
                                Text(store.t("6 小时冷却期防打扰，发现新版自动弹出液态玻璃更新卡")).font(.caption).foregroundStyle(.secondary)
                            }
                        }
                        .padding(16)
                    }
                    .dshGlassCard(cornerRadius: 20, theme: store.visualTheme, intensity: store.glassIntensity)
                    #endif

                    VStack(spacing: 0) {
                        #if !APPSTORE
                        Button {
                            repoDraft = store.updateRepo
                            showRepoEditor = true
                        } label: {
                            HStack {
                                Text(store.t("更新源仓库")).foregroundStyle(.primary)
                                Spacer()
                                Text(store.updateRepo).foregroundStyle(.secondary).lineLimit(1)
                                Image(systemName: "pencil").font(.caption2).foregroundStyle(.tertiary)
                            }
                            .padding(14)
                        }
                        .buttonStyle(.plain)

                        Divider().padding(.horizontal, 14)

                        Button {
                            if let u = URL(string: "https://github.com/\(store.updateRepo)/releases") {
                                store.activeBrowserURL = u
                            }
                        } label: {
                            HStack {
                                Text("GitHub Releases").foregroundStyle(.primary)
                                Spacer()
                                Text(store.t("内置浏览器查看")).foregroundStyle(accentColor)
                                Image(systemName: "chevron.right").font(.caption2).foregroundStyle(.tertiary)
                            }
                            .padding(14)
                        }
                        .buttonStyle(.plain)

                        Divider().padding(.horizontal, 14)
                        #endif

                        Button {
                            store.activeBrowserURL = AppUpdateChecker.officialSiteURL
                        } label: {
                            HStack {
                                Text(store.t("官方网站")).foregroundStyle(.primary)
                                Spacer()
                                Text("dsharnessgo.top").foregroundStyle(accentColor)
                                Image(systemName: "chevron.right").font(.caption2).foregroundStyle(.tertiary)
                            }
                            .padding(14)
                        }
                        .buttonStyle(.plain)

                        Divider().padding(.horizontal, 14)

                        Button {
                            store.activeBrowserURL = AppUpdateChecker.privacyPolicyURL
                        } label: {
                            HStack {
                                Text(store.t("隐私政策")).foregroundStyle(.primary)
                                Spacer()
                                Text("dsharnessgo.top/privacy").foregroundStyle(accentColor)
                                Image(systemName: "chevron.right").font(.caption2).foregroundStyle(.tertiary)
                            }
                            .padding(14)
                        }
                        .buttonStyle(.plain)

                        Divider().padding(.horizontal, 14)

                        Button {
                            store.activeBrowserURL = AppUpdateChecker.supportURL
                        } label: {
                            HStack {
                                Text(store.t("技术支持与帮助")).foregroundStyle(.primary)
                                Spacer()
                                Text("dsharnessgo.top/support").foregroundStyle(accentColor)
                                Image(systemName: "chevron.right").font(.caption2).foregroundStyle(.tertiary)
                            }
                            .padding(14)
                        }
                        .buttonStyle(.plain)

                        Divider().padding(.horizontal, 14)

                        Button {
                            if let u = URL(string: "mailto:contact@xmmgd.top") {
                                openURL(u)
                            }
                        } label: {
                            HStack {
                                Text(store.t("意见反馈")).foregroundStyle(.primary)
                                Spacer()
                                Text("contact@xmmgd.top").foregroundStyle(accentColor)
                            }
                            .padding(14)
                        }
                        .buttonStyle(.plain)
                    }
                    .font(.caption)
                    .dshGlassCard(cornerRadius: 20, theme: store.visualTheme, intensity: store.glassIntensity)

                    Text(store.t("免责声明：DSHarness Go 是由厦门梦更达科技（xmmgd.top）独立开发的第三方多模型 AI 工作台，兼容 DeepSeek、OpenAI、Anthropic 等标准 API，与 DeepSeek 官方无隶属、代理或背书关系。"))
                        .font(.caption2)
                        .foregroundStyle(.secondary)
                        .padding(.horizontal, 6)
                }
                .padding(16)
            }
        }
        .navigationTitle(store.t("关于"))
        .navigationBarTitleDisplayMode(.inline)
        .alert(store.t("修改更新源仓库（owner/repo）"), isPresented: $showRepoEditor) {
            TextField("mionio233-collab/dsharness-go", text: $repoDraft)
            Button(store.t("取消"), role: .cancel) {}
            Button(store.t("保存")) { store.setUpdateRepo(repoDraft) }
        }
    }
}

/// Liquid Glass Update Dialog showing Markdown release notes, Ignore Version, and Release Page / TestFlight action.
struct AppUpdateGlassSheet: View {
    let release: AppReleaseInfo
    @Environment(AppStore.self) private var store
    @Environment(\.dismiss) private var dismiss
    @Environment(\.openURL) private var openURL

    var body: some View {
        let accent = Color(dsh: store.activeAccent.seed)
        NavigationStack {
            ZStack {
                DshAuroraBackdrop(theme: store.visualTheme, accent: store.activeAccent)
                ScrollView {
                    VStack(alignment: .leading, spacing: 16) {
                        HStack(spacing: 12) {
                            Image("BrandLogo")
                                .resizable()
                                .scaledToFit()
                                .frame(width: 40, height: 40)
                                .foregroundStyle(.white)
                                .padding(10)
                                .background(RoundedRectangle(cornerRadius: 14).fill(accent))
                            VStack(alignment: .leading, spacing: 2) {
                                Text(String(format: store.t("发现新版本 %@"), "\(release.tagName)")).font(.title3.weight(.bold))
                                Text(String(format: store.t("当前版本 v%@"), "\(store.currentAppVersionString)")).font(.caption).foregroundStyle(.secondary)
                            }
                            Spacer()
                        }

                        VStack(alignment: .leading, spacing: 8) {
                            Text(store.t("更新日志")).font(.footnote.weight(.semibold)).foregroundStyle(.secondary)
                            RichMarkdownView(
                                markdown: release.notes.isEmpty ? store.t("包含稳定性改进与性能优化。") : release.notes,
                                theme: store.visualTheme,
                                accentColor: accent,
                                compactSecondary: false,
                                onOpenLink: { openURL($0) }
                            )
                        }
                        .padding(16)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .dshGlassCard(cornerRadius: 18, theme: store.visualTheme, intensity: store.glassIntensity)

                        Button {
                            openURL(release.htmlURL)
                        } label: {
                            Label(store.t("前往 Releases / TestFlight 获取更新"), systemImage: "arrow.down.circle.fill")
                                .font(.headline)
                                .foregroundStyle(.white)
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 13)
                                .background(Capsule().fill(accent))
                        }

                        Button(store.t("忽略此版本")) {
                            store.ignoreUpdateTag(release.tagName)
                            dismiss()
                        }
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                        .frame(maxWidth: .infinity)
                    }
                    .padding(18)
                }
            }
            .navigationTitle(store.t("版本更新"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) { Button(store.t("稍后")) { dismiss() } }
            }
        }
        .presentationDetents([.medium, .large])
    }
}
