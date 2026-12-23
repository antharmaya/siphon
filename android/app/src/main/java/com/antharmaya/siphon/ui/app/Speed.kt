package com.antharmaya.siphon.ui.app

import com.antharmaya.siphon.model.say
import android.os.SystemClock
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.antharmaya.siphon.R
import com.antharmaya.siphon.data.LibraryItem
import com.antharmaya.siphon.ui.engine.Streams
import com.antharmaya.siphon.ui.engine.rememberStill
import com.antharmaya.siphon.ui.engine.rgb
import com.antharmaya.siphon.ui.theme.Night
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.launch

/** How fast something plays, in tenths so that every step is exact: 13 is 1.3 times. */
object Speed {
    const val NORMAL = 10
    val ALL = 2..30
    /** While a video is held down. */
    const val HELD = 20
    fun words(t: Int) = if (t % 10 == 0) "${t / 10}×" else "${t / 10}.${t % 10}×"
}

/** What one tenth is on the wheel: how far a finger rolls it, and how far round it goes. */
private val ROLL = 24.dp
private const val DEGREES = 3.1f

/**
 * Speed as a wheel under the thumb. All of it is the handle, so there is nothing to aim at: roll it, flick
 * it, or tap a mark. It clicks at every tenth and always comes to rest on one. The number stands above it,
 * where no finger covers it.
 */
@Composable
fun SpeedWheel(tenths: Int, onPick: (Int) -> Unit, modifier: Modifier = Modifier, onSwap: (() -> Unit)? = null) {
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val still = rememberStill()
    val at = remember { Animatable(tenths.toFloat()) }
    val pick by rememberUpdatedState(onPick)
    val words = rememberTextMeasurer()
    val label = TextStyle(color = Night.Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    var said by remember { mutableIntStateOf(tenths) }
    val low = Speed.ALL.first.toFloat()
    val high = Speed.ALL.last.toFloat()
    // Every tenth it passes is felt, and heard in the video at once; a whole number is felt more.
    LaunchedEffect(Unit) {
        snapshotFlow { at.value.roundToInt().coerceIn(Speed.ALL) }.collect { v ->
            if (v != said) { said = v; haptic.performHapticFeedback(if (v % 10 == 0) HapticFeedbackType.SegmentTick else HapticFeedbackType.SegmentFrequentTick); pick(v) }
        }
    }
    fun rest(to: Float) { scope.launch { to.roundToInt().toFloat().coerceIn(low, high).let { if (still) at.snapTo(it) else at.animateTo(it, spring(.78f, 260f)) } } }
    Column(modifier.widthIn(max = 520.dp).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(Speed.words(said), Modifier.clearAndSetSemantics { }, Night.Ink, fontSize = 58.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-.03).em)
        Canvas(
            Modifier.fillMaxWidth().height(128.dp)
                .semantics {
                    contentDescription = say(R.string.speed)
                    stateDescription = "${Speed.words(said).dropLast(1)}×"
                    progressBarRangeInfo = ProgressBarRangeInfo(said.toFloat(), low..high, Speed.ALL.last - Speed.ALL.first - 1)
                    setProgress { v -> rest(v); true }
                }
                .pointerInput(Unit) { detectTapGestures { o -> rest(at.value + (o.x - size.width / 2) / ROLL.toPx()) } }
                .pointerInput(Unit) {
                    val pace = VelocityTracker()
                    var moved = 0L
                    detectHorizontalDragGestures(
                        onDragStart = { pace.resetTracking(); scope.launch { at.stop() } },
                        // A flick carries it on, to rest on the nearest tenth. Held still before letting go, it stays where it is.
                        onDragEnd = { rest(at.value - (if (SystemClock.uptimeMillis() - moved < 90) pace.calculateVelocity().x / ROLL.toPx() * .16f else 0f)) }, onDragCancel = { rest(at.value) },
                    ) { change, dx ->
                        change.consume()
                        pace.addPosition(change.uptimeMillis, change.position)
                        moved = SystemClock.uptimeMillis()
                        val to = at.value - dx / ROLL.toPx()
                        // Past either end it gives a little, so the end can be felt.
                        scope.launch { at.snapTo(if (to < low) low - (low - at.value + .2f).coerceAtMost(.8f) else if (to > high) high + (at.value - high + .2f).coerceAtMost(.8f) else to) }
                    }
                },
        ) {
            val round = ROLL.toPx() / (DEGREES * Math.PI.toFloat() / 180)
            val middle = Offset(size.width / 2, round + 6.dp.toPx())
            for (t in Speed.ALL) {
                val turn = (t - at.value) * DEGREES
                if (abs(turn) > 46f) continue
                val a = turn * Math.PI.toFloat() / 180
                val out = Offset(sin(a), -cos(a))
                val near = (1 - abs(turn) / 46f).coerceIn(0f, 1f)
                val long = if (t % 10 == 0) 34.dp else if (t % 5 == 0) 25.dp else 17.dp
                val rim = middle + out * round
                drawLine(tint(t).copy(alpha = .16f + .84f * near), rim, rim - out * long.toPx(), (if (t % 10 == 0) 4.dp else 2.5.dp).toPx(), StrokeCap.Round)
                if (t % 10 == 0) words.measure(Speed.words(t), label).let { m -> val p = middle + out * (round - 54.dp.toPx()); drawText(m, topLeft = p - Offset(m.size.width / 2f, m.size.height / 2f), alpha = near) }
            }
            // Where it is read: it stands still and the wheel turns under it.
            drawLine(Night.Ink, Offset(size.width / 2, 0f), Offset(size.width / 2, 46.dp.toPx()), 5.dp.toPx(), StrokeCap.Round)
        }
        Under(said, { rest(Speed.NORMAL.toFloat()) }, R.drawable.ph_film_strip, say(R.string.use_film), onSwap)
    }
}

