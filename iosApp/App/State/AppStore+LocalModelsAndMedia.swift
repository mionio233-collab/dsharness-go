import DSHarnessCore
import Foundation

extension AppStore {
    // MARK: - Local Offline Models & Multimodal

    func setLocalModelSource(_ source: ModelDownloadSource) {
        localModelSource = source
        userDefaults.set(source.rawValue, forKey: Keys.localModelSource)
    }

    func scanDownloadedLocalModels() {
        let dir = localModelsDirectoryURL()
        guard let urls = try? FileManager.default.contentsOfDirectory(at: dir, includingPropertiesForKeys: nil) else { return }
        var map: [String: URL] = [:]
        for url in urls where url.pathExtension.lowercased() == "gguf" {
            guard GGUFIntegrityValidator.hasValidGGUFHeader(at: url) else { continue }
            let name = url.lastPathComponent
            if let match = LocalModelCatalog.all.first(where: { $0.storageFileName == name || $0.fileName == name }) {
                map[match.id] = url
            } else {
                map[name] = url
            }
        }
        downloadedModelFiles = map
        if let chatId = activeLocalChatModelId, map[chatId] == nil {
            selectLocalChatModel(nil)
        }
        if let imgId = activeLocalImageModelId, map[imgId] == nil {
            selectLocalImageModel(nil)
        }
    }

    func localModelStorageSummary() -> (modelsBytes: Int64, cacheBytes: Int64, freeBytes: Int64) {
        let dir = localModelsDirectoryURL()
        let urls = (try? FileManager.default.contentsOfDirectory(at: dir, includingPropertiesForKeys: [.fileSizeKey])) ?? []
        var modelsBytes: Int64 = 0
        var cacheBytes: Int64 = 0
        for u in urls {
            let sz = Int64((try? u.resourceValues(forKeys: [.fileSizeKey]).fileSize) ?? 0)
            if u.pathExtension.lowercased() == "part" { cacheBytes += sz } else { modelsBytes += sz }
        }
        let free = Int64((try? dir.resourceValues(forKeys: [.volumeAvailableCapacityForImportantUsageKey]).volumeAvailableCapacityForImportantUsage) ?? 0)
        return (modelsBytes, cacheBytes, free)
    }

    @discardableResult
    func clearIncompleteModelCaches() -> (removed: Int, skippedActive: Int, failed: Int) {
        let dir = localModelsDirectoryURL()
        let urls = (try? FileManager.default.contentsOfDirectory(at: dir, includingPropertiesForKeys: nil)) ?? []
        // Exclude `.part` files belonging to currently active downloads so we never corrupt in-flight writes!
        var activePartNames = Set<String>()
        for modelId in activeDownloads.keys {
            if let model = LocalModelCatalog.all.first(where: { $0.id == modelId }) {
                activePartNames.insert("\(model.storageFileName).part")
            }
        }
        for modelId in downloadTasks.keys {
            if let model = LocalModelCatalog.all.first(where: { $0.id == modelId }) {
                activePartNames.insert("\(model.storageFileName).part")
            }
        }

        var removed = 0
        var skippedActive = 0
        var failed = 0
        for u in urls where u.pathExtension.lowercased() == "part" {
            if activePartNames.contains(u.lastPathComponent) {
                skippedActive += 1
                continue
            }
            do {
                try FileManager.default.removeItem(at: u)
                removed += 1
            } catch {
                failed += 1
            }
        }
        if activeDownloads.isEmpty {
        }
        if removed > 0 && failed == 0 {
            let suffix = skippedActive > 0 ? "（已跳过 \(skippedActive) 个正在下载的任务）" : ""
            showToast("已清理 \(removed) 个未完成缓存文件\(suffix)")
        } else if failed > 0 {
            showToast("已清理 \(removed) 个缓存，\(failed) 个文件清理失败")
        } else if skippedActive > 0 {
            showToast("当前有 \(skippedActive) 个下载任务正在进行，未清理活动缓存")
        } else {
            showToast("没有未完成的下载缓存")
        }
        return (removed, skippedActive, failed)
    }

