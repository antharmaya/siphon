package com.antharmaya.siphon.engine

import com.antharmaya.siphon.R
import com.antharmaya.siphon.model.say
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.RemoteException
import com.antharmaya.siphon.engine.sites.Magnets
import com.antharmaya.siphon.model.Inside
import com.antharmaya.siphon.model.Insides
import com.antharmaya.siphon.model.JobProgress
import com.antharmaya.siphon.model.LinkLook
import com.antharmaya.siphon.model.Picks
import com.antharmaya.siphon.model.Reins
import com.antharmaya.siphon.model.Turn
import java.io.File
import java.io.IOException
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * Torrents as the rest of the app knows them. The work happens in [TorrentService], a process of its own. When that one
 * goes down the app stays, and the torrent goes on from what was written down last; only when it keeps going down with
 * the same torrent is that said.
 */
class Torrents(private val door: Door, /** Shared with the other process: the torrents' own small files. */ private val kept: File) {
    constructor(context: Context) : this(Binding(context.applicationContext), File(context.filesDir, "torrents"))

    /** The way to the other process. [open] waits until it is there; each needs its [close]. */
    interface Door {
        fun open(): ITorrents
        fun close()
    }

    /** [how] null: the other process went down. */
    private class End(val how: String?, val text: String = "")

    private open class Ears(val end: LinkedBlockingQueue<End>) : ITorrentsSay.Stub() {
        override fun progress(json: String) {}
        override fun log(line: String) {}
        override fun ready() {}
        override fun inside(packed: String, rate: Long) {}
        override fun ended(how: String, packed: String) { end.offer(End(how, runCatching { Parcels.open(packed) }.getOrDefault(""))) }
    }

    /** Asks for one thing and waits for how it ends. [meanwhile] runs a few times a second. */
    private fun ask(stop: () -> Boolean, id: String, ears: Ears, start: (ITorrents) -> Unit, meanwhile: (ITorrents) -> Unit = {}): End {
        val t = try { door.open() } catch (e: IOException) { door.close(); throw e }
        val fell = IBinder.DeathRecipient { ears.end.offer(End(null)) }
        try {
            t.asBinder().linkToDeath(fell, 0)
            start(t)
            var told = 0L
            while (true) {
                ears.end.poll(300, TimeUnit.MILLISECONDS)?.let { return it }
                if (stop()) {
                    if (told == 0L) { told = System.nanoTime(); t.stop(id) }
                    // It writes down what is here first. A process that doesn't get to it isn't waited for.
                    else if (System.nanoTime() - told > TimeUnit.SECONDS.toNanos(LEAVE_SECONDS)) return End("stopped")
                } else meanwhile(t)
            }
        } catch (_: RemoteException) {
            return End(null)
        } finally {
            runCatching { t.asBinder().unlinkToDeath(fell, 0) }
            door.close()
        }
    }

    /** Keeps a .torrent file and gives the magnet link that stands for it from now on. */
    fun keep(torrent: ByteArray): String {
        val t = TorrentFile.read(torrent) ?: throw IOException(say(R.string.tor_unreadable))
        val magnet = "magnet:?xt=urn:btih:${t.id}&dn=${java.net.URLEncoder.encode(t.name, "UTF-8")}"
        kept.mkdirs()
        File(kept, "${Magnets.id(magnet)!!}.torrent").writeBytes(torrent)
        return magnet
    }

    /** The files inside, to pick from. */
    fun look(magnet: String, stop: () -> Boolean = { false }): LinkLook {
        repeat(2) {
            val id = "look-${System.nanoTime()}"
            val ears = Ears(LinkedBlockingQueue())
            val e = try { ask(stop, id, ears, { it.look(id, magnet, ears) }) } catch (_: IOException) { return LinkLook.Unknown }
            if (e.how != null) return if (e.how == "done" && e.text.isNotEmpty()) read(e.text, magnet) else LinkLook.Unknown
        }
        return LinkLook.Unknown
    }

    private fun read(text: String, magnet: String): LinkLook = runCatching {
        val l = Parcels.json.decodeFromString(Listing.serializer(), text)
        LinkLook.Collection(l.title, null, l.files.map { LinkLook.Entry(it.index, "$magnet#${it.index}", it.name, null, size = it.size) }, false, null, "files", Picks.TORRENT, l.link ?: magnet)
    }.getOrDefault(LinkLook.Unknown)

