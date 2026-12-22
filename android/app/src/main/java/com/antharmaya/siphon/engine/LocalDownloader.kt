package com.antharmaya.siphon.engine

import android.content.Context
import com.antharmaya.siphon.model.FormatOption
import com.antharmaya.siphon.model.FoundDetails
import com.antharmaya.siphon.model.FoundItem
import com.antharmaya.siphon.model.JobChoice
import com.antharmaya.siphon.model.JobProgress
import com.antharmaya.siphon.model.LinkLook
import com.antharmaya.siphon.model.LinkLooks
import com.antharmaya.siphon.model.LocalEngineMode
import com.antharmaya.siphon.model.LocalJobRecord
import com.antharmaya.siphon.model.FailureReason
import com.antharmaya.siphon.model.Picks
import com.antharmaya.siphon.model.Piece
import com.antharmaya.siphon.model.SavedFileRef
import com.antharmaya.siphon.model.SiphonFormatters
import com.antharmaya.siphon.model.SiphonPreset
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.ReentrantReadWriteLock
import okhttp3.OkHttpClient
import okhttp3.Request

data class LocalDownloadResult(
    val title: String?,
    val files: List<SavedFileRef>,
    val size: Long,
    val tried: List<List<String>>,
    val chosen: JobChoice,
)

