# 04 工具沙箱、工作区文件、手机操控与定时自动化

> 所属体系：[功能总索引](README.md) · [系统架构](../ARCHITECTURE.md)

## 1. 功能范围

- **多轮 Agent 工具闭环**：支持 OpenAI `tool_calls` 与 Anthropic `tool_use`、4 级任务模式与权限审批卡片、内置办公文档（`.docx`/`.pptx`/`.xlsx`）读写。
- **工作区与终端**：手机沙箱工作区、用户授权真实文件夹、电脑端远端工作区浏览编辑与多标签内置终端。
- **平台系统能力**：Android 无障碍手机操控（三态液态玻璃悬浮控制岛 + 视觉回退）；iOS 系统直达动作（日历、提醒事项、地图、分享、快捷指令 `App Intents`）。
- **定时自动化任务**：按计划触发对话/检查任务，支持只读门禁与持久化调度。

## 2. 核心业务规则

### 权限门禁与文件沙箱边界

- **审批分级**：Ask 模式下所有文件创建/修改/删除、Office 文档写入、媒体生成与终端写操作均须用户审批；只读自动化严格禁止任何落盘写入。
- iOS 先校验任务允许的写入与联网范围。范围内按当前权限审批，询问模式下网页读取要确认，网页搜索与地点检索免确认。切换只读后回复交付仅提供缓存预览。
- iOS 聊天最多 12 轮、24 次调用，自动化最多 10 轮、20 次调用。超限项标为未执行，追加一轮无工具汇总。最终无正文也无可用交付时按失败处理。
- iOS 网页读取在响应大小限制内先清理标记再截断，HTML 无正文时报错。搜索取消时停止重试，与验证码跳转分别提示。
- **路径与安全防护**：工具引擎逐级解析真实路径，阻断 `..` 目录穿越、悬空或越界符号链接、`SSRF` 私有网段请求及终端 JSON/命令参数注入；压缩包解压设条目数与总大小上限防炸弹。
- **原子导入**：`SafeFileImporter` 阻止自删除与目录覆盖，同名附件独立唯一命名，先校验后原子落盘。

### 办公文档与平台扩展

- `OfficeDocumentKit` 双端支持原生解析与生成 `.docx` / `.pptx` / `.xlsx`（含演讲者备注、工作表命名规范与文本数字保真）。
- **Android 手机操控**：`PhoneAgentEngine` 结合无障碍树与 Android 11+ 免录屏弹窗截屏，悬浮控制岛支持暂停、长按急停、展开步骤与中途插话，完成后自动回切 App。
- **iOS 沙箱合规**：通过 `DshAppIntents` 暴露快捷指令入口，后台定时任务走 `BGTaskScheduler`。

## 3. 模块与契约映射

| 层 | 入口文件 | 职责 |
|---|---|---|
| Android 工具与办公 | [LocalTool.kt](../../app/src/main/java/io/github/hakunm/deepseekharness/local/LocalTool.kt) · [OfficeDocumentKit.kt](../../app/src/main/java/io/github/hakunm/deepseekharness/local/OfficeDocumentKit.kt) · [FilesScreen.kt](../../app/src/main/java/io/github/hakunm/deepseekharness/ui/FilesScreen.kt) | 沙箱工具执行、Office 读写与工作区文件页 |
| Android 手机操控与自动化 | [PhoneAgentEngine.kt](../../app/src/main/java/io/github/hakunm/deepseekharness/agent/PhoneAgentEngine.kt) · [PhoneControlService.kt](../../app/src/main/java/io/github/hakunm/deepseekharness/agent/PhoneControlService.kt) · [AutomationEngine.kt](../../app/src/main/java/io/github/hakunm/deepseekharness/automation/AutomationEngine.kt) · [AutomationWorker.kt](../../app/src/main/java/io/github/hakunm/deepseekharness/automation/AutomationWorker.kt) | 无障碍操控、悬浮岛与 WorkManager 调度 |
| 共享模型 | [TimelineModels.kt](../../shared-core/src/main/kotlin/io/github/hakunm/deepseekharness/shared/chat/TimelineModels.kt) · [TerminalModels.kt](../../shared-core/src/main/kotlin/io/github/hakunm/deepseekharness/shared/terminal/TerminalModels.kt) · [WorkspaceOrganization.kt](../../shared-core/src/main/kotlin/io/github/hakunm/deepseekharness/shared/workspace/WorkspaceOrganization.kt) | 执行时间线、多标签终端与工作区组织纯 Kotlin 模型 |
| iOS 工具、工作区与自动化 | [LocalToolEngine.swift](../../iosApp/Sources/DSHarnessCore/Tools/LocalToolEngine.swift) · [OfficeDocumentKit.swift](../../iosApp/Sources/DSHarnessCore/Tools/OfficeDocumentKit.swift) · [SafeFileImporter.swift](../../iosApp/Sources/DSHarnessCore/Persistence/SafeFileImporter.swift) · [AppStore+Workspace.swift](../../iosApp/App/State/AppStore+Workspace.swift) · [AppStore+Automations.swift](../../iosApp/App/State/AppStore+Automations.swift) · [WorkspaceFilesView.swift](../../iosApp/App/Views/WorkspaceFilesView.swift) · [DshAppIntents.swift](../../iosApp/App/Intents/DshAppIntents.swift) | 沙箱工具、安全导入、工作区绑定、自动化与 App Intents |
| 契约测试 | [SecurityRemediationTest.kt](../../app/src/test/java/io/github/hakunm/deepseekharness/local/SecurityRemediationTest.kt) · [OfficeDocumentKitTest.kt](../../app/src/test/java/io/github/hakunm/deepseekharness/local/OfficeDocumentKitTest.kt) · [PhoneAgentProtocolTest.kt](../../app/src/test/java/io/github/hakunm/deepseekharness/agent/PhoneAgentProtocolTest.kt) · [AutomationEngineTest.kt](../../app/src/test/java/io/github/hakunm/deepseekharness/automation/AutomationEngineTest.kt) · [DSHarnessCoreTests.swift](../../iosApp/Tests/DSHarnessCoreTests/DSHarnessCoreTests.swift) | 沙箱越狱、SSRF、Office 兼容、手机协议与自动化单测 |
