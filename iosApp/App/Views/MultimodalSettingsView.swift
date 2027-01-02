import AVFoundation
import DSHarnessCore
import SwiftUI
import UniformTypeIdentifiers
#if canImport(UIKit)
import UIKit
#endif

/// Full Android-parity Multimodal Settings (`MultimodalSettingsSection.kt`):
/// - Image / Music / Video sources: Unconfigured / Existing API Provider (auto-initializes providerId!) / Independent Custom API
/// - Media protocol selector for Video (Seedance / MiniMax) & Music (MiniMax)
/// - Live connectivity test for Image, Music, and Video opening straight in `DeliveredFileViewer`!
struct MultimodalSettingsView: View {
    @Environment(AppStore.self) private var store
    @Environment(\.colorScheme) private var colorScheme
    @State private var testPrompt = "A translucent glass whale swimming over aurora clouds, Apple Liquid Glass aesthetic"
    @State private var isGenerating = false
    @State private var genError: String?
    @State private var customImageKey = ""
    @State private var customMusicKey = ""
    @State private var customVideoKey = ""

    var body: some View {
        let dark = colorScheme == .dark
        let accentColor = Color(dsh: store.resolvedAccent(dark: dark).seedColor(dark: dark))

        ZStack {
            DshAuroraBackdrop(theme: store.visualTheme, accent: store.resolvedAccent(dark: dark), pluginBackground: store.activePluginBackground)

            ScrollView {
                VStack(alignment: .leading, spacing: 18) {
                    Text(store.t("能力与来源（配置后对话 Agent 自动获得对应多模态工具）"))
                        .font(.footnote.weight(.semibold))
                        .foregroundStyle(.secondary)
                        .padding(.horizontal, 4)

                    capabilityEditorCard(
                        icon: "photo.on.rectangle.angled",
                        title: store.t("生图模型"),
                        customKeyKind: "image",
                        customApiKey: $customImageKey,
                        showProtocolPicker: false,
                        config: Binding(
                            get: { store.multimodalSettings.image },
                            set: { var s = store.multimodalSettings; s.image = $0; store.updateMultimodalSettings(s) }
                        ),
                        defaultModelPlaceholder: store.t("如 dall-e-3 / gpt-image-1 / flux-pro")
                    )

                    capabilityEditorCard(
                        icon: "music.note",
                        title: store.t("音乐生成"),
                        customKeyKind: "music",
                        customApiKey: $customMusicKey,
                        showProtocolPicker: false,
                        config: Binding(
                            get: { store.multimodalSettings.music },
                            set: { var s = store.multimodalSettings; s.music = $0; store.updateMultimodalSettings(s) }
                        ),
                        defaultModelPlaceholder: store.t("如 music-01 / minimax-music-01")
                    )

                    capabilityEditorCard(
                        icon: "video",
                        title: store.t("视频生成"),
                        customKeyKind: "video",
                        customApiKey: $customVideoKey,
                        showProtocolPicker: true,
                        config: Binding(
                            get: { store.multimodalSettings.video },
                            set: { var s = store.multimodalSettings; s.video = $0; store.updateMultimodalSettings(s) }
                        ),
                        defaultModelPlaceholder: store.t("如 doubao-seedance-1-0 / MiniMax-Hailuo-02")
                    )

                    // Quick Test Media Generation straight into Built-in Viewer
                    VStack(alignment: .leading, spacing: 10) {
                        Text(store.t("生图连通性测试（生成后自动在内置看图器打开）"))
                            .font(.footnote.weight(.semibold))
                            .foregroundStyle(.secondary)
                        TextField(store.t("输入英文生图提示词…"), text: $testPrompt, axis: .vertical)
                            .lineLimit(2...4)
                            .font(.callout)
                            .padding(10)
                            .background(RoundedRectangle(cornerRadius: 12).fill(Color.primary.opacity(0.06)))
                        if let genError {
                            Text(genError).font(.caption).foregroundStyle(.red)
                        }
                        Button {
                            // Settings connectivity test always targets the default sandbox so switching active chats never writes into another bound folder.
                            let target: WorkspaceBindingTarget = .explicit(nil)
                            let prompt = testPrompt
                            Task {
                                isGenerating = true
                                genError = nil
                                defer { isGenerating = false }
                                do {
                                    let file = try await store.generateImageToWorkspace(prompt: prompt, workspaceTarget: target)
                                    store.activeDeliveredFile = file
                                } catch {
                                    genError = error.localizedDescription
                                }
                            }
                        } label: {
                            HStack {
                                if isGenerating { ProgressView().tint(.white) }
                                Text(isGenerating ? store.t("正在生成图片…") : store.t("立即测试生图"))
                                    .font(.subheadline.weight(.semibold))
                            }
                            .foregroundStyle(.white)
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 11)
                            .background(Capsule().fill(accentColor))
                        }
                        .disabled(isGenerating || !store.multimodalSettings.image.isConfigured)
                    }
                    .padding(14)
                    .dshGlassCard(cornerRadius: 20, theme: store.visualTheme, intensity: store.glassIntensity)
                }
                .padding(16)
            }
        }
        .navigationTitle(store.t("多模态"))
        .navigationBarTitleDisplayMode(.inline)
        .onAppear {
            customImageKey = store.loadMultimodalCustomApiKey(kind: "image")
            customMusicKey = store.loadMultimodalCustomApiKey(kind: "music")
            customVideoKey = store.loadMultimodalCustomApiKey(kind: "video")
        }
    }

    private func capabilityEditorCard(
        icon: String,
        title: String,
        customKeyKind: String,
        customApiKey: Binding<String>,
        showProtocolPicker: Bool,
        config: Binding<MultimodalCapabilityConfig>,
        defaultModelPlaceholder: String
    ) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack(spacing: 10) {
                Image(systemName: icon)
                    .font(.title3)
                    .foregroundStyle(Color(dsh: store.activeAccent.seed))
                    .frame(width: 30)
                VStack(alignment: .leading, spacing: 2) {
                    Text(title).font(.subheadline.weight(.bold))
                    Text(config.wrappedValue.summaryLabel)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
                Spacer()
            }

            // Exclude unintegrated localModel from segmented control to avoid misleading dead option
            Picker(store.t("来源"), selection: Binding(
                get: { config.wrappedValue.source == .localModel ? .unconfigured : config.wrappedValue.source },
                set: { next in
                    var updated = config.wrappedValue
                    updated.source = next
                    // Fix P0 bug: automatically bind first provider when switching to apiProvider!
                    if next == .apiProvider && (updated.providerId == nil || updated.providerId!.isEmpty) {
                        updated.providerId = store.providers.first?.id
                    }
                    config.wrappedValue = updated
                }
            )) {
                Text(store.t("未配置")).tag(MultimodalSourceKind.unconfigured)
                Text(store.t("已有供应商")).tag(MultimodalSourceKind.apiProvider)
                Text(store.t("独立 API")).tag(MultimodalSourceKind.customApi)
            }
            .pickerStyle(.segmented)

            if config.wrappedValue.source == .apiProvider {
                Picker(store.t("供应商"), selection: Binding(
                    get: { config.wrappedValue.providerId ?? store.providers.first?.id ?? "" },
                    set: { config.wrappedValue.providerId = $0 }
                )) {
                    ForEach(store.providers) { p in
                        let host = URL(string: p.baseURL)?.host ?? ""
                        Text(host.isEmpty ? p.name : "\(p.name) (\(host))").tag(p.id)
                    }
                }
                .pickerStyle(.menu)

                TextField(defaultModelPlaceholder, text: Binding(
                    get: { config.wrappedValue.modelId ?? "" },
                    set: { config.wrappedValue.modelId = $0 }
                ))
                .font(.callout)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
                .padding(10)
                .background(RoundedRectangle(cornerRadius: 10).fill(Color.primary.opacity(0.06)))
            } else if config.wrappedValue.source == .customApi {
                TextField(store.t("Base URL（如 https://api.minimax.chat/v1）"), text: Binding(
                    get: { config.wrappedValue.customBaseURL ?? "" },
                    set: { config.wrappedValue.customBaseURL = $0 }
                ))
                .font(.callout)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
                .padding(10)
                .background(RoundedRectangle(cornerRadius: 10).fill(Color.primary.opacity(0.06)))

                SecureField(store.t("API Key（本地安全持久化）"), text: customApiKey)
                    .font(.callout)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                    .padding(10)
                    .background(RoundedRectangle(cornerRadius: 10).fill(Color.primary.opacity(0.06)))
                    .onChange(of: customApiKey.wrappedValue) { _, newKey in
                        store.saveMultimodalCustomApiKey(newKey, kind: customKeyKind)
                    }

                TextField(defaultModelPlaceholder, text: Binding(
                    get: { config.wrappedValue.modelId ?? "" },
                    set: { config.wrappedValue.modelId = $0 }
                ))
                .font(.callout)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
                .padding(10)
                .background(RoundedRectangle(cornerRadius: 10).fill(Color.primary.opacity(0.06)))
            }

            if showProtocolPicker && (config.wrappedValue.source == .apiProvider || config.wrappedValue.source == .customApi) {
                Picker(store.t("视频协议"), selection: Binding(
                    get: { config.wrappedValue.mediaProtocol },
                    set: { config.wrappedValue.mediaProtocol = $0 }
                )) {
                    Text(store.t("火山 Seedance")).tag(MediaProtocolStyle.seedance)
                    Text(store.t("MiniMax / 海螺")).tag(MediaProtocolStyle.minimax)
                }
                .pickerStyle(.segmented)
            }
        }
        .padding(14)
        .dshGlassCard(cornerRadius: 20, theme: store.visualTheme, intensity: store.glassIntensity)
    }
}

// MARK: - GPT / Gemini-Style Voice Orb Avatar

struct VoiceOrbView: View {
    let palette: VoiceOrbPalette
    var size: CGFloat = 52
    var isActive: Bool = false
    var pulseLevel: CGFloat = 0.0

