package com.antharmaya.siphon.ui.components

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * The mark: four ribbons that run once round a circle, turn into a smaller loop that touches the
 * circle at its top, and leave through the right side. Every number is in units of a circle of
 * radius 100 centred on 0,0; the whole thing is drawn turned by [TILT] degrees.
 */
internal object RibbonGeometry {
    const val RADIUS = 100f
    const val RIBBONS = 4
    const val WIDTH = 14.68f
    const val TILT = 20f

    /** Where the outside of the ribbons starts, in degrees clockwise from the right. */
    private const val START = 208f

    /** The small loop's outer radius. It sits [RADIUS] minus this above the centre. */
    private const val LOOP = 64.6f

    /** The empty line between the loop and the circle behind it. */
    const val GAP = 5.2f

    private const val OVERLAP = 3f
    private const val LOOP_CENTRE = LOOP - RADIUS

    /** How far a ribbon's middle line sits in from the outer edge. */
    private fun inset(ribbon: Int) = WIDTH * (ribbon + 0.5f)

    /** The part behind: round the circle, from the upper left, down and up to the top. */
    fun behind(ribbon: Int): Path = Path().apply {
        arcTo(Rect(Offset.Zero, RADIUS - inset(ribbon)), START, -(START + 90f), forceMoveTo = true)
    }

    /** The part in front: round the loop and out through the right side. */
    fun front(ribbon: Int): Path = Path().apply {
        val radius = LOOP - inset(ribbon)
        // Starts a touch early, under the end of the part behind, so no line shows where they meet.
        arcTo(Rect(Offset(0f, LOOP_CENTRE), radius), -90f + OVERLAP, -180f - OVERLAP, forceMoveTo = true)
        val y = LOOP_CENTRE + radius
        // A little past the edge: the circle trims it.
        lineTo(sqrt(RADIUS * RADIUS - y * y) + WIDTH / 2, y)
    }

    /** One wide line down the middle of the front part. Rubbing it out leaves the gap on both sides. */
    val gapPath: Path
        get() = Path().apply {
            val radius = LOOP - WIDTH * RIBBONS / 2
            arcTo(Rect(Offset(0f, LOOP_CENTRE), radius), -90f, -180f, forceMoveTo = true)
            lineTo(RADIUS + WIDTH, LOOP_CENTRE + radius)
        }
    const val GAP_WIDTH = WIDTH * RIBBONS + GAP * 2
}

/** One ribbon, measured, so any stretch of it can be drawn. */
internal class Ribbon(index: Int) {
    private val behindMeasure = PathMeasure().apply { setPath(RibbonGeometry.behind(index), false) }
    private val frontMeasure = PathMeasure().apply { setPath(RibbonGeometry.front(index), false) }
    private val behindLength = behindMeasure.length
    private val length = behindLength + frontMeasure.length

    /**
     * Puts the stretch from [from] to [to] (0 to 1 along the whole ribbon) that lies on one part
     * into [into]. False when none of it does.
     */
    fun stretch(inFront: Boolean, from: Float, to: Float, into: Path): Boolean {
        val shift = if (inFront) behindLength else 0f
        val measure = if (inFront) frontMeasure else behindMeasure
        val start = max(from * length - shift, 0f)
        val end = min(to * length - shift, measure.length)
        if (end - start < 0.01f) return false
        into.rewind()
        return measure.getSegment(start, end, into, true)
    }
}
