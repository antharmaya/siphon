package com.antharmaya.siphon.model

import com.antharmaya.siphon.engine.PhoneFit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChoicesTest {
    @Test fun filesGoWhereTheyWereToldTo() {
        val c = Choices(folders = Choices.Folders.KIND)
        assertEquals("Videos", c.folder("video/mp4", "a.mp4", "https://x.com/1"))
        assertEquals("Pictures", c.folder("application/octet-stream", "a.webp", "https://x.com/1"))
        assertEquals("Files", c.folder("application/pdf", "a.pdf", "https://x.com/1"))
        assertEquals("", Choices().folder("video/mp4", "a.mp4", "https://x.com/1"))
        assertEquals("vimeo.com", Choices(folders = Choices.Folders.SITE).folder("video/mp4", "a.mp4", "https://www.vimeo.com/1"))
        assertTrue("never outside Siphon's folder", ".." !in Choices(folders = Choices.Folders.SITE).folder("video/mp4", "a", "https://../../1"))
    }

    @Test fun theMakerComesFirstWhenAsked() {
        assertTrue(Choices(names = Choices.Names.MAKER).template.startsWith("%(uploader"))
        assertTrue(Choices().template.startsWith("%(title)"))
    }

    private fun phone(side: Int, hdr: Boolean = false, vararg plays: Pair<String, Int>) = PhoneFit.of(side, hdr) { m, h -> plays.any { it.first == m && h <= it.second } }

    /** Every device gets its own answer: an old phone, a flagship, a tablet, a tiny one. */
    @Test fun qualityFollowsTheDevice() {
        val old = phone(1080, false, "video/avc" to 2160, "video/x-vnd.on2.vp9" to 1080)
        assertEquals(1080, old.height)
        assertEquals(listOf("avc|h264", "vp0?9"), old.codecs)
        val flagship = phone(1440, true, "video/avc" to 2160, "video/av01" to 2160)
        assertEquals(1440, flagship.height)
        assertTrue(flagship.plays4k && "av01" in flagship.codecs)
        assertEquals("a chip weaker than its screen decides", 1080, phone(1600, false, "video/avc" to 1080).height)
        assertEquals(480, phone(320, false, "video/avc" to 480).height)
        assertEquals("nothing known still asks for the plainest", listOf("avc|h264"), phone(1080).codecs)
    }

    @Test fun aPhoneAsksOnlyForWhatItCanPlay() {
        val a = PhoneFit.args(Phone(1080, listOf("avc|h264", "vp0?9")))
        assertTrue(a[1].startsWith("bv*[vcodec~='^(avc|h264|vp0?9)']+ba"))
        assertTrue("something beats nothing", a[1].endsWith("/bv*+ba/b"))
        assertEquals("res:1080,+hdr", a[3])
        assertEquals("res:1440", PhoneFit.args(Phone(1440, hdr = true))[3])
        assertEquals(SiphonPreset.BEST, SiphonPreset.away(SiphonPreset.FIT))
    }

    @Test fun theWordsMatchTheDevice() {
        assertTrue("may not play" in Quality.cost(SiphonPreset.BEST, Phone(1080)))
        assertTrue("plays too" in Quality.good(SiphonPreset.BEST, Phone(1080, plays4k = true)))
        assertTrue(Quality.good(SiphonPreset.FIT, Phone(1440)).startsWith("1440p"))
    }

    @Test fun aPostsPiecesAreNamedAsChosen() {
        val title = Choices()
        val maker = Choices(names = Choices.Names.MAKER)
        assertEquals("Five skills 2.jpg", title.pieceName("ana_213_2.jpg", "Five skills", "ana", 2, 6))
        assertEquals("ana - Five skills.jpg", maker.pieceName("ana_213_1.jpg", "Five skills", "ana", 1, 1))
        assertEquals("without a title it keeps its own name", "ana_213_1.jpg", title.pieceName("ana_213_1.jpg", null, "ana", 1, 6))
        assertEquals("ana - 7.png", maker.pieceName("7.png", " ", "ana", 1, 1))
    }
}
