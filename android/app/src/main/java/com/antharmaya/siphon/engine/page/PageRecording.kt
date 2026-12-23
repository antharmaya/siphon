package com.antharmaya.siphon.engine.page

import com.antharmaya.siphon.R
import com.antharmaya.siphon.model.say
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.Base64

/**
 * What a page plays from memory, written down as it comes. Fed by a page nobody vouches for: names are only
 * looked up, never used as file names, and both the size and the number of tracks have an end.
 */
class PageRecording(val dir: File, private val free: () -> Long = { dir.usableSpace }) {
    class Track(val file: File, val media: String, val mime: String, val whole: Long?) {
        internal val out = FileOutputStream(file, true).buffered(1 shl 16)
        val marks = mutableListOf<Mark>()
        var size = 0L
            internal set
    }

    /** Where the page's player is: [at] of [length] seconds (0 when it doesn't say, as for a live stream). */
    class Place(val at: Double, val length: Double, val ended: Boolean)

    private val tracks = LinkedHashMap<String, Track>()
    private val places = LinkedHashMap<String, Place>()
    private var closed = false

    var size = 0L
        private set
    var locked = false
        private set
    /** Why no more is written, in words for the person. */
    var full: String? = null
        private set

    init { dir.mkdirs() }

    val open: Boolean @Synchronized get() = !closed && !locked && full == null

    /** The place of the longest video: an advert before it is shorter. */
    val place: Place? @Synchronized get() = places.values.maxByOrNull { it.length }

    @Synchronized
    fun track(id: String, media: String, mime: String, whole: Long? = null) {
        if (!open || id in tracks || tracks.size >= TRACKS || id.length > 40 || media.length > 40) return
        val clean = mime.filter { it in ' '..'~' }.take(120)
        tracks[id] = Track(File(dir, "${tracks.size}$RAW"), media, clean, whole)
    }

    /** Bytes in the order the player took them. [fresh]: they begin an append, whose times are moved by [shift] seconds. */
    @Synchronized
    fun bytes(id: String, shift: Double, fresh: Boolean, base64: String) {
        val t = tracks[id] ?: return
        if (!open || base64.length > PIECE) return
        val data = try { Base64.getDecoder().decode(base64) } catch (_: IllegalArgumentException) { return }
        if (size + data.size > MOST) { full = say(R.string.err_too_long); return }
        if (size / CHECK != (size + data.size) / CHECK && free() < SPARE) { full = say(R.string.err_almost_full); return }
        if (fresh) t.marks += Mark(t.size, shift.takeIf { it.isFinite() } ?: 0.0)
        try { t.out.write(data) } catch (e: IOException) { full = say(R.string.err_write); return }
        t.size += data.size
        size += data.size
    }

    @Synchronized
    fun place(media: String, at: Double, length: Double, ended: Boolean) {
        if (!open || media.length > 40 || (media !in places && places.size >= TRACKS)) return
        fun Double.sane() = if (isFinite() && this in 0.0..1e7) this else 0.0
        places[media] = Place(at.sane(), length.sane(), ended)
    }

    /** The page asked for a key: this video is copy-protected, and nothing of it is kept. */
    @Synchronized
    fun lock() { if (closed) return; locked = true; drop() }

    /** Ends it and leaves what a later run needs beside the bytes. False when there is nothing to save. */
    @Synchronized
    fun finish(): Boolean {
        if (closed || locked) return false
        closed = true
        tracks.values.forEach { runCatching { it.out.close() } }
        val some = tracks.values.filter { it.size > 0 }
        some.forEach { t ->
            about(File(dir, t.file.name.removeSuffix(RAW) + ABOUT), t.media, t.mime, places[t.media]?.length ?: 0.0, t.marks, t.whole)
        }
        if (some.isEmpty()) dir.deleteRecursively()
        return some.isNotEmpty()
    }

    @Synchronized
    fun drop() {
        closed = true
        tracks.values.forEach { runCatching { it.out.close() } }
        dir.deleteRecursively()
    }

    companion object {
        internal const val RAW = ".raw"
        internal const val ABOUT = ".about"

        /** What [PageJoin] needs to know of a track, beside its bytes. */
        internal fun about(file: File, media: String, mime: String, length: Double, marks: List<Mark>, whole: Long? = null) = file.printWriter().use { w ->
            w.println(media); w.println(mime); w.println(length); w.println(whole ?: -1L)
            marks.forEach { w.println("${it.at} ${it.shift}") }
        }

        private const val TRACKS = 40
        private const val PIECE = 1 shl 20
        private const val MOST = 8L shl 30
        private const val SPARE = 400L shl 20
        private const val CHECK = 16L shl 20
    }
}
