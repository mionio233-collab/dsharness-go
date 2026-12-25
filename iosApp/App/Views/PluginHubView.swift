import DSHarnessCore
import SwiftUI
import UniformTypeIdentifiers

struct PluginHubView: View {
    @Environment(AppStore.self) private var store
    @Environment(\.colorScheme) private var colorScheme
    @State private var selectedTab = 0
    @State private var searchQuery = ""
    @State private var selectedCategory = "全部"
    @State private var showFileImporter = false
    @State private var customJsonInput = ""
    @State private var installError: String?
    @State private var previewCache: [String: GoPlugin] = [:]
    @State private var installingIds: Set<String> = []
    @State private var inspectingCard: UnifiedMarketCard?

    private let categoryOptions = ["全部", "宠物", "液态玻璃", "背景", "主题", "思考", "技能"]

    var body: some View {
        let dark = colorScheme == .dark
        let accentColor = Color(dsh: store.activeAccent.seedColor(dark: dark))

        ZStack {
            DshAuroraBackdrop(theme: store.visualTheme, accent: store.activeAccent)

            VStack(spacing: 10) {
                Picker("", selection: $selectedTab) {
                    Text("发现").tag(0)
                    Text("已安装 (\(store.installedPlugins.count))").tag(1)
                    Text("导入 / 创作").tag(2)
                }
                .pickerStyle(.segmented)
                .padding(.horizontal, 16)

                if selectedTab == 0 {
                    // Search bar + category filter pills matching Android GoPluginHubScreen
                    VStack(spacing: 8) {
                        HStack(spacing: 8) {
                            Image(systemName: "magnifyingglass")
                                .font(.subheadline)
                                .foregroundStyle(.secondary)
                            TextField("搜索插件、功能或作者", text: $searchQuery)
                                .font(.subheadline)
                                .textInputAutocapitalization(.never)
                                .autocorrectionDisabled()
                            if !searchQuery.isEmpty {
                                Button { searchQuery = "" } label: {
                                    Image(systemName: "xmark.circle.fill")
                                        .font(.caption)
                                        .foregroundStyle(.secondary)
                                }
                                .buttonStyle(.plain)
                            }
                        }
                        .padding(.horizontal, 12)
                        .padding(.vertical, 9)
                        .dshGlassCapsule(theme: store.visualTheme, interactive: false)
                        .padding(.horizontal, 16)

                        ScrollView(.horizontal, showsIndicators: false) {
                            HStack(spacing: 8) {
                                ForEach(categoryOptions, id: \.self) { cat in
                                    let active = selectedCategory == cat
                                    Button {
                                        withAnimation(.snappy) { selectedCategory = cat }
                                    } label: {
                                        Text(cat)
                                            .font(.caption.weight(active ? .semibold : .medium))
                                            .foregroundStyle(active ? .white : .primary)
                                            .padding(.horizontal, 13)
                                            .padding(.vertical, 6)
                                            .background(
                                                Group {
                                                    if active {
                                                        Capsule().fill(accentColor)
                                                    } else {
                                                        Capsule().fill(Color.primary.opacity(dark ? 0.10 : 0.06))
                                                    }
                                                }
                                            )
                                    }
                                    .buttonStyle(.plain)
                                }
                            }
                            .padding(.horizontal, 16)
                        }
                        .fixedSize(horizontal: false, vertical: true)
                    }
                }

                ScrollView {
                    VStack(spacing: 14) {
                        if selectedTab == 0 {
                            discoverSection(accentColor: accentColor, dark: dark)
                        } else if selectedTab == 1 {
                            installedSection(accentColor: accentColor, dark: dark)
                        } else {
                            importSection(accentColor: accentColor)
                        }
                    }
                    .padding(.horizontal, 16)
                    .padding(.vertical, 8)
                }
            }
        }
        .navigationTitle("插件广场")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                Button {
                    Task { await store.refreshMarketplace() }
                } label: {
                    if store.isRefreshingMarketplace {
                        ProgressView().controlSize(.small)
                    } else {
                        Image(systemName: "arrow.clockwise")
                    }
                }
                .disabled(store.isRefreshingMarketplace)
            }
        }
        .task {
            await loadBundledMarketplacePreviews()
            if store.marketplaceEntries.isEmpty {
                await store.refreshMarketplace()
            }
            await preloadCommunityPreviews()
        }
        .onChange(of: store.marketplaceEntries.count) { _, _ in
            Task { await preloadCommunityPreviews() }
        }
        .sheet(item: $inspectingCard) { card in
            PluginDetailSheet(
                card: card,
                previewPlugin: card.builtInPlugin ?? previewCache[card.id],
                isInstalled: store.installedPlugins.contains(where: { $0.id == card.id }),
                isEnabled: store.enabledPluginIds.contains(card.id),
                isInstalling: installingIds.contains(card.id),
                onToggleOrInstall: { handlePrimaryAction(for: card) }
            )
            .environment(store)
        }
        .fileImporter(isPresented: $showFileImporter, allowedContentTypes: [.json]) { result in
            if case let .success(url) = result, url.startAccessingSecurityScopedResource() {
                defer { url.stopAccessingSecurityScopedResource() }
                if let text = try? String(contentsOf: url, encoding: .utf8) {
                    do {
                        try store.installPluginJSON(text)
                        installError = nil
                        selectedTab = 1
                    } catch {
                        installError = error.localizedDescription
                    }
                }
            }
        }
    }

    // MARK: - Unified Deduplicated Discovery Cards

    private var unifiedDiscoveryCards: [UnifiedMarketCard] {
        var byId: [String: UnifiedMarketCard] = [:]

        // 1. Seed installed plugins first (offline-available with immediate rich previews)
        for plugin in store.installedPlugins {
            byId[plugin.id] = UnifiedMarketCard(
                id: plugin.id,
                name: plugin.name,
                author: plugin.author,
                description: plugin.description ?? "",
                version: plugin.effectiveVersion,
                schemaVersion: plugin.effectiveSchemaVersion,
                categoriesZh: Self.categoriesZh(from: plugin),
                isBuiltIn: true,
                downloadURL: nil,
                builtInPlugin: plugin
            )
        }

        // 1.5 Seed all bundled offline Marketplace packs (real artwork, sprites & thinking animations!)
        for plugin in previewCache.values where byId[plugin.id] == nil {
            byId[plugin.id] = UnifiedMarketCard(
                id: plugin.id,
                name: plugin.name,
                author: plugin.author,
                description: plugin.description ?? "",
                version: plugin.effectiveVersion,
                schemaVersion: plugin.effectiveSchemaVersion,
                categoriesZh: Self.categoriesZh(from: plugin),
                isBuiltIn: true,
                downloadURL: nil,
                builtInPlugin: plugin
            )
        }

        // 2. Merge remote marketplace entries (avoiding duplicates like Deepy / Whale Girl / Liquid Aurora)
        let retired: Set<String> = ["go.sample.cat", "go.sample.mist", "go.sample.forest"]
        for entry in store.marketplaceEntries where !retired.contains(entry.id) {
            if var existing = byId[entry.id] {
                if let url = entry.url { existing.downloadURL = url }
                if let sha = entry.sha256 { existing.sha256 = sha }
                byId[entry.id] = existing
            } else {
                let cats = Self.categoriesZh(fromRaw: entry.categories ?? [])
                byId[entry.id] = UnifiedMarketCard(
                    id: entry.id,
                    name: entry.name,
                    author: entry.author,
                    description: entry.description ?? "",
                    version: entry.version ?? 1,
                    schemaVersion: entry.schemaVersion ?? 1,
                    categoriesZh: cats,
                    isBuiltIn: false,
                    downloadURL: entry.url,
                    sha256: entry.sha256,
                    builtInPlugin: nil
                )
            }
        }

        // Sort: Built-in featured pets first -> Liquid Glass v2 -> Community Pets -> Themes/Backgrounds/Thinking
        let priority: (UnifiedMarketCard) -> (Int, String) = { card in
            if card.builtInPlugin?.pet?.packAsset != nil { return (0, card.id) }
            if card.categoriesZh.contains("液态玻璃") { return (1, card.id) }
            if card.categoriesZh.contains("宠物") { return (2, card.id) }
            if card.categoriesZh.contains("思考") { return (3, card.id) }
            return (4, card.name)
        }

        let q = searchQuery.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        return byId.values
            .filter { card in
                let catMatch = selectedCategory == "全部" || card.categoriesZh.contains(selectedCategory)
                let qMatch = q.isEmpty
                    || card.name.lowercased().contains(q)
                    || card.author.lowercased().contains(q)
                    || card.description.lowercased().contains(q)
                    || card.categoriesZh.contains(where: { $0.lowercased().contains(q) })
                return catMatch && qMatch
            }
            .sorted { priority($0) < priority($1) }
    }

    @ViewBuilder
    private func discoverSection(accentColor: Color, dark: Bool) -> some View {
        let cards = unifiedDiscoveryCards
        if cards.isEmpty {
            ContentUnavailableView(
                "没有找到匹配的插件",
                systemImage: "puzzlepiece.extension",
                description: Text("试试切换其他分类或清空搜索词。")
            )
            .padding(.top, 36)
        } else {
            ForEach(cards) { card in
                unifiedPluginCard(card, accentColor: accentColor, dark: dark)
            }
        }
    }

    private func unifiedPluginCard(_ card: UnifiedMarketCard, accentColor: Color, dark: Bool) -> some View {
        let installed = store.installedPlugins.contains(where: { $0.id == card.id })
        let enabled = store.enabledPluginIds.contains(card.id)
        let installing = installingIds.contains(card.id)
        let resolvedPlugin = card.builtInPlugin ?? previewCache[card.id]

        return VStack(alignment: .leading, spacing: 12) {
            // Unified Top Visual Preview Stage (EVERY card gets a cohesive showcase banner!)
            UnifiedPluginPreviewBanner(
                card: card,
                plugin: resolvedPlugin,
                accentColor: accentColor,
                theme: store.visualTheme,
                dark: dark
            )

            // Unified Header + Action Row
            HStack(alignment: .center, spacing: 10) {
                VStack(alignment: .leading, spacing: 3) {
                    HStack(spacing: 6) {
                        Text(card.name)
                            .font(.headline.weight(.bold))
                            .foregroundStyle(.primary)
                            .lineLimit(1)
                        Text("v\(card.version)")
                            .font(.caption2.weight(.semibold))
                            .padding(.horizontal, 7)
                            .padding(.vertical, 2)
                            .background(Capsule().fill(accentColor.opacity(0.15)))
                            .foregroundStyle(accentColor)
                        if card.schemaVersion >= 2 {
                            Text("Schema v2")
                                .font(.system(size: 9, weight: .semibold))
                                .padding(.horizontal, 6)
                                .padding(.vertical, 2)
                                .background(Capsule().fill(Color.purple.opacity(0.14)))
                                .foregroundStyle(.purple)
                        }
                    }
                    Text(card.author)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                }

                Spacer(minLength: 6)

                Button {
                    handlePrimaryAction(for: card)
                } label: {
                    Group {
                        if installing {
                            ProgressView()
                                .controlSize(.mini)
                                .tint(.white)
                                .padding(.horizontal, 12)
                        } else {
                            Text(primaryButtonTitle(card: card, installed: installed, enabled: enabled))
                                .font(.caption.weight(.semibold))
                        }
                    }
                    .foregroundStyle(installed && !enabled ? accentColor : .white)
                    .padding(.horizontal, 14)
                    .padding(.vertical, 7)
                    .background(
                        Capsule().fill(
                            enabled ? Color.green :
                            (installed ? accentColor.opacity(0.16) : accentColor)
                        )
                    )
                }
                .buttonStyle(.plain)
                .disabled(installing)
            }

            if !card.description.isEmpty {
                Text(card.description)
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .lineLimit(3)
            }

            // Unified Footer Metadata Line (clean, ZERO dangling separator dots!)
            HStack(spacing: 6) {
                let parts = [card.isBuiltIn ? "内置 · 离线可用" : "社区插件"] + card.categoriesZh
                Text(parts.joined(separator: " · "))
                    .font(.caption2)
                    .foregroundStyle(.tertiary)
                    .lineLimit(1)
                Spacer()
                Text("查看详情")
                    .font(.caption2.weight(.medium))
                    .foregroundStyle(accentColor.opacity(0.85))
                Image(systemName: "chevron.right")
                    .font(.system(size: 9, weight: .semibold))
                    .foregroundStyle(accentColor.opacity(0.75))
            }
        }
        .padding(14)
        .contentShape(Rectangle())
        .dshGlassCard(cornerRadius: 22, theme: store.visualTheme)
        .onTapGesture {
            inspectingCard = card
        }
    }

    private func primaryButtonTitle(card: UnifiedMarketCard, installed: Bool, enabled: Bool) -> String {
        if enabled { return "已启用" }
        if installed {
            return card.categoriesZh.contains("宠物") ? "启用桌宠" : "启用"
        }
        return "安装"
    }

    private func handlePrimaryAction(for card: UnifiedMarketCard) {
        if store.installedPlugins.contains(where: { $0.id == card.id }) {
            withAnimation(.snappy) { store.togglePlugin(card.id) }
            return
        }
        // Instant offline install if bundled or already cached in previewCache!
        if let localPlugin = card.builtInPlugin ?? previewCache[card.id],
           let data = try? JSONEncoder().encode(localPlugin),
           let text = String(data: data, encoding: .utf8) {
            do {
                try store.installPluginJSON(text)
                return
            } catch {
                store.showToast("安装失败：\(error.localizedDescription)")
                return
            }
        }
        guard let urlStr = card.downloadURL else { return }
        installingIds.insert(card.id)
        Task {
            defer { installingIds.remove(card.id) }
            do {
                let downloaded = try await GoPluginMarketplace.downloadPlugin(from: urlStr, expectedSHA256: card.sha256)
                previewCache[card.id] = downloaded
                let data = try JSONEncoder().encode(downloaded)
                if let text = String(data: data, encoding: .utf8) {
                    try store.installPluginJSON(text)
                }
            } catch {
                store.showToast("安装失败：\(error.localizedDescription)")
            }
        }
    }

    private func loadBundledMarketplacePreviews() async {
        guard previewCache.isEmpty else { return }
        let urls = Bundle.main.urls(forResourcesWithExtension: "json", subdirectory: "Marketplace") ?? []
        guard !urls.isEmpty else { return }
        let decoded: [GoPlugin] = await Task.detached(priority: .userInitiated) {
            urls.compactMap { url in
                guard let text = try? String(contentsOf: url, encoding: .utf8) else { return nil }
                return try? GoPluginCodec.decode(text)
            }
        }.value
        for plugin in decoded {
            previewCache[plugin.id] = plugin
        }
    }

    private func preloadCommunityPreviews() async {
        let targets: [(String, String)] = store.marketplaceEntries.compactMap { entry in
            guard previewCache[entry.id] == nil,
                  !store.installedPlugins.contains(where: { $0.id == entry.id }),
                  let urlStr = entry.url else { return nil }
            return (entry.id, urlStr)
        }
        guard !targets.isEmpty else { return }
        await withTaskGroup(of: (String, GoPlugin?).self) { group in
            for (id, urlStr) in targets {
                group.addTask {
                    let plugin = try? await GoPluginMarketplace.downloadPlugin(from: urlStr)
                    return (id, plugin)
                }
            }
            for await (id, plugin) in group {
                if let plugin {
                    previewCache[id] = plugin
                }
            }
        }
    }

    private static func categoriesZh(from plugin: GoPlugin) -> [String] {
        var list: [String] = []
        if plugin.glassPreset != nil { list.append("液态玻璃") }
        if plugin.pet != nil { list.append("宠物") }
        if plugin.background != nil { list.append("背景") }
        if plugin.theme != nil { list.append("主题") }
        if plugin.thinking != nil { list.append("思考") }
        if plugin.instructions != nil { list.append("技能") }
        return list
    }

    private static func categoriesZh(fromRaw raw: [String]) -> [String] {
        let map: [String: String] = [
            "glass": "液态玻璃",
            "pet": "宠物",
            "background": "背景",
            "theme": "主题",
            "thinking": "思考",
            "skill": "技能",
        ]
        return raw.compactMap { map[$0.lowercased()] }
    }

    // MARK: - Installed Tab

    @ViewBuilder
    private func installedSection(accentColor: Color, dark: Bool) -> some View {
        Toggle(isOn: Binding(get: { store.pluginSafeMode }, set: { store.setPluginSafeMode($0) })) {
            VStack(alignment: .leading, spacing: 2) {
                Text("安全模式（Safe Mode）")
                    .font(.subheadline.weight(.semibold))
                Text("一键暂挂全部已启用插件的样式与指令注入，便于排错")
                    .font(.caption2)
                    .foregroundStyle(.secondary)
            }
        }
        .padding(14)
        .dshGlassCard(cornerRadius: 18, theme: store.visualTheme, intensity: store.glassIntensity)

        ForEach(store.installedPlugins) { plugin in
            let enabled = store.enabledPluginIds.contains(plugin.id)
            HStack(spacing: 12) {
                if let pack = plugin.pet?.packAsset {
                    PixelSpriteAnimatorView(packAsset: pack, spriteName: "idle", size: 42)
                        .frame(width: 48, height: 48)
                        .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(Color(hex: 0x1A1F2B)))
                } else {
                    Image(systemName: plugin.glassPreset != nil ? "sparkles" : (plugin.background != nil ? "photo.fill" : "puzzlepiece.extension.fill"))
                        .font(.title3)
                        .foregroundStyle(accentColor)
                        .frame(width: 48, height: 48)
                        .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(accentColor.opacity(dark ? 0.22 : 0.12)))
                }
                VStack(alignment: .leading, spacing: 3) {
                    HStack(spacing: 6) {
                        Text(plugin.name)
                            .font(.subheadline.weight(.bold))
                            .lineLimit(1)
                        Text("v\(plugin.effectiveVersion)")
                            .font(.caption2.weight(.semibold))
                            .foregroundStyle(accentColor)
                            .padding(.horizontal, 6)
                            .padding(.vertical, 1)
                            .background(Capsule().fill(accentColor.opacity(0.14)))
                        if plugin.effectiveSchemaVersion >= 2 {
                            Text("Schema v2")
                                .font(.system(size: 9, weight: .semibold))
                                .foregroundStyle(.purple)
                                .padding(.horizontal, 5)
                                .padding(.vertical, 1)
                                .background(Capsule().fill(Color.purple.opacity(0.14)))
                        }
                    }
                    Text(plugin.capabilities.joined(separator: " · "))
                        .font(.caption2.weight(.medium))
                        .foregroundStyle(accentColor)
                    if let desc = plugin.description {
                        Text(desc)
                            .font(.caption)
                            .foregroundStyle(.secondary)
                            .lineLimit(2)
                    }
                }
                Spacer()
                Toggle("", isOn: Binding(get: { enabled }, set: { _ in store.togglePlugin(plugin.id) }))
                    .labelsHidden()
                    .tint(accentColor)
            }
            .padding(14)
            .dshGlassCard(cornerRadius: 18, theme: store.visualTheme, intensity: store.glassIntensity)
            .contextMenu {
                Button("复制插件 JSON", systemImage: "doc.on.doc") {
                    if let d = try? JSONEncoder().encode(plugin), let s = String(data: d, encoding: .utf8) {
                        UIPasteboard.general.string = s
                        store.showToast("已复制「\(plugin.name)」JSON")
                    }
                }
                Button("卸载插件", role: .destructive) {
                    store.uninstallPlugin(plugin.id)
                }
            }
        }
    }

    // MARK: - Import / Create Tab

    @ViewBuilder
    private func importSection(accentColor: Color) -> some View {
        VStack(alignment: .leading, spacing: 12) {
            Text("从文件或 JSON 导入 `.dshgo.json`（支持 Schema v2）")
                .font(.headline)

            Button {
                showFileImporter = true
            } label: {
                Label("从「文件」选择 .dshgo.json", systemImage: "folder.badge.plus")
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 10)
            }
            .buttonStyle(.bordered)

            TextEditor(text: $customJsonInput)
                .font(.caption.monospaced())
                .frame(height: 170)
                .padding(8)
                .background(RoundedRectangle(cornerRadius: 12).fill(Color.primary.opacity(0.05)))

            if let installError {
                Text(installError)
                    .font(.caption)
                    .foregroundStyle(.red)
            }

            Button {
                do {
                    try store.installPluginJSON(customJsonInput)
                    customJsonInput = ""
                    installError = nil
                    selectedTab = 1
                } catch {
                    installError = error.localizedDescription
                }
            } label: {
                Text("校验并安装插件")
                    .font(.headline)
                    .foregroundStyle(.white)
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 12)
                    .background(Capsule().fill(accentColor))
            }
            .disabled(customJsonInput.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
        }
        .padding(16)
        .dshGlassCard(cornerRadius: 20, theme: store.visualTheme)
    }
}

