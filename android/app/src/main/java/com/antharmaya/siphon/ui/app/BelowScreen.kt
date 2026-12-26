package com.antharmaya.siphon.ui.app

import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.activity.compose.BackHandler
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.antharmaya.siphon.R
import com.antharmaya.siphon.data.LibraryItem
import com.antharmaya.siphon.model.say
import com.antharmaya.siphon.ui.engine.MarkState
import com.antharmaya.siphon.ui.engine.StreamMark
import com.antharmaya.siphon.ui.theme.LocalLook
import com.antharmaya.siphon.ui.theme.Night

/** What can be done inside the folder below with what is picked. */
enum class BelowDeed { OUT, SHARE, MOVE, BIN, PUT_BACK, FORGET }

private val DEEP = Color(0xFF050D1C)

/**
 * The folder below. Deep water above the app's black; what is in it is the Library's own wall, and nothing of it is
 * anywhere else. Albums of the person's own, kinds, newest or largest first; several picked at once to take out,
 * share, move or delete. Deleted things wait in the bin for 30 days. Its own logo, held, is where the folder itself is
 * looked after: the key, a locked copy, turning it off. No setting anywhere else says it exists.
 */
@Composable
fun BelowScreen(
    items: List<LibraryItem>,
    binned: List<LibraryItem>,
    columns: Int,
    onColumns: (Int) -> Unit,
    onClose: () -> Unit,
    onAdd: () -> Unit,
    onOpen: (List<LibraryItem>, LibraryItem) -> Unit,
    onDo: (BelowDeed, List<LibraryItem>, String?) -> Unit,
    onSaveCopy: () -> Unit,
    onOpenCopy: () -> Unit,
    onEmptyBin: () -> Unit,
    onChooseKey: () -> Unit = {},
    onOff: () -> Unit = {},
    /** For a picture of the screen: already picking, or already in the bin. */
    pickedAtFirst: Set<String> = emptySet(),
    binAtFirst: Boolean = false,
    /** For a picture of the screen: already looked down through the wall, its header gone. */
    scrolledAtFirst: Int = 0,
) {
    var own by remember { mutableStateOf(false) }
    var inBin by rememberSaveable { mutableStateOf(binAtFirst) }
    var album by rememberSaveable { mutableStateOf<String?>(null) }
    var kind by rememberSaveable { mutableStateOf<LibraryItem.Kind?>(null) }
    var largest by rememberSaveable { mutableStateOf(false) }
    var picked by remember { mutableStateOf(pickedAtFirst) }
    var sure by remember { mutableStateOf(false) }
    var moving by remember { mutableStateOf(false) }
    var naming by remember { mutableStateOf(false) }
    var emptying by remember { mutableStateOf(false) }
    var cols by remember { mutableIntStateOf(columns.coerceIn(COLUMNS)) }
    fun set(n: Int) { val v = n.coerceIn(COLUMNS); if (v != cols) { cols = v; onColumns(v) } }
    fun pick(p: Set<String>) { picked = p; sure = false }

    val albums = remember(items) { items.mapNotNull { it.folder }.distinct() }
    // A view that has emptied leads back to the whole folder.
    LaunchedEffect(binned.isEmpty()) { if (binned.isEmpty()) inBin = false }
    LaunchedEffect(albums) { if (album != null && album !in albums) album = null }
    val pool = remember(items, binned, inBin, album) { if (inBin) binned else items.filter { album == null || it.folder == album } }
    val kinds = remember(pool) { kindsIn(pool) }
    LaunchedEffect(kinds) { if (kind != null && kind !in kinds) kind = null }
    val shown = remember(pool, kind, largest) { pool.filter { kind == null || it.kind == kind }.let { l -> if (largest) l.sortedByDescending { it.size ?: 0L } else l } }
    val chosen = remember(shown, picked) { shown.filter { it.uri in picked } }
    val picking = chosen.isNotEmpty()
    // Another view picks afresh.
    val view = Triple(inBin, album, kind)
    var lastView by remember { mutableStateOf(view) }
    LaunchedEffect(view) { if (view != lastView) { lastView = view; pick(emptySet()) } }
    BackHandler(picking) { pick(emptySet()) }
    BackHandler(!picking && (inBin || album != null)) { if (inBin) inBin = false else album = null }
    val glass = Color.White.copy(alpha = .1f)

    // The wall fills the folder; the header floats over it and, like the player's controls, fades away while the
    // pictures are being looked through, and comes back on the way up, at the top, or while picking.
    val grid = rememberLazyGridState(scrolledAtFirst)
    var raised by remember { mutableStateOf(scrolledAtFirst == 0) }
    val atTop by remember { androidx.compose.runtime.derivedStateOf { grid.firstVisibleItemIndex == 0 && grid.firstVisibleItemScrollOffset < 24 } }
    val heard = remember { object : androidx.compose.ui.input.nestedscroll.NestedScrollConnection {
        override fun onPreScroll(available: androidx.compose.ui.geometry.Offset, source: androidx.compose.ui.input.nestedscroll.NestedScrollSource): androidx.compose.ui.geometry.Offset {
            if (available.y > 6f) raised = true else if (available.y < -6f) raised = false
            return androidx.compose.ui.geometry.Offset.Zero
        }
    } }
    val shown0 = raised || atTop || picking || shown.isEmpty()
    val still = LocalLook.current.motion == com.antharmaya.siphon.ui.theme.Motion.STILL
    val seen by androidx.compose.animation.core.animateFloatAsState(if (shown0) 1f else 0f, if (still) androidx.compose.animation.core.snap() else androidx.compose.animation.core.tween(if (shown0) 180 else 260), label = "header")
    var headerTall by remember { mutableIntStateOf(0) }
    val density = androidx.compose.ui.platform.LocalDensity.current

    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF12406B), Color(0xFF0A2342), DEEP)))) {
        Box(Modifier.fillMaxSize().statusBarsPadding().nestedScroll(heard)) {
            if (shown.isEmpty()) Say(say(R.string.below_empty), Night.Ink.copy(alpha = .8f), 17.sp, modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = with(density) { headerTall.toDp() } + 12.dp))
            else Wall(shown, emptyList(), {}, {}, cols, ::set, grid, emptySet(), travels = true, picked = picked, onPick = ::pick, byDay = !largest, top = with(density) { headerTall.toDp() } + 4.dp) { onOpen(shown, it) }
            // The header: over the wall on a shade of the water, so pictures pass under it, and taps fall through once it has gone.
            Column(
                Modifier.fillMaxWidth().onSizeChanged { if (seen > .5f) headerTall = it.height }.graphicsLayer { alpha = seen }
                    .background(Brush.verticalGradient(0f to Color(0xFF0F3559), .75f to Color(0xFF0F3559).copy(alpha = .92f), 1f to Color.Transparent))
                    .then(if (seen < .05f) Modifier.clearAndSetSemantics { } else Modifier).padding(bottom = 14.dp),
                Arrangement.spacedBy(12.dp),
            ) { if (seen > .01f) {
            Row(Modifier.padding(20.dp, 12.dp, 20.dp, 0.dp).fillMaxWidth().height(52.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                when {
                    picking -> RoundButton(R.drawable.ph_x, say(R.string.stop_picking), { pick(emptySet()) }, bg = glass)
                    inBin || album != null -> RoundButton(R.drawable.ph_arrow_left, say(R.string.back), { if (inBin) inBin = false else album = null }, bg = glass)
                    else -> Tap({}, onHold = { own = true }, holdLabel = say(R.string.what_you_can_do)) { StreamMark(MarkState.REST, 40.dp) }
                }
                Box(Modifier.weight(1f))
                when {
                    picking -> SmallButton(say(R.string.all), { pick(picked + shown.map { it.uri }) }, ink = Night.Ink, bg = glass)
                    inBin -> SmallButton(say(R.string.below_empty_bin), { emptying = true }, ink = Night.Bad, bg = glass)
                    else -> RoundButton(R.drawable.ph_plus, say(R.string.below_bring), onAdd, bg = glass)
                }
                if (!picking) RoundButton(R.drawable.ph_x, say(R.string.close), onClose, bg = glass)
            }
            // The title on a line of its own, as in the Library, so "2 picked, 17.2 MB" fits in every language.
            Big(if (picking) pickedLine(chosen) else if (inBin) say(R.string.below_bin) else album ?: say(R.string.below), 28.sp, Modifier.padding(horizontal = 20.dp), maxLines = 2)
            if (inBin) Say(say(R.string.below_bin_line), Night.Ink.copy(alpha = .8f), 15.sp, modifier = Modifier.padding(horizontal = 20.dp))
            // Albums, the bin and the order, in one quiet row; it shows only once there is something to choose between.
            if (!inBin && !picking && items.size > 1) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                if (albums.isNotEmpty()) {
                    Chip(say(R.string.all), album == null) { album = null }
                    albums.forEach { a -> Chip(a, album == a) { album = a } }
                }
                Chip(if (largest) say(R.string.below_largest) else say(R.string.below_newest), false) { largest = !largest }
                if (binned.isNotEmpty()) Chip("${say(R.string.below_bin)} ${binned.size}", false) { inBin = true }
            }
            if (!inBin && !picking && items.size <= 1 && binned.isNotEmpty()) Row(Modifier.padding(horizontal = 20.dp)) { Chip("${say(R.string.below_bin)} ${binned.size}", false) { inBin = true } }
            if (kinds.size > 1) SegBar(listOf<Pair<LibraryItem.Kind?, String>>(null to say(R.string.all)) + kinds.map { it to shelfName(it) }, kind, { kind = it }, Modifier.padding(horizontal = 20.dp), flowing = true)
            } }
            androidx.compose.animation.AnimatedVisibility(picking, Modifier.align(Alignment.BottomCenter), slideInVertically { it } + fadeIn(), slideOutVertically { it } + fadeOut()) {
                val deeds = if (inBin) listOf(
                    Deed(R.drawable.ph_arrow_counter_clockwise, say(R.string.below_put_back)) { onDo(BelowDeed.PUT_BACK, chosen, null); pick(emptySet()) },
                    Deed(R.drawable.ph_trash, if (sure) say(R.string.delete_n, chosen.size) else say(R.string.below_delete_forever), if (sure) Color.Black else Night.Ink) {
                        if (!sure) sure = true else { onDo(BelowDeed.FORGET, chosen, null); pick(emptySet()) }
                    },
                ) else listOf(
                    Deed(R.drawable.ph_arrow_line_up, say(R.string.below_take_out)) { onDo(BelowDeed.OUT, chosen, null); pick(emptySet()) },
                    Deed(R.drawable.ph_share_fat, say(R.string.share)) { onDo(BelowDeed.SHARE, chosen, null); pick(emptySet()) },
                    Deed(R.drawable.ph_folder_simple, say(R.string.below_move_to)) { moving = true },
                    // The bin is the second chance, so this asks nothing.
                    Deed(R.drawable.ph_trash, say(R.string.delete)) { onDo(BelowDeed.BIN, chosen, null); pick(emptySet()) },
                )
                DeedBar(deeds, R.drawable.ph_trash.takeIf { sure }, DEEP)
            }
        }
    }

    if (moving && chosen.isNotEmpty()) {
        val here = chosen.mapNotNull { it.folder }.toSet()
        DeedSheet(say(R.string.below_move_to), pickedLine(chosen), albums.filter { a -> here != setOf(a) }.map { a -> Deed(R.drawable.ph_folder_simple, a) { onDo(BelowDeed.MOVE, chosen, a); pick(emptySet()) } } + listOfNotNull(
            Deed(R.drawable.ph_plus, say(R.string.below_new_album)) { naming = true },
            Deed(R.drawable.ph_x, say(R.string.below_no_album)) { onDo(BelowDeed.MOVE, chosen, null); pick(emptySet()) }.takeIf { here.isNotEmpty() },
        ), { moving = false }) { Box(Modifier.fillMaxSize().background(Night.PanelHigh), Alignment.Center) { Ic(R.drawable.ph_folder_simple, null, 32.dp) } }
    }
    if (naming && chosen.isNotEmpty()) NameSheet(say(R.string.below_new_album), say(R.string.below_move_to), { naming = false }) { name -> naming = false; onDo(BelowDeed.MOVE, chosen, name); pick(emptySet()) }
    if (emptying) AskSheet(say(R.string.below_empty_bin), say(R.string.below_bin_line), say(R.string.below_delete_forever), say(R.string.cancel)) { yes -> emptying = false; if (yes) onEmptyBin() }
    // Turning it off is offered once the folder is empty; until then the sheet says so instead.
    if (own) DeedSheet(say(R.string.below), if (items.isEmpty() && binned.isEmpty()) "" else say(R.string.below_off_first), listOfNotNull(
        Deed(R.drawable.ph_vault, say(R.string.below_save_copy)) { own = false; onSaveCopy() }.takeIf { items.isNotEmpty() },
        Deed(R.drawable.ph_arrow_line_down, say(R.string.below_open_copy)) { own = false; onOpenCopy() },
        Deed(R.drawable.ph_image, say(R.string.below_choose_again)) { own = false; onChooseKey() },
        Deed(R.drawable.ph_x, say(R.string.below_off)) { own = false; onOff() }.takeIf { items.isEmpty() && binned.isEmpty() },
    ), { own = false }) { Box(Modifier.fillMaxSize(), Alignment.Center) { StreamMark(MarkState.REST, 56.dp) } }
}

