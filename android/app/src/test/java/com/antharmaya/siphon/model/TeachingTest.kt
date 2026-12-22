package com.antharmaya.siphon.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TeachingTest {
    @Test
    fun everyLineIsOneShortPlainSentence() {
        for (s in SettingHelp.all) {
            assertTrue("too long: $s", s.length <= 100)
            assertTrue("no full stop: $s", s.endsWith("."))
            assertFalse("more than one sentence: $s", s.dropLast(1).contains(". "))
            assertFalse("jargon: $s", Regex("""\b(HLS|DASH|codecs?|mux|endpoint|HTTP)\b""", RegexOption.IGNORE_CASE).containsMatchIn(s))
        }
    }

    @Test
    fun phoneOnlyNeedsNothingElse() {
        assertFalse(RunMode.PHONE.needsPairing)
        assertTrue(RunMode.entries.filter { it != RunMode.PHONE }.all { it.needsPairing })
        assertEquals(RunMode.CLOUD, RunMode.fromId("cloud"))
        assertNull(RunMode.fromId(null))
    }
}
