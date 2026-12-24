package com.antharmaya.siphon.ui

import com.antharmaya.siphon.data.LibraryItem
import com.antharmaya.siphon.ui.app.beside
import com.antharmaya.siphon.ui.app.tongueOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Which subtitle files go with a film, and what language they are in. */
class BesideTest {
    private fun f(name: String, url: String? = null) = LibraryItem("content://x/$name", name, if (name.endsWith("mp4") || name.endsWith("mkv")) "video/mp4" else "application/octet-stream", 1, 0, name, url = url)
    private fun names(film: LibraryItem, vararg all: LibraryItem) = beside(film, all.toList() + film).map { it.name }

    @Test fun byItsName() = assertEquals(listOf("Big Buck Bunny.en.srt", "big buck bunny.vtt"), names(f("Big Buck Bunny.mp4"), f("Big Buck Bunny.en.srt"), f("big buck bunny.vtt"), f("Big Buck Bunny 2.en.txt"), f("Other.srt"), f("poster.jpg")))
    @Test fun aLongerNameIsAnotherFilm() = assertEquals(emptyList<String>(), names(f("Film.mp4"), f("Filmed.srt")))
    @Test fun cameWithItsOnlyFilm() = assertEquals(listOf("English.srt"), names(f("Film.mkv", "magnet:1"), f("English.srt", "magnet:1"), f("French.srt", "magnet:2")))
    @Test fun aSeasonIsNotMixedUp() = assertEquals(listOf("E1.srt"), names(f("E1.mkv", "magnet:1"), f("E2.mkv", "magnet:1"), f("E1.srt", "magnet:1"), f("E2.srt", "magnet:1")))
    @Test fun languages() {
        assertEquals("en", tongueOf("Big Buck Bunny.en.srt")); assertEquals("te", tongueOf("Telugu.srt")); assertEquals("hi", tongueOf("Film.hin.srt")); assertEquals("hi", tongueOf("Film.hi.srt")); assertEquals("en", tongueOf("Film.English.SDH.srt"))
        assertNull(tongueOf("Film.srt"))
    }
}
