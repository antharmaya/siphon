@file:OptIn(ExperimentalSharedTransitionApi::class)

package com.antharmaya.siphon.ui.app

import com.antharmaya.siphon.model.say
import androidx.annotation.DrawableRes
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import com.antharmaya.siphon.R
import com.antharmaya.siphon.model.Choices
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.horizontalScroll
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.drawText
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import com.antharmaya.siphon.data.LibraryItem
import com.antharmaya.siphon.model.Tone
import com.antharmaya.siphon.ui.engine.Streams
import com.antharmaya.siphon.ui.engine.rememberClock
import com.antharmaya.siphon.ui.engine.rgb
import com.antharmaya.siphon.ui.theme.LocalLook
import com.antharmaya.siphon.ui.theme.Motion
import com.antharmaya.siphon.ui.theme.Night
import kotlin.math.sin

/** Lets a picture travel between screens: the shell provides both; without them it simply stays put. */
val LocalShared = compositionLocalOf<SharedTransitionScope?> { null }
val LocalVisibility = compositionLocalOf<AnimatedVisibilityScope?> { null }

/** The same picture on two screens grows from one into the other. */
fun Modifier.travels(key: String?): Modifier = composed {
    val shared = LocalShared.current
    val vis = LocalVisibility.current
    val motion = LocalLook.current.motion
    if (key == null || shared == null || vis == null || motion == Motion.STILL) this else with(shared) {
        this@composed.sharedElement(
            rememberSharedContentState(key), vis,
            boundsTransform = { _, _ -> spring(dampingRatio = if (motion == Motion.FULL) .82f else 1f, stiffness = if (motion == Motion.FULL) 380f else 700f) },
        )
    }
}

val Tone.color: Color get() = when (this) {
    Tone.LIVE -> Night.Live
    Tone.GOOD -> Night.Good
    Tone.WARN -> Night.Warn
    Tone.BAD -> Night.Bad
    Tone.QUIET -> Night.Muted
}

/** A phone on its side: wide and short. Screens put the picture beside the words instead of above them. */
@Composable
fun sideways(): Boolean = LocalWindowInfo.current.containerSize.let { it.width > it.height && it.height / LocalDensity.current.density < 560 }

/** Keeps clear of a camera cutout or a side navigation bar. */
fun Modifier.sides(): Modifier = composed { windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)) }

@Composable
fun rounded(dp: Dp) = RoundedCornerShape(LocalLook.current.round(dp))

@Composable
fun Ic(@DrawableRes id: Int, label: String?, size: Dp = 24.dp, tint: Color = Night.Ink, modifier: Modifier = Modifier) =
    // A place has a colour of its own, unless whoever draws it says otherwise (grey for off).
    Icon(painterResource(id), label, modifier.size(size), if (tint == Night.Ink) Places.colours[id] ?: tint else tint)

/** Things slide to their new place in a list, unless nothing should move. */
@Composable
fun androidx.compose.foundation.lazy.grid.LazyGridItemScope.slides(): Modifier = if (com.antharmaya.siphon.ui.engine.rememberStill()) Modifier else Modifier.animateItem()

@Composable
fun Modifier.grows(): Modifier = if (com.antharmaya.siphon.ui.engine.rememberStill()) this else animateContentSize()

/** What scrolls under a part that stays goes dark at the edge instead of being cut. [under]: something is hidden there. */
fun Modifier.fadesUnder(under: () -> Boolean): Modifier = drawWithContent {
    drawContent()
    if (under()) drawRect(Brush.verticalGradient(listOf(Night.Bg, Color.Transparent), endY = 26.dp.toPx()), size = Size(size.width, 26.dp.toPx()))
}

/** A list that goes on below its own frame fades there, so nobody takes the last row in sight for the last one. */
fun Modifier.fadesBelow(more: () -> Boolean, into: Color): Modifier = drawWithContent {
    drawContent()
    val h = 34.dp.toPx()
    if (more()) drawRect(Brush.verticalGradient(listOf(Color.Transparent, into), startY = size.height - h), Offset(0f, size.height - h), Size(size.width, h))
}

