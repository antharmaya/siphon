package com.antharmaya.siphon.engine

import com.antharmaya.siphon.engine.Doors.Way
import com.antharmaya.siphon.model.FailureReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class DoorsTest {
    private val wall = "[youtube] x: Sign in to confirm you\u2019re not a bot. Use --cookies-from-browser or --cookies for the authentication"
    private fun robot(e: Exception) = FailureReason.isRobotCheck(e.message)
    private var time = 0L
    private val doors = Doors { time }

    @Test fun aRobotCheckIsNotASignIn() {
        assertTrue(FailureReason.isRobotCheck(wall))
        assertFalse(FailureReason.needsSignIn(wall))
        assertTrue(FailureReason.needsSignIn("[youtube] x: Sign in to confirm your age. This video may be inappropriate for some users"))
        assertTrue(FailureReason.needsSignIn("[youtube] x: Private video. Sign in if you've been granted access"))
        assertFalse("a guarded page is opened in the phone's browser instead", FailureReason.isRobotCheck("Got HTTP Error 403 caused by Cloudflare anti-bot challenge"))
    }

    @Test fun thePhonesOwnAddressIsTriedAndRemembered() {
        val asked = mutableListOf<Way>()
        fun ask() = doors.through(::robot) { w -> asked += w; if (w != Way.OWN_ADDRESS) throw IOException(wall); "in" }
        assertEquals("in", ask())
        assertEquals("in", ask())
        assertEquals(listOf(Way.USUAL, Way.OWN_ADDRESS, Way.OWN_ADDRESS), asked)
        time += 31 * 60_000
        assertEquals("for a while, not for ever", Way.USUAL, doors.order().first())
    }

    @Test fun itWaitsAndTriesAgainByItself() {
        val asked = mutableListOf<Way>(); val waits = mutableListOf<Int>()
        fun ask(letIn: Int) = doors.patiently(::robot, { false }, {}, { waits += it }, pause = {}) { w -> asked += w; if (asked.size < letIn) throw IOException(wall); "in" }
        assertEquals("in" to listOf(8, 20), ask(5) to waits)
        assertEquals("all ways, then one at a time", listOf(Way.USUAL, Way.OWN_ADDRESS, Way.SHARED_ADDRESS, Way.USUAL, Way.OWN_ADDRESS), asked)
        asked.clear(); waits.clear()
        assertEquals(wall, assertThrows(IOException::class.java) { ask(99) }.message)
        assertEquals("and stops some time", 5 to 8, waits.size to asked.size)
    }

    @Test fun waitingEndsWhenThePersonLeavesOrThereIsNothingToWaitFor() {
        var left = false
        assertThrows(InterruptedException::class.java) { doors.patiently(::robot, { left }, {}, { left = true }, pause = {}) { throw IOException(wall) } }
        assertThrows(IOException::class.java) { doors.patiently(::robot, { false }, {}, { throw AssertionError("nothing to wait for") }, pause = {}) { throw IOException("Video unavailable") } }
    }

    @Test fun whatIsReallyWrongIsToldAtOnce() {
        var asked = 0
        assertThrows(IOException::class.java) { doors.through(::robot) { asked++; throw IOException("Video unavailable") } }
        assertEquals(1, asked)
    }

    @Test fun whenNoWayWorksTheFirstAnswerIsTold() {
        val e = assertThrows(IOException::class.java) { doors.through(::robot) { w -> throw IOException(if (w == Way.USUAL) wall else "Network is unreachable") } }
        assertEquals(wall, e.message)
        var asked = 0
        assertThrows(IOException::class.java) { doors.through(::robot, stop = { true }) { asked++; throw IOException(wall) } }
        assertEquals("not after someone left", 1, asked)
    }
}