// MARK: - Unified Discovery Model & Live Artwork Preview Banner

private struct UnifiedMarketCard: Identifiable, Equatable {
    let id: String
    let name: String
    let author: String
    let description: String
    let version: Int
    let schemaVersion: Int
    let categoriesZh: [String]
    let isBuiltIn: Bool
    var downloadURL: String?
    var sha256: String? = nil
    let builtInPlugin: GoPlugin?
}

/// Renders an authentic, rich visual showcase banner for EVERY plugin card (built-in & community):
/// - Bundled Pixel Pet Packs (`deepy-whale`, `whale-girl`) -> 4-state animated showcase
/// - Real community `.dshgo.json` backgrounds -> decoded base64 wallpaper artwork + theme accent badge
/// - Real community `.dshgo.json` pets (`小鲸鱼余额挂件`, `DSH Pet`) -> cropped base64 sprite + balance badge
/// - Real community `.dshgo.json` thinking animations (`蓝色大肥鱼干饭中`) -> live animated thinking frames
/// - Liquid Glass v2 presets (`极光液态玻璃`) -> live frosted refraction preview pill
/// - Smooth category-themed gradient stage while remote preview loads
private struct UnifiedPluginPreviewBanner: View {
    let card: UnifiedMarketCard
    let plugin: GoPlugin?
    let accentColor: Color
    let theme: AppVisualTheme
    let dark: Bool

