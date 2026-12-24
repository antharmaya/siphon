package com.antharmaya.siphon.ui

import android.app.Application
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.unit.dp
import com.antharmaya.siphon.data.LibraryItem
import com.antharmaya.siphon.ui.app.ViewerScreen
import com.antharmaya.siphon.ui.theme.Look
import com.antharmaya.siphon.ui.theme.Motion
import com.antharmaya.siphon.ui.theme.SiphonTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Looking closer, looking away, and a tap that never does more than show or hide the controls. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w390dp-h820dp-xxhdpi")
class ViewerTest {
    @get:Rule val ui = createComposeRule()

    @OptIn(coil3.annotation.DelicateCoilApi::class)
    @org.junit.After fun forgetPictures() = coil3.SingletonImageLoader.reset() // the next test makes its own
    private var left = 0

    private fun photo(n: Int) = LibraryItem("content://x/$n", "p$n.jpg", "image/jpeg", 9, 1_790_000_000_000 - n, "Photo $n")
    private fun open() = ui.setContent { SiphonTheme(Look(motion = Motion.STILL)) { ViewerScreen(listOf(photo(1), photo(2)), 0, { left++ }, {}, {}, {}) } }
    private fun page(n: Int) = ui.onNodeWithContentDescription("Photo $n, photo")

    @Test fun aTapHidesAndShows() {
        open()
        ui.onNodeWithContentDescription("Back").assertIsDisplayed()
        page(1).performTouchInput { down(center); up() }
        ui.mainClock.advanceTimeBy(900)
        ui.onNodeWithContentDescription("Back").assertDoesNotExist()
        page(1).performTouchInput { down(center); up() }
        ui.mainClock.advanceTimeBy(900)
        ui.onNodeWithContentDescription("Back").assertIsDisplayed()
    }

    /** The controls come and go over a video: it keeps its place and its size, to the pixel. */
    @Test fun aVideoNeverMovesForTheControls() {
        ui.setContent { SiphonTheme(Look(motion = Motion.FULL)) { ViewerScreen(listOf(LibraryItem("content://x/v", "v.mp4", "video/mp4", 9, 1_790_000_000_000, "Film")), 0, { left++ }, {}, {}, {}) } }
        val film = ui.onNodeWithContentDescription("Film, video")
        val at = film.fetchSemanticsNode().boundsInRoot
        repeat(2) {
            film.performTouchInput { down(center); up() }
            repeat(12) { ui.mainClock.advanceTimeBy(80); assertEquals(at, film.fetchSemanticsNode().boundsInRoot) }
        }
        assertEquals("in the middle", ui.onRoot().fetchSemanticsNode().boundsInRoot.center.y, at.center.y, 1f)
    }

    @Test fun doubleTapGoesCloserAndBack() {
        open()
        fun twice() { page(1).performTouchInput { down(center); up(); advanceEventTime(90); down(center); up() }; ui.mainClock.advanceTimeBy(900) }
        twice()
        ui.onNodeWithContentDescription("Fit the screen").assertIsDisplayed()
        twice()
        ui.onNodeWithContentDescription("Fit the screen").assertDoesNotExist()
    }

    @Test fun aPinchGoesCloserAndASwipeStillTurnsThePageOnlyWhenFitting() {
        open()
        page(1).performTouchInput { pinch(center - Offset(60f, 0f), center - Offset(300f, 0f), center + Offset(60f, 0f), center + Offset(300f, 0f)) }
        ui.waitForIdle()
        ui.onNodeWithContentDescription("Fit the screen").assertIsDisplayed()
        page(1).performTouchInput { down(center); moveBy(Offset(-80f, 0f)); moveBy(Offset(-80f, 0f)); up() }
        ui.waitForIdle()
        page(1).assertIsDisplayed()
        ui.onNodeWithContentDescription("Fit the screen").performClick()
        ui.waitForIdle()
        page(1).performTouchInput { swipeLeft() }
        ui.waitForIdle()
        page(2).assertIsDisplayed()
    }

    @Test fun pinchedSmallItIsPutAway() {
        open()
        page(1).performTouchInput { pinch(center - Offset(400f, 0f), center - Offset(80f, 0f), center + Offset(400f, 0f), center + Offset(80f, 0f)) }
        ui.waitForIdle()
        assertEquals(1, left)
    }

    @Test fun aTapOnTheEdgeTurnsThePage() {
        open()
        page(1).performTouchInput { down(Offset(width - 20f, height / 2f)); up() }
        ui.mainClock.advanceTimeBy(1200); ui.waitForIdle()
        page(2).assertIsDisplayed()
        page(2).performTouchInput { down(Offset(20f, height / 2f)); up() }
        ui.mainClock.advanceTimeBy(1200); ui.waitForIdle()
        page(1).assertIsDisplayed()
        page(1).performTouchInput { down(Offset(20f, height / 2f)); up() }
        ui.mainClock.advanceTimeBy(900)
        ui.onNodeWithContentDescription("Back").assertDoesNotExist() // nothing before it: the tap is for the controls
    }

    @Test fun theWheelRollsInTenthsAndComesToRestOnOne() {
        val heard = mutableListOf<Int>()
        ui.setContent { SiphonTheme(Look()) { com.antharmaya.siphon.ui.app.SpeedWheel(10, { heard += it }) } }
        val wheel = ui.onNodeWithContentDescription("Speed")
        wheel.performTouchInput { down(center); repeat(12) { moveBy(Offset(-8.dp.toPx(), 0f), 40) }; advanceEventTime(300); up() }
        ui.waitForIdle()
        assertEquals("rolled left it goes faster, a tenth at a time", heard, (11..heard.last()).toList())
        org.junit.Assert.assertTrue("$heard", heard.last() in 13..15) // here no time passes on the phone's clock, so it counts as a flick
        ui.onNodeWithText("Normal speed").performClick()
        ui.waitForIdle()
        assertEquals(10, heard.last())
    }

    @Test fun theFilmIsSqueezedOrPushed() {
        val heard = mutableListOf<Int>()
        ui.mainClock.autoAdvance = false // the film never stops running by itself
        ui.setContent { SiphonTheme(Look()) { com.antharmaya.siphon.ui.app.SpeedFilm(10, emptyList(), "x", false, { heard += it }) } }
        val film = ui.onNodeWithContentDescription("Speed")
        film.performTouchInput { pinch(center - Offset(300f, 0f), center - Offset(200f, 0f), center + Offset(300f, 0f), center + Offset(200f, 0f)) }
        ui.mainClock.advanceTimeBy(1500)
        assertEquals("two thirds as wide, half as fast again", 15, heard.last())
        film.performTouchInput { down(center); moveBy(Offset(-44.dp.toPx(), 0f)); up() }
        ui.mainClock.advanceTimeBy(1500)
        assertEquals("pushed left, slower", 13, heard.last())
    }
}
