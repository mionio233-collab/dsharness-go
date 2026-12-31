import Photos
import CoreImage.CIFilterBuiltins
import DSHarnessCore
import SwiftUI
#if canImport(UIKit)
import UIKit
#endif

enum ShareCardStyle: String, CaseIterable, Identifiable {
    case glass = "液态玻璃"
    case light = "浅色"
    case dark = "深色"
    case paper = "纸张"
    case card = "卡片"

    var id: String { rawValue }
}

/// Share Card snapshot builder aligned 1:1 with Android `ShareCardAndReplay.kt`:
/// - Multi-turn selector (1 to 4 latest rounds) + Process/Tool stats
/// - Full Markdown block rendering (tables, LaTeX formulas, code blocks, task lists, headings, images)
///   with off-main pre-warming so `ImageRenderer` exports crisp 3x PNGs without placeholder fallbacks
/// - Authentic `BrandLogo` + cached `CIQRCodeGenerator` QR code in footer
/// - Dual action buttons: Save to Photos + ShareLink
struct ShareCardSheet: View {
    let conversation: ChatConversation
    @Environment(AppStore.self) private var store
    @Environment(\.dismiss) private var dismiss
    @Environment(\.colorScheme) private var colorScheme
    @State private var style: ShareCardStyle = .glass
    @State private var maxRounds: Int = 2
    @State private var includeQuestion = true
    @State private var includeMeta = true
    @State private var renderedImage: UIImage?
    @State private var qrImage: UIImage?
    @State private var savedToPhotos = false
    @State private var isRendering = false
    @State private var activeRenderID = UUID()

    private static let cardWidth: CGFloat = 356
    private static let qrURL = "https://github.com/mionio233-collab/dsharness-go"

    private var displayMessages: [ChatMessage] {
        Self.filteredMessages(for: conversation, maxRounds: maxRounds, includeQuestion: includeQuestion)
    }

    private var snapshotSignature: String {
        let contentSig = displayMessages.map {
            "\($0.id):\($0.content.count):\($0.attachedFormulas.count):\($0.deliveredFiles.count)"
        }.joined(separator: ",")
        return "\(conversation.id)|\(conversation.title)|\(Int(conversation.updatedAt.timeIntervalSince1970))|\(style.rawValue)|\(maxRounds)|\(includeQuestion)|\(includeMeta)|\(store.accentId)|\(store.visualTheme.rawValue)|\(store.languagePreference.rawValue)|\(contentSig)"
    }

