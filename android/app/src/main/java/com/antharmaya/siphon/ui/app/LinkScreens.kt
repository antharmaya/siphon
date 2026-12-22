package com.antharmaya.siphon.ui.app

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.antharmaya.siphon.R
import com.antharmaya.siphon.data.FaceState
import com.antharmaya.siphon.data.LibraryItem
import com.antharmaya.siphon.data.SiphonPrefs
import com.antharmaya.siphon.data.SiphonUiState
import com.antharmaya.siphon.engine.PagePeek
import com.antharmaya.siphon.model.GrabOptions
import com.antharmaya.siphon.model.GroupPick
import com.antharmaya.siphon.model.LinkLook
import com.antharmaya.siphon.model.LinkLooks
import com.antharmaya.siphon.model.LocalEngineMode
import com.antharmaya.siphon.model.Selection
import com.antharmaya.siphon.model.SettingHelp
import com.antharmaya.siphon.model.SiphonFormatters
import com.antharmaya.siphon.model.SiphonPreset
import com.antharmaya.siphon.model.Titles
import com.antharmaya.siphon.ui.engine.MarkState
import com.antharmaya.siphon.ui.engine.StreamMark
import com.antharmaya.siphon.ui.theme.LocalLook
import com.antharmaya.siphon.ui.theme.Night
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlin.math.roundToInt

/** What a link turned out to be, as the look screen shows it. */
data class LinkFacts(val title: String?, val picture: String?, val line: String, val kind: LibraryItem.Kind, val looking: Boolean)

fun linkFacts(url: String, look: LinkLook?, peek: PagePeek.Peek?): LinkFacts {
    val host = SiphonFormatters.host(url)
    val busy = look == null || look == LinkLook.Looking
    return when (look) {
        is LinkLook.File -> LinkFacts(look.name, null, listOfNotNull("A file", look.size?.let(SiphonFormatters::formatBytes)).joinToString(", ") + ", from $host", LibraryItem.kindOf(look.mimeType, look.name), false)
        is LinkLook.Single -> LinkFacts(look.title ?: peek?.title, look.thumb ?: peek?.image, listOf("One video", LinkLooks.formatDuration(look.durationSec)).filter { it.isNotEmpty() }.joinToString(", ") + ", from $host", LibraryItem.Kind.VIDEO, false)
        is LinkLook.Collection -> LinkFacts(look.title ?: peek?.title, look.thumb ?: peek?.image, "${look.entries.size}${if (look.truncated) " or more" else ""} videos, from $host", LibraryItem.Kind.VIDEO, false)
        else -> LinkFacts(peek?.title, peek?.image, if (busy) "Looking at $host" else "From $host", LibraryItem.Kind.VIDEO, busy)
    }
}

