package com.antharmaya.siphon.engine.open

import com.antharmaya.siphon.model.LinkLooks

/** An opening tag: attribute names in lower case, values unescaped. [text] only for script and title. */
class Tag(val name: String, val attrs: Map<String, String>, val text: String = "") {
    operator fun get(key: String): String = attrs[key].orEmpty()
}

/**
 * Reads the few HTML tags Siphon cares about from a page nobody vouches for. Not a parser: a scanner that
 * walks the text once, so no page, however broken or hostile, can make it slow. The phone's twin of the
 * engine's `resolve/markup.py`.
 */
object Markup {
    private const val MAX_TAGS = 50_000

    /** What's inside these is text, not tags. */
    private val RAW = setOf("script", "style", "title", "textarea")

    fun tags(page: String, vararg wanted: String): Sequence<Tag> = sequence {
        var at = 0
        var seen = 0
        while (seen < MAX_TAGS) {
            at = page.indexOf('<', at)
            if (at < 0) return@sequence
            if (page.startsWith("<!--", at)) {
                val end = page.indexOf("-->", at + 4)
                if (end < 0) return@sequence
                at = end + 3
                continue
            }
            var end = at + 1
            if (end >= page.length || !page[end].isAsciiLetter()) { at++; continue }
            while (end < page.length && (page[end].isAsciiLetter() || page[end].isDigit() || page[end] in ":-_")) end++
            seen++
            val name = page.substring(at + 1, end).lowercase()
            val attrs = LinkedHashMap<String, String>()
            at = attributes(page, end, attrs)
            var text = ""
            if (name in RAW) {
                val close = page.indexOf("</$name", at, ignoreCase = true).let { if (it < 0) page.length else it }
                text = page.substring(at, close)
                at = close
            }
            if (name in wanted) yield(Tag(name, attrs, text))
        }
    }

    private fun Char.isAsciiLetter() = this in 'a'..'z' || this in 'A'..'Z'

    /** Fills [out] from the attributes at [from]; returns where the tag ends. */
    private fun attributes(page: String, from: Int, out: MutableMap<String, String>): Int {
        var at = from
        val n = page.length
        while (at < n) {
            val c = page[at]
            if (c == '>') return at + 1
            if (c.isWhitespace() || c in "/=\"'") { at++; continue }
            var start = at
            while (at < n && !page[at].isWhitespace() && page[at] !in "=>/") at++
            val key = page.substring(start, at).lowercase()
            while (at < n && page[at].isWhitespace()) at++
            var value = ""
            if (at < n && page[at] == '=') {
                at++
                while (at < n && page[at].isWhitespace()) at++
                if (at < n && page[at] in "\"'") {
                    val end = page.indexOf(page[at], at + 1).let { if (it < 0) n else it }
                    value = page.substring(at + 1, end)
                    at = end + 1
                } else {
                    start = at
                    while (at < n && !page[at].isWhitespace() && page[at] != '>') at++
                    value = page.substring(start, at)
                }
            }
            if (key.isNotEmpty() && key !in out) out[key] = LinkLooks.unescapeHtml(value).trim()
        }
        return n
    }

    private val BREAK = Regex("""<(?:br|/p|/div|/li|/h[1-6])\b[^<>]*>""", RegexOption.IGNORE_CASE)
    private val TAG = Regex("""<[^<>]*>""")
    private val SPACE = Regex("""\s+""")

    /** The first line of a post's text that says something, without markup or links, cut to fit a title. */
    fun words(fragment: String?, most: Int = 90): String? =
        LinkLooks.unescapeHtml(TAG.replace(BREAK.replace(fragment.orEmpty().take(20_000), "\n"), "")).lineSequence()
            .map { l -> l.split(SPACE).filter { it.isNotEmpty() && !it.startsWith("http://") && !it.startsWith("https://") }.joinToString(" ") }
            .firstOrNull { it.length > 1 }
            ?.let { if (it.length <= most) it else it.take(most - 2).trimEnd() + "\u2026" }
}