/** One choice in the folder's quiet row: an album, the bin, or the order. */
@Composable
private fun Chip(text: String, on: Boolean, onClick: () -> Unit) {
    val accent = LocalLook.current.accent.color
    Tap(onClick, Modifier.semantics { selected = on }) {
        // A long album name ends in "…" rather than making one chip wider than the phone.
        Text(text, Modifier.widthIn(max = 280.dp).clip(rounded(20.dp)).background(if (on) accent else Color.White.copy(alpha = .1f)).heightIn(min = 40.dp).padding(horizontal = 16.dp, vertical = 10.dp), if (on) Color(0xFF0B0F05) else Night.Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
    }
}

/** A name typed for something new: an album. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun NameSheet(title: String, yes: String, onDismiss: () -> Unit, onName: (String) -> Unit) =
    androidx.compose.material3.ModalBottomSheet(onDismiss, sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Night.Panel) {
        var name by remember { mutableStateOf("") }
        val ready = com.antharmaya.siphon.data.BelowStore.cleanAlbum(name).isNotEmpty()
        Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 18.dp), Arrangement.spacedBy(14.dp)) {
            Big(title, 26.sp)
            Field(name, { name = it.take(40) }, title, focus = true, onDone = { if (ready) onName(com.antharmaya.siphon.data.BelowStore.cleanAlbum(name)) })
            MainButton(yes, { onName(com.antharmaya.siphon.data.BelowStore.cleanAlbum(name)) }, Modifier.fillMaxWidth(), enabled = ready)
        }
    }
