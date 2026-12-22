package com.antharmaya.siphon.engine

import com.antharmaya.siphon.model.LinkLooks
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * A page's own title and picture (the ones it publishes for link previews), from one small GET.
 * It answers in well under a second, so a link has a face before yt-dlp has started.
 */
class PagePeek(
    http: OkHttpClient = OkHttpClient.Builder().connectTimeout(6, TimeUnit.SECONDS).callTimeout(8, TimeUnit.SECONDS).build(),
    private val guard: NetGuard = NetGuard(),
) {
    private val http = http.guarded(guard)

    /** [images]: every picture the page declares, first one first. */
    data class Peek(val title: String?, val image: String?, val site: String?, val images: List<String> = emptyList())

    /** Null when the link isn't a page, or doesn't answer in time. Never throws. */
    fun peek(url: String): Peek? = runCatching {
        val req = Request.Builder().url(url).header("User-Agent", EmbedFinder.UA).header("Accept-Language", "en").build()
        http.newCall(req).execute().use { r ->
            if (!r.isSuccessful || !r.header("Content-Type").orEmpty().contains("html", ignoreCase = true)) return null
            val html = r.body.source().use { src ->
                src.request(MAX_PAGE)
                src.buffer.readUtf8(minOf(src.buffer.size, MAX_PAGE))
            }
            parse(r.request.url.toString(), html)
                // A public page doesn't get to point the phone at something on its own network.
                .let { p -> p.copy(image = p.image?.takeUnless { guard.inward(it, url) }, images = p.images.filterNot { guard.inward(it, url) }) }
                .takeIf { it.title != null || it.image != null }
        }
    }.getOrNull()

    companion object {
        private const val MAX_PAGE = 2_000_000L // unpacked; some pages keep their picture at the very end
        private val META = Regex("""<meta\b[^>]*>""", RegexOption.IGNORE_CASE)
        private val TITLE = Regex("""<title[^>]*>([^<]{1,300})</title>""", RegexOption.IGNORE_CASE)
        private val ATTR = Regex("""([\w:-]+)\s*=\s*(?:"([^"]*)"|'([^']*)')""")

        /** "Instagram" or "X" is the site's wall, not this link's title. */
        private fun justTheSite(title: String, url: String): Boolean {
            val host = url.toHttpUrlOrNull()?.host?.removePrefix("www.")?.removePrefix("m.") ?: return false
            return title.equals(host, true) || title.equals(host.substringBeforeLast('.').substringAfterLast('.'), true)
        }

        private val CHECK = Regex("""^(just a moment|attention required|access denied|are you a robot|robot check|verify (you|that you)|prove your humanity|security check|one moment)|prove your humanity|(^|[-|:\u2022\u00b7\u2013]\s*)(log ?in|sign ?in|sign ?up)( (to|or|on|with)\b|\s*$|\s*[-|\u2022\u00b7\u2013])""", RegexOption.IGNORE_CASE)
        private val DOOR = Regex("""/(accounts/)?(log-?in|sign-?in|signup|checkpoint|captcha)([/?]|$)""", RegexOption.IGNORE_CASE)

        /** The site showed its door in place of the link: a sign-in, a check for robots, or just its own name. */
        fun isWall(title: String?, at: String, asked: String): Boolean {
            if (DOOR.containsMatchIn(at) && !DOOR.containsMatchIn(asked)) return true
            val deep = (asked.toHttpUrlOrNull()?.encodedPath?.length ?: 0) > 1
            return title != null && (CHECK.containsMatchIn(title.trim()) || deep && justTheSite(title.trim(), at))
        }

        fun parse(pageUrl: String, html: String): Peek {
            val meta = HashMap<String, String>()
            val all = LinkedHashSet<String>()
            META.findAll(html).forEach { m ->
                val a = ATTR.findAll(m.value).associate { it.groupValues[1].lowercase() to it.groupValues[2].ifEmpty { it.groupValues[3] } }
                val key = (a["property"] ?: a["name"] ?: a["itemprop"])?.lowercase() ?: return@forEach
                val value = a["content"]?.trim().orEmpty()
                if (value.isNotEmpty()) meta.putIfAbsent(key, LinkLooks.unescapeHtml(value))
                if (key == "og:image" && value.isNotEmpty()) all += LinkLooks.unescapeHtml(value)
            }
            // Some sites (Vimeo) escape the address twice.
            fun address(s: String) = pageUrl.toHttpUrlOrNull()?.resolve(LinkLooks.unescapeHtml(s))?.toString()?.takeIf { it.startsWith("http") }
            val image = listOf("og:image:secure_url", "og:image", "og:image:url", "twitter:image", "twitter:image:src")
                .firstNotNullOfOrNull { meta[it] }
                ?.let(::address)
            val title = (meta["og:title"] ?: meta["twitter:title"] ?: TITLE.find(html)?.groupValues?.get(1)?.let(LinkLooks::unescapeHtml))
                ?.replace(Regex("\\s+"), " ")?.trim()?.takeIf { it.isNotEmpty() && !justTheSite(it, pageUrl) }
            return Peek(title, image, meta["og:site_name"], all.mapNotNull(::address).distinct().ifEmpty { listOfNotNull(image) }.take(60))
        }
    }
}
