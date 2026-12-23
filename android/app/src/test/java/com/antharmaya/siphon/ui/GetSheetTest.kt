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

    private fun show(url: String, look: LinkLook?, motion: Motion = Motion.STILL, frozen: Boolean = false, took: MutableList<String> = mutableListOf()): MutableList<String> {
        rule.setContent {
            CompositionLocalProvider(LocalFrozenTime provides if (frozen) .9f else null) {
                SiphonTheme(Look(motion = motion)) {
                    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF35506B), Color(0xFFB7896A))))) {
                        GetSheet(url, GrabOptions(url), { null }, { _, _ -> kotlinx.coroutines.awaitCancellation() }, {}, { q: Quick -> took += "get:${q.button}"; true }, { took += "app" }, { took += "gone" }, known = look)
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

    @Test fun aClosedLinkOnlyCloses() {
        val took = show(reel, LinkLook.Gone("It isn't there any more"))
        rule.onNodeWithText("Close").performClick()
        rule.waitForIdle()
        assertEquals(listOf("gone"), took)
        assertTrue(took.none { it.startsWith("get") })
    }

    private fun shoot(name: String, url: String, look: LinkLook?) {
        coil3.SingletonImageLoader.setUnsafe(coil3.ImageLoader.Builder(androidx.test.core.app.ApplicationProvider.getApplicationContext<Application>()).coroutineContext(kotlinx.coroutines.Dispatchers.Unconfined).build())
        show(url, look, frozen = true)
        rule.waitForIdle()
        captureScreen(name)
    }
    private fun captureScreen(name: String) = rule.onRootCapture("build/screens/sheet-$name.png")
    private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.onRootCapture(to: String) = onNode(androidx.compose.ui.test.isRoot()).captureRoboImage(to)
    private val pic = System.getenv("README_PICS")?.let { d -> File(d).listFiles()?.firstOrNull { it.name.endsWith(".jpg") }?.toURI()?.toString() }

    @Test fun lookingPicture() = shoot("looking", reel, null)
    @Test fun videoPicture() = shoot("video", reel, LinkLook.Single("The moon never chases the clouds, yet they always find a way to meet", 9.3, "Instagram", pic))
    @Test fun postPicture() = shoot("post", "https://www.instagram.com/p/DgqSvVqn29N/", LinkLook.Post("NASA (@nasa)", List(7) { Piece("https://c/$it.jpg", pic) }, declared = true))
    @Test fun appPicture() = shoot("app", "https://github.com/Kunzisoft/KeePassDX", LinkLook.Offer("KeePassDX", null, listOf(Option(Option.Kind.APP, "The app, for this phone", "KeePassDX-4.1.apk", "https://g/x.apk", LinkLook.File("KeePassDX-4.1.apk", "application/vnd.android.package-archive", 24_100_000)))))
    @Test fun emptyPicture() = shoot("empty", "https://help.example/how-to", LinkLook.Empty)
    @Test fun signInPicture() = shoot("signin", "https://www.instagram.com/stories/x/1/", LinkLook.Locked)
}
