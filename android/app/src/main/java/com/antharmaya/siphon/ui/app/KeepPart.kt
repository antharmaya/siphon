package com.antharmaya.siphon.ui.app

import android.graphics.Bitmap
import android.view.TextureView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.antharmaya.siphon.R
import com.antharmaya.siphon.data.Cut
import com.antharmaya.siphon.data.LibraryItem
import com.antharmaya.siphon.model.say
import com.antharmaya.siphon.ui.theme.LocalLook
import com.antharmaya.siphon.ui.theme.Night
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.abs

/** The bar over both tools: leave on the left, what this is in the middle. */
@Composable
private fun Top(title: String, onClose: () -> Unit) = Box(Modifier.fillMaxWidth().statusBarsPadding().padding(8.dp, 8.dp).height(48.dp)) {
    RoundButton(R.drawable.ph_x, say(R.string.close), onClose, Modifier.align(Alignment.CenterStart), bg = Color.Transparent)
    Text(title, Modifier.align(Alignment.Center), color = Night.Ink, fontSize = 17.sp, fontWeight = FontWeight.Medium)
}

/**
 * Keeping a stretch of a film. The film plays above; below it, the film's own pictures in a strip with a handle at each
 * end of what is kept. "Start here" and "End here" put a handle where the film is, for marking it while watching.
 * Playing plays only the stretch. The film itself is not touched: the stretch is kept beside it.
 */
