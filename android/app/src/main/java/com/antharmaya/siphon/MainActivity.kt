package com.antharmaya.siphon

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import com.antharmaya.siphon.model.GrabOptions
import com.antharmaya.siphon.model.GroupPick
import com.antharmaya.siphon.model.Intake
import com.antharmaya.siphon.model.LinkLook
import com.antharmaya.siphon.model.RunMode
import com.antharmaya.siphon.model.SiphonFormatters
import com.antharmaya.siphon.model.UnifiedJob
import com.antharmaya.siphon.ui.screens.BoxSettingsSheet
import com.antharmaya.siphon.ui.screens.FirstRunSheet
import com.antharmaya.siphon.ui.screens.GrabSheet
import com.antharmaya.siphon.ui.screens.JobDetailSheet
import com.antharmaya.siphon.ui.screens.PlaylistSheet
import com.antharmaya.siphon.ui.screens.QueueScreen
import com.antharmaya.siphon.ui.screens.ReviewSheet
import com.antharmaya.siphon.ui.screens.SnifferSheet
import com.antharmaya.siphon.ui.theme.SiphonTheme

class MainActivity : ComponentActivity() {
    private var pendingGrabUrl by mutableStateOf<String?>(null)
    private var pendingHeaders by mutableStateOf<Map<String, String>>(emptyMap())
    private var showGrabSheet by mutableStateOf(false)
    /** The link on the sheet was just shared by the person, so it may start by itself. */
    private var pendingMayStart by mutableStateOf(false)
    private var showSniffer by mutableStateOf(false)
    private var showSettings by mutableStateOf(false)
    private var showFirstRun by mutableStateOf(false)
    private var playlistLook by mutableStateOf<LinkLook.Collection?>(null)
    private var playlistOptions by mutableStateOf<GrabOptions?>(null)
    private var reviewJobKey by mutableStateOf<String?>(null)
    private var detailJobKey by mutableStateOf<String?>(null)

    private val notifPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        requestNotificationsIfNeeded()
        handleIncomingIntent(intent, recreated = savedInstanceState != null)

        val repo = (application as SiphonApp).repository
        // Ask how they'll run Siphon once, on a plain open. A shared link goes straight to its
        // download first; the question waits for the next open.
        if (savedInstanceState == null && repo.prefs.runMode == null && !repo.prefs.hasBoxConfig && !showGrabSheet) {
            showFirstRun = true
        }

