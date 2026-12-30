package io.github.hakunm.deepseekharness.ui

import io.github.hakunm.deepseekharness.HarnessState

/** HTTP activity is independent of generation, including runs started on the computer. */
internal fun HarnessState.remoteGenerating(): Boolean {
    val id = selectedSessionId ?: return false
    return sessions.any { it.id == id && it.running } ||
        liveChat?.sessionId == id ||
        history?.events?.lastOrNull {
            it.event.type == "turn/start" || it.event.type == "turn/end"
        }?.event?.type == "turn/start"
}
