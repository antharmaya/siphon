package com.antharmaya.siphon.model

import com.antharmaya.siphon.R
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull

/**
 * What a link is, found before anything downloads (link intake, step 1): a file, one video,
 * or a collection (playlist, channel, album) whose entries the person can pick from.
 */
sealed class LinkLook {
    data object Looking : LinkLook()
    data class File(val name: String, val mimeType: String, val size: Long?) : LinkLook()
    data class Single(val title: String?, val durationSec: Double?, val site: String?, val thumb: String? = null, val sound: Boolean = false, val live: Boolean = false) : LinkLook()
    /**
     * A post or page made of pictures (and maybe videos). [declared]: not a list from the site
     * itself, only what the page says it shows, which can be fewer than a person sees there.
     */
    data class Post(
        val title: String?, val pieces: List<Piece>, val declared: Boolean = false,
        /** Who made it, when the site says; which engine listed it (see [Picks]); whether there is more than was listed. */
        val author: String? = null, val engine: String = if (declared) Picks.PAGE else Picks.X, val truncated: Boolean = false,
    ) : LinkLook() {
        /** The same pieces as something to pick from. */
        fun choices(page: String) = Collection(title, null, pieces.mapIndexed { i, p -> Entry(i + 1, p.url, say(if (p.video) R.string.video_n else R.string.picture_n, i + 1), null, page, p.picture) }, truncated, pieces.firstOrNull()?.picture, noun, engine)
        val noun: String get() = when { pieces.all { it.video } -> "videos"; pieces.none { it.video } -> "pictures"; else -> "pieces" }
    }
    data class Collection(
        val title: String?,
        val site: String?,
        val entries: List<Entry>,
        /** The site has more than [entries] (the look stops at a cap). */
        val truncated: Boolean,
        val thumb: String? = null,
        /** What the entries are: "videos", "tracks", "pictures". */
        val noun: String = "videos",
        /** Set when the entries are pieces of one post: they stay one download (see [Picks]). */
        val pieceOf: String? = null,
        /** The address the download is for, when it isn't the one that was pasted. */
        val link: String? = null,
    ) : LinkLook()
    /** A place that holds several kinds of thing (a project, a page): each is offered, one is taken. */
    data class Offer(val title: String?, val picture: String?, val options: List<Option>, /** Set for a song: who made it. Its options are copies of the song in open places. */ val song: String? = null, /** What to say under the title instead of where it is from. */ val line: String? = null) : LinkLook()
    /** The site itself says why there is nothing: the file was removed, a limit was reached. */
    data class Gone(val why: String) : LinkLook()
    /** The site wants a sign-in before it shows anything. */
    data object Locked : LinkLook()
    /** The site takes this phone for a robot, whichever way it was asked. */
    data object Doubted : LinkLook()
    /**
     * The page was read whole, and there is nothing on it to take: it is a page and only that (an article, a shared
     * conversation), its pictures no more than its own logos, icons and buttons. The sheet offers the page itself.
     * Every look that finds no file, picture, sound or video on a page it could read ends here, never in a guess.
     */
    data object Empty : LinkLook()
    /** Nothing was learned (no answer, an error, or a page yt-dlp doesn't know): download as usual. */
    data object Unknown : LinkLook()

    /** [referer]: the page the entry's media sits on, when its address is the media itself. */
    data class Entry(val index: Int, val url: String, val title: String?, val durationSec: Double?, val referer: String? = null, val thumb: String? = null, val size: Long? = null, /** Set for a card of an album: what stands behind it ("video", "picture", "sound", "file", "piece"). */ val kind: String? = null)
}

/** One thing an [LinkLook.Offer] holds: what it is, in words, and what taking it means. [url] is what gets downloaded, [referer] the page it sits on when that has to be said. */
data class Option(val kind: Kind, val name: String, val line: String, val url: String, val look: LinkLook, val referer: String? = null) {
    enum class Kind { PROJECT, APP, FILES, FILE, PICTURES, VIDEO, SONG, PAGE }
}

