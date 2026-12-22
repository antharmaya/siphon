package com.antharmaya.siphon.ui.engine

import android.provider.Settings
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import com.antharmaya.siphon.ui.theme.LocalFrozenTime
import com.antharmaya.siphon.ui.theme.LocalLook
import com.antharmaya.siphon.ui.theme.Motion
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

internal fun rgb(c: Int, alpha: Float = 1f) = Color(red = (c shr 16) and 255, green = (c shr 8) and 255, blue = c and 255).copy(alpha = alpha)

/** True when nothing should move by itself: "Still", or Android's own "Remove animations". */
@Composable
fun rememberStill(): Boolean {
    val ctx = LocalContext.current
    val off = remember { runCatching { Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }.getOrDefault(false) }
    return off || LocalLook.current.motion == Motion.STILL
}

/** Seconds since [key] changed. Runs only while [live], or for [seconds] once; then costs nothing. */
@Composable
fun rememberClock(key: Any?, live: Boolean, seconds: Float = 0f): State<Float> {
    val frozen = LocalFrozenTime.current
    val still = rememberStill()
    val t = remember(key) { mutableFloatStateOf(frozen ?: if (still) (if (live) .9f else seconds) else 0f) }
    LaunchedEffect(key, live, still, frozen) {
        if (frozen != null || still) return@LaunchedEffect
        var last = withFrameNanos { it }
        // After a slow frame it carries on from where it was, instead of leaping to catch up.
        while (live || t.floatValue < seconds) withFrameNanos { t.floatValue += ((it - last) / 1e9f).coerceAtMost(.05f); last = it }
    }
    return t
}

/** Siphon's mark, doing whatever [state] says. [label] is what a screen reader hears. */
@Composable
fun StreamMark(
    state: MarkState,
    size: Dp,
    modifier: Modifier = Modifier,
    progress: Float = 0f,
    perStream: List<Float> = emptyList(),
    label: String? = null,
) {
    val t = rememberClock(state, state.live, state.seconds)
    val said = if (label != null) Modifier.semantics { contentDescription = label } else Modifier
    Box(
        modifier.size(size).then(said).drawBehind {
            val f = Streams.frame(state, t.value, progress, perStream)
            bloom(f.bloom)
            drop(f.drop)
        },
    ) {
        Canvas(Modifier.fillMaxSize().graphicsLayer {
            compositingStrategy = CompositingStrategy.Offscreen
            val f = Streams.frame(state, t.value, progress, perStream)
            scaleX = f.scale
            scaleY = f.scale
            translationX = f.nudge * this.size.width / 64f
        }) { drawStreams(Streams.frame(state, t.value, progress, perStream).lit) }
    }
}

/** Draws lit parts into the whole canvas, which must be its own layer (the gap is cut out). */
internal fun DrawScope.drawStreams(lit: List<List<Streams.Lit>>) = scale(size.width / 64f, size.width / 64f, Offset.Zero) {
    fun lane(part: Int) = lit.forEachIndexed { i, parts ->
        val track = Streams.tracks[i]
        parts.forEach { l ->
            if (l.to > l.from) drawPath(
                trace(track.points, l.from * track.length, l.to * track.length, part), rgb(l.rgb, l.alpha),
                style = Stroke(width = (Streams.BAND * l.width + .12).toFloat(), cap = if (l.round) StrokeCap.Round else StrokeCap.Butt, join = StrokeJoin.Round),
            )
        }
    }
    lane(0)
    val gap = Path().apply { Streams.bendMiddle.forEachIndexed { i, (x, y) -> if (i == 0) moveTo(x, y) else lineTo(x, y) } }
    drawPath(gap, Color.Black, style = Stroke((Streams.THICK + 2 * Streams.GAP).toFloat(), join = StrokeJoin.Round), blendMode = BlendMode.Clear)
    clipPath(rim) { lane(1) }
}

internal val rim = Path().apply { addOval(Rect(Offset(32f, 32f), Streams.OUTER.toFloat())) }

/** The piece of a track between two distances that lies on [part], as one path. */
internal fun trace(points: List<Streams.Point>, a: Float, b: Float, part: Int): Path {
    val path = Path()
    var on = false
    for (i in 1 until points.size) {
        val p = points[i - 1]
        val q = points[i]
        if (q.part != part || q.at < a || p.at > b) continue
        val len = (q.at - p.at).coerceAtLeast(1e-6f)
        val u = ((a - p.at) / len).coerceIn(0f, 1f)
        val v = ((b - p.at) / len).coerceIn(0f, 1f)
        if (!on) {
            // Begin the bend a hair back along the ring, so no seam shows where they meet.
            if (part == 1 && p.part == 0 && u == 0f && i > 3) { path.moveTo(points[i - 4].x, points[i - 4].y); path.lineTo(p.x, p.y) } else path.moveTo(p.x + (q.x - p.x) * u, p.y + (q.y - p.y) * u)
            on = true
        }
        path.lineTo(p.x + (q.x - p.x) * v, p.y + (q.y - p.y) * v)
    }
    return path
}

private fun DrawScope.bloom(u: Float) {
    if (u <= 0f || u >= 1f) return
    for (i in 0..3) drawCircle(
        rgb(Streams.LAGOON[i], (1 - u) * .9f), radius = size.width * (.42f + (.14f + .08f * i) * Streams.easeOut(u)),
        style = Stroke(size.width / 64f * 2.2f * (1 - u * .6f)),
    )
}

/** The drop a finished download lets go of, leaving by the outlet and falling. */
private fun DrawScope.drop(u: Float) {
    if (u <= 0f || u >= 1f) return
    val dir = 20 * PI / 180
    val far = size.width * (.30f + .55f * u)
    val at = Offset(center.x + cos(dir).toFloat() * far, center.y + sin(dir).toFloat() * far + size.width * .22f * u * u)
    drawCircle(rgb(Streams.LAGOON[1]), size.width * .085f * minOf(1f, u * 5) * (1 - Streams.phase(u, .8f, 1f)), at)
}
