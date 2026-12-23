package com.antharmaya.siphon.ui.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import com.antharmaya.siphon.model.detail
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.antharmaya.siphon.R
import com.antharmaya.siphon.model.FailureReason
import com.antharmaya.siphon.model.HomeItem
import com.antharmaya.siphon.model.JobOrigin
import com.antharmaya.siphon.model.JobWords
import com.antharmaya.siphon.model.SiphonFormatters
import com.antharmaya.siphon.model.Tone
import com.antharmaya.siphon.model.UnifiedJob
import com.antharmaya.siphon.ui.engine.MarkState
import com.antharmaya.siphon.ui.engine.StreamMark
import com.antharmaya.siphon.ui.theme.LocalLook
import com.antharmaya.siphon.ui.theme.Night

/** "Siphon tried the page and its player." from the engine's own step names. */
fun triedWords(steps: List<String>): String? {
    val said = steps.map { when (it) { "direct" -> "the link itself"; "ytdlp" -> "the page"; "embed" -> "its player"; "document" -> "the file it points to"; "x" -> "the post"; "gallery", "page" -> "its pictures"; "stream" -> "the stream"; "sniff", "dom" -> "watching the page load"; else -> it } }.distinct()
    if (said.isEmpty()) return null
    return "Siphon tried " + (if (said.size == 1) said[0] else said.dropLast(1).joinToString(", ") + " and " + said.last()) + "."
}

/** A step on the way from the link to the file. */
data class Step(val text: String, val side: String, val at: At) { enum class At { DONE, NOW, NEXT } }

private fun elsewhere(j: UnifiedJob) = j.origin == JobOrigin.BOX

/** The steps a download really goes through, and which one it's on. */
fun steps(j: UnifiedJob): List<Step> {
    val w = JobWords.of(j)
    if (j.sendingTo != null) {
        val now = j.status == "active"
        return listOf(Step("On this phone", "", Step.At.DONE), Step("Send it to ${j.sendingTo}", if (now) j.progress?.speed.orEmpty() else "", if (now) Step.At.NOW else Step.At.NEXT), Step("Make sure it's whole", "", Step.At.NEXT))
    }
    val post = j.pieces != null
    val n = when {
        j.status == "done" -> 9
        w.mark == MarkState.JOINING -> 2
        j.stage == "uploading" -> if (post) 2 else 3
        j.stage == "downloading" || j.stage == "live" || j.progress != null -> 1
        else -> 0
    }
    val live = j.status == "active" || (j.status == "held" && j.stage == "inspecting")
    val get = when { j.stage == "live" -> "Record it as it plays"; post && j.pieces != 1 -> "Download all ${j.pieces}"; j.audioOnly -> "Download the sound"; else -> "Download it" }
    val save = if (elsewhere(j)) "Save on ${j.subtitleSource.removePrefix("Box · ")}" else "Save to Downloads"
    val names = listOfNotNull(
        "Get the details" to "Got the details", get to (if (j.stage == "live") "Recorded" else "Downloaded"),
        if (post) null else (if (j.audioOnly) "Prepare the sound" else "Put video and sound together") to (if (j.audioOnly) "Sound prepared" else "Video and sound together"),
        save to "Saved",
    )
    return names.mapIndexed { i, (doing, did) ->
        val at = if (i < n) Step.At.DONE else if (i == n && live) Step.At.NOW else Step.At.NEXT
        Step(if (at == Step.At.DONE) did else doing, if (at == Step.At.NOW && i == 1) j.progress?.percent?.let { "${it.toInt()}%" }.orEmpty() else "", at)
    }
}