/** One picture or video of a [LinkLook.Post]: [url] is the file, [picture] something small to show. */
data class Piece(val url: String, val picture: String?, val video: Boolean = false)

object LinkLooks {
    /** The most entries a look lists; a channel with more shows the first ones and says so. */
    const val MAX_ENTRIES = 1000

    /** How many the first look lists, so the screen answers in seconds; choosing brings the rest. */
    const val FIRST = 50

    /** Sites that only have sound, by yt-dlp's names; a flat listing doesn't say it any other way. */
    private val SOUND_SITE = Regex("soundcloud|bandcamp|mixcloud|audiomack|podcast|audius|youtubemusic", RegexOption.IGNORE_CASE)

    private val json = Json { ignoreUnknownKeys = true }

    /**
     * Reads `yt-dlp --flat-playlist --dump-single-json` output. A playlist whose entries are
     * themselves playlists (a channel's tabs) is flattened one level. Entries without a usable
     * web address are left out, since they can't be queued as jobs.
     */
    fun parse(out: String, cap: Int = MAX_ENTRIES): LinkLook {
        val root = runCatching { json.parseToJsonElement(out.trim()).jsonObject }.getOrNull() ?: return LinkLook.Unknown
        val site = root.str("extractor_key") ?: root.str("ie_key")
        val type = root.str("_type") ?: "video"
        if (type != "playlist" && type != "multi_video") {
            val formats = (root["formats"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
            val sound = if (formats.isEmpty()) root.str("vcodec") == "none" else formats.all { it.str("vcodec") == "none" && it.str("acodec") != "none" }
            return LinkLook.Single(root.str("title"), root.num("duration"), site, thumb(root), sound, root.str("live_status") == "is_live" || (root["is_live"] as? JsonPrimitive)?.contentOrNull == "true")
        }
        val flat = mutableListOf<JsonObject>()
        (root["entries"] as? JsonArray).orEmpty().forEach { e ->
            val o = e as? JsonObject ?: return@forEach
            val inner = o["entries"] as? JsonArray
            if (inner != null) inner.forEach { (it as? JsonObject)?.let(flat::add) } else flat += o
        }
        val page = root.str("webpage_url")
        val entries = flat.mapNotNull { o ->
            // Several videos on one ordinary page all carry that page as their webpage_url, so it can't
            // tell them apart. Their own media address does, and it needs the page as Referer.
            val shared = page != null && o.str("webpage_url") == page
            val own = if (shared) listOf("url", "manifest_url") else listOf("webpage_url", "url", "original_url")
            val url = own.mapNotNull { o.str(it) }
                .firstOrNull { it.startsWith("http://") || it.startsWith("https://") }
                ?: return@mapNotNull null
            LinkLook.Entry(0, url, o.str("title")?.let(::unescapeHtml), o.num("duration"), page.takeIf { shared }, thumb(o))
        }.distinctBy { it.url }.take(cap).mapIndexed { i, e -> e.copy(index = i + 1) }
        // With --playlist-end yt-dlp leaves playlist_count empty: a full page means there may be more.
        val total = root.num("playlist_count")?.toInt()
        val truncated = if (total != null) total > entries.size else flat.size >= cap
        return LinkLook.Collection(root.str("title")?.let(::unescapeHtml), site, entries, truncated, thumb(root) ?: entries.firstOrNull()?.thumb, if (site != null && SOUND_SITE.containsMatchIn(site)) "tracks" else "videos")
    }

    /** The best picture up to about 1280 px wide: sharp on a phone, without fetching a poster. */
    private fun thumb(o: JsonObject): String? {
        val list = (o["thumbnails"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
            .filter { t -> t.str("url")?.startsWith("http") == true }
        val sized = list.filter { (it.num("width") ?: 0.0) in 200.0..1300.0 }.maxByOrNull { it.num("width") ?: 0.0 }
        return (sized ?: list.lastOrNull())?.str("url") ?: o.str("thumbnail")
    }

    private val ENTITY = Regex("""&(#x[0-9a-fA-F]+|#[0-9]+|amp|lt|gt|quot|apos|nbsp);""")

    /** Flat listings pass some sites' titles through still escaped ("Arc&#039;teryx"). */
    fun unescapeHtml(s: String): String = ENTITY.replace(s) { m ->
        val e = m.groupValues[1]
        when {
            e.startsWith("#x") -> e.drop(2).toIntOrNull(16)?.let { String(Character.toChars(it)) } ?: m.value
            e.startsWith("#") -> e.drop(1).toIntOrNull()?.let { String(Character.toChars(it)) } ?: m.value
            e == "amp" -> "&"
            e == "lt" -> "<"
            e == "gt" -> ">"
            e == "quot" -> "\""
            e == "apos" -> "'"
            else -> " "
        }
    }

    /** "3 h 05 min", "12:04", "0:42": the summed length of what's picked. */
    fun formatDuration(seconds: Double?): String {
        val s = seconds?.toLong()?.takeIf { it > 0 } ?: return ""
        val h = s / 3600
        val m = (s % 3600) / 60
        val sec = s % 60
        return when {
            h >= 1 && s >= 3 * 3600 -> say(R.string.h_min, h, "%02d".format(java.util.Locale.ROOT, m))
            h >= 1 -> "$h:${"%02d".format(java.util.Locale.ROOT, m)}:${"%02d".format(java.util.Locale.ROOT, sec)}"
            else -> "$m:${"%02d".format(java.util.Locale.ROOT, sec)}"
        }
    }

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull && it.isString }?.contentOrNull?.takeIf { it.isNotBlank() }

    private fun JsonObject.num(key: String): Double? = (this[key] as? JsonPrimitive)?.let { it.doubleOrNull ?: it.longOrNull?.toDouble() }
}

/** The person's pick on the playlist sheet: which entries, as job addresses with their titles. */
data class GroupPick(val groupTitle: String, val entries: List<LinkLook.Entry>)

/** Selection rules for the playlist sheet, kept pure so they're tested without Compose. */
object Selection {
    fun all(entries: List<LinkLook.Entry>): Set<Int> = entries.map { it.index }.toSet()
    /** Flips [entries]; picks outside them (hidden by a filter) stay as they are. */
    fun invert(entries: List<LinkLook.Entry>, picked: Set<Int>): Set<Int> = (picked - all(entries)) + (all(entries) - picked)

    /** Adds the inclusive range [from]..[to] (1-based, either order, clamped) to [picked]. */
    fun range(entries: List<LinkLook.Entry>, picked: Set<Int>, from: Int, to: Int): Set<Int> {
        if (entries.isEmpty()) return picked
        val lo = minOf(from, to).coerceIn(1, entries.size)
        val hi = maxOf(from, to).coerceIn(1, entries.size)
        return picked + (lo..hi)
    }

    /** Entries whose title contains [query] (case ignored); all of them for a blank query. */
    fun filter(entries: List<LinkLook.Entry>, query: String): List<LinkLook.Entry> {
        val q = query.trim()
        return if (q.isEmpty()) entries else entries.filter { (it.title ?: "").contains(q, ignoreCase = true) }
    }
}

/** Titles as they're worth reading in a small tile. */
object Titles {
    private val BREAK = Regex("""\s*[-–—:|]\s+""")

    /**
     * Drops what several titles share at the front, so eleven tiles don't all say "The Non-Essentials - …".
     * Only at a real break, only when at least three share it, and never down to nothing.
     */
    fun short(titles: List<String?>): List<String> {
        val clean = titles.map { SiphonFormatters.cleanTitle(it.orEmpty()) }
        fun fronts(t: String) = BREAK.findAll(t).map { t.substring(0, it.range.first).trim().lowercase() to it.range.last + 1 }.filter { it.first.length >= 4 }
        val count = HashMap<String, Int>()
        clean.forEach { t -> fronts(t).map { it.first }.distinct().forEach { count[it] = (count[it] ?: 0) + 1 } }
        return clean.map { t -> fronts(t).filter { (count[it.first] ?: 0) >= 3 && t.length > it.second }.lastOrNull()?.let { t.substring(it.second).trim() } ?: t }
    }
}
