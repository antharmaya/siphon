package com.antharmaya.siphon.engine.page

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A page that is mostly its own writing reads as something to keep, whatever its links, menus and title. */
class ProseTest {
    private fun para(n: Int) = "<p>" + (1..n).joinToString(" ") { "word$it" } + "</p>"

    @Test fun aChatFullOfWritingIsAnArticle() {
        val html = "<html><head><title>Chat</title><script>var a = 1;</script></head><body><nav><a href=/>Home</a></nav>" +
            "<main><h2>You</h2>${para(40)}<h2>Answer</h2>${para(260)}</main></body></html>"
        assertTrue(Prose.isArticle(html))
    }

    @Test fun aSignInPageIsNot() {
        val html = "<body><header>Site</header><form><label>Email</label><input><button>Continue</button></form>" +
            "<p>By continuing you agree to the terms and privacy policy.</p><footer>${para(300)}</footer></body>"
        assertFalse(Prose.isArticle(html))
    }

    @Test fun aListOfLinksIsNot() {
        val html = "<body><ul>" + (1..200).joinToString("") { "<li><a href=/f$it.pdf>File number $it of the set</a></li>" } + "</ul></body>"
        assertFalse(Prose.isArticle(html))
    }

    @Test fun writingWithoutSpacesCountsByLetters() {
        val html = "<body><p>" + "这是一段很长的中文文字".repeat(130) + "</p></body>"
        assertTrue(Prose.isArticle(html))
    }
}
