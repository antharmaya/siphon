package com.antharmaya.siphon.engine

import com.antharmaya.siphon.model.LinkLooks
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
import okhttp3.RequestBody.Companion.toRequestBody

/** One photo, video or GIF in an X post. */
data class XMedia(
    val url: String,
    val kind: String, // "photo" | "video" | "gif"
    val fileName: String,
    val mimeType: String,
    val width: Int? = null,
    val height: Int? = null,
    val bitrate: Long? = null,
    /** A smaller picture of it, for showing before anything is saved. */
    val preview: String? = null,
    val seconds: Double? = null,
)

data class XPost(
    val id: String,
    val author: String?,
    val text: String?,
    val media: List<XMedia>,
) {
    /** The post's own first words; who posted it when it has none. */
    val title: String
        get() = text?.let { LINK.replace(LinkLooks.unescapeHtml(it), "") }?.lineSequence()?.map { it.trim() }?.firstOrNull { it.length > 1 }?.let { if (it.length > 90) it.take(88).trimEnd() + "\u2026" else it }
            ?: author?.let { "Post by @$it" } ?: id

    private companion object { val LINK = Regex("""https?://t\.co/\S+""") }
}

/**
 * Public X (Twitter) posts, before yt-dlp, which can't fetch pictures at all.
 *
 * It asks the way X's own page does for a visitor who isn't signed in: a guest token, then the
 * post. One answer holds every picture (a post can have more than four) and the mp4 variants of
 * every video or GIF. The request is the one yt-dlp makes (public domain, `extractor/twitter.py`).
 *
 * Anything else (protected, age-gated, deleted, or an unexpected answer) returns null and the
 * caller falls back to yt-dlp, and from there to the escalation hook.
 */
class XPostResolver(
    private val client: OkHttpClient,
    private val endpoint: String = "https://x.com/i/api/graphql/2ICDjqPd81tulZcYrtpTuQ/TweetResultByRestId",
    private val activate: String = "https://api.x.com/1.1/guest/activate.json",
) {
    @Volatile private var guest: String? = null

    fun resolve(url: String): XPost? {
        val id = statusId(url) ?: return null
        // A guest token wears out: on a refusal, ask once more with a new one.
        repeat(2) {
            val token = guest ?: newGuest()?.also { t -> guest = t } ?: return null
            val req = Request.Builder().url(
                endpoint.toHttpUrl().newBuilder()
                    .addQueryParameter("variables", """{"tweetId":"$id","withCommunity":false,"includePromotedContent":false,"withVoice":false}""")
                    .addQueryParameter("features", FEATURES)
                    .addQueryParameter("fieldToggles", """{"withArticleRichContentState":false}""")
                    .build(),
            ).header("Authorization", "Bearer $WEB_CLIENT").header("User-Agent", EmbedFinder.UA).header("x-guest-token", token).get().build()
            val (code, body) = runCatching { client.newCall(req).execute().use { r -> r.code to r.body.string() } }.getOrNull() ?: return null
            if (code == 200) return parse(id, body)
            if (code !in setOf(401, 403, 429)) return null
            guest = null
        }
        return null
    }

    private fun newGuest(): String? = runCatching {
        val req = Request.Builder().url(activate).header("Authorization", "Bearer $WEB_CLIENT").header("User-Agent", EmbedFinder.UA).post(ByteArray(0).toRequestBody()).build()
        client.newCall(req).execute().use { r -> if (r.isSuccessful) JSON.parseToJsonElement(r.body.string()).jsonObject.str("guest_token") else null }
    }.getOrNull()

    companion object {
        private val STATUS = Regex(
            """^https?://(?:www\.|mobile\.|m\.)?(?:x|twitter)\.com/(?:[A-Za-z0-9_]{1,15}|i(?:/web)?)/status(?:es)?/(\d{1,20})(?:[/?#].*)?$""",
            RegexOption.IGNORE_CASE,
        )
        private val JSON = Json { ignoreUnknownKeys = true; isLenient = true }

        /** The numeric post id from an x.com / twitter.com status link, or null. */
        fun statusId(url: String): String? = STATUS.find(url.trim())?.groupValues?.get(1)

        /** What X's own web page sends for everyone. It names the page, not a person: not a secret. */
        private const val WEB_CLIENT = "AAAAAAAAAAAAAAAAAAAAANRILgAAAAAAnNwIzUejRCOuH5E6I8xnZz4puTs%3D1Zv7ttfk8LF81IUq16cHjhLTvJu4FA33AGWWjCpTnA"

        private val FEATURES = run {
            val on = "creator_subscriptions_tweet_preview_api_enabled tweetypie_unmention_optimization_enabled responsive_web_edit_tweet_api_enabled " +
                "graphql_is_translatable_rweb_tweet_is_translatable_enabled view_counts_everywhere_api_enabled longform_notetweets_consumption_enabled " +
                "freedom_of_speech_not_reach_fetch_enabled standardized_nudges_misinfo tweet_with_visibility_results_prefer_gql_limited_actions_policy_enabled " +
                "longform_notetweets_rich_text_read_enabled longform_notetweets_inline_media_enabled responsive_web_graphql_exclude_directive_enabled " +
                "responsive_web_graphql_timeline_navigation_enabled"
            val off = "responsive_web_twitter_article_tweet_consumption_enabled tweet_awards_web_tipping_enabled verified_phone_label_enabled " +
                "responsive_web_media_download_video_enabled responsive_web_graphql_skip_user_profile_image_extensions_enabled responsive_web_enhance_cards_enabled"
            (on.split(' ').map { "\"$it\":true" } + off.split(' ').map { "\"$it\":false" }).joinToString(",", "{", "}")
        }

        /** Parse X's answer. Returns null for withheld posts and posts with no media. */
        fun parse(id: String, body: String): XPost? {
            val root = runCatching { JSON.parseToJsonElement(body).jsonObject }.getOrNull() ?: return null
            val result = root.obj("data")?.obj("tweetResult")?.obj("result") ?: return null
            val tweet = result.obj("tweet") ?: result // "limited visibility" posts are wrapped once more
            val post = tweet.obj("legacy") ?: return null
            val user = tweet.obj("core")?.obj("user_results")?.obj("result")
            val author = user?.obj("legacy")?.str("screen_name") ?: user?.obj("core")?.str("screen_name")
            val text = post.str("full_text")
            val details = post.obj("extended_entities")?.arr("media").orEmpty()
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
                            preview = src.substringBeforeLast('.') + "?format=$ext&name=medium",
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
                            preview = m.str("media_url_https"),
                            seconds = m.obj("video_info")?.long("duration_millis")?.let { it / 1000.0 },
                        )
                    }
                }
            }
            if (media.isEmpty()) return null
            return XPost(id = id, author = author, text = text, media = media)
        }

        private fun JsonObject.str(k: String): String? = (this[k] as? JsonElement)?.let { runCatching { it.jsonPrimitive.contentOrNull }.getOrNull() }
        private fun JsonObject.int(k: String): Int? = this[k]?.let { runCatching { it.jsonPrimitive.intOrNull }.getOrNull() }
        private fun JsonObject.long(k: String): Long? = this[k]?.let { runCatching { it.jsonPrimitive.longOrNull }.getOrNull() }
        private fun JsonObject.obj(k: String): JsonObject? = this[k] as? JsonObject
        private fun JsonObject.arr(k: String): JsonArray? = (this[k] as? JsonArray)?.let { runCatching { it.jsonArray }.getOrNull() }
    }
}
