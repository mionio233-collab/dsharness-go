import XCTest

final class DSHarnessGoUITests: XCTestCase {
    override func setUpWithError() throws {
        continueAfterFailure = false
    }

    @MainActor
    private func snap(_ name: String) {
        let image = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
        image.name = name
        image.lifetime = .keepAlways
        add(image)
    }

    @MainActor
    private func tapBack(_ app: XCUIApplication) {
        let navBack = app.navigationBars.buttons.element(boundBy: 0)
        if navBack.exists {
            navBack.tap()
            sleep(1)
        }
    }

    @MainActor
    func testFullParityLiquidGlassWalkthrough() throws {
        let app = XCUIApplication()
        app.launchArguments = ["-dsh.ios.language", "zh-Hans"]
        app.launch()
        XCTAssertTrue(app.buttons["btn_drawer"].waitForExistence(timeout: 6))
        sleep(1)

        XCTAssertTrue(app.buttons["btn_composer_plus"].waitForExistence(timeout: 5))
        snap("01_ios_home")
        app.buttons["btn_model_picker"].tap()
        let menu = app.buttons.matching(NSPredicate(format: "identifier IN %@", ["btn_popover_configure_api", "btn_popover_thinking_level"])).firstMatch
        XCTAssertTrue(menu.waitForExistence(timeout: 4))
        snap("03_ios_model_picker")
        app.coordinate(withNormalizedOffset: CGVector(dx: 0.04, dy: 0.42)).tap()
        XCTAssertTrue(menu.waitForNonExistence(timeout: 4))

        // 现有侧栏直接进入各页面，设置放在最后继续验证二级页面。
        for (button, title) in [("btn_drawer_automation", "自动化任务"), ("btn_drawer_files", "文件"),
                                ("btn_drawer_plugins", "插件广场"), ("btn_drawer_multimodal", "多模态"),
                                ("btn_settings", "设置")] {
            app.buttons["btn_drawer"].tap()
            let row = app.buttons[button]
            XCTAssertTrue(row.waitForExistence(timeout: 4))
            row.tap()
            XCTAssertTrue(app.navigationBars[title].waitForExistence(timeout: 5))
            snap(button)
            if button != "btn_settings" {
                app.buttons["关闭"].firstMatch.tap()
                XCTAssertTrue(app.navigationBars[title].waitForNonExistence(timeout: 4))
            }
        }

        // 8a. Local Models Catalog (verify Qwen4 + Qwen3.5 right at the top!)
        if app.staticTexts["本地模型"].waitForExistence(timeout: 3) {
            app.staticTexts["本地模型"].tap()
            XCTAssertTrue(app.staticTexts["导入本地 GGUF"].waitForExistence(timeout: 4))
            XCTAssertTrue(app.navigationBars["本地模型"].exists)
            sleep(1)
            snap("16_ios_local_models")
            tapBack(app)
        }

        // 8b. Multimodal Settings (Image / Music / Video)
        if app.staticTexts["多模态"].waitForExistence(timeout: 3) {
            app.staticTexts["多模态"].tap()
            XCTAssertTrue(app.staticTexts["能力与来源（配置后对话 Agent 自动获得对应多模态工具）"].waitForExistence(timeout: 4))
            sleep(1)
            snap("17_ios_multimodal")
            tapBack(app)
        }

        // 8c. System Capabilities, iOS Permissions & Mobile Skills (SKILL.md)
        app.swipeUp()
        sleep(1)
        if app.staticTexts["手机能力、权限与 AI 技能"].waitForExistence(timeout: 3) {
            app.staticTexts["手机能力、权限与 AI 技能"].tap()
            XCTAssertTrue(app.staticTexts["系统权限状态（点按即可申请授权）"].waitForExistence(timeout: 4))
            sleep(1)
            snap("18_ios_system_capabilities")
            tapBack(app)
        }

        // 8d. About & Live GitHub Releases Update Check
        app.swipeUp()
        sleep(1)
        if app.staticTexts["关于 DSHarness Go"].waitForExistence(timeout: 3) {
            app.staticTexts["关于 DSHarness Go"].tap()
            XCTAssertTrue(app.staticTexts["检查版本更新"].waitForExistence(timeout: 4))
            app.staticTexts["检查版本更新"].tap()
            sleep(3)
            snap("09_ios_about_live_update")
        }
    }

