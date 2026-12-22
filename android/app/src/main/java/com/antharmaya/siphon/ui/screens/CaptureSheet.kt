package com.antharmaya.siphon.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.antharmaya.siphon.engine.CaptureInspector
import com.antharmaya.siphon.model.SiphonFormatters
import com.antharmaya.siphon.model.SniffedMedia
import com.antharmaya.siphon.ui.theme.LocalSiphonColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** One thing to download from the sniffer: the item, and the quality picked (null = best). */
data class CapturePick(val media: SniffedMedia, val choice: CaptureInspector.Choice?)

/**
 * The sheet behind the sniffer's "Captured" badge: one card per found item with its qualities,
 * size and format, a numbered quality list with a download button on each row, a copy-link
 * button, and select-all with one "Grab N" for everything ticked.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CaptureSheet(
    captured: List<SniffedMedia>,
    onDismiss: () -> Unit,
    onGrabPage: () -> Unit,
    onMoreOptions: (SniffedMedia) -> Unit,
    onGrab: (List<CapturePick>) -> Unit,
) {
    val details = remember { mutableStateMapOf<String, CaptureInspector.Details>() }
    val selected = remember { mutableStateMapOf<String, Boolean>() }
    val semantic = LocalSiphonColors.current

    // Look each item up once, off the main thread: a manifest read or a HEAD, never the media.
    captured.forEach { media ->
        key(media.url) {
            LaunchedEffect(media.url) {
                if (details[media.url] == null) {
                    details[media.url] = withContext(Dispatchers.IO) { CaptureInspector.inspect(media) }
                }
            }
        }
    }

    val picked = captured.filter { selected[it.url] == true }
    val allSelected = captured.isNotEmpty() && picked.size == captured.size

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .navigationBarsPadding()
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Found on this page", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                TextButton(onClick = onGrabPage) { Text("Grab page") }
            }

            if (captured.isEmpty()) {
                Text(
                    "Play the video or audio in the page above. What it loads shows up here.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                CaptureList(captured, details, selected, picked, allSelected, onGrab, onMoreOptions, semantic.subtleBorder)
            }
        }
    }
}

@Composable
private fun CaptureList(
    captured: List<SniffedMedia>,
    details: Map<String, CaptureInspector.Details>,
    selected: MutableMap<String, Boolean>,
    picked: List<SniffedMedia>,
    allSelected: Boolean,
    onGrab: (List<CapturePick>) -> Unit,
    onMoreOptions: (SniffedMedia) -> Unit,
    borderColor: Color,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.clickable {
                    val target = !allSelected
                    captured.forEach { selected[it.url] = target }
                },
            ) {
                Checkbox(checked = allSelected, onCheckedChange = { on -> captured.forEach { selected[it.url] = on } })
                Text("Select all (${captured.size})", style = MaterialTheme.typography.bodyMedium)
            }
            Button(
                enabled = picked.isNotEmpty(),
                onClick = { onGrab(picked.map { CapturePick(it, null) }) },
            ) {
                Text(if (picked.isEmpty()) "Grab" else "Grab ${picked.size}")
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(captured, key = { it.url }) { media ->
                CaptureCard(
                    media = media,
                    details = details[media.url],
                    checked = selected[media.url] == true,
                    onCheckedChange = { selected[media.url] = it },
                    onGrabChoice = { choice -> onGrab(listOf(CapturePick(media, choice))) },
                    onMoreOptions = { onMoreOptions(media) },
                    borderColor = borderColor,
                )
            }
        }
    }
}

@Composable
private fun CaptureCard(
    media: SniffedMedia,
    details: CaptureInspector.Details?,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    onGrabChoice: (CaptureInspector.Choice?) -> Unit,
    onMoreOptions: () -> Unit,
    borderColor: Color,
) {
    val clipboard = LocalClipboardManager.current
    var open by remember(media.url) { mutableStateOf(false) }
    val choices = details?.choices.orEmpty()

    Surface(
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, borderColor),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(vertical = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = checked, onCheckedChange = onCheckedChange)
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = captureTitle(media),
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = captureSummary(media, details),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(onClick = { clipboard.setText(AnnotatedString(media.url)) }) {
                    Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy link", modifier = Modifier.size(18.dp))
                }
                if (choices.size > 1) {
                    IconButton(onClick = { open = !open }) {
                        Icon(
                            if (open) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                            contentDescription = if (open) "Hide qualities" else "Show qualities",
                        )
                    }
                } else {
                    TextButton(onClick = { onGrabChoice(choices.firstOrNull()) }) { Text("Grab") }
                }
            }
            if (open) {
                choices.forEachIndexed { i, choice ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("${i + 1}.", style = MaterialTheme.typography.bodySmall, modifier = Modifier.width(24.dp))
                        Text(
                            text = choiceLine(choice),
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = { onGrabChoice(choice) }) { Text("Grab", fontSize = 13.sp) }
                    }
                }
                TextButton(onClick = onMoreOptions, modifier = Modifier.padding(start = 8.dp)) {
                    Text("More options", fontSize = 13.sp)
                }
                Spacer(Modifier.size(2.dp))
            }
        }
    }
}

private fun captureTitle(media: SniffedMedia): String =
    media.title ?: media.url.substringBefore('?').substringAfterLast('/').ifBlank { media.kind.uppercase() }

/** "720p · H.264 · 24.0 MB · 3 qualities", or as much of it as is known. */
private fun captureSummary(media: SniffedMedia, d: CaptureInspector.Details?): String {
    if (d == null) return "${CaptureInspector.formatOf(media)} · checking…"
    if (media.kind == "blob-hint") return "Stream in the page · Siphon reads it from the page"
    val best = d.choices.firstOrNull()
    val parts = mutableListOf<String>()
    best?.label?.takeIf { it != "Original" }?.let { parts += it }
    parts += best?.format ?: d.format
    SiphonFormatters.formatBytes(d.bestSize).takeIf { it.isNotBlank() }?.let { parts += if (d.sizeBytes == null) "~$it" else it }
    SiphonFormatters.formatDuration(d.durationSec).takeIf { it.isNotBlank() }?.let { parts += it }
    val qualities = d.choices.count { !it.audioOnly }
    if (qualities > 1) parts += "$qualities qualities"
    return parts.distinct().joinToString(" · ")
}

private fun choiceLine(c: CaptureInspector.Choice): String {
    // Sizes worked out from a stream's bitrate are estimates; a plain file's is exact.
    val size = SiphonFormatters.formatBytes(c.sizeBytes).takeIf { it.isNotBlank() }
        ?.let { if (c.bandwidth != null) "~$it" else it }
    return listOfNotNull(c.label, c.format, size).joinToString(" · ")
}
