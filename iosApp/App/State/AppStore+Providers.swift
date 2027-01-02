import DSHarnessCore
import Foundation

extension AppStore {
    // MARK: - Provider & Keychain & Balance

    func hasApiKey(for providerId: String) -> Bool {
        configuredKeyProviderIds.contains(providerId) || !(secrets.load(account: "api.key.\(providerId)") ?? "").isEmpty
    }

    func loadApiKey(for providerId: String) -> String {
        secrets.load(account: "api.key.\(providerId)") ?? ""
    }

    @discardableResult
    func saveApiKey(_ key: String, for providerId: String) -> Bool {
        let trimmed = key.trimmingCharacters(in: .whitespacesAndNewlines)
        if trimmed.isEmpty {
            secrets.delete(account: "api.key.\(providerId)")
            configuredKeyProviderIds.remove(providerId)
            return true
        }
        do {
            try secrets.save(secret: trimmed, account: "api.key.\(providerId)")
            let verified = secrets.load(account: "api.key.\(providerId)") == trimmed
            if verified {
                configuredKeyProviderIds.insert(providerId)
                return true
            } else {
                showToast("API Key 保存校验失败，请重试")
                return false
            }
        } catch {
            showToast("API Key 保存失败：\(error.localizedDescription)")
            return false
        }
    }

    func refreshConfiguredKeyFlags() {
        configuredKeyProviderIds = Set(providers.compactMap { p in
            let k = secrets.load(account: "api.key.\(p.id)") ?? ""
            return k.isEmpty ? nil : p.id
        })
    }

    @discardableResult
    func upsertProvider(_ profile: ApiProviderProfile, apiKey: String) -> Bool {
        if let idx = providers.firstIndex(where: { $0.id == profile.id }) {
            providers[idx] = profile
        } else {
            providers.append(profile)
        }
        activeProviderId = profile.id
        let keySaved = saveApiKey(apiKey, for: profile.id)
        if !hasApiKey(for: profile.id), let fallback = activeSelectablePhoneModel {
            activeProviderId = fallback.provider.id
        }
        persistProviders()
        return keySaved
    }

    func deleteProvider(_ id: String) {
        guard id != ApiProviderProfile.defaultDeepSeek.id else {
            showToast("内置 DeepSeek 官方供应商不可删除")
            return
        }
        providers.removeAll { $0.id == id }
        secrets.delete(account: "api.key.\(id)")
        configuredKeyProviderIds.remove(id)
        if providers.isEmpty { providers = [.defaultDeepSeek] }
        if activeProviderId == id { activeProviderId = providers[0].id }
        persistProviders()
    }

    func selectModel(_ modelId: String, providerId: String) {
        activeProviderId = providerId
        if let idx = providers.firstIndex(where: { $0.id == providerId }) {
            providers[idx].selectedModel = modelId
            if !providers[idx].models.contains(modelId) {
                providers[idx].models.insert(modelId, at: 0)
            }
        }
        persistProviders()
    }

    /// Strict official DeepSeek balance query: only uses keys belonging strictly to `api.deepseek.com` so relay keys never leak.
    func refreshDeepSeekBalance() async {
        guard let ds = providers.first(where: {
            URL(string: $0.baseURL)?.host?.lowercased() == "api.deepseek.com"
        }) else {
            showToast("请先在官方 DeepSeek（api.deepseek.com）供应商配置 API Key")
            return
        }
        let key = loadApiKey(for: ds.id)
        guard !key.isEmpty else {
            showToast("请先填写官方 DeepSeek API Key")
            return
        }
        isLoadingBalance = true
        defer { isLoadingBalance = false }
        do {
            let info = try await mediaClient.fetchDeepSeekBalance(apiKey: key)
            deepSeekBalance = info
            if info.isLowBalance {
                showToast("⚠️ DeepSeek 余额较低（\(info.currency) \(info.totalBalance)）")
            }
        } catch {
            showToast("余额查询失败：\(error.localizedDescription)")
        }
    }

    func setReasoningEffort(_ effort: ReasoningEffort) {
        reasoningEffort = effort
        userDefaults.set(effort.rawValue, forKey: Keys.effort)
    }

    func toggleFastBoost() {
        fastBoost.toggle()
        userDefaults.set(fastBoost, forKey: Keys.fastBoost)
    }

    func setTaskMode(_ mode: ChatTaskMode) {
        guard !isDesktopMode else { return }
        let convId = activeConversation.id
        if let idx = conversations.firstIndex(where: { $0.id == convId }) {
            guard conversations[idx].taskMode != mode else { return }
            conversations[idx].taskMode = mode
            persistConversation(convId)
        }
    }

    func setPermissionMode(_ mode: LocalPermissionMode) {
        permissionMode = mode
        userDefaults.set(mode.rawValue, forKey: Keys.permissionMode)
    }

    func setLanguagePreference(_ lang: AppLanguagePreference) {
        languagePreference = lang
        userDefaults.set(lang.rawValue, forKey: Keys.language)
    }

    func setSystemToolsEnabled(_ enabled: Bool) {
        var settings = nativeCapabilitySettings
        settings.systemActions = enabled
        settings.calendarAndReminders = enabled
        nativeCapabilitySettings = settings
    }

}
