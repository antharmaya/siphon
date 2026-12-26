package com.antharmaya.siphon.ui.app

import com.antharmaya.siphon.model.Mosaic
import androidx.compose.foundation.layout.BoxWithConstraints
import kotlin.math.roundToInt
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import com.antharmaya.siphon.model.say
import com.antharmaya.siphon.model.row
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import com.antharmaya.siphon.model.SiphonFormatters
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.antharmaya.siphon.R
import com.antharmaya.siphon.data.LibraryItem
import com.antharmaya.siphon.data.SiphonPrefs
import com.antharmaya.siphon.model.HomeFeed
import com.antharmaya.siphon.model.JobWords
import com.antharmaya.siphon.model.LinkLooks
import com.antharmaya.siphon.model.Tone
import com.antharmaya.siphon.model.UnifiedJob
import com.antharmaya.siphon.ui.engine.MarkState
import com.antharmaya.siphon.ui.engine.StreamMark
import com.antharmaya.siphon.ui.theme.LocalLook
import com.antharmaya.siphon.ui.theme.Motion
import com.antharmaya.siphon.ui.theme.Night
import java.time.LocalDate
import kotlinx.coroutines.launch

/** From one picture across to five. */
internal val COLUMNS = 1..5


/**
 * Everything you kept, as pictures. Swipe sideways, or slide the bar, to go between kinds; pinch, or
 * use the two buttons, to see more or fewer at once. What is still on its way ([arriving]) comes first,
 * its picture filling up as the bytes land. Things to read are lines with their first words ([excerpts]);
 * search also finds what is written inside them ([findWords]).
 */
@Composable
fun LibraryScreen(items: List<LibraryItem>?, prefs: SiphonPrefs, grid: LazyGridState, onBack: () -> Unit, onYours: () -> Unit, looking: Set<String> = emptySet(), arriving: List<UnifiedJob> = emptyList(), onJob: (UnifiedJob) -> Unit = {}, onHoldJob: (UnifiedJob) -> Unit = {}, onDo: (LibraryDeed, List<LibraryItem>) -> Unit = { _, _ -> }, pickedAtFirst: Set<String> = emptySet(), phone: PhoneSide? = null, offer: (@Composable () -> Unit)? = null, onNow: (com.antharmaya.siphon.Playback.Now) -> Unit = {}, /** For the folder below: what is being chosen here. */ mode: LibraryMode = LibraryMode.ALL, belowKey: String? = null, onBelow: () -> Unit = {}, onChosen: (LibraryItem) -> Unit = {}, makes: Boolean = false, onMade: (String) -> Unit = {}, heading: String? = null, excerpts: Map<String, String> = emptyMap(), findWords: suspend (String) -> Set<String> = { emptySet() }, /** The shelf it opens on; null for All. */ kindAtFirst: LibraryItem.Kind? = null, /** The shelf it was left on, to come back to. */ onShelf: (LibraryItem.Kind?) -> Unit = {}, onOpen: (List<LibraryItem>, LibraryItem) -> Unit) {
    val k = rememberKeyCarry()
    Box(Modifier.fillMaxSize()) {
        LibraryBody(items, prefs, grid, onBack, onYours, looking, arriving, onJob, onHoldJob, onDo, pickedAtFirst, phone, offer, onNow, mode, belowKey, { i, o -> k.move(i?.let { Carried(it.pictures, it.name, it.kind, com.antharmaya.siphon.data.Below.keyOf(it), com.antharmaya.siphon.data.Below.keyOf(it) == belowKey) }, o) }, { at -> k.release(at) }, onChosen, makes, heading, excerpts, findWords, kindAtFirst, onShelf, onOpen)
        KeyLock(k, onBelow, onMade)
    }
}

/** What the Library is for at the moment: everything, things to bring below, or the one picture that will be the key. */
/** ROOM: making room on a nearly full phone, largest first, with the copies kept twice already picked. */
enum class LibraryMode { ALL, BRING, KEY, ROOM }

