# DSHarness Go — iOS Client (v1.2.0 · Swift 6 + SwiftUI + Native Apple Liquid Glass)

Native iOS 18+ / iOS 26+ client for **DSHarness Go**, engineered with Swift 6 strict concurrency, Apple's native Liquid Glass API (`.glassEffect()` + `GlassEffectContainer` on iOS 26+ with `.ultraThinMaterial` Fresnel fallback on iOS 18–25), Privacy Manifest (`PrivacyInfo.xcprivacy`), and full wire-protocol compatibility with Android `v1.1.0+`, `dsh-go-workspace@0.6.4-desktop.16`, and `dsh-go-plugins` (`schemaVersion = 2`).

## Open & Run in Xcode

1. Open `DSHarnessGo.xcodeproj` in **Xcode 16+ / 26+ / 27+**.
2. Select your Apple Developer Team in **Signing & Capabilities** (Bundle ID: `top.dsharnessgo.ios`).
3. Run on a connected iPhone or Simulator and hit **Run (⌘R)**.

## App Store & Sideload Build Flags

- **Release (`APPSTORE` defined)**: Disables in-app GitHub self-update prompts per App Store Review Guideline 2.5.2, enforces `PrivacyInfo.xcprivacy` + `ITSAppUsesNonExemptEncryption = NO`, and links directly to `https://dsharnessgo.top/privacy.html` & `https://dsharnessgo.top/support.html`.
- **Debug / Self-signed builds**: Includes GitHub Releases update checking.

## Command-Line Verification

```sh
# Run Swift 6 unit tests
swift test

# Build iOS Simulator Debug
xcodebuild -project DSHarnessGo.xcodeproj -scheme DSHarnessGo \
  -destination 'generic/platform=iOS Simulator' -configuration Debug build CODE_SIGNING_ALLOWED=NO

# Build iOS arm64 Release (App Store configuration)
xcodebuild -project DSHarnessGo.xcodeproj -scheme DSHarnessGo \
  -destination 'generic/platform=iOS' -configuration Release build CODE_SIGNING_ALLOWED=NO

# Archive for TestFlight / App Store Connect
xcodebuild -project DSHarnessGo.xcodeproj -scheme DSHarnessGo \
  -destination 'generic/platform=iOS' -configuration Release \
  -archivePath build/DSHarnessGo.xcarchive archive
```

## Module Overview

- `Sources/DSHarnessCore`: Portable Swift 6 library (`DswGlassTokens`, `DshAccentSystem`, `Localization`, `OpenAIChatClient`, `LocalSandboxToolEngine`, `DesktopGatewayClient`, `AccountClient`, `MediaGenerationClient`, `GoPluginCodec`, `GoPluginMarketplace`, `DeepSeekChatImporter`, `AppUpdateChecker`, `AppleKeychainStore`).
- `App/`: Native SwiftUI views, `PrivacyInfo.xcprivacy`, App Intents, and `BGTaskScheduler` automation runner.
- `scripts/ExportOptions-AppStore.plist`: App Store Connect / TestFlight export configuration.
