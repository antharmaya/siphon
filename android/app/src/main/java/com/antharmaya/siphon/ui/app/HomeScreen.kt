package com.antharmaya.siphon.ui.app

import com.antharmaya.siphon.model.say
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.antharmaya.siphon.R
import com.antharmaya.siphon.data.LibraryItem
import com.antharmaya.siphon.model.HomeFeed
import com.antharmaya.siphon.model.HomeItem
import com.antharmaya.siphon.model.JobOrigin
import com.antharmaya.siphon.model.JobWords
import com.antharmaya.siphon.model.detail
import com.antharmaya.siphon.model.SavedFileRef
import com.antharmaya.siphon.model.SiphonFormatters
import com.antharmaya.siphon.model.Tone
import com.antharmaya.siphon.model.UnifiedJob
import com.antharmaya.siphon.ui.engine.MarkState
import com.antharmaya.siphon.ui.engine.StreamMark
import com.antharmaya.siphon.ui.theme.LocalFrozenTime
import com.antharmaya.siphon.ui.theme.Beside
import com.antharmaya.siphon.ui.theme.Hand
import com.antharmaya.siphon.ui.theme.HomeStyle
import com.antharmaya.siphon.ui.theme.LocalLook
import com.antharmaya.siphon.ui.theme.Night
import kotlinx.coroutines.delay

/** The file a download is known by: a film before the subtitles and notes that came with it. Otherwise the first. */
fun UnifiedJob.lead(): SavedFileRef? {
    fun kind(f: SavedFileRef) = LibraryItem.kindOf(f.mimeType, f.name)
    val first = savedFiles.firstOrNull()?.takeIf { kind(it) == LibraryItem.Kind.FILE || isBox() } ?: return savedFiles.firstOrNull()
    return listOf(LibraryItem.Kind.VIDEO, LibraryItem.Kind.SOUND, LibraryItem.Kind.PHOTO).firstNotNullOfOrNull { k -> savedFiles.filter { kind(it) == k }.maxByOrNull { it.sizeBytes ?: 0 } } ?: first
}

/** Several files that belong together but aren't one set of pictures: a film with its subtitles, a program with its notes. */
fun UnifiedJob.isBox(): Boolean = savedFiles.size > 1 && (url.startsWith("magnet:", true) || savedFiles.any { LibraryItem.kindOf(it.mimeType, it.name) == LibraryItem.Kind.FILE })

/** A job's pictures, best first: a photo is itself; a video leads with the one its site chose. */
fun UnifiedJob.pictures(): List<String> {
    val f = lead()
    val own = f?.uri?.let { when (LibraryItem.kindOf(f.mimeType, f.name)) { LibraryItem.Kind.VIDEO, LibraryItem.Kind.PHOTO -> it; LibraryItem.Kind.SOUND -> com.antharmaya.siphon.data.CoverInside.of(it); else -> null } }
    return if (f != null && LibraryItem.kindOf(f.mimeType, f.name) == LibraryItem.Kind.PHOTO) listOfNotNull(own, thumb) else listOfNotNull(thumb, own)
}

fun UnifiedJob.kind(): LibraryItem.Kind = lead()?.let { LibraryItem.kindOf(it.mimeType, it.name) }
    ?: if (audioOnly) LibraryItem.Kind.SOUND else if (pieces != null) LibraryItem.Kind.PHOTO else LibraryItem.Kind.VIDEO

/** "PDF", "APK": what a file without a picture shows instead. */
fun UnifiedJob.pictureLabel(): String? = (lead()?.name ?: title)?.takeIf { kind() == LibraryItem.Kind.FILE }?.let(::extension)

fun extension(name: String): String? = name.substringAfterLast('.', "").uppercase().takeIf { it.length in 1..5 }

