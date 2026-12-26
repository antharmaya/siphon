package com.antharmaya.siphon.data

import com.antharmaya.siphon.R
import com.antharmaya.siphon.model.say
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import com.antharmaya.siphon.engine.DownloadService
import com.antharmaya.siphon.engine.EscalationRequest
import com.antharmaya.siphon.engine.EscalationResult
import com.antharmaya.siphon.engine.EscalationRules
import com.antharmaya.siphon.engine.Escalator
import com.antharmaya.siphon.engine.YtDlpUpdatePolicy
import com.antharmaya.siphon.engine.LocalDownloadResult
import com.antharmaya.siphon.engine.LocalDownloader
import com.antharmaya.siphon.engine.PagePeek
import com.antharmaya.siphon.model.BoxJob
import com.antharmaya.siphon.model.BoxSettings
import com.antharmaya.siphon.model.BoxStatus
import com.antharmaya.siphon.model.CreateJobRequest
import com.antharmaya.siphon.model.GrabOptions
import com.antharmaya.siphon.model.GroupPick
import com.antharmaya.siphon.model.InStep
import com.antharmaya.siphon.model.JobOrigin
import com.antharmaya.siphon.model.JobProgress
import com.antharmaya.siphon.model.LinkLook
import com.antharmaya.siphon.model.LocalJobRecord
import com.antharmaya.siphon.model.SavedFileRef
import com.antharmaya.siphon.model.SiphonFormatters
import com.antharmaya.siphon.model.SiphonPreset
import com.antharmaya.siphon.model.StartJobRequest
import com.antharmaya.siphon.model.UnifiedJob
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.isActive
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.UUID

data class SiphonUiState(
    val jobs: List<UnifiedJob> = emptyList(),
    val boxConnected: Boolean = false,
    val boxStatus: BoxStatus? = null,
    val boxSettings: BoxSettings = BoxSettings(),
    val boxError: String? = null,
    /** When the paired machine last answered (epoch ms), so "can't reach it" can say since when. */
    val boxSeenAt: Long? = null,
    val boxPaired: Boolean = false,
    /** Counts files fetched from the paired machine, so the library knows to look again. */
    val broughtHere: Int = 0,
    val pullingBoxIds: Set<String> = emptySet(),
    val ytDlpVersion: String = "",
    val updatingYtDlp: Boolean = false,
    val bannerMessage: String? = null,
    val ownPlaces: List<com.antharmaya.siphon.send.OwnPlace> = emptyList(),
    /** Asked once, when it is good for something: null, or whether the phone has already stopped one. */
    val askToKeepGoing: Boolean? = null,
    /** Counts up when a choice was changed on another device. */
    val looks: Int = 0,
)

/** The app went down this often with one download: it isn't started by itself any more. */
private const val FALLS = 2

class SiphonRepository(private val context: Context, val whyClosed: com.antharmaya.siphon.engine.WhyClosed = com.antharmaya.siphon.engine.WhyClosed(context)) {
    val prefs = SiphonPrefs(context)
    val boxClient = BoxClient(context, prefs)
    val localDownloader = LocalDownloader(context, { prefs.useInAppSignIn }, { prefs.choices }, { host, page -> prefs.blockAds && blocker.rules.blocks(host, page) }, ::mendEngine)
    val sender = com.antharmaya.siphon.send.Sender(context) { prefs.ownPlaces }
    private val pagePeek = PagePeek()
    /** Titles and pictures for links and saved files, wherever the download runs. */
    val faces: Faces by lazy { Faces(context, scope, pagePeek::peek) }

    /** Where a failed on-device job goes when "Send to Box if the phone fails" is on. */
    var escalator: Escalator = BoxEscalator(boxClient)

    /** Uploads to the hub's R2 vault (only when the paired server is the hub). */
    val vaultClient = VaultClient(
        client = okhttp3.OkHttpClient.Builder()
            .connectTimeout(20, java.util.concurrent.TimeUnit.SECONDS)
            .writeTimeout(120, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(120, java.util.concurrent.TimeUnit.SECONDS)
            .build(),
        baseUrl = { prefs.boxUrl },
        authHeaders = { prefs.boxAuthHeaders() },
        tempDir = context.cacheDir,
    )

    /** True when the paired server is the hub, which has a vault (a desktop Box has none). */
    val hubHasVault: Boolean
        get() = _state.value.boxStatus?.features?.contains("vault") == true

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + whyClosed.catcher)

    /** Whether what was kept is still on the web: asked only when the person asks. */
    val gone by lazy { com.antharmaya.siphon.engine.GoneWatch(context, scope, localDownloader::stillThere) }
    private val localJobsLock = Any()
    private val localJobs = mutableListOf<LocalJobRecord>()
    private val boxJobsMap = LinkedHashMap<String, BoxJob>()
    private var sseJob: Job? = null

    private val _state = MutableStateFlow(
        SiphonUiState(ytDlpVersion = prefs.ytDlpVersion, ownPlaces = prefs.ownPlaces),
    )
    val state: StateFlow<SiphonUiState> = _state.asStateFlow()

    private val net = context.getSystemService(android.net.ConnectivityManager::class.java)

    private var waited = false

    init {
        var cut = false
        val fell = fellLastTime()
        synchronized(localJobsLock) {
            localJobs.addAll(
                prefs.loadLocalJobs().distinctBy { it.id }.onEach { if (it.status == "active") cut = true }.map { j ->
                    // Cut off with the app, not paused by anyone: it goes back in line.
                    if (j.status != "active") return@map j
                    val falls = j.falls + if (fell) 1 else 0
                    // Started again each time, one bad download would close the app for ever.
                    if (falls >= FALLS) j.copy(status = "error", stage = "failed", progress = null, falls = 0, error = say(R.string.closed_twice))
                    else j.copy(status = "pending", stage = "queued", progress = null, falls = falls)
                },
            )
        }
        publishJobs()
        if (cut && endedByPhone()) stoppedByPhone()
        _state.update { it.copy(askToKeepGoing = toAsk()) }
        watchNetwork()
        // Unfinished files belong to jobs still in the list; anything else is left over.
        val unfinished = synchronized(localJobsLock) { localJobs.filter { it.status != "done" }.map { it.id }.toSet() }
        scope.launch { localDownloader.keepOnly(unfinished) }
        scope.launch { faces.state.map { it.faces }.distinctUntilChanged().drop(1).collect { publishJobs() } }
        if (prefs.hasBoxConfig) {
            connectBoxStream()
        }
        maybeAutoUpdateYtDlp()
    }

    /**
     * Quietly keep yt-dlp fresh: on first launch on any network, then weekly on unmetered
     * networks, never while a download runs. See [YtDlpUpdatePolicy].
     */
    fun maybeAutoUpdateYtDlp() {
        scope.launch {
            val now = System.currentTimeMillis()
            val running = synchronized(localJobsLock) { localJobs.any { it.status == "active" } }
            val metered = runCatching {
                val cm = context.getSystemService(android.net.ConnectivityManager::class.java)
                cm?.isActiveNetworkMetered ?: true
            }.getOrDefault(true)
            val due = YtDlpUpdatePolicy.shouldCheck(
                nowMs = now,
                lastSuccessMs = prefs.ytDlpLastUpdateOkMs,
                lastAttemptMs = prefs.ytDlpLastUpdateAttemptMs,
                lastAttemptFailed = prefs.ytDlpLastUpdateFailed,
                metered = metered,
                jobsRunning = running,
            )
            if (!due || _state.value.updatingYtDlp) return@launch
            prefs.ytDlpLastUpdateAttemptMs = now
            val res = localDownloader.updateYtDlp(waitSeconds = 0)
            prefs.ytDlpLastUpdateFailed = res.isFailure
            if (res.isSuccess) prefs.ytDlpLastUpdateOkMs = System.currentTimeMillis()
            val ver = localDownloader.ytDlpVersion()
            if (ver.isNotBlank()) {
                prefs.ytDlpVersion = ver
                _state.update { it.copy(ytDlpVersion = ver) }
            }
        }
    }