@Composable
fun TrimScreen(
    film: LibraryItem,
    at: Long,
    cutting: Float?,
    onClose: () -> Unit,
    onKeep: (from: Long, to: Long) -> Unit,
    /** For a picture of the screen: the film's length and pictures, with no player. */
    lengthAtFirst: Long = 0L,
    picturesAtFirst: List<ImageBitmap> = emptyList(),
) {
    val ctx = LocalContext.current
    val drawn = lengthAtFirst > 0
    val player = remember { if (drawn) null else ExoPlayer.Builder(ctx).build().apply { setMediaItem(MediaItem.fromUri(film.uri)); prepare(); seekTo(at) } }
    var length by remember { mutableLongStateOf(lengthAtFirst) }
    var from by remember { mutableLongStateOf(-1L) }
    var to by remember { mutableLongStateOf(-1L) }
    var now by remember { mutableLongStateOf(at) }
    var playing by remember { mutableStateOf(false) }
    var shape by remember { mutableFloatStateOf(16f / 9f) }
    var strip by remember { mutableStateOf(picturesAtFirst) }
    var began by remember { mutableStateOf(false) }

    fun place(l: Long) { length = l; if (from < 0) Cut.firstStretch(at, l).let { (a, b) -> from = a; to = b } }
    if (drawn) LaunchedEffect(Unit) { place(lengthAtFirst) }
    DisposableEffect(player) {
        val p = player ?: return@DisposableEffect onDispose {}
        val l = object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) { if (state == Player.STATE_READY && p.duration > 0 && length <= 0) place(p.duration) }
            override fun onIsPlayingChanged(isPlaying: Boolean) { playing = isPlaying }
            override fun onVideoSizeChanged(v: androidx.media3.common.VideoSize) { if (v.width > 0 && v.height > 0) shape = v.width * v.pixelWidthHeightRatio / v.height }
        }
        p.addListener(l)
        onDispose { p.removeListener(l); p.release() }
    }
    // The stretch plays and comes round again; nothing outside it plays.
    LaunchedEffect(playing) {
        val p = player ?: return@LaunchedEffect
        while (playing) { now = p.currentPosition; if (now >= to) { p.pause(); p.seekTo(from); now = from }; delay(40) }
    }
    // The strip: eight of the film's own pictures, read once its length is known.
    LaunchedEffect(length) {
        if (length <= 0 || strip.isNotEmpty()) return@LaunchedEffect
        strip = withContext(Dispatchers.IO) {
            runCatching {
                android.media.MediaMetadataRetriever().run {
                    try {
                        setDataSource(ctx, android.net.Uri.parse(film.uri))
                        (0 until 8).mapNotNull { n ->
                            val t = (length * (n + .5) / 8 * 1000).toLong()
                            val b: Bitmap? = if (android.os.Build.VERSION.SDK_INT >= 27) getScaledFrameAtTime(t, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 160, 160) else getFrameAtTime(t)
                            b?.asImageBitmap()
                        }
                    } finally { release() }
                }
            }.getOrDefault(emptyList())
        }
    }
    // Once the stretch has gone to be kept, the screen goes when it is done.
    LaunchedEffect(cutting) { if (cutting != null) began = true else if (began) onClose() }
    BackHandler { onClose() }

    fun seek(t: Long) { now = t; player?.seekTo(t) }
    val accent = LocalLook.current.accent.color
    val ready = length > 0 && from >= 0

    Column(Modifier.fillMaxSize().background(Night.Bg)) {
        Top(say(R.string.trim), onClose)
        Box(Modifier.fillMaxWidth().weight(1f), Alignment.Center) {
            Box(Modifier.fillMaxWidth().aspectRatio(shape.coerceIn(.3f, 4f)).background(Color.Black)) {
                if (player != null) AndroidView({ TextureView(it).also(player::setVideoTextureView) }, Modifier.fillMaxSize())
                else strip.getOrNull(3)?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
            }
        }
        Column(Modifier.navigationBarsPadding().padding(20.dp, 8.dp, 20.dp, 16.dp), Arrangement.spacedBy(14.dp)) {
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.Bottom) {
                Big(if (ready) say(R.string.stretch_span, clock(from), clock(to)) else "", 22.sp, maxLines = 1)
                if (ready) Say(say(R.string.part_long, clock(to - from)), size = 14.sp, maxLines = 1)
            }
            // The strip: a handle at each end, the part outside dimmed, a line where the film is.
            var wide by remember { mutableIntStateOf(1) }
            val reach = with(LocalDensity.current) { 32.dp.toPx() }
            var grab by remember { mutableIntStateOf(0) } // 1 start, 2 end, 3 where the film is
            fun x(t: Long) = if (length > 0) wide * t.toFloat() / length else 0f
            fun t(x: Float) = if (length > 0) (x / wide * length).toLong().coerceIn(0, length) else 0L
            Box(Modifier.fillMaxWidth().height(64.dp).onSizeChanged { wide = it.width.coerceAtLeast(1) }
                .semantics { contentDescription = if (ready) say(R.string.stretch_span, clock(from), clock(to)) else "" }
                .pointerInput(length) { detectTapGestures { o -> if (length > 0) seek(t(o.x).coerceIn(from, to)) } }
                .pointerInput(length) {
                    detectDragGestures(onDragStart = { o ->
                        val a = abs(o.x - x(from)); val b = abs(o.x - x(to))
                        grab = when { a < reach && a <= b -> 1; b < reach -> 2; else -> 3 }
                        if (grab != 3) player?.pause()
                    }, onDragEnd = { grab = 0 }, onDragCancel = { grab = 0 }) { ch, _ ->
                        ch.consume()
                        when (grab) {
                            1 -> { from = Cut.moveFrom(to, t(ch.position.x)); seek(from) }
                            2 -> { to = Cut.moveTo(from, t(ch.position.x), length); seek(to) }
                            3 -> seek(t(ch.position.x).coerceIn(from, to))
                        }
                    }
                }) {
                Row(Modifier.fillMaxSize().clip(rounded(10.dp)).background(Night.Panel)) {
                    strip.forEach { Image(it, null, Modifier.weight(1f).fillMaxHeight(), contentScale = ContentScale.Crop) }
                }
                if (ready) Canvas(Modifier.fillMaxSize()) {
                    val a = x(from); val b = x(to)
                    drawRect(Color(0xB0000000), Offset.Zero, Size(a, size.height)); drawRect(Color(0xB0000000), Offset(b, 0f), Size(size.width - b, size.height))
                    drawRect(accent, Offset(a, 0f), Size(b - a, size.height), style = Stroke(3.dp.toPx()))
                    listOf(a, b).forEach { h -> drawRoundRect(accent, Offset(h - 7.dp.toPx(), -3.dp.toPx()), Size(14.dp.toPx(), size.height + 6.dp.toPx()), CornerRadius(4.dp.toPx())) }
                    val n = x(now.coerceIn(from, to)); drawLine(Night.Ink, Offset(n, -6.dp.toPx()), Offset(n, size.height + 6.dp.toPx()), 2.dp.toPx())
                }
            }
            // Under the strip's two ends: the start's button on the left, the end's on the right.
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
                SmallButton(say(R.string.start_here), { val p = player?.currentPosition ?: now; from = Cut.moveFrom(to, p) }, enabled = ready)
                SmallButton(say(R.string.end_here), { val p = player?.currentPosition ?: now; to = Cut.moveTo(from, p, length) }, enabled = ready)
            }
            Say(say(R.string.part_note), size = 14.sp)
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                RoundButton(if (playing) R.drawable.ph_pause_fill else R.drawable.ph_play_fill, if (playing) say(R.string.pause) else say(R.string.play), {
                    val p = player ?: return@RoundButton
                    if (p.isPlaying) p.pause() else { if (p.currentPosition !in from until to) p.seekTo(from); p.play() }
                }, size = 56.dp)
                MainButton(if (cutting != null) say(R.string.keeping_part, (cutting * 100).toInt()) else say(R.string.keep_part), { player?.pause(); onKeep(from, to) },
                    Modifier.weight(1f), icon = R.drawable.ph_scissors, enabled = ready && cutting == null)
            }
        }
    }
}

/** Which piece the crop shows: free, the screenshot without the phone's bars, or a square. */
private enum class Shape { FREE, BARS, SQUARE }

/**
 * Keeping a piece of a picture. Corners and sides move it; holding the middle moves it all; the part cut away is dimmed.
 * A screenshot of this phone is offered without its bars of time and buttons. The picture itself is not touched.
 */
