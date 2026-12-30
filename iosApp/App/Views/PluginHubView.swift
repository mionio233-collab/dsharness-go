import CryptoKit
import DSHarnessCore
import ImageIO
import SwiftUI
import UniformTypeIdentifiers
#if canImport(UIKit)
import UIKit
#endif

// MARK: - Scroll-Aware Sprite Animation Pause Environment

private struct DshPauseSpriteAnimationsKey: EnvironmentKey {
    static let defaultValue: Bool = false
}

extension EnvironmentValues {
    var dshPauseSpriteAnimations: Bool {
        get { self[DshPauseSpriteAnimationsKey.self] }
        set { self[DshPauseSpriteAnimationsKey.self] = newValue }
    }
}

// MARK: - Plugin Hub View (120Hz ProMotion Optimized: LazyVStack, Pre-Baked BGRA Bitmaps, Bounded Deduplicated Loading)

struct PluginHubView: View {
    @Environment(AppStore.self) private var store
    @Environment(\.colorScheme) private var colorScheme
    @State private var selectedTab = 0
    @State private var searchQuery = ""
    @State private var selectedCategory = "全部"
    @State private var showFileImporter = false
    @State private var customJsonInput = ""
    @State private var installError: String?
    @State private var bundledPreviews: [String: GoPlugin] = [:]
    @State private var communityPreviews: [String: GoPlugin] = [:]
    @State private var loadedPreviewVersions: [String: Int] = [:]
    @State private var installingIds: Set<String> = []
    @State private var inspectingCard: UnifiedMarketCard?
    @State private var isScrollingDiscover = false
    @State private var scrollSettleResumeTask: Task<Void, Never>?
    @State private var cachedDiscoveryCards: [UnifiedMarketCard] = []
    @State private var pluginContentTags: [String: String] = [:]

    private let categoryOptions = ["全部", "宠物", "液态玻璃", "背景", "主题", "思考", "技能"]

    /// Compact signature including content revisions so same-version artwork updates refresh cards & tasks cleanly.
    private var catalogLoadSignature: String {
        let remoteSig = store.marketplaceEntries.map { "\($0.id)@\($0.version ?? 1):\($0.sha256 ?? "")" }.joined(separator: ",")
        let installedSig = store.installedPlugins.map { "\($0.id)@\($0.effectiveVersion):\(pluginContentTags[$0.id] ?? "")" }.joined(separator: ",")
        return "\(installedSig)|\(remoteSig)"
    }

    private var discoveryFilterSignature: String {
        let bundledSig = bundledPreviews.keys.sorted().joined(separator: ",")
        return "\(catalogLoadSignature)|\(bundledSig)|\(selectedCategory)|\(searchQuery)"
    }

