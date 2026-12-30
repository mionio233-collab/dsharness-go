import Speech
import DSHarnessCore
import Foundation

extension AppStore {
    // MARK: - Live Voice, Expressive TTS, Custom Voice Cloning & Auto Flash Routing

    var rankedLiveVoiceRoutes: [LiveVoiceModelRouteCandidate] {
        LiveVoiceModelRouter.rankedCandidates(
            providers: providers,
            configuredKeyProviderIds: configuredKeyProviderIds,
            activeProviderId: activeProvider.id,
            ttftHistoryMs: liveVoiceSettings.ttftHistoryMs
        )
    }

    var resolvedLiveVoiceRoute: LiveVoiceModelRouteCandidate {
        LiveVoiceModelRouter.resolveRoute(
            providers: providers,
            configuredKeyProviderIds: configuredKeyProviderIds,
            activeProvider: activeProvider,
            settings: liveVoiceSettings
        )
    }

    func updateLiveVoiceSettings(_ next: LiveVoiceSettings) {
        NativeSpeechSpeaker.clearCloudBlock(for: next.engine)
        liveVoiceSettings = next
        if let data = try? JSONEncoder().encode(next) {
            userDefaults.set(data, forKey: Keys.liveVoiceSettings)
        }
    }

    func selectLiveVoice(_ voiceId: String) {
        var next = liveVoiceSettings
        next.selectedVoiceId = voiceId
        updateLiveVoiceSettings(next)
    }

    func recordLiveVoiceTTFT(providerId: String, modelId: String, ms: Int) {
        var next = liveVoiceSettings
        next.recordTTFT(providerId: providerId, modelId: modelId, ms: ms)
        updateLiveVoiceSettings(next)
    }

    func loadTTSApiKey(for engine: TTSEngineKind) -> String {
        guard engine != .system else { return "" }
        return secrets.load(account: "tts.engine.\(engine.rawValue)") ?? ""
    }

    func saveTTSApiKey(_ key: String, for engine: TTSEngineKind) {
        NativeSpeechSpeaker.clearCloudBlock(for: engine)
        guard engine != .system else { return }
        let trimmed = key.trimmingCharacters(in: .whitespacesAndNewlines)
        if trimmed.isEmpty {
            secrets.delete(account: "tts.engine.\(engine.rawValue)")
        } else {
            try? secrets.save(secret: trimmed, account: "tts.engine.\(engine.rawValue)")
        }
    }

    /// Consumes a one-shot device-provisioned voice config (`Application Support/DSHarnessGo/pending_voice_setup.json`),
    /// imports the API key securely into Apple Keychain, updates `liveVoiceSettings`, and immediately deletes the file.
    func applyPendingVoiceBootstrapIfNeeded() {
        #if DEBUG
        struct PendingVoiceSetup: Decodable {
            let engine: String
            let modelId: String?
            let baseURL: String?
            let apiKey: String?
        }
        guard let appSupport = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first else {
            return
        }
        let fileURL = appSupport
            .appendingPathComponent("DSHarnessGo", isDirectory: true)
            .appendingPathComponent("pending_voice_setup.json")
        guard FileManager.default.fileExists(atPath: fileURL.path) else { return }
        defer { try? FileManager.default.removeItem(at: fileURL) }
        guard let data = try? Data(contentsOf: fileURL),
              let setup = try? JSONDecoder().decode(PendingVoiceSetup.self, from: data),
              let engineKind = TTSEngineKind(rawValue: setup.engine) else {
            return
        }
        var next = liveVoiceSettings
        next.engine = engineKind
        next.modelId = setup.modelId?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        next.customBaseURL = setup.baseURL?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        next.reuseProviderId = nil
        updateLiveVoiceSettings(next)
        if let key = setup.apiKey?.trimmingCharacters(in: .whitespacesAndNewlines), !key.isEmpty {
            saveTTSApiKey(key, for: engineKind)
        }
        #endif
    }

    func resolvedTTSApiKey(for settings: LiveVoiceSettings? = nil) -> String {
        let cfg = settings ?? liveVoiceSettings
        guard cfg.engine != .system else { return "" }
        if let pid = cfg.reuseProviderId, !pid.isEmpty {
            let reused = loadApiKey(for: pid)
            if !reused.isEmpty { return reused }
        }
        return loadTTSApiKey(for: cfg.engine)
    }

    var isExpressiveTTSReady: Bool {
        let engine = liveVoiceSettings.engine
        if engine == .system { return false }
        if engine.isOnDevice {
            let available = engine == .onDeviceOmniVoice
                ? OnDeviceVoiceEngine.isOmniVoiceRuntimeAvailable
                : OnDeviceVoiceEngine.isSherpaOnnxRuntimeAvailable
            return available && resolvedOnDeviceModelDir(for: engine) != nil
        }
        let base = liveVoiceSettings.effectiveBaseURL.lowercased()
        let isSelfHosted = ExpressiveTTSClient.isLocal(base)
            || (engine == .fishAudio && !ExpressiveTTSClient.isFishCloud(base))
        return isSelfHosted || !resolvedTTSApiKey().isEmpty
    }

