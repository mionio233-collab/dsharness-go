# DSHarness Go — iOS Architecture Handoff Contract

This directory holds the generated SwiftUI design tokens and cross-platform handoff specification prepared during the Android optimization phase so the upcoming iOS client can launch with maximum code reuse and native Apple Liquid Glass fidelity.

## 1. Shared Assets Already Ready for iOS

| Layer | Source in Repo | How iOS Consumes It |
| :--- | :--- | :--- |
| **Liquid Glass Design Tokens** | `design-tokens/glass-tokens.json` → `ios-contract/DswGlassTokens.swift` | Generated via `python3 scripts/generate-design-tokens.py`. Maps 1:1 to SwiftUI iOS 26 `.glassEffect(.regular / .clear, in: shape)` and iOS 17–25 Metal `.layerEffect` fallback. |
| **Pure-Kotlin Shared Core** | `:shared-core` (`shared-core/`) | Zero `android.*` imports. Contains glass specs/overrides, `PlatformCapabilities.ios(majorVersion)`, `FeatureCatalog`, `ChatQueueState`, `ExecutionTimelineSnapshot`, `TerminalTab`, `WorkspaceOrganizationState`, and `DeepSeekChatImporter`. Ready to add `iosArm64()` / `iosSimulatorArm64()` KMP targets to emit `DshSharedCore.xcframework`. |
| **Plugin v2 Contract** | `scripts/validate-dshgo-plugin.py` | Data-only fail-closed JSON contract (`schemaVersion 1..2`, including `glassPreset` & `composerChips`) validated identically across Android & iOS. |
| **On-Device AI C-ABI** | `app/src/main/cpp/dsh-inference-capi.h` | Pure C-ABI interface for `llama.cpp` + `stable-diffusion.cpp`. iOS binds via Swift C-Interop with `GGML_METAL=ON` and Jetsam memory guards. |

## 2. SwiftUI Liquid Glass Mapping Guide (iOS 26+)

- `DswGlassSurface` / `DswGlassCard` → `.glassEffect(.regular, in: RoundedRectangle(cornerRadius: ...))`
- `DswGlassButton` (`clear` / `tinted`) → `.glassEffect(.clear.interactive())` / `.glassEffect(.regular.tint(accent).interactive())`
- `DswGlassActionButton` / `DswGlassPillGroup` → `GlassEffectContainer(spacing: ...)` with `.glassEffectID(...)` for native fluid droplet merging
- `DswGlassTabs` / `DswGlassLens` → matchedGeometryEffect inside `GlassEffectContainer`
- `ExecutionTimelineBar` → Mirror active turn phase & elapsed timer to **Dynamic Island / Live Activities (`ActivityKit`)**!
