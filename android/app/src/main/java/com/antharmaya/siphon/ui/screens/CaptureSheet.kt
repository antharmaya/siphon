package com.antharmaya.siphon.ui.screens

import com.antharmaya.siphon.model.row
import com.antharmaya.siphon.model.say
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.antharmaya.siphon.R
import com.antharmaya.siphon.data.LibraryItem
import com.antharmaya.siphon.engine.CaptureInspector
import com.antharmaya.siphon.model.SiphonFormatters
import com.antharmaya.siphon.model.SniffedMedia
import com.antharmaya.siphon.ui.app.Big
import com.antharmaya.siphon.ui.app.Gap
import com.antharmaya.siphon.ui.app.Ic
import com.antharmaya.siphon.ui.app.MainButton
import com.antharmaya.siphon.ui.app.Picture
import com.antharmaya.siphon.ui.app.Say
import com.antharmaya.siphon.ui.app.SmallButton
import com.antharmaya.siphon.ui.app.Tap
import com.antharmaya.siphon.ui.app.rounded
import com.antharmaya.siphon.ui.theme.LocalLook
import com.antharmaya.siphon.ui.theme.Night
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** One thing to download from the browser: the item, and the quality picked (null = best). */
data class CapturePick(val media: SniffedMedia, val choice: CaptureInspector.Choice?)

/** What a page loaded, to pick from: touch the ones to keep; each opens to its own qualities. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CaptureSheet(captured: List<SniffedMedia>, onDismiss: () -> Unit, onMoreOptions: (SniffedMedia) -> Unit, onGrab: (List<CapturePick>) -> Unit) {
    val details = remember { mutableStateMapOf<String, CaptureInspector.Details>() }
    // Look each item up once, off the main thread: a manifest read or a HEAD, never the media.
    captured.forEach { media ->
        key(media.url) { LaunchedEffect(media.url) { if (details[media.url] == null) details[media.url] = withContext(Dispatchers.IO) { CaptureInspector.inspect(media) } } }
    }
    ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Night.Bg) { CaptureChoices(captured, details, onMoreOptions, onGrab) }
}

@Composable
fun CaptureChoices(captured: List<SniffedMedia>, details: Map<String, CaptureInspector.Details>, onMoreOptions: (SniffedMedia) -> Unit, onGrab: (List<CapturePick>) -> Unit) {
    // The same stream asked for twice is one thing to choose; two that differ in length are two.
    val shown = captured.distinctBy { m -> details[m.url]?.durationSec?.takeIf { m.kind == "hls" || m.kind == "dash" }?.let { "${captureTitle(m)} ${it.toInt()} ${com.antharmaya.siphon.ui.app.streamKey(m)}" } ?: m.url }
        // Some sites give the same thing in pieces: the longest comes first, and each says how long it is.
        .let { l -> l.groupBy { com.antharmaya.siphon.ui.app.streamKey(it) }.values.flatMap { g -> g.sortedByDescending { details[it.url]?.durationSec ?: 0.0 } } }
    val picked = remember { mutableStateListOf<String>() }
    LaunchedEffect(shown.size) { shown.singleOrNull()?.let { if (picked.isEmpty()) picked.add(it.url) } }
    var open by remember { mutableStateOf("") }
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).navigationBarsPadding().padding(bottom = 16.dp)) {
        Big(say(R.string.found_here), 26.sp)
        Gap(14.dp)
        LazyColumn(Modifier.weight(1f, fill = false).heightIn(max = 460.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(shown, { it.url }) { m ->
                Found(m, details[m.url], m.url in picked, open == m.url, { if (!picked.remove(m.url)) picked.add(m.url) }, { open = if (open == m.url) "" else m.url }, { onGrab(listOf(CapturePick(m, it))) }, { onMoreOptions(m) })
            }
        }
        Gap(14.dp)
        val chosen = shown.filter { it.url in picked }
        MainButton(if (chosen.isEmpty()) say(R.string.tap_wanted) else if (chosen.size == 1) say(R.string.download) else say(R.string.download_n, chosen.size), { onGrab(chosen.map { CapturePick(it, null) }) }, enabled = chosen.isNotEmpty())
    }
}

@Composable
private fun Found(media: SniffedMedia, details: CaptureInspector.Details?, on: Boolean, open: Boolean, onPick: () -> Unit, onOpen: () -> Unit, onGrab: (CaptureInspector.Choice) -> Unit, onMore: () -> Unit) {
    val clipboard = LocalClipboardManager.current
    val accent = LocalLook.current.accent.color
    Column(Modifier.fillMaxWidth().clip(rounded(26.dp)).background(Night.Panel).then(if (on) Modifier.border(2.dp, accent, rounded(26.dp)) else Modifier)) {
        Tap(onPick, Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth().padding(12.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                Picture(emptyList(), media.url, Modifier.size(72.dp, 54.dp).clip(rounded(16.dp)), if (media.mimeType.orEmpty().startsWith("audio")) LibraryItem.Kind.SOUND else LibraryItem.Kind.VIDEO, loading = details == null)
                Column(Modifier.weight(1f)) {
                    Text(captureTitle(media), color = Night.Ink, fontSize = 16.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Say(captureSummary(media, details), size = 14.sp, maxLines = 2)
                }
                Box(Modifier.size(28.dp).clip(CircleShape).background(if (on) accent else Night.PanelHigh), Alignment.Center) { if (on) Ic(R.drawable.ph_check_bold, say(R.string.picked), 16.dp, Color.Black) }
            }
        }
        Tap(onOpen, Modifier.fillMaxWidth()) { Text(if (open) say(R.string.close) else say(R.string.qualities_more), Modifier.padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 16.dp), accent, fontSize = 15.sp, fontWeight = FontWeight.SemiBold) }
        AnimatedVisibility(open) {
            Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, bottom = 14.dp), Arrangement.spacedBy(6.dp)) {
                details?.choices.orEmpty().forEach { c ->
                    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                        Say(choiceLine(c), Night.Ink, 15.sp, modifier = Modifier.weight(1f))
                        SmallButton(say(R.string.get), { onGrab(c) })
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SmallButton(say(R.string.copy_link), { clipboard.setText(AnnotatedString(media.url)) }, ink = Night.Ink)
                    SmallButton(say(R.string.more_options), onMore, ink = Night.Ink)
                }
            }
        }
    }
}

private val ENDING = Regex("""\.(mp4|mkv|webm|mov|m4v|avi|mp3|m4a|flac|wav)$""", RegexOption.IGNORE_CASE)

/** The page's name for it, without a file's ending. */
internal fun SniffedMedia.called(): String? = title?.replace(ENDING, "")?.trim()?.ifEmpty { null }

