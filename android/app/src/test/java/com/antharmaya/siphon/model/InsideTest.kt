package com.antharmaya.siphon.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InsideTest {
    @Test fun aMapHasAPlaceForEveryPiece() {
        assertEquals("few pieces, one part each", listOf(1f, 0f, 1f), Insides.map(3) { if (it == 1) 0f else 1f })
        val m = Insides.map(1000) { if (it < 500) 1f else 0f }
        assertEquals(Insides.CELLS, m.size)
        assertEquals(80, m.count { it == 1f })
        assertEquals("nothing is counted twice", 500f, m.sum() * 1000 / Insides.CELLS, .5f)
        assertTrue(Insides.map(0) { 1f }.isEmpty())
    }

    @Test fun stretchesOfAFileFallWhereTheyAre() {
        val m = Insides.spans(1600, listOf(0L to 800L, 1200L to 1205L))
        assertEquals(80, m.count { it == 1f })
        assertEquals(.5f, m[120], .01f)
        assertEquals(0f, m[100], 0f)
    }

    @Test fun aDownloadThatOnlySaysHowFarItIsStillHasAMap() {
        assertEquals(80, Insides.plain(50.0).count { it == 1f })
        assertEquals(2L * 1024 * 1024, Insides.bytes("2.0 MB/s"))
        assertEquals(512_000L, Insides.bytes("500 KB/s"))
        Insides.showPlain("a", JobProgress(10.0, "1 MB/s", 1, 10, 9.0))
        assertNull("nobody looks, nothing is worked out", Insides.all.value["a"])
        Insides.watch("a"); Insides.showPlain("a", JobProgress(10.0, "1 MB/s", 1, 10, 9.0))
        assertEquals(listOf(1048576L), Insides.all.value["a"]!!.rates)
        Insides.show("a", Inside(says = "known"), 5); Insides.showPlain("a", JobProgress(20.0))
        assertEquals("what an engine knows better is not covered up", "known", Insides.all.value["a"]!!.says)
        Insides.leave("a"); Insides.end("a")
        assertNull(Insides.all.value["a"])
    }
}
