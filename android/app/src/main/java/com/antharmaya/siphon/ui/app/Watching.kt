package com.antharmaya.siphon.ui.app

import android.content.Context
import android.view.accessibility.CaptioningManager
import androidx.annotation.OptIn
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.edit
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.text.Cue
import androidx.media3.common.util.UnstableApi
import com.antharmaya.siphon.R
import com.antharmaya.siphon.data.LibraryItem
import com.antharmaya.siphon.model.Words
import com.antharmaya.siphon.model.say
import com.antharmaya.siphon.ui.theme.LocalLook
import com.antharmaya.siphon.ui.theme.Night
import java.util.Locale
import kotlin.math.roundToInt

/** What the player remembers on this phone: where something was left, and whether subtitles are wanted. */
class Watching(c: Context) {
    private val kept = c.getSharedPreferences("watching", Context.MODE_PRIVATE)

    var subtitles: Boolean
        get() = kept.getBoolean("subtitles", true)
        set(v) = kept.edit { putBoolean("subtitles", v) }

    /** How large subtitles are, on top of what the phone's own caption settings say. */
    var size: Float
        get() = kept.getFloat("size", 1f)
        set(v) = kept.edit { putFloat("size", v) }

    /** The last one picked, else the language Siphon speaks. */
    var language: String
        get() = kept.getString("language", null) ?: Words.locale.language
        set(v) = kept.edit { putString("language", v) }

    fun left(i: LibraryItem): Long = kept.getString(key(i), null)?.substringBefore('|')?.toLongOrNull() ?: 0

    fun leave(i: LibraryItem, at: Long, length: Long) {
        if (!worth(i.kind, at, length)) { if (kept.contains(key(i))) kept.edit { remove(key(i)) }; return }
        kept.edit {
            putString(key(i), "$at|${System.currentTimeMillis()}")
            // Long forgotten ones go, so this never grows without end.
            val all = kept.all.filterKeys { it.startsWith("at:") }
            if (all.size > MOST) all.entries.sortedBy { (it.value as? String)?.substringAfter('|')?.toLongOrNull() ?: 0 }.take(all.size - MOST).forEach { remove(it.key) }
        }
    }

    // The same film opened from another app has another address there, but the same name and size.
    private fun key(i: LibraryItem) = "at:${i.name}|${i.size ?: 0}"

    companion object {
        private const val MOST = 300
        val SIZES = listOf(.8f, 1f, 1.3f, 1.7f)

        /** Far enough in to be worth it, and not already at the end. A song starts at its start; a long talk goes on. */
        fun worth(kind: LibraryItem.Kind, at: Long, length: Long): Boolean =
            length >= (if (kind == LibraryItem.Kind.SOUND) 600_000 else 120_000) && at > 15_000 && at < length - maxOf(15_000, length / 20)
    }
}

/** One thing that can be heard or read along with a video. */
class Track(val name: String, val language: String?, val on: Boolean, val pick: TrackSelectionOverride)

@OptIn(UnstableApi::class)
fun Tracks.of(type: Int): List<Track> = groups.filter { it.type == type }.flatMap { g -> (0 until g.length).filter { g.isTrackSupported(it) }.map { n -> g to n } }.mapIndexed { i, (g, n) ->
    val f = g.getTrackFormat(n)
    val tongue = f.language?.takeIf { it != C.LANGUAGE_UNDETERMINED }?.let { Locale.forLanguageTag(it).getDisplayLanguage(Words.locale).replaceFirstChar { c -> c.uppercase() } }
    Track(listOfNotNull(tongue, f.label?.takeIf { !it.equals(tongue, true) }).joinToString(", ").ifEmpty { "${say(if (type == C.TRACK_TYPE_TEXT) R.string.subtitles else R.string.sound)} ${i + 1}" }, f.language, g.isTrackSelected(n), TrackSelectionOverride(g.mediaTrackGroup, n))
}

/** Subtitles are chosen by language before each one starts, so it's right from the first word. */
fun Player.speaks(w: Watching) {
    trackSelectionParameters = trackSelectionParameters.buildUpon().clearOverrides().setPreferredTextLanguages(*listOf(w.language, Words.locale.language, "en").distinct().toTypedArray())
        .setSelectUndeterminedTextLanguage(true).setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !w.subtitles).build()
}

