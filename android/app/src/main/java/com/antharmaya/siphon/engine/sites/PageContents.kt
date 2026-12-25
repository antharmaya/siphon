package com.antharmaya.siphon.engine.sites

import com.antharmaya.siphon.model.LinkLooks
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * What an ordinary page holds: the pictures it shows, at their largest, and the files it links to.
 * Page furniture (logos, avatars, buttons) is left out, and so is a sharing card made only for
 * previews: a card isn't what someone came for.
 */
object PageContents {
    /** [others]: pictures that open some other page, such as "more from this artist". On a page of nothing but those, they are its [pictures]. */
    class Found(val pictures: List<String>, val files: List<Pair<String, String>>, val others: List<String> = emptyList())

    /** What a post's own pictures look like, where the site shows others beside them that nothing else tells apart. */
    private val OWN = listOf(
        Triple(Regex("""(^|\.)behance\.net$"""), Regex("""^/gallery/"""), Regex("""/project_modules/""")),
        Triple(Regex("""(^|\.)artstation\.com$"""), Regex("""^/artwork/"""), Regex("""/assets/images/images/.*/(medium|large|4k|8k)/""")),
    )

    private val POST = Regex("""/(p|post|posts|photo|photos|pin|artwork|art|gallery|shots|status|comments|album|a|image|view|illust|artworks)/[^/]+|/\d{5,}(/|$)""")
    /** Whether an address is one post, by the way sites write them. */
    fun isPost(url: String) = POST.containsMatchIn(url.toHttpUrlOrNull()?.encodedPath.orEmpty())

