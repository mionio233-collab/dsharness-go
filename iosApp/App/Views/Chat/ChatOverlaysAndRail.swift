import DSHarnessCore
import SwiftUI
#if canImport(UIKit)
import UIKit
#endif


/// True 17-band real-time vocal spectrum voiceprint (`vDSP` FFT):
/// Quiet room rests as crisp uniform micro-dots (`2.4pt`), while speech excites each frequency bar
/// in place with zero scrolling (deep vowels lift center bands, consonants/sibilants spark outer bands).
struct DshInlineDictationWaveform: View {
    let recorder: NativeVoiceRecorder
    private var levels: [CGFloat] { recorder.dictationWaveformLevels }
    let isDark: Bool

    private static let barCount = 17

    var body: some View {
        HStack(alignment: .center, spacing: 5.5) {
            ForEach(0..<Self.barCount, id: \.self) { idx in
                let bandLevel: CGFloat = idx < levels.count ? min(1.0, max(0.0, levels[idx])) : 0
                let barHeight: CGFloat = 2.4 + bandLevel * 20.0
                Capsule()
                    .fill(isDark ? Color.white.opacity(0.80) : Color(hex: 0x1F2937).opacity(0.80))
                    .frame(width: 2.2, height: barHeight)
                    .animation(.easeOut(duration: 0.075), value: barHeight)
            }
        }
    }
}

/// Gemini-style icy-sky-blue circular transcription spinner (`00:04.3–00:04.7` & `00:08.0–00:08.3`).
struct DshDictationSpinner: View {
    let dark: Bool
    let accent: Color
    @State private var spinning = false

    var body: some View {
        ZStack {
            Circle()
                .fill(dark ? accent.opacity(0.30) : Color(hex: 0xB8E1FF))
                .frame(width: 38, height: 38)
            Circle()
                .trim(from: 0.08, to: 0.80)
                .stroke(
                    dark ? Color.white.opacity(0.92) : Color(hex: 0x0F172A).opacity(0.88),
                    style: StrokeStyle(lineWidth: 1.8, lineCap: .round)
                )
                .frame(width: 17, height: 17)
                .rotationEffect(.degrees(spinning ? 360 : 0))
                .animation(.linear(duration: 0.82).repeatForever(autoreverses: false), value: spinning)
        }
        .onAppear { spinning = true }
    }
}

// MARK: - Fig. 7: Floating Translucent Model Quick-Switcher Menu

struct FloatingModelPopover: View {
    let accentColor: Color
    let onSelectModel: (String, String) -> Void
    let onDismissPopover: () -> Void
    let onOpenFullThinkingSheet: () -> Void
    let onOpenConfigureApi: () -> Void

    @Environment(AppStore.self) private var store
    @Environment(\.colorScheme) private var colorScheme

    var body: some View {
        let dark = colorScheme == .dark

        VStack(alignment: .leading, spacing: 2) {
            if store.isDesktopMode {
                desktopModelsSection(dark: dark)
            } else {
                phoneModelsSection(dark: dark)
            }
        }
        .padding(.vertical, 8)
        .frame(width: 284)
        .background(
            RoundedRectangle(cornerRadius: 24, style: .continuous)
                .fill(.regularMaterial)
                .opacity(dark ? 0.62 : 0.72)
        )
        .dshGlassCard(cornerRadius: 24, spec: DswGlassTokens.floating, theme: store.visualTheme, intensity: .frosted)
        .task {
            if store.isDesktopMode && (store.effectiveRemoteModels?.groups.isEmpty ?? true) {
                await store.refreshDesktopCatalogs()
                await store.refreshDesktopProviders()
            }
        }
    }

