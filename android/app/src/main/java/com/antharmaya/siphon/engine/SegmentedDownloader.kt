package com.antharmaya.siphon.engine

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption
import java.util.Collections
import java.util.concurrent.atomic.AtomicReference

/**
 * Multi-connection downloader for progressive files. A Kotlin port of
 * `src/siphon/download/segmented.py`; read that docstring for the reasoning.
 *
 * In short:
 *  - Dynamic segmentation: when a connection runs out of work it steals the back half of the
 *    biggest range still in flight, so one slow connection never becomes the long tail.
 *  - Adaptive parallelism: start with one connection, add one at a time only while total
 *    throughput keeps rising by at least 15%, and skip one window after each spawn so a new
 *    connection's ramp-up isn't mistaken for gain. A tail is only stolen if it is worth about
 *    3 seconds of transfer, because every steal costs the victim a fresh request.
 *  - Resume: segment progress is checkpointed to `<part>.json`. On restart, if the server's
 *    size and ETag (or Last-Modified) still match, every segment continues where it stopped.
 *
 * Pure JVM (OkHttp + java.nio), no Android imports, so it unit-tests on the host.
 */
class SegmentedDownloader(
    private val client: OkHttpClient,
    private val maxConnections: Int = 8,
    private val minSplit: Long = 2L shl 20,
    private val retries: Int = 6,
    private val adaptive: Boolean = true,
    private val initial: Int = 1,
    private val windowMs: Long = 1_500L,
    private val tickMs: Long = 250L,
    /** The most bytes a second for one download, all its connections together. 0: no limit. */
    private val limit: () -> Long = { 0 },
    private val backoff: (attempt: Int) -> Long = { a -> minOf(30_000L, 500L shl minOf(a, 6)) },
) {
    data class Probe(
        val url: String,
        val size: Long?,
        val ranges: Boolean,
        val validator: String,
        val contentType: String?,
        val contentDisposition: String?,
    )

    /** [spans]: the stretches that are here, from (inclusive) to (exclusive), when it comes over several connections. */
    data class Progress(val done: Long, val total: Long?, val connections: Int, val bytesPerSec: Long, val spans: List<Pair<Long, Long>>? = null)

    data class Outcome(val probe: Probe, val bytes: Long, val peakConnections: Int, val resumedFrom: Long)

    class RangeUnsupported : IOException("server ignored the Range header")

    /** Thrown when [isCancelled] turns true. The part file and checkpoint are kept for resume. */
    class Paused : InterruptedException("Paused")

    /**
     * Download [url] into [part]. On success [part] holds the whole file and its checkpoint is
     * deleted; the caller renames or copies it. On [Paused] both stay on disk for a later call.
     */
    fun download(
        url: String,
        part: File,
        headers: Map<String, String> = emptyMap(),
        isCancelled: () -> Boolean = { false },
        /** What someone asked for: no redirect may lead to a more local network than it (see [NetGuard]). */
        asked: Asked = Asked(url),
        onProgress: (Progress) -> Unit = {},
    ): Outcome {
        val clean = cleanHeaders(headers)
        part.parentFile?.mkdirs()
        val probe = probe(url, clean, asked)
        val pace = Pace(limit)
        val useMulti = probe.ranges && probe.size != null && probe.size > minSplit && maxConnections > 1
        if (useMulti) {
            try {
                return multi(probe, part, clean, asked, pace, isCancelled, onProgress)
            } catch (_: RangeUnsupported) {
                stateFile(part).delete()
                part.delete()
            }
        }
        return single(probe, part, clean, asked, pace, isCancelled, onProgress)
    }

    /** Holds a download to its speed limit: after each read, whoever is ahead of the clock waits a moment. */
    internal class Pace(private val limit: () -> Long) {
        private var free = System.nanoTime()

        fun took(bytes: Int) {
            val most = limit()
            if (most <= 0) return
            val wait = synchronized(this) {
                val now = System.nanoTime()
                free = maxOf(free, now - 200_000_000L) + bytes * 1_000_000_000L / most
                free - now
            }
            if (wait > 0) Thread.sleep(minOf(wait / 1_000_000, 2_000L))
        }
    }

    // ------------------------------------------------------------------ probing

    fun probe(url: String, headers: Map<String, String>, asked: Asked = Asked(url)): Probe {
        val req = Request.Builder().url(url).asked(asked).get().apply {
            headers.forEach { (k, v) -> header(k, v) }
            header("Range", "bytes=0-0")
        }.build()
        client.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw HttpStatus(r.code, "HTTP ${r.code} ${r.message}")
            val final = r.request.url.toString()
            val validator = r.header("ETag") ?: r.header("Last-Modified") ?: ""
            val ct = r.header("Content-Type")
            val cd = r.header("Content-Disposition")
            val m = CONTENT_RANGE.find(r.header("Content-Range") ?: "")
            if (r.code == 206 && m != null && m.groupValues[3] != "*") {
                return Probe(final, m.groupValues[3].toLong(), true, validator, ct, cd)
            }
            val len = r.header("Content-Length")?.toLongOrNull()
            return Probe(final, len, false, validator, ct, cd)
        }
    }

    // --------------------------------------------------------- multi-connection

    private fun multi(
        probe: Probe,
        part: File,
        headers: Map<String, String>,
        asked: Asked,
        pace: Pace,
        isCancelled: () -> Boolean,
        onProgress: (Progress) -> Unit,
    ): Outcome {
        val size = probe.size!!
        val plan = loadState(part, probe)?.let { SegmentPlan(it.toMutableList(), minSplit) }
            ?: run {
                RandomAccessFile(part, "rw").use { it.setLength(size) } // preallocate
                SegmentPlan.split(size, maxConnections, minSplit)
            }
        val resumedFrom = plan.doneBytes()

        val failure = AtomicReference<Throwable?>(null)
        val calls = Collections.synchronizedSet(mutableSetOf<Call>())
        val stopFlag = java.util.concurrent.atomic.AtomicBoolean(false)
        val threads = mutableListOf<Thread>()

        FileChannel.open(part.toPath(), StandardOpenOption.WRITE).use { channel ->
            fun worker() {
                try {
                    while (!stopFlag.get()) {
                        val seg = plan.claim() ?: break
                        try {
                            fetchSegment(probe.url, headers, asked, pace, seg, plan, channel, calls) { stopFlag.get() }
                        } finally {
                            plan.release(seg)
                        }
                    }
                } catch (t: Throwable) {
                    if (!stopFlag.get()) failure.compareAndSet(null, t)
                    stopFlag.set(true)
                }
            }

            fun spawn() {
                val t = Thread(::worker, "siphon-seg-${threads.size}").apply { isDaemon = true; start() }
                threads += t
            }

            fun live() = threads.count { it.isAlive }

            repeat(if (adaptive) minOf(initial, maxConnections) else maxConnections) { spawn() }
            var peak = live()
            var growing = adaptive
            var baseline: Double? = null
            var settle = 1
            var lastBytes = plan.doneBytes()
            var lastWindow = System.nanoTime()
            var lastTickBytes = lastBytes
            var lastTick = lastWindow
            var lastSave = lastWindow

            try {
                while (threads.any { it.isAlive }) {
                    Thread.sleep(tickMs)
                    if (isCancelled()) {
                        stopFlag.set(true)
                        throw Paused()
                    }
                    failure.get()?.let { throw it }
                    val now = System.nanoTime()
                    val done = plan.doneBytes()
                    val tickRate = ((done - lastTickBytes) * 1e9 / maxOf(1L, now - lastTick)).toLong()
                    lastTick = now; lastTickBytes = done
                    onProgress(Progress(done, size, live(), tickRate, plan.snapshot().map { it.start to it.pos }))
                    if (now - lastSave >= 500_000_000L) {
                        saveState(part, probe, plan.snapshot()); lastSave = now
                    }
                    if (now - lastWindow < windowMs * 1_000_000L) continue

                    val rate = (done - lastBytes) * 1e9 / (now - lastWindow)
                    lastBytes = done; lastWindow = now
                    val alive = maxOf(1, live())
                    plan.stealFloor = maxOf(2 * minSplit, (3 * rate / alive).toLong())
                    if (settle > 0) { settle--; continue } // fresh connection still ramping up
                    val left = plan.remainingBytes()
                    if (growing && alive < maxConnections && left > 4 * plan.stealFloor) {
                        if (baseline == null || rate > baseline * 1.15) {
                            baseline = rate
                            spawn() // the last connection paid for itself; probe one more
                            peak = maxOf(peak, live())
                            settle = 1
                        } else {
                            growing = false // plateau: the link, not the connection, is the limit
                        }
                    }
                }
                failure.get()?.let { throw it }
            } catch (t: Throwable) {
                stopFlag.set(true)
                synchronized(calls) { calls.forEach { it.cancel() } }
                threads.forEach { it.join(5_000) }
                throw t
            } finally {
                saveState(part, probe, plan.snapshot())
            }

            val missing = plan.remainingBytes()
            if (missing > 0) throw IOException("$missing bytes still missing after all retries")
            stateFile(part).delete()
            onProgress(Progress(size, size, 0, 0))
            return Outcome(probe, size, peak, resumedFrom)
        }
    }

    private fun fetchSegment(
        url: String,
        headers: Map<String, String>,
        asked: Asked,
        pace: Pace,
        seg: SegmentPlan.Segment,
        plan: SegmentPlan,
        channel: FileChannel,
        calls: MutableSet<Call>,
        stopped: () -> Boolean,
    ) {
        var attempt = 0
        val buf = ByteArray(64 * 1024)
        while (plan.remaining(seg) > 0 && !stopped()) {
            val (from, to) = plan.window(seg)
            val call = client.newCall(
                Request.Builder().url(url).asked(asked).get().apply {
                    headers.forEach { (k, v) -> header(k, v) }
                    header("Range", "bytes=$from-$to")
                }.build(),
            )
            calls += call
            try {
                call.execute().use { r ->
                    if (r.code == 200) throw RangeUnsupported() // offsets would be wrong
                    if (!r.isSuccessful) throw HttpStatus(r.code, "HTTP ${r.code} on range $from-$to")
                    r.body.byteStream().use { input ->
                        while (!stopped()) {
                            val n = input.read(buf)
                            if (n < 0) break
                            // End may have been stolen mid-stream; write only what is still ours.
                            if (!plan.write(seg, buf, n, channel)) break
                            attempt = 0
                            pace.took(n)
                        }
                    }
                }
            } catch (e: RangeUnsupported) {
                throw e
            } catch (e: LocalNetworkRefused) {
                throw e
            } catch (e: IOException) {
                if (stopped()) return
                attempt++
                val code = (e as? HttpStatus)?.code
                if (attempt > retries || code in FATAL) throw e
                Thread.sleep(backoff(attempt))
            } finally {
                calls -= call
            }
        }
    }

    // ------------------------------------------------------------ single stream

    private fun single(
        probe: Probe,
        part: File,
        headers: Map<String, String>,
        asked: Asked,
        pace: Pace,
        isCancelled: () -> Boolean,
        onProgress: (Progress) -> Unit,
    ): Outcome {
        var have = if (probe.ranges && part.exists()) part.length() else 0L
        if (probe.size != null && have > probe.size) have = 0L
        val resumedFrom = have
        var attempt = 0
        val buf = ByteArray(64 * 1024)
        while (true) {
            val req = Request.Builder().url(probe.url).asked(asked).get().apply {
                headers.forEach { (k, v) -> header(k, v) }
                if (have > 0) header("Range", "bytes=$have-")
            }.build()
            try {
                client.newCall(req).execute().use { r: Response ->
                    if (r.code == 416 && have > 0 && have == probe.size) return@use
                    if (!r.isSuccessful) throw HttpStatus(r.code, "HTTP ${r.code} ${r.message}")
                    if (have > 0 && r.code != 206) have = 0
                    var lastTick = System.nanoTime()
                    var lastBytes = have
                    java.io.FileOutputStream(part, have > 0).use { out ->
                        r.body.byteStream().use { input ->
                            while (true) {
                                if (isCancelled()) throw Paused()
                                val n = input.read(buf)
                                if (n < 0) break
                                out.write(buf, 0, n)
                                have += n
                                pace.took(n)
                                val now = System.nanoTime()
                                if (now - lastTick >= tickMs * 1_000_000L) {
                                    val bps = ((have - lastBytes) * 1e9 / (now - lastTick)).toLong()
                                    onProgress(Progress(have, probe.size, 1, bps))
                                    lastTick = now; lastBytes = have
                                }
                            }
                        }
                    }
                }
                break
            } catch (e: Paused) {
                throw e
            } catch (e: LocalNetworkRefused) {
                throw e
            } catch (e: IOException) {
                attempt++
                val code = (e as? HttpStatus)?.code
                if (attempt > retries || !probe.ranges || code in FATAL) throw e
                have = part.length()
                Thread.sleep(backoff(attempt))
            }
        }
        if (probe.size != null && have != probe.size) throw IOException("got $have bytes, expected ${probe.size}")
        onProgress(Progress(have, probe.size ?: have, 0, 0))
        return Outcome(probe, have, 1, resumedFrom)
    }

    // -------------------------------------------------------------------- state

    @Serializable
    private data class State(
        val url: String,
        val size: Long?,
        val validator: String,
        val saved: Long,
        val segments: List<List<Long>>,
    )

    private fun saveState(part: File, probe: Probe, segs: List<SegmentPlan.Segment>) {
        val st = State(probe.url, probe.size, probe.validator, System.currentTimeMillis(), segs.map { listOf(it.start, it.end, it.pos) })
        val tmp = File(part.path + ".json.tmp")
        tmp.writeText(JSON.encodeToString(State.serializer(), st))
        if (!tmp.renameTo(stateFile(part))) {
            stateFile(part).delete()
            tmp.renameTo(stateFile(part))
        }
    }

    private fun loadState(part: File, probe: Probe): List<SegmentPlan.Segment>? {
        val sf = stateFile(part)
        if (!sf.exists() || !part.exists()) return null
        val st = runCatching { JSON.decodeFromString(State.serializer(), sf.readText()) }.getOrNull() ?: return null
        // File changed on the server: partial bytes are garbage.
        if (st.size != probe.size || st.validator != probe.validator) return null
        return st.segments.map { SegmentPlan.Segment(it[0], it[1], it[2]) }
    }

    class HttpStatus(val code: Int, message: String) : IOException(message)

    companion object {
        private val CONTENT_RANGE = Regex("""bytes\s+(\d+)-(\d+)/(\d+|\*)""")
        private val HOP_HEADERS = setOf("range", "accept-encoding", "host", "content-length", "connection", "if-range")
        private val FATAL = setOf(401, 403, 404, 410)
        private val JSON = Json { ignoreUnknownKeys = true }

        fun stateFile(part: File): File = File(part.path + ".json")

        fun cleanHeaders(headers: Map<String, String>): Map<String, String> =
            headers.filterKeys { it.lowercase() !in HOP_HEADERS && !it.startsWith(":") } +
                ("Accept-Encoding" to "identity") // byte offsets must be offsets into the real file
    }
}

