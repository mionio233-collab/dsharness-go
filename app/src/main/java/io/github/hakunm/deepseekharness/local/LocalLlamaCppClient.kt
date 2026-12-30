package io.github.hakunm.deepseekharness.local

import kotlinx.coroutines.*

/**
 * 本地 llama.cpp 推理客户端，提供与 [LocalChatClient] 兼容的接口。
 *
 * 所有推理工作通过 [LlamaCppBridge] 的 JNI 层完成，在 [Dispatchers.IO] 上运行，
 * 不阻塞主线程。若原生库未加载，所有调用均返回包含
 * [LlamaCppBridge.LlamaCppUnavailableException] 的 [Result.failure]。
 */
class LocalLlamaCppClient {

    /**
     * 流式推理：每生成一个 token 调用 [onDelta]，最终返回完整文本。
     *
     * @param model    目标本地模型（需包含有效的 [LocalModel.path]）
     * @param messages 对话历史（复用 [LocalMessage] 数据类）
     * @param onDelta  token 回调，在 IO 线程上同步调用
     * @return 成功时包含完整生成文本；失败时包含异常
     */
    suspend fun stream(
        model: LocalModel,
        messages: List<LocalMessage>,
        onDelta: (String) -> Unit,
    ): Result<String> = infer(model, messages, onDelta, onCounts = { _, _, _, _, _, _, _, _ -> }).map { it.text }

    private suspend fun infer(
        model: LocalModel, messages: List<LocalMessage>, onDelta: (String) -> Unit,
        onCounts: (Int, Int, Long, Long, Int, Long, String, Boolean) -> Unit,
        sessionId: String? = null,
        onReasoningDelta: (String) -> Unit = {},
    ): Result<LocalInferenceResult> = withContext(Dispatchers.IO) {
        if (!LlamaCppBridge.available) return@withContext Result.failure(LlamaCppBridge.LlamaCppUnavailableException())
        try {
            val routed = LocalVisionInput.route(messages, LocalVisionCatalog.forModel(model) != null)
            val projector = if (routed.images.isNotEmpty()) LocalVisionCatalog.requirePath(model) else null
            val prompt = buildPrompt(model.template, routed.messages)
            val parser = LocalReasoningParser(model.template, onDelta, onReasoningDelta)
            ResidentInferenceSession.use(model, sessionId ?: Any()) { lease ->
                val ctxPtr = lease.ptr
                val pending = StringBuilder()
                var lastFlush = System.nanoTime()
                fun snapshot() {
                    val counts = LlamaCppBridge.tokenCounts(ctxPtr)
                    val times = LlamaCppBridge.timings(ctxPtr)
                    onCounts(counts[0], counts[1], times[0], times[1], counts[2], lease.loadMs,
                        LlamaCppBridge.backendInfo(ctxPtr), projector != null)
                }
                fun flush() {
                    snapshot()
                    if (pending.isNotEmpty()) { val text = pending.toString(); pending.clear(); parser.accept(text) }
                    lastFlush = System.nanoTime()
                }
                try {
                    if (projector != null) {
                        if (lease.projector != projector) {
                            check(lease.projector == null) { "Projector changed; release the resident model before retrying" }
                            LlamaCppBridge.loadProjector(ctxPtr, projector, model.nThreads)
                            lease.projector = projector
                        }
                        routed.images.forEach { ensureActive(); LocalVisionInput.addImage(ctxPtr, it) }
                    }
                    ensureActive()
                    LlamaCppBridge.doCompletion(ctxPtr, prompt, model.contextSize, 0.7f) { token ->
                        pending.append(token)
                        if (System.nanoTime() - lastFlush >= 75_000_000L) flush()
                        isActive
                    }
                } finally {
                    flush()
                    parser.finish()
                }
            }
            Result.success(LocalInferenceResult(parser.text, reasoningContent = parser.reasoningContent))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            coroutineContext.ensureActive()
            Result.failure(e)
        }
    }

    /**
     * 流式推理（带统计数据）：每生成一个 token 调用 [onDelta]，最终返回完整文本和统计信息。
     *
     * @param model    目标本地模型（需包含有效的 [LocalModel.path]）
     * @param messages 对话历史
     * @param onDelta  token 回调，在 IO 线程上同步调用
     * @return 成功时包含 (文本, 统计数据)；失败时包含异常
     */
    suspend fun streamWithStats(
        model: LocalModel,
        messages: List<LocalMessage>,
        onDelta: (String) -> Unit,
        onStats: (LocalInferenceStats) -> Unit = {},
        sessionId: String? = null,
        onReasoningDelta: (String) -> Unit = {},
    ): Result<LocalInferenceResult> = withContext(Dispatchers.IO) {
        val started = System.nanoTime()
        var stats = LocalInferenceStats()
        infer(model, messages, onDelta, sessionId = sessionId, onReasoningDelta = onReasoningDelta, onCounts = { input, output, promptMs, generationMs, cached, loadMs, backend, visual ->
            stats = LocalInferenceStats(
                inputTokens = input.coerceAtLeast(0), outputTokens = output,
                totalTokens = input.coerceAtLeast(0) + output,
                countsKnown = input >= 0,
                elapsedMs = (System.nanoTime() - started) / 1_000_000,
                promptMs = promptMs, completionMs = generationMs,
                cacheReadTokens = cached, loadMs = loadMs, backend = backend.substringBefore('\n'),
                fallbackReason = backend.substringAfter('\n', ""),
                cacheDisabledReason = if (visual) "Image prompts require full multimodal prefill" else null,
                tokensPerSecond = if (generationMs > 0) output * 1000.0 / generationMs else 0.0,
                modelName = model.name, modelPath = model.path, temperature = 0.7f, contextSize = model.contextSize,
            )
            onStats(stats)
        }).map { result -> result.copy(stats = stats) }
    }

