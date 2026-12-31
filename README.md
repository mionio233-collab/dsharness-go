<p align="center">
  <b>简体中文</b> · <a href="README.zh-Hant.md">繁體中文</a> · <a href="README.en.md">English</a> · <a href="README.ja.md">日本語</a> · <a href="README.ko.md">한국어</a> · <a href="README.es.md">Español</a> · <a href="README.fr.md">Français</a>
</p>

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="assets/readme/zh-Hans/dark.webp">
  <img src="assets/readme/zh-Hans/hero.webp" width="100%" alt="DSHarness Go，把 AI 助手装进口袋。iPhone 简体中文聊天首页与插件广场实机截图">
</picture>

<h1 align="center">DSHarness Go</h1>

<p align="center">
  在 iPhone 上使用 DeepSeek Harness。开口和 AI 讨论思路，写下公式一起推导，离开电脑也能继续手头的项目。
</p>

<a id="download"></a>
<p align="center">
  <b><a href="https://apps.apple.com/app/id6852107321">App Store ↗</a>　 ·　 <a href="https://testflight.apple.com/join/v1gJrgH4">加入 TestFlight ↗</a></b>
</p>
<p align="center">
  <sub>iOS 18+ · iOS 26 原生液态玻璃　｜　<a href="https://github.com/mionio233-collab/dsharness-go/releases">全部版本与 IPA</a>　｜　<a href="https://dsharnessgo.top/">官网</a>　｜　<a href="CHANGELOG.md">更新日志</a></sub>
</p>

<p align="center">
  <a href="#live">实时语音</a>　·　<a href="#math">数学公式</a>　·　<a href="#reasoning">星光推理条</a>　·　<a href="#desktop">电脑互联</a>　·　<a href="#tasks">工作台</a>　·　<a href="#glass">主题与插件</a>
</p>

