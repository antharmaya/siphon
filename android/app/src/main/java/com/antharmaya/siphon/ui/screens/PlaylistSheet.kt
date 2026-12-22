package com.antharmaya.siphon.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.antharmaya.siphon.model.GroupPick
import com.antharmaya.siphon.model.LinkLook
import com.antharmaya.siphon.model.LinkLooks
import com.antharmaya.siphon.model.Selection
import com.antharmaya.siphon.ui.theme.LocalSiphonColors

/**
 * Pick from a playlist, channel or album before anything downloads (link intake, step 2):
 * every entry with a checkbox, All / None / Invert, a from–to range, a title filter, and a live
 * "N selected · total length" count. Everything starts ticked, so one tap takes the whole list.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlaylistSheet(
    look: LinkLook.Collection,
    onDismiss: () -> Unit,
    onDownload: (GroupPick) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val semantic = LocalSiphonColors.current
    val entries = look.entries
    var picked by remember(look) { mutableStateOf(Selection.all(entries)) }
    var query by remember { mutableStateOf("") }
    var from by remember { mutableStateOf("") }
    var to by remember { mutableStateOf("") }
    val shown = Selection.filter(entries, query)
    val chosen = entries.filter { it.index in picked }
    val length = LinkLooks.formatDuration(chosen.sumOf { it.durationSec ?: 0.0 }.takeIf { it > 0 })
    val title = look.title?.takeIf { it.isNotBlank() } ?: "Playlist"

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .navigationBarsPadding()
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                buildString {
                    append("${entries.size} videos")
                    if (look.truncated) append(" (the first ${entries.size})")
                    look.site?.let { append(" · $it") }
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                // With a filter typed, these act on what it shows and leave the rest as it was.
                AssistChip(onClick = { picked = picked + Selection.all(shown) }, label = { Text("All") })
                AssistChip(onClick = { picked = picked - Selection.all(shown) }, label = { Text("None") })
                AssistChip(onClick = { picked = Selection.invert(shown, picked) }, label = { Text("Invert") })
            }

            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = from, onValueChange = { from = it.filter(Char::isDigit).take(5) },
                    label = { Text("From") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.width(92.dp),
                )
                OutlinedTextField(
                    value = to, onValueChange = { to = it.filter(Char::isDigit).take(5) },
                    label = { Text("To") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.width(92.dp),
                )
                TextButton(
                    enabled = from.isNotEmpty() && to.isNotEmpty(),
                    onClick = { picked = Selection.range(entries, emptySet(), from.toInt(), to.toInt()) },
                ) { Text("Pick only these") }
            }

            OutlinedTextField(
                value = query, onValueChange = { query = it },
                label = { Text("Filter by title") }, singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            LazyColumn(
                modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(shown, key = { it.index }) { e ->
                    val on = e.index in picked
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, if (on) semantic.accent.copy(alpha = 0.6f) else semantic.subtleBorder),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { picked = if (on) picked - e.index else picked + e.index },
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(end = 12.dp)) {
                            Checkbox(checked = on, onCheckedChange = { picked = if (it) picked + e.index else picked - e.index })
                            Text(
                                "${e.index}",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.width(34.dp),
                            )
                            Text(
                                e.title?.takeIf { it.isNotBlank() } ?: e.url,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            LinkLooks.formatDuration(e.durationSec).takeIf { it.isNotEmpty() }?.let {
                                Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }

            Button(
                enabled = chosen.isNotEmpty(),
                onClick = { onDownload(GroupPick(title, chosen)) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    when {
                        chosen.isEmpty() -> "Pick at least one"
                        length.isEmpty() -> "Download ${chosen.size} of ${entries.size}"
                        else -> "Download ${chosen.size} of ${entries.size} · $length"
                    },
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}