/** Gives a little under the finger, and springs back. */
fun Modifier.press(source: MutableInteractionSource): Modifier = composed {
    val down by source.collectIsPressedAsState()
    val still = LocalLook.current.motion == Motion.STILL
    val s by animateFloatAsState(if (down && !still) .965f else 1f, spring(dampingRatio = .55f, stiffness = 600f), label = "press")
    graphicsLayer { scaleX = s; scaleY = s }
}

@Composable
fun Tap(onClick: () -> Unit, modifier: Modifier = Modifier, label: String? = null, enabled: Boolean = true, onHold: (() -> Unit)? = null, holdLabel: String? = null, content: @Composable BoxScope.() -> Unit) {
    val src = remember { MutableInteractionSource() }
    Box(modifier.press(src).then(if (onHold == null) Modifier.clickable(src, null, enabled, label, Role.Button, onClick) else Modifier.combinedClickable(src, null, enabled, label, Role.Button, holdLabel, onHold, onClick = onClick)), content = content)
}

/** One thing that can be done, as a line in a sheet or a button in a bar. */
class Deed(@param:DrawableRes val icon: Int, val name: String, val tint: Color = Night.Ink, val act: () -> Unit)

/** One thing Siphon asks, once, with what it is good for. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun AskSheet(title: String, line: String, yes: String, no: String, onAnswer: (Boolean) -> Unit) =
    androidx.compose.material3.ModalBottomSheet({ onAnswer(false) }, sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Night.Panel) { Asking(title, line, yes, no, onAnswer) }

@Composable
fun Asking(title: String, line: String, yes: String, no: String, onAnswer: (Boolean) -> Unit) = Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 18.dp), Arrangement.spacedBy(10.dp)) {
    Big(title, 26.sp)
    Say(line, size = 16.sp)
    Gap(8.dp)
    MainButton(yes, { onAnswer(true) }, Modifier.fillMaxWidth())
    QuietButton(no, { onAnswer(false) }, Modifier.fillMaxWidth())
}

/** Asked once, on the first open: the same question the computer asks, with the places a phone has. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun WhereSheet(onAnswer: (Choices.Folders?) -> Unit) =
    androidx.compose.material3.ModalBottomSheet({ onAnswer(null) }, sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Night.Panel, contentColor = Night.Ink) { WhereTo(onAnswer) }

@Composable
fun WhereTo(onAnswer: (Choices.Folders?) -> Unit) = Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 28.dp), Arrangement.spacedBy(10.dp)) {
    var pick by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(Choices.Folders.ONE) }
    val accent = LocalLook.current.accent.color
    Big(say(R.string.folder_ask), 26.sp)
    Say(say(R.string.folder_ask_line), size = 16.sp)
    Gap(4.dp)
    Choices.Folders.entries.forEach { f ->
        val on = f == pick
        Tap({ pick = f }, Modifier.fillMaxWidth()) {
            Row(
                Modifier.fillMaxWidth().clip(rounded(22.dp)).background(if (on) Night.PanelHigh else Night.Bg).border(2.dp, if (on) accent else Color.Transparent, rounded(22.dp)).padding(18.dp, 14.dp),
                Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(f.label, color = Night.Ink, fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold)
                    Say(when (f) { Choices.Folders.ONE -> say(R.string.folder_one_line); Choices.Folders.KIND -> say(R.string.folder_kind_line); Choices.Folders.SITE -> say(R.string.folder_site_line) }, size = 14.5.sp)
                }
                Box(Modifier.size(24.dp).clip(CircleShape).background(if (on) accent else Night.PanelHigh), Alignment.Center) { if (on) Ic(R.drawable.ph_check_bold, null, 14.dp, Color.Black) }
            }
        }
    }
    Gap(4.dp)
    MainButton(say(R.string.keep_it), { onAnswer(pick) }, Modifier.fillMaxWidth())
}

/** What can be done with one thing, held down: its picture and name, then the deeds. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun DeedSheet(title: String, line: String, deeds: List<Deed>, onDismiss: () -> Unit, picture: @Composable () -> Unit) =
    androidx.compose.material3.ModalBottomSheet(onDismiss, sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Night.Panel) { Deeds(title, line, deeds, onDismiss, picture) }

@Composable
fun Deeds(title: String, line: String, deeds: List<Deed>, onDismiss: () -> Unit, picture: @Composable () -> Unit) = Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 18.dp)) {
    Row(Modifier.fillMaxWidth().padding(bottom = 12.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        Box(Modifier.size(72.dp).clip(rounded(18.dp))) { picture() }
        Column(Modifier.weight(1f)) {
            Text(title, color = Night.Ink, fontSize = 18.sp, lineHeight = 23.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Say(line, size = 15.sp, maxLines = 1)
        }
    }
    deeds.forEach { d ->
        Tap({ onDismiss(); d.act() }, Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), Arrangement.spacedBy(18.dp), Alignment.CenterVertically) {
                Ic(d.icon, null, 25.dp, d.tint)
                Text(d.name, color = d.tint, fontSize = 17.sp, fontWeight = FontWeight.Medium)
            }
        }
    }
}

@Composable
fun RoundButton(@DrawableRes icon: Int, label: String, onClick: () -> Unit, modifier: Modifier = Modifier, bg: Color = Night.Panel, tint: Color = Night.Ink, dot: Color? = null, size: Dp = 48.dp) =
    Tap(onClick, modifier.size(size)) {
        Box(Modifier.fillMaxSize().clip(rounded(size / 2)).background(bg), Alignment.Center) { Ic(icon, label, size * .5f, tint) }
        if (dot != null) Box(Modifier.align(Alignment.TopEnd).padding(7.dp).size(14.dp).clip(CircleShape).background(bg).padding(2.dp).clip(CircleShape).background(dot))
    }

@Composable
fun Big(text: String, size: TextUnit = 34.sp, modifier: Modifier = Modifier, color: Color = Night.Ink, maxLines: Int = 3) = Text(
    text, modifier.semantics { heading() }, color,
    style = (if (needsRoom(text)) 1.34f to 0.em else 1.14f to (-.02).em).let { (line, gap) -> TextStyle(fontSize = size, lineHeight = size * line, fontWeight = FontWeight.SemiBold, letterSpacing = gap, lineBreak = LineBreak.Heading) }, maxLines = maxLines, overflow = TextOverflow.Ellipsis,
)

/** So far from the side where reading starts. */
internal fun androidx.compose.ui.graphics.drawscope.DrawScope.along(x: Dp) = if (layoutDirection == androidx.compose.ui.unit.LayoutDirection.Rtl) size.width - x.toPx() else x.toPx()

