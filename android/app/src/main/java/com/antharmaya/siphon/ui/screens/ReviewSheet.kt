package com.antharmaya.siphon.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.antharmaya.siphon.data.SiphonPrefs
import com.antharmaya.siphon.data.SiphonUiState
import com.antharmaya.siphon.model.FailureReason
import com.antharmaya.siphon.model.FormatOption
import com.antharmaya.siphon.model.GrabOptions
import com.antharmaya.siphon.model.JobOrigin
import com.antharmaya.siphon.model.LinkLook
import com.antharmaya.siphon.model.LinkLooks
import com.antharmaya.siphon.model.LocalEngineMode
import com.antharmaya.siphon.model.SettingHelp
import com.antharmaya.siphon.model.SiphonFormatters
import com.antharmaya.siphon.model.SiphonPreset
import com.antharmaya.siphon.model.UnifiedJob
import com.antharmaya.siphon.ui.theme.LocalSiphonColors
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReviewSheet(
    job: UnifiedJob,
    onDismiss: () -> Unit,
    onStartChoice: (preset: SiphonPreset, audioOnly: Boolean, formatId: String?) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val item = job.found.firstOrNull()
    val formats = item?.details?.formats.orEmpty()
    val semantic = LocalSiphonColors.current

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .navigationBarsPadding()
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = job.displayTitle,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            val infoLine = listOfNotNull(
                item?.source?.takeIf { it.isNotBlank() },
                item?.note?.takeIf { it.isNotBlank() },
                SiphonFormatters.formatDuration(item?.details?.duration).takeIf { it.isNotBlank() },
            ).joinToString(" · ")
            if (infoLine.isNotBlank()) {
                Text(infoLine, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { onStartChoice(SiphonPreset.BEST, false, null) },
                    modifier = Modifier.weight(1f),
                ) {
                    Text("Best video")
                }
                OutlinedButton(
                    onClick = { onStartChoice(SiphonPreset.BEST, true, null) },
                    modifier = Modifier.weight(1f),
                ) {
                    Text("Audio only")
                }
            }

            if (formats.isNotEmpty()) {
                HorizontalDivider()
                Text("Available streams", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(280.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(formats) { f: FormatOption ->
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, semantic.subtleBorder),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    val isAudioOnly = f.vcodec == null && f.height == null && f.acodec != null
                                    onStartChoice(SiphonPreset.BEST, isAudioOnly, f.id)
                                },
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    val headline = buildString {
                                        if (f.height != null) append("${f.height}p") else append(f.ext.uppercase().ifBlank { "Stream" })
                                        f.fps?.let { if (it >= 45) append(" ${it.toInt()}fps") }
                                        if (f.ext.isNotBlank()) append(" · ${f.ext}")
                                    }
                                    Text(headline, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
                                    val codecs = listOfNotNull(f.vcodec, f.acodec, f.note).joinToString(" · ")
                                    if (codecs.isNotBlank()) {
                                        Text(
                                            codecs,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                                Text(
                                    text = f.size?.let { (if (f.approx) "~" else "") + SiphonFormatters.formatBytes(it) } ?: f.id,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = semantic.accent,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
