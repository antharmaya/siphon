package com.antharmaya.siphon.engine.page

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Siphon's own Markdown: the parts notes and kept pages use, and nothing in a file that can run. */
class MarkdownTest {
    @Test fun blocks() {
        val h = Markdown.html("# Title\n\nOne line\nnext line\n\n## Sub ##\n\n---\n\n> quoted\n> more")
        assertTrue(h, h.contains("<h1>Title</h1>"))
        assertTrue(h, h.contains("<p>One line<br>\nnext line</p>"))
        assertTrue(h, h.contains("<h2>Sub</h2>"))
        assertTrue(h, h.contains("<hr>"))
        assertTrue(h, h.contains("<blockquote>\n<p>quoted<br>\nmore</p>\n</blockquote>"))
    }

    @Test fun lists() {
        val h = Markdown.html("- one\n- two\n  - inner\n- [x] done\n\n3. three\n4. four")
        assertTrue(h, h.contains("<ul>\n<li>one</li>\n<li>two\n<ul>\n<li>inner</li>\n</ul>\n</li>\n<li>\u2611 done</li>\n</ul>"))
        assertTrue(h, h.contains("<ol start=\"3\">\n<li>three</li>\n<li>four</li>\n</ol>"))
    }

    @Test fun codeStaysAsWritten() {
        val h = Markdown.html("```kotlin\nval a = \"<b>\" // **not bold**\n```\n\nUse `a*b*c` here")
        assertTrue(h, h.contains("<pre><code class=\"language-kotlin\">val a = &quot;&lt;b&gt;&quot; // **not bold**</code></pre>"))
        assertTrue(h, h.contains("Use <code>a*b*c</code> here"))
    }

    @Test fun wordsAndLinks() {
        assertEquals("<strong>bold</strong> and <em>soft</em> and <del>gone</del>", Markdown.inline("**bold** and *soft* and ~~gone~~"))
        assertEquals("snake_case_name stays", Markdown.inline("snake_case_name stays"))
        assertEquals("<a href=\"https://a.example/x?b=1&amp;c=2\">see <strong>it</strong></a>", Markdown.inline("[see **it**](https://a.example/x?b=1&c=2)"))
        assertEquals("<img src=\"https://a.example/p.png\" alt=\"a picture\">", Markdown.inline("![a picture](https://a.example/p.png)"))
        assertEquals("go to <a href=\"https://a.example/x\">https://a.example/x</a>.", Markdown.inline("go to https://a.example/x."))
        assertEquals("<a href=\"https://a.example\">https://a.example</a>", Markdown.inline("<https://a.example>"))
    }

    @Test fun nothingInAFileCanRun() {
        val h = Markdown.html("<script>bad()</script>\n\n[x](javascript:alert(1)) ![y](data:text/html,hi) <img src=x onerror=go()>")
        assertFalse(h, h.contains("<script"))
        assertFalse(h, h.contains("href=\"javascript"))
        assertFalse(h, h.contains("<img src=x"))
        assertTrue(h, h.contains("&lt;script&gt;"))
    }

    @Test fun tables() {
        val h = Markdown.html("| Name | Size |\n|:-----|-----:|\n| a \\| b | 1 |\n| c | 2 |")
        assertTrue(h, h.contains("<thead><tr><th>Name</th><th style=\"text-align:right\">Size</th></tr></thead>"))
        assertTrue(h, h.contains("<tr><td>a | b</td><td style=\"text-align:right\">1</td></tr>"))
    }

    @Test fun plainTextKeepsItsLines() {
        assertEquals("<p>a &lt;b&gt;<br>\nc</p>\n<p>d</p>", Markdown.plain("a <b>\nc\n\n\nd"))
    }
}
