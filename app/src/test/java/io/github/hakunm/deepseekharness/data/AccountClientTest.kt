package io.github.hakunm.deepseekharness.data

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test

class AccountClientTest {
    @Test fun avatarUploadPersistsCommittedProfileWithoutFetchingDevices(): Unit = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val store = MemoryStore(credential(server.url("/accounts/").toString()))
            val repo = AccountRepository(AccountClient(), store)
            val avatarUser = user.replace("\"hasAvatar\":false", "\"hasAvatar\":true")
                .replace("\"avatarVersion\":\"\"", "\"avatarVersion\":\"new-avatar\"")
            server.enqueue(MockResponse().setBody("""{"user":$avatarUser}"""))
            // An unavailable devices endpoint must never mask the committed avatar.
            server.enqueue(MockResponse().setResponseCode(503))
            repo.uploadAvatar(byteArrayOf(1, 2, 3))
            assertTrue(store.value!!.user!!.hasAvatar)
            assertEquals("new-avatar", store.value!!.user!!.avatarVersion)
            assertTrue(AccountAvatarCache.current.value!!.matches(store.value))
            assertArrayEquals(byteArrayOf(1, 2, 3), AccountAvatarCache.current.value!!.bytes)
            assertFalse(AccountAvatarCache.current.value!!.matches(store.value!!.copy(userId = "another-account")))
            assertFalse(AccountAvatarCache.current.value!!.matches(store.value!!.copy(serverUrl = "https://other.example")))
            assertFalse(AccountAvatarCache.current.value!!.matches(store.value!!.copy(user = store.value!!.user!!.copy(avatarVersion = "older"))))
            val upload = server.takeRequest()
            assertEquals("PUT", upload.method)
            assertEquals("/accounts/api/v1/me/avatar", upload.path)
            assertEquals("Bearer expired-access", upload.getHeader("Authorization"))
            assertEquals("""{"data":"AQID"}""", upload.body.readUtf8())
            assertEquals(1, server.requestCount)
        }
    }

    @Test fun failedAvatarUploadKeepsLastConfirmedProfile(): Unit = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val old = AccountUser("u1", "tester", "test@example.com", "Test", "Bio", 1, 2, true, true, "old-avatar")
            val store = MemoryStore(credential(server.url("/").toString()).copy(user = old))
            server.enqueue(MockResponse().setResponseCode(400).setBody("""{"error":"avatar_invalid"}"""))
            try { AccountRepository(AccountClient(), store).uploadAvatar(byteArrayOf(1)); fail("Must report rejection") }
            catch (error: AccountHttpException) { assertEquals("avatar_invalid", error.errorCode) }
            assertEquals(old, store.value?.user)
        }
    }

    @Test fun avatarRemovalAlsoUsesTheMutationResponse(): Unit = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val store = MemoryStore(credential(server.url("/").toString()))
            server.enqueue(MockResponse().setBody("""{"user":$user}"""))
            AccountRepository(AccountClient(), store).removeAvatar()
            assertFalse(store.value!!.user!!.hasAvatar)
            assertNull(AccountAvatarCache.current.value)
            assertEquals("DELETE", server.takeRequest().method)
            assertEquals(1, server.requestCount)
        }
    }

    @Test fun remoteComputersRefreshesProfileAndPersistsAvatarVersion(): Unit = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val store = MemoryStore(credential(server.url("/").toString()))
            val repo = AccountRepository(AccountClient(), store)
            val remoteUser = user.replace("\"hasAvatar\":false", "\"hasAvatar\":true")
                .replace("\"avatarVersion\":\"\"", "\"avatarVersion\":\"remote-avatar\"")
            val remotePc = device.replace("\"kind\":\"android\"", "\"kind\":\"pc\"")
                .replace("\"platform\":\"android\"", "\"platform\":\"desktop\"")
            server.enqueue(MockResponse().setBody("""{"user":$remoteUser}"""))
            server.enqueue(MockResponse().setBody("""{"devices":[$remotePc]}"""))

            val computers = repo.remoteComputers()

            assertEquals(1, computers.size)
            assertEquals("pc", computers.single().kind)
            assertEquals("remote-avatar", store.value!!.user!!.avatarVersion)
            assertTrue(store.value!!.user!!.hasAvatar)
            assertEquals("/api/v1/me", server.takeRequest().path)
            assertEquals("/api/v1/devices", server.takeRequest().path)
        }
    }

    @Test fun avatarDownloadUsesTheSameOneMiBLimitAsUpload(): Unit = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val bytes = ByteArray(300_000) { 42 }
            server.enqueue(MockResponse().setBody(okio.Buffer().write(bytes)))
            val client = AccountClient()
            assertArrayEquals(bytes, client.avatar(credential(server.url("/").toString())))
            server.enqueue(MockResponse().setBody(okio.Buffer().write(ByteArray(1_048_577))))
            try { client.avatar(credential(server.url("/").toString())); fail("Must bound the response") }
            catch (error: AccountHttpException) { assertEquals("avatar_too_large", error.errorCode) }
        }
    }

    @Test fun successfulAvatarUploadSurvivesTheScreenClosing(): Unit = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val store = MemoryStore(credential(server.url("/").toString()))
            val repo = AccountRepository(AccountClient(), store)
            val avatarUser = user.replace("\"hasAvatar\":false", "\"hasAvatar\":true")
            server.enqueue(MockResponse().setBody("""{"user":$avatarUser}""")
                .setHeadersDelay(200, java.util.concurrent.TimeUnit.MILLISECONDS))
            val job = launch(Dispatchers.Default) { repo.uploadAvatar(byteArrayOf(1)) }
            assertNotNull(server.takeRequest(5, java.util.concurrent.TimeUnit.SECONDS))
            job.cancelAndJoin()
            assertTrue(store.value!!.user!!.hasAvatar)
        }
    }

    @Test fun qrParserRejectsAmbiguousAndUnsafePayloads() {
        val good = qrPayload(AccountClient.DEFAULT_SERVER)
        assertEquals(AccountClient.DEFAULT_SERVER, AccountLoginQr.parse(good).serverUrl)
        for (value in listOf(good + "&id=" + "a".repeat(32), good + "#fragment", good.replace("v=1", "v=2"),
            good.replace("token=" + "b".repeat(43), "token=short"), qrPayload("http://evil.example"),
            good.replace("account-login?", "account-login/path?"))) {
            assertTrue("Reject malformed QR", runCatching { AccountLoginQr.parse(value) }.isFailure)
        }
    }

    @Test fun qrApprovalUsesOnlyCurrentAccountServerAndRequiresThePreviewedAccount(): Unit = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val base = server.url("/").toString()
            val store = MemoryStore(credential(base))
            val repo = AccountRepository(AccountClient(), store)
            server.enqueue(MockResponse().setBody("""{"computerName":"My PC","confirmationCode":"123456","expiresAt":9999999999999}"""))
            val approval = repo.previewQrLogin(qrPayload(base))
            val preview = server.takeRequest()
            assertEquals("/api/v1/auth/qr/preview", preview.path)
            assertEquals("Bearer expired-access", preview.getHeader("Authorization"))
            assertFalse(preview.body.readUtf8().contains("refreshToken"))
            server.enqueue(MockResponse().setBody("""{"status":"approved"}"""))
            repo.confirmQrLogin(approval, true)
            assertEquals("/api/v1/auth/qr/confirm", server.takeRequest().path)
            store.value = credential(base).copy(userId = "other")
            try { repo.confirmQrLogin(approval, true); fail("Account switch must require another scan") }
            catch (failure: AccountHttpException) { assertEquals("qr_account_changed", failure.errorCode) }
            try { repo.previewQrLogin(qrPayload("https://foreign.example")); fail("Reject another account server") }
            catch (failure: AccountHttpException) { assertEquals("qr_server_mismatch", failure.errorCode) }
            assertEquals("Rejected requests must not send credentials", 2, server.requestCount)
        }
    }

    private fun qrPayload(server: String): String = "dsharness-go://account-login?v=1&id=${"a".repeat(32)}&token=${"b".repeat(43)}&server=${java.net.URLEncoder.encode(server, "UTF-8")}"

    private val user = """{"id":"u1","username":"tester","email":"test@example.com","nickname":"Test","bio":"Bio","createdAt":1,"updatedAt":2,"emailVerified":true,"hasAvatar":false,"avatarVersion":""}"""
    private val device = """{"id":"phone","kind":"android","name":"Phone","platform":"android","createdAt":1,"lastSeenAt":2}"""
    private val session get() = """{"user":$user,"device":$device,"accessToken":"fresh-access","refreshToken":"fresh-refresh"}"""

    @Test fun profileUsesPatchAndRegistrationIdentifiesAnAndroidDevice() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val client = AccountClient()
            val base = server.url("/accounts/").toString()
            server.enqueue(MockResponse().setBody(session))
            client.register(base, "tester", "test@example.com", "password1", "Test", "install", "verified-proof")
            val registration = server.takeRequest()
            assertEquals("/accounts/api/v1/auth/register", registration.path)
            val registrationBody = registration.body.readUtf8()
            assertTrue(registrationBody.contains("\"kind\":\"android\""))
            assertTrue(registrationBody.contains("\"proof\":\"verified-proof\""))
            server.enqueue(MockResponse().setBody("""{"user":$user}"""))
            client.updateProfile(credential(base), null, "Test", "Bio")
            val patch = server.takeRequest()
            assertEquals("PATCH", patch.method)
            assertEquals("Bearer expired-access", patch.getHeader("Authorization"))
            server.enqueue(MockResponse().setResponseCode(204))
            client.removeDevice(credential(base), "computer-id")
            assertEquals("DELETE", server.takeRequest().method)
        }
    }

    @Test fun automaticallyRotatesAndPersistsTokensBeforeRetrying(): Unit = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val store = MemoryStore(credential(server.url("/").toString()))
            val repo = AccountRepository(AccountClient(), store)
            server.enqueue(MockResponse().setResponseCode(401).setBody("""{"error":"authentication_required"}"""))
            server.enqueue(MockResponse().setBody(session))
            server.enqueue(MockResponse().setBody("""{"user":$user}"""))
            server.enqueue(MockResponse().setBody("""{"devices":[$device]}"""))
            val overview = repo.overview()
            assertEquals("fresh-refresh", store.value?.refreshToken)
            assertEquals("tester", overview.user.username)
            server.takeRequest()
            assertEquals("/api/v1/auth/refresh", server.takeRequest().path)
            assertEquals("Bearer fresh-access", server.takeRequest().getHeader("Authorization"))
            server.takeRequest()
        }
    }

    @Test fun transientFailureRetainsCredentialsAndRevocationClearsThem() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val store = MemoryStore(credential(server.url("/").toString()))
            val repo = AccountRepository(AccountClient(), store)
            server.enqueue(MockResponse().setResponseCode(503).setBody("""{"error":"unavailable"}"""))
            try { repo.overview(); fail("Expected unavailable") } catch (error: AccountHttpException) { assertEquals(503, error.status) }
            assertNotNull(store.value)
            server.enqueue(MockResponse().setResponseCode(401).setBody("""{"error":"authentication_required"}"""))
            server.enqueue(MockResponse().setResponseCode(401).setBody("""{"error":"refresh_expired"}"""))
            try { repo.overview(); fail("Expected expired refresh") } catch (error: AccountHttpException) { assertEquals(401, error.status) }
            assertNull(store.value)
        }
    }

    @Test fun rejectsCleartextRemoteAccountServers() {
        for (server in listOf("http://example.com", "https://user:password@example.com", "https://example.com/?key=1")) {
            assertTrue(runCatching { AccountClient.normalizeServerUrl(server) }.isFailure)
        }
        assertEquals(AccountClient.DEFAULT_SERVER, AccountClient.normalizeServerUrl("${AccountClient.DEFAULT_SERVER}/"))
    }

    @Test fun securityChangesClearCredentialsEvenWhenTheScreenIsClosed(): Unit = runBlocking {
        for (operation in listOf("password", "delete", "logout")) {
            MockWebServer().use { server ->
                server.start()
                val store = MemoryStore(credential(server.url("/").toString()))
                val repo = AccountRepository(AccountClient(), store)
                server.enqueue(MockResponse().setResponseCode(204).setHeadersDelay(200, java.util.concurrent.TimeUnit.MILLISECONDS))
                val job = launch(Dispatchers.Default) {
                    when (operation) {
                        "password" -> repo.changePassword("password1", "password2")
                        "delete" -> repo.deleteAccount("password1")
                        else -> repo.logout()
                    }
                }
                assertNotNull(server.takeRequest(5, java.util.concurrent.TimeUnit.SECONDS))
                job.cancelAndJoin()
                assertNull("$operation must not retain a revoked session", store.value)
            }
        }
    }

    private fun credential(base: String) = AccountCredential(base, "expired-access", "old-refresh", "u1", "tester", "phone")

    private class MemoryStore(var value: AccountCredential?) : AccountCredentialStore {
        override fun load() = value
        override fun save(credential: AccountCredential) { value = credential }
        override fun clear() { value = null }
        override fun installationId() = "test-install"
    }
}
