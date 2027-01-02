import WeatherKit
import DSHarnessCore
import SwiftUI
#if canImport(UIKit)
import UIKit
#endif

// MARK: - Gemini-Parity Theme-Adaptive Real-Time Live Voice Experience

struct DSHLiveVoiceView: View {
    let onOpenDrawer: () -> Void
    let onOpenModelPicker: () -> Void
    let onTriggerPhoto: () -> Void
    let onTriggerCamera: () -> Void
    let onOpenVoiceSettings: () -> Void

    @Environment(AppStore.self) private var store
    @Environment(\.dismiss) private var dismiss
    @Environment(\.colorScheme) private var colorScheme

    @State private var recorder = NativeVoiceRecorder()
    @State private var speaker = NativeSpeechSpeaker()
    @State private var showQuickVoiceSheet = false
    @State private var autoReadReplies = true
    @State private var isMuted = false
    @State private var showInlineInput = false
    @State private var liveDraftText = ""
    @State private var activeLiveReplyId: String?
    @State private var activeTurnLanguage: LiveDetectedLanguage?
    @State private var sessionReplyLanguageOverride: LiveDetectedLanguage?
    @State private var spokenCharOffset: Int = 0
    @State private var activeStreamHasEnqueuedAudio = false
    @State private var lastCommittedUserMsgId: String?
    @State private var lastCommittedUserText = ""
    @State private var lastCommittedAt = Date.distantPast
    @State private var continuationStartedAt: Date?
    @State private var mergeTimeout: Task<Void, Never>?
    @State private var interruptedInput = false
    @State private var isVoiceBargeInDrafting = false
    @State private var turnStartedAt = Date.distantPast
    /// What the assistant was saying right when the user voice-interrupted: the barge-in pre-roll can carry the
    /// AI's last words into the user's transcript, so they are stripped from the next committed utterance.
    @State private var echoGuardText: String = ""
    @State private var echoGuardUntil: Date = .distantPast
    @State private var browserSourceURL: URL?
    @State private var placeToastText: String?
    @State private var resumeListeningTask: Task<Void, Never>?
    @FocusState private var liveInputFocused: Bool

    private var voiceApproval: LocalToolApprovalRequest? {
        Self.pendingVoiceApproval(store, activeReplyId: activeLiveReplyId, recording: recorder.isRecording && isVoiceBargeInDrafting)
    }

    static func pendingVoiceApproval(_ store: AppStore, activeReplyId: String?, recording: Bool) -> LocalToolApprovalRequest? {
        guard let request = store.pendingLocalApproval else { return nil }
        // 系统中断会清空播放 ID，审批仍归当前会话的流式回复。
        let replyId = activeReplyId ?? (store.isStreaming ? store.activeConversation.messages.last?.id : nil)
        guard request.shouldPresentInVoice(activeReplyId: replyId, recording: recording) else { return nil }
        return request
    }

    private var toolStatus: String? {
        guard activeLiveReplyId != nil else { return nil }
        guard let timeline = store.timelinesByConv[store.activeConversation.id],
              timeline.phase == .toolRunning || timeline.phase == .waitingDecision else { return nil }
        return voiceApproval == nil ? store.t("正在调用工具…") : store.t("等待你确认")
    }

    private func canMerge(startedAt: Date) -> Bool {
        guard let id = lastCommittedUserMsgId, store.activeConversation.messages.dropLast().last?.id == id else { return false }
        return LiveVoiceEndpointPolicy.canMerge(
            committedAt: lastCommittedAt, startedAt: startedAt, now: Date(),
            playingAudio: speaker.isActivelyPlayingAudio, playbackStartedAt: speaker.playbackStartedAt,
            usedTool: toolStatus != nil || store.activeConversation.messages.last?.toolCalls.isEmpty != true
        )
    }

    private func clearMergeWindow() {
        mergeTimeout?.cancel()
        mergeTimeout = nil
        lastCommittedUserMsgId = nil
        lastCommittedUserText = ""
        continuationStartedAt = nil
    }

    private func scheduleMergeTimeout() {
        let start = lastCommittedAt
        mergeTimeout = Task {
            do {
                try await Task.sleep(for: .seconds(LiveVoiceEndpointPolicy.mergeSeconds))
                // 识别确认可能晚于声学起点，只给已经开始的续说保留窗口。
                if let onset = continuationStartedAt ?? recorder.bargeInVoiceOnsetAt, canMerge(startedAt: onset) {
                    let deadline = start.addingTimeInterval(LiveVoiceEndpointPolicy.maxUtteranceSeconds)
                    try await Task.sleep(for: .seconds(max(0, deadline.timeIntervalSinceNow)))
                }
                if !Task.isCancelled { clearMergeWindow() }
            } catch { return }
        }
    }

    private func discardInput(preservingEchoGuard: Bool = false) {
        clearMergeWindow()
        interruptedInput = false
        isVoiceBargeInDrafting = false
        if !preservingEchoGuard {
            echoGuardText = ""
            echoGuardUntil = .distantPast
        }
    }

    fileprivate enum VisualPhase {
        case listening
        case thinking
        case speaking
        case muted
        case idle
    }

    var body: some View {
        let dark = colorScheme == .dark
        let conv = store.activeConversation
        let latestAssistant = conv.messages.last(where: { $0.role == .assistant })
        let activeVoice = store.liveVoiceSettings.activeVoice
        let activeRoute = store.liveVoiceSessionRouteOverride ?? store.resolvedLiveVoiceRoute
        let isMicActive = recorder.isRecording || recorder.isBargeInMonitoring || recorder.isAudioMonitoringOnly

        let phase: VisualPhase = {
            if speaker.isActivelyPlayingAudio { return .speaking }
            if (store.isStreaming && activeLiveReplyId != nil) || speaker.speakingMessageId != nil { return .thinking }
            if recorder.isRecording { return .listening }
            if isMuted { return .muted }
            return .idle
        }()

        let capsuleCenterLabel: String = {
            if let toolStatus { return toolStatus }
            if isMuted { return store.t("已静音 · 点右侧恢复") }
            if phase == .thinking { return store.t("思考与合成中…") }
            if phase == .speaking {
                if store.liveVoiceSettings.bargeInSensitivity == .tapOnly {
                    return store.t("正在播报 · 点击可打断")
                }
                return store.t("问问 DSH")
            }
            if phase == .listening {
                return store.t("正在聆听...")
            }
            return store.t("问问 DSH")
        }()

        ZStack {
            // 1. Adaptive Airy Light / Obsidian Dark Canvas + Flowing State Aurora
            LiveAdaptiveAuroraBackdrop(
                dark: dark,
                phase: phase,
                isMicActive: isMicActive, recorder: recorder, speaker: speaker,
                orbPalette: activeVoice.orbPalette
            )

            // 2. Always-Visible Live Scrolling Conversation Stream (Gemini 00:01–01:22 parity)
            VStack(spacing: 0) {
                ScrollViewReader { proxy in
                    ScrollView {
                        LazyVStack(alignment: .leading, spacing: 18) {
                            Color.clear.frame(height: store.isTemporaryChat ? 104 : 68)

                            if conv.messages.isEmpty && store.isTemporaryChat && recorder.liveTranscript.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                                let tempAccent = Color(dsh: store.resolvedAccent(dark: dark).seedColor(dark: dark))
                                VStack(spacing: 8) {
                                    DshTemporaryChatIcon(isActive: true, accent: tempAccent)
                                        .scaleEffect(1.15)
                                    Text(store.t("临时实时会话 · 退出或切换后不保存记录"))
                                        .font(.caption.weight(.medium))
                                        .foregroundStyle(dark ? Color.white.opacity(0.65) : Color(hex: 0x475569))
                                }
                                .frame(maxWidth: .infinity)
                                .padding(.top, 56)
                            }

                            ForEach(conv.messages.suffix(14)) { msg in
                                liveMessageRow(msg: msg, dark: dark)
                                    .id(msg.id)
                            }

                            // Live updating right-aligned user speech bubble (clean text only, zero language badges!)
                            if recorder.isRecording && !recorder.liveTranscript.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                                HStack {
                                    Spacer(minLength: 56)
                                    Text(recorder.liveTranscript)
                                        .font(.body)
                                        .foregroundStyle(dark ? Color.white : Color(hex: 0x111827))
                                        .padding(.horizontal, 16)
                                        .padding(.vertical, 11)
                                        .background(
                                            RoundedRectangle(cornerRadius: 20, style: .continuous)
                                                .fill(dark ? Color.white.opacity(0.13) : Color(hex: 0xEEF2F7))
                                        )
                                        .overlay(
                                            RoundedRectangle(cornerRadius: 20, style: .continuous)
                                                .strokeBorder(Color(hex: 0x3B82F6).opacity(0.28), lineWidth: 0.8)
                                        )
                                }
                                .id("live-user-draft")
                                .transition(.opacity.combined(with: .move(edge: .bottom)))
                            }

                            Color.clear.frame(height: 120).id("live-bottom-anchor")
                        }
                        .padding(.horizontal, 18)
                    }
                    .scrollIndicators(.hidden)
                    .onChange(of: conv.messages.count) { _, _ in
                        scrollToBottom(proxy)
                    }
                    .onChange(of: speaker.revealedSpokenText) { _, _ in
                        scrollToBottom(proxy)
                    }
                    .onChange(of: latestAssistant?.content.count ?? 0) { _, _ in
                        if !store.liveVoiceSettings.syncTextWithSpeech {
                            scrollToBottom(proxy)
                        }
                    }
                    .onChange(of: recorder.liveTranscript) { _, _ in
                        scrollToBottom(proxy)
                    }
                    .onChange(of: toolStatus) { _, _ in
                        scrollToBottom(proxy)
                    }
                    .onAppear {
                        scrollToBottom(proxy)
                    }
                }
            }

