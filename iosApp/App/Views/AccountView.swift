import DSHarnessCore
import PhotosUI
import SwiftUI
#if canImport(UIKit)
import UIKit
#endif

/// Full Android-parity Account & Same-Account Relay Computers screen:
/// - Signed-out auth screens match Android `AccountAuthUi.kt` 1:1:
///   - Floating circular frosted Back button (`←`) + subtle top-right mode label (`登录` / `注册` / `重置密码`)
///   - Left-aligned `BrandLogo` + `DSHarness` + `[GO]` badge lockup
///   - Bold `欢迎回来` headline + `使用 DSHarness Go，随时随地继续对话。` tagline
///   - Clean white bordered rounded-14pt fields with `忘记密码` inline header action & eye visibility toggle
///   - Vibrant glowing sky-cyan `登录 →` primary button + `还没有账号？ 注册账户` + `💻 登录后，可用手机扫码登录电脑` footer
/// - Signed-in account dashboard: Avatar upload, profile edit, QR scan to approve desktop login, online relay computers, device list, account deletion
struct AccountView: View {
    @Environment(AppStore.self) private var store
    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.dismiss) private var dismiss
    @State private var authMode = 0 // 0=Login, 1=Register, 2=Reset
    @State private var accountInput = ""
    @State private var usernameInput = ""
    @State private var emailInput = ""
    @State private var passwordInput = ""
    @State private var confirmPasswordInput = ""
    @State private var showPassword = false
    @State private var showConfirmPassword = false
    @State private var codeInput = ""
    @State private var challengeId = ""
    @State private var verifiedProof: RegistrationProof?
    @State private var resendCountdown = 0
    @State private var statusMessage: String?
    @State private var statusIsError = false
    @State private var submittedValidation = false
    @State private var isBusy = false
    @FocusState private var focusedField: AuthFieldFocus?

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

    private enum AuthFieldFocus: Hashable {
        case account, email, code, username, password, confirmPassword
    }

    var body: some View {
        let dark = colorScheme == .dark
        let accentColor = Color(dsh: store.resolvedAccent(dark: dark).seedColor(dark: dark))
        let isSignedOut = !store.hasUsableAccountSession

        ZStack {
            if isSignedOut {
                authAmbientBackdrop(dark: dark)
            } else {
                DshAuroraBackdrop(theme: store.visualTheme, accent: store.resolvedAccent(dark: dark), pluginBackground: store.activePluginBackground)
            }

            if store.hasUsableAccountSession, let cred = store.accountCredential {
                ScrollView {
                    VStack(spacing: 18) {
                        signedInSection(cred, accentColor: accentColor)
                    }
                    .padding(18)
                }
            } else {
                signedOutAuthFlow(dark: dark)
            }
        }
        .navigationTitle(isSignedOut ? "" : store.t("账号与我的电脑"))
        .navigationBarTitleDisplayMode(.inline)
        .toolbar(isSignedOut ? .hidden : .visible, for: .navigationBar)
        .task {
            if store.hasUsableAccountSession {
                await store.refreshAccountDevices()
            } else if store.accountSessionExpired,
                      accountInput.isEmpty,
                      let hint = store.expiredAccountDisplayHint {
                accountInput = hint.username.isEmpty ? hint.email : hint.username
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
        .alert(store.t("核对安全码并连接电脑"), isPresented: Binding(get: { pendingConnectDevice != nil }, set: { if !$0 { pendingConnectDevice = nil } })) {
            Button(store.t("取消"), role: .cancel) { pendingConnectDevice = nil }
            Button(store.t("确认连接")) {
                if let dev = pendingConnectDevice {
                    pendingConnectDevice = nil
                    Task {
                        isBusy = true
                        defer { isBusy = false }
                        do {
                            try await store.connectAccountRelayComputer(dev)
                        } catch {
                            statusIsError = true
                            statusMessage = String(format: store.t("中继连接失败：%@"), "\(error.localizedDescription)")
                            store.showToast(statusMessage!)
                        }
                    }
                }
            }
        } message: {
            if let dev = pendingConnectDevice {
                Text(String(format: store.t("设备：%@\n安全码：%@\n\n请确认与电脑端「DSHarness Go 互联插件」显示的安全码一致。"), "\(dev.name)", "\(dev.remote?.safetyCode ?? store.t("待验证"))"))
            }
        }
        .alert(store.t("移除登录设备"), isPresented: Binding(get: { pendingRemoveDevice != nil }, set: { if !$0 { pendingRemoveDevice = nil } })) {
            Button(store.t("取消"), role: .cancel) { pendingRemoveDevice = nil }
            Button(store.t("移除"), role: .destructive) {
                if let dev = pendingRemoveDevice {
                    pendingRemoveDevice = nil
                    Task { await store.removeAccountDevice(dev.id) }
                }
            }
        } message: {
            if let dev = pendingRemoveDevice {
                Text(String(format: store.t("确定要从账号设备列表中移除「%@」吗？"), "\(dev.name)"))
            }
        }
        .onChange(of: emailInput) { _, _ in
            if authMode == 1 {
                challengeId = ""
                verifiedProof = nil
                codeInput = ""
                statusMessage = nil
            }
        }
        .onChange(of: avatarPickerItem) { _, item in
            guard let item else { return }
            Task {
                do {
                    guard let data = try await item.loadTransferable(type: Data.self) else { throw CocoaError(.fileReadCorruptFile) }
                    #if canImport(UIKit)
                    let jpeg = UIImage(data: data)?.jpegData(compressionQuality: 0.78) ?? data
                    try await store.uploadAccountAvatar(jpegData: jpeg)
                    #endif
                } catch { store.showToast(error.localizedDescription) }
            }
        }
    }

    // MARK: - Android-Parity Auth Flow (Login / Register / Reset Password)

    private func authAmbientBackdrop(dark: Bool) -> some View {
        ZStack {
            (dark ? Color(hex: 0x070B14) : Color(hex: 0xF8FAFF))
                .ignoresSafeArea()
            RadialGradient(
                colors: dark
                    ? [Color(hex: 0x0EA5E9).opacity(0.18), Color(hex: 0x6366F1).opacity(0.12), .clear]
                    : [Color(hex: 0xC8DCFF).opacity(0.55), Color(hex: 0xE0E7FF).opacity(0.35), .clear],
                center: UnitPoint(x: 0.78, y: 0.92),
                startRadius: 20,
                endRadius: 520
            )
            .ignoresSafeArea()
            RadialGradient(
                colors: dark
                    ? [Color(hex: 0x38BDF8).opacity(0.12), .clear]
                    : [Color(hex: 0xDCEEFF).opacity(0.45), .clear],
                center: UnitPoint(x: 0.16, y: 0.84),
                startRadius: 10,
                endRadius: 420
            )
            .ignoresSafeArea()
        }
    }

    private func signedOutAuthFlow(dark: Bool) -> some View {
        let topBarTitle: String = switch authMode {
        case 1: store.t("注册")
        case 2: store.t("重置密码")
        default: store.t("登录")
        }

        return VStack(spacing: 0) {
            // Custom Top Bar matching Android AccountScreen: circular frosted Back (←) + subtle right title
            HStack {
                Button {
                    focusedField = nil
                    if authMode != 0 {
                        switchAuthMode(0)
                    } else {
                        dismiss()
                    }
                } label: {
                    Image(systemName: "arrow.left")
                        .font(.system(size: 16, weight: .semibold))
                        .foregroundStyle(dark ? .white : Color(hex: 0x111827))
                        .frame(width: 42, height: 42)
                        .background(
                            Circle()
                                .fill(dark ? Color.white.opacity(0.11) : Color.white.opacity(0.88))
                                .shadow(color: Color.black.opacity(dark ? 0.25 : 0.06), radius: 10, y: 3)
                        )
                        .overlay(
                            Circle()
                                .strokeBorder(dark ? Color.white.opacity(0.16) : Color.black.opacity(0.06), lineWidth: 0.6)
                        )
                }
                .buttonStyle(.plain)
                .disabled(isBusy)
                .accessibilityIdentifier("btn_auth_back")

                Spacer()

                Text(topBarTitle)
                    .font(.system(size: 14, weight: .regular))
                    .foregroundStyle(.secondary)
                    .padding(.trailing, 4)
            }
            .padding(.horizontal, 20)
            .padding(.top, 10)
            .padding(.bottom, 8)

            ScrollView {
                VStack(alignment: .leading, spacing: 18) {
                    if store.accountSessionExpired {
                        HStack(alignment: .top, spacing: 10) {
                            Image(systemName: "exclamationmark.triangle.fill")
                                .foregroundStyle(.orange)
                            VStack(alignment: .leading, spacing: 3) {
                                Text(store.t("登录已过期，请重新登录"))
                                    .font(.subheadline.weight(.semibold))
                                    .foregroundStyle(.primary)
                                if let hint = store.expiredAccountDisplayHint {
                                    Text(String(format: store.t("原登录账号：%@（%@），已自动清除失效凭证并保留本地聊天与文件。"), "\(hint.nickname)", "\(hint.username)"))
                                        .font(.caption)
                                        .foregroundStyle(.secondary)
                                }
                            }
                            Spacer()
                        }
                        .padding(12)
                        .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(Color.orange.opacity(dark ? 0.18 : 0.12)))
                        .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).strokeBorder(Color.orange.opacity(0.35), lineWidth: 0.8))
                    }

                    // Brand Lockup: Monochrome Whale-on-Phone + Bold DSHarness + [GO] Badge
                    HStack(spacing: 10) {
                        Image("BrandLogo")
                            .resizable()
                            .scaledToFit()
                            .frame(width: 38, height: 38)
                            .foregroundStyle(dark ? .white : Color(hex: 0x111827))
                        HStack(spacing: 7) {
                            Text("DSHarness")
                                .font(.system(size: 21, weight: .semibold))
                                .foregroundStyle(dark ? .white : Color(hex: 0x111827))
                            Text("GO")
                                .font(.system(size: 10.5, weight: .bold, design: .monospaced))
                                .tracking(0.4)
                                .foregroundStyle(dark ? Color(hex: 0x0B1120) : .white)
                                .padding(.horizontal, 6.5)
                                .padding(.vertical, 2.5)
                                .background(
                                    RoundedRectangle(cornerRadius: 6, style: .continuous)
                                        .fill(dark ? Color.white : Color(hex: 0x111827))
                                )
                        }
                    }
                    .padding(.top, 12)
                    .padding(.bottom, 4)

                    // Headline + Subtitle (left-aligned, matching Android AccountAuthHeader)
                    VStack(alignment: .leading, spacing: 10) {
                        Text(authHeadline)
                            .font(.system(size: 29, weight: .semibold))
                            .foregroundStyle(dark ? .white : Color(hex: 0x111827))
                        Text(authTagline)
                            .font(.system(size: 14.5))
                            .foregroundStyle(.secondary)
                            .lineSpacing(3)
                    }
                    .padding(.bottom, 6)

                    if let statusMessage {
                        Text(statusMessage)
                            .font(.footnote)
                            .foregroundStyle(statusIsError ? Color.red : Color(hex: 0x0284C7))
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .padding(.horizontal, 12)
                            .padding(.vertical, 9)
                            .background(
                                RoundedRectangle(cornerRadius: 12, style: .continuous)
                                    .fill((statusIsError ? Color.red : Color(hex: 0x0EA5E9)).opacity(0.09))
                            )
                    }

                    // Form Fields
                    if authMode == 0 {
                        loginFields(dark: dark)
                    } else if authMode == 1 {
                        registerFields(dark: dark)
                    } else {
                        resetPasswordFields(dark: dark)
                    }

                    // Primary Glowing Sky-Cyan Action Button (`登录 →`)
                    authPrimaryButton(
                        title: authPrimaryButtonTitle,
                        dark: dark
                    ) {
                        focusedField = nil
                        Task { await submitAuth() }
                    }
                    .padding(.top, 6)

                    // Switch Auth Mode Row (`还没有账号？ 注册账户`)
                    HStack(spacing: 6) {
                        Spacer()
                        if authMode == 0 {
                            Text(store.t("还没有账号？"))
                                .font(.system(size: 13.5))
                                .foregroundStyle(.secondary)
                            Button {
                                switchAuthMode(1)
                            } label: {
                                Text(store.t("注册账户"))
                                    .font(.system(size: 13.5, weight: .semibold))
                                    .foregroundStyle(dark ? .white : Color(hex: 0x111827))
                            }
                            .buttonStyle(.plain)
                            .disabled(isBusy)
                            .accessibilityIdentifier("btn_open_register")
                        } else {
                            Text(store.t("已有账号？"))
                                .font(.system(size: 13.5))
                                .foregroundStyle(.secondary)
                            Button {
                                switchAuthMode(0)
                            } label: {
                                Text(store.t("返回登录"))
                                    .font(.system(size: 13.5, weight: .semibold))
                                    .foregroundStyle(dark ? .white : Color(hex: 0x111827))
                            }
                            .buttonStyle(.plain)
                            .disabled(isBusy)
                        }
                        Spacer()
                    }
                    .padding(.top, 4)

                    // Subtle Divider + Laptop QR Footer (`💻 登录后，可用手机扫码登录电脑`)
                    VStack(spacing: 18) {
                        Rectangle()
                            .fill(dark ? Color.white.opacity(0.08) : Color.black.opacity(0.06))
                            .frame(height: 0.7)
                        HStack(spacing: 8) {
                            Image(systemName: "laptopcomputer")
                                .font(.system(size: 14, weight: .regular))
                                .foregroundStyle(.secondary)
                            Text(store.t("登录后，可用手机扫码登录电脑"))
                                .font(.system(size: 13))
                                .foregroundStyle(.secondary)
                        }
                    }
                    .padding(.top, 18)
                    .padding(.bottom, 28)
                }
                .padding(.horizontal, 24)
            }
            .scrollDismissesKeyboard(.interactively)
        }
    }

    private var authHeadline: String {
        switch authMode {
        case 1: return store.t("创建你的账号")
        case 2: return store.t("重置密码")
        default: return store.t("欢迎回来")
        }
    }

    private var authTagline: String {
        switch authMode {
        case 1: return store.t("验证邮箱，设置账号，开启你的下一段对话。")
        case 2: return store.t("通过注册邮箱验证码安全重设你的密码。")
        default: return store.t("使用 DSHarness Go，随时随地继续对话。")
        }
    }

    private var authPrimaryButtonTitle: String {
        switch authMode {
        case 1: return store.t("创建账号")
        case 2: return store.t("重置密码")
        default: return store.t("登录")
        }
    }

    private func switchAuthMode(_ next: Int) {
        withAnimation(.snappy(duration: 0.22)) {
            authMode = next
            statusMessage = nil
            statusIsError = false
            submittedValidation = false
            passwordInput = ""
            confirmPasswordInput = ""
            codeInput = ""
            challengeId = ""
            verifiedProof = nil
        }
    }

    @ViewBuilder
    private func loginFields(dark: Bool) -> some View {
        VStack(alignment: .leading, spacing: 18) {
            authLabeledField(
                label: store.t("用户名或邮箱"),
                placeholder: store.t("用户名或邮箱"),
                text: $accountInput,
                focus: .account,
                keyboard: .emailAddress,
                errorText: (submittedValidation && accountInput.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                    ? store.t("请输入用户名或邮箱") : nil,
                dark: dark
            )

            authPasswordField(
                label: store.t("密码"),
                placeholder: store.t("输入密码"),
                text: $passwordInput,
                showText: $showPassword,
                focus: .password,
                trailingHeaderLabel: store.t("忘记密码"),
                onTrailingHeaderTap: { switchAuthMode(2) },
                errorText: (submittedValidation && passwordInput.isEmpty) ? store.t("请输入密码") : nil,
                dark: dark,
                onSubmit: { Task { await submitAuth() } }
            )
        }
    }

    @ViewBuilder
    private func registerFields(dark: Bool) -> some View {
        VStack(alignment: .leading, spacing: 15) {
            authLabeledField(
                label: store.t("邮箱地址"),
                placeholder: store.t("输入你的邮箱"),
                text: $emailInput,
                focus: .email,
                keyboard: .emailAddress,
                dark: dark
            )

            authVerificationCodeField(purpose: "register", dark: dark)

            authLabeledField(
                label: store.t("用户名"),
                placeholder: store.t("4–20 位英文字母、数字或下划线"),
                text: $usernameInput,
                focus: .username,
                keyboard: .asciiCapable,
                dark: dark
            )

            authPasswordField(
                label: store.t("密码"),
                placeholder: store.t("至少 8 位，包含字母和数字"),
                text: $passwordInput,
                showText: $showPassword,
                focus: .password,
                dark: dark
            )

            authPasswordField(
                label: store.t("确认密码"),
                placeholder: store.t("再次输入密码"),
                text: $confirmPasswordInput,
                showText: $showConfirmPassword,
                focus: .confirmPassword,
                dark: dark,
                onSubmit: { Task { await submitAuth() } }
            )
        }
    }

    @ViewBuilder
    private func resetPasswordFields(dark: Bool) -> some View {
        VStack(alignment: .leading, spacing: 15) {
            authLabeledField(
                label: store.t("注册邮箱"),
                placeholder: store.t("输入你的邮箱"),
                text: $emailInput,
                focus: .email,
                keyboard: .emailAddress,
                dark: dark
            )

            authVerificationCodeField(purpose: "reset", dark: dark)

            authPasswordField(
                label: store.t("新密码"),
                placeholder: store.t("至少 8 位新密码"),
                text: $passwordInput,
                showText: $showPassword,
                focus: .password,
                dark: dark
            )

            authPasswordField(
                label: store.t("确认新密码"),
                placeholder: store.t("再次输入新密码"),
                text: $confirmPasswordInput,
                showText: $showConfirmPassword,
                focus: .confirmPassword,
                dark: dark,
                onSubmit: { Task { await submitAuth() } }
            )
        }
    }

    private func authLabeledField(
        label: String,
        placeholder: String,
        text: Binding<String>,
        focus: AuthFieldFocus,
        keyboard: UIKeyboardType = .default,
        errorText: String? = nil,
        dark: Bool
    ) -> some View {
        let isFocused = (focusedField == focus)
        let strokeColor: Color = if errorText != nil {
            Color.red.opacity(0.75)
        } else if isFocused {
            Color(hex: 0x0EA5E9)
        } else {
            dark ? Color.white.opacity(0.16) : Color.black.opacity(0.16)
        }

        return VStack(alignment: .leading, spacing: 7) {
            Text(label)
                .font(.system(size: 13.5, weight: .medium))
                .foregroundStyle(dark ? Color.white.opacity(0.90) : Color(hex: 0x1F2937))

            TextField(placeholder, text: text)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
                .keyboardType(keyboard)
                .font(.system(size: 16))
                .focused($focusedField, equals: focus)
                .disabled(isBusy)
                .padding(.horizontal, 16)
                .frame(height: 52)
                .background(
                    RoundedRectangle(cornerRadius: 14, style: .continuous)
                        .fill(dark ? Color.white.opacity(0.07) : Color.white.opacity(0.82))
                )
                .overlay(
                    RoundedRectangle(cornerRadius: 14, style: .continuous)
                        .strokeBorder(strokeColor, lineWidth: isFocused ? 1.4 : 0.9)
                )

            if let errorText {
                Text(errorText)
                    .font(.caption)
                    .foregroundStyle(.red)
            }
        }
    }

    private func authPasswordField(
        label: String,
        placeholder: String,
        text: Binding<String>,
        showText: Binding<Bool>,
        focus: AuthFieldFocus,
        trailingHeaderLabel: String? = nil,
        onTrailingHeaderTap: (() -> Void)? = nil,
        errorText: String? = nil,
        dark: Bool,
        onSubmit: (() -> Void)? = nil
    ) -> some View {
        let isFocused = (focusedField == focus)
        let strokeColor: Color = if errorText != nil {
            Color.red.opacity(0.75)
        } else if isFocused {
            Color(hex: 0x0EA5E9)
        } else {
            dark ? Color.white.opacity(0.16) : Color.black.opacity(0.16)
        }

        return VStack(alignment: .leading, spacing: 7) {
            HStack {
                Text(label)
                    .font(.system(size: 13.5, weight: .medium))
                    .foregroundStyle(dark ? Color.white.opacity(0.90) : Color(hex: 0x1F2937))
                Spacer()
                if let trailingHeaderLabel, let onTrailingHeaderTap {
                    Button(action: onTrailingHeaderTap) {
                        Text(trailingHeaderLabel)
                            .font(.system(size: 13, weight: .medium))
                            .foregroundStyle(dark ? Color.white.opacity(0.86) : Color(hex: 0x111827))
                    }
                    .buttonStyle(.plain)
                    .disabled(isBusy)
                }
            }

            HStack(spacing: 8) {
                Group {
                    if showText.wrappedValue {
                        TextField(placeholder, text: text)
                    } else {
                        SecureField(placeholder, text: text)
                    }
                }
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
                .font(.system(size: 16))
                .focused($focusedField, equals: focus)
                .disabled(isBusy)
                .submitLabel(onSubmit != nil ? .done : .next)
                .onSubmit { onSubmit?() }

                Button {
                    showText.wrappedValue.toggle()
                } label: {
                    Image(systemName: showText.wrappedValue ? "eye.slash" : "eye")
                        .font(.system(size: 16))
                        .foregroundStyle(.secondary)
                        .frame(width: 34, height: 34)
                }
                .buttonStyle(.plain)
                .disabled(isBusy)
            }
            .padding(.leading, 16)
            .padding(.trailing, 8)
            .frame(height: 52)
            .background(
                RoundedRectangle(cornerRadius: 14, style: .continuous)
                    .fill(dark ? Color.white.opacity(0.07) : Color.white.opacity(0.82))
            )
            .overlay(
                RoundedRectangle(cornerRadius: 14, style: .continuous)
                    .strokeBorder(strokeColor, lineWidth: isFocused ? 1.4 : 0.9)
            )

            if let errorText {
                Text(errorText)
                    .font(.caption)
                    .foregroundStyle(.red)
            }
        }
    }

    private func authVerificationCodeField(purpose: String, dark: Bool) -> some View {
        let isFocused = (focusedField == .code)
        return VStack(alignment: .leading, spacing: 7) {
            Text(store.t("邮箱验证码"))
                .font(.system(size: 13.5, weight: .medium))
                .foregroundStyle(dark ? Color.white.opacity(0.90) : Color(hex: 0x1F2937))

            HStack(spacing: 10) {
                TextField(verifiedProof == nil ? store.t("6 位验证码") : store.t("邮箱已验证"), text: $codeInput)
                    .keyboardType(.numberPad)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                    .font(.system(size: 16))
                    .focused($focusedField, equals: .code)
                    .disabled(isBusy || verifiedProof != nil)
                    .padding(.horizontal, 16)
                    .frame(height: 52)
                    .background(
                        RoundedRectangle(cornerRadius: 14, style: .continuous)
                            .fill(dark ? Color.white.opacity(0.07) : Color.white.opacity(0.82))
                    )
                    .overlay(
                        RoundedRectangle(cornerRadius: 14, style: .continuous)
                            .strokeBorder(
                                isFocused ? Color(hex: 0x0EA5E9) : (dark ? Color.white.opacity(0.16) : Color.black.opacity(0.16)),
                                lineWidth: isFocused ? 1.4 : 0.9
                            )
                    )

                Button {
                    Task {
                        isBusy = true
                        defer { isBusy = false }
                        do {
                            let ch = try await store.accountClient.sendVerificationCode(
                                serverUrl: AccountClient.defaultServer,
                                email: emailInput.trimmingCharacters(in: .whitespacesAndNewlines),
                                purpose: purpose
                            )
                            challengeId = ch.challengeId
                            verifiedProof = nil
                            codeInput = ""
                            resendCountdown = max(60, ch.retryAfter)
                            statusIsError = false
                            statusMessage = String(format: store.t("验证码已发送至 %@"), "\(emailInput)")
                        } catch {
                            statusIsError = true
                            statusMessage = store.t(error.localizedDescription)
                        }
                    }
                } label: {
                    Text(resendCountdown > 0 ? "\(resendCountdown)s" : store.t("获取验证码"))
                        .font(.system(size: 13.5, weight: .medium))
                        .foregroundStyle(emailInput.isEmpty || resendCountdown > 0 ? Color.secondary : Color(hex: 0x0284C7))
                        .padding(.horizontal, 14)
                        .frame(height: 52)
                        .background(
                            RoundedRectangle(cornerRadius: 14, style: .continuous)
                                .fill(dark ? Color.white.opacity(0.08) : Color.white.opacity(0.82))
                        )
                        .overlay(
                            RoundedRectangle(cornerRadius: 14, style: .continuous)
                                .strokeBorder(dark ? Color.white.opacity(0.16) : Color.black.opacity(0.14), lineWidth: 0.9)
                        )
                }
                .buttonStyle(.plain)
                .disabled(emailInput.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || isBusy || resendCountdown > 0)
            }
        }
    }

    private func authPrimaryButton(title: String, dark: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack(spacing: 8) {
                if isBusy {
                    ProgressView()
                        .tint(.white)
                        .scaleEffect(0.88)
                }
                Text(title)
                    .font(.system(size: 16.5, weight: .semibold))
                Image(systemName: "arrow.right")
                    .font(.system(size: 15, weight: .semibold))
            }
            .foregroundStyle(.white)
            .frame(maxWidth: .infinity)
            .frame(height: 54)
            .background(
                ZStack {
                    RoundedRectangle(cornerRadius: 16, style: .continuous)
                        .fill(
                            LinearGradient(
                                colors: [Color(hex: 0x38BDF8), Color(hex: 0x0EA5E9), Color(hex: 0x0284C7)],
                                startPoint: .top,
                                endPoint: .bottom
                            )
                        )
                    RoundedRectangle(cornerRadius: 16, style: .continuous)
                        .strokeBorder(
                            LinearGradient(
                                colors: [Color.white.opacity(0.55), Color.white.opacity(0.10)],
                                startPoint: .top,
                                endPoint: .bottom
                            ),
                            lineWidth: 1.0
                        )
                }
            )
            .shadow(color: Color(hex: 0x0EA5E9).opacity(dark ? 0.42 : 0.36), radius: 14, y: 6)
        }
        .buttonStyle(.plain)
        .disabled(isBusy)
        .opacity(isBusy ? 0.78 : 1.0)
        .accessibilityIdentifier("btn_auth_submit")
    }

    // MARK: - Signed-In Account & Relay Computers Dashboard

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
                    Label(store.t("扫码批准电脑登录"), systemImage: "qrcode.viewfinder")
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

                Button(store.t("退出"), role: .destructive) {
                    Task {
                        await store.logoutAccount()
                        dismiss()
                    }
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
            Text(store.t("我的电脑与已登录设备（同账号中继）"))
                .font(.footnote.weight(.semibold))
                .foregroundStyle(.secondary)
            if let syncErr = store.accountSyncError {
                VStack(alignment: .leading, spacing: 8) {
                    Text(syncErr)
                        .font(.caption)
                        .foregroundStyle(.orange)
                    if store.accountSessionExpired {
                        Button(store.t("重新登录账号")) {
                            Task { await store.logoutAccount() }
                        }
                        .buttonStyle(.borderedProminent)
                        .tint(.orange)
                        .controlSize(.small)
                    }
                }
                .padding(12)
                .frame(maxWidth: .infinity, alignment: .leading)
                .dshGlassCard(cornerRadius: 16, theme: store.visualTheme, intensity: store.glassIntensity)
            }
            if store.accountDevices.isEmpty {
                Text(store.t("暂未发现已登录同一账号的电脑端 DeepSeek Harness。请在电脑端登录同一账号并开启「移动访问」。"))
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
                            Text("\(dev.platform) · \(dev.online ? store.t("在线") : store.t("离线"))")
                                .font(.caption)
                                .foregroundStyle(dev.online ? .green : .secondary)
                            if let code = dev.remote?.safetyCode {
                                Text(String(format: store.t("安全码：%@"), "\(code)"))
                                    .font(.caption2.monospaced())
                                    .foregroundStyle(.tertiary)
                            }
                        }
                        Spacer()
                        if dev.isComputer, dev.online, dev.remote != nil {
                            Button(store.t("连接")) {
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
            Text(store.t("账号安全与数据管理"))
                .font(.footnote.weight(.semibold))
                .foregroundStyle(.secondary)
            HStack {
                VStack(alignment: .leading, spacing: 2) {
                    Text(store.t("注销 DSHarness Go 账号"))
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(.red)
                    Text(store.t("永久删除云端账号资料与设备绑定，并清空本机登录凭证（不可恢复）"))
                        .font(.caption2)
                        .foregroundStyle(.secondary)
                }
                Spacer()
                Button(store.t("注销账号"), role: .destructive) {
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
                    Text(store.t("注销后将立即清除本机 Keychain 中的登录凭证与远程电脑连接，并向账号服务器提交永久删除请求。此操作无法撤销。"))
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                } header: {
                    Text(store.t("危险操作确认"))
                }

                Section(store.t("输入当前登录密码以确认")) {
                    SecureField(store.t("当前密码"), text: $deletePasswordInput)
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
                                    store.showToast(store.t("账号已永久注销并清除本地凭证"))
                                } else {
                                    store.showToast(store.t("已清除本机登录数据；如需人工加速彻底销毁云端档案，请联系 contact@xmmgd.top"))
                                }
                            } catch {
                                deleteStatusMessage = error.localizedDescription
                            }
                        }
                    } label: {
                        HStack {
                            Spacer()
                            if isBusy { ProgressView().controlSize(.small) }
                            Text(store.t("确认永久注销账号")).bold()
                            Spacer()
                        }
                    }
                    .disabled(deletePasswordInput.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || isBusy)

                    Button(store.t("通过邮件联系隐私支持（contact@xmmgd.top）")) {
                        if let url = URL(string: "mailto:contact@xmmgd.top?subject=DSHarness%20Go%20Account%20Deletion") {
                            openURL(url)
                        }
                    }
                    .font(.footnote)
                }
            }
            .navigationTitle(store.t("注销账号"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    Button(store.t("取消")) { showDeleteAccountSheet = false }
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
                Text(store.t("确认批准电脑端登录？"))
                    .font(.title3.weight(.bold))
                VStack(spacing: 6) {
                    Text(String(format: store.t("设备：%@ (%@)"), "\(preview.deviceName)", "\(preview.platform)")).font(.subheadline)
                    Text(String(format: store.t("确认码：%@"), "\(preview.confirmCode)"))
                        .font(.title2.monospaced().weight(.bold))
                        .foregroundStyle(accentColor)
                        .padding(.horizontal, 16)
                        .padding(.vertical, 8)
                        .background(Capsule().fill(accentColor.opacity(0.14)))
                }
                Button {
                    Task {
                        do {
                            try await store.confirmAccountQRLogin(
                                qrId: preview.qrId,
                                scanToken: preview.token,
                                approve: true
                            )
                            store.showToast(store.t("已批准电脑端登录"))
                            qrPreview = nil
                            await store.refreshAccountDevices()
                        } catch {
                            store.showToast(String(format: store.t("批准失败：%@"), "\(error.localizedDescription)"))
                        }
                    }
                } label: {
                    Text(store.t("批准登录"))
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
                ToolbarItem(placement: .topBarLeading) { Button(store.t("取消")) { qrPreview = nil } }
            }
        }
        .presentationDetents([.medium])
    }

    private func profileEditorSheet(accentColor: Color) -> some View {
        NavigationStack {
            Form {
                Section(store.t("个人资料")) {
                    TextField(store.t("昵称"), text: $editNickname)
                    TextField(store.t("个人简介"), text: $editBio, axis: .vertical).lineLimit(2...4)
                }
            }
            .navigationTitle(store.t("编辑资料"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) { Button(store.t("取消")) { showProfileEditor = false } }
                ToolbarItem(placement: .topBarTrailing) {
                    Button(store.t("保存")) {
                        Task {
                            do {
                                try await store.updateAccountProfile(nickname: editNickname, bio: editBio)
                                showProfileEditor = false
                            } catch { store.showToast(error.localizedDescription) }
                        }
                    }
                    .bold()
                }
            }
        }
        .presentationDetents([.medium])
    }

    private func handleScannedQR(_ scanned: String) {
        guard store.hasUsableAccountSession else {
            store.showToast(store.t("登录已过期，请重新登录"))
            return
        }
        guard let qr = AccountLoginQR.parse(scanned) else {
            store.showToast(store.t("未识别到有效的账号登录二维码"))
            return
        }
        Task {
            do {
                let preview = try await store.previewAccountQRLogin(qr)
                qrPreview = preview
            } catch {
                store.showToast(String(format: store.t("解析登录二维码失败：%@"), "\(error.localizedDescription)"))
            }
        }
    }

    private func submitAuth() async {
        guard !isBusy else { return }
        submittedValidation = true
        statusMessage = nil
        statusIsError = false
        if authMode == 0 {
            if accountInput.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || passwordInput.isEmpty {
                return
            }
        } else {
            if authMode == 1 && !AccountClient.isValidUsername(usernameInput) {
                statusIsError = true
                statusMessage = usernameInput.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                    ? store.t("请输入用户名")
                    : store.t("用户名须为 4–20 位英文字母、数字或下划线。")
                focusedField = .username
                return
            }
            if emailInput.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                statusIsError = true
                statusMessage = store.t("请输入邮箱地址")
                return
            }
            if verifiedProof == nil && challengeId.isEmpty {
                statusIsError = true
                statusMessage = store.t("请先点击「获取验证码」获取邮箱验证码")
                return
            }
            if verifiedProof == nil && codeInput.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                statusIsError = true
                statusMessage = store.t("请输入收到的邮箱验证码")
                return
            }
            if passwordInput.count < 8 {
                statusIsError = true
                statusMessage = store.t("密码长度至少需要 8 位")
                return
            }
            if passwordInput != confirmPasswordInput {
                statusIsError = true
                statusMessage = store.t("两次输入的密码不一致")
                return
            }
        }
        isBusy = true
        defer { isBusy = false }
        do {
            if authMode == 0 {
                try await store.loginAccount(serverUrl: AccountClient.defaultServer, account: accountInput, password: passwordInput)
            } else if authMode == 1 {
                let proof = try await RegistrationProof.resolve(verifiedProof) {
                    try await store.accountClient.verifyCode(serverUrl: AccountClient.defaultServer, challengeId: challengeId, code: codeInput)
                }
                verifiedProof = proof
                challengeId = ""
                codeInput = ""
                try await store.registerAccount(serverUrl: AccountClient.defaultServer, username: usernameInput, email: emailInput, password: passwordInput, nickname: usernameInput, proof: proof.token)
                verifiedProof = nil
            } else {
                let proof = try await store.accountClient.verifyCode(serverUrl: AccountClient.defaultServer, challengeId: challengeId, code: codeInput)
                try await store.accountClient.resetPassword(serverUrl: AccountClient.defaultServer, email: emailInput, password: passwordInput, proof: proof.proof)
                statusIsError = false
                statusMessage = store.t("密码已重置，请使用新密码登录。")
                authMode = 0
                passwordInput = ""
                confirmPasswordInput = ""
            }
        } catch {
            if case AccountClientError.httpError(_, "verification_required") = error {
                verifiedProof = nil
            }
            statusIsError = true
            statusMessage = store.t(error.localizedDescription)
        }
    }
}

struct RegistrationProof {
    let token: String
    let expiresAt: Date

    @MainActor
    static func resolve(_ cached: Self?, verify: () async throws -> AccountProof) async throws -> Self {
        if let cached {
            guard cached.expiresAt > Date() else { throw AccountClientError.httpError(400, "verification_required") }
            return cached
        }
        let proof = try await verify()
        return Self(token: proof.proof, expiresAt: Date().addingTimeInterval(TimeInterval(proof.expiresIn)))
    }
}
