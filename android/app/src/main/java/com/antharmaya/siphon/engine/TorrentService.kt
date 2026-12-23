package com.antharmaya.siphon.engine

import com.antharmaya.siphon.R
import com.antharmaya.siphon.model.say
import android.app.Service
import android.content.Intent
import android.os.IBinder
import com.antharmaya.siphon.model.Insides
import com.antharmaya.siphon.model.LinkLook
import com.antharmaya.siphon.model.Turn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/** The files in a torrent, on their way between the two processes. */
@Serializable
data class Listing(val title: String?, val files: List<Named>, val link: String? = null) {
    @Serializable data class Named(val index: Int, val name: String?, val size: Long?)
}

/** Texts between the processes. Android takes about a megabyte for all messages under way, so a long one goes by file. */
object Parcels {
    val json = Json { ignoreUnknownKeys = true }
    private const val LONG = 100_000

    fun pack(text: String, dir: File, name: String): String {
        if (text.length < LONG) return "=$text"
        dir.mkdirs()
        // Two in turn, so one is never written while it is read.
        val f = File(dir, "$name-${System.nanoTime()}")
        dir.listFiles { x -> x.name.startsWith("$name-") }?.sortedBy { it.lastModified() }?.dropLast(2)?.forEach { it.delete() }
        f.writeText(text)
        return "@${f.path}"
    }

    fun open(packed: String): String = if (packed.startsWith("@")) File(packed.drop(1)).readText() else packed.drop(1)
}

/**
 * Torrents, in a process of their own (android:process in the manifest). The library that does the work is a large one
 * written in another language: whatever goes wrong in it ends its process, and here that is not the app. It also is this
 * process that holds the files open, which is what Android looks at when it stops programs on account of its storage.
 *
 * Nothing of the app itself runs here: no list of downloads, no settings, no sign-ins.
 */
class TorrentService : Service() {
    private val engine by lazy { TorrentEngine(File(filesDir, "torrents")) }
    private val work = Executors.newCachedThreadPool()
    private val stops = ConcurrentHashMap.newKeySet<String>()
    private val limits = ConcurrentHashMap<String, Int>()
    private val notes by lazy { File(cacheDir, "between") }

    private fun run(id: String, say: ITorrentsSay, what: () -> String) {
        stops -= id
        // The app is gone: nobody waits for this any more.
        runCatching { say.asBinder().linkToDeath({ stops += id }, 0) }.onFailure { return }
        work.execute {
            val (how, text) = try { "done" to what() } catch (e: InterruptedException) { "stopped" to "" } catch (e: Throwable) { "failed" to (e.message ?: say(R.string.tor_stopped)) }
            runCatching { say.ended(how, Parcels.pack(text, notes, "end-$id")) }
            stops -= id
        }
    }

    private val door = object : ITorrents.Stub() {
        override fun look(id: String, magnet: String, say: ITorrentsSay) = run(id, say) {
            val l = engine.look(magnet) { id in stops }
            if (l !is LinkLook.Collection) "" else Parcels.json.encodeToString(Listing.serializer(), Listing(l.title, l.entries.map { Listing.Named(it.index, it.title, it.size) }, l.link))
        }

        override fun download(id: String, magnet: String, chosen: IntArray, dir: String, limitKb: Int, say: ITorrentsSay) {
            limits[id] = limitKb
            val scope = CoroutineScope(Dispatchers.IO)
            var ready = false
            run(id, say) {
                scope.launch {
                    Insides.all.map { it[id] }.distinctUntilChanged().collect { i ->
                        if (i != null) runCatching { say.inside(Parcels.pack(Parcels.json.encodeToString(com.antharmaya.siphon.model.Inside.serializer(), i), notes, "in-$id"), i.rates.lastOrNull() ?: 0) }
                    }
                }
                try {
                    val files = engine.download(
                        magnet, chosen.toList().ifEmpty { null }, File(dir), { limits[id] ?: 0 }, id,
                        onProgress = { p -> if (!ready && Insides.reins(id) != null) { ready = true; runCatching { say.ready() } }; runCatching { say.progress(Parcels.json.encodeToString(com.antharmaya.siphon.model.JobProgress.serializer(), p)) } },
                        onLog = { runCatching { say.log(it) } }, stop = { id in stops },
                    )
                    files.joinToString("\n") { it.path }
                } finally {
                    scope.cancel()
                    limits -= id
                    Insides.leave(id)
                }
            }
        }

        override fun stop(id: String) { stops += id }
        override fun limit(id: String, kb: Int) { limits.computeIfPresent(id) { _, _ -> kb } }
        override fun watch(id: String, on: Boolean) { if (on) { if (!Insides.isWatched(id)) Insides.watch(id) } else Insides.leave(id) }
        override fun inOrder(id: String, on: Boolean) { Insides.reins(id)?.inOrder(on) }
        override fun limits(id: String, downKb: Int, upKb: Int) { Insides.reins(id)?.limits(downKb, upKb) }
        override fun morePeople(id: String) { Insides.reins(id)?.morePeople() }
        override fun reach(id: String, file: Int, at: Long): Long = Insides.reins(id)?.reach(file, at) ?: 0
        override fun turn(id: String, file: Int, turn: String) { Insides.reins(id)?.turn(file, Turn.valueOf(turn)) }
    }

    override fun onBind(intent: Intent?): IBinder = door

    override fun onDestroy() {
        stops += limits.keys
        work.shutdown()
        super.onDestroy()
    }
}
