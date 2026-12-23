package com.antharmaya.siphon.engine

import org.junit.Assert.assertEquals
import org.junit.Test
import org.libtorrent4j.SessionManager
import org.libtorrent4j.SessionParams
import org.libtorrent4j.SettingsPack
import org.libtorrent4j.TorrentInfo
import java.nio.file.Files
import java.security.MessageDigest
import kotlin.random.Random

/**
 * A torrent reads file data, then Java meets an ordinary error. When the torrent library has taken over the process's
 * signals, the whole process ends here; no assertion can say it more clearly. That it is the plain way with files
 * also keeps the phone's file service standing, which only a phone can show: see scripts/phone-walk.sh.
 */
class TorrentKeepsOffSignalsTest {
    private fun lengthOf(r: java.util.concurrent.atomic.AtomicReference<String>): Int = r.get().length

    @Test fun theProcessOutlivesATorrent() {
        val dir = Files.createTempDirectory("t").toFile()
        val so = dir.resolve("libtorrent4j.so")
        javaClass.getResourceAsStream("/lib/x86_64/libtorrent4j.so")!!.use { i -> so.outputStream().use { i.copyTo(it) } }
        System.setProperty("libtorrent4j.jni.path", so.path)
        val bytes = Random(1).nextBytes(3_000_000) // smaller files never go through memory
        dir.resolve("f.bin").writeBytes(bytes)
        val piece = 16_384
        val sums = bytes.toList().chunked(piece).flatMap { MessageDigest.getInstance("SHA-1").digest(it.toByteArray()).toList() }.toByteArray()
        val torrent = "d4:infod6:lengthi${bytes.size}e4:name5:f.bin12:piece lengthi${piece}e6:pieces${sums.size}:".toByteArray() + sums + "ee".toByteArray()
        val s = SessionManager()
        try {
            s.start(TorrentEngine.quiet(SessionParams(SettingsPack())))
            val ti = TorrentInfo(torrent)
            s.download(ti, dir)
            val end = System.currentTimeMillis() + 20_000
            var here = 0f
            while (here < 1f && System.currentTimeMillis() < end) { Thread.sleep(50); here = s.find(ti.infoHash())?.status(true)?.progress() ?: 0f }
            assertEquals("the file that is there is recognised", 1f, here)
            // Compiled code learns through SIGSEGV that something is null, and Java makes an ordinary error of it.
            val some = java.util.concurrent.atomic.AtomicReference("four")
            var n = 0L
            repeat(3_000_000) { n += lengthOf(some) }
            assertEquals(12_000_000L, n)
            some.set(null)
            assertEquals("an ordinary error, and the process is still here", "caught", try { lengthOf(some); "nothing" } catch (_: NullPointerException) { "caught" })
        } finally { s.stop() }
    }
}