@Composable
fun LookScreen(
    initialUrl: String,
    headers: Map<String, String>,
    jobId: String,
    prefs: SiphonPrefs,
    state: SiphonUiState,
    onLook: suspend (String, Map<String, String>, String) -> LinkLook,
    onPeek: suspend (String) -> PagePeek.Peek?,
    onCancelLook: (String) -> Unit,
    onClose: () -> Unit,
    onGet: (GrabOptions) -> Unit,
    onChoose: (GrabOptions, LinkLook.Collection) -> Unit,
) {
    var typed by rememberSaveable { mutableStateOf(initialUrl) }
    val url = SiphonFormatters.extractUrlFromShareText(typed)
    var look by remember { mutableStateOf<LinkLook?>(null) }
    var peek by remember { mutableStateOf<PagePeek.Peek?>(null) }
    var audio by rememberSaveable { mutableStateOf(prefs.defaultAudioOnly) }
    var preset by rememberSaveable { mutableStateOf(prefs.defaultPreset) }
    var dest by rememberSaveable { mutableStateOf("device") }
    var review by rememberSaveable { mutableStateOf(false) }
    var sponsor by rememberSaveable { mutableStateOf(prefs.defaultSponsorBlock) }
    var section by rememberSaveable { mutableStateOf("") }
    var engine by rememberSaveable { mutableStateOf(prefs.defaultEngineMode) }
    var panel by rememberSaveable { mutableStateOf("") }
    val haptic = LocalHapticFeedback.current

    LaunchedEffect(url) { peek = null; if (url != null) { if (typed != initialUrl) delay(400); peek = onPeek(url) } }
    LaunchedEffect(url) {
        look = null
        if (url == null) return@LaunchedEffect
        if (typed != initialUrl) delay(450)
        val id = "look-${System.nanoTime() % 1_000_000_000}"
        var done = false
        look = LinkLook.Looking
        try { look = onLook(url, headers, id); done = true } finally { if (!done) onCancelLook(id) }
    }

    val facts = linkFacts(url.orEmpty(), look, peek)
    val many = (look as? LinkLook.Collection)?.takeIf { it.entries.isNotEmpty() }
    val file = look is LinkLook.File
    fun options() = GrabOptions(
        url = url.orEmpty(), destination = dest, preset = preset, audioOnly = audio && !file, reviewFirst = review && !file, sponsorBlock = sponsor,
        section = section.trim().takeIf { it.isNotBlank() }, headers = headers, engineMode = engine, id = jobId, title = facts.title, thumb = facts.picture,
    )

    Box(Modifier.fillMaxSize().background(Night.Bg)) {
        if (url != null) Box(Modifier.fillMaxWidth().height(440.dp).travels("pic:job:$jobId")) {
            Picture(listOfNotNull(facts.picture), jobId, Modifier.fillMaxSize(), if (audio && !file) LibraryItem.Kind.SOUND else facts.kind, label = facts.title?.takeIf { facts.kind == LibraryItem.Kind.FILE }?.let(::extension), loading = facts.looking && facts.picture == null)
            Box(Modifier.matchParentSize().background(Brush.verticalGradient(0f to Color.Black.copy(alpha = .35f), .3f to Color.Transparent, .62f to Color.Black.copy(alpha = .55f), 1f to Night.Bg)))
        }
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding().padding(horizontal = 20.dp)) {
            Gap(12.dp)
            RoundButton(R.drawable.ph_x, "Close", onClose, bg = Color.Black.copy(alpha = .72f))
            Box(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) {
                androidx.compose.animation.AnimatedVisibility(url != null && facts.looking) { StreamMark(MarkState.LOOKING, 112.dp, label = "Looking at the link") }
            }
            Column(Modifier.fillMaxWidth().animateContentSize().verticalScroll(rememberScrollState()), Arrangement.spacedBy(14.dp)) {
                if (url == null) {
                    Big("Where is it?")
                    Field(typed, { typed = it }, "Paste or type the link", focus = true, keyboard = KeyboardType.Uri)
                } else {
                    Column {
                        Big(facts.title ?: SiphonFormatters.host(url), 30.sp)
                        Gap(6.dp)
                        Say(facts.line, size = 17.sp, modifier = Modifier.animateContentSize())
                    }
                    if (!file) SegBar(listOf(false to "Video", true to "Just the sound"), audio, { audio = it })
                    Column {
                        if (!file && !audio) {
                            Line(R.drawable.ph_sliders_horizontal, "${name(preset)} quality", SettingHelp.preset(preset), panel == "quality") { panel = if (panel == "quality") "" else "quality" }
                            Panel(panel == "quality") { Choice(SiphonPreset.entries.map { it to name(it) }, preset) { preset = it; panel = "" } }
                        }
                        val places = places(state)
                        val place = places.firstOrNull { it.id == dest } ?: places[0]
                        Line(place.icon, "Lands ${place.on}", place.line, panel == "place") { panel = if (panel == "place") "" else "place" }
                        Panel(panel == "place") { Tiles(places, dest) { dest = it; panel = "" } }
                        Line(R.drawable.ph_gear_six, "More", moreLine(review, sponsor, section, engine), panel == "more") { panel = if (panel == "more") "" else "more" }
                        Panel(panel == "more") {
                            Toggle("Pick the exact quality", SettingHelp.REVIEW_FIRST, review) { review = it }
                            Toggle("Skip sponsors", SettingHelp.SPONSORBLOCK, sponsor) { sponsor = it }
                            Gap(8.dp)
                            Field(section, { section = it }, "Only a part, like 0:30-1:45")
                            if (dest == "device") { Gap(12.dp); Say(SettingHelp.RESOLVER, size = 14.sp); Gap(6.dp); SegBar(listOf(LocalEngineMode.AUTO to "Auto", LocalEngineMode.YTDLP to "yt-dlp", LocalEngineMode.DIRECT to "Direct"), engine, { engine = it }) }
                        }
                    }
                }
                val ok = url != null
                MainButton(
                    when { many != null -> "Choose from ${many.entries.size}"; review && !file -> "See the qualities"; dest != "device" -> "Get it ${places(state).firstOrNull { it.id == dest }?.on.orEmpty()}"; else -> "Get it" },
                    { haptic.performHapticFeedback(HapticFeedbackType.Confirm); if (many != null) onChoose(options(), many) else onGet(options()) }, enabled = ok,
                )
                if (many != null) SmallLink("Get all ${many.entries.size}") { onGet(options().copy(playlist = true)) }
                Gap(10.dp)
            }
        }
    }
}

