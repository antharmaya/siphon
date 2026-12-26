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
        assertTrue(TextIndex.readable(LibraryItem("content://1", "a.pdf", "application/pdf", 1, 0, "a"))) // Android 15 reads PDFs itself
        assertTrue(!TextIndex.readable(LibraryItem("content://1", "a.epub", "application/epub+zip", 1, 0, "a")))
    }

    @Test fun aLongTextIsCut() {
        index.put("content://1", "Long", "word ".repeat(100_000) + "last")
        assertEquals(emptySet<String>(), index.search("last"))
        assertEquals(setOf("content://1"), index.search("word"))
    }

    @Test fun aFilmIsFoundByWhatIsSaidInIt() {
        val srt = "\uFEFF1\n00:00:01,000 --> 00:00:03,500\n<i>Where does the river go?</i>\n\n2\n00:00:04,000 --> 00:00:06,000\nTo the sea, &amp; back\n\n3\n00:00:06,000 --> 00:00:07,000\nTo the sea, &amp; back\n"
        assertEquals("Where does the river go?\nTo the sea, & back", TextIndex.wordsOfSubtitles(srt, "srt"))
        val vtt = "WEBVTT\n\nNOTE made by hand\nnot said\n\nSTYLE\n::cue { color: red }\n\n01:02.500 --> 01:04.000 align:start\n<v Ana>The lamp is lit\n"
        assertEquals("The lamp is lit", TextIndex.wordsOfSubtitles(vtt, "vtt"))
        val ass = "[Events]\nFormat: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text\nDialogue: 0,0:00:01.00,0:00:02.00,Default,,0,0,0,,{\\an8}First, then\\Nsecond\n"
        assertEquals("First, then second", TextIndex.wordsOfSubtitles(ass, "ass"))
        val index = TextIndex(ApplicationProvider.getApplicationContext(), null)
        index.put("content://film/1", "Night walk", TextIndex.wordsOfSubtitles(srt, "srt"))
        assertEquals(setOf("content://film/1"), index.search("river"))
        index.close()
    }

    @Test fun pdfsAreReadOnlyWhereAndroidCan() {
        val pdf = LibraryItem("content://x/1", "paper.pdf", "application/pdf", 1, 0, "paper")
        assertEquals(PdfText.can(), TextIndex.readable(pdf))
    }

    @Config(sdk = [30]) @Test fun anOldPhoneLeavesPdfsToTheirNames() {
        assertEquals(false, PdfText.can())
        assertEquals(false, TextIndex.readable(LibraryItem("content://x/1", "paper.pdf", "application/pdf", 1, 0, "paper")))
    }
}