    var body: some View {
        let hex = palette.colorsHex
        let c1 = Color(hex: hex.0)
        let c2 = Color(hex: hex.1)
        let c3 = Color(hex: hex.2)
        let scale = 1.0 + (isActive ? 0.04 : 0.0) + min(pulseLevel, 1.0) * 0.14

        ZStack {
            Circle()
                .fill(
                    RadialGradient(
                        colors: [c1.opacity(0.95), c2.opacity(0.92), c3.opacity(0.85)],
                        center: .topLeading,
                        startRadius: size * 0.08,
                        endRadius: size * 0.78
                    )
                )
            Circle()
                .fill(
                    LinearGradient(
                        colors: [Color.white.opacity(0.45), Color.clear, c3.opacity(0.35)],
                        startPoint: .topLeading,
                        endPoint: .bottomTrailing
                    )
                )
            Circle()
                .strokeBorder(Color.white.opacity(isActive ? 0.65 : 0.25), lineWidth: isActive ? 1.5 : 0.8)
        }
        .frame(width: size, height: size)
        .scaleEffect(scale)
        .shadow(color: c2.opacity(isActive ? 0.55 : 0.28), radius: isActive ? 12 : 6, y: 3)
        .animation(.easeOut(duration: 0.14), value: pulseLevel)
    }
}

// MARK: - Settings → 实时语音与音色 (Expressive TTS Gallery, Custom Voice Cloning & Auto Flash Router)

struct LiveVoiceSettingsView: View {
    @Environment(AppStore.self) private var store
    @Environment(\.colorScheme) private var colorScheme
    @State private var speaker = NativeSpeechSpeaker()
    @State private var ttsApiKeyDraft: String = ""
    @State private var showApiKeyPlain = false
    @State private var showCloneWizard = false
    @State private var editingVoice: VoiceProfile?
    @State private var deletingVoice: VoiceProfile?
    @State private var syncingVoiceId: String?
    @State private var pendingConsentPack: OnDeviceVoiceModelPack?

