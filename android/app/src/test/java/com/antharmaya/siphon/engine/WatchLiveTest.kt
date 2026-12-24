package com.antharmaya.siphon.engine

import android.app.Application
import androidx.media3.common.C
import androidx.media3.datasource.DataSpec
import androidx.test.core.app.ApplicationProvider
import com.antharmaya.siphon.model.Insides
import com.antharmaya.siphon.model.JobProgress
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/**
 * An open film from real people, watched while it arrives: how long until it starts, and how long it stands still in
 * its first minute. Over the network, so only with SIPHON_LIVE=1; it prints numbers and judges nothing.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class WatchLiveTest {
    private val magnet = "magnet:?xt=urn:btih:dd8255ecdc7ca55fb0bbf81323d87062db1f6d1c&tr=udp%3A%2F%2Ftracker.opentrackr.org%3A1337"
    private val perSecond = 263.3 * 1024 * 1024 / 634

    @Test fun theFirstMinute() = live { base -> repeat(3) { watch(base.resolve("$it"), "watch$it") } }

    /** Someone drags to a place far ahead: how long until there is enough to go on. */
    @Test fun aJump() = live { base -> repeat(3) { jump(base.resolve("j$it"), "jump$it") } }

    private fun live(what: (java.io.File) -> Unit) {
        assumeTrue(System.getenv("SIPHON_LIVE") == "1")
        val base = Files.createTempDirectory(java.io.File(System.getProperty("user.dir"), "build").toPath(), "watch").toFile()
        val so = base.resolve("libtorrent4j.so")
        javaClass.getResourceAsStream("/lib/x86_64/libtorrent4j.so")!!.use { i -> so.outputStream().use { i.copyTo(it) } }
        System.setProperty("libtorrent4j.jni.path", so.path)
        try { what(base) } finally { base.deleteRecursively() }
    }

    private fun jump(dir: java.io.File, job: String) {
        var stop = false
        val told = CopyOnWriteArrayList<JobProgress>()
        Insides.watch(job)
        val into = dir.resolve("into")
        // No faster than a phone was seen to be.
        val run = thread { runCatching { TorrentEngine(dir.resolve("kept")).download(magnet, null, into, { 1700 }, job, { told += it }, {}, { stop }) }.onFailure { if (!stop) println("  failed: $it") } }
        Arrivals.begin(job, into) { f, at -> Insides.reins(job)?.reach(f, at) ?: 0 }
        try {
            val end = System.nanoTime() + 90_000_000_000L
            while (System.nanoTime() < end && (told.lastOrNull()?.percent ?: 0.0) < 3) Thread.sleep(100)
            val f = Insides.all.value[job]?.files?.firstOrNull { it.path.isNotEmpty() } ?: return println("nobody there")
            val uri = Arrivals.item(job, f, null).uri
            val factory = ArrivingSource.Factory(ApplicationProvider.getApplicationContext())
            /** Reads from a place, as the player does, for as long as it is left to. */
            fun reads(from: Long, forMs: Long, marks: List<Long> = emptyList()): List<Double> {
                val s = factory.createDataSource(); s.open(DataSpec.Builder().setUri(uri).setPosition(from).build())
                val t0 = System.nanoTime(); val at = CopyOnWriteArrayList<Double>(); val b = ByteArray(65_536)
                val t = thread { runCatching { var got = 0L; while (at.size < maxOf(1, marks.size)) { val n = s.read(b, 0, b.size); if (n < 0) break; got += n; while (at.size < marks.size && got >= marks[at.size]) at += (System.nanoTime() - t0) / 1e9 } } }
                t.join(forMs); t.interrupt(); t.join(2_000); s.close(); return at
            }
            reads(0, 8_000)
            val here = ArrayList<String>()
            for (to in listOf(.55, .80)) {
                // The finger passes these on its way.
                for (k in 1..6) reads((f.size * (to - .25 + .04 * k)).toLong(), 120)
                val rate = told.last().speed
                here += "to %.0f%%: %s (%s)".format(to * 100, reads((f.size * to).toLong(), 40_000, listOf(1.0, 3.0, 6.0, 11.0).map { (it * perSecond).toLong() }).joinToString { "%.1f".format(it) }, rate)
                Thread.sleep(3_000)
            }
            println("JUMP: seconds until 1, 3, 6 and 11 s of film are there, %s, whole %.0f%%, %s".format(here.joinToString("; "), told.last().percent ?: 0.0, Insides.all.value[job]?.giversSay?.take(9)))
        } finally { stop = true; run.join(15_000); Arrivals.end(job); Insides.leave(job); dir.deleteRecursively() }
    }

    private fun watch(dir: java.io.File, job: String) {
        var stop = false
        val told = CopyOnWriteArrayList<JobProgress>()
        Insides.watch(job)
        val into = dir.resolve("into")
        val run = thread { runCatching { TorrentEngine(dir.resolve("kept")).download(magnet, null, into, { 0 }, job, { told += it }, {}, { stop }) }.onFailure { if (!stop) println("  failed: $it") } }
        Arrivals.begin(job, into) { f, at -> Insides.reins(job)?.reach(f, at) ?: 0 }
        try {
            val end = System.nanoTime() + 90_000_000_000L
            while (System.nanoTime() < end && (told.lastOrNull()?.percent ?: 0.0) < 3) Thread.sleep(100)
            val f = Insides.all.value[job]?.files?.firstOrNull { it.path.isNotEmpty() } ?: return println("nobody there")
            val s = ArrivingSource.Factory(ApplicationProvider.getApplicationContext()).createDataSource()
            s.open(DataSpec.Builder().setUri(Arrivals.item(job, f, null).uri).build())
            val t0 = System.nanoTime(); fun now() = (System.nanoTime() - t0) / 1e9
            var got = 0L; var played = 0.0; var began = -1.0; var still = 0.0; var stops = 0; var runs = false; var last = 0.0
            val b = ByteArray(65_536)
            val reader = thread { runCatching { while (true) { if (got / perSecond - played < 50) { val n = s.read(b, 0, b.size); if (n == C.RESULT_END_OF_INPUT) break; got += n } else Thread.sleep(50) } } }
            while (now() < 60) {
                Thread.sleep(50)
                val t = now(); val here = got / perSecond
                if (runs) { played += t - last; if (played >= here) { played = here; runs = false; stops++ } }
                else { if (began >= 0) still += t - last; if (here - played >= if (began < 0) 1.0 else 2.0) { runs = true; if (began < 0) began = t } }
                last = t
            }
            println("WATCH: starts after %.1f s, stands still %.1f s in %d stops, whole %.0f%%, %s".format(began, still, stops, told.last().percent ?: 0.0, Insides.all.value[job]?.giversSay?.take(9)))
            reader.interrupt()
        } finally { stop = true; run.join(15_000); Arrivals.end(job); Insides.leave(job); dir.deleteRecursively() }
    }
}
