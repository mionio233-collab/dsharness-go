# DSHarness Go — iOS Client (v1.3.3 · Swift 6 + SwiftUI + Native Apple Liquid Glass)

Native iOS 18+ / iOS 26+ client for **DSHarness Go**, engineered with Swift 6 strict concurrency, Apple's native Liquid Glass API (`.glassEffect()` + `GlassEffectContainer` on iOS 26+ with `.ultraThinMaterial` Fresnel fallback on iOS 18–25), Privacy Manifest (`PrivacyInfo.xcprivacy`), and full wire-protocol compatibility with Android `v1.1.0+`, `dsh-go-workspace@0.6.4-desktop.16`, and `dsh-go-plugins` (`schemaVersion = 2`).

## Open & Run in Xcode

1. Open `DSHarnessGo.xcodeproj` in **Xcode 26+**.
2. Select your Apple Developer Team in **Signing & Capabilities** (Bundle ID: `top.dsharnessgo.ios`).
3. Run on a connected iPhone or Simulator and hit **Run (⌘R)**.

## 本地打包与签名

- **Release** 供 GitHub 未签名 IPA 使用，不定义 `APPSTORE`，保留 GitHub 更新检查。安装到真机前需要签名。
- **AppStore** 供 App Store 和 TestFlight 归档，定义 `APPSTORE`，禁用应用内自更新。归档时指定 `-configuration AppStore`。
- **Debug** 保留更新检查。仓库工程不依赖本地二进制，缺少原生语音框架时仍可编译并使用系统语音。
- **WeatherKit** 需要在 Apple Developer 的 Identifiers 中选择与签名一致的显式 App ID，在 Capabilities 和 App Services 两处启用 WeatherKit，保存后重新生成描述文件。使用含 `com.apple.developer.weatherkit` 权限的签名真机包验证。未授权的安装包会显示不可用提示。
- **端侧语音** 在安装了 CMake 的 Mac 上进入 `iosApp`，运行 `./scripts/build_native_voice_ios.sh && python3 scripts/generate_xcodeproj.py`，再编译真机包。在语音设置中按需下载相应模型。框架与 IPA 仅保留在本地。提交工程前在没有 `iosApp/Frameworks/` 的干净工作目录重新生成工程。

## 本地验收

在仓库根目录执行，需安装对应模拟器。无签名构建仅验证编译。

```zsh
# 1. Core 单元测试（SwiftPM）
cd iosApp && swift test

# 2. 确认无本地 Frameworks 时，提交的 Xcode 工程在 Simulator 与真机目标均可干净编译（含 Release 与 AppStore 两种配置）
python3 scripts/generate_xcodeproj.py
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

## Module Overview

- `Sources/DSHarnessCore`: Portable Swift 6 library (`DswGlassTokens`, `DshAccentSystem`, `Localization`, `OpenAIChatClient`, `LocalSandboxToolEngine`, `DesktopGatewayClient`, `AccountClient`, `MediaGenerationClient`, `GoPluginCodec`, `GoPluginMarketplace`, `DeepSeekChatImporter`, `AppUpdateChecker`, `AppleKeychainStore`).
- `App/`: Native SwiftUI views, `PrivacyInfo.xcprivacy`, App Intents, and `BGTaskScheduler` automation runner.
- `scripts/ExportOptions-AppStore.plist`: App Store Connect / TestFlight export configuration.
