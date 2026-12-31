# DSHarness Go 工程规则

Android 客户端在 `app/`，纯 Kotlin 共享核在 `shared-core/`，Android 端侧生图原生模块在 `sdnative/`，iOS 原生客户端与 SwiftPM 核心在 `iosApp/`，双端玻璃设计令牌与移交契约在 `design-tokens/` 与 `ios-contract/`，官网与合规静态页在根目录（`index.html`、`en.html`、`download.js`）。构建环境见 [Android 构建指南](docs/BUILDING.md) 与 [iOS 指南](iosApp/README.md)。

## 开发与文档自动同步规则（必读）

### 开发前（按需读，不爆上下文）

- 先看 [功能总索引](docs/features/README.md)，**只读本次涉及的 1–2 份 `docs/features/0*.md`**；需要全局拓扑、扩展点或硬约束时再读 [系统架构](docs/ARCHITECTURE.md)。
- **默认不主动读取 `docs/prd/archive/` 与 `docs/releases/`**，仅在明确要求追溯历史或核对版本发布时查阅。
- 小改动或修 Bug 直接开发，不用写 PRD；较大新功能或跨端改造先在 `docs/prd/` 复制 [模板](docs/prd/_TEMPLATE.md) 写一页需求再动手。

### 提交前自动同步文档（AI 必须主动执行，无需用户提醒）

1. **新增或修改功能、业务规则、阈值、接口、页面或模块路径**：同提交自动更新对应 `docs/features/0*.md`（新增业务域同步补充 [功能总索引](docs/features/README.md) 与 [系统架构](docs/ARCHITECTURE.md)）。
2. **改动系统拓扑、能力扩展点或硬约束**：同提交自动更新 [系统架构](docs/ARCHITECTURE.md)。
3. **本次实现对应 `docs/prd/` 中的需求**：完成后自动把最终生效规则合回 `docs/features/0*.md`，并将该 PRD `git mv` 移入 `docs/prd/archive/`。
4. **严控篇幅（防上下文膨胀）**：只写精简现态规则、关键阈值与文件链接，不贴大段代码或流水账；`AGENTS.md` ≤ 80 行、`docs/ARCHITECTURE.md` ≤ 200 行、单份 `docs/features/0*.md` ≤ 120 行。
5. **门禁与汇报**：提交前必跑 `node scripts/verify-docs.mjs` 确保零断链与纯 LF，并在答复末尾注明已同步的文档（或说明无规格变化）。

## 常用验证与打包命令

| 目标 | 日常测试与检查 | 构建与打包 |
|---|---|---|
| 文档与官网 | `node scripts/verify-docs.mjs`、`node --test tests/download.test.cjs` | 静态页直发 GitHub Pages（`dsharnessgo.top`） |
| Android | `./gradlew :shared-core:test :app:testDebugUnitTest` | `./gradlew :app:assembleDebug`；正式签名加 `-PdshSigningProperties=... -PdshRequireDedicatedSigning=true :app:assembleRelease` |
| iOS | `cd iosApp && swift test` | `python3 iosApp/scripts/generate_xcodeproj.py` 后 `xcodebuild ... -configuration Release build CODE_SIGNING_ALLOWED=NO`（真机端侧语音先运行 `build_native_voice_ios.sh`） |

## 核心编码准则

### G.1 在边界校验，内部信任强类型

仅在网络响应、SSE/WebSocket 帧、磁盘持久化、工具参数、深链与外部文件导入边界校验输入。解析后传递强类型数据，禁止为类型已排除的场景堆叠防御性分支。

### G.2 双端契约统一与纯 LF

玻璃令牌以 [glass-tokens.json](design-tokens/glass-tokens.json) 为单一真源，双端同步维护；插件 schema、Markdown/LaTeX 规则与桌面协议保持 Android/iOS 对齐。第一方 Markdown、脚本与新增文件统一使用 LF 且末尾单换行。

### G.3 沿既有能力接口扩展

流式传输走 `ProviderStreamTransport`，Markdown 渲染统一走 `RichMarkdownView`，媒体缓存走 `MediaAssetCache`，文件导入走 `SafeFileImporter`，密钥存取走 `SecretStorage` / 加密存储，禁止新增平行实现。

### G.4 BYOK 隐私边界与仓库清洁

API Key 与中转地址仅保存在设备本机（Apple Keychain / Android 加密存储），严禁上传至开发者服务器。严禁向仓库提交 `.jks`、`signing.properties`、真实令牌或 `iosApp/Frameworks/*.xcframework/`；提交 iOS 工程前务必在无 `iosApp/Frameworks/` 状态下重新生成 `DSHarnessGo.xcodeproj`。

### G.5 现态与归档边界

- **现态文档**（`docs/ARCHITECTURE.md`、`docs/features/*.md`、`README.md`）：只写现态，每条事实只在一处维护，不写日期日记、行号和提交哈希清单。
- **目录即状态**：活跃需求放 `docs/prd/YYYY-MM-DD-<主题>.md`，完成后合入现态并移入 `docs/prd/archive/`；版本整改与发布归档放入 `docs/releases/<version>/`。
