package com.antharmaya.siphon.engine.stream

import com.antharmaya.siphon.R
import com.antharmaya.siphon.model.say
import com.antharmaya.siphon.engine.page.Mark
import com.antharmaya.siphon.engine.page.PageJoin
import com.antharmaya.siphon.engine.page.PageRecording
import com.antharmaya.siphon.engine.page.TrackReader
import java.io.File
import java.io.IOException

/** One file out of the pieces [StreamFetch] brought: in order, picture and sound together, nothing encoded again. */
object StreamJoin {
    /** FFmpeg is run with each of [steps], one after the other; [out] is then the file. */
    class Plan(val steps: List<List<String>>, val out: File)

    private enum class Form { TS, SOUND, WHOLE, PIECES }
    private class Input(val file: File, val form: Form, val webm: Boolean, val sound: Boolean, val start: Double?)

    fun plan(dir: File, stream: Stream, free: Long = dir.usableSpace): Plan {
        // Pieces, one file of each track, and the joined file: when there isn't room for all three, pieces go as they are copied.
        val tight = free < dir.walk().filter { it.isFile }.sumOf { it.length() } * 2 + SPARE
        dir.listFiles { f -> f.isFile }?.forEach { it.delete() }
        val lines = stream.tracks.indices.map { i -> StreamFetch.read(File(dir, "t$i")).filter { it.here && StreamFetch.file(File(dir, "t$i"), it.key).isFile }.associateBy { it.key }.toSortedMap().values.toList() }
        val some = stream.tracks.indices.filter { lines[it].isNotEmpty() }
        if (some.isEmpty()) throw IOException(say(R.string.err_stream_empty))
        val forms = some.associateWith { form(File(dir, "t$it"), lines[it]) }
        val plan = if (forms.values.all { it == Form.PIECES }) {
            some.forEach { i -> write(dir, i, stream, lines[i], tight) }
            PageJoin.plan(dir).let { Plan(listOf(it.args), it.out) }
        } else {
            val before = mutableListOf<List<String>>()
            val inputs = some.map { i ->
                val t = File(dir, "t$i"); val form = forms.getValue(i)
                if (form == Form.PIECES) {
                    // One in pieces beside one that isn't: that one is made whole first.
                    write(dir, i, stream, lines[i], tight)
                    val made = PageJoin.plan(dir)
                    before += made.args
                    return@map Input(made.out, form, made.out.extension == "webm", stream.tracks[i].sound, made.from)
                }
                val f = if (lines[i].size == 1 && form == Form.WHOLE) StreamFetch.file(t, lines[i][0].key) else File(dir, "$i.${if (form == Form.TS) "ts" else if (form == Form.SOUND) "aac" else "mp4"}").also { to -> gather(t, lines[i], to, tight) }
                Input(f, form, first(f, 4).contentEquals(EBML), stream.tracks[i].sound, start(f, form))
            }
            val zero = inputs.mapNotNull { it.start }.minOrNull() ?: 0.0
            val out = File(dir, "out." + if (inputs.all { it.webm }) "webm" else if (inputs.all { it.sound }) "m4a" else "mp4")
            Plan(before + listOf(START + inputs.flatMap { listOf("-itsoffset", "%.6f".format(java.util.Locale.ROOT, (it.start ?: zero) - zero), "-i", it.file.path) } +
                (if (inputs.size == 1) listOf("-map", "0:v:0?", "-map", "0:a:0?") else inputs.flatMapIndexed { n, it -> listOf("-map", if (it.sound) "$n:a:0" else "$n:v:0") }) +
                listOf("-c", "copy", "-map_metadata", "-1") + (if (out.extension == "webm") emptyList() else listOf("-movflags", "+faststart")) + out.path), out)
        }
        return plan
    }

    /** The sound of [plan]'s file alone, for someone who only wants that. */
    fun soundOf(plan: Plan): Plan {
        if (plan.out.extension in setOf("m4a", "opus", "ogg", "mp3", "aac")) return plan
        val out = File(plan.out.parentFile, "sound." + if (plan.out.extension == "webm") "webm" else "m4a")
        return Plan(plan.steps + listOf(START + listOf("-i", plan.out.path, "-map", "0:a:0", "-vn", "-c", "copy", out.path)), out)
    }

    private const val SPARE = 200L shl 20
    private val START = listOf("-hide_banner", "-loglevel", "error", "-nostdin", "-y")
    private val EBML = byteArrayOf(0x1A, 0x45, 0xDF.toByte(), 0xA3.toByte())

    private fun form(t: File, l: List<StreamFetch.Line>): Form {
        val f = StreamFetch.file(t, l[0].key)
        val b = first(f, 12)
        return when {
            l[0].head.isNotEmpty() -> Form.PIECES
            b[0] == 0x47.toByte() -> Form.TS
            b[0] == 'I'.code.toByte() && b[1] == 'D'.code.toByte() && b[2] == '3'.code.toByte() || b[0] == 0xFF.toByte() && b[1].toInt() and 0xE0 == 0xE0 -> Form.SOUND
            l.size == 1 -> Form.WHOLE
            else -> Form.PIECES
        }
    }

