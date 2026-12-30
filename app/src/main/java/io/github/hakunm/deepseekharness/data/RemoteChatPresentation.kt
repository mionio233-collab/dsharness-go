package io.github.hakunm.deepseekharness.data

/** One collapsed process per user turn, with the actual answer kept readable. */
fun remoteConversationItems(items: List<ChatDisplayItem>): List<ChatDisplayItem> {
    val result = mutableListOf<ChatDisplayItem>()
    val turn = mutableListOf<ChatDisplayItem>()
    fun flush() {
        if (turn.isEmpty()) return
        val assistants = turn.filter { it.kind == ChatItemKind.ASSISTANT }
        val process = turn.mapNotNull {
            when (it.kind) {
                ChatItemKind.ASSISTANT -> it.reasoningBody
                ChatItemKind.TOOL -> listOfNotNull(it.title, it.body.takeIf(String::isNotBlank)).joinToString(" · ")
                ChatItemKind.REASONING, ChatItemKind.CONTEXT -> it.body.takeIf(String::isNotBlank)
                else -> null
            }
        }.filter(String::isNotBlank).joinToString("\n\n")
        val processEntries = turn.flatMap { item ->
            when (item.kind) {
                ChatItemKind.ASSISTANT -> item.processEntries.ifEmpty {
                    reasoningProcessEntries(item.reasoningBody)
                }
                ChatItemKind.REASONING, ChatItemKind.CONTEXT ->
                    reasoningProcessEntries(item.body)
                ChatItemKind.TOOL -> item.processEntries.ifEmpty {
                    listOf(toolProcessEntry(item.title.orEmpty(), item.body))
                }
                else -> emptyList()
            }
        }.distinct().takeLast(80)
        val answer = assistants.lastOrNull()
        if (process.isNotBlank()) result += (answer ?: turn.first()).copy(
            id = "process-${turn.first().id}", kind = ChatItemKind.REASONING,
            body = process,
            // Keep the current model's reasoning separate from the combined tool/process log.
            // Once answer text is visible (or the stream ends), no collapsed preview is needed.
            reasoningBody = answer?.takeIf { it.streaming && it.body.isBlank() }?.reasoningBody,
            streaming = assistants.any { it.streaming } || turn.any { !it.actionsVisible },
            actionsVisible = false, usageTokens = null, processEntries = processEntries,
        )
        val nonBlankAssistants = assistants.filter { it.body.isNotBlank() }
        // Multi-step turn action bar policy (mirrors iOS ChatMessageActionBarPolicy):
        // hide action bar on intermediate assistant items; only final assistant item may display actions.
        result += nonBlankAssistants.mapIndexed { idx, item ->
            val isLast = idx == nonBlankAssistants.lastIndex
            item.copy(
                reasoningBody = null,
                actionsVisible = item.actionsVisible && isLast,
            )
        }
        turn.clear()
    }
    items.forEach { item ->
        if (item.kind == ChatItemKind.USER) { flush(); result += item }
        else turn += item
    }
    flush()
    return result
}

fun AgentPreset.localized(language: String): AgentPreset {
    if (!language.startsWith("zh", true)) return this
    fun builtInLabel(value: String): String? = when (value) {
        "default", "standard", "standard agent", "agent", "general", "general purpose", "general-purpose", "assistant" -> "通用助手"
        "minimal", "minimal agent" -> "轻量助手"
        "plan", "planner", "planning" -> "规划模式"
        "build", "code", "coding", "coder" -> "编程模式"
        "explore", "explorer" -> "探索模式"
        "review", "reviewer" -> "审查模式"
        else -> null
    }
    val label = builtInLabel(name.trim().lowercase()) ?: builtInLabel(id.substringAfterLast('/').lowercase()) ?: return this
    val detail = when (label) {
        "规划模式" -> "分析需求并制定实施计划"
        "编程模式" -> "编写、修改和验证代码"
        "探索模式" -> "查找文件并分析项目结构"
        "审查模式" -> "检查代码并发现问题"
        "轻量助手" -> "使用精简工具处理对话与任务"
        else -> "处理对话、任务与工具调用"
    }
    return copy(name = label, description = detail)
}
