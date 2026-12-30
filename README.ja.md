<p align="center">
  <a href="README.md">简体中文</a> · <a href="README.zh-Hant.md">繁體中文</a> · <a href="README.en.md">English</a> · <b>日本語</b> · <a href="README.ko.md">한국어</a> · <a href="README.es.md">Español</a> · <a href="README.fr.md">Français</a>
</p>

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="assets/readme/ja/dark.webp">
  <img src="assets/readme/ja/hero.webp" width="100%" alt="iPhone 実機上の DSHarness Go（日本語チャットホーム画面とプラグインハブ）">
</picture>

<h1 align="center">DSHarness Go</h1>

<p align="center">
  DeepSeek Harness を iPhone で。声でアイデアを練り、数式を一緒に展開し、PC を離れても作業の続きを進められます。
</p>

<a id="download"></a>
<p align="center">
  <b><a href="https://apps.apple.com/app/id6852107321">App Store ↗</a>　 ·　 <a href="https://testflight.apple.com/join/v1gJrgH4">TestFlight に参加 ↗</a></b>
</p>
<p align="center">
  <sub>iOS 18+ · iOS 26 ネイティブ Liquid Glass　｜　<a href="https://github.com/mionio233-collab/dsharness-go/releases">リリース・IPA</a>　｜　<a href="https://dsharnessgo.top/">公式サイト</a>　｜　<a href="CHANGELOG.md">変更履歴</a></sub>
</p>

<p align="center">
  <a href="#live">ライブ音声</a>　·　<a href="#math">数式</a>　·　<a href="#reasoning">推論レベル</a>　·　<a href="#desktop">PC連携</a>　·　<a href="#tasks">ワークベンチ</a>　·　<a href="#glass">テーマ・プラグイン</a>
</p>

