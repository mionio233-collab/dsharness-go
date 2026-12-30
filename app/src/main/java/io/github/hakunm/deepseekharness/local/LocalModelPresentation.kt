package io.github.hakunm.deepseekharness.local

import io.github.hakunm.deepseekharness.data.ModelLabel
import java.net.URI
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Only the official endpoint receives official labels/protocol policy. */
fun LocalProvider.isOfficialDeepSeek(model: String?): Boolean =
    protocol == LocalProtocol.OpenAI && model in setOf("deepseek-flash", "deepseek-v4-pro") &&
        runCatching {
            val uri = URI(baseUrl)
            uri.scheme.equals("https", true) && uri.host.equals("api.deepseek.com", true) &&
                uri.port in setOf(-1, 443) && uri.rawUserInfo == null &&
                uri.path.trimEnd('/') in setOf("", "/v1")
        }.getOrDefault(false)

fun LocalProvider.modelLabel(model: String): ModelLabel = when {
    isOfficialDeepSeek(model) && model == "deepseek-flash" -> ModelLabel("DeepSeek-V4.1-Flash", "1017")
    !modelDisplayNames[model].isNullOrBlank() -> ModelLabel(modelDisplayNames[model]!!)
    else -> ModelLabel(model)
}

private fun formatEffortLabel(raw: String): String = when (raw.trim().lowercase()) {
    "off", "none", "disabled" -> "Off"
    "minimal" -> "Minimal"
    "low" -> "Low"
    "medium", "med" -> "Medium"
    "high" -> "High"
    "xhigh" -> "XHigh"
    "max" -> "Max"
    else -> raw.trim().replaceFirstChar { it.uppercaseChar() }
}

fun LocalProvider.reasoningEfforts(model: String?): List<String> {
    if (isOfficialDeepSeek(model)) return listOf("Off", "Low", "High", "Max")
    if (!model.isNullOrBlank()) {
        val discovered = modelReasoningEfforts[model]
        if (!discovered.isNullOrEmpty()) {
            return discovered.map(::formatEffortLabel).distinct()
        }
        val lower = model.lowercase()
        val supportsFiveTier = lower.contains("v4") || lower.contains("glm-5") ||
            lower.contains("gpt-5") || lower.contains("gpt-6") ||
            lower.contains("claude-") || lower.contains("gemini-3") || lower.contains("gemini-4") ||
            lower.contains("kimi-k3") || lower.contains("minimax-m") || lower.contains("qwen4") ||
            lower.contains("qwen3") || lower.contains("mimo")
        if (supportsFiveTier) return listOf("Off", "Low", "Medium", "High", "Max")
    }
    return listOf("Low", "Medium", "High")
}

/** A display label never changes the outgoing model ID. Mirrors iOS OpenAIChatClient thinking toggles. */
internal fun LocalProvider.reasoningRequestFields(model: String, effort: String?): Map<String, JsonElement> {
    if (effort.isNullOrBlank()) return emptyMap()
    val level = effort.lowercase()
    if (isOfficialDeepSeek(model)) {
        require(level in setOf("off", "low", "high", "max")) { "Unsupported DeepSeek reasoning effort" }
        val thinking = "thinking" to JsonObject(mapOf("type" to JsonPrimitive(if (level == "off") "disabled" else "enabled")))
        return if (level == "off") mapOf(thinking) else mapOf(thinking, "reasoning_effort" to JsonPrimitive(level))
    }
    val discovered = modelReasoningEfforts[model].orEmpty().map { it.lowercase() }
    if (level == "off") {
        // When the provider explicitly advertises "off" in /v1/models, honor its exact token.
        if ("off" in discovered) {
            return mapOf("reasoning_effort" to JsonPrimitive("off"))
        }
        val lower = model.lowercase()
        val out = linkedMapOf<String, JsonElement>()
        if (lower.contains("deepseek") || lower.contains("v4") || lower.contains("glm-4.5") ||
            lower.contains("glm-5") || lower.contains("doubao") || lower.contains("seed")
        ) {
            out["thinking"] = JsonObject(mapOf("type" to JsonPrimitive("disabled")))
        }
        if (lower.contains("qwen")) {
            out["enable_thinking"] = JsonPrimitive(false)
        }
        if (lower.contains("gemini-2.5") || lower.contains("gemini-3") || lower.contains("gemini-4") ||
            lower.contains("v4.1") || lower.contains("glm-5") || lower.contains("gpt-5") || lower.contains("gpt-6")
        ) {
            out["reasoning_effort"] = JsonPrimitive("none")
        }
        return if (out.isEmpty()) mapOf("reasoning_effort" to JsonPrimitive("none")) else out
    }
    return mapOf("reasoning_effort" to JsonPrimitive(level))
}