/** A picture beside its words fades towards them: they stand on the other side where reading starts from the right. */
@Composable
internal fun fadesToWords(from: Float) = if (androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl) androidx.compose.ui.graphics.Brush.horizontalGradient(0f to Night.Bg, 1 - from to Color.Transparent) else androidx.compose.ui.graphics.Brush.horizontalGradient(from to Color.Transparent, 1f to Night.Bg)

/** Scripts with signs above and below the line, or letters that join (Telugu, Hindi, Tamil, Thai, Arabic): set as tight as Latin, their lines touch. */
internal fun needsRoom(text: String) = text.any { it.code in 0x0590..0x109F || it.code in 0x1780..0x17FF || it.code in 0xFB50..0xFDFF || it.code in 0xFE70..0xFEFE }

@Composable
fun Say(text: String, color: Color = Night.Muted, size: TextUnit = 16.sp, weight: FontWeight = FontWeight.Normal, modifier: Modifier = Modifier, maxLines: Int = Int.MAX_VALUE) =
    Text(text, modifier, color, fontSize = size, lineHeight = size * 1.38f, fontWeight = weight, maxLines = maxLines, overflow = TextOverflow.Ellipsis)

@Composable
fun Section(text: String, modifier: Modifier = Modifier) = Text(text, modifier.semantics { heading() }, Night.Ink, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)