            // 3. Top Progressive Blur + Floating Liquid Glass Bar + Bottom Luminous Capsule
            VStack(spacing: 0) {
                topFloatingBar(dark: dark, activeVoice: activeVoice, activeRoute: activeRoute, isSpeaking: phase == .speaking)
                Spacer()

                // Always-visible error or dictation hint pinned cleanly above the bottom capsule (never lost in scroll)
                if let err = recorder.errorMessage {
                    Button {
                        isMuted = false
                        startContinuousListening(userInitiated: true)
                    } label: {
                        HStack(spacing: 8) {
                            Image(systemName: "exclamationmark.triangle.fill")
                                .font(.caption)
                                .foregroundStyle(.orange)
                            Text(err)
                                .font(.caption)
                                .foregroundStyle(dark ? .white.opacity(0.92) : Color(hex: 0x1E293B))
                                .lineLimit(2)
                            Text(store.t("重试"))
                                .font(.caption.weight(.semibold))
                                .foregroundStyle(Color(hex: 0x2563EB))
                        }
                        .padding(.horizontal, 14)
                        .padding(.vertical, 9)
                        .background(Capsule().fill(dark ? Color.white.opacity(0.14) : Color.white.opacity(0.92)))
                        .overlay(Capsule().strokeBorder(Color.orange.opacity(0.35), lineWidth: 0.8))
                        .shadow(color: .black.opacity(dark ? 0.25 : 0.08), radius: 10, y: 3)
                    }
                    .buttonStyle(.plain)
                    .padding(.horizontal, 20)
                    .padding(.bottom, 10)
                    .transition(.opacity.combined(with: .move(edge: .bottom)))
                } else if let hint = recorder.speechUnavailableHint {
                    Button {
                        DshKeyboardDismiss.suppressBriefly()
                        withAnimation(.snappy) {
                            showInlineInput = true
                            liveInputFocused = true
                        }
                    } label: {
                        HStack(spacing: 8) {
                            Image(systemName: "waveform.circle")
                                .foregroundStyle(Color(hex: 0x2563EB))
                            Text(hint)
                                .font(.caption)
                                .foregroundStyle(dark ? .white.opacity(0.86) : Color(hex: 0x334155))
                                .multilineTextAlignment(.leading)
                        }
                        .padding(.horizontal, 14)
                        .padding(.vertical, 9)
                        .background(RoundedRectangle(cornerRadius: 16).fill(dark ? Color.white.opacity(0.12) : Color.white.opacity(0.92)))
                        .shadow(color: .black.opacity(dark ? 0.22 : 0.06), radius: 8, y: 2)
                    }
                    .buttonStyle(.plain)
                    .padding(.horizontal, 20)
                    .padding(.bottom, 10)
                }

                if showInlineInput {
                    inlinePromptBar(dark: dark)
                        .padding(.horizontal, 20)
                        .padding(.bottom, 10)
                        .transition(.move(edge: .bottom).combined(with: .opacity))
                }

                if let ttsHint = speaker.lastTTSErrorHint, !ttsHint.isEmpty, placeToastText == nil {
                    Text(ttsHint)
                        .font(.caption.weight(.medium))
                        .foregroundStyle(dark ? .white.opacity(0.92) : Color(hex: 0x334155))
                        .padding(.horizontal, 14)
                        .padding(.vertical, 7)
                        .background(Capsule().fill(dark ? Color.white.opacity(0.14) : Color.white.opacity(0.92)))
                        .shadow(color: .black.opacity(dark ? 0.22 : 0.06), radius: 8, y: 2)
                        .padding(.bottom, 8)
                        .transition(.opacity.combined(with: .move(edge: .bottom)))
                }

                if let placeToast = placeToastText ?? store.bannerToast {
                    Text(placeToast)
                        .font(.caption.weight(.medium))
                        .foregroundStyle(dark ? .white : Color(hex: 0x0F172A))
                        .padding(.horizontal, 14)
                        .padding(.vertical, 8)
                        .background(Capsule().fill(dark ? Color.white.opacity(0.16) : Color.white.opacity(0.94)))
                        .shadow(color: .black.opacity(dark ? 0.25 : 0.08), radius: 8, y: 2)
                        .padding(.bottom, 8)
                        .transition(.opacity.combined(with: .move(edge: .bottom)))
                }

                if let request = voiceApproval {
                    VStack(alignment: .leading, spacing: 8) {
                        Text(request.summary).font(.subheadline.weight(.medium))
                        if !request.detail.isEmpty {
                            ScrollView { Text(request.detail).font(.caption).textSelection(.enabled) }
                                .frame(maxHeight: 76)
                        }
                        HStack {
                            Button(store.t("拒绝"), role: .destructive) { store.resolveLocalApproval(approved: false) }
                            Button(store.t("允许本次")) { store.resolveLocalApproval(approved: true) }
                            if store.permissionMode == .ask {
                                Button(store.t("允许并切为自动")) {
                                    store.setPermissionMode(.auto)
                                    store.resolveLocalApproval(approved: true)
                                }
                            }
                        }
                        .font(.caption.weight(.semibold))
                        .buttonStyle(.bordered)
                    }
                    .padding(14)
                    .dshGlassCard(cornerRadius: 22, theme: store.visualTheme, intensity: store.glassIntensity)
                    .padding(.horizontal, 18)
                    .padding(.bottom, 8)
                }
                LiveBottomGlassCapsule(
                    dark: dark,
                    phase: phase,
                    statusLabel: capsuleCenterLabel,
                    isMuted: isMuted,
                    isMicActive: isMicActive,
                    recorder: recorder, speaker: speaker,
                    onTapPlus: {
                        stopAll(playExitChime: false)
                        onTriggerPhoto()
                    },
                    onTapCamera: {
                        stopAll(playExitChime: false)
                        onTriggerCamera()
                    },
                    onTapCenter: {
                        if phase == .speaking || phase == .thinking {
                            bargeInAndListen()
                        } else {
                            DshKeyboardDismiss.suppressBriefly()
                            withAnimation(.snappy) {
                                showInlineInput.toggle()
                                liveInputFocused = showInlineInput
                            }
                        }
                    },
                    onTapMic: {
                        handleLiveMicButton()
                    },
                    onTapClose: {
                        stopAll(playExitChime: store.liveVoiceSettings.playLiveChimes)
                        dismiss()
                    }
                )
                .padding(.horizontal, 18)
                .padding(.bottom, 18)
            }
        }
        .onAppear {
            recorder.setContinuousLiveSessionActive(true)
            BackgroundStreamKeepAlive.shared.isLiveVoiceAudioActive = true
            speaker.duplexAudioHost = recorder
            recorder.bargeInSensitivity = store.liveVoiceSettings.bargeInSensitivity
            recorder.senseVoiceModelDir = store.resolvedSenseVoiceModelDir
            if let svDir = store.resolvedSenseVoiceModelDir {
                OnDeviceSenseVoiceRecognizer.shared.warmUpIfNeeded(modelDir: svDir)
            }
            prewarmOnDeviceVoiceEngine()

            recorder.autoCommitSilenceSeconds = store.liveVoiceSettings.turnPace.silenceSeconds
            recorder.onAutoCommitUtterance = { spoken in
                commitRecognizedSpeech(spoken, language: nil)
            }
            recorder.onAutoCommitMultilingualUtterance = { spoken, lang in
                commitRecognizedSpeech(spoken, language: lang)
            }
            recorder.onBargeInSoftDuck = { ducked in
                speaker.setTemporaryDuck(ducked)
            }
            recorder.onDiscardedUtterance = { discardInput(preservingEchoGuard: true) }
            recorder.onListeningSpeechStart = { onset in
                isVoiceBargeInDrafting = store.isStreaming
                if continuationStartedAt == nil, canMerge(startedAt: onset) {
                    continuationStartedAt = onset
                    interruptedInput = true
                }
            }
            recorder.onVoiceBargeIn = { event in bargeInFromVoice(event) }
            recorder.onLiveAudioInterrupted = {
                discardInput()
                // 系统已撤销播放缓冲，保留文字流，不再等旧音频的完成回调。
                stopLivePlayback()
            }
            recorder.onLiveAudioResumeRequested = { resumeLiveAudioIfAllowed() }
            speaker.onFinishSpeaking = {
                let finishedRef = speaker.recentEchoReference
                if !finishedRef.isEmpty {
                    echoGuardText = finishedRef
                    echoGuardUntil = Date().addingTimeInterval(3.5)
                }
                guard !isMuted, !store.isStreaming, !recorder.isRecording else { return }
                resumeListeningTask?.cancel()
                resumeListeningTask = Task {
                    try? await Task.sleep(for: .milliseconds(450))
                    if recorder.isBargeInVerificationInFlight { await recorder.waitForBargeInVerification() }
                    guard !recorder.isBargeInVerificationInFlight else { return }
                    guard !Task.isCancelled, !isMuted, !store.isStreaming, !recorder.isRecording, speaker.speakingMessageId == nil else { return }
                    startContinuousListening()
                }
            }
            resumeListeningTask?.cancel()
            resumeListeningTask = Task {
                let voice = store.liveVoiceSettings.activeVoice
                if voice.isCustom {
                    Task { _ = await store.syncCustomVoiceForCurrentEngine(voice) }
                }
                try? await Task.sleep(for: .milliseconds(80))
                if !Task.isCancelled && !isMuted && !store.isStreaming && speaker.speakingMessageId == nil {
                    startContinuousListening()
                }
            }
        }
        .sheet(isPresented: $showQuickVoiceSheet) {
            LiveVoiceQuickSwitcherSheet {
                stopAll(playExitChime: false)
                onOpenVoiceSettings()
            }
            .environment(store)
        }
        .sheet(isPresented: Binding(
            get: { browserSourceURL != nil },
            set: { if !$0 { browserSourceURL = nil } }
        )) {
            if let url = browserSourceURL {
                InAppBrowserView(initialURL: url)
                    .environment(store)
            }
        }
        .onChange(of: speaker.playbackStartedAt) { _, start in
            guard start != nil else { return }
            if let onset = continuationStartedAt ?? recorder.bargeInVoiceOnsetAt, canMerge(startedAt: onset) { return }
            clearMergeWindow()
        }
        .onChange(of: toolStatus) { _, status in
            if status != nil { clearMergeWindow() }
        }
        .onChange(of: latestAssistant?.toolCalls.count) { _, count in
            if let count, count > 0 { clearMergeWindow() }
        }
        .onChange(of: voiceApproval?.id) { _, pending in
            if pending != nil {
                clearMergeWindow()
                resumeListeningTask?.cancel()
                speaker.stop()
                activeStreamHasEnqueuedAudio = false
                if !recorder.liveAudioInterrupted { _ = recorder.stopRecording(deactivateSession: false) }
            }
        }
        .onChange(of: store.pendingLocalApprovalsByConv[conv.id]?.id) { _, pending in
            guard pending == nil, !recorder.isRecording else { return }
            resumeLiveAudioIfAllowed()
        }
        .onChange(of: store.isStreaming) { _, streaming in
            if !streaming, activeLiveReplyId == nil, !isMuted, !recorder.isRecording, !recorder.liveAudioInterrupted, !recorder.liveAudioResumeBlocked,
               speaker.speakingMessageId == nil, store.pendingLocalApprovalsByConv[conv.id] == nil {
                startContinuousListening()
            }
        }
        .onChange(of: store.liveVoiceSettings.turnPace) { _, pace in
            recorder.autoCommitSilenceSeconds = pace.silenceSeconds
        }
        .onChange(of: store.liveVoiceSettings.selectedVoiceId) { _, _ in
            prewarmOnDeviceVoiceEngine()
        }
        .onChange(of: store.liveVoiceSettings.bargeInSensitivity) { _, nextSens in
            recorder.bargeInSensitivity = nextSens
        }
        .onChange(of: latestAssistant?.content ?? "") { _, _ in
            guard voiceApproval == nil, store.isStreaming, autoReadReplies, let reply = latestAssistant,
                  reply.id == activeLiveReplyId, !reply.content.isEmpty else { return }
            drainReadySpeechChunks(for: reply, flushAll: false)
        }
        // 即使首帧和末帧在一次 SwiftUI 刷新内到达，也按回复 ID 收尾一次。
        .onChange(of: store.isStreaming ? nil : latestAssistant?.id) { _, completedId in
            guard let completedId, completedId == activeLiveReplyId,
                  let reply = latestAssistant else { return }
            if autoReadReplies, !reply.content.isEmpty {
                drainReadySpeechChunks(for: reply, flushAll: true)
            }
            if activeStreamHasEnqueuedAudio {
                speaker.finishLiveStream()
            } else if !isMuted && !recorder.isRecording {
                startContinuousListening(clearMergeWindow: autoReadReplies)
            }
        }
        .onChange(of: recorder.bargeInVoiceOnsetAt) { previous, onset in
            // 快速文本回复结束时若正在验证声峰，等候选释放后再切换录音器。
            if previous != nil, onset == nil, !autoReadReplies, !store.isStreaming,
               recorder.isBargeInMonitoring, activeLiveReplyId != nil {
                startContinuousListening(clearMergeWindow: false)
            }
        }
        .onChange(of: autoReadReplies) { _, enabled in
            if !enabled {
                speaker.stop()
                activeStreamHasEnqueuedAudio = false
                if !isMuted && !store.isStreaming && !recorder.isRecording {
                    startContinuousListening()
                }
            }
        }
        .onDisappear {
            stopAll(playExitChime: false)
        }
    }

    // MARK: - Top Frosted Bar with Progressive Edge Blur

    private func topFloatingBar(
        dark: Bool,
        activeVoice: VoiceProfile,
        activeRoute: LiveVoiceModelRouteCandidate,
        isSpeaking: Bool
    ) -> some View {
        let fgColor: Color = dark ? .white : Color(hex: 0x111827)
        let pillFill: Color = dark ? Color.white.opacity(0.11) : Color.white.opacity(0.78)
        let pillStroke: Color = dark ? Color.white.opacity(0.16) : Color.black.opacity(0.08)

        return VStack(spacing: 8) {
            HStack(spacing: 8) {
                Button {
                    stopAll(playExitChime: false)
                    onOpenDrawer()
                } label: {
                    DshTwoLineMenuIcon()
                        .foregroundStyle(fgColor)
                        .frame(width: 42, height: 42)
                        .background(Circle().fill(pillFill))
                        .overlay(Circle().strokeBorder(pillStroke, lineWidth: 0.6))
                        .shadow(color: .black.opacity(dark ? 0.25 : 0.06), radius: 8, y: 2)
                }
                .buttonStyle(.plain)

                Spacer(minLength: 4)

                Button {
                    showQuickVoiceSheet = true
                } label: {
                    HStack(spacing: 7) {
                        LiveSpeakerOrb(palette: activeVoice.orbPalette, isSpeaking: isSpeaking, speaker: speaker)
                        Text(activeVoice.name)
                            .font(.subheadline.weight(.semibold))
                            .lineLimit(1)
                        Text("·")
                            .foregroundStyle(fgColor.opacity(0.4))
                        HStack(spacing: 2) {
                            Image(systemName: "bolt.fill")
                                .font(.system(size: 10, weight: .bold))
                                .foregroundStyle(Color(hex: 0xF59E0B))
                            Text(activeRoute.displayTitle)
                                .font(.caption.weight(.medium))
                                .lineLimit(1)
                        }
                        Image(systemName: "chevron.down")
                            .font(.system(size: 10, weight: .semibold))
                            .foregroundStyle(fgColor.opacity(0.65))
                    }
                    .foregroundStyle(fgColor)
                    .padding(.horizontal, 14)
                    .padding(.vertical, 9)
                    .background(Capsule().fill(pillFill))
                    .overlay(Capsule().strokeBorder(pillStroke, lineWidth: 0.6))
                    .shadow(color: .black.opacity(dark ? 0.25 : 0.06), radius: 8, y: 2)
                }
                .buttonStyle(.plain)

                Spacer(minLength: 4)

                Menu {
                    Button(store.t("切换音色与克隆声音"), systemImage: "waveform.and.mic") {
                        showQuickVoiceSheet = true
                    }
                    Button(store.t("语音引擎设置"), systemImage: "slider.horizontal.3") {
                        stopAll(playExitChime: false)
                        onOpenVoiceSettings()
                    }
                    Toggle(store.t("音字同步显示"), isOn: Binding(
                        get: { store.liveVoiceSettings.syncTextWithSpeech },
                        set: { val in
                            var next = store.liveVoiceSettings
                            next.syncTextWithSpeech = val
                            store.updateLiveVoiceSettings(next)
                        }
                    ))
                    Toggle(store.t("实时会话交互提示音"), isOn: Binding(
                        get: { store.liveVoiceSettings.playLiveChimes },
                        set: { val in
                            var next = store.liveVoiceSettings
                            next.playLiveChimes = val
                            store.updateLiveVoiceSettings(next)
                        }
                    ))
                    Toggle(store.t("自动朗读回复"), isOn: $autoReadReplies)
                    Button(store.t("键盘实时输入"), systemImage: "keyboard") {
                        DshKeyboardDismiss.suppressBriefly()
                        withAnimation(.snappy) {
                            showInlineInput.toggle()
                            liveInputFocused = showInlineInput
                        }
                    }
                    Button(store.t("选择模型"), systemImage: "cpu") {
                        stopAll(playExitChime: false)
                        onOpenModelPicker()
                    }
                    if store.isTemporaryChat {
                        Divider()
                        Button(store.t("退出临时对话"), systemImage: "xmark.circle", role: .destructive) {
                            stopAll(playExitChime: false)
                            store.toggleTemporaryChat()
                            dismiss()
                        }
                    }
                } label: {
                    Image(systemName: "ellipsis")
                        .font(.body.weight(.semibold))
                        .foregroundStyle(fgColor)
                        .frame(width: 42, height: 42)
                        .background(Circle().fill(pillFill))
                        .overlay(Circle().strokeBorder(pillStroke, lineWidth: 0.6))
                        .shadow(color: .black.opacity(dark ? 0.25 : 0.06), radius: 8, y: 2)
                }
            }

            if store.isTemporaryChat {
                let tempAccent = Color(dsh: store.resolvedAccent(dark: dark).seedColor(dark: dark))
                HStack(spacing: 6) {
                    DshTemporaryChatIcon(isActive: true, accent: tempAccent)
                        .scaleEffect(0.66)
                        .frame(width: 14, height: 14)
                    Text(store.t("临时对话 · 不保存记录"))
                        .font(.caption2.weight(.semibold))
                        .foregroundStyle(tempAccent)
                }
                .padding(.horizontal, 12)
                .padding(.vertical, 5)
                .background(Capsule().fill(pillFill))
                .overlay(
                    Capsule().strokeBorder(
                        tempAccent.opacity(0.45),
                        style: StrokeStyle(lineWidth: 1.0, dash: [3.5, 2.5])
                    )
                )
            }
        }
        .padding(.horizontal, 16)
        .padding(.top, 8)
        .padding(.bottom, 14)
        .background(alignment: .top) {
            let baseTint: Color = dark ? Color(hex: 0x070B14) : Color(hex: 0xF8FAFC)
            ZStack {
                Rectangle()
                    .fill(.regularMaterial)
                    .mask(
                        LinearGradient(
                            stops: [
                                .init(color: .black, location: 0.00),
                                .init(color: .black, location: 0.62),
                                .init(color: .black.opacity(0.68), location: 0.80),
                                .init(color: .clear, location: 1.00),
                            ],
                            startPoint: .top,
                            endPoint: .bottom
                        )
                    )
                LinearGradient(
                    stops: [
                        .init(color: baseTint.opacity(dark ? 0.90 : 0.88), location: 0.00),
                        .init(color: baseTint.opacity(dark ? 0.72 : 0.70), location: 0.56),
                        .init(color: baseTint.opacity(dark ? 0.34 : 0.30), location: 0.78),
                        .init(color: .clear, location: 1.00),
                    ],
                    startPoint: .top,
                    endPoint: .bottom
                )
            }
            .frame(height: store.isTemporaryChat ? 174 : 142)
            .ignoresSafeArea(edges: .top)
            .allowsHitTesting(false)
        }
    }

    // MARK: - Live Message Row (User Bubble / Weather Card / Audio-Synced Text / Source Chips)

    @ViewBuilder
    private func liveMessageRow(msg: ChatMessage, dark: Bool) -> some View {
        if msg.role == .user {
            HStack {
                Spacer(minLength: 56)
                Text(msg.content)
                    .font(.body)
                    .foregroundStyle(dark ? Color.white : Color(hex: 0x111827))
                    .padding(.horizontal, 16)
                    .padding(.vertical, 11)
                    .background(
                        RoundedRectangle(cornerRadius: 20, style: .continuous)
                            .fill(dark ? Color.white.opacity(0.12) : Color(hex: 0xEEF2F7))
                    )
            }
        } else {
            let isCurrentLiveTurn = (msg.id == activeLiveReplyId)
            let isSyncWaitingAudio = isCurrentLiveTurn
                && store.liveVoiceSettings.syncTextWithSpeech
                && autoReadReplies
                && !speaker.isActivelyPlayingAudio
                && (speaker.speakingMessageId != msg.id || speaker.revealedSpokenText.isEmpty)
                && (store.isStreaming || speaker.speakingMessageId == msg.id)

            let displayText: String = {
                if isCurrentLiveTurn && store.liveVoiceSettings.syncTextWithSpeech && autoReadReplies {
                    if speaker.isActivelyPlayingAudio || speaker.speakingMessageId == msg.id {
                        return speaker.revealedSpokenText
                    }
                    if store.isStreaming {
                        return ""
                    }
                }
                return ChatFollowUpAdvisor.stripMarkdownForSpeech(msg.content)
            }()

            let weatherCard = msg.weatherCard
            let sourceChips: [LiveSourceChip] = {
                var chips = LiveSourceExtractor.extractSources(from: msg.content)
                if let wc = weatherCard, let u = URL(string: wc.sourceURL), !chips.contains(where: { $0.domain == wc.sourceDomain }) {
                    chips.insert(LiveSourceChip(domain: wc.sourceDomain, url: u), at: 0)
                }
                return chips
            }()

            VStack(alignment: .leading, spacing: 12) {
                if let weatherCard {
                    LiveWeatherCardView(snapshot: weatherCard, dark: dark)
                        .transition(.opacity.combined(with: .move(edge: .top)))
                }

                if isCurrentLiveTurn, let toolStatus {
                    Label(toolStatus, systemImage: "wrench.and.screwdriver")
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                } else if isSyncWaitingAudio {
                    LiveThinkingOrbitDots(dark: dark)
                        .padding(.vertical, 4)
                } else if !displayText.isEmpty {
                    Button {
                        if isCurrentLiveTurn && (speaker.speakingMessageId != nil || store.isStreaming) {
                            bargeInAndListen()
                        }
                    } label: {
                        Text(displayText)
                            .font(.body)
                            .lineSpacing(5)
                            .foregroundStyle(dark ? Color.white.opacity(0.92) : Color(hex: 0x111827))
                            .multilineTextAlignment(.leading)
                            .frame(maxWidth: .infinity, alignment: .leading)
                    }
                    .buttonStyle(.plain)
                }
                if let errBanner = msg.errorBanner, !errBanner.isEmpty {
                    Text(errBanner)
                        .font(.caption)
                        .foregroundStyle(.red)
                        .padding(.horizontal, 12)
                        .padding(.vertical, 8)
                        .background(RoundedRectangle(cornerRadius: 12).fill(Color.red.opacity(0.12)))
                }

                // ChatGPT-style interactive Place Recommendation Cards (tap to jump to 高德地图 / 百度 / Google / Apple Maps!)
                if !msg.deliveredPlaces.isEmpty {
                    LivePlaceCardsSection(
                        places: msg.deliveredPlaces,
                        dark: dark,
                        onOpenWebsite: { url in
                            browserSourceURL = url
                        },
                        onCopyToast: { msgText in
                            withAnimation(.snappy) { placeToastText = msgText }
                            Task {
                                try? await Task.sleep(for: .seconds(2.0))
                                withAnimation(.easeOut) {
                                    if placeToastText == msgText { placeToastText = nil }
                                }
                            }
                        }
                    )
                    .transition(.opacity.combined(with: .move(edge: .top)))
                }

                // Gemini-style clickable source attribution pills (`🌐 kuku.baidu.com`, `🌐 weather.apple.com`)
                if !sourceChips.isEmpty && !isSyncWaitingAudio {
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 8) {
                            ForEach(sourceChips) { chip in
                                Button {
                                    browserSourceURL = chip.url
                                } label: {
                                    HStack(spacing: 5) {
                                        Image(systemName: "globe")
                                            .font(.system(size: 11, weight: .medium))
                                            .foregroundStyle(Color(hex: 0x2563EB))
                                        Text(chip.domain)
                                            .font(.caption.weight(.medium))
                                            .foregroundStyle(dark ? Color.white.opacity(0.84) : Color(hex: 0x334155))
                                    }
                                    .padding(.horizontal, 10)
                                    .padding(.vertical, 5)
                                    .background(
                                        Capsule().fill(dark ? Color.white.opacity(0.09) : Color.black.opacity(0.05))
                                    )
                                }
                                .buttonStyle(.plain)
                            }
                        }
                    }
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
    }

    private func inlinePromptBar(dark: Bool) -> some View {
        HStack(spacing: 8) {
            TextField(store.t("问问 DSH"), text: $liveDraftText)
                .font(.subheadline)
                .foregroundStyle(dark ? .white : Color(hex: 0x111827))
                .focused($liveInputFocused)
                .submitLabel(.send)
                .onSubmit { sendLiveDraft() }
            Button {
                sendLiveDraft()
            } label: {
                Image(systemName: "arrow.up")
                    .font(.system(size: 13, weight: .bold))
                    .foregroundStyle(.white)
                    .frame(width: 30, height: 30)
                    .background(Circle().fill(Color(hex: 0x2563EB)))
            }
            .buttonStyle(.plain)
            .disabled(liveDraftText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 9)
        .background(Capsule().fill(dark ? Color.white.opacity(0.13) : Color.white.opacity(0.90)))
        .overlay(Capsule().strokeBorder(dark ? Color.white.opacity(0.18) : Color.black.opacity(0.08), lineWidth: 0.7))
        .shadow(color: .black.opacity(dark ? 0.25 : 0.07), radius: 10, y: 3)
    }

    // MARK: - Live Conversation Turn Orchestration

    private func commitRecognizedSpeech(_ rawText: String, language: LiveDetectedLanguage?) {
        var text = rawText
        if Date() < echoGuardUntil, !echoGuardText.isEmpty {
            let guardRef = echoGuardText
            echoGuardUntil = .distantPast
            func dropAsEcho() {
                print("[DSH-LIVE] final echo gate silently dropped self-echo")
                discardInput()
                _ = recorder.finishTurnKeepingWarmEngine()
                if !isMuted { startContinuousListening() }
            }
            if LiveVoiceBargeInFilter.isLikelyAssistantEcho(userText: text, assistantSpoken: guardRef) {
                dropAsEcho()
                return
            }
            if !LiveVoiceBargeInFilter.isPureStopCommand(text) {
                text = LiveVoiceBargeInFilter.stripLeadingEcho(userText: text, assistantSpoken: guardRef)
                guard LiveVoiceBargeInFilter.hasRecognizedSpeech(text) else {
                    dropAsEcho()
                    return
                }
                if !LiveVoiceBargeInFilter.isPureStopCommand(text),
                   LiveVoiceBargeInFilter.isLikelyAssistantEcho(userText: text, assistantSpoken: guardRef) {
                    dropAsEcho()
                    return
                }
            }
        }
        guard LiveVoiceBargeInFilter.hasRecognizedSpeech(text) else {
            discardInput()
            _ = recorder.finishTurnKeepingWarmEngine()
            if !isMuted { startContinuousListening() }
            return
        }
        if LiveVoiceBargeInFilter.isPureStopCommand(text) {
            clearMergeWindow()
            interruptLiveReply(cancelStream: true)
            startContinuousListening()
            return
        }
        let input = LiveUtteranceSanitizer.recognizedInput(text, interrupted: interruptedInput)
        // 先清窗，随后由 commitLiveUtterance 统一取消旧流并发送。
        if input.replacesTurn { clearMergeWindow() }
        let spoken = input.text
        let merge = continuationStartedAt.map { canMerge(startedAt: $0) } ?? false
        let separator = lastCommittedUserText.last?.isASCII == true && spoken.first?.isASCII == true ? " " : ""
        let combined = merge ? lastCommittedUserText + separator + spoken : spoken
        let previousId = merge ? lastCommittedUserMsgId : nil
        commitLiveUtterance(combined, detectedLanguage: language ?? LiveSpeechLanguageDetector.detect(text: combined), mergingUserId: previousId)
    }

    private func commitLiveUtterance(_ rawText: String, detectedLanguage: LiveDetectedLanguage? = nil, mergingUserId: String? = nil) {
        let text = rawText.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !text.isEmpty else { return }
        let userSpokenLang = detectedLanguage ?? LiveSpeechLanguageDetector.detect(text: text)
        let resolution = LiveReplyLanguageDirective.resolve(
            utterance: text,
            spokenLanguage: userSpokenLang,
            currentSessionOverride: sessionReplyLanguageOverride
        )
        sessionReplyLanguageOverride = resolution.nextSessionOverride
        let replyTargetLang = resolution.effectiveReplyLanguage
        activeTurnLanguage = replyTargetLang ?? userSpokenLang

        discardInput()
        turnStartedAt = Date()
        interruptLiveReply(cancelStream: true)
        _ = recorder.finishTurnKeepingWarmEngine()

        if store.liveVoiceSettings.playLiveChimes {
            recorder.playLiveChime(.thinking)
        }

        dispatchLLMUtterance(
            text,
            userSpokenLanguage: userSpokenLang,
            replyLanguage: replyTargetLang,
            isUserLocked: resolution.isUserLocked,
            flexibleTurn: resolution.directive == .oneTurnFlexible,
            mergingUserId: mergingUserId,
            userInputIsSpeech: detectedLanguage != nil
        )
    }

    private func dispatchLLMUtterance(
        _ text: String,
        userSpokenLanguage: LiveDetectedLanguage,
        replyLanguage: LiveDetectedLanguage?,
        isUserLocked: Bool,
        flexibleTurn: Bool,
        mergingUserId: String?,
        userInputIsSpeech: Bool
    ) {
        store.sendLiveVoicePrompt(
            text,
            detectedLanguage: replyLanguage,
            isUserLockedReplyLanguage: isUserLocked,
            flexibleLanguageTurn: flexibleTurn,
            mergingUserId: mergingUserId
        )
        if userInputIsSpeech {
            lastCommittedUserMsgId = store.activeConversation.messages.dropLast().last?.id
            lastCommittedUserText = text
            lastCommittedAt = turnStartedAt
            scheduleMergeTimeout()
        }
        guard !recorder.liveAudioInterrupted else { return }
        activeLiveReplyId = store.activeConversation.messages.last(where: { $0.role == .assistant })?.id
        if !isMuted {
            // Keep barge-in ASR listening in the user's spoken language (e.g. Chinese) even when the AI replies in English!
            recorder.startBargeInMonitoring(
                locale: userSpokenLanguage.speechLocale,
                language: store.languagePreference,
                assistantText: ""
            )
        }
    }

    private func drainReadySpeechChunks(for reply: ChatMessage, flushAll: Bool) {
        let extracted = LiveVoiceSentenceChunker.extractReadyChunks(
            fromRawMarkdown: reply.content,
            spokenCharCount: spokenCharOffset,
            flushAll: flushAll
        )
        guard !extracted.chunks.isEmpty else {
            spokenCharOffset = extracted.nextSpokenCharCount
            return
        }
        if !activeStreamHasEnqueuedAudio {
            let plainSoFar = ChatFollowUpAdvisor.stripMarkdownForSpeech(reply.content)
            let replyLang = LiveSpeechLanguageDetector.detect(text: plainSoFar)
            // If the user explicitly locked a non-Chinese reply language (e.g. Japanese), keep it even if
            // the opening clause starts with Kanji (e.g. "今日、厦門...") before Hiragana/Katakana appears!
            let effectiveLang: LiveDetectedLanguage = {
                if let locked = sessionReplyLanguageOverride {
                    if locked == .ja && replyLang == .zh && plainSoFar.count < 16 {
                        return locked
                    }
                    return locked
                }
                return (plainSoFar.count >= 4) ? replyLang : (activeTurnLanguage ?? replyLang)
            }()
            if !isMuted && !recorder.isBargeInMonitoring && voiceApproval == nil {
                recorder.startBargeInMonitoring(
                    locale: store.resolvedSpeechLocale,
                    language: store.languagePreference,
                    assistantText: ""
                )
            }
            speaker.beginLiveStream(
                messageId: reply.id,
                locale: effectiveLang.speechLocale,
                keepLiveAudioSession: true,
                expressive: store.makeExpressiveTTSConfig(targetLanguage: effectiveLang)
            )
            activeStreamHasEnqueuedAudio = true
        }
        for chunk in extracted.chunks {
            speaker.enqueueLiveSentence(chunk)
        }
        spokenCharOffset = extracted.nextSpokenCharCount
    }

    private func sendLiveDraft() {
        let text = liveDraftText.trimmingCharacters(in: .whitespacesAndNewlines)
        guard LiveVoiceASRFusion.hasMeaningfulSpeechContent(text) else { return }
        liveDraftText = ""
        liveInputFocused = false
        withAnimation(.snappy) { showInlineInput = false }
        commitLiveUtterance(text)
    }

    private func resumeLiveAudioIfAllowed() {
        guard !recorder.liveAudioInterrupted, !recorder.liveAudioResumeBlocked,
              !isMuted, voiceApproval == nil else { return }
        if store.isConversationStreaming(store.activeConversation.id) {
            recorder.startBargeInMonitoring(locale: store.resolvedSpeechLocale, language: store.languagePreference, assistantText: "")
        } else if speaker.speakingMessageId == nil {
            startContinuousListening()
        }
    }

    private func startContinuousListening(clearMergeWindow: Bool = true, userInitiated: Bool = false) {
        // 自动恢复聆听时仍需用刚结束的播报核对首次提交。
        if clearMergeWindow { discardInput(preservingEchoGuard: !userInitiated) }
        else if recorder.bargeInVoiceOnsetAt != nil { return }
        guard !isMuted, userInitiated || (!recorder.liveAudioInterrupted && !recorder.liveAudioResumeBlocked), voiceApproval == nil else { return }
        resumeListeningTask?.cancel()
        speaker.stop()
        recorder.startRecording(
            locale: store.resolvedSpeechLocale,
            language: store.languagePreference,
            continuousLive: true,
            clearInterruptionBlock: userInitiated
        )
    }

    private func stopLivePlayback() {
        resumeListeningTask?.cancel()
        speaker.stop()
        activeLiveReplyId = nil
        spokenCharOffset = 0
        activeStreamHasEnqueuedAudio = false
    }

    private func interruptLiveReply(cancelStream: Bool) {
        stopLivePlayback()
        guard cancelStream else { return }
        if store.isStreaming {
            store.stopStreaming()
        }
    }

    private func bargeInFromVoice(_ event: VoiceBargeInEvent) {
        #if canImport(UIKit)
        UIImpactFeedbackGenerator(style: .light).impactOccurred()
        #endif
        let activeTurnPlayback = speaker.playbackStartedAt.map { $0 >= turnStartedAt } ?? false
        let hadActivePlayback = event.hadActivePlayback || speaker.isActivelyPlayingAudio || activeTurnPlayback
        let candidateRef = !event.echoReference.isEmpty ? event.echoReference : speaker.recentEchoReference
        if hadActivePlayback && !candidateRef.isEmpty {
            echoGuardText = candidateRef
            echoGuardUntil = Date().addingTimeInterval(8.0)
        } else if Date() >= echoGuardUntil {
            echoGuardText = ""
            echoGuardUntil = .distantPast
        }
        interruptedInput = true
        let replaces = LiveUtteranceSanitizer.recognizedInput(event.transcript, interrupted: true).replacesTurn
        if !replaces && canMerge(startedAt: event.startedAt) {
            continuationStartedAt = event.startedAt
        } else {
            clearMergeWindow()
        }
        isVoiceBargeInDrafting = store.isStreaming && continuationStartedAt == nil && !replaces
        interruptLiveReply(cancelStream: continuationStartedAt != nil || replaces)
        isMuted = false
        recorder.promoteBargeInToActiveListening(
            interruptedPlayback: hadActivePlayback || Date() < echoGuardUntil, voiceOnsetAt: event.startedAt
        )
    }

    private func bargeInAndListen() {
        #if canImport(UIKit)
        UIImpactFeedbackGenerator(style: .light).impactOccurred()
        #endif
        interruptLiveReply(cancelStream: true)
        isMuted = false
        startContinuousListening(userInitiated: true)
        interruptedInput = true
    }

    private func handleLiveMicButton() {
        if speaker.speakingMessageId != nil || (store.isStreaming && activeLiveReplyId != nil) {
            bargeInAndListen()
            return
        }
        if isMuted {
            isMuted = false
            startContinuousListening(userInitiated: true)
            return
        }
        if recorder.isRecording {
            if recorder.commitActiveSenseVoiceTurnNow() {
                return
            }
            let spoken = recorder.finishTurnKeepingWarmEngine()
            if LiveVoiceBargeInFilter.hasRecognizedSpeech(spoken) {
                commitRecognizedSpeech(spoken, language: recorder.detectedLiveLanguage)
            } else {
                _ = recorder.stopRecording(deactivateSession: false)
                discardInput()
                isMuted = true
            }
        } else if recorder.isAudioMonitoringOnly || recorder.isBargeInMonitoring {
            _ = recorder.stopRecording(deactivateSession: false)
            discardInput()
            isMuted = true
        } else {
            startContinuousListening(userInitiated: true)
        }
    }

    private func prewarmOnDeviceVoiceEngine() {
        let cfg = store.makeExpressiveTTSConfig()
        guard cfg.engine.isOnDevice, let modelDir = cfg.onDeviceModelDir else { return }
        OnDeviceVoiceEngine.shared.warmUpIfNeeded(
            engine: cfg.engine,
            modelDir: modelDir,
            voice: cfg.voice,
            referenceAudioURL: cfg.referenceAudioURL
        )
    }

    private func scrollToBottom(_ proxy: ScrollViewProxy) {
        withAnimation(.easeOut(duration: 0.22)) {
            proxy.scrollTo("live-bottom-anchor", anchor: .bottom)
        }
    }

    private func stopAll(playExitChime: Bool) {
        recorder.setContinuousLiveSessionActive(false)
        clearMergeWindow()
        resumeListeningTask?.cancel()
        resumeListeningTask = nil
        sessionReplyLanguageOverride = nil
        activeTurnLanguage = nil
        recorder.onAutoCommitUtterance = nil
        recorder.onAutoCommitMultilingualUtterance = nil
        recorder.onBargeInSoftDuck = nil
        recorder.onVoiceBargeIn = nil
        recorder.onDiscardedUtterance = nil
        recorder.onListeningSpeechStart = nil
        recorder.onLiveAudioInterrupted = nil
        recorder.onLiveAudioResumeRequested = nil
        speaker.onFinishSpeaking = nil
        speaker.duplexAudioHost = nil
        _ = recorder.stopRecording(deactivateSession: true)
        speaker.stop()
        BackgroundStreamKeepAlive.shared.isLiveVoiceAudioActive = false
        if playExitChime {
            recorder.playLiveChime(.exit)
        }
        store.liveVoiceSessionRouteOverride = nil
        // Keep neural models warm briefly for quick re-entry, then free ~1.6 GB of Metal/ONNX RAM automatically.
        OnDeviceVoiceEngine.shared.scheduleIdleUnload(after: 45)
        OnDeviceSenseVoiceRecognizer.shared.scheduleIdleUnload(after: 45)
    }
}

// MARK: - Adaptive Light / Dark Pastel & Luminous Aurora Backdrop

private struct LiveSpeakerOrb: View {
    let palette: VoiceOrbPalette
    let isSpeaking: Bool
    let speaker: NativeSpeechSpeaker

    var body: some View {
        VoiceOrbView(palette: palette, size: 18, isActive: isSpeaking, pulseLevel: speaker.outputAudioLevel)
    }
}

private struct LiveAdaptiveAuroraBackdrop: View {
    let dark: Bool
    let phase: DSHLiveVoiceView.VisualPhase
    let isMicActive: Bool
    let recorder: NativeVoiceRecorder
    let speaker: NativeSpeechSpeaker
    private var audioEnergy: Double { phase == .speaking ? Double(speaker.outputAudioLevel) : (isMicActive ? Double(recorder.audioLevel) : 0.0) }
    let orbPalette: VoiceOrbPalette

    var body: some View {
        let isThinking = (phase == .thinking)
        ZStack {
            (dark ? Color(hex: 0x070B14) : Color(hex: 0xF8FAFC))
                .ignoresSafeArea()

            // Paused when not thinking -> ZERO idle TimelineView wakeups; single-pass RadialGradients eliminate
            // 4 full-screen Gaussian blur passes that previously competed with OmniVoice Metal GPU inference!
            TimelineView(.animation(minimumInterval: 1.0 / 24.0, paused: !isThinking)) { timeline in
                let t = timeline.date.timeIntervalSinceReferenceDate
                let drift = isThinking ? sin(t * 1.4) * 55.0 : 0.0
                let baseAlpha: Double = dark ? 0.34 : 0.26

                GeometryReader { geo in
                    let w = geo.size.width
                    let h = geo.size.height

                    if isThinking {
                        let d1 = w * 1.35
                        Circle()
                            .fill(
                                RadialGradient(
                                    stops: [
                                        .init(color: Color(hex: 0x60A5FA).opacity(dark ? 0.24 : 0.20), location: 0.0),
                                        .init(color: Color(hex: 0x60A5FA).opacity(0.0), location: 1.0),
                                    ],
                                    center: .center,
                                    startRadius: 0,
                                    endRadius: d1 * 0.5
                                )
                            )
                            .frame(width: d1, height: d1)
                            .position(x: w * 0.25 + drift, y: h * 0.32)

                        let d2 = w * 1.25
                        Circle()
                            .fill(
                                RadialGradient(
                                    stops: [
                                        .init(color: Color(hex: 0x34D399).opacity(dark ? 0.18 : 0.16), location: 0.0),
                                        .init(color: Color(hex: 0x34D399).opacity(0.0), location: 1.0),
                                    ],
                                    center: .center,
                                    startRadius: 0,
                                    endRadius: d2 * 0.5
                                )
                            )
                            .frame(width: d2, height: d2)
                            .position(x: w * 0.78 - drift, y: h * 0.48)

                        let d3 = w * 1.10
                        Circle()
                            .fill(
                                RadialGradient(
                                    stops: [
                                        .init(color: Color(hex: 0xFBBF24).opacity(dark ? 0.14 : 0.14), location: 0.0),
                                        .init(color: Color(hex: 0xFBBF24).opacity(0.0), location: 1.0),
                                    ],
                                    center: .center,
                                    startRadius: 0,
                                    endRadius: d3 * 0.5
                                )
                            )
                            .frame(width: d3, height: d3)
                            .position(x: w * 0.52 + drift * 0.6, y: h * 0.18)
                    }

                    // Bottom Horizon Glow (smooth Gaussian-falloff scaled circle — ZERO hard ellipse clipping edges!)
                    let glowD = max(w * 1.45, h * 0.62)
                    let glowAlpha = baseAlpha + audioEnergy * 0.28
                    Circle()
                        .fill(
                            RadialGradient(
                                stops: isThinking
                                    ? [
                                        .init(color: Color(hex: 0x2DD4BF).opacity(glowAlpha), location: 0.0),
                                        .init(color: Color(hex: 0x3B82F6).opacity(glowAlpha * 0.72), location: 0.24),
                                        .init(color: Color(hex: 0x3B82F6).opacity(glowAlpha * 0.36), location: 0.50),
                                        .init(color: Color(hex: 0xF59E0B).opacity(glowAlpha * 0.12), location: 0.74),
                                        .init(color: Color(hex: 0xF59E0B).opacity(0.0), location: 0.98),
                                    ]
                                    : [
                                        .init(color: Color(hex: 0x2563EB).opacity(glowAlpha), location: 0.0),
                                        .init(color: Color(hex: 0x38BDF8).opacity(glowAlpha * 0.70), location: 0.24),
                                        .init(color: Color(hex: 0x60A5FA).opacity(glowAlpha * 0.34), location: 0.50),
                                        .init(color: Color(hex: 0x60A5FA).opacity(glowAlpha * 0.10), location: 0.74),
                                        .init(color: Color(hex: 0x60A5FA).opacity(0.0), location: 0.98),
                                    ],
                                center: .center,
                                startRadius: 0,
                                endRadius: glowD * 0.49
                            )
                        )
                        .frame(width: glowD, height: glowD)
                        .scaleEffect(x: 1.25, y: 0.66)
                        .position(x: w * 0.5, y: h * 0.96)
                        .animation(.easeOut(duration: 0.16), value: audioEnergy)
                }
            }
            .ignoresSafeArea()
        }
    }
}

// MARK: - Gemini 3-Dot Orbiting Thinking Indicator (`∴`)

private struct LiveThinkingOrbitDots: View {
    let dark: Bool

    var body: some View {
        TimelineView(.animation(minimumInterval: 1.0 / 30.0)) { timeline in
            let t = timeline.date.timeIntervalSinceReferenceDate * 3.4
            HStack(spacing: 4) {
                ForEach(0..<3, id: \.self) { idx in
                    let angle = t + Double(idx) * (2.0 * .pi / 3.0)
                    let yOffset = sin(angle) * 3.5
                    let scale = 0.78 + 0.28 * (0.5 + 0.5 * cos(angle))
                    Circle()
                        .fill(dark ? Color.white.opacity(0.85) : Color(hex: 0x1E293B).opacity(0.82))
                        .frame(width: 5.5, height: 5.5)
                        .scaleEffect(scale)
                        .offset(y: yOffset)
                }
            }
            .frame(height: 18)
            .padding(.leading, 4)
        }
    }
}

// MARK: - Gemini Signature Luminous Bottom Liquid Glass Capsule

private struct LiveBottomGlassCapsule: View {
    let dark: Bool
    let phase: DSHLiveVoiceView.VisualPhase
    let statusLabel: String
    let isMuted: Bool
    let isMicActive: Bool
    let recorder: NativeVoiceRecorder
    let speaker: NativeSpeechSpeaker
    private var audioEnergy: Double { phase == .speaking ? Double(speaker.outputAudioLevel) : (isMicActive ? Double(recorder.audioLevel) : 0.0) }
    let onTapPlus: () -> Void
    let onTapCamera: () -> Void
    let onTapCenter: () -> Void
    let onTapMic: () -> Void
    let onTapClose: () -> Void

    var body: some View {
        let isThinking = (phase == .thinking)
        let iconColor: Color = dark ? .white.opacity(0.92) : Color(hex: 0x111827)

        TimelineView(.animation(minimumInterval: 1.0 / 24.0, paused: !isThinking)) { timeline in
            let shift = isThinking ? CGFloat(sin(timeline.date.timeIntervalSinceReferenceDate * 1.9) * 0.35) : 0.0

            HStack(spacing: 12) {
                Button(action: onTapPlus) {
                    Image(systemName: "plus")
                        .font(.system(size: 19, weight: .regular))
                        .foregroundStyle(iconColor)
                        .frame(width: 36, height: 36)
                }
                .buttonStyle(.plain)

                Button(action: onTapCamera) {
                    Image(systemName: "video")
                        .font(.system(size: 17, weight: .regular))
                        .foregroundStyle(iconColor)
                        .frame(width: 36, height: 36)
                }
                .buttonStyle(.plain)

                Spacer(minLength: 4)

                Button(action: onTapCenter) {
                    Text(statusLabel)
                        .font(.body.weight(.medium))
                        .foregroundStyle(dark ? .white.opacity(0.88) : Color(hex: 0x334155))
                        .lineLimit(1)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)

                Spacer(minLength: 4)

                Button(action: onTapMic) {
                    let micIcon: String = {
                        if isMuted { return "mic.slash" }
                        if phase == .speaking || isMicActive { return "mic.fill" }
                        return "mic"
                    }()
                    ZStack {
                        if isMicActive && !isMuted {
                            Circle()
                                .fill(Color(hex: 0x3B82F6).opacity(0.18 + audioEnergy * 0.22))
                                .frame(width: 34, height: 34)
                        }
                        Image(systemName: micIcon)
                            .font(.system(size: 17, weight: .semibold))
                            .foregroundStyle(isMuted ? iconColor.opacity(0.4) : (isMicActive ? Color(hex: 0x2563EB) : iconColor))
                    }
                    .frame(width: 36, height: 36)
                }
                .buttonStyle(.plain)

                Button(action: onTapClose) {
                    Image(systemName: "xmark")
                        .font(.system(size: 17, weight: .medium))
                        .foregroundStyle(iconColor)
                        .frame(width: 36, height: 36)
                }
                .buttonStyle(.plain)
                .accessibilityIdentifier("btn_live_close")
            }
            .padding(.horizontal, 14)
            .padding(.vertical, 11)
            .background(
                ZStack {
                    Capsule()
                        .fill(dark ? AnyShapeStyle(.ultraThinMaterial) : AnyShapeStyle(Color.white.opacity(0.82)))
                    // Lower luminous aurora ribbon inside glass capsule (matches Gemini 00:00-01:22)
                    Capsule()
                        .fill(
                            LinearGradient(
                                stops: isThinking
                                    ? [
                                        .init(color: Color.clear, location: 0.42),
                                        .init(color: Color(hex: 0x3B82F6).opacity(0.32), location: 0.72),
                                        .init(color: Color(hex: 0x10B981).opacity(0.42), location: 0.88),
                                        .init(color: Color(hex: 0xF59E0B).opacity(0.50), location: 1.0),
                                    ]
                                    : [
                                        .init(color: Color.clear, location: 0.45),
                                        .init(color: Color(hex: 0x60A5FA).opacity(0.26 + audioEnergy * 0.22), location: 0.78),
                                        .init(color: Color(hex: 0x2563EB).opacity(0.45 + audioEnergy * 0.28), location: 1.0),
                                    ],
                                startPoint: UnitPoint(x: 0.5 + shift, y: 0.0),
                                endPoint: UnitPoint(x: 0.5 - shift, y: 1.0)
                            )
                        )
                    Capsule()
                        .strokeBorder(
                            LinearGradient(
                                colors: isThinking
                                    ? [Color.white.opacity(dark ? 0.24 : 0.85), Color(hex: 0x34D399).opacity(0.55), Color(hex: 0xFBBF24).opacity(0.65)]
                                    : [Color.white.opacity(dark ? 0.24 : 0.90), Color(hex: 0x60A5FA).opacity(0.60)],
                                startPoint: .top,
                                endPoint: .bottom
                            ),
                            lineWidth: 1.0
                        )
                }
            )
            .shadow(
                color: (isThinking ? Color(hex: 0x34D399) : Color(hex: 0x3B82F6)).opacity(dark ? 0.42 : 0.26),
                radius: 20,
                y: 6
            )
        }
    }
}

// MARK: - Gemini-Parity Interactive Live Weather Card (00:08 & 01:02)

struct LiveWeatherCardView: View {
    let snapshot: LiveWeatherCardSnapshot
    let dark: Bool
    @Environment(AppStore.self) private var store

    enum MetricTab: Int, CaseIterable {
        case temp = 0
        case precip = 1
        case wind = 2
    }

    @State private var useFahrenheit = false
    @State private var activeTab: MetricTab = .temp

    private func displayTemp(_ c: Int) -> Int {
        useFahrenheit ? Int(round(Double(c) * 9.0 / 5.0 + 32.0)) : c
    }

    private var weatherStrings: (high: String, low: String, rain: String, tabTemp: String, tabRain: String, tabWind: String) {
        switch snapshot.languageCode {
        case "ja":
            return ("最高", "最低", "降水", "気温", "降水", "風")
        case "ko":
            return ("최고", "최저", "강수", "기온", "강수", "바람")
        case "en", "es", "fr":
            return ("H", "L", "Rain", "Temp", "Rain", "Wind")
        default:
            return ("高", "低", "降水", "温度", "降水", "风")
        }
    }

    var body: some View {
        let primaryText: Color = dark ? .white : Color(hex: 0x111827)
        let secondaryText: Color = dark ? .white.opacity(0.65) : Color(hex: 0x64748B)
        let wText = weatherStrings

        VStack(alignment: .leading, spacing: 14) {
            Text(snapshot.locationHeader)
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(primaryText)

            HStack(alignment: .center, spacing: 14) {
                LiveWeatherSymbolIcon(symbol: snapshot.sfSymbol, dark: dark, fontSize: 44)
                    .frame(width: 54, height: 54)

                HStack(alignment: .center, spacing: 10) {
                    Text("\(displayTemp(snapshot.currentTempC))°")
                        .font(.system(size: 40, weight: .light).monospacedDigit())
                        .foregroundStyle(primaryText)
                    Button {
                        withAnimation(.snappy) { useFahrenheit.toggle() }
                    } label: {
                        HStack(spacing: 2) {
                            Text("°C")
                                .font(.caption.weight(!useFahrenheit ? .bold : .regular))
                                .foregroundStyle(!useFahrenheit ? primaryText : secondaryText.opacity(0.65))
                                .padding(.horizontal, 6)
                                .padding(.vertical, 3)
                                .background(Capsule().fill(!useFahrenheit ? (dark ? Color.white.opacity(0.16) : Color.black.opacity(0.08)) : Color.clear))
                            Text("°F")
                                .font(.caption.weight(useFahrenheit ? .bold : .regular))
                                .foregroundStyle(useFahrenheit ? primaryText : secondaryText.opacity(0.65))
                                .padding(.horizontal, 6)
                                .padding(.vertical, 3)
                                .background(Capsule().fill(useFahrenheit ? (dark ? Color.white.opacity(0.16) : Color.black.opacity(0.08)) : Color.clear))
                        }
                        .padding(2)
                        .background(Capsule().fill(dark ? Color.white.opacity(0.07) : Color.black.opacity(0.04)))
                    }
                    .buttonStyle(.plain)
                }
                Spacer()
            }

            VStack(alignment: .leading, spacing: 3) {
                Text(snapshot.conditionText)
                    .font(.subheadline.weight(.medium))
                    .foregroundStyle(primaryText)
                Text("\(wText.high): \(displayTemp(snapshot.highTempC))°  \(wText.low): \(displayTemp(snapshot.lowTempC))°  \(wText.rain): \(snapshot.precipProbability)%")
                    .font(.caption)
                    .foregroundStyle(secondaryText)
            }

            // Localized Metric tabs
            HStack(spacing: 8) {
                tabButton(wText.tabTemp, tab: .temp)
                tabButton(wText.tabRain, tab: .precip)
                tabButton(wText.tabWind, tab: .wind)
            }

            // Hourly forecast strip
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 16) {
                    ForEach(snapshot.hourlySlots) { slot in
                        VStack(spacing: 7) {
                            Text(slot.hourLabel)
                                .font(.caption.weight(.medium))
                                .foregroundStyle(primaryText)
                            LiveWeatherSymbolIcon(symbol: slot.sfSymbol, dark: dark, fontSize: 20)
                                .frame(height: 24)
                            if activeTab == .wind {
                                Text("\(slot.windKmh)")
                                    .font(.caption2.weight(.semibold).monospacedDigit())
                                    .foregroundStyle(Color(hex: 0x0EA5E9))
                                Text("km/h")
                                    .font(.system(size: 9))
                                    .foregroundStyle(secondaryText)
                            } else {
                                Text("\(slot.precipProbability)%")
                                    .font(.caption2.weight(.medium).monospacedDigit())
                                    .foregroundStyle(Color(hex: 0x2563EB))
                                Text("\(displayTemp(slot.tempC))°")
                                    .font(.caption.weight(activeTab == .temp ? .semibold : .regular).monospacedDigit())
                                    .foregroundStyle(primaryText)
                            }
                        }
                        .frame(minWidth: 38)
                    }
                }
                .padding(.vertical, 2)
            }

            if let legalURL = URL(string: snapshot.sourceURL) {
                Link(" Weather · " + store.t("法律声明"), destination: legalURL)
                    .font(.caption2)
                    .foregroundStyle(secondaryText)
            }
        }
        .padding(16)
        .background(
            RoundedRectangle(cornerRadius: 22, style: .continuous)
                .fill(dark ? Color.white.opacity(0.08) : Color.white.opacity(0.84))
        )
        .overlay(
            RoundedRectangle(cornerRadius: 22, style: .continuous)
                .strokeBorder(dark ? Color.white.opacity(0.12) : Color.black.opacity(0.06), lineWidth: 0.8)
        )
        .shadow(color: .black.opacity(dark ? 0.22 : 0.05), radius: 12, y: 4)
    }

    private func tabButton(_ title: String, tab: MetricTab) -> some View {
        let selected = (activeTab == tab)
        return Button {
            withAnimation(.snappy) { activeTab = tab }
        } label: {
            Text(title)
                .font(.caption.weight(.semibold))
                .foregroundStyle(selected ? (dark ? .white : Color(hex: 0x111827)) : (dark ? .white.opacity(0.6) : Color(hex: 0x64748B)))
                .padding(.horizontal, 12)
                .padding(.vertical, 6)
                .background(
                    Capsule().fill(selected ? (dark ? Color.white.opacity(0.16) : Color.black.opacity(0.08)) : Color.clear)
                )
        }
        .buttonStyle(.plain)
    }
}

