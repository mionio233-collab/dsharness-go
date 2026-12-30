package io.github.hakunm.deepseekharness.local

import io.github.hakunm.deepseekharness.agent.PhoneAgentStatus
import io.github.hakunm.deepseekharness.agent.PhoneObservationMode
import io.github.hakunm.deepseekharness.ui.LocalPermission
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

class VisualFallbackTest {
    private fun node(id: Int, label: String) = PhoneNode(id, label, listOf(0, id * 20, 100, id * 20 + 20), true, false, true, false, false)
    private fun screen() = PhoneScreen("example.public.app", 1080, 1920, listOf(node(0, "Weather"), node(1, "Forecast")), windowId = 7, safeWindowMetadataComplete = true)
    private class Fake(var screen: PhoneScreen) : PhoneBackend, PhoneVisualBackend {
        val directory = Files.createTempDirectory("visual-test").toFile()
        val store = EphemeralVisualStore(directory)
        var enabled = false
        var captures = 0
        var stops = 0
        var denied = false
        var duringCapture: (() -> Unit)? = null
        override fun ready() = true
        override fun stores() = listOf(screen.packageName)
        override fun observe() = screen
        override fun open(packageName: String) = true
        override fun act(screen: PhoneScreen, node: PhoneNode?, action: String, text: String) = true
        override fun visualEnabled() = enabled
        override suspend fun captureVisual(): PhoneVisualFrame? {
            captures++; duringCapture?.invoke()
            return if (denied) null else PhoneVisualFrame(store.put(byteArrayOf(0xff.toByte(), 0xd8.toByte(), 0xff.toByte(), 1, 2)), 720, 1280)
        }
        override fun stopVisual() { enabled = false; stops++; clearVisual() }
        override fun clearVisual() = store.clear()
        fun close() { stopVisual(); directory.deleteRecursively() }
    }
    private fun tools(fake: Fake) = PhoneTools(fake, PhonePermissionPolicy({ LocalPermission.Full }))
    private suspend fun observation(tools: PhoneTools) = Json.parseToJsonElement(tools.observe.execute("{}")).jsonObject
    private suspend fun capture(tools: PhoneTools, id: String? = null) = tools.capture.execute("""{"snapshotId":"${id ?: observation(tools)["snapshotId"]!!.jsonPrimitive.content}"}""")

