package com.antharmaya.siphon.engine

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import com.antharmaya.siphon.SiphonApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Looks for links sent from the hub's page while Siphon is closed: about every quarter of an hour, which is the
 * oftenest Android allows, and when Android sees fit. No push service is involved. While Siphon is open it hears of
 * them at once instead.
 */
class SentLinks : JobService() {
    private var work: CoroutineScope? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val repo = (application as SiphonApp).repository
        work = CoroutineScope(Dispatchers.IO + repo.whyClosed.catcher).also {
            it.launch {
                val waiting = runCatching { repo.lookForSent() }.getOrDefault(emptyList())
                try { if (waiting.isNotEmpty()) DownloadNotifications.showWaiting(applicationContext, waiting) } finally { jobFinished(params, false) }
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean { work?.cancel(); return false }

    companion object {
        private const val JOB_ID = 4202
        private const val EVERY_MS = 15L * 60 * 1000

        fun plan(context: Context, on: Boolean) {
            val js = context.getSystemService(JobScheduler::class.java) ?: return
            if (!on) return js.cancel(JOB_ID)
            if (js.getPendingJob(JOB_ID) != null) return // asking again would start the quarter of an hour over
            val info = JobInfo.Builder(JOB_ID, ComponentName(context, SentLinks::class.java)).setPeriodic(EVERY_MS).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true).build()
            runCatching { js.schedule(info) }
        }
    }
}
