package com.antharmaya.siphon.data

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.SecureRandom
import kotlin.random.Random

/** A locked copy opens only with the key it was sealed with, gives back every byte, and tells a wrong key from damage. */
class LockedCopyTest {
    private val key = LockedCopy.secretOf(ByteArrayInputStream("the key picture's bytes".toByteArray()))
    private val other = LockedCopy.secretOf(ByteArrayInputStream("another picture".toByteArray()))
    private val films = mapOf(
        "film.mp4" to Random(1).nextBytes(LockedCopy.PIECE * 2 + 12345), // across pieces
        "note.md" to "Hello below".toByteArray(),
        "empty-ish.txt" to ByteArray(1),
    )
    private val entries = films.map { (n, b) -> LockedCopy.Entry(n, if (n == "film.mp4") "Trips" else null, 1_700_000_000_000L, b.size.toLong(), if (n == "film.mp4") "DCIM/Camera\n1699999999000" else "") }

    private fun sealed(): ByteArray = ByteArrayOutputStream().also { LockedCopy.write(it, key, entries, { e -> ByteArrayInputStream(films.getValue(e.name)) }, SecureRandom()) }.toByteArray()

    private fun open(bytes: ByteArray, with: ByteArray = key): Map<LockedCopy.Entry, ByteArray> {
        val got = linkedMapOf<LockedCopy.Entry, ByteArray>()
        LockedCopy.read(ByteArrayInputStream(bytes), with) { e, s -> got[e] = s.readBytes() }
        return got
    }

    @Test fun everyFileComesBackWholeWithItsAlbumDateAndNote() {
        val got = open(sealed())
        assertEquals(entries, got.keys.toList())
        got.forEach { (e, b) -> assertArrayEquals(e.name, films.getValue(e.name), b) }
    }

    @Test fun aFileTheReaderSkipsDoesNotSpoilTheNext() {
        val names = mutableListOf<String>()
        LockedCopy.read(ByteArrayInputStream(sealed()), key) { e, s -> names += e.name; if (e.name == "film.mp4") s.read(ByteArray(10)) }
        assertEquals(films.keys.toList(), names)
    }

    @Test fun anotherKeyIsSaidToBeAnotherKey() {
        try { open(sealed(), other); fail() } catch (_: LockedCopy.WrongKey) {}
    }

    @Test fun aChangedByteIsDamageNotAWrongKey() {
        val b = sealed()
        b[b.size / 2] = (b[b.size / 2].toInt() xor 1).toByte()
        try { open(b); fail() } catch (e: LockedCopy.Broken) {}
    }

    @Test fun aCopyCutShortIsDamage() {
        val b = sealed()
        // Cut at a piece's edge too: the last piece says it is the last, so a copy can't end early unseen.
        for (cut in listOf(b.size - 1, 8 + 16 + 8 + 32 + 4 + LockedCopy.PIECE + 16, 40)) {
            try { open(b.copyOf(cut)); fail("cut at $cut") } catch (_: LockedCopy.Broken) {}
        }
    }

    @Test fun somethingElseIsNotALockedCopy() {
        try { open("not a copy at all, just text".toByteArray()); fail() } catch (_: LockedCopy.Broken) {}
    }

    @Test fun twoCopiesOfTheSameThingsLookNothingAlike() {
        val a = sealed(); val b = sealed()
        assertTrue(!a.contentEquals(b))
        // Nothing of the file shows through.
        val film = films.getValue("note.md")
        assertTrue((0..a.size - film.size).none { i -> film.indices.all { a[i + it] == film[it] } })
    }
}
