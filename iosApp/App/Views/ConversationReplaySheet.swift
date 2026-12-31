import DSHarnessCore
import SwiftUI

/// Full Android-parity Dialogue Replay Player (`ShareCardAndReplay.kt`):
/// - 1X / 2X / 4X speed, `0:01 / 0:16` timer, "显示全文" button, tool-call summaries, streaming cursor `▍`
/// - Pauses timer while scrubbing slider so scrubber never fights playback
/// - "接着聊" switches `store.selectConversation(conversation.id)` before dismissing!
struct ConversationReplaySheet: View {
    let conversation: ChatConversation
    @Environment(AppStore.self) private var store
    @Environment(\.dismiss) private var dismiss
    @Environment(\.colorScheme) private var colorScheme

    @State private var isPlaying = true
    @State private var isScrubbing = false
    @State private var speed: Int = 1 // 1, 2, 4
    @State private var visibleChars: Int = 0

    private var totalChars: Int {
        max(1, conversation.messages.reduce(0) { $0 + $1.content.count + ($1.reasoning?.count ?? 0) })
    }

    private var estimatedTotalSeconds: Int {
        max(1, Int(ceil(Double(totalChars) / (Double(speed) * 90.0))))
    }

    private var currentElapsedSeconds: Int {
        Int(Double(estimatedTotalSeconds) * (Double(visibleChars) / Double(totalChars)))
    }

