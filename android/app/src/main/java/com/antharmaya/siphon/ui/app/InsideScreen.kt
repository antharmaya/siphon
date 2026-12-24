package com.antharmaya.siphon.ui.app

import com.antharmaya.siphon.model.row
import com.antharmaya.siphon.model.say
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.layout.size
import com.antharmaya.siphon.R
import com.antharmaya.siphon.data.LibraryItem
import com.antharmaya.siphon.model.InnerFile
import com.antharmaya.siphon.model.Inside
import com.antharmaya.siphon.model.Reins
import com.antharmaya.siphon.model.SiphonFormatters
import com.antharmaya.siphon.model.Turn
import com.antharmaya.siphon.ui.theme.LocalLook
import com.antharmaya.siphon.ui.theme.Night
import kotlinx.coroutines.launch

/**
 * A download, opened up: its files on a wall that fills as they arrive, the people it comes from, what can be steered,
 * and every number. Files are held and swept over to pick several, as in the library.
 */
@Composable
fun InsideScreen(title: String, inside: Inside, speed: String?, reins: Reins?, onBack: () -> Unit, first: InsidePart? = null, onPlay: (InnerFile) -> Unit = {}) {
    val parts = remember(inside.files.isNotEmpty(), inside.givers.isNotEmpty() || inside.lists.isNotEmpty(), inside.held != null && reins != null, inside.numbers.isNotEmpty()) { partsOf(inside, reins) }
    val pager = rememberPagerState(parts.indexOf(first).coerceAtLeast(0)) { parts.size }
    val scope = rememberCoroutineScope()
    var picked by remember { mutableStateOf(emptySet<Int>()) }
    BackHandler { if (picked.isNotEmpty()) picked = emptySet() else onBack() }
    Box(Modifier.fillMaxSize().background(Night.Bg)) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(20.dp, 12.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                RoundButton(if (picked.isEmpty()) R.drawable.ph_arrow_left else R.drawable.ph_x, if (picked.isEmpty()) say(R.string.back) else say(R.string.pick_none), { if (picked.isEmpty()) onBack() else picked = emptySet() })
                Column(Modifier.weight(1f)) {
                    Text(if (picked.isEmpty()) title else say(R.string.n_picked, picked.size), color = Night.Ink, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Say(if (picked.isEmpty()) listOfNotNull(speed, inside.says.ifBlank { null }).row() else SiphonFormatters.formatBytes(inside.files.filter { it.index in picked }.sumOf { it.size }), size = 14.5.sp, maxLines = 1)
                }
            }
            if (inside.map.isNotEmpty()) Box(Modifier.padding(horizontal = 20.dp)) { PieceMap(inside) }
            if (parts.size > 1) SegBar(parts.map { it to it.label }, parts[pager.currentPage.coerceIn(parts.indices)], { scope.launch { pager.animateScrollToPage(parts.indexOf(it)) } }, Modifier.padding(20.dp, 14.dp, 20.dp, 6.dp), at = { pager.currentPage + pager.currentPageOffsetFraction })
            HorizontalPager(pager, Modifier.weight(1f).fillMaxWidth(), userScrollEnabled = picked.isEmpty()) { p ->
                when (parts.getOrNull(p)) {
                    InsidePart.FILES -> Wall(inside.files, picked, { picked = it }, reins != null && inside.files.size > 1, onPlay)
                    null -> {}
                    else -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp, 10.dp, 20.dp, 40.dp).navigationBarsPadding()) {
                        when (parts[p]) { InsidePart.FROM -> From(inside); InsidePart.STEER -> Steer(inside.held!!, reins!!); else -> Numbers(inside) }
                    }
                }
            }
        }
        val calm = LocalLook.current.ms(200)
        AnimatedVisibility(picked.isNotEmpty() && reins != null, Modifier.align(Alignment.BottomCenter), fadeIn(tween(calm)) + slideInVertically(tween(calm)) { it / 2 }, fadeOut(tween(calm)) + slideOutVertically(tween(calm)) { it / 2 }) {
            Column(Modifier.fillMaxWidth().background(Brush.verticalGradient(0f to Color.Transparent, .3f to Night.Bg)).navigationBarsPadding().padding(20.dp, 34.dp, 20.dp, 14.dp)) {
                Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
                    fun all(t: Turn) { picked.forEach { reins?.turn(it, t) }; picked = emptySet() }
                    MainButton(say(R.string.turn_first), { all(Turn.FIRST) }, Modifier.weight(1f))
                    QuietButton(say(R.string.turn_in), { all(Turn.YES) }, Modifier.weight(1f))
                    QuietButton(say(R.string.turn_out), { all(Turn.NO) }, Modifier.weight(1.15f))
                }
            }
        }
    }
}