    /** Fetches the [chosen] files (1-based; null is all) into [dir], and gives them once each is whole. */
    fun download(magnet: String, chosen: List<Int>?, dir: File, limit: () -> Int, job: String, onProgress: (JobProgress) -> Unit, onLog: (String) -> Unit, stop: () -> Boolean): List<File> {
        if (Magnets.id(magnet) == null) throw IOException(say(R.string.tor_no_address))
        // Asked afresh each time: when that process went down and came back, it is another one that answers.
        Arrivals.begin(job, dir) { file, at -> Insides.reins(job)?.reach(file, at) ?: 0 }
        val falls = ArrayDeque<Long>()
        while (true) {
            var at: ITorrents? = null
            val ears = object : Ears(LinkedBlockingQueue()) {
                override fun progress(json: String) { runCatching { onProgress(Parcels.json.decodeFromString(JobProgress.serializer(), json)) } }
                override fun log(line: String) = onLog(line)
                override fun ready() { at?.let { Insides.steer(job, Far(it, job)) } }
                override fun inside(packed: String, rate: Long) { runCatching { Insides.show(job, Parcels.json.decodeFromString(Inside.serializer(), Parcels.open(packed)), rate) } }
            }
            var kb = limit()
            var seen = false
            val e = try {
                ask(stop, job, ears, { at = it; it.download(job, magnet, chosen?.toIntArray() ?: IntArray(0), dir.path, kb, ears) }) { t ->
                    limit().let { if (it != kb) { kb = it; t.limit(job, it) } }
                    Insides.isWatched(job).let { if (it != seen) { seen = it; t.watch(job, it) } }
                }
            } finally { Insides.end(job) }
            when (e.how) {
                "done" -> return e.text.lines().filter { it.isNotEmpty() }.map(::File)
                "stopped" -> throw InterruptedException("Paused or cancelled")
                "failed" -> throw IOException(e.text)
            }
            if (stop()) throw InterruptedException("Paused or cancelled")
            val now = System.nanoTime()
            falls += now
            while (now - falls.first() > TimeUnit.MINUTES.toNanos(5)) falls.removeFirst()
            if (falls.size > FALLS) throw IOException(say(R.string.tor_keeps_stopping))
            onLog("The torrent part of Siphon stopped and starts again. What arrived is kept.")
            Thread.sleep(700L * falls.size)
        }
    }

    /** The reins of a torrent that runs over there. */
    private class Far(private val t: ITorrents, private val job: String) : Reins {
        private fun tell(what: () -> Unit) { try { what() } catch (_: RemoteException) {} }
        override fun inOrder(on: Boolean) = tell { t.inOrder(job, on) }
        override fun limits(downKb: Int, upKb: Int) = tell { t.limits(job, downKb, upKb) }
        override fun morePeople() = tell { t.morePeople(job) }
        override fun turn(file: Int, turn: Turn) = tell { t.turn(job, file, turn.name) }
        override fun reach(file: Int, at: Long): Long = try { t.reach(job, file, at) } catch (_: RemoteException) { 0 }
    }

    /** Android's own way between processes. Left open a while after use: between looking at a torrent and getting it lies a moment. */
    private class Binding(private val context: Context) : Door, ServiceConnection {
        private val lock = Object()
        private var there: ITorrents? = null
        private var bound = false
        private var users = 0
        private val main = Handler(Looper.getMainLooper())
        private val leave = Runnable { synchronized(lock) { if (users == 0) letGo() } }

        private fun letGo() {
            if (bound) runCatching { context.unbindService(this) }
            bound = false
            there = null
        }

        override fun open(): ITorrents = synchronized(lock) {
            users++
            main.removeCallbacks(leave)
            val until = System.nanoTime() + TimeUnit.SECONDS.toNanos(START_SECONDS)
            while (true) {
                there?.takeIf { it.asBinder().isBinderAlive }?.let { return it }
                // As important as the app that asks: a phone short of memory keeps both or neither.
                if (!bound) bound = context.bindService(Intent(context, TorrentService::class.java), this, Context.BIND_AUTO_CREATE or Context.BIND_IMPORTANT)
                val left = TimeUnit.NANOSECONDS.toMillis(until - System.nanoTime())
                if (left <= 0) { letGo(); throw IOException(say(R.string.tor_no_start)) }
                lock.wait(minOf(left, 1_000))
            }
            @Suppress("UNREACHABLE_CODE") error("")
        }

        override fun close(): Unit = synchronized(lock) { if (--users == 0) main.postDelayed(leave, LINGER_MS) }

        override fun onServiceConnected(name: ComponentName?, service: IBinder?): Unit = synchronized(lock) { there = ITorrents.Stub.asInterface(service); lock.notifyAll() }
        override fun onServiceDisconnected(name: ComponentName?): Unit = synchronized(lock) { letGo(); lock.notifyAll() } // Android would bring it back too, but waits longer each time
        /** The next [open] asks anew. */
        override fun onBindingDied(name: ComponentName?): Unit = synchronized(lock) { letGo(); lock.notifyAll() }
    }

    private companion object {
        const val FALLS = 3
        const val LEAVE_SECONDS = 8L
        const val START_SECONDS = 20L
        const val LINGER_MS = 95_000L
    }
}
