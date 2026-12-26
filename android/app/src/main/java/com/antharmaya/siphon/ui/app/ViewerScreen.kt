package com.antharmaya.siphon.ui.app

import com.antharmaya.siphon.model.row
import com.antharmaya.siphon.model.say
import android.app.Activity
import android.content.Context
import android.content.pm.ActivityInfo
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.view.TextureView
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.LongState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import com.antharmaya.siphon.R
import com.antharmaya.siphon.data.LibraryItem
import com.antharmaya.siphon.data.soundBeside
import com.antharmaya.siphon.model.LinkLooks
import com.antharmaya.siphon.model.SiphonFormatters
import com.antharmaya.siphon.ui.engine.rememberStill
import com.antharmaya.siphon.ui.theme.LocalLook
import com.antharmaya.siphon.ui.theme.Night
import com.antharmaya.siphon.ui.theme.Pace
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * One saved thing, large. A tap shows or hides everything around it and never stops it; swipe, or tap the
 * outer edge, for the next; pull down or pinch small to put it back. Pictures and videos both zoom. While a video plays the
 * controls leave by themselves, except for someone using a screen reader, who would lose them.
 */
@OptIn(UnstableApi::class)
@Composable
fun ViewerScreen(items: List<LibraryItem>, start: Int, onBack: () -> Unit, onShare: ((LibraryItem) -> Unit)?, onOpenWith: ((LibraryItem) -> Unit)?, onDelete: ((LibraryItem) -> Unit)?, onPace: (Pace) -> Unit = {}, /** The subtitle files that belong to a video. */ words: (LibraryItem) -> List<LibraryItem> = { emptyList() }, /** The folder below: nothing of it outside this screen (no lock-screen card, no small window, no sound once Siphon is left). */ alone: Boolean = false, /** For pictures of the screen: its details already open. */ detailsAtFirst: Boolean = false, /** A paused film's picture kept as a photo; null where nothing may be kept outside. */ onFrame: ((LibraryItem, Long) -> Unit)? = null, /** Keeping a stretch of a paused film, from where it stands. */ onTrim: ((LibraryItem, Long) -> Unit)? = null, /** Keeping a piece of a picture. */ onCrop: ((LibraryItem) -> Unit)? = null, onFit: ((LibraryItem) -> Unit)? = null) {
    if (items.isEmpty()) { LaunchedEffect(Unit) { onBack() }; return }
    val ctx = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val still = rememberStill()
    val spoken = remember { ctx.getSystemService(android.view.accessibility.AccessibilityManager::class.java)?.isTouchExplorationEnabled == true }
    val pager = rememberPagerState(start.coerceIn(0, items.lastIndex)) { items.size }
    val item = items[pager.currentPage.coerceIn(0, items.lastIndex)]
    val looks = item.kind == LibraryItem.Kind.PHOTO || item.kind == LibraryItem.Kind.VIDEO
    // The sound that went on after its screen was closed is taken up again where it is now; anything else ends it.
    val kept = remember { com.antharmaya.siphon.Playback.take(items[start.coerceIn(0, items.lastIndex)].uri).also { if (it == null) com.antharmaya.siphon.Playback.drop() } }
    val player = remember {
        (kept?.player as? ExoPlayer) ?: ExoPlayer.Builder(ctx).setHandleAudioBecomingNoisy(true).setWakeMode(C.WAKE_MODE_LOCAL)
            .setMediaSourceFactory(androidx.media3.exoplayer.source.DefaultMediaSourceFactory(ctx).setDataSourceFactory(com.antharmaya.siphon.engine.ArrivingSource.Factory(ctx)))
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true).build()
    }
    var playing by remember { mutableStateOf(player.isPlaying) }
    val watching = remember { Watching(ctx) }
    var loaded by remember { mutableStateOf(kept?.item) }
    var resumed by remember { mutableStateOf(false) } // it went on where it was left
    var dragging by remember { mutableStateOf(false) } // the time is being dragged; the video itself shows where
    var cues by remember { mutableStateOf<List<androidx.media3.common.text.Cue>>(emptyList()) }
    var tracks by remember { mutableStateOf(androidx.media3.common.Tracks.EMPTY) }
    var choosing by remember { mutableStateOf(false) }
    var letters by remember { mutableStateOf(watching.size) }
    var ready by remember { mutableStateOf(false) }
    var waits by remember { mutableStateOf(false) } // for a part that is still being downloaded
    var asked by remember { mutableStateOf(player.playWhenReady) } // to play, whether it can already or not
    var aspect by remember { mutableFloatStateOf(16f / 9) }
    var broken by remember { mutableStateOf<String?>(null) }
    // Read only where they are shown, so the time ticking on redraws the clock and nothing else.
    val at = remember { mutableLongStateOf(0L) }
    val length = remember { mutableLongStateOf(0L) }
    var speed by remember { mutableIntStateOf(Speed.NORMAL) } // in tenths
    var pacing by remember { mutableStateOf(false) } // the speed panel is open
    var held by remember { mutableStateOf<Int?>(null) } // the speed while a finger holds the video
    val haptic = LocalHapticFeedback.current
    var filled by remember { mutableStateOf(false) }
    val side = sideways()
    // Turning the phone fills the screen with a video, and turning it back leaves.
    val full = filled || (side && item.kind == LibraryItem.Kind.VIDEO)
    val beside = side && !looks
    var bars by remember { mutableStateOf(true) }
    var details by remember { mutableStateOf(detailsAtFirst) }
    val putFirst = remember { booleanArrayOf(true) } // the first thing put on keeps details as they were asked for
    var sure by remember(item.uri) { mutableStateOf(false) }
    var jumped by remember { mutableStateOf<Pair<Int, Int>?>(null) } // which way, and how often in a row
    var spot by remember { mutableStateOf<android.graphics.Rect?>(null) } // where the video is, for the small window it may turn into
    val zooms = remember { mutableStateMapOf<String, ZoomState>() }
    fun zoom(i: LibraryItem) = zooms.getOrPut(i.uri) { ZoomState() }
    val act = ctx as? Activity
    val small = floating(act as? androidx.activity.ComponentActivity, !alone && item.kind == LibraryItem.Kind.VIDEO && playing && broken == null, aspect, spot)
    val shown = (bars || !looks || spoken) && !small
    var covered by remember { mutableStateOf(0.dp) } // how far up the controls reach, for the subtitles
    // Details open under the picture, as a page below it: the picture moves up and makes room, nothing lies over it.
    val opens = details && !full && !beside
    val open by animateFloatAsState(if (opens) 1f else 0f, tween(LocalLook.current.ms(280)), label = "details")
    var below by remember { mutableFloatStateOf(0f) } // the height of what is under the picture, in pixels
    var tall by remember { mutableFloatStateOf(1f) }
    var wide by remember { mutableFloatStateOf(1f) }
    val detailsNow by rememberUpdatedState(opens)
    val density = LocalDensity.current
    // What a person asked for: it plays, or will by itself once the part it waits for is here.
    val wanted = playing || (waits && asked)

    /** Puts one on: what was playing is left where it was. */
    fun put(i: LibraryItem) {
        ready = false; broken = null; at.longValue = 0; length.longValue = i.durationMs ?: 0; if (!putFirst[0]) details = false; putFirst[0] = false; pacing = false; aspect = 16f / 9
        zooms.keys.filter { it != i.uri }.forEach(zooms::remove)
        loaded?.let { watching.leave(it, player.currentPosition, player.duration) }
        // From song to song nothing stops in between, or the phone would take the song off its lock screen for a moment.
        if (loaded?.kind != LibraryItem.Kind.SOUND || i.kind != LibraryItem.Kind.SOUND) { player.stop(); player.clearMediaItems() }
        loaded = null; resumed = false; cues = emptyList()
        if (i.kind == LibraryItem.Kind.VIDEO || i.kind == LibraryItem.Kind.SOUND) {
            val from = watching.left(i)
            player.speaks(watching)
            loaded = i; waits = false
            player.setMediaItem(played(i, words(i)), from); player.prepare(); player.play()
            at.longValue = from; resumed = from > 0
        }
    }
    val all by rememberUpdatedState(items)
    /** The next song by itself, also when nobody is looking. */
    fun goOn() {
        val n = all.indexOfFirst { it.uri == loaded?.uri }
        val next = all.getOrNull(n + 1)?.takeIf { n >= 0 && loaded?.kind == LibraryItem.Kind.SOUND && it.kind == LibraryItem.Kind.SOUND } ?: return
        put(next)
        scope.launch { pager.scrollToPage(n + 1) }
    }

    /** To another song, asked for here or on the lock screen. */
    fun song(way: Int) {
        val n = all.soundBeside(loaded?.uri, way) ?: return
        put(all[n])
        scope.launch { pager.scrollToPage(n) }
    }

    val session = remember { arrayOf(kept?.session) }
    /** Closing a song's screen doesn't end the song. Only in Siphon itself: what another app handed over ends with its screen. */
    fun stays() = !alone && act is com.antharmaya.siphon.MainActivity && loaded?.kind == LibraryItem.Kind.SOUND && player.playWhenReady && broken == null && player.playbackState != Player.STATE_ENDED && player.playbackState != Player.STATE_IDLE

    DisposableEffect(Unit) {
        val l = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) { if (!dragging) playing = isPlaying; view.keepScreenOn = isPlaying || dragging }
            override fun onPlayWhenReadyChanged(on: Boolean, reason: Int) { asked = on }
            override fun onCues(g: androidx.media3.common.text.CueGroup) { cues = g.cues }
            override fun onTracksChanged(now: androidx.media3.common.Tracks) { tracks = now }
            override fun onPlaybackStateChanged(state: Int) { if (state == Player.STATE_ENDED) { bars = true; goOn() }; waits = state == Player.STATE_BUFFERING && loaded?.let { com.antharmaya.siphon.engine.Arrivals.isOne(it.uri) } == true }
            override fun onRenderedFirstFrame() { ready = true }
            override fun onVideoSizeChanged(v: VideoSize) { if (v.width > 0 && v.height > 0) aspect = v.width * v.pixelWidthHeightRatio / v.height }
            override fun onPlayerError(error: PlaybackException) { broken = say(if (error.errorCode !in 2000..2999) R.string.too_much else if (loaded?.let { com.antharmaya.siphon.engine.Arrivals.isOne(it.uri) } == true) R.string.tor_stopped else R.string.file_didnt_open); bars = true }
        }
        player.addListener(l)
        onDispose { view.keepScreenOn = false; player.removeListener(l); loaded?.let { watching.leave(it, player.currentPosition, player.duration) }; if (stays()) com.antharmaya.siphon.Playback.keep(player, all, loaded!!, session[0]) else player.release() }
    }
    LaunchedEffect(pager.settledPage, items) { items.getOrNull(pager.settledPage)?.let { if (loaded?.uri != it.uri) put(it) } }
    LaunchedEffect(playing) { while (true) { at.longValue = player.currentPosition; if (player.duration > 0) length.longValue = player.duration; if (!playing) break; delay(200) } }
    // Kept as it goes too, in case the phone ends the app.
    LaunchedEffect(playing, loaded) { while (true) { loaded?.let { if (player.duration > 0) watching.leave(it, player.currentPosition, player.duration) }; if (!playing) break; delay(5_000) } }
    LaunchedEffect(resumed) { if (resumed) { delay(7_000); resumed = false } }
    LaunchedEffect(bars, playing, details, sure, pacing, speed, item.uri, dragging, choosing) { if (bars && playing && !details && !sure && !pacing && !dragging && !choosing && !spoken && item.kind == LibraryItem.Kind.VIDEO) { delay(3200); bars = false } }
    LaunchedEffect(speed, held) { player.setPlaybackSpeed((held ?: speed) / 10f) }
    LaunchedEffect(jumped) { if (jumped != null) { delay(700); jumped = null } }
    // A video that can't be seen waits. A sound goes on, and the phone shows it.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { if (alone || loaded?.kind != LibraryItem.Kind.SOUND) player.pause() }
    var told by remember { mutableStateOf(kept != null) }
    if (playing) SideEffect { told = true }
    if (told && act != null && !alone) DisposableEffect(Unit) { if (session[0] == null) session[0] = runCatching { com.antharmaya.siphon.Playback.begin(act, player) }.getOrNull(); onDispose { if (!stays()) session[0]?.let { com.antharmaya.siphon.Playback.end(ctx, it) } } }

    if (told && !alone) SideEffect { com.antharmaya.siphon.Playback.beside(session[0], all, loaded, ::song) }

    val window = remember(act) { act?.window?.let { WindowCompat.getInsetsController(it, view) } }
    DisposableEffect(filled) {
        if (filled && aspect > 1f) act?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        onDispose { act?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
    }
    DisposableEffect(full || !shown) {
        if (full || !shown) { window?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE; window?.hide(WindowInsetsCompat.Type.systemBars()) }
        onDispose { window?.show(WindowInsetsCompat.Type.systemBars()) }
    }
    // Back undoes what is open, the last first: pacing, zoom, filling the screen, the details; then the screen before.
    BackHandler(filled || pacing || zooms[item.uri]?.zoomed == true || details) { if (pacing) pacing = false else if (zooms[item.uri]?.zoomed == true) zoom(item).go(scope, 1f, null, still) else if (filled) filled = false else details = false }

    val pull = remember { Animatable(0f) }
    fun away() = (abs(pull.value) / 900f).coerceIn(0f, 1f)
    val resting by remember { derivedStateOf { away() < .04f } }
    val toggle = { if (player.playbackState == Player.STATE_ENDED) { player.seekTo(0); player.play() } else if (player.playWhenReady) player.pause() else player.play() }
    /** To the one before (-1) or after (1); false when there is none. */
    fun turn(way: Int): Boolean {
        val to = pager.currentPage + way
        if (to !in items.indices || full) return false
        scope.launch { if (still) pager.scrollToPage(to) else pager.animateScrollToPage(to, animationSpec = tween(320)) }
        return true
    }
    /** Dragged through: null when let go. The player shows each place as the finger gets there. */
    fun drag(to: Long?) {
        if (item.kind != LibraryItem.Kind.VIDEO) return
        // To an exact place, everything since the last whole picture must be here first: up to ten seconds of film.
        if (to != null) { if (!dragging) { player.setSeekParameters(if (com.antharmaya.siphon.engine.Arrivals.isOne(item.uri)) SeekParameters.CLOSEST_SYNC else SeekParameters.EXACT); dragging = true; player.setScrubbingModeEnabled(true) }; player.seekTo(to) }
        else if (dragging) { player.setScrubbingModeEnabled(false); dragging = false; playing = player.isPlaying }
    }
    fun jump(way: Int) {
        player.setSeekParameters(SeekParameters.EXACT)
        val to = (player.currentPosition + way * 10_000L).coerceIn(0, if (player.duration > 0) player.duration else Long.MAX_VALUE)
        player.seekTo(to); at.longValue = to
        jumped = way to (jumped?.takeIf { it.first == way }?.second ?: 0) + 1
    }

    Box(Modifier.fillMaxSize().onSizeChanged { tall = it.height.toFloat().coerceAtLeast(1f); wide = it.width.toFloat().coerceAtLeast(1f) }.drawBehind { drawRect(Color.Black.copy(alpha = 1 - away() * .9f)) }) {
        HorizontalPager(pager, Modifier.fillMaxSize(), userScrollEnabled = !full, key = { items[it].key }, beyondViewportPageCount = 1) { p ->
            val i = items[p]
            val here = p == pager.currentPage
            val drags by rememberUpdatedState(!full)
            Box(
                Modifier.fillMaxSize().pointerInput(i.uri) {
                    var moved = 0f
                    detectVerticalDragGestures(
                        onDragStart = { moved = 0f },
                        onDragEnd = {
                            when {
                                detailsNow -> if (moved > 60.dp.toPx()) details = false
                                moved < -60.dp.toPx() && pull.value == 0f -> details = true
                                pull.value > 130.dp.toPx() -> onBack()
                                else -> scope.launch { pull.animateTo(0f, spring(.75f, 420f)) }
                            }
                        },
                        onDragCancel = { scope.launch { pull.animateTo(0f) } },
                    ) { change, dy -> if (drags) { change.consume(); moved += dy; if (!detailsNow && moved > 0f) scope.launch { pull.snapTo((pull.value + dy).coerceAtLeast(0f)) } } }
                },
                if (beside) Alignment.CenterStart else Alignment.Center,
            ) {
                // A picture or video has one place: controls come and go over it, and it never moves for them.
                val size = if (beside) Modifier.sides().fillMaxWidth(.44f) else if (i.kind == LibraryItem.Kind.PHOTO || i.kind == LibraryItem.Kind.VIDEO) Modifier.fillMaxSize() else Modifier.fillMaxWidth().padding(bottom = 250.dp)
                Box(size.graphicsLayer {
                    if (here) {
                        // It moves into the room above the details, and shrinks only as much as it must to fit there.
                        val top = 76.dp.toPx()
                        val drawn = if (i.kind == LibraryItem.Kind.PHOTO || i.kind == LibraryItem.Kind.VIDEO) minOf(tall, wide / (if (i.kind == LibraryItem.Kind.VIDEO) aspect else i.shape ?: 1f)) else tall * .5f
                        val fit = ((tall - below - top) / drawn).coerceIn(.3f, 1f)
                        translationY = pull.value + open * (top - below) / 2
                        scaleX = (1 - away() * .34f) * (1 - open * (1 - fit)); scaleY = scaleX
                    }
                }, Alignment.Center) {
                    when (i.kind) {
                        LibraryItem.Kind.PHOTO, LibraryItem.Kind.VIDEO -> {
                            val film = i.kind == LibraryItem.Kind.VIDEO
                            Stage(
                                i, zoom(i), if (film) (if (here) aspect else 16f / 9) else 0f, still, bars = shown,
                                onTap = { if (pacing) pacing = false else bars = !bars }, onEdge = ::turn, onAway = onBack,
                                onSide = if (film && here) ::jump else null,
                                deeds = if (film && here) listOf(say(R.string.play_pause) to toggle, say(R.string.forward_10) to { jump(1) }, say(R.string.back_10) to { jump(-1) }) else emptyList(),
                                onHold = if (film && here) ({ on -> if (on) haptic.performHapticFeedback(HapticFeedbackType.LongPress); held = if (on) Speed.HELD else null }) else null,
                                onSlide = { n -> if (held != null) { val v = (Speed.HELD + n).coerceIn(Speed.ALL); if (v != held) { held = v; haptic.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick) } } },
                                mayHold = { player.isPlaying },
                                next = p < items.lastIndex, before = p > 0,
                            ) { close ->
                                if (film) Box(Modifier.fillMaxSize().travels(if (here) "pic:${i.uri}" else null).graphicsLayer { clip = pull.value > 0f; shape = androidx.compose.foundation.shape.RoundedCornerShape((away() * 40).dp) }) {
                                    if (here && pager.settledPage == p) AndroidView({ TextureView(it).also(player::setVideoTextureView) }, Modifier.fillMaxSize().onGloballyPositioned { c -> c.boundsInWindow().let { b -> spot = android.graphics.Rect(b.left.toInt(), b.top.toInt(), b.right.toInt(), b.bottom.toInt()) } }, onRelease = { player.clearVideoTextureView(it) })
                                    val a by animateFloatAsState(if (here && ready) 0f else 1f, label = "poster")
                                    if (a > 0f) Picture(i.pictures, i.name, Modifier.fillMaxSize().graphicsLayer { alpha = a }, i.kind)
                                } else {
                                    Picture(i.pictures, i.name, Modifier.fillMaxSize().travels(if (here) "pic:${i.uri}" else null), i.kind, scale = ContentScale.Fit)
                                    // The screen's size is enough until someone looks closer; then its own sharpness is fetched.
                                    if (close) AsyncImage(remember(i.uri) { ImageRequest.Builder(ctx).data(i.uri).size(4096).build() }, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                                }
                            }
                        }
                        else -> Box((if (beside) Modifier.fillMaxHeight(.72f) else Modifier.fillMaxWidth(.82f)).aspectRatio(1f, matchHeightConstraintsFirst = beside).travels(if (here) "pic:${i.uri}" else null).clip(rounded(40.dp))) {
                            Picture(i.pictures, i.name, Modifier.fillMaxSize(), i.kind, loading = i.kind == LibraryItem.Kind.SOUND && playing && here)
                            if (i.kind != LibraryItem.Kind.SOUND) { Shade(); Text(i.name.substringAfterLast('.', "").uppercase(), Modifier.align(Alignment.Center), Night.Ink, fontSize = 54.sp, fontWeight = FontWeight.Bold) }
                        }
                    }
                }
            }
        }

        if (item.kind == LibraryItem.Kind.VIDEO && zooms[item.uri]?.zoomed != true && pull.value == 0f) {
            Subtitles(cues, aspect, if (shown) covered else 0.dp, full && !small, if (small) letters * .6f else letters)
        }
        if (choosing) TracksSheet(player, tracks, letters, { letters = it; watching.size = it }) { choosing = false }

        held?.let { v ->
            Row(Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 18.dp).clip(rounded(24.dp)).background(Color.Black.copy(alpha = .72f)).padding(18.dp, 11.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Text(Speed.words(v), color = Night.Ink, fontSize = 18.sp, fontWeight = FontWeight.Bold); Text(say(R.string.while_hold), color = Night.Ink, fontSize = 15.sp)
            }
        }
        // With the controls away there would be a picture standing still, and no word why.
        if (waits && asked && !shown && !small && held == null && jumped == null) {
            Text(say(R.string.waiting_part), Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 18.dp).clip(rounded(24.dp)).background(Color.Black.copy(alpha = .72f)).padding(18.dp, 11.dp).semantics { liveRegion = LiveRegionMode.Polite }, Night.Ink, fontSize = 15.sp)
        }
        jumped?.let { (way, times) ->
            Row(Modifier.align(if (way > 0) androidx.compose.ui.AbsoluteAlignment.CenterRight else androidx.compose.ui.AbsoluteAlignment.CenterLeft).padding(horizontal = 34.dp).clip(rounded(24.dp)).background(Color.Black.copy(alpha = .72f)).padding(18.dp, 12.dp).semantics { liveRegion = LiveRegionMode.Polite }, Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Ic(if (way > 0) R.drawable.ph_arrow_clockwise else R.drawable.ph_arrow_counter_clockwise, null, 22.dp)
                Text("${times * 10} s", color = Night.Ink, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        val a by animateFloatAsState(if (shown && resting && held == null) 1f else 0f, tween(LocalLook.current.ms(200)), label = "controls")
        // Gone, they take no touches either.
        if (shown || a > .01f) Box(Modifier.fillMaxSize().sides().graphicsLayer { alpha = a }) {
            val plays = broken == null && (item.kind == LibraryItem.Kind.VIDEO || item.kind == LibraryItem.Kind.SOUND)
            Row(Modifier.statusBarsPadding().padding(20.dp, 12.dp).fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                RoundButton(R.drawable.ph_arrow_left, say(R.string.back), { if (filled) filled = false else onBack() }, bg = Color.Black.copy(alpha = .72f))
                if (!full && item.kind == LibraryItem.Kind.PHOTO) Column(Modifier.weight(1f)) { Say(item.title, Night.Ink, 16.sp, FontWeight.SemiBold, maxLines = 1); Say(whence(item), size = 14.sp, maxLines = 1) } else Box(Modifier.weight(1f))
                if (plays) Tap({ pacing = !pacing }, Modifier.semantics { contentDescription = say(R.string.speed_times, Speed.words(speed).dropLast(1)) }, if (pacing) say(R.string.close) else say(R.string.change_it)) {
                    Box(Modifier.heightIn(min = 48.dp).widthIn(min = 56.dp).clip(rounded(24.dp)).background(if (pacing || speed != Speed.NORMAL) Night.Ink else Color.Black.copy(alpha = .72f)).padding(horizontal = 14.dp), Alignment.Center) { Text(Speed.words(speed), Modifier.clearAndSetSemantics { }, if (pacing || speed != Speed.NORMAL) Color.Black else Night.Ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold) }
                }
                if (plays && (tracks.of(C.TRACK_TYPE_TEXT).isNotEmpty() || tracks.of(C.TRACK_TYPE_AUDIO).size > 1)) RoundButton(R.drawable.ph_subtitles, say(R.string.subs_and_sound), { choosing = true }, bg = Color.Black.copy(alpha = .72f))
                if (zooms[item.uri]?.zoomed == true) RoundButton(R.drawable.ph_corners_in, say(R.string.fit_screen), { zoom(item).go(scope, 1f, null, still) }, bg = Color.Black.copy(alpha = .72f))
                else if (item.kind == LibraryItem.Kind.VIDEO && (filled || !side)) RoundButton(if (full) R.drawable.ph_corners_in else R.drawable.ph_corners_out, if (full) say(R.string.leave_full) else say(R.string.fill_screen), { filled = !filled; bars = true }, bg = Color.Black.copy(alpha = .72f))
            }
            Column((if (beside) Modifier.align(Alignment.BottomEnd).fillMaxWidth(.54f) else Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(if (opens) Brush.verticalGradient(0f to Color.Transparent, .06f to Night.Bg, 1f to Night.Bg) else Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .8f))))).onSizeChanged { covered = with(density) { it.height.toDp() }; below = if (opens) it.height.toFloat() else below }.navigationBarsPadding().padding(20.dp, 24.dp, 20.dp, 16.dp), Arrangement.spacedBy(12.dp)) {
                // The wheel takes the place of what the thumb was at, and gives it back.
                if (pacing && plays) {
                    if (LocalLook.current.pace == Pace.WHEEL) SpeedWheel(speed, { speed = it }, Modifier.align(Alignment.CenterHorizontally)) { onPace(Pace.FILM) }
                    else SpeedFilm(speed, rememberFrames(item, length.longValue), item.name, item.kind == LibraryItem.Kind.SOUND, { speed = it }, Modifier.align(Alignment.CenterHorizontally)) { onPace(Pace.WHEEL) }
                    return@Column
                }
                if (!full && item.kind != LibraryItem.Kind.PHOTO) Column { val song = item.kind == LibraryItem.Kind.SOUND; Big(if (song) item.called else item.title, 24.sp, maxLines = 2); Gap(4.dp); if (song) item.by?.let { Say(it, Night.Ink, 18.sp, maxLines = 1); Gap(2.dp) }; Say(broken ?: if (waits) say(R.string.waiting_part) else whence(item), if (broken != null) Night.Warn else if (waits) Night.Live else Night.Muted) }
                if (details) Column(Modifier.fillMaxWidth().padding(top = 2.dp), Arrangement.spacedBy(14.dp)) {
                    if (broken == null) LocalGone.current.gone(item)?.let { GoneNote(it) }
                    item.source?.let { Fact(R.drawable.ph_globe_simple, say(R.string.from_x, it), kept(item)) { StillOnline(item) } }
                    Fact(R.drawable.ph_file, item.name, listOfNotNull(SiphonFormatters.formatBytes(item.size).takeIf { it.isNotEmpty() }, if (length.longValue > 0) say(R.string.x_long, LinkLooks.formatDuration(length.longValue / 1000.0)) else null).row().ifEmpty { null })
                    (if (item.folder == null) say(R.string.in_downloads) else item.folder.ifEmpty { null }?.let { say(R.string.in_place, it) })?.let { Fact(R.drawable.ph_folder_simple, it, null) }
                }
                if (broken == null && (item.kind == LibraryItem.Kind.VIDEO || item.kind == LibraryItem.Kind.SOUND)) {
                    if (resumed) SmallButton(say(R.string.from_start), { player.seekTo(0); at.longValue = 0; resumed = false }, ink = Night.Ink)
                    Controls(wanted, at, length, toggle, { player.seekTo(it); at.longValue = it }, ::jump, ::drag,
                        before = { if (player.currentPosition < com.antharmaya.siphon.Deck.BEGUN && items.soundBeside(item.uri, -1) != null) song(-1) else { player.seekTo(0); at.longValue = 0 } }.takeIf { item.kind == LibraryItem.Kind.SOUND && (items.soundBeside(item.uri, -1) ?: items.soundBeside(item.uri, 1)) != null },
                        after = { song(1) }.takeIf { item.kind == LibraryItem.Kind.SOUND && items.soundBeside(item.uri, 1) != null })
                }
                val fit = onFit?.takeIf { broken != null && item.kind == LibraryItem.Kind.VIDEO && item.url != null }
                if (fit != null) MainButton(say(R.string.get_fits), { fit(item) }, icon = R.drawable.ph_download_simple)
                if (fit != null && onOpenWith != null) QuietButton(say(R.string.open_other), { onOpenWith(item) }, icon = R.drawable.ph_arrow_square_out)
                else if (onOpenWith != null && (broken != null || item.kind.plain)) MainButton(say(R.string.open_other), { onOpenWith(item) }, icon = R.drawable.ph_arrow_square_out)
                if (!full) Row(Modifier.fillMaxWidth(), Arrangement.SpaceEvenly) {
                    if (onShare != null) Act(R.drawable.ph_share_fat, say(R.string.share), Modifier.weight(1f)) { onShare(item) }
                    // Only where each fits: a stretch of a film or the picture it shows while it stands still; a piece of a picture.
                    if (onTrim != null && item.kind == LibraryItem.Kind.VIDEO && !playing && broken == null) Act(R.drawable.ph_scissors, say(R.string.trim), Modifier.weight(1f)) { onTrim(item, player.currentPosition) }
                    if (onCrop != null && item.kind == LibraryItem.Kind.PHOTO && com.antharmaya.siphon.data.Cut.crops(item.mimeType) && broken == null) Act(R.drawable.ph_crop, say(R.string.crop), Modifier.weight(1f)) { onCrop(item) }
                    if (onFrame != null && item.kind == LibraryItem.Kind.VIDEO && !playing && broken == null) Act(R.drawable.ph_camera, say(R.string.save_frame), Modifier.weight(1f)) { onFrame(item, player.currentPosition) }
                    Act(R.drawable.ph_info, say(R.string.details), Modifier.weight(1f), if (details) LocalLook.current.accent.color else Night.Ink) { details = !details }
                    // Android asks by itself before another app's file goes to the bin.
                    if (onDelete != null) Act(R.drawable.ph_trash, if (sure) say(R.string.really) else say(R.string.delete), Modifier.weight(1f), if (sure) Night.Bad else Night.Ink) { if (sure || (item.folder != null && android.os.Build.VERSION.SDK_INT >= 30)) onDelete(item) else sure = true }
                }
            }
        }
    }
}