@Composable
private fun ElsewhereRow(p: com.antharmaya.siphon.model.Elsewhere, onTake: () -> Unit) = Tap(onTake, Modifier.fillMaxWidth()) {
    Row(Modifier.fillMaxWidth().clip(rounded(24.dp)).background(Night.PanelHigh).padding(18.dp, 13.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(p.title, color = Night.Ink, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Say(listOfNotNull(p.by?.ifBlank { null }, com.antharmaya.siphon.model.LinkLooks.formatDuration(p.seconds).ifEmpty { null }, p.url.takeIf { it.startsWith("http") }?.let { SiphonFormatters.host(it).removePrefix("www.") }).joinToString(", "), size = 14.5.sp, maxLines = 1)
        }
        Ic(R.drawable.ph_download_simple, "Get this one", 24.dp)
    }
}

@Composable
fun JobScreen(
    job: UnifiedJob,
    pulling: Boolean,
    fetchLog: suspend (String) -> List<String>,
    onBack: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onRetry: () -> Unit,
    onRemove: () -> Unit,
    onReview: () -> Unit,
    onSignIn: () -> Unit,
    onBring: () -> Unit,
    onOpenFiles: () -> Unit,
    /** Another way to it: this address, in Siphon's browser. */
    onBrowse: (String) -> Unit = {},
    onFinish: () -> Unit = {},
    /** The link can't give it: take it from this place instead. */
    onTake: (com.antharmaya.siphon.model.Elsewhere) -> Unit = {},
    /** What is going on inside it, while it runs here; and what can be done to it. */
    inside: com.antharmaya.siphon.model.Inside? = null,
    reins: com.antharmaya.siphon.model.Reins? = null,
) {
    val w = JobWords.of(job)
    var log by rememberSaveable { mutableStateOf(false) }
    var sure by remember { mutableStateOf(false) }
    var enough by remember(job.id) { mutableStateOf(false) }
    val open = job.status in HomeItem.OPEN
    val side = sideways()
    var within by rememberSaveable { mutableStateOf(false) }
    if (log) { LogView(job, fetchLog) { log = false }; return }
    if (within && inside != null) { InsideScreen(job.displayTitle, inside, speed(job), reins, { within = false }); return }
    Box(Modifier.fillMaxSize().background(Night.Bg)) {
        Box((if (side) Modifier.fillMaxWidth(.42f).fillMaxHeight() else Modifier.fillMaxWidth().height(400.dp)).travels(job.pictureKey())) {
            Picture(job.pictures(), job.id, Modifier.fillMaxSize(), job.kind(), when { open -> w.progress ?: 0f; job.status == "error" -> 0f; else -> null }, w.tone == Tone.LIVE, label = job.pictureLabel())
            Box(Modifier.matchParentSize().background(if (side) Brush.horizontalGradient(.6f to Color.Transparent, 1f to Night.Bg) else Brush.verticalGradient(0f to Color.Black.copy(alpha = .72f), .26f to Color.Transparent, .6f to Color.Black.copy(alpha = .5f), 1f to Night.Bg)))
        }
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 20.dp)) {
            Row(Modifier.padding(top = 12.dp).fillMaxWidth(), Arrangement.SpaceBetween) {
                RoundButton(R.drawable.ph_arrow_left, "Back", onBack, bg = Color.Black.copy(alpha = .72f))
                RoundButton(R.drawable.ph_list_bullets, "See the log", { log = true }, bg = Color.Black.copy(alpha = .72f))
            }
            val column = if (side) Modifier.align(Alignment.End).fillMaxWidth(.55f) else Modifier.fillMaxWidth()
            Column(column.weight(1f).verticalScroll(rememberScrollState()).padding(top = if (side) 0.dp else 172.dp), Arrangement.spacedBy(18.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    // One moving thing at a time: while the picture itself is filling, it says it all.
                    if (job.status != "done" && w.tone != Tone.LIVE) StreamMark(w.mark, 72.dp, progress = w.progress ?: 0f)
                    Column(Modifier.weight(1f)) {
                        Big(job.displayTitle, 26.sp)
                        Gap(4.dp)
                        Text(listOfNotNull(w.text, away(job)?.replaceFirstChar { it.lowercase() }?.takeIf { it.removePrefix("on ") !in w.text }).joinToString(", "), color = w.tone.color, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
                when {
                    job.status == "error" && job.elsewhere.isNotEmpty() -> Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Say(job.error.orEmpty() + if (job.elsewhere.size > 1) " It is open here too. Tap the one you want." else " It is open here too. Tap to get it from there.", Night.Ink, 18.sp)
                        job.elsewhere.forEach { p -> ElsewhereRow(p) { onTake(p) } }
                    }
                    job.status == "error" -> Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Say(FailureReason.plain(job.error, job.tried), Night.Ink, 18.sp)
                        if (FailureReason.needsSignIn(job.error)) Say("Sign in once in Siphon's browser and it tries again by itself.", size = 16.sp)
                        if (job.tried.isNotEmpty()) triedWords(job.tried.map { it.first })?.let { Say(it, size = 15.sp) }
                    }
                    job.status == "done" -> Facts(job)
                    inside != null && inside.map.isNotEmpty() -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        PieceMap(inside)
                        Say(listOf(inside.giversSay, inside.says).firstOrNull { it.isNotBlank() } ?: w.text, size = 15.sp)
                        if (partsOf(inside, reins).isNotEmpty()) SmallButton("See inside", { within = true })
                    }
                    else -> Column {
                        // How long it has stood at this step: a wait that isn't explained looks like something broken.
                        var waited by remember(job.id, w.mark) { androidx.compose.runtime.mutableLongStateOf(0L) }
                        LaunchedEffect(job.id, w.mark) { while (true) { kotlinx.coroutines.delay(1_000); waited++ } }
                        if (w.mark == MarkState.ARRIVING && job.progress?.percent != null) { Bar(w.progress ?: 0f); Gap(18.dp) }
                        val s = steps(job)
                        s.forEachIndexed { i, x -> StepRow(x, i == s.lastIndex, if (x.at == Step.At.NOW) JobWords.detail(job, waited) else null) }
                    }
                }
                Gap(8.dp)
            }
            val main = @Composable { m: Modifier ->
                when {
                    job.status == "error" && FailureReason.needsSignIn(job.error) && job.origin == JobOrigin.LOCAL -> MainButton("Sign in to ${SiphonFormatters.host(job.url)}", onSignIn, m, icon = R.drawable.ph_sign_in, bg = Night.Warn, ink = Color(0xFF2A1F05))
                    job.status == "error" && job.elsewhere.isNotEmpty() -> Unit // the rows above are the buttons
                    job.status == "error" && FailureReason.isLocked(job.error) -> MainButton("Look for it elsewhere", { onBrowse("https://duckduckgo.com/?q=" + java.net.URLEncoder.encode(job.displayTitle, "UTF-8")) }, m, icon = R.drawable.ph_magnifying_glass)
                    job.status == "error" -> MainButton("Try again", onRetry, m, icon = R.drawable.ph_arrow_clockwise)
                    job.status == "held" && job.stage == "ready" -> MainButton("Pick a quality", onReview, m)
                    job.status == "held" && job.stage == "failed" -> MainButton("Try again", onRetry, m, icon = R.drawable.ph_arrow_clockwise)
                    job.status == "paused" -> MainButton("Carry on", onResume, m, icon = R.drawable.ph_play)
                    job.status == "active" && (job.stage == "live" || enough) -> MainButton(if (enough) "Saving what's here" else "Stop and save", { enough = true; onFinish() }, m, icon = R.drawable.ph_check_bold, enabled = !enough)
                    job.status == "active" || job.status == "pending" -> MainButton("Pause", onPause, m, icon = R.drawable.ph_pause, bg = Night.Ink, ink = Color.Black)
                    job.status == "done" && job.savedFiles.isNotEmpty() -> MainButton("Open", onOpenFiles, m)
                    job.status == "done" && job.boxFiles.isNotEmpty() -> MainButton(if (pulling) "Bringing it here" else "Bring it to this phone", onBring, m, icon = R.drawable.ph_download_simple, enabled = !pulling)
                }
            }
            // Not the end of the road: the page itself may play it, and what plays can be kept.
            val way = @Composable { if (job.status == "error" && FailureReason.isRobotCheck(job.error) && job.origin == JobOrigin.LOCAL) SmallLink("Sign in to ${SiphonFormatters.host(job.url)} instead", onSignIn) else if (job.status == "error" && job.origin == JobOrigin.LOCAL && job.sendingTo == null && job.url.startsWith("http") && !FailureReason.needsSignIn(job.error)) SmallLink("Open its page in Siphon's browser") { onBrowse(job.url) } }
            val drop = @Composable { m: Modifier ->
                QuietButton(
                    if (!sure) (if (open) "Stop and remove" else "Remove from this list") else if (open) "Yes, stop it" else "Yes, remove it. Files stay",
                    { if (sure) onRemove() else sure = true }, m, ink = if (sure) Night.Bad else Night.Ink,
                )
            }
            if (side) Row(column.padding(vertical = 12.dp), Arrangement.spacedBy(10.dp)) { main(Modifier.weight(1f)); drop(Modifier.weight(1f)) }
            else Column(Modifier.padding(vertical = 14.dp), Arrangement.spacedBy(10.dp)) { main(Modifier); way(); drop(Modifier) }
        }
    }
}