    var body: some View {
        if let pack = plugin?.pet?.packAsset {
            PetFourStatePreviewStrip(packAsset: pack)
        } else if let plugin {
            richPluginStage(plugin)
                .frame(maxWidth: .infinity)
                .frame(height: 124)
                .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
        } else {
            categoryPlaceholderStage
                .frame(maxWidth: .infinity)
                .frame(height: 112)
                .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
        }
    }

    @ViewBuilder
    private func richPluginStage(_ plugin: GoPlugin) -> some View {
        let themeAccent: Color = {
            if let t = plugin.theme, let rgb = DshRGB(hexString: dark ? t.darkAccent : t.lightAccent) {
                return Color(dsh: rgb)
            }
            return accentColor
        }()

        ZStack {
            // 1. Background color or real embedded base64 wallpaper artwork
            if let bg = plugin.background {
                let bgHex = dark ? bg.darkColor : bg.lightColor
                let baseColor = bgHex.flatMap(DshRGB.init(hexString:)).map(Color.init(dsh:)) ?? Color(hex: dark ? 0x141C2B : 0xEAF1FB)
                baseColor

                let b64 = dark ? (bg.imageBase64Dark ?? bg.imageBase64) : bg.imageBase64
                if let uiImg = Base64ImageCache.shared.image(for: b64) {
                    Color.clear
                        .overlay(
                            Image(uiImage: uiImg)
                                .resizable()
                                .scaledToFill()
                        )
                        .clipped()
                    LinearGradient(
                        colors: [Color.black.opacity(0.08), Color.black.opacity(0.45)],
                        startPoint: .top,
                        endPoint: .bottom
                    )
                }
            } else if plugin.glassPreset != nil {
                LinearGradient(
                    colors: [themeAccent.opacity(0.42), Color(hex: 0x0EA5E9).opacity(0.32), Color(hex: 0x6366F1).opacity(0.35)],
                    startPoint: .topLeading,
                    endPoint: .bottomTrailing
                )
            } else {
                LinearGradient(
                    colors: [Color(hex: 0x161D2C), Color(hex: 0x1F293F)],
                    startPoint: .topLeading,
                    endPoint: .bottomTrailing
                )
            }

            // 2. Foreground Hero Content
            if let thinking = plugin.thinking {
                HStack(spacing: 14) {
                    Base64SpriteFrameView(
                        base64: thinking.imageBase64,
                        columns: max(1, thinking.columns),
                        rows: max(1, thinking.rows),
                        frameDurations: thinking.frameDurations,
                        size: 74
                    )
                    VStack(alignment: .leading, spacing: 4) {
                        Text(
                            thinking.labelTemplate
                                .replacingOccurrences(of: "{duration}", with: "6 分 13 秒")
                                .replacingOccurrences(of: "{elapsed}", with: "6 分 13 秒")
                        )
                            .font(.subheadline.weight(.bold))
                            .foregroundStyle(.white)
                        Text("思考动效 · \(thinking.frameDurations.count) 帧循环")
                            .font(.caption2)
                            .foregroundStyle(.white.opacity(0.72))
                    }
                    Spacer()
                }
                .padding(.horizontal, 18)
            } else if let pet = plugin.pet, let b64 = pet.imageBase64 {
                HStack(spacing: 16) {
                    if let sheet = pet.spriteSheet {
                        Base64SpriteFrameView(
                            base64: b64,
                            columns: max(1, sheet.columns),
                            rows: max(1, sheet.rows),
                            frameDurations: sheet.idle.durations,
                            rowIndex: sheet.idle.row,
                            size: 82
                        )
                    } else if let img = Base64ImageCache.shared.image(for: b64) {
                        Image(uiImage: img)
                            .resizable()
                            .scaledToFit()
                            .frame(width: 82, height: 82)
                    }
                    VStack(alignment: .leading, spacing: 6) {
                        if pet.showDeepSeekBalance == true {
                            HStack(spacing: 6) {
                                VendorIconView(brand: .deepseek, size: 15)
                                Text("CNY 28.40")
                                    .font(.caption.weight(.bold).monospacedDigit())
                                    .foregroundStyle(.white)
                            }
                            .padding(.horizontal, 10)
                            .padding(.vertical, 5)
                            .background(Capsule().fill(Color.white.opacity(0.16)))
                            Text("余额观测 + 互动桌宠挂件")
                                .font(.caption2)
                                .foregroundStyle(.white.opacity(0.78))
                        } else {
                            Text("互动精灵桌宠")
                                .font(.subheadline.weight(.bold))
                                .foregroundStyle(.white)
                            Text("支持待机 · 工作 · 互动 · 陪伴成长")
                                .font(.caption2)
                                .foregroundStyle(.white.opacity(0.76))
                        }
                    }
                    Spacer()
                }
                .padding(.horizontal, 18)
            } else if let preset = plugin.glassPreset {
                VStack(spacing: 4) {
                    Text("Liquid Glass v2")
                        .font(.subheadline.weight(.bold))
                        .foregroundStyle(.primary)
                    Text("IOR \(String(format: "%.2f", preset.ior ?? 1.45)) · 磨砂 \(Int(preset.blurDp ?? 24))pt · \(preset.variant)")
                        .font(.caption2.weight(.medium))
                        .foregroundStyle(.secondary)
                }
                .padding(.horizontal, 20)
                .padding(.vertical, 12)
                .dshGlassCard(cornerRadius: 18, theme: theme, tint: themeAccent)
            } else if plugin.background != nil || plugin.theme != nil {
                VStack {
                    Spacer()
                    HStack(spacing: 8) {
                        if let t = plugin.theme {
                            Circle()
                                .fill(DshRGB(hexString: t.lightAccent).map(Color.init(dsh:)) ?? themeAccent)
                                .frame(width: 14, height: 14)
                                .overlay(Circle().stroke(.white, lineWidth: 1.5))
                            Circle()
                                .fill(DshRGB(hexString: t.darkAccent).map(Color.init(dsh:)) ?? themeAccent)
                                .frame(width: 14, height: 14)
                                .overlay(Circle().stroke(.white, lineWidth: 1.5))
                        }
                        if let motion = plugin.background?.motion, motion != "none" {
                            Text("动态层 · \(motion)")
                                .font(.caption2.weight(.semibold))
                                .foregroundStyle(.white)
                        } else {
                            Text(card.categoriesZh.joined(separator: " · "))
                                .font(.caption2.weight(.semibold))
                                .foregroundStyle(.white)
                        }
                        Spacer()
                    }
                    .padding(.horizontal, 12)
                    .padding(.vertical, 8)
                }
            }
        }
    }

