import DSHarnessCore
import Foundation

extension AppStore {
    // MARK: - Desktop Pairing, Environment Separation, Live WebSocket & Remote Sessions

    func switchWorkspaceEnvironment(_ env: AppWorkspaceEnvironment, autoSync: Bool = true) {
        if env == .desktop && !hasActiveDesktopConnection {
            workspaceEnvironment = .phone
            userDefaults.set(AppWorkspaceEnvironment.phone.rawValue, forKey: Keys.workspaceEnvironment)
            return
        }
        workspaceEnvironment = env
        userDefaults.set(env.rawValue, forKey: Keys.workspaceEnvironment)
        if env == .desktop {
            if autoSync {
                Task {
                    await reconnectDesktop(forceRestartTunnel: !desktopEventsConnected)
                    await refreshDesktopCatalogs()
                    if let sid = activeRemoteSessionId {
                        await loadRemoteSessionHistory(sessionId: sid, silent: true)
                        await loadRemoteSessionExtras(sessionId: sid)
                    }
                }
            }
        } else {
            if activeConversationId == nil || conversations.first(where: { $0.id == activeConversationId })?.isRemote == true {
                let local = historyConversations.first(where: { !$0.isArchived }) ?? historyConversations.first
                if let local {
                    activeConversationId = local.id
                } else {
                    createNewConversation()
                }
            }
        }
    }

    func pairDesktop(source: String, gatewayOrigin: String?, deviceName: String? = nil) async throws {
        let payload = try DesktopPairingParser.parse(source, gatewayOrigin: gatewayOrigin)
        let label = (deviceName?.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty == false)
            ? deviceName!.trimmingCharacters(in: .whitespacesAndNewlines)
            : currentDeviceName()
        let cred = try await desktopClient.pair(payload: payload, deviceName: label)
        persistDesktopCredential(cred)
        desktopStatusMessage = "已连接电脑端：\(cred.origin)"
        switchWorkspaceEnvironment(.desktop, autoSync: false)
        await refreshRemoteSessions()
        await refreshDesktopCatalogs()
        await refreshDesktopExtensions()
        await refreshDesktopProviders()
        startDesktopEventsLoop()
    }

    func persistDesktopCredential(_ cred: DesktopCredential) {
        desktopCredential = cred
        if let data = try? JSONEncoder().encode(cred), let str = String(data: data, encoding: .utf8) {
            try? secrets.save(secret: str, account: Keys.desktopCredentialAccount)
        }
    }

    func disconnectDesktop() {
        let oldInstanceId = desktopCredential?.instanceId
        desktopEventsTask?.cancel()
        desktopEventsTask = nil
        desktopDebounceRefreshTask?.cancel()
        desktopDebounceRefreshTask = nil
        for task in desktopDebounceRefreshTasksBySessionId.values { task.cancel() }
        desktopDebounceRefreshTasksBySessionId = [:]
        activeDesktopSendRequestIdsBySessionId = [:]
        Task { await desktopClient.disconnect() }
        desktopCredential = nil
        workspaceEnvironment = .phone
        userDefaults.set(AppWorkspaceEnvironment.phone.rawValue, forKey: Keys.workspaceEnvironment)
        desktopEventsConnected = false
        desktopSyncError = nil
        remoteHistoryError = nil
        remoteWorkspaces = []
        selectedRemoteWorkspaceId = nil
        activeRemoteSessionId = nil
        remoteSessions = []
        remoteMessagesBySessionId = [:]
        remoteHasMoreBySessionId = [:]
        remoteEarliestSeqBySessionId = [:]
        remoteTodosBySessionId = [:]
        remoteSyncedUpdatedAtBySessionId = [:]
        remoteHistoryVerifiedAtBySessionId = [:]
        remoteExtrasSyncedAtBySessionId = [:]
        hasSyncedDesktopListInSession = false
        for task in remoteLiveFlushTasksBySessionId.values { task.cancel() }
        remoteLiveFlushTasksBySessionId = [:]
        remoteLiveLastFlushAtBySessionId = [:]
        liveRemoteStreamMessagesBySessionId = [:]
        remoteLiveTurnKeysBySessionId = [:]
        remoteLiveBlocksBySessionId = [:]
        remoteLiveToolCallsBySessionId = [:]
        composerStatesByConv = composerStatesByConv.filter { !$0.key.hasPrefix("desktop-") }
        remoteSessionModels = nil
        remoteModelCatalog = nil
        remoteAgentPresets = []
        remoteTodos = []
        remoteCommands = []
        desktopProviders = []
        pendingQuestions = []
        pendingApprovals = []
        desktopPlugins = []
        desktopAutomations = []
        remoteRoots = []
        secrets.delete(account: Keys.desktopCredentialAccount)
        if let oldInstanceId {
            clearDesktopCacheFromDisk(instanceId: oldInstanceId)
        }
        desktopStatusMessage = nil
        if activeConversationId == nil || conversations.first(where: { $0.id == activeConversationId })?.isRemote == true {
            let local = historyConversations.first(where: { !$0.isArchived }) ?? historyConversations.first
            if let local {
                activeConversationId = local.id
            } else {
                createNewConversation()
            }
        }
    }

    func startNewDesktopSession(workspaceId: String? = nil) {
        if let wsId = workspaceId {
            selectedRemoteWorkspaceId = wsId
        }
        activeRemoteSessionId = nil
        clearComposerState(for: "desktop-draft")
        remoteHistoryError = nil
        remoteTodos = []
        remoteCommands = []
        pendingQuestions = []
        pendingApprovals = []
        if workspaceEnvironment != .desktop && desktopCredential != nil {
            switchWorkspaceEnvironment(.desktop)
        }
    }

