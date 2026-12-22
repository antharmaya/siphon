package com.antharmaya.siphon.ui.app

import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.shape.RoundedCornerShape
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

private val KINDS = listOf(null to "All", LibraryItem.Kind.VIDEO to "Video", LibraryItem.Kind.SOUND to "Sound", LibraryItem.Kind.PHOTO to "Photos", LibraryItem.Kind.FILE to "Files")

/**
 * Everything you kept, as pictures. Swipe sideways, or slide the bar, to go between kinds; pinch, or
 * use the two buttons, to see more or fewer at once. What is still on its way ([arriving]) comes first,
 * its picture filling up as the bytes land.
 */
@Composable
fun LibraryScreen(items: List<LibraryItem>?, prefs: SiphonPrefs, grid: LazyGridState, onBack: () -> Unit, onYours: () -> Unit, looking: Set<String> = emptySet(), arriving: List<UnifiedJob> = emptyList(), onJob: (UnifiedJob) -> Unit = {}, onOpen: (List<LibraryItem>, LibraryItem) -> Unit) {
    var cols by rememberSaveable { mutableIntStateOf(prefs.libraryColumns) }
    var query by rememberSaveable { mutableStateOf("") }
    var find by rememberSaveable { mutableStateOf(false) }
    val pager = rememberPagerState { KINDS.size }
    val scope = rememberCoroutineScope()
    val still = LocalLook.current.motion == Motion.STILL
    fun set(n: Int) { val v = n.coerceIn(2, 5); if (v != cols) { cols = v; prefs.libraryColumns = v } }
    Column(Modifier.fillMaxSize().background(Night.Bg).statusBarsPadding(), Arrangement.spacedBy(14.dp)) {
        val side = sideways()
        Row(Modifier.padding(20.dp, 12.dp, 20.dp, 0.dp).fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            RoundButton(R.drawable.ph_arrow_left, "Back", onBack)
            Box(Modifier.weight(1f).padding(start = 6.dp)) { if (side) Big("Everything you kept", 22.sp, maxLines = 1) }
            RoundButton(R.drawable.ph_magnifying_glass, "Search your library", { find = !find; query = "" })
            RoundButton(R.drawable.ph_minus, "Smaller pictures", { set(cols + 1) })
            RoundButton(R.drawable.ph_plus, "Bigger pictures", { set(cols - 1) })
        }
        if (!side) Big("Everything you kept", modifier = Modifier.padding(horizontal = 20.dp))
        AnimatedVisibility(find) { Field(query, { query = it }, "A title or a site", Modifier.padding(horizontal = 20.dp), focus = true) }
        SegBar(
            KINDS, KINDS[pager.targetPage].first,
            { k -> scope.launch { KINDS.indexOfFirst { it.first == k }.let { if (still) pager.scrollToPage(it) else pager.animateScrollToPage(it) } } },
            Modifier.padding(horizontal = 20.dp), at = { pager.currentPage + pager.currentPageOffsetFraction },
        )
        HorizontalPager(pager, Modifier.weight(1f), key = { it }) { p ->
            val kind = KINDS[p].first
            val shown = remember(items, query) { items.orEmpty().filter { (kind == null || it.kind == kind) && (query.isBlank() || it.title.contains(query.trim(), true) || it.source.orEmpty().contains(query.trim(), true)) } }
            val coming = remember(arriving, query) { arriving.filter { (kind == null || it.kind() == kind) && (query.isBlank() || it.displayTitle.contains(query.trim(), true) || it.url.contains(query.trim(), true)) } }
            if (items != null && shown.isEmpty() && coming.isEmpty()) Column(Modifier.fillMaxSize().padding(20.dp, 50.dp), Arrangement.spacedBy(20.dp), Alignment.CenterHorizontally) {
                StreamMark(MarkState.REST, 120.dp)
                Say(if (items.isEmpty()) "What you download shows up here, with its picture." else "Nothing like that here yet.", size = 17.sp)
            } else Wall(shown, coming, onJob, cols, ::set, if (p == 0) grid else rememberLazyGridState(), looking, travels = p == pager.currentPage) { onOpen(shown, it) }
        }
    }
}

