package com.antharmaya.siphon.ui

import android.app.Application
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.assertCountEquals
import androidx.test.core.app.ApplicationProvider
import com.antharmaya.siphon.data.Album
import com.antharmaya.siphon.data.LibraryItem
import com.antharmaya.siphon.data.SiphonPrefs
import com.antharmaya.siphon.ui.app.AlbumScreen
import com.antharmaya.siphon.ui.app.LibraryScreen
import com.antharmaya.siphon.ui.app.kindsIn
import com.antharmaya.siphon.ui.app.shelvesFor
import com.antharmaya.siphon.ui.theme.Look
import com.antharmaya.siphon.ui.theme.Motion
import com.antharmaya.siphon.ui.theme.SiphonTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Every bar of kinds offers only what is there, and keeps its place when a kind comes or goes. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w390dp-h820dp-xxhdpi")
class ShelvesTest {
    @get:Rule val ui = createComposeRule()

    private fun thing(n: Int, name: String, mime: String) = LibraryItem("content://x/$name$n", "$name $n", mime, 1_000_000, 1_790_000_000_000 - n, "$name $n", "a.example")
    private val films = List(3) { thing(it, "film.mp4", "video/mp4") }
    private val shots = List(4) { thing(it, "shot.png", "image/png") }
    private val songs = List(2) { thing(it, "song.mp3", "audio/mpeg") }

    @Test
    fun theKindsHeldInTheShelvesOrder() {
        assertEquals(listOf(LibraryItem.Kind.VIDEO, LibraryItem.Kind.PHOTO), kindsIn(shots + films))
        assertEquals(listOf(LibraryItem.Kind.SOUND), kindsIn(emptyList(), listOf(LibraryItem.Kind.SOUND)))
        assertEquals(listOf<LibraryItem.Kind?>(null), shelvesFor(kindsIn(shots)))
        assertEquals(listOf<LibraryItem.Kind?>(null), shelvesFor(emptyList()))
        assertEquals(listOf(null, LibraryItem.Kind.VIDEO, LibraryItem.Kind.PHOTO), shelvesFor(kindsIn(films + shots)))
    }

    private fun library(items: List<LibraryItem>?) {
        val prefs = SiphonPrefs(ApplicationProvider.getApplicationContext())
        ui.setContent { SiphonTheme(Look(motion = Motion.STILL)) { LibraryScreen(items, prefs, rememberLazyGridState(), {}, {}) { _, _ -> } } }
    }

    @Test
    fun theLibraryOffersOnlyWhatItHolds() {
        library(films + shots)
        ui.onNodeWithText("All").assertIsDisplayed()
        ui.onNodeWithText("Video").assertIsDisplayed()
        ui.onNodeWithText("Photos").assertIsDisplayed()
        listOf("Sound", "Reading", "Files").forEach { ui.onNodeWithText(it).assertDoesNotExist() }
        ui.onNodeWithText("Photos").performClick()
        ui.onNode(hasText("Photos") and isSelected()).assertExists()
    }

    @Test
    fun oneKindNeedsNoBar() {
        library(shots)
        listOf("All", "Video", "Sound", "Photos", "Reading", "Files").forEach { ui.onNodeWithText(it).assertDoesNotExist() }
        ui.onAllNodes(hasContentDescription("shot.png 0", substring = true)).onFirst().assertExists()
    }

    @Test
    fun theShelfStaysWhenAnotherKindComes() {
        val prefs = SiphonPrefs(ApplicationProvider.getApplicationContext())
        val held = mutableStateOf(films + shots)
        ui.setContent { SiphonTheme(Look(motion = Motion.STILL)) { LibraryScreen(held.value, prefs, rememberLazyGridState(), {}, {}) { _, _ -> } } }
        ui.onNodeWithText("Photos").performClick()
        ui.waitForIdle()
        held.value = films + shots + songs
        ui.waitForIdle()
        ui.onNodeWithText("Sound").assertIsDisplayed()
        ui.onNode(hasText("Photos") and isSelected()).assertExists("still on Photos after Sound arrived before it")
        // Its own kind gone, it is back on All.
        held.value = films + songs
        ui.waitForIdle()
        ui.onNodeWithText("Photos").assertDoesNotExist()
        ui.onNode(hasText("All") and isSelected()).assertExists()
    }

    @Test
    fun aPhoneFolderOffersPhotosAndVideoOnlyWhenItHoldsBoth() {
        val prefs = SiphonPrefs(ApplicationProvider.getApplicationContext())
        val folder = mutableStateOf(Album("folder:1", "Screenshots", shots))
        ui.setContent { SiphonTheme(Look(motion = Motion.STILL)) { AlbumScreen(folder.value, prefs, {}, { _, _ -> }) { _, _ -> } } }
        ui.onNodeWithText("Video").assertDoesNotExist()
        folder.value = Album("folder:1", "Screenshots", shots + films.take(1))
        ui.waitForIdle()
        ui.onNodeWithText("Video").performClick()
        ui.onAllNodes(hasContentDescription("film.mp4 0", substring = true)).onFirst().assertExists()
        ui.onAllNodes(hasContentDescription("shot.png 0", substring = true)).assertCountEquals(0)
    }
}
