import DSHarnessCore
import SwiftUI
import UniformTypeIdentifiers
#if canImport(UIKit)
import UIKit
#endif

/// Full Android-parity Workspace File Manager (`LocalFilesScreen.kt` + `FilesScreen.kt`):
/// - Glass breadcrumb capsule, modified dates, color-coded file icons, "会话媒体" thumbnail grid
/// - 1-tap `.dshgo.json` plugin installation directly from workspace
/// - Imports cleanly into `currentSubpath` without polluting chat attachments
/// - Remote Desktop multi-root switcher + real remote file preview/edit/save/delete!
struct WorkspaceFilesView: View {
    @Environment(AppStore.self) private var store
    @Environment(\.colorScheme) private var colorScheme

    @State private var sourceMode = 0 // 0=Local Sandbox, 1=Remote Desktop
    @State private var currentSubpath = ""
    @State private var entries: [(name: String, relativePath: String, isDirectory: Bool, sizeBytes: Int64, modifiedAt: Date?, url: URL)] = []
    @State private var remoteEntries: [RemoteDirectoryEntry] = []
    @State private var selectedRootId: String = ""
    @State private var showNewFolder = false
    @State private var showNewFile = false
    @State private var showImporter = false
    @State private var draftName = ""
    @State private var draftFileContent = ""
    @State private var loadingRemoteFile = false
    @State private var editingRemotePath: String?
    @State private var editingRemoteContent = ""

