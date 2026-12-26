package com.antharmaya.siphon.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import androidx.test.core.app.ApplicationProvider

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RoomTest {
    private fun item(n: Int, size: Long?, at: Long = n.toLong(), folder: String? = null) =
        LibraryItem("content://x/$n", "f$n.mp4", "video/mp4", size, at, "f$n", folder = folder)

    @Test fun nearlyFullIsLittleLeftOrUnderATenth() {
        val gb = 1_000_000_000L
        assertTrue(Room.nearlyFull(1 * gb, 128 * gb)) // under 1.5 GB
        assertTrue(Room.nearlyFull(10 * gb, 128 * gb)) // under a tenth
        assertFalse(Room.nearlyFull(20 * gb, 128 * gb))
        assertFalse(Room.nearlyFull(2 * gb, 16 * gb)) // a small phone with 2 GB of 16 is not yet pressed
        assertFalse(Room.nearlyFull(0, 0)) // nothing known: say nothing
    }

    @Test fun notNowHoldsForThreeDaysOrUntilRoomHalves() {
        val day = 86_400_000L
        assertTrue(Room.askAgain(10 * day, 5, 0, 0)) // never asked
        assertFalse(Room.askAgain(10 * day, 900, 9 * day, 1000))
        assertTrue(Room.askAgain(13 * day, 900, 9 * day, 1000))
        assertTrue(Room.askAgain(10 * day, 400, 9 * day, 1000)) // half gone since
    }

    @Test fun twinsAreTheSameSizeAndTheSameBytes() {
        val a = item(1, 500, at = 30); val b = item(2, 500, at = 10); val c = item(3, 500, at = 20)
        val d = item(4, 700); val e = item(5, 700); val f = item(6, 900)
        val prints = mapOf(a.uri to "x", b.uri to "x", c.uri to "y", d.uri to "z", e.uri to "z", f.uri to "w")
        val asked = mutableListOf<String>()
        val t = Room.twins(listOf(a, b, c, d, e, f)) { asked += it.uri; prints[it.uri] }
        assertEquals(listOf(listOf(b, a), listOf(d, e)), t) // the first kept first; c differs in its bytes
        assertFalse(f.uri in asked) // a size that came up once is never read
        assertEquals(listOf(a, e), Room.extras(t))
        assertEquals(1200L, Room.bytes(Room.extras(t)))
    }

    @Test fun onlySiphonsOwnAndKnownSizesAreCompared() {
        val a = item(1, 500); val b = item(2, 500, folder = "Camera"); val c = item(3, null); val d = item(4, null)
        assertEquals(emptyList<List<LibraryItem>>(), Room.twins(listOf(a, b, c, d)) { "same" })
    }

    @Test fun onlyTrueCopiesGoEvenWhenTheEndsMatch() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val big = 300 * 1024
        fun file(n: String, middle: Byte): LibraryItem {
            val f = java.io.File(ctx.cacheDir, n); f.writeBytes(ByteArray(big) { i -> if (i in 150_000..150_010) middle else (i % 251).toByte() })
            return LibraryItem(android.net.Uri.fromFile(f).toString(), n, "video/mp4", f.length(), 0, n)
        }
        val a = file("a.bin", 1); val b = file("b.bin", 1); val c = file("c.bin", 2) // c differs only in the middle
        assertEquals(Room.print(ctx, a), Room.print(ctx, c)) // the quick look can't tell c apart
        assertTrue(Room.whole(ctx, a, b))
        assertFalse(Room.whole(ctx, a, c))
        assertEquals(listOf(b), Room.trulyExtra(ctx, listOf(listOf(a, b, c))))
    }
}