    func selectRemoteSession(_ sessionId: String) {
        let switching = activeRemoteSessionId != sessionId
        if switching {
            pendingQuestions = []
            pendingApprovals = []
            remoteCommands = []
        }
        activeRemoteSessionId = sessionId
        remoteHistoryError = nil
        if workspaceEnvironment != .desktop && desktopCredential != nil {
            workspaceEnvironment = .desktop
            userDefaults.set(AppWorkspaceEnvironment.desktop.rawValue, forKey: Keys.workspaceEnvironment)
        }

        // 1. Hydrate immediately from memory or per-session disk cache (zero spinner on previously opened sessions!)
        if remoteMessagesBySessionId[sessionId] == nil {
            hydrateRemoteSessionFromDisk(sessionId: sessionId)
        }
        remoteTodos = remoteTodosBySessionId[sessionId] ?? []
        saveDesktopIndexCacheToDisk()

        let summary = remoteSessions.first(where: { $0.id == sessionId })
        let hasCached = remoteMessagesBySessionId[sessionId] != nil
        let isFresh = isRemoteSessionHistoryFresh(sessionId: sessionId, summary: summary)
        let extrasFresh = (summary?.running != true) &&
            (remoteExtrasSyncedAtBySessionId[sessionId].map { Date().timeIntervalSince($0) < 45 } ?? false)

        if !switching && hasCached && isFresh && extrasFresh {
            return
        }

        Task {
            if !hasCached || !isFresh {
                await loadRemoteSessionHistory(sessionId: sessionId, silent: hasCached)
            }
            if !extrasFresh || summary?.running == true {
                await loadRemoteSessionExtras(sessionId: sessionId)
            }
        }
    }

    private func isRemoteSessionHistoryFresh(sessionId: String, summary: RemoteSessionSummary?) -> Bool {
        guard remoteMessagesBySessionId[sessionId] != nil else { return false }
        if summary?.running == true { return false }
        guard let syncedUpdatedAt = remoteSyncedUpdatedAtBySessionId[sessionId] else { return false }
        let serverUpdatedAt = summary?.updatedAtMs ?? 0
        if serverUpdatedAt > syncedUpdatedAt { return false }
        // If we already refreshed the session roster in this app run (or synced this session recently),
        // an unchanged `updatedAtMs` guarantees zero new messages on the desktop!
        if hasSyncedDesktopListInSession { return true }
        if let verifiedAt = remoteHistoryVerifiedAtBySessionId[sessionId],
           Date().timeIntervalSince(verifiedAt) < 120 {
            return true
        }
        return false
    }

    func openRemoteSession(_ summary: RemoteSessionSummary) {
        selectRemoteSession(summary.id)
    }

    @discardableResult
    func loadRemoteSessionHistory(sessionId: String, silent: Bool = false) async -> Bool {
        guard desktopCredential != nil else { return false }
        let showSpinner = !silent && (remoteMessagesBySessionId[sessionId]?.isEmpty ?? true)
        if showSpinner {
            isLoadingRemoteHistory = true
            remoteHistoryError = nil
        }
        defer { if showSpinner { isLoadingRemoteHistory = false } }
        do {
            let payload = try await desktopClient.fetchSessionHistory(sessionId: sessionId, maxMessages: 100)
            let knownUpdatedAt = remoteSessions.first(where: { $0.id == sessionId })?.updatedAtMs ?? Int64(Date().timeIntervalSince1970 * 1000)
            remoteMessagesBySessionId[sessionId] = payload.messages
            remoteHasMoreBySessionId[sessionId] = payload.hasMore
            if let earliest = payload.earliestSeq {
                remoteEarliestSeqBySessionId[sessionId] = earliest
            }
            remoteTodosBySessionId[sessionId] = payload.todos
            remoteSyncedUpdatedAtBySessionId[sessionId] = knownUpdatedAt
            remoteHistoryVerifiedAtBySessionId[sessionId] = Date()
            if activeRemoteSessionId == sessionId {
                remoteTodos = payload.todos
                remoteHistoryError = nil
            }
            desktopSyncError = nil
            saveRemoteSessionCacheToDisk(
                sessionId: sessionId,
                messages: payload.messages,
                hasMore: payload.hasMore,
                earliestSeq: payload.earliestSeq,
                todos: payload.todos,
                syncedUpdatedAtMs: knownUpdatedAt
            )
            return true
        } catch {
            if activeRemoteSessionId == sessionId && (remoteMessagesBySessionId[sessionId]?.isEmpty ?? true) {
                remoteHistoryError = error.localizedDescription
            }
            desktopSyncError = error.localizedDescription
            if !silent { showToast("拉取桌面会话历史失败：\(error.localizedDescription)") }
            return false
        }
    }

    func loadOlderRemoteMessages() async {
        guard let sid = activeRemoteSessionId,
              remoteHasMoreBySessionId[sid] == true,
              let beforeSeq = remoteEarliestSeqBySessionId[sid],
              !isLoadingOlderRemoteHistory else { return }
        isLoadingOlderRemoteHistory = true
        defer { isLoadingOlderRemoteHistory = false }
        do {
            let older = try await desktopClient.fetchSessionHistory(sessionId: sid, beforeSeq: beforeSeq, maxMessages: 30)
            let existing = remoteMessagesBySessionId[sid] ?? []
            let existingIds = Set(existing.map(\.id))
            let uniqueOlder = older.messages.filter { !existingIds.contains($0.id) }
            let merged = uniqueOlder + existing
            remoteMessagesBySessionId[sid] = merged
            remoteHasMoreBySessionId[sid] = older.hasMore
            let updatedEarliest = older.earliestSeq.map { min(beforeSeq, $0) } ?? beforeSeq
            remoteEarliestSeqBySessionId[sid] = updatedEarliest
            let knownUpdatedAt = remoteSyncedUpdatedAtBySessionId[sid]
                ?? remoteSessions.first(where: { $0.id == sid })?.updatedAtMs
                ?? Int64(Date().timeIntervalSince1970 * 1000)
            saveRemoteSessionCacheToDisk(
                sessionId: sid,
                messages: merged,
                hasMore: older.hasMore,
                earliestSeq: updatedEarliest,
                todos: remoteTodosBySessionId[sid] ?? remoteTodos,
                syncedUpdatedAtMs: knownUpdatedAt
            )
        } catch {
            showToast("加载更早消息失败：\(error.localizedDescription)")
        }
    }

