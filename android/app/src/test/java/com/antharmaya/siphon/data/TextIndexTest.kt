package com.antharmaya.siphon.data

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The words inside kept things are found again, and go when their file goes. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class TextIndexTest {
    private val index = TextIndex(ApplicationProvider.getApplicationContext<Application>(), null)

    @After fun close() = index.close()

    @Test fun foundByAWordInside() {
        index.put("content://1", "Groceries", "milk, eggs and a loaf of bread")
        index.put("content://2", "Trip", "train at seven from the central station")
        assertEquals(setOf("content://1"), index.search("bread"))
        assertEquals(setOf("content://2"), index.search("Station"))
        assertEquals("the start of a word is enough", setOf("content://2"), index.search("cent"))
        assertEquals("every word is needed", emptySet<String>(), index.search("milk train"))
        assertEquals(setOf("content://1"), index.search("groceries"))
        assertEquals(emptySet<String>(), index.search("  \"*  "))
    }

    @Test fun wordsInOtherScripts() {
        index.put("content://3", "నోట్", "రేపు ఉదయం రైలు")
        index.put("content://4", "नोट", "कल सुबह की ट्रेन")
        assertEquals(setOf("content://3"), index.search("రైలు"))
        assertEquals(setOf("content://4"), index.search("ट्रेन"))
    }

    @Test fun putAgainReplacesAndRemoveForgets() {
        index.put("content://1", "A", "old words")
        index.put("content://1", "A", "new words")
        assertEquals(emptySet<String>(), index.search("old"))
        assertEquals(setOf("content://1"), index.search("new"))
        assertEquals(setOf("content://1"), index.known())
        index.remove("content://1")
        assertEquals(emptySet<String>(), index.search("new"))
        assertEquals(emptySet<String>(), index.known())
    }

    @Test fun keepOnlyWhatIsStillThere() {
        index.put("content://1", "A", "one"); index.put("content://2", "B", "two")
        index.keepOnly(setOf("content://2"))
        assertEquals(setOf("content://2"), index.known())
    }

    @Test fun anExcerptIsTheFirstWordsWithoutMarks() {
        index.put("content://1", "Plans", "# Plans\n\n- **hills** on Sunday\n- lake")
        index.put("content://2", "Empty", "")
        val e = index.excerpts(listOf("content://1", "content://2", "content://9"))
        assertEquals("Plans hills on Sunday lake", e["content://1"])
        assertNull(e["content://2"])
    }

    @Test fun aPageIsReadForItsWords() {
        val words = TextIndex.wordsOfPage("<html><head><title>x</title><style>p{}</style></head><body><script>var a=1</script><h1>Hello</h1><p>Fish &amp; chips</p><!-- not this --></body></html>")
        assertEquals("Hello\nFish & chips", words)
        assertTrue(TextIndex.readable(LibraryItem("content://1", "a.html", "text/html", 1, 0, "a")))
        assertTrue(!TextIndex.readable(LibraryItem("content://1", "a.pdf", "application/pdf", 1, 0, "a")))
    }

    @Test fun aLongTextIsCut() {
        index.put("content://1", "Long", "word ".repeat(100_000) + "last")
        assertEquals(emptySet<String>(), index.search("last"))
        assertEquals(setOf("content://1"), index.search("word"))
    }
}
