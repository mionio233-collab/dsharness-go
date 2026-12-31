import DSHarnessCore
import SwiftUI
#if canImport(UIKit)
import UIKit
#endif

// MARK: - Rich Message Row (Block Markdown, Code Cards, Tool Cards, Grouped Deliverables, Error Card, ReplyUsageBadge)

struct ChatMessageRow: View {
    let message: ChatMessage
    let isLatestAssistant: Bool
    let isLatestUser: Bool
    let isActivelyStreaming: Bool
    let shouldShowActionBar: Bool
    let isSpeaking: Bool
    let language: AppLanguagePreference
    let theme: AppVisualTheme
    let intensity: GlassIntensityPreference
    let accent: DshAccent
    let thinkingPlugin: GoThinkingStatus?
    var boundWorkspaceName: String? = nil
    let onOpenFile: (DeliveredFile) -> Void
    let onOpenLink: (URL) -> Void
    var onSaveImageToWorkspace: ((Data, String) -> String?)? = nil
    var onShowToast: ((String) -> Void)? = nil
    let onInstallPluginFile: (DeliveredFile) -> Void
    let onShare: () -> Void
    let onReplay: () -> Void
    let onFeedback: (Int) -> Void
    let onRegenerate: () -> Void
    let onToggleSpeak: () -> Void
    let onModifyResponse: (ResponseModifyStyle) -> Void
    let onFollowUpTap: (String) -> Void
    let onEdit: () -> Void

    @Environment(\.colorScheme) private var colorScheme
    @State private var expandReasoning = false
    @State private var copied = false
    @State private var userCopied = false
    @State private var showUsageDetail = false
    @State private var expandLongMessage = false
    @State private var shimmerPulse = false

