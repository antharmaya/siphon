package com.antharmaya.siphon.ui

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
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
    @Test fun post() = shoot("post") { look(LinkLook.Post("Postcards from orbit", listOf("marble2", "aurora1", "saturn0", "moon", "launch0", "nebula2").map { Piece(pic(it), pic(it)) }, author = "NASA", engine = "gallery"), "https://x.com/nasa/status/1") }
    @Test fun video() = shoot("video") { look(LinkLook.Single("The Cosmic Cliffs, seen by Webb", 215.0, "Youtube", pic("carina")), "https://www.youtube.com/watch?v=x") }
    @Test fun looking() = shoot("looking", 1.15f) { look(LinkLook.Looking, "https://www.nasa.gov/webb") }
    @Test fun arriving() = shoot("arriving") { JobScreen(cliffs, false, { emptyList() }, {}, {}, {}, {}, {}, {}, {}, {}, {}) }

    @Test fun library() = shoot("library") {
        val items = listOf("carina" to 215, "marble2" to 0, "saturn0" to 0, "launch0" to 94, "curiosity" to 0, "nebula2" to 0, "aurora1" to 61, "moon" to 0, "earthrise" to 0, "marble0" to 0, "nebula0" to 0, "launch2" to 128).mapIndexed { i, (n, s) ->
            LibraryItem(pic(n) + "?$i", if (s > 0) "$n.mp4" else "$n.jpg", if (s > 0) "video/mp4" else "image/jpeg", 9_000_000, System.currentTimeMillis() - (if (i < 7) 0 else 86_400_000L), n, "nasa.gov", null, if (s > 0) s * 1000L else null, kept = Kept("https://nasa.gov", null, pic(n)))
        }
        LibraryScreen(items, prefs, rememberLazyGridState(), {}, {}, arriving = listOf(job("x", "Saturn, up close", "saturn0", "active", 71.0), job("y", "Artemis on the pad", "launch0", "paused", 38.0), job("z", "Orion", "nebula2", "active", 22.0))) { _, _ -> }
    }

    @Test fun settings() = shoot("settings") { SettingsScreen(Look(motion = Motion.STILL), {}, prefs, feed, "", false, {}, {}, {}, {}, {}, SettingsPart.LOOK) }
    @Test fun downloads() = shoot("downloads") { SettingsScreen(Look(motion = Motion.STILL), {}, prefs, feed, "", false, {}, {}, {}, {}, {}, SettingsPart.DOWNLOADS) }
}