/** One key per picture, shared by Home, the job, the library and the viewer. */
fun UnifiedJob.pictureKey(): String = if (status == "done" && savedFiles.isNotEmpty()) "pic:${lead()!!.uri}" else "pic:job:$id"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    feed: HomeFeed,
    moment: MarkState?,
    connectionDot: Color?,
    canRefresh: Boolean,
    grid: LazyGridState,
    /** 0..1 while the opening plays and Home rises under it; null once it is over. */
    rising: Float?,
    /** Where the header's mark really is (centre and size, pixels): the opening lands exactly on it. */
    onMark: (Offset, Float) -> Unit = { _, _ -> },
    onPaste: () -> Unit,
    onLibrary: () -> Unit,
    onConnections: () -> Unit,
    onYours: () -> Unit,
    onOpen: (HomeItem) -> Unit,
    looking: Set<String> = emptySet(),
    onBrowser: () -> Unit = {},
    onHold: (HomeItem) -> Unit = {},
    pasteLabel: String = say(R.string.paste_link),
    /** False inside the preview in Settings: no room is kept for the phone's own bars. */
    bars: Boolean = true,
    /** The song that goes on, brought back to its own screen. */
    onNow: (com.antharmaya.siphon.Playback.Now) -> Unit = {},
    /** The picture that opens the folder below, and what opens it. */
    belowKey: String? = null,
    onBelow: () -> Unit = {},
    /** Any picture may be made the key: there is none yet, or the phone's own lock guards the making. */
    makes: Boolean = false,
    onMade: (String) -> Unit = {},
    onRefresh: () -> Unit,
) {
    val keyCarry = rememberKeyCarry()
    // A download that may go to the lock: the key, found by name and size as the Library finds it, or any picture while one may be made.
    fun key(i: HomeItem): Carried? {
        val j = (i as? HomeItem.One)?.job ?: return null
        val ids = j.savedFiles.map { "${it.name}|${it.sizeBytes ?: 0}" }.ifEmpty { return null }
        val isKey = belowKey != null && belowKey in ids
        val pictures = j.pictures()
        if (!isKey && (!makes || pictures.isEmpty())) return null
        return Carried(pictures, j.id, j.kind(), if (isKey) belowKey!! else ids.first(), isKey)
    }
    val now = if (bars) com.antharmaya.siphon.Playback.now else null
    var refreshing by remember { mutableStateOf(false) }
    val pull = rememberPullToRefreshState()
    val look = LocalLook.current
    val pictures = look.pictures
    val tight = look.home == HomeStyle.GRID
    LaunchedEffect(refreshing) { if (refreshing) { onRefresh(); delay(1300); refreshing = false } }
    val top = if (bars) WindowInsets.statusBars.asPaddingValues().calculateTopPadding() else 0.dp
    val bottom = if (bars) WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() else 0.dp

    Box(Modifier.fillMaxSize().background(Night.Bg).graphicsLayer { rising?.let { alpha = (it * 1.6f).coerceAtMost(1f) } }) {
        val body = @Composable {
            // Everything below the header rises into place; the header stays, so the mark has a fixed spot to land on.
            val lift = Modifier.graphicsLayer { translationY = (rising?.let { (1 - it) * 54.dp.toPx() } ?: 0f) + 40.dp.toPx() * pull.distanceFraction.coerceIn(0f, 1.4f) }
            val side = sideways()
            val half = if (side) 2 else 0 // sideways, what takes a whole row upright takes half of one
            LazyVerticalGrid(
                GridCells.Fixed((if (side) 4 else 2) + if (tight) 1 else 0), Modifier.fillMaxSize(), grid,
                contentPadding = PaddingValues(20.dp, top + 12.dp, 20.dp, bottom + if (now != null) 198.dp else 124.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val wide: (androidx.compose.foundation.lazy.grid.LazyGridItemSpanScope.() -> GridItemSpan) = { GridItemSpan(maxLineSpan) }
                item("top", wide) { Header(onLibrary.takeIf { look.beside == Beside.BROWSER }, feed, moment, { pull.distanceFraction }, refreshing, connectionDot, rising == null, onMark, onConnections, onYours) }
                if (feed.isEmpty) item("empty", wide) { Box(lift) { Empty(onConnections) } } else {
                    item("headline", wide) { Big(feed.headline, modifier = lift.padding(top = 2.dp, bottom = 6.dp)) }
                    items(feed.moving, { it.key }, { GridItemSpan(if (tight) 1 else maxLineSpan - half) }) { i -> Box(slides().then(lift)) { if (tight) SmallCard(i, false, i.jobs.any { it.url in looking }, { onHold(i) }) { onOpen(i) } else if (pictures && i.live) WideCard(i, i.jobs.any { it.url in looking }, { onHold(i) }) { onOpen(i) } else Box(Modifier.carriesKey(keyCarry, key(i)) { onHold(i) }) { ListRow(i, i.jobs.any { it.url in looking }, if (key(i) != null) null else ({ onHold(i) })) { onOpen(i) } } } }
                    items(feed.needs, { it.key }, { GridItemSpan(maxLineSpan - half) }) { i -> Box(slides().then(lift)) { NeedsCard(i, { onHold(i) }) { onOpen(i) } } }
                    feed.days.forEach { (day, list) ->
                        item("day:$day", wide) { Section(day, slides().then(lift).padding(top = 14.dp, bottom = 2.dp)) }
                        if (pictures) items(list, { it.key }, { GridItemSpan(if (list.size == 1 && !tight) maxLineSpan - half else 1) }) { i -> Box(slides().then(lift)) { Box(Modifier.carriesKey(keyCarry, key(i)) { onHold(i) }) { SmallCard(i, list.size == 1 && !tight, i.jobs.any { it.url in looking }, if (key(i) != null) null else ({ onHold(i) })) { onOpen(i) } } } }
                        else items(list, { it.key }, { GridItemSpan(maxLineSpan - half) }) { i -> Box(slides().then(lift)) { Box(Modifier.carriesKey(keyCarry, key(i)) { onHold(i) }) { ListRow(i, i.jobs.any { it.url in looking }, if (key(i) != null) null else ({ onHold(i) })) { onOpen(i) } } } }
                    }
                }
            }
        }
        if (canRefresh) PullToRefreshBox(
            refreshing, { refreshing = true }, Modifier.fillMaxSize(), pull,
            indicator = {}, // the header's own logo is the indicator
        ) { body() } else body()

        KeyLock(keyCarry, onBelow, onMade)
        Box(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Night.Bg.copy(alpha = .92f), Night.Bg)))
                .then(if (bars) Modifier.navigationBarsPadding() else Modifier).padding(start = 20.dp, end = 20.dp, top = 44.dp, bottom = 18.dp),
            Alignment.Center,
        ) { Column(Modifier.widthIn(max = 520.dp), Arrangement.spacedBy(10.dp)) { now?.let { NowBar(it, { onNow(it) }) }; Row(Modifier, Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            val beside = @Composable {
                val lib = look.beside == Beside.LIBRARY
                Tap(if (lib) onLibrary else onBrowser, label = say(if (lib) R.string.library else R.string.browser)) {
                    Column(Modifier.height(64.dp).widthIn(min = 64.dp, max = 92.dp).clip(rounded(32.dp)).background(Night.PanelHigh).padding(horizontal = 9.dp), Arrangement.Center, Alignment.CenterHorizontally) {
                        Ic(if (lib) R.drawable.ph_images_square else R.drawable.ph_globe_simple, null, 26.dp)
                        Text(say(if (lib) R.string.library else R.string.browser), color = Night.Ink, fontSize = 12.sp, lineHeight = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            if (look.hand == Hand.LEFT) beside()
            Tap(onPaste, Modifier.weight(1f), pasteLabel) {
                Row(Modifier.fillMaxWidth().height(64.dp).clip(rounded(32.dp)).background(LocalLook.current.accent.color).padding(start = 24.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(pasteLabel, Modifier.weight(1f).padding(end = 6.dp), Color(0xFF0B0F05), autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(14.sp, 18.sp, .5.sp), fontSize = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Box(Modifier.size(48.dp).clip(rounded(24.dp)).background(Color(0xFF0B0F05)), Alignment.Center) { Ic(R.drawable.ph_clipboard_text, null, 24.dp, LocalLook.current.accent.color) }
                }
            }
            if (look.hand == Hand.RIGHT) beside()
        } } }
    }
}

@Composable
private fun Header(library: (() -> Unit)?, feed: HomeFeed, moment: MarkState?, pulled: () -> Float, refreshing: Boolean, dot: Color?, showMark: Boolean, onMark: (Offset, Float) -> Unit, onConnections: () -> Unit, onYours: () -> Unit) =
    Row(Modifier.fillMaxWidth().height(52.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        Box(Modifier.size(50.dp).onGloballyPositioned { c -> onMark(c.positionInRoot() + Offset(c.size.width / 2f, c.size.height / 2f), c.size.width.toFloat()) }) {
            if (showMark) {
                val e = remember(feed) { feed.engine() }
                val each = feed.moving.flatMap { it.jobs }.filter { it.status == "active" }.take(4).map { ((it.progress?.percent ?: 0.0) / 100).toFloat() }
                // It lands whole, then settles to what is really going on.
                val goal = e.progress ?: 0f
                val eased = remember { Animatable(1f) }
                val ms = LocalLook.current.ms(700)
                LaunchedEffect(goal) { eased.animateTo(goal, tween(ms)) }
                // Pulling down draws the streams out of the logo; it looks while they are out, and they run home when it's done.
                val f = pulled().coerceIn(0f, 1f)
                val idle = moment == null && e.mark == MarkState.REST
                val haptic = LocalHapticFeedback.current
                LaunchedEffect(f >= 1f) { if (f >= 1f && !refreshing) haptic.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate) }
                StreamMark(
                    if (refreshing && f > .9f) MarkState.CONTACTING else if (f > 0f && idle) MarkState.PULLED else moment ?: e.mark, 50.dp,
                    Modifier.graphicsLayer { val g = 1 + .16f * pulled().coerceIn(0f, 1.2f); scaleX = g; scaleY = g; transformOrigin = TransformOrigin(0f, .5f) },
                    progress = if (f > 0f && idle) f else if (LocalFrozenTime.current != null) goal else eased.value, perStream = each, label = "Siphon",
                )
            }
        }
        Box(Modifier.weight(1f))
        // The place people come back to says its name; a picture alone was not found.
        if (library != null) Tap(library, Modifier.weight(1f, fill = false)) {
            Row(Modifier.height(48.dp).clip(rounded(24.dp)).background(Night.Panel).padding(horizontal = 14.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Ic(R.drawable.ph_images_square, null, 24.dp); Text(say(R.string.library), color = Night.Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        RoundButton(R.drawable.ph_plugs_connected, say(R.string.connections), onConnections, dot = dot)
        RoundButton(R.drawable.ph_gear_six, say(R.string.settings), onYours)
    }

@Composable
private fun Empty(onConnections: () -> Unit) = Column(Modifier.fillMaxWidth().padding(top = 36.dp), horizontalAlignment = Alignment.CenterHorizontally) {
    StreamMark(MarkState.REST, 236.dp)
    Gap(44.dp)
    Big(say(R.string.home_empty), 36.sp, Modifier.fillMaxWidth())
    Gap(12.dp)
    Say(say(R.string.home_empty_line), size = 18.sp, modifier = Modifier.fillMaxWidth())
    Gap(22.dp)
    Box(Modifier.fillMaxWidth()) { SmallButton(say(R.string.add_machine_long), onConnections, ink = Night.Ink) }
}

/** What can be done with one download, held down on Home. */
fun deeds(i: HomeItem, open: () -> Unit, share: (List<UnifiedJob>) -> Unit, copy: (String) -> Unit, again: (UnifiedJob) -> Unit, pause: (UnifiedJob) -> Unit, resume: (UnifiedJob) -> Unit, retry: (UnifiedJob) -> Unit, remove: (List<UnifiedJob>) -> Unit, send: (List<UnifiedJob>) -> Unit = {}): List<Deed> {
    val live = i.jobs.filter { it.status == "active" || it.status == "pending" }
    val paused = i.jobs.filter { it.status == "paused" }
    val failed = i.jobs.filter { it.status == "error" }
    val here = i.jobs.filter { it.savedFiles.isNotEmpty() }
    val one = i.jobs.singleOrNull()
    return listOfNotNull(
        Deed(R.drawable.ph_arrow_square_out, say(R.string.open), act = open),
        if (live.isNotEmpty()) Deed(R.drawable.ph_pause, if (live.size == 1) say(R.string.pause) else say(R.string.pause_all_n, live.size)) { live.sortedBy { it.status != "pending" }.forEach(pause) } else null,
        if (paused.isNotEmpty()) Deed(R.drawable.ph_play, if (paused.size == 1) say(R.string.carry_on) else say(R.string.carry_on_n, paused.size)) { paused.forEach(resume) } else null,
        if (failed.isNotEmpty()) Deed(R.drawable.ph_arrow_clockwise, if (failed.size == 1) say(R.string.try_again) else say(R.string.try_n_again, failed.size)) { failed.forEach(retry) } else null,
        if (here.isNotEmpty()) Deed(R.drawable.ph_share_fat, say(R.string.share)) { share(here) } else null,
        if (here.isNotEmpty()) Deed(R.drawable.ph_paper_plane_tilt, say(R.string.send_to_place)) { send(here) } else null,
        one?.takeIf { it.url.startsWith("http") || it.url.startsWith("magnet") }?.let { j -> Deed(R.drawable.ph_copy, say(R.string.copy_its_link)) { copy(j.url) } },
        one?.takeIf { it.status == "done" && it.sendingTo == null }?.let { j -> Deed(R.drawable.ph_arrow_counter_clockwise, say(R.string.get_another_way)) { again(j) } },
        Deed(R.drawable.ph_x, if (i.jobs.any { it.status in HomeItem.OPEN }) say(R.string.stop_remove) else say(R.string.remove_from_list), Night.Bad) { remove(i.jobs) },
    )
}

@Composable
private fun words(i: HomeItem): JobWords = remember(i) { if (i is HomeItem.Many) i.words else JobWords.of(i.jobs[0]) }

private fun title(i: HomeItem) = if (i is HomeItem.Many) i.title else i.jobs[0].displayTitle
private fun lead(i: HomeItem): UnifiedJob = i.jobs.firstOrNull { it.status == "active" } ?: i.jobs.firstOrNull { it.pictures().isNotEmpty() } ?: i.jobs[0]

@Composable
fun WideCard(i: HomeItem, loading: Boolean = false, onHold: (() -> Unit)? = null, onClick: () -> Unit) {
    val w = words(i)
    val j = lead(i)
    val open = i.jobs.any { it.status in HomeItem.OPEN }
    Tap(onClick, Modifier.fillMaxWidth(), onHold = onHold, holdLabel = say(R.string.what_you_can_do)) {
        if (i is HomeItem.Many) Stack(i.jobs, Modifier.matchParentSize())
        Box(Modifier.fillMaxWidth().padding(top = if (i is HomeItem.Many) 22.dp else 0.dp).height(214.dp).travels(j.pictureKey().takeIf { i is HomeItem.One }).clip(rounded(32.dp))) {
            Picture(j.pictures(), j.id, Modifier.fillMaxSize(), j.kind(), if (open) w.progress ?: 0f else null, w.tone == Tone.LIVE, label = j.pictureLabel(), loading = loading)
            Shade()
            Column(Modifier.align(Alignment.BottomStart).padding(horizontal = 22.dp, vertical = 20.dp)) {
                Text(title(i), color = Night.Ink, fontSize = 20.sp, lineHeight = 25.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Gap(3.dp)
                Row(Modifier.fillMaxWidth()) {
                    Text(w.text, Modifier.weight(1f), w.tone.color, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    (speed(j) ?: away(j)?.takeIf { j.subtitleSource.removePrefix("Box · ") !in w.text })?.let { Text(it, color = Night.Ink, fontSize = 15.sp, fontWeight = FontWeight.Medium) }
                }
            }
        }
    }
}

/** Which machine is doing it, when it isn't this phone. */
fun away(j: UnifiedJob): String? = if (j.origin == JobOrigin.BOX) say(R.string.on_machine, j.subtitleSource.removePrefix("Box · ")) else null

/** "1 min left" when it's known, else the speed. */
fun speed(j: UnifiedJob): String? {
    if (j.status != "active") return null
    val eta = j.progress?.eta?.toLong()?.takeIf { it in 1..86_400 }
    if (eta != null) return com.antharmaya.siphon.model.left(eta)
    return j.progress?.speed?.substringBefore(" · ")?.takeIf { it.isNotBlank() }
}

/** The edges of the pictures behind the first one. */
@Composable
private fun Stack(jobs: List<UnifiedJob>, modifier: Modifier) = Box(modifier) {
    listOf(36.dp to .4f, 18.dp to .65f).forEachIndexed { n, (inset, a) ->
        val j = jobs.getOrNull(2 - n) ?: return@forEachIndexed
        Picture(j.pictures(), j.id, Modifier.fillMaxWidth().padding(horizontal = inset).padding(top = (n * 11).dp).height(80.dp).graphicsLayer { alpha = a }.clip(rounded(26.dp)), j.kind())
    }
}

@Composable
private fun NeedsCard(i: HomeItem, onHold: (() -> Unit)? = null, onClick: () -> Unit) {
    val w = words(i)
    Tap(onClick, Modifier.fillMaxWidth(), onHold = onHold, holdLabel = say(R.string.what_you_can_do)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 92.dp).clip(rounded(28.dp)).background(if (w.tone == Tone.BAD) Color(0xFF210F0B) else Night.WarnPanel).padding(start = 16.dp, end = 18.dp, top = 14.dp, bottom = 14.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
            StreamMark(w.mark, 50.dp)
            Column(Modifier.weight(1f)) {
                Text(title(i), color = Night.Ink, fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(w.text, color = w.tone.color, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                i.jobs.singleOrNull()?.takeIf { it.elsewhere.isEmpty() }?.let { JobWords.detail(it) }?.let { Say(it, size = 14.5.sp, maxLines = 2) }
            }
            Ic(R.drawable.ph_caret_right, null, 22.dp, w.tone.color)
        }
    }
}

@Composable
private fun SmallCard(i: HomeItem, alone: Boolean, loading: Boolean, onHold: (() -> Unit)? = null, onClick: () -> Unit) {
    val w = words(i)
    val j = lead(i)
    Tap(onClick, Modifier.fillMaxWidth(), onHold = onHold, holdLabel = say(R.string.what_you_can_do)) {
        Box(Modifier.fillMaxWidth().height(if (alone) 196.dp else 156.dp).travels(j.pictureKey().takeIf { i is HomeItem.One }).clip(rounded(26.dp))) {
            Picture(j.pictures(), j.id, Modifier.fillMaxSize(), j.kind(), if (i.jobs.any { it.status in HomeItem.OPEN }) w.progress ?: 0f else null, w.tone == Tone.LIVE, label = j.pictureLabel(), loading = loading)
            Shade(if (alone) .62f else .8f)
            Column(Modifier.align(Alignment.BottomStart).padding(horizontal = 15.dp, vertical = 13.dp)) {
                Text(title(i), color = Night.Ink, fontSize = 15.sp, lineHeight = 19.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                // A narrow card has room for the number, not the sentence.
                val short = if (LocalLook.current.home == HomeStyle.GRID) j.progress?.percent?.takeIf { j.status in HomeItem.OPEN }?.let { "${it.toInt()}%" } ?: w.text.substringBefore(",") else null
                Text(short ?: w.text, color = w.tone.color, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            }
        }
    }
}

@Composable
fun ListRow(i: HomeItem, loading: Boolean = false, onHold: (() -> Unit)? = null, onClick: () -> Unit) {
    val w = words(i)
    val j = lead(i)
    Tap(onClick, Modifier.fillMaxWidth(), onHold = onHold, holdLabel = say(R.string.what_you_can_do)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 76.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
            Picture(j.pictures(), j.id, Modifier.size(96.dp, 66.dp).travels(j.pictureKey().takeIf { i is HomeItem.One }).clip(rounded(18.dp)), j.kind(), if (i.jobs.any { it.status in HomeItem.OPEN }) w.progress ?: 0f else null, w.tone == Tone.LIVE, label = j.pictureLabel(), loading = loading)
            Column(Modifier.weight(1f)) {
                Text(title(i), color = Night.Ink, fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(w.text, color = w.tone.color, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            }
            Say(speed(j) ?: SiphonFormatters.formatBytes(i.jobs.sumOf { it.size ?: 0L }.takeIf { it > 0 }), size = 14.sp)
        }
    }
}
