package com.antharmaya.siphon.engine

import com.antharmaya.siphon.engine.sites.Magnets
import com.antharmaya.siphon.model.JobProgress
import com.antharmaya.siphon.model.LinkLook
import com.antharmaya.siphon.model.Picks
import com.antharmaya.siphon.model.SiphonFormatters
import org.libtorrent4j.Priority
import org.libtorrent4j.SessionManager
import org.libtorrent4j.SessionParams
import org.libtorrent4j.SettingsPack
import org.libtorrent4j.TorrentFlags
import org.libtorrent4j.TorrentHandle
import org.libtorrent4j.TorrentInfo
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Torrents and magnet links, with libtorrent (BSD) through libtorrent4j (MIT). It reads the list of
 * files first, so only the wanted ones are fetched. While files arrive it gives pieces back, as the
 * network needs; when they are here it stops, so nothing keeps running unasked.
 *
 * [kept]: where each torrent's own small file stays, so its list is there at once the next time; beside it what is
 * here already and who had the rest, so a download that was cut off goes on with the same people.
 */
class TorrentEngine(private val kept: File) {
    private val lock = Any()
    private var session: SessionManager? = null
    private var users = 0

    private var leaving: Thread? = null
    private val network get() = File(kept, "network")

    /** The connection to the network of people. It stays a little after use: between looking at a torrent and getting it lies a moment. */
    private fun <T> withSession(use: (SessionManager) -> T): T {
        val s = synchronized(lock) {
            users++
            leaving?.interrupt(); leaving = null
            session ?: SessionManager().also { new ->
                val settings = SettingsPack().connectionsLimit(150).uploadRateLimit(UP).apply { setEnableDht(true) }
                // The people met last time are asked first, instead of starting from the few everyone starts from.
                val known = network.takeIf { it.isFile }?.let { f -> runCatching { SessionParams(f.readBytes()) }.getOrNull() }
                new.start(known?.apply { setSettings(settings) } ?: SessionParams(settings))
                session = new
            }
        }
        try { return use(s) } finally {
            synchronized(lock) {
                if (--users == 0) leaving = Thread({
                    try { Thread.sleep(LINGER_MS) } catch (_: InterruptedException) { return@Thread }
                    val end = synchronized(lock) { if (users > 0 || Thread.interrupted()) return@Thread; session = null; leaving = null; s }
                    runCatching { kept.mkdirs(); network.writeBytes(end.saveState()) }
                    runCatching { end.stop() }
                }, "torrent-leaving").apply { isDaemon = true; start() }
            }
        }
    }

    private fun soFar(id: String) = File(kept, "$id.resume")

    /** Writes down what of [h] is here and who has the rest. Waits for it a moment when [wait]. */
    private fun remember(s: SessionManager, h: TorrentHandle, id: String, wait: Boolean) {
        val done = java.util.concurrent.CountDownLatch(1)
        val hear = object : org.libtorrent4j.AlertListener {
            override fun types() = intArrayOf(org.libtorrent4j.alerts.AlertType.SAVE_RESUME_DATA.swig(), org.libtorrent4j.alerts.AlertType.SAVE_RESUME_DATA_FAILED.swig())
            override fun alert(a: org.libtorrent4j.alerts.Alert<*>) {
                if (a is org.libtorrent4j.alerts.SaveResumeDataAlert && a.handle().infoHash() == h.infoHash()) runCatching {
                    val f = File(kept, "$id.new")
                    f.writeBytes(org.libtorrent4j.AddTorrentParams.writeResumeDataBuf(a.params()))
                    f.renameTo(soFar(id))
                }
                done.countDown()
                s.removeListener(this)
            }
        }
        s.addListener(hear)
        runCatching { h.saveResumeData(TorrentHandle.FLUSH_DISK_CACHE) }.onFailure { s.removeListener(hear); return }
        if (wait) done.await(4, TimeUnit.SECONDS)
    }

    private fun keptFile(id: String) = File(kept, "$id.torrent")

    /** Keeps a .torrent file and gives the magnet link that stands for it from now on. */
    fun keep(torrent: ByteArray): String {
        val ti = runCatching { TorrentInfo(torrent) }.getOrNull()?.takeIf { it.isValid && it.numFiles() > 0 } ?: throw IOException("This isn't a torrent file Siphon can read")
        val magnet = "magnet:?xt=urn:btih:${ti.infoHash().toHex()}&dn=${java.net.URLEncoder.encode(ti.name(), "UTF-8")}"
        kept.mkdirs()
        keptFile(Magnets.id(magnet)!!).writeBytes(torrent)
        return magnet
    }