/** The one main action of a screen carries the accent; everything else stays quiet. */
@Composable
fun MainButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, @DrawableRes icon: Int? = null, enabled: Boolean = true, bg: Color = LocalLook.current.accent.color, ink: Color = Color(0xFF0B0F05)) =
    Tap(onClick, modifier.fillMaxWidth(), enabled = enabled) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 60.dp).clip(rounded(30.dp)).background(if (enabled) bg else Night.PanelHigh).padding(horizontal = 18.dp, vertical = 12.dp),
            Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally), Alignment.CenterVertically,
        ) {
            val c = if (enabled) ink else Night.Muted
            if (icon != null) Ic(icon, null, 22.dp, c)
            val style = androidx.compose.material3.LocalTextStyle.current.merge(androidx.compose.ui.text.TextStyle(color = c, fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold, textAlign = androidx.compose.ui.text.style.TextAlign.Center))
            if (c.luminance() < 0.2f) InkText(text, style, 2) else Text(text, style = style, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }

/**
 * Dark words drawn as a picture of themselves. Some phones repaint dark writing light for their dark
 * mode even where the app asked them not to (a sheet over another app, on some phones), which leaves dark
 * words unreadable on a light button; pictures are left as they are. Read out and found as words.
 */
@Composable
private fun InkText(text: String, style: androidx.compose.ui.text.TextStyle, maxLines: Int) {
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    BoxWithConstraints(Modifier.semantics { this.text = androidx.compose.ui.text.AnnotatedString(text) }, contentAlignment = Alignment.Center) {
        val density = androidx.compose.ui.platform.LocalDensity.current
        val dir = androidx.compose.ui.platform.LocalLayoutDirection.current
        val wide = constraints.maxWidth
        val picture = remember(text, style, maxLines, wide, density, dir) {
            val laid = measurer.measure(text, style, TextOverflow.Ellipsis, maxLines = maxLines, constraints = androidx.compose.ui.unit.Constraints(maxWidth = wide), layoutDirection = dir, density = density)
            val img = androidx.compose.ui.graphics.ImageBitmap(laid.size.width.coerceAtLeast(1), laid.size.height.coerceAtLeast(1))
            androidx.compose.ui.graphics.drawscope.CanvasDrawScope().draw(density, dir, androidx.compose.ui.graphics.Canvas(img), Size(img.width.toFloat(), img.height.toFloat())) { drawText(laid) }
            img
        }
        androidx.compose.foundation.Image(picture, null)
    }
}

@Composable
fun QuietButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, @DrawableRes icon: Int? = null, ink: Color = Night.Ink) =
    MainButton(text, onClick, modifier, icon, bg = Night.Panel, ink = ink)

@Composable
fun SmallButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, ink: Color = LocalLook.current.accent.color, enabled: Boolean = true, bg: Color = Night.Panel) =
    Tap(onClick, modifier, enabled = enabled) {
        Text(text, Modifier.clip(rounded(24.dp)).background(bg).heightIn(min = 48.dp).padding(horizontal = 18.dp, vertical = 13.dp), if (enabled) ink else Night.Muted, fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold, maxLines = 2)
    }

/**
 * Every choice in view at once; the light slides to the one picked. It can be tapped, or slid with
 * a finger. [at] is where a pager is right now (1.4 = on the way from the second to the third), so
 * the light moves with the page instead of after it.
 */
