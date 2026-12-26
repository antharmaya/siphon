package com.antharmaya.siphon.ui.app

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.antharmaya.siphon.R
import com.antharmaya.siphon.data.Album
import com.antharmaya.siphon.data.LibraryItem
import com.antharmaya.siphon.data.PhoneGallery
import com.antharmaya.siphon.data.SiphonPrefs
import com.antharmaya.siphon.model.row
import com.antharmaya.siphon.model.say
import com.antharmaya.siphon.model.sayThings
import com.antharmaya.siphon.ui.engine.MarkState
import com.antharmaya.siphon.ui.engine.StreamMark
import com.antharmaya.siphon.ui.theme.Night

/** The library's other half: what is on the phone anyway. Only there for someone who turned it on. */
class PhoneSide(val shown: Boolean, val onShow: (Boolean) -> Unit, val folders: @Composable (query: String, cols: Int) -> Unit)

/** Asks Android for the phone's videos and photos. Refused for good, Android shows nothing more, so its own settings open instead. */
@Composable
fun rememberGalleryAsk(onAnswer: (PhoneGallery.May) -> Unit): () -> Unit {
    val c = LocalContext.current
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        val may = PhoneGallery.may(c)
        val shut = may == PhoneGallery.May.NONE && (c as? Activity)?.let { a -> PhoneGallery.asks.none(a::shouldShowRequestPermissionRationale) } == true
        if (shut) runCatching { c.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${c.packageName}"))) }
        onAnswer(may)
    }
    return { ask.launch(PhoneGallery.asks) }
}

/** The switch in Settings. On only once Android agrees; off, nothing of the phone is read any more. */
@Composable
fun GalleryToggle(prefs: SiphonPrefs) {
    var on by remember { mutableStateOf(prefs.phoneGallery) }
    val ask = rememberGalleryAsk { may -> on = may != PhoneGallery.May.NONE; prefs.phoneGallery = on }
    Toggle(say(R.string.gallery), say(R.string.gallery_line), on) { if (it) ask() else { on = false; prefs.phoneGallery = false } }
}

/** Said once in the library, where someone looks for it. Nothing of the phone is read before Android asks and they agree. */
@Composable
internal fun GalleryOffer(onYes: () -> Unit, onNo: () -> Unit, modifier: Modifier = Modifier) = Column(modifier.fillMaxWidth().clip(rounded(28.dp)).background(Night.Panel).padding(18.dp), Arrangement.spacedBy(14.dp)) {
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Ic(R.drawable.ph_images_square, null, 26.dp)
        Column(Modifier.weight(1f), Arrangement.spacedBy(4.dp)) { Say(say(R.string.gallery), Night.Ink, 17.sp, FontWeight.SemiBold); Say(say(R.string.gallery_line), size = 14.5.sp) }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { SmallButton(say(R.string.turn_on), onYes, bg = Night.PanelHigh); SmallButton(say(R.string.not_now), onNo, ink = Night.Ink, bg = Night.PanelHigh) }
}

/**
 * Said only when the phone is nearly full. The bar is the phone itself: how much is used, in the colour of a warning.
 * [twice] is what the copies kept twice would give back, once known.
 */
@Composable
internal fun RoomOffer(free: Long, total: Long, twice: Long, onYes: () -> Unit, onNo: () -> Unit, modifier: Modifier = Modifier) = Column(modifier.fillMaxWidth().clip(rounded(28.dp)).background(Night.Panel).padding(18.dp), Arrangement.spacedBy(14.dp)) {
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Ic(R.drawable.ph_hard_drives, null, 26.dp, tint = Night.Warn)
        Column(Modifier.weight(1f), Arrangement.spacedBy(4.dp)) {
            Say(say(R.string.room_title), Night.Ink, 17.sp, FontWeight.SemiBold)
            Say(say(R.string.room_line, com.antharmaya.siphon.model.SiphonFormatters.formatBytes(free)), size = 14.5.sp)
            if (twice > 0) Say(say(R.string.room_twice, com.antharmaya.siphon.model.SiphonFormatters.formatBytes(twice)), size = 14.5.sp)
        }
    }
    val used = if (total > 0) (1f - free.toFloat() / total).coerceIn(0f, 1f) else 0f
    Box(Modifier.fillMaxWidth().height(4.dp).clip(rounded(2.dp)).background(Night.PanelHigh)) { Box(Modifier.fillMaxWidth(used).height(4.dp).background(Night.Warn)) }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { SmallButton(say(R.string.room_go), onYes, bg = Night.PanelHigh); SmallButton(say(R.string.not_now), onNo, ink = Night.Ink, bg = Night.PanelHigh) }
}

