package com.antharmaya.siphon.engine.page

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

/** A kept page: the title it goes by, what counts as its writing, its file name, and the pictures inside its copy. */
class KeepPageTest {
    @Test fun aTitleThatIsOnlyTheSitesNameGivesWayToTheFirstHeading() {
        // The site's own name, everywhere on the page.
        assertEquals("Offline app plans for next year", Readable.title("Chatbot", "Chatbot", "Chatbot", "chat.example.com", "Offline app plans for next year"))
        // The address's main name.
        assertEquals("How tides work", Readable.title("Example", "", "", "www.example.co.uk", "How tides work"))
        // A brand line that shares no word with the writing.
        assertEquals("Offline App Strategy", Readable.title("\u200eBot - direct access to Big AI", "Offline App Strategy - Big Bot", "Bot", "bot.big.example", "Offline App Strategy"))
    }

    @Test fun aRealTitleStays() {
        assertEquals("User research for an offline app | Shared conversation", Readable.title("User research for an offline app | Shared conversation", "", "", "chat.example", "You"))
        assertEquals("Tides and the moon", Readable.title("Tides and the moon", "Tides and the moon - Daily", "Daily", "daily.example", "Why the moon moves the sea"))
        // A heading that is only a turn's name can't name a page.
        assertEquals("Chatbot", Readable.title("Chatbot", "Chatbot", "Chatbot", "chatbot.example", "You"))
        assertEquals("a.example", Readable.title("", "", "", "a.example", ""))
        // The place's name goes from a shared chat's title; an article's own title stays, whatever its first section is called.
        assertEquals("User research for an offline app", Readable.title("User research for an offline app | Shared Bot Conversation", "", "", "bot.example", "You"))
        assertEquals("Link rot", Readable.title("Link rot", "Link rot - Encyclopedia", "Encyclopedia", "en.m.encyclopedia.example", "Prevention and detection"))
    }

    @Test fun theMainNameOfAnAddress() {
        assertEquals("example", Readable.mainLabel("news.example.com"))
        assertEquals("example", Readable.mainLabel("www.example.co.uk"))
        assertEquals("localhost", Readable.mainLabel("localhost"))
    }

    @Test fun enoughWordsInAnyScript() {
        assertFalse(Readable.enough("Sign in to continue"))
        assertTrue(Readable.enough((1..40).joinToString(" ") { "word$it" }))
        assertTrue("writing without spaces counts by letters", Readable.enough("这是一段很长的中文文字".repeat(25)))
    }

    @Test fun aPageWithoutAnArticleIsKeptAsWhatStandsOnIt() {
        val visible = "First line of the page\n\n" + (1..60).joinToString(" ") { "w$it" } + "\nLast <line>"
        val a = Article.of("""{"at":"https://p.example/x","title":"","pageTitle":"P","site":"","heading":"","html":"<p>Sign in</p>","text":"Sign in","visible":${kotlinx.serialization.json.JsonPrimitive(visible)}}""", "https://p.example/x")!!
        assertTrue(a.html.startsWith("<p>First line of the page</p>"))
        assertTrue("its words stay words", a.html.contains("Last &lt;line&gt;"))
        assertEquals("p.example", a.host)
        assertNull("a page with no words at all is not kept", Article.of("""{"html":"","text":"","visible":"  "}""", "https://p.example/x"))
        assertNull(Article.of("not json", "https://p.example/x"))
    }

    @Test fun nothingInTheCopyRuns() {
        val dirty = """<p onclick="steal()">Hi <a href="javascript:alert(1)">x</a><img src="https://i.example/a.png" onerror='go()'></p><script>bad()</script><iframe src="https://f.example"></iframe><style>p{}</style>"""
        val clean = Readable.sanitize(dirty)
        listOf("onclick", "javascript:", "onerror", "<script", "<iframe", "<style").forEach { assertFalse(it, clean.contains(it, ignoreCase = true)) }
        assertTrue(clean.contains("""<img src="https://i.example/a.png">"""))
        val copy = Readable.copy(Article("https://p.example/a?b=1&c=2", "A <title>", "p.example", html = dirty, text = "Hi"), 0, Locale.UK)
        assertTrue(copy.contains(Readable.LOCKED))
        assertFalse(copy.contains("<script"))
        assertTrue(copy.contains("<h1>A &lt;title&gt;</h1>"))
        assertEquals("https://p.example/a?b=1&c=2", Readable.sourceOf(copy))
        assertEquals("A <title>", Readable.titleOf(copy))
        assertTrue(Readable.looked(copy, dark = true).contains("<html data-look=\"dark\""))
    }

