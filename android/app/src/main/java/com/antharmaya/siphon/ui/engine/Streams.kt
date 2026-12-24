package com.antharmaya.siphon.ui.engine

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The Siphon mark as an engine. Four streams share one track: round a ring, over an inner bend and
 * out, downhill. A state only says which parts of each stream are lit and in what colour, so the
 * logo itself shows what the app is doing. Pure Kotlin, in a 64 × 64 space; [StreamMark] draws it.
 */
object Streams {
    const val OUTER = 28.0
    const val THICK = 16.4
    const val BAND = THICK / 4
    const val R = OUTER - THICK / 2
    const val Q = R / 2
    const val GAP = 1.5
    private const val TILT = -70.0 * PI / 180

    /** x, y, distance from the start, and which part it is on (0 ring, 1 bend and outlet). */
    class Point(val x: Float, val y: Float, val at: Float, val part: Int)

    /** One stream's track. [length] ends at the rim; [ring] is where the bend begins. */
    class Track(val points: List<Point>, val ring: Float, val length: Float)

    fun turn(x: Double, y: Double): Pair<Double, Double> {
        val dx = x - 32
        val dy = y - 32
        return 32 + dx * cos(TILT) - dy * sin(TILT) to 32 + dx * sin(TILT) + dy * cos(TILT)
    }

    fun offset(stream: Int): Double = THICK / 2 - BAND * (stream + .5)

    class TrackBuilder {
        val points = mutableListOf<Point>()
        var length = 0.0
            private set
        private var lx = 0.0
        private var ly = 0.0
        fun add(x: Double, y: Double, part: Int) {
            if (points.isNotEmpty()) length += hypot(x - lx, y - ly)
            lx = x
            ly = y
            points += Point(x.toFloat(), y.toFloat(), length.toFloat(), part)
        }
        fun addTurned(x: Double, y: Double, part: Int) = turn(x, y).let { add(it.first, it.second, part) }
        fun ringFrom(stream: Int, fromDeg: Int) {
            val r = R + offset(stream)
            var a = fromDeg
            while (a >= -360) { addTurned(32 + r * cos(a * PI / 180), 32 + r * sin(a * PI / 180), 0); a -= 2 }
        }
        fun bend(stream: Int, outTo: Double) {
            val d = offset(stream)
            var a = 0
            while (a >= -180) { addTurned(32 + R - Q + (Q + d) * cos(a * PI / 180), 32 + (Q + d) * sin(a * PI / 180), 1); a -= 4 }
            var y = 33.0
            while (y <= outTo) { addTurned(32 - d, y, 1); y += 1.0 }
        }
    }

    val tracks: List<Track> = List(4) { i ->
        val b = TrackBuilder()
        b.ringFrom(i, -62)
        val ring = b.length
        b.bend(i, 72.0)
        val d = offset(i)
        val rim = 32 + sqrt(OUTER * OUTER - d * d)
        Track(b.points, ring.toFloat(), (ring + PI * (Q + d) + (rim - 32)).toFloat())
    }

    /** The middle of the bend, for cutting the gap where it passes in front of the ring. */
    val bendMiddle: List<Pair<Float, Float>> = buildList {
        var a = 0
        while (a >= -180) { turn(32 + R - Q + Q * cos(a * PI / 180), 32 + Q * sin(a * PI / 180)).let { add(it.first.toFloat() to it.second.toFloat()) }; a -= 4 }
        turn(32.0, 68.0).let { add(it.first.toFloat() to it.second.toFloat()) }
    }

    // ---------------------------------------------------------------- colours (0xRRGGBB)

    /** Bars for a sound without a picture, here and on the lock screen: [seed] always gives the same ones. */
    const val BARS = 15
    fun bar(seed: Int, i: Int): Float = .18f + .62f * kotlin.math.abs(kotlin.math.sin((i * 1.7f + (seed and 63)) * .9f) * kotlin.math.sin(i * .55f + (seed shr 6 and 15)))
    /** Each thing gets its own order of the four colours, so a wall of them isn't one flat pattern. */
    fun hue(seed: Int, i: Int): Int = (i * (if (seed shr 11 and 1 == 0) 1 else 3) + (seed shr 9 and 3)) % 4