@Composable
fun CropScreen(
    photo: LibraryItem,
    onClose: () -> Unit,
    onKeep: (Cut.Part) -> Unit,
    /** For a picture of the screen: the picture already read, and how big this phone's bars are. */
    pictureAtFirst: Bitmap? = null,
    barsAtFirst: Cut.Part? = null,
) {
    val ctx = LocalContext.current
    val density = LocalDensity.current
    var picture by remember { mutableStateOf(pictureAtFirst) }
    LaunchedEffect(photo.uri) { if (picture == null) picture = withContext(Dispatchers.IO) { Cut.picture(ctx, android.net.Uri.parse(photo.uri), 2000) } }
    val top = androidx.compose.foundation.layout.WindowInsets.statusBars.getTop(density)
    val bottom = androidx.compose.foundation.layout.WindowInsets.navigationBars.getBottom(density)
    val bars = remember(picture, top, bottom) {
        barsAtFirst ?: picture?.let { p -> Cut.screen(ctx).let { (w, h) -> Cut.withoutBars(p.width, p.height, w, h, top, bottom) } }
    }
    var part by remember { mutableStateOf(Cut.ALL) }
    var shape by remember { mutableStateOf(Shape.FREE) }
    var going by remember { mutableStateOf(false) }
    BackHandler { onClose() }
    val accent = LocalLook.current.accent.color

    Column(Modifier.fillMaxSize().background(Night.Bg)) {
        Top(say(R.string.crop), onClose)
        Box(Modifier.fillMaxWidth().weight(1f).padding(24.dp, 12.dp), Alignment.Center) {
            val p = picture
            if (p != null) {
                var size by remember { mutableStateOf(IntSize(1, 1)) }
                val reach = with(density) { 28.dp.toPx() }
                var hold by remember { mutableStateOf(Cut.Hold.NONE) }
                Box(Modifier.aspectRatio(p.width.toFloat() / p.height).onSizeChanged { size = it }
                    .pointerInput(Unit) {
                        detectDragGestures(onDragStart = { o -> hold = Cut.hold(part, o.x / size.width, o.y / size.height, reach / size.width, reach / size.height) },
                            onDragEnd = { hold = Cut.Hold.NONE }, onDragCancel = { hold = Cut.Hold.NONE }) { ch, d ->
                            ch.consume()
                            if (hold != Cut.Hold.NONE) { part = Cut.drag(part, hold, d.x / size.width, d.y / size.height); shape = Shape.FREE }
                        }
                    }) {
                    Image(p.asImageBitmap(), photo.title, Modifier.fillMaxSize())
                    Canvas(Modifier.fillMaxSize()) {
                        val l = part.left * size.width; val r = part.right * size.width; val t = part.top * size.height; val b = part.bottom * size.height
                        val dim = Color(0xC0000000)
                        drawRect(dim, Offset.Zero, Size(size.width.toFloat(), t)); drawRect(dim, Offset(0f, b), Size(size.width.toFloat(), size.height - b))
                        drawRect(dim, Offset(0f, t), Size(l, b - t)); drawRect(dim, Offset(r, t), Size(size.width - r, b - t))
                        drawRect(Color.White, Offset(l, t), Size(r - l, b - t), style = Stroke(1.5.dp.toPx()))
                        val k = 18.dp.toPx(); val w = 4.dp.toPx()
                        listOf(Offset(l, t) to (1 to 1), Offset(r, t) to (-1 to 1), Offset(l, b) to (1 to -1), Offset(r, b) to (-1 to -1)).forEach { (o, s) ->
                            drawLine(accent, o, Offset(o.x + s.first * k, o.y), w); drawLine(accent, o, Offset(o.x, o.y + s.second * k), w)
                        }
                    }
                }
            }
        }
        Column(Modifier.navigationBarsPadding().padding(20.dp, 8.dp, 20.dp, 16.dp), Arrangement.spacedBy(14.dp)) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                ShapeChip(say(R.string.crop_free), shape == Shape.FREE) { shape = Shape.FREE }
                if (bars != null) ShapeChip(say(R.string.crop_bars), shape == Shape.BARS) { shape = Shape.BARS; part = bars }
                ShapeChip(say(R.string.crop_square), shape == Shape.SQUARE) { picture?.let { shape = Shape.SQUARE; part = Cut.square(part, it.width, it.height) } }
            }
            MainButton(say(R.string.keep_part), { going = true; onKeep(part) }, icon = R.drawable.ph_crop, enabled = picture != null && !going && part != Cut.ALL)
        }
    }
}

@Composable
private fun ShapeChip(text: String, on: Boolean, onClick: () -> Unit) {
    val accent = LocalLook.current.accent.color
    Tap(onClick, Modifier.semantics { selected = on }) {
        Text(text, Modifier.clip(rounded(20.dp)).background(if (on) accent else Night.Panel).heightIn(min = 40.dp).padding(horizontal = 16.dp, vertical = 10.dp),
            color = if (on) Color(0xFF0B0F05) else Night.Ink, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}
