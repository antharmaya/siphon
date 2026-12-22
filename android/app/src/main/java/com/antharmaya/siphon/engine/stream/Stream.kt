package com.antharmaya.siphon.engine.stream

import java.io.IOException

/** Bytes at an address: all of them, or [size] from [from] on. */
data class Place(val url: String, val from: Long = 0, val size: Long? = null) { val whole get() = from == 0L && size == null }

/**
 * One piece of a track. [key] says where it belongs: it only grows along a track, and stays the same each time
 * the list is read. [shift] is what to add to the times inside it. [here] is false when the list itself says the
 * piece is missing. [cut] counts how often the stream started a new clock before it, as around an advert.
 */
class Piece(val key: Long, val at: Place, val seconds: Double, val head: Place? = null, val shift: Double = 0.0, val here: Boolean = true, val cut: Int = 0)

/** A list as it stands now. [ended]: nothing more will come. [again]: seconds until it is worth asking again. */
class Reading(val pieces: List<Piece>, val ended: Boolean, val again: Double = 2.0)

/**
 * One track to bring: the picture (often with its sound), or a sound of its own. [read] gives its list,
 * fresh each time; a live one from the newest pieces on, or from right after the piece named.
 */
class Track(val sound: Boolean, val mime: String, /** Keys number the pieces; otherwise they are thousandths of a second. */ val counted: Boolean, val read: (after: Long?) -> Reading)

/** What was chosen of a stream. [seconds] is its length, unknown while it is live. */
class Stream(val tracks: List<Track>, val live: Boolean, val seconds: Double?, val height: Int?)

/** What to choose: nothing taller than [height] and only [codecs], when anything fits; the sound alone for [soundOnly]. */
class Want(val height: Int? = null, val codecs: Regex? = null, val soundOnly: Boolean = false, val hdr: Boolean = true)

/** One quality on offer. */
internal class Quality(val height: Int?, val bits: Long, val codecs: String?, val hdr: Boolean = false)

/** The stream asks for a key that only a licence server gives. */
class Protected : IOException("This one only plays in the site's own app or player")

/** A stream this reader leaves to the other engines. */
class NotOurs(why: String) : IOException(why)

/** Reads a list's text; [Fetched.now] is the server's own clock. */
fun interface Lists { fun get(url: String): Fetched }
class Fetched(val text: String, val url: String, val now: Long)

internal const val MOST_PIECES = 100_000

/** The best of [all] for what is wanted: what plays before what is sharp, and something rather than nothing. */
internal fun <T> Want.best(all: List<T>, of: (T) -> Quality): T? {
    if (soundOnly) return all.minByOrNull { of(it).bits }
    fun plays(q: Quality): Boolean {
        val names = q.codecs?.split(',')?.map { it.trim() } ?: return true
        // Cinema sound is only for a list that has no other: "the best" is no use when it is silent.
        return names.none { SURROUND.containsMatchIn(it) } && (codecs == null || names.filter { VIDEO.containsMatchIn(it) }.let { v -> v.isEmpty() || v.all { codecs.containsMatchIn(it) } })
    }
    val fit = all.filter { plays(of(it)) && (hdr || !of(it).hdr) }.ifEmpty { all.filter { hdr || !of(it).hdr } }.ifEmpty { all }
    val low = fit.filter { val h = of(it).height; height == null || h == null || h <= height }
    return if (low.isEmpty()) fit.minWithOrNull(compareBy({ of(it).height ?: 0 }, { -of(it).bits })) else low.maxWithOrNull(compareBy({ of(it).height ?: 0 }, { of(it).bits }))
}

/** Sound made for a cinema at home, which few phones play. */
internal val SURROUND = Regex("^(ac-3|ec-3|ac-4|dts)", RegexOption.IGNORE_CASE)
internal val VIDEO = Regex("^(avc|h264|hev|hvc|h265|vp0?[89]|av01|dvh|dva|mp4v)", RegexOption.IGNORE_CASE)
