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
        var asked = 0; val waits = mutableListOf<Int>()
        val r = doors.patiently(::robot, { false }, {}, { waits += it }, pause = {}) { if (++asked < 5) throw IOException(wall); "in" }
        assertEquals("in" to listOf(20), r to waits)
        asked = 0; waits.clear()
        assertThrows(IOException::class.java) { doors.patiently(::robot, { false }, {}, { waits += it }, pause = {}) { asked++; throw IOException(wall) } }
        assertEquals("and stops some time", listOf(20, 45, 90) to 12, waits to asked)
        asked = 0
        assertEquals("in", doors.patiently(::robot, { false }, {}, { assertEquals("not at once again", 0, asked) }, pause = {}, waitFirst = true) { asked++; "in" })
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