/** Which subtitles, and which sound when there is more than one. Heard and seen at once, behind the sheet. */
@kotlin.OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TracksSheet(player: Player, tracks: Tracks, size: Float, onSize: (Float) -> Unit, onClose: () -> Unit) {
    val w = Watching(LocalContext.current)
    val texts = tracks.of(C.TRACK_TYPE_TEXT)
    val sounds = tracks.of(C.TRACK_TYPE_AUDIO)
    fun set(change: androidx.media3.common.TrackSelectionParameters.Builder.() -> Unit) { player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().apply(change).build() }
    ModalBottomSheet(onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Night.Panel) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
            if (texts.isNotEmpty()) {
                Section(say(R.string.subtitles), Modifier.padding(bottom = 6.dp))
                Pickable(say(R.string.subs_off), texts.none { it.on }) { w.subtitles = false; set { setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true) } }
                texts.forEach { t -> Pickable(t.name, t.on) { w.subtitles = true; t.language?.let { w.language = Locale.forLanguageTag(it).language }; set { setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false).setOverrideForType(t.pick) } } }
            }
            if (texts.isNotEmpty()) {
                Section(say(R.string.num_size), Modifier.padding(top = 18.dp, bottom = 6.dp))
                LetterSizes(size, onSize)
            }
            if (sounds.size > 1) {
                Section(say(R.string.sound), Modifier.padding(top = if (texts.isEmpty()) 0.dp else 18.dp, bottom = 6.dp))
                sounds.forEach { t -> Pickable(t.name, t.on) { set { setOverrideForType(t.pick) } } }
            }
        }
    }
}

/** Four letters, each as large as the subtitles would be: the choice is its own picture, in every language. */
@Composable
private fun LetterSizes(size: Float, onSize: (Float) -> Unit) = Row(Modifier.fillMaxWidth().clip(rounded(28.dp)).background(Night.PanelHigh).padding(4.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
    Watching.SIZES.forEach { v ->
        val on = v == size
        Tap({ onSize(v) }, Modifier.weight(1f).semantics { selected = on; role = Role.RadioButton; contentDescription = "${(v * 100).roundToInt()}%" }) {
            Box(Modifier.fillMaxWidth().heightIn(min = 60.dp).clip(rounded(24.dp)).background(if (on) Night.Ink else Color.Transparent), Alignment.Center) {
                Text("Aa", Modifier.clearAndSetSemantics { }, if (on) Color.Black else Night.Ink, fontSize = 17.sp * v, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

/** A line in a list of which one is on. */
@Composable
internal fun Pickable(name: String, on: Boolean, onPick: () -> Unit) = Tap(onPick, Modifier.fillMaxWidth().semantics { selected = on; role = Role.RadioButton }) {
    val c = LocalLook.current.accent.color
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Text(name, Modifier.weight(1f, false), if (on) c else Night.Ink, fontSize = 18.sp, lineHeight = 26.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium)
        if (on) Ic(R.drawable.ph_check_bold, null, 20.dp, c)
    }
}

/**
 * The words, on the lower edge of the picture wherever that is now: [shape] is the video's, [low] what the
 * controls take below it. As large as the phone's caption settings say. Subtitles that are pictures are put where they were made for.
 */
@Composable
fun Subtitles(cues: List<Cue>, shape: Float, low: Dp, large: Boolean, own: Float = 1f) {
    if (cues.isEmpty()) return
    val c = LocalContext.current
    val scale = remember { runCatching { c.getSystemService(CaptioningManager::class.java)?.fontScale }.getOrNull()?.coerceIn(.6f, 2f) ?: 1f }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val room = maxHeight - low
        val high = minOf(room, maxWidth / shape)
        val wide = high * shape
        val top = (room - high) / 2
        val said = cues.mapNotNull { it.text?.toString()?.trim()?.takeIf(String::isNotEmpty) }.distinct().joinToString("\n")
        if (said.isNotEmpty()) Box(Modifier.align(Alignment.BottomCenter).padding(start = 20.dp, end = 20.dp, bottom = maxOf(maxHeight - top - high + 10.dp, 22.dp))) {
            val size = (if (large) 21.sp else 17.sp) * scale * own
            Text(said, Modifier.clip(rounded(12.dp)).background(Color.Black.copy(alpha = .62f)).padding(12.dp, 5.dp), Color.White, fontSize = size, lineHeight = size * 1.36f, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
        }
        cues.forEach { q ->
            val b = q.bitmap ?: return@forEach
            val w = wide * (if (q.size == Cue.DIMEN_UNSET) .8f else q.size)
            val h = w * (b.height.toFloat() / b.width.coerceAtLeast(1))
            val x = (maxWidth - wide) / 2 + wide * (if (q.position == Cue.DIMEN_UNSET) .5f else q.position) - when (q.positionAnchor) { Cue.ANCHOR_TYPE_MIDDLE -> w / 2; Cue.ANCHOR_TYPE_END -> w; else -> if (q.position == Cue.DIMEN_UNSET) w / 2 else 0.dp }
            val y = top + high * (if (q.line == Cue.DIMEN_UNSET) .84f else q.line) - when (q.lineAnchor) { Cue.ANCHOR_TYPE_MIDDLE -> h / 2; Cue.ANCHOR_TYPE_END -> h; else -> 0.dp }
            Image(remember(b) { b.asImageBitmap() }, null, Modifier.align(AbsoluteAlignment.TopLeft).absoluteOffset(x, y).width(w), contentScale = ContentScale.FillWidth)
        }
    }
}