/**
 * Where a picture or video is looked at: it fits, and can be brought closer. [onSide]: what a double tap
 * on the left (-1) or right (1) does; without it a double tap anywhere zooms. [deeds] are offered to screen readers too.
 */
@Composable
private fun Stage(i: LibraryItem, z: ZoomState, shape: Float, still: Boolean, bars: Boolean, onTap: () -> Unit, onEdge: (Int) -> Boolean, onAway: () -> Unit, onSide: ((Int) -> Unit)?, deeds: List<Pair<String, () -> Unit>>, next: Boolean, before: Boolean, onHold: ((Boolean) -> Unit)?, onSlide: (Int) -> Unit, mayHold: () -> Boolean, content: @Composable (close: Boolean) -> Unit) {
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    val tap by rememberUpdatedState(onTap)
    val edge by rememberUpdatedState(onEdge)
    val away by rememberUpdatedState(onAway)
    val sideways by rememberUpdatedState(onSide)
    val calm by rememberUpdatedState(still)
    val hold by rememberUpdatedState(onHold)
    val slide by rememberUpdatedState(onSlide)
    val may by rememberUpdatedState(mayHold)
    if (shape > 0f) SideEffect { z.shape = shape } else LaunchedEffect(i.uri) { if (z.shape == 0f) z.shape = withContext(Dispatchers.IO) { photoShape(ctx, i.uri) } }
    val close by remember(z) { derivedStateOf { z.scale > 1.4f } }
    var sharp by remember(z) { mutableStateOf(false) }
    if (close) SideEffect { sharp = true }
    Box(
        Modifier.fillMaxSize().onSizeChanged { z.room = Size(it.width.toFloat(), it.height.toFloat()) }
            .semantics {
                contentDescription = "${i.title}, ${if (i.kind == LibraryItem.Kind.VIDEO) "video" else "photo"}"
                if (z.zoomed) stateDescription = say(R.string.times_larger, (z.scale * 10).roundToInt() / 10f)
                onClick(if (bars) say(R.string.hide_controls) else say(R.string.show_controls)) { tap(); true }
                customActions = listOfNotNull((say(R.string.next) to { edge(1); Unit }).takeIf { next }, (say(R.string.previous) to { edge(-1); Unit }).takeIf { before }).plus(deeds).map { (n, f) -> CustomAccessibilityAction(n) { f(); true } } + CustomAccessibilityAction(if (z.zoomed) say(R.string.fit_screen) else say(R.string.zoom_in)) { z.toggle(scope, null, calm); true }
            }
            .pointerInput(z) {
                detectTapGestures(onTap = { o ->
                    // The outer edge turns to the next one, as in a book; anywhere else, and past the last one, it is the controls.
                    val rim = minOf(size.width * .17f, 84.dp.toPx())
                    val way = if (o.x < rim) -1 else if (o.x > size.width - rim) 1 else 0
                    if (way == 0 || z.zoomed || !edge(way)) tap()
                }, onDoubleTap = { o ->
                    val third = size.width / 3f
                    val s = sideways
                    if (s != null && !z.zoomed && (o.x < third || o.x > third * 2)) s(if (o.x < third) -1 else 1) else z.toggle(scope, o, calm)
                })
            }
            .pointerInput(z) { zooms(z, scope, { calm }) { away() } }
            .pointerInput(z) { holds({ hold != null && may() }, { hold?.invoke(it) }, { slide(it) }) },
        Alignment.Center,
    ) {
        val fit = if (shape > 0f) Modifier.layout { m, c ->
            val f = if (c.maxWidth.toFloat() / c.maxHeight > shape) IntSize((c.maxHeight * shape).roundToInt(), c.maxHeight) else IntSize(c.maxWidth, (c.maxWidth / shape).roundToInt())
            val p = m.measure(Constraints.fixed(f.width, f.height)); layout(p.width, p.height) { p.place(0, 0) }
        } else Modifier.fillMaxSize()
        Box(Modifier.zoomed(z).then(fit)) { content(sharp) }
    }
}

