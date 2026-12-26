package com.antharmaya.siphon.engine

import com.antharmaya.siphon.model.row
import com.antharmaya.siphon.R
import com.antharmaya.siphon.model.say
import com.antharmaya.siphon.model.sayMany
import com.antharmaya.siphon.model.sayThings
import android.content.Context
import com.antharmaya.siphon.engine.page.Prose
import com.antharmaya.siphon.engine.sites.Address
import com.antharmaya.siphon.engine.sites.HttpWeb
import com.antharmaya.siphon.engine.sites.Magnets
import com.antharmaya.siphon.engine.sites.Mega
import com.antharmaya.siphon.engine.sites.Names
import com.antharmaya.siphon.engine.sites.Largest
import com.antharmaya.siphon.engine.sites.PageContents
import com.antharmaya.siphon.engine.sites.Slides
import com.antharmaya.siphon.engine.sites.Copy
import com.antharmaya.siphon.engine.sites.Sites
import com.antharmaya.siphon.engine.sites.ItemPage
import com.antharmaya.siphon.engine.sites.Song
import com.antharmaya.siphon.engine.sites.Songs
import com.antharmaya.siphon.engine.sites.Wall
import com.antharmaya.siphon.model.Option
import com.antharmaya.siphon.model.Choices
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
import com.antharmaya.siphon.engine.open.OpenFetch
import com.antharmaya.siphon.engine.open.OpenPost
import com.antharmaya.siphon.engine.open.OpenPosts
import com.antharmaya.siphon.engine.open.OpenWeb
import com.antharmaya.siphon.engine.page.PageJoin
import com.antharmaya.siphon.engine.page.PageRecording
import com.antharmaya.siphon.engine.stream.NotOurs
import com.antharmaya.siphon.engine.stream.Protected
import com.antharmaya.siphon.engine.stream.Stream
import com.antharmaya.siphon.engine.stream.StreamJoin
import com.antharmaya.siphon.engine.stream.Streams
import com.antharmaya.siphon.engine.stream.Want
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.ReentrantReadWriteLock
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

/** The link itself can't give the thing, and this is where it is in the open. Not a failure to hide in a log: the person decides. */
class FoundElsewhere(val why: String, val places: List<com.antharmaya.siphon.model.Elsewhere>) : RuntimeException(why)

data class LocalDownloadResult(
    val title: String?,
    val files: List<SavedFileRef>,
    val size: Long,
    val tried: List<List<String>>,
    val chosen: JobChoice,
    /** Set for a kept page: what the Library and the search remember of it. */
    val kept: com.antharmaya.siphon.engine.page.KeepPage.Kept? = null,
)

