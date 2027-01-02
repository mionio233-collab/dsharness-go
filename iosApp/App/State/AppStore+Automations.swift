import BackgroundTasks
import DSHarnessCore
import Foundation
import UserNotifications

extension AppStore {
    // MARK: - Automations & Background Execution & Mobile Skills

    func saveAutomationTask(_ task: AutomationTaskItem) throws {
        try AutomationValidator.validate(task)
        if let idx = automationTasks.firstIndex(where: { $0.id == task.id }) {
            automationTasks[idx] = task
        } else {
            automationTasks.insert(task, at: 0)
        }
        persistAutomations()
        scheduleLocalNotificationIfNeeded(for: task)
        scheduleNextBackgroundAutomationRefresh()
    }

    func deleteAutomationTask(_ id: String) {
        automationTasks.removeAll { $0.id == id }
        removeAutomationNotifications(for: id)
        persistAutomations()
        scheduleNextBackgroundAutomationRefresh()
    }

    func toggleAutomationTask(_ id: String) {
        guard let idx = automationTasks.firstIndex(where: { $0.id == id }) else { return }
        automationTasks[idx].enabled.toggle()
        persistAutomations()
        scheduleLocalNotificationIfNeeded(for: automationTasks[idx])
        scheduleNextBackgroundAutomationRefresh()
    }

    func scheduleNextBackgroundAutomationRefresh() {
        guard enableSystemSideEffects, Bundle.main.bundleURL.pathExtension == "app" else { return }
        let now = Date()
        var earliestDate: Date?
        for task in automationTasks where task.enabled && task.schedule != .manual {
            let lastRun = automationRuns.first(where: { $0.taskId == task.id })?.startedAt
            if let next = AutomationScheduleEvaluator.nextScheduledDate(for: task, lastRunAt: lastRun, after: now) {
                if let current = earliestDate {
                    if next < current { earliestDate = next }
                } else {
                    earliestDate = next
                }
            }
        }
        guard let earliestDate else {
            BGTaskScheduler.shared.cancel(taskRequestWithIdentifier: Self.automationBGTaskId)
            return
        }
        let req = BGProcessingTaskRequest(identifier: Self.automationBGTaskId)
        req.earliestBeginDate = max(Date(timeIntervalSinceNow: 15 * 60), earliestDate)
        try? BGTaskScheduler.shared.submit(req)
    }

    func runDueBackgroundAutomations(now: Date = Date()) async {
        for task in automationTasks where task.enabled && task.schedule != .manual {
            if Task.isCancelled { break }
            let lastRun = automationRuns.first(where: { $0.taskId == task.id })?.startedAt
            if AutomationScheduleEvaluator.isDue(task, lastRunAt: lastRun, now: now) {
                await runAutomationNow(task)
            }
        }
        scheduleNextBackgroundAutomationRefresh()
    }