    private var categoryPlaceholderStage: some View {
        let isPet = card.categoriesZh.contains("宠物")
        let isThinking = card.categoriesZh.contains("思考")
        let isGlass = card.categoriesZh.contains("液态玻璃")
        let gradientColors: [Color] = {
            if isPet { return [Color(hex: 0x1E293B), Color(hex: 0x1D4ED8).opacity(0.85)] }
            if isThinking { return [Color(hex: 0x0F172A), Color(hex: 0x0284C7).opacity(0.82)] }
            if isGlass { return [accentColor.opacity(0.38), Color(hex: 0x0EA5E9).opacity(0.32)] }
            return [Color(hex: 0x1E1B4B).opacity(0.88), Color(hex: 0x312E81).opacity(0.75)]
        }()
        let iconName = isPet ? "sparkles" : (isThinking ? "waveform.path.ecg" : (isGlass ? "drop.halffull" : "photo.on.rectangle.angled"))

        return ZStack {
            LinearGradient(colors: gradientColors, startPoint: .topLeading, endPoint: .bottomTrailing)
            HStack(spacing: 12) {
                Image(systemName: iconName)
                    .font(.title2.weight(.semibold))
                    .foregroundStyle(.white.opacity(0.92))
                    .frame(width: 44, height: 44)
                    .background(Circle().fill(Color.white.opacity(0.16)))
                VStack(alignment: .leading, spacing: 3) {
                    Text(card.name)
                        .font(.subheadline.weight(.bold))
                        .foregroundStyle(.white)
                        .lineLimit(1)
                    Text(card.categoriesZh.isEmpty ? "社区插件 · 正在加载预览" : card.categoriesZh.joined(separator: " · "))
                        .font(.caption2)
                        .foregroundStyle(.white.opacity(0.76))
                }
                Spacer()
            }
            .padding(.horizontal, 16)
        }
    }
}