    func startDownloadLocalModel(_ model: LocalCatalogModel) {
        guard activeDownloads[model.id] == nil else { return }
        let candidates = model.candidateDownloadURLs(preferred: localModelSource)
        guard !candidates.isEmpty else { return }

        downloadTasks[model.id]?.cancel()
        let token = UUID()
        downloadTokensByModelId[model.id] = token
        activeDownloads[model.id] = ModelDownloadProgress(modelId: model.id, bytesReceived: 0, totalBytes: model.sizeBytes)
        let dest = localModelsDirectoryURL().appendingPathComponent(model.storageFileName)
        let partURL = dest.appendingPathExtension("part")
        let requireGGUF = dest.pathExtension.lowercased() == "gguf"

        let task = Task.detached(priority: .utility) { [weak self] in
            guard let self else { return }
            var lastError: Error = URLError(.cannotConnectToHost)
            for (index, url) in candidates.enumerated() {
                if Task.isCancelled { return }
                do {
                    if index > 0, FileManager.default.fileExists(atPath: partURL.path) {
                        try FileManager.default.removeItem(at: partURL)
                    }
                    let result = try await ResumableChunkedFileDownloader.download(
                        from: url,
                        to: partURL,
                        expectedCatalogBytes: model.sizeBytes
                    ) { received, total in
                        let prog = ModelDownloadProgress(modelId: model.id, bytesReceived: received, totalBytes: total)
                        Task { @MainActor [weak self] in
                            guard let self, self.downloadTokensByModelId[model.id] == token else { return }
                            self.activeDownloads[model.id] = prog
                        }
                    }
                    if Task.isCancelled { return }

                    let isValid = GGUFIntegrityValidator.validateDownloadedFile(
                        at: partURL,
                        expectedTotalBytes: result.serverExpectedTotalBytes,
                        minimumCatalogBytes: model.sizeBytes,
                        requireGGUFMagic: requireGGUF
                    )
                    guard isValid else {
                        try? FileManager.default.removeItem(at: partURL)
                        throw ResumableDownloadError.integrityCheckFailed("文件头或体积异常，已清理损坏缓存")
                    }

                    // Re-verify download task is still active BEFORE touching destination model file!
                    let stillActive = await MainActor.run { self.downloadTokensByModelId[model.id] == token }
                    guard stillActive && !Task.isCancelled else { return }

                    let fm = FileManager.default
                    var destIsDir: ObjCBool = false
                    let destExists = fm.fileExists(atPath: dest.path, isDirectory: &destIsDir)
                    if destExists && destIsDir.boolValue {
                        throw SafeFileImportError.cannotReplaceDirectory(dest.lastPathComponent)
                    }
                    if destExists {
                        // Atomic same-volume replacement: old model file is NEVER deleted if replacement fails!
                        _ = try fm.replaceItemAt(
                            dest,
                            withItemAt: partURL,
                            backupItemName: nil,
                            options: .usingNewMetadataOnly
                        )
                    } else {
                        try fm.moveItem(at: partURL, to: dest)
                    }
                    await MainActor.run {
                        guard self.downloadTokensByModelId[model.id] == token else { return }
                        self.downloadTokensByModelId.removeValue(forKey: model.id)
                        self.downloadTasks.removeValue(forKey: model.id)
                        self.activeDownloads.removeValue(forKey: model.id)
                        self.downloadedModelFiles[model.id] = dest
                        if model.category == .image {
                            self.selectLocalImageModel(model.id)
                        } else {
                            self.selectLocalChatModel(model.id)
                        }
                        self.showToast("离线权重「\(model.name)」下载完成（\(model.quantization)）")
                    }
                    return
                } catch is CancellationError {
                    return
                } catch {
                    if case ResumableDownloadError.invalidContentRange = error {
                        try? FileManager.default.removeItem(at: partURL)
                    } else if case ResumableDownloadError.rangeNotSatisfiable = error {
                        try? FileManager.default.removeItem(at: partURL)
                    }
                    lastError = error
                }
            }
            await MainActor.run {
                guard self.downloadTokensByModelId[model.id] == token else { return }
                self.downloadTokensByModelId.removeValue(forKey: model.id)
                self.downloadTasks.removeValue(forKey: model.id)
                self.activeDownloads.removeValue(forKey: model.id)
                self.showToast("所有下载源均失败：\(lastError.localizedDescription)")
            }
        }
        downloadTasks[model.id] = task
    }