    /** A download failed the way it does when a site has changed: is there a newer yt-dlp? Asked at most every few hours. */
    private fun mendEngine(): Boolean {
        val now = System.currentTimeMillis()
        if (now - maxOf(prefs.ytDlpLastUpdateOkMs, prefs.ytDlpLastUpdateAttemptMs) < YtDlpUpdatePolicy.MEND_AFTER_MS) return false
        prefs.ytDlpLastUpdateAttemptMs = now
        val before = localDownloader.ytDlpVersion()
        val res = localDownloader.updateYtDlp(waitSeconds = 0)
        prefs.ytDlpLastUpdateFailed = res.isFailure
        if (res.isFailure) return false
        prefs.ytDlpLastUpdateOkMs = System.currentTimeMillis()
        val ver = localDownloader.ytDlpVersion()
        prefs.ytDlpVersion = ver
        _state.update { it.copy(ytDlpVersion = ver) }
        return ver != before
    }

    /** Starts anything still in line. Called when the app comes into view, when Android allows it. */
    fun carryOn() {
        if (waitsForWifi()) return
        if (synchronized(localJobsLock) { localJobs.any { it.status == "pending" } }) DownloadService.kick(context)
    }

    fun clearBanner() {
        _state.update { it.copy(bannerMessage = null) }
    }

    fun showBanner(msg: String) {
        _state.update { it.copy(bannerMessage = msg) }
    }

    /** [rememberChoices] saves these options as the Grab sheet's defaults; quick grabs pass false. */
    fun submitGrab(options: GrabOptions, rememberChoices: Boolean = true): String {
        faces.learn(mapOf(options.url to Face(options.title, options.thumb)))
        if (options.thumb == null) faces.want(listOf(options.url))
        val place = ownPlace(options.destination)
        if (place == null && options.destination != "device") {
            if (!prefs.hasBoxConfig) {
                throw IllegalStateException(say(R.string.box_first))
            }
            scope.launch {
                runCatching {
                    boxClient.createJob(
                        CreateJobRequest(
                            url = options.url,
                            preset = SiphonPreset.away(options.preset).id,
                            audio = options.audioOnly,
                            format = options.formatSelector,
                            section = options.section?.takeIf { it.isNotBlank() },
                            sponsorblock = options.sponsorBlock,
                            playlist = options.playlist,
                            dest = options.destination,
                            category = options.category?.takeIf { it.isNotBlank() },
                            hold = options.reviewFirst,
                        ),
                    )
                }.onFailure { e ->
                    showBanner(e.message ?: say(R.string.box_failed))
                }
            }
            return "box"
        }

        if (rememberChoices) prefs.defaultDestination = "device"
        if (options.playlist || com.antharmaya.siphon.engine.sites.Magnets.isOne(options.url)) longOne()
        val id = options.id ?: newJobId()
        val record = LocalJobRecord(
            id = id,
            url = options.url,
            title = options.title,
            thumb = options.thumb,
            pieces = options.pieces,
            author = options.author,
            links = options.links,
            status = if (options.reviewFirst) "held" else "pending",
            stage = if (options.reviewFirst) "inspecting" else "queued",
            preset = options.preset.id,
            audioOnly = options.audioOnly,
            selectedFormat = options.formatSelector,
            section = options.section?.takeIf { it.isNotBlank() },
            sponsorBlock = options.sponsorBlock,
            playlist = options.playlist,
            engineMode = options.engineMode.id,
            category = options.category?.takeIf { it.isNotBlank() },
            headers = options.headers,
            added = nowIso(),
            sendTo = place?.id,
            below = options.below,
        )
        synchronized(localJobsLock) {
            // The button was tapped twice before its screen was gone: that is one wish. Twice in the list, no list can be
            // drawn any more, and the app closed each time it was opened.
            if (localJobs.any { it.id == id }) return id
            localJobs.add(0, record)
            prefs.saveLocalJobs(localJobs)
        }
        publishJobs()

        if (options.reviewFirst) {
            inspectLocalJob(id)
        } else {
            DownloadService.kick(context)
        }
        return id
    }

    fun newJobId(): String = UUID.randomUUID().toString().replace("-", "").take(8)

    /** The page's own title and picture, usually in under a second (see [PagePeek]). */
    suspend fun peek(url: String): PagePeek.Peek? = withContext(Dispatchers.IO) { pagePeek.peek(url) }

    /** Everything Siphon saved on this phone, newest first: the library. */
    suspend fun library(): List<LibraryItem> = withContext(Dispatchers.IO) {
        val jobs = synchronized(localJobsLock) { localJobs.toList() }
        val items = LibraryStore.load(context, jobs, faces.state.value.kept)
        // Files saved before Siphon kept pictures: work out where they came from and fetch one.
        val from by lazy { prefs.savedFrom() + boxNames() }
        items.filter { it.kept == null && it.kind != LibraryItem.Kind.PHOTO }.forEach { i -> (i.url ?: from[i.name])?.let { faces.keep(listOf(i.uri), it, null, null) } }
        readWords(items)
        letGoOfGone(items)
        items
    }

    /**
     * A download whose file was deleted elsewhere (in another app, by a cleaner) goes from Home too, so Home, the
     * library and the viewer never disagree. Only files missing from the library just read, and confirmed gone by
     * Android one by one ([LibraryStore.surelyGone]); a library that couldn't be read lets go of nothing.
     */
    private fun letGoOfGone(items: List<LibraryItem>) {
        if (items.isEmpty()) return
        val here = items.mapTo(HashSet()) { it.uri }
        val missing = synchronized(localJobsLock) { localJobs.filter { it.status == "done" }.flatMap { j -> j.savedFiles.map { it.uri } }.filter { it.isNotBlank() && it !in here } }
        val gone = missing.filter { LibraryStore.surelyGone(context, it) }.toSet()
        if (gone.isEmpty()) return
        synchronized(localJobsLock) {
            for (i in localJobs.indices) { val j = localJobs[i]; if (j.savedFiles.any { it.uri in gone }) localJobs[i] = j.copy(savedFiles = j.savedFiles.filterNot { it.uri in gone }) }
            localJobs.removeAll { it.status == "done" && it.savedFiles.isEmpty() }
            prefs.saveLocalJobs(localJobs)
        }
        gone.forEach { faces.forget(it); runCatching { words.remove(it) } }
        publishJobs()
    }

    /** The words inside what was kept, for searching the Library; see [TextIndex]. */
    val words: TextIndex by lazy { TextIndex(context) }

    /**
     * The picture a film shows at [atMs], kept as a photo beside it: "Night walk 1m23s.jpg". The film is not touched.
     * Null when the phone can't take a picture of that moment.
     */
    suspend fun keepFrame(film: LibraryItem, atMs: Long): com.antharmaya.siphon.model.SavedFileRef? = withContext(Dispatchers.IO) {
        runCatching {
            val still = android.media.MediaMetadataRetriever().run {
                try { setDataSource(context, android.net.Uri.parse(film.uri)); getFrameAtTime(atMs * 1000, android.media.MediaMetadataRetriever.OPTION_CLOSEST) } finally { release() }
            } ?: return@runCatching null
            val draft = java.io.File(context.cacheDir, "frame-${System.nanoTime()}.jpg")
            try {
                draft.outputStream().use { still.compress(android.graphics.Bitmap.CompressFormat.JPEG, 95, it) }
                still.recycle()
                com.antharmaya.siphon.engine.MediaStoreSaver.saveFileToDownloads(context, draft, "${film.title.take(80)} ${Cut.stamp(atMs)}.jpg", "image/jpeg")
            } finally { draft.delete() }
        }.getOrNull().also { if (it != null) shelves.changed() }
    }

    /** How far a stretch of film being kept has come, 0..1; null when none is. */
    val cutting = kotlinx.coroutines.flow.MutableStateFlow<Float?>(null)