private fun captureTitle(media: SniffedMedia): String =
    media.called() ?: media.url.substringBefore('?').substringAfterLast('/').ifBlank { media.kind.uppercase() }

/** "720p, H.264, 24.0 MB, 3 qualities", or as much of it as is known. */
private fun captureSummary(media: SniffedMedia, d: CaptureInspector.Details?): String {
    // How a stream is delivered means nothing to anyone.
    fun known(f: String) = f.takeUnless { it == "HLS" || it == "DASH" }
    if (d == null) return listOfNotNull(known(CaptureInspector.formatOf(media)), say(R.string.looking)).row()
    if (media.kind == "blob-hint") return say(R.string.saved_while_plays)
    val best = d.choices.firstOrNull()
    val parts = mutableListOf<String>()
    best?.label?.takeIf { it != "Original" }?.let { parts += it }
    known(best?.format ?: d.format)?.let { parts += it }
    SiphonFormatters.formatBytes(d.bestSize).takeIf { it.isNotBlank() }?.let { parts += if (d.sizeBytes == null) "~$it" else it }
    SiphonFormatters.formatDuration(d.durationSec).takeIf { it.isNotBlank() }?.let { parts += it }
    val qualities = d.choices.count { !it.audioOnly }
    return parts.distinct().row()
}

private fun choiceLine(c: CaptureInspector.Choice): String {
    // Sizes worked out from a stream's bitrate are estimates; a plain file's is exact.
    val size = SiphonFormatters.formatBytes(c.sizeBytes).takeIf { it.isNotBlank() }
        ?.let { if (c.bandwidth != null) "~$it" else it }
    return listOfNotNull(c.label, c.format, size).row()
}
