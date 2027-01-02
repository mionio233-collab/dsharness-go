# 03 实时语音、端侧神经语音、天气地点与本地推理

> 所属体系：[功能总索引](README.md) · [系统架构](../ARCHITECTURE.md)

## 1. 功能范围

- **全双工实时语音（Live Voice）**：边说边听、分句流式播报、外放双重防自回声、统一原生工具直通、语义防拆句、语音/打字/补图无缝切换、独立语音模型自动路由（优先快响应 Flash 模型）。
- **纯离线端侧神经语音**：免 Google 服务与语音 API Key，按需下载 SenseVoice 识别（中/英/日/韩/粤）、Kokoro 103 音色、ZipVoice 零样本克隆与 iOS OmniVoice Metal。
- **实时天气、地点与联网搜索**：天气交互卡片、地点检索与地图导航跳转、文本聊天 `web_search` 与严格门控的紧凑单行地点条。
- **端侧推理与生图**：Android `llama.cpp`（GGUF）本地对话、`sdnative/` 独立进程 `stable-diffusion.cpp` 生图、模型断点续传与完整性校验。

## 2. 核心业务规则

### 实时语音工具直通、防拆句与交互边界

- **统一工具直通与气泡即显**：废除实时语音天气/地点硬编码正则快路径，用户气泡在提交瞬间即刻上屏；语音对话统一走原生工具总线（单轮上限 `4` 轮 / `8` 次调用，保留 `effort = off`、快速模型路由与 `1,024` token 上限），天气与地点工具照常渲染原生卡片；执行期间展示工具状态，`询问`模式在底部玻璃胶囊上方弹紧凑审批卡并暂停复听；中转/模型不支持 `tools`（HTTP `400`/`422`）且尚未产生有效正文前自动剥离 `tools` 重试一次并轻提示。
- **语义自适应断句（防拆句）**：取消 Apple 临时句号 `。` 的 `0.34s` 早切；双端断句节奏三档统一为 `快速 0.65s` / `标准 0.90s`（默认）/ `从容 1.25s`；句尾命中悬空连接词/未完引导词（如「然后/但是/那个/就是/我想问/帮我查/请问」及逗号/顿号/冒号）延至 `max(base, 1.20s)`；非悬空强句末标点（`？?！!` 且时长 ≥ `0.60s`）缩至 `min(base, 0.65s)`；放宽句尾轻声衰减门限；双端单轮最长连续发言统一对齐 `25s`。
- **`1.2s` 续说合并窗**：提交语音后 `1.2s` 内且 AI 尚未实际出声及尚未执行工具前，继续说话会取消半截请求与空助手占位，合并回同一条用户气泡重发；手输文字与语音续说双向隔离，不互相合并。
- **纯「停」本地控制**：单说停播口令（如「停 / 停一下 / 别说了 / 不要说了 / 打住 / 闭嘴 / stop / stop talking」）仅立即本地停播并回到安静聆听，不生成用户气泡、不发模型；带后续意图（如「停一下，上海明天天气怎么样」）剥离停播前缀后独立新轮发送，正常句（「喂猫要注意什么」「Wait for me」「Quiet places near me」）不被误删。

### 双重防自回声与原生语音构建

- **强双重防自回声与静默丢弃**：通讯音频路由 + 硬件 AEC/NS + iOS 禁用 VPIO AGC（避免软降音被自动增益抵消）+ 物理软降音比值校验（Android `130ms` 稳定窗口）+ 播报前预写入完整当前播放段与前文末 `80` 字回声参考（播放期参考为空时仅放行明确停播/打断口令）+ `LiveVoiceBargeInFilter` 内容门控（纯停播优先按近 `80` 字判定、先整句后剥离、阿拉伯数字/中文数词与常用单位归一、CJK 拼音音节同音匹配与 `0.65` 2-gram 阈值保护真实追问）+ 提交前终审回声拦截；命中自回声后静默丢弃并回到安静聆听，不上屏、不发模型、不弹提示；播报自然结束保留末 `160` 字 `3.5s` 尾音回声防护窗并延迟 `450ms` 恢复远场聆听，插话停播后收紧预录回取窗口（iOS ≤ `1.1s` 且在音频采集入口排空停播后 `80ms` 扬声器尾音，Android ≤ `1.44s`）；仅保留原生控制台调试日志（`[DSH-LIVE]`），不提供用户态诊断开关与导出；与后台流式保活互斥。
- iOS 的 SenseVoice 按实际发声帧计时，预录和尾静音不计入；底噪持续时要求转写稳定 `0.85s`，过滤纯标点与孤立的 “The”；普通聆听预录 `0.85s`，思考期续说最多回取 `2.0s`。外放降音前后比较未截幅线性能量，能量衰减后隔 `0.20s` 可重试，内容判为回声时冷却 `0.45s`；普通插话先停声、确认新输入后再取消旧流。
- iOS 流式朗读遇到转调或重置标签先送出待合并短句，跨增量 Markdown 链接未闭合时暂缓朗读网址；OmniVoice 使用原有角色与参考音频，朗读文本不含控制标签。
- **原生语音诚实化**：iOS 干净仓库不含 `iosApp/Frameworks/*.xcframework/`，无本地框架时正常编译并回退系统语音；本地运行 [build_native_voice_ios.sh](../../iosApp/scripts/build_native_voice_ios.sh) 后自动启用真机 OmniVoice Metal / Sherpa-ONNX，并应用 [GGUF 释放补丁](../../iosApp/scripts/omnivoice-gguf-fd.patch) 避免重复关闭文件描述符。

### 联网搜索、地点门控与天气地图

