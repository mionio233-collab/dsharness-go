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
                            if let data = store.accountAvatarData, let img = UIImage(data: data) {
                                Image(uiImage: img)
                                    .resizable()
                                    .scaledToFill()
                                    .frame(width: 48, height: 48)
                                    .clipShape(Circle())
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
                                Text(store.accountCredential?.user?.nickname ?? store.accountCredential?.username ?? store.t("登录 / 注册"))
                                    .font(.headline)
                                    .foregroundStyle(.primary)
                                Text(store.accountCredential != nil ? "已登录 · 点击管理我的电脑、资料与扫码审批" : "未登录 · 登录后可同账号中继连电脑")
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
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
                                tint: accentColor,
                                title: store.t("我的电脑"),
                                subtitle: store.accountCredential != nil ? "\(store.accountDevices.filter(\.isComputer).count) 台已绑定设备" : "请先登录账号后再连接电脑端"
                            )
                        }
                        .buttonStyle(.plain)

                        if store.accountCredential != nil {
                            Divider().padding(.leading, 56)

                            Button { showDesktopConnect = true } label: {
                                settingsRow(icon: "qrcode.viewfinder", tint: store.desktopCredential != nil ? .green : accentColor, title: store.t("局域网配对"), subtitle: store.desktopCredential?.origin ?? "扫码或粘贴配对链接，续聊桌面会话与问答卡片")
                            }
                            .buttonStyle(.plain)

                            Divider().padding(.leading, 56)

                            NavigationLink {
                                CurrentConnectionView().environment(store)
                            } label: {
                                settingsRow(icon: "link.circle.fill", tint: store.desktopCredential != nil ? .green : .secondary, title: store.t("当前连接"), subtitle: store.desktopCredential != nil ? "已连接：\(store.desktopCredential!.computerName ?? store.desktopCredential!.origin)" : store.t("本地 API 模式"))
                            }
                            .buttonStyle(.plain)

                            Divider().padding(.leading, 56)

                            NavigationLink {
                                DesktopFeaturesView().environment(store)
                            } label: {
                                settingsRow(icon: "puzzlepiece.fill", tint: .teal, title: store.t("电脑端插件与任务"), subtitle: store.desktopCredential != nil ? "已同步 \(store.desktopPlugins.count) 插件 · \(store.desktopAutomations.count) 任务" : "连接电脑后可查看与管理桌面插件和自动化")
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
                                    settingsRow(icon: "server.rack", tint: .indigo, title: store.t("电脑端模型供应商"), subtitle: "已同步 \(store.desktopProviders.count) 个桌面模型供应商")
                                }
                                .buttonStyle(.plain)

                                Divider().padding(.leading, 56)
                            }

                            NavigationLink {
                                LocalModelsView().environment(store)
                            } label: {
                                settingsRow(icon: "cpu.fill", tint: .blue, title: store.t("本地模型"), subtitle: "语言 · 视觉 · 生图 · 魔搭/HF 镜像断点下载与导入 GGUF")
                            }
                            .buttonStyle(.plain)

                            Divider().padding(.leading, 56)

                            NavigationLink {
                                MultimodalSettingsView().environment(store)
                            } label: {
                                settingsRow(icon: "photo.stack.fill", tint: .purple, title: store.t("多模态"), subtitle: "图片（\(store.multimodalSettings.image.source.labelZh)）· 音乐 · 视频")
                            }
                            .buttonStyle(.plain)
                        }
                        .dshGlassCard(cornerRadius: 20, theme: store.visualTheme, intensity: store.glassIntensity)

                        ForEach(store.providers) { provider in
                            providerRow(provider)
                        }

                        Button { showAddProvider = true } label: {
                            Label("添加手机端 API 供应商（Keychain 加密）", systemImage: "plus.circle.fill")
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
                        NavigationLink {
                            SystemCapabilitiesView().environment(store)
                        } label: {
                            settingsRow(icon: "iphone.gen3.radiowaves.left.and.right", tint: .indigo, title: store.t("手机能力、权限与 AI 技能"), subtitle: "Siri 快捷指令 · 系统权限 · 沙箱模式（\(store.permissionMode.labelZh)）· \(store.mobileSkills.count) 个 SKILL.md")
                        }
                        .buttonStyle(.plain)

                        Divider().padding(.leading, 56)

                        NavigationLink {
                            AutomationTasksView().environment(store)
                        } label: {
                            settingsRow(icon: "clock.badge.checkmark.fill", tint: .orange, title: store.t("自动化任务"), subtitle: "已配置 \(store.automationTasks.count) 个定时任务 · \(store.automationRuns.count) 条运行记录")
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
                            settingsRow(icon: "paintpalette.fill", tint: accentColor, title: store.t("主题与液态玻璃"), subtitle: "\(store.visualTheme.displayName) · \(store.glassIntensity.labelZh) · \(store.resolvedAccent(dark: dark).labelZh)")
                        }
                        .buttonStyle(.plain)

                        Divider().padding(.leading, 56)

                        NavigationLink {
                            PluginHubView().environment(store)
                        } label: {
                            settingsRow(icon: "puzzlepiece.extension.fill", tint: .indigo, title: store.t("插件广场"), subtitle: "已启用 \(store.enabledPluginIds.count) 个 · Deepy / 鲸娘桌宠与材质预设")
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
                            Picker("语言", selection: Binding(get: { store.languagePreference }, set: { store.setLanguagePreference($0) })) {
                                ForEach(AppLanguagePreference.allCases) { lang in
                                    Text(lang.label).tag(lang)
                                }
                            }
                            .pickerStyle(.menu)
                        }
                        .padding(14)

                        Divider().padding(.leading, 56)

                        Button { showDeepSeekImporter = true } label: {
                            settingsRow(icon: "square.and.arrow.down.fill", tint: .teal, title: store.t("导入 DeepSeek 聊天记录"), subtitle: "支持官方导出的 conversations.json")
                        }
                        .buttonStyle(.plain)
                    }
                    .dshGlassCard(cornerRadius: 20, theme: store.visualTheme, intensity: store.glassIntensity)

                    // 5. 关于与版本更新
                    sectionLabel(store.t("关于与更新"))
                    NavigationLink {
                        AboutUpdateView().environment(store)
                    } label: {
                        settingsRow(icon: "info.circle.fill", tint: accentColor, title: "关于 DSHarness Go", subtitle: "v\(store.currentAppVersionString) (\(store.currentBuildNumber)) · 检查 GitHub Releases 更新")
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
                        if store.activeProviderId == provider.id {
                            Text("当前")
                                .font(.caption2.weight(.semibold))
                                .foregroundStyle(accent)
                                .padding(.horizontal, 6)
                                .padding(.vertical, 1)
                                .background(Capsule().fill(accent.opacity(0.14)))
                        }
                    }
                    Text("\(host) · \(ModelNameFormatter.displayTitle(for: provider.selectedModel))")
                        .font(.caption2)
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                    Text(hasKey ? "✓ 已配置 API Key" : "未配置 API Key（点击填写）")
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
                            Label("已连接电脑端 DeepSeek Harness", systemImage: "checkmark.circle.fill")
                                .font(.headline)
                                .foregroundStyle(.green)
                            LabeledContent("主机地址", value: cred.origin)
                            LabeledContent("设备 ID", value: String(cred.deviceId.prefix(12)))
                            LabeledContent("CA 指纹", value: String(cred.instanceId.prefix(16)) + "…")
                            Divider()
                            Button("断开电脑连接并切回本地 API 模式", role: .destructive) {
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
                            Text("当前处于本地 API 模式").font(.headline)
                            Text("对话直接从手机访问你配置的 API 供应商，不经过电脑端。").font(.caption).foregroundStyle(.secondary).multilineTextAlignment(.center)
                            Button("连接电脑端") { showConnect = true }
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
        .navigationTitle("当前连接")
        .navigationBarTitleDisplayMode(.inline)
        .sheet(isPresented: $showConnect) { DesktopConnectSheet().environment(store) }
        .alert("断开电脑端连接？", isPresented: $confirmDisconnect) {
            Button("取消", role: .cancel) {}
            Button("确认断开", role: .destructive) { store.disconnectDesktop() }
        } message: {
            Text("断开后将清除本地保存的桌面配对凭证，并切回手机本地 API 模式。")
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
                        ContentUnavailableView("暂未读取到电脑端供应商", systemImage: "server.rack", description: Text("点击右上角刷新同步电脑端模型供应商列表。"))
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
                                Text("可用模型：\(p.models.joined(separator: ", "))")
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
        .navigationTitle("电脑端模型供应商")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                Button { Task { await store.refreshDesktopProviders() } } label: { Image(systemName: "arrow.clockwise") }
            }
        }
        .task { await store.refreshDesktopProviders() }
    }
}

