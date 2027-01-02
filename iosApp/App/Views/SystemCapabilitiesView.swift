import Contacts
import CoreLocation
import AVFoundation
import DSHarnessCore
import EventKit
import Photos
import Speech
import SwiftUI
import UniformTypeIdentifiers
import UserNotifications

struct SystemCapabilitiesView: View {
    @Environment(AppStore.self) private var store
    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.openURL) private var openURL
    @State private var editingSkill: MobileSkill?
    @State private var showCreateSkill = false
    @State private var showURLSkillSheet = false
    @State private var showImportSkillFile = false
    @State private var showPrivacySheet = false
    @State private var skillURLInput = ""
    @State private var isDownloadingSkill = false

    @State private var micGranted = false
    @State private var speechGranted = false
    @State private var cameraGranted = false
    @State private var notifGranted = false
    @State private var calendarGranted = false
    @State private var remindersGranted = false
    @Environment(\.scenePhase) private var scenePhase
    @State private var locationManager = CLLocationManager()
    @State private var locationGranted = false
    @State private var contactsGranted = false
    @State private var photosGranted = false

    var body: some View {
        let dark = colorScheme == .dark
        let accentColor = Color(dsh: store.resolvedAccent(dark: dark).seedColor(dark: dark))

        ZStack {
            DshAuroraBackdrop(theme: store.visualTheme, accent: store.resolvedAccent(dark: dark), pluginBackground: store.activePluginBackground)

            ScrollView {
                VStack(alignment: .leading, spacing: 18) {
                    VStack(alignment: .leading, spacing: 10) {
                        capabilityControls
                        Button {
                            showPrivacySheet = true
                        } label: {
                            Label(store.t("查看 iOS 沙箱安全与隐私边界说明"), systemImage: "hand.raised.shield.fill")
                                .font(.caption.weight(.semibold))
                                .foregroundStyle(accentColor)
                        }
                        .buttonStyle(.plain)
                    }
                    .padding(16)
                    .dshGlassCard(cornerRadius: 20, theme: store.visualTheme, intensity: store.glassIntensity)

                    // 2. Live Permission Readiness Cards (Tappable to Request Directly!)
                    HStack {
                        Text(store.t("系统权限状态（点按即可申请授权）"))
                            .font(.footnote.weight(.semibold))
                            .foregroundStyle(.secondary)
                        Spacer()
                        Button {
                            Task { await refreshPermissions() }
                        } label: {
                            Image(systemName: "arrow.clockwise").font(.caption)
                        }
                    }

                    VStack(spacing: 0) {
                        permRow(icon: "mic.fill", title: store.t("麦克风（原生长按语音）"), granted: micGranted) {
                            Task {
                                _ = await AVAudioApplication.requestRecordPermission()
                                await refreshPermissions()
                            }
                        }
                        Divider().padding(.leading, 52)
                        permRow(icon: "waveform", title: store.t("语音识别（实时转写）"), granted: speechGranted) {
                            SFSpeechRecognizer.requestAuthorization { _ in
                                Task { @MainActor in await refreshPermissions() }
                            }
                        }
                        Divider().padding(.leading, 52)
                        permRow(icon: "qrcode.viewfinder", title: store.t("相机（扫码配对与审批登录）"), granted: cameraGranted) {
                            Task {
                                _ = await AVCaptureDevice.requestAccess(for: .video)
                                await refreshPermissions()
                            }
                        }
                        Divider().padding(.leading, 52)
                        permRow(icon: "bell.fill", title: store.t("通知（后台回复与定时提醒）"), granted: notifGranted) {
                            Task {
                                _ = try? await UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound, .badge])
                                await refreshPermissions()
                            }
                        }
                        Divider().padding(.leading, 52)
                        permRow(icon: "location.fill", title: store.t("定位权限"), granted: locationGranted) {
                            guard store.nativeCapabilitySettings.allowsDeviceLocation else {
                                store.showToast(store.t("请先在上方开启对应的手机能力"))
                                return
                            }
                            locationManager.requestWhenInUseAuthorization()
                        }
                        Divider().padding(.leading, 52)
                        permRow(icon: "person.crop.circle", title: store.t("通讯录权限"), granted: contactsGranted) {
                            guard store.nativeCapabilitySettings.contacts else {
                                store.showToast(store.t("请先在上方开启对应的手机能力"))
                                return
                            }
                            Task {
                                _ = try? await CNContactStore().requestAccess(for: .contacts)
                                await refreshPermissions()
                            }
                        }
                        Divider().padding(.leading, 52)
                        permRow(icon: "calendar", title: store.t("日历（AI 直建日程）"), granted: calendarGranted) {
                            guard store.nativeCapabilitySettings.calendarAndReminders else {
                                store.showToast(store.t("请先在上方开启对应的手机能力"))
                                return
                            }
                            Task {
                                _ = try? await EKEventStore().requestFullAccessToEvents()
                                await refreshPermissions()
                            }
                        }
                        Divider().padding(.leading, 52)
                        permRow(icon: "checklist", title: store.t("提醒事项（AI 直建待办）"), granted: remindersGranted) {
                            guard store.nativeCapabilitySettings.calendarAndReminders else {
                                store.showToast(store.t("请先在上方开启对应的手机能力"))
                                return
                            }
                            Task {
                                _ = try? await EKEventStore().requestFullAccessToReminders()
                                await refreshPermissions()
                            }
                        }
                        Divider().padding(.leading, 52)
                        permRow(icon: "photo.on.rectangle", title: store.t("相册（保存分享卡与看图）"), granted: photosGranted) {
                            Task {
                                _ = await PHPhotoLibrary.requestAuthorization(for: .addOnly)
                                await refreshPermissions()
                            }
                        }
                    }
                    .dshGlassCard(cornerRadius: 20, theme: store.visualTheme, intensity: store.glassIntensity)

                    Button {
                        #if os(iOS)
                        if let url = URL(string: UIApplication.openSettingsURLString) { openURL(url) }
                        #endif
                    } label: {
                        Label(store.t("打开 iOS 系统设置管理权限"), systemImage: "gear")
                            .font(.subheadline.weight(.semibold))
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 11)
                            .dshGlassCapsule(theme: store.visualTheme, intensity: store.glassIntensity, tint: accentColor)
                    }
                    .buttonStyle(.plain)

                    // 3. 4-Tier Local Agent Permission Mode
                    Text(store.t("工作区与工具权限分级"))
                        .font(.footnote.weight(.semibold))
                        .foregroundStyle(.secondary)
                    VStack(alignment: .leading, spacing: 8) {
                        Picker(store.t("工作区权限"), selection: Binding(get: { store.permissionMode }, set: { store.setPermissionMode($0) })) {
                            ForEach(LocalPermissionMode.allCases) { mode in
                                Text(store.t(mode.labelZh)).tag(mode)
                            }
                        }
                        .pickerStyle(.segmented)
                        Text(store.permissionMode.subtitleZh)
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                    .padding(14)
                    .dshGlassCard(cornerRadius: 18, theme: store.visualTheme, intensity: store.glassIntensity)

                    // 4. Custom Mobile AI Skills (`SKILL.md`) with URL download, local import & tap-to-edit
                    HStack {
                        Text(store.t("本机 AI 技能（SKILL.md）"))
                            .font(.footnote.weight(.semibold))
                            .foregroundStyle(.secondary)
                        Spacer()
                        Menu {
                            Button(store.t("手动编写新技能"), systemImage: "square.and.pencil") { showCreateSkill = true }
                            Button(store.t("从 GitHub / HTTPS 链接安装"), systemImage: "link") { showURLSkillSheet = true }
                            Button(store.t("从本地导入 .md 文件"), systemImage: "folder") { showImportSkillFile = true }
                        } label: {
                            Label(store.t("添加技能"), systemImage: "plus.circle.fill")
                                .font(.caption.weight(.semibold))
                                .foregroundStyle(accentColor)
                        }
                    }

                    if store.mobileSkills.isEmpty {
                        Text(store.t("支持手写、粘贴 GitHub `SKILL.md` 链接一键下载或导入本地 `.md` 文件；启用的技能会自动注入本机对话与自动化系统提示词。"))
                            .font(.caption)
                            .foregroundStyle(.secondary)
                            .padding(14)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .dshGlassCard(cornerRadius: 18, theme: store.visualTheme, intensity: store.glassIntensity)
                    } else {
                        ForEach(store.mobileSkills) { skill in
                            Button {
                                editingSkill = skill
                            } label: {
                                HStack(spacing: 12) {
                                    VStack(alignment: .leading, spacing: 3) {
                                        Text(skill.name)
                                            .font(.subheadline.weight(.bold))
                                            .foregroundStyle(.primary)
                                        Text(skill.description.isEmpty ? skill.content : skill.description)
                                            .font(.caption)
                                            .foregroundStyle(.secondary)
                                            .lineLimit(2)
                                    }
                                    Spacer()
                                    Toggle("", isOn: Binding(
                                        get: { skill.enabled },
                                        set: { val in
                                            var next = skill
                                            next.enabled = val
                                            store.upsertMobileSkill(next)
                                        }
                                    ))
                                    .labelsHidden()
                                }
                                .padding(14)
                                .contentShape(Rectangle())
                                .dshGlassCard(cornerRadius: 18, theme: store.visualTheme, intensity: store.glassIntensity)
                            }
                            .buttonStyle(.plain)
                            .contextMenu {
                                Button(store.t("编辑技能")) { editingSkill = skill }
                                Button(store.t("删除技能"), role: .destructive) { store.deleteMobileSkill(skill.id) }
                            }
                        }
                    }
                }
                .padding(16)
            }
        }
        .navigationTitle(store.t("手机能力与 AI 技能"))
        .navigationBarTitleDisplayMode(.inline)
        .task { await refreshPermissions() }
        .onChange(of: scenePhase) { _, phase in
            if phase == .active { Task { await refreshPermissions() } }
        }
        .onChange(of: store.refreshSystemPermissionsTrigger) { _, _ in
            Task { await refreshPermissions() }
        }
        .sheet(isPresented: $showCreateSkill) {
            SkillEditorSheet(existing: nil).environment(store)
        }
        .sheet(item: $editingSkill) { sk in
            SkillEditorSheet(existing: sk).environment(store)
        }
        .sheet(isPresented: $showPrivacySheet) {
            privacyDisclosureSheet(accentColor: accentColor)
        }
        .alert(store.t("从 GitHub / HTTPS 安装 SKILL.md"), isPresented: $showURLSkillSheet) {
            TextField("https://github.com/.../SKILL.md", text: $skillURLInput)
            Button(store.t("取消"), role: .cancel) {}
            Button(store.t("下载安装")) {
                let raw = skillURLInput
                skillURLInput = ""
                Task {
                    isDownloadingSkill = true
                    defer { isDownloadingSkill = false }
                    do {
                        try await store.installMobileSkillFromURL(raw)
                    } catch {
                        store.showToast(String(format: store.t("安装失败：%@"), "\(error.localizedDescription)"))
                    }
                }
            }
        } message: {
            Text(store.t("支持直接粘贴 GitHub 文件页链接（自动转 raw）或任意 HTTPS Markdown 地址，单文件上限 64KB。"))
        }
        .fileImporter(isPresented: $showImportSkillFile, allowedContentTypes: [.plainText, .data]) { result in
            if case let .success(url) = result, url.startAccessingSecurityScopedResource() {
                defer { url.stopAccessingSecurityScopedResource() }
                if let text = try? String(contentsOf: url, encoding: .utf8), text.utf8.count <= 65_536 {
                    let name = url.deletingPathExtension().lastPathComponent
                    store.upsertMobileSkill(MobileSkill(name: name, description: store.t("本地导入技能"), content: text))
                    store.showToast(String(format: store.t("已导入技能：%@"), "\(name)"))
                } else {
                    store.showToast(store.t("导入失败：文件编码无效或超过 64KB"))
                }
            }
        }
    }

    private var capabilityControls: some View {
        @Bindable var store = store
        let settings = $store.nativeCapabilitySettings
        return VStack(alignment: .leading, spacing: 12) {
            Text(store.t("大模型可调用的本机能力")).font(.headline)
            Toggle(store.t("位置与天气"), isOn: settings.locationAndWeather)
            Picker(store.t("定位精度"), selection: settings.locationPrivacy) {
                Text(store.t("关闭")).tag(LocationPrivacyLevel.off)
                Text(store.t("仅城市区级")).tag(LocationPrivacyLevel.city)
                Text(store.t("精确街道坐标")).tag(LocationPrivacyLevel.precise)
            }
            .pickerStyle(.segmented)
            .disabled(!store.nativeCapabilitySettings.locationAndWeather)
            Toggle(store.t("设备状态"), isOn: settings.deviceStatus)
            Toggle(store.t("日程与提醒读写"), isOn: settings.calendarAndReminders)
            Toggle(store.t("系统动作"), isOn: settings.systemActions)
            Toggle(store.t("通讯录只读检索"), isOn: settings.contacts)
            Toggle(store.t("剪贴板读写"), isOn: settings.clipboard)
            Toggle(store.t("Apple 健康（下版本审核后开放）"), isOn: .constant(false))
                .disabled(true)
                .foregroundStyle(.secondary)
        }
        .font(.subheadline)
    }

    private func permRow(icon: String, title: String, granted: Bool, onTap: @escaping () -> Void) -> some View {
        Button(action: onTap) {
            HStack(spacing: 12) {
                Image(systemName: icon)
                    .foregroundStyle(granted ? .green : .orange)
                    .frame(width: 28)
                Text(title)
                    .font(.subheadline)
                    .foregroundStyle(.primary)
                Spacer()
                HStack(spacing: 5) {
                    Circle()
                        .fill(granted ? Color.green : Color.orange)
                        .frame(width: 7, height: 7)
                    Text(granted ? store.t("已授权") : store.t("去授权"))
                        .font(.caption2.weight(.semibold))
                        .foregroundStyle(granted ? .green : .orange)
                }
                .padding(.horizontal, 9)
                .padding(.vertical, 4)
                .background(Capsule().fill((granted ? Color.green : Color.orange).opacity(0.14)))
            }
            .padding(14)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }

    private func privacyDisclosureSheet(accentColor: Color) -> some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 14) {
                    Label(store.t("iOS 原生安全与隐私边界"), systemImage: "checkmark.shield.fill")
                        .font(.title3.weight(.bold))
                        .foregroundStyle(accentColor)
                    Text(store.t("• **零跨应用读屏**：与 Android 无障碍控屏不同，iOS 严格遵循系统沙箱，本应用绝不读取其他 App 画面、密码或支付信息。\n• **原生系统直达**：通过 Apple 官方 `EventKit`、`AppIntents`、Maps 与快捷指令协议，仅在你主动授权后执行日历、提醒、导航等动作。\n• **分级权限审批**：在「询问」模式下，写入/删除文件或触发系统动作前都会弹出本机玻璃审批卡，需你点按确认后才执行。"))
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                }
                .padding(20)
            }
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button(store.t("我知道了")) { showPrivacySheet = false }.bold()
                }
            }
        }
        .presentationDetents([.medium])
    }

    private func refreshPermissions() async {
        let location = locationManager.authorizationStatus
        locationGranted = location == .authorizedAlways || location == .authorizedWhenInUse
        let contacts = CNContactStore.authorizationStatus(for: .contacts)
        contactsGranted = contacts == .authorized || contacts == .limited
        micGranted = AVAudioApplication.shared.recordPermission == .granted
        speechGranted = SFSpeechRecognizer.authorizationStatus() == .authorized
        cameraGranted = AVCaptureDevice.authorizationStatus(for: .video) == .authorized
        let n = await UNUserNotificationCenter.current().notificationSettings()
        notifGranted = n.authorizationStatus == .authorized || n.authorizationStatus == .provisional
        calendarGranted = EKEventStore.authorizationStatus(for: .event) == .fullAccess
        remindersGranted = EKEventStore.authorizationStatus(for: .reminder) == .fullAccess
        let ps = PHPhotoLibrary.authorizationStatus(for: .addOnly)
        photosGranted = ps == .authorized || ps == .limited
    }
}