- **工具门控**：通用资讯与公司调研默认走 `web_search`（Bing RSS + DuckDuckGo 回退）；显式拒绝地图（如「不要调用地图工具」）时不下发 `search_places` 并在执行层兜底拦截导航与地点检索。
- **主聊紧凑呈现**：文本聊天移除发送前抢跑定位与嵌套 LLM enrich，单轮最多 1 次地点检索，结果以默认折叠的 `ChatCompactPlacesBar` 呈现，点击展开后支持高德/百度/腾讯/Google/Apple 地图跳转（修正 GCJ-02 坐标）。
- **天气来源**：iOS 使用 Apple WeatherKit（缺少签名权限时明确提示不可用）；Android 兼容内置天气服务。

### 端侧模型下载与独立生图进程

- 模型下载支持 HuggingFace / 国内镜像断点续传，仅接受 HTTP `200`/`206`，切换镜像源前清理旧 `.part`；导入与落盘前经 `GGUFIntegrityValidator` 校验魔数与完整性。
- Android 端侧生图运行于独立进程（`sdnative`），检测纯色空图并在 GPU 异常时回退 CPU 并记忆兼容状态，生图前先释放聊天模型显存。

## 3. 模块与契约映射

| 层 | 入口文件 | 职责 |
|---|---|---|
| Android 语音与地图 | [AndroidLiveVoiceEngine.kt](../../app/src/main/java/io/github/hakunm/deepseekharness/voice/AndroidLiveVoiceEngine.kt) · [LiveVoiceModels.kt](../../app/src/main/java/io/github/hakunm/deepseekharness/voice/LiveVoiceModels.kt) · [OnDeviceSenseVoiceAsr.kt](../../app/src/main/java/io/github/hakunm/deepseekharness/voice/OnDeviceSenseVoiceAsr.kt) · [OnDeviceNeuralTts.kt](../../app/src/main/java/io/github/hakunm/deepseekharness/voice/OnDeviceNeuralTts.kt) · [LiveVoiceExperienceScreen.kt](../../app/src/main/java/io/github/hakunm/deepseekharness/ui/voice/LiveVoiceExperienceScreen.kt) · [LiveVoiceSettingsScreen.kt](../../app/src/main/java/io/github/hakunm/deepseekharness/ui/voice/LiveVoiceSettingsScreen.kt) · [LiveWeatherService.kt](../../app/src/main/java/io/github/hakunm/deepseekharness/voice/LiveWeatherService.kt) · [LivePlaceModels.kt](../../app/src/main/java/io/github/hakunm/deepseekharness/voice/LivePlaceModels.kt) | 实时语音统一工具、防拆句/续说合并/纯停、双重防自回声与天气地点 |
| Android 本地推理/生图 | [LocalLlamaCppClient.kt](../../app/src/main/java/io/github/hakunm/deepseekharness/local/LocalLlamaCppClient.kt) · [GGUFIntegrityValidator.kt](../../app/src/main/java/io/github/hakunm/deepseekharness/local/GGUFIntegrityValidator.kt) · [llama-jni.cpp](../../app/src/main/cpp/llama-jni.cpp) · [dsh-inference-capi.h](../../app/src/main/cpp/dsh-inference-capi.h) · [sd-jni.cpp](../../sdnative/src/main/cpp/sd-jni.cpp) | GGUF 校验、llama.cpp 与独立进程 stable-diffusion.cpp JNI |
| iOS 语音与卡片 | [AppStore+Voice.swift](../../iosApp/App/State/AppStore+Voice.swift) · [VoiceModels.swift](../../iosApp/Sources/DSHarnessCore/Models/VoiceModels.swift) · [OnDeviceVoiceEngine.swift](../../iosApp/App/Views/OnDeviceVoiceEngine.swift) · [NativeVoiceRecorder.swift](../../iosApp/App/Views/NativeVoiceRecorder.swift) · [LiveVoiceExperienceView.swift](../../iosApp/App/Views/LiveVoiceExperienceView.swift) · [MultimodalSettingsView.swift](../../iosApp/App/Views/MultimodalSettingsView.swift) · [LiveWeatherService.swift](../../iosApp/Sources/DSHarnessCore/Models/LiveWeatherService.swift) · [LivePlaceModels.swift](../../iosApp/Sources/DSHarnessCore/Models/LivePlaceModels.swift) | 全双工语音统一工具、语义防拆句、双重防自回声、OmniVoice/Sherpa 与 WeatherKit/MapKit 卡片 |
| iOS 本地模型与构建 | [AppStore+LocalModelsAndMedia.swift](../../iosApp/App/State/AppStore+LocalModelsAndMedia.swift) · [ResumableChunkedFileDownloader.swift](../../iosApp/Sources/DSHarnessCore/Network/ResumableChunkedFileDownloader.swift) · [build_native_voice_ios.sh](../../iosApp/scripts/build_native_voice_ios.sh) | 断点续传下载器、本地媒体路由与原生 XCFramework 构建脚本 |
| 契约测试 | [SenseVoiceAsrTest.kt](../../app/src/test/java/io/github/hakunm/deepseekharness/voice/SenseVoiceAsrTest.kt) · [LiveVoiceTurnTest.kt](../../app/src/test/java/io/github/hakunm/deepseekharness/voice/LiveVoiceTurnTest.kt) · [LiveVoiceAndWeatherTest.kt](../../app/src/test/java/io/github/hakunm/deepseekharness/voice/LiveVoiceAndWeatherTest.kt) · [Batch5VoiceWeatherMapsAutomationTest.kt](../../app/src/test/java/io/github/hakunm/deepseekharness/voice/Batch5VoiceWeatherMapsAutomationTest.kt) · [DSHarnessCoreTests.swift](../../iosApp/Tests/DSHarnessCoreTests/DSHarnessCoreTests.swift) | 语义断句、续说合并、纯停、双重防自回声、地图门控、天气坐标与 GGUF 校验 |
