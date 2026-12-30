import DSHarnessCore
import Foundation

extension AppStore {
    // MARK: - Workspace Files & Multi-Tab Terminal

    func defaultSandboxDirectoryURL() -> URL {
        let base = storageRootURL ?? FileManager.default.urls(for: .documentDirectory, in: .userDomainMask).first!
        let dir = base.appendingPathComponent("DSHWorkspace", isDirectory: true)
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        return dir
    }

    func sandboxDirectoryURL(for folder: WorkspaceFolder) -> URL {
        let safeId = folder.id.unicodeScalars.map { CharacterSet.alphanumerics.contains($0) ? Character($0) : "_" }
        let dir = defaultSandboxDirectoryURL()
            .appendingPathComponent("Workspaces", isDirectory: true)
            .appendingPathComponent(String(safeId), isDirectory: true)
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        return dir
    }

    /// Resolves the physical URL (and whether iOS Security-Scoped Resource access must be acquired) for a bound workspace ID.
    func resolveWorkspaceDirectory(for boundId: String?) -> (url: URL, isSecurityScoped: Bool) {
        guard let boundId, !boundId.isEmpty, boundId != ChatConversation.defaultSandboxBindingId else {
            return (defaultSandboxDirectoryURL(), false)
        }
        guard let idx = folders.firstIndex(where: { $0.id == boundId }) else {
            return (defaultSandboxDirectoryURL(), false)
        }
        let folder = folders[idx]
        if folder.isExternal, let bookmark = folder.bookmarkData {
            var isStale = false
            if let resolved = try? URL(resolvingBookmarkData: bookmark, options: [], relativeTo: nil, bookmarkDataIsStale: &isStale) {
                if isStale {
                    let started = resolved.startAccessingSecurityScopedResource()
                    if let refreshed = try? resolved.bookmarkData(options: [], includingResourceValuesForKeys: nil, relativeTo: nil) {
                        folders[idx].bookmarkData = refreshed
                        persistFolders()
                    }
                    if started { resolved.stopAccessingSecurityScopedResource() }
                }
                return (resolved, true)
            }
        }
        return (sandboxDirectoryURL(for: folder), false)
    }

    func resolveWorkspaceDirectory(for target: WorkspaceBindingTarget) -> (url: URL, isSecurityScoped: Bool) {
        switch target {
        case .activeConversation:
            return resolveWorkspaceDirectory(for: activeConversation.boundFolderId)
        case let .explicit(folderId):
            return resolveWorkspaceDirectory(for: folderId)
        }
    }

    func withBoundWorkspaceRoot<T>(target: WorkspaceBindingTarget = .activeConversation, _ body: (URL) throws -> T) rethrows -> T {
        let (url, isScoped) = resolveWorkspaceDirectory(for: target)
        let started = isScoped ? url.startAccessingSecurityScopedResource() : false
        defer { if started { url.stopAccessingSecurityScopedResource() } }
        return try body(url)
    }

    func withBoundWorkspaceRootAsync<T>(target: WorkspaceBindingTarget = .activeConversation, _ body: (URL) async throws -> T) async rethrows -> T {
        let (url, isScoped) = resolveWorkspaceDirectory(for: target)
        let started = isScoped ? url.startAccessingSecurityScopedResource() : false
        defer { if started { url.stopAccessingSecurityScopedResource() } }
        return try await body(url)
    }

    func workspaceDirectoryURL() -> URL {
        resolveWorkspaceDirectory(for: activeConversation.boundFolderId).url
    }

    func localModelsDirectoryURL() -> URL {
        let base = storageRootURL ?? FileManager.default.urls(for: .documentDirectory, in: .userDomainMask).first!
        return excludedDirectory(base.appendingPathComponent("DSHLocalModels", isDirectory: true))
    }

    func privateDirectory(migrating old: URL) -> URL {
        let files = FileManager.default
        let base = storageRootURL ?? files.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
        let parent = base.appendingPathComponent("DSHarnessGo", isDirectory: true)
        let target = parent.appendingPathComponent(old.lastPathComponent, isDirectory: true)
        if files.fileExists(atPath: old.path), !files.fileExists(atPath: target.path) {
            do {
                try files.createDirectory(at: parent, withIntermediateDirectories: true)
                try files.moveItem(at: old, to: target)
            } catch {
                showToast(error.localizedDescription)
                return excludedDirectory(old)
            }
        }
        return excludedDirectory(target)
    }

