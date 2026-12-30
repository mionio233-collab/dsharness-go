package io.github.hakunm.deepseekharness.data

import java.io.IOException
import org.junit.Assert.*
import org.junit.Test
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy

class ApprovalSubmissionTest {
    private val pending = PendingApproval("a", "s", "pwsh", "reason", null, "full-access", 1)

    @Test fun acceptedDecisionSurvivesRefreshFailure() {
        val result = submitApproval("a", {}, { throw IOException("refresh dropped") })
        assertTrue(result.accepted)
        assertNull(result.pending)
    }

    @Test fun lostReceiptReconcilesWithoutClaimingWhichClientResolvedIt() {
        var submissions = 0
        val result = submitApproval("a", { submissions++; throw IOException("lost receipt") }, { emptyList() })
        assertFalse(result.accepted)
        assertEquals(emptyList<PendingApproval>(), result.pending)
        assertEquals(1, submissions)
    }

    @Test fun pendingDecisionAfterDisconnectIsNotReplayed() {
        var submissions = 0
        assertThrows(IOException::class.java) {
            submitApproval("a", { submissions++; throw IOException("disconnected") }, { listOf(pending) })
        }
        assertEquals(1, submissions)
    }

    @Test fun permissionFailureIsNeverTreatedAsAccepted() {
        assertThrows(DshApiException::class.java) {
            submitApproval("a", { throw DshApiException(403, "FORBIDDEN", "denied") }, { error("must not read") })
        }
    }

    @Test fun failedReconciliationDoesNotInventSuccess() {
        assertThrows(IOException::class.java) {
            submitApproval("a", { throw IOException("lost receipt") }, { throw IOException("offline") })
        }
    }

    @Test fun decisionUsesFreshConnectionAndDoesNotReplayLostPost() {
        MockWebServer().use { server ->
            server.start()
            val client = DshClient(server.url("/").toString(), "test-token")
            server.enqueue(MockResponse().setBody("{\"items\":[]}"))
            client.pendingApprovals("s")
            assertEquals(0, server.takeRequest().sequenceNumber)
            server.enqueue(MockResponse().setResponseCode(202))
            client.decideApproval("s", "a", true)
            val decision = server.takeRequest()
            assertEquals(0, decision.sequenceNumber)
            assertEquals("{\"outcome\":\"allowed-once\"}", decision.body.readUtf8())
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST))
            assertThrows(IOException::class.java) { client.decideApproval("s", "b", false) }
            assertEquals(3, server.requestCount)
        }
    }
}
