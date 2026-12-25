package com.antharmaya.siphon.model

/**
 * Which pieces of a post a job is for, written as one format value: "page-pictures" is all of
 * them, "page-pictures:1,3" the first and third. [kind] says how they were listed.
 */
object Picks {
    const val X = "x-all"
    /** Only in downloads from before 0.6.3. */
    const val GALLERY = "gallery"
    const val PAGE = "page-pictures"
    /** Files of one torrent: they arrive together, so they are one download. */
    const val TORRENT = "torrent"
    /** A post read through its site's own open format (engine/open). */
    const val OPEN = "open-post"
    /** What the in-app browser wrote down while a page played it (engine/page). */
    const val RECORDED = "recorded"
    /** A song: just the sound, with its name, artist and cover put inside. */
    const val SONG = "song"
    /** A song named by a service that plays it only in its own app: the person said to take it from where it is open. */
    const val SONG_BEST = "song-best"

    /** One thing of an album: [LocalJobRecord.url] is its own page, and the file is got from there. "item:2" is a picture. */
    const val ITEM = "item"
    fun item(kind: String) = if (kind == "song") SONG_BEST else if (kind == "picture") "$ITEM:2" else "$ITEM:1"

    /** A page kept to read (engine/page/KeepPage): "keep-page:1" a PDF, ":2" Markdown, ":3" one tall picture. */
    const val KEEP = "keep-page"
    /** The same, kept from Siphon's browser with what the person signed in to there. */
    const val KEEP_SIGNED = "keep-signed"
    fun keep(what: Int, signedIn: Boolean = false) = "${if (signedIn) KEEP_SIGNED else KEEP}:$what"
    fun keeps(format: String?) = kind(format).let { it == KEEP || it == KEEP_SIGNED }

    fun tag(kind: String, chosen: Collection<Int>? = null): String = if (chosen.isNullOrEmpty()) kind else kind + ":" + chosen.sorted().joinToString(",")
    fun kind(format: String?): String? = format?.substringBefore(':')?.takeIf { it == X || it == GALLERY || it == PAGE || it == TORRENT || it == OPEN || it == RECORDED || it == SONG || it == SONG_BEST || it == ITEM || it == KEEP || it == KEEP_SIGNED }
    fun chosen(format: String?): List<Int>? = format?.substringAfter(':', "")?.split(',')?.mapNotNull { it.toIntOrNull()?.takeIf { n -> n > 0 } }?.takeIf { it.isNotEmpty() }

    /** The chosen ones of [all], in their own order; all of them when nothing was singled out. */
    fun <T> of(format: String?, all: List<T>): List<T> = chosen(format)?.let { c -> all.filterIndexed { i, _ -> i + 1 in c } } ?: all
}
