package com.antharmaya.siphon.engine

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import com.antharmaya.siphon.SiphonApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

/**
 * Android 14+: downloads run as a user-initiated data transfer job. Unlike a dataSync foreground
 * service (6 hours a day on Android 15+), it has no fixed time limit while the transfer goes on.
 * If Android stops it (lost network, quota), running jobs return to the queue and the job is
 * rescheduled.
 */
@RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
class DownloadJobService : JobService() {
    private var scope: CoroutineScope? = null

    override fun onStartJob(params: JobParameters): Boolean {
        setNotification(
            params,
            DownloadNotifications.PROGRESS_ID,
            DownloadNotifications.progress(this, null, "Siphon", "Preparing download...", null),
            JOB_END_NOTIFICATION_POLICY_REMOVE,
        )
        val repo = (application as SiphonApp).repository
        val s = CoroutineScope(SupervisorJob() + Dispatchers.IO).also { scope = it }
        val started = DownloadPump.start(
            s,
            repo,
            object : DownloadPump.Host {
                override fun progress(jobId: String?, title: String, text: String, percent: Int?) =
                    DownloadNotifications.showProgress(this@DownloadJobService, jobId, title, text, percent)

                override fun done(id: String, title: String, ok: Boolean, error: String?, files: List<com.antharmaya.siphon.model.SavedFileRef>) =
                    DownloadNotifications.showDone(this@DownloadJobService, title, ok, error, id, files)

                override fun finished() = jobFinished(params, false)
            },
        )
        // Another runner already has the loop; it will take the new job.
        return started
    }

    override fun onStopJob(params: JobParameters): Boolean {
        Log.i(TAG, "stopped by Android, reason ${params.stopReason}")
        DownloadPump.stopForSystem((application as SiphonApp).repository)
        scope?.cancel()
        return true
    }

    companion object {
        private const val TAG = "SiphonJob"
        private const val JOB_ID = 4201

        /** Schedules the download job. False if Android refuses (app not visible, for example). */
        fun schedule(context: Context): Boolean {
            val js = context.getSystemService(JobScheduler::class.java) ?: return false
            val info = JobInfo.Builder(JOB_ID, ComponentName(context, DownloadJobService::class.java))
                .setUserInitiated(true)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .build()
            return try {
                js.schedule(info) == JobScheduler.RESULT_SUCCESS
            } catch (e: RuntimeException) {
                Log.i(TAG, "user-initiated job refused: ${e.message}")
                false
            }
        }
    }
}
