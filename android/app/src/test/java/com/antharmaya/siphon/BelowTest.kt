package com.antharmaya.siphon

import android.app.Application
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.antharmaya.siphon.data.Below
import com.antharmaya.siphon.data.LibraryItem
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The folder below: things move in whole, and nothing outside it can be deleted through it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class BelowTest {
    private val c get() = ApplicationProvider.getApplicationContext<Application>()
    private fun file(name: String, text: String) = File(c.cacheDir, name).apply { writeText(text) }
    private fun item(f: File) = LibraryItem(Uri.fromFile(f).toString(), f.name, "image/jpeg", f.length(), 0, f.nameWithoutExtension)

    @Test fun broughtWholeAndGoneFromWhereItWas() {
        val f = file("lake.jpg", "a picture")
        assertTrue(Below.bring(c, item(f)))
        assertFalse("the original is gone", f.exists())
        val there = Below.load(c).single()
        assertEquals("lake.jpg", there.name); assertEquals(9L, there.size)
        // The same name again lands beside it, never over it.
        assertTrue(Below.bring(c, item(file("lake.jpg", "another one"))))
        assertEquals(2, Below.load(c).size)
    }

    @Test fun theKeyIsKnownByNameAndSizeWhereverItIs() {
        val f = file("key.jpg", "12345")
        assertEquals(Below.keyOf(item(f)), Below.keyOf(item(f).copy(uri = "content://media/external/downloads/7")))
    }

    @Test fun onlyItsOwnFilesCanBeDeletedAndTheyWaitInTheBin() {
        val outside = file("mine.jpg", "keep me")
        assertEquals(0, Below.delete(c, listOf(item(outside))))
        assertTrue(outside.exists())
        Below.bring(c, item(file("gone.jpg", "x")))
        assertEquals(1, Below.delete(c, listOf(Below.load(c).first { it.name == "gone.jpg" })))
        assertTrue(Below.load(c).none { it.name == "gone.jpg" })
        val binned = Below.binned(c).single()
        assertEquals("gone.jpg", binned.name)
        // The bin is part of the folder: nothing in it is shown or shared anywhere else.
        assertTrue(Below.owns(binned.uri))
        assertEquals(1, Below.putBack(c, listOf(binned)))
        assertTrue(Below.load(c).any { it.name == "gone.jpg" })
    }

    @Test fun aSharedFileGoesStraightIn() {
        val shared = file("from-a-chat.mp4", "a clip")
        assertTrue(Below.keepShared(c, Uri.fromFile(shared)))
        assertTrue(Below.load(c).any { it.name == "from-a-chat.mp4" && it.size == 6L })
    }

    @Test fun aCopyWhoseOriginalStaysLeavesNoTrace() {
        val src = file("beach.jpg", "waves")
        val item = LibraryItem(android.net.Uri.fromFile(src).toString(), "beach.jpg", "image/jpeg", src.length(), 1L, "beach")
        val copy = Below.copyIn(c, item)!!
        assertTrue(src.exists()); assertTrue(Below.load(c).any { it.name == "beach.jpg" })
        Below.drop(c, copy)
        assertFalse(Below.load(c).any { it.name == "beach.jpg" }); assertTrue(src.exists())
    }

    @Test fun aDownloadKeptStraightBelowIsNowhereElse() {
        val part = file("part-77.mp4", "a film")
        val saved = Below.keep(c, part, "Evening at the lake.mp4", null)
        assertFalse(part.exists())
        assertEquals("Evening at the lake.mp4", saved.name); assertEquals("video/mp4", saved.mimeType)
        assertTrue(saved.uri.startsWith("file:") && saved.uri.contains("/below/"))
        assertTrue(Below.load(c).any { it.name == "Evening at the lake.mp4" })
    }

    @Test fun nothingIsLostWhenItCantBeRead() {
        val missing = item(File(c.cacheDir, "nowhere.jpg")).copy(size = 10)
        assertFalse(Below.bring(c, missing))
        assertTrue(Below.load(c).none { it.name == "nowhere.jpg" })
    }
}
