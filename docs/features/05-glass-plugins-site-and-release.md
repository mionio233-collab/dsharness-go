# 05 液态玻璃、插件生态、官网分发与版本更新

> 所属体系：[功能总索引](README.md) · [系统架构](../ARCHITECTURE.md)

## 1. 功能范围

- **液态玻璃视觉与多语言**：5 套官方主题、3 档磨砂浓度、4 款官方桌面图标、7 语界面（简中/繁中/英/日/韩/西/法）、聊天→任务半调点阵粒子波动效。
- **插件广场（`schemaVersion = 2`）**：声明式主题材质覆盖（`glassPreset`）、快捷胶囊（`composerChips`）、思考动效与桌宠插件（Deepy 小鲸鱼、鲸娘）。
- **官网与分发**：`dsharnessgo.top` 中英官网、隐私/支持/条款页、地域下载路由、`dsharnessgo://` 深链路由。
- **应用内更新与发布签名**：GitHub Releases 检查、Android 一键校验签名安装、iOS `Release`/`AppStore` 构建隔离。

## 2. 核心业务规则

### 设计令牌单一真源与 120Hz 媒体缓存

- 5 档液态玻璃光学材质令牌统一定义于 [glass-tokens.json](../../design-tokens/glass-tokens.json)，同步至 Android [DswGlassDesignTokens.kt](../../shared-core/src/main/kotlin/io/github/hakunm/deepseekharness/shared/design/DswGlassDesignTokens.kt)、[ios-contract/DswGlassTokens.swift](../../ios-contract/DswGlassTokens.swift) 与 iOS [DswGlassTokens.swift](../../iosApp/Sources/DSHarnessCore/Design/DswGlassTokens.swift) 并由单元测试防漂移。
- iOS 26+ 使用原生 `.glassEffect()` / `GlassEffectContainer`，iOS 18–25 光学磨砂回退；Android 13+ 使用单通道 AGSL `RuntimeShader`。
- 静态与远程图片经统一 `MediaAssetCache` 离主线程降采样解码并按 SHA-256 键缓存，避免 120Hz 滚动卡顿。

### 插件契约与互斥管理

- 插件包为纯数据 fail-closed JSON（`schemaVersion 1..2`），拒绝未知字段与可执行代码；同类互斥插件（如桌宠、思考动效、主题覆盖）由统一 `PluginCatalog` 管理启停。

### 官网路由、深链、更新与打包

- **官网下载**：[index.html](../../index.html) 与 [en.html](../../en.html) 各保留 4 个无 JS 也可直接下载的 `data-apk-download` 锚点，[download.js](../../download.js) 按配置与地区路由并受 [download.test.cjs](../../tests/download.test.cjs) 约束。
- **更新校验**：Android [AppUpdateManager.kt](../../app/src/main/java/io/github/hakunm/deepseekharness/ui/update/AppUpdateManager.kt) 仅允许 HTTPS，下载后强校验 APK 魔数、64 位 SHA-256 与已安装签名证书一致后才拉起系统安装器（仅在存在有效 SHA-256 时启用镜像回退）；iOS `AppStore` 配置定义 `APPSTORE` 宏禁用应用内自更新，`Release` 配置保留 GitHub 检查。
- **发布签名**：Android 正式发布传 `-PdshSigningProperties=... -PdshRequireDedicatedSigning=true` 启用专用签名校验；iOS 提交工程前确保无 `iosApp/Frameworks/` 并运行 [generate_xcodeproj.py](../../iosApp/scripts/generate_xcodeproj.py)。

## 3. 模块与契约映射

| 层 | 入口文件 | 职责 |
|---|---|---|
| 令牌与契约 | [glass-tokens.json](../../design-tokens/glass-tokens.json) · [DswGlassDesignTokens.kt](../../shared-core/src/main/kotlin/io/github/hakunm/deepseekharness/shared/design/DswGlassDesignTokens.kt) · [ios-contract/README.md](../../ios-contract/README.md) · [DswGlassTokens.swift](../../iosApp/Sources/DSHarnessCore/Design/DswGlassTokens.swift) | 双端液态玻璃设计令牌真源与移交契约 |
| Android 视觉/插件/更新 | [GlassComponents.kt](../../app/src/main/java/io/github/hakunm/deepseekharness/ui/glass/GlassComponents.kt) · [LiquidGlassShader.kt](../../app/src/main/java/io/github/hakunm/deepseekharness/ui/glass/LiquidGlassShader.kt) · [GoPlugin.kt](../../app/src/main/java/io/github/hakunm/deepseekharness/plugins/GoPlugin.kt) · [GoPluginStore.kt](../../app/src/main/java/io/github/hakunm/deepseekharness/plugins/GoPluginStore.kt) · [AppUpdateManager.kt](../../app/src/main/java/io/github/hakunm/deepseekharness/ui/update/AppUpdateManager.kt) · [DeepLinkRouter.kt](../../app/src/main/java/io/github/hakunm/deepseekharness/DeepLinkRouter.kt) | AGSL 液态玻璃、插件契约与仓库、更新校验与深链 |
| iOS 视觉/插件/更新 | [LiquidGlassKit.swift](../../iosApp/App/Theme/LiquidGlassKit.swift) · [MediaAssetCache.swift](../../iosApp/App/Support/MediaAssetCache.swift) · [GoPluginSchema.swift](../../iosApp/Sources/DSHarnessCore/Plugins/GoPluginSchema.swift) · [PluginHubView.swift](../../iosApp/App/Views/PluginHubView.swift) · [AppUpdateChecker.swift](../../iosApp/Sources/DSHarnessCore/Network/AppUpdateChecker.swift) · [DeepLinkRouter.swift](../../iosApp/Sources/DSHarnessCore/Models/DeepLinkRouter.swift) | 原生液态玻璃、离主线程媒体缓存、插件广场、更新与深链 |
| 官网与发布构建 | [index.html](../../index.html) · [en.html](../../en.html) · [download.js](../../download.js) · [app/build.gradle.kts](../../app/build.gradle.kts) · [generate_xcodeproj.py](../../iosApp/scripts/generate_xcodeproj.py) · [verify-docs.mjs](../../scripts/verify-docs.mjs) | 官网分发、地域下载路由、双端构建与文档门禁 |
| 契约测试 | [download.test.cjs](../../tests/download.test.cjs) · [SharedCoreTest.kt](../../shared-core/src/test/kotlin/io/github/hakunm/deepseekharness/shared/SharedCoreTest.kt) · [GoPluginTest.kt](../../app/src/test/java/io/github/hakunm/deepseekharness/plugins/GoPluginTest.kt) · [DeepLinkRouterTest.kt](../../app/src/test/java/io/github/hakunm/deepseekharness/DeepLinkRouterTest.kt) · [DSHarnessCoreTests.swift](../../iosApp/Tests/DSHarnessCoreTests/DSHarnessCoreTests.swift) | 下载路由、令牌同步、插件 fail-closed 与深链单测 |
