package com.antharmaya.siphon.engine

import com.antharmaya.siphon.engine.sites.Apps
import com.antharmaya.siphon.engine.sites.GoogleDrive
import com.antharmaya.siphon.engine.sites.Held
import com.antharmaya.siphon.engine.sites.Magnets
import com.antharmaya.siphon.engine.sites.Mega
import com.antharmaya.siphon.engine.sites.PageContents
import com.antharmaya.siphon.engine.sites.Sites
import com.antharmaya.siphon.engine.sites.Web
import com.antharmaya.siphon.model.LinkLook
import com.antharmaya.siphon.model.Option
import com.antharmaya.siphon.model.Picks
import com.antharmaya.siphon.model.SiphonFormatters
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What a link offers, from recorded answers: no network. */
class SitesTest {
    private class Told(val answers: Map<String, String>) : Web {
        override fun text(url: String, post: String?, headers: Map<String, String>) = answers.entries.firstOrNull { url.endsWith(it.key) }?.value
        override fun file(url: String) = DirectProbe(true, url.substringBefore('?').substringAfterLast('/'), "application/octet-stream", 10, true, url)
    }

    private val repo = mapOf(
        "/repos/antharmaya/siphon" to """{"name":"siphon","default_branch":"master","owner":{"avatar_url":"https://a/face.png"}}""",
        "/releases/latest" to """{"tag_name":"v1","assets":[{"name":"siphon-x86_64.apk","size":5,"browser_download_url":"https://g/x86.apk"},{"name":"siphon-arm64-v8a.apk","size":7,"browser_download_url":"https://g/arm.apk"}]}""",
        "/git/trees/master?recursive=1" to """{"tree":[{"type":"blob","path":"docs/a b.md","size":3},{"type":"tree","path":"docs/x"},{"type":"blob","path":"other.md","size":3}]}""",
    )

    @Test fun aRepositoryOffersTheProjectNotItsSharingCard() {
        val o = Sites(Told(repo)).look("https://github.com/antharmaya/siphon?tab=readme") as LinkLook.Offer
        assertEquals(listOf(Option.Kind.APP, Option.Kind.PROJECT, Option.Kind.FILES), o.options.map { it.kind })
        assertEquals("https://g/arm.apk", o.options[0].url)
        assertEquals("https://github.com/antharmaya/siphon/archive/HEAD.zip", o.options[1].url)
        assertEquals("siphon-master.zip", (o.options[1].look as LinkLook.File).name)
    }

    @Test fun aRepositoryStillWorksWhenGitHubStopsAnswering() {
        val o = Sites(Told(emptyMap())).look("https://github.com/a/b.git") as LinkLook.Offer
        assertEquals("https://github.com/a/b/archive/HEAD.zip", o.options.single().url)
    }

    @Test fun aFolderInARepositoryListsItsOwnFiles() {
        val o = Sites(Told(repo)).look("https://github.com/antharmaya/siphon/tree/master/docs") as LinkLook.Offer
        val files = o.options.first { it.name == "This folder" }.look as LinkLook.Collection
        assertEquals("a b.md" to "https://github.com/antharmaya/siphon/raw/master/docs/a%20b.md", files.entries.single().let { it.title to it.url })
    }

    @Test fun oneFileIsTheFile() {
        assertEquals("https://github.com/a/b/raw/main/x.py", Sites(Told(emptyMap())).address("https://github.com/a/b/blob/main/x.py")!!.url)
        listOf("https://github.com/features/actions", "https://github.com/a/b/issues/3", "https://github.com/a/b/releases/download/v1/x.zip").forEach { assertNull(it, Sites(Told(repo)).look(it)) }
    }

    @Test fun onlyAnAndroidAppIsTheAppForThisPhone() {
        fun pick(vararg n: String) = Apps.forThisPhone(n.map { Held(it, it) })?.name
        assertNull("Alpine packages end in .apk too", pick("glab_1.140.0_linux_arm64.apk"))
        assertNull(pick("app-x86_64.apk", "app-armeabi-v7a.apk"))
        assertEquals("app-universal.apk", pick("app-x86.apk", "app-universal.apk"))
        assertEquals("app.apk", pick("app.apk"))
    }