private struct SkillEditorSheet: View {
    let existing: MobileSkill?
    @Environment(AppStore.self) private var store
    @Environment(\.dismiss) private var dismiss
    @State private var name = ""
    @State private var desc = ""
    @State private var content = ""

    var body: some View {
        NavigationStack {
            Form {
                Section(store.t("技能信息")) {
                    TextField(store.t("名称（如：SwiftUI 架构师）"), text: $name)
                    TextField(store.t("简短说明"), text: $desc)
                }
                Section(store.t("技能指令内容（SKILL.md）")) {
                    TextEditor(text: $content)
                        .frame(height: 180)
                        .font(.callout.monospaced())
                }
            }
            .navigationTitle(existing == nil ? store.t("新增 AI 技能") : store.t("编辑 AI 技能"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) { Button(store.t("取消")) { dismiss() } }
                ToolbarItem(placement: .topBarTrailing) {
                    Button(store.t("保存")) {
                        store.upsertMobileSkill(MobileSkill(
                            id: existing?.id ?? UUID().uuidString,
                            name: name,
                            description: desc,
                            content: content,
                            enabled: existing?.enabled ?? true
                        ))
                        dismiss()
                    }
                    .bold()
                    .disabled(name.trimmingCharacters(in: .whitespaces).isEmpty || content.trimmingCharacters(in: .whitespaces).isEmpty)
                }
            }
            .onAppear {
                if let existing {
                    name = existing.name
                    desc = existing.description
                    content = existing.content
                }
            }
        }
    }
}
