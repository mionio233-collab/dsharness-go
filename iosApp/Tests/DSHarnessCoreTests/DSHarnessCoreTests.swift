import Foundation
import Security
import Testing
import os
@testable import DSHarnessCore

@Suite("DSHarnessCore Protocol & Design Tests")
struct DSHarnessCoreTests {

    @Test("实时回复保留末帧，长度上限、服务端错误和提前断流不能报成功")
    func liveVoiceStreamTermination() async throws {
        final class Fixture: URLProtocol, @unchecked Sendable {
            override class func canInit(with request: URLRequest) -> Bool { true }
            override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }
            override func stopLoading() {}
            override func startLoading() {
                let url = request.url!
                let first = #"data: {"choices":[{"delta":{"content":"上半句"}}]}"#
                let done = "data: [DONE]"
                let lines: [String]
                switch url.host {
                case "done": lines = [first, done]
                case "stop": lines = [first, #"data: {"choices":[{"delta":{"content":"下半句"},"finish_reason":"stop"}]}"#]
                case "limit": lines = [first, #"data: {"choices":[{"delta":{"content":"末字"},"finish_reason":"length"}]}"#, done]
                case "error": lines = [first, #"data: {"error":{"message":"fixture error"}}"#, done]
                case "filtered": lines = [first, #"data: {"choices":[{"delta":{},"finish_reason":"content_filter"}]}"#, done]
                case "errorDelta": lines = [first, #"data: {"choices":[{"delta":{"content":"末字"}}],"error":{"code":123}}"#, done]
                case "eof": lines = [first]
                case "anthropicStop":
                    lines = [#"data: {"type":"content_block_delta","delta":{"type":"text_delta","text":"上半句"}}"#,
                             #"data: {"type":"message_stop"}"#]
                case "json": lines = [#"{"choices":[{"message":{"content":"上半句"},"finish_reason":"length"}]}"#]
                case "anthropic":
                    lines = [#"data: {"type":"content_block_delta","delta":{"type":"text_delta","text":"上半句"}}"#,
                             #"data: {"type":"message_delta","delta":{"stop_reason":"max_tokens"}}"#,
                             #"data: {"type":"message_stop"}"#]
                default: preconditionFailure()
                }
                let response = HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)!
                client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
                client?.urlProtocol(self, didLoad: Data((lines.joined(separator: "\n\n") + "\n\n").utf8))
                client?.urlProtocolDidFinishLoading(self)
            }
        }
        let config = URLSessionConfiguration.ephemeral
        config.protocolClasses = [Fixture.self]
        let client = OpenAIChatClient(session: URLSession(configuration: config))
        for mode in ["stop", "done", "limit", "error", "eof", "json", "anthropic", "filtered", "errorDelta", "anthropicStop"] {
            let provider = ApiProviderProfile(name: "fixture", baseURL: "fixture://\(mode)/v1",
                                               protocolKind: mode.hasPrefix("anthropic") ? .anthropic : .openAICompatible, models: ["fixture"])
            let stream = await client.streamCompletion(provider: provider, apiKey: "test",
                messages: [ChatMessage(role: .user, content: "离线")], systemPrompt: nil, effort: .off, fastBoost: true, requireExplicitEnd: true)
            var text = ""
            var done = 0
            var failure: String?
            do {
                for try await delta in stream {
                    text += delta.contentDelta
                    if delta.isDone { done += 1 }
                }
            } catch {
                failure = error.localizedDescription
            }
            let success = ["stop", "done", "anthropicStop"].contains(mode)
            #expect(text == "上半句" + (mode == "stop" ? "下半句" : ["limit", "errorDelta"].contains(mode) ? "末字" : ""))
            #expect(done == (success ? 1 : 0), "结束事件 \(mode)")
            #expect((failure == nil) == success, "结果 \(mode)")
            if mode == "error" { #expect(failure?.contains("fixture error") == true) }
            if ["limit", "json", "anthropic"].contains(mode) { #expect(failure == ChatClientError.outputLimit.localizedDescription) }
            if mode == "eof" { #expect(failure == ChatClientError.incompleteStream.localizedDescription) }
        }
    }

    @Test("语音中转仅拒绝可选字段时保留工具重试，工具与上下文错误直接上交")
    func liveVoiceOptionalFields() async throws {
        final class Fixture: URLProtocol, @unchecked Sendable {
            static let attempts = OSAllocatedUnfairLock(initialState: 0)
            override class func canInit(with request: URLRequest) -> Bool { true }
            override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }
            override func stopLoading() {}
            override func startLoading() {
                let url = request.url!
                let first = Self.attempts.withLock { $0 += 1; return $0 == 1 }
                let rejection = ["sse": #"data: {"error":{"message":"Unknown field: tools"}}"# + "\n\n",
                                 "temperature": "temperature is not supported when tools are supplied",
                                 "schema": "Request schema validation failed: Unknown field: temperature"]
                let body = first ? (rejection[url.host!] ?? "Unknown field: " + url.host!) : "data: [DONE]\n\n"
                let response = HTTPURLResponse(url: url, statusCode: first && url.host != "sse" ? 422 : 200, httpVersion: nil, headerFields: nil)!
                client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
                client?.urlProtocol(self, didLoad: Data(body.utf8))
                client?.urlProtocolDidFinishLoading(self)
            }
        }
        let config = URLSessionConfiguration.ephemeral
        config.protocolClasses = [Fixture.self]
        let client = OpenAIChatClient(session: URLSession(configuration: config))
        for field in ["sse", "temperature", "schema", "enable_thinking", "tools", "context_length_exceeded"] {
            Fixture.attempts.withLock { $0 = 0 }
            let optional = ["temperature", "schema", "enable_thinking"].contains(field)
            let provider = ApiProviderProfile(name: "fixture", baseURL: "fixture://\(field)/v1",
                models: ["qwen-flash"], selectedModel: "qwen-flash")
            let stream = await client.streamCompletion(provider: provider, apiKey: "test",
                messages: [ChatMessage(role: .user, content: "你好")], toolsJSONData: Data("[{}]".utf8),
                systemPrompt: nil, effort: .off, fastBoost: true, requireExplicitEnd: true, liveVoiceMode: true)
            do {
                for try await _ in stream {}
                #expect(optional)
            } catch let ChatClientError.httpStatus(code, body) {
                #expect(!optional)
                #expect(code == 422)
                #expect(body == "Unknown field: " + field)
            } catch let ChatClientError.streamError(message) {
                #expect(field == "sse" && message == "Unknown field: tools")
                #expect(OpenAIChatClient.isToolUnsupportedError(ChatClientError.streamError(message)))
            }
            #expect(Fixture.attempts.withLock { $0 } == (optional ? 2 : 1))
        }
    }

    @Test("流式链接未闭合时不朗读 URL，正文和语气不随分片丢失")
    func liveStreamingLinkBoundaries() {
        for raw in ["具体内容请看[这篇文章](https://example.org/page)最后请带伞。",
                    "请你打开这个网址[官网](https://a.b)[gentle]马上查看最新进展。"] {
            let whole = LiveVoiceSentenceChunker.extractReadyChunks(fromRawMarkdown: raw, spokenCharCount: 0, flushAll: true)
            for cut in 1..<raw.count {
                let a = LiveVoiceSentenceChunker.extractReadyChunks(fromRawMarkdown: String(raw.prefix(cut)), spokenCharCount: 0, flushAll: false)
                let b = LiveVoiceSentenceChunker.extractReadyChunks(fromRawMarkdown: raw, spokenCharCount: a.nextSpokenCharCount, flushAll: true)
                #expect(a.chunks + b.chunks == whole.chunks)
                #expect(b.nextSpokenCharCount == whole.nextSpokenCharCount)
            }
        }
    }

    @Test("插话口令与普通语气词分开，追问中重复的地名不能被当作已播回声")
    func liveBargeInCommands() {
        for word in ["嗯", "那个", "请问", "你好", "我想", "hello", "hey"] {
            #expect(!LiveVoiceBargeInFilter.isInterruptCommand(word))
        }
        #expect(LiveVoiceBargeInFilter.shouldTriggerBargeIn(userPartial: "去上海", assistantSpoken: "上海明天多云"))
        #expect(!LiveVoiceBargeInFilter.shouldTriggerBargeIn(userPartial: "我太棒", assistantSpoken: "哇，太棒了！"))
    }

    @Test("实时语音忽略空识别结果，保留短打断词和完整转写")
    func liveSpeechCandidates() {
        func fused(_ sv: String, _ apple: String, noSpeech: Bool = false) -> String? {
            LiveVoiceASRFusion.selectBestTranscript(senseVoiceText: sv, senseVoiceLanguage: nil,
                appleText: apple, appleLocaleIdentifier: "zh-CN", appleReportedNoSpeech: noSpeech)?.text
        }
        for noise in [".", "。", "…", "… ?!", "The.", "<|en|>The.", "<|zh|><|NEUTRAL|>."] {
            #expect(fused(noise, "") == nil)
            #expect(fused("", noise) == nil)
            #expect(!LiveVoiceBargeInFilter.shouldTriggerBargeIn(userPartial: noise, assistantSpoken: ""))
        }
        #expect(fused("The.", "北京今天天气怎么样") == "北京今天天气怎么样")
        #expect(fused("北京今天天气怎么样", "北京今天天气") == "北京今天天气怎么样")
        #expect(fused("。", "停") == "停")
        for prefix in ["停一下，", "好了不要说了"] {
            let question = "上海明天天气怎么样"
            let result = fused(prefix + question, question) ?? ""
            #expect(result == prefix + question)
            let input = LiveUtteranceSanitizer.recognizedInput(result, interrupted: true)
            #expect(input.replacesTurn)
            #expect(input.text == question)
        }
        #expect(fused("Yeah.", "", noSpeech: true) == nil)
        #expect(fused("下面。", "", noSpeech: true) == nil)
        #expect(fused("等", "", noSpeech: true) == "等")
        #expect(fused("下面。", "") == "下面。")
        #expect(fused("Yeah.", "Yeah.") == "Yeah.")
        #expect(fused("The weather", "") == "The weather")
        #expect(LiveVoiceASRFusion.hasMeaningfulSpeechContent("The."))
        #expect(LiveVoiceBargeInFilter.shouldTriggerBargeIn(userPartial: "停", assistantSpoken: "今天是晴天"))
        #expect(LiveVoiceBargeInFilter.shouldTriggerBargeIn(userPartial: "今天是晴天，停", assistantSpoken: "今天是晴天"))
        #expect(!LiveVoiceBargeInFilter.shouldTriggerBargeIn(userPartial: "晴天 The.", assistantSpoken: "今天是晴天"))
    }

    @Test("外放时保留真实能量衰减与插话开头，拒绝近似回声")
    func liveSpeakerInterruption() {
        func confirms(_ before: Double, _ after: Double) -> Bool {
            LiveVoiceDuckRatioVerifier.shouldConfirmHumanBargeIn(
                preDuckRMS: before, postDuckRMS: after, noiseFloor: 0.04, sensitivity: .standard)
        }
        #expect(!confirms(3.08, 1.045))
        #expect(confirms(3.08, 2.30))
        #expect(!LiveVoiceBargeInFilter.shouldTriggerBargeIn(userPartial: "我太棒。", assistantSpoken: "哇，太棒了！"))
        #expect(LiveVoiceBargeInFilter.shouldTriggerBargeIn(userPartial: "等一下", assistantSpoken: "稍等片刻"))
        #expect(LiveVoiceBargeInFilter.shouldTriggerBargeIn(userPartial: "Yes", assistantSpoken: "Would you like more examples?"))
        #expect(LiveVoiceBargeInFilter.shouldTriggerBargeIn(userPartial: "明天呢", assistantSpoken: "明天多云"))
        #expect(!LiveVoiceBargeInFilter.isInterruptCommand("说钱了我。"))
        for command in ["停。", "等一下，", "Stop!", "待って", "잠깐"] {
            #expect(LiveVoiceBargeInFilter.isInterruptCommand(command))
        }
        let full = "等一下，上海明天的天气怎么样？"
        let fused = LiveVoiceASRFusion.selectBestTranscript(senseVoiceText: full, senseVoiceLanguage: .zh,
            appleText: "上海明天的天气怎么样", appleLocaleIdentifier: "zh-CN")
        #expect(fused?.text == full)
        let weather = "停一下，帮我查一下上海明天早上八点到十点的天气"
        for apple in ["查一下上海明天早上八点到十点的天气", "帮我查一下上海明天早上八点到十点的天气预报"] {
            let result = LiveVoiceASRFusion.selectBestTranscript(senseVoiceText: weather, senseVoiceLanguage: .zh,
                appleText: apple, appleLocaleIdentifier: "zh-CN")
            #expect(result?.replacesTurn == true)
            #expect(result?.text == (apple.hasPrefix("查") ? weather : "停一下，" + apple))
        }
    }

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
        #expect(ModelVendorBrand.detect(modelId: "claude-haiku-5-5", providerName: "DeepSeek") == .claude)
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

    @Test("7-language L10n resolution, regional tags, speech locales, and 100% translation table parity")
    func sevenLanguageLocalizationParity() {
        // 1. All 8 cases: system + 7 explicit languages
        #expect(AppLanguagePreference.allCases.count == 8)
        #expect(ResolvedLanguage.allCases.count == 7)

        // 2. System locale resolution (including Traditional Chinese regions & international fallback)
        #expect(L10n.resolve(.system, preferredLanguages: ["zh-Hans-CN"]) == .zhHans)
        #expect(L10n.resolve(.system, preferredLanguages: ["zh-Hant-TW"]) == .zhHant)
        #expect(L10n.resolve(.system, preferredLanguages: ["zh-HK"]) == .zhHant)
        #expect(L10n.resolve(.system, preferredLanguages: ["en-US"]) == .en)
        #expect(L10n.resolve(.system, preferredLanguages: ["ja-JP"]) == .ja)
        #expect(L10n.resolve(.system, preferredLanguages: ["ko-KR"]) == .ko)
        #expect(L10n.resolve(.system, preferredLanguages: ["es-MX"]) == .es)
        #expect(L10n.resolve(.system, preferredLanguages: ["fr-CA"]) == .fr)
        #expect(L10n.resolve(.system, preferredLanguages: ["de-DE"]) == .en)

        // 3. Explicit preferences resolve to matching locale and speech identifiers
        let explicitCases: [AppLanguagePreference] = [.zhHans, .zhHant, .en, .ja, .ko, .es, .fr]
        for pref in explicitCases {
            #expect(pref.localeIdentifier != nil)
            #expect(pref.speechLocaleIdentifier != nil)
            #expect(!pref.label.isEmpty)
        }

        // 4. 100% parity across all keys in every language
        let keys = L10n.allKeys
        #expect(keys.count >= 390)
        for key in keys {
            for pref in explicitCases {
                let translated = L10n.t(key, lang: pref)
                #expect(!translated.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
            }
        }

        // 5. Spot-check translations across all 7 languages
        let followSystemLabels = Set(explicitCases.map { L10n.t("跟随系统", lang: $0) })
        #expect(followSystemLabels.count == 7)
        #expect(L10n.t("设置", lang: .zhHans) == "设置")
        #expect(L10n.t("设置", lang: .zhHant) == "設定")
        #expect(L10n.t("设置", lang: .en) == "Settings")
        #expect(L10n.t("设置", lang: .ja) == "設定")
        #expect(L10n.t("设置", lang: .ko) == "설정")
        #expect(L10n.t("设置", lang: .es) == "Ajustes")
        #expect(L10n.t("设置", lang: .fr) == "Réglages")
    }

    @Test("Gemini-parity UX helpers: time greetings, contextual follow-ups, modify styles, and speech Markdown cleaner")
    func geminiParityAdvisorTests() {
        #expect(ChatFollowUpAdvisor.greetingKey(for: 8) == "早安")
        #expect(ChatFollowUpAdvisor.greetingKey(for: 14) == "下午好")
        #expect(ChatFollowUpAdvisor.greetingKey(for: 20) == "晚上好")
        #expect(ChatFollowUpAdvisor.greetingKey(for: 2) == "夜深了")

        let codeMsg = ChatMessage(role: .assistant, content: "Here is code:\n```swift\nlet x = 1\n```")
        let enSuggestions = ChatFollowUpAdvisor.suggestions(for: codeMsg, lang: .en)
        #expect(enSuggestions.count == 3)
        #expect(enSuggestions.contains("Add unit tests"))

        let jaSuggestions = ChatFollowUpAdvisor.suggestions(for: codeMsg, lang: .ja)
        #expect(jaSuggestions.count == 3)
        #expect(jaSuggestions.contains("ユニットテストを追加"))

        let spoken = ChatFollowUpAdvisor.stripMarkdownForSpeech("# Title\nHello **world**! See [docs](https://example.com)\n```js\nconsole.log(1)\n```")
        #expect(spoken.contains("Title"))
        #expect(spoken.contains("Hello world!"))
        #expect(spoken.contains("docs"))
        #expect(!spoken.contains("```"))
        #expect(!spoken.contains("https://"))

        for style in ResponseModifyStyle.allCases {
            for pref in [AppLanguagePreference.zhHans, .zhHant, .en, .ja, .ko, .es, .fr] {
                #expect(!style.instruction(in: pref).isEmpty)
            }
        }
    }

    @Test("Account wire protocol decodes server login session without online field and parses desktop QR")
    func accountWireProtocolTests() throws {
        // Exact JSON shape returned by https://api.azusan.art/dsh-go-account/api/v1/auth/login (no `online` field!)
        let sessionJSON = """
        {
          "user": {"id":"u1","username":"tester","email":"test@example.com","nickname":"Test","bio":"Bio","createdAt":1,"updatedAt":2,"emailVerified":true,"hasAvatar":false,"avatarVersion":""},
          "device": {"id":"phone-1","kind":"android","name":"iPhone","platform":"ios","createdAt":1,"lastSeenAt":2},
          "accessToken": "fresh-access",
          "refreshToken": "fresh-refresh"
        }
        """
        let decoded = try JSONDecoder().decode(AccountSessionResponse.self, from: Data(sessionJSON.utf8))
        #expect(decoded.user.username == "tester")
        #expect(decoded.device.id == "phone-1")
        #expect(decoded.device.online == false)
        #expect(!decoded.device.isComputer)

        let pcJSON = """
        {"id":"pc-1","kind":"pc","name":"MacBook","platform":"darwin","createdAt":1,"lastSeenAt":2,"online":true}
        """
        let pc = try JSONDecoder().decode(AccountDevice.self, from: Data(pcJSON.utf8))
        #expect(pc.isComputer)
        #expect(pc.online)

        let qrStr = "dsharness-go://account-login?v=1&id=aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa&token=bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb&server=https%3A%2F%2Fapi.azusan.art%2Fdsh-go-account"
        let qr = try #require(AccountLoginQR.parse(qrStr))
        #expect(qr.serverUrl == AccountClient.defaultServer)
        #expect(qr.id == "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa")

        let previewJSON = """
        {"computerName":"My Mac","confirmationCode":"123456","expiresAt":9999999999999}
        """
        let preview = try JSONDecoder().decode(AccountQRLoginPreview.self, from: Data(previewJSON.utf8))
        #expect(preview.deviceName == "My Mac")
        #expect(preview.confirmCode == "123456")
    }

    @Test("Desktop native API wire protocol decodes Int64 sessions, null titles, workspaces, roots, and event-sourced history")
    func desktopNativeProtocolTests() throws {
        // 1. Exact GET /chat/sessions payload (Int64 updatedAt, null title, subagent filter)
        let sessionsJSON = """
        {
          "items": [
            {
              "id": "sess-1",
              "rootId": "root-1",
              "cwd": "/Users/demo/project",
              "updatedAt": 1735353000123,
              "running": true,
              "blank": false,
              "title": null,
              "workspaceId": "ws-1",
              "workspaceTitle": "主工作区"
            },
            {
              "id": "sess-sub",
              "rootId": "root-1",
              "cwd": "/Users/demo/project",
              "updatedAt": 1735353000456,
              "running": false,
              "blank": false,
              "title": "Subagent",
              "origin": "subagent",
              "parentSessionId": "sess-1"
            }
          ]
        }
        """
        struct SessionList: Decodable { let items: [RemoteSessionSummary] }
        let sList = try JSONDecoder().decode(SessionList.self, from: Data(sessionsJSON.utf8))
        #expect(sList.items.count == 2)
        #expect(sList.items[0].title == "新会话")
        #expect(sList.items[0].updatedAtMs == 1735353000123)
        #expect(sList.items[0].running == true)
        #expect(sList.items[0].workspaceTitle == "主工作区")
        #expect(sList.items[1].isSubagent == true)

        // 2. Exact GET /roots payload (`label` field, not `name`)
        let rootJSON = """
        {"id":"r1","label":"可乐12315维权证据","createdAt":1735350000000}
        """
        let root = try JSONDecoder().decode(RemoteWorkspaceRoot.self, from: Data(rootJSON.utf8))
        #expect(root.name == "可乐12315维权证据")

        // 3. Exact GET /chat/sessions/:id/messages event-sourced ChatHistory payload
        let historyJSON = """
        {
          "events": [
            {"event":{"type":"turn/start","seq":1,"time":1735353000000,"data":{"turn":1}}},
            {"event":{"type":"user/message","seq":2,"time":1735353000100,"data":{"source":{"kind":"user"},"content":"总结这个项目"}}},
            {"event":{"type":"tool/call","seq":3,"time":1735353000500,"data":{"turn":1,"callId":"c1","name":"read","arguments":"{\\"path\\":\\"README.md\\"}"}}},
            {"event":{"type":"tool/result","seq":4,"time":1735353000700,"data":{"turn":1,"callId":"c1","message":{"toolCallId":"c1","isError":false,"content":"# Demo"}}}},
            {"event":{"type":"assistant/message","seq":5,"time":1735353002500,"data":{"turn":1,"model":"deepseek-reasoner","usage":{"inputTokens":120,"outputTokens":80,"totalTokens":200,"cacheReadTokens":60},"message":{"content":[{"type":"reasoning","text":"先读 README"},{"type":"text","text":"这是一个 SwiftUI 项目。"}]}}}},
            {"event":{"type":"deliverables/presented","seq":6,"time":1735353002600,"data":{"turn":1,"files":[{"path":"report.html","description":"报告"}]}}},
            {"event":{"type":"turn/end","seq":7,"time":1735353003000,"data":{"turn":1,"reason":{"kind":"completed"}}}}
          ],
          "hasMore": true,
          "projections": {
            "values": {
              "todos": [{"content":"检查代码","status":"completed"}]
            }
          }
        }
        """
        let parsed = RemoteHistoryParser.parse(data: Data(historyJSON.utf8), sessionId: "sess-1")
        #expect(parsed.hasMore == true)
        #expect(parsed.earliestSeq == 1)
        #expect(parsed.todos.count == 1)
        #expect(parsed.todos[0].content == "检查代码")
        #expect(parsed.messages.count == 2)
        #expect(parsed.messages[0].role == .user)
        #expect(parsed.messages[0].content == "总结这个项目")
        #expect(parsed.messages[1].role == .assistant)
        #expect(parsed.messages[1].reasoning == "先读 README")
        #expect(parsed.messages[1].content == "这是一个 SwiftUI 项目。")
        #expect(parsed.messages[1].tokenCount == 200)
        #expect(parsed.messages[1].toolCalls.count == 1)
        #expect(parsed.messages[1].deliveredFiles.count == 1)
        #expect(parsed.messages[1].deliveredFiles[0].name == "report.html")

        // 4. UserQuestionAnswerItem wire encoding matches router.ts (`id`, `selected`, `custom`)
        let answer = UserQuestionAnswerItem(id: "q1", header: "H", question: "Q", selected: ["Opt A"], customText: "Extra")
        let encoded = try JSONEncoder().encode(answer)
        let obj = try #require(JSONSerialization.jsonObject(with: encoded) as? [String: Any])
        #expect(obj["id"] as? String == "q1")
        #expect(obj["selected"] as? [String] == ["Opt A"])
        #expect(obj["custom"] as? String == "Extra")

        // 5. GET /api/v1/settings/models returns { groups, failures } WITHOUT a `current` field
        let settingsModelsJSON = """
        {
          "groups": [
            {
              "id": "deepseek",
              "name": "DeepSeek",
              "models": [
                {"id": "deepseek-reasoner", "name": "DeepSeek Reasoner", "contextWindow": 131072}
              ]
            }
          ],
          "failures": []
        }
        """
        let catalog = try JSONDecoder().decode(RemoteSessionModels.self, from: Data(settingsModelsJSON.utf8))
        #expect(catalog.groups.count == 1)
        #expect(catalog.current.provider == "deepseek")
        #expect(catalog.current.model == "deepseek-reasoner")

        // 6. PinnedEventWebSocket RFC 6455 Sec-WebSocket-Accept + exact Host/Origin/Cookie upgrade headers
        #expect(PinnedEventWebSocket.expectedAccept(for: "dGhlIHNhbXBsZSBub25jZQ==") == "s3pPLMBiTxaQ9kYGzzhZRbK+xOo=")
        let reqData = PinnedEventWebSocket.buildUpgradeRequest(
            path: "/mobile-access/native/api/v1/events",
            hostHeader: "127.0.0.1",
            origin: "https://127.0.0.1",
            cookie: "dsh_ma_session=tok123",
            key: "dGhlIHNhbXBsZSBub25jZQ=="
        )
        let reqText = try #require(String(data: reqData, encoding: .utf8))
        #expect(reqText.contains("GET /mobile-access/native/api/v1/events HTTP/1.1\r\n"))
        #expect(reqText.contains("Host: 127.0.0.1\r\n"))
        #expect(reqText.contains("Origin: https://127.0.0.1\r\n"))
        #expect(reqText.contains("Cookie: dsh_ma_session=tok123\r\n"))
        let pingFrame = PinnedEventWebSocket.buildMaskedControlFrame(opcode: 0x9)
        #expect(pingFrame.count == 6)
        #expect(pingFrame[0] == 0x89)
        #expect(pingFrame[1] == 0x80)

        // 7. Expanded desktop image & office document kind inference
        #expect(DeliveredFileKind.infer(from: "photo.heif") == .image)
        #expect(DeliveredFileKind.infer(from: "scan.tiff") == .image)
        #expect(DeliveredFileKind.infer(from: "report.docx") == .office)
        #expect(DeliveredFileKind.infer(from: "sheet.xlsx") == .office)
        #expect(DeliveredFileKind.infer(from: "doc_no_ext", mimeType: "application/pdf") == .pdf)
        #expect(DeliveredFileKind.infer(from: "img_no_ext", mimeType: "image/webp") == .image)

        // 8. WorkspaceFolder backward compatibility, external bookmark metadata, & nested non-existent sandbox path resolution
        let legacyFolderJSON = """
        {"id":"f1","name":"旧工作区","isPinned":true,"createdAt":0}
        """
        let decodedFolder = try JSONDecoder().decode(WorkspaceFolder.self, from: Data(legacyFolderJSON.utf8))
        #expect(decodedFolder.sourceKind == .sandbox)
        #expect(decodedFolder.isExternal == false)

        let extFolder = WorkspaceFolder(name: "笔记", sourceKind: .externalBookmark, bookmarkData: Data([1, 2, 3]), displayPath: "iCloud Drive/笔记")
        #expect(extFolder.isExternal == true)
        let convWithFolder = ChatConversation(title: "整理笔记", folderId: extFolder.id)
        #expect(convWithFolder.boundFolderId == extFolder.id)

        let tmpRoot = FileManager.default.temporaryDirectory.appendingPathComponent("dsh-nested-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: tmpRoot, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: tmpRoot) }
        let engine = LocalSandboxToolEngine(workspaceRoot: tmpRoot)
        let nestedURL = try engine.resolveSafePath("subA/subB/notes.md")
        #expect(nestedURL.lastPathComponent == "notes.md")
        var escaped = false
        do { _ = try engine.resolveSafePath("../../etc/passwd") } catch { escaped = true }
        #expect(escaped == true)
    }

    @Test("LiveVoiceSentenceChunker streams first clause early, protects decimals, and flushes tails cleanly")
    func liveVoiceSentenceChunkerTests() {
        // 1. Short leading comma waits until enough speech units accumulate for natural cadence
        let r1 = LiveVoiceSentenceChunker.extractReadyChunks(
            fromRawMarkdown: "好的，",
            spokenCharCount: 0,
            flushAll: false
        )
        #expect(r1.chunks.isEmpty)
        #expect(r1.nextSpokenCharCount == 0)

        // 2. First clause with >= 8 CJK chars emits early on comma for low TTFA
        let r2 = LiveVoiceSentenceChunker.extractReadyChunks(
            fromRawMarkdown: "好的，今天北京晴转多云，最高气温二十四度",
            spokenCharCount: 0,
            flushAll: false
        )
        #expect(r2.chunks == ["好的，今天北京晴转多云，"])
        #expect(r2.nextSpokenCharCount > 0)

        // 3. Short follow-up sentences (< ~12 CJK chars) are merged with the next sentence for steadier prosody
        let r3 = LiveVoiceSentenceChunker.extractReadyChunks(
            fromRawMarkdown: "好的，今天北京晴转多云，最高气温二十四度。晚上有微风",
            spokenCharCount: r2.nextSpokenCharCount,
            flushAll: false
        )
        #expect(r3.chunks.isEmpty)
        #expect(r3.nextSpokenCharCount == r2.nextSpokenCharCount)

        // 4. Stream end flushes the merged remaining tail cleanly
        let r4 = LiveVoiceSentenceChunker.extractReadyChunks(
            fromRawMarkdown: "好的，今天北京晴转多云，最高气温二十四度。晚上有微风",
            spokenCharCount: r3.nextSpokenCharCount,
            flushAll: true
        )
        #expect(r4.chunks == ["最高气温二十四度。晚上有微风"])

        // 4b. Long follow-up sentences still emit on their own terminator
        let long = "好的，今天北京晴转多云，最高气温大约二十四度，傍晚会有一点微风。记得带伞"
        let r5 = LiveVoiceSentenceChunker.extractReadyChunks(
            fromRawMarkdown: long,
            spokenCharCount: r2.nextSpokenCharCount,
            flushAll: false
        )
        #expect(r5.chunks == ["最高气温大约二十四度，傍晚会有一点微风。"])

        // 4c. Emotion cues are never split at their inner comma and stay attached to their sentence
        let cued = "[sad] 你怎么能这么说我呀，[aggrieved, holding back tears] 我真的有在很认真地帮你想办法。"
        let c1 = LiveVoiceSentenceChunker.extractReadyChunks(fromRawMarkdown: cued, spokenCharCount: 0, flushAll: true)
        #expect(c1.chunks == ["[sad] 你怎么能这么说我呀，", "[aggrieved, holding back tears] 我真的有在很认真地帮你想办法。"])

        // 5. English decimals/versions (v4.1, 3.14) are NOT split mid-number
        let en1 = LiveVoiceSentenceChunker.extractReadyChunks(
            fromRawMarkdown: "DeepSeek v4.1 scored 3.14 today. Ready now",
            spokenCharCount: 0,
            flushAll: false
        )
        #expect(en1.chunks == ["DeepSeek v4.1 scored 3.14 today."])
        let en2 = LiveVoiceSentenceChunker.extractReadyChunks(
            fromRawMarkdown: "DeepSeek v4.1 scored 3.14 today. Ready now",
            spokenCharCount: en1.nextSpokenCharCount,
            flushAll: true
        )
        #expect(en2.chunks == ["Ready now"])

        // 6. Emotion cue stripping keeps regex classes, citations, checkboxes and Markdown links intact
        #expect(LiveEmotionCue.stripCues("[sad] 你怎么能这么说我呀…… [sobbing] 我真的有在努力。") == "你怎么能这么说我呀……我真的有在努力。")
        #expect(LiveEmotionCue.stripCues("[aggrieved, holding back tears] 委屈") == "委屈")
        #expect(LiveEmotionCue.stripCues("Oh no [laughing] haha [break] okay") == "Oh no haha okay")
        #expect(LiveEmotionCue.stripCues("[very excited] 太好了！") == "太好了！")
        #expect(LiveEmotionCue.stripCues("正则 [a-z] 和引用 [1] 以及 [x] 还有 [链接](https://a.b)") == "正则 [a-z] 和引用 [1] 以及 [x] 还有 [链接](https://a.b)")
        #expect(LiveEmotionCue.stripCues("see [happy path](https://x.y) docs") == "see [happy path](https://x.y) docs")
        var fishSettings = LiveVoiceSettings()
        fishSettings.engine = .fishAudio
        #expect(fishSettings.supportsInlineEmotionCues)
        #expect(fishSettings.buildLiveVoiceSystemPrompt(turnLanguage: .zh).contains("EMOTIONAL VOICE ACTING"))
        #expect(!LiveVoiceSettings().buildLiveVoiceSystemPrompt(turnLanguage: .zh).contains("EMOTIONAL VOICE ACTING"))

        // 9. Remote delivered file path resolver preserves leading `/` on absolute paths & strips root prefixes cleanly
        let absFile = DeliveredFile(
            id: "remote-asset-s1-/Users/u35/Downloads/报告.docx",
            name: "报告.docx",
            relativePath: "/Users/u35/Downloads/报告.docx",
            sizeBytes: 0,
            kind: .infer(from: "报告.docx"),
            localURLString: "dsh-remote-asset://s1//Users/u35/Downloads/%E6%8A%A5%E5%91%8A.docx"
        )
        let rSession = RemoteSessionSummary(id: "s1", title: "测试", rootId: "r1", cwd: "/Users/u35/Downloads")
        let rRoot = RemoteWorkspaceRoot(id: "r1", name: "Downloads", path: "/Users/u35/Downloads")
        let resolvedAbs = RemoteAssetPathResolver.resolve(file: absFile, sessions: [rSession], roots: [rRoot])
        #expect(resolvedAbs?.sessionId == "s1")
        #expect(resolvedAbs?.primaryPath == "/Users/u35/Downloads/报告.docx")
        #expect(resolvedAbs?.assetPathCandidates.first == "/Users/u35/Downloads/报告.docx")
        #expect(resolvedAbs?.assetPathCandidates.contains("报告.docx") == true)
        #expect(resolvedAbs?.rootFallbacks.first?.rootId == "r1")
        #expect(resolvedAbs?.rootFallbacks.first?.path == "报告.docx")

        // Even when relativePath is empty, splitting `dsh-remote-asset://s1//Users/...` MUST preserve leading `/`!
        let urlOnlyAbsFile = DeliveredFile(
            id: "remote-asset-s1-urlonly",
            name: "doc.pdf",
            relativePath: "",
            sizeBytes: 0,
            kind: .pdf,
            localURLString: "dsh-remote-asset://s1//Users/u35/Downloads/sub/doc.pdf"
        )
        let resolvedUrlOnly = RemoteAssetPathResolver.resolve(file: urlOnlyAbsFile, sessions: [rSession], roots: [rRoot])
        #expect(resolvedUrlOnly?.primaryPath == "/Users/u35/Downloads/sub/doc.pdf")
        #expect(resolvedUrlOnly?.rootFallbacks.first?.path == "sub/doc.pdf")

        // 10. Desktop model switching NEVER carries unsupported reasoningEffort ("high") onto non-reasoning / partial-effort models
        let glmModel = RemoteModelView(id: "glm-5.4", name: "GLM-5.4", reasoning: nil)
        let glmSelection = RemoteModelSelection.resolved(provider: "dazi", model: glmModel, preferredEffort: "high")
        #expect(glmSelection.provider == "dazi")
        #expect(glmSelection.model == "glm-5.4")
        #expect(glmSelection.reasoningEffort == nil)
        let encodedGlm = (try? JSONEncoder().encode(glmSelection)).flatMap { String(data: $0, encoding: .utf8) } ?? ""
        #expect(!encodedGlm.contains("reasoningEffort"))

        let partialReasoningModel = RemoteModelView(
            id: "fast-think",
            name: "Fast Think",
            reasoning: RemoteModelReasoning(
                efforts: [
                    RemoteModelReasoningEffort(id: "low", name: "Low"),
                    RemoteModelReasoningEffort(id: "medium", name: "Medium"),
                ],
                defaultEffort: "medium"
            )
        )
        let partialFromHigh = RemoteModelSelection.resolved(provider: "dazi", model: partialReasoningModel, preferredEffort: "high")
        #expect(partialFromHigh.reasoningEffort == "medium")
        let partialFromLow = RemoteModelSelection.resolved(provider: "dazi", model: partialReasoningModel, preferredEffort: "low")
        #expect(partialFromLow.reasoningEffort == "low")

        // 7. Fish inline MessagePack zero-shot payload encodes header + fields cleanly
        // 8. Barge-in pre-roll echo stripping (AI said "...我刚刚一直在认真听", mic captured "我刚刚")
        let aiSaid = "你怎么能这么说我呀……我刚刚一直在认真听你说话的。"
        #expect(LiveVoiceBargeInFilter.stripLeadingEcho(userText: "我刚刚。", assistantSpoken: aiSaid) == "")
        #expect(LiveVoiceBargeInFilter.stripLeadingEcho(userText: "我刚刚等一下我问你个问题", assistantSpoken: aiSaid) == "等一下我问你个问题")
        #expect(LiveVoiceBargeInFilter.stripLeadingEcho(userText: "今天天气怎么样", assistantSpoken: aiSaid) == "今天天气怎么样")
        #expect(LiveVoiceBargeInFilter.stripLeadingEcho(userText: "我刚刚哦", assistantSpoken: aiSaid) == "我刚刚哦")
        let packed = MiniMsgPack.encodeFishInlineTTS(
            text: "[happy] 你好",
            referenceAudio: Data([0x52, 0x49, 0x46, 0x46]),
            referenceText: "参考",
            format: "wav",
            sampleRate: 24_000,
            latency: "low",
            speed: 1.04,
            normalize: true,
            temperature: 0.75
        )
        #expect(packed.first == 0x88)
        #expect(packed.range(of: Data("normalize".utf8)) != nil)
        #expect(packed.range(of: Data("temperature".utf8)) != nil)
        #expect(packed.range(of: Data("references".utf8)) != nil)
    }

    @Test("LiveVoiceModelRouter scans all configured providers to select fastest Flash model & VoiceProfile cloning metadata")
    func liveVoiceRouterAndCustomVoicesTests() {
        let pDeepSeek = ApiProviderProfile(
            id: "p-ds",
            name: "DeepSeek",
            baseURL: "https://api.deepseek.com/v1",
            models: ["deepseek-reasoner", "deepseek-chat"],
            selectedModel: "deepseek-reasoner"
        )
        let pRelay = ApiProviderProfile(
            id: "p-relay",
            name: "dazi",
            baseURL: "https://api.example-relay.test/v1",
            models: ["claude-opus-4", "deepseek-v4.1-flash-1214", "dall-e-3", "gemini-2.5-pro"],
            selectedModel: "claude-opus-4"
        )
        let pNoKey = ApiProviderProfile(
            id: "p-unconfigured",
            name: "NoKey",
            baseURL: "https://api.nokey.test/v1",
            models: ["gemini-2.5-flash-lite"],
            selectedModel: "gemini-2.5-flash-lite"
        )

        var settings = LiveVoiceSettings()
        let configuredIds: Set<String> = ["p-ds", "p-relay"]

        // 1. Auto-router scans ALL configured providers (ignores pNoKey), skips dall-e-3, picks Flash over deepseek-reasoner & claude-opus-4
        let best = LiveVoiceModelRouter.resolveRoute(
            providers: [pDeepSeek, pRelay, pNoKey],
            configuredKeyProviderIds: configuredIds,
            activeProvider: pDeepSeek,
            settings: settings
        )
        #expect(best.provider.id == "p-relay")
        #expect(best.modelId == "deepseek-v4.1-flash-1214")
        #expect(best.isFlashTier == true)

        let ranked = LiveVoiceModelRouter.rankedCandidates(
            providers: [pDeepSeek, pRelay, pNoKey],
            configuredKeyProviderIds: configuredIds,
            activeProviderId: pDeepSeek.id,
            ttftHistoryMs: settings.ttftHistoryMs
        )
        #expect(!ranked.contains(where: { $0.modelId == "dall-e-3" }))
        #expect(!ranked.contains(where: { $0.provider.id == "p-unconfigured" }))

        // 2. EWMA TTFT recording updates smoothly
        settings.recordTTFT(providerId: "p-relay", modelId: "deepseek-v4.1-flash-1214", ms: 420)
        settings.recordTTFT(providerId: "p-relay", modelId: "deepseek-v4.1-flash-1214", ms: 520)
        let avg = settings.ttftHistoryMs[LiveVoiceSettings.latencyKey(providerId: "p-relay", modelId: "deepseek-v4.1-flash-1214")]
        #expect(avg == 450)

        // 3. Custom cloned voice profile ordering, engine ID resolution, Chinese slug sanitization & Fish MessagePack
        let custom = VoiceProfile(
            id: "custom-1",
            name: "我的专属声音",
            subtitle: "自定义克隆音色",
            isCustom: true,
            orbPalette: .rose,
            referenceAudioFileName: "ref.m4a",
            referenceTranscript: "你好，这是我的声音。",
            remoteVoiceIdsByEngine: [TTSEngineKind.siliconFlow.rawValue: "speech:dsh_voice_1:abc"]
        )
        settings.customVoices = [custom]
        settings.selectedVoiceId = custom.id
        #expect(settings.allVoices.first?.id == "custom-1")
        #expect(settings.activeVoice.resolvedVoiceId(for: .siliconFlow) == "speech:dsh_voice_1:abc")
        #expect(VoiceProfile.builtInPresets[0].resolvedVoiceId(for: .siliconFlow, modelId: "IndexTeam/IndexTTS-2") == "IndexTeam/IndexTTS-2:claire")
        #expect(settings.buildLiveVoiceSystemPrompt().contains("我的专属声音"))

        let slug = ExpressiveTTSClient.sanitizedVoiceSlug(from: "温柔学姐")
        #expect(slug.hasPrefix("dsh_voice_"))
        #expect(slug.allSatisfy { $0.isASCII })

        let packed = MiniMsgPack.encodeFishInlineTTS(text: "你好", referenceAudio: Data([0x01, 0x02, 0x03]), referenceText: "样本")
        #expect(packed.first == 0x87)
        #expect(packed.count > 40)

        // 4. On-Device Voice Model Catalog (Kokoro, ZipVoice, OmniVoice Q4/Q8 Metal) mirror resolution & speaker mappings
        #expect(OnDeviceVoiceModelCatalog.all.count == 4)
        #expect(OnDeviceVoiceModelCatalog.kokoroZhEn.files.first?.resolvedURL(source: .hfMirror)?.host == "hf-mirror.com")
        #expect(OnDeviceVoiceModelCatalog.omniVoiceQ4.files.first?.resolvedURL(source: .huggingFace)?.host == "huggingface.co")
        #expect(OnDeviceVoiceModelCatalog.zipVoiceZhEn.supportsCloning == true)
        #expect(OnDeviceVoiceModelCatalog.omniVoiceQ4.requiresNonCommercialConsent == true)
        #expect(VoiceProfile.builtInPresets[0].kokoroSpeakerId == 3)
        #expect(VoiceProfile.builtInPresets[1].kokoroSpeakerId == 58)

        // 5. Full-duplex Voice Barge-In echo rejection & instant interrupt detection
        let aiSpeech = "今天杭州天气晴朗，气温大约二十二度，非常适合出门散步。"
        #expect(LiveVoiceBargeInFilter.shouldTriggerBargeIn(userPartial: "今天杭州天气", assistantSpoken: aiSpeech) == false)
        #expect(LiveVoiceBargeInFilter.shouldTriggerBargeIn(userPartial: "非常出门散步", assistantSpoken: aiSpeech) == false)
        #expect(LiveVoiceBargeInFilter.shouldTriggerBargeIn(userPartial: "等一下", assistantSpoken: aiSpeech) == true)
        #expect(LiveVoiceBargeInFilter.shouldTriggerBargeIn(userPartial: "停", assistantSpoken: aiSpeech) == true)
        #expect(LiveVoiceBargeInFilter.shouldTriggerBargeIn(userPartial: "换个话题聊聊明天的计划", assistantSpoken: aiSpeech) == true)
        #expect(LiveVoiceBargeInFilter.shouldTriggerBargeIn(userPartial: "wait a second", assistantSpoken: aiSpeech) == true)
        #expect(LiveVoiceBargeInFilter.shouldTriggerBargeIn(userPartial: "别说", assistantSpoken: aiSpeech) == true)
        #expect(LiveVoiceBargeInFilter.shouldTriggerBargeIn(userPartial: "hello", assistantSpoken: aiSpeech) == true)

        // 6. Physical Duck-Ratio Echo Verifier (100% -> 6% speaker drop collapses echo, preserves human voice)
        #expect(LiveVoiceDuckRatioVerifier.shouldConfirmHumanBargeIn(preDuckRMS: 0.44, postDuckRMS: 0.19, noiseFloor: 0.16, sensitivity: .standard) == false)
        #expect(LiveVoiceDuckRatioVerifier.shouldConfirmHumanBargeIn(preDuckRMS: 0.38, postDuckRMS: 0.12, noiseFloor: 0.07, sensitivity: .standard) == false)
        #expect(LiveVoiceDuckRatioVerifier.shouldConfirmHumanBargeIn(preDuckRMS: 0.44, postDuckRMS: 0.39, noiseFloor: 0.16, sensitivity: .standard) == true)
        #expect(LiveVoiceDuckRatioVerifier.shouldConfirmHumanBargeIn(preDuckRMS: 0.34, postDuckRMS: 0.24, noiseFloor: 0.08, sensitivity: .standard) == true)
        #expect(LiveVoiceDuckRatioVerifier.shouldConfirmHumanBargeIn(preDuckRMS: 0.44, postDuckRMS: 0.40, noiseFloor: 0.16, sensitivity: .tapOnly) == false)

        // 6b. Dual-Engine ASR Fusion (Apple full neural ASR for Chinese/ZH+EN accuracy + SenseVoice instant JA/KO/EN switch)
        let fusedZh = LiveVoiceASRFusion.selectBestTranscript(
            senseVoiceText: "最近NSR有什么好玩的游戏",
            senseVoiceLanguage: .zh,
            appleText: "最近NS2有什么好玩的游戏？",
            appleLocaleIdentifier: "zh-CN"
        )
        #expect(fusedZh?.text == "最近NS2有什么好玩的游戏？" && fusedZh?.language == .zh)
        let fusedJa = LiveVoiceASRFusion.selectBestTranscript(
            senseVoiceText: "今から新宿で遊ぶならおすすめは",
            senseVoiceLanguage: .ja,
            appleText: "一马卡拉",
            appleLocaleIdentifier: "zh-CN"
        )
        #expect(fusedJa?.text == "今から新宿で遊ぶならおすすめは" && fusedJa?.language == .ja)
        let fusedOffline = LiveVoiceASRFusion.selectBestTranscript(
            senseVoiceText: "附近有什么好吃的",
            senseVoiceLanguage: .zh,
            appleText: "",
            appleLocaleIdentifier: "zh-CN"
        )
        #expect(fusedOffline?.text == "附近有什么好吃的" && fusedOffline?.language == .zh)

        // 7. Live Weather Query Detector & Source Attribution Extractor
        let w1 = LiveWeatherQueryDetector.detect(in: "中国厦门的天气")
        #expect(w1?.cityQuery == "厦门")
        #expect(w1?.asksTomorrow == false)
        let wComplaint = LiveWeatherQueryDetector.detect(in: "今天我问的是厦门的天气怎么还给我冬天的天气")
        #expect(wComplaint?.cityQuery == "厦门")
        let wTomorrow = LiveWeatherQueryDetector.detect(in: "帮我查一下厦门市明天会下雨吗")
        #expect(wTomorrow?.cityQuery == "厦门" && wTomorrow?.asksTomorrow == true)
        let geoCands = LiveWeatherService.geocodingCandidates(for: "厦门")
        #expect(geoCands.contains("厦门市"))
        #expect(geoCands.contains(where: { $0.caseInsensitiveCompare("Xiamen") == .orderedSame }))
        let cqCands = LiveWeatherService.geocodingCandidates(for: "重庆")
        #expect(cqCands.contains(where: { $0.caseInsensitiveCompare("Chongqing") == .orderedSame }))
        for local in ["今天的天气怎么样", "附近的天气", "我这里的天气"] {
            #expect(LiveWeatherQueryDetector.detect(in: local)?.cityQuery == nil)
        }
        let w2 = LiveWeatherQueryDetector.detect(in: "今天天气")
        #expect(w2 != nil && w2?.cityQuery == nil)
        let w3 = LiveWeatherQueryDetector.detect(in: "weather in Tokyo tomorrow")
        #expect(w3?.cityQuery == "Tokyo" && w3?.asksTomorrow == true)
        #expect(LiveWeatherQueryDetector.detect(in: "请写一段 temperature 参数的 JSON 代码") == nil)

        // 7b. Interactive Place Recommendation Detector & Multi-Map Deep-Link Builder (高德/百度/腾讯/Google/Apple)
        let pNearby = LivePlaceQueryDetector.detect(in: "附近有什么好吃的")
        #expect(pNearby != nil && pNearby?.locationQuery == nil && pNearby?.isNearbyQuery == true && pNearby?.categoryLabel == "美食")
        let pShinjuku = LivePlaceQueryDetector.detect(in: "今から新宿で遊ぶならおすすめは？")
        #expect(pShinjuku != nil && pShinjuku?.locationQuery == "新宿" && pShinjuku?.categoryLabel == "游玩")
        let pXiamen = LivePlaceQueryDetector.detect(in: "厦门中山路附近有什么好玩的")
        #expect(pXiamen != nil && pXiamen?.locationQuery == "厦门中山路" && pXiamen?.categoryLabel == "游玩")
        let pKfc = LivePlaceQueryDetector.detect(in: "附近的肯德基在哪里")
        #expect(pKfc != nil && pKfc?.locationQuery == nil && pKfc?.isNearbyQuery == true && pKfc?.searchKeyword == "肯德基")
        let pKfcArea = LivePlaceQueryDetector.detect(in: "厦门中山路附近的肯德基在哪里")
        #expect(pKfcArea != nil && pKfcArea?.locationQuery == "厦门中山路" && pKfcArea?.searchKeyword == "肯德基")
        let pStarbucks = LivePlaceQueryDetector.detect(in: "离我最近的星巴克在哪")
        #expect(pStarbucks != nil && pStarbucks?.locationQuery == nil && pStarbucks?.searchKeyword == "星巴克")
        let pKfcEn = LivePlaceQueryDetector.detect(in: "where is the nearest KFC")
        #expect(pKfcEn != nil && pKfcEn?.locationQuery == nil && pKfcEn?.searchKeyword == "KFC")
        // Regression from real-device screen recording: interrupt preamble "好了不要说了" MUST be stripped, never parsed as a city!
        #expect(LiveUtteranceSanitizer.stripInterruptPreamble("好了不要说了附近的奶茶店在哪") == "附近的奶茶店在哪")
        let pMilkTea = LivePlaceQueryDetector.detect(in: "好了不要说了附近的奶茶店在哪")
        #expect(pMilkTea != nil && pMilkTea?.locationQuery == nil && pMilkTea?.isNearbyQuery == true && pMilkTea?.searchKeyword == "奶茶店")
        #expect(LiveWeatherQueryDetector.detect(in: "停一下今天的天气怎么样") != nil)
        #expect(LiveReplyLanguageDirective.detect(in: "接下来我说英语我说中文你说的英语") == .lockReplyLanguage(.en))
        #expect(LiveSpeechLanguageDetector.matchesExpectedLanguage("集美这边好玩的地方还真不少", expected: .ja) == false)
        #expect(LiveSpeechLanguageDetector.matchesExpectedLanguage("近くにおすすめのスポットがあります。", expected: .ja) == true)
        #expect(TTSEngineKind.minimax.defaultModel == "speech-2.8-hd")
        let pEn = LivePlaceQueryDetector.detect(in: "best ramen near Shinjuku")
        #expect(pEn != nil && pEn?.locationQuery == "Shinjuku")
        #expect(LivePlaceQueryDetector.detect(in: "帮我写一段 Swift 代码解析 JSON") == nil)
        #expect(LivePlaceQueryDetector.detect(in: "今天厦门天气怎么样") == nil)

        let cnPlace = PlaceCardItem(
            name: "沙茶面老店",
            address: "福建省厦门市思明区中山路128号",
            latitude: 24.4538,
            longitude: 118.0819,
            category: "美食",
            summary: "本地老字号沙茶面",
            isGCJ02: true
        )
        let amapURL = MapNavigationURLBuilder.navigationURL(for: cnPlace, app: .amap)?.absoluteString ?? ""
        #expect(amapURL.hasPrefix("iosamap://viewMap?"))
        #expect(amapURL.contains("dev=0"))
        #expect(amapURL.contains("lat=24.453800"))
        let baiduURL = MapNavigationURLBuilder.navigationURL(for: cnPlace, app: .baidu)?.absoluteString ?? ""
        #expect(baiduURL.hasPrefix("baidumap://map/marker?"))
        #expect(baiduURL.contains("coord_type=gcj02"))
        let qqURL = MapNavigationURLBuilder.navigationURL(for: cnPlace, app: .tencent)?.absoluteString ?? ""
        #expect(qqURL.hasPrefix("qqmap://map/marker?"))
        let googleURL = MapNavigationURLBuilder.navigationURL(for: cnPlace, app: .google)?.absoluteString ?? ""
        #expect(googleURL.hasPrefix("comgooglemaps://?"))
        let appleURL = MapNavigationURLBuilder.navigationURL(for: cnPlace, app: .apple)?.absoluteString ?? ""
        #expect(appleURL.hasPrefix("https://maps.apple.com/?"))

        let jpPlace = PlaceCardItem(
            name: "東急歌舞伎町タワー",
            address: "東京都新宿区歌舞伎町1-29-1",
            latitude: 35.6957,
            longitude: 139.7005,
            category: "游玩",
            isGCJ02: false
        )
        #expect(MapNavigationURLBuilder.isLikelyMainlandChina(latitude: jpPlace.latitude, longitude: jpPlace.longitude) == false)
        let jpAmapURL = MapNavigationURLBuilder.navigationURL(for: jpPlace, app: .amap)?.absoluteString ?? ""
        #expect(jpAmapURL.contains("lat=35.695700"))
        let chatPlaceTools = LocalSandboxToolEngine.toolsSchema(
            taskMode: .chat,
            allowWrite: false,
            allowNetwork: true,
            allowImage: false,
            allowMusic: false,
            allowVideo: false,
            allowSystemActions: false,
            allowPlaceSearch: true
        )
        #expect(chatPlaceTools.compactMap { ($0["function"] as? [String: Any])?["name"] as? String } == ["search_places"])

        let chips = LiveSourceExtractor.extractSources(from: "参考 https://www.kuku.baidu.com/earth 和 https://support.google.com/help。")
        #expect(chips.map(\.domain) == ["kuku.baidu.com", "support.google.com"])

        // Multilingual Live Voice turn language detection (SenseVoice tags + script fallback)
        #expect(LiveSpeechLanguageDetector.detect(text: "Hello, how are you today?", asrLangTag: "<|en|>") == .en)
        #expect(LiveSpeechLanguageDetector.detect(text: "こんにちは、東京の天気は？", asrLangTag: "<|ja|>") == .ja)
        #expect(LiveSpeechLanguageDetector.detect(text: "안녕하세요 오늘 날씨 어때요", asrLangTag: "<|ko|>") == .ko)
        #expect(LiveSpeechLanguageDetector.detect(text: "帮我看看 Swift async 怎么写", asrLangTag: "<|zh|>") == .zh)
        #expect(LiveSpeechLanguageDetector.detect(text: "Can you explain quantum computing?") == .en)
        #expect(LiveSpeechLanguageDetector.detect(text: "ありがとうございます") == .ja)
        #expect(LiveVoiceSettings().buildLiveVoiceSystemPrompt(turnLanguage: .ja).contains("日本語"))
        #expect(LiveVoiceSettings().buildLiveVoiceSystemPrompt(turnLanguage: .en).contains("English"))

        // Container-UUID-proof sandbox path relativization
        let staleAbs = "/var/mobile/Containers/Data/Application/OLD-UUID-1234/Documents/default-workspace/.attachments/a1b2-cat.jpg"
        #expect(SandboxPathResolver.makeRelativeIfInSandbox(staleAbs) == "Documents/default-workspace/.attachments/a1b2-cat.jpg")
    }

    @Test("Markdown generated image extraction, workspace root prefix stripping, live summary, and multi-format read_file")
    func markdownImageAndWorkspaceReaderTests() async throws {
        // 1. Markdown image URL extraction (signed remote URLs + data URI)
        let md = """
        ![竖构图日系二次元动漫插画](https://vision.azusan.art/media/3c26ece3c40f4ce7b787882cb9e8dc03.png?e=1798536720&s=c5462248)

        我按原图风格生成了一张。
        ![inline](data:image/png;base64,iVBORw0KGgo=)
        """
        let imgs = LocalDeliveryExtractor.extractMarkdownImageURLs(from: md)
        #expect(imgs.count == 2)
        #expect(imgs[0].alt == "竖构图日系二次元动漫插画")
        #expect(imgs[0].urlString.contains("3c26ece3c40f4ce7b787882cb9e8dc03.png"))
        #expect(imgs[1].urlString.hasPrefix("data:image/png;base64,"))
        #expect(LocalDeliveryExtractor.imageCacheFileName(for: imgs[0].urlString).hasSuffix(".png"))

        // 2. Workspace root prefix stripping (`Download/notes.txt` inside `.../Download`) + HTML-doc reading + live summary
        let baseTmp = FileManager.default.temporaryDirectory.appendingPathComponent("dsh-ws-\(UUID().uuidString)", isDirectory: true)
        let downloadDir = baseTmp.appendingPathComponent("Download", isDirectory: true)
        try FileManager.default.createDirectory(at: downloadDir.appendingPathComponent("sub", isDirectory: true), withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: baseTmp) }

        try Data("hello workspace".utf8).write(to: downloadDir.appendingPathComponent("notes.txt"))
        try Data("<html><body><h1>报告标题</h1><p>核心正文内容</p></body></html>".utf8).write(to: downloadDir.appendingPathComponent("guide.doc"))
        try Data("nested".utf8).write(to: downloadDir.appendingPathComponent("sub/deep.md"))

        let engine = LocalSandboxToolEngine(workspaceRoot: downloadDir)
        let lsRoot = await engine.executeTool(name: "list_files", argumentsJSON: #"{"path":"Download"}"#, permission: .auto)
        #expect(lsRoot.succeeded == true)
        #expect(lsRoot.output.contains("notes.txt"))
        #expect(lsRoot.output.contains("sub/deep.md"))

        let readPrefixed = await engine.executeTool(name: "read_file", argumentsJSON: #"{"path":"Download/notes.txt"}"#, permission: .auto)
        #expect(readPrefixed.succeeded == true)
        #expect(readPrefixed.output == "hello workspace")

        let readDoc = await engine.executeTool(name: "read_file", argumentsJSON: #"{"path":"guide.doc"}"#, permission: .auto)
        #expect(readDoc.succeeded == true)
        #expect(readDoc.output.contains("报告标题"))
        #expect(readDoc.output.contains("核心正文内容"))

        let summary = engine.buildWorkspaceSummary()
        #expect(summary.contains("notes.txt"))
        #expect(summary.contains("guide.doc"))
        #expect(summary.contains("sub/deep.md"))

        // 3. Bound workspace guarantees workspace tools even in `.phone` mode
        let phoneBoundTools = LocalSandboxToolEngine.toolsSchema(
            taskMode: .phone,
            allowWrite: true,
            allowNetwork: false,
            allowImage: false,
            allowMusic: false,
            allowVideo: false,
            allowSystemActions: true,
            hasBoundWorkspace: true
        )
        let toolNames = phoneBoundTools.compactMap { ($0["function"] as? [String: Any])?["name"] as? String }
        #expect(toolNames.contains("list_files"))
        #expect(toolNames.contains("read_file"))
    }

    @Test("GoThinkingStatus frameAt, label substitution, validation, and bundled rice-eating plugin decoding")
    func thinkingStatusPluginParity() throws {
        let sample = GoThinkingStatus(
            imageBase64: "c3ByaXRl",
            columns: 2,
            rows: 2,
            frameDurations: [100, 200, 100, 300],
            labelTemplate: "蓝色大肥鱼干饭中，用时{duration}",
            sizeDp: 96
        )
        #expect(sample.label(duration: "6 分 13 秒") == "蓝色大肥鱼干饭中，用时6 分 13 秒")
        #expect(sample.totalDurationMillis == 700)
        #expect(sample.frameAt(elapsedMillis: 0) == 0)
        #expect(sample.frameAt(elapsedMillis: 99) == 0)
        #expect(sample.frameAt(elapsedMillis: 100) == 1)
        #expect(sample.frameAt(elapsedMillis: 299) == 1)
        #expect(sample.frameAt(elapsedMillis: 300) == 2)
        #expect(sample.frameAt(elapsedMillis: 400) == 3)
        #expect(sample.frameAt(elapsedMillis: 700) == 0)
        #expect(sample.frameAt(elapsedMillis: 850) == 1)

        // Decode real bundled `go.official.rice.thinking.json` (13x13, 159 frames, ~24fps, 96dp)
        let repoRoot = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent()
            .deletingLastPathComponent()
            .deletingLastPathComponent()
        let riceURL = repoRoot.appendingPathComponent("App/Resources/Marketplace/go.official.rice.thinking.json")
        let riceRaw = try String(contentsOf: riceURL, encoding: .utf8)
        let ricePlugin = try GoPluginCodec.decode(riceRaw, appVersion: 10200)
        let thinking = try #require(ricePlugin.thinking)
        #expect(ricePlugin.id == "go.official.rice.thinking")
        #expect(ricePlugin.name == "蓝色大肥鱼干饭中")
        #expect(thinking.columns == 13)
        #expect(thinking.rows == 13)
        #expect(thinking.frameDurations.count == 159)
        #expect(thinking.effectiveSizeDp == 96)
        #expect(thinking.totalDurationMillis == 6623)
        #expect(thinking.frameAt(elapsedMillis: 0) == 0)
        #expect(thinking.frameAt(elapsedMillis: 6622) == 158)
        #expect(thinking.frameAt(elapsedMillis: 6623) == 0)
    }

    @Test("OfficeDocumentKit generates and parses real .docx, .pptx, .xlsx, HTML-.doc, and create_office_document tool")
    func officeDocumentKitRoundTrip() async throws {
        // 1. Word .docx round-trip with CJK, headings, bullets, and table
        let docxData = OfficeDocumentGenerator.generateDocx(
            title: "季度产品评审报告",
            subtitle: "2026 Q4 · DSHarness Go",
            markdown: """
            # 核心成果
            本季度完成了 **iOS** 与 **Android** 双端办公文档兼容。
            - 支持原生 Word (.docx / .doc)
            - 支持原生 PPT (.pptx / .ppt)

            | 平台 | 格式支持 | 状态 |
            | --- | --- | --- |
            | iOS | DOCX/PPTX/XLSX | 已完成 |
            | Android | DOCX/PPTX/XLSX | 已完成 |
            """
        )
        #expect(docxData.prefix(2) == Data([0x50, 0x4B]))
        let parsedDocx = OfficeDocumentParser.parse(data: docxData, fileName: "季度产品评审报告.docx")
        #expect(parsedDocx.type == .word)
        #expect(parsedDocx.plainText.contains("季度产品评审报告"))
        #expect(parsedDocx.plainText.contains("支持原生 Word"))
        #expect(parsedDocx.wordBlocks.contains { if case .table = $0 { return true }; return false })

        // 2. HTML-based legacy .doc (like `会话记录.doc`)
        let htmlDoc = """
        <html xmlns:w="urn:schemas-microsoft-com:office:word"><body><h1>会话记录</h1><p>这是一份从聊天导出的 Word 文档。</p></body></html>
        """
        let parsedLegacyDoc = OfficeDocumentParser.parse(data: Data(htmlDoc.utf8), fileName: "会话记录.doc")
        #expect(parsedLegacyDoc.type == .word)
        #expect(parsedLegacyDoc.htmlSource?.contains("会话记录") == true)
        #expect(parsedLegacyDoc.plainText.contains("这是一份从聊天导出的 Word 文档"))

        // 3. PowerPoint .pptx round-trip with multi-slide & notes
        let pptxData = OfficeDocumentGenerator.generatePptx(
            title: "AI 产品路线图",
            subtitle: "面向移动端与桌面端",
            slides: [
                .init(title: "AI 产品路线图", subtitle: "面向移动端与桌面端"),
                .init(title: "核心能力", bullets: ["原生多端协同", "内置办公文档渲染"], notes: "重点演示 PPT 翻页效果"),
            ]
        )
        let parsedPptx = OfficeDocumentParser.parse(data: pptxData, fileName: "路线图.pptx")
        #expect(parsedPptx.type == .presentation)
        #expect(parsedPptx.slides.count == 2)
        #expect(parsedPptx.slides[1].title == "核心能力")
        #expect(parsedPptx.slides[1].bullets.contains { $0.contains("内置办公文档渲染") })
        #expect(parsedPptx.slides[1].notes?.contains("翻页效果") == true)

        // 4. Excel .xlsx round-trip with multiple sheets & numeric cells
        let xlsxData = OfficeDocumentGenerator.generateXlsx(sheets: [
            .init(name: "营收汇总", headers: ["月份", "收入(万元)", "增长率"], rows: [["10月", "128.5", "18%"], ["11月", "156", "21.4%"]]),
            .init(name: "成本明细", headers: ["项目", "金额"], rows: [["算力", "42"]]),
        ])
        let parsedXlsx = OfficeDocumentParser.parse(data: xlsxData, fileName: "财务报表.xlsx")
        #expect(parsedXlsx.type == .spreadsheet)
        #expect(parsedXlsx.sheets.count == 2)
        #expect(parsedXlsx.sheets[0].name == "营收汇总")
        #expect(parsedXlsx.sheets[0].rows.count == 3)
        #expect(parsedXlsx.sheets[0].rows[1] == ["10月", "128.5", "18%"])
        #expect(parsedXlsx.sheets[1].name == "成本明细")

        // 5. create_office_document tool execution & Chat mode offering with allowOfficeDocuments: true
        let chatOfficeTools = LocalSandboxToolEngine.toolsSchema(
            taskMode: .chat, allowWrite: true, allowNetwork: false, allowImage: false,
            allowMusic: false, allowVideo: false, allowSystemActions: false,
            hasBoundWorkspace: false, allowOfficeDocuments: true
        )
        #expect(chatOfficeTools.compactMap { ($0["function"] as? [String: Any])?["name"] as? String } == ["create_office_document"])

        let tmp = FileManager.default.temporaryDirectory.appendingPathComponent("dsh-office-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: tmp, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: tmp) }
        let engine = LocalSandboxToolEngine(workspaceRoot: tmp)
        let res = await engine.executeTool(
            name: "create_office_document",
            argumentsJSON: ###"{"format":"docx","filename":"星空地球说明","title":"星空地球","content_markdown":"## 简介\n支持三维地球交互。"}"###,
            permission: .auto
        )
        #expect(res.succeeded == true)
        #expect(res.deliveredFile?.name == "星空地球说明.docx")
        #expect(res.deliveredFile?.kind == .office)
        let readBack = await engine.executeTool(name: "read_file", argumentsJSON: #"{"path":"星空地球说明.docx"}"#, permission: .auto)
        #expect(readBack.succeeded == true)
        #expect(readBack.output.contains("支持三维地球交互"))
    }

    @Test("LiveReplyLanguageDirective honors bilingual user overrides like '我说中文，你说英文' across turns & resets cleanly")
    func liveVoiceBilingualReplyDirective() {
        // 1. User says "我说中文，你说英文" -> locks AI reply to English immediately
        let turn1 = LiveReplyLanguageDirective.resolve(
            utterance: "我说中文，你说英文",
            spokenLanguage: .zh,
            currentSessionOverride: nil
        )
        #expect(turn1.directive == .lockReplyLanguage(.en))
        #expect(turn1.nextSessionOverride == .en)
        #expect(turn1.effectiveReplyLanguage == .en)
        #expect(turn1.isUserLocked == true)

        // 2. Next turn: user speaks Chinese again ("今天中午吃什么好呢") -> AI MUST stay locked to English!
        let turn2 = LiveReplyLanguageDirective.resolve(
            utterance: "今天中午吃什么好呢",
            spokenLanguage: .zh,
            currentSessionOverride: turn1.nextSessionOverride
        )
        #expect(turn2.directive == .none)
        #expect(turn2.nextSessionOverride == .en)
        #expect(turn2.effectiveReplyLanguage == .en)
        #expect(turn2.isUserLocked == true)
        #expect(turn2.effectiveReplyLanguage!.wireLanguageHint(isUserLocked: true).contains("English"))

        // 3. Switch to Japanese mid-session ("以后用日语回答我")
        let turn3 = LiveReplyLanguageDirective.resolve(
            utterance: "以后用日语回答我",
            spokenLanguage: .zh,
            currentSessionOverride: turn2.nextSessionOverride
        )
        #expect(turn3.nextSessionOverride == .ja)
        #expect(turn3.effectiveReplyLanguage == .ja)

        // 4. Reset back to auto-matching ("我说什么语言你就说什么")
        let turn4 = LiveReplyLanguageDirective.resolve(
            utterance: "我说什么语言你就说什么",
            spokenLanguage: .zh,
            currentSessionOverride: turn3.nextSessionOverride
        )
        #expect(turn4.directive == .resetToAutoMatch)
        #expect(turn4.nextSessionOverride == nil)
        #expect(turn4.effectiveReplyLanguage == .zh)
        #expect(turn4.isUserLocked == false)

        // 5. One-off translation question ("苹果用英文怎么说？") must NOT permanently lock session AND must NOT force Chinese-only
        let translateTurn = LiveReplyLanguageDirective.resolve(
            utterance: "苹果用英文怎么说？",
            spokenLanguage: .zh,
            currentSessionOverride: nil
        )
        #expect(translateTurn.directive == .oneTurnFlexible)
        #expect(translateTurn.nextSessionOverride == nil)
        #expect(translateTurn.effectiveReplyLanguage == nil)

        // 6. Guard: user talking about themselves ("我只会说中文") does NOT trigger a false lock
        #expect(LiveReplyLanguageDirective.detect(in: "我只会说中文") == .none)
        #expect(LiveReplyLanguageDirective.detect(in: "I speak Chinese, you speak English") == .lockReplyLanguage(.en))
        #expect(LiveReplyLanguageDirective.detect(in: "英語で答えて") == .lockReplyLanguage(.en))
        #expect(LiveReplyLanguageDirective.detect(in: "영어로 대답해") == .lockReplyLanguage(.en))
    }

    @Test("ChatMessageActionBarPolicy hides action bar during active multi-step turns and on intermediate assistant blocks")
    func chatMessageActionBarPolicyTests() {
        let messages: [ChatMessage] = [
            ChatMessage(id: "u1", role: .user, content: "上一轮问题"),
            ChatMessage(id: "a1", role: .assistant, content: "上一轮最终回答"),
            ChatMessage(id: "u2", role: .user, content: "下载一首无版权音乐"),
            ChatMessage(id: "a2-step1", role: .assistant, content: "我先搜索可直链下载的 CC0 曲目"),
            ChatMessage(id: "a2-step2", role: .assistant, content: "曲目确认：A Sharp Groovin Blues"),
        ]

        // While turn 2 is STILL running:
        // - Earlier completed turn 1 assistant message STILL keeps its action bar
        #expect(ChatMessageActionBarPolicy.shouldShowActionBar(messages: messages, at: 1, isCurrentlyStreaming: true) == true)
        // - BOTH step 1 (committed) and step 2 (streaming) in the active running turn MUST hide the action bar!
        #expect(ChatMessageActionBarPolicy.shouldShowActionBar(messages: messages, at: 3, isCurrentlyStreaming: true) == false)
        #expect(ChatMessageActionBarPolicy.shouldShowActionBar(messages: messages, at: 4, isCurrentlyStreaming: true) == false)

        // Even when live buffer temporarily cleared (only a2-step1 committed) while desktop session is still running:
        let midTurn = Array(messages.prefix(4))
        #expect(ChatMessageActionBarPolicy.shouldShowActionBar(messages: midTurn, at: 3, isCurrentlyStreaming: true) == false)

        // Once turn 2 finishes (isCurrentlyStreaming == false):
        // - Intermediate step 1 stays uncluttered (no action bar wedged mid-reply)
        #expect(ChatMessageActionBarPolicy.shouldShowActionBar(messages: messages, at: 3, isCurrentlyStreaming: false) == false)
        // - Final assistant message shows the single action bar!
        #expect(ChatMessageActionBarPolicy.shouldShowActionBar(messages: messages, at: 4, isCurrentlyStreaming: false) == true)
    }

    @Test("LocalSandboxToolEngine Ask mode requires approval for ALL file creation, modification, deletion, Office docs, media & terminal writes")
    func localAskPermissionModeEnforcementTests() throws {
        let tmpDir = FileManager.default.temporaryDirectory.appendingPathComponent("dsh-ask-perm-\(UUID().uuidString)", isDirectory: true)
        defer { try? FileManager.default.removeItem(at: tmpDir) }
        let engine = LocalSandboxToolEngine(workspaceRoot: tmpDir)

        // Ask mode: EVERY mutating / file-creating / network / system tool MUST prompt!
        for mutating in ["write_file", "delete_file", "create_office_document", "generate_image", "generate_music", "generate_video", "http_get", "ios_system_action"] {
            #expect(engine.requiresUserApproval(toolName: mutating, permission: .ask) == true, "Expected .ask to prompt for \(mutating)")
            #expect(engine.isBlockedByReadOnly(toolName: mutating, permission: .readOnly) == true, "Expected .readOnly to block \(mutating)")
        }

        // Ask mode: read-only tools must NOT prompt and must NOT be blocked in readOnly
        for ro in ["list_files", "read_file", "search_files", "search_places"] {
            #expect(engine.requiresUserApproval(toolName: ro, permission: .ask) == false)
            #expect(engine.isBlockedByReadOnly(toolName: ro, permission: .readOnly) == false)
        }

        // Auto mode: workspace writes auto-allowed, high-risk delete/system still prompt
        #expect(engine.requiresUserApproval(toolName: "write_file", permission: .auto) == false)
        #expect(engine.requiresUserApproval(toolName: "create_office_document", permission: .auto) == false)
        #expect(engine.requiresUserApproval(toolName: "delete_file", permission: .auto) == true)
        #expect(engine.requiresUserApproval(toolName: "ios_system_action", permission: .auto) == false)

        // FullAccess mode: never prompts
        #expect(engine.requiresUserApproval(toolName: "write_file", permission: .fullAccess) == false)
        #expect(engine.requiresUserApproval(toolName: "delete_file", permission: .fullAccess) == false)

        // Terminal mutating commands under Ask mode must require approval
        #expect(LocalSandboxToolEngine.terminalCommandRequiresApproval("write note.txt hello", permission: .ask) == true)
        #expect(LocalSandboxToolEngine.terminalCommandRequiresApproval("touch a.txt", permission: .ask) == true)
        #expect(LocalSandboxToolEngine.terminalCommandRequiresApproval("mkdir docs", permission: .ask) == true)
        #expect(LocalSandboxToolEngine.terminalCommandRequiresApproval("rm a.txt", permission: .ask) == true)
        #expect(LocalSandboxToolEngine.terminalCommandRequiresApproval("ls -la", permission: .ask) == false)

        // Pure deliverable detection MUST NOT touch disk before user approval
        let md = "```html\n<!DOCTYPE html><html><head><title>测试页面</title></head><body><h1>Hello World</h1></body></html>\n```"
        let detected = LocalDeliveryExtractor.detectDeliverables(from: md, messageId: "m123456")
        #expect(detected.count == 1)
        #expect(detected[0].fileName.hasSuffix(".html"))
        let contentsBeforeApproval = (try? FileManager.default.contentsOfDirectory(atPath: tmpDir.path)) ?? []
        #expect(contentsBeforeApproval.isEmpty)
    }

    @Test("ChatStarterPromptEngine rotates diverse categories, distinct icons, and all 7 languages without repeating")
    func dynamicStarterPromptEngineTests() {
        // 1. Every sampled batch of 3 must contain 3 distinct categories and 3 distinct icons
        for seed: UInt64 in 1...25 {
            let batch = ChatStarterPromptEngine.sample(count: 3, language: .zhHans, hour: 14, seed: seed)
            #expect(batch.count == 3)
            #expect(Set(batch.map(\.category)).count == 3)
            #expect(Set(batch.map(\.icon)).count == 3)
            #expect(Set(batch.map(\.id)).count == 3)
        }

        // 2. Refreshing with excludingIds must yield zero overlap with the previous batch
        let first = ChatStarterPromptEngine.sample(count: 3, language: .zhHans, hour: 10, seed: 42)
        let second = ChatStarterPromptEngine.sample(
            count: 3,
            language: .zhHans,
            hour: 10,
            excludingIds: Set(first.map(\.id)),
            seed: 42
        )
        #expect(Set(first.map(\.id)).isDisjoint(with: Set(second.map(\.id))))

        // 3. All 7 built-in languages produce native non-empty titles, and hot pelican prompt appears in rotations
        var sawPelican = false
        for seed: UInt64 in 1...80 {
            let batch = ChatStarterPromptEngine.sample(count: 3, language: .zhHans, hour: 14, seed: seed)
            if batch.contains(where: { $0.id == "hot_pelican_bike" && $0.title == "写一个鹈鹕骑自行车" && $0.icon == "bicycle" }) {
                sawPelican = true
                break
            }
        }
        #expect(sawPelican == true)

        for pref: AppLanguagePreference in [.zhHans, .zhHant, .en, .ja, .ko, .es, .fr] {
            let items = ChatStarterPromptEngine.sample(count: 3, language: pref, hour: 18, seed: 99)
            #expect(items.count == 3)
            for item in items {
                #expect(!item.title.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                #expect(!item.icon.isEmpty)
            }
        }

        // 4. Claude models map to Claude starburst (.claude) while Anthropic provider keeps vendor (.anthropic)
        #expect(ModelVendorBrand.detect(modelId: "claude-haiku-5.5", providerName: "Anthropic") == .claude)
        #expect(ModelVendorBrand.detect(modelId: "claude-3-7-sonnet", providerName: "OpenRouter") == .claude)
        #expect(ModelVendorBrand.detectProvider(name: "Anthropic", baseURL: "https://api.anthropic.com") == .anthropic)

        // 5. DictationTextMerger preserves existing drafts on silent stops and joins CJK / Latin speech cleanly
        #expect(DictationTextMerger.merge(existing: "喂喂喂。", spoken: "") == "喂喂喂。")
        #expect(DictationTextMerger.merge(existing: "", spoken: "  喂喂喂。 ") == "喂喂喂。")
        #expect(DictationTextMerger.merge(existing: "喂喂喂。", spoken: "听得到吗？") == "喂喂喂。听得到吗？")
        #expect(DictationTextMerger.merge(existing: "Hello", spoken: "world") == "Hello world")
    }

    @Test("Per-conversation taskMode Codable migration and ConversationComposerState isolation")
    func perConversationStateTests() throws {
        // 1. Legacy persisted conversation with boundFolderId migrates to .smart; unbound migrates to .chat
        let legacyBoundJSON = #"{"id":"c1","title":"旧任务","boundFolderId":"folder-1","messages":[]}"#
        let legacyChatJSON = #"{"id":"c2","title":"旧聊天","messages":[]}"#
        let decBound = try JSONDecoder().decode(ChatConversation.self, from: Data(legacyBoundJSON.utf8))
        let decChat = try JSONDecoder().decode(ChatConversation.self, from: Data(legacyChatJSON.utf8))
        #expect(decBound.taskMode == .smart)
        #expect(decChat.taskMode == .chat)

        // 2. Explicit taskMode round-trips cleanly
        let conv = ChatConversation(id: "c3", title: "工作区任务", taskMode: .workspace)
        let encoded = try JSONEncoder().encode(conv)
        let decoded = try JSONDecoder().decode(ChatConversation.self, from: encoded)
        #expect(decoded.taskMode == .workspace)

        // 3. ConversationComposerState empty/editing semantics
        var state = ConversationComposerState()
        #expect(state.isEmpty == true)
        #expect(state.isEditing == false)
        state.text = "求解 $x^2 + 1 = 0$"
        #expect(state.isEmpty == false)
        state.editingMessageId = "m1"
        #expect(state.isEditing == true)
    }

    @Test("MathMarkdownParser, MarkdownBlockParser, and LaTeXMathParser handle inline/display math, currency guards, and streaming")
    func mathParserAndLatexASTTests() {
        // 1. Inline `$...$` and `\(...\)` + Display `$$...$$` and `\[...\]`
        let mixed = "求解 $ax^2 + bx + c = 0$，解为 \\(x = \\frac{-b \\pm \\sqrt{b^2-4ac}}{2a}\\)。"
        let segs = MathMarkdownParser.parseInlineSegments(mixed)
        #expect(segs == [
            .text("求解 "),
            .inlineMath("ax^2 + bx + c = 0"),
            .text("，解为 "),
            .inlineMath("x = \\frac{-b \\pm \\sqrt{b^2-4ac}}{2a}"),
            .text("。"),
        ])

        // 2. Currency & inline code protection (NEVER falsely parsed as math!)
        #expect(MathMarkdownParser.containsMath("This item costs $100 today.") == false)
        #expect(MathMarkdownParser.containsMath("Prices range from $5 and $10 per unit.") == false)
        #expect(MathMarkdownParser.containsMath("Use `$HOME` or `$PATH` in bash.") == false)
        #expect(MathMarkdownParser.containsMath("Escaped \\$10 and \\$20 stay literal.") == false)

        // 3. Live composer preview (`allowUnclosedTrailing: true`) previews partial math but ignores currency typing
        #expect(MathMarkdownParser.containsMath("计算 $x^2 + 1", allowUnclosedTrailing: true) == true)
        #expect(MathMarkdownParser.containsMath("$$\\frac{1}{2}", allowUnclosedTrailing: true) == true)
        #expect(MathMarkdownParser.containsMath("\\(\\alpha + \\beta", allowUnclosedTrailing: true) == true)
        #expect(MathMarkdownParser.containsMath("价格 $199", allowUnclosedTrailing: true) == false)

        // 4. Multi-line `$$...$$`, `\[...\]`, ```math``` blocks, inline display math splitting & tables
        let doc = """
        # 高斯积分

        标准形式如下：

        $$
        \\int_{-\\infty}^{\\infty} e^{-x^2}\\,dx = \\sqrt{\\pi}
        $$

        也可以写成 \\[E = mc^2\\] 嵌入段落。

        ```math
        A = \\begin{pmatrix} 1 & 2 \\\\ 3 & 4 \\end{pmatrix}
        ```

        | 名称 | 公式 |
        | --- | --- |
        | 欧拉公式 | $e^{i\\pi} + 1 = 0$ |
        """
        let blocks = MarkdownBlockParser.parse(doc)
        #expect(blocks.contains(.heading(1, "高斯积分")))
        #expect(blocks.contains(.mathBlock("\\int_{-\\infty}^{\\infty} e^{-x^2}\\,dx = \\sqrt{\\pi}")))
        #expect(blocks.contains(.mathBlock("E = mc^2")))
        #expect(blocks.contains(.mathBlock("A = \\begin{pmatrix} 1 & 2 \\\\ 3 & 4 \\end{pmatrix}")))
        #expect(blocks.contains(.table([["名称", "公式"], ["欧拉公式", "$e^{i\\pi} + 1 = 0$"]], alignments: [.unspecified, .unspecified])))

        // 5. Streaming unclosed display math renders cleanly instead of dumping raw backslashes
        let streamingDoc = "推导中：\n$$\n\\sum_{k=1}^{n} k"
        let streamingBlocks = MarkdownBlockParser.parse(streamingDoc, isStreaming: true)
        #expect(streamingBlocks == [.prose("推导中："), .mathBlock("\\sum_{k=1}^{n} k")])

        // 6. LaTeXMathParser AST verification (fractions, nth roots, scripts, cases, matrices, blackboard bold, negation)
        let fracAST = LaTeXMathParser.parse("\\frac{-b \\pm \\sqrt[3]{x^2 + 1}}{2a}")
        guard case let .fraction(num, den, hasRule, _) = fracAST else {
            Issue.record("Expected top-level .fraction AST")
            return
        }
        #expect(hasRule == true)
        #expect(den == .group([.number("2"), .variable("a")]))
        if case let .group(numItems) = num {
            #expect(numItems.contains(where: { if case .sqrt(index: .number("3"), radicand: _) = $0 { return true }; return false }))
        } else {
            Issue.record("Expected numerator group")
        }

        let casesAST = LaTeXMathParser.parse("\\begin{cases} x^2 & x \\ge 0 \\\\ -x & x < 0 \\end{cases}")
        guard case let .matrix(kind, rows) = casesAST else {
            Issue.record("Expected .matrix(.cases)")
            return
        }
        #expect(kind == .cases)
        #expect(rows.count == 2)
        #expect(rows[0].count == 2)

        let setAST = LaTeXMathParser.parse("x \\not\\in \\mathbb{R}")
        #expect(setAST == .group([.variable("x"), .symbol("∉", .relation), .text("ℝ", .blackboard)]))
    }

    @Test("ConversationDiskStore supports incremental per-conversation writes, fault-tolerant loading, partial-migration retry, and corrupt-index recovery")
    func conversationDiskStoreTests() throws {
        let tmpDir = FileManager.default.temporaryDirectory
            .appendingPathComponent("dsh-conv-store-\(UUID().uuidString)", isDirectory: true)
        defer { try? FileManager.default.removeItem(at: tmpDir) }

        let store = ConversationDiskStore(directoryURL: tmpDir)

        // 1. Corrupted legacy array: recovers valid elements to disk, yet returns `migratedFromLegacy == false` so legacy snapshot is preserved!
        let validA = ChatConversation(id: "conv-a", title: "会话 A", messages: [ChatMessage(role: .user, content: "你好 A")])
        let validB = ChatConversation(id: "conv-b", title: "会话 B", messages: [ChatMessage(role: .user, content: "你好 B")])
        let encA = String(data: try JSONEncoder().encode(validA), encoding: .utf8)!
        let encB = String(data: try JSONEncoder().encode(validB), encoding: .utf8)!
        let mixedLegacyJSON = "[\(encA), {\"broken\": true}, \(encB)]"

        let lossyMigrated = store.loadAll(legacyUserDefaultsData: Data(mixedLegacyJSON.utf8))
        #expect(lossyMigrated.migratedFromLegacy == false)
        #expect(lossyMigrated.conversations.map(\.id) == ["conv-a", "conv-b"])

        // 1b. Clean legacy array with a blocked target path for conv-b -> MUST NOT report migratedFromLegacy == true;
        // once unblocked, idempotent retry completes and passes read-back verification!
        let retryDir = tmpDir.appendingPathComponent("partial-retry", isDirectory: true)
        let retryStore = ConversationDiskStore(directoryURL: retryDir)
        try FileManager.default.createDirectory(at: retryDir, withIntermediateDirectories: true)
        // Create a directory at conv-b's file URL so atomic write to conv-b fails!
        let obstacleURL = retryStore.fileURL(for: "conv-b")
        try FileManager.default.createDirectory(at: obstacleURL, withIntermediateDirectories: true)
        let cleanLegacyData = try JSONEncoder().encode([validA, validB])

        let partialMig = retryStore.loadAll(legacyUserDefaultsData: cleanLegacyData)
        #expect(partialMig.migratedFromLegacy == false, "Partial write failure MUST preserve legacy snapshot")
        #expect(partialMig.conversations.map(\.id) == ["conv-a", "conv-b"])

        // Clear obstacle and retry idempotently
        try FileManager.default.removeItem(at: obstacleURL)
        let completedMig = retryStore.loadAll(legacyUserDefaultsData: cleanLegacyData)
        #expect(completedMig.migratedFromLegacy == true)
        #expect(completedMig.conversations.map(\.id) == ["conv-a", "conv-b"])

        // 1c. Corrupting index.json MUST recover all valid conv-*.json files and rebuild index.json!
        let indexURL = retryDir.appendingPathComponent("index.json")
        try Data("{corrupted index json".utf8).write(to: indexURL, options: .atomic)
        let recoveredFromCorruptIndex = retryStore.loadAll()
        #expect(Set(recoveredFromCorruptIndex.conversations.map(\.id)) == Set(["conv-a", "conv-b"]))

        // 1d. Lightweight startup load hydrates active conversation immediately and leaves rest as lazy shells
        let startup = retryStore.loadForStartup()
        #expect(startup.conversations.count == 2)
        #expect(startup.conversations[0].messages.count == 1)
        #expect(startup.unhydratedIds.count == 1)

        // 2. Incremental single-conversation update + delete
        var updatedB = validB
        updatedB.messages.append(ChatMessage(role: .assistant, content: "增量写入回复"))
        store.saveConversationAsync(updatedB, orderedIds: ["conv-b", "conv-a"])
        store.flush()

        let reloaded = store.loadAll()
        #expect(reloaded.migratedFromLegacy == false)
        #expect(reloaded.conversations.map(\.id) == ["conv-b", "conv-a"])
        #expect(reloaded.conversations[0].messages.count == 2)

        // 3. Fault isolation: corrupting conv-a on disk must NOT break loading conv-b
        try Data("{corrupted json".utf8).write(to: store.fileURL(for: "conv-a"), options: .atomic)
        let partial = store.loadAll()
        #expect(partial.conversations.map(\.id) == ["conv-b"])

        // 4. Delete removes the file and updates index
        store.deleteConversationAsync(id: "conv-a", orderedIds: ["conv-b"])
        store.flush()
        #expect(!FileManager.default.fileExists(atPath: store.fileURL(for: "conv-a").path))
        #expect(store.loadAll().conversations.map(\.id) == ["conv-b"])
    }

    @Test("MarkdownBlockParser.splitStablePrefixAndTail preserves exact equivalence and protects open fences and math blocks")
    func markdownIncrementalSplitTests() {
        // 1. Multi-block document with code fence, display math, lists, and active tail
        let fullDoc = """
        # 标题一

        第一段包含行内公式 $E = mc^2$ 和普通文字。

        ```swift
        func greet() {

            print("blank line inside code fence")
        }
        ```

        $$
        \\int_0^1 x^2\\,dx

        = \\frac{1}{3}
        $$

        - 列表项一
        - 列表项二

        正在流式输出的最后一段 $a^2 + b^2
        """

        let (stable, tail) = MarkdownBlockParser.splitStablePrefixAndTail(fullDoc)
        #expect(!stable.isEmpty)
        #expect(tail.contains("正在流式输出的最后一段"))
        #expect(stable + tail == fullDoc)

        let incrementalBlocks = MarkdownBlockParser.parse(stable, isStreaming: false)
            + MarkdownBlockParser.parse(tail, isStreaming: true)
        let fullBlocks = MarkdownBlockParser.parse(fullDoc, isStreaming: true)
        #expect(incrementalBlocks == fullBlocks)

        // 2. Open code fence containing a blank line must NOT be split in the middle
        let openFence = "前言\n\n```python\ndef f():\n\n    return 1"
        let (fStable, fTail) = MarkdownBlockParser.splitStablePrefixAndTail(openFence)
        #expect(fStable == "前言\n\n")
        #expect(fTail.hasPrefix("```python"))
        #expect(
            MarkdownBlockParser.parse(fStable, isStreaming: false) + MarkdownBlockParser.parse(fTail, isStreaming: true)
            == MarkdownBlockParser.parse(openFence, isStreaming: true)
        )

        // 3. Open multi-line display math `$$` containing a blank line must NOT be split inside the math block
        let openMath = "说明文字\n\n$$\nx = 1\n\ny = 2"
        let (mStable, mTail) = MarkdownBlockParser.splitStablePrefixAndTail(openMath)
        #expect(mStable == "说明文字\n\n")
        #expect(mTail.hasPrefix("$$"))
    }

    @Test("Voice pack catalog isolates SenseVoice ASR from TTS engines and validates file integrity")
    func voicePackIsolationAndIntegrityTests() throws {
        let asr = OnDeviceVoiceModelCatalog.senseVoiceMultilingualASR
        #expect(asr.isASRPack == true)
        #expect(asr.engine == .system)
        #expect(OnDeviceVoiceModelCatalog.kokoroZhEn.isASRPack == false)
        #expect(OnDeviceVoiceModelCatalog.zipVoiceZhEn.isASRPack == false)
        #expect(OnDeviceVoiceModelCatalog.omniVoiceQ4.isASRPack == false)

        let tmpDir = FileManager.default.temporaryDirectory
            .appendingPathComponent("dsh-voice-check-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: tmpDir, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: tmpDir) }

        let syntheticPack = OnDeviceVoiceModelPack(
            id: "test-pack",
            name: "Test Pack",
            subtitleZh: "测试语音包",
            engine: .onDeviceOmniVoice,
            sizeLabel: "200 KB",
            totalBytes: 200_000,
            minRamGB: 4,
            supportsCloning: false,
            supportsVoiceDesign: false,
            licenseId: "Apache-2.0",
            requiresNonCommercialConsent: false,
            isASRPack: false,
            files: [
                OnDeviceVoiceModelFile(relativePath: "weights.gguf", repoId: "r", remotePath: "weights.gguf", approxBytes: 150_000),
                OnDeviceVoiceModelFile(relativePath: "vocab.txt", repoId: "r", remotePath: "vocab.txt", approxBytes: 100),
            ]
        )

        // Empty directory -> fails
        #expect(syntheticPack.meetsIntegrityCheck(at: tmpDir) == false)

        // Tiny / truncated file with wrong magic -> fails
        try Data("NOTG".utf8).write(to: tmpDir.appendingPathComponent("weights.gguf"))
        try Data("ok".utf8).write(to: tmpDir.appendingPathComponent("vocab.txt"))
        #expect(syntheticPack.meetsIntegrityCheck(at: tmpDir) == false)

        // Valid size (>= 90% of 150KB) but bad GGUF magic -> fails
        var badMagicPayload = Data(repeating: 0x11, count: 145_000)
        try badMagicPayload.write(to: tmpDir.appendingPathComponent("weights.gguf"))
        #expect(syntheticPack.meetsIntegrityCheck(at: tmpDir) == false)

        // Valid size AND valid GGUF magic -> passes!
        badMagicPayload[0] = 0x47
        badMagicPayload[1] = 0x47
        badMagicPayload[2] = 0x55
        badMagicPayload[3] = 0x46
        try badMagicPayload.write(to: tmpDir.appendingPathComponent("weights.gguf"))
        #expect(syntheticPack.meetsIntegrityCheck(at: tmpDir) == true)
    }

    @Test("AutomationScheduleEvaluator honors exact onceDate, daily wallTime, ISO weekdays, and prevents premature runs")
    func automationScheduleEvaluatorTests() throws {
        var cal = Calendar(identifier: .gregorian)
        cal.timeZone = TimeZone(secondsFromGMT: 8 * 3600)!

        func makeDate(_ y: Int, _ m: Int, _ d: Int, _ h: Int, _ min: Int) -> Date {
            cal.date(from: DateComponents(year: y, month: m, day: d, hour: h, minute: min, second: 0))!
        }

        // 1. Regression for Audit #11: `.once` scheduled 7 days in the future MUST NOT be due now!
        let now = makeDate(2026, 6, 1, 10, 0) // Monday (ISO 1)
        let sevenDaysLater = makeDate(2026, 6, 8, 9, 0)
        let futureOnceTask = AutomationTaskItem(
            title: "7天后执行",
            prompt: "report",
            providerId: "p1",
            model: "m1",
            schedule: .once,
            wallTime: "09:00",
            onceDate: sevenDaysLater,
            createdAt: now
        )
        #expect(AutomationScheduleEvaluator.isDue(futureOnceTask, lastRunAt: nil, now: now, calendar: cal) == false)
        #expect(AutomationScheduleEvaluator.isDue(futureOnceTask, lastRunAt: nil, now: makeDate(2026, 6, 8, 8, 59), calendar: cal) == false)
        #expect(AutomationScheduleEvaluator.isDue(futureOnceTask, lastRunAt: nil, now: makeDate(2026, 6, 8, 9, 0), calendar: cal) == true)
        // Once it has run, it must NEVER run again
        #expect(AutomationScheduleEvaluator.isDue(futureOnceTask, lastRunAt: makeDate(2026, 6, 8, 9, 1), now: makeDate(2026, 6, 9, 9, 0), calendar: cal) == false)

        // 2. `.daily` honors wallTime and prevents duplicate runs on the same day
        let dailyTask = AutomationTaskItem(
            title: "每日简报",
            prompt: "brief",
            providerId: "p1",
            model: "m1",
            schedule: .daily,
            wallTime: "14:30",
            createdAt: makeDate(2026, 6, 1, 10, 0)
        )
        #expect(AutomationScheduleEvaluator.isDue(dailyTask, lastRunAt: nil, now: makeDate(2026, 6, 1, 14, 29), calendar: cal) == false)
        #expect(AutomationScheduleEvaluator.isDue(dailyTask, lastRunAt: nil, now: makeDate(2026, 6, 1, 14, 30), calendar: cal) == true)
        #expect(AutomationScheduleEvaluator.isDue(dailyTask, lastRunAt: makeDate(2026, 6, 1, 14, 31), now: makeDate(2026, 6, 1, 23, 59), calendar: cal) == false)
        #expect(AutomationScheduleEvaluator.isDue(dailyTask, lastRunAt: makeDate(2026, 6, 1, 14, 31), now: makeDate(2026, 6, 2, 14, 30), calendar: cal) == true)

        // 3. `.weekly` respects ISO weekdays (3 = Wednesday)
        let weeklyTask = AutomationTaskItem(
            title: "周三复盘",
            prompt: "review",
            providerId: "p1",
            model: "m1",
            schedule: .weekly,
            wallTime: "09:00",
            weekdays: [3],
            createdAt: makeDate(2026, 6, 1, 8, 0) // Monday
        )
        #expect(AutomationScheduleEvaluator.isDue(weeklyTask, lastRunAt: nil, now: makeDate(2026, 6, 2, 10, 0), calendar: cal) == false) // Tuesday
        #expect(AutomationScheduleEvaluator.isDue(weeklyTask, lastRunAt: nil, now: makeDate(2026, 6, 3, 8, 59), calendar: cal) == false) // Wed 08:59
        #expect(AutomationScheduleEvaluator.isDue(weeklyTask, lastRunAt: nil, now: makeDate(2026, 6, 3, 9, 0), calendar: cal) == true)   // Wed 09:00
        #expect(AutomationScheduleEvaluator.isDue(weeklyTask, lastRunAt: makeDate(2026, 6, 3, 9, 1), now: makeDate(2026, 6, 4, 9, 0), calendar: cal) == false)

        // 4. `.interval` and `.manual`
        let intervalTask = AutomationTaskItem(
            title: "每30分钟检查",
            prompt: "check",
            providerId: "p1",
            model: "m1",
            schedule: .interval,
            intervalMinutes: 30,
            createdAt: now
        )
        #expect(AutomationScheduleEvaluator.isDue(intervalTask, lastRunAt: nil, now: now.addingTimeInterval(29 * 60), calendar: cal) == false)
        #expect(AutomationScheduleEvaluator.isDue(intervalTask, lastRunAt: nil, now: now.addingTimeInterval(30 * 60), calendar: cal) == true)

        let manualTask = AutomationTaskItem(title: "手动", prompt: "m", providerId: "p1", model: "m1", schedule: .manual, createdAt: now)
        #expect(AutomationScheduleEvaluator.isDue(manualTask, lastRunAt: nil, now: now.addingTimeInterval(999_999), calendar: cal) == false)
        #expect(AutomationScheduleEvaluator.nextScheduledDate(for: manualTask, lastRunAt: nil, after: now, calendar: cal) == nil)
    }

    @Test("GGUFIntegrityValidator and ResumableChunkedFileDownloader verify Content-Range, chunked resume, and GGUF magic")
    func ggufIntegrityAndResumableDownloadTests() async throws {
        // 1. Content-Range parsing & offset match
        let okRange = try #require(GGUFIntegrityValidator.validateContentRange(header: "bytes 100-199/200", expectedStart: 100))
        #expect(okRange.isResumableMatch == true)
        #expect(okRange.totalBytes == 200)

        let badStart = try #require(GGUFIntegrityValidator.validateContentRange(header: "bytes 0-199/200", expectedStart: 100))
        #expect(badStart.isResumableMatch == false)

        #expect(GGUFIntegrityValidator.validateContentRange(header: "items 0-10/20", expectedStart: 0) == nil)

        // 2. End-to-end chunked download & HTTP 206 resume using URLProtocol mock
        let fullPayload = Data("GGUF".utf8) + Data((0..<4096).map { UInt8($0 % 251) })

        final class MockChunkedURLProtocol: URLProtocol, @unchecked Sendable {
            nonisolated(unsafe) static var payload = Data()
            nonisolated(unsafe) static var forceMismatchedContentRange = false

            override class func canInit(with request: URLRequest) -> Bool { true }
            override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

            override func startLoading() {
                guard let url = request.url else { return }
                let data = Self.payload
                if let rangeHeader = request.value(forHTTPHeaderField: "Range"),
                   rangeHeader.hasPrefix("bytes="),
                   let start = Int(rangeHeader.dropFirst(6).split(separator: "-").first ?? "") {
                    let slice = data.subdata(in: start..<data.count)
                    let cr = Self.forceMismatchedContentRange
                        ? "bytes 0-\(data.count - 1)/\(data.count)"
                        : "bytes \(start)-\(data.count - 1)/\(data.count)"
                    let resp = HTTPURLResponse(
                        url: url,
                        statusCode: 206,
                        httpVersion: "HTTP/1.1",
                        headerFields: [
                            "Content-Range": cr,
                            "Content-Length": "\(slice.count)",
                        ]
                    )!
                    client?.urlProtocol(self, didReceive: resp, cacheStoragePolicy: .notAllowed)
                    // Emit in multiple chunks to verify chunked delegate writes
                    let mid = slice.count / 2
                    client?.urlProtocol(self, didLoad: slice.prefix(mid))
                    client?.urlProtocol(self, didLoad: slice.suffix(from: mid))
                    client?.urlProtocolDidFinishLoading(self)
                } else {
                    let resp = HTTPURLResponse(
                        url: url,
                        statusCode: 200,
                        httpVersion: "HTTP/1.1",
                        headerFields: ["Content-Length": "\(data.count)"]
                    )!
                    client?.urlProtocol(self, didReceive: resp, cacheStoragePolicy: .notAllowed)
                    client?.urlProtocol(self, didLoad: data)
                    client?.urlProtocolDidFinishLoading(self)
                }
            }

            override func stopLoading() {}
        }

        MockChunkedURLProtocol.payload = fullPayload
        MockChunkedURLProtocol.forceMismatchedContentRange = false

        let config = URLSessionConfiguration.ephemeral
        config.protocolClasses = [MockChunkedURLProtocol.self]

        let tmpDir = FileManager.default.temporaryDirectory
            .appendingPathComponent("dsh-gguf-dl-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: tmpDir, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: tmpDir) }

        let partURL = tmpDir.appendingPathComponent("model.gguf.part")
        // Seed first 512 bytes to exercise HTTP 206 resume
        try fullPayload.prefix(512).write(to: partURL)

        let resumed = try await ResumableChunkedFileDownloader.download(
            from: URL(string: "https://mock.local/model.gguf")!,
            to: partURL,
            expectedCatalogBytes: Int64(fullPayload.count),
            sessionConfiguration: config,
            onProgress: { _, _ in }
        )
        #expect(resumed.bytesReceived == Int64(fullPayload.count))
        #expect(resumed.serverExpectedTotalBytes == Int64(fullPayload.count))
        #expect(try Data(contentsOf: partURL) == fullPayload)
        #expect(
            GGUFIntegrityValidator.validateDownloadedFile(
                at: partURL,
                expectedTotalBytes: resumed.serverExpectedTotalBytes,
                minimumCatalogBytes: Int64(fullPayload.count),
                requireGGUFMagic: true
            ) == true
        )

        // Mismatched Content-Range on 206 MUST fail cleanly instead of corrupting the .part file!
        let badPartURL = tmpDir.appendingPathComponent("bad-range.gguf.part")
        try fullPayload.prefix(512).write(to: badPartURL)
        MockChunkedURLProtocol.forceMismatchedContentRange = true
        var threwRangeError = false
        do {
            _ = try await ResumableChunkedFileDownloader.download(
                from: URL(string: "https://mock.local/model.gguf")!,
                to: badPartURL,
                expectedCatalogBytes: Int64(fullPayload.count),
                sessionConfiguration: config,
                onProgress: { _, _ in }
            )
        } catch ResumableDownloadError.invalidContentRange {
            threwRangeError = true
        }
        #expect(threwRangeError == true)
    }

    @Test("SafeFileImporter blocks self-deletion, refuses directory replacement, and atomically protects existing files")
    func safeFileImporterTests() throws {
        let fm = FileManager.default
        let root = fm.temporaryDirectory.appendingPathComponent("dsh-safe-import-\(UUID().uuidString)", isDirectory: true)
        let srcDir = root.appendingPathComponent("src", isDirectory: true)
        let dstDir = root.appendingPathComponent("dst", isDirectory: true)
        try fm.createDirectory(at: srcDir, withIntermediateDirectories: true)
        try fm.createDirectory(at: dstDir, withIntermediateDirectories: true)
        defer { try? fm.removeItem(at: root) }

        // 1. Importing a file onto itself MUST be a safe no-op (original file preserved!)
        let demoURL = dstDir.appendingPathComponent("demo.txt")
        try Data("original-demo".utf8).write(to: demoURL)
        let selfResult = try SafeFileImporter.importFile(from: demoURL, into: dstDir)
        #expect(selfResult.wasSameFile == true)
        #expect(try String(contentsOf: demoURL, encoding: .utf8) == "original-demo")

        // 2. Importing a regular file with same name as an existing directory MUST fail and preserve directory contents!
        let existingArchiveDir = dstDir.appendingPathComponent("archive", isDirectory: true)
        try fm.createDirectory(at: existingArchiveDir, withIntermediateDirectories: true)
        let markerURL = existingArchiveDir.appendingPathComponent("marker.txt")
        try Data("keep-me".utf8).write(to: markerURL)

        let regularArchiveFile = srcDir.appendingPathComponent("archive")
        try Data("not-a-dir".utf8).write(to: regularArchiveFile)
        var threwDirError = false
        do {
            _ = try SafeFileImporter.importFile(from: regularArchiveFile, into: dstDir, policy: .atomicOverwrite)
        } catch SafeFileImportError.cannotReplaceDirectory {
            threwDirError = true
        }
        #expect(threwDirError == true)
        #expect(try String(contentsOf: markerURL, encoding: .utf8) == "keep-me")

        // 3. Same-name regular file defaults to unique sibling copy (`demo (2).txt`) leaving original untouched
        let secondDemo = srcDir.appendingPathComponent("demo.txt")
        try Data("second-demo".utf8).write(to: secondDemo)
        let uniqueRes = try SafeFileImporter.importFile(from: secondDemo, into: dstDir)
        #expect(uniqueRes.renamedFromCollision == true)
        #expect(uniqueRes.finalFileName == "demo (2).txt")
        #expect(try String(contentsOf: demoURL, encoding: .utf8) == "original-demo")
        #expect(try String(contentsOf: uniqueRes.destinationURL, encoding: .utf8) == "second-demo")

        // 4. Atomic overwrite failure in staged validation MUST keep original intact and leave zero .tmp files!
        var threwValidation = false
        do {
            _ = try SafeFileImporter.importFile(
                from: secondDemo,
                into: dstDir,
                policy: .atomicOverwrite,
                validateStaged: { _ in throw SafeFileImportError.validationFailed("forced failure") }
            )
        } catch SafeFileImportError.validationFailed {
            threwValidation = true
        }
        #expect(threwValidation == true)
        #expect(try String(contentsOf: demoURL, encoding: .utf8) == "original-demo")
        let leftovers = try fm.contentsOfDirectory(atPath: dstDir.path).filter { $0.hasSuffix(".tmp") }
        #expect(leftovers.isEmpty)
    }

    @Test("ResumableChunkedFileDownloader returns immediately with CancellationError when pre-cancelled")
    func downloaderPreCancellationDoesNotHang() async throws {
        let tmpDir = FileManager.default.temporaryDirectory
            .appendingPathComponent("dsh-dl-cancel-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: tmpDir, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: tmpDir) }
        let partURL = tmpDir.appendingPathComponent("cancelled.gguf.part")

        let t0 = CFAbsoluteTimeGetCurrent()
        let task = Task {
            try await ResumableChunkedFileDownloader.download(
                from: URL(string: "https://127.0.0.1:1/never.gguf")!,
                to: partURL,
                onProgress: { _, _ in }
            )
        }
        task.cancel()

        var gotCancellation = false
        do {
            _ = try await task.value
        } catch is CancellationError {
            gotCancellation = true
        }
        let elapsed = CFAbsoluteTimeGetCurrent() - t0
        #expect(gotCancellation == true)
        #expect(elapsed < 1.0, "Pre-cancelled download MUST complete promptly without hanging")
    }

    @Test("MarkdownBlockParser.StreamingCursor matches one-shot parsing across zero-blank-line prose, huge code fences, and display math")
    func incrementalMarkdownStreamingCursorTests() {
        let samples: [String] = [
            // 1. Mixed headings, lists, blockquotes, tables, code fence, and multi-line display math
            """
            # 标题一
            普通首段 $E=mc^2$
            - 列表一
            - 列表二
            1. 编号一
            > 引用第一行
            > 引用第二行
            | 列A | 列B |
            | --- | --- |
            | 1 | 2 |
            ```swift
            let x = 1

            print(x)
            ```
            $$
            \\int_0^1 x^2\\,dx
            = \\frac{1}{3}
            $$
            收尾一段
            """,
            // 2. 6,000+ character zero-blank-line prose + math
            (0..<150).map { "第\($0)行连续正文不含空行包含公式 $a_{\($0)} = b_{\($0)} + 1$ 与中文说明文本内容。" }.joined(separator: "\n"),
            // 3. 24,000+ character unclosed-then-closed giant code fence
            "```python\n" + (0..<400).map { "value_\($0) = compute_tensor_block(idx=\($0), scale=1.25)  # long code line padding 0123456789" }.joined(separator: "\n") + "\n```\n\n完成。",
        ]

        for doc in samples {
            var cursor = MarkdownBlockParser.StreamingCursor()
            var built = ""
            let step = max(24, doc.count / 40)
            var idx = doc.startIndex
            while idx < doc.endIndex {
                let next = doc.index(idx, offsetBy: step, limitedBy: doc.endIndex) ?? doc.endIndex
                built.append(contentsOf: doc[idx..<next])
                _ = cursor.update(with: built, isStreaming: true)
                idx = next
            }
            let streamedFinal = cursor.update(with: doc, isStreaming: false)
            let oneShotFinal = MarkdownBlockParser.parse(doc, isStreaming: false)
            #expect(streamedFinal == oneShotFinal)
        }
    }

    @Test("MathMarkdownParser handles spaced $ math, bare LaTeX commands/environments, currency guards, and pipe tables with math |x|")
    func spacedBareMathAndEnhancedTableTests() {
        // 1. Spaced single-dollar math renders cleanly while currency stays literal
        let spaced = MathMarkdownParser.parseInlineSegments("解 $ x^2 + y^2 = r^2 $ 和 $ \\frac{1}{2} $")
        #expect(spaced.contains(.inlineMath("x^2 + y^2 = r^2")))
        #expect(spaced.contains(.inlineMath("\\frac{1}{2}")))
        #expect(MathMarkdownParser.containsMath("价格 $50 to $100 之间") == false)
        #expect(MathMarkdownParser.containsMath("预算 $ 100 per item $") == false)

        // 2. Bare LaTeX environments & commands in composer / user bubble mode
        let bareFrac = MathMarkdownParser.parseInlineSegments("请帮我化简 \\frac{-b \\pm \\sqrt{b^2 - 4ac}}{2a} 的结果", detectBareLaTeX: true)
        #expect(bareFrac.contains { if case let .inlineMath(m) = $0 { return m.contains("\\frac") }; return false })
        #expect(MathMarkdownParser.containsMath("求 x^{2} + y^{2} = r^{2} 的导数", detectBareLaTeX: true) == true)
        #expect(MathMarkdownParser.containsMath("代码块 `\\frac{1}{2}` 不应渲染", detectBareLaTeX: true) == false)

        let bareCases = MathMarkdownParser.parseInlineSegments(
            "分段函数：\\begin{cases} x^2 & x \\ge 0 \\\\ -x & x < 0 \\end{cases}",
            detectBareLaTeX: true
        )
        #expect(bareCases.contains { if case let .displayMath(m) = $0 { return m.hasPrefix("\\begin{cases}") }; return false })

        // 3. Pipe tables without outer pipes, short separators, and `$|x| \le 1$` inside cells
        let tableMD = """
        表达式 | 含义 | 取值
        -- | :---: | --:
        $|x| \\le 1$ | 绝对值不等式 | 100%
        `a | b` | 按位或 | 42
        """
        let oneShot = MarkdownBlockParser.parse(tableMD, isStreaming: false)
        var cursor = MarkdownBlockParser.StreamingCursor()
        let streamed = cursor.update(with: tableMD, isStreaming: false)
        #expect(oneShot == streamed)
        #expect(oneShot == [
            .table([
                ["表达式", "含义", "取值"],
                ["$|x| \\le 1$", "绝对值不等式", "100%"],
                ["`a | b`", "按位或", "42"],
            ], alignments: [.unspecified, .center, .trailing])
        ])
    }

    @Test("MarkdownTableFormatting & MarkdownTableColumnSizing handle alignments, <br>, CSV/Markdown export, and column width bounds")
    func markdownTableLayoutAndFormattingTests() {
        // 1. Explicit Markdown alignment parsing + streaming cursor parity
        let alignedMD = """
        | 序号 | 模块 | 进度 | 备注 |
        | :--- | :---: | ---: | --- |
        | 1 | 核心引擎 | 92% | 第一行<br>第二行 |
        | 2 | 表格组件 | 100% | 保留 `<br>` 代码 |
        """
        let oneShot = MarkdownBlockParser.parse(alignedMD, isStreaming: false)
        var cursor = MarkdownBlockParser.StreamingCursor()
        var streamed: [MarkdownBlock] = []
        for idx in alignedMD.indices {
            let prefix = String(alignedMD[...idx])
            streamed = cursor.update(with: prefix, isStreaming: true)
        }
        streamed = cursor.update(with: alignedMD, isStreaming: false)
        #expect(oneShot == streamed)
        guard case let .table(rows, alignments) = oneShot.first else {
            Issue.record("Expected parsed table block")
            return
        }
        #expect(alignments == [.leading, .center, .trailing, .unspecified])

        // 2. Resolved alignments respect explicit markers and fall back to smart numeric right-alignment
        let numericFallbackRows = [
            ["项目", "数值", "说明"],
            ["A", "18.5%", "常规"],
            ["B", "42ms", "达标"],
        ]
        let resolvedFallback = MarkdownTableFormatting.resolvedColumnAlignments(
            rows: numericFallbackRows,
            explicit: [.unspecified, .unspecified, .unspecified]
        )
        #expect(resolvedFallback == [.leading, .trailing, .leading])
        let resolvedOverride = MarkdownTableFormatting.resolvedColumnAlignments(
            rows: numericFallbackRows,
            explicit: [.center, .leading, .trailing]
        )
        #expect(resolvedOverride == [.center, .leading, .trailing])

        // 3. `<br>` display conversion respects inline code backticks, while Markdown export stays single-line valid
        #expect(MarkdownTableFormatting.displayCellText("第一行<br>第二行<BR />第三行") == "第一行\n第二行\n第三行")
        #expect(MarkdownTableFormatting.displayCellText("保留 `<br>` 标签") == "保留 `<br>` 标签")
        #expect(MarkdownTableFormatting.displayCellText("   ") == "—")

        let exportedMD = MarkdownTableFormatting.markdownString(rows: rows, alignments: alignments)
        #expect(exportedMD.contains("| :--- | :---: | ---: | --- |"))
        #expect(exportedMD.contains("第一行<br>第二行"))
        #expect(exportedMD.components(separatedBy: "\n").count == 4)

        let exportedCSV = MarkdownTableFormatting.csvString(rows: [
            ["列A", "列B"],
            ["含,逗号", "第一行<br>第二行 \"引用\""],
        ])
        #expect(exportedCSV == "列A,列B\n\"含,逗号\",\"第一行\n第二行 \"\"引用\"\"\"")

        // 4. Deterministic column sizing: narrow table stretches cleanly, wide long-text table caps columns & frozen col 0
        let measure: (String, Bool) -> CGFloat = { text, _ in
            CGFloat(text.reduce(0) { acc, c in acc + (c.isASCII ? 8 : 15) })
        }
        let narrowMetrics = MarkdownTableColumnSizing.computeColumnWidths(
            rows: [
                ["指标", "当前", "目标"],
                ["转化率", "14.8%", "15.0%"],
            ],
            containerWidth: 360,
            isExpanded: false,
            freezeFirstColumn: false,
            measureLineWidth: measure
        )
        #expect(narrowMetrics.isHorizontallyScrollable == false)
        #expect(abs(narrowMetrics.totalWidth - 360) < 1.0)

        let longProse = "样本中低线城市用户占比偏低，结论代表性有限，需要补充一二线样本并做分层抽样与复盘。"
        let wideRows = [
            ["非常长的一列模块标题用来测试冻结首列限宽", "状态", "截止日期", "风险与问题", "下一步计划"],
            ["核心业务模块超长名称描述项", "P0", "2026-05-01", longProse, longProse],
        ]
        let inlineWide = MarkdownTableColumnSizing.computeColumnWidths(
            rows: wideRows,
            containerWidth: 360,
            isExpanded: false,
            freezeFirstColumn: false,
            measureLineWidth: measure
        )
        #expect(inlineWide.isHorizontallyScrollable == true)
        #expect(inlineWide.widths[3] <= 210)
        #expect(inlineWide.widths[4] <= 210)
        #expect(inlineWide.widths[2] >= 100) // date column fits without awkward wrapping

        // Frame-0 (containerWidth == 0) MUST still mark wide tables as horizontally scrollable so parent VStack never inflates
        let frameZeroWide = MarkdownTableColumnSizing.computeColumnWidths(
            rows: wideRows,
            containerWidth: 0,
            isExpanded: false,
            freezeFirstColumn: false,
            measureLineWidth: measure
        )
        #expect(frameZeroWide.isHorizontallyScrollable == true)

        let frozenWide = MarkdownTableColumnSizing.computeColumnWidths(
            rows: wideRows,
            containerWidth: 360,
            isExpanded: false,
            freezeFirstColumn: true,
            measureLineWidth: measure
        )
        #expect(frozenWide.widths[0] <= 124)

        let expandedWide = MarkdownTableColumnSizing.computeColumnWidths(
            rows: wideRows,
            containerWidth: 390,
            isExpanded: true,
            freezeFirstColumn: false,
            measureLineWidth: measure
        )
        #expect(expandedWide.widths[3] <= 310)
        #expect(expandedWide.widths[3] > inlineWide.widths[3])

        // 5. Inline max height clamp & user-message Markdown table detector
        #expect(MarkdownTableColumnSizing.inlineMaxTableHeight(viewportHeight: 932) == 400)
        #expect(MarkdownTableColumnSizing.inlineMaxTableHeight(viewportHeight: 667) == 320)
        #expect(MarkdownTableFormatting.containsMarkdownTable(alignedMD) == true)
        #expect(MarkdownTableFormatting.containsMarkdownTable("普通句子 | 带一个竖线") == false)
        #expect(MarkdownTableFormatting.containsMarkdownTable("```md\n| a | b |\n| - | - |\n| 1 | 2 |\n```") == false)
    }

    @Test("DshDeepLinkRouter parses dsharnessgo:// In-App Event & navigation routes and ignores other schemes")
    func deepLinkRouterTests() {
        #expect(DshDeepLinkRouter.parse(URL(string: "dsharnessgo://chat")!) == .chat(prompt: nil))
        #expect(DshDeepLinkRouter.parse(URL(string: "dsharnessgo://event/v132")!) == .chat(prompt: nil))
        #expect(DshDeepLinkRouter.parse(URL(string: "dsharnessgo://event/liquid-glass")!) == .theme)
        #expect(DshDeepLinkRouter.parse(URL(string: "dsharnessgo://themes")!) == .theme)
        #expect(DshDeepLinkRouter.parse(URL(string: "dsharnessgo://new")!) == .newChat)
        #expect(DshDeepLinkRouter.parse(URL(string: "dsharnessgo://plugins")!) == .plugins)
        #expect(DshDeepLinkRouter.parse(URL(string: "dsharnessgo://files")!) == .files)
        #expect(DshDeepLinkRouter.parse(URL(string: "dsharnessgo://automation")!) == .automation)
        #expect(DshDeepLinkRouter.parse(URL(string: "dsharnessgo://settings")!) == .settings)
        #expect(DshDeepLinkRouter.parse(URL(string: "dsharnessgo://desktop")!) == .desktopConnect)
        #expect(DshDeepLinkRouter.parse(URL(string: "DSHARNESSGO://chat?prompt=Hello%20Table")!) == .chat(prompt: "Hello Table"))
        #expect(DshDeepLinkRouter.parse(URL(string: "dsharnessgo://unknown-path")!) == .chat(prompt: nil))
        #expect(DshDeepLinkRouter.parse(URL(string: "https://dsharnessgo.top/event/v132")!) == nil)
    }

    @Test("Round-3 P0-2: ConversationDiskStore body write failure never publishes ghost index entry")
    func conversationDiskStoreBodyWriteFailureDoesNotPublishGhostIndex() throws {
        let fm = FileManager.default
        let dir = fm.temporaryDirectory.appendingPathComponent("dsh-conv-fail-\(UUID().uuidString)", isDirectory: true)
        try fm.createDirectory(at: dir, withIntermediateDirectories: true)
        defer { try? fm.removeItem(at: dir) }

        let store = ConversationDiskStore(directoryURL: dir)
        let conv = ChatConversation(
            id: "blocked-conv-1",
            title: "Will Fail Write",
            messages: [ChatMessage(role: .user, content: "hello")],
            updatedAt: Date()
        )
        // Block the target conv-*.json file path with a directory so atomic write fails deterministically
        let targetURL = store.fileURL(for: conv.id)
        try fm.createDirectory(at: targetURL, withIntermediateDirectories: true)

        var threwSync = false
        do {
            try store.saveConversationSync(conv, orderedIds: [conv.id])
        } catch {
            threwSync = true
        }
        #expect(threwSync == true)

        let batch = store.saveConversationsSync([conv], orderedIds: [conv.id])
        #expect(batch.savedIds.isEmpty)
        #expect(batch.failedIds == [conv.id])

        store.saveConversationAsync(conv, orderedIds: [conv.id])
        store.flush()

        let startup = store.loadForStartup()
        #expect(startup.conversations.isEmpty)
        #expect(startup.unhydratedIds.isEmpty)
        #expect(store.loadAll().conversations.isEmpty)
    }

    @Test("Round-3 P1-1: Tombstones stop deleted legacy chats from resurrecting and evolved on-disk chats pass read-back")
    func conversationDiskStoreDeletedLegacyTombstoneAndEvolvedMigration() throws {
        let fm = FileManager.default
        let dir = fm.temporaryDirectory.appendingPathComponent("dsh-conv-tomb-\(UUID().uuidString)", isDirectory: true)
        try fm.createDirectory(at: dir, withIntermediateDirectories: true)
        defer { try? fm.removeItem(at: dir) }

        // Part A: Partially corrupted legacy array -> retained snapshot + explicit delete MUST NEVER resurrect
        let t1 = Date(timeIntervalSince1970: 1_700_000_100)
        let validA = ChatConversation(
            id: "legacy-a",
            title: "历史对话 A",
            messages: [ChatMessage(role: .user, content: "old A")],
            updatedAt: t1
        )
        let validAData = try JSONEncoder().encode(validA)
        let validAJSON = String(data: validAData, encoding: .utf8)!
        let partialCorruptLegacy = Data("[\(validAJSON), {\"broken\": true}]".utf8)

        let storeA = ConversationDiskStore(directoryURL: dir)
        let firstLoad = storeA.loadAll(legacyUserDefaultsData: partialCorruptLegacy)
        #expect(firstLoad.migratedFromLegacy == false, "Corrupted element must keep legacy backup unpurged")
        #expect(firstLoad.conversations.map(\.id) == ["legacy-a"])

        storeA.deleteConversationAsync(id: "legacy-a", orderedIds: [])
        storeA.flush()

        for _ in 0..<3 {
            let reloaded = storeA.loadAll(legacyUserDefaultsData: partialCorruptLegacy)
            #expect(reloaded.conversations.isEmpty, "Explicitly deleted conversation MUST NEVER resurrect from retained legacy backup")
        }

        // Part B: Evolved on-disk conversation (1 -> 2 messages) merges cleanly with legacy backup and passes read-back
        let dirB = fm.temporaryDirectory.appendingPathComponent("dsh-conv-evolve-\(UUID().uuidString)", isDirectory: true)
        try fm.createDirectory(at: dirB, withIntermediateDirectories: true)
        defer { try? fm.removeItem(at: dirB) }

        let storeB = ConversationDiskStore(directoryURL: dirB)
        let evolvedA = ChatConversation(
            id: "legacy-a",
            title: "历史对话 A (已继续聊)",
            messages: [
                ChatMessage(role: .user, content: "old A"),
                ChatMessage(role: .assistant, content: "new reply A2"),
            ],
            updatedAt: Date(timeIntervalSince1970: 1_700_000_500)
        )
        try storeB.saveConversationSync(evolvedA, orderedIds: [evolvedA.id])

        let validB = ChatConversation(
            id: "legacy-b",
            title: "历史对话 B",
            messages: [ChatMessage(role: .user, content: "old B")],
            updatedAt: t1
        )
        let cleanLegacyData = try JSONEncoder().encode([validA, validB])
        let merged = storeB.loadAll(legacyUserDefaultsData: cleanLegacyData)
        #expect(merged.migratedFromLegacy == true, "Clean legacy migration with newer on-disk record MUST pass read-back")
        let loadedA = try #require(merged.conversations.first(where: { $0.id == "legacy-a" }))
        #expect(loadedA.messages.count == 2)
        #expect(loadedA.messages.last?.content == "new reply A2")
        #expect(merged.conversations.contains(where: { $0.id == "legacy-b" }))
    }

    @Test("Round-3 P1-4: StreamingCursor exact prefix guard eliminates cross-conversation bleed and handles zero-newline streams")
    func streamingCursorIsolatesSimilarMiddleDiffAndZeroNewlineAppend() {
        let head = String(repeating: "这是完全相同的开头前缀用于验证精确前缀比较不会被误判。", count: 3)
        let tail = String(repeating: "这是完全相同的结尾后缀用于验证旧启发式缓存键问题。", count: 3)
        let docA = head + "\n\n核心差异段落：ALPHA_001_FIRST_SESSION\n\n" + tail
        let docB = head + "\n\n核心差异段落：BRAVO_999_OTHER_SESSION\n\n" + tail
        #expect(docA.utf8.count == docB.utf8.count)

        var cursor = MarkdownBlockParser.StreamingCursor()
        let outA = cursor.update(with: docA, isStreaming: true)
        #expect(outA.description.contains("ALPHA_001_FIRST_SESSION"))

        // Switching to docB with identical head, tail, and length MUST NOT leak docA's committed prefix!
        let outB = cursor.update(with: docB, isStreaming: true)
        let finalB = cursor.update(with: docB, isStreaming: false)
        let expectedB = MarkdownBlockParser.parse(docB, isStreaming: false)
        #expect(outB == MarkdownBlockParser.parse(docB, isStreaming: true))
        #expect(finalB == expectedB)
        #expect(!finalB.description.contains("ALPHA_001_FIRST_SESSION"))
        #expect(finalB.description.contains("BRAVO_999_OTHER_SESSION"))

        // Zero-newline 8,000-char single-paragraph stream matches one-shot parsing
        let longSingleLine = String(repeating: "单段无换行长正文测试公式 $x^2+y^2=z^2$。", count: 240)
        var lineCursor = MarkdownBlockParser.StreamingCursor()
        var acc = ""
        var idx = longSingleLine.startIndex
        while idx < longSingleLine.endIndex {
            let next = longSingleLine.index(idx, offsetBy: 200, limitedBy: longSingleLine.endIndex) ?? longSingleLine.endIndex
            acc.append(contentsOf: longSingleLine[idx..<next])
            _ = lineCursor.update(with: acc, isStreaming: true)
            idx = next
        }
        #expect(lineCursor.update(with: longSingleLine, isStreaming: false) == MarkdownBlockParser.parse(longSingleLine, isStreaming: false))
    }

    @Test("Round-3 P2-1: Windows drive paths and UNC paths are never misdetected as bare LaTeX math")
    func windowsAndUNCPathsAreNeverMisdetectedAsBareLaTeX() {
        let nonMathPaths = [
            #"请检查日志 C:\log\test.txt 是否存在"#,
            #"导出报告到 C:\temp\alpha\report.docx 并核对"#,
            #"读取 D:\sin\cos\data.csv 数据表"#,
            #"共享目录 \\server\share\alpha\file.txt 可访问"#,
            #"相对路径 .\log\debug.txt 和 ..\beta\notes.md"#,
        ]
        for sample in nonMathPaths {
            #expect(MathMarkdownParser.containsMath(sample, detectBareLaTeX: true) == false, "Path falsely matched as math: \(sample)")
            let segs = MathMarkdownParser.parseInlineSegments(sample, detectBareLaTeX: true)
            #expect(segs == [.text(sample)])
        }

        // Genuine bare LaTeX expressions still parse as math
        let realMathSamples = [
            #"化简 \frac{-b \pm \sqrt{b^2 - 4ac}}{2a}"#,
            #"设 \alpha + \beta = \gamma 成立"#,
            #"计算 \log_2(n) + \sin(x) 的极值"#,
            #"解方程 x^{2} + y^{2} = r^{2}"#,
        ]
        for sample in realMathSamples {
            #expect(MathMarkdownParser.containsMath(sample, detectBareLaTeX: true) == true, "Genuine bare LaTeX failed to match: \(sample)")
        }
    }

    @Test("Multi-line bare LaTeX parses as one horizontal display equation and extracts cleanly for photo-style confirmation")
    func multiLineBareLaTeXHorizontalDisplayAndConfirmationExtraction() throws {
        let complexPastedFormula = #"""
        \mathcal{Z}(\alpha,\beta;\gamma,\sigma)
        \;=\;
        \frac{1}{\sqrt{2\pi}\,\Gamma\!\left(\tfrac{3}{2}+\gamma\right)}
        \int_{0}^{\infty}\!\!
        \frac{e^{-\alpha t}\,J_{0}\!\left(\beta\sqrt{t}\,\right)\,
        {}_{2}F_{1}\!\left(\gamma,\,1-\gamma;\tfrac{1}{2};\frac{t}{1+t^2}\right)}
        {\bigl(1+t^2\bigr)^{\sigma}}\;dt
        \;\cdot\;
        \sum_{n=1}^{\infty}
        \frac{(-1)^{n-1}\zeta(n+\sigma)}{n^{\alpha}\binom{2n}{n}}
        """#

        // 1. Must parse as ONE unified `.displayMath` segment (zero vertical line splits, zero stray `\;=\;` or `!` text!)
        let segments = MathMarkdownParser.parseInlineSegments(
            complexPastedFormula,
            allowUnclosedTrailing: true,
            detectBareLaTeX: true
        )
        #expect(segments.count == 1)
        guard case let .displayMath(normalized) = segments[0] else {
            Issue.record("Expected single .displayMath segment, got: \(segments)")
            return
        }
        #expect(!normalized.contains("\n"), "Normalized horizontal display equation must collapse source line breaks")
        #expect(normalized.contains(#"\;=\;"#))
        #expect(normalized.contains(#"\int_{0}^{\infty}\!\!"#))
        #expect(normalized.contains(#"{\bigl(1+t^2\bigr)^{\sigma}}\;dt"#))
        #expect(normalized.contains(#"\binom{2n}{n}"#))

        // 2. AST parser handles negative space `\!`, `\bigl`/`\bigr`, multi-line `\frac`, and `\binom` with zero stray `!`
        let ast = LaTeXMathParser.parse(normalized)
        func containsLiteralBang(_ node: MathNode) -> Bool {
            switch node {
            case let .symbol(s, _): return s == "!"
            case let .group(items): return items.contains(where: containsLiteralBang)
            case let .fraction(n, d, _, _): return containsLiteralBang(n) || containsLiteralBang(d)
            case let .sqrt(i, r): return (i.map(containsLiteralBang) ?? false) || containsLiteralBang(r)
            case let .script(b, sub, sup, _): return containsLiteralBang(b) || (sub.map(containsLiteralBang) ?? false) || (sup.map(containsLiteralBang) ?? false)
            case let .delimited(_, body, _): return containsLiteralBang(body)
            case let .accent(_, body): return containsLiteralBang(body)
            case let .boxed(body): return containsLiteralBang(body)
            case let .colored(_, body): return containsLiteralBang(body)
            case let .matrix(_, rows): return rows.contains { $0.contains(where: containsLiteralBang) }
            default: return false
            }
        }
        #expect(containsLiteralBang(ast) == false, "Escaped negative spaces \\! must parse as .space(-0.16), never literal '!'")

        // 3. Formula attachment extraction clears composer text completely for pasted formulas
        let extracted = try #require(MathMarkdownParser.extractFormulaAttachment(from: complexPastedFormula))
        #expect(extracted.remainingText.isEmpty)
        #expect(extracted.latex == normalized)

        // 4. Formula embedded in prose extracts formula and preserves surrounding question text
        let mixed = try #require(MathMarkdownParser.extractFormulaAttachment(from: #"帮我化简 \frac{1}{x^2+1} 这个公式"#))
        #expect(mixed.latex == #"\frac{1}{x^2+1}"#)
        #expect(mixed.remainingText == "帮我化简 这个公式")

        // 5. ChatMessage backward-compatible Codable decoding with & without attachedFormulas
        let msg = ChatMessage(
            role: .user,
            content: "请问收敛条件是什么？",
            attachedFormulas: [AttachedFormula(latex: extracted.latex)]
        )
        let encoded = try JSONEncoder().encode(msg)
        let decoded = try JSONDecoder().decode(ChatMessage.self, from: encoded)
        #expect(decoded.attachedFormulas.count == 1)
        #expect(decoded.attachedFormulas[0].latex == extracted.latex)

        let legacyJSON = #"{"id":"m1","role":"user","content":"hi","createdAt":0}"#
        let legacyDecoded = try JSONDecoder().decode(ChatMessage.self, from: Data(legacyJSON.utf8))
        #expect(legacyDecoded.attachedFormulas.isEmpty)
    }
}

extension DSHarnessCoreTests {
    @Test("六张翻译表覆盖全部静态调用，键唯一且格式参数一致")
    func localizationCoverage() throws {
        let root = URL(fileURLWithPath: #filePath).deletingLastPathComponent()
            .deletingLastPathComponent().deletingLastPathComponent()
        let files = try #require(FileManager.default.enumerator(at: root.appendingPathComponent("App"),
                                                                 includingPropertiesForKeys: nil))
        let calls = try NSRegularExpression(pattern: #"(?:store|L10n)\.t\(\s*("(?:[^"\\]|\\["\\nrt])*")"#)
        let storeCalls = try NSRegularExpression(pattern: #"(?<![.\w])t\(\s*("(?:[^"\\]|\\["\\nrt])*")"#)
        var required = Set<String>()
        for case let file as URL in files where file.pathExtension == "swift" {
            let text = try String(contentsOf: file, encoding: .utf8) as NSString
            let isAppStore = file.deletingLastPathComponent().lastPathComponent == "State" &&
                (file.lastPathComponent == "AppStore.swift" || file.lastPathComponent.hasPrefix("AppStore+"))
            let range = NSRange(location: 0, length: text.length)
            let bareCalls = isAppStore ? storeCalls.matches(in: text as String, range: range) : []
            for match in calls.matches(in: text as String, range: range) + bareCalls {
                let literal = text.substring(with: match.range(at: 1))
                required.insert(try JSONDecoder().decode(String.self, from: Data(literal.utf8)))
            }
        }
        #expect(!required.isEmpty)
        let source = try String(contentsOf: root.appendingPathComponent("Sources/DSHarnessCore/Design/LocalizationTables.swift"), encoding: .utf8)
        let sections = source.components(separatedBy: "static let ").dropFirst()
        #expect(sections.count == 6)
        let formats = try NSRegularExpression(pattern: #"%(?:%|(?:\d+\$)?[-+ #0]*(?:\d+|\*)?(?:\.(?:\d+|\*))?(?:hh|ll|[hlqztjL])?[@diuoxXfFeEgGaAcCsSp])"#)
        func parameters(_ text: String) -> [String] {
            formats.matches(in: text, range: NSRange(text.startIndex..., in: text))
                .map { (text as NSString).substring(with: $0.range) }
        }
        var referenceKeys: Set<String>?
        for section in sections {
            let name = String(section.prefix { $0 != ":" })
            var keys = Set<String>()
            for line in section.split(separator: "\n") where line.trimmingCharacters(in: .whitespaces).hasPrefix("\"") {
                let fields = line.trimmingCharacters(in: .whitespaces).components(separatedBy: "\": \"")
                let key = try JSONDecoder().decode(String.self, from: Data((fields[0] + "\"").utf8))
                #expect(keys.insert(key).inserted, "\(name) 重复键 \(key)")
                if let value = fields.last {
                    #expect(parameters(key) == parameters(value), "\(name) 格式不匹配 \(key)")
                }
            }
            #expect(keys.contains("请先在上方开启对应的手机能力"))
            #expect(Set(VoiceTurnPace.allCases.map(\.labelZh)).isSubset(of: keys))
            if let referenceKeys { #expect(keys == referenceKeys, "\(name) 键集合不一致") }
            else { referenceKeys = keys }
            #expect(required.subtracting(keys).isEmpty, "\(name) 缺失 \(required.subtracting(keys).sorted())")
        }
    }
}

extension DSHarnessCoreTests {
    @Test("演讲者备注、工作表命名和文本数字")
    func officePackageRelationships() throws {
        let ppt = OfficeDocumentGenerator.generatePptx(title: "测试", subtitle: "", slides: [
            .init(title: "第一页", notes: "演讲备注")
        ])
        let parts = MiniZipReader.readEntries(from: ppt)
        #expect(parts["ppt/notesMasters/notesMaster1.xml"] != nil)
        for path in ["ppt/_rels/presentation.xml.rels", "ppt/notesSlides/_rels/notesSlide1.xml.rels"] {
            let rel = try #require(parts[path])
            #expect(String(decoding: rel, as: UTF8.self).contains("notesMasters/notesMaster1.xml"))
        }
        let long = String(repeating: "长", count: 32)
        let book = OfficeDocumentGenerator.generateXlsx(sheets: [long, long, "A", "a"].map {
            .init(name: $0, headers: ["x", "y"], rows: [["-0x10", "+123"]])
        })
        let entries = MiniZipReader.readEntries(from: book)
        let xml = String(decoding: try #require(entries["xl/workbook.xml"]), as: UTF8.self)
        let names = xml.components(separatedBy: "<sheet name=\"").dropFirst().map { $0.prefix { $0 != "\"" }.lowercased() }
        #expect(Set(names).count == 4)
        #expect(names.allSatisfy { !$0.isEmpty && $0.count <= 31 })
        let sheet = String(decoding: try #require(entries["xl/worksheets/sheet1.xml"]), as: UTF8.self)
        for token in ["-0x10", "+123"] {
            #expect(sheet.contains(token))
            #expect(!sheet.contains("<v>\(token)</v>"))
        }
    }

    @Test("压缩包条目和累计解压上限")
    func zipLimits() throws {
        let many = MiniZipWriter.buildArchive(entries: (0...2048).map { MiniZipEntry(path: "\($0)", utf8: "a") })
        #expect(MiniZipReader.readEntries(from: many).isEmpty)
        // 复用同一段有效数据，三条目录记录的累计体积超过 64 MiB。
        let size = 22 * 1024 * 1024
        var archive = MiniZipWriter.buildArchive(entries: [MiniZipEntry(path: "a", data: Data(count: size))])
        let end = archive.count - 22
        let directory = end - 47
        var footer = Data(archive.suffix(22))
        footer[8] = 3
        footer[10] = 3
        footer[12] = 141
        var record = Data(archive[directory..<end])
        archive.removeLast(22)
        for name: UInt8 in [98, 99] {
            record[46] = name
            archive.append(record)
        }
        archive.append(footer)
        #expect(MiniZipReader.readEntries(from: archive).isEmpty)
    }

    @Test("深层公式及多段公式边界")
    func nestedMathLimits() throws {
        for (start, end) in [("{", "}"), (#"\frac{"#, "}{1}")] {
            let expression = String(repeating: start, count: 500) + "x" + String(repeating: end, count: 500)
            _ = LaTeXMathParser.parse(expression)
        }
        let formula = try #require(MathMarkdownParser.extractFormulaAttachment(from: #"\(a\) plus \(b\)"#))
        #expect(formula.latex == "a b")
        #expect(formula.remainingText == "plus")
        let sentence = try #require(MathMarkdownParser.extractFormulaAttachment(from: #"is the \frac{a}{b}"#))
        #expect(sentence.remainingText == "is the")
    }

    @Test("网络地址限制、终端引号、悬空软链和软链源导入")
    func localToolBoundaries() async throws {
        for host in ["127.0.0.1", "localhost", "169.254.169.254"] {
            #expect(!BoundedHTTP.allowed(URL(string: "http://\(host)/")!))
        }
        #expect(BoundedHTTP.allowed(URL(string: "https://example.com/")!))
        let fm = FileManager.default
        let root = fm.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        let work = root.appendingPathComponent("work")
        try fm.createDirectory(at: work, withIntermediateDirectories: true)
        defer { try? fm.removeItem(at: root) }
        let engine = LocalSandboxToolEngine(workspaceRoot: work)
        let link = work.appendingPathComponent("link")
        let outside = root.appendingPathComponent("outside")
        try fm.createSymbolicLink(at: link, withDestinationURL: outside)
        let escaped = await engine.runTerminalCommand("touch link")
        #expect(escaped.isError)
        #expect(!fm.fileExists(atPath: outside.path))
        let touched = await engine.runTerminalCommand(#"touch 'a "b".txt'"#)
        #expect(!touched.isError)
        #expect(fm.fileExists(atPath: work.appendingPathComponent(#"a "b".txt"#).path))
        try Data("source".utf8).write(to: outside)
        let copy = try SafeFileImporter.importFile(from: link, into: root, preferredFileName: "copy")
        #expect(try Data(contentsOf: copy.destinationURL) == Data("source".utf8))
    }

    @Test("孤儿扫描忽略已删除的会话")
    func tombstoneSurvivesOrphanScan() throws {
        let dir = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: dir) }
        let disk = ConversationDiskStore(directoryURL: dir)
        let chat = ChatConversation(id: "gone", title: "已删除", messages: [.init(role: .user, content: "旧消息")])
        try disk.saveConversationSync(chat, orderedIds: [chat.id])
        let file = disk.fileURL(for: chat.id)
        let stale = try Data(contentsOf: file)
        // 旧快照尚在时删除会话，确保删除操作实际写入墓碑。
        _ = disk.loadAll(legacyUserDefaultsData: try JSONEncoder().encode([chat]))
        disk.deleteConversationAsync(id: chat.id, orderedIds: [])
        disk.flush()
        try stale.write(to: file)
        let reopened = ConversationDiskStore(directoryURL: dir)
        #expect(!reopened.loadAll().conversations.contains { $0.id == chat.id })
        #expect(!reopened.loadForStartup().conversations.contains { $0.id == chat.id })
    }
}

private final class TestTrustSpace: URLProtectionSpace, @unchecked Sendable {
    var trust: SecTrust?
    override var serverTrust: SecTrust? { trust }
}

private final class TestChallengeSender: NSObject, URLAuthenticationChallengeSender {
    func use(_ credential: URLCredential, for challenge: URLAuthenticationChallenge) {}
    func continueWithoutCredential(for challenge: URLAuthenticationChallenge) {}
    func cancel(_ challenge: URLAuthenticationChallenge) {}
}

extension DSHarnessCoreTests {
    @Test("附带无关 CA 的自签证书与错误指纹均被拒绝")
    func pinnedTrustRejectsUnrelatedAuthority() throws {
        let ca = "MIIBZzCCAQ6gAwIBAgIUVNjkWLoQ9f10iaUzrKzDNEB1y2AwCgYIKoZIzj0EAwIwGjEYMBYGA1UEAwwPdGVzdC1DQS5pbnZhbGlkMB4XDTI2MTIzMDA2MzQ0MVoXDTM2MTIyNzA2MzQ0MVowGjEYMBYGA1UEAwwPdGVzdC1DQS5pbnZhbGlkMFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEUfsH1IopEHiBRY+SYb6UvxHJm47oDwMlBV/IWYBzlBIUm5NFpaRWWPUoiixB3C9szUVqckVX9w7lt+r0MIbqJKMyMDAwHQYDVR0OBBYEFFBZuLJpTzV3V/3SJSbdB5Hyawe7MA8GA1UdEwEB/wQFMAMBAf8wCgYIKoZIzj0EAwIDRwAwRAIgaNBLmsAbM1TLZBTwLnDC+BMiPYa3M/z2rdXB/dBKZIUCIDoEbLHD+6KcagHIg4EZsbSG6Gik4y7pvtUYTIhY4Dzf"
        let leaf = "MIIBazCCARKgAwIBAgIUP34RJAK3h16hUVe7TU4MF7GWYRowCgYIKoZIzj0EAwIwHDEaMBgGA1UEAwwRdGVzdC1MRUFGLmludmFsaWQwHhcNMjYxMjMwMDYzNDQxWhcNMzYxMjI3MDYzNDQxWjAcMRowGAYDVQQDDBF0ZXN0LUxFQUYuaW52YWxpZDBZMBMGByqGSM49AgEGCCqGSM49AwEHA0IABCHZL7BiAnCdgcc+ica1Bl/mm8NkJu72qbQV8obKYV+NgdZuwmOU1ZN8kh0wGjU/hmrh4dSc4cC5NlcITgfoOdWjMjAwMB0GA1UdDgQWBBQGhLAQzZksjFzbSIigQhvZDrY7jjAPBgNVHRMBAf8EBTADAQH/MAoGCCqGSM49BAMCA0cAMEQCIARrO+WbHSiLf5H1xHGP9+2wcK+D36BP5qsSEmREaPZGAiB2+65mUOtnXg/ZjrKxGj2VigQS2N1WcQqBTGydh8kaNw=="
        let certificates = try [leaf, ca].map { value in
            try #require(SecCertificateCreateWithData(nil, Data(base64Encoded: value)! as CFData))
        }
        var result: SecTrust?
        let status = SecTrustCreateWithCertificates(certificates as CFArray, SecPolicyCreateBasicX509(), &result)
        #expect(status == errSecSuccess)
        let trust = try #require(result)
        SecTrustSetNetworkFetchAllowed(trust, false)
        let pinned = DesktopGatewayTLSDelegate(expectedInstanceHex: nil, caBase64: ca)
        #expect(!pinned.accepts(trust))
        let mismatch = DesktopGatewayTLSDelegate(expectedInstanceHex: String(repeating: "0", count: 64), caBase64: ca)
        let space = TestTrustSpace(host: "test.invalid", port: 443, protocol: "https", realm: nil,
                                   authenticationMethod: NSURLAuthenticationMethodServerTrust)
        space.trust = trust
        let challenge = URLAuthenticationChallenge(protectionSpace: space, proposedCredential: nil,
            previousFailureCount: 0, failureResponse: nil, error: nil, sender: TestChallengeSender())
        var disposition: URLSession.AuthChallengeDisposition?
        mismatch.urlSession(.shared, didReceive: challenge) { action, _ in disposition = action }
        #expect(disposition == .cancelAuthenticationChallenge)
    }
}

extension DSHarnessCoreTests {
    @Test("注册用户名边界和七语种注册错误")
    func registrationValidation() throws {
        for name in ["aB_1", "  User123  ", String(repeating: "x", count: 20)] {
            #expect(AccountClient.isValidUsername(name))
        }
        for name in ["", "abc", "中文名字", "abc@", "ab c", "ab-c", "１２３４", String(repeating: "x", count: 21)] {
            #expect(!AccountClient.isValidUsername(name))
        }
        for code in ["username_invalid", "email_invalid", "password_invalid", "account_exists", "code_invalid", "verification_required", "code_rate_limited", "field_invalid"] {
            let message = try #require(AccountClientError.httpError(400, code).errorDescription)
            #expect(!message.contains(code))
            for language in AppLanguagePreference.allCases where language != .system && language != .zhHans {
                #expect(L10n.t(message, lang: language) != message)
            }
        }
    }

    @Test("Map tool gating blocks company research & explicit refusals, enables web_search, and detects transient drops")
    func placeToolGatingWebSearchAndResilientNetwork() {
        // 1. Explicit user refusal of map tools
        #expect(LivePlaceQueryDetector.isMapToolExplicitlyDisallowed(in: "详细调查厦门纸猴子这家公司，不要调用地图工具，只联网搜索"))
        #expect(LivePlaceQueryDetector.isMapToolExplicitlyDisallowed(in: "我叫你不要调用地图工具。怎么还是调用了"))
        #expect(LivePlaceQueryDetector.isMapToolExplicitlyDisallowed(in: "只联网搜索，不用地图"))
        #expect(LivePlaceQueryDetector.isMapToolExplicitlyDisallowed(in: "research this company, no map tool"))
        #expect(!LivePlaceQueryDetector.isMapToolExplicitlyDisallowed(in: "附近的肯德基在哪里"))

        // 2. Strict gating of search_places tool offering in text chat
        #expect(!LivePlaceQueryDetector.shouldEnablePlaceSearchTool(for: "详细调查厦门纸猴子这家公司，不要调用地图工具，只联网搜索"))
        #expect(!LivePlaceQueryDetector.shouldEnablePlaceSearchTool(for: "详细调查厦门纸猴子这家公司"))
        #expect(!LivePlaceQueryDetector.shouldEnablePlaceSearchTool(for: "帮我查一下厦门纸猴子的官网和融资背景"))
        #expect(!LivePlaceQueryDetector.shouldEnablePlaceSearchTool(for: "今天厦门天气怎么样"))
        #expect(!LivePlaceQueryDetector.shouldEnablePlaceSearchTool(for: "帮我写一段 Swift 解析代码"))
        #expect(LivePlaceQueryDetector.shouldEnablePlaceSearchTool(for: "附近的肯德基在哪里"))
        #expect(LivePlaceQueryDetector.shouldEnablePlaceSearchTool(for: "厦门中山路有什么好吃的"))
        #expect(LivePlaceQueryDetector.shouldEnablePlaceSearchTool(for: "best ramen near Shinjuku"))

        // 3. Chat mode schema exposes web_search without forcing search_places
        let researchTools = LocalSandboxToolEngine.toolsSchema(
            taskMode: .chat,
            allowWrite: false,
            allowNetwork: true,
            allowImage: false,
            allowMusic: false,
            allowVideo: false,
            allowSystemActions: false,
            allowPlaceSearch: false,
            allowWebSearch: true
        )
        let researchNames = researchTools.compactMap { ($0["function"] as? [String: Any])?["name"] as? String }
        #expect(researchNames == ["web_search"])

        let placeAndWebTools = LocalSandboxToolEngine.toolsSchema(
            taskMode: .chat,
            allowWrite: false,
            allowNetwork: true,
            allowImage: false,
            allowMusic: false,
            allowVideo: false,
            allowSystemActions: false,
            allowPlaceSearch: true,
            allowWebSearch: true
        )
        let placeAndWebNames = placeAndWebTools.compactMap { ($0["function"] as? [String: Any])?["name"] as? String }
        #expect(placeAndWebNames.contains("web_search"))
        #expect(placeAndWebNames.contains("search_places"))

        // 4. Bing RSS search parser handles entities and CDATA cleanly
        let sampleRSS = """
        <rss><channel>
          <item>
            <title><![CDATA[厦门纸猴子 AI &amp; 科技官网]]></title>
            <link>https://example.com/zhihouzi</link>
            <description>一家位于厦门的 <b>AI</b> 创新公司。</description>
          </item>
        </channel></rss>
        """
        let parsed = LocalSandboxToolEngine.parseRSSSearchItems(from: Data(sampleRSS.utf8), limit: 5)
        #expect(parsed.count == 1)
        #expect(parsed[0].title == "厦门纸猴子 AI & 科技官网")
        #expect(parsed[0].link == "https://example.com/zhihouzi")
        #expect(parsed[0].snippet == "一家位于厦门的 AI 创新公司。")

        // 4b. 360 Mobile & Sogou Mobile Chinese search HTML parsers extract real URLs and snippets
        let sample360 = """
        <div class="g-card res-list og" data-pcurl="https://www.qcc.com/firm/123.html">
          <a class="alink" href="https://m.so.com/jump?u=https%3A%2F%2Fwww.qcc.com%2Ffirm%2F123.html&amp;from=m.so.com">
            <h3 class="res-title"><em>厦门纸猴子</em>科技有限公司 企查查</h3>
            <p class="g-main summary"><b>厦门纸猴子</b>科技有限公司成立于2025-12-24，法定代表人谢佳鹏。</p>
          </a>
        </div>
        <div class="g-card res-list">
          <h3 class="res-title">厦门纸猴子_猜您关注</h3>
        </div>
        """
        let parsed360 = LocalSandboxToolEngine.parse360MobileHTML(sample360, limit: 5)
        #expect(parsed360.count == 1)
        #expect(parsed360[0].title == "厦门纸猴子科技有限公司 企查查")
        #expect(parsed360[0].link == "https://www.qcc.com/firm/123.html")
        #expect(parsed360[0].snippet.contains("法定代表人谢佳鹏"))

        let sampleSogou = """
        <h3 class="vr-tit"><a class="resultLink" href="./id=abc/keyword=%22%E5%8E%A6%E9%97%A8%22/tc?pcurl=https%3A%2F%2Fwww.qcc.com%2Ffirm%2F999.html&amp;wml=1"><em>厦门纸猴子科技有限公司</em> - 企查查</a></h3>
        <div class="summary">法定代表人谢佳鹏，注册资本10万元。<div class="text__saText_545b
        <a href="./id=1/tc?url=https%3A%2F%2Fnews.qq.com%2Fa%2F20260917&amp;wml=1">
          <h3><span>财金周刊 | <em>厦门纸猴子</em>创始人专访</span></h3>
        </a><div>位于厦门软件园三期的AIGC团队坚持打造精品内容。</div>
        """
        let parsedSogou = LocalSandboxToolEngine.parseSogouMobileHTML(sampleSogou, limit: 5)
        #expect(parsedSogou.count == 2)
        #expect(parsedSogou[0].title == "厦门纸猴子科技有限公司 - 企查查")
        #expect(parsedSogou[0].link == "https://www.qcc.com/firm/999.html")
        #expect(!parsedSogou[0].snippet.contains("<div"))
        #expect(parsedSogou[1].title == "财金周刊 | 厦门纸猴子创始人专访")
        #expect(parsedSogou[1].link == "https://news.qq.com/a/20260917")
        #expect(parsedSogou[1].snippet.contains("厦门软件园三期"))

        // 4c. stripMarkupTags removes comments, unclosed truncated scripts, and whitespace-padded blank lines
        let noisyHTML = """
        <html><head><style>body{color:red}</style></head>
        <body><!-- hidden --><div>   </div><div>   </div><div>   </div>
        <p>厦门纸猴子科技有限公司成立于2025年。</p>
        <div> </div><div> </div><div> </div>
        <p>法定代表人：谢佳鹏</p>
        <script>window.articleConfig = {"truncated": true
        """
        let cleanedHTML = LocalSandboxToolEngine.stripMarkupTags(noisyHTML)
        #expect(cleanedHTML.contains("厦门纸猴子科技有限公司成立于2025年。"))
        #expect(cleanedHTML.contains("法定代表人：谢佳鹏"))
        #expect(!cleanedHTML.contains("window.articleConfig"))
        #expect(!cleanedHTML.contains("\n \n"))
        #expect(!cleanedHTML.contains("\n\n\n"))

        // 5. Transient network drop classification for background/screen-lock recovery
        #expect(OpenAIChatClient.isTransientNetworkDrop(URLError(.networkConnectionLost)))
        #expect(OpenAIChatClient.isTransientNetworkDrop(URLError(.timedOut)))
        #expect(OpenAIChatClient.isTransientNetworkDrop(URLError(.notConnectedToInternet)))
        #expect(!OpenAIChatClient.isTransientNetworkDrop(CancellationError()))
        #expect(!OpenAIChatClient.isTransientNetworkDrop(URLError(.cancelled)))
        #expect(!OpenAIChatClient.isTransientNetworkDrop(ChatClientError.httpStatus(401, "unauthorized")))
    }

    @Test("StreamingDeltaCoalescer delivers 0ms first flush, batches bursts, fires trailing timer, and honors cancel")
    @MainActor
    func streamingDeltaCoalescerTests() async throws {
        var flushCount = 0
        let coalescer = StreamingDeltaCoalescer(minInterval: 0.03) {
            flushCount += 1
        }
        // First request flushes immediately (0ms TTFT)
        coalescer.request()
        #expect(flushCount == 1)

        // Burst within interval coalesces into one trailing flush
        coalescer.request()
        coalescer.request()
        coalescer.request()
        #expect(flushCount == 1)

        // Sleep > 2x minInterval so trailing timer fires AND cooldown elapses cleanly
        try await Task.sleep(for: .milliseconds(110))
        #expect(flushCount == 2)

        // Request after cooldown flushes immediately, then cancel suppresses the next pending timer
        coalescer.request()
        #expect(flushCount == 3)
        coalescer.request()
        coalescer.cancel()
        try await Task.sleep(for: .milliseconds(80))
        #expect(flushCount == 3)

        // flushNow executes synchronously and cancels any pending timer
        coalescer.request()
        #expect(flushCount == 4)
        coalescer.request()
        coalescer.flushNow()
        #expect(flushCount == 5)
        try await Task.sleep(for: .milliseconds(80))
        #expect(flushCount == 5)
    }

    @Test("DswGlassTokens 5 material tiers stay synced with design-tokens/glass-tokens.json")
    func glassTokensParityWithDesignSpec() {
        #expect(DswGlassTokens.chrome.blurPt == 3.2)
        #expect(DswGlassTokens.chrome.ior == 1.54)
        #expect(DswGlassTokens.floating.blurPt == 10.0)
        #expect(DswGlassTokens.floating.tintAlphaLight == 0.32)
        #expect(DswGlassTokens.card.blurPt == 12.0)
        #expect(DswGlassTokens.card.ior == 1.40)
        #expect(DswGlassTokens.sheet.blurPt == 26.0)
        #expect(DswGlassTokens.sheet.tintAlphaLight == 0.74)
        #expect(DswGlassTokens.pill.blurPt == 2.8)
        #expect(DswGlassTokens.pill.ior == 1.54)
        // Low-blur tiers (chrome/pill) are not distorted by a 4pt floor
        let resolvedPill = DswGlassTokens.pill.resolved(theme: .liquidClear, intensity: .balanced)
        #expect(abs(resolvedPill.blurPt - 2.8) < 0.001)
    }

    @Test("MarkdownBlockParser and StreamingCursor support H5/H6, task checkboxes, + bullets, tilde & 4-backtick fences identically")
    func extendedMarkdownBlockSyntaxAndStreamingParity() {
        let md = """
        ##### 五级标题
        ###### 六级标题

        - [ ] 待完成任务 $x^2$
        - [x] 已完成任务
          * [X] 嵌套完成项
        + 加号列表项

        ~~~python
        print("tilde fence")
        ~~~

        ````markdown
        ```swift
        let nested = true
        ```
        ````
        """
        let oneShot = MarkdownBlockParser.parse(md, isStreaming: false)
        #expect(oneShot.contains(.heading(5, "五级标题")))
        #expect(oneShot.contains(.heading(6, "六级标题")))
        #expect(oneShot.contains(.taskItem(0, false, "待完成任务 $x^2$")))
        #expect(oneShot.contains(.taskItem(0, true, "已完成任务")))
        #expect(oneShot.contains(.taskItem(1, true, "嵌套完成项")))
        #expect(oneShot.contains(.bulletItem(0, "加号列表项")))
        #expect(oneShot.contains(.code("python", "print(\"tilde fence\")")))
        #expect(oneShot.contains(.code("markdown", "```swift\nlet nested = true\n```")))

        // StreamingCursor fed in 7-character chunks must match one-shot parse 100%
        var cursor = MarkdownBlockParser.StreamingCursor()
        var acc = ""
        var idx = md.startIndex
        while idx < md.endIndex {
            let next = md.index(idx, offsetBy: 7, limitedBy: md.endIndex) ?? md.endIndex
            acc += md[idx..<next]
            _ = cursor.update(with: acc, isStreaming: next < md.endIndex)
            idx = next
        }
        let streamedFinal = cursor.update(with: md, isStreaming: false)
        #expect(streamedFinal == oneShot)
    }

    @Test("MarkdownBlockParser P1: no-space/nested blockquotes, alerts, <details>, ordered indent & 1), list continuations, and list/relative images")
    func p1MarkdownBlockParserAndStreamingParity() {
        let md = """
        >无空格引用
        > > 嵌套引用

        > [!NOTE]
        > ### 提示内标题
        > - 提示内列表项

        <details>
        <summary>展开详情</summary>
        内部 **正文** 与 $x^2$
        </details>

        - 一级项
          缩进续行文字
            * 三级缩进
              - 四级缩进
        1. 一级有序
           1. 二级有序
        1) 括号有序项

        - ![图标](https://dsharnessgo.top/assets/app-icon-tile.png)

        ![相对图](demo.png)
        """
        let oneShot = MarkdownBlockParser.parse(md, isStreaming: false)
        #expect(oneShot.contains(.blockquote("无空格引用\n> 嵌套引用")))
        #expect(oneShot.contains(.blockquote("[!NOTE]\n### 提示内标题\n- 提示内列表项")))
        #expect(oneShot.contains(.details(summary: "展开详情", body: "内部 **正文** 与 $x^2$")))
        #expect(oneShot.contains(.bulletItem(0, "一级项\n缩进续行文字")))
        #expect(oneShot.contains(.bulletItem(2, "三级缩进")))
        #expect(oneShot.contains(.bulletItem(3, "四级缩进")))
        #expect(oneShot.contains(.numberedItem(0, "1.", "一级有序")))
        #expect(oneShot.contains(.numberedItem(1, "1.", "二级有序")))
        #expect(oneShot.contains(.numberedItem(0, "1)", "括号有序项")))
        #expect(oneShot.contains(.image("图标", "https://dsharnessgo.top/assets/app-icon-tile.png")))
        #expect(!oneShot.contains(.prose("-")))
        #expect(oneShot.contains(.image("相对图", "demo.png")))

        var cursor = MarkdownBlockParser.StreamingCursor()
        var acc = ""
        var idx = md.startIndex
        while idx < md.endIndex {
            let next = md.index(idx, offsetBy: 9, limitedBy: md.endIndex) ?? md.endIndex
            acc += md[idx..<next]
            _ = cursor.update(with: acc, isStreaming: next < md.endIndex)
            idx = next
        }
        #expect(cursor.update(with: md, isStreaming: false) == oneShot)
    }

    @Test("Live Voice reply-language directives catch natural spoken Chinese/English requests and drop punctuation-only ASR noise")
    func liveVoiceLanguageDirectiveAndNoiseFilterTests() {
        // 1. Exact real-world spoken directives (zero punctuation from ASR) MUST lock target reply language immediately
        #expect(LiveReplyLanguageDirective.detect(in: "回答我用日语回答我") == .lockReplyLanguage(.ja))
        #expect(LiveReplyLanguageDirective.detect(in: "不是要用日语说吗？") == .lockReplyLanguage(.ja))
        #expect(LiveReplyLanguageDirective.detect(in: "怎么不用日语说") == .lockReplyLanguage(.ja))
        #expect(LiveReplyLanguageDirective.detect(in: "重新用日语说一遍") == .lockReplyLanguage(.ja))
        #expect(LiveReplyLanguageDirective.detect(in: "用日语回答我") == .lockReplyLanguage(.ja))
        #expect(LiveReplyLanguageDirective.detect(in: "日语回答我") == .lockReplyLanguage(.ja))
        #expect(LiveReplyLanguageDirective.detect(in: "怎么不用英语说") == .lockReplyLanguage(.en))
        #expect(LiveReplyLanguageDirective.detect(in: "直接用韩语播报") == .lockReplyLanguage(.ko))
        #expect(LiveReplyLanguageDirective.detect(in: "Answer me in Japanese") == .lockReplyLanguage(.ja))
        #expect(LiveReplyLanguageDirective.detect(in: "Weren't you supposed to speak Japanese?") == .lockReplyLanguage(.ja))

        // Session resolution keeps the Japanese lock across follow-up Chinese turns
        let r1 = LiveReplyLanguageDirective.resolve(utterance: "回答我用日语回答我", spokenLanguage: .zh, currentSessionOverride: nil)
        #expect(r1.effectiveReplyLanguage == .ja)
        #expect(r1.nextSessionOverride == .ja)
        #expect(r1.isUserLocked == true)

        let r2 = LiveReplyLanguageDirective.resolve(utterance: "明天呢", spokenLanguage: .zh, currentSessionOverride: r1.nextSessionOverride)
        #expect(r2.effectiveReplyLanguage == .ja)
        #expect(r2.isUserLocked == true)

        // Guards: self-description, one-off translation, and reset MUST NOT false-lock
        #expect(LiveReplyLanguageDirective.detect(in: "我只会说中文") == .none)
        #expect(LiveReplyLanguageDirective.detect(in: "我不会说日语") == .none)
        #expect(LiveReplyLanguageDirective.detect(in: "苹果用日语怎么说") == .oneTurnFlexible)
        #expect(LiveReplyLanguageDirective.detect(in: "不用说日语了") == .resetToAutoMatch)
        #expect(LiveReplyLanguageDirective.detect(in: "恢复自动语言") == .resetToAutoMatch)

        // 2. Punctuation-only ASR artifacts (e.g. ".", "。", "...") MUST be dropped completely
        for noise in [".", "...", "。", "，", "?", "!", "   ", "<|zh|><|NEUTRAL|>.", "—"] {
            #expect(LiveVoiceASRFusion.hasMeaningfulSpeechContent(noise) == false)
            #expect(LiveVoiceASRFusion.selectBestTranscript(
                senseVoiceText: noise,
                senseVoiceLanguage: .en,
                appleText: nil,
                appleLocaleIdentifier: "zh-CN"
            ) == nil)
        }
        #expect(LiveVoiceASRFusion.hasMeaningfulSpeechContent("嗯") == true)
        #expect(LiveVoiceASRFusion.hasMeaningfulSpeechContent("24度") == true)
    }

    @Test("LiveEmotionCue carries sustained emotional tone across streaming chunks without repeating one-shot vocal sounds")
    func liveEmotionContinuityAndDynamicEngineMappingTests() {
        // 1. Opening tone carries smoothly across sentences 2 & 3 instead of dropping back to neutral!
        let c1 = LiveEmotionCue.applyContinuity(to: "[sad] 听到你这么难过，我心里也不好受。", activeTone: nil)
        #expect(c1.fishText == "[sad] 听到你这么难过，我心里也不好受。")
        #expect(c1.chunkTone == "sad")
        #expect(c1.activeTone == "sad")

        let c2 = LiveEmotionCue.applyContinuity(to: "你最近是不是压力太大了？", activeTone: c1.activeTone)
        #expect(c2.fishText == "[sad] 你最近是不是压力太大了？")
        #expect(c2.chunkTone == "sad")
        #expect(c2.activeTone == "sad")

        // Mid-reply emotional shift updates active tone for sentence 3 and beyond
        let c3 = LiveEmotionCue.applyContinuity(to: "[gentle] 没关系，慢慢跟我说。", activeTone: c2.activeTone)
        #expect(c3.fishText == "[gentle] 没关系，慢慢跟我说。")
        #expect(c3.chunkTone == "gentle")
        #expect(c3.activeTone == "gentle")

        let c4 = LiveEmotionCue.applyContinuity(to: "我一直都在陪着你呢。", activeTone: c3.activeTone)
        #expect(c4.fishText == "[gentle] 我一直都在陪着你呢。")
        #expect(c4.chunkTone == "gentle")

        // 2. One-shot vocal sounds ([laughing], [sighing]) are NEVER repeated on following chunks,
        //    yet infer or preserve the surrounding sustained mood!
        let l1 = LiveEmotionCue.applyContinuity(to: "[laughing] 哈哈哈，这也太离谱了吧！", activeTone: nil)
        #expect(l1.fishText == "[laughing] 哈哈哈，这也太离谱了吧！")
        #expect(l1.activeTone == "cheerful")

        let l2 = LiveEmotionCue.applyContinuity(to: "你当时什么反应呀？", activeTone: l1.activeTone)
        #expect(l2.fishText == "[cheerful] 你当时什么反应呀？")
        #expect(!l2.fishText.contains("[laughing]"))

        let s1 = LiveEmotionCue.applyContinuity(to: "[empathetic] 辛苦你了。", activeTone: nil)
        let s2 = LiveEmotionCue.applyContinuity(to: "[sighing] 确实挺不容易的。", activeTone: s1.activeTone)
        #expect(s2.fishText == "[sighing] 确实挺不容易的。")
        #expect(s2.activeTone == "empathetic")
        let s3 = LiveEmotionCue.applyContinuity(to: "今晚早点休息吧。", activeTone: s2.activeTone)
        #expect(s3.fishText == "[empathetic] 今晚早点休息吧。")
        #expect(!s3.fishText.contains("[sighing]"))

        // 2b. Intra-chunk multi-sentence reinforcement keeps Fish Audio S2/S3 from decaying after `。`/`!`/`?`,
        //     and contradictory leading sound effects switch mood cleanly without `[sad] [laughing]` clashes!
        let multi = LiveEmotionCue.applyContinuity(to: "[sad] 第一句。第二句！第三句？", activeTone: nil)
        #expect(multi.fishText == "[sad] 第一句。[sad] 第二句！[sad] 第三句？")
        let midShift = LiveEmotionCue.applyContinuity(to: "刚才是我不对。[warm] 别生气啦。保证认真听！", activeTone: "apologetic")
        #expect(midShift.fishText == "[apologetic] 刚才是我不对。[warm] 别生气啦。[warm] 保证认真听！")
        #expect(midShift.chunkTone == "apologetic")
        #expect(midShift.activeTone == "warm")
        let contrastSound = LiveEmotionCue.applyContinuity(to: "[laughing] 哈哈哈其实逗你的！别当真啦！", activeTone: "sad")
        #expect(contrastSound.fishText == "[laughing] 哈哈哈其实逗你的！[cheerful] 别当真啦！")
        #expect(!contrastSound.fishText.contains("[sad]"))
        #expect(contrastSound.chunkTone == "cheerful")
        #expect(contrastSound.activeTone == "cheerful")
        let midFromNeutral = LiveEmotionCue.applyContinuity(to: "真的吗？[excited] 这也太棒了！快告诉我！", activeTone: nil)
        #expect(midFromNeutral.fishText == "真的吗？[excited] 这也太棒了！[excited] 快告诉我！")
        #expect(midFromNeutral.chunkTone == "excited")
        #expect(midFromNeutral.activeTone == "excited")
        let decimalSafe = LiveEmotionCue.applyContinuity(to: "[surprised] It is 3.5 degrees. Really cold!", activeTone: nil)
        #expect(decimalSafe.fishText == "[surprised] It is 3.5 degrees. [surprised] Really cold!")
        let pauseCarry = LiveEmotionCue.applyContinuity(to: "[break] 我真的不是故意的。", activeTone: "apologetic")
        #expect(pauseCarry.fishText == "[break] [apologetic] 我真的不是故意的。")
        #expect(pauseCarry.activeTone == "apologetic")

        // 3. Explicit [neutral] resets back to normal factual delivery cleanly
        let n1 = LiveEmotionCue.applyContinuity(to: "[playful] 哈哈开个玩笑！", activeTone: nil)
        let n2 = LiveEmotionCue.applyContinuity(to: "[neutral] 下面说正事，今天气温24度。", activeTone: n1.activeTone)
        #expect(n2.fishText == "下面说正事，今天气温24度。")
        #expect(n2.chunkTone == nil)
        #expect(n2.activeTone == nil)
        let n3 = LiveEmotionCue.applyContinuity(to: "最低14度。", activeTone: n2.activeTone)
        #expect(n3.fishText == "最低14度。")

        // 4. [soft tone], [voice breaking], [neutral] are stripped from visible text
        #expect(LiveEmotionCue.stripCues("[soft tone] 别怕，[voice breaking] 我在呢。[neutral] 好了。") == "别怕，我在呢。好了。")

        // 5. Dynamic MiniMax & OpenAI instruct mapping adapts per-chunk tone
        #expect(LiveEmotionCue.minimaxEmotion(forToneCue: "aggrieved, holding back tears") == "sad")
        #expect(LiveEmotionCue.minimaxEmotion(forToneCue: "very excited") == "happy")
        #expect(LiveEmotionCue.minimaxEmotion(forToneCue: "gentle") == "calm")
        #expect(LiveEmotionCue.minimaxEmotion(forToneCue: "surprised") == "surprised")
        #expect(LiveEmotionCue.minimaxEmotion(forToneCue: "neutral") == "neutral")
        #expect(LiveEmotionCue.openAIInstruction(base: "Base.", toneCue: "empathetic").contains("empathetic"))

        // 6. MiniMax & OpenAI gpt-4o-mini-tts enable context-adaptive emotion cues
        var settings = LiveVoiceSettings(engine: .minimax)
        #expect(settings.supportsInlineEmotionCues == true)
        settings.engine = .openAICompatible
        settings.modelId = "gpt-4o-mini-tts"
        #expect(settings.supportsInlineEmotionCues == true)
        settings.engine = .fishAudio
        settings.modelId = "s1"
        #expect(settings.supportsInlineEmotionCues == false)
    }
}

extension DSHarnessCoreTests {
    @Test("http_get 先清理长注释、脚本和自闭合 SVG，再保留可读正文")
    func httpGetHTMLBody() throws {
        let url = try #require(URL(string: "https://example.com/article"))
        let html = try #require(HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: ["Content-Type": "text/html"]))
        let unknown = try #require(HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil))
        let comment = "<!--" + String(repeating: "x", count: 650) + "-->"
        let script = "<script>" + String(repeating: "x", count: 241_000)
        let page = comment + "<html>\(script)</script><body><svg class=\"small\"/><article>中文正文</article></body></html>"
        for response in [html, unknown] {
            let result = LocalSandboxToolEngine.httpGetResult(Data(page.utf8), response: response, initialURL: url)
            #expect(result.succeeded)
            #expect(result.output == "HTTP 200\n中文正文")
        }
        let truncated = LocalSandboxToolEngine.httpGetResult(Data(script.utf8), response: html, initialURL: url)
        #expect(!truncated.succeeded)
        #expect(truncated.output.contains("未提取到可读正文"))
    }

    @Test("已取消的 web_search 不报告验证码，也不启动后续搜索")
    func cancelledWebSearch() async {
        let engine = LocalSandboxToolEngine(workspaceRoot: FileManager.default.temporaryDirectory)
        let result = await Task {
            withUnsafeCurrentTask { $0?.cancel() }
            return await engine.executeTool(name: "web_search", argumentsJSON: #"{"query":"example"}"#, permission: .auto)
        }.value
        #expect(!result.succeeded)
        #expect(result.output.contains("已取消"))
        #expect(!result.output.contains("验证码"))
    }

    @Test("实时语音短句遇到转调或重置时分段，流式切片不漏读、不重读")
    func liveVoiceShortToneTransitions() {
        let expected = ["[excited] 真棒！", "你做到了！", "[gentle] 休息吧。慢慢来。", "[neutral] 三点见。"]
        let input = expected.joined()
        for step in [1, 2, 7, input.count] {
            var offset = 0
            var chunks: [String] = []
            for start in stride(from: 0, to: input.count, by: step) {
                let end = min(input.count, start + step)
                let result = LiveVoiceSentenceChunker.extractReadyChunks(
                    fromRawMarkdown: String(input.prefix(end)), spokenCharCount: offset, flushAll: end == input.count
                )
                chunks += result.chunks
                offset = result.nextSpokenCharCount
            }
            #expect(offset == input.count)
            #expect(chunks == expected)
            var tone: String?
            let tones = chunks.map { chunk in
                let result = LiveEmotionCue.applyContinuity(to: chunk, activeTone: tone)
                tone = result.activeTone
                return result.chunkTone
            }
            #expect(tones == ["excited", "excited", "gentle", nil])
            #expect(chunks.map(LiveEmotionCue.stripCues).joined() == "真棒！你做到了！休息吧。慢慢来。三点见。")
        }
        let plain = LiveVoiceSentenceChunker.extractReadyChunks(
            fromRawMarkdown: "好！先看[1]。[break] 再读[happy](https://a.b)。", spokenCharCount: 0, flushAll: true
        )
        #expect(plain.chunks == ["好！", "先看[1]。[break] 再读happy。"])
    }
}

extension DSHarnessCoreTests {
    @Test("手机能力缺省值、旧数据解码和定位分级")
    func nativeSettingsPrivacy() throws {
        var settings = NativeCapabilitySettings()
        #expect(settings.locationAndWeather && settings.deviceStatus && settings.calendarAndReminders && settings.systemActions)
        #expect(!settings.contacts && !settings.clipboard && settings.locationPrivacy == .city)
        let decoder = JSONDecoder()
        #expect(try decoder.decode(NativeCapabilitySettings.self, from: Data("{}".utf8)) == settings)
        let partial = try decoder.decode(NativeCapabilitySettings.self, from: Data(#"{"systemActions":false,"contacts":true}"#.utf8))
        #expect(!partial.systemActions && partial.contacts && partial.calendarAndReminders && partial.locationPrivacy == .city)
        #expect(try decoder.decode(NativeCapabilitySettings.self, from: JSONEncoder().encode(partial)) == partial)
        let hint = LiveWeatherService.DeviceLocationHint(latitude: 31, longitude: 121, city: "上海", region: "上海",
                                                        district: "黄浦区", street: "南京路", country: "中国")
        let city = try #require(settings.redactedLocationPayload(hint))
        let json = try JSONDecoder().decode([String: String].self, from: JSONEncoder().encode(city))
        #expect(json == ["country": "中国", "region": "上海", "city": "上海", "district": "黄浦区"])
        settings.locationPrivacy = .off
        #expect(settings.redactedLocationPayload(hint) == nil)
        settings.locationPrivacy = .precise
        let precise = try #require(settings.redactedLocationPayload(hint))
        #expect(precise.street == "南京路" && precise.latitude == 31 && precise.longitude == 121)
        settings.locationAndWeather = false
        #expect(settings.redactedLocationPayload(hint) == nil)
    }

    @Test("原生工具下发遵守任务、开关、地图和联网范围")
    func nativeSchemaScope() throws {
        var settings = NativeCapabilitySettings()
        func schema(_ mode: ChatTaskMode = .smart, write: Bool = true, network: Bool = true,
                    places: Bool = true) -> [String: [String: Any]] {
            let entries = LocalSandboxToolEngine.toolsSchema(
                taskMode: mode, allowWrite: write, allowNetwork: network, allowImage: false, allowMusic: false,
                allowVideo: false, allowSystemActions: true, allowPlaceSearch: places, nativeCapabilities: settings
            )
            var result: [String: [String: Any]] = [:]
            for entry in entries {
                if let f = entry["function"] as? [String: Any], let name = f["name"] as? String,
                   NativeTool(rawValue: name) != nil { result[name] = f["parameters"] as? [String: Any] }
            }
            return result
        }
        func actions() -> [String] {
            let properties = schema()["ios_system_action"]?["properties"] as? [String: Any]
            return (properties?["action"] as? [String: Any])?["enum"] as? [String] ?? []
        }
        #expect(Set(schema().keys) == ["get_current_location", "get_weather", "get_device_status", "search_places",
                                      "read_calendar_events", "read_reminders", "ios_system_action"])
        #expect(schema(.workspace, places: false).isEmpty)
        for prompt in ["我在哪里？", "不要调用地图，告诉我当前位置"] {
            let names = schema(.chat, places: LivePlaceQueryDetector.shouldEnablePlaceSearchTool(for: prompt))
            #expect(names["search_places"] == nil && names["get_current_location"] != nil)
        }
        settings.contacts = true
        settings.clipboard = true
        #expect(Set(schema(.phone).keys) == Set(NativeTool.allCases.map(\.rawValue)))
        #expect(schema()["search_contacts"]?["required"] as? [String] == ["query"])
        #expect(schema()["write_clipboard"]?["required"] as? [String] == ["text"])
        #expect(schema(write: false)["write_clipboard"] == nil && schema(write: false)["read_clipboard"] != nil)
        #expect(schema(network: false)["get_weather"] == nil && schema(network: false)["search_places"] == nil)
        settings.locationPrivacy = .off
        #expect(schema()["get_current_location"] == nil && schema()["get_weather"] != nil)
        settings.locationAndWeather = false
        settings.deviceStatus = false
        settings.calendarAndReminders = false
        #expect(actions() == ["navigate_maps", "share_text", "run_shortcut"])
        #expect(Set(schema().keys) == ["search_contacts", "read_clipboard", "write_clipboard", "ios_system_action"])
        settings.systemActions = false
        #expect(schema()["ios_system_action"] == nil)
        settings.calendarAndReminders = true
        #expect(actions() == ["create_calendar_event", "create_reminder"])
    }

    @Test("原生隐私读取与系统变更遵循四档审批")
    func nativeToolApprovals() {
        let engine = LocalSandboxToolEngine(workspaceRoot: FileManager.default.temporaryDirectory)
        for privacy in [LocationPrivacyLevel.city, .precise] {
            for mode in LocalPermissionMode.allCases {
                let blocked = engine.isBlockedByReadOnly(toolName: "get_current_location", permission: mode, locationPrivacy: privacy)
                let approval = engine.requiresUserApproval(toolName: "get_current_location", permission: mode, locationPrivacy: privacy)
                #expect(engine.isBlockedByReadOnly(toolName: "search_places", permission: mode, locationPrivacy: privacy) == blocked)
                #expect(engine.requiresUserApproval(toolName: "search_places", permission: mode, locationPrivacy: privacy) == approval)
                #expect(blocked == (privacy == .precise && mode == .readOnly))
                #expect(approval == (privacy == .precise && mode == .ask))
            }
        }
        let queries = ["get_weather", "get_device_status", "search_places", "web_search"]
        let sensitive = ["read_calendar_events", "read_reminders", "search_contacts", "read_clipboard",
                         "write_clipboard", "ios_system_action"]
        for tool in queries + sensitive {
            for mode in LocalPermissionMode.allCases {
                #expect(engine.isBlockedByReadOnly(toolName: tool, permission: mode) == (mode == .readOnly && sensitive.contains(tool)))
                #expect(engine.requiresUserApproval(toolName: tool, permission: mode) == (mode == .ask && sensitive.contains(tool)))
            }
        }
    }

    @Test("原生工具参数在审批之前完成解析")
    func nativeToolArguments() throws {
        for tool in NativeTool.allCases {
            #expect(throws: (any Error).self) { try ParsedNativeToolArgs(tool: tool, json: "[]") }
        }
        let invalid: [(NativeTool, String)] = [
            (.reminders, #"{"include_completed":null}"#), (.places, #"{"query":"咖啡","location":null}"#),
            (.weather, #"{"city":null}"#), (.events, #"{"days_ahead":null}"#),
            (.contacts, "{}"), (.contacts, #"{"query":" * "}"#), (.places, #"{"query":" "}"#),
            (.writeClipboard, "{}"), (.writeClipboard, #"{"text":false}"#), (.writeClipboard, #"{"text":" "}"#),
            (.action, #"{"title":"test"}"#), (.action, #"{"action":"share_text","title":" "}"#),
            (.events, #"{"days_ahead":0}"#), (.events, #"{"start_iso":"bad"}"#),
            (.events, #"{"start_iso":"2027-01-02T00:00:00Z","end_iso":"2027-01-01T00:00:00Z"}"#),
            (.weather, #"{"day":"yesterday"}"#), (.reminders, #"{"include_completed":"true"}"#),
        ]
        for (tool, json) in invalid {
            #expect(throws: (any Error).self) { try ParsedNativeToolArgs(tool: tool, json: json) }
        }
        for json in [#"{"query":"咖啡"}"#, #"{"query":"咖啡","location":"  "}"#, #"{"query":"咖啡","location":"Nearby"}"#] {
            guard case .places(_, nil, _) = try ParsedNativeToolArgs(tool: .places, json: json) else {
                Issue.record("附近查询必须按本机定位审批")
                continue
            }
        }
        let parsed = try ParsedNativeToolArgs(tool: .writeClipboard, json: #"{"text":" test "}"#)
        guard case let .writeClipboard(text) = parsed else { Issue.record("工具类型错误"); return }
        #expect(text == " test ")
    }
}


extension DSHarnessCoreTests {
    @Test("语音断句按节奏和句末语义调整，兼容旧设置")
    func liveEndpointPace() throws {
        let old = try JSONDecoder().decode(LiveVoiceSettings.self, from: Data("{}".utf8))
        #expect(old.turnPace == .standard)
        let legacy = Data(#"{"diagnosticsEnabled":true,"turnPace":"relaxed"}"#.utf8)
        let settings = try JSONDecoder().decode(LiveVoiceSettings.self, from: legacy)
        #expect(settings.turnPace == .relaxed)
        let data = try JSONEncoder().encode(settings)
        #expect(!String(decoding: data, as: UTF8.self).contains("diagnosticsEnabled"))
        #expect(try JSONDecoder().decode(LiveVoiceSettings.self, from: data) == settings)
        #expect(VoiceTurnPace.allCases.map(\.silenceSeconds) == [0.65, 0.90, 1.25])
        #expect(LiveVoiceEndpointPolicy.maxUtteranceSeconds == 25)
        func silence(_ text: String, _ duration: Double = 1, base: Double = 0.90) -> Double {
            LiveVoiceEndpointPolicy.effectiveSilenceSeconds(baseSilenceSeconds: base, activeText: text, speechDuration: duration)
        }
        for word in ["帮我查。", "然后？", "但是！", "还有…", "请问...", "就是 ?", "如果!"] {
            #expect(silence(word) == 1.20)
        }
        #expect(silence("天气。") == 0.90)
        #expect(silence("Weather.") == 0.90)
        for word in ["然后", "但是", "不过", "而且", "或者", "那个", "就是", "还有", "因为", "所以", "如果",
                     "我想问", "帮我查", "请问", "帮我", "嗯", ",", "，", "、", "：", ":"] {
            #expect(silence("  还有" + word + "  ") == 1.20)
            #expect(silence(word, base: 1.25) == 1.25)
        }
        for text in ["好吗？", "好！", "OK?", "OK!"] {
            #expect(silence(text, 0.59) == 0.90)
            #expect(silence(text, 0.60) == 0.65)
        }
    }

    @Test("续说按起点判定，播放、工具或超时后不能重放")
    func voiceMergeTiming() {
        let commit = Date(timeIntervalSinceReferenceDate: 100)
        func eligible(_ onset: Double, _ finish: Double, playing: Bool = false, tool: Bool = false) -> Bool {
            LiveVoiceEndpointPolicy.canMerge(committedAt: commit, startedAt: commit.addingTimeInterval(onset),
                now: commit.addingTimeInterval(finish), playingAudio: playing, usedTool: tool)
        }
        let playback = commit.addingTimeInterval(1.15)
        for playing in [true, false] {
            #expect(LiveVoiceEndpointPolicy.canMerge(committedAt: commit, startedAt: commit.addingTimeInterval(1.1),
                now: commit.addingTimeInterval(2), playingAudio: playing, playbackStartedAt: playback, usedTool: false))
            #expect(!LiveVoiceEndpointPolicy.canMerge(committedAt: commit, startedAt: commit.addingTimeInterval(1.16),
                now: commit.addingTimeInterval(2), playingAudio: playing, playbackStartedAt: playback, usedTool: false))
        }
        #expect(eligible(1.2, 1.5))
        #expect(eligible(1.1, 8))
        #expect(!eligible(1.201, 1.5))
        #expect(!eligible(0.5, 1, playing: true))
        #expect(!eligible(0.5, 1, tool: true))
        #expect(!eligible(0.5, 25.01))
        #expect(!eligible(10, 11))
    }

    @Test("仅明确拒绝工具字段时降级，保留参数校验错误")
    func liveVoiceToolErrors() {
        for message in ["Unknown field: tools", "Request schema validation failed: Unknown field: tools", "unrecognized argument tool", "function_call not supported",
                        "unsupported function calling", "model does not support tools", "tool_choice not allowed"] {
            #expect(OpenAIChatClient.isToolUnsupportedError(ChatClientError.httpStatus(400, message)))
        }
        for message in ["temperature is not supported when tools are supplied", "Request schema validation failed: Unknown field: temperature",
                        "Invalid schema for function get_weather: additionalProperties is not allowed",
                        "tools schema validation failed: unknown field", "tools: additionalProperties not allowed",
                        "context_length_exceeded", "invalid model", "unsupported temperature", "unrecognized enable_thinking"] {
            #expect(!OpenAIChatClient.isToolUnsupportedError(ChatClientError.httpStatus(422, message)))
        }
    }

    @Test("审批只属于当前未录音的语音回复")
    func voiceApprovalOwnership() {
        var request = LocalToolApprovalRequest(toolName: "get_weather", summary: "", detail: "")
        #expect(!request.shouldPresentInVoice(activeReplyId: nil, recording: false))
        request.replyId = "old"
        #expect(request.shouldPresentInVoice(activeReplyId: "old", recording: false))
        #expect(!request.shouldPresentInVoice(activeReplyId: "old", recording: true))
        #expect(!request.shouldPresentInVoice(activeReplyId: "new", recording: false))
        #expect(!request.shouldPresentInVoice(activeReplyId: nil, recording: false))
    }

    @Test("只有插话的中断前缀会开启独立问题")
    func voiceInterruptPrefixes() {
        for text in ["喂猫要注意什么", "Wait for me", "stop by the store", "好了伤疤忘了疼", "停车场在哪"] {
            #expect(LiveUtteranceSanitizer.stripInterruptPreamble(text) == text)
            #expect(!LiveUtteranceSanitizer.recognizedInput(text, interrupted: true).replacesTurn)
        }
        for (text, question) in [("停一下，上海明天天气怎么样", "上海明天天气怎么样"),
                                 ("别说了，查一下北京天气", "查一下北京天气"),
                                 ("stop, what's the weather", "what's the weather"), ("喂，你好", "你好")] {
            let input = LiveUtteranceSanitizer.recognizedInput(text, interrupted: true)
            #expect(input.replacesTurn)
            #expect(input.text == question)
            #expect(LiveUtteranceSanitizer.recognizedInput(text, interrupted: false).text == text)
        }
    }

    @Test("纯停命令不吞掉后续意图")
    func pureVoiceStop() {
        for text in ["停", "停一下。", "停下来", "先停一下", "好了停", "别说了", "不要说了", "不用说了",
                     "好了别说了", "打住", "闭嘴", " STOP! ", "Stop talking.", "be quiet", "quiet"] {
            #expect(LiveVoiceBargeInFilter.isPureStopCommand(text))
        }
        for text in ["停一下，上海明天天气怎么样", "stop, what's the weather", "stopwatch", "停电了吗", "请问", "…"] {
            #expect(!LiveVoiceBargeInFilter.isPureStopCommand(text))
        }
        #expect(LiveUtteranceSanitizer.stripInterruptPreamble("停一下，上海明天天气怎么样") == "上海明天天气怎么样")
        #expect(LiveUtteranceSanitizer.stripInterruptPreamble("stop, what's the weather") == "what's the weather")
        #expect(LiveUtteranceSanitizer.stripInterruptPreamble("停电了吗") == "停电了吗")
        #expect(LiveUtteranceSanitizer.stripInterruptPreamble("stopwatch") == "stopwatch")
    }

    @Test("回声比较统一中文数字、温度、百分比和小数，保留时间与畸形单位")
    func liveEchoNumbers() {
        for (spoken, expected) in [
            ("零〇一二两三四五六七八九", "001223456789"), ("两", "2"), ("二零二六", "2026"),
            ("十", "10"), ("十二", "12"), ("二十", "20"), ("二十二", "22"), ("一百", "100"),
            ("一百零五", "105"), ("一百五", "150"), ("两千零二十六", "2026"), ("一万二千", "12000"),
            ("两万", "20000"), ("万万万", "万万万"), ("零十", "0十"), ("三点钟", "3点钟"),
            ("三点五", "35"), ("80.5%", "百分之805"), ("<|zh|>ABC 二十二摄氏度", "abc22度"),
            ("22℃，22°C，72℉，72°F，七十二华氏度", "22度22度72度72度72度"),
        ] {
            #expect(LiveVoiceBargeInFilter.echoComparableTokens(spoken) == expected)
        }
        let malformed = String(repeating: "九万", count: 100)
        #expect(LiveVoiceBargeInFilter.echoComparableTokens(malformed) == String(repeating: "9万", count: 100))
    }

    @Test("天气播报数字和近音转写在插话与最终提交两处均被识别为回声")
    func liveEchoMatches() {
        for text in ["多云转晴", "多云转清"] {
            #expect(LiveVoiceBargeInFilter.phoneticSyllables(text) == ["duo", "yun", "zhuan", "qing"])
        }
        #expect(LiveVoiceBargeInFilter.phoneticSyllables("Yes 2026").isEmpty)
        for (user, assistant) in [
            ("今天气温二十二度", "上海今天气温22°C，多云转晴"), ("湿度百分之八十", "湿度80%"),
            ("大约三点五公里", "大约3.5公里"), ("二零二六年", "2026年"), ("一百零五", "105"),
            ("一百五", "150"), ("多云转清", "上海今天多云转晴"), ("帮您查一下", "我可以帮你查一下"),
            ("夺云清", "多云晴"), ("夺云转青", "多云转雨"),
        ] {
            #expect(LiveVoiceBargeInFilter.isLikelyAssistantEcho(userText: user, assistantSpoken: assistant))
            #expect(!LiveVoiceBargeInFilter.shouldTriggerBargeIn(userPartial: user, assistantSpoken: assistant, playbackActive: true))
        }
    }

    @Test("真实追问与单字停播放行，多字停播只比较最近八十字")
    func liveEchoFollowUps() {
        let assistant = "上海今天气温22°C，多云转晴"
        for user in ["去上海", "明天呢", "那明天上海天气怎么样", "北京明天多少度", "停", "停一下，查一下北京天气", "Yes", "明天去北京"] {
            #expect(!LiveVoiceBargeInFilter.isLikelyAssistantEcho(userText: user, assistantSpoken: assistant))
            #expect(LiveVoiceBargeInFilter.shouldTriggerBargeIn(userPartial: user, assistantSpoken: assistant, playbackActive: true))
        }
        #expect(!LiveVoiceBargeInFilter.isLikelyAssistantEcho(userText: "停", assistantSpoken: "雨停了"))
        #expect(!LiveVoiceBargeInFilter.isLikelyAssistantEcho(userText: "多云转晴，停", assistantSpoken: assistant))
        #expect(LiveVoiceBargeInFilter.isLikelyAssistantEcho(userText: "停一下", assistantSpoken: "请停一下"))
        let old = "停一下" + String(repeating: "雨", count: 80)
        #expect(!LiveVoiceBargeInFilter.isLikelyAssistantEcho(userText: "停一下", assistantSpoken: old))
    }

    @Test("插话与最终回声判断一致，保留地名追问和有效停播口令")
    func liveEchoBargeInRegressions() {
        let chunk = "多云转晴" + String(repeating: "雨", count: 216)
        for (user, assistant, echo) in [
            ("去上海", "今天上海多云", false),
            ("我太棒", "哇，太棒了！", true),
            ("北京明天天气", "上海明天天气晴朗", false),
            ("停一下，上海明天天气怎么样", "我来帮你查一下上海明天的天气", false),
            ("查南京天气", "查北京天气", false),
            ("去南京旅游", "去北京旅游", false),
            ("去餐停", "去餐厅", true),
            ("去餐停", "去餐厅" + String(repeating: "雨", count: 401), true),
            ("今天是晴天，停", "今天是晴天", false),
            ("气温22摄氏度", "气温22℃", true),
            ("多云转晴", chunk, true),
            ("多云转清", chunk, true),
            ("停一下", "停一下" + String(repeating: "雨", count: 81), false),
            ("天气，停。", "今天上海天气不错", false),
        ] {
            #expect(LiveVoiceBargeInFilter.isLikelyAssistantEcho(userText: user, assistantSpoken: assistant) == echo)
            #expect(LiveVoiceBargeInFilter.shouldTriggerBargeIn(
                userPartial: user, assistantSpoken: assistant, playbackActive: true
            ) == !echo)
        }
    }

    @Test("播放中缺少参考时只接受明确打断口令")
    func liveEchoEmptyReference() {
        for user in ["明天去北京", "你好", "Yes"] {
            #expect(!LiveVoiceBargeInFilter.shouldTriggerBargeIn(userPartial: user, assistantSpoken: "", playbackActive: true))
            #expect(LiveVoiceBargeInFilter.shouldTriggerBargeIn(userPartial: user, assistantSpoken: ""))
        }
        for user in ["停", "等一下"] {
            #expect(LiveVoiceBargeInFilter.shouldTriggerBargeIn(userPartial: user, assistantSpoken: "", playbackActive: true))
        }
    }
}