/**
 * The bookkeeping half of [SegmentedDownloader]: which byte ranges exist, who is working on
 * which, and how an idle worker steals half of the biggest range in flight. All methods are
 * synchronized on the plan, so workers on several threads can share one.
 */
class SegmentPlan(private val segs: MutableList<Segment>, private val minSplit: Long) {
    /** [end] is inclusive and may shrink while in flight when another worker steals the tail. */
    class Segment(val start: Long, var end: Long, var pos: Long, var active: Boolean = false) {
        val remaining: Long get() = maxOf(0L, end - pos + 1)
    }

    @Volatile var stealFloor: Long = 2 * minSplit

    @Synchronized fun claim(): Segment? {
        segs.firstOrNull { !it.active && it.remaining > 0 }?.let { it.active = true; return it }
        // Nothing idle: steal the back half of the biggest in-flight segment.
        val victim = segs.filter { it.active }.maxByOrNull { it.remaining } ?: return null
        if (victim.remaining < stealFloor) return null
        val mid = victim.pos + victim.remaining / 2
        val new = Segment(mid, victim.end, mid, active = true)
        victim.end = mid - 1
        segs += new
        return new
    }

    @Synchronized fun release(seg: Segment) { seg.active = false }

    @Synchronized fun remaining(seg: Segment): Long = seg.remaining

