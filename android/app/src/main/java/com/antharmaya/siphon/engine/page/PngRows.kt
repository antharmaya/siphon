package com.antharmaya.siphon.engine.page

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.OutputStream
import java.util.zip.CRC32
import java.util.zip.Deflater

/**
 * A PNG written one row at a time. A whole page drawn as one picture is tens of thousands of rows tall; Android's own
 * encoder wants all of it in memory at once (60 MB and more), this needs one screen of it. Rows come as ARGB ints;
 * the file is RGB, 8 bits, no transparency, since a page has none.
 */
class PngRows(private val out: OutputStream, val width: Int, val height: Int) : AutoCloseable {
    private val deflater = Deflater(6)
    private val line = ByteArray(1 + width * 3)
    private val packed = ByteArray(CHUNK)
    private val pending = ByteArrayOutputStream()
    private var rows = 0

    init {
        require(width > 0 && height > 0)
        out.write(byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 13, 10, 26, 10))
        val head = ByteArrayOutputStream()
        DataOutputStream(head).apply { writeInt(width); writeInt(height); writeByte(8); writeByte(2); writeByte(0); writeByte(0); writeByte(0) }
        chunk("IHDR", head.toByteArray())
    }

    /** One row: [width] pixels of [argb] from [from]. Rows past [height] are not written. */
    fun row(argb: IntArray, from: Int = 0) {
        if (rows >= height) return
        line[0] = 0 // no filter: pages are flat, and this keeps the writer simple and fast
        var j = 1
        for (i in from until from + width) {
            val p = argb[i]
            line[j++] = (p shr 16).toByte(); line[j++] = (p shr 8).toByte(); line[j++] = p.toByte()
        }
        deflater.setInput(line)
        while (!deflater.needsInput()) { val n = deflater.deflate(packed); pending.write(packed, 0, n) }
        if (pending.size() >= CHUNK) flushPending()
        rows++
    }

    /** White rows up to [height]: the page ended sooner than it said. */
    private fun fill() {
        val white = IntArray(width) { -1 }
        while (rows < height) row(white)
    }

    /** Packed bytes go out in chunks of about [CHUNK]; a chunk per row would be thousands of tiny ones. */
    private fun flushPending() {
        if (pending.size() > 0) chunk("IDAT", pending.toByteArray())
        pending.reset()
    }

    override fun close() {
        fill()
        deflater.finish()
        while (!deflater.finished()) { val n = deflater.deflate(packed); pending.write(packed, 0, n) }
        flushPending()
        chunk("IEND", ByteArray(0))
        deflater.end()
        out.flush()
    }

    private fun chunk(type: String, data: ByteArray) {
        val t = type.toByteArray(Charsets.US_ASCII)
        val crc = CRC32().apply { update(t); update(data) }
        DataOutputStream(out).apply { writeInt(data.size); write(t); write(data); writeInt(crc.value.toInt()) }
    }

    companion object {
        private const val CHUNK = 64 * 1024

        /** A part is at most this many rows; a taller page becomes several pictures. */
        const val PART = 20_000

        /** How a page [tall] rows high is cut: the rows each part starts at, and how many it holds. */
        fun parts(tall: Int, part: Int = PART): List<IntRange> = if (tall <= 0) emptyList() else (0 until tall step part).map { it until minOf(tall, it + part) }
    }
}
