<p align="center">
  <a href="README.md">简体中文</a> · <a href="README.zh-Hant.md">繁體中文</a> · <b>English</b> · <a href="README.ja.md">日本語</a> · <a href="README.ko.md">한국어</a> · <a href="README.es.md">Español</a> · <a href="README.fr.md">Français</a>
</p>

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="assets/readme/en/dark.webp">
  <img src="assets/readme/en/hero.webp" width="100%" alt="DSHarness Go on iPhone, showing the English chat home screen and plugin hub">
</picture>

<h1 align="center">DSHarness Go</h1>

<p align="center">
  Take DeepSeek Harness with you on iPhone. Talk through an idea, work through an equation, or pick up a project you started at your desk.
</p>

<a id="download"></a>
<p align="center">
  <b><a href="https://apps.apple.com/app/id6852107321">App Store ↗</a>　 ·　 <a href="https://testflight.apple.com/join/v1gJrgH4">Join TestFlight ↗</a></b>
</p>
<p align="center">
  <sub>iOS 18+ · Native Liquid Glass on iOS 26　｜　<a href="https://github.com/mionio233-collab/dsharness-go/releases">Releases &amp; IPA</a>　｜　<a href="https://dsharnessgo.top/">Website</a>　｜　<a href="CHANGELOG.md">Changelog</a></sub>
</p>

<p align="center">
  <a href="#live">Voice</a>　·　<a href="#math">Math</a>　·　<a href="#reasoning">Reasoning</a>　·　<a href="#desktop">Desktop</a>　·　<a href="#tasks">Workspace</a>　·　<a href="#glass">Themes</a>
</p>

