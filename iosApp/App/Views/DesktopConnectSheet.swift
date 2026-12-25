import DSHarnessCore
import SwiftUI

struct DesktopConnectSheet: View {
    @Environment(AppStore.self) private var store
    @Environment(\.dismiss) private var dismiss
    @State private var pairingInput = ""
    @State private var originInput = ""
    @State private var deviceNameInput = ""
    @State private var isPairing = false
    @State private var errorMessage: String?
    @State private var showQRScanner = false
    @State private var showHelp = false

    var body: some View {
        NavigationStack {
            ZStack {
                DshAuroraBackdrop(theme: store.visualTheme, accent: store.activeAccent, pluginBackground: store.activePluginBackground)

                ScrollView {
                    VStack(alignment: .leading, spacing: 18) {
                        if store.accountCredential == nil {
                            VStack(spacing: 12) {
                                Image(systemName: "person.badge.key.fill")
                                    .font(.system(size: 36))
                                    .foregroundStyle(.secondary)
                                Text("需先登录账号")
                                    .font(.headline)
                                Text("请先登录 DSHarness Go 账号，再连接电脑端或进行局域网配对。")
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                                    .multilineTextAlignment(.center)
                            }
                            .frame(maxWidth: .infinity)
                            .padding(24)
                            .dshGlassCard(cornerRadius: 20, theme: store.visualTheme, intensity: store.glassIntensity)
                        } else if let cred = store.desktopCredential {
                            connectedCard(cred)
                        } else {
                            pairingCard
                        }

                        DisclosureGroup("配套桌面端插件与连接帮助（0.6.4-desktop.15）", isExpanded: $showHelp) {
                            Text("1. 在电脑端 DeepSeek Harness 安装 `dsh-go-workspace` 插件并开启「移动访问」。\n2. 可直接在「我的电脑」点击同账号中继一键连接，或扫描局域网配对二维码 / 粘贴 `dsh2.` 密钥。\n3. 手机端会自动校验固定 CA 指纹与 Cookie + CSRF 凭证，确保传输加密。")
                                .font(.caption)
                                .foregroundStyle(.secondary)
                                .padding(.top, 6)
                        }
                        .font(.footnote.weight(.semibold))
                        .padding(14)
                        .dshGlassCard(cornerRadius: 16, theme: store.visualTheme, intensity: store.glassIntensity)
                    }
                    .padding(18)
                }
            }
            .navigationTitle(store.t("连接电脑端"))
            .navigationBarTitleDisplayMode(.inline)
            .onAppear {
                if deviceNameInput.isEmpty { deviceNameInput = store.currentDeviceName() }
            }
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button(store.t("完成")) { dismiss() }
                }
            }
        }
        .sheet(isPresented: $showQRScanner) {
            QRScannerSheet { scanned in
                pairingInput = scanned
                if (try? DesktopPairingParser.parse(scanned, gatewayOrigin: originInput.isEmpty ? nil : originInput)) != nil {
                    Task { await performPair() }
                }
            }
        }
    }

    private func connectedCard(_ cred: DesktopCredential) -> some View {
        VStack(alignment: .leading, spacing: 14) {
            HStack {
                Image(systemName: "desktopcomputer")
                    .font(.title2)
                    .foregroundStyle(.green)
                VStack(alignment: .leading, spacing: 2) {
                    Text(cred.computerName ?? "已连接电脑端 Harness")
                        .font(.headline)
                    Text(cred.origin)
                        .font(.caption.monospaced())
                        .foregroundStyle(.secondary)
                }
                Spacer()
                Circle().fill(.green).frame(width: 10, height: 10)
            }

            HStack(spacing: 10) {
                Button {
                    Task {
                        await store.refreshRemoteSessions()
                        await store.refreshDesktopProviders()
                    }
                } label: {
                    Label("同步桌面会话", systemImage: "arrow.triangle.2.circlepath")
                        .font(.subheadline.weight(.semibold))
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 10)
                }
                .buttonStyle(.borderedProminent)

                Button(role: .destructive) {
                    store.disconnectDesktop()
                } label: {
                    Text("断开连接")
                        .font(.subheadline.weight(.semibold))
                        .padding(.horizontal, 14)
                        .padding(.vertical, 10)
                }
                .buttonStyle(.bordered)
            }

            if !store.remoteSessions.isEmpty {
                Divider()
                Text("桌面端会话（点击同步历史与实时流）")
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(.secondary)
                ForEach(store.remoteSessions) { session in
                    Button {
                        store.openRemoteSession(session)
                        dismiss()
                    } label: {
                        HStack {
                            Image(systemName: "bubble.left.and.text.bubble.right")
                                .foregroundStyle(.secondary)
                            Text(session.title)
                                .font(.subheadline)
                                .foregroundStyle(.primary)
                                .lineLimit(1)
                            Spacer()
                            Image(systemName: "chevron.right")
                                .font(.caption)
                                .foregroundStyle(.tertiary)
                        }
                        .padding(.vertical, 6)
                    }
                    .buttonStyle(.plain)
                }
            }
        }
        .padding(16)
        .dshGlassCard(cornerRadius: 20, theme: store.visualTheme, intensity: store.glassIntensity)
    }

    private var pairingCard: some View {
        VStack(alignment: .leading, spacing: 14) {
            HStack {
                Text("粘贴配对链接或密钥")
                    .font(.headline)
                Spacer()
                Button {
                    showQRScanner = true
                } label: {
                    Label("扫码配对", systemImage: "qrcode.viewfinder")
                        .font(.caption.weight(.semibold))
                }
                .buttonStyle(.bordered)
                .controlSize(.small)
            }

            TextField("设备名称（显示在电脑端设备列表）", text: $deviceNameInput)
                .font(.callout)
                .padding(11)
                .background(RoundedRectangle(cornerRadius: 12).fill(Color.primary.opacity(0.05)))

            TextField("https://192.168.x.x:port/mobile-access/pair#... 或 dsh2.xxx", text: $pairingInput, axis: .vertical)
                .lineLimit(2...4)
                .font(.callout.monospaced())
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
                .padding(12)
                .background(RoundedRectangle(cornerRadius: 12).fill(Color.primary.opacity(0.05)))

            if DesktopPairingParser.needsOrigin(pairingInput) {
                TextField("电脑网关地址（如 https://192.168.1.20:8443）", text: $originInput)
                    .font(.callout.monospaced())
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                    .padding(12)
                    .background(RoundedRectangle(cornerRadius: 12).fill(Color.primary.opacity(0.05)))
            }

            if let errorMessage {
                Text(errorMessage)
                    .font(.caption)
                    .foregroundStyle(.red)
            }

            Button {
                Task { await performPair() }
            } label: {
                HStack {
                    if isPairing { ProgressView().tint(.white) }
                    Text(isPairing ? "正在验证 CA 指纹并配对…" : "立即配对连接")
                        .font(.headline)
                }
                .foregroundStyle(.white)
                .frame(maxWidth: .infinity)
                .padding(.vertical, 13)
                .background(Capsule().fill(Color(dsh: store.activeAccent.seed)))
            }
            .disabled(isPairing || pairingInput.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
        }
        .padding(16)
        .dshGlassCard(cornerRadius: 20, theme: store.visualTheme, intensity: store.glassIntensity)
    }

    private func performPair() async {
        isPairing = true
        errorMessage = nil
        defer { isPairing = false }
        do {
            try await store.pairDesktop(source: pairingInput, gatewayOrigin: originInput.isEmpty ? nil : originInput, deviceName: deviceNameInput)
        } catch {
            errorMessage = error.localizedDescription
        }
    }
}

