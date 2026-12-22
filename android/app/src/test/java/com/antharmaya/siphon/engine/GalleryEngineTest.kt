package com.antharmaya.siphon.engine

import com.antharmaya.siphon.model.Picks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GalleryEngineTest {
    @Test fun readsAPostWithItsMaker() {
        val a = GalleryEngine.parse("""[[2,{"category":"twitter"}],
            [3,"https://pbs.twimg.com/a?format=jpg",{"extension":"jpg","content":"Five skills\nworth it https://t.co/x","author":{"name":"dhruv","nick":"Dhruv"},"user":{"name":"dhruv","nick":"Dhruv"}}],
            [3,"ytdl:https://v.example/b",{"extension":"mp4"}]]""")
        assertEquals(listOf(false, true), a.pieces.map { it.video })
        assertEquals("Five skills", a.title)
        assertEquals("Dhruv", a.author)
        assertNull("a video has no still of its own", a.pieces[1].picture)
        val p = a.post(1)
        assertTrue(p.truncated)
        assertEquals(Picks.GALLERY, p.engine)
    }

    @Test fun followsAnArtistsPageAndHearsErrors() {
        assertEquals("https://x.example/gallery", GalleryEngine.parse("""[[6,"https://x.example/gallery",{}]]""").next)
        assertTrue(GalleryEngine.parse("""[[-1,{"error":"AuthRequired","message":"login required"}]]""").error!!.contains("login required"))
        assertTrue(GalleryEngine.parse("not json").pieces.isEmpty())
    }

    @Test fun versionsCompareAsVersions() {
        assertTrue(GalleryEngine.order("1.32.22") > GalleryEngine.order("1.32.9"))
        assertTrue(GalleryEngine.order("2.0") > GalleryEngine.order("1.99.99"))
        assertEquals("1.32.22", GalleryEngine.versionOf("gallery_dl-1.32.22-py3-none-any.whl"))
    }

    @Test fun aSignInBecomesACookieFile() {
        assertEquals("# Netscape HTTP Cookie File\n.site.com\tTRUE\t/\tTRUE\t0\ta\t1=2\n.site.com\tTRUE\t/\tTRUE\t0\tb\tx\n", GalleryEngine.cookieFile("site.com", "a=1=2; b=x; ;bad"))
    }

    @Test fun picksReadBack() {
        assertEquals("gallery:1,3", Picks.tag(Picks.GALLERY, listOf(3, 1)))
        assertEquals(listOf("a", "c"), Picks.of("gallery:1,3", listOf("a", "b", "c")))
        assertEquals(listOf("a", "b"), Picks.of("gallery", listOf("a", "b")))
        assertNull(Picks.kind("bv*+ba/b"))
    }

    @Test fun pictureThenSoundIsOneBar() {
        val p = PartProgress()
        p.hear("[info] abc: Downloading 1 format(s): 137+140")
        p.hear("[download] Destination: a.f137.mp4")
        assertEquals(46.0, p.whole(50.0), .01)
        p.hear("[download] Destination: a.f140.m4a")
        assertEquals("never backwards", 92.0, p.whole(0.0), .01)
        assertEquals(100.0, p.whole(100.0), .01)
        assertEquals(40.0, PartProgress().whole(40.0), .01)
    }

    @Test fun progressIsReadFromOneLine() {
        val p = LocalDownloader.progressOf("siphon-progress 512 1024 2048.5 7 50.0")!!
        assertEquals(50.0, p.percent!!, .01)
        assertEquals(7.0, p.eta!!, .01)
        assertEquals(33.0, LocalDownloader.progressOf("siphon-progress 512 NA NA NA 33.0")!!.percent!!, .01)
        assertNull(LocalDownloader.progressOf("[download] Destination: a.mp4"))
    }

    @Test fun qualitiesComeFromTheDump() {
        val f = FoundFormats.parse("""{"title":"T","extractor":"youtube","duration":10,"formats":[{"format_id":"sb","ext":"mhtml"},{"format_id":"140","ext":"m4a","vcodec":"none","acodec":"mp4a.40.2","filesize":100},{"format_id":"137","ext":"mp4","height":1080,"vcodec":"avc1","acodec":"none","filesize_approx":900}]}""")
        assertEquals(listOf("137", "140"), f.formats.map { it.id })
        assertTrue(f.formats[0].approx)
        assertNull(f.formats[1].vcodec)
    }

    @Test fun aProgramWithAFirstLineStillUnpacks() {
        val dir = java.nio.file.Files.createTempDirectory("unpack").toFile()
        val zip = java.io.ByteArrayOutputStream().also { o -> o.write("#!/usr/bin/env python3\n".toByteArray()); java.util.zip.ZipOutputStream(o).use { it.putNextEntry(java.util.zip.ZipEntry("a/b.txt")); it.write(1); it.closeEntry() } }.toByteArray()
        Runner.unpack(zip.inputStream(), dir)
        assertTrue(java.io.File(dir, "a/b.txt").isFile)
        val bad = java.io.ByteArrayOutputStream().also { o -> java.util.zip.ZipOutputStream(o).use { it.putNextEntry(java.util.zip.ZipEntry("../out.txt")); it.closeEntry() } }.toByteArray()
        assertTrue(runCatching { Runner.unpack(bad.inputStream(), dir) }.isFailure)
        dir.deleteRecursively()
    }
}
