package com.antharmaya.siphon.engine.page

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.Base64
import java.util.Random

/**
 * Plays the part of a page: hands over small real tracks (8 seconds, ten pictures a second, a full picture each
 * second) the way players do, then opens the file that comes out with FFmpeg and counts what is in it.
 */
class PageVideoTest {
    @get:Rule val tmp = TemporaryFolder()

    private class Source(val head: ByteArray, val pieces: List<ByteArray>)

    private fun bytes(name: String) = javaClass.getResourceAsStream("/page/$name")!!.readBytes()

    /** A track cut where a player's server cuts it: the head, then one piece for each second or so. */
    private fun source(name: String): Source {
        val b = bytes(name)
        val cuts = if (name.endsWith("webm")) b.places(byteArrayOf(0x1F, 0x43, 0xB6.toByte(), 0x75)) else b.places("moof".toByteArray()).map { it - 4 }
        val end = if (name.endsWith("webm")) b.places(byteArrayOf(0x1C, 0x53, 0xBB.toByte(), 0x6B)).lastOrNull { it > cuts.last() } ?: b.size else b.places("mfra".toByteArray()).lastOrNull()?.minus(4) ?: b.size
        return Source(b.copyOf(cuts[0]), cuts.mapIndexed { i, c -> b.copyOfRange(c, cuts.getOrElse(i + 1) { end }) })
    }
    private fun ByteArray.places(what: ByteArray) = (0..size - what.size).filter { i -> what.indices.all { this[i + it] == what[it] } }

    private fun recording(name: String = "r") = PageRecording(File(tmp.root, name)) { Long.MAX_VALUE }
    private fun PageRecording.append(id: String, b: ByteArray, shift: Double = 0.0, step: Int = 700) =
        (b.indices step step).forEach { i -> bytes(id, shift, i == 0, Base64.getEncoder().encodeToString(b.copyOfRange(i, minOf(b.size, i + step)))) }
    private fun PageRecording.whole(id: String, media: String, mime: String, s: Source) { track(id, media, mime); append(id, s.head); s.pieces.forEach { append(id, it) } }

    private fun run(vararg a: String): Pair<Int, String> {
        val p = ProcessBuilder(*a).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        return p.waitFor() to out.trim()
    }
    private val tools by lazy { runCatching { run("ffmpeg", "-version").first == 0 && run("ffprobe", "-version").first == 0 }.getOrDefault(false) }

    private class Seen(val pictures: Int, val sound: Double, val start: Double, val length: Double, val said: String)

    private fun join(plan: PageJoin.Plan): Seen {
        assumeTrue("needs ffmpeg", tools)
        if (plan.args.isNotEmpty()) run("ffmpeg", *plan.args.toTypedArray()).let { assertEquals(it.second, 0, it.first) }
        val f = plan.out.path
        fun ask(vararg a: String) = run("ffprobe", "-v", "error", *a, "-of", "csv=p=0", f).second
        val pictures = ask("-count_frames", "-select_streams", "v", "-show_entries", "stream=nb_read_frames").trim(',').toIntOrNull() ?: 0
        val times = ask("-select_streams", "a", "-show_entries", "packet=pts_time").lines().mapNotNull { it.trim(',').toDoubleOrNull() }
        val first = ask("-select_streams", "v", "-show_entries", "packet=pts_time").lines().mapNotNull { it.trim(',').toDoubleOrNull() }.minOrNull() ?: 0.0
        // Read all the way through. (Some of its raw outputs complain about an untouched Opus file too.)
        val decoded = listOf("v" to "rawvideo", "a" to "wav").map { (kind, form) -> run("ffmpeg", "-v", "error", "-i", f, "-map", "0:$kind?", "-f", form, "-y", if (ask("-select_streams", kind, "-show_entries", "stream=index").isEmpty()) return@map "" else File(tmp.root, "decoded").path).second }.joinToString("")
        return Seen(pictures, (times.maxOrNull() ?: 0.0) - (times.minOrNull() ?: 0.0), first - (times.minOrNull() ?: first), ask("-show_entries", "format=duration").toDoubleOrNull() ?: 0.0, decoded)
    }
    private fun Seen.isWhole(sound: Boolean = true) {
        assertEquals("nothing broken in it", "", said)
        assertEquals(80, pictures)
        assertEquals(8.0, length, 0.3)
        if (sound) { assertEquals(8.0, this.sound, 0.15); assertEquals("picture and sound together", 0.0, start, 0.25) }
    }

    @Test
    fun aVideoPlayedThroughIsWhole() {
        val r = recording()
        r.whole("v", "m", "video/mp4; codecs=\"avc1.4d400a\"", source("hi.mp4"))
        r.whole("a", "m", "audio/mp4; codecs=\"mp4a.40.2\"", source("so.mp4"))
        r.place("m", 8.0, 8.0, true)
        assertTrue(r.finish())
        val p = PageJoin.plan(r.dir)
        assertTrue(p.complete)
        assertEquals("mp4", p.ending)
        assertEquals(8.0, p.seconds, 0.3)
        join(p).isWhole()
    }

