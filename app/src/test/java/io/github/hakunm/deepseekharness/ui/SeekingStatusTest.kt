package io.github.hakunm.deepseekharness.ui

import io.github.hakunm.deepseekharness.data.*
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.*
import org.junit.Test

class SeekingStatusTest {
    private fun history(vararg events: Pair<String, Long>) = ChatHistory(
        events.mapIndexed { index, (type, time) ->
            HistoryEntry(SessionEvent(type, index, time, JsonObject(emptyMap())))
        }, false)

    @Test fun toolAndOutputEventsDoNotRestartTheClock() {
        assertEquals(1000L, history("turn/start" to 1000L, "tool/result" to 3000L,
            "assistant/message" to 5000L).activeTurnStartMillis())
    }

    @Test fun completedTurnCannotSupplyANewRequestsStartTime() {
        assertNull(history("turn/start" to 1000L, "turn/end" to 5000L,
            "user/message" to 9000L).activeTurnStartMillis())
        assertEquals(10000L, history("turn/start" to 1000L, "turn/end" to 5000L,
            "turn/start" to 10000L).activeTurnStartMillis())
    }

    @Test fun MissingOrInvalidStartUsesTheUiFallback() {
        assertNull(history().activeTurnStartMillis())
        assertNull(history("turn/start" to 0L).activeTurnStartMillis())
    }
}
