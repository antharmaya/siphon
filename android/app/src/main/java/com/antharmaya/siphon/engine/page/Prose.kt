package com.antharmaya.siphon.engine.page

import com.antharmaya.siphon.data.TextIndex

/**
 * How much of a page is writing of its own: the words left once its links, menus, buttons and forms are taken away.
 * A page that is mostly words is something to read, whatever its title says or whatever files it mentions.
 */
object Prose {
    /** About a screen and a half of writing: an article, a chat, a post that says something. */
    const val ARTICLE = 250

    /** The page's own words. Scripts written without spaces count about one word for every five letters. */
    fun words(html: String): Int {
        val text = TextIndex.wordsOfPage(AWAY.replace(html, " "))
        val spaced = SPACE.split(text).count { w -> w.any(Char::isLetterOrDigit) }
        return maxOf(spaced, text.count(Char::isLetter) / 5)
    }

    fun isArticle(html: String): Boolean = words(html) >= ARTICLE

    private val AWAY = Regex("""<(nav|header|footer|aside|a|button|select|form|label)\b[^>]*>.*?</\1\s*>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val SPACE = Regex("""\s+""")
}
