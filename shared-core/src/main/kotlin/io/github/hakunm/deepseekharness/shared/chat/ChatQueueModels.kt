package io.github.hakunm.deepseekharness.shared.chat

import kotlinx.serialization.Serializable

/**
 * Message queue & chime-in state model inspired by ccch1mneyyy/dsh-Go.
 * Allows queuing follow-up prompts while an agent turn is actively running,
 * reordering or removing queued messages, and auto-dispatching on turn completion.
 */
@Serializable
enum class QueueDispatchMode {
    /** Wait for current agent run to finish, then dispatch FIFO. */
    QUEUE,
    /** Send immediately as a steer / chime-in note to the running agent. */
    CHIME_IN,
}

@Serializable
data class QueuedPrompt(
    val id: String,
    val sessionKey: String,
    val text: String,
    val createdAtMillis: Long,
    val attachmentCount: Int = 0,
    val mode: QueueDispatchMode = QueueDispatchMode.QUEUE,
)

@Serializable
data class ChatQueueState(
    val itemsBySession: Map<String, List<QueuedPrompt>> = emptyMap(),
) {
    fun forSession(sessionKey: String): List<QueuedPrompt> = itemsBySession[sessionKey].orEmpty()

    fun enqueue(prompt: QueuedPrompt, maxPerSession: Int = 12): ChatQueueState {
        val trimmed = prompt.text.trim()
        if (trimmed.isEmpty() && prompt.attachmentCount == 0) return this
        val existing = itemsBySession[prompt.sessionKey].orEmpty()
        if (existing.size >= maxPerSession) return this
        return copy(itemsBySession = itemsBySession + (prompt.sessionKey to (existing + prompt.copy(text = trimmed))))
    }

    fun remove(sessionKey: String, promptId: String): ChatQueueState {
        val updated = itemsBySession[sessionKey].orEmpty().filterNot { it.id == promptId }
        return if (updated.isEmpty()) copy(itemsBySession = itemsBySession - sessionKey)
        else copy(itemsBySession = itemsBySession + (sessionKey to updated))
    }

    fun moveUp(sessionKey: String, promptId: String): ChatQueueState {
        val list = itemsBySession[sessionKey].orEmpty().toMutableList()
        val index = list.indexOfFirst { it.id == promptId }
        if (index <= 0) return this
        val item = list.removeAt(index)
        list.add(index - 1, item)
        return copy(itemsBySession = itemsBySession + (sessionKey to list))
    }

    fun popNext(sessionKey: String): Pair<QueuedPrompt?, ChatQueueState> {
        val list = itemsBySession[sessionKey].orEmpty()
        val first = list.firstOrNull() ?: return null to this
        val rest = list.drop(1)
        val next = if (rest.isEmpty()) copy(itemsBySession = itemsBySession - sessionKey)
        else copy(itemsBySession = itemsBySession + (sessionKey to rest))
        return first to next
    }

    fun clearSession(sessionKey: String): ChatQueueState = copy(itemsBySession = itemsBySession - sessionKey)
}