    /**
     * Keeps the stretch [from]..[to] of a film as a film of its own beside it. It goes on if its screen is left, and
     * says when it is done. One at a time.
     */
    fun keepStretch(film: LibraryItem, from: Long, to: Long, done: String, failed: String) {
        if (cutting.value != null) return
        cutting.value = 0f
        scope.launch {
            val draft = java.io.File(context.cacheDir, "stretch-${System.nanoTime()}.mp4")
            val kept = try {
                if (Cut.stretch(context, android.net.Uri.parse(film.uri), from, to, draft) { cutting.value = it } && draft.length() > 0)
                    runCatching { com.antharmaya.siphon.engine.MediaStoreSaver.saveFileToDownloads(context, draft, Cut.partName(film.title, from, to), "video/mp4") }.getOrNull()
                else null
            } finally { draft.delete(); cutting.value = null }
            if (kept != null) shelves.changed()
            showBanner(if (kept != null) done else failed)
        }
    }

    /** Keeps a piece of a picture as a picture of its own beside it. */
    suspend fun keepPiece(photo: LibraryItem, part: Cut.Part): com.antharmaya.siphon.model.SavedFileRef? = withContext(Dispatchers.IO) {
        val png = photo.mimeType.equals("image/png", true)
        val draft = java.io.File(context.cacheDir, "piece-${System.nanoTime()}")
        val kept = try {
            if (Cut.piece(context, android.net.Uri.parse(photo.uri), part, png, draft))
                runCatching { com.antharmaya.siphon.engine.MediaStoreSaver.saveFileToDownloads(context, draft, Cut.pieceName(photo.title, png), if (png) "image/png" else "image/jpeg") }.getOrNull()
            else null
        } finally { draft.delete() }
        if (kept != null) shelves.changed()
        kept
    }

    /** Everything kept, one copy for every screen: see [Shelves]. */
    val shelves by lazy { Shelves(context, scope, ::library) }

    private val _excerpts = MutableStateFlow<Map<String, String>>(emptyMap())

    /** The first words of each thing to read, by its address, for the lines under its title. */
    val excerpts: StateFlow<Map<String, String>> = _excerpts.asStateFlow()

    private val reading = kotlinx.coroutines.sync.Mutex()

    /** Reads, in the background, the words of what the index doesn't have yet; then the excerpts are told again. */
    private fun readWords(items: List<LibraryItem>) {
        scope.launch {
            reading.withLock {
                runCatching {
                    val known = words.known()
                    // Read once: a file with no words in it is noted as empty, not read again every time.
                    items.filter { it.uri !in known && TextIndex.readable(it) }.forEach { i -> words.put(i.uri, i.title, TextIndex.textOf(context, i).orEmpty()) }
                    // A film is found by what is said in it: its subtitle files' lines go in under the film.
                    items.filter { it.kind == LibraryItem.Kind.VIDEO && it.uri !in known }.forEach { v ->
                        val subs = com.antharmaya.siphon.ui.app.beside(v, items)
                        if (subs.isNotEmpty()) words.put(v.uri, v.title, subs.mapNotNull { s -> runCatching { context.contentResolver.openInputStream(android.net.Uri.parse(s.uri))?.use { String(it.readBytes().let { b -> if (b.size > TextIndex.MOST * 3) b.copyOf(TextIndex.MOST * 3) else b }, Charsets.UTF_8) }?.let { TextIndex.wordsOfSubtitles(it, s.name.substringAfterLast('.', "")) } }.getOrNull() }.joinToString("\n\n"))
                    }
                    // A Library that couldn't be read says nothing about what was deleted.
                    if (items.isNotEmpty()) words.keepOnly(items.mapTo(HashSet()) { it.uri })
                    _excerpts.value = words.excerpts(items.filter { it.kind == LibraryItem.Kind.READ }.map { it.uri })
                }
            }
        }
    }

    /** Addresses whose words hold [query]; empty when nothing does or the index can't be read. */
    suspend fun findWords(query: String): Set<String> = withContext(Dispatchers.IO) { runCatching { words.search(query) }.getOrDefault(emptySet()) }

    /**
     * Keeps a page as [what] (see [com.antharmaya.siphon.model.Picks.keep]) in the queue, so it goes on with the app
     * closed. [read]: what the browser already read of it, with the person's sign-in; the job uses that.
     */
    fun keepPage(url: String, title: String?, what: Int, read: com.antharmaya.siphon.engine.page.Article?, signedIn: Boolean) {
        scope.launch {
            val id = newJobId()
            if (read != null) com.antharmaya.siphon.engine.page.KeepPage.writeDraft(context, id, read)
            runCatching { submitGrab(GrabOptions(url, "device", formatSelector = com.antharmaya.siphon.model.Picks.keep(what, signedIn), id = id, title = title), rememberChoices = false) }
                .onFailure { showBanner(it.message ?: say(R.string.didnt_start)) }
        }
    }

    /** A kept page's file stands for it: the reader opens its copy, and the search finds its words. */
    private fun kept(k: com.antharmaya.siphon.engine.page.KeepPage.Kept) {
        k.files.forEach { f -> faces.keepPage(f.uri, k.url, k.title, k.copy?.path) }
        if (k.text.isNotBlank()) scope.launch { runCatching { words.put(k.main.uri, k.title, k.text) } }
    }

    /**
     * The reader's "Save a copy as": the readable copy at [copy] kept again, in the background so leaving the reader
     * doesn't stop it. Said in the banner when it is there.
     */
    fun keepAgain(copy: java.io.File, what: com.antharmaya.siphon.engine.page.KeepPage.As) {
        scope.launch {
            when (val r = localDownloader.keepAgain(copy, what)) {
                is com.antharmaya.siphon.engine.page.KeepPage.Result.Done -> { kept(r.kept); _state.update { it.copy(broughtHere = it.broughtHere + 1) }; showBanner(say(R.string.kept_in, "Downloads/Siphon/${com.antharmaya.siphon.engine.page.KeepPage.FOLDER}")) }
                is com.antharmaya.siphon.engine.page.KeepPage.Result.Failed -> showBanner(r.why)
            }
        }
    }

    /** Shared text without a link, kept as a note in Downloads/Siphon/Notes. */
    /** Files another app shared, kept beside the downloads. How many were kept. */
    suspend fun keepShared(files: List<android.net.Uri>): Int = withContext(Dispatchers.IO) {
        files.count { u -> runCatching { SharedFiles.keep(context, u) }.onFailure { android.util.Log.w("Siphon", "shared file not kept", it) }.isSuccess }
    }

    suspend fun keepNote(text: String, subject: String?): Result<SavedFileRef> = withContext(Dispatchers.IO) { runCatching { Notes.keep(context, text, subject, words) } }

    /** File name → link, for what the paired machine downloaded. */
    private fun boxNames(): Map<String, String> = synchronized(boxJobsMap) { boxJobsMap.values.flatMap { j -> j.files.map { SiphonFormatters.sanitizeFilename(it.substringAfterLast('/')) to j.url } } }.toMap()

    /** Deletes a saved file from the phone. False when Android won't let Siphon (not its file any more). */
    suspend fun deleteSaved(item: LibraryItem): Boolean = withContext(Dispatchers.IO) {
        val ok = LibraryStore.delete(context, item)
        if (ok) {
            faces.forget(item.uri)
            runCatching { words.remove(item.uri) }
            synchronized(localJobsLock) {
                for (i in localJobs.indices) {
                    val j = localJobs[i]
                    if (j.savedFiles.any { it.uri == item.uri }) localJobs[i] = j.copy(savedFiles = j.savedFiles.filterNot { it.uri == item.uri })
                }
                localJobs.removeAll { it.status == "done" && it.savedFiles.isEmpty() }
                prefs.saveLocalJobs(localJobs)
            }
            publishJobs()
            shelves.changed()
        }
        ok
    }

