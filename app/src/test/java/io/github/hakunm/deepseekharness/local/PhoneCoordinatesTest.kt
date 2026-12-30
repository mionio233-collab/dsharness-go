package io.github.hakunm.deepseekharness.local

import io.github.hakunm.deepseekharness.ui.LocalPermission
import org.junit.Assert.*
import org.junit.Test

class PhoneCoordinatesTest {
    private val bounds = listOf(100, 200, 900, 1800)
    private val screen = PhoneScreen("org.example.paint", 1000, 2000, emptyList(), windowId = 7,
        viewportBounds = bounds, safeWindowMetadataComplete = true)
    private fun scope() = PhoneCoordinatePolicy.scope(screen)!!
    private fun gesture(points: List<PhonePoint> = listOf(PhonePoint(100.0, 200.0), PhonePoint(800.0, 1700.0))) =
        PhoneCoordinateGesture("path", "screen_pixels", listOf(PhoneStroke(points, 1000)))
    private fun rejected(block: () -> Unit) { try { block(); fail("must refuse") } catch (_: IllegalArgumentException) {} }

    @Test fun benignEmptyAndOffscreenNodesDoNotInvalidateScopeAndControlsAreClipped() {
        val benign = PhoneNode(1, "", listOf(0, 0, 0, 0), false, false, true, false, false)
        val nodes = listOf(benign, benign.copy(id = 2, bounds = listOf(-20, -30, 1100, 2100)),
            benign.copy(id = 3, bounds = listOf(0, 2100, 1000, 2200)))
        assertEquals(scope(), PhoneCoordinatePolicy.scope(screen.copy(nodes = nodes)))
        val control = benign.copy(clickable = true, bounds = listOf(-10, 250, 300, 2200))
        assertEquals(listOf(listOf(100, 250, 300, 1800)),
            PhoneCoordinatePolicy.scope(screen.copy(nodes = listOf(control)))!!.excludedBounds)
        assertNotNull(PhoneCoordinatePolicy.scope(screen.copy(nodes = listOf(control.copy(bounds = listOf(-100, -100, -10, -10))))))
        for (bad in listOf(emptyList(), listOf(400, 300, 200, 500), listOf(0, 0, 0, 0))) {
            val invalid = screen.copy(nodes = listOf(control.copy(bounds = bad)))
            assertNull(PhoneCoordinatePolicy.scope(invalid))
            assertEquals("invalid_node_bounds", PhoneCoordinatePolicy.scopeRefusal(invalid))
        }
        val protected = screen.copy(protectedBounds = listOf(listOf(-1, 0, 100, 100)))
        assertEquals(scope(), PhoneCoordinatePolicy.scope(protected))
        assertEquals("incomplete_window_metadata", PhoneCoordinatePolicy.scopeRefusal(screen.copy(safeWindowMetadataComplete = false)))
    }

    @Test fun protectedRectanglesClipToDisplayAndCanvasWithoutLosingVisibleOverlap() {
        val current = screen.copy(protectedBounds = listOf(
            listOf(-20, 250, 300, 2200), listOf(800, -20, 1100, 400),
            listOf(-100, 0, -1, 100), listOf(1000, 0, 1100, 2000),
            listOf(0, -100, 1000, 0), listOf(0, 2000, 1000, 2100),
            listOf(0, 0, 100, 200)))
        val clipped = PhoneCoordinatePolicy.scope(current)!!
        assertNull(PhoneCoordinatePolicy.scopeRefusal(current))
        assertEquals(listOf(listOf(100, 250, 300, 1800), listOf(800, 200, 900, 400)), clipped.excludedBounds)
        PhoneCoordinatePolicy.validate(gesture(listOf(PhonePoint(400.0, 500.0), PhonePoint(700.0, 500.0))), current, clipped)
        for (points in listOf(
            listOf(PhonePoint(200.0, 500.0), PhonePoint(400.0, 500.0)),
            listOf(PhonePoint(300.0, 500.0), PhonePoint(400.0, 500.0)),
            listOf(PhonePoint(700.0, 300.0), PhonePoint(850.0, 300.0)))) {
            rejected { PhoneCoordinatePolicy.validate(gesture(points), current, clipped) }
        }
        val changed = current.copy(protectedBounds = listOf(listOf(-20, 250, 500, 2200)))
        rejected { PhoneCoordinatePolicy.validate(gesture(), changed, clipped) }
    }

