<p align="center">
  <a href="README.md">简体中文</a>　·　<b>English</b>
</p>

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="assets/readme/dark-en.webp">
  <img src="assets/readme/hero-en.webp" width="100%" alt="DSHarness Go on iPhone, showing the chat home screen and plugin hub">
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
  <img src="assets/readme/voice-en.webp" width="100%" alt="Voice settings, local speech packs and voice selection on iPhone">
</p>

Tap the sound wave in **Chat**. Ask “Is Saturday a good day for a hike?” While the answer is playing, try “Actually, Sunday morning. Somewhere near the subway.” The app stops speaking to listen to your new request. For dictation, hold the microphone and slide up to cancel.

- **Interrupt naturally.** Full-duplex voice plays replies sentence by sentence. Use standard interruption detection on speaker, sensitive mode with headphones or tap-only control.
- **Switch between speaking and typing.** Mute the mic, type a question or add a picture from Photos or the camera. Toggle synchronized text, cues and automatic read-aloud. Change models or voices in the session. Temporary chats disappear when you exit.
- **Choose a voice.** Preview voices, change speed and expression, record and transcribe a sample, or design a voice from a description. Only clone your own voice or one you have permission to use.
- **Pick a separate voice model.** Let the app favor fast Flash models from configured providers, pin a model or follow your active chat. Automatic selection leaves your main chat settings unchanged.

### Weather, places and directions

<p align="center">
  <a href="assets/readme/live-weather.webp"><img src="assets/readme/live-weather.webp" width="31%" alt="Xiamen forecast with hourly temperatures and precipitation in live voice"></a>
  <a href="assets/readme/live-places.webp"><img src="assets/readme/live-places.webp" width="31%" alt="Cafés near the Bund in Shanghai with map previews"></a>
  <a href="assets/readme/live-address.webp"><img src="assets/readme/live-address.webp" width="31%" alt="Street address, map choices and Copy Address on iPhone"></a>
</p>

**Check the forecast.** Ask about Xiamen to see current conditions and an hourly breakdown. Switch between temperature, precipitation and wind.

**Find an address.** Ask for cafés near the Bund in Shanghai. Tap a place to see its street address, copy it, or open directions in an installed app such as Amap, Baidu, Tencent, Google or Apple Maps.

<sub>Tap a screenshot to enlarge it. These iPhone captures show the Open-Meteo card in an earlier build. The iOS 1.3.2 source uses MapKit and requires the WeatherKit entitlement for forecasts.</sub>

### Download only the speech packs you need

| Engine | What it does on iPhone | Size |
| --- | --- | ---: |
| **SenseVoice Small** | Recognizes Mandarin, Cantonese, English, Japanese and Korean for chat and dictation | 228 MB |
| **Kokoro** | 103 Chinese and English voices for live replies, previews and read-aloud | 177 MB |
| **ZipVoice** | Clones a Chinese or English voice from reference audio without training | 187 MB |
| **OmniVoice Q4 / Q8** | Metal-accelerated multilingual speech, cloning and voice design. Model weights are for noncommercial use only | 659 MB / 1.39 GB |

In voice settings, choose Hugging Face or a mirror, resume a download or remove a pack. **Local recognition and synthesis need no voice API key.** The model you choose determines whether replies require internet access. Cloud services, weather and place search still need a connection.

<details>
<summary><b>iPhone screenshots, latency and echo control</b></summary>

<p align="center">
  <img src="assets/readme/voices.webp" width="31%" alt="Local neural voice packs">
  <img src="assets/readme/tones1.webp" width="31%" alt="Voice gallery and expression settings">
  <img src="assets/readme/tones2.webp" width="31%" alt="Speech rate, text sync, cues and interruption sensitivity">
</p>

- **Turn detection** now waits 0.52 seconds of silence instead of 0.88, or as little as 0.34 seconds after final punctuation. OmniVoice warms up Metal in advance. Model response time varies independently.
- **Speaker mode** combines echo cancellation, brief volume reduction and transcript checks to reduce false interruptions.
- **Other engines** include SiliconFlow CosyVoice2 / IndexTTS2, Fish Audio, self-hosted Fish Speech, MiniMax and OpenAI-compatible services. Reuse provider credentials or supply a separate key. System speech is available as a fallback. Check upload rights before sending a sample to a cloud service.
- **Building from source?** Follow the [native speech framework instructions](iosApp/README.md) to enable on-device neural speech. Builds without these frameworks can still use system speech.

</details>

<a id="math"></a>

## Math symbols and LaTeX

<p align="center">
  <img src="assets/readme/math-en.webp" width="100%" alt="Previewing the Gaussian integral on iPhone and confirming it as an attachment">
</p>