    private func excludedDirectory(_ directory: URL) -> URL {
        var url = directory
        do {
            try FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
            var values = URLResourceValues()
            values.isExcludedFromBackup = true
            try url.setResourceValues(values)
        } catch {
            showToast(error.localizedDescription)
        }
        return url
    }

    func listWorkspaceEntries(subpath: String = "", folderId: String? = nil) -> [WorkspaceFileEntry] {
        let target: WorkspaceBindingTarget = folderId.map { .explicit($0) } ?? .activeConversation
        return withBoundWorkspaceRoot(target: target) { root in
            Self.scanWorkspaceDirectory(root: root, subpath: subpath)
        }
    }

    /// Scans and sorts workspace entries off `@MainActor` so large/iCloud directories never stall the UI thread.
    func listWorkspaceEntriesAsync(subpath: String = "", folderId: String? = nil) async -> [WorkspaceFileEntry] {
        let target: WorkspaceBindingTarget = folderId.map { .explicit($0) } ?? .activeConversation
        let (root, isScoped) = resolveWorkspaceDirectory(for: target)
        return await Task.detached(priority: .userInitiated) {
            let started = isScoped ? root.startAccessingSecurityScopedResource() : false
            defer { if started { root.stopAccessingSecurityScopedResource() } }
            return Self.scanWorkspaceDirectory(root: root, subpath: subpath)
        }.value
    }

    private nonisolated static func scanWorkspaceDirectory(root: URL, subpath: String) -> [WorkspaceFileEntry] {
        let engine = LocalSandboxToolEngine(workspaceRoot: root)
        guard let dir = try? engine.resolveSafePath(subpath),
              let urls = try? FileManager.default.contentsOfDirectory(
                  at: dir,
                  includingPropertiesForKeys: [.isDirectoryKey, .fileSizeKey, .contentModificationDateKey],
                  options: [.skipsHiddenFiles]
              ) else { return [] }
        let items: [WorkspaceFileEntry] = urls.map { url in
            let rv = try? url.resourceValues(forKeys: [.isDirectoryKey, .fileSizeKey, .contentModificationDateKey])
            let rel = subpath.isEmpty ? url.lastPathComponent : "\(subpath)/\(url.lastPathComponent)"
            return WorkspaceFileEntry(
                name: url.lastPathComponent,
                relativePath: rel,
                isDirectory: rv?.isDirectory == true,
                sizeBytes: Int64(rv?.fileSize ?? 0),
                modifiedAt: rv?.contentModificationDate,
                url: url
            )
        }
        return items.sorted { a, b in
            if a.isDirectory != b.isDirectory { return a.isDirectory }
            return a.name.localizedCaseInsensitiveCompare(b.name) == .orderedAscending
        }
    }

    /// Prepares any local sandbox OR security-scoped external file for preview in `DeliveredFileViewer`
    /// using streaming `FileManager.copyItem` (instead of loading whole files into RAM).
    func prepareLocalFileForPreview(relativePath: String, name: String, sizeBytes: Int64, folderId: String? = nil) -> DeliveredFile? {
        let target: WorkspaceBindingTarget = folderId.map { .explicit($0) } ?? .activeConversation
        let effectiveId: String? = {
            switch target {
            case .activeConversation: return activeConversation.boundFolderId
            case let .explicit(id): return id
            }
        }()
        let (root, isScoped) = resolveWorkspaceDirectory(for: target)
        let started = isScoped ? root.startAccessingSecurityScopedResource() : false
        defer { if started { root.stopAccessingSecurityScopedResource() } }
        return Self.buildPreviewDeliveredFile(
            root: root,
            isScoped: isScoped,
            effectiveId: effectiveId,
            relativePath: relativePath,
            name: name,
            sizeBytes: sizeBytes
        )
    }

