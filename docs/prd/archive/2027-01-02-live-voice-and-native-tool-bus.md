# 双端实时语音体验升级与原生统一工具总线

> 所属域：[03-live-voice-and-local-ai.md](../../features/03-live-voice-and-local-ai.md) · [04-tools-workspace-and-automation.md](../../features/04-tools-workspace-and-automation.md) · 目标版本：v1.3.3

## 1. 要做什么 & 不做什么

- **目标**：双端（iOS / Android）同步建设薄而强类型的原生统一工具总线，补齐 5 大类免后台审核本机系统能力（含按需定位精度分级与天气工具），彻底去除实时语音天气/地点硬编码正则快路径以实现用户气泡即显与工具直通，修复连续语音早切拆句并落地 5 项语音排查优化。
- **不做**：本轮不实现外部 MCP 协议（Remote MCP 与电脑端 `stdio` MCP 桥接留待下版本，仅在原生总线预留 `AgentToolProvider` 边界）；不添加 Apple HealthKit entitlement 或 Android Health Connect 依赖（仅在设置页保留灰置槽位，留待单独发版过审）。
- **工程边界**：仅在网络响应、JSON 工具参数、持久化与 OS 权限边界校验输入，内部信任强类型；沿既有工具、天气、地点与语音引擎扩展，禁止新增空抽象层或防御性分支堆砌。

## 2. 业务规则与界面要求

### 2.1 原生统一工具总线与 5 大类本机能力（双端一致）

- **能力独立开关与默认值（「设置 → 手机能力」）**：
  - `位置与天气`（**默认开**）：提供 `get_current_location`、`get_weather`、`search_places`。定位隐私精度三档：`关闭` / `仅城市区级`（**默认**）/ `精确街道坐标`。**严禁**将位置静默注入 System Prompt；仅模型按需调用 `get_current_location` 时按档位返回（`仅城市区级`仅返回国家/省/市/区，`精确街道坐标`含街道与坐标，`关闭`直接拒绝）。`get_weather` 透传原生天气卡快照。
  - `设备状态`（**默认开**）：提供 `get_device_status`（本地时间、时区、电量、充电状态、网络类型、外观模式）。
  - `日程与提醒读写`（**默认开**）：提供 `read_calendar_events`（默认未来 7 天，上限 20 条）、`read_reminders`（iOS 上限 30 条）及既有创建日程/提醒动作。
  - `系统动作`（**默认开**）：地图导航、系统分享、iOS 快捷指令 / Android 闹钟与计时器。
  - `通讯录只读检索`（**默认关**）：提供 `search_contacts`（按关键字只读匹配，上限 10 条摘要，严禁全量导出）。
  - `剪贴板读写`（**默认关**）：提供 `read_clipboard` / `write_clipboard`。
  - **预留槽位**：Apple HealthKit / Android Health Connect 灰置展示「后续版本开放」，不申请对应签名权限或 SDK 依赖。
- **权限申请与 4 级审批**：未开启开关的工具不下发 Schema；开启后仅在模型调用该工具时按需触发 OS 运行时授权，权限缺失时温和返回提示（Android 严禁抛出未捕获 `SecurityException`）。执行期统一走既有 4 级权限：`只读`拦截变更与敏感读取、`询问`在聊天和语音页弹确认卡、`自动/全部允许`直接执行。

### 2.2 实时语音去正则化、防拆句与 5 项排查优化（双端一致）

- **统一工具调用与气泡即显**：废除实时语音天气/地点硬编码正则快路径，所有发言提交瞬间即刻上屏用户气泡，并走统一工具总线（语音单轮上限 `4` 轮 / `8` 次调用，保留低延迟 `effort = off`、快速模型路由与 `1,024` token 上限）；工具返回天气/地点照常渲染原生卡片；执行期间在语音流/胶囊展示工具状态；`询问`模式在底部玻璃胶囊上方弹紧凑审批卡并暂停复听；若 BYOK 中转或模型因不支持 `tools`（如 HTTP `400`）在未输出正文前失败，自动剥离 `tools` 重试一次并轻提示。
- **语义自适应断句（根治一句话拆两句）**：彻底取消 Apple 临时句号 `。` 将静音阈值压至 `0.34s` 的早切逻辑；双端断句节奏三档统一为 `快速 0.65s` / `标准 0.90s`（**默认**）/ `从容 1.25s`；句尾命中悬空连接词或未完引导词（如「然后/但是/那个/就是/我想问/帮我查/请问」及逗号/顿号/冒号）延长至 `max(base, 1.20s)`；句尾明确问号/感叹号且非悬空（时长 ≥ `0.60s`）缩至 `min(base, 0.65s)`；放宽句尾轻声能量衰减门限；双端单轮最长连续发言统一对齐 **`25s`**。
- **`1.2s` 续说合并窗**：提交语音后 `1.2s` 内且 AI 尚未实际出声前，若用户立刻继续说话，取消刚发出的半截请求与空助手占位，把新旧语音合并回**同一条用户气泡**重发，避免拆成两条消息。
- **纯「停」本地控制指令**：单说「停 / 停一下 / 别说了 / 不要说了 / 打住 / 闭嘴 / stop / stop talking」仅立即本地停播并回到安静聆听，不生成用户气泡、不发给模型；若带后续意图（如「停一下，上海明天天气怎么样」），剥离前缀后正常发送。
- **匿名本机诊断日志与时延观测**：环形缓冲（上限 `500` 条，按需持久化）仅记录相对时间 `relMs`、匿名轮次号 `turnSeq`、事件与断句/停止原因、字符数 `charCount`、单句时长 `utteranceMs`、队列深度 `queueDepth`、合成排队耗时 `synthWaitMs` 与首段播报时延 `firstAudioMs`——**严禁记录对话正文、录音、定位或密钥**。双端语音设置页提供开关、一键导出与一键清空；本轮暂不硬砍预合成并发窗口，先基于诊断数据观测。
- **双端一致与差异**：界面沿用液态玻璃风格与 [glass-tokens.json](../../../design-tokens/glass-tokens.json)。差异仅限平台原生能力映射：iOS 含 `read_reminders` 与快捷指令、WeatherKit 天气与 `NSContactsUsageDescription`；Android 含闹钟/计时器、内置天气与 `READ_CALENDAR` / `READ_CONTACTS`。

