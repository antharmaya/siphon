package com.antharmaya.siphon.engine.stream

import com.antharmaya.siphon.R
import com.antharmaya.siphon.model.say
import com.antharmaya.siphon.engine.Asked
import com.antharmaya.siphon.engine.LocalNetworkRefused
import com.antharmaya.siphon.engine.SegmentedDownloader
import com.antharmaya.siphon.engine.asked
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * Brings a stream's pieces into a folder, several at a time. A piece counts once it is whole, and what is known
 * about it is written down beside it, so a pause, a lost connection or a restart carries on with what is missing.
 *
 * A live stream is followed until it ends, stops moving, or [bring] is told to finish. A piece it no longer has is
 * counted as missed. A stream with an end can miss nothing: a piece that doesn't come fails the download.
 */
class StreamFetch(
    private val http: OkHttpClient,
    private val whole: SegmentedDownloader,
    private val limit: () -> Long = { 0 },
    private val free: (File) -> Long = { it.usableSpace },
    /** How long a second is. Tests run a live hour in less. */
    private val second: Long = 1_000,
) {
    /** [seconds] here, [missed] that never came, and why it stopped before its end, if it did. */
    class Had(val seconds: Double, val missed: Double, val why: String?)
    class Now(val seconds: Double, val percent: Double?, val bytes: Long, val perSecond: Long)

    /** What is kept about one piece: a line in its track's list. */
    internal class Line(val key: Long, val seconds: Double, val shift: Double, val head: String, val here: Boolean, val cut: Int = 0) {
        override fun toString() = "$key $seconds $shift ${head.ifEmpty { "-" }} ${if (here) 1 else 0} $cut"
    }

    private class Kept(val dir: File, val track: Track, live: Boolean) {
        /** Taken from a moment on, not from its start. It stays so when the stream ends before the phone is back. */
        val live = File(dir, LIVE).let { f -> if (live) f.createNewFile(); f.isFile }
        init { File(dir, KIND).writeText("${track.sound} ${track.mime}") }
        val lines = java.util.TreeMap<Long, Line>().apply { read(dir).forEach { if (!it.here || file(dir, it.key).isFile) put(it.key, it) } }
        val asked = mutableSetOf<Long>()
        var ended = false
        var due = 0L
        var end: Pair<Long, Double>? = lines.lastEntry().takeIf { this.live }?.value?.let { it.key to it.seconds }
        /** The last piece before the first one that is still wanted. */
        val from get() = synchronized(this) { lines.values.firstOrNull { !it.here }?.let { it.key - 1 } ?: end?.first }
        fun keep(l: Line) = synchronized(this) { lines[l.key] = l; File(dir, LIST).appendText("$l\n") }
        val seconds get() = synchronized(this) { lines.values.filter { it.here }.sumOf { it.seconds } }
        val missed get() = synchronized(this) { lines.values.filter { !it.here }.sumOf { it.seconds } }
    }

    fun bring(stream: Stream, dir: File, headers: Map<String, String>, asked: Asked, isCancelled: () -> Boolean = { false }, finish: () -> Boolean = { false }, onLog: (String) -> Unit = {}, onNow: (Now) -> Unit = {}): Had {
        val tracks = stream.tracks.mapIndexed { i, t -> Kept(File(dir, "t$i").apply { mkdirs() }, t, stream.live) }
        val pace = SegmentedDownloader.Pace(limit)
        val pool: ExecutorService = Executors.newFixedThreadPool(if (stream.live) 4 else 6) { r -> Thread(r, "stream").apply { isDaemon = true } }
        val calls = ConcurrentHashMap.newKeySet<Call>()
        val bytes = AtomicLong(tracks.sumOf { k -> k.dir.listFiles().orEmpty().sumOf { it.length() } })
        val part = ConcurrentHashMap<Long, Double>()
        val busy = AtomicInteger()
        val broke = AtomicReference<Throwable?>()
        var why: String? = null
        val stop = AtomicBoolean()
        var moved = System.nanoTime(); var failing = 0L
        val began = bytes.get() to System.nanoTime()
        fun take(k: Kept, p: Piece) {
            k.asked += p.key
            if (!p.here) { k.keep(Line(p.key, p.seconds, p.shift, "", false, p.cut)); onLog("The stream leaves out ${p.seconds.toInt()} seconds"); return }
            // A live piece counts as missed until it is here, so a pause knows which to ask for again.
            if (k.live) k.keep(Line(p.key, p.seconds, p.shift, "", false, p.cut))
            busy.incrementAndGet()
            pool.execute {
                try {
                    val head = p.head?.let { h -> val name = "h" + hash("${h.url} ${h.from} ${h.size}"); val f = File(k.dir, name); synchronized(k.track) { if (!f.isFile) piece(h, f, headers, asked, pace, calls, bytes, 6) }; name }.orEmpty()
                    val to = file(k.dir, p.key)
                    if (!stream.live && p.at.whole && p.head == null && p.seconds > 30) {
                        val made = File(k.dir, "whole.part")
                        whole.download(p.at.url, made, headers.filterKeys { Streams.mayCarry(it, p.at.url, asked) }, { isCancelled() || stop.get() }, asked) { now -> now.total?.takeIf { it > 0 }?.let { t -> part[p.key + k.dir.name.hashCode()] = p.seconds * now.done / t }; bytes.set(now.done) }
                        if (!made.renameTo(to)) throw IOException("The phone couldn't keep a piece")
                        part.remove(p.key + k.dir.name.hashCode())
                    } else piece(p.at, to, headers, asked, pace, calls, bytes, if (k.live) 4 else 6)
                    k.keep(Line(p.key, p.seconds, p.shift, head, true, p.cut))
                } catch (t: Throwable) {
                    if (k.live && t is IOException && t !is LocalNetworkRefused && !stop.get()) onLog("Missed ${p.seconds.toInt()} seconds: ${t.message}")
                    else if (!stop.get()) broke.compareAndSet(null, t)
                } finally { busy.decrementAndGet() }
            }
        }
        fun show() {
            val s = tracks[0].seconds + if (stream.live) 0.0 else part.values.sum() / tracks.size
            val gone = (System.nanoTime() - began.second) / 1e9
            onNow(Now(s, stream.seconds?.takeIf { it > 0 && !stream.live }?.let { t -> (tracks.sumOf { it.seconds } + part.values.sum()) * 100 / (t * tracks.size) }?.coerceIn(0.0, 100.0), bytes.get(), if (gone < 1) 0 else ((bytes.get() - began.first).coerceAtLeast(0) / gone).toLong()))
        }
        try {
            var last = 0L
            while (true) {
                if (isCancelled()) { stop.set(true); throw SegmentedDownloader.Paused() }
                broke.get()?.let { throw it }
                val now = System.nanoTime() / 1_000_000
                if (stream.live && finish()) break
                for (k in tracks) {
                    if (k.ended || now < k.due) continue
                    val r = try { k.track.read(k.from).also { failing = 0 } } catch (e: IOException) {
                        if (!stream.live || e is Protected || e is LocalNetworkRefused) throw e
                        if (failing == 0L) failing = now
                        if (now - failing > LOST * second) why = say(R.string.err_stream_stopped)
                        k.due = now + 3 * second
                        continue
                    }
                    k.ended = r.ended
                    k.due = now + (r.again * second).toLong()
                    r.pieces.forEach { p ->
                        val line = synchronized(k) { k.lines[p.key] }
                        if (p.key in k.asked || line?.here == true) return@forEach
                        if (line == null) k.end?.let { (key, long) ->
                            if (p.key < key) return@forEach
                            // The list moved on without us, as after a pause: those seconds are gone.
                            val gap = if (k.track.counted) (p.key - key - 1) * long else (p.key - key) / 1000.0 - long
                            if (gap > .5) { k.keep(Line(key + 1, gap, 0.0, "", false)); onLog("Missed ${gap.toInt()} seconds") }
                        }
                        if (k.live && (k.end?.first ?: -1) < p.key) k.end = p.key to p.seconds
                        moved = System.nanoTime()
                        take(k, p)
                    }
                    if (stream.live && !k.ended && (System.nanoTime() - moved) / 1_000_000 > maxOf(STILL, r.again * 8) * second) why = say(R.string.err_stream_stopped)
                }
                if (free(dir) < SPARE) { if (!stream.live) throw IOException(say(R.string.err_almost_full)); why = say(R.string.err_almost_full) }
                if (why != null || tracks.all { it.ended } && busy.get() == 0) break
                if (now - last > 400) { last = now; show() }
                Thread.sleep(minOf(100, second / 5))
            }
            // What is on its way still counts.
            val patience = System.nanoTime() + 20_000_000_000
            while (busy.get() > 0 && System.nanoTime() < patience) { if (isCancelled()) { stop.set(true); throw SegmentedDownloader.Paused() }; Thread.sleep(20) }
            broke.get()?.let { throw it }
            show()
        } finally {
            stop.set(true)
            pool.shutdownNow()
            calls.forEach { it.cancel() }
            // Nothing may still be writing here when the next try begins.
            runCatching { pool.awaitTermination(5, TimeUnit.SECONDS) }
        }
        if (why != null) onLog(why!!)
        if (tracks[0].seconds <= 0 && tracks[0].lines.values.none { it.here }) throw IOException(why ?: say(R.string.err_stream_empty))
        return Had(tracks[0].seconds, tracks.maxOf { it.missed }, why)
    }

    private fun piece(at: Place, to: File, headers: Map<String, String>, asked: Asked, pace: SegmentedDownloader.Pace, calls: MutableSet<Call>, bytes: AtomicLong, tries: Int) {
        val part = File(to.path + ".part")
        var n = 0
        while (true) {
            try { return once(at, part, headers, asked, pace, calls, bytes).also { if (!part.renameTo(to)) throw IOException("The phone couldn't keep a piece") } }
            catch (e: IOException) {
                val gone = e is SegmentedDownloader.HttpStatus && e.code in 400..499 && e.code != 429 && e.code != 408
                if (e is LocalNetworkRefused || ++n >= (if (gone) 3 else tries)) { part.delete(); throw e }
                Thread.sleep(minOf(8_000L, 400L shl n) * second / 1_000)
            }
        }
    }

    private fun once(at: Place, part: File, headers: Map<String, String>, asked: Asked, pace: SegmentedDownloader.Pace, calls: MutableSet<Call>, bytes: AtomicLong) {
        val q = Request.Builder().url(at.url).asked(asked)
        headers.forEach { (k, v) -> if (Streams.mayCarry(k, at.url, asked) && !k.equals("Accept-Encoding", true)) q.header(k, v) }
        if (!at.whole) q.header("Range", "bytes=${at.from}-${at.size?.let { at.from + it - 1 } ?: ""}")
        val call = http.newCall(q.build())
        calls += call
        try {
            call.execute().use { r ->
                if (!r.isSuccessful) throw SegmentedDownloader.HttpStatus(r.code, "HTTP ${r.code}")
                val from = r.body.byteStream()
                // A server that doesn't know ranges sends it all: the part that was asked for is in there.
                if (!at.whole && r.code != 206) { var skip = at.from; while (skip > 0) { val s = from.skip(skip); if (s <= 0) throw IOException("The piece is shorter than its list says"); skip -= s } }
                var had = 0L
                part.outputStream().use { out ->
                    val b = ByteArray(1 shl 16)
                    while (at.size == null || had < at.size) {
                        val got = from.read(b, 0, if (at.size == null) b.size else minOf(b.size.toLong(), at.size - had).toInt())
                        if (got < 0) break
                        out.write(b, 0, got); had += got; bytes.addAndGet(got.toLong()); pace.took(got)
                        if (had > MOST) throw IOException("A piece of the stream has no end")
                    }
                }
                if (had == 0L || at.size != null && had != at.size) { bytes.addAndGet(-had); throw IOException("A piece came cut short") }
            }
        } finally { calls -= call }
    }

    companion object {
        internal const val LIST = "list"
        private const val LIVE = "live"
        private const val KIND = "kind"

        /** What an earlier try saved of a live stream, as a stream that is over. Null when there is none. */
        internal fun left(dir: File): Stream? {
            val tracks = dir.listFiles { f -> f.isDirectory && Regex("t\\d").matches(f.name) }.orEmpty().sortedBy { it.name }
            if (tracks.isEmpty() || tracks.none { File(it, LIVE).isFile } || read(tracks[0]).none { it.here }) return null
            return Stream(tracks.map { t -> val kind = File(t, KIND).takeIf { it.isFile }?.readText().orEmpty(); Track(kind.startsWith("true"), kind.substringAfter(' ', "video/mp4"), true) { Reading(emptyList(), true) } }, false, null, null)
        }
        private const val MOST = 2L shl 30
        private const val SPARE = 400L shl 20
        /** Seconds without an answer, and without anything new, before a live stream counts as over. */
        private const val LOST = 120
        private const val STILL = 60.0
        internal fun file(dir: File, key: Long) = File(dir, "$key.p")
        internal fun read(dir: File): List<Line> = File(dir, LIST).takeIf { it.isFile }?.readLines().orEmpty().mapNotNull { l ->
            val w = l.split(' ')
            runCatching { Line(w[0].toLong(), w[1].toDouble(), w[2].toDouble(), w[3].takeIf { it != "-" }.orEmpty(), w[4] == "1", w.getOrNull(5)?.toIntOrNull() ?: 0) }.getOrNull()
        }
        private fun hash(s: String) = MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).take(8).joinToString("") { "%02x".format(it) }
    }
}
