package com.antharmaya.siphon.ui.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.antharmaya.siphon.R
import com.antharmaya.siphon.data.LibraryItem
import com.antharmaya.siphon.engine.Gone
import com.antharmaya.siphon.model.Words
import com.antharmaya.siphon.model.say
import com.antharmaya.siphon.ui.theme.Night
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** What is known about things kept from the web, and the asking the person can do. Read wherever a kept thing is shown. */
class GoneNow(
    val marks: Map<String, Gone.Mark> = emptyMap(),
    val looking: Set<String> = emptySet(),
    val said: Map<String, Gone.Answer> = emptyMap(),
    /** The whole library being looked at again: how many of how many. */
    val round: Pair<Int, Int>? = null,
    val look: (LibraryItem) -> Unit = {},
    val lookAll: (List<LibraryItem>) -> Unit = {},
) {
    fun gone(i: LibraryItem): Gone.Mark? = i.url?.let { marks[it] }?.takeIf { it.gone }
}

val LocalGone = compositionLocalOf { GoneNow() }

/** The one word on a picture: a grey dot and "Gone". Grey, because it reports, it doesn't alarm. */
@Composable
fun GoneTag(modifier: Modifier = Modifier) =
    Row(modifier.clip(androidx.compose.foundation.shape.RoundedCornerShape(10.dp)).background(Color.Black.copy(alpha = .62f)).padding(horizontal = 8.dp, vertical = 3.dp), Arrangement.spacedBy(5.dp), Alignment.CenterVertically) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(Night.Muted))
        Text(say(R.string.gone_tag), color = Night.Ink, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }

private fun dayOf(ms: Long) = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(Words.locale).format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalDate())

/** Under a gone thing's title: since when it is known, and that the copy here is whole. */
@Composable
fun GoneNote(mark: Gone.Mark, modifier: Modifier = Modifier) =
    Row(modifier.fillMaxWidth().clip(rounded(18.dp)).background(Night.Panel).padding(14.dp, 12.dp), Arrangement.spacedBy(12.dp)) {
        Ic(R.drawable.ph_link_break, null, 22.dp, Night.Muted)
        Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
            Say(say(R.string.gone_title), Night.Ink, 15.sp, FontWeight.SemiBold)
            Say(say(R.string.gone_noticed, dayOf(mark.noticed)), size = 14.sp)
        }
    }

/** In a thing's details: asks, when the person taps, whether it is still where it came from. */
@Composable
fun StillOnline(i: LibraryItem) {
    val g = LocalGone.current
    val url = i.url ?: return
    if (Gone.way(i) == null || g.gone(i) != null) return
    when {
        url in g.looking -> Say(say(R.string.gone_looking), Night.Live, 15.sp)
        g.said[url] == Gone.Answer.THERE -> Say(say(R.string.gone_there), Night.Good, 15.sp)
        g.said[url] == Gone.Answer.UNSURE -> Say(say(R.string.gone_unsure), size = 15.sp)
        else -> SmallButton(say(R.string.gone_ask), { g.look(i) }, bg = androidx.compose.ui.graphics.Color.Transparent)
    }
}

/** At the top of the library, only while something is on it: what is here and nowhere else now. */
@Composable
fun GoneShelf(gone: List<LibraryItem>, onOpen: (List<LibraryItem>, LibraryItem) -> Unit, modifier: Modifier = Modifier, compact: Boolean = false) =
    Shelf(say(if (compact) R.string.gone_tag else R.string.gone_title), say(R.string.gone_shelf_line), gone.size, gone, onOpen, modifier, compact)

/** What was kept around this day a while ago: no count, the pictures say it. */
@Composable
fun AgoShelf(ago: com.antharmaya.siphon.data.Ago.Found, onOpen: (List<LibraryItem>, LibraryItem) -> Unit, modifier: Modifier = Modifier, compact: Boolean = false) =
    Shelf(say(when (ago.months) { 12 -> R.string.ago_12; 6 -> R.string.ago_6; 3 -> R.string.ago_3; else -> R.string.ago_1 }), say(R.string.ago_line), null, ago.items, onOpen, modifier, compact)

/** A few things together on a quiet panel; a tap opens them. Compact, beside another: the title and two pictures. */
@Composable
private fun Shelf(title: String, line: String, count: Int?, items: List<LibraryItem>, onOpen: (List<LibraryItem>, LibraryItem) -> Unit, modifier: Modifier, compact: Boolean) {
    if (items.isEmpty()) return
    val shown = if (compact) 2 else 4
    Tap({ onOpen(items, items.first()) }, modifier.fillMaxWidth(), title) {
        Column(Modifier.fillMaxWidth().clip(rounded(22.dp)).background(Night.Panel).padding(14.dp), Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Say(title, Night.Ink, 16.sp, FontWeight.SemiBold, maxLines = if (compact) 2 else 1)
                    if (!compact) Say(line, size = 14.sp)
                }
                if (count != null) Say(String.format(Words.locale, "%d", count), size = 15.sp)
            }
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
                items.take(shown).forEach { i -> Box(Modifier.weight(1f).aspectRatio(1f).clip(rounded(14.dp))) { Picture(i.pictures, i.name, Modifier.fillMaxWidth().aspectRatio(1f), i.kind, label = extension(i.name).takeIf { i.kind.plain }) } }
                repeat(shown - items.take(shown).size) { Box(Modifier.weight(1f)) }
            }
        }
    }
}

/** Pulling the library down looks again at everything kept from the web. Words, not a spinner: how many of how many. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun LookAgain(can: Boolean, onLook: () -> Unit, content: @Composable () -> Unit) {
    // Always the same box, so that starting to pick (which turns it off) doesn't build the wall anew under the finger.
    val g = LocalGone.current
    val pull = androidx.compose.material3.pulltorefresh.rememberPullToRefreshState()
    androidx.compose.material3.pulltorefresh.PullToRefreshBox(
        g.round != null, { if (can) onLook() }, Modifier.fillMaxWidth(), pull,
        indicator = {
            val f = pull.distanceFraction.coerceIn(0f, 1.2f)
            val r = g.round
            if (r != null || (can && f > 0f)) Row(
                Modifier.align(Alignment.TopCenter).graphicsLayer { translationY = if (r != null) 12.dp.toPx() else f * 56.dp.toPx() - 30.dp.toPx(); alpha = if (r != null) 1f else f.coerceAtMost(1f) }
                    .clip(rounded(20.dp)).background(Night.PanelHigh).padding(horizontal = 14.dp, vertical = 9.dp),
                Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
            ) {
                Ic(R.drawable.ph_link_break, null, 18.dp, Night.Muted)
                val words = when {
                    r == null -> say(R.string.gone_pull).takeIf { f >= 1f }
                    r.second == 0 -> say(R.string.gone_round_none)
                    else -> say(R.string.gone_round, r.first, r.second)
                }
                if (words != null) Text(words, color = Night.Ink, fontSize = 14.sp, maxLines = 1)
            }
        },
    ) { content() }
}
