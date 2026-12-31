import DSHarnessCore
import EventKit
import Foundation
import SwiftUI
import UserNotifications
#if canImport(UIKit)
import UIKit
#endif

extension AppStore {
    // MARK: - Conversation, Attachments & Message Actions

    func createNewConversation(folderId: String? = nil, taskMode: ChatTaskMode = .chat) {
        cleanupTemporaryConversationIfNeeded()
        let conv = ChatConversation(title: "新会话", folderId: folderId, taskMode: taskMode)
        conversations.insert(conv, at: 0)
        activeConversationId = conv.id
        clearComposerState(for: conv.id)
        persistConversation(conv.id)
    }

    func toggleTemporaryChat() {
        if isTemporaryChat {
            cleanupTemporaryConversationIfNeeded()
            if conversations.isEmpty {
                createNewConversation()
            } else {
                activeConversationId = conversations.first(where: { !$0.isArchived })?.id ?? conversations.first?.id
            }
            showToast(t("已退出临时对话"))
        } else {
            cleanupTemporaryConversationIfNeeded()
            let temp = ChatConversation(title: t("临时对话"), taskMode: .chat)
            temporaryConversationId = temp.id
            conversations.insert(temp, at: 0)
            activeConversationId = temp.id
            clearComposerState(for: temp.id)
            showToast(t("已进入临时对话，不保存记录"))
        }
    }

    private func cleanupConversationRuntimeState(_ id: String) {
        activeStreamTokensByConv.removeValue(forKey: id)
        activeStreamTasksByConv[id]?.cancel()
        activeStreamTasksByConv.removeValue(forKey: id)
        streamStartDatesByConv.removeValue(forKey: id)
        streamingConversationIds.remove(id)
        timelinesByConv.removeValue(forKey: id)
        pendingLocalApprovalsByConv.removeValue(forKey: id)
        if let cont = localApprovalContinuationsByConv.removeValue(forKey: id) {
            cont.resume(returning: false)
        }
        clearComposerState(for: id)
        messageQueuesByConv.removeValue(forKey: id)
        conversationStepHistory.removeValue(forKey: id)
    }

    private func cleanupTemporaryConversationIfNeeded() {
        guard let tempId = temporaryConversationId else { return }
        conversations.removeAll { $0.id == tempId }
        cleanupConversationRuntimeState(tempId)
        temporaryConversationId = nil
    }

    func selectConversation(_ id: String) {
        if id != temporaryConversationId {
            cleanupTemporaryConversationIfNeeded()
        }
        hydrateConversationIfNeeded(id)
        activeConversationId = id
        if let conv = conversations.first(where: { $0.id == id }), conv.isRemote, let sid = conv.remoteSessionId {
            Task { await syncRemoteConversation(localConvId: id, sessionId: sid) }
        }
    }

    func deleteConversation(_ id: String) {
        conversations.removeAll { $0.id == id }
        cleanupConversationRuntimeState(id)
        if conversations.isEmpty {
            createNewConversation()
        } else if activeConversationId == id {
            activeConversationId = conversations.first(where: { !$0.isArchived })?.id ?? conversations.first?.id
        }
        persistDeletedConversation(id)
    }