@Composable
private fun LibraryBody(items: List<LibraryItem>?, prefs: SiphonPrefs, grid: LazyGridState, onBack: () -> Unit, onYours: () -> Unit, looking: Set<String>, arriving: List<UnifiedJob>, onJob: (UnifiedJob) -> Unit, onHoldJob: (UnifiedJob) -> Unit, onDo: (LibraryDeed, List<LibraryItem>) -> Unit, pickedAtFirst: Set<String>, phone: PhoneSide?, offer: (@Composable () -> Unit)?, onNow: (com.antharmaya.siphon.Playback.Now) -> Unit, mode: LibraryMode, belowKey: String?, onCarry: (LibraryItem?, Offset?) -> Unit, onKey: (Offset) -> Unit, onChosen: (LibraryItem) -> Unit, makes: Boolean, heading: String?, excerpts: Map<String, String>, findWords: suspend (String) -> Set<String>, kindAtFirst: LibraryItem.Kind?, onShelf: (LibraryItem.Kind?) -> Unit, onOpen: (List<LibraryItem>, LibraryItem) -> Unit) {
    val all = mode == LibraryMode.ALL
    @Suppress("NAME_SHADOWING") val items = if (mode == LibraryMode.BRING && belowKey != null) items?.filterNot { com.antharmaya.siphon.data.Below.keyOf(it) == belowKey } else items
    // Things come below from the phone as well as from Siphon: the same two halves, and the phone's folders.
    @Suppress("NAME_SHADOWING") val phone = phone.takeIf { all || mode == LibraryMode.BRING }
    @Suppress("NAME_SHADOWING") val offer = offer.takeIf { all }
    // Holding one starts picking; then each tap adds or takes away, and dragging picks a whole run.
    var picked by remember { mutableStateOf(pickedAtFirst) }
    var sure by remember { mutableStateOf(false) }
    // Copies are found after the screen opens: they join whatever is picked by then.
    LaunchedEffect(pickedAtFirst) { if (!pickedAtFirst.all { it in picked }) { picked = picked + pickedAtFirst; sure = false } }
    val room = mode == LibraryMode.ROOM
    val chosen = remember(items, picked) { items.orEmpty().filter { it.uri in picked } }
    val picking = chosen.isNotEmpty()
    fun pick(p: Set<String>) { picked = p; sure = false }
    BackHandler(picking) { pick(emptySet()) }
    var cols by rememberSaveable { mutableIntStateOf(prefs.libraryColumns) }
    var query by rememberSaveable { mutableStateOf("") }
    var find by rememberSaveable { mutableStateOf(false) }
    BackHandler(find && !picking) { find = false; query = "" } // the search closes before the screen does
    // What is written inside things is looked up beside the screen, once the typing pauses.
    var inside by remember { mutableStateOf(emptySet<String>()) }
    LaunchedEffect(query) { inside = if (query.isBlank()) emptySet() else { kotlinx.coroutines.delay(150); findWords(query.trim()) } }
    fun LibraryItem.found() = query.isBlank() || title.contains(query.trim(), true) || source.orEmpty().contains(query.trim(), true) || uri in inside
    // Only the kinds that are here, things still on their way included, so a song being fetched brings Sound with it.
    val shelves = remember(items, arriving) { shelvesFor(kindsIn(items.orEmpty(), arriving.map { it.kind() })) }
    val shelvesNow by rememberUpdatedState(shelves)
    var on by remember { mutableStateOf(kindAtFirst) }
    val pager = rememberPagerState(shelves.indexOf(kindAtFirst).coerceAtLeast(0)) { shelvesNow.size }
    // The shelf being looked at stays put when another kind comes or goes; if its own kind is gone, All.
    LaunchedEffect(shelves) {
        val at = shelves.indexOf(on)
        if (at < 0 && items != null) on = null
        val to = at.coerceAtLeast(0)
        if (pager.currentPage != to) pager.scrollToPage(to)
    }
    // Before the library has loaded there is only All, and the shelf it was left on mustn't be forgotten for it.
    val loaded by rememberUpdatedState(items != null)
    LaunchedEffect(pager) { androidx.compose.runtime.snapshotFlow { pager.settledPage }.collect { p -> if (loaded) shelvesNow.getOrNull(p).let { k -> on = k; onShelf(k) } } }
    val scope = rememberCoroutineScope()
    val still = LocalLook.current.motion == Motion.STILL
    fun set(n: Int) { val v = n.coerceIn(COLUMNS); if (v != cols) { cols = v; prefs.libraryColumns = v } }
    Column(Modifier.fillMaxSize().background(Night.Bg).statusBarsPadding(), Arrangement.spacedBy(14.dp)) {
        val side = sideways()
        Row(Modifier.padding(20.dp, 12.dp, 20.dp, 0.dp).fillMaxWidth().height(52.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            RoundButton(if (picking) R.drawable.ph_x else R.drawable.ph_arrow_left, if (picking) say(R.string.stop_picking) else say(R.string.back), { if (picking) pick(emptySet()) else onBack() })
            Box(Modifier.weight(1f).padding(start = 6.dp)) { if (side && phone != null && !picking) Halves(phone, 22.sp) else if (side) Big(if (picking) pickedLine(chosen) else heading ?: title(mode), 22.sp, maxLines = 1) }
            if (picking) {
                val kind = shelves.getOrNull(pager.currentPage)
                SmallButton(say(R.string.all), { pick(picked + items.orEmpty().filter { (kind == null || it.kind == kind) && it.found() }.map { it.uri }) }, ink = Night.Ink)
            } else RoundButton(R.drawable.ph_magnifying_glass, say(R.string.search_library), { find = !find; query = "" })
            RoundButton(R.drawable.ph_minus, say(R.string.smaller_pictures), { set(cols + 1) }, tint = if (cols < COLUMNS.last) Night.Ink else Night.Muted)
            RoundButton(R.drawable.ph_plus, say(R.string.bigger_pictures), { set(cols - 1) }, tint = if (cols > COLUMNS.first) Night.Ink else Night.Muted)
        }
        if (!side) if (phone != null && !picking) Halves(phone, 28.sp, Modifier.padding(horizontal = 20.dp)) else Big(if (picking) pickedLine(chosen) else heading ?: title(mode), modifier = Modifier.padding(horizontal = 20.dp))
        AnimatedVisibility(find) { Field(query, { query = it }, say(R.string.find_hint), Modifier.padding(horizontal = 20.dp), focus = true) }
        if (phone?.shown == true) { Box(Modifier.weight(1f)) { phone.folders(query, cols) }; return@Column }
        if (offer != null && !picking && !find) offer()
        if (room && !find) Say(say(if (pickedAtFirst.isEmpty()) R.string.room_under else R.string.room_under_twice), size = 14.5.sp, modifier = Modifier.padding(horizontal = 20.dp))
        AnimatedVisibility(shelves.size > 1) {
            SegBar(
                shelves.map { it to (it?.let(::shelfName) ?: say(R.string.all)) }, shelves.getOrNull(pager.targetPage),
                { k -> scope.launch { shelves.indexOf(k).coerceAtLeast(0).let { if (still) pager.scrollToPage(it) else pager.animateScrollToPage(it) } } },
                Modifier.padding(horizontal = 20.dp), at = { pager.currentPage + pager.currentPageOffsetFraction }, flowing = true,
            )
        }
        val g = LocalGone.current
        val goneHere = remember(items, g.marks) { items.orEmpty().filter { g.gone(it) != null }.distinctBy { it.key } }
        // Around this day a while ago: worked out once a day, so it stays the same until tomorrow.
        val today = remember { java.time.LocalDate.now() }
        val ago = remember(items, today) { items?.let { com.antharmaya.siphon.data.Ago.find(it, today) } }
        AnimatedVisibility(all && !picking && !find && shelves.getOrNull(pager.currentPage) == null && (goneHere.isNotEmpty() || ago != null)) {
            Row(Modifier.padding(horizontal = 20.dp), Arrangement.spacedBy(10.dp)) {
                val both = goneHere.isNotEmpty() && ago != null
                if (goneHere.isNotEmpty()) GoneShelf(goneHere, onOpen, Modifier.weight(1f), compact = both)
                if (ago != null) AgoShelf(ago, onOpen, Modifier.weight(1f), compact = both)
            }
        }
        // A film's subtitle files are part of the film; by themselves they are found under Files.
        val quiet = remember(items) { items.orEmpty().let { all -> all.filter { it.kind == LibraryItem.Kind.VIDEO }.takeIf { all.any(::isWords) }.orEmpty().flatMap { v -> beside(v, all) }.mapTo(HashSet()) { it.uri } } }
        Box(Modifier.weight(1f)) { LookAgain(all && !picking, { g.lookAll(items.orEmpty()) }) { HorizontalPager(pager, Modifier.fillMaxSize(), key = { shelvesNow.getOrNull(it)?.name ?: "all" }) { p ->
            val kind = shelvesNow.getOrNull(p)
            val shown = remember(items, query, inside) { items.orEmpty().distinctBy { it.key }.filter { (kind != null || query.isNotBlank() || it.uri !in quiet) && (kind == null || it.kind == kind) && it.found() }.let { l -> if (room) l.sortedByDescending { it.size ?: 0L } else l } }
            val coming = remember(arriving, query) { arriving.filter { (kind == null || it.kind() == kind) && (query.isBlank() || it.displayTitle.contains(query.trim(), true) || it.url.contains(query.trim(), true)) } }
            if (items != null && shown.isEmpty() && coming.isEmpty()) Column(Modifier.fillMaxSize().padding(20.dp, 50.dp), Arrangement.spacedBy(20.dp), Alignment.CenterHorizontally) {
                StreamMark(MarkState.REST, 120.dp)
                Say(if (items.isEmpty()) say(R.string.library_empty) else say(R.string.library_none), size = 17.sp)
            } else Wall(shown, coming, onJob, onHoldJob, cols, ::set, if (p == 0) grid else rememberLazyGridState(), looking, travels = p == pager.currentPage, picked = picked, onPick = ::pick, lockKey = belowKey.takeIf { all }, makes = makes && all, onCarry = onCarry, onKey = onKey, excerpts = excerpts, byDay = !room) { when (mode) { LibraryMode.ALL, LibraryMode.ROOM -> onOpen(shown, it); LibraryMode.KEY -> onChosen(it); LibraryMode.BRING -> pick(if (it.uri in picked) picked - it.uri else picked + it.uri) } }
        } }
            val now = com.antharmaya.siphon.Playback.now
            if (now != null && !picking && all) Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Transparent, Night.Bg.copy(alpha = .94f), Night.Bg))).navigationBarsPadding().padding(20.dp, 36.dp, 20.dp, 16.dp), Alignment.Center) { NowBar(now, { onNow(now) }, Modifier.widthIn(max = 520.dp)) }
            androidx.compose.animation.AnimatedVisibility(picking, Modifier.align(Alignment.BottomCenter), slideInVertically { it } + fadeIn(), slideOutVertically { it } + fadeOut()) {
                PickBar(chosen, sure, mode == LibraryMode.BRING) { d -> if (d == LibraryDeed.DELETE && !sure) sure = true else { onDo(d, chosen); pick(emptySet()) } }
            }
        }
    }
}

