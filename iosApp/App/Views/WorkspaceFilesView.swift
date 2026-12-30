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

    private struct EditingRemoteTarget: Identifiable, Equatable {
        var id: String { "\(rootId)::\(path)" }
        let rootId: String
        let path: String
        let displayName: String
    }

    @State private var sourceMode = 0 // 0=Local Sandbox, 1=Remote Desktop
    @State private var selectedLocalFolderId: String = ChatConversation.defaultSandboxBindingId
    @State private var currentSubpath = ""
    @State private var entries: [WorkspaceFileEntry] = []
    @State private var entriesOwnerFolderId: String = ChatConversation.defaultSandboxBindingId
    @State private var localLoadGeneration: UInt64 = 0
    @State private var isLoadingLocal = false
    @State private var localLoadTask: Task<Void, Never>?
    @State private var remoteEntries: [RemoteDirectoryEntry] = []
    @State private var remoteEntriesOwnerRootId: String = ""
    @State private var remoteLoadGeneration: UInt64 = 0
    @State private var isLoadingRemoteList = false
    @State private var remoteLoadTask: Task<Void, Never>?
    @State private var selectedRootId: String = ""
    @State private var showNewFolder = false
    @State private var showNewFile = false
    @State private var pendingCreateFolderId: String = ChatConversation.defaultSandboxBindingId
    @State private var pendingCreateSubpath: String = ""
    @State private var showImporter = false
    @State private var showExternalFolderImporter = false
    @State private var draftName = ""
    @State private var draftFileContent = ""
    @State private var loadingRemoteFile = false
    @State private var loadingFileName: String?
    @State private var inlineError: String?
    @State private var previewFile: DeliveredFile?
    @State private var editingRemoteTarget: EditingRemoteTarget?
    @State private var editingRemoteContent = ""

    var body: some View {
        let dark = colorScheme == .dark
        let accentColor = Color(dsh: store.resolvedAccent(dark: dark).seedColor(dark: dark))

        ZStack {
            DshAuroraBackdrop(theme: store.visualTheme, accent: store.resolvedAccent(dark: dark), pluginBackground: store.activePluginBackground)

            VStack(spacing: 10) {
                if store.hasActiveDesktopConnection {
                    Picker(store.t("文件来源"), selection: $sourceMode) {
                        Text(store.t("手机沙箱工作区")).tag(0)
                        Text(store.t("电脑端工作区")).tag(1)
                    }
                    .pickerStyle(.segmented)
                    .padding(.horizontal, 16)
                    .onChange(of: sourceMode) { _, mode in
                        currentSubpath = ""
                        inlineError = nil
                        entries = []
                        remoteEntries = []
                        if mode == 1 { reloadRemote() } else { reloadLocal() }
                    }
                }

                // Local Workspace Folder Switcher (Default Sandbox + Isolated Workspaces + External iOS Folders)
                if sourceMode == 0 && !store.folders.isEmpty {
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 8) {
                            let defaultSel = selectedLocalFolderId == ChatConversation.defaultSandboxBindingId
                            Button {
                                selectedLocalFolderId = ChatConversation.defaultSandboxBindingId
                                currentSubpath = ""
                                reloadLocal()
                            } label: {
                                Label(store.t("默认沙箱"), systemImage: "tray.full.fill")
                                    .font(.caption.weight(defaultSel ? .bold : .medium))
                                    .padding(.horizontal, 12)
                                    .padding(.vertical, 6)
                                    .dshGlassCapsule(theme: store.visualTheme, tint: defaultSel ? accentColor : nil)
                            }
                            .buttonStyle(.plain)

                            ForEach(store.folders) { folder in
                                let sel = selectedLocalFolderId == folder.id
                                Button {
                                    selectedLocalFolderId = folder.id
                                    currentSubpath = ""
                                    reloadLocal()
                                } label: {
                                    Label(folder.name, systemImage: folder.isExternal ? "externaldrive.fill" : "folder.fill")
                                        .font(.caption.weight(sel ? .bold : .medium))
                                        .foregroundStyle(sel ? (folder.isExternal ? Color.blue : accentColor) : .primary)
                                        .padding(.horizontal, 12)
                                        .padding(.vertical, 6)
                                        .dshGlassCapsule(theme: store.visualTheme, tint: sel ? (folder.isExternal ? .blue : accentColor) : nil)
                                }
                                .buttonStyle(.plain)
                            }
                        }
                        .padding(.horizontal, 16)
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
                                    inlineError = nil
                                    reloadRemote()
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
                            if sourceMode == 0 { reloadLocal() } else { reloadRemote() }
                        } label: {
                            Label(store.t("上级"), systemImage: "chevron.left")
                                .font(.caption.weight(.semibold))
                        }
                        .buttonStyle(.bordered)
                        .controlSize(.mini)
                    }
                    Image(systemName: "folder.fill").font(.caption).foregroundStyle(accentColor)
                    Text(currentSubpath.isEmpty ? "\(activeLocalFolderTitle) /" : "\(activeLocalFolderTitle)/\(currentSubpath)")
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

                if let err = inlineError {
                    HStack(spacing: 8) {
                        Image(systemName: "exclamationmark.triangle.fill")
                            .font(.caption)
                            .foregroundStyle(.orange)
                        Text(err)
                            .font(.caption)
                            .foregroundStyle(.orange)
                            .lineLimit(3)
                        Spacer()
                        Button { inlineError = nil } label: {
                            Image(systemName: "xmark.circle.fill")
                                .font(.caption)
                                .foregroundStyle(.secondary)
                        }
                        .buttonStyle(.plain)
                    }
                    .padding(.horizontal, 12)
                    .padding(.vertical, 8)
                    .background(RoundedRectangle(cornerRadius: 12).fill(Color.orange.opacity(0.12)))
                    .padding(.horizontal, 16)
                }

                if sourceMode == 0 {
                    localListView(accentColor: accentColor)
                } else {
                    remoteListView(accentColor: accentColor)
                }
            }

            if loadingRemoteFile, let name = loadingFileName {
                VStack(spacing: 10) {
                    ProgressView()
                        .controlSize(.regular)
                    Text("\(store.t("正在从电脑加载")) \(name)…")
                        .font(.caption.weight(.medium))
                        .foregroundStyle(.primary)
                        .lineLimit(2)
                        .multilineTextAlignment(.center)
                }
                .padding(.horizontal, 22)
                .padding(.vertical, 16)
                .dshGlassCard(cornerRadius: 20, theme: store.visualTheme, intensity: store.glassIntensity)
                .shadow(color: .black.opacity(0.18), radius: 18, y: 8)
                .padding(.horizontal, 36)
            }
        }
        .sheet(item: $previewFile) { file in
            DeliveredFileViewer(file: file).environment(store)
        }
        .navigationTitle(store.isDesktopMode && sourceMode == 1 ? store.t("电脑端文件") : store.t("文件"))
        .navigationBarTitleDisplayMode(.inline)
        .onAppear {
            selectedLocalFolderId = store.activeConversation.boundFolderId ?? ChatConversation.defaultSandboxBindingId
            if store.isDesktopMode && store.hasActiveDesktopConnection {
                sourceMode = 1
                reloadRemote()
            } else {
                sourceMode = 0
                reloadLocal()
            }
        }
        .toolbar {
            ToolbarItemGroup(placement: .topBarTrailing) {
                if sourceMode == 0 {
                    Menu {
                        Button { showExternalFolderImporter = true } label: {
                            Label(store.t("绑定手机真实文件夹"), systemImage: "folder.badge.gearshape")
                        }
                        Divider()
                        Button {
                            draftName = ""
                            pendingCreateFolderId = selectedLocalFolderId
                            pendingCreateSubpath = currentSubpath
                            showNewFolder = true
                        } label: {
                            Label(store.t("新建文件夹"), systemImage: "folder.badge.plus")
                        }
                        Button {
                            draftName = "note.md"
                            draftFileContent = store.t("# 新笔记\n")
                            pendingCreateFolderId = selectedLocalFolderId
                            pendingCreateSubpath = currentSubpath
                            showNewFile = true
                        } label: {
                            Label(store.t("新建文本 / 代码文件"), systemImage: "doc.badge.plus")
                        }
                        Button { showImporter = true } label: {
                            Label(store.t("从「文件」导入到当前目录"), systemImage: "square.and.arrow.down")
                        }
                    } label: {
                        Image(systemName: "plus")
                    }
                }
                Button {
                    if sourceMode == 0 { reloadLocal() } else { reloadRemote() }
                } label: {
                    Image(systemName: "arrow.clockwise")
                }
            }
        }
        .alert(store.t("新建文件夹"), isPresented: $showNewFolder) {
            TextField(store.t("文件夹名称"), text: $draftName)
            Button(store.t("创建")) {
                let targetSubpath = pendingCreateSubpath.isEmpty ? draftName : "\(pendingCreateSubpath)/\(draftName)"
                let targetFolderId = pendingCreateFolderId
                Task {
                    let escaped = targetSubpath.replacingOccurrences(of: "\\", with: "\\\\").replacingOccurrences(of: "\"", with: "\\\"")
                    await store.runLocalWorkspaceFileOp(subpath: "", folderId: targetFolderId, command: "mkdir \"\(escaped)\"")
                    if selectedLocalFolderId == targetFolderId {
                        reloadLocal()
                    }
                }
            }
            Button(store.t("取消"), role: .cancel) {}
        }
        .sheet(isPresented: $showNewFile) {
            NavigationStack {
                Form {
                    TextField(store.t("文件名（如 demo.html / notes.md）"), text: $draftName)
                        .textInputAutocapitalization(.never)
                    TextEditor(text: $draftFileContent)
                        .frame(height: 220)
                        .font(.callout.monospaced())
                }
                .navigationTitle(store.t("新建文件"))
                .navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .topBarLeading) { Button(store.t("取消")) { showNewFile = false } }
                    ToolbarItem(placement: .topBarTrailing) {
                        Button(store.t("保存")) {
                            let targetPath = pendingCreateSubpath.isEmpty ? draftName : "\(pendingCreateSubpath)/\(draftName)"
                            let targetFolderId = pendingCreateFolderId
                            Task {
                                await store.writeLocalWorkspaceFile(relativePath: targetPath, content: draftFileContent, folderId: targetFolderId)
                                if selectedLocalFolderId == targetFolderId {
                                    reloadLocal()
                                }
                                showNewFile = false
                            }
                        }
                        .bold()
                    }
                }
            }
        }
        .sheet(item: $editingRemoteTarget) { target in
            NavigationStack {
                TextEditor(text: $editingRemoteContent)
                    .font(.system(.footnote, design: .monospaced))
                    .padding(12)
                    .navigationTitle(target.displayName)
                    .navigationBarTitleDisplayMode(.inline)
                    .toolbar {
                        ToolbarItem(placement: .topBarLeading) { Button(store.t("取消")) { editingRemoteTarget = nil } }
                        ToolbarItem(placement: .topBarTrailing) {
                            Button(store.t("保存到电脑")) {
                                // Strictly write back to the immutable `(target.rootId, target.path)` captured at load time!
                                let immutableRoot = target.rootId
                                let immutablePath = target.path
                                let contentToSave = editingRemoteContent
                                Task {
                                    do {
                                        try await store.desktopClient.writeRemoteFile(rootId: immutableRoot, path: immutablePath, content: contentToSave)
                                        store.showToast(String(format: store.t("已保存到电脑端：%@"), "\(immutablePath)"))
                                        editingRemoteTarget = nil
                                    } catch {
                                        store.showToast(String(format: store.t("保存失败：%@"), "\(error.localizedDescription)"))
                                    }
                                }
                            }
                            .bold()
                        }
                    }
            }
        }
        .fileImporter(isPresented: $showImporter, allowedContentTypes: [.item]) { result in
            if case let .success(url) = result {
                let subpath = currentSubpath
                let folderId = selectedLocalFolderId
                Task {
                    let imported = await store.importFileToWorkspaceAsync(url, subpath: subpath, folderId: folderId)
                    if imported != nil, selectedLocalFolderId == folderId, currentSubpath == subpath {
                        reloadLocal()
                    }
                }
            }
        }
        .fileImporter(isPresented: $showExternalFolderImporter, allowedContentTypes: [.folder]) { result in
            if case let .success(url) = result {
                do {
                    let bound = try store.bindExternalFolder(url: url, bindToActive: true)
                    selectedLocalFolderId = bound.id
                    currentSubpath = ""
                    reloadLocal()
                } catch {
                    inlineError = String(format: store.t("绑定外部文件夹失败：%@"), "\(error.localizedDescription)")
                }
            }
        }
    }

    private var activeLocalFolderTitle: String {
        if sourceMode == 1 { return store.t("电脑目录") }
        if selectedLocalFolderId == ChatConversation.defaultSandboxBindingId { return store.t("默认沙箱") }
        return store.folders.first(where: { $0.id == selectedLocalFolderId })?.name ?? store.t("工作区根目录")
    }

    @ViewBuilder
    private func localListView(accentColor: Color) -> some View {
        let rowOwnerFolderId = entriesOwnerFolderId
        if isLoadingLocal && entries.isEmpty {
            ProgressView()
                .frame(maxWidth: .infinity, maxHeight: .infinity)
        } else if entries.isEmpty {
            ContentUnavailableView(
                store.t("当前目录为空"),
                systemImage: "folder",
                description: Text(store.t("点击右上角 + 可新建文件夹/文件或导入文档；模型交付的 HTML、代码、SVG、PDF 和图片都会保存在这里。"))
            )
        } else {
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 12) {
                    ForEach(entries, id: \.relativePath) { entry in
                        let kind = DeliveredFileKind.infer(from: entry.name)
                        let iconColor = entry.isDirectory ? Color.orange : colorForFileName(entry.name, kind: kind, fallback: accentColor)
                        let isPluginPack = entry.name.lowercased().hasSuffix(".dshgo.json")

                        Button {
                            if entry.isDirectory {
                                currentSubpath = entry.relativePath
                                reloadLocal()
                            } else {
                                let relPath = entry.relativePath
                                let name = entry.name
                                let sizeBytes = entry.sizeBytes
                                let folderId = rowOwnerFolderId
                                let loadGen = localLoadGeneration
                                Task {
                                    loadingRemoteFile = true
                                    loadingFileName = name
                                    defer {
                                        loadingRemoteFile = false
                                        loadingFileName = nil
                                    }
                                    let file = await store.prepareLocalFileForPreviewAsync(
                                        relativePath: relPath,
                                        name: name,
                                        sizeBytes: sizeBytes,
                                        folderId: folderId
                                    )
                                    guard localLoadGeneration == loadGen else { return }
                                    previewFile = file
                                }
                            }
                        } label: {
                            HStack(spacing: 12) {
                                localEntryLeadingVisual(entry: entry, kind: kind, iconColor: iconColor, folderId: rowOwnerFolderId)
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(entry.name)
                                        .font(.subheadline.weight(.semibold))
                                        .foregroundStyle(.primary)
                                        .lineLimit(1)
                                    HStack(spacing: 6) {
                                        Text(entry.isDirectory ? store.t("文件夹") : "\(kind.badgeLabel) · \(ByteCountFormatter.string(fromByteCount: entry.sizeBytes, countStyle: .file))")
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
                                    Button(store.t("安装插件")) {
                                        if let raw = try? String(contentsOf: entry.url, encoding: .utf8) {
                                            do {
                                                try store.installPluginJSON(raw)
                                            } catch {
                                                store.showToast(String(format: store.t("插件校验失败：%@"), "\(error.localizedDescription)"))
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
                        .disabled(isLoadingLocal)
                        .contextMenu {
                            if isPluginPack {
                                Button(store.t("安装为 DSH 插件"), systemImage: "puzzlepiece.extension") {
                                    do {
                                        try store.installPluginJSON(String(contentsOf: entry.url, encoding: .utf8))
                                    } catch { store.showToast(error.localizedDescription) }
                                }
                            }
                            Button(store.t("删除"), role: .destructive) {
                                let immutableFolderId = rowOwnerFolderId
                                let immutablePath = entry.relativePath
                                store.deleteLocalWorkspaceEntry(relativePath: immutablePath, folderId: immutableFolderId)
                                if selectedLocalFolderId == immutableFolderId {
                                    reloadLocal()
                                }
                            }
                        }
                    }
                }
                .padding(16)
            }
        }
    }

    @ViewBuilder
    private func localEntryLeadingVisual(
        entry: WorkspaceFileEntry,
        kind: DeliveredFileKind,
        iconColor: Color,
        folderId: String
    ) -> some View {
        #if canImport(UIKit)
        if !entry.isDirectory, kind == .image {
            AsyncWorkspaceThumbnailView(
                cacheKey: "ws-\(folderId)-\(entry.relativePath)-\(entry.sizeBytes)",
                relativePath: entry.relativePath,
                folderId: folderId,
                fallbackIcon: fileIcon(for: entry.name, kind: kind),
                iconColor: iconColor
            )
        } else {
            Image(systemName: entry.isDirectory ? "folder.fill" : fileIcon(for: entry.name, kind: kind))
                .font(.title3)
                .foregroundStyle(iconColor)
                .frame(width: 40, height: 40)
                .background(RoundedRectangle(cornerRadius: 10, style: .continuous).fill(iconColor.opacity(0.14)))
        }
        #else
        Image(systemName: entry.isDirectory ? "folder.fill" : fileIcon(for: entry.name, kind: kind))
            .font(.title3)
            .foregroundStyle(iconColor)
            .frame(width: 40, height: 40)
            .background(RoundedRectangle(cornerRadius: 10, style: .continuous).fill(iconColor.opacity(0.14)))
        #endif
    }

    @ViewBuilder
    private func remoteListView(accentColor: Color) -> some View {
        let rowOwnerRootId = remoteEntriesOwnerRootId
        ScrollView {
            LazyVStack(spacing: 10) {
                if isLoadingRemoteList && remoteEntries.isEmpty {
                    ProgressView()
                        .padding(.top, 48)
                } else if remoteEntries.isEmpty {
                    ContentUnavailableView(store.t("电脑工作区暂无可见条目"), systemImage: "externaldrive.connected.to.line.below")
                        .padding(.top, 40)
                } else {
                    ForEach(remoteEntries) { item in
                        let kind = DeliveredFileKind.infer(from: item.name)
                        Button {
                            if item.isDirectory {
                                currentSubpath = item.path
                                reloadRemote()
                            } else {
                                Task { await openRemoteFile(item, rootId: rowOwnerRootId, loadGen: remoteLoadGeneration) }
                            }
                        } label: {
                            HStack(spacing: 12) {
                                Image(systemName: item.isDirectory ? "folder.fill" : fileIcon(for: item.name, kind: kind))
                                    .foregroundStyle(item.isDirectory ? .orange : colorForFileName(item.name, kind: kind, fallback: accentColor))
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
                        .disabled(isLoadingRemoteList)
                        .contextMenu {
                            if !item.isDirectory {
                                Button(store.t("在线编辑文本")) {
                                    Task { await editRemoteFile(item, rootId: rowOwnerRootId, loadGen: remoteLoadGeneration) }
                                }
                                Button(store.t("删除远端文件"), role: .destructive) {
                                    let immutableRoot = rowOwnerRootId
                                    let immutablePath = item.path
                                    Task {
                                        do {
                                            try await store.desktopClient.deleteRemoteEntry(rootId: immutableRoot, path: immutablePath)
                                            if selectedRootId == immutableRoot { reloadRemote() }
                                        } catch { store.showToast(error.localizedDescription) }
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

    private func openRemoteFile(_ item: RemoteDirectoryEntry, rootId: String, loadGen: UInt64) async {
        guard !loadingRemoteFile, !rootId.isEmpty else { return }
        inlineError = nil
        loadingRemoteFile = true
        loadingFileName = item.name
        defer {
            loadingRemoteFile = false
            loadingFileName = nil
        }
        do {
            let (data, contentType) = try await store.desktopClient.readRemoteFileWithMetadata(rootId: rootId, path: item.path)
            guard remoteLoadGeneration == loadGen else { return }
            let previewDir = FileManager.default.temporaryDirectory
                .appendingPathComponent("dsh-remote-preview/\(UUID().uuidString)", isDirectory: true)
            try FileManager.default.createDirectory(at: previewDir, withIntermediateDirectories: true)
            let safeName = item.name.replacingOccurrences(of: "/", with: "_").replacingOccurrences(of: ":", with: "_")
            let cacheURL = previewDir.appendingPathComponent(safeName.isEmpty ? "file" : safeName)
            try data.write(to: cacheURL, options: .atomic)
            let resolvedKind = DeliveredFileKind.infer(from: item.name, mimeType: contentType)
            let isTextKind: Bool = switch resolvedKind {
            case .html, .svg, .code, .markdown, .csv, .text: true
            default: false
            }
            let inlineText = isTextKind ? String(data: data, encoding: .utf8) : nil
            previewFile = DeliveredFile(
                id: "remote-\(rootId)-\(item.path)-\(UUID().uuidString)",
                name: item.name,
                relativePath: item.path,
                sizeBytes: Int64(data.count),
                kind: resolvedKind,
                localURLString: cacheURL.absoluteString,
                inlineContent: inlineText
            )
        } catch {
            guard remoteLoadGeneration == loadGen else { return }
            inlineError = String(format: store.t("读取远端文件失败：%@"), "\(error.localizedDescription)")
            store.showToast(String(format: store.t("读取远端文件失败：%@"), "\(error.localizedDescription)"))
        }
    }

    private func editRemoteFile(_ item: RemoteDirectoryEntry, rootId: String, loadGen: UInt64) async {
        guard !rootId.isEmpty else { return }
        loadingRemoteFile = true
        defer { loadingRemoteFile = false }
        do {
            let data = try await store.desktopClient.readRemoteFile(rootId: rootId, path: item.path)
            // Discard late response if user already switched away from this root/directory!
            guard remoteLoadGeneration == loadGen, selectedRootId == rootId else { return }
            guard let text = String(data: data, encoding: .utf8) else {
                store.showToast(store.t("仅支持编辑 UTF-8 文本或代码文件"))
                return
            }
            editingRemoteContent = text
            editingRemoteTarget = EditingRemoteTarget(rootId: rootId, path: item.path, displayName: item.name)
        } catch {
            guard remoteLoadGeneration == loadGen else { return }
            store.showToast(String(format: store.t("读取远端文件失败：%@"), "\(error.localizedDescription)"))
        }
    }

    private func reloadLocal() {
        let subpath = currentSubpath
        let folderId = selectedLocalFolderId
        localLoadGeneration &+= 1
        let gen = localLoadGeneration
        localLoadTask?.cancel()
        // Immediately clear stale rows from previous folder/subpath so old rows can NEVER be acted on during load.
        entries = []
        entriesOwnerFolderId = folderId
        isLoadingLocal = true
        localLoadTask = Task {
            let loaded = await store.listWorkspaceEntriesAsync(subpath: subpath, folderId: folderId)
            guard !Task.isCancelled, localLoadGeneration == gen else { return }
            entriesOwnerFolderId = folderId
            entries = loaded
            isLoadingLocal = false
        }
    }

    private func reloadRemote() {
        remoteLoadGeneration &+= 1
        let gen = remoteLoadGeneration
        remoteLoadTask?.cancel()
        remoteEntries = []
        isLoadingRemoteList = true
        let subpath = currentSubpath
        remoteLoadTask = Task {
            if selectedRootId.isEmpty {
                if store.remoteRoots.isEmpty { await store.refreshRemoteSessions() }
                guard !Task.isCancelled, remoteLoadGeneration == gen else { return }
                selectedRootId = store.remoteRoots.first?.id ?? ""
            }
            let targetRootId = selectedRootId
            guard !targetRootId.isEmpty else {
                isLoadingRemoteList = false
                return
            }
            let fetched = (try? await store.desktopClient.fetchRemoteEntries(rootId: targetRootId, path: subpath)) ?? []
            guard !Task.isCancelled, remoteLoadGeneration == gen else { return }
            remoteEntriesOwnerRootId = targetRootId
            remoteEntries = fetched
            isLoadingRemoteList = false
        }
    }

    private func fileIcon(for name: String, kind: DeliveredFileKind) -> String {
        if kind == .office {
            let lower = name.lowercased()
            if lower.hasSuffix(".ppt") || lower.hasSuffix(".pptx") || lower.hasSuffix(".key") { return "rectangle.on.rectangle.angled" }
            if lower.hasSuffix(".xls") || lower.hasSuffix(".xlsx") || lower.hasSuffix(".numbers") { return "tablecells.fill" }
            return "doc.richtext.fill"
        }
        return fileIcon(kind)
    }

    private func colorForFileName(_ name: String, kind: DeliveredFileKind, fallback: Color) -> Color {
        if kind == .office {
            let lower = name.lowercased()
            if lower.hasSuffix(".ppt") || lower.hasSuffix(".pptx") || lower.hasSuffix(".key") { return .orange }
            if lower.hasSuffix(".xls") || lower.hasSuffix(".xlsx") || lower.hasSuffix(".numbers") { return .green }
            return Color(hex: 0x2563EB)
        }
        return colorForKind(kind, fallback: fallback)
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

// MARK: - Task Mode Folder Binding & Real Directory Permission Sheet

struct TaskFolderPickerSheet: View {
    @Environment(AppStore.self) private var store
    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.dismiss) private var dismiss

    @State private var showExternalImporter = false
    @State private var showCreateSandbox = false
    @State private var newSandboxFolderName = ""
    @State private var errorMessage: String?

    var body: some View {
        let dark = colorScheme == .dark
        let accent = Color(dsh: store.resolvedAccent(dark: dark).seedColor(dark: dark))
        let boundId = store.activeConversation.boundFolderId
        let sortedFolders = store.folders.sorted { a, b in
            if a.isExternal != b.isExternal { return a.isExternal }
            if a.isPinned != b.isPinned { return a.isPinned }
            return a.createdAt > b.createdAt
        }

        NavigationStack {
            ZStack {
                DshAuroraBackdrop(
                    theme: store.visualTheme,
                    accent: store.resolvedAccent(dark: dark),
                    pluginBackground: store.activePluginBackground,
                    mood: .task
                )

                ScrollView(showsIndicators: false) {
                    VStack(alignment: .leading, spacing: 18) {
                        Text(store.t("任务模式将在已绑定目录内读取、创建与修改文件，并严格遵守你选择的文件读写权限。"))
                            .font(.footnote)
                            .foregroundStyle(.secondary)
                            .padding(.horizontal, 4)

                        if let err = errorMessage {
                            HStack(spacing: 8) {
                                Image(systemName: "exclamationmark.triangle.fill")
                                    .font(.caption)
                                    .foregroundStyle(.orange)
                                Text(err)
                                    .font(.caption)
                                    .foregroundStyle(.orange)
                                Spacer()
                            }
                            .padding(12)
                            .background(RoundedRectangle(cornerRadius: 14).fill(Color.orange.opacity(0.12)))
                        }

                        // 1. Bind Real iOS External Directory (On My iPhone / iCloud Drive via Security-Scoped Bookmark)
                        VStack(alignment: .leading, spacing: 8) {
                            Text(store.t("绑定手机真实目录"))
                                .font(.caption.weight(.semibold))
                                .foregroundStyle(.secondary)
                                .padding(.horizontal, 4)

                            Button {
                                errorMessage = nil
                                showExternalImporter = true
                            } label: {
                                HStack(spacing: 14) {
                                    Image(systemName: "folder.badge.plus")
                                        .font(.title3.weight(.semibold))
                                        .foregroundStyle(.white)
                                        .frame(width: 44, height: 44)
                                        .background(
                                            RoundedRectangle(cornerRadius: 14, style: .continuous)
                                                .fill(LinearGradient(colors: [Color(hex: 0x3B82F6), Color(hex: 0x6366F1)], startPoint: .topLeading, endPoint: .bottomTrailing))
                                        )
                                    VStack(alignment: .leading, spacing: 3) {
                                        Text(store.t("从「文件」选择真实文件夹"))
                                            .font(.subheadline.weight(.semibold))
                                            .foregroundStyle(.primary)
                                        Text(store.t("支持「我的 iPhone / iCloud 云盘」，通过系统授权直接读写修改"))
                                            .font(.caption)
                                            .foregroundStyle(.secondary)
                                            .multilineTextAlignment(.leading)
                                    }
                                    Spacer()
                                    Image(systemName: "chevron.right")
                                        .font(.caption.weight(.semibold))
                                        .foregroundStyle(.tertiary)
                                }
                                .padding(14)
                                .dshGlassCard(cornerRadius: 20, theme: store.visualTheme, intensity: store.glassIntensity, interactive: true)
                            }
                            .buttonStyle(.plain)
                        }

                        // 2. Select Bound / Sandbox Workspace Folder
                        VStack(alignment: .leading, spacing: 8) {
                            HStack {
                                Text(store.t("选择任务工作目录"))
                                    .font(.caption.weight(.semibold))
                                    .foregroundStyle(.secondary)
                                Spacer()
                                Button {
                                    withAnimation(.snappy(duration: 0.2)) {
                                        showCreateSandbox.toggle()
                                    }
                                } label: {
                                    Label(store.t("新建沙箱文件夹"), systemImage: "plus")
                                        .font(.caption.weight(.semibold))
                                        .foregroundStyle(accent)
                                }
                                .buttonStyle(.plain)
                            }
                            .padding(.horizontal, 4)

                            if showCreateSandbox {
                                HStack(spacing: 8) {
                                    TextField(store.t("输入新文件夹名称（如 笔记 / 项目A）"), text: $newSandboxFolderName)
                                        .font(.subheadline)
                                        .submitLabel(.done)
                                        .onSubmit { createAndBindSandbox() }
                                    Button(store.t("创建并绑定")) {
                                        createAndBindSandbox()
                                    }
                                    .font(.caption.weight(.semibold))
                                    .buttonStyle(.borderedProminent)
                                    .tint(accent)
                                    .disabled(newSandboxFolderName.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                                }
                                .padding(12)
                                .dshGlassCard(cornerRadius: 16, theme: store.visualTheme, intensity: store.glassIntensity)
                                .transition(.opacity.combined(with: .move(edge: .top)))
                            }

                            VStack(spacing: 8) {
                                ForEach(sortedFolders) { folder in
                                    let isSelected = boundId == folder.id
                                    Button {
                                        #if canImport(UIKit)
                                        UIImpactFeedbackGenerator(style: .light).impactOccurred()
                                        #endif
                                        store.bindActiveConversationToFolder(folder.id)
                                    } label: {
                                        HStack(spacing: 12) {
                                            Image(systemName: folder.isExternal ? "externaldrive.fill" : "folder.fill")
                                                .font(.title3)
                                                .foregroundStyle(folder.isExternal ? Color.blue : accent)
                                                .frame(width: 36, height: 36)
                                                .background(
                                                    RoundedRectangle(cornerRadius: 10, style: .continuous)
                                                        .fill((folder.isExternal ? Color.blue : accent).opacity(0.14))
                                                )
                                            VStack(alignment: .leading, spacing: 2) {
                                                HStack(spacing: 6) {
                                                    Text(folder.name)
                                                        .font(.subheadline.weight(.semibold))
                                                        .foregroundStyle(.primary)
                                                        .lineLimit(1)
                                                    Text(folder.isExternal ? store.t("真实目录") : store.t("沙箱目录"))
                                                        .font(.system(size: 10, weight: .semibold))
                                                        .foregroundStyle(folder.isExternal ? .blue : accent)
                                                        .padding(.horizontal, 6)
                                                        .padding(.vertical, 2)
                                                        .background(Capsule().fill((folder.isExternal ? Color.blue : accent).opacity(0.14)))
                                                }
                                                Text(folder.isExternal ? (folder.displayPath ?? store.t("手机真实目录 · 已授权读写")) : "DSHWorkspace/Workspaces/\(folder.name)")
                                                    .font(.caption2)
                                                    .foregroundStyle(.secondary)
                                                    .lineLimit(1)
                                            }
                                            Spacer()
                                            if isSelected {
                                                Image(systemName: "checkmark.circle.fill")
                                                    .font(.title3)
                                                    .foregroundStyle(folder.isExternal ? Color.blue : accent)
                                            }
                                        }
                                        .padding(13)
                                        .dshGlassCard(cornerRadius: 18, theme: store.visualTheme, intensity: store.glassIntensity, interactive: true)
                                        .overlay(
                                            RoundedRectangle(cornerRadius: 18, style: .continuous)
                                                .strokeBorder(isSelected ? (folder.isExternal ? Color.blue : accent).opacity(0.75) : .clear, lineWidth: 1.4)
                                        )
                                    }
                                    .buttonStyle(.plain)
                                }

                                // Default built-in Sandbox Workspace option
                                let defaultSelected = boundId == ChatConversation.defaultSandboxBindingId
                                Button {
                                    #if canImport(UIKit)
                                    UIImpactFeedbackGenerator(style: .light).impactOccurred()
                                    #endif
                                    store.bindActiveConversationToDefaultSandbox()
                                } label: {
                                    HStack(spacing: 12) {
                                        Image(systemName: "tray.full.fill")
                                            .font(.title3)
                                            .foregroundStyle(.indigo)
                                            .frame(width: 36, height: 36)
                                            .background(RoundedRectangle(cornerRadius: 10, style: .continuous).fill(Color.indigo.opacity(0.14)))
                                        VStack(alignment: .leading, spacing: 2) {
                                            Text(store.t("默认沙箱工作区"))
                                                .font(.subheadline.weight(.semibold))
                                                .foregroundStyle(.primary)
                                            Text(store.t("App 内置隔离目录，随时可用无需额外授权"))
                                                .font(.caption2)
                                                .foregroundStyle(.secondary)
                                        }
                                        Spacer()
                                        if defaultSelected {
                                            Image(systemName: "checkmark.circle.fill")
                                                .font(.title3)
                                                .foregroundStyle(.indigo)
                                        }
                                    }
                                    .padding(13)
                                    .dshGlassCard(cornerRadius: 18, theme: store.visualTheme, intensity: store.glassIntensity, interactive: true)
                                    .overlay(
                                        RoundedRectangle(cornerRadius: 18, style: .continuous)
                                            .strokeBorder(defaultSelected ? Color.indigo.opacity(0.75) : .clear, lineWidth: 1.4)
                                    )
                                }
                                .buttonStyle(.plain)
                            }
                        }

                        // 3. File Read/Write Permission Level
                        VStack(alignment: .leading, spacing: 8) {
                            Text(store.t("文件读写与修改权限"))
                                .font(.caption.weight(.semibold))
                                .foregroundStyle(.secondary)
                                .padding(.horizontal, 4)

                            VStack(spacing: 8) {
                                ForEach(LocalPermissionMode.allCases) { mode in
                                    let sel = store.permissionMode == mode
                                    let tint = permissionColor(mode)
                                    Button {
                                        #if canImport(UIKit)
                                        UIImpactFeedbackGenerator(style: .light).impactOccurred()
                                        #endif
                                        store.setPermissionMode(mode)
                                    } label: {
                                        HStack(spacing: 12) {
                                            Image(systemName: permissionIcon(mode))
                                                .font(.subheadline.weight(.semibold))
                                                .foregroundStyle(tint)
                                                .frame(width: 32, height: 32)
                                                .background(Circle().fill(tint.opacity(0.15)))
                                            VStack(alignment: .leading, spacing: 2) {
                                                Text(store.t(mode.labelZh))
                                                    .font(.subheadline.weight(.semibold))
                                                    .foregroundStyle(.primary)
                                                Text(store.t(mode.subtitleZh))
                                                    .font(.caption2)
                                                    .foregroundStyle(.secondary)
                                                    .multilineTextAlignment(.leading)
                                            }
                                            Spacer()
                                            if sel {
                                                Image(systemName: "checkmark.circle.fill")
                                                    .font(.body)
                                                    .foregroundStyle(tint)
                                            }
                                        }
                                        .padding(12)
                                        .dshGlassCard(cornerRadius: 16, theme: store.visualTheme, intensity: store.glassIntensity, interactive: true)
                                        .overlay(
                                            RoundedRectangle(cornerRadius: 16, style: .continuous)
                                                .strokeBorder(sel ? tint.opacity(0.72) : .clear, lineWidth: 1.3)
                                        )
                                    }
                                    .buttonStyle(.plain)
                                }
                            }
                        }
                    }
                    .padding(18)
                }
            }
            .navigationTitle(store.t("绑定任务文件夹"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    Button(store.t("关闭")) { dismiss() }
                }
                ToolbarItem(placement: .topBarTrailing) {
                    Button(store.t("开始任务")) {
                        if store.activeBoundWorkspace == nil {
                            store.bindActiveConversationToDefaultSandbox()
                        }
                        dismiss()
                    }
                    .bold()
                }
            }
        }
        .presentationDetents([.medium, .large])
        .presentationDragIndicator(.visible)
        .fileImporter(isPresented: $showExternalImporter, allowedContentTypes: [.folder]) { result in
            switch result {
            case let .success(url):
                do {
                    _ = try store.bindExternalFolder(url: url, bindToActive: true)
                    errorMessage = nil
                } catch {
                    errorMessage = String(format: store.t("授权外部文件夹失败：%@"), "\(error.localizedDescription)")
                }
            case let .failure(err):
                errorMessage = String(format: store.t("选择文件夹失败：%@"), "\(err.localizedDescription)")
            }
        }
    }

    private func createAndBindSandbox() {
        let trimmed = newSandboxFolderName.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return }
        _ = store.createFolder(name: trimmed, bindToActive: true)
        newSandboxFolderName = ""
        withAnimation(.snappy(duration: 0.2)) { showCreateSandbox = false }
    }

    private func permissionIcon(_ mode: LocalPermissionMode) -> String {
        switch mode {
        case .readOnly: return "eye.fill"
        case .ask: return "hand.raised.fill"
        case .auto: return "wand.and.stars"
        case .fullAccess: return "bolt.shield.fill"
        }
    }

    private func permissionColor(_ mode: LocalPermissionMode) -> Color {
        switch mode {
        case .readOnly: return .gray
        case .ask: return .orange
        case .auto: return .blue
        case .fullAccess: return .green
        }
    }
}

#if canImport(UIKit)
/// Cache-first, off-main-thread ImageIO thumbnail view for workspace files.
/// Never reads raw full-resolution image files on `@MainActor`; checks `NSCache` first and downsamples via `CGImageSourceCreateWithURL` on cache miss.
private struct AsyncWorkspaceThumbnailView: View {
    @Environment(AppStore.self) private var store
    let cacheKey: String
    let relativePath: String
    let folderId: String
    let fallbackIcon: String
    let iconColor: Color

    @State private var loadedImage: UIImage?

    var body: some View {
        let displayImage = loadedImage ?? DshThumbnailCache.shared.cachedThumbnail(forKey: cacheKey, maxPixelSize: 120)
        Group {
            if let displayImage {
                Image(uiImage: displayImage)
                    .resizable()
                    .scaledToFill()
                    .frame(width: 40, height: 40)
                    .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                    .overlay(
                        RoundedRectangle(cornerRadius: 10, style: .continuous)
                            .strokeBorder(Color.primary.opacity(0.08), lineWidth: 0.6)
                    )
            } else {
                Image(systemName: fallbackIcon)
                    .font(.title3)
                    .foregroundStyle(iconColor)
                    .frame(width: 40, height: 40)
                    .background(RoundedRectangle(cornerRadius: 10, style: .continuous).fill(iconColor.opacity(0.14)))
            }
        }
        .task(id: cacheKey) {
            if let cached = DshThumbnailCache.shared.cachedThumbnail(forKey: cacheKey, maxPixelSize: 120) {
                loadedImage = cached
                return
            }
            guard let ctx = store.resolveLocalThumbnailContext(relativePath: relativePath, folderId: folderId) else {
                return
            }
            let thumb = await DshThumbnailCache.shared.thumbnailAsync(
                forURL: ctx.fileURL,
                scopeRoot: ctx.scopeRoot,
                isSecurityScoped: ctx.isScoped,
                cacheKey: cacheKey,
                maxPixelSize: 120
            )
            guard !Task.isCancelled else { return }
            loadedImage = thumb
        }
    }
}
#endif
