package com.antharmaya.siphon.ui.app

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.antharmaya.siphon.ui.engine.rememberClock
import com.antharmaya.siphon.ui.theme.LocalLook
import kotlin.math.sin

/**
 * One of the four bands as a whole ring, with a light flowing round it: a round head, a tail that
 * fades into the ring, and no place where it starts or ends. As [settle] goes to 1 the light closes
 * into the full ring and rests there.
 */
internal fun DrawScope.ring(centre: Offset, radius: Float, width: Float, i: Int, t: Float, settle: Float, base: Color, bright: Color, rest: Color) {
    drawCircle(lerp(base, rest, settle), radius, centre, style = Stroke(width))
    if (settle >= 1f) return
    val sweep = (104f + 34f * sin(t * 1.15f + i * .9f)).let { it + (360f - it) * settle }
    val head = t * 138f + 32f * sin(t * .85f + i * .6f) + i * 41f
    val end = sweep / 360f
    val lit = lerp(bright, rest, settle)
    val tail = lerp(base, rest, settle)
    val cap = (width / radius / 6.2832f * .75f).coerceAtMost((1f - end).coerceAtLeast(0f) / 2) // room for the round head
    val light = Brush.sweepGradient(0f to tail, end to lit, (end + cap).coerceAtMost(1f) to lit, (end + cap + .0005f).coerceAtMost(1f) to tail, 1f to tail, center = centre)
    rotate(head - sweep, centre) {
        drawArc(light, 0f, sweep, false, centre - Offset(radius, radius), Size(radius * 2, radius * 2), style = Stroke(width, cap = StrokeCap.Round))
    }
}

/** The four rings around whatever is being looked at, wide enough to run off the screen. */
@Composable
fun Rings(inner: Dp, busy: Boolean, modifier: Modifier = Modifier) {
    val t = rememberClock("rings", live = busy)
    val settle by animateFloatAsState(if (busy) 0f else 1f, tween(LocalLook.current.ms(900), easing = FastOutSlowInEasing), label = "settle")
    Canvas(modifier) {
        val step = 35.dp.toPx()
        for (i in 0..3) ring(
            center, inner.toPx() + 9.dp.toPx() + step * (i + .5f), step - 6.dp.toPx(), i, t.value, settle,
            streamTint(3 - i, .30f), streamTint(3 - i, .96f), streamTint(3 - i, .60f - i * .05f),
        )
    }
}
