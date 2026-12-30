import DSHarnessCore
import Foundation

extension AppStore {
    // MARK: - Plugins & DeepSeek Import

    func setPluginSafeMode(_ enabled: Bool) {
        pluginSafeMode = enabled
        userDefaults.set(enabled, forKey: Keys.pluginSafeMode)
        showToast(enabled ? "已开启安全模式（暂挂全部插件）" : "已退出安全模式")
    }

    func setCustomMarketplaceURL(_ urlString: String) {
        customMarketplaceURL = urlString.trimmingCharacters(in: .whitespacesAndNewlines)
        userDefaults.set(customMarketplaceURL, forKey: Keys.customMarketplaceURL)
    }

    func refreshMarketplace() async {
        isRefreshingMarketplace = true
        defer { isRefreshingMarketplace = false }
        do {
            let targetURL = URL(string: customMarketplaceURL) ?? GoPluginMarketplace.officialCatalogURL
            let doc = try await GoPluginMarketplace.fetchCatalog(from: targetURL)
            marketplaceEntries = doc.plugins
        } catch {
            showToast("拉取远程插件目录失败，已展示内置精选插件")
        }
    }

    func installPluginJSON(_ raw: String) throws {
        let plugin = try GoPluginCodec.decode(raw)
        if let idx = installedPlugins.firstIndex(where: { $0.id == plugin.id }) {
            installedPlugins[idx] = plugin
        } else {
            installedPlugins.insert(plugin, at: 0)
        }
        // Invalidate cached preview bitmaps for this plugin ID so same-version image updates refresh immediately!
        #if canImport(UIKit)
        Base64ImageCache.shared.invalidatePluginAssets(pluginId: plugin.id)
        #endif
        // Exclusive activation for pet, theme, and thinking plugins
        if plugin.pet != nil {
            for other in installedPlugins where other.pet != nil && other.id != plugin.id {
                enabledPluginIds.remove(other.id)
            }
        }
        if plugin.thinking != nil {
            for other in installedPlugins where other.thinking != nil && other.id != plugin.id {
                enabledPluginIds.remove(other.id)
            }
        }
        enabledPluginIds.insert(plugin.id)
        persistPlugins()
        showToast("已安装并启用「\(plugin.name)」")
    }

    func togglePlugin(_ id: String) {
        if enabledPluginIds.contains(id) {
            enabledPluginIds.remove(id)
        } else {
            if let target = installedPlugins.first(where: { $0.id == id }) {
                if target.pet != nil {
                    for other in installedPlugins where other.pet != nil && other.id != id {
                        enabledPluginIds.remove(other.id)
                    }
                }
                if target.theme != nil {
                    for other in installedPlugins where other.theme != nil && other.id != id {
                        enabledPluginIds.remove(other.id)
                    }
                }
                if target.thinking != nil {
                    for other in installedPlugins where other.thinking != nil && other.id != id {
                        enabledPluginIds.remove(other.id)
                    }
                }
            }
            enabledPluginIds.insert(id)
        }
        persistPlugins()
    }

    func uninstallPlugin(_ id: String) {
        installedPlugins.removeAll { $0.id == id }
        enabledPluginIds.remove(id)
        persistPlugins()
    }

    func importDeepSeekExport(data: Data) {
        do {
            let imported = try DeepSeekChatImporter.importConversations(from: data)
            guard !imported.isEmpty else {
                showToast("未在文件中识别到可导入的 DeepSeek 会话")
                return
            }
            let proposedOrder = imported.map(\.id) + historyConversations.map(\.id)
            let batchResult = conversationDiskStore.saveConversationsSync(imported, orderedIds: proposedOrder)
            let savedSet = Set(batchResult.savedIds)
            let persisted = imported.filter { savedSet.contains($0.id) }
            guard !persisted.isEmpty else {
                showToast("导入失败：无法写入本地会话存储（请检查设备可用空间）")
                return
            }
            conversations.insert(contentsOf: persisted, at: 0)
            activeConversationId = persisted.first?.id
            if batchResult.failedIds.isEmpty {
                showToast("成功导入 \(persisted.count) 条 DeepSeek 对话")
            } else {
                showToast("已导入 \(persisted.count) 条对话，\(batchResult.failedIds.count) 条写入失败")
            }
        } catch {
            showToast("导入失败：\(error.localizedDescription)")
        }
    }

