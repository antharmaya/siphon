package com.antharmaya.siphon.engine

import com.antharmaya.siphon.R
import com.antharmaya.siphon.model.say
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
        // Another start may already be on its way here. Android closes the whole app when a service that was asked to
        // come to the front is gone before it did, so only the start that was last seen is ended.
        override fun finished() { if (stopSelfResult(newest)) stopForeground(STOP_FOREGROUND_REMOVE) }
    }
    @Volatile private var newest = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        newest = startId
        val repo = (application as SiphonApp).repository
        when (intent?.action) {
            ACTION_STOP -> {
                DownloadPump.stopAll(repo)
                stopSelf()
            }
            else -> {
                // Every start has to come to the front, also when it is there already.
                if (!goForeground()) {
                    stopSelfResult(startId)
                    return START_NOT_STICKY
                }
                DownloadPump.hold(this, repo, hold)
            }
        }
        return if (intent?.action == ACTION_STOP) START_NOT_STICKY else START_STICKY
    }

    /** False when Android won't have it: brought back by itself in the background, or its hours for today are used up. What is in line waits for the next open. */
    private fun goForeground(): Boolean = try {
        val notif = DownloadNotifications.progress(this, null, "Siphon", say(R.string.note_preparing), null)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(DownloadNotifications.PROGRESS_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(DownloadNotifications.PROGRESS_ID, notif)
        }
        true
    } catch (e: RuntimeException) {
        Log.i(TAG, "not allowed to the front: ${e.message}")
        false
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
                // With the app open an ordinary start will do, and it carries no deadline that ends the app when the phone is slow.
                try { context.startService(intent) } catch (_: IllegalStateException) { context.startForegroundService(intent) }
            } catch (e: RuntimeException) {
                // Android 12+ refuses foreground starts from the background; the queue waits for the next open.
                Log.i(TAG, "could not start downloads from the background: ${e.message}")
            }
        }

        fun pause(context: Context, jobId: String) {
            DownloadPump.pause((context.applicationContext as SiphonApp).repository, jobId)
        }
    }
}
