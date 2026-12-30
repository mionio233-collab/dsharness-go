package io.github.hakunm.deepseekharness.agent

import io.github.hakunm.deepseekharness.local.*
import io.github.hakunm.deepseekharness.ui.LocalPermission
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class PhoneVisualCaptureDecisionTest {
    private val surface = PhoneNode(0, "", listOf(0, 80, 1080, 1840), false, false, true,
        false, false, className = "android.view.SurfaceView")
    private val screen = PhoneScreen("ordinary.art.editor", 1080, 1920, listOf(surface),
        windowId = 7, safeWindowMetadataComplete = true, viewportBounds = surface.bounds,
        connectionEpoch = 3)

    private class Backend(val policy: PhonePermissionPolicy, var screen: PhoneScreen) : PhoneBackend, PhoneVisualBackend {
        var connected = true
        var unlocked = true
        var projection = true
        var captureSession = 1L
        var failFrame = false
        var attempts = 0
        var decision: String? = null
        var duringCapture: (() -> Unit)? = null
        val directory = Files.createTempDirectory("surface-capture").toFile()
        val store = EphemeralVisualStore(directory)
        override fun ready() = connected
        override fun deviceUnlocked() = unlocked
        override fun visualEnabled() = projection
        override fun visualSessionId() = captureSession
        override fun stores() = emptyList<String>()
        override fun observe() = screen
        override fun open(packageName: String) = false
        override fun act(screen: PhoneScreen, node: PhoneNode?, action: String, text: String) = false
        override suspend fun captureVisual(): PhoneVisualFrame? {
            attempts++
            // This is the pure decision helper called by AccessibilityPhoneBackend before and after OS capture.
            decision = phoneVisualCaptureRefusal(policy, screen, ready(), visualEnabled(), deviceUnlocked())
            if (decision != null) return null
            duringCapture?.invoke()
            if (failFrame) return null
            decision = phoneVisualCaptureRefusal(policy, screen, ready(), visualEnabled(), deviceUnlocked())
            if (decision != null) return null
            return PhoneVisualFrame(store.put(byteArrayOf(1, 2, 3)), 720, 1173, screen.viewportBounds)
        }
        override fun clearVisual() = store.clear()
        override fun stopVisual() { projection = false; clearVisual() }
        fun close() { store.clear(); directory.deleteRecursively() }
    }
    private suspend fun capture(tools: PhoneTools): JsonObject {
        val observation = Json.parseToJsonElement(tools.observe.execute("{}")).jsonObject
        val id = observation.getValue("snapshotId").jsonPrimitive.content
        return Json.parseToJsonElement(tools.capture.execute("""{"snapshotId":"$id"}""")).jsonObject
    }
    private fun reason(result: JsonObject) = result.getValue("reason").jsonPrimitive.content

    @Test fun stoppedProjectionWithUnknownSnapshotNeedsAuthorizationWithoutCapture() = runBlocking {
        val policy = PhonePermissionPolicy({ LocalPermission.Full })
        val backend = Backend(policy, screen); val tools = PhoneTools(backend, policy)
        try {
            backend.projection = false
            repeat(3) {
                val result = Json.parseToJsonElement(tools.capture.execute("""{"snapshotId":"unknown"}""")).jsonObject
                assertEquals("needs_authorization", result.getValue("status").jsonPrimitive.content)
            }
            assertEquals(0, backend.attempts)
            backend.projection = true
            val result = Json.parseToJsonElement(tools.capture.execute("""{"snapshotId":"unknown"}""")).jsonObject
            assertEquals("stale_snapshot", result.getValue("status").jsonPrimitive.content)
        } finally { backend.close() }
    }

    @Test fun projectionStopsDuringFrameWaitReportsAuthorizationWithoutRetry() = runBlocking {
        val policy = PhonePermissionPolicy({ LocalPermission.Full })
        val backend = Backend(policy, screen); val tools = PhoneTools(backend, policy)
        try {
            backend.failFrame = true
            backend.duringCapture = { backend.projection = false }
            assertEquals("needs_authorization", capture(tools).getValue("status").jsonPrimitive.content)
            assertEquals(1, backend.attempts)
        } finally { backend.close() }
    }

    @Test fun unlabeledSurfaceAndEmptyTreeQualifyInBothStagesForAnyOrdinaryPackage() = runBlocking {
        for (mode in listOf(LocalPermission.Full, LocalPermission.AutoReview))
            for (pkg in listOf("ordinary.art.editor", "arbitrary.public.app"))
                for (nodes in listOf(listOf(surface), emptyList())) {
                    val policy = PhonePermissionPolicy({ mode }, { true })
                    val backend = Backend(policy, screen.copy(packageName = pkg, nodes = nodes))
                    try {
                        assertNull(VisualFallbackPolicy.refusal(backend.screen))
                        assertNull(policy.captureRefusal(backend.screen))
                        assertNull(phoneVisualCaptureRefusal(policy, backend.screen, true, true, true))
                        val tools = PhoneTools(backend, policy)
                        val result = capture(tools)
                        assertEquals("captured", result.getValue("status").jsonPrimitive.content)
                        assertEquals("visual", result.getValue("observationSource").jsonPrimitive.content)
                        assertNull(backend.decision)
                        assertEquals(1, backend.attempts)
                        assertNotNull(tools.visualMessage("surface"))
                    } finally { backend.close() }
                }
    }

    @Test fun sparseSurfaceCaptureCreatesCoordinateScopeWithClippedOffscreenProtections() = runBlocking {
        val policy = PhonePermissionPolicy({ LocalPermission.Full })
        for (nodes in listOf(listOf(surface), emptyList(), listOf(surface.copy(bounds = listOf(-20, -30, 1100, 2000))))) {
            val observed = screen.copy(nodes = nodes, protectedBounds = listOf(
                listOf(-1, 0, 10, 10), listOf(1000, 1800, 1200, 2100),
                listOf(-100, 0, -1, 1920), listOf(1080, 0, 1200, 1920)))
            val backend = Backend(policy, observed)
            try {
                assertNull(phoneVisualCaptureRefusal(policy, observed, true, true, true))
                val grant = PhoneCoordinatePolicy.scope(observed)!!
                assertEquals(listOf(listOf(1000, 1800, 1080, 1840)), grant.excludedBounds)
                val tools = PhoneTools(backend, policy)
                val result = capture(tools)
                assertEquals("captured", result.getValue("status").jsonPrimitive.content)
                assertTrue(result.getValue("coordinateActionsSupported").jsonPrimitive.boolean)
                assertEquals(JsonNull, result.getValue("coordinateScopeReason"))
                assertNotNull(tools.visualMessage("clipped-surface"))
                val safe = PhoneCoordinateGesture("path", "screen_pixels", listOf(PhoneStroke(
                    listOf(PhonePoint(100.0, 100.0), PhonePoint(900.0, 1700.0)), 1000)))
                PhoneCoordinatePolicy.validate(safe, observed, grant)
                val overlap = safe.copy(strokes = listOf(PhoneStroke(
                    listOf(PhonePoint(900.0, 1820.0), PhonePoint(1050.0, 1820.0)), 1000)))
                try {
                    PhoneCoordinatePolicy.validate(overlap, observed, grant)
                    fail("visible protection must block the path")
                } catch (failure: IllegalArgumentException) {
                    assertEquals("path_overlaps_protected_control", failure.message)
                }
            } finally { backend.close() }
        }
    }

    @Test fun unsafeMetadataHasSameSpecificRefusalInToolsAndExecutionHelper() = runBlocking {
        val policy = PhonePermissionPolicy({ LocalPermission.Full })
        val cases = listOf(
            screen.copy(safeWindowMetadataComplete = false) to "incomplete_window_metadata",
            screen.copy(nodes = listOf(surface.copy(label = "Weather"), surface.copy(id = 1, label = "Forecast")),
                safeWindowMetadataComplete = false) to "incomplete_window_metadata",
            screen.copy(windowId = -1) to "unknown_window",
            screen.copy(packageName = "") to "unknown_window",
            screen.copy(width = 0) to "unknown_window",
            screen.copy(truncated = true) to "incomplete_security_metadata",
            screen.copy(visualSafetyReason = "secure_window") to "secure_window",
            screen.copy(visualSafetyReason = "keyboard_or_overlapping_window") to "keyboard_or_overlapping_window",
            screen.copy(visualSafetyReason = "unknown_window") to "unknown_window",
            screen.copy(packageName = "com.android.systemui") to "protected_system_surface",
            screen.copy(packageName = "example.bank") to "financial_surface",
            screen.copy(paymentContext = true) to "payment_surface",
            screen.copy(nodes = listOf(surface.copy(label = "Pay now"))) to "payment_surface",
            screen.copy(nodes = listOf(surface.copy(sensitive = true))) to "sensitive_surface",
            screen.copy(nodes = listOf(surface.copy(resourceId = "password"))) to "sensitive_surface",
            screen.copy(viewportBounds = listOf(0, 80, 0, 1840)) to "invalid_viewport_bounds",
            screen.copy(protectedBounds = listOf(listOf(-1, 0, -10, 10))) to "invalid_protected_bounds",
            screen.copy(nodes = listOf(surface.copy(bounds = emptyList()))) to "invalid_node_bounds")
        for ((unsafe, expected) in cases) {
            val backend = Backend(policy, unsafe)
            try {
                assertEquals(expected, phoneVisualCaptureRefusal(policy, unsafe, true, true, true))
                val result = capture(PhoneTools(backend, policy))
                assertEquals(expected, reason(result))
                assertEquals("reobserve", result.getValue("retryAfter").jsonPrimitive.content)
                assertEquals(0, backend.attempts)
            } finally { backend.close() }
        }
    }

    @Test fun consentServiceLockAndRevocationAreLiveExecutionRequirements() = runBlocking {
        var consent = true
        var mode = LocalPermission.Full
        val policy = PhonePermissionPolicy({ mode }, { consent })
        val backend = Backend(policy, screen)
        try {
            assertNull(phoneVisualCaptureRefusal(policy, screen, true, true, true))
            consent = false
            assertEquals("phone_not_authorized", phoneVisualCaptureRefusal(policy, screen, true, true, true))
            try { capture(PhoneTools(backend, policy)); fail("missing phone consent") } catch (_: IllegalStateException) {}
            consent = true; mode = LocalPermission.ReadOnly
            assertEquals("phone_not_authorized", phoneVisualCaptureRefusal(policy, screen, true, true, true))
            mode = LocalPermission.Full
            assertEquals("accessibility_disconnected", phoneVisualCaptureRefusal(policy, screen, false, true, true))
            assertEquals("device_locked_or_noninteractive", phoneVisualCaptureRefusal(policy, screen, true, true, false))
            assertEquals("android_media_projection_consent_required", phoneVisualCaptureRefusal(policy, screen, true, false, true))
            val tools = PhoneTools(backend, policy)
            backend.unlocked = false
            assertEquals("device_locked_or_noninteractive", reason(capture(tools)))
            backend.unlocked = true; backend.projection = false
            assertEquals("android_media_projection_consent_required", reason(capture(tools)))
            backend.projection = true
            backend.duringCapture = { consent = false }
            try { capture(tools); fail("revocation must abort retry") } catch (_: IllegalStateException) {}
            assertNull(tools.visualMessage("revoked"))
        } finally { backend.close() }
    }

    @Test fun transientFailureRetriesOnceAndLaterCaptureDoesNotNeedNewOsConsent() = runBlocking {
        val policy = PhonePermissionPolicy({ LocalPermission.Full })
        val backend = Backend(policy, screen)
        val tools = PhoneTools(backend, policy)
        try {
            backend.failFrame = true
            assertEquals("blank_secure_hidden_or_frame_timeout", reason(capture(tools)))
            assertEquals(2, backend.attempts)
            backend.failFrame = false
            assertEquals("captured", capture(tools).getValue("status").jsonPrimitive.content)
            assertEquals(3, backend.attempts)
            tools.finishVisual()
            backend.failFrame = true
            backend.duringCapture = { if (backend.attempts == 5) backend.failFrame = false }
            assertEquals("captured", capture(tools).getValue("status").jsonPrimitive.content)
            assertEquals(5, backend.attempts)
            assertTrue(backend.projection)
            backend.captureSession++
            assertNull(tools.visualMessage("old-session"))
        } finally { backend.close() }
    }

    @Test fun alphaZeroViewportIsRejectedButBlackCanvasAndSystemBarsOutsideAreNotSufficient() {
        val bounds = screen.viewportBounds
        // All alpha-zero (no frame data) → rejected.
        assertFalse(phoneVisualViewportHasContent(bounds) { _, _ -> 0 })
        // System bar pixels outside the viewport only (viewport interior stays alpha-zero) → rejected.
        assertFalse(phoneVisualViewportHasContent(bounds) { _, y ->
            if (y < bounds[1] || y >= bounds[3]) y * 0x101010 else 0
        })
        // All opaque-black is valid canvas content (e.g. a dark drawing background) → accepted.
        assertTrue(phoneVisualViewportHasContent(bounds) { _, _ -> 0xFF000000.toInt() })
        // Non-uniform content → accepted.
        assertTrue(phoneVisualViewportHasContent(bounds) { x, y -> (x + y) * 0x101010 })
    }
}
