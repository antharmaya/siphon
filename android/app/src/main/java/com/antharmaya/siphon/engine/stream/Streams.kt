package com.antharmaya.siphon.engine.stream

import com.antharmaya.siphon.engine.Asked
import com.antharmaya.siphon.engine.FileKind
import com.antharmaya.siphon.engine.LocalNetworkRefused
import com.antharmaya.siphon.engine.SegmentedDownloader
import com.antharmaya.siphon.engine.asked
import com.antharmaya.siphon.model.Phone
import com.antharmaya.siphon.model.SiphonPreset
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/** A link that is a stream's own list, HLS or DASH, saved without any other engine. */
class Streams(private val http: OkHttpClient, private val whole: SegmentedDownloader, private val limit: () -> Long = { 0 }) {

    /** Null when [url] isn't a stream's list. [NotOurs] when it is one that is left to the other engines. */
    fun open(url: String, headers: Map<String, String>, asked: Asked, want: Want): Stream? {
        val lists = Lists { u -> get(u, headers, asked) ?: throw NotOurs("The stream's list isn't one") }
        val first = get(url, headers, asked) ?: return null
        return when (FileKind.streamOrListing(first.text.take(1024).toByteArray())) {
            "hls" -> Hls.open(first, want, lists)
            "dash" -> Dash.open(first, want, lists)
            else -> null
        }
    }

    /**
     * [open], for a download that may have been here before. A live stream can be over, and its list gone, by the
     * time the phone is back: what was saved of it then still makes a file.
     */
    fun open(url: String, headers: Map<String, String>, asked: Asked, want: Want, dir: File): Stream? = try {
        open(url, headers, asked, want) ?: StreamFetch.left(dir)
    } catch (e: SegmentedDownloader.HttpStatus) { StreamFetch.left(dir) ?: throw e }

    fun bring(stream: Stream, dir: File, headers: Map<String, String>, asked: Asked, isCancelled: () -> Boolean, finish: () -> Boolean, onLog: (String) -> Unit, onNow: (StreamFetch.Now) -> Unit): StreamFetch.Had =
        StreamFetch(http, whole, limit).bring(stream, dir, headers, asked, isCancelled, finish, onLog, onNow)

    /** A list's text, or null when what is there is too long to be one. */
    private fun get(url: String, headers: Map<String, String>, asked: Asked): Fetched? {
        val q = Request.Builder().url(url).asked(asked)
        headers.forEach { (k, v) -> if (mayCarry(k, url, asked) && !k.equals("Accept-Encoding", true)) q.header(k, v) }
        http.newCall(q.build()).execute().use { r ->
            if (!r.isSuccessful) throw SegmentedDownloader.HttpStatus(r.code, "HTTP ${r.code}")
            val from = r.body.source()
            if (from.request(LONGEST + 1)) return null
            val now = r.header("Date")?.let { runCatching { ZonedDateTime.parse(it, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() }.getOrNull() } ?: System.currentTimeMillis()
            return Fetched(from.readUtf8(), r.request.url.toString(), now)
        }
    }

    companion object {
        private const val LONGEST = 8L shl 20
        private val SHEET = Regex("""^bv\*\[height<=(\d+)]\+ba/""")
        private val PLAIN = Regex("""^(index|master|playlist|manifest|main|chunklist|chunks|stream|live|video|media|hls|dash|prog_index|\d+p?)([_-].*)?$""", RegexOption.IGNORE_CASE)

        /** A sign-in goes to the site it belongs to, wherever a list points. (Cookies: see NetGuard.) */
        internal fun mayCarry(header: String, url: String, asked: Asked) =
            !header.equals("Range", true) && (!header.equals("Authorization", true) || url.toHttpUrlOrNull()?.host == asked.url.toHttpUrlOrNull()?.host)

        /** Whether [dir] holds what an earlier try saved of a live stream. */
        fun left(dir: File) = StreamFetch.left(dir) != null

        /** What a job asks of a stream. Null: it asks for something only yt-dlp does. */
        fun want(preset: SiphonPreset, format: String?, soundOnly: Boolean, more: Boolean, phone: () -> Phone): Want? {
            if (more) return null
            if (soundOnly) return if (format.isNullOrBlank()) Want(soundOnly = true) else null
            if (!format.isNullOrBlank()) return SHEET.find(format)?.let { Want(height = it.groupValues[1].toIntOrNull()) }
            return when (preset) {
                SiphonPreset.FIT -> phone().let { p -> Want(p.height, Regex("^(${p.codecs.joinToString("|")})", RegexOption.IGNORE_CASE), hdr = p.hdr) }
                SiphonPreset.BEST -> Want()
                SiphonPreset.COMPAT -> Want(codecs = Regex("^avc", RegexOption.IGNORE_CASE), hdr = false)
                SiphonPreset.SMALL -> Want(height = 720)
                SiphonPreset.ARCHIVE -> null
            }
        }

        /** What to call it: its own name in the link, unless every stream has that one. Then the folder it is in, or the site. */
        fun name(url: String): String {
            val u = url.toHttpUrlOrNull() ?: return "Stream"
            val said = u.pathSegments.filter { it.isNotBlank() }.map { it.substringBeforeLast('.', it) }.asReversed()
            return said.take(2).firstOrNull { s -> !PLAIN.matches(s) && s.length in 3..80 && s.count { it.isDigit() } * 2 <= s.length }?.replace('_', ' ')?.replace('+', ' ') ?: u.host.removePrefix("www.")
        }
    }
}