    @Test
    fun webmToo() {
        val r = recording()
        r.whole("v", "m", "video/webm; codecs=\"vp9\"", source("vi.webm"))
        r.whole("a", "m", "audio/webm; codecs=\"opus\"", source("so.webm"))
        r.place("m", 8.0, 8.0, true)
        r.finish()
        val p = PageJoin.plan(r.dir)
        assertTrue(p.complete)
        assertEquals("webm", p.ending)
        join(p).isWhole()
    }

    @Test
    fun pictureInOneFormatAndSoundInTheOther() {
        val r = recording()
        r.whole("v", "m", "video/mp4; codecs=\"avc1.4d400a\"", source("hi.mp4"))
        r.whole("a", "m", "audio/webm; codecs=\"opus\"", source("so.webm"))
        r.place("m", 8.0, 8.0, true)
        r.finish()
        join(PageJoin.plan(r.dir).also { assertEquals("mp4", it.ending) }).isWhole()
    }

    @Test
    fun piecesOutOfOrderAndTwiceComeOutOnce() {
        for (name in listOf("hi.mp4", "vi.webm")) {
            val s = source(name)
            val r = recording(name)
            r.track("v", "m", "video/x")
            r.append("v", s.head)
            (listOf(4, 5, 6, 7) + listOf(0, 1, 2, 3, 4, 5) + listOf(2, 3)).forEach { r.append("v", s.pieces[it]) }
            r.place("m", 8.0, 8.0, true)
            r.finish()
            val p = PageJoin.plan(r.dir)
            assertEquals(name, 0.0, p.missing, 0.01)
            join(p).isWhole(sound = false)
        }
    }

    @Test
    fun aChangeOfQualityOnTheWayKeepsEverySecond() {
        val lo = source("lo.mp4"); val hi = source("hi.mp4")
        val r = recording()
        r.track("v", "m", "video/mp4; codecs=\"avc1.4d400a\"")
        r.append("v", lo.head); (0..2).forEach { r.append("v", lo.pieces[it]) }
        r.append("v", hi.head); (3..5).forEach { r.append("v", hi.pieces[it]) }
        r.append("v", lo.head); (6..7).forEach { r.append("v", lo.pieces[it]) }
        r.whole("a", "m", "audio/mp4", source("so.mp4"))
        r.place("m", 8.0, 8.0, true)
        r.finish()
        val p = PageJoin.plan(r.dir)
        assertTrue(p.complete)
        val seen = join(p)
        assertEquals(80, seen.pictures)
        assertEquals("", seen.said)
        assertEquals(8.0, seen.length, 0.3)
        assertEquals(0.0, seen.start, 0.3)
    }

    @Test
    fun timesThePlayerMovedAreMoved() {
        for ((name, sound) in listOf("hi.mp4" to "so.mp4", "vi.webm" to "so.webm")) {
            val r = recording(name)
            listOf("v" to name, "a" to sound).forEach { (id, n) ->
                val s = source(n)
                r.track(id, "m", if (id == "v") "video/x" else "audio/x")
                // Each second as its own little film that starts at a clock of its own, as a page with chapters does.
                r.append(id, s.head, 3_600.0)
                s.pieces.forEach { r.append(id, it, 3_600.0) }
            }
            r.finish()
            val p = PageJoin.plan(r.dir)
            assertEquals(8.0, p.seconds, 0.3)
            join(p).isWhole()
        }
        val s = source("hi.mp4")
        val r = recording("half")
        r.track("v", "m", "video/mp4")
        r.append("v", s.head)
        (0..3).forEach { r.append("v", s.pieces[it]) }
        (0..3).forEach { r.append("v", s.pieces[it], 4.0) }
        r.place("m", 8.0, 8.0, true)
        r.finish()
        join(PageJoin.plan(r.dir).also { assertTrue(it.complete) }).isWhole(sound = false)
    }

    @Test
    fun aHoleIsSaid() {
        val s = source("hi.mp4")
        val r = recording()
        r.track("v", "m", "video/mp4")
        r.append("v", s.head)
        listOf(0, 1, 2, 5, 6, 7).forEach { r.append("v", s.pieces[it]) }
        r.place("m", 8.0, 8.0, true)
        r.finish()
        val p = PageJoin.plan(r.dir)
        assertFalse(p.complete)
        assertEquals(2.0, p.missing, 0.2)
        assertEquals(6.0, p.seconds, 0.3)
        assertEquals("", join(p).said)
    }

    @Test
    fun stoppedEarlySaysHowFar() {
        val s = source("hi.mp4")
        val r = recording()
        r.track("v", "m", "video/mp4"); r.append("v", s.head); (0..2).forEach { r.append("v", s.pieces[it]) }
        r.place("m", 3.0, 8.0, false)
        r.finish()
        val p = PageJoin.plan(r.dir)
        assertFalse(p.complete)
        assertEquals(3.0, p.seconds, 0.3)
        assertEquals(8.0, p.length, 0.0)
        assertEquals(30, join(p).pictures)
    }

