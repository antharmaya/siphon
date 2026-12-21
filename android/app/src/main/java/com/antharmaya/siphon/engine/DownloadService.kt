package com.antharmaya.siphon.engine

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.antharmaya.siphon.MainActivity
import com.antharmaya.siphon.R
import com.antharmaya.siphon.SiphonApp
import com.antharmaya.siphon.model.JobProgress
import com.antharmaya.siphon.model.LocalJobRecord
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

class DownloadService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var pumpJob: Job? = null
    private val cancelledIds = ConcurrentHashMap<String, AtomicBoolean>()
    private val isForeground = AtomicBoolean(false)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PAUSE -> {
                val jobId = intent.getStringExtra(EXTRA_JOB_ID)
                if (!jobId.isNullOrBlank()) {
                    cancelledIds[jobId]?.set(true)
                    (application as SiphonApp).repository.localDownloader.cancelYtdlp(jobId)
                }
            }
            ACTION_STOP -> {
                cancelledIds.values.forEach { it.set(true) }
                stopSelf()
            }
            else -> {
                ensureForeground("Preparing download...")
                ensurePumpRunning()
            }
        }
        return START_NOT_STICKY
    }

    private fun ensurePumpRunning() {
        if (pumpJob?.isActive == true) return
        pumpJob = serviceScope.launch {
            val repo = (application as SiphonApp).repository
            while (true) {
                val next = repo.claimNextPendingLocalJob()
                if (next == null) {
                    delay(400)
                    if (repo.claimNextPendingLocalJob() == null) break
                    continue
                }
                runLocalJob(repo, next)
            }
            isForeground.set(false)
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private suspend fun runLocalJob(repo: com.antharmaya.siphon.data.SiphonRepository, job: LocalJobRecord) {
        val flag = AtomicBoolean(false)
        cancelledIds[job.id] = flag
        val label = job.title?.takeIf { it.isNotBlank() } ?: job.url.substringAfter("://").take(42)
        updateProgressNotification(job.id, label, "Resolving...", null)

        try {
            val result = repo.localDownloader.executeJob(
                job = job,
                onStage = { st ->
                    repo.updateLocalStage(job.id, st)
                    updateProgressNotification(job.id, label, if (st == "downloading") "Downloading..." else "Resolving...", null)
                },
                onProgress = { p: JobProgress ->
                    repo.updateLocalProgress(job.id, p)
                    val detail = buildString {
                        p.percent?.let { append("${it.toInt()}%") }
                        if (!p.speed.isNullOrBlank()) {
                            if (isNotEmpty()) append(" · ")
                            append(p.speed)
                        }
                    }.ifBlank { "Downloading..." }
                    updateProgressNotification(job.id, label, detail, p.percent?.toInt())
                },
                onLog = { line ->
                    repo.appendLocalLog(job.id, line)
                },
                isCancelled = { flag.get() },
            )
            repo.completeLocalJob(job.id, result)
            notifyDone(result.title ?: label, true, null)
        } catch (t: Throwable) {
            if (flag.get() || t is InterruptedException) {
                repo.markLocalPaused(job.id)
            } else {
                val msg = t.message ?: "Download failed"
                repo.failLocalJob(job.id, msg)
                notifyDone(label, false, msg)
            }
        } finally {
            cancelledIds.remove(job.id)
        }
    }

    private fun ensureForeground(contentText: String) {
        if (isForeground.compareAndSet(false, true)) {
            val notif = buildProgressNotification(null, "Siphon", contentText, null)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIF_PROGRESS_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            } else {
                startForeground(NOTIF_PROGRESS_ID, notif)
            }
        }
    }

    private fun updateProgressNotification(jobId: String?, title: String, text: String, percent: Int?) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIF_PROGRESS_ID, buildProgressNotification(jobId, title, text, percent))
    }

    private fun buildProgressNotification(jobId: String?, title: String, text: String, percent: Int?): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPi = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = NotificationCompat.Builder(this, SiphonApp.CHANNEL_PROGRESS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(contentPi)
            .setPriority(NotificationCompat.PRIORITY_LOW)

        if (percent != null) {
            builder.setProgress(100, percent.coerceIn(0, 100), false)
        } else {
            builder.setProgress(100, 0, true)
        }

        if (!jobId.isNullOrBlank()) {
            val pauseIntent = Intent(this, DownloadService::class.java).apply {
                action = ACTION_PAUSE
                putExtra(EXTRA_JOB_ID, jobId)
            }
            val pausePi = PendingIntent.getService(
                this,
                jobId.hashCode(),
                pauseIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            builder.addAction(0, "Pause", pausePi)
        }
        return builder.build()
    }

    private fun notifyDone(title: String, ok: Boolean, error: String?) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPi = PendingIntent.getActivity(
            this,
            1,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notif = NotificationCompat.Builder(this, SiphonApp.CHANNEL_COMPLETE)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(if (ok) "Saved: $title" else "Failed: $title")
            .setContentText(if (ok) "Saved to Downloads/Siphon" else (error ?: "Unknown error"))
            .setAutoCancel(true)
            .setContentIntent(contentPi)
            .build()
        nm.notify((System.currentTimeMillis() % 100000).toInt() + 100, notif)
    }

    override fun onDestroy() {
        cancelledIds.values.forEach { it.set(true) }
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "com.antharmaya.siphon.action.START"
        const val ACTION_PAUSE = "com.antharmaya.siphon.action.PAUSE"
        const val ACTION_STOP = "com.antharmaya.siphon.action.STOP"
        const val EXTRA_JOB_ID = "job_id"
        private const val NOTIF_PROGRESS_ID = 42

        fun kick(context: Context) {
            val intent = Intent(context, DownloadService::class.java).apply {
                action = ACTION_START
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun pause(context: Context, jobId: String) {
            val intent = Intent(context, DownloadService::class.java).apply {
                action = ACTION_PAUSE
                putExtra(EXTRA_JOB_ID, jobId)
            }
            context.startService(intent)
        }
    }
}
