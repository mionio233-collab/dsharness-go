package io.github.hakunm.deepseekharness.ui

import io.github.hakunm.deepseekharness.HarnessState
import io.github.hakunm.deepseekharness.data.*
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.*
import org.junit.Test
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer

class RemoteRunStateTest {
    private val idle = HarnessState(selectedSessionId = "s", sessions = listOf(
        ChatSession("s", "root", "/", 1, false, false)))
    private fun history(vararg types: String) = ChatHistory(types.mapIndexed { i, type ->
        HistoryEntry(SessionEvent(type, i, i.toLong(), JsonObject(emptyMap())))
    }, false)

    @Test fun httpBusyDoesNotMeanGenerating() {
        assertFalse(idle.copy(busy = true).remoteGenerating())
    }

    @Test fun desktopRunOrStreamOrOpenTurnActivatesBothControls() {
        assertTrue(idle.copy(sessions = idle.sessions.map { it.copy(running = true) }).remoteGenerating())
        assertTrue(idle.copy(liveChat = LiveChatState("s", 1, 1)).remoteGenerating())
        assertTrue(idle.copy(history = history("turn/start", "tool/result")).remoteGenerating())
    }

    @Test fun completedTurnAndOtherSessionsDoNotKeepStopButtonActive() {
        assertFalse(idle.copy(history = history("turn/start", "turn/end")).remoteGenerating())
        assertFalse(idle.copy(liveChat = LiveChatState("other", 1, 1)).remoteGenerating())
        assertFalse(idle.copy(selectedSessionId = null).remoteGenerating())
    }

    @Test fun stopUsesSelectedComputerRunCancellationEndpoint() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(204))
            server.start()
            DshClient(server.url("/").toString(), "test-token").cancel("selected-session")
            val request = server.takeRequest()
            assertEquals("POST", request.method)
            assertEquals("/api/v1/chat/runs/selected-session/cancel", request.path)
        }
    }
}
