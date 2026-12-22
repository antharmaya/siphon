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
import com.antharmaya.siphon.model.Intake
import com.antharmaya.siphon.model.JobOrigin
import com.antharmaya.siphon.model.LinkKind
import com.antharmaya.siphon.model.LinkLook
import com.antharmaya.siphon.model.LinkLooks
import com.antharmaya.siphon.model.LocalEngineMode
import com.antharmaya.siphon.model.SettingHelp
import com.antharmaya.siphon.model.SiphonFormatters
import com.antharmaya.siphon.model.SiphonPreset
import com.antharmaya.siphon.model.UnifiedJob
import com.antharmaya.siphon.ui.theme.LocalSiphonColors
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun GrabSheet(
    initialUrl: String,
    initialHeaders: Map<String, String> = emptyMap(),
    prefs: SiphonPrefs,
    state: SiphonUiState,
    onDismiss: () -> Unit,
    onSubmit: (GrabOptions) -> Unit,
    /** Looks at the link while the sheet is open (null: no look, e.g. in previews). */
    onLook: (suspend (url: String, headers: Map<String, String>, lookId: String) -> LinkLook)? = null,
    onCancelLook: (String) -> Unit = {},
    /** A playlist, channel or album: open the pick sheet with these options. */
    onChoose: (GrabOptions, LinkLook.Collection) -> Unit = { _, _ -> },
    /** The link was just shared, so it may start by itself when it is one obvious thing (see [Intake]). */
    mayStart: Boolean = false,
    onAutoStart: (GrabOptions, LinkLook) -> Unit = { _, _ -> },
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val clipboard = LocalClipboardManager.current

    var url by remember(initialUrl) { mutableStateOf(initialUrl) }
    var destination by remember {
        mutableStateOf(
            if (!state.boxConnected && prefs.defaultDestination != "device") "device" else prefs.defaultDestination,
        )
    }
    var preset by remember { mutableStateOf(prefs.defaultPreset) }
    var audioOnly by remember { mutableStateOf(prefs.defaultAudioOnly) }
    var reviewFirst by remember { mutableStateOf(prefs.defaultReviewFirst) }
    var sponsorBlock by remember { mutableStateOf(prefs.defaultSponsorBlock) }
    var playlist by remember { mutableStateOf(false) }
    var section by remember { mutableStateOf("") }
    var engineMode by remember { mutableStateOf(prefs.defaultEngineMode) }
    var showMore by remember { mutableStateOf(false) }
    val parsedUrl = SiphonFormatters.extractUrlFromShareText(url) ?: url.trim()
    val validUrl = parsedUrl.startsWith("http://") || parsedUrl.startsWith("https://")
    var look by remember { mutableStateOf<LinkLook?>(null) }

    // Look at the link in the background; typing a new one cancels the old look. Download never waits.
    LaunchedEffect(parsedUrl) {
        look = null
        if (!validUrl || onLook == null) return@LaunchedEffect
        delay(450)
        val lookId = "look-${parsedUrl.hashCode().toUInt()}-${System.nanoTime() % 100000}"
        var done = false
        look = LinkLook.Looking
        try {
            look = onLook(parsedUrl, initialHeaders, lookId)
            done = true
        } finally {
            if (!done) onCancelLook(lookId)
        }
    }

    fun options() = GrabOptions(
        url = parsedUrl,
        destination = destination,
        preset = preset,
        audioOnly = audioOnly,
        reviewFirst = reviewFirst,
        sponsorBlock = sponsorBlock,
        playlist = playlist,
        section = section.trim().takeIf { it.isNotBlank() },
        headers = initialHeaders,
        engineMode = engineMode,
    )
    // Touching any option means the person wants a say, so nothing starts by itself after that.
    val asOpened = remember(initialUrl) { options() }
    var rules by remember { mutableStateOf(prefs.intakeRules) }
    LaunchedEffect(look) {
        val found = look ?: return@LaunchedEffect
        val untouched = !showMore && options() == asOpened
        if (mayStart && untouched && !reviewFirst && Intake.starts(found, prefs.intakeRules)) onAutoStart(options(), found)
    }
    val collection = (look as? LinkLook.Collection)?.takeIf { it.entries.isNotEmpty() && !playlist && !reviewFirst }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .navigationBarsPadding()
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "Grab with Siphon",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )

            OutlinedTextField(
                value = url,
                onValueChange = { url = it },
                label = { Text("URL") },
                placeholder = { Text("https://...") },
                singleLine = true,
                trailingIcon = {
                    TextButton(
                        onClick = {
                            val clip = clipboard.getText()?.text
                            url = SiphonFormatters.extractUrlFromShareText(clip) ?: clip.orEmpty()
                        },
                    ) {
                        Icon(Icons.Rounded.ContentPaste, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Paste", fontSize = 12.sp)
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )
            look?.let { LookLine(it) { c -> onChoose(options(), c) } }
            // Offered only where the rule is what made it ask, so turning it on changes the next one.
            val kind = look?.takeIf { it != LinkLook.Looking }?.let(Intake::kindOf)
            if (kind != null && kind != LinkKind.OTHER && !kind.startsByDefault && !rules.alwaysAsk) {
                HelpSwitch("Don't ask about links like this", SettingHelp.START_KIND, rules.startsFor(kind)) {
                    rules = rules.copy(starts = rules.starts + (kind to it))
                    prefs.intakeRules = rules
                }
            }

            Text("Save to", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    selected = destination == "device",
                    onClick = { destination = "device" },
                    label = { Text("This phone") },
                )
                if (state.boxConnected) {
                    val hostName = state.boxStatus?.host?.takeIf { it.isNotBlank() } ?: "Box"
                    FilterChip(
                        selected = destination == "box",
                        onClick = { destination = "box" },
                        label = { Text("Box · $hostName") },
                    )
                    state.boxStatus?.clouds.orEmpty().forEach { cloud ->
                        FilterChip(
                            selected = destination == cloud.id,
                            onClick = { destination = cloud.id },
                            label = { Text(cloud.name) },
                        )
                    }
                }
            }

            Text("Quality", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                SiphonPreset.entries.forEach { p ->
                    FilterChip(
                        selected = preset == p,
                        onClick = { preset = p },
                        label = { Text(p.label) },
                    )
                }
            }
            HelpLine(SettingHelp.preset(preset))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Audio only", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                    Text(SettingHelp.AUDIO_ONLY, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = audioOnly, onCheckedChange = { audioOnly = it })
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Review formats first", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                    Text(SettingHelp.REVIEW_FIRST, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = reviewFirst, onCheckedChange = { reviewFirst = it })
            }

            Surface(
                onClick = { showMore = !showMore },
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                shape = RoundedCornerShape(10.dp),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("More options (section, SponsorBlock, engine)", style = MaterialTheme.typography.labelLarge)
                    Icon(
                        imageVector = if (showMore) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = null,
                    )
                }
            }

            AnimatedVisibility(visible = showMore) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = section,
                        onValueChange = { section = it },
                        label = { Text("Time section (optional)") },
                        placeholder = { Text("0:30-1:45") },
                        singleLine = true,
                        supportingText = { Text(SettingHelp.SECTION) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    HelpSwitch("Remove SponsorBlock segments", SettingHelp.SPONSORBLOCK, sponsorBlock) { sponsorBlock = it }
                    HelpSwitch("Download entire playlist", SettingHelp.PLAYLIST, playlist) { playlist = it }
                    if (destination == "device") {
                        Text("On-device resolver", style = MaterialTheme.typography.labelMedium)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            LocalEngineMode.entries.forEach { m ->
                                FilterChip(
                                    selected = engineMode == m,
                                    onClick = { engineMode = m },
                                    label = { Text(m.id.uppercase()) },
                                )
                            }
                        }
                        HelpLine(SettingHelp.RESOLVER)
                    }
                }
            }

            Button(
                onClick = {
                    if (!validUrl) return@Button
                    if (collection != null) onChoose(options(), collection) else onSubmit(options())
                },
                enabled = validUrl,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
            ) {
                Icon(if (collection != null) Icons.Rounded.Checklist else Icons.Rounded.Download, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(
                    when {
                        collection != null -> "Choose from ${collection.entries.size} videos"
                        reviewFirst -> "Inspect link"
                        else -> "Download now"
                    },
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun JobDetailSheet(
    job: UnifiedJob,
    fetchBoxLogs: suspend (String) -> List<String>,
    onDismiss: () -> Unit,
    onOpenSavedFile: (uri: String, mime: String) -> Unit,
    onShareSavedFile: (uri: String, mime: String) -> Unit,
    onPullBoxFile: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val clipboard = LocalClipboardManager.current
    val semantic = LocalSiphonColors.current
    var logs by remember(job.key, job.logs.size) { mutableStateOf(job.logs) }

    LaunchedEffect(job.key) {
        if (job.origin == JobOrigin.BOX) {
            runCatching { fetchBoxLogs(job.id) }.onSuccess { logs = it }
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .navigationBarsPadding()
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(job.displayTitle, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = job.url,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { clipboard.setText(AnnotatedString(job.url)) }) {
                    Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Copy")
                }
            }

            if (job.savedFiles.isNotEmpty()) {
                Text("Saved on phone", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                job.savedFiles.forEach { file ->
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, semantic.subtleBorder),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(file.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    listOfNotNull(file.path.takeIf { it.isNotBlank() }, SiphonFormatters.formatBytes(file.sizeBytes).takeIf { it.isNotBlank() }).joinToString(" · "),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            TextButton(onClick = { onOpenSavedFile(file.uri, file.mimeType) }) {
                                Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Open")
                            }
                            TextButton(onClick = { onShareSavedFile(file.uri, file.mimeType) }) {
                                Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }
            } else if (job.origin == JobOrigin.BOX && job.boxFiles.isNotEmpty()) {
                Button(onClick = onPullBoxFile, modifier = Modifier.fillMaxWidth()) {
                    Text("Save ${job.boxFiles.size} file(s) to Downloads/Siphon")
                }
            }

            if (job.status == "error" || (job.status == "held" && job.stage == "failed")) {
                Text("What went wrong", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                Text(
                    FailureReason.plain(job.error, job.tried),
                    style = MaterialTheme.typography.bodyMedium,
                    color = semantic.bad,
                )
                job.error?.takeIf { it.isNotBlank() }?.let { raw ->
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = semantic.drench,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(modifier = Modifier.padding(start = 10.dp), verticalAlignment = Alignment.Top) {
                            Text(
                                text = raw.take(2000),
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                lineHeight = 15.sp,
                                modifier = Modifier.weight(1f).padding(vertical = 10.dp),
                            )
                            IconButton(onClick = { clipboard.setText(AnnotatedString(raw)) }) {
                                Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy error", modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }
            }

            if (job.chosen != null || job.tried.isNotEmpty()) {
                Text("Diagnosis", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        job.chosen?.let { c ->
                            Text(
                                "Chosen: ${c.source} (${c.kind})${c.note?.let { " · $it" } ?: ""}",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.SemiBold,
                                color = semantic.ok,
                            )
                        }
                        job.tried.forEach { (name, outcome) ->
                            Text("$name -> $outcome", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }

            if (logs.isNotEmpty()) {
                Text("Engine log", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = semantic.drench,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = logs.takeLast(35).joinToString("\n"),
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(10.dp),
                    )
                }
            }
        }
    }
}

/** The one plain sentence under a control that says what it does. */
/** One line under the address: what the link is, found before anything downloads. */
@Composable
private fun LookLine(look: LinkLook, onChoose: (LinkLook.Collection) -> Unit) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    when (look) {
        LinkLook.Looking -> Row(verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(8.dp))
            Text("Looking at the link…", style = MaterialTheme.typography.bodySmall, color = muted)
        }
        is LinkLook.File -> Text(
            listOfNotNull("File", look.fileName, look.size?.let { SiphonFormatters.formatBytes(it) }).joinToString(" · "),
            style = MaterialTheme.typography.bodySmall, color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        is LinkLook.Gallery -> Text(
            listOfNotNull(
                "Post", look.title,
                look.photos.takeIf { it > 0 }?.let { "$it photo${if (it > 1) "s" else ""}" },
                look.videos.takeIf { it > 0 }?.let { "$it video${if (it > 1) "s" else ""}" },
            ).joinToString(" · "),
            style = MaterialTheme.typography.bodySmall, color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        is LinkLook.Single -> Text(
            listOfNotNull(if (look.live) "Live" else "Video", look.title, LinkLooks.formatDuration(look.durationSec).takeIf { it.isNotEmpty() }).joinToString(" · "),
            style = MaterialTheme.typography.bodySmall, color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        is LinkLook.Collection -> Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                listOfNotNull("Playlist", look.title, "${look.entries.size}${if (look.truncated) "+" else ""} videos").joinToString(" · "),
                style = MaterialTheme.typography.bodySmall, color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (look.entries.isNotEmpty()) TextButton(onClick = { onChoose(look) }) { Text("Choose") }
        }
        LinkLook.Unknown -> Unit
    }
}

@Composable
internal fun HelpLine(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun HelpSwitch(title: String, help: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            HelpLine(help)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