    private const val MOST = 300
    private val TAG = Regex("""<(img|source|a|video|audio|base|article|header|nav|footer)\b([^>]*)>|</(a|picture|video|audio|article|header|nav|footer)\s*>""", RegexOption.IGNORE_CASE)
    /** The page's frame, not its matter: what stands in these is a logo, an icon or a button's picture. A header counts only outside an article, whose own header may hold its picture. Forms are left alone: some sites put a whole page in one. */
    private val FRAME = setOf("header", "nav", "footer")
    /** Where a link leads to sign in: its picture is the button's, a sign-in service's logo. */
    private val SIGN_IN = Regex("""(^|[/?&=._-])(login|log-in|signin|sign-in|sign_in|signup|sign-up|auth|oauth2?|sso|accounts?|ServiceLogin)([/?&=._-]|$)""", RegexOption.IGNORE_CASE)
    /** Meta and link tags name pictures for previews and icons; they are not the page showing them. */
    private val HEAD_TAGS = Regex("""<(meta|link)\b[^>]*>""", RegexOption.IGNORE_CASE)
    private val ATTR = Regex("""([\w:-]+)\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s"'>]+))""")
    private val QUIET = Regex("""<(script|style|noscript|template)\b[^>]*>.*?</\1\s*>|<!--.*?-->""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val WORDS = Regex("""<[^>]*>""")
    private val FURNITURE = Regex("""(^|[^a-z])(sprite|logo|icons?|favicon|avatar|badge|pixel|spacer|blank|emoji|button|loading|placeholder|captcha|tracking|gravatar|back-to-top|to-top|cart)([^a-z]|$)""", RegexOption.IGNORE_CASE)
    /** A picture whose words say only what it does when touched is a control, not part of the page. */
    private val CONTROL = Regex("""^\s*(back to top|to top|top|menu|cart|basket|search|close|share|home|logo|next|previous|prev|play|pause|more)\s*$""", RegexOption.IGNORE_CASE)
    private val FILES = setOf(
        "zip", "rar", "7z", "tar", "gz", "tgz", "xz", "bz2", "zst", "pdf", "epub", "mobi", "azw3", "djvu", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "odt", "ods", "odp", "csv", "apk", "iso", "img", "dmg", "exe", "msi",
        "deb", "rpm", "appimage", "torrent", "mp3", "m4a", "flac", "wav", "ogg", "opus", "aac", "mp4", "webm", "mkv", "mov", "m4v", "avi", "srt", "vtt", "ttf", "otf", "woff2", "psd", "svgz", "stl", "gpx", "kml",
    )
    /** What sites add to a name for a smaller copy: "-300x200", "_thumb", "@2x". */
    private val SMALLER = Regex("""([-_]\d{2,4}x\d{2,4}|[-_](thumb|thumbnail|small|medium|large|scaled|preview)|@\dx)(?=\.\w+$|$)""", RegexOption.IGNORE_CASE)

    /** A size asked for in the address itself: "?w=150&h=150". */
    private val TINY = Regex("""[?&](w|h|width|height)=1?\d?\d(&|$)""")

    private fun attrs(s: String) = ATTR.findAll(s).associate { m -> m.groupValues[1].lowercase() to LinkLooks.unescapeHtml(m.groupValues.drop(2).firstOrNull { it.isNotEmpty() }.orEmpty()) }

    private val PIN = Regex("""^(?:[\w-]+\.)*pinterest\.[\w.]+/pin/""")
    private val CARD = Regex("""<meta\b[^>]*\bog:image"[^>]*>""", RegexOption.IGNORE_CASE)
    /** Papers every page of a site links to. */
    private val LEGAL = Regex("""terms|privacy|polic(y|ies)|eula|cookie|imprint|impressum""", RegexOption.IGNORE_CASE)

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
        val away = HashSet<String>()
        val here = base.encodedPath.trimEnd('/')
        fun picture(u: String) { val k = same(u); val old = pictures[k]; if (old == null || path(old).contains(SMALLER) && !path(u).contains(SMALLER)) pictures[k] = u }
        var link: String? = null // the picture the <a> we are inside of opens
        var leaves = false // that <a> goes to some other page
        var offered: String? = null // the best <source> of the <picture> we are inside of
        var medium = false
        var article = 0 // which <article> we are in, counted from 1
        var depth = 0
        var frame = 0 // how deep inside the page's frame (its header, its menu, its footer) we are
        val headers = ArrayDeque<Boolean>() // for each open header: whether it is the page's own
        var signIn = false // the <a> we are inside of leads to signing in
        val within = HashMap<String, Int>()
        TAG.findAll(body).forEach { m ->
            when (m.groupValues[3].lowercase()) { "a" -> { link = null; leaves = false; signIn = false; return@forEach }; in FRAME -> { if (m.groupValues[3].lowercase() != "header" || headers.removeLastOrNull() == true) frame = maxOf(0, frame - 1); return@forEach }; "picture" -> { offered = null; return@forEach }; "video", "audio" -> { medium = false; return@forEach }; "article" -> { depth = maxOf(0, depth - 1); return@forEach } }
            val a = attrs(m.groupValues[2])
            when (m.groupValues[1].lowercase()) {
                "article" -> { if (depth == 0) article++; depth++ }
                in FRAME -> if (m.groupValues[1].lowercase() != "header") frame++ else (depth == 0).let { mine -> headers.addLast(mine); if (mine) frame++ }
                "base" -> a["href"]?.let { h -> base.resolve(h)?.let { base = it } }
                "video", "audio" -> { medium = true; at(a["src"])?.let { files.putIfAbsent(it, last(it)) } }
                "source" -> if (medium) at(a["src"])?.takeIf { !path(it).endsWith(".m3u8") }?.let { files.putIfAbsent(it, last(it)) } else (a["srcset"] ?: a["data-srcset"])?.let { s -> at(largest(s))?.takeIf { offered == null && !it.contains(".avif") }?.let { offered = it } }
                "a" -> {
                    link = null
                    leaves = false
                    val raw = a["href"].orEmpty().trim()
                    signIn = SIGN_IN.containsMatchIn(raw.substringAfter("://").substringAfter('/', ""))
                    val end = m.range.last + 1
                    val words by lazy { LinkLooks.unescapeHtml(body.substring(end, minOf(body.length, end + 600)).substringBefore("</a", "").replace(WORDS, " ")).replace(Regex("\\s+"), " ").trim() }
                    if (raw.startsWith("magnet:?", true)) { files.putIfAbsent(raw, Magnets.name(raw) ?: words.ifEmpty { "Torrent" }); return@forEach }
                    val u = at(raw)?.takeIf { it.startsWith("http") } ?: return@forEach
                    val e = Names.ext(last(u))
                    if (e in FILES && e == "pdf" && LEGAL.containsMatchIn(last(u))) Unit else if (e in FILES) files.putIfAbsent(u.substringBefore('#'), java.net.URLDecoder.decode(last(u).replace("+", "%2B").replace(Regex("%(?![0-9a-fA-F]{2})"), "%25"), "UTF-8")) else if (Names.picture(last(u)) && !u.contains("/wiki/")) { link = u } else leaves = u.toHttpUrlOrNull()?.let { it.host != base.host || here.isEmpty() || !(it.encodedPath + "/").startsWith("$here/") } == true
                }
                "img" -> {
                    val small = listOf("width", "height").any { k -> a[k]?.removeSuffix("px")?.toIntOrNull()?.let { it in 0..149 } == true }
                    val shown = listOf(a["data-srcset"], a["srcset"]).firstNotNullOfOrNull { s -> s?.takeIf { it.isNotBlank() }?.let(::largest) } ?: a["data-original"] ?: a["data-full"] ?: a["data-src"] ?: a["data-lazy-src"] ?: a["src"]
                    // The browser that showed the page wrote down how large each picture really is.
                    val real = a["data-siphon"]?.split('x')?.mapNotNull { it.toIntOrNull() }?.takeIf { it.size == 2 }
                    if (link == null && real != null && (real.max() < 240 || real.min() < 100)) return@forEach
                    // As large as the page drew it: a large file drawn icon-sized, or as a thin strip, is a logo or an icon.
                    val box = a["data-siphon-box"]?.split('x')?.mapNotNull { it.toIntOrNull() }?.takeIf { it.size == 2 && it.min() > 0 }
                    if (link == null && box != null && (box.max() < 72 || box.min() < 40)) return@forEach
                    if (frame > 0 || signIn) return@forEach
                    val u = link ?: offered?.takeIf { a["srcset"] == null } ?: at(shown) ?: return@forEach
                    val shape = Names.ext(last(u))
                    if (link == null && TINY.containsMatchIn(u)) return@forEach
                    // A small picture that opens a large one still counts: the large one is taken.
                    if ((small && link == null) || shape in setOf("svg", "ico") || !u.startsWith("http")) return@forEach
                    if (link == null && (FURNITURE.containsMatchIn(last(u)) || FURNITURE.containsMatchIn(a["class"].orEmpty() + " " + a["id"].orEmpty()))) return@forEach
                    // Its words are a control's, or only the site's own name: the site's name drawn as a picture is its logo.
                    val alt = a["alt"].orEmpty()
                    if (link == null && (CONTROL.matches(alt) || alt.filter(Char::isLetterOrDigit).lowercase().let { n -> n.length >= 4 && base.host.split('.').any { it == n } })) return@forEach
                    picture(u)
                    within.putIfAbsent(same(u), if (depth > 0) article else 0)
                    if (leaves) away += same(u) else away -= same(u)
                }
            }
        }
        // A picture named for previews counts when the page's own code shows the same file.
        val drawn = body.replace(HEAD_TAGS, " ")
        declared.filter { d -> last(d).substringBeforeLast('.').let { it.length >= 8 && drawn.contains(it) } && !Regex("""opengraph|social-?preview|/og[/-]|og-image""", RegexOption.IGNORE_CASE).containsMatchIn(d) }
            .asReversed().forEach { d -> if (same(d) !in pictures) { val rest = LinkedHashMap(pictures); pictures.clear(); pictures[same(d)] = d; pictures.putAll(rest) } }
        val held = files.map { it.key to it.value }.take(MOST)
        val own = OWN.firstOrNull { it.first.containsMatchIn(base.host) && it.second.containsMatchIn(base.encodedPath) }?.let { o -> pictures.values.filter { o.third.containsMatchIn(it) } }.orEmpty()
        if (own.isNotEmpty()) return Found(own.take(MOST), held, (pictures.values - own.toSet()).take(MOST))
        // A pin stands among other pins with nothing to tell them apart; its card shows which one it is.
        if (PIN.containsMatchIn(base.host + base.encodedPath)) CARD.find(html)?.let { attrs(it.value)["content"] }?.let { card -> pictures.values.filter { last(it) == last(card) } }?.takeIf { it.isNotEmpty() }?.let { pin -> return Found(pin, held, (pictures.values - pin.toSet()).take(MOST)) }
        val (others, main) = pictures.entries.partition { it.key in away }
        // Below a post come other posts, each an article of its own: the first with pictures is this one.
        val first = main.mapNotNull { within[it.key]?.takeIf { n -> n > 0 } }.distinct().takeIf { it.size > 1 && isPost(pageUrl) }?.min()
        if (first != null) return main.partition { within[it.key] == first }.let { (own, below) -> Found(own.map { it.value }.take(MOST), held, (below + others).map { it.value }.take(MOST)) }
        // Pictures that all lead elsewhere are the page's own only when there are several: one alone is a way out (a sign-in, an ad).
        return if (main.isEmpty()) Found(others.takeIf { it.size > 1 }.orEmpty().map { it.value }.take(MOST), held) else Found(main.map { it.value }.take(MOST), held, others.map { it.value }.take(MOST))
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
