# DSHarness Go iOS v1.3.2 架构安全、功能达标与性能整改规格文档

> **基线提交**：`ef62d61a60819dc60286a38f084eb5481f694792`（`v1.3.1` / Build `10301`）  
> **目标版本**：iOS `v1.3.2`（Build `10302`）+ 文档与官网同步  
> **范围边界**：聚焦 `iosApp/`、仓库文档与官网静态页；**不改动** Android 业务源码（`app/src/main/`），仅删除 0 字节空测试文件 `OpenAiStreamingTest.kt`。

---

## §0 执行原则与反过度设计红线（Hard Guardrails）

任何接手本文档的执行者**必须严格遵守**以下约束，违反任一条均视为不合格改动：

1. **最小改动原则（Minimal Surgical Diff）**：只修改本文档明确列出的缺陷与项点。不做顺手重构、不调整无关代码格式、不重命名无关符号、不为一次性调用点引入新协议/工厂/通用框架。
2. **禁止过度防御性编程（No Defensive Bloat）**：
   - 不要为了“看起来稳健”而在无关代码里堆叠冗余判空、无意义的 `try?` 吞错、或重复校验。
   - 该暴露给用户的错误（如保存相册被拒、桌面端 RPC 失败、WeatherKit 未签名鉴权失败）必须如实报错或温和提示，**禁止静默吞错或假报成功**。
3. **明文禁止的大改动（Explicitly Forbidden）**：
   - ❌ **禁止**拆分 `AppStore`（7,261 行）为多个 Store / Manager / Coordinator 或引入新状态框架。
   - ❌ **禁止**用 C/C++ 无锁环形缓冲器（SPSC）重写 CoreAudio `installTap` 或替换 `AVAudioEngine`。
   - ❌ **禁止**拆分 `ChatFollowUpAdvisor.swift` 为多个文件。
   - ❌ **禁止**新增本文档未要求的插件新能力（如实现 `bubbles`/`scan`/`drift` 壁纸动效、视频/Web 壁纸、或把 `glassPreset` 接入全量 143 处视图）。
   - ❌ **禁止**修改 `app/src/main/` 下的任何 Android 业务代码。
   - ❌ **禁止**把大体积 `.xcframework` 二进制或 `.ipa` 安装包提交到 Git 仓库。
4. **保持现有功能与界面（Zero UI / Feature Regression）**：
   - 不改动 Liquid Glass 整体视觉风格、配色、间距、圆角、导航与交互布局（仅做本文档明确要求的诚实化文案/去除死开关/补导出按钮等极小变更）。
   - 当开发者本机通过 `build_native_voice_ios.sh` 编译出 `iosApp/Frameworks/*.xcframework` 并重新生成工程后，真机上的 **OmniVoice Metal / Sherpa-ONNX Kokoro / ZipVoice / SenseVoice** 功能与界面必须 100% 保持原样并可用。

---

## §1 Batch 1 — P0 构建、发布配置、本地测试与端侧语音诚实化

### P0-1. 删除全部线上 GitHub Actions 与 Android 空测试文件
- **原因**：仓库无线上 GitHub Actions 额度，所有构建与测试统一在本地执行；Android 存在 0 字节空测试文件。
- **改动**：
  1. 删除以下 3 个线上 workflow 文件：
     - `.github/workflows/ios.yml`
     - `.github/workflows/android.yml`
     - `.github/workflows/pages.yml`
  2. 删除 0 字节空文件：
     - `app/src/test/java/io/github/hakunm/deepseekharness/local/OpenAiStreamingTest.kt`
- **维护者手动配置提醒（非代码）**：删除 `.github/workflows/pages.yml` 后，如需继续托管 `dsharnessgo.top`，请在 GitHub 仓库 `Settings → Pages` 将 Source 切为 `Deploy from a branch`（`main` 分支 `/ (root)`），仓库根目录已包含 `index.html`、`CNAME` 与 `assets/`，零 Actions 额度即可自动发布。

### P0-2. 工程配置重构：`AppStore` 独立配置、`DSHarnessGo.entitlements`、无框架可编译与构建脚本修复
- **涉及文件**：
  - 新增 `iosApp/App/DSHarnessGo.entitlements`
  - `iosApp/scripts/generate_xcodeproj.py`
  - `iosApp/DSHarnessGo.xcodeproj/project.pbxproj`
  - `iosApp/App/Info.plist`
  - `iosApp/Sources/DSHarnessCore/Network/AppUpdateChecker.swift`
  - `iosApp/Sources/DSHarnessCore/Plugins/GoPluginSchema.swift`
  - `iosApp/scripts/build_native_voice_ios.sh`
- **具体改动**：
  1. **新建 `iosApp/App/DSHarnessGo.entitlements`**：声明 WeatherKit 权限：
     ```xml
     <?xml version="1.0" encoding="UTF-8"?>
     <!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
     <plist version="1.0">
     <dict>
         <key>com.apple.developer.weatherkit</key>
         <true/>
     </dict>
     </plist>
     ```
  2. **修改 `iosApp/scripts/generate_xcodeproj.py`**：
     - 保留 `Debug` 和 `Release`（`Release` **不定义** `APPSTORE` 宏，专供本地打 GitHub 未签名 IPA，保留软件内检查更新）。
     - 在 Project 与 `DSHarnessGo` / `DSHarnessGoTests` / `DSHarnessGoUITests` 均新增 **`AppStore`** `XCBuildConfiguration`（继承 `Release` 全部编译选项，并在 `DSHarnessGo` 的 `AppStore` 配置中设置 `SWIFT_ACTIVE_COMPILATION_CONDITIONS = "APPSTORE $(inherited)";`），供本地打 App Store / TestFlight Archive（自动禁用 GitHub 自更新以满足审核条款 2.5.2）。
     - 在 `DSHarnessGo` 的 `Debug` / `Release` / `AppStore` 配置中添加 `CODE_SIGN_ENTITLEMENTS = App/DSHarnessGo.entitlements;`，并把 `App/DSHarnessGo.entitlements` 加入 Xcode 文件引用组。
     - 版本号升级：`MARKETING_VERSION = 1.3.2`、`CURRENT_PROJECT_VERSION = 10302`。同步更新：
       - `iosApp/App/Info.plist`：`CFBundleShortVersionString = 1.3.2`，`CFBundleVersion = 10302`
       - `AppUpdateChecker.swift:41`：默认 `currentVersion: String = "1.3.2"`
       - `GoPluginSchema.swift:208`：`GoPluginCodec.currentAppVersion = 10302`
     - **关键**：保持现有的“检测到本地 `iosApp/Frameworks/*.xcframework` 自动链接、不存在时跳过”逻辑，并在**没有** `iosApp/Frameworks/` 的干净工作区下执行 `python3 iosApp/scripts/generate_xcodeproj.py` 重新生成并提交 `project.pbxproj`，确保任何人克隆仓库直接打开 Xcode（Simulator 或 Device）均可零报错编译通过。
  3. **修复 `iosApp/scripts/build_native_voice_ios.sh`**：
     - 第 8 行：移除作者本机硬编码 `/Users/u35/Library/Android/sdk/cmake/3.31.6/bin`，改为 `export PATH="/opt/homebrew/bin:/usr/local/bin:$PATH"`，并在找不到 `cmake` 时打印清晰提示退出。
     - 第 159 行：为 `https://github.com/ServeurpersoCom/omnivoice.cpp.git` 锁定一个已验证兼容当前 `omnivoice.h` C API 的具体 commit SHA（如 `OMNIVOICE_COMMIT="..."` 并 `git checkout "$OMNIVOICE_COMMIT"`），避免上游主干 ABI 变更直接打断编译。
- **维护者手动配置提醒（非代码）**：需在 Apple Developer Portal → Certificates, Identifiers & Profiles → Identifiers → `top.dsharnessgo.ios` 勾选 **WeatherKit** 能力（Capabilities + App Services）。

