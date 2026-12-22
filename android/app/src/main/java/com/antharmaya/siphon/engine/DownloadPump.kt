package com.antharmaya.siphon.engine

import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.Dispatchers
import com.antharmaya.siphon.data.SiphonRepository
import com.antharmaya.siphon.model.JobProgress
import com.antharmaya.siphon.model.LocalJobRecord
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference

/**
 * The on-phone download loop. One runs at a time, hosted either by a user-initiated data
 * transfer job (Android 14+, no fixed time limit) or by [DownloadService] (older phones, or when
 * the system refuses the job). New jobs added while it runs are picked up without a second start.
 */
object DownloadPump {
    /** What the runner shows while the pump works. */
    interface Host {
        fun progress(jobId: String?, title: String, text: String, percent: Int?)
        fun done(id: String, title: String, ok: Boolean, error: String?, files: List<com.antharmaya.siphon.model.SavedFileRef>)
        fun finished()
    }

    private enum class Stop { USER, SYSTEM }

    private class Showing(val title: String, val text: String, val percent: Int?)
    private val showing = LinkedHashMap<String, Showing>()

    /** One notification for everything that's running: the download itself when alone, else all of them together. */
    private fun show(host: Host, id: String, now: Showing?) {
        val all = synchronized(showing) { if (now == null) showing.remove(id) else showing[id] = now; showing.toMap() }
        val one = all.entries.singleOrNull()
        if (one != null) host.progress(one.key, one.value.title, one.value.text, one.value.percent)
        else if (all.isNotEmpty()) {
            val percent = all.values.sumOf { it.percent ?: 0 } / all.size
            host.progress(null, "${all.size} arriving", "$percent%: " + all.values.joinToString(", ") { it.title }, percent)
        }
    }

    private val lock = Any()
    private var running = false
    private var job: Job? = null
    private val stops = ConcurrentHashMap<String, AtomicReference<Stop?>>()

    val isRunning: Boolean get() = synchronized(lock) { running }

    /** Starts the loop in [scope] unless one is already running. Returns false if already running. */
    fun start(scope: CoroutineScope, repo: SiphonRepository, host: Host): Boolean {
        val me = scope.launch(start = CoroutineStart.LAZY) {
            val self = coroutineContext[Job]
            try {
                supervisorScope {
                    val busy = mutableListOf<Job>()
                    while (true) {
                        busy.removeAll { !it.isActive }
                        var next = if (busy.size < repo.prefs.choices.atOnce) repo.claimNextPendingLocalJob() else null
                        if (next == null && busy.isEmpty()) {
                            // Stay "running" for a moment so a job added just now joins this loop.
                            delay(400)
                            next = synchronized(lock) { repo.claimNextPendingLocalJob().also { if (it == null) running = false } }
                            if (next == null) break
                        }
                        if (next == null) delay(300) else busy += launch(Dispatchers.IO) { runJob(repo, next, host) }
                    }
                }
            } finally {
                synchronized(lock) { if (job === self) running = false }
                host.finished()
            }
        }
        synchronized(lock) {
            if (running) {
                me.cancel()
                return false
            }
            running = true
            job = me
        }
        me.start()
        return true
    }

    /** The user paused one job: it stays paused until they resume it. */
    fun pause(repo: SiphonRepository, jobId: String) {
        stops[jobId]?.set(Stop.USER)
        repo.localDownloader.cancelYtdlp(jobId)
    }

    /** The system is taking the runner away (time limit, lost network): running jobs go back to the queue. */
    fun stopForSystem(repo: SiphonRepository) {
        stops.forEach { (id, s) ->
            s.compareAndSet(null, Stop.SYSTEM)
            repo.localDownloader.cancelYtdlp(id)
        }
        job?.cancel()
    }

    /** The user stopped everything. */
    fun stopAll(repo: SiphonRepository) {
        stops.forEach { (id, s) ->
            s.compareAndSet(null, Stop.USER)
            repo.localDownloader.cancelYtdlp(id)
        }
        job?.cancel()
    }

    private suspend fun runJob(repo: SiphonRepository, job: LocalJobRecord, host: Host) {
        val stop = AtomicReference<Stop?>(null)
        stops[job.id] = stop
        val label = job.title?.takeIf { it.isNotBlank() } ?: job.url.substringAfter("://").take(42)
        show(host, job.id, Showing(label, "Finding it", null))
        try {
            var word = if (job.sending.isEmpty()) "Arriving" else "Sending"
            val run = if (job.sending.isEmpty()) repo.localDownloader::executeJob else repo.sender::run
            val result = run(
                job,
                { st ->
                    repo.updateLocalStage(job.id, st)
                    if (st == "live") word = "Saving it live" else if (word == "Saving it live") word = "Arriving"
                    show(host, job.id, Showing(label, if (st == "downloading" || st == "uploading" || st == "live") word else "Finding it", null))
                },
                { p: JobProgress ->
                    repo.updateLocalProgress(job.id, p)
                    val detail = listOfNotNull(word, p.percent?.let { "${it.toInt()}%" }, p.speed?.substringBefore(" · ")?.takeIf { it.isNotBlank() }).joinToString(", ")
                    show(host, job.id, Showing(label, detail, p.percent?.toInt()))
                },
                { line -> repo.appendLocalLog(job.id, line) },
                { stop.get() != null },
            )
            repo.completeLocalJob(job.id, result)
            host.done(job.id, job.title?.takeIf { it.isNotBlank() } ?: result.title ?: label, true, null, if (job.sending.isEmpty()) result.files else emptyList())
        } catch (t: Throwable) {
            when {
                stop.get() == Stop.SYSTEM -> {
                    repo.appendLocalLog(job.id, "Android paused background downloads; this one is back in the queue.")
                    repo.requeueLocal(job.id)
                }
                stop.get() == Stop.USER || t is InterruptedException ||
                    t is kotlinx.coroutines.CancellationException -> repo.markLocalPaused(job.id)
                else -> {
                    val msg = t.message ?: "Download failed"
                    repo.failLocalJob(job.id, msg)
                    host.done(job.id, label, false, msg, emptyList())
                }
            }
            if (t is kotlinx.coroutines.CancellationException) throw t
        } finally {
            stops.remove(job.id)
            show(host, job.id, null)
        }
    }
}
