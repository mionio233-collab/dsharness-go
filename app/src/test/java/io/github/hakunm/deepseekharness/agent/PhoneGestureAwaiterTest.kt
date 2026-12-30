package io.github.hakunm.deepseekharness.agent

import android.accessibilityservice.AccessibilityService.GestureResultCallback
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PhoneGestureAwaiterTest {
    private fun stroke() = GestureDescription.StrokeDescription(Path().apply { moveTo(30f, 40f) }, 0, 700, true)

    @Test @Config(sdk = [26])
    fun continuedStrokeAtMinSdkUsesNonNullStrokeAndReportsRejection() = runTest {
        val hold = stroke()
        val move = hold.continueStroke(Path().apply { moveTo(30f, 40f); lineTo(90f, 100f) }, 0, 600, false)
        assertFalse(awaitPhoneGesture(move) { gesture, _ ->
            assertSame(move, gesture.getStroke(0))
            throw IllegalArgumentException("OEM continuation rejection")
        })
    }

    @Test fun dispatchAcceptanceWaitsForCompletionCallback() = runTest {
        var callback: GestureResultCallback? = null
        val pending = async { awaitPhoneGesture(stroke()) { gesture, cb ->
            assertEquals(700L, gesture.getStroke(0).duration); callback = cb; true
        } }
        testScheduler.runCurrent()
        assertFalse(pending.isCompleted)
        callback!!.onCompleted(null)
        assertTrue(pending.await())
    }
    @Test fun rejectionCancellationAndTimeoutNeverReportSuccess() = runTest {
        assertFalse(awaitPhoneGesture(stroke()) { _, _ -> false })
        assertFalse(awaitPhoneGesture(stroke()) { _, callback -> callback.onCancelled(null); true })
        var late: GestureResultCallback? = null
        val pending = async { awaitPhoneGesture(stroke()) { _, cb -> late = cb; true } }
        testScheduler.advanceUntilIdle()
        assertFalse(pending.await())
        late!!.onCompleted(null)
        assertFalse(pending.await())
    }
    @Test fun throwingDispatchIsAnActionFailureAndLateCallbacksAreIgnored() = runTest {
        for (failure in listOf(IllegalArgumentException("continuation mismatch"),
            IllegalStateException("disconnected"), SecurityException("revoked"))) {
            var late: GestureResultCallback? = null
            assertFalse(awaitPhoneGesture(stroke()) { _, callback -> late = callback; throw failure })
            late!!.onCompleted(null)
            late.onCancelled(null)
        }
    }

    @Test fun duplicateCallbacksCannotResumeTwice() = runTest {
        assertTrue(awaitPhoneGesture(stroke()) { _, callback ->
            callback.onCompleted(null); callback.onCancelled(null); callback.onCompleted(null); true
        })
    }

    @Test fun unexpectedErrorsAndCancellationPropagate() = runTest {
        val bug = NullPointerException("unexpected")
        try { awaitPhoneGesture(stroke()) { _, _ -> throw bug }; fail("must propagate") }
        catch (actual: NullPointerException) { assertSame(bug, actual) }
        val pending = async {
            awaitPhoneGesture(stroke()) { _, _ -> throw kotlinx.coroutines.CancellationException("cancel") }
        }
        pending.join()
        assertTrue(pending.isCancelled)
    }

    @Test fun coroutineCancellationIgnoresLateCompletion() = runTest {
        var callback: GestureResultCallback? = null
        val pending = async { awaitPhoneGesture(stroke()) { _, cb -> callback = cb; true } }
        testScheduler.runCurrent(); pending.cancel(); pending.join()
        callback!!.onCompleted(null)
        assertTrue(pending.isCancelled)
    }
}
