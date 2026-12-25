package com.antharmaya.siphon.engine

import com.antharmaya.siphon.engine.sites.PageContents
import org.junit.Assert.assertEquals
import org.junit.Test

/** A page of words with only its own frame around it (logos, icons, a sign-in button) holds no pictures to take. */
class PageFrameTest {
    private val at = "https://words.example/share/abc"
    private fun pics(html: String, declared: List<String> = emptyList()) = PageContents.read(at, html, declared).pictures

    @Test fun aPreviewPictureNamedOnlyInTheHeadIsNotShown() {
        val card = "https://cdn.example/img/preview_card_4f9e1c2a.png"
        val page = """<html><head><meta property="og:image" content="$card"><link rel="icon" href="$card"></head><body><p>Some long writing.</p></body></html>"""
        assertEquals(emptyList<String>(), pics(page, listOf(card)))
        // When the page really draws it, it counts, as before.
        assertEquals(listOf(card), pics(page.replace("<p>", """<img src="$card"><p>"""), listOf(card)))
    }

    @Test fun aSignInButtonsPictureIsNoPicture() {
        val page = """<body><p>Writing.</p><a href="/auth/login?next=/share/abc"><img src="https://cdn.example/brand/g_mark_large.png">Continue</a></body>"""
        assertEquals(emptyList<String>(), pics(page))
        assertEquals(emptyList<String>(), pics(page.replace("/auth/login?next=/share/abc", "https://accounts.example/ServiceLogin?continue=x")))
    }

    @Test fun oneLoneWayOutIsNotThePagesPicture() {
        val one = """<body><a href="https://elsewhere.example/offer"><img src="https://cdn.example/x/banner_big_77.jpg"></a></body>"""
        assertEquals(emptyList<String>(), pics(one))
        val two = one.replace("</body>", """<a href="https://elsewhere.example/two"><img src="https://cdn.example/x/second_big_88.jpg"></a></body>""")
        assertEquals(2, pics(two).size)
    }

    @Test fun thePagesHeaderAndMenuHoldNoPictures() {
        val page = """<body><header><img src="https://cdn.example/a/brandmark_big.png"></header><nav><img src="https://cdn.example/a/menu_art.png"></nav>
            <article><header><img src="https://cdn.example/a/story_hero.jpg"></header><p>Story</p></article><footer><img src="https://cdn.example/a/partner.png"></footer></body>"""
        assertEquals(listOf("https://cdn.example/a/story_hero.jpg"), pics(page))
    }

    @Test fun aLargeFileDrawnIconSizedIsAnIcon() {
        val page = """<body><img src="https://cdn.example/a/mark.png" data-siphon="512x512" data-siphon-box="24x24"><img src="https://cdn.example/a/strip.png" data-siphon="1200x300" data-siphon-box="160x32"><img src="https://cdn.example/a/photo.jpg" data-siphon="1600x900" data-siphon-box="360x203"><img src="https://cdn.example/a/tile.jpg" data-siphon="600x600" data-siphon-box="86x86"></body>"""
        assertEquals(listOf("https://cdn.example/a/photo.jpg", "https://cdn.example/a/tile.jpg"), pics(page))
    }

    @Test fun aControlsPictureAndTheSitesNameDrawnAreNotThePages() {
        val page = """<body><img src="https://cdn.example/m/i/menu_2.png" alt="Menu"><img src=https://cdn.example/aah/words/essays-3.gif style="max-width:240px" alt="Words" />
            <p>A long essay.</p><img src="https://cdn.example/aah/words/garden.jpg" alt="The garden in May"><img alt="Back to Top" src="https://cdn.example/m/i/mobile-back-to-top_2.png" /></body>"""
        assertEquals(listOf("https://cdn.example/aah/words/garden.jpg"), pics(page))
    }
}
