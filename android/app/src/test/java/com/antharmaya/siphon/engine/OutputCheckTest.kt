package com.antharmaya.siphon.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files

class OutputCheckTest {
    private fun box(type: String, payload: ByteArray = ByteArray(8)): ByteArray {
        val size = 8 + payload.size
        return byteArrayOf((size ushr 24).toByte(), (size ushr 16).toByte(), (size ushr 8).toByte(), size.toByte()) +
            type.toByteArray() + payload
    }

    private fun file(bytes: ByteArray, name: String): File =
        Files.createTempDirectory("oc").toFile().resolve(name).apply { writeBytes(bytes); deleteOnExit() }

    private val ftyp = box("ftyp", "isomiso2".toByteArray() + ByteArray(8))

    @Test
    fun realMp4_passes() {
        val f = file(ftyp + box("moov") + box("mdat", ByteArray(1000)), "clip.mp4")
        assertTrue(OutputCheck.inspect(f).ok)
        assertEquals(listOf("ftyp", "moov", "mdat"), OutputCheck.topLevelBoxes(f))
    }

    @Test
    fun plainFiles_passOnTheirOwnBytes() {
        assertTrue(OutputCheck.inspect(file("%PDF-1.7\n%%EOF\n".toByteArray(), "paper.pdf")).ok)
        assertTrue(OutputCheck.inspect(file("junk\n%PDF-1.4\n".toByteArray(), "lead.pdf")).ok)
        assertFalse(OutputCheck.inspect(file("not a pdf at all".toByteArray(), "fake.pdf")).ok)
        assertTrue(OutputCheck.inspect(file(byteArrayOf(0x1f, 0x8b.toByte(), 8, 0), "tool-1.0.tar.gz")).ok)
        assertTrue(OutputCheck.inspect(file("PK\u0003\u0004".toByteArray(), "app.apk")).ok)
        assertTrue(OutputCheck.inspect(file("plain text".toByteArray(), "notes.txt")).ok)
    }

    @Test
    fun initSegmentOnly_fails() {
        val r = OutputCheck.inspect(file(ftyp + box("moov", ByteArray(700)), "x.mp4"))
        assertFalse(r.ok)
        assertTrue(r.reason!!.startsWith("init segment only"))
    }

    @Test
    fun disguisedPages_fail() {
        assertFalse(OutputCheck.inspect(file("<!doctype html><html>sign in".toByteArray(), "v.mp4")).ok)
        assertFalse(OutputCheck.inspect(file("""{"error":"forbidden"}""".toByteArray(), "v.mp4")).ok)
        assertFalse(OutputCheck.inspect(file("#EXTM3U\n#EXT-X-VERSION:3\n".toByteArray(), "v.mp4")).ok)
        assertFalse(OutputCheck.inspect(file("<?xml version=\"1.0\"?><MPD>".toByteArray(), "v.mp4")).ok)
        assertFalse(OutputCheck.inspect(file(ByteArray(0), "v.mp4")).ok)
        assertFalse(OutputCheck.inspect(file("not matroska".toByteArray(), "v.mkv")).ok)
        assertFalse(OutputCheck.inspect(file("not a png".toByteArray(), "p.png")).ok)
    }

    @Test
    fun nonMediaNames_andGoodImages_pass() {
        assertTrue(OutputCheck.inspect(file("<html></html>".toByteArray(), "page.html")).ok)
        val jpeg = ByteArrayOutputStream().apply { write(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())); write(ByteArray(100)) }
        assertTrue(OutputCheck.inspect(file(jpeg.toByteArray(), "p.jpg")).ok)
        val ebml = byteArrayOf(0x1A, 0x45, 0xDF.toByte(), 0xA3.toByte()) + ByteArray(50)
        assertTrue(OutputCheck.inspect(file(ebml, "v.webm")).ok)
        // Checked under the name it will be saved as, not the temp file's name.
        assertFalse(OutputCheck.inspect(file("<html>".toByteArray(), "x.part"), "video.mp4").ok)
    }
}