> **第一次使用？** 在手机上配置 DeepSeek、OpenAI、Anthropic 或兼容服务，就可以开始聊天。想继续电脑上的会话，请看[电脑互联](#desktop)。

<a id="live"></a>

## 实时语音对话

<p align="center">
  <img src="assets/readme/zh-Hans/voice.webp" width="100%" alt="iPhone 实机，实时语音与音色设置、本机离线神经语音包与对话音色库">
</p>

在**聊天模式**点输入框右侧的声波按钮。长按麦克风则是听写，上滑可取消。试着问「周六适合徒步吗？」听到一半，直接说「等等，改成周日上午，找个离地铁近的地方」。AI 会停下播报，接着听你的新要求。

- **边说边听**　全双工对话支持连续追问、分句播报和中途打断。外放选「标准防误触」，戴耳机可选「灵敏打断」，也能设成「仅点击打断」。
- **语音和文字随时切换**　静音后可以打字，或从相机、相册补图。支持「音字同步显示」和「实时会话交互提示音」。iOS 可开关「自动朗读回复」，在对话中切换模型和音色。临时对话退出后不保留记录。
- **换一种声音**　试听预设音色，调整语速、情绪与说话风格。导入自己的录音或获授权的样本来克隆声音。iPhone 还支持录制、转写和回放样本，用文字描述想要的声音。
- **给语音单独选模型**　自动从已配置的服务商中优先选择响应快的 Flash 模型，也可以固定一个模型，或跟随当前聊天。语音的自动选择不会改动主聊天的推理设置。

### 实时对话里的天气、地点和地址

<p align="center">
  <a href="assets/readme/zh-Hans/live-weather.webp"><img src="assets/readme/zh-Hans/live-weather.webp" width="31%" alt="厦门天气卡片，当前气温、降水概率与逐小时预报"></a>
  <a href="assets/readme/zh-Hans/live-places.webp"><img src="assets/readme/zh-Hans/live-places.webp" width="31%" alt="上海外滩附近的咖啡馆推荐与地图缩略图"></a>
  <a href="assets/readme/zh-Hans/live-address.webp"><img src="assets/readme/zh-Hans/live-address.webp" width="31%" alt="咖啡馆的街道地址、地图选择和复制地址按钮"></a>
</p>

**「厦门今天天气怎么样？」**　天气卡片显示当前气温、最高温、最低温和降水概率。切换「温度」「降水」「风」，就能逐小时查看。

**「上海外滩附近有哪些咖啡馆？」**　点开地点卡片查看街道地址，可以直接复制，也可以选择已安装的高德、百度、腾讯、Google 或 Apple 地图导航。

<sub>点击图片可放大查看。截图来自 iPhone 真机运行的 v1.3.2 版本，天气使用 Apple WeatherKit，地点检索使用 MapKit；自行编译源码时，天气卡片需要 WeatherKit 签名权限。</sub>

### 语音包，按需下载

| 本机引擎 | 能做什么 | 下载量 |
| --- | --- | ---: |
| **SenseVoice Small** | 识别普通话、粤语、英语、日语、韩语，支持实时对话与输入框听写 | 约 228 MB |
| **Kokoro** | 103 种中英音色，支持实时播报、试听和聊天消息朗读 | 约 177 MB |
| **ZipVoice** | 用参考音频在本机克隆中英声音，无需训练 | 约 187 MB |
| **OmniVoice Q4 / Q8** | 使用 Metal 加速多语种合成、声音克隆和文字设计音色，模型权重仅限非商业用途 | 659 MB / 1.39 GB |

在「设置 → 实时语音与音色」里选择 Hugging Face 或镜像源，支持断点续传和移除语音包。**离线识别与合成无需语音 API Key**。回答是否联网取决于所选的模型，云端服务和天气、地点查询仍需要网络。

<details>
<summary><b>查看 iPhone 语音设置实拍、延迟与回声控制</b></summary>

<p align="center">
  <img src="assets/readme/zh-Hans/voices.webp" width="31%" alt="iPhone 本机离线神经语音包">
  <img src="assets/readme/zh-Hans/tones1.webp" width="31%" alt="iPhone 对话音色库与情绪选择">
  <img src="assets/readme/zh-Hans/tones2.webp" width="31%" alt="iPhone 语速、音字同步、提示音和打断灵敏度">
</p>

- **iOS** 将判断一句话结束的静音间隔从 0.88 秒缩短到 0.52 秒，遇到句末标点可缩短到 0.34 秒。OmniVoice 提前预热 Metal，缩短开口前的等待。这些间隔不代表模型响应时间。
- **外放防误触** 结合回声消除、短暂降音和语音内容比对，减少 AI 被自己的播报声打断。
- **更多声音** 可选硅基流动 CosyVoice2 / IndexTTS2、Fish Audio 或自建 Fish Speech、MiniMax、OpenAI 兼容服务。支持独立密钥、复用服务商配置和系统语音回退。使用云端克隆前，请确认有权向该服务上传样本。
- **自行编译 iOS** 时，需要额外[构建原生语音框架](iosApp/README.md)。没有链接框架的构建可使用系统语音。

</details>

<a id="math"></a>

## 数学符号与 LaTeX 公式

<p align="center">
  <img src="assets/readme/zh-Hans/math.webp" width="100%" alt="iPhone 实机，高斯积分从实时预览到确认公式附件">
</p>

1. **输入**　点 `ƒx` 插入分数、根号、上下标、积分、求和、极限和分段函数。常用符号 `±`、`α`、`π`、`≤`、`≥`、`→` 可以直接选，也可以粘贴整段 LaTeX。
2. **确认**　检查实时预览，点「确认公式」。公式会像照片一样收进附件，腾出输入框。接着问「为什么这个积分等于根号 π 的一半？」模型会收到完整的 LaTeX。
3. **阅读**　行内公式跟着文字走，长公式可以横向滑动。原生离线排版覆盖输入框、消息气泡、模型回答和表格，支持矩阵、向量、组合数和跨行分式。

**复制这段试试**

```latex
$$\int_0^\infty e^{-x^2}\,dx = \frac{\sqrt{\pi}}{2}$$
```

新版还改进了多行裸 LaTeX 的识别，修复公式重发和路径误判。Markdown 表格可横向滚动，支持复制 CSV 或 Markdown。iOS 上的长文字自动换行，大表格限制宽高，滚动时表头与首列保持可见。

<a id="reasoning"></a>

## 五档推理等级与星光条

<p align="center">
  <a href="assets/readme/zh-Hans/reason.webp"><img src="assets/readme/zh-Hans/reason.webp" width="100%" alt="iPhone 思考等级面板，当前为高档，开启闪电加速后显示蓝紫色星光条"></a>
</p>

点顶部模型名，打开「思考等级」。从左到右滑过 **关闭、低、中、高、Ultra**。整理短消息可以调低，遇到需要分步推导的题目再往右滑。

选 **Ultra** 或点亮左侧的 **⚡ 闪电加速**，蓝色滑条就会变成蓝紫渐变，带着流星拖尾。点右侧回转箭头，回到「中」并关闭加速。不同模型支持的推理参数有所不同。

<details>
<summary><b>对比 iPhone 实机上的模型菜单、普通滑条和星光条</b></summary>

<p align="center">
  <a href="assets/readme/zh-Hans/models.webp"><img src="assets/readme/zh-Hans/models.webp" width="31%" alt="模型菜单里的思考等级入口"></a>
  <a href="assets/readme/zh-Hans/standard.webp"><img src="assets/readme/zh-Hans/standard.webp" width="31%" alt="高档推理，闪电关闭"></a>
  <a href="assets/readme/zh-Hans/stars.webp"><img src="assets/readme/zh-Hans/stars.webp" width="31%" alt="高档推理，闪电开启"></a>
</p>

</details>

<a id="desktop"></a>

## 电脑互联

<p align="center">
  <a href="assets/readme/zh-Hans/desktop.webp"><img src="assets/readme/zh-Hans/desktop.webp" width="100%" alt="iPhone 上的局域网扫码和配对密钥输入区，左侧为连接示意图"></a>
</p>

电脑上的任务还在跑，出门后可以用 iPhone 查看进度、补充要求、回答工具提问、审批操作和接收文件。

1. 在电脑上安装 [DSH Go-workspace](https://github.com/Xiamen-Menggenda-Technology-Co-Ltd/DSH-Go-workspace-site/releases/tag/plugin-v0.6.4-desktop.16)，下方是安装命令。
2. 在 iPhone 侧栏点「连接电脑端」。同一账号可通过中继选择在线电脑。
3. 同一局域网内也可以展开「其他方式：局域网扫码 / 粘贴配对密钥」，扫描电脑显示的二维码，或粘贴配对链接或密钥。

```sh
dsh plugin --profile web add https://github.com/Xiamen-Menggenda-Technology-Co-Ltd/DSH-Go-workspace-site/releases/download/plugin-v0.6.4-desktop.16/dsh-go-workspace-0.6.4-desktop.16.tgz
```

桌面插件 `0.6.4-desktop.16` 适配 DSH 0.3 与 React 19，支持 `questions` 交互提问和液态玻璃控制面板。

<a id="tasks"></a>

## 工作台与自动化

<p align="center">
  <a href="assets/readme/zh-Hans/workspace.webp"><img src="assets/readme/zh-Hans/workspace.webp" width="100%" alt="新建自动化任务、每日定时和工具权限设置，右侧为 iPhone 工作台"></a>
</p>

**每天整理一份早报**　在侧栏点「已排定」，新建自动化任务，写下「汇总昨天的项目进展，列出今天要跟进的三件事」。选择模型、归档工作区和时间，分别决定能否写入文件、联网抓取或调用生图工具。在运行记录里可以看完整对话和报告。

**iOS 定时执行**　后台执行时间由系统调度。需要按指定时间触发时，可以在「快捷指令 → 个人自动化」里添加「运行 DSHarness 自动化任务」。

**打开工作台**　点输入框旁的 `+`，选择「打开工作台」。在「快捷」管理工作区文件，在「终端」切换沙箱标签页，在「时间线」查看当前会话的工具调用。回复生成时，下一条消息可以先排队。

<p align="center">
  <a href="assets/readme/zh-Hans/ios-actions.webp"><img src="assets/readme/zh-Hans/ios-actions.webp" width="23%" alt="工具和附件菜单"></a>
  <a href="assets/readme/zh-Hans/bench.webp"><img src="assets/readme/zh-Hans/bench.webp" width="23%" alt="工作台快捷操作"></a>
  <a href="assets/readme/zh-Hans/terminal.webp"><img src="assets/readme/zh-Hans/terminal.webp" width="23%" alt="本机沙箱终端"></a>
  <a href="assets/readme/zh-Hans/schedule.webp"><img src="assets/readme/zh-Hans/schedule.webp" width="23%" alt="新建自动化任务"></a>
</p>

<details>
<summary><b>临时对话与历史记录</b></summary>

想单独试一句提示词，可以打开临时对话。退出后不会保留这段对话。已有的会话可以从工作台回放，也可以从 DeepSeek 导出的 `conversations.json` 导入聊天记录。

<p align="center">
  <a href="assets/readme/zh-Hans/temporary.webp"><img src="assets/readme/zh-Hans/temporary.webp" width="31%" alt="临时对话"></a>
</p>

</details>

### 本地模型、多模态与手机能力

<p align="center">
  <a href="assets/readme/zh-Hans/local.webp"><img src="assets/readme/zh-Hans/local.webp" width="31%" alt="本地模型下载源、GGUF 导入与存储管理"></a>
  <a href="assets/readme/zh-Hans/media.webp"><img src="assets/readme/zh-Hans/media.webp" width="31%" alt="图片、音乐和视频的服务商设置"></a>
  <a href="assets/readme/zh-Hans/skills.webp"><img src="assets/readme/zh-Hans/skills.webp" width="31%" alt="Siri 快捷指令、权限分级和本机 AI 技能"></a>
</p>

在「本地模型」里导入 GGUF 或管理下载，选模型前先看内存提示。「多模态」可以为图片、音乐和视频分别配置服务。在「手机能力与 AI 技能」中管理 Siri 快捷指令、系统权限和 `SKILL.md`，还可以把工作区设为只读。

<a id="glass"></a>

## 液态玻璃、插件与分享

<p align="center">
  <a href="assets/readme/zh-Hans/looks.webp"><img src="assets/readme/zh-Hans/looks.webp" width="100%" alt="液态玻璃分享快照卡、主题与磨砂选项、插件广场"></a>
</p>

选主题配色、磨砂强度和桌面图标，或从[插件广场](https://github.com/mionio233-collab/dsh-go-plugins)添加玻璃材质、思考动效和桌宠。想分享一段讨论，在工作台选择「生成分享快照卡」，选好轮数、是否包含提问与统计，再预览或保存图片。

<details>
<summary><b>查看主题、图标、插件和分享快照卡实拍</b></summary>

<p align="center">
  <a href="assets/readme/zh-Hans/theme.webp"><img src="assets/readme/zh-Hans/theme.webp" width="23%" alt="外观、图标风格与配色"></a>
  <a href="assets/readme/zh-Hans/appearance.webp"><img src="assets/readme/zh-Hans/appearance.webp" width="23%" alt="主题插件和磨砂强度"></a>
  <a href="assets/readme/zh-Hans/plugins.webp"><img src="assets/readme/zh-Hans/plugins.webp" width="23%" alt="插件广场"></a>
  <a href="assets/readme/zh-Hans/share.webp"><img src="assets/readme/zh-Hans/share.webp" width="23%" alt="分享快照卡预览"></a>
</p>

</details>

## 近期更新 · 12 月 25 日至 30 日

| 功能 | 使用时的变化 |
| --- | --- |
| 原生 iOS 工作台 | SwiftUI 客户端适配 iOS 26 液态玻璃。支持四级任务模式与四级审批、最多 16 轮工具调用、沙箱终端、日历、提醒事项、导航、分享和快捷指令。修正 Anthropic 工具结果与推理预算。 |
| 对话与工作区 | 每个会话独立保留草稿、附件、公式、任务模式和工作区。后台任务不占用当前输入框。按会话增量保存，降低记录丢失和已删会话重新出现的风险。 |
| 文档与创作 | 原生生成和查看 Word、PowerPoint、Excel。改善 Office 兼容性和相册报错。可创作图片、音乐和视频，应用内打开 HTML、SVG、PDF、ZIP、代码与音视频，支持对话回放和玻璃分享卡。 |
| 主题与插件 | 五套主题、三档磨砂和四款图标。iOS 为 120 Hz 屏幕优化插件广场滚动、图片缓存与流式显示。聊天与任务切换时有点阵波动效，顶部采用渐进模糊，深色主题配有极光背景。 |
| 账号与语言 | 补齐七语界面（简体中文、繁體中文、English、日本語、한국어、Español、Français）和位置授权提示。注册前校验用户名，重试时复用有效验证凭证。支持应用内注销账号，改进并发登录刷新、凭据清理与桌面证书校验。 |
| 自动化与文件 | 支持定时任务。只读任务限制写入，同名附件分别保存，导入文件与替换模型时先校验再写入。 |

App Store 与 TestFlight 通过各自渠道更新。GitHub 构建保留应用内更新检查。

## 安装与源码

- **直接使用**　从 [App Store](https://apps.apple.com/app/id6852107321) 买断，或加入 [TestFlight 公测](https://testflight.apple.com/join/v1gJrgH4)。商店版在非中国大陆地区提供，价格以当地商店为准。Android 正式签名 APK 可在 [GitHub Releases](https://github.com/mionio233-collab/dsharness-go/releases/latest) 直接下载。
- **自行构建**　查看 [iOS v1.3.2 源码](iosApp) 与 [Xcode 构建指南](iosApp/README.md)，或查看 [Android v1.3.2 源码](app) 与 [Android 构建指南](docs/BUILDING.md)。[GitHub Releases](https://github.com/mionio233-collab/dsharness-go/releases) 的未签名 IPA 需要自行签名。

<sub>页面里的应用截图均来自 iPhone 真机对应语言实拍，部分仅展示相关区域并已做域名脱敏。各渠道更新节奏不同，功能以实际安装的版本为准。</sub>

[完整更新日志](CHANGELOG.md) · [反馈问题](https://github.com/mionio233-collab/dsharness-go/issues) · [隐私政策](https://dsharnessgo.top/privacy.html) · [使用条款](https://dsharnessgo.top/terms.html) · [AGPL-3.0](LICENSE) · [第三方许可](THIRD_PARTY_LICENSES)

DSHarness Go 是独立开发的第三方移动客户端，与 DeepSeek 公司无隶属、代理、合作或背书关系。DeepSeek Harness 相关名称、标识、商标及版权归 DeepSeek 公司所有。第三方组件和社区素材归各自权利人所有，适用各自许可。
