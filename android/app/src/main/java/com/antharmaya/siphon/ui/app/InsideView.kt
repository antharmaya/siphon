package com.antharmaya.siphon.ui.app

import com.antharmaya.siphon.R
import com.antharmaya.siphon.model.say
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.antharmaya.siphon.model.Giver
import com.antharmaya.siphon.model.Held
import com.antharmaya.siphon.model.Inside
import com.antharmaya.siphon.model.Reins
import com.antharmaya.siphon.model.SiphonFormatters
import com.antharmaya.siphon.ui.theme.LocalLook
import com.antharmaya.siphon.ui.theme.Night

/** The whole, from its first part to its last. What is here has colour; what few people have is darker; what is coming is light. */
@Composable
internal fun PieceMap(inside: Inside) {
    val here = inside.map.sum() / inside.map.size
    val full by animateFloatAsState(here, tween(LocalLook.current.ms(700)), label = "here")
    val rows = (inside.map.size + ACROSS - 1) / ACROSS
    Canvas(
        Modifier.fillMaxWidth().height((rows * 13).dp).semantics { contentDescription = say(R.string.percent_here, (here * 100).toInt()) },
    ) {
        val gap = 3.dp.toPx()
        val w = (size.width - gap * (ACROSS - 1)) / ACROSS
        val h = (size.height - gap * (rows - 1)) / rows
        val round = CornerRadius(3.dp.toPx())
        // While it moves from one reading to the next, what is new comes up gently.
        val ease = if (here > 0) (full / here).coerceIn(.6f, 1f) else 1f
        inside.map.forEachIndexed { i, v ->
            val at = Offset((i % ACROSS) * (w + gap), (i / ACROSS) * (h + gap))
            val rare = inside.common?.getOrNull(i) ?: 1f
            val empty = lerp(Color(0xFF3A1F24), Night.PanelHigh, (rare * 1.6f).coerceIn(0f, 1f))
            val colour = streamTint((i * 4 / inside.map.size).coerceIn(0, 3), .96f)
            drawRoundRect(if (i in inside.now && v < 1f) lerp(empty, Night.Ink, .55f) else empty, at, Size(w, h), round)
            if (v > 0f) drawRoundRect(colour, at, Size(w, h), round, alpha = (.25f + .75f * v) * ease)
        }
    }
}

@Composable
internal fun From(inside: Inside) = Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(2.dp)) {
    if (inside.giversSay.isNotEmpty()) Say(inside.giversSay, Night.Ink, 16.sp, FontWeight.Medium, Modifier.padding(bottom = 6.dp))
    inside.givers.forEach { GiverRow(it) }
    if (inside.lists.isNotEmpty()) {
        Section(say(R.string.asks_where), Modifier.padding(top = 18.dp, bottom = 4.dp))
        inside.lists.forEach { (name, answered) ->
            Row(Modifier.fillMaxWidth().heightIn(min = 40.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Text(name, Modifier.weight(1f), Night.Ink, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Say(when (answered) { true -> say(R.string.answers); false -> say(R.string.no_answer); null -> say(R.string.asking) }, if (answered == true) Night.Good else Night.Muted, 15.sp)
            }
        }
    }
}

@Composable
private fun GiverRow(g: Giver) = Column(Modifier.fillMaxWidth().padding(vertical = 7.dp)) {
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Text(g.name, Modifier.weight(1f), Night.Ink, fontSize = 16.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (g.down > 0) Text("${SiphonFormatters.formatBytes(g.down)}/s", color = Night.Live, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    }
    if (g.says.isNotEmpty()) Say(g.says, size = 14.5.sp, maxLines = 1)
    g.has?.let { has ->
        Box(Modifier.padding(top = 6.dp).fillMaxWidth().height(4.dp).clip(rounded(2.dp)).background(Night.PanelHigh)) {
            Box(Modifier.fillMaxWidth(has.coerceIn(0f, 1f)).height(4.dp).clip(rounded(2.dp)).background(if (has >= .999f) Night.Good else Night.Live))
        }
    }
}

@Composable
internal fun Steer(now: Held, reins: Reins) = Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
    Toggle(say(R.string.in_order), say(R.string.in_order_line), now.inOrder) { reins.inOrder(it) }
    Section(say(R.string.how_fast), Modifier.padding(top = 8.dp))
    SegBar(listOf(512 to "0.5 MB", 2048 to "2 MB", 5120 to "5 MB", 0 to say(R.string.full)), now.downKb, { reins.limits(it, now.upKb) })
    Section(say(R.string.give_title), Modifier.padding(top = 8.dp))
    SegBar(listOf(20 to say(R.string.give_little), 200 to say(R.string.give_some), 1024 to say(R.string.give_lot), 0 to say(R.string.give_all)), now.upKb, { reins.limits(now.downKb, it) })
    Say(say(R.string.give_line), size = 14.5.sp)
    Gap(4.dp)
    QuietButton(say(R.string.more_people), { reins.morePeople() }, Modifier.fillMaxWidth())
}

@Composable
internal fun Numbers(inside: Inside) = Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(9.dp)) {
    if (inside.rates.size > 2 && inside.rates.max() > 0) Rates(inside.rates)
    inside.numbers.forEach { (k, v) -> Row { Say(k, modifier = Modifier.width(140.dp)); Say(v, Night.Ink, weight = FontWeight.Medium) } }
}

/** The last minute's speed, as a line that rises and falls. */
@Composable
private fun Rates(rates: List<Long>) = Column {
    val most = rates.max()
    Say(say(R.string.up_to_minute, SiphonFormatters.formatBytes(most)), size = 14.5.sp)
    Canvas(Modifier.fillMaxWidth().padding(vertical = 8.dp).height(64.dp).semantics { contentDescription = say(R.string.speed_minute) }) {
        val step = size.width / (rates.size - 1)
        val line = Path().apply { rates.forEachIndexed { i, r -> val y = size.height * (1 - r.toFloat() / most * .94f); if (i == 0) moveTo(0f, y) else lineTo(i * step, y) } }
        val under = Path().apply { addPath(line); lineTo(size.width, size.height); lineTo(0f, size.height); close() }
        drawPath(under, Brush.verticalGradient(listOf(Night.Live.copy(alpha = .34f), Color.Transparent)))
        drawPath(line, Night.Live, style = androidx.compose.ui.graphics.drawscope.Stroke(2.5.dp.toPx()))
    }
}

private const val ACROSS = 20
