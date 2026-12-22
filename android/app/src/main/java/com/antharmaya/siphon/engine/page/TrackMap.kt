package com.antharmaya.siphon.engine.page

import java.io.File
import java.io.RandomAccessFile

/** Bytes [at] up to [at] + [size] of a track's file. */
class Span(val at: Long, val size: Long)

/**
 * A stretch of a track that plays by itself after its head: an MP4 fragment or a WebM cluster, playing [from]
 * to [to] in seconds of the page's own clock. [opens]: it starts on a full picture, so playing can begin here.
 */
class Fragment internal constructor(val span: Span, val head: Int, val from: Double, val to: Double, val opens: Boolean, internal val clocks: List<Clock>, internal val body: Long = span.at) {
    /** Where a time is written in the file, so it can be written anew. [value] counts in [scale] a second. */
    class Clock internal constructor(val at: Long, val bytes: Int, val value: Long, val scale: Double, val shift: Double)
}

/** What a recorded track holds, read from the pieces' own clocks. */
class TrackMap(val webm: Boolean, val heads: List<Span>, val fragments: List<Fragment>, val video: Boolean, val sound: Boolean, val locked: Boolean)

/** Where one append began in the track's file, and what the player added to the times inside it. */
class Mark(val at: Long, val shift: Double)

/**
 * Reads the two formats a browser plays from memory, only as far as their clocks: fragmented MP4 (ISO/IEC
 * 14496-12) and WebM (RFC 8794 and RFC 9559). Everything comes from a page nobody vouches for, so every size is
 * checked against what is there, and what makes no sense ends the reading instead of guiding it.
 */
object TrackReader {
    private const val MOST = 200_000
    private const val BOX = 8 shl 20

    /** Null when the bytes are neither: raw sound (MP3, AAC) has no pieces to put in order. */
    fun read(file: File, marks: List<Mark>): TrackMap? = RandomAccessFile(file, "r").use { f ->
        if (f.length() < 12) return null
        val b = ByteArray(12).also { f.readFully(it) }
        when {
            b.int(0) == EBML -> Webm(f, marks).read()
            b.type(4) in OPENERS -> Mp4(f, marks).read()
            else -> null
        }
    }

    private class Marks(private val all: List<Mark>) {
        private var i = 0
        /** What the player added to times in the append that holds [at]. Asked in order. */
        fun shift(at: Long): Double {
            if (i < all.size && all[i].at > at) i = 0
            while (i + 1 < all.size && all[i + 1].at <= at) i++
            return all.getOrNull(i)?.shift ?: 0.0
        }
        /** The first append that starts strictly inside [from], [to]. */
        fun within(from: Long, to: Long): Sequence<Long> {
            var lo = 0; var hi = all.size
            while (lo < hi) { val m = (lo + hi) / 2; if (all[m].at <= from) lo = m + 1 else hi = m }
            return generateSequence(lo) { it + 1 }.takeWhile { it < all.size && all[it].at < to }.map { all[it].at }
        }
    }

    // ------------------------------------------------------------ MP4

    private val OPENERS = setOf("ftyp", "styp", "moov", "moof", "sidx", "emsg", "prft", "free", "skip")

    private class Mp4(private val f: RandomAccessFile, marks: List<Mark>) {
        private val marks = Marks(marks)
        private val heads = mutableListOf<Span>()
        private val out = mutableListOf<Fragment>()
        private class Track(val scale: Double, val kind: String, var long: Long = 0, var flags: Int = 0, var next: Long = 0)
        private var tracks = mapOf<Int, Track>()
        private var video = false
        private var sound = false
        private var locked = false

        private class Moof(val at: Long, val from: Double, val to: Double, val opens: Boolean, val clocks: List<Fragment.Clock>)

        fun read(): TrackMap {
            val end = f.length()
            var at = 0L
            var ftyp = -1L
            var moof: Moof? = null
            val h = ByteArray(16)
            while (at + 8 <= end && out.size < MOST) {
                f.seek(at); f.readFully(h, 0, 8)
                var size = h.int(0).toLong() and 0xffffffffL
                val type = h.type(4)
                if (size == 1L && at + 16 <= end) { f.readFully(h, 8, 8); size = h.long(8) }
                if (size < 8 || size > end - at) size = -1
                // The player was told to start over in the middle of a piece: what was unfinished is dropped.
                val anew = marks.within(at, if (size < 0) end else at + size).firstOrNull { opensAt(it, end) }
                if (anew != null) { at = anew; moof = null; continue }
                if (size < 0) break
                when (type) {
                    "ftyp" -> { ftyp = at; moof = null }
                    "moov" -> { head(if (ftyp >= 0) ftyp else at, at, size); ftyp = -1; moof = null }
                    "moof" -> moof = if (size <= BOX) fragment(at, size) else null
                    "mdat" -> moof?.let { m -> out += Fragment(Span(m.at, at + size - m.at), heads.size - 1, m.from, m.to, m.opens, m.clocks); moof = null }
                }
                at += size
            }
            return TrackMap(false, heads, out, video, sound, locked)
        }

