package io.github.hakunm.deepseekharness.data

import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Test

class EventReconnectBackoffTest {
    @Test
    fun repeatedSuccessfulUpgradesWithBrokenDesktopStreamsStillBackOff() {
        var now = 0L
        val backoff = EventReconnectBackoff { now }
        val delays = (1..8).map {
            backoff.opened()
            now += TimeUnit.MILLISECONDS.toNanos(50)
            backoff.nextDelaySeconds()
        }
        assertEquals(listOf(1L, 2L, 4L, 8L, 16L, 30L, 30L, 30L), delays)
    }

    @Test
    fun aStableConnectionResetsOnlyTheNextRetryStreak() {
        var now = 0L
        val backoff = EventReconnectBackoff { now }
        assertEquals(1L, backoff.nextDelaySeconds())
        assertEquals(2L, backoff.nextDelaySeconds())
        backoff.opened()
        now += TimeUnit.SECONDS.toNanos(30)
        assertEquals(1L, backoff.nextDelaySeconds())
        assertEquals(2L, backoff.nextDelaySeconds())
    }
}
