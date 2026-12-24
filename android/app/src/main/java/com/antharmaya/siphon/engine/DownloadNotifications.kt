package com.antharmaya.siphon.engine

import com.antharmaya.siphon.model.say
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
import com.antharmaya.siphon.model.SavedFileRef
import com.antharmaya.siphon.ui.engine.Streams

/** Progress and result notifications, shared by both download runners. */
object DownloadNotifications {
    const val PROGRESS_ID = 42
    const val ACTION_PAUSE = "com.antharmaya.siphon.action.PAUSE"
    const val EXTRA_JOB_ID = "job_id"
    const val ACTION_AGAIN = "com.antharmaya.siphon.action.AGAIN"
    const val EXTRA_NOTICE = "notice"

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
            builder.addAction(0, say(R.string.pause), pi)
        }
        return builder.build()
    }

    fun showProgress(context: Context, jobId: String?, title: String, text: String, percent: Int?) {
        manager(context).notify(PROGRESS_ID, progress(context, jobId, title, text, percent))
    }

    /** How a download ended. A tap opens the file itself; sharing it or trying again is right there. */
    fun showDone(context: Context, title: String, ok: Boolean, error: String?, id: String? = null, files: List<SavedFileRef> = emptyList(), again: Boolean = true, choose: Boolean = false) {
        val first = files.firstOrNull { it.uri.isNotBlank() }
        val said = if (ok && files.size > 1) say(R.string.note_n_saved, files.size) else doneText(ok, error)
        val builder = NotificationCompat.Builder(context, SiphonApp.CHANNEL_COMPLETE)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(said)
            .setStyle(NotificationCompat.BigTextStyle().bigText(said))
            .setColor(if (ok) MINT else CORAL)
            .setAutoCancel(true)
            .setContentIntent(if (ok && files.size == 1 && first != null) openFile(context, first) else if (choose && id != null) chooseHere(context, id) else openApp(context, 1))
        if (ok && first != null) {
            picture(context, first)?.let { p ->
                builder.setLargeIcon(p).setStyle(NotificationCompat.BigPictureStyle().bigPicture(p).bigLargeIcon(null as android.graphics.Bitmap?).setSummaryText(said))
            }
            builder.addAction(0, say(R.string.share), share(context, files.filter { it.uri.isNotBlank() }))
        }
        val at = id?.hashCode()?.and(0xFFFFFF)?.plus(100) ?: ((System.currentTimeMillis() % 100000).toInt() + 100)
        if (!ok && again && id != null && !FailureReason.isLocked(error)) {
            val again = Intent(context, PauseReceiver::class.java).setAction(ACTION_AGAIN).putExtra(EXTRA_JOB_ID, id).putExtra(EXTRA_NOTICE, at)
            builder.addAction(0, say(R.string.try_again), PendingIntent.getBroadcast(context, id.hashCode() + 1, again, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
        }
        manager(context).notify(at, builder.build())
    }

    /** Links wait on the hub, and Android doesn't let Siphon start on them by itself: a tap opens it, and they come. */
    fun showWaiting(context: Context, jobs: List<com.antharmaya.siphon.model.BoxJob>) {
        val said = if (jobs.size == 1) say(R.string.note_bring_one) else say(R.string.note_bring_many)
        manager(context).notify(
            WAITING_ID,
            NotificationCompat.Builder(context, SiphonApp.CHANNEL_COMPLETE).setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(if (jobs.size == 1) say(R.string.web_link_one, jobs[0].title ?: com.antharmaya.siphon.model.SiphonFormatters.host(jobs[0].url)) else say(R.string.web_links, jobs.size))
                .setContentText(said).setColor(MINT).setAutoCancel(true).setOnlyAlertOnce(true).setContentIntent(openApp(context, 3)).build(),
        )
    }
    private const val WAITING_ID = 4203

    private fun picture(context: Context, f: SavedFileRef): android.graphics.Bitmap? =
        if (Build.VERSION.SDK_INT < 29 || !(f.mimeType.startsWith("image/") || f.mimeType.startsWith("video/"))) null
        else runCatching { context.contentResolver.loadThumbnail(android.net.Uri.parse(f.uri), android.util.Size(900, 600), null) }.getOrNull()

    private fun openFile(context: Context, f: SavedFileRef): PendingIntent {
        val view = Intent(Intent.ACTION_VIEW).setDataAndType(android.net.Uri.parse(f.uri), f.mimeType).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        return PendingIntent.getActivity(context, f.uri.hashCode(), Intent.createChooser(view, null).takeIf { f.mimeType == "*/*" } ?: view, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    private fun share(context: Context, files: List<SavedFileRef>): PendingIntent {
        val uris = files.map { android.net.Uri.parse(it.uri) }
        val type = files.map { it.mimeType }.distinct().singleOrNull() ?: "*/*"
        val send = if (uris.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0]) else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
        send.setType(type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = android.content.ClipData.newRawUri(null, uris[0]).apply { uris.drop(1).forEach { addItem(android.content.ClipData.Item(it)) } }
        return PendingIntent.getActivity(context, files[0].uri.hashCode() + 1, Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    fun doneText(ok: Boolean, error: String?) = if (ok) say(R.string.note_saved) else FailureReason.plain(error)

    private const val OPAQUE = 0xFF shl 24
    private const val MINT = 0x35DBA6 or OPAQUE
    private const val CORAL = 0xFF7D6B or OPAQUE

    private fun manager(context: Context) =
        context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    /** A choice comes up over the app someone is in, the way it does when a link is shared. */
    private fun chooseHere(context: Context, id: String): PendingIntent = PendingIntent.getActivity(
        context, id.hashCode() + 2,
        Intent(context, com.antharmaya.siphon.GetActivity::class.java).setAction(com.antharmaya.siphon.GetActivity.ACTION_CHOOSE).putExtra(EXTRA_JOB_ID, id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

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

/** The notification's Pause and Try again buttons. Works whichever runner hosts the download. */
class PauseReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val jobId = intent.getStringExtra(DownloadNotifications.EXTRA_JOB_ID) ?: return
        val repo = (context.applicationContext as SiphonApp).repository
        if (intent.action == DownloadNotifications.ACTION_AGAIN) {
            (context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(intent.getIntExtra(DownloadNotifications.EXTRA_NOTICE, 0))
            repo.state.value.jobs.firstOrNull { it.id == jobId }?.let(repo::retryJob)
        } else DownloadPump.pause(repo, jobId)
    }
}