/// Interactive `questions` decision card ("需要你拍板") with option pills AND custom free-text reply!
struct PendingQuestionCard: View {
    let question: PendingQuestion
    let sessionId: String
    @Environment(AppStore.self) private var store
    @State private var selections: [String: Set<String>] = [:]
    @State private var customTexts: [String: String] = [:]
    @State private var isSubmitting = false

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack(spacing: 8) {
                Image(systemName: "hand.raised.fill")
                    .foregroundStyle(.orange)
                Text("电脑端 Agent 需要你拍板（\(question.questions.count) 项）")
                    .font(.subheadline.weight(.bold))
                Spacer()
            }

            ForEach(question.questions) { prompt in
                VStack(alignment: .leading, spacing: 8) {
                    if !prompt.header.isEmpty {
                        Text(prompt.header)
                            .font(.caption.weight(.semibold))
                            .foregroundStyle(.secondary)
                    }
                    Text(prompt.question)
                        .font(.subheadline.weight(.medium))

                    ForEach(prompt.options) { opt in
                        let chosen = selections[prompt.header]?.contains(opt.label) ?? false
                        Button {
                            toggle(header: prompt.header, label: opt.label, multi: prompt.multiSelect)
                        } label: {
                            HStack(spacing: 10) {
                                Image(systemName: chosen ? (prompt.multiSelect ? "checkmark.square.fill" : "largecircle.fill.circle") : (prompt.multiSelect ? "square" : "circle"))
                                    .foregroundStyle(chosen ? Color(dsh: store.activeAccent.seed) : .secondary)
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(opt.label).font(.subheadline.weight(.medium)).foregroundStyle(.primary)
                                    if let desc = opt.description, !desc.isEmpty {
                                        Text(desc).font(.caption).foregroundStyle(.secondary)
                                    }
                                }
                                Spacer()
                            }
                            .padding(10)
                            .background(RoundedRectangle(cornerRadius: 12).fill(chosen ? Color(dsh: store.activeAccent.seed).opacity(0.14) : Color.primary.opacity(0.05)))
                        }
                        .buttonStyle(.plain)
                    }

                    TextField("或输入自定义回复…", text: Binding(
                        get: { customTexts[prompt.header] ?? "" },
                        set: { customTexts[prompt.header] = $0 }
                    ))
                    .font(.caption)
                    .padding(9)
                    .background(RoundedRectangle(cornerRadius: 10).fill(Color.primary.opacity(0.05)))
                }
            }

            Button {
                Task {
                    isSubmitting = true
                    defer { isSubmitting = false }
                    let items: [UserQuestionAnswerItem] = question.questions.map { p in
                        let sel = Array(selections[p.header] ?? [])
                        let custom = customTexts[p.header]?.trimmingCharacters(in: .whitespacesAndNewlines)
                        return UserQuestionAnswerItem(header: p.header, question: p.question, selected: sel, customText: custom?.isEmpty == true ? nil : custom)
                    }
                    await store.submitQuestionAnswer(sessionId: sessionId, questionId: question.id, items: items)
                }
            } label: {
                HStack {
                    if isSubmitting { ProgressView().tint(.white) }
                    Text("确认并发送给电脑端").font(.subheadline.weight(.semibold))
                }
                .foregroundStyle(.white)
                .frame(maxWidth: .infinity)
                .padding(.vertical, 10)
                .background(Capsule().fill(Color(dsh: store.activeAccent.seed)))
            }
            .disabled(isSubmitting)
        }
        .padding(14)
        .dshGlassCard(cornerRadius: 20, theme: store.visualTheme, intensity: store.glassIntensity, tint: .orange)
    }

    private func toggle(header: String, label: String, multi: Bool) {
        var cur = selections[header] ?? []
        if multi {
            if cur.contains(label) { cur.remove(label) } else { cur.insert(label) }
        } else {
            cur = [label]
        }
        selections[header] = cur
    }
}

