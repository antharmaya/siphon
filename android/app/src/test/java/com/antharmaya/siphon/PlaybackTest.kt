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
import com.antharmaya.siphon.data.soundBeside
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
        val sought = mutableListOf<Long>()
        override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int) = Futures.immediateVoidFuture().also { sought += positionMs }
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

    /** What the lock screen, headphones and watches ask for. */
    @Test fun thePhonesButtonsTurnToTheSongsBeside() {
        val mixed = listOf(song(1), songs[2], song(2))
        val inner = Stub(); val deck = Deck(inner); val went = mutableListOf<Int>()
        deck.go = { went += it }
        val told = mutableListOf<Boolean>()
        deck.addListener(object : Player.Listener { override fun onAvailableCommandsChanged(c: Player.Commands) { told += c.contains(Player.COMMAND_SEEK_TO_NEXT) } })
        fun can(c: Int) = deck.isCommandAvailable(c)
        assertTrue("alone there is no next", !can(Player.COMMAND_SEEK_TO_NEXT))
        deck.near(mixed.soundBeside(mixed[0].uri, -1) != null, mixed.soundBeside(mixed[0].uri, 1) != null); shadowOf(Looper.getMainLooper()).idle()
        assertTrue(can(Player.COMMAND_SEEK_TO_NEXT)); assertTrue(!can(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)); assertEquals("the phone is told", true, told.last())
        deck.seekToNext(); assertEquals(listOf(1), went)
        deck.near(true, false)
        deck.seekToPrevious(); assertEquals("80 seconds in, it starts again", listOf(1), went); assertEquals(listOf(0L), inner.sought)
        deck.seekToPreviousMediaItem(); assertEquals(listOf(1, -1), went)
        assertEquals("past the film", 2, mixed.soundBeside(mixed[0].uri, 1)); assertNull(mixed.soundBeside(mixed[2].uri, 1)); assertNull(mixed.soundBeside("gone", 1))
    }

    @Test fun aCardNamesWhoMadeItAndNeverASite() {
        fun of(title: String, by: String?) = com.antharmaya.siphon.ui.app.played(song(1).copy(title = title, by = LibraryItem.maker(by)), emptyList()).mediaMetadata.let { it.title.toString() to it.artist?.toString() }
        assertEquals("Long Way" to "Asha", of("Asha - Long Way", "Asha - Topic"))
        assertEquals("Ashanti" to "Asha", of("Ashanti", "Asha"))
        assertEquals("Song 1" to null, of("Song 1", "<unknown>"))
        assertEquals("Asha - " to "Asha", of("Asha - ", "Asha"))
    }

    @Test @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE) fun aCoverIsASquareWithoutBars() {
        val b = android.graphics.Bitmap.createBitmap(480, 360, android.graphics.Bitmap.Config.ARGB_8888)
        android.graphics.Canvas(b).apply { drawColor(android.graphics.Color.BLACK); drawRect(0f, 45f, 480f, 315f, android.graphics.Paint().apply { color = android.graphics.Color.RED }) }
        val s = Covers.square(b)
        assertEquals(270, s.width); assertEquals(270, s.height)
        for (y in listOf(1, 135, 268)) assertEquals("line $y", android.graphics.Color.RED, s.getPixel(135, y))
        java.io.File("build/screens").mkdirs()
        listOf("s2.m4a", "BAD TIMES").forEachIndexed { i, n -> java.io.File("build/screens/cover-$i.png").outputStream().use { o -> Covers.drawn(n).compress(android.graphics.Bitmap.CompressFormat.PNG, 90, o) } }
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
