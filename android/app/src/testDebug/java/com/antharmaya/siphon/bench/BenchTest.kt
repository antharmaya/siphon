package com.antharmaya.siphon.bench

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BenchTest {
    @Test fun pastedTextAndLinesFromTheComputerAreBothLists() {
        val l = Bench.links("Look https://a.example/x.\n\nno link here\n{\"url\":\"https://b.example/y\",\"kind\":\"live\",\"live\":15.0,\"later\":1}\nmagnet:?xt=urn:btih:abc\nhttps://a.example/x")
        assertEquals(listOf("https://a.example/x" to "mine", "https://b.example/y" to "live", "magnet:?xt=urn:btih:abc" to "torrent"), l.map { it.url to it.kind })
        assertEquals(15.0, l[1].live)
    }

    @Test fun aGoodRunHasNothingToComplainOf() {
        val w = Watcher()
        w.see(0, "Getting the details", "Asking a.example about this link", "resolving", 0, 2_000)
        w.see(4_000, "Downloading, 1%", "1 of 9 MB", "downloading", 100_000, 120_000)
        w.see(5_000, "Downloading, 60%", "5 of 9 MB", "downloading", 5_000_000, 5_100_000)
        w.see(6_000, "Saving to Downloads", null, "uploading", 9_000_000, 9_100_000)
        w.end(7_000)
        assertEquals(emptyList<String>(), w.untrue)
        assertEquals("moving numbers are one line", listOf("Getting the details", "Downloading, 1%", "Saving to Downloads"), w.lines.map { it.words })
        assertEquals(4_000L to 4_000L, w.firstByte to w.stillMs)
    }

    @Test fun whatIsNotSoIsNoted() {
        fun of(vararg s: Triple<Long, String, Pair<Long, Long>>) = Watcher().also { w -> s.forEach { (ms, words, b) -> w.see(ms, words, null, "downloading", b.first, b.second) } }.untrue.single()
        assertEquals("said downloading before anything came", of(Triple(0, "Downloading, 0%", 0L to 900L)))
        assertEquals("said details while megabytes came", of(Triple(0, "Getting the details", 0L to 9_000_000L)))
        assertEquals("went back from 90% to 3%", of(Triple(0, "Downloading, 90%", 9L to 99_000L), Triple(1, "Downloading, 3%", 9L to 99_000L)))
        assertEquals("stood at 100% without saying why", of(Triple(0, "Downloading, 100%", 9L to 99_000L), Triple(6_000, "Downloading, 100%", 9L to 99_000L)))
    }

    @Test fun whatBecameOfIt() {
        val v = BenchLink("https://a.example/v", expect = "video"); val gone = BenchLink("https://a.example/g", fails = "gone")
        fun o(l: BenchLink, status: String, types: List<String> = emptyList(), plays: Boolean? = null, why: String = "", door: Boolean = false) = Bench.outcome(l, status, types.size, types, plays, why, door)
        assertEquals("got_it", o(v, "done", listOf("video/mp4"), true))
        assertEquals("wrong_thing", o(v, "done", listOf("image/jpeg")))
        assertEquals("does_not_play", o(v, "done", listOf("video/mp4"), false))
        assertEquals("nothing_saved", o(v, "done"))
        assertEquals("asked_sign_in", o(v, "error", door = true))
        assertEquals("too_slow", o(v, "timeout"))
        assertEquals("refused_rightly", o(gone, "error", why = "The link is gone or the video was removed."))
        assertEquals("wrong_reason", o(gone, "error", why = "Couldn't reach the site."))
        assertTrue(o(gone, "done", listOf("video/mp4"), true) == "came_after_all")
    }
}
