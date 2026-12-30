import DSHarnessCore
import SwiftUI

/// Remote Desktop Plugins & Automations screen matching Android `DesktopFeaturesScreen.kt`:
/// search, version badges, open linked session, enable/disable toggle, delete confirm & error retry!
struct DesktopFeaturesView: View {
    @Environment(AppStore.self) private var store
    @Environment(\.dismiss) private var dismiss
    @State private var tab = 0
    @State private var searchQuery = ""
    @State private var showConnect = false
    @State private var pendingDeleteItem: DesktopExtensionItem?
    @State private var errorMsg: String?

    var body: some View {
        ZStack {
            DshAuroraBackdrop(theme: store.visualTheme, accent: store.activeAccent, pluginBackground: store.activePluginBackground)

            if store.desktopCredential == nil {
                VStack(spacing: 16) {
                    Image(systemName: "desktopcomputer.trianglebadge.exclamationmark")
                        .font(.system(size: 42))
                        .foregroundStyle(.secondary)
                    Text(store.t("尚未连接电脑端 Harness"))
                        .font(.headline)
                    Text(store.t("连接电脑后可直接在手机端管理桌面插件、查看与控制定时任务以及远程工作区。"))
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .multilineTextAlignment(.center)
                    Button(store.t("前往连接电脑端")) { showConnect = true }
                        .buttonStyle(.borderedProminent)
                }
                .padding(28)
                .dshGlassCard(cornerRadius: 24, theme: store.visualTheme, intensity: store.glassIntensity)
                .padding(20)
            } else {
                VStack(spacing: 10) {
                    Picker("", selection: $tab) {
                        Text(String(format: store.t("电脑插件 (%@)"), "\(store.desktopPlugins.count)")).tag(0)
                        Text(String(format: store.t("电脑自动化 (%@)"), "\(store.desktopAutomations.count)")).tag(1)
                    }
                    .pickerStyle(.segmented)
                    .padding(.horizontal, 16)

                    TextField(store.t("搜索插件或自动化任务…"), text: $searchQuery)
                        .font(.subheadline)
                        .padding(.horizontal, 12)
                        .padding(.vertical, 9)
                        .dshGlassCard(cornerRadius: 14, theme: store.visualTheme, intensity: store.glassIntensity)
                        .padding(.horizontal, 16)

                    if let errorMsg {
                        HStack {
                            Text(errorMsg).font(.caption).foregroundStyle(.red)
                            Spacer()
                            Button(store.t("重试")) { Task { await refreshAll() } }.font(.caption.bold())
                        }
                        .padding(10)
                        .dshGlassCard(cornerRadius: 12, theme: store.visualTheme)
                        .padding(.horizontal, 16)
                    }

                    ScrollView {
                        LazyVStack(spacing: 10) {
                            let rawList = tab == 0 ? store.desktopPlugins : store.desktopAutomations
                            let q = searchQuery.trimmingCharacters(in: .whitespacesAndNewlines)
                            let list = q.isEmpty ? rawList : rawList.filter { $0.name.localizedCaseInsensitiveContains(q) || $0.description.localizedCaseInsensitiveContains(q) }
                            if list.isEmpty {
                                ContentUnavailableView(store.t("电脑端暂无匹配条目"), systemImage: tab == 0 ? "puzzlepiece.extension" : "clock")
                                    .padding(.top, 40)
                            } else {
                                ForEach(list) { item in
                                    VStack(alignment: .leading, spacing: 8) {
                                        HStack(spacing: 10) {
                                            VStack(alignment: .leading, spacing: 3) {
                                                HStack(spacing: 6) {
                                                    Text(item.name).font(.subheadline.weight(.bold))
                                                    if let v = item.version, !v.isEmpty {
                                                        Text("v\(v)")
                                                            .font(.caption2.weight(.semibold))
                                                            .padding(.horizontal, 6)
                                                            .padding(.vertical, 1)
                                                            .background(Capsule().fill(Color.primary.opacity(0.08)))
                                                    }
                                                }
                                                if !item.description.isEmpty {
                                                    Text(item.description).font(.caption).foregroundStyle(.secondary).lineLimit(3)
                                                }
                                                if !item.statusText.isEmpty {
                                                    Text(item.statusText).font(.caption2).foregroundStyle(.tertiary)
                                                }
                                            }
                                            Spacer()
                                            Toggle("", isOn: Binding(
                                                get: { item.enabled },
                                                set: { nextVal in
                                                    Task {
                                                        do {
                                                            try await store.desktopClient.performDesktopExtensionAction(
                                                                kind: tab == 0 ? "plugins" : "automations",
                                                                id: item.id,
                                                                action: nextVal ? "enable" : "disable"
                                                            )
                                                            await refreshAll()
                                                        } catch { errorMsg = error.localizedDescription }
                                                    }
                                                }
                                            ))
                                            .labelsHidden()
                                        }

                                        if tab == 1 {
                                            HStack(spacing: 8) {
                                                if let sid = item.sessionId, !sid.isEmpty {
                                                    Button(store.t("打开关联会话")) {
                                                        store.openRemoteSession(RemoteSessionSummary(id: sid, title: item.name))
                                                        dismiss()
                                                    }
                                                    .buttonStyle(.bordered)
                                                    .controlSize(.mini)
                                                }
                                                Button(store.t("立即运行")) {
                                                    Task {
                                                        do {
                                                            try await store.desktopClient.performDesktopExtensionAction(kind: "automations", id: item.id, action: "run")
                                                            store.showToast(String(format: store.t("已触发电脑端任务「%@」"), "\(item.name)"))
                                                        } catch { errorMsg = error.localizedDescription }
                                                    }
                                                }
                                                .buttonStyle(.borderedProminent)
                                                .controlSize(.mini)
                                                Spacer()
                                                Button(role: .destructive) {
                                                    pendingDeleteItem = item
                                                } label: {
                                                    Image(systemName: "trash").font(.caption)
                                                }
                                                .buttonStyle(.plain)
                                                .foregroundStyle(.red.opacity(0.8))
                                            }
                                        }
                                    }
                                    .padding(14)
                                    .dshGlassCard(cornerRadius: 18, theme: store.visualTheme, intensity: store.glassIntensity)
                                }
                            }
                        }
                        .padding(16)
                    }
                }
            }
        }
        .navigationTitle(store.t("电脑端插件与任务"))
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                Button { Task { await refreshAll() } } label: { Image(systemName: "arrow.clockwise") }
            }
        }
        .task { await refreshAll() }
        .sheet(isPresented: $showConnect) {
            DesktopConnectSheet().environment(store)
        }
        .alert(store.t("删除电脑端自动化任务"), isPresented: Binding(get: { pendingDeleteItem != nil }, set: { if !$0 { pendingDeleteItem = nil } })) {
            Button(store.t("取消"), role: .cancel) { pendingDeleteItem = nil }
            Button(store.t("删除"), role: .destructive) {
                if let item = pendingDeleteItem {
                    pendingDeleteItem = nil
                    Task {
                        do {
                            try await store.desktopClient.performDesktopExtensionAction(kind: "automations", id: item.id, action: "delete")
                            await refreshAll()
                        } catch { errorMsg = error.localizedDescription }
                    }
                }
            }
        } message: {
            if let item = pendingDeleteItem { Text(String(format: store.t("确定要删除桌面端任务「%@」吗？"), "\(item.name)")) }
        }
    }

    private func refreshAll() async {
        errorMsg = await store.refreshDesktopExtensions()
    }
}
