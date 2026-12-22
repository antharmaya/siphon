package com.antharmaya.siphon.ui.app

import androidx.compose.ui.platform.LocalContext
import com.antharmaya.siphon.engine.PhoneFit
import com.antharmaya.siphon.model.Quality
import com.antharmaya.siphon.model.Phone
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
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
import com.antharmaya.siphon.model.Piece
import com.antharmaya.siphon.model.Selection
import com.antharmaya.siphon.model.SettingHelp
import com.antharmaya.siphon.model.SiphonFormatters
import com.antharmaya.siphon.model.SiphonPreset
import com.antharmaya.siphon.model.Titles
import com.antharmaya.siphon.ui.engine.MarkState
import com.antharmaya.siphon.ui.engine.StreamMark
import com.antharmaya.siphon.ui.theme.LocalLook
import com.antharmaya.siphon.ui.theme.Night
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged

/** What a link turned out to be, as the look screen shows it. */
data class LinkFacts(val title: String?, val picture: String?, val line: String, val kind: LibraryItem.Kind, val looking: Boolean)

fun linkFacts(url: String, look: LinkLook?, peek: PagePeek.Peek?): LinkFacts {
    val host = SiphonFormatters.host(url)
    val busy = look == null || look == LinkLook.Looking
    return when (look) {
        is LinkLook.File -> LinkFacts(look.name, null, listOfNotNull(fileWord(look), look.size?.let(SiphonFormatters::formatBytes)).joinToString(", ") + ", from $host", LibraryItem.kindOf(look.mimeType, look.name), false)
        is LinkLook.Single -> LinkFacts(look.title ?: peek?.title, look.thumb ?: peek?.image, listOf(if (look.live) "Live now" else if (look.sound) "One track" else "One video", LinkLooks.formatDuration(look.durationSec)).filter { it.isNotEmpty() }.joinToString(", ") + ", from $host", if (look.sound) LibraryItem.Kind.SOUND else LibraryItem.Kind.VIDEO, false)
        LinkLook.Locked -> LinkFacts(peek?.title, peek?.image, "$host wants you signed in to see this", LibraryItem.Kind.VIDEO, false)
        is LinkLook.Post -> LinkFacts(look.title ?: peek?.title, look.pieces.firstOrNull()?.picture ?: peek?.image, postLine(look) + ", from $host", LibraryItem.Kind.PHOTO, false)
        is LinkLook.Collection -> LinkFacts(look.title ?: peek?.title, look.thumb ?: peek?.image, "${look.entries.size}${if (look.truncated) " or more" else ""} ${look.noun}, from $host", if (look.noun == "tracks") LibraryItem.Kind.SOUND else LibraryItem.Kind.VIDEO, false)
        else -> LinkFacts(peek?.title, peek?.image, if (busy) "Looking at $host" else "From $host. What's in it shows once it starts", LibraryItem.Kind.VIDEO, busy)
    }
}

/** "6 pictures", "2 pictures and a video"; a page that only shows some says so. */
fun postLine(p: LinkLook.Post): String {
    fun n(k: Int, word: String) = if (k == 0) null else if (k == 1) "a $word" else "$k ${word}s"
    val pics = p.pieces.count { !it.video }
    if (p.declared) return if (pics == 1) "The picture this page shows" else "The $pics pictures this page shows"
    val what = if (p.truncated) "${p.pieces.size} or more ${p.noun}" else listOfNotNull(n(pics, "picture"), n(p.pieces.size - pics, "video")).joinToString(" and ").replaceFirstChar { it.uppercase() }.replace(Regex("^A "), "One ")
    return what + (p.author?.let { " by $it" } ?: "")
}

