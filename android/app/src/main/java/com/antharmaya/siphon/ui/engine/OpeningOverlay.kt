package com.antharmaya.siphon.ui.engine

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private const val HOLD = 1.42f
private const val LAND = 1.88f

/**
 * The opening, on a cold start only: the streams snake in, wrap into the mark, and the mark glides
 * to [target] (its place in Home's header, in pixels) while Home shows through.
 */
@Composable
fun OpeningOverlay(target: Offset, targetSize: Float, onReveal: () -> Unit, onDone: () -> Unit) {
    val t by rememberClock("opening", live = false, seconds = LAND + .05f)
    var told by remember { mutableStateOf(false) }
    LaunchedEffect(t >= HOLD, t >= LAND) {
        if (t >= HOLD && !told) { told = true; onReveal() }
        if (t >= LAND) onDone()
    }
    Box(Modifier.fillMaxSize().drawBehind { drawRect(Color.Black, alpha = 1 - Streams.phase(t, HOLD, LAND - .08f)) }) {
        Canvas(Modifier.fillMaxSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }) { drawOpening(t, target, targetSize) }
    }
}

internal fun DrawScope.drawOpening(t: Float, target: Offset, targetSize: Float) {
    val big = size.width * .56f
    val go = Streams.easeInOut(Streams.phase(t, HOLD, LAND))
    val mark = big + (targetSize - big) * go
    val at = Offset(center.x + (target.x - center.x) * go, center.y * .94f + (target.y - center.y * .94f) * go)
    translate(at.x - mark / 2, at.y - mark / 2) {
        scale(mark / 64f, mark / 64f, Offset.Zero) {
            fun lane(part: Int) = Opening.runs.forEachIndexed { i, r ->
                val head = Opening.head(i, t) * r.length
                val body = r.length - r.rest
                drawPath(trace(r.points, (head - body).coerceAtLeast(0f), head, part), rgb(Streams.LAGOON[i]), style = Stroke((Streams.BAND + .12).toFloat(), join = StrokeJoin.Round))
            }
            lane(0)
            val r = Opening.runs[1]
            val along = ((Opening.head(1, t) * r.length - r.ring) / (r.length - r.ring)).coerceIn(0f, 1f)
            if (along > 0f) {
                val total = PI * Streams.Q + 34
                val s = along * total
                val gap = Path()
                Streams.turn(32 + Streams.R, 32.0).let { gap.moveTo(it.first.toFloat(), it.second.toFloat()) }
                var a = 0.0
                while (a <= minOf(PI, s / Streams.Q)) {
                    Streams.turn(32 + Streams.R - Streams.Q + Streams.Q * cos(a), 32 - Streams.Q * sin(a)).let { gap.lineTo(it.first.toFloat(), it.second.toFloat()) }
                    a += .06
                }
                if (s > PI * Streams.Q) Streams.turn(32.0, 32 + s - PI * Streams.Q).let { gap.lineTo(it.first.toFloat(), it.second.toFloat()) }
                drawPath(gap, Color.Black, style = Stroke((Streams.THICK + 2 * Streams.GAP).toFloat(), join = StrokeJoin.Round), blendMode = BlendMode.Clear)
            }
            clipPath(rim) { lane(1) }
        }
    }
}