    @Test fun diagnosticsDescribeActualSemantics() {
        assertNull(VisualFallbackPolicy.diagnostic(screen()))
        assertEquals("no_active_window", VisualFallbackPolicy.diagnostic(null))
        assertEquals("empty_ui_tree", VisualFallbackPolicy.diagnostic(screen().copy(nodes = emptyList())))
        assertEquals("image_only_or_unlabelled_ui", VisualFallbackPolicy.diagnostic(screen().copy(nodes = listOf(node(0, "")))))
        assertEquals("insufficient_useful_ui_nodes", VisualFallbackPolicy.diagnostic(screen().copy(nodes = listOf(node(0, "Forecast")))))
        assertEquals("ui_tree_truncated", VisualFallbackPolicy.diagnostic(screen().copy(truncated = true)))
    }
    @Test fun defaultObservationNeverCapturesEvenWithGrant() = runBlocking {
        val fake = Fake(screen().copy(nodes = emptyList())); fake.enabled = true
        try {
            val result = observation(tools(fake))
            assertEquals(true, result["needsVisualFallback"]!!.jsonPrimitive.boolean)
            assertEquals("accessibility", result["observationSource"]!!.jsonPrimitive.content)
            assertEquals(0, fake.captures); assertTrue(fake.directory.listFiles()!!.isEmpty())
        } finally { fake.close() }
    }
    @Test fun missingOrDeniedConsentNeverStartsCapture() = runBlocking {
        val fake = Fake(screen()); val tools = tools(fake)
        try {
            repeat(2) { assertTrue(capture(tools).contains("needs_authorization")) }
            assertFalse(fake.enabled); assertEquals(0, fake.captures); assertNull(tools.visualMessage("call"))
        } finally { fake.close() }
    }
    @Test fun grantAloneDoesNotClassifyAsVisual() = runBlocking {
        PhoneAgentStatus.store.clear()
        val fake = Fake(screen()); fake.enabled = true
        try { observation(tools(fake)); assertEquals(PhoneObservationMode.ACCESSIBILITY, PhoneAgentStatus.store.state.value!!.observationMode) }
        finally { fake.close(); PhoneAgentStatus.store.clear() }
    }
    @Test fun safeCaptureCreatesOnlyEphemeralLinkedImage() = runBlocking {
        val fake = Fake(screen()); fake.enabled = true; val tools = tools(fake)
        try {
            val result = capture(tools)
            assertTrue(result.contains("\"status\":\"captured\"")); assertTrue(result.contains("\"imageWidth\":720"))
            assertTrue(result.contains("\"windowId\":7")); assertFalse(result.contains(fake.directory.absolutePath))
            assertFalse(result.contains("base64")); assertFalse(result.contains("localPath"))
            val message = tools.visualMessage("call_1")!!
            assertEquals("user", message.role); assertTrue(message.content.contains("tool_call_id=call_1"))
            assertTrue(message.attachments.isEmpty()); assertNotNull(message.ephemeralVisual)
            assertEquals(PhoneObservationMode.HYBRID, PhoneAgentStatus.store.state.value!!.observationMode)
            val serialized = Json.encodeToString(message)
            assertFalse(serialized.contains("ephemeralVisual")); assertFalse(serialized.contains(fake.directory.absolutePath))
            tools.clearVisual(); assertTrue(fake.directory.listFiles()!!.isEmpty())
        } finally { fake.close() }
    }
    @Test fun vettedSparseSurfaceClassifiesAsVisualOnlyAfterCapture() = runBlocking {
        val fake = Fake(screen().copy(packageName = "com.google.android.calculator", nodes = emptyList())); fake.enabled = true
        try { assertTrue(capture(tools(fake)).contains("\"observationSource\":\"visual\"")) }
        finally { fake.close() }
    }
    @Test fun blankOrSecureFrameIsUnavailableWithoutImage() = runBlocking {
        val fake = Fake(screen()); fake.enabled = true; fake.denied = true; val tools = tools(fake)
        try { assertTrue(capture(tools).contains("blank_secure_hidden_or_frame_timeout")); assertNull(tools.visualMessage("call")); assertTrue(fake.directory.listFiles()!!.isEmpty()) }
        finally { fake.close() }
    }
    @Test fun sensitiveFinancialAndProtectedPixelsAreRejectedBeforeCapture() = runBlocking {
        val fake = Fake(screen()); fake.enabled = true; val tools = tools(fake)
        try {
            val screens = listOf(
                screen().copy(packageName = "com.android.systemui"), screen().copy(packageName = "com.android.permissioncontroller"),
                screen().copy(packageName = "example.bank.app"), screen().copy(paymentContext = true),
                screen().copy(nodes = listOf(node(0, "Pay now"), node(1, "Confirm"))),
                screen().copy(nodes = listOf(node(0, "Login"), node(1, "Continue"))),
                screen().copy(nodes = listOf(node(0, "[redacted]").copy(sensitive = true), node(1, "Continue"))),
                screen().copy(nodes = listOf(node(0, "OTP"), node(1, "Continue"))),
                screen().copy(nodes = emptyList(), safeWindowMetadataComplete = false), screen().copy(windowId = -1),
                screen().copy(truncated = true), screen().copy(visualSafetyReason = "keyboard_or_overlapping_window"))
            screens.forEach { fake.screen = it; assertTrue(capture(tools).contains("refused")) }
            assertEquals(0, fake.captures); assertTrue(fake.directory.listFiles()!!.isEmpty())
        } finally { fake.close() }
    }
    @Test fun stalePackageWindowOrGeometryCannotCapture() = runBlocking {
        val fake = Fake(screen()); fake.enabled = true; val tools = tools(fake)
        try {
            for (changed in listOf(screen().copy(packageName = "other.app"), screen().copy(windowId = 9), screen().copy(width = 900, viewportBounds = listOf(0, 0, 900, 1920)))) {
                fake.screen = screen(); val id = observation(tools)["snapshotId"]!!.jsonPrimitive.content
                fake.screen = changed; assertTrue(capture(tools, id).contains("stale_snapshot"))
            }
            assertEquals(0, fake.captures)
        } finally { fake.close() }
    }
    @Test fun windowChangesDuringCaptureDeleteFileAndPreventInjection() = runBlocking {
        val fake = Fake(screen()); fake.enabled = true; val tools = tools(fake)
        try {
            fake.duringCapture = { fake.screen = fake.screen.copy(windowId = 10) }
            assertTrue(capture(tools).contains("window_changed_during_capture"))
            assertNull(tools.visualMessage("call")); assertTrue(fake.directory.listFiles()!!.isEmpty())
        } finally { fake.close() }
    }
    @Test fun requestTimeRevalidationRejectsNewSensitiveWindowOrRevokedGrant() = runBlocking {
        val fake = Fake(screen()); fake.enabled = true; val tools = tools(fake)
        try {
            capture(tools); fake.screen = fake.screen.copy(nodes = listOf(node(0, "Login")))
            assertNull(tools.visualMessage("call")); assertTrue(fake.directory.listFiles()!!.isEmpty())
            fake.screen = screen(); capture(tools); fake.enabled = false
            assertNull(tools.visualMessage("call")); assertTrue(fake.directory.listFiles()!!.isEmpty())
        } finally { fake.close() }
    }
    @Test fun taskCompletionFailureAndStopReleaseImageButRetainConsent() = runBlocking {
        for (terminal in listOf("complete", "failure", "cancel")) {
            val fake = Fake(screen()); fake.enabled = true; val tools = tools(fake)
            try {
                capture(tools); assertNotNull(tools.visualMessage(terminal))
                tools.finishVisual(); assertTrue(fake.enabled); assertEquals(0, fake.stops)
                assertTrue(fake.directory.listFiles()!!.isEmpty()); assertNull(tools.visualMessage(terminal))
                assertTrue(capture(tools).contains("captured"))
                tools.revokeVisual(); assertFalse(fake.enabled); assertNull(tools.visualMessage(terminal))
                assertTrue(capture(tools).contains("needs_authorization"))
            } finally { fake.close() }
        }
    }
    @Test fun cancelledCaptureCannotInjectImage() = runBlocking {
        val fake = Fake(screen()); fake.enabled = true; val tools = tools(fake)
        try {
            fake.duringCapture = { throw CancellationException("stop") }
            try { capture(tools); fail("Expected cancellation") } catch (_: CancellationException) {}
            tools.finishVisual(); assertNull(tools.visualMessage("call")); assertTrue(fake.directory.listFiles()!!.isEmpty())
        } finally { fake.close() }
    }
    @Test fun imageStoreReplacesExpiresAndPurgesPreviousProcessFiles() {
        val directory = Files.createTempDirectory("visual-ttl").toFile(); var time = 0L
        val store = EphemeralVisualStore(directory) { time }
        try {
            val first = store.put(byteArrayOf(1)); val second = store.put(byteArrayOf(2))
            assertFalse(File(first.localPath).exists()); assertTrue(File(second.localPath).exists())
            time = EphemeralVisualStore.TTL_MILLIS; assertNull(store.current()); assertTrue(directory.listFiles()!!.isEmpty())
            val owned = store.put(byteArrayOf(3)); val other = EphemeralVisualStore(directory)
            other.clear(); assertTrue(File(owned.localPath).exists())
            store.clear(); assertTrue(directory.listFiles()!!.isEmpty())
        } finally { store.clear(); directory.deleteRecursively() }
    }
    @Test fun oversizedImageCannotLeaveAFile() {
        val directory = Files.createTempDirectory("visual-size").toFile(); val store = EphemeralVisualStore(directory)
        try {
            try { store.put(ByteArray(EphemeralVisualStore.MAX_BYTES + 1)); fail("Expected limit") } catch (_: IllegalArgumentException) {}
            assertTrue(directory.listFiles()!!.isEmpty())
        } finally { store.clear(); directory.deleteRecursively() }
    }
    @Test fun modelCannotAuthorizeProjectionWithSemanticClick() {
        val policy = PhonePermissionPolicy({ LocalPermission.Full })
        val consent = screen().copy(packageName = "com.android.systemui", nodes = listOf(node(0, "Start now"), node(1, "Screen recording")))
        assertFalse(policy.permits(consent, consent.nodes[0], "click")); assertTrue(policy.permits(consent, null, "back"))
        val login = screen().copy(nodes = listOf(node(0, "Login"), node(1, "Continue")))
        assertTrue(policy.permits(login, login.nodes[0], "click")) // stricter pixel policy does not weaken Full semantic login
    }
    @Test fun phoneCaptureIsNeverOfferedOutsideAuthorizedPhoneScope() {
        assertTrue("phone_capture" in LocalTaskScope.offered(LocalTaskMode.Phone, LocalPermission.Full, true, true))
        assertFalse("phone_capture" in LocalTaskScope.offered(LocalTaskMode.ChatOnly, LocalPermission.Full, true, true))
        assertFalse("phone_capture" in LocalTaskScope.offered(LocalTaskMode.Workspace, LocalPermission.Full, true, true))
        assertFalse("phone_capture" in LocalTaskScope.offered(LocalTaskMode.Phone, LocalPermission.ReadOnly, true, true))
        assertFalse("phone_capture" in LocalTaskScope.offered(LocalTaskMode.Phone, LocalPermission.Full, false, true))
    }
    @Test fun imageTransportRequiresGuardAndRechecksAfterHydration() = runBlocking {
        val fake = Fake(screen()); fake.enabled = true; val tools = tools(fake); val server = MockWebServer(); server.start()
        try {
            capture(tools)
            val image = tools.visualMessage("call")!!
            val provider = LocalProvider("test", "Test", LocalProtocol.OpenAI, server.url("/v1").toString(), "test-key")
            assertTrue(LocalChatClient().completeWithTools(provider, "vision", listOf(image)).isFailure)
            var checks = 0
            val result = LocalChatClient().completeWithTools(provider, "vision", listOf(image), visualRequestGuard = { ++checks == 1 })
            assertTrue(result.isFailure); assertEquals(2, checks); assertEquals(0, server.requestCount)
        } finally { fake.close(); server.shutdown() }
    }
    @Test fun benignContentUpdatesKeepImageButProtectedGeometryAndEpochInvalidateIt() = runBlocking {
        val fake = Fake(screen()); fake.enabled = true; val tools = tools(fake)
        try {
            capture(tools)
            fake.screen = screen().copy(nodes = screen().nodes.map { it.copy(label = "Forecast updated") })
            assertNotNull(tools.visualMessage("call"))
            for (changed in listOf(screen().copy(connectionEpoch = 3),
                screen().copy(protectedBounds = listOf(listOf(50, 50, 80, 80))),
                screen().copy(viewportBounds = listOf(0, 50, 1080, 1920)))) {
                fake.screen = screen(); capture(tools); fake.screen = changed
                assertNull(tools.visualMessage("call"))
            }
        } finally { fake.close() }
    }
    @Test fun independentStoreCleanupCannotDeleteAnotherOwnersFrame() {
        val dir = Files.createTempDirectory("visual-owners").toFile()
        val first = EphemeralVisualStore(dir); val second = EphemeralVisualStore(dir)
        try {
            val a = first.put(byteArrayOf(1)); val b = second.put(byteArrayOf(2))
            second.clear()
            assertTrue(File(a.localPath).exists()); assertFalse(File(b.localPath).exists())
        } finally { first.clear(); second.clear(); dir.deleteRecursively() }
    }
    @Test fun expiredImageAndMissingCaptureFileNeverClaimAvailability() = runBlocking {
        val fake = Fake(screen()); fake.enabled = true; var time = 0L
        val tools = PhoneTools(fake, PhonePermissionPolicy({ LocalPermission.Full }), { time })
        try {
            capture(tools); time = EphemeralVisualStore.TTL_MILLIS
            assertNull(tools.visualMessage("expired")); assertTrue(fake.enabled)
            fake.duringCapture = { fake.store.clear() }
            // Delete the returned file immediately after the backend writes it.
            val backend = object : PhoneBackend by fake, PhoneVisualBackend by fake {
                override suspend fun captureVisual(): PhoneVisualFrame? = fake.captureVisual()?.also { File(it.attachment.localPath).delete() }
            }
            val missing = PhoneTools(backend, PhonePermissionPolicy({ LocalPermission.Full }))
            assertTrue(capture(missing).contains("image_file_unavailable"))
            assertNull(missing.visualMessage("missing"))
        } finally { fake.close() }
    }
    @Test fun networkTimeRevocationAndHydrationBudgetFailWithoutImageSentFeedback() = runBlocking {
        val fake = Fake(screen()); fake.enabled = true; val tools = tools(fake)
        val server = MockWebServer(); server.start()
        try {
            capture(tools); val image = tools.visualMessage("call")!!
            val provider = LocalProvider("test", "Test", LocalProtocol.OpenAI, server.url("/v1").toString(), "test-key")
            var checks = 0; var sent = false
            val blocked = LocalChatClient().completeWithTools(provider, "vision", listOf(image),
                visualRequestGuard = { ++checks < 3 }, onVisualRequestSent = { sent = true })
            assertTrue(blocked.isFailure); assertEquals(3, checks)
            assertFalse(sent); assertEquals(0, server.requestCount)
            val large = File(fake.directory, "large.jpg").apply {
                java.io.RandomAccessFile(this, "rw").use { it.setLength(12L * 1024 * 1024) }
            }
            val attachment = LocalAttachment("large", "large.jpg", "image/jpeg", large.length(), large.absolutePath)
            val overBudget = LocalChatClient().completeWithTools(provider, "vision",
                listOf(LocalMessage("user", "prior images", attachments = listOf(attachment, attachment)), image),
                visualRequestGuard = { true }, onVisualRequestSent = { sent = true })
            assertTrue(overBudget.isFailure)
            assertTrue(overBudget.exceptionOrNull()!!.message.orEmpty().contains("request-size limit"))
            assertFalse(sent); assertEquals(0, server.requestCount)
            large.delete()
            Unit
        } finally { fake.close(); server.shutdown() }
    }
    @Test fun openAiImageBlockFollowsCompletedToolResultWithoutBinaryToolContent() = runBlocking {
        val fake = Fake(screen()); fake.enabled = true; val tools = tools(fake); val server = MockWebServer()
        server.enqueue(MockResponse().setBody("""{"choices":[{"message":{"content":"Observed"}}]}""")); server.start()
        try {
            val output = capture(tools)
            val calls = """[{"id":"call_visual","type":"function","function":{"name":"phone_capture","arguments":"{}"}}]"""
            val history = listOf(LocalMessage("user", "Observe weather"), LocalMessage("assistant", "", toolCallsJson = calls), LocalMessage("tool", output, toolCallId = "call_visual"))
            val visual = tools.visualMessage("call_visual")!!
            val provider = LocalProvider("test", "Test", LocalProtocol.OpenAI, server.url("/v1").toString(), "test-key")
            var sent = false
            assertTrue(LocalChatClient().completeWithTools(provider, "vision-test", history + visual,
                onVisualRequestSent = { sent = true },
                visualRequestGuard = { tools.visualMessage("call_visual") != null }).isSuccess)
            assertTrue(sent)
            val body = Json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
            val messages = body["messages"]!!.jsonArray
            assertEquals(MOBILE_CONTENT_INSTRUCTION, messages[0].jsonObject["content"]!!.jsonPrimitive.content)
            assertEquals("call_visual", messages[3].jsonObject["tool_call_id"]!!.jsonPrimitive.content)
            assertTrue(messages[3].jsonObject["content"] is JsonPrimitive)
            val blocks = messages[4].jsonObject["content"]!!.jsonArray
            assertTrue(blocks[0].jsonObject["text"]!!.jsonPrimitive.content.contains("tool_call_id=call_visual"))
            assertEquals("image_url", blocks[1].jsonObject["type"]!!.jsonPrimitive.content)
            assertEquals("data:image/jpeg;base64,/9j/AQI=", blocks[1].jsonObject["image_url"]!!.jsonObject["url"]!!.jsonPrimitive.content)
            val stored = Json.encodeToString(history)
            assertFalse(stored.contains("base64")); assertFalse(stored.contains(fake.directory.absolutePath))
            tools.clearVisual(); assertTrue(fake.directory.listFiles()!!.isEmpty())
        } finally { fake.close(); server.shutdown() }
    }
}
