package com.antharmaya.siphon.engine

import android.app.Application
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.DataSpec
import androidx.test.core.app.ApplicationProvider
import com.antharmaya.siphon.model.InnerFile
import com.antharmaya.siphon.model.Inside
import com.antharmaya.siphon.model.Insides
import com.antharmaya.siphon.model.JobProgress
import com.antharmaya.siphon.model.Turn
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.libtorrent4j.SessionManager
import org.libtorrent4j.SessionParams
import org.libtorrent4j.SettingsPack
import org.libtorrent4j.TorrentInfo
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread
import kotlin.random.Random

/** A film is played while it is still being downloaded: against a real torrent, given slowly by a second one beside it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class PlayedWhileArrivingTest {
    private val dir = Files.createTempDirectory("t").toFile()
    private fun source() = ArrivingSource.Factory(ApplicationProvider.getApplicationContext()).createDataSource()

    private fun read(uri: String, from: Long, n: Int): ByteArray {
        val s = source()
        s.open(DataSpec.Builder().setUri(uri).setPosition(from).build())
        val out = ByteArray(n); var have = 0
        try { while (have < n) { val r = s.read(out, have, n - have); if (r == C.RESULT_END_OF_INPUT) break; have += r } } finally { s.close() }
        return out.copyOf(have)
    }

    @Test fun thePlaceSomeonePlaysComesBeforeTheRest() {
        val so = dir.resolve("libtorrent4j.so")
        javaClass.getResourceAsStream("/lib/x86_64/libtorrent4j.so")!!.use { i -> so.outputStream().use { i.copyTo(it) } }
        System.setProperty("libtorrent4j.jni.path", so.path)
        val film = Random(1).nextBytes(24 * 1024 * 1024); val note = Random(2).nextBytes(300_000)
        val seed = dir.resolve("seed/Holiday").apply { mkdirs() }
        seed.resolve("film.mkv").writeBytes(film); seed.resolve("note.txt").writeBytes(note)
        val piece = 65_536
        val all = film + note
        val sums = java.io.ByteArrayOutputStream().also { o -> for (i in all.indices step piece) o.write(MessageDigest.getInstance("SHA-1").digest(all.copyOfRange(i, minOf(i + piece, all.size)))) }.toByteArray()
        val torrent = "d4:infod5:filesld6:lengthi${film.size}e4:pathl8:film.mkveed6:lengthi${note.size}e4:pathl8:note.txteee4:name7:Holiday12:piece lengthi${piece}e6:pieces${sums.size}:".toByteArray() + sums + "ee".toByteArray()
        val giver = SessionManager()
        val kept = dir.resolve("kept"); val into = dir.resolve("into")
        val engine = TorrentEngine(kept)
        val port = java.net.ServerSocket(0).use { it.localPort }
        var stop = false
        val told = CopyOnWriteArrayList<JobProgress>()
        try {
            giver.start(TorrentEngine.quiet(SessionParams(SettingsPack().listenInterfaces("127.0.0.1:$port"))))
            val ti = TorrentInfo(torrent)
            val id = ti.infoHash().toHex()
            giver.download(ti, dir.resolve("seed"))
            while (giver.find(ti.infoHash())?.status(true)?.isSeeding != true) Thread.sleep(50)
            giver.find(ti.infoHash()).setUploadLimit(1_500_000) // sixteen seconds for all of it
            kept.mkdirs(); kept.resolve("$id.torrent").writeBytes(torrent)
            Insides.watch("j")
            // The address of the one who gives stands in the link itself, as magnet links may have it.
            val run = thread { runCatching { engine.download("magnet:?xt=urn:btih:$id&x.pe=127.0.0.1:$port", null, into, { 0 }, "j", { told += it }, {}, { stop }) } }
            Arrivals.begin("j", into) { f, at -> Insides.reins("j")?.reach(f, at) ?: 0 }
            val end = System.currentTimeMillis() + 30_000
            var inside: Inside? = null
            while (inside == null && System.currentTimeMillis() < end) { Thread.sleep(50); inside = Insides.all.value["j"]?.takeIf { it.files.isNotEmpty() } }
            assertEquals("its own name is told first", "Holiday", told.first().name)
            val f = inside!!.files.first { it.name.endsWith("film.mkv") }
            assertTrue("a note can't be played", inside.files.first { it.name == "note.txt" }.path.isEmpty())
            val uri = Arrivals.item("j", f, null).uri
            fun got() = told.lastOrNull { it.done != null }?.done ?: 0
            assertArrayEquals("the start", film.copyOf(200_000), read(uri, 0, 200_000))
            assertArrayEquals("the end, where the index is", film.copyOfRange(film.size - 100_000, film.size), read(uri, film.size - 100_000L, 100_000))
            // Dragged to the middle: it is there long before everything ahead of it could be.
            val at = 15_000_000L
            val before = got()
            assertArrayEquals("the middle", film.copyOfRange(at.toInt(), at.toInt() + 400_000), read(uri, at, 400_000))
            val cost = got() - before
            println("the middle was there after ${cost / 1024} KB of ${all.size / 1024}")
            assertTrue("$cost bytes came before the middle was there", cost < 6_000_000)
            // It ends while the film plays on: moved to where it stays, it is read from there.
            val s = source()
            s.open(DataSpec.Builder().setUri(uri).setPosition(at).build())
            assertTrue(s.read(ByteArray(10), 0, 10) > 0)
            stop = true; run.join(20_000)
            assertEquals("nobody may ask a torrent that is gone", 0L, Insides.reins("j")?.reach(0, 0) ?: 0L)
            s.close()
        } finally { stop = true; Insides.leave("j"); Arrivals.end("j"); giver.stop() }
    }

    @Test fun itIsReadFromWhereItWasSaved() {
        val work = dir.resolve("w").apply { mkdirs() }; val bytes = Random(3).nextBytes(50_000)
        work.resolve("a.mp4").writeBytes(bytes)
        var here = 20_000L
        Arrivals.begin("k", work) { _, at -> (here - at).coerceAtLeast(0) }
        val uri = Arrivals.item("k", InnerFile(0, "a.mp4", 50_000, .4f, Turn.YES, "a.mp4"), null).uri
        thread { Thread.sleep(400); here = 30_000; Thread.sleep(300)
            Arrivals.whole("k"); val kept = dir.resolve("kept.mp4"); work.resolve("a.mp4").renameTo(kept); Thread.sleep(300); Arrivals.saved("k", "a.mp4", Uri.fromFile(kept).toString()); Arrivals.end("k") }
        assertArrayEquals("not a byte is missed on the way", bytes, read(uri, 0, 60_000))
        assertArrayEquals("and later too", bytes.copyOfRange(40_000, 50_000), read(uri, 40_000, 10_000))
    }

    @Test fun oneThatWasStoppedSaysSo() {
        val uri = Arrivals.item("gone", InnerFile(0, "a.mp4", 50_000, .4f, Turn.YES, "a.mp4"), null).uri
        assertThrows(IOException::class.java) { read(uri, 0, 10) }
    }
}
