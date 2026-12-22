package com.antharmaya.siphon.engine

import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AheadTest {
    @get:Rule val tmp = TemporaryFolder()
    private var time = 0L
    private val reads = AtomicInteger()
    private fun ahead(read: (String) -> String = { "{\"id\":\"$it\"}" }) = Ahead(tmp.root, 1000, { time }) { u, _ -> reads.incrementAndGet(); read(u) }
    private val no = { false }

    @Test fun aDownloadUsesWhatWasReadAndOnlyOnce() {
        val a = ahead()
        a.start("u", emptyMap()); a.start("u", emptyMap())
        assertEquals("{\"id\":\"u\"}", a.take("u", emptyMap(), no)!!.readText())
        assertEquals("looking twice reads once", 1, reads.get())
        assertNull(a.take("u", emptyMap(), no))
    }

    @Test fun itWaitsForAReadUnderWayButNotForever() {
        val gate = CountDownLatch(1)
        val a = ahead { gate.await(); "{\"ok\":1}" }
        a.start("u", emptyMap())
        assertNull("paused while waiting", a.take("u", emptyMap()) { true })
        a.start("v", emptyMap())
        Thread { Thread.sleep(400); gate.countDown() }.start()
        assertEquals("{\"ok\":1}", a.take("v", emptyMap(), no)!!.readText())
    }

    @Test fun anAnswerThatIsHereIsKeptAndNotReadAgain() {
        val a = ahead()
        a.keep("u", emptyMap(), "{\"formats\":[]}"); a.start("u", emptyMap())
        assertEquals("{\"formats\":[]}", a.take("u", emptyMap(), no)!!.readText())
        assertEquals(0, reads.get())
    }

    @Test fun aNewerEngineIsLookedForOnlyWhenTheSiteChanged() {
        listOf("[youtube] abc: Unable to extract initial player response", "HTTP Error 403: Forbidden", "ERROR: No video formats found!", "Unsupported URL: https://a.example").forEach { org.junit.Assert.assertTrue(it, YtDlpUpdatePolicy.mayHelp(it)) }
        listOf("Private video. Sign in if you've been granted access", "No space left on device", "Unable to resolve host", "This live event will begin in 2 hours").forEach { org.junit.Assert.assertFalse(it, YtDlpUpdatePolicy.mayHelp(it)) }
    }

    @Test fun aWholeAnswerHasPictureAndSoundApart() {
        org.junit.Assert.assertTrue(FoundFormats.whole("""{"formats":[{"format_id":"18","vcodec":"avc1","acodec":"mp4a","height":360},{"format_id":"137","vcodec":"avc1","acodec":"none","height":1080}]}"""))
        org.junit.Assert.assertFalse("only the small copy", FoundFormats.whole("""{"formats":[{"format_id":"18","vcodec":"avc1","acodec":"mp4a","height":360}]}"""))
        org.junit.Assert.assertFalse("a broadcast changes as it runs", FoundFormats.whole("""{"is_live":true,"formats":[{"format_id":"137","vcodec":"avc1","acodec":"none"}]}"""))
        org.junit.Assert.assertFalse(FoundFormats.whole("not json"))
    }

    @Test fun oldFailedOrSomeoneElsesAnswersAreNotUsed() {
        val a = ahead { if (it == "bad") throw java.io.IOException("no") else "{\"ok\":1}" }
        a.start("old", emptyMap()); time = 2000
        assertNull(a.take("old", emptyMap(), no))
        a.start("bad", emptyMap())
        assertNull(a.take("bad", emptyMap(), no))
        a.start("signed", mapOf("Cookie" to "x"))
        assertNull("read with a different sign-in", a.take("signed", emptyMap(), no))
    }
}