    @ViewBuilder
    private func desktopModelsSection(dark: Bool) -> some View {
        let catalog = store.effectiveRemoteModels
        let current = catalog?.current
        let flatModels: [(providerId: String, providerName: String, model: RemoteModelView)] = (catalog?.groups ?? [])
            .flatMap { g in g.models.map { (g.id, g.name, $0) } }

        HStack(spacing: 6) {
            Image(systemName: "desktopcomputer")
                .font(.caption.weight(.semibold))
                .foregroundStyle(Color(hex: 0x10B981))
            Text("\(store.t("电脑端模型")) · \(store.desktopDisplayName)")
                .font(.caption.weight(.semibold))
                .foregroundStyle(.secondary)
                .lineLimit(1)
            Spacer()
            Button {
                Task {
                    await store.refreshDesktopCatalogs()
                    await store.refreshDesktopProviders()
                }
            } label: {
                Image(systemName: "arrow.clockwise")
                    .font(.caption2.weight(.semibold))
                    .foregroundStyle(.secondary)
            }
            .buttonStyle(.plain)
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 6)

        if flatModels.isEmpty {
            HStack(spacing: 8) {
                ProgressView().controlSize(.mini)
                Text(store.t("正在同步电脑端模型目录…"))
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }
            .padding(.horizontal, 14)
            .padding(.vertical, 10)
        } else {
            ScrollView {
                VStack(alignment: .leading, spacing: 2) {
                    ForEach(Array(flatModels.enumerated()), id: \.offset) { _, item in
                        let isSelected = current?.provider == item.providerId && current?.model == item.model.id
                        let brand = ModelVendorBrand.detect(modelId: item.model.id, providerName: item.providerName)
                        Button {
                            let selection = RemoteModelSelection.resolved(
                                provider: item.providerId,
                                model: item.model,
                                preferredEffort: current?.reasoningEffort
                            )
                            store.selectRemoteModel(selection)
                            onSelectModel(item.model.id, item.providerId)
                        } label: {
                            HStack(spacing: 12) {
                                Image(systemName: "checkmark")
                                    .font(.system(size: 13, weight: .semibold))
                                    .foregroundStyle(Color(hex: 0x10B981))
                                    .opacity(isSelected ? 1 : 0)
                                    .frame(width: 16)
                                VStack(alignment: .leading, spacing: 2) {
                                    HStack(spacing: 6) {
                                        VendorIconView(brand: brand, size: 15)
                                        Text(ModelNameFormatter.displayTitle(for: item.model.id))
                                            .font(.subheadline.weight(.medium))
                                            .foregroundStyle(.primary)
                                            .lineLimit(1)
                                    }
                                    Text("\(item.providerName) · \(item.model.id)")
                                        .font(.caption2)
                                        .foregroundStyle(.secondary)
                                        .lineLimit(1)
                                }
                                Spacer(minLength: 4)
                            }
                            .padding(.horizontal, 14)
                            .padding(.vertical, 9)
                            .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                    }
                }
            }
            .frame(maxHeight: 320)
        }

        Divider()
            .overlay(Color.primary.opacity(dark ? 0.12 : 0.08))
            .padding(.horizontal, 14)
            .padding(.vertical, 4)

        Button {
            store.switchWorkspaceEnvironment(.phone)
            onDismissPopover()
        } label: {
            HStack(spacing: 12) {
                Image(systemName: "iphone")
                    .font(.subheadline)
                    .foregroundStyle(accentColor)
                    .frame(width: 16)
                Text(store.t("切回手机端（本地会话）"))
                    .font(.subheadline.weight(.medium))
                    .foregroundStyle(.primary)
                Spacer()
            }
            .padding(.horizontal, 14)
            .padding(.vertical, 10)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }

    @ViewBuilder
    private func phoneModelsSection(dark: Bool) -> some View {
        let allSelectable = store.selectablePhoneModels
        let activeSelection = store.activeSelectablePhoneModel

        if allSelectable.isEmpty {
            VStack(alignment: .leading, spacing: 6) {
                HStack(spacing: 8) {
                    Image(systemName: "key.slash")
                        .font(.system(size: 14, weight: .semibold))
                        .foregroundStyle(.orange)
                    Text(store.t("尚未配置可用模型"))
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(.primary)
                }
                Text(store.t("请先配置 API Key 并拉取模型列表"))
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .fixedSize(horizontal: false, vertical: true)
            }
            .padding(.horizontal, 14)
            .padding(.vertical, 10)

            Divider()
                .overlay(Color.primary.opacity(dark ? 0.12 : 0.08))
                .padding(.horizontal, 14)
                .padding(.vertical, 4)

            Button(action: onOpenConfigureApi) {
                HStack(spacing: 10) {
                    Image(systemName: "key.fill")
                        .font(.system(size: 13, weight: .semibold))
                        .foregroundStyle(accentColor)
                        .frame(width: 16)
                    Text(store.t("配置 API Key 与模型服务商"))
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(accentColor)
                        .lineLimit(1)
                        .minimumScaleFactor(0.85)
                    Spacer(minLength: 4)
                    Image(systemName: "chevron.right")
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(.secondary)
                }
                .padding(.horizontal, 14)
                .padding(.vertical, 10)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityIdentifier("btn_popover_configure_api")
        } else {
            let activeProvId = activeSelection?.provider.id
            let ordered = allSelectable.filter { $0.provider.id == activeProvId }
                + allSelectable.filter { $0.provider.id != activeProvId }
            let displayed = Array(ordered.prefix(4))

            ForEach(displayed.indices, id: \.self) { idx in
                let pair = displayed[idx]
                let provider = pair.provider
                let modelId = pair.modelId
                let isSelected = activeSelection?.provider.id == provider.id && activeSelection?.modelId == modelId
                let brand = ModelVendorBrand.detect(modelId: modelId, providerName: provider.name)
                let title = ModelNameFormatter.displayTitle(for: modelId)
                let subtitle: String = {
                    if let badge = ModelNameFormatter.dateBadge(for: modelId) { return "\(modelId) · \(badge)" }
                    return store.configuredPhoneProviders.count > 1 ? "\(provider.name) · \(modelId)" : modelId
                }()
                Button {
                    onSelectModel(modelId, provider.id)
                } label: {
                    HStack(spacing: 12) {
                        Image(systemName: "checkmark")
                            .font(.system(size: 13, weight: .semibold))
                            .foregroundStyle(.primary)
                            .opacity(isSelected ? 1 : 0)
                            .frame(width: 16)

                        VStack(alignment: .leading, spacing: 2) {
                            HStack(spacing: 6) {
                                VendorIconView(brand: brand, size: 15)
                                Text(title)
                                    .font(.subheadline.weight(.medium))
                                    .foregroundStyle(.primary)
                                    .lineLimit(1)
                            }
                            Text(subtitle)
                                .font(.caption2)
                                .foregroundStyle(.secondary)
                                .lineLimit(1)
                        }
                        Spacer(minLength: 4)
                    }
                    .padding(.horizontal, 14)
                    .padding(.vertical, 10)
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
            }

            Divider()
                .overlay(Color.primary.opacity(dark ? 0.12 : 0.08))
                .padding(.horizontal, 14)
                .padding(.vertical, 4)

            Button(action: onOpenFullThinkingSheet) {
                HStack(spacing: 12) {
                    Spacer().frame(width: 16)
                    VStack(alignment: .leading, spacing: 2) {
                        Text(store.t("思考等级"))
                            .font(.subheadline.weight(.medium))
                            .foregroundStyle(.primary)
                        Text("\(store.t(store.reasoningEffort.labelZh)) · \(store.t("更多厂商与星光滑块"))")
                            .font(.caption2)
                            .foregroundStyle(.secondary)
                            .lineLimit(1)
                    }
                    Spacer()
                    Image(systemName: "chevron.right")
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(.secondary)
                }
                .padding(.horizontal, 14)
                .padding(.vertical, 10)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityIdentifier("btn_popover_thinking_level")
        }

        if store.hasActiveDesktopConnection {
            Divider()
                .overlay(Color.primary.opacity(dark ? 0.12 : 0.08))
                .padding(.horizontal, 14)
                .padding(.vertical, 4)

            Button {
                store.switchWorkspaceEnvironment(.desktop)
                onDismissPopover()
            } label: {
                HStack(spacing: 12) {
                    Image(systemName: "desktopcomputer")
                        .font(.subheadline)
                        .foregroundStyle(Color(hex: 0x10B981))
                        .frame(width: 16)
                    Text("\(store.t("切换到电脑端")) · \(store.desktopDisplayName)")
                        .font(.subheadline.weight(.medium))
                        .foregroundStyle(.primary)
                        .lineLimit(1)
                    Spacer()
                }
                .padding(.horizontal, 14)
                .padding(.vertical, 10)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
        }
    }
}

// MARK: - Fig. 2 & Fig. 5: Context-Aware `+` Floating Glass Bottom Sheet

struct DshPlusActionSheet: View {
    let onCaptureCamera: () -> Void
    let onPickPhotos: () -> Void
    let onOpenWorkspace: () -> Void
    let onOpenTaskFolderPicker: () -> Void
    let onPickFile: () -> Void
    let onInsertPrompt: (String) -> Void
    let onOpenDesktopConnect: () -> Void
    let onOpenAutomation: () -> Void
    let onOpenModelPicker: () -> Void
    let onOpenTheme: () -> Void
    let onOpenWorkbench: () -> Void

    @Environment(AppStore.self) private var store
    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        let dark = colorScheme == .dark
        let isChatMode = store.taskMode == .chat
        let accent = Color(dsh: store.resolvedAccent(dark: dark).seedColor(dark: dark))

        ZStack {
            DshAuroraBackdrop(
                theme: store.visualTheme,
                accent: store.resolvedAccent(dark: dark),
                mood: isChatMode ? .chat : .task
            )

            ScrollView {
                VStack(alignment: .leading, spacing: 18) {
                    // Fig. 2 & Fig. 5: Horizontal large rounded glass media squares (照片 / 相机 / 文件 / 工作区)
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 10) {
                            plusSquareTile(icon: "photo.badge.plus", label: store.t("照片"), action: onPickPhotos)
                            plusSquareTile(icon: "camera", label: store.t("相机"), action: onCaptureCamera)
                            plusSquareTile(icon: "paperclip", label: store.t("文件"), action: onPickFile)
                            plusSquareTile(icon: "folder", label: store.t("工作区"), action: onOpenWorkspace)
                        }
                        .padding(.horizontal, 18)
                    }

                    // Context-Adaptive Clean Borderless List (Fig. 2 Chat Tools vs Fig. 5 Task Execution)
                    VStack(alignment: .leading, spacing: 2) {
                        if isChatMode {
                            plusCleanRow(
                                icon: "photo.artframe",
                                title: store.t("生成图片"),
                                subtitle: store.t("做图与修图")
                            ) {
                                store.setTaskMode(.smart)
                                onInsertPrompt("\(store.t("帮我生成一张图片"))：")
                            }
                            plusCleanRow(
                                icon: "film",
                                title: store.t("生成视频"),
                                subtitle: store.t("让奇思妙想成为现实")
                            ) {
                                store.setTaskMode(.smart)
                                onInsertPrompt("\(store.t("帮我生成一段视频"))：")
                            }
                            plusCleanRow(
                                icon: "music.note",
                                title: store.t("创作音乐"),
                                subtitle: store.t("制作音轨")
                            ) {
                                store.setTaskMode(.smart)
                                onInsertPrompt("\(store.t("帮我创作一段音乐"))：")
                            }
                            plusCleanRow(
                                icon: "rectangle.stack.badge.plus",
                                title: "Canvas",
                                subtitle: store.t("编写代码、撰写内容或制作网页")
                            ) {
                                store.setTaskMode(.workspace)
                                onInsertPrompt("\(store.t("用 Canvas 帮我制作"))：")
                            }
                            plusCleanRow(
                                icon: "atom",
                                title: "Deep Research",
                                subtitle: store.t("获取详细报告")
                            ) {
                                store.setReasoningEffort(.high)
                                store.setTaskMode(.smart)
                                onInsertPrompt("\(store.t("深度研究并撰写报告"))：")
                            }
                            plusCleanRow(
                                icon: "paintpalette",
                                title: store.t("主题与液态玻璃"),
                                subtitle: "\(store.visualTheme.displayName) · \(store.t(store.glassIntensity.labelZh))",
                                action: onOpenTheme
                            )
                            plusCleanRow(
                                icon: "slider.horizontal.3",
                                title: store.t("打开工作台"),
                                subtitle: store.t("终端、实时时间线、内置浏览器与插件"),
                                action: onOpenWorkbench
                            )
                        } else {
                            // Task Mode Sheet: 绑定任务文件夹 + 电脑(仅登录后展示) + 自动执行(Labs Switch) + 手机能力 + 工作台
                            if !store.isDesktopMode {
                                plusCleanRow(
                                    icon: store.activeBoundWorkspace?.isExternal == true ? "externaldrive.fill" : "folder.badge.gearshape",
                                    title: store.t("绑定任务文件夹"),
                                    subtitle: store.activeBoundWorkspace.map { "\($0.name) · \(store.t(store.permissionMode.labelZh))" }
                                        ?? store.t("选择手机真实目录或沙箱文件夹并设置修改权限"),
                                    action: onOpenTaskFolderPicker
                                )
                            }

                            if store.hasUsableAccountSession {
                                plusCleanRow(
                                    icon: "laptopcomputer",
                                    title: store.t("电脑"),
                                    subtitle: store.hasActiveDesktopConnection
                                        ? "\(store.t("电脑端已连接")) · \(store.desktopDisplayName)"
                                        : store.t("在电脑端开始任务"),
                                    action: onOpenDesktopConnect
                                )
                            }

                            HStack(spacing: 14) {
                                Image(systemName: "person.badge.shield.checkmark")
                                    .font(.system(size: 19, weight: .regular))
                                    .foregroundStyle(.primary.opacity(0.84))
                                    .frame(width: 28)

                                VStack(alignment: .leading, spacing: 3) {
                                    HStack(spacing: 6) {
                                        Text(store.t("工作区自动执行"))
                                            .font(.body.weight(.medium))
                                            .foregroundStyle(.primary)
                                        Text("Labs")
                                            .font(.caption2.weight(.semibold))
                                            .foregroundStyle(.secondary)
                                            .padding(.horizontal, 7)
                                            .padding(.vertical, 2)
                                            .background(Capsule().fill(Color.primary.opacity(dark ? 0.14 : 0.08)))
                                    }
                                    Text(store.t("工作区内文件与网络自动执行"))
                                        .font(.caption)
                                        .foregroundStyle(.secondary)
                                        .lineLimit(2)
                                }

                                Spacer()

                                Toggle("", isOn: Binding(
                                    get: { store.permissionMode == .auto || store.permissionMode == .fullAccess },
                                    set: { enabled in
                                        store.setPermissionMode(enabled ? .auto : .ask)
                                    }
                                ))
                                .labelsHidden()
                                .tint(accent)
                            }
                            .padding(.horizontal, 20)
                            .padding(.vertical, 12)

                            plusCleanRow(
                                icon: "clock",
                                title: store.t("自动化任务"),
                                subtitle: store.t("管理定时任务与手机系统能力"),
                                action: onOpenAutomation
                            )
                            plusCleanRow(
                                icon: "cpu",
                                title: store.t("思考等级"),
                                subtitle: store.activeSelectablePhoneModel.map {
                                    "\(ModelNameFormatter.displayTitle(for: $0.modelId)) · \(store.t(store.reasoningEffort.labelZh))"
                                } ?? store.t("尚未配置模型"),
                                action: onOpenModelPicker
                            )
                            plusCleanRow(
                                icon: "slider.horizontal.3",
                                title: store.t("打开工作台"),
                                subtitle: store.t("终端、实时时间线、内置浏览器与插件"),
                                action: onOpenWorkbench
                            )
                        }
                    }
                }
                .padding(.top, 22)
                .padding(.bottom, 24)
            }
        }
        .presentationDetents([.fraction(isChatMode ? 0.68 : 0.54), .large])
        .presentationCornerRadius(32)
        .presentationDragIndicator(.visible)
    }

    private func plusSquareTile(icon: String, label: String, action: @escaping () -> Void) -> some View {
        let dark = colorScheme == .dark
        return Button(action: action) {
            VStack(spacing: 10) {
                Image(systemName: icon)
                    .font(.system(size: 22, weight: .regular))
                    .foregroundStyle(.primary.opacity(0.92))
                Text(label)
                    .font(.subheadline.weight(.medium))
                    .foregroundStyle(.primary)
            }
            .frame(width: 108, height: 106)
            .background(
                RoundedRectangle(cornerRadius: 24, style: .continuous)
                    .fill(dark ? Color.white.opacity(0.11) : Color.black.opacity(0.055))
            )
            .overlay(
                RoundedRectangle(cornerRadius: 24, style: .continuous)
                    .strokeBorder(Color.white.opacity(dark ? 0.08 : 0.45), lineWidth: 0.5)
            )
        }
        .buttonStyle(.plain)
    }

    private func plusCleanRow(icon: String, title: String, subtitle: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack(spacing: 14) {
                Image(systemName: icon)
                    .font(.system(size: 19, weight: .regular))
                    .foregroundStyle(.primary.opacity(0.84))
                    .frame(width: 28)
                VStack(alignment: .leading, spacing: 2) {
                    Text(title)
                        .font(.body.weight(.medium))
                        .foregroundStyle(.primary)
                    Text(subtitle)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                }
                Spacer()
            }
            .padding(.horizontal, 20)
            .padding(.vertical, 12)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }
}

// MARK: - Right-Edge Interactive Conversation Turn Rail (Long-Press / Tap Turn List + Live Drag Scrub)

struct DshConversationTurnRail: View {
    @Environment(AppStore.self) private var store
    let turns: [ChatMessage]
    let accentColor: Color
    let theme: AppVisualTheme
    let dark: Bool
    let onJumpToMessage: (String) -> Void

    @State private var showTurnList = false
    @State private var isDraggingRail = false
    @State private var activeIndex: Int = 0
    @State private var didScrubDuringPress = false

    private var visibleTickCount: Int {
        min(turns.count, 18)
    }

    private var railHeight: CGFloat {
        min(220, max(56, CGFloat(visibleTickCount) * 10 + 18))
    }

    private func turnIndex(forLocalY y: CGFloat) -> Int {
        guard !turns.isEmpty else { return 0 }
        let inset: CGFloat = 10
        let usable = max(1, railHeight - inset * 2)
        let fraction = min(0.9999, max(0, (y - inset) / usable))
        return min(turns.count - 1, max(0, Int(floor(fraction * Double(turns.count)))))
    }

    private func isTickHighlighted(_ tickIdx: Int) -> Bool {
        guard !turns.isEmpty else { return false }
        let clampedActive = min(turns.count - 1, max(0, activeIndex))
        if visibleTickCount == turns.count {
            return tickIdx == clampedActive
        }
        let ratio = Double(clampedActive) / Double(max(1, turns.count - 1))
        let mapped = Int((ratio * Double(visibleTickCount - 1)).rounded())
        return tickIdx == mapped
    }

    private func snippet(for msg: ChatMessage) -> String {
        let cleaned = msg.content
            .replacingOccurrences(of: "\n", with: " ")
            .trimmingCharacters(in: .whitespacesAndNewlines)
        if cleaned.isEmpty {
            return msg.attachments.isEmpty ? store.t("（空消息）") : store.t("📎 附件消息")
        }
        return cleaned
    }

    var body: some View {
        ZStack(alignment: .trailing) {
            // Subtle tap-outside backdrop preserving bright Liquid Glass refraction behind the panel
            if showTurnList {
                Color.black.opacity(dark ? 0.16 : 0.04)
                    .ignoresSafeArea()
                    .contentShape(Rectangle())
                    .onTapGesture {
                        withAnimation(.snappy(duration: 0.22)) {
                            showTurnList = false
                            isDraggingRail = false
                        }
                    }
                    .transition(.opacity)
            }

            // Pure Liquid Glass Floating Conversation List (dialogue prompts only, zero extra chrome)
            if showTurnList {
                turnListPopover
                    .padding(.trailing, 34)
                    .transition(.asymmetric(
                        insertion: .opacity.combined(with: .scale(scale: 0.92, anchor: .trailing)),
                        removal: .opacity.combined(with: .scale(scale: 0.94, anchor: .trailing))
                    ))
            }

            // Generous 32pt-wide Right-Edge Gesture Strip
            VStack(alignment: .trailing, spacing: 0) {
                ForEach(0..<visibleTickCount, id: \.self) { tickIdx in
                    let active = (showTurnList || isDraggingRail) && isTickHighlighted(tickIdx)
                    Capsule()
                        .fill(
                            active
                                ? accentColor
                                : (dark ? Color.white.opacity(0.32) : Color(hex: 0x64748B).opacity(0.42))
                        )
                        .frame(width: active ? 18 : 10, height: active ? 3.2 : 2.4)
                        .frame(maxWidth: .infinity, alignment: .trailing)
                        .padding(.trailing, 6)
                        .frame(maxHeight: .infinity)
                        .animation(.snappy(duration: 0.16), value: active)
                }
            }
            .padding(.vertical, 9)
            .frame(width: 32, height: railHeight)
            .contentShape(Rectangle())
            .highPriorityGesture(
                LongPressGesture(minimumDuration: 0.22)
                    .onEnded { _ in
                        #if canImport(UIKit)
                        UIImpactFeedbackGenerator(style: .medium).impactOccurred()
                        #endif
                        activeIndex = max(0, turns.count - 1)
                        withAnimation(.spring(response: 0.28, dampingFraction: 0.84)) {
                            showTurnList = true
                        }
                    }
            )
            .simultaneousGesture(
                TapGesture()
                    .onEnded {
                        guard !showTurnList else { return }
                        #if canImport(UIKit)
                        UIImpactFeedbackGenerator(style: .light).impactOccurred()
                        #endif
                        activeIndex = max(0, turns.count - 1)
                        withAnimation(.spring(response: 0.28, dampingFraction: 0.84)) {
                            showTurnList = true
                        }
                    }
            )
            .simultaneousGesture(
                DragGesture(minimumDistance: 10, coordinateSpace: .local)
                    .onChanged { value in
                        let idx = turnIndex(forLocalY: value.location.y)
                        if !isDraggingRail {
                            isDraggingRail = true
                            didScrubDuringPress = true
                            #if canImport(UIKit)
                            UIImpactFeedbackGenerator(style: .light).impactOccurred()
                            #endif
                            if !showTurnList {
                                withAnimation(.spring(response: 0.25, dampingFraction: 0.86)) {
                                    showTurnList = true
                                }
                            }
                        }
                        if idx != activeIndex {
                            activeIndex = idx
                            #if canImport(UIKit)
                            UISelectionFeedbackGenerator().selectionChanged()
                            #endif
                            if turns.indices.contains(idx) {
                                onJumpToMessage(turns[idx].id)
                            }
                        }
                    }
                    .onEnded { _ in
                        isDraggingRail = false
                        if didScrubDuringPress {
                            didScrubDuringPress = false
                            withAnimation(.snappy(duration: 0.20)) {
                                showTurnList = false
                            }
                        }
                    }
            )
        }
        .frame(maxWidth: showTurnList ? .infinity : 36, maxHeight: showTurnList ? .infinity : railHeight, alignment: .trailing)
    }

    private var turnListPopover: some View {
        let clampedActive = min(max(0, activeIndex), max(0, turns.count - 1))
        return ScrollViewReader { listProxy in
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 2) {
                    ForEach(Array(turns.enumerated()), id: \.element.id) { idx, msg in
                        let selected = idx == clampedActive
                        Button {
                            #if canImport(UIKit)
                            UIImpactFeedbackGenerator(style: .light).impactOccurred()
                            #endif
                            activeIndex = idx
                            onJumpToMessage(msg.id)
                            withAnimation(.snappy(duration: 0.20)) {
                                showTurnList = false
                            }
                        } label: {
                            Text(snippet(for: msg))
                                .font(.subheadline.weight(selected ? .semibold : .regular))
                                .foregroundStyle(.primary)
                                .lineLimit(2)
                                .multilineTextAlignment(.leading)
                                .frame(maxWidth: .infinity, alignment: .leading)
                                .padding(.horizontal, 12)
                                .padding(.vertical, 9)
                                .background(
                                    RoundedRectangle(cornerRadius: 13, style: .continuous)
                                        .fill(selected ? (dark ? Color.white.opacity(0.15) : Color.black.opacity(0.065)) : Color.clear)
                                )
                                .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                        .id(idx)
                    }
                }
                .padding(8)
            }
            .scrollIndicators(.hidden)
            .frame(maxHeight: min(350, CGFloat(turns.count) * 48 + 16))
            .onAppear {
                listProxy.scrollTo(clampedActive, anchor: .center)
            }
            .onChange(of: clampedActive) { _, next in
                withAnimation(.snappy(duration: 0.18)) {
                    listProxy.scrollTo(next, anchor: .center)
                }
            }
        }
        .frame(width: 264)
        .background(
            RoundedRectangle(cornerRadius: 24, style: .continuous)
                .fill(.regularMaterial)
                .opacity(dark ? 0.62 : 0.72)
        )
        .dshGlassCard(cornerRadius: 24, spec: DswGlassTokens.floating, theme: theme, intensity: .frosted)
    }
}

// MARK: - Expandable Execution Timeline Bar

struct ExpandableTimelineBar: View {
    @Environment(AppStore.self) private var store
    let snapshot: ExecutionTimelineSnapshot
    @Binding var isExpanded: Bool
    let theme: AppVisualTheme
    let accent: Color

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            Button {
                withAnimation(.snappy) { isExpanded.toggle() }
            } label: {
                HStack(spacing: 8) {
                    ProgressView().controlSize(.mini).tint(accent)
                    Text(snapshot.statusLabel).font(.caption.weight(.semibold)).foregroundStyle(.primary)
                    if snapshot.stepCount > 0 {
                        Text(String(format: store.t("· %@ 步"), "\(snapshot.stepCount)")).font(.caption2).foregroundStyle(.secondary)
                    }
                    Spacer()
                    Image(systemName: isExpanded ? "chevron.down" : "chevron.up")
                        .font(.caption2)
                        .foregroundStyle(.secondary)
                }
            }
            .buttonStyle(.plain)

            if isExpanded && !snapshot.activeSteps.isEmpty {
                Divider()
                ForEach(snapshot.activeSteps.prefix(6)) { step in
                    HStack(spacing: 6) {
                        Circle().fill(step.succeeded ? Color.green : Color.red).frame(width: 6, height: 6)
                        Text(step.name).font(.caption2.monospaced().weight(.semibold))
                        Text(step.output).font(.caption2).foregroundStyle(.secondary).lineLimit(1)
                        Spacer()
                        Text("\(step.durationMs)ms").font(.system(size: 10, design: .monospaced)).foregroundStyle(.tertiary)
                    }
                }
            }
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 9)
        .dshGlassCard(cornerRadius: 16, theme: theme)
    }
}