## 3. 涉及模块与数据变更

- **iOS**：[LocalToolEngine.swift](../../../iosApp/Sources/DSHarnessCore/Tools/LocalToolEngine.swift)、[VoiceModels.swift](../../../iosApp/Sources/DSHarnessCore/Models/VoiceModels.swift)、[ChatFollowUpAdvisor.swift](../../../iosApp/Sources/DSHarnessCore/Models/ChatFollowUpAdvisor.swift)、[AppStore+Chat.swift](../../../iosApp/App/State/AppStore+Chat.swift)、[SystemCapabilitiesView.swift](../../../iosApp/App/Views/SystemCapabilitiesView.swift)、[NativeVoiceRecorder.swift](../../../iosApp/App/Views/NativeVoiceRecorder.swift)、[LiveVoiceExperienceView.swift](../../../iosApp/App/Views/LiveVoiceExperienceView.swift)、[MultimodalSettingsView.swift](../../../iosApp/App/Views/MultimodalSettingsView.swift) 及 7 语表与 `Info.plist`。
- **Android**：新增 `NativeCapabilities.kt` 与 `DeviceNativeTools.kt`；更新 [LocalTaskMode.kt](../../../app/src/main/java/io/github/hakunm/deepseekharness/local/LocalTaskMode.kt)、[LocalPermission.kt](../../../app/src/main/java/io/github/hakunm/deepseekharness/ui/LocalPermission.kt)、[LocalModeController.kt](../../../app/src/main/java/io/github/hakunm/deepseekharness/ui/LocalModeController.kt)、[PhoneControlSection.kt](../../../app/src/main/java/io/github/hakunm/deepseekharness/ui/PhoneControlSection.kt)、[LiveVoiceModels.kt](../../../app/src/main/java/io/github/hakunm/deepseekharness/voice/LiveVoiceModels.kt)、[OnDeviceSenseVoiceAsr.kt](../../../app/src/main/java/io/github/hakunm/deepseekharness/voice/OnDeviceSenseVoiceAsr.kt)、[AndroidLiveVoiceEngine.kt](../../../app/src/main/java/io/github/hakunm/deepseekharness/voice/AndroidLiveVoiceEngine.kt)、[LiveVoiceExperienceScreen.kt](../../../app/src/main/java/io/github/hakunm/deepseekharness/ui/voice/LiveVoiceExperienceScreen.kt)、[LiveVoiceSettingsScreen.kt](../../../app/src/main/java/io/github/hakunm/deepseekharness/ui/voice/LiveVoiceSettingsScreen.kt) 与 `AndroidManifest.xml`。

## 4. 真机对照复测基准（供全部完成后真机复测使用）

固定相同城市、音量与测试语料，开启匿名诊断日志导出，每次只变一个音频通道条件对比以下指标：

| 对照组 | 音频条件 | 核心观测指标（来自匿名诊断日志） | 通过基线 |
|---|---|---|---|
| A · 外放标准打断 | 手机外放 + 标准防误触 | 误触发率、回声拦截数、首词保留率、打断耗时 | 静默播报 0 误触发；插话后保留首词 |
| B · 蓝牙耳机 | 蓝牙耳机 + 灵敏/标准打断 | 误触发率、打断耗时、路由切换恢复 | 切耳机无卡死，打断耗时稳定 |
| C · 仅点击打断 | 外放 + 仅点击打断 | 拆句率（`utterance_merged`）、`>25s` 长句分布、合成排队 `synthWaitMs` 与首段时延 `firstAudioMs` | 带停顿整句仅 1 条气泡；纯「停」0 误发请求 |

## 5. 验收清单

- [x] iOS SwiftPM 单测、iOS 模拟器 `DSHarnessGoTests` 与无框架 Release 编译全部通过。
- [x] Android `:shared-core:test`、`:app:testDebugUnitTest`、`:app:assembleDebug` 与模拟器安装启动冒烟通过。
- [x] BYOK 密钥与位置隐私边界、无 `iosApp/Frameworks/` 干净克隆与沙箱防护不受影响。
- [x] `node scripts/verify-docs.mjs` 与 `node --test tests/download.test.cjs` 通过。
- [x] 全部完成后合回 [03-live-voice-and-local-ai.md](../../features/03-live-voice-and-local-ai.md) 与 [04-tools-workspace-and-automation.md](../../features/04-tools-workspace-and-automation.md)，并将本 PRD 归档至 `docs/prd/archive/`。