/** What can be done with what's picked. */
enum class LibraryDeed { SHARE, SEND, COPY_LINK, DELETE, BELOW }

private fun title(mode: LibraryMode) = when (mode) { LibraryMode.ALL -> say(R.string.everything_kept); LibraryMode.BRING -> say(R.string.below_bring); LibraryMode.KEY -> say(R.string.below_choose_line); LibraryMode.ROOM -> say(R.string.room_heading) }

internal fun pickedLine(chosen: List<LibraryItem>) = say(R.string.n_picked, chosen.size) + (chosen.sumOf { it.size ?: 0L }.takeIf { it > 0 }?.let { ", ${SiphonFormatters.formatBytes(it)}" } ?: "")

/** The bar that rises while picking. Deleting asks once more, in the same place. */
@Composable
internal fun PickBar(chosen: List<LibraryItem>, sure: Boolean, bringing: Boolean = false, onDo: (LibraryDeed) -> Unit) {
    val links = chosen.count { it.url != null }
    val deeds = if (bringing) listOf(Deed(R.drawable.ph_arrow_line_down, say(R.string.below_bring)) { onDo(LibraryDeed.BELOW) }) else listOfNotNull(
        Deed(R.drawable.ph_share_fat, say(R.string.share)) { onDo(LibraryDeed.SHARE) },
        Deed(R.drawable.ph_paper_plane_tilt, say(R.string.send)) { onDo(LibraryDeed.SEND) },
        if (links > 0) Deed(R.drawable.ph_copy, if (links == 1) say(R.string.copy_link) else say(R.string.copy_links)) { onDo(LibraryDeed.COPY_LINK) } else null,
        Deed(R.drawable.ph_trash, if (sure) say(R.string.delete_n, chosen.size) else say(R.string.delete), if (sure) Color.Black else Night.Ink) { onDo(LibraryDeed.DELETE) },
    )
    DeedBar(deeds, R.drawable.ph_trash.takeIf { sure })
}

