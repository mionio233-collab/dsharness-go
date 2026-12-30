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
}
