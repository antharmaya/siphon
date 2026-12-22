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
import android.os.Build
import com.antharmaya.siphon.SiphonApp
import com.antharmaya.siphon.model.FailureReason
import com.antharmaya.siphon.ui.engine.Streams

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
            .setColor(MINT)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
        if (Build.VERSION.SDK_INT >= 36) {
            // Android 16 keeps it live in the status bar, with the mark's four streams as the bar.
            builder.setRequestPromotedOngoing(true)
            percent?.let { builder.setShortCriticalText("$it%") }
            builder.setStyle(
                NotificationCompat.ProgressStyle().setProgressSegments(Streams.LAGOON.map { NotificationCompat.ProgressStyle.Segment(25).setColor(it or OPAQUE) })
                    .setProgress(percent?.coerceIn(0, 100) ?: 0).setProgressIndeterminate(percent == null),
            )
        } else if (percent != null) builder.setProgress(100, percent.coerceIn(0, 100), false)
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
            .setContentTitle(title)
            .setContentText(doneText(ok, error))
            .setStyle(NotificationCompat.BigTextStyle().bigText(doneText(ok, error)))
            .setColor(if (ok) MINT else CORAL)
            .setAutoCancel(true)
            .setContentIntent(openApp(context, 1))
            .build()
        manager(context).notify((System.currentTimeMillis() % 100000).toInt() + 100, notif)
    }

    fun doneText(ok: Boolean, error: String?) = if (ok) "Saved. Tap to open" else FailureReason.plain(error)

    private const val OPAQUE = 0xFF shl 24
    private const val MINT = 0x35DBA6 or OPAQUE
    private const val CORAL = 0xFF7D6B or OPAQUE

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
