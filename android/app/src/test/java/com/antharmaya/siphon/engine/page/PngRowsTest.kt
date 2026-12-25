package com.antharmaya.siphon.engine.page

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO

/** A tall picture written a row at a time reads back as the same picture, and a tall page is cut into parts. */
class PngRowsTest {
    @Test fun rowsReadBackAsWritten() {
        val out = ByteArrayOutputStream()
        val w = 300
        PngRows(out, w, 4).use { png ->
            png.row(IntArray(w) { 0xFFFF0000.toInt() })
            png.row(IntArray(w + 10) { if (it < 10) 0 else 0xFF00FF00.toInt() }, from = 10)
            png.row(IntArray(w) { (0xFF shl 24) or (it % 256) })
            // the fourth row never comes: it is white
        }
        val img = ImageIO.read(ByteArrayInputStream(out.toByteArray()))
        assertEquals(w to 4, img.width to img.height)
        assertEquals(0xFFFF0000.toInt(), img.getRGB(5, 0))
        assertEquals(0xFF00FF00.toInt(), img.getRGB(299, 1))
        assertEquals((0xFF shl 24) or 77, img.getRGB(77, 2))
        assertEquals(-1, img.getRGB(0, 3))
    }

    @Test fun aLargePictureInManyChunks() {
        val out = ByteArrayOutputStream()
        val w = 824
        val rnd = java.util.Random(1)
        PngRows(out, w, 400).use { png -> repeat(400) { png.row(IntArray(w) { (0xFF shl 24) or rnd.nextInt(0xFFFFFF) }) } }
        val img = ImageIO.read(ByteArrayInputStream(out.toByteArray()))
        assertEquals(400, img.height)
    }

    @Test fun parts() {
        assertEquals(listOf(0 until 20_000, 20_000 until 40_000, 40_000 until 41_000), PngRows.parts(41_000))
        assertEquals(listOf(0 until 5), PngRows.parts(5))
        assertEquals(emptyList<IntRange>(), PngRows.parts(0))
    }
}