1. **Type or paste.** Tap `ƒx` for fractions, roots, superscripts, subscripts, integrals, sums, limits and piecewise functions. Insert `±`, `α`, `π`, `≤`, `≥` and `→` directly or paste LaTeX.
2. **Confirm.** Check the preview and attach the formula. The composer clears so you can ask “Why does the integral equal half the square root of π?” The model receives the original LaTeX.
3. **Read.** Inline math flows with text. Scroll long equations sideways. Native offline typesetting handles matrices, vectors, binomials and multiline fractions across the composer, messages, replies and tables.

**Try pasting this**

```latex
$$\int_0^\infty e^{-x^2}\,dx = \frac{\sqrt{\pi}}{2}$$
```

The latest parser recognizes bare multiline LaTeX and avoids mistaking paths for formulas. Resending formulas is fixed. Markdown tables wrap long cells, scroll within a bounded area and pin the header and first column. Copy tables as CSV or Markdown.

<a id="reasoning"></a>

## Five reasoning levels and the starlight slider

<p align="center">
  <a href="assets/readme/reason-en.webp"><img src="assets/readme/reason-en.webp" width="100%" alt="High reasoning with the lightning bolt enabled on iPhone, with a close-up of the starlight slider"></a>
</p>

Tap the model name and open the reasoning controls. Slide between **Off, Low, Medium, High and Ultra**. Try a lower setting for a quick rewrite and move right for a multi-step proof.

Select **Ultra** or tap the **lightning bolt** to see streaks of light cross a blue-to-violet track. The reset arrow returns to Medium and turns off Boost. Supported reasoning parameters vary by model.

<details>
<summary><b>Compare the model menu, standard slider and starlight effect on iPhone</b></summary>

<p align="center">
  <a href="assets/readme/models.webp"><img src="assets/readme/models.webp" width="31%" alt="Reasoning control in the model menu"></a>
  <a href="assets/readme/standard.webp"><img src="assets/readme/standard.webp" width="31%" alt="High with Boost off"></a>
  <a href="assets/readme/stars.webp"><img src="assets/readme/stars.webp" width="31%" alt="High with Boost on"></a>
</p>

</details>

<a id="desktop"></a>

## Desktop pairing

<p align="center">
  <a href="assets/readme/desktop-en.webp"><img src="assets/readme/desktop-en.webp" width="100%" alt="Connection illustration beside the iPhone pairing panel for QR codes and pairing keys"></a>
</p>

Step away from your desk while a task runs. On iPhone you can check its progress, add instructions, answer tool questions, approve actions and receive files.

