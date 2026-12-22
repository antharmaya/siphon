package com.antharmaya.siphon.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import com.antharmaya.siphon.ui.app.ZoomState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ZoomTest {
    /** A wide picture on a tall screen: 1000 x 500, with empty space above and below. */
    private fun wide() = ZoomState().apply { room = Size(1000f, 2000f); shape = 2f }
    private val middle = Offset(500f, 1000f)

    /** Where a point of the picture is on the screen. */
    private fun ZoomState.shows(p: Offset) = middle + (p - middle) * scale + offset

    @Test fun whatIsUnderTheFingersStaysThere() {
        val z = wide().apply { change(3f, middle, Offset.Zero) }
        val at = Offset(700f, 1000f)
        val under = middle + (at - middle - z.offset) / z.scale
        z.change(1.4f, at, Offset.Zero)
        assertEquals(at.x, z.shows(under).x, .5f)
    }

    @Test fun neverPastThePicture() {
        val z = wide().apply { change(2f, middle, Offset.Zero); change(1f, middle, Offset(9000f, 9000f)) }
        assertEquals("its left edge meets the screen's", 500f, z.offset.x, .5f)
        assertEquals("still shorter than the screen, so it stays in the middle", 0f, z.offset.y, .5f)
        assertTrue(z.atEdge(1f)); assertFalse(z.atEdge(-1f))
    }

    @Test fun onlySoCloseAndOnlySoFar() {
        val z = wide().apply { repeat(20) { change(2f, middle, Offset.Zero) } }
        assertTrue(z.scale <= ZoomState.MOST * 1.25f)
        z.apply { repeat(40) { change(.5f, middle, Offset.Zero) } }
        assertEquals(ZoomState.LEAST, z.scale, .001f)
        assertEquals("a wide picture fills a tall screen at four times", 4f, z.filling, .001f)
    }

    @Test fun anUnknownShapeIsTheWholeRoom() {
        assertEquals(Size(1000f, 2000f), ZoomState().apply { room = Size(1000f, 2000f) }.fitted)
    }

    @Test fun speedsAreExactTenths() {
        assertEquals(listOf("0.2×", "1×", "1.3×", "3×"), listOf(2, 10, 13, 30).map(com.antharmaya.siphon.ui.app.Speed::words))
        assertEquals(29, com.antharmaya.siphon.ui.app.Speed.ALL.count())
    }
}
