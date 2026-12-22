package com.antharmaya.siphon.ui

import android.app.Application
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import com.antharmaya.siphon.data.LibraryItem
import com.antharmaya.siphon.data.SiphonPrefs
import com.antharmaya.siphon.model.HomeItem
import com.antharmaya.siphon.model.JobOrigin
import com.antharmaya.siphon.model.SavedFileRef
import com.antharmaya.siphon.model.UnifiedJob
import com.antharmaya.siphon.ui.app.LibraryDeed
import com.antharmaya.siphon.ui.app.LibraryScreen
import com.antharmaya.siphon.ui.app.deeds
import com.antharmaya.siphon.ui.theme.Look
import com.antharmaya.siphon.ui.theme.Motion
import com.antharmaya.siphon.ui.theme.SiphonTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Holding something down offers what can be done with it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w390dp-h820dp-xxhdpi")
class HoldTest {
    @get:Rule val ui = createComposeRule()

    @OptIn(coil3.annotation.DelicateCoilApi::class)
    @org.junit.After fun forgetPictures() = coil3.SingletonImageLoader.reset() // the next test makes its own

    private val items = List(9) { LibraryItem("content://x/$it", "song $it.mp3", "audio/mpeg", 1_000_000, 1_790_000_000_000 - it, "Song $it", "a.example", url = "https://a.example/$it") }
    private var opened = 0
    private val done = mutableListOf<Pair<LibraryDeed, Int>>()

    private fun library() {
        val prefs = SiphonPrefs(ApplicationProvider.getApplicationContext()).apply { libraryColumns = 2 }
        ui.setContent { SiphonTheme(Look(motion = Motion.STILL)) { LibraryScreen(items, prefs, rememberLazyGridState(), {}, {}, onDo = { d, l -> done += d to l.size }) { _, _ -> opened++ } } }
    }

    @Test fun holdingPicksThenTapsAddAndDeleteAsksFirst() {
        library()
        ui.onNodeWithText("Song 0", useUnmergedTree = true).performTouchInput { longClick() }
        ui.onNodeWithText("1 picked, 977 KB").assertIsDisplayed()
        ui.onNodeWithText("Song 1", useUnmergedTree = true).performClick()
        ui.onNodeWithText("2 picked, 1.9 MB").assertIsDisplayed()
        assertEquals("a tap while picking never opens", 0, opened)
        ui.onNodeWithText("Delete").performClick()
        assertTrue("nothing is deleted on the first tap", done.isEmpty())
        ui.onNodeWithText("Delete 2?").performClick()
        assertEquals(listOf(LibraryDeed.DELETE to 2), done)
        ui.onNodeWithText("Everything you kept").assertIsDisplayed()
        ui.onNodeWithText("Song 1", useUnmergedTree = true).performClick()
        assertEquals(1, opened)
    }

    @Test fun draggingOnPicksTheWholeRun() {
        library()
        val a = ui.onNodeWithText("Song 0", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.center
        val b = ui.onNodeWithText("Song 3", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.center
        ui.onRoot().performTouchInput { down(a); advanceEventTime(900); moveTo(a + Offset(0f, 40f)); moveTo((a + b) / 2f); moveTo(b); up() }
        ui.onNodeWithText("4 picked, 3.8 MB").assertIsDisplayed()
        ui.onNodeWithContentDescription("Stop picking").performClick()
        ui.onNodeWithText("Everything you kept").assertIsDisplayed()
    }

    @Test fun homeOffersOnlyWhatFits() {
        fun job(status: String, saved: Boolean = false) = UnifiedJob(
            origin = JobOrigin.LOCAL, key = "k", id = "k", url = "https://a.example", status = status, stage = null, title = "T", subtitleSource = "", preset = "fit", audioOnly = false, found = emptyList(), tried = emptyList(), chosen = null, progress = null,
            size = null, remote = emptyList(), savedFiles = if (saved) listOf(SavedFileRef("f.mp4", "content://f")) else emptyList(), boxFiles = emptyList(), logs = emptyList(), added = "2026-12-20T08:00:00", finished = null, category = null, tags = emptyList(), error = null,
        )
        fun names(j: UnifiedJob) = deeds(HomeItem.One(j), {}, {}, {}, {}, {}, {}, {}, {}).map { it.name }
        assertEquals(listOf("Open", "Pause", "Copy its link", "Stop and remove"), names(job("active")))
        assertEquals(listOf("Open", "Share", "Send to a place of yours", "Copy its link", "Get it another way", "Remove from this list"), names(job("done", true)))
        assertTrue("Try again" in names(job("error")))
        assertTrue("Carry on" in names(job("paused")))
    }
}