    val LAGOON = intArrayOf(0xDCF763, 0x35DBA6, 0x1A9FE8, 0x4338E8)
    val AMBER = intArrayOf(0xFFE3A1, 0xFFC95E, 0xF2A02E, 0xA8620F)
    val RED = intArrayOf(0xFFC2B0, 0xFF8A70, 0xEF5548, 0x8E2330)
    val ASLEEP = intArrayOf(0x4A5599, 0x3A4488, 0x2C3575, 0x20285F)
    val GREY = intArrayOf(0x8B97AD, 0x6B778F, 0x4D586F, 0x363F54)
    val VAULT = intArrayOf(0xEAFFF6, 0x35DBA6, 0x0C7D63, 0x083F3C)
    const val TRACK = 0x161C28
    const val WHITE = 0xFFFFFF

    fun mix(a: Int, b: Int, k: Float): Int {
        val t = k.coerceIn(0f, 1f)
        fun ch(s: Int) = (((a shr s) and 255) + ((((b shr s) and 255) - ((a shr s) and 255)) * t)).toInt()
        return (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    // ---------------------------------------------------------------- states

    /** A lit part of a stream: from and to as a share of its length (1 is the rim). */
    class Lit(val from: Float, val to: Float, val rgb: Int, val width: Float = 1f, val alpha: Float = 1f, val round: Boolean = false)

    /** What to draw for one moment: parts per stream, a scale and a sideways nudge in mark units. */
    class Frame(val lit: List<List<Lit>>, val scale: Float = 1f, val nudge: Float = 0f, val drop: Float = -1f, val bloom: Float = -1f)

    private fun each(f: (Int) -> List<Lit>) = List(4, f)
    private fun full(c: IntArray) = each { listOf(Lit(0f, FULL, c[it])) }
    /** The part not lit yet: the same streams, asleep. Never a hole in the mark. */
    private fun bare(c: IntArray = LAGOON) = each { listOf(Lit(0f, FULL, mix(TRACK, c[it], .24f))) }
    private operator fun List<List<Lit>>.plus(o: List<List<Lit>>) = List(4) { this[it].toList() + o[it] }
    private const val FULL = 1.25f

    fun phase(t: Float, a: Float, b: Float) = ((t - a) / (b - a)).coerceIn(0f, 1f)
    fun easeOut(x: Float) = 1 - (1 - x.coerceIn(0f, 1f)).pow(3)
    fun easeInOut(x: Float) = x.coerceIn(0f, 1f).let { if (it < .5f) 4 * it * it * it else 1 - (-2 * it + 2).pow(3) / 2 }
    /** Quick to start, long to settle: how things arrive. */
    fun glide(x: Float) = 1 - (1 - x.coerceIn(0f, 1f)).pow(4)
    private fun wrap(x: Float) = x - floor(x)
    private fun sine(x: Float) = sin(x * PI.toFloat())

    /** Short lights running along the lit part, so a slow download still looks alive. */
    private fun running(c: IntArray, upTo: Float, t: Float, forward: Boolean = true) = each { i ->
        List(6) { j ->
            val step = if (forward) wrap(t * .5f + i * .11f) else 1 - wrap(t * .5f + i * .11f)
            val a = (j - 1 + step) / 5
            Lit(max(0f, a), min(upTo, a + .084f), mix(c[i], WHITE, .42f), .34f, .9f, true)
        }.filter { it.to > it.from }
    }

    /**
     * One frame of [state] at [t] seconds since it began. [progress] is 0..1 where the state has
     * one; [each] gives one progress per stream for several downloads at once.
     */
    fun frame(state: MarkState, t: Float, progress: Float = 0f, perStream: List<Float> = emptyList()): Frame = when (state) {
        MarkState.REST -> Frame(full(LAGOON))
        MarkState.LOOKING -> Frame(bare() + each { i ->
            val h = (t * .75f * (1 + .13f * i) + i * .23f) % 1.35f
            listOf(Lit(max(0f, h - .2f), min(FULL, h), LAGOON[i]))
        })
        MarkState.CONTACTING -> Frame(bare() + each { i ->
            val k = max(0f, sin((t - (3 - i) * .13f) * 2 * PI.toFloat())).pow(2)
            listOf(Lit(0f, FULL, LAGOON[i], alpha = .12f + .88f * k))
        })
        // Drawn out by the finger, the inner streams first; let go and they run home.
        MarkState.PULLED -> Frame(bare() + each { i ->
            val p = (progress.coerceIn(0f, 1f) * 1.24f - (3 - i) * .08f).coerceIn(0f, 1f)
            listOf(Lit(0f, FULL - p * (FULL - .1f), LAGOON[i]))
        })
        MarkState.ARRIVING -> (progress.coerceIn(0f, 1f) * 1.02f).let { p ->
            Frame(bare() + each { listOf(Lit(0f, p, LAGOON[it])) } + running(LAGOON, p, t))
        }
        MarkState.SEVERAL -> Frame(bare() + each { i ->
            val p = perStream.getOrNull(i)?.coerceIn(0f, 1f) ?: 0f
            listOf(Lit(0f, p * 1.02f, LAGOON[i])) + running(LAGOON, p, t)[i]
        })
        MarkState.JOINING -> (t % 2.6f).let { u ->
            val p = easeInOut(u / 1.7f) * .5f + .02f
            val flash = 1 - phase(u, 1.7f, 2.3f)
            Frame(if (u < 1.7f) {
                bare() + each { listOf(Lit(0f, p, LAGOON[it]), Lit(1 - p, FULL, LAGOON[(it + 2) % 4])) }
            } else each { listOf(Lit(0f, FULL, mix(LAGOON[it], WHITE, .55f * flash))) })
        }
        MarkState.SAVED -> Frame(
            full(LAGOON) + each { i ->
                val h = easeOut(t / 1.1f) * 1.7f - .2f
                listOf(Lit(max(0f, h - .22f), h, WHITE, alpha = .95f * (1 - phase(t, .9f, 1.2f)))).filter { it.to > it.from }
            },
            scale = 1 + .08f * sine(phase(t, .5f, 1f)), drop = phase(t, .3f, 1.35f),
        )
        MarkState.CELEBRATE -> Frame(
            each { i -> listOf(Lit(0f, FULL, mix(LAGOON[i], WHITE, .5f * sine(phase(t, .05f + i * .08f, .6f + i * .08f))))) },
            scale = 1 + .13f * sine(phase(t, .05f, .8f)), bloom = phase(t, .1f, 1.1f),
        )
        MarkState.PAUSED -> {
            val run = if (t < .5f) t else .5f + .12f * (1 - exp(-6 * (t - .5f)))
            val dim = phase(t, 0f, .5f)
            val p = max(.08f, progress) * 1.02f
            Frame(bare() + each { listOf(Lit(0f, p, mix(LAGOON[it], 0, .45f * dim))) } + running(LAGOON, p, run).map { l -> l.map { Lit(it.from, it.to, it.rgb, it.width, .9f - .5f * dim, true) } })
        }
        MarkState.WAITING -> Frame(bare(GREY) + each { listOf(Lit(0f, .3f + .03f * it + .13f * sin(t * PI.toFloat() / 2), GREY[it])) })
        MarkState.NEEDS_YOU -> {
            // Nudges twice when it appears, then holds still: asking once is enough.
            val j = if (t < 2.2f) sin(phase(t % 1.1f, .2f, .75f) * 2 * PI.toFloat()) * (1 - phase(t % 1.1f, .2f, .75f)) * 3.2f else 0f
            Frame(bare(AMBER) + each { listOf(Lit(0f, .8f - .035f * it, mix(LAGOON[it], AMBER[it], phase(t, 0f, .4f)))) }, nudge = j)
        }
        MarkState.FAILED -> {
            val p = .66f + (.16f - .66f) * easeInOut(phase(t, .15f, .9f))
            val shake = if (t < .55f) sin(t * 42) * (.55f - t) * 5 else 0f
            Frame(bare(RED) + each { listOf(Lit(0f, p + .02f * it, mix(LAGOON[it], RED[it], phase(t, 0f, .2f)))) }, nudge = shake)
        }
        MarkState.ASLEEP -> Frame(each { listOf(Lit(0f, FULL, mix(ASLEEP[it], 0x0A0D18, .32f + .22f * sin(t * PI.toFloat() * .6f)))) })
        MarkState.BACKING_UP -> Frame(full(VAULT) + running(VAULT, 1.05f, t, forward = false))
    }
}

/** What the engine is doing. [live] states keep moving; the others play once and hold still. */
enum class MarkState(val live: Boolean, val seconds: Float = 0f) {
    REST(false),
    LOOKING(true),
    CONTACTING(true),
    PULLED(false),
    ARRIVING(true),
    SEVERAL(true),
    JOINING(true),
    SAVED(false, 1.4f),
    CELEBRATE(false, 1.2f),
    PAUSED(false, 1.2f),
    WAITING(true),
    NEEDS_YOU(false, 2.2f),
    FAILED(false, 1f),
    ASLEEP(true),
    BACKING_UP(true),
}

/**
 * The opening: each stream comes in from its own edge of the screen, takes square turns like the
 * snake game, and runs round the track until its tail reaches the start. None of them cross.
 */
object Opening {
    const val SECONDS = 1.15f

    /** [rest] is where the finished mark's tail sits; [ring] is where the bend begins. */
    class Run(val points: List<Streams.Point>, val rest: Float, val ring: Float, val length: Float)

    private val WAYS = listOf(
        listOf(66.0 to -90.0, 66.0 to 0.0),
        listOf(108.0 to -30.0, 82.0 to -30.0, 82.0 to 0.0),
        listOf(108.0 to 70.0, 80.0 to 70.0, 80.0 to 0.0),
        listOf(72.0 to 165.0, 72.0 to 0.0),
    )

    val runs: List<Run> = List(4) { i ->
        val b = Streams.TrackBuilder()
        val r = Streams.R + Streams.offset(i)
        val y = 32 - r
        val way = WAYS[i].toMutableList()
        way[way.lastIndex] = way.last().first to y
        way += 32.0 to y
        val rad = 6.0
        b.add(way[0].first, way[0].second, 0)
        for (j in 1 until way.lastIndex) {
            val (p, c, n) = Triple(way[j - 1], way[j], way[j + 1])
            val into = unit(p, c)
            val out = unit(c, n)
            val s = c.first - into.first * rad to c.second - into.second * rad
            val m = s.first + out.first * rad to s.second + out.second * rad
            for (u in 0..12) {
                val h = u / 12.0 * PI / 2
                b.add(m.first - out.first * rad * cos(h) + into.first * rad * sin(h), m.second - out.second * rad * cos(h) + into.second * rad * sin(h), 0)
            }
        }
        var x = way[way.lastIndex - 1].first - rad - 2
        while (x > 32) { b.add(x, y, 0); x -= 2 }
        b.ringFrom(i, -20)
        val ring = b.length
        b.bend(i, 64.0)
        val full = b.points
        // The mark starts at -62°: 42 of the 340 degrees after the run joins the ring.
        val joined = ring - r * 340 * PI / 180
        Run(full, (joined + r * 42 * PI / 180).toFloat(), ring.toFloat(), b.length.toFloat())
    }

    private fun unit(a: Pair<Double, Double>, b: Pair<Double, Double>): Pair<Double, Double> {
        val d = hypot(b.first - a.first, b.second - a.second)
        return (b.first - a.first) / d to (b.second - a.second) / d
    }

    /** How far stream [i]'s head has gone, 0..1, at [t] seconds: steady, easing only as it lands. */
    fun head(i: Int, t: Float): Float {
        val x = ((t - i * .05f) / SECONDS).coerceIn(0f, 1f)
        return if (x < .82f) x * 1.06f else .8692f + (1 - .8692f) * (1 - (1 - (x - .82f) / .18f).pow(2))
    }

    fun done(t: Float) = t >= SECONDS + .15f && abs(head(3, t) - 1f) < .001f
}