### P0-3. 端侧神经语音编译期真实能力开关（绝不让空壳 SenseVoice 破坏打断）
- **涉及文件**：
  - `iosApp/App/Views/OnDeviceVoiceEngine.swift:8-13, 683, 920, 1022, 1185, 1445`
  - `iosApp/App/State/AppStore+Voice.swift:104-161`
  - `iosApp/App/Views/MultimodalSettingsView.swift:939-1035`
- **具体改动**：
  1. 在 `OnDeviceVoiceEngine` 上暴露两个编译期静态常量：
     ```swift
     static var isSherpaOnnxRuntimeAvailable: Bool {
         #if canImport(SherpaOnnxC)
         true
         #else
         false
         #endif
     }
     static var isOmniVoiceRuntimeAvailable: Bool {
         #if canImport(OmniVoice)
         true
         #else
         false
         #endif
     }
     ```
  2. 在 `AppStore+Voice.swift`：
     - `resolvedSenseVoiceModelDir`（约 L158）：当 `!OnDeviceVoiceEngine.isSherpaOnnxRuntimeAvailable` 时**必须返回 `nil`**，彻底杜绝无框架构建下 SenseVoice 返回 `nil` 被误判为回声、永久破坏 100% 语音打断（Barge-in）的问题。
     - `isExpressiveTTSReady`（约 L104）：对 `.onDeviceKokoro` / `.onDeviceZipVoice` 校验 `isSherpaOnnxRuntimeAvailable`，对 `.onDeviceOmniVoice` 校验 `isOmniVoiceRuntimeAvailable`。
  3. 在 `MultimodalSettingsView.swift`（约 L939-1035）：
     - 若某引擎对应原生运行时可用（真机已链接框架）：**100% 保持现有界面和行为不变**。
     - 若对应运行时未链接（如模拟器或未运行 `build_native_voice_ios.sh` 的源码构建）：不显示误导性的绿色「使用中」徽章，在卡片内显示一行简明提示（如“当前构建未链接原生语音框架，请先运行 `build_native_voice_ios.sh` 后重编译”）。

---

## §2 Batch 2 — P0 安全与数据保护加固

### P0-4. 修复 TLS 证书固定（Pinning）绕过与路径注入
- **涉及文件**：
  - `iosApp/Sources/DSHarnessCore/Network/DesktopGatewayClient.swift:15-73, 165, 198, 667, 697, 963-965`
  - `iosApp/Sources/DSHarnessCore/Network/PinnedEventWebSocket.swift:31-51, 92-121`
  - `iosApp/Sources/DSHarnessCore/Network/AccountClient.swift:747, 769`
- **具体改动**：
  1. **`DesktopGatewayTLSDelegate`（`DesktopGatewayClient.swift:15-73`）**：
     - 区分“未配置 Pinning”与“配置了 Pinning 但校验失败”。若传入了 `caBase64` 但 Base64 解码失败或 SHA-256 与 `expectedInstanceHex` 不一致，标记为无效并 **fail closed**（绝不静默将 `pinnedCADER` 置 `nil` 后回退）。
     - **删除第 72 行**的 `completionHandler(.performDefaultHandling, nil)`！当配置了 `expectedInstanceHex` / `caBase64` 而未匹配时，必须调用 `completionHandler(.cancelAuthenticationChallenge, nil)`。
     - 当只有 `expectedInstanceHex`（无 `caBase64`）时，在 `DesktopGatewayClient.swift:57-69` 和 `PinnedEventWebSocket.swift:107-113` 中，**严禁**仅凭 `chain.contains(sha256 == expectedHex)` 就放行！必须将匹配到的证书作为唯一锚点（`SecTrustSetAnchorCertificates(trust, [matchedCert] as CFArray)` + `SecTrustSetAnchorCertificatesOnly(trust, true)`）并调用 `SecTrustEvaluateWithError(trust, &evalErr)` 验证签名链与有效期通过后才允许连接。
  2. **`PinnedEventWebSocket.buildUpgradeRequest`（`L31-51`）**：对 `path`、`hostHeader`、`origin`、`cookie` 剔除 `\r` 和 `\n`，防止 CRLF 头注入。
  3. **`encodeSegment`（`DesktopGatewayClient.swift:963-965`）与 `AccountClient.swift:747, 769`**：使用 `.urlPathAllowed.subtracting(CharacterSet(charactersIn: "/"))` 编码路径段，并对 `computerId` 做相同编码。

### P0-5. 消除 Release 明文后门、SSRF、生产语音明文日志与明文密钥框
- **涉及文件**：
  - `iosApp/App/State/AppStore+Voice.swift:61-90, 108-110`
  - `iosApp/Sources/DSHarnessCore/Network/ExpressiveTTSClient.swift:95, 206-213, 223, 479, 499, 517-534`
  - `iosApp/Sources/DSHarnessCore/Tools/LocalToolEngine.swift:454-470`
  - `iosApp/App/State/AppStore+LocalModelsAndMedia.swift:373-439`
  - `iosApp/App/Views/NativeVoiceRecorder.swift:1432, 1959, 1994`
  - `iosApp/App/Views/OnDeviceVoiceEngine.swift:397, 409`
  - `iosApp/App/Views/MultimodalSettingsView.swift:198`
  - `iosApp/App/Views/DeliveredFileViewer.swift:992`
- **具体改动**：
  1. **`applyPendingVoiceBootstrapIfNeeded`（`AppStore+Voice.swift:61-90`）**：整体用 `#if DEBUG ... #endif` 包裹（Release/AppStore 彻底禁用），且用 `defer { try? FileManager.default.removeItem(at: fileURL) }` 确保即使 JSON 解码失败也会删除明文密钥文件。
  2. **`ExpressiveTTSClient.swift`**：
     - `L206-211`（MiniMax `audio_url`）：校验 `dlURL.scheme?.lowercased() == "https"` 且 HTTP 状态码在 `200..<300`；校验返回的 `Content-Type` 不为 `text/html` / `application/json`（或校验常见音频魔数 `RIFF` / `ID3` / `0xFF 0xFB` / `0xFF 0xF3` / `fLaC` / `OggS`），避免把错误 JSON/HTML 当音频播放卡死。同理在 `L479`、`L499` 做轻量内容检查。
     - `L95, L223` 及 `AppStore+Voice.swift:108-110`：将脆弱的 `.contains("10.")` / `.contains("localhost")` / `!base.contains("fish.audio")` 改为解析 `URL(string:)?.host?.lowercased()` 做精确主机判断。
     - `L517-534`（`buildMultipartBody`）：过滤 `name`、`fileName`、`mimeType` 中的 `\r`、`\n`、`"`, 防止 multipart 头注入。
     - `L305`（Fish `/model` 注册）：若 `customBaseURL` 末尾带 `/v1`，拼 `/model` 前先规范化去掉重复 `/v1`，避免 404 退化为每句重传 614 KB WAV。
  3. **`LocalToolEngine.swift:454-470`（`http_get` 防 SSRF）**：
     - 校验目标 URL（及重定向目标，通过自定义 `URLSessionTaskDelegate.willPerformHTTPRedirection`）的 `host`：拦截本机回环（`localhost`、`127.0.0.0/8`、`0.0.0.0`、`::1`、`::`）及链路本地/云元数据地址（`169.254.0.0/16`、`fe80::/10`），**放行公网与局域网 RFC1918 地址（`192.168.x.x`、`10.x.x.x`、`172.16-31.x.x`）**。
     - 使用 `URLSession.bytes(for:)` 流式读取并在达到 `512 * 1024` 字节时立即停止，防止大响应 OOM。
  4. **`AppStore+LocalModelsAndMedia.swift:373-439`（`persistMarkdownImagesToWorkspace`）**：
     - 当当前会话/调用处于 `.readOnly` 权限模式时，跳过对远端 `http(s)://` 图片的自动拉取（防 ReadOnly 外联）。
     - 对远端图片 URL 同样拦截回环/元数据地址，限制下载上限为 `15 MB`，校验 HTTP `200..<300` 及响应为图片（`Content-Type` 含 `image/` 或合法图片魔数）。
  5. **日志与明文输入**：
     - `NativeVoiceRecorder.swift:1432, 1959, 1994` 与 `OnDeviceVoiceEngine.swift:397, 409` 的用户原话 `print(...)` 全部加上 `#if DEBUG ... #endif`。
     - `MultimodalSettingsView.swift:198` 的独立自定义多模态 API Key 改为 `SecureField`。
     - `DeliveredFileViewer.swift:992`（`InAppBrowserView.navigateToAddress`）：仅允许 `http` / `https` 协议，拒绝 `file://`、`javascript:` 等。