    /// Pauses download while preserving `.part` file for HTTP Range resume.
    func cancelDownloadLocalModel(_ modelId: String) {
        downloadTokensByModelId.removeValue(forKey: modelId)
        downloadTasks[modelId]?.cancel()
        downloadTasks.removeValue(forKey: modelId)
        activeDownloads.removeValue(forKey: modelId)
        showToast("已暂停下载（已保留 .part 断点缓存，可随时续传）")
    }

    @discardableResult
    func importLocalGGUF(url: URL, policy: SafeFileImportPolicy = .saveAsUniqueCopy) -> SafeFileImportResult? {
        let modelsDir = localModelsDirectoryURL()
        do {
            let result = try SafeFileImporter.importFile(
                from: url,
                into: modelsDir,
                policy: policy,
                validateSource: { src in
                    guard GGUFIntegrityValidator.hasValidGGUFHeader(at: src) else {
                        throw SafeFileImportError.validationFailed("文件不是有效的 GGUF 权重格式")
                    }
                },
                validateStaged: { staged in
                    guard GGUFIntegrityValidator.hasValidGGUFHeader(at: staged) else {
                        throw SafeFileImportError.validationFailed("暂存文件 GGUF 魔数校验失败")
                    }
                }
            )
            scanDownloadedLocalModels()
            let importedName = result.finalFileName
            let matchedId = LocalModelCatalog.all.first(where: { $0.storageFileName == importedName || $0.fileName == importedName })?.id ?? importedName
            selectLocalChatModel(matchedId)
            if result.wasSameFile {
                showToast("该 GGUF 模型已在本地模型目录中：\(importedName)")
            } else if result.renamedFromCollision {
                showToast("检测到同名模型，已另存并导入：\(importedName)")
            } else {
                showToast("已导入本地 GGUF 模型：\(importedName)")
            }
            return result
        } catch {
            showToast("导入失败：\(error.localizedDescription)")
            return nil
        }
    }

    /// Off-main-thread streaming import for multi-GB GGUF model files.
    @discardableResult
    func importLocalGGUFAsync(url: URL, policy: SafeFileImportPolicy = .saveAsUniqueCopy) async -> SafeFileImportResult? {
        let modelsDir = localModelsDirectoryURL()
        do {
            let result: SafeFileImportResult = try await Task.detached(priority: .userInitiated) {
                let scoped = url.startAccessingSecurityScopedResource()
                defer { if scoped { url.stopAccessingSecurityScopedResource() } }
                return try SafeFileImporter.importFile(
                    from: url,
                    into: modelsDir,
                    policy: policy,
                    validateSource: { src in
                        guard GGUFIntegrityValidator.hasValidGGUFHeader(at: src) else {
                            throw SafeFileImportError.validationFailed("文件不是有效的 GGUF 权重格式")
                        }
                    },
                    validateStaged: { staged in
                        guard GGUFIntegrityValidator.hasValidGGUFHeader(at: staged) else {
                            throw SafeFileImportError.validationFailed("暂存文件 GGUF 魔数校验失败")
                        }
                    }
                )
            }.value
            scanDownloadedLocalModels()
            let importedName = result.finalFileName
            let matchedId = LocalModelCatalog.all.first(where: { $0.storageFileName == importedName || $0.fileName == importedName })?.id ?? importedName
            selectLocalChatModel(matchedId)
            if result.wasSameFile {
                showToast("该 GGUF 模型已在本地模型目录中：\(importedName)")
            } else if result.renamedFromCollision {
                showToast("检测到同名模型，已另存并导入：\(importedName)")
            } else {
                showToast("已导入本地 GGUF 模型：\(importedName)")
            }
            return result
        } catch is CancellationError {
            return nil
        } catch {
            showToast("导入失败：\(error.localizedDescription)")
            return nil
        }
    }

