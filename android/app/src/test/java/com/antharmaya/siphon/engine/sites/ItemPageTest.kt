package com.antharmaya.siphon.engine.sites

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The same item pages as tests/test_itempage.py, so the phone and the computer read them alike. */
class ItemPageTest {
    @Test
    fun theFileAnItemPagePlays() {
        val item = "https://files.example/f/aa11"
        val local = { u: String -> u.contains("192.168.") }
        assertEquals("https://cdn.example/v/abc.mp4", ItemPage.mediaIn(item, """<video controls><source src="https://cdn.example/v/abc.mp4" type="video/mp4"></video>"""))
        assertEquals("https://files.example/stream/abc", ItemPage.mediaIn(item, """<video src="/stream/abc" controls></video>"""))
        assertEquals("https://cdn.example/x.webm", ItemPage.mediaIn(item, """<meta property="og:video:secure_url" content="https://cdn.example/x.webm">"""))
        assertEquals("https://cdn.example/dl/x.mkv", ItemPage.mediaIn(item, """<a href="https://cdn.example/dl/x.mkv" download>Download</a><a href="https://cdn.example/other.mp4">x</a>"""))
        assertEquals("https://media.example/files/z.mp4?n=1", ItemPage.mediaIn(item, """<script>var player = {"file":"https:\/\/media.example\/files\/z.mp4?n=1"};</script>"""))
        assertNull(ItemPage.mediaIn(item, """<p>no video here</p><img src="/a.png">"""))
        assertNull(ItemPage.mediaIn(item, """<video src="http://192.168.1.1/a.mp4"></video>""", local))
    }
}