### P0-6. Keychain 凭据防复活、备份排除与私密文件移出 `Documents/`
- **涉及文件**：
  - `iosApp/Sources/DSHarnessCore/Network/KeychainStore.swift:76-189`
  - `iosApp/App/State/AppStore+Workspace.swift:72-77`
  - `iosApp/App/State/AppStore+Voice.swift`（`dsh-voices` 目录定位处）
  - `iosApp/App/State/AppStore+LocalModelsAndMedia.swift:340`（`.generated-cache` 目录定位处）
- **具体改动**：
  1. **`KeychainStore.swift`**：
     - `delete(account:)`（L103-118）：同时删除 `service` 与 `Self.legacyService` 的 Keychain 项和沙盒回退项，彻底解决删除/注销后凭据从旧服务名复活。
     - `saveSandbox` / `removeSandbox`（L167-189）：保持 `lock` 覆盖整个 `read → modify → writeSandboxMap` 临界区（避免并发覆写），且仅在写盘成功后更新 `memoryCache`。
     - `writeSandboxMap`（L157-164）：给 `DSHarnessGoSecrets` 目录及文件设置 `URLResourceValues.isExcludedFromBackup = true`。
  2. **保留 `Info.plist` 的 `UIFileSharingEnabled = true`**，同时保护私密数据与合规：
     - `AppStore+Workspace.swift:72-77`：`localModelsDirectoryURL()`（`Documents/DSHLocalModels`）创建后立即设置 `isExcludedFromBackup = true`（符合 App Store 2.23）。
     - 将语音克隆参考音频目录 `dsh-voices` 和 `.generated-cache` 迁移至 `Application Support/DSHarnessGo/` 并设 `isExcludedFromBackup = true`；首次访问目录时若发现旧 `Documents/` 路径下仍有历史文件，做一次轻量 `moveItem` 迁移，不丢失用户已有克隆音色和图片缓存。

### P0-7. 修复账号令牌单调版本号逻辑反转与刷新竞态
- **涉及文件**：
  - `iosApp/App/State/AppStore+Account.swift:46-63, 115-167, 599-604, 658-675`
  - `iosApp/Sources/DSHarnessCore/Network/AccountClient.swift:791-805, 833-835`
- **具体改动**：
  1. **`AppStore+Account.swift:46-63`**：将第 51 行错误条件 `if incomingLooksUnrotated || cred.accessToken != current.accessToken` 改为**仅当 `incomingLooksUnrotated` 为真时**才跳过覆盖令牌（只合并 `user` 资料）；若并发请求本身确实完成了新一轮令牌轮换（`!incomingLooksUnrotated`，即 `cred` 的 token 不同于其发起时的 `sourceTokens`），必须接受更新后的 V3 令牌并递增 `accountTokenVersion`。
  2. **`AccountClient.swift:833-835`**：`inFlightRefresh` 存 `(id: UUID, task: Task<...>)`，`defer` 中仅当 `inFlightRefresh[key]?.id == myId` 时才移除，防止旧请求清除重登后的新刷新任务。
  3. **`AccountClient.swift:791-805` 与 `AppStore+Account.swift:658-675`（`deleteAccount`）**：接收 `authedSend` 返回的 `updatedCredential`，若期间发生过 401 刷新，即使注销失败也先把轮换后的新凭据回写到 `AppStore`/Keychain；收到明确认证拒绝时调用 `expireAccountSession`。
  4. **`AppStore+Account.swift:115-167`（`loginAccount` / `registerAccount`）**：在 `accountClient.login` / `register` 成功返回后，再清理旧账号的桌面连接与缓存，避免输错密码把原在线会话误断开。
  5. **`AppStore+Account.swift:599-604`**：除匹配 `.httpError(401/403, _)` 外，同时匹配 `DesktopGatewayError.unauthorized`，修复局域网 401 自动断连死代码。

### P0-8. 修复 `LocalToolEngine` 沙盒软链越狱与终端 JSON 注入
- **涉及文件**：
  - `iosApp/Sources/DSHarnessCore/Tools/LocalToolEngine.swift:189-203, 391-416, 646, 673-738`
