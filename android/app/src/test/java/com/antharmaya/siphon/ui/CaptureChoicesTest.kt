package com.antharmaya.siphon.ui

import android.app.Application
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import com.antharmaya.siphon.engine.CaptureInspector
import com.antharmaya.siphon.model.SniffedMedia
import com.antharmaya.siphon.ui.screens.CaptureChoices
import com.antharmaya.siphon.ui.theme.Look
import com.antharmaya.siphon.ui.theme.Motion
import com.antharmaya.siphon.ui.theme.SiphonTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w390dp-h820dp-xxhdpi")
class CaptureChoicesTest {
    @get:Rule val rule = createComposeRule()

    /** A site that gives one video twice and a piece of it: the whole first, the repeat gone, no word about how it is sent. */
    @Test fun theWholeFirstAndNothingTwice() {
        fun m(q: String) = SniffedMedia(url = "https://a.example/share/streaming?$q", kind = "hls", mimeType = "application/vnd.apple.mpegurl", title = "Lecture 1.mp4", headers = emptyMap())
        val all = listOf(m("part=1"), m("part=1&again"), m("whole"))
        val long = mapOf("part=1" to 30.0, "part=1&again" to 30.0, "whole" to 3_725.0)
        val known = all.associate { it.url to CaptureInspector.Details(it, "HLS", long[it.url.substringAfter('?')], null, emptyList()) }
        rule.setContent { SiphonTheme(Look(motion = Motion.STILL)) { CaptureChoices(all, known, {}, {}) } }
        rule.onAllNodes(hasText("Lecture 1", substring = true), useUnmergedTree = true).assertCountEquals(2)
        rule.onAllNodes(hasText("HLS", substring = true), useUnmergedTree = true).assertCountEquals(0)
        fun top(s: String) = rule.onNode(hasText(s, substring = true), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.top
        assertTrue("the whole comes first", top("1:02:05") < top("0:30"))
    }
}