    private fun info(magnet: String, seconds: Int, stop: () -> Boolean): TorrentInfo {
        val id = Magnets.id(magnet) ?: throw IOException("This magnet link is missing its address")
        keptFile(id).takeIf { it.isFile }?.let { f -> runCatching { TorrentInfo(f.readBytes()) }.getOrNull()?.takeIf { it.isValid }?.let { return it } }
        kept.mkdirs()
        val bytes = withSession { s ->
            // In short turns, so a person who leaves isn't kept waiting for.
            var got: ByteArray? = null
            val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds.toLong())
            while (got == null && System.nanoTime() < end && !stop()) got = s.fetchMagnet(magnet, 20, kept)
            got
        } ?: throw if (stop()) InterruptedException("Paused or cancelled") else IOException("Nobody is sharing this torrent right now. Try again later")
        val ti = TorrentInfo(bytes)
        keptFile(id).writeBytes(bytes)
        return ti
    }

    /** The files inside, to pick from. */
    fun look(magnet: String, stop: () -> Boolean = { false }): LinkLook = runCatching {
        val ti = info(magnet, LOOK_SECONDS, stop)
        val fs = ti.files()
        val entries = (0 until fs.numFiles()).filter { !fs.padFileAt(it) }.map { i ->
            LinkLook.Entry(i + 1, "$magnet#${i + 1}", fs.filePath(i).removePrefix("${ti.name()}/"), null, size = fs.fileSize(i))
        }
        LinkLook.Collection(ti.name(), null, entries, false, null, "files", Picks.TORRENT, magnet)
    }.getOrDefault(LinkLook.Unknown)

    /** Fetches the [chosen] files (1-based; null is all) into [dir], and gives them once each is whole. */
    fun download(magnet: String, chosen: List<Int>?, dir: File, limit: () -> Int, onProgress: (JobProgress) -> Unit, onLog: (String) -> Unit, stop: () -> Boolean): List<File> {
        onLog("Finding people who share it")
        val ti = info(magnet, WAIT_SECONDS, stop)
        val fs = ti.files()
        val want = (0 until fs.numFiles()).filter { !fs.padFileAt(it) && (chosen == null || it + 1 in chosen) }
        if (want.isEmpty()) throw IOException("None of the chosen files are in this torrent")
        dir.mkdirs()
        return withSession { s ->
            val id = Magnets.id(magnet)!!
            s.download(ti, dir, soFar(id).takeIf { it.isFile && dir.list()?.isNotEmpty() == true }, Array(fs.numFiles()) { if (it in want) Priority.DEFAULT else Priority.IGNORE }, null, TorrentFlags.UPDATE_SUBSCRIBE)
            var h: TorrentHandle? = null
            try {
                val total = want.sumOf { fs.fileSize(it) }
                var moved = System.nanoTime()
                var last = -1L
                var most = 0
                var saved = System.nanoTime()
                var whole = false
                while (true) {
                    if (stop()) throw InterruptedException("Paused or cancelled")
                    h = h ?: s.find(ti.infoHash())
                    val st = h?.takeIf { it.isValid }?.status(true)
                    if (st != null) {
                        s.downloadRateLimit(limit() * 1024)
                        if (st.errorCode().isError) throw IOException("The torrent stopped: ${st.errorCode().message}")
                        val done = st.totalWantedDone().coerceAtMost(total) // whole pieces can reach past a small file
                        if (done != last) { last = done; moved = System.nanoTime() }
                        // Said when it changes the picture, not each time someone comes or goes.
                        val people = st.numPeers()
                        if (people >= maxOf(1, most * 2)) { most = people; onLog("Connected to $people ${if (people == 1) "person" else "people"} sharing it") }
                        if (System.nanoTime() - saved > TimeUnit.SECONDS.toNanos(REMEMBER_SECONDS)) { saved = System.nanoTime(); remember(s, h!!, id, false) }
                        val rate = st.downloadPayloadRate().toLong()
                        onProgress(JobProgress((done * 100.0 / total.coerceAtLeast(1)).coerceIn(0.0, 100.0), if (rate > 0) "${SiphonFormatters.formatBytes(rate)}/s" else null, done, total, if (rate > 0) (total - done).toDouble() / rate else null))
                        if (st.isFinished) { whole = true; break }
                    }
                    if (System.nanoTime() - moved > TimeUnit.SECONDS.toNanos(STALL_SECONDS)) throw IOException("Nobody is sharing the rest of this torrent right now. What arrived is kept; try again later")
                    Thread.sleep(500)
                }
            } finally {
                // Leaving the torrent closes its files; what's on disk stays for the next time.
                h?.let { runCatching { it.pause(); if (whole) soFar(id).delete() else remember(s, it, id, true); s.remove(it) } }
                Thread.sleep(300)
            }
            want.map { File(dir, fs.filePath(it)) }.onEach { f -> if (!f.isFile) throw IOException("${f.name} didn't arrive whole") }
        }
    }

    private companion object {
        const val UP = 200 * 1024
        const val LOOK_SECONDS = 60
        const val WAIT_SECONDS = 300
        const val STALL_SECONDS = 600L
        const val REMEMBER_SECONDS = 20L
        const val LINGER_MS = 90_000L
    }
}
