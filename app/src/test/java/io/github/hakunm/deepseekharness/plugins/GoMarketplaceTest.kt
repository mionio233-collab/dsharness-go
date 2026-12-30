package io.github.hakunm.deepseekharness.plugins

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GoMarketplaceTest {
    private val plugin = GoPlugin("test.cat", "Cat", author = "Tester", pet = GoPet())
    @Test fun keepsLastValidCatalogAndSeparatesSources() = runBlocking {
        val cert = HeldCertificate.Builder().addSubjectAlternativeName("localhost").addSubjectAlternativeName("127.0.0.1").build()
        val serverCert = HandshakeCertificates.Builder().heldCertificate(cert).build()
        val trust = HandshakeCertificates.Builder().addTrustedCertificate(cert.certificate).build()
        MockWebServer().use { server ->
            server.useHttps(serverCert.sslSocketFactory(), false); server.start()
            val client = GoMarketplace.defaultClient().newBuilder().sslSocketFactory(trust.sslSocketFactory(), trust.trustManager).build()
            val market = GoMarketplace(RuntimeEnvironment.getApplication(), client)
            val source = server.url("/catalog.json").toString()
            val entry = GoCatalogEntry(plugin.id, plugin.name, 1, plugin.author, url = server.url("/pet.json").toString(), sha256 = "a".repeat(64), categories = listOf("pet"))
            server.enqueue(MockResponse().setBody(GoPluginFormat.json.encodeToString(GoCatalog(plugins = listOf(entry)))))
            assertEquals(listOf(entry), market.catalog(source))
            server.enqueue(MockResponse().setBody("invalid json"))
            assertTrue(runCatching { market.catalog(source) }.isFailure)
            assertEquals(listOf(entry), market.cachedCatalog(source)?.entries)
            assertNull(market.cachedCatalog(server.url("/other.json").toString()))
            assertEquals(2, server.requestCount)
        }
    }
    @Test fun bundledCatalogueAndEveryPackagePassSameInstallerChecks() = runBlocking {
        val market = GoMarketplace(RuntimeEnvironment.getApplication())
        val entries = market.catalog("")
        assertEquals(10, entries.size)
        assertTrue(entries.any { it.id == "dsh.pet.deepy.whale" })
        assertTrue(entries.any { it.id == "dsh.pet.whale.girl" })
        assertTrue(entries.any { it.id == "go.official.liquid.aurora" && it.version == 2 })
        assertTrue(entries.any { it.id == "go.official.rice.thinking" })
        assertFalse(entries.any { it.id == "go.sample.cat" })
        assertFalse(entries.any { it.id == "go.sample.mist" || it.id == "go.sample.forest" })
        assertTrue(entries.any { it.id == "community.dsh.pet" })
        assertTrue(entries.any { it.id == "community.balance.whale" })
        assertTrue(entries.any { it.id == "community.wallpaper.engine" })
        assertTrue(entries.any { it.id == "community.deep.whale.maid" })
        assertTrue(entries.any { it.id == "community.deep.whale.orca" })
        assertTrue(entries.any { it.id == "community.beauticode" })
        entries.forEach { assertEquals(it.id, market.fetch(it, "").id) }
    }
    @Test fun sourceUrlsRejectHttpCredentialsAndFragments() {
        listOf("http://example.com/a", "https://user:password@example.com/a", "https://example.com/a#fragment", "file:///a").forEach {
            assertThrows(IllegalArgumentException::class.java) { GoMarketplace.validateUrl(it) }
        }
    }
    @Test fun verifiesRemoteHashIdentityAndRefusesRedirects() = runBlocking {
        val cert = HeldCertificate.Builder().addSubjectAlternativeName("localhost").addSubjectAlternativeName("127.0.0.1").build()
        val serverCert = HandshakeCertificates.Builder().heldCertificate(cert).build()
        val trust = HandshakeCertificates.Builder().addTrustedCertificate(cert.certificate).build()
        MockWebServer().use { server ->
            server.useHttps(serverCert.sslSocketFactory(), false); server.start()
            val client = GoMarketplace.defaultClient().newBuilder().sslSocketFactory(trust.sslSocketFactory(), trust.trustManager).build()
            val market = GoMarketplace(RuntimeEnvironment.getApplication(), client)
            val bytes = GoPluginFormat.encode(plugin).toByteArray()
            val entry = GoCatalogEntry(plugin.id, plugin.name, plugin.version, plugin.author, url = server.url("/cat.json").toString(), sha256 = GoPluginFormat.sha256(bytes))
            server.enqueue(MockResponse().setBody(bytes.toString(Charsets.UTF_8)))
            assertEquals(plugin, market.fetch(entry, "https://example.com/catalog.json"))
            server.enqueue(MockResponse().setBody(bytes.toString(Charsets.UTF_8) + " "))
            assertTrue(runCatching { market.fetch(entry, "remote") }.exceptionOrNull() is IllegalArgumentException)
            server.enqueue(MockResponse().setBody(bytes.toString(Charsets.UTF_8)))
            assertTrue(runCatching { market.fetch(entry.copy(id = "other.cat"), "remote") }.exceptionOrNull() is IllegalArgumentException)
            server.enqueue(MockResponse().setResponseCode(302).addHeader("Location", "http://example.com/cat.json"))
            assertTrue(runCatching { market.fetch(entry, "remote") }.isFailure)
            assertEquals(4, server.requestCount)
        }
    }
}