    var body: some View {
        let accent = Color(dsh: store.resolvedAccent(dark: colorScheme == .dark).seedColor(dark: colorScheme == .dark))
        let cardAccent = Color(dsh: store.resolvedAccent(dark: style == .dark).seedColor(dark: style == .dark))
        NavigationStack {
            ZStack {
                DshAuroraBackdrop(theme: store.visualTheme, accent: store.resolvedAccent(dark: colorScheme == .dark))

                ScrollView {
                    VStack(spacing: 16) {
                        // Style pill picker
                        ScrollView(.horizontal, showsIndicators: false) {
                            HStack(spacing: 8) {
                                ForEach(ShareCardStyle.allCases) { item in
                                    let selected = style == item
                                    Button {
                                        withAnimation(.snappy) { style = item }
                                        savedToPhotos = false
                                    } label: {
                                        Text(store.t(item.rawValue))
                                            .font(.subheadline.weight(selected ? .semibold : .regular))
                                            .padding(.horizontal, 14)
                                            .padding(.vertical, 8)
                                            .dshGlassCapsule(theme: store.visualTheme, tint: selected ? accent : nil)
                                    }
                                    .buttonStyle(.plain)
                                }
                            }
                            .padding(.horizontal, 2)
                        }

                        // Toggle & rounds chips
                        HStack(spacing: 8) {
                            Toggle(store.t("含提问"), isOn: $includeQuestion)
                                .toggleStyle(.button)
                                .buttonStyle(.bordered)
                                .controlSize(.small)
                                .onChange(of: includeQuestion) { _, _ in savedToPhotos = false }
                            Toggle(store.t("含统计"), isOn: $includeMeta)
                                .toggleStyle(.button)
                                .buttonStyle(.bordered)
                                .controlSize(.small)
                                .onChange(of: includeMeta) { _, _ in savedToPhotos = false }
                            Picker(store.t("轮数"), selection: $maxRounds) {
                                Text(store.t("1 轮")).tag(1)
                                Text(store.t("2 轮")).tag(2)
                                Text(store.t("4 轮")).tag(4)
                            }
                            .pickerStyle(.menu)
                            .onChange(of: maxRounds) { _, _ in savedToPhotos = false }
                            Spacer()
                        }

                        // Live rendered card preview (identical layout & 3x cache scale to exported PNG)
                        ShareCardCanvasView(
                            conversation: conversation,
                            messages: displayMessages,
                            style: style,
                            includeMeta: includeMeta,
                            accent: cardAccent,
                            qrImage: qrImage,
                            store: store
                        )
                        .environment(\.displayScale, 3.0)
                        .clipShape(RoundedRectangle(cornerRadius: 24, style: .continuous))
                        .shadow(color: .black.opacity(0.16), radius: 22, y: 10)

                        // Dual Save to Photos + Share actions
                        HStack(spacing: 12) {
                            Button {
                                #if canImport(UIKit)
                                if let img = renderedImage {
                                    savePhoto(img, report: { store.showToast($0) }) {
                                        savedToPhotos = true
                                        store.showToast(store.t("分享快照卡已保存到系统相册"))
                                    }
                                }
                                #endif
                            } label: {
                                Label(savedToPhotos ? store.t("已存相册") : store.t("保存相册"), systemImage: savedToPhotos ? "checkmark" : "square.and.arrow.down")
                                    .font(.subheadline.weight(.semibold))
                                    .frame(maxWidth: .infinity)
                                    .padding(.vertical, 13)
                                    .dshGlassCapsule(theme: store.visualTheme)
                            }
                            .buttonStyle(.plain)
                            .disabled(renderedImage == nil || isRendering)

                            if let renderedImage, !isRendering {
                                let transferable = Image(uiImage: renderedImage)
                                ShareLink(
                                    item: transferable,
                                    preview: SharePreview(store.displayTitle(for: conversation), image: transferable)
                                ) {
                                    Label(store.t("分享图片"), systemImage: "square.and.arrow.up")
                                        .font(.subheadline.weight(.semibold))
                                        .foregroundStyle(.white)
                                        .frame(maxWidth: .infinity)
                                        .padding(.vertical, 13)
                                        .background(Capsule().fill(accent))
                                }
                            } else {
                                Label(store.t("分享图片"), systemImage: "square.and.arrow.up")
                                    .font(.subheadline.weight(.semibold))
                                    .foregroundStyle(.white.opacity(0.65))
                                    .frame(maxWidth: .infinity)
                                    .padding(.vertical, 13)
                                    .background(Capsule().fill(accent.opacity(0.55)))
                            }
                        }
                    }
                    .padding(18)
                }
            }
            .navigationTitle(store.t("分享快照卡"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button(store.t("完成")) { dismiss() }
                }
            }
            .task(id: snapshotSignature) {
                await prepareAndRenderSnapshot()
            }
        }
    }

    static func filteredMessages(for conversation: ChatConversation, maxRounds: Int, includeQuestion: Bool) -> [ChatMessage] {
        let msgs = conversation.messages.filter { $0.role != .system }
        let slice = Array(msgs.suffix(maxRounds * 2))
        return includeQuestion ? slice : slice.filter { $0.role == .assistant }
    }

    private func prepareAndRenderSnapshot() async {
        let renderID = UUID()
        activeRenderID = renderID
        isRendering = true
        defer {
            if activeRenderID == renderID {
                isRendering = false
            }
        }
        let currentStyle = style
        let messages = displayMessages
        let cardAccent = Color(dsh: store.resolvedAccent(dark: currentStyle == .dark).seedColor(dark: currentStyle == .dark))

        if qrImage == nil {
            let url = Self.qrURL
            qrImage = await Task.detached(priority: .utility) {
                Self.generateQRCode(from: url)
            }.value
        }
        guard !Task.isCancelled, activeRenderID == renderID else { return }

        await Self.prewarmAssets(messages: messages, style: currentStyle)
        guard !Task.isCancelled, activeRenderID == renderID else { return }

        renderedImage = Self.renderExportImageSync(
            conversation: conversation,
            messages: messages,
            style: currentStyle,
            includeMeta: includeMeta,
            accent: cardAccent,
            qrImage: qrImage,
            store: store
        )
    }

