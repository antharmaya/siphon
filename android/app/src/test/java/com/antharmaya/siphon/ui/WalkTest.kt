package com.antharmaya.siphon.ui

import android.content.Intent
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.antharmaya.siphon.MainActivity
import com.antharmaya.siphon.SiphonApp
import com.antharmaya.siphon.data.SiphonPrefs
import com.antharmaya.siphon.model.JobProgress
import com.antharmaya.siphon.model.LocalJobRecord
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Walks the real app through its screens: a crash or a dead button on the way fails here, not on a phone. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = SiphonApp::class, qualifiers = "w390dp-h844dp-xhdpi")
class WalkTest {
    @get:Rule val ui = createEmptyComposeRule()

    private fun pass(ms: Long = 1600) = ui.mainClock.advanceTimeBy(ms)
    /** Lets the screen take the tap in before time moves on, as a phone does every frame. */
    private fun SemanticsNodeInteraction.tap() {
        // Between two pictures there may be nothing to touch yet; a finger waits too.
        runCatching { performClick() }.onFailure { ui.waitForIdle(); pass(400); performClick() }
        Snapshot.sendApplyNotifications()
        ui.waitForIdle()
        pass()
    }
    /** For what takes real time (an engine starting), let both clocks run. */
    private fun waitFor(t: String) { repeat(200) { if (ui.onAllNodesWithText(t, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()) return; Thread.sleep(100); Snapshot.sendApplyNotifications(); pass(120) } }
    private fun text(t: String) = ui.onNodeWithText(t, useUnmergedTree = true)
    private fun button(t: String) = ui.onNodeWithContentDescription(t, useUnmergedTree = true)

    private fun launch(jobs: List<LocalJobRecord> = emptyList(), intent: Intent? = null, asked: Boolean = true, body: () -> Unit) {
        val app = ApplicationProvider.getApplicationContext<SiphonApp>()
        SiphonPrefs(app).saveLocalJobs(jobs)
        SiphonPrefs(app).whereAnswered = asked
        app.onCreate()
        ui.mainClock.autoAdvance = false
        (if (intent == null) ActivityScenario.launch(MainActivity::class.java) else ActivityScenario.launch<MainActivity>(intent)).use { pass(3000); body() }
    }

    private val jobs = listOf(
        LocalJobRecord("a1", "https://vimeo.com/1", "paused", "queued", "A paused film", progress = JobProgress(40.0), added = "2026-12-22T08:00:00"),
        LocalJobRecord("b1", "https://vimeo.com/2", "error", "failed", "Private clip", error = "ERROR: login required", added = "2026-12-22T08:01:00", tried = listOf(listOf("ytdlp", "no"))),
        LocalJobRecord("c1", "https://v.example/3", "done", "saved", "An old film", added = "2026-12-21T08:00:00", finished = "2026-12-21T08:00:00"),
        LocalJobRecord("g1", "https://v.example/4", "done", "saved", "Part one", added = "2026-12-20T08:00:00", finished = "2026-12-20T08:00:00", groupId = "g", groupTitle = "Talks", groupIndex = 1),
        LocalJobRecord("g2", "https://v.example/5", "done", "saved", "Part two", added = "2026-12-20T08:00:00", finished = "2026-12-20T08:00:00", groupId = "g", groupTitle = "Talks", groupIndex = 2),
    )

    @Test
    fun theFirstOpenAsksWhereDownloadsGo() = launch(asked = false) {
        val prefs = SiphonPrefs(ApplicationProvider.getApplicationContext<SiphonApp>())
        repeat(3) { Snapshot.sendApplyNotifications(); ui.waitForIdle(); pass() } // the opening ends, then the sheet comes up
        text("Where should downloads go?").assertIsDisplayed()
        text("By kind").tap()
        text("Keep it").tap()
        text("Where should downloads go?").assertDoesNotExist()
        org.junit.Assert.assertEquals(com.antharmaya.siphon.model.Choices.Folders.KIND, prefs.choices.folders)
        org.junit.Assert.assertTrue(prefs.whereAnswered)
    }

    @Test
    fun firstOpenThenEveryPlace() = launch {
        text("Found something worth keeping?").assertIsDisplayed()
        button("Connections").tap()
        text("This phone does it all").assertIsDisplayed()
        button("Add a machine").tap()
        text("My server or NAS").tap()
        text("What does it show?").assertIsDisplayed()
        button("Back").tap()
        text("Where is it?").assertIsDisplayed()
        button("Back").tap()
        button("Back").tap()
        text("Library").tap()
        text("Everything you kept").assertIsDisplayed()
        text("Sound").tap()
        text("Everything you kept").assertIsDisplayed()
        ui.onNode(androidx.compose.ui.test.hasScrollToIndexAction() and androidx.compose.ui.test.hasAnyDescendant(androidx.compose.ui.test.hasText("What you download shows up here, with its picture.")), useUnmergedTree = true).performTouchInput { swipeLeft() }
        pass()
        ui.onNode(androidx.compose.ui.test.hasText("Photos") and androidx.compose.ui.test.isSelected()).assertExists("a swipe moves to the next kind")
        button("Smaller pictures").tap()
        button("Back").tap()
        button("Settings").tap()
        text("List").tap()
        text("Downloads").tap()
        text("4").tap()
        text("4 downloads side by side").assertIsDisplayed()
        text("Files").tap()
        text("By kind").tap()
        text("Videos").assertIsDisplayed()
        text("Engines").tap()
        text("Update the engines").assertIsDisplayed()
        button("Back").tap()
        text("Found something worth keeping?").assertIsDisplayed()
        text("Paste a link").tap()
        text("Paste or type the link").assertIsDisplayed()
        button("Close").tap()
        text("Paste a link").assertIsDisplayed()
    }

    @Test
    fun jobsOpenAndAct() = launch(jobs) {
        text("One needs a sign-in").assertIsDisplayed()
        text("Private clip").tap()
        text("Sign in to vimeo.com").assertIsDisplayed()
        text("Siphon tried the page.").assertExists()
        button("See the log").tap()
        text("ERROR: login required").assertExists()
        button("Back").tap()
        button("Back").tap()
        text("A paused film").tap()
        text("Carry on").assertIsDisplayed()
        text("Stop and remove").tap()
        text("Yes, stop it").tap()
        assert(ui.onAllNodesWithText("A paused film", useUnmergedTree = true).fetchSemanticsNodes().isEmpty()) { "removed job still shown" }
        text("Private clip").assertIsDisplayed()
        text("Talks").performScrollTo().tap()
        text("Part two").tap()
        button("Back").tap()
        text("All 2 saved").assertIsDisplayed()
    }

    /** Two taps in a row on Download put it in the list twice, and from then on the app closed each time it was opened. */
    @Test
    fun tappingTwiceIsOneDownload() {
        val app = ApplicationProvider.getApplicationContext<SiphonApp>()
        app.onCreate()
        val o = com.antharmaya.siphon.model.GrabOptions("http://127.0.0.1:9/a.mp4", id = "twice")
        app.repository.submitGrab(o); app.repository.submitGrab(o)
        org.junit.Assert.assertEquals(1, app.repository.state.value.jobs.count { it.id == "twice" })
    }

    @Test
    fun aListThatWasDamagedOpensAndIsWholeAgain() = launch(listOf(jobs[2], jobs[2].copy(title = "The same again"), jobs[1])) {
        text("An old film").assertIsDisplayed()
        org.junit.Assert.assertEquals(listOf("c1", "b1"), SiphonPrefs(ApplicationProvider.getApplicationContext<SiphonApp>()).let { ApplicationProvider.getApplicationContext<SiphonApp>().repository.state.value.jobs.map { j -> j.id } }.sortedDescending())
    }

    @Test
    fun aSharedLinkGoesStraightToItsScreen() {
        val app = ApplicationProvider.getApplicationContext<SiphonApp>()
        val share = Intent(app, MainActivity::class.java).setAction(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "Look at this http://127.0.0.1:9/film")
        launch(intent = share) {
            text("Download").assertIsDisplayed()
            waitFor("More")
            text("More").tap()
            waitFor("Just the sound")
            text("Just the sound").tap()
            text("Skip sponsors").performScrollTo().assertIsDisplayed()
            text("Download").tap()
            text("Paste a link").assertIsDisplayed()
        }
    }
}
