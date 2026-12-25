package com.antharmaya.siphon.ui.app

import androidx.compose.foundation.layout.offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import com.antharmaya.siphon.model.say
import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.antharmaya.siphon.R
import com.antharmaya.siphon.data.LibraryItem
import com.antharmaya.siphon.engine.PagePeek
import com.antharmaya.siphon.model.GrabOptions
import com.antharmaya.siphon.model.LinkLook
import com.antharmaya.siphon.model.Quick
import com.antharmaya.siphon.model.SiphonFormatters
import com.antharmaya.siphon.ui.engine.MarkState
import com.antharmaya.siphon.ui.engine.StreamMark
import com.antharmaya.siphon.ui.engine.rememberStill
import com.antharmaya.siphon.ui.theme.LocalLook
import com.antharmaya.siphon.ui.theme.Night
import kotlin.math.roundToInt
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/**
 * Siphon over the app someone is in. A link is shared, this rises, one tap takes it, and the picture goes up into the
 * status bar, where its notification carries on. The button works from the first moment: what the link holds is
 * learned meanwhile, and a download needn't wait for that.
 */
@Composable
fun GetSheet(
    url: String,
    base: GrabOptions,
    onPeek: suspend (String) -> PagePeek.Peek?,
    onLook: suspend (String, String) -> LinkLook,
    onCancelLook: (String) -> Unit,
    /** Starts what the button says. False when it couldn't. */
    onGet: (Quick) -> Boolean,
    onApp: (LinkLook?) -> Unit,
    onGone: () -> Unit,
    /** Set in Settings: a shared link is taken at once, and only its going up is seen. */
    straight: Boolean = false,
    /** What is known already: a download that found its places meanwhile, or a picture in a test. */
    known: LinkLook? = null,
    /** This kind of link always leads to a choice, so nothing is promised before the places are there. */
    chooses: Boolean = false,
    /** False when there is nothing more to choose in the app than here. */
    more: Boolean = true,
    /** Picture and sound, where the places have both. A song's link stands for its sound. */
    filmAtFirst: Boolean = false,
    /** The folder below is set up: the picture, held and pulled down, takes the download straight there. */
    sinks: Boolean = false,
) {
    var sunk by remember { mutableFloatStateOf(0f) } // the picture pulled down, in pixels
    val sinking = remember { Animatable(0f) }
    val turn = remember { Animatable(0f) }
    var peek by remember { mutableStateOf<PagePeek.Peek?>(null) }
    var look by remember { mutableStateOf(known) }
    var audio by rememberSaveable { mutableStateOf(base.audioOnly) }
    LaunchedEffect(url) { if (known == null) peek = runCatching { onPeek(url) }.getOrNull() }
    LaunchedEffect(url) {
        if (known != null || straight) return@LaunchedEffect
        val id = "look-${System.nanoTime() % 1_000_000_000}"
        var done = false
        look = LinkLook.Looking
        try { look = onLook(url, id); done = true } finally { if (!done) onCancelLook(id) }
    }
    val facts = linkFacts(url, look, peek)
    // Of several things a link offers, the sheet says which one the tap takes.
    val line = (look as? LinkLook.Offer)?.takeIf { it.song == null }?.options?.firstOrNull()?.let { o -> listOfNotNull(o.name, o.line.takeIf { it.isNotBlank() }).joinToString("\n") } ?: facts.line
    val offer = look as? LinkLook.Offer
    // A song's places are the choice itself. Of a project or a page, the likeliest is on the button and the rest one tap away, in the same sheet.
    var all by rememberSaveable { mutableStateOf(false) }
    val rows = offer?.options?.takeIf { offer.song != null || (all && it.size > 1) }
    var film by rememberSaveable { mutableStateOf(filmAtFirst) }
    val awaits = chooses && (look == null || look == LinkLook.Looking)
    var keepAs by rememberSaveable { mutableStateOf(Quick.KEEP_PDF) }
    val quick = Quick.of(url, look, base.copy(title = facts.title, thumb = facts.picture), audio).let { q -> if (q.keeps) q.copy(options = q.options?.copy(formatSelector = com.antharmaya.siphon.model.Picks.keep(keepAs))) else q }

    val list = rememberScrollState()
    val still = rememberStill()
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val up = remember { Animatable(if (still) 1f else 0f) } // 0 below the edge, 1 in place
    val away = remember { Animatable(0f) } // the picture on its way to the status bar
    var going by remember { mutableStateOf(false) }
    var pulled by remember { mutableFloatStateOf(0f) }
    var tall by remember { mutableFloatStateOf(1200f) }
    var face by remember { mutableStateOf<Rect?>(null) }
    LaunchedEffect(Unit) { if (!straight) up.animateTo(1f, spring(.86f, 420f)) }

    fun leave(then: () -> Unit) { if (!going) { going = true; scope.launch { if (!still) up.animateTo(0f, tween(210, easing = FastOutSlowInEasing)); then() } } }
    fun get(quick: Quick) {
        if (going) return
        if (quick.inApp) return leave { onApp(look) }
        if (quick.options == null) return leave(onGone)
        haptic.performHapticFeedback(HapticFeedbackType.Confirm)
        if (quick.options.below) {
            if (!onGet(quick)) return
            going = true
            // Down instead of up: it sinks into the logo, the logo turns as it does wherever the key meets it, and no
            // notification follows.
            scope.launch {
                if (!still) {
                    sinking.animateTo(1f, tween(420, easing = FastOutSlowInEasing))
                    haptic.performHapticFeedback(HapticFeedbackType.Confirm)
                    turn.animateTo(1f, tween(620, easing = androidx.compose.animation.core.CubicBezierEasing(.2f, .7f, .2f, 1f)))
                    kotlinx.coroutines.delay(160)
                    up.animateTo(0f, tween(360, easing = FastOutSlowInEasing))
                }
                onGone()
            }
            return
        }
        if (!onGet(quick)) return
        going = true
        scope.launch {
            if (!still) coroutineScope {
                launch { up.animateTo(0f, tween(300, easing = FastOutSlowInEasing)) }
                launch { away.animateTo(1f, tween(480, easing = LinearEasing)) }
            }
            onGone()
        }
    }
    LaunchedEffect(straight) { if (straight) get(quick) }
    BackHandler { leave(onGone) }

    Box(Modifier.fillMaxSize()) {
        // The app underneath stays in sight; a touch outside gives it back.
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = up.value.coerceIn(0f, 1f) }.background(Color.Black.copy(alpha = .5f)).clickable(remember { MutableInteractionSource() }, null, onClickLabel = say(R.string.leave_it)) { leave(onGone) })
        Column(
            Modifier.align(Alignment.BottomCenter).widthIn(max = 520.dp).fillMaxWidth()
                .onSizeChanged { tall = it.height.toFloat() }
                .graphicsLayer { translationY = (1 - up.value) * tall + pulled }
                .draggable(rememberDraggableState { pulled = (pulled + it).coerceAtLeast(0f) }, Orientation.Vertical, onDragStopped = { v ->
                    if (pulled > tall * .3f || v > 1400) leave(onGone) else Animatable(pulled).animateTo(0f, spring(.86f, 420f)) { pulled = value }
                })
                .clip(rounded(32.dp).let { s -> androidx.compose.foundation.shape.RoundedCornerShape(topStart = s.topStart, topEnd = s.topEnd, bottomEnd = androidx.compose.foundation.shape.CornerSize(0.dp), bottomStart = androidx.compose.foundation.shape.CornerSize(0.dp)) })
                .background(Night.Panel).clickable(remember { MutableInteractionSource() }, null) {}
                .navigationBarsPadding().padding(20.dp, 22.dp, 20.dp, 16.dp)
                .semantics { paneTitle = "Siphon" },
            Arrangement.spacedBy(18.dp),
        ) {
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
                // The lock waits just below the picture and shows itself only while the picture is pulled down to it.
                val lockAt = with(LocalDensity.current) { 172.dp.toPx() }
                Box {
                    if (sinks) Box(Modifier.offset(14.dp, 186.dp).graphicsLayer {
                        val shows = if (sinking.value > 0f) 1f else (sunk / (lockAt * .55f)).coerceIn(0f, 1f)
                        alpha = shows; rotationZ = 90f * turn.value; val z = .7f + .3f * shows; scaleX = z; scaleY = z
                    }.clearAndSetSemantics {}) { StreamMark(MarkState.REST, 64.dp) }
                    Box(Modifier.onGloballyPositioned { if (!going) face = it.boundsInRoot() }
                        .then(if (sinks && rows == null && quick.options != null) Modifier.pointerInput(quick) {
                            detectDragGesturesAfterLongPress(onDragEnd = { if (sunk > lockAt * .55f) get(quick.copy(options = quick.options.copy(below = true))) else sunk = 0f }, onDragCancel = { sunk = 0f }) { ch, d -> ch.consume(); sunk = (sunk + d.y).coerceIn(0f, lockAt) }
                        } else Modifier)
                        .graphicsLayer { alpha = if (away.value > 0f) 0f else 1f - sinking.value * sinking.value; translationY = sunk + (lockAt - sunk) * sinking.value; val z = 1f - .75f * sinking.value; scaleX = z; scaleY = z }) { Face(facts, 92.dp) }
                }
                Column(Modifier.weight(1f)) {
                    Big(facts.title ?: SiphonFormatters.host(url), 20.sp, maxLines = 2)
                    Gap(4.dp)
                    Say(line, size = 15.sp, maxLines = if (offer?.song != null) 4 else 2, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                }
                if (offer?.song != null && more) RoundButton(R.drawable.ph_sliders_horizontal, say(R.string.more_choices), { leave { onApp(look) } }, bg = Night.PanelHigh)
            }
            if (awaits) Column(Modifier.fillMaxWidth().clearAndSetSemantics {}, Arrangement.spacedBy(10.dp)) { repeat(3) { Box(Modifier.fillMaxWidth().height(74.dp).graphicsLayer { alpha = 1f - it * .3f }.clip(rounded(24.dp)).background(Night.PanelHigh)) } }
            if (rows != null && offer?.song != null && rows.none { it.url == "best" }) SegBar(listOf(true to say(R.string.video), false to say(R.string.just_sound)), film, { film = it })
            if (rows != null) Column(
                Modifier.fillMaxWidth().heightIn(max = (LocalConfiguration.current.screenHeightDp * .5f).dp).fadesBelow({ list.canScrollForward }, Night.Panel).verticalScroll(list), Arrangement.spacedBy(10.dp),
            ) { rows.forEach { o -> TakeRow(o.name, o.line) {
                val q = Quick.of(url, offer.copy(options = listOf(o)), base.copy(title = facts.title, thumb = facts.picture), audio)
                get(if (offer.song == null) q else q.copy(options = q.options?.copy(audioOnly = !film, formatSelector = if (film) null else q.options.formatSelector, author = if (film) null else q.options.author)))
            } } }
            if (quick.clip) SegBar(listOf(false to say(R.string.video), true to say(R.string.just_sound)), audio, { audio = it })
            if (rows == null && !awaits) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                MainButton(quick.button, { get(quick) }, Modifier.weight(1f))
                if (quick.options != null && (!quick.keeps || (offer?.options?.size ?: 0) > 1)) RoundButton(R.drawable.ph_sliders_horizontal, say(R.string.more_choices), { if ((offer?.options?.size ?: 0) > 1) all = true else leave { onApp(look) } }, bg = Night.PanelHigh, size = 60.dp)
            }
            // A page and nothing else: kept as a PDF by the one tap above; Text or Picture one tap before it; the page itself below.
            if (quick.keeps && rows == null && !awaits) Column(Modifier.fillMaxWidth()) {
                KeepChoices(keepAs, { keepAs = it })
                SmallLink(say(R.string.open_page)) { leave { onApp(look) } }
            }
        }
        // The one thing that moves: the picture itself, up to where its notification is.
        val from = face
        if (away.value > 0f && from != null) {
            val dp = LocalDensity.current
            val t = away.value
            Box(
                Modifier.absoluteOffset { IntOffset(from.left.roundToInt(), from.top.roundToInt()) }.graphicsLayer {
                    val e = FastOutSlowInEasing.transform(t)
                    val size = with(dp) { 92.dp.toPx() }
                    // It leans out a little first, then goes straight up and grows small, as if drawn in.
                    translationX = (with(dp) { 26.dp.toPx() } - size / 2 - from.left) * e
                    translationY = (with(dp) { 14.dp.toPx() } - size / 2 - from.top) * t * t
                    val s = 1f - .82f * e
                    scaleX = s; scaleY = s
                    alpha = ((1f - t) / .14f).coerceIn(0f, 1f)
                }.clearAndSetSemantics {},
            ) { Face(facts, 92.dp) }
        }
    }
}

