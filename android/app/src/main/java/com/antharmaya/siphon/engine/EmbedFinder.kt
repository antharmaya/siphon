package com.antharmaya.siphon.engine

import com.antharmaya.siphon.model.SiphonFormatters
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.net.URI

/**
 * Embed fallback, the phone's twin of siphon's resolve/embed.py. When a site's page refuses
 * (login wall, bot check), its official embed player often still serves the video to anyone who
 * says which page embeds it (Referer). Sites publish that player in standard places, so this one
 * step covers many hosts instead of a fix per site:
 *   1. the page's oEmbed link  2. og:video / twitter:player  3. the public oEmbed registry
 */
class EmbedFinder(private val http: OkHttpClient, private val cacheDir: File) {

    /** [videosOnly]: leave out what a site only calls embeddable; many embed a card for any post. */
    fun discover(pageUrl: String, videosOnly: Boolean = false): List<String> {
        val found = mutableListOf<String>()
        var endpoints = emptyList<String>()
        runCatching {
            http.newCall(get(pageUrl)).execute().use { r ->
                // Anything but a media file can carry player tags (some sites send text/plain).
                val type = r.header("Content-Type").orEmpty().lowercase()
                val media = listOf("video/", "audio/", "image/", "application/octet-stream").any { type.startsWith(it) }
                if (r.isSuccessful && !media) {
                    val body = r.body.source().use { src ->
                        src.request(MAX_PAGE)
                        src.buffer.readUtf8(minOf(src.buffer.size, MAX_PAGE))
                    }
                    val (embeds, oembeds) = parsePage(r.request.url.toString(), body)
                    found += embeds
                    endpoints = oembeds
                }
            }
        }
        if (found.isEmpty() && endpoints.isEmpty()) {
            endpoints = registryEndpoints(pageUrl, registry())
        }
        endpoints.take(2).forEach { ep -> fromOembed(ep, pageUrl, videosOnly)?.let { found += resolve(pageUrl, it) } }

        val seen = mutableSetOf(key(pageUrl))
        return found.filter { it.startsWith("http") && seen.add(key(it)) }.take(MAX_EMBEDS)
    }

    private fun get(url: String) = Request.Builder().url(url)
        .header("User-Agent", UA).header("Accept-Language", "en").build()

    private fun fromOembed(endpoint: String, pageUrl: String, videosOnly: Boolean): String? = runCatching {
        val url = if ("url=" in endpoint) endpoint.toHttpUrlOrNull() else
            endpoint.toHttpUrlOrNull()?.newBuilder()
                ?.addQueryParameter("url", pageUrl)?.addQueryParameter("format", "json")?.build()
        url ?: return null
        http.newCall(get(url.toString())).execute().use { r ->
            if (!r.isSuccessful) return null
            val card = json.parseToJsonElement(r.body.string()).jsonObject
            if (videosOnly && card["type"]?.jsonPrimitive?.contentOrNull != "video") return null
            val html = card["html"]?.jsonPrimitive?.contentOrNull
            iframeSrc(html.orEmpty())
        }
    }.getOrNull()

    private fun registry(): JsonArray {
        val file = File(cacheDir, "oembed-providers.json")
        val fresh = file.isFile && System.currentTimeMillis() - file.lastModified() < REGISTRY_TTL_MS
        if (!fresh) {
            runCatching {
                http.newCall(get(REGISTRY_URL)).execute().use { r ->
                    if (r.isSuccessful) file.writeText(r.body.string())
                }
            }
        }
        return runCatching { json.parseToJsonElement(file.readText()).jsonArray }.getOrDefault(JsonArray(emptyList()))
    }