    /** Pieces that lean on a head go the way a recorded page's do: by their own clocks. */
    private fun write(dir: File, i: Int, stream: Stream, l: List<StreamFetch.Line>, tight: Boolean) {
        val t = File(dir, "t$i")
        val marks = mutableListOf<Mark>()
        var at = 0L; var head = ""
        // Each start of a new clock is moved to where the one before it ended.
        val all = StreamFetch.read(t).associateBy { it.key }.toSortedMap()
        var cut = l[0].cut; var more = 0.0; var begin = l[0].key; var from = if (l.any { it.cut != cut }) clock(t, dir, l[0]) else 0.0
        File(dir, "$i${PageRecording.RAW}").outputStream().buffered(1 shl 16).use { out ->
            fun add(f: File, shift: Double) { marks += Mark(at, shift); f.inputStream().use { it.copyTo(out, 1 shl 16) }; at += f.length() }
            l.forEach { p ->
                if (p.cut != cut) {
                    from += all.subMap(begin, p.key).values.sumOf { it.seconds }
                    begin = p.key; cut = p.cut
                    more = from - clock(t, dir, p)
                    // The same head again: written anew, so the reader sees where the new clock begins.
                    head = ""
                }
                if (p.head.isNotEmpty() && p.head != head) { head = p.head; add(File(t, head), p.shift + more) }
                add(StreamFetch.file(t, p.key), p.shift + more)
                if (tight) StreamFetch.file(t, p.key).delete()
            }
        }
        PageRecording.about(File(dir, "$i${PageRecording.ABOUT}"), "stream", stream.tracks[i].mime, stream.seconds ?: 0.0, marks)
    }

    /** When a piece begins, by its own clock. */
    private fun clock(t: File, dir: File, p: StreamFetch.Line): Double {
        val one = File(dir, "one")
        one.outputStream().use { o -> listOfNotNull(p.head.takeIf { it.isNotEmpty() }?.let { File(t, it) }, StreamFetch.file(t, p.key)).forEach { f -> f.inputStream().use { it.copyTo(o) } } }
        return (TrackReader.read(one, listOf(Mark(0, p.shift)))?.fragments?.minOfOrNull { it.from } ?: 0.0).also { one.delete() }
    }

    private fun gather(t: File, l: List<StreamFetch.Line>, to: File, tight: Boolean) = to.outputStream().buffered(1 shl 16).use { out -> l.forEach { p -> StreamFetch.file(t, p.key).let { f -> f.inputStream().use { it.copyTo(out, 1 shl 16) }; if (tight) f.delete() } } }

    private fun first(f: File, n: Int) = ByteArray(n).also { b -> f.inputStream().use { i -> var had = 0; while (had < n) { val g = i.read(b, had, n - had); if (g < 0) break; had += g } } }

    /** When a file's first picture or sound plays, on the stream's own clock. */
    private fun start(f: File, form: Form): Double? = when (form) {
        Form.TS -> ts(first(f, 188 * 4000))
        // Sound on its own carries the clock in a tag in front (RFC 8216, 3.4).
        Form.SOUND -> first(f, 200).let { b -> String(b, Charsets.ISO_8859_1).indexOf("com.apple.streaming.transportStreamTimestamp").takeIf { it >= 0 }?.let { i -> (0 until 8).fold(0L) { a, k -> (a shl 8) or (b[i + 45 + k].toLong() and 0xff) } / 90_000.0 } }
        else -> null
    }

    /** The earliest time among the first pictures (or sounds): they are sent in the order they are decoded. ISO/IEC 13818-1. */
    internal fun ts(b: ByteArray): Double? {
        var i = 0; var seen = 0; var least: Long? = null
        while (i + 188 <= b.size && seen < 12) {
            if (b[i] != 0x47.toByte()) { i++; continue }
            val begins = b[i + 1].toInt() and 0x40 != 0
            val extra = (b[i + 3].toInt() shr 4) and 3
            var p = i + 4
            if (extra and 2 != 0) p += 1 + (b[p].toInt() and 0xff)
            if (begins && extra and 1 != 0 && p + 14 <= i + 188 && b[p].toInt() == 0 && b[p + 1].toInt() == 0 && b[p + 2].toInt() == 1 && b[p + 7].toInt() and 0x80 != 0) {
                fun u(k: Int) = b[p + k].toLong() and 0xff
                val t = ((u(9) shr 1) and 7 shl 30) or (u(10) shl 22) or ((u(11) shr 1) shl 15) or (u(12) shl 7) or (u(13) shr 1)
                least = minOf(least ?: t, t); seen++
            }
            i += 188
        }
        return least?.let { it / 90_000.0 }
    }

}