        private fun opensAt(at: Long, end: Long): Boolean {
            if (at + 8 > end) return false
            val b = ByteArray(8).also { f.seek(at); f.readFully(it) }
            return b.type(4) in OPENERS && (b.int(0).toLong() and 0xffffffffL).let { it == 1L || it in 8..(end - at) }
        }

        private fun head(from: Long, at: Long, size: Long) {
            if (size > BOX || at - from > BOX) return
            val b = ByteArray(size.toInt()).also { f.seek(at); f.readFully(it) }
            val found = mutableMapOf<Int, Track>()
            b.boxes(8, b.size) { t, s, e ->
                when (t) {
                    "trak" -> {
                        var id = 0; var scale = 0.0; var kind = ""
                        b.boxes(s, e) { t2, s2, e2 ->
                            if (t2 == "tkhd" && s2 + 24 <= e2) id = b.int(s2 + if (b[s2].toInt() == 1) 20 else 12)
                            if (t2 == "mdia") b.boxes(s2, e2) { t3, s3, e3 ->
                                if (t3 == "mdhd" && s3 + 24 <= e3) scale = (b.int(s3 + if (b[s3].toInt() == 1) 20 else 12).toLong() and 0xffffffffL).toDouble()
                                if (t3 == "hdlr" && s3 + 12 <= e3) kind = b.type(s3 + 8)
                                if (t3 == "minf") b.boxes(s3, e3) { t4, s4, e4 ->
                                    if (t4 == "stbl") b.boxes(s4, e4) { t5, s5, e5 -> if (t5 == "stsd") b.boxes(s5 + 8, e5) { t6, _, _ -> if (t6 == "encv" || t6 == "enca") locked = true } }
                                }
                            }
                        }
                        if (scale > 0) found[id] = Track(scale, kind)
                    }
                    "mvex" -> b.boxes(s, e) { t2, s2, e2 -> if (t2 == "trex" && s2 + 24 <= e2) found[b.int(s2 + 4)]?.let { it.long = b.int(s2 + 12).toLong() and 0xffffffffL; it.flags = b.int(s2 + 20) } }
                }
            }
            if (found.isEmpty()) return
            tracks = found
            video = video || found.values.any { it.kind == "vide" }
            sound = sound || found.values.any { it.kind == "soun" }
            heads += Span(from, at + size - from)
        }

