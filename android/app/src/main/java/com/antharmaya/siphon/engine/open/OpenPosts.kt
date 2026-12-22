package com.antharmaya.siphon.engine.open

import com.antharmaya.siphon.engine.FileKind
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** What a site answered: the address after redirects, its type and its text. */
class Answer(val url: String, val type: String, val body: String)

/** One picture, video or sound of a post. [kind] is image, video, audio or file. */
data class OpenPiece(val url: String, val kind: String, val name: String, val preview: String? = null)

/** [via]: the format it was read through. [truncated]: it holds more than was listed. */
data class OpenPost(val via: String, val title: String?, val author: String?, val pieces: List<OpenPiece>, val truncated: Boolean = false)

/**
 * Reads a post's pictures, sound and video through the open format its site already speaks. One reader per
 * format, never one per site: ActivityPub (Mastodon, Pixelfed, Misskey, ...), AT Protocol (Bluesky, ...), the
 * MediaWiki API, IIIF (libraries and museums) and oEmbed photos. What each was written from is in
 * docs/engine/open-posts.md. The engine's twin is `resolve/openpost.py`; both are held to
 * tests/shared/open_posts.json.
 *
 * [get] asks for an address with an Accept header and gives null when nothing useful answers. Everything a
 * site says is data: parsed, never run.
 */
class OpenPosts(private val get: (String, String) -> Answer?) {

    /** The post at [url], or null when it speaks none of these formats or holds nothing to save. */
    fun read(url: String, cap: Int = CAP): OpenPost? {
        atAddress(url)?.let { (who, key) -> return atProtocol(who, key) }
        val asked = url.toHttpUrlOrNull()
        for (key in listOf("iiif-content", "manifest")) { // a viewer's address that names the manifest it shows
            asked?.queryParameter(key)?.takeIf(::isWeb)?.let { return iiif(json(get(it, JSON)), cap) }
        }
        val page = get(url, PAGE) ?: return null
        json(page)?.let { data -> return iiif(data, cap) ?: activity(data, page.url, cap) }

        val found = HashMap<String, String>()
        var script = ""
        fun absolute(href: String) = page.url.toHttpUrlOrNull()?.resolve(href)?.toString() ?: href
        for (t in Markup.tags(page.body, "link", "a", "script")) {
            if (t.name == "script") {
                if (script.isEmpty() && "\"wgPageName\"" in t.text) script = t.text
                continue
            }
            val href = t["href"].ifEmpty { continue }
            val kind = t["type"].lowercase()
            val rel = t["rel"].lowercase().split(' ')
            val alternate = "alternate" in rel
            when {
                t.name == "a" -> if (MANIFEST.containsMatchIn(href)) found.putIfAbsent("iiif", absolute(href))
                alternate && href.startsWith("at://") -> found.putIfAbsent("at", href)
                alternate && ("activity+json" in kind || "ns/activitystreams" in kind) -> found.putIfAbsent("activity", absolute(href))
                alternate && "iiif.io/api/presentation" in kind -> found["iiif"] = absolute(href)
                alternate && kind == "application/json+oembed" -> found.putIfAbsent("oembed", absolute(href))
                "edituri" in rel && "api.php" in href -> found.putIfAbsent("wiki", absolute(href).substringBefore('?'))
            }
        }
        found["at"]?.let(AT_URI::find)?.let { m -> atProtocol(m.groupValues[1], m.groupValues[2])?.let { return it } }
        found["activity"]?.let { a -> (activity(json(get(a, ACTIVITY)), page.url, cap) ?: mastodon(page.url, cap))?.let { return it } }
        found["wiki"]?.let { return wiki(it, script, page.url, cap) }
        found["iiif"]?.let { m -> iiif(json(get(m, JSON)), cap)?.let { return it } }
        found["oembed"]?.let { return oembed(json(get(it, JSON)), page.url) }
        return null
    }