    /// Async off-main-thread preview preparation so external iCloud/large files never freeze the UI.
    func prepareLocalFileForPreviewAsync(relativePath: String, name: String, sizeBytes: Int64, folderId: String? = nil) async -> DeliveredFile? {
        let target: WorkspaceBindingTarget = folderId.map { .explicit($0) } ?? .activeConversation
        let effectiveId: String? = {
            switch target {
            case .activeConversation: return activeConversation.boundFolderId
            case let .explicit(id): return id
            }
        }()
        let (root, isScoped) = resolveWorkspaceDirectory(for: target)
        return await Task.detached(priority: .userInitiated) {
            let started = isScoped ? root.startAccessingSecurityScopedResource() : false
            defer { if started { root.stopAccessingSecurityScopedResource() } }
            return Self.buildPreviewDeliveredFile(
                root: root,
                isScoped: isScoped,
                effectiveId: effectiveId,
                relativePath: relativePath,
                name: name,
                sizeBytes: sizeBytes
            )
        }.value
    }

    private nonisolated static func buildPreviewDeliveredFile(
        root: URL,
        isScoped: Bool,
        effectiveId: String?,
        relativePath: String,
        name: String,
        sizeBytes: Int64
    ) -> DeliveredFile? {
        let engine = LocalSandboxToolEngine(workspaceRoot: root)
        guard let fileURL = try? engine.resolveSafePath(relativePath) else { return nil }
        let kind = DeliveredFileKind.infer(from: name)
        if isScoped {
            let previewDir = FileManager.default.temporaryDirectory
                .appendingPathComponent("dsh-local-preview/\(UUID().uuidString)", isDirectory: true)
            try? FileManager.default.createDirectory(at: previewDir, withIntermediateDirectories: true)
            let safeName = name.replacingOccurrences(of: "/", with: "_").replacingOccurrences(of: ":", with: "_")
            let dst = previewDir.appendingPathComponent(safeName.isEmpty ? "file" : safeName)
            do {
                try FileManager.default.copyItem(at: fileURL, to: dst)
            } catch {
                return nil
            }
            let actualSize = (try? FileManager.default.attributesOfItem(atPath: dst.path)[.size] as? NSNumber)?.int64Value ?? sizeBytes
            let isText: Bool = switch kind {
            case .html, .svg, .code, .markdown, .csv, .text: true
            default: false
            }
            // Only inline UTF-8 content for reasonably sized text files (<= 2 MB) to avoid RAM spikes.
            let inlineText: String? = (isText && actualSize <= 2 * 1024 * 1024)
                ? (try? String(contentsOf: dst, encoding: .utf8))
                : nil
            return DeliveredFile(
                id: "local-\(effectiveId ?? "root")-\(relativePath)-\(UUID().uuidString)",
                name: name,
                relativePath: relativePath,
                sizeBytes: actualSize,
                kind: kind,
                localURLString: dst.absoluteString,
                inlineContent: inlineText
            )
        }
        return DeliveredFile(
            id: relativePath,
            name: name,
            relativePath: relativePath,
            sizeBytes: sizeBytes,
            kind: kind,
            localURLString: fileURL.absoluteString
        )
    }

    /// Resolves the physical URL + security-scope context for async ImageIO thumbnail decoding (zero main-thread I/O).
    func resolveLocalThumbnailContext(relativePath: String, folderId: String? = nil) -> (fileURL: URL, scopeRoot: URL, isScoped: Bool)? {
        let target: WorkspaceBindingTarget = folderId.map { .explicit($0) } ?? .activeConversation
        let (root, isScoped) = resolveWorkspaceDirectory(for: target)
        let engine = LocalSandboxToolEngine(workspaceRoot: root)
        guard let fileURL = try? engine.resolveSafePath(relativePath) else { return nil }
        return (fileURL, root, isScoped)
    }

    func runLocalWorkspaceFileOp(subpath: String, folderId: String? = nil, command: String) async {
        let target: WorkspaceBindingTarget = folderId.map { .explicit($0) } ?? .activeConversation
        await withBoundWorkspaceRootAsync(target: target) { root in
            let engine = LocalSandboxToolEngine(workspaceRoot: root)
            _ = await engine.runTerminalCommand(command, currentSubpath: subpath, permission: .auto)
        }
    }

    func writeLocalWorkspaceFile(relativePath: String, content: String, folderId: String? = nil) async {
        let target: WorkspaceBindingTarget = folderId.map { .explicit($0) } ?? .activeConversation
        await withBoundWorkspaceRootAsync(target: target) { root in
            let engine = LocalSandboxToolEngine(workspaceRoot: root)
            let json = try? JSONSerialization.data(withJSONObject: ["path": relativePath, "content": content])
            let str = json.flatMap { String(data: $0, encoding: .utf8) } ?? "{}"
            _ = await engine.executeTool(name: "write_file", argumentsJSON: str, permission: .auto)
        }
    }