class LocalDownloader(
    private val context: Context,
    /** Whether to send the user's own in-app browser sign-in with downloads (off by default). */
    private val useInAppSignIn: () -> Boolean = { false },
) {
    private val initialized = AtomicBoolean(false)
    private val initLock = Any()

    /** Jobs hold the read side while yt-dlp runs; an update needs the write side. */
    private val ytDlpLock = ReentrantReadWriteLock()

    /** Every request below goes through it, so a public link can't lead into the local network. */
    private val guard = NetGuard()

    private val httpClient = OkHttpClient.Builder()
        .followRedirects(true)
        .followSslRedirects(true)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .addNetworkInterceptor(guard)
        .build()

    private val segmented = SegmentedDownloader(httpClient)
    private val xResolver = XPostResolver(httpClient)
    private val embedFinder = EmbedFinder(httpClient, context.cacheDir)
    private val documentFinder = DocumentFinder(httpClient)
    private val pagePeek = PagePeek(guard = guard)
    private val gallery = GalleryEngine(context, httpClient)

    fun ensureInitialized(): Result<String> = synchronized(initLock) {
        if (initialized.get()) {
            return Result.success(YoutubeDL.getInstance().versionName(context) ?: "ready")
        }
        return runCatching {
            YoutubeDL.getInstance().init(context)
            runCatching { FFmpeg.getInstance().init(context) }
            initialized.set(true)
            YoutubeDL.getInstance().versionName(context) ?: "ready"
        }
    }

    /**
     * Update yt-dlp. Waits up to [waitSeconds] for running jobs to let go of yt-dlp; the
     * background check passes 0 so it simply skips when anything is downloading.
     */
    fun updateYtDlp(waitSeconds: Long = 3): Result<String> = runCatching {
        ensureInitialized().getOrThrow()
        val lock = ytDlpLock.writeLock()
        if (!lock.tryLock(waitSeconds, TimeUnit.SECONDS)) {
            throw IllegalStateException("A download is using yt-dlp. Try again when it finishes.")
        }
        try {
            val status = YoutubeDL.getInstance().updateYoutubeDL(context, YoutubeDL.UpdateChannel.NIGHTLY)
            val ver = YoutubeDL.getInstance().versionName(context) ?: ""
            val pictures = gallery.update()
            if (pictures != null) "Updated both engines ($ver, $pictures)" else when (status) {
                YoutubeDL.UpdateStatus.DONE -> "Updated yt-dlp ($ver)"
                YoutubeDL.UpdateStatus.ALREADY_UP_TO_DATE -> "Already up to date ($ver)"
                else -> "yt-dlp check finished ($ver)"
            }
        } finally {
            lock.unlock()
        }
    }

    /** The job's headers plus, when the user turned it on, their own in-app sign-in for this URL. */
    private fun withSignIn(url: String, headers: Map<String, String>): Map<String, String> {
        if (!useInAppSignIn() || headers.keys.any { it.equals("Cookie", ignoreCase = true) }) return headers
        val cookie = runCatching { android.webkit.CookieManager.getInstance().getCookie(url) }.getOrNull()
        return if (cookie.isNullOrBlank()) headers else headers + ("Cookie" to cookie)
    }

    private fun xFastPathAllowed(job: LocalJobRecord, post: XPost): Boolean {
        if (job.audioOnly) return false
        if (Picks.kind(job.selectedFormat) == Picks.X) return true
        if (!job.selectedFormat.isNullOrBlank()) return false
        if (post.media.any { it.kind == "photo" }) return true // yt-dlp can't fetch photos at all
        return when (SiphonPreset.fromId(job.preset)) {
            SiphonPreset.BEST, SiphonPreset.COMPAT -> true // X serves H.264/AAC mp4 already
            SiphonPreset.SMALL, SiphonPreset.ARCHIVE -> false // let yt-dlp pick size / add metadata
        }
    }

    /** Download every photo and video of a public X post and save each to Downloads/Siphon. */
    private fun downloadXPost(
        job: LocalJobRecord,
        post: XPost,
        onProgress: (JobProgress) -> Unit,
        onLog: (String) -> Unit,
        isCancelled: () -> Boolean,
    ): List<SavedFileRef> {
        val dir = File(context.filesDir, "parts/${job.id}-x").apply { mkdirs() }
        val saved = mutableListOf<SavedFileRef>()
        val media = Picks.of(job.selectedFormat, post.media)
        media.forEachIndexed { i, m ->
            if (isCancelled()) throw SegmentedDownloader.Paused()
            onLog("X ${m.kind} ${i + 1}/${media.size}: ${m.fileName}")
            val part = File(dir, "$i.part")
            segmented.download(m.url, part, emptyMap(), isCancelled) { p ->
                val itemPct = p.total?.takeIf { it > 0 }?.let { p.done.toDouble() / it } ?: 0.0
                onProgress(
                    JobProgress(
                        percent = ((i + itemPct) * 100.0 / media.size).coerceIn(0.0, 100.0),
                        speed = speedLabel(p.bytesPerSec, p.connections),
                        done = p.done,
                        total = p.total,
                    ),
                )
            }
            requireMedia(part, m.fileName)
            saved += MediaStoreSaver.saveFileToDownloads(context, part, m.fileName, m.mimeType)
            part.delete()
        }
        dir.deleteRecursively()
        return saved
    }

    /**
     * A job isn't done until what it saves is real media (see [OutputCheck]). A failure stops the
     * job with the reason, so it shows as an error (and can be handed to the Box) instead of
     * leaving a login page named .mp4 in Downloads.
     */
    private fun requireMedia(file: File, name: String) {
        val check = OutputCheck.inspect(file, name)
        if (!check.ok) throw IOException("Not saved, the download isn't valid media: ${check.reason}")
    }

    private fun speedLabel(bps: Long, connections: Int): String =
        "${SiphonFormatters.formatBytes(bps)}/s" + if (connections > 1) " · $connections connections" else ""

    fun ytDlpVersion(): String = runCatching {
        YoutubeDL.getInstance().versionName(context) ?: ""
    }.getOrDefault("")

    fun probeDirect(url: String, headers: Map<String, String>, asked: Asked = askedFor(url, headers)): DirectProbe? =
        DirectProber.probe(httpClient, url, headers, asked)

    /** A link picked in the in-app browser was named by the page it was found on, which its Referer says. */
    private fun askedFor(url: String, headers: Map<String, String>): Asked =
        Asked(page = headers.entries.firstOrNull { it.key.equals("Referer", ignoreCase = true) }?.value ?: url, url = url)

    /**
     * What a link is, before any download (link intake): an X post's pictures and videos, a file
     * (one ranged GET), else what yt-dlp's flat listing says: one video or a collection with its
     * entries (the first [cap]; a channel can take a minute to list in full). When yt-dlp knows of no video there, the page's own document or pictures. Never throws;
     * [LinkLook.Unknown] means "download as usual". [lookId] lets a newer look cancel this one.
     */
    fun look(url: String, headers: Map<String, String>, lookId: String, cap: Int = LinkLooks.FIRST): LinkLook {
        runCatching { xResolver.resolve(url) }.getOrNull()?.let { post ->
            val one = post.media.singleOrNull()?.takeIf { it.kind != "photo" }
            return if (one != null) LinkLook.Single(post.title, one.seconds, "Twitter", one.preview)
            else LinkLook.Post(post.title, post.media.map { Piece(it.url, it.preview, it.kind != "photo") })
        }
        val direct = try {
            probeDirect(url, headers)
        } catch (e: LocalNetworkRefused) {
            return LinkLook.Unknown // yt-dlp would follow the same redirect; the job says why it's refused
        }
        if (direct != null && direct.isDirectDownload) {
            return LinkLook.File(direct.filename, direct.mimeType, direct.contentLength)
        }
        if (ensureInitialized().isFailure) return LinkLook.Unknown
        // Both engines look at once. A post's pictures win over yt-dlp's answer, which leaves them out.
        val signed = withSignIn(url, headers)
        val pictures = java.util.concurrent.FutureTask { gallery.probe(url, signed, "$lookId-g", cap) }.also { Thread(it).start() }
        val video = lookForVideo(url, signed, lookId, cap)
        val found = runCatching { pictures.get(if (video is LinkLook.Single || video is LinkLook.Collection) 12 else 50, TimeUnit.SECONDS) }.getOrDefault(GalleryEngine.Found.Nothing)
        gallery.cancel("$lookId-g")
        if (found is GalleryEngine.Found.Pieces && found.post.pieces.any { !it.video }) return found.post
        if (video !is LinkLook.Unknown) return video
        if (found is GalleryEngine.Found.Pieces) return found.post
        if (found is GalleryEngine.Found.Locked) return LinkLook.Locked
        return runCatching { lookAtPage(url) }.getOrDefault(LinkLook.Unknown)
    }

    private fun lookForVideo(url: String, headers: Map<String, String>, lookId: String, cap: Int): LinkLook {
        val req = YoutubeDLRequest(url)
        req.addOption("--flat-playlist")
        req.addOption("--dump-single-json")
        req.addOption("--no-warnings")
        // A video address that also names its playlist (watch?v=…&list=…) is the video;
        // "Download entire playlist" still takes the whole list.
        req.addOption("--no-playlist")
        req.addOption("--playlist-end", cap.toString())
        headers.forEach { (k, v) -> req.addOption("--add-header", "$k:$v") }
        ytDlpLock.readLock().lock()
        return try {
            LinkLooks.parse(YoutubeDL.getInstance().execute(req, lookId, null).out, cap)
        } catch (e: Exception) {
            if (FailureReason.needsSignIn(ytdlpError(e))) LinkLook.Locked else LinkLook.Unknown
        } finally {
            ytDlpLock.readLock().unlock()
        }
    }

    /** yt-dlp knows of no video there: what does the page itself offer? */
    private fun lookAtPage(url: String): LinkLook {
        // An embedded player is still a video; the download finds and plays it.
        if (embedFinder.discover(url, videosOnly = true).any { !guard.inward(it, url) }) return LinkLook.Unknown
        val asked = Asked(url)
        documentFinder.discover(url) { link, h -> probeDirect(link, h, asked) }?.let { return LinkLook.File(it.filename, it.mimeType, it.contentLength) }
        val page = pagePeek.peek(url) ?: return LinkLook.Unknown
        return if (page.images.isEmpty()) LinkLook.Unknown else LinkLook.Post(page.title, page.images.map { Piece(it, it) }, declared = true)
    }

    /** Saves the pictures a page declares: only when the person was shown them and said yes. */
    private fun downloadPagePictures(job: LocalJobRecord, headers: Map<String, String>, onProgress: (JobProgress) -> Unit, onLog: (String) -> Unit, isCancelled: () -> Boolean): LocalDownloadResult {
        val page = pagePeek.peek(job.url)
        val images = Picks.of(job.selectedFormat, page?.images.orEmpty()).ifEmpty { throw IOException("The page doesn't show a picture any more") }
        val asked = Asked(job.url)
        val h = headers + ("Referer" to job.url)
        val files = images.mapIndexed { i, link ->
            if (isCancelled()) throw InterruptedException("Paused or cancelled")
            val probe = probeDirect(link, h, asked)?.takeIf { it.mimeType.startsWith("image/") } ?: throw IOException("Picture ${i + 1} of ${images.size} didn't answer with a picture")
            onLog("Picture ${i + 1}/${images.size}: ${probe.filename}")
            downloadDirectResumable("${job.id}-$i", probe, h, asked, { p -> onProgress(p.copy(percent = (i * 100.0 + (p.percent ?: 0.0)) / images.size, eta = null)) }, isCancelled)
        }
        return LocalDownloadResult(page?.title ?: files[0].name, files, files.sumOf { it.sizeBytes ?: 0L }, listOf(listOf("page", "${files.size} picture(s)")), JobChoice(source = "page", kind = "image", note = "${files.size} file(s)"))
    }

    fun cancelLook(lookId: String) {
        runCatching { YoutubeDL.getInstance().destroyProcessById(lookId) }
        gallery.cancel("$lookId-g")
    }

    fun inspect(url: String, headers: Map<String, String>, onLog: (String) -> Unit): Pair<List<FoundItem>, String?> {
        val items = mutableListOf<FoundItem>()
        var pageTitle: String? = null

        if (XPostResolver.statusId(url) != null) {
            val post = runCatching { xResolver.resolve(url) }.getOrNull()
            if (post != null) {
                val photos = post.media.count { it.kind == "photo" }
                val videos = post.media.size - photos
                val note = listOfNotNull(
                    photos.takeIf { it > 0 }?.let { "$it photo${if (it > 1) "s" else ""}" },
                    videos.takeIf { it > 0 }?.let { "$it video${if (it > 1) "s" else ""}" },
                ).joinToString(" · ")
                items += FoundItem(
                    kind = if (videos == 0) "image" else "video",
                    source = "x",
                    title = post.title,
                    note = note,
                    details = FoundDetails(
                        count = post.media.size,
                        formats = listOf(FormatOption(id = X_ALL, ext = post.media.first().fileName.substringAfterLast('.'), note = "All media · $note")),
                    ),
                )
                onLog("X post: $note")
                if (photos > 0) return items to post.title // yt-dlp would only see the video
            }
        }

        val direct = probeDirect(url, headers)
        if (direct != null && direct.isDirectDownload) {
            pageTitle = direct.filename
            items += FoundItem(
                kind = if (direct.mimeType.startsWith("audio/")) "audio" else if (direct.mimeType.startsWith("video/")) "video" else "file",
                source = "direct",
                title = direct.filename,
                note = "${direct.mimeType}${direct.contentLength?.let { " · ${SiphonFormatters.formatBytes(it)}" } ?: ""}",
                details = FoundDetails(
                    formats = listOf(
                        FormatOption(
                            id = "direct",
                            ext = direct.filename.substringAfterLast('.', ""),
                            size = direct.contentLength,
                            note = direct.mimeType,
                        ),
                    ),
                ),
            )
            onLog("Direct probe: ${direct.filename} (${direct.mimeType})")
            return items to pageTitle
        }

        ensureInitialized().getOrThrow()
        onLog("Inspecting formats with yt-dlp...")
        val req = YoutubeDLRequest(url)
        withSignIn(url, headers).forEach { (k, v) -> req.addOption("--add-header", "$k:$v") }
        ytDlpLock.readLock().lock()
        val info = try { YoutubeDL.getInstance().getInfo(req) } finally { ytDlpLock.readLock().unlock() }
        pageTitle = info.title
        val formats = info.formats.orEmpty()
            .filter { !it.formatId.isNullOrBlank() }
            .sortedWith(compareByDescending<com.yausername.youtubedl_android.mapper.VideoFormat> { it.height ?: 0 }
                .thenByDescending { it.tbr ?: 0.0 })
            .take(18)
            .map { f ->
                FormatOption(
                    id = f.formatId ?: "",
                    ext = f.ext ?: "",
                    height = f.height.takeIf { (it ?: 0) > 0 },
                    fps = f.fps?.toDouble()?.takeIf { it > 0.0 },
                    vcodec = f.vcodec?.takeIf { it != "none" },
                    acodec = f.acodec?.takeIf { it != "none" },
                    size = f.fileSize.takeIf { it > 0L },
                    approx = f.fileSize <= 0L,
                    note = f.formatNote,
                )
            }
        items += FoundItem(
            kind = "video",
            source = "ytdlp",
            title = info.title,
            note = info.extractor,
            details = FoundDetails(
                duration = info.duration.takeIf { it > 0 }?.toDouble(),
                formats = formats,
            ),
        )
        onLog("Found ${formats.size} format(s) via ${info.extractor ?: "yt-dlp"}")
        return items to pageTitle
    }

    fun executeJob(
        job: LocalJobRecord,
        onStage: (String) -> Unit,
        onProgress: (JobProgress) -> Unit,
        onLog: (String) -> Unit,
        isCancelled: () -> Boolean,
    ): LocalDownloadResult {
        val tried = mutableListOf<List<String>>()
        val engine = LocalEngineMode.entries.firstOrNull { it.id == job.engineMode } ?: LocalEngineMode.AUTO
        val headers = withSignIn(job.url, job.headers)

        when (Picks.kind(job.selectedFormat)) {
            Picks.PAGE -> { onStage("downloading"); return downloadPagePictures(job, headers, onProgress, onLog, isCancelled) }
            Picks.GALLERY -> { onStage("downloading"); return downloadGallery(job, headers, tried, onProgress, onLog, isCancelled) }
        }

        if (engine == LocalEngineMode.AUTO && XPostResolver.statusId(job.url) != null) {
            onStage("resolving")
            val t0 = System.currentTimeMillis()
            val post = runCatching { xResolver.resolve(job.url) }.getOrNull()
            val elapsed = String.format("%.1fs", (System.currentTimeMillis() - t0) / 1000.0)
            if (post != null && xFastPathAllowed(job, post)) {
                tried += listOf("x", "${post.media.size} item(s) ($elapsed)")
                onStage("downloading")
                try {
                    val files = downloadXPost(job, post, onProgress, onLog, isCancelled)
                    return LocalDownloadResult(
                        title = post.title,
                        files = files,
                        size = files.sumOf { it.sizeBytes ?: 0L },
                        tried = tried,
                        chosen = JobChoice(source = "x", kind = if (post.media.all { it.kind == "photo" }) "image" else "video", note = "${files.size} file(s)"),
                    )
                } catch (e: InterruptedException) {
                    throw e
                } catch (e: Exception) {
                    tried += listOf("x", "failed: ${e.message}")
                    onLog("X fast path failed (${e.message}); trying yt-dlp")
                }
            } else {
                tried += listOf("x", if (post == null) "not public or no media ($elapsed)" else "left to yt-dlp ($elapsed)")
            }
        }

        if (engine != LocalEngineMode.YTDLP) {
            onStage("resolving")
            val t0 = System.currentTimeMillis()
            val probe = probeDirect(job.url, headers)
            val elapsed = String.format("%.1fs", (System.currentTimeMillis() - t0) / 1000.0)
            if (probe != null && (probe.isDirectDownload || engine == LocalEngineMode.DIRECT)) {
                tried += listOf("direct", "${probe.mimeType} ($elapsed)")
                onLog("Downloading direct: ${probe.filename}")
                onStage("downloading")
                val saved = downloadDirectResumable(
                    jobId = job.id,
                    probe = probe,
                    headers = headers,
                    asked = askedFor(job.url, headers),
                    onProgress = onProgress,
                    isCancelled = isCancelled,
                )
                return LocalDownloadResult(
                    title = saved.name,
                    files = listOf(saved),
                    size = saved.sizeBytes ?: 0L,
                    tried = tried,
                    chosen = JobChoice(source = "direct", kind = "file", note = probe.mimeType),
                )
            } else {
                tried += listOf("direct", if (probe == null) "no response" else "web page (${probe.mimeType})")
            }
        }

        if (isCancelled()) throw InterruptedException("Paused or cancelled")

        onStage("resolving")
        onLog("Initializing yt-dlp...")
        ensureInitialized().getOrThrow()

        return try {
            runYtdlp(job, job.url, headers, false, tried, onStage, onProgress, onLog)
        } catch (e: InterruptedException) {
            throw e
        } catch (e: Exception) {
            if (isCancelled()) throw e
            val why = ytdlpError(e)
            tried += listOf("ytdlp", why.take(110))
            // No video there, or it wouldn't say: the picture engine may know the post.
            val post = if (job.audioOnly) null else (gallery.probe(job.url, headers, job.id, 1) as? GalleryEngine.Found.Pieces)?.post
            if (isCancelled()) throw InterruptedException("Paused or cancelled")
            if (post != null) {
                onStage("downloading")
                return downloadGallery(job.copy(author = post.author, title = job.title ?: post.title), headers, tried, onProgress, onLog, isCancelled)
            }
            if (NO_VIDEO.containsMatchIn(why)) throw IOException(why)
            // The page refused; its official embed player, asked with the page as Referer, often doesn't.
            onLog("The page refused ($why). Looking for its official embed player...")
            val players = runCatching { embedFinder.discover(job.url) }.getOrDefault(emptyList())
                .filterNot { guard.inward(it, job.url) }
            if (players.isEmpty()) tried += listOf("embed", "no embed player found")
            for (player in players) {
                if (isCancelled()) throw InterruptedException("Paused or cancelled")
                onLog("Trying the embed player: $player")
                try {
                    return runYtdlp(job, player, headers + ("Referer" to job.url), true, tried, onStage, onProgress, onLog)
                } catch (e2: InterruptedException) {
                    throw e2
                } catch (e2: Exception) {
                    tried += listOf("embed", ytdlpError(e2).take(110))
                }
            }
            // Nothing plays: a paper's landing page or a repository record still declares its file.
            if (isCancelled()) throw InterruptedException("Paused or cancelled")
            val asked = Asked(job.url)
            val doc = runCatching {
                documentFinder.discover(job.url) { link, h -> probeDirect(link, h, asked) }
            }.getOrNull()
            if (doc == null) {
                tried += listOf("document", "no declared document")
                throw IOException(why)
            }
            tried += listOf("document", doc.filename)
            onLog("The page declares a document: ${doc.filename}")
            onStage("downloading")
            val saved = downloadDirectResumable(
                jobId = job.id,
                probe = doc,
                headers = headers + ("Referer" to job.url),
                asked = asked,
                onProgress = onProgress,
                isCancelled = isCancelled,
            )
            return LocalDownloadResult(
                title = saved.name,
                files = listOf(saved),
                size = saved.sizeBytes ?: 0L,
                tried = tried,
                chosen = JobChoice(source = "document", kind = "file", note = doc.mimeType),
            )
        }
    }

    /** Every piece of a post, or the ones picked, through the picture engine; each checked before it's saved. */
    private fun downloadGallery(job: LocalJobRecord, headers: Map<String, String>, tried: MutableList<List<String>>, onProgress: (JobProgress) -> Unit, onLog: (String) -> Unit, isCancelled: () -> Boolean): LocalDownloadResult {
        val dir = workDir(job.id).apply { mkdirs() }
        gallery.download(job.url, headers, job.selectedFormat, dir, job.id, { n -> onProgress(JobProgress(percent = job.pieces?.takeIf { it > 0 }?.let { (n * 100.0 / it).coerceAtMost(100.0) })) }, onLog)
        if (isCancelled()) throw InterruptedException("Paused or cancelled")
        val by = job.author?.let(SiphonFormatters::sanitizeFilename)?.takeIf { it.isNotBlank() }
        val (good, bad) = dir.listFiles().orEmpty().filter { it.isFile && !it.name.endsWith(".part") }.sortedWith(compareBy({ it.name.length }, { it.name })).map { f ->
            f to ContainerNames.followBytes(f.name, f).let { n -> if (by == null || n.contains(by, true)) n else "$by - $n" }
        }.partition { (f, n) -> OutputCheck.inspect(f, n).ok }
        bad.forEach { (f, n) -> onLog("Left out, not a real file: $n (${OutputCheck.inspect(f, n).reason})") }
        if (good.isEmpty()) throw IOException("Not saved, the download isn't valid media: ${bad.firstOrNull()?.let { (f, n) -> OutputCheck.inspect(f, n).reason }}")
        val saved = good.map { (f, n) -> MediaStoreSaver.saveFileToDownloads(context, f, n) }
        dir.deleteRecursively()
        tried += listOf("gallery", "${saved.size} file(s)")
        return LocalDownloadResult(job.title ?: saved[0].name, saved, saved.sumOf { it.sizeBytes ?: 0L }, tried, JobChoice(source = "gallery", kind = "image", note = "${saved.size} file(s)"))
    }

    private fun workDir(id: String) = File(context.filesDir, "work/$id")

    /** Unfinished files outlive a pause and a restart, but not their job. */
    fun forget(id: String) {
        workDir(id).deleteRecursively()
        File(context.filesDir, "parts").listFiles { f -> f.name.startsWith(id) }?.forEach { it.deleteRecursively() }
    }

    fun keepOnly(ids: Set<String>) {
        File(context.filesDir, "work").listFiles()?.filter { it.name !in ids }?.forEach { it.deleteRecursively() }
        File(context.filesDir, "parts").listFiles()?.filter { f -> ids.none { f.name.startsWith(it) } }?.forEach { it.deleteRecursively() }
    }

    private fun runYtdlp(
        job: LocalJobRecord,
        target: String,
        headers: Map<String, String>,
        viaEmbed: Boolean,
        tried: MutableList<List<String>>,
        onStage: (String) -> Unit,
        onProgress: (JobProgress) -> Unit,
        onLog: (String) -> Unit,
    ): LocalDownloadResult {
        // What's already here stays: yt-dlp finds its unfinished files and carries on from them.
        val workDir = workDir(job.id).apply { mkdirs() }
        run {
            val req = YoutubeDLRequest(target)
            req.addOption("-o", File(workDir, "%(title).120B [%(id)s].%(ext)s").absolutePath)
            req.addOption("--newline")
            req.addOption("--no-mtime")
            req.addOption("--continue")
            req.addOption("-N", "4")
            headers.forEach { (k, v) -> req.addOption("--add-header", "$k:$v") }

            if (!job.playlist) {
                req.addOption("--no-playlist")
            }

            if (job.audioOnly) {
                req.addOption("-x")
                req.addOption("--audio-format", "m4a")
                req.addOption("--audio-quality", "0")
                if (!job.selectedFormat.isNullOrBlank() && job.selectedFormat !in PSEUDO_FORMATS) {
                    req.addOption("-f", job.selectedFormat)
                }
            } else if (!job.selectedFormat.isNullOrBlank() && job.selectedFormat !in PSEUDO_FORMATS) {
                req.addOption("-f", formatArg(job.selectedFormat))
            } else {
                when (SiphonPreset.fromId(job.preset)) {
                    SiphonPreset.BEST -> req.addOption("-f", "bv*+ba/b")
                    SiphonPreset.COMPAT -> {
                        req.addOption("-f", "bv*[vcodec^=avc1]+ba[acodec^=mp4a]/b[ext=mp4]/b")
                        req.addOption("--merge-output-format", "mp4")
                    }
                    SiphonPreset.SMALL -> req.addOption("-f", "bv*[height<=720]+ba/b[height<=720]/b")
                    SiphonPreset.ARCHIVE -> {
                        req.addOption("-f", "bv*+ba/b")
                        req.addOption("--write-subs")
                        req.addOption("--embed-subs")
                        req.addOption("--embed-metadata")
                        req.addOption("--embed-thumbnail")
                    }
                }
            }

            if (job.sponsorBlock) {
                req.addOption("--sponsorblock-remove", "default")
            }
            if (!job.section.isNullOrBlank()) {
                req.addOption("--download-sections", "*${job.section.trim()}")
            }

            onStage("downloading")
            val tStart = System.currentTimeMillis()
            ytDlpLock.readLock().lock()
            val parts = PartProgress()
            val response = try { YoutubeDL.getInstance().execute(req, job.id) { progress, etaInSeconds, line ->
                parts.hear(line)
                if (line.isNotBlank()) {
                    onLog(line)
                }
                if (progress >= 0f) {
                    val speedMatch = Regex("""at\s+([^\s]+/s)""").find(line)?.groupValues?.getOrNull(1)
                    onProgress(
                        JobProgress(
                            percent = parts.whole(progress.toDouble()),
                            speed = speedMatch,
                            eta = etaInSeconds.takeIf { it > 0L }?.toDouble(),
                        ),
                    )
                }
            } } finally { ytDlpLock.readLock().unlock() }
            val elapsed = String.format("%.1fs", (System.currentTimeMillis() - tStart) / 1000.0)
            tried += listOf(if (viaEmbed) "embed" else "ytdlp", "ok ($elapsed)")

            val outputs = workDir.listFiles()
                ?.filter { it.isFile && !it.name.endsWith(".part") && !it.name.endsWith(".ytdl") }
                ?.sortedByDescending { it.length() }
                .orEmpty()

            if (outputs.isEmpty()) {
                throw IOException("yt-dlp finished with no output files (exit ${response.exitCode})")
            }

            // The name follows the bytes (yt-dlp can name an MP4 section clip .mkv); then every file
            // is checked under that name before any is saved.
            val named = outputs.map { it to ContainerNames.followBytes(it.name, it) }
            named.forEach { (f, name) -> requireMedia(f, name) }
            val savedRefs = named.map { (f, name) ->
                MediaStoreSaver.saveFileToDownloads(context, f, name)
            }
            val totalSize = savedRefs.sumOf { it.sizeBytes ?: 0L }
            val inferredTitle = savedRefs.firstOrNull()?.name?.substringBeforeLast('.')
            return LocalDownloadResult(
                title = inferredTitle,
                files = savedRefs,
                size = totalSize,
                tried = tried,
                chosen = JobChoice(
                    source = "ytdlp",
                    kind = if (job.audioOnly) "audio" else "video",
                    note = job.preset,
                ),
            ).also { workDir.deleteRecursively() }
        }
    }

    /** The line that says what went wrong: yt-dlp's last ERROR, not a WARNING printed before it. */
    private fun ytdlpError(e: Exception): String {
        val text = e.message.orEmpty()
        val err = text.lines().lastOrNull { it.trimStart().startsWith("ERROR:") }
        return (err ?: text.lines().firstOrNull { it.isNotBlank() } ?: e.javaClass.simpleName)
            .trim().removePrefix("ERROR:").trim()
    }

    fun cancelYtdlp(jobId: String) {
        runCatching { YoutubeDL.getInstance().destroyProcessById(jobId) }
        gallery.cancel(jobId)
    }

    private fun downloadDirectResumable(
        jobId: String,
        probe: DirectProbe,
        headers: Map<String, String>,
        asked: Asked,
        onProgress: (JobProgress) -> Unit,
        isCancelled: () -> Boolean,
    ): SavedFileRef {
        val partsDir = File(context.filesDir, "parts").apply { mkdirs() }
        val partFile = File(partsDir, "$jobId.part")
        // Adaptive multi-connection with work-stealing; checkpoints to <part>.json so a pause
        // (or the app being killed) resumes every segment where it stopped.
        segmented.download(probe.finalUrl, partFile, headers, isCancelled, asked) { p ->
            val pct = p.total?.takeIf { it > 0L }?.let { (p.done * 100.0 / it).coerceIn(0.0, 100.0) }
            val eta = if (p.total != null && p.bytesPerSec > 0) (p.total - p.done).toDouble() / p.bytesPerSec else null
            onProgress(
                JobProgress(
                    percent = pct,
                    speed = speedLabel(p.bytesPerSec, p.connections),
                    done = p.done,
                    total = p.total,
                    eta = eta,
                ),
            )
        }
        val name = ContainerNames.followBytes(probe.filename, partFile)
        val mime = if (name == probe.filename) probe.mimeType else null // renamed: guess from the real name
        requireMedia(partFile, name)
        val saved = MediaStoreSaver.saveFileToDownloads(context, partFile, name, mime)
        partFile.delete()
        SegmentedDownloader.stateFile(partFile).delete()
        return saved
    }

    companion object {
        /**
         * A format id from the review sheet gets the best audio added; a whole selector (the
         * sniffer's quality sheet sends e.g. `bv*[height<=720]+ba/b[height<=720]/b`) goes as is.
         */
        fun formatArg(selected: String): String =
            if (selected.any { it in "[]/+" }) selected else "$selected+bestaudio/best"

        /** Format id meaning "every photo and video of the X post". */
        const val X_ALL = Picks.X
        private val PSEUDO_FORMATS = setOf("direct", Picks.X, Picks.PAGE, Picks.GALLERY)

        /** The site's extractor says the post has no video: an answer, not a refusal to work around. */
        private val NO_VIDEO = Regex(
            """no video could be found|there'?s no video|does not (contain|have) (a |any )?video|""" +
                """no (video|media) (formats? )?(was |were )?found""",
            RegexOption.IGNORE_CASE,
        )
    }
}