    var body: some View {
        let dark = colorScheme == .dark
        let accentColor = Color(dsh: store.resolvedAccent(dark: dark).seedColor(dark: dark))
        let settings = store.liveVoiceSettings
        let activeVoice = settings.activeVoice
        let activeRoute = store.resolvedLiveVoiceRoute
        let allRoutes = store.rankedLiveVoiceRoutes

        ZStack {
            DshAuroraBackdrop(
                theme: store.visualTheme,
                accent: store.resolvedAccent(dark: dark),
                pluginBackground: store.activePluginBackground
            )

            ScrollView {
                VStack(alignment: .leading, spacing: 20) {
                    // 0. On-Device Neural Voice Packs (Sherpa-ONNX Kokoro / ZipVoice + OmniVoice Metal GPU)
                    onDeviceVoicePacksSection(accentColor: accentColor)

                    // 1. GPT/Gemini-Style Expressive Voice Gallery + Custom Cloned Voices
                    VStack(alignment: .leading, spacing: 12) {
                        HStack {
                            VStack(alignment: .leading, spacing: 2) {
                                Text(store.t("对话音色库"))
                                    .font(.headline)
                                Text(store.t("点击选中即用 · 支持试听与上传参考音频克隆专属声音"))
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                            }
                            Spacer()
                            Button {
                                speaker.stop()
                                showCloneWizard = true
                            } label: {
                                Label(store.t("克隆声音"), systemImage: "plus")
                                    .font(.caption.weight(.semibold))
                                    .foregroundStyle(.white)
                                    .padding(.horizontal, 12)
                                    .padding(.vertical, 7)
                                    .background(Capsule().fill(accentColor))
                            }
                            .buttonStyle(.plain)
                        }

                        ScrollView(.horizontal, showsIndicators: false) {
                            HStack(spacing: 12) {
                                ForEach(settings.allVoices) { voice in
                                    voiceCard(voice: voice, isSelected: voice.id == activeVoice.id, accentColor: accentColor)
                                }
                            }
                            .padding(.vertical, 4)
                        }

                        if activeVoice.isCustom {
                            HStack(spacing: 10) {
                                Button {
                                    speaker.stop()
                                    editingVoice = activeVoice
                                } label: {
                                    Label(store.t("编辑音色"), systemImage: "pencil")
                                        .font(.caption.weight(.semibold))
                                        .foregroundStyle(accentColor)
                                        .frame(maxWidth: .infinity)
                                        .padding(.vertical, 8)
                                        .background(RoundedRectangle(cornerRadius: 12).fill(accentColor.opacity(0.12)))
                                }
                                .buttonStyle(.plain)

                                Button(role: .destructive) {
                                    speaker.stop()
                                    deletingVoice = activeVoice
                                } label: {
                                    Label(store.t("删除音色"), systemImage: "trash")
                                        .font(.caption.weight(.semibold))
                                        .foregroundStyle(.red)
                                        .padding(.horizontal, 14)
                                        .padding(.vertical, 8)
                                        .background(RoundedRectangle(cornerRadius: 12).fill(Color.red.opacity(0.12)))
                                }
                                .buttonStyle(.plain)
                            }
                        }

                        if let errHint = speaker.lastTTSErrorHint {
                            HStack(spacing: 6) {
                                Image(systemName: "exclamationmark.triangle.fill")
                                    .font(.caption2)
                                    .foregroundStyle(.orange)
                                Text(errHint)
                                    .font(.caption2)
                                    .foregroundStyle(.secondary)
                                    .lineLimit(2)
                            }
                        }

                        if activeVoice.isCustom,
                           settings.engine.isCloudOrSelfHosted,
                           store.isExpressiveTTSReady,
                           store.voiceReferenceAudioURL(for: activeVoice) != nil {
                            let remoteId = activeVoice.remoteVoiceIdsByEngine[settings.engine.rawValue] ?? ""
                            if remoteId.isEmpty {
                                Button {
                                    Task {
                                        syncingVoiceId = activeVoice.id
                                        let res = await store.syncCustomVoiceForCurrentEngine(activeVoice)
                                        syncingVoiceId = nil
                                        switch res.outcome {
                                        case .registeredCloud:
                                            store.showToast(String(format: store.t("已注册到 %@ 云端音色库"), store.t(settings.engine.shortLabelZh)))
                                        case .enabledInlineZeroShot:
                                            store.showToast(store.t("已自动启用零样本直连克隆（当前 Key 无建库权限，已直接可用）"))
                                        case .alreadySynced:
                                            store.showToast(store.t("已同步参考声音至当前引擎"))
                                        case let .failed(msg):
                                            store.showToast(String(format: store.t("同步失败：%@"), msg))
                                        }
                                    }
                                } label: {
                                    HStack(spacing: 8) {
                                        if syncingVoiceId == activeVoice.id {
                                            ProgressView().controlSize(.mini)
                                        } else {
                                            Image(systemName: "icloud.and.arrow.up")
                                        }
                                        Text(String(format: store.t("将「%@」参考音频同步注册到 %@"), activeVoice.name, store.t(settings.engine.shortLabelZh)))
                                            .font(.caption.weight(.medium))
                                    }
                                    .foregroundStyle(accentColor)
                                    .padding(.horizontal, 12)
                                    .padding(.vertical, 8)
                                    .frame(maxWidth: .infinity)
                                    .background(RoundedRectangle(cornerRadius: 12).fill(accentColor.opacity(0.12)))
                                }
                                .buttonStyle(.plain)
                                .disabled(syncingVoiceId != nil)
                            } else if remoteId == "inline" && settings.engine == .fishAudio {
                                HStack(spacing: 8) {
                                    Image(systemName: "checkmark.seal.fill")
                                        .font(.caption)
                                        .foregroundStyle(.green)
                                    Text(store.t("已启用 Fish 零样本直连克隆（免云端建库，直接可用）"))
                                        .font(.caption2)
                                        .foregroundStyle(.secondary)
                                        .lineLimit(2)
                                    Spacer(minLength: 4)
                                    Button {
                                        Task {
                                            syncingVoiceId = activeVoice.id
                                            let res = await store.syncCustomVoiceForCurrentEngine(activeVoice, forceRetryCloud: true)
                                            syncingVoiceId = nil
                                            switch res.outcome {
                                            case .registeredCloud:
                                                store.showToast(store.t("已升级注册到 Fish 云端音色库"))
                                            case .enabledInlineZeroShot:
                                                store.showToast(store.t("Key 暂未开启 models:write，继续使用零样本直连克隆"))
                                            case .alreadySynced:
                                                break
                                            case let .failed(msg):
                                                store.showToast(String(format: store.t("云端建库失败：%@"), msg))
                                            }
                                        }
                                    } label: {
                                        if syncingVoiceId == activeVoice.id {
                                            ProgressView().controlSize(.mini)
                                        } else {
                                            Text(store.t("云端建库"))
                                                .font(.caption2.weight(.semibold))
                                                .foregroundStyle(accentColor)
                                        }
                                    }
                                    .buttonStyle(.plain)
                                    .disabled(syncingVoiceId != nil)
                                }
                                .padding(.horizontal, 10)
                                .padding(.vertical, 7)
                                .background(RoundedRectangle(cornerRadius: 10).fill(Color.green.opacity(0.08)))
                            }
                        }
                    }
                    .padding(14)
                    .dshGlassCard(cornerRadius: 22, theme: store.visualTheme, intensity: store.glassIntensity)

                    // 2. Conversational Emotion Persona & Speaking Cadence
                    VStack(alignment: .leading, spacing: 12) {
                        Text(store.t("对话情绪与语速"))
                            .font(.headline)
                        Text(store.t("开启实时会话时自动写入模型设定：禁止长思考链路、首句直答、贴合所选情绪的自然口语"))
                            .font(.caption)
                            .foregroundStyle(.secondary)

                        LazyVGrid(columns: [GridItem(.flexible(), spacing: 10), GridItem(.flexible(), spacing: 10)], spacing: 10) {
                            ForEach(VoicePersonaStyle.allCases) { style in
                                personaStyleTile(style: style, selected: settings.personaStyle == style, accentColor: accentColor)
                            }
                        }

                        VStack(alignment: .leading, spacing: 4) {
                            HStack {
                                Text(store.t("语速"))
                                    .font(.subheadline.weight(.medium))
                                Spacer()
                                Text(String(format: "%.2fx", settings.speechRate))
                                    .font(.caption.monospacedDigit().weight(.semibold))
                                    .foregroundStyle(accentColor)
                            }
                            Slider(
                                value: Binding(
                                    get: { store.liveVoiceSettings.speechRate },
                                    set: { val in
                                        var next = store.liveVoiceSettings
                                        next.speechRate = val
                                        store.updateLiveVoiceSettings(next)
                                    }
                                ),
                                in: 0.80...1.30,
                                step: 0.02
                            )
                            .tint(accentColor)
                        }
                        .padding(.top, 4)

                        Divider().padding(.vertical, 4)

                        // P3: Gemini-parity Audio-Synced Text Reveal, Harmonic Chimes & Barge-In Sensitivity
                        Toggle(isOn: Binding(
                            get: { store.liveVoiceSettings.syncTextWithSpeech },
                            set: { val in
                                var next = store.liveVoiceSettings
                                next.syncTextWithSpeech = val
                                store.updateLiveVoiceSettings(next)
                            }
                        )) {
                            VStack(alignment: .leading, spacing: 2) {
                                Text(store.t("音字同步显示"))
                                    .font(.subheadline.weight(.medium))
                                Text(store.t("声音一响文字才随语速同步浮现，消除先出字干等播报的割裂感"))
                                    .font(.caption2)
                                    .foregroundStyle(.secondary)
                            }
                        }
                        .tint(accentColor)

                        Toggle(isOn: Binding(
                            get: { store.liveVoiceSettings.playLiveChimes },
                            set: { val in
                                var next = store.liveVoiceSettings
                                next.playLiveChimes = val
                                store.updateLiveVoiceSettings(next)
                            }
                        )) {
                            VStack(alignment: .leading, spacing: 2) {
                                Text(store.t("实时会话交互提示音"))
                                    .font(.subheadline.weight(.medium))
                                Text(store.t("思考检索、卡片呈现与退出会话时播放轻柔和声微音效"))
                                    .font(.caption2)
                                    .foregroundStyle(.secondary)
                            }
                        }
                        .tint(accentColor)

                        Picker(store.t("断句节奏"), selection: Binding(
                            get: { store.liveVoiceSettings.turnPace },
                            set: { pace in
                                var next = store.liveVoiceSettings
                                next.turnPace = pace
                                store.updateLiveVoiceSettings(next)
                            }
                        )) {
                            ForEach(VoiceTurnPace.allCases) { pace in
                                Text("\(store.t(pace.labelZh)) · \(pace.silenceSeconds, specifier: "%.2f") s").tag(pace)
                            }
                        }
                        .pickerStyle(.menu)

                        VStack(alignment: .leading, spacing: 6) {
                            Text(store.t("语音打断灵敏度"))
                                .font(.subheadline.weight(.medium))
                            Picker(store.t("语音打断灵敏度"), selection: Binding(
                                get: { store.liveVoiceSettings.bargeInSensitivity },
                                set: { val in
                                    var next = store.liveVoiceSettings
                                    next.bargeInSensitivity = val
                                    store.updateLiveVoiceSettings(next)
                                }
                            )) {
                                ForEach(VoiceBargeInSensitivity.allCases) { mode in
                                    Text(store.t(mode.labelZh)).tag(mode)
                                }
                            }
                            .pickerStyle(.segmented)
                            Text(store.t(store.liveVoiceSettings.bargeInSensitivity.subtitleZh))
                                .font(.caption2)
                                .foregroundStyle(.secondary)
                        }
                    }
                    .padding(14)
                    .dshGlassCard(cornerRadius: 22, theme: store.visualTheme, intensity: store.glassIntensity)

                    VStack(alignment: .leading, spacing: 10) {
                        Toggle(store.t("本机匿名语音诊断"), isOn: Binding(
                            get: { store.liveVoiceSettings.diagnosticsEnabled },
                            set: { enabled in
                                var next = store.liveVoiceSettings
                                next.diagnosticsEnabled = enabled
                                store.updateLiveVoiceSettings(next)
                                LiveVoiceDiagnosticsLog.shared.enabled = enabled
                            }
                        ))
                        .tint(accentColor)
                        Text(store.t("仅在本机保留最近 500 条事件，不记录对话正文、录音、位置与密钥。"))
                            .font(.caption)
                            .foregroundStyle(.secondary)
                        HStack {
                            Button(store.t("复制诊断")) {
                                UIPasteboard.general.string = LiveVoiceDiagnosticsLog.shared.exportJSONL()
                                store.showToast(store.t("已复制诊断信息"))
                            }
                            Spacer()
                            Button(store.t("清空诊断"), role: .destructive) {
                                LiveVoiceDiagnosticsLog.shared.clear()
                                store.showToast(store.t("诊断已清空"))
                            }
                        }
                        .font(.subheadline)
                        .buttonStyle(.borderless)
                    }
                    .padding(14)
                    .dshGlassCard(cornerRadius: 22, theme: store.visualTheme, intensity: store.glassIntensity)

                    // 3. Expressive TTS Engine Configuration (SiliconFlow / Fish Speech / MiniMax / OpenAI / System)
                    VStack(alignment: .leading, spacing: 12) {
                        HStack {
                            Text(store.t("高情感语音合成引擎"))
                                .font(.headline)
                            Spacer()
                            Text(store.isExpressiveTTSReady ? store.t("已就绪") : store.t("系统兜底"))
                                .font(.caption2.weight(.semibold))
                                .foregroundStyle(store.isExpressiveTTSReady ? .green : .secondary)
                                .padding(.horizontal, 8)
                                .padding(.vertical, 3)
                                .background(Capsule().fill((store.isExpressiveTTSReady ? Color.green : Color.secondary).opacity(0.14)))
                        }

                        Picker(store.t("语音引擎"), selection: Binding(
                            get: { store.liveVoiceSettings.engine },
                            set: { newEngine in
                                var next = store.liveVoiceSettings
                                next.engine = newEngine
                                next.customBaseURL = ""
                                next.modelId = ""
                                store.updateLiveVoiceSettings(next)
                                ttsApiKeyDraft = store.loadTTSApiKey(for: newEngine)
                            }
                        )) {
                            ForEach(TTSEngineKind.allCases) { kind in
                                Text(store.t(kind.displayNameZh)).tag(kind)
                            }
                        }
                        .pickerStyle(.menu)

                        Text(store.t(settings.engine.descriptionZh))
                            .font(.caption)
                            .foregroundStyle(.secondary)

                        if settings.engine.isCloudOrSelfHosted {
                            TextField(String(format: store.t("Base URL（留空默认 %@）"), "\(settings.engine.defaultBaseURL)"), text: Binding(
                                get: { store.liveVoiceSettings.customBaseURL },
                                set: { val in
                                    var next = store.liveVoiceSettings
                                    next.customBaseURL = val
                                    store.updateLiveVoiceSettings(next)
                                }
                            ))
                            .font(.callout)
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                            .padding(10)
                            .background(RoundedRectangle(cornerRadius: 10).fill(Color.primary.opacity(0.06)))

                            TextField(String(format: store.t("语音模型名称（自由填写，留空默认 %@）"), "\(settings.engine.defaultModel)"), text: Binding(
                                get: { store.liveVoiceSettings.modelId },
                                set: { val in
                                    var next = store.liveVoiceSettings
                                    next.modelId = val
                                    store.updateLiveVoiceSettings(next)
                                }
                            ))
                            .font(.callout)
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                            .padding(10)
                            .background(RoundedRectangle(cornerRadius: 10).fill(Color.primary.opacity(0.06)))

                            // Reuse an existing chat provider API key or enter a dedicated Keychain key
                            Picker(store.t("密钥来源"), selection: Binding(
                                get: { store.liveVoiceSettings.reuseProviderId ?? "" },
                                set: { val in
                                    var next = store.liveVoiceSettings
                                    next.reuseProviderId = val.isEmpty ? nil : val
                                    store.updateLiveVoiceSettings(next)
                                }
                            )) {
                                Text(store.t("使用下方独立语音 API Key")).tag("")
                                ForEach(store.providers.filter { store.hasApiKey(for: $0.id) }) { p in
                                    Text("\(store.t("复用供应商"))：\(p.name)").tag(p.id)
                                }
                            }
                            .pickerStyle(.menu)

                            if (settings.reuseProviderId ?? "").isEmpty {
                                HStack(spacing: 8) {
                                    Group {
                                        if showApiKeyPlain {
                                            TextField(store.t("语音引擎 API Key（Keychain 加密；自建免鉴权可留空）"), text: $ttsApiKeyDraft)
                                        } else {
                                            SecureField(store.t("语音引擎 API Key（Keychain 加密；自建免鉴权可留空）"), text: $ttsApiKeyDraft)
                                        }
                                    }
                                    .font(.callout)
                                    .textInputAutocapitalization(.never)
                                    .autocorrectionDisabled()
                                    .onChange(of: ttsApiKeyDraft) { _, newKey in
                                        store.saveTTSApiKey(newKey, for: store.liveVoiceSettings.engine)
                                    }

                                    Button {
                                        showApiKeyPlain.toggle()
                                    } label: {
                                        Image(systemName: showApiKeyPlain ? "eye.slash" : "eye")
                                            .font(.caption)
                                            .foregroundStyle(.secondary)
                                    }
                                    .buttonStyle(.plain)
                                }
                                .padding(10)
                                .background(RoundedRectangle(cornerRadius: 10).fill(Color.primary.opacity(0.06)))
                            }

                            Toggle(store.t("云端异常时自动降级系统语音"), isOn: Binding(
                                get: { store.liveVoiceSettings.autoFallbackToSystemVoice },
                                set: { val in
                                    var next = store.liveVoiceSettings
                                    next.autoFallbackToSystemVoice = val
                                    store.updateLiveVoiceSettings(next)
                                }
                            ))
                            .font(.subheadline)
                        }

                        Button {
                            auditionVoice(activeVoice)
                        } label: {
                            HStack(spacing: 8) {
                                Image(systemName: speaker.previewingVoiceId == activeVoice.id ? "stop.fill" : "play.fill")
                                Text(speaker.previewingVoiceId == activeVoice.id ? store.t("停止试听") : "\(store.t("试听当前音色"))：\(activeVoice.name)")
                                    .font(.subheadline.weight(.semibold))
                            }
                            .foregroundStyle(.white)
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 11)
                            .background(Capsule().fill(accentColor))
                        }
                        .buttonStyle(.plain)
                    }
                    .padding(14)
                    .dshGlassCard(cornerRadius: 22, theme: store.visualTheme, intensity: store.glassIntensity)

                    // 4. Auto Flash Model Router (Scans ALL Configured Providers)
                    VStack(alignment: .leading, spacing: 12) {
                        HStack(spacing: 6) {
                            Image(systemName: "bolt.circle.fill")
                                .foregroundStyle(.orange)
                            Text(store.t("实时会话自动极速路由"))
                                .font(.headline)
                        }
                        Text(store.t("启动实时会话时自动扫描所有已填 API Key 的供应商，优先选用响应最快的 Flash / 轻量模型，且不改变主界面的推理模型设置。"))
                            .font(.caption)
                            .foregroundStyle(.secondary)

                        Picker(store.t("路由策略"), selection: Binding(
                            get: { store.liveVoiceSettings.routingMode },
                            set: { mode in
                                var next = store.liveVoiceSettings
                                next.routingMode = mode
                                store.updateLiveVoiceSettings(next)
                            }
                        )) {
                            ForEach(LiveVoiceRoutingMode.allCases) { mode in
                                Text(store.t(mode.labelZh)).tag(mode)
                            }
                        }
                        .pickerStyle(.segmented)

                        // Active Winner Summary Banner
                        HStack(spacing: 10) {
                            VendorIconView(
                                brand: ModelVendorBrand.detect(modelId: activeRoute.modelId, providerName: activeRoute.provider.name),
                                size: 22
                            )
                            VStack(alignment: .leading, spacing: 2) {
                                HStack(spacing: 6) {
                                    Text(activeRoute.displayTitle)
                                        .font(.subheadline.weight(.bold))
                                    Text(store.t(activeRoute.tierLabelZh))
                                        .font(.system(size: 10, weight: .semibold))
                                        .foregroundStyle(activeRoute.isFlashTier ? .orange : .secondary)
                                        .padding(.horizontal, 6)
                                        .padding(.vertical, 2)
                                        .background(Capsule().fill((activeRoute.isFlashTier ? Color.orange : Color.secondary).opacity(0.14)))
                                }
                                Text("\(activeRoute.provider.name) · \(activeRoute.modelId)")
                                    .font(.caption2)
                                    .foregroundStyle(.secondary)
                                    .lineLimit(1)
                            }
                            Spacer()
                            if let ms = activeRoute.averageTTFTMs {
                                Text("\(ms)ms")
                                    .font(.caption.monospacedDigit().weight(.bold))
                                    .foregroundStyle(.green)
                            }
                        }
                        .padding(11)
                        .background(RoundedRectangle(cornerRadius: 14).fill(Color.primary.opacity(0.06)))

                        // Top Ranked Candidates Across All Configured Providers
                        if !allRoutes.isEmpty {
                            VStack(spacing: 0) {
                                ForEach(Array(allRoutes.prefix(8).enumerated()), id: \.element.id) { idx, cand in
                                    let isPinned = settings.routingMode == .pinnedModel
                                        && settings.pinnedProviderId == cand.provider.id
                                        && settings.pinnedModelId == cand.modelId
                                    let isWinner = cand.id == activeRoute.id
                                    Button {
                                        var next = store.liveVoiceSettings
                                        next.routingMode = .pinnedModel
                                        next.pinnedProviderId = cand.provider.id
                                        next.pinnedModelId = cand.modelId
                                        store.updateLiveVoiceSettings(next)
                                    } label: {
                                        HStack(spacing: 10) {
                                            Text("#\(idx + 1)")
                                                .font(.caption2.monospacedDigit().weight(.bold))
                                                .foregroundStyle(idx == 0 ? .orange : .secondary)
                                                .frame(width: 22, alignment: .leading)
                                            VendorIconView(
                                                brand: ModelVendorBrand.detect(modelId: cand.modelId, providerName: cand.provider.name),
                                                size: 18
                                            )
                                            VStack(alignment: .leading, spacing: 1) {
                                                Text(cand.displayTitle)
                                                    .font(.caption.weight(.semibold))
                                                    .foregroundStyle(.primary)
                                                    .lineLimit(1)
                                                Text("\(cand.provider.name) · \(store.t(cand.tierLabelZh))")
                                                    .font(.system(size: 10))
                                                    .foregroundStyle(.secondary)
                                                    .lineLimit(1)
                                            }
                                            Spacer()
                                            if let ms = cand.averageTTFTMs {
                                                Text("\(ms)ms")
                                                    .font(.caption2.monospacedDigit())
                                                    .foregroundStyle(.secondary)
                                            }
                                            if isPinned || isWinner {
                                                Image(systemName: isPinned ? "pin.fill" : "bolt.fill")
                                                    .font(.caption2)
                                                    .foregroundStyle(isPinned ? accentColor : .orange)
                                            }
                                        }
                                        .padding(.vertical, 8)
                                        .padding(.horizontal, 6)
                                        .contentShape(Rectangle())
                                    }
                                    .buttonStyle(.plain)
                                    if idx < min(allRoutes.count, 8) - 1 {
                                        Divider().padding(.leading, 30)
                                    }
                                }
                            }
                        } else {
                            Text(store.t("尚未配置带 API Key 的供应商；配置后将自动扫描并择优路由最快 Flash 模型。"))
                                .font(.caption)
                                .foregroundStyle(.secondary)
                        }
                    }
                    .padding(14)
                    .dshGlassCard(cornerRadius: 22, theme: store.visualTheme, intensity: store.glassIntensity)
                }
                .padding(16)
            }
        }
        .navigationTitle(store.t("实时语音与音色"))
        .navigationBarTitleDisplayMode(.inline)
        .onAppear {
            ttsApiKeyDraft = store.loadTTSApiKey(for: store.liveVoiceSettings.engine)
        }
        .task { await store.repairMismatchedCustomVoicesIfNeeded() }
        .onDisappear {
            speaker.stop()
        }
        .sheet(isPresented: $showCloneWizard) {
            VoiceCloneWizardSheet()
                .environment(store)
        }
        .sheet(item: $editingVoice) { voice in
            VoiceCloneWizardSheet(editingVoice: voice)
                .environment(store)
        }
        .alert(store.t("删除自定义音色"), isPresented: Binding(
            get: { deletingVoice != nil },
            set: { if !$0 { deletingVoice = nil } }
        )) {
            Button(store.t("取消"), role: .cancel) { deletingVoice = nil }
            Button(store.t("删除"), role: .destructive) {
                if let v = deletingVoice {
                    speaker.stop()
                    store.deleteCustomVoice(id: v.id)
                    store.showToast(store.t("已删除自定义音色"))
                }
                deletingVoice = nil
            }
        } message: {
            Text(String(format: store.t("确定删除自定义克隆音色「%@」及其本地参考音频？此操作无法撤销。"), "\(deletingVoice?.name ?? "")"))
        }
        .alert(store.t("确认开源非商用模型许可"), isPresented: Binding(
            get: { pendingConsentPack != nil },
            set: { if !$0 { pendingConsentPack = nil } }
        )) {
            Button(store.t("取消"), role: .cancel) { pendingConsentPack = nil }
            Button(store.t("同意并下载")) {
                if let pack = pendingConsentPack {
                    store.acceptNonCommercialVoiceTerms()
                    store.downloadVoiceModelPack(pack)
                }
                pendingConsentPack = nil
            }
        } message: {
            Text(store.t("OmniVoice 权重由上游以 CC-BY-NC-4.0 发布，仅限个人与非商业用途使用；模型运行在你的 iPhone Metal GPU 上，不向任何第三方上传音频。"))
        }
    }

    @ViewBuilder
    private func onDeviceVoicePacksSection(accentColor: Color) -> some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack(alignment: .center) {
                VStack(alignment: .leading, spacing: 2) {
                    HStack(spacing: 6) {
                        Image(systemName: "cpu.fill")
                            .foregroundStyle(accentColor)
                        Text(store.t("本机离线神经语音包（免 API Key）"))
                            .font(.headline)
                    }
                    Text(store.t("下载后直接在 iPhone 本地运行真人级语音合成与 MP3/WAV 克隆，彻底告别机械音"))
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
                Spacer()
            }

            HStack(spacing: 8) {
                Text(store.t("下载镜像源"))
                    .font(.caption.weight(.medium))
                    .foregroundStyle(.secondary)
                Spacer()
                Picker(store.t("下载镜像源"), selection: Binding(
                    get: { store.localModelSource == .huggingFace ? ModelDownloadSource.huggingFace : ModelDownloadSource.hfMirror },
                    set: { store.setLocalModelSource($0) }
                )) {
                    Text(store.t("HF 镜像（国内高速）")).tag(ModelDownloadSource.hfMirror)
                    Text("Hugging Face").tag(ModelDownloadSource.huggingFace)
                }
                .pickerStyle(.segmented)
                .frame(maxWidth: 230)
            }

            VStack(spacing: 10) {
                ForEach(OnDeviceVoiceModelCatalog.allInstallable) { pack in
                    onDevicePackCard(pack: pack, accentColor: accentColor)
                }
            }
        }
        .padding(14)
        .dshGlassCard(cornerRadius: 22, theme: store.visualTheme, intensity: store.glassIntensity)
    }

    private func onDevicePackCard(pack: OnDeviceVoiceModelPack, accentColor: Color) -> some View {
        let installed = store.isVoicePackInstalled(pack.id)
        let progress = store.voicePackDownloadProgress[pack.id]
        let status = store.voicePackDownloadStatus[pack.id]
        let errorMsg = store.voicePackDownloadErrors[pack.id]
        let isASRPack = (pack.id == OnDeviceVoiceModelCatalog.senseVoiceMultilingualASR.id)
        let available = pack.engine == .onDeviceOmniVoice
            ? OnDeviceVoiceEngine.isOmniVoiceRuntimeAvailable
            : OnDeviceVoiceEngine.isSherpaOnnxRuntimeAvailable
        let isActiveEngine: Bool = {
            guard available, installed else { return false }
            if isASRPack { return true }
            guard store.liveVoiceSettings.engine == pack.engine else { return false }
            if pack.engine == .onDeviceOmniVoice {
                return store.liveVoiceSettings.preferredOmniVoicePackId == pack.id
            }
            return true
        }()

        return VStack(alignment: .leading, spacing: 8) {
            HStack(alignment: .top, spacing: 10) {
                VStack(alignment: .leading, spacing: 3) {
                    HStack(spacing: 6) {
                        Text(pack.name)
                            .font(.subheadline.weight(.bold))
                        Text(pack.sizeLabel)
                            .font(.system(size: 10, weight: .semibold))
                            .foregroundStyle(.secondary)
                            .padding(.horizontal, 6)
                            .padding(.vertical, 2)
                            .background(Capsule().fill(Color.primary.opacity(0.08)))
                        if pack.supportsCloning {
                            Text(store.t("支持克隆"))
                                .font(.system(size: 10, weight: .bold))
                                .foregroundStyle(.pink)
                                .padding(.horizontal, 6)
                                .padding(.vertical, 2)
                                .background(Capsule().fill(Color.pink.opacity(0.14)))
                        }
                    }
                    if !available {
                        Text(store.t("当前构建未链接原生语音框架，请先运行 build_native_voice_ios.sh 后重新编译"))
                            .font(.caption2)
                            .foregroundStyle(.secondary)
                    }
                    Text(pack.subtitleZh)
                        .font(.caption2)
                        .foregroundStyle(.secondary)
                        .fixedSize(horizontal: false, vertical: true)
                }
                Spacer(minLength: 6)

                if let progress {
                    Button {
                        store.cancelVoicePackDownload(pack.id)
                    } label: {
                        Text(store.t("取消"))
                            .font(.caption.weight(.semibold))
                            .foregroundStyle(.red)
                            .padding(.horizontal, 10)
                            .padding(.vertical, 6)
                            .background(Capsule().fill(Color.red.opacity(0.14)))
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(String(format: store.t("取消下载 %@%%"), "\(Int(progress * 100))"))
                } else if installed {
                    HStack(spacing: 6) {
                        if !available {
                            Text(store.t("已下载")).font(.caption)
                        } else if isASRPack {
                            Text(store.t("使用中"))
                                .font(.caption.weight(.semibold))
                                .foregroundStyle(.white)
                                .padding(.horizontal, 11)
                                .padding(.vertical, 6)
                                .background(Capsule().fill(Color.green))
                        } else {
                            Button {
                                var next = store.liveVoiceSettings
                                next.engine = pack.engine
                                if pack.engine == .onDeviceOmniVoice {
                                    next.preferredOmniVoicePackId = pack.id
                                }
                                store.updateLiveVoiceSettings(next)
                            } label: {
                                Text(isActiveEngine ? store.t("使用中") : store.t("启用"))
                                    .font(.caption.weight(.semibold))
                                    .foregroundStyle(isActiveEngine ? .white : accentColor)
                                    .padding(.horizontal, 11)
                                    .padding(.vertical, 6)
                                    .background(Capsule().fill(isActiveEngine ? Color.green : accentColor.opacity(0.15)))
                            }
                            .buttonStyle(.plain)
                        }

                        Button {
                            store.deleteVoiceModelPack(pack.id)
                        } label: {
                            Image(systemName: "trash")
                                .font(.caption)
                                .foregroundStyle(.secondary)
                                .frame(width: 28, height: 28)
                                .background(Circle().fill(Color.primary.opacity(0.07)))
                        }
                        .buttonStyle(.plain)
                    }
                } else {
                    Button {
                        if pack.requiresNonCommercialConsent && !store.liveVoiceSettings.acceptedNonCommercialVoiceTerms {
                            pendingConsentPack = pack
                        } else {
                            store.downloadVoiceModelPack(pack)
                        }
                    } label: {
                        Label(store.t("下载"), systemImage: "arrow.down.circle.fill")
                            .font(.caption.weight(.semibold))
                            .foregroundStyle(.white)
                            .padding(.horizontal, 11)
                            .padding(.vertical, 6)
                            .background(Capsule().fill(accentColor))
                    }
                    .buttonStyle(.plain)
                }
            }

            if let progress {
                VStack(alignment: .leading, spacing: 4) {
                    ProgressView(value: progress)
                        .tint(accentColor)
                    HStack {
                        Text(status ?? store.t("正在下载…"))
                            .font(.system(size: 10))
                            .foregroundStyle(.secondary)
                            .lineLimit(1)
                        Spacer()
                        Text("\(Int(progress * 100))%")
                            .font(.system(size: 10, weight: .bold).monospacedDigit())
                            .foregroundStyle(accentColor)
                    }
                }
            }

            if let errorMsg {
                Text(errorMsg)
                    .font(.caption2)
                    .foregroundStyle(.red)
                    .lineLimit(2)
            }
        }
        .padding(11)
        .background(
            RoundedRectangle(cornerRadius: 15, style: .continuous)
                .fill(isActiveEngine ? Color.green.opacity(0.10) : Color.primary.opacity(0.05))
        )
        .overlay(
            RoundedRectangle(cornerRadius: 15, style: .continuous)
                .strokeBorder(isActiveEngine ? Color.green.opacity(0.45) : Color.primary.opacity(0.06), lineWidth: 0.9)
        )
    }

    private func personaStyleTile(style: VoicePersonaStyle, selected: Bool, accentColor: Color) -> some View {
        Button {
            var next = store.liveVoiceSettings
            next.personaStyle = style
            store.updateLiveVoiceSettings(next)
        } label: {
            VStack(alignment: .leading, spacing: 6) {
                HStack(spacing: 6) {
                    Image(systemName: style.iconName)
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(selected ? accentColor : .secondary)
                    Text(store.t(style.labelZh))
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(.primary)
                    Spacer()
                    if selected {
                        Image(systemName: "checkmark.circle.fill")
                            .font(.caption)
                            .foregroundStyle(accentColor)
                    }
                }
                Text(store.t(style.subtitleZh))
                    .font(.caption2)
                    .foregroundStyle(.secondary)
                    .lineLimit(2)
                    .multilineTextAlignment(.leading)
            }
            .padding(11)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(
                RoundedRectangle(cornerRadius: 14, style: .continuous)
                    .fill(selected ? accentColor.opacity(0.14) : Color.primary.opacity(0.05))
            )
            .overlay(
                RoundedRectangle(cornerRadius: 14, style: .continuous)
                    .strokeBorder(selected ? accentColor.opacity(0.55) : Color.clear, lineWidth: 1)
            )
        }
        .buttonStyle(.plain)
    }

    private func voiceCard(voice: VoiceProfile, isSelected: Bool, accentColor: Color) -> some View {
        let isPreviewing = speaker.previewingVoiceId == voice.id
        return VStack(spacing: 8) {
            ZStack(alignment: .topTrailing) {
                VoiceOrbView(
                    palette: voice.orbPalette,
                    size: 54,
                    isActive: isSelected || isPreviewing,
                    pulseLevel: isPreviewing ? speaker.outputAudioLevel : 0
                )
                if voice.isCustom {
                    Text(store.t("克隆"))
                        .font(.system(size: 9, weight: .bold))
                        .foregroundStyle(.white)
                        .padding(.horizontal, 5)
                        .padding(.vertical, 2)
                        .background(Capsule().fill(Color.pink.opacity(0.88)))
                        .offset(x: 10, y: -4)
                }
            }

            VStack(spacing: 2) {
                Text(voice.name)
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(.primary)
                    .lineLimit(1)
                Text(voice.subtitle)
                    .font(.system(size: 10))
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
            }

            HStack(spacing: 6) {
                Button {
                    auditionVoice(voice)
                } label: {
                    HStack(spacing: 4) {
                        Image(systemName: isPreviewing ? "stop.fill" : "play.fill")
                            .font(.system(size: 9, weight: .bold))
                        Text(isPreviewing ? store.t("停止") : store.t("试听"))
                            .font(.caption2.weight(.semibold))
                    }
                    .foregroundStyle(isPreviewing ? .white : accentColor)
                    .padding(.horizontal, 9)
                    .padding(.vertical, 5)
                    .background(Capsule().fill(isPreviewing ? accentColor : accentColor.opacity(0.14)))
                }
                .buttonStyle(.plain)

                if voice.isCustom {
                    Menu {
                        Button {
                            speaker.stop()
                            editingVoice = voice
                        } label: {
                            Label(store.t("编辑音色"), systemImage: "pencil")
                        }
                        Button(role: .destructive) {
                            speaker.stop()
                            deletingVoice = voice
                        } label: {
                            Label(store.t("删除音色"), systemImage: "trash")
                        }
                    } label: {
                        Image(systemName: "ellipsis")
                            .font(.system(size: 11, weight: .bold))
                            .foregroundStyle(.secondary)
                            .frame(width: 24, height: 24)
                            .background(Circle().fill(Color.primary.opacity(0.08)))
                    }
                }
            }
        }
        .padding(.vertical, 12)
        .padding(.horizontal, 10)
        .frame(width: 126)
        .background(
            RoundedRectangle(cornerRadius: 18, style: .continuous)
                .fill(isSelected ? accentColor.opacity(0.14) : Color.primary.opacity(0.05))
        )
        .overlay(
            RoundedRectangle(cornerRadius: 18, style: .continuous)
                .strokeBorder(isSelected ? accentColor : Color.primary.opacity(0.08), lineWidth: isSelected ? 1.5 : 0.7)
        )
        .contentShape(RoundedRectangle(cornerRadius: 18, style: .continuous))
        .onTapGesture {
            #if canImport(UIKit)
            UIImpactFeedbackGenerator(style: .light).impactOccurred()
            #endif
            store.selectLiveVoice(voice.id)
        }
        .contextMenu {
            if voice.isCustom {
                Button {
                    speaker.stop()
                    editingVoice = voice
                } label: {
                    Label(store.t("编辑音色"), systemImage: "pencil")
                }
                Button(role: .destructive) {
                    speaker.stop()
                    deletingVoice = voice
                } label: {
                    Label(store.t("删除音色"), systemImage: "trash")
                }
            }
        }
    }

    private func auditionVoice(_ voice: VoiceProfile) {
        let sentence = store.liveVoiceSettings.personaStyle.previewSentence(in: store.languagePreference)
        let cfg = store.makeExpressiveTTSConfig(for: voice)
        speaker.previewVoice(
            voice: voice,
            text: sentence,
            locale: store.resolvedSpeechLocale,
            expressive: cfg
        )
    }
}

