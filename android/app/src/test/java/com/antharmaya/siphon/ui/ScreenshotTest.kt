package com.antharmaya.siphon.ui

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.antharmaya.siphon.data.Face
import com.antharmaya.siphon.data.FaceState
import com.antharmaya.siphon.data.Kept
import com.antharmaya.siphon.data.LibraryItem
import com.antharmaya.siphon.data.SiphonPrefs
import com.antharmaya.siphon.data.SiphonUiState
import com.antharmaya.siphon.engine.PagePeek
import com.antharmaya.siphon.model.BoxStatus
import com.antharmaya.siphon.model.HomeFeed
import com.antharmaya.siphon.model.HomeItem
import com.antharmaya.siphon.model.JobOrigin
import com.antharmaya.siphon.model.JobProgress
import com.antharmaya.siphon.model.LinkLook
import com.antharmaya.siphon.model.SavedFileRef
import com.antharmaya.siphon.model.UnifiedJob
import com.antharmaya.siphon.ui.app.ChooseScreen
import com.antharmaya.siphon.ui.app.ConnectionsScreen
import com.antharmaya.siphon.ui.app.GroupScreen
import com.antharmaya.siphon.ui.app.HomeScreen
import com.antharmaya.siphon.ui.app.JobScreen
import com.antharmaya.siphon.ui.app.LibraryScreen
import com.antharmaya.siphon.ui.app.LookScreen
import com.antharmaya.siphon.ui.app.PairScreen
import com.antharmaya.siphon.ui.app.ViewerScreen
import com.antharmaya.siphon.ui.engine.Journey
import com.antharmaya.siphon.ui.engine.MarkState
import com.antharmaya.siphon.ui.engine.StreamMark
import com.antharmaya.siphon.ui.engine.Streams
import com.antharmaya.siphon.ui.theme.LocalFrozenTime
import com.antharmaya.siphon.ui.theme.Look
import com.antharmaya.siphon.ui.theme.Motion
import com.antharmaya.siphon.ui.theme.Night
import com.antharmaya.siphon.ui.theme.SiphonTheme
import com.github.takahirom.roborazzi.captureRoboImage
import androidx.compose.ui.graphics.asImageBitmap
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate

/** Draws the real screens to build/screens/ at a 390 dp phone, to be looked at before a build goes out. */
@OptIn(coil3.annotation.DelicateCoilApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w390dp-h844dp-xhdpi")
class ScreenshotTest {
    internal val prefs get() = SiphonPrefs(ApplicationProvider.getApplicationContext())

    private fun shoot(name: String, at: Float = .9f, look: Look = Look(), photos: Boolean = false, content: @Composable () -> Unit) =
        captureRoboImage("build/screens/$name.png") {
            CompositionLocalProvider(LocalFrozenTime provides at) { SiphonTheme(if (photos) look.copy(motion = Motion.STILL) else look) { Box(Modifier.fillMaxSize()) { content() } } }
        }

    /** Real picture files through the real loader, decoded on the spot so the shot has them. */
    private fun photo(n: Int): String {
        val f = java.io.File(ApplicationProvider.getApplicationContext<Application>().cacheDir, "p$n.png")
        val b = android.graphics.Bitmap.createBitmap(640, 360, android.graphics.Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(b)
        val p = android.graphics.Paint(1)
        fun hill(col: Long, vararg y: Float) { p.color = col.toInt(); c.drawPath(android.graphics.Path().apply { moveTo(0f, 360f); y.forEachIndexed { i, v -> lineTo(640f * i / (y.size - 1), v) }; lineTo(640f, 360f); close() }, p) }
        val (sky, sun, near, far) = listOf(listOf(0xFFF0A35E, 0xFFFFE2A6, 0xFF3A2A5E, 0xFFB5566A), listOf(0xFF7EC8E3, 0xFFFFFFFF, 0xFF14532D, 0xFF3E8E5A), listOf(0xFFF6D5C3, 0xFFFF7D5C, 0xFF31406B, 0xFF8A7FB0))[n % 3]
        c.drawColor(sky.toInt()); p.color = sun.toInt(); c.drawCircle(450f - n * 40, 110f, 56f, p)
        hill(far, 230f, 100f, 220f, 130f, 260f); hill(near, 300f, 210f, 310f, 240f, 290f)
        f.outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        return f.toURI().toString()
    }

    @org.junit.Before
    fun loader() = coil3.SingletonImageLoader.setUnsafe(coil3.ImageLoader.Builder(ApplicationProvider.getApplicationContext<Application>()).coroutineContext(kotlinx.coroutines.Dispatchers.Unconfined).build())

    private val now = LocalDate.now().toString() + "T08:00:00"
    private fun job(
        id: String, title: String, status: String, stage: String? = null, error: String? = null, progress: JobProgress? = null, group: String? = null, index: Int? = null,
        size: Long? = null, audio: Boolean = false, file: SavedFileRef? = null, tried: List<Pair<String, String>> = emptyList(), logs: List<String> = emptyList(),
    ) = UnifiedJob(
        origin = JobOrigin.LOCAL, key = id, id = id, url = "https://vimeo.com/$id", status = status, stage = stage, title = title, subtitleSource = "On device", preset = "best",
        audioOnly = audio, found = emptyList(), tried = tried, chosen = null, progress = progress, size = size, remote = emptyList(), savedFiles = listOfNotNull(file), boxFiles = emptyList(),
        logs = logs, added = now, finished = if (status == "done") now else null, category = null, tags = emptyList(), error = error, groupId = group, groupTitle = group?.let { "Open movie talks" }, groupIndex = index,
    )
    private fun file(n: String, m: String) = SavedFileRef(n, "content://media/$n", "", m, 1)

    internal val arriving = job("a", "The open movies exhibition", "active", "downloading", progress = JobProgress(64.0, "3.1 MB/s · 4 connections", 64_000_000, 100_000_000, 52.0))
    internal val locked = job("b", "Private clip", "error", error = "ERROR: [vimeo] 123: This video is private. Use --cookies", tried = listOf("ytdlp" to "x", "embed" to "y"))
    internal val group = listOf(
        job("g1", "Part one", "done", size = 88_000_000, group = "g", index = 1), job("g2", "Part two: lighting the big scene", "active", "downloading", progress = JobProgress(38.0), group = "g", index = 2),
        job("g3", "Part three", "pending", "queued", group = "g", index = 3),
    )
    internal val saved = listOf(
        job("c", "Top 5 AI Breakthroughs of November [B4VNA5cZfNo].mp4", "done", size = 241_000_000), job("d", "1706.03762v7.pdf", "done", size = 2_215_244, file = file("1706.03762v7.pdf", "application/pdf")),
        job("e", "Long interview", "done", size = 38_000_000, audio = true), job("f", "Night walk", "done", size = 9_000_000),
    )

    @Composable
    internal fun home(jobs: List<UnifiedJob>, rising: Float? = null, looking: Set<String> = emptySet(), onMark: (Offset, Float) -> Unit = { _, _ -> }) = HomeScreen(HomeFeed.of(jobs), null, Night.Good, false, rememberLazyGridState(), rising, onMark, {}, {}, {}, {}, {}, looking) {}

    @Test fun home() = shoot("home") { home(listOf(arriving, locked) + saved) }
    @Test fun homeGroup() = shoot("home-group") { home(group + job("p", "Paused one", "paused", progress = JobProgress(40.0)) + job("x", "Gone", "error", error = "HTTP Error 404: Not Found") + saved) }
    @Test fun homeList() = shoot("home-list", look = Look(home = com.antharmaya.siphon.ui.theme.HomeStyle.LIST)) { home(listOf(arriving, locked) + saved) }
    @Test fun homeEmpty() = shoot("home-empty") { home(emptyList()) }
    @Test fun jobArriving() = shoot("job") { job(arriving) }
    @Test fun jobAsking() = shoot("job-asking") { job(arriving.copy(stage = "resolving", progress = null)) }
    @Test fun jobJoining() = shoot("job-joining") { job(arriving.copy(logs = listOf("[Merger] Merging formats into x"))) }
    @Test fun jobSaving() = shoot("job-saving") { job(arriving.copy(stage = "uploading", progress = JobProgress(100.0))) }
    @Test fun jobDoubted() = shoot("job-doubted") { job(arriving.copy(status = "error", stage = "failed", progress = null, error = "[youtube] x: Sign in to confirm you\u2019re not a bot. Use --cookies")) }
    @Test fun lookDoubted() = shoot("look-doubted") { look(LinkLook.Doubted) }
    @Test fun jobNeeds() = shoot("job-needs", 2.4f) { job(locked) }
    @Test fun jobDone() = shoot("job-done") { job(saved[0].copy(savedFiles = listOf(file("a.mp4", "video/mp4")))) }
    @Test fun groupScreen() = shoot("group") { GroupScreen(HomeItem.Many("g", "Open movie talks", group), {}, {}, {}, {}, {}, {}) }

    @Composable
    internal fun job(j: UnifiedJob) = JobScreen(j, false, { emptyList() }, {}, {}, {}, {}, {}, {}, {}, {}, {})

    internal val list = LinkLook.Collection("Open movie talks", "YoutubeTab", (1..11).map { LinkLook.Entry(it, "https://video.example/$it", if (it % 3 == 0) "Lighting the big scene, part $it" else "Talk $it", 300.0 + it * 60) }, false)

    @Composable
    internal fun look(result: LinkLook) = LookScreen("https://www.youtube.com/watch?v=1", emptyMap(), "zz", prefs, SiphonUiState(), { _, _, _ -> result }, { PagePeek.Peek("The open movies exhibition", null, null) }, {}, {}, {}, { _, _ -> })

    @Test fun lookVideo() = shoot("look") { look(LinkLook.Single("The open movies exhibition", 280.0, "Youtube")) }
    @Test fun looking() = shoot("looking") { look(LinkLook.Looking) }
    @Test fun lookList() = shoot("look-list") { look(list) }
    @Test fun lookFile() = shoot("look-file") { look(LinkLook.File("yt-dlp.tar.gz", "application/gzip", 6_048_678)) }
    /** A link that can't give its file says why and where the same thing is; nothing comes until a row is tapped. */
    @Test fun elsewhere() = shoot("elsewhere", photos = true) {
        val e = com.antharmaya.siphon.model.Elsewhere("https://www.youtube.com/watch?v=1", "KALYANI (Remix)", "ARJN", 269.0)
        job(arriving.copy(status = "error", stage = "elsewhere", title = "KALYANI (with Shreya Ghoshal) - Remix", progress = null, thumb = photo(2), error = "This song only plays in its own app.", elsewhere = listOf(e, e.copy(title = "KALYANI (with Shreya Ghoshal) Official Music Video", by = "MONEY VERSE RECORDS and ARJN", seconds = 288.0))))
    }
    /** An album of a site nobody taught Siphon: what stands behind each small picture is said before anything is picked. */
    @Test fun chooseAlbum() = shoot("choose-album", photos = true) {
        val kinds = listOf("video" to 192.0, "picture" to null, "video" to 48.0, "picture" to null, "picture" to null, "file" to null, "video" to null, "picture" to null, "sound" to 211.0, "picture" to null, "video" to 3725.0, "picture" to null, "piece" to null)
        ChooseScreen(LinkLook.Collection("Coast trip", null, kinds.mapIndexed { i, (k, s) -> LinkLook.Entry(i + 1, "https://a.example/f/$i", "Coast ${i + 1}.${when (k) { "video" -> "mp4"; "picture" -> "jpg"; "file" -> "zip"; else -> "m4a" }}", s, thumb = photo(i % 5), size = 3_400_000L * (i + 1), kind = k) }, true, null, "pieces"), onClose = {}, onGet = {})
    }
    @Test fun choose() = shoot("choose") { ChooseScreen(list, onClose = {}, onGet = {}) }

    /** A channel as Vimeo lists it: titles, no pictures. Two have arrived, the rest are on their way. */
    @Test fun chooseLoading() = shoot("choose-loading", photos = true) {
        val names = listOf("FOLLOWING", "South of Bix", "Second Date.mp4") + (1..11).map { "The Non-Essentials - Episode $it: ${listOf("Keys", "Milk", "The Van")[it % 3]}" }
        val l = LinkLook.Collection("Foxy Muskrat/Briana Pozner", "Vimeo", names.mapIndexed { i, n -> LinkLook.Entry(i + 1, "https://vimeo.com/$i", n, null) }, false)
        ChooseScreen(l, FaceState(mapOf("https://vimeo.com/0" to Face("x", photo(0)), "https://vimeo.com/1" to Face("x", photo(1)), "https://vimeo.com/4" to Face("x", photo(2))), looking = (0..13).map { "https://vimeo.com/$it" }.toSet()), "on siphon-hub", {}, null, {}, {})
    }

    private fun hub(id: String, title: String?, status: String, stage: String, p: Double? = null) = job(id, title.orEmpty(), status, stage, progress = p?.let { JobProgress(it) }).copy(origin = JobOrigin.BOX, title = title, subtitleSource = "Box · siphon-hub")
    @Test fun homeHub() = shoot("home-hub", photos = true) { home(listOf(hub("1", "FOLLOWING", "active", "uploading", 100.0).copy(thumb = photo(1)), hub("2", "South of Bix", "pending", "queued").copy(thumb = photo(2)), saved[0].copy(thumb = photo(0)))) }
    @Test fun homeLooking() = shoot("home-looking", 1.3f) { home(listOf(arriving, saved[0]), looking = setOf(arriving.url)) }

    @Composable
    internal fun links(s: SiphonUiState) = ConnectionsScreen(prefs, s, {}, {}, {}, {}, {}, { _, _ -> })

    @Test fun connectionsAlone() = shoot("connections-none") { links(SiphonUiState(ytDlpVersion = "2026.12.18")) }
    @Test fun connectionsReady() = shoot("connections-ready") { links(SiphonUiState(boxPaired = true, boxConnected = true, boxStatus = BoxStatus(host = "siphon-hub", features = listOf("vault")))) }
    @Test fun connectionsLost() = shoot("connections-lost") { links(SiphonUiState(boxPaired = true, boxError = "timeout", boxSeenAt = 1_766_370_000_000, boxStatus = BoxStatus(host = "home-pc"))) }
    @Test fun pair() = shoot("pair") { PairScreen(prefs, {}, { _, _ -> Result.failure(Exception()) }, { _, _ -> Result.failure(Exception()) }, {}) }

    internal val items = listOf("Night walk.mp4" to "video/mp4", "Long interview.m4a" to "audio/mp4", "paper.pdf" to "application/pdf", "Mountain.jpg" to "image/jpeg", "Talk one.mp4" to "video/mp4", "tool.tar.gz" to "application/gzip", "Song.mp3" to "audio/mpeg", "Clip.webm" to "video/webm")
        .mapIndexed { i, (n, m) -> LibraryItem("content://x/$i", n, m, 1_000_000, System.currentTimeMillis() - i * 14_000_000L, n.substringBefore('.'), "vimeo.com", null, if (m.startsWith("video") || m.startsWith("audio")) 100_000L * (i + 1) else null) }

    @Test fun library() = shoot("library") { LibraryScreen(items, prefs, rememberLazyGridState(), {}, {}) { _, _ -> } }
    private val reads = listOf(
        LibraryItem("content://r/1", "Plans for the weekend.md", "text/markdown", 2_000, System.currentTimeMillis() - 60_000, "Plans for the weekend.md"),
        LibraryItem("content://r/2", "How rivers carve valleys.html", "text/html", 90_000, System.currentTimeMillis() - 3_600_000, "How rivers carve valleys", "example.org"),
        LibraryItem("content://r/3", "The open book.epub", "application/epub+zip", 4_000_000, System.currentTimeMillis() - 90_000_000, "The open book", "example.net"),
        LibraryItem("content://r/4", "Quarterly slides.pptx", "application/vnd.openxmlformats-officedocument.presentationml.presentation", 9_000_000, System.currentTimeMillis() - 200_000_000, "Quarterly slides"),
    )
    private val excerpts = mapOf(
        "content://r/1" to "Saturday: the hills early, before the heat. Sunday: the lake, and back by four so there is time to rest before the week.",
        "content://r/2" to "A river does most of its work in floods. Over thousands of years the water and the stones it carries cut down into the rock.",
    )
    @Test fun libraryReading() = shoot("library-reading") { LibraryScreen(items + reads, prefs, rememberLazyGridState(), {}, {}, excerpts = excerpts, kindAtFirst = LibraryItem.Kind.READ) { _, _ -> } }
    @Test fun libraryAllWithReading() = shoot("library-all-reading") { LibraryScreen(items + reads, prefs, rememberLazyGridState(), {}, {}, excerpts = excerpts) { _, _ -> } }
    private fun settings(name: String, part: com.antharmaya.siphon.ui.app.SettingsPart, look: Look = Look(), c: com.antharmaya.siphon.model.Choices = com.antharmaya.siphon.model.Choices()) = shoot(name, look = look, photos = true) {
        prefs.choices = c
        com.antharmaya.siphon.ui.app.SettingsScreen(look, {}, prefs, listOf(arriving.copy(thumb = photo(0)), saved[0].copy(thumb = photo(1)), saved[3].copy(thumb = photo(2))), "yt-dlp 2026.12.12", false, {}, {}, {}, {}, {}, part)
    }
    @Test fun settings() {
        settings("set-look", com.antharmaya.siphon.ui.app.SettingsPart.LOOK)
        settings("set-look2", com.antharmaya.siphon.ui.app.SettingsPart.LOOK, Look(com.antharmaya.siphon.ui.theme.Accent.PEACH, com.antharmaya.siphon.ui.theme.HomeStyle.GRID, com.antharmaya.siphon.ui.theme.Corners.SOFT, hand = com.antharmaya.siphon.ui.theme.Hand.LEFT, beside = com.antharmaya.siphon.ui.theme.Beside.BROWSER))
        settings("set-downloads", com.antharmaya.siphon.ui.app.SettingsPart.DOWNLOADS, c = com.antharmaya.siphon.model.Choices(atOnce = 4, limitKb = 2048, wifiOnly = true))
        settings("set-files", com.antharmaya.siphon.ui.app.SettingsPart.FILES, c = com.antharmaya.siphon.model.Choices(folders = com.antharmaya.siphon.model.Choices.Folders.KIND, names = com.antharmaya.siphon.model.Choices.Names.MAKER))
        settings("set-engines", com.antharmaya.siphon.ui.app.SettingsPart.ENGINES)
    }
    @Test fun homeGrid() = shoot("home-grid", look = Look(home = com.antharmaya.siphon.ui.theme.HomeStyle.GRID), photos = true) { home((listOf(arriving, locked) + saved).withPictures()) }

    private fun List<UnifiedJob>.withPictures() = mapIndexed { i, j -> j.copy(thumb = photo(i)) }
    @Test fun homePhotos() = shoot("home-photos", photos = true) { home((listOf(arriving, locked) + saved).withPictures()) }
    @Test fun groupPhotos() = shoot("home-group-photos", photos = true) { home((group + saved).withPictures()) }
    @Test fun jobPhotos() = shoot("job-photos", photos = true) { job(arriving.copy(thumb = photo(0))) }
    @Test fun lookPhotos() = shoot("look-photos", photos = true) { look(LinkLook.Single("The open movies exhibition", 280.0, "Youtube", photo(0))) }
    /** A torrent that is still arriving: its files are there, and what can be played says so. */
    @Test fun torrentFiles() = shoot("torrent-files") {
        val names = listOf("Out for a walk.mkv" to .81f, "Lift-off.mp4" to .1f, "Notes.txt" to 1f, "Cover.jpg" to 1f)
        torrent(names)
    }
    @Test fun torrentOneFile() = shoot("torrent-one") { torrent(listOf("Out for a walk, the whole afternoon.mkv" to .81f)) }

    @androidx.compose.runtime.Composable
    private fun torrent(names: List<Pair<String, Float>>) = JobScreen(
        arriving.copy(url = "magnet:?xt=urn:btih:dd8255ecdc7ca55fb0bbf81323d87062db1f6d1c", title = null, thumb = null, status = "active", stage = "downloading", progress = com.antharmaya.siphon.model.JobProgress(81.0, "5.1 MB/s", 2_600_000_000, 3_200_000_000, 120.0)),
        false, { emptyList() }, {}, {}, {}, {}, {}, {}, {}, {}, {},
        inside = com.antharmaya.siphon.model.Inside(map = List(160) { if (it % 9 == 4) .4f else 1f }, giversSay = "88 people, 88 giving right now",
            files = names.mapIndexed { n, (f, p) -> com.antharmaya.siphon.model.InnerFile(n, f, 3_200_000_000L / (n + 1), p, com.antharmaya.siphon.model.Turn.YES, if (f.endsWith("txt") || f.endsWith("jpg")) "" else f, p > .5f) }),
    )

    /** Real pictures in their own shapes, when there is a folder with some on this machine. */
    @Test fun mosaic() {
        val real = java.io.File(System.getProperty("user.home"), ".cache/siphon-wall").listFiles()?.filter { it.extension in setOf("jpg", "png", "webp") }?.sortedBy { it.name }.orEmpty()
        org.junit.Assume.assumeTrue(real.size > 12)
        val now = System.currentTimeMillis()
        val wall = real.mapIndexed { n, f ->
            val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }.also { android.graphics.BitmapFactory.decodeFile(f.path, it) }
            LibraryItem("file://${f.path}", f.name, if (n % 4 == 1) "video/mp4" else "image/jpeg", 1_000_000, now - n * 4_000_000L, f.nameWithoutExtension, durationMs = if (n % 4 == 1) 41_000L * (n + 1) else null, kept = Kept("https://vimeo.com/1", null, "file://${f.path}"), folder = "Camera", folderId = "1", shape = o.outWidth.toFloat() / o.outHeight)
        }
        listOf(2, 3, 4, 5).forEach { c -> prefs.libraryColumns = c; shoot("mosaic-$c", photos = true) { com.antharmaya.siphon.ui.app.AlbumScreen(com.antharmaya.siphon.data.Album("folder:1", "Camera", wall), prefs, {}, { _, _ -> }) { _, _ -> } } }
        prefs.libraryColumns = 3
        shoot("mosaic-folders", photos = true) { LibraryScreen(items, prefs, rememberLazyGridState(), {}, {}, phone = com.antharmaya.siphon.ui.app.PhoneSide(true, {}) { q, k -> com.antharmaya.siphon.ui.app.PhoneFolders(wall.mapIndexed { n, i -> listOf("Camera", "WhatsApp Video", "Screenshots", "Trip to the hills")[n % 4].let { i.copy(folder = it, folderId = it) } }, com.antharmaya.siphon.data.PhoneGallery.May.ALL, q, k, {}) {} }) { _, _ -> } }
    }
    @Test fun libraryPhotos() = shoot("library-photos", photos = true) { LibraryScreen(pics, prefs, rememberLazyGridState(), {}, {}) { _, _ -> } }
    @Test fun libraryArriving() = shoot("library-arriving", photos = true) { LibraryScreen(pics, prefs, rememberLazyGridState(), {}, {}, arriving = listOf(arriving.copy(thumb = photo(0)), arriving.copy(key = "a2", id = "a2", title = "Paused one", status = "paused", thumb = photo(1), progress = JobProgress(31.0)), arriving.copy(key = "a3", id = "a3", title = "Next in line", status = "pending", thumb = photo(2), progress = null))) { _, _ -> } }
    /** A video Android can't read a frame from still shows the picture its site gave it. */
    @Test fun libraryKept() = shoot("library-kept", photos = true) { LibraryScreen(items.map { it.copy(uri = "content://unreadable/${it.name}", kept = Kept("https://vimeo.com/1", null, photo(it.name.length))) }, prefs, rememberLazyGridState(), {}, {}) { _, _ -> } }
    private val pics get() = items.mapIndexed { i, x -> x.copy(uri = photo(i) + "?$i", mimeType = "image/png", name = "p$i.png") }
    @Test fun viewerPhoto() = shoot("viewer-photo", photos = true) { ViewerScreen(items.map { if (it.kind == LibraryItem.Kind.PHOTO) it.copy(uri = photo(1)) else it }, 3, {}, {}, {}, {}) }
    @Test fun viewerVideo() = shoot("viewer-video", photos = true) { ViewerScreen(items, 0, {}, {}, {}, {}) }

    // Gone from the web: the tag on the picture, the shelf on All, and the note under a title.
    private val webItems get() = pics.mapIndexed { i, x -> x.copy(url = "https://a.example/v/$i", way = if (i % 2 == 0) "ytdlp" else "keep") }
    private fun goneOf(l: List<LibraryItem>, vararg n: Int) = com.antharmaya.siphon.ui.app.GoneNow(n.associate { l[it].url!! to com.antharmaya.siphon.engine.Gone.Mark(true, 1_764_720_000_000L, 1_764_720_000_000L) })
    @Test fun libraryGone() = shoot("library-gone", photos = true) { val l = webItems; androidx.compose.runtime.CompositionLocalProvider(com.antharmaya.siphon.ui.app.LocalGone provides goneOf(l, 0, 3)) { LibraryScreen(l, prefs, rememberLazyGridState(), {}, {}) { _, _ -> } } }
    @Test fun viewerGone() = shoot("viewer-gone", photos = true) { val l = items.map { it.copy(url = "https://a.example/v/1", way = "ytdlp") }; androidx.compose.runtime.CompositionLocalProvider(com.antharmaya.siphon.ui.app.LocalGone provides goneOf(l, 0)) { ViewerScreen(l, 0, {}, {}, {}, {}) } }
    @Test fun viewerDetails() = shoot("viewer-details", photos = true) { val l = items.map { if (it.kind == LibraryItem.Kind.PHOTO) it.copy(uri = photo(1), url = "https://a.example/p/1", way = "keep") else it }; ViewerScreen(l, 3, {}, {}, {}, {}, detailsAtFirst = true) }
    @Test fun viewerVideoDetails() = shoot("viewer-video-details", photos = true) { val l = items.map { it.copy(url = "https://a.example/v/1", way = "ytdlp") }; androidx.compose.runtime.CompositionLocalProvider(com.antharmaya.siphon.ui.app.LocalGone provides goneOf(l, 0)) { ViewerScreen(l, 0, {}, {}, {}, {}, detailsAtFirst = true) } }
    // Make room: the card on a nearly full phone, then largest first with the copies kept twice picked.
    @Test fun roomOffer() = shoot("room-offer", photos = true) { LibraryScreen(webItems, prefs, rememberLazyGridState(), {}, {}, offer = { com.antharmaya.siphon.ui.app.RoomOffer(1_100_000_000L, 128_000_000_000L, 412_000_000L, {}, {}, androidx.compose.ui.Modifier.padding(horizontal = 20.dp)) }) { _, _ -> } }
    @Test fun room() = shoot("room", photos = true) { val l = webItems.mapIndexed { i, x -> x.copy(size = listOf(9, 120, 48, 1400, 300, 75, 640, 22)[i % 8] * 1_000_000L) }; LibraryScreen(l, prefs, rememberLazyGridState(), {}, {}, pickedAtFirst = setOf(l[1].uri), mode = com.antharmaya.siphon.ui.app.LibraryMode.ROOM) { _, _ -> } }
    // A while ago: alone, and beside the gone shelf.
    private fun agoItems() = webItems.mapIndexed { i, x -> if (i < 3) x.copy(savedAt = java.time.LocalDate.now().minusYears(1).atTime(12, 0).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()) else x }
    @Test fun libraryAgo() = shoot("library-ago", photos = true) { LibraryScreen(agoItems(), prefs, rememberLazyGridState(), {}, {}) { _, _ -> } }
    @Test fun libraryAgoGone() = shoot("library-ago-gone", photos = true) { val l = agoItems(); androidx.compose.runtime.CompositionLocalProvider(com.antharmaya.siphon.ui.app.LocalGone provides goneOf(l, 4, 5)) { LibraryScreen(l, prefs, rememberLazyGridState(), {}, {}) { _, _ -> } } }
    // The folder below: its header over the wall at the top, gone once the pictures are being looked through.
    private fun belowItems() = (pics + pics + pics).mapIndexed { n, i -> i.copy(uri = "file:///below/p$n", folder = listOf("Trips", null, "Family")[n % 3]) }
    @Test fun belowTop() = shoot("below-top", photos = true) { com.antharmaya.siphon.ui.app.BelowScreen(belowItems(), emptyList(), 3, {}, {}, {}, { _, _ -> }, { _, _, _ -> }, {}, {}, {}) }
    @Test fun belowPick() = shoot("below-pick", photos = true) { val l = belowItems(); com.antharmaya.siphon.ui.app.BelowScreen(l, emptyList(), 3, {}, {}, {}, { _, _ -> }, { _, _, _ -> }, {}, {}, {}, pickedAtFirst = l.take(2).map { it.uri }.toSet()) }
    @Test fun belowBin() = shoot("below-bin", photos = true) { val l = belowItems(); com.antharmaya.siphon.ui.app.BelowScreen(l.drop(3), l.take(3), 3, {}, {}, {}, { _, _ -> }, { _, _, _ -> }, {}, {}, {}, binAtFirst = true) }
    @Test fun belowEmpty() = shoot("below-empty") { com.antharmaya.siphon.ui.app.BelowScreen(emptyList(), emptyList(), 3, {}, {}, {}, { _, _ -> }, { _, _, _ -> }, {}, {}, {}) }
    @Test fun belowScrolled() = shoot("below-scrolled", photos = true) { com.antharmaya.siphon.ui.app.BelowScreen(belowItems(), emptyList(), 3, {}, {}, {}, { _, _ -> }, { _, _, _ -> }, {}, {}, {}, scrolledAtFirst = 3) }
    // A film standing still: "Save frame" joins the row; a playing one has no such button.
    @Test fun viewerFrame() = shoot("viewer-frame", photos = true) { ViewerScreen(items, 0, {}, {}, {}, {}, onFrame = { _, _ -> }) }
    // Keeping just the part: a stretch of a film, a piece of a picture; and the viewer's row on a picture.
    @Test fun trim() = shoot("trim", photos = true) {
        val frames = (0 until 8).map { android.graphics.BitmapFactory.decodeFile(java.io.File(java.net.URI(photo(it))).path).asImageBitmap() }
        com.antharmaya.siphon.ui.app.TrimScreen(items[0], 72_000, null, {}, { _, _ -> }, lengthAtFirst = 240_000, picturesAtFirst = frames)
    }
    @Test fun trimKeeping() = shoot("trim-keeping", photos = true) {
        val frames = (0 until 8).map { android.graphics.BitmapFactory.decodeFile(java.io.File(java.net.URI(photo(it))).path).asImageBitmap() }
        com.antharmaya.siphon.ui.app.TrimScreen(items[0], 72_000, .34f, {}, { _, _ -> }, lengthAtFirst = 240_000, picturesAtFirst = frames)
    }
    @Test fun crop() = shoot("crop", photos = true) {
        val shot = android.graphics.Bitmap.createBitmap(1080, 2400, android.graphics.Bitmap.Config.ARGB_8888).also { b ->
            val c = android.graphics.Canvas(b); val p = android.graphics.Paint(1); c.drawColor(0xFFF7F4EE.toInt())
            p.color = 0xFF1F1F1F.toInt(); c.drawRect(0f, 0f, 1080f, 96f, p); c.drawRect(0f, 2352f, 1080f, 2400f, p)
            p.color = 0xFFFFFFFF.toInt(); c.drawRoundRect(48f, 700f, 1032f, 1500f, 40f, 40f, p)
            p.color = 0xFF2A2621.toInt(); p.textSize = 60f; (0 until 7).forEach { c.drawText("Line ${it + 1} of the recipe", 110f, 820f + it * 95, p) }
        }
        com.antharmaya.siphon.ui.app.CropScreen(items[3], {}, {}, pictureAtFirst = shot, barsAtFirst = com.antharmaya.siphon.data.Cut.Part(0f, .04f, 1f, .98f))
    }
    @Test fun viewerCrop() = shoot("viewer-crop", photos = true) { ViewerScreen(pics.drop(3).take(1).map { it.copy(mimeType = "image/png") }, 0, {}, {}, {}, {}, onCrop = {}) }
    @Test fun stillOnline() = shoot("still-online") {
        val i = items[0].copy(url = "https://a.example/v/1", way = "ytdlp")
        val g = com.antharmaya.siphon.ui.app.GoneNow()
        androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.fillMaxSize().background(Night.Bg).padding(20.dp), androidx.compose.foundation.layout.Arrangement.spacedBy(16.dp)) {
            listOf(g, com.antharmaya.siphon.ui.app.GoneNow(looking = setOf(i.url!!)), com.antharmaya.siphon.ui.app.GoneNow(said = mapOf(i.url!! to com.antharmaya.siphon.engine.Gone.Answer.THERE)), com.antharmaya.siphon.ui.app.GoneNow(said = mapOf(i.url!! to com.antharmaya.siphon.engine.Gone.Answer.UNSURE))).forEach {
                androidx.compose.runtime.CompositionLocalProvider(com.antharmaya.siphon.ui.app.LocalGone provides it) { com.antharmaya.siphon.ui.app.StillOnline(i) }
            }
            com.antharmaya.siphon.ui.app.GoneNote(com.antharmaya.siphon.engine.Gone.Mark(true, 1_764_720_000_000L, 0))
        }
    }
    @Test fun subtitles() {
        fun cue(s: String) = androidx.media3.common.text.Cue.Builder().setText(s).build()
        listOf("subtitles" to "And that is how the light finds its way through the water", "subtitles-te" to "ఆ వెలుగు నీళ్లలోంచి ఇలా దారి వెతుక్కుంటుంది").forEach { (n, s) ->
            shoot(n, photos = true) { Box(Modifier.fillMaxSize()) { ViewerScreen(items, 0, {}, {}, {}, {}); com.antharmaya.siphon.ui.app.Subtitles(listOf(cue(s)), 16f / 9, androidx.compose.ui.unit.Dp(250f), false) } }
        }
        shoot("subtitles-large", photos = true) { com.antharmaya.siphon.ui.app.Subtitles(listOf(cue("Large, with the controls away")), 16f / 9, androidx.compose.ui.unit.Dp(0f), false, 1.7f) }
    }
    @Test fun viewerSong() = songs("viewer-song")
    @Test @Config(qualifiers = "w320dp-h640dp-xhdpi") fun viewerSongSmall() = songs("viewer-song-small")
    private fun songs(n: String) = shoot(n, photos = true) { ViewerScreen((1..3).map { LibraryItem("content://x/s$it", "s$it.m4a", "audio/mp4", 9_400_000, 0, "Asha Rao - Bad Times, the long version", "songs.example", durationMs = 334_000, by = "Asha Rao") }, 1, {}, {}, {}, {}) }
    @Test fun viewerSound() = shoot("viewer-sound", photos = true) { ViewerScreen(items, 1, {}, {}, {}, {}) }
    @Test fun viewerFile() = shoot("viewer-file") { ViewerScreen(items, 2, {}, {}, {}, {}) }

    /** The last frame of the opening and the first of Home must be the same mark in the same place, whatever sits above it. */
    @Test fun theOpeningLandsOnTheMark() {
        listOf("landing-a" to Journey.HOME - .001f, "landing-b" to null).forEach { (name, t) ->
            shoot(name, photos = true) {
                var at by remember { mutableStateOf<Pair<Offset, Float>?>(null) }
                Box(Modifier.fillMaxSize().padding(top = 37.dp)) { home(saved, t?.let(Journey::rise), onMark = { o, z -> at = o to z }) }
                at?.takeIf { t != null }?.let { (o, z) ->
                    Box(Modifier.fillMaxSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithCache { val j = Journey(size, o, z); onDrawBehind { with(j) { draw(t!!) } } })
                }
            }
        }
        val (a, b) = listOf("landing-a", "landing-b").map { javax.imageio.ImageIO.read(java.io.File("build/screens/$it.png")) }
        var off = 0
        for (x in 30..150) for (y in 90..210) {
            val p = java.awt.Color(a.getRGB(x, y))
            val q = java.awt.Color(b.getRGB(x, y))
            if (maxOf(kotlin.math.abs(p.red - q.red), kotlin.math.abs(p.green - q.green), kotlin.math.abs(p.blue - q.blue)) > 60) off++
        }
        org.junit.Assert.assertTrue("$off of 14641 pixels differ where the mark lands", off < 220)
    }

    private fun big(name: String, content: @Composable () -> Unit) = shoot(name, photos = true) {
        CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(2f, 1.6f)) { content() }
    }
    @Test fun bigText() {
        big("big-home") { home((listOf(arriving, locked) + saved).withPictures()) }
        big("big-job") { job(arriving.copy(thumb = photo(0))) }
        big("big-look") { look(LinkLook.Single("The open movies exhibition", 280.0, "Youtube", photo(0))) }
        big("big-links") { links(SiphonUiState(boxPaired = true, boxConnected = true, boxStatus = BoxStatus(host = "siphon-hub", features = listOf("vault")))) }
        big("big-library") { LibraryScreen(items, prefs, rememberLazyGridState(), {}, {}) { _, _ -> } }
        big("big-viewer") { ViewerScreen(items, 1, {}, {}, {}, {}) }
    }

    @Test @Config(qualifiers = "w844dp-h390dp-land-xhdpi") fun sideways() {
        shoot("land-home", photos = true) { home((listOf(arriving, locked) + saved).withPictures()) }
        shoot("land-job", photos = true) { job(arriving.copy(thumb = photo(0))) }
        shoot("land-look", photos = true) { look(LinkLook.Single("The open movies exhibition", 280.0, "Youtube", photo(0))) }
        shoot("land-library", photos = true) { LibraryScreen(items, prefs, rememberLazyGridState(), {}, {}) { _, _ -> } }
        shoot("land-viewer") { ViewerScreen(items, 1, {}, {}, {}, {}) }
        shoot("land-choose") { ChooseScreen(list, onClose = {}, onGet = {}) }
    }

    internal val sixPictures get() = LinkLook.Post("5 UI skills by actual design engineers every vibe coder should install.", (0..5).map { com.antharmaya.siphon.model.Piece("https://x/$it", photo(it)) })
    @Test fun lookPictures() = shoot("look-pictures", photos = true) { look(sixPictures) }
    /** The rings flowing, then closing: frames of one second, to look at the light's ends. */
    @Test fun ringsFlow() = listOf(.4f, 1.1f, 1.8f, 2.5f, 3.2f).forEach { t -> shoot("rings-$t", t) { look(LinkLook.Looking) } }
    @Test fun lookTrack() = shoot("look-track") { look(LinkLook.Single("Flickermood", 213.0, "Soundcloud", null, sound = true)) }
    @Test fun lookLocked() = shoot("look-locked") { look(LinkLook.Locked) }
    @Test fun lookEmpty() = shoot("look-empty") { look(LinkLook.Empty) }
    @Test fun lookFrame() = shoot("look-frame") { look(LinkLook.Offer("How to change the words in a photo", null, listOf(com.antharmaya.siphon.model.Option(com.antharmaya.siphon.model.Option.Kind.VIDEO, "Instruction video", "1:20", "https://v.example/embed/1", LinkLook.Single("Instruction video", 80.0, "Vid"), referer = "https://a.example/")))) }
    @Test fun lookArtist() = shoot("look-artist", photos = true) { look(sixPictures.copy(title = "Spring studies", author = "Lois van Baarle", truncated = true, engine = "gallery")) }
    @Test fun lookUnknown() = shoot("look-unknown") { look(LinkLook.Unknown) }
    @Test fun choosePictures() = shoot("choose-pictures", photos = true) { ChooseScreen(sixPictures.choices("https://x.com/a/status/1"), onClose = {}, onGet = {}) }

    @Test fun places() = shoot("places") { links(SiphonUiState(boxPaired = true, boxConnected = true, boxStatus = BoxStatus(host = "home-pc", clouds = listOf("drive", "google photos", "dropbox", "onedrive", "r2", "s3", "b2", "box", "mega").map { com.antharmaya.siphon.model.CloudRemote(it, it, it) }))) }
    /** The same places, their machine out of reach: grey, still there. */
    @Test fun placesAway() = shoot("places-away") { links(SiphonUiState(boxPaired = true, boxError = "timeout", boxSeenAt = 1_766_370_000_000, boxStatus = BoxStatus(host = "home-pc", clouds = listOf("drive", "dropbox", "onedrive").map { com.antharmaya.siphon.model.CloudRemote(it, it, it) }))) }
    @Test fun placesAll() = shoot("places-all") {
        androidx.compose.foundation.layout.Column(Modifier.background(Night.Bg).fillMaxSize().padding(20.dp)) { listOf(Night.Ink, Night.Muted).forEach { t -> com.antharmaya.siphon.ui.app.Places.colours.keys.chunked(5).forEach { r -> androidx.compose.foundation.layout.Row { r.forEach { com.antharmaya.siphon.ui.app.Ic(it, null, 60.dp, t, Modifier.padding(6.dp)) } } } } }
    }
    @Test fun qualities() = shoot("qualities") { com.antharmaya.siphon.ui.screens.Qualities(saved[0].copy(found = listOf(com.antharmaya.siphon.model.FoundItem(kind = "video", source = "ytdlp", title = "x", details = com.antharmaya.siphon.model.FoundDetails(duration = 280.0, formats = listOf(com.antharmaya.siphon.model.FormatOption(id = "1", ext = "webm", height = 2160, fps = 60.0, vcodec = "vp9", size = 880_000_000), com.antharmaya.siphon.model.FormatOption(id = "2", ext = "mp4", height = 1080, fps = 30.0, vcodec = "avc1.640028", acodec = "mp4a.40.2", size = 210_000_000, approx = true), com.antharmaya.siphon.model.FormatOption(id = "3", ext = "m4a", acodec = "mp4a.40.2", size = 4_000_000))))))) { _, _, _ -> } }
    @Test fun captured() = shoot("captured") {
        val m = com.antharmaya.siphon.model.SniffedMedia(url = "https://a.example/talk.mp4", kind = "mp4", mimeType = "video/mp4", title = "The open movies exhibition", headers = emptyMap())
        com.antharmaya.siphon.ui.screens.CaptureChoices(listOf(m, m.copy(url = "https://a.example/b.m3u8", title = "A second one, still being looked at")), mapOf(m.url to com.antharmaya.siphon.engine.CaptureInspector.Details(m, "MP4", 280.0, 24_000_000, emptyList())), {}, {})
    }

    /** The browser's actions in each of their states, one under the other. */
    @Test fun browserActions() = shoot("browser-actions") {
        @androidx.compose.runtime.Composable fun row(found: Int = 0, memory: Boolean = false, locked: Boolean = false, saving: com.antharmaya.siphon.ui.app.Written? = null, push: Boolean = false, keep: Boolean = false) =
            com.antharmaya.siphon.ui.app.BrowserActions(found, memory, locked, saving, false, false, {}, {}, {}, {}, {}, { }.takeIf { push }, onKeep = { }.takeIf { keep })
        androidx.compose.foundation.layout.Column(Modifier.background(Night.Bg).fillMaxSize()) {
            row(); row(keep = true); row(push = true); row(found = 2, memory = true, keep = true); row(locked = true)
            row(saving = com.antharmaya.siphon.ui.app.Written(0, null))
            row(saving = com.antharmaya.siphon.ui.app.Written(24_000_000, com.antharmaya.siphon.engine.page.PageRecording.Place(130.0, 724.0, false)))
        }
    }

    /** Every state side by side, at header size and large. */
    @Test fun marks() = shoot("marks", 1.3f) {
        androidx.compose.foundation.layout.Column { MarkState.entries.chunked(3).forEach { row -> androidx.compose.foundation.layout.Row { row.forEach { s -> Box(Modifier.padding(12.dp)) { StreamMark(s, 100.dp, progress = .64f, perStream = listOf(.9f, .6f, .35f, .1f)) } } } } }
    }

    /** The opening as it plays: one unbroken run from the edges, through the big mark, to the header. */
    @Test fun opening() = (System.getenv("OPENING_EVERY")?.toFloat()?.let { step -> generateSequence(0f) { it + step }.takeWhile { it < 2.9f }.toList() } ?: listOf(.45f, .9f, 1.35f, 1.7f, 1.85f, 2f, 2.15f, 2.35f, 2.55f)).forEach { t ->
        shoot("opening-%.3f".format(t), photos = true) {
            home((listOf(arriving, locked) + saved).withPictures(), if (t < Journey.HOME) Journey.rise(t) else null)
            if (t < Journey.HOME) Box(Modifier.fillMaxSize().graphicsLayer { alpha = 1 - Streams.phase(t, Journey.LEAVE + .12f, Journey.LEAVE + .4f) }.background(Night.Bg))
            if (t < Journey.HOME) Box(Modifier.fillMaxSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithCache {
                val j = Journey(size, Offset(45.dp.toPx(), 38.dp.toPx()), 50.dp.toPx())
                onDrawBehind { with(j) { draw(t) } }
            })
        }
    }
}
