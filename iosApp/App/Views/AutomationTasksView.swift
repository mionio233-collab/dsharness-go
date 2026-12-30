import DSHarnessCore
import SwiftUI
import UserNotifications

/// Full Android-parity Automation Tasks screen (`AutomationTasksScreen.kt`):
/// - 3-state filter (全部 / 已启用 / 运行记录) + search bar + Notification Authorization card
/// - Complete editor: Provider/Model picker (preserves original model on edit), Workspace folder, Weekdays chips, One-shot DatePicker, ImageGen permission
/// - Delete confirmation & Run History "打开完整会话" jump!
struct AutomationTasksView: View {
    @Environment(AppStore.self) private var store
    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.dismiss) private var dismiss
    @State private var selectedTab = 0 // 0=All, 1=Enabled, 2=Runs
    @State private var searchQuery = ""
    @State private var editingTask: AutomationTaskItem?
    @State private var pendingDeleteTask: AutomationTaskItem?
    @State private var showCreate = false
    @State private var notifAuthorized = true

    var body: some View {
        let dark = colorScheme == .dark
        let accentColor = Color(dsh: store.resolvedAccent(dark: dark).seedColor(dark: dark))

        ZStack {
            DshAuroraBackdrop(theme: store.visualTheme, accent: store.resolvedAccent(dark: dark), pluginBackground: store.activePluginBackground)

            VStack(spacing: 10) {
                Picker("", selection: $selectedTab) {
                    Text(String(format: store.t("全部 (%@)"), "\(store.automationTasks.count)")).tag(0)
                    Text(String(format: store.t("已启用 (%@)"), "\(store.automationTasks.filter(\.enabled).count)")).tag(1)
                    Text(String(format: store.t("运行记录 (%@)"), "\(store.automationRuns.count)")).tag(2)
                }
                .pickerStyle(.segmented)
                .padding(.horizontal, 16)

                HStack(spacing: 8) {
                    Image(systemName: "magnifyingglass").font(.caption).foregroundStyle(.secondary)
                    TextField(store.t("搜索自动化任务或运行结果…"), text: $searchQuery)
                        .font(.subheadline)
                }
                .padding(.horizontal, 12)
                .padding(.vertical, 9)
                .dshGlassCard(cornerRadius: 14, theme: store.visualTheme, intensity: store.glassIntensity)
                .padding(.horizontal, 16)

                ScrollView {
                    VStack(spacing: 12) {
                        if !notifAuthorized {
                            HStack(spacing: 10) {
                                Image(systemName: "bell.badge.fill").foregroundStyle(.orange)
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(store.t("开启定时与结果通知")).font(.subheadline.weight(.semibold))
                                    Text(store.t("系统会发送定时提醒和任务结果通知")).font(.caption2).foregroundStyle(.secondary)
                                }
                                Spacer()
                                Button(store.t("开启")) {
                                    Task {
                                        notifAuthorized = (try? await UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound, .badge])) ?? false
                                    }
                                }
                                .buttonStyle(.borderedProminent)
                                .tint(accentColor)
                                .controlSize(.small)
                            }
                            .padding(12)
                            .dshGlassCard(cornerRadius: 16, theme: store.visualTheme, intensity: store.glassIntensity, tint: .orange)
                        }

                        if selectedTab == 2 {
                            let runs = filteredRuns
                            if runs.isEmpty {
                                ContentUnavailableView(store.t("暂无运行记录"), systemImage: "clock.arrow.circlepath", description: Text(store.t("点击任务卡片上的「立即执行」或等待定时触发即可查看完整对话与报告。")))
                                    .padding(.top, 42)
                            } else {
                                ForEach(runs) { run in
                                    runCard(run, accentColor: accentColor)
                                }
                            }
                        } else {
                            let list = filteredTasks
                            if list.isEmpty {
                                emptyCard(accentColor: accentColor)
                            } else {
                                ForEach(list) { task in
                                    taskCard(task, accentColor: accentColor)
                                }
                            }
                        }

                        Text(store.t("说明：iOS 后台受系统 `BGTaskScheduler` 窗口调控；你也可以在系统「快捷指令 → 个人自动化」中绑定“运行 DSHarness 自动化任务”实现分钟级精准定时。"))
                            .font(.caption2)
                            .foregroundStyle(.secondary)
                            .padding(.horizontal, 4)
                    }
                    .padding(16)
                }
            }
        }
        .navigationTitle(store.t("自动化任务"))
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                Button { showCreate = true } label: { Image(systemName: "plus") }
            }
        }
        .task {
            let settings = await UNUserNotificationCenter.current().notificationSettings()
            notifAuthorized = settings.authorizationStatus == .authorized || settings.authorizationStatus == .provisional
        }
        .sheet(isPresented: $showCreate) {
            AutomationEditorSheet(existing: nil).environment(store)
        }
        .sheet(item: $editingTask) { task in
            AutomationEditorSheet(existing: task).environment(store)
        }
        .alert(store.t("删除自动化任务"), isPresented: Binding(get: { pendingDeleteTask != nil }, set: { if !$0 { pendingDeleteTask = nil } })) {
            Button(store.t("取消"), role: .cancel) { pendingDeleteTask = nil }
            Button(store.t("删除"), role: .destructive) {
                if let t = pendingDeleteTask {
                    store.deleteAutomationTask(t.id)
                    pendingDeleteTask = nil
                }
            }
        } message: {
            if let t = pendingDeleteTask { Text(String(format: store.t("确定要删除任务「%@」吗？"), "\(t.title)")) }
        }
    }

    private var filteredTasks: [AutomationTaskItem] {
        let base = selectedTab == 1 ? store.automationTasks.filter(\.enabled) : store.automationTasks
        let q = searchQuery.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !q.isEmpty else { return base }
        return base.filter { $0.title.localizedCaseInsensitiveContains(q) || $0.prompt.localizedCaseInsensitiveContains(q) }
    }

    private var filteredRuns: [AutomationRunRecord] {
        let q = searchQuery.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !q.isEmpty else { return store.automationRuns }
        return store.automationRuns.filter { $0.title.localizedCaseInsensitiveContains(q) || $0.outputPreview.localizedCaseInsensitiveContains(q) }
    }

    private func emptyCard(accentColor: Color) -> some View {
        VStack(spacing: 14) {
            Image(systemName: "clock.badge.checkmark")
                .font(.system(size: 40))
                .foregroundStyle(accentColor)
            Text(store.t("还没有自动化任务"))
                .font(.headline)
            Text(store.t("配置周期日程（每日简报、定时巡检、内容汇总），执行时将调用真实多轮工具链并保存完整会话报告。"))
                .font(.caption)
                .foregroundStyle(.secondary)
                .multilineTextAlignment(.center)
            Button {
                showCreate = true
            } label: {
                Label(store.t("创建第一个自动化任务"), systemImage: "plus")
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(.white)
                    .padding(.horizontal, 18)
                    .padding(.vertical, 10)
                    .background(Capsule().fill(accentColor))
            }
            .buttonStyle(.plain)
        }
        .padding(24)
        .frame(maxWidth: .infinity)
        .dshGlassCard(cornerRadius: 22, theme: store.visualTheme, intensity: store.glassIntensity)
    }

    private func taskCard(_ task: AutomationTaskItem, accentColor: Color) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack {
                VStack(alignment: .leading, spacing: 3) {
                    Text(task.title).font(.headline)
                    Text("\(task.scheduleSummary) · \(ModelNameFormatter.displayTitle(for: task.model))")
                        .font(.caption)
                        .foregroundStyle(accentColor)
                }
                Spacer()
                Toggle("", isOn: Binding(get: { task.enabled }, set: { _ in store.toggleAutomationTask(task.id) }))
                    .labelsHidden()
            }
            Text(task.prompt)
                .font(.caption)
                .foregroundStyle(.secondary)
                .lineLimit(3)
            HStack(spacing: 6) {
                if task.allowWrite { permTag(store.t("可写文件")) }
                if task.allowNetwork { permTag(store.t("可联网")) }
                if task.allowImageGeneration { permTag(store.t("可生图")) }
            }
            HStack(spacing: 10) {
                Button {
                    Task { await store.runAutomationNow(task) }
                } label: {
                    Label(store.t("立即执行"), systemImage: "play.fill")
                        .font(.caption.weight(.semibold))
                }
                .buttonStyle(.borderedProminent)
                .tint(accentColor)
                .controlSize(.small)

                Button(store.t("编辑")) { editingTask = task }
                    .buttonStyle(.bordered)
                    .controlSize(.small)

                Spacer()

                Button(role: .destructive) {
                    pendingDeleteTask = task
                } label: {
                    Image(systemName: "trash").font(.caption)
                }
                .buttonStyle(.plain)
                .foregroundStyle(.red.opacity(0.8))
            }
        }
        .padding(14)
        .dshGlassCard(cornerRadius: 20, theme: store.visualTheme, intensity: store.glassIntensity)
    }

    private func permTag(_ title: String) -> some View {
        Text(title)
            .font(.system(size: 10, weight: .medium))
            .foregroundStyle(.secondary)
            .padding(.horizontal, 7)
            .padding(.vertical, 2)
            .background(Capsule().fill(Color.primary.opacity(0.06)))
    }

    private func runCard(_ run: AutomationRunRecord, accentColor: Color) -> some View {
        VStack(alignment: .leading, spacing: 7) {
            HStack {
                Text(run.title).font(.subheadline.weight(.bold))
                Spacer()
                Text(store.t(run.status.labelZh))
                    .font(.caption2.weight(.semibold))
                    .foregroundStyle(run.status == .succeeded ? .green : (run.status == .failed ? .red : .orange))
                    .padding(.horizontal, 8)
                    .padding(.vertical, 3)
                    .background(Capsule().fill(Color.primary.opacity(0.06)))
            }
            Text("\(run.model) · \(run.startedAt.formatted(date: .abbreviated, time: .shortened))")
                .font(.caption2)
                .foregroundStyle(.secondary)
            if !run.outputPreview.isEmpty {
                Text(run.outputPreview)
                    .font(.caption)
                    .foregroundStyle(.primary.opacity(0.86))
                    .lineLimit(5)
            }
            if let cid = run.conversationId, store.conversations.contains(where: { $0.id == cid }) {
                Button {
                    store.selectConversation(cid)
                    dismiss()
                } label: {
                    Label(store.t("打开完整会话"), systemImage: "bubble.left.and.text.bubble.right")
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(accentColor)
                }
                .buttonStyle(.plain)
                .padding(.top, 2)
            }
        }
        .padding(14)
        .dshGlassCard(cornerRadius: 18, theme: store.visualTheme, intensity: store.glassIntensity)
    }
}