struct DshChatTopEdgeBlurModifier<Header: View>: ViewModifier {
    let isScrollView: Bool
    let showFallbackBlur: Bool
    let isDark: Bool
    @ViewBuilder let header: () -> Header

    @ViewBuilder
    private var opticalProgressiveTopBlur: some View {
        // True optical Gaussian top-header blur (matching Gemini Fig. 1) WITHOUT iOS 27's buggy
        // `.safeAreaBar` / `UIScrollEdgeEffect` `_executeUpdateProperties` infinite-layout cycle:
        // - Keeps dark scrolled text silhouettes softly blurred behind status bar & header controls
        // - Zero heavy white fog veil (whisper-light 22% top mist fading to 0% before the workspace pill)
        // - Feathers cleanly to 0% by y=126pt so text directly behind the floating workspace pill stays razor-sharp!
        let baseTint: Color = isDark ? Color(hex: 0x070C17) : Color.white
        ZStack {
            Rectangle()
                .fill(.thinMaterial)
                .mask(
                    LinearGradient(
                        stops: [
                            .init(color: .black, location: 0.00),
                            .init(color: .black, location: 0.56),
                            .init(color: .black.opacity(0.46), location: 0.78),
                            .init(color: .clear, location: 0.94),
                        ],
                        startPoint: .top,
                        endPoint: .bottom
                    )
                )
            Rectangle()
                .fill(.ultraThinMaterial)
                .mask(
                    LinearGradient(
                        stops: [
                            .init(color: .black.opacity(0.95), location: 0.00),
                            .init(color: .black.opacity(0.72), location: 0.68),
                            .init(color: .black.opacity(0.28), location: 0.88),
                            .init(color: .clear, location: 1.00),
                        ],
                        startPoint: .top,
                        endPoint: .bottom
                    )
                )
            LinearGradient(
                stops: [
                    .init(color: baseTint.opacity(isDark ? 0.28 : 0.22), location: 0.00),
                    .init(color: baseTint.opacity(isDark ? 0.12 : 0.08), location: 0.55),
                    .init(color: .clear, location: 0.78),
                ],
                startPoint: .top,
                endPoint: .bottom
            )
        }
        .frame(height: 126)
        .ignoresSafeArea(edges: .top)
        .allowsHitTesting(false)
    }

