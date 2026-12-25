package com.antharmaya.siphon.engine.page

import com.antharmaya.siphon.model.SiphonFormatters
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/**
 * A kept page as Siphon reads it: the writing, what the page says about itself, and the title people would call it by.
 * [html] is the article's own markup, cleaned so nothing in it runs; [markdown] is filled only when Text was asked for.
 */
data class Article(
    val url: String,
    val title: String,
    val host: String,
    val byline: String = "",
    val published: String = "",
    val lang: String = "",
    val dir: String = "",
    val html: String,
    val text: String,
    val markdown: String = "",
) {
    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        /**
         * What keep.js said about a page at [url], or null when it said nothing that can be kept. A page with no
         * article in it (fewer than [Readable.enough] words) is kept as the words that stand on it.
         */
        fun of(said: String?, url: String): Article? {
            val o = runCatching { json.parseToJsonElement(said ?: return null).jsonObject }.getOrNull() ?: return null
            fun s(k: String) = runCatching { o[k]?.jsonPrimitive?.content }.getOrNull().orEmpty().trim()
            val at = s("at").takeIf { it.startsWith("http") } ?: url
            val host = SiphonFormatters.host(at)
            var html = s("html")
            var text = s("text")
            val visible = s("visible")
            if (!Readable.enough(text) && Readable.words(visible) > Readable.words(text)) {
                html = Readable.plainLayout(visible)
                text = Readable.tidy(visible)
            }
            if (text.isBlank()) return null
            val heading = s("heading").ifEmpty { Readable.firstLine(text) }
            val title = Readable.title(s("title").ifEmpty { s("ogTitle") }, s("pageTitle"), s("site"), host, heading)
            return Article(at, title, host, s("byline"), s("published"), s("lang"), s("dir"), Readable.sanitize(html), text, s("markdown"))
        }

        /** Read back from what [Readable.draft] wrote. */
        fun fromDraft(o: JsonObject): Article? = runCatching {
            fun s(k: String) = o[k]?.jsonPrimitive?.content.orEmpty()
            Article(s("url"), s("title"), s("host"), s("byline"), s("published"), s("lang"), s("dir"), s("html"), s("text"), s("markdown")).takeIf { it.text.isNotBlank() }
        }.getOrNull()
    }
}

/** The readable copy of a kept page, and the rules for naming it. Plain Kotlin, so all of it is tested on the laptop. */
object Readable {
    /** Below this many words a page's article is not what the person came for: a sign-in box, a cookie notice. */
    const val ENOUGH = 40

    /** A picture larger than this keeps its link instead of going inside the copy; and the whole copy holds at most [ALL]. */
    const val ONE = 2L * 1024 * 1024
    const val ALL = 20L * 1024 * 1024

    /** Names a page title holds before it is cut at a word. */
    private const val NAME = 90

    private val SPACE = Regex("""\s+""")
    private val INVISIBLE = Regex("""[\p{Cf}]""")
    private val LETTERS = Regex("""[^\p{L}\p{N}]+""")

    /** Words that every title may have; sharing only these says nothing. */
    private val SMALL = setOf("the", "and", "for", "with", "from", "your", "you", "our", "this", "that", "are", "how", "what", "who", "why")

    fun words(s: String): Int = s.trim().split(SPACE).count { it.isNotEmpty() }

    /** Writing without spaces between words (Chinese, Japanese, Thai) counts by letters: about five make a word. */
    fun enough(text: String): Boolean = words(text) >= ENOUGH || text.count { !it.isWhitespace() } >= ENOUGH * 5