// MARK: - Plugin Detail Sheet (matching Android GoPluginDetails)

private struct PluginDetailSheet: View {
    let card: UnifiedMarketCard
    let previewPlugin: GoPlugin?
    let isInstalled: Bool
    let isEnabled: Bool
    let isInstalling: Bool
    let onToggleOrInstall: () -> Void

    @Environment(AppStore.self) private var store
    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        let dark = colorScheme == .dark
        let accentColor = Color(dsh: store.activeAccent.seedColor(dark: dark))

        NavigationStack {
            ZStack {
                DshAuroraBackdrop(theme: store.visualTheme, accent: store.activeAccent)

                ScrollView {
                    VStack(alignment: .leading, spacing: 16) {
                        UnifiedPluginPreviewBanner(
                            card: card,
                            plugin: previewPlugin,
                            accentColor: accentColor,
                            theme: store.visualTheme,
                            dark: dark
                        )

                        VStack(alignment: .leading, spacing: 8) {
                            HStack {
                                Text(card.name).font(.title3.weight(.bold))
                                Spacer()
                                Text(card.schemaVersion >= 2 ? "Schema v2" : "v\(card.version)")
                                    .font(.caption.weight(.semibold))
                                    .foregroundStyle(accentColor)
                                    .padding(.horizontal, 9)
                                    .padding(.vertical, 3)
                                    .background(Capsule().fill(accentColor.opacity(0.15)))
                            }
                            Text("作者：\(card.author)")
                                .font(.caption)
                                .foregroundStyle(.secondary)
                            if !card.categoriesZh.isEmpty {
                                HStack(spacing: 6) {
                                    ForEach(card.categoriesZh, id: \.self) { tag in
                                        Text(tag)
                                            .font(.caption2.weight(.medium))
                                            .padding(.horizontal, 8)
                                            .padding(.vertical, 3)
                                            .background(Capsule().fill(Color.primary.opacity(0.07)))
                                    }
                                }
                            }
                            Divider()
                            Text(card.description.isEmpty ? "暂无详细说明。" : card.description)
                                .font(.subheadline)
                                .foregroundStyle(.primary.opacity(0.88))

                            if let instructions = previewPlugin?.instructions, !instructions.isEmpty {
                                Divider()
                                VStack(alignment: .leading, spacing: 6) {
                                    Label("安全审阅：注入的系统指令（instructions）", systemImage: "exclamationmark.shield")
                                        .font(.caption.weight(.bold))
                                        .foregroundStyle(.orange)
                                    Text(instructions)
                                        .font(.caption2.monospaced())
                                        .foregroundStyle(.secondary)
                                        .padding(10)
                                        .frame(maxWidth: .infinity, alignment: .leading)
                                        .background(RoundedRectangle(cornerRadius: 10).fill(Color.orange.opacity(0.08)))
                                }
                            }

                            if let src = previewPlugin?.sourceUrl, let srcURL = URL(string: src) {
                                Button {
                                    store.activeBrowserURL = srcURL
                                    dismiss()
                                } label: {
                                    Label("查看开源主页：\(src)", systemImage: "safari")
                                        .font(.caption)
                                        .foregroundStyle(accentColor)
                                        .lineLimit(1)
                                }
                                .buttonStyle(.plain)
                                .padding(.top, 4)
                            }

                            Text("插件 ID：\(card.id)")
                                .font(.caption2.monospaced())
                                .foregroundStyle(.tertiary)

                            if let license = previewPlugin?.licenseNotice, !license.isEmpty {
                                Text("授权声明：\(license)")
                                    .font(.caption2)
                                    .foregroundStyle(.secondary)
                                    .padding(.top, 2)
                            }
                        }
                        .padding(16)
                        .dshGlassCard(cornerRadius: 20, theme: store.visualTheme)

                        Button {
                            onToggleOrInstall()
                        } label: {
                            HStack {
                                if isInstalling { ProgressView().tint(.white) }
                                Text(isEnabled ? "停用插件" : (isInstalled ? "立即启用" : "下载并安装"))
                                    .font(.headline)
                            }
                            .foregroundStyle(.white)
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 13)
                            .background(Capsule().fill(isEnabled ? Color.orange : accentColor))
                        }
                        .disabled(isInstalling)
                    }
                    .padding(18)
                }
            }
            .navigationTitle("插件详情")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button("完成") { dismiss() }
                }
            }
        }
    }
}