    @Test fun aDriveFolderGivesItsFilesAndWhatIsBelow() {
        fun row(id: String, kind: String, name: String) = """<div class="flip-entry" id="entry-$id" tabindex="0"><div><a href="https://drive.google.com/$kind$id" target="_blank"><div class="flip-entry-title">$name</div></a></div></div>"""
        val web = Told(mapOf("id=TOP#list" to "<title>Trip</title>" + row("SUB", "drive/folders/", "Day 1") + row("F1", "file/d/", "map &amp; plan.pdf"), "id=SUB#list" to "<title>Day 1</title>" + row("F2", "file/d/", "a.jpg")))
        val c = GoogleDrive.look("https://drive.google.com/drive/folders/TOP?usp=sharing".toHttpUrl(), web) as LinkLook.Collection
        assertEquals("Trip", c.title)
        assertEquals(listOf("map & plan.pdf" to "https://drive.google.com/file/d/F1/view", "Day 1/a.jpg" to "https://drive.google.com/file/d/F2/view"), c.entries.map { it.title to it.url })
    }

    @Test fun everyShapeOfMegaLinkIsRead() {
        fun l(s: String) = Mega.link(s.toHttpUrl())?.let { listOf(it.folder, it.id, it.key, it.node) }
        assertEquals(listOf(false, "9zxw", "KEY", null), l("https://mega.nz/file/9zxw#KEY"))
        assertEquals(listOf(false, "9zxw", "KEY", null), l("https://mega.nz/#!9zxw!KEY"))
        assertEquals(listOf(true, "8d4E", "KEY", null), l("https://mega.nz/folder/8d4E#KEY"))
        assertEquals(listOf(true, "8d4E", "KEY", "N1"), l("https://mega.nz/folder/8d4E#KEY/file/N1"))
        assertNull(l("https://mega.nz/pro"))
    }

    private val page = """
        <html><head><meta property="og:image" content="/social/og-image-card.png"></head><body>
        <img src="/static/logo.png"><img src="/a/avatar-12.jpg" width="40"><svg></svg>
        <a href="/photos/one-full.jpg"><img src="/photos/one-300x200.jpg" width="120"></a>
        <img src="/photos/two-300x200.jpg" srcset="/photos/two-300x200.jpg 300w, /photos/two.jpg 1600w">
        <img data-src="https://cdn.example.org/three.webp?w=900" src="data:image/gif;base64,R0">
        <script>var x = '<img src="/no.jpg">'</script>
        <a href="/files/Annual%20report.pdf">Report</a> <a href="/files/all.zip#x">All</a> <a href="/about">About</a>
        <a href="magnet:?xt=urn:btih:ABCDEF0123456789ABCDEF0123456789ABCDEF01&amp;dn=Big+Film">Torrent</a>
        <video><source src="/clip.mp4"></video></body></html>"""

    @Test fun aPageGivesItsPicturesAndFilesWithoutItsFurniture() {
        val f = PageContents.read("https://example.org/post/", page, listOf("https://example.org/social/og-image-card.png"))
        assertEquals(listOf("https://example.org/photos/one-full.jpg", "https://example.org/photos/two.jpg", "https://cdn.example.org/three.webp?w=900"), f.pictures)
        assertEquals(listOf("Annual report.pdf", "all.zip", "Big Film", "clip.mp4"), f.files.map { it.second })
        assertTrue(Magnets.isOne(f.files[2].first))
    }

    @Test fun aSharingCardIsNotWhatSomeoneCameFor() =
        assertTrue(PageContents.read("https://github.com/a/b", "<body>siphon siphon</body>", listOf("https://opengraph.githubassets.com/80def865237b/a/b")).pictures.isEmpty())

    @Test fun aMagnetIsALinkLikeAnyOther() {
        val m = "magnet:?xt=urn:btih:ABCDEF0123456789ABCDEF0123456789ABCDEF01&dn=Big+Film&tr=udp%3A%2F%2Ft.example%3A80"
        assertEquals(m, SiphonFormatters.extractUrlFromShareText("Look: $m thanks"))
        assertEquals("Big Film", Magnets.name(m))
        assertEquals(listOf(1, 3), Picks.chosen("torrent:1,3"))
        assertEquals(Picks.TORRENT, Picks.kind("torrent"))
    }
}
