package com.antharmaya.siphon.model

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.sqrt

/**
 * Pictures of every shape locked together: each keeps its own shape, nothing is left between them, and they stay in
 * the order they came. A handful at a time is cut into rows and columns, in every way there is, and the way in which
 * all of them come out about equally large is taken. For any such cut there is exactly one size at which every shape
 * fits, so nothing has to be cropped to make it close.
 */
object Mosaic {
    /** Where one picture goes, within its band. [index] counts in the list that was given. */
    data class Tile(val index: Int, val x: Float, val y: Float, val w: Float, val h: Float)

    /** A block from edge to edge; the next one starts below it. */
    data class Band(val tiles: List<Tile>, val height: Float)

    /** Narrower or wider than this it would be a sliver, so a little of it is cut off instead. */
    val SHAPES = .5f..2.4f

    private class Cut(val leaf: Int, val beside: Boolean = false, val a: Cut? = null, val b: Cut? = null)

    // The same direction is only nested on the left: "one, two, three in a row" is one way, not two.
    private fun cuts(from: Int, n: Int, not: Boolean? = null): List<Cut> = if (n == 1) listOf(Cut(from)) else listOf(true, false).filter { it != not }.flatMap { way ->
        (1 until n).flatMap { k -> cuts(from, k).let { l -> cuts(from + k, n - k, way).let { r -> l.flatMap { a -> r.map { b -> Cut(-1, way, a, b) } } } } }
    }

    private val WAYS: List<List<Cut>> by lazy { listOf(emptyList<Cut>()) + (1..6).map { cuts(0, it) } }

    /** How high a cut is at any width: height = slope * width + rest. The rest is what the gaps add. */
    private class Line(var slope: Double, var rest: Double)

    private fun line(c: Cut, shape: (Int) -> Double, gap: Double): Line {
        val a = c.a ?: return Line(1 / shape(c.leaf), 0.0)
        val l = line(a, shape, gap); val r = line(c.b!!, shape, gap)
        if (!c.beside) return Line(l.slope + r.slope, l.rest + r.rest + gap)
        val all = l.slope + r.slope
        return Line(l.slope * r.slope / all, l.slope * (r.rest - l.rest - r.slope * gap) / all + l.rest)
    }

    private fun place(c: Cut, x: Double, y: Double, w: Double, shape: (Int) -> Double, gap: Double, first: Int, into: MutableList<Tile>) {
        val a = c.a
        if (a == null) { into += Tile(first + c.leaf, x.toFloat(), y.toFloat(), w.toFloat(), (w / shape(c.leaf)).toFloat()); return }
        val b = c.b!!
        val l = line(a, shape, gap)
        if (!c.beside) { place(a, x, y, w, shape, gap, first, into); place(b, x, y + l.slope * w + l.rest + gap, w, shape, gap, first, into); return }
        val r = line(b, shape, gap)
        val left = (r.slope * (w - gap) + r.rest - l.rest) / (l.slope + r.slope)
        place(a, x, y, left, shape, gap, first, into); place(b, x + left + gap, y, w - left - gap, shape, gap, first, into)
    }

    /** [shapes]: width by height of each. [across]: about how many stand side by side; one means each has the whole width. */
    fun of(shapes: List<Float>, width: Float, gap: Float, across: Int): List<Band> {
        if (width <= 0 || shapes.isEmpty()) return emptyList()
        val tame = shapes.map { it.coerceIn(SHAPES).toDouble() }
        if (across <= 1) return tame.mapIndexed { i, s -> val h = (width / maxOf(s, .7)).toFloat(); Band(listOf(Tile(i, 0f, 0f, width, h)), h) }
        val aim = width.toDouble() * width / (across * across) * 1.12
        val thin = width / across * .4
        val out = ArrayList<Band>(shapes.size / 3 + 1)
        var at = 0
        var last: Cut? = null
        while (at < tame.size) {
            val rest = tame.size - at
            val shape = { i: Int -> tame[at + i] }
            var best: List<Tile>? = null; var cut: Cut? = null; var least = Double.MAX_VALUE
            for (n in 1..minOf(rest, if (across > 3) 6 else 5)) for (c in WAYS[n]) {
                val l = line(c, shape, gap.toDouble())
                val h = l.slope * width + l.rest
                if (h <= 0 || h > width * 1.5 && n > 1) continue
                val tiles = ArrayList<Tile>(n).also { place(c, 0.0, 0.0, width.toDouble(), shape, gap.toDouble(), at, it) }
                if (tiles.any { it.w < 1 || it.h < 1 }) continue
                var cost = tiles.sumOf { t -> ln(t.w.toDouble() * t.h / aim).let { it * it } + if (minOf(t.w, t.h) < thin) 1.5 else 0.0 } / n
                if (rest - n == 1) cost += .35 // one left by itself looks forgotten
                if (c === last) cost += .3 // twice the same in a row is a pattern, not a wall
                if (cost < least) { least = cost; best = tiles; cut = c }
            }
            val tiles = best ?: listOf(Tile(at, 0f, 0f, width, (width / tame[at]).toFloat()))
            val h = tiles.maxOf { it.y + it.h }
            // The last few of a day don't have to fill the width: blown up they would shout.
            val size = tiles.sumOf { it.w.toDouble() * it.h } / tiles.size
            val less = if (at + tiles.size == tame.size && size > aim * 2.4) sqrt(aim * 2.4 / size).toFloat() else 1f
            out += if (less == 1f) Band(tiles, h) else Band(tiles.map { it.copy(x = it.x * less, y = it.y * less, w = it.w * less, h = it.h * less) }, h * less)
            last = cut
            at += tiles.size
        }
        return out
    }

    /** How far a tile is from the shape it should have; only for checking. */
    internal fun off(t: Tile, shape: Float) = abs(ln(t.w / t.h / shape.coerceIn(SHAPES)))
}
