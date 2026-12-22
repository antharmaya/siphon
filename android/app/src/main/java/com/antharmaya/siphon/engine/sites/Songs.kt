package com.antharmaya.siphon.engine.sites

import com.antharmaya.siphon.model.LinkLooks
import com.antharmaya.siphon.model.SiphonFormatters
import kotlin.math.abs
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** A song, as a music service's own public page names it. */
data class Song(val title: String, val artist: String, val seconds: Double? = null, val cover: String? = null) {
    val name: String get() = if (artist.isEmpty()) title else "$artist - $title"
}

/** The same song in an open place: who put it there and how long it runs. */
data class Copy(val url: String, val title: String, val by: String?, val seconds: Double?, val verified: Boolean, val picture: String?)

/**
 * Links to a song on a service that plays it only in its own app. The page still says which song it is,
 * and most songs are also published in the open by the people who made them: those are found and offered.
 */
object Songs {
    fun knows(url: String): Boolean = url.toHttpUrlOrNull()?.let(::known) ?: false

    private fun known(u: HttpUrl): Boolean = when {
        u.host == "open.spotify.com" -> "track" in u.parts
        u.host == "spotify.link" -> true
        u.host == "music.apple.com" -> u.queryParameter("i") != null || "song" in u.parts
        u.host == "tidal.com" || u.host == "listen.tidal.com" -> "track" in u.parts
        u.host == "www.deezer.com" || u.host == "deezer.com" -> "track" in u.parts
        else -> false
    }

    fun read(url: String, web: Web): Song? {
        val u = url.toHttpUrlOrNull()?.takeIf(::known) ?: return null
        if (u.host.endsWith("deezer.com")) return web.text("https://api.deezer.com/track/${u.parts.last()}").json().let { j ->
            Song(j["title"].str ?: return null, j["artist"]["name"].str.orEmpty(), j["duration"].long?.toDouble(), j["album"]["cover_xl"].str ?: j["album"]["cover_big"].str)
        }
        return parse(web.text(url) ?: return null)
    }

    private val META = Regex("""<meta\b[^>]*>""", RegexOption.IGNORE_CASE)
    private val NAME = Regex("""(?:property|name)\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
    private val CONTENT = Regex("""content\s*=\s*(?:"([^"]*)"|'([^']*)')""", RegexOption.IGNORE_CASE)
    private val ON_APPLE = Regex("""^(.+) by (.+?) on Apple[\s\u00A0]Music$""")
    private val LONG = Regex("""Duration:?\s*(?:(\d+):)?(\d+):(\d\d)""")

    internal fun parse(html: String): Song? {
        val m = HashMap<String, String>()
        META.findAll(html).forEach { t -> val k = NAME.find(t.value)?.groupValues?.get(1)?.lowercase() ?: return@forEach; CONTENT.find(t.value)?.let { c -> m.putIfAbsent(k, LinkLooks.unescapeHtml(c.groupValues[1].ifEmpty { c.groupValues[2] }).trim()) } }
        if (m["og:type"]?.startsWith("music.song") != true) return null
        val said = m["og:title"]?.takeIf { it.isNotEmpty() } ?: return null
        val seconds = m["music:duration"]?.toDoubleOrNull() ?: listOfNotNull(m["description"], m["og:description"]).firstNotNullOfOrNull { LONG.find(it) }?.let { d -> d.groupValues[1].ifEmpty { "0" }.toInt() * 3600.0 + d.groupValues[2].toInt() * 60 + d.groupValues[3].toInt() }
        val apple = ON_APPLE.find(said)
        val by = m["music:musician_description"] ?: apple?.groupValues?.get(2) ?: m["og:description"]?.takeIf { " · " in it }?.substringBefore(" · ")
        return when {
            apple != null -> Song(apple.groupValues[1], by!!, seconds, m["og:image"])
            by != null -> Song(said, by, seconds, m["og:image"])
            " - " in said -> Song(said.substringAfter(" - "), said.substringBefore(" - "), seconds, m["og:image"]) // "Artist - Title"
            else -> Song(said, "", seconds, m["og:image"])
        }
    }

    /** What makes a recording another one than the song itself, unless the song's own name says it. */
    private val OTHER = listOf("live", "cover", "karaoke", "remix", "instrumental", "sped up", "slowed", "reverb", "8d", "reaction", "tutorial", "lesson", "mashup", "nightcore", "acoustic", "1 hour", "10 hours", "loop", "demo", "concert")
    private val PLAIN = Regex("""[^\p{L}\p{N}]+""")
    private fun plain(s: String) = " " + PLAIN.replace(s.lowercase(), " ").trim() + " "

    /** The best copies first: the same length, the same name, by the artist. What is clearly another recording goes last, and the wildly wrong is left out. */
    fun rank(song: Song, found: List<Copy>): List<Copy> {
        val title = plain(song.title.substringBefore(" (").substringBefore(" - "))
        val whole = plain(song.name)
        val artist = plain(song.artist.substringBefore(","))
        fun worth(c: Copy): Double {
            val t = plain(c.title)
            val by = plain(c.by.orEmpty())
            var w = 0.0
            if (title in t) w += 3
            if (artist.isNotBlank() && artist in t) w += 1.5
            if (artist.isNotBlank() && artist in by) w += 2.5 // put there by who made it, or their label
            if (artist.isNotBlank() && by.trim().removeSuffix(" topic").removeSuffix("vevo").trim() == artist.trim()) w += 2
            if (c.verified) w += .5
            if (song.seconds != null && c.seconds != null) w += abs(song.seconds - c.seconds).let { d -> if (d <= 3) 3.0 else if (d <= 12) 1.5 else if (d <= 40) 0.0 else -3.0 }
            OTHER.forEach { o -> if (" $o " in t && " $o " !in whole) w -= 2.5 else if (" $o " in whole && " $o " !in t) w -= 5 }
            return w
        }
        return found.distinctBy { it.url }.map { it to worth(it) }.filter { (c, w) -> w > 0 || title in plain(c.title) && w > -3 }.sortedByDescending { it.second }.map { it.first }
    }

    /** The same video where it is open: the whole name and the same length, or nothing. A near miss is another video. */
    fun same(title: String, seconds: Double, found: List<Copy>): Copy? {
        val words = plain(title).trim().split(' ').filter { it.isNotEmpty() }.toSet()
        if (words.size < 2) return null
        return found.filter { c -> c.seconds != null && abs(c.seconds - seconds) <= maxOf(2.0, seconds * .01) && plain(c.title).trim().split(' ').containsAll(words) }
            .minWithOrNull(compareBy({ !it.verified }, { abs((it.seconds ?: 0.0) - seconds) }))
    }

    /** Reads `yt-dlp --flat-playlist -J "ytsearchN:…"`. */
    fun copies(out: String): List<Copy> = out.json()["entries"].list.mapNotNull { e ->
        Copy(e["url"].str?.takeIf { it.startsWith("http") } ?: return@mapNotNull null, e["title"].str ?: return@mapNotNull null, e["channel"].str ?: e["uploader"].str, e["duration"].str?.toDoubleOrNull(), e["channel_is_verified"].str == "true", e["thumbnails"].list.lastOrNull()["url"].str)
    }

    fun fileName(song: String): String = SiphonFormatters.sanitizeFilename(song).take(140).trim()
}
