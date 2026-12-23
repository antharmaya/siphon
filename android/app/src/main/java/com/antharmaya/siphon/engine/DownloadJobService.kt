package com.antharmaya.siphon.engine

import com.antharmaya.siphon.R
import com.antharmaya.siphon.model.say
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

/**
 * Android 14+: downloads run as a user-initiated data transfer job. Unlike a dataSync foreground
 * service (6 hours a day on Android 15+), it has no fixed time limit while the transfer goes on.
 * It works beside [DownloadService], not instead of it: see [DownloadPump].
 */
@RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
class DownloadJobService : JobService() {
    private var hold: DownloadPump.Hold? = null

    override fun onStartJob(params: JobParameters): Boolean {
        setNotification(
            params,
            DownloadNotifications.PROGRESS_ID,
            DownloadNotifications.progress(this, null, "Siphon", say(R.string.note_preparing), null),
            JOB_END_NOTIFICATION_POLICY_REMOVE,
        )
        val repo = (application as SiphonApp).repository
        val h = object : DownloadPump.Hold { override fun finished() = jobFinished(params, false) }.also { hold = it }
        DownloadPump.hold(this, repo, h)
        return true
    }

    /** One hold less. True: Android starts this again as soon as it may, and what is left in line goes on. */
    override fun onStopJob(params: JobParameters): Boolean {
        Log.i(TAG, "stopped by Android, reason ${params.stopReason}")
        hold?.let { DownloadPump.letGo((application as SiphonApp).repository, it) }
        return params.stopReason != JobParameters.STOP_REASON_USER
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
                .setBackoffCriteria(10_000, JobInfo.BACKOFF_POLICY_LINEAR)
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
