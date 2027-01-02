package io.github.hakunm.deepseekharness.local

import io.github.hakunm.deepseekharness.ui.LocalPermission
import io.github.hakunm.deepseekharness.voice.LivePlaceQueryDetector
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.EOFException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.nio.file.Files
import javax.net.ssl.SSLException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException

class Batch7ParityTest {

    @Test
    fun mapToolGatingBlocksCompanyResearchAndExplicitNegations() {
        assertFalse(LivePlaceQueryDetector.shouldEnablePlaceSearchTool("帮我调查一下厦门纸猴子这家公司背景"))
        assertFalse(LivePlaceQueryDetector.shouldEnablePlaceSearchTool("查一下某某公司的财报和官网"))
        assertFalse(LivePlaceQueryDetector.shouldEnablePlaceSearchTool("不要调用地图工具，只联网搜索星巴克财报"))
        assertFalse(LivePlaceQueryDetector.shouldEnablePlaceSearchTool("don't use map, web search only for Starbucks nearby"))
        assertTrue(LivePlaceQueryDetector.isMapToolExplicitlyDisallowed("请别调用地图，直接联网搜"))
        assertTrue(LivePlaceQueryDetector.isMapToolExplicitlyDisallowed("Please use web search only"))
        assertNull(LivePlaceQueryDetector.detect("不要地图，查一下附近火锅"))

        // Hard non-place coding/bug prompt with spatial word stays blocked
        assertFalse(LivePlaceQueryDetector.shouldEnablePlaceSearchTool("附近的代码报错 bug 怎么修"))

        // Genuine physical venue & navigation queries stay enabled
        assertTrue(LivePlaceQueryDetector.shouldEnablePlaceSearchTool("附近有什么好吃的火锅"))
        assertTrue(LivePlaceQueryDetector.shouldEnablePlaceSearchTool("上海陆家嘴附近咖啡馆"))
        assertTrue(LivePlaceQueryDetector.shouldEnablePlaceSearchTool("nearest pharmacy"))
        assertTrue(LivePlaceQueryDetector.shouldEnablePlaceSearchTool("帮我导航去鼓浪屿"))
    }

    @Test
    fun rssAndDuckDuckGoParsersExtractCleanSearchResults() {
        val rss = """
            <?xml version="1.0" encoding="utf-8"?>
            <rss version="2.0"><channel>
              <item>
                <title><![CDATA[<b>Paper Monkey</b> &amp; Co.]]></title>
                <link>https://example.com/company?a=1&amp;b=2</link>
                <description><![CDATA[<p>Founded in 2020 &quot;Xiamen&quot;.</p>]]></description>
              </item>
              <item>
                <title>Second Result</title>
                <link>https://example.com/2</link>
                <description>Plain snippet</description>
              </item>
            </channel></rss>
        """.trimIndent()
        val rssItems = WebSearchParser.parseRssItems(rss, limit = 1)
        assertEquals(1, rssItems.size)
        assertEquals("Paper Monkey & Co.", rssItems[0].title)
        assertEquals("https://example.com/company?a=1&b=2", rssItems[0].link)
        assertEquals("Founded in 2020 \"Xiamen\".", rssItems[0].snippet)

        val ddgHtml = """
            <html><body>
              <a class="result__a" href="//duckduckgo.com/l/?uddg=https%3A%2F%2Fexample.org%2Fdocs%3Fq%3D1&amp;rut=abc">Example <b>Docs</b></a>
              <a class="result__a" href="https://direct.example.org/">Direct Link</a>
            </body></html>
        """.trimIndent()
        val ddgItems = WebSearchParser.parseDuckDuckGoHtml(ddgHtml, limit = 5)
        assertEquals(2, ddgItems.size)
        assertEquals("Example Docs", ddgItems[0].title)
        assertEquals("https://example.org/docs?q=1", ddgItems[0].link)
        assertEquals("Direct Link", ddgItems[1].title)
        assertEquals("https://direct.example.org/", ddgItems[1].link)
    }