    var body: some View {
        let dark = colorScheme == .dark
        let accentColor = Color(dsh: store.resolvedAccent(dark: dark).seedColor(dark: dark))

        ZStack {
            DshAuroraBackdrop(theme: store.visualTheme, accent: store.resolvedAccent(dark: dark), pluginBackground: store.activePluginBackground)

            VStack(spacing: 10) {
                if store.desktopCredential != nil {
                    Picker("文件来源", selection: $sourceMode) {
                        Text("手机沙箱工作区").tag(0)
                        Text("电脑端工作区").tag(1)
                    }
                    .pickerStyle(.segmented)
                    .padding(.horizontal, 16)
                    .onChange(of: sourceMode) { _, mode in
                        currentSubpath = ""
                        if mode == 1 { Task { await loadRemote() } } else { reloadLocal() }
                    }
                }

                // Remote Root Picker when multiple desktop roots exist
                if sourceMode == 1 && store.remoteRoots.count > 1 {
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 8) {
                            ForEach(store.remoteRoots) { root in
                                let sel = root.id == selectedRootId
                                Button {
                                    selectedRootId = root.id
                                    currentSubpath = ""
                                    Task { await loadRemote() }
                                } label: {
                                    Label(root.name, systemImage: "externaldrive.fill")
                                        .font(.caption.weight(sel ? .bold : .medium))
                                        .padding(.horizontal, 12)
                                        .padding(.vertical, 6)
                                        .dshGlassCapsule(theme: store.visualTheme, tint: sel ? accentColor : nil)
                                }
                                .buttonStyle(.plain)
                            }
                        }
                        .padding(.horizontal, 16)
                    }
                }

                // Glass Breadcrumb Path Capsule
                HStack(spacing: 8) {
                    if !currentSubpath.isEmpty {
                        Button {
                            let comps = currentSubpath.split(separator: "/").dropLast()
                            currentSubpath = comps.joined(separator: "/")
                            if sourceMode == 0 { reloadLocal() } else { Task { await loadRemote() } }
                        } label: {
                            Label("上级", systemImage: "chevron.left")
                                .font(.caption.weight(.semibold))
                        }
                        .buttonStyle(.bordered)
                        .controlSize(.mini)
                    }
                    Image(systemName: "folder.fill").font(.caption).foregroundStyle(accentColor)
                    Text(currentSubpath.isEmpty ? "工作区根目录 /" : "/\(currentSubpath)")
                        .font(.caption.monospaced())
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                    Spacer()
                    if loadingRemoteFile {
                        ProgressView().controlSize(.mini)
                    }
                }
                .padding(.horizontal, 12)
                .padding(.vertical, 8)
                .dshGlassCapsule(theme: store.visualTheme, intensity: store.glassIntensity)
                .padding(.horizontal, 16)

                if sourceMode == 0 {
                    localListView(accentColor: accentColor)
                } else {
                    remoteListView(accentColor: accentColor)
                }
            }
        }
        .navigationTitle(store.t("文件"))
        .navigationBarTitleDisplayMode(.inline)
        .onAppear { reloadLocal() }
        .toolbar {
            ToolbarItemGroup(placement: .topBarTrailing) {
                if sourceMode == 0 {
                    Menu {
                        Button { draftName = ""; showNewFolder = true } label: {
                            Label("新建文件夹", systemImage: "folder.badge.plus")
                        }
                        Button { draftName = "note.md"; draftFileContent = "# 新笔记\n"; showNewFile = true } label: {
                            Label("新建文本 / 代码文件", systemImage: "doc.badge.plus")
                        }
                        Button { showImporter = true } label: {
                            Label("从「文件」导入到当前目录", systemImage: "square.and.arrow.down")
                        }
                    } label: {
                        Image(systemName: "plus")
                    }
                }
                Button {
                    if sourceMode == 0 { reloadLocal() } else { Task { await loadRemote() } }
                } label: {
                    Image(systemName: "arrow.clockwise")
                }
            }
        }
        .alert("新建文件夹", isPresented: $showNewFolder) {
            TextField("文件夹名称", text: $draftName)
            Button("创建") {
                let target = currentSubpath.isEmpty ? draftName : "\(currentSubpath)/\(draftName)"
                Task {
                    _ = await store.sandboxEngine.runTerminalCommand("mkdir \(target)", permission: .auto)
                    reloadLocal()
                }
            }
            Button("取消", role: .cancel) {}
        }
        .sheet(isPresented: $showNewFile) {
            NavigationStack {
                Form {
                    TextField("文件名（如 demo.html / notes.md）", text: $draftName)
                        .textInputAutocapitalization(.never)
                    TextEditor(text: $draftFileContent)
                        .frame(height: 220)
                        .font(.callout.monospaced())
                }
                .navigationTitle("新建文件")
                .navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .topBarLeading) { Button("取消") { showNewFile = false } }
                    ToolbarItem(placement: .topBarTrailing) {
                        Button("保存") {
                            let target = currentSubpath.isEmpty ? draftName : "\(currentSubpath)/\(draftName)"
                            Task {
                                let json = try? JSONSerialization.data(withJSONObject: ["path": target, "content": draftFileContent])
                                let str = json.flatMap { String(data: $0, encoding: .utf8) } ?? "{}"
                                _ = await store.sandboxEngine.executeTool(name: "write_file", argumentsJSON: str, permission: .auto)
                                reloadLocal()
                                showNewFile = false
                            }
                        }
                        .bold()
                    }
                }
            }
        }
        .sheet(isPresented: Binding(get: { editingRemotePath != nil }, set: { if !$0 { editingRemotePath = nil } })) {
            NavigationStack {
                TextEditor(text: $editingRemoteContent)
                    .font(.system(.footnote, design: .monospaced))
                    .padding(12)
                    .navigationTitle(editingRemotePath ?? "编辑远端文件")
                    .navigationBarTitleDisplayMode(.inline)
                    .toolbar {
                        ToolbarItem(placement: .topBarLeading) { Button("取消") { editingRemotePath = nil } }
                        ToolbarItem(placement: .topBarTrailing) {
                            Button("保存到电脑") {
                                guard let p = editingRemotePath else { return }
                                Task {
                                    do {
                                        try await store.desktopClient.writeRemoteFile(rootId: selectedRootId, path: p, content: editingRemoteContent)
                                        store.showToast("已保存到电脑端：\(p)")
                                        editingRemotePath = nil
                                    } catch {
                                        store.showToast("保存失败：\(error.localizedDescription)")
                                    }
                                }
                            }
                            .bold()
                        }
                    }
            }
        }
        .fileImporter(isPresented: $showImporter, allowedContentTypes: [.item]) { result in
            if case let .success(url) = result, url.startAccessingSecurityScopedResource() {
                defer { url.stopAccessingSecurityScopedResource() }
                store.importFileToWorkspace(url, subpath: currentSubpath)
                reloadLocal()
            }
        }
    }

    @ViewBuilder
    private func localListView(accentColor: Color) -> some View {
        let imageEntries = entries.filter { !$0.isDirectory && DeliveredFileKind.infer(from: $0.name) == .image }
        if entries.isEmpty {
            ContentUnavailableView(
                "当前目录为空",
                systemImage: "folder",
                description: Text("点击右上角 + 可新建文件夹/文件或导入文档；模型交付的 HTML、代码、SVG、PDF 和图片都会保存在这里。")
            )
        } else {
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 12) {
                    // Session Media Thumbnail Strip (matching Android LocalFilesScreen)
                    if !imageEntries.isEmpty {
                        Text("工作区图片（\(imageEntries.count)）")
                            .font(.caption.weight(.semibold))
                            .foregroundStyle(.secondary)
                        ScrollView(.horizontal, showsIndicators: false) {
                            HStack(spacing: 10) {
                                ForEach(imageEntries, id: \.relativePath) { imgEntry in
                                    Button {
                                        store.activeDeliveredFile = DeliveredFile(
                                            id: imgEntry.relativePath,
                                            name: imgEntry.name,
                                            relativePath: imgEntry.relativePath,
                                            sizeBytes: imgEntry.sizeBytes,
                                            kind: .image,
                                            localURLString: imgEntry.url.absoluteString
                                        )
                                    } label: {
                                        #if canImport(UIKit)
                                        if let d = try? Data(contentsOf: imgEntry.url), let ui = UIImage(data: d) {
                                            Image(uiImage: ui)
                                                .resizable()
                                                .scaledToFill()
                                                .frame(width: 78, height: 78)
                                                .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
                                        }
                                        #endif
                                    }
                                    .buttonStyle(.plain)
                                }
                            }
                        }
                    }

                    ForEach(entries, id: \.relativePath) { entry in
                        let kind = DeliveredFileKind.infer(from: entry.name)
                        let iconColor = entry.isDirectory ? Color.orange : colorForKind(kind, fallback: accentColor)
                        let isPluginPack = entry.name.lowercased().hasSuffix(".dshgo.json")

                        Button {
                            if entry.isDirectory {
                                currentSubpath = entry.relativePath
                                reloadLocal()
                            } else {
                                store.activeDeliveredFile = DeliveredFile(
                                    id: entry.relativePath,
                                    name: entry.name,
                                    relativePath: entry.relativePath,
                                    sizeBytes: entry.sizeBytes,
                                    kind: kind,
                                    localURLString: entry.url.absoluteString
                                )
                            }
                        } label: {
                            HStack(spacing: 12) {
                                Image(systemName: entry.isDirectory ? "folder.fill" : fileIcon(kind))
                                    .font(.title3)
                                    .foregroundStyle(iconColor)
                                    .frame(width: 38, height: 38)
                                    .background(RoundedRectangle(cornerRadius: 10).fill(iconColor.opacity(0.14)))
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(entry.name)
                                        .font(.subheadline.weight(.semibold))
                                        .foregroundStyle(.primary)
                                        .lineLimit(1)
                                    HStack(spacing: 6) {
                                        Text(entry.isDirectory ? "文件夹" : "\(kind.badgeLabel) · \(ByteCountFormatter.string(fromByteCount: entry.sizeBytes, countStyle: .file))")
                                        if let dt = entry.modifiedAt {
                                            Text("· \(dt.formatted(date: .numeric, time: .shortened))")
                                        }
                                    }
                                    .font(.caption2)
                                    .foregroundStyle(.secondary)
                                    .lineLimit(1)
                                }
                                Spacer()
                                if isPluginPack {
                                    Button("安装插件") {
                                        if let raw = try? String(contentsOf: entry.url, encoding: .utf8) {
                                            do {
                                                try store.installPluginJSON(raw)
                                            } catch {
                                                store.showToast("插件校验失败：\(error.localizedDescription)")
                                            }
                                        }
                                    }
                                    .buttonStyle(.borderedProminent)
                                    .tint(accentColor)
                                    .controlSize(.mini)
                                } else {
                                    Image(systemName: "chevron.right")
                                        .font(.caption)
                                        .foregroundStyle(.tertiary)
                                }
                            }
                            .padding(14)
                            .dshGlassCard(cornerRadius: 18, theme: store.visualTheme, intensity: store.glassIntensity, interactive: true)
                        }
                        .buttonStyle(.plain)
                        .contextMenu {
                            if isPluginPack {
                                Button("安装为 DSH 插件", systemImage: "puzzlepiece.extension") {
                                    if let raw = try? String(contentsOf: entry.url, encoding: .utf8) {
                                        try? store.installPluginJSON(raw)
                                    }
                                }
                            }
                            Button("删除", role: .destructive) {
                                try? FileManager.default.removeItem(at: entry.url)
                                reloadLocal()
                            }
                        }
                    }
                }
                .padding(16)
            }
        }
    }

    @ViewBuilder
    private func remoteListView(accentColor: Color) -> some View {
        ScrollView {
            LazyVStack(spacing: 10) {
                if remoteEntries.isEmpty {
                    ContentUnavailableView("电脑工作区暂无可见条目", systemImage: "externaldrive.connected.to.line.below")
                        .padding(.top, 40)
                } else {
                    ForEach(remoteEntries) { item in
                        let kind = DeliveredFileKind.infer(from: item.name)
                        Button {
                            if item.isDirectory {
                                currentSubpath = item.path
                                Task { await loadRemote() }
                            } else {
                                Task { await openRemoteFile(item) }
                            }
                        } label: {
                            HStack(spacing: 12) {
                                Image(systemName: item.isDirectory ? "folder.fill" : fileIcon(kind))
                                    .foregroundStyle(item.isDirectory ? .orange : colorForKind(kind, fallback: accentColor))
                                    .frame(width: 28)
                                Text(item.name)
                                    .font(.subheadline.weight(.medium))
                                    .foregroundStyle(.primary)
                                    .lineLimit(1)
                                Spacer()
                                if let sz = item.size, !item.isDirectory {
                                    Text(ByteCountFormatter.string(fromByteCount: sz, countStyle: .file))
                                        .font(.caption2)
                                        .foregroundStyle(.secondary)
                                }
                                Image(systemName: "chevron.right").font(.caption2).foregroundStyle(.tertiary)
                            }
                            .padding(14)
                            .dshGlassCard(cornerRadius: 16, theme: store.visualTheme, intensity: store.glassIntensity)
                        }
                        .buttonStyle(.plain)
                        .contextMenu {
                            if !item.isDirectory {
                                Button("在线编辑文本") {
                                    Task { await editRemoteFile(item) }
                                }
                                Button("删除远端文件", role: .destructive) {
                                    Task {
                                        try? await store.desktopClient.deleteRemoteEntry(rootId: selectedRootId, path: item.path)
                                        await loadRemote()
                                    }
                                }
                            }
                        }
                    }
                }
            }
            .padding(16)
        }
    }

    private func openRemoteFile(_ item: RemoteDirectoryEntry) async {
        loadingRemoteFile = true
        defer { loadingRemoteFile = false }
        do {
            let data = try await store.desktopClient.readRemoteFile(rootId: selectedRootId, path: item.path)
            let cacheURL = FileManager.default.temporaryDirectory.appendingPathComponent("remote-\(item.name)")
            try data.write(to: cacheURL, options: .atomic)
            let inlineText = String(data: data, encoding: .utf8)
            store.activeDeliveredFile = DeliveredFile(
                id: "remote-\(item.path)",
                name: item.name,
                relativePath: item.path,
                sizeBytes: Int64(data.count),
                localURLString: cacheURL.absoluteString,
                inlineContent: inlineText
            )
        } catch {
            store.showToast("读取远端文件失败：\(error.localizedDescription)")
        }
    }

    private func editRemoteFile(_ item: RemoteDirectoryEntry) async {
        loadingRemoteFile = true
        defer { loadingRemoteFile = false }
        do {
            let data = try await store.desktopClient.readRemoteFile(rootId: selectedRootId, path: item.path)
            guard let text = String(data: data, encoding: .utf8) else {
                store.showToast("仅支持编辑 UTF-8 文本或代码文件")
                return
            }
            editingRemoteContent = text
            editingRemotePath = item.path
        } catch {
            store.showToast("读取远端文件失败：\(error.localizedDescription)")
        }
    }

    private func reloadLocal() {
        entries = store.listWorkspaceEntries(subpath: currentSubpath)
    }

    private func loadRemote() async {
        if selectedRootId.isEmpty {
            if store.remoteRoots.isEmpty { await store.refreshRemoteSessions() }
            selectedRootId = store.remoteRoots.first?.id ?? ""
        }
        guard !selectedRootId.isEmpty else { return }
        remoteEntries = (try? await store.desktopClient.fetchRemoteEntries(rootId: selectedRootId, path: currentSubpath)) ?? []
    }

    private func fileIcon(_ kind: DeliveredFileKind) -> String {
        switch kind {
        case .html: return "globe"
        case .svg: return "scribble.variable"
        case .pdf: return "doc.richtext.fill"
        case .archive: return "doc.zipper"
        case .office: return "doc.text.fill"
        case .image: return "photo"
        case .video: return "play.rectangle.fill"
        case .audio: return "waveform"
        case .code: return "chevron.left.forwardslash.chevron.right"
        case .markdown: return "doc.richtext"
        case .csv: return "tablecells"
        case .text, .binary: return "doc.text"
        }
    }

    private func colorForKind(_ kind: DeliveredFileKind, fallback: Color) -> Color {
        switch kind {
        case .html, .svg: return .blue
        case .pdf: return .red
        case .archive: return .purple
        case .office: return .indigo
        case .image: return .pink
        case .video: return .orange
        case .audio: return .teal
        case .csv: return .green
        default: return fallback
        }
    }
}
