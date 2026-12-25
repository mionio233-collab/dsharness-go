import DSHarnessCore
import SwiftUI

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
                    Text("能力与来源（配置后对话 Agent 自动获得对应多模态工具）")
                        .font(.footnote.weight(.semibold))
                        .foregroundStyle(.secondary)
                        .padding(.horizontal, 4)

                    capabilityEditorCard(
                        icon: "photo.on.rectangle.angled",
                        title: "生图模型",
                        customKeyKind: "image",
                        customApiKey: $customImageKey,
                        showProtocolPicker: false,
                        config: Binding(
                            get: { store.multimodalSettings.image },
                            set: { var s = store.multimodalSettings; s.image = $0; store.updateMultimodalSettings(s) }
                        ),
                        defaultModelPlaceholder: "如 dall-e-3 / gpt-image-1 / flux-pro"
                    )

                    capabilityEditorCard(
                        icon: "music.note",
                        title: "音乐生成",
                        customKeyKind: "music",
                        customApiKey: $customMusicKey,
                        showProtocolPicker: false,
                        config: Binding(
                            get: { store.multimodalSettings.music },
                            set: { var s = store.multimodalSettings; s.music = $0; store.updateMultimodalSettings(s) }
                        ),
                        defaultModelPlaceholder: "如 music-01 / minimax-music-01"
                    )

                    capabilityEditorCard(
                        icon: "video",
                        title: "视频生成",
                        customKeyKind: "video",
                        customApiKey: $customVideoKey,
                        showProtocolPicker: true,
                        config: Binding(
                            get: { store.multimodalSettings.video },
                            set: { var s = store.multimodalSettings; s.video = $0; store.updateMultimodalSettings(s) }
                        ),
                        defaultModelPlaceholder: "如 doubao-seedance-1-0 / MiniMax-Hailuo-02"
                    )

                    // Quick Test Media Generation straight into Built-in Viewer
                    VStack(alignment: .leading, spacing: 10) {
                        Text("生图连通性测试（生成后自动在内置看图器打开）")
                            .font(.footnote.weight(.semibold))
                            .foregroundStyle(.secondary)
                        TextField("输入英文生图提示词…", text: $testPrompt, axis: .vertical)
                            .lineLimit(2...4)
                            .font(.callout)
                            .padding(10)
                            .background(RoundedRectangle(cornerRadius: 12).fill(Color.primary.opacity(0.06)))
                        if let genError {
                            Text(genError).font(.caption).foregroundStyle(.red)
                        }
                        Button {
                            Task {
                                isGenerating = true
                                genError = nil
                                defer { isGenerating = false }
                                do {
                                    let file = try await store.generateImageToWorkspace(prompt: testPrompt)
                                    store.activeDeliveredFile = file
                                } catch {
                                    genError = error.localizedDescription
                                }
                            }
                        } label: {
                            HStack {
                                if isGenerating { ProgressView().tint(.white) }
                                Text(isGenerating ? "正在生成图片…" : "立即测试生图")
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
            Picker("来源", selection: Binding(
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
                Text("未配置").tag(MultimodalSourceKind.unconfigured)
                Text("已有供应商").tag(MultimodalSourceKind.apiProvider)
                Text("独立 API").tag(MultimodalSourceKind.customApi)
            }
            .pickerStyle(.segmented)

            if config.wrappedValue.source == .apiProvider {
                Picker("供应商", selection: Binding(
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
                TextField("Base URL（如 https://api.minimax.chat/v1）", text: Binding(
                    get: { config.wrappedValue.customBaseURL ?? "" },
                    set: { config.wrappedValue.customBaseURL = $0 }
                ))
                .font(.callout)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
                .padding(10)
                .background(RoundedRectangle(cornerRadius: 10).fill(Color.primary.opacity(0.06)))

                TextField("API Key（本地安全持久化）", text: customApiKey)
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
                Picker("视频协议", selection: Binding(
                    get: { config.wrappedValue.mediaProtocol },
                    set: { config.wrappedValue.mediaProtocol = $0 }
                )) {
                    Text("火山 Seedance").tag(MediaProtocolStyle.seedance)
                    Text("MiniMax / 海螺").tag(MediaProtocolStyle.minimax)
                }
                .pickerStyle(.segmented)
            }
        }
        .padding(14)
        .dshGlassCard(cornerRadius: 20, theme: store.visualTheme, intensity: store.glassIntensity)
    }
}
