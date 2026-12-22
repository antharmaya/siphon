package com.antharmaya.siphon.ui.screens

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.antharmaya.siphon.data.SiphonUiState
import com.antharmaya.siphon.model.FailureReason
import com.antharmaya.siphon.model.JobOrigin
import com.antharmaya.siphon.model.SiphonFormatters
import com.antharmaya.siphon.model.UnifiedJob
import com.antharmaya.siphon.ui.components.CircularJobRing
import com.antharmaya.siphon.ui.components.SiphonLogoMark
import com.antharmaya.siphon.ui.components.StatusChip
import com.antharmaya.siphon.ui.theme.LocalSiphonColors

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
    val snackbarHostState = remember { SnackbarHostState() }
    val semantic = LocalSiphonColors.current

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
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        SiphonLogoMark(size = 28.dp)
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = "siphon",
                            fontWeight = FontWeight.Bold,
                            fontSize = 21.sp,
                        )
                    }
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
        floatingActionButton = {
            FloatingActionButton(
                onClick = onOpenAdd,
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
            ) {
                Icon(Icons.Rounded.Add, contentDescription = "New download")
            }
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
                        onClick = { filter = f },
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
                    onOpenAdd = onOpenAdd,
                    onOpenSniffer = onOpenSniffer,
                    onOpenSettings = onOpenSettings,
                )
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(filteredJobs, key = { it.key }) { job ->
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
    onOpenAdd: () -> Unit,
    onOpenSniffer: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(28.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            SiphonLogoMark(size = 56.dp)
            Spacer(Modifier.height(14.dp))
            Text(
                text = if (hasAnyJobs) "Nothing in this filter" else "One sink for any download",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = "Share any link from X, YouTube or a browser, paste a URL, sniff embedded players, or pair your Siphon Box.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(18.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onClick = onOpenAdd) {
                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Add URL")
                }
                OutlinedButton(onClick = onOpenSniffer) {
                    Icon(Icons.Rounded.Language, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Sniff web")
                }
            }
            Spacer(Modifier.height(6.dp))
            TextButton(onClick = onOpenSettings) {
                Text("Pair a Siphon Box (PC / server)")
            }
        }
    }
}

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
                        progress = { (pct / 100f).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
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
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                modifier = Modifier.height(34.dp),
                            ) {
                                Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Re-inspect", fontSize = 12.sp)
                            }
                        }
                        "active", "pending" -> TextButton(onClick = onPause) {
                            Icon(Icons.Rounded.Pause, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Pause")
                        }
                        "paused" -> TextButton(onClick = onResume) {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Resume")
                        }
                        "error" -> OutlinedButton(
                            onClick = onRetry,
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
                val indet = job.status == "pending" || job.stage != "downloading" || job.progress?.percent == null
                CircularJobRing(
                    percent = job.progress?.percent?.toFloat(),
                    indeterminate = indet,
                    color = semantic.accent,
                )
                SiphonLogoMark(size = 18.dp)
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