    // MARK: - On-Device Neural Voice Packs (Sherpa-ONNX Kokoro / ZipVoice & OmniVoice Metal GPU)

    private func voiceModelsStorageRoot() -> URL {
        let base = storageRootURL?.appendingPathComponent("AppSupport", isDirectory: true)
            ?? FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first
            ?? FileManager.default.temporaryDirectory
        var root = base.appendingPathComponent("dsh-voice-models", isDirectory: true)
        try? FileManager.default.createDirectory(at: root, withIntermediateDirectories: true)
        var resVals = URLResourceValues()
        resVals.isExcludedFromBackup = true
        try? root.setResourceValues(resVals)
        return root
    }

    func voiceModelDirectory(for packId: String) -> URL {
        voiceModelsStorageRoot().appendingPathComponent(packId, isDirectory: true)
    }

    func isVoicePackInstalled(_ packId: String) -> Bool {
        installedVoicePackIds.contains(packId)
    }

    /// Scans installed on-device voice model packs and cleans up stale `.part` files on verified packs.
    /// Strictly read-only with respect to user preferences: NEVER silently changes `liveVoiceSettings.engine`,
    /// `preferredOmniVoicePackId`, or `acceptedNonCommercialVoiceTerms` — those remain explicit user actions!
    func scanInstalledVoicePacks() {
        var ready = Set<String>()
        let fm = FileManager.default
        for pack in OnDeviceVoiceModelCatalog.allInstallable {
            let dir = voiceModelDirectory(for: pack.id)
            if pack.meetsIntegrityCheck(at: dir) {
                ready.insert(pack.id)
                // Clean up stale `.part` orphan files left over from past interrupted downloads once pack is verified complete.
                if voicePackDownloadTasks[pack.id] == nil,
                   let items = try? fm.contentsOfDirectory(at: dir, includingPropertiesForKeys: nil) {
                    for u in items where u.pathExtension.lowercased() == "part" {
                        try? fm.removeItem(at: u)
                    }
                }
            }
        }
        installedVoicePackIds = ready
    }

    /// Returns the local directory for the installed SenseVoice 5-language offline ASR pack (if present).
    var resolvedSenseVoiceModelDir: URL? {
        guard OnDeviceVoiceEngine.isSherpaOnnxRuntimeAvailable else { return nil }
        let id = OnDeviceVoiceModelCatalog.senseVoiceMultilingualASR.id
        return installedVoicePackIds.contains(id) ? voiceModelDirectory(for: id) : nil
    }

    func resolvedOnDeviceModelDir(for engine: TTSEngineKind) -> URL? {
        switch engine {
        case .onDeviceKokoro:
            let id = OnDeviceVoiceModelCatalog.kokoroZhEn.id
            return installedVoicePackIds.contains(id) ? voiceModelDirectory(for: id) : nil
        case .onDeviceZipVoice:
            let id = OnDeviceVoiceModelCatalog.zipVoiceZhEn.id
            return installedVoicePackIds.contains(id) ? voiceModelDirectory(for: id) : nil
        case .onDeviceOmniVoice:
            let pref = liveVoiceSettings.preferredOmniVoicePackId
            if installedVoicePackIds.contains(pref) { return voiceModelDirectory(for: pref) }
            if installedVoicePackIds.contains(OnDeviceVoiceModelCatalog.omniVoiceQ8.id) {
                return voiceModelDirectory(for: OnDeviceVoiceModelCatalog.omniVoiceQ8.id)
            }
            if installedVoicePackIds.contains(OnDeviceVoiceModelCatalog.omniVoiceQ4.id) {
                return voiceModelDirectory(for: OnDeviceVoiceModelCatalog.omniVoiceQ4.id)
            }
            return nil
        default:
            return nil
        }
    }

    func acceptNonCommercialVoiceTerms() {
        var next = liveVoiceSettings
        next.acceptedNonCommercialVoiceTerms = true
        updateLiveVoiceSettings(next)
    }

