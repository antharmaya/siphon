package com.antharmaya.siphon.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What one tap on the sheet takes. */
class QuickTest {
    private val base = GrabOptions("https://a.example/x", title = "T")
    private fun of(look: LinkLook?, audio: Boolean = false) = Quick.of("https://a.example/x", look, base, audio)
    private fun entries(n: Int) = (1..n).map { LinkLook.Entry(it, "https://a.example/$it", "f$it", null, null) }

    @Test fun itWorksBeforeAnythingIsKnown() {
        listOf(null, LinkLook.Looking, LinkLook.Unknown).forEach { assertEquals("Download", of(it).button); assertEquals("https://a.example/x", of(it).options!!.url) }
    }

    @Test fun aPostIsTakenWhole() {
        val q = of(LinkLook.Post("P", listOf(Piece("https://c/1.jpg", null), Piece("https://c/2.mp4", null, true)), declared = true), audio = true)
        assertEquals("Download all 2", q.button)
        assertEquals(listOf("https://c/1.jpg", "https://c/2.mp4"), q.options!!.links)
        assertEquals(Picks.PAGE, q.options!!.formatSelector)
        assertFalse("sound alone means nothing for pictures", q.options!!.audioOnly)
    }

    @Test fun aVideoCanBeJustItsSoundAndASongAlwaysIs() {
        assertTrue(of(LinkLook.Single("V", 9.0, "Instagram")).clip)
        assertTrue(of(LinkLook.Single("V", 9.0, "Instagram"), audio = true).options!!.audioOnly)
        val song = of(LinkLook.Offer("KALYANI", null, listOf(Option(Option.Kind.SONG, "KALYANI", "ARJN", "https://y/1", LinkLook.Single("KALYANI", 288.0, "Youtube", sound = true))), song = "ARJN"))
        assertEquals("https://y/1", song.options!!.url)
        assertEquals(Picks.SONG, song.options!!.formatSelector)
        assertTrue(song.options!!.audioOnly && !song.clip)
        assertEquals("Record it", of(LinkLook.Single("L", null, "Youtube", live = true)).button)
    }

    @Test fun aVideoInAPagesFrameIsAskedForWithThePage() {
        val video = Option(Option.Kind.VIDEO, "Watch it", "1:20", "https://v.example/embed/1", LinkLook.Single("Watch it", 80.0, "Vid"), referer = "https://a.example/x")
        val q = of(LinkLook.Offer("How to", null, listOf(video)))
        assertEquals("https://v.example/embed/1" to "https://a.example/x", q.options!!.url to q.options!!.headers["Referer"])
        assertTrue(q.clip)
    }

    @Test fun manyThingsAreChosenInTheApp() {
        assertTrue(of(LinkLook.Collection("C", null, entries(200), true)).inApp)
        assertEquals("Download all 5", of(LinkLook.Collection("C", null, entries(5), false)).button)
        assertTrue(of(LinkLook.Collection("C", null, entries(5), false)).options!!.playlist)
        assertEquals(3, of(LinkLook.Collection("C", null, entries(3), false, noun = "files")).group!!.entries.size)
        assertTrue(of(LinkLook.Locked).inApp)
        assertNull(of(LinkLook.Gone("It isn't there any more")).options)
    }

    @Test fun aPageAndOnlyThatIsKeptToRead() {
        val q = of(LinkLook.Empty)
        assertEquals("Keep this page", q.button)
        assertTrue(q.keeps && !q.inApp)
        assertEquals(Picks.keep(Quick.KEEP_PDF), q.options!!.formatSelector)
        assertEquals("keep-page:1", q.options!!.formatSelector)
        assertTrue(Picks.keeps("keep-signed:3"))
        assertEquals(listOf(3), Picks.chosen(Picks.keep(3, signedIn = true)))
        assertFalse(Picks.keeps(Picks.PAGE))
    }
}
