package com.antharmaya.siphon.engine

import com.antharmaya.siphon.model.SniffedMedia
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * What a captured item offers before anyone downloads it: the qualities in an HLS master or a
 * DASH manifest, the size of a plain file, and the format, for the sniffer's quality sheet.
 * Reads at most a manifest and one media playlist (or one HEAD); never the media itself.
 */
object CaptureInspector {

    /** One row of the quality sheet. [formatSelector] is a yt-dlp `-f` value, null for a plain file. */
    data class Choice(
        val label: String,
        val height: Int?,
        val bandwidth: Long?,
        val sizeBytes: Long?,
        val format: String,
        val formatSelector: String?,
        val audioOnly: Boolean = false,
    )

    data class Details(
        val media: SniffedMedia,
        val format: String,
        val durationSec: Double?,
        val sizeBytes: Long?,
        val choices: List<Choice>,
    ) {
        /** The size to show for the item as a whole: a plain file's own size, else the best quality's estimate; none when it can't be true. */
        val bestSize: Long? get() = Sizes.believable(sizeBytes ?: choices.firstOrNull()?.sizeBytes, durationSec)
    }

    data class HlsVariant(val uri: String, val bandwidth: Long?, val width: Int?, val height: Int?, val codecs: String?)

    data class DashRep(val height: Int?, val bandwidth: Long?, val mimeType: String?, val codecs: String?)

    /** Checked like every other: these addresses come from a page, and are read before anyone presses anything. */
    internal val client = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()
        .guarded()

    /** What the page's player was given: named by the page, and the sign-in belongs to its own host. */
    private fun askedFor(media: SniffedMedia) = Asked(media.headers.entries.firstOrNull { it.key.equals("Referer", true) }?.value ?: media.url, media.url)

    private const val MAX_MANIFEST_BYTES = 2L * 1024 * 1024

    /** yt-dlp selector for "this height or the nearest below it, with sound". */
    fun selectorForHeight(height: Int): String = "bv*[height<=$height]+ba/b[height<=$height]/b"

    const val AUDIO_SELECTOR = "ba/b"

    fun inspect(media: SniffedMedia, http: OkHttpClient = client): Details {
        val format = formatOf(media)
        return runCatching {
            when (media.kind) {
                "hls" -> inspectHls(media, format, http)
                "dash" -> inspectDash(media, format, http)
                "blob-hint", "page" -> Details(media, format, null, null, emptyList())
                else -> inspectFile(media, format, http)
            }
        }.getOrElse { Details(media, format, null, media.sizeBytes, emptyList()) }
    }

    private fun inspectHls(media: SniffedMedia, format: String, http: OkHttpClient): Details {
        val text = fetchText(media.url, media.headers, http, askedFor(media)) ?: return Details(media, format, null, null, emptyList())
        if (!text.contains("#EXT-X-STREAM-INF")) {
            // Already a single media playlist: one quality, its length from the segments.
            val dur = hlsDuration(text)
            return Details(media, format, dur, null, listOf(Choice("Original", null, null, null, format, null)))
        }
        val variants = parseHlsMaster(text, media.url).distinctBy { it.height to it.bandwidth }
        val firstMedia = variants.firstOrNull()?.uri
        val dur = firstMedia?.let { fetchText(it, media.headers, http, Asked(media.url)) }?.let(::hlsDuration)
        val choices = variants
            .sortedWith(compareByDescending<HlsVariant> { it.height ?: 0 }.thenByDescending { it.bandwidth ?: 0 })
            .map { v ->
                Choice(
                    label = v.height?.let { "${it}p" } ?: v.bandwidth?.let { "${it / 1000} kbps" } ?: "Stream",
                    height = v.height,
                    bandwidth = v.bandwidth,
                    sizeBytes = estimateSize(v.bandwidth, dur),
                    format = formatFromCodecs(v.codecs) ?: format,
                    formatSelector = v.height?.let(::selectorForHeight),
                )
            }
        return Details(media, format, dur, null, withAudioChoice(choices))
    }