    func downloadVoiceModelPack(_ pack: OnDeviceVoiceModelPack) {
        if voicePackDownloadTasks[pack.id] != nil { return }
        voicePackDownloadErrors.removeValue(forKey: pack.id)
        voicePackDownloadProgress[pack.id] = 0.01
        voicePackDownloadStatus[pack.id] = t("正在准备下载…")

        let preferredSource = localModelSource
        let packDir = voiceModelDirectory(for: pack.id)

        voicePackDownloadTasks[pack.id] = Task { [weak self] in
            guard let self else { return }
            defer {
                self.voicePackDownloadTasks.removeValue(forKey: pack.id)
            }
            do {
                try FileManager.default.createDirectory(at: packDir, withIntermediateDirectories: true)
                let totalExpected = max(Int64(1), pack.files.reduce(Int64(0)) { $0 + max($1.approxBytes, 1024) })
                var completedBytes: Int64 = 0

                for (idx, file) in pack.files.enumerated() {
                    try Task.checkCancellation()
                    let destURL = packDir.appendingPathComponent(file.relativePath)
                    try FileManager.default.createDirectory(at: destURL.deletingLastPathComponent(), withIntermediateDirectories: true)

                    // Skip already downloaded valid files (supports resumable retries!)
                    if let attrs = try? FileManager.default.attributesOfItem(atPath: destURL.path),
                       let existingSize = attrs[.size] as? NSNumber,
                       existingSize.int64Value > 0,
                       (file.approxBytes == 0 || existingSize.int64Value >= Int64(Double(file.approxBytes) * 0.92)) {
                        completedBytes += max(file.approxBytes, existingSize.int64Value)
                        self.voicePackDownloadProgress[pack.id] = min(0.99, Double(completedBytes) / Double(totalExpected))
                        continue
                    }

                    // 1. Bundled Apache-2.0 lexicon resource (e.g. zipvoice-lexicon.txt)
                    if let resName = file.bundledResourceName {
                        let baseName = (resName as NSString).deletingPathExtension
                        let ext = (resName as NSString).pathExtension
                        let bundleURL = Bundle.main.url(forResource: baseName, withExtension: ext, subdirectory: "Voice")
                            ?? Bundle.main.url(forResource: baseName, withExtension: ext)
                        guard let bundleURL else {
                            throw ExpressiveTTSError.uploadFailed("未找到内置词典资源 \(resName)")
                        }
                        if FileManager.default.fileExists(atPath: destURL.path) {
                            try? FileManager.default.removeItem(at: destURL)
                        }
                        try FileManager.default.copyItem(at: bundleURL, to: destURL)
                        completedBytes += max(file.approxBytes, 1024)
                        self.voicePackDownloadProgress[pack.id] = min(0.99, Double(completedBytes) / Double(totalExpected))
                        continue
                    }

                    // 2. Remote download with automatic HF-Mirror <-> HuggingFace fallback
                    self.voicePackDownloadStatus[pack.id] = "下载中 (\(idx + 1)/\(pack.files.count)) · \(destURL.lastPathComponent)"
                    var urls: [URL] = []
                    if let primary = file.resolvedURL(source: preferredSource) { urls.append(primary) }
                    let fallbackSource: ModelDownloadSource = (preferredSource == .huggingFace) ? .hfMirror : .huggingFace
                    if let fallback = file.resolvedURL(source: fallbackSource), !urls.contains(fallback) {
                        urls.append(fallback)
                    }
                    guard !urls.isEmpty else { continue }

                    var lastErr: Error?
                    var downloaded = false
                    for remoteURL in urls {
                        try Task.checkCancellation()
                        do {
                            try await self.streamDownloadFile(
                                from: remoteURL,
                                to: destURL,
                                onBytes: { received in
                                    let combined = completedBytes + received
                                    self.voicePackDownloadProgress[pack.id] = min(0.99, Double(combined) / Double(totalExpected))
                                }
                            )
                            downloaded = true
                            break
                        } catch {
                            lastErr = error
                        }
                    }
                    guard downloaded else {
                        throw lastErr ?? URLError(.cannotLoadFromNetwork)
                    }
                    completedBytes += max(file.approxBytes, 1024)
                    self.voicePackDownloadProgress[pack.id] = min(0.99, Double(completedBytes) / Double(totalExpected))
                }

                guard pack.meetsIntegrityCheck(at: packDir) else {
                    throw ExpressiveTTSError.uploadFailed("语音模型文件完整性校验失败，请检查网络后重试")
                }

                // Scanning only refreshes installed availability; never silently alter user's chosen TTS engine or terms consent.
                self.scanInstalledVoicePacks()
                self.voicePackDownloadProgress.removeValue(forKey: pack.id)
                self.voicePackDownloadStatus.removeValue(forKey: pack.id)

                if pack.isASRPack {
                    self.showToast("已安装离线语音识别模型：\(pack.name)")
                } else {
                    if self.liveVoiceSettings.engine == .onDeviceOmniVoice, pack.engine == .onDeviceOmniVoice {
                        var next = self.liveVoiceSettings
                        next.preferredOmniVoicePackId = pack.id
                        self.updateLiveVoiceSettings(next)
                    }
                    self.showToast("已下载本机语音包：\(pack.name)，可在语音设置中选用")
                }
            } catch is CancellationError {
                self.voicePackDownloadProgress.removeValue(forKey: pack.id)
                self.voicePackDownloadStatus.removeValue(forKey: pack.id)
            } catch {
                self.voicePackDownloadProgress.removeValue(forKey: pack.id)
                self.voicePackDownloadStatus.removeValue(forKey: pack.id)
                self.voicePackDownloadErrors[pack.id] = error.localizedDescription
            }
        }
    }

    private func streamDownloadFile(
        from url: URL,
        to destURL: URL,
        onBytes: @escaping @MainActor (Int64) -> Void
    ) async throws {
        try await VoicePackNativeDownloader.download(from: url, to: destURL) { received in
            Task { @MainActor in
                onBytes(received)
            }
        }
    }

    func cancelVoicePackDownload(_ packId: String) {
        voicePackDownloadTasks[packId]?.cancel()
        voicePackDownloadTasks.removeValue(forKey: packId)
        voicePackDownloadProgress.removeValue(forKey: packId)
        voicePackDownloadStatus.removeValue(forKey: packId)
    }

