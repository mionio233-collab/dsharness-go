import DSHarnessCore
import PhotosUI
import SwiftUI
#if canImport(UIKit)
import UIKit
#endif

/// Full Android-parity Account & Same-Account Relay Computers screen:
/// - Login / Register / Reset Password (`purpose: "reset"`) with eye toggle, confirm-password validation & 60s resend countdown
/// - Real Avatar upload (`PhotosPicker`), Profile edit (nickname/bio), Device list + Remove device
/// - QR scan to approve Desktop Account Login (`/auth/qr/preview` & `/confirm`)
/// - Real Same-Account Relay connection with Safety Code confirmation!
struct AccountView: View {
    @Environment(AppStore.self) private var store
    @Environment(\.colorScheme) private var colorScheme
    @State private var authMode = 0 // 0=Login, 1=Register, 2=Reset
    @State private var accountInput = ""
    @State private var usernameInput = ""
    @State private var emailInput = ""
    @State private var passwordInput = ""
    @State private var confirmPasswordInput = ""
    @State private var showPassword = false
    @State private var codeInput = ""
    @State private var challengeId = ""
    @State private var resendCountdown = 0
    @State private var statusMessage: String?
    @State private var isBusy = false

    @State private var showQRScanner = false
    @State private var qrPreview: AccountQRLoginPreview?
    @State private var pendingConnectDevice: AccountDevice?
    @State private var pendingRemoveDevice: AccountDevice?
    @State private var showProfileEditor = false
    @State private var editNickname = ""
    @State private var editBio = ""
    @State private var avatarPickerItem: PhotosPickerItem?
    @State private var showDeleteAccountSheet = false
    @State private var deletePasswordInput = ""
    @State private var deleteStatusMessage: String?
    @Environment(\.openURL) private var openURL

    var body: some View {
        let dark = colorScheme == .dark
        let accentColor = Color(dsh: store.resolvedAccent(dark: dark).seedColor(dark: dark))

        ZStack {
            DshAuroraBackdrop(theme: store.visualTheme, accent: store.resolvedAccent(dark: dark), pluginBackground: store.activePluginBackground)

            ScrollView {
                VStack(spacing: 18) {
                    VStack(spacing: 8) {
                        Image("BrandLogo")
                            .resizable()
                            .scaledToFit()
                            .frame(width: 48, height: 48)
                            .foregroundStyle(.white)
                            .padding(12)
                            .background(RoundedRectangle(cornerRadius: 18, style: .continuous).fill(accentColor))
                        Text("DSHarness Go 账号")
                            .font(.title3.weight(.bold))
                        Text("登录后可跨网络同账号中继连接电脑端 DeepSeek Harness，并支持扫码批准桌面登录。")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                            .multilineTextAlignment(.center)
                    }
                    .padding(.top, 8)

                    if let cred = store.accountCredential {
                        signedInSection(cred, accentColor: accentColor)
                    } else {
                        Picker("", selection: $authMode) {
                            Text("登录").tag(0)
                            Text("注册").tag(1)
                            Text("找回密码").tag(2)
                        }
                        .pickerStyle(.segmented)
                        .onChange(of: authMode) { _, _ in
                            statusMessage = nil
                            confirmPasswordInput = ""
                        }

                        authFormCard(accentColor: accentColor)
                    }
                }
                .padding(18)
            }
        }
        .navigationTitle("账号与我的电脑")
        .navigationBarTitleDisplayMode(.inline)
        .task {
            if store.accountCredential != nil {
                await store.refreshAccountDevices()
            }
        }
        .task(id: resendCountdown) {
            guard resendCountdown > 0 else { return }
            try? await Task.sleep(for: .seconds(1))
            if resendCountdown > 0 { resendCountdown -= 1 }
        }
        .sheet(isPresented: $showQRScanner) {
            QRScannerSheet { scanned in
                handleScannedQR(scanned)
            }
        }
        .sheet(item: $qrPreview) { preview in
            qrApprovalSheet(preview, accentColor: accentColor)
        }
        .sheet(isPresented: $showProfileEditor) {
            profileEditorSheet(accentColor: accentColor)
        }
        .sheet(isPresented: $showDeleteAccountSheet) {
            deleteAccountSheet
        }
        .alert("核对安全码并连接电脑", isPresented: Binding(get: { pendingConnectDevice != nil }, set: { if !$0 { pendingConnectDevice = nil } })) {
            Button("取消", role: .cancel) { pendingConnectDevice = nil }
            Button("确认连接") {
                if let dev = pendingConnectDevice {
                    pendingConnectDevice = nil
                    Task {
                        isBusy = true
                        defer { isBusy = false }
                        do {
                            try await store.connectAccountRelayComputer(dev)
                        } catch {
                            statusMessage = "中继连接失败：\(error.localizedDescription)"
                            store.showToast(statusMessage!)
                        }
                    }
                }
            }
        } message: {
            if let dev = pendingConnectDevice {
                Text("设备：\(dev.name)\n安全码：\(dev.remote?.safetyCode ?? "待验证")\n\n请确认与电脑端「DSHarness Go 互联插件」显示的安全码一致。")
            }
        }
        .alert("移除登录设备", isPresented: Binding(get: { pendingRemoveDevice != nil }, set: { if !$0 { pendingRemoveDevice = nil } })) {
            Button("取消", role: .cancel) { pendingRemoveDevice = nil }
            Button("移除", role: .destructive) {
                if let dev = pendingRemoveDevice {
                    pendingRemoveDevice = nil
                    Task { await store.removeAccountDevice(dev.id) }
                }
            }
        } message: {
            if let dev = pendingRemoveDevice {
                Text("确定要从账号设备列表中移除「\(dev.name)」吗？")
            }
        }
        .onChange(of: avatarPickerItem) { _, item in
            guard let item else { return }
            Task {
                if let data = try? await item.loadTransferable(type: Data.self) {
                    #if canImport(UIKit)
                    let jpeg = UIImage(data: data)?.jpegData(compressionQuality: 0.78) ?? data
                    try? await store.uploadAccountAvatar(jpegData: jpeg)
                    #endif
                }
            }
        }
    }