/// High-contrast Light & Dark adaptive weather SF Symbol renderer so night moons (`moon.stars.fill`)
/// and clouds never disappear as white-on-white inside the airy Light Mode weather card.
private struct LiveWeatherSymbolIcon: View {
    let symbol: String
    let dark: Bool
    let fontSize: CGFloat

    var body: some View {
        let cloudColor: Color = dark ? Color(hex: 0xCBD5E1) : Color(hex: 0x64748B)
        let sunColor: Color = Color(hex: 0xF59E0B)
        let moonColor: Color = dark ? Color(hex: 0xA5B4FC) : Color(hex: 0x4F46E5)
        let rainColor: Color = dark ? Color(hex: 0x60A5FA) : Color(hex: 0x2563EB)
        let snowColor: Color = dark ? Color(hex: 0xBAE6FD) : Color(hex: 0x0EA5E9)

        switch symbol {
        case "sun.max.fill":
            Image(systemName: symbol)
                .font(.system(size: fontSize))
                .foregroundStyle(sunColor)
        case "moon.stars.fill", "moon.fill":
            Image(systemName: symbol)
                .symbolRenderingMode(.palette)
                .font(.system(size: fontSize))
                .foregroundStyle(moonColor, sunColor)
        case "cloud.sun.fill":
            Image(systemName: symbol)
                .symbolRenderingMode(.palette)
                .font(.system(size: fontSize))
                .foregroundStyle(cloudColor, sunColor)
        case "cloud.moon.fill":
            Image(systemName: symbol)
                .symbolRenderingMode(.palette)
                .font(.system(size: fontSize))
                .foregroundStyle(cloudColor, moonColor)
        case "cloud.rain.fill", "cloud.drizzle.fill", "cloud.heavyrain.fill":
            Image(systemName: symbol)
                .symbolRenderingMode(.palette)
                .font(.system(size: fontSize))
                .foregroundStyle(cloudColor, rainColor)
        case "cloud.bolt.rain.fill":
            Image(systemName: symbol)
                .symbolRenderingMode(.palette)
                .font(.system(size: fontSize))
                .foregroundStyle(cloudColor, sunColor)
        case "cloud.snow.fill":
            Image(systemName: symbol)
                .symbolRenderingMode(.palette)
                .font(.system(size: fontSize))
                .foregroundStyle(cloudColor, snowColor)
        default:
            Image(systemName: symbol)
                .font(.system(size: fontSize))
                .foregroundStyle(cloudColor)
        }
    }
}