    private fun atProtocol(who: String, key: String): OpenPost? {
        val did = if (who.startsWith("did:")) who else json(get("${AT_API}com.atproto.identity.resolveHandle?handle=${quote(who)}", JSON)).str("did") ?: return null
        val post = json(get("${AT_API}app.bsky.feed.getPosts?uris=${quote("at://$did/app.bsky.feed.post/$key", "")}", JSON)).all("posts").firstOrNull() ?: return null
        val embed = post.obj("embed")?.let { it.obj("media") ?: it } // a quote with pictures of its own
        val author = post.obj("author").str("handle")
        val pieces = (embed.all("images") + embed.all("items")).mapNotNull { i -> web(i["fullsize"])?.let { it to (web(i["thumb"]) ?: web(i["thumbnail"])) } }
            .mapIndexed { n, (u, small) -> OpenPiece(u, "image", name(author, key, n + 1, u, null, "jpg"), small) }
        return if (pieces.isEmpty()) null else OpenPost("atproto", Markup.words(post.obj("record").str("text")), author, pieces)
    }

    private fun activity(said: JsonElement?, page: String, cap: Int): OpenPost? {
        var data = said as? JsonObject ?: return null
        if (data.str("type") in setOf("Create", "Update")) data = data.obj("object") ?: return null
        if (data.str("type") !in setOf("Note", "Article", "Page", "Question", "Image")) return null
        if ("@context" !in data && "attributedTo" !in data) return null
        val by = data["attributedTo"].let { if (it is JsonArray) it.firstOrNull() else it }
        val who = (by as? JsonPrimitive)?.takeIf { it.isString }?.content ?: by.str("preferredUsername") ?: by.str("id") ?: ""
        val author = who.trimEnd('/').substringAfterLast('/').trimStart('@').ifEmpty { null }
        val key = last(data.str("id") ?: page)
        val attached = if (data.str("type") == "Image") listOf(data) else data["attachment"].let { a -> (a as? JsonArray)?.toList() ?: listOfNotNull(a) }
        val found = attached.filterIsInstance<JsonObject>().mapNotNull { a ->
            val best = bestLink(a["url"] ?: a["href"], a.str("mediaType")) ?: return@mapNotNull null
            val picture = a.str("type") == "Image"
            val kind = kind(best.mime, best.url)
            if (kind == null && !picture) return@mapNotNull null
            val icon = a["icon"].let { (it as? JsonObject)?.get("url") ?: it }
            Found(best.url, best.mime ?: "image/jpeg".takeIf { picture && kind == null }, bestLink(icon, null)?.url)
        }
        val pieces = pieces(found, author, key)
        val title = Markup.words(data.str("name")) ?: Markup.words(data.str("content")) ?: Markup.words(data.str("summary"))
        return if (pieces.isEmpty()) null else OpenPost("activitypub", title, author, pieces.take(cap), pieces.size > cap)
    }

    /** A server that gives ActivityPub only to servers that sign still answers its own public client API. */
    private fun mastodon(page: String, cap: Int): OpenPost? {
        val at = page.toHttpUrlOrNull() ?: return null
        val key = at.pathSegments.lastOrNull { it.isNotEmpty() }?.takeIf { k -> k.length <= 20 && k.all { it in '0'..'9' } } ?: return null
        val said = json(get(at.newBuilder().encodedPath("/api/v1/statuses/$key").query(null).fragment(null).build().toString(), JSON)) as? JsonObject ?: return null
        val data = said.obj("reblog") ?: said
        val author = data.obj("account").str("acct")
        val found = data.all("media_attachments").mapNotNull { m ->
            val u = web(m["remote_url"]) ?: web(m["url"]) ?: return@mapNotNull null
            val kind = when (m.str("type")) { "image" -> "image/jpeg"; "gifv", "video" -> "video/mp4"; "audio" -> "audio/mpeg"; else -> null }
            val told = kind(null, u) != null
            if (!told && kind == null) null else Found(u, kind.takeUnless { told }, web(m["preview_url"]))
        }
        val pieces = pieces(found, author, key)
        val title = Markup.words(data.str("spoiler_text")) ?: Markup.words(data.str("content"))
        return if (pieces.isEmpty()) null else OpenPost("mastodon", title, author, pieces.take(cap), pieces.size > cap)
    }

    /** A file's page gives the file; a category gives its files. Other pages are for reading. */
    private fun wiki(api: String, script: String, page: String, cap: Int): OpenPost? {
        var title = WG_NAME.find(script)?.let { m -> runCatching { (JSON_READER.parseToJsonElement(m.groupValues[1]) as? JsonPrimitive)?.contentOrNull }.getOrNull() }
        var space = WG_SPACE.find(script)?.groupValues?.get(1)?.toIntOrNull()
        if (title == null || space == null) {
            val at = page.toHttpUrlOrNull() ?: return null
            title = at.queryParameter("title") ?: at.pathSegments.last()
            space = when (title.substringBefore(':').lowercase()) { "file", "image" -> FILE; "category" -> CATEGORY; else -> null }
        }
        if (space != FILE && space != CATEGORY) return null
        title = title.replace('_', ' ')
        val base = "$api?action=query&format=json&formatversion=2&prop=imageinfo&iiprop=${quote("url|size|mime|user")}&iiurlwidth=640"
        // 50 is the most the API makes small versions for at once.
        val ask = if (space == FILE) "$base&titles=${quote(title)}" else "$base&generator=categorymembers&gcmtype=file&gcmlimit=50&gcmtitle=${quote(title)}"
        val pieces = mutableListOf<OpenPiece>()
        var author: String? = null
        var more = ""
        for (round in 0 until cap / 50 + 2) {
            val data = json(get(ask + more, JSON)) as? JsonObject
            data?.obj("query").all("pages").forEach { p ->
                val info = p.all("imageinfo").firstOrNull() ?: return@forEach
                val u = web(info["url"]) ?: return@forEach
                val kind = kind(info.str("mime"), u) ?: if (space == FILE) "file" else return@forEach
                pieces += OpenPiece(u, kind, safe((p.str("title") ?: FileKind.percentDecode(last(u))).substringAfter(':')), web(info["thumburl"]))
                author = author ?: info.str("user")
            }
            val next = data?.obj("continue")
            if (space == FILE || pieces.size > cap || next == null) break
            more = next.toSortedMap().entries.joinToString("") { (k, v) -> "&${quote(k)}=${quote((v as? JsonPrimitive)?.contentOrNull.orEmpty())}" }
        }
        if (pieces.isEmpty()) return null
        val called = title.substringAfter(':').let { if (space == FILE) it.substringBeforeLast('.') else it }
        return OpenPost("mediawiki", called, author.takeIf { space == FILE }, pieces.take(cap), pieces.size > cap)
    }

    private fun iiif(said: JsonElement?, cap: Int): OpenPost? {
        val data = said as? JsonObject ?: return null
        if ("iiif.io/api/presentation" !in data["@context"].toString()) return null
        val bodies = mutableListOf<JsonObject>()
        for (canvas in data.all("items")) for (sheet in canvas.all("items")) for (note in sheet.all("items")) { // version 3
            val why = note["motivation"].let { if (it is JsonArray) it.singleOrNull() else it }
            if (why == null || (why as? JsonPrimitive)?.contentOrNull == "painting") choice(note["body"], "items")?.let(bodies::add)
        }
        for (canvas in data.all("sequences").firstOrNull().all("canvases")) for (note in canvas.all("images")) choice(note["resource"], "default")?.let(bodies::add) // version 2
        val title = Markup.words(label(data["label"]))
        val pieces = mutableListOf<OpenPiece>()
        for (b in bodies) {
            var u = web(b["id"]) ?: web(b["@id"])
            val kind = kind(b.str("format"), u.orEmpty()) ?: when ((b.str("type") ?: b.str("@type")).orEmpty().substringAfterLast(':').lowercase()) { "image" -> "image"; "video" -> "video"; "sound" -> "audio"; else -> null }
            val service = b["service"].let { s -> (s as? JsonArray)?.firstOrNull { it is JsonObject } ?: s } as? JsonObject
            val at = service?.let { web(it["id"]) ?: web(it["@id"]) }?.trimEnd('/')
            var small: String? = null
            if (at != null && kind == "image") {
                val about = service.toString()
                u = "$at/full/${if ("ImageService3" in about || "api/image/3" in about) "max" else "full"}/0/default.jpg"
                if ("level0" !in about) small = "$at/full/400,/0/default.jpg"
            }
            if (u != null && kind != null) {
                val ext = if (at != null && kind == "image") "jpg" else ext(u, b.str("format"), "jpg")
                pieces += OpenPiece(u, kind, "${safe(title ?: "page", 120)} ${(pieces.size + 1).toString().padStart(3, '0')}.$ext", small)
            }
            if (pieces.size > cap) break
        }
        return if (pieces.isEmpty()) null else OpenPost("iiif", title, null, pieces.take(cap), pieces.size > cap)
    }

    private fun oembed(said: JsonElement?, page: String): OpenPost? {
        val data = (said as? JsonObject)?.takeIf { it.str("type") == "photo" } ?: return null
        val u = web(data["url"]) ?: return null
        val author = data.str("author_name")
        return OpenPost("oembed", Markup.words(data.str("title")), author, listOf(OpenPiece(u, "image", name(author, last(page), 1, u, null, "jpg"), web(data["thumbnail_url"]))))
    }

    private class Found(val url: String, val mime: String?, val preview: String?) {
        override fun equals(other: Any?) = other is Found && url == other.url && mime == other.mime && preview == other.preview
        override fun hashCode() = url.hashCode()
    }
    private class Link(val area: Long, val url: String, val mime: String?)

    companion object {
        const val CAP = 80
        const val PAGE = "text/html,application/xhtml+xml,application/json;q=0.9,*/*;q=0.5"
        private const val ACTIVITY = "application/activity+json, application/ld+json; profile=\"https://www.w3.org/ns/activitystreams\""
        private const val JSON = "application/json"
        private const val AT_API = "https://public.api.bsky.app/xrpc/"
        private const val FILE = 6 // MediaWiki's own numbers for its kinds of page
        private const val CATEGORY = 14
        private val JSON_READER = Json { isLenient = false }

        private val AT_PATH = Regex("""^/profile/(did:[a-z]+:[\w.:%-]+|[\w-]+(?:\.[\w-]+)+)/post/([a-z2-7]{13})/?$""")
        private val AT_URI = Regex("""^at://([^/]+)/app\.bsky\.feed\.post/([\w.~:-]+)$""")
        private val MANIFEST = Regex("""iiif.*/manifest(?:\.json)?(?:$|\?)""", RegexOption.IGNORE_CASE)
        private val WG_NAME = Regex(""""wgPageName":("(?:[^"\\]|\\.){1,600}")""")
        private val WG_SPACE = Regex(""""wgNamespaceNumber":(-?\d{1,4})""")

        private val KINDS = mapOf(
            "image" to setOf("jpg", "jpeg", "png", "gif", "webp", "avif", "heic", "bmp", "tif", "tiff", "svg", "jxl"),
            "video" to setOf("mp4", "webm", "mov", "m4v", "mkv", "ogv"),
            "audio" to setOf("mp3", "m4a", "ogg", "oga", "opus", "flac", "wav", "aac"),
        )

        /** (who, record) of an AT Protocol app's post address. The record key's shape is the protocol's own. */
        private fun atAddress(url: String): Pair<String, String>? =
            url.toHttpUrlOrNull()?.let { AT_PATH.find(it.encodedPath) }?.let { it.groupValues[1] to it.groupValues[2] }

        /** `url` is an address, a Link, or several Links to the same thing: the largest one Siphon can keep. */
        private fun bestLink(value: JsonElement?, mime: String?): Link? = (if (value is JsonArray) value.toList() else listOfNotNull(value)).mapNotNull { v ->
            when (v) {
                is JsonPrimitive -> web(v)?.let { Link(0, it, mime) }
                is JsonObject -> (web(v["href"]) ?: web(v["url"]))?.let { Link(v.count("height").toLong() * maxOf(v.count("width"), 1), it, v.str("mediaType") ?: mime) }
                else -> null
            }
        }.filter { it.mime == null || kind(it.mime, it.url) != null }.maxByOrNull { it.area }

        /** A page of a book has one picture. Where it offers several of the same page, the first is the default. */
        private fun choice(said: JsonElement?, key: String): JsonObject? {
            var body = if (said is JsonArray) said.firstOrNull() else said
            if ((body.str("type") ?: body.str("@type")).orEmpty().endsWith("Choice")) body = (body as JsonObject)[key].let { if (it is JsonArray) it.firstOrNull() else it }
            return (body as? JsonObject)?.let { it.obj("source") ?: it } // a part of a picture: take all of it
        }

        /** A IIIF label is a text, a list, {"@value": text}, or {"en": [text]}. */
        private tailrec fun label(v: JsonElement?): String? = when (v) {
            is JsonArray -> label(v.firstOrNull())
            is JsonObject -> label(v["@value"] ?: v["en"] ?: v.values.firstOrNull())
            is JsonPrimitive -> v.contentOrNull?.takeIf { v.isString }
            null -> null
        }

        private fun pieces(found: List<Found>, author: String?, key: String): List<OpenPiece> = found.distinct().mapNotNull { f -> kind(f.mime, f.url)?.let { it to f } }.mapIndexed { i, (kind, f) ->
            OpenPiece(f.url, kind, name(author, key, i + 1, f.url, f.mime, when (kind) { "video" -> "mp4"; "audio" -> "mp3"; else -> "jpg" }), f.preview)
        }

        private fun kind(mime: String?, url: String): String? {
            val head = mime.orEmpty().substringBefore('/').lowercase()
            return when {
                head in KINDS -> head
                mime == "application/ogg" -> "audio"
                !mime.isNullOrEmpty() -> null
                else -> urlExt(url).let { e -> KINDS.entries.firstOrNull { e in it.value }?.key }
            }
        }

        private val EXT = Regex("""[.@]([A-Za-z0-9]{2,5})$""")

        /** The extension in an address: `/a.jpg`, or `/a@jpeg` as AT Protocol's picture hosts write it. */
        private fun urlExt(url: String) = EXT.find(url.substringBefore('?').substringBefore('#').substringAfter("://").substringAfter('/', ""))?.groupValues?.get(1)?.lowercase().orEmpty()

        private fun ext(url: String, mime: String?, usual: String): String {
            val ext = urlExt(url)
            return if (KINDS.values.any { ext in it }) ext.replace("jpeg", "jpg") else FileKind.extForMime(mime).ifEmpty { usual }
        }

        private fun name(author: String?, key: String, n: Int, url: String, mime: String?, usual: String) =
            safe(listOf(author.orEmpty(), key, n.toString()).filter { it.isNotEmpty() }.joinToString("_")) + "." + ext(url, mime, usual)

        private val NOT_IN_NAMES = Regex("""[\u0000-\u001f<>:"/\\|?*]+""")
        private val SPACES = Regex("""\s+""")

        /** A name that stays in its folder on any system. */
        private fun safe(name: String, most: Int = 180): String {
            var s = SPACES.replace(NOT_IN_NAMES.replace(name, " ").trim(' ', '.'), " ")
            while (s.toByteArray().size > most) s = s.dropLast(if (s.last().isLowSurrogate()) 2 else 1)
            return s.trim().ifEmpty { "file" }
        }

        private fun last(url: String) = (url.toHttpUrlOrNull()?.encodedPath ?: url).trimEnd('/').substringAfterLast('/').filter { it.isLetterOrDigit() || it in "_.-" }.take(60)
        private fun isWeb(s: String) = s.startsWith("http://") || s.startsWith("https://")
        private fun web(v: JsonElement?): String? = (v as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()?.let { if (it.startsWith("//")) "https:$it" else it }?.takeIf { isWeb(it) && it.toHttpUrlOrNull() != null }

        /** Percent-encodes as UTF-8, leaving letters, digits, `_.-~` and [keep]. */
        private fun quote(s: String, keep: String = "/") = buildString {
            s.toByteArray().forEach { b ->
                val c = b.toInt().toChar()
                if (b >= 0 && (c.isLetterOrDigit() || c in "_.-~" || c in keep)) append(c) else append('%').append("%02X".format(b))
            }
        }

        private fun json(a: Answer?): JsonElement? = a?.body?.trimStart()?.takeIf { it.startsWith("{") || it.startsWith("[") }?.let { b ->
            // A document nested thousands deep is made to break its reader.
            try { JSON_READER.parseToJsonElement(b) } catch (_: Exception) { null } catch (_: StackOverflowError) { null }
        }
        private fun JsonElement?.str(key: String): String? = ((this as? JsonObject)?.get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() }
        private fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject
        private fun JsonObject.count(key: String): Int = (this[key] as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull?.coerceAtLeast(0) ?: 0
        private fun JsonElement?.all(key: String): List<JsonObject> = ((this as? JsonObject)?.get(key) as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
    }
}
