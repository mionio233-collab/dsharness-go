# <需求标题>

> 所属域：[01-chat-markdown-and-share.md](../features/01-chat-markdown-and-share.md) · 目标版本：

## 1. 要做什么 & 不做什么

- **目标**：1–2 句说清要解决的问题与预期结果。
- **不做**：明确本次排除的事项，避免范围蔓延。

## 2. 业务规则与界面要求

- **流程与规则**：关键步骤、阈值、状态变化及异常降级。
- **双端一致与差异**：默认沿用现有液态玻璃风格与 [glass-tokens.json](../../design-tokens/glass-tokens.json)；注明 Android / iOS 差异（无差异写「双端一致」）。

## 3. 涉及模块与数据变更

- Android（`app/` · `shared-core/` · `sdnative/`）：
- iOS（`iosApp/App/` · `iosApp/Sources/DSHarnessCore/`）：
- 共享契约 / 官网 / 构建脚本：

## 4. 验收清单

- [ ] 双端单元测试与编译通过（Gradle / SwiftPM / Xcode 无框架干净编译）。
- [ ] BYOK 密钥本地边界、TLS 固定与文件沙箱安全不受影响。
- [ ] 跑通 `node scripts/verify-docs.mjs` 与 `node --test tests/download.test.cjs`。
- [ ] 已将最终生效规则合回对应 `docs/features/0*.md`，并将本文件移入 `docs/prd/archive/`。
