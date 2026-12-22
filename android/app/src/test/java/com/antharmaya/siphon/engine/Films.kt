package com.antharmaya.siphon.engine

import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import java.io.File

/** Small real tracks, eight seconds of ten pictures each with a full one every second, and a way to count what came out. */
object Films {
    class Source(val head: ByteArray, val pieces: List<ByteArray>)

    fun bytes(name: String): ByteArray = javaClass.getResourceAsStream("/page/$name")!!.readBytes()

    /** A track cut where a player's server cuts it: the head, then one piece for each second or so. */
    fun source(name: String): Source {
        val b = bytes(name)
        val cuts = if (name.endsWith("webm")) b.places(byteArrayOf(0x1F, 0x43, 0xB6.toByte(), 0x75)) else b.places("moof".toByteArray()).map { it - 4 }
        val end = if (name.endsWith("webm")) b.places(byteArrayOf(0x1C, 0x53, 0xBB.toByte(), 0x6B)).lastOrNull { it > cuts.last() } ?: b.size else b.places("mfra".toByteArray()).lastOrNull()?.minus(4) ?: b.size
        return Source(b.copyOf(cuts[0]), cuts.mapIndexed { i, c -> b.copyOfRange(c, cuts.getOrElse(i + 1) { end }) })
    }
    private fun ByteArray.places(what: ByteArray) = (0..size - what.size).filter { i -> what.indices.all { this[i + it] == what[it] } }

    fun run(vararg a: String): Pair<Int, String> {
        val p = ProcessBuilder(*a).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        return p.waitFor() to out.trim()
    }
    private val tools by lazy { runCatching { run("ffmpeg", "-version").first == 0 && run("ffprobe", "-version").first == 0 }.getOrDefault(false) }

    class Seen(val pictures: Int, val sound: Double, val start: Double, val length: Double, val height: Int, val said: String) {
        fun isWhole(sound: Boolean = true, pictures: Int = 80) {
            val seconds = pictures / 10.0
            assertEquals("nothing broken in it", "", said)
            assertEquals(pictures, this.pictures)
            assertEquals(seconds, length, 0.3)
            if (sound) { assertEquals(seconds, this.sound, 0.15); assertEquals("picture and sound together", 0.0, start, 0.25) }
        }
    }

    /** Runs FFmpeg with each of [steps], then opens [out] and reads it to its end. */
    fun look(steps: List<List<String>>, out: File): Seen {
        assumeTrue("needs ffmpeg", tools)
        steps.filter { it.isNotEmpty() }.forEach { s -> run("ffmpeg", *s.toTypedArray()).let { assertEquals(it.second, 0, it.first) } }
        val f = out.path
        fun ask(vararg a: String) = run("ffprobe", "-v", "error", *a, "-of", "csv=p=0", f).second
        fun times(kind: String) = ask("-select_streams", kind, "-show_entries", "packet=pts_time").lines().mapNotNull { it.trim(',').toDoubleOrNull() }
        val pictures = ask("-count_frames", "-select_streams", "v", "-show_entries", "stream=nb_read_frames").trim(',').toIntOrNull() ?: 0
        val sound = times("a")
        val first = times("v").minOrNull() ?: 0.0
        // Read all the way through. (Some of its raw outputs complain about an untouched Opus file too.)
        val decoded = File.createTempFile("decoded", null)
        val said = listOf("v" to "rawvideo", "a" to "wav").map { (kind, form) -> if (ask("-select_streams", kind, "-show_entries", "stream=index").isEmpty()) "" else run("ffmpeg", "-v", "error", "-i", f, "-map", "0:$kind", "-f", form, "-y", decoded.path).second }.joinToString("")
        decoded.delete()
        return Seen(pictures, (sound.maxOrNull() ?: 0.0) - (sound.minOrNull() ?: 0.0), first - (sound.minOrNull() ?: first), ask("-show_entries", "format=duration").toDoubleOrNull() ?: 0.0, ask("-select_streams", "v:0", "-show_entries", "stream=height").trim(',').toIntOrNull() ?: 0, said)
    }
}