    func deleteVoiceModelPack(_ packId: String) {
        cancelVoicePackDownload(packId)
        OnDeviceVoiceEngine.shared.unloadAllModels()
        let dir = voiceModelDirectory(for: packId)
        try? FileManager.default.removeItem(at: dir)
        scanInstalledVoicePacks()
        showToast(t("已删除本机语音模型包"))
    }

    private func voicesStorageRoot() -> URL {
        let docs = storageRootURL
            ?? FileManager.default.urls(for: .documentDirectory, in: .userDomainMask).first
            ?? FileManager.default.temporaryDirectory
        return privateDirectory(migrating: docs.appendingPathComponent("dsh-voices", isDirectory: true))
    }

    func voiceReferenceAudioURL(for voice: VoiceProfile) -> URL? {
        guard let name = voice.referenceAudioFileName, !name.isEmpty else { return nil }
        let url = voicesStorageRoot().appendingPathComponent(voice.id, isDirectory: true).appendingPathComponent(name)
        return FileManager.default.fileExists(atPath: url.path) ? url : nil
    }

    func loadVoiceReferenceAudioData(for voice: VoiceProfile) -> Data? {
        guard let url = voiceReferenceAudioURL(for: voice) else { return nil }
        return try? Data(contentsOf: url)
    }

    /// Saves a recorded or imported reference audio sample into the persistent sandbox voice library,
    /// registers the cloned voice on the active cloud/self-hosted TTS engine if configured, and selects it.
    func createCustomVoice(
        name: String,
        subtitle: String,
        orbPalette: VoiceOrbPalette,
        persona: VoicePersonaStyle,
        audioData: Data,
        fileExtension: String,
        mimeType: String,
        transcript: String,
        durationSeconds: Double?,
        manualRemoteVoiceId: String? = nil
    ) async throws -> VoiceProfile {
        let cleanName = name.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !cleanName.isEmpty else {
            throw ExpressiveTTSError.uploadFailed("请输入自定义音色名称")
        }
        let voiceId = "custom-\(UUID().uuidString.lowercased())"
        let folder = voicesStorageRoot().appendingPathComponent(voiceId, isDirectory: true)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)

        var savedFileName: String?
        var finalAudioData = audioData
        var finalMime = mimeType
        var finalDuration = durationSeconds

        if !audioData.isEmpty {
            // Decode ANY uploaded MP3 / WAV / M4A / FLAC into normalized 24 kHz mono WAV so ZipVoice, OmniVoice Metal,
            // and all cloud cloning engines work instantly with clean audio and zero format errors!
            let rawExt = fileExtension.isEmpty ? "m4a" : fileExtension.lowercased()
            let tmpRawURL = FileManager.default.temporaryDirectory
                .appendingPathComponent("dsh-norm-\(UUID().uuidString).\(rawExt)")
            try audioData.write(to: tmpRawURL, options: .atomic)
            defer { try? FileManager.default.removeItem(at: tmpRawURL) }

            if let clean = try? AudioReferenceProcessor.prepareCleanReferenceWAV(from: tmpRawURL, targetMaxSeconds: 12.8) {
                let destURL = folder.appendingPathComponent("reference_24k.wav")
                try clean.wavData.write(to: destURL, options: .atomic)
                savedFileName = "reference_24k.wav"
                finalAudioData = clean.wavData
                finalMime = "audio/wav"
                finalDuration = clean.durationSeconds
            } else {
                let fallbackName = "reference.\(rawExt)"
                let destURL = folder.appendingPathComponent(fallbackName)
                try audioData.write(to: destURL, options: .atomic)
                savedFileName = fallbackName
            }
        }

