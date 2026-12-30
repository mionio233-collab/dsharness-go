package io.github.hakunm.deepseekharness.agent

import android.app.Activity
import android.content.Intent
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32])
class CaptureSessionStateTest {
    @org.junit.Before fun grantReceiverPermission() {
        org.robolectric.Shadows.shadowOf(org.robolectric.RuntimeEnvironment.getApplication())
            .grantPermissions("${org.robolectric.RuntimeEnvironment.getApplication().packageName}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION")
    }
    @Test fun oldOwnerDestroyAndCallbacksCannotClearReplacement() {
        val sessions = CaptureSessionState()
        val old = Any(); val replacement = Any()
        sessions.claim(old); sessions.started(old)
        sessions.claim(replacement); sessions.started(replacement)
        sessions.stopped(old, "service_destroyed")
        sessions.content(old, visible = false)
        assertTrue(sessions.state.value.ready)
        assertTrue(sessions.enabled.value)
        sessions.stopped(replacement, "projection_system_stop")
        assertFalse(sessions.state.value.active)
        assertFalse(sessions.enabled.value)
        assertEquals("projection_system_stop", sessions.state.value.reason)
        sessions.started(replacement)
        assertFalse(sessions.state.value.active) // a stopped owner/token cannot resume
    }

    @Test fun hiddenAndResizeSuspendFramesWithoutRevokingGrant() {
        val sessions = CaptureSessionState(); val owner = Any()
        sessions.claim(owner); sessions.started(owner)
        sessions.content(owner, visible = false)
        assertTrue(sessions.state.value.active); assertFalse(sessions.state.value.ready)
        sessions.content(owner, visible = true, mappingReady = false)
        assertEquals("full_display_required", sessions.state.value.reason)
        sessions.content(owner, mappingReady = true)
        assertTrue(sessions.state.value.ready)
    }

    @Test fun duplicateDestroyPreservesStopReasonAndFailureIsReported() {
        val sessions = CaptureSessionState(); val owner = Any()
        sessions.claim(owner); sessions.stopped(owner, "startup_failed")
        sessions.stopped(owner, "service_destroyed")
        assertEquals("startup_failed", sessions.state.value.reason)
        assertFalse(sessions.state.value.starting)
        sessions.failedStart("startup_failed")
        assertFalse(sessions.enabled.value)
    }

    @Test fun resizeDoesNotInvalidateIdenticalDimensions() {
        assertFalse(captureResizeInvalidates(true, true, 1080, 1920, 1080, 1920))
        assertTrue(captureResizeInvalidates(true, false, 1080, 1920, 1000, 1800))
        assertTrue(captureResizeInvalidates(true, true, 1080, 1920, 1000, 1920))
    }

    @Test fun actualOldServiceDestroyDoesNotClearReplacementOwnership() {
        val old = Robolectric.buildService(ScreenCaptureService::class.java).create()
        val replacement = Robolectric.buildService(ScreenCaptureService::class.java).create()
        old.destroy()
        assertSame(replacement.get(), ScreenCaptureService.getInstance())
        assertTrue(ScreenCaptureService.state.value.starting)
        replacement.destroy()
        assertEquals("service_destroyed", ScreenCaptureService.state.value.reason)
    }

    @Test fun invalidGrantReportsFailureAndNeverClaimsRunning() {
        val service = Robolectric.buildService(ScreenCaptureService::class.java).create()
        service.get().onStartCommand(Intent().putExtra(ScreenCaptureService.EXTRA_RESULT_CODE, Activity.RESULT_CANCELED), 0, 1)
        assertFalse(ScreenCaptureService.isRunning())
        assertEquals("invalid_grant", ScreenCaptureService.state.value.reason)
        service.destroy()
        assertEquals("invalid_grant", ScreenCaptureService.state.value.reason)
    }
}
