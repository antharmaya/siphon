package com.antharmaya.siphon.engine

import com.antharmaya.siphon.engine.sites.Wall
import com.antharmaya.siphon.model.Picks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** An album page: the cards wall.js found (its own tests run in a browser, tests/test_wall.py), and what the phone makes of them. */
class WallTest {
    private fun page(cards: String, next: String = "") = """<html><img src="/t/1.png"><script type="application/json" id="siphon-wall">{"next":"$next","cards":[$cards]}</script></html>"""

    @Test fun everyCardSaysWhatStandsBehindIt() {
        val w = Wall.read(page("""{"url":"https://a.example/f/1","name":"one.mp4","picture":"https://a.example/t/1.png","size":1572864,"seconds":72,"kind":"video"},{"url":"https://a.example/f/2","name":"","picture":"","size":0,"seconds":0,"kind":""}""", "https://a.example/a/x?page=2"))!!
        assertEquals(listOf("video", null), w.cards.map { it.kind })
        val l = w.look("Trip")
        assertEquals("pieces", l.noun); assertEquals(true, l.truncated); assertEquals("https://a.example/t/1.png", l.thumb)
        assertEquals(72.0, l.entries[0].durationSec!!, 0.0); assertEquals(1572864L, l.entries[0].size); assertEquals("piece", l.entries[1].kind); assertNull(l.entries[1].size)
    }

    @Test fun oneKindIsCalledByItsName() {
        fun noun(kind: String) = Wall.read(page("""{"url":"https://a.example/f/1","name":"","kind":"$kind"},{"url":"https://a.example/f/2","name":"","kind":"$kind"}"""))!!.noun
        assertEquals(listOf("videos", "pictures", "tracks", "files"), listOf("video", "picture", "sound", "file").map(::noun))
    }

    @Test fun anOrdinaryPageIsNoAlbum() { assertNull(Wall.read("<html><img src='/a.png'></html>")); assertNull(Wall.read(page(""))) }

    @Test fun oneCardAloneMustNameItsFile() {
        // A page of shared text read as one card: a size and a length from the writing, and a sign-in button's picture.
        assertNull(Wall.read(page("""{"url":"https://a.example/login","name":"Continue","picture":"https://a.example/g.png","size":8589934592,"seconds":736,"kind":"video"}""")))
        assertEquals("beach day.mp4", Wall.read(page("""{"url":"https://a.example/f/1","name":"beach day.mp4","picture":"","size":1000,"seconds":0,"kind":"video"}"""))!!.cards.single().name)
    }

    @Test fun anItemIsGotFromItsOwnPage() {
        assertEquals(Picks.ITEM, Picks.kind(Picks.item("video"))); assertEquals(listOf(2), Picks.chosen(Picks.item("picture"))); assertEquals(listOf(1), Picks.chosen(Picks.item("piece")))
    }
}