    private func authFormCard(accentColor: Color) -> some View {
        VStack(spacing: 12) {
            if authMode == 0 {
                glassTextField("用户名或邮箱", text: $accountInput)
                glassPasswordField("密码", text: $passwordInput)
            } else if authMode == 1 {
                glassTextField("用户名（字母/数字）", text: $usernameInput)
                glassTextField("邮箱地址", text: $emailInput)
                verificationRow(purpose: "register", accentColor: accentColor)
                glassPasswordField("设置密码（至少 8 位）", text: $passwordInput)
                glassPasswordField("确认密码", text: $confirmPasswordInput)
            } else {
                glassTextField("注册邮箱", text: $emailInput)
                // Fixed: exact protocol purpose string matching Android AccountScreen.kt ("reset")
                verificationRow(purpose: "reset", accentColor: accentColor)
                glassPasswordField("新密码（至少 8 位）", text: $passwordInput)
                glassPasswordField("确认新密码", text: $confirmPasswordInput)
            }

            if let statusMessage {
                Text(statusMessage)
                    .font(.caption)
                    .foregroundStyle(.orange)
                    .frame(maxWidth: .infinity, alignment: .leading)
            }

            Button {
                Task { await submitAuth() }
            } label: {
                HStack {
                    if isBusy { ProgressView().tint(.white) }
                    Text(authMode == 0 ? "登录账号" : (authMode == 1 ? "完成注册" : "重置密码"))
                        .font(.headline)
                }
                .foregroundStyle(.white)
                .frame(maxWidth: .infinity)
                .padding(.vertical, 13)
                .background(Capsule().fill(accentColor))
            }
            .disabled(isBusy)
        }
        .padding(16)
        .dshGlassCard(cornerRadius: 22, theme: store.visualTheme, intensity: store.glassIntensity)
    }

    @ViewBuilder
    private func verificationRow(purpose: String, accentColor: Color) -> some View {
        HStack(spacing: 8) {
            glassTextField("邮箱验证码", text: $codeInput)
            Button(resendCountdown > 0 ? "\(resendCountdown)s" : "发送验证码") {
                Task {
                    isBusy = true
                    defer { isBusy = false }
                    do {
                        let ch = try await store.accountClient.sendVerificationCode(serverUrl: AccountClient.defaultServer, email: emailInput, purpose: purpose)
                        challengeId = ch.challengeId
                        resendCountdown = max(60, ch.retryAfter)
                        statusMessage = "验证码已发送至 \(emailInput)"
                    } catch {
                        statusMessage = error.localizedDescription
                    }
                }
            }
            .buttonStyle(.borderedProminent)
            .tint(accentColor)
            .controlSize(.small)
            .disabled(emailInput.isEmpty || isBusy || resendCountdown > 0)
        }
    }