    func renameConversation(_ id: String, title: String) {
        guard let idx = conversations.firstIndex(where: { $0.id == id }) else { return }
        let trimmed = title.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return }
        conversations[idx].title = trimmed
        conversations[idx].updatedAt = Date()
        persistConversationMetadata(id)
    }

    func togglePinConversation(_ id: String) {
        guard let idx = conversations.firstIndex(where: { $0.id == id }) else { return }
        conversations[idx].isPinned.toggle()
        conversations[idx].updatedAt = Date()
        persistConversationMetadata(id)
    }

    func toggleArchiveConversation(_ id: String) {
        guard let idx = conversations.firstIndex(where: { $0.id == id }) else { return }
        conversations[idx].isArchived.toggle()
        conversations[idx].updatedAt = Date()
        if conversations[idx].isArchived && activeConversationId == id {
            activeConversationId = conversations.first(where: { !$0.isArchived })?.id
            if activeConversationId == nil { createNewConversation() }
        }
        persistConversationMetadata(id)
    }

    func branchConversation(_ id: String) {
        _ = hydrateConversationIfNeeded(id)
        guard let src = conversations.first(where: { $0.id == id }) else { return }
        let copy = ChatConversation(
            title: "\(src.title) · 分支",
            folderId: src.folderId,
            boundFolderId: src.boundFolderId,
            taskMode: src.taskMode,
            messages: src.messages
        )
        conversations.insert(copy, at: 0)
        activeConversationId = copy.id
        persistConversation(copy.id)
        showToast("已创建会话分支")
    }

    func moveConversation(_ id: String, toFolder folderId: String?) {
        guard let idx = conversations.firstIndex(where: { $0.id == id }) else { return }
        conversations[idx].folderId = folderId
        if let folderId {
            conversations[idx].boundFolderId = folderId
        }
        conversations[idx].updatedAt = Date()
        persistConversationMetadata(id)
    }

    func bindActiveConversationToDefaultSandbox() {
        let convId = activeConversation.id
        guard let idx = conversations.firstIndex(where: { $0.id == convId }) else { return }
        conversations[idx].boundFolderId = ChatConversation.defaultSandboxBindingId
        conversations[idx].updatedAt = Date()
        persistConversationMetadata(convId)
        showToast("\(t("已绑定工作区"))：\(t("默认沙箱工作区"))")
    }

    func bindActiveConversationToFolder(_ folderId: String) {
        guard let folder = folders.first(where: { $0.id == folderId }) else { return }
        let convId = activeConversation.id
        guard let idx = conversations.firstIndex(where: { $0.id == convId }) else { return }
        conversations[idx].boundFolderId = folder.id
        if conversations[idx].folderId == nil {
            conversations[idx].folderId = folder.id
        }
        persistConversation(convId)
        showToast("\(t("已绑定文件夹"))：\(folder.name)")
    }

    @discardableResult
    func createFolder(name: String, bindToActive: Bool = false) -> WorkspaceFolder? {
        let trimmed = name.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return nil }
        let folder = WorkspaceFolder(name: trimmed, sourceKind: .sandbox)
        folders.append(folder)
        let dir = sandboxDirectoryURL(for: folder)
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        persistFolders()
        if bindToActive {
            bindActiveConversationToFolder(folder.id)
        }
        return folder
    }

    /// Authorizes a real user-picked directory from iOS Files ("On My iPhone" / "iCloud Drive") via Security-Scoped Bookmark.
    @discardableResult
    func bindExternalFolder(url: URL, bindToActive: Bool = true) throws -> WorkspaceFolder {
        let didStart = url.startAccessingSecurityScopedResource()
        defer { if didStart { url.stopAccessingSecurityScopedResource() } }

        let bookmark = try url.bookmarkData(options: [], includingResourceValuesForKeys: nil, relativeTo: nil)
        let rawName = url.lastPathComponent.trimmingCharacters(in: .whitespacesAndNewlines)
        let name = rawName.isEmpty ? t("外部文件夹") : rawName
        let displayPath = Self.formatExternalDisplayPath(for: url)
        let stdPath = url.standardizedFileURL.path

        if let existingIdx = folders.firstIndex(where: { f in
            guard f.isExternal, let data = f.bookmarkData else { return false }
            var stale = false
            if let existingURL = try? URL(resolvingBookmarkData: data, options: [], relativeTo: nil, bookmarkDataIsStale: &stale) {
                return existingURL.standardizedFileURL.path == stdPath
            }
            return f.name == name && f.displayPath == displayPath
        }) {
            folders[existingIdx].name = name
            folders[existingIdx].bookmarkData = bookmark
            folders[existingIdx].displayPath = displayPath
            persistFolders()
            let updated = folders[existingIdx]
            if bindToActive { bindActiveConversationToFolder(updated.id) }
            return updated
        }

        let folder = WorkspaceFolder(
            name: name,
            sourceKind: .externalBookmark,
            bookmarkData: bookmark,
            displayPath: displayPath
        )
        folders.insert(folder, at: 0)
        persistFolders()
        if bindToActive {
            bindActiveConversationToFolder(folder.id)
        }
        return folder
    }

    private static func formatExternalDisplayPath(for url: URL) -> String {
        let path = url.path
        if let range = path.range(of: "com~apple~CloudDocs/") {
            let tail = String(path[range.upperBound...])
            return "iCloud Drive/\(tail)"
        }
        if let range = path.range(of: "/File Provider Storage/") {
            let tail = String(path[range.upperBound...])
            return tail
        }
        let comps = url.pathComponents.filter { $0 != "/" }
        if comps.count >= 2 {
            return comps.suffix(2).joined(separator: "/")
        }
        return url.lastPathComponent
    }

    func renameFolder(_ id: String, name: String) {
        guard let idx = folders.firstIndex(where: { $0.id == id }) else { return }
        let trimmed = name.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return }
        folders[idx].name = trimmed
        persistFolders()
    }

    func togglePinFolder(_ id: String) {
        guard let idx = folders.firstIndex(where: { $0.id == id }) else { return }
        folders[idx].isPinned.toggle()
        persistFolders()
    }

    func deleteFolder(_ id: String) {
        folders.removeAll { $0.id == id }
        var mutatedIds: [String] = []
        for i in conversations.indices {
            var changed = false
            if conversations[i].folderId == id {
                conversations[i].folderId = nil
                changed = true
            }
            if conversations[i].boundFolderId == id {
                conversations[i].boundFolderId = nil
                changed = true
            }
            if changed {
                mutatedIds.append(conversations[i].id)
            }
        }
        persistFolders()
        if !mutatedIds.isEmpty {
            persistConversations(ids: mutatedIds)
        }
    }

    private func attachmentsDirectoryURL() -> URL {
        defaultSandboxDirectoryURL().appendingPathComponent(".attachments", isDirectory: true)
    }

    private static func sanitizedAttachmentFileName(_ raw: String, fallback: String = "attachment") -> String {
        let cleaned = raw.trimmingCharacters(in: .whitespacesAndNewlines)
            .replacingOccurrences(of: "/", with: "_")
            .replacingOccurrences(of: ":", with: "_")
            .replacingOccurrences(of: "\0", with: "_")
        return cleaned.isEmpty ? fallback : cleaned
    }

    private static func inferredAttachmentMimeType(for filename: String) -> String {
        let ext = (filename as NSString).pathExtension.lowercased()
        switch ext {
        case "png": return "image/png"
        case "jpg", "jpeg": return "image/jpeg"
        case "webp": return "image/webp"
        case "gif": return "image/gif"
        case "heic": return "image/heic"
        case "pdf": return "application/pdf"
        case "json": return "application/json"
        case "csv": return "text/csv"
        case "md", "markdown": return "text/markdown"
        case "html", "htm": return "text/html"
        case "xml": return "application/xml"
        default: return "text/plain"
        }
    }

    func attachImageData(_ data: Data, filename: String = "photo.jpg", conversationId: String? = nil) {
        let convId = conversationId ?? activeConversation.id
        var existing = composerStatesByConv[convId]?.attachments ?? []
        guard existing.count < 4 else {
            showToast("单次最多附加 4 个图片或文件")
            return
        }
        let safeName = Self.sanitizedAttachmentFileName(filename, fallback: "photo.jpg")
        let dir = attachmentsDirectoryURL()
        let dest = dir.appendingPathComponent("\(UUID().uuidString)-\(safeName)")
        do {
            try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
            try data.write(to: dest, options: .atomic)
            let mime = Self.inferredAttachmentMimeType(for: safeName)
            existing.append(
                ChatAttachment(
                    name: safeName,
                    mimeType: mime,
                    isImage: true,
                    localPath: SandboxPathResolver.makeRelativeIfInSandbox(dest.path),
                    sizeBytes: Int64(data.count)
                )
            )
            setPendingAttachments(existing, for: convId)
        } catch {
            showToast("保存图片附件失败：\(error.localizedDescription)")
        }
    }

    /// Synchronously copies a document URL into an immutable per-attachment unique path inside `.attachments/`.
    /// Never overwrites earlier same-named attachments and reports write/copy errors instead of failing silently.
    func attachDocumentURL(_ url: URL, conversationId: String? = nil) {
        let convId = conversationId ?? activeConversation.id
        var existing = composerStatesByConv[convId]?.attachments ?? []
        guard existing.count < 4 else {
            showToast("单次最多附加 4 个图片或文件")
            return
        }
        let safeName = Self.sanitizedAttachmentFileName(url.lastPathComponent, fallback: "document")
        let dir = attachmentsDirectoryURL()
        let dest = dir.appendingPathComponent("\(UUID().uuidString)-\(safeName)")
        do {
            try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
            try FileManager.default.copyItem(at: url, to: dest)
            let sizeBytes = Int64((try? FileManager.default.attributesOfItem(atPath: dest.path)[.size] as? NSNumber)?.int64Value ?? 0)
            let isImg = DeliveredFileKind.infer(from: safeName) == .image
            existing.append(
                ChatAttachment(
                    name: safeName,
                    mimeType: Self.inferredAttachmentMimeType(for: safeName),
                    isImage: isImg,
                    localPath: SandboxPathResolver.makeRelativeIfInSandbox(dest.path),
                    sizeBytes: sizeBytes
                )
            )
            setPendingAttachments(existing, for: convId)
            showToast("已附加文件：\(safeName)")
        } catch {
            try? FileManager.default.removeItem(at: dest)
            showToast("附加文件失败：\(error.localizedDescription)")
        }
    }

    /// Non-blocking off-main-thread document attachment for SwiftUI `.fileImporter` (handles security-scoped URLs cleanly).
    func attachDocumentURLAsync(_ url: URL, conversationId: String? = nil) async {
        let convId = conversationId ?? activeConversation.id
        guard (composerStatesByConv[convId]?.attachments.count ?? 0) < 4 else {
            showToast("单次最多附加 4 个图片或文件")
            return
        }
        let safeName = Self.sanitizedAttachmentFileName(url.lastPathComponent, fallback: "document")
        let dir = attachmentsDirectoryURL()
        let dest = dir.appendingPathComponent("\(UUID().uuidString)-\(safeName)")

        do {
            let sizeBytes: Int64 = try await Task.detached(priority: .userInitiated) {
                let accessed = url.startAccessingSecurityScopedResource()
                defer { if accessed { url.stopAccessingSecurityScopedResource() } }
                try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
                try FileManager.default.copyItem(at: url, to: dest)
                let attrs = try FileManager.default.attributesOfItem(atPath: dest.path)
                return (attrs[.size] as? NSNumber)?.int64Value ?? 0
            }.value

            var existing = composerStatesByConv[convId]?.attachments ?? []
            guard existing.count < 4 else {
                try? FileManager.default.removeItem(at: dest)
                showToast("单次最多附加 4 个图片或文件")
                return
            }
            let isImg = DeliveredFileKind.infer(from: safeName) == .image
            existing.append(
                ChatAttachment(
                    name: safeName,
                    mimeType: Self.inferredAttachmentMimeType(for: safeName),
                    isImage: isImg,
                    localPath: SandboxPathResolver.makeRelativeIfInSandbox(dest.path),
                    sizeBytes: sizeBytes
                )
            )
            setPendingAttachments(existing, for: convId)
            showToast("已附加文件：\(safeName)")
        } catch {
            try? FileManager.default.removeItem(at: dest)
            showToast("附加文件失败：\(error.localizedDescription)")
        }
    }

    /// Imports a file directly into a workspace subdirectory WITHOUT polluting active chat attachments.
    /// Uses `SafeFileImporter` so importing a file onto itself is a safe no-op, existing directories
    /// can never be deleted/replaced by a file, and same-name files are saved as non-destructive copies.
    @discardableResult
    func importFileToWorkspace(
        _ url: URL,
        subpath: String,
        folderId: String? = nil,
        policy: SafeFileImportPolicy = .saveAsUniqueCopy
    ) -> SafeFileImportResult? {
        let target: WorkspaceBindingTarget = folderId.map { .explicit($0) } ?? .activeConversation
        do {
            let result: SafeFileImportResult = try withBoundWorkspaceRoot(target: target) { root in
                let engine = LocalSandboxToolEngine(workspaceRoot: root)
                let dir = try engine.resolveSafePath(subpath)
                return try SafeFileImporter.importFile(from: url, into: dir, policy: policy)
            }
            if result.wasSameFile {
                showToast("文件已在当前目录中：\(result.finalFileName)")
            } else if result.renamedFromCollision {
                showToast("检测到同名文件，已另存为：\(result.finalFileName)")
            } else {
                showToast("已导入至工作区：\(result.finalFileName)")
            }
            return result
        } catch {
            showToast("导入失败：\(error.localizedDescription)")
            return nil
        }
    }

    /// Async streaming import off `@MainActor` (avoids loading large/iCloud files into memory or blocking UI).
    @discardableResult
    func importFileToWorkspaceAsync(
        _ url: URL,
        subpath: String,
        folderId: String? = nil,
        policy: SafeFileImportPolicy = .saveAsUniqueCopy
    ) async -> SafeFileImportResult? {
        let target: WorkspaceBindingTarget = folderId.map { .explicit($0) } ?? .activeConversation
        let (root, isRootScoped) = resolveWorkspaceDirectory(for: target)
        do {
            let result: SafeFileImportResult = try await Task.detached(priority: .userInitiated) {
                let srcScoped = url.startAccessingSecurityScopedResource()
                defer { if srcScoped { url.stopAccessingSecurityScopedResource() } }
                let dstScoped = isRootScoped ? root.startAccessingSecurityScopedResource() : false
                defer { if dstScoped { root.stopAccessingSecurityScopedResource() } }

                let engine = LocalSandboxToolEngine(workspaceRoot: root)
                let dir = try engine.resolveSafePath(subpath)
                return try SafeFileImporter.importFile(from: url, into: dir, policy: policy)
            }.value
            if result.wasSameFile {
                showToast("文件已在当前目录中：\(result.finalFileName)")
            } else if result.renamedFromCollision {
                showToast("检测到同名文件，已另存为：\(result.finalFileName)")
            } else {
                showToast("已导入至工作区：\(result.finalFileName)")
            }
            return result
        } catch is CancellationError {
            return nil
        } catch {
            showToast("导入失败：\(error.localizedDescription)")
            return nil
        }
    }

    func removePendingAttachment(_ id: String) {
        pendingAttachments.removeAll { $0.id == id }
    }

    func setMessageFeedback(messageId: String, feedback: Int) {
        let convId = activeConversation.id
        guard let cIdx = conversations.firstIndex(where: { $0.id == convId }),
              let mIdx = conversations[cIdx].messages.firstIndex(where: { $0.id == messageId }) else { return }
        conversations[cIdx].messages[mIdx].feedback = conversations[cIdx].messages[mIdx].feedback == feedback ? 0 : feedback
        persistConversation(convId)
    }

    func regenerateLastResponse() {
        if isDesktopMode {
            guard !isCurrentlyStreaming,
                  let sid = activeRemoteSessionId,
                  let lastUser = (remoteMessagesBySessionId[sid] ?? []).last(where: { $0.role == .user }) else { return }
            editAndResend(messageId: lastUser.id, newText: lastUser.content, newAttachments: lastUser.attachments, newFormulas: lastUser.attachedFormulas)
            return
        }
        let convId = activeConversation.id
        guard !isConversationStreaming(convId),
              let cIdx = conversations.firstIndex(where: { $0.id == convId }),
              let lastUserIdx = conversations[cIdx].messages.lastIndex(where: { $0.role == .user }) else { return }
        let prompt = conversations[cIdx].messages[lastUserIdx].content
        let lastUser = conversations[cIdx].messages[lastUserIdx]
        conversations[cIdx].messages.removeSubrange(lastUserIdx...)
        sendMessage(prompt, conversationId: convId, attachmentsOverride: lastUser.attachments, formulasOverride: lastUser.attachedFormulas)
    }

    /// Shared pre-send validator for desktop outbound messages (used by both normal send and edit-resend).
    func validateDesktopOutboundAttachments(_ attachments: [ChatAttachment]) -> String? {
        if attachments.contains(where: { $0.isImage }) {
            return t("电脑端暂不支持直接发送图片附件，请先移除图片或切回手机端发送")
        }
        if let tooLarge = attachments.first(where: { $0.sizeBytes > 65_536 }) {
            return "电脑端暂不支持发送超过 64 KB 的附件：\(tooLarge.name)"
        }
        return nil
    }

    private func buildDesktopWireText(
        text: String,
        attachments: [ChatAttachment],
        formulas: [AttachedFormula] = []
    ) async throws -> String {
        var sections: [String] = []
        if !formulas.isEmpty {
            sections.append(formulas.map { "$$\n\($0.latex)\n$$" }.joined(separator: "\n\n"))
        }
        if !text.isEmpty {
            sections.append(text)
        } else if !attachments.isEmpty && formulas.isEmpty {
            sections.append("请查看以下附件内容：")
        }
        guard !attachments.isEmpty else { return sections.joined(separator: "\n\n") }
        let inlineBlocks: [String] = try await Task.detached(priority: .userInitiated) {
            var blocks: [String] = []
            for att in attachments {
                let path = att.resolvedLocalPath
                let data = try Data(contentsOf: URL(fileURLWithPath: path))
                guard let utf8 = String(data: data, encoding: .utf8) else {
                    throw NSError(
                        domain: "DSHDesktopAttachment",
                        code: 415,
                        userInfo: [NSLocalizedDescriptionKey: "电脑端暂不支持二进制附件「\(att.name)」，仅支持纯文本/代码文件"]
                    )
                }
                blocks.append("### 附件：\(att.name)\n```\n\(utf8)\n```")
            }
            return blocks
        }.value
        return (sections + inlineBlocks).joined(separator: "\n\n")
    }

    @discardableResult
    func editAndResend(
        messageId: String,
        newText: String,
        newAttachments: [ChatAttachment]? = nil,
        newFormulas: [AttachedFormula]? = nil
    ) -> Bool {
        if isDesktopMode {
            guard !isCurrentlyStreaming, let remoteId = activeRemoteSessionId else { return false }
            let capturedConvId = activeConversation.id
            let trimmed = newText.trimmingCharacters(in: .whitespacesAndNewlines)
            let effectiveAttachments = newAttachments ?? (composerStatesByConv[capturedConvId]?.attachments ?? [])
            let effectiveFormulas = newFormulas ?? (composerStatesByConv[capturedConvId]?.attachedFormulas ?? [])
            guard !trimmed.isEmpty || !effectiveAttachments.isEmpty || !effectiveFormulas.isEmpty else { return false }
            if let validationError = validateDesktopOutboundAttachments(effectiveAttachments) {
                showToast(validationError)
                return false
            }
            clearComposerState(for: capturedConvId)
            let requestId = "edit-\(UUID().uuidString)"
            let wasAlreadyRunning = remoteSessions.first(where: { $0.id == remoteId })?.running == true
            activeDesktopSendRequestIdsBySessionId[remoteId, default: []].insert(requestId)

            Task {
                await pendingRemoteModelTask?.value
                let desiredModel = preferredRemoteModelBySessionId[remoteId] ?? effectiveRemoteModels?.current
                let currentMsgs = remoteMessagesBySessionId[remoteId] ?? []
                let targetIdx = currentMsgs.firstIndex(where: { $0.id == messageId })
                let lastUserIdx = currentMsgs.lastIndex(where: { $0.role == .user })
                let trailingAfterTarget: ArraySlice<ChatMessage> = targetIdx.map { currentMsgs.dropFirst($0 + 1) } ?? []
                let hasCompletedAssistantReplyAfterTarget = trailingAfterTarget.contains { msg in
                    msg.role == .assistant
                        && !msg.isInterrupted
                        && (!msg.content.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || !msg.deliveredFiles.isEmpty)
                }
                let isLatestWithoutCompletedReply = (targetIdx != nil && targetIdx == lastUserIdx && !hasCompletedAssistantReplyAfterTarget)

                do {
                    let wireText = try await buildDesktopWireText(text: trimmed, attachments: effectiveAttachments, formulas: effectiveFormulas)

                    if isLatestWithoutCompletedReply {
                        if let model = desiredModel, !model.provider.isEmpty, !model.model.isEmpty {
                            _ = try? await applyRemoteModelToServer(sessionId: remoteId, selection: model)
                        }
                        if let idx = remoteSessions.firstIndex(where: { $0.id == remoteId }) {
                            remoteSessions[idx].running = true
                        }
                        try await desktopClient.sendMessage(sessionId: remoteId, text: wireText, steer: false)
                        activeDesktopSendRequestIdsBySessionId[remoteId]?.remove(requestId)
                        await loadRemoteSessionHistory(sessionId: remoteId, silent: true)
                        return
                    }

                    if let seqStr = messageId.split(separator: "-").last, let seq = Int(seqStr) {
                        let targetSessionId: String
                        if seq > 1 {
                            targetSessionId = try await desktopClient.forkSession(sessionId: remoteId, atSeq: seq - 1)
                        } else if let wsId = remoteSessions.first(where: { $0.id == remoteId })?.workspaceId
                                    ?? selectedRemoteWorkspaceId
                                    ?? remoteWorkspaces.first?.id {
                            targetSessionId = try await desktopClient.createSession(workspaceId: wsId)
                        } else {
                            targetSessionId = try await desktopClient.forkSession(sessionId: remoteId, atSeq: nil)
                        }
                        if let model = desiredModel, !model.provider.isEmpty, !model.model.isEmpty {
                            let applied = try? await applyRemoteModelToServer(sessionId: targetSessionId, selection: model)
                            let effective = applied ?? model
                            preferredRemoteModelBySessionId[targetSessionId] = effective
                            if let prev = remoteSessionModels {
                                remoteSessionModels = RemoteSessionModels(current: effective, routable: prev.routable, groups: prev.groups)
                            }
                        }
                        try await desktopClient.sendMessage(sessionId: targetSessionId, text: wireText, steer: false)
                        activeDesktopSendRequestIdsBySessionId[remoteId]?.remove(requestId)
                        await refreshRemoteSessionsListOnly()
                        selectRemoteSession(targetSessionId)
                    } else {
                        if let model = desiredModel, !model.provider.isEmpty, !model.model.isEmpty {
                            _ = try? await applyRemoteModelToServer(sessionId: remoteId, selection: model)
                        }
                        if let idx = remoteSessions.firstIndex(where: { $0.id == remoteId }) {
                            remoteSessions[idx].running = true
                        }
                        try await desktopClient.sendMessage(sessionId: remoteId, text: wireText, steer: false)
                        activeDesktopSendRequestIdsBySessionId[remoteId]?.remove(requestId)
                        await loadRemoteSessionHistory(sessionId: remoteId, silent: true)
                    }
                } catch {
                    activeDesktopSendRequestIdsBySessionId[remoteId]?.remove(requestId)
                    let stillHasOtherPending = !(activeDesktopSendRequestIdsBySessionId[remoteId]?.isEmpty ?? true)
                    if !stillHasOtherPending && !wasAlreadyRunning && liveRemoteStreamMessagesBySessionId[remoteId] == nil,
                       let idx = remoteSessions.firstIndex(where: { $0.id == remoteId }) {
                        remoteSessions[idx].running = false
                    }
                    restoreComposerDraftIfEmpty(text: trimmed, attachments: effectiveAttachments, formulas: effectiveFormulas, for: capturedConvId)
                    showToast("远程编辑失败：\(error.localizedDescription)")
                }
            }
            return true
        }
        let convId = activeConversation.id
        guard !isConversationStreaming(convId),
              let cIdx = conversations.firstIndex(where: { $0.id == convId }),
              let mIdx = conversations[cIdx].messages.firstIndex(where: { $0.id == messageId }) else { return false }
        let atts = newAttachments ?? conversations[cIdx].messages[mIdx].attachments
        let formulas = newFormulas ?? conversations[cIdx].messages[mIdx].attachedFormulas
        conversations[cIdx].messages.removeSubrange(mIdx...)
        clearComposerState(for: convId)
        sendMessage(newText, conversationId: convId, attachmentsOverride: atts, formulasOverride: formulas)
        return true
    }

    @discardableResult
    func enqueueOrSend(_ rawText: String, steerRemote: Bool = false) -> Bool {
        let text = rawText.trimmingCharacters(in: .whitespacesAndNewlines)
        let conv = activeConversation
        let currentAttachments = composerStatesByConv[conv.id]?.attachments ?? []
        let currentFormulas = composerStatesByConv[conv.id]?.attachedFormulas ?? []
        guard !text.isEmpty || !currentAttachments.isEmpty || !currentFormulas.isEmpty else { return false }
        if isDesktopMode {
            let shouldSteer = steerRemote || isCurrentlyStreaming
            return sendDesktopMessage(text, steer: shouldSteer)
        }
        setComposerText("", for: conv.id)
        if isConversationStreaming(conv.id) {
            var q = messageQueuesByConv[conv.id] ?? []
            q.append(QueuedPrompt(text: text, attachments: currentAttachments, attachedFormulas: currentFormulas))
            setPendingAttachments([], for: conv.id)
            setPendingFormulas([], for: conv.id)
            messageQueuesByConv[conv.id] = q
            showToast("已加入本会话队列（共 \(q.count) 条）")
            return true
        }
        let fallbackText = (text.isEmpty && currentFormulas.isEmpty && !currentAttachments.isEmpty)
            ? "请分析我附加的文件"
            : text
        sendMessage(fallbackText, conversationId: conv.id)
        return true
    }

    private func restoreComposerDraftIfEmpty(
        text: String,
        attachments: [ChatAttachment],
        formulas: [AttachedFormula] = [],
        for convId: String
    ) {
        let currentText = composerText(for: convId).trimmingCharacters(in: .whitespacesAndNewlines)
        if currentText.isEmpty && !text.isEmpty {
            setComposerText(text, for: convId)
        }
        if (composerStatesByConv[convId]?.attachments.isEmpty ?? true) && !attachments.isEmpty {
            setPendingAttachments(attachments, for: convId)
        }
        if (composerStatesByConv[convId]?.attachedFormulas.isEmpty ?? true) && !formulas.isEmpty {
            setPendingFormulas(formulas, for: convId)
        }
    }

    func removeQueuedPrompt(_ id: String) {
        let cid = activeConversation.id
        messageQueuesByConv[cid]?.removeAll { $0.id == id }
    }

    func moveQueuedPromptUp(_ id: String) {
        let cid = activeConversation.id
        guard var q = messageQueuesByConv[cid],
              let idx = q.firstIndex(where: { $0.id == id }), idx > 0 else { return }
        q.swapAt(idx, idx - 1)
        messageQueuesByConv[cid] = q
    }

    func resolveLocalApproval(approved: Bool, for conversationId: String? = nil) {
        let convId = conversationId ?? activeConversation.id
        withAnimation(.snappy(duration: 0.22)) {
            pendingLocalApprovalsByConv.removeValue(forKey: convId)
        }
        if let cont = localApprovalContinuationsByConv.removeValue(forKey: convId) {
            cont.resume(returning: approved)
        }
    }

    private func requestLocalToolApproval(
        toolName: String,
        arguments: String,
        convId: String,
        workspaceTarget: WorkspaceBindingTarget
    ) async -> Bool {
        let req = buildLocalToolApprovalRequest(toolName: toolName, arguments: arguments, workspaceTarget: workspaceTarget)
        return await presentLocalApprovalRequest(req, for: convId)
    }

    func presentLocalApprovalRequest(_ req: LocalToolApprovalRequest, for convId: String) async -> Bool {
        #if canImport(UIKit)
        if activeConversation.id == convId {
            UIApplication.shared.sendAction(#selector(UIResponder.resignFirstResponder), to: nil, from: nil, for: nil)
        }
        #endif
        withAnimation(.spring(response: 0.30, dampingFraction: 0.86)) {
            pendingLocalApprovalsByConv[convId] = req
        }
        let steps = conversationStepHistory[convId] ?? []
        setTimeline(
            ExecutionTimelineSnapshot(
                phase: .waitingDecision,
                statusLabel: "等待确认：\(req.title)",
                elapsedSeconds: Int(Date().timeIntervalSince(streamStartDatesByConv[convId] ?? Date())),
                stepCount: steps.count,
                activeSteps: steps
            ),
            for: convId
        )
        return await withTaskCancellationHandler {
            await withCheckedContinuation { cont in
                localApprovalContinuationsByConv.updateValue(cont, forKey: convId)?.resume(returning: false)
            }
        } onCancel: {
            Task { @MainActor [weak self] in
                guard self?.pendingLocalApprovalsByConv[convId]?.id == req.id else { return }
                self?.resolveLocalApproval(approved: false, for: convId)
            }
        }
    }

    private func buildLocalToolApprovalRequest(
        toolName: String,
        arguments: String,
        workspaceTarget: WorkspaceBindingTarget
    ) -> LocalToolApprovalRequest {
        let args = (try? JSONSerialization.jsonObject(with: Data(arguments.utf8)) as? [String: Any]) ?? [:]
        let wsName = boundWorkspaceDisplay(for: workspaceTarget)?.name ?? t("默认沙箱工作区")
        let normalized = toolName.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()

        func fileExistsInWorkspace(_ relative: String) -> Bool {
            guard !relative.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { return false }
            return withBoundWorkspaceRoot(target: workspaceTarget) { root in
                let engine = LocalSandboxToolEngine(workspaceRoot: root)
                guard let url = try? engine.resolveSafePath(relative) else { return false }
                return FileManager.default.fileExists(atPath: url.path)
            }
        }

        switch normalized {
        case "write_file", "edit_file", "patch_file", "append_file":
            let relPath = ((args["path"] as? String) ?? (args["filename"] as? String) ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            let exists = fileExistsInWorkspace(relPath)
            let content = (args["content"] as? String) ?? ""
            let preview = content.trimmingCharacters(in: .whitespacesAndNewlines)
            let detailText: String = {
                if preview.isEmpty { return "" }
                let clipped = String(preview.prefix(220))
                return preview.count > 220 ? "\(clipped)…（共 \(content.count) 字符）" : clipped
            }()
            return LocalToolApprovalRequest(
                toolName: toolName,
                title: exists ? t("请求修改本地文件") : t("请求新增本地文件"),
                summary: exists
                    ? "将覆盖写入工作区中的现有文件，是否允许？"
                    : "将在工作区中创建新文件，是否允许？",
                detail: detailText,
                targetPath: relPath.isEmpty ? nil : relPath,
                workspaceName: wsName,
                kind: exists ? .modifyFile : .createFile,
                isHighRisk: false
            )

        case "create_office_document":
            let rawName = ((args["filename"] as? String) ?? (args["path"] as? String) ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            let fmt = ((args["format"] as? String) ?? "docx").lowercased()
            let fileLabel = rawName.isEmpty ? "新建文档.\(fmt)" : (rawName.lowercased().hasSuffix(".\(fmt)") ? rawName : "\(rawName).\(fmt)")
            let exists = fileExistsInWorkspace(fileLabel)
            let docTitle = ((args["title"] as? String) ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            return LocalToolApprovalRequest(
                toolName: toolName,
                title: exists ? t("请求更新 Office 文档") : t("请求新建 Office 文档"),
                summary: exists
                    ? "将覆盖工作区中的 \(fmt.uppercased()) 文档，是否允许？"
                    : "将在工作区中生成 \(fmt.uppercased()) 文件，是否允许？",
                detail: docTitle.isEmpty ? "" : "文档标题：\(docTitle)",
                targetPath: fileLabel,
                workspaceName: wsName,
                kind: .createOfficeDocument,
                isHighRisk: false
            )

        case "delete_file":
            let relPath = ((args["path"] as? String) ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            return LocalToolApprovalRequest(
                toolName: toolName,
                title: t("请求删除本地文件"),
                summary: "此操作将永久移除工作区中的文件或目录，无法撤销。",
                detail: "",
                targetPath: relPath.isEmpty ? nil : relPath,
                workspaceName: wsName,
                kind: .deleteFile,
                isHighRisk: true
            )

        case "generate_image", "generate_music", "generate_video":
            let mediaLabel = normalized == "generate_image" ? "图片" : (normalized == "generate_music" ? "音乐" : "视频")
            let prompt = ((args["prompt"] as? String) ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            return LocalToolApprovalRequest(
                toolName: toolName,
                title: "请求生成并保存\(mediaLabel)到本地",
                summary: "将调用多模态模型并将生成的\(mediaLabel)文件写入当前工作区。",
                detail: String(prompt.prefix(200)),
                targetPath: nil,
                workspaceName: wsName,
                kind: .saveMedia,
                isHighRisk: false
            )

        case "web_search":
            let query: String = {
                for key in ["query", "q", "keywords", "keyword", "search_query", "text"] {
                    if let s = args[key] as? String, !s.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                        return s.trimmingCharacters(in: .whitespacesAndNewlines)
                    }
                }
                if let list = args["queries"] as? [String], let first = list.first {
                    return first.trimmingCharacters(in: .whitespacesAndNewlines)
                }
                return ""
            }()
            return LocalToolApprovalRequest(
                toolName: toolName,
                title: t("请求联网搜索"),
                summary: "本机 Agent 请求联网检索公开网页信息，是否允许？",
                detail: query,
                targetPath: nil,
                workspaceName: nil,
                kind: .network,
                isHighRisk: false
            )

        case "search_places":
            let query = ((args["query"] as? String) ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            let loc = ((args["location"] as? String) ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            let detailText = loc.isEmpty ? query : "\(loc) · \(query)"
            return LocalToolApprovalRequest(
                toolName: toolName,
                title: t("请求检索地点"),
                summary: "本机 Agent 请求检索地点与位置信息，是否允许？",
                detail: detailText,
                targetPath: nil,
                workspaceName: nil,
                kind: .network,
                isHighRisk: false
            )

        case "http_get":
            let url = ((args["url"] as? String) ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            return LocalToolApprovalRequest(
                toolName: toolName,
                title: t("请求联网读取网页"),
                summary: "本机 Agent 请求发起外部 HTTP 请求获取内容。",
                detail: url,
                targetPath: nil,
                workspaceName: nil,
                kind: .network,
                isHighRisk: false
            )

        case "ios_system_action":
            let action = ((args["action"] as? String) ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            let actionTitle = ((args["title"] as? String) ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            return LocalToolApprovalRequest(
                toolName: toolName,
                title: t("请求调用手机系统能力"),
                summary: "将执行 iOS 系统操作（\(action.isEmpty ? "系统能力" : action)）。",
                detail: actionTitle,
                targetPath: nil,
                workspaceName: nil,
                kind: .systemAction,
                isHighRisk: true
            )

        default:
            return LocalToolApprovalRequest(
                toolName: toolName,
                title: "请求执行本地工具 · \(toolName)",
                summary: "当前处于「询问」权限模式，执行前需要你的授权。",
                detail: String(arguments.prefix(240)),
                targetPath: nil,
                workspaceName: wsName,
                kind: .other,
                isHighRisk: LocalSandboxToolEngine.highRiskToolNames.contains(normalized)
            )
        }
    }

    func stopStreaming(for conversationId: String? = nil) {
        if isDesktopMode {
            if let sid = activeRemoteSessionId {
                clearLiveRemoteStreamState(for: sid)
                if let idx = remoteSessions.firstIndex(where: { $0.id == sid }) {
                    remoteSessions[idx].running = false
                }
                Task {
                    try? await desktopClient.cancelSession(sessionId: sid)
                    await loadRemoteSessionHistory(sessionId: sid, silent: true)
                }
            }
            return
        }
        let convId = conversationId ?? activeConversation.id
        if let cont = localApprovalContinuationsByConv.removeValue(forKey: convId) {
            pendingLocalApprovalsByConv.removeValue(forKey: convId)
            cont.resume(returning: false)
        }
        activeStreamTokensByConv.removeValue(forKey: convId)
        let elapsed = streamStartDatesByConv.removeValue(forKey: convId).map { Date().timeIntervalSince($0) }
        activeStreamTasksByConv.removeValue(forKey: convId)?.cancel()
        streamingConversationIds.remove(convId)
        setTimeline(.idle, for: convId)

        if let idx = conversations.firstIndex(where: { $0.id == convId }),
           !conversations[idx].messages.isEmpty,
           conversations[idx].messages[conversations[idx].messages.count - 1].role == .assistant {
            conversations[idx].messages[conversations[idx].messages.count - 1].isInterrupted = true
            if let elapsed {
                conversations[idx].messages[conversations[idx].messages.count - 1].durationSeconds = elapsed
            }
            persistConversation(convId)
        }
    }

    @discardableResult
    func sendDesktopMessage(_ rawText: String, steer: Bool = false, queued: QueuedPrompt? = nil) -> Bool {
        let text = rawText.trimmingCharacters(in: .whitespacesAndNewlines)
        let capturedConvId = activeConversation.id
        let capturedSessionId = activeRemoteSessionId
        let capturedWorkspaceId = selectedRemoteWorkspaceId ?? remoteWorkspaces.first?.id
        let capturedAttachments = queued?.attachments ?? composerStatesByConv[capturedConvId]?.attachments ?? []
        let capturedFormulas = queued?.attachedFormulas ?? composerStatesByConv[capturedConvId]?.attachedFormulas ?? []
        guard !text.isEmpty || !capturedAttachments.isEmpty || !capturedFormulas.isEmpty else { return false }

        // Desktop gateway's HTTP message endpoint only accepts JSON text payloads (no binary/image upload API).
        // Never silently drop image/binary attachments: block send BEFORE clearing composer so text & attachments stay intact!
        if let validationError = validateDesktopOutboundAttachments(capturedAttachments) {
            showToast(validationError)
            return false
        }

        if queued == nil { clearComposerState(for: capturedConvId) }
        let requestId = "desk-\(UUID().uuidString)"
        let optimisticMsgId = "optimistic-\(requestId)"
        let desktopKeepAliveToken = "desktop-send-\(requestId.prefix(12))"
        if enableSystemSideEffects {
            BackgroundStreamKeepAlive.shared.beginStream(desktopKeepAliveToken)
        }

        Task {
            defer {
                if enableSystemSideEffects {
                    BackgroundStreamKeepAlive.shared.endStream(desktopKeepAliveToken)
                }
            }
            var resolvedSessionId: String? = capturedSessionId
            var insertedOptimistic = false
            var wasAlreadyRunning = false

            do {
                let wireText = try await buildDesktopWireText(text: text, attachments: capturedAttachments, formulas: capturedFormulas)

                await pendingRemoteModelTask?.value
                // Strictly honor the session captured when the user tapped Send — never re-read activeRemoteSessionId!
                var targetSessionId = capturedSessionId
                if targetSessionId == nil {
                    if remoteWorkspaces.isEmpty {
                        await refreshRemoteSessions()
                    }
                    guard let wsId = capturedWorkspaceId ?? remoteWorkspaces.first?.id else {
                        restoreComposerDraftIfEmpty(text: text, attachments: capturedAttachments, formulas: capturedFormulas, for: capturedConvId)
                        showToast(t("电脑端暂无可用工作区，请先在电脑端 DeepSeek Harness 打开一个工作区目录"))
                        return
                    }
                    let createdId = try await desktopClient.createSession(workspaceId: wsId)
                    if activeRemoteSessionId == nil {
                        activeRemoteSessionId = createdId
                    }
                    targetSessionId = createdId
                    if let cur = remoteModelCatalog?.current, !cur.provider.isEmpty, !cur.model.isEmpty {
                        _ = try? await applyRemoteModelToServer(sessionId: createdId, selection: cur)
                    }
                    await refreshRemoteSessions()
                    await loadRemoteSessionExtras(sessionId: createdId)
                }
                guard let sid = targetSessionId else { return }
                resolvedSessionId = sid

                // Support desktop `/` slash commands directly from composer
                if wireText.hasPrefix("/") && capturedAttachments.isEmpty && capturedFormulas.isEmpty {
                    let resultText = try await desktopClient.executeSessionCommand(sessionId: sid, line: wireText)
                    if !resultText.isEmpty { showToast(resultText) }
                    await loadRemoteSessionHistory(sessionId: sid, silent: true)
                    await loadRemoteSessionExtras(sessionId: sid)
                    return
                }

                // Track per-request pending state so failed requests roll back ONLY themselves and never clobber newer requests.
                wasAlreadyRunning = remoteSessions.first(where: { $0.id == sid })?.running == true
                activeDesktopSendRequestIdsBySessionId[sid, default: []].insert(requestId)

                // Optimistically show user message in the exact captured session
                var current = remoteMessagesBySessionId[sid] ?? []
                current.append(
                    ChatMessage(
                        id: optimisticMsgId,
                        role: .user,
                        content: (text.isEmpty && capturedFormulas.isEmpty) ? "已附加 \(capturedAttachments.count) 个文本文件" : text,
                        attachments: capturedAttachments,
                        attachedFormulas: capturedFormulas
                    )
                )
                remoteMessagesBySessionId[sid] = current
                insertedOptimistic = true
                if let idx = remoteSessions.firstIndex(where: { $0.id == sid }) {
                    remoteSessions[idx].running = true
                }
                try await desktopClient.sendMessage(sessionId: sid, text: wireText, steer: steer)
                activeDesktopSendRequestIdsBySessionId[sid]?.remove(requestId)
                if steer {
                    showToast(t("已向电脑端实时插话"))
                }
                // Fallback catch-up poll in case WebSocket events are still reconnecting
                if !desktopEventsConnected {
                    Task { [weak self] in
                        for _ in 0..<20 {
                            try? await Task.sleep(for: .seconds(2))
                            guard let self, self.isDesktopMode, self.activeRemoteSessionId == sid else { break }
                            await self.loadRemoteSessionHistory(sessionId: sid, silent: true)
                            await self.refreshRemoteSessionsListOnly()
                            if self.remoteSessions.first(where: { $0.id == sid })?.running == false { break }
                        }
                    }
                }
            } catch {
                // Roll back ONLY this failed request's optimistic message & running state (never stopping newer requests!).
                if let sid = resolvedSessionId {
                    activeDesktopSendRequestIdsBySessionId[sid]?.remove(requestId)
                    if insertedOptimistic {
                        remoteMessagesBySessionId[sid]?.removeAll { $0.id == optimisticMsgId }
                    }
                    let hasOtherInFlight = !(activeDesktopSendRequestIdsBySessionId[sid]?.isEmpty ?? true)
                    if !hasOtherInFlight && !wasAlreadyRunning && liveRemoteStreamMessagesBySessionId[sid] == nil,
                       let idx = remoteSessions.firstIndex(where: { $0.id == sid }) {
                        remoteSessions[idx].running = false
                    }
                }
                // Restore draft text + attachments + formulas for easy retry ONLY if user hasn't already started typing new input.
                restoreComposerDraftIfEmpty(text: text, attachments: capturedAttachments, formulas: capturedFormulas, for: capturedConvId)
                showToast("发送至电脑端失败：\(error.localizedDescription)")
            }
        }
        return true
    }

    /// Ultra-low-latency entry point dedicated to Real-Time Live Voice mode on iPhone.
    /// Barge-in cancels any in-flight stream, disables slow chain-of-thought & tool schemas,
    /// trims context history, and enforces turn-by-turn spoken language matching (ZH/EN/JA/KO).
    func sendLiveVoicePrompt(
        _ rawText: String,
        detectedLanguage: LiveDetectedLanguage? = nil,
        isUserLockedReplyLanguage: Bool = false,
        flexibleLanguageTurn: Bool = false
    ) {
        guard !isDesktopMode else { return }
        let text = rawText.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !text.isEmpty, LiveVoiceASRFusion.hasMeaningfulSpeechContent(text) else { return }
        let convId = activeConversation.id
        if isConversationStreaming(convId) {
            stopStreaming(for: convId)
        }
        let targetLang: LiveDetectedLanguage? = flexibleLanguageTurn
            ? nil
            : (detectedLanguage ?? LiveSpeechLanguageDetector.detect(text: text))
        sendMessage(
            text,
            conversationId: convId,
            liveVoiceMode: true,
            liveTurnLanguage: targetLang,
            liveLanguageUserLocked: isUserLockedReplyLanguage
        )
    }

    /// Appends a completed local Live Voice exchange (e.g. Native Weather Card or Place Recommendation Cards)
    /// directly into the active conversation so closing Live mode seamlessly lands on the exact same rich cards!
    @discardableResult
    func appendLiveLocalExchange(
        userText: String,
        assistantText: String,
        weatherCard: LiveWeatherCardSnapshot? = nil,
        places: [PlaceCardItem] = []
    ) -> String {
        guard let convIndex = conversations.firstIndex(where: { $0.id == activeConversation.id }) else {
            return UUID().uuidString
        }
        let userMsg = ChatMessage(role: .user, content: userText)
        var assistantMsg = ChatMessage(role: .assistant, content: assistantText, deliveredPlaces: places)
        assistantMsg.weatherCard = weatherCard
        conversations[convIndex].messages.append(userMsg)
        conversations[convIndex].messages.append(assistantMsg)
        if conversations[convIndex].id != temporaryConversationId && conversations[convIndex].title == "新会话" {
            conversations[convIndex].title = String(userText.prefix(20))
        }
        conversations[convIndex].updatedAt = Date()
        persistConversation(conversations[convIndex].id)
        return assistantMsg.id
    }

    func sendMessage(
        _ text: String,
        conversationId: String? = nil,
        attachmentsOverride: [ChatAttachment]? = nil,
        formulasOverride: [AttachedFormula]? = nil,
        liveVoiceMode: Bool = false,
        liveTurnLanguage: LiveDetectedLanguage? = nil,
        liveLanguageUserLocked: Bool = false
    ) {
        if isDesktopMode && conversationId == nil {
            sendDesktopMessage(text, steer: false)
            return
        }
        let targetConvId = conversationId ?? activeConversation.id
        guard let convIndex = conversations.firstIndex(where: { $0.id == targetConvId }) else { return }
        let convId = conversations[convIndex].id
        let convTaskMode = conversations[convIndex].taskMode
        let convBoundFolderId = conversations[convIndex].boundFolderId
        let convPermissionMode = permissionMode

        let attached: [ChatAttachment]
        if liveVoiceMode {
            attached = []
        } else if let override = attachmentsOverride {
            attached = override
        } else {
            attached = composerStatesByConv[convId]?.attachments ?? []
            setPendingAttachments([], for: convId)
        }

        let formulas: [AttachedFormula]
        if liveVoiceMode {
            formulas = []
        } else if let override = formulasOverride {
            formulas = override
        } else {
            formulas = composerStatesByConv[convId]?.attachedFormulas ?? []
            setPendingFormulas([], for: convId)
        }

        // Keep user message clean (attachments & formulas stay in structured arrays; OpenAIChatClient injects them into HTTP payload!)
        if conversations[convIndex].id != temporaryConversationId && conversations[convIndex].messages.isEmpty {
            let trimmedTitle = text.trimmingCharacters(in: .whitespacesAndNewlines)
            if !trimmedTitle.isEmpty {
                conversations[convIndex].title = String(trimmedTitle.prefix(24))
            } else if !formulas.isEmpty {
                conversations[convIndex].title = "数学公式求解"
            }
        }
        conversations[convIndex].messages.append(
            ChatMessage(role: .user, content: text, attachments: attached, attachedFormulas: formulas)
        )
        let fullHistory = conversations[convIndex].messages
        var history = liveVoiceMode ? Array(fullHistory.suffix(10)) : fullHistory
        // Break LLM in-context language inertia when switching languages mid-conversation OR honoring user's reply-language lock
        // (e.g. "我说中文，你说英文"): keep the UI message 100% pure, and only append a clean wire-level hint on the HTTP copy!
        if liveVoiceMode, let turnLang = liveTurnLanguage {
            let prevAssistantText = fullHistory.dropLast().last(where: { $0.role == .assistant })?.content ?? ""
            let prevLang: LiveDetectedLanguage? = prevAssistantText.isEmpty ? nil : LiveSpeechLanguageDetector.detect(text: prevAssistantText)
            if let prevLang, prevLang != turnLang {
                // Keep recent 4 turns for memory without letting old turns overwhelm the new target reply language
                history = Array(fullHistory.suffix(4))
            }
            if let lastIdx = history.indices.last, history[lastIdx].role == .user {
                var wireMsg = history[lastIdx]
                wireMsg.content = "\(wireMsg.content)\n\n\(turnLang.wireLanguageHint(isUserLocked: liveLanguageUserLocked))"
                history[lastIdx] = wireMsg
            }
        }
        if liveVoiceMode, liveVoiceSettings.supportsInlineEmotionCues,
           let lastIdx = history.indices.last, history[lastIdx].role == .user {
            var wireMsg = history[lastIdx]
            wireMsg.content += "\n\(LiveEmotionCue.wireContextHint)"
            history[lastIdx] = wireMsg
        }

        let assistantId = UUID().uuidString
        let liveRoute = liveVoiceMode ? (liveVoiceSessionRouteOverride ?? resolvedLiveVoiceRoute) : nil
        let resolvedPhone = liveVoiceMode ? nil : activeSelectablePhoneModel
        var provider = liveRoute?.provider ?? resolvedPhone?.provider ?? activeProvider
        if let liveRoute {
            provider.selectedModel = liveRoute.modelId
        } else if let resolvedPhone {
            provider.selectedModel = resolvedPhone.modelId
        }
        let apiKey = loadApiKey(for: provider.id)
        conversations[convIndex].messages.append(
            ChatMessage(
                id: assistantId,
                role: .assistant,
                content: "",
                modelLabel: provider.selectedModel.isEmpty ? "" : ModelNameFormatter.displayTitle(for: provider.selectedModel)
            )
        )
        conversations[convIndex].updatedAt = Date()
        persistConversation(convId)

        let streamToken = UUID()
        activeStreamTokensByConv[convId] = streamToken
        streamingConversationIds.insert(convId)
        let startDate = Date()
        streamStartDatesByConv[convId] = startDate
        setTimeline(
            ExecutionTimelineSnapshot(phase: .thinking, statusLabel: "正在连接 \(provider.name)…", elapsedSeconds: 0, stepCount: 0),
            for: convId
        )

        let systemPrompt: String
        let allowWrite = !liveVoiceMode && convTaskMode != .chat && convPermissionMode != .readOnly
        let allowNetwork = liveVoiceMode ? false : (convPermissionMode != .readOnly)
        // In interactive chats (even in ReadOnly mode), keep web_search/place/workspace tools discoverable so
        // requesting them triggers the interactive permission approval card instead of silently failing.
        let allowWriteForSchema = !liveVoiceMode && convTaskMode != .chat
        let allowNetworkForSchema = !liveVoiceMode
        let allowPlaceSearchForTurn = !liveVoiceMode && LivePlaceQueryDetector.shouldEnablePlaceSearchTool(for: text)
        let toolsPayloadData: Data?
        let effectiveEffort: ReasoningEffort
        let effectiveFastBoost: Bool
        let maxTokensOverride: Int?

        if liveVoiceMode {
            systemPrompt = liveVoiceSettings.buildLiveVoiceSystemPrompt(
                turnLanguage: liveTurnLanguage,
                isUserLocked: liveLanguageUserLocked
            )
            toolsPayloadData = nil
            effectiveEffort = .off
            effectiveFastBoost = true
            maxTokensOverride = 320
        } else {
            let bound = boundWorkspaceDisplay(for: convBoundFolderId)
            let boundDesc: String
            if let bound {
                boundDesc = "bound workspace: \(bound.name) (\(bound.isExternal ? "real iOS external directory" : "isolated sandbox directory"))"
            } else {
                boundDesc = "workspace: default sandbox"
            }
            let nowFmt = DateFormatter()
            nowFmt.dateFormat = "yyyy-MM-dd HH:mm (EEEE)"
            let currentLocalTimeStr = nowFmt.string(from: Date())
            var placeGuidance = ""
            if allowPlaceSearchForTurn {
                placeGuidance = " Only when the user explicitly asks to locate nearby/city physical stores, restaurants, or navigation destinations, you may call `search_places` at most once (never repeatedly in a loop, and NEVER when the user asks not to use maps or is researching a company/topic online)."
            }
            var sysParts: [String] = [
                "You are DSHarness Go on iOS (task mode: \(convTaskMode.label), permission: \(convPermissionMode.labelZh), \(boundDesc)). Current local date & time: \(currentLocalTimeStr). Answer concisely in the user's language. When tools are provided and helpful (searching the web with `web_search`, reading specific web pages with `http_get`, creating Office documents, reading/writing workspace files, generating media, or running iOS system actions), call them directly. For company research, news, facts, documentation, products, people, or any online information query, use `web_search` (and `http_get` if you need details from a specific URL).\(placeGuidance) Whenever the user asks for a Word document (.docx), PowerPoint presentation (.pptx), or Excel spreadsheet (.xlsx), ALWAYS call `create_office_document` directly so the user receives a real downloadable, in-app previewable Office file card (never claim you cannot create Word/PPT/Excel files or ask the user to manually copy HTML). The root path \"\" in list_files/read_file/search_files/write_file ALREADY points directly to this bound workspace folder (pass relative filenames like \"notes.txt\", not \"\(bound?.name ?? "workspace")/notes.txt\"). When creating interactive HTML/SVG/CSV deliverables without write_file, provide a self-contained fenced block."
            ]
            if bound != nil || convTaskMode.allowsWorkspaceTools {
                let manifest = withBoundWorkspaceRoot(target: .explicit(convBoundFolderId)) { root in
                    LocalSandboxToolEngine(workspaceRoot: root).buildWorkspaceSummary(maxEntries: 60)
                }
                let folderLabel = bound?.name ?? "默认沙箱工作区"
                sysParts.append("""
                ## Current Bound Workspace Directory (`\(folderLabel)`)
                Live directory snapshot (root = `""`):
                \(manifest)

                You can inspect any listed file with `read_file(path: ...)` or re-scan with `list_files(path: "")` when tools are available. If the user asks what files are in the current folder, answer directly using the live listing above (or call `list_files` to refresh).
                """)
            }
            for skill in mobileSkills where skill.enabled {
                sysParts.append("## Skill: \(skill.name)\n\(skill.content)")
            }
            for inst in enabledPlugins.compactMap(\.instructions) {
                sysParts.append(inst)
            }
            systemPrompt = sysParts.joined(separator: "\n\n")
            toolsPayloadData = LocalSandboxToolEngine.toolsSchemaData(
                taskMode: convTaskMode,
                allowWrite: allowWriteForSchema,
                allowNetwork: allowNetworkForSchema,
                allowImage: multimodalSettings.image.isConfigured,
                allowMusic: multimodalSettings.music.isConfigured,
                allowVideo: multimodalSettings.video.isConfigured,
                allowSystemActions: systemToolsEnabled,
                hasBoundWorkspace: bound != nil,
                allowOfficeDocuments: allowWriteForSchema,
                allowPlaceSearch: allowPlaceSearchForTurn,
                allowWebSearch: allowNetworkForSchema
            )
            effectiveEffort = reasoningEffort
            effectiveFastBoost = fastBoost
            maxTokensOverride = nil
        }

        let keepAliveToken = "chat-\(convId.prefix(8))-\(streamToken.uuidString.prefix(8))"
        if enableSystemSideEffects {
            BackgroundStreamKeepAlive.shared.beginStream(keepAliveToken)
        }

        activeStreamTasksByConv[convId]?.cancel()
        activeStreamTasksByConv[convId] = Task {
            defer {
                if enableSystemSideEffects {
                    BackgroundStreamKeepAlive.shared.endStream(keepAliveToken)
                }
            }
            do {
                var extraTurns: [AgentWireMessage] = []
                var turnDeliveredFiles: [DeliveredFile] = []
                var turnToolRecords: [ToolCallRecord] = []
                let effectiveSystemPrompt = systemPrompt

                // Multi-turn Agent Tool-Calling Loop (up to 12 tool rounds / 24 total tool calls + 1 guaranteed no-tools final synthesis round
                // so thorough agents NEVER silently terminate with empty content after exhausting their tool budget!)
                let maxToolRounds = 12
                let maxTotalToolCalls = 24
                var recordedLiveTTFT = false
                var placeSearchCallsInTurn = 0
                var didContinuationRetry = false
                for roundIdx in 0..<(maxToolRounds + 1) {
                    if Task.isCancelled { break }
                    let isFinalSynthesisRound = !extraTurns.isEmpty && (roundIdx == maxToolRounds || turnToolRecords.count >= maxTotalToolCalls)
                    if isFinalSynthesisRound {
                        let elapsed = max(1, Int(Date().timeIntervalSince(startDate)))
                        setTimeline(
                            ExecutionTimelineSnapshot(phase: .streaming, statusLabel: "正在汇总检索结果并生成回答 · \(elapsed)s", elapsedSeconds: elapsed, stepCount: turnToolRecords.count, activeSteps: turnToolRecords),
                            for: convId
                        )
                        extraTurns.append(.user(content: "已收集到足够资料并达到本轮工具检索上限。请立即基于以上已获取的全部信息，直接向用户输出完整、详实、结构清晰的最终回答，不要再调用任何工具。"))
                    }
                    let roundToolsPayloadData: Data? = isFinalSynthesisRound ? nil : toolsPayloadData

                    var roundContent = ""
                    var roundReasoning = ""
                    var roundTools: [ToolCallPayload] = []

                    let preRoundMessage = conversations.first(where: { $0.id == convId })?.messages.first(where: { $0.id == assistantId })
                    let roundBaseContent = preRoundMessage?.content ?? ""
                    let roundBaseReasoning = preRoundMessage?.reasoning ?? ""

                    // Frame-coalesced streaming buffers prevent 60-120Hz SwiftUI full-tree thrashing & scroll jumps
                    // while still delivering 0ms first-token latency (for both reasoning & content, and instant flushes in Live Voice mode).
                    var pendingContentBuf = ""
                    var pendingReasoningBuf = ""
                    var pendingPromptTokens: Int?
                    var pendingCompletionTokens: Int?
                    var pendingCachedTokens: Int?
                    var pendingTotalTokens: Int?
                    var hasFlushedFirstDelta = false
                    var hasFlushedFirstContent = false

                    @MainActor func drainPendingStreamingDeltas() {
                        guard activeStreamTokensByConv[convId] == streamToken else { return }
                        let hasText = !pendingContentBuf.isEmpty || !pendingReasoningBuf.isEmpty
                        let hasUsage = pendingPromptTokens != nil || pendingCompletionTokens != nil || pendingCachedTokens != nil || pendingTotalTokens != nil
                        guard hasText || hasUsage else { return }
                        let contentChunk = pendingContentBuf
                        let reasoningChunk = pendingReasoningBuf
                        let pTok = pendingPromptTokens
                        let cTok = pendingCompletionTokens
                        let kTok = pendingCachedTokens
                        let tTok = pendingTotalTokens
                        pendingContentBuf = ""
                        pendingReasoningBuf = ""
                        pendingPromptTokens = nil
                        pendingCompletionTokens = nil
                        pendingCachedTokens = nil
                        pendingTotalTokens = nil
                        if !contentChunk.isEmpty || !reasoningChunk.isEmpty { hasFlushedFirstDelta = true }
                        if !contentChunk.isEmpty { hasFlushedFirstContent = true }

                        updateAssistantMessage(convId: convId, messageId: assistantId) { msg in
                            if !reasoningChunk.isEmpty {
                                msg.reasoning = (msg.reasoning ?? "") + reasoningChunk
                            }
                            if !contentChunk.isEmpty {
                                msg.content += contentChunk
                            }
                            if let p = pTok { msg.promptTokens = p }
                            if let c = cTok { msg.completionTokens = c }
                            if let k = kTok { msg.cachedTokens = k }
                            if let tokens = tTok { msg.tokenCount = tokens }
                        }
                    }

                    let streamCoalescer = StreamingDeltaCoalescer(
                        minInterval: liveVoiceMode ? 0.0 : 0.055
                    ) {
                        drainPendingStreamingDeltas()
                    }
                    defer { streamCoalescer.cancel() }

                    // Resilient streaming with automatic recovery from transient iOS app-switch / screen-lock / Wi-Fi-to-5G drops
                    var attempt = 0
                    let maxTransientRetries = liveVoiceMode ? 1 : 2
                    var needsContinuationRound = false

                    while true {
                        do {
                            let stream = await chatClient.streamCompletion(
                                provider: provider,
                                apiKey: apiKey,
                                messages: history,
                                extraToolTurns: extraTurns,
                                toolsJSONData: roundToolsPayloadData,
                                systemPrompt: effectiveSystemPrompt,
                                effort: effectiveEffort,
                                fastBoost: effectiveFastBoost,
                                maxTokensOverride: maxTokensOverride
                            )
                            for try await delta in stream {
                                if Task.isCancelled || activeStreamTokensByConv[convId] != streamToken { break }
                                let elapsed = max(1, Int(Date().timeIntervalSince(startDate)))
                                if !delta.reasoningDelta.isEmpty {
                                    roundReasoning += delta.reasoningDelta
                                    pendingReasoningBuf += delta.reasoningDelta
                                    setTimeline(
                                        ExecutionTimelineSnapshot(phase: .thinking, statusLabel: "深度思考中 · \(elapsed)s", elapsedSeconds: elapsed, stepCount: turnToolRecords.count, activeSteps: turnToolRecords),
                                        for: convId
                                    )
                                }
                                if !delta.contentDelta.isEmpty {
                                    if liveVoiceMode && !recordedLiveTTFT {
                                        recordedLiveTTFT = true
                                        let ttftMs = Int(Date().timeIntervalSince(startDate) * 1000)
                                        recordLiveVoiceTTFT(providerId: provider.id, modelId: provider.selectedModel, ms: ttftMs)
                                    }
                                    roundContent += delta.contentDelta
                                    pendingContentBuf += delta.contentDelta
                                    setTimeline(
                                        ExecutionTimelineSnapshot(phase: .streaming, statusLabel: "生成回复中 · \(elapsed)s", elapsedSeconds: elapsed, stepCount: turnToolRecords.count, activeSteps: turnToolRecords),
                                        for: convId
                                    )
                                }
                                if !delta.toolCalls.isEmpty {
                                    roundTools = delta.toolCalls
                                }
                                if let p = delta.promptTokens { pendingPromptTokens = p }
                                if let c = delta.completionTokens { pendingCompletionTokens = c }
                                if let k = delta.cachedTokens { pendingCachedTokens = k }
                                if let tokens = delta.totalTokens { pendingTotalTokens = tokens }

                                let forceFirst = (!hasFlushedFirstDelta && !pendingReasoningBuf.isEmpty)
                                    || (!hasFlushedFirstContent && !pendingContentBuf.isEmpty)
                                streamCoalescer.request(immediate: forceFirst)
                            }
                            streamCoalescer.flushNow()
                            break
                        } catch {
                            streamCoalescer.flushNow()
                            guard !Task.isCancelled,
                                  activeStreamTokensByConv[convId] == streamToken,
                                  OpenAIChatClient.isTransientNetworkDrop(error) else {
                                throw error
                            }
                            if roundContent.isEmpty && roundTools.isEmpty && attempt < maxTransientRetries {
                                attempt += 1
                                streamCoalescer.cancel()
                                roundReasoning = ""
                                pendingContentBuf = ""
                                pendingReasoningBuf = ""
                                hasFlushedFirstDelta = false
                                hasFlushedFirstContent = false
                                updateAssistantMessage(convId: convId, messageId: assistantId) { msg in
                                    msg.content = roundBaseContent
                                    msg.reasoning = roundBaseReasoning.isEmpty ? nil : roundBaseReasoning
                                }
                                let elapsed = max(1, Int(Date().timeIntervalSince(startDate)))
                                setTimeline(
                                    ExecutionTimelineSnapshot(phase: .thinking, statusLabel: "网络波动，正在自动重连（第 \(attempt) 次）…", elapsedSeconds: elapsed, stepCount: turnToolRecords.count, activeSteps: turnToolRecords),
                                    for: convId
                                )
                                let delaySec: Double = attempt == 1 ? 1.0 : 2.2
                                try? await Task.sleep(for: .seconds(delaySec))
                                if Task.isCancelled || activeStreamTokensByConv[convId] != streamToken { break }
                                continue
                            } else if !liveVoiceMode && !roundContent.isEmpty && roundTools.isEmpty && !didContinuationRetry {
                                didContinuationRetry = true
                                extraTurns.append(.assistant(content: roundContent, reasoning: nil, toolCalls: []))
                                extraTurns.append(.user(content: "网络连接刚才短暂中断，请紧接上文末尾无缝继续输出剩余内容，不要重复已经写过的部分。"))
                                let elapsed = max(1, Int(Date().timeIntervalSince(startDate)))
                                setTimeline(
                                    ExecutionTimelineSnapshot(phase: .streaming, statusLabel: "网络已恢复，正在续接输出…", elapsedSeconds: elapsed, stepCount: turnToolRecords.count, activeSteps: turnToolRecords),
                                    for: convId
                                )
                                try? await Task.sleep(for: .seconds(1.0))
                                needsContinuationRound = true
                                break
                            }
                            throw error
                        }
                    }

                    if needsContinuationRound {
                        continue
                    }

                    if Task.isCancelled || activeStreamTokensByConv[convId] != streamToken || roundTools.isEmpty || isFinalSynthesisRound {
                        break
                    }

                    // Append assistant tool_calls turn and execute each requested tool (capping total tool calls per turn cleanly)
                    extraTurns.append(.assistant(content: roundContent, reasoning: roundReasoning.isEmpty ? nil : roundReasoning, toolCalls: roundTools))

                    for call in roundTools {
                        if Task.isCancelled || activeStreamTokensByConv[convId] != streamToken { break }
                        let toolStart = Date()
                        let elapsed = max(1, Int(Date().timeIntervalSince(startDate)))
                        setTimeline(
                            ExecutionTimelineSnapshot(phase: .toolRunning, statusLabel: "调用工具 \(call.name)…", elapsedSeconds: elapsed, stepCount: turnToolRecords.count + 1, activeSteps: turnToolRecords),
                            for: convId
                        )

                        let normalizedCallName = call.name.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
                        let result: (output: String, deliveredFile: DeliveredFile?, deliveredPlaces: [PlaceCardItem], succeeded: Bool)
                        if turnToolRecords.count >= maxTotalToolCalls {
                            // Keep OpenAI/Anthropic wire protocol 100% valid by returning a toolResult for every toolCallId,
                            // while stopping runaway 100+ tool-call loops so the next iteration immediately synthesizes the answer.
                            result = (
                                "已达到本轮最大工具调用次数上限（\(maxTotalToolCalls) 次），请停止检索并立即基于已获取信息输出完整回答。",
                                nil,
                                [],
                                true
                            )
                        } else if normalizedCallName == "search_places" && !allowPlaceSearchForTurn {
                            result = (
                                "error: 当前对话未开启或已明确禁止调用地图工具，请改用 web_search 联网搜索或直接回答，不要再次调用 search_places。",
                                nil,
                                [],
                                false
                            )
                        } else if normalizedCallName == "search_places" && placeSearchCallsInTurn >= 1 {
                            result = (
                                "error: 本轮已调用过一次地点检索，请直接使用已有地点结果总结回答，不要重复调用 search_places。",
                                nil,
                                [],
                                false
                            )
                        } else {
                            if normalizedCallName == "search_places" {
                                placeSearchCallsInTurn += 1
                            }
                            result = await executeAgentTool(
                                call: call,
                                permission: convPermissionMode,
                                allowWrite: allowWrite,
                                allowNetwork: allowNetwork,
                                allowImage: multimodalSettings.image.isConfigured,
                                allowMusic: multimodalSettings.music.isConfigured,
                                allowVideo: multimodalSettings.video.isConfigured,
                                convId: convId,
                                workspaceTarget: .explicit(convBoundFolderId)
                            )
                        }
                        let durationMs = max(1, Int(Date().timeIntervalSince(toolStart) * 1000))
                        let rec = ToolCallRecord(
                            id: call.id,
                            name: call.name,
                            arguments: String(call.arguments.prefix(500)),
                            output: String(result.output.prefix(result.succeeded ? 600 : 1200)),
                            succeeded: result.succeeded,
                            durationMs: durationMs
                        )
                        turnToolRecords.append(rec)
                        var convSteps = conversationStepHistory[convId] ?? []
                        convSteps.insert(rec, at: 0)
                        conversationStepHistory[convId] = convSteps
                        if let file = result.deliveredFile {
                            turnDeliveredFiles.append(file)
                        }
                        updateAssistantMessage(convId: convId, messageId: assistantId) { msg in
                            msg.toolCalls.append(rec)
                            if let file = result.deliveredFile, !msg.deliveredFiles.contains(where: { $0.relativePath == file.relativePath }) {
                                msg.deliveredFiles.append(file)
                            }
                            if !result.deliveredPlaces.isEmpty {
                                for p in result.deliveredPlaces where !msg.deliveredPlaces.contains(where: { $0.name == p.name }) {
                                    msg.deliveredPlaces.append(p)
                                }
                            }
                        }
                        extraTurns.append(.toolResult(toolCallId: call.id, name: call.name, content: result.output))
                    }
                }

                guard !Task.isCancelled, activeStreamTokensByConv[convId] == streamToken else {
                    return
                }

                let duration = Date().timeIntervalSince(startDate)
                let finalAssistantContent = conversations.first(where: { $0.id == convId })?.messages.first(where: { $0.id == assistantId })?.content ?? ""
                let extractedFiles: [DeliveredFile] = liveVoiceMode ? [] : await extractDeliverablesRespectingPermission(
                    from: finalAssistantContent,
                    messageId: assistantId,
                    existingDeliveredNames: Set(turnDeliveredFiles.map(\.name)),
                    convId: convId,
                    boundFolderId: convBoundFolderId,
                    permission: convPermissionMode
                )
                let wantsWorkspaceImageSave = allowWrite && (convTaskMode != .chat || convBoundFolderId != nil)
                var finalSaveImagesToWorkspace = wantsWorkspaceImageSave
                if !liveVoiceMode && wantsWorkspaceImageSave {
                    let mdImages = LocalDeliveryExtractor.extractMarkdownImageURLs(from: finalAssistantContent)
                    if !mdImages.isEmpty {
                        if convPermissionMode == .readOnly {
                            finalSaveImagesToWorkspace = false
                        } else if convPermissionMode == .ask {
                            let wsName = boundWorkspaceDisplay(for: convBoundFolderId)?.name ?? t("默认沙箱工作区")
                            let req = LocalToolApprovalRequest(
                                toolName: "write_file",
                                title: t("请求保存图片到本地工作区"),
                                summary: "检测到回复包含 \(mdImages.count) 张图片，是否允许写入工作区？",
                                detail: mdImages.prefix(3).map { $0.alt.isEmpty ? "图片文件" : $0.alt }.joined(separator: "、"),
                                targetPath: "\(mdImages.count) 张图片",
                                workspaceName: wsName,
                                kind: .saveMedia,
                                isHighRisk: false
                            )
                            finalSaveImagesToWorkspace = await presentLocalApprovalRequest(req, for: convId)
                            if !finalSaveImagesToWorkspace {
                                showToast(t("已拒绝写入图片到工作区"))
                            }
                        }
                    }
                }
                let markdownImageFiles: [DeliveredFile] = liveVoiceMode ? [] : await persistMarkdownImagesToWorkspace(
                    markdown: finalAssistantContent,
                    allowRemoteImages: convPermissionMode != .readOnly,
                    saveToBoundWorkspace: finalSaveImagesToWorkspace,
                    workspaceTarget: .explicit(convBoundFolderId)
                )
                guard !Task.isCancelled, activeStreamTokensByConv[convId] == streamToken else {
                    return
                }
                updateAssistantMessage(convId: convId, messageId: assistantId) { msg in
                    msg.durationSeconds = duration
                    for f in extractedFiles where !msg.deliveredFiles.contains(where: { $0.name == f.name }) {
                        msg.deliveredFiles.append(f)
                    }
                    for f in markdownImageFiles where !msg.deliveredFiles.contains(where: { $0.name == f.name }) {
                        msg.deliveredFiles.append(f)
                    }
                    for f in turnDeliveredFiles where !msg.deliveredFiles.contains(where: { $0.name == f.name }) {
                        msg.deliveredFiles.append(f)
                    }
                    // Never leave a completely blank assistant message silently marked completed after a turn
                    if msg.content.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                        && msg.deliveredFiles.isEmpty
                        && msg.deliveredPlaces.isEmpty
                        && msg.errorBanner == nil {
                        msg.errorBanner = "模型已完成检索/思考但未返回正文内容，请点击重试重新生成。"
                        msg.isInterrupted = true
                    }
                }
                setTimeline(
                    ExecutionTimelineSnapshot(phase: .completed, statusLabel: "已完成", elapsedSeconds: Int(duration), stepCount: turnToolRecords.count, activeSteps: turnToolRecords),
                    for: convId
                )

                if isAppInBackground {
                    postBackgroundChatNotification(convId: convId, title: "回复已完成", body: String((conversations.first(where: { $0.id == convId })?.messages.last?.content ?? "").prefix(90)))
                }
            } catch {
                // If this stream was intentionally cancelled or superseded (e.g. voice barge-in), NEVER clobber the new stream or show a cancelled error!
                guard !Task.isCancelled, activeStreamTokensByConv[convId] == streamToken else {
                    return
                }
                let duration = Date().timeIntervalSince(startDate)
                let detailedErr: String = {
                    if let u = error as? URLError {
                        return "\(u.localizedDescription) (URLError \(u.code.rawValue))"
                    }
                    return error.localizedDescription
                }()
                updateAssistantMessage(convId: convId, messageId: assistantId) { msg in
                    msg.errorBanner = detailedErr
                    msg.durationSeconds = duration
                    msg.isInterrupted = true
                }
                setTimeline(ExecutionTimelineSnapshot(phase: .failed, statusLabel: "请求失败"), for: convId)
                if isAppInBackground {
                    postBackgroundChatNotification(convId: convId, title: "回复请求失败", body: detailedErr)
                }
            }

            // Strictly guard cleanup by streamToken so a cancelled/superseded request never clears a newer active request's state!
            guard activeStreamTokensByConv[convId] == streamToken else { return }
            activeStreamTokensByConv.removeValue(forKey: convId)
            streamingConversationIds.remove(convId)
            activeStreamTasksByConv.removeValue(forKey: convId)
            streamStartDatesByConv.removeValue(forKey: convId)
            persistConversation(convId)
            try? await Task.sleep(for: .seconds(1.5))
            if activeStreamTokensByConv[convId] == nil && !streamingConversationIds.contains(convId) {
                setTimeline(.idle, for: convId)
            }

            if activeStreamTokensByConv[convId] == nil,
               var q = messageQueuesByConv[convId], !q.isEmpty {
                let next = q.removeFirst()
                messageQueuesByConv[convId] = q
                sendMessage(next.text, conversationId: convId, attachmentsOverride: next.attachments, formulasOverride: next.attachedFormulas)
            }
        }
    }

    private func extractDeliverablesRespectingPermission(
        from markdown: String,
        messageId: String,
        existingDeliveredNames: Set<String>,
        convId: String,
        boundFolderId: String?,
        permission: LocalPermissionMode
    ) async -> [DeliveredFile] {
        let detected = LocalDeliveryExtractor.detectDeliverables(from: markdown, messageId: messageId)
            .filter { !existingDeliveredNames.contains($0.fileName) }
        guard !detected.isEmpty else { return [] }

        let previewCacheBase = storageRootURL?.appendingPathComponent("Caches", isDirectory: true)
            ?? FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask).first!
        let previewCacheDir = previewCacheBase
            .appendingPathComponent("dsh-preview-deliveries", isDirectory: true)

        switch permission {
        case .readOnly:
            // Never touch the bound workspace directory in ReadOnly mode; provide ephemeral preview-only cards.
            return LocalDeliveryExtractor.writeDeliverables(detected, to: previewCacheDir)

        case .ask:
            let wsName = boundWorkspaceDisplay(for: boundFolderId)?.name ?? t("默认沙箱工作区")
            let existingNames: [String] = withBoundWorkspaceRoot(target: .explicit(boundFolderId)) { root in
                detected.map(\.fileName).filter { FileManager.default.fileExists(atPath: root.appendingPathComponent($0).path) }
            }
            let isModifying = !existingNames.isEmpty
            let namesList = detected.map(\.fileName).joined(separator: "、")
            let req = LocalToolApprovalRequest(
                toolName: "write_file",
                title: isModifying ? t("请求修改本地文件") : t("请求新增本地文件"),
                summary: isModifying
                    ? "回复包含交付代码/文档，将覆盖工作区已有文件，是否允许写入？"
                    : "回复包含 \(detected.count) 个交付文件，是否允许写入到工作区目录？",
                detail: namesList,
                targetPath: detected.count == 1 ? detected[0].fileName : "\(detected.count) 个文件（\(namesList)）",
                workspaceName: wsName,
                kind: isModifying ? .modifyFile : .createFile,
                isHighRisk: false
            )
            let approved = await presentLocalApprovalRequest(req, for: convId)
            if approved {
                return withBoundWorkspaceRoot(target: .explicit(boundFolderId)) { root in
                    LocalDeliveryExtractor.writeDeliverables(detected, to: root)
                }
            } else {
                showToast(t("已拒绝写入工作区文件"))
                return LocalDeliveryExtractor.writeDeliverables(detected, to: previewCacheDir)
            }

        case .auto, .fullAccess:
            return withBoundWorkspaceRoot(target: .explicit(boundFolderId)) { root in
                LocalDeliveryExtractor.writeDeliverables(detected, to: root)
            }
        }
    }

    func executeAgentTool(
        call: ToolCallPayload,
        permission: LocalPermissionMode,
        automation: Bool = false,
        allowWrite: Bool,
        allowNetwork: Bool,
        allowImage: Bool,
        allowMusic: Bool = false,
        allowVideo: Bool = false,
        convId: String? = nil,
        workspaceTarget: WorkspaceBindingTarget
    ) async -> (output: String, deliveredFile: DeliveredFile?, deliveredPlaces: [PlaceCardItem], succeeded: Bool) {
        let targetConvId = convId ?? activeConversation.id
        let normalizedTool = call.name.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        let isNetworkTool = ["http_get", "web_search", "search_places"].contains(normalizedTool)
        let isMutatingTool = LocalSandboxToolEngine.workspaceMutatingToolNames.contains(normalizedTool)

        var effectiveExecPermission = permission
        if automation {
            // Unattended background automations MUST fail closed strictly without interactive UI prompts.
            if sandboxEngine.isBlockedByReadOnly(toolName: normalizedTool, permission: permission)
                || (permission == .readOnly && isNetworkTool) {
                return ("error: 当前权限模式为「只读」，已拦截 \(call.name)。", nil, [], false)
            }
            if !allowWrite && isMutatingTool {
                return ("error: 当前任务未开启文件写入权限。", nil, [], false)
            }
            if !allowNetwork && isNetworkTool {
                return ("error: 当前任务未开启联网权限。", nil, [], false)
            }
            if sandboxEngine.requiresUserApproval(toolName: normalizedTool, permission: permission) {
                return ("error: 自动化任务无法执行需人工审批的操作", nil, [], false)
            }
        } else {
            // Interactive user chat: re-read live permissionMode so tapping "允许并切为自动" immediately unlocks
            // subsequent tool calls in the same turn, and ALWAYS prompt the user instead of hard-failing in ReadOnly!
            let liveMode = permissionMode
            effectiveExecPermission = liveMode
            let blockedByReadOnly = (liveMode == .readOnly)
                && (sandboxEngine.isBlockedByReadOnly(toolName: normalizedTool, permission: .readOnly) || isNetworkTool)
            let blockedByWriteFlag = (!allowWrite && liveMode == .readOnly && isMutatingTool)
            let blockedByNetFlag = (!allowNetwork && liveMode == .readOnly && isNetworkTool)
            let needsAskApproval = sandboxEngine.requiresUserApproval(toolName: normalizedTool, permission: liveMode)

            if blockedByReadOnly || blockedByWriteFlag || blockedByNetFlag || needsAskApproval {
                let approved = await requestLocalToolApproval(
                    toolName: normalizedTool,
                    arguments: call.arguments,
                    convId: targetConvId,
                    workspaceTarget: workspaceTarget
                )
                guard approved else {
                    return ("error: 用户拒绝执行工具 \(call.name)。", nil, [], false)
                }
                // User explicitly granted this invocation (or switched mode to Auto); allow LocalSandboxToolEngine to execute it.
                effectiveExecPermission = (permissionMode == .readOnly) ? .auto : permissionMode
            }
        }

        let args = (try? JSONSerialization.jsonObject(with: Data(call.arguments.utf8)) as? [String: Any]) ?? [:]
        switch call.name {
        case "search_places":
            let query = (args["query"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
            let location = (args["location"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines)
            let category = (args["category"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
            guard !query.isEmpty else {
                return ("error: query is required", nil, [], false)
            }
            // Fast MapKit-only lookup for text chat (no nested enrichWithFlashModel LLM call or web scraping hang).
            let places = await LivePlaceSearchService.shared.searchMapKitPlaces(
                query: query,
                locationQuery: location,
                fallbackCategory: category,
                maxCount: 3
            )
            if !places.isEmpty {
                let summaryLines = places.enumerated().map { idx, p in
                    "\(idx + 1). \(p.name) (\(p.category)) — \(p.address)" + (p.formattedDistance.map { " [\($0)]" } ?? "")
                }.joined(separator: "\n")
                return (
                    "Found \(places.count) places (attached as a collapsed compact bar beneath your reply):\n\(summaryLines)\nAnswer concisely using these results without calling search_places again.",
                    nil,
                    places,
                    true
                )
            }
            return ("No places matched '\(query)' via MapKit; answer concisely or use web_search instead.", nil, [], true)

        case "generate_image":
            guard allowImage else { return ("error: 尚未配置生图模型或未开启生图权限", nil, [], false) }
            let prompt = (args["prompt"] as? String) ?? ""
            let size = (args["size"] as? String) ?? "1024x1024"
            do {
                let file = try await generateImageToWorkspace(prompt: prompt, size: size, workspaceTarget: workspaceTarget)
                return ("Generated image saved to workspace: \(file.name)", file, [], true)
            } catch {
                return ("error: \(error.localizedDescription)", nil, [], false)
            }

        case "generate_music":
            guard allowMusic else { return ("error: 未开启音乐生成权限", nil, [], false) }
            let prompt = (args["prompt"] as? String) ?? ""
            let lyrics = args["lyrics"] as? String
            do {
                let file = try await generateMusicToWorkspace(prompt: prompt, lyrics: lyrics, workspaceTarget: workspaceTarget)
                return ("Generated music track saved to workspace: \(file.name)", file, [], true)
            } catch {
                return ("error: \(error.localizedDescription)", nil, [], false)
            }

        case "generate_video":
            guard allowVideo else { return ("error: 未开启视频生成权限", nil, [], false) }
            let prompt = (args["prompt"] as? String) ?? ""
            do {
                let file = try await generateVideoToWorkspace(prompt: prompt, convId: targetConvId, workspaceTarget: workspaceTarget)
                return ("Generated video saved to workspace: \(file.name)", file, [], true)
            } catch {
                return ("error: \(error.localizedDescription)", nil, [], false)
            }

        case "ios_system_action":
            guard systemToolsEnabled else { return ("error: 系统动作总开关未启用", nil, [], false) }
            let res = await executeIOSSystemAction(args: args)
            return (res.output, res.deliveredFile, [], res.succeeded)

        default:
            let res = await withBoundWorkspaceRootAsync(target: workspaceTarget) { root in
                let engine = LocalSandboxToolEngine(workspaceRoot: root)
                return await engine.executeTool(name: call.name, argumentsJSON: call.arguments, permission: effectiveExecPermission)
            }
            return (res.output, res.deliveredFile, [], res.succeeded)
        }
    }

    private func executeIOSSystemAction(args: [String: Any]) async -> (output: String, deliveredFile: DeliveredFile?, succeeded: Bool) {
        let action = (args["action"] as? String) ?? ""
        let title = (args["title"] as? String) ?? ""
        let notes = (args["notes"] as? String) ?? ""
        let isoDate = args["iso_date"] as? String

        switch action {
        case "create_calendar_event":
            let eventStore = EKEventStore()
            let granted = (try? await eventStore.requestFullAccessToEvents()) ?? false
            guard granted else { return ("error: 日历权限未授予，请在「设置 → 手机能力」开启日历权限。", nil, false) }
            let ev = EKEvent(eventStore: eventStore)
            ev.title = title.isEmpty ? "DSHarness 日程" : title
            ev.notes = notes
            let start = isoDate.flatMap { ISO8601DateFormatter().date(from: $0) } ?? Date().addingTimeInterval(3600)
            ev.startDate = start
            ev.endDate = start.addingTimeInterval(3600)
            ev.calendar = eventStore.defaultCalendarForNewEvents
            do {
                try eventStore.save(ev, span: .thisEvent)
                return ("已成功创建日历日程「\(ev.title ?? "")」", nil, true)
            } catch {
                return ("error: 创建日程失败：\(error.localizedDescription)", nil, false)
            }

        case "create_reminder":
            let eventStore = EKEventStore()
            let granted = (try? await eventStore.requestFullAccessToReminders()) ?? false
            guard granted else { return ("error: 提醒事项权限未授予，请在「设置 → 手机能力」开启提醒事项权限。", nil, false) }
            let rem = EKReminder(eventStore: eventStore)
            rem.title = title.isEmpty ? "DSHarness 提醒" : title
            rem.notes = notes
            rem.calendar = eventStore.defaultCalendarForNewReminders()
            if let due = isoDate.flatMap({ ISO8601DateFormatter().date(from: $0) }) {
                rem.dueDateComponents = Calendar.current.dateComponents([.year, .month, .day, .hour, .minute], from: due)
            }
            do {
                try eventStore.save(rem, commit: true)
                return ("已成功创建系统提醒「\(rem.title ?? "")」", nil, true)
            } catch {
                return ("error: 创建提醒失败：\(error.localizedDescription)", nil, false)
            }

        case "navigate_maps":
            #if canImport(UIKit)
            var parts = URLComponents(string: "maps://")
            parts?.queryItems = [URLQueryItem(name: "q", value: title)]
            if let url = parts?.url, await UIApplication.shared.open(url) {
                return ("已唤起 Apple 地图搜索/导航：\(title)", nil, true)
            }
            #endif
            return ("error: 无法唤起地图", nil, false)

        case "run_shortcut":
            #if canImport(UIKit)
            var parts = URLComponents(string: "shortcuts://run-shortcut")
            var items = [URLQueryItem(name: "name", value: title)]
            if !notes.isEmpty {
                items += [URLQueryItem(name: "input", value: "text"), URLQueryItem(name: "text", value: notes)]
            }
            parts?.queryItems = items
            if let url = parts?.url, await UIApplication.shared.open(url) {
                return ("已唤起快捷指令「\(title)」", nil, true)
            }
            #endif
            return ("error: 无法唤起快捷指令", nil, false)

        case "share_text":
            let payload = notes.isEmpty ? title : notes
            #if canImport(UIKit)
            if var host = UIApplication.shared.connectedScenes.compactMap({ $0 as? UIWindowScene })
                .first(where: { $0.activationState == .foregroundActive })?.keyWindow?.rootViewController {
                while let presented = host.presentedViewController { host = presented }
                let sheet = UIActivityViewController(activityItems: [payload], applicationActivities: nil)
                sheet.popoverPresentationController?.sourceView = host.view
                sheet.popoverPresentationController?.sourceRect = CGRect(x: host.view.bounds.midX, y: host.view.bounds.midY, width: 1, height: 1)
                host.present(sheet, animated: true)
                return ("已打开系统分享面板", nil, true)
            }
            UIPasteboard.general.string = payload
            showToast("没有活跃窗口，已复制到剪贴板")
            #endif
            return ("未打开分享面板，已复制到剪贴板", nil, false)

        default:
            return ("error: 不支持的系统动作 \(action)", nil, false)
        }
    }

    func postBackgroundChatNotification(convId: String, title: String, body: String) {
        guard enableSystemSideEffects, Bundle.main.bundleURL.pathExtension == "app" else { return }
        let content = UNMutableNotificationContent()
        content.title = "DSHarness Go · \(title)"
        content.body = body.isEmpty ? "点击查看完整内容" : body
        content.sound = .default
        content.userInfo = ["conversationId": convId]
        let req = UNNotificationRequest(identifier: "dsh-chat-\(UUID().uuidString)", content: content, trigger: nil)
        UNUserNotificationCenter.current().add(req)
    }

    private func updateAssistantMessage(convId: String, messageId: String, mutate: (inout ChatMessage) -> Void) {
        guard let cIdx = conversations.firstIndex(where: { $0.id == convId }),
              let mIdx = conversations[cIdx].messages.firstIndex(where: { $0.id == messageId }) else { return }
        mutate(&conversations[cIdx].messages[mIdx])
    }

}