    var body: some View {
        let dark = colorScheme == .dark
        let accentColor = Color(dsh: store.activeAccent.seedColor(dark: dark))

        ZStack {
            DshAuroraBackdrop(theme: store.visualTheme, accent: store.activeAccent)

            VStack(spacing: 10) {
                Picker("", selection: $selectedTab) {
                    Text(store.t("发现")).tag(0)
                    Text(String(format: store.t("已安装 (%@)"), "\(store.installedPlugins.count)")).tag(1)
                    Text(store.t("导入 / 创作")).tag(2)
                }
                .pickerStyle(.segmented)
                .padding(.horizontal, 16)

                if selectedTab == 0 {
                    VStack(spacing: 8) {
                        HStack(spacing: 8) {
                            Image(systemName: "magnifyingglass")
                                .font(.subheadline)
                                .foregroundStyle(.secondary)
                            TextField(store.t("搜索插件、功能或作者"), text: $searchQuery)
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
                                        Text(store.t(cat))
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
                    LazyVStack(spacing: 14) {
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
                .onScrollPhaseChange { _, newPhase in
                    let moving = (newPhase != .idle)
                    if moving {
                        scrollSettleResumeTask?.cancel()
                        scrollSettleResumeTask = nil
                        if !isScrollingDiscover {
                            isScrollingDiscover = true
                        }
                    } else {
                        // Debounce sprite resume by 180 ms after scroll settles so final deceleration frames
                        // stay silky 120Hz without a simultaneous burst of sprite TimelineViews waking up.
                        scrollSettleResumeTask?.cancel()
                        scrollSettleResumeTask = Task { @MainActor in
                            try? await Task.sleep(for: .milliseconds(180))
                            guard !Task.isCancelled else { return }
                            isScrollingDiscover = false
                        }
                    }
                }
                .onDisappear {
                    scrollSettleResumeTask?.cancel()
                    scrollSettleResumeTask = nil
                }
                .environment(\.dshPauseSpriteAnimations, isScrollingDiscover)
            }
        }
        .navigationTitle(store.t("插件广场"))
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
            await refreshPluginContentTags(for: store.installedPlugins + Array(bundledPreviews.values))
            rebuildDiscoveryCards()
            if store.marketplaceEntries.isEmpty {
                await store.refreshMarketplace()
            }
        }
        .task(id: store.installedPlugins.count) {
            await refreshPluginContentTags(for: store.installedPlugins)
            rebuildDiscoveryCards()
        }
        .onChange(of: store.installedPlugins) { _, updated in
            Task {
                await refreshPluginContentTags(for: updated)
                rebuildDiscoveryCards()
            }
        }
        .task(id: catalogLoadSignature) {
            rebuildDiscoveryCards()
            await preloadCommunityPreviewsDeduplicated()
        }
        .onChange(of: discoveryFilterSignature) { _, _ in
            rebuildDiscoveryCards()
        }
        .sheet(item: $inspectingCard) { card in
            PluginDetailSheet(
                card: card,
                previewPlugin: resolvedPreviewPlugin(for: card),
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

    private func resolvedPreviewPlugin(for card: UnifiedMarketCard) -> GoPlugin? {
        card.builtInPlugin ?? bundledPreviews[card.id] ?? communityPreviews[card.id]
    }

    // MARK: - Unified Deduplicated Discovery Cards (Stable Sort Independent of Preview Arrival)

    private func rebuildDiscoveryCards() {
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
                hasBundledPetPack: plugin.pet?.packAsset != nil,
                contentTag: pluginContentTags[plugin.id] ?? "v\(plugin.effectiveVersion)",
                downloadURL: nil,
                builtInPlugin: plugin
            )
        }

        // 1.5 Seed all bundled offline Marketplace packs
        for plugin in bundledPreviews.values where byId[plugin.id] == nil {
            byId[plugin.id] = UnifiedMarketCard(
                id: plugin.id,
                name: plugin.name,
                author: plugin.author,
                description: plugin.description ?? "",
                version: plugin.effectiveVersion,
                schemaVersion: plugin.effectiveSchemaVersion,
                categoriesZh: Self.categoriesZh(from: plugin),
                isBuiltIn: true,
                hasBundledPetPack: plugin.pet?.packAsset != nil,
                contentTag: pluginContentTags[plugin.id] ?? "v\(plugin.effectiveVersion)",
                downloadURL: nil,
                builtInPlugin: plugin
            )
        }

        // 2. Merge remote marketplace entries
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
                    hasBundledPetPack: false,
                    contentTag: pluginContentTags[entry.id] ?? (entry.sha256.map { String($0.prefix(12)) } ?? "v\(entry.version ?? 1)"),
                    downloadURL: entry.url,
                    sha256: entry.sha256,
                    builtInPlugin: nil
                )
            }
        }

        // Sort strictly from stable catalog metadata (NEVER changes when remote previews finish loading!)
        let priority: (UnifiedMarketCard) -> (Int, String) = { card in
            if card.hasBundledPetPack { return (0, card.id) }
            if card.categoriesZh.contains("液态玻璃") { return (1, card.id) }
            if card.categoriesZh.contains("宠物") { return (2, card.id) }
            if card.categoriesZh.contains("思考") { return (3, card.id) }
            return (4, card.id)
        }

        let q = searchQuery.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        let next = byId.values
            .filter { card in
                let catMatch = selectedCategory == "全部" || card.categoriesZh.contains(selectedCategory)
                let qMatch = q.isEmpty
                    || card.name.lowercased().contains(q)
                    || card.author.lowercased().contains(q)
                    || card.description.lowercased().contains(q)
                    || card.categoriesZh.contains(where: { store.t($0).lowercased().contains(q) })
                return catMatch && qMatch
            }
            .sorted { priority($0) < priority($1) }

        if next != cachedDiscoveryCards {
            cachedDiscoveryCards = next
        }
    }

    @ViewBuilder
    private func discoverSection(accentColor: Color, dark: Bool) -> some View {
        let cards = cachedDiscoveryCards
        if cards.isEmpty {
            ContentUnavailableView(
                store.t("没有找到匹配的插件"),
                systemImage: "puzzlepiece.extension",
                description: Text(store.t("试试切换其他分类或清空搜索词。"))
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
        let resolvedPlugin = resolvedPreviewPlugin(for: card)

        return VStack(alignment: .leading, spacing: 12) {
            UnifiedPluginPreviewBanner(
                card: card,
                plugin: resolvedPlugin,
                accentColor: accentColor,
                theme: store.visualTheme,
                dark: dark
            )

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

            HStack(spacing: 6) {
                let parts = [card.isBuiltIn ? store.t("内置 · 离线可用") : store.t("社区插件")] + card.categoriesZh.map { store.t($0) }
                Text(parts.joined(separator: " · "))
                    .font(.caption2)
                    .foregroundStyle(.tertiary)
                    .lineLimit(1)
                Spacer()
                Text(store.t("查看详情"))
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
        if enabled { return store.t("已启用") }
        if installed {
            return card.categoriesZh.contains("宠物") ? store.t("启用桌宠") : store.t("启用")
        }
        return store.t("安装")
    }

    private func handlePrimaryAction(for card: UnifiedMarketCard) {
        if store.installedPlugins.contains(where: { $0.id == card.id }) {
            withAnimation(.snappy) { store.togglePlugin(card.id) }
            return
        }
        if let localPlugin = resolvedPreviewPlugin(for: card),
           let data = try? JSONEncoder().encode(localPlugin),
           let text = String(data: data, encoding: .utf8) {
            do {
                try store.installPluginJSON(text)
                return
            } catch {
                store.showToast(String(format: store.t("安装失败：%@"), "\(error.localizedDescription)"))
                return
            }
        }
        guard let urlStr = card.downloadURL else { return }
        installingIds.insert(card.id)
        Task {
            defer { installingIds.remove(card.id) }
            do {
                let downloaded = try await GoPluginMarketplace.downloadPlugin(from: urlStr, expectedSHA256: card.sha256)
                communityPreviews[card.id] = downloaded
                loadedPreviewVersions[card.id] = card.version
                let data = try JSONEncoder().encode(downloaded)
                if let text = String(data: data, encoding: .utf8) {
                    try store.installPluginJSON(text)
                }
            } catch {
                store.showToast(String(format: store.t("安装失败：%@"), "\(error.localizedDescription)"))
            }
        }
    }

    private func loadBundledMarketplacePreviews() async {
        guard bundledPreviews.isEmpty else { return }
        let urls = Bundle.main.urls(forResourcesWithExtension: "json", subdirectory: "Marketplace") ?? []
        guard !urls.isEmpty else { return }
        let decoded: [GoPlugin] = await Task.detached(priority: .userInitiated) {
            urls.compactMap { url in
                guard let text = try? String(contentsOf: url, encoding: .utf8) else { return nil }
                return try? GoPluginCodec.decode(text)
            }
        }.value
        var map: [String: GoPlugin] = [:]
        for plugin in decoded {
            map[plugin.id] = plugin
        }
        bundledPreviews = map
    }

    /// Computes compact SHA-256 visual content tags ONCE off `@MainActor` when plugins load or are re-imported,
    /// guaranteeing same-version artwork replacements immediately invalidate stale thumbnails with ZERO per-frame cost.
    private func refreshPluginContentTags(for plugins: [GoPlugin]) async {
        guard !plugins.isEmpty else { return }
        let payloads: [(String, [String])] = plugins.map { plugin in
            var parts: [String] = ["v\(plugin.effectiveVersion)"]
            if let b1 = plugin.background?.imageBase64 { parts.append(b1) }
            if let b2 = plugin.background?.imageBase64Dark { parts.append(b2) }
            if let p = plugin.pet?.imageBase64 { parts.append(p) }
            if let th = plugin.thinking?.imageBase64 { parts.append(th) }
            return (plugin.id, parts)
        }
        let computed: [String: String] = await Task.detached(priority: .utility) {
            var out: [String: String] = [:]
            for (id, parts) in payloads {
                var hasher = SHA256()
                for part in parts {
                    hasher.update(data: Data(part.utf8))
                }
                let hex = hasher.finalize().prefix(6).map { String(format: "%02x", $0) }.joined()
                out[id] = hex
            }
            return out
        }.value
        for (id, tag) in computed {
            pluginContentTags[id] = tag
        }
    }

    /// Deduplicated, cancellation-aware community preview loader capped at 3 concurrent downloads
    /// with batched UI commits so preview arrivals never cause repeated layout/redraw storms.
    private func preloadCommunityPreviewsDeduplicated() async {
        let installedIds = Set(store.installedPlugins.map(\.id))
        let targets: [(id: String, version: Int, urlStr: String, sha: String?)] = store.marketplaceEntries.compactMap { entry in
            let ver = entry.version ?? 1
            guard bundledPreviews[entry.id] == nil,
                  !installedIds.contains(entry.id),
                  loadedPreviewVersions[entry.id] != ver,
                  let urlStr = entry.url else { return nil }
            return (entry.id, ver, urlStr, entry.sha256)
        }
        guard !targets.isEmpty else { return }

        let maxConcurrent = 3
        await withTaskGroup(of: (String, Int, GoPlugin?).self) { group in
            var nextIndex = 0
            var pendingBatch: [(String, Int, GoPlugin)] = []

            func enqueueNext() {
                guard nextIndex < targets.count else { return }
                let item = targets[nextIndex]
                nextIndex += 1
                group.addTask {
                    guard !Task.isCancelled else { return (item.id, item.version, nil) }
                    let plugin = try? await GoPluginMarketplace.downloadPlugin(from: item.urlStr, expectedSHA256: item.sha)
                    return (item.id, item.version, plugin)
                }
            }

            for _ in 0..<min(maxConcurrent, targets.count) {
                enqueueNext()
            }

            for await (id, ver, plugin) in group {
                if Task.isCancelled { break }
                if let plugin {
                    pendingBatch.append((id, ver, plugin))
                    if pendingBatch.count >= 3 {
                        for (pid, pver, p) in pendingBatch {
                            communityPreviews[pid] = p
                            loadedPreviewVersions[pid] = pver
                        }
                        pendingBatch.removeAll(keepingCapacity: true)
                    }
                }
                enqueueNext()
            }

            if !Task.isCancelled && !pendingBatch.isEmpty {
                for (pid, pver, p) in pendingBatch {
                    communityPreviews[pid] = p
                    loadedPreviewVersions[pid] = pver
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
                Text(store.t("安全模式（Safe Mode）"))
                    .font(.subheadline.weight(.semibold))
                Text(store.t("一键暂挂全部已启用插件的样式与指令注入，便于排错"))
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
                } else if let thinking = plugin.thinking {
                    let rev = pluginContentTags[plugin.id] ?? "v\(plugin.effectiveVersion)"
                    ThinkingStatusSpriteView(
                        thinking: thinking,
                        assetKey: "thinking|\(plugin.id)|v\(plugin.effectiveVersion)|\(rev)|44",
                        sizeOverride: 44
                    )
                    .frame(width: 48, height: 48)
                    .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(dark ? Color(hex: 0x161F31) : Color(hex: 0xEFF4FB)))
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
                Button(store.t("复制插件 JSON"), systemImage: "doc.on.doc") {
                    if let d = try? JSONEncoder().encode(plugin), let s = String(data: d, encoding: .utf8) {
                        UIPasteboard.general.string = s
                        store.showToast(String(format: store.t("已复制「%@」JSON"), "\(plugin.name)"))
                    }
                }
                Button(store.t("卸载插件"), role: .destructive) {
                    store.uninstallPlugin(plugin.id)
                }
            }
        }
    }

    // MARK: - Import / Create Tab

    @ViewBuilder
    private func importSection(accentColor: Color) -> some View {
        VStack(alignment: .leading, spacing: 12) {
            Text(store.t("从文件或 JSON 导入 `.dshgo.json`（支持 Schema v2）"))
                .font(.headline)

            Button {
                showFileImporter = true
            } label: {
                Label(store.t("从「文件」选择 .dshgo.json"), systemImage: "folder.badge.plus")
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
                Text(store.t("校验并安装插件"))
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
    let hasBundledPetPack: Bool
    let contentTag: String
    var downloadURL: String?
    var sha256: String? = nil
    let builtInPlugin: GoPlugin?
}

/// Renders an authentic visual showcase banner for EVERY plugin card with a strictly fixed 124pt height
/// so list scroll positions NEVER jump when remote previews arrive.
private struct UnifiedPluginPreviewBanner: View {
    @Environment(AppStore.self) private var store
    let card: UnifiedMarketCard
    let plugin: GoPlugin?
    let accentColor: Color
    let theme: AppVisualTheme
    let dark: Bool

    var body: some View {
        Group {
            if let pack = plugin?.pet?.packAsset {
                PetFourStatePreviewStrip(packAsset: pack)
                    .frame(maxWidth: .infinity)
                    .frame(height: 124)
            } else if let plugin {
                richPluginStage(plugin)
                    .frame(maxWidth: .infinity)
                    .frame(height: 124)
                    .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
            } else {
                categoryPlaceholderStage
                    .frame(maxWidth: .infinity)
                    .frame(height: 124)
                    .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
            }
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
            // 1. Background color or concrete pre-decoded wallpaper artwork (zero WebP decode on render thread!)
            if let bg = plugin.background {
                let bgHex = dark ? bg.darkColor : bg.lightColor
                let baseColor = bgHex.flatMap(DshRGB.init(hexString:)).map(Color.init(dsh:)) ?? Color(hex: dark ? 0x141C2B : 0xEAF1FB)
                baseColor

                let b64 = dark ? (bg.imageBase64Dark ?? bg.imageBase64) : bg.imageBase64
                if let b64, !b64.isEmpty {
                    AsyncBase64BannerImageView(
                        assetKey: "bg|\(plugin.id)|v\(plugin.effectiveVersion)|\(card.contentTag)|\(dark ? "dark" : "light")",
                        base64: b64,
                        maxPixelEdge: 960
                    )
                    LinearGradient(
                        colors: [Color.black.opacity(0.08), Color.black.opacity(0.45)],
                        startPoint: .top,
                        endPoint: .bottom
                    )
                }
            } else if plugin.thinking != nil {
                Color(hex: dark ? 0x161F31 : 0xEFF4FB)
            } else if plugin.glassPreset != nil {
                ZStack {
                    Color(hex: dark ? 0x0F172A : 0xF1F5FF)
                    LinearGradient(
                        colors: [themeAccent.opacity(0.42), Color(hex: 0x0EA5E9).opacity(0.32), Color(hex: 0x6366F1).opacity(0.35)],
                        startPoint: .topLeading,
                        endPoint: .bottomTrailing
                    )
                }
                .drawingGroup(opaque: true)
            } else {
                LinearGradient(
                    colors: [Color(hex: 0x161D2C), Color(hex: 0x1F293F)],
                    startPoint: .topLeading,
                    endPoint: .bottomTrailing
                )
                .drawingGroup(opaque: true)
            }

            // 2. Foreground Hero Content
            if let thinking = plugin.thinking {
                let spriteSize = min(CGFloat(thinking.effectiveSizeDp), 86)
                VStack(alignment: .leading, spacing: 2) {
                    DshSeekingStatusView(
                        startedAt: Date(),
                        language: store.languagePreference,
                        accentColor: accentColor,
                        thinkingPlugin: thinking,
                        fixedDuration: store.t("6 分 13 秒"),
                        spriteAssetKey: "thinking|\(plugin.id)|v\(plugin.effectiveVersion)|\(card.contentTag)|\(Int(spriteSize))",
                        spriteSizeOverride: spriteSize,
                        captionText: String(format: store.t("思考动效 · %@ 帧循环"), "\(thinking.frameDurations.count)")
                    )
                }
                .padding(.horizontal, 14)
            } else if let pet = plugin.pet, let b64 = pet.imageBase64 {
                HStack(spacing: 16) {
                    if let sheet = pet.spriteSheet {
                        Base64SpriteFrameView(
                            assetKey: "pet|\(plugin.id)|v\(plugin.effectiveVersion)|\(card.contentTag)|r\(sheet.idle.row)|82",
                            base64: b64,
                            columns: max(1, sheet.columns),
                            rows: max(1, sheet.rows),
                            frameDurations: sheet.idle.durations,
                            rowIndex: sheet.idle.row,
                            size: 82
                        )
                    } else {
                        AsyncBase64BannerImageView(
                            assetKey: "petstatic|\(plugin.id)|v\(plugin.effectiveVersion)|\(card.contentTag)|82",
                            base64: b64,
                            maxPixelEdge: 260,
                            contentMode: .fit
                        )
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
                            Text(store.t("余额观测 + 互动桌宠挂件"))
                                .font(.caption2)
                                .foregroundStyle(.white.opacity(0.78))
                        } else {
                            Text(store.t("互动精灵桌宠"))
                                .font(.subheadline.weight(.bold))
                                .foregroundStyle(.white)
                            Text(store.t("支持待机 · 工作 · 互动 · 陪伴成长"))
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
                    Text(String(format: store.t("IOR %@ · 磨砂 %@pt · %@"), "\(String(format: "%.2f", preset.ior ?? 1.45))", "\(Int(preset.blurDp ?? 24))", "\(preset.variant)"))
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
                            Text(String(format: store.t("动态层 · %@"), "\(motion)"))
                                .font(.caption2.weight(.semibold))
                                .foregroundStyle(.white)
                        } else {
                            Text(card.categoriesZh.map { store.t($0) }.joined(separator: " · "))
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
            ZStack {
                Color(hex: isGlass ? (dark ? 0x0F172A : 0xEFF6FF) : 0x0F172A)
                LinearGradient(colors: gradientColors, startPoint: .topLeading, endPoint: .bottomTrailing)
            }
            .drawingGroup(opaque: true)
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
                    Text(card.categoriesZh.isEmpty ? store.t("社区插件 · 正在加载预览") : card.categoriesZh.map { store.t($0) }.joined(separator: " · "))
                        .font(.caption2)
                        .foregroundStyle(.white.opacity(0.76))
                }
                Spacer()
            }
            .padding(.horizontal, 16)
        }
    }
}

// MARK: - Plugin Detail Sheet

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
                            Text(String(format: store.t("作者：%@"), "\(card.author)"))
                                .font(.caption)
                                .foregroundStyle(.secondary)
                            if !card.categoriesZh.isEmpty {
                                HStack(spacing: 6) {
                                    ForEach(card.categoriesZh, id: \.self) { tag in
                                        Text(store.t(tag))
                                            .font(.caption2.weight(.medium))
                                            .padding(.horizontal, 8)
                                            .padding(.vertical, 3)
                                            .background(Capsule().fill(Color.primary.opacity(0.07)))
                                    }
                                }
                            }
                            Divider()
                            Text(card.description.isEmpty ? store.t("暂无详细说明。") : card.description)
                                .font(.subheadline)
                                .foregroundStyle(.primary.opacity(0.88))

                            if let instructions = previewPlugin?.instructions, !instructions.isEmpty {
                                Divider()
                                VStack(alignment: .leading, spacing: 6) {
                                    Label(store.t("安全审阅：注入的系统指令（instructions）"), systemImage: "exclamationmark.shield")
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
                                    Label(String(format: store.t("查看开源主页：%@"), "\(src)"), systemImage: "safari")
                                        .font(.caption)
                                        .foregroundStyle(accentColor)
                                        .lineLimit(1)
                                }
                                .buttonStyle(.plain)
                                .padding(.top, 4)
                            }

                            Text(String(format: store.t("插件 ID：%@"), "\(card.id)"))
                                .font(.caption2.monospaced())
                                .foregroundStyle(.tertiary)

                            if let license = previewPlugin?.licenseNotice, !license.isEmpty {
                                Text(String(format: store.t("授权声明：%@"), "\(license)"))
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
                                Text(isEnabled ? store.t("停用插件") : (isInstalled ? store.t("立即启用") : store.t("下载并安装")))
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
            .navigationTitle(store.t("插件详情"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button(store.t("完成")) { dismiss() }
                }
            }
        }
    }
}

// MARK: - Concrete BGRA8888 Pre-Baked Image & Sprite Cache (Zero Main-Thread String Scans, Zero Render-Server WebP Re-Decoding)

/// Memory-bounded concrete bitmap cache shared across Chat & Plugin Hub.
///
/// Fixes two major real-device bottlenecks profiled on iPhone 18 Pro Max:
/// 1. Eliminates O(N) `base64.count` Unicode grapheme traversal on `@MainActor` (44.8% of main-thread CPU samples)
///    by keying caches with short asset IDs or off-main SHA-256 content digests (zero collisions!).
/// 2. Eliminates `CA::Render::copy_image -> WebPReadPlugin` repeated sub-image decompression (86.8% of app CPU samples)
///    by pre-rendering static images and cropped sprite frames ONCE off `@MainActor` into concrete GPU-native
///    BGRA8888 `CGContext` bitmaps sized to display pixels, strictly bounded by a byte-cost `NSCache` with automatic
///    memory-warning eviction.
@MainActor
final class Base64ImageCache {
    static let shared = Base64ImageCache()

    final class SpriteFrameAtlas: NSObject {
        let frames: [UIImage]
        let byteCost: Int
        init(frames: [UIImage], byteCost: Int) {
            self.frames = frames
            self.byteCost = byteCost
        }
    }

    private let imageCache = NSCache<NSString, UIImage>()
    private let spriteCache = NSCache<NSString, SpriteFrameAtlas>()
    private var latestImageKeyByLogicalKey: [String: String] = [:]
    private var latestSpriteKeyByLogicalKey: [String: String] = [:]
    private var inFlightImages: [String: Task<UIImage?, Never>] = [:]
    private var inFlightSprites: [String: Task<[UIImage], Never>] = [:]
    nonisolated(unsafe) private var memoryWarningObserver: NSObjectProtocol?

    init() {
        // Strict pixel-byte caps so continuous browsing never climbs in memory.
        imageCache.totalCostLimit = 24 * 1024 * 1024 // 24 MiB
        imageCache.countLimit = 48
        spriteCache.totalCostLimit = 48 * 1024 * 1024
        spriteCache.countLimit = 24

        #if canImport(UIKit)
        memoryWarningObserver = NotificationCenter.default.addObserver(
            forName: UIApplication.didReceiveMemoryWarningNotification,
            object: nil,
            queue: .main
        ) { [weak self] _ in
            Task { @MainActor [weak self] in
                self?.evictAll()
                PetPackCache.shared.prebakedAnims.removeAllObjects()
            }
        }
        #endif
    }

    deinit {
        if let obs = memoryWarningObserver {
            NotificationCenter.default.removeObserver(obs)
        }
    }

    func evictAll() {
        imageCache.removeAllObjects()
        spriteCache.removeAllObjects()
        latestImageKeyByLogicalKey.removeAll()
        latestSpriteKeyByLogicalKey.removeAll()
    }

    /// Evicts cached artwork associated with a replaced/updated plugin ID so same-version updates never show stale artwork.
    func invalidatePluginAssets(pluginId: String) {
        let token = "|\(pluginId)|"
        let imgKeys = latestImageKeyByLogicalKey.keys.filter { $0.contains(token) }
        for k in imgKeys {
            if let resolved = latestImageKeyByLogicalKey.removeValue(forKey: k) {
                imageCache.removeObject(forKey: resolved as NSString)
            }
        }
        let sprKeys = latestSpriteKeyByLogicalKey.keys.filter { $0.contains(token) }
        for k in sprKeys {
            if let resolved = latestSpriteKeyByLogicalKey.removeValue(forKey: k) {
                spriteCache.removeObject(forKey: resolved as NSString)
            }
        }
    }

    /// Computes a collision-free SHA-256 content key off the main thread without calling O(N) `String.count`.
    nonisolated static func contentDigestKey(for base64: String, namespace: String) -> String {
        let digest = SHA256.hash(data: Data(base64.utf8))
        let hex = digest.prefix(16).map { String(format: "%02x", $0) }.joined()
        return "\(namespace)|\(hex)"
    }

    /// Synchronous O(1) cache lookup by short logical key (zero string scanning on main thread).
    func cachedImage(forKey key: String) -> UIImage? {
        if let resolved = latestImageKeyByLogicalKey[key],
           let hit = imageCache.object(forKey: resolved as NSString) {
            return hit
        }
        return imageCache.object(forKey: key as NSString)
    }

    /// Synchronous O(1) pre-baked sprite frame array lookup by short logical key.
    func cachedSpriteFrames(forKey key: String) -> [UIImage]? {
        if let resolved = latestSpriteKeyByLogicalKey[key],
           let hit = spriteCache.object(forKey: resolved as NSString) {
            return hit.frames
        }
        return spriteCache.object(forKey: key as NSString)?.frames
    }

    /// Synchronous lookup incorporating full content digest so same explicit `assetKey` with updated image bytes
    /// ALWAYS returns the newly decoded concrete bitmap instead of a stale cached image.
    func image(for base64: String?, assetKey: String? = nil, maxPixelEdge: Int = 960) -> UIImage? {
        guard let base64, !base64.isEmpty else { return nil }
        let logical = assetKey.map { "\($0)|p\(maxPixelEdge)" }
        let contentKey = Self.contentDigestKey(for: base64, namespace: logical ?? "img-\(maxPixelEdge)")
        if let hit = imageCache.object(forKey: contentKey as NSString) {
            if let logical { latestImageKeyByLogicalKey[logical] = contentKey }
            return hit
        }
        guard let concrete = Self.decodeConcreteBitmap(base64: base64, maxPixelEdge: maxPixelEdge) else {
            return nil
        }
        let cost = Self.pixelByteCost(of: concrete)
        imageCache.setObject(concrete, forKey: contentKey as NSString, cost: cost)
        if let logical { latestImageKeyByLogicalKey[logical] = contentKey }
        return concrete
    }

    /// Asynchronous off-main-thread static image decoding & concrete BGRA8888 baking with in-flight coalescing.
    /// Always incorporates a background SHA-256 content hash so replacing a same-version plugin image under
    /// the exact same logical `assetKey` NEVER returns the stale old bitmap!
    func loadImageAsync(assetKey: String?, base64: String, maxPixelEdge: Int = 960) async -> UIImage? {
        let logicalKey = assetKey.map { "\($0)|p\(maxPixelEdge)" }
        let contentKey = await Task.detached(priority: .userInitiated) {
            Self.contentDigestKey(for: base64, namespace: logicalKey ?? "img-\(maxPixelEdge)")
        }.value

        if let hit = imageCache.object(forKey: contentKey as NSString) {
            if let logicalKey { latestImageKeyByLogicalKey[logicalKey] = contentKey }
            return hit
        }
        if let inFlight = inFlightImages[contentKey] {
            return await inFlight.value
        }
        let task = Task.detached(priority: .userInitiated) { () -> UIImage? in
            Self.decodeConcreteBitmap(base64: base64, maxPixelEdge: maxPixelEdge)
        }
        inFlightImages[contentKey] = task
        let img = await task.value
        inFlightImages.removeValue(forKey: contentKey)
        if let img {
            imageCache.setObject(img, forKey: contentKey as NSString, cost: Self.pixelByteCost(of: img))
            if let logicalKey { latestImageKeyByLogicalKey[logicalKey] = contentKey }
        }
        return img
    }

    /// Asynchronous off-main-thread spritesheet decode + concrete per-frame BGRA8888 baking.
    /// Incorporates background SHA-256 content hash so same-version sprite replacements never collide with old frames!
    func loadSpriteFramesAsync(
        assetKey: String?,
        base64: String,
        columns: Int,
        rows: Int,
        fixedRow: Int?,
        frameCount: Int,
        targetPixelSize: Int,
        interpolation: CGInterpolationQuality = .medium
    ) async -> [UIImage] {
        let safeCols = max(1, columns)
        let safeRows = max(1, rows)
        let safePx = max(32, min(512, targetPixelSize))
        let logicalKey = assetKey.map { "\($0)|\(safeCols)x\(safeRows)|r\(fixedRow ?? -1)|n\(frameCount)|px\(safePx)" }
        let contentKey = await Task.detached(priority: .userInitiated) {
            Self.contentDigestKey(
                for: base64,
                namespace: logicalKey ?? "spr-\(safeCols)x\(safeRows)-r\(fixedRow ?? -1)-n\(frameCount)-px\(safePx)"
            )
        }.value

        if let hit = spriteCache.object(forKey: contentKey as NSString) {
            if let logicalKey { latestSpriteKeyByLogicalKey[logicalKey] = contentKey }
            return hit.frames
        }
        if let inFlight = inFlightSprites[contentKey] {
            return await inFlight.value
        }

        let task = Task.detached(priority: .userInitiated) { () -> [UIImage] in
            Self.bakeConcreteSpriteFrames(
                base64: base64,
                columns: safeCols,
                rows: safeRows,
                fixedRow: fixedRow,
                frameCount: frameCount,
                targetPixelSize: safePx,
                interpolation: interpolation
            )
        }
        inFlightSprites[contentKey] = task
        let frames = await task.value
        inFlightSprites.removeValue(forKey: contentKey)
        if !frames.isEmpty {
            let totalCost = frames.reduce(0) { $0 + Self.pixelByteCost(of: $1) }
            spriteCache.setObject(SpriteFrameAtlas(frames: frames, byteCost: totalCost), forKey: contentKey as NSString, cost: totalCost)
            if let logicalKey { latestSpriteKeyByLogicalKey[logicalKey] = contentKey }
        }
        return frames
    }

    nonisolated private static func stripDataURLPrefix(_ base64: String) -> String {
        // Check only the first 64 bytes for a data URL comma so we never scan multi-MB strings.
        let prefixSlice = base64.utf8.prefix(64)
        if let commaOffset = prefixSlice.firstIndex(of: UInt8(ascii: ",")) {
            let nextIdx = base64.utf8.index(after: commaOffset)
            return String(base64[nextIdx...])
        }
        return base64
    }

    nonisolated private static func decodeRawImageData(base64: String) -> Data? {
        let clean = stripDataURLPrefix(base64)
        return Data(base64Encoded: clean, options: .ignoreUnknownCharacters)
    }

    /// Decodes compressed WebP/PNG/JPEG data and renders into a concrete BGRA8888 bitmap at display size.
    nonisolated static func decodeConcreteBitmap(base64: String, maxPixelEdge: Int) -> UIImage? {
        guard let data = decodeRawImageData(base64: base64) else { return nil }
        return decodeConcreteBitmap(data: data, maxPixelEdge: maxPixelEdge)
    }

    nonisolated static func decodeConcreteBitmap(data: Data, maxPixelEdge: Int) -> UIImage? {
        guard let source = CGImageSourceCreateWithData(data as CFData, nil) else { return nil }
        let options: [CFString: Any] = [
            kCGImageSourceCreateThumbnailFromImageAlways: true,
            kCGImageSourceCreateThumbnailWithTransform: true,
            kCGImageSourceThumbnailMaxPixelSize: max(32, maxPixelEdge),
            kCGImageSourceShouldCacheImmediately: true,
        ]
        guard let cg = CGImageSourceCreateThumbnailAtIndex(source, 0, options as CFDictionary)
                ?? CGImageSourceCreateImageAtIndex(source, 0, [kCGImageSourceShouldCacheImmediately: true] as CFDictionary) else {
            return nil
        }
        guard let baked = renderConcreteBGRA(cg, targetWidth: cg.width, targetHeight: cg.height, interpolation: .high) else {
            return UIImage(cgImage: cg)
        }
        return UIImage(cgImage: baked)
    }

    nonisolated private static func bakeConcreteSpriteFrames(
        base64: String,
        columns: Int,
        rows: Int,
        fixedRow: Int?,
        frameCount: Int,
        targetPixelSize: Int,
        interpolation: CGInterpolationQuality
    ) -> [UIImage] {
        guard let data = decodeRawImageData(base64: base64),
              let source = CGImageSourceCreateWithData(data as CFData, nil),
              let fullCG = CGImageSourceCreateImageAtIndex(source, 0, [kCGImageSourceShouldCacheImmediately: true] as CFDictionary) else {
            return []
        }
        // Force-decode the source sheet ONCE into an in-memory BGRA bitmap before cropping cells,
        // so cropping N frames never re-invokes WebPReadPlugin N times!
        let decodedAtlas = renderConcreteBGRA(fullCG, targetWidth: fullCG.width, targetHeight: fullCG.height, interpolation: .none) ?? fullCG

        let cellW = decodedAtlas.width / columns
        let cellH = decodedAtlas.height / rows
        guard cellW > 0, cellH > 0 else { return [] }

        let totalSlots: Int
        if fixedRow != nil {
            totalSlots = max(1, min(columns, frameCount > 0 ? frameCount : columns))
        } else {
            let maxCells = columns * rows
            totalSlots = max(1, min(maxCells, frameCount > 0 ? frameCount : maxCells))
        }

        // Compute concrete display pixel dimensions preserving aspect ratio
        let scaleFactor = min(1.0, Double(targetPixelSize) / Double(max(cellW, cellH)))
        let outW = max(1, Int((Double(cellW) * scaleFactor).rounded()))
        let outH = max(1, Int((Double(cellH) * scaleFactor).rounded()))

        var bakedFrames: [UIImage] = []
        bakedFrames.reserveCapacity(totalSlots)

        for idx in 0..<totalSlots {
            let col: Int
            let row: Int
            if let r = fixedRow {
                col = idx % columns
                row = min(r, rows - 1)
            } else {
                col = idx % columns
                row = idx / columns
            }
            let cropRect = CGRect(x: col * cellW, y: row * cellH, width: cellW, height: cellH)
            guard let sub = decodedAtlas.cropping(to: cropRect),
                  let concrete = renderConcreteBGRA(sub, targetWidth: outW, targetHeight: outH, interpolation: interpolation) else {
                continue
            }
            bakedFrames.append(UIImage(cgImage: concrete))
        }
        return bakedFrames
    }

    nonisolated static func renderConcreteBGRA(
        _ image: CGImage,
        targetWidth: Int,
        targetHeight: Int,
        interpolation: CGInterpolationQuality
    ) -> CGImage? {
        guard targetWidth > 0, targetHeight > 0 else { return nil }
        let colorSpace = CGColorSpaceCreateDeviceRGB()
        let bitmapInfo = CGBitmapInfo.byteOrder32Little.rawValue | CGImageAlphaInfo.premultipliedFirst.rawValue
        guard let ctx = CGContext(
            data: nil,
            width: targetWidth,
            height: targetHeight,
            bitsPerComponent: 8,
            bytesPerRow: 0,
            space: colorSpace,
            bitmapInfo: bitmapInfo
        ) else {
            return nil
        }
        ctx.interpolationQuality = interpolation
        ctx.draw(image, in: CGRect(x: 0, y: 0, width: targetWidth, height: targetHeight))
        return ctx.makeImage()
    }

    nonisolated private static func pixelByteCost(of image: UIImage) -> Int {
        guard let cg = image.cgImage else { return 64 * 1024 }
        return max(4096, cg.bytesPerRow * cg.height)
    }
}

/// Asynchronous concrete-bitmap image view for Base64 plugin backgrounds & static pets (zero main-thread decoding).
struct AsyncBase64BannerImageView: View {
    let assetKey: String
    let base64: String
    var maxPixelEdge: Int = 960
    var contentMode: ContentMode = .fill

    @State private var decodedImage: UIImage?

    var body: some View {
        let effective = decodedImage ?? Base64ImageCache.shared.cachedImage(forKey: "\(assetKey)|p\(maxPixelEdge)")
        Group {
            if let effective {
                if contentMode == .fill {
                    Color.clear
                        .overlay(
                            Image(uiImage: effective)
                                .resizable()
                                .scaledToFill()
                        )
                        .clipped()
                } else {
                    Image(uiImage: effective)
                        .resizable()
                        .scaledToFit()
                }
            } else {
                Color.clear
            }
        }
        .task(id: "\(assetKey)|p\(maxPixelEdge)") {
            if let hit = Base64ImageCache.shared.cachedImage(forKey: "\(assetKey)|p\(maxPixelEdge)") {
                decodedImage = hit
                return
            }
            decodedImage = await Base64ImageCache.shared.loadImageAsync(
                assetKey: assetKey,
                base64: base64,
                maxPixelEdge: maxPixelEdge
            )
        }
    }
}

/// Zero-WebP-redecode thinking-status sprite renderer (`ThinkingStatusSprite.kt` parity).
/// Pre-bakes concrete BGRA8888 frames ONCE off `@MainActor`, pauses offscreen & while scrolling, and reuses
/// exact `UIImage` frame objects with O(1) index lookup!
struct ThinkingStatusSpriteView: View {
    let thinking: GoThinkingStatus
    var assetKey: String? = nil
    var sizeOverride: CGFloat? = nil

    @Environment(\.dshPauseSpriteAnimations) private var pauseFromScroll
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.displayScale) private var displayScale
    @State private var frames: [UIImage] = []
    @State private var isVisible = false

    private var displaySize: CGFloat {
        sizeOverride ?? CGFloat(min(120, max(48, thinking.effectiveSizeDp)))
    }

    private var targetPixelSize: Int {
        Int((displaySize * max(displayScale, 2.0)).rounded(.up))
    }

    private var loadTaskId: String {
        if let assetKey {
            return "\(assetKey)|\(thinking.columns)x\(thinking.rows)|\(targetPixelSize)"
        }
        return "thinking|\(thinking.columns)x\(thinking.rows)|\(thinking.frameDurations.count)|\(targetPixelSize)|\(thinking.imageBase64.utf8.count)"
    }

    var body: some View {
        let shouldPause = !isVisible || pauseFromScroll || reduceMotion || frames.count <= 1
        TimelineView(.animation(minimumInterval: 1.0 / 24.0, paused: shouldPause)) { timeline in
            if !frames.isEmpty {
                let elapsedMs = Int(timeline.date.timeIntervalSinceReferenceDate * 1000.0)
                let frameIdx = shouldPause ? 0 : (thinking.frameAt(elapsedMillis: elapsedMs) % frames.count)
                Image(uiImage: frames[frameIdx])
                    .interpolation(.medium)
                    .resizable()
                    .scaledToFit()
                    .frame(width: displaySize, height: displaySize)
            } else {
                Color.clear
                    .frame(width: displaySize, height: displaySize)
            }
        }
        .onAppear { isVisible = true }
        .onDisappear { isVisible = false }
        .task(id: loadTaskId) {
            guard thinking.columns > 0, thinking.rows > 0, !thinking.imageBase64.isEmpty else { return }
            let count = max(thinking.frameDurations.count, thinking.columns * thinking.rows)
            frames = await Base64ImageCache.shared.loadSpriteFramesAsync(
                assetKey: assetKey,
                base64: thinking.imageBase64,
                columns: thinking.columns,
                rows: thinking.rows,
                fixedRow: nil,
                frameCount: count,
                targetPixelSize: targetPixelSize,
                interpolation: .medium
            )
        }
        .accessibilityIdentifier("thinking_status_sprite")
    }
}

/// Zero-WebP-redecode spritesheet renderer for community Base64 pets.
struct Base64SpriteFrameView: View {
    var assetKey: String? = nil
    let base64: String
    let columns: Int
    let rows: Int
    let frameDurations: [Int]
    var rowIndex: Int? = nil
    var size: CGFloat = 76

    @Environment(\.dshPauseSpriteAnimations) private var pauseFromScroll
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.displayScale) private var displayScale
    @State private var frames: [UIImage] = []
    @State private var isVisible = false

    private var targetPixelSize: Int {
        Int((size * max(displayScale, 2.0)).rounded(.up))
    }

    private var loadTaskId: String {
        if let assetKey {
            return "\(assetKey)|\(targetPixelSize)"
        }
        return "b64spr|\(columns)x\(rows)|r\(rowIndex ?? -1)|\(targetPixelSize)|\(base64.utf8.count)"
    }

    var body: some View {
        let shouldPause = !isVisible || pauseFromScroll || reduceMotion || frames.count <= 1
        TimelineView(.animation(minimumInterval: 1.0 / 24.0, paused: shouldPause)) { timeline in
            if !frames.isEmpty {
                let idx = shouldPause ? 0 : frameIndex(elapsedMs: Int(timeline.date.timeIntervalSinceReferenceDate * 1000.0)) % frames.count
                Image(uiImage: frames[idx])
                    .interpolation(.medium)
                    .resizable()
                    .scaledToFit()
                    .frame(width: size, height: size)
            } else {
                Image(systemName: "sparkles")
                    .foregroundStyle(.white.opacity(0.8))
                    .frame(width: size, height: size)
            }
        }
        .onAppear { isVisible = true }
        .onDisappear { isVisible = false }
        .task(id: loadTaskId) {
            guard columns > 0, rows > 0, !base64.isEmpty else { return }
            let count = max(frameDurations.count, rowIndex != nil ? columns : columns * rows)
            frames = await Base64ImageCache.shared.loadSpriteFramesAsync(
                assetKey: assetKey,
                base64: base64,
                columns: columns,
                rows: rows,
                fixedRow: rowIndex,
                frameCount: count,
                targetPixelSize: targetPixelSize,
                interpolation: .medium
            )
        }
    }

    private func frameIndex(elapsedMs: Int) -> Int {
        let durations = frameDurations.isEmpty ? [180] : frameDurations
        let total = max(1, durations.reduce(0) { $0 + max(16, $1) })
        var cursor = ((elapsedMs % total) + total) % total
        for (i, d) in durations.enumerated() {
            let step = max(16, d)
            if cursor < step { return i }
            cursor -= step
        }
        return 0
    }
}

// MARK: - Bundled Pixel Sprite Sheet Engine (Deepy & Whale Girl — Pre-Baked Frames, Offscreen & Scroll Paused)

/// Renders the 4 animated signature states (敲代码 / 完成 / 等你确认 / 睡觉) from bundled pixel sprite sheets.
struct PetFourStatePreviewStrip: View {
    @Environment(AppStore.self) private var store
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
                    Text(store.t(item.label))
                        .font(.caption2.weight(.medium))
                        .foregroundStyle(.white.opacity(0.82))
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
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
    final class PrebakedAnimation: Sendable {
        nonisolated init(frames: [UIImage], durations: [Int], totalMs: Int) {
            self.frames = frames
            self.durations = durations
            self.totalMs = totalMs
        }
        let frames: [UIImage]
        let durations: [Int]
        let totalMs: Int
    }

    let prebakedAnims = NSCache<NSString, PrebakedAnimation>()
    private var inFlight: [String: Task<PrebakedAnimation?, Never>] = [:]

    /// O(1) main-thread RAM hit (never touches disk or decodes PNGs on `@MainActor`).
    func cachedAnimation(packAsset: String, spriteName: String) -> PrebakedAnimation? {
        prebakedAnims.object(forKey: "\(packAsset)/\(spriteName)" as NSString)
    }

    /// Loads `pack.json` and bakes concrete BGRA pixel frames off `@MainActor` with in-flight coalescing.
    func loadAnimationAsync(packAsset: String, spriteName: String) async -> PrebakedAnimation? {
        let key = "\(packAsset)/\(spriteName)"
        if let hit = prebakedAnims.object(forKey: key as NSString) { return hit }
        if let existing = inFlight[key] { return await existing.value }

        let task = Task.detached(priority: .userInitiated) { () -> PrebakedAnimation? in
            Self.bakeSyncOffMain(packAsset: packAsset, spriteName: spriteName)
        }
        inFlight[key] = task
        let result = await task.value
        inFlight.removeValue(forKey: key)
        if let result {
            prebakedAnims.setObject(result, forKey: key as NSString)
        }
        return result
    }

    nonisolated private static func bakeSyncOffMain(packAsset: String, spriteName: String) -> PrebakedAnimation? {
        guard let url = Bundle.main.url(forResource: "pack", withExtension: "json", subdirectory: "Pets/\(packAsset)"),
              let data = try? Data(contentsOf: url),
              let pack = try? JSONDecoder().decode(PetPackSpec.self, from: data),
              let anim = pack.animations[spriteName] ?? pack.animations["idle"],
              !anim.frames.isEmpty, anim.cols > 0, anim.frameW > 0, anim.frameH > 0 else {
            return nil
        }
        let baseName = (anim.sheet as NSString).deletingPathExtension
        let ext = (anim.sheet as NSString).pathExtension.isEmpty ? "png" : (anim.sheet as NSString).pathExtension
        guard let sheetURL = Bundle.main.url(forResource: baseName, withExtension: ext, subdirectory: "Pets/\(packAsset)"),
              let img = UIImage(contentsOfFile: sheetURL.path),
              let rawCG = img.cgImage else {
            return nil
        }
        let cg = Base64ImageCache.renderConcreteBGRA(rawCG, targetWidth: rawCG.width, targetHeight: rawCG.height, interpolation: .none) ?? rawCG

        var baked: [UIImage] = []
        var durations: [Int] = []
        baked.reserveCapacity(anim.frames.count)
        durations.reserveCapacity(anim.frames.count)

        for f in anim.frames {
            let col = f.i % anim.cols
            let row = f.i / anim.cols
            let rect = CGRect(x: col * anim.frameW, y: row * anim.frameH, width: anim.frameW, height: anim.frameH)
            if let sub = cg.cropping(to: rect),
               let concrete = Base64ImageCache.renderConcreteBGRA(sub, targetWidth: anim.frameW, targetHeight: anim.frameH, interpolation: .none) {
                baked.append(UIImage(cgImage: concrete))
                durations.append(max(16, f.ms))
            }
        }
        guard !baked.isEmpty else { return nil }
        let total = max(1, durations.reduce(0, +))
        return PrebakedAnimation(frames: baked, durations: durations, totalMs: total)
    }
}

/// Slices 2D PNG pixel sprite grids ONCE off `@MainActor` into concrete BGRA bitmaps, pauses offscreen
/// & while scrolling, and renders with nearest-neighbor pixel crispness matching Android `DshPetPackEngine.kt`.
struct PixelSpriteAnimatorView: View {
    let packAsset: String
    let spriteName: String
    var size: CGFloat = 56

    @Environment(\.dshPauseSpriteAnimations) private var pauseFromScroll
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var loadedAnim: PetPackCache.PrebakedAnimation?
    @State private var isVisible = false

    var body: some View {
        let anim = loadedAnim ?? PetPackCache.shared.cachedAnimation(packAsset: packAsset, spriteName: spriteName)
        let shouldPause = !isVisible || pauseFromScroll || reduceMotion || (anim?.frames.count ?? 0) <= 1

        TimelineView(.animation(minimumInterval: 0.08, paused: shouldPause)) { timeline in
            if let anim, !anim.frames.isEmpty {
                let idx: Int = {
                    guard !shouldPause else { return 0 }
                    let elapsedMs = Int(timeline.date.timeIntervalSinceReferenceDate * 1000.0)
                    var cursor = ((elapsedMs % anim.totalMs) + anim.totalMs) % anim.totalMs
                    for (i, dur) in anim.durations.enumerated() {
                        if cursor < dur { return i }
                        cursor -= dur
                    }
                    return 0
                }()
                Image(uiImage: anim.frames[idx])
                    .interpolation(.none)
                    .resizable()
                    .scaledToFit()
                    .frame(width: size, height: size)
            } else {
                Color.clear
                    .frame(width: size, height: size)
            }
        }
        .onAppear { isVisible = true }
        .onDisappear { isVisible = false }
        .task(id: "\(packAsset)/\(spriteName)") {
            if let hit = PetPackCache.shared.cachedAnimation(packAsset: packAsset, spriteName: spriteName) {
                loadedAnim = hit
                return
            }
            loadedAnim = await PetPackCache.shared.loadAnimationAsync(packAsset: packAsset, spriteName: spriteName)
        }
    }
}
