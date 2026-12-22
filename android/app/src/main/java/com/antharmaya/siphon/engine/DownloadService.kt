package com.antharmaya.siphon.engine

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import com.antharmaya.siphon.SiphonApp

/**
 * Keeps the app alive while [DownloadPump] works: a dataSync foreground service, on every phone. Killed with the app,
 * it is started again by Android. On Android 15+ dataSync gets 6 hours a day; when that runs out the transfer job
 * ([DownloadJobService]) is what is left.
 */
class DownloadService : Service() {
    private val hold = object : DownloadPump.Hold {
        override fun finished() {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }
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
                DownloadPump.hold(this, repo, hold)
            }
        }
        return if (intent?.action == ACTION_STOP) START_NOT_STICKY else START_STICKY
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
        Log.i(TAG, "dataSync time limit reached")
        DownloadPump.letGo((application as SiphonApp).repository, hold)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        DownloadPump.letGo((application as SiphonApp).repository, hold)
        super.onDestroy()
    }

    companion object {
        private const val TAG = "SiphonService"
        const val ACTION_START = "com.antharmaya.siphon.action.START"
        const val ACTION_STOP = "com.antharmaya.siphon.action.STOP"

        /** Starts what is in line, with every hold on the app this phone gives. */
        fun kick(context: Context) {
            if (DownloadPump.isRunning) return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) DownloadJobService.schedule(context)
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
