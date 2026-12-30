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

/// Share Card snapshot builder aligned 1:1 with Android `ShareCardAndReplay.kt` (`57_share_card_glass_polished.png`):
/// - Multi-turn selector (1 to 4 latest rounds) + Process/Tool stats
/// - Authentic `BrandLogo` + real `CIQRCodeGenerator` QR code in footer
/// - Frosted white inner Liquid Glass card over luminous OKLCH gradient for `.glass`
/// - Dual action buttons: Save to Photos + ShareLink!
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
    @State private var savedToPhotos = false

    private var displayMessages: [ChatMessage] {
        let msgs = conversation.messages.filter { $0.role != .system }
        let slice = Array(msgs.suffix(maxRounds * 2))
        return includeQuestion ? slice : slice.filter { $0.role == .assistant }
    }

    var body: some View {
        let accent = Color(dsh: store.resolvedAccent(dark: colorScheme == .dark).seedColor(dark: colorScheme == .dark))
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
                                        renderSnapshot()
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
                                .onChange(of: includeQuestion) { _, _ in renderSnapshot() }
                            Toggle(store.t("含统计"), isOn: $includeMeta)
                                .toggleStyle(.button)
                                .buttonStyle(.bordered)
                                .controlSize(.small)
                                .onChange(of: includeMeta) { _, _ in renderSnapshot() }
                            Picker(store.t("轮数"), selection: $maxRounds) {
                                Text(store.t("1 轮")).tag(1)
                                Text(store.t("2 轮")).tag(2)
                                Text(store.t("4 轮")).tag(4)
                            }
                            .pickerStyle(.menu)
                            .onChange(of: maxRounds) { _, _ in renderSnapshot() }
                            Spacer()
                        }

                        // Live rendered card preview
                        cardCanvas(accent: accent)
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

                            if let renderedImage {
                                let transferable = Image(uiImage: renderedImage)
                                ShareLink(
                                    item: transferable,
                                    preview: SharePreview(conversation.title, image: transferable)
                                ) {
                                    Label(store.t("分享图片"), systemImage: "square.and.arrow.up")
                                        .font(.subheadline.weight(.semibold))
                                        .foregroundStyle(.white)
                                        .frame(maxWidth: .infinity)
                                        .padding(.vertical, 13)
                                        .background(Capsule().fill(accent))
                                }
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
            .onAppear { renderSnapshot() }
        }
    }

    @ViewBuilder
    private func cardCanvas(accent: Color) -> some View {
        let isDarkText = style != .dark
        let innerCardBg: Color = switch style {
        case .glass: Color.white.opacity(0.84)
        case .dark: Color(hex: 0x161B26)
        case .light: Color.white
        case .paper: Color(hex: 0xFAF6EE)
        case .card: Color.white.opacity(0.94)
        }

        ZStack {
            outerCanvasBackground(accent: accent)

            VStack(alignment: .leading, spacing: 14) {
                Text(conversation.title)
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

                ForEach(displayMessages) { msg in
                    if msg.role == .user {
                        let userInk = isDarkText ? Color(hex: 0x1E293B) : Color.white
                        Group {
                            if MathMarkdownParser.containsMath(msg.content, detectBareLaTeX: true) {
                                MathRichTextView(
                                    text: msg.content,
                                    font: .subheadline,
                                    basePointSize: 15,
                                    lineSpacing: 3.5,
                                    inkColor: userInk,
                                    interpretMarkdown: false,
                                    detectBareLaTeX: true,
                                    allowSelection: false,
                                    compactDisplayMath: true
                                )
                            } else {
                                Text(msg.content)
                                    .font(.subheadline)
                                    .foregroundStyle(userInk)
                            }
                        }
                        .padding(11)
                        .frame(maxWidth: .infinity, alignment: .trailing)
                        .background(
                            RoundedRectangle(cornerRadius: 14, style: .continuous)
                                .fill(accent.opacity(isDarkText ? 0.12 : 0.24))
                        )
                    } else {
                        let assistantInk = isDarkText ? Color(hex: 0x111827) : Color.white.opacity(0.94)
                        let bodyText = msg.content.isEmpty ? store.t("暂无回复内容") : msg.content
                        if MathMarkdownParser.containsMath(bodyText) {
                            MathRichTextView(
                                text: bodyText,
                                font: .footnote,
                                basePointSize: 13.5,
                                lineSpacing: 3.5,
                                inkColor: assistantInk,
                                interpretMarkdown: true,
                                allowSelection: false,
                                compactDisplayMath: true
                            )
                            .lineLimit(14)
                        } else {
                            Text(bodyText)
                                .font(.footnote)
                                .foregroundStyle(assistantInk)
                                .lineLimit(14)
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
                    if let qr = generateQRCode(from: "https://github.com/mionio233-collab/dsharness-go") {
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
            .padding(style == .glass || style == .card ? 14 : 0)
        }
        .frame(width: 356)
    }

    @ViewBuilder
    private func outerCanvasBackground(accent: Color) -> some View {
        switch style {
        case .glass:
            LinearGradient(
                colors: [accent.opacity(0.55), Color(hex: 0x60A5FA).opacity(0.45), Color(hex: 0xE0F2FE)],
                startPoint: .topLeading,
                endPoint: .bottomTrailing
            )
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

    private static let qrContext = CIContext()

    private func generateQRCode(from string: String) -> UIImage? {
        let filter = CIFilter.qrCodeGenerator()
        filter.message = Data(string.utf8)
        filter.correctionLevel = "M"
        guard let output = filter.outputImage,
              let cgImage = Self.qrContext.createCGImage(output, from: output.extent) else { return nil }
        return UIImage(cgImage: cgImage)
    }

    private func renderSnapshot() {
        let accent = Color(dsh: store.resolvedAccent(dark: colorScheme == .dark).seedColor(dark: colorScheme == .dark))
        let renderer = ImageRenderer(content: cardCanvas(accent: accent))
        renderer.scale = 3.0
        renderedImage = renderer.uiImage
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