/** The parts of an inside that a screen can show. */
enum class InsidePart(private val word: Int) { FILES(R.string.files), FROM(R.string.inside_people), STEER(R.string.inside_steer), NUMBERS(R.string.inside_numbers); val label get() = say(word) }

internal fun partsOf(inside: Inside, reins: Reins?) = InsidePart.entries.filter {
    when (it) {
        InsidePart.FILES -> inside.files.isNotEmpty()
        InsidePart.FROM -> inside.givers.isNotEmpty() || inside.lists.isNotEmpty()
        InsidePart.STEER -> inside.held != null && reins != null
        InsidePart.NUMBERS -> inside.numbers.isNotEmpty()
    }
}

/** The files, each a tile that fills as it arrives, folder by folder. */
@Composable
private fun Wall(files: List<InnerFile>, picked: Set<Int>, onPick: (Set<Int>) -> Unit, canPick: Boolean, onPlay: (InnerFile) -> Unit) {
    val grid = rememberLazyGridState()
    val folders = remember(files.map { it.name }) { files.groupBy { it.name.substringBeforeLast('/', "") }.toList() }
    // The order is kept while the names stay; how far each file is comes fresh every time.
    val now = files.associateBy { it.index }
    val order = remember(folders) { folders.flatMap { (_, f) -> f.map { it.index } } }
    val cols = if (files.size == 1) 1 else if (sideways()) 5 else if (files.size > 60) 3 else 2
    LazyVerticalGrid(
        GridCells.Fixed(cols), Modifier.fillMaxSize().fadesUnder { grid.canScrollBackward }.then(if (canPick) Modifier.holdToPick(grid, order, picked, onPick) else Modifier), grid,
        PaddingValues(20.dp, 8.dp, 20.dp, if (picked.isEmpty()) 40.dp else 130.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        folders.forEach { (folder, inIt) ->
            if (folder.isNotEmpty()) item("folder:$folder", { GridItemSpan(maxLineSpan) }) { Section(folder.replace("/", ", "), Modifier.padding(top = 10.dp, bottom = 2.dp)) }
            items(inIt, { it.index }) { was ->
                val f = now[was.index] ?: was
                val on = f.index in picked
                Tap({ if (canPick) onPick(if (on) picked - f.index else picked + f.index) else if (f.path.isNotEmpty()) onPlay(f) }, slides().semantics { selected = on }, null) { FileTile(f, on, cols) { onPlay(f) } }
            }
        }
    }
}

/** How far one file is, in a word or two. */
private fun stands(f: InnerFile): String = when { f.turn == Turn.NO -> say(R.string.left_out); f.here >= 1f -> say(R.string.here); f.turn == Turn.FIRST -> say(R.string.first_at, (f.here * 100).toInt()); else -> "${(f.here * 100).toInt()}%" }

private fun face(kind: LibraryItem.Kind) = when (kind) { LibraryItem.Kind.VIDEO -> R.drawable.ph_play; LibraryItem.Kind.SOUND -> R.drawable.ph_music_note; LibraryItem.Kind.PHOTO -> R.drawable.ph_images_square; else -> R.drawable.ph_file }

/** Plays a file that is still arriving. Bright once its first and last parts are here; before that it plays too, after a wait. */
@Composable
private fun PlayNow(f: InnerFile, onPlay: () -> Unit, bg: Color) {
    val ready = f.ready || f.here >= 1f
    RoundButton(if (LibraryItem.kindOf("", f.name) == LibraryItem.Kind.SOUND) R.drawable.ph_music_note else R.drawable.ph_play, say(R.string.play) + ", " + f.name.substringAfterLast('/'), onPlay, bg = if (ready) Night.Ink else bg, tint = if (ready) Color.Black else Night.Muted)
}

/** One file of a download, in a line: what it is, how much of it is here, and a way to play it now. */
@Composable
internal fun FileRow(f: InnerFile, saved: Boolean = false, onPlay: () -> Unit) {
    val here by animateFloatAsState(if (f.turn == Turn.NO) 0f else f.here, tween(LocalLook.current.ms(700)), label = "here")
    val may = f.path.isNotEmpty()
    val plays = may && LibraryItem.kindOf("", f.name).let { it == LibraryItem.Kind.VIDEO || it == LibraryItem.Kind.SOUND }
    Tap({ if (may) onPlay() }, Modifier.fillMaxWidth(), enabled = may) {
        Row(Modifier.fillMaxWidth().clip(rounded(24.dp)).background(Night.Panel).drawBehind {
            val w = size.width * here.coerceIn(0f, 1f)
            if (!saved) drawRect(streamTint(2, .3f), Offset(if (layoutDirection == androidx.compose.ui.unit.LayoutDirection.Rtl) size.width - w else 0f, 0f), androidx.compose.ui.geometry.Size(w, size.height))
        }.padding(12.dp, 10.dp, 18.dp, 10.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
            if (plays) PlayNow(f, onPlay, Night.PanelHigh) else Box(Modifier.size(48.dp), Alignment.Center) { Ic(face(LibraryItem.kindOf("", f.name)), null, 22.dp, Night.Muted) }
            Column(Modifier.weight(1f)) {
                Text(f.name.substringAfterLast('/'), color = Night.Ink, fontSize = 16.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Say(listOfNotNull(SiphonFormatters.formatBytes(f.size), if (saved) null else stands(f)).row(), size = 14.sp, maxLines = 1)
            }
        }
    }
}

@Composable
private fun FileTile(f: InnerFile, on: Boolean, cols: Int, onPlay: () -> Unit) {
    val here by animateFloatAsState(if (f.turn == Turn.NO) 0f else f.here, tween(LocalLook.current.ms(700)), label = "here")
    val name = f.name.substringAfterLast('/')
    val kind = LibraryItem.kindOf("", name)
    val quiet = f.turn == Turn.NO
    val accent = LocalLook.current.accent.color
    Box(Modifier.fillMaxWidth().aspectRatio(when (cols) { 1 -> 2f; 2 -> 1.32f; else -> 1f }).clip(rounded(20.dp)).background(Night.Panel).then(if (on) Modifier.border(3.dp, accent, rounded(20.dp)) else Modifier)) {
        // The colour rises in the tile as the file arrives, like every picture in Siphon.
        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(here.coerceIn(0f, 1f)).background(Brush.verticalGradient(listOf(streamTint(1, .55f), streamTint(2, .5f), streamTint(3, .6f)))))
        Column(Modifier.fillMaxSize().padding(14.dp, 12.dp), Arrangement.SpaceBetween) {
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                if (f.path.isNotEmpty()) PlayNow(f, onPlay, Color.Black.copy(alpha = .5f)) else Ic(face(kind), null, 22.dp, if (quiet) Night.Muted else Night.Ink)
                Text(stands(f), color = if (quiet) Night.Muted else Night.Ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            }
            Column {
                Text(name, color = if (quiet) Night.Muted else Night.Ink, fontSize = if (cols > 2) 13.5.sp else 15.sp, lineHeight = 19.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(SiphonFormatters.formatBytes(f.size), color = if (quiet) Night.Muted else Night.Ink.copy(alpha = .78f), fontSize = 13.5.sp)
            }
        }
    }
}

/**
 * Hold a tile to pick it, keep going to pick all up to where the finger is; near an edge the wall moves on. [order]: the
 * keys of the tiles as they stand.
 */
@Composable
fun Modifier.holdToPick(grid: LazyGridState, order: List<Int>, picked: Set<Int>, onPick: (Set<Int>) -> Unit): Modifier {
    val haptic = LocalHapticFeedback.current
    val now by rememberUpdatedState(picked)
    val pick by rememberUpdatedState(onPick)
    var pull by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(pull != 0f) { while (pull != 0f) { grid.scrollBy(pull); withFrameNanos { } } }
    return pointerInput(order) {
        val place = order.withIndex().associate { it.value to it.index }
        val inset = Offset(20.dp.toPx(), 0f)
        val edge = 90.dp.toPx()
        fun at(o: Offset): Int? = grid.layoutInfo.visibleItemsInfo.firstOrNull { v -> o.x.toInt() in v.offset.x..(v.offset.x + v.size.width) && o.y.toInt() in v.offset.y..(v.offset.y + v.size.height) }?.key?.let { place[it] }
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
            pick(before + order[from])
            do {
                val e = awaitPointerEvent(PointerEventPass.Initial)
                e.changes.forEach { it.consume() }
                val o = e.changes[0].position
                pull = if (o.y < edge) (o.y - edge) / 7 else if (o.y > size.height - edge) (o.y - size.height + edge) / 7 else 0f
                val to = at(o - inset)
                if (to != null && to != last) {
                    last = to
                    haptic.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
                    pick(before + order.subList(minOf(from, to), maxOf(from, to) + 1))
                }
            } while (e.changes.any { it.pressed })
            pull = 0f
        }
    }
}
