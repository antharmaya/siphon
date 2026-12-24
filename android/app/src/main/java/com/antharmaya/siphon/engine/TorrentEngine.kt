package com.antharmaya.siphon.engine

import com.antharmaya.siphon.model.row
import com.antharmaya.siphon.R
import com.antharmaya.siphon.model.say
import com.antharmaya.siphon.model.sayMany
import com.antharmaya.siphon.engine.sites.Magnets
import com.antharmaya.siphon.model.Giver
import com.antharmaya.siphon.model.Held
import com.antharmaya.siphon.model.InnerFile
import com.antharmaya.siphon.model.Inside
import com.antharmaya.siphon.model.Insides
import com.antharmaya.siphon.model.JobProgress
import com.antharmaya.siphon.model.Reins
import com.antharmaya.siphon.model.Turn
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
import org.libtorrent4j.TorrentStatus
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
                new.start(quiet(known?.apply { setSettings(settings) } ?: SessionParams(settings)))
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

    private fun info(magnet: String, seconds: Int, stop: () -> Boolean): TorrentInfo {
        val id = Magnets.id(magnet) ?: throw IOException(say(R.string.tor_no_address))
        keptFile(id).takeIf { it.isFile }?.let { f -> runCatching { TorrentInfo(f.readBytes()) }.getOrNull()?.takeIf { it.isValid }?.let { return it } }
        kept.mkdirs()
        val bytes = withSession { s ->
            // In short turns, so a person who leaves isn't kept waiting for.
            var got: ByteArray? = null
            val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds.toLong())
            while (got == null && System.nanoTime() < end && !stop()) got = s.fetchMagnet(magnet, 20, kept)
            got
        } ?: throw if (stop()) InterruptedException("Paused or cancelled") else IOException(say(R.string.tor_nobody))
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
    fun download(magnet: String, chosen: List<Int>?, dir: File, limit: () -> Int, /** The job it is for: under this name its inside is shown. */ job: String, onProgress: (JobProgress) -> Unit, onLog: (String) -> Unit, stop: () -> Boolean): List<File> {
        onLog("Finding people who share it")
        val ti = info(magnet, WAIT_SECONDS, stop)
        val fs = ti.files()
        val real = (0 until fs.numFiles()).filter { !fs.padFileAt(it) }
        onProgress(JobProgress(name = ti.name()))
        val id = Magnets.id(magnet)!!
        val steer = Steering(File(kept, "$id.reins"), real.filter { chosen == null || it + 1 in chosen }.toSet())
        fun want() = real.filter { steer.turn(it) != Turn.NO }
        if (want().isEmpty()) throw IOException(say(R.string.tor_none_chosen))
        dir.mkdirs()
        return withSession { s ->
            s.download(ti, dir, soFar(id).takeIf { it.isFile && dir.list()?.isNotEmpty() == true }, Array(fs.numFiles()) { priority(steer.turn(it)) }, people(magnet).ifEmpty { null }, TorrentFlags.UPDATE_SUBSCRIBE)
            var h: TorrentHandle? = null
            var whole = false
            try {
                val size = { want().sumOf { fs.fileSize(it) } }
                var set = -1
                var drawn = 0L
                var people = 0
                var moved = System.nanoTime()
                var last = -1L
                var most = 0
                var saved = System.nanoTime()
                var ends = 0L
                while (true) {
                    if (stop()) throw InterruptedException("Paused or cancelled")
                    h = h ?: s.find(ti.infoHash())?.also { new -> runCatching { introduce(new, magnet) } }
                    val st = h?.takeIf { it.isValid }?.status(true)
                    // Until it has read what is here, it says "nothing": that is not told on.
                    if (st != null && st.state() !in READING) {
                        val total = size()
                        if (steer.changes != set) { set = steer.changes; steer.apply(s, h!!, fs.numFiles()); Insides.steer(job, steer.also { r -> r.ask = { runCatching { h!!.forceReannounce(); h!!.forceDHTAnnounce() } } }) }
                        if (System.nanoTime() - ends > 2_000_000_000L) { ends = System.nanoTime(); runCatching { endsFirst(ti, h!!, want()) }; if (playing != 0L && System.nanoTime() - playing > WATCHED_NS) watched(false) }
                        steer.eyes = { file, at -> reach(ti, h!!, file, at) }
                        if (Insides.isWatched(job) && System.nanoTime() - drawn > 900_000_000L) { drawn = System.nanoTime(); runCatching { Insides.show(job, inside(ti, h!!, st, real, steer), st.downloadPayloadRate().toLong()) } }
                        s.downloadRateLimit(limit() * 1024)
                        if (st.errorCode().isError) throw IOException(say(R.string.tor_stopped_why, st.errorCode().message))
                        val done = st.totalWantedDone().coerceAtMost(total) // whole pieces can reach past a small file
                        if (done != last) { last = done; moved = System.nanoTime() }
                        // Said when it changes the picture, not each time someone comes or goes.
                        people = st.numPeers()
                        if (people >= maxOf(1, most * 2)) { most = people; onLog("Connected to $people ${if (people == 1) "person" else "people"} sharing it") }
                        if (System.nanoTime() - saved > TimeUnit.SECONDS.toNanos(REMEMBER_SECONDS)) { saved = System.nanoTime(); remember(s, h!!, id, false) }
                        val rate = st.downloadPayloadRate().toLong()
                        onProgress(JobProgress((done * 100.0 / total.coerceAtLeast(1)).coerceIn(0.0, 100.0), if (rate > 0) "${SiphonFormatters.formatBytes(rate)}/s" else null, done, total, if (rate > 0) (total - done).toDouble() / rate else null))
                        if (st.isFinished) { whole = true; break }
                    }
                    if (System.nanoTime() - moved > TimeUnit.SECONDS.toNanos(STALL_SECONDS)) throw IOException(say(R.string.tor_nobody_rest))
                    Thread.sleep(500)
                }
            } finally {
                // Leaving the torrent closes its files; what's on disk stays for the next time. Nobody may ask it anything after that.
                steer.eyes = null
                watched(false)
                h?.let { runCatching { it.pause(); if (whole) soFar(id).delete() else remember(s, it, id, true); s.remove(it) } }
                Insides.end(job)
                Thread.sleep(300)
            }
            want().map { File(dir, fs.filePath(it)) }.onEach { f -> if (!f.isFile) throw IOException(say(R.string.tor_not_whole, f.name)) }
        }
    }

    /** People the link itself names, by address and port. */
    private fun people(magnet: String) = Regex("[?&]x\\.pe=([^&]+)").findAll(magnet).map { java.net.URLDecoder.decode(it.groupValues[1], "UTF-8") }.take(30)
        .mapNotNull { p -> runCatching { org.libtorrent4j.TcpEndpoint(p.substringBeforeLast(':').trim('[', ']'), p.substringAfterLast(':').toInt()) }.getOrNull() }.toList()

    /** The lists of people and the plain servers a magnet link names: they aren't in the torrent's own file. */
    private fun introduce(h: TorrentHandle, magnet: String) {
        fun all(k: String) = Regex("[?&]$k(?:\\.\\d+)?=([^&]+)").findAll(magnet).map { java.net.URLDecoder.decode(it.groupValues[1], "UTF-8") }.take(30)
        val known = h.trackers().map { it.url() }.toSet()
        all("tr").filter { it !in known }.forEach { h.addTracker(org.libtorrent4j.AnnounceEntry(it)) }
        all("ws").filter { it.startsWith("http") }.forEach { h.addUrlSeed(it) }
    }

    /** What a person set for one torrent, kept beside it. Zero is no limit. */
    private class Steering(private val file: File, private val chosen: Set<Int>) : Reins {
        @Volatile var changes = 0; private set
        @Volatile var ask: () -> Unit = {}
        /** Looks into the torrent for someone who plays a file. Set only while the torrent stands: it is asked from other threads. */
        var eyes: ((Int, Long) -> Long)? = null
            set(v) { synchronized(this) { field = v } }
        override fun reach(file: Int, at: Long): Long = synchronized(this) { runCatching { eyes?.invoke(file, at) }.getOrNull() ?: 0 }
        private val turns = java.util.concurrent.ConcurrentHashMap<Int, Turn>()
        @Volatile var held = Held(upKb = UP / 1024); private set

        init {
            runCatching {
                file.readLines().forEach { l ->
                    val (k, v) = l.split('=', limit = 2)
                    when (k) { "order" -> held = held.copy(inOrder = v == "1"); "down" -> held = held.copy(downKb = v.toInt()); "up" -> held = held.copy(upKb = v.toInt()); else -> turns[k.toInt()] = Turn.valueOf(v) }
                }
            }
        }

        fun turn(i: Int): Turn = turns[i] ?: if (i in chosen) Turn.YES else Turn.NO

        fun apply(s: SessionManager, h: TorrentHandle, files: Int) {
            if (held.inOrder) h.setFlags(TorrentFlags.SEQUENTIAL_DOWNLOAD) else h.unsetFlags(TorrentFlags.SEQUENTIAL_DOWNLOAD)
            h.setDownloadLimit(held.downKb * 1024)
            // The limit for everything together must not stand in the way of this one's own.
            s.uploadRateLimit(if (held.upKb == 0) 0 else maxOf(UP, held.upKb * 1024))
            h.setUploadLimit(held.upKb * 1024)
            h.prioritizeFiles(Array(files) { priority(turn(it)) })
        }

        private fun changed() { changes++; runCatching { file.writeText((listOf("order=${if (held.inOrder) 1 else 0}", "down=${held.downKb}", "up=${held.upKb}") + turns.map { (i, t) -> "$i=$t" }).joinToString("\n")) } }
        override fun inOrder(on: Boolean) { held = held.copy(inOrder = on); changed() }
        override fun limits(downKb: Int, upKb: Int) { held = held.copy(downKb = downKb, upKb = upKb); changed() }
        override fun morePeople() = ask()
        /** The last wanted file stays: a torrent of nothing is no download. */
        override fun turn(file: Int, turn: Turn) { if (turn == Turn.NO && (chosen + turns.keys).none { it != file && turn(it) != Turn.NO }) return; turns[file] = turn; changed() }
    }

    private var before: Pair<Int, Int>? = null
    @Volatile private var playing = 0L

    /**
     * While someone watches, less is asked of each person at a time: what was asked can't be taken back, and the part
     * that is needed now would wait behind it. Afterwards they are asked for more again, which is a little faster.
     * And one slow person doesn't hold everything up: a film stood still for most of a minute for the last sixteenth
     * of a piece, with all the rest there.
     */
    private fun watched(now: Boolean) {
        if (now == (playing != 0L)) { if (now) playing = System.nanoTime(); return }
        playing = if (now) System.nanoTime() else 0L
        synchronized(lock) { session }?.applySettings(
            SettingsPack().setInteger(org.libtorrent4j.swig.settings_pack.int_types.request_queue_time.swigValue(), if (now) 1 else 3)
                .setInteger(org.libtorrent4j.swig.settings_pack.int_types.request_timeout.swigValue(), if (now) SLOW_S else 60)
                .setInteger(org.libtorrent4j.swig.settings_pack.int_types.piece_timeout.swigValue(), if (now) SLOW_S else 20),
        )
    }

    /**
     * How much of [file] is here in one piece from [at] on. What is missing from there is asked for with a deadline, the
     * library's own way for things played while they arrive: the most urgent part goes to the fastest people.
     */
    private fun reach(ti: TorrentInfo, h: TorrentHandle, file: Int, at: Long): Long {
        val fs = ti.files()
        val size = fs.fileSize(file)
        if (at >= size) return 0
        val long = ti.pieceLength().toLong()
        val from = fs.fileOffset(file) + at
        val last = ((fs.fileOffset(file) + size - 1) / long).toInt()
        var p = (from / long).toInt()
        val span = maxOf(4, (AHEAD / long).toInt())
        val enough = p + span
        while (p <= last && p <= enough && h.havePiece(p)) p++
        if (p <= last && p <= enough && before != file to p) {
            // Someone jumped to another place: what was urgent before no longer is. A finger that drags passes many
            // places on its way, and all of them would come before the one it stops at.
            val jumped = before?.let { (f, q) -> f == file && p in q..q + span } != true
            if (jumped) h.clearPieceDeadlines()
            before = file to p
            watched(true)
            // All that is asked for together comes at about the same moment, so first only what the picture needs to move.
            for ((n, q) in (p..minOf(last, if (jumped) p + FIRST else enough)).withIndex()) if (!h.havePiece(q)) h.setPieceDeadline(q, n * PACE_MS)
        }
        return (p * long - from).coerceIn(0, size - at)
    }

    /** The pieces a player reads before it shows anything: the start of a file, and its end, where many keep their index. */
    private fun ends(ti: TorrentInfo, file: Int): List<Int> {
        val fs = ti.files()
        val size = fs.fileSize(file)
        if (size <= 0) return emptyList()
        val long = ti.pieceLength().toLong()
        val a = fs.fileOffset(file)
        fun span(x: Long, y: Long) = (x / long).toInt()..((y - 1) / long).toInt()
        return (span(a, a + minOf(size, HEAD)) + span(a + maxOf(0, size - TAIL), a + size)).distinct()
    }

    /** Said again now and then: when a file's own turn changes, the library forgets what was said of its pieces. */
    private fun endsFirst(ti: TorrentInfo, h: TorrentHandle, want: List<Int>) {
        want.filter { plays(ti.files().fileName(it)) }.flatMap { ends(ti, it) }.distinct().filter { !h.havePiece(it) }.take(60)
            .forEach { if (h.piecePriority(it) != Priority.TOP_PRIORITY) h.piecePriority(it, Priority.TOP_PRIORITY) }
    }

    private fun plays(name: String) = com.antharmaya.siphon.data.LibraryItem.kindOf("", name).let { it == com.antharmaya.siphon.data.LibraryItem.Kind.VIDEO || it == com.antharmaya.siphon.data.LibraryItem.Kind.SOUND }

    /** What a person sees of a torrent from within, in words anyone knows. */
    private fun inside(ti: TorrentInfo, h: TorrentHandle, st: TorrentStatus, real: List<Int>, steer: Steering): Inside {
        val n = ti.numPieces()
        val have = h.status(TorrentHandle.QUERY_PIECES).pieces()
        val had = BooleanArray(n) { if (have.size() >= n) have.getBit(it) else h.havePiece(it) }
        val spread = h.pieceAvailability()
        // Those who answered; others are still being asked.
        val people = h.peerInfo().filter { it.client().isNotBlank() || it.progress() > 0f }.sortedByDescending { it.downSpeed() }
        val fs = ti.files()
        val done = h.fileProgress()
        val coming = coming(h)
        val cells = minOf(n, Insides.CELLS)
        val out = st.distributedCopies()
        val given = st.allTimeUpload(); val taken = st.allTimeDownload()
        fun size(b: Long) = SiphonFormatters.formatBytes(b)
        return Inside(
            map = Insides.map(n) { if (had[it]) 1f else 0f },
            common = if (spread.size == n) Insides.map(n) { if (had[it]) 1f else (spread[it] / 5f).coerceAtMost(1f) } else null,
            now = coming.map { (it.toLong() * cells / n).toInt() }.toSet(),
            says = say(R.string.pieces_here, had.count { it }, n),
            givers = people.take(40).map { p ->
                val all = p.progress() >= .999f
                Giver(p.client().ifBlank { say(R.string.someone) }.take(40), listOfNotNull(if (all) say(R.string.giver_all) else say(R.string.giver_has, (p.progress() * 100).toInt()), p.totalDownload().takeIf { it > 0 }?.let { say(R.string.giver_gave, size(it)) }, p.totalUpload().takeIf { it > 0 }?.let { say(R.string.giver_got, size(it)) }).row(), p.progress(), p.downSpeed().toLong(), p.upSpeed().toLong())
            },
            giversSay = when {
                people.isEmpty() -> say(R.string.givers_looking)
                else -> sayMany(R.plurals.people_giving, people.size, people.size, people.count { it.downSpeed() > 0 })
            }.let { who -> val rest = when { out <= 0f -> null; out < 1f -> say(R.string.out_missing, ((1 - out) * 100).toInt().coerceAtLeast(1)); out < 2f -> say(R.string.out_whole); else -> say(R.string.out_times, out.toInt()) }; listOfNotNull(who, rest).joinToString(" ") },
            lists = h.trackers().map { t -> t.url().substringAfter("://").substringBefore('/').substringBefore(':') to if (t.isVerified) true else if (t.endpoints().any { e -> e.infohashV1().let { it.fails() > 0 } }) false else null }.distinctBy { it.first },
            files = real.map { i -> InnerFile(i, fs.filePath(i).removePrefix("${ti.name()}/"), fs.fileSize(i), if (fs.fileSize(i) <= 0) 1f else (done.getOrElse(i) { 0L }.toFloat() / fs.fileSize(i)).coerceIn(0f, 1f), steer.turn(i), if (plays(fs.fileName(i))) fs.filePath(i) else "", plays(fs.fileName(i)) && ends(ti, i).all { had[it] }) },
            numbers = listOfNotNull(
                say(R.string.num_arrived) to say(R.string.n_of_n, size(st.totalWantedDone()), size(st.totalWanted())),
                say(R.string.num_coming_in) to "${size(st.downloadPayloadRate().toLong())}/s",
                say(R.string.num_given) to if (taken > 0) say(R.string.given_share, size(given), given * 100 / taken) else size(given),
                say(R.string.num_going_out) to "${size(st.uploadPayloadRate().toLong())}/s",
                say(R.string.num_known) to say(R.string.known_connected, st.listPeers(), st.numPeers()),
                say(R.string.num_pieces) to say(R.string.n_of_n, n, size(ti.pieceLength().toLong())),
                (st.totalFailedBytes() + st.totalRedundantBytes()).takeIf { it > 0 }?.let { say(R.string.num_thrown) to size(it) },
                say(R.string.num_working) to SiphonFormatters.formatDuration(st.activeDuration() / 1000.0).ifEmpty { say(R.string.a_moment) },
                say(R.string.num_address) to ti.infoHash().toHex(),
            ),
            held = steer.held,
        )
    }

    companion object {
        /**
         * Files are read and written the plain way. libtorrent's other way maps them into memory, and on Android 11 and
         * newer that brings down the phone's own file service, which looks after the folder they are in. Android then
         * stops every app with a file open there: Siphon closed seconds after a torrent began, each time it was opened.
         * The other way also puts libtorrent's own handlers on SIGSEGV and SIGBUS for the whole process, and counts every
         * mapped file as memory the app uses.
         */
        internal fun quiet(p: SessionParams): SessionParams = p.apply { setPosixDiskIO() }

        /** Which pieces are on their way. The library's own list points into memory that is given back once the list it came from is cleared up. */
        private fun coming(h: TorrentHandle): List<Int> {
            val v = org.libtorrent4j.swig.partial_piece_info_vector()
            h.swig().get_download_queue(v)
            return (0 until v.size).map { v.get(it).piece_index }.also { held = v; held = null }
        }
        @Volatile private var held: Any? = null

        // Named only when a torrent runs: the first touch loads the whole library.
        private val READING by lazy { setOf(TorrentStatus.State.CHECKING_FILES, TorrentStatus.State.CHECKING_RESUME_DATA) }
        private fun priority(t: Turn) = when (t) { Turn.FIRST -> Priority.TOP_PRIORITY; Turn.YES -> Priority.DEFAULT; Turn.NO -> Priority.IGNORE }
        private const val UP = 200 * 1024
        // Measured with an open film from real people (WatchLiveTest): 24 MB stood still for 8 s in the first minute, since all of
        // it was equally urgent and came in any order; 4 MB, asked for in short turns, not once.
        private const val AHEAD = 4L * 1024 * 1024
        private const val PACE_MS = 80
        /** Seconds one person may take over a small part while someone watches; then another is asked for it. */
        private const val SLOW_S = 3
        /** Pieces after the first one that are asked for right after a jump. */
        private const val FIRST = 3
        private const val WATCHED_NS = 120_000_000_000L
        private const val HEAD = 2L * 1024 * 1024
        private const val TAIL = 1024L * 1024
        private const val LOOK_SECONDS = 60
        private const val WAIT_SECONDS = 300
        private const val STALL_SECONDS = 600L
        private const val REMEMBER_SECONDS = 20L
        private const val LINGER_MS = 90_000L
    }
}
