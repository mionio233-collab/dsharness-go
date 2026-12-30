package io.github.hakunm.deepseekharness.agent

import org.junit.Assert.*
import org.junit.Test

class PhoneEdgePolicyTest {
    @Test fun wrappedSegmentsPreserveArcLengthAtCornerSeam() {
        assertEquals(listOf(95f to 100f, 0f to 15f), PhoneEdgePolicy.segments(95f, 20f, 100f))
        assertEquals(listOf(95f to 100f, 0f to 15f), PhoneEdgePolicy.segments(-5f, 20f, 100f))
        assertTrue(PhoneEdgePolicy.segments(0f, 10f, 0f).isEmpty())
        assertTrue(PhoneEdgePolicy.segments(Float.NaN, 10f, 100f).isEmpty())
        val spans = PhoneEdgePolicy.segments(19f, 300f, 100f)
        assertEquals(100f, spans.sumOf { (it.second - it.first).toDouble() }.toFloat(), 0.001f)
    }
    @Test fun everyInactiveLifecycleConditionStopsAnimation() {
        fun active(a: Boolean = true, v: Boolean = true, d: Boolean = true, low: Boolean = false, scale: Float = 1f, phase: PhonePhase = PhonePhase.THINKING) =
            PhoneEdgePolicy.animate(a, v, d, low, scale, phase)
        assertTrue(active()); assertFalse(active(a = false)); assertFalse(active(v = false))
        assertFalse(active(d = false)); assertFalse(active(low = true)); assertFalse(active(scale = 0f))
        assertFalse(active(phase = PhonePhase.CANCELLED)); assertFalse(active(scale = Float.NaN))
        assertTrue(PhoneEdgePolicy.FRAME_MS >= 33)
    }
    @Test fun closedVocabularyHasSlowNonStrobingStyles() {
        PhonePhase.entries.forEach {
            val style = PhoneEdgeStyle.forPhase(it)
            assertTrue(style.colors.size in 2..3)
            assertTrue(style.lapMs == 0L || style.lapMs >= 2500L)
        }
        assertEquals(3, PhoneEdgeStyle.forPhase(PhonePhase.EXECUTING).colors.size)
    }
    @Test fun foregroundGateAllowsOnlyExplicitPreview() {
        val store = PhoneStatusStore()
        assertFalse(PhoneAgentStatus.visible(null, false))
        store.begin(sessionId = "local-test")
        assertFalse(PhoneAgentStatus.visible(store.state.value, true))
        assertTrue(PhoneAgentStatus.visible(store.state.value, false))
        store.clear(); store.preview()
        assertTrue(PhoneAgentStatus.visible(store.state.value, true))
    }
    @Test fun breathingChangesWithTimeAndReturnRequiresPreparedToken() {
        assertNotEquals(PhoneEdgeStyle.breathing(0), PhoneEdgeStyle.breathing(1300))
        val state = PhoneStatus(712, PhoneSource.LOCAL, PhonePhase.SUCCESS, terminal = true, sessionId = "local-exact")
        PhoneConversationReturn.prepare(state)
        assertFalse(PhoneConversationReturn.consume(713))
        assertTrue(PhoneConversationReturn.consume(712))
        assertEquals("local-exact", PhoneConversationReturn.requested.value)
        assertFalse(PhoneConversationReturn.consume(712))
        PhoneConversationReturn.requested.value = null
    }
    @Test fun previewSequenceCannotOverwriteTaskOrSurviveCleanup() {
        val store = PhoneStatusStore()
        val preview = store.preview()!!
        val task = store.begin()
        PhonePhase.entries.forEach { store.update(preview, it) }
        store.hide(preview)
        assertEquals(task, store.state.value!!.token)
        assertNull(store.preview())
        store.clear()
        store.update(task, PhonePhase.EXECUTING)
        assertNull(store.state.value)
    }
}