/** A row of what can be done with what is picked, rising from the bottom. [asks]: the icon of the one that asks once more. */
@Composable
internal fun DeedBar(deeds: List<Deed>, asks: Int?, fade: Color = Night.Bg) {
    Box(Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Transparent, fade.copy(alpha = .94f), fade))).navigationBarsPadding().padding(20.dp, 36.dp, 20.dp, 16.dp), Alignment.Center) {
        Row(Modifier.widthIn(max = 520.dp).fillMaxWidth().clip(rounded(34.dp)).background(Night.PanelHigh).padding(6.dp), Arrangement.spacedBy(4.dp)) {
            deeds.forEach { d ->
                val hot = asks != null && d.icon == asks
                Tap(d.act, Modifier.weight(1f)) {
                    Column(Modifier.fillMaxWidth().clip(rounded(28.dp)).background(if (hot) Night.Bad else Color.Transparent).padding(vertical = 10.dp), Arrangement.spacedBy(4.dp), Alignment.CenterHorizontally) {
                        Ic(d.icon, null, 24.dp, if (hot) Color.Black else Night.Ink)
                        WordsLabel(d.name, d.tint)
                    }
                }
            }
        }
    }
}

/**
 * A short label under an icon, in any language: on two lines if it must, but only between words; a word too wide for
 * the space makes the letters smaller instead of being broken in two.
 */