class LocalDownloader(
    private val context: Context,
    /** Whether to send the user's own in-app browser sign-in with downloads (off by default). */
    private val useInAppSignIn: () -> Boolean = { false },
    /** What Settings says right now: speed, folders, names. */
    private val choices: () -> Choices = { Choices() },
    /** Whether a host only serves ads, on the page named second. */
    private val blocks: (String, String?) -> Boolean = { _, _ -> false },
    /** Fetches a newer yt-dlp when a site has moved on; true when there was one. */
    private val renew: () -> Boolean = { false },
) {
    private val initialized = AtomicBoolean(false)
    private val initLock = Any()

    /** Jobs hold the read side while yt-dlp runs; an update needs the write side. */
    private val ytDlpLock = ReentrantReadWriteLock()

    /** Every request below goes through it, so a public link can't lead into the local network. */
    private val guard = NetGuard()

    private val patience = Patience()
    private val httpClient = OkHttpClient.Builder()
        .followRedirects(true)
        .followSslRedirects(true)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .named()
        .addInterceptor(patience)
        .addNetworkInterceptor(guard)
        .build()

    private val segmented = SegmentedDownloader(httpClient, limit = { choices().limitKb * 1024L })
    private val streams = Streams(httpClient, segmented, limit = { choices().limitKb * 1024L })
    private val finishing: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    private val xResolver = XPostResolver(httpClient)
    private val embedFinder = EmbedFinder(httpClient, context.cacheDir)
    private val documentFinder = DocumentFinder(httpClient)
    private val pagePeek = PagePeek(guard = guard)
    private val web = HttpWeb(httpClient)
    private val sites = Sites(web)
    val torrents = Torrents(context)
    private val ahead = Ahead(File(context.cacheDir, "ahead").apply { deleteRecursively() }) { url, headers ->
        ytDlpLock.readLock().lock()
        try { askVideo(url, headers, "ahead-${url.hashCode()}") { it + listOf("--dump-single-json", "--no-warnings", "--no-playlist", "--", url) }.out } finally { ytDlpLock.readLock().unlock() }
    }
    private val leftLooks: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    private val runner = Runner(context, httpClient)
    private val eye = PageEye(context, guard, blocks)
    private val follow = Follow(httpClient)
    private val keeper by lazy { com.antharmaya.siphon.engine.page.KeepPage(context, eye, httpClient, guard) }

    /** A page kept to read. Its words are said by the job; a page that gave nothing fails with why. */
    private fun keepPage(job: LocalJobRecord, signedIn: Boolean, onStage: (String) -> Unit, onLog: (String) -> Unit, isCancelled: () -> Boolean): LocalDownloadResult {
        val what = com.antharmaya.siphon.engine.page.KeepPage.As.of(Picks.chosen(job.selectedFormat)?.firstOrNull())
        onLog("Keeping the page as ${what.ending}")
        val r = keeper.keep(job.id, job.url, signedIn, what, onStage, isCancelled)
        if (isCancelled()) throw InterruptedException("Paused or cancelled")
        val k = (r as? com.antharmaya.siphon.engine.page.KeepPage.Result.Done)?.kept ?: throw IOException((r as com.antharmaya.siphon.engine.page.KeepPage.Result.Failed).why)
        return LocalDownloadResult(k.title, k.files, k.files.sumOf { it.sizeBytes ?: 0L }, listOf(listOf("page", "kept as ${what.ending}")), JobChoice(source = "keep", kind = "page", note = what.type), k)
    }

    /** The readable copy of a kept page, kept again as [what] (the reader's "Save a copy as"). */
    fun keepAgain(copy: File, what: com.antharmaya.siphon.engine.page.KeepPage.As) = keeper.again(copy, what)
    private val openWeb = OpenWeb(httpClient)

    fun ensureInitialized(): Result<String> = synchronized(initLock) {
        if (!initialized.get()) runCatching { runner.ready() }.onFailure { return Result.failure(it) }
        initialized.set(true)
        Result.success(runner.ytDlpVersion())
    }

    /**
     * Brings the video engine up to date. Waits up to [waitSeconds] for running jobs to let go of it; the
     * background check passes 0 so it simply skips when anything is downloading.
     */
    fun updateYtDlp(waitSeconds: Long = 3): Result<String> = runCatching {
        ensureInitialized().getOrThrow()
        val lock = ytDlpLock.writeLock()
        if (!lock.tryLock(waitSeconds, TimeUnit.SECONDS)) throw IllegalStateException(say(R.string.engines_busy))
        try {
            val new = runner.updateYtDlp()
            if (new == null) say(R.string.engines_new, runner.ytDlpVersion()) else say(R.string.engines_updated, new)
        } catch (e: UpdateRefused) {
            // The exact reason is for whoever reads the log; on screen it's one plain line.
            android.util.Log.w("Siphon", "yt-dlp update refused: ${e.message}")
            throw IOException(UpdateRefused.SHOWN, e)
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

    /** What a player on another site is told: which page it sits on, and that site's own sign-in. Never the page's. */
    private fun forPlayer(player: String, page: String, headers: Map<String, String>): Map<String, String> {
        return withSignIn(player, EmbedFinder.tells(player, page, headers))
    }

    private fun xFastPathAllowed(job: LocalJobRecord, post: XPost): Boolean {
        if (job.audioOnly) return false
        if (Picks.kind(job.selectedFormat) == Picks.X) return true
        if (!job.selectedFormat.isNullOrBlank()) return false
        if (post.media.any { it.kind == "photo" }) return true // yt-dlp can't fetch photos at all
        return when (SiphonPreset.fromId(job.preset)) {
            SiphonPreset.FIT, SiphonPreset.BEST, SiphonPreset.COMPAT -> true // X serves H.264/AAC mp4 already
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
            onLog("${m.kind.replaceFirstChar { it.uppercase() }} ${i + 1}/${media.size}: ${m.fileName}")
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
            saved += save(part, choices().pieceName(m.fileName, job.title ?: post.title, post.author, i + 1, media.size), m.mimeType, job.url, job.id)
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
        if (!check.ok) throw NotWhole("Not saved, the download isn't valid media: ${check.reason}")
    }

    /** What arrived isn't the file itself: a page, or only a piece of it. Another way may still give the whole. */
    private class NotWhole(message: String) : IOException(message)

    /** Points at a video that only plays on its own site, where it is open. Does nothing when there is no such copy. */
    private fun elsewhere(job: LocalJobRecord, from: List<String>, headers: Map<String, String>, onStage: (String) -> Unit, isCancelled: () -> Boolean) {
        if (YOUTUBE.containsMatchIn(job.url)) return
        onStage("resolving")
        val seen = from.firstNotNullOfOrNull { u -> lookForVideo(u, if (u == job.url) headers else headers + ("Referer" to job.url), job.id, 1) as? LinkLook.Single } ?: return
        val title = seen.title ?: return
        val seconds = seen.durationSec ?: return
        if (isCancelled()) throw InterruptedException("Paused or cancelled")
        ytDlpLock.readLock().lock()
        val out = try { runner.ytDlp(listOf("--flat-playlist", "--dump-single-json", "--no-warnings", "--", "ytsearch10:$title"), job.id).out } finally { ytDlpLock.readLock().unlock() }
        val twin = Songs.same(title, seconds, Songs.copies(out)) ?: return
        throw FoundElsewhere(say(R.string.own_site_only), listOf(twin.place()))
    }

    private fun Copy.place() = com.antharmaya.siphon.model.Elsewhere(url, title, by?.trim(), seconds)

    private fun speedLabel(bps: Long, connections: Int): String =
        "${SiphonFormatters.formatBytes(bps)}/s" + if (connections > 1) " · " + say(R.string.n_connections, connections) else ""

    fun ytDlpVersion(): String = runner.ytDlpVersion()

    fun probeDirect(url: String, headers: Map<String, String>, asked: Asked = askedFor(url, headers), onStream: () -> Unit = {}): DirectProbe? =
        DirectProber.probe(httpClient, url, headers, asked, onStream)

    /** A link picked in the in-app browser was named by the page it was found on, which its Referer says. */
    private fun askedFor(url: String, headers: Map<String, String>): Asked =
        Asked(page = headers.entries.firstOrNull { it.key.equals("Referer", ignoreCase = true) }?.value ?: url, url = url)

    /**
     * What a link is, before any download (link intake): an X post's pictures and videos, a file
     * (one ranged GET), else what yt-dlp's flat listing says: one video or a collection with its
     * entries (the first [cap]; a channel can take a minute to list in full). When yt-dlp knows of no video there, the page's own document or pictures. Never throws;
     * [LinkLook.Unknown] means "download as usual". [lookId] lets a newer look cancel this one.
     */
    fun look(link: String, headers: Map<String, String>, lookId: String, cap: Int = LinkLooks.FIRST): LinkLook {
        val url = follow.real(link)
        if (Magnets.isOne(url)) return torrents.look(url) { lookId in leftLooks }
        if (Songs.knows(url)) runCatching { songLook(url, lookId) }.getOrNull()?.let { return it }
        if (Songs.knowsList(url)) runCatching { Songs.readList(url, web) }.getOrNull()?.let { l ->
            return LinkLook.Collection(l.title, l.site, l.songs.mapIndexed { i, s -> LinkLook.Entry(i + 1, s.page ?: url, s.name, s.seconds, thumb = s.cover, kind = "song") }, l.said > l.songs.size, l.cover, "tracks")
        }
        runCatching { sites.look(url) }.onFailure { if (it is IOException && it.message != null) return LinkLook.Gone(it.message!!) }.getOrNull()?.let { return it }
        runCatching { xResolver.resolve(url) }.getOrNull()?.let { post ->
            val one = post.media.singleOrNull()?.takeIf { it.kind != "photo" }
            return if (one != null) LinkLook.Single(post.title, one.seconds, "Twitter", one.preview)
            else LinkLook.Post(post.title, post.media.map { Piece(it.url, it.preview, it.kind != "photo") })
        }
        var stream = false
        val direct = try {
            probeDirect(url, headers) { stream = true }
        } catch (e: LocalNetworkRefused) {
            return LinkLook.Unknown // yt-dlp would follow the same redirect; the job says why it's refused
        }
        if (direct != null && direct.isDirectDownload) {
            // Data that describes something to see (a book's pages, say) is that something, not a file of its own.
            if (direct.mimeType.contains("json")) runCatching { openWeb.read(url, cap) }.getOrNull()?.takeIf { it.hasPictures }?.let { return it.look() }
            return if (isTorrent(direct)) torrentAt(url, direct)?.let { m -> torrents.look(m) { lookId in leftLooks } } ?: LinkLook.Unknown
            else LinkLook.File(direct.filename, direct.mimeType, direct.contentLength)
        }
        if (stream) try {
            streams.open(url, headers, askedFor(url, headers), Want())?.let { return LinkLook.Single(Streams.name(url), it.seconds, null, live = it.live) }
        } catch (e: Protected) { return LinkLook.Gone(e.message!!) } catch (_: LocalNetworkRefused) { return LinkLook.Unknown } catch (_: IOException) { }
        // A site that publishes its posts in an open format answers for itself, often before the engines have
        // started. It gets a head start; when it needs longer, its answer is still used below.
        val open = java.util.concurrent.FutureTask { if (YOUTUBE.containsMatchIn(url)) null else openWeb.read(url, cap) }.also { Thread(it, "$lookId-o").start() }
        fun openPost(ms: Long) = runCatching { open.get(ms, TimeUnit.MILLISECONDS) }.getOrNull()
        openPost(HEAD_START_MS)?.takeIf { it.hasPictures }?.let { return it.look() }
        // A post whose page tells all of it needs no engine: its pictures and videos, every slide.
        val told = if (Slides.tellAll(url)) eye.look(url, useInAppSignIn()) { lookId in leftLooks } else null
        told?.let { slides(it) }?.takeIf { it.isNotEmpty() }?.let { return LinkLook.Post(told.title, it, declared = true) }
        if (ensureInitialized().isFailure) return openPost(8_000)?.look() ?: LinkLook.Unknown
        // The page is opened out of sight while yt-dlp is asked. A post's pictures win over yt-dlp's answer, which leaves them out.
        val signed = withSignIn(url, headers)
        val enough = AtomicBoolean(false)
        val page = java.util.concurrent.FutureTask { if (YOUTUBE.containsMatchIn(url)) null else told ?: eye.look(url, useInAppSignIn()) { enough.get() || lookId in leftLooks } }.also { Thread(it, "$lookId-p").start() }
        val quick = lookForVideo(url, signed, lookId, cap, quick = true)
        // The quick way reads what a video is without YouTube's puzzle; some answer only the full way.
        val video = if ((quick is LinkLook.Unknown || quick is LinkLook.Locked || quick is LinkLook.Doubted) && YOUTUBE.containsMatchIn(url)) lookForVideo(url, signed, lookId, cap) else quick
        val generic = video is LinkLook.Single && video.site.equals("Generic", true)
        val plain = (video is LinkLook.Single || video is LinkLook.Collection) && !generic && !MIXED.containsMatchIn(SiphonFormatters.host(url))
        if (plain) enough.set(true) // a video site's video is the whole answer
        val seen = if (plain) null else runCatching { page.get(45, TimeUnit.SECONDS) }.getOrNull()
        // The page itself isn't there: said now, and nothing is taken from the site's "not found" page.
        if (seen == null && video is LinkLook.Unknown) eye.lost(url)?.let { return LinkLook.Gone(lostPage(it)) }
        // A page full of its own writing is no sign-in wall, even when its title is only the site's name.
        val wall = seen != null && PagePeek.isWall(seen.title, seen.url, url) && !Prose.isArticle(seen.html)
        if (com.antharmaya.siphon.BuildConfig.DEBUG && seen != null) android.util.Log.i("SiphonPage", "look ${seen.url} title=${seen.title} words=${Prose.words(seen.html)} wall=$wall video=${video::class.simpleName}")
        // An album: its cards lead to the files, and all the page itself shows is their small pictures.
        if (seen != null && !wall && (video !is LinkLook.Single || generic)) Wall.read(seen.html)?.let { w -> album(url, w, cap) { lookId in leftLooks } }?.let { return it.look(seen.title) }
        // The page of one thing, with a player: the thing is what the player plays, not the still in front of it.
        if (seen != null && !wall && video is LinkLook.Unknown && PLAYER.containsMatchIn(seen.html) && contents(url, seen.html, seen.url)?.files.isNullOrEmpty())
            thing(url, seen, signed, lookId)?.let { return it }
        // An article with a player in it: the video lives at the player's own address, which the page only shows when finished.
        if (seen != null && !wall && (video is LinkLook.Unknown || video is LinkLook.Locked)) inFrames(url, seen, lookId, cap).takeIf { it.isNotEmpty() }?.let { videos ->
            runCatching { offer(url, seen.html, seen.title, null, seen.url, videos) }.getOrNull()?.let { return it }
        }
        val held = if (seen == null || wall) null else runCatching { offer(url, seen.html, seen.title ?: (video as? LinkLook.Single)?.title, (video as? LinkLook.Single)?.takeIf { generic }, seen.url) }.getOrNull()
        // The quick answer is usually whole, and was kept for the download. When it isn't, the full one is fetched while the person decides.
        if (video is LinkLook.Single && !video.live && YOUTUBE.containsMatchIn(url)) ahead.start(url, signed)
        val post = openPost(0)
        if (post?.hasPictures == true) return post.look()
        // A reel's only picture is its own cover.
        if (seen != null && ONE_VIDEO.containsMatchIn(seen.url) && (video is LinkLook.Single) && !generic) return video
        if (held is LinkLook.Post && MIXED.containsMatchIn(SiphonFormatters.host(url)) && (video is LinkLook.Single || video is LinkLook.Collection)) return withVideo(url, held, video)
        // On a page no engine knows by name, the video may be only a part of what someone wants from it.
        if (generic) return held ?: runCatching { offerPage(url, video as LinkLook.Single) }.getOrNull() ?: video
        if (video !is LinkLook.Unknown && video !is LinkLook.Locked) return video
        if (post != null) return post.look()
        // Turned away from a video: its player comes before the pictures around it.
        if (held != null && video !is LinkLook.Locked) return held
        // Turned away at the page: the site's own embed player often shows the same thing to anyone.
        // Only when that says no too is a sign-in really needed.
        val players = runCatching { embedFinder.discover(url, videosOnly = true) }.getOrDefault(emptyList()).filterNot { guard.inward(it, url) }
        players.take(2).forEach { p -> lookForVideo(p, forPlayer(p, url, signed), "$lookId-e", cap).let { if (it is LinkLook.Single || it is LinkLook.Collection) return it } }
        if (held != null) return held
        if (video is LinkLook.Locked || wall) return LinkLook.Locked
        if (players.isNotEmpty()) return LinkLook.Unknown
        val last = runCatching { lookAtPage(url) }.getOrDefault(LinkLook.Unknown)
        if (last !is LinkLook.Unknown || seen == null) return last
        // The page was read whole. One more place to look: behind its play or download button. Then it is said, before anyone taps.
        return thing(url, seen, signed, lookId) ?: LinkLook.Empty
    }

    /** What the page of one thing gives when its player plays or its button is pressed. */
    private fun thing(url: String, seen: PageEye.Seen, signed: Map<String, String>, lookId: String): LinkLook.File? {
        val f = eye.find(url, useInAppSignIn()) { lookId in leftLooks }?.takeUnless { guard.inward(it.url, url) } ?: return null
        val asks = forPlayer(f.url, f.page, signed) + listOfNotNull(f.agent?.let { "User-Agent" to it }, f.cookie?.let { "Cookie" to it })
        return probeDirect(f.url, asks, Asked(f.page, f.url))?.takeIf { it.isDirectDownload }?.let { p ->
            LinkLook.File(f.name ?: seen.title?.takeIf { t -> Names.mime(t) != "application/octet-stream" } ?: p.filename, p.mimeType, p.contentLength)
        }
    }

    /** The videos in the frames of a finished page, each with its own address and the page as its referer. Only what an engine knows by name. */
    private fun inFrames(url: String, seen: PageEye.Seen, lookId: String, cap: Int): List<Option> = EmbedFinder.frames(seen.url, seen.html).filterNot { guard.inward(it, url) }.mapNotNull { p ->
        if (lookId in leftLooks) return@mapNotNull null
        val asks = forPlayer(p, url, emptyMap())
        val quick = lookForVideo(p, asks, "$lookId-f", cap, quick = true)
        val v = (if (quick is LinkLook.Unknown && YOUTUBE.containsMatchIn(p)) lookForVideo(p, asks, "$lookId-f", cap) else quick) as? LinkLook.Single
        v?.takeUnless { it.site.equals("Generic", true) }?.let { Option(Option.Kind.VIDEO, it.title ?: say(R.string.opt_video), LinkLooks.formatDuration(it.durationSec).ifEmpty { say(R.string.opt_picture_sound) }, p, it, referer = url) }
    }

    /** An album over several pages, up to [cap] things; nothing that points into the phone's own network. */
    private fun album(url: String, first: Wall, cap: Int, isCancelled: () -> Boolean): Wall {
        val cards = LinkedHashMap<String, Wall.Card>()
        first.cards.forEach { cards.putIfAbsent(it.url, it) }
        var next = first.next
        val been = mutableSetOf(url)
        while (next != null && cards.size < cap && been.size < ALBUM_PAGES && been.add(next) && !guard.inward(next, url) && !isCancelled()) {
            val more = eye.look(next, useInAppSignIn(), isCancelled)?.let { Wall.read(it.html) } ?: break
            val before = cards.size
            more.cards.forEach { cards.putIfAbsent(it.url, it) }
            next = more.next
            if (cards.size == before) break
        }
        return Wall(next, cards.values.filterNot { guard.inward(it.url, url) })
    }

    /** One thing of an album, from its own page. Null when that page gives nothing. */
    private fun bringItem(job: LocalJobRecord, name: String?, picture: Boolean, tried: MutableList<List<String>>, onStage: (String) -> Unit, onProgress: (JobProgress) -> Unit, onLog: (String) -> Unit, isCancelled: () -> Boolean): LocalDownloadResult? {
        onStage("resolving")
        if (picture) {
            val own = picturesAt(job.url, isCancelled).firstOrNull()
            if (isCancelled()) throw InterruptedException("Paused or cancelled")
            if (own != null) { onStage("downloading"); return downloadPagePictures(job.copy(selectedFormat = null, links = listOf(own)), job.headers, onProgress, onLog, isCancelled) }
        }
        // A card can lead straight to its file, and many pages name theirs as they are sent. When that isn't it after all, the browser goes there.
        val said = if (Names.mime(job.url.substringBefore('?').substringBefore('#')) != "application/octet-stream") job.url
            else web.text(job.url)?.let { ItemPage.mediaIn(job.url, it) { u -> guard.inward(u, job.url) } }
        val ways = listOf<() -> PageEye.Found?>({ said?.let { PageEye.Found(it, if (it == job.url) job.headers["Referer"] ?: it else job.url, null, null, EmbedFinder.UA) } }, { eye.find(job.url, useInAppSignIn(), isCancelled) })
        for (way in ways) {
            val found = way()
            if (isCancelled()) throw InterruptedException("Paused or cancelled")
            if (found == null || guard.inward(found.url, job.url)) continue
            val host = SiphonFormatters.host(found.url)
            val headers = job.headers + ("Referer" to found.page) + listOfNotNull(found.agent?.let { "User-Agent" to it }, found.cookie?.let { "Cookie" to it })
            val at = job.copy(url = found.url, selectedFormat = null, headers = headers)
            if (".m3u8" in found.url || ".mpd" in found.url) { downloadStream(at, headers, tried, onStage, onProgress, onLog, isCancelled)?.let { return it }; continue }
            // The card's own name is the one the person saw; the address often has only a number.
            val called = name?.takeIf { Names.ext(it).length in 2..4 && Names.mime(it) != "application/octet-stream" } ?: found.name
            onStage("downloading")
            try {
                return downloadAddress(at, com.antharmaya.siphon.engine.sites.Address(found.url, called), onProgress, onLog, isCancelled).also { tried += listOf("item", host) }
            } catch (e: IOException) {
                if (isCancelled()) throw e
                tried += listOf("item", "$host: ${e.message?.take(90)}")
                onLog("${found.url.take(160)} didn't give the file: ${e.message}")
                onStage("resolving")
            }
        }
        if (tried.none { it.first() == "item" }) tried += listOf("item", "its page gave no file")
        return null
    }

    /** A whole album as one download: every card, one after another. What is saved is written down, so a pause costs nothing. */
    private fun bringAlbum(job: LocalJobRecord, title: String?, wall: Wall, tried: MutableList<List<String>>, onStage: (String) -> Unit, onProgress: (JobProgress) -> Unit, onLog: (String) -> Unit, isCancelled: () -> Boolean): LocalDownloadResult {
        val files = oneByOne(job, wall.cards, { it.url }, { it.name.ifEmpty { it.url } }, onProgress, onLog, isCancelled) { c, shown ->
            bringItem(job.copy(id = "${job.id}-${wall.cards.indexOf(c)}", url = c.url, title = c.name), c.name, c.kind == "picture", tried, { onStage("downloading") }, shown, onLog, isCancelled)?.files?.firstOrNull()
        }
        if (files.isEmpty()) throw IOException(say(R.string.err_album))
        return LocalDownloadResult(title ?: job.title, files, files.sumOf { it.sizeBytes ?: 0L }, tried, JobChoice(source = "album", kind = "file", note = if (files.size == wall.cards.size) "${files.size} files" else "${files.size} of ${wall.cards.size} files"))
    }

    /** Brings [all] in order and remembers what came, so that a paused download goes on with the rest. One that fails doesn't take the others with it. */
    private fun <T> oneByOne(job: LocalJobRecord, all: List<T>, key: (T) -> String, name: (T) -> String, onProgress: (JobProgress) -> Unit, onLog: (String) -> Unit, isCancelled: () -> Boolean, bring: (T, (JobProgress) -> Unit) -> SavedFileRef?): List<SavedFileRef> {
        val had = File(File(context.filesDir, "parts").apply { mkdirs() }, "${job.id}.came")
        val saved = runCatching { CAME.decodeFromString<Map<String, SavedFileRef>>(had.readText()) }.getOrDefault(emptyMap()).toMutableMap()
        all.forEachIndexed { i, t ->
            if (key(t) in saved) return@forEachIndexed
            if (isCancelled()) throw InterruptedException("Paused or cancelled")
            fun shown(part: Double) = onProgress(JobProgress(percent = (i + part) * 100 / all.size, speed = say(R.string.n_of_n, i + 1, all.size)))
            shown(0.0)
            try {
                bring(t) { p -> shown((p.percent ?: 0.0) / 100) }?.let { saved[key(t)] = it; had.writeText(CAME.encodeToString<Map<String, SavedFileRef>>(saved)) } ?: onLog("${name(t)}: nothing came")
            } catch (e: Exception) {
                if (isCancelled() || e is InterruptedException) throw e
                onLog("${name(t)} didn't come: ${e.message?.take(120)}")
            }
        }
        if (saved.isNotEmpty()) had.delete()
        return saved.values.toList()
    }

    /** All of a post its page tells about; nothing that points into the phone's own network. */
    private fun slides(seen: PageEye.Seen): List<Piece> = Slides.read(seen.url, seen.html).filterNot { guard.inward(it.url, seen.url) }

    /** The song a link names, and where else it is: the likeliest first. */
    private fun songLook(url: String, id: String): LinkLook? {
        val (song, copies) = findSong(url, id) ?: return null
        val length = LinkLooks.formatDuration(song.seconds)
        return LinkLook.Offer(song.title, song.cover, copies.take(5).map { c ->
            Option(Option.Kind.SONG, c.title, listOfNotNull(c.by, LinkLooks.formatDuration(c.seconds).ifEmpty { null }, SiphonFormatters.host(c.url)).row(), c.url, LinkLook.Single(song.title, c.seconds, "Youtube", song.cover ?: c.picture, sound = true))
        }, song = song.artist, line = listOf(song.artist, length).filter { it.isNotEmpty() }.row() + "\n" + say(R.string.song_elsewhere))
    }

    private fun findSong(url: String, id: String): Pair<Song, List<Copy>>? {
        val song = Songs.read(url, web) ?: return null
        return places(song, id).ifEmpty { return null }.let { song to it }
    }

    /** Where a song is: the recording its label published, when length, name and artist agree, and then the open copies. */
    private fun places(song: Song, id: String): List<Copy> {
        ensureInitialized().getOrThrow()
        val label = java.util.concurrent.FutureTask { runCatching { published(song, "$id-g") }.getOrNull() }.also { Thread(it, "siphon-label").start() }
        val open = runCatching { openCopies(song, id) }
        val first = label.get()
        return if (first != null) listOf(first.copy) + open.getOrDefault(emptyList()).filter { it.url.takeLast(11) != first.url.takeLast(11) } else open.getOrThrow()
    }

    private fun published(song: Song, id: String): Songs.Published? {
        ytDlpLock.readLock().lock()
        val out = try { runner.ytDlp(QUICK + listOf("--dump-json", "--no-warnings", "--ignore-no-formats-error", "--playlist-items", "1:2", "--", Songs.catalogue(song)), id).out } finally { ytDlpLock.readLock().unlock() }
        return Songs.published(out).firstOrNull { Songs.isIt(song, it) }
    }

    private fun openCopies(song: Song, id: String): List<Copy> {
        ytDlpLock.readLock().lock()
        val out = try { runner.ytDlp(listOf("--flat-playlist", "--dump-single-json", "--no-warnings", "--", "ytsearch10:${song.artist} ${song.title}"), id).out } finally { ytDlpLock.readLock().unlock() }
        return Songs.rank(song, Songs.copies(out))
    }

    /** Brings one song from the likeliest place that gives it. */
    private fun bringSong(job: LocalJobRecord, song: Song, places: List<Copy>, headers: Map<String, String>, tried: MutableList<List<String>>, onStage: (String) -> Unit, onProgress: (JobProgress) -> Unit, onLog: (String) -> Unit, isCancelled: () -> Boolean): LocalDownloadResult {
        var last: Exception? = null
        for (at in places.take(3)) {
            if (isCancelled()) throw InterruptedException("Paused or cancelled")
            onLog("${song.name}: from ${at.by ?: at.url}")
            try {
                return runYtdlp(job.copy(audioOnly = true, playlist = false, selectedFormat = Picks.SONG, title = song.title, author = song.artist, thumb = song.cover), at.url, headers, false, tried, onStage, onProgress, onLog, isCancelled, song).copy(title = song.title)
            } catch (e: Exception) {
                if (isCancelled() || e is InterruptedException) throw e
                last = e
                workDir(job.id).deleteRecursively()
            }
        }
        throw last ?: IOException(say(R.string.err_no_copy, song.name))
    }

    /** Every song of a list, one after another. What is saved is written down, so a pause costs nothing. */
    private fun bringSongs(job: LocalJobRecord, list: com.antharmaya.siphon.engine.sites.SongList, headers: Map<String, String>, tried: MutableList<List<String>>, onStage: (String) -> Unit, onProgress: (JobProgress) -> Unit, onLog: (String) -> Unit, isCancelled: () -> Boolean): LocalDownloadResult {
        if (list.said > list.songs.size) onLog("Only the first ${list.songs.size} of ${list.said} songs are shown without an account")
        val files = oneByOne(job, list.songs, { it.page ?: it.name }, { it.name }, onProgress, onLog, isCancelled) { s, shown ->
            onStage("downloading")
            val song = Songs.covered(s, web)
            bringSong(job, song, places(song, job.id), headers, tried, {}, shown, onLog, isCancelled).files.firstOrNull()
        }
        if (files.isEmpty()) throw IOException(say(R.string.err_no_songs))
        val note = if (files.size == list.songs.size) "${files.size} songs" else "${files.size} of ${list.songs.size} songs"
        return LocalDownloadResult(list.title, files, files.sumOf { it.sizeBytes ?: 0L }, tried, JobChoice(source = "songs", kind = "audio", note = note))
    }

    /** Puts a song's name, artist and cover inside its file. The sound itself isn't touched. */
    private fun dress(file: File, job: LocalJobRecord, song: Song? = null): File = runCatching {
        val cover = job.thumb?.takeIf { it.startsWith("http") }?.let { u ->
            httpClient.newCall(okhttp3.Request.Builder().url(u).asked(Asked(u)).build()).execute().use { r -> r.body.bytes().takeIf { r.isSuccessful && it.size > 100 && it[0] == 0xFF.toByte() && it[1] == 0xD8.toByte() } }
        }?.let { b -> File(file.parentFile, "cover.jpg").apply { writeBytes(b) } }
        val out = File(file.parentFile, "dressed.${file.extension}")
        runner.ffmpeg(buildList {
            addAll(listOf("-hide_banner", "-loglevel", "error", "-nostdin", "-y", "-i", file.path))
            if (cover != null) addAll(listOf("-i", cover.path, "-map", "0:a", "-map", "1:v", "-disposition:v:0", "attached_pic"))
            addAll(listOf("-c", "copy", "-map_metadata", "-1", "-metadata", "title=${job.title.orEmpty()}", "-metadata", "artist=${job.author.orEmpty()}"))
            song?.album?.let { addAll(listOf("-metadata", "album=$it")) }
            song?.number?.let { addAll(listOf("-metadata", "track=$it")) }
            add(out.path)
        }, job.id)
        cover?.delete()
        if (OutputCheck.inspect(out).ok) { file.delete(); out } else { out.delete(); file }
    }.getOrDefault(file)

    private val doors = Doors()

    /**
     * yt-dlp, first without the person's sign-in: with one, video sites answer a stricter way, and an account that asks like
     * a program can be blocked. When the site takes this phone for a robot the other ways are asked, and a [patient] caller
     * waits and asks again: which of the many requests of a phone's network is doubted is a matter of chance. Only when the
     * site shows its door, or nothing else helped, does a sign-in that is there come along.
     * [args] gets what has to be said on the way (headers, address).
     */
    /** Whether [url] still has what was kept, asked the way it was found. Only ever when the person asks. */
    fun stillThere(url: String, way: Gone.Way): Gone.Answer = when (way) {
        Gone.Way.VIDEO -> {
            ytDlpLock.readLock().lock()
            try {
                askVideo(url, withSignIn(url, emptyMap()), "gone-${url.hashCode()}") { it + listOf("--simulate", "--no-warnings", "--no-playlist", "--", url) }
                Gone.fromVideo(true, null)
            } catch (e: InterruptedException) {
                throw e
            } catch (e: Exception) {
                Gone.fromVideo(false, ytdlpError(e))
            } finally { ytDlpLock.readLock().unlock() }
        }
        Gone.Way.PLAIN -> {
            val asked = url.toHttpUrlOrNull()
            if (asked == null) Gone.Answer.UNSURE
            else try {
                val r = Request.Builder().url(asked).header("Range", "bytes=0-0").apply { withSignIn(url, emptyMap())["Cookie"]?.let { header("Cookie", it) } }.build()
                httpClient.newCall(r).execute().use { Gone.fromPlain(it.code, asked, it.request.url) }
            } catch (e: java.io.IOException) { Gone.Answer.UNSURE }
        }
    }

    private fun askVideo(url: String, headers: Map<String, String>, id: String, stop: () -> Boolean = { false }, onLog: (String) -> Unit = {}, onLine: ((String) -> Unit)? = null, patient: Boolean = false, args: (List<String>) -> List<String>): Runner.Ran {
        fun ask(h: Map<String, String>, w: Doors.Way) = runner.ytDlp(args(h.flatMap { (k, v) -> listOf("--add-header", "$k:$v") } + w.args), id, onLine)
        val bare = if (YOUTUBE.containsMatchIn(url)) headers.filterKeys { !it.equals("Cookie", true) } else headers
        val robot = { e: Exception -> FailureReason.isRobotCheck(ytdlpError(e)) }
        val next = { _: Doors.Way -> onLog("The site took this phone for a robot. Asking another way") }
        return try {
            if (patient) doors.patiently(robot, stop, next, { onLog("The site holds back for a moment. Trying again in $it seconds") }) { w -> ask(bare, w) } else doors.through(robot, stop, next) { w -> ask(bare, w) }
        } catch (e: IOException) {
            if (stop() || bare.size == headers.size || !(robot(e) || FailureReason.needsSignIn(ytdlpError(e)))) throw e
            onLog("Asking with your sign-in")
            ask(headers, Doors.Way.USUAL)
        }
    }

    /** All a YouTube download needs, in two or three seconds; null when the full way is needed after all. */
    private fun readQuickly(url: String, headers: Map<String, String>, id: String): File? = runCatching {
        ytDlpLock.readLock().lock()
        val out = try { askVideo(url, headers, id) { it + QUICK + listOf("--dump-single-json", "--no-warnings", "--no-playlist", "--", url) }.out } finally { ytDlpLock.readLock().unlock() }
        if (!FoundFormats.whole(out)) return null
        File(context.cacheDir, "read-$id.json").apply { writeText(out) }
    }.getOrNull()

    private fun lookForVideo(url: String, headers: Map<String, String>, lookId: String, cap: Int, quick: Boolean = false): LinkLook {
        val args = buildList {
            if (quick) addAll(QUICK)
            // A video address that also names its playlist (watch?v=…&list=…) is the video;
            // "Download entire playlist" still takes the whole list.
            addAll(listOf("--flat-playlist", "--dump-single-json", "--no-warnings", "--no-playlist", "--playlist-end", "$cap"))
        }
        ytDlpLock.readLock().lock()
        return try {
            val out = askVideo(url, headers, lookId, { lookId in leftLooks }) { args + it + listOf("--", url) }.out
            if (quick && YOUTUBE.containsMatchIn(url) && FoundFormats.whole(out)) ahead.keep(url, headers, out)
            LinkLooks.parse(out, cap)
        } catch (e: Exception) {
            ytdlpError(e).let { if (FailureReason.isRobotCheck(it) && YOUTUBE.containsMatchIn(url)) LinkLook.Doubted else if (FailureReason.needsSignIn(it)) LinkLook.Locked else LinkLook.Unknown }
        } finally {
            ytDlpLock.readLock().unlock()
        }
    }

    /** yt-dlp knows of no video there: what does the page itself offer? */
    private fun lookAtPage(url: String): LinkLook {
        val asked = Asked(url)
        documentFinder.discover(url) { link, h -> probeDirect(link, h, asked) }?.let { return LinkLook.File(it.filename, it.mimeType, it.contentLength) }
        return offerPage(url, null) ?: LinkLook.Unknown
    }

    private fun lostPage(code: Int) = if (code >= 500) say(R.string.page_unreachable) + " " + say(R.string.lost_other) else if (code > 0) say(R.string.err_page_lost) else say(R.string.page_unreachable) + " " + com.antharmaya.siphon.ui.app.lostWords(code)

    /** The pictures a page shows and the files it links to, best copies first; nothing that points into the phone's own network. */
    private fun contents(url: String, html: String? = null, at: String = url): PageContents.Found? {
        val page = html ?: web.text(url) ?: return null
        val found = PageContents.read(at, page, if (html != null) emptyList() else pagePeek.peek(url)?.images.orEmpty())
        return PageContents.Found(found.pictures.filterNot { guard.inward(it, url) }, found.files.filterNot { guard.inward(it.first, url) }, found.others.filterNot { guard.inward(it, url) })
    }

    private fun offerPage(url: String, video: LinkLook.Single?): LinkLook? = offer(url, null, video?.title ?: pagePeek.peek(url)?.title, video)

    /** Everything worth taking from a page: its video, its pictures, its files. One kind is shown as itself. [html]: the page as it stands in the browser, and [at] where it stood. */
    fun offer(url: String, html: String?, title: String?, video: LinkLook.Single?, at: String = url, inFrames: List<Option> = emptyList()): LinkLook? {
        val held = contents(url, html, at) ?: if (inFrames.isEmpty()) return null else PageContents.Found(emptyList(), emptyList(), emptyList())
        // Mostly writing: the page itself is what is wanted, first unless it plays something; what it links to is one tap away.
        val page = if (html != null && Prose.isArticle(html)) Option(Option.Kind.PAGE, say(R.string.keep_page), say(R.string.a_page), url, LinkLook.Empty) else null
        val options = buildList {
            if (page != null && inFrames.isEmpty() && video == null) add(page)
            addAll(inFrames)
            if (video != null) add(Option(Option.Kind.VIDEO, say(R.string.opt_video), LinkLooks.formatDuration(video.durationSec).ifEmpty { say(R.string.opt_picture_sound) }, url, video))
            if (held.pictures.isNotEmpty()) add(Option(Option.Kind.PICTURES, if (held.pictures.size == 1) say(R.string.opt_picture) else say(R.string.opt_pictures), if (held.pictures.size == 1) say(R.string.opt_one_shown) else say(R.string.opt_all_largest, held.pictures.size), url, LinkLook.Post(title, held.pictures.map { Piece(it, it) }, declared = true)))
            // A page with one picture of its own and many that lead on is often a gallery's front.
            if (held.pictures.size in 1..2 && held.others.size >= 6) add(Option(Option.Kind.PICTURES, say(R.string.opt_around), say(R.string.opt_all_shown, held.others.size), "$url#around", LinkLook.Post(title, held.others.map { Piece(it, it) }, declared = true)))
            if (held.files.isNotEmpty()) add(Option(Option.Kind.FILES, if (held.files.size == 1) say(R.string.opt_file) else say(R.string.opt_files), if (held.files.size == 1) held.files[0].second else sayThings("files", held.files.size), if (held.files.size == 1) held.files[0].first else url,
                held.files.singleOrNull()?.let { (u, n) -> if (Magnets.isOne(u)) null else LinkLook.File(n, Names.mime(n), null) }
                    ?: LinkLook.Collection(title, null, held.files.mapIndexed { i, (u, n) -> LinkLook.Entry(i + 1, u, n, null, url.takeIf { !Magnets.isOne(u) }) }, false, null, "files")))
            if (page != null && (inFrames.isNotEmpty() || video != null)) add(page)
        }
        return when {
            options.isEmpty() -> null
            options.size == 1 && options[0].url == url -> options[0].look
            else -> LinkLook.Offer(title, video?.thumb ?: inFrames.firstNotNullOfOrNull { (it.look as? LinkLook.Single)?.thumb } ?: held.pictures.firstOrNull(), options)
        }
    }

    private fun isTorrent(p: DirectProbe) = p.mimeType == "application/x-bittorrent" || p.filename.endsWith(".torrent", true)

    /** A .torrent file on the web, kept here; gives the magnet link that stands for it. */
    private fun torrentAt(url: String, probe: DirectProbe): String? = runCatching {
        if ((probe.contentLength ?: 0) > 20_000_000) return null
        httpClient.newCall(okhttp3.Request.Builder().url(url).asked(Asked(url)).build()).execute().use { r -> if (r.isSuccessful) torrents.keep(r.body.bytes()) else null }
    }.getOrNull()

    private fun downloadTorrent(job: LocalJobRecord, magnet: String, onStage: (String) -> Unit, onProgress: (JobProgress) -> Unit, onLog: (String) -> Unit, isCancelled: () -> Boolean): LocalDownloadResult {
        val dir = workDir(job.id)
        val files = try { torrents.download(magnet, Picks.chosen(job.selectedFormat), dir, { choices().limitKb }, job.id, onProgress, onLog, isCancelled) } catch (e: Throwable) { Arrivals.end(job.id); throw e }
        Arrivals.whole(job.id)
        // The bytes were checked against the torrent itself, so they are saved as they are. A large one takes a while to move.
        onStage("uploading")
        val saved = try { files.map { f -> val path = f.relativeToOrSelf(dir).path; save(f, f.name, null, "torrent", job.id).also { Arrivals.saved(job.id, path, it.uri.ifBlank { File(it.path).toURI().toString() }) } } } finally { Arrivals.end(job.id) }
        dir.deleteRecursively()
        return LocalDownloadResult(job.title ?: Magnets.name(magnet) ?: saved[0].name, saved, saved.sumOf { it.sizeBytes ?: 0L }, listOf(listOf("torrent", "${saved.size} file(s)")), JobChoice(source = "torrent", kind = "file", note = "${saved.size} file(s)"))
    }

    /** A file whose link only stands for it (a cloud, a project): fetched from where it really is. */
    private fun downloadAddress(job: LocalJobRecord, a: Address, onProgress: (JobProgress) -> Unit, onLog: (String) -> Unit, isCancelled: () -> Boolean): LocalDownloadResult {
        val host = SiphonFormatters.host(job.url)
        val asked = Asked(job.url, a.url)
        val headers = withSignIn(a.url, job.headers)
        val found = probeDirect(a.url, headers, asked) ?: throw IOException(say(R.string.err_host_silent, host))
        if (!found.isDirectDownload) throw IOException("$host shows a page instead of the file: sign in")
        val probe = if (a.name != null) found.copy(filename = a.name, mimeType = Names.mime(a.name)) else found
        onLog("From $host: ${probe.filename}")
        val saved = downloadDirectResumable(job.id, probe, headers, asked, onProgress, isCancelled, a.key)
        return LocalDownloadResult(saved.name, listOf(saved), saved.sizeBytes ?: 0L, listOf(listOf("site", host)), JobChoice(source = "site", kind = "file", note = probe.mimeType))
    }

    /** Saves the pictures a page declares: only when the person was shown them and said yes. */
    private fun downloadPagePictures(job: LocalJobRecord, headers: Map<String, String>, onProgress: (JobProgress) -> Unit, onLog: (String) -> Unit, isCancelled: () -> Boolean): LocalDownloadResult {
        val images = Picks.of(job.selectedFormat, job.links.ifEmpty { picturesAt(job.url, isCancelled) }).ifEmpty { throw IOException(say(R.string.err_no_picture)) }
        val asked = Asked(job.url)
        val h = headers + ("Referer" to job.url)
        var why: IOException? = null
        var rested = 0L
        val files = oneByOne(job, images, { it }, { it.substringAfterLast('/').take(60) }, onProgress, onLog, isCancelled) { link, shown ->
            val i = images.indexOf(link)
            fun one(): SavedFileRef {
                val probe = Largest.copies(link).filterNot { guard.inward(it, job.url) }.firstNotNullOfOrNull { c -> runCatching { probeDirect(c, h, asked) }.getOrNull()?.takeIf { it.isDirectDownload && (it.mimeType.startsWith("image/") || it.mimeType.startsWith("video/")) } } ?: throw IOException(say(R.string.err_picture_n, i + 1, images.size))
                // An invisible dot that counts visitors is no picture, and a page of nothing else has none.
                if (probe.contentLength != null && probe.contentLength < DOT) throw IOException(say(R.string.err_no_picture))
                onLog("Picture ${i + 1}/${images.size}: ${probe.filename}")
                return downloadDirectResumable("${job.id}-$i", probe, h, asked, shown, isCancelled)
            }
            try {
                one()
            } catch (e: IOException) {
                // The site wants to be left alone for some minutes. What came is kept, and the rest comes after that.
                val rest = patience.rests(link.toHttpUrlOrNull()?.host)
                if (rest <= 0 || rested + rest > REST_MS) { why = why ?: e; throw e }
                rested += rest
                onLog("The site holds back for a moment. Trying again in ${rest / 1000} seconds")
                val until = System.currentTimeMillis() + rest + 1_000
                while (System.currentTimeMillis() < until) { if (isCancelled()) throw InterruptedException("Paused or cancelled"); Thread.sleep(500) }
                onLog("Asking again")
                try { one() } catch (again: IOException) { why = why ?: again; throw again }
            }
        }
        if (files.isEmpty()) throw why ?: IOException(say(R.string.err_no_pictures))
        return LocalDownloadResult(job.title ?: files[0].name, files, files.sumOf { it.sizeBytes ?: 0L }, listOf(listOf("page", "${files.size} of ${images.size} picture(s)")), JobChoice(source = "page", kind = "image", note = "${files.size} file(s)"))
    }

    /** The pictures of a page nobody has looked at yet: as it is sent, or else as it becomes in the browser. */
    private fun picturesAt(url: String, isCancelled: () -> Boolean): List<String> =
        eye.look(url, useInAppSignIn(), isCancelled)?.takeUnless { PagePeek.isWall(it.title, it.url, url) }?.let { s -> slides(s).map { it.url }.ifEmpty { contents(url, s.html, s.url)?.pictures } }?.takeIf { it.isNotEmpty() } ?: contents(url)?.pictures.orEmpty()

    /** A post with pictures and a video in it: both are offered, since either may be what it was opened for. */
    private fun withVideo(url: String, pictures: LinkLook.Post, video: LinkLook): LinkLook = LinkLook.Offer(pictures.title, pictures.pieces.firstOrNull()?.picture, listOf(
        Option(Option.Kind.VIDEO, if (video is LinkLook.Collection) say(R.string.opt_videos) else say(R.string.opt_video), (video as? LinkLook.Single)?.let { LinkLooks.formatDuration(it.durationSec) }.orEmpty().ifEmpty { say(R.string.opt_picture_sound) }, url, video),
        Option(Option.Kind.PICTURES, if (pictures.pieces.size == 1) say(R.string.opt_picture) else say(R.string.opt_pictures), if (pictures.pieces.size == 1) say(R.string.opt_one_shown) else say(R.string.opt_all_largest, pictures.pieces.size), url, pictures),
    ))

    /** Where the in-app browser writes what a page plays; it becomes the job [id] when it ends. */
    fun recording(id: String) = PageRecording(workDir(id))

    /** What the in-app browser wrote down, made into one file. A video with seconds missing says so in its name. */
    private fun saveRecorded(job: LocalJobRecord, onLog: (String) -> Unit): LocalDownloadResult {
        val dir = workDir(job.id)
        // Made by the page and handed over whole: it goes to Downloads as it is.
        File(dir, com.antharmaya.siphon.engine.page.PageGift.PLACE).listFiles()?.singleOrNull()?.let { f ->
            val saved = save(f, SiphonFormatters.sanitizeFilename(f.name), null, job.url, job.id)
            dir.deleteRecursively()
            return LocalDownloadResult(saved.name, listOf(saved), saved.sizeBytes ?: 0L, listOf(listOf("recorded", "a file the page made")), JobChoice(source = "recorded", kind = "file", note = "made by the page"))
        }
        val plan = PageJoin.plan(dir)
        if (plan.args.isNotEmpty()) { onLog("Putting ${plan.seconds.toInt()} seconds together"); runner.ffmpeg(plan.args, job.id) }
        val title = SiphonFormatters.sanitizeFilename(job.title.orEmpty()).ifBlank { SiphonFormatters.host(job.url) }.take(120)
        val part = plan.length > 0 && !plan.complete
        val name = ContainerNames.followBytes("$title${if (part) " (part)" else ""}.${plan.ending}", plan.out)
        requireMedia(plan.out, name)
        val saved = save(plan.out, name, null, job.url, job.id)
        dir.deleteRecursively()
        val note = if (part) "${plan.seconds.toInt()} of ${plan.length.toInt()} seconds" else "${plan.seconds.toInt()} seconds"
        return LocalDownloadResult(saved.name, listOf(saved), saved.sizeBytes ?: 0L, listOf(listOf("recorded", note)), JobChoice(source = "recorded", kind = if (Names.mime(name).startsWith("audio/")) "audio" else "video", note = note))
    }

    /** A live download is told that this much of it is enough. */
    fun finish(jobId: String) { finishing += jobId }

    /** A link that is a stream's own list: its pieces brought here and put together. Null when it is for another engine. */
    private fun downloadStream(job: LocalJobRecord, headers: Map<String, String>, tried: MutableList<List<String>>, onStage: (String) -> Unit, onProgress: (JobProgress) -> Unit, onLog: (String) -> Unit, isCancelled: () -> Boolean): LocalDownloadResult? {
        val want = Streams.want(SiphonPreset.fromId(job.preset), job.selectedFormat, job.audioOnly, !job.section.isNullOrBlank() && com.antharmaya.siphon.engine.stream.Cut.read(job.section) == null || job.playlist || choices().subtitles && !job.audioOnly) { PhoneFit.of(context) } ?: return null
        val asked = askedFor(job.url, headers)
        val dir = workDir(job.id)
        val cut = com.antharmaya.siphon.engine.stream.Cut.read(job.section)
        try {
            val all = try { streams.open(job.url, headers, asked, want, dir) } catch (e: NotOurs) { throw e } catch (e: Protected) { throw e } catch (e: LocalNetworkRefused) { throw e } catch (e: IOException) { onLog("The link didn't answer as a stream: ${e.message}"); null } ?: return null
            val stream = cut?.of(all) ?: all
            onLog(if (stream.live) "A live stream" else "A stream" + (stream.height?.let { ", ${it}p" } ?: ""))
            onStage(if (stream.live) "live" else "downloading")
            return saveStream(job, stream, cut, want, dir, headers, asked, tried, onStage, onProgress, onLog, isCancelled)
        } catch (e: NotOurs) {
            onLog("${e.message}. Leaving it to yt-dlp")
            tried += listOf("stream", e.message.orEmpty())
            dir.deleteRecursively()
            return null
        } finally { finishing -= job.id }
    }

    private fun saveStream(job: LocalJobRecord, stream: Stream, cut: com.antharmaya.siphon.engine.stream.Cut?, want: Want, dir: File, headers: Map<String, String>, asked: Asked, tried: MutableList<List<String>>, onStage: (String) -> Unit, onProgress: (JobProgress) -> Unit, onLog: (String) -> Unit, isCancelled: () -> Boolean): LocalDownloadResult {
        val had = streams.bring(stream, dir, headers, asked, isCancelled, { job.id in finishing }, onLog) { now ->
            val left = if (now.percent != null && now.percent > 1 && now.perSecond > 0) now.bytes * (100 - now.percent) / now.percent / now.perSecond else null
            onProgress(if (stream.live) JobProgress(speed = SiphonFormatters.formatDuration(now.seconds).ifEmpty { "0:00" }, done = now.bytes) else JobProgress(percent = now.percent, speed = speedLabel(now.perSecond, 1), done = now.bytes, eta = left))
        }
        if (stream.live) onStage("downloading")
        onLog("[Merger] Putting ${had.seconds.toInt()} seconds together")
        val plan = StreamJoin.plan(dir, stream).let { if (want.soundOnly) StreamJoin.soundOf(it) else it }.let { cut?.after(it) ?: it }
        plan.steps.filter { it.isNotEmpty() }.forEach { runner.ffmpeg(it, job.id) }
        if (isCancelled()) throw InterruptedException("Paused or cancelled")
        val title = SiphonFormatters.sanitizeFilename(job.title.orEmpty().ifBlank { Streams.name(job.url) }).take(120)
        val name = ContainerNames.followBytes("$title${if (stream.seconds != null && had.missed >= 1) " (part)" else ""}.${plan.out.extension}", plan.out)
        requireMedia(plan.out, name)
        val saved = save(plan.out, name, null, asked.page, job.id)
        dir.deleteRecursively()
        val note = listOfNotNull("${had.seconds.toInt()} seconds", had.missed.toInt().takeIf { it > 0 }?.let { "$it missed" }, had.why?.replaceFirstChar { it.lowercase() }).joinToString(", ")
        tried += listOf("stream", note)
        return LocalDownloadResult(saved.name, listOf(saved), saved.sizeBytes ?: 0L, tried, JobChoice(source = "stream", kind = if (want.soundOnly) "audio" else "video", note = note))
    }

    fun cancelLook(lookId: String) {
        leftLooks += lookId
        listOf(lookId, "$lookId-e", "$lookId-g").forEach(runner::cancel)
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
                onLog("Post: $note")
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
        ytDlpLock.readLock().lock()
        val info = try { FoundFormats.parse(askVideo(url, withSignIn(url, headers), "inspect-${url.hashCode()}") { it + listOf("--dump-json", "--no-warnings", "--no-playlist", "--", url) }.out) } finally { ytDlpLock.readLock().unlock() }
        pageTitle = info.title
        items += FoundItem(kind = "video", source = "ytdlp", title = info.title, note = info.site, details = FoundDetails(duration = info.seconds, formats = info.formats))
        onLog("Found ${info.formats.size} format(s) via ${info.site ?: "yt-dlp"}")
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
            Picks.SONG -> { onStage("downloading"); return runYtdlp(job.copy(audioOnly = true), job.url, headers, false, tried, onStage, onProgress, onLog, isCancelled) }
            Picks.ITEM -> return bringItem(job, job.title, Picks.chosen(job.selectedFormat)?.first() == 2, tried, onStage, onProgress, onLog, isCancelled) ?: throw IOException(say(R.string.err_page_file))
            Picks.RECORDED -> { onStage("downloading"); return saveRecorded(job, onLog) }
            Picks.KEEP, Picks.KEEP_SIGNED -> return keepPage(job, Picks.kind(job.selectedFormat) == Picks.KEEP_SIGNED, onStage, onLog, isCancelled)
            Picks.PAGE -> { onStage("downloading"); return downloadPagePictures(job, headers, onProgress, onLog, isCancelled) }
            Picks.OPEN -> {
                val post = openWeb.read(job.url, if (job.pieces == null) OPEN_ALL else maxOf(OpenPosts.CAP, Picks.chosen(job.selectedFormat)?.max() ?: 0, job.pieces)) ?: throw IOException(say(R.string.err_post))
                onStage("downloading")
                return downloadOpenPost(job, post, tried, onProgress, onLog, isCancelled)
            }
            // From before Siphon had its own picture engine: that one numbered the pieces its own way, so all of them are taken.
            Picks.GALLERY -> { onStage("downloading"); return downloadPagePictures(job.copy(selectedFormat = Picks.PAGE, links = emptyList()), headers, onProgress, onLog, isCancelled) }
        }
        // The person picked where to take it from.
        val picked = job.takeFrom
        if (picked != null && picked != "best" && (job.takeVideo || !Songs.knows(job.url) && !Songs.knowsList(job.url))) { onStage("resolving"); ensureInitialized().getOrThrow(); return runYtdlp(job, picked, emptyMap(), false, tried, onStage, onProgress, onLog, isCancelled) }
        // A song its service plays only in its own app: where else it is, for the person to pick from.
        if (engine == LocalEngineMode.AUTO && Songs.knows(job.url)) {
            onStage("resolving")
            // Picked already: straight there, only the song's own name and cover are read again.
            val one = picked?.takeIf { it != "best" }
            if (one != null) ensureInitialized().getOrThrow()
            val found = if (one != null) runCatching { Songs.read(job.url, web) }.getOrNull().let { it ?: Song(job.title ?: say(R.string.sound), job.author.orEmpty(), null, job.thumb) }.let { s -> s to listOf(Copy(one, s.title, null, s.seconds, false, null)) } else runCatching { findSong(job.url, job.id) }.getOrNull()
            found?.let { (song, copies) ->
                val agreed = Picks.kind(job.selectedFormat) == Picks.SONG_BEST || job.takeFrom == "best"
                if (!agreed && job.takeFrom == null) throw FoundElsewhere(say(R.string.song_own_app), copies.take(4).map { it.place() })
                return bringSong(job, song, copies, headers, tried, onStage, onProgress, onLog, isCancelled)
            }
            if (isCancelled()) throw InterruptedException("Paused or cancelled")
        }
        if (engine == LocalEngineMode.AUTO && Songs.knowsList(job.url)) {
            onStage("resolving")
            val list = runCatching { Songs.readList(job.url, web) }.getOrNull()
            if (list != null && job.takeFrom == null && Picks.kind(job.selectedFormat) != Picks.SONG_BEST)
                throw FoundElsewhere(say(R.string.songs_own_app), listOf(com.antharmaya.siphon.model.Elsewhere("best", say(R.string.opt_songs, list.songs.size), say(R.string.opt_songs_line))))
            list?.let { return bringSongs(job, it, headers, tried, onStage, onProgress, onLog, isCancelled) }
        }
        // A share link stands for a post. A post whose page tells all of it is taken from there.
        if (engine == LocalEngineMode.AUTO && Follow.isShort(job.url)) {
            val there = follow.real(job.url)
            if (there != job.url) { onLog("That link leads to $there"); return executeJob(job.copy(url = there), onStage, onProgress, onLog, isCancelled) }
        }
        if (engine == LocalEngineMode.AUTO && !job.audioOnly && job.selectedFormat.isNullOrBlank() && Slides.tellAll(job.url)) {
            onStage("resolving")
            fromPictures(job, headers, tried, onStage, onProgress, onLog, isCancelled)?.let { return it }
        }
        if (Magnets.isOne(job.url)) { onStage("downloading"); return downloadTorrent(job, job.url, onStage, onProgress, onLog, isCancelled) }
        if (engine == LocalEngineMode.AUTO) {
            onStage("resolving")
            sites.address(job.url)?.let { a -> onStage("downloading"); return downloadAddress(job, a, onProgress, onLog, isCancelled) }
        }

        if (engine == LocalEngineMode.AUTO && XPostResolver.statusId(job.url) != null) {
            onStage("resolving")
            val t0 = System.currentTimeMillis()
            val post = runCatching { xResolver.resolve(job.url) }.getOrNull()
            val elapsed = String.format(java.util.Locale.ROOT, "%.1fs", (System.currentTimeMillis() - t0) / 1000.0)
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
                    onLog("The quick way failed (${e.message}); trying yt-dlp")
                }
            } else {
                tried += listOf("x", if (post == null) "not public or no media ($elapsed)" else "left to yt-dlp ($elapsed)")
            }
        }

        if (engine != LocalEngineMode.YTDLP) {
            onStage("resolving")
            val t0 = System.currentTimeMillis()
            var stream = Streams.left(workDir(job.id))
            val probe = probeDirect(job.url, headers) { stream = true }
            val elapsed = String.format(java.util.Locale.ROOT, "%.1fs", (System.currentTimeMillis() - t0) / 1000.0)
            if (probe != null && (probe.isDirectDownload || engine == LocalEngineMode.DIRECT)) {
                tried += listOf("direct", "${probe.mimeType} ($elapsed)")
                if (isTorrent(probe)) torrentAt(job.url, probe)?.let { m -> onStage("downloading"); return downloadTorrent(job, m, onStage, onProgress, onLog, isCancelled) }
                onLog("Downloading direct: ${probe.filename}")
                onStage("downloading")
                val saved = try { downloadDirectResumable(
                    jobId = job.id,
                    probe = probe,
                    headers = headers,
                    asked = askedFor(job.url, headers),
                    onProgress = onProgress,
                    isCancelled = isCancelled,
                ) } catch (e: NotWhole) {
                    // What the address gave isn't the file. There may be another way to it.
                    if (engine == LocalEngineMode.DIRECT) throw e
                    onLog("${e.message}. Trying another way")
                    null
                }
                if (saved != null) return LocalDownloadResult(
                    title = saved.name,
                    files = listOf(saved),
                    size = saved.sizeBytes ?: 0L,
                    tried = tried,
                    chosen = JobChoice(source = "direct", kind = "file", note = probe.mimeType),
                )
            } else {
                tried += listOf("direct", if (probe == null) "no response" else "web page (${probe.mimeType})")
                if (stream && engine == LocalEngineMode.AUTO) downloadStream(job, headers, tried, onStage, onProgress, onLog, isCancelled)?.let { return it }
            }
        }

        if (isCancelled()) throw InterruptedException("Paused or cancelled")

        if (engine == LocalEngineMode.AUTO && !job.audioOnly && job.selectedFormat.isNullOrBlank() && !YOUTUBE.containsMatchIn(job.url)) {
            val post = openWeb.read(job.url)
            tried += listOf("open", if (post == null) "no open format" else "${post.via}, ${post.pieces.size} piece(s)")
            // A post that is only a video is yt-dlp's first: it knows its qualities.
            if (post?.hasPictures == true) { onStage("downloading"); return downloadOpenPost(job, post, tried, onProgress, onLog, isCancelled) }
        }

        onStage("resolving")
        onLog("Initializing yt-dlp...")
        ensureInitialized().getOrThrow()

        return try {
            runYtdlp(job, job.url, headers, false, tried, onStage, onProgress, onLog, isCancelled)
        } catch (e: InterruptedException) {
            throw e
        } catch (e: Exception) {
            if (isCancelled()) throw e
            val why = ytdlpError(e)
            tried += listOf("ytdlp", why.take(110))
            // The page as a browser shows it, opened once and only when it is needed.
            val seen by lazy { eye.look(job.url, useInAppSignIn(), isCancelled) }
            // A page that is mostly writing is kept as a page, as the sheet offers it first; never a file it only links to.
            fun asPage(): LocalDownloadResult? {
                if (job.audioOnly || !job.selectedFormat.isNullOrBlank() || seen?.html?.let(Prose::isArticle) != true) return null
                if (isCancelled()) throw InterruptedException("Paused or cancelled")
                tried += listOf("page", "mostly writing")
                return keepPage(job.copy(selectedFormat = Picks.keep(com.antharmaya.siphon.model.Quick.KEEP_PDF)), false, onStage, onLog, isCancelled)
            }
            if (NO_VIDEO.containsMatchIn(why)) return asPage() ?: fromPictures(job, headers, tried, onStage, onProgress, onLog, isCancelled) ?: throw IOException(why)
            // The page refused; its official embed player, asked with the page as Referer, often doesn't.
            onLog("The page refused ($why). Looking for its official embed player...")
            val players = runCatching { embedFinder.discover(job.url) }.getOrDefault(emptyList())
                .ifEmpty { seen?.let { EmbedFinder.frames(it.url, it.html) }.orEmpty() }
                .filterNot { guard.inward(it, job.url) }
            if (players.isEmpty()) tried += listOf("embed", "no embed player found")
            for (player in players) {
                if (isCancelled()) throw InterruptedException("Paused or cancelled")
                onLog("Trying the embed player: $player")
                try {
                    return runYtdlp(job, player, forPlayer(player, job.url, headers), true, tried, onStage, onProgress, onLog, isCancelled)
                } catch (e2: InterruptedException) {
                    throw e2
                } catch (e2: Exception) {
                    tried += listOf("embed", ytdlpError(e2).take(110))
                }
            }
            if (tried.any { t -> FailureReason.isLocked(t.last()) }) {
                try { elsewhere(job, listOf(job.url) + players, headers, onStage, isCancelled) } catch (e3: IOException) { onLog("That copy didn't work either: ${ytdlpError(e3)}") }
                if (isCancelled()) throw InterruptedException("Paused or cancelled")
                throw IOException(tried.first { t -> FailureReason.isLocked(t.last()) }.last())
            }
            asPage()?.let { return it }
            fromPictures(job, headers, tried, onStage, onProgress, onLog, isCancelled)?.let { return it }
            // A page whose file waits behind a play or a download button.
            bringItem(job, null, false, tried, onStage, onProgress, onLog, isCancelled)?.let { return it }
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

    /** yt-dlp found nothing to play: the page may hold pictures. Null when it doesn't either. */
    private fun fromPictures(job: LocalJobRecord, headers: Map<String, String>, tried: MutableList<List<String>>, onStage: (String) -> Unit, onProgress: (JobProgress) -> Unit, onLog: (String) -> Unit, isCancelled: () -> Boolean): LocalDownloadResult? {
        if (job.audioOnly) return null
        openWeb.read(job.url)?.let { onStage("downloading"); return downloadOpenPost(job, it, tried, onProgress, onLog, isCancelled) }
        val seen = eye.look(job.url, useInAppSignIn(), isCancelled)
        if (isCancelled()) throw InterruptedException("Paused or cancelled")
        if (seen == null || PagePeek.isWall(seen.title, seen.url, job.url)) return null
        Wall.read(seen.html)?.let { w -> return bringAlbum(job, seen.title, album(job.url, w, LinkLooks.MAX_ENTRIES, isCancelled), tried, onStage, onProgress, onLog, isCancelled) }
        // A page's pictures are taken without asking only from a post: any other page shows pictures too.
        val links = slides(seen).map { it.url }.ifEmpty { contents(job.url, seen.html, seen.url)?.pictures.orEmpty() }.takeIf { it.isNotEmpty() && (PageContents.isPost(seen.url) || job.selectedFormat != null) } ?: return null
        onStage("downloading")
        tried += listOf("page", "${links.size} picture(s)")
        return downloadPagePictures(job.copy(title = job.title ?: seen.title, selectedFormat = null, links = links), headers, onProgress, onLog, isCancelled)
    }

    /** Every piece of an open post, or the ones picked. */
    private fun downloadOpenPost(job: LocalJobRecord, post: OpenPost, tried: MutableList<List<String>>, onProgress: (JobProgress) -> Unit, onLog: (String) -> Unit, isCancelled: () -> Boolean): LocalDownloadResult {
        val dir = workDir(job.id).apply { mkdirs() }
        val pieces = Picks.of(job.selectedFormat, post.pieces).filterNot { guard.inward(it.url, job.url) }
        val gone = OpenFetch(segmented).fetch(pieces, dir, job.url, isCancelled, onLog) { i, p ->
            val here = p.total?.takeIf { it > 0 }?.let { p.done.toDouble() / it } ?: 0.0
            onProgress(JobProgress(percent = ((i + here) * 100 / pieces.size).coerceIn(0.0, 100.0), speed = speedLabel(p.bytesPerSec, p.connections), done = p.done, total = p.total))
        }
        if (gone > 0) tried += listOf("open", "$gone of ${pieces.size} no longer there")
        return saveAll(job.copy(title = job.title ?: post.title, author = post.author), dir, "open", tried, onLog, named = post.via in setOf("mediawiki", "iiif"))
    }

    /** What a post left in [dir]: each file checked, then saved under a name that says who made it. */
    private fun saveAll(job: LocalJobRecord, dir: File, source: String, tried: MutableList<List<String>>, onLog: (String) -> Unit, /** Each piece has a good name of its own, as a page of a book does. */ named: Boolean = false): LocalDownloadResult {
        val by = job.author?.let(SiphonFormatters::sanitizeFilename)?.takeIf { it.isNotBlank() }
        val (good, bad) = dir.listFiles().orEmpty().filter { it.isFile && !it.name.endsWith(".part") && !it.name.endsWith(".part.json") }.sortedWith(if (source == "open") compareBy { it.name } else compareBy({ it.name.length }, { it.name })).let { all ->
            all.mapIndexed { i, f -> f to ContainerNames.followBytes(if (source == "open") OpenFetch.nameOf(f) else f.name, f).let { n -> if (named) n else choices().pieceName(n, job.title, by, i + 1, all.size) } }
        }.partition { (f, n) -> OutputCheck.inspect(f, n).ok }
        bad.forEach { (f, n) -> onLog("Left out, not a real file: $n (${OutputCheck.inspect(f, n).reason})") }
        if (good.isEmpty()) throw IOException("Not saved, the download isn't valid media: ${bad.firstOrNull()?.let { (f, n) -> OutputCheck.inspect(f, n).reason }}")
        val saved = good.map { (f, n) -> save(f, n, null, job.url, job.id) }
        dir.deleteRecursively()
        tried += listOf(source, "${saved.size} file(s)")
        return LocalDownloadResult(job.title ?: saved[0].name, saved, saved.sumOf { it.sizeBytes ?: 0L }, tried, JobChoice(source = source, kind = "image", note = "${saved.size} file(s)"))
    }

    /** Downloads that go straight below; a job's own parts carry its id and a number. */
    val belowIds: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    private fun save(file: File, name: String, mime: String?, url: String, id: String): SavedFileRef =
        if (belowIds.any { id == it || id.startsWith("$it-") }) com.antharmaya.siphon.data.Below.keep(context, file, name, mime) else MediaStoreSaver.saveFileToDownloads(context, file, name, mime, choices().folder(mime ?: MediaStoreSaver.guessMimeType(name), name, url))

    /** Beside the phone's shared storage, where a finished file can be moved into Downloads at once; inside the app when there is none. */
    private val workshop: File by lazy { (if (android.os.Build.VERSION.SDK_INT >= 30) context.getExternalFilesDir("work") else null) ?: File(context.filesDir, "work") }
    private fun workDir(id: String) = File(workshop, id)

    /** Unfinished files outlive a pause and a restart, but not their job. */
    fun forget(id: String) {
        workDir(id).deleteRecursively()
        File(context.filesDir, "parts").listFiles { f -> f.name.startsWith(id) }?.forEach { it.deleteRecursively() }
    }

    fun keepOnly(ids: Set<String>) {
        workshop.listFiles()?.filter { it.name !in ids }?.forEach { it.deleteRecursively() }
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
        isCancelled: () -> Boolean,
        song: Song? = null,
    ): LocalDownloadResult {
        // What's already here stays: yt-dlp finds its unfinished files and carries on from them.
        val workDir = workDir(job.id).apply { mkdirs() }
        run {
            val args = mutableListOf<String>()
            val choice = choices()
            if (choice.limitKb > 0) args += listOf("-r", "${choice.limitKb}K")
            if (choice.subtitles && !job.audioOnly) args += listOf("--write-subs", "--embed-subs", "--sub-langs", "${java.util.Locale.getDefault().toLanguageTag().substringBefore('-')}.*,en.*,-live_chat")
            args += listOf("-o", File(workDir, choice.template).absolutePath)
            args += listOf("--newline")
            args += listOf("--no-mtime")
            args += listOf("--continue")
            // Each connection would keep to the limit by itself, so with a limit there is one.
            args += listOf("-N", if (choice.limitKb > 0) "1" else "4")

            if (!job.playlist) {
                args += listOf("--no-playlist")
            }

            if (job.audioOnly) {
                args += listOf("-x")
                args += listOf("--audio-format", "m4a")
                // Sound that is an m4a already is saved as it came; anything else would be squeezed a second time.
                if (job.selectedFormat.isNullOrBlank() || job.selectedFormat in PSEUDO_FORMATS) args += listOf("-f", "ba[ext=m4a]/ba/b")
                args += listOf("--audio-quality", "0")
                if (!job.selectedFormat.isNullOrBlank() && job.selectedFormat !in PSEUDO_FORMATS) {
                    args += listOf("-f", job.selectedFormat)
                }
            } else if (!job.selectedFormat.isNullOrBlank() && job.selectedFormat !in PSEUDO_FORMATS) {
                args += listOf("-f", formatArg(job.selectedFormat))
            } else {
                when (SiphonPreset.fromId(job.preset)) {
                    SiphonPreset.FIT -> args += PhoneFit.args(PhoneFit.of(context))
                    SiphonPreset.BEST -> args += listOf("-f", "bv*+ba/b")
                    SiphonPreset.COMPAT -> {
                        args += listOf("-f", "bv*[vcodec^=avc1]+ba[acodec^=mp4a]/b[ext=mp4]/b")
                        args += listOf("--merge-output-format", "mp4")
                    }
                    SiphonPreset.SMALL -> args += listOf("-f", "bv*[height<=720]+ba/b[height<=720]/b")
                    SiphonPreset.ARCHIVE -> {
                        args += listOf("-f", "bv*+ba/b")
                        args += listOf("--write-subs")
                        args += listOf("--embed-subs")
                        args += listOf("--embed-metadata")
                        args += listOf("--embed-thumbnail")
                    }
                }
            }

            if (job.sponsorBlock) {
                // What the setting says and no more: its other lists take openings and endings off, and a song lost its last 20 seconds.
                args += listOf("--sponsorblock-remove", "sponsor")
            }
            if (!job.section.isNullOrBlank()) {
                args += listOf("--download-sections", "*${job.section.trim()}")
            }

            // Read already, while the person was looking at it? Then it starts at once.
            val known = if (target == job.url && !job.playlist && YOUTUBE.containsMatchIn(target)) (ahead.take(target, headers, isCancelled) ?: readQuickly(target, headers, job.id)) else null
            val tStart = System.currentTimeMillis()
            var parts = PartProgress()
            var begun = false
            args += listOf("--no-warnings", "--progress-template", "download:$PROGRESS")
            fun go(from: List<String>) = askVideo(target, headers, job.id, isCancelled, onLog, patient = true, onLine = { line ->
                val p = progressOf(line)
                // Said when it is so: before this the site is still being asked.
                if (!begun && (p != null || line.startsWith("[download] Destination:"))) { begun = true; onStage("downloading") }
                if (p == null) { parts.hear(line); if (line.isNotBlank()) onLog(line) } else onProgress(p.copy(percent = p.percent?.let(parts::whole)))
            }) { args + it + from }
            fun all() { ytDlpLock.readLock().lock(); try {
                if (known == null || !known.exists()) go(listOf("--", target)) else try {
                    onLog("Already read")
                    go(listOf("--load-info-json", known.path))
                } catch (e: IOException) {
                    if (isCancelled()) throw e
                    onLog("That answer is out of date (${ytdlpError(e)}). Reading it again")
                    go(listOf("--", target))
                } finally { known.delete() }
            } finally { ytDlpLock.readLock().unlock() } }
            try { all() } catch (e: IOException) {
                // Sites change, and yt-dlp is mended within a day or two. That is worth a look before giving up.
                if (isCancelled() || !YtDlpUpdatePolicy.mayHelp(ytdlpError(e)) || !renew()) throw e
                onLog("The site has changed, and there is a newer yt-dlp. Trying with that")
                parts = PartProgress()
                all()
            }
            val elapsed = String.format(java.util.Locale.ROOT, "%.1fs", (System.currentTimeMillis() - tStart) / 1000.0)
            tried += listOf(if (viaEmbed) "embed" else "ytdlp", "ok ($elapsed)")

            val asSong = Picks.kind(job.selectedFormat) == Picks.SONG
            val outputs = workDir.listFiles()
                ?.filter { it.isFile && !it.name.endsWith(".part") && !it.name.endsWith(".ytdl") }
                ?.sortedByDescending { it.length() }
                .orEmpty()
                .let { all -> if (asSong && all.isNotEmpty()) listOf(dress(all[0], job, song)) else all }

            if (outputs.isEmpty()) {
                throw IOException("yt-dlp finished with no output files")
            }

            // The name follows the bytes (yt-dlp can name an MP4 section clip .mkv); then every file
            // is checked under that name before any is saved.
            val named = outputs.map { f -> f to ContainerNames.followBytes(if (asSong) Songs.fileName(Song(job.title.orEmpty(), job.author.orEmpty()).name) + "." + f.extension else f.name, f) }
            named.forEach { (f, name) -> requireMedia(f, name) }
            onStage("uploading")
            val savedRefs = named.map { (f, name) ->
                save(f, name, null, job.url, job.id)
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
        listOf(jobId, "$jobId-g").forEach(runner::cancel)
    }

    private fun downloadDirectResumable(
        jobId: String,
        probe: DirectProbe,
        headers: Map<String, String>,
        asked: Asked,
        onProgress: (JobProgress) -> Unit,
        isCancelled: () -> Boolean,
        /** Opens a file that is stored locked (MEGA). */
        key: ByteArray? = null,
    ): SavedFileRef {
        val partsDir = File(context.filesDir, "parts").apply { mkdirs() }
        val partFile = File(partsDir, "$jobId.part")
        // Adaptive multi-connection with work-stealing; checkpoints to <part>.json so a pause
        // (or the app being killed) resumes every segment where it stopped.
        segmented.download(probe.finalUrl, partFile, headers, isCancelled, asked) { p ->
            val pct = p.total?.takeIf { it > 0L }?.let { (p.done * 100.0 / it).coerceIn(0.0, 100.0) }
            val eta = if (p.total != null && p.bytesPerSec > 0) (p.total - p.done).toDouble() / p.bytesPerSec else null
            val spans = p.spans
            if (spans != null && p.total != null && com.antharmaya.siphon.model.Insides.isWatched(jobId)) com.antharmaya.siphon.model.Insides.show(jobId, com.antharmaya.siphon.model.Inside(
                map = com.antharmaya.siphon.model.Insides.spans(p.total, spans),
                now = spans.map { (it.second * com.antharmaya.siphon.model.Insides.CELLS / p.total.coerceAtLeast(1)).toInt() }.toSet(),
                says = sayMany(R.plurals.over_connections, p.connections),
                numbers = listOfNotNull(
                    say(R.string.num_arrived) to say(R.string.n_of_n, SiphonFormatters.formatBytes(p.done), SiphonFormatters.formatBytes(p.total)), say(R.string.num_coming_in) to "${SiphonFormatters.formatBytes(p.bytesPerSec)}/s",
                    eta?.let { say(R.string.num_left) to SiphonFormatters.formatDuration(it) }, say(R.string.num_from) to SiphonFormatters.host(probe.finalUrl), say(R.string.num_kind) to probe.mimeType,
                ),
            ), p.bytesPerSec)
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
        if (key != null) {
            val open = File(partsDir, "$jobId.open")
            Mega.unlock(partFile, open, key, isCancelled)
            SegmentedDownloader.stateFile(partFile).delete()
            if (!open.renameTo(partFile)) throw IOException(say(R.string.err_room))
        }
        val name = ContainerNames.followBytes(probe.filename, partFile)
        val mime = if (name == probe.filename) probe.mimeType else null // renamed: guess from the real name
        requireMedia(partFile, name)
        val saved = save(partFile, name, mime, asked.page, jobId)
        partFile.delete()
        SegmentedDownloader.stateFile(partFile).delete()
        return saved
    }

    companion object {
        /** yt-dlp's progress in one line we can read: what's here, of how much, how fast, how long yet. */
        private const val MARK = "siphon-progress"
        private const val PROGRESS = "$MARK %(progress.downloaded_bytes)s %(progress.total_bytes,progress.total_bytes_estimate)s %(progress.speed)s %(progress.eta)s %(progress._percent)s"

        internal fun progressOf(line: String): JobProgress? {
            if (!line.trimStart().startsWith(MARK)) return null
            val n = line.trim().split(' ').drop(1).map { it.toDoubleOrNull() }
            val (done, total, speed, eta) = List(4) { n.getOrNull(it) }
            val percent = if (done != null && total != null && total > 0) done * 100 / total else n.getOrNull(4)
            return JobProgress(percent = percent?.coerceIn(0.0, 100.0), speed = speed?.takeIf { it > 0 }?.let { "${SiphonFormatters.formatBytes(it.toLong())}/s" }, done = done?.toLong(), total = total?.toLong(), eta = eta?.takeIf { it > 0 })
        }

        /**
         * A format id from the review sheet gets the best audio added; a whole selector (the
         * sniffer's quality sheet sends e.g. `bv*[height<=720]+ba/b[height<=720]/b`) goes as is.
         */
        fun formatArg(selected: String): String =
            if (selected.any { it in "[]/+" }) selected else "$selected+bestaudio/best"

        /** Format id meaning "every photo and video of the X post". */
        const val X_ALL = Picks.X
        private val PSEUDO_FORMATS = setOf("direct", Picks.X, Picks.PAGE, Picks.GALLERY, Picks.OPEN, Picks.SONG, Picks.SONG_BEST)

        /** How long an open format gets to answer before the engines are started too. */
        private const val HEAD_START_MS = 900L

        /** "Get everything" on a long book or category still ends somewhere. */
        private const val OPEN_ALL = 5_000

        private val OpenPost.hasPictures get() = pieces.any { it.kind == "image" }
        private fun OpenPost.look() = LinkLook.Post(title, pieces.map { Piece(it.url, it.preview ?: it.url.takeIf { _ -> it.kind == "image" }, it.kind != "image") }, author = author, engine = Picks.OPEN, truncated = truncated)

        private val YOUTUBE = Regex("""^https?://(?:[\w-]+\.)?(?:youtube(?:-nocookie)?\.com|youtu\.be)/""", RegexOption.IGNORE_CASE)
        /**
         * YouTube without its puzzle: three times as fast. Which of YouTube's players still answers that way changes
         * every few months, so yt-dlp is left to choose: it does when it has no JavaScript to work with.
         */
        private const val ALBUM_PAGES = 20
        private val PLAYER = Regex("""<video\b|<audio\b|class="[^"]*\b(player|plyr|jwplayer|video-js)\b""", RegexOption.IGNORE_CASE)
        private val CAME = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
        /** Bytes. The smallest real pictures on pages are a few hundred. */
        private const val DOT = 120L
        /** How long one download waits, all in all, for a site that asks to be left alone. */
        private const val REST_MS = 25 * 60_000L
        private val QUICK = listOf("--no-js-runtimes", "--extractor-args", "youtube:player_skip=js,configs")
        private val ONE_VIDEO = Regex("""/(reels?|tv|videos?|watch|shorts|clips?)/""")
        /** Sites whose posts hold pictures and videos together; yt-dlp only speaks of the videos. */
        private val MIXED = Regex("""(^|\.)(instagram|threads|facebook|tumblr|reddit|vk|weibo|xiaohongshu|newgrounds)\.\w+$""")

        /** The site's extractor says the post has no video: an answer, not a refusal to work around. */
        private val NO_VIDEO = Regex(
            """no video could be found|there'?s no video|does not (contain|have) (a |any )?video|""" +
                """no (video|media) (formats? )?(was |were )?found""",
            RegexOption.IGNORE_CASE,
        )
    }
}