    fun firstLine(text: String): String = text.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }.orEmpty().take(120)

    /** One space between words, at most one empty line between blocks. */
    fun tidy(s: String): String = s.replace("\r", "").lines().joinToString("\n") { it.replace(Regex("""[ \t\u00a0]+"""), " ").trim() }.replace(Regex("""\n{3,}"""), "\n\n").trim()

    private fun bare(s: String) = INVISIBLE.replace(s, "").trim()
    private fun key(s: String) = LETTERS.replace(bare(s), "").lowercase(Locale.ROOT)
    private fun wordSet(s: String) = LETTERS.split(bare(s).lowercase(Locale.ROOT)).filter { it.length > 2 && it !in SMALL }.toSet()

    /** "news.example.co.uk" → "example": the name a place goes by, without what every address has. */
    fun mainLabel(host: String): String {
        val parts = host.lowercase(Locale.ROOT).removePrefix("www.").split('.').filter { it.isNotEmpty() }
        return when {
            parts.size >= 3 && parts.last().length == 2 && parts[parts.size - 2].length <= 3 -> parts[parts.size - 3]
            parts.size >= 2 -> parts[parts.size - 2]
            else -> parts.firstOrNull().orEmpty()
        }
    }

    /** A heading that can name a page: more than a turn's "You" or a lone word. */
    private fun names(heading: String) = wordSet(heading).isNotEmpty() && (words(heading) >= 2 || bare(heading).length >= 12)

    /**
     * The title a kept page goes by. Some pages are titled only with their site's own name, everywhere. Such a title
     * (it is the site's name, or the address's main name, or it shares no word with the writing's first heading) gives
     * way to that heading.
     */
    fun title(said: String, pageTitle: String, site: String, host: String, heading: String): String {
        val places = host.lowercase(Locale.ROOT).split('.').filter { it.length > 2 && it != "www" && it != "com" }.toSet() + wordSet(site)
        fun named(t: String) = key(t).let { k -> k.isEmpty() || k == key(site) || k == key(mainLabel(host)) }
        // "Link rot - Wikipedia", "A chat | Shared Bot Conversation", "Bot - direct access to Big AI": the parts that name the place go.
        fun own(t: String): String {
            val parts = bare(t).split(SEPARATOR)
            if (parts.size < 2) return if (named(t)) "" else bare(t)
            val kept = parts.filterNot { p -> named(p) || wordSet(p).any { it in places } }
            return if (kept.size == parts.size) bare(t) else kept.joinToString(" - ")
        }
        val first = own(said).ifEmpty { own(pageTitle) }
        if (first.isNotEmpty()) return first.replace(SPACE, " ")
        if (names(heading)) return bare(heading).replace(SPACE, " ")
        return bare(said).ifEmpty { bare(pageTitle) }.ifEmpty { host }
    }

    private val SEPARATOR = Regex("""\s+[|\-–—·]\s+""")

    /** "Title.pdf", cut near [NAME] letters at a word. Nothing to call it by: the time it was kept. */
    fun fileName(title: String, ending: String, now: Long = System.currentTimeMillis()): String {
        val one = SiphonFormatters.sanitizeFilename(title.replace(SPACE, " ")).trim('.', ' ')
        val cut = if (one.length <= NAME) one else one.take(NAME).let { r -> r.lastIndexOf(' ').takeIf { it >= NAME / 2 }?.let { r.take(it) } ?: r }.trimEnd(' ', ',', ';', ':', '-', '.', '|')
        return cut.ifBlank { "Page " + DateTimeFormatter.ofPattern("yyyy-MM-dd HH.mm", Locale.ROOT).format(Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault())) } + "." + ending
    }

    fun escape(s: String): String = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    fun unescape(s: String): String = s.replace("&quot;", "\"").replace("&#39;", "'").replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")

    /** What stands on a page, when it has no article: each paragraph as it was, nothing else. */
    fun plainLayout(visible: String): String = tidy(visible).split(Regex("""\n\s*\n|\n""")).map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n") { "<p>${escape(it)}</p>" }

    private val RUNS = listOf(
        Regex("""<(script|style|iframe|frame|object|embed|applet|noscript|template)\b[^>]*>[\s\S]*?</\1\s*>""", RegexOption.IGNORE_CASE),
        Regex("""<(script|style|iframe|frame|object|embed|applet|link|meta|base)\b[^>]*/?>""", RegexOption.IGNORE_CASE),
    )
    private val HANDLER = Regex("""\s+on[a-z]+\s*=\s*("[^"]*"|'[^']*'|[^\s>]+)""", RegexOption.IGNORE_CASE)
    private val SCRIPT_LINK = Regex("""\s+(href|src)\s*=\s*("\s*(?:javascript|vbscript|data:text)[^"]*"|'\s*(?:javascript|vbscript|data:text)[^']*')""", RegexOption.IGNORE_CASE)

    /** The page already cleaned it; this is the second lock. Nothing that runs, no handler, no script link. */
    fun sanitize(html: String): String {
        var out = html
        RUNS.forEach { out = it.replace(out, "") }
        return SCRIPT_LINK.replace(HANDLER.replace(out, ""), "")
    }

    private val IMG = Regex("""<img\b[^>]*>""", RegexOption.IGNORE_CASE)
    private val SRC = Regex("""\ssrc="([^"]*)"""")

    /** The pictures' addresses, in order, once each. */
    fun pictures(html: String): List<String> = IMG.findAll(html).mapNotNull { SRC.find(it.value)?.groupValues?.get(1)?.let(::unescape) }.filter { it.startsWith("http") }.distinct().toList()

    /** A picture fetched for the copy: its type and bytes. */
    class Got(val type: String, val bytes: ByteArray)

    /**
     * Puts each picture inside the copy, as long as it is at most [ONE] and all of them together at most [ALL]; the
     * rest keep their links. [fetch] gets at most `limit` bytes, or null when the picture didn't come or is larger.
     * The original address stays in `data-from`, for the Markdown made from the copy later.
     */
    fun inline(html: String, fetch: (url: String, limit: Long) -> Got?, cancelled: () -> Boolean = { false }): String {
        var left = ALL
        val inside = HashMap<String, String>()
        for (u in pictures(html)) {
            if (cancelled() || left <= 0) break
            val got = runCatching { fetch(u, minOf(ONE, left)) }.getOrNull() ?: continue
            if (got.bytes.isEmpty() || got.bytes.size > minOf(ONE, left)) continue
            left -= got.bytes.size
            inside[u] = "data:${got.type};base64," + java.util.Base64.getEncoder().encodeToString(got.bytes)
        }
        if (inside.isEmpty()) return html
        return IMG.replace(html) { m ->
            val src = SRC.find(m.value) ?: return@replace m.value
            val data = inside[unescape(src.groupValues[1])] ?: return@replace m.value
            m.value.replaceRange(src.range, " src=\"$data\" data-from=\"${src.groupValues[1]}\"")
        }
    }

    /** The day it was kept, as the person's language writes a date. */
    fun day(at: Long, locale: Locale): String = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale).format(Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()))

    /** Siphon's reader: the phone's own fonts, a line short enough to follow, light or dark as the phone is, paper when printed. */
    val CSS = """
        :root{color-scheme:light dark;--bg:#fff;--ink:#1b1d21;--muted:#5f6672;--line:#e3e6ea;--link:#1a5fb4;--code:#f3f4f6}
        @media (prefers-color-scheme:dark){:root{--bg:#000;--ink:#f1f3f5;--muted:#9ba7b9;--line:#262d3b;--link:#6cc5ff;--code:#12161f}}
        html[data-look=dark]{color-scheme:dark;--bg:#000;--ink:#f1f3f5;--muted:#9ba7b9;--line:#262d3b;--link:#6cc5ff;--code:#12161f}
        html[data-look=light]{color-scheme:light;--bg:#fff;--ink:#1b1d21;--muted:#5f6672;--line:#e3e6ea;--link:#1a5fb4;--code:#f3f4f6}
        html{-webkit-text-size-adjust:100%}
        body{margin:0;background:var(--bg);color:var(--ink);font:400 1.0625rem/1.6 system-ui,-apple-system,"Segoe UI",Roboto,"Noto Sans",sans-serif;overflow-wrap:break-word}
        main{max-width:66ch;margin:0 auto;padding:1.5rem 1.25rem 4rem}
        header{border-bottom:1px solid var(--line);margin:0 0 1.5rem;padding:0 0 1rem}
        header h1{font-size:1.65rem;line-height:1.25;margin:0 0 .6rem;letter-spacing:-.01em}
        .from{color:var(--muted);font-size:.92rem;margin:0}
        .from a{color:inherit}
        h2,h3,h4{line-height:1.3;margin:2rem 0 .6rem}
        p,ul,ol,pre,table,blockquote,figure{margin:0 0 1rem}
        a{color:var(--link)}
        img{max-width:100%;height:auto;border-radius:6px}
        figure{margin:1.5rem 0}
        figcaption{color:var(--muted);font-size:.9rem;margin-top:.4rem}
        blockquote{padding-inline-start:1rem;border-inline-start:3px solid var(--line);color:var(--muted)}
        code,pre{font-family:ui-monospace,"Roboto Mono","Noto Sans Mono",monospace;font-size:.9em}
        code{background:var(--code);padding:.1em .3em;border-radius:4px}
        pre{background:var(--code);padding:1rem;border-radius:8px;overflow-x:auto}
        pre code{background:none;padding:0}
        table{border-collapse:collapse;display:block;max-width:100%;overflow-x:auto}
        th,td{border:1px solid var(--line);padding:.4rem .6rem;text-align:start;vertical-align:top}
        hr{border:0;border-top:1px solid var(--line);margin:2rem 0}
        @page{margin:15mm 14mm}
        @media print{:root,html[data-look]{color-scheme:light;--bg:#fff;--ink:#111;--muted:#555;--line:#ccc;--link:#111;--code:#f2f2f2}
          main{max-width:none;padding:0} pre{white-space:pre-wrap} table{display:table} img,pre,table,figure{break-inside:avoid} h2,h3,h4{break-after:avoid}}
    """.trimIndent().lines().joinToString("") { it.trim() }

    /** Nothing in the copy may run or reach out, wherever it is opened; its pictures may be outside it. */
    const val LOCKED = "<meta http-equiv=\"Content-Security-Policy\" content=\"default-src 'none'; img-src data: https: http:; style-src 'unsafe-inline'\">"

    /** The readable copy: one self-contained HTML file with a small header (title, where from, the day it was kept). */
    fun copy(a: Article, keptAt: Long, locale: Locale): String {
        val lang = a.lang.takeIf { Regex("""[A-Za-z]{2,3}(-[A-Za-z0-9]{2,8})*""").matches(it) }?.let { " lang=\"$it\"" }.orEmpty()
        val dir = a.dir.lowercase(Locale.ROOT).takeIf { it == "rtl" || it == "ltr" }?.let { " dir=\"$it\"" }.orEmpty()
        val line = listOfNotNull(
            "<a href=\"${escape(a.url)}\">${escape(a.host)}</a>",
            a.byline.takeIf { it.isNotBlank() && it.length < 120 }?.let(::escape),
            "<time>${escape(day(keptAt, locale))}</time>",
        ).joinToString(" · ")
        return """<!DOCTYPE html>
<html$lang$dir><head><meta charset="utf-8">
$LOCKED
<meta name="viewport" content="width=device-width, initial-scale=1">
<meta name="siphon-source" content="${escape(a.url)}">
<meta name="siphon-kept" content="$keptAt">
<title>${escape(a.title)}</title>
<style>$CSS</style></head>
<body><main><header><h1>${escape(a.title)}</h1><p class="from">$line</p></header>
<div class="content">${sanitize(a.html)}</div></main></body></html>
"""
    }

    /** A note or a text file as a page of the reader: its name above, the writing below, the same look as a kept page. */
    fun simple(title: String, body: String): String = """<!DOCTYPE html>
<html><head><meta charset="utf-8">
$LOCKED
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>${escape(title)}</title>
<style>$CSS</style></head>
<body><main><header><h1>${escape(title)}</h1></header>
<div class="content">$body</div></main></body></html>
"""

    /** The Markdown file: its title, where it came from, then the writing. */
    fun markdown(a: Article, body: String): String = "# ${a.title}\n\n<${a.url}>\n\n" + body.trim() + "\n"

    /** Where the copy said it came from. */
    fun sourceOf(copy: String): String? = Regex("""<meta name="siphon-source" content="([^"]*)">""").find(copy)?.groupValues?.get(1)?.let(::unescape)

    /** The copy's own title. */
    fun titleOf(copy: String): String? = Regex("""<title>([^<]*)</title>""").find(copy)?.groupValues?.get(1)?.let(::unescape)

    /** The same copy for a reader that is [dark] or not, whatever the phone says. */
    fun looked(copy: String, dark: Boolean): String = copy.replaceFirst(Regex("""<html\b"""), "<html data-look=\"${if (dark) "dark" else "light"}\"")

    /** What an article is kept as for the next step of its job, so a person's tap in the browser is read only once. */
    fun draft(a: Article): String = kotlinx.serialization.json.buildJsonObject {
        fun p(k: String, v: String) = put(k, kotlinx.serialization.json.JsonPrimitive(v))
        p("url", a.url); p("title", a.title); p("host", a.host); p("byline", a.byline); p("published", a.published)
        p("lang", a.lang); p("dir", a.dir); p("html", a.html); p("text", a.text); p("markdown", a.markdown)
    }.toString()
}
