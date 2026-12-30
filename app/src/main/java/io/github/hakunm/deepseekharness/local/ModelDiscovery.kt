package io.github.hakunm.deepseekharness.local

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull

/** The catalog contains every returned ID, including IDs without context metadata. */
data class DiscoveredModel(
    val id: String,
    val contextLimit: Long? = null,
    val reasoningEfforts: List<String>? = null,
    val displayName: String? = null,
)
data class ModelDiscovery(val models: List<DiscoveredModel>) {
    val ids: List<String> get() = models.map { it.id }
    val contextLimits: Map<String, Long> get() = models.mapNotNull { model ->
        model.contextLimit?.let { model.id to it }
    }.toMap()
    val reasoningEfforts: Map<String, List<String>> get() = models.mapNotNull { model ->
        model.reasoningEfforts?.takeIf { it.isNotEmpty() }?.let { model.id to it }
    }.toMap()
    val displayNames: Map<String, String> get() = models.mapNotNull { model ->
        model.displayName?.takeIf { it.isNotBlank() }?.let { model.id to it }
    }.toMap()
}

enum class ContextLimitSource { Manual, ModelsEndpoint }
data class ResolvedContextLimit(val tokens: Long, val source: ContextLimitSource)

fun LocalProvider.resolveContextLimit(model: String?): ResolvedContextLimit? {
    contextLimits[model]?.takeIf { it > 0 }?.let {
        return ResolvedContextLimit(it, ContextLimitSource.Manual)
    }
    return modelContextLimits[model]?.takeIf { it > 0 }?.let {
        ResolvedContextLimit(it, ContextLimitSource.ModelsEndpoint)
    }
}

/** Refresh metadata for all returned IDs, clearing stale limits when metadata is omitted. */
fun LocalProvider.withDiscovery(discovery: ModelDiscovery): LocalProvider {
    val refreshedIds = discovery.ids.toSet()
    return copy(
        modelContextLimits = (modelContextLimits - refreshedIds) + discovery.contextLimits,
        modelReasoningEfforts = (modelReasoningEfforts - refreshedIds) + discovery.reasoningEfforts,
        modelDisplayNames = (modelDisplayNames - refreshedIds) + discovery.displayNames,
    )
}

/** Editing a manual override never removes the discovered fallback. */
fun LocalProvider.withManualContextLimit(model: String, text: String): LocalProvider {
    val id = model.trim()
    if (id.isEmpty()) return this
    val value = text.toLongOrNull()?.takeIf { it > 0 }
    return copy(contextLimits = (contextLimits - id) + if (value == null) emptyMap() else mapOf(id to value))
}

fun parseModelDiscovery(body: String): ModelDiscovery {
    val root = Json.parseToJsonElement(body) as? JsonObject ?: error("Invalid models response")
    val data = root["data"] as? JsonArray ?: error("Missing models data array")
    val fields = listOf("context_length", "context_window", "contextWindow", "max_context_length")
    fun limit(obj: JsonObject): Long? = fields.firstNotNullOfOrNull { field ->
        (obj[field] as? JsonPrimitive)?.longOrNull?.takeIf { it > 0 }
    }
    fun parseEfforts(obj: JsonObject): List<String>? {
        val raw = (obj["reasoning_efforts"] as? JsonArray)
            ?: ((obj["reasoning"] as? JsonObject)?.get("efforts") as? JsonArray)
            ?: return null
        val list = raw.mapNotNull { el ->
            (el as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()?.takeIf { it.isNotEmpty() }
        }.distinct()
        return list.takeIf { it.isNotEmpty() }
    }
    fun parseDisplayName(obj: JsonObject): String? =
        listOf("display_name", "displayName", "name").firstNotNullOfOrNull { key ->
            (obj[key] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()?.takeIf { it.isNotEmpty() }
        }
    val models = linkedMapOf<String, DiscoveredModel>()
    data.forEach { element ->
        val obj = element as? JsonObject ?: return@forEach
        val id = (obj["id"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            ?.takeIf { it.isNotBlank() } ?: return@forEach
        val context = limit(obj) ?: listOf("architecture", "top_provider").firstNotNullOfOrNull { key ->
            (obj[key] as? JsonObject)?.let(::limit)
        }
        val efforts = parseEfforts(obj)
        val displayName = parseDisplayName(obj)
        val prev = models[id]
        // Duplicate IDs cannot hide previously validated metadata in the same response.
        models[id] = DiscoveredModel(
            id = id,
            contextLimit = context ?: prev?.contextLimit,
            reasoningEfforts = efforts ?: prev?.reasoningEfforts,
            displayName = displayName ?: prev?.displayName,
        )
    }
    return ModelDiscovery(models.values.toList())
}
