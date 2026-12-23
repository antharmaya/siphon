package com.antharmaya.siphon.engine

import com.antharmaya.siphon.model.SniffedMedia
import java.io.File
import java.net.InetAddress
import okhttp3.Dns
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** The same promise as the engine's tests/test_plain_files.py: no redirect may lead further inside. */
class NetGuardTest {
    /** public.example and cdn.example are served by the test server but count as public addresses. */
    private val public = setOf("public.example", "cdn.example")
    private val guard = NetGuard { h -> listOf(InetAddress.getByName(if (h in public) "93.184.215.14" else h)) }
    private val dns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> =
            listOf(InetAddress.getByName(if (hostname in public) "127.0.0.1" else hostname))
    }
    private val http = OkHttpClient.Builder().dns(dns).proxy(java.net.Proxy.NO_PROXY).build().guarded(guard)

    private fun serve(block: (TestHttpServer, String) -> Unit) = TestHttpServer(ByteArray(0)).use { srv ->
        srv.handle("/inward") { TestHttpServer.Reply(302, headers = mapOf("Location" to srv.url("/secret"))) }
        srv.handle("/secret") { TestHttpServer.Reply(200, "router page", mapOf("Content-Type" to "text/plain")) }
        srv.handle("/abs") {
            TestHttpServer.Reply(200, "<meta name=\"citation_pdf_url\" content=\"${srv.url("/secret")}\">", mapOf("Content-Type" to "text/html"))
        }
        block(srv, srv.base.substringAfterLast(':'))
    }

    @Test
    fun aRedirectInwardIsRefusedBeforeItIsRequested() = serve { srv, port ->
        val link = "http://public.example:$port/inward"
        assertThrows(LocalNetworkRefused::class.java) { DirectProber.probe(http, link, emptyMap()) }
        val part = File.createTempFile("siphon", ".part")
        val e = assertThrows(LocalNetworkRefused::class.java) { SegmentedDownloader(http).download(link, part) }
        assertTrue(e.message, e.message!!.contains("more local network"))
        assertEquals("the first hop is made, the second never is", setOf("/inward"), srv.hits.map { it.path }.toSet())
        assertEquals(0L, part.length())
        part.delete()
    }

    @Test
    fun aPageCantNameAnInwardDocument() = serve { srv, port ->
        val page = "http://public.example:$port/abs"
        val doc = DocumentFinder(http).discover(page) { u, h -> DirectProber.probe(http, u, h, Asked(page)) }
        assertNull(doc)
        assertFalse(srv.hits.any { it.path == "/secret" })
    }

    /** The browser's list of what a page plays reads playlists and sizes on its own, before anyone presses anything. */
    private fun captured(url: String, kind: String) =
        SniffedMedia(url, kind, "", null, mapOf("Referer" to "http://public.example/watch", "Cookie" to "sid=secret"))

    @Test
    fun theBrowsersListFollowsNothingInward() = serve { srv, port ->
        srv.handle("/master") { TestHttpServer.Reply(200, "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1,RESOLUTION=640x360\n${srv.url("/secret")}\n") }
        CaptureInspector.inspect(captured("http://public.example:$port/inward", "hls"), http)
        CaptureInspector.inspect(captured("http://public.example:$port/inward", "video"), http)
        CaptureInspector.inspect(captured("http://public.example:$port/master", "hls"), http)
        CaptureInspector.inspect(captured(srv.url("/secret"), "hls"), http)
        assertEquals(setOf("/inward", "/master"), srv.hits.map { it.path }.toSet())
        assertTrue("without a client of its own to pass, it still checks", CaptureInspector.client.networkInterceptors.any { it is NetGuard })
    }

    @Test
    fun aPlaylistOnAnotherHostNeverGetsTheSignIn() = serve { srv, port ->
        srv.handle("/master") { TestHttpServer.Reply(200, "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1,RESOLUTION=640x360\nhttp://cdn.example:$port/v\n") }
        srv.handle("/v") { TestHttpServer.Reply(200, "#EXTM3U\n#EXTINF:6.0,\ns0.ts\n#EXT-X-ENDLIST\n") }
        val d = CaptureInspector.inspect(captured("http://public.example:$port/master", "hls"), http)
        assertEquals("sid=secret", srv.hits.first { it.path == "/master" }.headers["cookie"])
        assertNull(srv.hits.first { it.path == "/v" }.headers["cookie"])
        assertEquals(6.0, d.durationSec!!, 0.01)
    }

    @Test
    fun aLinkOnTheSameNetworkStillWorks() = serve { srv, _ ->
        assertNotNull(DirectProber.probe(http, srv.url("/inward"), emptyMap()))
    }

    @Test
    fun aSignInStaysOnItsOwnSite() = serve { srv, port ->
        srv.handle("/file") { TestHttpServer.Reply(302, headers = mapOf("Location" to "http://cdn.example:$port/asset")) }
        srv.handle("/asset") { TestHttpServer.Reply(200, "data", mapOf("Content-Type" to "application/zip")) }
        val link = "http://public.example:$port/file"
        DirectProber.probe(http, link, mapOf("Cookie" to "sid=mine"))
        val part = File.createTempFile("siphon", ".part")
        SegmentedDownloader(http).download(link, part, mapOf("Cookie" to "sid=mine"))
        part.delete()
        assertTrue(srv.hits.filter { it.path == "/file" }.all { it.headers["cookie"] == "sid=mine" })
        val asset = srv.hits.filter { it.path == "/asset" }
        assertTrue(asset.size >= 3)
        assertTrue("the redirect's host never sees it", asset.all { it.headers["cookie"] == null })
        // A link picked on a page belongs to its own host, not the page's: its sign-in is still sent.
        DirectProber.probe(http, "http://cdn.example:$port/asset", mapOf("Cookie" to "sid=cdn"), Asked("http://public.example:$port/", "http://cdn.example:$port/asset"))
        assertEquals("sid=cdn", srv.hits.last().headers["cookie"])
    }
}
