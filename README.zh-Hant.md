<p align="center">
  <a href="README.md">简体中文</a> · <b>繁體中文</b> · <a href="README.en.md">English</a> · <a href="README.ja.md">日本語</a> · <a href="README.ko.md">한국어</a> · <a href="README.es.md">Español</a> · <a href="README.fr.md">Français</a>
</p>

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="assets/readme/zh-Hant/dark.webp">
  <img src="assets/readme/zh-Hant/hero.webp" width="100%" alt="DSHarness Go，把 AI 助手裝進口袋。iPhone 繁體中文聊天首頁與外掛市集實機截圖">
</picture>

<h1 align="center">DSHarness Go</h1>

<p align="center">
  在 iPhone 上使用 DeepSeek Harness。開口與 AI 討論思路、寫下公式一起推導，離開電腦也能繼續手邊的專案。
</p>

<a id="download"></a>
<p align="center">
  <b><a href="https://apps.apple.com/app/id6852107321">App Store ↗</a>　 ·　 <a href="https://testflight.apple.com/join/v1gJrgH4">加入 TestFlight ↗</a></b>
</p>
<p align="center">
  <sub>iOS 18+ · iOS 26 原生液態玻璃　｜　<a href="https://github.com/mionio233-collab/dsharness-go/releases">全部版本與 IPA</a>　｜　<a href="https://dsharnessgo.top/">官網</a>　｜　<a href="CHANGELOG.md">更新日誌</a></sub>
</p>

<p align="center">
  <a href="#live">即時語音</a>　·　<a href="#math">數學公式</a>　·　<a href="#reasoning">星光推理條</a>　·　<a href="#desktop">電腦互聯</a>　·　<a href="#tasks">工作台</a>　·　<a href="#glass">主題與外掛</a>
</p>

