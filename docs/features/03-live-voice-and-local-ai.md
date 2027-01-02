# 03 实时语音、端侧神经语音、天气地点与本地推理

> 所属体系：[功能总索引](README.md) · [系统架构](../ARCHITECTURE.md)

## 1. 功能范围

- **全双工实时语音（Live Voice）**：边说边听、分句流式播报、外放防自打断、语音/打字/补图无缝切换、独立语音模型自动路由（优先快响应 Flash 模型）。
- **纯离线端侧神经语音**：免 Google 服务与语音 API Key，按需下载 SenseVoice 识别（中/英/日/韩/粤）、Kokoro 103 音色、ZipVoice 零样本克隆与 iOS OmniVoice Metal。
- **实时天气、地点与联网搜索**：天气交互卡片、地点检索与地图导航跳转、文本聊天 `web_search` 与严格门控的紧凑单行地点条。
- **端侧推理与生图**：Android `llama.cpp`（GGUF）本地对话、`sdnative/` 独立进程 `stable-diffusion.cpp` 生图、模型断点续传与完整性校验。

## 2. 核心业务规则

### 实时语音与两级防自打断

- **音频会话与回声门控**：通讯音频路由 + 硬件 AEC/NS + 物理软降音比值校验（Android `130ms` 稳定窗口）+ SenseVoice 内容门控 + 播报尾音冷却（Android `420ms`）；iOS 静音截断 VAD 为 `0.52s`（问号、感叹号或 Apple 识别的句末标点 `0.34s`，SenseVoice 单独补出的句号保持 `0.52s`），与后台流式保活互斥。
- iOS 的 SenseVoice 按实际发声帧计时，预录和尾静音不计入。底噪持续时要求转写稳定 0.85 秒，音量回落仍需满足本句的静音时长。单轮连续输入最长 16 秒。过滤纯标点与孤立的 “The”。正常恢复聆听时清除外放尾音，插话保留起始音频。
- iOS 外放降音前后比较未截幅的线性能量，等两帧稳定采样后验证内容。能量衰减后隔 0.20 秒可重试，内容判为回声时冷却 0.45 秒。普通聆听预录 0.85 秒，插话最多回取本次监听的 2.5 秒。SenseVoice 在外放、系统朗读及段间空档对普通插话确认至少 0.16 秒续声，“停”“等一下”等短口令可免续声，问候与语气词不豁免。仅 Apple 识别时，可降音的外放需同时通过音量和转写检查。Apple 只识别到后半句时保留 SenseVoice 识别出的开头口令。
- 普通插话先停声，新输入确认后再取消旧文字流或卡片请求。点击打断或明确停播命令立即取消。中断后保留已收到的文字，回声只参考当前播放段与前文末 48 字。系统中断清空无效播放队列，不把取消计为播完，系统允许且未静音才恢复聆听。
- iOS 实时语音默认简短回答，单次输出上限 1,024 token。按回复 ID 收尾，跨增量 Markdown 链接未闭合时暂缓朗读网址，系统朗读按播放范围更新字幕。关闭音色试听只取消该播放器的合成任务。
- iOS 流式朗读遇到转调或重置标签时，先送出待合并的短句。MiniMax 与支持指令的 OpenAI 兼容语音按段设置情绪。OmniVoice 使用原有角色与参考音频，朗读文本不含控制标签。
- **原生语音诚实化**：iOS 干净仓库不含 `iosApp/Frameworks/*.xcframework/`，无本地框架时正常编译并回退系统语音；本地运行 [build_native_voice_ios.sh](../../iosApp/scripts/build_native_voice_ios.sh) 后自动启用真机 OmniVoice Metal / Sherpa-ONNX。
- OmniVoice 构建脚本自动重建旧版框架并应用 [GGUF 释放补丁](../../iosApp/scripts/omnivoice-gguf-fd.patch)。空闲卸载时，已释放的文件描述符为 `-1`，重复清理不会关闭其他文件。

### 联网搜索、地点门控与天气地图

- **工具门控**：通用资讯与公司调研默认走 `web_search`（Bing RSS + DuckDuckGo 回退）；显式拒绝地图（如「不要调用地图工具」）时不下发 `search_places` 并在执行层兜底拦截。
- **主聊紧凑呈现**：文本聊天移除发送前抢跑定位与嵌套 LLM enrich，单轮最多 1 次地点检索，结果以默认折叠的 `ChatCompactPlacesBar` 呈现，点击展开后支持高德/百度/腾讯/Google/Apple 地图跳转（修正 GCJ-02 坐标）。
- **天气来源**：iOS 使用 Apple WeatherKit（缺少签名权限时明确提示不可用）；Android 兼容内置天气服务。