    func deleteDownloadedModel(_ id: String) {
        if downloadTasks[id] != nil {
            downloadTokensByModelId.removeValue(forKey: id)
            downloadTasks[id]?.cancel()
            downloadTasks.removeValue(forKey: id)
            activeDownloads.removeValue(forKey: id)
        }
        if let url = downloadedModelFiles[id] {
            try? FileManager.default.removeItem(at: url)
        }
        downloadedModelFiles.removeValue(forKey: id)
        if activeLocalChatModelId == id { selectLocalChatModel(nil) }
        if activeLocalImageModelId == id { selectLocalImageModel(nil) }
    }

    func selectLocalChatModel(_ id: String?) {
        activeLocalChatModelId = id
        userDefaults.set(id, forKey: Keys.activeLocalChatModel)
    }

    func selectLocalImageModel(_ id: String?) {
        activeLocalImageModelId = id
        userDefaults.set(id, forKey: Keys.activeLocalImageModel)
    }

    func updateMultimodalSettings(_ next: MultimodalSettings) {
        multimodalSettings = next
        if let data = try? JSONEncoder().encode(next) {
            userDefaults.set(data, forKey: Keys.multimodalSettings)
        }
    }


    // MARK: - Multimodal Generation & Workspace Media Cache

    func loadMultimodalCustomApiKey(kind: String) -> String {
        secrets.load(account: "multimodal.custom.\(kind)") ?? ""
    }

    func saveMultimodalCustomApiKey(_ key: String, kind: String) {
        let trimmed = key.trimmingCharacters(in: .whitespacesAndNewlines)
        if trimmed.isEmpty {
            secrets.delete(account: "multimodal.custom.\(kind)")
        } else {
            try? secrets.save(secret: trimmed, account: "multimodal.custom.\(kind)")
        }
    }