// MARK: - Custom Voice Cloning Wizard (Live 5-15s Recording + Auto-Transcription / Import Audio / Manual ID)

struct VoiceCloneWizardSheet: View {
    var editingVoice: VoiceProfile? = nil

    @Environment(AppStore.self) private var store
    @Environment(\.dismiss) private var dismiss
    @Environment(\.colorScheme) private var colorScheme

    enum SourceTab: Int, CaseIterable {
        case importFile = 0
        case record = 1
        case remoteId = 2
    }

    @State private var voiceName = ""
    @State private var voiceSubtitle = ""
    @State private var orbPalette: VoiceOrbPalette = .rose
    @State private var persona: VoicePersonaStyle = .warm
    @State private var sourceTab: SourceTab = .importFile
    @State private var recorder = ReferenceAudioRecorder()
    @State private var importedFileURL: URL?
    @State private var importedAudioData: Data?
    @State private var importedFileName: String = ""
    @State private var importedDurationSec: Double?
    @State private var existingAudioURL: URL?
    @State private var isAutoTranscribingUpload = false
    @State private var referenceTranscript = ""
    @State private var manualRemoteVoiceId = ""
    @State private var showAudioImporter = false
    @State private var showDeleteConfirm = false
    @State private var isCreating = false
    @State private var errorMessage: String?
    @State private var didSeedEditing = false