    func deleteLocalWorkspaceEntry(relativePath: String, folderId: String? = nil) {
        let target: WorkspaceBindingTarget = folderId.map { .explicit($0) } ?? .activeConversation
        withBoundWorkspaceRoot(target: target) { root in
            let engine = LocalSandboxToolEngine(workspaceRoot: root)
            if let url = try? engine.resolveSafePath(relativePath) {
                try? FileManager.default.removeItem(at: url)
            }
        }
    }

    func readLocalThumbnailData(relativePath: String, folderId: String? = nil) -> Data? {
        let target: WorkspaceBindingTarget = folderId.map { .explicit($0) } ?? .activeConversation
        return withBoundWorkspaceRoot(target: target) { root in
            let engine = LocalSandboxToolEngine(workspaceRoot: root)
            guard let url = try? engine.resolveSafePath(relativePath) else { return nil }
            return try? Data(contentsOf: url)
        }
    }

    func addTerminalTab() {
        let tab = TerminalTabState(title: "终端 \(terminalTabs.count + 1)", lines: [
            TerminalLine(text: "已创建新沙箱终端会话，输入 help 查看命令。")
        ])
        terminalTabs.append(tab)
        activeTerminalTabId = tab.id
    }

    func closeTerminalTab(_ id: String) {
        guard terminalTabs.count > 1 else { return }
        terminalTabs.removeAll { $0.id == id }
        if activeTerminalTabId == id {
            activeTerminalTabId = terminalTabs[0].id
        }
    }

    func runTerminalCommand(_ command: String) async {
        let trimmed = command.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return }
        guard let idx = terminalTabs.firstIndex(where: { $0.id == activeTerminalTabId }) else { return }
        terminalTabs[idx].commandHistory.append(trimmed)
        if trimmed.lowercased() == "clear" {
            terminalTabs[idx].lines = []
            return
        }
        let promptPrefix = terminalTabs[idx].currentSubpath.isEmpty ? "$" : "/\(terminalTabs[idx].currentSubpath) $"
        terminalTabs[idx].lines.append(TerminalLine(text: "\(promptPrefix) \(trimmed)", isCommand: true))
        if trimmed.hasPrefix("/"), let remoteId = activeConversation.remoteSessionId ?? remoteSessions.first?.id, desktopCredential != nil {
            do {
                let res = try await desktopClient.executeSessionCommand(sessionId: remoteId, line: trimmed)
                terminalTabs[idx].lines.append(TerminalLine(text: res))
                return
            } catch {
                terminalTabs[idx].lines.append(TerminalLine(text: error.localizedDescription, isError: true))
                return
            }
        }
        if LocalSandboxToolEngine.terminalCommandRequiresApproval(trimmed, permission: permissionMode) {
            let cmd = trimmed.split(whereSeparator: { $0.isWhitespace }).first.map(String.init) ?? trimmed
            let isDelete = cmd.lowercased() == "rm"
            let wsName = activeBoundWorkspace?.name ?? t("默认沙箱工作区")
            let req = LocalToolApprovalRequest(
                toolName: cmd,
                title: isDelete ? t("请求删除本地文件") : t("请求修改本地文件"),
                summary: "终端命令请求变更工作区文件，是否允许执行？",
                detail: trimmed,
                targetPath: nil,
                workspaceName: wsName,
                kind: isDelete ? .deleteFile : .modifyFile,
                isHighRisk: isDelete
            )
            let approved = await presentLocalApprovalRequest(req, for: activeConversation.id)
            guard approved else {
                terminalTabs[idx].lines.append(TerminalLine(text: "已拒绝执行命令：\(trimmed)", isError: true))
                return
            }
        }
        let result = await withBoundWorkspaceRootAsync { root in
            let engine = LocalSandboxToolEngine(workspaceRoot: root)
            return await engine.runTerminalCommand(trimmed, currentSubpath: terminalTabs[idx].currentSubpath, permission: permissionMode)
        }
        terminalTabs[idx].currentSubpath = result.newSubpath
        if !result.output.isEmpty {
            terminalTabs[idx].lines.append(TerminalLine(text: result.output, isError: result.isError))
        }
    }

}
