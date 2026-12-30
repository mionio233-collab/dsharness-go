package io.github.hakunm.deepseekharness.data

import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.Assert.*
import org.junit.Test

class MobileGatewayTest {
    private val token = "A".repeat(43)
    private val csrf = "B".repeat(43)
    private val deviceToken = "C".repeat(43)

    private class GatewayFixture(host: String = "127.0.0.1") : AutoCloseable {
        val ca = HeldCertificate.Builder().certificateAuthority(1).commonName("Test CA").build()
        val leaf = HeldCertificate.Builder().commonName(host).addSubjectAlternativeName(host).apply {
            if (host == "127.0.0.1") addSubjectAlternativeName("localhost")
        }.signedBy(ca).build()
        val encoded = Base64.getEncoder().encodeToString(ca.certificate.encoded)
        val instance = MessageDigest.getInstance("SHA-256").digest(ca.certificate.encoded).joinToString("") { "%02x".format(it.toInt() and 255) }
        val server = MockWebServer().apply {
            useHttps(HandshakeCertificates.Builder().heldCertificate(leaf, ca.certificate).build().sslSocketFactory(), false)
            start()
        }
        val origin = server.url("/").toString().removeSuffix("/")
        override fun close() { server.shutdown() }
    }

    private fun response(instance: String, device: String = "test-device", pairing: Boolean = true, expires: Long = System.currentTimeMillis() + 600_000): MockResponse {
        val fields = mutableMapOf(
            "instanceId" to JsonPrimitive(instance), "deviceId" to JsonPrimitive(device),
            "sessionToken" to JsonPrimitive(token), "csrfToken" to JsonPrimitive(csrf), "sessionExpiresAt" to JsonPrimitive(expires),
        )
        if (pairing) {
            fields["deviceToken"] = JsonPrimitive(deviceToken)
            fields["deviceExpiresAt"] = JsonPrimitive(System.currentTimeMillis() + 3_600_000)
        }
        return MockResponse().setHeader("Content-Type", "application/json").setBody(JsonObject(fields).toString())
    }

    private fun discovery(fixture: GatewayFixture) = MockResponse().setBody("""{"instanceId":"${fixture.instance}","origin":"${fixture.origin}"}""")

    private fun pair(fixture: GatewayFixture): MobileGateway {
        fixture.server.enqueue(discovery(fixture))
        fixture.server.enqueue(response(fixture.instance))
        val gateway = MobileGateway.pair(MobilePairing(fixture.origin, fixture.instance, token, fixture.encoded), "Test Android")
        val probe = fixture.server.takeRequest(3, TimeUnit.SECONDS)!!
        assertEquals("/mobile-access/discovery", probe.path)
        assertNull(probe.getHeader("Cookie"))
        return gateway
    }

    @Test fun legacyPrivateGatewayWithExplicitNullOrEmptyCaStillRequiresCa() {
        val instance = "a".repeat(64)
        val withNull = """{"origin":"https://192.168.1.10:8443","instanceId":"$instance","token":"$token","ca":null}"""
        val withEmpty = """{"origin":"https://10.0.0.2:8443","instanceId":"$instance","token":"$token","ca":""}"""
        val parsedNull = MobilePairing.parse(withNull)
        val parsedEmpty = MobilePairing.parse(withEmpty)
        assertTrue(parsedNull.requiresCa)
        assertNull(parsedNull.ca)
        assertTrue(parsedEmpty.requiresCa)
        assertNull(parsedEmpty.ca)
    }

    @Test fun officialInstanceAndTokenLinksAreAccepted() {
        val instance = "a".repeat(64)
        val parsed = MobilePairing.parse("https://example.test:8443/mobile-access/pair#instance=$instance&token=$token")
        assertEquals("https://example.test:8443", parsed.origin)
        assertEquals(instance, parsed.instanceId)
        assertEquals(token, parsed.token)
        assertFalse(parsed.requiresCa)
    }

    @Test fun rawKeysAcceptAnExplicitOriginAndKeepPrivateTrustRequired() {
        val instance = "a".repeat(64)
        val key = "dsh1.$instance.$token"
        assertTrue(MobilePairing.needsOrigin(key))
        assertThrows(IllegalArgumentException::class.java) { MobilePairing.parse(key) }
        assertTrue(MobilePairing.parse(key, "https://192.168.1.20:3443").requiresCa)
        assertFalse(MobilePairing.parse(key, "https://gateway.example").requiresCa)
        assertTrue(MobilePairing.parse("dsh2.$instance.$token", "https://gateway.example").requiresCa)
        assertThrows(IllegalArgumentException::class.java) { MobilePairing.parse(key, "http://192.168.1.20:3443") }
    }