/** "Siphon   This phone": the headline is the switch between the two. */
@Composable
internal fun Halves(phone: PhoneSide, most: TextUnit, modifier: Modifier = Modifier) = BoxWithConstraints(modifier) { Row(Modifier, Arrangement.spacedBy(22.dp), Alignment.CenterVertically) {
    val names = listOf(false to "Siphon", true to say(R.string.this_phone))
    // Both stay in one line in every language, a little smaller where the words are longer.
    val measurer = rememberTextMeasurer()
    val room = with(LocalDensity.current) { (this@BoxWithConstraints.maxWidth - 26.dp).toPx() }
    val size = most * (room / names.sumOf { measurer.measure(it.second, TextStyle(fontSize = most, fontWeight = FontWeight.SemiBold), maxLines = 1).size.width }).coerceAtMost(1f)
    names.forEach { (side, name) ->
        Tap({ phone.onShow(side) }, Modifier.semantics { selected = phone.shown == side; role = Role.Tab }) {
            Box(Modifier.heightIn(min = 48.dp), Alignment.CenterStart) { Big(name, size, color = if (phone.shown == side) Night.Ink else Night.Muted.copy(alpha = .55f), maxLines = 1) }
        }
    }
} }

/** "12 videos, 30 pictures". */
internal fun holds(items: List<LibraryItem>): String = items.count { it.kind == LibraryItem.Kind.VIDEO }.let { v ->
    listOfNotNull(sayThings("videos", v, alone = false).takeIf { v > 0 }, sayThings("pictures", items.size - v, alone = false).takeIf { items.size > v }).row()
}

/** Every folder with videos or photos in it, as its newest picture. */
@Composable
fun PhoneFolders(items: List<LibraryItem>?, may: PhoneGallery.May, query: String, cols: Int, onAsk: () -> Unit, onOpen: (Album) -> Unit) {
    val albums = remember(items) { items?.let(PhoneGallery::albums) }
    val shown = remember(albums, query) { albums?.let { PhoneGallery.search(it, query) } }
    if (may == PhoneGallery.May.NONE || shown?.isEmpty() == true) return Column(Modifier.fillMaxSize().padding(20.dp, 50.dp), Arrangement.spacedBy(20.dp), Alignment.CenterHorizontally) {
        StreamMark(MarkState.REST, 120.dp)
        Say(say(if (may == PhoneGallery.May.NONE) R.string.gallery_shut else if (query.isBlank()) R.string.gallery_empty else R.string.library_none), size = 17.sp)
        if (may == PhoneGallery.May.NONE) MainButton(say(R.string.allow), onAsk)
    }
    LazyVerticalGrid(
        GridCells.Fixed((if (cols > 3) 3 else 2) * if (sideways()) 2 else 1), Modifier.fillMaxSize(), rememberLazyGridState(), PaddingValues(20.dp, 0.dp, 20.dp, 40.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (may == PhoneGallery.May.SOME) item("some", { GridItemSpan(maxLineSpan) }) {
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) { Say(say(R.string.gallery_some), size = 14.5.sp, modifier = Modifier.weight(1f)); SmallButton(say(R.string.gallery_more), onAsk, ink = Night.Ink) }
        }
        items(shown.orEmpty(), { it.id }) { a ->
            Tap({ onOpen(a) }, slides(), a.name) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Picture(a.items[0].pictures, a.items[0].name, Modifier.fillMaxWidth().aspectRatio(1f).clip(rounded(24.dp)), a.items[0].kind)
                    Text(a.name, Modifier.padding(start = 4.dp, top = 6.dp), Night.Ink, fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Say(holds(a.items), size = 13.5.sp, modifier = Modifier.padding(start = 4.dp), maxLines = 2)
                }
            }
        }
    }
}

