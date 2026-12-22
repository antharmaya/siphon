package com.antharmaya.siphon.engine.sites

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The same album and item pages as tests/test_album.py, so the phone and the computer read them alike. */
class AlbumTest {
    private val page = "https://files.example/a/holiday"
    private val wall = """<html><head><title>Holiday · Album</title></head><body>
<header><a href="/"><img src="/logo.png" class="logo"></a><a href="/faq">FAQ</a></header>
<div class="grid">
  <div class="theItem"><a href="/f/aa11"><img src="https://cdn.files.example/thumbs/aa11.png"></a>
    <p class="theName">beach day.mp4</p><p>48.2 MB</p></div>
  <div class="theItem"><a href="/f/bb22"><img src="https://cdn.files.example/thumbs/bb22.png"></a>
    <p class="theName">sunset.jpg</p><p>2.1 MB</p><p>2024-12-22 18:45:10</p></div>
  <div class="theItem"><a href="/f/cc33"><img data-src="https://cdn.files.example/thumbs/cc33.png" src="data:,"></a>
    <span class="badge">4:21</span></div>
  <div class="theItem"><a href="/f/dd44"><span class="play-icon"></span><img src="https://cdn.files.example/thumbs/dd44.png"></a></div>
  <div class="theItem"><a href="/f/ee55" title="notes.png"><img src="https://cdn.files.example/thumbs/ee55.png"></a></div>
  <div class="theItem"><a href="https://files.example/v/ff66"><img src="https://cdn.files.example/thumbs/ff66.png"></a></div>
</div>
<footer><a href="https://elsewhere.example/a"><img src="https://elsewhere.example/ad.png"></a></footer>
<script>var x = "<a href='/f/zz99'><img src='/t.png'></a>";</script>
</body></html>"""

    @Test
    fun tilesAreToldApart() {
        val got = Album.entries(page, wall).associateBy { it.url.substringAfterLast('/') }
        assertEquals(setOf("aa11", "bb22", "cc33", "dd44", "ee55", "ff66"), got.keys)
        assertEquals(setOf("aa11", "cc33", "dd44", "ff66"), got.filterValues { it.kind == "video" }.keys)
        assertEquals("image", got.getValue("bb22").kind) // a time of day beside a date isn't a running time
        assertEquals("image", got.getValue("ee55").kind)
        assertEquals("beach day.mp4", got.getValue("aa11").name)
        assertEquals("https://cdn.files.example/thumbs/cc33.png", got.getValue("cc33").thumb)
    }

    @Test
    fun oneTileIsNotAnAlbum() {
        assertTrue(Album.entries(page, """<div><a href="/f/aa11"><img src="/t.png"></a><p>a.mp4</p></div>""").isEmpty())
    }

    @Test
    fun newsPageWithVideoLinksIsNotAnAlbum() {
        val news = """<div class="story video"><a href="/world/1"><img src="/a.jpg"></a><span>3:12</span></div><div class="story video"><a href="/world/2"><img src="/b.jpg"></a><span>1:05</span></div>"""
        assertTrue(Album.entries("https://news.example/world", news).isEmpty())
        assertEquals(2, Album.entries("https://news.example/album/world", news).size) // an album's address is enough
    }

    @Test
    fun tileLinkingStraightToTheFile() {
        val es = Album.entries(page, """<div><a href="/d/one.mp4"><img src="/t1.png"></a></div><div><a href="/d/two.mp4"><img src="/t2.png"></a></div>""")
        assertEquals(listOf("video", "video"), es.map { it.kind })
        assertEquals("https://files.example/d/one.mp4", es[0].file)
    }

    @Test
    fun theFileAnItemPagePlays() {
        val item = "https://files.example/f/aa11"
        val local = { u: String -> u.contains("192.168.") }
        assertEquals("https://cdn.example/v/abc.mp4", Album.mediaIn(item, """<video controls><source src="https://cdn.example/v/abc.mp4" type="video/mp4"></video>"""))
        assertEquals("https://files.example/stream/abc", Album.mediaIn(item, """<video src="/stream/abc" controls></video>"""))
        assertEquals("https://cdn.example/x.webm", Album.mediaIn(item, """<meta property="og:video:secure_url" content="https://cdn.example/x.webm">"""))
        assertEquals("https://cdn.example/dl/x.mkv", Album.mediaIn(item, """<a href="https://cdn.example/dl/x.mkv" download>Download</a><a href="https://cdn.example/other.mp4">x</a>"""))
        assertEquals("https://media.example/files/z.mp4?n=1", Album.mediaIn(item, """<script>var player = {"file":"https:\/\/media.example\/files\/z.mp4?n=1"};</script>"""))
        assertNull(Album.mediaIn(item, """<p>no video here</p><img src="/a.png">"""))
        assertNull(Album.mediaIn(item, """<video src="http://192.168.1.1/a.mp4"></video>""", local))
    }

    @Test
    fun names() {
        assertEquals("beach day.mp4", Album.fileName(Album.Entry("https://x/f/1", "video", "beach day.mp4", null, emptySet(), null), "https://cdn/x/abc.mp4", 1))
        assertEquals("abc.webm", Album.fileName(Album.Entry("https://x/f/1", "video", null, null, emptySet(), null), "https://cdn/x/abc.webm?t=1", 2))
        assertEquals("Clip.mp4", Album.fileName(Album.Entry("https://x/f/1", "video", "Clip", null, emptySet(), null), "https://cdn/stream/9", 3))
    }
}