@Composable
private fun Wall(shown: List<LibraryItem>, coming: List<UnifiedJob>, onJob: (UnifiedJob) -> Unit, cols: Int, set: (Int) -> Unit, grid: LazyGridState, looking: Set<String>, travels: Boolean, onOpen: (LibraryItem) -> Unit) {
    val days = remember(shown) { LocalDate.now().let { t -> shown.groupBy { HomeFeed.dayName(it.day, t) }.toList() } }
    val side = sideways()
    val room = with(LocalDensity.current) { 25.sp.toDp() } + 9.dp
    LazyVerticalGrid(
        GridCells.Fixed(if (side) cols * 2 else cols),
        Modifier.fillMaxSize().pointerInput(cols) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false)
                var z = 1f
                do {
                    val e = awaitPointerEvent(PointerEventPass.Initial)
                    if (e.changes.size > 1) { z *= e.calculateZoom(); e.changes.forEach { it.consume() } }
                } while (e.changes.any { it.pressed })
                if (z > 1.22f) set(cols - 1) else if (z < .82f) set(cols + 1)
            }
        },
        grid, PaddingValues(20.dp, 0.dp, 20.dp, 40.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (coming.isNotEmpty()) {
            item("coming", { GridItemSpan(maxLineSpan) }) { Section("On the way", Modifier.animateItem().padding(top = 2.dp, bottom = 4.dp)) }
            items(coming, { "job:${it.key}" }) { j ->
                val w = JobWords.of(j)
                Tap({ onJob(j) }, Modifier.animateItem(), j.displayTitle) {
                    Box(Modifier.fillMaxWidth().aspectRatio(1f).travels(j.pictureKey().takeIf { travels }).clip(rounded(if (cols > 3) 12.dp else 20.dp))) {
                        Picture(j.pictures(), j.id, Modifier.fillMaxSize(), j.kind(), w.progress ?: 0f, w.tone == Tone.LIVE, label = j.pictureLabel(), loading = j.url in looking)
                        Shade(.85f)
                        val percent = j.progress?.percent?.let { "${it.toInt()}%" }
                        if (cols < 5) Column(Modifier.align(Alignment.BottomStart).padding(10.dp)) {
                            Text(j.displayTitle, color = Night.Ink, fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = if (cols > 2) 1 else 2, overflow = TextOverflow.Ellipsis)
                            Text(if (cols > 2 && percent != null) (if (j.status == "paused") "Paused, $percent" else percent) else w.text, color = w.tone.color, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
        days.forEachIndexed { d, (day, list) ->
            item("day:$day", { GridItemSpan(maxLineSpan) }) { Section(day, Modifier.padding(top = if (d == 0 && coming.isEmpty()) 2.dp else 18.dp, bottom = 4.dp)) }
            items(list, { it.key }, { i -> GridItemSpan(if (d == 0 && i === list[0] && !side && cols in 3..4 && list.size > cols) 2 else 1) }) { i ->
                val wide = d == 0 && i === list[0] && !side && cols in 3..4 && list.size > cols
                Tap({ onOpen(i) }, Modifier.animateItem(), i.title) {
                    Box(Modifier.fillMaxWidth().aspectRatio(if (wide) 2.03f else 1f).travels("pic:${i.uri}".takeIf { travels }).clip(rounded(if (cols > 3) 12.dp else 20.dp))) {
                        Picture(i.pictures, i.name, Modifier.fillMaxSize(), i.kind, label = extension(i.name).takeIf { i.kind == LibraryItem.Kind.FILE }, loading = i.url != null && i.url in looking)
                        val note = i.durationMs?.let { LinkLooks.formatDuration(it / 1000.0) } ?: ""
                        if (i.kind == LibraryItem.Kind.FILE || i.kind == LibraryItem.Kind.SOUND) {
                            Shade(.9f)
                            if (cols < 5) Text(i.title, Modifier.align(Alignment.BottomStart).padding(9.dp, 9.dp, 9.dp, if (note.isEmpty()) 9.dp else room), Night.Ink, fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = if (cols > 2 && LocalDensity.current.fontScale > 1.25f) 1 else 2, overflow = TextOverflow.Ellipsis)
                        }
                        if (note.isNotEmpty() && cols < 5) Text(note, Modifier.align(Alignment.BottomEnd).padding(6.dp).clip(RoundedCornerShape(10.dp)).background(Color.Black.copy(alpha = .74f)).padding(horizontal = 8.dp, vertical = 2.dp), Night.Ink, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}