    @Test
    fun anUnfinishedPieceIsDroppedWhenThePlayerStartsOver() {
        for (name in listOf("hi.mp4", "vi.webm")) {
            val s = source(name)
            val r = recording(name)
            r.track("v", "m", "video/x"); r.append("v", s.head)
            s.pieces.forEachIndexed { i, p -> if (i == 3) r.append("v", p.copyOf(p.size * 2 / 3)); r.append("v", p) }
            r.place("m", 8.0, 8.0, true)
            r.finish()
            join(PageJoin.plan(r.dir).also { assertTrue(name, it.complete) }).isWhole(sound = false)
        }
    }

    @Test
    fun theVideoNotTheAdvertBeforeIt() {
        val lo = source("lo.mp4"); val hi = source("hi.mp4")
        val r = recording()
        r.track("ad", "one", "video/mp4"); r.append("ad", lo.head); (0..1).forEach { r.append("ad", lo.pieces[it]) }
        r.place("one", 2.0, 2.0, true)
        r.whole("v", "two", "video/mp4", hi)
        r.place("two", 8.0, 8.0, true)
        assertEquals(8.0, r.place!!.length, 0.0)
        r.finish()
        join(PageJoin.plan(r.dir)).isWhole(sound = false)
    }

    @Test
    fun soundAlone() {
        val r = recording()
        r.whole("a", "m", "audio/mp4", source("so.mp4"))
        r.place("m", 8.0, 8.0, true)
        r.finish()
        val p = PageJoin.plan(r.dir)
        assertEquals("m4a", p.ending)
        assertEquals(8.0, join(p).sound, 0.15)
    }

    @Test
    fun aFileHeldInMemoryIsKeptAsItIs() {
        val b = bytes("hi.mp4")
        val r = recording()
        r.track("f", "f", "video/mp4", b.size.toLong())
        r.append("f", b)
        r.finish()
        val p = PageJoin.plan(r.dir)
        assertTrue(p.args.isEmpty())
        assertTrue(p.out.readBytes().contentEquals(b))
        val cut = recording("cut")
        cut.track("f", "f", "video/mp4", b.size.toLong()); cut.append("f", b.copyOf(900)); cut.finish()
        assertThrows(IOException::class.java) { PageJoin.plan(cut.dir) }
    }

    @Test
    fun nothingOfAProtectedVideoIsKept() {
        val r = recording()
        r.whole("v", "m", "video/mp4", source("hi.mp4"))
        r.lock()
        assertTrue(r.locked)
        assertFalse(r.dir.exists())
        assertFalse(r.finish())
        r.whole("w", "m", "video/mp4", source("hi.mp4"))
        assertFalse(r.dir.exists())
        // Said by the file itself, should the page never ask for a key.
        val s = source("hi.mp4")
        val head = String(s.head, Charsets.ISO_8859_1).replace("avc1", "encv").toByteArray(Charsets.ISO_8859_1)
        val q = recording("q")
        q.whole("v", "m", "video/mp4", Source(head, s.pieces)); q.finish()
        assertThrows(PageJoin.Locked::class.java) { PageJoin.plan(q.dir) }
    }

    @Test
    fun aPageCannotNameAFileOrFillThePhone() {
        val r = PageRecording(File(tmp.root, "r")) { 0 }
        r.track("../../x", "m", "video/mp4\n../y")
        r.bytes("../../x", Double.NaN, true, "!!! not base64")
        r.bytes("../../x", Double.NaN, true, Base64.getEncoder().encodeToString(ByteArray(10)))
        assertEquals(listOf("0.raw"), r.dir.list()!!.toList())
        repeat(200) { r.track("t$it", "m", "video/mp4") }
        assertEquals(40, r.dir.list()!!.size)
        assertNull(r.full)
        val piece = Base64.getEncoder().encodeToString(ByteArray(700_000))
        repeat(30) { r.bytes("t1", 0.0, true, piece) }
        assertNotNull(r.full)
        assertTrue("stops soon after space runs out", r.size < 17_000_000)
        assertFalse(r.open)
    }

    @Test
    fun brokenBytesEndInAPlainAnswer() {
        val random = Random(7)
        val plain = listOf("hi.mp4", "so.mp4", "vi.webm", "so.webm")
        repeat(400) { n ->
            val b = bytes(plain[n % 4])
            repeat(1 + random.nextInt(12)) { b[random.nextInt(if (random.nextBoolean()) 1500 else b.size)] = random.nextInt(256).toByte() }
            val r = recording("f$n")
            r.track("v", "m", "video/mp4")
            r.append("v", if (random.nextInt(3) == 0) b.copyOf(random.nextInt(b.size)) else b, step = 60_000)
            if (r.finish()) try { PageJoin.plan(r.dir) } catch (e: IOException) { assertFalse(e.message.isNullOrBlank()) }
            r.dir.deleteRecursively()
        }
    }
}
