package com.antharmaya.siphon.ui.app

import com.antharmaya.siphon.model.row
import com.antharmaya.siphon.model.say
import com.antharmaya.siphon.model.sayMany
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.antharmaya.siphon.BuildConfig
import com.antharmaya.siphon.R
import com.antharmaya.siphon.data.SiphonPrefs
import com.antharmaya.siphon.model.Choices
import com.antharmaya.siphon.model.HomeFeed
import com.antharmaya.siphon.model.JobOrigin
import com.antharmaya.siphon.model.JobProgress
import com.antharmaya.siphon.model.Quality
import com.antharmaya.siphon.model.SettingHelp
import com.antharmaya.siphon.model.SiphonPreset
import com.antharmaya.siphon.model.UnifiedJob
import com.antharmaya.siphon.ui.engine.Streams
import com.antharmaya.siphon.ui.engine.rememberClock
import com.antharmaya.siphon.ui.engine.rgb
import com.antharmaya.siphon.ui.theme.Accent
import com.antharmaya.siphon.ui.theme.Beside
import com.antharmaya.siphon.ui.theme.Corners
import com.antharmaya.siphon.ui.theme.Hand
import com.antharmaya.siphon.ui.theme.HomeStyle
import com.antharmaya.siphon.ui.theme.LocalLook
import com.antharmaya.siphon.ui.theme.Look
import com.antharmaya.siphon.ui.theme.Motion
import com.antharmaya.siphon.ui.theme.Night
import com.antharmaya.siphon.ui.theme.Pace
import java.time.LocalDate
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import com.antharmaya.siphon.ui.engine.rememberStill
import kotlinx.coroutines.launch

enum class SettingsPart(private val word: Int) { LOOK(R.string.part_look), DOWNLOADS(R.string.part_downloads), FILES(R.string.files), ENGINES(R.string.part_engines); val label get() = say(word) }

/**
 * Everything that can be changed, in four parts. Each has its effect above it, live: the real Home in
 * small, the lanes downloads run in, the folder and name a file will get.
 */
@Composable
fun SettingsScreen(
    look: Look, onLook: (Look) -> Unit, prefs: SiphonPrefs, jobs: List<UnifiedJob>, engines: String, updating: Boolean,
    onUpdate: () -> Unit, onClearList: () -> Unit, onForgetSignIns: () -> Unit, onChanged: () -> Unit, onBack: () -> Unit, first: SettingsPart = SettingsPart.LOOK, onLicences: () -> Unit = {}, onChooseKey: () -> Unit = {},
    /** There is a vault to keep copies in. */
    vault: Boolean = false,
) {
    val pager = rememberPagerState(first.ordinal) { SettingsPart.entries.size }
    val scope = rememberCoroutineScope()
    val still = rememberStill()
    var c by remember { mutableStateOf(prefs.choices) }
    fun set(n: Choices) { c = n; prefs.choices = n; onChanged() }
    val side = sideways()
    val scrolls = SettingsPart.entries.map { rememberScrollState() }
    val preview = @Composable { p: SettingsPart, m: Modifier ->
        Box(m, Alignment.Center) {
            when (p) {
                SettingsPart.LOOK -> SmallHome(look, jobs)
                SettingsPart.DOWNLOADS -> Lanes(c)
                SettingsPart.FILES -> WhereItLands(c)
                SettingsPart.ENGINES -> Together()
            }
        }
    }
    val controls = @Composable { p: SettingsPart ->
        when (p) {
            SettingsPart.LOOK -> LookPart(look, prefs, onLook)
            SettingsPart.DOWNLOADS -> DownloadsPart(prefs, c, ::set)
            SettingsPart.FILES -> FilesPart(prefs, vault, c, ::set, onChooseKey)
            SettingsPart.ENGINES -> { EnginesPart(prefs, engines, updating, onUpdate, onClearList, onForgetSignIns); Gap(18.dp); SmallButton(say(R.string.made_of), onLicences, ink = Night.Ink) }
        }
    }
    Column(Modifier.fillMaxSize().background(Night.Bg).statusBarsPadding()) {
        Row(Modifier.padding(20.dp, 12.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) { RoundButton(R.drawable.ph_arrow_left, say(R.string.back), onBack); Big(say(R.string.settings), 26.sp) }
        SegBar(
            SettingsPart.entries.map { it to it.label }, SettingsPart.entries[pager.targetPage], { p -> scope.launch { if (still) pager.scrollToPage(p.ordinal) else pager.animateScrollToPage(p.ordinal) } },
            Modifier.padding(horizontal = 20.dp), at = { pager.currentPage + pager.currentPageOffsetFraction },
        )
        HorizontalPager(pager, Modifier.weight(1f).fadesUnder { scrolls[pager.currentPage].canScrollBackward }, key = { it }) { n ->
            val p = SettingsPart.entries[n]
            // Sideways there is room for both; upright the preview goes up with the page, so nothing slides under it.
            if (side) Row(Modifier.fillMaxSize().padding(horizontal = 20.dp), Arrangement.spacedBy(24.dp)) {
                preview(p, Modifier.weight(.42f).fillMaxHeight().padding(vertical = 14.dp))
                Column(Modifier.weight(.58f).verticalScroll(scrolls[n]).grows()) { controls(p); Gap(28.dp); Box(Modifier.navigationBarsPadding()) }
            } else Column(Modifier.fillMaxSize().verticalScroll(scrolls[n]).padding(horizontal = 20.dp).grows()) {
                preview(p, Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 4.dp).height(286.dp))
                controls(p)
                Gap(28.dp)
                Box(Modifier.navigationBarsPadding())
            }
        }
    }
}

