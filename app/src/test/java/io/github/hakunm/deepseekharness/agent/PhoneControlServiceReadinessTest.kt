package io.github.hakunm.deepseekharness.agent

import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import kotlinx.coroutines.async
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class PhoneControlServiceReadinessTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val services = mutableListOf<PhoneControlService>()

    private fun connectedService(): PhoneControlService =
        Robolectric.buildService(PhoneControlService::class.java).create().get().also {
            services += it
            PhoneControlService::class.java.getDeclaredMethod("onServiceConnected").apply {
                isAccessible = true
            }.invoke(it)
        }

    private fun enabled(value: Boolean) {
        Settings.Secure.putInt(context.contentResolver, Settings.Secure.ACCESSIBILITY_ENABLED, if (value) 1 else 0)
        Settings.Secure.putString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            if (value) ComponentName(context, PhoneControlService::class.java).flattenToString() else "")
    }

    @After fun cleanup() {
        services.forEach { it.onDestroy() }
        enabled(false)
    }

    @Test fun connectedInstanceDoesNotOverrideDisabledSettings() {
        enabled(true)
        val service = connectedService()
        assertTrue(PhoneControlService.isEnabled(context))
        assertTrue(PhoneControlService.connected.value)
        enabled(false)
        assertFalse(PhoneControlService.isEnabled(context))
        // Consent/readiness must distinguish disabled settings from a delayed unbind.
        assertTrue(PhoneControlService.isConnected())
        service.onUnbind(null)
        assertFalse(PhoneControlService.connected.value)
        assertNull(PhoneControlService.getInstance())
    }

    @Test fun enabledButUnboundAndGlobalDisableAreNotReady() {
        enabled(true)
        assertTrue(PhoneControlService.isEnabled(context))
        assertFalse(PhoneControlService.connected.value)
        Settings.Secure.putInt(context.contentResolver, Settings.Secure.ACCESSIBILITY_ENABLED, 0)
        assertFalse(PhoneControlService.isEnabled(context))
    }

    @Test fun serviceDeathSettlesGestureAndClearsReadinessBeforeOverlayTeardown() = kotlinx.coroutines.test.runTest {
        val service = connectedService()
        var late: android.accessibilityservice.AccessibilityService.GestureResultCallback? = null
        val stroke = android.accessibilityservice.GestureDescription.StrokeDescription(
            android.graphics.Path().apply { moveTo(30f, 40f) }, 0, 700, true)
        val pending = async {
            awaitPhoneGesture(stroke) { gesture, callback ->
                service.dispatchChecked(gesture, callback) { _, wrapped -> late = wrapped; true }
            }
        }
        testScheduler.runCurrent()
        assertFalse(pending.isCompleted)
        service.onUnbind(null)
        assertFalse(pending.await())
        assertFalse(PhoneControlService.connected.value)
        late!!.onCompleted(null)
        assertFalse(pending.await())
    }

    @Test fun revocationCleanupSettlesCallbacksWithoutInjectingAnotherTouch() = kotlinx.coroutines.test.runTest {
        val service = connectedService()
        var dispatches = 0
        var late: android.accessibilityservice.AccessibilityService.GestureResultCallback? = null
        val gesture = coordinateGestureDescription(io.github.hakunm.deepseekharness.local.PhoneCoordinateGesture("path", "screen_pixels",
            listOf(io.github.hakunm.deepseekharness.local.PhoneStroke(listOf(
                io.github.hakunm.deepseekharness.local.PhonePoint(30.0, 40.0),
                io.github.hakunm.deepseekharness.local.PhonePoint(90.0, 100.0)), 600))))
        val pending = async { awaitPhoneGesture(gesture) { value, callback ->
            service.dispatchChecked(value, callback) { _, wrapped -> dispatches++; late = wrapped; true }
        } }
        testScheduler.runCurrent()
        service.cancelPendingGestureCallbacks()
        assertFalse(pending.await())
        late!!.onCompleted(null)
        service.cancelPendingGestureCallbacks()
        assertFalse(pending.await())
        assertEquals(1, dispatches)
        assertTrue(PhoneControlService.isConnected())
    }

    @Test fun wrappedBinderDeathIsAnActionFailureAndCannotLeaveReadyInstance() {
        val service = connectedService()
        assertFalse(phoneAction { throw RuntimeException(android.os.DeadObjectException()) })
        assertNull(PhoneControlService.getInstance())
        assertFalse(PhoneControlService.connected.value)
        service.onDestroy()
    }

    @Test fun oldInstanceTeardownCannotClearReplacementAndInterruptKeepsConnection() {
        val old = connectedService()
        val replacement = connectedService()
        old.onUnbind(null)
        old.onDestroy()
        assertSame(replacement, PhoneControlService.getInstance())
        assertTrue(PhoneControlService.connected.value)
        replacement.onInterrupt()
        assertTrue(PhoneControlService.connected.value)
        replacement.onDestroy()
        assertFalse(PhoneControlService.connected.value)
        assertFalse(PhoneControlService.isConnected())
    }
}