    /** What a link is, looked at off the main thread (see [LocalDownloader.look]). */
    suspend fun look(url: String, headers: Map<String, String>, lookId: String, cap: Int = com.antharmaya.siphon.model.LinkLooks.FIRST): LinkLook =
        withContext(Dispatchers.IO) { localDownloader.look(url, headers, lookId, cap) }

    /** A torrent file on this phone, kept by Siphon; gives the magnet link that stands for it. */
    suspend fun openTorrent(uri: android.net.Uri): String = withContext(Dispatchers.IO) {
        val bytes = context.contentResolver.openInputStream(uri)?.use { s -> s.readBytes().also { if (it.size > 20_000_000) throw IllegalArgumentException(say(R.string.tor_too_large)) } } ?: throw IllegalArgumentException(say(R.string.file_didnt_open))
        localDownloader.torrents.keep(bytes)
    }

    /** What a page holds, read as it stands in the browser, after its own scripts have filled it in. */
    suspend fun offer(url: String, html: String, title: String?): LinkLook? = withContext(Dispatchers.IO) { localDownloader.offer(url, html, title, null) }

    /** Ads and trackers, kept out of the in-app browser. */
    val blocker by lazy { com.antharmaya.siphon.engine.Blocker(java.io.File(context.filesDir, "lists"), okhttp3.OkHttpClient()).also { b -> scope.launch(Dispatchers.IO) { runCatching { b.ready() } } } }

    fun cancelLook(lookId: String) = localDownloader.cancelLook(lookId)

    /**
     * The picks from a playlist sheet: one job per entry, sharing a group id and title so the
     * queue shows them together and can pause, retry or remove them as one.
     */
    fun submitGroup(options: GrabOptions, pick: GroupPick, rememberChoices: Boolean = true): Int {
        if (pick.entries.isEmpty()) return 0
        if (pick.entries.size >= 5) longOne()
        faces.learn(pick.entries.associate { it.url to Face(it.title, it.thumb) })
        faces.want(pick.entries.filter { it.referer == null }.map { it.url })
        val place = ownPlace(options.destination)
        if (place == null && options.destination != "device") {
            if (!prefs.hasBoxConfig) throw IllegalStateException(say(R.string.box_first))
            scope.launch {
                var failed = 0
                pick.entries.forEach { e ->
                    runCatching {
                        boxClient.createJob(
                            CreateJobRequest(
                                url = e.url,
                                preset = SiphonPreset.away(options.preset).id,
                                audio = options.audioOnly,
                                sponsorblock = options.sponsorBlock,
                                playlist = false,
                                dest = options.destination,
                                category = (options.category ?: pick.groupTitle).takeIf { it.isNotBlank() },
                            ),
                        )
                    }.onFailure { failed++ }
                }
                if (failed > 0) showBanner(say(R.string.box_not_sent, failed, pick.entries.size))
            }
            return pick.entries.size
        }
        val groupId = "g" + UUID.randomUUID().toString().replace("-", "").take(7)
        val now = nowIso()
        val records = pick.entries.map { e ->
            LocalJobRecord(
                id = UUID.randomUUID().toString().replace("-", "").take(8),
                url = e.url,
                title = e.title,
                thumb = e.thumb,
                selectedFormat = e.kind?.let(com.antharmaya.siphon.model.Picks::item),
                preset = options.preset.id,
                audioOnly = options.audioOnly,
                sponsorBlock = options.sponsorBlock,
                playlist = false,
                engineMode = options.engineMode.id,
                category = options.category?.takeIf { it.isNotBlank() },
                headers = options.headers + listOfNotNull(e.referer?.let { "Referer" to it }),
                added = now,
                groupId = groupId,
                groupTitle = pick.groupTitle,
                groupIndex = e.index,
                sendTo = place?.id,
            )
        }
        synchronized(localJobsLock) {
            // The runner takes the oldest pending job first (the last in the list), so the picks go
            // in reversed: the playlist then downloads in its own order.
            localJobs.addAll(0, records.asReversed())
            prefs.saveLocalJobs(localJobs)
        }
        publishJobs()
        DownloadService.kick(context)
        return records.size
    }

    fun inspectLocalJob(id: String) {
        scope.launch {
            mutateLocal(id) { it.copy(status = "held", stage = "inspecting", error = null) }
            val current = getLocal(id) ?: return@launch
            runCatching {
                localDownloader.inspect(current.url, current.headers) { log ->
                    appendLocalLog(id, log)
                }
            }.onSuccess { (found, title) ->
                mutateLocal(id) {
                    it.copy(
                        status = "held",
                        stage = "ready",
                        title = title ?: it.title,
                        found = found,
                        error = null,
                    )
                }
            }.onFailure { e ->
                mutateLocal(id) {
                    it.copy(
                        status = "held",
                        stage = "failed",
                        error = e.message ?: say(R.string.box_refused_link),
                    )
                }
            }
        }
    }

    fun startHeldJob(job: UnifiedJob, preset: SiphonPreset, audioOnly: Boolean, formatId: String?) {
        if (job.origin == JobOrigin.BOX) {
            scope.launch {
                runCatching {
                    boxClient.startJob(job.id, StartJobRequest(preset = SiphonPreset.away(preset).id, audio = audioOnly, format = formatId))
                }.onFailure { e -> showBanner(e.message ?: say(R.string.box_refused_link)) }
            }
            return
        }
        mutateLocal(job.id) {
            it.copy(
                status = "pending",
                stage = "queued",
                preset = preset.id,
                audioOnly = audioOnly,
                selectedFormat = formatId,
                error = null,
            )
        }
        DownloadService.kick(context)
    }

    fun pauseJob(job: UnifiedJob) {
        if (job.origin == JobOrigin.BOX) {
            scope.launch { runCatching { boxClient.pauseJob(job.id) }.onFailure { showBanner(it.message ?: say(R.string.box_action)) } }
            return
        }
        if (job.status == "active") {
            DownloadService.pause(context, job.id)
        } else {
            mutateLocal(job.id) { it.copy(status = "paused", stage = "queued") }
        }
    }

    /** Enough of a live stream: what is here becomes the file. */
    fun finishJob(job: UnifiedJob) = localDownloader.finish(job.id)

    fun resumeJob(job: UnifiedJob) {
        if (job.origin == JobOrigin.BOX) {
            scope.launch { runCatching { boxClient.resumeJob(job.id) }.onFailure { showBanner(it.message ?: say(R.string.box_action)) } }
            return
        }
        mutateLocal(job.id) { it.copy(status = "pending", stage = "queued", error = null) }
        DownloadService.kick(context)
    }

    fun retryJob(job: UnifiedJob) {
        if (job.origin == JobOrigin.BOX) {
            scope.launch { runCatching { boxClient.retryJob(job.id) }.onFailure { showBanner(it.message ?: say(R.string.box_action)) } }
            return
        }
        if (job.status == "held") {
            inspectLocalJob(job.id)
            return
        }
        mutateLocal(job.id) {
            it.copy(status = "pending", stage = "queued", error = null, progress = null)
        }
        DownloadService.kick(context)
    }

    fun deleteJob(job: UnifiedJob) {
        if (job.origin == JobOrigin.BOX) {
            scope.launch { runCatching { boxClient.deleteJob(job.id) }.onFailure { showBanner(it.message ?: say(R.string.box_action)) } }
            return
        }
        if (job.status == "active") {
            DownloadService.pause(context, job.id)
        }
        synchronized(localJobsLock) {
            localJobs.removeAll { it.id == job.id }
            prefs.saveLocalJobs(localJobs)
        }
        publishJobs()
        // After the engine has let go of them.
        scope.launch { kotlinx.coroutines.delay(1_500); localDownloader.forget(job.id) }
    }