    @Synchronized fun window(seg: Segment): Pair<Long, Long> = seg.pos to seg.end

    /**
     * Write up to [n] bytes of [buf] at the segment's position, clipped to what is still the
     * segment's. Returns false once the segment is complete (or its tail was stolen).
     */
    @Synchronized fun write(seg: Segment, buf: ByteArray, n: Int, channel: FileChannel): Boolean {
        val take = minOf(n.toLong(), seg.remaining).toInt()
        if (take <= 0) return false
        val bb = ByteBuffer.wrap(buf, 0, take)
        var at = seg.pos
        while (bb.hasRemaining()) at += channel.write(bb, at)
        seg.pos += take
        return seg.remaining > 0
    }

    @Synchronized fun doneBytes(): Long = segs.sumOf { it.pos - it.start }

    @Synchronized fun remainingBytes(): Long = segs.sumOf { it.remaining }

    @Synchronized fun snapshot(): List<Segment> = segs.map { Segment(it.start, it.end, it.pos) }

    companion object {
        fun split(size: Long, parts: Int, minSplit: Long): SegmentPlan {
            val step = (size + parts - 1) / parts
            val segs = mutableListOf<Segment>()
            var s = 0L
            while (s < size) {
                segs += Segment(s, minOf(s + step, size) - 1, s)
                s += step
            }
            return SegmentPlan(segs, minSplit)
        }
    }
}
