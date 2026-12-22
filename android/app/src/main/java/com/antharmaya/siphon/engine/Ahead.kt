package com.antharmaya.siphon.engine

import java.io.File
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit

/**
 * Reads a link in full while the person is still looking at it, so a download can start when they
 * say so instead of half a minute later. [read] gives what the engine said, to be kept as a file.
 * Addresses inside it last a few hours, so nothing older than [fresh] is used.
 */
class Ahead(private val dir: File, private val fresh: Long = TimeUnit.HOURS.toMillis(2), private val now: () -> Long = System::currentTimeMillis, private val read: (String, Map<String, String>) -> String) {
    private class One(val headers: Map<String, String>, val at: Long, val task: FutureTask<File>)
    private val all = LinkedHashMap<String, One>()

    fun start(url: String, headers: Map<String, String>) {
        val one = synchronized(all) {
            all[url]?.let { if (now() - it.at < fresh && it.headers == headers && !failed(it)) return }
            val file = File(dir, "${url.hashCode().toUInt()}.json")
            One(headers, now(), FutureTask { dir.mkdirs(); file.apply { writeText(read(url, headers)) } }).also { all[url] = it; while (all.size > 4) all.remove(all.keys.first()) }
        }
        Thread(one.task, "ahead").apply { isDaemon = true; priority = Thread.MIN_PRIORITY }.start()
    }

    /** An answer that is already here, kept for the download it leads to. */
    fun keep(url: String, headers: Map<String, String>, answer: String) {
        val file = File(dir, "${url.hashCode().toUInt()}.json")
        synchronized(all) { all[url] = One(headers, now(), FutureTask { dir.mkdirs(); file.apply { writeText(answer) } }.also { it.run() }); while (all.size > 4) all.remove(all.keys.first()) }
    }

    private fun failed(o: One) = o.task.isDone && runCatching { o.task.get() }.isFailure

    /** What was read, waiting for it when it is under way. Null when there is nothing to use; it is used once. */
    fun take(url: String, headers: Map<String, String>, isCancelled: () -> Boolean): File? {
        val one = synchronized(all) { all.remove(url) }?.takeIf { now() - it.at < fresh && it.headers == headers } ?: return null
        while (true) {
            if (isCancelled()) return null
            try { return one.task.get(300, TimeUnit.MILLISECONDS).takeIf { it.length() > 2 } } catch (_: java.util.concurrent.TimeoutException) {} catch (_: ExecutionException) { return null }
        }
    }

}
