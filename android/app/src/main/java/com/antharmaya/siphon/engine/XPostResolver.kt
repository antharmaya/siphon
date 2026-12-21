package com.antharmaya.siphon.engine

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

/** One photo, video or GIF in an X post. */
data class XMedia(
    val url: String,
    val kind: String, // "photo" | "video" | "gif"
    val fileName: String,
    val mimeType: String,
    val width: Int? = null,
    val height: Int? = null,
    val bitrate: Long? = null,
)

data class XPost(
    val id: String,
    val author: String?,
    val text: String?,
    val media: List<XMedia>,
) {
    val title: String
        get() = buildString {
            author?.let { append("@").append(it).append(" ") }
            append(id)
        }
}

/**
 * Fast path for public X (Twitter) posts, before yt-dlp.
 *
 * It reads X's own public embed endpoint (`cdn.syndication.twimg.com/tweet-result`), the one
 * X's embedded-tweet widget uses. It needs no login and returns every photo and the mp4
 * variants of every video or GIF in one request, so a post with four photos saves all four.
 *
 * It only covers public posts the endpoint serves. Anything else (protected, age-gated,
 * deleted, or an unexpected answer) returns null and the caller falls back to yt-dlp, and
 * from there to the escalation hook.
 */
class XPostResolver(
    private val client: OkHttpClient,
    private val endpoint: String = "https://cdn.syndication.twimg.com/tweet-result",
) {
    fun resolve(url: String): XPost? {
        val id = statusId(url) ?: return null
        val req = Request.Builder()
            .url(
                endpoint.toHttpUrl().newBuilder()
                    .addQueryParameter("id", id)
                    .addQueryParameter("token", syndicationToken(id))
                    .addQueryParameter("lang", "en")
                    .build(),
            )
            .header("Accept", "application/json")
            .get()
            .build()
        val body = runCatching {
            client.newCall(req).execute().use { r -> if (r.isSuccessful) r.body.string() else null }
        }.getOrNull() ?: return null
        return parse(id, body)
    }

    companion object {
        private val STATUS = Regex(
            """^https?://(?:www\.|mobile\.|m\.)?(?:x|twitter)\.com/(?:[A-Za-z0-9_]{1,15}|i(?:/web)?)/status(?:es)?/(\d{1,20})(?:[/?#].*)?$""",
            RegexOption.IGNORE_CASE,
        )
        private val JSON = Json { ignoreUnknownKeys = true; isLenient = true }

        /** The numeric post id from an x.com / twitter.com status link, or null. */
        fun statusId(url: String): String? = STATUS.find(url.trim())?.groupValues?.get(1)

        /**
         * The token the embed widget sends: `((id / 1e15) * Math.PI).toString(36)` with every
         * run of zeros and the dot removed. Ported from JavaScript, including how V8 prints a
         * fractional number in base 36, so the result matches the widget's exactly.
         */
        fun syndicationToken(id: String): String =
            jsRadixString(id.toDouble() / 1e15 * Math.PI, 36).replace(Regex("(0+|\\.)"), "")

        /** Parse a tweet-result JSON body. Returns null for tombstones or posts with no media. */
        fun parse(id: String, body: String): XPost? {
            val root = runCatching { JSON.parseToJsonElement(body).jsonObject }.getOrNull() ?: return null
            val type = root.str("__typename")
            if (type != null && type != "Tweet") return null
            val author = root.obj("user")?.str("screen_name")
            val text = root.str("text")
            val details = root.arr("mediaDetails").orEmpty()
            val media = mutableListOf<XMedia>()
            details.forEachIndexed { i, el ->
                val m = el as? JsonObject ?: return@forEachIndexed
                val n = i + 1
                val base = listOfNotNull(author, id).joinToString("_")
                when (m.str("type")) {
                    "photo" -> {
                        val src = m.str("media_url_https") ?: return@forEachIndexed
                        val ext = src.substringAfterLast('.', "jpg").substringBefore('?').lowercase().ifBlank { "jpg" }
                        val orig = src.substringBeforeLast('.') + "?format=$ext&name=orig"
                        val size = m.obj("original_info")
                        media += XMedia(
                            url = orig,
                            kind = "photo",
                            fileName = "${base}_$n.$ext",
                            mimeType = if (ext == "png") "image/png" else if (ext == "webp") "image/webp" else "image/jpeg",
                            width = size?.int("width"),
                            height = size?.int("height"),
                        )
                    }
                    "video", "animated_gif" -> {
                        val best = m.obj("video_info")?.arr("variants").orEmpty()
                            .mapNotNull { it as? JsonObject }
                            .filter { it.str("content_type") == "video/mp4" && it.str("url") != null }
                            .maxByOrNull { it.long("bitrate") ?: 0L }
                            ?: return@forEachIndexed
                        val size = m.obj("original_info")
                        media += XMedia(
                            url = best.str("url")!!,
                            kind = if (m.str("type") == "animated_gif") "gif" else "video",
                            fileName = "${base}_$n.mp4",
                            mimeType = "video/mp4",
                            width = size?.int("width"),
                            height = size?.int("height"),
                            bitrate = best.long("bitrate"),
                        )
                    }
                }
            }
            if (media.isEmpty()) return null
            return XPost(id = root.str("id_str") ?: id, author = author, text = text, media = media)
        }

        /**
         * `Number.prototype.toString(radix)` as V8 implements it (DoubleToRadixCString): print
         * fraction digits only up to the double's own precision, rounding the last one.
         */
        fun jsRadixString(value: Double, radix: Int): String {
            val chars = "0123456789abcdefghijklmnopqrstuvwxyz"
            val negative = value < 0
            val v = if (negative) -value else value
            var integer = Math.floor(v)
            var fraction = v - integer
            var delta = maxOf(0.5 * (Math.nextUp(v) - v), Math.nextUp(0.0))
            val frac = StringBuilder()
            if (fraction >= delta) {
                do {
                    fraction *= radix
                    delta *= radix
                    val digit = fraction.toInt()
                    frac.append(chars[digit])
                    fraction -= digit
                    if (fraction > 0.5 || (fraction == 0.5 && (digit and 1) == 1)) {
                        if (fraction + delta > 1) {
                            // Round up, carrying into earlier digits (and the integer part).
                            while (true) {
                                if (frac.isEmpty()) { integer += 1; break }
                                val last = chars.indexOf(frac[frac.length - 1])
                                frac.setLength(frac.length - 1)
                                if (last + 1 < radix) { frac.append(chars[last + 1]); break }
                            }
                            break
                        }
                    }
                } while (fraction >= delta)
            }
            val intDigits = StringBuilder()
            while (Math.getExponent(integer / radix) > 52) { // only for huge values
                integer /= radix
                intDigits.append('0')
            }
            do {
                val rem = integer % radix
                intDigits.append(chars[rem.toInt()])
                integer = (integer - rem) / radix
            } while (integer > 0)
            val out = StringBuilder()
            if (negative) out.append('-')
            out.append(intDigits.reverse())
            if (frac.isNotEmpty()) out.append('.').append(frac)
            return out.toString()
        }

        private fun JsonObject.str(k: String): String? = (this[k] as? JsonElement)?.let { runCatching { it.jsonPrimitive.contentOrNull }.getOrNull() }
        private fun JsonObject.int(k: String): Int? = this[k]?.let { runCatching { it.jsonPrimitive.intOrNull }.getOrNull() }
        private fun JsonObject.long(k: String): Long? = this[k]?.let { runCatching { it.jsonPrimitive.longOrNull }.getOrNull() }
        private fun JsonObject.obj(k: String): JsonObject? = this[k] as? JsonObject
        private fun JsonObject.arr(k: String): JsonArray? = (this[k] as? JsonArray)?.let { runCatching { it.jsonArray }.getOrNull() }
    }
}