        private fun fragment(at: Long, size: Long): Moof? {
            if (heads.isEmpty()) return null
            val b = ByteArray(size.toInt()).also { f.seek(at); f.readFully(it) }
            val shift = marks.shift(at)
            var best: Moof? = null
            var main = ""
            val clocks = mutableListOf<Fragment.Clock>()
            b.boxes(8, b.size) { t, s, e ->
                if (t != "traf") return@boxes
                var track: Track? = null
                var long = 0L; var flags = 0; var start = -1L; var length = 0L; var opens: Boolean? = null
                b.boxes(s, e) { t2, s2, e2 ->
                    when (t2) {
                        "tfhd" -> if (s2 + 8 <= e2) {
                            val has = b.int(s2) and 0xffffff
                            track = tracks[b.int(s2 + 4)]
                            long = track?.long ?: 0; flags = track?.flags ?: 0
                            var p = s2 + 8 + (if (has and 0x1 != 0) 8 else 0) + (if (has and 0x2 != 0) 4 else 0)
                            if (has and 0x8 != 0 && p + 4 <= e2) { long = b.int(p).toLong() and 0xffffffffL; p += 4 }
                            if (has and 0x10 != 0) p += 4
                            if (has and 0x20 != 0 && p + 4 <= e2) flags = b.int(p)
                        }
                        "tfdt" -> {
                            val wide = b[s2].toInt() == 1
                            if (s2 + (if (wide) 12 else 8) <= e2) {
                                start = if (wide) b.long(s2 + 4) else b.int(s2 + 4).toLong() and 0xffffffffL
                                track?.let { clocks += Fragment.Clock(at + s2 + 4, if (wide) 8 else 4, start, it.scale, shift) }
                            }
                        }
                        "trun" -> if (s2 + 8 <= e2) {
                            val has = b.int(s2) and 0xffffff
                            val n = b.int(s2 + 4)
                            var p = s2 + 8 + (if (has and 0x1 != 0) 4 else 0)
                            if (has and 0x4 != 0 && p + 4 <= e2) { if (opens == null) opens = b.int(p) and 0x10000 == 0; p += 4 }
                            val each = Integer.bitCount(has and 0xf00) * 4
                            if (opens == null) opens = (if (has and 0x400 != 0) (p + 4 * Integer.bitCount(has and 0x300)).let { if (it + 4 <= e2) b.int(it) else 0 } else flags) and 0x10000 == 0
                            if (has and 0x100 == 0) length += long * n.toLong().coerceAtLeast(0)
                            else { var i = 0; while (i < n && p + each <= e2 && each > 0) { length += b.int(p).toLong() and 0xffffffffL; p += each; i++ } }
                        }
                    }
                }
                val k = track ?: return@boxes
                if (start < 0) start = k.next
                k.next = start + length
                // Picture leads: a fragment with both is placed by when its picture plays.
                if (best == null || (k.kind == "vide" && main != "vide")) {
                    main = k.kind
                    best = Moof(at, start / k.scale + shift, (start + length) / k.scale + shift, k.kind != "vide" || opens != false, clocks)
                }
            }
            return best?.takeIf { it.from.isFinite() && it.to > it.from }
        }
    }

    private inline fun ByteArray.boxes(from: Int, to: Int, each: (String, Int, Int) -> Unit) {
        var at = from
        while (at + 8 <= to) {
            var size = int(at).toLong() and 0xffffffffL
            var skip = 8
            if (size == 1L && at + 16 <= to) { size = long(at + 8); skip = 16 }
            if (size < skip || size > to - at) return
            each(type(at + 4), at + skip, at + size.toInt())
            at += size.toInt()
        }
    }

    // ------------------------------------------------------------ WebM

    private const val EBML = 0x1A45DFA3
    private const val SEGMENT = 0x18538067L
    private const val CLUSTER = 0x1F43B675L
    private const val INFO = 0x1549A966L
    private const val TRACKS = 0x1654AE6BL
    private val TOP = setOf(0x1A45DFA3L, SEGMENT, CLUSTER, INFO, TRACKS, 0x1C53BB6BL, 0x1254C367L, 0x114D9B74L, 0x1941A469L, 0x1043A770L)

    private class Webm(private val f: RandomAccessFile, marks: List<Mark>) {
        private val marks = Marks(marks)
        private val end = f.length()
        private val heads = mutableListOf<Span>()
        private val out = mutableListOf<Fragment>()
        private var scale = 1000.0 // cluster ticks a second
        private var video = false
        private var sound = false
        private var locked = false

        private class El(val id: Long, val at: Long, val body: Long, val end: Long, val open: Boolean)

        fun read(): TrackMap {
            var at = 0L
            var head = -1L
            while (at < end && out.size < MOST) {
                val e = element(at) ?: break
                val anew = if (e.id == SEGMENT || e.id == CLUSTER && e.open) null else marks.within(at, minOf(e.end, end)).firstOrNull { opensAt(it) }
                if (anew != null) { at = anew; continue }
                if (e.end > end && !e.open && e.id != SEGMENT) break
                when (e.id) {
                    EBML.toLong() and 0xffffffffL -> { head = at; at = e.end }
                    SEGMENT -> at = e.body
                    CLUSTER -> {
                        if (head >= 0) { heads += Span(head, at - head); head = -1 }
                        at = cluster(e)
                    }
                    INFO -> { children(e) { c -> if (c.id == 0x2AD7B1L) number(c).takeIf { it > 0 }?.let { scale = 1e9 / it } }; at = e.end }
                    TRACKS -> {
                        children(e) { t ->
                            if (t.id == 0xAEL) children(t) { c -> when (c.id) { 0x83L -> when (number(c)) { 1L -> video = true; 2L -> sound = true }; 0x6D80L -> children(c) { x -> children(x) { y -> if (y.id == 0x5035L) locked = true } } } }
                        }
                        at = e.end
                    }
                    else -> at = e.end
                }
            }
            return TrackMap(true, heads, out, video, sound, locked)
        }

