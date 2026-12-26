package com.antharmaya.siphon.data

import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CutTest {
    private fun near(a: Float, b: Float) = assertEquals(a, b, 1e-4f)

    @Test fun namesSayWhichPart() {
        assertEquals("45s", Cut.stamp(45_900))
        assertEquals("1m12s", Cut.stamp(72_000))
        assertEquals("1h02m10s", Cut.stamp(3_730_000))
        assertEquals("Night walk 1m12s-2m40s.mp4", Cut.partName("Night walk", 72_000, 160_000))
        assertEquals("Recipe part.png", Cut.pieceName("Recipe", true))
        assertEquals("Mountain part.jpg", Cut.pieceName("Mountain", false))
    }

    @Test fun aStretchStaysInsideTheFilm() {
        assertEquals(30_000L to 90_000L, Cut.firstStretch(30_000, 240_000))
        // Paused near the end: the minute ends with the film.
        assertEquals(180_000L to 240_000L, Cut.firstStretch(230_000, 240_000))
        // A film shorter than a minute is kept whole to begin with.
        assertEquals(0L to 20_000L, Cut.firstStretch(5_000, 20_000))
        // The ends never cross, and never come closer than a second.
        assertEquals(89_000L, Cut.moveFrom(90_000, 95_000))
        assertEquals(0L, Cut.moveFrom(90_000, -5))
        assertEquals(31_000L, Cut.moveTo(30_000, 10_000, 240_000))
        assertEquals(240_000L, Cut.moveTo(30_000, 999_000, 240_000))
    }

    @Test fun aPieceIsHeldWhereTheFingerIs() {
        val p = Cut.Part(.2f, .2f, .8f, .8f)
        assertEquals(Cut.Hold.LEFT_TOP, Cut.hold(p, .21f, .19f, .05f, .05f))
        assertEquals(Cut.Hold.RIGHT_BOTTOM, Cut.hold(p, .82f, .8f, .05f, .05f))
        assertEquals(Cut.Hold.TOP, Cut.hold(p, .5f, .22f, .05f, .05f))
        assertEquals(Cut.Hold.MIDDLE, Cut.hold(p, .5f, .5f, .05f, .05f))
        assertEquals(Cut.Hold.NONE, Cut.hold(p, .05f, .5f, .05f, .05f))
    }

    @Test fun aPieceStaysInsideAndNeverTooSmall() {
        val p = Cut.Part(.2f, .2f, .8f, .8f)
        val moved = Cut.drag(p, Cut.Hold.MIDDLE, .5f, -.5f)
        near(.4f, moved.left); near(1f, moved.right); near(0f, moved.top); near(.6f, moved.bottom)
        val squeezed = Cut.drag(p, Cut.Hold.LEFT, .9f, 0f)
        near(.8f - Cut.LEAST, squeezed.left); near(.8f, squeezed.right)
        val corner = Cut.drag(p, Cut.Hold.RIGHT_BOTTOM, .1f, .1f)
        near(.9f, corner.right); near(.9f, corner.bottom); near(.2f, corner.left)
    }

    @Test fun squareAndBars() {
        // A wide picture: the square is as tall as it, around the middle of the piece.
        val s = Cut.square(Cut.ALL, 1600, 900)
        near(900f / 1600f, s.wide); near(1f, s.tall); near((1f - 900f / 1600f) / 2, s.left)
        // A screenshot of this phone's shape loses its bars; any other picture is not offered that.
        val b = Cut.withoutBars(1080, 2400, 1080, 2400, 96, 48)
        assertNotNull(b); near(96f / 2400f, b!!.top); near(1f - 48f / 2400f, b.bottom)
        assertNotNull(Cut.withoutBars(720, 1600, 1080, 2400, 96, 48))
        assertNull(Cut.withoutBars(1600, 900, 1080, 2400, 96, 48))
        assertNull(Cut.withoutBars(1080, 1920, 1080, 2400, 96, 48))
    }

    @Test fun onlyStillPicturesAreCut() {
        assertTrue(Cut.crops("image/jpeg")); assertTrue(Cut.crops("image/PNG")); assertTrue(Cut.crops("image/webp"))
        assertFalse(Cut.crops("image/gif")); assertFalse(Cut.crops("image/svg+xml")); assertFalse(Cut.crops(null))
    }

    @Test fun thePieceIsTheRightPixels() {
        val c = ApplicationProvider.getApplicationContext<android.content.Context>()
        // Left half red, right half blue: the right half's piece is all blue.
        val b = android.graphics.Bitmap.createBitmap(200, 100, android.graphics.Bitmap.Config.ARGB_8888)
        android.graphics.Canvas(b).apply { drawColor(android.graphics.Color.RED); drawRect(100f, 0f, 200f, 100f, android.graphics.Paint().apply { color = android.graphics.Color.BLUE }) }
        val src = java.io.File(c.cacheDir, "whole.png").apply { outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) } }
        val out = java.io.File(c.cacheDir, "piece.png")
        assertTrue(Cut.piece(c, android.net.Uri.fromFile(src), Cut.Part(.5f, 0f, 1f, 1f), true, out))
        val got = android.graphics.BitmapFactory.decodeFile(out.path)
        assertEquals(100, got.width); assertEquals(100, got.height)
        assertEquals(android.graphics.Color.BLUE, got.getPixel(2, 50)); assertEquals(android.graphics.Color.BLUE, got.getPixel(97, 50))
    }
}
