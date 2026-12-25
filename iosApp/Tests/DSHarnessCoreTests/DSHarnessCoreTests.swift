import Foundation
import Testing
@testable import DSHarnessCore

@Suite("DSHarnessCore Protocol & Design Tests")
struct DSHarnessCoreTests {

    @Test("OKLCH perceptual accents preserve contrast and retint cleanly")
    func oklchAccentsAndContrast() {
        #expect(DshAccent.presets.count == 6)
        for preset in DshAccent.presets {
            let lightSeed = preset.seedColor(dark: false)
            let darkSeed = preset.seedColor(dark: true)
            #expect(lightSeed.r >= 0 && lightSeed.r <= 1)
            #expect(darkSeed.b >= 0 && darkSeed.b <= 1)
        }
        let derived = DshAccent.derive(from: DshRGB(hex: 0x0EA5E9))
        let contrastLight = DshAccent.contrastRatio(DshRGB(hex: 0xFFFFFF), derived.seed)
        #expect(contrastLight >= 4.4)
    }

    @Test("Desktop pairing parser accepts dsh2 link, dsh1 short key, and legacy base64")
    func desktopPairingParser() throws {
        let hex64 = String(repeating: "a1", count: 32)
        let token43 = String(repeating: "B", count: 43)

        // 1. Official fragment link
        let link = "https://192.168.1.24:8443/mobile-access/pair#instance=\(hex64)&token=\(token43)&trust=private-ca"
        let p1 = try DesktopPairingParser.parse(link)
        #expect(p1.origin == "https://192.168.1.24:8443")
        #expect(p1.instanceId == hex64)
        #expect(p1.token == token43)
        #expect(p1.requiresPrivateCA == true)

        // 2. Short key with explicit origin
        let shortKey = "dsh2.\(hex64).\(token43)"
        #expect(DesktopPairingParser.needsOrigin(shortKey) == true)
        let p2 = try DesktopPairingParser.parse(shortKey, gatewayOrigin: "https://mac.local:9443")
        #expect(p2.origin == "https://mac.local:9443")
        #expect(p2.requiresPrivateCA == true)

        // 3. Rejects HTTP insecure link
        #expect(throws: DesktopPairingError.self) {
            _ = try DesktopPairingParser.parse("http://192.168.1.24/mobile-access/pair#instance=\(hex64)&token=\(token43)")
        }
    }

    @Test("Plugin v2 codec validates Liquid Glass preset and fails closed on unknown fields")
    func pluginSchemaV2FailClosed() throws {
        let validJson = """
        {
          "schemaVersion": 2,
          "id": "go.official.liquid.aurora",
          "name": "极光琉璃 · Liquid Aurora",
          "version": 1,
          "author": "DSHarness Go",
          "minAppVersion": 10100,
          "glassPreset": {
            "variant": "clear",
            "ior": 1.52,
            "frost": 0.42,
            "rimLight": "#FFFFFF",
            "rimDark": "#93C5FD"
          },
          "composerChips": [
            { "label": "深度审查", "prompt": "请审查当前架构", "icon": "code" }
          ]
        }
        """
        let plugin = try GoPluginCodec.decode(validJson)
        #expect(plugin.id == "go.official.liquid.aurora")
        #expect(plugin.capabilities.contains("液态玻璃材质"))
        #expect(plugin.capabilities.contains("快捷胶囊"))

        let merged = DswGlassTokens.floating.applying(plugin.glassPreset)
        #expect(abs(merged.ior - 1.52) < 0.001)

        // Fail closed on unknown root field
        let rogueJson = """
        {
          "schemaVersion": 2,
          "id": "evil.plugin",
          "name": "Evil",
          "author": "Attacker",
          "theme": { "lightAccent": "#112233", "darkAccent": "#445566" },
          "scriptEval": "rm -rf /"
        }
        """
        #expect(throws: GoPluginValidationError.self) {
            _ = try GoPluginCodec.decode(rogueJson)
        }
    }

    @Test("SSE stream parser and <think> splitter handle split tags cleanly")
    func sseAndThinkSplitter() {
        var splitter = ThinkTagStreamSplitter()
        let r1 = splitter.ingest("Hi <thi")
        #expect(r1.content == "Hi ")
        #expect(r1.reasoning == "")
        let r2 = splitter.ingest("nk>deep thought</th")
        #expect(r2.content == "")
        #expect(r2.reasoning == "deep thought")
        let r3 = splitter.ingest("ink>Final answer!")
        #expect(r3.content == "Final answer!")
        #expect(r3.reasoning == "")

        let line = #"data: {"choices":[{"delta":{"reasoning_content":"step 1","content":"ok"}}],"usage":{"total_tokens":42}}"#
        let parsed = OpenAIStreamParser.parseOpenAILine(line)
        #expect(parsed?.reasoningDelta == "step 1")
        #expect(parsed?.contentDelta == "ok")
        #expect(parsed?.totalTokens == 42)
    }

    @Test("DeepSeek chat export importer parses mapping tree with THINK & RESPONSE fragments")
    func deepSeekImporter() throws {
        let json = """
        [
          {
            "title": "SwiftUI 液态玻璃探讨",
            "mapping": {
              "root": { "parent": null, "children": ["n1"] },
              "n1": {
                "parent": "root",
                "children": ["n2"],
                "message": {
                  "fragments": [{ "type": "REQUEST", "content": "怎么用 glassEffect?" }]
                }
              },
              "n2": {
                "parent": "n1",
                "children": [],
                "message": {
                  "model": "deepseek-reasoner",
                  "fragments": [
                    { "type": "THINK", "content": "先确认 iOS 26 API" },
                    { "type": "RESPONSE", "content": "直接使用 .glassEffect(.regular.interactive())。" }
                  ]
                }
              }
            }
          }
        ]
        """
        let imported = try DeepSeekChatImporter.importConversations(from: Data(json.utf8))
        #expect(imported.count == 1)
        #expect(imported[0].title == "SwiftUI 液态玻璃探讨")
        #expect(imported[0].messages.count == 2)
        #expect(imported[0].messages[0].role == .user)
        #expect(imported[0].messages[1].reasoning == "先确认 iOS 26 API")
        #expect(imported[0].messages[1].content.contains("glassEffect"))
    }

    @Test("AppUpdateChecker version comparator handles semantic versions accurately")
    func versionComparator() {
        #expect(AppUpdateChecker.compareVersions("1.1.0", "1.1.0") == .orderedSame)
        #expect(AppUpdateChecker.compareVersions("1.0.12", "v1.1.0") == .orderedAscending)
        #expect(AppUpdateChecker.compareVersions("1.2.0", "1.1.9") == .orderedDescending)
    }

    @Test("Account server normalization, Automation validation, LocalModel mirrors, and Sandbox escape guard")
    func waveOneCoreParityTests() async throws {
        // 1. Account server validation
        let normalized = try AccountClient.normalizeServerURL("https://api.azusan.art/dsh-go-account/")
        #expect(normalized == "https://api.azusan.art/dsh-go-account")
        #expect(throws: AccountClientError.self) {
            _ = try AccountClient.normalizeServerURL("http://evil.example.com/account")
        }

        // 2. Automation validator
        let goodTask = AutomationTaskItem(title: "每日简报", prompt: "总结今日待办", providerId: "p1", model: "deepseek-chat", schedule: .daily, wallTime: "08:30")
        try AutomationValidator.validate(goodTask)
        let badInterval = AutomationTaskItem(title: "太快", prompt: "x", providerId: "p1", model: "m", schedule: .interval, intervalMinutes: 5)
        // intervalMinutes clamps to >= 15 by default, verify invalid wallTime rejects
        var badTime = goodTask
        badTime.wallTime = "25:99"
        #expect(throws: AutomationValidationError.self) {
            try AutomationValidator.validate(badTime)
        }
        #expect(badInterval.intervalMinutes == 15)

        // 3. Local model catalog mirrors & Qwen4 / Qwen3.5 / Gemma 4 coverage
        let qwen35 = LocalModelCatalog.all.first { $0.id == "qwen3.5-2b-q4_k_m" }!
        #expect(qwen35.downloadURL(for: .modelScope)?.host == "www.modelscope.cn")
        #expect(qwen35.downloadURL(for: .hfMirror)?.host == "hf-mirror.com")
        #expect(qwen35.downloadURL(for: .huggingFace)?.host == "huggingface.co")
        let qwen4 = LocalModelCatalog.all.first { $0.id == "qwen4-35b-a3b-iq2_xs" }!
        #expect(qwen4.downloadURL(for: .huggingFace)?.absoluteString.contains("Qwen4-35B-A3B") == true)
        #expect(LocalModelCatalog.all.contains { $0.id == "gemma-4-e2b-q4_k_m" })
        #expect(LocalModelCatalog.all.contains { $0.id == "qwen4-35b-a3b-vision" && $0.category == .vision })
        #expect(LocalModelCatalog.families(in: .language, query: "", maxTwoGiB: false).first?.family == "Qwen")

        // 4. Local sandbox tool engine blocks path escape & executes read/write/ls
        let tmp = FileManager.default.temporaryDirectory.appendingPathComponent("dsh-sandbox-\(UUID().uuidString)", isDirectory: true)
        defer { try? FileManager.default.removeItem(at: tmp) }
        let engine = LocalSandboxToolEngine(workspaceRoot: tmp)
        #expect(throws: Error.self) {
            _ = try engine.resolveSafePath("../../etc/passwd")
        }
        let writeRes = await engine.executeTool(name: "write_file", argumentsJSON: #"{"path":"demo.html","content":"<h1>Hi</h1>"}"#, permission: .auto)
        #expect(writeRes.succeeded == true)
        #expect(writeRes.deliveredFile?.kind == .html)
        let lsRes = await engine.runTerminalCommand("ls")
        #expect(!lsRes.isError && lsRes.output.contains("demo.html"))

        // 5. Vendor brand detection prioritizes modelId over providerName & formats names crisply
        #expect(ModelVendorBrand.detect(modelId: "claude-haiku-5-5", providerName: "DeepSeek") == .anthropic)
        #expect(ModelVendorBrand.detect(modelId: "glm-5.4", providerName: "DeepSeek") == .zhipu)
        #expect(ModelVendorBrand.detect(modelId: "deepseek-v4.1-flash-1214", providerName: "azusan") == .deepseek)
        #expect(ModelVendorBrand.detectProvider(name: "azusan", baseURL: "https://api.azusan.art/v1") == .generic)
        #expect(ModelVendorBrand.detectProvider(name: "DeepSeek", baseURL: "https://api.deepseek.com/v1") == .deepseek)
        #expect(ModelNameFormatter.displayTitle(for: "claude-haiku-5-5") == "Claude Haiku 5.5")
        #expect(ModelNameFormatter.displayTitle(for: "glm-5.4") == "GLM 5.4")
        #expect(ModelNameFormatter.displayTitle(for: "deepseek-v4.1-flash-1214") == "V4.1 Flash")
        #expect(ModelNameFormatter.dateBadge(for: "deepseek-v4.1-flash-1214") == "1214")
    }

    @Test("Phase 1 & 2 parity: 5-tier reasoning, 4-mode toolsSchema, delivery extractor, 13 vendors, unique GGUF filenames, Liquid Glass themes, L10n")
    func androidV110FullParityTests() async throws {
        // 1. 5-tier reasoning & 4-mode ChatTaskMode (including legacy "task" migration)
        #expect(ReasoningEffort.allCases.count == 5)
        #expect(ReasoningEffort.xhigh.labelZh == "Ultra")
        let legacyDecoded = try JSONDecoder().decode(ChatTaskMode.self, from: Data(#""task""#.utf8))
        #expect(legacyDecoded == .smart)

        // 2. toolsSchema gating across 4 ChatTaskMode levels
        #expect(LocalSandboxToolEngine.toolsSchema(taskMode: .chat, allowWrite: true, allowNetwork: true, allowImage: true, allowMusic: true, allowVideo: true, allowSystemActions: true).isEmpty)
        let wsTools = LocalSandboxToolEngine.toolsSchema(taskMode: .workspace, allowWrite: true, allowNetwork: false, allowImage: false, allowMusic: false, allowVideo: false, allowSystemActions: true)
        let wsNames = wsTools.compactMap { ($0["function"] as? [String: Any])?["name"] as? String }
        #expect(wsNames.contains("search_files"))
        #expect(wsNames.contains("delete_file"))
        #expect(!wsNames.contains("ios_system_action"))
        let phoneTools = LocalSandboxToolEngine.toolsSchema(taskMode: .phone, allowWrite: false, allowNetwork: false, allowImage: false, allowMusic: false, allowVideo: false, allowSystemActions: true)
        let phoneNames = phoneTools.compactMap { ($0["function"] as? [String: Any])?["name"] as? String }
        #expect(phoneNames.contains("ios_system_action"))

        // 3. DeliveredFileKind extended types & LocalDeliveryExtractor (bare HTML + title + code-wall hiding)
        #expect(DeliveredFileKind.infer(from: "chart.svg") == .svg)
        #expect(DeliveredFileKind.infer(from: "report.pdf") == .pdf)
        #expect(DeliveredFileKind.infer(from: "bundle.zip") == .archive)
        #expect(DeliveredFileKind.infer(from: "deck.pptx") == .office)
        let tmp = FileManager.default.temporaryDirectory.appendingPathComponent("dsh-deliver-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: tmp, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: tmp) }
        let longHtml = "<!DOCTYPE html><html><head><title>Starry Earth</title></head><body>" + String(repeating: "<div>star</div>", count: 25) + "</body></html>"
        let rawReply = "这是为你生成的互动页面：\n```html\n\(longHtml)\n```"
        let extracted = LocalDeliveryExtractor.extract(from: rawReply, messageId: "msg123456", workspaceDir: tmp)
        #expect(extracted.count == 1)
        #expect(extracted[0].name == "Starry Earth.html")
        let display = LocalDeliveryExtractor.displayMarkdown(from: rawReply, deliveredFiles: extracted)
        #expect(!display.contains("<div>star</div>"))
        #expect(display.contains("这是为你生成的互动页面"))

        // 4. 13 vendor brands + media model filter + deepseek-flash formatting
        #expect(ModelVendorBrand.detect(modelId: "phi-4-mini", providerName: "relay") == .microsoft)
        #expect(ModelVendorBrand.detect(modelId: "mistral-large-2411", providerName: "relay") == .mistral)
        #expect(ModelVendorBrand.detect(modelId: "grok-3-mini", providerName: "relay") == .xai)
        #expect(ModelNameFormatter.isImageOrMediaModel("dall-e-3") == true)
        #expect(ModelNameFormatter.isImageOrMediaModel("deepseek-v4.1-flash-1017") == false)
        #expect(ModelNameFormatter.displayTitle(for: "deepseek-flash") == "V4.1 Flash")
        #expect(ModelNameFormatter.dateBadge(for: "deepseek-flash") == "1017")
        #expect(ModelNameFormatter.dateBadge(for: "claude-sonnet-4-20250514") == "20250514")

        // 5. Unique GGUF storageFileName prevents mmproj-F16.gguf collisions
        let storageNames = LocalModelCatalog.all.map(\.storageFileName)
        #expect(Set(storageNames).count == storageNames.count)

        // 6. 5 Built-in Visual Themes + 3-Tier Glass Intensity + L10n bilingual switch
        #expect(AppVisualTheme.allCases.count == 5)
        let lightSpec = DswGlassTokens.card.resolved(theme: .liquidAurora, intensity: .light)
        let frostedSpec = DswGlassTokens.card.resolved(theme: .liquidAurora, intensity: .frosted)
        #expect(frostedSpec.blurPt > lightSpec.blurPt)
        #expect(frostedSpec.tintAlphaLight > lightSpec.tintAlphaLight)
        #expect(L10n.t("主题与液态玻璃", lang: .en) == "Theme & Liquid Glass")
        #expect(L10n.t("主题与液态玻璃", lang: .zhHans) == "主题与液态玻璃")
    }
}
