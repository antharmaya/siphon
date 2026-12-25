package com.antharmaya.siphon.engine

import com.antharmaya.siphon.model.FormatOption
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject

/** The qualities a site has for one video, read from `yt-dlp --dump-json`. */
class FoundFormats(val title: String?, val site: String?, val seconds: Double?, val formats: List<FormatOption>) {
    companion object {
        private const val MOST = 18

        fun parse(out: String): FoundFormats {
            val o = Json.parseToJsonElement(out.lineSequence().first { it.startsWith("{") }).jsonObject
            val seconds = o.num("duration")?.takeIf { it > 0 }
            val formats = (o["formats"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
                .filter { it.str("format_id") != null && it.str("ext") != "mhtml" }
                .sortedWith(compareByDescending<JsonObject> { it.num("height") ?: 0.0 }.thenByDescending { it.num("tbr") ?: 0.0 })
                .take(MOST)
                .map { f ->
                    val exact = f.num("filesize")
                    FormatOption(
                        id = f.str("format_id").orEmpty(), ext = f.str("ext").orEmpty(), height = f.num("height")?.toInt()?.takeIf { it > 0 }, fps = f.num("fps")?.takeIf { it > 0 },
                        vcodec = f.str("vcodec")?.takeIf { it != "none" }, acodec = f.str("acodec")?.takeIf { it != "none" },
                        size = Sizes.believable((exact ?: f.num("filesize_approx"))?.toLong(), seconds), approx = exact == null, note = f.str("format_note"),
                    )
                }
            return FoundFormats(o.str("title"), o.str("extractor"), seconds, formats)
        }

        /** Whether `--dump-single-json` holds one finished video in all its qualities: those above the smallest come with picture and sound apart. */
        fun whole(out: String): Boolean = runCatching {
            val o = Json.parseToJsonElement(out.lineSequence().first { it.startsWith("{") }).jsonObject
            o.str("is_live") != "true" && (o["formats"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.any { f -> f.str("acodec") == "none" && f.str("vcodec").let { it != null && it != "none" } }
        }.getOrDefault(false)

        private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
        private fun JsonObject.num(k: String) = (this[k] as? JsonPrimitive)?.doubleOrNull
    }
}