    companion object {
        const val UA = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/140.0.0.0 Mobile Safari/537.36"
        private const val REGISTRY_URL = "https://oembed.com/providers.json"
        private const val REGISTRY_TTL_MS = 7L * 24 * 3600 * 1000
        private const val MAX_PAGE = 2_000_000L
        private const val MAX_EMBEDS = 4
        private val json = Json { ignoreUnknownKeys = true }

        private val OEMBED_LINK = Regex("""<link\b[^>]*\btype=["']application/(?:json|xml)\+oembed["'][^>]*>""", RegexOption.IGNORE_CASE)
        private val META = Regex("""<meta\b[^>]*>""", RegexOption.IGNORE_CASE)
        private val IFRAME = Regex("""<iframe\b[^>]*\bsrc=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
        private val FRAME = Regex("""<iframe\b[^>]*>""", RegexOption.IGNORE_CASE)
        /** What a frame that plays something says of itself: it may fill the screen, or its address calls it a player. */
        private val PLAYS = Regex("""\ballowfullscreen\b|encrypted-media|picture-in-picture|\ballow=["'][^"']*\b(autoplay|fullscreen)\b""", RegexOption.IGNORE_CASE)
        private val PLAYER_ADDRESS = Regex("""/(embed|player|video|videos|iframe)([/.?_-]|$)|^https?://player\.""", RegexOption.IGNORE_CASE)
        private val NO_PLAYER = Regex("""captcha|consent|cookie|doubleclick|syndication|adservice|/ads?[/.?]|chat|/maps?[/?]|comments|/login|/oauth|accounts\.""", RegexOption.IGNORE_CASE)
        private val ATTR = Regex("""([\w:-]+)\s*=\s*(?:"([^"]*)"|'([^']*)')""")
        private val PLAYER_KEYS = listOf("og:video:secure_url", "og:video:url", "og:video", "twitter:player")

        /** (embed player URLs, oEmbed endpoints) published in a page's HTML. Pure, for tests. */
        fun parsePage(pageUrl: String, html: String): Pair<List<String>, List<String>> {
            val oembeds = OEMBED_LINK.findAll(html).mapNotNull { attrs(it.value)["href"] }
                .map { resolve(pageUrl, it) }.toList()
            val metas = mutableMapOf<String, String>()
            META.findAll(html).forEach { m ->
                val a = attrs(m.value)
                val k = (a["property"] ?: a["name"]).orEmpty().lowercase()
                val v = a["content"]
                if (k in PLAYER_KEYS && !v.isNullOrBlank() && k !in metas) metas[k] = v
            }
            val embeds = PLAYER_KEYS.mapNotNull { metas[it] }.map { resolve(pageUrl, it) }
            return embeds to oembeds
        }

        /** Of what a page is asked with, what its player may hear: on another site never the sign-in. Pure, for tests. */
        fun tells(player: String, page: String, headers: Map<String, String>): Map<String, String> {
            val own = SiphonFormatters.host(player) == SiphonFormatters.host(page)
            return headers.filterKeys { own || !it.equals("Cookie", true) && !it.equals("Authorization", true) } + ("Referer" to page)
        }

        /** The players in a page's own frames, best guess first. [html]: the page as it stands in the browser. Pure, for tests. */
        fun frames(pageUrl: String, html: String): List<String> = FRAME.findAll(html).mapNotNull { m ->
            val a = attrs(m.value)
            // Many pages name the address in data-src until the frame scrolls into sight.
            val src = listOf("src", "data-src", "data-lazy-src").firstNotNullOfOrNull { k -> a[k]?.takeIf { it.isNotBlank() && !it.startsWith("about:") } }
            src?.let { resolve(pageUrl, it) }?.takeIf { it.startsWith("http") && key(it) != key(pageUrl) && !NO_PLAYER.containsMatchIn(it) && (PLAYER_ADDRESS.containsMatchIn(it) || PLAYS.containsMatchIn(m.value)) }
        }.distinctBy(::key).sortedByDescending { PLAYER_ADDRESS.containsMatchIn(it) }.take(MAX_EMBEDS).toList()

        /** oEmbed endpoints whose URL schemes (with `*` wildcards) match the page. Pure, for tests. */
        fun registryEndpoints(pageUrl: String, providers: JsonArray): List<String> = providers.flatMap { p ->
            (p as? JsonObject)?.get("endpoints")?.jsonArray.orEmpty().mapNotNull { ep ->
                val o = ep as? JsonObject ?: return@mapNotNull null
                val schemes = o["schemes"]?.jsonArray.orEmpty().mapNotNull { it.jsonPrimitive.contentOrNull }
                val endpoint = o["url"]?.jsonPrimitive?.contentOrNull?.replace("{format}", "json")
                endpoint?.takeIf { schemes.any { s -> wildcard(s).matches(pageUrl) } }
            }
        }

        fun iframeSrc(snippet: String): String? = IFRAME.find(snippet)?.groupValues?.get(1)?.let(::unescape)

        private fun wildcard(scheme: String) =
            Regex(scheme.split("*").joinToString(".*") { Regex.escape(it) })

        private fun attrs(tag: String): Map<String, String> = ATTR.findAll(tag).associate { m ->
            m.groupValues[1].lowercase() to unescape(m.groups[2]?.value ?: m.groups[3]?.value.orEmpty())
        }

        private fun unescape(s: String) = s.replace("&amp;", "&").replace("&quot;", "\"")
            .replace("&#39;", "'").replace("&lt;", "<").replace("&gt;", ">")

        private fun resolve(base: String, ref: String): String =
            runCatching { URI(base).resolve(unescape(ref)).toString() }.getOrDefault(ref)

        private fun key(u: String): String = runCatching {
            val x = URI(u)
            "${x.host.orEmpty().lowercase()}${x.path.orEmpty().trimEnd('/')}?${x.query.orEmpty()}"
        }.getOrDefault(u)
    }
}
