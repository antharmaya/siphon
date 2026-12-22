package com.antharmaya.siphon.engine.stream

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** HTTP Live Streaming playlists, as RFC 8216 and its second edition's draft describe them. */
object Hls {
    private val ATTR = Regex("""([A-Z0-9-]+)=("[^"\r\n]*"|[^,\s]*)""")
    /** Names licence systems go by in KEYFORMAT. */
    private val LICENSED = Regex("streamingkeydelivery|playready|edef8ba9|9a04f079|widevine", RegexOption.IGNORE_CASE)

    private class Variant(val url: String, val q: Quality, val audio: String?)
    private class Sound(val group: String, val url: String?, val main: Boolean, val channels: Int)

    fun open(first: Fetched, want: Want, lists: Lists): Stream {
        val lines = lines(first.text)
        if (lines.none { it.startsWith("#EXT-X-STREAM-INF") }) return single(first.url, first, null, null, want, lists)
        lines.filter { it.startsWith("#EXT-X-SESSION-KEY:") }.forEach { key(attrs(it)) }
        val variants = lines.mapIndexedNotNull { i, l ->
            if (!l.startsWith("#EXT-X-STREAM-INF:")) return@mapIndexedNotNull null
            val a = attrs(l)
            val at = lines.drop(i + 1).firstOrNull { !it.startsWith("#") }?.let { link(first.url, it) } ?: return@mapIndexedNotNull null
            Variant(at, Quality(a["RESOLUTION"]?.substringAfter('x')?.toIntOrNull(), a["BANDWIDTH"]?.toLongOrNull() ?: 0, a["CODECS"], a["VIDEO-RANGE"].let { it == "PQ" || it == "HLG" }), a["AUDIO"])
        }
        val sounds = lines.filter { it.startsWith("#EXT-X-MEDIA:") }.map(::attrs).filter { it["TYPE"] == "AUDIO" }
            .map { Sound(it["GROUP-ID"].orEmpty(), it["URI"]?.let { u -> link(first.url, u) }, it["DEFAULT"] == "YES", it["CHANNELS"]?.substringBefore('/')?.toIntOrNull() ?: 2) }
        // Some lists offer the sound of each quality as a quality of its own.
        val seen = variants.filter { v -> v.q.height != null || v.q.codecs == null || v.q.codecs.split(',').any { VIDEO.containsMatchIn(it.trim()) } }.ifEmpty { variants }
        val pick = want.best(seen) { it.q } ?: throw NotOurs("The list names no stream")
        // Without a link of its own, the sound is inside the picture's pieces.
        val sound = sounds.filter { it.group == pick.audio }.let { g -> g.firstOrNull { it.main } ?: g.firstOrNull() }?.url
        return single(if (want.soundOnly && sound != null) sound else pick.url, null, sound.takeUnless { want.soundOnly }, pick.q.height, want, lists, alone = want.soundOnly && sound != null)
    }

    private fun single(url: String, had: Fetched?, sound: String?, height: Int?, want: Want, lists: Lists, alone: Boolean = false): Stream {
        val list = Playlist(url, lists)
        val now = list.look(had)
        val tracks = listOfNotNull(Track(alone, if (alone) "audio/mp4" else "video/mp4", true, list::read), sound?.let { s -> Track(true, "audio/mp4", true, Playlist(s, lists)::read) })
        return Stream(tracks, !now.ended, if (now.ended) now.pieces.sumOf { it.seconds } else null, height.takeUnless { want.soundOnly })
    }

    /** One track's list. A live one only names the last minutes, so what is wanted of it is settled on the first read. */
    private class Playlist(private val url: String, private val lists: Lists) {
        private var from: Long? = null
        private var last: Long? = null
        private var kept: Media? = null

        fun look(had: Fetched?): Media = media(had ?: lists.get(url)).also { kept = it }

        fun read(after: Long?): Reading {
            val m = kept?.also { kept = null } ?: media(lists.get(url))
            if (from == null) from = if (m.ended || m.growing) Long.MIN_VALUE else after ?: m.pieces.takeLast(3).firstOrNull()?.key ?: 0
            val pieces = m.pieces.filter { it.key >= from!! }
            val moved = pieces.lastOrNull()?.key != last
            last = pieces.lastOrNull()?.key
            return Reading(pieces, m.ended, if (moved) m.target else m.target / 2)
        }
    }

    internal class Media(val pieces: List<Piece>, val ended: Boolean, val growing: Boolean, val target: Double)