    /// Runs an automation task through the REAL multi-turn tool loop, strictly enforcing workspace isolation,
    /// allowWrite / allowNetwork / allowImageGeneration, injecting mobileSkills, saving a navigable conversation,
    /// and posting a completion notification.
    func runAutomationNow(_ task: AutomationTaskItem) async {
        let conv = ChatConversation(
            title: "⏰ \(task.title)",
            folderId: task.workspaceFolderId,
            boundFolderId: task.workspaceFolderId,
            messages: [
                ChatMessage(role: .user, content: task.prompt)
            ]
        )
        conversations.insert(conv, at: 0)
        persistConversation(conv.id)

        let run = AutomationRunRecord(taskId: task.id, title: task.title, model: task.model, conversationId: conv.id)
        automationRuns.insert(run, at: 0)
        if automationRuns.count > 50 { automationRuns.removeLast() }
        persistAutomations()

        guard let provider = providers.first(where: { $0.id == task.providerId }) else {
            finishAutomationRun(run.id, status: .failed, output: "未找到关联的 API 供应商")
            return
        }
        var targetProvider = provider
        targetProvider.selectedModel = task.model
        let key = loadApiKey(for: provider.id)

        var sysParts = [
            "You are executing a scheduled automation task titled '\(task.title)'. Deliver a concise actionable report."
        ]
        for skill in mobileSkills where skill.enabled {
            sysParts.append("## Skill: \(skill.name)\n\(skill.content)")
        }
        let canWriteImages = task.allowWrite && task.allowImageGeneration && multimodalSettings.image.isConfigured
        let placeSearchRequested = task.allowNetwork && LivePlaceQueryDetector.shouldEnablePlaceSearchTool(for: task.prompt)
        var allowPlaceSearchForTask: Bool { placeSearchRequested && nativeCapabilitySettings.locationAndWeather && permissionMode != .readOnly }

        let autoKeepAliveToken = "auto-\(run.id.prefix(8))"
        if enableSystemSideEffects {
            BackgroundStreamKeepAlive.shared.beginStream(autoKeepAliveToken)
        }
        defer {
            if enableSystemSideEffects {
                BackgroundStreamKeepAlive.shared.endStream(autoKeepAliveToken)
            }
        }

        var collected = ""
        var hasFinalText = false
        var extraTurns: [AgentWireMessage] = []
        var toolRecords: [ToolCallRecord] = []
        var delivered: [DeliveredFile] = []

        do {
            let maxAutoRounds = 10
            let maxAutoToolCalls = 20
            for roundIdx in 0..<(maxAutoRounds + 1) {
                if Task.isCancelled { throw CancellationError() }
                let isFinalSynthesis = !extraTurns.isEmpty && (roundIdx == maxAutoRounds || toolRecords.count >= maxAutoToolCalls)
                let roundToolsPayloadData = isFinalSynthesis ? nil : LocalSandboxToolEngine.toolsSchemaData(
                    taskMode: .smart,
                    allowWrite: task.allowWrite,
                    allowNetwork: task.allowNetwork,
                    allowImage: canWriteImages,
                    allowMusic: false,
                    allowVideo: false,
                    allowSystemActions: false,
                    allowPlaceSearch: allowPlaceSearchForTask,
                    allowWebSearch: task.allowNetwork
                )
                if isFinalSynthesis {
                    extraTurns.append(.user(content: "已达到工具检索上限，请立即基于以上资料直接输出完整报告，不要再调用工具。"))
                }
                var roundText = ""
                var roundReasoning = ""
                var roundTools: [ToolCallPayload] = []

                let stream = await chatClient.streamCompletion(
                    provider: targetProvider,
                    apiKey: key,
                    messages: [ChatMessage(role: .user, content: task.prompt)],
                    extraToolTurns: extraTurns,
                    toolsJSONData: roundToolsPayloadData,
                    systemPrompt: sysParts.joined(separator: "\n\n"),
                    effort: .medium,
                    fastBoost: false
                )
                for try await delta in stream {
                    if Task.isCancelled { throw CancellationError() }
                    roundText += delta.contentDelta
                    roundReasoning += delta.reasoningDelta
                    if !delta.toolCalls.isEmpty { roundTools = delta.toolCalls }
                }
                collected += roundText
                if roundTools.isEmpty || isFinalSynthesis {
                    hasFinalText = !roundText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                    break
                }

                extraTurns.append(.assistant(content: roundText, reasoning: roundReasoning.isEmpty ? nil : roundReasoning, toolCalls: roundTools))
                for call in roundTools {
                    if Task.isCancelled { throw CancellationError() }
                    let t0 = Date()
                    let res: AgentToolResult
                    if toolRecords.count >= maxAutoToolCalls {
                        res = ("error: 已达到最大工具调用上限，未执行该操作。请基于已有资料直接输出完整报告。", nil, [], nil, false)
                    } else if call.name.lowercased().trimmingCharacters(in: .whitespacesAndNewlines) == "search_places" && (!placeSearchRequested || permissionMode == .readOnly) {
                        res = ("error: 本任务未启用地图检索。", nil, [], nil, false)
                    } else {
                        res = await executeAgentTool(
                            call: call,
                            permission: permissionMode == .readOnly ? .readOnly : .auto,
                            automation: true,
                            allowWrite: task.allowWrite,
                            allowNetwork: task.allowNetwork,
                            allowImage: canWriteImages,
                            convId: conv.id,
                            workspaceTarget: .explicit(task.workspaceFolderId)
                        )
                    }
                    toolRecords.append(ToolCallRecord(id: call.id, name: call.name, arguments: call.arguments, output: res.output, succeeded: res.succeeded, durationMs: Int(Date().timeIntervalSince(t0) * 1000)))
                    if let f = res.deliveredFile { delivered.append(f) }
                    extraTurns.append(.toolResult(toolCallId: call.id, name: call.name, content: res.output))
                }
            }
            // Strictly enforce `task.allowWrite` AND explicit workspace isolation when extracting Markdown deliverables!
            if task.allowWrite {
                let extracted = withBoundWorkspaceRoot(target: .explicit(task.workspaceFolderId)) { root in
                    LocalDeliveryExtractor.extract(from: collected, messageId: run.id, workspaceDir: root)
                }
                delivered.append(contentsOf: extracted)
            }
            let failure = !hasFinalText && delivered.isEmpty ? emptyReplyError : nil
            if let cIdx = conversations.firstIndex(where: { $0.id == conv.id }) {
                conversations[cIdx].messages.append(ChatMessage(
                    role: .assistant,
                    content: collected,
                    modelLabel: ModelNameFormatter.displayTitle(for: task.model),
                    errorBanner: failure?.localizedDescription,
                    deliveredFiles: delivered,
                    toolCalls: toolRecords,
                    isInterrupted: failure != nil
                ))
                persistConversation(conv.id)
            }
            if let failure { throw failure }
            let preview = hasFinalText ? collected : delivered.map(\.name).joined(separator: "、")
            finishAutomationRun(run.id, status: .succeeded, output: preview)
            postBackgroundChatNotification(convId: conv.id, title: "自动化「\(task.title)」已完成", body: String(preview.prefix(90)))
            showToast("自动化任务「\(task.title)」执行完成")
        } catch {
            finishAutomationRun(run.id, status: .failed, output: error.localizedDescription)
            postBackgroundChatNotification(convId: conv.id, title: "自动化「\(task.title)」失败", body: error.localizedDescription)
            showToast("自动化任务失败：\(error.localizedDescription)")
        }
    }

