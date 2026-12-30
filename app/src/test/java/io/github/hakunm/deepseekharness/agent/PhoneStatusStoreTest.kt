package io.github.hakunm.deepseekharness.agent

import org.junit.Assert.*
import org.junit.Test

class PhoneStatusStoreTest {
    @Test fun lateEventsCannotResurrectTerminalOrClearedTask() {
        val store = PhoneStatusStore()
        val a = store.begin()
        store.finish(a, PhonePhase.CANCELLED)
        store.update(a, PhonePhase.EXECUTING)
        assertEquals(PhonePhase.CANCELLED, store.state.value!!.phase)
        val b = store.begin()
        store.finish(a, PhonePhase.SUCCESS)
        store.hide(a)
        assertEquals(b, store.state.value!!.token)
        store.clear()
        store.update(b, PhonePhase.THINKING)
        store.finish(b, PhonePhase.SUCCESS)
        assertNull(store.state.value)
    }
    @Test fun allPhasesAndApprovalRetainSafeMetadata() {
        val store = PhoneStatusStore(); val token = store.begin()
        store.update(token, PhonePhase.EXECUTING, PhoneStatusAction.SET_TEXT, "com.android.settings")
        store.update(token, PhonePhase.AWAITING_APPROVAL)
        assertEquals(PhoneStatusAction.SET_TEXT, store.state.value!!.action)
        assertTrue(store.state.value!!.presentation().contains("com.android.settings"))
        store.update(token, PhonePhase.FAILURE)
        store.update(token, PhonePhase.THINKING)
        store.finish(token, PhonePhase.SUCCESS)
        store.hide(token)
        assertNull(store.state.value)
    }
    @Test fun sanitizedPresentationCannotAcceptRawPayload() {
        val store = PhoneStatusStore(); val token = store.begin()
        store.update(token, PhonePhase.EXECUTING, PhoneStatusAction.fromTool("password: secret"), "raw user text\nsecret")
        assertEquals(PhoneStatusAction.NONE, store.state.value!!.action)
        assertNull(store.state.value!!.packageName)
        assertFalse(store.state.value!!.presentation().contains("secret"))
    }
    @Test fun previewNeverReplacesRunningTaskAndOldTimerCannotHideNewTask() {
        val store = PhoneStatusStore(); val preview = store.preview()!!
        assertEquals(PhoneSource.PREVIEW, store.state.value!!.source)
        val task = store.begin()
        assertNull(store.preview())
        store.hide(preview)
        assertEquals(task, store.state.value!!.token)
    }
    @Test fun opacityMappingClampsInvalidPreferences() {
        assertEquals(0.35f, PhoneOverlayValues.opacity(-1f))
        assertEquals(1f, PhoneOverlayValues.opacity(2f))
        assertEquals(0.85f, PhoneOverlayValues.opacity(Float.NaN))
        assertEquals(0.65f, PhoneOverlayValues.opacity(0.65f))
    }
}