    func body(content: Content) -> some View {
        if #available(iOS 26.0, *) {
            content
                .scrollEdgeEffectHidden(true, for: .top)
                .overlay(alignment: .top) {
                    if isScrollView && showFallbackBlur {
                        opticalProgressiveTopBlur
                    }
                }
                .safeAreaInset(edge: .top, alignment: .center, spacing: 0) {
                    header()
                }
        } else {
            content
                .overlay(alignment: .top) {
                    if isScrollView && showFallbackBlur {
                        opticalProgressiveTopBlur
                    }
                }
                .safeAreaInset(edge: .top, alignment: .center, spacing: 0) {
                    header()
                }
        }
    }
}


// MARK: - Android-Parity Swaying Whale-Tail Seeking Status (`SeekingStatus.kt`)

/// Exact vector geometry of Android `ic_seeking_tail.xml` (24×24 viewport).
struct DshSeekingTailShape: Shape {
    func path(in rect: CGRect) -> Path {
        let sx = rect.width / 24.0
        let sy = rect.height / 24.0
        func pt(_ x: CGFloat, _ y: CGFloat) -> CGPoint {
            CGPoint(x: rect.minX + x * sx, y: rect.minY + y * sy)
        }
        var p = Path()
        p.move(to: pt(7, 21))
        p.addCurve(to: pt(8.7, 11.4), control1: pt(7.4, 17.5), control2: pt(8.4, 14.6))
        p.addCurve(to: pt(4.3, 3.4), control1: pt(6.1, 9.6), control2: pt(4.8, 7.0))
        p.addCurve(to: pt(12.2, 7.4), control1: pt(7.4, 3.5), control2: pt(10.1, 5.1))
        p.addCurve(to: pt(21, 9.8), control1: pt(15.3, 7.1), control2: pt(18.5, 8.0))
        p.addCurve(to: pt(12.6, 12.4), control1: pt(18.7, 12.3), control2: pt(15.8, 13.3))
        p.addCurve(to: pt(11.1, 21.6), control1: pt(11.6, 15.1), control2: pt(11.0, 18.2))
        return p
    }
}

