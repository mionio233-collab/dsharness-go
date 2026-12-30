package io.github.hakunm.deepseekharness.local

import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import okhttp3.OkHttpClient
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.TimeUnit

@OptIn(ExperimentalCoroutinesApi::class)
class InteractiveTaskPolicyTest {
    @Test fun foregroundContinuesPastFiveMinutesAcrossActiveRounds() = runTest {
        val policy = InteractiveTaskPolicy()
        val result = policy.runTask {
            repeat(12) { delay(30_000) } // Simulated content/reasoning/tool rounds, six minutes total.
            "complete"
        }
        assertEquals("complete", result)
        assertEquals(360_000L, currentTime)
        assertEquals(1_800_000L, policy.ceilingMillis)
    }

    @Test fun continuousActivityHasNoTotalDeadline() = runTest {
        var activity = 0
        InteractiveTaskPolicy().runTask { repeat(7201) { delay(1000); activity++ } }
        assertEquals(7201, activity)
        assertEquals(7_201_000L, currentTime)
    }

    @Test fun legacyConfiguredCeilingDoesNotStopOutput() = runTest {
        InteractiveTaskPolicy(10).runTask { delay(3_600_000L) }
        assertEquals(3_600_000L, currentTime)
    }

    @Test fun stopCancellationImmediatelyPropagatesAndCleansUp() = runTest {
        var cleanedUp = false
        val job = launch {
            InteractiveTaskPolicy().runTask {
                try { awaitCancellation() } finally { cleanedUp = true }
            }
        }
        runCurrent()
        job.cancelAndJoin()
        assertTrue(job.isCancelled)
        assertTrue(cleanedUp)
        assertEquals(0L, currentTime)
    }

    @Test fun streamingRemovesTotalDeadlineButKeepsIdleAndTransportGuards() {
        val base = OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(180, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .callTimeout(300, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
        val streaming = base.forLocalStreaming()
        assertEquals(0, streaming.callTimeoutMillis)
        assertEquals(180_000, streaming.readTimeoutMillis)
        assertEquals(30_000, streaming.connectTimeoutMillis)
        assertEquals(60_000, streaming.writeTimeoutMillis)
        assertFalse(streaming.retryOnConnectionFailure)
        assertFalse(streaming.followRedirects)
        assertFalse(streaming.followSslRedirects)
        assertSame(base.dispatcher, streaming.dispatcher) // cancelActive cancels both clients.
        assertEquals(300_000, base.callTimeoutMillis) // Buffered calls retain their deadline.
    }
}