> **初めてお使いですか？** DeepSeek、OpenAI、Anthropic などの互換プロバイダーを設定すればすぐにチャットを始められます。PC 上のセッションを引き継ぐには[PC連携](#desktop)をご覧ください。

<a id="live"></a>

## ライブ音声会話

<p align="center">
  <img src="assets/readme/ja/voice.webp" width="100%" alt="iPhone 実機のライブ音声・ボイス設定、端末内オフライン音声パック、ボイス選択">
</p>

**チャット**画面の入力欄右側にある波形ボタンをタップします。マイクを長押しすると音声入力、上にスワイプするとキャンセルできます。「土曜日はハイキング日和かな？」と尋ねて、返答の途中で「待って、日曜の午前中に変更して、駅から近い場所を探して」とそのまま話しかけてみてください。AI は読み上げを止めて新しい要望に耳を傾けます。

- **自然な割り込み会話**　全二重会話により文単位でテンポよく応答し、途中で自然に遮れます。スピーカー再生時は「標準（誤検出防止）」、イヤホン時は「高感度」、手動制御したいときは「タップのみ」を選べます。
- **音声とテキストを自在に切り替え**　ミュート後にテキスト入力したり、写真やカメラから画像を追加できます。「音声同期テキスト表示」「ライブ会話チャイム音」「返信を自動で読み上げ」の切り替えや、会話中のモデル・ボイス変更にも対応。一時チャットは終了後に履歴を残しません。
- **好みの声を選ぶ**　プリセットボイスの試聴に加え、話す速度・会話トーンを調整可能。許可された音声サンプルの録音・文字起こし・再生によるボイスクローンや、テキストからのボイス設計にも対応します。
- **音声専用モデルを選択**　設定済みプロバイダーから高速な Flash モデルを自動優先することも、特定のモデルを固定することも、チャット設定に追従させることもできます。音声側の自動選択はチャット本体の推論設定に影響しません。

### ライブ会話内の天気・スポット・住所カード

<p align="center">
  <a href="assets/readme/ja/live-weather.webp"><img src="assets/readme/ja/live-weather.webp" width="31%" alt="上海の現在気温・降水確率・時間別予報を表示する天気カード"></a>
  <a href="assets/readme/ja/live-places.webp"><img src="assets/readme/ja/live-places.webp" width="31%" alt="上海のおすすめカフェと地図サムネイルカード"></a>
  <a href="assets/readme/ja/live-address.webp"><img src="assets/readme/ja/live-address.webp" width="31%" alt="カフェの住所・地図アプリ選択・住所をコピーのアクションシート"></a>
</p>

**「上海の今日の天気は？」**　天気カードに現在の気温、最高・最低気温、降水確率を表示。「気温」「降水」「風」を切り替えて時間別予報を確認できます。

**「上海のおすすめカフェは？」**　スポットカードをタップすると住所を確認・コピーでき、インストール済みの高徳地図・百度地図・騰訊地図・Google マップ・Apple マップで経路案内を開けます。

<sub>画像をタップすると拡大表示されます。スクリーンショットは iPhone 実機（v1.3.2）で撮影。天気カードは Apple WeatherKit、スポット検索は MapKit を使用しています。ソースからビルドする場合、天気カードの表示には WeatherKit エンタイトルメントが必要です。</sub>

### 必要な音声パックだけをダウンロード

| 端末内エンジン | iPhone でできること | サイズ |
| --- | --- | ---: |
| **SenseVoice Small** | 中国語（標準・広東語）・英語・日本語・韓国語の音声認識（ライブ会話・音声入力対応） | 約 228 MB |
| **Kokoro** | 103 種類の中国語・英語ボイスによるリアルタイム応答・試聴・読み上げ | 約 177 MB |
| **ZipVoice** | 参照音声から学習なしで中国語・英語の声を端末内クローン | 約 187 MB |
| **OmniVoice Q4 / Q8** | Metal による多言語音声合成・ボイスクローン・テキストからの声設計（モデル重みは非商用利用限定） | 659 MB / 1.39 GB |

「設定 → ライブ音声・ボイス」から Hugging Face またはミラーを選択し、レジュームダウンロードや削除が可能です。**オフライン認識・合成に音声 API キーは不要**です。回答生成に通信が必要かは選択モデルに依存し、クラウドサービスや天気・スポット検索にはネットワーク接続が必要です。

<details>
<summary><b>iPhone の音声設定実機ショット・応答遅延・エコー制御</b></summary>

<p align="center">
  <img src="assets/readme/ja/voices.webp" width="31%" alt="iPhone 端末内オフラインニューラル音声パック">
  <img src="assets/readme/ja/tones1.webp" width="31%" alt="iPhone ボイスギャラリーと会話トーン設定">
  <img src="assets/readme/ja/tones2.webp" width="31%" alt="iPhone 話す速度・音声同期テキスト表示・チャイム音・割り込み感度">
</p>

- **発話終了の無音判定**を 0.88 秒から 0.52 秒へ短縮し、句点検出時は最短 0.34 秒に改善。OmniVoice は Metal を事前ウォームアップして発声開始までの待ち時間を抑えます（モデルの応答時間とは別）。
- **スピーカー誤検出防止**はハードウェアエコーキャンセル、一時的な音量減衰、発話内容照合を組み合わせ、AI が自分の声で割り込む現象を抑えます。
- **その他の音声エンジン**として SiliconFlow CosyVoice2 / IndexTTS2、Fish Audio、セルフホスト Fish Speech、MiniMax、OpenAI 互換 API に対応。個別キー・プロバイダー設定再利用・システム音声フォールバックを選べます。クラウドクローンを使う前に音声サンプルのアップロード権限をご確認ください。
- **ソースから iOS をビルドする場合**は[ネイティブ音声フレームワーク構築手順](iosApp/README.md)を実行してください。未リンクビルドではシステム音声が利用できます。

</details>

<a id="math"></a>

## 数学記号と LaTeX 数式

<p align="center">
  <img src="assets/readme/ja/math.webp" width="100%" alt="iPhone 実機でガウス積分をリアルタイムプレビューし、数式添付として確定する様子">
</p>

1. **入力**　`ƒx` をタップして分数・平方根・上付き/下付き・積分・総和・極限・場合分けを挿入。`±`、`α`、`π`、`≤`、`≥`、`→` もワンタップで入力でき、LaTeX コードの貼り付けにも対応します。
2. **確定**　ライブプレビューを確認して「数式を確定」をタップ。数式は写真のように添付チップに収まり、入力欄が空くため「この積分がなぜ √π の半分になるの？」とそのまま質問できます。モデルには元の LaTeX が送信されます。
3. **閲覧**　インライン数式は文章に自然になじみ、長い数式は横スクロールできます。行列・ベクトル・二項係数・複数行分数を含め、入力欄・メッセージ・回答・表のすべてをオフラインでネイティブ組版します。

**コピーして試してみてください**

```latex
$$\int_0^\infty e^{-x^2}\,dx = \frac{\sqrt{\pi}}{2}$$
```

最新版では複数行の生 LaTeX 認識を強化し、数式再送信やファイルパスの誤検出を修正しました。Markdown テーブルは横スクロールと CSV / Markdown コピーに対応。長いセルの自動折り返し、高さ・幅制限、ヘッダーと先頭列の固定表示を備えています。

<a id="reasoning"></a>

## 5 段階の推論レベルと星光スライダー

<p align="center">
  <a href="assets/readme/ja/reason.webp"><img src="assets/readme/ja/reason.webp" width="100%" alt="iPhone の思考レベルパネル（高レベル・高速モードオン時の青紫星光スライダー）"></a>
</p>

上部のモデル名をタップして「思考レベル」を開きます。左から **オフ・低・中・高・Ultra** の 5 段階でスライド可能。短い文章整理は低めに、段階的な証明や設計には右へ動かして調整できます。

**Ultra** を選ぶか左の **⚡ 高速モード**をオンにすると、青いバーが青紫のグラデーションと流れ星のアニメーションに変化します。右のリセット矢印で「中」・高速モードオフに戻せます。対応する推論パラメーターはモデルにより異なります。

<details>
<summary><b>iPhone 実機のモデルメニュー・通常スライダー・星光エフェクトを比較</b></summary>

<p align="center">
  <a href="assets/readme/ja/models.webp"><img src="assets/readme/ja/models.webp" width="31%" alt="モデルメニュー内の思考レベル入口"></a>
  <a href="assets/readme/ja/standard.webp"><img src="assets/readme/ja/standard.webp" width="31%" alt="推論レベル高（高速モードオフ）"></a>
  <a href="assets/readme/ja/stars.webp"><img src="assets/readme/ja/stars.webp" width="31%" alt="推論レベル高（高速モードオン）"></a>
</p>

</details>

<a id="desktop"></a>

## PC 連携

<p align="center">
  <a href="assets/readme/ja/desktop.webp"><img src="assets/readme/ja/desktop.webp" width="100%" alt="iPhone の LAN QR スキャン・ペアリングキー入力画面と接続イメージ図"></a>
</p>

PC で走らせたタスクを外出先から iPhone で確認し、追加指示の送信、ツールからの質問への回答、操作の承認、ファイルの受け取りができます。

1. PC に [DSH Go-workspace](https://github.com/Xiamen-Menggenda-Technology-Co-Ltd/DSH-Go-workspace-site/releases/tag/plugin-v0.6.4-desktop.16) を下のコマンドでインストールします。
2. iPhone のサイドバーから「PCに接続」を開きます。同一アカウントならリレー経由でオンラインの PC を選択できます。
3. 同一 LAN 内では「その他：LAN QR スキャン／ペアリングキー」を展開し、PC に表示された QR コードを読み取るかペアリングリンク／キーを貼り付けて接続できます。

```sh
dsh plugin --profile web add https://github.com/Xiamen-Menggenda-Technology-Co-Ltd/DSH-Go-workspace-site/releases/download/plugin-v0.6.4-desktop.16/dsh-go-workspace-0.6.4-desktop.16.tgz
```

デスクトッププラグイン `0.6.4-desktop.16` は DSH 0.3 と React 19 に対応し、対話型 `questions` と Liquid Glass コントロールパネルを備えています。

<a id="tasks"></a>

## ワークベンチとオートメーション

<p align="center">
  <a href="assets/readme/ja/workspace.webp"><img src="assets/readme/ja/workspace.webp" width="100%" alt="自動化を作成画面のスケジュール・ツール権限設定と iPhone ワークベンチ"></a>
</p>

**毎朝のブリーフィングを自動化**　サイドバーの「スケジュール済み」から「自動化を作成」を開き、「昨日のプロジェクト進捗をまとめ、今日フォローすべき 3 項目を挙げて」と入力します。モデル・出力先ワークスペース・時刻を選び、ファイル書き込み・Web 取得・画像生成の許可を個別に設定できます。実行履歴から会話とレポート全文を確認できます。

**iOS での定時実行**　バックグラウンド実行はシステムのスケジューリングに従います。正確な時刻に実行したい場合は「ショートカット → オートメーション」から「DSHarness オートメーションを実行」を設定してください。

**ワークベンチを開く**　入力欄左の `+` から「ワークベンチを開く」を選択。「クイック」でファイルや共有機能を操作し、「ターミナル」でサンドボックスタブを切り替え、「タイムライン」で現在のツール呼び出しを確認できます。応答生成中でも次のメッセージをキューに入れられます。

<p align="center">
  <a href="assets/readme/ja/ios-actions.webp"><img src="assets/readme/ja/ios-actions.webp" width="23%" alt="ツール・添付メニュー"></a>
  <a href="assets/readme/ja/bench.webp"><img src="assets/readme/ja/bench.webp" width="23%" alt="ワークベンチのクイック操作"></a>
  <a href="assets/readme/ja/terminal.webp"><img src="assets/readme/ja/terminal.webp" width="23%" alt="サンドボックスターミナル"></a>
  <a href="assets/readme/ja/schedule.webp"><img src="assets/readme/ja/schedule.webp" width="23%" alt="自動化を作成"></a>
</p>

<details>
<summary><b>一時チャットと履歴管理</b></summary>

プロンプトを軽く試したいときは「一時チャット」を使えます。閉じると履歴は残りません。保存済み会話はワークベンチからリプレイでき、DeepSeek の `conversations.json` エクスポートのインポートにも対応します。

<p align="center">
  <a href="assets/readme/ja/temporary.webp"><img src="assets/readme/ja/temporary.webp" width="31%" alt="一時チャット"></a>
</p>

</details>

### ローカルモデル・マルチモーダル・スマホ機能

<p align="center">
  <a href="assets/readme/ja/local.webp"><img src="assets/readme/ja/local.webp" width="31%" alt="ローカルモデルのダウンロードミラー・GGUF インポート・ストレージ管理"></a>
  <a href="assets/readme/ja/media.webp"><img src="assets/readme/ja/media.webp" width="31%" alt="画像・音楽・動画のマルチモーダルプロバイダー設定"></a>
  <a href="assets/readme/ja/skills.webp"><img src="assets/readme/ja/skills.webp" width="31%" alt="Siri ショートカット・権限レベル・ローカル AI スキル"></a>
</p>

「ローカルモデル」で GGUF のインポートやダウンロードを管理でき、選択前に端末メモリ目安を確認できます。「マルチモーダル」では画像・音楽・動画ごとにサービスを設定可能。「スマホ機能とAIスキル」では Siri ショートカット・システム権限・`SKILL.md` を管理し、ワークスペースを読み取り専用にもできます。

<a id="glass"></a>

## Liquid Glass・プラグイン・共有カード

<p align="center">
  <a href="assets/readme/ja/looks.webp"><img src="assets/readme/ja/looks.webp" width="100%" alt="Liquid Glass 共有カード、テーマとぼかし設定、プラグインハブ"></a>
</p>

「テーマとLiquid Glass」で配色・ぼかし強度・アプリアイコンをカスタマイズでき、[プラグインハブ](https://github.com/mionio233-collab/dsh-go-plugins)からガラス質感・思考アニメーション・デスクトップペットを追加できます。会話を共有したいときはワークベンチの「共有カードを作成」からターン数・質問表示・統計表示を選んで画像を保存・共有できます。

<details>
<summary><b>テーマ・アイコン・プラグイン・共有カードの実機ショットを見る</b></summary>

<p align="center">
  <a href="assets/readme/ja/theme.webp"><img src="assets/readme/ja/theme.webp" width="23%" alt="外観・アクセントカラー・アプリアイコン"></a>
  <a href="assets/readme/ja/appearance.webp"><img src="assets/readme/ja/appearance.webp" width="23%" alt="テーマプラグイン・ぼかし強度・Slim Mode"></a>
  <a href="assets/readme/ja/plugins.webp"><img src="assets/readme/ja/plugins.webp" width="23%" alt="プラグインハブ"></a>
  <a href="assets/readme/ja/share.webp"><img src="assets/readme/ja/share.webp" width="23%" alt="スナップショットカード共有プレビュー"></a>
</p>

</details>

## 最近のアップデート · 12 月 25 日〜30 日

| 分野 | 主な変更点 |
| --- | --- |
| ネイティブ iOS ワークベンチ | SwiftUI と iOS 26 Liquid Glass に対応。4 段階のタスクモードと承認レベル、最大 16 ラウンドのツール呼び出し、サンドボックスターミナル、カレンダー・リマインダー・地図・共有・ショートカット連携を実装。Anthropic のツール結果と推論予算も修正。 |
| 会話とワークスペース | 会話ごとに下書き・添付・数式・タスクモード・ワークスペースを独立保持。バックグラウンド実行中も入力欄を占有せず、セッション単位の差分保存でデータ消失や削除済みスレッドの再出現を防止。 |
| ドキュメントと生成 | Word・PowerPoint・Excel をネイティブ生成・閲覧可能。Office 互換性と写真保存エラーを改善。画像・音楽・動画生成、HTML / SVG / PDF / ZIP / コード / メディアのアプリ内閲覧、会話リプレイ、ガラス共有カードに対応。 |
| 外観とプラグイン | 5 テーマ・3 段階ぼかし・4 アプリアイコン、チャット／タスク切替時のドット波エフェクト、上部グラデーションぼかし、ダークオーロラ背景を採用。120 Hz ディスプレイ向けにプラグインハブのスクロール・画像キャッシュ・ストリーミング描画を最適化。 |
| アカウントと言語 | 7 言語 UI（简体中文・繁體中文・English・日本語・한국어・Español・Français）と位置情報プロンプトを整備。登録前のユーザー名検証、リトライ時の認証再利用、アプリ内アカウント削除、トークン更新・資格情報クリア・デスクトップ証明書検証を強化。 |
| 自動化とファイル | スケジュールタスクに対応。読み取り専用権限の厳格化、同名添付の分離保存、インポートおよびモデル差し替え前の事前検証を追加。 |

App Store 版と TestFlight 版は各チャンネル経由で更新されます。GitHub ビルドではアプリ内更新チェックを維持しています。

## インストールとソースコード

- **そのまま使う**　[App Store](https://apps.apple.com/app/id6852107321)（買い切り）または [TestFlight パブリックベータ](https://testflight.apple.com/join/v1gJrgH4) から入手できます。App Store 版は中国本土以外で提供され、価格は各ストアに準じます。
- **自分でビルドする**　[iOS v1.3.2 ソース](iosApp) と [Xcode ビルドガイド](iosApp/README.md) をご覧ください。[GitHub Releases](https://github.com/mionio233-collab/dsharness-go/releases) の未署名 IPA はご自身での署名が必要です。

<sub>ページ内のスクリーンショットはすべて iPhone 実機の日本語 UI で撮影したものです（一部は関連領域のみ抜粋し、プライベートドメインをマスキング済み）。配布チャンネルにより更新タイミングや機能が異なる場合があります。</sub>

[変更履歴](CHANGELOG.md) · [フィードバック](https://github.com/mionio233-collab/dsharness-go/issues) · [プライバシーポリシー](https://dsharnessgo.top/privacy.html) · [利用規約](https://dsharnessgo.top/terms.html) · [AGPL-3.0](LICENSE) · [サードパーティライセンス](THIRD_PARTY_LICENSES)

DSHarness Go は独立開発のサードパーティクライアントであり、DeepSeek 社との提携・代理・推奨関係はありません。DeepSeek Harness に関する名称・ロゴ・商標・著作権は DeepSeek 社に帰属します。サードパーティコンポーネントおよびコミュニティ素材は各権利者のライセンスに従います。