    /** Files that went below: their downloads leave the list, and nothing of them stays on Home. */
    fun forgetSaved(uris: Set<String>) {
        if (uris.isEmpty()) return
        synchronized(localJobsLock) {
            localJobs.removeAll { j -> j.savedFiles.isNotEmpty() && j.savedFiles.all { it.uri in uris } }
            prefs.saveLocalJobs(localJobs)
        }
        uris.forEach(faces::forget)
        publishJobs()
        shelves.changed()
    }

    /** A download that went below leaves no trace in the list once it is there. */
    fun dropLocal(id: String) {
        synchronized(localJobsLock) { localJobs.removeAll { it.id == id }; prefs.saveLocalJobs(localJobs) }
        publishJobs()
    }

    fun clearFinishedLocal() {
        synchronized(localJobsLock) {
            localJobs.removeAll { it.status == "done" }
            prefs.saveLocalJobs(localJobs)
        }
        publishJobs()
    }

    fun pullBoxJobToDevice(job: UnifiedJob) {
        if (job.origin != JobOrigin.BOX || job.boxFiles.isEmpty()) return
        scope.launch {
            _state.update { it.copy(pullingBoxIds = it.pullingBoxIds + job.id) }
            try {
                val saved = job.boxFiles.mapIndexed { idx, remotePath ->
                    boxClient.downloadJobFileToDevice(job.id, idx, remotePath.substringAfterLast('/')).uri
                }
                faces.keep(saved, job.url, job.title.takeIf { saved.size == 1 }, job.thumb)
                _state.update { it.copy(broughtHere = it.broughtHere + 1) }
                showBanner(if (saved.size == 1) say(R.string.on_phone_now) else say(R.string.n_on_phone_now, saved.size))
            } catch (e: Throwable) {
                showBanner(say(R.string.save_failed, e.message))
            } finally {
                _state.update { it.copy(pullingBoxIds = it.pullingBoxIds - job.id) }
            }
        }
    }

    suspend fun fetchBoxLog(jobId: String): List<String> = boxClient.getLog(jobId)

    suspend fun pairBox(url: String, code: String): Result<BoxStatus> = runCatching {
        val st = boxClient.pair(url, code)
        val settings = runCatching { boxClient.getSettings() }.getOrDefault(BoxSettings())
        _state.update { it.copy(boxStatus = st, boxSettings = settings, boxConnected = true, boxError = null, boxPaired = true, boxSeenAt = System.currentTimeMillis()) }
        connectBoxStream()
        st
    }

    suspend fun connectWithToken(url: String, token: String): Result<BoxStatus> = runCatching {
        val st = boxClient.connectWithToken(url, token)
        val settings = runCatching { boxClient.getSettings() }.getOrDefault(BoxSettings())
        _state.update { it.copy(boxStatus = st, boxSettings = settings, boxConnected = true, boxError = null, boxPaired = true, boxSeenAt = System.currentTimeMillis()) }
        connectBoxStream()
        st
    }

    fun disconnectBox() {
        sseJob?.cancel()
        sseJob = null
        prefs.clearBoxAuth()
        synchronized(boxJobsMap) { boxJobsMap.clear() }
        if (prefs.defaultDestination != "device") prefs.defaultDestination = "device"
        _state.update {
            it.copy(boxConnected = false, boxStatus = null, boxError = null, boxPaired = false, boxSeenAt = null)
        }
        publishJobs()
    }

    fun updateBoxSettings(concurrency: Int?, rateLimit: Long?) {
        scope.launch {
            runCatching {
                val updated = boxClient.patchSettings(concurrency, rateLimit)
                _state.update { it.copy(boxSettings = updated) }
            }.onFailure { e -> showBanner(e.message ?: say(R.string.box_action)) }
        }
    }

    fun updateYtDlp() {
        scope.launch {
            _state.update { it.copy(updatingYtDlp = true) }
            val res = localDownloader.updateYtDlp()
            val ver = localDownloader.ytDlpVersion()
            if (ver.isNotBlank()) prefs.ytDlpVersion = ver
            if (res.isSuccess) {
                prefs.ytDlpLastUpdateOkMs = System.currentTimeMillis()
                prefs.ytDlpLastUpdateFailed = false
            }
            _state.update {
                it.copy(
                    updatingYtDlp = false,
                    ytDlpVersion = ver.ifBlank { it.ytDlpVersion },
                    bannerMessage = res.getOrElse { it.message ?: say(R.string.box_action) },
                )
            }
        }
    }

    fun connectBoxStream() {
        sseJob?.cancel()
        com.antharmaya.siphon.engine.SentLinks.plan(context, prefs.hasBoxConfig && prefs.takesSentLinks)
        if (!prefs.hasBoxConfig) return
        _state.update { it.copy(boxPaired = true) }
        sseJob = scope.launch {
            var backoff = 1_500L
            // Live stream failures while the box itself answered. Some paths (a Cloudflare quick
            // tunnel, some proxies) block or buffer event streams; after two, poll instead.
            var streamFailures = 0
            while (true) {
                val reachable = runCatching {
                    val st = boxClient.status()
                    val settings = runCatching { boxClient.getSettings() }.getOrDefault(BoxSettings())
                    _state.update { it.copy(boxStatus = st, boxSettings = settings, boxError = null, boxPaired = true, boxSeenAt = System.currentTimeMillis()) }
                    if (settings.shared != null) inStep(settings)
                }.onFailure { e ->
                    _state.update { it.copy(boxConnected = false, boxError = e.message) }
                }.isSuccess

                if (reachable && streamFailures >= 2) {
                    pollBox(60_000L)
                    streamFailures = 1 // try the live stream once more, then back to polling
                    continue
                }

                var cleanEnd = false
                var opened = false
                try {
                    coroutineScope {
                        val watchdog = launch {
                            delay(10_000L)
                            if (!opened) throw java.io.IOException("event stream sent nothing")
                        }
                        boxClient.eventsFlow().collect { ev ->
                            if (ev !is BoxEvent.Connected || ev.connected) opened = true
                            handleBoxEvent(ev)
                            if (ev is BoxEvent.Connected && ev.connected) backoff = 1_500L
                        }
                        watchdog.cancel()
                    }
                    cleanEnd = true
                } catch (e: kotlinx.coroutines.CancellationException) {
                    if (!isActive) throw e
                } catch (_: Throwable) {
                }
                if (cleanEnd && opened) {
                    // The hub closes each event stream after ~20 s; reconnect right away.
                    streamFailures = 0
                    backoff = 1_500L
                    delay(300)
                    continue
                }
                if (reachable) streamFailures++
                delay(backoff)
                backoff = (backoff * 2).coerceAtMost(20_000L)
            }
        }
    }

    /** Fallback when the live stream can't get through: fetch the job list every 2 s. */
    private suspend fun pollBox(forMs: Long) {
        val until = System.currentTimeMillis() + forMs
        while (System.currentTimeMillis() < until) {
            val ok = runCatching {
                val jobs = boxClient.listJobs()
                handleBoxEvent(BoxEvent.Connected(true, null))
                val ids = jobs.map { it.id }.toSet()
                val gone = synchronized(boxJobsMap) { boxJobsMap.keys.filter { it !in ids } }
                gone.forEach { handleBoxEvent(BoxEvent.JobRemoved(it)) }
                jobs.forEach { job ->
                    val same = synchronized(boxJobsMap) { boxJobsMap[job.id] == job }
                    if (!same) handleBoxEvent(BoxEvent.JobUpdated(job))
                }
            }.isSuccess
            if (!ok) return
            delay(2_000L)
        }
    }

