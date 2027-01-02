import Contacts
import Network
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

    func presentLocalApprovalRequest(_ req: LocalToolApprovalRequest, for convId: String) async -> Bool {
        guard !Task.isCancelled else { return false }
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

    private func nativeApprovalRequest(
        toolName: String, arguments: String, request: ParsedNativeToolArgs
    ) -> LocalToolApprovalRequest {
        let summary: String
        switch request {
        case let .places(query, location, _):
            let detailText = location.map { "\($0) · \(query)" } ?? query
            return LocalToolApprovalRequest(
                toolName: toolName,
                title: t("请求检索地点"),
                summary: location == nil && nativeCapabilitySettings.locationPrivacy == .precise
                    ? t("允许使用精确位置检索附近地点，并将地点名称、分类和地址发送给当前模型吗？")
                    : t("本机 Agent 请求检索地点与位置信息，是否允许？"),
                detail: detailText,
                targetPath: nil,
                workspaceName: nil,
                kind: .network,
                isHighRisk: false
            )

        case let .action(action, title, _, _):
            return LocalToolApprovalRequest(
                toolName: toolName,
                title: t("请求调用手机系统能力"),
                summary: String(format: t("将执行 iOS 系统操作（%@）。"), action.rawValue),
                detail: title,
                targetPath: nil,
                workspaceName: nil,
                kind: .systemAction,
                isHighRisk: true
            )

        case .location: summary = t("允许将精确位置（含经纬度和街道）发送给当前模型吗？")
        case .events: summary = t("允许读取日历并将最多 20 条日程发送给当前模型吗？")
        case .reminders: summary = t("允许读取提醒事项并将最多 30 条结果发送给当前模型吗？")
        case .contacts: summary = t("允许按姓名搜索通讯录，并将最多 10 条联系人摘要发送给当前模型吗？")
        case .readClipboard: summary = t("允许将剪贴板中的文本发送给当前模型吗？")
        case .writeClipboard: summary = t("允许替换剪贴板中的文本吗？")
        case .weather: summary = t("允许联网查询天气吗？未指定城市时会使用定位。")
        case .status: summary = t("请求调用手机系统能力")
        }
        return LocalToolApprovalRequest(
            toolName: toolName, title: t("请求调用手机系统能力"), summary: summary,
            detail: arguments == "{}" ? "" : String(arguments.prefix(240)), targetPath: nil, workspaceName: nil,
            kind: toolName == NativeTool.weather.rawValue ? .network : .systemAction, isHighRisk: false
        )
    }

    private func buildLocalToolApprovalRequest(
        toolName: String,
        arguments: String,
        native: ParsedNativeToolArgs?,
        workspaceTarget: WorkspaceBindingTarget
    ) -> LocalToolApprovalRequest {
        if let native {
            return nativeApprovalRequest(toolName: toolName, arguments: arguments, request: native)
        }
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

    func sendLiveVoicePrompt(
        _ rawText: String,
        detectedLanguage: LiveDetectedLanguage? = nil,
        isUserLockedReplyLanguage: Bool = false,
        flexibleLanguageTurn: Bool = false,
        mergingUserId: String? = nil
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
            mergingUserId: mergingUserId,
            liveTurnLanguage: targetLang,
            liveLanguageUserLocked: isUserLockedReplyLanguage
        )
    }

    func sendMessage(
        _ text: String,
        conversationId: String? = nil,
        attachmentsOverride: [ChatAttachment]? = nil,
        formulasOverride: [AttachedFormula]? = nil,
        liveVoiceMode: Bool = false,
        mergingUserId: String? = nil,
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
        let convTaskMode = liveVoiceMode ? .phone : conversations[convIndex].taskMode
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
        if let mergingUserId, let userIndex = conversations[convIndex].messages.dropLast().indices.last,
           conversations[convIndex].messages[userIndex].id == mergingUserId {
            // 同步替换还未播出的回复，保留用户消息 ID 与时间。
            conversations[convIndex].messages.removeLast()
            conversations[convIndex].messages[userIndex].content = text
        } else {
            conversations[convIndex].messages.append(
                ChatMessage(role: .user, content: text, attachments: attached, attachedFormulas: formulas)
            )
        }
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
        // 任务范围固定，范围内的操作再按执行时的权限决定是否审批。
        let allowWrite = convTaskMode != .chat
        let allowNetwork = !liveVoiceMode || nativeCapabilitySettings.locationAndWeather
        let allowNavigation = !LivePlaceQueryDetector.isMapToolExplicitlyDisallowed(in: text)
        let placeSearchRequested = allowNavigation && (liveVoiceMode || LivePlaceQueryDetector.shouldEnablePlaceSearchTool(for: text))
        var allowPlaceSearchForTurn: Bool { placeSearchRequested && nativeCapabilitySettings.locationAndWeather }
        let hasBoundWorkspace: Bool
        let effectiveEffort: ReasoningEffort
        let effectiveFastBoost: Bool
        let maxTokensOverride: Int?

        if liveVoiceMode {
            systemPrompt = liveVoiceSettings.buildLiveVoiceSystemPrompt(
                turnLanguage: liveTurnLanguage,
                isUserLocked: liveLanguageUserLocked
            ) + "\nUse only the provided native tools as needed for location, weather, places, calendar, reminders, contacts, device status, clipboard or system actions. Use device location only on request."
            hasBoundWorkspace = false
            effectiveEffort = .off
            effectiveFastBoost = true
            // 默认仍按语音提示词简短回答，为用户明确要求的详答预留空间。
            maxTokensOverride = 1024
        } else {
            let bound = boundWorkspaceDisplay(for: convBoundFolderId)
            hasBoundWorkspace = bound != nil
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
                "You are DSHarness Go on iOS (task mode: \(convTaskMode.label), permission: \(convPermissionMode.labelZh), \(boundDesc)). Current local date & time: \(currentLocalTimeStr). Answer concisely in the user's language. When tools are provided and helpful (searching the web with `web_search`, reading specific web pages with `http_get`, creating Office documents, reading/writing workspace files, generating media, or using available native tools), call them only as needed. Use device location only on request. For company research, news, facts, documentation, products, people, or any online information query, use `web_search` (and `http_get` if you need details from a specific URL).\(placeGuidance) Whenever the user asks for a Word document (.docx), PowerPoint presentation (.pptx), or Excel spreadsheet (.xlsx), ALWAYS call `create_office_document` directly so the user receives a real downloadable, in-app previewable Office file card (never claim you cannot create Word/PPT/Excel files or ask the user to manually copy HTML). The root path \"\" in list_files/read_file/search_files/write_file ALREADY points directly to this bound workspace folder (pass relative filenames like \"notes.txt\", not \"\(bound?.name ?? "workspace")/notes.txt\"). When creating interactive HTML/SVG/CSV deliverables without write_file, provide a self-contained fenced block."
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

                // 用完工具额度后保留一轮无工具总结。
                let maxToolRounds = liveVoiceMode ? 4 : 12
                let maxTotalToolCalls = liveVoiceMode ? 8 : 24
                var recordedLiveTTFT = false
                var placeSearchCallsInTurn = 0
                var didContinuationRetry = false
                var hasFinalText = false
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

                    // 降级只在当前轮生效，断网重试沿用已降级的请求。
                    var omitTools = isFinalSynthesisRound
                    var attempt = 0
                    let maxTransientRetries = liveVoiceMode ? 1 : 2
                    var needsContinuationRound = false

                    while true {
                        var capabilities = nativeCapabilitySettings
                        if liveVoiceMode && permissionMode == .readOnly {
                            capabilities.contacts = false
                            capabilities.clipboard = false
                            capabilities.calendarAndReminders = false
                            capabilities.systemActions = false
                            if capabilities.locationPrivacy == .precise { capabilities.locationPrivacy = .off }
                        }
                        let attemptToolsPayloadData: Data? = omitTools ? nil : LocalSandboxToolEngine.toolsSchemaData(
                            taskMode: convTaskMode,
                            allowWrite: allowWrite,
                            allowNetwork: allowNetwork,
                            allowImage: multimodalSettings.image.isConfigured,
                            allowMusic: multimodalSettings.music.isConfigured,
                            allowVideo: multimodalSettings.video.isConfigured,
                            allowSystemActions: systemToolsEnabled,
                            hasBoundWorkspace: hasBoundWorkspace,
                            allowOfficeDocuments: !liveVoiceMode && allowWrite,
                            allowPlaceSearch: allowPlaceSearchForTurn,
                            allowWebSearch: !liveVoiceMode,
                            allowNavigation: allowNavigation,
                            nativeCapabilities: capabilities
                        )
                        do {
                            let stream = await chatClient.streamCompletion(
                                provider: provider,
                                apiKey: apiKey,
                                messages: history,
                                extraToolTurns: extraTurns,
                                toolsJSONData: attemptToolsPayloadData,
                                systemPrompt: effectiveSystemPrompt,
                                effort: effectiveEffort,
                                fastBoost: effectiveFastBoost,
                                maxTokensOverride: maxTokensOverride,
                                requireExplicitEnd: liveVoiceMode,
                                liveVoiceMode: liveVoiceMode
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
                                  activeStreamTokensByConv[convId] == streamToken else { throw error }
                            if liveVoiceMode, roundIdx == 0, extraTurns.isEmpty,
                               roundContent.isEmpty, roundTools.isEmpty, attemptToolsPayloadData != nil,
                               OpenAIChatClient.isToolUnsupportedError(error) {
                                omitTools = true
                                pendingReasoningBuf = ""
                                roundReasoning = ""
                                updateAssistantMessage(convId: convId, messageId: assistantId) {
                                    $0.reasoning = roundBaseReasoning.isEmpty ? nil : roundBaseReasoning
                                }
                                showToast(t("当前模型不支持工具，已改用普通对话"))
                                continue
                            }
                            guard OpenAIChatClient.isTransientNetworkDrop(error) else { throw error }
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

                    if Task.isCancelled || activeStreamTokensByConv[convId] != streamToken { break }
                    if roundTools.isEmpty || omitTools {
                        hasFinalText = !roundContent.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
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
                        let result: AgentToolResult
                        if turnToolRecords.count >= maxTotalToolCalls {
                            // Keep OpenAI/Anthropic wire protocol 100% valid by returning a toolResult for every toolCallId,
                            // while stopping runaway 100+ tool-call loops so the next iteration immediately synthesizes the answer.
                            result = (
                                "error: 已达到本轮最大工具调用次数上限（\(maxTotalToolCalls) 次），未执行该操作。请立即基于已获取信息输出完整回答。",
                                nil,
                                [],
                                nil,
                                false
                            )
                        } else if liveVoiceMode && NativeTool(rawValue: normalizedCallName) == nil {
                            result = ("error: 当前语音会话未提供该工具。", nil, [], nil, false)
                        } else if normalizedCallName == "search_places" && !allowPlaceSearchForTurn {
                            result = (
                                "error: 当前对话未开启或已明确禁止调用地图工具，请改用 web_search 联网搜索或直接回答，不要再次调用 search_places。",
                                nil,
                                [],
                                nil,
                                false
                            )
                        } else if normalizedCallName == "search_places" && placeSearchCallsInTurn >= 1 {
                            result = (
                                "error: 本轮已调用过一次地点检索，请直接使用已有地点结果总结回答，不要重复调用 search_places。",
                                nil,
                                [],
                                nil,
                                false
                            )
                        } else {
                            if normalizedCallName == "search_places" {
                                placeSearchCallsInTurn += 1
                            }
                            result = await executeAgentTool(
                                call: call,
                                permission: convPermissionMode,
                                taskMode: convTaskMode,
                                allowNavigation: allowNavigation,
                                allowWrite: allowWrite,
                                allowNetwork: allowNetwork,
                                allowImage: multimodalSettings.image.isConfigured,
                                allowMusic: multimodalSettings.music.isConfigured,
                                allowVideo: multimodalSettings.video.isConfigured,
                                convId: convId,
                                replyId: assistantId,
                                workspaceTarget: .explicit(convBoundFolderId)
                            )
                        }
                        if Task.isCancelled || activeStreamTokensByConv[convId] != streamToken { break }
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
                            if let card = result.weatherCard { msg.weatherCard = card }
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
                    permission: allowWrite ? permissionMode : .readOnly
                )
                var finalSaveImagesToWorkspace = !liveVoiceMode && allowWrite && permissionMode != .readOnly
                if finalSaveImagesToWorkspace && permissionMode == .ask {
                    let mdImages = LocalDeliveryExtractor.extractMarkdownImageURLs(from: finalAssistantContent)
                    if !mdImages.isEmpty {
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
                let markdownImageFiles: [DeliveredFile] = liveVoiceMode ? [] : await persistMarkdownImagesToWorkspace(
                    markdown: finalAssistantContent,
                    allowRemoteImages: allowNetwork && permissionMode != .readOnly,
                    saveToBoundWorkspace: finalSaveImagesToWorkspace,
                    workspaceTarget: .explicit(convBoundFolderId)
                )
                guard !Task.isCancelled, activeStreamTokensByConv[convId] == streamToken else {
                    return
                }
                var missingResult = false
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
                    missingResult = !hasFinalText && msg.deliveredFiles.isEmpty && msg.deliveredPlaces.isEmpty && msg.weatherCard == nil
                }
                if missingResult { throw emptyReplyError }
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
                    if case ChatClientError.contentFiltered = error { return t("服务商因内容过滤停止了回复") }
                    if case ChatClientError.outputLimit = error { return t("回复已达到输出上限，可要求继续") }
                    if case ChatClientError.incompleteStream = error { return t("回复中途断开，已保留收到的内容") }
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

    var emptyReplyError: NSError {
        NSError(domain: "DSHChat", code: 1, userInfo: [NSLocalizedDescriptionKey: t("模型未返回正文或可用结果，请重试。")])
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

    typealias AgentToolResult = (output: String, deliveredFile: DeliveredFile?, deliveredPlaces: [PlaceCardItem],
                                 weatherCard: LiveWeatherCardSnapshot?, succeeded: Bool)

    func executeAgentTool(
        call: ToolCallPayload,
        permission: LocalPermissionMode,
        taskMode: ChatTaskMode = .smart,
        allowNavigation: Bool = true,
        automation: Bool = false,
        allowWrite: Bool,
        allowNetwork: Bool,
        allowImage: Bool,
        allowMusic: Bool = false,
        allowVideo: Bool = false,
        convId: String? = nil,
        replyId: String? = nil,
        workspaceTarget: WorkspaceBindingTarget
    ) async -> AgentToolResult {
        let targetConvId = convId ?? activeConversation.id
        let normalizedTool = call.name.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        let isNetworkTool = ["http_get", "web_search", "search_places", "get_weather"].contains(normalizedTool)
        let isMutatingTool = LocalSandboxToolEngine.workspaceMutatingToolNames.contains(normalizedTool)

        let settings = nativeCapabilitySettings
        let request: ParsedNativeToolArgs?
        var locationPrivacy = settings.locationPrivacy
        if let native = NativeTool(rawValue: normalizedTool) {
            guard !automation || native == .places else {
                return ("error: 后台任务不允许调用此手机能力。", nil, [], nil, false)
            }
            do {
                request = try ParsedNativeToolArgs(tool: native, json: call.arguments)
            } catch {
                return ("error: " + error.localizedDescription, nil, [], nil, false)
            }
            if case .places(_, let location, _)? = request {
                if location != nil {
                    // 指定地区不读取设备位置。
                    locationPrivacy = .off
                } else if !settings.allowsDeviceLocation {
                    return ("error: 当前未开启定位，请先开启定位能力或在参数中指定城市或地区名称。", nil, [], nil, false)
                } else if automation && locationPrivacy == .precise {
                    return ("error: 后台任务不允许读取精确位置。", nil, [], nil, false)
                }
            }
            guard settings.allows(native, mode: taskMode, allowWrite: allowWrite) else {
                return ("error: 当前任务未开放该工具，或手机能力、定位权限已关闭。", nil, [], nil, false)
            }
            if sandboxEngine.isBlockedByReadOnly(toolName: normalizedTool, permission: permissionMode, locationPrivacy: locationPrivacy) {
                return ("error: 只读模式禁止隐私读取和系统变更。", nil, [], nil, false)
            }
            if case .weather(nil, _)? = request, !settings.allowsDeviceLocation {
                return ("error: 定位已关闭，请指定城市。", nil, [], nil, false)
            }
            if case let .action(action, _, _, _)? = request,
               !settings.enabledActions(allowNavigation: allowNavigation).contains(action) {
                return ("error: 当前系统动作未启用或本轮禁止使用地图。", nil, [], nil, false)
            }
        } else {
            request = nil
        }
        if !allowWrite && isMutatingTool {
            return ("error: 当前任务未开启文件写入权限。", nil, [], nil, false)
        }
        if !allowNetwork && isNetworkTool {
            return ("error: 当前任务未开启联网权限。", nil, [], nil, false)
        }
        var effectiveExecPermission = permission
        if automation {
            // Unattended background automations MUST fail closed strictly without interactive UI prompts.
            if sandboxEngine.isBlockedByReadOnly(toolName: normalizedTool, permission: permission, locationPrivacy: locationPrivacy)
                || (permission == .readOnly && isNetworkTool) {
                return ("error: 当前权限模式为「只读」，已拦截 \(call.name)。", nil, [], nil, false)
            }
            if sandboxEngine.requiresUserApproval(toolName: normalizedTool, permission: permission, locationPrivacy: locationPrivacy) {
                return ("error: 自动化任务无法执行需人工审批的操作", nil, [], nil, false)
            }
        } else {
            // Interactive user chat: re-read live permissionMode so tapping "允许并切为自动" immediately unlocks
            // subsequent tool calls in the same turn.
            let liveMode = permissionMode
            effectiveExecPermission = liveMode
            let blockedByReadOnly = (liveMode == .readOnly)
                && (sandboxEngine.isBlockedByReadOnly(toolName: normalizedTool, permission: .readOnly, locationPrivacy: locationPrivacy) || isNetworkTool)
            let needsAskApproval = sandboxEngine.requiresUserApproval(toolName: normalizedTool, permission: liveMode, locationPrivacy: locationPrivacy)

            if blockedByReadOnly || needsAskApproval {
                var approval = buildLocalToolApprovalRequest(
                    toolName: normalizedTool,
                    arguments: call.arguments,
                    native: request,
                    workspaceTarget: workspaceTarget
                )
                approval.replyId = replyId
                guard await presentLocalApprovalRequest(approval, for: targetConvId) else {
                    return ("error: 用户拒绝执行工具 \(call.name)。", nil, [], nil, false)
                }
                // User explicitly granted this invocation (or switched mode to Auto); allow LocalSandboxToolEngine to execute it.
                if request != nil && (settings != nativeCapabilitySettings ||
                    sandboxEngine.isBlockedByReadOnly(toolName: normalizedTool, permission: permissionMode, locationPrivacy: locationPrivacy)) {
                    return ("error: 审批期间手机能力或权限已变更。", nil, [], nil, false)
                }
                effectiveExecPermission = (permissionMode == .readOnly) ? .auto : permissionMode
            }
        }

        if let request {
            return await executeNativeTool(request)
        }
        let args = (try? JSONSerialization.jsonObject(with: Data(call.arguments.utf8)) as? [String: Any]) ?? [:]
        switch call.name {
        case "generate_image":
            guard allowImage else { return ("error: 尚未配置生图模型或未开启生图权限", nil, [], nil, false) }
            let prompt = (args["prompt"] as? String) ?? ""
            let size = (args["size"] as? String) ?? "1024x1024"
            do {
                let file = try await generateImageToWorkspace(prompt: prompt, size: size, workspaceTarget: workspaceTarget)
                return ("Generated image saved to workspace: \(file.name)", file, [], nil, true)
            } catch {
                return ("error: \(error.localizedDescription)", nil, [], nil, false)
            }

        case "generate_music":
            guard allowMusic else { return ("error: 未开启音乐生成权限", nil, [], nil, false) }
            let prompt = (args["prompt"] as? String) ?? ""
            let lyrics = args["lyrics"] as? String
            do {
                let file = try await generateMusicToWorkspace(prompt: prompt, lyrics: lyrics, workspaceTarget: workspaceTarget)
                return ("Generated music track saved to workspace: \(file.name)", file, [], nil, true)
            } catch {
                return ("error: \(error.localizedDescription)", nil, [], nil, false)
            }

        case "generate_video":
            guard allowVideo else { return ("error: 未开启视频生成权限", nil, [], nil, false) }
            let prompt = (args["prompt"] as? String) ?? ""
            do {
                let file = try await generateVideoToWorkspace(prompt: prompt, convId: targetConvId, workspaceTarget: workspaceTarget)
                return ("Generated video saved to workspace: \(file.name)", file, [], nil, true)
            } catch {
                return ("error: \(error.localizedDescription)", nil, [], nil, false)
            }

        default:
            let res = await withBoundWorkspaceRootAsync(target: workspaceTarget) { root in
                let engine = LocalSandboxToolEngine(workspaceRoot: root)
                return await engine.executeTool(name: call.name, argumentsJSON: call.arguments, permission: effectiveExecPermission)
            }
            return (res.output, res.deliveredFile, [], nil, res.succeeded)
        }
    }

    private func executeNativeTool(_ request: ParsedNativeToolArgs) async -> AgentToolResult {
        func failure(_ message: String) -> AgentToolResult { ("error: " + message, nil, [], nil, false) }
        func success(_ text: String) -> AgentToolResult { (text, nil, [], nil, true) }
        do {
            switch request {
            case .location:
                let privacy = nativeCapabilitySettings.locationPrivacy
                guard let hint = await LivePlaceSearchService.shared.resolveCurrentDeviceLocationHint(language: languagePreference, allowDeviceLocation: { self.nativeCapabilitySettings.allowsDeviceLocation }),
                      privacy == nativeCapabilitySettings.locationPrivacy,
                      let payload = nativeCapabilitySettings.redactedLocationPayload(hint),
                      !payload.city.isEmpty || payload.latitude != nil else {
                    return failure("无法获取当前位置，请检查定位权限、定位精度和网络。")
                }
                return success(String(decoding: try JSONEncoder().encode(payload), as: UTF8.self))
            case let .weather(city, tomorrow):
                var hint: LiveWeatherService.DeviceLocationHint?
                if city == nil {
                    hint = await LivePlaceSearchService.shared.resolveCurrentDeviceLocationHint(language: languagePreference, allowDeviceLocation: { self.nativeCapabilitySettings.allowsDeviceLocation })
                    guard hint != nil else { return failure("无法定位，请授权定位或指定城市。") }
                }
                let card = try await LiveWeatherService().fetchWeather(
                    cityQuery: city, asksTomorrow: tomorrow, language: languagePreference, deviceLocation: hint
                )
                return (card.spokenSummary, nil, [], card, true)
            case .status:
                return success(await deviceStatus())
            case let .events(start, end):
                let events = EKEventStore()
                guard try await events.requestFullAccessToEvents() else { return failure("未获得日历读取权限，请在系统设置中授权。") }
                let predicate = events.predicateForEvents(withStart: start, end: end, calendars: nil)
                let rows = events.events(matching: predicate).sorted { $0.startDate < $1.startDate }.prefix(20).map {
                    "\($0.startDate.ISO8601Format()) – \($0.endDate.ISO8601Format()) \($0.title ?? "")"
                }
                return success(rows.isEmpty ? "没有匹配的日程。" : rows.joined(separator: "\n"))
            case let .reminders(includeCompleted):
                let events = EKEventStore()
                guard try await events.requestFullAccessToReminders() else { return failure("未获得提醒事项权限，请在系统设置中授权。") }
                let predicate = includeCompleted
                    ? events.predicateForReminders(in: nil)
                    : events.predicateForIncompleteReminders(withDueDateStarting: nil, ending: nil, calendars: nil)
                let rows: [String]? = await withCheckedContinuation { continuation in
                    events.fetchReminders(matching: predicate) { reminders in
                        continuation.resume(returning: reminders?.prefix(30).map {
                            let due = $0.dueDateComponents?.date?.ISO8601Format() ?? ""
                            return "\($0.isCompleted ? "已完成" : "未完成") \($0.title ?? "") \(due)"
                        })
                    }
                }
                guard let rows else { return failure("读取提醒事项失败，请检查权限。") }
                return success(rows.isEmpty ? "没有匹配的提醒事项。" : rows.joined(separator: "\n"))
            case let .contacts(query):
                let contacts = CNContactStore()
                if CNContactStore.authorizationStatus(for: .contacts) == .notDetermined {
                    _ = try await contacts.requestAccess(for: .contacts)
                }
                let access = CNContactStore.authorizationStatus(for: .contacts)
                guard access == .authorized || access == .limited else { return failure("未获得通讯录权限，请在系统设置中授权。") }
                let request = CNContactFetchRequest(keysToFetch: [
                    CNContactFormatter.descriptorForRequiredKeys(for: .fullName),
                    CNContactPhoneNumbersKey as CNKeyDescriptor, CNContactEmailAddressesKey as CNKeyDescriptor,
                ])
                request.predicate = CNContact.predicateForContacts(matchingName: query)
                var rows: [String] = []
                try contacts.enumerateContacts(with: request) { contact, stop in
                    let name = CNContactFormatter.string(from: contact, style: .fullName)
                    let phone = contact.phoneNumbers.first?.value.stringValue
                    let email = contact.emailAddresses.first?.value as String?
                    rows.append([name, phone, email].compactMap { $0 }.joined(separator: " · "))
                    if rows.count == 10 { stop.pointee = true }
                }
                return success(rows.isEmpty ? "没有匹配的联系人。" : rows.joined(separator: "\n"))
            case .readClipboard:
                guard let text = UIPasteboard.general.string else { return failure("剪贴板没有文本或未允许粘贴。") }
                return success(text)
            case let .writeClipboard(text):
                UIPasteboard.general.string = text
                return success("已写入剪贴板。")
            case let .action(action, title, notes, date):
                let result = await executeIOSSystemAction(action: action, title: title, notes: notes, isoDate: date)
                return (result.output, result.deliveredFile, [], nil, result.succeeded)
            case let .places(query, location, category):
                // Fast MapKit-only lookup for text chat (no nested enrichWithFlashModel LLM call or web scraping hang).
                let places = await LivePlaceSearchService.shared.searchMapKitPlaces(
                    query: query,
                    locationQuery: location,
                    fallbackCategory: category,
                    maxCount: 3,
                    locationPrivacy: { self.nativeCapabilitySettings.deviceLocationPrivacy }
                )
                if !places.isEmpty {
                    let summaryLines = places.enumerated().map { idx, p in
                        "\(idx + 1). \(p.name) (\(p.category)) — \(p.address)"
                    }.joined(separator: "\n")
                    return (
                        "Found \(places.count) places (attached as a collapsed compact bar beneath your reply):\n\(summaryLines)\nAnswer concisely using these results without calling search_places again.",
                        nil,
                        places,
                        nil,
                        true
                    )
                }
                return ("No places matched '\(query)' via MapKit; answer concisely or use web_search instead.", nil, [], nil, true)
            }
        } catch {
            return failure("调用手机能力失败，请检查系统权限和网络。\(error.localizedDescription)")
        }
    }

    private func deviceStatus() async -> String {
        let monitor = NWPathMonitor()
        defer { monitor.cancel() }
        var network = "离线"
        for await path in monitor {
            if path.status == .satisfied {
                if path.usesInterfaceType(.wifi) { network = "Wi-Fi" }
                else if path.usesInterfaceType(.cellular) { network = "蜂窝网络" }
                else if path.usesInterfaceType(.wiredEthernet) { network = "以太网" }
                else { network = "其他" }
            }
            break
        }
        let device = UIDevice.current
        let previous = device.isBatteryMonitoringEnabled
        device.isBatteryMonitoringEnabled = true
        defer { device.isBatteryMonitoringEnabled = previous }
        let battery = device.batteryLevel < 0 ? "未知" : "\(Int((device.batteryLevel * 100).rounded()))%"
        let charging = switch device.batteryState {
        case .charging: "充电中"
        case .full: "已充满"
        case .unplugged: "未充电"
        default: "未知"
        }
        let style = UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first?.traitCollection.userInterfaceStyle
        return "本地时间 \(Date().formatted()) · \(TimeZone.current.identifier) · 电量 \(battery) · \(charging) · \(network) · \(style == .dark ? "深色" : "浅色")"
    }

    private func executeIOSSystemAction(action: NativeSystemAction, title: String, notes: String, isoDate: Date?) async
        -> (output: String, deliveredFile: DeliveredFile?, succeeded: Bool) {
        switch action {
        case .event:
            let eventStore = EKEventStore()
            let granted = (try? await eventStore.requestFullAccessToEvents()) ?? false
            guard granted else { return ("error: 日历权限未授予，请在「设置 → 手机能力」开启日历权限。", nil, false) }
            let ev = EKEvent(eventStore: eventStore)
            ev.title = title
            ev.notes = notes
            let start = isoDate ?? Date().addingTimeInterval(3600)
            ev.startDate = start
            ev.endDate = start.addingTimeInterval(3600)
            ev.calendar = eventStore.defaultCalendarForNewEvents
            do {
                try eventStore.save(ev, span: .thisEvent)
                return ("已成功创建日历日程「\(ev.title ?? "")」", nil, true)
            } catch {
                return ("error: 创建日程失败：\(error.localizedDescription)", nil, false)
            }

        case .reminder:
            let eventStore = EKEventStore()
            let granted = (try? await eventStore.requestFullAccessToReminders()) ?? false
            guard granted else { return ("error: 提醒事项权限未授予，请在「设置 → 手机能力」开启提醒事项权限。", nil, false) }
            let rem = EKReminder(eventStore: eventStore)
            rem.title = title
            rem.notes = notes
            rem.calendar = eventStore.defaultCalendarForNewReminders()
            if let due = isoDate {
                rem.dueDateComponents = Calendar.current.dateComponents([.year, .month, .day, .hour, .minute], from: due)
            }
            do {
                try eventStore.save(rem, commit: true)
                return ("已成功创建系统提醒「\(rem.title ?? "")」", nil, true)
            } catch {
                return ("error: 创建提醒失败：\(error.localizedDescription)", nil, false)
            }

        case .navigate:
            #if canImport(UIKit)
            var parts = URLComponents(string: "maps://")
            parts?.queryItems = [URLQueryItem(name: "q", value: title)]
            if let url = parts?.url, await UIApplication.shared.open(url) {
                return ("已唤起 Apple 地图搜索/导航：\(title)", nil, true)
            }
            #endif
            return ("error: 无法唤起地图", nil, false)

        case .shortcut:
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

        case .share:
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
            #endif
            return ("error: 没有可用于分享的活跃窗口。", nil, false)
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