/// Android-parity model thinking indicator (`SeekingStatus.kt` + `ThinkingStatusSprite.kt`):
/// - Default: gently swaying whale tail (`-8° ... +8°` around `(0.42, 0.90)` over `0.9s`)
/// - Plugin active (e.g. `蓝色大肥鱼干饭中 v6`): 24fps transparent sprite atlas at `thinking.effectiveSizeDp`
/// - Live 1-second ticking elapsed timer (or `fixedDuration` in Plugin Hub preview)
/// - Borderless left-to-right scanning cobalt shimmer band (`2.2s` linear cycle)
struct DshSeekingStatusView: View {
    let startedAt: Date
    let language: AppLanguagePreference
    let accentColor: Color
    let thinkingPlugin: GoThinkingStatus?
    var fixedDuration: String? = nil
    var spriteAssetKey: String? = nil
    var spriteSizeOverride: CGFloat? = nil
    var captionText: String? = nil

    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.dshPauseSpriteAnimations) private var pauseFromScroll
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var swayForward = false
    @State private var anchorDate = Date()
    @State private var isVisible = false

    var body: some View {
        let dark = colorScheme == .dark
        let baseBlue = dark ? Color(hex: 0x38BDF8) : Color(hex: 0x1DA1F2)
        let deepBlue = dark ? Color(hex: 0x4C7FD1) : Color(hex: 0x0E3074)
        let effectiveStart = min(startedAt, anchorDate)
        // Static preview cards (`fixedDuration != nil`) and paused/offscreen states NEVER run a 30Hz LinearGradient shimmer!
        let shouldAnimateShimmer = (fixedDuration == nil) && isVisible && !pauseFromScroll && !reduceMotion

        HStack(alignment: .center, spacing: thinkingPlugin == nil ? 8 : 10) {
            if let plugin = thinkingPlugin {
                ThinkingStatusSpriteView(
                    thinking: plugin,
                    assetKey: spriteAssetKey,
                    sizeOverride: spriteSizeOverride
                )
            } else {
                DshSeekingTailShape()
                    .stroke(baseBlue, style: StrokeStyle(lineWidth: 1.25, lineCap: .round, lineJoin: .round))
                    .frame(width: 15, height: 15)
                    .rotationEffect(.degrees(swayForward ? 8 : -8), anchor: UnitPoint(x: 0.42, y: 0.90))
                    .animation(.easeInOut(duration: 0.9).repeatForever(autoreverses: true), value: swayForward)
            }

            if shouldAnimateShimmer {
                TimelineView(.animation(minimumInterval: 1.0 / 24.0)) { context in
                    let now = context.date
                    let elapsedSec = max(0, Int(now.timeIntervalSince(effectiveStart)))
                    let label = seekingLabel(elapsedSeconds: elapsedSec)
                    let cycle = now.timeIntervalSinceReferenceDate.truncatingRemainder(dividingBy: 2.2) / 2.2
                    let bandHalf: CGFloat = 0.18
                    let center = -bandHalf + CGFloat(cycle) * (1.0 + 2.0 * bandHalf)

                    VStack(alignment: .leading, spacing: 3) {
                        Text(label)
                            .font(.system(size: thinkingPlugin == nil ? 13.5 : 13.0, weight: .regular).monospacedDigit())
                            .lineSpacing(3)
                            .lineLimit(1)
                            .foregroundStyle(
                                LinearGradient(
                                    stops: [
                                        .init(color: baseBlue, location: max(0, center - bandHalf)),
                                        .init(color: deepBlue, location: min(max(0, center), 1)),
                                        .init(color: baseBlue, location: min(1, center + bandHalf)),
                                    ],
                                    startPoint: .leading,
                                    endPoint: .trailing
                                )
                            )
                            .fixedSize(horizontal: false, vertical: true)

                        if let captionText, !captionText.isEmpty {
                            Text(captionText)
                                .font(.caption2)
                                .foregroundStyle(.secondary)
                        }
                    }
                }
            } else {
                let elapsedSec = max(0, Int(Date().timeIntervalSince(effectiveStart)))
                VStack(alignment: .leading, spacing: 3) {
                    Text(seekingLabel(elapsedSeconds: elapsedSec))
                        .font(.system(size: thinkingPlugin == nil ? 13.5 : 13.0, weight: .medium).monospacedDigit())
                        .lineSpacing(3)
                        .lineLimit(1)
                        .foregroundStyle(baseBlue)
                        .fixedSize(horizontal: false, vertical: true)

                    if let captionText, !captionText.isEmpty {
                        Text(captionText)
                            .font(.caption2)
                            .foregroundStyle(.secondary)
                    }
                }
            }
        }
        .onAppear { isVisible = true }
        .onDisappear { isVisible = false }
        .padding(.horizontal, 4)
        .padding(.vertical, 6)
        .frame(maxWidth: .infinity, alignment: .leading)
        .onAppear {
            anchorDate = min(startedAt, Date())
            swayForward = true
        }
        .accessibilityIdentifier("seeking_status_row")
    }

    private func seekingLabel(elapsedSeconds: Int) -> String {
        let resolved = L10n.resolve(language)
        let duration: String = fixedDuration ?? {
            if elapsedSeconds < 60 {
                switch resolved {
                case .zhHans, .zhHant: return "\(elapsedSeconds) 秒"
                case .ja: return "\(elapsedSeconds)秒"
                case .ko: return "\(elapsedSeconds)초"
                case .es, .fr: return "\(elapsedSeconds) s"
                default: return "\(elapsedSeconds)s"
                }
            } else {
                let m = elapsedSeconds / 60
                let s = elapsedSeconds % 60
                switch resolved {
                case .zhHans, .zhHant: return "\(m) 分 \(s) 秒"
                case .ja: return "\(m)分\(s)秒"
                case .ko: return "\(m)분 \(s)초"
                default: return "\(m)m \(s)s"
                }
            }
        }()

        if let plugin = thinkingPlugin, !plugin.labelTemplate.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            return plugin.label(duration: duration)
        }

        switch resolved {
        case .zhHans: return "深度求索中，用时 \(duration)..."
        case .zhHant: return "深度求索中，耗時 \(duration)..."
        case .ja: return "深く探索中・経過 \(duration)..."
        case .ko: return "심층 탐색 중, \(duration) 경과..."
        case .es: return "Razonamiento profundo, \(duration)..."
        case .fr: return "Recherche approfondie, \(duration)..."
        default: return "Deep seeking, elapsed \(duration)..."
        }
    }
}