        setContent {
            SiphonTheme {
                val state by repo.state.collectAsState()
                val reviewJob: UnifiedJob? = reviewJobKey?.let { k -> state.jobs.firstOrNull { it.key == k } }
                val detailJob: UnifiedJob? = detailJobKey?.let { k -> state.jobs.firstOrNull { it.key == k } }

                QueueScreen(
                    state = state,
                    onOpenAdd = {
                        pendingMayStart = false
                        pendingGrabUrl = ""
                        pendingHeaders = emptyMap()
                        showGrabSheet = true
                    },
                    onOpenSniffer = { showSniffer = true },
                    onOpenSettings = { showSettings = true },
                    onOpenReview = { reviewJobKey = it.key },
                    onOpenDetail = { detailJobKey = it.key },
                    onPause = { repo.pauseJob(it) },
                    onResume = { repo.resumeJob(it) },
                    onRetry = { repo.retryJob(it) },
                    onDelete = { repo.deleteJob(it) },
                    onPullBoxFile = { repo.pullBoxJobToDevice(it) },
                    onOpenSavedFile = { job ->
                        val first = job.savedFiles.firstOrNull()
                        if (first != null) repo.openSavedFile(first.uri, first.mimeType)
                    },
                    onClearBanner = { repo.clearBanner() },
                )

                if (showGrabSheet) {
                    GrabSheet(
                        initialUrl = pendingGrabUrl.orEmpty(),
                        initialHeaders = pendingHeaders,
                        prefs = repo.prefs,
                        state = state,
                        onDismiss = {
                            showGrabSheet = false
                            pendingGrabUrl = null
                            pendingHeaders = emptyMap()
                        },
                        onSubmit = { options ->
                            runCatching { repo.submitGrab(options) }
                                .onFailure { repo.showBanner(it.message ?: "Failed") }
                            showGrabSheet = false
                            pendingGrabUrl = null
                            pendingHeaders = emptyMap()
                        },
                        onLook = { u, h, id -> repo.look(u, h, id) },
                        onCancelLook = { repo.cancelLook(it) },
                        onChoose = { options, collection ->
                            playlistOptions = options
                            playlistLook = collection
                            showGrabSheet = false
                            pendingGrabUrl = null
                            pendingHeaders = emptyMap()
                        },
                        mayStart = pendingMayStart,
                        onAutoStart = { options, look ->
                            pendingMayStart = false
                            showGrabSheet = false
                            pendingGrabUrl = null
                            setIntent(Intent(this, MainActivity::class.java)) // so a rotation doesn't bring the link back
                            runCatching {
                                if (look is LinkLook.Collection) {
                                    val title = look.title?.takeIf { it.isNotBlank() } ?: "Playlist"
                                    val n = repo.submitGroup(options, GroupPick(title, look.entries), rememberChoices = false)
                                    "Queued $n from $title"
                                } else {
                                    repo.submitGrab(options, rememberChoices = false)
                                    "Downloading ${look.name ?: SiphonFormatters.urlHostOrRaw(options.url)}"
                                }
                            }.onSuccess { repo.showBanner(it) }.onFailure { repo.showBanner(it.message ?: "Failed") }
                        },
                    )
                }

                val pickFrom = playlistLook
                val pickOptions = playlistOptions
                if (pickFrom != null && pickOptions != null) {
                    PlaylistSheet(
                        look = pickFrom,
                        onDismiss = {
                            playlistLook = null
                            playlistOptions = null
                        },
                        onDownload = { pick ->
                            runCatching { repo.submitGroup(pickOptions, pick) }
                                .onSuccess { n -> repo.showBanner("Queued $n from ${pick.groupTitle}") }
                                .onFailure { repo.showBanner(it.message ?: "Failed") }
                            playlistLook = null
                            playlistOptions = null
                        },
                    )
                }

                if (reviewJob != null) {
                    ReviewSheet(
                        job = reviewJob,
                        onDismiss = { reviewJobKey = null },
                        onStartChoice = { preset, audioOnly, formatId ->
                            repo.startHeldJob(reviewJob, preset, audioOnly, formatId)
                            reviewJobKey = null
                        },
                    )
                }

                if (detailJob != null) {
                    JobDetailSheet(
                        job = detailJob,
                        fetchBoxLogs = { id -> repo.fetchBoxLog(id) },
                        onDismiss = { detailJobKey = null },
                        onOpenSavedFile = { uri, mime -> repo.openSavedFile(uri, mime) },
                        onShareSavedFile = { uri, mime -> repo.shareSavedFile(uri, mime) },
                        onPullBoxFile = { repo.pullBoxJobToDevice(detailJob) },
                    )
                }

                if (showSniffer) {
                    SnifferSheet(
                        onDismiss = { showSniffer = false },
                        onPickMedia = { media ->
                            showSniffer = false
                            pendingMayStart = false
                            pendingGrabUrl = media.url
                            pendingHeaders = media.headers
                            showGrabSheet = true
                        },
                        onGrab = { picks ->
                            // Straight to the phone: sniffed links carry this browser's session,
                            // which a box or the cloud doesn't have.
                            val failed = picks.count { pick ->
                                runCatching {
                                    repo.submitGrab(
                                        GrabOptions(
                                            url = pick.media.url,
                                            destination = "device",
                                            preset = repo.prefs.defaultPreset,
                                            audioOnly = pick.choice?.audioOnly == true,
                                            headers = pick.media.headers,
                                            formatSelector = pick.choice?.formatSelector,
                                        ),
                                        rememberChoices = false,
                                    )
                                }.isFailure
                            }
                            val added = picks.size - failed
                            repo.showBanner(
                                when {
                                    failed > 0 -> "Added $added, $failed couldn't be added"
                                    added == 1 -> "Added 1 download"
                                    else -> "Added $added downloads"
                                },
                            )
                        },
                    )
                }

                if (showSettings) {
                    BoxSettingsSheet(
                        prefs = repo.prefs,
                        state = state,
                        onPairCode = { url, code -> repo.pairBox(url, code) },
                        onConnectToken = { url, token -> repo.connectWithToken(url, token) },
                        onDisconnectBox = { repo.disconnectBox() },
                        onUpdateBoxSettings = { c, rl -> repo.updateBoxSettings(c, rl) },
                        onUpdateYtDlp = { repo.updateYtDlp() },
                        onClearCompleted = { repo.clearFinishedLocal() },
                        onChangeRunMode = {
                            showSettings = false
                            showFirstRun = true
                        },
                        onDismiss = { showSettings = false },
                    )
                }

                if (showFirstRun) {
                    FirstRunSheet(
                        current = repo.prefs.runMode,
                        onChoose = { mode ->
                            repo.prefs.runMode = mode
                            showFirstRun = false
                            if (mode.needsPairing && !state.boxConnected) showSettings = true
                        },
                        onDismiss = {
                            // Closing it counts as the default, so it isn't asked again.
                            if (repo.prefs.runMode == null) repo.prefs.runMode = RunMode.PHONE
                            showFirstRun = false
                        },
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?, recreated: Boolean = false) {
        if (intent == null) return
        pendingMayStart = Intake.mayStart(
            shared = intent.action == Intent.ACTION_SEND,
            redelivered = recreated || (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0,
            text = intent.getStringExtra(Intent.EXTRA_TEXT),
        )
        val extracted = when (intent.action) {
            Intent.ACTION_SEND -> SiphonFormatters.extractUrlFromShareText(intent.getStringExtra(Intent.EXTRA_TEXT))
            Intent.ACTION_VIEW -> intent.dataString?.let { SiphonFormatters.extractUrlFromShareText(it) ?: it }
            else -> null
        }
        if (!extracted.isNullOrBlank()) {
            pendingGrabUrl = extracted
            pendingHeaders = emptyMap()
            showGrabSheet = true
        }
    }

    private fun requestNotificationsIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }
}