    private fun handleBoxEvent(ev: BoxEvent) {
        when (ev) {
            is BoxEvent.Connected -> {
                _state.update { it.copy(boxConnected = ev.connected, boxError = ev.error, boxSeenAt = if (ev.connected) System.currentTimeMillis() else it.boxSeenAt) }
            }
            is BoxEvent.Snapshot -> {
                synchronized(boxJobsMap) {
                    boxJobsMap.clear()
                    ev.jobs.forEach { boxJobsMap[it.id] = it }
                }
                publishJobs()
                takeSent(ev.jobs)
            }
            is BoxEvent.JobUpdated -> {
                val prevStatus = synchronized(boxJobsMap) {
                    val prev = boxJobsMap[ev.job.id]?.status
                    boxJobsMap[ev.job.id] = ev.job
                    prev
                }
                publishJobs()
                takeSent(listOf(ev.job))
                if (prefs.autoPullFromBox && prevStatus != "done" && ev.job.status == "done" && ev.job.files.isNotEmpty()) {
                    val u = toUnified(ev.job)
                    pullBoxJobToDevice(u)
                }
            }
            is BoxEvent.JobRemoved -> {
                synchronized(boxJobsMap) { boxJobsMap.remove(ev.id) }
                publishJobs()
            }
            is BoxEvent.SettingsUpdated -> {
                _state.update { it.copy(boxSettings = ev.settings) }
                if (ev.settings.shared != null) scope.launch { inStep(ev.settings) }
            }
            is BoxEvent.LiveProgress -> {
                synchronized(boxJobsMap) {
                    boxJobsMap[ev.id]?.let { cur ->
                        boxJobsMap[ev.id] = cur.copy(progress = ev.progress)
                    }
                }
                publishJobs()
            }
        }
    }

    private val step = kotlinx.coroutines.sync.Mutex()
    private var stepSoon: Job? = null
    private val onChoice = prefs.onSharedChange {
        stepSoon?.cancel()
        stepSoon = scope.launch {
            // Dated when it is made, also with no connection: told later, it still counts from now.
            step.withLock { prefs.sharedKnown = InStep.step(prefs.sharedChoices(), SiphonPrefs.UNTOUCHED, prefs.sharedKnown, emptyMap(), System.currentTimeMillis()).known }
            delay(1_500)
            if (hubShares) inStep(null)
        }
    }
    private val hubShares get() = _state.value.boxStatus?.features?.contains("shared") == true

    /** Brings this phone's choices and those of the person's other devices together. [said]: what the hub just told, when it did. */
    private suspend fun inStep(said: BoxSettings?) = step.withLock {
        runCatching {
            val hub = (said ?: boxClient.getSettings()).shared ?: return@runCatching
            val s = InStep.step(prefs.sharedChoices(), SiphonPrefs.UNTOUCHED, prefs.sharedKnown, hub, System.currentTimeMillis())
            s.apply.forEach(prefs::follow)
            // What was taken may be written here in this phone's own way ("best" is "fits this phone"): that is no new choice.
            val now = prefs.sharedChoices()
            prefs.sharedKnown = s.known.mapValues { (k, v) -> now[k]?.let { v.copy(v = it) } ?: v }
            if (s.tell.isNotEmpty()) boxClient.tellShared(s.tell).shared?.let { prefs.sharedKnown = InStep.dated(prefs.sharedKnown, s.tell, it) }
            if (s.apply.isNotEmpty()) _state.update { it.copy(looks = it.looks + 1) }
        }
    }

    private val taking: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    private val told = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /** Links the person sent from the hub's page: this phone fetches them. */
    private fun takeSent(jobs: Collection<BoxJob>) {
        if (prefs.takesSentLinks) jobs.filter { it.waitsForPhone && taking.add(it.id) }.forEach { j -> scope.launch { takeOne(j) } }
    }

    private suspend fun takeOne(waiting: BoxJob): Boolean {
        val j = runCatching { boxClient.takeJob(waiting.id) }.getOrElse { taking -= waiting.id; return false }
        if (!j.url.startsWith("http")) return false
        val record = LocalJobRecord(
            id = newJobId(), url = j.url, added = nowIso(), hubJob = j.id, audioOnly = j.audio,
            // "Best" on the page means what this phone does best with.
            preset = if (j.preset == null || j.preset == SiphonPreset.BEST.id) prefs.defaultPreset.id else SiphonPreset.fromId(j.preset).id,
            takeFrom = j.format?.takeIf { it.startsWith("from:") }?.removePrefix("from:")?.takeIf { it == "best" || it.startsWith("https://") || it.startsWith("http://") },
        )
        synchronized(localJobsLock) { localJobs.add(0, record); prefs.saveLocalJobs(localJobs) }
        publishJobs()
        DownloadService.kick(context)
        return true
    }

    /** Asked now and then while Siphon is closed. Takes what waits when Android lets it work then; otherwise gives back what waits, to be shown. */
    suspend fun lookForSent(may: Boolean = mayRun()): List<BoxJob> {
        if (!prefs.hasBoxConfig || !prefs.takesSentLinks) return emptyList()
        val waiting = runCatching { boxClient.listJobs() }.getOrDefault(emptyList()).filter { it.waitsForPhone && it.id !in taking }
        if (!may) return waiting
        waiting.forEach { if (taking.add(it.id)) takeOne(it) }
        return emptyList()
    }

    private fun tellHub(j: LocalJobRecord?, how: com.antharmaya.siphon.data.PhoneReport) {
        val id = j?.hubJob ?: return
        scope.launch { runCatching { boxClient.reportJob(id, how) } }
    }

    /** Closed from outside while it worked: swiped away or cleared, not updated, crashed or restarted. */
    private fun fellLastTime(): Boolean = android.os.Build.VERSION.SDK_INT >= 30 && runCatching {
        context.getSystemService(android.app.ActivityManager::class.java).getHistoricalProcessExitReasons(context.packageName, 0, 12).firstOrNull { it.processName == context.packageName }?.let { com.antharmaya.siphon.engine.WhyClosed.fell(it.reason, it.importance <= android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND) }
    }.getOrNull() == true

    /** Siphon closed by itself the last time, and nobody was told yet. */
    fun closedByItself(): com.antharmaya.siphon.engine.WhyClosed.Report? = whyClosed.last(prefs.closedTold).also { if (it != null) prefs.closedTold = it.at }?.takeIf { it.open }

    private fun endedByPhone(): Boolean = android.os.Build.VERSION.SDK_INT < 30 || runCatching {
        val why = context.getSystemService(android.app.ActivityManager::class.java).getHistoricalProcessExitReasons(context.packageName, 0, 12).firstOrNull { it.processName == context.packageName }?.reason
        why in setOf(android.app.ApplicationExitInfo.REASON_USER_REQUESTED, android.app.ApplicationExitInfo.REASON_OTHER, android.app.ApplicationExitInfo.REASON_SIGNALED, android.app.ApplicationExitInfo.REASON_FREEZER)
    }.getOrDefault(false)

    private fun mayRun() = context.getSystemService(android.os.PowerManager::class.java)?.isIgnoringBatteryOptimizations(context.packageName) == true
    private fun toAsk(): Boolean? = if (mayRun()) null else when (prefs.phoneStops) { 1 -> true; 3 -> false; else -> null }

    /** Something long was started: many files, or one that comes from other people. */
    private fun longOne() {
        if (prefs.phoneStops == 0) prefs.phoneStops = 3
        _state.update { it.copy(askToKeepGoing = toAsk()) }
    }

    /** Nothing keeps Siphon alive any more. The next time it is open, the person can let it run. */
    fun stoppedByPhone() {
        if (prefs.phoneStops != 2) prefs.phoneStops = 1
        _state.update { it.copy(askToKeepGoing = toAsk()) }
    }

    /** Asked once. [yes]: Android's own question comes up. */
    fun keepGoing(yes: Boolean) {
        prefs.phoneStops = 2
        _state.update { it.copy(askToKeepGoing = null) }
        if (yes) com.antharmaya.siphon.ui.app.Allow.RUN.ask(context)
    }

    /** "Only on Wi-Fi" is on and this connection counts what it carries. */
    fun waitsForWifi(): Boolean = prefs.choices.wifiOnly && net?.isActiveNetworkMetered == true

