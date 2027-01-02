# 04 工具沙箱、工作区文件、手机操控与定时自动化

> 所属体系：[功能总索引](README.md) · [系统架构](../ARCHITECTURE.md)

## 1. 功能范围

- **原生统一工具总线与多轮闭环**：支持 OpenAI `tool_calls` 与 Anthropic `tool_use`、4 级任务模式与权限审批卡片、内置办公文档（`.docx`/`.pptx`/`.xlsx`）读写，并预留 `AgentToolProvider` 扩展位供后续接入 Remote MCP / 电脑端 MCP 桥接（当前不含外部 MCP 协议代码）。
- **5 大类免审本机系统能力（双端统一）**：位置与天气（含 3 档定位隐私）、设备状态、日程与提醒读写、系统动作、通讯录只读检索、剪贴板读写（HealthKit / Health Connect 仅保留灰置预留槽位，不引入对应权限或依赖）。
- **工作区与终端**：手机沙箱工作区、用户授权真实文件夹、电脑端远端工作区浏览编辑与多标签内置终端。
- **平台深度操控与定时自动化**：Android 无障碍手机操控（三态液态玻璃悬浮控制岛 + 视觉回退）、iOS `App Intents` 快捷指令，以及带只读门禁的持久化定时自动化任务。

## 2. 核心业务规则

### 原生统一工具总线与 6 组手机能力开关

- **独立开关与默认值（「设置 → 手机能力」）**：
  - `位置与天气`（默认开）：`get_current_location`、`get_weather`、`search_places`；定位隐私三档：`关闭` / `仅城市区级`（默认）/ `精确街道坐标`。**严禁**静默注入位置到 System Prompt，仅在模型按需调用 `get_current_location` 时按档位返回。
  - `设备状态`（默认开）：`get_device_status`（本地时间、时区、电量、充电状态、网络类型、外观模式）。
  - `日程与提醒读写`（默认开）：`read_calendar_events`（默认未来 7 天，上限 20 条）、iOS `read_reminders`（上限 30 条）及创建日程/提醒。
  - `系统动作`（默认开）：地图导航、系统分享、iOS 快捷指令 / Android 闹钟与计时器。
  - `通讯录只读检索`（默认关）：`search_contacts`（按关键字只读匹配，上限 10 条摘要，严禁全量导出）。
  - `剪贴板读写`（默认关）：`read_clipboard` / `write_clipboard`。
- **按需授权与隐私门禁**：关闭的开关既不下发 Schema 也不在设置页触发 OS 弹窗；开启后仅在模型调用该工具时按需申请系统权限，权限缺失时温和返回提示（Android 严禁抛出未捕获 `SecurityException`）。工具返回中的敏感结果受跨轮脱敏保护。

### 权限门禁与文件沙箱边界

- **审批分级**：`只读`拦截变更与敏感读取；`询问`模式下所有文件变更、Office 写入、媒体生成、终端写操作、精确位置读取、通讯录/剪贴板与系统外部动作均须确认卡审批（聊天与实时语音均支持）；`自动/全部允许`放行已开启的本机能力；只读自动化严格禁止任何落盘写入。
- iOS 聊天最多 12 轮、24 次调用，自动化最多 10 轮、20 次调用，实时语音双端最多 4 轮、8 次调用；超限项标为未执行。iOS 询问模式下网页读取要确认，网页搜索与地点检索免确认；切换只读后回复交付仅提供缓存预览。
- iOS 网页读取在响应大小限制内先清理标记再截断，HTML 无正文时报错；搜索取消时停止重试，与验证码跳转分别提示。
- **路径与安全防护**：工具引擎逐级解析真实路径，阻断 `..` 目录穿越、悬空或越界符号链接、`SSRF` 私有网段请求及终端 JSON/命令参数注入；压缩包解压设条目数与总大小上限防炸弹。
- **原子导入**：`SafeFileImporter` 阻止自删除与目录覆盖，同名附件独立唯一命名，先校验后原子落盘。

### 办公文档与平台扩展

- `OfficeDocumentKit` 双端支持原生解析与生成 `.docx` / `.pptx` / `.xlsx`（含演讲者备注、工作表命名规范与文本数字保真）。
- **Android 手机操控**：`PhoneAgentEngine` 结合无障碍树与 Android 11+ 免录屏弹窗截屏，悬浮控制岛支持暂停、长按急停、展开步骤与中途插话，完成后自动回切 App。
- **iOS 沙箱合规**：通过 `DshAppIntents` 暴露快捷指令入口，后台定时任务走 `BGTaskScheduler`。