        var remoteIds: [String: String] = [:]
        let trimmedManual = (manualRemoteVoiceId ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        if !trimmedManual.isEmpty {
            remoteIds[liveVoiceSettings.engine.rawValue] = trimmedManual
        } else if !finalAudioData.isEmpty, liveVoiceSettings.engine.isCloudOrSelfHosted, isExpressiveTTSReady {
            let remoteId = try await ttsClient.registerCustomVoice(
                displayName: cleanName,
                transcript: transcript.trimmingCharacters(in: .whitespacesAndNewlines),
                audioData: finalAudioData,
                fileName: savedFileName ?? "reference_24k.wav",
                mimeType: finalMime,
                settings: liveVoiceSettings,
                apiKey: resolvedTTSApiKey()
            )
            remoteIds[liveVoiceSettings.engine.rawValue] = remoteId
        }

        let cleanSubtitle = subtitle.trimmingCharacters(in: .whitespacesAndNewlines)
        let profile = VoiceProfile(
            id: voiceId,
            name: cleanName,
            subtitle: cleanSubtitle.isEmpty ? "自定义克隆音色" : cleanSubtitle,
            isCustom: true,
            orbPalette: orbPalette,
            languageTag: resolvedSpeechLocale.identifier,
            recommendedPersona: persona,
            siliconFlowVoiceId: remoteIds[TTSEngineKind.siliconFlow.rawValue] ?? VoiceProfile.builtInPresets[0].siliconFlowVoiceId,
            fishReferenceId: remoteIds[TTSEngineKind.fishAudio.rawValue] ?? "",
            minimaxVoiceId: remoteIds[TTSEngineKind.minimax.rawValue] ?? VoiceProfile.builtInPresets[0].minimaxVoiceId,
            openAIVoiceId: remoteIds[TTSEngineKind.openAICompatible.rawValue] ?? VoiceProfile.builtInPresets[0].openAIVoiceId,
            systemVoiceHint: resolvedSpeechLocale.identifier,
            kokoroSpeakerId: 3,
            omniVoiceInstruct: "female, young adult, moderate pitch",
            referenceAudioFileName: savedFileName,
            referenceTranscript: transcript.trimmingCharacters(in: .whitespacesAndNewlines),
            referenceDurationSeconds: finalDuration,
            remoteVoiceIdsByEngine: remoteIds
        )

        var next = liveVoiceSettings
        next.customVoices.insert(profile, at: 0)
        next.selectedVoiceId = profile.id
        next.personaStyle = persona
        // If user has an on-device cloning engine installed (OmniVoice Metal or ZipVoice) and was on Kokoro/System, switch seamlessly!
        if next.engine == .onDeviceKokoro || next.engine == .system {
            if resolvedOnDeviceModelDir(for: .onDeviceOmniVoice) != nil {
                next.engine = .onDeviceOmniVoice
            } else if resolvedOnDeviceModelDir(for: .onDeviceZipVoice) != nil {
                next.engine = .onDeviceZipVoice
            }
        }
        updateLiveVoiceSettings(next)
        return profile
    }

    enum CustomVoiceSyncOutcome {
        case alreadySynced
        case registeredCloud(String)
        case enabledInlineZeroShot
        case failed(String)
    }

    /// Re-registers a saved custom voice with the currently active TTS engine if the user later switched engines.
    /// Returns both the updated profile and an explicit outcome so the UI never shows a false success toast on failure.
    @discardableResult
    func syncCustomVoiceForCurrentEngine(
        _ voice: VoiceProfile,
        forceRetryCloud: Bool = false
    ) async -> (voice: VoiceProfile, outcome: CustomVoiceSyncOutcome) {
        let existingRemote = voice.remoteVoiceIdsByEngine[liveVoiceSettings.engine.rawValue] ?? ""
        if !forceRetryCloud && !existingRemote.isEmpty {
            return (voice, .alreadySynced)
        }
        guard voice.isCustom,
              liveVoiceSettings.engine.isCloudOrSelfHosted,
              isExpressiveTTSReady else {
            return (voice, .failed("请先配置当前语音引擎的 API Key"))
        }
        guard let url = voiceReferenceAudioURL(for: voice),
              let data = try? Data(contentsOf: url), !data.isEmpty else {
            return (voice, .failed("未找到本地参考音频文件"))
        }
        let ext = url.pathExtension.lowercased()
        let mime: String = switch ext {
        case "mp3": "audio/mpeg"
        case "wav": "audio/wav"
        default: "audio/mp4"
        }
        do {
            let remoteId = try await ttsClient.registerCustomVoice(
                displayName: voice.name,
                transcript: voice.referenceTranscript ?? "",
                audioData: data,
                fileName: url.lastPathComponent,
                mimeType: mime,
                settings: liveVoiceSettings,
                apiKey: resolvedTTSApiKey()
            )
            var updated = voice
            updated.remoteVoiceIdsByEngine[liveVoiceSettings.engine.rawValue] = remoteId
            if liveVoiceSettings.engine == .fishAudio && remoteId != "inline" {
                updated.fishReferenceId = remoteId
            } else if liveVoiceSettings.engine == .siliconFlow {
                updated.siliconFlowVoiceId = remoteId
            } else if liveVoiceSettings.engine == .minimax {
                updated.minimaxVoiceId = remoteId
            }
            var next = liveVoiceSettings
            if let idx = next.customVoices.firstIndex(where: { $0.id == voice.id }) {
                next.customVoices[idx] = updated
                updateLiveVoiceSettings(next)
            }
            if remoteId == "inline" {
                return (updated, .enabledInlineZeroShot)
            }
            return (updated, .registeredCloud(remoteId))
        } catch {
            return (voice, .failed(error.localizedDescription))
        }
    }