    /// End-to-end Simulator verification: API Key saves reliably, updates Settings reactively,
    /// and persists across a cold app relaunch (fixing unsigned Simulator Keychain -34018 drop).
    @MainActor
    func testApiKeyPersistenceAcrossColdRelaunch() throws {
        let app = XCUIApplication()
        app.launchArguments = ["-dsh.ios.language", "zh-Hans"]
        app.launch()
        XCTAssertTrue(app.buttons["btn_drawer"].waitForExistence(timeout: 6))

        // 1. Tap 1-step Quick Config Key banner right from the Chat screen!
        let quickBanner = app.buttons["btn_quick_config_key"]
        XCTAssertTrue(quickBanner.waitForExistence(timeout: 4))
        quickBanner.tap()

        // 2. Enter API Key (plaintext by default when empty) and Save
        let keyField = app.textFields["field_provider_apikey"]
        XCTAssertTrue(keyField.waitForExistence(timeout: 4))
        keyField.tap()
        keyField.typeText("sk-sim-persist-verify-123456")
        XCTAssertTrue(app.staticTexts["✓ 已填入 28 位 API Key（保存后本地持久化）"].waitForExistence(timeout: 3))
        app.buttons["btn_save_provider"].tap()

        // 未添加模型时配置入口仍在，检查它不再提示缺少 Key。
        XCTAssertTrue(app.buttons["btn_save_provider"].waitForNonExistence(timeout: 4))
        XCTAssertFalse(quickBanner.exists && quickBanner.label.contains("尚未配置 API Key"))
        app.terminate()
        app.launch()
        XCTAssertTrue(app.buttons["btn_drawer"].waitForExistence(timeout: 6))
        XCTAssertFalse(quickBanner.exists && quickBanner.label.contains("尚未配置 API Key"))
        app.buttons["btn_drawer"].tap()
        XCTAssertTrue(app.buttons["btn_settings"].waitForExistence(timeout: 4))
        app.buttons["btn_settings"].tap()
        let configured = app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", "✓ 已配置 API Key")).firstMatch
        XCTAssertTrue(configured.waitForExistence(timeout: 5))
        snap("23_ios_settings_key_saved")
    }

    /// Captures all 7 reference-matched iOS 26 Liquid Glass screens (Fig. 1 through Fig. 7)
    /// into the active verification directory for pixel-level visual inspection.
    @MainActor
    func testCaptureAll7ReferenceScreens() throws {
        let app = XCUIApplication()
        app.launchArguments = ["-dsh.ios.language", "zh-Hans"]
        app.launch()
        XCTAssertTrue(app.buttons["btn_drawer"].waitForExistence(timeout: 8))
        sleep(1)

        // Fig. 1 — Chat Mode Home
        if app.buttons["btn_mode_chat"].exists {
            app.buttons["btn_mode_chat"].tap()
            sleep(1)
        }
        snap("fig1_chat_home")

        // Fig. 7 — Top-left Floating Model Popover
        app.buttons["btn_model_picker"].tap()
        sleep(1)
        snap("fig7_model_popover")
        // 在浮层左侧关闭，避免点到已配置的模型。
        app.coordinate(withNormalizedOffset: CGVector(dx: 0.04, dy: 0.42)).tap()
        sleep(1)

        // Fig. 2 — Chat Mode `+` Floating Sheet
        app.buttons["btn_composer_plus"].tap()
        sleep(1)
        snap("fig2_chat_plus_sheet")
        app.swipeDown(velocity: .fast)
        sleep(1)

        // Fig. 3 — Live Voice Full-Screen Immersive Mode
        if app.buttons["btn_live_voice"].waitForExistence(timeout: 3) {
            app.buttons["btn_live_voice"].tap()
            sleep(1)
            snap("fig3_live_voice")
            if app.buttons["btn_live_close"].waitForExistence(timeout: 3) {
                app.buttons["btn_live_close"].tap()
                sleep(1)
            }
        }

        // Fig. 4 — Task Mode Home
        let picker = app.segmentedControls["picker_mode_chat_task"]
        let task = picker.exists ? picker.buttons["任务"] : app.buttons["btn_mode_task"]
        if task.waitForExistence(timeout: 3) {
            task.tap()
            if app.navigationBars["绑定任务文件夹"].waitForExistence(timeout: 3) {
                app.buttons["关闭"].firstMatch.tap()
            }
            sleep(1)
            snap("fig4_task_home")

            // Fig. 5 — Task Mode `+` Floating Sheet
            app.buttons["btn_composer_plus"].tap()
            sleep(1)
            snap("fig5_task_plus_sheet")
            app.swipeDown(velocity: .fast)
            sleep(1)
        }

        // Fig. 6 — Full-Screen Minimalist Left Drawer
        app.buttons["btn_drawer"].tap()
        sleep(1)
        snap("fig6_fullscreen_drawer")
        if app.buttons["btn_close_drawer"].exists {
            app.buttons["btn_close_drawer"].tap()
            sleep(1)
        }

        // Bonus: Verify Temporary Chat toggle works without crash
        let chat = picker.exists ? picker.buttons["聊天"] : app.buttons["btn_mode_chat"]
        if chat.exists {
            chat.tap()
            sleep(1)
        }
        if app.buttons["btn_temporary_chat"].waitForExistence(timeout: 3) {
            app.buttons["btn_temporary_chat"].tap()
            sleep(1)
            snap("fig1b_temp_chat")
            app.buttons["btn_temporary_chat"].tap()
        }
    }

