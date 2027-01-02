# DSHarness Go 系统架构

本仓库维护 DeepSeek Harness 的双端原生移动客户端与官网分发站点：Android 客户端（[app](../app/)）、纯 Kotlin 共享核（[shared-core](../shared-core/)）、Android 端侧生图原生模块（[sdnative](../sdnative/)）、iOS 原生客户端与 SwiftPM 核心（[iosApp](../iosApp/)）、跨端设计令牌与契约（[design-tokens](../design-tokens/)、[ios-contract](../ios-contract/)），以及官网静态页（[index.html](../index.html)、[en.html](../en.html)、[download.js](../download.js)）。

[项目主页](../README.md) · [工程规则](../AGENTS.md) · [功能规格总索引](features/README.md) · [需求 PRD](prd/README.md) · [Android 构建](BUILDING.md) · [iOS 构建](../iosApp/README.md)

## 系统拓扑

```mermaid
flowchart TB
  subgraph Android["Android · app/ + shared-core/ + sdnative/"]
    AUI["Jetpack Compose · 120Hz Liquid Glass"] --> AVM["HarnessViewModel · StreamSession"]
    AVM --> AL["Local API · Tools · Office · Automation"]
    AVM --> AV["SenseVoice / Kokoro / ZipVoice · sherpa-onnx"]
    AVM --> AA["Accessibility Phone Agent"]
    AVM --> AC["llama.cpp JNI · sdnative stable-diffusion.cpp"]
    AS["shared-core · Tokens & Models"] -.-> AUI
  end
  subgraph iOS["iOS · iosApp/App + Sources/DSHarnessCore"]
    IUI["SwiftUI 6 · iOS 26 .glassEffect()"] --> IST["AppStore · StreamingDeltaCoalescer"]
    IST --> IC["DSHarnessCore · SSE · Markdown/LaTeX · Tools"]
    IST --> IV["OnDeviceVoiceEngine · OmniVoice Metal / Sherpa-ONNX"]
    IST --> IK["WeatherKit · MapKit · App Intents · BGTask"]
  end
  subgraph Contracts["共享契约"]
    TOK["design-tokens/glass-tokens.json · ios-contract/"]
    TOK -.-> AS
    TOK -.-> IC
  end
  subgraph External["外部服务与站点"]
    BYOK["BYOK 模型商 · OpenAI / Anthropic / DeepSeek"]
    DSH["电脑端 DSH · 局域网 HTTPS / 同账号中继"]
    ACC["账号服务 · 登录 / 设备 / 中继票据"]
    GH["GitHub Releases & dsharnessgo.top"]
  end
  AL <-->|HTTPS SSE| BYOK
  IC <-->|HTTPS SSE| BYOK
  AVM <-->|TLS Pinning / Relay| DSH
  IST <-->|TLS Pinning / Relay| DSH
  AVM <-->|HTTPS| ACC
  IST <-->|HTTPS| ACC
  AVM -->|更新与 SHA-256 校验| GH
  IST -->|更新检查| GH
```

## 双端模块边界

| 模块 | 职责边界 |
|---|---|
| [app](../app/) | Android 12+ Compose UI、BYOK/联机双模式、Markdown/LaTeX、语音套件、无障碍操控、WorkManager 自动化、`llama.cpp` JNI |
| [shared-core](../shared-core/) | 无 `android.*` 依赖的纯 Kotlin 共享模型（液态玻璃令牌、会话队列、执行时间线、工作区组织、终端模型） |
| [sdnative](../sdnative/) | 独立进程运行的 `stable-diffusion.cpp` 原生生图 JNI 模块，避免 GPU 驱动异常拖垮主进程 |
| [iosApp/App](../iosApp/App/) | iOS 18+/26+ SwiftUI 视图、`AppStore` 状态与后台流式保活、`MediaAssetCache`、端侧语音桥接与 App Intents |
| [iosApp/Sources/DSHarnessCore](../iosApp/Sources/DSHarnessCore/) | Swift 6 跨测试可移植核心（SSE 客户端、Markdown/LaTeX 引擎、表格布局、工具沙箱、Office、磁盘持久化、Keychain、7 语表） |
| [design-tokens](../design-tokens/) · [ios-contract](../ios-contract/) | 双端液态玻璃材质令牌单一真源与 iOS 架构移交契约 |
| 根目录静态页 | `dsharnessgo.top` 中英官网、隐私/支持/条款页与 [download.js](../download.js) 地域下载路由 |