    private var isEditing: Bool { editingVoice != nil }

    private var sampleReadingPrompt: String { store.t("嗨你好呀，今天天气挺不错的，我们像平时聊天一样轻松说说话吧，有什么想法随时告诉我。") }

    var body: some View {
        let dark = colorScheme == .dark
        let accentColor = Color(dsh: store.resolvedAccent(dark: dark).seedColor(dark: dark))

        NavigationStack {
            ZStack {
                DshAuroraBackdrop(
                    theme: store.visualTheme,
                    accent: store.resolvedAccent(dark: dark),
                    pluginBackground: store.activePluginBackground
                )

                ScrollView {
                    VStack(alignment: .leading, spacing: 18) {
                        // Step 1: Name, Orb Color & Personality
                        VStack(alignment: .leading, spacing: 12) {
                            HStack(spacing: 14) {
                                VoiceOrbView(palette: orbPalette, size: 58, isActive: true, pulseLevel: recorder.isRecording ? recorder.audioLevel : 0)
                                VStack(alignment: .leading, spacing: 6) {
                                    TextField(store.t("给自定义声音起个名字（如：我的声音 / 林溪）"), text: $voiceName)
                                        .font(.headline)
                                        .padding(.horizontal, 10)
                                        .padding(.vertical, 8)
                                        .background(RoundedRectangle(cornerRadius: 10).fill(Color.primary.opacity(0.06)))
                                    TextField(store.t("一句话风格描述（可选，如：温暖自然女声）"), text: $voiceSubtitle)
                                        .font(.caption)
                                        .padding(.horizontal, 10)
                                        .padding(.vertical, 6)
                                        .background(RoundedRectangle(cornerRadius: 10).fill(Color.primary.opacity(0.05)))
                                }
                            }

                            HStack(spacing: 12) {
                                Text(store.t("光球配色"))
                                    .font(.caption.weight(.medium))
                                    .foregroundStyle(.secondary)
                                Spacer()
                                ForEach(VoiceOrbPalette.allCases) { p in
                                    Button {
                                        orbPalette = p
                                    } label: {
                                        VoiceOrbView(palette: p, size: 24, isActive: orbPalette == p)
                                    }
                                    .buttonStyle(.plain)
                                }
                            }

                            Picker(store.t("默认对话情绪"), selection: $persona) {
                                ForEach(VoicePersonaStyle.allCases) { style in
                                    Text(store.t(style.labelZh)).tag(style)
                                }
                            }
                            .pickerStyle(.segmented)
                        }
                        .padding(14)
                        .dshGlassCard(cornerRadius: 20, theme: store.visualTheme, intensity: store.glassIntensity)

                        // Step 2: Reference Audio Input (Record / Import File / Cloud ID)
                        VStack(alignment: .leading, spacing: 12) {
                            Text(store.t("参考声音样本（建议 8–15 秒清晰人声）"))
                                .font(.subheadline.weight(.bold))

                            Picker(store.t("样本来源"), selection: $sourceTab) {
                                Text(store.t("上传音频")).tag(SourceTab.importFile)
                                Text(store.t("现场录音")).tag(SourceTab.record)
                                Text(store.t("文字/ID")).tag(SourceTab.remoteId)
                            }
                            .pickerStyle(.segmented)

                            if sourceTab == .record {
                                VStack(alignment: .leading, spacing: 10) {
                                    Text(store.t("朗读参考文案（自然语调读一遍即可）："))
                                        .font(.caption.weight(.medium))
                                        .foregroundStyle(.secondary)
                                    Text("「\(sampleReadingPrompt)」")
                                        .font(.callout)
                                        .padding(10)
                                        .frame(maxWidth: .infinity, alignment: .leading)
                                        .background(RoundedRectangle(cornerRadius: 12).fill(accentColor.opacity(0.10)))

                                    // Live Waveform + Timer
                                    HStack(spacing: 3) {
                                        ForEach(Array(recorder.waveformLevels.enumerated()), id: \.offset) { _, lvl in
                                            Capsule()
                                                .fill(recorder.isRecording ? accentColor : Color.secondary.opacity(0.35))
                                                .frame(width: 4, height: max(6, lvl * 36))
                                        }
                                        Spacer()
                                        Text(String(format: "%.1fs / 12.5s", recorder.elapsedSeconds))
                                            .font(.caption.monospacedDigit().weight(.semibold))
                                            .foregroundStyle(recorder.isRecording ? accentColor : .secondary)
                                    }
                                    .frame(height: 40)

                                    HStack(spacing: 10) {
                                        Button {
                                            if recorder.isRecording {
                                                recorder.stopRecording()
                                            } else {
                                                recorder.startRecording(locale: store.resolvedSpeechLocale, language: store.languagePreference)
                                            }
                                        } label: {
                                            Label(
                                                recorder.isRecording ? store.t("停止录音") : (recorder.recordedURL == nil ? store.t("开始录制参考音频") : store.t("重新录制")),
                                                systemImage: recorder.isRecording ? "stop.circle.fill" : "mic.circle.fill"
                                            )
                                            .font(.subheadline.weight(.semibold))
                                            .foregroundStyle(.white)
                                            .frame(maxWidth: .infinity)
                                            .padding(.vertical, 11)
                                            .background(Capsule().fill(recorder.isRecording ? Color.red : accentColor))
                                        }
                                        .buttonStyle(.plain)

                                        if let url = recorder.recordedURL, !recorder.isRecording {
                                            Button {
                                                recorder.togglePreviewPlayback(url: url)
                                            } label: {
                                                Image(systemName: recorder.isPlayingPreview ? "stop.fill" : "play.fill")
                                                    .font(.subheadline.weight(.bold))
                                                    .foregroundStyle(accentColor)
                                                    .frame(width: 42, height: 42)
                                                    .background(Circle().fill(accentColor.opacity(0.15)))
                                            }
                                            .buttonStyle(.plain)
                                        }
                                    }
                                }
                                .onChange(of: recorder.autoTranscript) { _, newText in
                                    if !newText.isEmpty {
                                        referenceTranscript = newText
                                    }
                                }
                            } else if sourceTab == .importFile {
                                VStack(alignment: .leading, spacing: 10) {
                                    Button {
                                        showAudioImporter = true
                                    } label: {
                                        HStack(spacing: 10) {
                                            Image(systemName: "waveform.badge.plus")
                                                .font(.title3)
                                                .foregroundStyle(accentColor)
                                            VStack(alignment: .leading, spacing: 2) {
                                                Text(importedFileName.isEmpty ? store.t("从「文件」选择参考音频（m4a / mp3 / wav）") : importedFileName)
                                                    .font(.subheadline.weight(.semibold))
                                                    .foregroundStyle(.primary)
                                                    .lineLimit(1)
                                                if let data = importedAudioData {
                                                    let durStr = importedDurationSec.map { String(format: "%.1fs · ", $0) } ?? ""
                                                    Text("\(durStr)\(data.count / 1024) KB · \(store.t("已就绪，点击可更换"))")
                                                        .font(.caption2)
                                                        .foregroundStyle(.green)
                                                } else {
                                                    Text(store.t("直接上传 mp3 / wav / m4a 音频，无需朗读，自动识别文本并离线克隆"))
                                                        .font(.caption2)
                                                        .foregroundStyle(.secondary)
                                                }
                                            }
                                            Spacer()
                                        }
                                        .padding(12)
                                        .background(RoundedRectangle(cornerRadius: 14).fill(Color.primary.opacity(0.06)))
                                    }
                                    .buttonStyle(.plain)

                                    if isAutoTranscribingUpload {
                                        HStack(spacing: 8) {
                                            ProgressView().controlSize(.mini)
                                            Text(store.t("正在自动识别音频参考文案（可先命名并保存）…"))
                                                .font(.caption2)
                                                .foregroundStyle(.secondary)
                                        }
                                    }

                                    if let url = importedFileURL ?? existingAudioURL {
                                        Button {
                                            recorder.togglePreviewPlayback(url: url)
                                        } label: {
                                            Label(
                                                recorder.isPlayingPreview
                                                    ? store.t("停止试听原声")
                                                    : (importedFileURL != nil ? store.t("试听新导入的参考音频") : store.t("试听当前已保存的参考音频")),
                                                systemImage: recorder.isPlayingPreview ? "stop.fill" : "play.fill"
                                            )
                                            .font(.caption.weight(.semibold))
                                            .foregroundStyle(accentColor)
                                        }
                                        .buttonStyle(.plain)
                                    }
                                }
                            } else {
                                TextField(store.t("输入已有云端 Voice ID / Reference ID / URI"), text: $manualRemoteVoiceId)
                                    .font(.callout)
                                    .textInputAutocapitalization(.never)
                                    .autocorrectionDisabled()
                                    .padding(10)
                                    .background(RoundedRectangle(cornerRadius: 10).fill(Color.primary.opacity(0.06)))
                            }

                            if sourceTab != .remoteId {
                                VStack(alignment: .leading, spacing: 6) {
                                    HStack(spacing: 8) {
                                        Text(store.t("参考音频对应的文字内容（须与裁剪后的音频逐字一致）"))
                                            .font(.caption2)
                                            .foregroundStyle(.secondary)
                                        Spacer()
                                        if let targetURL = importedFileURL ?? existingAudioURL ?? recorder.recordedURL {
                                            Button {
                                                isAutoTranscribingUpload = true
                                                let speechLocale = store.resolvedSpeechLocale
                                                Task {
                                                    let transcribed = await AudioReferenceProcessor.autoTranscribeAudioFile(
                                                        url: targetURL,
                                                        locale: speechLocale,
                                                        expectedDuration: importedDurationSec
                                                    )
                                                    await MainActor.run {
                                                        if !transcribed.isEmpty {
                                                            referenceTranscript = transcribed
                                                        }
                                                        isAutoTranscribingUpload = false
                                                    }
                                                }
                                            } label: {
                                                HStack(spacing: 4) {
                                                    if isAutoTranscribingUpload {
                                                        ProgressView().controlSize(.mini)
                                                    } else {
                                                        Image(systemName: "arrow.clockwise")
                                                            .font(.system(size: 10, weight: .semibold))
                                                    }
                                                    Text(isAutoTranscribingUpload ? store.t("正在重新识别…") : store.t("重新识别音频文案"))
                                                        .font(.caption2.weight(.semibold))
                                                }
                                                .foregroundStyle(accentColor)
                                            }
                                            .buttonStyle(.plain)
                                            .disabled(isAutoTranscribingUpload)
                                        }
                                    }
                                    TextField(store.t("输入或等待自动识别参考文本…"), text: $referenceTranscript, axis: .vertical)
                                        .lineLimit(2...4)
                                        .font(.callout)
                                        .padding(10)
                                        .background(RoundedRectangle(cornerRadius: 10).fill(Color.primary.opacity(0.06)))
                                }
                            }
                        }
                        .padding(14)
                        .dshGlassCard(cornerRadius: 20, theme: store.visualTheme, intensity: store.glassIntensity)

                        // Engine status note
                        let hasLocalCloner = store.resolvedOnDeviceModelDir(for: .onDeviceOmniVoice) != nil
                            || store.resolvedOnDeviceModelDir(for: .onDeviceZipVoice) != nil
                        HStack(spacing: 8) {
                            Image(systemName: (hasLocalCloner || store.isExpressiveTTSReady) ? "checkmark.seal.fill" : "info.circle")
                                .foregroundStyle((hasLocalCloner || store.isExpressiveTTSReady) ? .green : .orange)
                            Text(
                                hasLocalCloner
                                    ? String(format: store.t("保存后直接在本机通过 %@ 离线零样本克隆，无需联网与 API Key。"), "\(store.resolvedOnDeviceModelDir(for: .onDeviceOmniVoice) != nil ? "OmniVoice Metal GPU" : "ZipVoice")")
                                    : (store.isExpressiveTTSReady && store.liveVoiceSettings.engine.isCloudOrSelfHosted
                                        ? String(format: store.t("保存后将自动上传至「%@」完成克隆并永久保留在音色库。"), store.t(store.liveVoiceSettings.engine.shortLabelZh))
                                        : store.t("音频将转为 24kHz 清晰单声道永久保存在音色库；在设置页下载「ZipVoice」或「OmniVoice Metal」后即可离线克隆发声。"))
                            )
                            .font(.caption2)
                            .foregroundStyle(.secondary)
                        }
                        .padding(.horizontal, 6)

                        if let err = errorMessage ?? recorder.errorMessage {
                            Text(err)
                                .font(.caption)
                                .foregroundStyle(.red)
                                .padding(.horizontal, 6)
                        }

                        Button {
                            Task { await saveCustomVoice() }
                        } label: {
                            HStack(spacing: 8) {
                                if isCreating { ProgressView().tint(.white) }
                                Text(
                                    isCreating
                                        ? store.t("正在保存自定义音色…")
                                        : (isEditing ? store.t("保存修改") : store.t("保存自定义声音并设为当前音色"))
                                )
                                .font(.subheadline.weight(.semibold))
                            }
                            .foregroundStyle(.white)
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 13)
                            .background(Capsule().fill(canSubmit ? accentColor : Color.secondary.opacity(0.4)))
                        }
                        .buttonStyle(.plain)
                        .disabled(!canSubmit || isCreating)

                        if isEditing {
                            Button(role: .destructive) {
                                showDeleteConfirm = true
                            } label: {
                                Label(store.t("删除此音色"), systemImage: "trash")
                                    .font(.subheadline.weight(.semibold))
                                    .foregroundStyle(.red)
                                    .frame(maxWidth: .infinity)
                                    .padding(.vertical, 12)
                                    .background(Capsule().fill(Color.red.opacity(0.12)))
                            }
                            .buttonStyle(.plain)
                            .disabled(isCreating)
                        }
                    }
                    .padding(16)
                }
            }
            .navigationTitle(isEditing ? store.t("编辑自定义声音") : store.t("创建自定义声音"))
            .navigationBarTitleDisplayMode(.inline)
            .onAppear {
                guard !didSeedEditing, let v = editingVoice else { return }
                didSeedEditing = true
                voiceName = v.name
                voiceSubtitle = v.subtitle == store.t("自定义克隆音色") ? "" : v.subtitle
                orbPalette = v.orbPalette
                persona = v.recommendedPersona
                referenceTranscript = v.referenceTranscript ?? ""
                existingAudioURL = store.voiceReferenceAudioURL(for: v)
                importedDurationSec = v.referenceDurationSeconds
                if let existing = existingAudioURL {
                    importedFileName = String(format: store.t("当前参考音频（%@，点击可更换）"), "\(existing.lastPathComponent)")
                } else if let remote = v.remoteVoiceIdsByEngine[store.liveVoiceSettings.engine.rawValue], !remote.isEmpty {
                    manualRemoteVoiceId = remote
                    sourceTab = .remoteId
                }
            }
            .alert(store.t("删除自定义音色"), isPresented: $showDeleteConfirm) {
                Button(store.t("取消"), role: .cancel) {}
                Button(store.t("删除"), role: .destructive) {
                    if let v = editingVoice {
                        recorder.stopRecording()
                        recorder.stopPlayback()
                        store.deleteCustomVoice(id: v.id)
                        store.showToast(store.t("已删除自定义音色"))
                        dismiss()
                    }
                }
            } message: {
                Text(String(format: store.t("确定删除自定义克隆音色「%@」及其本地参考音频？此操作无法撤销。"), "\(editingVoice?.name ?? voiceName)"))
            }
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    Button(store.t("取消")) {
                        recorder.stopRecording()
                        recorder.stopPlayback()
                        dismiss()
                    }
                }
            }
            .fileImporter(isPresented: $showAudioImporter, allowedContentTypes: [.audio, .mp3, .wav, .mpeg4Audio]) { result in
                if case let .success(url) = result {
                    let accessed = url.startAccessingSecurityScopedResource()
                    defer { if accessed { url.stopAccessingSecurityScopedResource() } }
                    if let data = try? Data(contentsOf: url), !data.isEmpty {
                        let ext = url.pathExtension.isEmpty ? "m4a" : url.pathExtension.lowercased()
                        let rawCopyURL = FileManager.default.temporaryDirectory
                            .appendingPathComponent("dsh-import-raw-\(UUID().uuidString).\(ext)")
                        try? data.write(to: rawCopyURL, options: .atomic)
                        importedFileName = url.lastPathComponent
                        if voiceName.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                            voiceName = url.deletingPathExtension().lastPathComponent
                        }
                        errorMessage = nil
                        isAutoTranscribingUpload = true
                        let speechLocale = store.resolvedSpeechLocale
                        Task {
                            // CRITICAL: Trim cleanly to a complete sentence at a natural silence valley (<= 12.8s) FIRST,
                            // and transcribe THAT EXACT trimmed WAV so reference audio & reference text align 100% 1-to-1!
                            let preparedURL: URL
                            let preparedData: Data
                            let preparedDuration: Double?
                            if let clean = try? AudioReferenceProcessor.prepareCleanReferenceWAV(from: rawCopyURL, targetMaxSeconds: 12.8) {
                                let trimmedURL = FileManager.default.temporaryDirectory
                                    .appendingPathComponent("dsh-import-24k-\(UUID().uuidString).wav")
                                try? clean.wavData.write(to: trimmedURL, options: .atomic)
                                try? FileManager.default.removeItem(at: rawCopyURL)
                                preparedURL = trimmedURL
                                preparedData = clean.wavData
                                preparedDuration = clean.durationSeconds
                            } else {
                                preparedURL = rawCopyURL
                                preparedData = data
                                preparedDuration = nil
                            }
                            await MainActor.run {
                                if let importedFileURL { try? FileManager.default.removeItem(at: importedFileURL) }
                                importedFileURL = preparedURL
                                importedAudioData = preparedData
                                importedDurationSec = preparedDuration
                            }
                            let transcribed = await AudioReferenceProcessor.autoTranscribeAudioFile(
                                url: preparedURL,
                                locale: speechLocale,
                                expectedDuration: preparedDuration
                            )
                            await MainActor.run {
                                if !transcribed.isEmpty {
                                    referenceTranscript = transcribed
                                }
                                isAutoTranscribingUpload = false
                            }
                        }
                    } else {
                        errorMessage = store.t("无法读取所选音频文件")
                    }
                }
            }
            .onDisappear {
                recorder.stopRecording()
                recorder.stopPlayback()
                if let importedFileURL { try? FileManager.default.removeItem(at: importedFileURL) }
                if let url = recorder.recordedURL { try? FileManager.default.removeItem(at: url) }
            }
        }
    }

    private var canSubmit: Bool {
        guard !voiceName.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { return false }
        if isEditing {
            // When editing, user can update name/subtitle/orb/persona/transcript without replacing audio!
            return !recorder.isRecording
        }
        switch sourceTab {
        case .record:
            return recorder.recordedURL != nil && !recorder.isRecording
        case .importFile:
            return importedAudioData != nil
        case .remoteId:
            return !manualRemoteVoiceId.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        }
    }

    private func saveCustomVoice() async {
        isCreating = true
        errorMessage = nil
        recorder.stopRecording()
        recorder.stopPlayback()
        defer { isCreating = false }

        do {
            var newAudioData: Data? = nil
            var ext = "m4a"
            var mime = "audio/mp4"
            var duration: Double? = importedDurationSec

            switch sourceTab {
            case .record:
                if let url = recorder.recordedURL, let data = try? Data(contentsOf: url), !data.isEmpty {
                    newAudioData = data
                    ext = "m4a"
                    mime = "audio/mp4"
                    duration = recorder.elapsedSeconds
                } else if !isEditing {
                    errorMessage = store.t("请先录制一段 5–15 秒的参考音频")
                    return
                }
            case .importFile:
                if let data = importedAudioData, !data.isEmpty {
                    newAudioData = data
                    let rawExt = (importedFileURL?.pathExtension ?? "m4a").lowercased()
                    ext = rawExt.isEmpty ? "m4a" : rawExt
                    mime = ext == "mp3" ? "audio/mpeg" : (ext == "wav" ? "audio/wav" : "audio/mp4")
                    duration = importedDurationSec
                } else if !isEditing {
                    errorMessage = store.t("请先选择一个本地音频文件")
                    return
                }
            case .remoteId:
                newAudioData = nil
                duration = nil
            }

            if let existing = editingVoice {
                let updated = try await store.updateCustomVoice(
                    id: existing.id,
                    name: voiceName,
                    subtitle: voiceSubtitle,
                    orbPalette: orbPalette,
                    persona: persona,
                    newAudioData: newAudioData,
                    fileExtension: ext,
                    mimeType: mime,
                    transcript: referenceTranscript,
                    durationSeconds: duration,
                    manualRemoteVoiceId: sourceTab == .remoteId ? manualRemoteVoiceId : nil
                )
                store.showToast(String(format: store.t("已更新自定义音色「%@」"), "\(updated.name)"))
                dismiss()
            } else {
                let created = try await store.createCustomVoice(
                    name: voiceName,
                    subtitle: voiceSubtitle,
                    orbPalette: orbPalette,
                    persona: persona,
                    audioData: newAudioData ?? Data(),
                    fileExtension: ext,
                    mimeType: mime,
                    transcript: referenceTranscript,
                    durationSeconds: duration,
                    manualRemoteVoiceId: sourceTab == .remoteId ? manualRemoteVoiceId : nil
                )
                store.showToast(String(format: store.t("已保存自定义音色「%@」"), "\(created.name)"))
                dismiss()
            }
        } catch {
            errorMessage = error.localizedDescription
        }
    }
}

