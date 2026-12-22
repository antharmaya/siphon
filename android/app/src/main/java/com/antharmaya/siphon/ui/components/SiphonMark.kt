package com.antharmaya.siphon.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.antharmaya.siphon.ui.theme.LocalSiphonColors
import com.antharmaya.siphon.ui.theme.rememberCalmMotion
import kotlin.math.min

/** What the mark is showing. Words next to it always say the same thing. */
sealed interface MarkState {
    /** Full color and still: nothing is running. */
    data object Ready : MarkState

    /** Short pieces run along the ribbons: finding what is at a link. */
    data object Looking : MarkState

    /** The color runs along the ribbons as far as the files have come in, 0 to 1. */
    data class Arriving(val fraction: Float) : MarkState

    /** As far as it got, dimmed and still. */
    data class Paused(val fraction: Float) : MarkState

    /** Amber: someone has to decide something. */
    data object NeedsYou : MarkState

    /** Red, and the ribbons fall back. */
    data object Failed : MarkState
}

private val Lagoon = listOf(Color(0xFFDCF763), Color(0xFF35DBA6), Color(0xFF1A9FE8), Color(0xFF4338E8))
private val Amber = listOf(Color(0xFFFFE2A1), Color(0xFFFFC65D), Color(0xFFF2A03A), Color(0xFFB0650F))
private val Coral = listOf(Color(0xFFFFB9AA), Color(0xFFFF8270), Color(0xFFF05A50), Color(0xFF8E1F33))

/** The ribbon behind the color. The mark always sits on something dark, in the light theme too. */
private val Track = Color(0xFF131A28)

/**
 * The Siphon mark. It is the only thing in the app that loops, and only in [MarkState.Looking] and
 * [MarkState.Arriving]; with [calm] nothing loops and every change is a cut.
 *
 * All motion is read while drawing, so a moving mark never recomposes anything.
 */
@Composable
fun SiphonMark(
    state: MarkState,
    modifier: Modifier = Modifier,
    size: Dp = 56.dp,
    calm: Boolean = rememberCalmMotion(),
    /** Draw the ribbons in from their start the first time the mark shows. */
    drawIn: Boolean = false,
) {
    val fill = animateFloatAsState(
        targetValue = when (state) {
            MarkState.Ready -> 1f
            MarkState.Looking -> 0f
            is MarkState.Arriving -> state.fraction.coerceIn(0f, 1f)
            is MarkState.Paused -> state.fraction.coerceIn(0f, 1f)
            MarkState.NeedsYou -> 0.7f
            MarkState.Failed -> 0.36f
        },
        animationSpec = if (calm) snap() else spring(stiffness = 120f, visibilityThreshold = 0.001f),
        label = "fill",
    )
    val seek = animateFloatAsState(
        targetValue = if (state == MarkState.Looking) 1f else 0f,
        animationSpec = if (calm) snap() else tween(220),
        label = "seek",
    )
    val dim = animateFloatAsState(
        targetValue = if (state is MarkState.Paused) 0.6f else 1f,
        animationSpec = if (calm) snap() else tween(400),
        label = "dim",
    )
    val palette = when (state) {
        MarkState.NeedsYou -> Amber
        MarkState.Failed -> Coral
        else -> Lagoon
    }
    val colors = palette.map { animateColorAsState(it, if (calm) snap() else tween(320), label = "ribbon") }
    val drawn = remember { Animatable(if (drawIn && !calm) 0f else 1f) }
    LaunchedEffect(Unit) { drawn.animateTo(1f, tween(900, easing = FastOutSlowInEasing)) }

    val flows = !calm && (state == MarkState.Looking || state is MarkState.Arriving)
    val flow: State<Float>? = if (flows) rememberFlow(state == MarkState.Looking) else null

    val ribbons = remember { List(RibbonGeometry.RIBBONS) { Ribbon(it) } }
    val gap = remember { RibbonGeometry.gapPath }
    val piece = remember { Path() }

    Canvas(
        modifier = modifier
            .size(size)
            // Its own layer, so the gap can be rubbed out down to whatever is behind the mark.
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen },
    ) {
        val full = min(fill.value, drawn.value)
        val phase = flow?.value ?: STILL_PHASE
        withTransform({
            val unit = this@Canvas.size.minDimension / (RibbonGeometry.RADIUS * 2)
            scale(unit, unit, Offset.Zero)
            translate(RibbonGeometry.RADIUS, RibbonGeometry.RADIUS)
            rotate(RibbonGeometry.TILT, Offset.Zero)
        }) {
            for (inFront in PARTS) {
                if (inFront) drawPath(gap, Color.Black, style = Stroke(RibbonGeometry.GAP_WIDTH), blendMode = BlendMode.Clear)
                ribbons.forEachIndexed { i, ribbon ->
                    if (ribbon.stretch(inFront, full, 1f, piece)) drawPath(piece, Track, style = RibbonStroke)
                    if (ribbon.stretch(inFront, 0f, full, piece)) {
                        drawPath(piece, colors[i].value, alpha = dim.value, style = RibbonStroke)
                    }
                    if (seek.value > 0f) {
                        val from = (phase + SEEK_OFFSETS[i]) % 1f
                        // A piece that runs off the end comes back in at the start.
                        for (shift in 0..1) {
                            if (ribbon.stretch(inFront, from - shift, from - shift + SEEK_LENGTH, piece)) {
                                drawPath(piece, colors[i].value, alpha = seek.value, style = RibbonStroke)
                            }
                        }
                    }
                    if (flow != null && state is MarkState.Arriving) {
                        for (glint in 0 until GLINTS) {
                            val from = (phase + SEEK_OFFSETS[i] + glint.toFloat() / GLINTS) % 1f
                            if (from < full && ribbon.stretch(inFront, from, min(from + GLINT_LENGTH, full), piece)) {
                                drawPath(piece, Color.White, alpha = 0.42f, style = GlintStroke)
                            }
                        }
                    }
                }
            }
            // The ribbons leave through the circle's edge, not past it.
            drawCircle(
                Color.Black,
                radius = RibbonGeometry.RADIUS + TRIM / 2,
                center = Offset.Zero,
                style = Stroke(TRIM),
                blendMode = BlendMode.Clear,
            )
        }
    }
}