@Composable
private fun Label(text: String, value: String? = null) = Row(Modifier.fillMaxWidth().padding(top = 20.dp, bottom = 10.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
    Section(text)
    if (value != null) Say(value, LocalLook.current.accent.color, 15.sp, FontWeight.SemiBold)
}

// ---- look

/** The language Siphon speaks, each written in itself: whoever is lost in the wrong one still finds their own. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun LanguageRow() {
    val context = androidx.compose.ui.platform.LocalContext.current
    var open by remember { mutableStateOf(false) }
    val picked = remember(open, com.antharmaya.siphon.ui.theme.tongue()) { com.antharmaya.siphon.model.Words.picked(context) }
    val names = com.antharmaya.siphon.model.Words.LANGUAGES
    Tap({ open = true }, Modifier.fillMaxWidth()) { Label(say(R.string.language), names.firstOrNull { it.first == picked }?.second ?: say(R.string.language_phone)) }
    if (open) androidx.compose.material3.ModalBottomSheet({ open = false }, sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Night.Panel) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
            (listOf("" to say(R.string.language_phone)) + names).forEach { (tag, name) ->
                Tap({ open = false; com.antharmaya.siphon.model.Words.pick(context, tag) }, Modifier.fillMaxWidth().semantics { selected = tag == picked; role = Role.RadioButton }) {
                    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                        Text(name, color = if (tag == picked) LocalLook.current.accent.color else Night.Ink, fontSize = 18.sp, lineHeight = 26.sp, fontWeight = if (tag == picked) FontWeight.SemiBold else FontWeight.Medium)
                        if (tag == picked) Ic(R.drawable.ph_check_bold, null, 20.dp, LocalLook.current.accent.color)
                    }
                }
            }
        }
    }
}

@Composable
private fun LookPart(look: Look, prefs: SiphonPrefs, onLook: (Look) -> Unit) = Column {
    LanguageRow()
    Label(say(R.string.colour), look.accent.label)
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
        Accent.entries.forEach { a ->
            Tap({ onLook(look.copy(accent = a)) }, Modifier.semantics { contentDescription = a.label; selected = a == look.accent; role = Role.RadioButton }) {
                Box(Modifier.size(54.dp).clip(CircleShape).then(if (a == look.accent) Modifier.border(4.dp, Night.Ink, CircleShape) else Modifier).padding(if (a == look.accent) 8.dp else 4.dp).clip(CircleShape).background(a.color))
            }
        }
    }
    Label(say(R.string.home))
    SegBar(HomeStyle.entries.map { it to it.label }, look.home, { onLook(look.copy(home = it)) })
    Label(say(R.string.beside_paste))
    SegBar(Beside.entries.map { it to it.label }, look.beside, { onLook(look.copy(beside = it)) })
    Label(say(R.string.which_side))
    SegBar(Hand.entries.map { it to it.label }, look.hand, { onLook(look.copy(hand = it)) })
    Label(say(R.string.playing_speed))
    SegBar(Pace.entries.map { it to it.label }, look.pace, { onLook(look.copy(pace = it)) })
    Say(if (look.pace == Pace.WHEEL) say(R.string.wheel_line) else say(R.string.film_line), size = 14.5.sp, modifier = Modifier.padding(6.dp, 8.dp))
    Label(say(R.string.corners))
    SegBar(Corners.entries.map { it to it.label }, look.corners, { onLook(look.copy(corners = it)) })
    Label(say(R.string.movement))
    SegBar(Motion.entries.map { it to it.label }, look.motion, { onLook(look.copy(motion = it)) })
}

/** The real Home, drawn small, with this phone's own downloads or a few made-up ones. It can't be tapped. */
@Composable
private fun SmallHome(look: Look, jobs: List<UnifiedJob>) {
    val d = LocalDensity.current
    val feed = remember(jobs) { HomeFeed.of(jobs.filter { it.status != "error" }.take(5).let { own -> if (own.any { it.status == "active" }) own else listOf(sample("s0", say(R.string.sample_coming), "active", 62.0)) + own.ifEmpty { listOf(sample("s1", say(R.string.sample_night), "done"), sample("s2", say(R.string.sample_talk), "done", sound = true)) } }) }
    Box(Modifier.fillMaxSize().clearAndSetSemantics { }, Alignment.Center) {
        Box(Modifier.width(214.dp).fillMaxHeight().clip(RoundedCornerShape(30.dp)).border(2.dp, Night.Line, RoundedCornerShape(30.dp)).padding(2.dp).clip(RoundedCornerShape(28.dp))) {
            CompositionLocalProvider(LocalDensity provides Density(d.density * .54f, 1f), LocalLook provides look, LocalShared provides null, LocalVisibility provides null) {
                HomeScreen(feed, null, null, false, rememberLazyGridState(), null, onPaste = {}, onLibrary = {}, onConnections = {}, onYours = {}, onOpen = {}, bars = false) {}
            }
            Box(Modifier.matchParentSize().pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() } } })
        }
    }
}