private fun name(p: SiphonPreset) = when (p) { SiphonPreset.BEST -> "Best"; SiphonPreset.COMPAT -> "Plays anywhere"; SiphonPreset.SMALL -> "Small"; SiphonPreset.ARCHIVE -> "Everything" }

private fun moreLine(review: Boolean, sponsor: Boolean, section: String, engine: LocalEngineMode): String =
    listOfNotNull("exact quality".takeIf { review }, "skips sponsors".takeIf { sponsor }, section.trim().takeIf { it.isNotEmpty() }?.let { "only $it" }, engine.id.takeIf { engine != LocalEngineMode.AUTO })
        .joinToString(", ").replaceFirstChar { it.uppercase() }.ifEmpty { "Only a part, exact quality, sponsors" }

/** A place files can land, from what is really connected. */
data class Place(val id: String, val name: String, val on: String, val line: String, val icon: Int)

fun places(state: SiphonUiState): List<Place> = buildList {
    add(Place("device", "This phone", "on this phone", "In Downloads, in the Siphon folder", R.drawable.ph_device_mobile))
    if (state.boxConnected) {
        val host = state.boxStatus?.host?.takeIf { it.isNotBlank() } ?: "Your other machine"
        add(Place("box", host, "on $host", "Stays there until you bring it here", R.drawable.ph_hard_drives))
        state.boxStatus?.clouds.orEmpty().forEach { c -> add(Place(c.id, c.name, "in ${c.name}", "Sent there by $host", if (c.type == "drive") R.drawable.ph_google_drive_logo else R.drawable.ph_cloud)) }
    }
}

@Composable
private fun Tiles(places: List<Place>, selected: String, onPick: (String) -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
    places.chunked(2).forEach { row ->
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            row.forEach { p ->
                val on = p.id == selected
                val c = if (on) Color(0xFF0B0F05) else Night.Ink
                Tap({ onPick(p.id) }, Modifier.weight(1f)) {
                    Column(Modifier.fillMaxWidth().height(148.dp).clip(rounded(28.dp)).background(if (on) LocalLook.current.accent.color else Night.PanelHigh).padding(16.dp), Arrangement.SpaceBetween) {
                        Ic(p.icon, null, 36.dp, c)
                        Column { Text(p.name, color = c, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis); Text(p.line, color = c.copy(alpha = .82f), fontSize = 14.sp, lineHeight = 18.sp, maxLines = 2) }
                    }
                }
            }
            if (row.size == 1) Box(Modifier.weight(1f))
        }
    }
}