    @Test
    fun webSearchToolSupportsBingRssAndDdgFallbackAndHttpGetStripsHtml() = runBlocking {
        val server = MockWebServer()
        try {
            // 1. Bing RSS happy path
            server.enqueue(
                MockResponse().setBody(
                    """<rss><channel><item><title>DSHarness Go</title><link>https://github.com/mionio233-collab/dsharness-go</link><description>Mobile AI workspace</description></item></channel></rss>""",
                ),
            )
            // 2. Fallback: Bing 500 -> DDG HTML 200
            server.enqueue(MockResponse().setResponseCode(500))
            server.enqueue(
                MockResponse().setBody(
                    """<html><body><a class="result__a" href="//duckduckgo.com/l/?uddg=https%3A%2F%2Ffallback.test%2Fpage">Fallback Hit</a></body></html>""",
                ),
            )
            // 3. HttpGet HTML stripping
            server.enqueue(
                MockResponse().setBody(
                    """<!DOCTYPE html><html><head><style>body{color:red}</style><script>alert(1)</script></head><body><h1>Hello</h1><p>World &amp; Friends</p></body></html>""",
                ),
            )
            server.start()

            val tools = LocalToolRegistry(
                root = Files.createTempDirectory("batch7-web").toFile(),
                allowLoopbackHttp = true,
                webSearchBingEndpoints = listOf(server.url("/bing").toString()),
                webSearchDdgEndpoint = server.url("/ddg").toString(),
            )
            val webSearch = tools.find("web_search")!!

            val rssOut = webSearch.execute("""{"query":"dsharness go","count":3}""")
            assertTrue(rssOut, rssOut.contains("Web search results for \"dsharness go\""))
            assertTrue(rssOut, rssOut.contains("DSHarness Go"))
            assertTrue(rssOut, rssOut.contains("https://github.com/mionio233-collab/dsharness-go"))

            val ddgOut = webSearch.execute("""{"query":"fallback query"}""")
            assertTrue(ddgOut, ddgOut.contains("Fallback Hit"))
            assertTrue(ddgOut, ddgOut.contains("https://fallback.test/page"))

            val htmlOut = tools.find("http_get")!!.execute("""{"url":"${server.url("/page")}"}""")
            assertTrue(htmlOut, htmlOut.contains("HTTP 200"))
            assertTrue(htmlOut, htmlOut.contains("Hello"))
            assertTrue(htmlOut, htmlOut.contains("World & Friends"))
            assertFalse(htmlOut, htmlOut.contains("alert(1)"))
            assertFalse(htmlOut, htmlOut.contains("<h1>"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun restrictedModesBlockWebSearchButAllowPlaceQueries() {
        assertFalse(LocalPermission.ReadOnly.allows("http_get"))
        assertFalse(LocalPermission.ReadOnly.allows(LocalTaskScope.webSearchTool))
        assertFalse(LocalPermission.WorkspaceWrite.allows(LocalTaskScope.webSearchTool))
        assertTrue(LocalPermission.ReadOnly.allows(LocalTaskScope.placesTool))
        assertTrue(LocalPermission.Auto.allows(LocalTaskScope.webSearchTool))
        assertTrue(LocalPermission.Auto.allows(LocalTaskScope.placesTool))

        val smartDefault = LocalTaskScope.offered(LocalTaskMode.Smart, LocalPermission.Auto, true, false)
        assertTrue(LocalTaskScope.webSearchTool in smartDefault)
        assertFalse(LocalTaskScope.placesTool in smartDefault)

        val smartWithPlaces = LocalTaskScope.offered(
            LocalTaskMode.Smart, LocalPermission.Auto, true, false, placesReady = true,
        )
        assertTrue(LocalTaskScope.placesTool in smartWithPlaces)

        val smartReadOnly = LocalTaskScope.offered(
            LocalTaskMode.Smart, LocalPermission.ReadOnly, true, false, placesReady = true,
        )
        assertFalse(LocalTaskScope.webSearchTool in smartReadOnly)
        assertFalse(LocalTaskScope.webSearchTool in LocalTaskScope.offered(
            LocalTaskMode.Smart, LocalPermission.WorkspaceWrite, true, false, placesReady = true,
        ))
        assertTrue(LocalTaskScope.placesTool in smartReadOnly)
        assertTrue(LocalTaskScope.offered(LocalTaskMode.ChatOnly, LocalPermission.Full, true, true, placesReady = true).isEmpty())
    }

    @Test
    fun transientStreamDropClassifierDistinguishesDropsFromAuthAndTlsErrors() {
        assertTrue(isTransientStreamDrop(EOFException("Incomplete provider stream")))
        assertTrue(isTransientStreamDrop(SocketException("Connection reset")))
        assertTrue(isTransientStreamDrop(SocketTimeoutException("Read timed out")))
        assertTrue(isTransientStreamDrop(ConnectException("Network unreachable")))
        assertTrue(isTransientStreamDrop(UnknownHostException("Temporary DNS failure")))
        assertTrue(isTransientStreamDrop(InterruptedIOException("Stream aborted")))
        assertTrue(isTransientStreamDrop(SSLException("Read error: Connection reset by peer")))
        assertTrue(isTransientStreamDrop(LocalNetworkFailure("wrapped", SocketException("Software caused connection abort"))))

        assertFalse(isTransientStreamDrop(CancellationException("User cancelled")))
        assertFalse(isTransientStreamDrop(SSLHandshakeException("Cert expired")))
        assertFalse(isTransientStreamDrop(SSLPeerUnverifiedException("Hostname mismatch")))
        assertFalse(isTransientStreamDrop(LocalNetworkFailure("wrapped cert", SSLHandshakeException("Bad cert"))))
        assertFalse(isTransientStreamDrop(IllegalStateException("HTTP 401 Unauthorized")))
    }
}
