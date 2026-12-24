package com.antharmaya.siphon.ui

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.antharmaya.siphon.model.GrabOptions
import com.antharmaya.siphon.model.LinkLook
import com.antharmaya.siphon.model.Option
import com.antharmaya.siphon.model.Piece
import com.antharmaya.siphon.model.Quick
import com.antharmaya.siphon.ui.app.GetSheet
import com.antharmaya.siphon.ui.theme.LocalFrozenTime
import com.antharmaya.siphon.ui.theme.Look
import com.antharmaya.siphon.ui.theme.Motion
import com.antharmaya.siphon.ui.theme.SiphonTheme
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(coil3.annotation.DelicateCoilApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w390dp-h820dp-xxhdpi")
class GetSheetTest {
    @get:Rule val rule = createComposeRule()
    private val reel = "https://www.instagram.com/reel/DaJ2jP-pJef/"

    private fun show(url: String, look: LinkLook?, motion: Motion = Motion.STILL, frozen: Boolean = false, took: MutableList<String> = mutableListOf(), chooses: Boolean = false, urls: MutableList<String> = mutableListOf()): MutableList<String> {
        rule.setContent {
            CompositionLocalProvider(LocalFrozenTime provides if (frozen) .9f else null) {
                SiphonTheme(Look(motion = motion)) {
                    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF35506B), Color(0xFFB7896A))))) {
                        GetSheet(url, GrabOptions(url), { null }, { _, _ -> kotlinx.coroutines.awaitCancellation() }, {}, { q: Quick -> took += "get:${q.button}"; q.options?.url?.let { urls += it }; true }, { took += "app" }, { took += "gone" }, known = look, chooses = chooses)
                    }
                }
            }
        }
        return took
    }

    @Test fun oneTapTakesItAndGivesTheAppBack() {
        rule.mainClock.autoAdvance = false // the mark keeps moving while it looks
        val took = show(reel, null, Motion.FULL)
        rule.mainClock.advanceTimeBy(900)
        rule.onNodeWithText("Download").assertIsDisplayed().performClick()
        rule.mainClock.advanceTimeBy(1200)
        assertEquals(listOf("get:Download", "gone"), took)
    }

    @Test fun moreOpensTheAppAndTakesNothing() {
        val took = show(reel, LinkLook.Single("The moon", 9.3, "Instagram"))
        rule.onNodeWithContentDescription("More choices").performClick()
        rule.waitForIdle()
        assertEquals(listOf("app"), took)
    }

    private fun song(pic: String? = null) = LinkLook.Offer("A song", pic, listOf("The song" to "The maker, 4:03, video.example", "The song, live" to "A stage, 5:10, video.example", "The song, without words" to "Someone, 4:06, video.example", "The song, full video" to "The label, 4:19, video.example").mapIndexed { i, (n, l) ->
        Option(Option.Kind.SONG, n, l, "https://video.example/$i", LinkLook.Single(n, 243.0, null, sound = true)) }, song = "The maker", line = "The maker, 4:03\nIt only plays in its own app. It is open here too.")

    /** The places are the choice: they stand in the sheet, over the app someone is in, and a tap takes that one. */
    @Test fun aSongIsChosenRightHere() {
        val urls = mutableListOf<String>()
        val took = show("https://songs.example/1", song(), urls = urls)
        rule.onNodeWithText("Download").assertDoesNotExist()
        rule.onNodeWithText("The song, live").performClick()
        rule.waitForIdle()
        assertEquals(listOf("https://video.example/1"), urls)
        assertEquals("gone", took.last())
        assertTrue("the app stays closed", "app" !in took)
    }

    /** "Full video" means the video, when that is what someone wants. */
    @Test fun aSongsVideoCanBeTakenToo() {
        val took = mutableListOf<Quick>()
        rule.setContent { SiphonTheme(Look(motion = Motion.STILL)) { GetSheet("https://songs.example/1", GrabOptions("https://songs.example/1"), { null }, { _, _ -> kotlinx.coroutines.awaitCancellation() }, {}, { took += it; false }, {}, {}, known = song()) } }
        rule.onNodeWithText("The song, full video").performClick()
        rule.onNodeWithText("Video").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("The song, full video").performClick()
        assertEquals(listOf(true, false), took.map { it.options!!.audioOnly })
        assertEquals(listOf(com.antharmaya.siphon.model.Picks.SONG, null), took.map { it.options!!.formatSelector })
    }

    /** Known from its address to need a choice, it offers no button that would only lead to another question. */
    @Test fun nothingIsPromisedBeforeThePlacesAreThere() {
        rule.mainClock.autoAdvance = false
        show("https://songs.example/1", null, Motion.FULL, chooses = true)
        rule.mainClock.advanceTimeBy(900)
        rule.onNodeWithText("Download").assertDoesNotExist()
    }

    /** A project holds several things: the others are one tap away, in the same sheet. */
    @Test fun otherThingsOpenInTheSheet() {
        val urls = mutableListOf<String>()
        val took = show("https://code.example/p", project, urls = urls)
        rule.onNodeWithContentDescription("More choices").performClick()
        rule.waitForIdle()
        assertTrue(took.isEmpty())
        rule.onNodeWithText("The project, as it is now").performClick()
        rule.waitForIdle()
        assertEquals(listOf("https://code.example/p.zip"), urls)
    }
    private val project = LinkLook.Offer("A project", null, listOf(
        Option(Option.Kind.APP, "The app, for this phone", "App-4.1.apk, 24 MB", "https://code.example/x.apk", LinkLook.File("App-4.1.apk", "application/vnd.android.package-archive", 24_000_000L)),
        Option(Option.Kind.FILES, "All files of the latest release", "9 files", "https://code.example/all", LinkLook.File("all.zip", "application/zip", 90_000_000L)),
        Option(Option.Kind.PROJECT, "The project, as it is now", "A zip of its code", "https://code.example/p.zip", LinkLook.File("p.zip", "application/zip", 3_000_000L)),
    ))

    @Test fun aClosedLinkOnlyCloses() {
        val took = show(reel, LinkLook.Gone("It isn't there any more"))
        rule.onNodeWithText("Close").performClick()
        rule.waitForIdle()
        assertEquals(listOf("gone"), took)
        assertTrue(took.none { it.startsWith("get") })
    }

    private fun shoot(name: String, url: String, look: LinkLook?, chooses: Boolean = false, first: () -> Unit = {}) {
        coil3.SingletonImageLoader.setUnsafe(coil3.ImageLoader.Builder(androidx.test.core.app.ApplicationProvider.getApplicationContext<Application>()).coroutineContext(kotlinx.coroutines.Dispatchers.Unconfined).build())
        show(url, look, frozen = true, chooses = chooses)
        first()
        rule.waitForIdle()
        captureScreen(name)
    }
    private fun captureScreen(name: String) = rule.onRootCapture("build/screens/sheet-$name.png")
    private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.onRootCapture(to: String) = onNode(androidx.compose.ui.test.isRoot()).captureRoboImage(to)
    private val pic = System.getenv("README_PICS")?.let { d -> File(d).listFiles()?.firstOrNull { it.name.endsWith(".jpg") }?.toURI()?.toString() }

    @Test fun songPicture() = shoot("song", "https://songs.example/1", song(pic))
    @Test fun songLookingPicture() = shoot("song-looking", "https://songs.example/1", null, chooses = true)
    @Test fun projectPicture() { shoot("project", "https://code.example/p", project) { rule.onNodeWithContentDescription("More choices").performClick() } }
    @Config(qualifiers = "w740dp-h360dp-land-xxhdpi") @Test fun songSidewaysPicture() = shoot("song-land", "https://songs.example/1", song(pic))
    @Test fun lookingPicture() = shoot("looking", reel, null)
    @Test fun videoPicture() = shoot("video", reel, LinkLook.Single("The moon never chases the clouds, yet they always find a way to meet", 9.3, "Instagram", pic))
    @Test fun postPicture() = shoot("post", "https://www.instagram.com/p/DgqSvVqn29N/", LinkLook.Post("NASA (@nasa)", List(7) { Piece("https://c/$it.jpg", pic) }, declared = true))
    @Test fun appPicture() = shoot("app", "https://github.com/Kunzisoft/KeePassDX", LinkLook.Offer("KeePassDX", null, listOf(Option(Option.Kind.APP, "The app, for this phone", "KeePassDX-4.1.apk", "https://g/x.apk", LinkLook.File("KeePassDX-4.1.apk", "application/vnd.android.package-archive", 24_100_000)))))
    @Test fun emptyPicture() = shoot("empty", "https://help.example/how-to", LinkLook.Empty)
    @Test fun signInPicture() = shoot("signin", "https://www.instagram.com/stories/x/1/", LinkLook.Locked)
}
