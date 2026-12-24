package com.antharmaya.siphon.engine.page

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Base64

/** A page is nobody's friend: it may hand over the one file that was tapped, and nothing else. */
class PageGiftTest {
    @get:Rule val tmp = TemporaryFolder()
    private val ends = mutableListOf<File?>()
    private fun gift(free: Long = 1L shl 40) = PageGift(File(tmp.root, "work"), "key", { n, _ -> n }, { free }) { ends += it }
    private fun b64(s: String) = Base64.getEncoder().encodeToString(s.toByteArray())

    @Test fun comesWhole() {
        val g = gift()
        assertTrue(g.begin("key", "numbers.csv", "text/csv", 6)); assertTrue(g.piece("key", b64("abc"))); assertTrue(g.piece("key", b64("def"))); g.whole("key")
        assertEquals("abcdef", ends.single()!!.readText()); assertEquals("numbers.csv", ends.single()!!.name)
    }
    @Test fun withoutTheKeyNothing() { val g = gift(); assertFalse(g.begin("other", "x", "", 3)); g.whole("other"); assertTrue(ends.isEmpty()); assertFalse(File(tmp.root, "work/given").exists()) }
    @Test fun aNameIsNoPath() { val g = gift(); g.begin("key", "../../databases/x.db", "", 1); g.piece("key", b64("a")); g.whole("key"); assertEquals(File(tmp.root, "work/given").canonicalPath, ends.single()!!.canonicalFile.parent) }
    @Test fun moreThanItSaidIsRefused() { val g = gift(); g.begin("key", "x", "", 2); assertFalse(g.piece("key", b64("abc"))); assertNull(ends.single()); assertFalse(File(tmp.root, "work").exists()) }
    @Test fun lessThanItSaidIsNoFile() { val g = gift(); g.begin("key", "x", "", 5); g.piece("key", b64("abc")); g.whole("key"); assertNull(ends.single()) }
    @Test fun aFullPhoneIsLeftAlone() { assertFalse(gift(free = 1000).begin("key", "x", "", 500)); assertNull(ends.single()) }
    @Test fun onlyOnce() { val g = gift(); g.begin("key", "x", "", 1); g.piece("key", b64("a")); g.whole("key"); assertFalse(g.begin("key", "y", "", 1)); g.end(); assertEquals(1, ends.size) }
}