/** Below either one: back to normal, and over to the other. */
@Composable
private fun Under(said: Int, onNormal: () -> Unit, icon: Int, other: String, onSwap: (() -> Unit)?) = Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
    Tap(onNormal, Modifier.graphicsLayer { alpha = if (said == Speed.NORMAL) .35f else 1f }, enabled = said != Speed.NORMAL) {
        Text(say(R.string.normal_speed), Modifier.clip(rounded(24.dp)).background(Night.PanelHigh).padding(18.dp, 13.dp), Night.Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    }
    if (onSwap != null) RoundButton(icon, other, onSwap, bg = Night.PanelHigh)
}

/** How wide a frame is at a speed: at twice the speed, half as wide. Kept between a sliver and most of the screen. */
internal fun frameWidth(tenths: Float): Float = (118f * Speed.NORMAL / tenths).coerceIn(30f, 230f)

/**
 * Speed as the film itself. Its own frames run past at the pace they are played; squeeze them together and
 * time runs quicker, pull them apart and it slows. Two fingers pinch it, or one pushes it: right for faster.
 * [frames] are pictures of what plays, in order; without any the streams stand in for them.
 */
@Composable
fun SpeedFilm(tenths: Int, frames: List<String>, seed: String, sound: Boolean, onPick: (Int) -> Unit, modifier: Modifier = Modifier, onSwap: (() -> Unit)? = null) {
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val still = rememberStill()
    val at = remember { Animatable(tenths.toFloat()) }
    val pick by rememberUpdatedState(onPick)
    var said by remember { mutableIntStateOf(tenths) }
    val low = Speed.ALL.first.toFloat()
    val high = Speed.ALL.last.toFloat()
    LaunchedEffect(Unit) {
        snapshotFlow { at.value.roundToInt().coerceIn(Speed.ALL) }.collect { v ->
            if (v != said) { said = v; haptic.performHapticFeedback(if (v % 10 == 0) HapticFeedbackType.SegmentTick else HapticFeedbackType.SegmentFrequentTick); pick(v) }
        }
    }
    fun rest(to: Float) { scope.launch { to.roundToInt().toFloat().coerceIn(low, high).let { if (still) at.snapTo(it) else at.animateTo(it, spring(.78f, 260f)) } } }
    // How many frames have gone by. Counted in frames, so squeezing never makes the film jump.
    val gone = remember { mutableFloatStateOf(0f) }
    if (!still) LaunchedEffect(Unit) { var last = withFrameNanos { it }; while (true) withFrameNanos { gone.floatValue += ((it - last) / 1e9f).coerceAtMost(.05f) * at.value / 10f * .9f; last = it } }
    Column(modifier.widthIn(max = 720.dp).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(Speed.words(said), Modifier.clearAndSetSemantics { }, Night.Ink, fontSize = 58.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-.03).em)
        Gap(6.dp)
        Layout(
            { repeat(CELLS) { n -> Box(Modifier.clip(rounded(12.dp))) { Picture(listOfNotNull(frames.getOrNull(n % FRAMES)), seed + n % FRAMES, Modifier.fillMaxSize(), if (sound) LibraryItem.Kind.SOUND else LibraryItem.Kind.VIDEO) } } },
            Modifier.fillMaxWidth().height(104.dp).clipToBounds()
                .semantics {
                    contentDescription = say(R.string.speed)
                    stateDescription = "${Speed.words(said).dropLast(1)}×"
                    progressBarRangeInfo = ProgressBarRangeInfo(said.toFloat(), low..high, Speed.ALL.last - Speed.ALL.first - 1)
                    setProgress { v -> rest(v); true }
                }
                .pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        scope.launch { at.stop() }
                        var to = at.value
                        var pinched = false
                        do {
                            val e = awaitPointerEvent()
                            if (e.changes.count { it.pressed } > 1) { pinched = true; to /= e.calculateZoom().coerceIn(.5f, 2f) } // closer together is faster
                            else if (!pinched) to += e.calculatePan().x / 22.dp.toPx()
                            to = to.coerceIn(low, high)
                            val v = to
                            scope.launch { at.snapTo(v) }
                            e.changes.forEach { it.consume() }
                        } while (e.changes.any { it.pressed })
                        rest(to)
                    }
                },
        ) { cells, c ->
            val gap = 5.dp.roundToPx()
            val w = frameWidth(at.value).dp.toPx()
            val step = w + gap
            val placed = cells.map { it.measure(Constraints.fixed(w.roundToInt().coerceAtLeast(1), c.maxHeight)) }
            layout(c.maxWidth, c.maxHeight) {
                // The middle stays where it is as the frames close in on it.
                val run = gone.floatValue % FRAMES
                placed.forEachIndexed { n, p -> val x = c.maxWidth / 2f + (n - CELLS / 2 - run + FRAMES / 2f) * step - w / 2; if (x < c.maxWidth && x > -w) p.place(x.roundToInt(), 0) }
            }
        }
        Gap(14.dp)
        Under(said, { rest(Speed.NORMAL.toFloat()) }, R.drawable.ph_gauge, say(R.string.use_wheel), onSwap)
    }
}

