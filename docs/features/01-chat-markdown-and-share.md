# 01 对话流、Markdown/LaTeX、交付查看器与分享回放

> 所属体系：[功能总索引](README.md) · [系统架构](../ARCHITECTURE.md)

## 1. 功能范围

- **多轮流式对话**：OpenAI / Anthropic / DeepSeek 兼容流式聊天、5 档星光推理等级条（含闪电加速）、消息队列与插话、后台流式保活与断线续写、多会话草稿/附件隔离。
- **Markdown 与原生 LaTeX 排版**：增量流式块解析、原生 CoreText/Canvas 数学公式引擎、输入框实时公式预览与照片式「确认公式」卡片、编辑级二维滚动 Markdown 表格。
- **交付查看器、分享卡与回放**：内置查看 HTML/SVG/PDF/Office/ZIP/代码/Markdown/音视频；3x 静态导出分享长图（`staticExport`）；思考与正文时间轴回放。
- **会话持久化**：按会话增量原子落盘、`ConversationDiskStore` v3 删除墓碑与 DeepSeek 聊天记录导入。

## 2. 核心业务规则

### 流式传输、保活与 120Hz 节流

- **统一传输与合流**：Android 通过 `ProviderStreamTransport` 与 `StreamFlushCoalescer`、iOS 通过 [OpenAIChatClient.swift](../../iosApp/Sources/DSHarnessCore/Network/OpenAIChatClient.swift) 与 [StreamingDeltaCoalescer.swift](../../iosApp/Sources/DSHarnessCore/Models/StreamingDeltaCoalescer.swift) 统一消费 OpenAI/Anthropic SSE，首包 0ms 输出、突发合流并隔离输入框草稿状态。
- iOS 对 OpenAI、Anthropic 的长度截断、内容过滤与服务端错误保留已接收的正文和末帧，显示中断原因，未完整的工具调用不执行。实时语音要求收到结束信号，兼容只有有效结束原因、没有 `[DONE]` 的回复。
- **后台保活与断线恢复**：iOS [BackgroundStreamKeepAlive.swift](../../iosApp/App/State/BackgroundStreamKeepAlive.swift) 在存在活跃流且离前台时以 `.playback + .mixWithOthers` 零电平保活（15 分钟安全上限，回前台或结束立即释放，与实时语音互斥）；普通聊天网络瞬断（`-1005`/超时）自动重连最多 2 次并支持正文续写 1 次。实时语音在尚无正文时最多重连 1 次，收到部分正文后不自动续写。

### Markdown、LaTeX 与表格边界

- **增量游标与完整 GFM/HTML 块**：双端 `MarkdownBlockParser` / `StreamingCursor` 保持流式与一次性解析 100% 等价，统一支持 H1–H6、多围栏（```` ``` ```` / `~~~` / 4+ 反引号）、无空格/嵌套引用、引用内块级元素与 GitHub Alerts（`[!NOTE]`/`[!TIP]`/`[!IMPORTANT]`/`[!WARNING]`/`[!CAUTION]`）、`<details>/<summary>` 折叠块、行内 HTML（`<br>`/`<sup>`/`<sub>`/`<u>`/`<kbd>`/`<mark>`）、4 级无序/任务/有序（`1.`/`1)`）列表嵌套与续行、列表内图片与工作区相对路径图片。
- **全场景统一入口**：主聊正文、深度思考展开区、工作区 `.md` 预览、交付查看器、版本更新弹窗、分享快照卡与对话回放全部统一走 `RichMarkdownView`。
- **公式保护**：支持 `$...$`、`\(...\)`、`$$...$$`、`\[...\]`、```` ```math ```` 与常见环境（`pmatrix`/`cases`/`aligned`）；货币金额（如 `$100`）与 Windows 路径不误判为公式；栅格化离主线程执行并缓存流式草稿。
- **表格与静态导出**：支持对齐、单元格公式/`\|`/`<br>`、吸顶表头、4 列及以上冻结首列、复制 Markdown/CSV/单元格与全屏查看；分享卡采用 `staticExport` 同步排版（禁用懒加载、滚动裁剪与异步竞态），确保表格与公式完整落图。

### 会话落盘一致性

