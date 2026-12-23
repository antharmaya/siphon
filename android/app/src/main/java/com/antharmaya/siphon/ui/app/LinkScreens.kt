package com.antharmaya.siphon.ui.app

import androidx.compose.ui.platform.LocalContext
import com.antharmaya.siphon.engine.PhoneFit
import com.antharmaya.siphon.model.Quality
import com.antharmaya.siphon.model.Phone
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.Role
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
import com.antharmaya.siphon.model.Option
import com.antharmaya.siphon.model.Picks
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
        is LinkLook.Offer -> LinkFacts(look.title ?: peek?.title, look.picture ?: peek?.image, look.line ?: "Take what you came for from $host", LibraryItem.Kind.PHOTO, false)
        is LinkLook.Gone -> LinkFacts(peek?.title, peek?.image, look.why, LibraryItem.Kind.FILE, false)
        LinkLook.Empty -> LinkFacts(peek?.title, peek?.image, "Nothing to download here. Open the page to catch what plays.", LibraryItem.Kind.FILE, false)
        LinkLook.Doubted -> LinkFacts(peek?.title, peek?.image, "$host isn't sure this phone is a person and holds back for now. Try in a few minutes, or change between Wi-Fi and mobile data", LibraryItem.Kind.VIDEO, false)
        LinkLook.Locked -> LinkFacts(peek?.title, peek?.image, "$host wants you signed in to see this", LibraryItem.Kind.VIDEO, false)
        is LinkLook.Post -> LinkFacts(look.title ?: peek?.title, look.pieces.firstOrNull()?.picture ?: peek?.image, postLine(look) + ", from $host", LibraryItem.Kind.PHOTO, false)
        is LinkLook.Collection -> LinkFacts(look.title ?: peek?.title, look.thumb ?: peek?.image, "${count(look)}${total(look)}, from $host" + if (look.entries.firstOrNull()?.kind == "song") "\nThey only play in their own app. They are open elsewhere too." else "", if (look.noun == "files") LibraryItem.Kind.FILE else if (look.noun == "tracks") LibraryItem.Kind.SOUND else LibraryItem.Kind.VIDEO, false)
        else -> LinkFacts(peek?.title, peek?.image, if (busy && com.antharmaya.siphon.engine.sites.Magnets.isOne(url)) "Asking people what's inside it" else if (busy) "Looking at $host" else "From $host. What's in it shows once it starts", LibraryItem.Kind.VIDEO, busy)
    }
}

