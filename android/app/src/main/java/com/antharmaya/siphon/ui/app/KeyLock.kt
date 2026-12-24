package com.antharmaya.siphon.ui.app

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.antharmaya.siphon.data.LibraryItem
import com.antharmaya.siphon.ui.engine.MarkState
import com.antharmaya.siphon.ui.engine.StreamMark
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/** What is being carried: its picture, enough to draw it under the finger, and which file it is. */
class Carried(val pictures: List<String>, val seed: String, val kind: LibraryItem.Kind, val key: String, val isKey: Boolean)

/** A picture on its way to the lock, wherever it was picked up. Positions are the window's. */
class KeyCarry {
    var held by mutableStateOf<Pair<Carried, Offset>?>(null)
    /** The key, let go on the lock: it sinks in and the folder is asked for. */
    var sinking by mutableStateOf<Pair<Carried, Offset>?>(null)
    /** Another picture, held on the lock until it turned all the way: it becomes the key. */
    var made by mutableStateOf<Pair<Carried, Offset>?>(null)
    /** Where the lock stands while it shows. */
    var lock = Offset.Zero
    var reach = 0f
    fun move(c: Carried?, at: Offset?) { if (sinking == null && made == null) held = if (c != null && at != null) c to at else null }
    fun over(at: Offset) = lock != Offset.Zero && (at - lock).getDistance() < reach
    /** Let go: the key opens when it is anywhere near; any other picture simply goes back. */
    fun release(at: Offset?) {
        val h = held ?: return
        held = null
        if (at != null && h.first.isKey && lock != Offset.Zero && at.y < lock.y + reach * 1.4f) sinking = h.first to at
    }
}

@Composable
fun rememberKeyCarry() = remember { KeyCarry() }

/**
 * The lock: the logo, which shows itself only while a picture is carried up. The key, let go on it, sinks in; the logo
 * turns a quarter as a key does, quickly and then slowly into place, and the folder is asked for. Any other picture held
 * still on it turns it slowly, one click at a time like a dial; held until the turn is whole, it becomes the key, after
 * the phone's own lock says yes ([onMade]). Let go sooner and nothing happened.
 */
@Composable
fun BoxScope.KeyLock(k: KeyCarry, onBelow: () -> Unit, onMade: (String) -> Unit = {}) {
    var root by remember { mutableStateOf(Offset.Zero) }
    val sink = remember { Animatable(0f) }
    val turn = remember { Animatable(0f) }
    val dial = remember { Animatable(0f) }
    val below by rememberUpdatedState(onBelow)
    val made by rememberUpdatedState(onMade)
    val haptic = LocalHapticFeedback.current
    val d = LocalDensity.current
    k.reach = with(d) { 64.dp.toPx() }
    LaunchedEffect(k.sinking) {
        if (k.sinking == null) return@LaunchedEffect
        sink.snapTo(0f); turn.snapTo(0f)
        sink.animateTo(1f, tween(420, easing = FastOutSlowInEasing))
        haptic.performHapticFeedback(HapticFeedbackType.Confirm)
        turn.animateTo(1f, tween(620, easing = CubicBezierEasing(.2f, .7f, .2f, 1f)))
        delay(160)
        below()
        delay(400)
        k.sinking = null; sink.snapTo(0f); turn.snapTo(0f)
    }
    val resting = k.held?.let { (c, o) -> !c.isKey && k.over(o) } == true
    LaunchedEffect(resting) {
        if (!resting) { if (k.made == null) dial.animateTo(0f, tween(260)); return@LaunchedEffect }
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        for (step in 1..4) { dial.animateTo(step / 4f, tween(520, easing = FastOutSlowInEasing)); haptic.performHapticFeedback(HapticFeedbackType.SegmentTick) }
        k.made = k.held
        k.held = null
    }
    LaunchedEffect(k.made) {
        val m = k.made ?: return@LaunchedEffect
        sink.snapTo(0f)
        sink.animateTo(1f, tween(420, easing = FastOutSlowInEasing))
        haptic.performHapticFeedback(HapticFeedbackType.Confirm)
        delay(220)
        made(m.first.key)
        delay(400)
        k.made = null; sink.snapTo(0f); dial.snapTo(0f)
    }
    Box(Modifier.matchParentSize().onGloballyPositioned { root = it.positionInRoot() }) {
        val shows by animateFloatAsState(if (k.held != null || k.sinking != null || k.made != null) 1f else 0f, label = "lock")
        if (shows > .01f) Box(Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 14.dp).onGloballyPositioned { val p = it.positionInRoot(); k.lock = Offset(p.x + it.size.width / 2f, p.y + it.size.height / 2f) }
            .graphicsLayer { alpha = shows; rotationZ = 90f * maxOf(turn.value, dial.value); val z = .7f + .3f * shows; scaleX = z; scaleY = z }) { StreamMark(MarkState.REST, 64.dp) }
        (k.held ?: k.sinking ?: k.made)?.let { (c, o) ->
            val s = if (k.held != null) 0f else sink.value
            val at = Offset(o.x + (k.lock.x - o.x) * s, o.y + (k.lock.y - o.y) * s) - root
            val z = 1f - .9f * s
            Box(Modifier.offset { IntOffset((at.x - with(d) { 55.dp.toPx() }).roundToInt(), (at.y - with(d) { 55.dp.toPx() }).roundToInt()) }.size(110.dp)
                .graphicsLayer { scaleX = z; scaleY = z; alpha = 1f - s * s; shadowElevation = 24f * (1 - s); shape = RoundedCornerShape(20.dp); clip = true }) { Picture(c.pictures, c.seed, Modifier.matchParentSize(), c.kind) }
        }
    }
}

/**
 * A card that may be carried to the lock. Held still, it does what a hold always did ([onHold]); held and carried upwards, it travels
 * with the finger, and let go near the lock it opens it. Any other card is never touched by this.
 */
@Composable
fun Modifier.carriesKey(k: KeyCarry, what: Carried?, onHold: () -> Unit): Modifier {
    if (what == null) return this
    val hold by rememberUpdatedState(onHold)
    val haptic = LocalHapticFeedback.current
    val where = remember { arrayOfNulls<LayoutCoordinates>(1) }
    return onGloballyPositioned { where[0] = it }.pointerInput(what.seed) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val early = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                do { val e = awaitPointerEvent(PointerEventPass.Initial) } while (e.changes.any { it.pressed } && (e.changes[0].position - down.position).getDistance() < viewConfiguration.touchSlop)
                true
            }
            if (early != null) return@awaitEachGesture // a tap or a scroll, as always
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            var carried = false
            var last = down.position
            do {
                val e = awaitPointerEvent(PointerEventPass.Initial)
                e.changes.forEach { it.consume() }
                last = e.changes[0].position
                // The key lifts at once; any other picture only when it is clearly taken upwards.
                if (!carried && down.position.y - last.y > (if (what.isKey) 24 else 96).dp.toPx()) carried = true
                if (carried) where[0]?.let { k.move(what, it.localToRoot(last)) }
            } while (e.changes.any { it.pressed })
            if (!carried) { hold(); return@awaitEachGesture }
            k.release(where[0]?.localToRoot(last))
        }
    }
}
