package com.antharmaya.siphon.ui.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.Player
import com.antharmaya.siphon.Playback
import com.antharmaya.siphon.R
import com.antharmaya.siphon.model.say
import com.antharmaya.siphon.ui.theme.LocalLook
import com.antharmaya.siphon.ui.theme.Night
import kotlinx.coroutines.delay

/**
 * The song that goes on while someone looks around in Siphon. How far it is fills the bar itself, as a download fills
 * its picture; a tap brings the song's own screen back.
 */
@Composable
fun NowBar(now: Playback.Now, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    val p = now.player
    var plays by remember(p) { mutableStateOf(p.playWhenReady) }
    var part by remember(now.item.uri) { mutableFloatStateOf(0f) }
    DisposableEffect(p) {
        val l = object : Player.Listener { override fun onPlayWhenReadyChanged(on: Boolean, reason: Int) { plays = on } }
        p.addListener(l); onDispose { p.removeListener(l) }
    }
    LaunchedEffect(now.item.uri, plays) { while (true) { if (p.duration > 0) part = (p.currentPosition.toFloat() / p.duration).coerceIn(0f, 1f); if (!plays) break; delay(500) } }
    val tint = LocalLook.current.accent.color.copy(alpha = .22f)
    Tap(onOpen, modifier.fillMaxWidth(), say(R.string.open)) {
        Row(
            Modifier.fillMaxWidth().height(64.dp).clip(rounded(32.dp)).background(Night.PanelHigh).drawBehind {
                val w = size.width * part
                drawRect(tint, Offset(if (layoutDirection == LayoutDirection.Rtl) size.width - w else 0f, 0f), Size(w, size.height))
            }.padding(start = 8.dp, end = 4.dp),
            Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
        ) {
            Box(Modifier.size(48.dp).travels("pic:${now.item.uri}").clip(rounded(24.dp))) { Picture(now.item.pictures, now.item.name, Modifier.size(48.dp), now.item.kind) }
            Column(Modifier.weight(1f)) {
                Say(now.item.called, Night.Ink, 16.sp, FontWeight.SemiBold, maxLines = 1)
                (now.item.by ?: now.item.source)?.let { Say(it, size = 13.sp, maxLines = 1) }
            }
            RoundButton(if (plays) R.drawable.ph_pause_fill else R.drawable.ph_play_fill, if (plays) say(R.string.pause) else say(R.string.play), { if (plays) p.pause() else p.play() }, bg = androidx.compose.ui.graphics.Color.Transparent)
            RoundButton(R.drawable.ph_x, say(R.string.close), Playback::drop, bg = androidx.compose.ui.graphics.Color.Transparent)
        }
    }
}