    /** Back on Wi-Fi, the line moves again; off it, what runs goes back in line and keeps what it has. */
    private fun watchNetwork() {
        runCatching {
            net?.registerDefaultNetworkCallback(object : android.net.ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(network: android.net.Network, now: android.net.NetworkCapabilities) = networkChanged()
            })
        }
    }

    fun networkChanged() {
        if (!prefs.choices.wifiOnly && !waited) return
        val wait = waitsForWifi()
        if (wait == waited) return
        waited = wait
        if (wait) com.antharmaya.siphon.engine.DownloadPump.stopForSystem(this) else carryOn()
        publishJobs()
    }

    @Synchronized
    fun claimNextPendingLocalJob(): LocalJobRecord? {
        if (waitsForWifi()) return null
        val next = synchronized(localJobsLock) {
            val idx = localJobs.indexOfLast { it.status == "pending" }
            if (idx < 0) null
            else {
                val claimed = localJobs[idx].copy(status = "active", stage = "resolving", started = nowIso(), error = null)
                localJobs[idx] = claimed
                prefs.saveLocalJobs(localJobs)
                claimed
            }
        }
        if (next != null) publishJobs()
        return next
    }

    fun updateLocalStage(id: String, stage: String) =
        mutateLocal(id) { it.copy(stage = stage) }

    fun updateLocalProgress(id: String, progress: JobProgress) {
        mutateLocal(id, persist = progress.name != null) { it.copy(progress = progress, title = it.title?.ifBlank { null } ?: progress.name) }
        val now = System.currentTimeMillis()
        if (now - (told[id] ?: 0) < 4_000) return
        told[id] = now
        getLocal(id)?.takeIf { it.hubJob != null }?.let { tellHub(it, PhoneReport("active", it.title, percent = progress.percent)) }
    }

    fun appendLocalLog(id: String, line: String) =
        mutateLocal(id, persist = false) { it.copy(logs = (it.logs + line).takeLast(200)) }

    fun completeLocalJob(id: String, result: LocalDownloadResult) {
        mutateLocal(id) {
            it.copy(
                status = "done",
                stage = "saved",
                // The page's own title beats a file name cut to fit. A kept page read its own title more carefully than a peek.
                title = (if (result.kept != null) result.title else null) ?: it.title?.takeIf { t -> t.isNotBlank() } ?: result.title,
                savedFiles = result.files,
                size = result.size,
                tried = result.tried,
                chosen = result.chosen,
                finished = nowIso(),
                progress = null,
                error = null,
            )
        }
        val finished = getLocal(id)
        told -= id
        tellHub(finished, PhoneReport("done", finished?.title, finished?.size))
        if (finished != null && finished.sending.isNotEmpty()) return
        if (finished != null) (prefs.ownPlaces.filter { it.always || it.id == finished.sendTo }).forEach { send(finished.savedFiles, it, finished.title, finished.thumb, finished.url) }
        if (finished != null) faces.keep(finished.savedFiles.map { it.uri }, finished.takeFrom?.takeIf { it.startsWith("http") } ?: finished.url, finished.title.takeIf { finished.savedFiles.size == 1 || finished.chosen?.source in setOf("x", "page", "gallery") }, finished.thumb)
        result.kept?.let { k -> kept(k) }
        if (finished != null && prefs.backupToVault && prefs.hasBoxConfig && hubHasVault) {
            backupToVault(finished)
        }
        if (finished != null) {
            prefs.appendProvenance(
                id = finished.id,
                url = finished.url,
                origin = "device",
                title = finished.title,
                source = finished.chosen?.source,
                files = finished.savedFiles.map { it.path.ifBlank { it.name } },
                size = finished.size,
            )
        }
    }

    /** Copy a finished job's files to the hub's R2 vault, one by one, logging each. */
    private fun backupToVault(job: LocalJobRecord) {
        scope.launch {
            val ids = mutableListOf<String>()
            for (f in job.savedFiles) {
                val size = f.sizeBytes ?: continue
                if (size <= 0L) continue
                val res = runCatching {
                    vaultClient.upload(
                        name = f.name,
                        size = size,
                        mime = f.mimeType,
                        open = {
                            if (f.uri.isNotBlank()) {
                                context.contentResolver.openInputStream(Uri.parse(f.uri))
                                    ?: throw java.io.IOException("can't open ${f.name}")
                            } else {
                                java.io.File(f.path).inputStream()
                            }
                        },
                        job = VaultClient.JobRef(url = job.url, source = job.chosen?.source, title = job.title),
                    )
                }
                res.onSuccess { ids += it.id; appendLocalLog(job.id, "Backed up to vault: ${f.name}") }
                    .onFailure { appendLocalLog(job.id, "Vault backup failed for ${f.name}: ${it.message}") }
            }
            if (ids.isNotEmpty()) mutateLocal(job.id) { it.copy(vaultIds = it.vaultIds + ids) }
        }
    }

    /** The link can't give it, and here is where it is. The person picks; nothing is sent on or fetched meanwhile. */
    fun pointElsewhere(id: String, why: String, places: List<com.antharmaya.siphon.model.Elsewhere>) {
        mutateLocal(id) { it.copy(status = "error", stage = "elsewhere", error = why, elsewhere = places, finished = nowIso(), progress = null) }
        tellHub(getLocal(id), PhoneReport("active", getLocal(id)?.title))
    }

    fun takeFrom(job: UnifiedJob, place: com.antharmaya.siphon.model.Elsewhere, video: Boolean) {
        mutateLocal(job.id) { it.copy(audioOnly = !video, takeVideo = video, status = "pending", stage = "queued", error = null, progress = null, elsewhere = emptyList(), takeFrom = place.url) }
        DownloadService.kick(context)
    }

    fun failLocalJob(id: String, error: String) {
        mutateLocal(id) {
            it.copy(status = "error", stage = "failed", error = error, finished = nowIso(), progress = null)
        }
        getLocal(id)?.takeIf { it.hubJob != null }?.let { tellHub(it, PhoneReport("error", it.title, error = error)); return } // the hub sent it here: it doesn't go back there
        if (!EscalationRules.shouldEscalate(prefs.sendToBoxOnFailure, prefs.hasBoxConfig, error)) return
        val job = getLocal(id) ?: return
        scope.launch {
            val result = escalator.escalate(
                EscalationRequest(
                    url = job.url,
                    preset = job.preset,
                    audioOnly = job.audioOnly,
                    format = job.selectedFormat,
                    reason = EscalationRules.reasonFrom(error),
                ),
            )
            when (result) {
                is EscalationResult.Accepted -> {
                    appendLocalLog(id, "Sent to ${result.where} as job ${result.remoteJobId}")
                    mutateLocal(id) { it.copy(stage = "sent to box") }
                }
                is EscalationResult.Declined -> appendLocalLog(id, "Box didn't take it: ${result.why}")
            }
        }
    }

    /** Back to the queue after Android stopped the runner; the next run picks it up again. */
    fun requeueLocal(id: String) =
        mutateLocal(id) { it.copy(status = "pending", stage = "queued", progress = null) }

    fun markLocalPaused(id: String) =
        mutateLocal(id) { it.copy(status = "paused", stage = "queued", progress = it.progress?.copy(speed = null, eta = null)) }

    internal fun getLocal(id: String): LocalJobRecord? = synchronized(localJobsLock) {
        localJobs.firstOrNull { it.id == id }
    }

    private fun mutateLocal(id: String, persist: Boolean = true, transform: (LocalJobRecord) -> LocalJobRecord) {
        var changed = false
        synchronized(localJobsLock) {
            val idx = localJobs.indexOfFirst { it.id == id }
            if (idx >= 0) {
                localJobs[idx] = transform(localJobs[idx])
                if (persist) prefs.saveLocalJobs(localJobs)
                changed = true
            }
        }
        if (changed) publishJobs()
    }

    private fun publishJobs() {
        val localSnapshot = synchronized(localJobsLock) { localJobs.filterNot { it.below }.map(::toUnified) }
        val boxSnapshot = synchronized(boxJobsMap) { boxJobsMap.values.filter { it.dest != "phone" }.map(::toUnified) } // those are here as this phone's own
        val combined = (localSnapshot + boxSnapshot).sortedWith(
            compareBy<UnifiedJob> { statusRank(it.status) }
                .thenByDescending { it.added },
        ).distinctBy { it.key }
        _state.update { it.copy(jobs = combined) }
        combined.filter { it.thumb == null }.take(24).map { it.url }.takeIf { it.isNotEmpty() }?.let(faces::want)
    }

    private fun statusRank(status: String): Int = when (status) {
        "active" -> 0
        "held" -> 1
        "pending" -> 2
        "paused" -> 3
        "error" -> 4
        else -> 5
    }

    private fun toUnified(j: LocalJobRecord): UnifiedJob = UnifiedJob(
        origin = JobOrigin.LOCAL,
        key = "local:${j.id}",
        id = j.id,
        url = j.url,
        status = j.status,
        stage = if (j.status == "pending" && waitsForWifi()) "wifi" else j.stage,
        title = j.title ?: faces.state.value.of(j.url)?.title,
        subtitleSource = "On device",
        keeps = com.antharmaya.siphon.model.Picks.keeps(j.selectedFormat),
        preset = j.preset,
        audioOnly = j.audioOnly,
        found = j.found,
        tried = j.tried.mapNotNull { if (it.size >= 2) it[0] to it[1] else null },
        chosen = j.chosen,
        progress = j.progress,
        size = j.size,
        remote = emptyList(),
        savedFiles = j.savedFiles,
        boxFiles = emptyList(),
        logs = j.logs,
        added = j.added,
        finished = j.finished,
        category = j.category,
        tags = j.tags,
        error = j.error,
        groupId = j.groupId,
        groupTitle = j.groupTitle,
        groupIndex = j.groupIndex,
        thumb = j.thumb ?: faces.state.value.of(j.url)?.image,
        pieces = j.pieces,
        elsewhere = j.elsewhere,
        from = j.takeFrom?.takeIf { it.startsWith("http") },
        sendingTo = if (j.sending.isEmpty()) null else prefs.ownPlaces.firstOrNull { it.id == j.sendTo }?.name ?: j.chosen?.note ?: say(R.string.place_gone_low),
    )

    private fun toUnified(j: BoxJob): UnifiedJob {
        val host = _state.value.boxStatus?.host?.takeIf { it.isNotBlank() } ?: "box"
        return UnifiedJob(
            origin = JobOrigin.BOX,
            key = "box:${j.id}",
            id = j.id,
            url = j.url,
            status = j.status,
            stage = j.stage,
            title = faces.state.value.of(j.url)?.title ?: j.title,
            thumb = faces.state.value.of(j.url)?.image,
            subtitleSource = "Box · $host",
            preset = j.preset,
            audioOnly = j.audio,
            found = j.found,
            tried = j.tried.mapNotNull { if (it.size >= 2) it[0] to it[1] else null },
            chosen = j.chosen,
            progress = j.progress,
            size = j.size,
            remote = j.remote,
            savedFiles = emptyList(),
            boxFiles = j.files,
            logs = emptyList(),
            added = j.added,
            finished = j.finished,
            category = j.category,
            tags = j.tags,
            error = j.error,
        )
    }

    fun openSavedFile(fileUri: String, mimeType: String) {
        if (fileUri.isBlank()) return
        runCatching {
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(Uri.parse(fileUri), mimeType.ifBlank { "*/*" })
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(intent)
        }.onFailure {
            Toast.makeText(context, say(R.string.no_app, mimeType), Toast.LENGTH_SHORT).show()
        }
    }

    /**
     * Something to read, in the phone's own app for it, picked from the list Android shows. Plain text of any kind is
     * offered as text, so that every app that reads text is on the list, not only those that know Markdown.
     */
    fun openToRead(item: LibraryItem) {
        val type = item.mimeType.substringBefore(';').trim().lowercase().takeUnless { it.isEmpty() || it == "application/octet-stream" }
            ?: com.antharmaya.siphon.engine.MediaStoreSaver.guessMimeType(item.name)
        val shown = if (type.startsWith("text/") && type != "text/html") "text/plain" else type
        runCatching {
            val view = Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(item.uri), shown).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            context.startActivity(Intent.createChooser(view, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION))
        }.onFailure { Toast.makeText(context, say(R.string.no_app, shown), Toast.LENGTH_SHORT).show() }
    }

    fun shareSavedFile(fileUri: String, mimeType: String) {
        if (fileUri.isBlank()) return
        runCatching {
            val share = Intent(Intent.ACTION_SEND).apply {
                type = mimeType.ifBlank { "*/*" }
                putExtra(Intent.EXTRA_STREAM, Uri.parse(fileUri))
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val chooser = Intent.createChooser(share, say(R.string.share_file)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(chooser)
        }
    }

    /** Several files at once, for whichever app takes them. */
    fun shareFiles(files: List<Pair<String, String>>) {
        val real = files.filter { it.first.isNotBlank() }
        if (real.size < 2) return real.forEach { (u, m) -> shareSavedFile(u, m) }
        val types = real.map { it.second.ifBlank { "*/*" } }.distinct()
        val type = types.singleOrNull() ?: types.map { it.substringBefore('/') }.distinct().singleOrNull()?.takeIf { it != "*" }?.let { "$it/*" } ?: "*/*"
        runCatching {
            val share = Intent(Intent.ACTION_SEND_MULTIPLE).setType(type).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(real.map { Uri.parse(it.first) })).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            context.startActivity(Intent.createChooser(share, say(R.string.share_n, real.size)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure { showBanner(say(R.string.share_too_many)) }
    }

    private fun ownPlace(destination: String) = destination.removePrefix("place:").takeIf { it != destination }?.let { id -> prefs.ownPlaces.firstOrNull { it.id == id } ?: throw IllegalStateException(say(R.string.place_gone)) }

    /** Puts a send in the queue: it runs, pauses and carries on like a download. */
    fun send(files: List<SavedFileRef>, place: com.antharmaya.siphon.send.OwnPlace, title: String? = null, thumb: String? = null, url: String? = null) {
        val real = files.filter { it.uri.isNotBlank() }
        if (real.isEmpty()) return
        val first = real[0]
        val record = LocalJobRecord(
            id = newJobId(), url = url ?: "file:${first.name}", title = if (real.size == 1) title ?: SiphonFormatters.cleanTitle(first.name) else title?.takeIf { it.isNotBlank() } ?: com.antharmaya.siphon.model.sayThings("files", real.size),
            thumb = thumb ?: first.uri.takeIf { first.mimeType.startsWith("image/") || first.mimeType.startsWith("video/") }, added = nowIso(), sendTo = place.id, sending = real, pieces = real.size.takeIf { it > 1 },
        )
        synchronized(localJobsLock) { localJobs.add(0, record); prefs.saveLocalJobs(localJobs) }
        publishJobs()
        DownloadService.kick(context)
    }

    /** Tries the place first; only one that answers is kept. */
    suspend fun addPlace(place: com.antharmaya.siphon.send.OwnPlace, secret: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            try { sender.carrier(place, secret).check() } catch (e: java.net.UnknownHostException) { throw java.io.IOException(say(R.string.place_nothing)) } catch (e: javax.net.ssl.SSLException) { throw java.io.IOException(say(R.string.place_insecure)) }
            savePlaces(prefs.ownPlaces.filterNot { it.id == place.id } + place.copy(secret = if (secret.isEmpty()) "" else com.antharmaya.siphon.send.Secrets.lock(secret)))
        }
    }

    fun savePlaces(all: List<com.antharmaya.siphon.send.OwnPlace>) {
        prefs.ownPlaces = all
        _state.update { it.copy(ownPlaces = all) }
        publishJobs()
    }

    private fun nowIso(): String =
        LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss"))
}
