package com.antharmaya.siphon.ui.engine

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sin

/**
 * The opening, on a cold start only, as one unbroken journey. Four streams snake in, each from its
 * own edge, and wrap into the big mark. They leave by the outlet as one, and come back as one:
 * side by side, straight down from the top, winding into the small mark in Home's header.
 *
 * The squeeze belongs to time, not to place: at any moment every line on the screen has the same
 * width and runs straight, and the whole thing shrinks together, at the outlet, out of sight and
 * coming back in. They behave like ropes under a hard pull: a small wind back first, then taut and
 * thinner the faster they go, and full again as they come to rest. The same four lines from first to last; nothing fades and nothing is swapped.
 */
class Journey(val size: Size, private val home: Offset, homeSize: Float) {
    /** In mark units from the mark's centre. Parts: 0 ring and 1 bend of the big mark, 2 the drop, 3 ring, 4 bend. */
    private class At(val x: Float, val y: Float, val at: Float, val part: Int)
    private class Line(val points: List<At>, val body: Float, val wrapped: Float, val enter: Float, val end: Float, val bigBend: Float, val smallBend: Float)

    private val big = size.width * .56f / 64f
    private val small = homeSize / 64f
    private val mid = Offset(size.width / 2, size.height * .47f)
    private val circle = Path().apply { addOval(Rect(Offset.Zero, Streams.OUTER.toFloat())) }

    private val lines: List<Line> = List(4) { i ->
        val pts = ArrayList<At>(900)
        var at = 0f
        fun put(x: Float, y: Float, part: Int) {
            val l = pts.lastOrNull()
            // Where two parts meet they share a point; twice the same point has no direction, and tears the line.
            if (l != null && hypot(x - l.x, y - l.y) < .01f) return
            if (l != null) at += hypot(x - l.x, y - l.y)
            pts += At(x, y, at, part)
        }
        val run = Opening.runs[i]
        var bend = 0f
        run.points.filter { it.at <= run.length }.forEach { p ->
            if (p.part == 1 && bend == 0f) bend = at
            put(p.x - 32, p.y - 32, p.part)
        }
        val wrapped = at
        val d = Streams.offset(i)
        for (n in 1..70) Streams.turn(32 - d, 64.0 + n * 3).let { put(it.first.toFloat() - 32, it.second.toFloat() - 32, 1) }

        // Then a stretch nobody sees, the same for all four, and the straight way down.
        val enter = wrapped + UNSEEN
        at = enter
        val x = -(Streams.R + d).toFloat()
        pts += At(x, -DROP, at, 2)
        var y = -DROP + 3
        while (y < 0) { put(x, y, 2); y += 3 }
        // Straight down is the way the ring already runs on its left side. Once round, then home.
        val b2 = Streams.TrackBuilder()
        b2.ringFrom(i, 250)
        b2.bend(i, 64.0)
        var smallBend = 0f
        var rest = 0f
        b2.points.forEachIndexed { n, p ->
            if (p.part == 1 && smallBend == 0f) smallBend = at
            put(p.x - 32, p.y - 32, p.part + 3)
            if (n == 156) rest = at // at -62 degrees: where the finished mark's tail sits
        }
        Line(pts, at - rest, wrapped, enter, at, bend, smallBend)
    }

    /** Pixels per mark unit at [t], for everything on the screen at once. One curve, from big to small. */
    fun scale(t: Float): Float {
        val u = Streams.phase(t, LEAVE, HOME - .08f)
        val s = u * u * (3 - 2 * u)
        return big * (small / big).pow(1 - (1 - s).pow(1.55f))
    }

    /** How far the pull has brought them, 0..1. It dips below 0 first: the wind back. */
    private fun pulled(t: Float): Float {
        val back = Streams.phase(t, LEAVE, LEAVE + .3f)
        val dip = -.011f * (1 - cos(2 * PI * back).toFloat()) / 2
        val u = Streams.phase(t, LEAVE + .1f, HOME - .05f)
        // Gathers speed as it goes, eases as it winds up; one smooth curve with no corner in it.
        val s = u * u * (3 - 2 * u)
        return dip + 1 - (1 - s).pow(1.25f)
    }

