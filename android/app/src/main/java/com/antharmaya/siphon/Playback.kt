package com.antharmaya.siphon

import android.app.Activity
import android.app.ActivityManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSourceBitmapLoader
import androidx.media3.session.CacheBitmapLoader
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.antharmaya.siphon.data.LibraryItem
import com.antharmaya.siphon.data.soundBeside
import com.antharmaya.siphon.ui.app.played

/**
 * What plays is told to the phone: it shows on the lock screen and among the notifications, headphones and watches
 * can pause it, and a sound goes on when someone leaves Siphon. The player stays the viewer's: closing that ends it all.
 */
@OptIn(UnstableApi::class)
object Playback {
    /** A sound that goes on inside Siphon after its screen was closed; Home and the library show it. */
    class Now(val player: Player, val items: List<LibraryItem>, val item: LibraryItem, internal val session: MediaSession?)

    var now by mutableStateOf<Now?>(null)
        private set

    private val next = object : Player.Listener {
        override fun onPlaybackStateChanged(state: Int) {
            val n = now ?: return
            if (state != Player.STATE_ENDED) return
            val after = n.items.getOrNull(n.items.indexOfFirst { it.uri == n.item.uri } + 1)?.takeIf { it.kind == LibraryItem.Kind.SOUND } ?: return drop()
            put(n, after)
        }
        override fun onPlayerError(error: androidx.media3.common.PlaybackException) = drop()
    }

    private fun put(n: Now, i: LibraryItem) {
        now = Now(n.player, n.items, i, n.session)
        n.player.setMediaItem(played(i, emptyList())); n.player.prepare(); n.player.play()
        beside(n.session, n.items, i, ::turn)
    }

    private fun turn(way: Int) { now?.let { n -> n.items.soundBeside(n.item.uri, way)?.let { put(n, n.items[it]) } } }

    /** What the phone's own buttons, headphones and watches can turn to from [item], and who does it. */
    fun beside(session: MediaSession?, items: List<LibraryItem>, item: LibraryItem?, go: (Int) -> Unit) {
        val deck = session?.player as? Deck ?: return
        deck.go = go
        val sound = item?.kind == LibraryItem.Kind.SOUND
        deck.near(sound && items.soundBeside(item?.uri, -1) != null, sound && items.soundBeside(item?.uri, 1) != null)
    }

    /** The screen closes, the sound stays. */
    fun keep(player: Player, items: List<LibraryItem>, item: LibraryItem, session: MediaSession?) { drop(); now = Now(player, items, item, session); player.addListener(next); beside(session, items, item, ::turn) }

    /** Back on its own screen, at the very moment it is at. Null when it is something else that is opened. */
    fun take(uri: String): Now? = now?.takeIf { it.item.uri == uri }?.also { it.player.removeListener(next); now = null }

    fun drop() {
        val n = now ?: return
        now = null
        n.player.removeListener(next)
        val s = n.session
        if (s != null) end(null, s)
        n.player.release()
    }

    @Volatile internal var session: MediaSession? = null
    @Volatile internal var service: PlayService? = null
    private var n = 0

    /** Called from the screen that plays, once it does. The latest one is the one the phone shows. */
    fun begin(from: Activity, player: Player): MediaSession {
        val c = from.applicationContext
        val back = PendingIntent.getActivity(c, 0, Intent(c, BackToPlay::class.java).putExtra(BackToPlay.TASK, from.taskId), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val s = MediaSession.Builder(c, Deck(player)).setBitmapLoader(CacheBitmapLoader(Covers(DataSourceBitmapLoader.Builder(c).build()))).setId("siphon-${n++}").setSessionActivity(back).build()
        session?.let { service?.removeSession(it) }
        session = s
        // Refused, it still plays; only the phone doesn't know of it.
        runCatching { service?.addSession(s) ?: c.startService(Intent(c, PlayService::class.java)) }
        return s
    }

    fun end(c: Context?, s: MediaSession) {
        val at = service
        at?.removeSession(s)
        s.release()
        if (session === s) { session = null; at?.stopSelf() ?: c?.applicationContext?.let { it.stopService(Intent(it, PlayService::class.java)) } }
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
    override fun onTaskRemoved(rootIntent: Intent?) { pauseAllPlayersAndStopSelf(); Playback.drop() }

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
