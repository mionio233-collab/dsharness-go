package io.github.hakunm.deepseekharness.data

import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Opt-in read-only check against the installed desktop, using a separately paired test device. */
class MobileGatewayLiveTest {
    @Test fun desktopPairRestoreAndEvents() {
        val args = InstrumentationRegistry.getArguments()
        val key = args.getString("mobilePairingKey")
        assumeTrue("Provide mobilePairingKey for live desktop acceptance", !key.isNullOrBlank())
        val gateway = MobileGateway.pair(MobilePairing.parse(requireNotNull(key)), "Android adaptation acceptance")
        val client = DshClient(gateway.endpoint, http = gateway.http, mobile = gateway)
        assertTrue(client.health().ok)
        assertEquals(gateway.credential.deviceId, client.currentDevice().id)
        client.roots()
        client.chatWorkspaces()
        val sessions = client.sessions()
        client.agentPresets()
        client.providerSettings()
        client.trash()
        sessions.firstOrNull()?.let { session ->
            client.history(session.id, maxMessages = 10)
            client.sessionModels(session.id)
            client.sessionCommands(session.id)
        }
        val opened = CountDownLatch(1)
        val error = CountDownLatch(1)
        val subscription = client.events(
            { event -> if (event.type == "connection.error") error.countDown() },
            { connected -> if (connected) opened.countDown() },
        )
        try {
            assertTrue("Native event socket did not open", opened.await(15, TimeUnit.SECONDS))
            assertTrue("Harness event feed failed", !error.await(3, TimeUnit.SECONDS))
            val restored = MobileGateway.restore(gateway.credential)
            assertEquals(gateway.credential.deviceId,
                DshClient(restored.endpoint, http = restored.http, mobile = restored).currentDevice().id)
        } finally {
            subscription.close()
            gateway.http.dispatcher.executorService.shutdown()
            gateway.http.connectionPool.evictAll()
        }
    }
}