    @ViewBuilder
    private func signedInSection(_ cred: AccountCredential, accentColor: Color) -> some View {
        let avatarData = store.accountAvatarData
        VStack(alignment: .leading, spacing: 14) {
            HStack(spacing: 14) {
                PhotosPicker(selection: $avatarPickerItem, matching: .images) {
                    ZStack(alignment: .bottomTrailing) {
                        #if canImport(UIKit)
                        if let data = avatarData, let img = UIImage(data: data) {
                            Image(uiImage: img)
                                .resizable()
                                .scaledToFill()
                                .frame(width: 56, height: 56)
                                .clipShape(Circle())
                        } else {
                            Circle()
                                .fill(accentColor.opacity(0.18))
                                .frame(width: 56, height: 56)
                                .overlay(
                                    Text(String((cred.user?.nickname ?? cred.username).prefix(1)).uppercased())
                                        .font(.title2.weight(.bold))
                                        .foregroundStyle(accentColor)
                                )
                        }
                        #endif
                        Image(systemName: "camera.circle.fill")
                            .font(.caption)
                            .foregroundStyle(.white, accentColor)
                    }
                }
                VStack(alignment: .leading, spacing: 3) {
                    Text(cred.user?.nickname ?? cred.username)
                        .font(.headline)
                    Text("@\(cred.username) · \(cred.user?.email ?? "")")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                    if let bio = cred.user?.bio, !bio.isEmpty {
                        Text(bio).font(.caption2).foregroundStyle(.tertiary).lineLimit(2)
                    }
                }
                Spacer()
                Button {
                    editNickname = cred.user?.nickname ?? cred.username
                    editBio = cred.user?.bio ?? ""
                    showProfileEditor = true
                } label: {
                    Image(systemName: "pencil.circle.fill")
                        .font(.title3)
                        .foregroundStyle(accentColor)
                }
            }

            HStack(spacing: 8) {
                Button {
                    showQRScanner = true
                } label: {
                    Label("扫码批准电脑登录", systemImage: "qrcode.viewfinder")
                        .font(.caption.weight(.semibold))
                }
                .buttonStyle(.borderedProminent)
                .tint(accentColor)
                .controlSize(.small)

                Button {
                    Task { await store.refreshAccountDevices() }
                } label: {
                    Image(systemName: "arrow.clockwise")
                }
                .buttonStyle(.bordered)
                .controlSize(.small)

                Spacer()

                Button("退出", role: .destructive) {
                    Task { await store.logoutAccount() }
                }
                .buttonStyle(.bordered)
                .controlSize(.small)
            }
        }
        .padding(16)
        .dshGlassCard(cornerRadius: 22, theme: store.visualTheme, intensity: store.glassIntensity)

        if let statusMessage {
            Text(statusMessage)
                .font(.caption)
                .foregroundStyle(.orange)
                .frame(maxWidth: .infinity, alignment: .leading)
        }

        // My Computers (Same-Account Relay + Device Management)
        VStack(alignment: .leading, spacing: 10) {
            Text("我的电脑与已登录设备（同账号中继）")
                .font(.footnote.weight(.semibold))
                .foregroundStyle(.secondary)
            if store.accountDevices.isEmpty {
                Text("暂未发现已登录同一账号的电脑端 DeepSeek Harness。请在电脑端登录同一账号并开启「移动访问」。")
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .padding(14)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .dshGlassCard(cornerRadius: 18, theme: store.visualTheme, intensity: store.glassIntensity)
            } else {
                ForEach(store.accountDevices) { dev in
                    HStack(spacing: 12) {
                        Image(systemName: dev.isComputer ? "desktopcomputer" : "iphone")
                            .font(.title3)
                            .foregroundStyle(dev.online ? .green : .secondary)
                        VStack(alignment: .leading, spacing: 2) {
                            Text(dev.name)
                                .font(.subheadline.weight(.semibold))
                            Text("\(dev.platform) · \(dev.online ? "在线" : "离线")")
                                .font(.caption)
                                .foregroundStyle(dev.online ? .green : .secondary)
                            if let code = dev.remote?.safetyCode {
                                Text("安全码：\(code)")
                                    .font(.caption2.monospaced())
                                    .foregroundStyle(.tertiary)
                            }
                        }
                        Spacer()
                        if dev.isComputer, dev.online, dev.remote != nil {
                            Button("连接") {
                                pendingConnectDevice = dev
                            }
                            .buttonStyle(.borderedProminent)
                            .tint(accentColor)
                            .controlSize(.small)
                        }
                        if dev.id != cred.deviceId {
                            Button(role: .destructive) {
                                pendingRemoveDevice = dev
                            } label: {
                                Image(systemName: "trash")
                                    .font(.caption)
                            }
                            .buttonStyle(.plain)
                            .foregroundStyle(.red.opacity(0.75))
                        }
                    }
                    .padding(14)
                    .dshGlassCard(cornerRadius: 18, theme: store.visualTheme, intensity: store.glassIntensity)
                }
            }
        }

        // Guideline 5.1.1(v) Account Deletion (required for apps supporting in-app registration)
        VStack(alignment: .leading, spacing: 8) {
            Text("账号安全与数据管理")
                .font(.footnote.weight(.semibold))
                .foregroundStyle(.secondary)
            HStack {
                VStack(alignment: .leading, spacing: 2) {
                    Text("注销 DSHarness Go 账号")
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(.red)
                    Text("永久删除云端账号资料与设备绑定，并清空本机登录凭证（不可恢复）")
                        .font(.caption2)
                        .foregroundStyle(.secondary)
                }
                Spacer()
                Button("注销账号", role: .destructive) {
                    deletePasswordInput = ""
                    deleteStatusMessage = nil
                    showDeleteAccountSheet = true
                }
                .buttonStyle(.bordered)
                .controlSize(.small)
            }
            .padding(14)
            .dshGlassCard(cornerRadius: 18, theme: store.visualTheme, intensity: store.glassIntensity)
        }
    }