    private fun inspectDash(media: SniffedMedia, format: String, http: OkHttpClient): Details {
        val text = fetchText(media.url, media.headers, http, askedFor(media)) ?: return Details(media, format, null, null, emptyList())
        val dur = dashDuration(text)
        val reps = parseDash(text)
        val video = reps.filter { (it.mimeType ?: "").startsWith("video") || it.height != null }
            .distinctBy { it.height }
            .sortedByDescending { it.height ?: 0 }
        val audioBandwidth = reps.filter { (it.mimeType ?: "").startsWith("audio") }.maxOfOrNull { it.bandwidth ?: 0 }
        val choices = video.map { r ->
            val total = (r.bandwidth ?: 0) + (audioBandwidth ?: 0)
            Choice(
                label = r.height?.let { "${it}p" } ?: "Stream",
                height = r.height,
                bandwidth = r.bandwidth,
                sizeBytes = estimateSize(total.takeIf { it > 0 }, dur),
                format = formatFromCodecs(r.codecs) ?: format,
                formatSelector = r.height?.let(::selectorForHeight),
            )
        }
        return Details(media, format, dur, null, withAudioChoice(choices))
    }

    private fun inspectFile(media: SniffedMedia, format: String, http: OkHttpClient): Details {
        val size = Sizes.believable(media.sizeBytes ?: headSize(media, http) ?: rangeSize(media, http), null)
        val height = heightFromUrl(media.url)
        val label = height?.let { "${it}p" } ?: if (media.kind == "audio") "Audio" else "Original"
        return Details(media, format, null, size, listOf(Choice(label, height, null, size, format, null, media.kind == "audio")))
    }

    private fun headSize(media: SniffedMedia, http: OkHttpClient): Long? = runCatching {
        val req = Request.Builder().url(media.url).asked(askedFor(media)).head().apply { media.headers.forEach { (k, v) -> header(k, v) } }.build()
        http.newCall(req).execute().use { r ->
            if (r.isSuccessful) r.header("Content-Length")?.toLongOrNull()?.takeIf { it > 0 } else null
        }
    }.getOrNull()

    /** Many CDNs refuse HEAD or leave out the length; a one-byte range answers with the total. */
    private fun rangeSize(media: SniffedMedia, http: OkHttpClient): Long? = runCatching {
        val req = Request.Builder().url(media.url).asked(askedFor(media)).header("Range", "bytes=0-0")
            .apply { media.headers.forEach { (k, v) -> header(k, v) } }.build()
        http.newCall(req).execute().use { r ->
            if (r.code == 206) r.header("Content-Range")?.substringAfterLast('/')?.toLongOrNull() else null
        }
    }.getOrNull()

    /** Adds an "Audio only" row when there are video qualities to choose from. */
    private fun withAudioChoice(choices: List<Choice>): List<Choice> =
        if (choices.any { it.height != null }) choices + Choice("Audio only", null, null, null, "M4A", AUDIO_SELECTOR, true) else choices

    private fun fetchText(url: String, headers: Map<String, String>, http: OkHttpClient, asked: Asked): String? {
        val req = Request.Builder().url(url).asked(asked).apply { headers.forEach { (k, v) -> header(k, v) } }.build()
        http.newCall(req).execute().use { r ->
            if (!r.isSuccessful) return null
            val body = r.body.source()
            body.request(MAX_MANIFEST_BYTES)
            return body.buffer.snapshot().utf8().take(MAX_MANIFEST_BYTES.toInt())
        }
    }

    private val ATTR = Regex("""([A-Z0-9-]+)=("[^"]*"|[^,]*)""")

    fun parseHlsMaster(text: String, baseUrl: String): List<HlsVariant> {
        val out = mutableListOf<HlsVariant>()
        val lines = text.lines().map { it.trim() }
        for ((i, line) in lines.withIndex()) {
            if (!line.startsWith("#EXT-X-STREAM-INF:")) continue
            val attrs = ATTR.findAll(line.substringAfter(':')).associate { it.groupValues[1] to it.groupValues[2].trim('"') }
            val uri = lines.drop(i + 1).firstOrNull { it.isNotEmpty() && !it.startsWith("#") } ?: continue
            val res = attrs["RESOLUTION"]?.split('x')
            out += HlsVariant(
                uri = resolve(baseUrl, uri),
                bandwidth = (attrs["AVERAGE-BANDWIDTH"] ?: attrs["BANDWIDTH"])?.toLongOrNull(),
                width = res?.getOrNull(0)?.toIntOrNull(),
                height = res?.getOrNull(1)?.toIntOrNull(),
                codecs = attrs["CODECS"],
            )
        }
        return out
    }