/** Width over height as it is shown, read from the first bytes; 0 when the file doesn't say. */
private fun photoShape(ctx: Context, uri: String): Float = runCatching {
    val u = Uri.parse(uri)
    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    ctx.contentResolver.openInputStream(u)?.use { BitmapFactory.decodeStream(it, null, o) }
    val turned = runCatching { ctx.contentResolver.openInputStream(u)?.use { android.media.ExifInterface(it).getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 1) in 5..8 } }.getOrNull() == true
    if (o.outWidth <= 0 || o.outHeight <= 0) 0f else if (turned) o.outHeight.toFloat() / o.outWidth else o.outWidth.toFloat() / o.outHeight
}.getOrDefault(0f)

/** A few of a video's own frames, spread over its length, kept small in the app's cache. They come one by one. */
@Composable
private fun rememberFrames(i: LibraryItem, length: Long): List<String> {
    val ctx = LocalContext.current
    val known = length > 0
    val frames by produceState(emptyList<String>(), i.uri, known) {
        if (i.kind != LibraryItem.Kind.VIDEO || !known) return@produceState
        withContext(Dispatchers.IO) {
            val dir = File(ctx.cacheDir, "frames").apply { mkdirs() }
            // Only the last few videos' are kept.
            dir.listFiles().orEmpty().sortedByDescending { it.lastModified() }.drop(FRAMES * 6).forEach { it.delete() }
            val r = MediaMetadataRetriever()
            runCatching {
                r.setDataSource(ctx, Uri.parse(i.uri))
                for (n in 0 until FRAMES) {
                    val f = File(dir, "${i.uri.hashCode().toUInt()}-$n.jpg")
                    if (!f.isFile) {
                        val b = r.getFrameAtTime(length * 1000 * (2 * n + 1) / (2 * FRAMES), MediaMetadataRetriever.OPTION_CLOSEST_SYNC) ?: continue
                        val k = 260f / b.height
                        val small = android.graphics.Bitmap.createScaledBitmap(b, (b.width * k).toInt().coerceAtLeast(1), 260, true)
                        f.outputStream().use { small.compress(android.graphics.Bitmap.CompressFormat.JPEG, 80, it) }
                    }
                    value = value + Uri.fromFile(f).toString()
                }
            }
            runCatching { r.release() }
        }
    }
    return frames
}