    private var deleteAccountSheet: some View {
        NavigationStack {
            Form {
                Section {
                    Text("注销后将立即清除本机 Keychain 中的登录凭证与远程电脑连接，并向账号服务器提交永久删除请求。此操作无法撤销。")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                } header: {
                    Text("危险操作确认")
                }

                Section("输入当前登录密码以确认") {
                    SecureField("当前密码", text: $deletePasswordInput)
                }

                if let msg = deleteStatusMessage {
                    Section {
                        Text(msg).font(.caption).foregroundStyle(.orange)
                    }
                }

                Section {
                    Button(role: .destructive) {
                        Task {
                            isBusy = true
                            defer { isBusy = false }
                            do {
                                let deletedOnServer = try await store.deleteAccount(password: deletePasswordInput)
                                showDeleteAccountSheet = false
                                if deletedOnServer {
                                    store.showToast("账号已永久注销并清除本地凭证")
                                } else {
                                    store.showToast("已清除本机登录数据；如需人工加速彻底销毁云端档案，请联系 contact@xmmgd.top")
                                }
                            } catch {
                                deleteStatusMessage = error.localizedDescription
                            }
                        }
                    } label: {
                        HStack {
                            Spacer()
                            if isBusy { ProgressView().controlSize(.small) }
                            Text("确认永久注销账号").bold()
                            Spacer()
                        }
                    }
                    .disabled(deletePasswordInput.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || isBusy)

                    Button("通过邮件联系隐私支持（contact@xmmgd.top）") {
                        if let url = URL(string: "mailto:contact@xmmgd.top?subject=DSHarness%20Go%20Account%20Deletion") {
                            openURL(url)
                        }
                    }
                    .font(.footnote)
                }
            }
            .navigationTitle("注销账号")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    Button("取消") { showDeleteAccountSheet = false }
                }
            }
        }
        .presentationDetents([.medium, .large])
    }

    private func qrApprovalSheet(_ preview: AccountQRLoginPreview, accentColor: Color) -> some View {
        NavigationStack {
            VStack(spacing: 18) {
                Image(systemName: "desktopcomputer.and.arrow.down")
                    .font(.system(size: 46))
                    .foregroundStyle(accentColor)
                Text("确认批准电脑端登录？")
                    .font(.title3.weight(.bold))
                VStack(spacing: 6) {
                    Text("设备：\(preview.deviceName) (\(preview.platform))").font(.subheadline)
                    Text("确认码：\(preview.confirmCode)")
                        .font(.title2.monospaced().weight(.bold))
                        .foregroundStyle(accentColor)
                        .padding(.horizontal, 16)
                        .padding(.vertical, 8)
                        .background(Capsule().fill(accentColor.opacity(0.14)))
                }
                Button {
                    Task {
                        guard let cred = store.accountCredential else { return }
                        do {
                            _ = try await store.accountClient.confirmQRLogin(credential: cred, qrToken: preview.token)
                            store.showToast("已批准电脑端登录")
                            qrPreview = nil
                            await store.refreshAccountDevices()
                        } catch {
                            store.showToast("批准失败：\(error.localizedDescription)")
                        }
                    }
                } label: {
                    Text("批准登录")
                        .font(.headline)
                        .foregroundStyle(.white)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 13)
                        .background(Capsule().fill(accentColor))
                }
                .padding(.horizontal, 24)
            }
            .padding(24)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) { Button("取消") { qrPreview = nil } }
            }
        }
        .presentationDetents([.medium])
    }

    private func profileEditorSheet(accentColor: Color) -> some View {
        NavigationStack {
            Form {
                Section("个人资料") {
                    TextField("昵称", text: $editNickname)
                    TextField("个人简介", text: $editBio, axis: .vertical).lineLimit(2...4)
                }
            }
            .navigationTitle("编辑资料")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) { Button("取消") { showProfileEditor = false } }
                ToolbarItem(placement: .topBarTrailing) {
                    Button("保存") {
                        Task {
                            try? await store.updateAccountProfile(nickname: editNickname, bio: editBio)
                            showProfileEditor = false
                        }
                    }
                    .bold()
                }
            }
        }
        .presentationDetents([.medium])
    }

    private func handleScannedQR(_ scanned: String) {
        guard let cred = store.accountCredential else { return }
        guard let token = AccountClient.extractQRLoginToken(from: scanned) else {
            store.showToast("未识别到有效的账号登录二维码")
            return
        }
        Task {
            do {
                let res = try await store.accountClient.previewQRLogin(credential: cred, qrToken: token)
                qrPreview = res.preview
            } catch {
                store.showToast("解析登录二维码失败：\(error.localizedDescription)")
            }
        }
    }

    private func glassTextField(_ placeholder: String, text: Binding<String>) -> some View {
        TextField(placeholder, text: text)
            .textInputAutocapitalization(.never)
            .autocorrectionDisabled()
            .padding(.horizontal, 14)
            .padding(.vertical, 12)
            .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(Color.primary.opacity(0.06)))
    }

    private func glassPasswordField(_ placeholder: String, text: Binding<String>) -> some View {
        HStack {
            Group {
                if showPassword {
                    TextField(placeholder, text: text)
                } else {
                    SecureField(placeholder, text: text)
                }
            }
            .textInputAutocapitalization(.never)
            .autocorrectionDisabled()
            Button {
                showPassword.toggle()
            } label: {
                Image(systemName: showPassword ? "eye.slash" : "eye")
                    .foregroundStyle(.secondary)
            }
            .buttonStyle(.plain)
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 12)
        .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(Color.primary.opacity(0.06)))
    }

    private func submitAuth() async {
        statusMessage = nil
        if authMode != 0 {
            if passwordInput.count < 8 {
                statusMessage = "密码长度至少需要 8 位"
                return
            }
            if passwordInput != confirmPasswordInput {
                statusMessage = "两次输入的密码不一致"
                return
            }
        }
        isBusy = true
        defer { isBusy = false }
        do {
            if authMode == 0 {
                try await store.loginAccount(serverUrl: AccountClient.defaultServer, account: accountInput, password: passwordInput)
            } else if authMode == 1 {
                let proof = try await store.accountClient.verifyCode(serverUrl: AccountClient.defaultServer, challengeId: challengeId, code: codeInput)
                try await store.registerAccount(serverUrl: AccountClient.defaultServer, username: usernameInput, email: emailInput, password: passwordInput, nickname: usernameInput, proof: proof.proof)
            } else {
                let proof = try await store.accountClient.verifyCode(serverUrl: AccountClient.defaultServer, challengeId: challengeId, code: codeInput)
                try await store.accountClient.resetPassword(serverUrl: AccountClient.defaultServer, email: emailInput, password: passwordInput, proof: proof.proof)
                statusMessage = "密码已重置，请切换回「登录」进入。"
                authMode = 0
            }
        } catch {
            statusMessage = error.localizedDescription
        }
    }
}
