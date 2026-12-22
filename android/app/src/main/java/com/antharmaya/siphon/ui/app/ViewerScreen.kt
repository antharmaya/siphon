package com.antharmaya.siphon.ui.app

import android.app.Activity
import android.content.pm.ActivityInfo
import android.view.TextureView
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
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
import com.antharmaya.siphon.R
import com.antharmaya.siphon.data.LibraryItem
import com.antharmaya.siphon.model.LinkLooks
import com.antharmaya.siphon.model.SiphonFormatters
import com.antharmaya.siphon.ui.engine.MarkState
import com.antharmaya.siphon.ui.engine.StreamMark
import com.antharmaya.siphon.ui.theme.LocalLook
import com.antharmaya.siphon.ui.theme.Night
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * One saved thing, large. Swipe sideways for the next, pull down to put it back where it came from.
 * Videos and sound play here; pictures zoom; anything else opens in the app that knows it.
 */
@OptIn(UnstableApi::class)
@Composable
fun ViewerScreen(items: List<LibraryItem>, start: Int, onBack: () -> Unit, onShare: (LibraryItem) -> Unit, onOpenWith: (LibraryItem) -> Unit, onDelete: (LibraryItem) -> Unit, onFit: ((LibraryItem) -> Unit)? = null) {
    if (items.isEmpty()) { LaunchedEffect(Unit) { onBack() }; return }
    val ctx = LocalContext.current
    val view = LocalView.current
    val pager = rememberPagerState(start.coerceIn(0, items.lastIndex)) { items.size }
    val item = items[pager.currentPage.coerceIn(0, items.lastIndex)]
    val player = remember {
        ExoPlayer.Builder(ctx).setHandleAudioBecomingNoisy(true)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true).build()
    }
    var playing by remember { mutableStateOf(false) }
    var ready by remember { mutableStateOf(false) }
    var aspect by remember { mutableFloatStateOf(16f / 9) }
    var broken by remember { mutableStateOf<String?>(null) }
    var at by remember { mutableLongStateOf(0L) }
    var length by remember { mutableLongStateOf(0L) }
    var speed by remember { mutableFloatStateOf(1f) }
    var filled by remember { mutableStateOf(false) }
    val side = sideways()
    // Turning the phone fills the screen with a video, and turning it back leaves.
    val full = filled || (side && item.kind == LibraryItem.Kind.VIDEO)
    val beside = side && item.kind != LibraryItem.Kind.VIDEO && item.kind != LibraryItem.Kind.PHOTO
    var bars by remember { mutableStateOf(true) }
    var zoomed by remember { mutableStateOf(false) }
    var details by remember { mutableStateOf(false) }
    var sure by remember(item.uri) { mutableStateOf(false) }

    DisposableEffect(Unit) {
        val l = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) { playing = isPlaying; view.keepScreenOn = isPlaying }
            override fun onRenderedFirstFrame() { ready = true }
            override fun onVideoSizeChanged(v: VideoSize) { if (v.width > 0 && v.height > 0) aspect = v.width * v.pixelWidthHeightRatio / v.height }
            override fun onPlayerError(error: PlaybackException) { broken = "This one is more than this phone can play." }
        }
        player.addListener(l)
        onDispose { view.keepScreenOn = false; player.removeListener(l); player.release() }
    }
    LaunchedEffect(pager.settledPage, items) {
        val i = items.getOrNull(pager.settledPage) ?: return@LaunchedEffect
        ready = false; broken = null; at = 0; length = i.durationMs ?: 0; details = false; zoomed = false; aspect = 16f / 9
        player.stop(); player.clearMediaItems()
        if (i.kind == LibraryItem.Kind.VIDEO || i.kind == LibraryItem.Kind.SOUND) { player.setMediaItem(MediaItem.fromUri(i.uri)); player.prepare(); player.play() }
    }
    LaunchedEffect(playing) { while (true) { at = player.currentPosition; if (player.duration > 0) length = player.duration; if (!playing) break; delay(200) } }
    LaunchedEffect(full) { if (!full) bars = true }
    LaunchedEffect(full, bars, playing) { if (full && bars && playing) { delay(2600); bars = false } }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { player.pause() }

    val act = ctx as? Activity
    DisposableEffect(full, filled) {
        val c = act?.window?.let { WindowCompat.getInsetsController(it, view) }
        if (full) {
            if (filled && aspect > 1f) act?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            c?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            c?.hide(WindowInsetsCompat.Type.systemBars())
        }
        onDispose { act?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED; c?.show(WindowInsetsCompat.Type.systemBars()) }
    }
    BackHandler(filled) { filled = false }

    val pull = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val away = (abs(pull.value) / 900f).coerceIn(0f, 1f)
    val toggle = { if (player.playbackState == Player.STATE_ENDED) player.seekTo(0); if (player.isPlaying) player.pause() else player.play() }

    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 1 - away * .9f))) {
        HorizontalPager(pager, Modifier.fillMaxSize(), userScrollEnabled = !zoomed && !full, key = { items[it].key }, beyondViewportPageCount = 0) { p ->
            val i = items[p]
            val here = p == pager.currentPage
            Box(
                Modifier.fillMaxSize().then(if (zoomed || full) Modifier else Modifier.pointerInput(i.uri) {
                    detectVerticalDragGestures(
                        onDragEnd = { if (pull.value > 130.dp.toPx()) onBack() else scope.launch { pull.animateTo(0f, spring(.75f, 420f)) } },
                        onDragCancel = { scope.launch { pull.animateTo(0f) } },
                    ) { change, dy -> change.consume(); scope.launch { pull.snapTo((pull.value + dy).coerceAtLeast(0f)) } }
                }),
                if (beside) Alignment.CenterStart else Alignment.Center,
            ) {
                val size = if (beside) Modifier.sides().fillMaxWidth(.44f) else if (full) Modifier.fillMaxSize() else Modifier.fillMaxWidth().padding(bottom = if (i.kind == LibraryItem.Kind.PHOTO) 0.dp else 210.dp)
                Box(size.offset { IntOffset(0, if (here) pull.value.roundToInt() else 0) }.graphicsLayer { if (here) { scaleX = 1 - away * .34f; scaleY = scaleX } }, Alignment.Center) {
                    when (i.kind) {
                        LibraryItem.Kind.PHOTO -> Zoom(i, here, onZoom = { zoomed = it }, onTap = { bars = !bars })
                        LibraryItem.Kind.VIDEO -> Box((if (full) Modifier.fillMaxSize() else Modifier.fillMaxWidth()).pointerInput(Unit) { detectTapGestures(onTap = { if (full) bars = !bars else toggle() }, onDoubleTap = { o -> player.seekTo((player.currentPosition + if (o.x > this.size.width / 2) 10_000 else -10_000).coerceAtLeast(0)) }) }, Alignment.Center) {
                            Box(Modifier.aspectRatio(if (here) aspect else 16f / 9, matchHeightConstraintsFirst = full && aspect < 1.9f).heightIn(max = 620.dp).travels(if (here) "pic:${i.uri}" else null).clip(rounded(if (full) 0.dp else (away * 40).dp))) {
                                if (here && pager.settledPage == p) AndroidView({ TextureView(it).also(player::setVideoTextureView) }, Modifier.fillMaxSize(), onRelease = { player.clearVideoTextureView(it) })
                                val a by animateFloatAsState(if (here && ready) 0f else 1f, label = "poster")
                                if (a > 0f) Picture(i.pictures, i.name, Modifier.fillMaxSize().graphicsLayer { alpha = a }, i.kind)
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

        val shown = (if (full) bars else true) && away < .04f
        val a by animateFloatAsState(if (shown) 1f else 0f, label = "controls")
        if (a > .01f) Box(Modifier.fillMaxSize().sides().graphicsLayer { alpha = a }) {
            Row(Modifier.statusBarsPadding().padding(20.dp, 12.dp).fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                RoundButton(R.drawable.ph_arrow_left, "Back", { if (filled) filled = false else onBack() }, bg = Color.Black.copy(alpha = .72f))
                if (!full && item.kind == LibraryItem.Kind.PHOTO) Column(Modifier.weight(1f)) { Say(item.title, Night.Ink, 16.sp, FontWeight.SemiBold, maxLines = 1); Say(whence(item), size = 14.sp, maxLines = 1) } else Box(Modifier.weight(1f))
                if (item.kind == LibraryItem.Kind.VIDEO && (filled || !side)) RoundButton(if (full) R.drawable.ph_corners_in else R.drawable.ph_corners_out, if (full) "Leave full screen" else "Fill the screen", { filled = !filled; bars = true }, bg = Color.Black.copy(alpha = .72f))
            }
            Column((if (beside) Modifier.align(Alignment.BottomEnd).fillMaxWidth(.54f) else Modifier.align(Alignment.BottomCenter).fillMaxWidth()).navigationBarsPadding().padding(20.dp, 0.dp, 20.dp, 16.dp), Arrangement.spacedBy(12.dp)) {
                if (!full && item.kind != LibraryItem.Kind.PHOTO) Column { Big(item.title, 24.sp, maxLines = 2); Gap(4.dp); Say(broken ?: whence(item), if (broken != null) Night.Warn else Night.Muted) }
                if (details) Column(Modifier.fillMaxWidth().clip(rounded(24.dp)).background(Night.Panel).padding(16.dp), Arrangement.spacedBy(4.dp)) {
                    Say(item.name, Night.Ink, 15.sp); Say("In Downloads, in the Siphon folder", size = 15.sp)
                    if (length > 0) Say("${LinkLooks.formatDuration(length / 1000.0)} long", size = 15.sp)
                }
                if (broken == null && (item.kind == LibraryItem.Kind.VIDEO || item.kind == LibraryItem.Kind.SOUND)) Controls(playing, at, length, speed, toggle,
                    { player.seekTo(it); at = it }, { speed = when (speed) { 1f -> 1.25f; 1.25f -> 1.5f; 1.5f -> 2f; 2f -> .75f; else -> 1f }; player.setPlaybackSpeed(speed) })
                val fit = onFit?.takeIf { broken != null && item.kind == LibraryItem.Kind.VIDEO && item.url != null }
                if (fit != null) MainButton("Get one that fits", { fit(item) }, icon = R.drawable.ph_download_simple)
                if (fit != null) QuietButton("Open with another app", { onOpenWith(item) }, icon = R.drawable.ph_arrow_square_out)
                else if (broken != null || item.kind == LibraryItem.Kind.FILE) MainButton("Open with another app", { onOpenWith(item) }, icon = R.drawable.ph_arrow_square_out)
                if (!full) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Act(R.drawable.ph_share_fat, "Share", Modifier.weight(1f)) { onShare(item) }
                    Act(R.drawable.ph_info, "Details", Modifier.weight(1f)) { details = !details }
                    Act(R.drawable.ph_trash, if (sure) "Really?" else "Delete", Modifier.weight(1f), if (sure) Night.Bad else Night.Ink) { if (sure) onDelete(item) else sure = true }
                }
            }
        }
    }
}

private fun whence(i: LibraryItem) = listOfNotNull(i.source?.let { "From $it" }, SiphonFormatters.formatBytes(i.size).takeIf { it.isNotEmpty() }).joinToString(", ")

@Composable
private fun Act(icon: Int, label: String, modifier: Modifier, tint: Color = Night.Ink, onClick: () -> Unit) = Tap(onClick, modifier) {
    Column(Modifier.fillMaxWidth().clip(rounded(26.dp)).background(Night.Panel).padding(vertical = 13.dp), Arrangement.spacedBy(5.dp), Alignment.CenterHorizontally) {
        Ic(icon, null, 25.dp, tint); Text(label, color = tint, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun Controls(playing: Boolean, at: Long, length: Long, speed: Float, onToggle: () -> Unit, onSeek: (Long) -> Unit, onSpeed: () -> Unit) = Column {
    var held by remember { mutableStateOf<Float?>(null) }
    val now = held?.toLong() ?: at
    val c = LocalLook.current.accent.color
    Slider(now.toFloat().coerceIn(0f, length.coerceAtLeast(1).toFloat()), { held = it }, valueRange = 0f..length.coerceAtLeast(1).toFloat(), onValueChangeFinished = { held?.let { onSeek(it.toLong()) }; held = null },
        colors = SliderDefaults.colors(thumbColor = Night.Ink, activeTrackColor = c, inactiveTrackColor = Night.PanelHigh))
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) { Say(clock(now), size = 14.sp, weight = FontWeight.SemiBold); Say(clock(length), size = 14.sp, weight = FontWeight.SemiBold) }
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Tap(onSpeed, Modifier.size(56.dp), "Speed") { Text("${speed.toString().removeSuffix(".0")}×", Modifier.align(Alignment.Center), Night.Ink, fontSize = 17.sp, fontWeight = FontWeight.SemiBold) }
        RoundButton(R.drawable.ph_arrow_counter_clockwise, "Back 10 seconds", { onSeek((at - 10_000).coerceAtLeast(0)) }, size = 60.dp, bg = Color.Transparent)
        RoundButton(if (playing) R.drawable.ph_pause_fill else R.drawable.ph_play_fill, if (playing) "Pause" else "Play", onToggle, size = 78.dp, bg = Night.Ink, tint = Color.Black)
        RoundButton(R.drawable.ph_arrow_clockwise, "Forward 10 seconds", { onSeek(at + 10_000) }, size = 60.dp, bg = Color.Transparent)
        Box(Modifier.size(56.dp))
    }
}

private fun clock(ms: Long): String = LinkLooks.formatDuration(ms / 1000.0).ifEmpty { "0:00" }.let { if (it.contains("h")) SiphonFormatters.formatDuration(ms / 1000.0) else it }

/** Pinch or double-tap to zoom, drag to look around. */
@Composable
private fun Zoom(i: LibraryItem, here: Boolean, onZoom: (Boolean) -> Unit, onTap: () -> Unit) {
    val z = remember { Animatable(1f) }
    var move by remember { mutableStateOf(Offset.Zero) }
    val scope = rememberCoroutineScope()
    fun hold(o: Offset, s: Float, w: Int, h: Int) = Offset(o.x.coerceIn(-w * (s - 1) / 2, w * (s - 1) / 2), o.y.coerceIn(-h * (s - 1) / 2, h * (s - 1) / 2))
    Picture(i.pictures, i.name, Modifier.fillMaxSize().travels(if (here) "pic:${i.uri}" else null)
        .pointerInput(i.uri) {
            detectTapGestures(onTap = { onTap() }, onDoubleTap = { o ->
                val to = if (z.value > 1.1f) 1f else 2.6f
                move = if (to == 1f) Offset.Zero else hold(Offset((size.width / 2 - o.x) * (to - 1), (size.height / 2 - o.y) * (to - 1)), to, size.width, size.height)
                onZoom(to > 1f)
                scope.launch { z.animateTo(to, spring(.85f, 380f)) }
            })
        }
        .pointerInput(i.uri) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false)
                do {
                    val e = awaitPointerEvent()
                    if (e.changes.count { it.pressed } > 1 || z.value > 1.02f) {
                        val s = (z.value * e.calculateZoom()).coerceIn(1f, 6f)
                        val c = e.calculateCentroid(useCurrent = false)
                        val f = if (c.isSpecified()) Offset(c.x - size.width / 2, c.y - size.height / 2) else Offset.Zero
                        move = hold((move - f) * (s / z.value) + f + e.calculatePan(), s, size.width, size.height)
                        scope.launch { z.snapTo(s) }
                        onZoom(s > 1.02f)
                        e.changes.forEach { it.consume() }
                    }
                } while (e.changes.any { it.pressed })
            }
        }
        .graphicsLayer { scaleX = z.value; scaleY = z.value; translationX = move.x; translationY = move.y }, i.kind, scale = ContentScale.Fit)
}

private fun Offset.isSpecified() = this != Offset.Unspecified