    func renameCustomVoice(id: String, newName: String) {
        let trimmed = newName.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return }
        var next = liveVoiceSettings
        if let idx = next.customVoices.firstIndex(where: { $0.id == id }) {
            next.customVoices[idx].name = trimmed
            updateLiveVoiceSettings(next)
        }
    }

    /// Updates an existing custom cloned voice's metadata, transcript, and optionally replaces its reference audio sample.
    func updateCustomVoice(
        id: String,
        name: String,
        subtitle: String,
        orbPalette: VoiceOrbPalette,
        persona: VoicePersonaStyle,
        newAudioData: Data?,
        fileExtension: String,
        mimeType: String,
        transcript: String,
        durationSeconds: Double?,
        manualRemoteVoiceId: String?
    ) async throws -> VoiceProfile {
        let cleanName = name.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !cleanName.isEmpty else {
            throw ExpressiveTTSError.uploadFailed("请输入自定义音色名称")
        }
        guard let existingIndex = liveVoiceSettings.customVoices.firstIndex(where: { $0.id == id }) else {
            throw ExpressiveTTSError.uploadFailed("未找到需要编辑的自定义音色")
        }

        var updated = liveVoiceSettings.customVoices[existingIndex]
        let cleanSubtitle = subtitle.trimmingCharacters(in: .whitespacesAndNewlines)
        updated.name = cleanName
        updated.subtitle = cleanSubtitle.isEmpty ? "自定义克隆音色" : cleanSubtitle
        updated.orbPalette = orbPalette
        updated.recommendedPersona = persona
        updated.referenceTranscript = transcript.trimmingCharacters(in: .whitespacesAndNewlines)

        let folder = voicesStorageRoot().appendingPathComponent(id, isDirectory: true)
        var audioReplaced = false
        var finalAudioData: Data?
        var finalMime = mimeType

        if let newAudioData, !newAudioData.isEmpty {
            try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
            // Remove previous reference file if renamed
            if let oldName = updated.referenceAudioFileName, !oldName.isEmpty {
                try? FileManager.default.removeItem(at: folder.appendingPathComponent(oldName))
            }
            let rawExt = fileExtension.isEmpty ? "m4a" : fileExtension.lowercased()
            let tmpRawURL = FileManager.default.temporaryDirectory
                .appendingPathComponent("dsh-norm-edit-\(UUID().uuidString).\(rawExt)")
            try newAudioData.write(to: tmpRawURL, options: .atomic)
            defer { try? FileManager.default.removeItem(at: tmpRawURL) }

            if let clean = try? AudioReferenceProcessor.prepareCleanReferenceWAV(from: tmpRawURL, targetMaxSeconds: 12.8) {
                let destURL = folder.appendingPathComponent("reference_24k.wav")
                try clean.wavData.write(to: destURL, options: .atomic)
                updated.referenceAudioFileName = "reference_24k.wav"
                updated.referenceDurationSeconds = clean.durationSeconds
                finalAudioData = clean.wavData
                finalMime = "audio/wav"
            } else {
                let fallbackName = "reference.\(rawExt)"
                let destURL = folder.appendingPathComponent(fallbackName)
                try newAudioData.write(to: destURL, options: .atomic)
                updated.referenceAudioFileName = fallbackName
                updated.referenceDurationSeconds = durationSeconds
                finalAudioData = newAudioData
            }
            audioReplaced = true
            updated.remoteVoiceIdsByEngine.removeAll()
            OnDeviceVoiceEngine.shared.invalidateCachedVoiceRef(voiceId: id)
        }

        if let manualId = manualRemoteVoiceId?.trimmingCharacters(in: .whitespacesAndNewlines), !manualId.isEmpty {
            updated.remoteVoiceIdsByEngine[liveVoiceSettings.engine.rawValue] = manualId
            if liveVoiceSettings.engine == .fishAudio {
                updated.fishReferenceId = manualId
            } else if liveVoiceSettings.engine == .siliconFlow {
                updated.siliconFlowVoiceId = manualId
            }
        } else if audioReplaced,
                  let dataToUpload = finalAudioData, !dataToUpload.isEmpty,
                  liveVoiceSettings.engine.isCloudOrSelfHosted,
                  isExpressiveTTSReady {
            do {
                let registered = try await ttsClient.registerCustomVoice(
                    displayName: cleanName,
                    transcript: updated.referenceTranscript ?? "",
                    audioData: dataToUpload,
                    fileName: updated.referenceAudioFileName ?? "reference_24k.wav",
                    mimeType: finalMime,
                    settings: liveVoiceSettings,
                    apiKey: resolvedTTSApiKey()
                )
                updated.remoteVoiceIdsByEngine[liveVoiceSettings.engine.rawValue] = registered
            } catch {
                // Local normalized sample is already updated; cloud re-registration can retry later
            }
        }

        var next = liveVoiceSettings
        if let idx = next.customVoices.firstIndex(where: { $0.id == id }) {
            next.customVoices[idx] = updated
        }
        next.selectedVoiceId = updated.id
        next.personaStyle = persona
        updateLiveVoiceSettings(next)
        return updated
    }

    func deleteCustomVoice(id: String) {
        OnDeviceVoiceEngine.shared.invalidateCachedVoiceRef(voiceId: id)
        var next = liveVoiceSettings
        next.customVoices.removeAll { $0.id == id }
        if next.selectedVoiceId == id {
            next.selectedVoiceId = VoiceProfile.builtInPresets[0].id
        }
        updateLiveVoiceSettings(next)
        let folder = voicesStorageRoot().appendingPathComponent(id, isDirectory: true)
        try? FileManager.default.removeItem(at: folder)
    }

    /// Automatically repairs any previously saved custom voice whose `referenceTranscript` was transcribed from
    /// an untruncated long audio file (mismatched with the saved WAV duration) or cut mid-word at 15.0s:
    /// trims cleanly to a natural silence valley (<= 12.8s) and re-transcribes that exact trimmed WAV!
    func repairMismatchedCustomVoicesIfNeeded() async {
        guard SFSpeechRecognizer.authorizationStatus() == .authorized else { return }
        let speechLocale = resolvedSpeechLocale
        let snapshot = liveVoiceSettings.customVoices
        guard !snapshot.isEmpty else { return }

        let fingerprintsKey = "dsh.ios.voiceCloneRepairedFingerprints.v1"
        var checkedFingerprints = Set(userDefaults.stringArray(forKey: fingerprintsKey) ?? [])
        let m4aRepairKey = "dsh.ios.voiceCloneM4ARepair.v3"
        let needsOneTimeM4ATranscribe = !userDefaults.bool(forKey: m4aRepairKey)
        var repairedAny = false
        var checkedChanged = false

        for voice in snapshot {
            guard let refURL = voiceReferenceAudioURL(for: voice) else { continue }
            let attrs = try? FileManager.default.attributesOfItem(atPath: refURL.path)
            let fSize = (attrs?[.size] as? NSNumber)?.int64Value ?? 0
            let fMtime = Int((attrs?[.modificationDate] as? Date)?.timeIntervalSince1970 ?? 0)
            let fingerprint = "\(voice.id)::\(fSize)::\(fMtime)"

            // Skip voices already verified/repaired for this exact audio file so cold launch NEVER loops
            // AVAudioConverter + Speech Recognition (+200 MB RAM / 65% CPU) on clips that produce empty transcripts!
            if checkedFingerprints.contains(fingerprint) && !needsOneTimeM4ATranscribe {
                continue
            }

            let transcript = (voice.referenceTranscript ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            let durationSec: Double? = await Task.detached(priority: .utility) {
                try? AudioReferenceProcessor.decodeToMono24kPCM(fileURL: refURL, maxDurationSeconds: 20.0).durationSeconds
            }.value
            guard let currentDuration = durationSec else {
                checkedFingerprints.insert(fingerprint)
                checkedChanged = true
                continue
            }

            let isMismatched = !transcript.isEmpty
                && !AudioReferenceProcessor.isTranscriptPlausible(transcript, forDurationSeconds: currentDuration)
            let isHardCutAt15s = currentDuration >= 14.8
            let isMissingTranscript = transcript.isEmpty

            guard isMismatched || isHardCutAt15s || isMissingTranscript || needsOneTimeM4ATranscribe else {
                checkedFingerprints.insert(fingerprint)
                checkedChanged = true
                continue
            }

            // 1. Cleanly re-trim & compress dead >0.38s pauses off main thread only if needed
            var finalDuration = currentDuration
            if isMismatched || isHardCutAt15s {
                let cleanedDuration: Double? = await Task.detached(priority: .utility) {
                    guard let clean = try? AudioReferenceProcessor.prepareCleanReferenceWAV(from: refURL, targetMaxSeconds: 12.8) else {
                        return nil
                    }
                    try? clean.wavData.write(to: refURL, options: .atomic)
                    return clean.durationSeconds
                }.value
                if let cleanedDuration {
                    finalDuration = cleanedDuration
                    OnDeviceVoiceEngine.shared.invalidateCachedVoiceRef(voiceId: voice.id)
                }
            }

            // 2. Re-transcribe ONLY the exact pause-compressed trimmed WAV (via clean .m4a transcode) so audio & transcript align 1-to-1!
            let freshTranscript = await AudioReferenceProcessor.autoTranscribeAudioFile(
                url: refURL,
                locale: speechLocale,
                expectedDuration: finalDuration
            )
            var next = liveVoiceSettings
            if let idx = next.customVoices.firstIndex(where: { $0.id == voice.id }) {
                next.customVoices[idx].referenceDurationSeconds = finalDuration
                if !freshTranscript.isEmpty && AudioReferenceProcessor.isTranscriptPlausible(freshTranscript, forDurationSeconds: finalDuration) {
                    next.customVoices[idx].referenceTranscript = freshTranscript
                    repairedAny = true
                } else if isMismatched {
                    next.customVoices[idx].referenceTranscript = ""
                    repairedAny = true
                }
                updateLiveVoiceSettings(next)
            }

            // Record updated post-repair file fingerprint so subsequent cold launches skip in O(1)
            let updatedAttrs = try? FileManager.default.attributesOfItem(atPath: refURL.path)
            let updatedSize = (updatedAttrs?[.size] as? NSNumber)?.int64Value ?? fSize
            let updatedMtime = Int((updatedAttrs?[.modificationDate] as? Date)?.timeIntervalSince1970 ?? Double(fMtime))
            checkedFingerprints.insert("\(voice.id)::\(updatedSize)::\(updatedMtime)")
            checkedChanged = true
        }
        if needsOneTimeM4ATranscribe {
            userDefaults.set(true, forKey: m4aRepairKey)
        }
        if checkedChanged {
            userDefaults.set(Array(checkedFingerprints), forKey: fingerprintsKey)
        }

        if repairedAny {
            showToast("已自动校准克隆参考音频与文案对齐")
        }
    }

    func makeExpressiveTTSConfig(
        for voice: VoiceProfile? = nil,
        targetLanguage: LiveDetectedLanguage? = nil
    ) -> NativeSpeechSpeaker.ExpressiveStreamConfig {
        let chosen = voice ?? liveVoiceSettings.activeVoice
        let refURL = voiceReferenceAudioURL(for: chosen)
        let refData = refURL.flatMap { try? Data(contentsOf: $0) }

        // Smart engine routing between installed on-device engines so presets, uploaded custom MP3/WAV clones,
        // AND multilingual replies (English / Japanese / Korean / Chinese) ALWAYS speak fluently without manual switching!
        var effectiveEngine = liveVoiceSettings.engine
        if effectiveEngine.isOnDevice {
            // If the reply is Japanese / Korean / Spanish / French and the selected pack is ZH/EN-only
            // (Kokoro ZH-EN or ZipVoice ZH-EN), transparently upgrade to 646-language OmniVoice (if installed)
            // or Apple iOS Premium native neural voice so Japanese/Korean NEVER garbles or goes silent!
            if let lang = targetLanguage, !lang.supportedByZhEnOnlyTTS,
               (effectiveEngine == .onDeviceKokoro || effectiveEngine == .onDeviceZipVoice) {
                if resolvedOnDeviceModelDir(for: .onDeviceOmniVoice) != nil {
                    effectiveEngine = .onDeviceOmniVoice
                } else {
                    effectiveEngine = .system
                }
            } else if chosen.isCustom && refURL != nil {
                if effectiveEngine == .onDeviceKokoro {
                    if resolvedOnDeviceModelDir(for: .onDeviceOmniVoice) != nil {
                        effectiveEngine = .onDeviceOmniVoice
                    } else if resolvedOnDeviceModelDir(for: .onDeviceZipVoice) != nil {
                        effectiveEngine = .onDeviceZipVoice
                    }
                }
            } else if effectiveEngine == .onDeviceZipVoice {
                // ZipVoice requires a reference audio sample; transparently use Kokoro or OmniVoice for preset orbs!
                if resolvedOnDeviceModelDir(for: .onDeviceKokoro) != nil {
                    effectiveEngine = .onDeviceKokoro
                } else if resolvedOnDeviceModelDir(for: .onDeviceOmniVoice) != nil {
                    effectiveEngine = .onDeviceOmniVoice
                }
            }
            // If chosen on-device engine isn't downloaded yet, check if another compatible on-device engine IS installed
            if effectiveEngine.isOnDevice && resolvedOnDeviceModelDir(for: effectiveEngine) == nil {
                if chosen.isCustom && refURL != nil {
                    if resolvedOnDeviceModelDir(for: .onDeviceOmniVoice) != nil {
                        effectiveEngine = .onDeviceOmniVoice
                    } else if resolvedOnDeviceModelDir(for: .onDeviceZipVoice) != nil {
                        effectiveEngine = .onDeviceZipVoice
                    }
                } else {
                    if resolvedOnDeviceModelDir(for: .onDeviceKokoro) != nil {
                        effectiveEngine = .onDeviceKokoro
                    } else if resolvedOnDeviceModelDir(for: .onDeviceOmniVoice) != nil {
                        effectiveEngine = .onDeviceOmniVoice
                    }
                }
            }
        }

        let modelDir = effectiveEngine.isOnDevice ? resolvedOnDeviceModelDir(for: effectiveEngine) : nil

        // Resolve Tier-2 high-emotion on-device neural fallback whenever a cloud engine is active
        // (e.g. if MiniMax returns 1008 insufficient balance, seamlessly use installed OmniVoice/Kokoro instead of robotic system TTS!)
        var fallbackOnDeviceEngine: TTSEngineKind? = nil
        var fallbackOnDeviceDir: URL? = nil
        if !effectiveEngine.isOnDevice && effectiveEngine != .system {
            let needsMultilingual = targetLanguage.map { !$0.supportedByZhEnOnlyTTS } ?? false
            if let omniDir = resolvedOnDeviceModelDir(for: .onDeviceOmniVoice) {
                fallbackOnDeviceEngine = .onDeviceOmniVoice
                fallbackOnDeviceDir = omniDir
            } else if !needsMultilingual, let kokoroDir = resolvedOnDeviceModelDir(for: .onDeviceKokoro) {
                fallbackOnDeviceEngine = .onDeviceKokoro
                fallbackOnDeviceDir = kokoroDir
            }
        }

        return NativeSpeechSpeaker.ExpressiveStreamConfig(
            client: ttsClient,
            engine: effectiveEngine,
            voice: chosen,
            settings: liveVoiceSettings,
            apiKey: resolvedTTSApiKey(),
            referenceAudioData: refData,
            referenceAudioURL: refURL,
            onDeviceModelDir: modelDir,
            fallbackOnDeviceEngine: fallbackOnDeviceEngine,
            fallbackOnDeviceModelDir: fallbackOnDeviceDir
        )
    }

}
