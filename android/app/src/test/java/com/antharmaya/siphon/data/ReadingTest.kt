package com.antharmaya.siphon.data

import com.antharmaya.siphon.data.LibraryItem.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What counts as something to read, and when shared text becomes a note instead of a link. */
class ReadingTest {
    private fun kind(mime: String, name: String) = LibraryItem.kindOf(mime, name)

    @Test fun thingsToReadByTheirEnding() {
        for (e in listOf("pdf", "epub", "doc", "docx", "odt", "rtf", "ppt", "pptx", "odp", "md", "markdown", "txt", "html", "htm", "mhtml", "PDF"))
            assertEquals(e, Kind.READ, kind("application/octet-stream", "thing.$e"))
        assertEquals(Kind.READ, kind("", "Notes.md"))
    }

    @Test fun thingsToReadByTheirType() {
        assertEquals(Kind.READ, kind("application/pdf", "download"))
        assertEquals(Kind.READ, kind("application/epub+zip", "book"))
        assertEquals(Kind.READ, kind("text/plain; charset=utf-8", "readme"))
        assertEquals(Kind.READ, kind("text/html", "page"))
        assertEquals(Kind.READ, kind("text/markdown", "x"))
        assertEquals(Kind.READ, kind("application/vnd.openxmlformats-officedocument.wordprocessingml.document", "letter"))
        assertEquals(Kind.READ, kind("application/vnd.openxmlformats-officedocument.presentationml.presentation", "deck"))
        assertEquals(Kind.READ, kind("application/msword", "old"))
    }

    @Test fun everythingElseStaysWhereItWas() {
        assertEquals(Kind.VIDEO, kind("video/mp4", "a.mp4"))
        assertEquals(Kind.SOUND, kind("audio/mpeg", "a.mp3"))
        assertEquals(Kind.PHOTO, kind("image/png", "a.png"))
        assertEquals(Kind.VIDEO, kind("", "a.mkv"))
        for ((m, n) in listOf("application/zip" to "a.zip", "application/vnd.android.package-archive" to "app.apk", "application/gzip" to "tool.tar.gz", "application/vnd.ms-excel" to "sheet.xls"))
            assertEquals(n, Kind.FILE, kind(m, n))
    }

    @Test fun aFilmsSubtitlesAndDataStayFiles() {
        // Text by type, but part of a film or meant for programs: these stay under Files, as before.
        assertEquals(Kind.FILE, kind("text/vtt", "film.en.vtt"))
        assertEquals(Kind.FILE, kind("application/x-subrip", "film.srt"))
        assertEquals(Kind.FILE, kind("text/csv", "table.csv"))
        assertEquals(Kind.FILE, kind("application/json", "data.json"))
    }

    @Test fun readAndFileAreBothPlain() {
        assertTrue(Kind.READ.plain); assertTrue(Kind.FILE.plain)
        assertFalse(Kind.VIDEO.plain); assertFalse(Kind.PHOTO.plain)
    }

    @Test fun textWithoutALinkIsANote() {
        assertTrue(Notes.isNote("Buy milk, call the bank about the card"))
        assertTrue(Notes.isNote("Line one\nLine two"))
        assertFalse(Notes.isNote(""))
        assertFalse(Notes.isNote(null))
        assertFalse(Notes.isNote("   "))
    }

    @Test fun aLinkStaysALink() {
        assertFalse(Notes.isNote("https://example.com/watch?v=1"))
        assertFalse(Notes.isNote("Look at this talk\nhttps://example.com/talk/42"))
        assertFalse(Notes.isNote("magnet:?xt=urn:btih:abcdef"))
        // A long address with little around it is still a link.
        assertFalse(Notes.isNote("See https://example.com/" + "a".repeat(400)))
        // The link may come in the subject; then it is a link share too.
        assertFalse(Notes.isNote("A good read", "https://example.com/read"))
    }

    @Test fun longWritingWithALinkInItIsANote() {
        val prose = "This is what we talked about. ".repeat(10)
        assertTrue(Notes.isNote(prose + "https://example.com/source " + prose))
        assertFalse("short text around a link is the link's title", Notes.isNote("A short title " + "https://example.com/" + "x".repeat(300)))
    }

    @Test fun theTitleIsTheFirstLineCutNearSixtyLetters() {
        assertEquals("Shopping", Notes.title("Shopping\nmilk\neggs"))
        assertEquals("Plans for the weekend", Notes.title("\n\n# Plans for the weekend\n- hills"))
        val long = Notes.title("This first line goes on for a good while longer than any title should ever be allowed")
        assertTrue(long, long.length <= Notes.TITLE + 1)
        assertTrue(long, long.endsWith("\u2026"))
        assertEquals("This first line goes on for a good while longer than any\u2026", long)
        // The subject the sharing app gave wins, unless it is only a link.
        assertEquals("Trip notes", Notes.title("day one\nday two", "Trip notes"))
        assertEquals("day one", Notes.title("day one\nday two", "https://example.com/x"))
        // A line that is only a link says nothing as a title.
        assertEquals("What it said", Notes.title("https://example.com/a\nWhat it said"))
    }

    @Test fun theFileIsMarkdownAndNamedByItsTitle() {
        assertEquals("Shopping.md", Notes.fileName("Shopping"))
        assertEquals("a_b.md", Notes.fileName("a/b"))
        assertEquals("Note 2026-12-25 14.05.md", Notes.fileName("", java.util.Calendar.getInstance().apply { set(2026, 11, 25, 14, 5, 0) }.timeInMillis))
        assertEquals("# Trip notes\n\nday one\n", Notes.body("day one", "Trip notes"))
        assertEquals("Shopping\nmilk\n", Notes.body("Shopping\nmilk  \n"))
    }
}
