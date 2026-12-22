package com.antharmaya.siphon.engine

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import com.antharmaya.siphon.SiphonApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

/**
 * Fallback runner for [DownloadPump]: a dataSync foreground service, used below Android 14 and
 * when Android refuses a user-initiated job. On Android 15+ dataSync gets 6 hours a day; when that
 * runs out, [onTimeout] puts running jobs back in the queue and stops cleanly instead of crashing.
 */
class DownloadService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var foreground = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val repo = (application as SiphonApp).repository
        when (intent?.action) {
            ACTION_STOP -> {
                DownloadPump.stopAll(repo)
                stopSelf()
            }
            else -> {
                goForeground()
                val started = DownloadPump.start(
                    serviceScope,
                    repo,
                    object : DownloadPump.Host {
                        override fun progress(jobId: String?, title: String, text: String, percent: Int?) =
                            DownloadNotifications.showProgress(this@DownloadService, jobId, title, text, percent)

                        override fun done(id: String, title: String, ok: Boolean, error: String?, files: List<com.antharmaya.siphon.model.SavedFileRef>) =
                            DownloadNotifications.showDone(this@DownloadService, title, ok, error, id, files)

                        override fun finished() {
                            stopForeground(STOP_FOREGROUND_REMOVE)
                            stopSelf()
                        }
                    },
                )
                if (!started) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun goForeground() {
        if (foreground) return
        foreground = true
        val notif = DownloadNotifications.progress(this, null, "Siphon", "Preparing download...", null)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(DownloadNotifications.PROGRESS_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(DownloadNotifications.PROGRESS_ID, notif)
        }
    }

    /** Android 15+: the daily dataSync allowance ran out. Must stop within seconds. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        Log.i(TAG, "dataSync time limit reached; requeueing running downloads")
        DownloadPump.stopForSystem((application as SiphonApp).repository)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "SiphonService"
        const val ACTION_START = "com.antharmaya.siphon.action.START"
        const val ACTION_STOP = "com.antharmaya.siphon.action.STOP"

        /** Start downloading queued jobs: a user-initiated job when Android allows it, else this service. */
        fun kick(context: Context) {
            if (DownloadPump.isRunning) return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
                DownloadJobService.schedule(context)
            ) {
                return
            }
            val intent = Intent(context, DownloadService::class.java).apply { action = ACTION_START }
            try {
                context.startForegroundService(intent)
            } catch (e: IllegalStateException) {
                // Android 12+ refuses foreground starts from the background; the queue waits for the next open.
                Log.i(TAG, "could not start downloads from the background: ${e.message}")
            }
        }

        fun pause(context: Context, jobId: String) {
            DownloadPump.pause((context.applicationContext as SiphonApp).repository, jobId)
        }
    }
}
