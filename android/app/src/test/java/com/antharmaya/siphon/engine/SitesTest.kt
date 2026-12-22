package com.antharmaya.siphon.engine

import com.antharmaya.siphon.engine.sites.Apps
import com.antharmaya.siphon.engine.sites.GoogleDrive
import com.antharmaya.siphon.engine.sites.Held
import com.antharmaya.siphon.engine.sites.Magnets
import com.antharmaya.siphon.engine.sites.Mega
import com.antharmaya.siphon.engine.sites.PageContents
import com.antharmaya.siphon.engine.sites.Copy
import com.antharmaya.siphon.engine.sites.Sites
import com.antharmaya.siphon.engine.sites.Song
import com.antharmaya.siphon.engine.sites.Songs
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

    private fun page(vararg m: Pair<String, String>) = m.joinToString("") { (k, v) -> "<meta property=\"$k\" content=\"$v\"/>" }

    @Test fun aSongIsReadFromItsPage() {
        val spotify = Songs.parse(page("og:type" to "music.song", "og:title" to "Don&#39;t Stop", "og:description" to "Ana · An Album · Song · 1987", "music:duration" to "214", "og:image" to "https://i/c.jpg"))
        assertEquals(Song("Don't Stop", "Ana", 214.0, "https://i/c.jpg"), spotify)
        assertEquals(Song("Never", "Rick", 214.0), Songs.parse(page("description" to "Listen. Duration: 3:34", "og:type" to "music.song", "og:title" to "Never by Rick on Apple\u00A0Music")))
        assertEquals(Song("Billie Jean", "Michael Jackson"), Songs.parse(page("og:type" to "music.song", "og:title" to "Michael Jackson - Billie Jean")))
        assertNull("a playlist isn't a song", Songs.parse(page("og:type" to "music.playlist", "og:title" to "Mix")))
        assertTrue(Songs.knows("https://open.spotify.com/intl-de/track/2y8mkajKikV5S1PRCMQ5WL?si=x"))
        assertEquals(false, Songs.knows("https://open.spotify.com/playlist/37i9"))
    }

    @Test fun theSongItselfComesBeforeOtherRecordings() {
        fun c(id: String, title: String, by: String, s: Double, v: Boolean = false) = Copy("https://y/$id", title, by, s, v, null)
        val found = listOf(c("live", "Michael Jackson - Billie Jean (Live) - 1983", "allanwv", 299.0), c("lyrics", "Billie Jean - Michael Jackson (Lyrics)", "Pizza Music", 295.0, true), c("own", "Michael Jackson - Billie Jean (Official Video)", "Michael Jackson", 296.0, true), c("long", "Michael Jackson - Billie Jean - Live Munich 1997", "LiveMJHD", 638.0), c("no", "Something else", "Nobody", 100.0))
        val ranked = Songs.rank(Song("Billie Jean", "Michael Jackson", 294.0), found).map { it.url.substringAfterLast('/') }
        assertEquals("own", ranked[0]); assertEquals("lyrics", ranked[1])
        assertEquals("nothing like it is left out", false, "no" in ranked)
        assertEquals("asked for the live one, the live one it is", "live", Songs.rank(Song("Billie Jean (Live)", "Michael Jackson", 299.0), found)[0].url.substringAfterLast('/'))
    }

    @Test fun ofEqualCopiesTheArtistsOwnComesFirst() {
        fun c(by: String, title: String, s: Double) = Copy("https://y/$by", title, by, s, false, null)
        val song = Song("KALYANI (with Shreya Ghoshal) - Remix", "ARJN, KDS, FIFTY4, Shreya Ghoshal", 269.0)
        val found = listOf(c("Oryzaa Nation", "Kalyani Mashup (Slowed+Reverb) - (with Shreya Ghoshal) ARJN | KDS", 1104.0), c("SANJUK ENT-", "KALYANI (with Shreya Ghoshal) OFFICIAL MUSIC VIDEO | ARJN | KDS", 288.0), c("Paattu Kadai", "KALYANI SONG - Shreya Ghoshal Official Music Video | ARJN", 288.0), c("MONEY VERSE RECORDS and ARJN", "KALYANI (with Shreya Ghoshal) OFFICIAL MUSIC VIDEO | ARJN | KDS", 288.0))
        assertEquals("MONEY VERSE RECORDS and ARJN", Songs.rank(song, found)[0].by)
    }

    @Test fun aListIsEachOfItsSongs() {
        val state = """{"props":{"pageProps":{"state":{"data":{"entity":{"type":"album","name":"Warm","visualIdentity":{"image":[{"url":"s","maxHeight":64},{"url":"big","maxHeight":640}]},"trackList":[
            {"uri":"spotify:track:a1","title":"One","subtitle":"Ana,${'\u00A0'}Bo","duration":85400,"entityType":"track"},{"uri":"spotify:episode:e","title":"Talk","entityType":"episode"},{"uri":"spotify:track:b2","title":"Two","subtitle":"Ana","duration":2000,"entityType":"track"}]}}}}}}"""
        val l = Songs.parseList("<script id=\"__NEXT_DATA__\" type=\"application/json\">$state</script>")!!
        assertEquals("Warm", l.title)
        assertEquals(Song("One", "Ana, Bo", 85.4, "big", "https://open.spotify.com/track/a1", "Warm", 1), l.songs[0])
        assertEquals(listOf("One", "Two"), l.songs.map { it.title })
        assertNull(Songs.parseList("<html></html>"))
        assertTrue(Songs.knowsList("https://open.spotify.com/intl-de/playlist/37i9dQZF1DXcBWIGoYBM5M?si=x"))
        assertTrue(Songs.knowsList("https://www.deezer.com/en/album/302127"))
        assertEquals(false, Songs.knowsList("https://open.spotify.com/track/2y8m"))
        assertEquals(false, Songs.knowsList("https://example.com/album/1"))
    }

    @Test fun aPublishedRecordingIsTakenOnlyWhenEverythingAgrees() {
        val remix = Song("KALYANI (with Shreya Ghoshal) - Remix", "ARJN, KDS, FIFTY4, Shreya Ghoshal", 269.4)
        val said = Songs.published("""
            {"webpage_url":"https://y/remix","title":"KALYANI (Remix)","track":"KALYANI (Remix)","artists":["ARJN","KDS"],"channel":"ARJN","duration":269,"album":"KALYANI"}
            {"webpage_url":"https://y/song","title":"KALYANI","track":"KALYANI","artists":["ARJN","KDS"],"channel":"ARJN","duration":234,"album":"KALYANI"}
        """.trimIndent())
        assertEquals("https://y/remix", said.single { Songs.isIt(remix, it) }.url)
        assertEquals("the same length, another recording", false, Songs.isIt(remix, said[1].copy(seconds = 269.0)))
        assertEquals("somebody else's", false, Songs.isIt(remix, said[0].copy(artists = listOf("Someone"), by = "Someone")))
        assertEquals("a length nobody can check", false, Songs.isIt(remix, said[0].copy(seconds = null)))
    }

    @Test fun theSameVideoElsewhereHasTheSameNameAndLength() {
        fun c(title: String, s: Double, v: Boolean = false) = Copy("https://y/${title.hashCode()}", title, "x", s, v, null)
        val promo = "The New Vimeo Player (You Know, For Videos)"
        assertEquals("a namesake of another length is another video", null, Songs.same(promo, 62.0, listOf(c(promo, 11.0), c("Getting To Know The New Vimeo Interface", 62.0))))
        val mountain = "The Mountain TSO Photography"
        assertEquals("The Mountain - Nuvole Bianche [TSO Photography]", Songs.same(mountain, 189.0, listOf(c("The Mountain", 189.0), c("The Mountain by Tso Photography / Hammock", 374.0), c("The Mountain - Nuvole Bianche [TSO Photography]", 189.0)))!!.title)
        assertEquals("one word names too many things", null, Songs.same("Mountain", 60.0, listOf(c("Mountain", 60.0))))
    }
}