> **第一次使用？** 在手機上設定 DeepSeek、OpenAI、Anthropic 或相容服務，就能立即開始聊天。想接續電腦上的對話，請參閱[電腦互聯](#desktop)。

<a id="live"></a>

## 即時語音對話

<p align="center">
  <img src="assets/readme/zh-Hant/voice.webp" width="100%" alt="iPhone 實機，即時語音與音色設定、本機離線神經語音包與對話音色庫">
</p>

在**聊天模式**點按輸入框右側的聲波按鈕。長按麥克風則是聽寫，上滑即可取消。試著問「週六適合健行嗎？」聽到一半，直接說「等等，改成週日上午，找個離捷運站近的地方」。AI 會立刻停下播報，接著聆聽你的新需求。

- **邊說邊聽**　全雙工對話支援連續追問、分句播報與中途打斷。擴音建議選「標準防誤觸」，戴耳機可選「靈敏打斷」，也可設為「僅點擊打斷」。
- **語音與文字隨時切換**　靜音後可直接打字，或從相機、相簿補充圖片。支援「音字同步顯示」與「即時會話互動提示音」。iOS 可開關「自動朗讀回覆」，並在對話中切換模型與音色。臨時對話退出後不保留紀錄。
- **換一種聲音**　試聽預設音色，微調語速、情緒與說話風格。匯入自己的錄音或經授權的樣本來複製聲音。iPhone 亦支援錄製、轉寫與回放樣本，並用文字描述理想音色。
- **為語音單獨選擇模型**　自動從已設定的服務商中優先挑選回應迅速的 Flash 模型，也可固定單一模型或跟隨目前聊天。語音自動選模不會更動主聊天的推理設定。

### 即時對話中的天氣、地點與地址

<p align="center">
  <a href="assets/readme/zh-Hant/live-weather.webp"><img src="assets/readme/zh-Hant/live-weather.webp" width="31%" alt="台北天氣卡片，目前氣溫、降水機率與逐小時預報"></a>
  <a href="assets/readme/zh-Hans/live-places.webp"><img src="assets/readme/zh-Hans/live-places.webp" width="31%" alt="上海外灘附近的咖啡館推薦與地圖縮圖"></a>
  <a href="assets/readme/zh-Hans/live-address.webp"><img src="assets/readme/zh-Hans/live-address.webp" width="31%" alt="咖啡館街道地址、地圖選擇與複製地址按鈕"></a>
</p>

**「台北今天天氣怎麼樣？」**　天氣卡片顯示目前氣溫、最高溫、最低溫與降水機率。切換「溫度」「降水」「風」，即可逐小時檢視。

**「上海外灘附近有哪些咖啡館？」**　點開地點卡片檢視街道地址，可直接複製，或選擇已安裝的高德、百度、騰訊、Google 或 Apple 地圖導航。

<sub>點擊圖片可放大檢視。截圖來自 iPhone 真機執行的 v1.3.2 版本，天氣採用 Apple WeatherKit，地點搜尋採用 MapKit；自行編譯原始碼時，天氣卡片需要 WeatherKit 簽章權限。</sub>

### 語音包，按需下載

| 本機引擎 | 能做什麼 | 下載量 |
| --- | --- | ---: |
| **SenseVoice Small** | 辨識華語、粵語、英語、日語、韓語，支援即時對話與輸入框聽寫 | 約 228 MB |
| **Kokoro** | 103 種中英音色，支援即時播報、試聽與聊天訊息朗讀 | 約 177 MB |
| **ZipVoice** | 以參考音訊在本機複製中英聲音，無需訓練 | 約 187 MB |
| **OmniVoice Q4 / Q8** | 使用 Metal 加速多語種合成、聲音複製與文字設計音色，模型權重僅限非商業用途 | 659 MB / 1.39 GB |

在「設定 → 即時語音與音色」選擇 Hugging Face 或鏡像源，支援斷點續傳與移除語音包。**離線辨識與合成無需語音 API Key**。回答是否需連網取決於所選模型，雲端服務及天氣、地點查詢仍需要網路連線。

<details>
<summary><b>檢視 iPhone 語音設定實拍、延遲與回音控制</b></summary>

<p align="center">
  <img src="assets/readme/zh-Hant/voices.webp" width="31%" alt="iPhone 本機離線神經語音包">
  <img src="assets/readme/zh-Hant/tones1.webp" width="31%" alt="iPhone 對話音色庫與情緒選擇">
  <img src="assets/readme/zh-Hant/tones2.webp" width="31%" alt="iPhone 語速、音字同步、提示音與打斷靈敏度">
</p>

- **iOS** 將判斷一句話結束的靜音間隔從 0.88 秒縮短至 0.52 秒，遇到句末標點可進一步縮短至 0.34 秒。OmniVoice 會預先暖機 Metal，降低開口前的等待時間。這些間隔不代表模型回應時間。
- **擴音防誤觸** 結合硬體回音消除、短暫降音與語音內容比對，避免 AI 被自己的播報聲打斷。
- **更多聲音** 支援矽基流動 CosyVoice2 / IndexTTS2、Fish Audio 或自建 Fish Speech、MiniMax、OpenAI 相容服務。可設定獨立金鑰、沿用服務商設定並提供系統語音備援。使用雲端複製前，請確認有權上傳該樣本。
- **自行編譯 iOS** 時，需額外[建置原生語音框架](iosApp/README.md)。未連結框架的建置仍可使用系統語音。

</details>

<a id="math"></a>

## 數學符號與 LaTeX 公式

<p align="center">
  <img src="assets/readme/zh-Hant/math.webp" width="100%" alt="iPhone 實機，高斯積分從即時預覽到確認公式附件">
</p>

1. **輸入**　點 `ƒx` 插入分數、根號、上下標、積分、求和、極限與分段函數。常用符號 `±`、`α`、`π`、`≤`、`≥`、`→` 可直接點選，也可直接貼上整段 LaTeX。
2. **確認**　檢查即時預覽，點「確認公式」。公式會像照片一樣收進附件，騰出輸入框。接著問「為什麼這個積分等於根號 π 的一半？」模型會收到完整 LaTeX。
3. **閱讀**　行內公式隨文字自然排列，長公式可橫向滑動。原生離線排版涵蓋輸入框、訊息氣泡、模型回覆與表格，支援矩陣、向量、組合數與跨行分式。

**複製這段試試**

```latex
$$\int_0^\infty e^{-x^2}\,dx = \frac{\sqrt{\pi}}{2}$$
```

新版強化了多行裸 LaTeX 辨識，修復公式重送與路徑誤判。Markdown 表格支援橫向捲動及複製 CSV 或 Markdown。iOS 上長文字自動換行、大表格限制寬高，捲動時表頭與首欄保持固定可見。

<a id="reasoning"></a>

## 五檔推理等級與星光條

<p align="center">
  <a href="assets/readme/zh-Hant/reason.webp"><img src="assets/readme/zh-Hant/reason.webp" width="100%" alt="iPhone 思考等級面板，目前為高檔，開啟閃電加速後顯示藍紫色星光條"></a>
</p>

點按頂部模型名稱，打開「思考等級」。由左至右滑過 **關閉、低、中、高、Ultra**。整理簡訊可調低，遇到需分步推導的題目再往右滑。

選擇 **Ultra** 或點亮左側的 **⚡ 閃電加速**，藍色滑條即化為藍紫漸層並帶有流星拖尾。點右側回轉箭頭，回復為「中」並關閉加速。各模型支援的推理參數依供應商而異。

<details>
<summary><b>對比 iPhone 實機上的模型選單、一般滑條與星光條</b></summary>

<p align="center">
  <a href="assets/readme/zh-Hant/models.webp"><img src="assets/readme/zh-Hant/models.webp" width="31%" alt="模型選單中的思考等級入口"></a>
  <a href="assets/readme/zh-Hant/standard.webp"><img src="assets/readme/zh-Hant/standard.webp" width="31%" alt="高檔推理，閃電關閉"></a>
  <a href="assets/readme/zh-Hant/stars.webp"><img src="assets/readme/zh-Hant/stars.webp" width="31%" alt="高檔推理，閃電開啟"></a>
</p>

</details>

<a id="desktop"></a>

## 電腦互聯

<p align="center">
  <a href="assets/readme/zh-Hant/desktop.webp"><img src="assets/readme/zh-Hant/desktop.webp" width="100%" alt="iPhone 上的區網掃碼與配對金鑰輸入區，左側為連線示意圖"></a>
</p>

電腦上的任務還在執行，出門後也能用 iPhone 檢視進度、補充需求、回答工具提問、審批操作與接收檔案。

1. 在電腦上安裝 [DSH Go-workspace](https://github.com/Xiamen-Menggenda-Technology-Co-Ltd/DSH-Go-workspace-site/releases/tag/plugin-v0.6.4-desktop.16)，下方為安裝指令。
2. 在 iPhone 側欄點「連線電腦端」。同一帳號可透過中繼選擇線上電腦。
3. 同一區網內也可展開「其他方式：區網掃碼 / 貼上配對金鑰」，掃描電腦顯示的 QR 碼，或貼上配對連結與金鑰。

```sh
dsh plugin --profile web add https://github.com/Xiamen-Menggenda-Technology-Co-Ltd/DSH-Go-workspace-site/releases/download/plugin-v0.6.4-desktop.16/dsh-go-workspace-0.6.4-desktop.16.tgz
```

桌面外掛 `0.6.4-desktop.16` 適配 DSH 0.3 與 React 19，支援 `questions` 互動提問與液態玻璃控制面板。

<a id="tasks"></a>

## 工作台與自動化

<p align="center">
  <a href="assets/readme/zh-Hant/workspace.webp"><img src="assets/readme/zh-Hant/workspace.webp" width="100%" alt="新建自動化任務、每日定時與工具權限設定，右側為 iPhone 工作台"></a>
</p>

**每天整理一份早報**　在側欄點「已排程」，新建自動化任務，寫下「彙整昨天的專案進度，列出今天要跟進的三件事」。選擇模型、歸檔工作區與時間，並分別決定能否寫入檔案、連網抓取或呼叫生圖工具。執行紀錄中可查看完整對話與報告。

**iOS 定時執行**　背景執行時間由系統排程。若需依指定時間觸發，可在「捷徑 → 個人自動化」中加入「執行 DSHarness 自動化任務」。

**開啟工作台**　點輸入框旁的 `+`，選擇「開啟工作台」。在「快捷」管理工作區檔案，在「終端機」切換沙箱分頁，在「時間軸」檢視目前對話的工具呼叫。回覆生成期間，下一則訊息可先排隊。

<p align="center">
  <a href="assets/readme/zh-Hant/ios-actions.webp"><img src="assets/readme/zh-Hant/ios-actions.webp" width="23%" alt="工具與附件選單"></a>
  <a href="assets/readme/zh-Hant/bench.webp"><img src="assets/readme/zh-Hant/bench.webp" width="23%" alt="工作台快捷操作"></a>
  <a href="assets/readme/zh-Hant/terminal.webp"><img src="assets/readme/zh-Hant/terminal.webp" width="23%" alt="本機沙箱終端機"></a>
  <a href="assets/readme/zh-Hant/schedule.webp"><img src="assets/readme/zh-Hant/schedule.webp" width="23%" alt="新建自動化任務"></a>
</p>

<details>
<summary><b>臨時對話與歷史紀錄</b></summary>

想單獨測試一句提示詞，可以開啟臨時對話，退出後不會保留紀錄。既有對話可從工作台回放，也能從 DeepSeek 匯出的 `conversations.json` 匯入聊天紀錄。

<p align="center">
  <a href="assets/readme/zh-Hant/temporary.webp"><img src="assets/readme/zh-Hant/temporary.webp" width="31%" alt="臨時對話"></a>
</p>

</details>

### 本機模型、多模態與手機能力

<p align="center">
  <a href="assets/readme/zh-Hant/local.webp"><img src="assets/readme/zh-Hant/local.webp" width="31%" alt="本機模型下載源、GGUF 匯入與儲存空間管理"></a>
  <a href="assets/readme/zh-Hant/media.webp"><img src="assets/readme/zh-Hant/media.webp" width="31%" alt="圖片、音樂與影片服務商設定"></a>
  <a href="assets/readme/zh-Hant/skills.webp"><img src="assets/readme/zh-Hant/skills.webp" width="31%" alt="Siri 捷徑、權限分級與本機 AI 技能"></a>
</p>

在「本機模型」中匯入 GGUF 或管理下載，選模前可先確認記憶體提示。「多模態」可為圖片、音樂與影片分別設定服務商。在「手機能力與 AI 技能」管理 Siri 捷徑、系統權限與 `SKILL.md`，亦可將工作區設為唯讀。

<a id="glass"></a>

## 液態玻璃、外掛與分享

<p align="center">
  <a href="assets/readme/zh-Hant/looks.webp"><img src="assets/readme/zh-Hant/looks.webp" width="100%" alt="液態玻璃分享快照卡、主題與磨砂選項、外掛市集"></a>
</p>

自訂主題配色、磨砂強度與桌面圖示，或前往[外掛市集](https://github.com/mionio233-collab/dsh-go-plugins)安裝玻璃材質、思考動效與桌寵。想分享一段討論，在工作台選擇「生成分享快照卡」，挑選輪數及是否包含提問與統計，預覽後即可儲存或分享圖片。

<details>
<summary><b>檢視主題、圖示、外掛與分享快照卡實拍</b></summary>

<p align="center">
  <a href="assets/readme/zh-Hant/theme.webp"><img src="assets/readme/zh-Hant/theme.webp" width="23%" alt="外觀、圖示風格與配色"></a>
  <a href="assets/readme/zh-Hant/appearance.webp"><img src="assets/readme/zh-Hant/appearance.webp" width="23%" alt="主題外掛與磨砂強度"></a>
  <a href="assets/readme/zh-Hant/plugins.webp"><img src="assets/readme/zh-Hant/plugins.webp" width="23%" alt="外掛市集"></a>
  <a href="assets/readme/zh-Hant/share.webp"><img src="assets/readme/zh-Hant/share.webp" width="23%" alt="分享快照卡預覽"></a>
</p>

</details>

## 近期更新 · 12 月 25 日至 30 日

| 功能 | 使用上的變化 |
| --- | --- |
| 原生 iOS 工作台 | SwiftUI 用戶端適配 iOS 26 液態玻璃。支援四級任務模式與四級審批、最多 16 輪工具呼叫、沙箱終端機、行事曆、提醒事項、導航、分享與捷徑。修正 Anthropic 工具結果與推理預算。 |
| 對話與工作區 | 每個對話獨立保留草稿、附件、公式、任務模式與工作區。背景任務不佔用目前輸入框。按對話增量存檔，降低紀錄遺失與已刪對話重現的風險。 |
| 文件與創作 | 原生建立與檢視 Word、PowerPoint、Excel。改善 Office 相容性與相簿權限提示。可創作圖片、音樂與影片，於 App 內檢視 HTML、SVG、PDF、ZIP、程式碼與影音，支援對話回放與玻璃分享卡。 |
| 主題與外掛 | 五套主題、三檔磨砂與四款圖示。針對 120 Hz 螢幕最佳化外掛市集捲動、圖片快取與串流顯示。聊天與任務切換加入點陣波動效，頂部採漸進模糊，深色主題搭配極光背景。 |
| 帳號與語言 | 補齊七語介面（简体中文、繁體中文、English、日本語、한국어、Español、Français）與定位授權提示。註冊前先驗證使用者名稱，重試時沿用有效驗證憑證。支援 App 內註銷帳號，強化並發登入刷新、憑證清理與桌面憑證校驗。 |
| 自動化與檔案 | 支援定時任務。唯讀任務限制寫入，同名附件分別儲存，匯入檔案與替換模型前皆先校驗再寫入。 |

App Store 與 TestFlight 透過各自管道更新。GitHub 建置保留 App 內更新檢查。

## 安裝與原始碼

- **直接使用**　於 [App Store](https://apps.apple.com/app/id6852107321) 買斷下載，或加入 [TestFlight 公測](https://testflight.apple.com/join/v1gJrgH4)。商店版於非中國大陸地區上架，價格依當地商店為準。
- **自行建置**　參閱 [iOS v1.3.3 原始碼](iosApp) 與 [Xcode 建置指南](iosApp/README.md)。[GitHub Releases](https://github.com/mionio233-collab/dsharness-go/releases) 提供的未簽章 IPA 需自行簽章。

<sub>本頁所有應用程式截圖皆取自 iPhone 真機繁體中文介面實拍，部分僅展示相關區域並已完成網域脫敏。各發行管道更新節奏不同，實際功能以已安裝版本為準。</sub>

[完整更新日誌](CHANGELOG.md) · [回報問題](https://github.com/mionio233-collab/dsharness-go/issues) · [隱私政策](https://dsharnessgo.top/privacy.html) · [使用條款](https://dsharnessgo.top/terms.html) · [AGPL-3.0](LICENSE) · [第三方授權](THIRD_PARTY_LICENSES)

DSHarness Go 為獨立開發的第三方行動用戶端，與 DeepSeek 公司無隸屬、代理、合作或背書關係。DeepSeek Harness 相關名稱、標誌、商標與著作權歸 DeepSeek 公司所有。第三方元件與社群素材歸各自權利人所有，適用各自授權條款。