## 能力扩展点（Capability Seams）

| 能力 | 统一入口 / 契约 | 双端实现 |
|---|---|---|
| 流式模型传输 | OpenAI / Anthropic SSE 传输抽象 | Android `ProviderStreamTransport` · iOS [OpenAIChatClient.swift](../iosApp/Sources/DSHarnessCore/Network/OpenAIChatClient.swift) |
| 流式刷新合流 | 增量节流与草稿隔离 | Android `StreamFlushCoalescer` · iOS [StreamingDeltaCoalescer.swift](../iosApp/Sources/DSHarnessCore/Models/StreamingDeltaCoalescer.swift) |
| Markdown / LaTeX / 表格 | `MarkdownBlockParser` + `RichMarkdownView` | Android [RichMarkdownView.kt](../app/src/main/java/io/github/hakunm/deepseekharness/ui/markdown/RichMarkdownView.kt) · iOS [RichMarkdownView.swift](../iosApp/App/Views/Chat/RichMarkdownView.swift) |
| 会话原子持久化 | 增量按会话落盘与 v3 删除墓碑 | Android [ConversationDiskStore.kt](../app/src/main/java/io/github/hakunm/deepseekharness/local/ConversationDiskStore.kt) · iOS [ConversationDiskStore.swift](../iosApp/Sources/DSHarnessCore/Persistence/ConversationDiskStore.swift) |
| 本机凭据存储 | `SecretStorage` / 硬件加密存储 | Android [SecureConnectionStore.kt](../app/src/main/java/io/github/hakunm/deepseekharness/data/SecureConnectionStore.kt) · iOS [KeychainStore.swift](../iosApp/Sources/DSHarnessCore/Network/KeychainStore.swift) |
| 工具沙箱与办公文档 | 权限门控、路径/软链防护与 Office 解析 | Android [LocalTool.kt](../app/src/main/java/io/github/hakunm/deepseekharness/local/LocalTool.kt) · iOS [LocalToolEngine.swift](../iosApp/Sources/DSHarnessCore/Tools/LocalToolEngine.swift) |
| 原生工具总线与本机能力 | `AgentToolProvider` 扩展位 + 6 组能力/3 档定位隐私 | Android [NativeCapabilities.kt](../app/src/main/java/io/github/hakunm/deepseekharness/local/NativeCapabilities.kt) / [DeviceNativeTools.kt](../app/src/main/java/io/github/hakunm/deepseekharness/local/DeviceNativeTools.kt) · iOS [LocalToolEngine.swift](../iosApp/Sources/DSHarnessCore/Tools/LocalToolEngine.swift) / [SystemCapabilitiesView.swift](../iosApp/App/Views/SystemCapabilitiesView.swift) |
| 液态玻璃与插件 v2 | [glass-tokens.json](../design-tokens/glass-tokens.json) · `GoPluginSchema` | Android [GoPlugin.kt](../app/src/main/java/io/github/hakunm/deepseekharness/plugins/GoPlugin.kt) · iOS [GoPluginSchema.swift](../iosApp/Sources/DSHarnessCore/Plugins/GoPluginSchema.swift) |
| 版本更新 | GitHub Releases API + SHA-256 核验 | Android [AppUpdateManager.kt](../app/src/main/java/io/github/hakunm/deepseekharness/ui/update/AppUpdateManager.kt) · iOS [AppUpdateChecker.swift](../iosApp/Sources/DSHarnessCore/Network/AppUpdateChecker.swift) |

## 领域词汇（Domain Glossary）