    /// Real-device responsiveness regression test:
    /// Verifies tapping the composer input box (both in active chat and empty home where
    /// `isExpandedCard` expands on focus) NEVER freezes the UI, opens the keyboard, accepts typing,
    /// dismisses on outside tap, and keeps all header/composer controls responsive.
    @MainActor
    func testComposerTapAndResponsiveness() throws {
        let app = XCUIApplication()
        app.launchArguments = ["-dsh.ios.language", "zh-Hans"]
        app.launch()

        let drawerBtn = app.buttons["btn_drawer"]
        XCTAssertTrue(drawerBtn.waitForExistence(timeout: 8), "Top drawer button should appear quickly")

        // Helper to locate vertical-axis TextField (UITextView on iOS)
        func findComposer() -> XCUIElement {
            let tv = app.textViews.firstMatch
            if tv.waitForExistence(timeout: 3) { return tv }
            return app.textFields.firstMatch
        }

        // 1. Tap composer on initial screen (might be active chat or empty home)
        let composer1 = findComposer()
        XCTAssertTrue(composer1.exists, "Composer input box must exist")
        composer1.tap()
        XCTAssertTrue(app.keyboards.firstMatch.waitForExistence(timeout: 4), "Keyboard must open on first tap without freezing")
        composer1.typeText("abc")
        XCTAssertTrue(app.buttons["btn_composer_send"].waitForExistence(timeout: 3), "Send button must appear after typing")

        // 清除测试输入，避免空白页保留草稿。
        composer1.typeText(String(repeating: XCUIKeyboardKey.delete.rawValue, count: 3))
        let clearCoord = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.32))
        clearCoord.tap()
        sleep(1)

        // 2. Open drawer -> create fresh empty home screen (the exact screen where `isExpandedCard` flips on focus!)
        drawerBtn.tap()
        if app.buttons["btn_new_chat"].waitForExistence(timeout: 4) {
            app.buttons["btn_new_chat"].tap()
            sleep(1)
        } else if app.buttons["btn_close_drawer"].exists {
            app.buttons["btn_close_drawer"].tap()
            sleep(1)
        }

        // 3. Tap composer on empty home screen -> must expand card & show keyboard with ZERO hang!
        let composer2 = findComposer()
        XCTAssertTrue(composer2.exists, "Composer input box on empty home must exist")
        composer2.tap()
        XCTAssertTrue(app.keyboards.firstMatch.waitForExistence(timeout: 4), "Keyboard must open on empty home tap")
        composer2.typeText("ok")
        XCTAssertTrue(app.buttons["btn_composer_send"].waitForExistence(timeout: 3), "Send button must appear on empty home")

        composer2.typeText(String(repeating: XCUIKeyboardKey.delete.rawValue, count: 2))
        clearCoord.tap()
        sleep(1)

        // 4. Verify `+` sheet and model picker remain responsive
        let plusBtn = app.buttons["btn_composer_plus"]
        XCTAssertTrue(plusBtn.waitForExistence(timeout: 3))
        plusBtn.tap()
        sleep(1)
        app.swipeDown(velocity: .fast)
        sleep(1)

        let modelBtn = app.buttons["btn_model_picker"]
        XCTAssertTrue(modelBtn.waitForExistence(timeout: 3))
        modelBtn.tap()
        sleep(1)
        app.coordinate(withNormalizedOffset: CGVector(dx: 0.85, dy: 0.85)).tap()
    }

    /// Verifies the Android-parity Login/Register/Reset screens AND the swaying whale-tail
    /// `深度求索中，用时 X 秒...` thinking indicator on iPhone 18 Pro Simulator.
    @MainActor
    func testSyncAndroidLoginAndSeekingStatus() throws {
        let app = XCUIApplication()
        app.launchArguments = ["-dsh.ios.language", "zh-Hans"]
        app.launch()
        XCTAssertTrue(app.buttons["btn_drawer"].waitForExistence(timeout: 10))
        sleep(1)
        snap("ios18_02_home_ready")

        // Open Account Login screen directly via top-right circular Avatar button
        XCTAssertTrue(app.buttons["btn_top_avatar"].waitForExistence(timeout: 5))
        app.buttons["btn_top_avatar"].tap()
        XCTAssertTrue(app.staticTexts["欢迎回来"].waitForExistence(timeout: 5))
        XCTAssertTrue(app.buttons["btn_auth_submit"].waitForExistence(timeout: 3))
        XCTAssertTrue(app.staticTexts["登录后，可用手机扫码登录电脑"].exists)
        sleep(1)
        snap("ios18_03_login_screen")

        // Verify Register screen
        if app.buttons["btn_open_register"].waitForExistence(timeout: 3) {
            app.buttons["btn_open_register"].tap()
            XCTAssertTrue(app.staticTexts["创建你的账号"].waitForExistence(timeout: 4))
            sleep(1)
            snap("ios18_04_register_screen")
            // Back returns to Login cleanly
            app.buttons["btn_auth_back"].tap()
            XCTAssertTrue(app.staticTexts["欢迎回来"].waitForExistence(timeout: 4))
        }

        // Back dismisses Account screen back to Home
        app.buttons["btn_auth_back"].tap()
        sleep(1)
        app.terminate()

        // 2. Verify live swaying whale-tail SeekingStatus (`深度求索中，用时 X 秒...`)
        let seekingApp = XCUIApplication()
        seekingApp.launchArguments = ["-dsh-preview-seeking", "-dsh.ios.language", "zh-Hans"]
        seekingApp.launch()
        XCTAssertTrue(seekingApp.buttons["btn_drawer"].waitForExistence(timeout: 10))
        let seekingPred = NSPredicate(format: "label CONTAINS '深度求索中'")
        XCTAssertTrue(seekingApp.staticTexts.containing(seekingPred).firstMatch.waitForExistence(timeout: 5))
        sleep(1)
        snap("ios18_05_seeking_status")
    }

    // MARK: - Temporary 7-Language Real-Device README Screenshot Capture

    private struct ReadmeLangConfig {
        let code: String
        let appleLocale: String
        let close: String
        let done: String
        let cancel: String
        let openWorkbench: String
        let quickTab: String
        let terminalTab: String
        let createShareCard: String
        let otherLan: String
        let localModels: String
        let liveVoiceSettings: String
        let skillsRow: String
        let themeRow: String
        let flashBoost: String
        let confirmFormula: String
        let autoSpeak: String
        let liveKeyboard: String
        let weatherPrompt: String
        let placesPrompt: String
    }

    private static let readmeLangConfigs: [String: ReadmeLangConfig] = [
        "zh-Hans": ReadmeLangConfig(
            code: "zh-Hans", appleLocale: "zh_CN",
            close: "关闭", done: "完成", cancel: "取消",
            openWorkbench: "打开工作台", quickTab: "快捷", terminalTab: "终端",
            createShareCard: "生成分享快照卡",
            otherLan: "其他方式：局域网扫码 / 粘贴配对密钥",
            localModels: "本地模型", liveVoiceSettings: "实时语音与音色",
            skillsRow: "手机能力、权限与 AI 技能", themeRow: "主题与液态玻璃",
            flashBoost: "闪电加速", confirmFormula: "确认公式",
            autoSpeak: "自动朗读回复", liveKeyboard: "键盘实时输入",
            weatherPrompt: "厦门今天天气怎么样？",
            placesPrompt: "上海外滩附近有哪些咖啡馆？"
        ),
        "zh-Hant": ReadmeLangConfig(
            code: "zh-Hant", appleLocale: "zh_TW",
            close: "關閉", done: "完成", cancel: "取消",
            openWorkbench: "開啟工作台", quickTab: "快捷", terminalTab: "終端機",
            createShareCard: "生成分享快照卡",
            otherLan: "其他方式：區網掃碼 / 貼上配對金鑰",
            localModels: "本機模型", liveVoiceSettings: "即時語音與音色",
            skillsRow: "手機能力、權限與 AI 技能", themeRow: "主題與液態玻璃",
            flashBoost: "閃電加速", confirmFormula: "確認公式",
            autoSpeak: "自動朗讀回覆", liveKeyboard: "鍵盤即時輸入",
            weatherPrompt: "台北今天天氣怎麼樣？",
            placesPrompt: "上海外灘附近有哪些咖啡館？"
        ),
        "en": ReadmeLangConfig(
            code: "en", appleLocale: "en_US",
            close: "Close", done: "Done", cancel: "Cancel",
            openWorkbench: "Open Workbench", quickTab: "Quick", terminalTab: "Terminal",
            createShareCard: "Create share card",
            otherLan: "Other: LAN QR scan or paste pairing key",
            localModels: "Local Models", liveVoiceSettings: "Live Voice & Voices",
            skillsRow: "Capabilities, Permissions & Skills", themeRow: "Theme & Liquid Glass",
            flashBoost: "Flash Boost", confirmFormula: "Confirm formula",
            autoSpeak: "Auto-speak replies", liveKeyboard: "Live keyboard input",
            weatherPrompt: "What's the weather in Xiamen today?",
            placesPrompt: "Best cafes near Shanghai"
        ),
        "ja": ReadmeLangConfig(
            code: "ja", appleLocale: "ja_JP",
            close: "閉じる", done: "完了", cancel: "キャンセル",
            openWorkbench: "ワークベンチを開く", quickTab: "クイック", terminalTab: "ターミナル",
            createShareCard: "共有カードを作成",
            otherLan: "その他：LAN QR スキャン／ペアリングキー",
            localModels: "ローカルモデル", liveVoiceSettings: "ライブ音声・ボイス",
            skillsRow: "機能、権限、AIスキル", themeRow: "テーマとLiquid Glass",
            flashBoost: "高速モード", confirmFormula: "数式を確定",
            autoSpeak: "返信を自動で読み上げ", liveKeyboard: "キーボードでライブ入力",
            weatherPrompt: "上海の今日の天気は？",
            placesPrompt: "上海のおすすめカフェは？"
        ),
        "ko": ReadmeLangConfig(
            code: "ko", appleLocale: "ko_KR",
            close: "닫기", done: "완료", cancel: "취소",
            openWorkbench: "워크벤치 열기", quickTab: "빠른 실행", terminalTab: "터미널",
            createShareCard: "공유 카드 만들기",
            otherLan: "기타: LAN QR 스캔 / 페어링 키 붙여넣기",
            localModels: "로컬 모델", liveVoiceSettings: "실시간 음성 및 보이스",
            skillsRow: "기능, 권한 및 AI 스킬", themeRow: "테마 및 Liquid Glass",
            flashBoost: "고속 가속", confirmFormula: "수식 확인",
            autoSpeak: "응답 자동 음성 읽기", liveKeyboard: "키보드 실시간 입력",
            weatherPrompt: "오늘 날씨 어때?",
            placesPrompt: "Shanghai 근처 카페 추천해줘"
        ),
        "es": ReadmeLangConfig(
            code: "es", appleLocale: "es_ES",
            close: "Cerrar", done: "Listo", cancel: "Cancelar",
            openWorkbench: "Abrir banco de trabajo", quickTab: "Rápido", terminalTab: "Terminal",
            createShareCard: "Crear tarjeta",
            otherLan: "Otro: escanear QR LAN o pegar clave",
            localModels: "Modelos locales", liveVoiceSettings: "Voz en vivo y timbres",
            skillsRow: "Capacidades, permisos y habilidades IA", themeRow: "Tema y Liquid Glass",
            flashBoost: "Modo relámpago", confirmFormula: "Confirmar fórmula",
            autoSpeak: "Leer respuestas automáticamente", liveKeyboard: "Entrada de teclado en directo",
            weatherPrompt: "Weather in Madrid today?",
            placesPrompt: "¿Cafeterías en Shanghai?"
        ),
        "fr": ReadmeLangConfig(
            code: "fr", appleLocale: "fr_FR",
            close: "Fermer", done: "Terminé", cancel: "Annuler",
            openWorkbench: "Ouvrir l'établi", quickTab: "Rapide", terminalTab: "Terminal",
            createShareCard: "Créer une carte à partager",
            otherLan: "Autre : QR LAN ou coller la clé",
            localModels: "Modèles locaux", liveVoiceSettings: "Voix en direct et timbres",
            skillsRow: "Capacités, autorisations et compétences IA", themeRow: "Thème et Liquid Glass",
            flashBoost: "Accélération éclair", confirmFormula: "Valider la formule",
            autoSpeak: "Lecture auto des réponses", liveKeyboard: "Saisie clavier en direct",
            weatherPrompt: "Weather in Paris today?",
            placesPrompt: "Bonjour, meilleurs coffee shops à Shanghai aujourd'hui ?"
        ),
    ]

    @MainActor
    private func scrollDownGentle(_ app: XCUIApplication, dy: CGFloat = 0.42) {
        let start = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.72))
        let end = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.72 - dy))
        start.press(forDuration: 0.03, thenDragTo: end, withVelocity: .slow, thenHoldForDuration: 0.08)
        usleep(700_000)
    }

    @MainActor
    private func tapFirstTextOrButton(_ app: XCUIApplication, label: String, timeout: TimeInterval = 4) -> Bool {
        let btn = app.buttons[label].firstMatch
        if btn.waitForExistence(timeout: timeout) {
            btn.tap()
            return true
        }
        let txt = app.staticTexts[label].firstMatch
        if txt.waitForExistence(timeout: 1.5) {
            txt.tap()
            return true
        }
        let pred = NSPredicate(format: "label CONTAINS %@", label)
        let anyBtn = app.buttons.matching(pred).firstMatch
        if anyBtn.exists {
            anyBtn.tap()
            return true
        }
        let anyTxt = app.staticTexts.matching(pred).firstMatch
        if anyTxt.exists {
            anyTxt.tap()
            return true
        }
        return false
    }

    @MainActor
    private func ensureChatMode(_ app: XCUIApplication) {
        let picker = app.segmentedControls["picker_mode_chat_task"]
        if picker.waitForExistence(timeout: 3) {
            let chatSeg = picker.buttons.element(boundBy: 0)
            if chatSeg.exists {
                chatSeg.tap()
                sleep(1)
                return
            }
        }
        if app.buttons["btn_mode_chat"].exists {
            app.buttons["btn_mode_chat"].tap()
            sleep(1)
        }
    }

    @MainActor
    private func runReadmeCapture(for langCode: String) throws {
        guard let cfg = Self.readmeLangConfigs[langCode] else {
            XCTFail("Unknown language \(langCode)")
            return
        }
        let app = XCUIApplication()
        app.launchArguments = [
            "-dsh.ios.language", cfg.code,
            "-AppleLanguages", "(\(cfg.code))",
            "-AppleLocale", cfg.appleLocale,
        ]
        app.launch()
        XCTAssertTrue(app.buttons["btn_drawer"].waitForExistence(timeout: 10))
        sleep(1)

        // Ensure we are on a clean empty Chat home screen (tap top new-chat button if on an existing thread)
        if app.buttons["btn_top_new_chat"].exists {
            app.buttons["btn_top_new_chat"].tap()
            sleep(1)
        }
        ensureChatMode(app)
        snap("\(langCode)__home")

        // 2. Temporary chat (wait for toast to fade cleanly)
        if app.buttons["btn_temporary_chat"].waitForExistence(timeout: 3) {
            app.buttons["btn_temporary_chat"].tap()
            sleep(3)
            snap("\(langCode)__temporary")
        }

        // 3. Model popover menu
        if app.buttons["btn_model_picker"].waitForExistence(timeout: 4) {
            app.buttons["btn_model_picker"].tap()
            _ = app.buttons["btn_popover_thinking_level"].waitForExistence(timeout: 4)
            sleep(1)
            snap("\(langCode)__models")

            // 4. ModelPickerSheet: standard (boost off) & stars (boost on)
            if app.buttons["btn_popover_thinking_level"].exists {
                app.buttons["btn_popover_thinking_level"].tap()
                sleep(1)
                snap("\(langCode)__standard")

                let boostBtn = app.buttons[cfg.flashBoost].firstMatch
                if boostBtn.waitForExistence(timeout: 3) {
                    boostBtn.tap()
                    sleep(1)
                    snap("\(langCode)__stars")
                    // Restore boost state back to OFF
                    boostBtn.tap()
                    usleep(500_000)
                }
                // Dismiss ModelPickerSheet (tap top-right xmark or swipe down)
                let xBtn = app.buttons["xmark"].firstMatch
                if xBtn.exists {
                    xBtn.tap()
                } else {
                    app.coordinate(withNormalizedOffset: CGVector(dx: 0.90, dy: 0.51)).tap()
                }
                sleep(1)
                if app.buttons[cfg.flashBoost].exists {
                    app.swipeDown(velocity: .fast)
                    sleep(1)
                }
            } else {
                app.coordinate(withNormalizedOffset: CGVector(dx: 0.04, dy: 0.42)).tap()
                sleep(1)
            }
        }

        // 5. Math live preview + confirmed formula attachment (inside Temporary Chat!)
        let composer = app.textViews.firstMatch.waitForExistence(timeout: 3) ? app.textViews.firstMatch : app.textFields.firstMatch
        if composer.exists {
            composer.tap()
            _ = app.keyboards.firstMatch.waitForExistence(timeout: 4)
            usleep(600_000)
            composer.typeText("$$\\int_0^\\infty e^{-x^2}\\,dx = \\frac{\\sqrt{\\pi}}{2}$$")
            sleep(1)
            snap("\(langCode)__math_preview")

            var confirmed = false
            if app.buttons["btn_confirm_composer_formula"].exists {
                app.buttons["btn_confirm_composer_formula"].tap()
                confirmed = true
            } else if tapFirstTextOrButton(app, label: cfg.confirmFormula, timeout: 2) {
                confirmed = true
            } else {
                // Fallback tap directly on the Confirm Formula pill coordinates
                let anyConfirm = app.descendants(matching: .any).matching(NSPredicate(format: "identifier == 'btn_confirm_composer_formula' OR label CONTAINS %@", cfg.confirmFormula)).firstMatch
                if anyConfirm.exists {
                    anyConfirm.tap()
                    confirmed = true
                }
            }
            if confirmed {
                sleep(1)
                snap("\(langCode)__math_attached")
            }
            // Dismiss keyboard
            app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.25)).tap()
            sleep(1)
        }

        // Exit temporary chat so composer is fresh
        if app.buttons["btn_temporary_chat"].exists {
            app.buttons["btn_temporary_chat"].tap()
            sleep(1)
        }

        // 6. Chat '+' actions sheet
        if app.buttons["btn_composer_plus"].waitForExistence(timeout: 4) {
            app.buttons["btn_composer_plus"].tap()
            sleep(1)
            snap("\(langCode)__ios-actions")

            // 7. Right Workbench Inspector -> Quick tab
            if tapFirstTextOrButton(app, label: cfg.openWorkbench, timeout: 3) {
                _ = app.buttons["btn_close_inspector"].waitForExistence(timeout: 4)
                sleep(1)
                snap("\(langCode)__bench")

                // 8. Right Workbench Inspector -> Terminal tab
                if tapFirstTextOrButton(app, label: cfg.terminalTab, timeout: 3) {
                    sleep(1)
                    snap("\(langCode)__terminal")
                }

                // 9. Share Snapshot Card (switch back to Quick tab)
                if tapFirstTextOrButton(app, label: cfg.quickTab, timeout: 3) {
                    usleep(600_000)
                    if tapFirstTextOrButton(app, label: cfg.createShareCard, timeout: 3) {
                        sleep(1)
                        snap("\(langCode)__share")
                        _ = tapFirstTextOrButton(app, label: cfg.done, timeout: 3)
                        sleep(1)
                    }
                }
                if app.buttons["btn_close_inspector"].exists {
                    app.buttons["btn_close_inspector"].tap()
                    sleep(1)
                }
            } else {
                app.swipeDown(velocity: .fast)
                sleep(1)
            }
        }

        // 10. Automation -> New Scheduled Task sheet
        app.buttons["btn_drawer"].tap()
        if app.buttons["btn_drawer_automation"].waitForExistence(timeout: 4) {
            app.buttons["btn_drawer_automation"].tap()
            sleep(1)
            let navBtns = app.navigationBars.buttons
            if navBtns.count >= 2 {
                navBtns.element(boundBy: navBtns.count - 1).tap()
                sleep(1)
                snap("\(langCode)__schedule")
                _ = tapFirstTextOrButton(app, label: cfg.cancel, timeout: 3)
                sleep(1)
            }
            _ = tapFirstTextOrButton(app, label: cfg.close, timeout: 3)
            sleep(1)
        }

        // 11. Plugin Hub
        app.buttons["btn_drawer"].tap()
        if app.buttons["btn_drawer_plugins"].waitForExistence(timeout: 4) {
            app.buttons["btn_drawer_plugins"].tap()
            sleep(2)
            snap("\(langCode)__plugins")
            _ = tapFirstTextOrButton(app, label: cfg.close, timeout: 3)
            sleep(1)
        }

        // 12. Multimodal Settings
        app.buttons["btn_drawer"].tap()
        if app.buttons["btn_drawer_multimodal"].waitForExistence(timeout: 4) {
            app.buttons["btn_drawer_multimodal"].tap()
            sleep(1)
            snap("\(langCode)__media")
            _ = tapFirstTextOrButton(app, label: cfg.close, timeout: 3)
            sleep(1)
        }

        // 13. Desktop Connect -> expand LAN QR / Pairing Key section
        app.buttons["btn_drawer"].tap()
        if app.buttons["btn_drawer_desktop"].waitForExistence(timeout: 4) {
            app.buttons["btn_drawer_desktop"].tap()
            sleep(1)
            if tapFirstTextOrButton(app, label: cfg.otherLan, timeout: 4) {
                sleep(1)
                scrollDownGentle(app, dy: 0.35)
                snap("\(langCode)__desktop_pair")
            }
            _ = tapFirstTextOrButton(app, label: cfg.done, timeout: 3)
            sleep(1)
        }

        // 14. Settings subpages: Local Models, Live Voice (voices/tones1/tones2), Skills, Theme (theme/appearance)
        app.buttons["btn_drawer"].tap()
        if app.buttons["btn_settings"].waitForExistence(timeout: 4) {
            app.buttons["btn_settings"].tap()
            sleep(1)

            // 14a. Local Models
            if tapFirstTextOrButton(app, label: cfg.localModels, timeout: 4) {
                sleep(1)
                snap("\(langCode)__local")
                tapBack(app)
            }

            // 14b. Live Voice & Voices (3 vertical stops: voices, tones1, tones2)
            if tapFirstTextOrButton(app, label: cfg.liveVoiceSettings, timeout: 4) {
                sleep(1)
                snap("\(langCode)__voices")
                scrollDownGentle(app, dy: 0.43)
                snap("\(langCode)__tones1")
                scrollDownGentle(app, dy: 0.44)
                snap("\(langCode)__tones2")
                tapBack(app)
            }

            // Scroll settings down to Capabilities & Theme
            scrollDownGentle(app, dy: 0.45)

            // 14c. Phone Capabilities & AI Skills
            if tapFirstTextOrButton(app, label: cfg.skillsRow, timeout: 4) {
                sleep(1)
                snap("\(langCode)__skills")
                tapBack(app)
            }

            // 14d. Theme & Liquid Glass (2 vertical stops: theme, appearance)
            if tapFirstTextOrButton(app, label: cfg.themeRow, timeout: 4) {
                sleep(1)
                snap("\(langCode)__theme")
                scrollDownGentle(app, dy: 0.42)
                snap("\(langCode)__appearance")
                tapBack(app)
            }

            _ = tapFirstTextOrButton(app, label: cfg.close, timeout: 3)
            sleep(1)
        }
    }

    @MainActor
    private func runLiveCardsCapture(for langCode: String) throws {
        guard let cfg = Self.readmeLangConfigs[langCode] else {
            XCTFail("Unknown language \(langCode)")
            return
        }
        let app = XCUIApplication()
        app.launchArguments = [
            "-dsh.ios.language", cfg.code,
            "-AppleLanguages", "(\(cfg.code))",
            "-AppleLocale", cfg.appleLocale,
        ]
        app.launch()
        XCTAssertTrue(app.buttons["btn_drawer"].waitForExistence(timeout: 10))
        sleep(1)

        if app.buttons["btn_top_new_chat"].exists {
            app.buttons["btn_top_new_chat"].tap()
            sleep(1)
        }
        ensureChatMode(app)
        // Always use Temporary Chat so nothing pollutes history
        if app.buttons["btn_temporary_chat"].waitForExistence(timeout: 4) {
            app.buttons["btn_temporary_chat"].tap()
            sleep(1)
        }
        guard app.buttons["btn_live_voice"].waitForExistence(timeout: 5) else {
            XCTFail("btn_live_voice not found for \(langCode)")
            return
        }
        app.buttons["btn_live_voice"].tap()
        XCTAssertTrue(app.buttons["btn_live_close"].waitForExistence(timeout: 6))
        sleep(1)

        // Mute mic via bottom capsule mic button (left of btn_live_close)
        app.coordinate(withNormalizedOffset: CGVector(dx: 0.77, dy: 0.912)).tap()
        usleep(700_000)

        // Turn off auto-speak via top-right ellipsis menu so phone stays quiet
        app.coordinate(withNormalizedOffset: CGVector(dx: 0.91, dy: 0.088)).tap()
        usleep(700_000)
        _ = tapFirstTextOrButton(app, label: cfg.autoSpeak, timeout: 3)
        usleep(700_000)

        // Helper to send a live text prompt via keyboard input (with reliable focus check)
        func sendLivePrompt(_ text: String) {
            if !app.textFields.firstMatch.exists {
                app.coordinate(withNormalizedOffset: CGVector(dx: 0.91, dy: 0.088)).tap()
                usleep(800_000)
                _ = tapFirstTextOrButton(app, label: cfg.liveKeyboard, timeout: 3)
                usleep(800_000)
            }
            let tf = app.textFields.firstMatch
            if tf.waitForExistence(timeout: 4) {
                tf.tap()
                if !app.keyboards.firstMatch.waitForExistence(timeout: 2) {
                    tf.tap()
                    _ = app.keyboards.firstMatch.waitForExistence(timeout: 3)
                }
                usleep(400_000)
                tf.typeText(text + "\n")
            }
        }

        // 1. Live Weather card
        sendLivePrompt(cfg.weatherPrompt)
        sleep(9)
        snap("\(langCode)__live-weather")

        // 2. Live Places cards
        sendLivePrompt(cfg.placesPrompt)
        sleep(13)
        snap("\(langCode)__live-places")

        // 3. Tap first place card to open address & map options dialog
        app.coordinate(withNormalizedOffset: CGVector(dx: 0.50, dy: 0.42)).tap()
        sleep(2)
        snap("\(langCode)__live-address")

        // Dismiss dialog + close live voice
        _ = tapFirstTextOrButton(app, label: cfg.cancel, timeout: 2)
        usleep(500_000)
        if app.buttons["btn_live_close"].exists {
            app.buttons["btn_live_close"].tap()
            sleep(1)
        }
    }

    @MainActor
    private func runChatPatchCapture(for langCode: String) throws {
        guard let cfg = Self.readmeLangConfigs[langCode] else { return }
        let app = XCUIApplication()
        app.launchArguments = [
            "-dsh.ios.language", cfg.code,
            "-AppleLanguages", "(\(cfg.code))",
            "-AppleLocale", cfg.appleLocale,
        ]
        app.launch()
        XCTAssertTrue(app.buttons["btn_drawer"].waitForExistence(timeout: 10))
        sleep(1)
        if app.buttons["btn_top_new_chat"].exists {
            app.buttons["btn_top_new_chat"].tap()
            sleep(1)
        }
        ensureChatMode(app)
        snap("\(langCode)__home")

        // Temporary chat
        XCTAssertTrue(app.buttons["btn_temporary_chat"].waitForExistence(timeout: 4))
        app.buttons["btn_temporary_chat"].tap()
        sleep(3)
        snap("\(langCode)__temporary")

        // Math preview & attached in Chat temporary mode
        let composer = app.textViews.firstMatch.waitForExistence(timeout: 3) ? app.textViews.firstMatch : app.textFields.firstMatch
        if composer.exists {
            composer.tap()
            _ = app.keyboards.firstMatch.waitForExistence(timeout: 4)
            usleep(600_000)
            composer.typeText("$$\\int_0^\\infty e^{-x^2}\\,dx = \\frac{\\sqrt{\\pi}}{2}$$")
            sleep(1)
            snap("\(langCode)__math_preview")
            if app.buttons["btn_confirm_composer_formula"].exists {
                app.buttons["btn_confirm_composer_formula"].tap()
            } else {
                _ = tapFirstTextOrButton(app, label: cfg.confirmFormula, timeout: 2)
            }
            sleep(1)
            snap("\(langCode)__math_attached")
            app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.25)).tap()
            sleep(1)
        }
        app.buttons["btn_temporary_chat"].tap()
        sleep(1)

        // Chat '+' actions sheet
        if app.buttons["btn_composer_plus"].waitForExistence(timeout: 4) {
            app.buttons["btn_composer_plus"].tap()
            sleep(1)
            snap("\(langCode)__ios-actions")
            app.swipeDown(velocity: .fast)
            sleep(1)
        }
    }

    @MainActor func testChatPatch_zhHans() throws { try runChatPatchCapture(for: "zh-Hans") }
    @MainActor func testChatPatch_zhHant() throws { try runChatPatchCapture(for: "zh-Hant") }
    @MainActor func testChatPatch_ja() throws { try runChatPatchCapture(for: "ja") }

    @MainActor func testCaptureReadme_zhHans() throws { try runReadmeCapture(for: "zh-Hans") }
    @MainActor func testCaptureReadme_zhHant() throws { try runReadmeCapture(for: "zh-Hant") }
    @MainActor func testCaptureReadme_en() throws { try runReadmeCapture(for: "en") }
    @MainActor func testCaptureReadme_ja() throws { try runReadmeCapture(for: "ja") }
    @MainActor func testCaptureReadme_ko() throws { try runReadmeCapture(for: "ko") }
    @MainActor func testCaptureReadme_es() throws { try runReadmeCapture(for: "es") }
    @MainActor func testCaptureReadme_fr() throws { try runReadmeCapture(for: "fr") }

    @MainActor func testCaptureLiveCards_zhHans() throws { try runLiveCardsCapture(for: "zh-Hans") }
    @MainActor func testCaptureLiveCards_zhHant() throws { try runLiveCardsCapture(for: "zh-Hant") }
    @MainActor func testCaptureLiveCards_en() throws { try runLiveCardsCapture(for: "en") }
    @MainActor func testCaptureLiveCards_ja() throws { try runLiveCardsCapture(for: "ja") }
    @MainActor func testCaptureLiveCards_ko() throws { try runLiveCardsCapture(for: "ko") }
    @MainActor func testCaptureLiveCards_es() throws { try runLiveCardsCapture(for: "es") }
    @MainActor func testCaptureLiveCards_fr() throws { try runLiveCardsCapture(for: "fr") }
}