    internal fun media(got: Fetched): Media {
        val lines = lines(got.text)
        if (lines.firstOrNull()?.startsWith("#EXTM3U") != true) throw NotOurs("The stream's list isn't one")
        val pieces = mutableListOf<Piece>()
        var number = 0L
        var seconds = 0.0
        var target = 6.0
        var head: Place? = null
        var range: Pair<Long, Long?>? = null
        var next = 0L; var nextOf = ""
        var cut = 0
        var gap = false; var ended = false; var growing = false
        for (l in lines) {
            when {
                l.startsWith("#EXTINF:") -> seconds = l.substringAfter(':').substringBefore(',').trim().toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0 } ?: 0.0
                l.startsWith("#EXT-X-TARGETDURATION:") -> target = l.substringAfter(':').trim().toDoubleOrNull()?.coerceIn(1.0, 60.0) ?: target
                l.startsWith("#EXT-X-MEDIA-SEQUENCE:") -> number = l.substringAfter(':').trim().toLongOrNull() ?: 0
                l.startsWith("#EXT-X-BYTERANGE:") -> range = range(l.substringAfter(':'))
                l.startsWith("#EXT-X-MAP:") -> attrs(l).let { a -> head = a["URI"]?.let { u -> val r = a["BYTERANGE"]?.let(::range); Place(link(got.url, u), r?.second ?: 0, r?.first) } }
                l.startsWith("#EXT-X-KEY:") -> key(attrs(l))
                l.startsWith("#EXT-X-DISCONTINUITY-SEQUENCE:") -> cut = l.substringAfter(':').trim().toIntOrNull() ?: 0
                l == "#EXT-X-DISCONTINUITY" -> cut++
                l == "#EXT-X-GAP" -> gap = true
                l == "#EXT-X-ENDLIST" -> ended = true
                l == "#EXT-X-I-FRAMES-ONLY" -> throw NotOurs("The list holds stills only")
                l.startsWith("#EXT-X-PLAYLIST-TYPE:") -> growing = l.endsWith("EVENT")
                l.startsWith("#EXT-X-SKIP") -> throw NotOurs("The list leaves pieces out")
                !l.startsWith("#") -> {
                    if (pieces.size >= MOST_PIECES) throw NotOurs("The list has no end")
                    val at = link(got.url, l)
                    val r = range
                    // A range without a start begins where the one before it ended.
                    val from = r?.let { it.second ?: if (nextOf == at) next else 0 } ?: 0
                    if (r != null) { next = from + r.first; nextOf = at }
                    pieces += Piece(number++, Place(at, from, r?.first), seconds, head, here = !gap, cut = cut)
                    range = null; gap = false; seconds = 0.0
                }
            }
        }
        return Media(pieces, ended, growing, target)
    }

    private fun range(s: String): Pair<Long, Long?>? {
        val n = s.trim().trim('"').split('@')
        val size = n[0].toLongOrNull()?.takeIf { it > 0 } ?: throw NotOurs("The list has a range that makes no sense")
        return size to n.getOrNull(1)?.toLongOrNull()
    }

    /** Pieces are open, or not ours: scrambled ones go to the engines that know them, licensed ones to nobody. */
    private fun key(a: Map<String, String>) {
        if (a["METHOD"] == null || a["METHOD"] == "NONE") return
        if (LICENSED.containsMatchIn(a["KEYFORMAT"].orEmpty()) || a["URI"].orEmpty().startsWith("skd:")) throw Protected()
        throw NotOurs("The stream's pieces are scrambled")
    }

    /** Lines that say something, with the list's own names (EXT-X-DEFINE) put in. */
    private fun lines(text: String): List<String> {
        val all = text.removePrefix("\uFEFF").lineSequence().map { it.trim() }.filter { it.isNotEmpty() && (!it.startsWith("#") || it.startsWith("#EXT")) }.toList()
        val names = all.filter { it.startsWith("#EXT-X-DEFINE:") }.map(::attrs).mapNotNull { a -> a["NAME"]?.let { it to (a["VALUE"] ?: throw NotOurs("The list needs a name from elsewhere")) } }
        if (all.any { it.startsWith("#EXT-X-DEFINE:") && "NAME=" !in it }) throw NotOurs("The list needs a name from elsewhere")
        return if (names.isEmpty()) all else all.map { l -> names.fold(l) { s, (n, v) -> s.replace("{\$$n}", v) } }
    }

    internal fun attrs(line: String): Map<String, String> = ATTR.findAll(line.substringAfter(':')).associate { it.groupValues[1] to it.groupValues[2].trim('"') }
}

/** [ref] as the page at [base] means it; only the web's own kinds of address. */
internal fun link(base: String, ref: String): String = base.toHttpUrlOrNull()?.resolve(ref.trim())?.toString() ?: throw NotOurs("The stream names an address that isn't one")