private fun sample(id: String, title: String, status: String, percent: Double? = null, sound: Boolean = false) = UnifiedJob(
    origin = JobOrigin.LOCAL, key = id, id = id, url = "https://example.com/$id", status = status, stage = if (status == "active") "downloading" else null, title = title, subtitleSource = "On device",
    preset = "best", audioOnly = sound, found = emptyList(), tried = emptyList(), chosen = null, progress = percent?.let { JobProgress(it) }, size = null, remote = emptyList(), savedFiles = emptyList(),
    boxFiles = emptyList(), logs = emptyList(), added = LocalDate.now().toString() + "T08:00:00", finished = LocalDate.now().toString() + "T08:00:00".takeIf { status == "done" }.orEmpty(), category = null, tags = emptyList(), error = null,
)

// ---- downloads

@Composable
private fun DownloadsPart(prefs: SiphonPrefs, c: Choices, set: (Choices) -> Unit) = Column {
    var preset by remember { mutableStateOf(prefs.defaultPreset) }
    var sponsor by remember { mutableStateOf(prefs.defaultSponsorBlock) }
    Label(say(R.string.how_many), if (c.atOnce == 1) say(R.string.one_by_one) else say(R.string.n_together, c.atOnce))
    SegBar((1..Choices.MOST_AT_ONCE).map { it to "$it" }, c.atOnce, { set(c.copy(atOnce = it)) })
    Label(say(R.string.speed_each), if (c.limitKb == 0) say(R.string.speed_most) else say(R.string.speed_up_to, c.limitKb / 1024))
    SegBar(listOf(1024 to "1 MB", 2048 to "2 MB", 5120 to "5 MB", 0 to say(R.string.full)), c.limitKb, { set(c.copy(limitKb = it)) })
    Gap(12.dp)
    Toggle(say(R.string.only_wifi), say(R.string.only_wifi_line), c.wifiOnly) { set(c.copy(wifiOnly = it)) }
    Label(say(R.string.phone_allows))
    Allowed()
    var straight by remember { mutableStateOf(prefs.shareStraight) }
    Toggle(say(R.string.start_at_once), say(R.string.start_at_once_line), straight) { straight = it; prefs.shareStraight = it }
    Label(say(R.string.quality), Quality.name(preset))
    Qualities(preset, rememberPhone()) { preset = it; prefs.defaultPreset = it }
    Gap(8.dp)
    Toggle(say(R.string.subtitles), say(R.string.subtitles_line), c.subtitles) { set(c.copy(subtitles = it)) }
    Toggle(say(R.string.skip_sponsors), SettingHelp.SPONSORBLOCK, sponsor) { sponsor = it; prefs.defaultSponsorBlock = it }
}

