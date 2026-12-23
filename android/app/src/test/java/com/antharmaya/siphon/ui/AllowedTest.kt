package com.antharmaya.siphon.ui

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.antharmaya.siphon.ui.app.Allow
import com.antharmaya.siphon.ui.app.Allowed
import com.antharmaya.siphon.ui.app.Asking
import com.antharmaya.siphon.ui.theme.Look
import com.antharmaya.siphon.ui.theme.Motion
import com.antharmaya.siphon.ui.theme.Night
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
class AllowedTest {
    @get:Rule val rule = createComposeRule()

    @Test fun whereDownloadsGoIsAskedInOneLook() {
        val said = mutableListOf<com.antharmaya.siphon.model.Choices.Folders?>()
        rule.setContent { SiphonTheme(Look(motion = Motion.STILL)) { Box(Modifier.fillMaxSize().background(Night.Panel).padding(top = 60.dp)) { com.antharmaya.siphon.ui.app.WhereTo { said += it } } } }
        rule.onNodeWithText("By site").performClick()
        rule.onNode(isRoot()).captureRoboImage("build/screens/where.png")
        rule.onNodeWithText("Keep it").performClick()
        assertEquals(listOf(com.antharmaya.siphon.model.Choices.Folders.SITE), said)
    }

    @Test fun askedOnceInPlainWordsAndSeenInSettings() {
        val said = mutableListOf<Boolean>()
        rule.setContent {
            SiphonTheme(Look(motion = Motion.STILL)) {
                Box(Modifier.fillMaxSize().background(Night.Bg)) {
                    Column(Modifier.padding(20.dp)) {
                        Allowed { it == Allow.SHOW }
                        Box(Modifier.padding(top = 40.dp).background(Night.Panel).padding(top = 24.dp)) { Asking("Let downloads finish when Siphon is closed?", "This phone stopped one when you closed the app. What had arrived is kept, and it goes on now.", "Let them finish", "Not now") { said += it } }
                    }
                }
            }
        }
        rule.onNodeWithText("On").assertIsDisplayed()
        rule.onNodeWithText("Allow").assertIsDisplayed()
        rule.onNode(isRoot()).captureRoboImage("build/screens/allowed.png")
        rule.onNodeWithText("Let them finish").performClick()
        rule.onNodeWithText("Not now").performClick()
        assertEquals(listOf(true, false), said)
    }
}