@Composable
private fun Facts(job: UnifiedJob) = Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
    listOfNotNull(
        ("From" to SiphonFormatters.host(job.url)).takeIf { !job.url.startsWith("file:") },
        SiphonFormatters.formatBytes(job.size).takeIf { it.isNotEmpty() }?.let { "Size" to it },
        "Where" to if (job.sendingTo != null) "${job.sendingTo}, and this phone" else if (job.savedFiles.isNotEmpty()) "Downloads, Siphon" else job.subtitleSource.removePrefix("Box · "),
        // A live stream doesn't wait: what passed while the phone was away is said, not hidden.
        job.tried.firstOrNull { it.first == "stream" }?.second?.let { Regex("""(\d+) missed""").find(it) }?.let { "Missed" to "${it.groupValues[1]} seconds of the stream" },
        maxOf(job.savedFiles.size, job.boxFiles.size).takeIf { it > 1 }?.let { "Files" to "$it" },
        job.remote.takeIf { it.isNotEmpty() }?.let { "Also in" to it.joinToString(", ") },
    ).forEach { (k, v) -> Row { Say(k, modifier = Modifier.width(92.dp)); Say(v, Night.Ink, weight = FontWeight.Medium) } }
}

/** How much of it is here, as everyone knows it. */
@Composable
private fun Bar(part: Float) {
    val now by androidx.compose.animation.core.animateFloatAsState(part.coerceIn(0f, 1f), androidx.compose.animation.core.tween(LocalLook.current.ms(500)), label = "bar")
    Box(Modifier.fillMaxWidth().height(10.dp).clip(CircleShape).background(Night.PanelHigh).semantics { progressBarRangeInfo = androidx.compose.ui.semantics.ProgressBarRangeInfo(part, 0f..1f) }) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(now).clip(CircleShape).background(Night.Live))
    }
}