@Composable
fun Line(icon: Int, title: String, sub: String, open: Boolean, onClick: () -> Unit) = Tap(onClick, Modifier.fillMaxWidth()) {
    Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(vertical = 6.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        Ic(icon, null, 26.dp, Night.Live)
        Column(Modifier.weight(1f)) {
            Text(title, color = Night.Ink, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Say(sub, size = 14.5.sp, maxLines = 2)
        }
        Text(if (open) "Close" else "Change", color = LocalLook.current.accent.color, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun Panel(open: Boolean, content: @Composable ColumnScope.() -> Unit) = AnimatedVisibility(open) { Column(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 12.dp), content = content) }

@Composable
fun <T> Choice(options: List<Pair<T, String>>, selected: T, onPick: (T) -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    options.chunked(2).forEach { row ->
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            row.forEach { (v, label) ->
                val on = v == selected
                Tap({ onPick(v) }, Modifier.weight(1f)) {
                    Box(Modifier.fillMaxWidth().height(54.dp).clip(RoundedCornerShape(27.dp)).background(if (on) Night.Ink else Night.PanelHigh), Alignment.Center) { Text(label, color = if (on) Color.Black else Night.Ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold) }
                }
            }
        }
    }
}

@Composable
fun Toggle(title: String, help: String, on: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) = Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
    Column(Modifier.weight(1f)) { Text(title, color = if (enabled) Night.Ink else Night.Muted, fontSize = 17.sp, fontWeight = FontWeight.SemiBold); Say(help, size = 14.5.sp) }
    Switch(on, onChange, enabled = enabled)
}

@Composable
fun Field(value: String, onChange: (String) -> Unit, hint: String, modifier: Modifier = Modifier, focus: Boolean = false, keyboard: KeyboardType = KeyboardType.Text, onDone: (() -> Unit)? = null) {
    val f = remember { FocusRequester() }
    if (focus) LaunchedEffect(Unit) { delay(260); runCatching { f.requestFocus() } }
    OutlinedTextField(value, onChange, modifier.fillMaxWidth().focusRequester(f), placeholder = { Say(hint) }, singleLine = true, shape = rounded(24.dp),
        keyboardOptions = KeyboardOptions(keyboardType = keyboard, imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { onDone?.invoke(); defaultKeyboardAction(ImeAction.Done) }))
}

@Composable
fun SmallLink(text: String, onClick: () -> Unit) = Tap(onClick, Modifier.fillMaxWidth()) { Text(text, Modifier.align(Alignment.Center).padding(14.dp), Night.Ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold) }

/** Pick from a playlist by touching the pictures; the ones left out go grey. */
@Composable
fun ChooseScreen(look: LinkLook.Collection, faces: FaceState = FaceState(), where: String? = null, onWant: (List<String>) -> Unit = {}, onClose: () -> Unit, onGet: (GroupPick) -> Unit) {
    val all = look.entries
    var picked by remember(look) { mutableStateOf(if (all.size <= 12) Selection.all(all) else emptySet()) }
    var query by rememberSaveable { mutableStateOf("") }
    var panel by rememberSaveable { mutableStateOf("") }
    val haptic = LocalHapticFeedback.current
    val shown = Selection.filter(all, query)
    val chosen = all.filter { it.index in picked }
    val length = LinkLooks.formatDuration(chosen.sumOf { it.durationSec ?: 0.0 })
    val names = remember(look) { Titles.short(all.map { it.title }).zip(all) { n, e -> e.index to n }.toMap() }
    val grid = rememberLazyGridState()
    // Fetch the pictures a listing came without: what's picked first, then what's on screen.
    LaunchedEffect(look, picked) { onWant(all.filter { it.index in picked && it.thumb == null && it.referer == null }.take(60).map { it.url }) }
    LaunchedEffect(look, shown) {
        snapshotFlow { grid.layoutInfo.visibleItemsInfo.map { it.index } }.distinctUntilChanged().collect { seen ->
            onWant(seen.mapNotNull(shown::getOrNull).filter { it.thumb == null && it.referer == null }.map { it.url })
        }
    }
    Box(Modifier.fillMaxSize().background(Night.Bg)) {
        Column(Modifier.fillMaxSize().statusBarsPadding().padding(horizontal = 20.dp), Arrangement.spacedBy(14.dp)) {
            Row(Modifier.padding(top = 12.dp).fillMaxWidth(), Arrangement.SpaceBetween) {
                RoundButton(R.drawable.ph_x, "Close", onClose)
                RoundButton(R.drawable.ph_magnifying_glass, "Find by title", { panel = if (panel == "find") "" else "find"; query = "" })
            }
            Column { Big("Which ones do you want?"); look.title?.let { Gap(6.dp); Say("$it, ${all.size}${if (look.truncated) " or more" else ""} videos", maxLines = 1) } }
            AnimatedVisibility(panel == "find") { Field(query, { query = it }, "Part of the title", focus = true) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                // With a title typed, these act on what it shows and leave the rest as it was.
                SmallButton("All", { picked = picked + Selection.all(shown) }, ink = Night.Ink)
                SmallButton("None", { picked = picked - Selection.all(shown) }, ink = Night.Ink)
                SmallButton("Swap", { picked = Selection.invert(shown, picked) }, ink = Night.Ink)
                if (all.size > 3) SmallButton("From, to", { panel = if (panel == "range") "" else "range" }, ink = Night.Ink)
            }
            AnimatedVisibility(panel == "range") {
                var r by remember { mutableStateOf(1f..all.size.toFloat()) }
                Column {
                    Say("From ${r.start.roundToInt()} to ${r.endInclusive.roundToInt()}", Night.Ink, weight = FontWeight.SemiBold)
                    RangeSlider(r, { r = it; picked = Selection.range(all, emptySet(), it.start.roundToInt(), it.endInclusive.roundToInt()) }, valueRange = 1f..all.size.toFloat())
                }
            }
            LazyVerticalGrid(GridCells.Fixed(3), Modifier.weight(1f), grid, contentPadding = PaddingValues(bottom = 130.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(shown, { it.index }) { e ->
                    val on = e.index in picked
                    Tap({ haptic.performHapticFeedback(HapticFeedbackType.SegmentTick); picked = if (on) picked - e.index else picked + e.index }, Modifier.animateItem()) {
                        val dim by animateFloatAsState(if (on) 1f else .62f, label = "dim")
                        val edge by animateDpAsState(if (on) 3.dp else 0.dp, label = "edge")
                        val accent = LocalLook.current.accent.color
                        Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(rounded(22.dp)).then(if (edge > 0.dp) Modifier.border(edge, accent, rounded(22.dp)) else Modifier)) {
                            Picture(listOfNotNull(e.thumb ?: faces.of(e.url)?.image), e.url, Modifier.fillMaxSize().graphicsLayer { alpha = dim }, loading = e.url in faces.looking)
                            Shade(.85f)
                            Text(names[e.index]?.ifBlank { null } ?: "Video ${e.index}", Modifier.align(Alignment.BottomStart).padding(10.dp), if (on) Night.Ink else Color(0xFFC9D2DF), fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            androidx.compose.animation.AnimatedVisibility(on, Modifier.align(Alignment.TopEnd).padding(8.dp), androidx.compose.animation.scaleIn(), androidx.compose.animation.scaleOut()) {
                                Box(Modifier.size(26.dp).clip(CircleShape).background(LocalLook.current.accent.color), Alignment.Center) { Ic(R.drawable.ph_check_bold, "Picked", 15.dp, Color.Black) }
                            }
                        }
                    }
                }
            }
        }
        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Transparent, Night.Bg, Night.Bg))).navigationBarsPadding().padding(20.dp, 36.dp, 20.dp, 18.dp)) {
            MainButton(
                when { chosen.isEmpty() -> "Tap the ones you want"; where != null -> "Get ${chosen.size} $where"; length.isEmpty() -> "Get ${chosen.size}"; else -> "Get ${chosen.size}, $length" },
                { haptic.performHapticFeedback(HapticFeedbackType.Confirm); onGet(GroupPick(look.title?.takeIf { it.isNotBlank() } ?: "Playlist", chosen)) }, enabled = chosen.isNotEmpty(),
            )
        }
    }
}