    private func finishAutomationRun(_ runId: String, status: AutomationRunStatus, output: String) {
        guard let idx = automationRuns.firstIndex(where: { $0.id == runId }) else { return }
        automationRuns[idx].status = status
        automationRuns[idx].finishedAt = Date()
        automationRuns[idx].outputPreview = String(output.prefix(2000))
        persistAutomations()
    }

    /// Handles tapping a local automation notification safely:
    /// - Disabled or deleted tasks NEVER trigger silently.
    /// - Default tap opens the most recent run's conversation to view results rather than re-running.
    /// - Explicit `"RUN_AGAIN"` action (`explicitRunAction == true`) deduplicates against runs already
    ///   executed for the same `(taskId, scheduledAt)` slot before invoking `runAutomationNow`.
    @discardableResult
    func handleAutomationNotificationTap(
        taskId: String,
        scheduledAt: Date? = nil,
        explicitRunAction: Bool = false
    ) async -> Bool {
        guard let task = automationTasks.first(where: { $0.id == taskId }) else {
            showToast("该定时任务已不存在")
            return false
        }
        let latestRun = automationRuns.first(where: { $0.taskId == task.id })

        if !explicitRunAction {
            if let convId = latestRun?.conversationId,
               conversations.contains(where: { $0.id == convId }) {
                selectConversation(convId)
                return false
            }
            if !task.enabled {
                showToast("定时任务「\(task.title)」已停用，未自动执行")
            } else {
                showToast("定时任务「\(task.title)」暂无执行结果，可在自动化页面手动运行")
            }
            return false
        }

        // Explicit user "立即执行" action: still refuse disabled tasks and deduplicate already-executed schedule slots.
        guard task.enabled else {
            showToast("定时任务「\(task.title)」已停用，未自动执行")
            return false
        }
        if let latestRun {
            if latestRun.status == .running {
                if let convId = latestRun.conversationId { selectConversation(convId) }
                return false
            }
            if let scheduledAt {
                // Already ran at or after this scheduled slot (within 5-min tolerance) -> open result instead of duplicating.
                if latestRun.startedAt >= scheduledAt.addingTimeInterval(-300) {
                    if let convId = latestRun.conversationId { selectConversation(convId) }
                    showToast("该计划时间已完成执行，已为你打开当次结果")
                    return false
                }
            } else if task.schedule == .once && latestRun.status == .succeeded {
                if let convId = latestRun.conversationId { selectConversation(convId) }
                showToast("该一次性任务已完成执行，已为你打开当次结果")
                return false
            }
        }
        await runAutomationNow(task)
        return true
    }

    private func removeAutomationNotifications(for taskId: String) {
        guard enableSystemSideEffects, Bundle.main.bundleURL.pathExtension == "app" else { return }
        var ids = ["dsh-auto-\(taskId)"]
        for d in 1...7 { ids.append("dsh-auto-\(taskId)-wd-\(d)") }
        UNUserNotificationCenter.current().removePendingNotificationRequests(withIdentifiers: ids)
    }