private fun count(c: LinkLook.Collection) = if (c.entries.size == 1) "One ${c.noun.removeSuffix("s")}" else "${c.entries.size}${if (c.truncated) " or more" else ""} ${c.noun}"
private fun total(c: LinkLook.Collection) = c.entries.sumOf { it.size ?: 0 }.takeIf { it > 0 }?.let { ", ${SiphonFormatters.formatBytes(it)}" }.orEmpty()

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
    onBrowse: (String) -> Unit = {},
    /** Every entry of a list of files, each as its own download. */
    onAll: (GrabOptions, LinkLook.Collection) -> Unit = { _, _ -> },
    /** Asks for a torrent file from the phone and gives the link that stands for it. */
    onOpenFile: ((String) -> Unit) -> Unit = {},
    /** Already found by the browser: shown as it is, with no second look. */
    known: LinkLook? = null,
) {
    var typed by rememberSaveable { mutableStateOf(initialUrl) }
    val url = SiphonFormatters.extractUrlFromShareText(typed)
    var look by remember { mutableStateOf(known) }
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
        if (known != null && typed == initialUrl) { look = known; return@LaunchedEffect }
        look = null
        if (url == null) return@LaunchedEffect
        if (typed != initialUrl) delay(450)
        val id = "look-${System.nanoTime() % 1_000_000_000}"
        var done = false
        look = LinkLook.Looking
        try { look = onLook(url, headers, id); done = true } finally { if (!done) onCancelLook(id) }
    }

    val facts = linkFacts(url.orEmpty(), look, peek)
    val offer = look as? LinkLook.Offer
    var taken by rememberSaveable(url) { mutableStateOf(0) }
    val option = offer?.options?.getOrNull(taken)
    val shown = option?.look ?: look // what "Download" is about
    val many = (shown as? LinkLook.Collection)?.takeIf { it.entries.isNotEmpty() }
    val post = shown as? LinkLook.Post
    val pieces = post?.pieces.orEmpty()
    // Offer only what fits what was found. Until that's known, nothing is assumed.
    val single = shown as? LinkLook.Single
    val clip = (single != null && !single.sound) || (many != null && many.noun == "videos")
    val held = many?.takeIf { it.noun == "files" }
    val plays = clip || single != null || (many != null && held == null) || look == LinkLook.Unknown
    val torrent = many?.pieceOf == Picks.TORRENT
    val here = torrent || com.antharmaya.siphon.engine.sites.Magnets.isOne(url.orEmpty()) || SiphonFormatters.host(url.orEmpty()) == "mega.nz" // only this phone can open these yet
    val spots = places(state).filter { !here || onPhone(it.id) }
    val side = sideways()
    fun options() = GrabOptions(
        url = many?.link ?: option?.url ?: url.orEmpty(), destination = if (here && !onPhone(dest)) "device" else dest, preset = preset, audioOnly = offer?.song != null || audio && (clip || look == LinkLook.Unknown), reviewFirst = review && plays, sponsorBlock = sponsor && plays,
        section = section.trim().takeIf { it.isNotBlank() && plays }, headers = headers + listOfNotNull(option?.referer?.let { "Referer" to it }), engineMode = engine, id = jobId, title = (option?.look as? LinkLook.File)?.name ?: facts.title, thumb = facts.picture,
        formatSelector = if (offer?.song != null) Picks.SONG else if (torrent) Picks.TORRENT else post?.engine?.takeIf { onPhone(dest) }, pieces = post?.pieces?.size?.takeIf { !post.truncated }, author = offer?.song ?: post?.author, links = post?.takeIf { it.declared }?.pieces?.map { it.url }.orEmpty(),
    )

    val slides = rememberPagerState { pieces.size.coerceAtLeast(1) }
    Box(Modifier.fillMaxSize().background(Night.Bg)) {
        if (url != null) Box((if (side) Modifier.fillMaxWidth(.42f).fillMaxHeight() else Modifier.fillMaxWidth().height(450.dp)).clipToBounds()) {
            Middle(facts, pieces, slides, jobId, if (side) 152.dp else 196.dp, if (audio && clip) LibraryItem.Kind.SOUND else facts.kind, facts.badge(look, audio && clip), look == LinkLook.Locked, Modifier.fillMaxWidth().fillMaxHeight(if (side) 1f else .96f))
            Box(Modifier.matchParentSize().background(if (side) Brush.horizontalGradient(.72f to Color.Transparent, 1f to Night.Bg) else Brush.verticalGradient(0f to Color.Black.copy(alpha = .5f), .2f to Color.Transparent, .7f to Color.Transparent, .95f to Night.Bg)))
        }
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding().padding(horizontal = 20.dp)) {
            Row(Modifier.padding(top = 12.dp).fillMaxWidth(if (side) .4f else 1f), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                RoundButton(R.drawable.ph_x, "Close", onClose, bg = Color.Black.copy(alpha = .72f))
                if (pieces.size > 1) Text("${slides.currentPage + 1} of ${pieces.size}", Modifier.clip(rounded(20.dp)).background(Color.Black.copy(alpha = .72f)).padding(16.dp, 10.dp), Night.Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            }
            // The words sit at the bottom and scroll when they need to; the button never leaves the screen.
            Column((if (side) Modifier.align(Alignment.End).fillMaxWidth(.55f) else Modifier.fillMaxWidth()).weight(1f), Arrangement.Bottom) {
                Column(Modifier.fillMaxWidth().weight(1f, fill = false).grows().verticalScroll(rememberScrollState()), Arrangement.spacedBy(14.dp)) {
                    if (url == null) {
                        Big("Where is it?")
                        Field(typed, { typed = it }, "Paste or type the link", focus = true, keyboard = KeyboardType.Uri)
                        SmallButton("Open a torrent file", { onOpenFile { typed = it } }, ink = Night.Ink)
                    } else {
                        Column {
                            Big(facts.title ?: SiphonFormatters.host(url), if (side) 24.sp else 30.sp)
                            Gap(6.dp)
                            Say(facts.line, size = 17.sp, modifier = Modifier.grows().semantics { liveRegion = LiveRegionMode.Polite })
                        }
                        if (offer?.song != null) Say("Found in open places. The likeliest one is chosen.", size = 15.sp)
                        if (offer != null) Offers(offer.options, taken) { taken = it; panel = "" }
                        if (clip) SegBar(listOf(false to "Video", true to "Just the sound"), audio, { audio = it })
                        if (look != LinkLook.Empty) Column {
                            if (clip && !audio) {
                                Line(R.drawable.ph_sliders_horizontal, Quality.name(preset), Quality.good(preset, phone), panel == "quality") { panel = if (panel == "quality") "" else "quality" }
                                Panel(panel == "quality") { Qualities(preset, phone) { preset = it; panel = "" } }
                            }
                            val place = spots.firstOrNull { it.id == dest } ?: spots[0]
                            Line(place.icon, "Saves to ${place.on.removePrefix("on ").removePrefix("in ")}", place.line, panel == "place", spots.size > 1) { panel = if (panel == "place") "" else "place" }
                            Panel(panel == "place") { Tiles(spots, dest) { dest = it; panel = "" } }
                            if (torrent) Say("While it arrives you also share it: others in the torrent can see this phone's internet address. That stops once it's here.", size = 14.5.sp, modifier = Modifier.padding(top = 8.dp))
                            if (plays && offer?.song == null) {
                                Line(R.drawable.ph_gear_six, "More", moreLine(review, sponsor, section, engine), panel == "more") { panel = if (panel == "more") "" else "more" }
                                Panel(panel == "more") {
                                    if (look == LinkLook.Unknown) Toggle("Just the sound", "Keep only the sound, if it turns out to be a video.", audio) { audio = it }
                                    Toggle("Pick the exact quality", SettingHelp.REVIEW_FIRST, review) { review = it }
                                    Toggle("Skip sponsors", SettingHelp.SPONSORBLOCK, sponsor) { sponsor = it }
                                    Gap(8.dp)
                                    Field(section, { section = it }, "Only a part, like 0:30-1:45")
                                    if (onPhone(dest)) { Gap(12.dp); Say(SettingHelp.RESOLVER, size = 14.sp); Gap(6.dp); SegBar(listOf(LocalEngineMode.AUTO to "Auto", LocalEngineMode.YTDLP to "yt-dlp", LocalEngineMode.DIRECT to "Direct"), engine, { engine = it }) }
                                }
                            }
                        }
                    }
                }
                Gap(12.dp)
                if (look == LinkLook.Locked) MainButton("Sign in to ${SiphonFormatters.host(url.orEmpty())}", { onSignIn(url.orEmpty()) }, icon = R.drawable.ph_sign_in, bg = Night.Warn, ink = Color(0xFF2A1F05))
                else if (look == LinkLook.Empty) MainButton("Open the page", { onBrowse(url.orEmpty()) }, icon = R.drawable.ph_globe_simple)
                else MainButton(
                    when {
                        held?.entries?.size == 1 -> "Download"
                        many != null -> "Choose from ${many.entries.size}"
                        post?.truncated == true -> "Download everything"
                        post != null && post.pieces.size > 1 -> "Download all ${post.pieces.size}"
                        look == LinkLook.Doubted -> "Try anyway"
                        review && plays -> "See the qualities"
                        dest != "device" -> "Download ${places(state).firstOrNull { it.id == dest }?.on.orEmpty()}"
                        offer?.song != null -> "Download from there"
                        else -> "Download"
                    },
                    { haptic.performHapticFeedback(HapticFeedbackType.Confirm); if (held?.entries?.size == 1) { if (torrent) onGet(options()) else onAll(options(), held) } else if (many != null) onChoose(options(), many) else onGet(options()) }, enabled = url != null && look !is LinkLook.Gone,
                )
                if (held != null && held.entries.size > 1) SmallLink("Download all ${held.entries.size}") { if (torrent) onGet(options()) else onAll(options(), held) }
                else if (many != null && many.entries.first().kind == "song") SmallLink("Download all ${many.entries.size} from there") { onGet(options().copy(playlist = true, audioOnly = true, formatSelector = Picks.SONG_BEST)) }
                else if (many != null && held == null) SmallLink(if (many.truncated) "Download every one, however many" else "Download all ${many.entries.size}") { onGet(options().copy(playlist = true)) }
                if (look == LinkLook.Locked) SmallLink("Try without signing in") { onGet(options()) }
                if (look == LinkLook.Doubted) SmallLink("Sign in to ${SiphonFormatters.host(url.orEmpty())} instead") { onSignIn(url.orEmpty()) }
                if (look == LinkLook.Empty) SmallLink("Try anyway") { onGet(options()) }
                if (post != null && post.pieces.size > 1) SmallLink("Choose which") { onChoose(options().copy(formatSelector = null), post.choices(url.orEmpty())) }
                Gap(10.dp)
            }
        }
    }
}