/** What it is, small: Siphon's mark while it looks, then the picture or the kind of file. */
@Composable
private fun Face(facts: LinkFacts, size: Dp) = Box(Modifier.size(size).clip(rounded(24.dp)).background(Night.PanelHigh), Alignment.Center) {
    val file = facts.title?.takeIf { facts.kind == LibraryItem.Kind.FILE && facts.picture == null && !facts.looking }?.let(::extension)
    Crossfade(facts.picture ?: file ?: if (facts.looking) "" else facts.kind.name, animationSpec = tween(LocalLook.current.ms(260)), label = "face") { what ->
        Box(Modifier.fillMaxSize(), Alignment.Center) {
            when {
                facts.picture != null && what == facts.picture -> Picture(listOf(what), what, Modifier.fillMaxSize(), facts.kind)
                file != null && what == file -> Big(file.uppercase(), 24.sp, maxLines = 1)
                what == "" -> StreamMark(MarkState.LOOKING, size * .56f)
                else -> StreamMark(MarkState.REST, size * .56f)
            }
        }
    }
}

/**
 * A file another app shared: what it is, and one button that keeps it. Where the folder below is set up, the picture held
 * and pulled down sinks into the same logo as a link's does, and the file goes straight there instead. [onKeep] is told
 * which, as the move starts; [onGone] when the sheet has gone.
 */
