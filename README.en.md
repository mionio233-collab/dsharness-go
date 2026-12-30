<p align="center">
  <a href="README.md">简体中文</a> · <b>English</b>
</p>

<p align="center">
  <img src="assets/app-icon-tile.png" width="84" height="84" alt="DSHarness Go">
</p>

<h1 align="center">DSHarness Go</h1>

<p align="center">
  <b>Carry DeepSeek Harness in your pocket</b> — Native Android &amp; iOS (SwiftUI Apple Liquid Glass) clients · No Root · No Linux Emulator
</p>

<p align="center">
  <a href="https://github.com/mionio233-collab/dsharness-go/releases/latest"><img alt="Android 8.0+" src="https://img.shields.io/badge/Android-8.0%2B%20(arm64)-0EA5E9?style=flat-square&logo=android&logoColor=white&labelColor=1E293B"></a>
  <a href="./iosApp"><img alt="iOS 18+ SwiftUI" src="https://img.shields.io/badge/iOS-18%2B%20SwiftUI%20Liquid%20Glass-6366F1?style=flat-square&logo=apple&logoColor=white&labelColor=1E293B"></a>
  <a href="https://github.com/mionio233-collab/dsharness-go/releases/latest"><img alt="Latest v1.3.2" src="https://img.shields.io/badge/Release-v1.3.2%20(iOS)-2563EB?style=flat-square&labelColor=1E293B"></a>
  <a href="https://github.com/mionio233-collab/dsh-go-plugins"><img alt="Plugin Hub" src="https://img.shields.io/badge/Plugins-Schema%20v2%20Liquid%20Glass-0284C7?style=flat-square&labelColor=1E293B"></a>
  <a href="https://github.com/Xiamen-Menggenda-Technology-Co-Ltd/DSH-Go-workspace-site/releases/tag/plugin-v0.6.4-desktop.16"><img alt="Desktop Plugin" src="https://img.shields.io/badge/Desktop%20Plugin-0.6.4--desktop.16-0F766E?style=flat-square&labelColor=1E293B"></a>
</p>

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="assets/showcase/hero-dark.jpg">
    <img src="assets/showcase/hero-light.jpg" alt="DSHarness Go Liquid Glass UI, reasoning effort slider, and plugin marketplace" width="100%">
  </picture>
</p>

<br>

<h3 align="center">Download DSHarness Go (iOS v1.3.2 / Android v1.1.0)</h3>

<p align="center">
  <a href="https://testflight.apple.com/join/v1gJrgH4"><img alt="Join iOS TestFlight Beta" src="https://img.shields.io/badge/iOS%20TestFlight-Public%20Beta-007AFF?style=for-the-badge&logo=apple&logoColor=white&labelColor=1E293B"></a>&emsp;<a href="https://github.com/mionio233-collab/dsharness-go/releases/latest"><img alt="Download on GitHub Releases" src="https://img.shields.io/badge/GitHub%20Releases-Android%20APK%20%2F%20iOS%20IPA-0EA5E9?style=for-the-badge&logo=github&logoColor=white&labelColor=1E293B"></a>&emsp;<a href="https://dsharnessgo.top/en.html"><img alt="Official Website" src="https://img.shields.io/badge/dsharnessgo.top-Official%20Site-2563EB?style=for-the-badge&labelColor=1E293B"></a>
</p>

<p align="center">
  <sub>Android 8.0+ (arm64-v8a) · iOS 18+ / iOS 26 (Swift 6 + SwiftUI Liquid Glass, TestFlight Public Beta &amp; International App Store US$2.99) · <a href="./iosApp/README.md">iOS Build Guide</a> · <a href="https://dsharnessgo.top/privacy.html">Privacy Policy</a></sub>
</p>

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="assets/showcase/ios-showcase-dark.jpg">
    <img src="assets/showcase/ios-showcase-light.jpg" alt="DSHarness Go iOS native Apple Liquid Glass UI, Starlight model picker, 5+N theme workshop, and dark terminal" width="100%">
  </picture>
</p>

---

## Highlights in v1.3.2 (iOS)

WeatherKit forecasts require a signed entitlement. MapKit place cards, desktop certificate validation and seven-language UI coverage have been updated. Build native voice frameworks locally using the [iOS guide](./iosApp/README.md).

