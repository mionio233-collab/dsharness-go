package io.github.hakunm.deepseekharness.ui

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class StreamFlushCoalescerTest {

    @Test
    fun `immediate flushes synchronously and rapid requests coalesce into one trailing flush`() = runTest {
        var flushes = 0
        val coalescer = StreamFlushCoalescer(this, intervalMs = 55L) { flushes += 1 }

        coalescer.request(immediate = true)
        assertEquals(1, flushes)

        coalescer.request()
        coalescer.request()
        coalescer.request()
        assertEquals(1, flushes)

        advanceTimeBy(54L)
        runCurrent()
        assertEquals(1, flushes)

        advanceTimeBy(2L)
        runCurrent()
        assertEquals(2, flushes)
    }

    @Test
    fun `cancel suppresses pending flush and flushNow executes immediately`() = runTest {
        var flushes = 0
        val coalescer = StreamFlushCoalescer(this, intervalMs = 55L) { flushes += 1 }

        coalescer.request()
        coalescer.cancel()
        advanceTimeBy(100L)
        runCurrent()
        assertEquals(0, flushes)

        coalescer.request()
        coalescer.flushNow()
        assertEquals(1, flushes)
        advanceTimeBy(100L)
        runCurrent()
        assertEquals(1, flushes)
    }

    @Test
    fun `cancel invalidates queued immediate dispatch on scope`() = runTest {
        var flushes = 0
        val coalescer = StreamFlushCoalescer(
            scope = this,
            intervalMs = 55L,
            dispatchImmediateOnScope = true,
        ) { flushes += 1 }

        coalescer.request(immediate = true)
        coalescer.cancel()
        runCurrent()
        advanceTimeBy(100L)
        runCurrent()
        assertEquals(0, flushes)
    }
}
