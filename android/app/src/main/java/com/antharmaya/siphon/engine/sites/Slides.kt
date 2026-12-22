package com.antharmaya.siphon.engine.sites

import com.antharmaya.siphon.model.Piece
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull

/**
 * Every piece of an Instagram or Threads post, from the data its page was built with: the page shows the first
 * slides and keeps the rest there. The post is the one whose `code` is in the address, so the posts suggested
 * around it are never taken for it. Desktop twin: `slides` in resolve/pagepost.py.
 */
object Slides {
    private val HOST = Regex("""^https?://([\w-]+\.)*(instagram\.com|threads\.(net|com))/""", RegexOption.IGNORE_CASE)
    private val POST = Regex("""/(?:p|post)/[\w-]{6,}""")
    private val CODE = Regex("""/(?:p|reel|reels|tv|post)/([\w-]{6,})""")
    private val DATA = Regex("""<script[^>]*application/json[^>]*>(.*?)</script>""", RegexOption.DOT_MATCHES_ALL)

    /** A post whose page tells all of it, pictures and videos: asked before yt-dlp, which only sees videos. */
    fun tellAll(url: String) = HOST.containsMatchIn(url) && POST.containsMatchIn(url.substringBefore('?'))

    fun read(page: String, html: String): List<Piece> {
        val code = CODE.find(page.substringBefore('?'))?.groupValues?.get(1) ?: return emptyList()
        var best = emptyList<Piece>()
        DATA.findAll(html).map { it.groupValues[1] }.filter { code in it && ("image_versions2" in it || "video_versions" in it) }.forEach { raw ->
            val todo = ArrayDeque<JsonElement>()
            todo += runCatching { Json.parseToJsonElement(raw) }.getOrNull() ?: return@forEach
            while (todo.isNotEmpty()) when (val d = todo.removeLast()) {
                is JsonArray -> todo.addAll(d)
                is JsonObject -> {
                    if ((d["code"] as? JsonPrimitive)?.contentOrNull == code) {
                        val got = ((d["carousel_media"] as? JsonArray)?.takeIf { it.isNotEmpty() } ?: listOf(d)).mapNotNull { (it as? JsonObject)?.let(::piece) }
                        if (got.size > best.size) best = got
                    }
                    todo.addAll(d.values)
                }
                else -> {}
            }
        }
        return best.take(300)
    }

    private fun piece(d: JsonObject): Piece? {
        val still = largest((d["image_versions2"] as? JsonObject)?.get("candidates"))
        val film = largest(d["video_versions"])
        return if (film != null) Piece(film, still, true) else still?.let { Piece(it, it) }
    }

    private fun largest(all: JsonElement?): String? = (all as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        .maxByOrNull { (it.num("width") ?: 0.0) * (it.num("height") ?: 0.0) }?.let { (it["url"] as? JsonPrimitive)?.contentOrNull }?.takeIf { it.startsWith("http") }

    private fun JsonObject.num(k: String) = (this[k] as? JsonPrimitive)?.doubleOrNull
}