    fun hlsDuration(mediaPlaylist: String): Double? {
        if (mediaPlaylist.contains("#EXT-X-STREAM-INF")) return null
        // A live playlist has no end; its length isn't the video's.
        if (!mediaPlaylist.contains("#EXT-X-ENDLIST")) return null
        val total = Regex("""#EXTINF:\s*([0-9.]+)""").findAll(mediaPlaylist).sumOf { it.groupValues[1].toDoubleOrNull() ?: 0.0 }
        return total.takeIf { it > 0 }
    }

    fun parseDash(mpd: String): List<DashRep> {
        val out = mutableListOf<DashRep>()
        // AdaptationSet attributes apply to the Representations inside it.
        val sets = Regex("""<AdaptationSet\b([^>]*)>(.*?)</AdaptationSet>""", RegexOption.DOT_MATCHES_ALL).findAll(mpd)
        for (set in sets) {
            val setAttrs = xmlAttrs(set.groupValues[1])
            for (rep in Regex("""<Representation\b([^>]*)/?>""").findAll(set.groupValues[2])) {
                val a = xmlAttrs(rep.groupValues[1])
                out += DashRep(
                    height = (a["height"] ?: setAttrs["height"] ?: setAttrs["maxHeight"])?.toIntOrNull(),
                    bandwidth = a["bandwidth"]?.toLongOrNull(),
                    mimeType = a["mimeType"] ?: setAttrs["mimeType"] ?: setAttrs["contentType"]?.let { "$it/" },
                    codecs = a["codecs"] ?: setAttrs["codecs"],
                )
            }
        }
        return out
    }

    fun dashDuration(mpd: String): Double? {
        val iso = Regex("""mediaPresentationDuration="([^"]+)"""").find(mpd)?.groupValues?.get(1) ?: return null
        val m = Regex("""^P(?:(\d+)D)?T?(?:(\d+)H)?(?:(\d+)M)?(?:([0-9.]+)S)?$""").find(iso) ?: return null
        val (d, h, min, s) = m.destructured
        val total = (d.toDoubleOrNull() ?: 0.0) * 86400 + (h.toDoubleOrNull() ?: 0.0) * 3600 +
            (min.toDoubleOrNull() ?: 0.0) * 60 + (s.toDoubleOrNull() ?: 0.0)
        return total.takeIf { it > 0 }
    }

    private fun xmlAttrs(s: String): Map<String, String> =
        Regex("""([\w:]+)="([^"]*)"""").findAll(s).associate { it.groupValues[1] to it.groupValues[2] }

    fun estimateSize(bandwidth: Long?, durationSec: Double?): Long? =
        if (bandwidth != null && bandwidth > 0 && durationSec != null && durationSec > 0) Sizes.believable((bandwidth * durationSec / 8).toLong(), durationSec) else null

    fun heightFromUrl(url: String): Int? =
        Regex("""(?<![0-9])(144|240|360|480|540|576|720|1080|1440|2160)p(?![a-z0-9])""", RegexOption.IGNORE_CASE)
            .find(url.substringBefore('?'))?.groupValues?.get(1)?.toIntOrNull()

    fun formatOf(media: SniffedMedia): String {
        val path = media.url.substringBefore('?').substringBefore('#').lowercase()
        val ext = path.substringAfterLast('/').substringAfterLast('.', "")
        return when {
            media.kind == "hls" -> "HLS"
            media.kind == "dash" -> "DASH"
            ext in setOf("mp4", "m4v", "webm", "mkv", "mov", "mp3", "m4a", "aac", "opus", "ogg", "flac", "wav") -> ext.uppercase()
            media.mimeType.startsWith("audio/") -> "Audio"
            media.mimeType.startsWith("video/") -> media.mimeType.substringAfter('/').substringBefore(';').uppercase()
            else -> media.kind.uppercase()
        }
    }

    private fun formatFromCodecs(codecs: String?): String? {
        val c = codecs?.lowercase() ?: return null
        return when {
            c.contains("av01") -> "AV1"
            c.contains("hvc1") || c.contains("hev1") -> "HEVC"
            c.contains("vp09") || c.contains("vp9") -> "VP9"
            c.contains("avc1") || c.contains("avc3") -> "H.264"
            else -> null
        }
    }

    private fun resolve(base: String, ref: String): String =
        base.toHttpUrlOrNull()?.resolve(ref)?.toString() ?: ref
}