    // MARK: - Appearance & Updates

    func setVisualTheme(_ theme: AppVisualTheme) {
        visualTheme = theme
        userDefaults.set(theme.rawValue, forKey: Keys.visualTheme)
    }

    func setGlassIntensity(_ intensity: GlassIntensityPreference) {
        glassIntensity = intensity
        userDefaults.set(intensity.rawValue, forKey: Keys.glassIntensity)
    }

    func setFeatureTileIconStyle(_ style: FeatureTileIconStyle) {
        featureTileIconStyle = style
        userDefaults.set(style.rawValue, forKey: Keys.featureTileIconStyle)
    }

    func setColorSchemePreference(_ pref: AppColorSchemePreference) {
        colorSchemePreference = pref
        userDefaults.set(pref.rawValue, forKey: Keys.colorScheme)
    }

    /// Selecting an official OKLCH preset disables conflicting accent-overriding theme plugins so the user's pick ALWAYS takes effect immediately!
    func selectAccent(id: String) {
        accentId = id
        userDefaults.set(id, forKey: Keys.accentId)
        for p in installedPlugins where p.theme != nil && enabledPluginIds.contains(p.id) {
            enabledPluginIds.remove(p.id)
        }
        persistPlugins()
    }

    func setCustomAccent(_ rgb: DshRGB) {
        customAccentRGB = rgb
        accentId = DshAccent.customId
        userDefaults.set(accentId, forKey: Keys.accentId)
        userDefaults.set(rgb.hexString, forKey: Keys.customAccentHex)
        for p in installedPlugins where p.theme != nil && enabledPluginIds.contains(p.id) {
            enabledPluginIds.remove(p.id)
        }
        persistPlugins()
    }

    func setAppIcon(_ icon: OfficialAppIcon) {
        selectedAppIcon = icon
        userDefaults.set(icon.rawValue, forKey: Keys.appIcon)
    }

    func setSlimMode(_ enabled: Bool) {
        slimMode = enabled
        userDefaults.set(enabled, forKey: Keys.slimMode)
    }

    func setAutoCheckUpdates(_ enabled: Bool) {
        autoCheckUpdates = enabled
        userDefaults.set(enabled, forKey: Keys.autoCheckUpdate)
    }

    func setUpdateRepo(_ repo: String) {
        let trimmed = repo.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return }
        updateRepo = trimmed
        userDefaults.set(trimmed, forKey: Keys.updateRepo)
    }

    func ignoreUpdateTag(_ tag: String) {
        ignoredUpdateTag = tag
        userDefaults.set(tag, forKey: Keys.ignoredUpdateTag)
        showUpdateSheet = false
    }

    func checkForUpdates(silentIfLatest: Bool = false) async {
        #if APPSTORE
        if !silentIfLatest {
            updateCheckMessage = "当前版本 v\(currentAppVersionString) 通过 App Store / TestFlight 分发与更新"
        }
        return
        #else
        isCheckingUpdate = true
        defer { isCheckingUpdate = false }
        do {
            let info = try await AppUpdateChecker.checkLatest(repo: updateRepo, currentVersion: currentAppVersionString)
            latestRelease = info
            if info.isUpdateAvailable {
                updateCheckMessage = "发现新版本 \(info.tagName)"
                let lastPrompt = userDefaults.double(forKey: Keys.lastUpdatePromptAt)
                let cooledDown = Date().timeIntervalSince1970 - lastPrompt > 6 * 3600
                if !silentIfLatest || (info.tagName != ignoredUpdateTag && cooledDown) {
                    userDefaults.set(Date().timeIntervalSince1970, forKey: Keys.lastUpdatePromptAt)
                    showUpdateSheet = true
                }
            } else if !silentIfLatest {
                updateCheckMessage = "当前已是最新版本 v\(currentAppVersionString)"
            }
        } catch {
            if !silentIfLatest {
                updateCheckMessage = "检查更新失败：\(error.localizedDescription)"
            }
        }
        #endif
    }

    func showToast(_ message: String) {
        bannerToast = message
        Task {
            try? await Task.sleep(for: .seconds(2.6))
            if bannerToast == message { bannerToast = nil }
        }
    }

}