private struct AutomationEditorSheet: View {
    let existing: AutomationTaskItem?
    @Environment(AppStore.self) private var store
    @Environment(\.dismiss) private var dismiss

    @State private var title = ""
    @State private var prompt = ""
    @State private var providerId = ""
    @State private var model = ""
    @State private var folderId: String = ""
    @State private var schedule: AutomationScheduleKind = .daily
    @State private var wallTime = "09:00"
    @State private var onceDate = Date().addingTimeInterval(3600)
    @State private var weekdays: Set<Int> = [1, 2, 3, 4, 5]
    @State private var intervalMinutes = 60
    @State private var allowWrite = true
    @State private var allowNetwork = true
    @State private var allowImageGeneration = false
    @State private var errorMsg: String?

    private var chosenProvider: ApiProviderProfile {
        store.providers.first(where: { $0.id == providerId }) ?? store.activeProvider
    }

    var body: some View {
        NavigationStack {
            Form {
                Section(store.t("任务信息")) {
                    TextField(store.t("任务名称（如：每日 AI 资讯早报）"), text: $title)
                    TextField(store.t("执行指令 / Prompt"), text: $prompt, axis: .vertical)
                        .lineLimit(3...6)
                }
                Section(store.t("执行模型与工作区")) {
                    Picker(store.t("供应商"), selection: $providerId) {
                        ForEach(store.providers) { p in
                            Text(p.name).tag(p.id)
                        }
                    }
                    .onChange(of: providerId) { _, next in
                        if let p = store.providers.first(where: { $0.id == next }), !p.models.contains(model) {
                            model = p.selectedModel
                        }
                    }
                    Picker(store.t("模型"), selection: $model) {
                        ForEach(chosenProvider.models, id: \.self) { m in
                            Text(ModelNameFormatter.displayTitle(for: m)).tag(m)
                        }
                    }
                    Picker(store.t("结果归档工作区"), selection: $folderId) {
                        Text(store.t("未分组")).tag("")
                        ForEach(store.folders) { f in
                            Text(f.name).tag(f.id)
                        }
                    }
                }
                Section(store.t("触发计划")) {
                    Picker(store.t("周期"), selection: $schedule) {
                        ForEach(AutomationScheduleKind.allCases) { kind in
                            Text(store.t(kind.labelZh)).tag(kind)
                        }
                    }
                    if schedule == .interval {
                        Stepper(String(format: store.t("每 %@ 分钟"), "\(intervalMinutes)"), value: $intervalMinutes, in: 15...1440, step: 15)
                    } else if schedule == .once {
                        DatePicker(store.t("触发日期与时间"), selection: $onceDate, in: Date()...)
                    } else if schedule == .daily || schedule == .weekly {
                        TextField(store.t("执行时间（HH:mm）"), text: $wallTime)
                    }
                    if schedule == .weekly {
                        let labels = [(1, store.t("一")), (2, store.t("二")), (3, store.t("三")), (4, store.t("四")), (5, store.t("五")), (6, store.t("六")), (7, store.t("日"))]
                        HStack(spacing: 6) {
                            ForEach(labels, id: \.0) { day, text in
                                let on = weekdays.contains(day)
                                Button(text) {
                                    if on && weekdays.count > 1 { weekdays.remove(day) } else { weekdays.insert(day) }
                                }
                                .font(.caption.weight(.bold))
                                .foregroundStyle(on ? .white : .primary)
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 7)
                                .background(Capsule().fill(on ? Color(dsh: store.activeAccent.seed) : Color.primary.opacity(0.08)))
                                .buttonStyle(.plain)
                            }
                        }
                    }
                }
                Section(store.t("执行权限（工具白名单）")) {
                    Toggle(store.t("允许写入工作区文件"), isOn: $allowWrite)
                    Toggle(store.t("允许联网抓取"), isOn: $allowNetwork)
                    Toggle(store.t("允许调用生图模型"), isOn: $allowImageGeneration)
                }
                if let errorMsg {
                    Section { Text(errorMsg).foregroundStyle(.red).font(.caption) }
                }
            }
            .navigationTitle(existing == nil ? store.t("新建自动化任务") : store.t("编辑自动化任务"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) { Button(store.t("取消")) { dismiss() } }
                ToolbarItem(placement: .topBarTrailing) {
                    Button(store.t("保存")) { save() }.bold()
                }
            }
            .onAppear {
                if let existing {
                    title = existing.title
                    prompt = existing.prompt
                    providerId = existing.providerId
                    model = existing.model
                    folderId = existing.workspaceFolderId ?? ""
                    schedule = existing.schedule
                    wallTime = existing.wallTime
                    onceDate = existing.onceDate ?? Date().addingTimeInterval(3600)
                    weekdays = Set(existing.weekdays)
                    intervalMinutes = existing.intervalMinutes
                    allowWrite = existing.allowWrite
                    allowNetwork = existing.allowNetwork
                    allowImageGeneration = existing.allowImageGeneration
                } else {
                    providerId = store.activeProvider.id
                    model = store.activeProvider.selectedModel
                }
            }
        }
    }

    private func save() {
        var resolvedWall = wallTime
        if schedule == .once {
            let comps = Calendar.current.dateComponents([.hour, .minute], from: onceDate)
            resolvedWall = String(format: "%02d:%02d", comps.hour ?? 9, comps.minute ?? 0)
        }
        let item = AutomationTaskItem(
            id: existing?.id ?? UUID().uuidString,
            title: title,
            prompt: prompt,
            providerId: providerId.isEmpty ? store.activeProvider.id : providerId,
            model: model.isEmpty ? store.activeProvider.selectedModel : model,
            schedule: schedule,
            intervalMinutes: intervalMinutes,
            wallTime: resolvedWall,
            weekdays: Array(weekdays).sorted(),
            allowWrite: allowWrite,
            allowNetwork: allowNetwork,
            allowImageGeneration: allowImageGeneration,
            workspaceFolderId: folderId.isEmpty ? nil : folderId,
            onceDate: schedule == .once ? onceDate : nil,
            enabled: existing?.enabled ?? true,
            createdAt: existing?.createdAt ?? Date()
        )
        do {
            try store.saveAutomationTask(item)
            dismiss()
        } catch {
            errorMsg = error.localizedDescription
        }
    }
}
