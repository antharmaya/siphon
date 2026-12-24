package com.antharmaya.siphon

import android.app.Application
import android.os.Looper
import androidx.annotation.OptIn
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.util.UnstableApi
import com.antharmaya.siphon.data.LibraryItem
import com.antharmaya.siphon.ui.app.NowBar
import com.antharmaya.siphon.ui.theme.Look
import com.antharmaya.siphon.ui.theme.Motion
import com.antharmaya.siphon.ui.theme.SiphonTheme
import com.github.takahirom.roborazzi.captureRoboImage
import com.google.common.util.concurrent.Futures
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** A song goes on when its screen is closed, and its screen takes it up again. */
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w390dp-h820dp-xxhdpi")
class PlaybackTest {
    @get:Rule val ui = createComposeRule()

    private class Stub : SimpleBasePlayer(Looper.getMainLooper()) {
        var plays = true; var state = Player.STATE_READY; var released = false
        val put = mutableListOf<String>()
        private var list = listOf(MediaItemData.Builder("a").setDurationUs(200_000_000).build())
        override fun getState(): State = State.Builder().setAvailableCommands(Player.Commands.Builder().addAllCommands().build()).setPlaylist(list).setPlaybackState(state).setPlayWhenReady(plays, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST).setContentPositionMs(80_000).build()
        override fun handleSetPlayWhenReady(on: Boolean) = Futures.immediateVoidFuture().also { plays = on }
        override fun handlePrepare() = Futures.immediateVoidFuture().also { state = Player.STATE_READY }
        override fun handleSetMediaItems(items: MutableList<MediaItem>, startIndex: Int, startPositionMs: Long) = Futures.immediateVoidFuture().also { items.forEach { put += it.localConfiguration!!.uri.toString() } }
        override fun handleRelease() = Futures.immediateVoidFuture().also { released = true }
        fun ends() { check(playbackState == Player.STATE_READY); state = Player.STATE_ENDED; invalidateState(); shadowOf(Looper.getMainLooper()).idle() }
    }

    private fun song(n: Int) = LibraryItem("content://x/$n", "s$n.m4a", "audio/mp4", 1, 0, "Song $n", source = "songs.example")
    private val songs = listOf(song(1), song(2), LibraryItem("content://x/v", "v.mp4", "video/mp4", 1, 0, "A film"))

    @After fun quiet() = Playback.drop()

    @Test fun itsOwnScreenTakesItUpAgain() {
        val p = Stub(); Playback.keep(p, songs, songs[0], null)
        assertNull("another song's screen doesn't", Playback.take(songs[1].uri))
        assertSame(p, Playback.take(songs[0].uri)!!.player)
        assertNull(Playback.now); assertTrue(!p.released)
    }

    @Test fun theNextSongFollowsAndAFilmDoesNot() {
        val p = Stub(); Playback.keep(p, songs, songs[0], null)
        p.ends()
        assertEquals("Song 2", Playback.now!!.item.title); assertEquals(listOf(songs[1].uri), p.put)
        p.ends()
        assertNull(Playback.now); assertTrue(p.released)
    }

    @Test fun oneSongAtATime() {
        val a = Stub(); val b = Stub()
        Playback.keep(a, songs, songs[0], null); Playback.keep(b, songs, songs[1], null)
        assertTrue(a.released); assertEquals("Song 2", Playback.now!!.item.title)
    }

    @Test fun theBar() {
        val p = Stub(); Playback.keep(p, songs, songs[0], null)
        var opened = 0
        ui.setContent { SiphonTheme(Look(motion = Motion.STILL)) { Playback.now?.let { n -> Box(Modifier.padding(20.dp)) { NowBar(n, { opened++ }) } } } }
        ui.onNodeWithText("Song 1").assertIsDisplayed()
        ui.mainClock.advanceTimeBy(600)
        ui.onRoot().captureRoboImage("build/screens/now-bar.png")
        ui.onNodeWithContentDescription("Pause").performClick(); ui.waitForIdle()
        assertTrue(!p.plays); ui.onNodeWithContentDescription("Play").assertIsDisplayed()
        ui.onNodeWithText("Song 1").performClick(); assertEquals(1, opened)
        ui.onNodeWithContentDescription("Close").performClick(); ui.waitForIdle()
        assertTrue(p.released); ui.onNodeWithText("Song 1").assertDoesNotExist()
    }
}
