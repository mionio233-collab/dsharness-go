package io.github.hakunm.deepseekharness.local

import io.github.hakunm.deepseekharness.ui.LocalPermission
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class PhoneGestureToolsTest {
    private val source = PhoneNode(0, "Item", listOf(10, 10, 90, 90), true, false, true, false, false, longClickable = true)
    private val destination = PhoneNode(1, "Folder", listOf(120, 120, 200, 200), true, false, true, false, false)
    private class Backend(var screen: PhoneScreen) : PhoneBackend {
        var calls = 0
        var completion: CompletableDeferred<Boolean>? = null
        override fun ready() = true
        override fun stores() = emptyList<String>()
        override fun observe() = screen
        override fun open(packageName: String) = false
        override fun act(screen: PhoneScreen, node: PhoneNode?, action: String, text: String): Boolean { calls++; return true }
        override suspend fun drag(screen: PhoneScreen, source: PhoneNode, destination: PhoneNode): Boolean {
            calls++; return completion?.await() ?: true
        }
    }
    private fun backend() = Backend(PhoneScreen("com.example.files", 300, 600, listOf(source, destination), windowId = 7))
    private val policy = PhonePermissionPolicy({ LocalPermission.Full })
    private suspend fun snapshot(tools: PhoneTools): String = Json.parseToJsonElement(tools.observe.execute("{}"))
        .jsonObject.getValue("snapshotId").jsonPrimitive.content
    private fun args(id: String, action: String = "drag", from: Int = 0, to: Int = 1, pkg: String = "com.example.files"): String =
        buildJsonObject {
            put("action", action); put("targetPackage", pkg); put("snapshotId", id); put("nodeId", from)
            if (action == "drag") put("destinationNodeId", to)
        }.toString()
    private suspend fun rejected(block: suspend () -> Unit) {
        try { block(); fail("Expected rejection") } catch (_: IllegalArgumentException) { } catch (_: IllegalStateException) { }
    }

    @Test fun longPressAndDragUseNodeSchemaAndFreshObservation() = runTest {
        val backend = backend(); val tools = PhoneTools(backend, policy)
        val schema = Json.parseToJsonElement(tools.action.parametersJson).jsonObject
        assertTrue(schema.getValue("properties").jsonObject.containsKey("destinationNodeId"))
        for (action in listOf("long_press", "drag")) {
            val id = snapshot(tools)
            val result = tools.action.execute(args(id, action))
            assertNotEquals(id, Json.parseToJsonElement(result).jsonObject.getValue("snapshotId").jsonPrimitive.content)
            rejected { tools.action.execute(args(id, action)) }
        }
        assertEquals(2, backend.calls)
    }
    @Test fun unknownEndpointsCoordinatesWrongPackageAndUnsupportedSourceAreRejected() = runTest {
        val backend = backend(); val tools = PhoneTools(backend, policy)
        rejected { tools.action.execute(args(snapshot(tools), from = 99)) }
        rejected { tools.action.execute(args(snapshot(tools), to = 99)) }
        rejected { tools.action.execute(args(snapshot(tools), to = 0)) }
        rejected { tools.action.execute(args(snapshot(tools), pkg = "com.other.app")) }
        val id = snapshot(tools)
        rejected { tools.action.execute(args(id).dropLast(1) + ",\"x\":30}") }
        rejected { tools.action.execute(args(id).replace("\"destinationNodeId\":1", "\"destinationNodeId\":\"1\"")) }
        rejected { tools.action.execute(args(id).replace(",\"destinationNodeId\":1", "")) }
        backend.screen = backend.screen.copy(nodes = listOf(source.copy(longClickable = false), destination))
        for (action in listOf("drag", "long_press")) rejected { tools.action.execute(args(snapshot(tools), action)) }
        assertEquals(0, backend.calls)
    }
    @Test fun staleWindowBoundsAndSnapshotCannotExecute() = runTest {
        val backend = backend(); val tools = PhoneTools(backend, policy)
        val id = snapshot(tools); backend.screen = backend.screen.copy(windowId = 8)
        rejected { tools.action.execute(args(id)) }
        val next = snapshot(tools)
        backend.screen = backend.screen.copy(nodes = listOf(source.copy(bounds = listOf(11, 10, 91, 90)), destination))
        rejected { tools.action.execute(args(next)) }
        val latest = snapshot(tools)
        backend.screen = backend.screen.copy(packageName = "com.other.app")
        rejected { tools.action.execute(args(latest)) }
        assertEquals(0, backend.calls)
    }
    @Test fun authorizationRevocationAndUnsafeSurfacesRejectBothActions() = runTest {
        var permission = LocalPermission.Full
        val backend = backend(); val tools = PhoneTools(backend, PhonePermissionPolicy({ permission }))
        val id = snapshot(tools); permission = LocalPermission.ReadOnly
        rejected { tools.action.execute(args(id)) }; permission = LocalPermission.Full
        val safe = backend.screen
        val unsafe = listOf(
            safe.copy(packageName = "com.android.systemui"),
            safe.copy(packageName = "com.android.permissioncontroller"),
            safe.copy(paymentContext = true),
            safe.copy(visualSafetyReason = "secure_or_hidden_window"),
            safe.copy(visualSafetyReason = "keyboard_or_overlapping_window"),
            safe.copy(truncated = true),
            safe.copy(nodes = listOf(source.copy(sensitive = true), destination)),
            safe.copy(nodes = listOf(source.copy(label = "Pay"), destination)),
        )
        for (screen in unsafe) {
            backend.screen = screen
            for (action in listOf("long_press", "drag"))
                rejected { tools.action.execute(args(snapshot(tools), action, pkg = screen.packageName)) }
        }
        backend.screen = safe.copy(nodes = listOf(source, destination.copy(label = "Buy")))
        rejected { tools.action.execute(args(snapshot(tools))) }
        assertEquals(0, backend.calls)
    }
    @Test fun dragWaitsForOutcomeAndFailedOrCancelledOutcomeConsumesSnapshot() = runTest {
        val backend = backend(); val tools = PhoneTools(backend, policy)
        backend.completion = CompletableDeferred()
        val id = snapshot(tools)
        val pending = async { tools.action.execute(args(id)) }
        testScheduler.runCurrent()
        assertFalse(pending.isCompleted); assertEquals(1, backend.calls)
        backend.completion!!.complete(true)
        assertTrue(pending.await().contains("snapshotId"))
        backend.completion = CompletableDeferred(false)
        val failed = snapshot(tools)
        rejected { tools.action.execute(args(failed)) }
        rejected { tools.action.execute(args(failed)) }
        backend.completion = CompletableDeferred()
        val cancelled = snapshot(tools)
        val job = async { tools.action.execute(args(cancelled)) }
        testScheduler.runCurrent(); job.cancel(); job.join()
        rejected { tools.action.execute(args(cancelled)) }
    }
    @Test fun boundsSensitiveDescendantsAndChangedCapabilitiesFailPolicy() {
        val safe = backend().screen
        assertTrue(PhoneGesturePolicy.permitsDrag(policy, safe, source, destination))
        for (bounds in listOf(emptyList(), listOf(-1, 0, 10, 10), listOf(10, 10, 10, 10), listOf(0, 0, 301, 10))) {
            val bad = source.copy(bounds = bounds)
            assertFalse(PhoneGesturePolicy.permitsLongPress(policy, safe.copy(nodes = listOf(bad, destination)), bad))
        }
        assertFalse(PhonePermissionPolicy.stableTarget(source.copy(longClickable = false), source))
        val child = destination.copy(parentId = source.id, sensitive = true)
        assertFalse(PhoneGesturePolicy.permitsLongPress(policy, safe.copy(nodes = listOf(source, child)), source))
        assertFalse(PhoneGesturePolicy.permitsDrag(policy, safe, source, destination.copy(sensitive = true)))
    }
    @Test fun sparseSemanticsReportDistinctCaptureRefusalWithoutClaimingSecureWindow() = runTest {
        val backend = backend(); backend.screen = backend.screen.copy(nodes = listOf(source.copy(label = "")))
        val tools = PhoneTools(backend, policy)
        val result = Json.parseToJsonElement(tools.observe.execute("{}")).jsonObject
        assertTrue(result.getValue("needsVisualFallback").jsonPrimitive.boolean)
        assertEquals("image_only_or_unlabelled_ui", result.getValue("visualFallbackReason").jsonPrimitive.content)
        assertEquals("android_media_projection_consent_required", result.getValue("visualCaptureRefusal").jsonPrimitive.content)
        assertFalse(result.getValue("screenshotSupported").jsonPrimitive.boolean)
    }
}