/** Different frames shown, and how many stand side by side: enough for the narrowest, with one round to spare. */
const val FRAMES = 6
private const val CELLS = 30

/** From the slow, deep stream to the quick, bright one. */
private fun tint(t: Int): Color {
    val k = ((t - Speed.ALL.first).toFloat() / (Speed.ALL.last - Speed.ALL.first)).coerceIn(0f, 1f) * 3
    val i = k.toInt().coerceAtMost(2)
    return rgb(Streams.mix(Streams.LAGOON[3 - i], Streams.LAGOON[2 - i], k - i))
}

/** Held down: [onHeld] true, and false when let go. Sliding sideways meanwhile gives [onSlide] steps from where it began. */
suspend fun PointerInputScope.holds(may: () -> Boolean, onHeld: (Boolean) -> Unit, onSlide: (Int) -> Unit) = awaitEachGesture {
    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
    val moved = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
        do { val e = awaitPointerEvent(PointerEventPass.Final) } while (e.changes.size == 1 && e.changes[0].let { it.pressed && (it.position - down.position).getDistance() < viewConfiguration.touchSlop })
    }
    if (moved != null || !may()) return@awaitEachGesture
    onHeld(true)
    var last = 0
    do {
        val e = awaitPointerEvent(PointerEventPass.Initial)
        e.changes.forEach { it.consume() }
        val step = ((e.changes[0].position.x - down.position.x) / 22.dp.toPx()).toInt()
        if (step != last) { last = step; onSlide(step) }
    } while (e.changes.any { it.pressed })
    onHeld(false)
}