/** One short word for what it is, under its picture. Null while that isn't known. */
private fun LinkFacts.badge(look: LinkLook?, audio: Boolean): String? = when (look) {
    is LinkLook.Single -> if (look.live) "Live" else if (look.sound) "Track" else if (audio) "Sound" else "Video"
    is LinkLook.Collection -> if (look.entries.size == 1) "One ${look.noun.removeSuffix("s")}" else "${look.entries.size}${if (look.truncated) "+" else ""} ${look.noun}"
    is LinkLook.File -> null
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
        val type = facts.title?.takeIf { facts.kind == LibraryItem.Kind.FILE && badge == null }?.let(::extension)
        when {
            type != null -> Text(type, color = Night.Ink, fontSize = with(LocalDensity.current) { (size / (type.length + 1f) * 1.25f).coerceAtMost(size * .34f).toSp() }, fontWeight = FontWeight.Bold, letterSpacing = (-.02).em, maxLines = 1)
            facts.picture != null || kind == LibraryItem.Kind.SOUND -> Picture(listOfNotNull(facts.picture), jobId, Modifier.fillMaxSize(), kind)
            else -> Ic(if (badge == null) R.drawable.ph_globe_simple else if (locked) R.drawable.ph_sign_in else if (kind == LibraryItem.Kind.FILE) R.drawable.ph_files else R.drawable.ph_play, null, size * .3f, Night.Muted)
        }
    }
    androidx.compose.animation.AnimatedVisibility(badge != null, Modifier.offset(y = size / 2), scaleIn(spring(.6f, 420f)) + fadeIn(), fadeOut()) {
        var last by remember { mutableStateOf("") }
        if (badge != null) last = badge
        Text(last, Modifier.clip(rounded(20.dp)).background(Night.Ink).padding(16.dp, 7.dp), Color.Black, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    }
}