@Composable
fun FileSheet(facts: LinkFacts, sinks: Boolean, onKeep: (below: Boolean) -> Unit, onGone: () -> Unit) {
    var sunk by remember { mutableFloatStateOf(0f) }
    val sinking = remember { Animatable(0f) }
    val turn = remember { Animatable(0f) }
    val still = rememberStill()
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val up = remember { Animatable(if (still) 1f else 0f) }
    val away = remember { Animatable(0f) }
    var going by remember { mutableStateOf(false) }
    var tall by remember { mutableFloatStateOf(1200f) }
    LaunchedEffect(Unit) { up.animateTo(1f, spring(.86f, 420f)) }
    fun leave() { if (!going) { going = true; scope.launch { if (!still) up.animateTo(0f, tween(210, easing = FastOutSlowInEasing)); onGone() } } }
    fun keep(below: Boolean) {
        if (going) return
        going = true
        haptic.performHapticFeedback(HapticFeedbackType.Confirm)
        onKeep(below)
        scope.launch {
            if (!still) {
                if (below) {
                    sinking.animateTo(1f, tween(420, easing = FastOutSlowInEasing))
                    haptic.performHapticFeedback(HapticFeedbackType.Confirm)
                    turn.animateTo(1f, tween(620, easing = androidx.compose.animation.core.CubicBezierEasing(.2f, .7f, .2f, 1f)))
                    kotlinx.coroutines.delay(160)
                    up.animateTo(0f, tween(360, easing = FastOutSlowInEasing))
                } else coroutineScope {
                    launch { up.animateTo(0f, tween(300, easing = FastOutSlowInEasing)) }
                    launch { away.animateTo(1f, tween(480, easing = LinearEasing)) }
                }
            }
            onGone()
        }
    }
    BackHandler { leave() }
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = up.value.coerceIn(0f, 1f) }.background(Color.Black.copy(alpha = .5f)).clickable(remember { MutableInteractionSource() }, null, onClickLabel = say(R.string.leave_it)) { leave() })
        Column(
            Modifier.align(Alignment.BottomCenter).widthIn(max = 520.dp).fillMaxWidth()
                .onSizeChanged { tall = it.height.toFloat() }
                .graphicsLayer { translationY = (1 - up.value) * tall }
                .clip(rounded(32.dp).let { s -> androidx.compose.foundation.shape.RoundedCornerShape(topStart = s.topStart, topEnd = s.topEnd, bottomEnd = androidx.compose.foundation.shape.CornerSize(0.dp), bottomStart = androidx.compose.foundation.shape.CornerSize(0.dp)) })
                .background(Night.Panel).clickable(remember { MutableInteractionSource() }, null) {}
                .navigationBarsPadding().padding(20.dp, 22.dp, 20.dp, 16.dp)
                .semantics { paneTitle = "Siphon" },
            Arrangement.spacedBy(18.dp),
        ) {
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
                val lockAt = with(LocalDensity.current) { 172.dp.toPx() }
                Box {
                    if (sinks) Box(Modifier.offset(14.dp, 186.dp).graphicsLayer {
                        val shows = if (sinking.value > 0f) 1f else (sunk / (lockAt * .55f)).coerceIn(0f, 1f)
                        alpha = shows; rotationZ = 90f * turn.value; val z = .7f + .3f * shows; scaleX = z; scaleY = z
                    }.clearAndSetSemantics {}) { StreamMark(MarkState.REST, 64.dp) }
                    Box(Modifier.then(if (sinks) Modifier.pointerInput(Unit) {
                            detectDragGesturesAfterLongPress(onDragEnd = { if (sunk > lockAt * .55f) keep(true) else sunk = 0f }, onDragCancel = { sunk = 0f }) { ch, d -> ch.consume(); sunk = (sunk + d.y).coerceIn(0f, lockAt) }
                        } else Modifier)
                        .graphicsLayer { alpha = if (away.value > 0f) 1f - away.value else 1f - sinking.value * sinking.value; translationY = sunk + (lockAt - sunk) * sinking.value; val z = 1f - .75f * sinking.value; scaleX = z; scaleY = z }) { Face(facts, 92.dp) }
                }
                Column(Modifier.weight(1f)) {
                    Big(facts.title.orEmpty(), 20.sp, maxLines = 2)
                    Gap(4.dp)
                    Say(facts.line, size = 15.sp, maxLines = 2)
                }
            }
            MainButton(say(R.string.keep_it), { keep(false) })
        }
    }
}