private fun fileWord(f: LinkLook.File): String = when (LibraryItem.kindOf(f.mimeType, f.name)) {
    LibraryItem.Kind.PHOTO -> "A picture"
    LibraryItem.Kind.VIDEO -> "A video file"
    LibraryItem.Kind.SOUND -> "A sound file"
    LibraryItem.Kind.FILE -> when (extension(f.name)) { "PDF" -> "A PDF"; "APK" -> "An Android app"; "ZIP", "GZ", "RAR", "7Z", "TAR", "XZ" -> "An archive"; "EPUB" -> "A book"; else -> "A file" }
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
    onSignIn: (String) -> Unit = {},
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
    val phone = rememberPhone()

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
    val post = look as? LinkLook.Post
    val pieces = post?.pieces.orEmpty()
    // Offer only what fits what was found. Until that's known, nothing is assumed.
    val single = look as? LinkLook.Single
    val clip = (single != null && !single.sound) || (many != null && many.noun == "videos")
    val plays = clip || single != null || many != null || look == LinkLook.Unknown
    val side = sideways()
    fun options() = GrabOptions(
        url = url.orEmpty(), destination = dest, preset = preset, audioOnly = audio && (clip || look == LinkLook.Unknown), reviewFirst = review && plays, sponsorBlock = sponsor && plays,
        section = section.trim().takeIf { it.isNotBlank() && plays }, headers = headers, engineMode = engine, id = jobId, title = facts.title, thumb = facts.picture,
        formatSelector = post?.engine?.takeIf { dest == "device" }, pieces = post?.pieces?.size?.takeIf { !post.truncated }, author = post?.author,
    )

    val slides = rememberPagerState { pieces.size.coerceAtLeast(1) }
    Box(Modifier.fillMaxSize().background(Night.Bg)) {
        if (url != null) Box((if (side) Modifier.fillMaxWidth(.42f).fillMaxHeight() else Modifier.fillMaxWidth().height(450.dp)).clipToBounds()) {
            Middle(facts, pieces, slides, jobId, if (side) 152.dp else 196.dp, if (audio && clip) LibraryItem.Kind.SOUND else facts.kind, facts.badge(look, audio && clip), look == LinkLook.Locked, Modifier.fillMaxWidth().fillMaxHeight(if (side) 1f else .96f))
            Box(Modifier.matchParentSize().background(if (side) Brush.horizontalGradient(.72f to Color.Transparent, 1f to Night.Bg) else Brush.verticalGradient(0f to Color.Black.copy(alpha = .5f), .2f to Color.Transparent, .7f to Color.Transparent, 1f to Night.Bg)))
        }
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding().padding(horizontal = 20.dp)) {
            Row(Modifier.padding(top = 12.dp).fillMaxWidth(if (side) .4f else 1f), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                RoundButton(R.drawable.ph_x, "Close", onClose, bg = Color.Black.copy(alpha = .72f))
                if (pieces.size > 1) Text("${slides.currentPage + 1} of ${pieces.size}", Modifier.clip(RoundedCornerShape(20.dp)).background(Color.Black.copy(alpha = .72f)).padding(16.dp, 10.dp), Night.Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            }
            // The words sit at the bottom and scroll when they need to; the button never leaves the screen.
            Column((if (side) Modifier.align(Alignment.End).fillMaxWidth(.55f) else Modifier.fillMaxWidth()).weight(1f), Arrangement.Bottom) {
                Column(Modifier.fillMaxWidth().weight(1f, fill = false).animateContentSize().verticalScroll(rememberScrollState()), Arrangement.spacedBy(14.dp)) {
                    if (url == null) {
                        Big("Where is it?")
                        Field(typed, { typed = it }, "Paste or type the link", focus = true, keyboard = KeyboardType.Uri)
                    } else {
                        Column {
                            Big(facts.title ?: SiphonFormatters.host(url), if (side) 24.sp else 30.sp)
                            Gap(6.dp)
                            Say(facts.line, size = 17.sp, modifier = Modifier.animateContentSize().semantics { liveRegion = LiveRegionMode.Polite })
                        }
                        if (clip) SegBar(listOf(false to "Video", true to "Just the sound"), audio, { audio = it })
                        Column {
                            if (clip && !audio) {
                                Line(R.drawable.ph_sliders_horizontal, Quality.name(preset), Quality.good(preset, phone), panel == "quality") { panel = if (panel == "quality") "" else "quality" }
                                Panel(panel == "quality") { Qualities(preset, phone) { preset = it; panel = "" } }
                            }
                            val places = places(state)
                            val place = places.firstOrNull { it.id == dest } ?: places[0]
                            Line(place.icon, "Lands ${place.on}", place.line, panel == "place") { panel = if (panel == "place") "" else "place" }
                            Panel(panel == "place") { Tiles(places, dest) { dest = it; panel = "" } }
                            if (plays) {
                                Line(R.drawable.ph_gear_six, "More", moreLine(review, sponsor, section, engine), panel == "more") { panel = if (panel == "more") "" else "more" }
                                Panel(panel == "more") {
                                    if (look == LinkLook.Unknown) Toggle("Just the sound", "Keep only the sound, if it turns out to be a video.", audio) { audio = it }
                                    Toggle("Pick the exact quality", SettingHelp.REVIEW_FIRST, review) { review = it }
                                    Toggle("Skip sponsors", SettingHelp.SPONSORBLOCK, sponsor) { sponsor = it }
                                    Gap(8.dp)
                                    Field(section, { section = it }, "Only a part, like 0:30-1:45")
                                    if (dest == "device") { Gap(12.dp); Say(SettingHelp.RESOLVER, size = 14.sp); Gap(6.dp); SegBar(listOf(LocalEngineMode.AUTO to "Auto", LocalEngineMode.YTDLP to "yt-dlp", LocalEngineMode.DIRECT to "Direct"), engine, { engine = it }) }
                                }
                            }
                        }
                    }
                }
                Gap(12.dp)
                if (look == LinkLook.Locked) MainButton("Sign in to ${SiphonFormatters.host(url.orEmpty())}", { onSignIn(url.orEmpty()) }, icon = R.drawable.ph_sign_in, bg = Night.Warn, ink = Color(0xFF2A1F05))
                else MainButton(
                    when {
                        many != null -> "Choose from ${many.entries.size}"
                        post?.truncated == true -> "Get everything"
                        pieces.size > 1 -> "Get all ${pieces.size}"
                        review && plays -> "See the qualities"
                        dest != "device" -> "Get it ${places(state).firstOrNull { it.id == dest }?.on.orEmpty()}"
                        else -> "Get it"
                    },
                    { haptic.performHapticFeedback(HapticFeedbackType.Confirm); if (many != null) onChoose(options(), many) else onGet(options()) }, enabled = url != null,
                )
                if (many != null) SmallLink(if (many.truncated) "Get every one, however many" else "Get all ${many.entries.size}") { onGet(options().copy(playlist = true)) }
                if (look == LinkLook.Locked) SmallLink("Try without signing in") { onGet(options()) }
                if (post != null && pieces.size > 1) SmallLink("Choose which") { onChoose(options().copy(formatSelector = null), post.choices(url.orEmpty())) }
                Gap(10.dp)
            }
        }
    }
}

