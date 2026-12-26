package com.antharmaya.siphon.engine

import com.antharmaya.siphon.data.LibraryItem
import com.antharmaya.siphon.engine.Gone.Answer
import kotlinx.coroutines.test.runTest
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.test.advanceUntilIdle
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class GoneTest {
    private fun item(url: String?, way: String?) = LibraryItem("content://x/1", "a.mp4", "video/mp4", 1, 0, "a", url = url, way = way)

    @Test fun onlyWhatCameFromOnePlaceIsAsked() {
        assertEquals(Gone.Way.VIDEO, Gone.way(item("https://a.example/v/1", "ytdlp")))
        assertEquals(Gone.Way.PLAIN, Gone.way(item("https://a.example/page", "keep")))
        assertEquals(Gone.Way.PLAIN, Gone.way(item("https://a.example/f.zip", "direct")))
        assertNull(Gone.way(item("magnet:?xt=urn:btih:abc", "torrent")))
        assertNull(Gone.way(item("https://a.example/s", "songs")))
        assertNull(Gone.way(item(null, "ytdlp")))
        assertEquals(Gone.Way.PLAIN, Gone.way(item("https://a.example/x", null))) // kept, its download cleared from the history
        assertNull(Gone.way(item(null, null))) // the phone's own gallery: never downloaded, no address
    }

    @Test fun theVideoEnginesPlainWordsAreGoneTheRestIsNotSure() {
        assertEquals(Answer.THERE, Gone.fromVideo(true, null))
        assertEquals(Answer.GONE, Gone.fromVideo(false, "[site] abc: Video unavailable. This video has been removed by the uploader"))
        assertEquals(Answer.GONE, Gone.fromVideo(false, "HTTP Error 404: Not Found"))
        assertEquals(Answer.UNSURE, Gone.fromVideo(false, "Sign in to confirm you're not a bot"))
        assertEquals(Answer.UNSURE, Gone.fromVideo(false, "The uploader has not made this video available in your country"))
        assertEquals(Answer.UNSURE, Gone.fromVideo(false, "Private video. Sign in if you've been granted access"))
        assertEquals(Answer.UNSURE, Gone.fromVideo(false, "Unable to resolve host"))
        assertEquals(Answer.UNSURE, Gone.fromVideo(false, "HTTP Error 429: Too Many Requests"))
        assertEquals(Answer.UNSURE, Gone.fromVideo(false, null))
    }

    @Test fun aPlainRequestIsGoneOnlyOn404And410() {
        val deep = "https://a.example/recipes/dal".toHttpUrl()
        assertEquals(Answer.GONE, Gone.fromPlain(404, deep, deep))
        assertEquals(Answer.GONE, Gone.fromPlain(410, deep, deep))
        assertEquals(Answer.THERE, Gone.fromPlain(206, deep, deep))
        assertEquals(Answer.THERE, Gone.fromPlain(200, deep, "https://a.example/recipes/dal-the-slow-way".toHttpUrl()))
        assertEquals(Answer.UNSURE, Gone.fromPlain(200, deep, "https://a.example/".toHttpUrl())) // sent to the front page
        assertEquals(Answer.UNSURE, Gone.fromPlain(403, deep, deep))
        assertEquals(Answer.UNSURE, Gone.fromPlain(500, deep, deep))
        assertEquals(Answer.THERE, Gone.fromPlain(200, "https://a.example/".toHttpUrl(), "https://a.example/".toHttpUrl()))
    }

    @Test fun goneMustBeSaidTwice() = runTest {
        var n = 0
        assertEquals(Answer.GONE, Gone.twice(0) { Answer.GONE })
        assertEquals(Answer.UNSURE, Gone.twice(0) { if (n++ == 0) Answer.GONE else Answer.THERE })
        n = 0
        assertEquals(Answer.THERE, Gone.twice(0) { n++; Answer.THERE })
        assertEquals(1, n) // asked once when it is there
    }

    @Test fun marksKeepWhenItWasFirstNoticed() {
        val first = Gone.after(null, Answer.GONE, 100)!!
        assertEquals(Gone.Mark(true, 100, 100), first)
        assertEquals(Gone.Mark(true, 100, 200), Gone.after(first, Answer.GONE, 200))
        assertEquals(Gone.Mark(true, 100, 300), Gone.after(first, Answer.UNSURE, 300)) // can't tell keeps what was known
        assertEquals(Gone.Mark(false, 0, 400), Gone.after(first, Answer.THERE, 400)) // back again: no longer marked
        assertNull(Gone.after(null, Answer.UNSURE, 500))
        assertEquals(Gone.Mark(true, 600, 600), Gone.after(Gone.Mark(false, 0, 400), Answer.GONE, 600))
    }

    @Test fun askingMarksItAndTheMarkStaysAfterARestart() = runTest {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        java.io.File(ctx.filesDir, "gone.json").delete()
        val asked = mutableListOf<String>()
        val w = GoneWatch(ctx, this) { url, _ -> asked += url; if (url.endsWith("/1")) Answer.GONE else Answer.THERE }
        val a = item("https://a.example/v/1", "ytdlp")
        val b = item("https://a.example/v/2", "keep")
        w.look(a); advanceUntilIdle()
        assertEquals(true, w.marks.value[a.url]?.gone)
        assertEquals(listOf(a.url, a.url), asked) // gone is asked twice
        assertEquals(true, GoneWatch(ctx, this) { _, _ -> Answer.UNSURE }.marks.value[a.url]?.gone) // read back from the phone

        asked.clear()
        w.lookAll(listOf(a, b, item("magnet:?xt=urn:btih:abc", "torrent"))); advanceUntilIdle()
        assertEquals(listOf(b.url), asked) // a was asked a moment ago; a torrent is never asked
        assertEquals(false, w.marks.value[b.url]?.gone)
        assertEquals(Answer.THERE, w.said.value[b.url])
        assertNull(w.round.value)
    }
}