    func loadRemoteSessionExtras(sessionId: String) async {
        guard desktopCredential != nil else { return }
        async let q = try? desktopClient.pendingQuestions(sessionId: sessionId)
        async let a = try? desktopClient.pendingApprovals(sessionId: sessionId)
        async let cmds = try? desktopClient.fetchSessionCommands(sessionId: sessionId)
        async let models = try? desktopClient.fetchSessionModels(sessionId: sessionId)
        let (rq, ra, rc, rm) = await (q, a, cmds, models)
        remoteExtrasSyncedAtBySessionId[sessionId] = Date()
        guard activeRemoteSessionId == sessionId else { return }
        pendingQuestions = rq ?? []
        pendingApprovals = ra ?? []
        remoteCommands = rc ?? []
        if let rm {
            remoteSessionModels = rm
            saveDesktopIndexCacheToDisk()
        }
    }

    func syncRemoteConversation(localConvId: String, sessionId: String) async {
        await loadRemoteSessionHistory(sessionId: sessionId, silent: true)
        await loadRemoteSessionExtras(sessionId: sessionId)
    }

    func refreshRemoteSessionsListOnly() async {
        guard desktopCredential != nil else { return }
        if let sessions = try? await desktopClient.fetchSessions() {
            remoteSessions = sessions
        }
    }

    func refreshRemoteSessions() async {
        guard desktopCredential != nil else { return }
        isRefreshingDesktopSessions = true
        desktopSyncError = nil
        defer { isRefreshingDesktopSessions = false }
        do {
            async let sessionsTask = desktopClient.fetchSessions()
            async let workspacesTask = try? desktopClient.fetchChatWorkspaces()
            async let rootsTask = try? desktopClient.fetchRemoteRoots()
            let sessions = try await sessionsTask
            let workspaces = await workspacesTask
            let roots = await rootsTask
            remoteSessions = sessions
            hasSyncedDesktopListInSession = true
            if let workspaces { remoteWorkspaces = workspaces }
            if let roots { remoteRoots = roots }

            // Clear stale selection if removed on desktop
            if let wsId = selectedRemoteWorkspaceId, !remoteWorkspaces.contains(where: { $0.id == wsId }) {
                selectedRemoteWorkspaceId = nil
            }
            if let sid = activeRemoteSessionId, !sessions.contains(where: { $0.id == sid }) {
                activeRemoteSessionId = nil
            }
            saveDesktopIndexCacheToDisk()

            // Only re-fetch active session history if it actually changed on desktop, is running, or isn't cached yet
            if let sid = activeRemoteSessionId {
                let summary = sessions.first(where: { $0.id == sid })
                if !isRemoteSessionHistoryFresh(sessionId: sid, summary: summary) {
                    await loadRemoteSessionHistory(sessionId: sid, silent: remoteMessagesBySessionId[sid] != nil)
                }
                let extrasFresh = (summary?.running != true) &&
                    (remoteExtrasSyncedAtBySessionId[sid].map { Date().timeIntervalSince($0) < 45 } ?? false)
                if !extrasFresh {
                    await loadRemoteSessionExtras(sessionId: sid)
                }
            } else if remoteSessionModels == nil, let sampleSid = visibleRemoteSessions.first?.id {
                if let sampleModels = try? await desktopClient.fetchSessionModels(sessionId: sampleSid) {
                    remoteSessionModels = sampleModels
                    saveDesktopIndexCacheToDisk()
                }
            }
            desktopStatusMessage = "已同步 \(remoteWorkspaces.count) 个桌面工作区 · \(visibleRemoteSessions.count) 条会话"
        } catch {
            desktopSyncError = error.localizedDescription
            desktopStatusMessage = error.localizedDescription
        }
    }

    // MARK: - Persistent Per-Computer Desktop Cache (Instant Cold Launch & Session Switching)

    private struct DesktopIndexCache: Codable {
        let workspaces: [RemoteChatWorkspace]
        let sessions: [RemoteSessionSummary]
        let roots: [RemoteWorkspaceRoot]
        let modelCatalog: RemoteSessionModels?
        let sessionModels: RemoteSessionModels?
        let activeSessionId: String?
        let selectedWorkspaceId: String?
        let savedAt: Date
    }

    private struct DesktopSessionHistoryCache: Codable {
        let messages: [ChatMessage]
        let hasMore: Bool
        let earliestSeq: Int?
        let todos: [RemoteTodoItem]
        let syncedUpdatedAtMs: Int64
        let savedAt: Date
    }