1. Install [DSH Go-workspace](https://github.com/Xiamen-Menggenda-Technology-Co-Ltd/DSH-Go-workspace-site/releases/tag/plugin-v0.6.4-desktop.16) on your computer with the command below.
2. Open desktop pairing from the iPhone sidebar. If both devices use the same account, select an online computer through the relay.
3. On the same local network, you can also scan the QR code on your computer or paste a pairing link or key.

```sh
dsh plugin --profile web add https://github.com/Xiamen-Menggenda-Technology-Co-Ltd/DSH-Go-workspace-site/releases/download/plugin-v0.6.4-desktop.16/dsh-go-workspace-0.6.4-desktop.16.tgz
```

Desktop plugin `0.6.4-desktop.16` supports DSH 0.3, React 19, interactive `questions` and a Liquid Glass control panel.

<a id="tasks"></a>

## Workspace and automations

<p align="center">
  <a href="assets/readme/workspace-en.webp"><img src="assets/readme/workspace-en.webp" width="100%" alt="Daily schedule and tool permissions in the automation editor alongside the iPhone workspace"></a>
</p>

**A daily project briefing**　Open scheduled tasks in the sidebar and create a task with “Summarize yesterday’s progress and list three follow-ups for today.” Choose the model, destination workspace and schedule. Grant file writes, web access and image generation separately. Open the run history for the full conversation and report.

**Timing on iOS**　The system schedules background runs. For a specific trigger time, use the DSHarness automation action in a personal automation in Shortcuts.

**Open the workspace**　Tap `+` beside the composer and open the workspace. Manage files in Quick Actions, switch sandbox tabs in Terminal and review tool calls in Timeline. Queue another message while a reply is streaming.

<p align="center">
  <a href="assets/readme/ios-actions.webp"><img src="assets/readme/ios-actions.webp" width="23%" alt="Tools and attachments"></a>
  <a href="assets/readme/bench.webp"><img src="assets/readme/bench.webp" width="23%" alt="Workspace shortcuts"></a>
  <a href="assets/readme/terminal.webp"><img src="assets/readme/terminal.webp" width="23%" alt="Sandbox terminal"></a>
  <a href="assets/readme/schedule.webp"><img src="assets/readme/schedule.webp" width="23%" alt="New scheduled task"></a>
</p>

<details>
<summary><b>Temporary chat and history</b></summary>

Use a temporary chat to try a prompt without keeping the thread after you leave. Replay existing conversations in the workspace or import a `conversations.json` export from DeepSeek.

<p align="center">
  <a href="assets/readme/temporary.webp"><img src="assets/readme/temporary.webp" width="31%" alt="Temporary chat"></a>
</p>

</details>

### Local models, media and iPhone tools

<p align="center">
  <a href="assets/readme/local.webp"><img src="assets/readme/local.webp" width="31%" alt="GGUF imports, model sources and storage"></a>
  <a href="assets/readme/media.webp"><img src="assets/readme/media.webp" width="31%" alt="Image, music and video provider settings"></a>
  <a href="assets/readme/skills.webp"><img src="assets/readme/skills.webp" width="31%" alt="Siri Shortcuts, tool permissions and local skills"></a>
</p>

Import GGUF files or manage downloads in Local Models. Check memory requirements before downloading. Set up separate providers for images, music and video. Manage Siri Shortcuts, permissions and `SKILL.md` files in iPhone tools, or set a workspace to read-only.

<a id="glass"></a>

## Liquid Glass, plugins and sharing

<p align="center">
  <a href="assets/readme/looks-en.webp"><img src="assets/readme/looks-en.webp" width="100%" alt="Liquid Glass share card, theme and blur options, and the plugin hub"></a>
</p>

Choose a color, blur intensity and app icon, or explore glass effects, thinking animations and pets in the [plugin hub](https://github.com/mionio233-collab/dsh-go-plugins). Create a share card in the workspace, choose how many turns to include and decide whether to show prompts and statistics before saving the image.

<details>
<summary><b>View themes, icons, plugins and the share card on iPhone</b></summary>

<p align="center">
  <a href="assets/readme/theme.webp"><img src="assets/readme/theme.webp" width="23%" alt="Appearance, icons and colors"></a>
  <a href="assets/readme/appearance.webp"><img src="assets/readme/appearance.webp" width="23%" alt="Theme plugins and blur levels"></a>
  <a href="assets/readme/plugins.webp"><img src="assets/readme/plugins.webp" width="23%" alt="Plugin hub"></a>
  <a href="assets/readme/share.webp"><img src="assets/readme/share.webp" width="23%" alt="Share card preview"></a>
</p>

</details>

## More updates · December 25–30

| Area | What changed |
| --- | --- |
| Native workspace | SwiftUI and iOS 26 Liquid Glass, four task modes and approval levels, up to 16 tool rounds, a sandbox terminal, Calendar, Reminders, navigation, sharing and Shortcuts. Fixes for Anthropic tool results and reasoning budgets. |
| Conversations | Separate drafts, attachments, equations, task modes and workspaces. Background jobs leave the composer free. Incremental saves preserve history and help prevent deleted threads from returning. |
| Documents and media | Create and open Word, PowerPoint and Excel files. Improved Office compatibility and photo errors. Generate images, music and video, view HTML, SVG, PDF, ZIP, code and media, replay chats and export glass-style share cards. |
| Appearance | Five themes, three blur levels, four app icons, a dotted wave between Chat and Tasks, a blurred header and a dark aurora backdrop. Smoother plugin scrolling on 120 Hz displays, image caching and streaming improvements. |
| Accounts and languages | Seven interface languages, clearer location prompts, username checks before signup, reusable verification on retry and account deletion in the app. Improved token refresh, credential cleanup and desktop certificate validation. |
| Automation and files | Schedule tasks, enforce read-only permissions, keep same-name attachments separate and validate imports and model replacements before writing. |

Update through the App Store or TestFlight for those channels. GitHub builds retain in-app update checks.

## Installation and source

- **Install** from the [App Store](https://apps.apple.com/app/id6852107321) or [join TestFlight](https://testflight.apple.com/join/v1gJrgH4). The one-time purchase is available outside mainland China at local store pricing.
- **Build** from [iOS v1.3.2 source](iosApp) using the [Xcode guide](iosApp/README.md). Unsigned IPAs from [GitHub Releases](https://github.com/mionio233-collab/dsharness-go/releases) require signing.

<sub>All app screenshots were captured on an iPhone. Some show selected areas. Features vary by installed build and distribution channel.</sub>

[Changelog](CHANGELOG.md) · [Feedback](https://github.com/mionio233-collab/dsharness-go/issues) · [Privacy](https://dsharnessgo.top/privacy.html) · [Terms](https://dsharnessgo.top/terms.html) · [AGPL-3.0](LICENSE) · [Third-party licenses](THIRD_PARTY_LICENSES)

DSHarness Go is an independent third-party client with no affiliation, agency relationship, partnership or endorsement from DeepSeek. DeepSeek retains its names, trademarks, logos and copyrights. Third-party components and community assets remain subject to their respective licenses.