@Composable
private fun WordsLabel(text: String, tint: Color) = androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
    val measure = androidx.compose.ui.text.rememberTextMeasurer()
    val room = constraints.maxWidth
    val words = remember(text) { text.split(' ').filter { it.isNotEmpty() } }
    val base = androidx.compose.material3.LocalTextStyle.current
    val size = remember(text, room, base) {
        generateSequence(14f) { it - .5f }.takeWhile { it >= 10f }.firstOrNull { sp ->
            words.all { w -> measure.measure(w, base.merge(androidx.compose.ui.text.TextStyle(fontSize = sp.sp, fontWeight = FontWeight.SemiBold)), softWrap = false, maxLines = 1).size.width <= room }
        } ?: 10f
    }
    Text(text, color = tint, fontSize = size.sp, lineHeight = (size + 2).sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
}

@Composable
internal fun Wall(shown: List<LibraryItem>, coming: List<UnifiedJob>, onJob: (UnifiedJob) -> Unit, onHoldJob: (UnifiedJob) -> Unit, cols: Int, set: (Int) -> Unit, grid: LazyGridState, looking: Set<String>, travels: Boolean, picked: Set<String>, onPick: (Set<String>) -> Unit, lockKey: String? = null, makes: Boolean = false, onCarry: (LibraryItem?, Offset?) -> Unit = { _, _ -> }, onKey: (Offset) -> Unit = {}, excerpts: Map<String, String> = emptyMap(), /** False: one run in the order given (largest first), without days. */ byDay: Boolean = true, /** Room left at the top for a header floating over the wall. */ top: androidx.compose.ui.unit.Dp = 0.dp, onOpen: (LibraryItem) -> Unit) {
    var origin by remember { mutableStateOf(Offset.Zero) }
    val picking = picked.isNotEmpty()
    val now by rememberUpdatedState(picked)
    val haptic = LocalHapticFeedback.current
    val squeeze = remember { Animatable(1f) }
    val scope = rememberCoroutineScope()
    val wide by rememberUpdatedState(cols)
    val resize by rememberUpdatedState(set)
    var pull by remember { mutableFloatStateOf(0f) } // near an edge while dragging, the wall moves along
    LaunchedEffect(pull != 0f) { while (pull != 0f) { grid.scrollBy(pull); withFrameNanos { } } }
    val side = sideways()
    val density = LocalDensity.current
    val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl
    BoxWithConstraints { val across = with(density) { (maxWidth - 40.dp).toPx() }; val gap = with(density) { 6.dp.toPx() }
    val key = listOf(shown, cols, across, byDay)
    // The first screens are there at once; the rest of a phone full of photos is worked out beside them.
    val lanes = if (side) cols * 2 else cols
    var whole by remember { mutableStateOf<Pair<Any, List<WallDay>>?>(null) }
    val first = remember(key) { wall(if (shown.size > 400) shown.subList(0, 400) else shown, across, gap, lanes, byDay) }
    if (shown.size > 400) LaunchedEffect(key) { whole = key to kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { wall(shown, across, gap, lanes, byDay) } }
    val days = whole?.takeIf { it.first == key }?.second ?: first
    val blocks by rememberUpdatedState(remember(days) { days.flatMap { d -> d.bands.mapIndexed { n, b -> "band:${d.name}:$n" to (d to b) } }.toMap() })
    val lines by rememberUpdatedState(remember(days) { days.flatMap { d -> d.reads.map { "read:${it.key}" to it } }.toMap() })
    // In the order they stand on the screen, pictures before the lines of each day, so that dragging picks what it passes.
    val seq = remember(days) { days.flatMap { it.items + it.reads } }
    LazyVerticalGrid(
        GridCells.Fixed(if (side) cols * 2 else cols),
        Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInRoot() }.fadesUnder { grid.canScrollBackward }.graphicsLayer { scaleX = squeeze.value; scaleY = squeeze.value }.pointerInput(Unit) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false)
                var z = 1f
                var used = false
                do {
                    val e = awaitPointerEvent(PointerEventPass.Initial)
                    if (e.changes.count { it.pressed } > 1) {
                        used = true
                        z *= e.calculateZoom()
                        // Each step is taken as soon as the fingers have earned it, and the next one starts from there.
                        val step = if (z > 1.3f) -1 else if (z < .77f) 1 else 0
                        if (step != 0) {
                            z = 1f
                            if (wide + step in COLUMNS) { haptic.performHapticFeedback(HapticFeedbackType.SegmentTick); resize(wide + step) }
                        }
                        scope.launch { squeeze.snapTo(1 + (z - 1) * .32f) }
                    }
                    if (used) e.changes.forEach { it.consume() }
                } while (e.changes.any { it.pressed })
                if (used) scope.launch { squeeze.animateTo(1f, spring(.8f, 500f)) }
            }
        }.pointerInput(seq) {
            val shown = seq
            val order = shown.mapIndexed { n, i -> i.key to n }.toMap()
            fun at(o: Offset): Int? {
                val v = grid.layoutInfo.visibleItemsInfo.firstOrNull { v -> o.x.toInt() in v.offset.x..(v.offset.x + v.size.width) && o.y.toInt() in v.offset.y..(v.offset.y + v.size.height) } ?: return null
                lines[v.key]?.let { return order[it.key] }
                val (d, b) = blocks[v.key] ?: return null
                val x = if (rtl) v.size.width - (o.x - v.offset.x) else o.x - v.offset.x
                val y = o.y - v.offset.y
                return b.tiles.firstOrNull { x in it.x..(it.x + it.w) && y in it.y..(it.y + it.h) }?.let { order[d.items[it.index].key] }
            }
            val inset = Offset(20.dp.toPx(), 0f)
            val edge = 90.dp.toPx()
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                val moved = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                    do { val e = awaitPointerEvent(PointerEventPass.Final) } while (e.changes.size == 1 && e.changes[0].let { it.pressed && (it.position - down.position).getDistance() < viewConfiguration.touchSlop })
                }
                if (moved != null) return@awaitEachGesture
                val from = at(down.position - inset) ?: return@awaitEachGesture
                val before = now
                var last = from
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                onPick(before + shown[from].uri)
                // The key, pulled upwards, is taken to its lock. While a key may be made, any picture taken right past the top
                // of the wall goes there too; short of that it is only picked, as always.
                val isKey = lockKey != null && com.antharmaya.siphon.data.Below.keyOf(shown[from]) == lockKey
                val mayCarry = isKey || (makes && shown[from].pictures.isNotEmpty())
                var carrying = false
                var lastY = 0f
                // From here the wall has the finger: the picture under it gets neither a tap nor a scroll.
                do {
                    val e = awaitPointerEvent(PointerEventPass.Initial)
                    e.changes.forEach { it.consume() }
                    val o = e.changes[0].position
                    lastY = o.y
                    if (mayCarry && !carrying && (if (isKey) down.position.y - o.y > 24.dp.toPx() else o.y < -48.dp.toPx())) { carrying = true; onPick(before) }
                    if (carrying) { pull = 0f; onCarry(shown[from], origin + o); continue }
                    pull = if (o.y < edge) (o.y - edge) / 7 else if (o.y > size.height - edge) (o.y - size.height + edge) / 7 else 0f
                    val to = at(o - inset)
                    if (to != null && to != last) {
                        last = to
                        haptic.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
                        onPick(before + shown.subList(minOf(from, to), maxOf(from, to) + 1).map { it.uri })
                    }
                } while (e.changes.any { it.pressed })
                pull = 0f
                if (carrying) onKey(origin + Offset(0f, lastY))
            }
        },
        grid, PaddingValues(20.dp, top, 20.dp, if (picking) 130.dp else 40.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (coming.isNotEmpty()) {
            item("coming", { GridItemSpan(maxLineSpan) }) { Section(say(R.string.on_the_way), slides().padding(top = 2.dp, bottom = 4.dp)) }
            items(coming, { "job:${it.key}" }) { j ->
                val w = JobWords.of(j)
                Tap({ onJob(j) }, slides(), j.displayTitle, onHold = { onHoldJob(j) }, holdLabel = say(R.string.what_you_can_do)) {
                    Box(Modifier.fillMaxWidth().aspectRatio(1f).travels(j.pictureKey().takeIf { travels }).clip(rounded(if (cols > 3) 12.dp else 20.dp))) {
                        Picture(j.pictures(), j.id, Modifier.fillMaxSize(), j.kind(), w.progress ?: 0f, w.tone == Tone.LIVE, label = j.pictureLabel(), loading = j.url in looking)
                        Shade(.85f)
                        val percent = j.progress?.percent?.let { "${it.toInt()}%" }
                        if (cols < 5) Column(Modifier.align(Alignment.BottomStart).padding(10.dp)) {
                            Text(j.displayTitle, color = Night.Ink, fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = if (cols > 2) 1 else 2, overflow = TextOverflow.Ellipsis)
                            Text(if (cols > 2 && percent != null) (if (j.status == "paused") say(R.string.paused_percent, percent) else percent) else w.text, color = w.tone.color, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
        days.forEachIndexed { d, day ->
            if (day.name.isNotEmpty()) item("day:${day.name}", { GridItemSpan(maxLineSpan) }) { Section(day.name, Modifier.padding(top = if (d == 0 && coming.isEmpty()) 2.dp else 18.dp, bottom = 4.dp)) }
            items(day.bands.size, { "band:${day.name}:$it" }, { GridItemSpan(maxLineSpan) }) { n ->
                val band = day.bands[n]
                androidx.compose.ui.layout.Layout({
                    band.tiles.forEach { t ->
                        val i = day.items[t.index]
                        androidx.compose.runtime.key(i.key) { Kept(i, i.uri in picked, picking, with(density) { minOf(t.w, t.h).toDp() }, looking, travels, !byDay, { onPick(picked + i.uri) }) { if (picking) onPick(if (i.uri in picked) picked - i.uri else picked + i.uri) else onOpen(i) } }
                    }
                }, Modifier.fillMaxWidth()) { tiles, room ->
                    val placed = tiles.mapIndexed { k, m -> band.tiles[k].let { m.measure(androidx.compose.ui.unit.Constraints.fixed(it.w.roundToInt().coerceAtLeast(1), it.h.roundToInt().coerceAtLeast(1))) } }
                    layout(room.maxWidth, band.height.roundToInt()) { placed.forEachIndexed { k, p -> p.placeRelative(band.tiles[k].x.roundToInt(), band.tiles[k].y.roundToInt()) } }
                }
            }
            items(day.reads, { "read:${it.key}" }, { GridItemSpan(maxLineSpan) }) { i ->
                ReadLine(i, excerpts[i.uri], i.uri in picked, picking, looking, { onPick(picked + i.uri) }) { if (picking) onPick(if (i.uri in picked) picked - i.uri else picked + i.uri) else onOpen(i) }
            }
        }
    } }
}

/** One day on the wall: its pictures, already cut into blocks, and below them its things to read, one to a line. */
internal class WallDay(val name: String, val items: List<LibraryItem>, val bands: List<Mosaic.Band>, val reads: List<LibraryItem> = emptyList())

/** What isn't a picture is square; a picture nobody has measured is taken for the usual one of its kind. */
private fun LibraryItem.stands(): Float = shape?.takeIf { kind == LibraryItem.Kind.PHOTO || kind == LibraryItem.Kind.VIDEO } ?: if (kind == LibraryItem.Kind.VIDEO) 16f / 9 else 1f

internal fun wall(shown: List<LibraryItem>, width: Float, gap: Float, across: Int, byDay: Boolean = true): List<WallDay> = (if (byDay) LocalDate.now().let { t -> shown.groupBy { HomeFeed.dayName(it.day, t) } } else mapOf("" to shown)).map { (day, l) ->
    val (reads, pictures) = l.partition { it.kind == LibraryItem.Kind.READ }
    WallDay(day, pictures, Mosaic.of(pictures.map { it.stands() }, width, gap, across), reads)
}

/** Where it came from and when: a note written on the phone has no address, so it says what it is. */
internal fun LibraryItem.shelfLine(): String = listOfNotNull(
    source ?: say(R.string.note).takeIf { name.substringAfterLast('.', "").lowercase() in setOf("md", "markdown", "txt") },
    java.time.format.DateTimeFormatter.ofLocalizedDate(java.time.format.FormatStyle.MEDIUM).withLocale(com.antharmaya.siphon.model.Words.locale).format(day),
).row()

/** Its name without the ending, which its small square already shows. */
internal fun LibraryItem.shelfTitle(): String = name.substringAfterLast('.', "").takeIf { it.isNotEmpty() && title.endsWith(".$it", true) }?.let { title.dropLast(it.length + 1).ifBlank { null } } ?: title

/** One thing to read, as a line: its name, where it came from and when, and its first words when it has any. */
@Composable
private fun ReadLine(i: LibraryItem, excerpt: String?, on: Boolean, picking: Boolean, looking: Set<String>, onHold: () -> Unit, onTap: () -> Unit) {
    val accent = LocalLook.current.accent.color
    val shape = rounded(24.dp)
    Tap(onTap, Modifier.fillMaxWidth().semantics { if (picking) selected = on; onLongClick(say(R.string.pick_several)) { onHold(); true } }, i.title) {
        Row(Modifier.fillMaxWidth().clip(shape).background(Night.Panel).then(if (on) Modifier.border(3.dp, accent, shape) else Modifier).padding(12.dp, 12.dp, 16.dp, 12.dp), Arrangement.spacedBy(14.dp)) {
            Box(Modifier.size(56.dp).clip(rounded(16.dp))) { Picture(i.pictures, i.name, Modifier.fillMaxSize(), i.kind, label = extension(i.name), loading = i.url != null && i.url in looking) }
            Column(Modifier.weight(1f).padding(top = 1.dp), Arrangement.spacedBy(2.dp)) {
                Text(i.shelfTitle(), color = Night.Ink, fontSize = 16.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Say(listOfNotNull(say(R.string.gone_title).takeIf { LocalGone.current.gone(i) != null }, i.shelfLine()).row(), size = 14.sp, maxLines = 1)
                if (!excerpt.isNullOrBlank()) Say(excerpt, Night.Ink.copy(alpha = .72f), 14.sp, modifier = Modifier.padding(top = 2.dp), maxLines = 2)
            }
            if (picking) Box(Modifier.align(Alignment.CenterVertically).size(26.dp).clip(CircleShape).background(if (on) accent else Color.Black.copy(alpha = .5f)).then(if (on) Modifier else Modifier.border(2.dp, Night.Ink.copy(alpha = .8f), CircleShape)), Alignment.Center) { if (on) Ic(R.drawable.ph_check_bold, null, 15.dp, Color.Black) }
        }
    }
}

/** One kept thing on the wall, in its own shape. [small]: its shorter side, which says how much fits on it. */
@Composable
private fun Kept(i: LibraryItem, on: Boolean, picking: Boolean, small: androidx.compose.ui.unit.Dp, looking: Set<String>, travels: Boolean, sized: Boolean, onHold: () -> Unit, onTap: () -> Unit) {
    val shrink by animateFloatAsState(if (on) .9f else 1f, label = "picked")
    val accent = LocalLook.current.accent.color
    val tight = small < 84.dp
    val shape = rounded(if (tight) 12.dp else 20.dp)
    val room = with(LocalDensity.current) { 25.sp.toDp() } + 9.dp
    Tap(onTap, Modifier.fillMaxSize().semantics { contentDescription = i.title + ", " + say(when (i.kind) { LibraryItem.Kind.VIDEO -> R.string.video; LibraryItem.Kind.SOUND -> R.string.sound; LibraryItem.Kind.PHOTO -> R.string.picture; else -> R.string.file }); if (picking) selected = on; onLongClick(say(R.string.pick_several)) { onHold(); true } }, i.title) {
        Box(Modifier.fillMaxSize().graphicsLayer { scaleX = shrink; scaleY = shrink }.travels("pic:${i.uri}".takeIf { travels && !picking }).clip(shape).then(if (on) Modifier.border(3.dp, accent, shape) else Modifier)) {
            Picture(i.pictures, i.name, Modifier.fillMaxSize(), i.kind, label = extension(i.name).takeIf { i.kind == LibraryItem.Kind.FILE }, loading = i.url != null && i.url in looking)
            // Largest first, each says how much it takes; otherwise how long it plays.
            val note = if (sized) i.size?.takeIf { it > 0 }?.let(SiphonFormatters::formatBytes).orEmpty() else i.durationMs?.let { LinkLooks.formatDuration(it / 1000.0) } ?: ""
            if (i.kind == LibraryItem.Kind.FILE || i.kind == LibraryItem.Kind.SOUND) {
                Shade(.9f)
                if (small >= 60.dp) Text(i.title, Modifier.align(Alignment.BottomStart).padding(9.dp, 9.dp, 9.dp, if (note.isEmpty()) 9.dp else room), Night.Ink, fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = if (small < 130.dp && LocalDensity.current.fontScale > 1.25f) 1 else 2, overflow = TextOverflow.Ellipsis)
            }
            if (note.isNotEmpty() && small >= 60.dp) Text(note, Modifier.align(Alignment.BottomEnd).padding(6.dp).clip(rounded(10.dp)).background(Color.Black.copy(alpha = .74f)).padding(horizontal = 8.dp, vertical = 2.dp), Night.Ink, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            if (small >= 60.dp && LocalGone.current.gone(i) != null) GoneTag(Modifier.align(Alignment.TopStart).padding(7.dp))
            if (picking) Box(Modifier.align(Alignment.TopEnd).padding(if (tight) 6.dp else 10.dp).size(if (tight) 20.dp else 26.dp).clip(CircleShape).background(if (on) accent else Color.Black.copy(alpha = .5f)).then(if (on) Modifier else Modifier.border(2.dp, Night.Ink.copy(alpha = .8f), CircleShape)), Alignment.Center) { if (on) Ic(R.drawable.ph_check_bold, null, if (tight) 12.dp else 15.dp, Color.Black) }
        }
    }
}