@Composable
private fun whence(i: LibraryItem) = listOfNotNull(i.source?.let { say(R.string.from_x, it) }, SiphonFormatters.formatBytes(i.size).takeIf { it.isNotEmpty() }).row()
    .let { line -> if (LocalGone.current.gone(i) == null) line else listOf(line, say(R.string.gone_title)).filter { it.isNotEmpty() }.joinToString(" · ") }

@Composable
private fun Act(icon: Int, label: String, modifier: Modifier, tint: Color = Night.Ink, onClick: () -> Unit) = Tap(onClick, modifier) {
    // Light: the picture is what is looked at, so the buttons are an icon and a word, with no slab behind them.
    Column(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(vertical = 6.dp), Arrangement.spacedBy(4.dp), Alignment.CenterHorizontally) {
        Ic(icon, null, 24.dp, tint); Text(label, color = tint, fontSize = 12.5.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

/** One line of a thing's details: what it is, a quieter line under it, and what can be done there. */
@Composable
private fun Fact(icon: Int, text: String, under: String?, end: (@Composable () -> Unit)? = null) = Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
    Ic(icon, null, 22.dp, Night.Muted)
    Column(Modifier.weight(1f)) { Say(text, Night.Ink, 15.sp, maxLines = 2); under?.let { Say(it, size = 14.sp, maxLines = 1) } }
    end?.invoke()
}

/** When it was kept, in the phone's own words for a day. */
private fun kept(i: LibraryItem) = java.time.format.DateTimeFormatter.ofLocalizedDate(java.time.format.FormatStyle.MEDIUM).withLocale(com.antharmaya.siphon.model.Words.locale).format(i.day)

@Composable
private fun Controls(playing: Boolean, at: LongState, length: LongState, onToggle: () -> Unit, onSeek: (Long) -> Unit, onJump: (Int) -> Unit, onDrag: (Long?) -> Unit, before: (() -> Unit)? = null, after: (() -> Unit)? = null) = LeftToRight { Column {
    Timeline(at, length, onSeek, onDrag)
    // Among other songs there is one before and one after, as on the lock screen.
    val row = before != null || after != null
    Row(Modifier.fillMaxWidth(), if (row) Arrangement.SpaceEvenly else Arrangement.spacedBy(26.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
        if (row) { if (before != null) RoundButton(R.drawable.ph_skip_back_fill, say(R.string.previous), before, size = 48.dp, bg = Color.Transparent) else Box(Modifier.size(48.dp)) }
        RoundButton(R.drawable.ph_arrow_counter_clockwise, say(R.string.back_10), { onJump(-1) }, size = if (row) 52.dp else 60.dp, bg = Color.Transparent)
        RoundButton(if (playing) R.drawable.ph_pause_fill else R.drawable.ph_play_fill, if (playing) say(R.string.pause) else say(R.string.play), onToggle, size = 78.dp, bg = Night.Ink, tint = Color.Black)
        RoundButton(R.drawable.ph_arrow_clockwise, say(R.string.forward_10), { onJump(1) }, size = if (row) 52.dp else 60.dp, bg = Color.Transparent)
        if (row) { if (after != null) RoundButton(R.drawable.ph_skip_forward_fill, say(R.string.next), after, size = 48.dp, bg = Color.Transparent) else Box(Modifier.size(48.dp)) }
    }
} }

/** Time runs from left to right on every player, also where words start from the right. */
@Composable
private fun LeftToRight(content: @Composable () -> Unit) = androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalLayoutDirection provides androidx.compose.ui.unit.LayoutDirection.Ltr, content = content)

/** The only part that is drawn again as time passes. */
@Composable
private fun Timeline(at: LongState, length: LongState, onSeek: (Long) -> Unit, onDrag: (Long?) -> Unit) {
    var held by remember { mutableStateOf<Float?>(null) }
    val now = held?.toLong() ?: at.longValue
    val all = length.longValue
    val c = LocalLook.current.accent.color
    Slider(now.toFloat().coerceIn(0f, all.coerceAtLeast(1).toFloat()), { held = it; onDrag(it.toLong()) }, Modifier.semantics { contentDescription = say(R.string.where_it_is); stateDescription = say(R.string.n_of_n, clock(now), clock(all)) }, valueRange = 0f..all.coerceAtLeast(1).toFloat(), onValueChangeFinished = { held?.let { onSeek(it.toLong()) }; held = null; onDrag(null) },
        colors = SliderDefaults.colors(thumbColor = Night.Ink, activeTrackColor = c, inactiveTrackColor = Night.PanelHigh))
    Row(Modifier.fillMaxWidth().clearAndSetSemantics { }, Arrangement.SpaceBetween) { Say(clock(now), size = 14.sp, weight = FontWeight.SemiBold); Say(clock(all), size = 14.sp, weight = FontWeight.SemiBold) }
}

internal fun clock(ms: Long): String = LinkLooks.formatDuration(ms / 1000.0).ifEmpty { "0:00" }.let { if (it.contains("h")) SiphonFormatters.formatDuration(ms / 1000.0) else it }
