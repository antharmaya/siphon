package com.antharmaya.siphon.engine.page

/**
 * Puts what a player was given into the order it plays, once each. Players fetch ahead, throw away, change
 * quality and jump, so the same seconds can come twice and in any order.
 */
object Timeline {
    /** Seconds two neighbours may overlap or miss by: how sound and picture fall on their own grids. */
    private const val SLACK = 0.12
    /** A gap a person would notice. */
    private const val GAP = 0.6

    fun arrange(all: List<Fragment>): List<Fragment> {
        // What came in one go and in one quality stays together; the longest goes in first, the rest fills its gaps.
        val runs = mutableListOf<MutableList<Fragment>>()
        all.forEach { f ->
            val last = runs.lastOrNull()?.last()
            if (last != null && last.head == f.head && kotlin.math.abs(f.from - last.to) < GAP) runs.last() += f else runs += mutableListOf(f)
        }
        val kept = java.util.TreeMap<Double, Fragment>()
        runs.sortedByDescending { it.last().to - it.first().from }.forEach { run ->
            var going = false
            run.forEach { f ->
                val room = minOf(SLACK, (f.to - f.from) / 2)
                val before = kept.floorEntry(f.from)?.value
                val after = kept.higherEntry(f.from)?.value
                val fits = (before == null || before.to <= f.from + room && before.from < f.from) && (after == null || after.from >= f.to - room)
                // Picture can only begin on a full one; from there each piece leans on the one before.
                going = fits && (going || f.opens)
                if (going) kept[f.from] = f
            }
        }
        return kept.values.toList()
    }

    /** The stretches these cover, in seconds. */
    fun covered(arranged: List<Fragment>): List<ClosedFloatingPointRange<Double>> {
        val out = mutableListOf<ClosedFloatingPointRange<Double>>()
        arranged.forEach { f ->
            val last = out.lastOrNull()
            if (last != null && f.from - last.endInclusive < GAP) out[out.lastIndex] = last.start..maxOf(last.endInclusive, f.to) else out += f.from..f.to
        }
        return out
    }

    /** Seconds of [length] that nothing covers. The last moment of a video is often shorter than it says. */
    fun missing(covered: List<ClosedFloatingPointRange<Double>>, length: Double): Double {
        if (covered.isEmpty()) return length
        val gaps = covered.zipWithNext { a, b -> b.start - a.endInclusive }.sum()
        val start = covered.first().start.takeIf { it > 1.0 } ?: 0.0
        val end = (length - covered.last().endInclusive).takeIf { it > 1.5 } ?: 0.0
        return start + gaps + end
    }
}
