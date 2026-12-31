# 产品功能规格总索引

本目录维护 DSHarness Go 的**现态功能规格**。每个文件对应一个稳定业务域，包含产品能力、核心业务规则（阈值、状态、边界）与精准代码落点。

## 按需阅读原则

- 开发或修 Bug 时，先从下表定位所属业务域，**仅读取涉及的 1–2 份文档**，避免把无关业务加载进上下文。
- 全局拓扑、能力扩展点（Capability Seams）、领域词汇与 6 条硬约束见 [系统架构](../ARCHITECTURE.md)。
- 较大新功能或跨端改造前，先在 [需求 PRD](../prd/README.md) 立项对齐；完成后把最终生效规则合回本目录并归档 PRD。

## 业务域导航

| 业务域 | 覆盖功能与主要页面 | 规格文档 | 涉及端 |
|---|---|---|---|
| 对话、Markdown 与分享 | 流式聊天、5 档星光推理、Markdown/LaTeX/表格、内置交付查看器、分享快照卡、对话回放、会话落盘 | [01-chat-markdown-and-share.md](01-chat-markdown-and-share.md) | Android · iOS · shared-core |
| 账号、BYOK 与电脑互联 | BYOK 服务商与本机 Keychain、账号登录注册注销、扫码审批、局域网/同账号中继连电脑、TLS 固定 | [02-account-and-desktop-relay.md](02-account-and-desktop-relay.md) | Android · iOS |
| 实时语音与端侧 AI | 全双工实时语音、两级防自打断、SenseVoice/Kokoro/ZipVoice/OmniVoice、天气地点门控、llama.cpp 与生图 | [03-live-voice-and-local-ai.md](03-live-voice-and-local-ai.md) | Android · iOS · sdnative |
| 工具、工作区与自动化 | 多轮工具沙箱、4 级权限审批、工作区文件与终端、Office 文档、无障碍手机操控、App Intents、定时任务 | [04-tools-workspace-and-automation.md](04-tools-workspace-and-automation.md) | Android · iOS · shared-core |
| 视觉、插件、官网与发布 | 液态玻璃令牌与主题、7 语本地化、插件广场 v2、媒体缓存、官网下载路由、深链、应用内更新与签名打包 | [05-glass-plugins-site-and-release.md](05-glass-plugins-site-and-release.md) | Android · iOS · shared-core · 官网 |

## 快速按界面找文档

| 用户看到的界面或入口 | 查看文档 |
|---|---|
| 聊天主界面、输入框公式预览、思考展开区、表格全屏、分享卡、回放 | [01-chat-markdown-and-share.md](01-chat-markdown-and-share.md) |
| 模型选择、API 供应商配置、账号页、扫码配对与电脑连接 | [02-account-and-desktop-relay.md](02-account-and-desktop-relay.md) |
| 实时语音界面、音色与离线语音包设置、天气/地点条、本地模型与多模态 | [03-live-voice-and-local-ai.md](03-live-voice-and-local-ai.md) |
| 文件库、内置交付查看器、多标签终端、手机操控悬浮岛、已排定任务 | [04-tools-workspace-and-automation.md](04-tools-workspace-and-automation.md) · [01-chat-markdown-and-share.md](01-chat-markdown-and-share.md) |
| 主题与外观、插件广场、设置与更新弹窗、`dsharnessgo.top` 官网 | [05-glass-plugins-site-and-release.md](05-glass-plugins-site-and-release.md) |