The signed Android APK is **v1.1.0**. The public Android source is **1.0.12**. Available iOS binaries vary by channel.

## Highlights in v1.3.1 (iOS)

- **Native Offline LaTeX Math & Photo-Style Formula Confirmation**: Synchronous CoreText/CoreGraphics math engine across assistant replies, composer preview, user bubbles, and Markdown tables; multi-line bare LaTeX renders as one crisp horizontally scrollable equation; one-tap **"Confirm Formula"** converts pasted LaTeX into a photo-style capsule chip and clears the input box so you can ask follow-up questions freely.
- **Ultra-Low-Latency Full-Duplex Live Voice**: On-device OmniVoice Metal GPU, Sherpa-ONNX Kokoro INT8, and 5-language SenseVoice ASR with interactive weather & multi-map place cards; peak-adaptive VAD endpointing (`0.52s` / `0.34s` on punctuation), silent Metal pipeline warmup, and Task-mode Live Voice hiding.
- **120Hz ProMotion Plugin Hub & Data-Safety Overhaul**: Background SHA-256 image hashing & pre-baking, Metal-cached aurora/gradient layers, body-before-index `ConversationDiskStore` with v3 deletion tombstones, atomic file/model importers, and monotonic `accountTokenVersion` guards against concurrent token regression.

## Highlights in v1.2.0

- **Native iOS SwiftUI Client (`iosApp/` — Now Open Source)**: Built with Swift 6 strict concurrency, native iOS 26 `.glassEffect()` + iOS 18+ optical fallback, 5-tier Starlight reasoning slider (`Off / Low / Medium / High / Ultra`), multi-turn OpenAI & Anthropic tool-calling loop with bottom-docked approval cards, 5+N Liquid Glass theme gallery with 3-tier density, built-in HTML/SVG/PDF/Office/ZIP viewers & in-app browser, `PrivacyInfo.xcprivacy`, App Intents, and full desktop pairing parity.

- **Apple Liquid Glass Design System**: Adaptive 3-tier optical pipeline (AGSL `RuntimeShader` on Android 13+, `RenderEffect` blur on Android 12, graceful fallback on older devices) with Light/Dark themes, Classic Minimal switch, 4 official launcher icons, and Slim Mode.
- **Built-in File & Media Viewer Suite**: Open delivered HTML pages (with live render / source toggle), images, videos, audio, code, Markdown, and tables directly inside the app — plus one-tap Liquid Glass share cards.
- **Phone Control 2.0**: 3-state floating Liquid Glass Control Island (`Capsule ↔ Card ↔ Edge Ball`) with pause/resume, long-press emergency stop, live step timeline, mid-task interjection, Android 11+ zero-prompt accessibility screenshots, benign popup auto-dismiss, and accessibility-free system intents (alarms, timers, calendar, navigation, share). Passwords, OTPs, and payments are always blocked and handed back to the user.
- **Standalone On-Device + Desktop Remote**: Run your own OpenAI/Anthropic/DeepSeek-compatible providers or fully offline `llama.cpp` / `stable-diffusion.cpp` models on-device, or pair seamlessly with desktop DeepSeek Harness via [`dsh-go-workspace`](https://github.com/Xiamen-Menggenda-Technology-Co-Ltd/DSH-Go-workspace-site/releases/tag/plugin-v0.6.4-desktop.16) (`0.6.4-desktop.16` with DSH 0.3 / React 19 support, interactive `questions` sync, and Liquid Glass control panels).
- **Plugin Hub (`schemaVersion = 2`) & In-App Updates**: Install Liquid Glass material presets, Deepy & Whale Girl 4-state desktop pets (with optional system overlay), thinking animations, and dynamic themes from [`dsh-go-plugins`](https://github.com/mionio233-collab/dsh-go-plugins), plus automatic GitHub Releases update checks.

## Legal Notice

**DeepSeek Harness (DSH)** and its trademarks belong to DeepSeek. DSHarness Go is an independent third-party mobile ecosystem client and is **not** an official DeepSeek product. This repository hosts public documentation, showcase screenshots, open-source Android client code ([AGPL-3.0](./LICENSE), [Building Guide](./docs/BUILDING.md)), and signed APK releases. See [CHANGELOG.md](CHANGELOG.md) and [Terms](https://dsharnessgo.top/terms.html).
