package io.github.hakunm.deepseekharness.shared.workspace

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Cross-platform workspace pinning, grouping, and DeepSeek official chat export importer.
 */
@Serializable
data class WorkspaceMeta(
    val pinned: Boolean = false,
    val group: String = "",
)

@Serializable
data class WorkspaceOrganizationState(
    val metaByWorkspace: Map<String, WorkspaceMeta> = emptyMap(),
) {
    fun isPinned(name: String): Boolean = metaByWorkspace[name]?.pinned == true
    fun groupOf(name: String): String = metaByWorkspace[name]?.group.orEmpty()

    fun togglePin(name: String): WorkspaceOrganizationState {
        val current = metaByWorkspace[name] ?: WorkspaceMeta()
        return copy(metaByWorkspace = metaByWorkspace + (name to current.copy(pinned = !current.pinned)))
    }

    fun setGroup(name: String, group: String): WorkspaceOrganizationState {
        val cleaned = group.trim().take(24)
        val current = metaByWorkspace[name] ?: WorkspaceMeta()
        return copy(metaByWorkspace = metaByWorkspace + (name to current.copy(group = cleaned)))
    }

    fun ordered(names: List<String>): List<String> = names.distinct().sortedWith(
        compareByDescending<String> { isPinned(it) }
            .thenBy { groupOf(it).ifBlank { "\uFFFF" } }
            .thenBy { it.lowercase() }
    )
}

data class ImportedChatMessage(
    val role: String,
    val content: String,
    val reasoning: String = "",
)

data class ImportedConversation(
    val title: String,
    val messages: List<ImportedChatMessage>,
)

/**
 * Parses official DeepSeek export JSON (both mapping-tree format and flat messages array format)
 * so users can import historical chats into DSHarness Go workspaces.
 */
object DeepSeekChatImporter {
    private val json = Json { ignoreUnknownKeys = true }

    fun parseJson(raw: String): List<ImportedConversation> {
        val root = json.parseToJsonElement(raw)
        val items: List<JsonObject> = when (root) {
            is JsonArray -> root.mapNotNull { it as? JsonObject }
            is JsonObject -> {
                val convs = root["conversations"] as? JsonArray
                if (convs != null) convs.mapNotNull { it as? JsonObject } else listOf(root)
            }
            else -> emptyList()
        }
        return items.mapNotNull(::parseConversation).filter { it.messages.isNotEmpty() }
    }

    private fun parseConversation(obj: JsonObject): ImportedConversation? {
        val title = obj["title"]?.jsonPrimitive?.contentOrNull?.trim()?.take(80).orEmpty()
        val messages = mutableListOf<ImportedChatMessage>()

        // Format A: flat "messages" array
        (obj["messages"] as? JsonArray)?.forEach { elem ->
            val msgObj = elem as? JsonObject ?: return@forEach
            val role = normalizeRole(msgObj["role"]?.jsonPrimitive?.contentOrNull) ?: return@forEach
            val content = extractText(msgObj["content"])
            val reasoning = extractText(msgObj["reasoning_content"] ?: msgObj["thinking"])
            if (content.isNotBlank() || reasoning.isNotBlank()) {
                messages += ImportedChatMessage(role, content, reasoning)
            }
        }

        // Format B: DeepSeek official export "mapping" node tree
        if (messages.isEmpty()) {
            val mapping = obj["mapping"] as? JsonObject
            if (mapping != null) {
                val nodes = mapping.values.mapNotNull { it as? JsonObject }
                val rootNode = nodes.firstOrNull { it["parent"] == null || it["parent"]?.jsonPrimitive?.contentOrNull == null }
                    ?: mapping["root"] as? JsonObject
                val visited = mutableSetOf<String>()
                var current: JsonObject? = rootNode
                while (current != null) {
                    val id = current["id"]?.jsonPrimitive?.contentOrNull
                    if (id != null && !visited.add(id)) break
                    val message = current["message"] as? JsonObject
                    if (message != null) {
                        val fragments = message["fragments"] as? JsonArray
                        if (fragments != null) {
                            var text = StringBuilder()
                            var thinking = StringBuilder()
                            var inferredRole: String? = null
                            fragments.forEach { fragEl ->
                                val frag = fragEl as? JsonObject ?: return@forEach
                                val type = frag["type"]?.jsonPrimitive?.contentOrNull?.uppercase().orEmpty()
                                val fragContent = frag["content"]?.jsonPrimitive?.contentOrNull.orEmpty()
                                when (type) {
                                    "REQUEST" -> { inferredRole = "user"; text.append(fragContent) }
                                    "THINK" -> { inferredRole = inferredRole ?: "assistant"; thinking.append(fragContent) }
                                    "RESPONSE" -> { inferredRole = "assistant"; text.append(fragContent) }
                                    else -> if (fragContent.isNotBlank()) text.append(fragContent)
                                }
                            }
                            val role = inferredRole ?: normalizeRole(message["role"]?.jsonPrimitive?.contentOrNull)
                            if (role != null && (text.isNotBlank() || thinking.isNotBlank())) {
                                messages += ImportedChatMessage(role, text.toString().trim(), thinking.toString().trim())
                            }
                        } else {
                            val role = normalizeRole(message["role"]?.jsonPrimitive?.contentOrNull)
                            val content = extractText(message["content"])
                            val reasoning = extractText(message["reasoning_content"])
                            if (role != null && (content.isNotBlank() || reasoning.isNotBlank())) {
                                messages += ImportedChatMessage(role, content, reasoning)
                            }
                        }
                    }
                    val children = current["children"] as? JsonArray
                    val nextId = children?.lastOrNull()?.jsonPrimitive?.contentOrNull
                    current = nextId?.let { mapping[it] as? JsonObject }
                }
            }
        }

        if (messages.isEmpty()) return null
        val fallbackTitle = title.ifBlank {
            messages.firstOrNull { it.role == "user" }?.content?.lineSequence()?.firstOrNull()?.trim()?.take(40)
                ?: "导入对话"
        }
        return ImportedConversation(fallbackTitle, messages)
    }

    private fun normalizeRole(raw: String?): String? = when (raw?.trim()?.lowercase()) {
        "user", "human", "request" -> "user"
        "assistant", "model", "response" -> "assistant"
        else -> null
    }

    private fun extractText(element: JsonElement?): String = when (element) {
        null -> ""
        is JsonArray -> element.mapNotNull { (it as? JsonObject)?.get("text")?.jsonPrimitive?.contentOrNull ?: it.jsonPrimitive.contentOrNull }
            .joinToString("\n").trim()
        else -> runCatching { element.jsonPrimitive.contentOrNull.orEmpty() }.getOrDefault("").trim()
    }
}
