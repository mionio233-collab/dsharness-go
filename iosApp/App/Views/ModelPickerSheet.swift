import DSHarnessCore
import SwiftUI
#if canImport(UIKit)
import UIKit
#endif

/// Full Android-parity Model Picker Sheet (`ModelPickerSheet.kt`, `34_model_sheet_max_bolt_on.png`):
/// - Dynamic per-model Context Window pill (`1M 上下文` / `200K 上下文` / `128K 上下文`)
/// - 5-tier Starlight Reasoning Effort Slider (`关闭` / `低` / `中` / `高` / `Ultra`) with tick dots,
///   clean pure-blue track on non-max levels, 24 soft-glow meteor star particles ONLY on Ultra or Fast Bolt,
///   top-right Reset button, and `UISelectionFeedbackGenerator` haptics
/// - "全部厂商" pill + multi-provider pills (auto-disambiguating duplicate names) + "+ 其他 API 厂商"
/// - Filters out image/media generation models from chat grid + 1-tap missing-Key CTA!
struct ModelPickerSheet: View {
    @Environment(AppStore.self) private var store
    @Environment(\.dismiss) private var dismiss
    @Environment(\.colorScheme) private var colorScheme
    @State private var selectedProviderId: String = "" // "__ALL__" for all providers
    @State private var showAddProvider = false
    @State private var editingProvider: ApiProviderProfile?

    private static let allProvidersSentinel = "__ALL__"

    private var configuredProviders: [ApiProviderProfile] {
        store.configuredPhoneProviders
    }

    private var currentProvider: ApiProviderProfile? {
        configuredProviders.first(where: { $0.id == selectedProviderId }) ?? configuredProviders.first
    }

    private var isAllMode: Bool {
        selectedProviderId == Self.allProvidersSentinel
    }

