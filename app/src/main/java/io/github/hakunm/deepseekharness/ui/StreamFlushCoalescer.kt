package io.github.hakunm.deepseekharness.ui

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Coalesces high-frequency streaming deltas to [intervalMs] (~55ms) with a guaranteed trailing flush,
 * while permitting 0ms immediate flushes on first token / turn change.
 */
internal class StreamFlushCoalescer(
    private val scope: CoroutineScope,
    private val intervalMs: Long = 55L,
    private val dispatchImmediateOnScope: Boolean = false,
    private val onFlush: () -> Unit,
) {
    private val lock = Any()
    private var pendingJob: Job? = null
    private var immediateJob: Job? = null
    private var generation: Long = 0L

    fun request(immediate: Boolean = false) {
        if (immediate) {
            val gen = synchronized(lock) {
                generation += 1L
                pendingJob?.cancel()
                pendingJob = null
                immediateJob?.cancel()
                immediateJob = null
                generation
            }
            if (dispatchImmediateOnScope) {
                val job = scope.launch {
                    val active = synchronized(lock) { gen == generation }
                    if (active) onFlush()
                }
                synchronized(lock) {
                    if (gen == generation) immediateJob = job else job.cancel()
                }
            } else {
                onFlush()
            }
            return
        }
        synchronized(lock) {
            if (pendingJob?.isActive == true) return
            val gen = generation
            pendingJob = scope.launch {
                delay(intervalMs)
                val active = synchronized(lock) {
                    pendingJob = null
                    gen == generation
                }
                if (active) onFlush()
            }
        }
    }

    fun flushNow() {
        val gen = synchronized(lock) {
            generation += 1L
            pendingJob?.cancel()
            pendingJob = null
            immediateJob?.cancel()
            immediateJob = null
            generation
        }
        if (dispatchImmediateOnScope) {
            val job = scope.launch {
                val active = synchronized(lock) { gen == generation }
                if (active) onFlush()
            }
            synchronized(lock) {
                if (gen == generation) immediateJob = job else job.cancel()
            }
        } else {
            onFlush()
        }
    }

    fun cancel() {
        synchronized(lock) {
            generation += 1L
            pendingJob?.cancel()
            pendingJob = null
            immediateJob?.cancel()
            immediateJob = null
        }
    }
}
