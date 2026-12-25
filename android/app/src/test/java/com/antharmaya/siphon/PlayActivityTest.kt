package com.antharmaya.siphon

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.antharmaya.siphon.data.LibraryItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Siphon stands among the apps that can play or show a file, and takes what they hand over. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30, 35], application = Application::class)
class PlayActivityTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private fun offered(i: Intent) = app.packageManager.queryIntentActivities(i.setPackage(app.packageName), 0).map { it.activityInfo.name.substringAfterLast('.') }
    private val film = Uri.parse("content://some.gallery/video/7")

    @Test fun itIsOfferedForVideoSoundAndPhotos() {
        listOf("video/mp4", "video/x-matroska", "audio/mpeg", "image/jpeg").forEach { type ->
            assertEquals(type, listOf("PlayActivity"), offered(Intent(Intent.ACTION_VIEW).setDataAndType(film, type)))
            // Shared, it can be kept as well as played.
            assertEquals("shared $type", listOf("GetActivity", "PlayActivity"), offered(Intent(Intent.ACTION_SEND).setType(type)).sorted())
            assertEquals("several $type", listOf("GetActivity", "PlayActivity"), offered(Intent(Intent.ACTION_SEND_MULTIPLE).setType(type)).sorted())
        }
    }

    @Test fun aFileSharedAsAnythingFindsOneGet() {
        // Some apps call every file "*/*": once that showed two "Get with Siphon", one of them a torrent reader.
        assertEquals(listOf("GetActivity", "PlayActivity"), offered(Intent(Intent.ACTION_SEND).setType("*/*")).sorted())
        assertEquals(listOf("GetActivity"), offered(Intent(Intent.ACTION_SEND).setType("application/x-bittorrent")))
        assertEquals(listOf("GetActivity"), offered(Intent(Intent.ACTION_SEND).setType("application/pdf")))
    }

    @Test fun aLinkAndADocumentStayWithTheRest() {
        assertEquals(listOf("GetActivity"), offered(Intent(Intent.ACTION_SEND).setType("text/plain")))
        assertTrue(offered(Intent(Intent.ACTION_VIEW).setDataAndType(film, "application/pdf")).isEmpty())
    }

    @Test fun whatIsHandedOverIsTaken() {
        val one = PlayActivity.handed(app, Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse("content://a/My%20film.mkv"), "video/x-matroska"))
        assertEquals(LibraryItem.Kind.VIDEO, one.single().kind)
        assertEquals("My film", one[0].title)
        val several = PlayActivity.handed(app, Intent(Intent.ACTION_SEND_MULTIPLE).setType("image/*").putParcelableArrayListExtra(Intent.EXTRA_STREAM, arrayListOf(Uri.parse("content://a/1"), Uri.parse("content://a/2"), Uri.parse("content://a/1"))))
        assertEquals(2, several.size)
        assertTrue("a web address isn't a file", PlayActivity.handed(app, Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse("https://x.example/a.mp4"), "video/mp4")).isEmpty())
        assertTrue(PlayActivity.handed(app, Intent(Intent.ACTION_VIEW)).isEmpty())
    }
}
