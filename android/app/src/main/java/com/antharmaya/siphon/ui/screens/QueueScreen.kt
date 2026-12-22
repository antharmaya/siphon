package com.antharmaya.siphon.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.antharmaya.siphon.data.SiphonUiState
import com.antharmaya.siphon.model.DockState
import com.antharmaya.siphon.model.FailureReason
import com.antharmaya.siphon.model.JobOrigin
import com.antharmaya.siphon.model.QueueGroups
import com.antharmaya.siphon.model.QueueNews
import com.antharmaya.siphon.model.QueueRow
import com.antharmaya.siphon.model.SiphonFormatters
import com.antharmaya.siphon.model.UnifiedJob
import com.antharmaya.siphon.ui.components.CircularJobRing
import com.antharmaya.siphon.ui.components.DownloadDock
import com.antharmaya.siphon.ui.components.MarkState
import com.antharmaya.siphon.ui.components.SiphonMark
import com.antharmaya.siphon.ui.components.StatusChip
import com.antharmaya.siphon.ui.rememberCopiedLink
import com.antharmaya.siphon.ui.theme.LocalSiphonColors
import kotlinx.coroutines.delay

/** How long something that just finished stays in the bar. */
private const val NEWS_MILLIS = 2600L

enum class QueueFilter(val label: String) {
    ALL("All"),
    ACTIVE("Active"),
    REVIEW("Review"),
    DONE("Saved"),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QueueScreen(
    state: SiphonUiState,
    onOpenAdd: () -> Unit,
    onOpenSniffer: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenReview: (UnifiedJob) -> Unit,
    onOpenDetail: (UnifiedJob) -> Unit,
    onPause: (UnifiedJob) -> Unit,
    onResume: (UnifiedJob) -> Unit,
    onRetry: (UnifiedJob) -> Unit,
    onDelete: (UnifiedJob) -> Unit,
    onPullBoxFile: (UnifiedJob) -> Unit,
    onOpenSavedFile: (UnifiedJob) -> Unit,
    onClearBanner: () -> Unit,
) {
    var filter by remember { mutableStateOf(QueueFilter.ALL) }
    val collapsed = remember { mutableStateListOf<String>() }
    val snackbarHostState = remember { SnackbarHostState() }
    val semantic = LocalSiphonColors.current
    val listState = rememberLazyListState()
    val haptics = LocalHapticFeedback.current
    val copied = rememberCopiedLink()

    // What just finished shows in the bar for a moment, and saved files count up until they're seen.
    var news by remember { mutableStateOf<QueueNews?>(null) }
    var savedUnseen by rememberSaveable { mutableIntStateOf(0) }
    val known = remember { HashMap<String, String>() }
    LaunchedEffect(state.jobs) {
        QueueNews.between(known, state.jobs)?.let {
            news = it
            if (it is QueueNews.Saved && filter != QueueFilter.DONE) savedUnseen += it.files
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
        known.clear()
        state.jobs.associateTo(known) { it.key to it.status }
    }
    LaunchedEffect(news) {
        if (news == null) return@LaunchedEffect
        delay(NEWS_MILLIS)
        news = null
    }
    val dock = remember(state.jobs, copied.waiting, news) { DockState.of(state.jobs, copied.waiting, news) }
    fun show(which: QueueFilter) {
        filter = which
        if (which == QueueFilter.DONE) savedUnseen = 0
    }
    LaunchedEffect(filter) { listState.scrollToItem(0) }

    LaunchedEffect(state.bannerMessage) {
        val msg = state.bannerMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        onClearBanner()
    }

    val filteredJobs = remember(state.jobs, filter) {
        when (filter) {
            QueueFilter.ALL -> state.jobs
            QueueFilter.ACTIVE -> state.jobs.filter { it.status == "active" || it.status == "pending" || it.status == "paused" }
            QueueFilter.REVIEW -> state.jobs.filter { it.status == "held" }
            QueueFilter.DONE -> state.jobs.filter { it.status == "done" }
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
                title = {
                    Text(
                        text = "siphon",
                        fontWeight = FontWeight.Bold,
                        fontSize = 21.sp,
                    )
                },
                actions = {
                    Surface(
                        onClick = onOpenSettings,
                        shape = RoundedCornerShape(999.dp),
                        color = semantic.pillBg,
                        border = BorderStroke(1.dp, semantic.subtleBorder),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.CloudDone,
                                contentDescription = null,
                                tint = if (state.boxConnected) semantic.ok else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(14.dp),
                            )
                            Spacer(Modifier.width(5.dp))
                            Text(
                                text = if (state.boxConnected) (state.boxStatus?.host?.ifBlank { "Box" } ?: "Box") else "Device",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }
                    IconButton(onClick = onOpenSniffer) {
                        Icon(Icons.Rounded.Language, contentDescription = "Sniff webpage")
                    }
                    IconButton(onClick = onOpenSettings) {
                        Icon(Icons.Rounded.Settings, contentDescription = "Settings & Box")
                    }
                },
            )
        },
        bottomBar = {
            DownloadDock(
                state = dock,
                savedUnseen = savedUnseen,
                onMain = {
                    when (dock) {
                        is DockState.Idle -> if (!dock.linkCopied || !copied.take()) onOpenAdd()
                        is DockState.Looking, is DockState.Arriving -> show(QueueFilter.ACTIVE)
                        is DockState.NeedsYou -> if (dock.others == 0) onOpenReview(dock.job) else show(QueueFilter.REVIEW)
                        is DockState.Saved -> show(QueueFilter.DONE)
                        is DockState.Failed -> onOpenDetail(dock.job)
                    }
                },
                onAdd = { if (!copied.waiting || !copied.take()) onOpenAdd() },
                onSaved = { show(QueueFilter.DONE) },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                QueueFilter.entries.forEach { f ->
                    val count = when (f) {
                        QueueFilter.ALL -> state.jobs.size
                        QueueFilter.ACTIVE -> state.jobs.count { it.status == "active" || it.status == "pending" || it.status == "paused" }
                        QueueFilter.REVIEW -> state.jobs.count { it.status == "held" }
                        QueueFilter.DONE -> state.jobs.count { it.status == "done" }
                    }
                    FilterChip(
                        selected = filter == f,
                        onClick = { show(f) },
                        label = {
                            Text(if (count > 0) "${f.label} ($count)" else f.label)
                        },
                    )
                }
            }

            if (filteredJobs.isEmpty()) {
                EmptyQueueState(
                    modifier = Modifier.weight(1f),
                    hasAnyJobs = state.jobs.isNotEmpty(),
                    onOpenSniffer = onOpenSniffer,
                    onOpenSettings = onOpenSettings,
                )
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(QueueGroups.rows(filteredJobs, collapsed.toSet()), key = { it.key }) { row ->
                        if (row is QueueRow.Group) {
                            GroupHeader(
                                group = row,
                                collapsed = row.groupId in collapsed,
                                onToggle = { if (!collapsed.remove(row.groupId)) collapsed.add(row.groupId) },
                                onPauseAll = { row.jobs.filter { it.status == "active" || it.status == "pending" }.forEach(onPause) },
                                onResumeAll = { row.jobs.filter { it.status == "paused" }.forEach(onResume) },
                                onRetryFailed = { row.jobs.filter { it.status == "error" }.forEach(onRetry) },
                                onRemoveAll = { row.jobs.forEach(onDelete) },
                            )
                            return@items
                        }
                        val job = (row as QueueRow.Job).job
                        JobCard(
                            job = job,
                            isPulling = state.pullingBoxIds.contains(job.id),
                            onClick = {
                                if (job.status == "held" && job.stage == "ready") {
                                    onOpenReview(job)
                                } else {
                                    onOpenDetail(job)
                                }
                            },
                            onOpenReview = { onOpenReview(job) },
                            onPause = { onPause(job) },
                            onResume = { onResume(job) },
                            onRetry = { onRetry(job) },
                            onDelete = { onDelete(job) },
                            onPullBoxFile = { onPullBoxFile(job) },
                            onOpenSavedFile = { onOpenSavedFile(job) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyQueueState(
    modifier: Modifier,
    hasAnyJobs: Boolean,
    onOpenSniffer: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val semantic = LocalSiphonColors.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 28.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        if (hasAnyJobs) {
            Text("Nothing here right now", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            return@Column
        }
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.size(196.dp).background(semantic.markHolder, CircleShape),
        ) {
            SiphonMark(MarkState.Ready, size = if (semantic.markHolder == Color.Transparent) 196.dp else 148.dp)
        }
        Spacer(Modifier.height(28.dp))
        Text(
            text = "Found something worth keeping?",
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = "Share it here from any app, or copy its link and paste it below.",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(20.dp))
        QuietButton("Find it on a web page", onOpenSniffer)
        QuietButton("Pair a computer or server", onOpenSettings)
    }
}

/** A second-choice action: blue words, so lime stays with the one main button. */
@Composable
private fun QuietButton(text: String, onClick: () -> Unit) {
    TextButton(onClick = onClick, colors = quietColors(), contentPadding = PaddingValues(0.dp)) {
        Text(text, fontSize = 15.sp)
    }
}

@Composable
private fun quietColors() = ButtonDefaults.textButtonColors(contentColor = LocalSiphonColors.current.accent)

@Composable
private fun JobCard(
    job: UnifiedJob,
    isPulling: Boolean,
    onClick: () -> Unit,
    onOpenReview: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onRetry: () -> Unit,
    onDelete: () -> Unit,
    onPullBoxFile: () -> Unit,
    onOpenSavedFile: () -> Unit,
) {
    val semantic = LocalSiphonColors.current
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, semantic.subtleBorder),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                JobStateLeadingIcon(job)
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = job.displayTitle,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(3.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        StatusChip(job.status, job.stage)
                        Text(
                            text = buildSubtitleMeta(job),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            if (job.status == "active") {
                Spacer(Modifier.height(10.dp))
                val pct = job.progress?.percent?.toFloat()
                if (pct != null && job.stage == "downloading") {
                    LinearProgressIndicator(
                        color = semantic.ok,
                        trackColor = semantic.pillBg,
                        progress = { (pct / 100f).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = semantic.ok, trackColor = semantic.pillBg)
                }
                val stats = buildProgressLine(job)
                if (stats.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = stats,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            if (job.status == "error" || (job.status == "held" && job.stage == "failed")) {
                Spacer(Modifier.height(8.dp))
                // One plain line; the raw error is on the detail sheet (tap the card).
                Text(
                    text = FailureReason.plain(job.error, job.tried),
                    style = MaterialTheme.typography.bodySmall,
                    color = semantic.bad,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    when (job.status) {
                        "held" -> if (job.stage == "ready") {
                            Button(
                                onClick = onOpenReview,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                modifier = Modifier.height(34.dp),
                            ) {
                                Icon(Icons.Rounded.Tune, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(5.dp))
                                Text("Choose format", fontSize = 12.sp)
                            }
                        } else if (job.stage == "failed") {
                            OutlinedButton(
                                onClick = onRetry,
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = semantic.accent),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                modifier = Modifier.height(34.dp),
                            ) {
                                Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Re-inspect", fontSize = 12.sp)
                            }
                        }
                        "active", "pending" -> TextButton(onClick = onPause, colors = quietColors()) {
                            Icon(Icons.Rounded.Pause, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Pause")
                        }
                        "paused" -> TextButton(onClick = onResume, colors = quietColors()) {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Resume")
                        }
                        "error" -> OutlinedButton(
                            onClick = onRetry,
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = semantic.accent),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                            modifier = Modifier.height(34.dp),
                        ) {
                            Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Retry", fontSize = 12.sp)
                        }
                        "done" -> {
                            if (job.savedFiles.isNotEmpty()) {
                                Button(
                                    onClick = onOpenSavedFile,
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                    modifier = Modifier.height(34.dp),
                                ) {
                                    Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(5.dp))
                                    Text("Open", fontSize = 12.sp)
                                }
                            } else if (job.origin == JobOrigin.BOX && job.boxFiles.isNotEmpty()) {
                                OutlinedButton(
                                    onClick = onPullBoxFile,
                                    colors = ButtonDefaults.outlinedButtonColors(contentColor = semantic.accent),
                                    enabled = !isPulling,
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                    modifier = Modifier.height(34.dp),
                                ) {
                                    Icon(Icons.Rounded.CloudDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(5.dp))
                                    Text(if (isPulling) "Saving..." else "Save on phone", fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }
                IconButton(onClick = onDelete, modifier = Modifier.size(34.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = "Remove",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun JobStateLeadingIcon(job: UnifiedJob) {
    val semantic = LocalSiphonColors.current
    Box(modifier = Modifier.size(38.dp), contentAlignment = Alignment.Center) {
        when (job.status) {
            "active", "pending" -> {
                // The same mark as in the bar, for this one file. Waiting in line, it stays still.
                val percent = job.progress?.percent?.toFloat()
                val mark = when {
                    job.status == "pending" -> MarkState.Paused(0f)
                    percent == null || job.stage != "downloading" -> MarkState.Looking
                    else -> MarkState.Arriving(percent / 100f)
                }
                Box(Modifier.size(38.dp).background(semantic.markHolder, CircleShape), contentAlignment = Alignment.Center) {
                    SiphonMark(mark, size = if (semantic.markHolder == Color.Transparent) 38.dp else 29.dp)
                }
            }
            "held" -> {
                CircularJobRing(
                    percent = if (job.stage == "ready") 100f else null,
                    indeterminate = job.stage == "inspecting",
                    color = if (job.stage == "failed") semantic.bad else semantic.warn,
                )
                Icon(
                    imageVector = if (job.stage == "failed") Icons.Rounded.ErrorOutline else Icons.Rounded.Tune,
                    contentDescription = null,
                    tint = if (job.stage == "failed") semantic.bad else semantic.warn,
                    modifier = Modifier.size(18.dp),
                )
            }
            "done" -> {
                CircularJobRing(percent = 100f, indeterminate = false, color = semantic.ok)
                Icon(Icons.Rounded.Check, contentDescription = null, tint = semantic.ok, modifier = Modifier.size(18.dp))
            }
            "error" -> {
                CircularJobRing(percent = 100f, indeterminate = false, color = semantic.bad)
                Icon(Icons.Rounded.Close, contentDescription = null, tint = semantic.bad, modifier = Modifier.size(18.dp))
            }
            else -> {
                CircularJobRing(percent = 0f, indeterminate = false, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Icon(Icons.Rounded.Pause, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
            }
        }
    }
}

private fun buildSubtitleMeta(job: UnifiedJob): String {
    val parts = mutableListOf(job.subtitleSource)
    val fileCount = maxOf(job.savedFiles.size, job.boxFiles.size)
    if (fileCount > 1) {
        parts += "$fileCount files"
    }
    if (job.size != null && job.size > 0L) {
        parts += SiphonFormatters.formatBytes(job.size)
    } else if (!job.preset.isNullOrBlank()) {
        parts += if (job.audioOnly) "${job.preset} · audio" else job.preset
    }
    if (job.remote.isNotEmpty()) {
        parts += job.remote.joinToString(", ")
    }
    return parts.joinToString(" · ")
}

private fun buildProgressLine(job: UnifiedJob): String {
    val p = job.progress ?: return ""
    val parts = mutableListOf<String>()
    p.percent?.let { parts += String.format("%.1f%%", it) }
    p.speed?.takeIf { it.isNotBlank() }?.let { parts += it }
    if (p.done != null && p.total != null && p.total > 0L) {
        parts += "${SiphonFormatters.formatBytes(p.done)} / ${SiphonFormatters.formatBytes(p.total)}"
    }
    p.eta?.takeIf { it > 0.0 }?.let { parts += "ETA ${SiphonFormatters.formatDuration(it)}" }
    return parts.joinToString(" · ")
}


/** The header of a group of playlist picks: its title, progress, and actions on the whole group. */
@Composable
private fun GroupHeader(
    group: QueueRow.Group,
    collapsed: Boolean,
    onToggle: () -> Unit,
    onPauseAll: () -> Unit,
    onResumeAll: () -> Unit,
    onRetryFailed: () -> Unit,
    onRemoveAll: () -> Unit,
) {
    val semantic = LocalSiphonColors.current
    var confirmRemove by remember(group.groupId) { mutableStateOf(false) }
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = semantic.pillBg,
        modifier = Modifier.fillMaxWidth().clickable(onClick = onToggle),
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    if (collapsed) Icons.Rounded.ExpandMore else Icons.Rounded.ExpandLess,
                    contentDescription = if (collapsed) "Show the group" else "Hide the group",
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(6.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(group.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(QueueGroups.summary(group), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (group.running > 0) TextButton(onClick = onPauseAll, colors = quietColors()) { Text("Pause all") }
                if (group.paused > 0) TextButton(onClick = onResumeAll, colors = quietColors()) { Text("Resume all") }
                if (group.failed > 0) TextButton(onClick = onRetryFailed, colors = quietColors()) { Text("Retry ${group.failed} failed") }
                if (confirmRemove) {
                    TextButton(onClick = onRemoveAll) { Text("Remove ${group.jobs.size}?", color = semantic.bad) }
                    TextButton(onClick = { confirmRemove = false }, colors = quietColors()) { Text("Keep") }
                } else {
                    TextButton(onClick = { confirmRemove = true }, colors = quietColors()) { Text("Remove all") }
                }
            }
        }
    }
}