/** [detail]: what is happening at this moment, under the step it belongs to. */
@Composable
private fun StepRow(s: Step, last: Boolean, detail: String? = null) {
    val done = s.at == Step.At.DONE
    Row(Modifier.fillMaxWidth().heightIn(min = 54.dp).drawBehind {
        if (!last) drawLine(if (done) Night.Good else Night.PanelHigh, Offset(14.dp.toPx(), 28.dp.toPx()), Offset(14.dp.toPx(), size.height + 2.dp.toPx()), 6.dp.toPx())
    }, Arrangement.spacedBy(16.dp)) {
        Box(Modifier.size(28.dp).clip(CircleShape).background(when (s.at) { Step.At.DONE -> Night.Good; Step.At.NOW -> Night.Live; Step.At.NEXT -> Night.PanelHigh }), Alignment.Center) {
            if (done) Ic(R.drawable.ph_check_bold, null, 16.dp, Color(0xFF04140D)) else Box(Modifier.size(if (s.at == Step.At.NOW) 16.dp else 20.dp).clip(CircleShape).background(Night.Bg))
        }
        Column(Modifier.weight(1f).padding(top = 2.dp, bottom = if (detail != null) 18.dp else 0.dp)) {
            Text(s.text, color = if (s.at == Step.At.NEXT) Night.Muted else Night.Ink, fontSize = 17.sp, fontWeight = if (s.at == Step.At.NOW) FontWeight.SemiBold else FontWeight.Medium)
            if (detail != null) Say(detail, size = 15.sp, modifier = Modifier.padding(top = 3.dp).semantics { liveRegion = androidx.compose.ui.semantics.LiveRegionMode.Polite })
        }
        if (s.side.isNotEmpty()) Text(s.side, Modifier.padding(top = 3.dp), Night.Live, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
    }
}

/** Everything the engine said, following along until you scroll up. */
@Composable
private fun LogView(job: UnifiedJob, fetchLog: suspend (String) -> List<String>, onBack: () -> Unit) {
    var remote by remember { mutableStateOf<List<String>?>(null) }
    LaunchedEffect(job.id, job.status) { if (job.origin == JobOrigin.BOX) remote = runCatching { fetchLog(job.id) }.getOrElse { listOf("Couldn't fetch the log: ${it.message}") } }
    val lines = (if (job.origin == JobOrigin.BOX) remote.orEmpty() else job.logs) + listOfNotNull(job.error)
    val list = rememberLazyListState()
    val atEnd by remember { derivedStateOf { !list.canScrollForward } }
    var follow by remember { mutableStateOf(true) }
    LaunchedEffect(list.isScrollInProgress) { if (!list.isScrollInProgress) follow = atEnd }
    LaunchedEffect(lines.size) { if (follow && lines.isNotEmpty()) list.scrollToItem(lines.lastIndex) }
    val clip = LocalClipboardManager.current
    Column(Modifier.fillMaxSize().background(Night.Bg).statusBarsPadding().navigationBarsPadding()) {
        Row(Modifier.padding(20.dp, 12.dp).fillMaxWidth(), Arrangement.SpaceBetween) {
            RoundButton(R.drawable.ph_arrow_left, "Back", onBack)
            RoundButton(R.drawable.ph_copy, "Copy the log", { clip.setText(AnnotatedString(lines.joinToString("\n"))) })
        }
        Big("${lines.size} ${if (lines.size == 1) "line" else "lines"}", 28.sp, Modifier.padding(horizontal = 20.dp))
        Gap(12.dp)
        if (lines.isEmpty()) Say("Nothing has been written yet.", modifier = Modifier.padding(horizontal = 20.dp))
        SelectionContainer {
            LazyColumn(Modifier.fillMaxSize().padding(horizontal = 14.dp), list) {
                itemsIndexed(lines) { i, l ->
                    Row(Modifier.padding(vertical = 2.dp)) {
                        Text("${i + 1}", Modifier.width(38.dp), Color(0xFF5B6679), fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                        Text(l, color = when { l.contains("ERROR", true) -> Night.Bad; l.contains("WARNING", true) -> Night.Warn; else -> Color(0xFFC9D2DF) }, fontSize = 12.sp, lineHeight = 17.sp, fontFamily = FontFamily.Monospace)
                    }
                }
            }
        }
    }
}

/** The picks from one playlist, together. */
@Composable
fun GroupScreen(group: HomeItem.Many, onBack: () -> Unit, onOpen: (UnifiedJob) -> Unit, onPauseAll: () -> Unit, onResumeAll: () -> Unit, onRetry: () -> Unit, onRemoveAll: () -> Unit) {
    var sure by remember { mutableStateOf(false) }
    val w = group.words
    Column(Modifier.fillMaxSize().background(Night.Bg).statusBarsPadding().navigationBarsPadding().padding(horizontal = 20.dp)) {
        Row(Modifier.padding(vertical = 12.dp).fillMaxWidth()) { RoundButton(R.drawable.ph_arrow_left, "Back", onBack) }
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Row(Modifier.padding(bottom = 10.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
                    StreamMark(w.mark, 72.dp, progress = w.progress ?: 0f, perStream = group.jobs.filter { it.status == "active" }.take(4).map { ((it.progress?.percent ?: 0.0) / 100).toFloat() })
                    Column { Big(group.title, 26.sp); Gap(4.dp); Text(w.text, color = w.tone.color, fontSize = 18.sp, fontWeight = FontWeight.SemiBold) }
                }
            }
            itemsIndexed(group.jobs, { _, j -> j.key }) { _, j -> Box(Modifier.animateItem()) { ListRow(HomeItem.One(j)) { onOpen(j) } } }
        }
        Column(Modifier.padding(vertical = 14.dp), Arrangement.spacedBy(10.dp)) {
            when {
                group.jobs.any { it.status == "active" || it.status == "pending" } -> MainButton("Pause all", onPauseAll, icon = R.drawable.ph_pause, bg = Night.Ink, ink = Color.Black)
                group.jobs.any { it.status == "paused" } -> MainButton("Carry on", onResumeAll, icon = R.drawable.ph_play)
                group.failed > 0 -> MainButton("Try the ${group.failed} again", onRetry, icon = R.drawable.ph_arrow_clockwise)
            }
            QuietButton(if (sure) "Yes, remove them. Files stay" else "Remove from this list", { if (sure) onRemoveAll() else sure = true }, ink = if (sure) Night.Bad else Night.Ink)
        }
    }
}
