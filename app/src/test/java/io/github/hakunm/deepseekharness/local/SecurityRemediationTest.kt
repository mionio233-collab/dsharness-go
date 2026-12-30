package io.github.hakunm.deepseekharness.local

import io.github.hakunm.deepseekharness.data.AccountClient
import io.github.hakunm.deepseekharness.data.AccountCredential
import io.github.hakunm.deepseekharness.data.AccountCredentialStore
import io.github.hakunm.deepseekharness.data.AccountRepository
import io.github.hakunm.deepseekharness.data.AccountStore
import io.github.hakunm.deepseekharness.data.AccountUser
import io.github.hakunm.deepseekharness.ui.LocalSession
import io.github.hakunm.deepseekharness.ui.terminal.resolveTerminalWorkspaceRoot
import io.github.hakunm.deepseekharness.ui.terminal.runLocalSandboxCommand
import io.github.hakunm.deepseekharness.ui.terminal.tokenizeSandboxCommand
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class SecurityRemediationTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun ssrfHostGuardBlocksLoopbackLinkLocalAndAllowsPublicAndLan() {
        assertTrue(NetworkSafety.isBlockedSsrfHost("127.0.0.1"))
        assertTrue(NetworkSafety.isBlockedSsrfHost("127.10.20.30"))
        assertTrue(NetworkSafety.isBlockedSsrfHost("localhost"))
        assertTrue(NetworkSafety.isBlockedSsrfHost("sub.localhost"))
        assertTrue(NetworkSafety.isBlockedSsrfHost("0.0.0.0"))
        assertTrue(NetworkSafety.isBlockedSsrfHost("::1"))
        assertTrue(NetworkSafety.isBlockedSsrfHost("[::1]"))
        assertTrue(NetworkSafety.isBlockedSsrfHost("169.254.169.254"))
        assertTrue(NetworkSafety.isBlockedSsrfHost("fe80::1"))
        assertTrue(NetworkSafety.isBlockedSsrfHost("metadata.google.internal"))

        assertFalse(NetworkSafety.isBlockedSsrfHost("api.deepseek.com"))
        assertFalse(NetworkSafety.isBlockedSsrfHost("192.168.1.50"))
        assertFalse(NetworkSafety.isBlockedSsrfHost("10.0.0.8"))
    }

    @Test
    fun httpGetToolBlocksLoopbackAndMetadataUrls() = runBlocking {
        val registry = LocalToolRegistry(tmp.newFolder("ws"))
        val httpGet = registry.find("http_get")!!
        for (blocked in listOf("http://127.0.0.1:8080/secret", "http://localhost/admin", "http://169.254.169.254/latest/meta-data/")) {
            val failed = runCatching { httpGet.execute("""{"url":"$blocked"}""") }.exceptionOrNull()
            assertNotNull("Expected SSRF rejection for $blocked", failed)
        }
    }

    @Test
    fun readBoundedBytesRejectsOversizedPayload() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("A".repeat(4096)))
            server.start()
            val client = OkHttpClient.Builder().followRedirects(false).build()
            val req = Request.Builder().url(server.url("/big")).get().build()
            client.newCall(req).execute().use { resp ->
                val truncated = NetworkSafety.readBoundedBytes(resp, maxBytes = 1024, failOnExceed = false)
                assertEquals(1024, truncated.size)
            }
            server.enqueue(MockResponse().setBody("B".repeat(4096)))
            client.newCall(req).execute().use { resp ->
                val err = runCatching { NetworkSafety.readBoundedBytes(resp, maxBytes = 1024, failOnExceed = true) }.exceptionOrNull()
                assertNotNull(err)
            }
        }
    }

    @Test
    fun localToolRegistryBlocksDanglingSymlinkEscapeAndExternalDirSearch() = runBlocking {
        val sandbox = tmp.newFolder("sandbox")
        val outside = tmp.newFolder("outside")
        val secret = File(outside, "secret.txt").apply { writeText("TOP_SECRET_TOKEN_XYZ") }
        val nonExistentOutside = File(outside, "pwned.txt")

        // Dangling symlink pointing outside sandbox
        val danglingLink = File(sandbox, "escape.txt").toPath()
        Files.createSymbolicLink(danglingLink, nonExistentOutside.toPath())

        // Directory symlink pointing outside sandbox
        val dirLink = File(sandbox, "ext_dir").toPath()
        Files.createSymbolicLink(dirLink, outside.toPath())

        val registry = LocalToolRegistry(sandbox)
        val writeErr = runCatching {
            registry.find("write_file")!!.execute("""{"path":"escape.txt","content":"hacked"}""")
        }.exceptionOrNull()
        assertNotNull("Write through dangling symlink must be rejected", writeErr)
        assertFalse("Outside file must never be created", nonExistentOutside.exists())

        val searchOut = registry.find("search_files")!!.execute("""{"query":"TOP_SECRET"}""")
        assertEquals("""No matches for "TOP_SECRET"""", searchOut)
        assertFalse("SearchFilesTool must not leak symlinked external files: $searchOut", searchOut.contains("TOP_SECRET_TOKEN_XYZ"))
        assertTrue(secret.exists())
    }

    @Test
    fun sandboxTerminalRejectsTraversalAndArbitraryShellCommands() {
        val filesDir = tmp.newFolder("app_files")
        val resolvedBad = resolveTerminalWorkspaceRoot(filesDir, "../../etc")
        assertEquals(File(filesDir, "pocket").canonicalFile, resolvedBad)

        val ws = resolveTerminalWorkspaceRoot(filesDir, "proj1")
        assertEquals(File(File(filesDir, "pocket"), "proj1").canonicalFile, ws)

        assertEquals(listOf("cat", "my file.txt"), tokenizeSandboxCommand("""cat "my file.txt""""))

        val touchRes = runLocalSandboxCommand("""touch "hello world.txt"""", ws, ws)
        assertEquals(0, touchRes.exitCode)
        assertTrue(File(ws, "hello world.txt").isFile)

        val blockedShell = runLocalSandboxCommand("sh -c 'id'", ws, ws)
        assertEquals(127, blockedShell.exitCode)

        val escapedCat = runLocalSandboxCommand("cat ../../etc/passwd", ws, ws)
        assertNotEquals(0, escapedCat.exitCode)

        val envOut = runLocalSandboxCommand("env", ws, ws)
        assertTrue(envOut.stdout.contains("SHELL=dsh-sandbox"))
    }

    @Test
    fun conversationDiskStoreAvoidsFilenameCollisionAndPreservesTombstonesOnIndexCorruption() {
        val dir = tmp.newFolder("conv_store")
        val store = ConversationDiskStore(dir)

        val f1 = store.conversationFile("team/alpha")
        val f2 = store.conversationFile("team:alpha")
        assertNotEquals("Distinct IDs with special chars must not collide", f1.name, f2.name)

        val s1 = LocalSession(id = "team/alpha", title = "One", model = "m", messages = listOf(LocalMessage("user", "hello 1")), updatedAt = 100L)
        val s2 = LocalSession(id = "team:alpha", title = "Two", model = "m", messages = listOf(LocalMessage("user", "hello 2")), updatedAt = 200L)
        assertTrue(store.saveConversationSync(s1, listOf(s1.id)))
        assertTrue(store.saveConversationSync(s2, listOf(s2.id, s1.id)))

        assertEquals("hello 1", store.loadConversation("team/alpha")?.messages?.first()?.content)
        assertEquals("hello 2", store.loadConversation("team:alpha")?.messages?.first()?.content)

        // Delete s1, then simulate a leftover file + corrupted index.json
        assertTrue(store.deleteConversationSync("team/alpha"))
        SafeFileImporter.writeBytesAtomically(f1, """{"id":"team/alpha","title":"Zombie","model":"m","messages":[]}""".toByteArray())
        File(dir, "index.json").writeText("{corrupted-json!!!")

        val freshStore = ConversationDiskStore(dir)
        val startup = freshStore.loadForStartup(null)
        assertTrue("Deleted session must not resurrect on index corruption", startup.sessions.none { it.id == "team/alpha" })
        assertTrue("Non-deleted session must survive", startup.sessions.any { it.id == "team:alpha" })
    }

    @Test
    fun staleV1ForbiddenDoesNotWipeRotatedV2Credential() = runBlocking {
        MockWebServer().use { server ->
            val credV1 = AccountCredential(
                serverUrl = "http://placeholder",
                accessToken = "token-v1",
                refreshToken = "refresh-v1",
                userId = "u1",
                username = "alice",
                deviceId = "d1",
                user = AccountUser(
                    id = "u1",
                    username = "alice",
                    email = "alice@example.com",
                    nickname = "Alice",
                    bio = "",
                    createdAt = 1L,
                    updatedAt = 1L,
                ),
            )
            var stored: AccountCredential? = null
            var seenAuthHeader: String? = null
            server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
                override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): MockResponse {
                    seenAuthHeader = request.getHeader("Authorization")
                    // While the V1 request is in flight at the server, another coroutine rotates to V2.
                    stored = stored?.copy(accessToken = "token-v2", refreshToken = "refresh-v2")
                    AccountStore.tokenVersion.incrementAndGet()
                    return MockResponse().setResponseCode(403).setBody("""{"error":"token_revoked"}""")
                }
            }
            server.start()
            val serverUrl = server.url("/").toString().removeSuffix("/")
            stored = credV1.copy(serverUrl = serverUrl)

            val memStore = object : AccountCredentialStore {
                override fun load(): AccountCredential? = stored
                override fun save(credential: AccountCredential) { stored = credential }
                override fun clear() { stored = null }
                override fun installationId(): String = "inst-1"
            }

            AccountStore.authGeneration.incrementAndGet()
            AccountStore.markAuthenticated(stored!!)
            val raceRepo = AccountRepository(AccountClient(), memStore, serverUrl)
            val err = runCatching { raceRepo.overview() }.exceptionOrNull()
            assertNotNull(err)
            assertEquals("Bearer token-v1", seenAuthHeader)
            assertEquals("Rotated V2 credential must NOT be wiped by stale V1 403", "token-v2", stored?.accessToken)
        }
    }

    @Test
    fun safeRedirectBlocksHopToLoopback() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "http://127.0.0.1:8080/internal"))
            server.start()
            // Directly test URL validation on redirect target
            val err = runCatching { NetworkSafety.validateSafeHttpUrl("http://127.0.0.1:8080/internal") }.exceptionOrNull()
            assertNotNull(err)
            val httpsErr = runCatching { NetworkSafety.validateSafeHttpUrl("http://example.com/a.apk", requireHttps = true) }.exceptionOrNull()
            assertNotNull(httpsErr)
        }
    }
}