    var body: some View {
        let dark = colorScheme == .dark
        let accentColor = Color(dsh: store.resolvedAccent(dark: dark).seedColor(dark: dark))
        let activeSelection = store.activeSelectablePhoneModel
        let allSelectable = store.selectablePhoneModels
        NavigationStack {
            ZStack {
                DshAuroraBackdrop(theme: store.visualTheme, accent: store.resolvedAccent(dark: dark))

                ScrollView {
                    VStack(alignment: .leading, spacing: 18) {
                        // Top Row: Title + Dynamic Context Pill (only when a usable model is active) + Close
                        HStack(spacing: 10) {
                            Text(store.t("选择模型"))
                                .font(.title3.weight(.bold))
                            if let activeSelection {
                                Text(activeSelection.provider.resolvedContextWindowLabel(for: activeSelection.modelId))
                                    .font(.caption.weight(.semibold))
                                    .foregroundStyle(accentColor)
                                    .padding(.horizontal, 10)
                                    .padding(.vertical, 4)
                                    .background(Capsule().fill(accentColor.opacity(dark ? 0.22 : 0.14)))
                            }
                            Spacer()
                            DshGlassCircleButton(systemImage: "xmark", theme: store.visualTheme, size: 36) {
                                dismiss()
                            }
                        }

                        // Codex-style 5-Tier Starlight Reasoning Effort Slider Card (shown when a usable model is active)
                        if let activeSelection {
                            StarlightReasoningCard(
                                modelId: activeSelection.modelId,
                                providerName: activeSelection.provider.name,
                                effort: Binding(get: { store.reasoningEffort }, set: { store.setReasoningEffort($0) }),
                                fastBoost: Binding(get: { store.fastBoost }, set: { _ in store.toggleFastBoost() }),
                                theme: store.visualTheme,
                                intensity: store.glassIntensity,
                                onReset: {
                                    withAnimation(.snappy) {
                                        store.setReasoningEffort(.medium)
                                        if store.fastBoost { store.toggleFastBoost() }
                                    }
                                    store.showToast(store.t("已重置推理强度与加速开关"))
                                }
                            )
                        }

                        // Horizontal provider pills: 全部厂商 + Configured Providers ONLY + "+ 其他 API 厂商"
                        ScrollView(.horizontal, showsIndicators: false) {
                            HStack(spacing: 10) {
                                if configuredProviders.count > 1 {
                                    Button {
                                        withAnimation(.snappy) { selectedProviderId = Self.allProvidersSentinel }
                                    } label: {
                                        HStack(spacing: 5) {
                                            Image(systemName: "square.grid.2x2")
                                                .font(.caption.weight(.semibold))
                                            Text(store.t("全部厂商"))
                                                .font(.subheadline.weight(isAllMode ? .semibold : .medium))
                                        }
                                        .foregroundStyle(isAllMode ? accentColor : .primary)
                                        .padding(.horizontal, 14)
                                        .padding(.vertical, 9)
                                        .dshGlassCapsule(theme: store.visualTheme, intensity: store.glassIntensity, tint: isAllMode ? accentColor : nil)
                                        .overlay(Capsule().strokeBorder(isAllMode ? accentColor : .clear, lineWidth: 1.4))
                                    }
                                    .buttonStyle(.plain)
                                }

                                ForEach(configuredProviders) { provider in
                                    let isSelected = !isAllMode && provider.id == currentProvider?.id
                                    let providerBrand = ModelVendorBrand.detectProvider(name: provider.name, baseURL: provider.baseURL)
                                    let hasDuplicateName = configuredProviders.filter { $0.name == provider.name }.count > 1
                                    let pillLabel: String = {
                                        guard hasDuplicateName, let host = URL(string: provider.baseURL)?.host else { return provider.name }
                                        let parts = host.split(separator: ".").map(String.init)
                                        let shortHost = parts.count >= 3 ? parts[parts.count - 2] : (parts.first ?? host)
                                        return "\(provider.name) · \(shortHost)"
                                    }()
                                    Button {
                                        withAnimation(.snappy) { selectedProviderId = provider.id }
                                    } label: {
                                        HStack(spacing: 6) {
                                            if providerBrand == .generic {
                                                Image(systemName: "sparkles")
                                                    .font(.system(size: 14, weight: .semibold))
                                                    .foregroundStyle(isSelected ? accentColor : .secondary)
                                            } else {
                                                VendorIconView(brand: providerBrand, size: 16)
                                            }
                                            Text(pillLabel)
                                                .font(.subheadline.weight(isSelected ? .semibold : .medium))
                                                .foregroundStyle(isSelected ? accentColor : .primary)
                                        }
                                        .padding(.horizontal, 14)
                                        .padding(.vertical, 9)
                                        .dshGlassCapsule(theme: store.visualTheme, intensity: store.glassIntensity, tint: isSelected ? accentColor : nil)
                                        .overlay(
                                            Capsule().strokeBorder(isSelected ? accentColor : .clear, lineWidth: 1.4)
                                        )
                                    }
                                    .buttonStyle(.plain)
                                }

                                Button {
                                    showAddProvider = true
                                } label: {
                                    HStack(spacing: 5) {
                                        Image(systemName: "plus")
                                            .font(.caption.weight(.bold))
                                        Text(store.t("其他 API 厂商"))
                                            .font(.subheadline.weight(.medium))
                                    }
                                    .foregroundStyle(.secondary)
                                    .padding(.horizontal, 14)
                                    .padding(.vertical, 9)
                                    .dshGlassCapsule(theme: store.visualTheme, intensity: store.glassIntensity)
                                }
                                .buttonStyle(.plain)
                            }
                            .padding(.vertical, 2)
                        }

                        // Displayed usable models (Android parity: empty state CTA when no API Key / models are configured)
                        let displayedPairs: [(provider: ApiProviderProfile, modelId: String)] = {
                            if isAllMode || currentProvider == nil {
                                return allSelectable
                            }
                            let targetId = currentProvider!.id
                            return allSelectable.filter { $0.provider.id == targetId }
                        }()

                        if displayedPairs.isEmpty {
                            VStack(alignment: .leading, spacing: 12) {
                                HStack(spacing: 8) {
                                    Image(systemName: "key.slash")
                                        .font(.subheadline.weight(.semibold))
                                        .foregroundStyle(.orange)
                                    Text(store.t("尚未配置可用模型"))
                                        .font(.subheadline.weight(.semibold))
                                        .foregroundStyle(.primary)
                                }
                                Text(store.t("请先配置 API Key 并拉取模型列表"))
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                                Button {
                                    editingProvider = store.providerForQuickKeyEditor
                                } label: {
                                    HStack(spacing: 6) {
                                        Image(systemName: "key.fill")
                                            .font(.caption.weight(.semibold))
                                        Text(store.t("配置 API Key 与模型服务商"))
                                            .font(.subheadline.weight(.semibold))
                                    }
                                    .foregroundStyle(accentColor)
                                    .frame(maxWidth: .infinity)
                                    .padding(.vertical, 11)
                                    .dshGlassCapsule(theme: store.visualTheme, intensity: store.glassIntensity, tint: accentColor)
                                }
                                .buttonStyle(.plain)
                            }
                            .padding(16)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .dshGlassCard(cornerRadius: 20, theme: store.visualTheme, intensity: store.glassIntensity)
                        } else {
                            LazyVGrid(columns: [GridItem(.flexible(), spacing: 12), GridItem(.flexible(), spacing: 12)], spacing: 12) {
                                ForEach(Array(displayedPairs.enumerated()), id: \.offset) { _, pair in
                                    let provider = pair.provider
                                    let modelId = pair.modelId
                                    let isChosen = activeSelection?.provider.id == provider.id && activeSelection?.modelId == modelId
                                    let brand = ModelVendorBrand.detect(modelId: modelId, providerName: provider.name)
                                    Button {
                                        withAnimation(.snappy) {
                                            store.selectModel(modelId, providerId: provider.id)
                                        }
                                        dismiss()
                                    } label: {
                                        VStack(alignment: .leading, spacing: 8) {
                                            HStack(spacing: 7) {
                                                VendorIconView(brand: brand, size: 18)
                                                Text(ModelNameFormatter.displayTitle(for: modelId))
                                                    .font(.subheadline.weight(.semibold))
                                                    .foregroundStyle(.primary)
                                                    .lineLimit(1)
                                                Spacer(minLength: 2)
                                                if isChosen {
                                                    Image(systemName: "checkmark.circle.fill")
                                                        .font(.subheadline)
                                                        .foregroundStyle(accentColor)
                                                }
                                            }
                                            .frame(height: 22)

                                            HStack(spacing: 6) {
                                                Text(modelId)
                                                    .font(.caption)
                                                    .foregroundStyle(.secondary)
                                                    .lineLimit(1)
                                                Spacer(minLength: 2)
                                                if let badge = ModelNameFormatter.dateBadge(for: modelId) {
                                                    Text(badge)
                                                        .font(.caption2.weight(.semibold))
                                                        .foregroundStyle(accentColor)
                                                        .padding(.horizontal, 7)
                                                        .padding(.vertical, 2)
                                                        .background(Capsule().fill(accentColor.opacity(dark ? 0.24 : 0.14)))
                                                }
                                            }
                                            .frame(height: 20)
                                        }
                                        .padding(14)
                                        .frame(maxWidth: .infinity, minHeight: 78, alignment: .topLeading)
                                        .contentShape(RoundedRectangle(cornerRadius: 18, style: .continuous))
                                        .dshGlassCard(
                                            cornerRadius: 18,
                                            theme: store.visualTheme,
                                            intensity: store.glassIntensity,
                                            tint: isChosen ? accentColor : nil,
                                            interactive: true
                                        )
                                        .overlay(
                                            RoundedRectangle(cornerRadius: 18, style: .continuous)
                                                .strokeBorder(isChosen ? accentColor : .clear, lineWidth: 1.5)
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
            .onAppear {
                selectedProviderId = store.activeSelectablePhoneModel?.provider.id
                    ?? configuredProviders.first?.id
                    ?? Self.allProvidersSentinel
                store.isModalOverlayActive = true
            }
            .onDisappear {
                store.isModalOverlayActive = false
            }
            .sheet(isPresented: $showAddProvider) {
                ProviderEditorSheet(existing: nil, initialApiKey: "")
                    .environment(store)
            }
            .sheet(item: $editingProvider) { provider in
                ProviderEditorSheet(existing: provider, initialApiKey: store.loadApiKey(for: provider.id))
                    .environment(store)
            }
        }
        .presentationDetents([.medium, .large])
        .presentationDragIndicator(.visible)
    }
}

/// Codex-style 5-Tier Starlight Reasoning Effort Slider matching Android `34_model_sheet_max_bolt_on.png`:
/// - Non-max levels (`off` / `low` / `medium` / `high`): crisp pure-blue track with tick dots, ZERO noisy bars
/// - Ultra (`xhigh`) OR Lightning Boost (`fastBoost`): luminous blue-to-violet nebula track with 24 soft-glowing meteor particles
/// - Top-right Reset button + `UISelectionFeedbackGenerator` haptic tick on tier change!
private struct StarlightReasoningCard: View {
    @Environment(AppStore.self) private var store
    let modelId: String
    let providerName: String
    @Binding var effort: ReasoningEffort
    @Binding var fastBoost: Bool
    let theme: AppVisualTheme
    let intensity: GlassIntensityPreference
    let onReset: () -> Void

    private var brand: ModelVendorBrand {
        ModelVendorBrand.detect(modelId: modelId, providerName: providerName)
    }

    private var showStarfield: Bool {
        fastBoost || effort == .xhigh
    }

    private var activeGradient: LinearGradient {
        if showStarfield {
            return LinearGradient(
                colors: [Color(hex: 0x2563EB), Color(hex: 0x6366F1), Color(hex: 0x9333EA), Color(hex: 0xA855F7)],
                startPoint: .leading,
                endPoint: .trailing
            )
        }
        switch effort {
        case .off:
            return LinearGradient(colors: [Color.gray.opacity(0.42), Color.gray.opacity(0.55)], startPoint: .leading, endPoint: .trailing)
        case .low:
            return LinearGradient(colors: [Color(hex: 0x60A5FA), Color(hex: 0x38BDF8)], startPoint: .leading, endPoint: .trailing)
        case .medium, .high:
            return LinearGradient(colors: [Color(hex: 0x2563EB), Color(hex: 0x3B82F6)], startPoint: .leading, endPoint: .trailing)
        case .xhigh:
            return LinearGradient(colors: [Color(hex: 0x2563EB), Color(hex: 0x9333EA)], startPoint: .leading, endPoint: .trailing)
        }
    }

    var body: some View {
        VStack(spacing: 14) {
            // Horizontally aligned: Lightning icon (color only, no plate) | Effort Label | Reset
            HStack {
                Button {
                    #if canImport(UIKit)
                    UIImpactFeedbackGenerator(style: .light).impactOccurred()
                    #endif
                    withAnimation(.spring(response: 0.28, dampingFraction: 0.65)) {
                        fastBoost.toggle()
                    }
                } label: {
                    Image(systemName: fastBoost ? "bolt.fill" : "bolt")
                        .font(.system(size: 20, weight: .semibold))
                        .foregroundStyle(fastBoost ? Color(hex: 0x9333EA) : .secondary)
                        .frame(width: 36, height: 32)
                }
                .buttonStyle(.plain)
                .accessibilityLabel(store.t("闪电加速"))

                Spacer()

                Text(store.t(effort.labelZh))
                    .font(.title3.weight(.bold))
                    .foregroundStyle(showStarfield ? Color(hex: 0x8B5CF6) : (effort == .off ? .secondary : Color(hex: 0x2563EB)))

                Spacer()

                Button(action: onReset) {
                    Image(systemName: "arrow.counterclockwise")
                        .font(.system(size: 16, weight: .semibold))
                        .foregroundStyle(.secondary)
                        .frame(width: 36, height: 32)
                }
                .buttonStyle(.plain)
                .accessibilityLabel(store.t("重置推理强度"))
            }

            // Selected model subtitle row with pure vendor logo
            HStack(spacing: 6) {
                VendorIconView(brand: brand, size: 17)
                Text(modelId)
                    .font(.subheadline.weight(.medium))
                    .foregroundStyle(.primary.opacity(0.86))
                    .lineLimit(1)
            }

            // 5-tier Starlight track slider with tick dots & soft-glow meteor particles
            GeometryReader { geo in
                let width = max(geo.size.width, 1)
                let stepCount = 5
                let thumbDiameter: CGFloat = 34
                let trackHeight: CGFloat = 34
                let fraction = CGFloat(effort.sliderIndex) / CGFloat(stepCount - 1)
                let fillWidth = thumbDiameter + (width - thumbDiameter) * fraction

                ZStack(alignment: .leading) {
                    Capsule()
                        .fill(Color.primary.opacity(0.08))
                        .frame(height: trackHeight)

                    // Subtle tick dots along track
                    HStack {
                        ForEach(0..<stepCount, id: \.self) { idx in
                            Circle()
                                .fill(Color.primary.opacity(idx <= effort.sliderIndex ? 0.0 : 0.22))
                                .frame(width: 4.5, height: 4.5)
                            if idx < stepCount - 1 { Spacer() }
                        }
                    }
                    .padding(.horizontal, thumbDiameter / 2)

                    if showStarfield {
                        TimelineView(.animation(minimumInterval: 1.0 / 30.0)) { timeline in
                            let t = timeline.date.timeIntervalSinceReferenceDate
                            let speed: Double = fastBoost ? 3.2 : 1.7
                            let maxTail: CGFloat = fastBoost ? 24 : 13

                            ZStack(alignment: .leading) {
                                Capsule()
                                    .fill(activeGradient)
                                    .frame(width: fillWidth, height: trackHeight)

                                Canvas { ctx, size in
                                    let count = fastBoost ? 24 : 18
                                    for i in 0..<count {
                                        let seed = Double(i) * 1.6180339887
                                        let speedVar = 0.65 + 0.7 * abs(sin(seed * 7.3))
                                        let xFrac = (seed * 0.41 + t * 0.22 * speed * speedVar).truncatingRemainder(dividingBy: 1.0)
                                        let yFrac = 0.16 + 0.68 * abs(sin(seed * 4.7))
                                        let x = CGFloat(xFrac) * size.width
                                        let y = CGFloat(yFrac) * size.height
                                        let tailLen = maxTail * CGFloat(0.5 + 0.5 * abs(cos(seed * 2.9)))

                                        // Soft tapered meteor tail
                                        let tailPath = Path { p in
                                            p.move(to: CGPoint(x: max(0, x - tailLen), y: y))
                                            p.addLine(to: CGPoint(x: x, y: y))
                                        }
                                        ctx.stroke(
                                            tailPath,
                                            with: .linearGradient(
                                                Gradient(colors: [.white.opacity(0.0), .white.opacity(fastBoost ? 0.68 : 0.48)]),
                                                startPoint: CGPoint(x: max(0, x - tailLen), y: y),
                                                endPoint: CGPoint(x: x, y: y)
                                            ),
                                            style: StrokeStyle(lineWidth: 1.3, lineCap: .round)
                                        )

                                        // Soft outer halo + crisp bright star core
                                        let haloR: CGFloat = fastBoost ? 3.6 : 2.8
                                        ctx.fill(
                                            Path(ellipseIn: CGRect(x: x - haloR, y: y - haloR, width: haloR * 2, height: haloR * 2)),
                                            with: .color(.white.opacity(0.28))
                                        )
                                        let coreR: CGFloat = 1.4
                                        ctx.fill(
                                            Path(ellipseIn: CGRect(x: x - coreR, y: y - coreR, width: coreR * 2, height: coreR * 2)),
                                            with: .color(.white.opacity(0.96))
                                        )
                                    }
                                }
                                .frame(width: fillWidth, height: trackHeight)
                                .clipShape(Capsule())
                            }
                        }
                    } else {
                        Capsule()
                            .fill(activeGradient)
                            .frame(width: fillWidth, height: trackHeight)
                    }

                    // Crisp white Apple knob
                    Circle()
                        .fill(Color.white)
                        .frame(width: thumbDiameter - 4, height: thumbDiameter - 4)
                        .shadow(color: .black.opacity(0.22), radius: 5, y: 2)
                        .offset(x: fillWidth - thumbDiameter + 2)
                }
                .contentShape(Rectangle())
                .gesture(
                    DragGesture(minimumDistance: 0)
                        .onChanged { value in
                            let ratio = min(max((value.location.x - thumbDiameter / 2) / max(1, width - thumbDiameter), 0), 1)
                            let idx = min(stepCount - 1, max(0, Int((ratio * CGFloat(stepCount - 1)).rounded())))
                            let next = ReasoningEffort.from(index: idx)
                            if next != effort {
                                #if canImport(UIKit)
                                UISelectionFeedbackGenerator().selectionChanged()
                                #endif
                                withAnimation(.snappy(duration: 0.18)) { effort = next }
                            }
                        }
                )
            }
            .frame(height: 36)
        }
        .padding(16)
        .dshGlassCard(cornerRadius: 22, theme: theme, intensity: intensity)
    }
}
