package com.antharmaya.siphon.ui

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.antharmaya.siphon.model.Giver
import com.antharmaya.siphon.model.Held
import com.antharmaya.siphon.model.InnerFile
import com.antharmaya.siphon.model.Inside
import com.antharmaya.siphon.model.Reins
import com.antharmaya.siphon.model.Turn
import com.antharmaya.siphon.ui.app.InsidePart
import com.antharmaya.siphon.ui.app.InsideScreen
import com.antharmaya.siphon.ui.theme.Look
import com.antharmaya.siphon.ui.theme.Motion
import com.antharmaya.siphon.ui.theme.SiphonTheme
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w390dp-h820dp-xxhdpi")
class InsideScreenTest {
    @get:Rule val rule = createComposeRule()
    private val did = mutableListOf<String>()
    private var held by mutableStateOf(Held(upKb = 200))
    private val reins = object : Reins {
        override fun inOrder(on: Boolean) { did += "order $on"; held = held.copy(inOrder = on) }
        override fun limits(downKb: Int, upKb: Int) { did += "limits $downKb $upKb"; held = held.copy(downKb = downKb, upKb = upKb) }
        override fun morePeople() { did += "more" }
        override fun turn(file: Int, turn: Turn) { did += "$file $turn" }
    }
    private val files = listOf(
        InnerFile(0, "Lectures/01 Waves and light.mp4", 734_003_200, 1f, Turn.YES), InnerFile(1, "Lectures/02 Lenses.mp4", 698_351_616, .62f, Turn.FIRST),
        InnerFile(2, "Lectures/03 Colour.mp4", 812_646_400, .18f, Turn.YES), InnerFile(3, "Lectures/04 Lasers.mp4", 540_016_640, 0f, Turn.NO),
        InnerFile(4, "Notes/Chapter 1.pdf", 4_404_019, 1f, Turn.YES), InnerFile(5, "Notes/Chapter 2.pdf", 6_291_456, .4f, Turn.YES), InnerFile(6, "cover.jpg", 310_380, 1f, Turn.YES),
    )
    .map { if (it.name.endsWith("mp4")) it.copy(path = "Optics/" + it.name, ready = it.here > .5f) else it }
    private val torrent get() = Inside(
        map = List(160) { i -> if (i < 70) 1f else if (i % 7 == 0) .6f else if (i % 11 == 0) 1f else 0f }, common = List(160) { i -> if (i in 130..141) .0f else .8f }, now = setOf(70, 75, 91, 104),
        says = "486 of 1055 pieces are here", giversSay = "47 people, 12 giving right now. All of it is out there, 31 times over",
        givers = listOf(Giver("A desktop app 5.3", "Has all of it, gave 42 MB", 1f, 1_422_840), Giver("A home server 4.1", "Has 64%, gave 18 MB, got 2 MB", .64f, 762_027, 4000), Giver("A phone app 2.2", "Has 12%", .12f), Giver("A seed box 2.1", "Has all of it", 1f, 244_768)),
        lists = listOf("tracker.opentrackr.org" to true, "explodie.org" to null, "tracker.torrent.eu.org" to false), files = files,
        numbers = listOf("Arrived" to "1.3 GB of 2.6 GB", "Coming in" to "4.7 MB/s", "Given" to "96 MB, 7% of what you took", "Going out" to "180 KB/s", "Known people" to "212, 47 connected", "Pieces" to "1055 of 2 MB", "Working for" to "6:12"),
        rates = List(60) { i -> (3_000_000 + 1_800_000 * kotlin.math.sin(i / 6.0) + (i % 5) * 160_000).toLong() }, held = held,
    )

    private fun show(first: InsidePart? = null, inside: Inside = torrent, r: Reins? = reins) = rule.setContent { SiphonTheme(Look(motion = Motion.STILL)) { InsideScreen("Optics, first term", inside.copy(held = inside.held?.let { held }), "4.7 MB/s", r, { did += "back" }, first) } }
    private fun shoot(n: String) = rule.onNode(isRoot()).captureRoboImage("build/screens/inside-$n.png")

    @Test fun severalFilesArePickedAndPutFirst() {
        show()
        rule.onNodeWithText("03 Colour.mp4").performClick()
        rule.onNodeWithText("Chapter 2.pdf").performClick()
        rule.onNodeWithText("2 picked").assertIsDisplayed()
        shoot("picked")
        rule.onNodeWithText("First").performClick()
        assertEquals(setOf("2 FIRST", "5 FIRST"), did.toSet())
    }

    @Test fun aFileFillsWhileItIsLookedAt() {
        var here by mutableStateOf(.18f)
        rule.setContent { SiphonTheme(Look(motion = Motion.STILL)) { InsideScreen("Optics", torrent.copy(files = files.map { if (it.index == 2) it.copy(here = here) else it }), null, reins, {}) } }
        rule.onNodeWithText("18%").assertIsDisplayed()
        here = .71f
        rule.onNodeWithText("71%").assertIsDisplayed()
    }

    @Test fun itIsSteered() {
        show(InsidePart.STEER)
        rule.onNodeWithText("From start to end").performClick()
        rule.onNodeWithText("2 MB").performClick()
        rule.onNodeWithText("A little").performClick()
        rule.onNodeWithText("Ask for more people").performClick()
        assertEquals(listOf("order true", "limits 2048 200", "limits 2048 20", "more"), did)
        shoot("steer")
    }

    /** One file is shown too, and it can be played while it arrives. */
    @Test fun aSingleFileIsShownAndPlayed() {
        rule.setContent { SiphonTheme(Look(motion = Motion.STILL)) { InsideScreen("Lenses", torrent.copy(files = files.subList(1, 2)), "4.7 MB/s", reins, {}, onPlay = { did += "play ${it.index}" }) } }
        rule.onNodeWithText("Files").assertIsDisplayed()
        shoot("one")
        rule.onNodeWithText("02 Lenses.mp4").performClick()
        assertEquals(listOf("play 1"), did)
    }

    @Test fun files() { show(); rule.waitForIdle(); shoot("files") }
    @Test fun people() { show(InsidePart.FROM); rule.waitForIdle(); shoot("people") }
    @Test fun numbers() { show(InsidePart.NUMBERS); rule.waitForIdle(); shoot("numbers") }
}