    @Test fun picturesGoInsideUpToTheirLimits() {
        val big = "https://i.example/big.jpg"
        val html = """<p><img src="https://i.example/1.png"><img src="$big"><img src="https://i.example/1.png"><img src="https://i.example/q.png?a=1&amp;b=2"><img src="https://i.example/gone.png"></p>"""
        assertEquals(listOf("https://i.example/1.png", big, "https://i.example/q.png?a=1&b=2", "https://i.example/gone.png"), Readable.pictures(html))
        val asked = mutableListOf<Pair<String, Long>>()
        val out = Readable.inline(html, { u, limit ->
            asked += u to limit
            when (u) {
                big -> null // larger than its limit: the fetcher gives nothing
                "https://i.example/gone.png" -> throw java.io.IOException("gone")
                else -> Readable.Got("image/png", byteArrayOf(1, 2, 3))
            }
        })
        assertEquals("each picture is asked for once, at most 2 MB", asked.map { it.first }.distinct().size, asked.size)
        assertTrue(asked.all { it.second == Readable.ONE })
        assertEquals(2, Regex("""src="data:image/png;base64,AQID" data-from="https://i.example/1.png"""").findAll(out).count())
        assertTrue("the address keeps its own form", out.contains("""data-from="https://i.example/q.png?a=1&amp;b=2""""))
        assertTrue("a picture too large keeps its link", out.contains("""<img src="$big">"""))
        assertTrue("one that didn't come keeps its link", out.contains("""<img src="https://i.example/gone.png">"""))
    }

    @Test fun allPicturesTogetherStayUnderTheirLimit() {
        val html = (1..12).joinToString("") { """<img src="https://i.example/$it.jpg">""" }
        val piece = ByteArray(1_900_000)
        var fetched = 0
        val out = Readable.inline(html, { _, limit -> fetched++; if (piece.size > limit) null else Readable.Got("image/jpeg", piece) })
        val inside = Regex("data:image/jpeg").findAll(out).count()
        assertTrue("$inside inside", inside * piece.size <= Readable.ALL)
        assertEquals((Readable.ALL / piece.size).toInt(), inside)
        assertEquals("the rest keep their links", 12 - inside, Regex("""<img src="https://""").findAll(out).count())
    }

    @Test fun fileNames() {
        assertEquals("Tides and the moon.pdf", Readable.fileName("Tides and the moon", "pdf"))
        assertEquals("a_b_ c.md", Readable.fileName("a/b: c", "md"))
        val long = Readable.fileName("word ".repeat(40), "pdf")
        assertTrue(long, long.length <= 95 && long.endsWith("word.pdf"))
        assertTrue(Readable.fileName("  ", "png", 0).matches(Regex("""Page \d{4}-\d\d-\d\d \d\d\.\d\d\.png""")))
    }

    @Test fun aDraftReadsBackAsItWas() {
        val a = Article("https://p.example/x", "T", "p.example", "By me", "2026-01-01", "en", "ltr", "<p>hi</p>", "hi", "hi")
        assertEquals(a, Article.fromDraft(kotlinx.serialization.json.Json.parseToJsonElement(Readable.draft(a)).jsonObject))
        assertNotNull(Readable.markdown(a, "body").takeIf { it.startsWith("# T\n\n<https://p.example/x>\n\nbody") })
    }

    private val kotlinx.serialization.json.JsonElement.jsonObject get() = this as kotlinx.serialization.json.JsonObject
}