    /// Pre-warms every LaTeX formula and Markdown image referenced by `messages` off the main thread
    /// before calling `ImageRenderer` so exported PNGs render 100% crisp tables, formulas, and images.
    static func prewarmAssets(messages: [ChatMessage], style: ShareCardStyle) async {
        let isDarkText = style != .dark
        #if canImport(UIKit)
        let userUIColor = isDarkText ? UIColor(red: 0x1E / 255.0, green: 0x29 / 255.0, blue: 0x3B / 255.0, alpha: 1) : UIColor.white
        let assistantUIColor = isDarkText ? UIColor(red: 0x11 / 255.0, green: 0x18 / 255.0, blue: 0x27 / 255.0, alpha: 1) : UIColor.white.withAlphaComponent(0.94)
        var imageURLs: [String] = []
        let payloads: [(text: String, isUser: Bool, formulas: [String])] = messages.map { msg in
            let cleaned = msg.role == .assistant
                ? Self.exportBodyMarkdown(for: msg)
                : msg.content
            if msg.role == .assistant || MarkdownTableFormatting.containsMarkdownTable(cleaned) {
                for block in MarkdownBlockParser.parse(cleaned, isStreaming: false) {
                    if case let .image(_, url) = block {
                        imageURLs.append(url)
                    }
                }
            }
            return (cleaned, msg.role == .user, msg.attachedFormulas.map(\.latex))
        }

        await Task.detached(priority: .userInitiated) {
            for item in payloads {
                for latex in item.formulas {
                    _ = NativeMathTypesetter.shared.render(
                        latex: latex,
                        fontSize: 15.5,
                        isDisplay: true,
                        inkColor: userUIColor,
                        scale: 3.0
                    )
                }
                if !item.text.isEmpty {
                    NativeMathTypesetter.shared.prewarm(
                        markdown: item.text,
                        inkColor: item.isUser ? userUIColor : assistantUIColor,
                        baseFontSize: item.isUser ? 14.5 : 14.5,
                        scale: 3.0,
                        detectBareLaTeX: item.isUser
                    )
                }
            }
        }.value

        for url in imageURLs {
            if MediaAssetCache.shared.cachedRemoteImage(for: url) == nil {
                _ = try? await MediaAssetCache.shared.loadRemoteImage(for: url)
            }
        }
        #endif
    }

    static func exportBodyMarkdown(for msg: ChatMessage) -> String {
        let stripped = LiveEmotionCue.stripCues(
            LocalDeliveryExtractor.displayMarkdown(from: msg.content, deliveredFiles: msg.deliveredFiles)
        )
        if stripped.count > 6_000 {
            return String(stripped.prefix(6_000)) + "\n\n…"
        }
        return stripped
    }

    @MainActor
    static func renderExportImageSync(
        conversation: ChatConversation,
        messages: [ChatMessage],
        style: ShareCardStyle,
        includeMeta: Bool,
        accent: Color,
        qrImage: UIImage?,
        store: AppStore
    ) -> UIImage? {
        let view = ShareCardCanvasView(
            conversation: conversation,
            messages: messages,
            style: style,
            includeMeta: includeMeta,
            accent: accent,
            qrImage: qrImage ?? generateQRCode(from: qrURL),
            store: store
        )
        .environment(store)
        .environment(\.colorScheme, style == .dark ? .dark : .light)
        .environment(\.displayScale, 3.0)

        let renderer = ImageRenderer(content: view)
        renderer.scale = 3.0
        renderer.isOpaque = true
        return renderer.uiImage
    }

    private static let qrContext = CIContext()

    nonisolated static func generateQRCode(from string: String) -> UIImage? {
        let filter = CIFilter.qrCodeGenerator()
        filter.message = Data(string.utf8)
        filter.correctionLevel = "M"
        guard let output = filter.outputImage,
              let cgImage = qrContext.createCGImage(output, from: output.extent) else { return nil }
        return UIImage(cgImage: cgImage)
    }
}

