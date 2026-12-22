package com.antharmaya.siphon.engine.sites

import com.antharmaya.siphon.model.LinkLooks
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * What an ordinary page holds: the pictures it shows, at their largest, and the files it links to.
 * Page furniture (logos, avatars, buttons) is left out, and so is a sharing card made only for
 * previews: a card isn't what someone came for.
 */
object PageContents {
    class Found(val pictures: List<String>, val files: List<Pair<String, String>>)

    private const val MOST = 300
    private val TAG = Regex("""<(img|source|a|video|audio|base)\b([^>]*)>|</(a|picture|video|audio)\s*>""", RegexOption.IGNORE_CASE)
    private val ATTR = Regex("""([\w:-]+)\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s"'>]+))""")
    private val QUIET = Regex("""<(script|style|noscript|template)\b[^>]*>.*?</\1\s*>|<!--.*?-->""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val WORDS = Regex("""<[^>]*>""")
    private val FURNITURE = Regex("""(^|[^a-z])(sprite|logo|icons?|favicon|avatar|badge|pixel|spacer|blank|emoji|button|loading|placeholder|captcha|tracking|gravatar)([^a-z]|$)""", RegexOption.IGNORE_CASE)
    private val FILES = setOf(
        "zip", "rar", "7z", "tar", "gz", "tgz", "xz", "bz2", "zst", "pdf", "epub", "mobi", "azw3", "djvu", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "odt", "ods", "odp", "csv", "apk", "iso", "img", "dmg", "exe", "msi",
        "deb", "rpm", "appimage", "torrent", "mp3", "m4a", "flac", "wav", "ogg", "opus", "aac", "mp4", "webm", "mkv", "mov", "m4v", "avi", "srt", "vtt", "ttf", "otf", "woff2", "psd", "svgz", "stl", "gpx", "kml",
    )
    /** What sites add to a name for a smaller copy: "-300x200", "_thumb", "@2x". */
    private val SMALLER = Regex("""([-_]\d{2,4}x\d{2,4}|[-_](thumb|thumbnail|small|medium|large|scaled|preview)|@\dx)(?=\.\w+$|$)""", RegexOption.IGNORE_CASE)

    /** A size asked for in the address itself: "?w=150&h=150". */
    private val TINY = Regex("""[?&](w|h|width|height)=1?\d?\d(&|$)""")

    private fun attrs(s: String) = ATTR.findAll(s).associate { m -> m.groupValues[1].lowercase() to LinkLooks.unescapeHtml(m.groupValues.drop(2).firstOrNull { it.isNotEmpty() }.orEmpty()) }

    /** The largest of a srcset: by width, or by density. */
    internal fun largest(srcset: String): String? = srcset.split(Regex(""",\s+|,(?=https?:)""")).mapNotNull { c ->
        val w = c.trim().split(Regex("\\s+"))
        w[0].takeIf { it.isNotEmpty() }?.let { it to (w.getOrNull(1)?.dropLast(1)?.toDoubleOrNull() ?: 1.0) }
    }.maxByOrNull { it.second }?.first

    private fun path(u: String) = u.substringBefore('?').substringBefore('#')
    private fun last(u: String) = path(u).trimEnd('/').substringAfterLast('/')
    private fun same(u: String) = path(u).substringAfter("://").replace(SMALLER, "").lowercase()

    /** [declared]: the pictures the page names for previews; kept only when the page really shows them. */
    fun read(pageUrl: String, html: String, declared: List<String> = emptyList()): Found {
        val body = html.replace(QUIET, " ")
        var base = pageUrl.toHttpUrlOrNull() ?: return Found(emptyList(), emptyList())
        fun at(s: String?): String? = s?.trim()?.takeIf { it.isNotEmpty() && !it.startsWith("data:") && !it.startsWith("blob:") }?.let { base.resolve(it) }?.toString()
        val pictures = LinkedHashMap<String, String>()
        val files = LinkedHashMap<String, String>()
        fun picture(u: String) { val k = same(u); val old = pictures[k]; if (old == null || path(old).contains(SMALLER) && !path(u).contains(SMALLER)) pictures[k] = u }
        var link: String? = null // the address of the <a> we are inside of
        var offered: String? = null // the best <source> of the <picture> we are inside of
        var medium = false
        TAG.findAll(body).forEach { m ->
            when (m.groupValues[3].lowercase()) { "a" -> { link = null; return@forEach }; "picture" -> { offered = null; return@forEach }; "video", "audio" -> { medium = false; return@forEach } }
            val a = attrs(m.groupValues[2])
            when (m.groupValues[1].lowercase()) {
                "base" -> a["href"]?.let { h -> base.resolve(h)?.let { base = it } }
                "video", "audio" -> { medium = true; at(a["src"])?.let { files.putIfAbsent(it, last(it)) } }
                "source" -> if (medium) at(a["src"])?.takeIf { !path(it).endsWith(".m3u8") }?.let { files.putIfAbsent(it, last(it)) } else (a["srcset"] ?: a["data-srcset"])?.let { s -> at(largest(s))?.takeIf { offered == null && !it.contains(".avif") }?.let { offered = it } }
                "a" -> {
                    link = null
                    val raw = a["href"].orEmpty().trim()
                    val end = m.range.last + 1
                    val words by lazy { LinkLooks.unescapeHtml(body.substring(end, minOf(body.length, end + 600)).substringBefore("</a", "").replace(WORDS, " ")).replace(Regex("\\s+"), " ").trim() }
                    if (raw.startsWith("magnet:?", true)) { files.putIfAbsent(raw, Magnets.name(raw) ?: words.ifEmpty { "Torrent" }); return@forEach }
                    val u = at(raw)?.takeIf { it.startsWith("http") } ?: return@forEach
                    val e = Names.ext(last(u))
                    if (e in FILES) files.putIfAbsent(u.substringBefore('#'), java.net.URLDecoder.decode(last(u).replace("+", "%2B").replace(Regex("%(?![0-9a-fA-F]{2})"), "%25"), "UTF-8")) else if (Names.picture(last(u)) && !u.contains("/wiki/")) { link = u }
                }
                "img" -> {
                    val small = listOf("width", "height").any { k -> a[k]?.removeSuffix("px")?.toIntOrNull()?.let { it in 0..149 } == true }
                    val shown = listOf(a["data-srcset"], a["srcset"]).firstNotNullOfOrNull { s -> s?.takeIf { it.isNotBlank() }?.let(::largest) } ?: a["data-original"] ?: a["data-full"] ?: a["data-src"] ?: a["data-lazy-src"] ?: a["src"]
                    val u = link ?: offered?.takeIf { a["srcset"] == null } ?: at(shown) ?: return@forEach
                    val shape = Names.ext(last(u))
                    if (link == null && TINY.containsMatchIn(u)) return@forEach
                    // A small picture that opens a large one still counts: the large one is taken.
                    if ((small && link == null) || shape in setOf("svg", "ico") || !u.startsWith("http")) return@forEach
                    if (link == null && (FURNITURE.containsMatchIn(last(u)) || FURNITURE.containsMatchIn(a["class"].orEmpty() + " " + a["id"].orEmpty()))) return@forEach
                    picture(u)
                }
            }
        }
        // A picture named for previews counts when the page's own code shows the same file.
        declared.filter { d -> last(d).substringBeforeLast('.').let { it.length >= 8 && body.contains(it) } && !Regex("""opengraph|social-?preview|/og[/-]|og-image""", RegexOption.IGNORE_CASE).containsMatchIn(d) }
            .asReversed().forEach { d -> if (same(d) !in pictures) { val rest = LinkedHashMap(pictures); pictures.clear(); pictures[same(d)] = d; pictures.putAll(rest) } }
        return Found(pictures.values.take(MOST), files.map { it.key to it.value }.take(MOST))
    }
}

/** Magnet links, read without an engine. */
object Magnets {
    private val HASH = Regex("""xt=urn:(btih|btmh):([A-Za-z0-9]+)""", RegexOption.IGNORE_CASE)
    fun isOne(s: String) = s.startsWith("magnet:?", ignoreCase = true) && HASH.containsMatchIn(s)
    fun name(s: String): String? = Regex("""[?&]dn=([^&]+)""").find(s)?.groupValues?.get(1)?.let { runCatching { java.net.URLDecoder.decode(it, "UTF-8") }.getOrNull() }?.trim()?.takeIf { it.isNotEmpty() }
    /** One name per torrent, for what's kept about it on the phone. */
    fun id(s: String): String? = HASH.find(s)?.groupValues?.get(2)?.lowercase()
}
