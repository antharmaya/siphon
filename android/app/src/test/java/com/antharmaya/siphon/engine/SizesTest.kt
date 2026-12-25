package com.antharmaya.siphon.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** A size that would need an impossible speed, or a giant without a length, is not shown at all. */
class SizesTest {
    private val gb = 1024L * 1024 * 1024

    @Test fun aHundredGigabytesInTwelveMinutesIsNoVideo() {
        // 100 GB in 12:16 would be about 1.1 Gbit/s.
        assertNull(Sizes.believable(100 * gb, 736.0))
    }

    @Test fun ordinarySizesStand() {
        assertEquals(800L * 1024 * 1024, Sizes.believable(800L * 1024 * 1024, 3600.0))
        // A 4K film: 60 GB in two hours is about 70 Mbit/s.
        assertEquals(60 * gb, Sizes.believable(60 * gb, 7200.0))
        assertEquals(5_000_000L, Sizes.believable(5_000_000L, null))
    }

    @Test fun theLineIsTwoHundredFiftyMegabitsASecond() {
        assertEquals(31_250_000L, Sizes.believable(31_250_000L, 1.0))
        assertNull(Sizes.believable(31_250_001L, 1.0))
    }

    @Test fun withoutALengthFiftyGigabytesIsTheMost() {
        assertEquals(50 * gb, Sizes.believable(50 * gb, null))
        assertNull(Sizes.believable(50 * gb + 1, null))
        assertNull(Sizes.believable(100 * gb, 0.0))
    }

    @Test fun nothingIsNothing() {
        assertNull(Sizes.believable(null, 10.0))
        assertNull(Sizes.believable(0, 10.0))
    }

    @Test fun estimatesAndCardsUseIt() {
        assertNull(CaptureInspector.estimateSize(2_000_000_000L, 736.0))
        assertEquals(1_000_000L, CaptureInspector.estimateSize(8_000_000L, 1.0))
        val wall = com.antharmaya.siphon.engine.sites.Wall.read("""<script type="application/json" id="siphon-wall">{"next":"","cards":[{"url":"https://example.com/v/1","name":"Chat","picture":"","size":107374182400,"seconds":736,"kind":"video"},{"url":"https://example.com/v/2","name":"Clip","picture":"","size":104857600,"seconds":736,"kind":"video"}]}</script>""")!!
        assertNull(wall.cards[0].size)
        assertEquals(104857600L, wall.cards[1].size)
    }

    @Test fun foundFormatsUseIt() {
        val f = FoundFormats.parse("""{"title":"t","duration":736,"formats":[{"format_id":"a","ext":"mp4","height":720,"filesize_approx":107374182400},{"format_id":"b","ext":"mp4","height":360,"filesize":10485760}]}""")
        assertNull(f.formats.first { it.id == "a" }.size)
        assertEquals(10485760L, f.formats.first { it.id == "b" }.size)
    }
}
