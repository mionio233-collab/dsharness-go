package io.github.hakunm.deepseekharness.local

import io.github.hakunm.deepseekharness.ui.LocalPermission
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class PhoneCoordinateToolsTest {
    private class Backend : PhoneBackend, PhoneVisualBackend {
        var screen = PhoneScreen("org.example.paint", 1000, 2000, emptyList(), windowId = 7,
            viewportBounds = listOf(100, 200, 900, 1800), safeWindowMetadataComplete = true)
        var connected = true; var visual = true; var dispatches = 0; var completed = true
        var requested: PhoneCoordinateGesture? = null
        override fun ready() = connected
        override fun stores() = listOf(screen.packageName)
        override fun observe() = screen
        override fun open(packageName: String) = false
        override fun act(screen: PhoneScreen, node: PhoneNode?, action: String, text: String) = false
        var captureEpoch = 1L
        override fun visualSessionId() = captureEpoch
        override fun visualEnabled() = visual
        override fun stopVisual() { visual = false }
        override fun clearVisual() {}
        override suspend fun captureVisual(): PhoneVisualFrame {
            val file = java.io.File.createTempFile("coordinate-frame", ".jpg").apply { writeBytes(byteArrayOf(1)); deleteOnExit() }
            return PhoneVisualFrame(LocalAttachment("image", "image.jpg", "image/jpeg", 1, file.absolutePath), 400, 800, listOf(100, 200, 900, 1800))
        }
        override suspend fun gesture(screen: PhoneScreen, grant: PhoneCoordinateScope, gesture: PhoneCoordinateGesture): Boolean {
            dispatches++; requested = gesture; return completed
        }
    }
    private suspend fun prepare(tools: PhoneTools, backend: Backend): JsonObject {
        val observation = Json.parseToJsonElement(tools.observe.execute("{}")).jsonObject
        val id = observation["snapshotId"]!!.jsonPrimitive.content
        val capture = Json.parseToJsonElement(tools.capture.execute("""{"snapshotId":"$id"}""")).jsonObject
        assertEquals("captured", capture["status"]!!.jsonPrimitive.content)
        assertTrue(capture["coordinateActionsSupported"]!!.jsonPrimitive.boolean)
        assertEquals(listOf(100, 200, 900, 1800), capture["screenBounds"]!!.jsonArray.map { it.jsonPrimitive.int })
        return buildJsonObject {
            put("snapshotId", id); put("visualSnapshotId", capture["visualSnapshotId"]!!)
            put("targetPackage", backend.screen.packageName); put("windowId", backend.screen.windowId)
            put("screenWidth", backend.screen.width); put("screenHeight", backend.screen.height)
            put("mode", "path"); put("coordinateSpace", "screen_pixels")
            put("strokes", Json.parseToJsonElement("""[{"durationMs":1000,"points":[{"x":200,"y":300},{"x":400,"y":300},{"x":400,"y":600}]}]"""))
        }
    }
    private suspend fun refused(block: suspend () -> Unit) {
        try { block(); fail("must refuse") } catch (_: IllegalArgumentException) {} catch (_: IllegalStateException) {}
    }
    @Test fun observationExplainsScopeAndReadinessAndSchemaDescribesDrawingBoundary() = runTest {
        val backend = Backend(); val tools = PhoneTools(backend, PhonePermissionPolicy({ LocalPermission.Full }))
        backend.screen = backend.screen.copy(safeWindowMetadataComplete = false)
        val observation = Json.parseToJsonElement(tools.observe.execute("{}")).jsonObject
        assertTrue(observation["gestureAvailable"]!!.jsonPrimitive.boolean)
        assertEquals(JsonNull, observation["coordinateCanvas"])
        assertEquals("incomplete_window_metadata", observation["coordinateScopeReason"]!!.jsonPrimitive.content)
        backend.visual = false
        val unavailable = Json.parseToJsonElement(tools.observe.execute("{}")).jsonObject
        assertFalse(unavailable["gestureAvailable"]!!.jsonPrimitive.boolean)
        assertTrue(tools.gesture.description.contains("phone_gesture(mode=path)"))
        assertTrue(tools.gesture.description.contains("same-node semantic drag"))
        assertTrue(tools.gesture.description.contains("MediaProjection OS consent"))
        assertFalse(Json.parseToJsonElement(tools.gesture.parametersJson).jsonObject["additionalProperties"]!!.jsonPrimitive.boolean)
        assertEquals("stale_snapshot", Json.parseToJsonElement(PhoneToolErrors.safeResult(IllegalArgumentException("stale_snapshot"))).jsonObject["reason"]!!.jsonPrimitive.content)
        for (error in listOf(IllegalArgumentException("stale_snapshot: SECRET"), IllegalStateException("api_key=SECRET"), RuntimeException("stale_snapshot"))) {
            val safe = PhoneToolErrors.safeResult(error)
            assertFalse(safe.contains("SECRET"))
            assertEquals("phone_operation_unconfirmed", Json.parseToJsonElement(safe).jsonObject["reason"]!!.jsonPrimitive.content)
        }
    }

    @Test fun coordinateDrawingUsesCapturedEvidenceAndConsumesSnapshotThenReobserves() = runTest {
        val backend = Backend(); val policy = PhonePermissionPolicy({ LocalPermission.Full })
        val tools = PhoneTools(backend, policy)
        val args = prepare(tools, backend)
        tools.clearVisual() // Controller deletes provider pixels after the request; bounded receipt remains.
        val result = Json.parseToJsonElement(tools.gesture.execute(args.toString())).jsonObject
        assertNotEquals(args["snapshotId"], result["snapshotId"])
        assertEquals(1, backend.dispatches)
        assertEquals(3, backend.requested!!.strokes.single().points.size)
        refused { tools.gesture.execute(args.toString()) }
        assertEquals(1, backend.dispatches)
    }
    @Test fun viewportMismatchStaleSemanticsRevokedPermissionAndIncompleteMetadataNeverDispatch() = runTest {
        for (scenario in 0..15) {
            val backend = Backend(); var permission = LocalPermission.AutoReview
            val policy = PhonePermissionPolicy({ permission })
            val tools = PhoneTools(backend, policy); var args = prepare(tools, backend)
            when (scenario) {
                0 -> args = JsonObject(args + ("snapshotId" to JsonPrimitive("stale")))
                1 -> args = JsonObject(args + ("visualSnapshotId" to JsonPrimitive("stale")))
                2 -> args = JsonObject(args + ("targetPackage" to JsonPrimitive("org.other.paint")))
                3 -> args = JsonObject(args + ("screenWidth" to JsonPrimitive(999)))
                4 -> args = JsonObject(args + ("windowId" to JsonPrimitive(8)))
                5 -> backend.screen = backend.screen.copy(windowId = 8)
                6 -> backend.screen = backend.screen.copy(paymentContext = true)
                7 -> backend.screen = backend.screen.copy(safeWindowMetadataComplete = false)
                8 -> permission = LocalPermission.ReadOnly
                9 -> backend.visual = false
                10 -> backend.connected = false
                11 -> backend.screen = backend.screen.copy(width = 999)
                12 -> backend.screen = backend.screen.copy(height = 1999)
                13 -> backend.screen = backend.screen.copy(connectionEpoch = 1)
                14 -> args = JsonObject(args + ("screenHeight" to JsonPrimitive(1999)))
                15 -> backend.screen = backend.screen.copy(protectedBounds = listOf(listOf(300, 250, 500, 650)))
            }
            refused { tools.gesture.execute(args.toString()) }
            assertEquals("scenario $scenario", 0, backend.dispatches)
        }
    }
    @Test fun quotedCoordinatesUnknownFieldsAndNonfiniteJsonCannotReachDispatch() = runTest {
        val backend = Backend(); val policy = PhonePermissionPolicy({ LocalPermission.Full })
        val tools = PhoneTools(backend, policy); val args = prepare(tools, backend).toString()
        for (bad in listOf(args.replace("\"x\":200", "\"x\":\"200\""), args.replace("\"x\":200", "\"x\":1e999"),
            args.replace("\"windowId\":7", "\"windowId\":\"7\""), args.dropLast(1) + ",\"extra\":true}"))
            refused { tools.gesture.execute(bad) }
        assertEquals(0, backend.dispatches)
    }

    @Test fun expiredVisualEvidenceAndLivePhoneAuthorizationRevocationBlockFutureActions() = runTest {
        for (expire in listOf(false, true)) {
            var time = 1000L; var enabled = true
            val backend = Backend(); val policy = PhonePermissionPolicy({ LocalPermission.Full }, { enabled })
            val tools = PhoneTools(backend, policy, { time })
            val args = prepare(tools, backend)
            if (expire) time += EphemeralVisualStore.TTL_MILLIS else enabled = false
            refused { tools.gesture.execute(args.toString()) }
            refused { tools.gesture.execute(args.toString()) }
            assertEquals(0, backend.dispatches)
        }
    }

    @Test fun visibilityResizeOrSystemSessionEpochInvalidatesCoordinateEvidence() = runTest {
        val backend = Backend(); val tools = PhoneTools(backend, PhonePermissionPolicy({ LocalPermission.Full }))
        val args = prepare(tools, backend)
        tools.clearVisual() // Request cleanup retains coordinate evidence, independently of image bytes.
        backend.captureEpoch++
        refused { tools.gesture.execute(args.toString()) }
        assertEquals(0, backend.dispatches)
        assertTrue(backend.visual)
    }

    @Test fun noExtraGrantPermissionReadinessTruthTableAndFullHasNoDuplicateApproval() = runTest {
        for (permission in LocalPermission.entries) for (enabled in listOf(false, true))
            for (connected in listOf(false, true)) for (visual in listOf(false, true)) {
                val backend = Backend().also { it.connected = connected; it.visual = visual }
                val tools = PhoneTools(backend, PhonePermissionPolicy({ permission }, { enabled }))
                val expected = permission in setOf(LocalPermission.Full, LocalPermission.AutoReview) && enabled && connected && visual
                assertEquals("$permission enabled=$enabled connected=$connected visual=$visual", expected, tools.gestureAvailable())
                val offered = LocalTaskScope.offered(LocalTaskMode.Phone, permission, true, tools.available(), coordinateReady = tools.gestureAvailable())
                assertEquals(expected, "phone_gesture" in offered)
                if (expected) {
                    assertFalse(permission.needsConfirmation("phone_gesture"))
                    assertTrue(LocalTaskScope.canExecute("phone_gesture", offered, LocalTaskMode.Phone, permission, true,
                        tools.available(), coordinateReady = tools.gestureAvailable()))
                    val args = prepare(tools, backend)
                    tools.gesture.execute(args.toString())
                    assertEquals(1, backend.dispatches)
                } else {
                    refused { tools.gesture.execute("{}") }
                    assertEquals(0, backend.dispatches)
                }
            }
    }

    @Test fun captureRejectsChangedMappingAndWindowAndReportsOsConsentWhenAbsent() = runTest {
        val backend = Backend(); val tools = PhoneTools(backend, PhonePermissionPolicy({ LocalPermission.Full }))
        val observation = Json.parseToJsonElement(tools.observe.execute("{}")).jsonObject
        val id = observation["snapshotId"]!!.jsonPrimitive.content
        backend.visual = false
        val absent = Json.parseToJsonElement(tools.capture.execute("""{"snapshotId":"$id"}""")).jsonObject
        assertEquals("needs_authorization", absent["status"]!!.jsonPrimitive.content)
        backend.visual = true; backend.screen = backend.screen.copy(width = 999)
        val stale = Json.parseToJsonElement(tools.capture.execute("""{"snapshotId":"$id"}""")).jsonObject
        assertEquals("stale_snapshot", stale["status"]!!.jsonPrimitive.content)
        backend.screen = backend.screen.copy(viewportBounds = listOf(0, 0, 999, 2000))
        val fresh = Json.parseToJsonElement(tools.observe.execute("{}")).jsonObject["snapshotId"]!!.jsonPrimitive.content
        val wrongMapping = Json.parseToJsonElement(tools.capture.execute("""{"snapshotId":"$fresh"}""")).jsonObject
        assertEquals("refused", wrongMapping["status"]!!.jsonPrimitive.content)
        assertEquals("image_mapping_mismatch", wrongMapping["reason"]!!.jsonPrimitive.content)
        assertEquals(0, backend.dispatches)
    }

    @Test fun missingCaptureAndCancelledDispatchNeverReportSuccess() = runTest {
        val backend = Backend(); val policy = PhonePermissionPolicy({ LocalPermission.Full })
        val tools = PhoneTools(backend, policy)
        assertTrue(tools.gestureAvailable())
        refused { tools.gesture.execute("{}") }
        val args = prepare(tools, backend)
        tools.reset()
        refused { tools.gesture.execute(args.toString()) }
        val current = prepare(tools, backend)
        backend.completed = false
        refused { tools.gesture.execute(current.toString()) }
        assertEquals(1, backend.dispatches)
        refused { tools.gesture.execute(current.toString()) }
        assertEquals(1, backend.dispatches)
    }
}
