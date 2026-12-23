package com.antharmaya.siphon.engine

import android.content.Context
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.Dispatchers
import com.antharmaya.siphon.data.SiphonRepository
import com.antharmaya.siphon.model.JobProgress
import com.antharmaya.siphon.model.LocalJobRecord
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference

/**
 * The on-phone download loop. One runs at a time. What keeps the app alive meanwhile are its [Hold]s: a foreground
 * service and, on Android 14 and later, a user-initiated transfer job. Phones take either away for reasons of their
 * own (the app swiped away, a change of network, a daily allowance), so the loop belongs to neither: it goes on while
 * one is left, and only when the last is gone does what was running go back in line.
 */
object DownloadPump {
    /** Something that keeps the app alive while the loop runs. */
    interface Hold { fun finished() }

    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.IO + kotlinx.coroutines.CoroutineExceptionHandler { _, t -> android.util.Log.w("SiphonPump", "background work failed", t) })
    private val holds = LinkedHashSet<Hold>()

    private enum class Stop { USER, SYSTEM }

    private class Showing(val title: String, val text: String, val percent: Int?)
    private val showing = LinkedHashMap<String, Showing>()

    /** One notification for everything that's running: the download itself when alone, else all of them together. */
    private fun show(context: Context, id: String, now: Showing?) {
        val all = synchronized(showing) { if (now == null) showing.remove(id) else showing[id] = now; showing.toMap() }
        val one = all.entries.singleOrNull()
        if (one != null) DownloadNotifications.showProgress(context, one.key, one.value.title, one.value.text, one.value.percent)
        else if (all.isNotEmpty()) {
            val percent = all.values.sumOf { it.percent ?: 0 } / all.size
            DownloadNotifications.showProgress(context, null, "${all.size} downloading", "$percent%: " + all.values.joinToString(", ") { it.title }, percent)
        }
    }

    private val lock = Any()
    private var running = false
    private var job: Job? = null
    private val stops = ConcurrentHashMap<String, AtomicReference<Stop?>>()

    val isRunning: Boolean get() = synchronized(lock) { running }

    /** Another hold on the app, and the loop started if none runs. */
    fun hold(context: Context, repo: SiphonRepository, hold: Hold) {
        synchronized(lock) { holds += hold }
        start(context.applicationContext, repo)
    }

    /** The phone took a hold away. The loop goes on with what is left; with nothing left, it can't. */
    fun letGo(repo: SiphonRepository, hold: Hold) {
        val last = synchronized(lock) { holds -= hold; holds.isEmpty() && running }
        if (last) { repo.stoppedByPhone(); stopForSystem(repo) }
    }

    private fun start(context: Context, repo: SiphonRepository) {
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
                        if (next == null) delay(300) else busy += launch(Dispatchers.IO) { runJob(repo, next, context) }
                    }
                }
            } finally {
                val done = synchronized(lock) { if (job === self) running = false; holds.toList().also { holds.clear() } }
                done.forEach { runCatching { it.finished() } }
            }
        }
        synchronized(lock) {
            if (running) {
                me.cancel()
                return
            }
            running = true
            job = me
        }
        me.start()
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

    private suspend fun runJob(repo: SiphonRepository, job: LocalJobRecord, context: Context) {
        val stop = AtomicReference<Stop?>(null)
        stops[job.id] = stop
        val label = job.title?.takeIf { it.isNotBlank() } ?: job.url.substringAfter("://").take(42)
        show(context, job.id, Showing(label, "Getting the details", null))
        try {
            var word = if (job.sending.isEmpty()) "Downloading" else "Sending"
            val run = if (job.sending.isEmpty()) repo.localDownloader::executeJob else repo.sender::run
            val result = run(
                job,
                { st ->
                    repo.updateLocalStage(job.id, st)
                    if (st == "live") word = "Recording live" else if (word == "Recording live") word = "Downloading"
                    show(context, job.id, Showing(label, if (st == "uploading" && job.sending.isEmpty()) "Saving to Downloads" else if (st == "downloading" || st == "uploading" || st == "live") word else "Getting the details", null))
                },
                { p: JobProgress ->
                    repo.updateLocalProgress(job.id, p)
                    com.antharmaya.siphon.model.Insides.showPlain(job.id, p)
                    val detail = listOfNotNull(word, p.percent?.let { "${it.toInt()}%" }, p.speed?.substringBefore(" · ")?.takeIf { it.isNotBlank() }).joinToString(", ")
                    show(context, job.id, Showing(label, detail, p.percent?.toInt()))
                },
                { line -> repo.appendLocalLog(job.id, line) },
                { stop.get() != null },
            )
            repo.completeLocalJob(job.id, result)
            DownloadNotifications.showDone(context, job.title?.takeIf { it.isNotBlank() } ?: result.title ?: label, true, null, job.id, if (job.sending.isEmpty()) result.files else emptyList())
        } catch (t: Throwable) {
            when {
                stop.get() == Stop.SYSTEM -> {
                    repo.appendLocalLog(job.id, "Android paused background downloads; this one is back in the queue.")
                    repo.requeueLocal(job.id)
                }
                stop.get() == Stop.USER || t is InterruptedException ||
                    t is kotlinx.coroutines.CancellationException -> repo.markLocalPaused(job.id)
                t is FoundElsewhere -> {
                    repo.pointElsewhere(job.id, t.why, t.places)
                    DownloadNotifications.showDone(context, label, false, "${t.why} It is open elsewhere too. Tap to choose.", job.id, again = false)
                }
                else -> {
                    val msg = t.message ?: "Download failed"
                    repo.failLocalJob(job.id, msg)
                    DownloadNotifications.showDone(context, label, false, msg, job.id)
                }
            }
            if (t is kotlinx.coroutines.CancellationException) throw t
        } finally {
            stops.remove(job.id)
            com.antharmaya.siphon.model.Insides.end(job.id)
            show(context, job.id, null)
        }
    }
}
