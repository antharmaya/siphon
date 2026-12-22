package com.antharmaya.siphon.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BlockerTest {
    private val rules = Blocker.read(sequenceOf("[Adblock Plus 2.0]", "! a comment", "||ads.example^", "||tracker.example^\$third-party", "||pop.example^\$popup", "||cdn.example/banner/", "||img.example^\$image,domain=a.b", "@@||good.ads.example^", "##.ad"))

    @Test fun wholeHostsAndWhatIsBelowThem() {
        assertTrue(rules.blocks("ads.example", "news.test"))
        assertTrue(rules.blocks("x.y.ads.example", "news.test"))
        assertFalse("a name that only ends alike", rules.blocks("myads.example", "news.test"))
        assertFalse(rules.blocks("pop.example", "news.test"))
        assertTrue("only as a window", rules.blocksWindow("pop.example", "news.test"))
        assertFalse("an exception wins", rules.blocks("good.ads.example", "news.test"))
    }

    @Test fun someOnlyWhenAskedFromElsewhere() {
        assertTrue(rules.blocks("tracker.example", "news.test"))
        assertFalse(rules.blocks("tracker.example", "www.tracker.example"))
    }

    @Test fun rulesWeCantKeepWholeAreLeftOut() {
        assertFalse(rules.blocks("cdn.example", "news.test"))
        assertFalse(rules.blocks("img.example", "news.test"))
    }

    @Test fun aSiteIsItsOwnName() {
        assertEquals("example.co.uk", Blocker.site("video.shop.example.co.uk"))
        assertEquals("example.com", Blocker.site("a.b.example.com"))
    }
}
