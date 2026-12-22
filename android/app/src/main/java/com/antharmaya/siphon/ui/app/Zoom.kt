package com.antharmaya.siphon.ui.app

import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.exp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * How close one picture or video is being looked at. [offset] moves its middle, in pixels; it can never
 * leave empty space where there is still picture to show. Size and place always change together, so what
 * is under the fingers stays under them.
 */
@Stable
class ZoomState {
    var scale by mutableFloatStateOf(1f)
        private set
    var offset by mutableStateOf(Offset.Zero)
        private set
    /** The room there is, and the shape of what is in it (width over height; 0 while unknown). */
    var room by mutableStateOf(Size.Zero)
    var shape by mutableFloatStateOf(0f)

    val zoomed: Boolean get() = scale > 1.01f
    private var moving: Job? = null

    /** What it measures when it just fits. */
    val fitted: Size get() = if (shape <= 0f || room.minDimension <= 0f) room else if (room.width / room.height > shape) Size(room.height * shape, room.height) else Size(room.width, room.width / shape)

    /** How large it must be to fill the room both ways. */
    val filling: Float get() = fitted.let { f -> if (f.minDimension <= 0f) 1f else maxOf(room.width / f.width, room.height / f.height) }

    private fun reach(s: Float) = fitted.let { f -> Offset(((f.width * s - room.width) / 2).coerceAtLeast(0f), ((f.height * s - room.height) / 2).coerceAtLeast(0f)) }
    fun within(o: Offset, s: Float): Offset = reach(s).let { r -> Offset(o.x.coerceIn(-r.x, r.x), o.y.coerceIn(-r.y, r.y)) }

    /** Fingers moved: [by] closer around [at], and along by [pan]. A little smaller than fitting is allowed, to be let go of. */
    fun change(by: Float, at: Offset, pan: Offset) {
        val s = (scale * by).coerceIn(LEAST, MOST * 1.25f)
        val k = s / scale
        val f = at - Offset(room.width / 2, room.height / 2)
        val o = f - (f - offset) * k + pan
        scale = s
        offset = if (s >= 1f) within(o, s) else o
    }

    /** Nothing more to see that way, so the swipe is for the next one. */
    fun atEdge(dx: Float): Boolean = reach(scale).x.let { r -> if (dx > 0) offset.x >= r - 1f else offset.x <= -r + 1f }

    fun stop() { moving?.cancel(); moving = null }

    fun go(scope: CoroutineScope, to: Float, at: Offset? = null, still: Boolean = false) {
        stop()
        val from = scale
        val was = offset
        val f = (at ?: Offset(room.width / 2, room.height / 2)) - Offset(room.width / 2, room.height / 2)
        val end = if (to <= 1f) Offset.Zero else within(f - (f - was) * (to / from), to)
        val how: AnimationSpec<Float> = if (still) snap() else spring(dampingRatio = .9f, stiffness = 420f)
        moving = scope.launch { animate(0f, 1f, animationSpec = how) { t, _ -> scale = (from + (to - from) * t).coerceAtLeast(.1f); offset = lerp(was, end, t) } }
    }

    /** A second tap: closer around where it was, or back to fitting. */
    fun toggle(scope: CoroutineScope, at: Offset?, still: Boolean = false) = go(scope, if (zoomed) 1f else maxOf(2.4f, filling).coerceAtMost(MOST), at, still)

    /** Fingers are off: back into bounds, or gliding on from [speed]. */
    fun settle(scope: CoroutineScope, speed: Offset, still: Boolean) {
        when {
            scale < 1f -> go(scope, 1f, null, still)
            scale > MOST -> go(scope, MOST, null, still)
            zoomed && !still && speed.getDistance() > 300f -> {
                val from = offset
                moving = scope.launch {
                    var last = 0f
                    AnimationState(0f, speed.getDistance()).animateDecay(exponentialDecay(frictionMultiplier = 1.6f)) {
                        val next = within(from + speed / speed.getDistance() * value, scale)
                        offset = next
                        if (value - last < .4f && last > 0f) cancelAnimation()
                        last = value
                    }
                }
            }
        }
    }

    companion object {
        const val MOST = 6f
        const val LEAST = .55f
        /** Pinched smaller than this and let go: put away. */
        const val AWAY = .78f
    }
}

/** Shows it as [z] says. */
fun Modifier.zoomed(z: ZoomState) = graphicsLayer { scaleX = z.scale; scaleY = z.scale; translationX = z.offset.x; translationY = z.offset.y }

/**
 * Pinch, drag, a flick, and with one hand: tap, then press and slide. What it doesn't use it leaves, so
 * a swipe still goes to the next one and a pull down still puts this one away.
 */
suspend fun PointerInputScope.zooms(z: ZoomState, scope: CoroutineScope, still: () -> Boolean, onAway: () -> Unit) {
    var lastUp = 0L
    var lastAt = Offset.Zero
    awaitEachGesture {
        val first = awaitFirstDown(requireUnconsumed = false)
        z.stop()
        val second = first.uptimeMillis - lastUp < viewConfiguration.doubleTapTimeoutMillis && (first.position - lastAt).getDistance() < 56.dp.toPx()
        val tracker = VelocityTracker()
        var what = What.WAITING
        var gone = Offset.Zero
        var end = first
        do {
            val e = awaitPointerEvent()
            val down = e.changes.count { it.pressed }
            if (down > 1) what = What.PINCH
            if (what == What.WAITING) {
                gone += e.calculatePan()
                if (gone.getDistance() > viewConfiguration.touchSlop) what = when {
                    second && abs(gone.y) > abs(gone.x) -> What.SLIDE
                    z.zoomed && !(abs(gone.x) > abs(gone.y) && z.atEdge(gone.x)) -> What.DRAG
                    else -> What.NOT_OURS
                }
            }
            when (what) {
                What.PINCH -> if (down > 1) z.change(e.calculateZoom(), e.calculateCentroid(useCurrent = false), e.calculatePan()) else if (z.zoomed) z.change(1f, Offset.Zero, e.calculatePan())
                What.DRAG -> { z.change(1f, Offset.Zero, e.calculatePan()); e.changes.firstOrNull()?.let { tracker.addPosition(it.uptimeMillis, it.position) } }
                What.SLIDE -> z.change(exp(e.calculatePan().y / 180.dp.toPx()), first.position, Offset.Zero)
                else -> {}
            }
            if (what == What.PINCH || what == What.DRAG || what == What.SLIDE) e.changes.forEach { it.consume() }
            e.changes.firstOrNull()?.let { end = it }
        } while (e.changes.any { it.pressed })
        lastUp = if (what == What.WAITING) end.uptimeMillis else 0L
        lastAt = end.position
        if (what == What.PINCH && z.scale < ZoomState.AWAY) onAway()
        else if (what != What.WAITING && what != What.NOT_OURS) z.settle(scope, if (what == What.DRAG) tracker.calculateVelocity().let { Offset(it.x, it.y) } else Offset.Zero, still())
    }
}

private enum class What { WAITING, PINCH, DRAG, SLIDE, NOT_OURS }
