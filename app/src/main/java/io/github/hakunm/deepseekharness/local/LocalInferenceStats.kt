package io.github.hakunm.deepseekharness.local

import kotlinx.serialization.Serializable

/**
 * 本地推理的统计数据。
 *
 * @param inputTokens      输入 token 数（包含 prompt）
 * @param outputTokens     输出 token 数（生成的文本）
 * @param totalTokens      总 token 数
 * @param elapsedMs        总耗时（毫秒）
 * @param promptMs         prompt 处理耗时（毫秒）
 * @param completionMs     生成耗时（毫秒）
 * @param tokensPerSecond  生成速率（tokens/sec）
 * @param modelName        所用模型名
 * @param modelPath        模型文件路径
 * @param temperature      采样温度
 * @param contextSize      上下文窗口大小
 */
@Serializable
data class LocalInferenceStats(
    val inputTokens: Int = 0,
    val outputTokens: Int = 0,
    val totalTokens: Int = 0,
    val elapsedMs: Long = 0L,
    val promptMs: Long = 0L,
    val completionMs: Long = 0L,
    val tokensPerSecond: Double = 0.0,
    val modelName: String = "",
    val modelPath: String = "",
    val temperature: Float = 0.7f,
    val contextSize: Int = 2048,
    val countsKnown: Boolean = false,
    val cacheReadTokens: Int = 0,
    val loadMs: Long = 0,
    val backend: String = "",
    val fallbackReason: String = "",
    val cacheDisabledReason: String? = null,
) {
    /** Missing fields in legacy records retain their original fresh-context interpretation. */
    fun toReplyUsage(incomplete: Boolean = false): ReplyUsage = ReplyUsage(
        total = totalTokens.toLong().takeIf { countsKnown },
        input = inputTokens.toLong().takeIf { countsKnown },
        output = outputTokens.toLong().takeIf { countsKnown },
        cacheRead = cacheReadTokens.coerceIn(0, inputTokens.coerceAtLeast(0)).toLong().takeIf { countsKnown },
        uncachedInput = (inputTokens - cacheReadTokens.coerceIn(0, inputTokens.coerceAtLeast(0))).toLong().takeIf { countsKnown },
        provider = "local", model = modelName, incomplete = incomplete,
        localFreshContext = cacheReadTokens == 0, requestMillis = elapsedMs,
        promptMillis = promptMs.takeIf { countsKnown },
        generationMillis = completionMs.takeIf { countsKnown },
        loadMillis = loadMs.takeIf { backend.isNotBlank() }, localBackend = backend.takeIf { it.isNotBlank() },
        localFallbackReason = fallbackReason.takeIf { it.isNotBlank() }, localCacheDisabledReason = cacheDisabledReason,
    )
    /**
     * 格式化输出统计信息，用于日志或 UI 显示。
     * 例如："3 input + 42 output = 45 tokens in 3.5s (12.0 tok/s)"
     */
    fun format(): String = buildString {
        append("$inputTokens input + $outputTokens output = $totalTokens tokens")
        append(" in ${elapsedMs / 1000.0}s")
        append(" (${String.format("%.1f", tokensPerSecond)} tok/s)")
    }

    /** 是否有有效的统计数据 */
    fun isValid(): Boolean = totalTokens > 0 && elapsedMs > 0
}

/** 扩展推理结果，包含统计数据 */
@Serializable
data class LocalInferenceResult(
    val text: String,
    val stats: LocalInferenceStats = LocalInferenceStats(),
    val reasoningContent: String? = null,
)