private struct ShareCardCanvasView: View {
    let conversation: ChatConversation
    let messages: [ChatMessage]
    let style: ShareCardStyle
    let includeMeta: Bool
    let accent: Color
    let qrImage: UIImage?
    let store: AppStore

    private static let cardWidth: CGFloat = 356

    var body: some View {
        let isDarkText = style != .dark
        let isDarkCard = style == .dark
        let outerPad: CGFloat = (style == .glass || style == .card) ? 14 : 0
        let contentWidth: CGFloat = Self.cardWidth - outerPad * 2 - 40
        let innerCardBg: Color = switch style {
        case .glass: Color.white.opacity(0.84)
        case .dark: Color(hex: 0x161B26)
        case .light: Color.white
        case .paper: Color(hex: 0xFAF6EE)
        case .card: Color.white.opacity(0.94)
        }

        ZStack {
            outerCanvasBackground

            VStack(alignment: .leading, spacing: 14) {
                Text(store.displayTitle(for: conversation))
                    .font(.title3.weight(.bold))
                    .foregroundStyle(isDarkText ? Color(hex: 0x111827) : .white)

                if includeMeta, let lastAst = conversation.messages.last(where: { $0.role == .assistant }) {
                    HStack(spacing: 8) {
                        if let model = lastAst.modelLabel {
                            Text(model)
                                .font(.caption2.weight(.semibold))
                                .padding(.horizontal, 8)
                                .padding(.vertical, 3)
                                .background(Capsule().fill(accent.opacity(0.14)))
                                .foregroundStyle(accent)
                        }
                        if let sec = lastAst.durationSeconds {
                            Text(String(format: store.t("用时 %.1fs"), sec))
                                .font(.caption2)
                                .foregroundStyle(isDarkText ? Color(hex: 0x4B5563) : .white.opacity(0.78))
                        }
                        if !lastAst.toolCalls.isEmpty {
                            Text(String(format: store.t("· %@ 步工具"), "\(lastAst.toolCalls.count)"))
                                .font(.caption2)
                                .foregroundStyle(isDarkText ? Color(hex: 0x4B5563) : .white.opacity(0.78))
                        }
                    }
                }

                ForEach(messages) { msg in
                    if msg.role == .user {
                        let userInk = isDarkText ? Color(hex: 0x1E293B) : Color.white
                        VStack(alignment: .trailing, spacing: 8) {
                            if !msg.attachedFormulas.isEmpty {
                                ForEach(msg.attachedFormulas) { formula in
                                    MathDisplayBlockView(
                                        latex: formula.latex,
                                        fontSize: 15.5,
                                        inkColor: userInk,
                                        compact: true,
                                        synchronousExport: true,
                                        exportMaxWidth: contentWidth - 24
                                    )
                                    .padding(.horizontal, 12)
                                    .padding(.vertical, 8)
                                    .background(
                                        RoundedRectangle(cornerRadius: 14, style: .continuous)
                                            .fill(accent.opacity(isDarkText ? 0.10 : 0.20))
                                    )
                                }
                            }
                            if !msg.content.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                                let hasTable = MarkdownTableFormatting.containsMarkdownTable(msg.content)
                                Group {
                                    if hasTable {
                                        RichMarkdownView(
                                            markdown: msg.content,
                                            theme: store.visualTheme,
                                            accentColor: accent,
                                            renderMode: .staticExport(
                                                contentWidth: contentWidth - 22,
                                                inkColor: userInk,
                                                isDark: isDarkCard,
                                                scale: 3.0
                                            ),
                                            onOpenLink: { _ in }
                                        )
                                    } else if MathMarkdownParser.containsMath(msg.content, detectBareLaTeX: true) {
                                        MathRichTextView(
                                            text: msg.content,
                                            font: .subheadline,
                                            basePointSize: 14.5,
                                            lineSpacing: 3.5,
                                            inkColor: userInk,
                                            accentColor: accent,
                                            interpretMarkdown: false,
                                            detectBareLaTeX: true,
                                            allowSelection: false,
                                            compactDisplayMath: true,
                                            synchronousExport: true,
                                            exportMaxWidth: contentWidth - 22
                                        )
                                    } else {
                                        Text(msg.content)
                                            .font(.subheadline)
                                            .foregroundStyle(userInk)
                                    }
                                }
                                .padding(11)
                                .frame(maxWidth: .infinity, alignment: hasTable ? .leading : .trailing)
                                .background(
                                    RoundedRectangle(cornerRadius: 14, style: .continuous)
                                        .fill(accent.opacity(isDarkText ? 0.12 : 0.24))
                                )
                            }
                        }
                    } else {
                        let assistantInk = isDarkText ? Color(hex: 0x111827) : Color.white.opacity(0.94)
                        let bodyText = ShareCardSheet.exportBodyMarkdown(for: msg)
                        if bodyText.isEmpty {
                            Text(store.t("暂无回复内容"))
                                .font(.footnote)
                                .foregroundStyle(assistantInk.opacity(0.7))
                        } else {
                            RichMarkdownView(
                                markdown: bodyText,
                                theme: store.visualTheme,
                                accentColor: accent,
                                renderMode: .staticExport(
                                    contentWidth: contentWidth,
                                    inkColor: assistantInk,
                                    isDark: isDarkCard,
                                    scale: 3.0
                                ),
                                onOpenLink: { _ in }
                            )
                            .frame(maxWidth: .infinity, alignment: .leading)
                        }
                    }
                }

                Divider().overlay((isDarkText ? Color.black : Color.white).opacity(0.12))

                HStack(spacing: 10) {
                    Image("BrandLogo")
                        .resizable()
                        .scaledToFit()
                        .frame(width: 24, height: 24)
                        .foregroundStyle(accent)
                    VStack(alignment: .leading, spacing: 1) {
                        Text("DSHarness Go")
                            .font(.caption.weight(.bold))
                            .foregroundStyle(isDarkText ? Color(hex: 0x111827) : .white)
                        Text("Liquid Glass · v\(store.currentAppVersionString)")
                            .font(.system(size: 10))
                            .foregroundStyle(isDarkText ? Color(hex: 0x6B7280) : .white.opacity(0.68))
                    }
                    Spacer()
                    if let qr = qrImage {
                        Image(uiImage: qr)
                            .interpolation(.none)
                            .resizable()
                            .frame(width: 44, height: 44)
                            .padding(3)
                            .background(RoundedRectangle(cornerRadius: 6).fill(.white))
                    }
                }
            }
            .padding(20)
            .background(
                RoundedRectangle(cornerRadius: 20, style: .continuous)
                    .fill(innerCardBg)
                    .overlay(
                        RoundedRectangle(cornerRadius: 20, style: .continuous)
                            .strokeBorder(Color.white.opacity(style == .glass ? 0.85 : 0.16), lineWidth: 1)
                    )
            )
            .padding(outerPad)
        }
        .frame(width: Self.cardWidth)
        .environment(\.colorScheme, isDarkCard ? .dark : .light)
    }

    @ViewBuilder
    private var outerCanvasBackground: some View {
        switch style {
        case .glass:
            ZStack {
                Color.white
                LinearGradient(
                    colors: [accent.opacity(0.48), Color(hex: 0x60A5FA).opacity(0.38), Color(hex: 0xE0F2FE)],
                    startPoint: .topLeading,
                    endPoint: .bottomTrailing
                )
            }
        case .dark:
            Color(hex: 0x0F131C)
        case .light:
            Color.white
        case .paper:
            Color(hex: 0xFAF6EE)
        case .card:
            LinearGradient(colors: [Color(hex: 0xE6EEFF), Color(hex: 0xF5F8FF)], startPoint: .top, endPoint: .bottom)
        }
    }
}

@MainActor
func savePhoto(_ image: UIImage, report: @escaping @MainActor (String) -> Void, success: @escaping @MainActor () -> Void) {
    Task {
        do {
            try await PHPhotoLibrary.shared().performChanges {
                PHAssetChangeRequest.creationRequestForAsset(from: image)
            }
            success()
        } catch {
            report(error.localizedDescription)
        }
    }
}
