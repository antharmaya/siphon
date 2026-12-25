package com.antharmaya.siphon.engine

import com.antharmaya.siphon.model.row
import com.antharmaya.siphon.R
import com.antharmaya.siphon.model.say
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
            DownloadNotifications.showProgress(context, null, com.antharmaya.siphon.model.sayMany(R.plurals.n_downloading, all.size), "$percent%: " + all.values.map { it.title }.row(), percent)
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
        // What goes below is never named on the lock screen or among the notifications.
        if (job.below) repo.localDownloader.belowIds += job.id
        var label = if (job.below) "Siphon" else job.title?.takeIf { it.isNotBlank() }?.let(com.antharmaya.siphon.model.SiphonFormatters::shownTitle) ?: com.antharmaya.siphon.model.SiphonFormatters.nameless(job.url)
        show(context, job.id, Showing(label, say(R.string.getting_details), null))
        try {
            val keeps = com.antharmaya.siphon.model.Picks.keeps(job.selectedFormat)
            if (keeps) show(context, job.id, Showing(label, say(R.string.opening_page), null))
            var word = if (keeps) say(R.string.keeping_it) else if (job.sending.isEmpty()) say(R.string.downloading) else say(R.string.sending)
            val run = if (job.sending.isEmpty()) repo.localDownloader::executeJob else repo.sender::run
            val result = run(
                job,
                { st ->
                    repo.updateLocalStage(job.id, st)
                    if (st == "live") word = say(R.string.recording) else if (word == say(R.string.recording)) word = say(R.string.downloading)
                    show(context, job.id, Showing(label, if (st == "uploading" && job.sending.isEmpty()) say(R.string.saving) else if (st == "downloading" || st == "uploading" || st == "live") word else if (keeps) say(R.string.opening_page) else say(R.string.getting_details), null))
                },
                { p: JobProgress ->
                    repo.updateLocalProgress(job.id, p)
                    if (p.name != null && job.title.isNullOrBlank() && !job.below) label = com.antharmaya.siphon.model.SiphonFormatters.shownTitle(p.name)
                    com.antharmaya.siphon.model.Insides.showPlain(job.id, p)
                    val detail = listOfNotNull(word, p.percent?.let { "${it.toInt()}%" }, p.speed?.substringBefore(" · ")?.takeIf { it.isNotBlank() }).row()
                    show(context, job.id, Showing(label, detail, p.percent?.toInt()))
                },
                { line -> repo.appendLocalLog(job.id, line) },
                { stop.get() != null },
            )
            repo.completeLocalJob(job.id, result)
            if (job.below) repo.dropLocal(job.id) else DownloadNotifications.showDone(context, repo.getLocal(job.id)?.title?.takeIf { it.isNotBlank() } ?: result.title ?: label, true, null, job.id, if (job.sending.isEmpty()) result.files else emptyList())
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
                    DownloadNotifications.showDone(context, label, false, t.why + " " + say(R.string.open_elsewhere_tap), job.id, again = false, choose = true)
                }
                else -> {
                    val msg = t.message ?: say(R.string.download_failed)
                    repo.failLocalJob(job.id, msg)
                    DownloadNotifications.showDone(context, label, false, msg, job.id)
                }
            }
            if (t is kotlinx.coroutines.CancellationException) throw t
        } finally {
            repo.localDownloader.belowIds -= job.id
            stops.remove(job.id)
            com.antharmaya.siphon.model.Insides.end(job.id)
            show(context, job.id, null)
        }
    }
}
