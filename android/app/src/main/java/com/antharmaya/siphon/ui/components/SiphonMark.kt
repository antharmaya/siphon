package com.antharmaya.siphon.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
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
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.antharmaya.siphon.ui.theme.LocalSiphonColors

@Composable
fun SiphonLogoMark(
    modifier: Modifier = Modifier,
    size: Dp = 28.dp,
    conduitColor: Color = LocalSiphonColors.current.accent,
    tipColor: Color = MaterialTheme.colorScheme.onBackground,
) {
    Canvas(modifier = modifier.size(size)) {
        val scale = this.size.minDimension / 64f
        val strokePx = 6.0f * scale

        val outerR = 19.2f * scale
        val cx = 32f * scale
        val cy = 33f * scale
        drawArc(
            color = conduitColor,
            startAngle = 0f,
            sweepAngle = -302f,
            useCenter = false,
            topLeft = Offset(cx - outerR, cy - outerR),
            size = Size(outerR * 2, outerR * 2),
            style = Stroke(width = strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )

        val innerR = 9.6f * scale
        val innerCx = (32f + 9.6f) * scale
        drawArc(
            color = conduitColor,
            startAngle = 0f,
            sweepAngle = -180f,
            useCenter = false,
            topLeft = Offset(innerCx - innerR, cy - innerR),
            size = Size(innerR * 2, innerR * 2),
            style = Stroke(width = strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )

        drawLine(
            color = conduitColor,
            start = Offset(cx, cy),
            end = Offset(cx, (33f + 8.5f) * scale),
            strokeWidth = strokePx,
            cap = StrokeCap.Round,
        )

        val chevron = Path().apply {
            moveTo(24.5f * scale, 34.5f * scale)
            lineTo(32f * scale, 42f * scale)
            lineTo(39.5f * scale, 34.5f * scale)
        }
        drawPath(
            path = chevron,
            color = tipColor,
            style = Stroke(width = strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}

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