### 端侧模型下载与独立生图进程

- 模型下载支持 HuggingFace / 国内镜像断点续传，仅接受 HTTP `200`/`206`，切换镜像源前清理旧 `.part`；导入与落盘前经 `GGUFIntegrityValidator` 校验魔数与完整性。
- Android 端侧生图运行于独立进程（`sdnative`），检测纯色空图并在 GPU 异常时回退 CPU 并记忆兼容状态，生图前先释放聊天模型显存。

## 3. 模块与契约映射

| 层 | 入口文件 | 职责 |
|---|---|---|
| Android 语音与地图 | [AndroidLiveVoiceEngine.kt](../../app/src/main/java/io/github/hakunm/deepseekharness/voice/AndroidLiveVoiceEngine.kt) · [OnDeviceSenseVoiceAsr.kt](../../app/src/main/java/io/github/hakunm/deepseekharness/voice/OnDeviceSenseVoiceAsr.kt) · [OnDeviceNeuralTts.kt](../../app/src/main/java/io/github/hakunm/deepseekharness/voice/OnDeviceNeuralTts.kt) · [LiveWeatherService.kt](../../app/src/main/java/io/github/hakunm/deepseekharness/voice/LiveWeatherService.kt) · [LivePlaceModels.kt](../../app/src/main/java/io/github/hakunm/deepseekharness/voice/LivePlaceModels.kt) | 实时语音回声门控、SenseVoice/Kokoro/ZipVoice、天气与 GCJ-02 地点 |
| Android 本地推理/生图 | [LocalLlamaCppClient.kt](../../app/src/main/java/io/github/hakunm/deepseekharness/local/LocalLlamaCppClient.kt) · [GGUFIntegrityValidator.kt](../../app/src/main/java/io/github/hakunm/deepseekharness/local/GGUFIntegrityValidator.kt) · [llama-jni.cpp](../../app/src/main/cpp/llama-jni.cpp) · [dsh-inference-capi.h](../../app/src/main/cpp/dsh-inference-capi.h) · [sd-jni.cpp](../../sdnative/src/main/cpp/sd-jni.cpp) | GGUF 校验、llama.cpp 与独立进程 stable-diffusion.cpp JNI |
| iOS 语音与卡片 | [AppStore+Voice.swift](../../iosApp/App/State/AppStore+Voice.swift) · [OnDeviceVoiceEngine.swift](../../iosApp/App/Views/OnDeviceVoiceEngine.swift) · [NativeVoiceRecorder.swift](../../iosApp/App/Views/NativeVoiceRecorder.swift) · [LiveVoiceExperienceView.swift](../../iosApp/App/Views/LiveVoiceExperienceView.swift) · [LiveWeatherService.swift](../../iosApp/Sources/DSHarnessCore/Models/LiveWeatherService.swift) · [LivePlaceModels.swift](../../iosApp/Sources/DSHarnessCore/Models/LivePlaceModels.swift) | 全双工语音、OmniVoice/Sherpa 桥接、WeatherKit 与 MapKit 卡片 |
| iOS 本地模型与构建 | [AppStore+LocalModelsAndMedia.swift](../../iosApp/App/State/AppStore+LocalModelsAndMedia.swift) · [ResumableChunkedFileDownloader.swift](../../iosApp/Sources/DSHarnessCore/Network/ResumableChunkedFileDownloader.swift) · [build_native_voice_ios.sh](../../iosApp/scripts/build_native_voice_ios.sh) | 断点续传下载器、本地媒体路由与原生 XCFramework 构建脚本 |
| 契约测试 | [SenseVoiceAsrTest.kt](../../app/src/test/java/io/github/hakunm/deepseekharness/voice/SenseVoiceAsrTest.kt) · [LiveVoiceAndWeatherTest.kt](../../app/src/test/java/io/github/hakunm/deepseekharness/voice/LiveVoiceAndWeatherTest.kt) · [Batch5VoiceWeatherMapsAutomationTest.kt](../../app/src/test/java/io/github/hakunm/deepseekharness/voice/Batch5VoiceWeatherMapsAutomationTest.kt) · [DSHarnessCoreTests.swift](../../iosApp/Tests/DSHarnessCoreTests/DSHarnessCoreTests.swift) | 语音分句、地图门控、天气/坐标、断点下载与 GGUF 校验 |
