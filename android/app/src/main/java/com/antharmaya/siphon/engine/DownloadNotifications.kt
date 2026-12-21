package com.antharmaya.siphon.engine

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.antharmaya.siphon.MainActivity
import com.antharmaya.siphon.R
import com.antharmaya.siphon.SiphonApp

/** Progress and result notifications, shared by both download runners. */
object DownloadNotifications {
    const val PROGRESS_ID = 42
    const val ACTION_PAUSE = "com.antharmaya.siphon.action.PAUSE"
    const val EXTRA_JOB_ID = "job_id"

    fun progress(context: Context, jobId: String?, title: String, text: String, percent: Int?): Notification {
        val builder = NotificationCompat.Builder(context, SiphonApp.CHANNEL_PROGRESS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openApp(context, 0))
            .setPriority(NotificationCompat.PRIORITY_LOW)
        if (percent != null) builder.setProgress(100, percent.coerceIn(0, 100), false)
        else builder.setProgress(100, 0, true)
        if (!jobId.isNullOrBlank()) {
            val pause = Intent(context, PauseReceiver::class.java).apply {
                action = ACTION_PAUSE
                putExtra(EXTRA_JOB_ID, jobId)
            }
            val pi = PendingIntent.getBroadcast(
                context,
                jobId.hashCode(),
                pause,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            builder.addAction(0, "Pause", pi)
        }
        return builder.build()
    }

    fun showProgress(context: Context, jobId: String?, title: String, text: String, percent: Int?) {
        manager(context).notify(PROGRESS_ID, progress(context, jobId, title, text, percent))
    }

    fun showDone(context: Context, title: String, ok: Boolean, error: String?) {
        val notif = NotificationCompat.Builder(context, SiphonApp.CHANNEL_COMPLETE)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(if (ok) "Saved: $title" else "Failed: $title")
            .setContentText(if (ok) "Saved to Downloads/Siphon" else (error ?: "Unknown error"))
            .setAutoCancel(true)
            .setContentIntent(openApp(context, 1))
            .build()
        manager(context).notify((System.currentTimeMillis() % 100000).toInt() + 100, notif)
    }

    private fun manager(context: Context) =
        context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    private fun openApp(context: Context, code: Int): PendingIntent {
        val open = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            context,
            code,
            open,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}

/** The notification's Pause button. Works whichever runner hosts the download. */
class PauseReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val jobId = intent.getStringExtra(DownloadNotifications.EXTRA_JOB_ID) ?: return
        val repo = (context.applicationContext as SiphonApp).repository
        DownloadPump.pause(repo, jobId)
    }
}
