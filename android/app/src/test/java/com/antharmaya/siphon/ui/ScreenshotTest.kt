package com.antharmaya.siphon.ui

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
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
import com.antharmaya.siphon.ui.app.YoursScreen
import com.antharmaya.siphon.ui.engine.Journey
import com.antharmaya.siphon.ui.engine.Streams
import com.antharmaya.siphon.ui.theme.LocalFrozenTime
import com.antharmaya.siphon.ui.theme.Look
import com.antharmaya.siphon.ui.theme.Motion
import com.antharmaya.siphon.ui.theme.Night
import com.antharmaya.siphon.ui.theme.SiphonTheme
import com.github.takahirom.roborazzi.captureRoboImage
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
    private val prefs get() = SiphonPrefs(ApplicationProvider.getApplicationContext())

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

    private val arriving = job("a", "The open movies exhibition", "active", "downloading", progress = JobProgress(64.0, "3.1 MB/s · 4 connections", 64_000_000, 100_000_000, 52.0))
    private val locked = job("b", "Private clip", "error", error = "ERROR: [vimeo] 123: This video is private. Use --cookies", tried = listOf("ytdlp" to "x", "embed" to "y"))
    private val group = listOf(
        job("g1", "Part one", "done", size = 88_000_000, group = "g", index = 1), job("g2", "Part two: lighting the big scene", "active", "downloading", progress = JobProgress(38.0), group = "g", index = 2),
        job("g3", "Part three", "pending", "queued", group = "g", index = 3),
    )
    private val saved = listOf(
        job("c", "Top 5 AI Breakthroughs of November [B4VNA5cZfNo].mp4", "done", size = 241_000_000), job("d", "1706.03762v7.pdf", "done", size = 2_215_244, file = file("1706.03762v7.pdf", "application/pdf")),
        job("e", "Long interview", "done", size = 38_000_000, audio = true), job("f", "Night walk", "done", size = 9_000_000),
    )

    @Composable
    private fun home(jobs: List<UnifiedJob>, rising: Float? = null, looking: Set<String> = emptySet()) = HomeScreen(HomeFeed.of(jobs), null, Night.Good, false, rememberLazyGridState(), rising, {}, {}, {}, {}, {}, looking) {}

    @Test fun home() = shoot("home") { home(listOf(arriving, locked) + saved) }
    @Test fun homeGroup() = shoot("home-group") { home(group + job("p", "Paused one", "paused", progress = JobProgress(40.0)) + job("x", "Gone", "error", error = "HTTP Error 404: Not Found") + saved) }
    @Test fun homeList() = shoot("home-list", look = Look(pictures = false)) { home(listOf(arriving, locked) + saved) }
    @Test fun homeEmpty() = shoot("home-empty") { home(emptyList()) }
    @Test fun jobArriving() = shoot("job") { job(arriving) }
    @Test fun jobNeeds() = shoot("job-needs", 2.4f) { job(locked) }
    @Test fun jobDone() = shoot("job-done") { job(saved[0].copy(savedFiles = listOf(file("a.mp4", "video/mp4")))) }
    @Test fun groupScreen() = shoot("group") { GroupScreen(HomeItem.Many("g", "Open movie talks", group), {}, {}, {}, {}, {}, {}) }

    @Composable
    private fun job(j: UnifiedJob) = JobScreen(j, false, { emptyList() }, {}, {}, {}, {}, {}, {}, {}, {}, {})

    private val list = LinkLook.Collection("Open movie talks", "YoutubeTab", (1..11).map { LinkLook.Entry(it, "https://video.example/$it", if (it % 3 == 0) "Lighting the big scene, part $it" else "Talk $it", 300.0 + it * 60) }, false)

    @Composable
    private fun look(result: LinkLook) = LookScreen("https://www.youtube.com/watch?v=1", emptyMap(), "zz", prefs, SiphonUiState(), { _, _, _ -> result }, { PagePeek.Peek("The open movies exhibition", null, null) }, {}, {}, {}, { _, _ -> })

    @Test fun lookVideo() = shoot("look") { look(LinkLook.Single("The open movies exhibition", 280.0, "Youtube")) }
    @Test fun looking() = shoot("looking") { look(LinkLook.Looking) }
    @Test fun lookList() = shoot("look-list") { look(list) }
    @Test fun lookFile() = shoot("look-file") { look(LinkLook.File("yt-dlp.tar.gz", "application/gzip", 6_048_678)) }
    @Test fun choose() = shoot("choose") { ChooseScreen(list, onClose = {}, onGet = {}) }

    /** A channel as Vimeo lists it: titles, no pictures. Two have arrived, the rest are on their way. */
    @Test fun chooseLoading() = shoot("choose-loading", photos = true) {
        val names = listOf("FOLLOWING", "South of Bix", "Second Date.mp4") + (1..11).map { "The Non-Essentials - Episode $it: ${listOf("Keys", "Milk", "The Van")[it % 3]}" }
        val l = LinkLook.Collection("Foxy Muskrat/Briana Pozner", "Vimeo", names.mapIndexed { i, n -> LinkLook.Entry(i + 1, "https://vimeo.com/$i", n, null) }, false)
        ChooseScreen(l, FaceState(mapOf("https://vimeo.com/0" to Face("x", photo(0)), "https://vimeo.com/1" to Face("x", photo(1)), "https://vimeo.com/4" to Face("x", photo(2))), looking = (0..13).map { "https://vimeo.com/$it" }.toSet()), "on siphon-hub", {}, {}, {})
    }

    private fun hub(id: String, title: String?, status: String, stage: String, p: Double? = null) = job(id, title.orEmpty(), status, stage, progress = p?.let { JobProgress(it) }).copy(origin = JobOrigin.BOX, title = title, subtitleSource = "Box · siphon-hub")
    @Test fun homeHub() = shoot("home-hub", photos = true) { home(listOf(hub("1", "FOLLOWING", "active", "uploading", 100.0).copy(thumb = photo(1)), hub("2", "South of Bix", "pending", "queued").copy(thumb = photo(2)), saved[0].copy(thumb = photo(0)))) }
    @Test fun homeLooking() = shoot("home-looking", 1.3f) { home(listOf(arriving, saved[0]), looking = setOf(arriving.url)) }

    @Composable
    private fun links(s: SiphonUiState) = ConnectionsScreen(prefs, s, {}, {}, {}, {}, {}, { _, _ -> })

    @Test fun connectionsAlone() = shoot("connections-none") { links(SiphonUiState(ytDlpVersion = "2026.12.18")) }
    @Test fun connectionsReady() = shoot("connections-ready") { links(SiphonUiState(boxPaired = true, boxConnected = true, boxStatus = BoxStatus(host = "siphon-hub", features = listOf("vault")))) }
    @Test fun connectionsLost() = shoot("connections-lost") { links(SiphonUiState(boxPaired = true, boxError = "timeout", boxSeenAt = 1_766_370_000_000, boxStatus = BoxStatus(host = "home-pc"))) }
    @Test fun pair() = shoot("pair") { PairScreen(prefs, {}, { _, _ -> Result.failure(Exception()) }, { _, _ -> Result.failure(Exception()) }, {}) }

    private val items = listOf("Night walk.mp4" to "video/mp4", "Long interview.m4a" to "audio/mp4", "paper.pdf" to "application/pdf", "Mountain.jpg" to "image/jpeg", "Talk one.mp4" to "video/mp4", "tool.tar.gz" to "application/gzip", "Song.mp3" to "audio/mpeg", "Clip.webm" to "video/webm")
        .mapIndexed { i, (n, m) -> LibraryItem("content://x/$i", n, m, 1_000_000, System.currentTimeMillis() - i * 14_000_000L, n.substringBefore('.'), "vimeo.com", null, if (m.startsWith("video") || m.startsWith("audio")) 100_000L * (i + 1) else null) }

    @Test fun library() = shoot("library") { LibraryScreen(items, prefs, rememberLazyGridState(), {}, {}) { _, _ -> } }
    @Test fun yours() = shoot("yours") { YoursScreen(Look(), {}, prefs, "2026.12.18", false, {}, {}, {}) }

    private fun List<UnifiedJob>.withPictures() = mapIndexed { i, j -> j.copy(thumb = photo(i)) }
    @Test fun homePhotos() = shoot("home-photos", photos = true) { home((listOf(arriving, locked) + saved).withPictures()) }
    @Test fun groupPhotos() = shoot("home-group-photos", photos = true) { home((group + saved).withPictures()) }
    @Test fun jobPhotos() = shoot("job-photos", photos = true) { job(arriving.copy(thumb = photo(0))) }
    @Test fun lookPhotos() = shoot("look-photos", photos = true) { look(LinkLook.Single("The open movies exhibition", 280.0, "Youtube", photo(0))) }
    @Test fun libraryPhotos() = shoot("library-photos", photos = true) { LibraryScreen(pics, prefs, rememberLazyGridState(), {}, {}) { _, _ -> } }
    /** A video Android can't read a frame from still shows the picture its site gave it. */
    @Test fun libraryKept() = shoot("library-kept", photos = true) { LibraryScreen(items.map { it.copy(uri = "content://unreadable/${it.name}", kept = Kept("https://vimeo.com/1", null, photo(it.name.length))) }, prefs, rememberLazyGridState(), {}, {}) { _, _ -> } }
    private val pics get() = items.mapIndexed { i, x -> x.copy(uri = photo(i) + "?$i", mimeType = "image/png", name = "p$i.png") }
    @Test fun viewerPhoto() = shoot("viewer-photo", photos = true) { ViewerScreen(items.map { if (it.kind == LibraryItem.Kind.PHOTO) it.copy(uri = photo(1)) else it }, 3, {}, {}, {}, {}) }
    @Test fun viewerVideo() = shoot("viewer-video", photos = true) { ViewerScreen(items, 0, {}, {}, {}, {}) }
    @Test fun viewerSound() = shoot("viewer-sound", photos = true) { ViewerScreen(items, 1, {}, {}, {}, {}) }
    @Test fun viewerFile() = shoot("viewer-file") { ViewerScreen(items, 2, {}, {}, {}, {}) }

    /** The opening as it plays: one unbroken run from the edges, through the big mark, to the header. */
    @Test fun opening() = (System.getenv("OPENING_EVERY")?.toFloat()?.let { step -> generateSequence(0f) { it + step }.takeWhile { it < 2.8f }.toList() } ?: listOf(.45f, .9f, 1.35f, 1.7f, 1.85f, 2f, 2.15f, 2.35f, 2.55f)).forEach { t ->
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
