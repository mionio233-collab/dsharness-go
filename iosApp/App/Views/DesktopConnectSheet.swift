import DSHarnessCore
import SwiftUI

struct DesktopConnectSheet: View {
    @Environment(AppStore.self) private var store
    @Environment(\.dismiss) private var dismiss
    @Environment(\.colorScheme) private var colorScheme
    @State private var pairingInput = ""
    @State private var originInput = ""
    @State private var deviceNameInput = ""
    @State private var isPairing = false
    @State private var isRefreshingDevices = false
    @State private var connectingDeviceId: String?
    @State private var pendingConnectDevice: AccountDevice?
    @State private var errorMessage: String?
    @State private var showQRScanner = false
    @State private var showLanPairing = false
    @State private var showHelp = false

    private var accentColor: Color {
        Color(dsh: store.resolvedAccent(dark: colorScheme == .dark).seedColor(dark: colorScheme == .dark))
    }

    private var sortedComputers: [AccountDevice] {
        store.accountDevices
            .filter(\.isComputer)
            .sorted { a, b in
                if a.online != b.online { return a.online }
                return a.lastSeenAt > b.lastSeenAt
            }
    }

    var body: some View {
        NavigationStack {
            ZStack {
                DshAuroraBackdrop(theme: store.visualTheme, accent: store.resolvedAccent(dark: colorScheme == .dark), pluginBackground: store.activePluginBackground)

                ScrollView {
                    VStack(alignment: .leading, spacing: 18) {
                        if !store.hasUsableAccountSession {
                            VStack(spacing: 12) {
                                Image(systemName: store.accountSessionExpired ? "exclamationmark.triangle.fill" : "person.badge.key.fill")
                                    .font(.system(size: 36))
                                    .foregroundStyle(store.accountSessionExpired ? .orange : .secondary)
                                Text(store.accountSessionExpired ? store.t("登录已过期，请重新登录") : store.t("需先登录账号"))
                                    .font(.headline)
                                Text(store.accountSessionExpired
                                     ? store.t("当前账号会话已失效，已自动暂停远程中继连接。请前往「设置 → 账号」重新登录。")
                                     : store.t("请先登录 DSHarness Go 账号，再连接电脑端或进行局域网配对。"))
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                                    .multilineTextAlignment(.center)
                            }
                            .frame(maxWidth: .infinity)
                            .padding(24)
                            .dshGlassCard(cornerRadius: 20, theme: store.visualTheme, intensity: store.glassIntensity)
                        } else {
                            if let cred = store.desktopCredential {
                                connectedCard(cred)
                            }

                            // Primary Experience for Logged-In Users: Online Computers (1-Tap Same-Account Relay)
                            onlineComputersCard

                            // Secondary Fallback: LAN QR Scan or Paste Pairing Key (collapsed by default)
                            DisclosureGroup(isExpanded: $showLanPairing) {
                                pairingCard
                                    .padding(.top, 10)
                            } label: {
                                HStack(spacing: 8) {
                                    Image(systemName: "qrcode.viewfinder")
                                        .foregroundStyle(.secondary)
                                    Text(store.t("其他方式：局域网扫码 / 粘贴配对密钥"))
                                        .font(.subheadline.weight(.medium))
                                        .foregroundStyle(.primary)
                                }
                            }
                            .padding(14)
                            .dshGlassCard(cornerRadius: 18, theme: store.visualTheme, intensity: store.glassIntensity)
                        }

                        DisclosureGroup(store.t("配套桌面端插件与连接帮助（0.6.4-desktop.16）"), isExpanded: $showHelp) {
                            Text(store.t("1. 在电脑端 DeepSeek Harness 点击「添加插件」，输入框内直接填写包名 `dsh-go-workspace`（或本地插件目录，不要粘贴整条命令行），安装后登录同一账号并开启「同账号远程连接」。\n2. 电脑上线后会直接显示在上方「我的在线电脑」列表中，核对安全码即可一键直连。\n3. 手机端通过端到端 TLS 加密隧道直连电脑，并严格校验私密 CA 指纹，中继服务器无法读取任何对话内容。"))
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
            .task {
                if store.hasUsableAccountSession {
                    isRefreshingDevices = true
                    await store.refreshAccountDevices()
                    isRefreshingDevices = false
                }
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
        .alert(store.t("核对安全码并连接电脑"), isPresented: Binding(get: { pendingConnectDevice != nil }, set: { if !$0 { pendingConnectDevice = nil } })) {
            Button(store.t("取消"), role: .cancel) { pendingConnectDevice = nil }
            Button(store.t("确认连接")) {
                if let dev = pendingConnectDevice {
                    pendingConnectDevice = nil
                    Task { await connectRelayComputer(dev) }
                }
            }
        } message: {
            if let dev = pendingConnectDevice {
                Text(String(format: store.t("电脑：%@\n安全码：%@\n\n若首次连接，请在电脑端「DSHarness Go 互联插件 → 同账号远程连接」点击「安全码一致，允许连接」。"), "\(dev.name)", "\(dev.remote?.safetyCode ?? store.t("待验证"))"))
            }
        }
    }

    private var onlineComputersCard: some View {
        let computers = sortedComputers
        return VStack(alignment: .leading, spacing: 12) {
            HStack {
                HStack(spacing: 7) {
                    Image(systemName: "desktopcomputer")
                        .foregroundStyle(accentColor)
                    Text(store.t("我的在线电脑"))
                        .font(.headline)
                }
                Spacer()
                Button {
                    Task {
                        isRefreshingDevices = true
                        errorMessage = nil
                        await store.refreshAccountDevices()
                        isRefreshingDevices = false
                    }
                } label: {
                    if isRefreshingDevices {
                        ProgressView().controlSize(.small)
                    } else {
                        Label(store.t("刷新"), systemImage: "arrow.clockwise")
                            .font(.caption.weight(.semibold))
                    }
                }
                .buttonStyle(.bordered)
                .controlSize(.small)
                .disabled(isRefreshingDevices || connectingDeviceId != nil)
            }

            if connectingDeviceId != nil {
                HStack(spacing: 10) {
                    ProgressView().controlSize(.small)
                    Text(store.t("正在通过同账号加密隧道连接… 若首次连接，请在电脑端插件点击「安全码一致，允许连接」"))
                        .font(.caption)
                        .foregroundStyle(accentColor)
                }
                .padding(10)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(RoundedRectangle(cornerRadius: 12).fill(accentColor.opacity(0.12)))
            }

            if let syncErr = store.accountSyncError, !showLanPairing {
                VStack(alignment: .leading, spacing: 8) {
                    Text(syncErr)
                        .font(.caption)
                        .foregroundStyle(.orange)
                    if store.accountSessionExpired {
                        Button(store.t("重新登录账号")) {
                            Task {
                                await store.logoutAccount()
                                dismiss()
                            }
                        }
                        .buttonStyle(.borderedProminent)
                        .tint(.orange)
                        .controlSize(.small)
                    }
                }
                .padding(10)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(RoundedRectangle(cornerRadius: 12).fill(Color.orange.opacity(0.12)))
            }

            if let errorMessage, !showLanPairing {
                Text(errorMessage)
                    .font(.caption)
                    .foregroundStyle(.orange)
                    .padding(10)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .background(RoundedRectangle(cornerRadius: 12).fill(Color.orange.opacity(0.12)))
            }

            if isRefreshingDevices && computers.isEmpty {
                HStack(spacing: 10) {
                    ProgressView().controlSize(.small)
                    Text(store.t("正在同步在线电脑…"))
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                }
                .padding(14)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(RoundedRectangle(cornerRadius: 14).fill(Color.primary.opacity(0.05)))
            } else if computers.isEmpty {
                VStack(alignment: .leading, spacing: 6) {
                    Text(store.t("暂未发现在线电脑"))
                        .font(.subheadline.weight(.medium))
                    Text(store.t("请在电脑端 DeepSeek Harness 安装互联插件、登录同一账号并开启「同账号远程连接」，然后点右上角刷新即可一键直连。"))
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
                .padding(12)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(RoundedRectangle(cornerRadius: 14).fill(Color.primary.opacity(0.05)))
            } else {
                ForEach(computers) { dev in
                    let isCurrentConnected = store.desktopCredential?.relay?.computerId == dev.id
                    let isConnecting = connectingDeviceId == dev.id
                    let canConnect = dev.online && dev.remote != nil
                    HStack(spacing: 12) {
                        ZStack(alignment: .bottomTrailing) {
                            Image(systemName: "desktopcomputer")
                                .font(.title2)
                                .foregroundStyle(dev.online ? .green : .secondary)
                                .frame(width: 34, height: 34)
                            Circle()
                                .fill(dev.online ? Color.green : Color.gray.opacity(0.5))
                                .frame(width: 9, height: 9)
                        }

                        VStack(alignment: .leading, spacing: 3) {
                            Text(dev.name)
                                .font(.subheadline.weight(.semibold))
                                .foregroundStyle(.primary)
                                .lineLimit(1)
                            HStack(spacing: 6) {
                                Text(dev.online ? store.t("在线") : store.t("离线"))
                                    .font(.caption.weight(.medium))
                                    .foregroundStyle(dev.online ? .green : .secondary)
                                Text("· \(dev.platform)")
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                                if let code = dev.remote?.safetyCode {
                                    Text("· \(code)")
                                        .font(.caption2.monospaced())
                                        .foregroundStyle(.tertiary)
                                        .lineLimit(1)
                                }
                            }
                        }

                        Spacer(minLength: 6)

                        if isCurrentConnected && store.desktopEventsConnected && store.desktopSyncError == nil {
                            Text(store.t("已连接"))
                                .font(.caption.weight(.semibold))
                                .foregroundStyle(.green)
                                .padding(.horizontal, 10)
                                .padding(.vertical, 6)
                                .background(Capsule().fill(Color.green.opacity(0.16)))
                        } else if isCurrentConnected && canConnect {
                            Button {
                                Task { await connectRelayComputer(dev) }
                            } label: {
                                Text(store.t("重新连接"))
                                    .font(.caption.weight(.semibold))
                                    .foregroundStyle(.white)
                                    .padding(.horizontal, 12)
                                    .padding(.vertical, 7)
                                    .background(Capsule().fill(Color.orange))
                            }
                            .buttonStyle(.plain)
                            .disabled(connectingDeviceId != nil)
                        } else if isConnecting {
                            ProgressView().controlSize(.small)
                        } else if canConnect {
                            Button {
                                pendingConnectDevice = dev
                            } label: {
                                Text(store.t("连接"))
                                    .font(.caption.weight(.semibold))
                                    .foregroundStyle(.white)
                                    .padding(.horizontal, 14)
                                    .padding(.vertical, 7)
                                    .background(Capsule().fill(accentColor))
                            }
                            .buttonStyle(.plain)
                            .disabled(connectingDeviceId != nil)
                        } else {
                            Text(dev.online ? store.t("未开启远程") : store.t("离线"))
                                .font(.caption2)
                                .foregroundStyle(.tertiary)
                        }
                    }
                    .padding(12)
                    .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(Color.primary.opacity(0.05)))
                }
            }
        }
        .padding(16)
        .dshGlassCard(cornerRadius: 20, theme: store.visualTheme, intensity: store.glassIntensity)
    }

    private func connectRelayComputer(_ dev: AccountDevice) async {
        connectingDeviceId = dev.id
        errorMessage = nil
        defer { connectingDeviceId = nil }
        do {
            try await store.connectAccountRelayComputer(dev)
            if store.desktopSyncError == nil {
                dismiss()
            }
        } catch {
            errorMessage = error.localizedDescription
        }
    }

    private func connectedCard(_ cred: DesktopCredential) -> some View {
        VStack(alignment: .leading, spacing: 14) {
            HStack {
                Image(systemName: "desktopcomputer")
                    .font(.title2)
                    .foregroundStyle(.green)
                VStack(alignment: .leading, spacing: 2) {
                    Text(cred.computerName ?? store.t("已连接电脑端 Harness"))
                        .font(.headline)
                    Text(store.desktopStatusMessage ?? cred.origin)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .lineLimit(2)
                }
                Spacer()
                Circle().fill(store.desktopEventsConnected ? Color.green : Color.orange).frame(width: 10, height: 10)
            }

            if let syncErr = store.desktopSyncError {
                Text(syncErr)
                    .font(.caption)
                    .foregroundStyle(.orange)
                    .padding(10)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .background(RoundedRectangle(cornerRadius: 12).fill(Color.orange.opacity(0.12)))
            }

            // Switch directly between Phone Mode & Desktop Mode while keeping connection alive
            Button {
                if store.isDesktopMode {
                    store.switchWorkspaceEnvironment(.phone)
                } else {
                    store.switchWorkspaceEnvironment(.desktop)
                }
                dismiss()
            } label: {
                Label(
                    store.isDesktopMode ? store.t("切回手机端（保留电脑连接）") : store.t("切换到电脑端工作区"),
                    systemImage: store.isDesktopMode ? "iphone" : "desktopcomputer"
                )
                .font(.subheadline.weight(.semibold))
                .frame(maxWidth: .infinity)
                .padding(.vertical, 10)
            }
            .buttonStyle(.borderedProminent)
            .tint(store.isDesktopMode ? .blue : Color(hex: 0x10B981))

            HStack(spacing: 10) {
                Button {
                    Task {
                        await store.reconnectDesktop(forceRestartTunnel: true)
                        await store.refreshDesktopCatalogs()
                        await store.refreshDesktopProviders()
                    }
                } label: {
                    Label(
                        store.isRefreshingDesktopSessions
                            ? store.t("同步中…")
                            : (store.desktopEventsConnected ? store.t("同步桌面会话") : store.t("重连并同步")),
                        systemImage: "arrow.triangle.2.circlepath"
                    )
                    .font(.subheadline.weight(.semibold))
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 10)
                }
                .buttonStyle(.bordered)
                .disabled(store.isRefreshingDesktopSessions)

                Button(role: .destructive) {
                    store.disconnectDesktop()
                } label: {
                    Text(store.t("断开连接"))
                        .font(.subheadline.weight(.semibold))
                        .padding(.horizontal, 14)
                        .padding(.vertical, 10)
                }
                .buttonStyle(.bordered)
            }

            if !store.visibleRemoteSessions.isEmpty {
                Divider()
                Text(store.t("电脑端最近会话（点击直接进入）"))
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(.secondary)
                ForEach(store.visibleRemoteSessions.prefix(8)) { session in
                    Button {
                        store.openRemoteSession(session)
                        dismiss()
                    } label: {
                        HStack {
                            Image(systemName: "bubble.left.and.text.bubble.right")
                                .foregroundStyle(.secondary)
                            VStack(alignment: .leading, spacing: 1) {
                                Text(session.title)
                                    .font(.subheadline)
                                    .foregroundStyle(.primary)
                                    .lineLimit(1)
                                if let ws = session.workspaceTitle, !ws.isEmpty {
                                    Text(ws)
                                        .font(.caption2)
                                        .foregroundStyle(.tertiary)
                                        .lineLimit(1)
                                }
                            }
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
                Text(store.t("粘贴配对链接或密钥"))
                    .font(.headline)
                Spacer()
                Button {
                    showQRScanner = true
                } label: {
                    Label(store.t("扫码配对"), systemImage: "qrcode.viewfinder")
                        .font(.caption.weight(.semibold))
                }
                .buttonStyle(.bordered)
                .controlSize(.small)
            }

            TextField(store.t("设备名称（显示在电脑端设备列表）"), text: $deviceNameInput)
                .font(.callout)
                .padding(11)
                .background(RoundedRectangle(cornerRadius: 12).fill(Color.primary.opacity(0.05)))

            TextField(store.t("https://192.168.x.x:port/mobile-access/pair#... 或 dsh2.xxx"), text: $pairingInput, axis: .vertical)
                .lineLimit(2...4)
                .font(.callout.monospaced())
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
                .padding(12)
                .background(RoundedRectangle(cornerRadius: 12).fill(Color.primary.opacity(0.05)))

            if DesktopPairingParser.needsOrigin(pairingInput) {
                TextField(store.t("电脑网关地址（如 https://192.168.1.20:8443）"), text: $originInput)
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
                    Text(isPairing ? store.t("正在验证 CA 指纹并配对…") : store.t("立即配对连接"))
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
            if store.desktopSyncError == nil {
                dismiss()
            }
        } catch {
            errorMessage = error.localizedDescription
        }
    }
}

/// Refined Apple Liquid Glass interactive `questions` decision card with crisp option rows,
/// collapsible header (so user can inspect messages behind it), custom free-text reply, and clean CTA.
struct PendingQuestionCard: View {
    let question: PendingQuestion
    let sessionId: String
    @Environment(AppStore.self) private var store
    @Environment(\.colorScheme) private var colorScheme
    @State private var selections: [String: Set<String>] = [:]
    @State private var customTexts: [String: String] = [:]
    @State private var isSubmitting = false
    @State private var isCollapsed = false

    private var hasAnyAnswer: Bool {
        question.questions.contains { prompt in
            let picked = !(selections[prompt.id]?.isEmpty ?? true)
            let typed = !(customTexts[prompt.id]?.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ?? true)
            return picked || typed
        }
    }

    private var headerTitle: String {
        if question.questions.count == 1,
           let firstHeader = question.questions.first?.header.trimmingCharacters(in: .whitespacesAndNewlines),
           !firstHeader.isEmpty {
            return firstHeader
        }
        return store.t("需要你选择")
    }

    var body: some View {
        let dark = colorScheme == .dark
        let accent = Color(dsh: store.activeAccent.seedColor(dark: dark))

        VStack(alignment: .leading, spacing: 0) {
            // Minimal Liquid Glass Header
            HStack(spacing: 10) {
                ZStack {
                    Circle()
                        .fill(accent.opacity(dark ? 0.22 : 0.12))
                        .frame(width: 28, height: 28)
                    Image(systemName: "questionmark.bubble.fill")
                        .font(.system(size: 13.5, weight: .semibold))
                        .foregroundStyle(accent)
                }

                VStack(alignment: .leading, spacing: 1) {
                    Text(headerTitle)
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(.primary)
                        .lineLimit(1)
                    if isCollapsed, let firstQ = question.questions.first?.question {
                        Text(firstQ)
                            .font(.caption)
                            .foregroundStyle(.secondary)
                            .lineLimit(1)
                    }
                }

                Spacer(minLength: 8)

                if question.questions.count > 1 {
                    Text(String(format: store.t("%@ 项"), "\(question.questions.count)"))
                        .font(.caption2.weight(.semibold))
                        .foregroundStyle(.secondary)
                        .padding(.horizontal, 8)
                        .padding(.vertical, 3)
                        .background(Capsule().fill(Color.primary.opacity(dark ? 0.12 : 0.06)))
                }

                Button {
                    #if canImport(UIKit)
                    UIImpactFeedbackGenerator(style: .light).impactOccurred()
                    #endif
                    withAnimation(.spring(response: 0.28, dampingFraction: 0.86)) {
                        isCollapsed.toggle()
                    }
                } label: {
                    Image(systemName: isCollapsed ? "chevron.up" : "chevron.down")
                        .font(.system(size: 12, weight: .semibold))
                        .foregroundStyle(.secondary)
                        .frame(width: 28, height: 28)
                        .background(Circle().fill(Color.primary.opacity(dark ? 0.10 : 0.05)))
                }
                .buttonStyle(.plain)
            }
            .padding(.horizontal, 16)
            .padding(.top, 14)
            .padding(.bottom, isCollapsed ? 14 : 10)

            if !isCollapsed {
                Divider()
                    .opacity(dark ? 0.18 : 0.10)
                    .padding(.horizontal, 16)

                ScrollView {
                    VStack(alignment: .leading, spacing: 14) {
                        ForEach(Array(question.questions.enumerated()), id: \.element.id) { idx, prompt in
                            VStack(alignment: .leading, spacing: 10) {
                                if question.questions.count > 1 && !prompt.header.isEmpty {
                                    Text(prompt.header)
                                        .font(.caption.weight(.semibold))
                                        .foregroundStyle(.secondary)
                                }

                                Text(prompt.question)
                                    .font(.system(size: 15, weight: .semibold))
                                    .foregroundStyle(.primary)
                                    .fixedSize(horizontal: false, vertical: true)
                                    .lineSpacing(2)

                                if !prompt.options.isEmpty {
                                    VStack(spacing: 7) {
                                        ForEach(prompt.options) { opt in
                                            let chosen = selections[prompt.id]?.contains(opt.label) ?? false
                                            Button {
                                                #if canImport(UIKit)
                                                UIImpactFeedbackGenerator(style: .light).impactOccurred()
                                                #endif
                                                withAnimation(.snappy(duration: 0.18)) {
                                                    toggle(promptId: prompt.id, label: opt.label, multi: prompt.multiSelect)
                                                }
                                            } label: {
                                                HStack(alignment: .top, spacing: 11) {
                                                    selectionIndicator(chosen: chosen, multi: prompt.multiSelect, accent: accent, dark: dark)
                                                        .padding(.top, 2)

                                                    VStack(alignment: .leading, spacing: 2.5) {
                                                        Text(opt.label)
                                                            .font(.subheadline.weight(chosen ? .semibold : .medium))
                                                            .foregroundStyle(.primary)
                                                            .multilineTextAlignment(.leading)
                                                            .fixedSize(horizontal: false, vertical: true)
                                                        if let desc = opt.description, !desc.isEmpty {
                                                            Text(desc)
                                                                .font(.caption)
                                                                .foregroundStyle(.secondary)
                                                                .multilineTextAlignment(.leading)
                                                                .fixedSize(horizontal: false, vertical: true)
                                                        }
                                                    }
                                                    Spacer(minLength: 4)
                                                }
                                                .padding(.horizontal, 13)
                                                .padding(.vertical, 10.5)
                                                .background(
                                                    RoundedRectangle(cornerRadius: 15, style: .continuous)
                                                        .fill(
                                                            chosen
                                                                ? accent.opacity(dark ? 0.22 : 0.11)
                                                                : (dark ? Color.white.opacity(0.065) : Color.black.opacity(0.036))
                                                        )
                                                )
                                                .overlay(
                                                    RoundedRectangle(cornerRadius: 15, style: .continuous)
                                                        .strokeBorder(
                                                            chosen
                                                                ? accent.opacity(dark ? 0.72 : 0.52)
                                                                : Color.primary.opacity(dark ? 0.08 : 0.055),
                                                            lineWidth: chosen ? 1.2 : 0.7
                                                        )
                                                )
                                                .contentShape(Rectangle())
                                            }
                                            .buttonStyle(.plain)
                                        }
                                    }
                                }

                                HStack(spacing: 8) {
                                    TextField(store.t("或输入自定义回复…"), text: Binding(
                                        get: { customTexts[prompt.id] ?? "" },
                                        set: { customTexts[prompt.id] = $0 }
                                    ))
                                    .font(.subheadline)
                                    .foregroundStyle(.primary)
                                    .submitLabel(.done)

                                    if !(customTexts[prompt.id]?.isEmpty ?? true) {
                                        Button {
                                            customTexts[prompt.id] = ""
                                        } label: {
                                            Image(systemName: "xmark.circle.fill")
                                                .font(.system(size: 14))
                                                .foregroundStyle(.secondary.opacity(0.75))
                                        }
                                        .buttonStyle(.plain)
                                    }
                                }
                                .padding(.horizontal, 13)
                                .padding(.vertical, 10)
                                .background(
                                    RoundedRectangle(cornerRadius: 14, style: .continuous)
                                        .fill(dark ? Color.white.opacity(0.07) : Color.black.opacity(0.04))
                                )
                                .overlay(
                                    RoundedRectangle(cornerRadius: 14, style: .continuous)
                                        .strokeBorder(Color.primary.opacity(dark ? 0.10 : 0.07), lineWidth: 0.7)
                                )

                                if idx + 1 < question.questions.count {
                                    Divider().opacity(dark ? 0.16 : 0.08)
                                }
                            }
                        }
                    }
                    .padding(.horizontal, 16)
                    .padding(.vertical, 12)
                }
                .scrollIndicators(.hidden)
                .frame(maxHeight: 330)

                // Sleek Full-Width Action Bar
                Button {
                    #if canImport(UIKit)
                    UIImpactFeedbackGenerator(style: .medium).impactOccurred()
                    #endif
                    Task {
                        isSubmitting = true
                        defer { isSubmitting = false }
                        let items: [UserQuestionAnswerItem] = question.questions.map { p in
                            let sel = Array(selections[p.id] ?? [])
                            let custom = customTexts[p.id]?.trimmingCharacters(in: .whitespacesAndNewlines)
                            return UserQuestionAnswerItem(
                                id: p.id,
                                header: p.header,
                                question: p.question,
                                selected: sel,
                                customText: custom?.isEmpty == true ? nil : custom
                            )
                        }
                        await store.submitQuestionAnswer(sessionId: sessionId, questionId: question.id, items: items)
                    }
                } label: {
                    HStack(spacing: 7) {
                        if isSubmitting {
                            ProgressView()
                                .controlSize(.small)
                                .tint(.white)
                        } else {
                            Image(systemName: "arrow.up.circle.fill")
                                .font(.system(size: 15, weight: .semibold))
                        }
                        Text(store.t("发送回复"))
                            .font(.subheadline.weight(.semibold))
                    }
                    .foregroundStyle(hasAnyAnswer ? .white : .secondary)
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 11.5)
                    .background(
                        Capsule()
                            .fill(
                                hasAnyAnswer
                                    ? accent
                                    : (dark ? Color.white.opacity(0.10) : Color.black.opacity(0.065))
                            )
                    )
                }
                .buttonStyle(.plain)
                .disabled(isSubmitting || !hasAnyAnswer)
                .padding(.horizontal, 16)
                .padding(.bottom, 14)
                .padding(.top, 2)
            }
        }
        .background(
            RoundedRectangle(cornerRadius: 24, style: .continuous)
                .fill(.regularMaterial)
                .opacity(dark ? 0.68 : 0.80)
        )
        .dshGlassCard(cornerRadius: 24, spec: DswGlassTokens.floating, theme: store.visualTheme, intensity: .frosted)
    }

    @ViewBuilder
    private func selectionIndicator(chosen: Bool, multi: Bool, accent: Color, dark: Bool) -> some View {
        if multi {
            ZStack {
                RoundedRectangle(cornerRadius: 5.5, style: .continuous)
                    .fill(chosen ? accent : Color.clear)
                    .frame(width: 19, height: 19)
                RoundedRectangle(cornerRadius: 5.5, style: .continuous)
                    .strokeBorder(chosen ? accent : Color.primary.opacity(dark ? 0.30 : 0.24), lineWidth: 1.4)
                    .frame(width: 19, height: 19)
                if chosen {
                    Image(systemName: "checkmark")
                        .font(.system(size: 10.5, weight: .bold))
                        .foregroundStyle(.white)
                }
            }
        } else {
            ZStack {
                Circle()
                    .fill(chosen ? accent : Color.clear)
                    .frame(width: 19, height: 19)
                Circle()
                    .strokeBorder(chosen ? accent : Color.primary.opacity(dark ? 0.30 : 0.24), lineWidth: 1.4)
                    .frame(width: 19, height: 19)
                if chosen {
                    Image(systemName: "checkmark")
                        .font(.system(size: 10, weight: .bold))
                        .foregroundStyle(.white)
                }
            }
        }
    }

    private func toggle(promptId: String, label: String, multi: Bool) {
        var cur = selections[promptId] ?? []
        if multi {
            if cur.contains(label) { cur.remove(label) } else { cur.insert(label) }
        } else {
            cur = [label]
        }
        selections[promptId] = cur
    }
}

/// Interactive desktop tool approval card with pure Apple Liquid Glass styling and high-risk double confirmation.
struct PendingApprovalCard: View {
    let approval: PendingApproval
    let sessionId: String
    @Environment(AppStore.self) private var store
    @Environment(\.colorScheme) private var colorScheme
    @State private var confirmHighRisk = false

    var body: some View {
        let dark = colorScheme == .dark
        let accent = Color(dsh: store.activeAccent.seedColor(dark: dark))
        let badgeTint: Color = approval.isHighRisk ? .red : accent

        VStack(alignment: .leading, spacing: 12) {
            HStack(spacing: 10) {
                ZStack {
                    Circle()
                        .fill(badgeTint.opacity(dark ? 0.22 : 0.12))
                        .frame(width: 30, height: 30)
                    Image(systemName: approval.isHighRisk ? "exclamationmark.shield.fill" : "checkmark.shield.fill")
                        .font(.system(size: 14, weight: .semibold))
                        .foregroundStyle(badgeTint)
                }

                VStack(alignment: .leading, spacing: 1.5) {
                    Text(store.t("电脑端请求授权"))
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(.primary)
                    Text(approval.toolName)
                        .font(.caption.monospaced())
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                }

                Spacer(minLength: 6)

                if approval.isHighRisk {
                    Text(store.t("高危"))
                        .font(.caption2.weight(.semibold))
                        .foregroundStyle(.red)
                        .padding(.horizontal, 8)
                        .padding(.vertical, 3)
                        .background(Capsule().fill(Color.red.opacity(dark ? 0.22 : 0.12)))
                }
            }

            if !approval.summary.isEmpty {
                Text(approval.summary)
                    .font(.subheadline)
                    .foregroundStyle(.primary.opacity(0.88))
                    .fixedSize(horizontal: false, vertical: true)
            }

            if let preview = approval.commandPreview, !preview.isEmpty {
                Text(preview)
                    .font(.caption.monospaced())
                    .foregroundStyle(.primary.opacity(0.84))
                    .lineLimit(5)
                    .padding(.horizontal, 12)
                    .padding(.vertical, 9)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .background(
                        RoundedRectangle(cornerRadius: 13, style: .continuous)
                            .fill(dark ? Color.white.opacity(0.065) : Color.black.opacity(0.04))
                    )
                    .overlay(
                        RoundedRectangle(cornerRadius: 13, style: .continuous)
                            .strokeBorder(Color.primary.opacity(dark ? 0.08 : 0.06), lineWidth: 0.7)
                    )
            }

            HStack(spacing: 10) {
                Button {
                    #if canImport(UIKit)
                    UIImpactFeedbackGenerator(style: .light).impactOccurred()
                    #endif
                    Task { await store.submitApproval(sessionId: sessionId, approvalId: approval.id, allowOnce: false) }
                } label: {
                    Text(store.t("拒绝"))
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(approval.isHighRisk ? .red : .primary)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 10.5)
                        .background(
                            Capsule()
                                .fill(dark ? Color.white.opacity(0.10) : Color.black.opacity(0.06))
                        )
                }
                .buttonStyle(.plain)

                Button {
                    #if canImport(UIKit)
                    UIImpactFeedbackGenerator(style: .medium).impactOccurred()
                    #endif
                    if approval.isHighRisk {
                        confirmHighRisk = true
                    } else {
                        Task { await store.submitApproval(sessionId: sessionId, approvalId: approval.id, allowOnce: true) }
                    }
                } label: {
                    Text(store.t("允许本次"))
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(.white)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 10.5)
                        .background(Capsule().fill(badgeTint))
                }
                .buttonStyle(.plain)
            }
        }
        .padding(16)
        .background(
            RoundedRectangle(cornerRadius: 24, style: .continuous)
                .fill(.regularMaterial)
                .opacity(dark ? 0.68 : 0.80)
        )
        .dshGlassCard(cornerRadius: 24, spec: DswGlassTokens.floating, theme: store.visualTheme, intensity: .frosted)
        .alert(store.t("确认执行高危操作？"), isPresented: $confirmHighRisk) {
            Button(store.t("取消"), role: .cancel) {}
            Button(store.t("确认允许"), role: .destructive) {
                Task { await store.submitApproval(sessionId: sessionId, approvalId: approval.id, allowOnce: true) }
            }
        } message: {
            Text("\(approval.toolName)：\(approval.summary)")
        }
    }
}

/// Interactive LOCAL iOS tool/file authorization card suspended by `AppStore.requestLocalToolApproval`,
/// styled in luminous neutral Apple Liquid Glass with explicit workspace & file target badge.
struct LocalToolApprovalCard: View {
    let request: LocalToolApprovalRequest
    @Environment(AppStore.self) private var store
    @Environment(\.colorScheme) private var colorScheme

    private var iconName: String {
        switch request.kind {
        case .createFile: return "doc.badge.plus"
        case .modifyFile: return "pencil.line"
        case .deleteFile: return "trash.fill"
        case .createOfficeDocument: return "doc.richtext.fill"
        case .saveMedia: return "photo.badge.plus"
        case .network: return "globe"
        case .systemAction: return "iphone.gen3.radiowaves.left.and.right"
        case .other: return "checkmark.shield.fill"
        }
    }

    var body: some View {
        let dark = colorScheme == .dark
        let accent = Color(dsh: store.activeAccent.seedColor(dark: dark))
        let badgeTint: Color = request.isHighRisk ? .red : accent

        VStack(alignment: .leading, spacing: 12) {
            HStack(spacing: 10) {
                ZStack {
                    Circle()
                        .fill(badgeTint.opacity(dark ? 0.22 : 0.12))
                        .frame(width: 30, height: 30)
                    Image(systemName: iconName)
                        .font(.system(size: 14, weight: .semibold))
                        .foregroundStyle(badgeTint)
                }

                VStack(alignment: .leading, spacing: 1.5) {
                    Text(request.title)
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(.primary)
                        .lineLimit(1)
                    Text(store.permissionMode == .readOnly ? store.t("只读模式 · 需你授权后继续")
                         : store.permissionMode == .auto ? store.t("高风险操作 · 需你授权后继续")
                         : store.t("询问模式 · 需你授权后继续"))
                        .font(.caption2)
                        .foregroundStyle(store.permissionMode == .readOnly ? Color.orange : .secondary)
                }

                Spacer(minLength: 6)

                if request.isHighRisk {
                    Text(store.t("高危"))
                        .font(.caption2.weight(.semibold))
                        .foregroundStyle(.red)
                        .padding(.horizontal, 8)
                        .padding(.vertical, 3)
                        .background(Capsule().fill(Color.red.opacity(dark ? 0.22 : 0.12)))
                }
            }

            if request.workspaceName != nil || request.targetPath != nil {
                HStack(spacing: 6) {
                    Image(systemName: "folder.fill")
                        .font(.system(size: 11.5, weight: .medium))
                        .foregroundStyle(accent)
                    if let ws = request.workspaceName, !ws.isEmpty {
                        Text(ws)
                            .font(.caption.weight(.semibold))
                            .foregroundStyle(.primary)
                            .lineLimit(1)
                    }
                    if let target = request.targetPath, !target.isEmpty {
                        if request.workspaceName != nil {
                            Text("/")
                                .font(.caption)
                                .foregroundStyle(.tertiary)
                        }
                        Text(target)
                            .font(.caption.monospaced())
                            .foregroundStyle(.primary.opacity(0.88))
                            .lineLimit(1)
                            .truncationMode(.middle)
                    }
                    Spacer(minLength: 0)
                }
                .padding(.horizontal, 11)
                .padding(.vertical, 7.5)
                .background(
                    RoundedRectangle(cornerRadius: 12, style: .continuous)
                        .fill(dark ? Color.white.opacity(0.07) : Color.black.opacity(0.04))
                )
            }

            Text(request.summary)
                .font(.caption)
                .foregroundStyle(.secondary)
                .fixedSize(horizontal: false, vertical: true)

            if !request.detail.isEmpty {
                Text(request.detail)
                    .font(.caption.monospaced())
                    .foregroundStyle(.primary.opacity(0.84))
                    .lineLimit(4)
                    .padding(.horizontal, 11)
                    .padding(.vertical, 8.5)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .background(
                        RoundedRectangle(cornerRadius: 12, style: .continuous)
                            .fill(dark ? Color.white.opacity(0.06) : Color.black.opacity(0.036))
                    )
                    .overlay(
                        RoundedRectangle(cornerRadius: 12, style: .continuous)
                            .strokeBorder(Color.primary.opacity(dark ? 0.08 : 0.055), lineWidth: 0.7)
                    )
            }

            HStack(spacing: 10) {
                Button {
                    #if canImport(UIKit)
                    UIImpactFeedbackGenerator(style: .light).impactOccurred()
                    #endif
                    store.resolveLocalApproval(approved: false)
                } label: {
                    Text(store.t("拒绝"))
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(request.isHighRisk ? .red : .primary)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 10.5)
                        .background(
                            Capsule()
                                .fill(dark ? Color.white.opacity(0.10) : Color.black.opacity(0.06))
                        )
                }
                .buttonStyle(.plain)

                Button {
                    #if canImport(UIKit)
                    UIImpactFeedbackGenerator(style: .medium).impactOccurred()
                    #endif
                    store.resolveLocalApproval(approved: true)
                } label: {
                    Text(store.t("允许本次"))
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(.white)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 10.5)
                        .background(Capsule().fill(badgeTint))
                }
                .buttonStyle(.plain)
            }

            if (store.permissionMode == .readOnly || store.permissionMode == .ask) && !request.isHighRisk {
                Button {
                    #if canImport(UIKit)
                    UIImpactFeedbackGenerator(style: .medium).impactOccurred()
                    #endif
                    store.setPermissionMode(.auto)
                    store.resolveLocalApproval(approved: true)
                } label: {
                    HStack(spacing: 6) {
                        Image(systemName: "checkmark.shield.fill")
                            .font(.system(size: 12, weight: .semibold))
                        Text(store.t("允许并切为自动"))
                            .font(.caption.weight(.semibold))
                    }
                    .foregroundStyle(accent)
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 8.5)
                    .background(
                        Capsule()
                            .fill(accent.opacity(dark ? 0.16 : 0.10))
                    )
                }
                .buttonStyle(.plain)
            }
        }
        .padding(16)
        .background(
            RoundedRectangle(cornerRadius: 24, style: .continuous)
                .fill(.regularMaterial)
                .opacity(dark ? 0.68 : 0.80)
        )
        .dshGlassCard(cornerRadius: 24, spec: DswGlassTokens.floating, theme: store.visualTheme, intensity: .frosted)
    }
}