## 3. 模块与契约映射

| 层 | 入口文件 | 职责 |
|---|---|---|
| Android 工具与本机能力 | [LocalTool.kt](../../app/src/main/java/io/github/hakunm/deepseekharness/local/LocalTool.kt) · [NativeCapabilities.kt](../../app/src/main/java/io/github/hakunm/deepseekharness/local/NativeCapabilities.kt) · [DeviceNativeTools.kt](../../app/src/main/java/io/github/hakunm/deepseekharness/local/DeviceNativeTools.kt) · [PhoneSystemActions.kt](../../app/src/main/java/io/github/hakunm/deepseekharness/local/PhoneSystemActions.kt) · [PhoneControlSection.kt](../../app/src/main/java/io/github/hakunm/deepseekharness/ui/PhoneControlSection.kt) · [OfficeDocumentKit.kt](../../app/src/main/java/io/github/hakunm/deepseekharness/local/OfficeDocumentKit.kt) · [FilesScreen.kt](../../app/src/main/java/io/github/hakunm/deepseekharness/ui/FilesScreen.kt) | 统一原生工具总线、5 大类本机能力、能力开关页、Office 读写与文件页 |
| Android 手机操控与自动化 | [PhoneAgentEngine.kt](../../app/src/main/java/io/github/hakunm/deepseekharness/agent/PhoneAgentEngine.kt) · [PhoneControlService.kt](../../app/src/main/java/io/github/hakunm/deepseekharness/agent/PhoneControlService.kt) · [AutomationEngine.kt](../../app/src/main/java/io/github/hakunm/deepseekharness/automation/AutomationEngine.kt) · [AutomationWorker.kt](../../app/src/main/java/io/github/hakunm/deepseekharness/automation/AutomationWorker.kt) | 无障碍操控、悬浮岛与 WorkManager 调度 |
| 共享模型 | [TimelineModels.kt](../../shared-core/src/main/kotlin/io/github/hakunm/deepseekharness/shared/chat/TimelineModels.kt) · [TerminalModels.kt](../../shared-core/src/main/kotlin/io/github/hakunm/deepseekharness/shared/terminal/TerminalModels.kt) · [WorkspaceOrganization.kt](../../shared-core/src/main/kotlin/io/github/hakunm/deepseekharness/shared/workspace/WorkspaceOrganization.kt) | 执行时间线、多标签终端与工作区组织纯 Kotlin 模型 |
| iOS 工具、能力与自动化 | [LocalToolEngine.swift](../../iosApp/Sources/DSHarnessCore/Tools/LocalToolEngine.swift) · [SystemCapabilitiesView.swift](../../iosApp/App/Views/SystemCapabilitiesView.swift) · [OfficeDocumentKit.swift](../../iosApp/Sources/DSHarnessCore/Tools/OfficeDocumentKit.swift) · [SafeFileImporter.swift](../../iosApp/Sources/DSHarnessCore/Persistence/SafeFileImporter.swift) · [AppStore+Workspace.swift](../../iosApp/App/State/AppStore+Workspace.swift) · [AppStore+Automations.swift](../../iosApp/App/State/AppStore+Automations.swift) · [WorkspaceFilesView.swift](../../iosApp/App/Views/WorkspaceFilesView.swift) · [DshAppIntents.swift](../../iosApp/App/Intents/DshAppIntents.swift) | 统一原生工具总线、本机能力与权限页、安全导入、工作区、自动化与 App Intents |
| 契约测试 | [NativeCapabilitiesTest.kt](../../app/src/test/java/io/github/hakunm/deepseekharness/local/NativeCapabilitiesTest.kt) · [SecurityRemediationTest.kt](../../app/src/test/java/io/github/hakunm/deepseekharness/local/SecurityRemediationTest.kt) · [OfficeDocumentKitTest.kt](../../app/src/test/java/io/github/hakunm/deepseekharness/local/OfficeDocumentKitTest.kt) · [PhoneAgentProtocolTest.kt](../../app/src/test/java/io/github/hakunm/deepseekharness/agent/PhoneAgentProtocolTest.kt) · [AutomationEngineTest.kt](../../app/src/test/java/io/github/hakunm/deepseekharness/automation/AutomationEngineTest.kt) · [DSHarnessCoreTests.swift](../../iosApp/Tests/DSHarnessCoreTests/DSHarnessCoreTests.swift) | 本机能力开关与隐私、沙箱越狱、SSRF、Office、手机协议与自动化单测 |