    @Test fun publicKeysDoNotBootstrapPrivateCaAndIpv6LinksKeepBrackets() {
        val instance = "a".repeat(64)
        val payload = """{"origin":"https://gateway.example","instanceId":"$instance","token":"$token","ca":null}"""
        assertFalse(MobilePairing.parse(payload).requiresCa)
        val link = "https://[fd00::1234]:3443/mobile-access/pair#instance=$instance&token=$token"
        assertEquals("https://[fd00::1234]:3443", MobilePairing.parse(link).origin)
        assertTrue(MobilePairing.parse(link).requiresCa)
        assertFalse(MobilePairing.parse("$link&trust=system").requiresCa)
        assertTrue(MobilePairing.parse("https://gateway.example/mobile-access/pair#instance=$instance&token=$token&trust=private-ca").requiresCa)
        assertThrows(IllegalArgumentException::class.java) { MobilePairing.parse(link.replace("https://", "http://")) }
        assertThrows(IllegalArgumentException::class.java) { MobilePairing.parse(link.replace("https://", "https://user:pass@")) }
    }

    @Test fun incompatibleDesktopCapabilityDoesNotConsumeTheKey() {
        GatewayFixture().use { f ->
            f.server.enqueue(MockResponse().setBody("""{"instanceId":"${f.instance}","origin":"${f.origin}","nativeApi":null}"""))
            assertThrows(IllegalArgumentException::class.java) {
                MobileGateway.pair(MobilePairing(f.origin, f.instance, token, f.encoded), "Test")
            }
            assertEquals(1, f.server.requestCount)
            assertEquals("/mobile-access/discovery", f.server.takeRequest().path)
        }
    }

    @Test fun readRenewsOnceAfterUnauthorizedAndPreservesBusinessErrors() {
        GatewayFixture().use { f ->
            val gateway = pair(f)
            f.server.takeRequest()
            f.server.enqueue(MockResponse().setResponseCode(401).setBody("""{"error":"authentication_failed"}"""))
            f.server.enqueue(response(f.instance, pairing = false))
            f.server.enqueue(MockResponse().setBody("""{"ok":true,"version":"v1"}"""))
            val client = DshClient(gateway.endpoint, http = gateway.http, mobile = gateway)
            assertTrue(client.health().ok)
            assertEquals("/mobile-access/native/api/v1/healthz", f.server.takeRequest().path)
            assertEquals("/mobile-access/auth/native-renew", f.server.takeRequest().path)
            assertEquals("/mobile-access/native/api/v1/healthz", f.server.takeRequest().path)
            f.server.enqueue(MockResponse().setResponseCode(409).setBody("""{"error":{"code":"FILE_CONFLICT","message":"File changed on desktop"}}"""))
            val failure = assertThrows(DshApiException::class.java) { client.writeFile("root", "file.txt", byteArrayOf(1), "old-etag") }
            assertEquals("FILE_CONFLICT", failure.code)
            assertEquals("File changed on desktop", failure.message)
            assertEquals(6, f.server.requestCount)
        }
    }