// MARK: - Base64 Image & Sprite Sheet Decoder Cache (for community .dshgo.json previews)

@MainActor
private final class Base64ImageCache {
    static let shared = Base64ImageCache()
    private var cache: [Int: UIImage] = [:]

    func image(for base64: String?) -> UIImage? {
        guard let base64, !base64.isEmpty else { return nil }
        let key = base64.hashValue
        if let existing = cache[key] { return existing }
        let clean: String
        if let comma = base64.firstIndex(of: ",") {
            clean = String(base64[base64.index(after: comma)...])
        } else {
            clean = base64
        }
        guard let data = Data(base64Encoded: clean, options: .ignoreUnknownCharacters),
              let img = UIImage(data: data) else { return nil }
        cache[key] = img
        return img
    }
}

private struct Base64SpriteFrameView: View {
    let base64: String
    let columns: Int
    let rows: Int
    let frameDurations: [Int]
    var rowIndex: Int? = nil
    var size: CGFloat = 76

    var body: some View {
        TimelineView(.animation(minimumInterval: 0.08)) { timeline in
            let elapsedMs = Int(timeline.date.timeIntervalSinceReferenceDate * 1000.0)
            if let cropped = frameImage(elapsedMs: elapsedMs) {
                Image(uiImage: cropped)
                    .resizable()
                    .scaledToFit()
                    .frame(width: size, height: size)
            } else {
                Image(systemName: "sparkles")
                    .foregroundStyle(.white.opacity(0.8))
                    .frame(width: size, height: size)
            }
        }
    }

