package com.antharmaya.siphon.engine

import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import androidx.test.core.app.ApplicationProvider
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class SaverTest {
    @get:Rule val tmp = TemporaryFolder()

    /** Says no to subtitles in Downloads, as Android 11 does. */
    private inner class Eleven : ContentProvider() {
        val asked = mutableListOf<Pair<String?, String?>>()
        val file: File by lazy { tmp.newFile("kept") }
        override fun onCreate() = true
        override fun insert(uri: Uri, v: ContentValues?): Uri {
            val mime = v!!.getAsString(MediaStore.Downloads.MIME_TYPE)
            asked += v.getAsString(MediaStore.Downloads.DISPLAY_NAME) to mime
            require("subrip" !in mime) { "Primary directory Download not allowed for $uri; allowed directories are [Music, Movies]" }
            return Uri.withAppendedPath(uri, "7")
        }
        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_WRITE_ONLY)
        override fun query(uri: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?) = null
        override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<String>?) = 1
        override fun delete(uri: Uri, s: String?, a: Array<String>?) = 1
        override fun getType(uri: Uri): String? = null
    }

    @Test fun subtitlesLieBesideTheirFilmAlsoWhereAndroidWantsThemElsewhere() {
        val c = ApplicationProvider.getApplicationContext<Application>()
        val phone = Eleven().apply { attachInfo(c, android.content.pm.ProviderInfo().apply { authority = "media" }) }; ShadowContentResolver.registerProviderInternal("media", phone)
        val from = tmp.newFile("a.srt").apply { writeText("1\n00:00:01,000 --> 00:00:02,000\nHello\n") }
        val saved = MediaStoreSaver.saveFileToDownloads(c, from, "Film.en.srt", "application/x-subrip", "Files")
        assertEquals("Film.en.srt", saved.name)
        assertEquals(listOf("Film.en.srt" to "application/x-subrip", "Film.en.srt" to "application/octet-stream"), phone.asked)
        assertEquals(from.readText(), phone.file.readText())
    }
}
