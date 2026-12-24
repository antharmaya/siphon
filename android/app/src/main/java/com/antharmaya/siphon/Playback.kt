package com.antharmaya.siphon

import android.app.Activity
import android.app.ActivityManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService

/**
 * What plays is told to the phone: it shows on the lock screen and among the notifications, headphones and watches
 * can pause it, and a sound goes on when someone leaves Siphon. The player stays the viewer's: closing that ends it all.
 */
@OptIn(UnstableApi::class)
object Playback {
    @Volatile internal var session: MediaSession? = null
    @Volatile internal var service: PlayService? = null
    private var n = 0

    /** Called from the screen that plays, once it does. The latest one is the one the phone shows. */
    fun begin(from: Activity, player: Player): MediaSession {
        val c = from.applicationContext
        val back = PendingIntent.getActivity(c, 0, Intent(c, BackToPlay::class.java).putExtra(BackToPlay.TASK, from.taskId), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val s = MediaSession.Builder(c, player).setId("siphon-${n++}").setSessionActivity(back).build()
        session?.let { service?.removeSession(it) }
        session = s
        // Refused, it still plays; only the phone doesn't know of it.
        runCatching { service?.addSession(s) ?: c.startService(Intent(c, PlayService::class.java)) }
        return s
    }

    fun end(c: Context, s: MediaSession) {
        service?.removeSession(s)
        s.release()
        if (session === s) { session = null; c.applicationContext.stopService(Intent(c.applicationContext, PlayService::class.java)) }
    }
}

@OptIn(UnstableApi::class)
class PlayService : MediaSessionService() {
    override fun onCreate() {
        super.onCreate()
        setMediaNotificationProvider(DefaultMediaNotificationProvider.Builder(this).build().apply { setSmallIcon(R.drawable.ic_notification) })
        Playback.service = this
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Playback.session?.let { if (!isSessionAdded(it)) addSession(it) }
        super.onStartCommand(intent, flags, startId)
        return START_NOT_STICKY // without its screen there is nothing to go on with
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = Playback.session

    /** Swiped away means stop. */
    override fun onTaskRemoved(rootIntent: Intent?) = pauseAllPlayersAndStopSelf()

    override fun onDestroy() { Playback.service = null; super.onDestroy() }
}

/** From the notification back to the screen that plays, whichever of Siphon's it is. Shows nothing itself. */
class BackToPlay : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val want = intent.getIntExtra(TASK, -1)
        val tasks = getSystemService(ActivityManager::class.java).appTasks
        @Suppress("DEPRECATION")
        val task = tasks.firstOrNull { runCatching { (if (android.os.Build.VERSION.SDK_INT >= 29) it.taskInfo?.taskId else it.taskInfo?.id) == want }.getOrDefault(false) }
        if (task != null) task.moveToFront() else startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finish()
    }

    companion object { const val TASK = "task" }
}