- **具体改动**：
  1. **`resolveCanonicalURL` / `resolveSafePath`（L189-203）**：在目标路径本身为符号链接（含目标尚不存在的悬空符号链接）时，通过 `FileManager.default.destinationOfSymbolicLink(atPath:)` 解析最终目标并校验其仍在 `workspaceRoot` 内，否则拒绝访问；终端 `touch`（L715）改用 `.atomic` 写入（先创建空文件或安全写入，绝不沿悬空软链写到沙盒外）。
  2. **`search_files`（L391-416）与 `find`（L682-699）**：枚举目录时对每个符号链接条目校验 `resolvingSymlinksInPath()` 仍在 `workspaceRoot` 内，越界条目直接跳过。
  3. **`runTerminalCommand`（L646, L673, L678, L732）**：
     - 用轻量引号感知分词函数替代 `split(separator: " ", maxSplits: 2)`，正确处理带空格和引号的文件名（如 `cat "my file.txt"`）。
     - `ls`/`cat`/`rm` 构造参数 JSON 改用 `JSONSerialization.data(withJSONObject: ["path": target])`，彻底消除文件名含 `"` 或 `\` 导致的 JSON 注入。

---

## §3 Batch 3 — P0/P1 防崩溃/OOM 与核心功能达标

### P0-9. 防崩溃与防 OOM 边界保护（LaTeX / ZIP / 交付查看器）
- **涉及文件**：
  - `iosApp/Sources/DSHarnessCore/Markdown/LaTeXMathEngine.swift:1857-2530`
  - `iosApp/App/Views/MathFormulaView.swift:32-78, 198-960`
  - `iosApp/Sources/DSHarnessCore/Tools/OfficeDocumentKit.swift:198-277`
  - `iosApp/App/Views/DeliveredFileViewer.swift:58-63, 100-115, 206, 782, 801-828`
- **具体改动**：
  1. **LaTeX 递归深度上限**：在 `LaTeXMathParser.Parser` 与 `NativeMathTypesetter.LayoutContext.layout(...)` 中增加 `depth: Int = 0` 参数，超过 `maxDepth = 48` 直接返回纯文本回退节点，杜绝深层嵌套 `{{{{...` 或 `\frac` 导致主线程栈溢出崩溃。
  2. **LaTeX 位图尺寸上限与流式缓存保护**：`NativeMathTypesetter.render`（`MathFormulaView.swift:54-78`）限制最终渲染像素不超过 `4096 × 2048 px`（超限时等比缩放 scale，防超大矩阵申请 >1 GB CGContext 触发 Jetsam 闪退）；当 `allowUnclosedTrailing == true`（流式未闭合公式）时**不写入**长期 `NSCache`，避免刷掉已完成的公式缓存。
  3. **`MiniZipReader` 防 ZIP 炸弹（`OfficeDocumentKit.swift:198-277`）**：增加 `maxEntries = 2048`、`maxTotalDecompressedBytes = 64 * 1024 * 1024`（64 MB）硬上限，并拒绝含 `..` 或以 `/` 开头的异常 `entryName`。
  4. **`DeliveredFileViewer.swift`**：
     - `L58-63, L206`：`textContent` 仅对文本类 `DeliveredFileKind`（`.markdown`, `.code`, `.text`, `.html`, `.svg`, `.csv`, `.json`）在 `.task` 中异步读取（并设合理大小上限如 2 MB），**绝不在 `body`/Toolbar 对视频/PDF/图片/压缩包同步执行 `String(contentsOf:)`**。
     - `L782, L801-828`（`parseZipEntryNames`）：改为 `.task` 异步从 EOCD 解析（直接复用或参照 `MiniZipReader` 的中央目录读取），消除主线程线性扫描与假条目。
     - `L100-115`（Office 加载）：当 `Data(contentsOf: url)` 失败或解析返回 `nil` 时，设置明确的错误状态展示友好失败提示，不再永远卡在 `ProgressView("正在解析办公文档…")`。

### P1-1. `ConversationDiskStore`、`SafeFileImporter` 与断点下载边界修复
- **涉及文件**：
  - `iosApp/Sources/DSHarnessCore/Persistence/ConversationDiskStore.swift:109-112, 271-294, 551-563, 613-623`
  - `iosApp/App/State/AppStore.swift:955-971`
  - `iosApp/Sources/DSHarnessCore/Persistence/SafeFileImporter.swift:210`
  - `iosApp/Sources/DSHarnessCore/Network/ResumableChunkedFileDownloader.swift:62-66, 160, 252-270`
  - `iosApp/App/State/AppStore+LocalModelsAndMedia.swift:109-125`
- **具体改动**：
  1. `ConversationDiskStore.fileURL(for:)`：若 `conversationId` 全为 `[A-Za-z0-9-_]` 保持原 `conv-<id>.json`（100% 兼容历史文件）；若含其他需替换字符，在末尾追加 8 位确定性 SHA-256 哈希，杜绝 `a/b` 与 `a:b` 同名覆盖。
  2. `ConversationDiskStore.loadAllLocked` Step 1 & Step 2：加载索引与孤儿扫描均跳过 `knownDeleted.contains(conv.id)`，杜绝文件删失败后重启复活；当没有遗留 `UserDefaults` 待迁移数据时，不再无限累积 `deletedIds` / `migratedLegacyIds`（仅在仍有未清除的旧版快照时维护墓碑）。
  3. `AppStore.hydrateConversationIfNeeded`（`AppStore.swift:955-971`）：若未水合会话因刚发消息已有内存新消息，则将磁盘读出的 `loaded.messages` 按消息 ID 去重后**前置合并**，绝不丢弃磁盘历史。
  4. `SafeFileImporter.swift:210`：获取预期文件大小前先 `sourceURL.resolvingSymlinksInPath()`，修复软链源文件导入 100% 报字节数不一致的 Bug。
  5. `ResumableChunkedFileDownloader.swift`：仅接受 HTTP `200` 和 `206`（拒绝 `201..205`）；关闭文件前 `try? handle.synchronize()`；`AppStore+LocalModelsAndMedia.swift:109-125` 在候选镜像切换（换到下一个 `url`）前先删除旧镜像残留的 `.part`，避免 ModelScope `master` 与 HF 固定 commit 拼出损坏权重。

### P1-2. Anthropic 多工具协议与重复 `[DONE]` 修复
- **涉及文件**：`iosApp/Sources/DSHarnessCore/Network/OpenAIChatClient.swift:183-186, 395-450, 617-633, 739-754`
- **具体改动**：
  1. 将相邻的 `.toolResult` 轮次合并进**同一条** `["role": "user", "content": [ ... ]]` 消息中，修复 Anthropic 并行调用多工具时必报 HTTP 400 的问题。
  2. 当 `fastBoost == true` 且 `effort` 为 `.high` / `.xhigh` 时，确保 `max_tokens > budget_tokens`（例如 `max(maxTokens, budget + 2048)`），避免触发 Anthropic 400 回退关闭思考。
  3. `parseAnthropicLine` 处理 `message_delta` 时保留已知的 `inputTokens`，不拿 `output_tokens` 覆盖 `totalTokens`。
  4. 在 `[DONE]` / `message_stop` 发出完成事件后立即清空 `openAIToolAccum` / `anthropicToolAccum`，避免循环结束后的兜底 flush 重复发出第二次 `isDone` 与 `toolCalls`。

### P1-3. `OfficeDocumentKit` 与 Microsoft Office 兼容性修复
- **涉及文件**：
  - `iosApp/Sources/DSHarnessCore/Tools/OfficeDocumentKit.swift:513-515, 762-772, 945, 958, 966-978, 1049-1055, 1122-1126, 1145-1150, 1211-1215, 1586, 1886-1893`
  - `iosApp/Sources/DSHarnessCore/Tools/LocalToolEngine.swift:562-637`
- **具体改动**：
  1. **`.pptx` 备注合规**：当任一页包含 `notes` 时，补齐 `ppt/notesMasters/notesMaster1.xml`、`ppt/notesMasters/_rels/notesMaster1.xml.rels`、`[Content_Types].xml` 对应 Override、`presentation.xml` 的 `<p:notesMasterIdLst>` 及每页 `notesSlideN.xml.rels` 指向 `notesMaster1.xml` 的关系；在 `<a:bodyPr>` 添加 `<a:normAutofit/>`，并将多行文本按 `\n` 拆分为多个 `<a:p>`。
  2. **`.xlsx` 合规**：`sanitizeExcelSheetName` 去除首尾单引号 `'` 并做大小写不敏感去重（超 31 字符截断后仍保证唯一）；`isStrictNumber` 改用严格十进制正则 `^-?(?:0|[1-9]\d*)(?:\.\d+)?(?:[eE][+-]?\d+)?$`（拒绝 `-0x10`、`+123`、`nan`、`inf`）；给换行样式 `xf` 补上 `applyAlignment="1"`。
  3. **`.docx` 代码块**：代码行之间输出 `<w:br/>`（或分行 `<w:p>`），避免 Word 折叠成单行。
  4. **解析器**：`xmlUnescape` 将 `&amp;` 放到**最后**替换，并支持十进制/十六进制数字实体（`&#10;`、`&#x2019;` 等）；规范化 worksheet 相对路径（处理 `../`、`./`）；删除 `LocalToolEngine.swift:562-637` 未使用的重复函数 `extractOpenXMLText`。

### P1-4. 公式附件全生命周期与 LaTeX 解析器 Bug 修复
- **涉及文件**：
  - `iosApp/App/State/AppStore+Chat.swift:508-525`
  - `iosApp/App/Views/Chat/ChatChromeAndComposer.swift:1174-1178`
  - `iosApp/App/State/AppStore.swift:641-656`
  - `iosApp/Sources/DSHarnessCore/Markdown/LaTeXMathEngine.swift:331-346, 563-590, 1094-1105, 1480-1490, 1869-1894, 2083-2092`
- **具体改动**：
  1. `regenerateLastResponse()`：本地模式补传 `formulasOverride: lastUser.attachedFormulas`，桌面模式补传公式与附件。
  2. 队列「插话」（`ChatChromeAndComposer.swift:1174-1178`）透传 `item.attachedFormulas` 与 `item.attachments`。
  3. `cancelEditingMessage()`：编辑前快照并还原原草稿的 `attachments` 和 `attachedFormulas`，不只还原纯文本。
  4. `LaTeXMathEngine.swift`：
     - `L331-346`（`extractFormulaAttachment`）：对 `\[...\]` 和 `\(...\)` 同样检查内部不含同类结束符（与 `$$...$$` 一致），避免 `"\(a\) plus \(b\)"` 被合并破坏。
     - `L563-590`（`popTrailingMathPrefix`）：遇到常见 1–3 字母英文停用词（`is`/`the`/`for`/`let`/`of`/`in`/`to`/`and`/`or`/`with`/`are`/`was`/`has` 等）立即停止回溯，不把普通英文吞进斜体公式。
     - `L1094-1105` & `L1480-1490`：当单行包含多个 `$$...$$`（如 `$$a$$ + $$b$$`）或 `$$...$$` 后有同行正文时，按行内多段解析而非误合并为单一 `.mathBlock`。
     - `L1869-1894`：区分 `\atop` 与 `\choose`，`\atop` 不加圆括号。
     - `L2083-2092`：`\left` 的 `stopTokens` 补充 `"&"`、`"\\\\"`、`"end"`，防止矩阵内未闭合 `\left(` 吞掉整个矩阵。

### P1-5. 全面切换至 Apple WeatherKit + MapKit 原生卡片，修复东亚坐标偏移（Q5 B + Q11 B）
- **涉及文件**：
  - `iosApp/Sources/DSHarnessCore/Models/LiveWeatherService.swift`
  - `iosApp/Sources/DSHarnessCore/Models/ChatModels.swift`
  - `iosApp/App/Views/LiveVoiceExperienceView.swift:31, 698`
  - `iosApp/Sources/DSHarnessCore/Models/LivePlaceModels.swift:128-137, 185-223`
  - `iosApp/App/Views/LivePlaceCardSupport.swift:322, 434, 484-499, 595-625, 851, 883-1005, 1094-1100, 1255`
- **具体改动**：
  1. **天气彻底切换为 Apple WeatherKit（删除 Open-Meteo 与 `ipwho.is`）**：
     - 在 `iosApp` 中接入 `import WeatherKit` 与 `CoreLocation.CLGeocoder`（注意：`DSHarnessCore` 仍需支持 `macOS 15` 跑 `swift test`，因此可保持纯模型与检测器 `LiveWeatherCard` / `LiveWeatherQueryDetector` 在 `DSHarnessCore`，把依赖 `WeatherKit` 的获取器放在 `#if canImport(WeatherKit)` 下或 `App/` 层调用）。
     - **彻底删除** `api.open-meteo.com`、`geocoding-api.open-meteo.com` 和 `ipwho.is` 的请求代码。
     - 使用 `WeatherService.shared.weather(for: location, including: .current, .hourly, .daily)` 获取天气：
       - `dayOffset == 0`（今天）：读取 `.current` + 当天 `daily[0]` + 未来小时列表。
       - `dayOffset == 1`（明天）：**完全从 `daily[1]` 与明天的 `hourly` 切片取值**（温度、天气描述、图标均对应明天，绝不混用今天的实时温度）。
       - 星期几格式化严格使用目标城市的 `CLPlacemark.timeZone`（不用本机时区）。
     - 按 Apple WeatherKit 协议在天气卡片底部展示 `WeatherService.shared.attribution`（` Weather` 标识 + 法律声明链接）。
     - 将 `weatherCard: LiveWeatherCard?` 持久化为 `ChatMessage` 的可选 `Codable` 字段，退出实时语音后消息里的天气卡片不再丢失。
     - 若在未签名 IPA 或未配置 WeatherKit 签名的构建中 `WeatherService` 抛出鉴权错误，直接返回清晰温和提示（“当前安装包未启用 Apple WeatherKit 签名权限，暂无法获取天气”），不崩溃、不静默返回空卡片。
     - 收紧 `LiveWeatherQueryDetector`：排除含“发烧/体温/CPU/GPU/显卡/沸点/熔点/水温/烤箱/空调设定”等非气象语境的误触发。
  2. **地点与地图卡片彻底合规化并修复东亚坐标偏移**：
     - **删除** `LivePlaceCardSupport.swift` 的 Tier 4 `fetchDirectMapTileThumbnail`（彻底移除未授权高德私有瓦片 `webrd01.is.autonavi.com` 与 OSM 抓取），保留 `MKLookAroundSnapshotter`（Tier 2）→ `MKMapSnapshotter`（Tier 3，超时从 `2.8s` 放宽至 `5.0s`）→ 矢量兜底卡（Tier 5）；同时删除 `ipwho.is` / `ipapi.co` 依赖（无定位权限时提示开启定位或按查询地名 `CLGeocoder` 解析）。
     - **精准判断中国大陆 GCJ-02**：优先使用 `MKMapItem.placemark.isoCountryCode == "CN"`（并显式排除香港 `HK`、澳门 `MO`、台湾 `TW`、韩国 `KR`、日本 `JP`）；更新 `isLikelyMainlandChina` 兜底函数排除港澳韩日边界，彻底修复香港/澳门/首尔/釜山/济州/九州/冲绳约 500 米坐标偏移及香港 Look Around 被误禁用的问题。
     - 当 `isChinaGCJ02 == true` 时跳过 Wikipedia REST 缩略图请求（省去每次 3.2 秒无效超时）；非中国大陆请求补上合规 `User-Agent`；对商户官网 `og:image` 仅允许 `https://`（或直接跳过不主动抓取陌生商户站）。
     - 用 `URLComponents` / `URLQueryItem` 重写 `LivePlaceModels.swift:185-223` 全部 5 个地图深链（腾讯地图 `marker` 参数额外转义 `;`），Apple Maps 兜底链接由 `http://` 改为 `https://`。
     - `LivePlaceCardSupport.swift:1255` 直接读取 `@State installedMapApps`，不再在 SwiftUI `body` 中每张卡片重复调用 4 次 `canOpenURL`。

### P1-6. 实时语音音频会话稳定性与多模态接口修复
- **涉及文件**：
  - `iosApp/App/Views/MultimodalSettingsView.swift:1815`
  - `iosApp/App/Views/NativeVoiceRecorder.swift:701-718, 1600-1628, 1863-1899, 2862-2880, 3045-3064, 3214-3228, 3348-3442`
  - `iosApp/App/Views/OnDeviceVoiceEngine.swift:781-784`
  - `iosApp/App/Views/LiveVoiceExperienceView.swift:945`
  - `iosApp/App/State/AppStore.swift:318-320`
  - `iosApp/App/State/AppStore+Voice.swift:25, 49, 660-750`
  - `iosApp/Sources/DSHarnessCore/Models/LiveEmotionCues.swift:14-42`
  - `iosApp/Sources/DSHarnessCore/Models/MultimodalModels.swift:302-473`
  - `iosApp/App/State/AppStore+Chat.swift:1668-1675, 1744-1762`
- **具体改动**：
  1. **音频会话与播放健壮性**：
     - `LiveVoiceQuickSwitcherSheet` 在实时语音打开期间试听音色时传入 `keepLiveAudioSession: true`（不把全局 `AVAudioSession` 切成 `.playback` 杀掉 VPIO 录音引擎）。
     - `NativeVoiceRecorder` 增加 `AVAudioSession.interruptionNotification` 的 `.ended` 恢复处理及 `routeChangeNotification` / `AVAudioEngineConfigurationChangeNotification` 处理（插拔耳机/来电结束能优雅恢复或更新 UI 状态）。
     - 将 `decodePlaybackPCM24k` 与 `trimSilenceAndFade` 移至后台 `Task.detached` 执行，避免云端 MP3 在 `@MainActor` 写盘解码卡顿。
     - 实现 `AVAudioPlayerDelegate.audioPlayerDecodeErrorDidOccur`，损坏音频时清理 `activeAudioPlayer` 并推进下一句，避免永久死锁在 `.speaking`。
     - 用户在设置中保存/修改 TTS API Key 或配置时，清空对应引擎的 `cloudTTSBlockedUntil` 拉黑记录。
     - `LiveVoiceExperienceView.swift:945`（`speakFullDirectSummary`）传 `userSpokenLang.speechLocale` 而非 `replyLang.speechLocale` 给打断监听。
     - `OnDeviceVoiceEngine.swift:781-784` 改为按请求维护独立取消令牌（避免后一句覆盖前一句），并限制并发 TTS 合成任务数 ≤ 2。
     - 不在冷启动时调用 `SFSpeechRecognizer.requestAuthorization`（`repairMismatchedCustomVoicesIfNeeded` 改为仅在用户进入音色管理/克隆页时按需触发，且仅在已授权时执行）；清理 `tmp/dsh-voice-ref-*` / `tmp/dsh-import-*` 临时文件。
  2. **`LiveEmotionCues.swift:14-42`**：从 `cueHeads` 移除 `"in"`、`"short"`、`"long"`、`"clear"`、`"voice"`、`"soft"`、`"holding"`、`"background"`、`"audience"`、`"crowd"` 等常见普通英文词，避免误删 `[in progress]`、`[clear cache]`、`[background task]`。
  3. **多模态（`MultimodalModels.swift` + `AppStore+Chat.swift`）**：
     - `generateImage`：对 `gpt-image-1`（或遇到 400 `Unknown parameter: 'response_format'` 时重试一次）不传 `"response_format": "b64_json"`；URL 二进制下载校验 HTTP `200..<300`；生成文件名带短 UUID/毫秒后缀防同秒覆盖。
     - `generateMusic`：解析 MiniMax `base_resp.status_code != 0` 直接抛真实 `status_msg`，绝不把 >1 KB JSON 错误存为 `.mp3`；校验下载状态码。
     - `generateVideo`：成功状态但未取到有效视频 URL 时立即跳出抛错（不空转 180 秒）；修正 `.openAI` 误入 Volcengine Ark 分支。
     - `executeAgentTool` 补上 `allowMusic` / `allowVideo` 参数门禁，与 `toolsSchemaData` 严格一致。

### P1-7. 自动化、模式门禁、桌面多会话隔离与坏掉控件修复（Q4 A, Q6 A）
- **涉及文件**：
  - `iosApp/App/State/AppStore+Automations.swift:20-24, 52, 99, 138, 168`
  - `iosApp/App/Views/AutomationTasksView.swift:55, 410-423`
  - `iosApp/App/State/AppStore+Chat.swift:753-775, 1269-1270, 1299-1331, 1819-1849`
  - `iosApp/App/Views/Chat/ChatOverlaysAndRail.swift:380-415`
  - `iosApp/App/State/AppStore+Desktop.swift:141-165, 484, 849, 1005-1010`
  - `iosApp/Sources/DSHarnessCore/Network/DesktopGatewayClient.swift:160-183, 304, 377, 454`
  - `iosApp/App/Views/LocalModelsView.swift:65, 94, 241-261`
  - `iosApp/App/State/AppStore.swift:161, 810`
  - `iosApp/App/Views/PetOverlayView.swift:27-33, 125, 135-156`
  - `iosApp/App/Theme/ThemeSettingsView.swift:167-200`
  - `iosApp/App/Views/ShareCardSheet.swift:102, 257, 302`
  - `iosApp/App/Views/SettingsView.swift:1261`
  - `iosApp/App/Views/Chat/RichMarkdownView.swift:735`
  - `iosApp/App/Views/DeliveredFileViewer.swift:755, 767`
  - `iosApp/App/Views/DesktopFeaturesView.swift:52-60, 98, 122, 166`
  - `iosApp/App/Views/AccountView.swift:151, 1106`
  - `iosApp/App/Views/WorkspaceFilesView.swift:277, 471, 575`
  - `iosApp/App/Intents/DshAppIntents.swift:47-56`
  - `iosApp/App/Views/ConversationReplaySheet.swift:188`
- **具体改动**：
  1. **自动化修复**：
     - 当 `allowWrite == false` 且 `allowNetwork == true` 时，允许 `http_get` 执行（仅拦截文件写入与删除），同时把 `search_places` 纳入 `allowNetwork` 门禁。
     - 改用 `BGProcessingTaskRequest`（`Info.plist` 已声明 `processing`）替代 30 秒预算的 `BGAppRefreshTaskRequest`；`deleteAutomationTask` 后调用 `scheduleNextBackgroundAutomationRefresh()`；启动时把上次进程被杀遗留的 `.running` 标记为 `.interrupted`；编辑任务保留原 `createdAt`；`automationRuns` 保留最近 50 条且截断 `outputPreview`（例如 2,000 字符）防撑爆 `UserDefaults`；修正 `AutomationTasksView.swift:55` 通知点击行为描述与实际一致。
     - `presentLocalApprovalRequest`（`AppStore+Chat.swift:753-775`）：后台自动化调用需人工审批的高危操作直接拒绝不挂起；前台用 `withTaskCancellationHandler` 保护，且若同 `convId` 覆盖旧 continuation，先 `resume(returning: .deny)` 防永久泄漏。
  2. **`.chat` 模式一致性**：在 `ChatOverlaysAndRail.swift:380-415`，用户在 `.chat` 模式下主动点击 `+` 面板的「生成图片 / 生成视频 / 创作音乐 / Deep Research」时，自动切换至 `.smart`（与「Canvas」切换至 `.workspace` 保持一致）；纯 `.chat` 模式下不再向模型下发 `create_office_document`（兑现“纯对话不写文件”预期）。
  3. **桌面多会话与 `URLSession` 泄漏修复**：
     - `AppStore+Desktop.swift`：缓存命中直接返回前**不再**清空 `pendingQuestions` / `pendingApprovals` / `remoteCommands`（L142-144 移至确定刷新或会话真正切换后）；`selectRemoteModel` 与 `.approvalChanged` 在 `await` 之后校验 `activeRemoteSessionId == sid`。
     - `DesktopGatewayClient.swift`：每次替换 `self.session` 前调用旧 `session.invalidateAndCancel()`，`fetchAndVerifyCA` 临时 `URLSession` 加 `defer { tmpSession.invalidateAndCancel() }`。
  4. **诚实 UI 与坏掉控件修复**：
     - **`LocalModelsView.swift`（Q4 A）**：为每个已下载 GGUF 增加 `ShareLink(item: fileURL)` 导出按钮（兑现顶部文案）；将误导性的绿色「使用中」/「选用」按钮替换为诚实的本地权重管理状态（如「已下载」标签 + 导出 + 删除），并删除 `AppStore.pausedResumeData` 死属性。
     - **`PetOverlayView.swift`（Q6 A）**：L31 `"sleep"` → `"sleeping"`；`activeSpriteName` 优先判断 `isDragging` 返回 `"drag"`；当插件提供 `pet.spriteSheet` 时复用 `Base64SpriteFrameView` 切帧渲染（修复 `community.dsh.pet.json` 72 帧挤成一团的 Bug）；`imageBase64` 改走 `Base64ImageCache` 兼容 `data:` 前缀。
     - **移除纯死开关（Q6 A）**：从 `ThemeSettingsView.swift:167-200` 移除 100% 无效的 `featureTileIconStyle` 三选一控件（及 `AppStore` 中未读存储逻辑）；删除 0 引用的 `AppStore.activeComposerChips`。
     - **相册保存真实回调与二维码修复**：`ShareCardSheet`、`RichMarkdownView`、`DeliveredFileViewer` 改用 `PHPhotoLibrary.shared().performChanges`（或带 error 回调的保存封装），权限被拒或失败时提示真实错误而非假成功；`ShareCardSheet.swift:257` 与 `SettingsView.swift:1261` 的 `dsharness-go-src` 改为 `dsharness-go`；`ShareCardSheet.swift:302` 的 `CIContext()` 提为 `private static let`。
     - **错误展示不吞错**：`DesktopFeaturesView.swift:98, 122, 166`、`AppStore+Desktop.swift:1005-1010`、`AccountView.swift:151, 1106`、`WorkspaceFilesView.swift:471, 575` 改 `try?` 为 `do/catch` 展示真实报错（`DesktopFeaturesView` 的 `errorMsg` 真正赋值）；`WorkspaceFilesView.swift:277` 的 `mkdir` 正确引号转义含空格目录名。
     - **系统动作与 App Intents**：`ios_system_action` 的 `navigate_maps` / `run_shortcut` 改用 `URLComponents`/`URLQueryItem` 并校验 `UIApplication.shared.open(url)` 返回值；`share_text` 唤起真实 `UIActivityViewController`（无活跃窗口时才回退剪贴板并如实说明）。`NewDSHarnessChatIntent` 在 `DshIntentInbox` 写入冷启动标记防丢失。`ConversationReplaySheet.swift:188` 的「接着聊」兼容桌面会话 ID（`desktop-<sid>` 调用 `selectRemoteSession`）。

---

## §4 Batch 4 — P2 高收益点状性能优化（严禁大重构，Q7 A）

1. **消灭插件壁纸主线程 2.77 MB SHA-256（`LiquidGlassKit.swift:335-336, 512-518`）**：
   - 将 `DshAuroraBackdrop` 内同步调用 `DshWallpaperImageCache.shared.image(for:)` 改为 `@State private var loadedWallpaper: UIImage?` + `.task(id: pluginKey)` 异步解码，key 直接用插件 `id + version`（严禁在 SwiftUI `body` 中对数 MB Base64 算 SHA-256）。
2. **修复 169 帧思考雪碧图缓存即插即逐（`PluginHubView.swift:1182, 1544-1546, 1711`）**：
   - 限制雪碧图单帧最大解码像素（例如 ≤ `144px`，169 帧总计 ~13.4 MiB < 24 MiB）或适度提高 `spriteCache.totalCostLimit` 至 `48 MiB`；将 `PetPackCache.prebakedAnims` 改为 `NSCache` 并响应内存警告清空；移除 `PluginHubView.swift:842` 对简单 2 色 `LinearGradient` 的冗余 `.drawingGroup()`。
3. **修复 `DshRemoteImageCache` 内存上限失效与头像键碰撞（`RichMarkdownView.swift:599-650`, `ChatChromeAndComposer.swift:267`）**：
   - 所有 `memCache.setObject(img, forKey: key)` 补传 `cost:`（`cgImage.bytesPerRow * cgImage.height`），磁盘读取移到后台任务。
   - `ChatChromeAndComposer.swift:267` 头像缓存 key 改用轻量哈希（如长度 + 首尾采样或短 SHA-256），避免 JPEG 共同的 16 字节 JFIF 文件头碰撞。
4. **节流听写波形 & 局部子视图隔离 + `@ObservationIgnored`**：
   - `NativeVoiceRecorder.swift:2323`：将 `self.dictationWaveformLevels = spectrumBands` 移入上方现有的 50 ms 节流分支内（由 47 Hz 降至 20 Hz）。
   - **仅做局部小视图抽取（绝不拆 `AppStore`）**：把读取 `voiceRecorder.dictationWaveformLevels` 的听写波形条与 `LiveVoiceExperienceView` 读取 `recorder.audioLevel`/`speaker.outputAudioLevel` 的声浪光球各自抽为独立轻量 `View`，使 20 Hz 音量动画不再触发整个 `ForEach(messages)` 重绘。
   - 给 `AppStore` 上纯内部运行态、UI 绝不直接观察的字段加上 `@ObservationIgnored`（`activeStreamTasksByConv`、`activeStreamTokensByConv`、`streamStartDatesByConv`、`localApprovalContinuationsByConv`、`downloadTasks`、`downloadTokensByModelId`、`remoteLiveBlocksBySessionId`、`remoteLiveLastFlushAtBySessionId`）。
5. **预编译 `ChatFollowUpAdvisor.swift` 静态正则（`L77-115, L673-702, L1337-1348`）**：
   - 将 `stripMarkdownForSpeech`、`cleanForStreamingSpeech` 与 `LiveReplyLanguageDirective` 内部每次调用重新 `try? NSRegularExpression(...)` 的正则全部提为 `private static let`，消除实时语音期间最高 ~1,680 次/秒的主线程正则编译。

---

## §5 Batch 5 — P2 7 语种全量本地化补齐（Q9 B）

### 5.1 必须补齐的 64 个已调用 `store.t(...)` 但缺失翻译表的键
在 `iosApp/Sources/DSHarnessCore/Design/LocalizationTables.swift` 的全部 6 张非简中表（`zhHant`、`en`、`ja`、`ko`、`es`、`fr`）中补齐以下 **64 个唯一键**（按文件归类，实测 0 遗漏）：

- **`AccountView.swift`（33 键）**：
  `重置密码`、`登录已过期，请重新登录`、`还没有账号？`、`注册账户`、`已有账号？`、`返回登录`、`登录后，可用手机扫码登录电脑`、`创建你的账号`、`欢迎回来`、`验证邮箱，设置账号，开启你的下一段对话。`、`通过注册邮箱验证码安全重设你的密码。`、`使用 DSHarness Go，随时随地继续对话。`、`创建账号`、`用户名或邮箱`、`请输入用户名或邮箱`、`密码`、`输入密码`、`忘记密码`、`请输入密码`、`邮箱地址`、`输入你的邮箱`、`用户名`、`设置一个用户名（4–20 位字母或数字）`、`至少 8 位，包含字母和数字`、`确认密码`、`再次输入密码`、`注册邮箱`、`新密码`、`至少 8 位新密码`、`确认新密码`、`再次输入新密码`、`邮箱验证码`、`6 位验证码`、`获取验证码`
- **`ChatChromeAndComposer.swift`（6 键）**：
  `临时对话 · 不保存记录`、`退出临时对话`、`语音输入`、`停止录音并转为文字`、`停止录音并立即发送`、`数学公式键盘`
- **`ChatMessageRow.swift`（2 键）**：
  `复制公式`、`复制`
- **`DesktopConnectSheet.swift`（9 键）**：
  `当前账号会话已失效，已自动暂停远程中继连接。请前往「设置 → 账号」重新登录。`、`重新连接`、`重连并同步`、`需要你选择`、`或输入自定义回复…`、`发送回复`、`电脑端请求授权`、`允许本次`、`询问模式 · 需你授权后继续`
- **`LiveVoiceExperienceView.swift`（1 键新增，其余复用）**：
  `临时实时会话 · 退出或切换后不保存记录`
- **`MultimodalSettingsView.swift`（5 键）**：
  `已自动启用零样本直连克隆（当前 Key 无建库权限，已直接可用）`、`已启用 Fish 零样本直连克隆（免云端建库，直接可用）`、`已升级注册到 Fish 云端音色库`、`Key 暂未开启 models:write，继续使用零样本直连克隆`、`云端建库`
- **`SettingsView.swift`（8 键新增，其余复用）**：
  `我的账号`、`需重新登录`、`已登录 · 点击管理我的电脑、资料与扫码审批`、`正在验证登录状态…`、`离线待验证 · 网络恢复后将自动同步`、`未登录 · 登录后可同账号中继连电脑`、`请先登录账号后再连接电脑端`

### 5.2 全量补齐 207+ 处硬编码简体中文 UI 文案
- 扫描 `iosApp/App/Views/` 与 `iosApp/App/Theme/` 下所有面向用户的简体中文 `Text("...")`、`Label("...", ...)`、`Button("...")`、`TextField("...", ...)`、`navigationTitle("...")`、分段控件、状态文案与错误提示（重点文件：`MainShellView.swift`、`MultimodalSettingsView.swift`、`AccountView.swift`、`DeliveredFileViewer.swift`、`AutomationTasksView.swift`、`SettingsView.swift`、`LocalModelsView.swift`、`PluginHubView.swift` 含分类标签与 `DshSeekingStatusView` 的语言传递、`WorkspaceFilesView.swift`、`ChatMessageRow.swift` 含“已完成深度思考 / 交付了 N 个文件 / 请求未能完成”等）。
- 统一包裹为 `store.t(...)`（带动态插值的文案用清晰占位符或分段拼接，避免把含动态数字/名称的整句直接做字典键），并在 `LocalizationTables.swift` 的 6 张表中补齐自然地道翻译。
- **注意**：严禁因文案长度变化破坏按钮换行或布局；必要处仅保留原有 `.lineLimit` / `.minimumScaleFactor`，不做界面改版。

### 5.3 新增本地化防回归测试
- 在 `iosApp/Tests/DSHarnessCoreTests/DSHarnessCoreTests.swift` 新增测试：扫描 `iosApp/App/**/*.swift` 中所有静态 `store.t("...")` / `L10n.t("...")` 字面量键，断言 100% 存在于 `zhHant`、`en`、`ja`、`ko`、`es`、`fr` 全部 6 张表中（含 0 缺失、0 重复）。

---

## §6 Batch 6 — P2 本地测试加固与文档/官网同步

### 6.1 修复假绿灯与过时测试 + 新增定向回归测试
1. **修复 2 个空转语音测试（`iosApp/AppTests/AppStoreRegressionTests.swift`）**：
   - `testVoicePackScanNeverMutatesUserEngineOrTermsConsent`（L716-739）：让被测目录真实满足完整性校验（通过断言 `store.installedVoicePackIds` 非空验证分支真正执行，再断言用户选定引擎与同意状态未被篡改）。
   - `testPhysicalDeviceOnDeviceVoiceMemoryAndLatency`（L1178-1318）：无预装语音包时显式 `throw XCTSkip("未预装本地语音包，跳过真机基准")` 而非假绿灯通过；测试 SenseVoice 时对非空结果或有效错误状态做真实断言。
2. **清理 `iosApp/UITests/DSHarnessGoUITests.swift`**：
   - 删除硬编码 `/Users/u35/.gemini/antigravity/brain/...` 截图路径（改为 `NSTemporaryDirectory()` 或 `XCTAttachment`）。
   - 移除/更新已从 v1.3.1 删除的旧选择器（`探索未至之境`、`btn_inspector`、`btn_drawer_account`、`DSHarness Go 账号`），保持基础冷启动与核心页面冒烟测试可执行。
3. **新增最小定向单元测试（`DSHarnessCoreTests.swift` & `AppStoreRegressionTests.swift`）**：
   - TLS Pinning：伪造附带 CA 证书的自签链被拒绝；指纹不匹配返回 `.cancelAuthenticationChallenge`（绝不走默认系统 CA）。
   - `accountTokenVersion`：并发旋转 V1→V2→V3 时保留 V3，同时拒绝滞后的 V1 回写。
   - Anthropic 工具链：多条 `.toolResult` 合并为单条 `user` 消息；`fastBoost` + `high/xhigh` 保证 `max_tokens > budget_tokens`；无重复 `[DONE]`。
   - `OfficeDocumentKit`：含备注的 `.pptx` 包含 `ppt/notesMasters/notesMaster1.xml` 及关系；`.xlsx` 重名/超 31 字符工作表去重，`-0x10` / `+123` 不作为数字 `<v>` 输出；`MiniZipReader` 拦截超条目/超总解压体积的 ZIP 炸弹。
   - `LaTeXMathEngine`：500 层嵌套花括号 / `\frac` 不崩溃；`extractFormulaAttachment` 正确处理多段 `\(a\) plus \(b\)`；`popTrailingMathPrefix` 不吞 `"is the"`。
   - `LocalToolEngine`：`http_get` 拦截 `127.0.0.1` / `localhost` / `169.254.169.254` 且放行常规 URL；`touch` 拒绝悬空软链逃逸；`runTerminalCommand` 正确处理含 `"` 和空格的文件名。
   - 持久化与公式：`regenerateLastResponse` 保留 `attachedFormulas`；`ConversationDiskStore` 孤儿扫描不复活墓碑会话；`SafeFileImporter` 支持软链源文件导入。
   - 本地化扫描测试（见 §5.3）。

### 6.2 仓库文档、隐私清单与官网同步
- `iosApp/App/PrivacyInfo.xcprivacy`：补充声明 `NSPrivacyCollectedDataTypePreciseLocation`（或 `CoarseLocation`）与 `NSPrivacyCollectedDataTypeAudioData`（`Linked = false`、`Tracking = false`、`PurposeAppFunctionality`）。
- `iosApp/README.md`：更新至 `v1.3.2`；明确区分本地双打包配置（`Release` = GitHub 未签名 IPA 保留检查更新；`AppStore` = 商店/TestFlight 包定义 `APPSTORE` 宏禁用自更新），写明原生语音本地构建命令（`./scripts/build_native_voice_ios.sh && python3 scripts/generate_xcodeproj.py`）、WeatherKit 开发者后台配置前提，以及完整本地测试命令。
- `README.md` & `README.en.md`：删除 `README.md` 底部自相矛盾的“iOS 端开发中，暂未开放下载”；如实区分 Android 签名发布包（`v1.1.0`）与公开源码版本（`1.0.12`，删除不存在的 `:shared-core` / `design-tokens/glass-tokens.json` 表述）；同步 iOS 至 `v1.3.2`。
- `CHANGELOG.md`：新增 `v1.3.2` 章节客观记录本次安全、WeatherKit/MapKit、兼容性、性能与多语言修复；修正 `v1.3.1` 中不准确表述（注明粤语归入 `.zh`、原生语音框架需本地脚本构建）。
- `index.html`、`en.html`、`download.js`：将页面版本展示与 iOS 特性同步至 `v1.3.2`（保持现有视觉结构与 Android APK 真实下载链接有效）。

---

## §7 本地完整验收命令清单（全部在本地执行）

每完成一个 Batch 或全部完成后，必须依次执行并全部通过：

```zsh
# 1. Core 单元测试（SwiftPM）
cd iosApp && swift test

# 2. 确认无本地 Frameworks 时，提交的 Xcode 工程在 Simulator 与真机目标均可干净编译（含 Release 与 AppStore 两种配置）
cd iosApp && python3 scripts/generate_xcodeproj.py
xcodebuild -project DSHarnessGo.xcodeproj -scheme DSHarnessGo -destination 'generic/platform=iOS Simulator' -configuration Debug build CODE_SIGNING_ALLOWED=NO
xcodebuild -project DSHarnessGo.xcodeproj -scheme DSHarnessGo -destination 'generic/platform=iOS' -configuration Release build CODE_SIGNING_ALLOWED=NO
xcodebuild -project DSHarnessGo.xcodeproj -scheme DSHarnessGo -destination 'generic/platform=iOS' -configuration AppStore build CODE_SIGNING_ALLOWED=NO

# 3. 本地模拟器运行 App 回归测试（DSHarnessGoTests）
xcodebuild -project DSHarnessGo.xcodeproj -scheme DSHarnessGo -destination 'platform=iOS Simulator,name=iPhone 18 Pro Max' -only-testing:DSHarnessGoTests test CODE_SIGNING_ALLOWED=NO

# 4. 官网下载路由单元测试
cd .. && node --test tests/download.test.cjs

# 5. 确认线上 CI 已清空、无多余临时文件与未授权改动
ls -la .github/workflows 2>/dev/null || true
git status -s
```