@Composable
private fun rememberFlow(looking: Boolean): State<Float> =
    rememberInfiniteTransition(label = "flow").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(if (looking) 1700 else 3600, easing = LinearEasing), RepeatMode.Restart),
        label = "phase",
    )

// Neighbours overlap by a hair, so no line shows between them.
private val RibbonStroke = Stroke(RibbonGeometry.WIDTH + 0.6f)
private val GlintStroke = Stroke(RibbonGeometry.WIDTH * 0.2f, cap = StrokeCap.Round)
private val SEEK_OFFSETS = floatArrayOf(0.58f, 0.02f, 0.3f, 0.76f)
private const val SEEK_LENGTH = 0.16f
private const val STILL_PHASE = 0.1f
private const val GLINTS = 3
private const val GLINT_LENGTH = 0.07f
private const val TRIM = 24f
private val PARTS = booleanArrayOf(false, true)

@Composable
fun CircularJobRing(
    percent: Float?,
    indeterminate: Boolean,
    color: Color,
    modifier: Modifier = Modifier,
    size: Dp = 38.dp,
) {
    val transition = rememberInfiniteTransition(label = "ring")
    val spin by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1100, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "spin",
    )
    Box(modifier = modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.size(size)) {
            val stroke = 3.2.dp.toPx()
            val inset = stroke / 2f
            val arcSize = Size(this.size.width - stroke, this.size.height - stroke)
            drawArc(
                color = color.copy(alpha = 0.18f),
                startAngle = 0f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = arcSize,
                style = Stroke(width = stroke, cap = StrokeCap.Round),
            )
            if (indeterminate) {
                drawArc(
                    color = color,
                    startAngle = spin - 90f,
                    sweepAngle = 115f,
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = arcSize,
                    style = Stroke(width = stroke, cap = StrokeCap.Round),
                )
            } else if (percent != null) {
                drawArc(
                    color = color,
                    startAngle = -90f,
                    sweepAngle = (percent.coerceIn(0f, 100f) / 100f) * 360f,
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = arcSize,
                    style = Stroke(width = stroke, cap = StrokeCap.Round),
                )
            }
        }
    }
}

@Composable
fun StatusChip(status: String, stage: String?) {
    val colors = LocalSiphonColors.current
    val (label, tint) = when (status) {
        "active" -> when (stage) {
            "resolving" -> "Finding" to colors.accent
            "uploading" -> "Uploading" to colors.accent
            else -> "Downloading" to colors.accent
        }
        "held" -> when (stage) {
            "inspecting" -> "Inspecting" to colors.warn
            "failed" -> "Inspect failed" to colors.bad
            else -> "Choose format" to colors.warn
        }
        "pending" -> "Queued" to colors.accent
        "paused" -> "Paused" to MaterialTheme.colorScheme.onSurfaceVariant
        "done" -> "Saved" to colors.ok
        "error" -> "Failed" to colors.bad
        else -> status to MaterialTheme.colorScheme.onSurfaceVariant
    }
    Text(
        text = label,
        color = tint,
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier
            .background(tint.copy(alpha = 0.14f), RoundedCornerShape(999.dp))
            .padding(horizontal = 9.dp, vertical = 3.dp),
    )
}