> **First time here?** Configure DeepSeek, OpenAI, Anthropic or a compatible provider to start a chat. To resume work from your computer, see [desktop pairing](#desktop).

<a id="live"></a>

## Live voice

<p align="center">
  <img src="assets/readme/en/voice.webp" width="100%" alt="Live Voice settings, on-device neural voice packs and voice gallery on iPhone">
</p>

Tap the sound wave in **Chat**. Ask “Is Saturday a good day for a hike?” While the answer is playing, try “Actually, Sunday morning. Somewhere near the subway.” The app stops speaking to listen to your new request. For dictation, hold the microphone and slide up to cancel.

- **Interrupt naturally.** Full-duplex voice plays replies sentence by sentence. Use **Standard** interruption detection on speaker, **Sensitive** mode with headphones or **Tap Only** control.
- **Switch between speaking and typing.** Mute the mic, type a question or add a picture from Photos or the camera. Toggle **Audio-Synced Text Reveal**, **Live Session Micro-Chimes** and **Auto-speak replies**. Change models or voices in the session. Temporary chats disappear when you exit.
- **Choose a voice.** Preview voices, change speaking rate and conversational tone, record and transcribe a sample, or design a voice from a description. Only clone your own voice or one you have permission to use.
- **Pick a separate voice model.** Let the app favor fast Flash models from configured providers, pin a model or follow your active chat. Automatic selection leaves your main chat settings unchanged.

### Weather, places and directions

<p align="center">
  <a href="assets/readme/en/live-weather.webp"><img src="assets/readme/en/live-weather.webp" width="31%" alt="Xiamen forecast with hourly temperatures and precipitation in Live Voice"></a>
  <a href="assets/readme/en/live-places.webp"><img src="assets/readme/en/live-places.webp" width="31%" alt="Cafés near Shanghai with MapKit map previews in Live Voice"></a>
  <a href="assets/readme/en/live-address.webp"><img src="assets/readme/en/live-address.webp" width="31%" alt="Street address, map choices and Copy address action sheet on iPhone"></a>
</p>

**Check the forecast.** Ask “What's the weather in Xiamen today?” to see current conditions, high/low temperatures and an hourly breakdown. Switch between **Temp**, **Rain** and **Wind**.

**Find an address.** Ask for “Best cafes near Shanghai.” Tap any place card to inspect its street address, copy it, or open directions in an installed app such as Amap, Baidu, Tencent, Google or Apple Maps.

<sub>Tap a screenshot to enlarge it. Captured on a physical iPhone running v1.3.2 with Apple WeatherKit and MapKit. Building from source requires the WeatherKit entitlement for native weather cards.</sub>

### Download only the speech packs you need

| Engine | What it does on iPhone | Size |
| --- | --- | ---: |
| **SenseVoice Small** | Recognizes Mandarin, Cantonese, English, Japanese and Korean for chat and dictation | 228 MB |
| **Kokoro** | 103 Chinese and English voices for live replies, previews and read-aloud | 177 MB |
| **ZipVoice** | Clones a Chinese or English voice from reference audio without training | 187 MB |
| **OmniVoice Q4 / Q8** | Metal-accelerated multilingual speech, cloning and voice design. Model weights are for noncommercial use only | 659 MB / 1.39 GB |

In **Settings → Live Voice & Voices**, choose Hugging Face or a mirror, resume a download or remove a pack. **Local recognition and synthesis need no voice API key.** The model you choose determines whether replies require internet access. Cloud services, weather and place search still need a connection.

<details>
<summary><b>iPhone screenshots, latency and echo control</b></summary>

<p align="center">
  <img src="assets/readme/en/voices.webp" width="31%" alt="On-Device Neural Voice Packs on iPhone">
  <img src="assets/readme/en/tones1.webp" width="31%" alt="Voice Gallery and Conversational Tone settings on iPhone">
  <img src="assets/readme/en/tones2.webp" width="31%" alt="Speaking rate, Audio-Synced Text Reveal, micro-chimes and barge-in sensitivity on iPhone">
</p>

- **Turn detection** now waits 0.52 seconds of silence instead of 0.88, or as little as 0.34 seconds after final punctuation. OmniVoice warms up Metal in advance. Model response time varies independently.
- **Speaker mode** combines hardware echo cancellation, brief volume reduction and transcript checks to reduce false interruptions.
- **Other engines** include SiliconFlow CosyVoice2 / IndexTTS2, Fish Audio, self-hosted Fish Speech, MiniMax and OpenAI-compatible services. Reuse provider credentials or supply a separate key. System speech is available as a fallback. Check upload rights before sending a sample to a cloud service.
- **Building from source?** Follow the [native speech framework instructions](iosApp/README.md) to enable on-device neural speech. Builds without these frameworks can still use system speech.

</details>

<a id="math"></a>

## Math symbols and LaTeX

<p align="center">
  <img src="assets/readme/en/math.webp" width="100%" alt="Previewing the Gaussian integral on iPhone and confirming it as a formula attachment">
</p>

1. **Type or paste.** Tap `ƒx` for fractions, roots, superscripts, subscripts, integrals, sums, limits and piecewise functions. Insert `±`, `α`, `π`, `≤`, `≥` and `→` directly or paste LaTeX.
2. **Confirm.** Check the live formula preview and tap **Confirm formula**. The equation attaches like a photo chip and clears the composer so you can ask “Why does the integral equal half the square root of π?” The model receives the full LaTeX.
3. **Read.** Inline math flows with text. Scroll long equations sideways. Native offline typesetting handles matrices, vectors, binomials and multiline fractions across the composer, messages, replies and tables.

**Try pasting this**

```latex
$$\int_0^\infty e^{-x^2}\,dx = \frac{\sqrt{\pi}}{2}$$
```

The latest parser recognizes bare multiline LaTeX and avoids mistaking paths for formulas. Resending formulas is fixed. Markdown tables wrap long cells, scroll within a bounded area and pin the header and first column. Copy tables as CSV or Markdown.

<a id="reasoning"></a>

## Five reasoning levels and the starlight slider

<p align="center">
  <a href="assets/readme/en/reason.webp"><img src="assets/readme/en/reason.webp" width="100%" alt="High reasoning with Flash Boost enabled on iPhone, with a close-up of the starlight slider"></a>
</p>

Tap the model name and open **Thinking level**. Slide between **Off, Low, Medium, High and Ultra**. Try a lower setting for a quick rewrite and move right for a multi-step proof.

Select **Ultra** or tap the **lightning bolt** (**Flash Boost**) to see streaks of light cross a blue-to-violet track. The reset arrow returns to Medium and turns off Boost. Supported reasoning parameters vary by model.

<details>
<summary><b>Compare the model menu, standard slider and starlight effect on iPhone</b></summary>

<p align="center">
  <a href="assets/readme/en/models.webp"><img src="assets/readme/en/models.webp" width="31%" alt="Thinking level entry in the model menu"></a>
  <a href="assets/readme/en/standard.webp"><img src="assets/readme/en/standard.webp" width="31%" alt="High reasoning with Flash Boost off"></a>
  <a href="assets/readme/en/stars.webp"><img src="assets/readme/en/stars.webp" width="31%" alt="High reasoning with Flash Boost on"></a>
</p>

</details>

<a id="desktop"></a>

## Desktop pairing

<p align="center">
  <a href="assets/readme/en/desktop.webp"><img src="assets/readme/en/desktop.webp" width="100%" alt="Connection illustration beside the iPhone LAN QR scan and pairing key panel"></a>
</p>

Step away from your desk while a task runs. On iPhone you can check its progress, add instructions, answer tool questions, approve actions and receive files.

1. Install [DSH Go-workspace](https://github.com/Xiamen-Menggenda-Technology-Co-Ltd/DSH-Go-workspace-site/releases/tag/plugin-v0.6.4-desktop.16) on your computer with the command below.
2. Open **Connect Desktop** from the iPhone sidebar. If both devices use the same account, select an online computer through the relay.
3. On the same local network, expand **Other: LAN QR scan or paste pairing key** to scan the QR code on your computer or paste a pairing link or key.

```sh
dsh plugin --profile web add https://github.com/Xiamen-Menggenda-Technology-Co-Ltd/DSH-Go-workspace-site/releases/download/plugin-v0.6.4-desktop.16/dsh-go-workspace-0.6.4-desktop.16.tgz
```

Desktop plugin `0.6.4-desktop.16` supports DSH 0.3, React 19, interactive `questions` and a Liquid Glass control panel.

<a id="tasks"></a>

## Workspace and automations

<p align="center">
  <a href="assets/readme/en/workspace.webp"><img src="assets/readme/en/workspace.webp" width="100%" alt="Daily schedule and tool permissions in New automation alongside the iPhone Workbench"></a>
</p>

**A daily project briefing**　Open **Scheduled** in the sidebar and create a task with “Summarize yesterday’s progress and list three follow-ups for today.” Choose the provider, model, archive workspace and schedule. Grant file writes, web fetch and image generation separately. Open the run history for the full conversation and report.

**Timing on iOS**　The system schedules background runs. For a specific trigger time, use the DSHarness automation action in a personal automation in Shortcuts.

**Open Workbench**　Tap `+` beside the composer and choose **Open Workbench**. Manage files and tools in **Quick**, switch sandbox tabs in **Terminal** and review tool calls in **Timeline**. Queue another message while a reply is streaming.

<p align="center">
  <a href="assets/readme/en/ios-actions.webp"><img src="assets/readme/en/ios-actions.webp" width="23%" alt="Chat tools and attachments sheet"></a>
  <a href="assets/readme/en/bench.webp"><img src="assets/readme/en/bench.webp" width="23%" alt="Workbench Quick actions"></a>
  <a href="assets/readme/en/terminal.webp"><img src="assets/readme/en/terminal.webp" width="23%" alt="Sandbox Terminal"></a>
  <a href="assets/readme/en/schedule.webp"><img src="assets/readme/en/schedule.webp" width="23%" alt="New automation editor"></a>
</p>

<details>
<summary><b>Temporary chat and history</b></summary>

Use **Temporary chat** to try a prompt without keeping the thread after you leave. Replay existing conversations in **Workbench** or import a `conversations.json` export from DeepSeek.

<p align="center">
  <a href="assets/readme/en/temporary.webp"><img src="assets/readme/en/temporary.webp" width="31%" alt="Temporary chat on iPhone"></a>
</p>

</details>

### Local models, media and iPhone tools

<p align="center">
  <a href="assets/readme/en/local.webp"><img src="assets/readme/en/local.webp" width="31%" alt="Local Models GGUF imports, download mirrors and storage"></a>
  <a href="assets/readme/en/media.webp"><img src="assets/readme/en/media.webp" width="31%" alt="Multimodal image, music and video provider settings"></a>
  <a href="assets/readme/en/skills.webp"><img src="assets/readme/en/skills.webp" width="31%" alt="Phone Capabilities, iOS permissions and AI Skills"></a>
</p>

Import GGUF files or manage downloads in **Local Models**. Check device memory requirements before downloading. Set up separate providers for images, music and video in **Multimodal**. Manage Siri Shortcuts, system permissions and `SKILL.md` files in **Phone Capabilities & AI Skills**, or set a workspace to read-only.

<a id="glass"></a>

## Liquid Glass, plugins and sharing

<p align="center">
  <a href="assets/readme/en/looks.webp"><img src="assets/readme/en/looks.webp" width="100%" alt="Liquid Glass share snapshot card, Theme & Liquid Glass options and Plugin Hub on iPhone"></a>
</p>

Choose a color, blur intensity and app icon in **Theme & Liquid Glass**, or explore glass effects, thinking animations and pets in the [Plugin Hub](https://github.com/mionio233-collab/dsh-go-plugins). Choose **Create share card** in Workbench, pick how many turns to include and decide whether to include prompts and stats before saving or sharing the image.

<details>
<summary><b>View themes, icons, plugins and the share card on iPhone</b></summary>

<p align="center">
  <a href="assets/readme/en/theme.webp"><img src="assets/readme/en/theme.webp" width="23%" alt="Appearance, Accent Color and App Icon settings"></a>
  <a href="assets/readme/en/appearance.webp"><img src="assets/readme/en/appearance.webp" width="23%" alt="Liquid Glass themes, blur intensity and Slim Mode"></a>
  <a href="assets/readme/en/plugins.webp"><img src="assets/readme/en/plugins.webp" width="23%" alt="Plugin Hub"></a>
  <a href="assets/readme/en/share.webp"><img src="assets/readme/en/share.webp" width="23%" alt="Share Snapshot Card preview"></a>
</p>

</details>

## More updates · December 25–30

| Area | What changed |
| --- | --- |
| Native workspace | SwiftUI and iOS 26 Liquid Glass, four task modes and approval levels, up to 16 tool rounds, a sandbox terminal, Calendar, Reminders, navigation, sharing and Shortcuts. Fixes for Anthropic tool results and reasoning budgets. |
| Conversations | Separate drafts, attachments, equations, task modes and workspaces. Background jobs leave the composer free. Incremental saves preserve history and help prevent deleted threads from returning. |
| Documents and media | Create and open Word, PowerPoint and Excel files. Improved Office compatibility and photo errors. Generate images, music and video, view HTML, SVG, PDF, ZIP, code and media, replay chats and export glass-style share cards. |
| Appearance | Five themes, three blur levels, four app icons, a dotted wave between Chat and Tasks, a blurred header and a dark aurora backdrop. Smoother plugin scrolling on 120 Hz displays, image caching and streaming improvements. |
| Accounts and languages | Seven built-in interface languages (Simplified Chinese, Traditional Chinese, English, Japanese, Korean, Spanish and French), clearer location prompts, username checks before signup, reusable verification on retry and account deletion in the app. Improved token refresh, credential cleanup and desktop certificate validation. |
| Automation and files | Schedule tasks, enforce read-only permissions, keep same-name attachments separate and validate imports and model replacements before writing. |

Update through the App Store or TestFlight for those channels. GitHub builds retain in-app update checks.

## Installation and source

- **Install** from the [App Store](https://apps.apple.com/app/id6852107321) or [join TestFlight](https://testflight.apple.com/join/v1gJrgH4). The one-time purchase is available outside mainland China at local store pricing. Signed Android APKs are available on [GitHub Releases](https://github.com/mionio233-collab/dsharness-go/releases/latest).
- **Build** from [iOS v1.3.2 source](iosApp) using the [Xcode guide](iosApp/README.md), or from [Android v1.3.2 source](app) using the [Android build guide](docs/BUILDING.md). Unsigned IPAs from [GitHub Releases](https://github.com/mionio233-collab/dsharness-go/releases) require signing.

<sub>All app screenshots were captured on a physical iPhone in the matching interface language. Some show selected areas, with private hostnames redacted. Features vary by installed build and distribution channel.</sub>

[Changelog](CHANGELOG.md) · [Feedback](https://github.com/mionio233-collab/dsharness-go/issues) · [Privacy](https://dsharnessgo.top/privacy.html) · [Terms](https://dsharnessgo.top/terms.html) · [AGPL-3.0](LICENSE) · [Third-party licenses](THIRD_PARTY_LICENSES)

DSHarness Go is an independent third-party client with no affiliation, agency relationship, partnership or endorsement from DeepSeek. DeepSeek retains its names, trademarks, logos and copyrights. Third-party components and community assets remain subject to their respective licenses.