    @Test fun malformedProtectedRectanglesFailClosedBeforeClippingEvenOffscreen() {
        for (bad in listOf(emptyList(), listOf(1, 2, 3), listOf(1, 2, 3, 4, 5),
            listOf(-10, 0, -20, 100), listOf(0, 2100, 100, 2000),
            listOf(-10, 0, -10, 100), listOf(0, 2100, 100, 2100))) {
            val invalid = screen.copy(protectedBounds = listOf(bad))
            assertEquals("invalid_protected_bounds", PhoneCoordinatePolicy.scopeRefusal(invalid))
            assertNull(PhoneCoordinatePolicy.scope(invalid))
        }
        // Compare edges without subtraction: extreme integer coordinates must not overflow.
        val enclosing = screen.copy(protectedBounds = listOf(listOf(Int.MIN_VALUE, Int.MIN_VALUE, Int.MAX_VALUE, Int.MAX_VALUE)))
        assertEquals(listOf(bounds), PhoneCoordinatePolicy.scope(enclosing)!!.excludedBounds)
        rejected { PhoneCoordinatePolicy.validate(gesture(), enclosing, PhoneCoordinatePolicy.scope(enclosing)!!) }
    }

    @Test fun displayAndCanvasEdgesRemainExclusiveWithClippedProtection() {
        val full = screen.copy(viewportBounds = listOf(0, 0, 1000, 2000),
            protectedBounds = listOf(listOf(900, -10, 1100, 100), listOf(1000, 100, 1100, 200)))
        val grant = PhoneCoordinatePolicy.scope(full)!!
        assertEquals(listOf(listOf(900, 0, 1000, 100)), grant.excludedBounds)
        PhoneCoordinatePolicy.validate(gesture(listOf(PhonePoint(0.0, 0.0), PhonePoint(899.0, 0.0))), full, grant)
        for (point in listOf(PhonePoint(900.0, 0.0), PhonePoint(1000.0, 200.0), PhonePoint(0.0, 2000.0))) {
            rejected { PhoneCoordinatePolicy.validate(gesture(listOf(PhonePoint(0.0, 0.0), point)), full, grant) }
        }
    }