/** One folder, as the same wall the library is: by day, pinched larger or smaller, several picked at once. */
@Composable
fun AlbumScreen(album: Album, prefs: SiphonPrefs, onBack: () -> Unit, onDo: (LibraryDeed, List<LibraryItem>) -> Unit, /** The folder below's key works here as on any wall. */ belowKey: String? = null, makes: Boolean = false, onBelow: () -> Unit = {}, onMade: (String) -> Unit = {}, /** What is shown, and the one opened: the viewer goes through only those. */ onOpen: (List<LibraryItem>, LibraryItem) -> Unit) {
    val k = rememberKeyCarry()
    Box(Modifier.fillMaxSize()) {
        var picked by remember { mutableStateOf(emptySet<String>()) }
        var sure by remember { mutableStateOf(false) }
        var cols by remember { mutableIntStateOf(prefs.libraryColumns) }
        // Photos and Video only when the folder holds both: a screenshots folder with a few screen recordings offers them.
        val kinds = remember(album) { kindsIn(album.items) }
        var kind by remember { mutableStateOf<LibraryItem.Kind?>(null) }
        androidx.compose.runtime.LaunchedEffect(kinds) { if (kind != null && kind !in kinds) kind = null }
        val shown = remember(album, kind) { if (kind == null) album.items else album.items.filter { it.kind == kind } }
        val chosen = remember(album, picked) { album.items.filter { it.uri in picked } }
        val picking = chosen.isNotEmpty()
        fun set(n: Int) { cols = n.coerceIn(COLUMNS); prefs.libraryColumns = cols }
        fun pick(p: Set<String>) { picked = p; sure = false }
        BackHandler(picking) { pick(emptySet()) }
        Column(Modifier.fillMaxSize().background(Night.Bg).statusBarsPadding(), Arrangement.spacedBy(14.dp)) {
            Row(Modifier.padding(20.dp, 12.dp, 20.dp, 0.dp).fillMaxWidth().height(52.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                RoundButton(if (picking) R.drawable.ph_x else R.drawable.ph_arrow_left, say(if (picking) R.string.stop_picking else R.string.back), { if (picking) pick(emptySet()) else onBack() })
                Box(Modifier.weight(1f))
                if (picking) SmallButton(say(R.string.all), { pick(picked + shown.map { it.uri }) }, ink = Night.Ink)
                RoundButton(R.drawable.ph_minus, say(R.string.smaller_pictures), { set(cols + 1) }, tint = if (cols < COLUMNS.last) Night.Ink else Night.Muted)
                RoundButton(R.drawable.ph_plus, say(R.string.bigger_pictures), { set(cols - 1) }, tint = if (cols > COLUMNS.first) Night.Ink else Night.Muted)
            }
            Column(Modifier.padding(horizontal = 20.dp)) { Big(if (picking) pickedLine(chosen) else album.name, 28.sp, maxLines = 1); if (!picking) Say(holds(album.items), size = 15.sp) }
            if (kinds.size > 1) SegBar(shelvesFor(kinds).map { it to (it?.let(::shelfName) ?: say(R.string.all)) }, kind, { kind = it }, Modifier.padding(horizontal = 20.dp), flowing = true)
            Box(Modifier.weight(1f)) {
                Wall(shown, emptyList(), {}, {}, cols, ::set, rememberLazyGridState(), emptySet(), travels = true, picked = picked, onPick = ::pick, lockKey = belowKey, makes = makes,
                    onCarry = { i, o -> k.move(i?.let { Carried(it.pictures, it.name, it.kind, com.antharmaya.siphon.data.Below.keyOf(it), com.antharmaya.siphon.data.Below.keyOf(it) == belowKey) }, o) }, onKey = { at -> k.release(at) }, onOpen = { onOpen(shown, it) })
                androidx.compose.animation.AnimatedVisibility(picking, Modifier.align(Alignment.BottomCenter), slideInVertically { it } + fadeIn(), slideOutVertically { it } + fadeOut()) {
                    // From Android 11 Android itself asks before anything goes to the bin; asking twice says nothing new.
                    PickBar(chosen, sure) { d -> if (d == LibraryDeed.DELETE && !sure && android.os.Build.VERSION.SDK_INT < 30) sure = true else { onDo(d, chosen); pick(emptySet()) } }
                }
            }
        }
        KeyLock(k, onBelow, onMade)
    }
}
