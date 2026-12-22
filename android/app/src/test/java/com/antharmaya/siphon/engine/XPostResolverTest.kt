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
    fun parse_returnsEveryPhotoAtOriginalSize() {
        val post = XPostResolver.parse("111", FOUR_PHOTOS)!!
        assertEquals(4, post.media.size)
        assertEquals("https://pbs.twimg.com/media/AAA?format=jpg&name=orig", post.media[0].url)
        assertEquals("someone_111_1.jpg", post.media[0].fileName)
        assertEquals("someone_111_4.png", post.media[3].fileName)
        assertEquals("image/png", post.media[3].mimeType)
        assertEquals("Four things worth seeing", post.title)
        assertEquals("https://pbs.twimg.com/media/AAA?format=jpg&name=medium", post.media[0].preview)
    }

    @Test
    fun parse_picksHighestBitrateMp4AndKeepsMixedMedia() {
        val post = XPostResolver.parse("222", MIXED)!!
        assertEquals(listOf("photo", "video", "gif"), post.media.map { it.kind })
        assertEquals("https://video.twimg.com/hi.mp4", post.media[1].url)
        assertEquals(2_176_000L, post.media[1].bitrate)
        assertEquals("video/mp4", post.media[2].mimeType)
        assertEquals(12.5, post.media[1].seconds!!, .001)
        assertEquals("Post by @mix", post.title)
    }

    @Test
    fun parse_returnsNullForTombstonesAndTextOnlyPosts() {
        assertNull(XPostResolver.parse("1", """{"data":{"tweetResult":{"result":{"__typename":"TweetTombstone","tombstone":{}}}}}"""))
        assertNull(XPostResolver.parse("1", """{"data":{"tweetResult":{"result":{"__typename":"Tweet","legacy":{"full_text":"hi"}}}}}"""))
        assertNull(XPostResolver.parse("1", "not json"))
        assertNull(XPostResolver.parse("1", "{}"))
    }

    @Test
    fun resolve_asksAsAGuestAndRenewsAWornOutToken() {
        TestHttpServer(ByteArray(0)).use { srv ->
            var given = 0
            srv.handle("/activate") { given++; TestHttpServer.Reply(200, """{"guest_token":"g$given"}""") }
            srv.handle("/post") { h -> if (h.headers.entries.any { it.key.equals("x-guest-token", true) && it.value == "g2" }) TestHttpServer.Reply(200, FOUR_PHOTOS) else TestHttpServer.Reply(403) }
            val x = XPostResolver(OkHttpClient(), srv.url("/post"), srv.url("/activate"))
            assertEquals(4, x.resolve("https://x.com/someone/status/111")?.media?.size)
            assertEquals("a token that works is kept", 4, x.resolve("https://x.com/someone/status/111")?.media?.size)
            assertEquals(2, given)
            assertNull(x.resolve("https://example.com/video"))
            srv.handle("/gone") { TestHttpServer.Reply(404) }
            assertNull(XPostResolver(OkHttpClient(), srv.url("/gone"), srv.url("/activate")).resolve("https://x.com/someone/status/111"))
        }
    }

    /** A post wrapped the way X does for "limited visibility". */
    @Test
    fun parse_unwrapsLimitedPosts() {
        val inner = FOUR_PHOTOS.substringAfter("\"result\":").removeSuffix("}}}")
        assertEquals(4, XPostResolver.parse("111", """{"data":{"tweetResult":{"result":{"__typename":"TweetWithVisibilityResults","tweet":$inner}}}}""")!!.media.size)
    }

    companion object {
        private fun photo(id: String, ext: String = "jpg") =
            """{"type":"photo","media_url_https":"https://pbs.twimg.com/media/$id.$ext","original_info":{"width":1200,"height":800}}"""

        private fun answer(user: String, text: String, media: String) =
            """{"data":{"tweetResult":{"result":{"__typename":"Tweet","core":{"user_results":{"result":{"legacy":{"screen_name":"$user"}}}},"legacy":{"full_text":"$text","extended_entities":{"media":[$media]}}}}}}"""

        val FOUR_PHOTOS = answer("someone", "Four things worth seeing https://t.co/abc", "${photo("AAA")},${photo("BBB")},${photo("CCC")},${photo("DDD", "png")}")

        val MIXED = answer("mix", "https://t.co/xyz", photo("P1") + """,
              {"type":"video","media_url_https":"https://pbs.twimg.com/v.jpg","video_info":{"duration_millis":12500,"variants":[
                {"content_type":"application/x-mpegURL","url":"https://video.twimg.com/pl.m3u8"},
                {"bitrate":632000,"content_type":"video/mp4","url":"https://video.twimg.com/lo.mp4"},
                {"bitrate":2176000,"content_type":"video/mp4","url":"https://video.twimg.com/hi.mp4"}]}},
              {"type":"animated_gif","video_info":{"variants":[{"bitrate":0,"content_type":"video/mp4","url":"https://video.twimg.com/g.mp4"}]}}""")
    }
}