/** One short word for what it is, under its picture. Null while that isn't known. */
private fun LinkFacts.badge(look: LinkLook?, audio: Boolean): String? = when (look) {
    is LinkLook.Single -> if (look.live) "Live" else if (look.sound) "Track" else if (audio) "Sound" else "Video"
    is LinkLook.Collection -> "${look.entries.size}${if (look.truncated) "+" else ""} ${look.noun}"
    is LinkLook.Post -> if (look.pieces.size == 1) (if (look.pieces[0].video) "Video" else "Picture") else "${look.pieces.size}${if (look.truncated) "+" else ""} ${look.noun}"
    LinkLook.Locked -> "Sign in"
    else -> null
}

/**
 * What the link holds, in the middle of the rings: its picture, or its file type. The rings flow
 * while Siphon is looking and close when it knows. Several pictures slide through the middle.
 */
@Composable
private fun Middle(facts: LinkFacts, pieces: List<Piece>, slides: PagerState, jobId: String, size: Dp, kind: LibraryItem.Kind, badge: String?, locked: Boolean, modifier: Modifier) = Box(modifier, Alignment.Center) {
    Rings(size / 2, facts.looking, Modifier.matchParentSize())
    if (pieces.size > 1) HorizontalPager(slides, Modifier.fillMaxSize(), beyondViewportPageCount = 1) { p ->
        Box(Modifier.fillMaxSize(), Alignment.Center) {
            Box(Modifier.size(size).graphicsLayer {
                val far = abs(slides.currentPage - p + slides.currentPageOffsetFraction).coerceIn(0f, 1f)
                scaleX = 1 - far * .3f; scaleY = scaleX; alpha = 1 - far * .5f
            }.then(if (p == 0) Modifier.travels("pic:job:$jobId") else Modifier).clip(CircleShape)) { Picture(listOfNotNull(pieces[p].picture), "$jobId$p", Modifier.fillMaxSize()) }
        }
    } else Box(Modifier.size(size).travels("pic:job:$jobId").clip(CircleShape).background(Night.Panel), Alignment.Center) {
        val type = facts.title?.takeIf { facts.kind == LibraryItem.Kind.FILE }?.let(::extension)
        when {
            type != null -> Text(type, color = Night.Ink, fontSize = with(LocalDensity.current) { (size / (type.length + 1f) * 1.25f).coerceAtMost(size * .34f).toSp() }, fontWeight = FontWeight.Bold, letterSpacing = (-.02).em, maxLines = 1)
            facts.picture != null || kind == LibraryItem.Kind.SOUND -> Picture(listOfNotNull(facts.picture), jobId, Modifier.fillMaxSize(), kind)
            else -> Ic(if (badge == null) R.drawable.ph_globe_simple else if (locked) R.drawable.ph_sign_in else R.drawable.ph_play, null, size * .3f, Night.Muted)
        }
    }
    androidx.compose.animation.AnimatedVisibility(badge != null, Modifier.offset(y = size / 2), scaleIn(spring(.6f, 420f)) + fadeIn(), fadeOut()) {
        var last by remember { mutableStateOf("") }
        if (badge != null) last = badge
        Text(last, Modifier.clip(RoundedCornerShape(20.dp)).background(Night.Ink).padding(16.dp, 7.dp), Color.Black, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    }
}

private fun moreLine(review: Boolean, sponsor: Boolean, section: String, engine: LocalEngineMode): String =
    listOfNotNull("exact quality".takeIf { review }, "skips sponsors".takeIf { sponsor }, section.trim().takeIf { it.isNotEmpty() }?.let { "only $it" }, engine.id.takeIf { engine != LocalEngineMode.AUTO })
        .joinToString(", ").replaceFirstChar { it.uppercase() }.ifEmpty { "Only a part, exact quality, sponsors" }

/** A place files can land, from what is really connected. */
data class Place(val id: String, val name: String, val on: String, val line: String, val icon: Int)

fun places(state: SiphonUiState): List<Place> = buildList {
    add(Place("device", "This phone", "on this phone", "In Downloads, in the Siphon folder", R.drawable.ph_device_mobile))
    if (state.boxConnected) {
        val host = state.boxStatus?.host?.takeIf { it.isNotBlank() } ?: "Your other machine"
        add(Place("box", host, "on $host", "Stays there until you bring it here", if (Places.isHub(state)) R.drawable.place_cloudflare else R.drawable.ph_hard_drives))
        Places.clouds(state).forEach { c -> add(Place(c.id, c.name, "in ${c.name}", "Sent there by $host", Places.icon(c.type, c.name))) }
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
            Text(title, color = Night.Ink, fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Say(sub, size = 14.5.sp, maxLines = 2)
        }
        Text(if (open) "Close" else "Change", color = LocalLook.current.accent.color, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun Panel(open: Boolean, content: @Composable ColumnScope.() -> Unit) = AnimatedVisibility(open) { Column(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 12.dp), content = content) }

/** This device's own answer to what it can show and play. */
@Composable
fun rememberPhone(): Phone { val ctx = LocalContext.current; return remember { PhoneFit.of(ctx) } }

/** Each quality with what's good about it on this device, and what it costs. */
@Composable
fun Qualities(selected: SiphonPreset, phone: Phone, onPick: (SiphonPreset) -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    SiphonPreset.entries.forEach { p ->
        val on = p == selected
        val accent = LocalLook.current.accent.color
        Tap({ onPick(p) }, Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth().clip(rounded(24.dp)).background(if (on) Night.PanelHigh else Night.Panel).then(if (on) Modifier.border(2.dp, accent, rounded(24.dp)) else Modifier).padding(18.dp, 13.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
                    Text(Quality.name(p), color = Night.Ink, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                    Say(Quality.good(p, phone), Color(0xFFC9D2DF), 14.5.sp)
                    Say(Quality.cost(p, phone), size = 14.5.sp)
                }
                Box(Modifier.size(26.dp).clip(CircleShape).background(if (on) accent else Night.PanelHigh), Alignment.Center) { if (on) Ic(R.drawable.ph_check_bold, "Chosen", 15.dp, Color.Black) }
            }
        }
    }
}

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
fun ChooseScreen(look: LinkLook.Collection, faces: FaceState = FaceState(), where: String? = null, onWant: (List<String>) -> Unit = {}, onRest: (suspend () -> LinkLook)? = null, onClose: () -> Unit, onGet: (GroupPick) -> Unit) {
    // The first look stops early so it can answer fast; the rest of a long list arrives while you choose.
    var whole by remember(look) { mutableStateOf(look) }
    var coming by remember(look) { mutableStateOf(look.truncated && onRest != null) }
    LaunchedEffect(look) {
        if (!coming) return@LaunchedEffect
        (onRest?.invoke() as? LinkLook.Collection)?.takeIf { it.entries.size > look.entries.size }?.let { whole = it }
        coming = false
    }
    val all = whole.entries
    var picked by remember(look) { mutableStateOf(if (all.size <= 12) Selection.all(all) else emptySet()) }
    var query by rememberSaveable { mutableStateOf("") }
    var panel by rememberSaveable { mutableStateOf("") }
    val haptic = LocalHapticFeedback.current
    val shown = Selection.filter(all, query)
    val chosen = all.filter { it.index in picked }
    val length = LinkLooks.formatDuration(chosen.sumOf { it.durationSec ?: 0.0 })
    val names = remember(whole) { Titles.short(all.map { it.title }).zip(all) { n, e -> e.index to n }.toMap() }
    val grid = rememberLazyGridState()
    val side = sideways()
    val about = look.title?.let { "$it, ${all.size} ${look.noun}" + if (coming) ", more on the way" else if (whole.truncated) " or more" else "" }
    // Fetch the pictures a listing came without: what's picked first, then what's on screen.
    LaunchedEffect(whole, picked) { onWant(all.filter { it.index in picked && it.thumb == null && it.referer == null }.take(60).map { it.url }) }
    LaunchedEffect(whole, shown) {
        snapshotFlow { grid.layoutInfo.visibleItemsInfo.map { it.index } }.distinctUntilChanged().collect { seen ->
            onWant(seen.mapNotNull(shown::getOrNull).filter { it.thumb == null && it.referer == null }.map { it.url })
        }
    }
    Box(Modifier.fillMaxSize().background(Night.Bg)) {
        Column(Modifier.fillMaxSize().statusBarsPadding().padding(horizontal = 20.dp), Arrangement.spacedBy(14.dp)) {
            Row(Modifier.padding(top = 12.dp).fillMaxWidth(), Arrangement.SpaceBetween) {
                RoundButton(R.drawable.ph_x, "Close", onClose)
                if (side) Column(Modifier.weight(1f).padding(horizontal = 16.dp)) { Big("Which ones do you want?", 22.sp, maxLines = 1); about?.let { Say(it, size = 14.sp, maxLines = 1) } }
                RoundButton(R.drawable.ph_magnifying_glass, "Find by title", { panel = if (panel == "find") "" else "find"; query = "" })
            }
            if (!side) Column { Big("Which ones do you want?"); about?.let { Gap(6.dp); Say(it, maxLines = 1) } }
            AnimatedVisibility(panel == "find") { Field(query, { query = it }, "Part of the title", focus = true) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                // With a title typed, these act on what it shows and leave the rest as it was.
                SmallButton("All", { picked = picked + Selection.all(shown) }, ink = Night.Ink)
                SmallButton("None", { picked = picked - Selection.all(shown) }, ink = Night.Ink)
                SmallButton("Swap", { picked = Selection.invert(shown, picked) }, ink = Night.Ink)
                if (all.size > 3 && look.noun != "pictures") SmallButton("From, to", { panel = if (panel == "range") "" else "range" }, ink = Night.Ink)
            }
            AnimatedVisibility(panel == "range") {
                var r by remember { mutableStateOf(1f..all.size.toFloat()) }
                Column {
                    Say("From ${r.start.roundToInt()} to ${r.endInclusive.roundToInt()}", Night.Ink, weight = FontWeight.SemiBold)
                    RangeSlider(r, { r = it; picked = Selection.range(all, emptySet(), it.start.roundToInt(), it.endInclusive.roundToInt()) }, valueRange = 1f..all.size.toFloat())
                }
            }
            LazyVerticalGrid(GridCells.Fixed(if (side) 6 else 3), Modifier.weight(1f), grid, contentPadding = PaddingValues(bottom = 130.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(shown, { it.index }) { e ->
                    val on = e.index in picked
                    Tap({ haptic.performHapticFeedback(HapticFeedbackType.SegmentTick); picked = if (on) picked - e.index else picked + e.index }, Modifier.animateItem()) {
                        val dim by animateFloatAsState(if (on) 1f else .62f, label = "dim")
                        val edge by animateDpAsState(if (on) 3.dp else 0.dp, label = "edge")
                        val accent = LocalLook.current.accent.color
                        Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(rounded(22.dp)).then(if (edge > 0.dp) Modifier.border(edge, accent, rounded(22.dp)) else Modifier)) {
                            Picture(listOfNotNull(e.thumb ?: faces.of(e.url)?.image), e.url, Modifier.fillMaxSize().graphicsLayer { alpha = dim }, loading = e.url in faces.looking)
                            Shade(.85f)
                            Text(names[e.index]?.ifBlank { null } ?: "Number ${e.index}", Modifier.align(Alignment.BottomStart).padding(10.dp), if (on) Night.Ink else Color(0xFFC9D2DF), fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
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
