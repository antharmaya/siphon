package com.antharmaya.siphon.engine

import com.antharmaya.siphon.engine.sites.Largest
import com.antharmaya.siphon.engine.sites.PageContents
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Siphon's own picture engine: which pictures are the post's, and where their largest copies are. */
class OwnPicturesTest {
    @Test fun theLargestCopyIsTriedFirstAndTheShownOneLast() {
        fun first(u: String) = Largest.copies(u).also { assertEquals("the one that was shown is always kept", u, it.last()) }.first()
        assertEquals("https://i.pinimg.com/originals/a7/66/56/a.jpg", first("https://i.pinimg.com/736x/a7/66/56/a.jpg"))
        assertEquals(listOf("8k", "4k", "large"), Largest.copies("https://cdna.artstation.com/p/assets/images/images/104/720/872/large/x-01.jpg?17").map { it.split('/').let { p -> p[p.size - 2] } })
        assertEquals("https://mir-s3-cdn-cf.behance.net/project_modules/source/a51.jpg", first("https://mir-s3-cdn-cf.behance.net/project_modules/max_3840_webp/a51.jpg"))
        assertEquals("https://pbs.twimg.com/media/G?format=jpg&name=orig", first("https://pbs.twimg.com/media/G?format=jpg&name=small"))
        assertEquals("https://upload.wikimedia.org/wikipedia/commons/4/47/Mars.jpg", first("https://upload.wikimedia.org/wikipedia/commons/thumb/4/47/Mars.jpg/320px-Mars.jpg"))
        assertEquals("https://live.staticflickr.com/5548/9460188482_677427acae_b.jpg", first("https://live.staticflickr.com/5548/9460188482_677427acae.jpg"))
        assertEquals("https://blog.example/img/sea.png", first("https://blog.example/_next/image?url=%2Fimg%2Fsea.png&w=640&q=75"))
        assertEquals("https://blog.example/up/sea.jpg", first("https://blog.example/up/sea-300x200.jpg"))
        assertEquals("https://blog.example/up/sea.jpg", first("https://i0.wp.com/blog.example/up/sea.jpg?resize=300"))
        assertEquals(listOf("https://other.example/736x/a.jpg"), Largest.copies("https://other.example/736x/a.jpg"))
    }

    @Test fun aPostsOwnPicturesAreToldFromTheOnesThatLeadOn() {
        val more = (1..8).joinToString("") { """<a href="/post/$it"><img src="/m/more$it.jpg" data-siphon="640x480"></a>""" }
        val c = PageContents.read("https://art.example/post/77", """<img src="/m/one.jpg" data-siphon="1200x900"><a href="/post/77/media/2"><img src="/m/two.jpg" data-siphon="900x1200"></a><img src="/m/face.jpg" data-siphon="150x150">$more""")
        assertEquals(listOf("https://art.example/m/one.jpg", "https://art.example/m/two.jpg"), c.pictures)
        assertEquals(8, c.others.size)
        assertEquals("a page of nothing but links to pictures holds those", 8, PageContents.read("https://art.example/", more).pictures.size)
    }

    @Test fun thePostsBelowAPostAreNotIt() {
        val page = (1..4).joinToString("") { """<article><img src="/m/$it.jpg" data-siphon="800x800"></article>""" }
        assertEquals(listOf("https://blog.example/m/1.jpg"), PageContents.read("https://blog.example/post/1/x", page).pictures)
        assertEquals("on the front page they are all wanted", 4, PageContents.read("https://blog.example/", page).pictures.size)
    }

    @Test fun aSitesDoorIsNotThePost() {
        val post = "https://www.instagram.com/p/CUbHfhpswxt/"
        assertTrue(PagePeek.isWall("Instagram", post, post))
        assertTrue(PagePeek.isWall("Anything", "https://www.instagram.com/accounts/login/?next=x", post))
        assertTrue(PagePeek.isWall("Reddit - Prove your humanity", "https://www.reddit.com/r/a/", "https://www.reddit.com/r/a/"))
        assertTrue(PagePeek.isWall("Just a moment...", "https://a.example/p/1", "https://a.example/p/1"))
        assertFalse(PagePeek.isWall("Behance", "https://www.behance.net/", "https://www.behance.net/"))
        assertFalse(PagePeek.isWall("A log in the river", "https://a.example/p/1", "https://a.example/p/1"))
        listOf("Log in to Facebook", "Login \u2022 Instagram", "Facebook - Log In or Sign Up").forEach { assertTrue(it, PagePeek.isWall(it, "https://a.example/p/1", "https://a.example/p/1")) }
        assertFalse(PagePeek.isWall(null, "https://a.example/p/1", "https://a.example/p/1"))
    }

    @Test fun onlyAPostIsTakenWithoutAsking() {
        listOf("https://www.artstation.com/artwork/o09YOw", "https://www.behance.net/gallery/2600/X", "https://www.flickr.com/photos/nasa/946018", "https://www.threads.com/@nasa/post/Dg6").forEach { assertTrue(it, PageContents.isPost(it)) }
        listOf("https://example.com/", "https://news.example/about", "https://www.artstation.com/").forEach { assertFalse(it, PageContents.isPost(it)) }
    }

    @Test fun everySlideOfAPostIsReadAndNoneOfTheOnesAround() {
        fun img(n: String) = """{"image_versions2":{"candidates":[{"url":"https://c.example/$n-s.jpg","width":320,"height":400},{"url":"https://c.example/$n.jpg","width":1080,"height":1350}]}}"""
        val film = """{"video_versions":[{"url":"https://c.example/f.mp4","width":720,"height":1280}],"image_versions2":{"candidates":[{"url":"https://c.example/f.jpg","width":720,"height":1280}]}}"""
        val html = """<script type="application/json" data-x>{"a":[{"code":"OTHER123","carousel_media":[${img("x")},${img("y")},${img("z")}]},{"m":{"code":"DgqSvVqn29N","carousel_media":[${img("a")},$film,${img("b")}]}}]}</script><script type="application/json">{"code":"DgqSvVqn29N","image_versions2":</script>"""
        val got = com.antharmaya.siphon.engine.sites.Slides.read("https://www.instagram.com/nasa/p/DgqSvVqn29N/?x=1", html)
        assertEquals(listOf("https://c.example/a.jpg", "https://c.example/f.mp4", "https://c.example/b.jpg"), got.map { it.url })
        assertEquals(listOf(false, true, false), got.map { it.video })
        assertTrue(com.antharmaya.siphon.engine.sites.Slides.tellAll("https://www.instagram.com/p/DgqSvVqn29N/"))
        assertFalse("a reel is one video: yt-dlp knows its qualities", com.antharmaya.siphon.engine.sites.Slides.tellAll("https://www.instagram.com/reel/DaJ2jP-pJef/"))
    }

    @Test fun aShareLinkIsFollowedToThePost() {
        listOf("https://www.instagram.com/share/FX2wBwqOe", "https://vm.tiktok.com/ZM1/", "https://pin.it/abc", "https://www.reddit.com/r/pics/s/AbC").forEach { assertTrue(it, Follow.isShort(it)) }
        listOf("https://www.instagram.com/p/DgqSvVqn29N/", "https://bitly.example/x", "https://example.com/share/1").forEach { assertFalse(it, Follow.isShort(it)) }
    }
}