// MARK: - In-Call Quick Voice, Persona & Flash Route Switcher Sheet (Opened Directly Inside Live Voice)

struct LiveVoiceQuickSwitcherSheet: View {
    @Environment(AppStore.self) private var store
    @Environment(\.dismiss) private var dismiss
    let onOpenFullVoiceSettings: () -> Void

    @State private var speaker = NativeSpeechSpeaker()
    @State private var showCloneWizard = false
    @State private var editingVoice: VoiceProfile?
    @State private var deletingVoice: VoiceProfile?

    var body: some View {
        let settings = store.liveVoiceSettings
        let activeVoice = settings.activeVoice
        let activeRoute = store.liveVoiceSessionRouteOverride ?? store.resolvedLiveVoiceRoute
        let allRoutes = store.rankedLiveVoiceRoutes

        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 18) {
                    // Quick Voice Switcher Grid
                    VStack(alignment: .leading, spacing: 10) {
                        HStack {
                            Text(store.t("切换对话音色"))
                                .font(.headline)
                            Spacer()
                            Button {
                                speaker.stop()
                                showCloneWizard = true
                            } label: {
                                Label(store.t("克隆声音"), systemImage: "plus")
                                    .font(.caption.weight(.semibold))
                                    .foregroundStyle(.white)
                                    .padding(.horizontal, 10)
                                    .padding(.vertical, 6)
                                    .background(Capsule().fill(Color(hex: 0x2563EB)))
                            }
                            .buttonStyle(.plain)
                        }

                        ScrollView(.horizontal, showsIndicators: false) {
                            HStack(spacing: 10) {
                                ForEach(settings.allVoices) { voice in
                                    let selected = voice.id == activeVoice.id
                                    let previewing = speaker.previewingVoiceId == voice.id
                                    VStack(spacing: 7) {
                                        VoiceOrbView(
                                            palette: voice.orbPalette,
                                            size: 46,
                                            isActive: selected || previewing,
                                            pulseLevel: previewing ? speaker.outputAudioLevel : 0
                                        )
                                        Text(voice.name)
                                            .font(.caption.weight(.semibold))
                                            .lineLimit(1)
                                        HStack(spacing: 6) {
                                            Button {
                                                let sentence = settings.personaStyle.previewSentence(in: store.languagePreference)
                                                speaker.previewVoice(
                                                    voice: voice,
                                                    text: sentence,
                                                    locale: store.resolvedSpeechLocale,
                                                    expressive: store.makeExpressiveTTSConfig(for: voice),
                                                    keepLiveAudioSession: true
                                                )
                                            } label: {
                                                Image(systemName: previewing ? "stop.fill" : "play.fill")
                                                    .font(.system(size: 10, weight: .bold))
                                                    .foregroundStyle(previewing ? .white : Color(hex: 0x38BDF8))
                                                    .frame(width: 28, height: 22)
                                                    .background(Capsule().fill(previewing ? Color(hex: 0x2563EB) : Color.white.opacity(0.12)))
                                            }
                                            .buttonStyle(.plain)

                                            if voice.isCustom {
                                                Menu {
                                                    Button {
                                                        speaker.stop()
                                                        editingVoice = voice
                                                    } label: {
                                                        Label(store.t("编辑音色"), systemImage: "pencil")
                                                    }
                                                    Button(role: .destructive) {
                                                        speaker.stop()
                                                        deletingVoice = voice
                                                    } label: {
                                                        Label(store.t("删除音色"), systemImage: "trash")
                                                    }
                                                } label: {
                                                    Image(systemName: "ellipsis")
                                                        .font(.system(size: 10, weight: .bold))
                                                        .foregroundStyle(.white.opacity(0.8))
                                                        .frame(width: 22, height: 22)
                                                        .background(Circle().fill(Color.white.opacity(0.12)))
                                                }
                                            }
                                        }
                                    }
                                    .padding(10)
                                    .frame(width: 104)
                                    .background(RoundedRectangle(cornerRadius: 16).fill(selected ? Color(hex: 0x2563EB).opacity(0.28) : Color.white.opacity(0.07)))
                                    .overlay(RoundedRectangle(cornerRadius: 16).strokeBorder(selected ? Color(hex: 0x38BDF8) : Color.white.opacity(0.10), lineWidth: selected ? 1.4 : 0.7))
                                    .onTapGesture {
                                        store.selectLiveVoice(voice.id)
                                    }
                                    .contextMenu {
                                        if voice.isCustom {
                                            Button {
                                                speaker.stop()
                                                editingVoice = voice
                                            } label: {
                                                Label(store.t("编辑音色"), systemImage: "pencil")
                                            }
                                            Button(role: .destructive) {
                                                speaker.stop()
                                                deletingVoice = voice
                                            } label: {
                                                Label(store.t("删除音色"), systemImage: "trash")
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Quick Persona Switcher
                    VStack(alignment: .leading, spacing: 8) {
                        Text(store.t("说话情绪风格"))
                            .font(.subheadline.weight(.bold))
                        HStack(spacing: 8) {
                            ForEach(VoicePersonaStyle.allCases) { style in
                                let selected = settings.personaStyle == style
                                Button {
                                    var next = store.liveVoiceSettings
                                    next.personaStyle = style
                                    store.updateLiveVoiceSettings(next)
                                } label: {
                                    Text(store.t(style.labelZh))
                                        .font(.caption.weight(.semibold))
                                        .foregroundStyle(selected ? .white : .white.opacity(0.75))
                                        .frame(maxWidth: .infinity)
                                        .padding(.vertical, 8)
                                        .background(Capsule().fill(selected ? Color(hex: 0x2563EB) : Color.white.opacity(0.09)))
                                }
                                .buttonStyle(.plain)
                            }
                        }
                    }

                    // Quick Flash Route Switcher (Non-destructive to Main Chat)
                    VStack(alignment: .leading, spacing: 8) {
                        HStack {
                            Text(store.t("实时极速路由模型"))
                                .font(.subheadline.weight(.bold))
                            Spacer()
                            if store.liveVoiceSessionRouteOverride != nil {
                                Button(store.t("恢复自动 Flash")) {
                                    store.liveVoiceSessionRouteOverride = nil
                                }
                                .font(.caption)
                                .foregroundStyle(Color(hex: 0x38BDF8))
                            }
                        }
                        ForEach(Array(allRoutes.prefix(6))) { cand in
                            quickRouteRow(cand: cand, selected: cand.id == activeRoute.id)
                        }
                    }

                    Button {
                        speaker.stop()
                        dismiss()
                        onOpenFullVoiceSettings()
                    } label: {
                        HStack {
                            Image(systemName: "slider.horizontal.3")
                            Text("\(store.t("语音引擎设置"))（\(store.t(settings.engine.shortLabelZh))）")
                                .font(.subheadline.weight(.medium))
                            Spacer()
                            Image(systemName: "chevron.right").font(.caption)
                        }
                        .foregroundStyle(.white.opacity(0.9))
                        .padding(12)
                        .background(RoundedRectangle(cornerRadius: 14).fill(Color.white.opacity(0.08)))
                    }
                    .buttonStyle(.plain)
                }
                .padding(16)
            }
            .background(Color(hex: 0x070C17).ignoresSafeArea())
            .navigationTitle(store.t("实时语音设置"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button(store.t("完成")) {
                        speaker.stop()
                        dismiss()
                    }
                }
            }
            .sheet(isPresented: $showCloneWizard) {
                VoiceCloneWizardSheet()
                    .environment(store)
            }
            .sheet(item: $editingVoice) { voice in
                VoiceCloneWizardSheet(editingVoice: voice)
                    .environment(store)
            }
            .alert(store.t("删除自定义音色"), isPresented: Binding(
                get: { deletingVoice != nil },
                set: { if !$0 { deletingVoice = nil } }
            )) {
                Button(store.t("取消"), role: .cancel) { deletingVoice = nil }
                Button(store.t("删除"), role: .destructive) {
                    if let v = deletingVoice {
                        speaker.stop()
                        store.deleteCustomVoice(id: v.id)
                        store.showToast(store.t("已删除自定义音色"))
                    }
                    deletingVoice = nil
                }
            } message: {
                Text(String(format: store.t("确定删除自定义克隆音色「%@」及其本地参考音频？此操作无法撤销。"), "\(deletingVoice?.name ?? "")"))
            }
            .onDisappear {
                speaker.stop()
            }
        }
        .preferredColorScheme(.dark)
        .presentationDetents([.medium, .large])
    }

    private func quickRouteRow(cand: LiveVoiceModelRouteCandidate, selected: Bool) -> some View {
        Button {
            store.liveVoiceSessionRouteOverride = cand
        } label: {
            HStack(spacing: 10) {
                VendorIconView(
                    brand: ModelVendorBrand.detect(modelId: cand.modelId, providerName: cand.provider.name),
                    size: 18
                )
                VStack(alignment: .leading, spacing: 1) {
                    Text(cand.displayTitle)
                        .font(.subheadline.weight(.medium))
                        .foregroundStyle(.white)
                    Text("\(cand.provider.name) · \(store.t(cand.tierLabelZh))")
                        .font(.caption2)
                        .foregroundStyle(.white.opacity(0.62))
                }
                Spacer()
                if let ms = cand.averageTTFTMs {
                    Text("\(ms)ms")
                        .font(.caption2.monospacedDigit())
                        .foregroundStyle(Color(hex: 0x34D399))
                }
                if selected {
                    Image(systemName: "checkmark.circle.fill")
                        .foregroundStyle(Color(hex: 0x38BDF8))
                }
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 9)
            .background(RoundedRectangle(cornerRadius: 14).fill(selected ? Color(hex: 0x2563EB).opacity(0.24) : Color.white.opacity(0.06)))
        }
        .buttonStyle(.plain)
    }
}
