package com.antharmaya.siphon.model

import org.junit.Assert.assertEquals
import org.junit.Test

/** What a download is called on screen, whatever its file is called. */
class ShownTitleTest {
    private fun at(name: String, shown: String) = assertEquals(shown, SiphonFormatters.shownTitle(name))

    @Test fun aFilmIsItsNameAndYear() {
        at("www.example.com - Some Film (2026) 1080p Telugu HQ HDRip - x265 - HEVC - (DD+5.1 - 192Kbps & AAC) - 1.6GB - ESub.mkv", "Some Film (2026)")
        at("Some.Film.2026.1080p.WEB-DL.x264-GROUP.mkv", "Some Film (2026)")
        at("[ example.org ] - Some Film 2026 720p BluRay x264", "Some Film (2026)")
        at("Some Film Doomsday (2026) 1080p HDCAMRip - x264 - 2.6GB.mkv", "Some Film Doomsday (2026)")
    }
    @Test fun aYearInTheNameStays() { at("Runner 2049 2017 1080p BluRay x265", "Runner 2049 (2017)"); at("2012 (2009) 1080p BluRay x264", "2012 (2009)") }
    @Test fun anEpisodeKeepsItsNumber() = at("Some.Show.S02E05.1080p.WEB-DL.x265.mkv", "Some Show S02E05")
    @Test fun honestTitlesAreLeftAlone() = listOf("Big Buck Bunny", "Tokyo at night in 1080p", "How H.264 works", "KALYANI (with Shreya Ghoshal) - Remix", "[Official] A song", "1984", "Notes v1.2.3", "Listen").forEach { at(it, it) }
}