// MARK: - Provider Editor Sheet (with Searchable Multi-Select Discovered Models, Anthropic Fix, Built-in Protection & Context Metadata)

struct ProviderEditorSheet: View {
    let existing: ApiProviderProfile?
    @Environment(AppStore.self) private var store
    @Environment(\.dismiss) private var dismiss

    @State private var name: String
    @State private var baseURL: String
    @State private var apiKey: String
    @State private var showApiKey = false
    @State private var protocolKind: ApiProtocolKind
    @State private var modelsText: String
    @State private var modelContextWindows: [String: Int]
    @State private var isDiscovering = false
    @State private var statusText: String?
    @State private var discoveredPickerModels: [String] = []
    @State private var selectedDiscovered: Set<String> = []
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
        _modelsText = State(initialValue: existing?.models.joined(separator: ", ") ?? "")
        _modelContextWindows = State(initialValue: existing?.modelContextWindows ?? [:])
    }

    var body: some View {
        NavigationStack {
            Form {
                if existing == nil {
                    Section("快速模板") {
                        ScrollView(.horizontal, showsIndicators: false) {
                            HStack(spacing: 8) {
                                ForEach(ApiProviderProfile.presetTemplates) { tpl in
                                    Button(tpl.name) {
                                        name = tpl.name
                                        baseURL = tpl.baseURL
                                        protocolKind = tpl.protocolKind
                                        modelsText = tpl.models.joined(separator: ", ")
                                    }
                                    .buttonStyle(.bordered)
                                    .controlSize(.small)
                                }
                            }
                        }
                    }
                }
                Section("接口配置") {
                    TextField("供应商名称（留空将自动按域名命名）", text: $name)
                        .accessibilityIdentifier("field_provider_name")
                    TextField("Base URL（如 https://api.deepseek.com/v1）", text: $baseURL)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                        .accessibilityIdentifier("field_provider_url")
                    Picker("协议类型", selection: $protocolKind) {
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
                        Button("粘贴") {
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
                    Text(keyLen > 0 ? "✓ 已填入 \(keyLen) 位 API Key（保存后本地持久化）" : "尚未填入 API Key")
                        .font(.caption2)
                        .foregroundStyle(keyLen > 0 ? Color.green : Color.orange)
                }
                Section("模型列表") {
                    TextField("逗号分隔模型 ID（支持多厂商模型混用）", text: $modelsText, axis: .vertical)
                        .lineLimit(2...5)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                    Button { Task { await discover() } } label: {
                        HStack(spacing: 8) {
                            if isDiscovering {
                                ProgressView().controlSize(.small)
                            } else {
                                Image(systemName: "sparkle.magnifyingglass")
                            }
                            Text(isDiscovering ? "正在探测可用模型…" : "自动探测 /models 可用模型")
                                .fontWeight(.medium)
                        }
                    }
                    .disabled(isDiscovering || baseURL.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                    if let statusText {
                        Text(statusText)
                            .font(.caption)
                            .foregroundStyle(statusText.hasPrefix("已发现") ? Color.green : Color.orange)
                    }
                }
                if let existing, !existing.isBuiltInDeepSeek {
                    Section {
                        Button("删除此供应商", role: .destructive) {
                            confirmDelete = true
                        }
                    }
                }
            }
            .navigationTitle(existing == nil ? "添加 API 供应商" : "编辑 \(existing!.name)")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) { Button("取消") { dismiss() } }
                ToolbarItem(placement: .topBarTrailing) {
                    Button("保存") { save() }
                        .bold()
                        .disabled(baseURL.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                        .accessibilityIdentifier("btn_save_provider")
                }
            }
            .alert("确认删除供应商？", isPresented: $confirmDelete) {
                Button("取消", role: .cancel) {}
                Button("删除", role: .destructive) {
                    if let existing {
                        store.deleteProvider(existing.id)
                        dismiss()
                    }
                }
            } message: {
                Text("删除后将同步移除保存在本地的对应 API Key。")
            }
            .sheet(isPresented: $showDiscoveredPicker) {
                discoveredModelPickerSheet
            }
        }
    }

    private var discoveredModelPickerSheet: some View {
        let q = discoveredSearch.trimmingCharacters(in: .whitespacesAndNewlines)
        let filtered = q.isEmpty ? discoveredPickerModels : discoveredPickerModels.filter { $0.localizedCaseInsensitiveContains(q) }
        return NavigationStack {
            List {
                ForEach(filtered, id: \.self) { mid in
                    let isSel = selectedDiscovered.contains(mid)
                    Button {
                        if isSel { selectedDiscovered.remove(mid) } else { selectedDiscovered.insert(mid) }
                    } label: {
                        HStack {
                            VendorIconView(brand: ModelVendorBrand.detect(modelId: mid, providerName: name), size: 18)
                            VStack(alignment: .leading, spacing: 2) {
                                Text(ModelNameFormatter.displayTitle(for: mid)).font(.subheadline.weight(.medium)).foregroundStyle(.primary)
                                Text(mid).font(.caption2.monospaced()).foregroundStyle(.secondary)
                            }
                            Spacer()
                            if let ctx = modelContextWindows[mid] {
                                Text(ApiProviderProfile.formatContextTokens(ctx))
                                    .font(.caption2)
                                    .foregroundStyle(.secondary)
                            }
                            Image(systemName: isSel ? "checkmark.circle.fill" : "circle")
                                .foregroundStyle(isSel ? Color(dsh: store.activeAccent.seed) : .secondary)
                        }
                    }
                    .buttonStyle(.plain)
                }
            }
            .searchable(text: $discoveredSearch, prompt: "搜索模型 ID…")
            .navigationTitle("勾选要添加的模型（\(selectedDiscovered.count)）")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    Button(selectedDiscovered.count == filtered.count ? "全不选" : "全选") {
                        if selectedDiscovered.count == filtered.count { selectedDiscovered.removeAll() }
                        else { selectedDiscovered.formUnion(filtered) }
                    }
                }
                ToolbarItem(placement: .topBarTrailing) {
                    Button("确认合并") {
                        let current = modelsText.split(separator: ",").map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }.filter { !$0.isEmpty }
                        var merged = current
                        for m in discoveredPickerModels where selectedDiscovered.contains(m) && !merged.contains(m) {
                            merged.append(m)
                        }
                        if !merged.isEmpty { modelsText = merged.joined(separator: ", ") }
                        showDiscoveredPicker = false
                    }
                    .bold()
                }
            }
        }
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
                if catalog.modelIds.count <= 8 {
                    modelsText = catalog.modelIds.joined(separator: ", ")
                } else {
                    discoveredPickerModels = catalog.modelIds
                    let existingSet = Set(modelsText.split(separator: ",").map { $0.trimmingCharacters(in: .whitespacesAndNewlines) })
                    selectedDiscovered = existingSet.intersection(catalog.modelIds)
                    if selectedDiscovered.isEmpty {
                        selectedDiscovered = Set(catalog.modelIds.prefix(6))
                    }
                    showDiscoveredPicker = true
                }
                statusText = "已发现 \(catalog.modelIds.count) 个模型（API Key 已校验）"
            } else {
                statusText = "接口返回空列表，请手动填写模型 ID"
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
            return "自定义 API"
        }()
        let parsedModels = modelsText.split(separator: ",").map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }.filter { !$0.isEmpty }
        let models = parsedModels.isEmpty ? ["deepseek-chat"] : parsedModels
        let selectedModel = existing.flatMap { models.contains($0.selectedModel) ? $0.selectedModel : nil } ?? models[0]
        let profile = ApiProviderProfile(
            id: existing?.id ?? UUID().uuidString,
            name: derivedName,
            baseURL: cleanURL,
            protocolKind: protocolKind,
            models: models,
            selectedModel: selectedModel,
            contextWindowLabel: existing?.contextWindowLabel ?? "128K 上下文",
            modelContextWindows: modelContextWindows
        )
        let saved = store.upsertProvider(profile, apiKey: apiKey)
        let hasKey = !apiKey.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        if saved {
            store.showToast(hasKey ? "已保存 \(derivedName)（✓ API Key 已就绪）" : "已保存 \(derivedName)（未填 Key）")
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
                        Text("独立第三方多模型 AI 工作台 · Apple Liquid Glass 原生体验")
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
                                    Text(store.updateCheckMessage ?? "点击检测 GitHub Releases 新版本与更新日志").font(.caption).foregroundStyle(.secondary)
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
                                Label("查看 \(rel.tagName) 更新日志与下载", systemImage: "sparkles")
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
                                Text("打开软件时自动检查更新").font(.subheadline.weight(.semibold))
                                Text("6 小时冷却期防打扰，发现新版自动弹出液态玻璃更新卡").font(.caption).foregroundStyle(.secondary)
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
                                Text("更新源仓库").foregroundStyle(.primary)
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
                                Text("内置浏览器查看").foregroundStyle(accentColor)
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
                                Text("官方网站").foregroundStyle(.primary)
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
                                Text("隐私政策").foregroundStyle(.primary)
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
                                Text("技术支持与帮助").foregroundStyle(.primary)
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
                                Text("意见反馈").foregroundStyle(.primary)
                                Spacer()
                                Text("contact@xmmgd.top").foregroundStyle(accentColor)
                            }
                            .padding(14)
                        }
                        .buttonStyle(.plain)
                    }
                    .font(.caption)
                    .dshGlassCard(cornerRadius: 20, theme: store.visualTheme, intensity: store.glassIntensity)

                    Text("免责声明：DSHarness Go 是由厦门梦更达科技（xmmgd.top）独立开发的第三方多模型 AI 工作台，兼容 DeepSeek、OpenAI、Anthropic 等标准 API，与 DeepSeek 官方无隶属、代理或背书关系。")
                        .font(.caption2)
                        .foregroundStyle(.secondary)
                        .padding(.horizontal, 6)
                }
                .padding(16)
            }
        }
        .navigationTitle("关于")
        .navigationBarTitleDisplayMode(.inline)
        .alert("修改更新源仓库（owner/repo）", isPresented: $showRepoEditor) {
            TextField("mionio233-collab/dsharness-go-src", text: $repoDraft)
            Button("取消", role: .cancel) {}
            Button("保存") { store.setUpdateRepo(repoDraft) }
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
                                Text("发现新版本 \(release.tagName)").font(.title3.weight(.bold))
                                Text("当前版本 v\(store.currentAppVersionString)").font(.caption).foregroundStyle(.secondary)
                            }
                            Spacer()
                        }

                        VStack(alignment: .leading, spacing: 8) {
                            Text("更新日志").font(.footnote.weight(.semibold)).foregroundStyle(.secondary)
                            Text(LocalizedStringKey(release.notes.isEmpty ? "包含稳定性改进与性能优化。" : release.notes))
                                .font(.subheadline)
                                .textSelection(.enabled)
                        }
                        .padding(16)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .dshGlassCard(cornerRadius: 18, theme: store.visualTheme, intensity: store.glassIntensity)

                        Button {
                            openURL(release.htmlURL)
                        } label: {
                            Label("前往 Releases / TestFlight 获取更新", systemImage: "arrow.down.circle.fill")
                                .font(.headline)
                                .foregroundStyle(.white)
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 13)
                                .background(Capsule().fill(accent))
                        }

                        Button("忽略此版本") {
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
            .navigationTitle("版本更新")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) { Button("稍后") { dismiss() } }
            }
        }
        .presentationDetents([.medium, .large])
    }
}
