package com.antharmaya.siphon.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.FilterNone
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.antharmaya.siphon.model.DockState
import com.antharmaya.siphon.ui.theme.LocalSiphonColors
import com.antharmaya.siphon.ui.theme.rememberCalmMotion

/**
 * The bar under the thumb: the mark, one main button, and the saved files. The mark and the button
 * always say the same thing, and a tap on either does it.
 *
 * [savedUnseen] is how many files were saved since the saved ones were last looked at. When it goes
 * up, a drop leaves the mark and lands on that button, so you see where the file went.
 */
@Composable
fun DownloadDock(
    state: DockState,
    savedUnseen: Int,
    onMain: () -> Unit,
    onAdd: () -> Unit,
    onSaved: () -> Unit,
    modifier: Modifier = Modifier,
    calm: Boolean = rememberCalmMotion(),
) {
    val colors = LocalSiphonColors.current
    val drop = remember { Animatable(1f) }
    val landing = remember { Animatable(1f) }
    // The number on the button changes when the drop lands, not when it leaves.
    var landed by remember { mutableIntStateOf(savedUnseen) }
    LaunchedEffect(savedUnseen) {
        if (savedUnseen > landed && !calm) {
            drop.snapTo(0f)
            drop.animateTo(1f, tween(620, easing = FastOutSlowInEasing))
            landed = savedUnseen
            landing.snapTo(1.22f)
            landing.animateTo(1f, spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMedium))
        } else {
            landed = savedUnseen
        }
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.background)
            .navigationBarsPadding()
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(BUTTON)
                    .clip(CircleShape)
                    .background(colors.markHolder)
                    // The button beside it does and says the same, so a screen reader meets it once.
                    .clickable(onClick = onMain)
                    .clearAndSetSemantics {},
            ) {
                SiphonMark(state = state.mark(), size = colors.markSize, calm = calm, drawIn = true)
            }
            MainButton(state, onMain, onAdd, calm, Modifier.weight(1f))
            SavedButton(
                unseen = landed,
                onClick = onSaved,
                modifier = Modifier.graphicsLayer {
                    scaleX = landing.value
                    scaleY = landing.value
                },
            )
        }
        Canvas(Modifier.matchParentSize()) {
            val t = drop.value
            if (t < 1f) {
                val half = BUTTON.toPx() / 2
                val from = Offset(half, half)
                val to = Offset(size.width - half, half)
                val lift = 58.dp.toPx() * 4 * t * (1 - t)
                drawCircle(
                    color = colors.ok,
                    radius = (8 - 3 * t).dp.toPx(),
                    center = Offset(from.x + (to.x - from.x) * t, from.y - lift),
                )
            }
        }
    }
}

@Composable
private fun MainButton(
    state: DockState,
    onMain: () -> Unit,
    onAdd: () -> Unit,
    calm: Boolean,
    modifier: Modifier,
) {
    val colors = LocalSiphonColors.current
    val idle = state is DockState.Idle
    val (fillTarget, ink) = when (state) {
        is DockState.Idle -> colors.main to colors.onMain
        is DockState.NeedsYou -> colors.warnFill to colors.warn
        is DockState.Failed -> colors.badFill to colors.bad
        else -> colors.pillBg to MaterialTheme.colorScheme.onSurface
    }
    val fill = animateColorAsState(fillTarget, if (calm) snap() else tween(260), label = "button")
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .heightIn(min = BUTTON)
            .clip(CircleShape)
            .drawBehind { drawRect(fill.value) }
            .clickable(role = Role.Button, onClick = onMain)
            .padding(start = 22.dp, end = if (idle) 22.dp else 6.dp, top = 6.dp, bottom = 6.dp),
    ) {
        AnimatedContent(
            // The color goes with the words, so words on their way out keep theirs.
            targetState = state.text to ink,
            contentKey = { it.first },
            transitionSpec = {
                if (calm) {
                    fadeIn(snap()) togetherWith fadeOut(snap())
                } else {
                    (fadeIn(tween(200, delayMillis = 60)) + slideInVertically(tween(260)) { it / 3 }) togetherWith
                        (fadeOut(tween(120)) + slideOutVertically(tween(200)) { -it / 3 })
                }
            },
            contentAlignment = Alignment.CenterStart,
            label = "words",
            modifier = Modifier
                .weight(1f)
                .semantics { liveRegion = LiveRegionMode.Polite },
        ) { (words, color) ->
            Text(
                text = words,
                color = color,
                fontSize = 17.sp,
                lineHeight = 21.sp,
                fontWeight = FontWeight.SemiBold,
                // One line at the usual text size; a second for people who read large text.
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (state is DockState.Arriving) {
            state.percent?.let {
                Text("$it%", color = colors.ok, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            }
        }
        if (!idle) {
            IconButton(onClick = onAdd) {
                Icon(Icons.Rounded.Add, contentDescription = "Add another link", tint = ink)
            }
        }
    }
}

@Composable
private fun SavedButton(unseen: Int, onClick: () -> Unit, modifier: Modifier) {
    val colors = LocalSiphonColors.current
    Box(modifier) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(BUTTON)
                .clip(CircleShape)
                .background(colors.pillBg)
                .clickable(role = Role.Button, onClick = onClick)
                .semantics {
                    contentDescription = if (unseen == 0) "Saved files" else "Saved files, $unseen new"
                },
        ) {
            Icon(
                Icons.Rounded.FilterNone,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(22.dp),
            )
        }
        if (unseen > 0) {
            Text(
                text = if (unseen > 99) "99+" else "$unseen",
                color = colors.onOk,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .offset(x = 2.dp, y = (-2).dp)
                    .defaultMinSize(minWidth = 20.dp)
                    .background(colors.ok, CircleShape)
                    .padding(horizontal = 6.dp, vertical = 1.dp)
                    .clearAndSetSemantics {},
            )
        }
    }
}

private fun DockState.mark(): MarkState = when (this) {
    is DockState.Idle -> pausedAt?.let { MarkState.Paused(it) } ?: MarkState.Ready
    is DockState.Looking -> MarkState.Looking
    is DockState.Arriving -> fraction?.let { MarkState.Arriving(it) } ?: MarkState.Looking
    is DockState.NeedsYou -> MarkState.NeedsYou
    is DockState.Saved -> MarkState.Ready
    is DockState.Failed -> MarkState.Failed
}

private val BUTTON = 60.dp