    /** 0 slack, 1 at full pull: thinner by how fast they are going. */
    private fun tension(t: Float): Float = ((pulled(t + .012f) - pulled(t - .012f)) / .024f / 1.75f).coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }

    /**
     * Head distance of stream [i]: in on its own, a breath as the mark is whole, then on as one
     * group. The inner lanes are shorter, so they give way as they wind up and all four finish together.
     */
    private fun head(i: Int, t: Float): Float {
        val l = lines[i]
        if (t <= LEAVE) return Opening.head(i, t) * l.wrapped
        val e = pulled(t)
        val lead = lines[0]
        val far = (lead.end - lead.wrapped) * e
        if (far <= UNSEEN) return l.wrapped + far
        // They come down level; only as they wind up do the shorter inner lanes ease off.
        val whole = lead.end - lead.enter
        val f = (far - UNSEEN) / whole
        return l.enter + whole * f * (1 - f * (1 - (l.end - l.enter) / whole))
    }

    fun DrawScope.draw(t: Float) {
        val heads = List(4) { head(it, t) }
        val z = scale(t)
        // The header's mark keeps its top left corner while it settles to size.
        val edge = Streams.OUTER.toFloat()
        val corner = Offset(home.x + edge * (z - small), home.y + edge * (z - small))

        fun line(i: Int, part: Int): Path? {
            val l = lines[i]
            val h = heads[i]
            val from = (h - l.body).coerceAtLeast(0f)
            val path = Path()
            var on = false
            for (k in 1 until l.points.size) {
                val p = l.points[k - 1]
                val q = l.points[k]
                // The drop begins at its own first point: what comes before it is out of sight.
                if (q.part != part || (part == 2 && p.part != 2) || q.at < from || p.at > h) continue
                val len = (q.at - p.at).coerceAtLeast(1e-5f)
                val a = ((from - p.at) / len).coerceIn(0f, 1f)
                val b = ((h - p.at) / len).coerceIn(0f, 1f)
                if (!on) {
                    // One point back where parts join, so no seam shows.
                    if (part != 2 && a == 0f && p.part != part && k > 1 && l.points[k - 2].at >= from) path.moveTo(l.points[k - 2].x, l.points[k - 2].y).also { path.lineTo(p.x, p.y) }
                    else path.moveTo(p.x + (q.x - p.x) * a, p.y + (q.y - p.y) * a)
                    on = true
                }
                path.lineTo(p.x + (q.x - p.x) * b, p.y + (q.y - p.y) * b)
            }
            return if (on) path else null
        }
        val stroke = Stroke((Streams.BAND + .12).toFloat() * (1 - .34f * if (t <= LEAVE) 0f else tension(t)), join = StrokeJoin.Round)
        fun lane(part: Int) = repeat(4) { i -> line(i, part)?.let { drawPath(it, rgb(Streams.LAGOON[i]), style = stroke) } }
        fun gap(along: Float) {
            if (along <= 0f) return
            val go = along.coerceAtMost(1f) * (PI * Streams.Q + 36)
            val path = Path()
            fun to(x: Double, y: Double, first: Boolean = false) = Streams.turn(x, y).let { (a, b) ->
                if (first) path.moveTo(a.toFloat() - 32, b.toFloat() - 32) else path.lineTo(a.toFloat() - 32, b.toFloat() - 32)
            }
            to(32 + Streams.R, 32.0, true)
            var a = 0.0
            while (a <= minOf(PI, go / Streams.Q)) { to(32 + Streams.R - Streams.Q + Streams.Q * cos(a), 32 - Streams.Q * sin(a)); a += .06 }
            if (go > PI * Streams.Q) to(32.0, 32 + go - PI * Streams.Q)
            drawPath(path, Color.Black, style = Stroke((Streams.THICK + 2 * Streams.GAP).toFloat(), join = StrokeJoin.Round), blendMode = BlendMode.Clear)
        }
        // The gap follows the last stream round, so it never bites into one still on its way in.
        fun slowest(f: (Int) -> Float) = (0..3).minOf(f)

        withTransform({ translate(mid.x, mid.y); scale(z, z, Offset.Zero) }) {
            lane(0)
            if (heads[1] - lines[1].body < lines[1].wrapped) gap(slowest { l -> (heads[l] - lines[l].bigBend) / (lines[l].wrapped - lines[l].bigBend) })
            if (t <= LEAVE) clipPath(circle) { lane(1) } else lane(1)
        }
        if (heads[0] > lines[0].enter) withTransform({ translate(corner.x, corner.y); scale(z, z, Offset.Zero) }) {
            lane(2)
            lane(3)
            gap(slowest { l -> (heads[l] - lines[l].smallBend) / (lines[l].end - lines[l].smallBend) })
            clipPath(circle) { lane(4) }
        }
    }

    companion object {
        const val LEAVE = 1.36f
        const val HOME = 2.7f
        /** Mark units travelled out of sight, and the length of the straight way down. */
        private const val UNSEEN = 205f
        private const val DROP = 120f
        /** How far Home has risen, 0..1: it comes up as the big mark lets go. */
        fun rise(t: Float) = Streams.glide(Streams.phase(t, LEAVE + .22f, LEAVE + .95f))
    }
}

/**
 * [mark] is the header's own mark, measured where it really sits (centre and size), so the last frame
 * here and the first one there are the same. It can move while the system reports its bars; the
 * journey follows. [onRise] lifts Home.
 */
@Composable
fun OpeningOverlay(mark: Pair<Offset, Float>?, onRise: (Float) -> Unit, onDone: () -> Unit) {
    val t by rememberClock("opening", live = false, seconds = Journey.HOME + .02f)
    LaunchedEffect(t) { onRise(Journey.rise(t)); if (t >= Journey.HOME) onDone() }
    Box(Modifier.fillMaxSize()) {
        Canvas(Modifier.fillMaxSize()) { drawRect(Color.Black, alpha = 1 - Streams.phase(t, Journey.LEAVE + .12f, Journey.LEAVE + .4f)) }
        if (mark != null) Box(Modifier.fillMaxSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithCache {
            val j = Journey(size, mark.first, mark.second)
            onDrawBehind { with(j) { draw(t) } }
        })
    }
}
