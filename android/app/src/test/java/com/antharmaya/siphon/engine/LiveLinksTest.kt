package com.antharmaya.siphon.engine

import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

/** Real public links, over the network: run with SIPHON_LIVE=1 when a site may have changed. */
class LiveLinksTest {
    private val http = OkHttpClient.Builder().addNetworkInterceptor(NetGuard()).build()

    @Before fun asked() = assumeTrue(System.getenv("SIPHON_LIVE") == "1")

    @Test fun anXPostGivesEveryPicture() {
        val post = XPostResolver(http).resolve("https://x.com/dhruvtwt_/status/2135068251780751520?s=19")!!
        println("LIVE x: ${post.title} -> ${post.media.map { it.fileName to it.width }}")
        assertEquals(6, post.media.size)
        post.media.forEach { m ->
            val p = DirectProber.probe(http, m.url, emptyMap())!!
            println("LIVE x file: ${p.filename} ${p.mimeType} ${p.contentLength}")
            assertTrue(p.isDirectDownload && p.mimeType.startsWith("image/"))
            assertTrue("the preview answers too", DirectProber.probe(http, m.preview!!, emptyMap())!!.mimeType.startsWith("image/"))
        }
    }

    @Test fun aPageWithoutAVideoOffersItsPicture() = listOf("https://www.pinterest.com/pin/99360735500167749/", "https://apod.nasa.gov/apod/ap231224.html").forEach { u ->
        val page = PagePeek().peek(u)
        println("LIVE page: $u -> ${page?.title} ${page?.images}")
        assertTrue("an embeddable card is not a video", EmbedFinder(http, java.io.File(System.getProperty("java.io.tmpdir")!!)).discover(u, videosOnly = true).isEmpty())
        assertTrue(DirectProber.probe(http, page!!.images.first(), mapOf("Referer" to u))!!.mimeType.startsWith("image/"))
    }
}
