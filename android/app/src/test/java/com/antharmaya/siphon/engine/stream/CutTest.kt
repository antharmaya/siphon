package com.antharmaya.siphon.engine.stream

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

class CutTest {
    private fun stream(live: Boolean = false) = Stream(listOf(2.0, 1.92).mapIndexed { i, long -> Track(i == 1, "video/mp4", true) { after -> Reading((0 until 1800L).map { Piece(it, Place("https://x/$i/$it"), long) }.filter { after == null || it.key > after }, !live) } }, live, 3600.0, 720)

    @Test fun saidInEveryUsualWay() {
        fun at(s: String) = Cut.read(s)?.let { it.from to it.to }
        assertEquals(0.0 to 12.0, at("0-12")); assertEquals(80.0 to 125.0, at("1:20-2:05")); assertEquals(3600.0 to null, at("1:00:00-inf")); assertEquals(0.0 to 30.5, at("-30.5")); assertEquals(90.0 to null, at("*90-"))
        listOf(null, "", "intro", "12-5", "a-b", "1:2:3:4-5").forEach { assertNull(it, Cut.read(it)) }
    }
    @Test fun onlyThePiecesItLiesIn() {
        val c = Cut.read("61-65")!!; val s = c.of(stream())
        assertEquals(listOf(30L, 31L, 32L), s.tracks[0].read(null).pieces.map { it.key }) // 60 to 66
        assertEquals(listOf(31L, 32L, 33L), s.tracks[1].read(null).pieces.map { it.key }) // 59.52 to 65.28
        assertEquals(59.52, c.begins, .001); assertEquals(6.0, s.seconds!!, .001)
        val last = c.after(StreamJoin.Plan(listOf(listOf("join")), File("/w/out.mp4")))
        assertEquals("1.480", last.steps.last().let { it[it.indexOf("-ss") + 1] }); assertEquals("4.000", last.steps.last().let { it[it.indexOf("-t") + 1] }); assertEquals("cut.mp4", last.out.name)
    }
    @Test fun fromTheStartNothingIsSkipped() = assertEquals(-1, Cut.read("0-12")!!.let { c -> c.of(stream()); c.after(StreamJoin.Plan(emptyList(), File("/w/out.mp4"))).steps.last().indexOf("-ss") })
    @Test(expected = NotOurs::class) fun aLiveOneIsLeftToOthers() { Cut.read("0-12")!!.of(stream(live = true)) }
    @Test(expected = NotOurs::class) fun pastItsEnd() { Cut.read("4000-4010")!!.of(stream()) }
}
