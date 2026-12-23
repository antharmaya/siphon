package com.antharmaya.siphon.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WhyClosedTest {
    @Test fun thePersonOrAnUpdateIsNoFault() {
        // swiped away, stopped, permission changed, updated, frozen
        listOf(8, 10, 11, 12, 14, 15, 16).forEach { assertFalse("reason $it", WhyClosed.ownFault(it, true, "")) }
        assertFalse("cleared up out of sight", WhyClosed.ownFault(3, false, ""))
        assertFalse(WhyClosed.ownFault(2, false, ""))
    }

    @Test fun whatTookTheAppFromSomeoneIs() {
        listOf(2, 3, 4, 5, 6).forEach { assertTrue("reason $it", WhyClosed.ownFault(it, true, "")) }
        listOf(4, 5, 6).forEach { assertTrue("also out of sight: $it", WhyClosed.ownFault(it, false, "")) }
        assertTrue(WhyClosed.ownFault(13, false, "MemoryLimiter:AnonSwap"))
    }

    @Test fun itNeverSaysWhatSomeoneWasGetting() = assertEquals(
        "IOException: (a link) refused, wrote (a file): full",
        WhyClosed.plain("IOException: https://a.example/private/video?token=1 refused, wrote /storage/emulated/0/Download/Siphon/name.mp4: full"),
    )
}