    private func desktopCacheDirectory(instanceId: String) -> URL? {
        let safeId = instanceId.unicodeScalars.map { CharacterSet.alphanumerics.contains($0) ? Character($0) : "_" }
        let base = storageRootURL?.appendingPathComponent("Caches", isDirectory: true)
            ?? FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask).first
        return base?
            .appendingPathComponent("dsh-desktop-cache", isDirectory: true)
            .appendingPathComponent(String(safeId), isDirectory: true)
    }

    private func desktopSessionCacheFile(instanceId: String, sessionId: String) -> URL? {
        guard let base = desktopCacheDirectory(instanceId: instanceId) else { return nil }
        let safeSid = sessionId.unicodeScalars.map { CharacterSet.alphanumerics.contains($0) ? Character($0) : "_" }
        return base.appendingPathComponent("sessions", isDirectory: true)
            .appendingPathComponent("\(String(safeSid)).json")
    }

    func restoreDesktopCacheFromDisk(instanceId: String) {
        guard let dir = desktopCacheDirectory(instanceId: instanceId) else { return }
        let indexURL = dir.appendingPathComponent("index.json")
        guard let data = try? Data(contentsOf: indexURL),
              let snap = try? JSONDecoder().decode(DesktopIndexCache.self, from: data) else { return }
        if remoteWorkspaces.isEmpty { remoteWorkspaces = snap.workspaces }
        if remoteSessions.isEmpty { remoteSessions = snap.sessions }
        if remoteRoots.isEmpty { remoteRoots = snap.roots }
        if remoteModelCatalog == nil { remoteModelCatalog = snap.modelCatalog }
        if remoteSessionModels == nil { remoteSessionModels = snap.sessionModels }
        if selectedRemoteWorkspaceId == nil { selectedRemoteWorkspaceId = snap.selectedWorkspaceId }
        if activeRemoteSessionId == nil, let sid = snap.activeSessionId {
            activeRemoteSessionId = sid
            hydrateRemoteSessionFromDisk(sessionId: sid, instanceId: instanceId)
            remoteTodos = remoteTodosBySessionId[sid] ?? []
        }
    }

    private func hydrateRemoteSessionFromDisk(sessionId: String, instanceId: String? = nil) {
        guard let inst = instanceId ?? desktopCredential?.instanceId,
              let fileURL = desktopSessionCacheFile(instanceId: inst, sessionId: sessionId),
              let data = try? Data(contentsOf: fileURL),
              let cached = try? JSONDecoder().decode(DesktopSessionHistoryCache.self, from: data) else { return }
        remoteMessagesBySessionId[sessionId] = cached.messages
        remoteHasMoreBySessionId[sessionId] = cached.hasMore
        if let seq = cached.earliestSeq {
            remoteEarliestSeqBySessionId[sessionId] = seq
        }
        remoteTodosBySessionId[sessionId] = cached.todos
        remoteSyncedUpdatedAtBySessionId[sessionId] = cached.syncedUpdatedAtMs
    }

    private func saveDesktopIndexCacheToDisk() {
        guard let inst = desktopCredential?.instanceId,
              let dir = desktopCacheDirectory(instanceId: inst) else { return }
        let snap = DesktopIndexCache(
            workspaces: remoteWorkspaces,
            sessions: remoteSessions,
            roots: remoteRoots,
            modelCatalog: remoteModelCatalog,
            sessionModels: remoteSessionModels,
            activeSessionId: activeRemoteSessionId,
            selectedWorkspaceId: selectedRemoteWorkspaceId,
            savedAt: Date()
        )
        guard let encoded = try? JSONEncoder().encode(snap) else { return }
        DispatchQueue.global(qos: .utility).async {
            try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
            try? encoded.write(to: dir.appendingPathComponent("index.json"), options: .atomic)
        }
    }

    private func saveRemoteSessionCacheToDisk(
        sessionId: String,
        messages: [ChatMessage],
        hasMore: Bool,
        earliestSeq: Int?,
        todos: [RemoteTodoItem],
        syncedUpdatedAtMs: Int64
    ) {
        guard let inst = desktopCredential?.instanceId,
              let fileURL = desktopSessionCacheFile(instanceId: inst, sessionId: sessionId) else { return }
        let payload = DesktopSessionHistoryCache(
            messages: messages,
            hasMore: hasMore,
            earliestSeq: earliestSeq,
            todos: todos,
            syncedUpdatedAtMs: syncedUpdatedAtMs,
            savedAt: Date()
        )
        guard let encoded = try? JSONEncoder().encode(payload) else { return }
        let sessionsDir = fileURL.deletingLastPathComponent()
        DispatchQueue.global(qos: .utility).async {
            try? FileManager.default.createDirectory(at: sessionsDir, withIntermediateDirectories: true)
            try? encoded.write(to: fileURL, options: .atomic)
            // Trim oldest session cache files if exceeding 80 cached sessions
            if let urls = try? FileManager.default.contentsOfDirectory(
                at: sessionsDir,
                includingPropertiesForKeys: [.contentModificationDateKey],
                options: [.skipsHiddenFiles]
            ), urls.count > 80 {
                let sorted = urls.sorted { a, b in
                    let da = (try? a.resourceValues(forKeys: [.contentModificationDateKey]).contentModificationDate) ?? .distantPast
                    let db = (try? b.resourceValues(forKeys: [.contentModificationDateKey]).contentModificationDate) ?? .distantPast
                    return da < db
                }
                for old in sorted.prefix(urls.count - 80) {
                    try? FileManager.default.removeItem(at: old)
                }
            }
        }
    }

    private func removeRemoteSessionCacheFromDisk(sessionId: String) {
        guard let inst = desktopCredential?.instanceId,
              let fileURL = desktopSessionCacheFile(instanceId: inst, sessionId: sessionId) else { return }
        try? FileManager.default.removeItem(at: fileURL)
    }

    func clearDesktopCacheFromDisk(instanceId: String) {
        guard let dir = desktopCacheDirectory(instanceId: instanceId) else { return }
        try? FileManager.default.removeItem(at: dir)
    }

    func refreshDesktopCatalogs() async {
        guard desktopCredential != nil else { return }
        async let models = try? desktopClient.fetchModelCatalog()
        async let presets = try? desktopClient.fetchAgentPresets()
        var changed = false
        if let m = await models {
            remoteModelCatalog = m
            changed = true
        }
        if let p = await presets { remoteAgentPresets = p }
        if remoteSessionModels == nil, let sid = activeRemoteSessionId ?? visibleRemoteSessions.first?.id {
            if let sm = try? await desktopClient.fetchSessionModels(sessionId: sid) {
                remoteSessionModels = sm
                changed = true
            }
        }
        if changed { saveDesktopIndexCacheToDisk() }
    }

    private func sanitizeRemoteModelSelection(_ selection: RemoteModelSelection) -> RemoteModelSelection {
        if let group = effectiveRemoteModels?.groups.first(where: { $0.id == selection.provider }),
           let targetModel = group.models.first(where: { $0.id == selection.model }) {
            return RemoteModelSelection.resolved(
                provider: selection.provider,
                model: targetModel,
                preferredEffort: selection.reasoningEffort
            )
        }
        return selection
    }

    func applyRemoteModelToServer(sessionId: String, selection: RemoteModelSelection) async throws -> RemoteModelSelection {
        let sanitized = sanitizeRemoteModelSelection(selection)
        do {
            return try await desktopClient.selectSessionModel(sessionId: sessionId, selection: sanitized)
        } catch let DesktopGatewayError.httpError(code, body)
            where code == 400
            && sanitized.reasoningEffort != nil
            && (body.lowercased().contains("reasoning effort") || body.contains("MODEL_UNAVAILABLE")) {
            let plain = RemoteModelSelection(provider: sanitized.provider, model: sanitized.model, reasoningEffort: nil)
            return try await desktopClient.selectSessionModel(sessionId: sessionId, selection: plain)
        }
    }

    func selectRemoteModel(_ selection: RemoteModelSelection) {
        let sanitized = sanitizeRemoteModelSelection(selection)

        if let sid = activeRemoteSessionId {
            preferredRemoteModelBySessionId[sid] = sanitized
            if let prev = remoteSessionModels {
                remoteSessionModels = RemoteSessionModels(current: sanitized, routable: prev.routable, groups: prev.groups)
            }
            let task = Task {
                do {
                    let applied = try await applyRemoteModelToServer(sessionId: sid, selection: sanitized)
                    preferredRemoteModelBySessionId[sid] = applied
                    guard activeRemoteSessionId == sid else { return }
                    let updated = try? await desktopClient.fetchSessionModels(sessionId: sid)
                    guard activeRemoteSessionId == sid else { return }
                    if let updated {
                        remoteSessionModels = updated
                    } else if let prev = remoteSessionModels {
                        remoteSessionModels = RemoteSessionModels(current: applied, routable: prev.routable, groups: prev.groups)
                    }
                    showToast("已切换电脑端模型：\(ModelNameFormatter.displayTitle(for: applied.model))")
                } catch {
                    guard activeRemoteSessionId == sid else { return }
                    showToast("切换电脑端模型失败：\(error.localizedDescription)")
                }
            }
            pendingRemoteModelTask = task
        } else if let prev = remoteModelCatalog {
            remoteModelCatalog = RemoteSessionModels(current: sanitized, routable: prev.routable, groups: prev.groups)
            showToast("新桌面会话将使用：\(ModelNameFormatter.displayTitle(for: sanitized.model))")
        }
    }

    func renameRemoteSession(_ sessionId: String, title: String) {
        let trimmed = title.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return }
        Task {
            do {
                try await desktopClient.renameSession(sessionId: sessionId, title: trimmed)
                if let idx = remoteSessions.firstIndex(where: { $0.id == sessionId }) {
                    remoteSessions[idx].title = trimmed
                }
                showToast(t("已重命名桌面会话"))
            } catch {
                showToast("重命名失败：\(error.localizedDescription)")
            }
        }
    }

    func forkRemoteSession(_ sessionId: String) {
        Task {
            do {
                let forkedId = try await desktopClient.forkSession(sessionId: sessionId)
                await refreshRemoteSessions()
                selectRemoteSession(forkedId)
                showToast(t("已创建桌面会话分支"))
            } catch {
                showToast("创建分支失败：\(error.localizedDescription)")
            }
        }
    }

    func archiveRemoteSession(_ sessionId: String) {
        Task {
            do {
                try await desktopClient.archiveSession(sessionId: sessionId)
                remoteMessagesBySessionId.removeValue(forKey: sessionId)
                remoteTodosBySessionId.removeValue(forKey: sessionId)
                remoteSyncedUpdatedAtBySessionId.removeValue(forKey: sessionId)
                remoteHistoryVerifiedAtBySessionId.removeValue(forKey: sessionId)
                remoteExtrasSyncedAtBySessionId.removeValue(forKey: sessionId)
                removeRemoteSessionCacheFromDisk(sessionId: sessionId)
                if activeRemoteSessionId == sessionId {
                    activeRemoteSessionId = nil
                }
                await refreshRemoteSessions()
                showToast(t("已归档桌面会话"))
            } catch {
                showToast("归档失败：\(error.localizedDescription)")
            }
        }
    }

    func renameRemoteWorkspace(_ workspaceId: String, title: String) {
        let trimmed = title.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return }
        Task {
            do {
                _ = try await desktopClient.renameChatWorkspace(workspaceId: workspaceId, title: trimmed)
                await refreshRemoteSessions()
                showToast(t("已重命名桌面工作区"))
            } catch {
                showToast("重命名失败：\(error.localizedDescription)")
            }
        }
    }

    func deleteRemoteWorkspace(_ workspaceId: String) {
        Task {
            do {
                try await desktopClient.deleteChatWorkspace(workspaceId: workspaceId)
                if selectedRemoteWorkspaceId == workspaceId { selectedRemoteWorkspaceId = nil }
                await refreshRemoteSessions()
                showToast(t("已移除桌面工作区"))
            } catch {
                showToast("移除工作区失败：\(error.localizedDescription)")
            }
        }
    }

    func openDeliveredFile(_ file: DeliveredFile) {
        if let resolved = RemoteAssetPathResolver.resolve(file: file, sessions: remoteSessions, roots: remoteRoots) {
            Task {
                do {
                    var fetched: (data: Data, contentType: String?)?
                    var lastError: Error?

                    // 1. Try `/chat/sessions/:id/asset?path=...` across verbatim + normalized candidates (preserving leading `/`!)
                    for candidate in resolved.assetPathCandidates {
                        do {
                            fetched = try await desktopClient.readChatAsset(sessionId: resolved.sessionId, path: candidate)
                            break
                        } catch let err {
                            lastError = err
                            if case let DesktopGatewayError.httpError(code, _) = err, code == 404 || code == 415 || code == 400 {
                                continue
                            }
                            throw err
                        }
                    }

                    // 2. Fall back to `/roots/:rootId/content?path=...` with root-prefix-stripped relative paths
                    if fetched == nil {
                        for fb in resolved.rootFallbacks {
                            do {
                                fetched = try await desktopClient.readRemoteFileWithMetadata(rootId: fb.rootId, path: fb.path)
                                break
                            } catch let err {
                                lastError = err
                                continue
                            }
                        }
                    }

                    guard let res = fetched else {
                        throw lastError ?? DesktopGatewayError.httpError(404, "PATH_NOT_FOUND")
                    }
                    let data = res.data
                    let mime = res.contentType
                    let previewDir = FileManager.default.temporaryDirectory
                        .appendingPathComponent("dsh-remote-preview/\(UUID().uuidString)", isDirectory: true)
                    try FileManager.default.createDirectory(at: previewDir, withIntermediateDirectories: true)
                    let safeName = file.name.replacingOccurrences(of: "/", with: "_").replacingOccurrences(of: ":", with: "_")
                    let cacheURL = previewDir.appendingPathComponent(safeName.isEmpty ? "file" : safeName)
                    try data.write(to: cacheURL, options: .atomic)
                    let resolvedKind = DeliveredFileKind.infer(from: file.name, mimeType: mime)
                    let isTextKind: Bool = switch resolvedKind {
                    case .html, .svg, .code, .markdown, .csv, .text: true
                    default: false
                    }
                    let inline = isTextKind ? String(data: data, encoding: .utf8) : nil
                    activeDeliveredFile = DeliveredFile(
                        id: file.id,
                        name: file.name,
                        relativePath: resolved.primaryPath,
                        sizeBytes: Int64(data.count),
                        kind: resolvedKind,
                        localURLString: cacheURL.absoluteString,
                        inlineContent: inline
                    )
                } catch {
                    showToast("读取电脑端交付文件失败：\(error.localizedDescription)")
                }
            }
            return
        }
        // If this delivered file lives inside a Security-Scoped external directory, stage a clean temp copy asynchronously off main thread.
        if !isDesktopMode,
           activeBoundWorkspace?.isExternal == true,
           !file.relativePath.isEmpty {
            let relPath = file.relativePath
            let fName = file.name
            let fSize = file.sizeBytes
            Task { @MainActor [weak self] in
                guard let self else { return }
                if let staged = await self.prepareLocalFileForPreviewAsync(relativePath: relPath, name: fName, sizeBytes: fSize) {
                    self.activeDeliveredFile = staged
                } else {
                    self.activeDeliveredFile = file
                }
            }
            return
        }
        activeDeliveredFile = file
    }

    func startDesktopEventsLoop() {
        desktopEventsTask?.cancel()
        guard desktopCredential != nil else { return }
        desktopEventsTask = Task { [weak self] in
            guard let self else { return }
            let stream = await self.desktopClient.subscribeWorkspaceEvents()
            for await event in stream {
                if Task.isCancelled { break }
                self.handleDesktopStreamEvent(event)
            }
        }
    }

    func handleDesktopStreamEvent(_ event: RemoteStreamEvent) {
        switch event {
        case let .connected(ok):
            desktopEventsConnected = ok
            if ok {
                scheduleDesktopRefresh(sessionId: activeRemoteSessionId, refreshList: true)
            }

        case let .delta(sessionId, turn, step, index, isReasoning, text):
            if let idx = remoteSessions.firstIndex(where: { $0.id == sessionId }), !remoteSessions[idx].running {
                remoteSessions[idx].running = true
            }
            let prevTurnKey = remoteLiveTurnKeysBySessionId[sessionId]
            // Ignore late deltas arriving from a strictly older turn or step.
            if let prev = prevTurnKey, (turn < prev.turn || (turn == prev.turn && step < prev.step)) {
                break
            }
            let isNewTurnOrStep = (prevTurnKey?.turn != turn || prevTurnKey?.step != step)
            if isNewTurnOrStep {
                remoteLiveTurnKeysBySessionId[sessionId] = (turn, step)
                remoteLiveBlocksBySessionId[sessionId] = [:]
                remoteLiveToolCallsBySessionId[sessionId] = []
                remoteLiveLastFlushAtBySessionId.removeValue(forKey: sessionId)
                remoteLiveFlushTasksBySessionId.removeValue(forKey: sessionId)?.cancel()
            }
            var blocks = remoteLiveBlocksBySessionId[sessionId] ?? [:]
            if let existing = blocks[index], existing.isReasoning == isReasoning {
                blocks[index] = (isReasoning, existing.text + text)
            } else {
                blocks[index] = (isReasoning, text)
            }
            remoteLiveBlocksBySessionId[sessionId] = blocks
            scheduleLiveRemoteMessageFlush(for: sessionId, immediate: isNewTurnOrStep)

        case let .toolCall(sessionId, turn, step, name, summary):
            if let idx = remoteSessions.firstIndex(where: { $0.id == sessionId }), !remoteSessions[idx].running {
                remoteSessions[idx].running = true
            }
            let prevTurnKey = remoteLiveTurnKeysBySessionId[sessionId]
            if let prev = prevTurnKey, (turn < prev.turn || (turn == prev.turn && step < prev.step)) {
                break
            }
            if prevTurnKey?.turn != turn || prevTurnKey?.step != step {
                remoteLiveTurnKeysBySessionId[sessionId] = (turn, step)
                remoteLiveBlocksBySessionId[sessionId] = [:]
                remoteLiveToolCallsBySessionId[sessionId] = []
            }
            var calls = remoteLiveToolCallsBySessionId[sessionId] ?? []
            calls.append(ToolCallRecord(name: name, arguments: String(summary.prefix(160)), output: "", succeeded: true, durationMs: 0))
            remoteLiveToolCallsBySessionId[sessionId] = calls
            scheduleLiveRemoteMessageFlush(for: sessionId, immediate: true)
            scheduleDesktopRefresh(sessionId: sessionId, refreshList: false)

        case let .toolResult(sessionId, _, _, isError, text):
            if isError {
                var calls = remoteLiveToolCallsBySessionId[sessionId] ?? []
                calls.append(ToolCallRecord(name: "tool", arguments: "", output: String(text.prefix(240)), succeeded: false, durationMs: 0))
                remoteLiveToolCallsBySessionId[sessionId] = calls
                scheduleLiveRemoteMessageFlush(for: sessionId, immediate: true)
            }
            scheduleDesktopRefresh(sessionId: sessionId, refreshList: false)

        case let .messageCommitted(sessionId, role, turn, step):
            let normalizedRole = role?.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
            // User / tool / system message commits MUST NEVER wipe the active assistant streaming buffer!
            if normalizedRole == "user" || normalizedRole == "system" || normalizedRole == "tool" {
                scheduleDesktopRefresh(sessionId: sessionId, refreshList: true, clearLiveForTurn: nil)
                break
            }
            // Ignore late assistant commits belonging to a strictly older turn/step than currently streaming.
            if let liveKey = remoteLiveTurnKeysBySessionId[sessionId],
               let committedTurn = turn {
                let committedStep = step ?? liveKey.step
                if committedTurn < liveKey.turn || (committedTurn == liveKey.turn && committedStep < liveKey.step) {
                    scheduleDesktopRefresh(sessionId: sessionId, refreshList: true, clearLiveForTurn: nil)
                    break
                }
            }
            scheduleLiveRemoteMessageFlush(for: sessionId, immediate: true)
            let targetKey = turn.map { (turn: $0, step: step ?? remoteLiveTurnKeysBySessionId[sessionId]?.step ?? 0) }
                ?? remoteLiveTurnKeysBySessionId[sessionId]
            scheduleDesktopRefresh(sessionId: sessionId, refreshList: true, clearLiveForTurn: targetKey)

        case let .turnStart(sessionId):
            if let idx = remoteSessions.firstIndex(where: { $0.id == sessionId }) {
                remoteSessions[idx].running = true
            }
            scheduleDesktopRefresh(sessionId: sessionId, refreshList: true)

        case let .turnEnd(sessionId):
            if let idx = remoteSessions.firstIndex(where: { $0.id == sessionId }) {
                remoteSessions[idx].running = false
            }
            let currentKey = remoteLiveTurnKeysBySessionId[sessionId]
            if liveRemoteStreamMessagesBySessionId[sessionId] == nil {
                clearLiveRemoteStreamState(for: sessionId)
            }
            scheduleDesktopRefresh(sessionId: sessionId, refreshList: true, clearLiveForTurn: currentKey, isTurnEnd: true)

        case let .sessionStatus(sessionId):
            scheduleDesktopRefresh(sessionId: sessionId, refreshList: true)

        case let .approvalChanged(sessionId):
            if sessionId == activeRemoteSessionId {
                Task {
                    do {
                        let approvals = try await desktopClient.pendingApprovals(sessionId: sessionId)
                        guard activeRemoteSessionId == sessionId else { return }
                        pendingApprovals = approvals
                    } catch {
                        if activeRemoteSessionId == sessionId { showToast(error.localizedDescription) }
                    }
                }
            }

        case let .questionRequested(sessionId, question):
            if sessionId == activeRemoteSessionId {
                pendingQuestions.removeAll { $0.id == question.id }
                pendingQuestions.append(question)
            }

        case let .questionResolved(sessionId, questionId):
            if sessionId == activeRemoteSessionId {
                pendingQuestions.removeAll { $0.id == questionId }
            }

        case .other:
            break
        }
    }

    /// Coalesces high-frequency Desktop WebSocket delta frames to ~55 ms (matching local streaming)
    /// while delivering 0 ms first-token latency and instant flushes on tool calls / turn commit.
    private func scheduleLiveRemoteMessageFlush(for sessionId: String, immediate: Bool = false) {
        let minInterval: TimeInterval = 0.055
        let now = Date()
        if immediate || remoteLiveLastFlushAtBySessionId[sessionId] == nil {
            remoteLiveFlushTasksBySessionId.removeValue(forKey: sessionId)?.cancel()
            remoteLiveLastFlushAtBySessionId[sessionId] = now
            rebuildLiveRemoteMessage(for: sessionId)
            return
        }
        let elapsed = now.timeIntervalSince(remoteLiveLastFlushAtBySessionId[sessionId] ?? .distantPast)
        if elapsed >= minInterval {
            remoteLiveFlushTasksBySessionId.removeValue(forKey: sessionId)?.cancel()
            remoteLiveLastFlushAtBySessionId[sessionId] = now
            rebuildLiveRemoteMessage(for: sessionId)
            return
        }
        guard remoteLiveFlushTasksBySessionId[sessionId] == nil else { return }
        let delayMs = max(8, Int(((minInterval - elapsed) * 1000).rounded(.up)))
        remoteLiveFlushTasksBySessionId[sessionId] = Task { @MainActor [weak self] in
            try? await Task.sleep(for: .milliseconds(delayMs))
            guard let self, !Task.isCancelled else { return }
            self.remoteLiveFlushTasksBySessionId.removeValue(forKey: sessionId)
            self.remoteLiveLastFlushAtBySessionId[sessionId] = Date()
            self.rebuildLiveRemoteMessage(for: sessionId)
        }
    }

    func clearLiveRemoteStreamState(for sessionId: String) {
        remoteLiveFlushTasksBySessionId.removeValue(forKey: sessionId)?.cancel()
        remoteLiveLastFlushAtBySessionId.removeValue(forKey: sessionId)
        liveRemoteStreamMessagesBySessionId.removeValue(forKey: sessionId)
        remoteLiveTurnKeysBySessionId.removeValue(forKey: sessionId)
        remoteLiveBlocksBySessionId.removeValue(forKey: sessionId)
        remoteLiveToolCallsBySessionId.removeValue(forKey: sessionId)
    }

    private func rebuildLiveRemoteMessage(for sessionId: String) {
        let blocks = remoteLiveBlocksBySessionId[sessionId] ?? [:]
        let calls = remoteLiveToolCallsBySessionId[sessionId] ?? []
        let sorted = blocks.sorted { $0.key < $1.key }
        let reasoning = sorted.filter { $0.value.isReasoning }.map(\.value.text).joined(separator: "\n\n")
        let content = sorted.filter { !$0.value.isReasoning }.map(\.value.text).joined(separator: "\n\n")
        guard !content.isEmpty || !reasoning.isEmpty || !calls.isEmpty else { return }
        let turnKey = remoteLiveTurnKeysBySessionId[sessionId]
        liveRemoteStreamMessagesBySessionId[sessionId] = ChatMessage(
            id: "remote-live-\(sessionId)-\(turnKey?.turn ?? 0)-\(turnKey?.step ?? 0)",
            role: .assistant,
            content: content,
            reasoning: reasoning.isEmpty ? nil : reasoning,
            modelLabel: ModelNameFormatter.displayTitle(for: activeRemoteModelId),
            toolCalls: calls
        )
    }

    /// Per-session debounced desktop refresh so interleaved sessions NEVER cancel each other's refresh.
    /// Live streaming text is cleared ONLY after history fetch succeeds AND actually supersedes the live turn!
    private func scheduleDesktopRefresh(
        sessionId: String?,
        refreshList: Bool,
        clearLiveForTurn: (turn: Int, step: Int)? = nil,
        isTurnEnd: Bool = false
    ) {
        if let sid = sessionId {
            desktopDebounceRefreshTasksBySessionId[sid]?.cancel()
            desktopDebounceRefreshTasksBySessionId[sid] = Task { [weak self] in
                try? await Task.sleep(for: .milliseconds(320))
                guard let self, !Task.isCancelled else { return }
                self.desktopDebounceRefreshTasksBySessionId.removeValue(forKey: sid)
                let fetchedOK = await self.loadRemoteSessionHistory(sessionId: sid, silent: true)
                guard !Task.isCancelled else { return }
                if fetchedOK, let committedKey = clearLiveForTurn {
                    let currentLiveKey = self.remoteLiveTurnKeysBySessionId[sid]
                    let liveMovedForward: Bool = {
                        guard let cur = currentLiveKey else { return false }
                        return cur.turn > committedKey.turn || (cur.turn == committedKey.turn && cur.step > committedKey.step)
                    }()
                    if !liveMovedForward {
                        let liveMsg = self.liveRemoteStreamMessagesBySessionId[sid]
                        let historyCovered = self.historyCoversLiveMessage(
                            history: self.remoteMessagesBySessionId[sid] ?? [],
                            live: liveMsg,
                            allowTurnEndFallback: isTurnEnd
                        )
                        if historyCovered {
                            self.clearLiveRemoteStreamState(for: sid)
                        }
                    }
                }
            }
        }
        if refreshList {
            desktopDebounceRefreshTask?.cancel()
            desktopDebounceRefreshTask = Task { [weak self] in
                try? await Task.sleep(for: .milliseconds(320))
                guard let self, !Task.isCancelled else { return }
                await self.refreshRemoteSessionsListOnly()
            }
        }
    }

    private func historyCoversLiveMessage(
        history: [ChatMessage],
        live: ChatMessage?,
        allowTurnEndFallback: Bool
    ) -> Bool {
        guard let live else { return true }
        let liveContent = live.content.trimmingCharacters(in: .whitespacesAndNewlines)
        let liveReasoning = (live.reasoning ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        guard !liveContent.isEmpty || !liveReasoning.isEmpty else { return true }
        guard let lastAssistant = history.last(where: { $0.role == .assistant }) else {
            return false
        }
        let histContent = lastAssistant.content.trimmingCharacters(in: .whitespacesAndNewlines)
        let histReasoning = (lastAssistant.reasoning ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        if !liveContent.isEmpty {
            if histContent.contains(liveContent) || histContent.utf8.count >= liveContent.utf8.count {
                return !histContent.isEmpty
            }
            return allowTurnEndFallback && !histContent.isEmpty
        }
        return !histReasoning.isEmpty || !histContent.isEmpty
    }

    @discardableResult
    func refreshDesktopExtensions() async -> String? {
        guard desktopCredential != nil else { return nil }
        do {
            async let plugins = desktopClient.fetchDesktopExtensions(kind: "plugins")
            async let automations = desktopClient.fetchDesktopExtensions(kind: "automations")
            (desktopPlugins, desktopAutomations) = try await (plugins, automations)
            return nil
        } catch {
            showToast(error.localizedDescription)
            return error.localizedDescription
        }
    }

    func refreshDesktopProviders() async {
        guard desktopCredential != nil else { return }
        do { desktopProviders = try await desktopClient.fetchDesktopProviders() }
        catch { showToast(error.localizedDescription) }
    }

    func refreshRemoteSessionState(sessionId: String) async {
        await loadRemoteSessionExtras(sessionId: sessionId)
    }

    func submitQuestionAnswer(sessionId: String, questionId: String, items: [UserQuestionAnswerItem]) async {
        do {
            try await desktopClient.answerQuestion(sessionId: sessionId, questionId: questionId, batch: UserQuestionAnswerBatch(answers: items))
            pendingQuestions.removeAll { $0.id == questionId }
            showToast("已提交回答给电脑端 Agent")
        } catch {
            showToast(error.localizedDescription)
        }
    }

    func submitQuestionAnswer(sessionId: String, questionId: String, answers: [String: [String]]) async {
        let items = answers.map { UserQuestionAnswerItem(header: $0.key, question: $0.key, selected: $0.value) }
        await submitQuestionAnswer(sessionId: sessionId, questionId: questionId, items: items)
    }

    func submitApproval(sessionId: String, approvalId: String, allowOnce: Bool) async {
        do {
            try await desktopClient.decideApproval(sessionId: sessionId, approvalId: approvalId, allowOnce: allowOnce)
            pendingApprovals.removeAll { $0.id == approvalId }
            showToast(allowOnce ? "已允许本次执行" : "已拒绝操作")
        } catch {
            showToast(error.localizedDescription)
        }
    }

}