    @Test fun ordinarySparseCanvasUsesLiveScopeWithoutAnyExtraGrantOrPackageAllowlist() {
        val policy = PhonePermissionPolicy({ LocalPermission.Full })
        assertNull(policy.captureRefusal(screen))
        assertTrue(PhoneCoordinatePolicy.permits(policy, screen, scope()))
        assertEquals(bounds, scope().bounds)
        assertNotNull(policy.captureRefusal(screen.copy(safeWindowMetadataComplete = false)))
        assertNull(PhoneCoordinatePolicy.scope(screen.copy(safeWindowMetadataComplete = false)))
        assertNull(policy.captureRefusal(screen.copy(packageName = "any.ordinary.drawing.app")))
    }
    @Test fun finiteBoundaryAndNormalizedCoordinatesAreValidatedBeforeAndroid() {
        val g = scope()
        assertEquals(gesture(), PhoneCoordinatePolicy.validate(gesture(), screen, g))
        val normalized = gesture(listOf(PhonePoint(0.1, 0.1), PhonePoint(0.8, 0.85))).copy(coordinateSpace = "screen_normalized")
        assertEquals(gesture(), PhoneCoordinatePolicy.validate(normalized, screen, g))
        for (p in listOf(PhonePoint(-1.0, 300.0), PhonePoint(1000.0, 300.0), PhonePoint(200.0, 2000.0),
            PhonePoint(900.0, 300.0), PhonePoint(200.0, 1800.0), PhonePoint(Double.NaN, 300.0),
            PhonePoint(Double.POSITIVE_INFINITY, 300.0), PhonePoint(899.999999999, 300.0))) {
            rejected { PhoneCoordinatePolicy.validate(gesture(listOf(PhonePoint(200.0, 300.0), p)), screen, g) }
        }
        rejected { PhoneCoordinatePolicy.validate(normalized.copy(strokes = listOf(PhoneStroke(listOf(PhonePoint(1.0, 0.5), PhonePoint(0.2, 0.3)), 100))), screen, g) }
    }
    @Test fun payloadModeDurationCountAndAndroidLimitsAreBounded() {
        val g = scope(); val valid = gesture(); val stroke = valid.strokes.single()
        for (duration in listOf(-1L, 0L, 39L, 10001L, Long.MAX_VALUE)) rejected {
            PhoneCoordinatePolicy.validate(valid.copy(strokes = listOf(stroke.copy(durationMs = duration))), screen, g)
        }
        for (start in listOf(-1L, 9500L, Long.MAX_VALUE)) rejected {
            PhoneCoordinatePolicy.validate(valid.copy(strokes = listOf(stroke.copy(startMs = start))), screen, g)
        }
        rejected { PhoneCoordinatePolicy.validate(valid.copy(strokes = emptyList()), screen, g) }
        rejected { PhoneCoordinatePolicy.validate(valid.copy(strokes = List(9) { stroke }), screen, g) }
        rejected { PhoneCoordinatePolicy.validate(valid.copy(strokes = listOf(stroke.copy(points = List(513) { PhonePoint(200.0, 300.0) }))), screen, g) }
        rejected { PhoneCoordinatePolicy.validate(valid, screen, g, apiDuration = 500) }
        rejected { PhoneCoordinatePolicy.validate(valid.copy(strokes = listOf(stroke, stroke)), screen, g, apiStrokes = 1) }
        rejected { PhoneCoordinatePolicy.validate(valid.copy(mode = "tap"), screen, g) }
        rejected { PhoneCoordinatePolicy.validate(valid.copy(mode = "pinch"), screen, g) }
        rejected { PhoneCoordinatePolicy.validate(valid.copy(coordinateSpace = "image_pixels"), screen, g) }
        val hold = valid.copy(mode = "long_press", strokes = listOf(stroke.copy(points = listOf(PhonePoint(200.0, 300.0)), durationMs = 699)))
        rejected { PhoneCoordinatePolicy.validate(hold, screen, g) }
        assertEquals(700L, PhoneCoordinatePolicy.validate(hold.copy(strokes = listOf(hold.strokes.single().copy(durationMs = 700))), screen, g).strokes.single().durationMs)
    }
    @Test fun livePermissionAndObservationBindingRemainRequired() {
        var permission = LocalPermission.Full; var enabled = true
        val policy = PhonePermissionPolicy({ permission }, { enabled }); val old = scope()
        for (changed in listOf(screen.copy(packageName = "org.other.paint"), screen.copy(windowId = 8),
            screen.copy(width = 999), screen.copy(height = 1999), screen.copy(connectionEpoch = 1),
            screen.copy(viewportBounds = listOf(0, 250, 1000, 1950)))) {
            assertFalse(PhoneCoordinatePolicy.permits(policy, changed, old))
            rejected { PhoneCoordinatePolicy.validate(gesture(), changed, old) }
        }
        permission = LocalPermission.ReadOnly
        assertFalse(PhoneCoordinatePolicy.permits(policy, screen, old))
        permission = LocalPermission.Full; enabled = false
        assertFalse(PhoneCoordinatePolicy.permits(policy, screen, old))
    }
    @Test fun protectedFinancialCredentialAndIncompleteWindowsStayBlocked() {
        val node = PhoneNode(1, "", listOf(150, 250, 300, 400), false, false, true, false, false)
        for (unsafe in listOf(screen.copy(packageName = "com.android.systemui"), screen.copy(packageName = "org.wallet.paint"),
            screen.copy(packageName = "com.android.permissioncontroller"), screen.copy(packageName = "org.keyguard"),
            screen.copy(paymentContext = true), screen.copy(truncated = true), screen.copy(visualSafetyReason = "keyboard_or_overlapping_window"),
            screen.copy(nodes = listOf(node.copy(label = "Pay"))), screen.copy(nodes = listOf(node.copy(sensitive = true))))) {
            assertNull(PhoneCoordinatePolicy.scope(unsafe))
            assertNotNull(PhonePermissionPolicy({ LocalPermission.Full }).captureRefusal(unsafe))
        }
        for (bad in listOf(emptyList(), listOf(-1, 0, 50, 100), listOf(0, 0, 1001, 2000), listOf(100, 200, 100, 300)))
            assertNull(PhoneCoordinatePolicy.scope(screen.copy(viewportBounds = bad)))
    }
    @Test fun wholeSegmentsAvoidControlsAndOverlappingWindowsIncludingBetweenPoints() {
        val node = PhoneNode(1, "", listOf(400, 800, 600, 1200), true, false, true, false, false,
            className = "android.widget.Button")
        for (blocked in listOf(node, node.copy(clickable = false, editable = true), node.copy(enabled = false),
            node.copy(clickable = false, longClickable = true), node.copy(clickable = false, scrollable = true))) {
            val current = screen.copy(nodes = listOf(blocked)); val scope = PhoneCoordinatePolicy.scope(current)!!
            rejected { PhoneCoordinatePolicy.validate(gesture(listOf(PhonePoint(200.0, 1000.0), PhonePoint(800.0, 1000.0))), current, scope) }
            PhoneCoordinatePolicy.validate(gesture(listOf(PhonePoint(200.0, 300.0), PhonePoint(800.0, 300.0))), current, scope)
        }
        val overlap = screen.copy(protectedBounds = listOf(node.bounds))
        rejected { PhoneCoordinatePolicy.validate(gesture(), overlap, PhoneCoordinatePolicy.scope(overlap)!!) }
        val canvas = screen.copy(nodes = listOf(node.copy(className = "DrawingCanvasView")))
        PhoneCoordinatePolicy.validate(gesture(), canvas, PhoneCoordinatePolicy.scope(canvas)!!)
        val labelled = canvas.copy(nodes = listOf(canvas.nodes.single().copy(label = "Allow")))
        rejected { PhoneCoordinatePolicy.validate(gesture(), labelled, PhoneCoordinatePolicy.scope(labelled)!!) }
    }
}