    var body: some View {
        let dark = colorScheme == .dark
        let accentColor = Color(dsh: store.resolvedAccent(dark: dark).seedColor(dark: dark))

        NavigationStack {
            ZStack {
                DshAuroraBackdrop(theme: store.visualTheme, accent: store.resolvedAccent(dark: dark))

                VStack(spacing: 12) {
                    // Subtitle meta + Show All
                    HStack {
                        Text(String(format: store.t("%@ · %@ 条消息"), "\(conversation.updatedAt.formatted(date: .abbreviated, time: .shortened))", "\(conversation.messages.count)"))
                            .font(.caption)
                            .foregroundStyle(.secondary)
                        Spacer()
                        Button(store.t("显示全文")) {
                            isPlaying = false
                            visibleChars = totalChars
                        }
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(accentColor)
                    }
                    .padding(.horizontal, 16)
                    .padding(.top, 4)

                    // Playback Controls Bar
                    HStack(spacing: 10) {
                        Button {
                            if visibleChars >= totalChars { visibleChars = 0 }
                            isPlaying.toggle()
                        } label: {
                            Image(systemName: isPlaying ? "pause.fill" : "play.fill")
                                .font(.body.weight(.bold))
                                .foregroundStyle(accentColor)
                                .frame(width: 36, height: 36)
                                .dshGlass(in: Circle(), theme: store.visualTheme)
                        }
                        .buttonStyle(.plain)

                        VStack(spacing: 2) {
                            Slider(
                                value: Binding(
                                    get: { Double(visibleChars) },
                                    set: { visibleChars = Int($0) }
                                ),
                                in: 0...Double(totalChars),
                                onEditingChanged: { editing in
                                    isScrubbing = editing
                                }
                            )
                            .tint(accentColor)

                            HStack {
                                Text(formatTime(currentElapsedSeconds))
                                Spacer()
                                Text(formatTime(estimatedTotalSeconds))
                            }
                            .font(.system(size: 10, design: .monospaced))
                            .foregroundStyle(.secondary)
                        }

                        Button {
                            speed = speed == 1 ? 2 : (speed == 2 ? 4 : 1)
                        } label: {
                            Text("\(speed)X")
                                .font(.caption.weight(.bold).monospacedDigit())
                                .padding(.horizontal, 10)
                                .padding(.vertical, 6)
                                .dshGlassCapsule(theme: store.visualTheme)
                        }
                        .buttonStyle(.plain)
                    }
                    .padding(.horizontal, 16)

                    // Replaying Message Stream
                    ScrollView {
                        VStack(alignment: .leading, spacing: 14) {
                            let items = revealedMessages()
                            ForEach(Array(items.enumerated()), id: \.element.id) { idx, msg in
                                let isLastActive = idx == items.count - 1 && visibleChars < totalChars
                                if msg.role == .user {
                                    VStack(alignment: .trailing, spacing: 8) {
                                        if !msg.attachedFormulas.isEmpty {
                                            ForEach(msg.attachedFormulas) { formula in
                                                HStack {
                                                    Spacer(minLength: 44)
                                                    UserMessageFormulaCardView(formula: formula, dark: dark)
                                                }
                                            }
                                        }
                                        if !msg.content.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                                            let hasTable = MarkdownTableFormatting.containsMarkdownTable(msg.content)
                                            HStack {
                                                Spacer(minLength: hasTable ? 20 : 44)
                                                Group {
                                                    if hasTable {
                                                        RichMarkdownView(
                                                            markdown: msg.content,
                                                            theme: store.visualTheme,
                                                            accentColor: accentColor,
                                                            isStreaming: false,
                                                            onOpenLink: { _ in }
                                                        )
                                                    } else if MathMarkdownParser.containsMath(msg.content, detectBareLaTeX: true) {
                                                        MathRichTextView(
                                                            text: msg.content,
                                                            font: .body,
                                                            basePointSize: 16,
                                                            lineSpacing: 4,
                                                            inkColor: .primary,
                                                            accentColor: accentColor,
                                                            interpretMarkdown: false,
                                                            detectBareLaTeX: true,
                                                            allowSelection: false,
                                                            compactDisplayMath: true
                                                        )
                                                    } else {
                                                        Text(msg.content)
                                                            .font(.body)
                                                    }
                                                }
                                                .padding(.horizontal, 14)
                                                .padding(.vertical, 10)
                                                .dshGlassCard(cornerRadius: 18, theme: store.visualTheme, tint: accentColor)
                                            }
                                        }
                                    }
                                } else {
                                    VStack(alignment: .leading, spacing: 6) {
                                        if let r = msg.reasoning, !r.isEmpty {
                                            Text(String(format: store.t("深度思考：%@"), "\(r)"))
                                                .font(.caption)
                                                .foregroundStyle(.secondary)
                                                .padding(10)
                                                .frame(maxWidth: .infinity, alignment: .leading)
                                                .dshGlassCard(cornerRadius: 12, theme: store.visualTheme)
                                        }
                                        if !msg.toolCalls.isEmpty {
                                            HStack(spacing: 6) {
                                                Image(systemName: "wrench.and.screwdriver.fill").font(.caption2).foregroundStyle(accentColor)
                                                Text(String(format: store.t("已调用 %@ 个工具："), "\(msg.toolCalls.count)") + msg.toolCalls.map(\.name).joined(separator: "、"))
                                                    .font(.caption2)
                                                    .foregroundStyle(.secondary)
                                                    .lineLimit(1)
                                            }
                                            .padding(.horizontal, 10)
                                            .padding(.vertical, 5)
                                            .dshGlassCapsule(theme: store.visualTheme)
                                        }
                                        if !msg.content.isEmpty {
                                            let displayText = msg.content + (isLastActive ? " ▍" : "")
                                            RichMarkdownView(
                                                markdown: displayText,
                                                theme: store.visualTheme,
                                                accentColor: accentColor,
                                                isStreaming: isLastActive,
                                                streamKey: "replay-\(msg.id)",
                                                onOpenLink: { _ in }
                                            )
                                            .frame(maxWidth: .infinity, alignment: .leading)
                                        }
                                    }
                                }
                            }
                        }
                        .padding(16)
                    }

                    // Bottom "接着聊" Action (activates this exact conversation!)
                    Button {
                        if conversation.id.hasPrefix("desktop-") {
                            store.selectRemoteSession(String(conversation.id.dropFirst("desktop-".count)))
                        } else {
                            store.selectConversation(conversation.id)
                        }
                        dismiss()
                    } label: {
                        Text(store.t("接着聊"))
                            .font(.headline)
                            .foregroundStyle(.white)
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 13)
                            .background(Capsule().fill(accentColor))
                    }
                    .padding(.horizontal, 18)
                    .padding(.bottom, 12)
                }
            }
            .navigationTitle(String(format: store.t("对话回放 · %@"), "\(store.displayTitle(for: conversation))"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button(store.t("关闭")) { dismiss() }
                }
            }
            .task(id: "\(isPlaying)-\(isScrubbing)") {
                while isPlaying && !isScrubbing && !Task.isCancelled {
                    try? await Task.sleep(for: .milliseconds(40))
                    let step = max(3, speed * 4)
                    if visibleChars + step >= totalChars {
                        visibleChars = totalChars
                        isPlaying = false
                    } else {
                        visibleChars += step
                    }
                }
            }
        }
    }

    private func formatTime(_ sec: Int) -> String {
        String(format: "%d:%02d", sec / 60, sec % 60)
    }

    private func revealedMessages() -> [ChatMessage] {
        var remaining = visibleChars
        var out: [ChatMessage] = []
        for msg in conversation.messages {
            guard remaining > 0 else { break }
            var shownReasoning: String?
            if let r = msg.reasoning, !r.isEmpty {
                let take = min(remaining, r.count)
                shownReasoning = String(r.prefix(take))
                remaining -= take
            }
            let takeContent = min(remaining, msg.content.count)
            let shownContent = String(msg.content.prefix(takeContent))
            remaining -= takeContent
            out.append(ChatMessage(id: msg.id, role: msg.role, content: shownContent, reasoning: shownReasoning, attachedFormulas: msg.attachedFormulas, toolCalls: msg.toolCalls))
        }
        return out
    }
}
