package com.antharmaya.siphon.model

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

    @Test fun aPhoneAsksOnlyForWhatItCanPlay() {
        val a = com.antharmaya.siphon.engine.PhoneFit.args(1080, listOf("avc|h264", "vp0?9"))
        assertTrue(a[1].startsWith("bv*[vcodec~='^(avc|h264|vp0?9)']+ba"))
        assertTrue("something beats nothing", a[1].endsWith("/bv*+ba/b"))
        assertEquals("res:1080", a[3])
        assertEquals(SiphonPreset.BEST, SiphonPreset.away(SiphonPreset.FIT))
    }
}
