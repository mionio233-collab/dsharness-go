package io.github.hakunm.deepseekharness.agent

import android.accessibilityservice.AccessibilityService.GestureResultCallback
import android.graphics.PathMeasure
import io.github.hakunm.deepseekharness.local.*
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PhoneCoordinatePathTest {
    private fun drawing() = coordinateGestureDescription(PhoneCoordinateGesture("path", "screen_pixels", listOf(
        PhoneStroke(listOf(PhonePoint(100.0, 100.0), PhonePoint(200.0, 100.0), PhonePoint(200.0, 200.0)), 1000),
        PhoneStroke(listOf(PhonePoint(300.0, 100.0), PhonePoint(300.0, 200.0)), 500, 1200))))
    @Test fun multiSegmentDrawingIsOneContinuousContourAndScheduledStrokesArePreserved() {
        val gesture = drawing()
        assertEquals(2, gesture.strokeCount)
        val first = gesture.getStroke(0)
        val measure = PathMeasure(first.path, false)
        assertEquals(200f, measure.length, 0.01f)
        assertFalse(measure.nextContour())
        assertFalse(first.willContinue())
        assertEquals(1200L, gesture.getStroke(1).startTime)
        assertEquals(500L, gesture.getStroke(1).duration)
    }
    @Test fun multipleStrokesWaitForCompletionAndCancellationIgnoresLateSuccess() = runTest {
        var callback: GestureResultCallback? = null
        val pending = async { awaitPhoneGesture(drawing()) { gesture, cb ->
            assertEquals(2, gesture.strokeCount); callback = cb; true
        } }
        testScheduler.runCurrent(); assertFalse(pending.isCompleted)
        callback!!.onCancelled(null); assertFalse(pending.await())
        callback!!.onCompleted(null); assertFalse(pending.await())
        assertTrue(awaitPhoneGesture(drawing()) { _, cb -> cb.onCompleted(null); true })
    }
    @Test fun timeoutIncludesStartOffsetsAndCoroutineCancellationSettlesOnce() = runTest {
        var late: GestureResultCallback? = null
        val pending = async { awaitPhoneGesture(drawing()) { _, cb -> late = cb; true } }
        testScheduler.runCurrent()
        testScheduler.advanceTimeBy(3000); assertFalse(pending.isCompleted)
        testScheduler.advanceUntilIdle(); assertFalse(pending.await())
        late!!.onCompleted(null)
        val cancelled = async { awaitPhoneGesture(drawing()) { _, cb -> late = cb; true } }
        testScheduler.runCurrent(); cancelled.cancel(); cancelled.join()
        late!!.onCompleted(null); assertTrue(cancelled.isCancelled)
    }
}