/** What a place holds, each in a line of its own; one is taken. */
@Composable
private fun Offers(options: List<Option>, taken: Int, onPick: (Int) -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    val accent = LocalLook.current.accent.color
    options.forEachIndexed { i, o ->
        val on = i == taken
        Tap({ onPick(i) }, Modifier.fillMaxWidth().semantics { selected = on; role = Role.RadioButton }) {
            Row(Modifier.fillMaxWidth().clip(rounded(24.dp)).background(if (on) Night.PanelHigh else Night.Panel).then(if (on) Modifier.border(2.dp, accent, rounded(24.dp)) else Modifier).padding(16.dp, 12.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                Ic(when (o.kind) { Option.Kind.PROJECT -> R.drawable.ph_folder_simple; Option.Kind.APP -> R.drawable.ph_package; Option.Kind.FILES -> R.drawable.ph_files; Option.Kind.FILE -> R.drawable.ph_file; Option.Kind.PICTURES -> R.drawable.ph_images_square; Option.Kind.VIDEO -> R.drawable.ph_play; Option.Kind.SONG -> R.drawable.ph_music_note }, null, 26.dp, if (on) accent else Night.Muted)
                Column(Modifier.weight(1f)) {
                    Text(o.name, color = Night.Ink, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Say(o.line, size = 14.5.sp, maxLines = 2)
                }
                Box(Modifier.size(26.dp).clip(CircleShape).background(if (on) accent else Night.PanelHigh), Alignment.Center) { if (on) Ic(R.drawable.ph_check_bold, "Chosen", 15.dp, Color.Black) }
            }
        }
    }
}

private fun moreLine(review: Boolean, sponsor: Boolean, section: String, engine: LocalEngineMode): String =
    listOfNotNull("exact quality".takeIf { review }, "skips sponsors".takeIf { sponsor }, section.trim().takeIf { it.isNotEmpty() }?.let { "only $it" }, engine.id.takeIf { engine != LocalEngineMode.AUTO })
        .joinToString(", ").replaceFirstChar { it.uppercase() }.ifEmpty { "Only a part, exact quality, sponsors" }

/** A place files can land, from what is really connected. */
data class Place(val id: String, val name: String, val on: String, val line: String, val icon: Int)

/** The phone does the work itself: the files stay on it, or go on from it to a place of the person's own. */
fun onPhone(destination: String) = destination == "device" || destination.startsWith("place:")

fun places(state: SiphonUiState): List<Place> = buildList {
    add(Place("device", "This phone", "on this phone", "In Downloads, in the Siphon folder", R.drawable.ph_device_mobile))
    state.ownPlaces.forEach { p -> add(Place("place:${p.id}", p.name, "in ${p.name}", "And a copy stays on this phone", Places.icon(p))) }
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
fun Line(icon: Int, title: String, sub: String, open: Boolean, change: Boolean = true, onClick: () -> Unit) = Tap(if (change) onClick else ({}), Modifier.fillMaxWidth()) {
    Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(vertical = 6.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        Ic(icon, null, 26.dp, Night.Live)
        Column(Modifier.weight(1f)) {
            Text(title, color = Night.Ink, fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Say(sub, size = 14.5.sp, maxLines = 2)
        }
        if (change) Text(if (open) "Close" else "Change", color = LocalLook.current.accent.color, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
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
        Tap({ onPick(p) }, Modifier.fillMaxWidth().semantics { this.selected = on; role = Role.RadioButton }) {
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
                    Box(Modifier.fillMaxWidth().height(54.dp).clip(rounded(27.dp)).background(if (on) Night.Ink else Night.PanelHigh), Alignment.Center) { Text(label, color = if (on) Color.Black else Night.Ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold) }
                }
            }
        }
    }
}

@Composable
fun Toggle(title: String, help: String, on: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) = Row(Modifier.fillMaxWidth().toggleable(on, enabled = enabled, role = Role.Switch, onValueChange = onChange).padding(vertical = 8.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
    // The whole row switches it, and is read as one thing.
    Column(Modifier.weight(1f)) { Text(title, color = if (enabled) Night.Ink else Night.Muted, fontSize = 17.sp, fontWeight = FontWeight.SemiBold); Say(help, size = 14.5.sp) }
    Switch(on, null, enabled = enabled)
}

@Composable
fun Field(value: String, onChange: (String) -> Unit, hint: String, modifier: Modifier = Modifier, focus: Boolean = false, keyboard: KeyboardType = KeyboardType.Text, /** The hint moves up and stays once something is typed. */ named: Boolean = false, onDone: (() -> Unit)? = null) {
    val f = remember { FocusRequester() }
    if (focus) LaunchedEffect(Unit) { delay(260); runCatching { f.requestFocus() } }
    OutlinedTextField(value, onChange, modifier.fillMaxWidth().focusRequester(f), placeholder = if (named) null else ({ Say(hint) }), label = if (named) ({ Text(hint, color = Night.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis) }) else null, singleLine = true, visualTransformation = if (keyboard == KeyboardType.Password) androidx.compose.ui.text.input.PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None, shape = rounded(24.dp),
        keyboardOptions = KeyboardOptions(keyboardType = keyboard, imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { onDone?.invoke(); defaultKeyboardAction(ImeAction.Done) }))
}

@Composable
fun SmallLink(text: String, onClick: () -> Unit) = Tap(onClick, Modifier.fillMaxWidth()) { Text(text, Modifier.align(Alignment.Center).padding(14.dp), Night.Ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold) }

/** Pick from a playlist by touching the pictures; the ones left out go grey. */
/** One file in a list: its type or picture, its name, and where it sits. */
@Composable
private fun FileRow(e: LinkLook.Entry, on: Boolean) {
    val accent = LocalLook.current.accent.color
    val path = e.title ?: "File ${e.index}"
    Row(Modifier.fillMaxWidth().clip(rounded(22.dp)).background(if (on) Night.PanelHigh else Night.Panel).then(if (on) Modifier.border(2.dp, accent, rounded(22.dp)) else Modifier).padding(10.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        Box(Modifier.size(54.dp).clip(rounded(15.dp)).background(Night.Bg), Alignment.Center) {
            if (e.thumb != null) Picture(listOf(e.thumb), e.url, Modifier.fillMaxSize()) else Text(extension(path) ?: "FILE", color = Night.Ink, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        }
        Column(Modifier.weight(1f)) {
            Text(path.substringAfterLast('/'), color = Night.Ink, fontSize = 16.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            listOfNotNull(e.size?.takeIf { it > 0 }?.let(SiphonFormatters::formatBytes), path.substringBeforeLast('/', "").takeIf { it.isNotEmpty() }?.let { "in $it" }).takeIf { it.isNotEmpty() }?.let { Say(it.joinToString(", "), size = 14.sp, maxLines = 1) }
        }
        Box(Modifier.size(26.dp).clip(CircleShape).background(if (on) accent else Night.PanelHigh), Alignment.Center) { if (on) Ic(R.drawable.ph_check_bold, "Picked", 15.dp, Color.Black) }
    }
}

/** What stands behind a card of an album: a video says so, with its length when the page gave it. */
@Composable
private fun KindTag(e: LinkLook.Entry, modifier: Modifier) {
    val (icon, word) = when (e.kind) { "video" -> R.drawable.ph_play_fill to "Video"; "picture" -> R.drawable.ph_image to "Picture"; "sound" -> R.drawable.ph_music_note to "Sound"; "file" -> R.drawable.ph_file to "File"; else -> return }
    val long = LinkLooks.formatDuration(e.durationSec)
    Row(modifier.clip(rounded(13.dp)).background(Color.Black.copy(alpha = .72f)).padding(horizontal = 8.dp, vertical = 5.dp), Arrangement.spacedBy(5.dp), Alignment.CenterVertically) {
        Ic(icon, word, 14.dp, Night.Ink)
        if (long.isNotEmpty()) Text(long, color = Night.Ink, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    }
}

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
    val rows = look.noun == "files" // names matter more than faces
    val length = if (rows || all.any { it.kind != null && it.size != null }) chosen.sumOf { it.size ?: 0L }.takeIf { it > 0 }?.let(SiphonFormatters::formatBytes).orEmpty() else LinkLooks.formatDuration(chosen.sumOf { it.durationSec ?: 0.0 })
    val names = remember(whole) { Titles.short(all.map { it.title }).zip(all) { n, e -> e.index to n }.toMap() }
    val grid = rememberLazyGridState()
    val side = sideways()
    val about = look.title?.let { "$it, ${all.size} ${look.noun}" + if (coming) ", more on the way" else if (whole.truncated) " or more" else "" }
    // Fetch the pictures a listing came without: what's picked first, then what's on screen.
    if (!rows) LaunchedEffect(whole, picked) { onWant(all.filter { it.index in picked && it.thumb == null && it.referer == null }.take(60).map { it.url }) }
    if (!rows) LaunchedEffect(whole, shown) {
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
                val films = remember(whole) { all.filter { it.kind == "video" }.map { it.index }.toSet() }
                if (films.isNotEmpty() && films.size < all.size) SmallButton("Videos", { picked = films }, ink = Night.Ink)
                if (all.size > 3 && look.noun != "pictures" && (films.isEmpty() || films.size == all.size)) SmallButton("From, to", { panel = if (panel == "range") "" else "range" }, ink = Night.Ink)
            }
            AnimatedVisibility(panel == "range") {
                var r by remember { mutableStateOf(1f..all.size.toFloat()) }
                Column {
                    Say("From ${r.start.roundToInt()} to ${r.endInclusive.roundToInt()}", Night.Ink, weight = FontWeight.SemiBold)
                    RangeSlider(r, { r = it; picked = Selection.range(all, emptySet(), it.start.roundToInt(), it.endInclusive.roundToInt()) }, valueRange = 1f..all.size.toFloat())
                }
            }
            LazyVerticalGrid(GridCells.Fixed(if (rows) (if (side) 2 else 1) else if (side) 6 else 3), Modifier.weight(1f).fadesUnder { grid.canScrollBackward }, grid, contentPadding = PaddingValues(bottom = 130.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(shown, { it.index }) { e ->
                    val on = e.index in picked
                    Tap({ haptic.performHapticFeedback(HapticFeedbackType.SegmentTick); picked = if (on) picked - e.index else picked + e.index }, slides()) {
                        val dim by animateFloatAsState(if (on) 1f else .62f, label = "dim")
                        val edge by animateDpAsState(if (on) 3.dp else 0.dp, label = "edge")
                        val accent = LocalLook.current.accent.color
                        if (rows) FileRow(e, on) else Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(rounded(22.dp)).then(if (edge > 0.dp) Modifier.border(edge, accent, rounded(22.dp)) else Modifier)) {
                            Picture(listOfNotNull(e.thumb ?: faces.of(e.url)?.image), e.url, Modifier.fillMaxSize().graphicsLayer { alpha = dim }, loading = e.url in faces.looking)
                            Shade(.85f)
                            Text(names[e.index]?.ifBlank { null } ?: "Number ${e.index}", Modifier.align(Alignment.BottomStart).padding(10.dp), if (on) Night.Ink else Color(0xFFC9D2DF), fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            if (e.kind != null) KindTag(e, Modifier.align(Alignment.TopStart).padding(8.dp))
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
                when { chosen.isEmpty() -> "Tap the ones you want"; where != null -> "Download ${chosen.size} $where"; chosen[0].kind == "song" -> "Download ${chosen.size} from there"; length.isEmpty() -> "Download ${chosen.size}"; else -> "Download ${chosen.size}, $length" },
                { haptic.performHapticFeedback(HapticFeedbackType.Confirm); onGet(GroupPick(look.title?.takeIf { it.isNotBlank() } ?: "Playlist", chosen)) }, enabled = chosen.isNotEmpty(),
            )
        }
    }
}