    private func resolveMediaEndpoint(for cfg: MultimodalCapabilityConfig, customKind: String) throws -> (baseURL: String, apiKey: String, model: String) {
        let model = (cfg.modelId ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        guard !model.isEmpty else {
            throw ChatClientError.missingApiKey(providerName: "多模态模型名称")
        }
        switch cfg.source {
        case .apiProvider:
            let pid = cfg.providerId ?? providers.first?.id ?? ""
            guard let provider = providers.first(where: { $0.id == pid }) else {
                throw ChatClientError.missingApiKey(providerName: "多模态供应商")
            }
            let key = loadApiKey(for: provider.id)
            guard !key.isEmpty else { throw ChatClientError.missingApiKey(providerName: provider.name) }
            return (provider.baseURL, key, model)
        case .customApi:
            let url = (cfg.customBaseURL ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            let key = loadMultimodalCustomApiKey(kind: customKind)
            guard !url.isEmpty, !key.isEmpty else {
                throw ChatClientError.missingApiKey(providerName: "独立自定义多模态 API")
            }
            return (url, key, model)
        case .localModel, .unconfigured:
            throw ChatClientError.missingApiKey(providerName: "请先选择云端或独立自定义 API")
        }
    }

    func generatedImageCacheDirectoryURL() -> URL {
        privateDirectory(migrating: defaultSandboxDirectoryURL().appendingPathComponent(".generated-cache", isDirectory: true))
    }

    /// Saves image data into the currently bound workspace folder (`Download` or sandbox) and returns the saved file name.
    @discardableResult
    func saveImageDataToBoundWorkspace(_ data: Data, suggestedName: String) -> String? {
        guard !data.isEmpty else { return nil }
        let safeName = suggestedName.trimmingCharacters(in: .whitespacesAndNewlines)
            .replacingOccurrences(of: "/", with: "-")
            .replacingOccurrences(of: ":", with: "-")
        let finalName = safeName.isEmpty ? "gen-\(Int(Date().timeIntervalSince1970))-\(UUID().uuidString.prefix(8)).png" : safeName
        return withBoundWorkspaceRoot { root in
            let target = root.appendingPathComponent(finalName)
            do {
                try data.write(to: target, options: .atomic)
                return finalName
            } catch {
                return nil
            }
        }
    }

    /// Downloads/decodes any Markdown images (`![alt](https://...)` or `data:image/...`) emitted by the model,
    /// stores a permanent offline copy in `.generated-cache/`, and saves them into the active bound workspace when writable.
    func persistMarkdownImagesToWorkspace(
        markdown: String,
        allowRemoteImages: Bool,
        saveToBoundWorkspace: Bool,
        workspaceTarget: WorkspaceBindingTarget
    ) async -> [DeliveredFile] {
        let items = LocalDeliveryExtractor.extractMarkdownImageURLs(from: markdown)
        guard !items.isEmpty else { return [] }
        let cacheDir = generatedImageCacheDirectoryURL()
        var saved: [DeliveredFile] = []

        for (index, item) in items.prefix(6).enumerated() {
            let cacheName = LocalDeliveryExtractor.imageCacheFileName(for: item.urlString)
            let cacheURL = cacheDir.appendingPathComponent(cacheName)
            var imageData: Data?

            if let cached = try? Data(contentsOf: cacheURL), !cached.isEmpty {
                imageData = cached
            } else if item.urlString.hasPrefix("data:image/"),
                      let comma = item.urlString.firstIndex(of: ",") {
                let b64 = String(item.urlString[item.urlString.index(after: comma)...])
                imageData = Data(base64Encoded: b64, options: .ignoreUnknownCharacters)
            } else if allowRemoteImages, permissionMode != .readOnly, let remoteURL = URL(string: item.urlString),
                      (remoteURL.scheme == "https" || remoteURL.scheme == "http") {
                var req = URLRequest(url: remoteURL)
                req.timeoutInterval = 30
                do {
                    imageData = try await BoundedHTTP.read(req, limit: 15 * 1024 * 1024, image: true).0
                } catch {
                    if Task.isCancelled { break }
                    continue
                }
            }

            guard let data = imageData, !data.isEmpty else { continue }
            try? data.write(to: cacheURL, options: .atomic)

            let ext = cacheURL.pathExtension.isEmpty ? "png" : cacheURL.pathExtension
            let workspaceName = "gen-\(Int(Date().timeIntervalSince1970))-\(index + 1).\(ext)"
            if saveToBoundWorkspace && permissionMode != .readOnly {
                let deliveredURL: URL? = withBoundWorkspaceRoot(target: workspaceTarget) { root in
                    let target = root.appendingPathComponent(workspaceName)
                    if (try? data.write(to: target, options: .atomic)) != nil {
                        return target
                    }
                    return nil
                }
                if let deliveredURL {
                    let storedLoc = SandboxPathResolver.makeRelativeIfInSandbox(deliveredURL.path)
                    let finalURLString = storedLoc == deliveredURL.path ? deliveredURL.absoluteString : storedLoc
                    saved.append(DeliveredFile(
                        name: workspaceName,
                        relativePath: workspaceName,
                        sizeBytes: Int64(data.count),
                        kind: .image,
                        localURLString: finalURLString
                    ))
                    continue
                }
            }
            let relCache = SandboxPathResolver.makeRelativeIfInSandbox(cacheURL.path)
            saved.append(DeliveredFile(
                name: workspaceName,
                relativePath: workspaceName,
                sizeBytes: Int64(data.count),
                kind: .image,
                localURLString: relCache
            ))
        }
        return saved
    }

    func generateImageToWorkspace(prompt: String, size: String = "1024x1024", workspaceTarget: WorkspaceBindingTarget? = nil) async throws -> DeliveredFile {
        // Capture explicit target folder BEFORE awaiting network so switching conversations mid-generation never writes into another session's folder!
        let pinnedTarget: WorkspaceBindingTarget = workspaceTarget ?? .explicit(activeConversation.boundFolderId)
        let ep = try resolveMediaEndpoint(for: multimodalSettings.image, customKind: "image")
        let data = try await mediaClient.generateImage(baseURL: ep.baseURL, apiKey: ep.apiKey, model: ep.model, prompt: prompt, size: size)
        let name = "gen-\(Int(Date().timeIntervalSince1970))-\(UUID().uuidString.prefix(8)).png"
        let dest: URL = try withBoundWorkspaceRoot(target: pinnedTarget) { root in
            let target = root.appendingPathComponent(name)
            try data.write(to: target, options: .atomic)
            return target
        }
        return DeliveredFile(name: name, relativePath: name, sizeBytes: Int64(data.count), kind: .image, localURLString: dest.absoluteString)
    }

    func generateMusicToWorkspace(prompt: String, lyrics: String? = nil, workspaceTarget: WorkspaceBindingTarget? = nil) async throws -> DeliveredFile {
        let pinnedTarget: WorkspaceBindingTarget = workspaceTarget ?? .explicit(activeConversation.boundFolderId)
        let ep = try resolveMediaEndpoint(for: multimodalSettings.music, customKind: "music")
        let res = try await mediaClient.generateMusic(baseURL: ep.baseURL, apiKey: ep.apiKey, model: ep.model, prompt: prompt, lyrics: lyrics)
        let name = "music-\(Int(Date().timeIntervalSince1970))-\(UUID().uuidString.prefix(8)).\(res.ext)"
        let dest: URL = try withBoundWorkspaceRoot(target: pinnedTarget) { root in
            let target = root.appendingPathComponent(name)
            try res.data.write(to: target, options: .atomic)
            return target
        }
        return DeliveredFile(name: name, relativePath: name, sizeBytes: Int64(res.data.count), kind: .audio, localURLString: dest.absoluteString)
    }

    func generateVideoToWorkspace(prompt: String, convId: String? = nil, workspaceTarget: WorkspaceBindingTarget? = nil) async throws -> DeliveredFile {
        let targetConvId = convId ?? activeConversation.id
        let pinnedTarget: WorkspaceBindingTarget = workspaceTarget ?? .explicit(conversations.first(where: { $0.id == targetConvId })?.boundFolderId)
        let ep = try resolveMediaEndpoint(for: multimodalSettings.video, customKind: "video")
        let res = try await mediaClient.generateVideo(baseURL: ep.baseURL, apiKey: ep.apiKey, model: ep.model, prompt: prompt, protocolStyle: multimodalSettings.video.mediaProtocol) { [weak self] msg in
            Task { @MainActor in
                self?.setTimeline(ExecutionTimelineSnapshot(phase: .toolRunning, statusLabel: msg), for: targetConvId)
            }
        }
        let name = "video-\(Int(Date().timeIntervalSince1970))-\(UUID().uuidString.prefix(8)).\(res.ext)"
        let dest: URL = try withBoundWorkspaceRoot(target: pinnedTarget) { root in
            let target = root.appendingPathComponent(name)
            try res.data.write(to: target, options: .atomic)
            return target
        }
        return DeliveredFile(name: name, relativePath: name, sizeBytes: Int64(res.data.count), kind: .video, localURLString: dest.absoluteString)
    }

}
