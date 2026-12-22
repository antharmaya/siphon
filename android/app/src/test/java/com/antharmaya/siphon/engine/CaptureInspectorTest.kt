package com.antharmaya.siphon.engine

import com.antharmaya.siphon.model.SniffedMedia
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CaptureInspectorTest {
    private val master = """
        #EXTM3U
        #EXT-X-STREAM-INF:BANDWIDTH=800000,RESOLUTION=640x360,CODECS="avc1.4d401e,mp4a.40.2"
        v360/index.m3u8
        #EXT-X-STREAM-INF:BANDWIDTH=2400000,AVERAGE-BANDWIDTH=2000000,RESOLUTION=1280x720,CODECS="avc1.64001f,mp4a.40.2"
        v720/index.m3u8
    """.trimIndent()

    private val mediaPlaylist = """
        #EXTM3U
        #EXT-X-TARGETDURATION:6
        #EXTINF:6.0,
        s0.ts
        #EXTINF:6.0,
        s1.ts
        #EXTINF:4.0,
        s2.ts
        #EXT-X-ENDLIST
    """.trimIndent()

    private fun media(url: String, kind: String) = SniffedMedia(url, kind, "video/mp4", "Clip", mapOf("Referer" to "https://page.test/"))

    @Test
    fun hlsMasterBecomesQualitiesWithSizes() {
        TestHttpServer(ByteArray(0)).use { srv ->
            srv.handle("/hls/master.m3u8") { TestHttpServer.Reply(200, master) }
            srv.handle("/hls/v") { TestHttpServer.Reply(200, mediaPlaylist) }
            val d = CaptureInspector.inspect(media(srv.url("/hls/master.m3u8"), "hls"))
            assertEquals(16.0, d.durationSec!!, 0.01)
            assertEquals(listOf("720p", "360p", "Audio only"), d.choices.map { it.label })
            val hd = d.choices[0]
            assertEquals(2_000_000L * 16 / 8, hd.sizeBytes) // average bandwidth × length
            assertEquals("H.264", hd.format)
            assertEquals("bv*[height<=720]+ba/b[height<=720]/b", hd.formatSelector)
            assertTrue(d.choices.last().audioOnly)
            // The page's Referer went with every manifest request.
            assertTrue(srv.hits.all { it.headers["referer"] == "https://page.test/" })
        }
    }

    @Test
    fun liveHlsHasNoLengthOrSize() {
        assertNull(CaptureInspector.hlsDuration(mediaPlaylist.replace("#EXT-X-ENDLIST", "")))
    }

    @Test
    fun dashRepresentationsBecomeQualities() {
        val mpd = """
            <MPD mediaPresentationDuration="PT1M30.5S">
              <Period>
                <AdaptationSet mimeType="video/mp4" codecs="avc1.640028">
                  <Representation id="1" bandwidth="3000000" width="1920" height="1080"/>
                  <Representation id="2" bandwidth="1000000" width="854" height="480"/>
                </AdaptationSet>
                <AdaptationSet mimeType="audio/mp4"><Representation id="a" bandwidth="128000"/></AdaptationSet>
              </Period>
            </MPD>
        """.trimIndent()
        TestHttpServer(ByteArray(0)).use { srv ->
            srv.handle("/m.mpd") { TestHttpServer.Reply(200, mpd) }
            val d = CaptureInspector.inspect(media(srv.url("/m.mpd"), "dash"))
            assertEquals(90.5, d.durationSec!!, 0.01)
            assertEquals(listOf("1080p", "480p", "Audio only"), d.choices.map { it.label })
            assertEquals(((3_000_000L + 128_000L) * 90.5 / 8).toLong(), d.choices[0].sizeBytes)
            assertEquals("DASH", d.format)
        }
    }

    @Test
    fun plainFileGetsItsSizeWithoutDownloadingIt() {
        TestHttpServer(ByteArray(123_456)).use { srv ->
            val d = CaptureInspector.inspect(media(srv.url("/videos/clip_720p.mp4?token=1"), "video"))
            assertEquals(123_456L, d.sizeBytes)
            assertEquals("MP4", d.format)
            assertEquals("720p", d.choices.single().label)
            assertNull(d.choices.single().formatSelector)
        }
    }

    @Test
    fun unreachableItemStillShowsItsFormat() {
        val d = CaptureInspector.inspect(media("http://127.0.0.1:9/a.webm", "video"))
        assertEquals("WEBM", d.format)
        assertNull(d.choices.single().sizeBytes) // still grabbable, just without a size
    }

    @Test
    fun downloaderPassesQualitySelectorsAsIs() {
        val sel = CaptureInspector.selectorForHeight(720)
        assertEquals(sel, LocalDownloader.formatArg(sel))
        assertEquals("137+bestaudio/best", LocalDownloader.formatArg("137"))
        assertEquals("hls-720+bestaudio/best", LocalDownloader.formatArg("hls-720"))
    }
}
