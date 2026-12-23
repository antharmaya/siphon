package com.antharmaya.siphon.ui.screens

import com.antharmaya.siphon.model.row
import com.antharmaya.siphon.R
import com.antharmaya.siphon.model.say
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.antharmaya.siphon.model.FormatOption
import com.antharmaya.siphon.model.LinkLooks
import com.antharmaya.siphon.model.Quality
import com.antharmaya.siphon.model.SiphonFormatters
import com.antharmaya.siphon.model.SiphonPreset
import com.antharmaya.siphon.model.UnifiedJob
import com.antharmaya.siphon.ui.app.Big
import com.antharmaya.siphon.ui.app.Gap
import com.antharmaya.siphon.ui.app.MainButton
import com.antharmaya.siphon.ui.app.QuietButton
import com.antharmaya.siphon.ui.app.Say
import com.antharmaya.siphon.ui.app.Section
import com.antharmaya.siphon.ui.app.Tap
import com.antharmaya.siphon.ui.app.rounded
import com.antharmaya.siphon.ui.theme.LocalLook
import com.antharmaya.siphon.ui.theme.Night

/** Every quality the site has for one video: the best one, just the sound, or one from the list. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReviewSheet(job: UnifiedJob, onDismiss: () -> Unit, onStartChoice: (preset: SiphonPreset, audioOnly: Boolean, formatId: String?) -> Unit) =
    ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Night.Bg) { Qualities(job, onStartChoice) }

@Composable
fun Qualities(job: UnifiedJob, onStartChoice: (preset: SiphonPreset, audioOnly: Boolean, formatId: String?) -> Unit) {
    val item = job.found.firstOrNull()
    val formats = item?.details?.formats.orEmpty()
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).navigationBarsPadding().padding(bottom = 16.dp)) {
        Big(job.displayTitle, 24.sp, maxLines = 2)
        listOfNotNull(SiphonFormatters.host(job.url), LinkLooks.formatDuration(item?.details?.duration).takeIf { it.isNotBlank() }).row().let { Gap(4.dp); Say(it) }
        Gap(16.dp)
        MainButton(Quality.name(SiphonPreset.FIT), { onStartChoice(SiphonPreset.FIT, false, null) })
        Gap(10.dp)
        QuietButton(say(R.string.just_sound), { onStartChoice(SiphonPreset.BEST, true, null) })
        if (formats.isNotEmpty()) {
            Gap(20.dp)
            Section(say(R.string.or_these))
            Gap(10.dp)
            LazyColumn(Modifier.weight(1f, fill = false).heightIn(max = 340.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(formats) { f ->
                    Tap({ onStartChoice(SiphonPreset.BEST, f.vcodec == null && f.height == null && f.acodec != null, f.id) }, Modifier.fillMaxWidth()) {
                        Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).clip(rounded(22.dp)).background(Night.Panel).padding(18.dp, 10.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(headline(f), color = Night.Ink, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                                listOfNotNull(f.ext.takeIf { it.isNotBlank() }, f.vcodec?.substringBefore('.'), f.acodec?.substringBefore('.'), if (f.vcodec != null && f.acodec == null) say(R.string.no_own_sound) else null).row().takeIf { it.isNotEmpty() }?.let { Say(it, size = 14.sp, maxLines = 2) }
                            }
                            Text(f.size?.let { (if (f.approx) "about " else "") + SiphonFormatters.formatBytes(it) }.orEmpty(), color = LocalLook.current.accent.color, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }
}

private fun headline(f: FormatOption): String = when {
    f.height != null -> "${f.height}p" + (f.fps?.takeIf { it >= 45 }?.let { ", " + say(R.string.frames_a_second, it.toInt()) } ?: "")
    f.vcodec == null && f.acodec != null -> say(R.string.sound_only)
    else -> f.ext.uppercase().ifBlank { say(R.string.one_more_version) }
}
