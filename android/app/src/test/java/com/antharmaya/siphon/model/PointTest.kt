package com.antharmaya.siphon.model

import org.junit.Assert.assertEquals
import org.junit.Test

/** What another place would give is only taken when the person says so, and the button says where it comes from. */
class PointTest {
    private val base = GrabOptions(url = "https://open.spotify.com/album/1")

    @Test fun aListOfSongsSaysWhereTheyComeFrom() {
        val songs = LinkLook.Collection("Warm", "Spotify", listOf(1, 2).map { LinkLook.Entry(it, "https://open.spotify.com/track/$it", "Song $it", 200.0, kind = "song") }, false, null, "tracks")
        val q = Quick.of(base.url, songs, base, false)
        assertEquals("Download all 2 from there", q.button)
        assertEquals(Picks.SONG_BEST, q.options?.formatSelector); assertEquals(true, q.options?.playlist)
        assertEquals("a picked song carries the same yes", Picks.SONG_BEST, Picks.item("song"))
    }

    @Test fun beforeTheLookIsDoneNothingIsAgreedTo() = assertEquals(null, Quick.of("https://open.spotify.com/track/1", LinkLook.Looking, base, false).options?.formatSelector)
}
