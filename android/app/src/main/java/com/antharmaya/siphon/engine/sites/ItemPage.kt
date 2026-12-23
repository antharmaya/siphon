package com.antharmaya.siphon.engine.sites

import com.antharmaya.siphon.model.LinkLooks
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * The page of one thing, read as it is sent: many name their file in a player, a tag or a script. It answers in a
 * moment; a page that only builds its player with a program is opened in the browser instead ([com.antharmaya.siphon.engine.PageEye.find]).
 *
 * The computer's twin is src/siphon/resolve/itempage.py.
 */
object ItemPage {
    private const val VIDEO_EXT = "mp4|m4v|webm|mkv|mov|avi|wmv|flv|mpe?g|3gp|ogv"
    private val VIDEO_FILE = Regex("""\.($VIDEO_EXT)(?=$|[?#\s"'<)])""", RegexOption.IGNORE_CASE)
    private val QUOTED = Regex("""https?:\\?/\\?/[^\s"'<>]+?\.(?:$VIDEO_EXT)(?:\?[^\s"'<>]*)?(?=[\s"'<>\\]|$)""", RegexOption.IGNORE_CASE)
    private val VOID = setOf("area", "base", "br", "col", "embed", "hr", "img", "input", "link", "meta", "source", "track", "wbr")
    private val QUIET = Regex("""<(script|style|noscript|template)\b[^>]*>.*?</\1\s*>|<!--.*?-->""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val TOKEN = Regex("""<(/?)([a-zA-Z][\w:-]*)((?:[^>"']++|"[^"]*"|'[^']*')*+)>""")
    private val ATTR = Regex("""([\w:-]+)\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s"'>]+))|([\w:-]+)""")

    private class Node(val tag: String, val attrs: Map<String, String>, val parent: Node?) {
        val kids = mutableListOf<Node>()
        val text = mutableListOf<String>()
        fun walk(): Sequence<Node> = sequence { yield(this@Node); kids.forEach { yieldAll(it.walk()) } }
    }

    /** A forgiving tree of the page: unclosed tags close with their parent, stray closings are ignored. */
    private fun tree(html: String): Node {
        val root = Node("#root", emptyMap(), null)
        var at = root
        val body = html.replace(QUIET, " ")
        var last = 0
        for (m in TOKEN.findAll(body)) {
            body.substring(last, m.range.first).let { t -> LinkLooks.unescapeHtml(t).trim().takeIf { it.isNotEmpty() }?.let { at.text += it } }
            last = m.range.last + 1
            val tag = m.groupValues[2].lowercase()
            if (m.groupValues[1] == "/") {
                var n: Node? = at
                while (n != null && n !== root && n.tag != tag) n = n.parent
                if (n != null && n !== root) at = n.parent ?: root
            } else {
                val attrs = ATTR.findAll(m.groupValues[3]).associate { a ->
                    val k = (a.groupValues[1].ifEmpty { a.groupValues[5] }).lowercase()
                    k to LinkLooks.unescapeHtml(a.groupValues.slice(2..4).firstOrNull { it.isNotEmpty() }.orEmpty())
                }
                val n = Node(tag, attrs, at)
                at.kids += n
                if (tag !in VOID && !m.groupValues[3].trimEnd().endsWith("/")) at = n
            }
        }
        return root
    }

    private fun resolve(base: String, ref: String): String? = base.toHttpUrlOrNull()?.resolve(ref.trim())?.toString()
    private fun path(u: String) = u.toHttpUrlOrNull()?.encodedPath.orEmpty()

    /** The video file a single item's page plays or offers, or null. [inward]: addresses this page may not point at. */
    fun mediaIn(page: String, html: String, inward: (String) -> Boolean = { false }): String? {
        val root = tree(html)
        val played = mutableListOf<String>()
        val metas = mutableListOf<String>()
        val links = mutableListOf<String>()
        val video = setOf("og:video:secure_url", "og:video:url", "og:video", "twitter:player:stream")
        for (n in root.walk()) {
            val a = n.attrs
            when {
                (n.tag == "video" || n.tag == "source") && !a["src"].isNullOrBlank() -> {
                    val type = a["type"].orEmpty()
                    if (n.tag == "video" || type.startsWith("video") || type.isEmpty() || VIDEO_FILE.containsMatchIn(a["src"]!!)) played += a["src"]!!
                }
                n.tag == "meta" && (a["property"] ?: a["name"]).orEmpty().lowercase() in video -> a["content"]?.let { metas += it }
                n.tag == "a" && !a["href"].isNullOrBlank() && VIDEO_FILE.containsMatchIn(a["href"]!!.substringBefore('?')) -> if ("download" in a) links.add(0, a["href"]!!) else links += a["href"]!!
            }
        }
        // A file only a script names: in its data or its settings.
        val quoted = QUOTED.findAll(html).map { it.value.replace("\\/", "/") }.toList()
        val named = (played + metas).mapNotNull { resolve(page, it) }.toSet()
        return (played + metas + links + quoted).asSequence()
            .mapNotNull { resolve(page, it) }
            .filter { it.startsWith("http") && !inward(it) }
            .firstOrNull { VIDEO_FILE.containsMatchIn(path(it)) || it in named }
    }
}
