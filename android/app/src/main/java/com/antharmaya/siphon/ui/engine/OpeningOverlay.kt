package com.antharmaya.siphon.ui.engine

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sin

/**
 * The opening, on a cold start only, as one unbroken journey. Four streams snake in, each from its
 * own edge, and wrap into the big mark. They leave by the outlet as one, and come back as one:
 * side by side, straight down from the top, winding into the small mark in Home's header. They
 * squeeze by the same rate the whole way, on the screen and off it. The same four lines from first
 * to last; nothing fades and nothing is swapped.
 */
class Journey(val size: Size, home: Offset, homeSize: Float) {
    private class At(val x: Float, val y: Float, val half: Float, val at: Float, val part: Int)
    private class Line(val points: List<At>, val body: Float, val wrapped: Float, val enter: Float, val end: Float, val bigBend: Float, val smallBend: Float)

    private val big = size.width * .56f / 64f
    private val small = homeSize / 64f
    private val mid = Offset(size.width / 2, size.height * .47f)
    private val rimHome = Path().apply { addOval(Rect(home, Streams.OUTER.toFloat() * small)) }
    private val rimBig = Path().apply { addOval(Rect(mid, Streams.OUTER.toFloat() * big)) }

    /** Distances are in mark units: the body keeps its length in them, so it shrinks as the scale does. */
    private val lines: List<Line> = List(4) { i ->
        val pts = ArrayList<At>(900)
        var at = 0f
        fun put(x: Float, y: Float, scale: Float, part: Int) {
            val l = pts.lastOrNull()
            // Where two parts meet they share a point; twice the same point has no direction, and tears the line.
            if (l != null && hypot(x - l.x, y - l.y) < .02f) return
            if (l != null) at += hypot(x - l.x, y - l.y) / ((scale + l.half * 2 / Streams.BAND.toFloat()) / 2)
            pts += At(x, y, scale * Streams.BAND.toFloat() / 2, at, part)
        }
        fun mark(p: Streams.Point, c: Offset, s: Float, part: Int) = put(c.x + (p.x - 32) * s, c.y + (p.y - 32) * s, s, part)

        val run = Opening.runs[i]
        var bend = 0f
        var wrapped = 0f
        run.points.filter { it.at <= run.length }.forEach { p ->
            if (p.part == 1 && bend == 0f) bend = at
            mark(p, mid, big, p.part)
            wrapped = at
        }
        // Out through the outlet, straight on. From here the scale falls by the same factor every
        // step until the small mark, so the squeeze never jumps, seen or unseen.
        val d = Streams.offset(i).toFloat()
        val axis = Streams.turn(32.0, 64.0).let { Offset(mid.x + (it.first.toFloat() - 32) * big, mid.y + (it.second.toFloat() - 32) * big) }
        val along = Streams.turn(32.0, 33.0).let { Offset(it.first.toFloat() - 32, it.second.toFloat() - 32) }
        val across = Streams.turn(31.0, 32.0).let { Offset(it.first.toFloat() - 32, it.second.toFloat() - 32) }
        val out = (size.width - axis.x) / along.x + Streams.THICK.toFloat() * big / 2
        val unseen = size.width * .34f
        val top = -size.width * .06f
        val drop = home.y - top
        val whole = out + unseen + drop
        // It begins gently, so the lines leave the outlet without a bend in them.
        fun scale(gone: Float) = (gone / whole).coerceIn(0f, 1f).let { f -> big * (small / big).pow(f * f / (f + .14f) * 1.14f) }
        var gone = 4f
        while (gone < out) {
            val z = scale(gone)
            put(axis.x + along.x * gone + across.x * d * z, axis.y + along.y * gone + across.y * d * z, z, 1)
            gone += 6f
        }
        // Around the corner, out of sight: only the distance counts.
        at += unseen / scale(out + unseen / 2)
        val enter = at
        val lane = (Streams.R + Streams.offset(i)).toFloat()
        fun fall(y: Float) = scale(out + unseen + (y - top)).let { z -> At(home.x - lane * z, y, z * Streams.BAND.toFloat() / 2, at, 2) }
        pts += fall(top)
        var y = top + 4f
        while (y < home.y) { fall(y).let { put(it.x, it.y, it.half * 2 / Streams.BAND.toFloat(), 2) }; y += 4f }
        // Straight down is the way the ring already runs on its left side. Once round, then home.
        val b2 = Streams.TrackBuilder()
        b2.ringFrom(i, 250)
        b2.bend(i, 64.0)
        var smallBend = 0f
        var rest = 0f
        b2.points.forEachIndexed { n, p ->
            if (p.part == 1 && smallBend == 0f) smallBend = at
            mark(p, home, small, p.part + 3)
            if (n == 156) rest = at // at -62 degrees: where the finished mark's tail sits
        }
        Line(pts, at - rest, wrapped, enter, at, bend, smallBend)
    }

    /**
     * Head distance of stream [i]: in on its own, a breath as the mark is whole, then on as one
     * group. The inner lanes are shorter, so distance is shared out to keep all four level.
     */
    private fun head(i: Int, t: Float): Float {
        val l = lines[i]
        val u = Streams.phase(t, LEAVE, HOME - .05f)
        if (u <= 0f) return Opening.head(i, t) * l.wrapped
        // Gathers speed as it falls, eases as it winds up.
        val e = if (u < .42f) u * u * 1.4f else 1 - (1 - u).pow(1.75f) * ((1 - .42f * .42f * 1.4f) / .58f.pow(1.75f))
        val lead = lines[0]
        val far = (lead.end - lead.wrapped) * e
        val half = lead.enter - lead.wrapped
        return if (far <= half) l.wrapped + (l.enter - l.wrapped) * far / half
        else l.enter + (l.end - l.enter) * (far - half) / (lead.end - lead.enter)
    }