| 术语 | 跨端统一含义 |
|---|---|
| BYOK 服务商 | 用户自带 API Key 与接口地址的模型服务商，凭据仅存本机加密存储，绝不上传开发者服务器。 |
| 双模式（本机 / 联机） | 本机模式在手机直接调用 BYOK 或端侧模型；联机模式经局域网 HTTPS 或同账号中继续聊电脑端 DSH 会话。 |
| 删除墓碑（v3 Tombstone） | `ConversationDiskStore` 持久化已删除会话 ID，防止孤儿扫描或旧索引迁移让已删会话复活。 |
| 4 级任务权限 | 对话/任务工具执行的审批级别，控制文件读写、终端命令与外部系统动作是否需要用户显式确认。 |
| 插件 v2 契约 | 仅含声明式数据的 fail-closed JSON 插件包（支持 `glassPreset`、`composerChips`、桌宠与思考动效），拒绝未知字段。 |
| 静态导出模式（`staticExport`） | 分享快照卡使用的同步排版路径，跳过懒加载、滚动裁剪与异步竞态，确保表格与公式完整渲染到长图。 |

## 不可违背的硬约束

1. **BYOK 本地隐私**：API Key、服务商地址与用户对话仅由设备直连所选模型商，禁止上传至账号服务器；仓库禁止出现真实密钥、keystore 或签名口令。
2. **iOS 干净克隆可编译**：`iosApp/Frameworks/*.xcframework/` 不入库；提交的 `DSHarnessGo.xcodeproj` 必须在无本地语音框架时 cleanly 通过 Simulator、Release 与 AppStore 配置编译。
3. **安全与沙箱边界**：桌面互联强校验 TLS 证书链与 CA 指纹；工具沙箱阻断软链越狱、目录穿越与终端注入；只读自动化严禁落盘；附件导入必须原子防覆盖。
4. **数据落盘一致性**：会话正文先于索引原子写入，未水合会话修改元数据绝不清空正文，已删会话受墓碑保护；账号令牌刷新受单调版本号保护，防并发旧请求覆盖新令牌。
5. **令牌单一真源与纯 LF**：液态玻璃 5 档材质令牌由 [glass-tokens.json](../design-tokens/glass-tokens.json) 驱动并受双端测试约束；第一方 Markdown 与脚本保持纯 LF 且零断链。
6. **正式签名与完整性**：Android 正式发布必须校验专用签名（`-PdshRequireDedicatedSigning=true`），应用内安装更新强校验 APK SHA-256 与已安装签名证书一致。

## 按业务域查阅详细规格

| 业务域 | 详细规格与模块矩阵 |
|---|---|
| 对话流、Markdown/LaTeX、交付查看器与分享回放 | [01-chat-markdown-and-share.md](features/01-chat-markdown-and-share.md) |
| 账号认证、BYOK 服务商与电脑端互联 | [02-account-and-desktop-relay.md](features/02-account-and-desktop-relay.md) |
| 实时语音、端侧神经语音、天气地点与本地推理/生图 | [03-live-voice-and-local-ai.md](features/03-live-voice-and-local-ai.md) |
| 工具沙箱、工作区文件、手机操控与定时自动化 | [04-tools-workspace-and-automation.md](features/04-tools-workspace-and-automation.md) |
| 液态玻璃、插件生态、官网分发与版本更新 | [05-glass-plugins-site-and-release.md](features/05-glass-plugins-site-and-release.md) |

## 跨平台验证边界

| 验证入口 | 覆盖范围 | 仍需真机独立验证 |
|---|---|---|
| `node scripts/verify-docs.mjs` · `node --test tests/download.test.cjs` | 第一方 Markdown 断链/LF/篇幅上限、官网下载地域路由 | GitHub Pages 线上缓存刷新 |
| `./gradlew :shared-core:test :app:testDebugUnitTest` | Kotlin 共享核、SSE、安全沙箱、Markdown/LaTeX、语音/插件单测 | 真机 NPU/GPU `llama.cpp`、`stable-diffusion.cpp`、无障碍操控与覆盖安装 |
| `cd iosApp && swift test` · `xcodebuild ... build` | Swift 6 核心单测、无框架干净编译（Debug/Release/AppStore） | WeatherKit 签名权限、OmniVoice Metal 真机推理、后台音频保活与真机渲染 |
| 版本整改与发布归档 | 历史详细整改单归档于 `docs/releases/<version>/`（如 [v1.3.2 整改规格](releases/v1.3.2/IOS_V132_REMEDIATION_SPEC.md)） | TestFlight / App Store 审核与双端真机验收 |