@Composable
fun <T> SegBar(options: List<Pair<T, String>>, selected: T, onPick: (T) -> Unit, modifier: Modifier = Modifier, at: (() -> Float)? = null, /** Words keep their size: see [FlowingBar]. */ flowing: Boolean = false) {
    val index = options.indexOfFirst { it.first == selected }.coerceAtLeast(0)
    if (flowing) return FlowingBar(options, index, onPick, modifier, at)
    val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    val still = LocalLook.current.motion == Motion.STILL
    val haptic = LocalHapticFeedback.current
    val pick by rememberUpdatedState(onPick)
    val now by rememberUpdatedState(index)
    val own by animateFloatAsState(index.toFloat(), if (still) tween(0) else spring(dampingRatio = .81f, stiffness = Spring.StiffnessMediumLow), label = "seg")
    BoxWithConstraints(
        modifier.fillMaxWidth().height(56.dp).clip(rounded(28.dp)).background(Night.Panel).padding(4.dp).pointerInput(options, rtl) {
            detectHorizontalDragGestures { change, _ ->
                change.consume()
                val from = if (rtl) size.width - change.position.x else change.position.x
                val to = (from / (size.width / options.size)).toInt().coerceIn(0, options.lastIndex)
                if (to != now) { haptic.performHapticFeedback(HapticFeedbackType.SegmentTick); pick(options[to].first) }
            }
        },
    ) {
        val w = maxWidth / options.size
        // As large as the longest word still fits its share, measured: letters are not equally wide in every script. Too small to read, it takes two lines.
        val most = if (options.size > 3) 15.sp else 16.sp
        val (text, lines) = with(LocalDensity.current) {
            val room = (w - 10.dp).toPx()
            fun wide(of: (String) -> List<String>) = options.maxOf { o -> of(o.second).maxOf { measurer.measure(it, TextStyle(fontSize = most, fontWeight = FontWeight.SemiBold), maxLines = 1).size.width } }.coerceAtLeast(1)
            val one = room / wide { listOf(it) }
            // Someone who set large text sees it as large as fits, never smaller than others do.
            if (one * most.value >= 12.5f || options.none { ' ' in it.second }) (most.value * one.coerceAtMost(1f)).sp to 1
            else (most.value * (room / wide { it.split(' ') }).coerceAtMost(.86f)).sp to 2
        }
        Box(Modifier.width(w).fillMaxHeight().offset { androidx.compose.ui.unit.IntOffset(((at?.invoke() ?: own) * w.toPx()).toInt(), 0) }.clip(rounded(24.dp)).background(Night.Ink))
        Row {
            options.forEachIndexed { i, (v, label) ->
                val c by animateColorAsState(if (i == index) Color.Black else Night.Ink, tween(180), label = "segText")
                Box(Modifier.width(w).fillMaxHeight().selectable(i == index, remember { MutableInteractionSource() }, null, role = Role.Tab) { onPick(v) }, Alignment.Center) {
                    Text(label, color = c, fontSize = text, lineHeight = text * 1.25f, fontWeight = FontWeight.SemiBold, maxLines = lines, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                }
            }
        }
    }
}

private val GREY = ColorFilter.colorMatrix(ColorMatrix().apply {
    setToSaturation(0f)
    timesAssign(ColorMatrix().apply { setToScale(.36f, .36f, .36f, 1f) })
})

/**
 * A download's picture. With [fill] it is also its progress: grey above a moving surface, full
 * colour below, rising with real bytes. [models] are tried in order. While one is on its way
 * ([loading], or still arriving) light runs along the drawn streams; without any, they stay.
 */
@Composable
fun Picture(
    models: List<String>,
    seed: String,
    modifier: Modifier = Modifier,
    kind: LibraryItem.Kind = LibraryItem.Kind.VIDEO,
    fill: Float? = null,
    moving: Boolean = false,
    scale: ContentScale = ContentScale.Crop,
    label: String? = null,
    loading: Boolean = false,
) = Box(modifier.clipToBounds().background(if (scale == ContentScale.Fit) Color.Transparent else Night.Panel)) {
    if (fill == null || fill >= 1f) Art(models, seed, kind, null, scale, label, loading) else {
        val level by animateFloatAsState(fill.coerceIn(0f, 1f), tween(LocalLook.current.ms(700)), label = "fill")
        // It moves while something lands. When nothing comes the water stands still, before any words say so.
        var lands by remember { mutableStateOf(false) }
        LaunchedEffect(fill) { lands = true; kotlinx.coroutines.delay(1_600); lands = false }
        val t = rememberClock("wave", live = moving && lands)
        Art(models, seed, kind, GREY, scale, label, loading)
        Box(Modifier.matchParentSize().drawWithContent {
            val top = size.height * (1 - level)
            val amp = if (level <= 0f) 0f else 4.dp.toPx()
            val wave = Path().apply {
                moveTo(0f, size.height)
                var x = 0f
                while (x <= size.width + 8) { lineTo(x, top + sin(x / 34.dp.toPx() + t.value * 4.5f) * amp); x += 8 }
                lineTo(size.width, size.height)
                close()
            }
            clipPath(wave) { this@drawWithContent.drawContent() }
        }) { Art(models, seed, kind, null, scale, label, false) }
    }
}

@Composable
private fun BoxScope.Art(models: List<String>, seed: String, kind: LibraryItem.Kind, filter: ColorFilter?, scale: ContentScale, label: String?, loading: Boolean) {
    var n by remember(models) { mutableIntStateOf(0) }
    var shown by remember(models) { mutableStateOf(false) }
    val model = models.getOrNull(n)
    if (scale == ContentScale.Crop && !shown) Drawn(seed, kind, filter != null, loading || model != null)
    if (model == null && !loading && !label.isNullOrBlank()) BoxWithConstraints(Modifier.matchParentSize(), Alignment.Center) {
        Text(label, Modifier.offset(y = -maxHeight * .1f), if (filter != null) Night.Muted else Night.Ink, fontSize = (maxWidth.value / (label.length + 1.6f)).coerceAtMost(maxHeight.value * .36f).sp, fontWeight = FontWeight.Bold, maxLines = 1, letterSpacing = (-.02).em)
    }
    if (model != null) {
        val ms = LocalLook.current.ms(420)
        // It lands: fades up and settles from a touch larger.
        val a by animateFloatAsState(if (shown) 1f else 0f, tween(ms), label = "arrive")
        val ctx = LocalContext.current
        AsyncImage(
            remember(model) { ImageRequest.Builder(ctx).data(model).build() },
            contentDescription = null,
            modifier = Modifier.matchParentSize().graphicsLayer { alpha = a; val z = if (scale == ContentScale.Crop) 1.07f - .07f * a else 1f; scaleX = z; scaleY = z },
            contentScale = scale, colorFilter = filter, onSuccess = { shown = true }, onError = { shown = false; n++ },
        )
    }
}

/** What a thing without a picture looks like: a close-up of the streams, or bars for sound. */
@Composable
private fun BoxScope.Drawn(seed: String, kind: LibraryItem.Kind, grey: Boolean, busy: Boolean) {
    val h = seed.hashCode()
    val clock = if (busy) rememberClock("art", live = true) else null
    Canvas(Modifier.matchParentSize()) {
    fun tint(i: Int, k: Float) = Streams.hue(h, i).let { c -> rgb(Streams.mix(0x0A0D14, if (grey) Streams.GREY[c] else Streams.LAGOON[c], if (grey) k * .5f else k)) }
    drawRect(tint(3, .22f))
    if (kind == LibraryItem.Kind.SOUND) {
        val n = Streams.BARS
        val w = size.width / (n * 1.9f)
        repeat(n) { i ->
            val rest = Streams.bar(h, i)
            // Playing, or on its way: the bars breathe, each at its own pace.
            val k = if (clock == null) rest else (rest * (.72f + .42f * sin(clock.value * (3.1f + i % 4 * .8f) + i * 1.3f))).coerceIn(.08f, .86f)
            val x = size.width * (i + .95f) / (n + .9f)
            drawLine(tint((i + (h and 3)) % 4, .85f), Offset(x, size.height * (.46f - k / 2.4f)), Offset(x, size.height * (.46f + k / 2.4f)), w, StrokeCap.Round)
        }
    } else {
        // A close-up of the rings, off to one side, each thing from its own angle.
        val s = maxOf(size.width, size.height) / 64f * 1.75f
        val middle = Offset(size.width * (.16f + (h and 7) * .1f), size.height * (.14f + (h shr 3 and 7) * .09f))
        for (i in 0..3) ring(
            middle, ((Streams.R + Streams.offset(i)) * s).toFloat(), ((Streams.BAND - .5) * s).toFloat(), i, (clock?.value ?: 0f) + (h and 15) * .37f, if (clock != null) 0f else 1f,
            tint(i, .36f), tint(i, if (grey) 1.6f else .95f), tint(i, .62f),
        )
    }
}
}

/**
 * The bar for many choices: each word takes the room it needs and the rest is shared out, so no word is made smaller
 * to fit. When even that is too wide, the bar scrolls sideways and keeps the chosen one in view. The light still moves
 * with the page ([at]), growing or shrinking to the word it goes to.
 */
@Composable
private fun <T> FlowingBar(options: List<Pair<T, String>>, index: Int, onPick: (T) -> Unit, modifier: Modifier, at: (() -> Float)?) {
    val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    val still = LocalLook.current.motion == Motion.STILL
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val pick by rememberUpdatedState(onPick)
    val now by rememberUpdatedState(index)
    val own by animateFloatAsState(index.toFloat(), if (still) tween(0) else spring(dampingRatio = .81f, stiffness = Spring.StiffnessMediumLow), label = "seg")
    val letters = if (options.size > 3) 15.sp else 16.sp
    val words = options.map { o -> with(density) { measurer.measure(o.second, TextStyle(fontSize = letters, fontWeight = FontWeight.SemiBold), maxLines = 1).size.width.toDp() } }
    val scroll = androidx.compose.foundation.rememberScrollState()
    BoxWithConstraints(modifier.fillMaxWidth().height(56.dp).clip(rounded(28.dp)).background(Night.Panel).padding(4.dp)) {
        val room = 18.dp // around each word, inside its light
        val need = words.fold(0.dp) { a, w -> a + w + room }
        val fits = need <= maxWidth
        val spare = if (fits) (maxWidth - need) / options.size else 0.dp
        val widths = words.map { it + room + spare }
        val starts = widths.runningFold(0.dp) { a, w -> a + w }
        if (!fits) LaunchedEffect(index, maxWidth) {
            val middle = with(density) { (starts[index] + widths[index] / 2 - maxWidth / 2).roundToPx() }.coerceIn(0, scroll.maxValue)
            if (still) scroll.scrollTo(middle) else scroll.animateScrollTo(middle)
        }
        val light = Night.Ink
        Row(
            Modifier.then(if (fits) Modifier.pointerInput(options, rtl, widths) {
                detectHorizontalDragGestures { change, _ ->
                    change.consume()
                    val from = if (rtl) size.width - change.position.x else change.position.x
                    val to = starts.indexOfLast { it.toPx() <= from }.coerceIn(0, options.lastIndex)
                    if (to != now) { haptic.performHapticFeedback(HapticFeedbackType.SegmentTick); pick(options[to].first) }
                }
            } else Modifier.horizontalScroll(scroll)).width(starts.last()).fillMaxHeight().drawBehind {
                val p = (at?.invoke() ?: own).coerceIn(0f, options.lastIndex.toFloat())
                val a = p.toInt().coerceAtMost(options.lastIndex)
                val b = (a + 1).coerceAtMost(options.lastIndex)
                val f = p - a
                val x = (starts[a] + (starts[b] - starts[a]) * f).toPx()
                val w = (widths[a] + (widths[b] - widths[a]) * f).toPx()
                drawRoundRect(light, Offset(if (rtl) size.width - x - w else x, 0f), Size(w, size.height), androidx.compose.ui.geometry.CornerRadius(24.dp.toPx()))
            },
        ) {
            options.forEachIndexed { i, (v, label) ->
                val c by animateColorAsState(if (i == index) Color.Black else Night.Ink, tween(180), label = "segText")
                Box(Modifier.width(widths[i]).fillMaxHeight().selectable(i == index, remember { MutableInteractionSource() }, null, role = Role.Tab) { onPick(v) }, Alignment.Center) {
                    Text(label, color = c, fontSize = letters, lineHeight = letters * 1.25f, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
                }
            }
        }
        // Words run on past the edge: it fades there, so the bar reads as one that goes on.
        if (!fits) {
            fun fade(toEnd: Boolean) = Brush.horizontalGradient(if (toEnd != rtl) listOf(Color.Transparent, Night.Panel) else listOf(Night.Panel, Color.Transparent))
            if (scroll.canScrollForward) Box(Modifier.align(Alignment.CenterEnd).width(28.dp).fillMaxHeight().background(fade(true)))
            if (scroll.canScrollBackward) Box(Modifier.align(Alignment.CenterStart).width(28.dp).fillMaxHeight().background(fade(false)))
        }
    }
}

/** A stream's colour over the app's dark, [k] strong. */
internal fun streamTint(i: Int, k: Float) = rgb(Streams.mix(0x0A0D14, Streams.LAGOON[i], k))

/** Keeps words readable on any picture. */
@Composable
fun BoxScope.Shade(from: Float = .62f) = Box(Modifier.matchParentSize().background(
    Brush.verticalGradient(0f to Color.Transparent, (1 - from) to Color.Transparent, 1 - from * .42f to Color.Black.copy(alpha = .74f), 1f to Color.Black.copy(alpha = .92f)),
))

@Composable
fun Gap(h: Dp) = Spacer(Modifier.height(h))