    @MainActor
    private func frameImage(elapsedMs: Int) -> UIImage? {
        guard let sheet = Base64ImageCache.shared.image(for: base64),
              let cg = sheet.cgImage, columns > 0, rows > 0 else { return nil }
        let durations = frameDurations.isEmpty ? [180] : frameDurations
        let total = max(1, durations.reduce(0) { $0 + max(16, $1) })
        var cursor = elapsedMs % total
        var idx = 0
        for (i, d) in durations.enumerated() {
            let step = max(16, d)
            if cursor < step { idx = i; break }
            cursor -= step
        }
        let col: Int
        let row: Int
        if let fixedRow = rowIndex {
            col = idx % columns
            row = min(fixedRow, rows - 1)
        } else {
            let maxFrames = columns * rows
            let clamped = idx % max(1, maxFrames)
            col = clamped % columns
            row = clamped / columns
        }
        let fw = cg.width / columns
        let fh = cg.height / rows
        guard fw > 0, fh > 0,
              let part = cg.cropping(to: CGRect(x: col * fw, y: row * fh, width: fw, height: fh)) else {
            return sheet
        }
        return UIImage(cgImage: part)
    }
}

// MARK: - Bundled Pixel Sprite Sheet Engine (Deepy & Whale Girl)

/// Renders the 4 animated signature states (敲代码 / 完成 / 等你确认 / 睡觉) from bundled pixel sprite sheets.
struct PetFourStatePreviewStrip: View {
    let packAsset: String

