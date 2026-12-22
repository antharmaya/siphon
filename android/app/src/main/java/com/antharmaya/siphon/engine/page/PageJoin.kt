package com.antharmaya.siphon.engine.page

import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.io.RandomAccessFile

/** One file out of what [PageRecording] left behind: pieces in order, picture and sound together, nothing encoded again. */
object PageJoin {
    /** [seconds] of [length] are in it, [missing] of them are not. [args] make [out] with FFmpeg; empty when it is already there. [ending] is what its name ends in, [from] when it starts on the page's own clock. */
    class Plan(val args: List<String>, val out: File, val ending: String, val seconds: Double, val length: Double, val missing: Double, val from: Double = 0.0) {
        val complete get() = args.isEmpty() || length > 0 && missing < 1.0
    }

    private class Taken(val raw: File, val media: String, val mime: String, val length: Double, val whole: Long, val marks: List<Mark>) {
        val map by lazy { TrackReader.read(raw, marks) }
        val arranged by lazy { map?.let { m -> Timeline.arrange(m.fragments) }.orEmpty() }
        val seconds by lazy { Timeline.covered(arranged).sumOf { it.endInclusive - it.start } }
        val picture get() = map?.video ?: mime.startsWith("video")
    }

    class Locked : IOException("This video is copy-protected, so it can't be saved")

    fun plan(dir: File): Plan {
        dir.listFiles { f -> f.name.startsWith(MADE) }?.forEach { it.delete() }
        val all = dir.listFiles { f -> f.name.endsWith(PageRecording.ABOUT) }.orEmpty().sortedBy { it.name.substringBefore('.').toIntOrNull() ?: 0 }.mapNotNull(::taken)
        if (all.isEmpty()) throw IOException("What the page played is no longer here. Play it again to save it")
        if (all.any { it.map?.locked == true }) throw Locked()
        // A page can play several things: an advert, then what someone came for. The longest is the one.
        val held = all.groupBy { it.media }.values.maxBy { m -> m.maxOf { maxOf(it.seconds, if (it.map == null && it.raw.length() > 0) 0.01 else 0.0) } * 1e6 + m.sumOf { it.raw.length() } / 1e6 }
        held.singleOrNull()?.takeIf { it.whole >= 0 }?.let { return wholeFile(it) }
        val picture = held.filter { it.picture }.maxByOrNull { it.seconds }
        val sound = held.filter { !it.picture }.maxByOrNull { maxOf(it.seconds, if (it.map == null) 0.01 else 0.0) }.takeIf { picture?.map?.sound != true }
        val lead = picture ?: sound ?: throw IOException(NOTHING)
        if (lead.map != null && lead.arranged.isEmpty()) throw IOException(NOTHING)

        val args = mutableListOf("-hide_banner", "-loglevel", "error", "-nostdin", "-y")
        val used = listOfNotNull(picture, sound).filter { it.map == null || it.arranged.isNotEmpty() }
        val zero = used.minOf { it.arranged.firstOrNull()?.from ?: 0.0 }
        used.forEachIndexed { i, t -> args += input(dir, t, i, zero) }
        used.forEachIndexed { i, t -> args += listOf("-map", if (t.picture) "$i:v:0" else "$i:a:0"); if (t.picture && t.map?.sound == true) args += listOf("-map", "$i:a:0?") }
        val out = File(dir, "$MADE-out.${ending(used)}")
        args += listOf("-c", "copy", "-map_metadata", "-1", "-max_interleave_delta", "0")
        if (out.extension in setOf("mp4", "m4a")) args += listOf("-movflags", "+faststart")
        args += out.path

        val covered = used.filter { it.map != null }.map { Timeline.covered(it.arranged) }
        val length = lead.length
        val missing = covered.maxOfOrNull { Timeline.missing(it, if (length > 0) length else it.lastOrNull()?.endInclusive ?: 0.0) } ?: 0.0
        return Plan(args, out, out.extension, if (lead.map == null) length else lead.seconds, length, missing, zero)
    }

    private const val MADE = "made"
    private const val NOTHING = "The page didn't play enough to save. Start it from the beginning"

    private fun taken(about: File): Taken? = runCatching {
        val raw = File(about.parentFile, about.name.removeSuffix(PageRecording.ABOUT) + PageRecording.RAW)
        val l = about.readLines()
        Taken(raw, l[0], l[1], l[2].toDouble(), l[3].toLong(), l.drop(4).map { m -> m.split(' ').let { Mark(it[0].toLong(), it[1].toDouble()) } }).takeIf { raw.isFile }
    }.getOrNull()

    private fun wholeFile(t: Taken): Plan {
        if (t.raw.length() != t.whole) throw IOException("The page didn't hand over the whole file. Try again")
        return Plan(emptyList(), t.raw, EXT[t.mime.substringBefore(';').trim().lowercase()] ?: if (t.picture) "mp4" else "m4a", t.length, t.length, 0.0)
    }