    private func scheduleLocalNotificationIfNeeded(for task: AutomationTaskItem) {
        removeAutomationNotifications(for: task.id)
        guard enableSystemSideEffects, Bundle.main.bundleURL.pathExtension == "app" else { return }
        guard task.enabled, task.schedule != .manual else { return }
        let taskId = task.id
        let title = task.title
        let schedule = task.schedule
        let intervalMinutes = task.intervalMinutes
        let wallTime = task.wallTime
        let weekdays = task.weekdays.isEmpty ? [1] : task.weekdays
        let onceDate = task.onceDate

        Task { @MainActor in
            let center = UNUserNotificationCenter.current()
            let granted = (try? await center.requestAuthorization(options: [.alert, .sound])) ?? false
            guard granted else { return }
            let parts = wallTime.split(separator: ":").compactMap { Int($0) }
            let hour = parts.first ?? 9
            let minute = parts.count > 1 ? parts[1] : 0

            func makeContent(scheduledAt: Date? = nil) -> UNMutableNotificationContent {
                let c = UNMutableNotificationContent()
                c.title = "DSHarness 定时任务"
                c.body = "点击查看执行结果：\(title)"
                c.sound = .default
                c.categoryIdentifier = "DSH_AUTOMATION_REMINDER"
                var info: [AnyHashable: Any] = ["automationTaskId": taskId]
                if let scheduledAt {
                    info["scheduledAt"] = scheduledAt.timeIntervalSince1970
                }
                c.userInfo = info
                return c
            }

            switch schedule {
            case .manual:
                break
            case .interval:
                let trigger = UNTimeIntervalNotificationTrigger(timeInterval: TimeInterval(max(15, intervalMinutes) * 60), repeats: true)
                try? await center.add(UNNotificationRequest(identifier: "dsh-auto-\(taskId)", content: makeContent(), trigger: trigger))
            case .once:
                var dc: DateComponents
                if let onceDate {
                    dc = Calendar.current.dateComponents([.year, .month, .day], from: onceDate)
                } else {
                    dc = Calendar.current.dateComponents([.year, .month, .day], from: Date())
                }
                dc.hour = hour
                dc.minute = minute
                let scheduled = Calendar.current.date(from: dc)
                let trigger = UNCalendarNotificationTrigger(dateMatching: dc, repeats: false)
                try? await center.add(UNNotificationRequest(identifier: "dsh-auto-\(taskId)", content: makeContent(scheduledAt: scheduled), trigger: trigger))
            case .daily:
                var dc = DateComponents()
                dc.hour = hour
                dc.minute = minute
                let trigger = UNCalendarNotificationTrigger(dateMatching: dc, repeats: true)
                try? await center.add(UNNotificationRequest(identifier: "dsh-auto-\(taskId)", content: makeContent(), trigger: trigger))
            case .weekly:
                // Fix: convert ISO weekday (1=Mon..7=Sun) to Apple Calendar weekday (1=Sun, 2=Mon..7=Sat)
                for iso in Set(weekdays) where (1...7).contains(iso) {
                    var dc = DateComponents()
                    dc.weekday = (iso == 7) ? 1 : (iso + 1)
                    dc.hour = hour
                    dc.minute = minute
                    let trigger = UNCalendarNotificationTrigger(dateMatching: dc, repeats: true)
                    try? await center.add(UNNotificationRequest(identifier: "dsh-auto-\(taskId)-wd-\(iso)", content: makeContent(), trigger: trigger))
                }
            }
        }
    }

    func upsertMobileSkill(_ skill: MobileSkill) {
        if let idx = mobileSkills.firstIndex(where: { $0.id == skill.id }) {
            mobileSkills[idx] = skill
        } else {
            mobileSkills.insert(skill, at: 0)
        }
        persistSkills()
    }

    func deleteMobileSkill(_ id: String) {
        mobileSkills.removeAll { $0.id == id }
        persistSkills()
    }

    /// Downloads a `SKILL.md` directly from GitHub/HTTPS URL (converting github.com/blob to raw.githubusercontent.com, 64KB cap).
    func installMobileSkillFromURL(_ rawURLString: String) async throws {
        var resolved = rawURLString.trimmingCharacters(in: .whitespacesAndNewlines)
        if resolved.contains("github.com") && resolved.contains("/blob/") {
            resolved = resolved
                .replacingOccurrences(of: "https://github.com/", with: "https://raw.githubusercontent.com/")
                .replacingOccurrences(of: "/blob/", with: "/")
        }
        guard let url = URL(string: resolved), url.scheme == "https" else {
            throw NSError(domain: "DSHSkill", code: 400, userInfo: [NSLocalizedDescriptionKey: "技能链接必须使用 HTTPS 地址"])
        }
        let (data, resp) = try await URLSession.shared.data(from: url)
        guard let http = resp as? HTTPURLResponse, (200..<300).contains(http.statusCode), data.count <= 65_536,
              let text = String(data: data, encoding: .utf8), !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else {
            throw NSError(domain: "DSHSkill", code: 422, userInfo: [NSLocalizedDescriptionKey: "技能文件无效或超过 64KB 上限"])
        }
        let name = url.deletingPathExtension().lastPathComponent
        upsertMobileSkill(MobileSkill(name: name.isEmpty ? "远程技能" : name, description: url.host ?? "HTTPS 技能", content: text))
        showToast("已安装技能：\(name)")
    }

}