    @Test fun serverSessionExpiryClosesAndReconnectsWithRenewedCredentials() {
        GatewayFixture().use { f ->
            val gateway = pair(f)
            f.server.takeRequest()
            val reopened = CountDownLatch(1)
            f.server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: okhttp3.Response) { webSocket.close(4001, "session expired") }
                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(code, null) }
            }))
            f.server.enqueue(response(f.instance, pairing = false))
            f.server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: okhttp3.Response) { reopened.countDown() }
            }))
            val subscription = DshClient(gateway.endpoint, http = gateway.http, mobile = gateway).events({}, {})
            try {
                assertTrue(reopened.await(8, TimeUnit.SECONDS))
                assertEquals("/mobile-access/native/api/v1/events", f.server.takeRequest(2, TimeUnit.SECONDS)!!.path)
                assertEquals("/mobile-access/auth/native-renew", f.server.takeRequest(2, TimeUnit.SECONDS)!!.path)
                assertEquals("/mobile-access/native/api/v1/events", f.server.takeRequest(2, TimeUnit.SECONDS)!!.path)
            } finally { subscription.close() }
        }
    }

    @Test fun officialDshKeysAndTokenLinksAreAccepted() {
        val instance = "a".repeat(64)
        val official = "dsh2.$instance.$token"
        assertEquals(token, MobilePairing.parse("https://example.test:8443/mobile-access/pair#token=$official").token)
        assertTrue(MobilePairing.parse("https://example.test:8443/mobile-access/pair#token=$official").requiresCa)
        assertThrows(IllegalArgumentException::class.java) { MobilePairing.parse("https://example.test:8443/mobile-access/pair#token=dsh2.$instance.BAD") }
    }

    @Test fun fullKeyAndLinkPreserveCaseAndBindOrigin() {
        val payload = """{"origin":"https://example.test:8443","instanceId":"${"a".repeat(64)}","token":"$token"}"""
        val key = "dsh-mobile:" + Base64.getUrlEncoder().withoutPadding().encodeToString(payload.toByteArray())
        assertEquals(token, MobilePairing.parse(key).token)
        assertEquals("https://example.test:8443", MobilePairing.parse("https://example.test:8443/mobile-access/pair#key=$key").origin)
        assertThrows(IllegalArgumentException::class.java) { MobilePairing.parse("https://other.test/mobile-access/pair#key=$key") }
        assertThrows(IllegalArgumentException::class.java) { MobilePairing.parse(payload.replace("https://", "http://")) }
        assertThrows(IllegalArgumentException::class.java) { MobilePairing.parse(payload.replace("example.test:8443", "user:pass@example.test:8443")) }
    }

    @Test fun exactOriginRejectsPortSchemeAndCredentialChanges() {
        assertTrue(sameOrigin("https://example.test", "https://example.test/api".toHttpUrl()))
        assertFalse(sameOrigin("https://example.test", "https://example.test:8443/api".toHttpUrl()))
        assertFalse(sameOrigin("https://example.test", "http://example.test/api".toHttpUrl()))
        assertFalse(sameOrigin("https://example.test", "https://example.test.evil/api".toHttpUrl()))
        assertFalse(sameOrigin("https://example.test", "https://x@example.test/api".toHttpUrl()))
    }

    @Test fun pairThenAuthenticatedHealthAndWriteCarryOnlySessionCredentials() {
        GatewayFixture().use { f ->
            val gateway = pair(f)
            val pairRequest = f.server.takeRequest(3, TimeUnit.SECONDS)!!
            assertEquals("/mobile-access/auth/native-pair", pairRequest.path)
            assertEquals(f.origin, pairRequest.getHeader("Origin"))
            assertNull(pairRequest.getHeader("Cookie"))
            f.server.enqueue(MockResponse().setBody("{}"))
            val request = gateway.authenticate(Request.Builder().url(gateway.endpoint + "/healthz")).build()
            gateway.http.newCall(request).execute().close()
            val health = f.server.takeRequest(3, TimeUnit.SECONDS)!!
            assertEquals("dsh_ma_session=$token", health.getHeader("Cookie"))
            assertNull(health.getHeader("Authorization"))
            assertNull(health.getHeader("x-dsh-mobile-csrf"))
            f.server.enqueue(MockResponse().setResponseCode(204))
            DshClient(gateway.endpoint, http = gateway.http, mobile = gateway).cancel("session")
            val write = f.server.takeRequest(3, TimeUnit.SECONDS)!!
            assertEquals(csrf, write.getHeader("x-dsh-mobile-csrf"))
            assertEquals(f.origin, write.getHeader("Origin"))
            assertFalse(write.body.readUtf8().contains(deviceToken))
        }
    }

    @Test fun restoreRenewsAndRejectsChangedDeviceIdentity() {
        GatewayFixture().use { f ->
            val paired = pair(f)
            f.server.takeRequest()
            val restored = MobileGateway.restore(paired.credential)
            f.server.enqueue(response(f.instance, pairing = false))
            restored.authenticate(Request.Builder().url(restored.endpoint))
            val renewal = f.server.takeRequest(3, TimeUnit.SECONDS)!!
            assertEquals("/mobile-access/auth/native-renew", renewal.path)
            assertEquals(f.origin, renewal.getHeader("Origin"))
            assertTrue(renewal.body.readUtf8().contains(deviceToken))
            restored.invalidateSession()
            f.server.enqueue(response(f.instance, device = "wrong-device", pairing = false))
            assertThrows(IllegalArgumentException::class.java) { restored.authenticate(Request.Builder().url(restored.endpoint)) }
        }
    }

    @Test fun redirectsAreNotFollowedAndFailedWritesAreNotReplayed() {
        GatewayFixture().use { f ->
            val gateway = pair(f)
            f.server.takeRequest()
            MockWebServer().use { destination ->
                destination.start()
                f.server.enqueue(MockResponse().setResponseCode(307).setHeader("Location", destination.url("/stolen")))
                assertThrows(DshApiException::class.java) { DshClient(gateway.endpoint, http = gateway.http, mobile = gateway).cancel("s") }
                assertEquals(0, destination.requestCount)
                assertEquals(3, f.server.requestCount)
            }
            f.server.enqueue(MockResponse().setResponseCode(500))
            assertThrows(DshApiException::class.java) { DshClient(gateway.endpoint, http = gateway.http, mobile = gateway).cancel("s") }
            assertEquals(4, f.server.requestCount)
            f.server.enqueue(MockResponse().setResponseCode(401))
            assertThrows(DshApiException::class.java) { DshClient(gateway.endpoint, http = gateway.http, mobile = gateway).decideApproval("s", "a", true) }
            assertEquals(5, f.server.requestCount)
            assertThrows(IllegalArgumentException::class.java) { gateway.authenticate(Request.Builder().url("https://other.test/")) }
        }
    }

    @Test fun wrongCaFingerprintHostnameAndUntrustedSystemCaFailClosed() {
        GatewayFixture("wrong.test").use { f ->
            assertThrows(IllegalArgumentException::class.java) { mobileHttp(f.origin, f.encoded, "0".repeat(64)) }
            f.server.enqueue(response(f.instance))
            assertThrows(javax.net.ssl.SSLPeerUnverifiedException::class.java) {
                MobileGateway.pair(MobilePairing(f.origin, f.instance, token, f.encoded), "Test")
            }
            f.server.enqueue(MockResponse().setBody("not-a-certificate"))
            assertThrows(java.security.cert.CertificateException::class.java) {
                MobileGateway.pair(MobilePairing(f.origin, f.instance, token, null), "Test")
            }
        }
    }

    @Test fun eventsHandshakeUsesCookieOriginAndNativePath() {
        GatewayFixture().use { f ->
            val gateway = pair(f)
            f.server.takeRequest()
            val open = CountDownLatch(1)
            f.server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: okhttp3.Response) { open.countDown() }
            }))
            val subscription = DshClient(gateway.endpoint, http = gateway.http, mobile = gateway).events({}, {})
            try {
                assertTrue(open.await(5, TimeUnit.SECONDS))
                val request = f.server.takeRequest(3, TimeUnit.SECONDS)!!
                assertEquals("/mobile-access/native/api/v1/events", request.path)
                assertEquals("dsh_ma_session=$token", request.getHeader("Cookie"))
                assertEquals(f.origin, request.getHeader("Origin"))
            } finally { subscription.close() }
        }
    }

    @Test fun sessionNearExpiryRenewsBeforeBusinessRequest() {
        GatewayFixture().use { f ->
            f.server.enqueue(discovery(f))
            f.server.enqueue(response(f.instance, expires = System.currentTimeMillis() + 10_000))
            val gateway = MobileGateway.pair(MobilePairing(f.origin, f.instance, token, f.encoded), "Test")
            f.server.takeRequest()
            f.server.takeRequest()
            f.server.enqueue(response(f.instance, pairing = false))
            f.server.enqueue(MockResponse().setResponseCode(204))
            DshClient(gateway.endpoint, http = gateway.http, mobile = gateway).cancel("s")
            assertEquals("/mobile-access/auth/native-renew", f.server.takeRequest(3, TimeUnit.SECONDS)!!.path)
            assertEquals("/mobile-access/native/api/v1/chat/runs/s/cancel", f.server.takeRequest(3, TimeUnit.SECONDS)!!.path)
            assertEquals(4, f.server.requestCount)
        }
    }

    @Test fun discoveryMismatchNeverSendsPairingToken() {
        GatewayFixture().use { f ->
            f.server.enqueue(MockResponse().setBody("""{"origin":"${f.origin}","instanceId":"wrong"}"""))
            assertThrows(IllegalArgumentException::class.java) {
                MobileGateway.pair(MobilePairing(f.origin, f.instance, token, f.encoded), "Test")
            }
            assertEquals(1, f.server.requestCount)
            assertEquals("GET", f.server.takeRequest().method)
        }
    }

    @Test fun expiredOrMismatchedSessionsAreRejected() {
        assertThrows(IllegalArgumentException::class.java) { MobileSession("a", "d", token, csrf, 1).validate("a", now = 2) }
        assertThrows(IllegalArgumentException::class.java) { MobileSession("other", "d", token, csrf, Long.MAX_VALUE).validate("a") }
        assertThrows(IllegalArgumentException::class.java) { MobileSession("a", "d", "bad;cookie", csrf, Long.MAX_VALUE).validate("a") }
    }

    @Test fun usedQrExplainsRegenerationAndDoesNotReplayPairing() {
        GatewayFixture().use { f ->
            f.server.enqueue(discovery(f))
            f.server.enqueue(MockResponse().setResponseCode(401).setBody("""{"error":"authentication_failed"}"""))
            val failure = assertThrows(java.io.IOException::class.java) {
                MobileGateway.pair(MobilePairing(f.origin, f.instance, token, f.encoded), "Test")
            }
            assertTrue(failure.message.orEmpty().contains("生成新二维码"))
            assertFalse(failure.message.orEmpty().contains(token))
            assertEquals(2, f.server.requestCount)
        }
    }

    @Test fun invalidDeviceNameNeverConsumesQr() {
        GatewayFixture().use { f ->
            assertThrows(IllegalArgumentException::class.java) {
                MobileGateway.pair(MobilePairing(f.origin, f.instance, token, f.encoded), "x".repeat(65))
            }
            assertEquals(0, f.server.requestCount)
        }
    }
}