    fun DrawScope.draw(t: Float) {
        val heads = List(4) { head(it, t) }
        fun ribbon(i: Int, part: Int): Path? {
            val l = lines[i]
            val h = heads[i]
            val from = (h - l.body).coerceAtLeast(0f)
            var n = l.points.indexOfFirst { it.at >= from }.coerceAtLeast(1)
            while (n < l.points.size && l.points[n].part < part) n++
            if (n >= l.points.size || l.points[n].part != part || l.points[n - 1].at > h) return null
            val left = ArrayList<Offset>()
            val right = ArrayList<Offset>()
            // One point back on each side of a join, so no seam shows between the parts.
            // The drop is the exception: what comes before it is out of sight, and must not be joined up.
            var k = if (part == 2) n + 1 else (n - 1).coerceAtLeast(1)
            while (k < l.points.size && l.points[k - 1].at < h && l.points[k].part <= part) {
                val p = l.points[k - 1]
                val q = l.points[k]
                val len = hypot(q.x - p.x, q.y - p.y).coerceAtLeast(1e-4f)
                val nx = -(q.y - p.y) / len
                val ny = (q.x - p.x) / len
                fun edge(f: Float) {
                    val x = p.x + (q.x - p.x) * f
                    val y = p.y + (q.y - p.y) * f
                    val w = p.half + (q.half - p.half) * f + .35f
                    left += Offset(x + nx * w, y + ny * w)
                    right += Offset(x - nx * w, y - ny * w)
                }
                val span = (q.at - p.at).coerceAtLeast(1e-4f)
                if (left.isEmpty()) edge(((from - p.at) / span).coerceIn(0f, 1f))
                edge(((h - p.at) / span).coerceIn(0f, 1f))
                k++
            }
            if (left.size < 2) return null
            return Path().apply {
                moveTo(left[0].x, left[0].y)
                left.forEach { lineTo(it.x, it.y) }
                right.asReversed().forEach { lineTo(it.x, it.y) }
                close()
            }
        }
        fun lane(part: Int) = repeat(4) { i -> ribbon(i, part)?.let { drawPath(it, rgb(Streams.LAGOON[i])) } }
        fun gap(c: Offset, s: Float, along: Float) {
            if (along <= 0f) return
            val total = PI * Streams.Q + 36
            val go = along.coerceAtMost(1f) * total
            val path = Path()
            fun to(x: Double, y: Double, first: Boolean = false) = Streams.turn(x, y).let { (a, b) ->
                val px = c.x + (a.toFloat() - 32) * s
                val py = c.y + (b.toFloat() - 32) * s
                if (first) path.moveTo(px, py) else path.lineTo(px, py)
            }
            to(32 + Streams.R, 32.0, true)
            var a = 0.0
            while (a <= minOf(PI, go / Streams.Q)) { to(32 + Streams.R - Streams.Q + Streams.Q * cos(a), 32 - Streams.Q * sin(a)); a += .06 }
            if (go > PI * Streams.Q) to(32.0, 32 + go - PI * Streams.Q)
            drawPath(path, Color.Black, style = Stroke((Streams.THICK + 2 * Streams.GAP).toFloat() * s, join = StrokeJoin.Round), blendMode = BlendMode.Clear)
        }
        // The gap follows the last stream round, so it never bites into one still on its way in.
        fun slowest(f: (Int) -> Float) = (0..3).minOf(f)
        val l1 = lines[1]
        lane(0)
        if (heads[1] - l1.body < l1.wrapped) gap(mid, big, slowest { l -> (heads[l] - lines[l].bigBend) / (lines[l].wrapped - lines[l].bigBend) })
        if (heads.all { it <= lines[0].wrapped + .01f || it <= l1.wrapped + .01f }) clipPath(rimBig) { lane(1) } else lane(1)
        lane(2)
        lane(3)
        gap(home, small, slowest { l -> (heads[l] - lines[l].smallBend) / (lines[l].end - lines[l].smallBend) })
        clipPath(rimHome) { lane(4) }
    }

    private val home = home

    companion object {
        const val LEAVE = 1.36f
        const val HOME = 2.6f
        /** How far Home has risen, 0..1: it comes up as the big mark lets go. */
        fun rise(t: Float) = Streams.glide(Streams.phase(t, LEAVE + .22f, LEAVE + .95f))
    }
}

/** [target] and [targetSize] are where the header's mark sits, in pixels. [onRise] lifts Home. */
@Composable
fun OpeningOverlay(target: (Size) -> Offset, targetSize: Float, onRise: (Float) -> Unit, onDone: () -> Unit) {
    val t by rememberClock("opening", live = false, seconds = Journey.HOME + .02f)
    LaunchedEffect(t) { onRise(Journey.rise(t)); if (t >= Journey.HOME) onDone() }
    val place = remember { target }
    Box(Modifier.fillMaxSize()) {
        Canvas(Modifier.fillMaxSize()) { drawRect(Color.Black, alpha = 1 - Streams.phase(t, Journey.LEAVE + .12f, Journey.LEAVE + .4f)) }
        Box(Modifier.fillMaxSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithCache {
            val j = Journey(size, place(size), targetSize)
            onDrawBehind { with(j) { draw(t) } }
        })
    }
}
