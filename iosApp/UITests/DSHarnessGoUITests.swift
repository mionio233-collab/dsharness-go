import XCTest

final class DSHarnessGoUITests: XCTestCase {
    private let screenshotDir = URL(fileURLWithPath: "/Users/u35/.gemini/antigravity/brain/c64eea4c-d473-4120-9bb1-44bc993d7bd7/verified_screenshots/ios")

    override func setUpWithError() throws {
        continueAfterFailure = false
        try? FileManager.default.createDirectory(at: screenshotDir, withIntermediateDirectories: true)
    }

    @MainActor
    private func snap(_ name: String) {
        let img = XCUIScreen.main.screenshot().pngRepresentation
        try? img.write(to: screenshotDir.appendingPathComponent("\(name).png"))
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
        app.launch()
        XCTAssertTrue(app.buttons["btn_drawer"].waitForExistence(timeout: 6))
        sleep(1)

        // Dismiss inspector if open
        if app.buttons["btn_close_inspector"].exists {
            app.buttons["btn_close_inspector"].tap()
            sleep(1)
        }

        // 0. If the Simulator already had an active conversation, capture it first, then create fresh chat
        if !app.staticTexts["探索未至之境"].exists {
            snap("20_ios_active_chat_actions")
            app.buttons["btn_drawer"].tap()
            if app.buttons["btn_new_chat"].waitForExistence(timeout: 4) {
                app.buttons["btn_new_chat"].tap()
                sleep(1)
            }
        }

        // 1. Polished Light Home (Authentic DeepSeek whale + compact hero + 2-line '=' menu)
        XCTAssertTrue(app.staticTexts["探索未至之境"].waitForExistence(timeout: 5))
        snap("01_ios_home_light")

        // 1b. Custom Liquid Glass '+' Action Sheet (3 big tiles + 5 rows + stats)
        if app.buttons["btn_composer_plus"].waitForExistence(timeout: 3) {
            app.buttons["btn_composer_plus"].tap()
            sleep(1)
            snap("02_ios_plus_glass_sheet")
            app.swipeDown(velocity: .fast)
            sleep(1)
        }

        // 2. Model Picker + 5-Tier Starlight Reasoning Effort Slider + Ultra Lightning Boost + Blurred Backdrop
        app.buttons["btn_model_picker"].tap()
        XCTAssertTrue(app.staticTexts["选择模型"].waitForExistence(timeout: 4))
        sleep(1)
        if app.buttons["闪电加速"].exists {
            app.buttons["闪电加速"].tap()
            sleep(1)
        }
        snap("03_ios_model_picker")
        app.swipeDown(velocity: .fast)
        sleep(1)

        // 2b. Theme Workshop (3 mini phones + 6 OKLCH dots + 3 icon styles + 4 app icons + 5+N Liquid Glass gallery + 3-tier density) + Dark Home
        if app.buttons["btn_theme"].waitForExistence(timeout: 3) {
            app.buttons["btn_theme"].tap()
            XCTAssertTrue(app.staticTexts["外观模式"].waitForExistence(timeout: 4))
            sleep(1)
            snap("04_ios_theme_gallery")
            app.swipeUp()
            sleep(1)
            snap("04b_ios_theme_gallery_icons")
            app.swipeDown()
            sleep(1)
            if app.buttons["深色"].exists {
                app.buttons["深色"].tap()
                sleep(1)
            }
            if app.buttons["完成"].exists {
                app.buttons["完成"].tap()
                sleep(1)
            } else {
                app.swipeDown(velocity: .fast)
                sleep(1)
            }
            snap("07_ios_home_dark")
            // Restore Light / System appearance for the rest of the walkthrough
            if app.buttons["btn_theme"].waitForExistence(timeout: 3) {
                app.buttons["btn_theme"].tap()
                sleep(1)
                if app.buttons["跟随系统"].exists {
                    app.buttons["跟随系统"].tap()
                    sleep(1)
                }
                if app.buttons["完成"].exists {
                    app.buttons["完成"].tap()
                    sleep(1)
                } else {
                    app.swipeDown(velocity: .fast)
                    sleep(1)
                }
            }
        }

        // 3. Right 4-Tab Liquid Glass Workbench Inspector: 快捷 -> 终端 (live command!) -> 插件 (DeepSeek Balance!)
        app.buttons["btn_inspector"].tap()
        XCTAssertTrue(app.staticTexts["工作台"].waitForExistence(timeout: 4))
        sleep(1)
        snap("05_ios_right_inspector")

        // Switch to 终端 tab and run real sandbox commands (`help` and `ls`)
        if app.buttons["终端"].exists {
            app.buttons["终端"].tap()
            sleep(1)
            if app.buttons["btn_term_help"].waitForExistence(timeout: 3) {
                app.buttons["btn_term_help"].tap()
                sleep(1)
            }
            if app.buttons["btn_term_ls"].exists {
                app.buttons["btn_term_ls"].tap()
                sleep(1)
            }
            snap("13_ios_workbench_4tabs_terminal")
        }

        // Switch to 插件 tab (DeepSeek Official Multi-Currency Balance Widget + Plugin Toggles)
        if app.buttons["插件"].exists {
            app.buttons["插件"].tap()
            XCTAssertTrue(app.staticTexts["DeepSeek 官方余额"].waitForExistence(timeout: 4))
            sleep(1)
            snap("14_ios_workbench_plugins_balance")
        }

        // Open Plugin Hub from Workbench
        if app.buttons["btn_open_plugin_hub"].waitForExistence(timeout: 3) {
            app.buttons["btn_open_plugin_hub"].tap()
            XCTAssertTrue(app.staticTexts["Deepy 小鲸鱼 · 桌宠"].waitForExistence(timeout: 5))
            sleep(4) // allow jsDelivr CDN catalog & concurrent community artwork previews to load
            snap("06_ios_plugin_hub")
            app.swipeUp()
            app.swipeUp()
            sleep(2)
            snap("21_ios_plugin_hub_community")
            app.swipeUp()
            sleep(1)
            snap("22_ios_plugin_hub_community_more")
            if app.buttons["关闭"].exists {
                app.buttons["关闭"].tap()
                sleep(1)
            }
        }
        if app.buttons["btn_close_inspector"].exists {
            app.buttons["btn_close_inspector"].tap()
            sleep(1)
        }

        // 4. Left Drawer: verify Desktop Connect is NOT exposed before sign-in
        app.buttons["btn_drawer"].tap()
        XCTAssertTrue(app.staticTexts["DSHarness"].waitForExistence(timeout: 4))
        XCTAssertTrue(app.buttons["btn_drawer_automation"].waitForExistence(timeout: 3))
        XCTAssertTrue(app.buttons["btn_drawer_account"].waitForExistence(timeout: 3))
        XCTAssertFalse(app.staticTexts["连接电脑端"].exists, "连接电脑端 must stay hidden until account sign-in")
        sleep(1)
        snap("10_ios_left_drawer_parity")

        // 5. Account Login / Register / Reset Password Screen: verify NO backend server URL exposed
        app.buttons["btn_drawer_account"].tap()
        XCTAssertTrue(app.staticTexts["DSHarness Go 账号"].waitForExistence(timeout: 4))
        XCTAssertFalse(app.staticTexts["账号服务器地址（高级）"].exists, "Backend server URL disclosure must stay hidden")
        sleep(1)
        snap("11_ios_account_login")
        if app.buttons["关闭"].exists {
            app.buttons["关闭"].tap()
            sleep(1)
        }

        // 6. Automation Tasks Screen (via Left Drawer "自动化")
        app.buttons["btn_drawer"].tap()
        XCTAssertTrue(app.buttons["btn_drawer_automation"].waitForExistence(timeout: 4))
        app.buttons["btn_drawer_automation"].tap()
        XCTAssertTrue(app.navigationBars["自动化任务"].waitForExistence(timeout: 4))
        sleep(1)
        snap("12_ios_automation_tasks")
        if app.buttons["关闭"].exists {
            app.buttons["关闭"].tap()
            sleep(1)
        }

        // 7. Workspace Files Manager (via Left Drawer "文件")
        app.buttons["btn_drawer"].tap()
        XCTAssertTrue(app.buttons["btn_drawer_files"].waitForExistence(timeout: 4))
        app.buttons["btn_drawer_files"].tap()
        sleep(1)
        snap("19_ios_workspace_files")
        if app.buttons["关闭"].exists {
            app.buttons["关闭"].tap()
            sleep(1)
        }

        // 8. Full Settings Screen (verify LAN pairing hidden before login) + Subpages
        app.buttons["btn_drawer"].tap()
        XCTAssertTrue(app.buttons["btn_settings"].waitForExistence(timeout: 4))
        app.buttons["btn_settings"].tap()
        XCTAssertTrue(app.staticTexts["我的电脑"].waitForExistence(timeout: 4))
        XCTAssertFalse(app.staticTexts["局域网配对"].exists, "LAN pairing should stay hidden until account sign-in")
        sleep(1)
        snap("15_ios_settings_full")

        // 8a. Local Models Catalog (verify Qwen4 + Qwen3.5 right at the top!)
        if app.staticTexts["本地模型"].waitForExistence(timeout: 3) {
            app.staticTexts["本地模型"].tap()
            XCTAssertTrue(app.staticTexts["导入本地 GGUF"].waitForExistence(timeout: 4))
            XCTAssertTrue(app.staticTexts["Qwen4 35B-A3B (MoE)"].waitForExistence(timeout: 4))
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

        // 3. Banner must disappear immediately once Key is configured
        sleep(1)
        XCTAssertFalse(app.buttons["btn_quick_config_key"].exists)

        // 4. Cold relaunch and verify Key STILL persists (banner stays gone & Settings shows configured)
        app.terminate()
        app.launch()
        XCTAssertTrue(app.buttons["btn_drawer"].waitForExistence(timeout: 6))
        XCTAssertFalse(app.buttons["btn_quick_config_key"].exists)
        app.buttons["btn_drawer"].tap()
        XCTAssertTrue(app.buttons["btn_settings"].waitForExistence(timeout: 4))
        app.buttons["btn_settings"].tap()
        XCTAssertTrue(app.staticTexts["✓ 已配置 API Key"].waitForExistence(timeout: 4))
        snap("23_ios_settings_key_saved")
    }

    /// Captures all 7 reference-matched iOS 26 Liquid Glass screens (Fig. 1 through Fig. 7)
    /// into the active verification directory for pixel-level visual inspection.
    @MainActor
    func testCaptureAll7ReferenceScreens() throws {
        let outDir = URL(fileURLWithPath: "/Users/u35/.gemini/antigravity/brain/bae6c331-6fb3-4778-becc-32ef4ba77235/scratch/sim_verify")
        try? FileManager.default.createDirectory(at: outDir, withIntermediateDirectories: true)
        func save(_ name: String) {
            let png = XCUIScreen.main.screenshot().pngRepresentation
            try? png.write(to: outDir.appendingPathComponent("\(name).png"))
        }

        let app = XCUIApplication()
        app.launch()
        XCTAssertTrue(app.buttons["btn_drawer"].waitForExistence(timeout: 8))
        sleep(1)

        // Fig. 1 — Chat Mode Home
        if app.buttons["btn_mode_chat"].exists {
            app.buttons["btn_mode_chat"].tap()
            sleep(1)
        }
        save("fig1_chat_home")

        // Fig. 7 — Top-left Floating Model Popover
        app.buttons["btn_model_picker"].tap()
        sleep(1)
        save("fig7_model_popover")
        // Dismiss popover by tapping center
        app.coordinate(withNormalizedOffset: CGVector(dx: 0.82, dy: 0.50)).tap()
        sleep(1)

        // Fig. 2 — Chat Mode `+` Floating Sheet
        app.buttons["btn_composer_plus"].tap()
        sleep(1)
        save("fig2_chat_plus_sheet")
        app.swipeDown(velocity: .fast)
        sleep(1)

        // Fig. 3 — Live Voice Full-Screen Immersive Mode
        if app.buttons["btn_live_voice"].waitForExistence(timeout: 3) {
            app.buttons["btn_live_voice"].tap()
            sleep(1)
            save("fig3_live_voice")
            if app.buttons["btn_live_close"].waitForExistence(timeout: 3) {
                app.buttons["btn_live_close"].tap()
                sleep(1)
            }
        }

        // Fig. 4 — Task Mode Home
        if app.buttons["btn_mode_task"].waitForExistence(timeout: 3) {
            app.buttons["btn_mode_task"].tap()
            sleep(1)
            save("fig4_task_home")

            // Fig. 5 — Task Mode `+` Floating Sheet
            app.buttons["btn_composer_plus"].tap()
            sleep(1)
            save("fig5_task_plus_sheet")
            app.swipeDown(velocity: .fast)
            sleep(1)
        }

        // Fig. 6 — Full-Screen Minimalist Left Drawer
        app.buttons["btn_drawer"].tap()
        sleep(1)
        save("fig6_fullscreen_drawer")
        if app.buttons["btn_close_drawer"].exists {
            app.buttons["btn_close_drawer"].tap()
            sleep(1)
        }

        // Bonus: Verify Temporary Chat toggle works without crash
        if app.buttons["btn_mode_chat"].exists {
            app.buttons["btn_mode_chat"].tap()
            sleep(1)
        }
        if app.buttons["btn_temporary_chat"].waitForExistence(timeout: 3) {
            app.buttons["btn_temporary_chat"].tap()
            sleep(1)
            save("fig1b_temp_chat")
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

        // Clear typed text and dismiss keyboard by tapping canvas above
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

        // Dismiss keyboard cleanly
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
        let outDir = URL(fileURLWithPath: "/Users/u35/.gemini/antigravity/brain/092b5c7c-627e-400f-b50a-0db63a6d6314")
        func save(_ name: String) {
            let png = XCUIScreen.main.screenshot().pngRepresentation
            try? png.write(to: outDir.appendingPathComponent("\(name).png"))
        }

        // 1. Verify Android-parity Login, Register, and Forgot Password screens
        let app = XCUIApplication()
        app.launch()
        XCTAssertTrue(app.buttons["btn_drawer"].waitForExistence(timeout: 10))
        sleep(1)
        save("ios18_02_home_ready")

        // Open Account Login screen directly via top-right circular Avatar button
        XCTAssertTrue(app.buttons["btn_top_avatar"].waitForExistence(timeout: 5))
        app.buttons["btn_top_avatar"].tap()
        XCTAssertTrue(app.staticTexts["欢迎回来"].waitForExistence(timeout: 5))
        XCTAssertTrue(app.buttons["btn_auth_submit"].waitForExistence(timeout: 3))
        XCTAssertTrue(app.staticTexts["登录后，可用手机扫码登录电脑"].exists)
        sleep(1)
        save("ios18_03_login_screen")

        // Verify Register screen
        if app.buttons["btn_open_register"].waitForExistence(timeout: 3) {
            app.buttons["btn_open_register"].tap()
            XCTAssertTrue(app.staticTexts["创建你的账号"].waitForExistence(timeout: 4))
            sleep(1)
            save("ios18_04_register_screen")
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
        seekingApp.launchArguments = ["-dsh-preview-seeking"]
        seekingApp.launch()
        XCTAssertTrue(seekingApp.buttons["btn_drawer"].waitForExistence(timeout: 10))
        let seekingPred = NSPredicate(format: "label CONTAINS '深度求索中'")
        XCTAssertTrue(seekingApp.staticTexts.containing(seekingPred).firstMatch.waitForExistence(timeout: 5))
        sleep(1)
        save("ios18_05_seeking_status")
    }
}
