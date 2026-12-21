package com.antharmaya.siphon.engine

import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class XPostResolverTest {
    @Test
    fun statusId_acceptsXAndTwitterLinks() {
        assertEquals("1868290137574592669", XPostResolver.statusId("https://x.com/NASA/status/1868290137574592669?s=20"))
        assertEquals("1868290137574592669", XPostResolver.statusId("https://twitter.com/i/web/status/1868290137574592669"))
        assertEquals("1868290137574592669", XPostResolver.statusId("https://mobile.twitter.com/a_b/status/1868290137574592669/photo/1"))
        assertEquals("20", XPostResolver.statusId("https://x.com/jack/status/20"))
        assertNull(XPostResolver.statusId("https://x.com/NASA"))
        assertNull(XPostResolver.statusId("https://notx.com/a/status/1"))
        assertNull(XPostResolver.statusId("https://youtube.com/watch?v=x"))
    }

    @Test
    fun syndicationToken_matchesTheEmbedWidget() {
        // Expected values computed with Node: ((id / 1e15) * Math.PI).toString(36).replace(/(0+|\.)/g, "")
        assertEquals("6dq1a2xwd93", XPostResolver.syndicationToken("20"))
        assertEquals("bhi2ay3f28n", XPostResolver.syndicationToken("1"))
        assertEquals("2zqic77uqyk", XPostResolver.syndicationToken("1234567890123456789"))
        assertEquals("4j1emwz4ck1", XPostResolver.syndicationToken("1868290137574592669"))
        assertEquals("3uchycv2wqc", XPostResolver.syndicationToken("1585341984679469056"))
    }

    @Test
    fun jsRadixString_printsLikeV8() {
        assertEquals("2zq.ic77uqyk", XPostResolver.jsRadixString(1234567890123456789.0 / 1e15 * Math.PI, 36))
        assertEquals("ff", XPostResolver.jsRadixString(255.0, 16))
        assertEquals("0.1", XPostResolver.jsRadixString(0.5, 2))
    }

    @Test
    fun parse_returnsEveryPhotoAtOriginalSize() {
        val post = XPostResolver.parse("111", FOUR_PHOTOS)!!
        assertEquals(4, post.media.size)
        assertEquals("https://pbs.twimg.com/media/AAA?format=jpg&name=orig", post.media[0].url)
        assertEquals("someone_111_1.jpg", post.media[0].fileName)
        assertEquals("someone_111_4.png", post.media[3].fileName)
        assertEquals("image/png", post.media[3].mimeType)
        assertEquals("@someone 111", post.title)
    }

    @Test
    fun parse_picksHighestBitrateMp4AndKeepsMixedMedia() {
        val post = XPostResolver.parse("222", MIXED)!!
        assertEquals(listOf("photo", "video", "gif"), post.media.map { it.kind })
        assertEquals("https://video.twimg.com/hi.mp4", post.media[1].url)
        assertEquals(2_176_000L, post.media[1].bitrate)
        assertEquals("video/mp4", post.media[2].mimeType)
    }

    @Test
    fun parse_returnsNullForTombstonesAndTextOnlyPosts() {
        assertNull(XPostResolver.parse("1", """{"__typename":"TweetTombstone","tombstone":{}}"""))
        assertNull(XPostResolver.parse("1", """{"__typename":"Tweet","id_str":"1","text":"hi","user":{"screen_name":"a"}}"""))
        assertNull(XPostResolver.parse("1", "not json"))
        assertNull(XPostResolver.parse("1", "{}"))
    }

    @Test
    fun resolve_readsTheEndpointAndFallsBackOnErrors() {
        TestHttpServer(ByteArray(0)).use { srv ->
            srv.route("/tweet-result", 200, FOUR_PHOTOS)
            val ok = XPostResolver(OkHttpClient(), srv.url("/tweet-result")).resolve("https://x.com/someone/status/111")
            assertEquals(4, ok?.media?.size)
            assertNull(XPostResolver(OkHttpClient(), srv.url("/tweet-result")).resolve("https://example.com/video"))
            srv.route("/missing", 404, "")
            assertNull(XPostResolver(OkHttpClient(), srv.url("/missing")).resolve("https://x.com/someone/status/111"))
        }
    }

    companion object {
        private fun photo(id: String, ext: String = "jpg") =
            """{"type":"photo","media_url_https":"https://pbs.twimg.com/media/$id.$ext","original_info":{"width":1200,"height":800}}"""

        val FOUR_PHOTOS = """
            {"__typename":"Tweet","id_str":"111","text":"four","user":{"screen_name":"someone","name":"Some One"},
             "mediaDetails":[${photo("AAA")},${photo("BBB")},${photo("CCC")},${photo("DDD", "png")}]}
        """.trimIndent()

        val MIXED = """
            {"__typename":"Tweet","id_str":"222","user":{"screen_name":"mix"},
             "mediaDetails":[${photo("P1")},
              {"type":"video","video_info":{"variants":[
                {"content_type":"application/x-mpegURL","url":"https://video.twimg.com/pl.m3u8"},
                {"bitrate":632000,"content_type":"video/mp4","url":"https://video.twimg.com/lo.mp4"},
                {"bitrate":2176000,"content_type":"video/mp4","url":"https://video.twimg.com/hi.mp4"}]}},
              {"type":"animated_gif","video_info":{"variants":[{"bitrate":0,"content_type":"video/mp4","url":"https://video.twimg.com/g.mp4"}]}}]}
        """.trimIndent()
    }
}
