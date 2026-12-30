package io.github.hakunm.deepseekharness.data

import io.github.hakunm.deepseekharness.automation.AutomationTask
import io.github.hakunm.deepseekharness.automation.automationToolAllowed
import io.github.hakunm.deepseekharness.local.LocalTaskScope
import io.github.hakunm.deepseekharness.ui.LocalPermission
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountAndDesktopSafetyTest {
    private class InMemoryAccountStore(initial: AccountCredential? = null) : AccountCredentialStore {
        @Volatile var cred: AccountCredential? = initial
        override fun load(): AccountCredential? = cred
        override fun save(credential: AccountCredential) { cred = credential }
        override fun clear() { cred = null }
        override fun installationId(): String = "test-install"
    }

    private fun userJson(nickname: String = "Alice") =
        """{"id":"u1","username":"alice","email":"a@example.com","nickname":"$nickname","bio":"hi","createdAt":1,"updatedAt":2,"emailVerified":true}"""

    private fun deviceJson() =
        """{"id":"d1","kind":"android","name":"Phone","platform":"android","createdAt":1,"lastSeenAt":2,"online":true}"""

    @Test
    fun round3P1SlowV1ProfileUpdateNeverRegressesRotatedV2Token() = runBlocking {
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val auth = request.getHeader("Authorization").orEmpty()
                return when {
                    request.path == "/api/v1/me" && request.method == "PATCH" -> {
                        // Slow V1 profile update finishes AFTER V2 refresh has already committed
                        Thread.sleep(250)
                        MockResponse().setResponseCode(200).setBody("""{"user":${userJson("Alice Updated")}}""")
                    }
                    request.path == "/api/v1/me" && request.method == "GET" -> {
                        if (auth == "Bearer access-v1") {
                            MockResponse().setResponseCode(401).setBody("""{"error":"token_expired"}""")
                        } else {
                            MockResponse().setResponseCode(200).setBody("""{"user":${userJson("Alice Updated")}}""")
                        }
                    }
                    request.path == "/api/v1/auth/refresh" -> {
                        MockResponse().setResponseCode(200).setBody(
                            """{"user":${userJson("Alice")},"accessToken":"access-v2","refreshToken":"refresh-v2","device":${deviceJson()}}""",
                        )
                    }
                    request.path == "/api/v1/devices" -> {
                        if (auth == "Bearer access-v1") {
                            MockResponse().setResponseCode(401).setBody("""{"error":"token_expired"}""")
                        } else {
                            MockResponse().setResponseCode(200).setBody("""{"devices":[${deviceJson()}]}""")
                        }
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        try {
            val baseUrl = server.url("/").toString().trimEnd('/')
            val initial = AccountCredential(baseUrl, "access-v1", "refresh-v1", "u1", "alice", "d1")
            val store = InMemoryAccountStore(initial)
            AccountStore.markAuthenticated(initial)
            val repo = AccountRepository(AccountClient(), store, baseUrl)

            val slowProfile = async { repo.updateProfile("a@example.com", "Alice Updated", "hi") }
            delay(50)
            val devices = async { repo.remoteComputers() }
            devices.await()
            slowProfile.await()

            val persisted = store.load()
            assertNotNull(persisted)
            assertEquals("access-v2", persisted!!.accessToken)
            assertEquals("refresh-v2", persisted.refreshToken)
            assertEquals("Alice Updated", persisted.user?.nickname)
        } finally {
            server.shutdown()
            AccountStore.markSignedOut()
        }
    }

    @Test
    fun postRefresh401ExpiresAccountStateAndPreservesDisplayHint() = runBlocking {
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/api/v1/auth/refresh" -> MockResponse().setResponseCode(200).setBody(
                    """{"user":${userJson("Alice")},"accessToken":"access-v2","refreshToken":"refresh-v2","device":${deviceJson()}}""",
                )
                else -> MockResponse().setResponseCode(401).setBody("""{"error":"session_revoked"}""")
            }
        }
        server.start()
        try {
            val baseUrl = server.url("/").toString().trimEnd('/')
            val initial = AccountCredential(baseUrl, "access-v1", "refresh-v1", "u1", "alice", "d1")
            val store = InMemoryAccountStore(initial)
            AccountStore.markAuthenticated(initial)
            val repo = AccountRepository(AccountClient(), store, baseUrl)

            val verified = repo.verifySession()
            assertFalse(verified)
            assertNull("Expired credential must be cleared from store", store.load())
            assertEquals(AccountAuthState.ExpiredReauthRequired, AccountStore.authState.value)
            assertEquals("alice", AccountStore.expiredHint.value?.username)
            assertFalse(AccountStore.hasUsableSession)
        } finally {
            server.shutdown()
            AccountStore.markSignedOut()
        }
    }

    @Test
    fun liveChatStateDropsOlderTurnDeltasWithoutClobberingNewerStream() {
        val newer = LiveChatState("s1", turn = 2, step = 1)
            .append(ChatDelta("s1", turn = 2, step = 1, index = 0, kind = ChatItemKind.ASSISTANT, text = "Hello World"))
        val afterOldTurn = newer.append(ChatDelta("s1", turn = 1, step = 5, index = 0, kind = ChatItemKind.ASSISTANT, text = "Stale"))
        val afterOldStep = afterOldTurn.append(ChatDelta("s1", turn = 2, step = 0, index = 0, kind = ChatItemKind.ASSISTANT, text = "OlderStep"))
        assertEquals(newer, afterOldTurn)
        assertEquals(newer, afterOldStep)
        assertEquals("Hello World", afterOldStep.blocks.single().text)
    }

    @Test
    fun automationReadOnlyBlocksImageGenerationTool() {
        val readOnlyTask = AutomationTask(
            title = "Daily digest",
            prompt = "Summarize",
            providerId = "p1",
            model = "m1",
            permission = LocalPermission.Full.name,
            allowWrite = false,
            allowImageGeneration = true,
        )
        assertFalse(automationToolAllowed(readOnlyTask, LocalTaskScope.imageTool, LocalPermission.Full))
        assertTrue(automationToolAllowed(readOnlyTask.copy(allowWrite = true), LocalTaskScope.imageTool, LocalPermission.Full))
    }
}
