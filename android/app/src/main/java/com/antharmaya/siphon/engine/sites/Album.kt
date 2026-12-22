package com.antharmaya.siphon.engine.sites

import com.antharmaya.siphon.model.LinkLooks
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Album pages: a wall of thumbnails, each opening a page of its own that holds the real file.
 *
 * File hosts and gallery sites show an album as tiles. A tile's picture is only a preview; for a video
 * it is a still. So the tiles are read one by one: which ones are videos (a file name like `clip.mp4`,
 * a running time like `4:21`, a play badge, an address like `/v/…`), and each video's own page is read
 * for the file it plays. The stills are never offered as if they were the album's pictures.
 *
 * The computer's twin is src/siphon/resolve/album.py.
 */
object Album {
    /** One tile: the page it opens, what it is, its name, the pictures it shows, and the file when it links straight to one. */
    data class Entry(val url: String, val kind: String, val name: String?, val thumb: String?, val stills: Set<String>, val file: String?)

    const val MOST_VIDEOS = 60
    /** Video pages that need the browser to show their file, at most. */
    const val BY_BROWSER = 6

    private const val VIDEO_EXT = "mp4|m4v|webm|mkv|mov|avi|wmv|flv|mpe?g|3gp|ogv"
    private val VIDEO_FILE = Regex("""\.($VIDEO_EXT)(?=$|[?#\s"'<)])""", RegexOption.IGNORE_CASE)
    private val PICTURE_FILE = Regex("""\.(jpe?g|png|gif|webp|avif|bmp|heic|tiff?)(?=$|[?#\s"'<)])""", RegexOption.IGNORE_CASE)
    private val RUNTIME = Regex("""(?<![\d:/.-])(?:\d{1,2}:)?[0-5]?\d:[0-5]\d(?![\d:])""")
    private val DATE = Regex("""\d{1,4}[/.-]\d{1,2}[/.-]\d{1,4}""")
    private val SAYS_VIDEO = Regex("""(^|[^a-z])(video|videos|play|playable|play-?icon|duration|runtime|film|movie|clip|vid)([^a-z]|$)""", RegexOption.IGNORE_CASE)
    private val SAYS_PICTURE = Regex("""(^|[^a-z])(image|images|photo|photos|picture|pic|img)([^a-z]|$)""", RegexOption.IGNORE_CASE)
    private val VIDEO_PATH = Regex("""/(v|video|videos|watch|embed|clip|clips|movie|movies|vid)/""", RegexOption.IGNORE_CASE)
    private val PICTURE_PATH = Regex("""/(i|image|images|img|photo|photos|picture|pictures|pic)/""", RegexOption.IGNORE_CASE)
    private val ALBUM_PATH = Regex("""/(a|album|albums|gallery|galleries|folder|folders|collection|collections|set|sets|s|d)/[^/]""", RegexOption.IGNORE_CASE)
    private val FURNITURE = Regex("""(^|[^a-z])(logo|icon|avatar|badge|sprite|banner|ads?|sponsor)([^a-z]|$)""", RegexOption.IGNORE_CASE)
    private val QUOTED = Regex("""https?:\\?/\\?/[^\s"'<>]+?\.(?:$VIDEO_EXT)(?:\?[^\s"'<>]*)?(?=[\s"'<>\\]|$)""", RegexOption.IGNORE_CASE)
    private val VOID = setOf("area", "base", "br", "col", "embed", "hr", "img", "input", "link", "meta", "source", "track", "wbr")
    private val QUIET = Regex("""<(script|style|noscript|template)\b[^>]*>.*?</\1\s*>|<!--.*?-->""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val TOKEN = Regex("""<(/?)([a-zA-Z][\w:-]*)((?:[^>"']|"[^"]*"|'[^']*')*)>""")
    private val ATTR = Regex("""([\w:-]+)\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s"'>]+))|([\w:-]+)""")
    private val MARKS = setOf("class", "id", "title", "alt", "aria-label", "data-type", "data-kind", "data-mime", "type", "data-name")

    private class Node(val tag: String, val attrs: Map<String, String>, val parent: Node?) {
        val kids = mutableListOf<Node>()
        val text = mutableListOf<String>()
        fun walk(): Sequence<Node> = sequence { yield(this@Node); kids.forEach { yieldAll(it.walk()) } }
        fun inside(box: Node): Boolean { var m: Node? = this; while (m != null) { if (m === box) return true; m = m.parent }; return false }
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
    private fun host(u: String) = u.toHttpUrlOrNull()?.host?.lowercase()?.removePrefix("www.")
    private fun path(u: String) = u.toHttpUrlOrNull()?.encodedPath.orEmpty()

    private fun picture(a: Map<String, String>, base: String): String? {
        val srcset = a["data-srcset"] ?: a["srcset"]
        val best = srcset?.split(Regex(""",\s+"""))?.mapNotNull { it.trim().split(Regex("\\s+")).firstOrNull()?.takeIf { s -> s.isNotEmpty() } }?.lastOrNull()
        val raw = best ?: a["data-src"]?.takeIf { it.isNotEmpty() } ?: a["data-original"]?.takeIf { it.isNotEmpty() } ?: a["src"]
        if (raw.isNullOrBlank() || raw.startsWith("data:") || raw.startsWith("blob:")) return null
        return resolve(base, raw)
    }

    private fun words(n: Node) = n.walk().flatMap { it.text.asSequence() }.joinToString(" ")
    private fun marks(n: Node) = n.walk().flatMap { m -> m.attrs.entries.asSequence().filter { (k, v) -> k in MARKS || (k.startsWith("data-") && v.length < 80) }.map { it.value } }.joinToString(" ")

    /** A running time such as 4:21 or 1:02:33, and not the time of day beside a date. */
    private fun runtime(words: String) = RUNTIME.findAll(words).any { m -> !DATE.containsMatchIn(words.substring(maxOf(0, m.range.first - 14), minOf(words.length, m.range.last + 15))) }

    /**
     * The tiles of an album page, in page order. Empty when the page isn't an album: fewer than two tiles, or a page
     * that neither has an album's address nor names the files its tiles hold (a news page's video links aren't an album).
     */
    fun entries(page: String, html: String): List<Entry> {
        val root = tree(html)
        val base = root.walk().firstOrNull { it.tag == "base" && !it.attrs["href"].isNullOrBlank() }?.let { resolve(page, it.attrs["href"]!!) } ?: page
        val here = path(page).trimEnd('/')
        val links = mutableListOf<Pair<Node, String>>()
        for (n in root.walk()) {
            if (n.tag != "a") continue
            val u = n.attrs["href"]?.takeIf { it.isNotBlank() }?.let { resolve(base, it) }?.substringBefore('#') ?: continue
            if (!u.startsWith("http") || host(u) != host(page)) continue
            val p = path(u)
            if (p.trimEnd('/').let { it.isEmpty() || it == here }) continue
            if (!VIDEO_FILE.containsMatchIn(p)) {
                // A tile shows a preview; a logo or a badge isn't one.
                val real = n.walk().filter { it.tag == "img" }.filterNot { m -> FURNITURE.containsMatchIn(listOf(m.attrs["class"], m.attrs["id"], m.attrs["alt"], m.attrs["src"]?.substringAfterLast('/')).joinToString(" ") { it.orEmpty() }) }
                if (real.none()) continue
            }
            links += n to u
        }
        if (links.map { it.second }.toSet().size < 2) return emptyList()

        fun owner(n: Node, href: String): Node {
            var mine = n
            var up = n.parent
            while (up != null && up !== root) {
                val box = up
                if (links.any { (m, v) -> m !== n && v != href && m.inside(box) }) break
                mine = box
                up = box.parent
            }
            return mine
        }

        val out = LinkedHashMap<String, Entry>()
        for ((n, u) in links) {
            val box = owner(n, u)
            val words = words(box)
            val marks = marks(box)
            val stills = box.walk().filter { it.tag == "img" }.mapNotNull { picture(it.attrs, base) }.distinct().toList()
            val named = box.walk().flatMap { it.text.asSequence() }.firstOrNull { it.length < 200 && (VIDEO_FILE.containsMatchIn(it) || PICTURE_FILE.containsMatchIn(it)) }
            val name = (named ?: n.attrs["title"]).orEmpty().trim().ifEmpty { null }
            val p = path(u)
            val file = u.takeIf { VIDEO_FILE.containsMatchIn(p) }
            val kind = when {
                file != null || (name != null && VIDEO_FILE.containsMatchIn(name)) || VIDEO_PATH.containsMatchIn(p) || runtime(words) || SAYS_VIDEO.containsMatchIn(marks) -> "video"
                (name != null && PICTURE_FILE.containsMatchIn(name)) || PICTURE_PATH.containsMatchIn(p) || SAYS_PICTURE.containsMatchIn(marks) -> "image"
                else -> "other"
            }
            val e = out[u]
            out[u] = if (e == null) Entry(u, kind, name, stills.firstOrNull(), stills.toSet(), file)
            else e.copy(kind = if (kind == "video") kind else e.kind, stills = e.stills + stills)
        }
        val tiles = out.values.toList()
        val named = tiles.count { it.file != null || it.name?.let { n -> VIDEO_FILE.containsMatchIn(n) || PICTURE_FILE.containsMatchIn(n) } == true }
        return if (!ALBUM_PATH.containsMatchIn(path(page)) && named * 2 < tiles.size) emptyList() else tiles
    }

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

    /** The tile's own name when it names a video file, else the file's. */
    fun fileName(e: Entry, file: String, i: Int): String {
        if (e.name != null && VIDEO_FILE.containsMatchIn(e.name)) return e.name
        val tail = java.net.URLDecoder.decode(path(file).substringAfterLast('/'), "UTF-8")
        return if (VIDEO_FILE.containsMatchIn(tail)) tail else "${(e.name ?: "$i").take(80)}.mp4"
    }
}