    /** FFmpeg's words for one track, placed on the page's own clock so picture and sound stay together. */
    private fun input(dir: File, t: Taken, i: Int, zero: Double): List<String> {
        val map = t.map ?: return listOf("-i", t.raw.path)
        // Already in order, in one quality, on the right clock, with nothing else in it: it is a file as it stands.
        if (!map.webm && map.heads.size == 1 && t.arranged.isNotEmpty() && t.marks.all { it.shift == 0.0 } &&
            (listOf(map.heads[0]) + t.arranged.map { it.span }).fold(0L) { at, s -> if (s.at == at) at + s.size else -1L } == t.raw.length())
            return listOf("-itsoffset", "%.6f".format(java.util.Locale.ROOT, t.arranged[0].from - zero), "-i", t.raw.path)
        val runs = mutableListOf<MutableList<Fragment>>()
        val heads = Heads(t.raw, map.heads)
        t.arranged.forEach { f -> if (runs.isNotEmpty() && heads.same(runs.last().last().head, f.head)) runs.last() += f else runs += mutableListOf(f) }
        val ext = if (map.webm) "webm" else "mp4"
        val files = runs.mapIndexed { n, run -> File(dir, "$MADE-$i-$n.$ext").also { write(t.raw, map, run, it) } }
        val start = listOf("-itsoffset", "%.6f".format(java.util.Locale.ROOT, runs[0][0].from - zero))
        if (files.size == 1) return start + listOf("-i", files[0].path)
        // The quality changed on the way: one file for each, and when the next one starts.
        val list = File(dir, "$MADE-$i.txt")
        list.printWriter().use { w ->
            w.println("ffconcat version 1.0")
            files.forEachIndexed { n, f -> w.println("file ${f.name}"); runs.getOrNull(n + 1)?.let { w.println("duration %.6f".format(java.util.Locale.ROOT, it[0].from - runs[n][0].from)) } }
        }
        return start + listOf("-f", "concat", "-i", list.path)
    }

    private fun ending(used: List<Taken>): String {
        val mime = used.joinToString(" ") { it.mime.lowercase() }
        val webm = used.map { it.map?.webm == true }
        val picture = used.any { it.picture }
        return when {
            webm.all { it } -> if (picture) "webm" else if ("vorbis" in mime) "ogg" else "opus"
            webm.none { it } -> if (picture) "mp4" else if (used[0].map == null) (if ("mpeg" in mime) "mp3" else "aac") else "m4a"
            else -> if (picture && "vp8" !in mime && "vorbis" !in mime) "mp4" else "mkv"
        }
    }

    private class Heads(private val raw: File, private val all: List<Span>) {
        private val said = HashMap<Int, Int>()
        /** Players hand over the same head again each time they come back to a quality. */
        fun same(a: Int, b: Int): Boolean = a == b || first(a) == first(b)
        private fun first(i: Int): Int = said.getOrPut(i) { (0..i).first { j -> j == i || all[j].size == all[i].size && bytes(j).contentEquals(bytes(i)) } }
        private fun bytes(i: Int) = RandomAccessFile(raw, "r").use { f -> f.seek(all[i].at); ByteArray(all[i].size.toInt()).also { f.readFully(it) } }
    }

    /** A head and its pieces, with the times the player moved written where a file keeps them. */
    private fun write(raw: File, map: TrackMap, run: List<Fragment>, to: File) = RandomAccessFile(raw, "r").use { f ->
        to.outputStream().buffered(1 shl 16).use { out ->
            copy(f, map.heads[run[0].head].at, map.heads[run[0].head].size, out)
            run.forEach { p ->
                val end = p.span.at + p.span.size
                if (map.webm) {
                    val c = p.clocks[0]
                    val time = Math.round(c.value + c.shift * c.scale).coerceAtLeast(0)
                    out.write(byteArrayOf(0x1F, 0x43, 0xB6.toByte(), 0x75))
                    out.write(big((end - p.body) - c.bytes + 10, 8).also { it[0] = 1 })
                    out.write(byteArrayOf(0xE7.toByte(), 0x88.toByte())); out.write(big(time, 8))
                    copy(f, p.body, c.at - p.body, out)
                    copy(f, c.at + c.bytes, end - c.at - c.bytes, out)
                } else {
                    var at = p.span.at
                    p.clocks.forEach { c ->
                        copy(f, at, c.at - at, out)
                        out.write(big(Math.round(c.value + c.shift * c.scale).coerceAtLeast(0), c.bytes))
                        at = c.at + c.bytes
                    }
                    copy(f, at, end - at, out)
                }
            }
        }
    }

    private fun big(v: Long, n: Int) = ByteArray(n) { (v ushr (8 * (n - 1 - it))).toByte() }

    private fun copy(f: RandomAccessFile, at: Long, size: Long, out: OutputStream) {
        f.seek(at)
        val b = ByteArray(1 shl 16)
        var left = size
        while (left > 0) { val n = f.read(b, 0, minOf(left, b.size.toLong()).toInt()); if (n < 0) throw IOException("The recording is cut short"); out.write(b, 0, n); left -= n }
    }

    private val EXT = mapOf("video/mp4" to "mp4", "video/webm" to "webm", "video/quicktime" to "mov", "video/x-matroska" to "mkv", "audio/mp4" to "m4a", "audio/mpeg" to "mp3", "audio/ogg" to "ogg", "audio/webm" to "webm", "audio/wav" to "wav", "audio/x-wav" to "wav", "audio/flac" to "flac", "audio/aac" to "aac")
}
