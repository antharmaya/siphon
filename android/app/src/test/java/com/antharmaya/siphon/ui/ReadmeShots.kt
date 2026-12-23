package com.antharmaya.siphon.ui

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.antharmaya.siphon.data.Kept
import com.antharmaya.siphon.data.LibraryItem
import com.antharmaya.siphon.data.SiphonPrefs
import com.antharmaya.siphon.data.SiphonUiState
import com.antharmaya.siphon.engine.PagePeek
import com.antharmaya.siphon.model.HomeFeed
import com.antharmaya.siphon.model.JobOrigin
import com.antharmaya.siphon.model.JobProgress
import com.antharmaya.siphon.model.LinkLook
import com.antharmaya.siphon.model.Piece
import com.antharmaya.siphon.model.UnifiedJob
import com.antharmaya.siphon.ui.app.HomeScreen
import com.antharmaya.siphon.ui.app.JobScreen
import com.antharmaya.siphon.ui.app.LibraryScreen
import com.antharmaya.siphon.ui.app.LookScreen
import com.antharmaya.siphon.ui.app.SettingsPart
import com.antharmaya.siphon.ui.app.SettingsScreen
import com.antharmaya.siphon.ui.theme.LocalFrozenTime
import com.antharmaya.siphon.ui.theme.Look
import com.antharmaya.siphon.ui.theme.Motion
import com.antharmaya.siphon.ui.theme.Night
import com.antharmaya.siphon.ui.theme.SiphonTheme
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDate

/** The product pictures on the project's page: the app's real screens with NASA photos. Run with README_PICS=<folder>. */
@OptIn(coil3.annotation.DelicateCoilApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w390dp-h820dp-xxhdpi")
class ReadmeShots {
    private val pics = System.getenv("README_PICS")
    private fun pic(n: String) = File(pics.orEmpty(), "$n.jpg").toURI().toString()
    private val prefs get() = SiphonPrefs(ApplicationProvider.getApplicationContext())

    @Before fun ready() {
        assumeTrue(pics != null)
        coil3.SingletonImageLoader.setUnsafe(coil3.ImageLoader.Builder(ApplicationProvider.getApplicationContext<Application>()).coroutineContext(kotlinx.coroutines.Dispatchers.Unconfined).build())
    }

    private fun shoot(name: String, at: Float = .9f, content: @Composable () -> Unit) = captureRoboImage("build/readme/$name.png") {
        CompositionLocalProvider(LocalFrozenTime provides at) { SiphonTheme(Look(motion = Motion.STILL)) { Box(Modifier.fillMaxSize()) { content() } } }
    }

    private fun job(id: String, title: String, pic: String, status: String = "done", percent: Double? = null, eta: Double? = null, sound: Boolean = false, pieces: Int? = null) = UnifiedJob(
        origin = JobOrigin.LOCAL, key = id, id = id, url = "https://www.nasa.gov/$id", status = status, stage = if (status == "active") "downloading" else null, title = title, subtitleSource = "On device", preset = "fit",
        audioOnly = sound, found = emptyList(), tried = emptyList(), chosen = null, progress = percent?.let { JobProgress(it, "6.4 MB/s", 0, 0, eta) }, size = null, remote = emptyList(), savedFiles = emptyList(), boxFiles = emptyList(),
        logs = emptyList(), added = LocalDate.now().toString() + "T08:00:00", finished = if (status == "done") LocalDate.now().toString() + "T08:00:00" else null, category = null, tags = emptyList(), error = null, thumb = pic(pic), pieces = pieces,
    )

    private val cliffs = job("cliffs", "The Cosmic Cliffs, seen by Webb", "carina", "active", 64.0, 52.0)
    private val feed = listOf(cliffs, job("a", "Flying over the aurora", "aurora1"), job("b", "Curiosity at Okoruso", "curiosity"), job("c", "Earthrise", "earthrise"), job("d", "The heart of Orion", "nebula2"))

    @Test fun home() = shoot("home") { HomeScreen(HomeFeed.of(feed), null, Night.Good, false, rememberLazyGridState(), null, onPaste = {}, onLibrary = {}, onConnections = {}, onYours = {}, onOpen = {}) {} }

    @Composable private fun look(l: LinkLook, url: String) = LookScreen(url, emptyMap(), "r", prefs, SiphonUiState(), { _, _, _ -> l }, { PagePeek.Peek(null, null, null) }, {}, {}, {}, { _, _ -> })
    @Test fun post() = shoot("post") { look(LinkLook.Post("Postcards from orbit", listOf("marble2", "aurora1", "saturn0", "moon", "launch0", "nebula2").map { Piece(pic(it), pic(it)) }, author = "NASA", engine = "gallery"), "https://www.nasa.gov/postcards") }
    @Test fun video() = shoot("video") { look(LinkLook.Single("The Cosmic Cliffs, seen by Webb", 215.0, "Nasa", pic("carina")), "https://www.nasa.gov/cosmic-cliffs") }

    /** Siphon over the app someone is in: a page of pictures, dimmed, and the sheet with the one thing to tap. */
    @Test fun sheet() = shoot("sheet") {
        androidx.compose.foundation.layout.Column(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color(0xFFECEFF3))) {
            listOf("curiosity", "nebula2", "eva0").forEach { com.antharmaya.siphon.ui.app.Picture(listOf(pic(it)), it, Modifier.fillMaxWidth().height(300.dp).padding(14.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(20.dp))) }
        }
        val at = "https://www.nasa.gov/earthrise"
        com.antharmaya.siphon.ui.app.GetSheet(at, com.antharmaya.siphon.model.GrabOptions(at), { null }, { _, _ -> kotlinx.coroutines.awaitCancellation() }, {}, { true }, {}, {}, known = LinkLook.Single("Earthrise, the whole film", 194.0, "Nasa", pic("earthrise")))
    }

    /** An album: what stands behind each small picture is said before anything is picked. */
    @Test fun album() = shoot("album") {
        val all = listOf("launch0" to 94, "marble2" to 0, "eva0" to 212, "saturn0" to 0, "nebula2" to 0, "aurora1" to 61, "moon" to 0, "curiosity" to 0, "launch2" to 128, "earthrise" to 0, "carina" to 0, "eva2" to 47)
        com.antharmaya.siphon.ui.app.ChooseScreen(LinkLook.Collection("A year in space", null, all.mapIndexed { i, (n, s) -> LinkLook.Entry(i + 1, "https://www.nasa.gov/$n", listOf("Lift-off", "Blue marble", "Out for a walk", "Saturn", "Orion", "Aurora", "Moon", "Curiosity", "The pad at night", "Earthrise", "The cliffs", "Coming back in")[i], s.takeIf { it > 0 }?.toDouble(), thumb = pic(n), size = 4_000_000L * (i + 2), kind = if (s > 0) "video" else "picture") }, false, null, "pieces"), onClose = {}) {}
    }

    /** One screen for what goes on inside a download. */
    @Test fun inside() = shoot("inside") {
        val names = listOf("Films/Lift-off.mp4" to 1f, "Films/Out for a walk.mp4" to .62f, "Films/The pad at night.mp4" to .18f, "Pictures/Earthrise.jpg" to 1f, "Pictures/Saturn.jpg" to 1f, "Notes/Flight plan.pdf" to .4f)
        com.antharmaya.siphon.ui.app.InsideScreen("A year in space", com.antharmaya.siphon.model.Inside(
            map = List(160) { i -> if (i < 70) 1f else if (i % 7 == 0) .6f else if (i % 11 == 0) 1f else 0f }, common = List(160) { .8f }, now = setOf(70, 75, 91, 104),
            says = "486 of 1055 pieces are here", giversSay = "47 people, 12 giving right now",
            files = names.mapIndexed { i, (n, p) -> com.antharmaya.siphon.model.InnerFile(i, n, if (n.endsWith("mp4")) 90_000_000L * (i + 1) else 2_400_000L + i * 310_000L, p, com.antharmaya.siphon.model.Turn.YES) }, held = com.antharmaya.siphon.model.Held()), "4.7 MB/s", null, {}, null)
    }
    @Test fun looking() = shoot("looking", 1.15f) { look(LinkLook.Looking, "https://www.nasa.gov/webb") }
    @Test fun arriving() = shoot("arriving") { JobScreen(cliffs, false, { emptyList() }, {}, {}, {}, {}, {}, {}, {}, {}, {}) }

    @Test fun library() = shoot("library") { shelf(emptySet()) }
    @Test fun picking() = shoot("picking") { shelf(setOf(1, 2, 4).map { items[it].uri }.toSet()) }
    @Test fun held() = shoot("held") { com.antharmaya.siphon.ui.app.Deeds("The Cosmic Cliffs, seen by Webb", "Arriving, 64%", com.antharmaya.siphon.ui.app.deeds(com.antharmaya.siphon.model.HomeItem.One(cliffs), {}, {}, {}, {}, {}, {}, {}, {}), {}) { com.antharmaya.siphon.ui.app.Picture(listOf(pic("carina")), "x", Modifier.fillMaxSize()) } }

    private val items get() = listOf("carina" to 215, "marble2" to 0, "saturn0" to 0, "launch0" to 94, "curiosity" to 0, "nebula2" to 0, "aurora1" to 61, "moon" to 0, "earthrise" to 0, "marble0" to 0, "nebula0" to 0, "launch2" to 128).mapIndexed { i, (n, s) ->
            LibraryItem(pic(n) + "?$i", if (s > 0) "$n.mp4" else "$n.jpg", if (s > 0) "video/mp4" else "image/jpeg", 9_000_000, System.currentTimeMillis() - (if (i < 7) 0 else 86_400_000L), n, "nasa.gov", null, if (s > 0) s * 1000L else null, kept = Kept("https://nasa.gov", null, pic(n)))
        }

    @Composable private fun shelf(picked: Set<String>) {
        LibraryScreen(items, prefs, rememberLazyGridState(), {}, {}, pickedAtFirst = picked, arriving = listOf(job("x", "Saturn, up close", "saturn0", "active", 71.0), job("y", "Artemis on the pad", "launch0", "paused", 38.0), job("z", "Orion", "nebula2", "active", 22.0))) { _, _ -> }
    }

    @Test fun settings() = shoot("settings") { SettingsScreen(Look(motion = Motion.STILL), {}, prefs, feed, "", false, {}, {}, {}, {}, {}, SettingsPart.LOOK) }
    @Test fun downloads() = shoot("downloads") { SettingsScreen(Look(motion = Motion.STILL), {}, prefs, feed, "", false, {}, {}, {}, {}, {}, SettingsPart.DOWNLOADS) }

    private val project = LinkLook.Offer("siphon", pic("nebula0"), listOf(
        com.antharmaya.siphon.model.Option(com.antharmaya.siphon.model.Option.Kind.APP, "The app, for this phone", "siphon-arm64.apk, 23 MB", "https://x/a.apk", LinkLook.File("siphon-arm64.apk", "application/vnd.android.package-archive", 23_000_000)),
        com.antharmaya.siphon.model.Option(com.antharmaya.siphon.model.Option.Kind.PROJECT, "The whole project", "Every file as it is now, in one zip", "https://x/p.zip", LinkLook.File("siphon-master.zip", "application/zip", null)),
        com.antharmaya.siphon.model.Option(com.antharmaya.siphon.model.Option.Kind.FILES, "The newest release", "v0.5.9, 6 files ready to use", "https://x/r", LinkLook.Collection("r", null, List(6) { LinkLook.Entry(it + 1, "https://x/$it", "f$it.zip", null, size = 9) }, false, null, "files")),
    ))
    private val torrent = LinkLook.Collection("Big Buck Bunny", null, listOf("Big Buck Bunny.mp4" to 276_134_947L, "Subtitles/Big Buck Bunny.en.srt" to 140L, "Extras/poster.jpg" to 310_380L, "Extras/The making of, with every sketch and note.pdf" to 48_310_380L).mapIndexed { i, (n, s) -> LinkLook.Entry(i + 1, "m#$i", n, null, size = s) }, false, null, "files", "torrent", "magnet:?xt=urn:btih:dd8255ecdc7ca55fb0bbf81323d87062db1f6d1c")
    @Test fun offer() = shoot("offer") { look(project, "https://github.com/antharmaya/siphon") }
    @Test fun magnet() = shoot("magnet") { look(torrent, torrent.link!!) }
    @Test fun choosing() = shoot("choosing") { com.antharmaya.siphon.ui.app.ChooseScreen(torrent, onClose = {}) {} }
    @Test fun pulled() = shoot("pulled") { androidx.compose.foundation.layout.Row { listOf(0f, .25f, .5f, .75f, 1f).forEach { com.antharmaya.siphon.ui.engine.StreamMark(com.antharmaya.siphon.ui.engine.MarkState.PULLED, 70.dp, progress = it) } } }

    private val mine = listOf(com.antharmaya.siphon.send.OwnPlace("1", "webdav", "Nextcloud", "https://cloud.example.com", always = true), com.antharmaya.siphon.send.OwnPlace("2", "s3", "R2", "https://x.r2.cloudflarestorage.com"), com.antharmaya.siphon.send.OwnPlace("3", "folder", "SD card", "content://x"))
    @Test fun ways() = shoot("ways") { com.antharmaya.siphon.ui.app.AddPlaceScreen({}, { _, _ -> Result.success(Unit) }) {} }
    @Test fun bucket() = shoot("bucket") { com.antharmaya.siphon.ui.app.AddPlaceScreen({}, { _, _ -> Result.success(Unit) }, "s3") {} }
    @Test fun connections() = shoot("connections") { com.antharmaya.siphon.ui.app.ConnectionsScreen(prefs, SiphonUiState(ownPlaces = mine), {}, {}, {}, {}, {}, { _, _ -> }) }
    @Test fun sending() = shoot("sending") { JobScreen(cliffs.copy(sendingTo = "Nextcloud", stage = "uploading"), false, { emptyList() }, {}, {}, {}, {}, {}, {}, {}, {}, {}) }

    @Test fun licences() = shoot("licences") { com.antharmaya.siphon.ui.app.LicencesScreen {} }
    @Test fun copied() = shoot("copied") { HomeScreen(HomeFeed.of(feed.drop(1)), null, Night.Good, false, rememberLazyGridState(), null, onPaste = {}, onLibrary = {}, onConnections = {}, onYours = {}, onOpen = {}, pasteLabel = "Paste copied link") {} }

    private fun square(name: String, content: @Composable () -> Unit) = captureRoboImage("build/readme/$name.png") {
        val look = Look(motion = Motion.STILL, corners = com.antharmaya.siphon.ui.theme.Corners.SQUARE, accent = com.antharmaya.siphon.ui.theme.Accent.MINT)
        CompositionLocalProvider(LocalFrozenTime provides .9f) { SiphonTheme(look) { Box(Modifier.fillMaxSize()) { content() } } }
    }
    @Test fun squareSettings() = square("square-settings") { SettingsScreen(Look(motion = Motion.STILL, corners = com.antharmaya.siphon.ui.theme.Corners.SQUARE), {}, prefs, feed, "yt-dlp 2026.12.18", false, {}, {}, {}, {}, {}, SettingsPart.ENGINES) }
    @Test fun squareHome() = square("square-home") { HomeScreen(HomeFeed.of(feed), null, Night.Good, false, rememberLazyGridState(), null, onPaste = {}, onLibrary = {}, onConnections = {}, onYours = {}, onOpen = {}) {} }
    @Test fun looking2() = shoot("viewer-photo") { com.antharmaya.siphon.ui.app.ViewerScreen(items.filter { it.name == "marble2.jpg" }, 0, {}, {}, {}, {}) }

    @Test fun speed() = shoot("speed") { Box(Modifier.fillMaxSize().padding(20.dp)) { com.antharmaya.siphon.ui.app.SpeedWheel(13, {}, onSwap = {}) } }

    @Test fun film() = shoot("film") { Box(Modifier.fillMaxSize().padding(top = 40.dp)) { com.antharmaya.siphon.ui.app.SpeedFilm(15, listOf("carina", "curiosity", "aurora1", "saturn0", "nebula2", "launch0").map(::pic), "x", false, {}, onSwap = {}) } }
}