/// Interactive desktop tool approval card with high-risk double confirmation.
struct PendingApprovalCard: View {
    let approval: PendingApproval
    let sessionId: String
    @Environment(AppStore.self) private var store
    @State private var confirmHighRisk = false

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack(spacing: 8) {
                Image(systemName: approval.isHighRisk ? "exclamationmark.shield.fill" : "checkmark.shield.fill")
                    .foregroundStyle(approval.isHighRisk ? .red : .orange)
                Text("电脑端操作审批 · \(approval.toolName)")
                    .font(.subheadline.weight(.bold))
                Spacer()
                if approval.isHighRisk {
                    Text("高危")
                        .font(.caption2.weight(.bold))
                        .foregroundStyle(.white)
                        .padding(.horizontal, 7)
                        .padding(.vertical, 2)
                        .background(Capsule().fill(.red))
                }
            }
            Text(approval.summary).font(.caption)
            if let preview = approval.commandPreview, !preview.isEmpty {
                Text(preview)
                    .font(.caption2.monospaced())
                    .padding(8)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .background(RoundedRectangle(cornerRadius: 10).fill(Color.primary.opacity(0.06)))
            }
            HStack(spacing: 10) {
                Button(store.t("拒绝"), role: .destructive) {
                    Task { await store.submitApproval(sessionId: sessionId, approvalId: approval.id, allowOnce: false) }
                }
                .buttonStyle(.bordered)
                .frame(maxWidth: .infinity)

                Button(store.t("允许一次")) {
                    if approval.isHighRisk {
                        confirmHighRisk = true
                    } else {
                        Task { await store.submitApproval(sessionId: sessionId, approvalId: approval.id, allowOnce: true) }
                    }
                }
                .buttonStyle(.borderedProminent)
                .tint(approval.isHighRisk ? .red : Color(dsh: store.activeAccent.seed))
                .frame(maxWidth: .infinity)
            }
        }
        .padding(14)
        .dshGlassCard(cornerRadius: 20, theme: store.visualTheme, intensity: store.glassIntensity, tint: approval.isHighRisk ? .red : .orange)
        .alert("确认执行高危操作？", isPresented: $confirmHighRisk) {
            Button("取消", role: .cancel) {}
            Button("确认允许", role: .destructive) {
                Task { await store.submitApproval(sessionId: sessionId, approvalId: approval.id, allowOnce: true) }
            }
        } message: {
            Text("\(approval.toolName)：\(approval.summary)")
        }
    }
}

