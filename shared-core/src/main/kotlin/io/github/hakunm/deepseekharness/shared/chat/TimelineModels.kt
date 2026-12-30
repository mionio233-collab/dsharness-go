package io.github.hakunm.deepseekharness.shared.chat

import kotlinx.serialization.Serializable

/**
 * Live execution timeline & subagent lineage state inspired by ccch1mneyyy/dsh-Go.
 */
@Serializable
enum class TimelinePhase {
    IDLE,
    THINKING,
    TOOL_RUNNING,
    WAITING_APPROVAL,
    WAITING_QUESTION,
    COMPLETED,
    PAUSED,
}

@Serializable
enum class TimelineEntryKind {
    REASONING,
    TOOL_CALL,
    SUBAGENT,
    APPROVAL,
    NOTE,
    SYSTEM,
}

@Serializable
data class TimelineEntry(
    val id: String,
    val kind: TimelineEntryKind,
    val title: String,
    val detail: String = "",
    val active: Boolean = false,
    val timestampMillis: Long = 0L,
)

@Serializable
data class SubagentNode(
    val sessionId: String,
    val title: String,
    val parentSessionId: String?,
    val running: Boolean,
    val updatedAtMillis: Long,
)

@Serializable
data class ExecutionTimelineSnapshot(
    val phase: TimelinePhase = TimelinePhase.IDLE,
    val headline: String = "",
    val elapsedMillis: Long = 0L,
    val entries: List<TimelineEntry> = emptyList(),
    val subagents: List<SubagentNode> = emptyList(),
    val queuedCount: Int = 0,
    val pendingApprovals: Int = 0,
    val pendingQuestions: Int = 0,
) {
    val visible: Boolean
        get() = phase != TimelinePhase.IDLE ||
            entries.isNotEmpty() ||
            subagents.isNotEmpty() ||
            queuedCount > 0 ||
            pendingApprovals > 0 ||
            pendingQuestions > 0
}