    /**
     * 非流式补全（主要用于工具调用或单次问答场景）。
     * 内部复用 [stream]，忽略逐 token 回调。
     */
    suspend fun complete(
        model: LocalModel,
        messages: List<LocalMessage>,
    ): Result<String> = stream(model, messages, onDelta = {})

    /**
     * 按模型家族的对话模板拼装 prompt，并以开放的 assistant 轮次结尾。
     * 只保留 system/user/assistant；tool 消息（本地模式不支持工具）被忽略。
     */
    internal fun buildPrompt(template: String, messages: List<LocalMessage>): String {
        val turns = messages.filter { it.role in setOf("system", "user", "assistant") && it.content.isNotBlank() }
        val sb = StringBuilder()
        when (template) {
            LocalChatTemplates.GEMMA4 -> {
                // Gemma 4 uses its own turn tokens; mtmd replaces image markers inside turns.
                // enable_thinking=false; system messages are supported.
                sb.append("<bos>")
                turns.forEach {
                    val role = if (it.role == "assistant") "model" else it.role
                    val content = it.content.trim()
                    sb.append("<|turn>").append(role).append('\n').append(content).append("<turn|>\n")
                }
                sb.append("<|turn>model\n")
            }
            LocalChatTemplates.DEEPSEEK_R1 -> {
                sb.append("<｜begin▁of▁sentence｜>")
                sb.append(turns.filter { it.role == "system" }.joinToString("\n") { it.content.trim() })
                turns.filter { it.role != "system" }.forEach {
                    if (it.role == "user") sb.append("<｜User｜>").append(it.content.trim())
                    else sb.append("<｜Assistant｜>").append(it.content.trim())
                        .append("<｜end▁of▁sentence｜>")
                }
                sb.append("<｜Assistant｜><think>\n")
            }
            LocalChatTemplates.MISTRAL -> {
                sb.append("<s>")
                val system = turns.filter { it.role == "system" }.joinToString("\n") { it.content.trim() }
                val dialogue = turns.filter { it.role != "system" }
                dialogue.forEachIndexed { index, turn ->
                    if (turn.role == "user") {
                        sb.append("[INST] ")
                        if (index == dialogue.lastIndex && system.isNotBlank()) sb.append(system).append("\n\n")
                        sb.append(turn.content.trim()).append("[/INST]")
                    } else sb.append(' ').append(turn.content.trim()).append("</s>")
                }
            }
            LocalChatTemplates.PHI4 -> {
                turns.forEach {
                    sb.append("<|").append(it.role).append("|>").append(it.content.trim()).append("<|end|>")
                }
                sb.append("<|assistant|>")
            }
            LocalChatTemplates.QWEN35, LocalChatTemplates.SMOLLM3 -> {
                if (template == LocalChatTemplates.SMOLLM3) {
                    val system = turns.filter { it.role == "system" }.joinToString("\n") { it.content.trim() }
                    sb.append("<|im_start|>system\n## Metadata\n\nKnowledge Cutoff Date: June 2025\n")
                        .append("Today Date: ").append(java.time.LocalDate.now().format(
                            java.time.format.DateTimeFormatter.ofPattern("dd MMMM yyyy", java.util.Locale.ENGLISH)))
                        .append("\nReasoning Mode: /no_think\n\n## Custom Instructions\n\n")
                        .append(system.ifBlank { "You are a helpful AI assistant named SmolLM, trained by Hugging Face." })
                        .append("\n\n<|im_end|>\n")
                }
                turns.filter { template != LocalChatTemplates.SMOLLM3 || it.role != "system" }.forEach {
                    sb.append("<|im_start|>").append(it.role).append('\n')
                    if (template == LocalChatTemplates.SMOLLM3 && it.role == "assistant") sb.append("<think>\n\n</think>\n")
                    sb.append(it.content.trim())
                        .append("<|im_end|>\n")
                }
                sb.append("<|im_start|>assistant\n<think>\n\n</think>\n")
                if (template == LocalChatTemplates.QWEN35) sb.append('\n')
            }
            LocalChatTemplates.LLAMA3 -> {
                sb.append("<|begin_of_text|>")
                turns.forEach {
                    sb.append("<|start_header_id|>").append(it.role).append("<|end_header_id|>\n\n")
                        .append(it.content.trim()).append("<|eot_id|>")
                }
                sb.append("<|start_header_id|>assistant<|end_header_id|>\n\n")
            }
            LocalChatTemplates.GEMMA -> {
                // Gemma 没有 system 角色：并入第一条 user 消息。
                val system = turns.filter { it.role == "system" }.joinToString("\n") { it.content.trim() }
                var systemPending = system.isNotBlank()
                turns.filter { it.role != "system" }.forEach {
                    val role = if (it.role == "assistant") "model" else "user"
                    var content = it.content.trim()
                    if (systemPending && role == "user") { content = "$system\n\n$content"; systemPending = false }
                    sb.append("<start_of_turn>").append(role).append('\n').append(content).append("<end_of_turn>\n")
                }
                sb.append("<start_of_turn>model\n")
            }
            LocalChatTemplates.PHI3 -> {
                turns.forEach {
                    sb.append("<|").append(it.role).append("|>\n").append(it.content.trim()).append("<|end|>\n")
                }
                sb.append("<|assistant|>\n")
            }
            else -> {
                turns.forEach {
                    sb.append("<|im_start|>").append(it.role).append('\n')
                        .append(it.content.trim()).append("<|im_end|>\n")
                }
                sb.append("<|im_start|>assistant\n")
            }
        }
        return sb.toString()
    }

}