/// Interactive LOCAL iOS tool approval card suspended by `AppStore.requestLocalToolApproval`.
struct LocalToolApprovalCard: View {
    let request: LocalToolApprovalRequest
    @Environment(AppStore.self) private var store

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack(spacing: 8) {
                Image(systemName: request.isHighRisk ? "exclamationmark.triangle.fill" : "wrench.and.screwdriver.fill")
                    .foregroundStyle(request.isHighRisk ? .red : .orange)
                Text("本机权限审批 · \(request.toolName)")
                    .font(.subheadline.weight(.bold))
                Spacer()
            }
            Text(request.summary)
                .font(.caption)
                .foregroundStyle(.secondary)
            if !request.detail.isEmpty {
                Text(request.detail)
                    .font(.caption2.monospaced())
                    .lineLimit(4)
                    .padding(8)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .background(RoundedRectangle(cornerRadius: 10).fill(Color.primary.opacity(0.06)))
            }
            HStack(spacing: 10) {
                Button(store.t("拒绝"), role: .destructive) {
                    store.resolveLocalApproval(approved: false)
                }
                .buttonStyle(.bordered)
                .frame(maxWidth: .infinity)

                Button(store.t("允许一次")) {
                    store.resolveLocalApproval(approved: true)
                }
                .buttonStyle(.borderedProminent)
                .tint(request.isHighRisk ? .red : Color(dsh: store.activeAccent.seed))
                .frame(maxWidth: .infinity)
            }
        }
        .padding(14)
        .dshGlassCard(cornerRadius: 20, theme: store.visualTheme, intensity: store.glassIntensity, tint: request.isHighRisk ? .red : .orange)
    }
}
