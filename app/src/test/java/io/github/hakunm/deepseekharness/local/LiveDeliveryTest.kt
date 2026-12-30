package io.github.hakunm.deepseekharness.local

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.net.Socket
import java.net.URI
import java.nio.file.Files

class LiveDeliveryTest {
    @Test fun usageOnlyEventPublishesProgressWithoutExecutableToolFragments() {
        val updates = mutableListOf<LocalMessage>()
        val assembler = OpenAiAssembler { updates += it }
        assembler.accept(Json.parseToJsonElement("""{"choices":[{"delta":{"content":"hello"}}]}""").jsonObject)
        assembler.accept(Json.parseToJsonElement("""{"choices":[],"usage":{"prompt_tokens":100,"completion_tokens":2,"total_tokens":102}}""").jsonObject)
        assertEquals("hello", updates.last().content)
        assertEquals(102L, updates.last().usage!!.total)
        assertNull(updates.last().toolCallsJson)
    }
    @Test fun splitUsageSnapshotsPreserveInputWithoutDoubleCounting() {
        val updates = mutableListOf<LocalMessage>()
        val assembler = OpenAiAssembler { updates += it }
        for (event in listOf(
            """{"choices":[],"usage":{"prompt_tokens":100}}""",
            """{"choices":[{"delta":{"content":"ok"}}],"usage":{"completion_tokens":2}}""",
            """{"choices":[],"usage":{"completion_tokens":4,"total_tokens":104}}"""))
            assembler.accept(Json.parseToJsonElement(event).jsonObject)
        assertEquals(100L, updates.last().usage!!.input)
        assertEquals(4L, updates.last().usage!!.output)
        assertEquals(104L, assembler.result().usage.total)
    }
    @Test fun savedHtmlReplacesOnlyDeliveredCodeInDisplay() {
        val root = Files.createTempDirectory("html-delivery").toFile()
        try {
            val content = "Here is your page.\n```htm\n<html>ok</html>\n```"
            val attachment = saveHtmlDelivery(root, content)!!
            assertTrue(File(attachment.localPath).readText().contains("<html>ok</html>"))
            val message = LocalMessage("assistant", content, attachments = listOf(attachment))
            assertEquals("Here is your page.", deliveredReplyText(message))
            assertEquals(content, message.forOutgoingRequest().content)
            assertNull(saveHtmlDelivery(root, "ordinary reply"))
        } finally { root.deleteRecursively() }
    }
    @Test fun timedExpiryRevokesCapability() {
        val root = Files.createTempDirectory("expiry").toFile().canonicalFile
        try {
            val page = File(root, "index.html").apply { writeText("ok") }
            WorkspaceBrowserServer(root, page, lifetimeMillis = 50).use { server ->
                val deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(2)
                while (runCatching { get(server.url) }.isSuccess && System.nanoTime() < deadline) Thread.sleep(10)
                assertTrue(runCatching { get(server.url) }.isFailure)
            }
        } finally { root.deleteRecursively() }
    }
    @Test fun liveCountsTimingAndProviderUsageExcludePreviousUserOutputs() {
        val messages = listOf(LocalMessage("user", "old"), LocalMessage("assistant", "old", usage = ReplyUsage(total = 9000, output = 8000)),
            LocalMessage("user", "now"), LocalMessage("tool", "done", toolCallId = "c"))
        val partial = LocalMessage("assistant", "abcdefgh", usage = ReplyUsage(input = 100, output = 5, total = 105))
        val stats = messages.liveLocalConversationStats(LiveLocalStats(elapsedMillis = 1000, partial = partial), 1000)
        assertEquals(2, stats.rounds); assertEquals(1, stats.steps)
        assertEquals(105L, stats.totalTokens); assertEquals(5.0, stats.tokensPerSecond!!, 0.000001)
        assertEquals(10, stats.contextPercent)
        assertFalse(stats.tokensEstimated); assertFalse(stats.speedEstimated)
        val estimated = messages.liveLocalConversationStats(LiveLocalStats(elapsedMillis = 2000,
            promptEstimate = 100, partial = LocalMessage("assistant", "abcdefgh")), null)
        assertEquals(102L, estimated.totalTokens); assertEquals(1.0, estimated.tokensPerSecond!!, 0.000001)
        assertTrue(estimated.tokensEstimated); assertTrue(estimated.speedEstimated)
        assertNull(estimated.contextPercent)
        val between = messages.liveLocalConversationStats(LiveLocalStats(completedTotal = 105, completedOutput = 5,
            pendingRound = false, promptEstimate = 100), 1000)
        assertEquals(105L, between.totalTokens) // Never count prompt again between HTTP rounds.
    }
    @Test fun deliverySurvivesProjectionAndSerializationButNeverEntersRequestHydration() = runBlocking {
        val root = Files.createTempDirectory("delivery").toFile()
        try {
            val registry = LocalToolRegistry(root)
            val args = """{"path":"sub/page.html","content":"<html>ok</html>"}"""
            val output = registry.find("write_file")!!.execute(args)
            val attachment = registry.writtenAttachment(args, output)!!
            assertNull(registry.writtenAttachment(args, "error: denied"))
            assertNull(deliveryAttachment(root, "../secret.txt"))
            val assistant = LocalMessage("assistant", "saved", attachments = listOf(attachment),
                toolCallsJson = """[{"id":"c","function":{"name":"write_file"}}]""")
            val history = listOf(LocalMessage("user", "page"), assistant, LocalMessage("tool", output, toolCallId = "c"), LocalMessage("assistant", "done"))
            val restored = Json.decodeFromString<List<LocalMessage>>(Json.encodeToString(history))
            assertEquals(attachment, restored.localDisplayItems().last().message.attachments.single())
            assertTrue(assistant.forOutgoingRequest().attachments.isEmpty())
            assertEquals(assistant.toolCallsJson, assistant.forOutgoingRequest().toolCallsJson)
            assertEquals(output, restored[2].content)
            val tool = LocalMessage("tool", "ok", toolCallId = "c", attachments = listOf(attachment)).forOutgoingRequest()
            assertTrue(tool.attachments.isEmpty())
            assertEquals("c", tool.toolCallId)
            assertEquals("ok", tool.content)
        } finally { root.deleteRecursively() }
    }
    private fun get(url: String, method: String = "GET", host: String? = null): String {
        val uri = URI(url)
        return Socket("127.0.0.1", uri.port).use {
            it.soTimeout = 2000
            it.getOutputStream().write("$method ${uri.rawPath} HTTP/1.1\r\nHost: ${host ?: "127.0.0.1:${uri.port}"}\r\n\r\n".toByteArray())
            it.getInputStream().bufferedReader().readText()
        }
    }
    @Test fun realLoopbackServesRelativeAssetsAndRejectsPrivateFilesTraversalAndWrongToken() {
        val root = Files.createTempDirectory("browser").toFile().canonicalFile
        try {
            val page = File(root, "pages/index.html").apply { parentFile.mkdirs(); writeText("<link href='../assets/site.css'><script src='../assets/site.js'></script>") }
            File(root, "assets/site.css").apply { parentFile.mkdirs(); writeText("body{width:100%}") }
            File(root, "assets/site.js").writeText("console.log('ok')")
            File(root, "keys.json").writeText("secret")
            File(root, ".private.js").writeText("secret")
            WorkspaceBrowserServer(root, page).use { server ->
                assertTrue(get(server.url).contains("HTTP/1.1 200"))
                val css = URI(server.url).resolve("../assets/site.css").toString()
                assertTrue(get(css).contains("Content-Type: text/css"))
                assertTrue(get(css).endsWith("body{width:100%}"))
                assertTrue(get(URI(server.url).resolve("../assets/site.js").toString()).contains("application/javascript"))
                for (path in listOf("../keys.json", "../.private.js", "../../../keys.json", "../%2e%2e/keys.json"))
                    assertTrue(get(URI(server.url).resolve(path).toString()).startsWith("HTTP/1.1 404"))
                assertTrue(get(server.url, "POST").startsWith("HTTP/1.1 405"))
                assertTrue(get(server.url, host = "evil.example").startsWith("HTTP/1.1 404"))
                val uri = URI(server.url)
                assertTrue(get("http://127.0.0.1:${uri.port}/wrong/pages/index.html").startsWith("HTTP/1.1 404"))
            }
        } finally { root.deleteRecursively() }
    }
    @Test fun closeRevokesBrowserCapabilityAndUngroupedRootDoesNotServeSiblingWorkspaces() {
        val root = Files.createTempDirectory("browser").toFile().canonicalFile
        try {
            val page = File(root, "index.html").apply { writeText("ok") }
            File(root, "other/private.js").apply { parentFile.mkdirs(); writeText("private") }
            val server = WorkspaceBrowserServer(root, page, includeSubdirectories = false)
            val url = server.url
            assertTrue(get(URI(url).resolve("other/private.js").toString()).startsWith("HTTP/1.1 404"))
            server.close()
            assertTrue(runCatching { get(url) }.isFailure)
        } finally { root.deleteRecursively() }
    }
}