/** Five lanes, as many of them open as downloads will run, at the pace the limit allows. */
@Composable
private fun Lanes(c: Choices) {
    val t = rememberClock("lanes", live = true)
    val open by animateFloatAsState(c.atOnce.toFloat(), tween(LocalLook.current.ms(420)), label = "lanes")
    val pace by animateFloatAsState(when (c.limitKb) { 0 -> 1f; 5120 -> .7f; 2048 -> .45f; else -> .28f }, tween(LocalLook.current.ms(420)), label = "pace")
    // Distance is added up, so changing the pace never makes a lane jump.
    val run = remember { floatArrayOf(0f, 0f) }
    Column(Modifier.fillMaxSize().clip(rounded(30.dp)).background(Night.Panel).padding(22.dp), Arrangement.SpaceBetween) {
        Canvas(Modifier.fillMaxWidth().weight(1f)) {
            val now = t.value
            run[1] += (now - run[0]).coerceIn(0f, .1f) * pace * .42f
            run[0] = now
            val n = Choices.MOST_AT_ONCE
            val gap = 12.dp.toPx()
            val h = (size.height - gap * (n - 1)) / n
            for (i in 0 until n) {
                val on = (open - i).coerceIn(0f, 1f)
                val y = i * (h + gap)
                val r = CornerRadius(h / 2)
                val col = Streams.LAGOON[i % 4]
                drawRoundRect(rgb(Streams.mix(0x1C2230, col, .16f * on)), Offset(0f, y), Size(size.width, h), r)
                if (on > 0f) {
                    val at = ((if (now == 0f) .3f else 0f) + run[1] + i * .23f) % 1.12f
                    drawRoundRect(rgb(col, on), Offset(0f, y), Size((size.width * at.coerceAtMost(1f)).coerceAtLeast(h), h), r)
                }
            }
        }
        Gap(16.dp)
        Text(listOfNotNull(sayMany(R.plurals.side_by_side, c.atOnce), if (c.wifiOnly) say(R.string.only_wifi_too) else null).row(), color = Night.Ink, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
    }
}

// ---- files

@Composable
private fun FilesPart(prefs: SiphonPrefs, hasVault: Boolean, c: Choices, set: (Choices) -> Unit, onChooseKey: () -> Unit) = Column {
    // First, since it is the one people look for: what the library shows.
    Gap(14.dp)
    GalleryToggle(prefs)
    Label(say(R.string.folders))
    SegBar(Choices.Folders.entries.map { it to it.label }, c.folders, { set(c.copy(folders = it)) })
    Say(when (c.folders) { Choices.Folders.ONE -> say(R.string.folders_one_long); Choices.Folders.KIND -> say(R.string.folders_kind_long); Choices.Folders.SITE -> say(R.string.folders_site_long) }, size = 14.5.sp, modifier = Modifier.padding(6.dp, 8.dp))
    Label(say(R.string.names))
    SegBar(Choices.Names.entries.map { it to it.label }, c.names, { set(c.copy(names = it)) })
    Say(if (c.names == Choices.Names.MAKER) say(R.string.names_maker_long) else say(R.string.names_title_long), size = 14.5.sp, modifier = Modifier.padding(6.dp, 8.dp))
    Say(say(R.string.files_stay), size = 14.5.sp, modifier = Modifier.padding(6.dp, 0.dp))
    if (hasVault) {
        var vault by remember { mutableStateOf(prefs.backupToVault) }
        Gap(10.dp)
        Toggle(say(R.string.vault_copy), SettingHelp.VAULT, vault) { vault = it; prefs.backupToVault = it }
    }
    BelowPart(prefs, onChooseKey)
}

/** The folder only its owner can open. Said here, once, in plain words; which picture is the key is never shown. */
@Composable
private fun BelowPart(prefs: SiphonPrefs, onChooseKey: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var key by remember { mutableStateOf(prefs.belowKey) }
    val full = remember(key) { com.antharmaya.siphon.data.Below.load(ctx).isNotEmpty() }
    Label(say(R.string.below_setting))
    Say(say(R.string.below_setting_line), size = 14.5.sp, modifier = Modifier.padding(6.dp, 0.dp, 6.dp, 10.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        SmallButton(if (key == null) say(R.string.below_choose) else say(R.string.below_choose_again), onChooseKey)
        if (key != null && !full) SmallButton(say(R.string.below_off), { prefs.belowKey = null; key = null }, ink = Night.Ink)
    }
    if (key != null && full) Say(say(R.string.below_off_first), size = 14.sp, modifier = Modifier.padding(6.dp, 8.dp))
}

/** The very folder and name three files would get. */
@Composable
private fun WhereItLands(c: Choices) = Column(Modifier.fillMaxSize().clip(rounded(30.dp)).background(Night.Panel).padding(22.dp), Arrangement.spacedBy(14.dp, Alignment.CenterVertically)) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Ic(R.drawable.ph_folder_simple, null, 26.dp, LocalLook.current.accent.color)
        Text(say(R.string.downloads_siphon), color = Night.Ink, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
    }
    listOf(
        Sample("video/mp4", "Living with a Visionary.mp4", "Sundance", "https://vimeo.com/1"), Sample("image/jpeg", "Spring studies.jpg", "Lois", "https://www.artstation.com/1"), Sample("audio/mp4", "Flickermood.m4a", "Forss", "https://soundcloud.com/1"),
    ).forEach { f ->
        val folder = c.folder(f.mime, f.name, f.url)
        Row(Modifier.padding(start = 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Box(Modifier.size(46.dp).clip(rounded(14.dp))) { Picture(emptyList(), f.name, Modifier.fillMaxSize(), com.antharmaya.siphon.data.LibraryItem.kindOf(f.mime, f.name)) }
            Column(Modifier.weight(1f)) {
                AnimatedContent(folder, label = "folder", transitionSpec = { fadeIn() togetherWith fadeOut() }) { Say(it.ifEmpty { say(R.string.no_folder) }, if (it.isEmpty()) Night.Muted else LocalLook.current.accent.color, 14.sp, FontWeight.SemiBold, maxLines = 1) }
                Text(if (c.names == Choices.Names.MAKER) "${f.maker} - ${f.name}" else f.name, color = Night.Ink, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

private class Sample(val mime: String, val name: String, val maker: String, val url: String)

// ---- engines

@Composable
private fun EnginesPart(prefs: SiphonPrefs, engines: String, updating: Boolean, onUpdate: () -> Unit, onClearList: () -> Unit, onForgetSignIns: () -> Unit) = Column {
    var signIn by remember { mutableStateOf(prefs.useInAppSignIn) }
    var cleared by remember { mutableStateOf(false) }
    var forgot by remember { mutableStateOf(false) }
    Gap(14.dp)
    MainButton(if (updating) say(R.string.engines_looking) else say(R.string.engines_update), onUpdate, icon = R.drawable.ph_arrow_clockwise, enabled = !updating)
    Say(say(R.string.engines_line) + engines.takeIf { it.isNotBlank() }?.let { " " + say(R.string.engines_have, it) }.orEmpty(), size = 14.5.sp, modifier = Modifier.padding(6.dp, 8.dp))
    Toggle(say(R.string.use_sign_in), SettingHelp.SIGN_IN, signIn) { signIn = it; prefs.useInAppSignIn = it }
    Gap(8.dp)
    QuietButton(if (forgot) say(R.string.signed_out) else say(R.string.sign_out_all), { onForgetSignIns(); forgot = true })
    Gap(10.dp)
    QuietButton(if (cleared) say(R.string.home_clear) else say(R.string.clear_home), { onClearList(); cleared = true })
    Say(SettingHelp.CLEAR_LIST, size = 14.5.sp, modifier = Modifier.padding(6.dp, 8.dp))
    Say("Siphon ${BuildConfig.VERSION_NAME}", Color(0xFF6B778F), 14.sp, modifier = Modifier.padding(6.dp, 8.dp))
}

/** What each engine is for, in the order a link meets them. */
@Composable
private fun Together() = Column(Modifier.fillMaxSize().clip(rounded(30.dp)).background(Night.Panel).padding(22.dp), Arrangement.SpaceEvenly) {
    listOf(
        say(R.string.eng_link) to say(R.string.eng_link_line), say(R.string.eng_video) to say(R.string.eng_video_line), say(R.string.eng_pictures) to say(R.string.eng_pictures_line), say(R.string.eng_browser) to say(R.string.eng_browser_line),
    ).forEachIndexed { i, (name, line) ->
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(14.dp).clip(CircleShape).background(rgb(Streams.LAGOON[i])))
            Column { Text(name, color = Night.Ink, fontSize = 17.sp, fontWeight = FontWeight.SemiBold); Say(line, size = 14.5.sp) }
        }
    }
}
