package com.antharmaya.siphon.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** The folder below's albums and bin: things move between them whole, keep where they came from, and the bin forgets after 30 days. */
class BelowStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun store() = BelowStore(tmp.root)
    private fun put(s: BelowStore, name: String, text: String = name): File = File(s.dir, name).apply { writeText(text) }

    @Test fun albumsHoldWhatIsPutInThemAndGoWhenEmpty() {
        val s = store()
        put(s, "a.jpg"); put(s, "b.mp4"); put(s, "c.pdf")
        s.setAlbum(listOf("a.jpg", "b.mp4"), "  Trips\t2026 ")
        assertEquals(listOf("Trips 2026"), s.albums())
        assertEquals("Trips 2026", s.files().first { it.file.name == "a.jpg" }.album)
        s.setAlbum(listOf("a.jpg", "b.mp4"), null)
        assertTrue(s.albums().isEmpty())
    }

    @Test fun theBinKeepsItsAlbumAndWhereItLivedAndPutsItBack() {
        val s = store()
        put(s, "a.jpg", "photo")
        File(s.from, "a.jpg").writeText("DCIM/Camera\n123")
        s.setAlbum(listOf("a.jpg"), "Trips")
        assertEquals(1, s.toBin(listOf("a.jpg"), now = 1000))
        assertTrue(s.files().isEmpty())
        val (f, b) = s.binned(now = 2000).single()
        assertEquals("a.jpg", b.was); assertEquals("Trips", b.album)
        // Something new took the name meanwhile: the one put back gets the next free name, and all it knew.
        put(s, "a.jpg", "new")
        assertEquals(1, s.putBack(listOf(f.name)))
        val back = s.files().first { it.file.name != "a.jpg" }
        assertEquals("a_1.jpg", back.file.name)
        assertEquals("photo", back.file.readText())
        assertEquals("Trips", back.album)
        assertEquals("DCIM/Camera\n123", File(s.from, "a_1.jpg").readText())
        assertTrue(s.binned().isEmpty())
    }

    @Test fun afterThirtyDaysTheBinForgets() {
        val s = store()
        put(s, "old.jpg"); put(s, "new.jpg")
        s.toBin(listOf("old.jpg"), now = 0)
        s.toBin(listOf("new.jpg"), now = 29 * BelowStore.DAY)
        val left = s.binned(now = 31 * BelowStore.DAY)
        assertEquals(listOf("new.jpg"), left.map { it.second.was })
        assertFalse(File(s.bin, "old.jpg").exists())
    }

    @Test fun deletingForGoodTakesOnlyFromTheBin() {
        val s = store()
        put(s, "keep.jpg"); put(s, "go.jpg")
        s.toBin(listOf("go.jpg"))
        assertEquals(0, s.forget(listOf("keep.jpg")))
        assertEquals(1, s.forget(listOf("go.jpg")))
        assertTrue(s.binned().isEmpty())
        assertEquals(listOf("keep.jpg"), s.files().map { it.file.name })
    }

    @Test fun nothingOutsideTheFolderCanBeBinned() {
        val s = store()
        File(tmp.root, "secret.txt").writeText("x")
        assertEquals(0, s.toBin(listOf("../secret.txt")))
        assertTrue(File(tmp.root, "secret.txt").exists())
    }

    @Test fun shapesAreRememberedAndForgottenWithTheirFile() {
        val s = store()
        put(s, "a.jpg")
        s.setShapes(mapOf("a.jpg" to 1.5f))
        assertEquals(1.5f, s.files().single().shape)
        s.forgetFile("a.jpg")
        assertNull(s.meta().shapes["a.jpg"])
    }
}