    private let states: [(file: String, label: String)] = [
        ("typing", "敲代码"),
        ("happy", "完成"),
        ("notification", "等你确认"),
        ("sleeping", "睡觉"),
    ]

    var body: some View {
        HStack(spacing: 8) {
            ForEach(states, id: \.file) { item in
                VStack(spacing: 6) {
                    PixelSpriteAnimatorView(packAsset: packAsset, spriteName: item.file, size: 58)
                    Text(item.label)
                        .font(.caption2.weight(.medium))
                        .foregroundStyle(.white.opacity(0.82))
                }
                .frame(maxWidth: .infinity)
                .padding(.vertical, 10)
                .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(Color(hex: 0x1A1F2B)))
            }
        }
    }
}

private struct PetPackSpec: Decodable {
    struct AnimFrame: Decodable {
        let i: Int
        let ms: Int
    }
    struct AnimSpec: Decodable {
        let sheet: String
        let frameW: Int
        let frameH: Int
        let cols: Int
        let frames: [AnimFrame]
    }
    let animations: [String: AnimSpec]
}

@MainActor
private final class PetPackCache {
    static let shared = PetPackCache()
    private var packs: [String: PetPackSpec] = [:]
    private var sheets: [String: CGImage] = [:]

    func spec(packAsset: String) -> PetPackSpec? {
        if let cached = packs[packAsset] { return cached }
        guard let url = Bundle.main.url(forResource: "pack", withExtension: "json", subdirectory: "Pets/\(packAsset)"),
              let data = try? Data(contentsOf: url),
              let decoded = try? JSONDecoder().decode(PetPackSpec.self, from: data) else {
            return nil
        }
        packs[packAsset] = decoded
        return decoded
    }

    func sheetImage(packAsset: String, sheetFile: String) -> CGImage? {
        let key = "\(packAsset)/\(sheetFile)"
        if let cached = sheets[key] { return cached }
        let baseName = (sheetFile as NSString).deletingPathExtension
        let ext = (sheetFile as NSString).pathExtension.isEmpty ? "png" : (sheetFile as NSString).pathExtension
        guard let url = Bundle.main.url(forResource: baseName, withExtension: ext, subdirectory: "Pets/\(packAsset)"),
              let img = UIImage(contentsOfFile: url.path),
              let cg = img.cgImage else {
            return nil
        }
        sheets[key] = cg
        return cg
    }
}

/// Slices 2D PNG pixel sprite grids using exact `pack.json` metadata (`frameW`, `frameH`, `cols`, `frames`)
/// with nearest-neighbor pixel crispness matching Android `DshPetPackEngine.kt`.
struct PixelSpriteAnimatorView: View {
    let packAsset: String
    let spriteName: String
    var size: CGFloat = 56

    var body: some View {
        TimelineView(.animation(minimumInterval: 0.08)) { timeline in
            let elapsedMs = Int(timeline.date.timeIntervalSinceReferenceDate * 1000.0)
            if let frameImg = loadSpriteFrame(elapsedMs: elapsedMs) {
                Image(uiImage: frameImg)
                    .interpolation(.none)
                    .resizable()
                    .scaledToFit()
                    .frame(width: size, height: size)
            } else {
                Image(systemName: "sparkles")
                    .frame(width: size, height: size)
            }
        }
    }

    @MainActor
    private func loadSpriteFrame(elapsedMs: Int) -> UIImage? {
        guard let pack = PetPackCache.shared.spec(packAsset: packAsset),
              let anim = pack.animations[spriteName] ?? pack.animations["idle"],
              let cg = PetPackCache.shared.sheetImage(packAsset: packAsset, sheetFile: anim.sheet),
              !anim.frames.isEmpty, anim.cols > 0, anim.frameW > 0, anim.frameH > 0 else {
            return nil
        }
        let totalMs = max(1, anim.frames.reduce(0) { $0 + max(16, $1.ms) })
        var cursor = elapsedMs % totalMs
        var frameIndex = anim.frames[0].i
        for f in anim.frames {
            let dur = max(16, f.ms)
            if cursor < dur {
                frameIndex = f.i
                break
            }
            cursor -= dur
        }
        let col = frameIndex % anim.cols
        let row = frameIndex / anim.cols
        let cropRect = CGRect(
            x: col * anim.frameW,
            y: row * anim.frameH,
            width: anim.frameW,
            height: anim.frameH
        )
        guard let cropped = cg.cropping(to: cropRect) else { return nil }
        return UIImage(cgImage: cropped)
    }
}