        private fun opensAt(at: Long) = element(at)?.id.let { it == EBML.toLong() and 0xffffffffL || it == CLUSTER }

        private fun cluster(c: El): Long {
            var at = c.body
            val stop = if (c.open) end else c.end
            var base = -1L; var clock: El? = null
            var first = Long.MAX_VALUE; var last = Long.MIN_VALUE; var blocks = 0; var opens = false
            while (at < stop) {
                val e = element(at) ?: break
                if (c.open && e.id in TOP || e.end > stop || e.open) break
                val block = if (e.id == 0xA3L) e else if (e.id == 0xA0L) { var b: El? = null; children(e) { if (it.id == 0xA1L) b = it }; b } else null
                if (e.id == 0xE7L) { base = number(e); clock = e }
                if (block != null) {
                    val b = ByteArray(minOf(12, block.end - block.body).toInt()).also { f.seek(block.body); f.readFully(it) }
                    val n = if (b.isEmpty()) 9 else Integer.numberOfLeadingZeros(b[0].toInt() and 0xff) - 24 + 1
                    if (n + 3 <= b.size) {
                        val t = ((b[n].toInt() shl 8) or (b[n + 1].toInt() and 0xff)).toLong()
                        // In a group, a block that points at no other is a full picture; one alone says so itself.
                        if (blocks == 0) opens = if (e.id == 0xA3L) b[n + 2].toInt() and 0x80 != 0 else { var free = true; children(e) { if (it.id == 0xFBL) free = false }; free }
                        first = minOf(first, t); last = maxOf(last, t); blocks++
                    }
                }
                at = e.end
            }
            val k = clock
            if (k != null && base >= 0 && blocks > 0 && heads.isNotEmpty()) {
                val shift = marks.shift(c.at)
                val step = if (blocks > 1) (last - first).toDouble() / (blocks - 1) else 20.0
                out += Fragment(Span(c.at, at - c.at), heads.size - 1, (base + first) / scale + shift, (base + last + step) / scale + shift, opens || !video, listOf(Fragment.Clock(k.at, (k.end - k.at).toInt(), base, scale, shift)), c.body)
            }
            return maxOf(at, c.body)
        }

        private fun number(e: El): Long {
            val n = (e.end - e.body).toInt()
            if (n !in 1..8) return 0
            val b = ByteArray(n).also { f.seek(e.body); f.readFully(it) }
            return b.fold(0L) { a, x -> (a shl 8) or (x.toLong() and 0xff) }
        }

        private inline fun children(e: El, each: (El) -> Unit) {
            var at = e.body
            while (at < e.end) { val c = element(at) ?: return; if (c.end > e.end || c.open) return; each(c); at = c.end }
        }

        private fun element(at: Long): El? {
            if (at + 2 > end) return null
            val b = ByteArray(minOf(12L, end - at).toInt()).also { f.seek(at); f.readFully(it) }
            val n = Integer.numberOfLeadingZeros(b[0].toInt() and 0xff) - 24 + 1
            if (n > 4 || n >= b.size) return null
            var id = 0L
            for (i in 0 until n) id = (id shl 8) or (b[i].toLong() and 0xff)
            val m = Integer.numberOfLeadingZeros(b[n].toInt() and 0xff) - 24 + 1
            if (m > 8 || n + m > b.size) return null
            var size = (b[n].toLong() and 0xff) and ((1L shl (8 - m)) - 1)
            for (i in 1 until m) size = (size shl 8) or (b[n + i].toLong() and 0xff)
            val open = size == (1L shl (7 * m)) - 1
            val body = at + n + m
            return El(id, at, body, if (open || size > Long.MAX_VALUE / 2) Long.MAX_VALUE else body + size, open)
        }
    }
}

private fun ByteArray.int(i: Int) = ((this[i].toInt() and 0xff) shl 24) or ((this[i + 1].toInt() and 0xff) shl 16) or ((this[i + 2].toInt() and 0xff) shl 8) or (this[i + 3].toInt() and 0xff)
private fun ByteArray.long(i: Int) = (int(i).toLong() shl 32) or (int(i + 4).toLong() and 0xffffffffL)
private fun ByteArray.type(i: Int) = String(this, i, 4, Charsets.ISO_8859_1)
