package com.antharmaya.siphon.engine

import java.io.IOException
import java.security.KeyPairGenerator
import java.util.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** The lists and signatures here are yt-dlp's own, as published with a release and a nightly of December 2026. */
class SignedTest {
    private fun file(n: String) = javaClass.getResourceAsStream("/signed/$n")!!.readBytes()
    private val sums = file("nightly.sums")
    private val sig = file("nightly.sig")

    @Test
    fun whatItsAuthorsSignedIsTaken() {
        assertEquals("b43bcfe4fd430f7439fb9ad2bc01d5d0ea70846683166c22a9ccf5603f880d3b", Signed.checksum(sums, sig, "yt-dlp"))
        assertEquals(64, Signed.checksum(file("release.sums"), file("release.sig"), "yt-dlp").length)
        assertThrows(IOException::class.java) { Signed.checksum(sums, sig, "not-in-it") }
    }

    @Test
    fun anythingElseIsNot() {
        // Another file's hash in its place, another release's signature, nobody's, and somebody else's.
        val swapped = String(sums).replace("b43bcfe4", "b43bcfe5").toByteArray()
        assertFalse(swapped.contentEquals(sums))
        for (s in listOf(swapped to sig, sums + '\n'.code.toByte() to sig, sums to file("release.sig"), sums to ByteArray(0), sums to "Not Found".toByteArray(), sums to sums))
            assertThrows(IOException::class.java) { Signed.checksum(s.first, s.second, "yt-dlp") }
        val other = KeyPairGenerator.getInstance("RSA").apply { initialize(4096) }.generateKeyPair().public
        assertFalse(Signed.isBy(other, sig, sums))
    }

    @Test
    fun aDamagedSignatureIsNone() {
        // The two bytes that hint at the hash and the part that is not signed are nobody's promise: they are left out here.
        val signed = 3 until 3 + 6 + 29
        val number = sig.size - 512 until sig.size
        for (i in signed + number.toList().filterIndexed { n, _ -> n % 16 == 0 }) {
            val b = sig.copyOf(); b[i] = (b[i].toInt() xor 1).toByte()
            assertFalse("byte $i", Signed.isBy(Signed.YT_DLP, b, sums))
        }
        val random = Random(7)
        repeat(2_000) { Signed.isBy(Signed.YT_DLP, sig.copyOf(random.nextInt(sig.size)), sums).let(::assertFalse) }
        repeat(2_000) { Signed.isBy(Signed.YT_DLP, ByteArray(random.nextInt(80)).also(random::nextBytes), sums).let(::assertFalse) }
        assertTrue("a second signature beside it does no harm", Signed.isBy(Signed.YT_DLP, file("release.sig") + sig, sums))
    }

    @Test
    fun aVersionIsADate() {
        assertTrue(Signed.older("2026.12.12", "2026.12.18.233044"))
        assertTrue(Signed.older("2026.12.18.10000", "2026.12.18.233044"))
        assertTrue(Signed.older("2026.9.30", "2026.12.1"))
        assertFalse(Signed.older("2026.12.18.233044", "2026.12.18.233044"))
        assertFalse(Signed.older("2027.1.1", "2026.12.18.233044"))
        assertFalse("nothing here yet", Signed.older("2026.12.12", ""))
    }

    @Test
    fun aRefusedUpdateSaysOnePlainLine() {
        val e = assertThrows(UpdateRefused::class.java) { Signed.checksum(file("release.sums"), file("nightly.sig"), "yt-dlp") }
        assertTrue(e.message!!.contains("signed")) // the exact reason, for the log
        assertTrue(UpdateRefused.SHOWN.startsWith("That update didn't check out"))
    }
}
