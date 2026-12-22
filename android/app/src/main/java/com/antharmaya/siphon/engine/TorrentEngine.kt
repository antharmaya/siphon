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
 * [kept]: where each torrent's own small file stays, so its list is there at once the next time.
 */
class TorrentEngine(private val kept: File) {
    private val lock = Any()
    private var session: SessionManager? = null
    private var users = 0

    private fun <T> withSession(use: (SessionManager) -> T): T {
        val s = synchronized(lock) {
            users++
            session ?: SessionManager().also { new ->
                new.start(SessionParams(SettingsPack().connectionsLimit(150).uploadRateLimit(UP).apply { setEnableDht(true) }))
                session = new
            }
        }
        try { return use(s) } finally {
            synchronized(lock) { if (--users == 0) { session = null; runCatching { s.stop() } } }
        }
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
            s.download(ti, dir, null, Array(fs.numFiles()) { if (it in want) Priority.DEFAULT else Priority.IGNORE }, null, TorrentFlags.UPDATE_SUBSCRIBE)
            var h: TorrentHandle? = null
            try {
                val total = want.sumOf { fs.fileSize(it) }
                var moved = System.nanoTime()
                var last = -1L
                var people = -1
                while (true) {
                    if (stop()) throw InterruptedException("Paused or cancelled")
                    h = h ?: s.find(ti.infoHash())
                    val st = h?.takeIf { it.isValid }?.status(true)
                    if (st != null) {
                        s.downloadRateLimit(limit() * 1024)
                        if (st.errorCode().isError) throw IOException("The torrent stopped: ${st.errorCode().message}")
                        val done = st.totalWantedDone().coerceAtMost(total) // whole pieces can reach past a small file
                        if (done != last) { last = done; moved = System.nanoTime() }
                        if (st.numPeers() != people) { people = st.numPeers(); if (people > 0) onLog("Connected to $people ${if (people == 1) "person" else "people"} sharing it") }
                        val rate = st.downloadPayloadRate().toLong()
                        onProgress(JobProgress((done * 100.0 / total.coerceAtLeast(1)).coerceIn(0.0, 100.0), if (rate > 0) "${SiphonFormatters.formatBytes(rate)}/s" else null, done, total, if (rate > 0) (total - done).toDouble() / rate else null))
                        if (st.isFinished) break
                    }
                    if (System.nanoTime() - moved > TimeUnit.SECONDS.toNanos(STALL_SECONDS)) throw IOException("Nobody is sharing the rest of this torrent right now. What arrived is kept; try again later")
                    Thread.sleep(500)
                }
            } finally {
                // Leaving the torrent closes its files; what's on disk stays for the next time.
                h?.let { runCatching { it.pause(); s.remove(it) } }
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
    }
}