    var body: some View {
        let dark = colorScheme == .dark
        let accentColor = Color(dsh: accent.seedColor(dark: dark))

        if message.role == .user {
            VStack(alignment: .trailing, spacing: 10) {
                if !message.attachments.isEmpty {
                    HStack(spacing: 8) {
                        ForEach(message.attachments) { att in
                            #if canImport(UIKit)
                            if att.isImage, !att.resolvedLocalPath.isEmpty {
                                DshCachedThumbnail(
                                    source: .path(att.resolvedLocalPath),
                                    maxPixelSize: 320
                                ) { uiImg in
                                    Button {
                                        onOpenFile(
                                            DeliveredFile(
                                                name: att.name,
                                                relativePath: att.name,
                                                sizeBytes: att.sizeBytes,
                                                kind: .image,
                                                localURLString: att.resolvedLocalURL.absoluteString
                                            )
                                        )
                                    } label: {
                                        Image(uiImage: uiImg)
                                            .resizable()
                                            .scaledToFill()
                                            .frame(width: 96, height: 96)
                                            .clipShape(RoundedRectangle(cornerRadius: 18, style: .continuous))
                                            .shadow(color: .black.opacity(dark ? 0.30 : 0.08), radius: 8, y: 2)
                                    }
                                    .buttonStyle(.plain)
                                } placeholder: {
                                    Label(att.name, systemImage: "doc.fill")
                                        .font(.caption.weight(.medium))
                                        .lineLimit(1)
                                        .padding(.horizontal, 12)
                                        .padding(.vertical, 8)
                                        .dshGlassCard(cornerRadius: 14, theme: theme)
                                }
                            } else {
                                Label(att.name, systemImage: "doc.fill")
                                    .font(.caption)
                                    .padding(.horizontal, 10)
                                    .padding(.vertical, 6)
                                    .background(Capsule().fill(dark ? Color.white.opacity(0.10) : Color(hex: 0xF1F3F5)))
                            }
                            #endif
                        }
                    }
                }
                if !message.attachedFormulas.isEmpty {
                    VStack(alignment: .trailing, spacing: 8) {
                        ForEach(message.attachedFormulas) { formula in
                            HStack {
                                Spacer(minLength: 36)
                                UserMessageFormulaCardView(
                                    formula: formula,
                                    dark: dark,
                                    onShowToast: onShowToast
                                )
                            }
                            .contextMenu {
                                Button {
                                    #if os(iOS)
                                    UIPasteboard.general.string = formula.latex
                                    #endif
                                    onShowToast?(L10n.t("已复制公式 LaTeX", lang: language))
                                } label: {
                                    Label(L10n.t("复制公式", lang: language), systemImage: "doc.on.doc")
                                }
                                if isLatestUser {
                                    Button(action: onEdit) {
                                        Label(L10n.t("编辑并重发", lang: language), systemImage: "pencil")
                                    }
                                }
                            }
                        }
                    }
                }
                if !message.content.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                    let userInk = dark ? Color.white : Color(hex: 0x1F2937)
                    let hasMarkdownTable = MarkdownTableFormatting.containsMarkdownTable(message.content)
                    HStack {
                        Spacer(minLength: hasMarkdownTable ? 20 : 48)
                        Group {
                            if hasMarkdownTable {
                                RichMarkdownView(
                                    markdown: message.content,
                                    theme: theme,
                                    accentColor: accentColor,
                                    isStreaming: false,
                                    streamKey: nil,
                                    boundWorkspaceName: boundWorkspaceName,
                                    onOpenLink: onOpenLink,
                                    onOpenFile: onOpenFile,
                                    onSaveImageToWorkspace: onSaveImageToWorkspace,
                                    onShowToast: onShowToast
                                )
                            } else if MathMarkdownParser.containsMath(message.content, detectBareLaTeX: true) {
                                MathRichTextView(
                                    text: message.content,
                                    font: .body,
                                    basePointSize: 17,
                                    lineSpacing: 4.5,
                                    inkColor: userInk,
                                    interpretMarkdown: false,
                                    allowUnclosedTrailing: false,
                                    detectBareLaTeX: true,
                                    allowSelection: true,
                                    compactDisplayMath: true,
                                    onOpenLink: onOpenLink,
                                    onShowToast: onShowToast
                                )
                            } else {
                                Text(message.content)
                                    .font(.body)
                                    .foregroundStyle(userInk)
                            }
                        }
                        .padding(.horizontal, hasMarkdownTable ? 12 : 17)
                        .padding(.vertical, hasMarkdownTable ? 10 : 11)
                        .background(
                            RoundedRectangle(cornerRadius: 22, style: .continuous)
                                .fill(dark ? Color.white.opacity(0.13) : Color(hex: 0xF1F3F5))
                        )
                        .contextMenu {
                                Button {
                                    #if os(iOS)
                                    let formulaText = message.attachedFormulas.map { "$$\n\($0.latex)\n$$" }.joined(separator: "\n\n")
                                    UIPasteboard.general.string = formulaText.isEmpty ? message.content : "\(formulaText)\n\n\(message.content)"
                                    #endif
                                    userCopied = true
                                    Task { try? await Task.sleep(for: .seconds(1.4)); userCopied = false }
                                } label: {
                                    Label(L10n.t("复制", lang: language), systemImage: "doc.on.doc")
                                }
                                if isLatestUser {
                                    Button(action: onEdit) {
                                        Label(L10n.t("编辑并重发", lang: language), systemImage: "pencil")
                                    }
                                }
                            }
                    }
                }
            }
        } else {
            VStack(alignment: .leading, spacing: 12) {
                // 1. Gemini Fig. 2 Clean Inline Reasoning Summary Header (quiet grey summary + inline chevron, no detached edge arrow!)
                if let reasoning = message.reasoning, !reasoning.isEmpty {
                    VStack(alignment: .leading, spacing: 8) {
                        Button {
                            withAnimation(.snappy(duration: 0.22)) { expandReasoning.toggle() }
                        } label: {
                            HStack(spacing: 6) {
                                Text(reasoningHeaderSummary(reasoning: reasoning))
                                    .font(.subheadline)
                                    .foregroundStyle(message.isInterrupted ? Color.orange : Color.secondary)
                                    .lineLimit(1)
                                Image(systemName: "chevron.right")
                                    .font(.system(size: 11, weight: .medium))
                                    .foregroundStyle(.secondary.opacity(0.8))
                                    .rotationEffect(.degrees(expandReasoning ? 90 : 0))
                            }
                            .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)

                        if expandReasoning {
                            RichMarkdownView(
                                markdown: reasoning,
                                theme: theme,
                                accentColor: accentColor,
                                isStreaming: isActivelyStreaming,
                                streamKey: isActivelyStreaming ? "reasoning-\(message.id)" : nil,
                                compactSecondary: true,
                                onOpenLink: onOpenLink,
                                onShowToast: onShowToast
                            )
                            .padding(12)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .background(
                                RoundedRectangle(cornerRadius: 14, style: .continuous)
                                    .fill(dark ? Color.white.opacity(0.06) : Color(hex: 0xF6F8FA))
                            )
                            .transition(.opacity.combined(with: .move(edge: .top)))
                        }
                    }
                } else if message.isInterrupted && message.errorBanner == nil {
                    HStack(spacing: 6) {
                        Image(systemName: "exclamationmark.triangle.fill").font(.caption).foregroundStyle(.orange)
                        let secStr = message.durationSeconds.map { String(format: L10n.t(" · 用时 %.1f 秒", lang: language), $0) } ?? ""
                        Text(String(format: L10n.t("已中断%@", lang: language), "\(secStr)")).font(.caption.weight(.medium)).foregroundStyle(.orange)
                    }
                }

                // 2. Real Tool Call Result Cards (collapsible summary + expandable full arguments/output/error trace)
                if !message.toolCalls.isEmpty {
                    ToolCallTraceSection(
                        toolCalls: message.toolCalls,
                        isActivelyStreaming: isActivelyStreaming,
                        language: language,
                        theme: theme,
                        intensity: intensity,
                        dark: dark,
                        onShowToast: onShowToast
                    )
                }

                // 3. Dedicated Error Glass Card (separates failures from assistant prose!)
                if let err = message.errorBanner, !err.isEmpty {
                    VStack(alignment: .leading, spacing: 8) {
                        HStack(spacing: 6) {
                            Image(systemName: "exclamationmark.triangle.fill").foregroundStyle(.orange)
                            Text(L10n.t("请求未能完成", lang: language)).font(.subheadline.weight(.bold))
                            Spacer()
                            if isLatestAssistant {
                                Button(L10n.t("重试", lang: language)) { onRegenerate() }
                                    .font(.caption.weight(.bold))
                                    .foregroundStyle(accentColor)
                            }
                        }
                        Text(err).font(.caption).foregroundStyle(.secondary)
                    }
                    .padding(12)
                    .dshGlassCard(cornerRadius: 16, theme: theme, intensity: intensity, tint: .orange)
                }

                // 4. Rich Block Markdown Body (hides giant delivered HTML/SVG code walls + 24KB fold protection + code block cards + tables!)
                let displayBody = LiveEmotionCue.stripCues(LocalDeliveryExtractor.displayMarkdown(from: message.content, deliveredFiles: message.deliveredFiles))
                if !displayBody.isEmpty {
                    let isHuge = displayBody.count > 24_000 && !expandLongMessage
                    let shownText = isHuge ? String(displayBody.prefix(24_000)) + "\n\n…" : displayBody
                    RichMarkdownView(
                        markdown: shownText,
                        theme: theme,
                        accentColor: accentColor,
                        isStreaming: isActivelyStreaming,
                        streamKey: message.id,
                        boundWorkspaceName: boundWorkspaceName,
                        onOpenLink: onOpenLink,
                        onOpenFile: onOpenFile,
                        onSaveImageToWorkspace: onSaveImageToWorkspace,
                        onShowToast: onShowToast
                    )
                    if isHuge {
                        Button(String(format: L10n.t("展开完整内容（共 %@ 字）", lang: language), "\(displayBody.count)")) {
                            expandLongMessage = true
                        }
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(accentColor)
                    }
                }

                // 5. Android-parity Swaying Whale-Tail Seeking Status (`深度求索中，用时 X 秒...` with scanning blue shimmer)
                if isActivelyStreaming {
                    DshSeekingStatusView(
                        startedAt: message.createdAt,
                        language: language,
                        accentColor: accentColor,
                        thinkingPlugin: thinkingPlugin
                    )
                    .padding(.top, 2)
                }

                // 5b. Inline Large Preview for Local Tool-Generated Image Deliverables (when not already shown inline by Markdown)
                let deliveredImages = message.deliveredFiles.filter { $0.kind == .image }
                if !deliveredImages.isEmpty && !message.content.contains("![") {
                    VStack(alignment: .leading, spacing: 10) {
                        ForEach(deliveredImages) { imgFile in
                            if let url = imgFile.resolvedLocalURL {
                                MarkdownGeneratedImageCard(
                                    alt: imgFile.name,
                                    urlString: url.absoluteString,
                                    accentColor: accentColor,
                                    boundWorkspaceName: boundWorkspaceName,
                                    onOpenFile: onOpenFile,
                                    onSaveToWorkspace: onSaveImageToWorkspace,
                                    onShowToast: onShowToast
                                )
                            }
                        }
                    }
                }

                // 5c. Compact collapsible place navigation bar in text chat (never spams giant Live-Voice map walls!)
                if let weather = message.weatherCard {
                    LiveWeatherCardView(snapshot: weather, dark: dark)
                }
                if !message.deliveredPlaces.isEmpty {
                    ChatCompactPlacesBar(
                        places: message.deliveredPlaces,
                        dark: dark,
                        onOpenWebsite: onOpenLink,
                        onCopyToast: onShowToast
                    )
                    .padding(.top, 2)
                }

                // 6. Single Outer Grouped Delivery File Card (with image thumbnail & `⋯` action menu)
                if !message.deliveredFiles.isEmpty {
                    VStack(alignment: .leading, spacing: 8) {
                        HStack(spacing: 6) {
                            Image(systemName: "shippingbox.fill").font(.caption).foregroundStyle(accentColor)
                            Text(String(format: L10n.t("交付了 %@ 个文件", lang: language), "\(message.deliveredFiles.count)"))
                                .font(.caption.weight(.semibold))
                                .foregroundStyle(.secondary)
                        }
                        .padding(.horizontal, 4)

                        ForEach(message.deliveredFiles) { file in
                            HStack(spacing: 10) {
                                Button { onOpenFile(file) } label: {
                                    HStack(spacing: 10) {
                                        deliveryThumbnail(file: file, accentColor: accentColor)
                                        VStack(alignment: .leading, spacing: 2) {
                                            Text(file.name).font(.subheadline.weight(.semibold)).foregroundStyle(.primary).lineLimit(1)
                                            Text("\(file.kind.badgeLabel) · \(file.formattedSize)").font(.caption2).foregroundStyle(.secondary)
                                        }
                                        Spacer()
                                    }
                                    .contentShape(Rectangle())
                                }
                                .buttonStyle(.plain)

                                Menu {
                                    Button(L10n.t("应用内预览", lang: language), systemImage: "eye") { onOpenFile(file) }
                                    if file.name.lowercased().hasSuffix(".dshgo.json") {
                                        Button(L10n.t("安装为 DSH 插件", lang: language), systemImage: "puzzlepiece.extension") { onInstallPluginFile(file) }
                                    }
                                    if let u = file.resolvedLocalURL {
                                        ShareLink(item: u) { Label(L10n.t("分享 / 导出", lang: language), systemImage: "square.and.arrow.up") }
                                    }
                                } label: {
                                    Image(systemName: "ellipsis")
                                        .font(.caption)
                                        .foregroundStyle(.secondary)
                                        .frame(width: 28, height: 28)
                                }
                            }
                            .padding(10)
                            .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(Color.primary.opacity(0.04)))
                        }
                    }
                    .padding(12)
                    .dshGlassCard(cornerRadius: 18, theme: theme, intensity: intensity)
                }

                // 7. Gemini Fig. 2 Uncluttered 6-Icon Monochrome Action Row + Subtle Disclaimer Footer
                // Never shown mid-turn while the agent is still running or on intermediate multi-step assistant blocks.
                if shouldShowActionBar {
                    let actionColor = dark ? Color.white.opacity(0.76) : Color(hex: 0x1F2937).opacity(0.84)
                    HStack(spacing: 22) {
                        Button {
                            #if os(iOS)
                            UIPasteboard.general.string = message.content
                            #endif
                            copied = true
                            Task { try? await Task.sleep(for: .seconds(1.5)); copied = false }
                        } label: {
                            Image(systemName: copied ? "checkmark" : "doc.on.doc")
                                .font(.system(size: 16, weight: .regular))
                                .foregroundStyle(copied ? .green : actionColor)
                        }
                        .buttonStyle(.plain)

                        Button(action: onShare) {
                            Image(systemName: "square.and.arrow.up")
                                .font(.system(size: 16, weight: .regular))
                                .foregroundStyle(actionColor)
                        }
                        .buttonStyle(.plain)

                        Button(action: onToggleSpeak) {
                            Image(systemName: isSpeaking ? "stop.circle.fill" : "speaker.wave.2")
                                .font(.system(size: 16, weight: .regular))
                                .foregroundStyle(isSpeaking ? accentColor : actionColor)
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel(L10n.t(isSpeaking ? "停止朗读" : "朗读回复", lang: language))

                        Button { onFeedback(1) } label: {
                            Image(systemName: message.feedback == 1 ? "hand.thumbsup.fill" : "hand.thumbsup")
                                .font(.system(size: 16, weight: .regular))
                                .foregroundStyle(message.feedback == 1 ? accentColor : actionColor)
                        }
                        .buttonStyle(.plain)

                        Button { onFeedback(-1) } label: {
                            Image(systemName: message.feedback == -1 ? "hand.thumbsdown.fill" : "hand.thumbsdown")
                                .font(.system(size: 16, weight: .regular))
                                .foregroundStyle(message.feedback == -1 ? .orange : actionColor)
                        }
                        .buttonStyle(.plain)

                        Menu {
                            if isLatestAssistant {
                                Button(L10n.t("重新生成", lang: language), systemImage: "arrow.clockwise") {
                                    onRegenerate()
                                }
                                Menu(L10n.t("精调回复", lang: language), systemImage: "wand.and.stars") {
                                    ForEach(ResponseModifyStyle.allCases) { style in
                                        Button {
                                            onModifyResponse(style)
                                        } label: {
                                            Label(L10n.t(style.titleKey, lang: language), systemImage: style.iconName)
                                        }
                                    }
                                }
                            }
                            Button(L10n.t("回放思考过程", lang: language), systemImage: "play.circle") {
                                onReplay()
                            }
                            if let tokens = message.tokenCount, tokens > 0 {
                                Divider()
                                let timeStr = message.createdAt.formatted(date: .omitted, time: .shortened)
                                let speedStr: String = {
                                    if let sec = message.durationSeconds, sec > 0 {
                                        let out = Double(message.completionTokens ?? tokens)
                                        return String(format: " · %.1f tok/s", out / sec)
                                    }
                                    return ""
                                }()
                                Text("\(timeStr) · \(formatCompactTokens(tokens))\(speedStr)")
                            }
                        } label: {
                            Image(systemName: "ellipsis")
                                .font(.system(size: 16, weight: .medium))
                                .foregroundStyle(actionColor)
                                .frame(width: 24, height: 24)
                        }

                        Spacer()
                    }
                    .padding(.top, 6)

                    if isLatestAssistant {
                        Text(L10n.t("DSHarness Go 可能会出错，请注意核实重要信息。", lang: language))
                            .font(.caption)
                            .foregroundStyle(.secondary.opacity(0.75))
                            .padding(.top, 4)
                    }
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
    }

    private func reasoningHeaderSummary(reasoning: String) -> String {
        if message.isInterrupted {
            let secStr = message.durationSeconds.map { String(format: L10n.t(" · %.1f 秒", lang: language), $0) } ?? ""
            return String(format: L10n.t("已中断深度思考%@", lang: language), "\(secStr)")
        }
        if isActivelyStreaming {
            let previewLine = reasoning.split(whereSeparator: \.isNewline).last.map(String.init) ?? L10n.t("深度思考中…", lang: language)
            return previewLine.trimmingCharacters(in: .whitespacesAndNewlines)
        }
        if let sec = message.durationSeconds {
            return String(format: L10n.t("已完成深度思考 · %.1f 秒", lang: language), sec)
        }
        return L10n.t("已完成深度思考", lang: language)
    }

    @ViewBuilder
    private func deliveryThumbnail(file: DeliveredFile, accentColor: Color) -> some View {
        #if canImport(UIKit)
        if file.kind == .image, let u = file.resolvedLocalURL {
            let tint = tintColor(for: file, fallback: accentColor)
            DshCachedThumbnail(
                source: .path(u.path),
                maxPixelSize: 140
            ) { ui in
                Image(uiImage: ui)
                    .resizable()
                    .scaledToFill()
                    .frame(width: 40, height: 40)
                    .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
            } placeholder: {
                Image(systemName: iconName(for: file))
                    .font(.title3)
                    .foregroundStyle(tint)
                    .frame(width: 40, height: 40)
                    .background(RoundedRectangle(cornerRadius: 10, style: .continuous).fill(tint.opacity(0.13)))
            }
        } else {
            let tint = tintColor(for: file, fallback: accentColor)
            Image(systemName: iconName(for: file))
                .font(.title3)
                .foregroundStyle(tint)
                .frame(width: 40, height: 40)
                .background(RoundedRectangle(cornerRadius: 10, style: .continuous).fill(tint.opacity(0.13)))
        }
        #endif
    }

    private func iconName(for file: DeliveredFile) -> String {
        let lower = file.name.lowercased()
        if file.kind == .office {
            if lower.hasSuffix(".ppt") || lower.hasSuffix(".pptx") || lower.hasSuffix(".key") { return "rectangle.on.rectangle.angled" }
            if lower.hasSuffix(".xls") || lower.hasSuffix(".xlsx") || lower.hasSuffix(".numbers") { return "tablecells.fill" }
            return "doc.richtext.fill"
        }
        return iconName(for: file.kind)
    }

    private func tintColor(for file: DeliveredFile, fallback: Color) -> Color {
        let lower = file.name.lowercased()
        if file.kind == .office {
            if lower.hasSuffix(".ppt") || lower.hasSuffix(".pptx") || lower.hasSuffix(".key") { return .orange }
            if lower.hasSuffix(".xls") || lower.hasSuffix(".xlsx") || lower.hasSuffix(".numbers") { return .green }
            return Color(hex: 0x2563EB)
        }
        if file.kind == .csv { return .green }
        if file.kind == .pdf { return .red }
        return fallback
    }

    private func iconName(for kind: DeliveredFileKind) -> String {
        switch kind {
        case .html: return "globe"
        case .svg: return "scribble.variable"
        case .pdf: return "doc.richtext.fill"
        case .archive: return "doc.zipper"
        case .office: return "doc.text.fill"
        case .image: return "photo"
        case .video: return "play.rectangle.fill"
        case .audio: return "waveform"
        case .code: return "chevron.left.forwardslash.chevron.right"
        case .markdown: return "doc.richtext"
        case .csv: return "tablecells"
        case .text, .binary: return "doc.text"
        }
    }
}

/// Collapsible, 100%-traceable tool call list for assistant messages.
/// - Auto-collapses long research runs (>3 tools) behind a concise status bar so answers stay front-and-center.
/// - Any failed tool call is highlighted with a red badge; tapping any row expands full arguments, full output/error trace, and a one-tap copy button.
private struct ToolCallTraceSection: View {
    let toolCalls: [ToolCallRecord]
    let isActivelyStreaming: Bool
    let language: AppLanguagePreference
    let theme: AppVisualTheme
    let intensity: GlassIntensityPreference
    let dark: Bool
    var onShowToast: ((String) -> Void)? = nil

    @State private var isListExpanded = false
    @State private var expandedToolIds: Set<String> = []

    var body: some View {
        let failCount = toolCalls.filter { !$0.succeeded }.count
        let shouldCollapseList = toolCalls.count > 3 && !isListExpanded
        let visibleCalls: [ToolCallRecord] = {
            if !shouldCollapseList { return toolCalls }
            if isActivelyStreaming { return Array(toolCalls.suffix(2)) }
            return toolCalls.filter { !$0.succeeded }.prefix(2).map { $0 }
        }()

        VStack(alignment: .leading, spacing: 6) {
            if toolCalls.count > 3 {
                Button {
                    withAnimation(.snappy(duration: 0.22)) {
                        isListExpanded.toggle()
                    }
                } label: {
                    HStack(spacing: 7) {
                        Image(systemName: failCount > 0 ? "exclamationmark.triangle.fill" : "checkmark.circle.fill")
                            .font(.caption)
                            .foregroundStyle(failCount > 0 ? Color.orange : Color.green)
                        Text(summaryLabel(total: toolCalls.count, failed: failCount))
                            .font(.caption.weight(.medium))
                            .foregroundStyle(.secondary)
                            .lineLimit(1)
                        Spacer(minLength: 6)
                        Image(systemName: "chevron.right")
                            .font(.system(size: 10.5, weight: .semibold))
                            .foregroundStyle(.secondary)
                            .rotationEffect(.degrees(isListExpanded ? 90 : 0))
                    }
                    .padding(.horizontal, 11)
                    .padding(.vertical, 8)
                    .dshGlassCard(cornerRadius: 12, theme: theme, intensity: intensity)
                }
                .buttonStyle(.plain)
            }

            ForEach(visibleCalls) { tool in
                let isExpanded = expandedToolIds.contains(tool.id)
                VStack(alignment: .leading, spacing: 8) {
                    Button {
                        withAnimation(.snappy(duration: 0.20)) {
                            if isExpanded {
                                expandedToolIds.remove(tool.id)
                            } else {
                                expandedToolIds.insert(tool.id)
                            }
                        }
                    } label: {
                        HStack(spacing: 8) {
                            Image(systemName: tool.succeeded ? "checkmark.circle.fill" : "xmark.circle.fill")
                                .font(.caption)
                                .foregroundStyle(tool.succeeded ? .green : .red)
                            VStack(alignment: .leading, spacing: 2) {
                                HStack(spacing: 6) {
                                    Text(tool.name)
                                        .font(.caption.monospaced().weight(.semibold))
                                        .foregroundStyle(.primary)
                                    if let argPreview = compactArgPreview(tool.arguments) {
                                        Text(argPreview)
                                            .font(.caption2)
                                            .foregroundStyle(.secondary)
                                            .lineLimit(1)
                                            .truncationMode(.middle)
                                    }
                                }
                                if !isExpanded {
                                    Text(tool.output)
                                        .font(.caption2)
                                        .foregroundStyle(tool.succeeded ? Color.secondary : Color.red.opacity(0.9))
                                        .lineLimit(2)
                                        .multilineTextAlignment(.leading)
                                }
                            }
                            Spacer(minLength: 4)
                            HStack(spacing: 4) {
                                Text("\(tool.durationMs)ms")
                                    .font(.system(size: 10, design: .monospaced))
                                    .foregroundStyle(.tertiary)
                                Image(systemName: "chevron.right")
                                    .font(.system(size: 9.5, weight: .semibold))
                                    .foregroundStyle(.tertiary)
                                    .rotationEffect(.degrees(isExpanded ? 90 : 0))
                            }
                        }
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)

                    if isExpanded {
                        VStack(alignment: .leading, spacing: 6) {
                            if !tool.arguments.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                                Text(L10n.t("参数", lang: language))
                                    .font(.caption2.weight(.semibold))
                                    .foregroundStyle(.secondary)
                                Text(tool.arguments)
                                    .font(.system(size: 11, design: .monospaced))
                                    .foregroundStyle(.primary.opacity(0.86))
                                    .textSelection(.enabled)
                                    .frame(maxWidth: .infinity, alignment: .leading)
                                    .padding(8)
                                    .background(RoundedRectangle(cornerRadius: 8, style: .continuous).fill(dark ? Color.white.opacity(0.06) : Color.black.opacity(0.035)))
                            }
                            Text(tool.succeeded ? L10n.t("返回详情", lang: language) : L10n.t("报错详情", lang: language))
                                .font(.caption2.weight(.semibold))
                                .foregroundStyle(tool.succeeded ? Color.secondary : Color.red)
                            Text(tool.output)
                                .font(.system(size: 11, design: .monospaced))
                                .foregroundStyle(tool.succeeded ? Color.primary.opacity(0.86) : Color.red.opacity(0.92))
                                .textSelection(.enabled)
                                .frame(maxWidth: .infinity, alignment: .leading)
                                .padding(8)
                                .background(
                                    RoundedRectangle(cornerRadius: 8, style: .continuous)
                                        .fill(tool.succeeded
                                              ? (dark ? Color.white.opacity(0.06) : Color.black.opacity(0.035))
                                              : Color.red.opacity(dark ? 0.14 : 0.07))
                                )
                            HStack {
                                Spacer()
                                Button {
                                    #if canImport(UIKit)
                                    let trace = """
                                    [Tool Trace] \(tool.name) | \(tool.succeeded ? "OK" : "FAILED") | \(tool.durationMs)ms
                                    Arguments: \(tool.arguments)
                                    Output: \(tool.output)
                                    """
                                    UIPasteboard.general.string = trace
                                    #endif
                                    onShowToast?(L10n.t("已复制诊断信息", lang: language))
                                } label: {
                                    Label(L10n.t("复制诊断", lang: language), systemImage: "doc.on.doc")
                                        .font(.caption2.weight(.semibold))
                                        .foregroundStyle(.secondary)
                                }
                                .buttonStyle(.plain)
                            }
                        }
                        .transition(.opacity)
                    }
                }
                .padding(.horizontal, 10)
                .padding(.vertical, 8)
                .dshGlassCard(cornerRadius: 12, theme: theme, intensity: intensity, tint: tool.succeeded ? nil : .red)
            }
        }
    }

    private func summaryLabel(total: Int, failed: Int) -> String {
        if failed > 0 {
            let format = isListExpanded
                ? L10n.t("已调用 %@ 个工具（%@ 项异常，点此收起）", lang: language)
                : L10n.t("已调用 %@ 个工具（%@ 项异常，点此展开排查）", lang: language)
            return String(format: format, String(total), String(failed))
        }
        let format = isListExpanded
            ? L10n.t("已调用 %@ 个工具（全部成功，点此收起）", lang: language)
            : L10n.t("已调用 %@ 个工具（全部成功，点此展开详情）", lang: language)
        return String(format: format, String(total))
    }

    private func compactArgPreview(_ argsJSON: String) -> String? {
        guard let data = argsJSON.data(using: .utf8),
              let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else { return nil }
        for key in ["query", "q", "url", "path", "filename", "command"] {
            if let s = obj[key] as? String, !s.isEmpty {
                return s
            }
        }
        return nil
    }
}