- `ConversationDiskStore` 先原子写入单会话正文再更新索引；未水合会话置顶/重命名/归档仅改元数据，绝不覆盖正文；已删除会话写入 v3 墓碑阻止孤儿扫描复活。

## 3. 模块与契约映射

| 层 | 入口文件 | 职责 |
|---|---|---|
| Android 状态与传输 | [HarnessViewModel.kt](../../app/src/main/java/io/github/hakunm/deepseekharness/HarnessViewModel.kt) · [LocalChatClient.kt](../../app/src/main/java/io/github/hakunm/deepseekharness/local/LocalChatClient.kt) · [AnthropicStreaming.kt](../../app/src/main/java/io/github/hakunm/deepseekharness/local/AnthropicStreaming.kt) · [ConversationDiskStore.kt](../../app/src/main/java/io/github/hakunm/deepseekharness/local/ConversationDiskStore.kt) | 会话调度、SSE 传输、增量落盘与墓碑 |
| Android 排版与导出 | [LaTeXMathEngine.kt](../../app/src/main/java/io/github/hakunm/deepseekharness/markdown/LaTeXMathEngine.kt) · [MarkdownTableLayout.kt](../../app/src/main/java/io/github/hakunm/deepseekharness/markdown/MarkdownTableLayout.kt) · [RichMarkdownView.kt](../../app/src/main/java/io/github/hakunm/deepseekharness/ui/markdown/RichMarkdownView.kt) · [MathFormulaViews.kt](../../app/src/main/java/io/github/hakunm/deepseekharness/ui/markdown/MathFormulaViews.kt) · [ShareCardAndReplay.kt](../../app/src/main/java/io/github/hakunm/deepseekharness/ui/share/ShareCardAndReplay.kt) · [InAppMediaAndDocViewers.kt](../../app/src/main/java/io/github/hakunm/deepseekharness/ui/viewer/InAppMediaAndDocViewers.kt) | Markdown/LaTeX/表格渲染、分享图、回放与内置查看器 |
| iOS 状态与核心 | [AppStore+Chat.swift](../../iosApp/App/State/AppStore+Chat.swift) · [BackgroundStreamKeepAlive.swift](../../iosApp/App/State/BackgroundStreamKeepAlive.swift) · [LaTeXMathEngine.swift](../../iosApp/Sources/DSHarnessCore/Markdown/LaTeXMathEngine.swift) · [MarkdownTableLayout.swift](../../iosApp/Sources/DSHarnessCore/Markdown/MarkdownTableLayout.swift) · [ConversationDiskStore.swift](../../iosApp/Sources/DSHarnessCore/Persistence/ConversationDiskStore.swift) | 流式聊天、后台保活、增量块解析、表格布局与磁盘存储 |
| iOS 视图与导出 | [ChatMessageRow.swift](../../iosApp/App/Views/Chat/ChatMessageRow.swift) · [RichMarkdownView.swift](../../iosApp/App/Views/Chat/RichMarkdownView.swift) · [MathFormulaView.swift](../../iosApp/App/Views/MathFormulaView.swift) · [ShareCardSheet.swift](../../iosApp/App/Views/ShareCardSheet.swift) · [ConversationReplaySheet.swift](../../iosApp/App/Views/ConversationReplaySheet.swift) · [DeliveredFileViewer.swift](../../iosApp/App/Views/DeliveredFileViewer.swift) | 消息渲染、公式卡片、分享快照、回放与交付查看 |
| 契约测试 | [LaTeXMathEngineTest.kt](../../app/src/test/java/io/github/hakunm/deepseekharness/markdown/LaTeXMathEngineTest.kt) · [MarkdownTableLayoutTest.kt](../../app/src/test/java/io/github/hakunm/deepseekharness/markdown/MarkdownTableLayoutTest.kt) · [ProviderStreamTransportTest.kt](../../app/src/test/java/io/github/hakunm/deepseekharness/local/ProviderStreamTransportTest.kt) · [DSHarnessCoreTests.swift](../../iosApp/Tests/DSHarnessCoreTests/DSHarnessCoreTests.swift) | 流式游标等价性、公式/表格解析、SSE 与落盘回归 |
