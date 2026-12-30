package io.github.hakunm.deepseekharness.data

import java.net.Socket
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.junit.Assert.*
import org.junit.Test

class AccountRelayProxyTest {
    @Test fun tlsAndHttpRemainEndToEndAcrossTheAccountRelay() {
        val ca = HeldCertificate.Builder().certificateAuthority(0).commonName("Owned PC CA").build()
        val leaf = HeldCertificate.Builder().commonName("Owned PC").addSubjectAlternativeName("127.0.0.1").signedBy(ca).build()
        val serverTls = HandshakeCertificates.Builder().heldCertificate(leaf, ca.certificate).build()
        val clientTls = HandshakeCertificates.Builder().addTrustedCertificate(ca.certificate).build()
        val gateway = MockWebServer()
        gateway.useHttps(serverTls.sslSocketFactory(), false)
        gateway.enqueue(MockResponse().setBody("private PC response"))
        gateway.start()
        val relay = MockWebServer()
        var upstream: Socket? = null
        relay.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                val socket = Socket("127.0.0.1", gateway.port); upstream = socket
                webSocket.send("{\"type\":\"waiting\"}")
                webSocket.send("{\"type\":\"ready\"}")
                Thread {
                    try {
                        val buffer = ByteArray(16384)
                        while (true) { val count = socket.getInputStream().read(buffer); if (count < 0) break; webSocket.send(buffer.toByteString(0, count)) }
                    } catch (_: Exception) { }
                }.apply { isDaemon = true }.start()
            }
            override fun onMessage(webSocket: WebSocket, bytes: ByteString) { upstream!!.getOutputStream().write(bytes.toByteArray()) }
        }))
        relay.start()
        val server = relay.url("/").toString().trimEnd('/')
        val credential = AccountCredential(server, "account-bearer", "refresh", "owner", "tester", "phone")
        val proxy = AccountRelayProxy(AccountRelayTarget(server, "pc", "owner"), "https://127.0.0.1", { credential })
        val http = OkHttpClient.Builder().proxy(proxy.proxy).sslSocketFactory(clientTls.sslSocketFactory(), clientTls.trustManager).build()
        try {
            http.newCall(Request.Builder().url("https://127.0.0.1/private").header("Cookie", "device-secret").build()).execute().use {
                assertEquals("private PC response", it.body!!.string())
            }
            val relayRequest = relay.takeRequest(5, TimeUnit.SECONDS)!!
            assertEquals("/api/v1/relay/phone?pc=pc", relayRequest.path)
            assertEquals("Bearer account-bearer", relayRequest.getHeader("Authorization"))
            assertNull(relayRequest.getHeader("Cookie"))
            val pcRequest = gateway.takeRequest(5, TimeUnit.SECONDS)!!
            assertEquals("/private", pcRequest.path)
            assertEquals("device-secret", pcRequest.getHeader("Cookie"))
            assertNull(pcRequest.getHeader("Authorization"))
        } finally {
            http.connectionPool.evictAll(); proxy.close(); upstream?.close(); relay.close(); gateway.close()
        }
    }

    @Test fun changingAccountsCannotReuseASavedComputerRelay() {
        val relay = MockWebServer(); relay.start()
        val server = relay.url("/").toString().trimEnd('/')
        val proxy = AccountRelayProxy(AccountRelayTarget(server, "pc", "old-owner"), "https://127.0.0.1", {
            AccountCredential(server, "different-token", "refresh", "new-owner", "new-user", "phone")
        })
        val http = OkHttpClient.Builder().proxy(proxy.proxy).connectTimeout(2, TimeUnit.SECONDS).readTimeout(2, TimeUnit.SECONDS).build()
        try {
            assertThrows(java.io.IOException::class.java) { http.newCall(Request.Builder().url("https://127.0.0.1/private").build()).execute().close() }
            assertEquals(0, relay.requestCount)
        } finally { proxy.close(); relay.close() }
    }
}
