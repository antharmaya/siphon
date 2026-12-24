package com.antharmaya.siphon.engine.stream

/**
 * A part of a stream, "1:20-2:05": only the pieces it lies in are fetched, then what is too much at both ends goes.
 * [from] and [to] are seconds; [to] is null for "until the end".
 */
class Cut(val from: Double, val to: Double?) {
    /** Where the first fetched piece begins, once [of] has been read. */
    var begins = 0.0
        private set

    /** [stream] with nothing but this part of it. */
    fun of(stream: Stream): Stream {
        if (stream.live) throw NotOurs("A part of a live stream")
        val starts = ArrayList<Double>()
        val tracks = stream.tracks.map { t ->
            var at = 0.0
            val here = t.read(null).pieces.filter { p -> val s = at; at += p.seconds; (at > from + EDGE && (to == null || s < to - EDGE)).also { if (it && starts.size <= stream.tracks.indexOf(t)) starts += s } }
            if (here.isEmpty()) throw NotOurs("That part isn't in the stream")
            here
        }
        begins = starts.min()
        return Stream(stream.tracks.mapIndexed { i, t -> Track(t.sound, t.mime, t.counted) { after -> Reading(tracks[i].filter { after == null || it.key > after }, true) } }, false, tracks[0].sumOf { it.seconds }, stream.height)
    }

    /** [plan] with a last step that takes the ends off. Nothing is encoded again, so it begins at the whole picture before. */
    fun after(plan: StreamJoin.Plan): StreamJoin.Plan {
        val out = java.io.File(plan.out.parentFile, "cut." + plan.out.extension)
        val skip = (from - begins).coerceAtLeast(0.0)
        fun n(s: Double) = "%.3f".format(java.util.Locale.ROOT, s)
        return StreamJoin.Plan(plan.steps + listOf(listOf("-hide_banner", "-loglevel", "error", "-nostdin", "-y") + (if (skip > EDGE) listOf("-ss", n(skip)) else emptyList()) + listOf("-i", plan.out.path) +
            (to?.let { listOf("-t", n(it - from)) } ?: emptyList()) + listOf("-map", "0", "-c", "copy", "-avoid_negative_ts", "make_zero") + (if (out.extension in setOf("mp4", "m4a")) listOf("-movflags", "+faststart") else emptyList()) + out.path), out)
    }

    companion object {
        private const val EDGE = .02

        /** Null when it isn't one plain part; those are left to yt-dlp, which knows more ways to say it. */
        fun read(said: String?): Cut? {
            val (a, b) = Regex("""^\*?\s*([\d:.]*)\s*-\s*([\d:.]*|inf)$""").find(said?.trim() ?: return null)?.destructured ?: return null
            val from = if (a.isEmpty()) 0.0 else seconds(a) ?: return null
            val to = if (b.isEmpty() || b == "inf") null else seconds(b) ?: return null
            return if (to != null && to <= from) null else Cut(from, to)
        }

        private fun seconds(s: String): Double? = s.split(':').takeIf { it.size <= 3 }?.map { it.toDoubleOrNull() ?: return null }?.fold(0.0) { all, x -> all * 60 + x }
    }
}
