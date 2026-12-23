package com.antharmaya.siphon.engine.sites

import com.antharmaya.siphon.model.LinkLooks
import com.antharmaya.siphon.model.SiphonFormatters
import kotlin.math.abs
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** A song, as a music service's own public page names it. */
data class Song(val title: String, val artist: String, val seconds: Double? = null, val cover: String? = null, /** Its own page. */ val page: String? = null, val album: String? = null, val number: Int? = null) {
    val name: String get() = if (artist.isEmpty()) title else "$artist - $title"
}

/** A playlist, an album or an artist's best known. [said]: how many the service says there are, which can be more than it shows. */
data class SongList(val title: String, val songs: List<Song>, val said: Int, val cover: String?, val site: String)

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

    /** The kind and name of a list a link leads to: Spotify's and Deezer's say what is in them without an account. */
    private fun list(u: HttpUrl): Pair<String, String>? {
        val at = u.parts.indexOfFirst { it == "playlist" || it == "album" || it == "artist" && u.host == "open.spotify.com" }
        val name = u.parts.getOrNull(at + 1).takeIf { at >= 0 } ?: return null
        return if (u.host in SPOTIFY_DEEZER && name.all { it.isLetterOrDigit() }) u.parts[at] to name else null
    }

    fun knowsList(url: String): Boolean = url.toHttpUrlOrNull()?.let(::list) != null

    fun readList(url: String, web: Web): SongList? {
        val u = url.toHttpUrlOrNull() ?: return null
        val (kind, name) = list(u) ?: return null
        if (u.host.endsWith("deezer.com")) {
            val j = web.text("https://api.deezer.com/$kind/$name").json()
            val title = j["title"].str ?: return null
            val songs = j["tracks"]["data"].list.mapIndexedNotNull { i, t -> Song(t["title"].str ?: return@mapIndexedNotNull null, t["artist"]["name"].str.orEmpty(), t["duration"].long?.toDouble(), t["album"]["cover_xl"].str ?: j["cover_xl"].str, t["id"].str?.let { "https://www.deezer.com/track/$it" }, title.takeIf { kind == "album" }, i + 1) }
            return SongList(title, songs.ifEmpty { return null }, j["nb_tracks"].long?.toInt() ?: songs.size, j["cover_xl"].str ?: j["picture_xl"].str, "Deezer")
        }
        val got = parseList(web.text("https://open.spotify.com/embed/$kind/$name")) ?: return null
        // The player names a hundred at most; the page says how many there are.
        if (kind != "playlist" || got.songs.size < 100) return got
        val said = COUNT.find(web.text("https://open.spotify.com/playlist/$name").orEmpty())?.groupValues?.get(1)?.toIntOrNull()
        return got.copy(said = maxOf(got.said, said ?: 0))
    }

    private val SPOTIFY_DEEZER = setOf("open.spotify.com", "www.deezer.com", "deezer.com")
    private val COUNT = Regex(""""music:song_count"[^>]*content="(\d+)"""")
    private val STATE = Regex("""<script id="__NEXT_DATA__"[^>]*>(.*?)</script>""", RegexOption.DOT_MATCHES_ALL)

    private fun player(page: String?) = STATE.find(page.orEmpty())?.groupValues?.get(1).json()["props"]["pageProps"]["state"]["data"]["entity"]
    private fun picture(e: kotlinx.serialization.json.JsonElement?): String? = (e["visualIdentity"]["image"].list.map { it["maxHeight"].long to it["url"].str } + e["coverArt"]["sources"].list.map { it["height"].long to it["url"].str }).maxByOrNull { it.first ?: 0 }?.second

    /** The songs of a list, from the player its service gives to every web page. */
    internal fun parseList(page: String?): SongList? {
        val e = player(page)
        val title = e["name"].str ?: "Songs"
        val album = title.takeIf { e["type"].str == "album" }
        val cover = picture(e)
        val songs = e["trackList"].list.filter { (it["entityType"].str ?: "track") == "track" }.mapIndexedNotNull { i, t ->
            Song(t["title"].str ?: return@mapIndexedNotNull null, t["subtitle"].str.orEmpty().replace('\u00a0', ' '), t["duration"].long?.takeIf { it > 0 }?.let { it / 1000.0 }, cover.takeIf { album != null }, t["uri"].str?.substringAfterLast(':')?.let { "https://open.spotify.com/track/$it" }, album, i + 1)
        }
        return if (songs.isEmpty()) null else SongList(title, songs, songs.size, cover, "Spotify")
    }

    /** A song of a list with the cover the list didn't give. */
    fun covered(song: Song, web: Web): Song = if (song.cover != null || song.page == null || "spotify" !in song.page) song else song.copy(cover = picture(player(web.text(song.page.replace(".com/track/", ".com/embed/track/")))))

    /** The service's name, as people say it. */
    fun service(url: String): String = url.toHttpUrlOrNull()?.host.orEmpty().let { h -> when { "spotify" in h -> "Spotify"; "apple" in h -> "Apple Music"; "tidal" in h -> "Tidal"; "deezer" in h -> "Deezer"; else -> "This service" } }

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

    /** A recording as a music catalogue lists it, handed in by its label. */
    data class Published(val url: String, val title: String, val artists: List<String>, val by: String?, val seconds: Double?, val album: String?, val picture: String?) {
        val copy get() = Copy(url, title, by, seconds, true, picture)
    }

    /** Where to ask for the recordings of a song. */
    fun catalogue(song: Song): String = "https://music.youtube.com/search?q=${enc("${song.artist} ${song.title}")}#songs"

    /** Reads `yt-dlp --dump-json`: one recording on a line. */
    fun published(out: String): List<Published> = out.lineSequence().mapNotNull { l ->
        val e = l.takeIf { it.startsWith("{") }.json()
        Published(e["webpage_url"].str ?: return@mapNotNull null, e["track"].str ?: e["title"].str ?: return@mapNotNull null, e["artists"].list.mapNotNull { it.str }, e["channel"].str, e["duration"].str?.toDoubleOrNull(), e["album"].str, e["thumbnail"].str)
    }.toList()

    /** Whether a published recording is this one: its length, its name, and one of its artists. */
    fun isIt(song: Song, p: Published): Boolean {
        if (p.seconds == null || song.seconds != null && abs(song.seconds - p.seconds) > 3) return false
        val said = plain(p.title)
        val whole = plain(song.name)
        if (plain(song.title.substringBefore(" (").substringBefore(" - ")) !in said || OTHER.any { o -> (" $o " in said) != (" $o " in whole) }) return false
        val by = plain((p.artists + p.by.orEmpty()).joinToString(" "))
        return song.artist.isEmpty() || song.artist.split(',').map(::plain).any { it.isNotBlank() && it in by }
    }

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
