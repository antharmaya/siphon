package com.antharmaya.siphon.model

import com.antharmaya.siphon.R
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

enum class SiphonPreset(
    val id: String,
) {
    FIT("fit"),
    BEST("best"),
    COMPAT("compat"),
    SMALL("small"),
    ARCHIVE("archive");

    companion object {
        /** What to ask of another machine: it has no idea of this phone's screen. */
        fun away(p: SiphonPreset) = if (p == FIT) BEST else p

        fun fromId(id: String?): SiphonPreset =
            entries.firstOrNull { it.id == id } ?: BEST
    }
}

enum class JobOrigin {
    LOCAL,
    BOX,
}

enum class LocalEngineMode(val id: String) {
    AUTO("auto"),
    YTDLP("ytdlp"),
    DIRECT("direct"),
}

@Serializable
data class CloudRemote(
    val id: String = "",
    val name: String = "",
    val type: String = "",
)

@Serializable
data class BoxStatus(
    val version: String = "",
    val api: Int = 1,
    val tools: Map<String, String> = emptyMap(),
    val host: String = "",
    val downloads: String = "",
    val features: List<String> = emptyList(),
    val destinations: List<String> = listOf("device", "box"),
    val clouds: List<CloudRemote> = emptyList(),
    val capabilities: List<String> = emptyList(),
)

@Serializable
data class FormatOption(
    val id: String = "",
    val ext: String = "",
    val height: Int? = null,
    val fps: Double? = null,
    val video: String? = null,
    val audio: String? = null,
    val vcodec: String? = null,
    val acodec: String? = null,
    val size: Long? = null,
    val approx: Boolean = false,
    val note: String? = null,
)

@Serializable
data class FoundDetails(
    val duration: Double? = null,
    val formats: List<FormatOption> = emptyList(),
    val count: Int? = null,
)

@Serializable
data class FoundItem(
    val kind: String = "video",
    val source: String = "",
    val title: String? = null,
    val note: String? = null,
    val details: FoundDetails? = null,
)

@Serializable
data class JobProgress(
    val percent: Double? = null,
    val speed: String? = null,
    val done: Long? = null,
    val total: Long? = null,
    val eta: Double? = null,
    /** What it is called, once that is known. */
    val name: String? = null,
)

@Serializable
data class JobChoice(
    val source: String = "",
    val kind: String = "",
    val note: String? = null,
)

@Serializable
data class BoxJob(
    val id: String,
    val url: String,
    val status: String = "pending",
    val stage: String? = null,
    val title: String? = null,
    val found: List<FoundItem> = emptyList(),
    val priority: Int = 0,
    val category: String? = null,
    val tags: List<String> = emptyList(),
    val added: String = "",
    val started: String? = null,
    val finished: String? = null,
    val files: List<String> = emptyList(),
    val size: Long? = null,
    val tried: List<List<String>> = emptyList(),
    val chosen: JobChoice? = null,
    val remote: List<String> = emptyList(),
    val error: String? = null,
    val progress: JobProgress? = null,
    val preset: String? = null,
    val audio: Boolean = false,
    /** "phone": it waits for the person's phone, or is on it. */
    val dest: String? = null,
    val format: String? = null,
) {
    val waitsForPhone: Boolean get() = dest == "phone" && status == "held" && stage == "phone"
}

@Serializable
data class BoxSettings(
    val concurrency: Int = 2,
    @SerialName("rate_limit") val rateLimit: Long? = null,
    /** The choices the person's devices share; only a hub has them. */
    val shared: Map<String, Shared>? = null,
)

@Serializable
data class CreateJobRequest(
    val url: String,
    val preset: String = "best",
    val audio: Boolean = false,
    val format: String? = null,
    val section: String? = null,
    val sponsorblock: Boolean = false,
    val playlist: Boolean = false,
    val dest: String = "box",
    val priority: Int = 0,
    val category: String? = null,
    val tags: List<String>? = null,
    val video: Boolean = false,
    val hold: Boolean = false,
)

@Serializable
data class StartJobRequest(
    val preset: String? = null,
    val audio: Boolean? = null,
    val format: String? = null,
)

@Serializable
data class SavedFileRef(
    val name: String,
    val uri: String = "",
    val path: String = "",
    val mimeType: String = "*/*",
    val sizeBytes: Long? = null,
)

/** Where the same thing is, when a link itself can't give it. Shown, never fetched until the person picks it. [url] "best": the likeliest place for each of a list. */
@Serializable
data class Elsewhere(val url: String, val title: String, val by: String? = null, val seconds: Double? = null)

@Serializable
data class LocalJobRecord(
    val id: String,
    val url: String,
    val status: String = "pending",
    val stage: String? = "queued",
    val title: String? = null,
    val preset: String = "best",
    val audioOnly: Boolean = false,
    val selectedFormat: String? = null,
    val section: String? = null,
    val sponsorBlock: Boolean = false,
    val playlist: Boolean = false,
    val engineMode: String = "auto",
    val category: String? = null,
    val tags: List<String> = emptyList(),
    val headers: Map<String, String> = emptyMap(),
    val added: String = "",
    val started: String? = null,
    val finished: String? = null,
    val found: List<FoundItem> = emptyList(),
    val savedFiles: List<SavedFileRef> = emptyList(),
    val size: Long? = null,
    val tried: List<List<String>> = emptyList(),
    val chosen: JobChoice? = null,
    val error: String? = null,
    val progress: JobProgress? = null,
    val logs: List<String> = emptyList(),
    /** Vault item ids, when the files were backed up to the hub's R2 vault. */
    val vaultIds: List<String> = emptyList(),
    /** Set when the job is one pick from a playlist or channel: the picks share an id and a title. */
    val groupId: String? = null,
    val groupTitle: String? = null,
    /** The pick's position in its playlist (1-based), so the group shows in playlist order. */
    val groupIndex: Int? = null,
    /** The page's own picture for this link, shown while the file arrives. */
    val thumb: String? = null,
    /** For a post: how many pieces were asked for, and who made it. */
    val pieces: Int? = null,
    val author: String? = null,
    /** A place of the person's own (see [com.antharmaya.siphon.send.OwnPlace]): where the files go once they are here. */
    val sendTo: String? = null,
    /** Set when this isn't a download but a send: the files, already on this phone. */
    val sending: List<SavedFileRef> = emptyList(),
    /** For a page's pictures: the ones that were shown (see [GrabOptions.links]). */
    val links: List<String> = emptyList(),
    val elsewhere: List<Elsewhere> = emptyList(),
    /** The one of them the person picked. */
    val takeFrom: String? = null,
    /** Picture and sound from there, not only the sound a song's link stands for. */
    val takeVideo: Boolean = false,
    /** Sent here from the hub: the job there that hears how it goes. */
    val hubJob: String? = null,
    /** How often the whole app went down while this was on its way. */
    val falls: Int = 0,
    /** Goes straight into the folder below: never in Downloads, the gallery, Home or a notification with its name. */
    val below: Boolean = false,
)

data class UnifiedJob(
    val origin: JobOrigin,
    val key: String,
    val id: String,
    val url: String,
    val status: String,
    val stage: String?,
    val title: String?,
    val subtitleSource: String,
    val preset: String?,
    val audioOnly: Boolean,
    val found: List<FoundItem>,
    val tried: List<Pair<String, String>>,
    val chosen: JobChoice?,
    val progress: JobProgress?,
    val size: Long?,
    val remote: List<String>,
    val savedFiles: List<SavedFileRef>,
    val boxFiles: List<String>,
    val logs: List<String>,
    val added: String,
    val finished: String?,
    val category: String?,
    val tags: List<String>,
    val error: String?,
    val groupId: String? = null,
    val groupTitle: String? = null,
    val groupIndex: Int? = null,
    val thumb: String? = null,
    val pieces: Int? = null,
    /** For a send: the name of the place the files go to. */
    val sendingTo: String? = null,
    val elsewhere: List<Elsewhere> = emptyList(),
    /** Where it is taken from, when the person picked another place than the link's own. */
    val from: String? = null,
    /** A page being kept to read (see [Picks.KEEP]): its steps are said as such. */
    val keeps: Boolean = false,
) {
    /** The site it really comes from. */
    val source: String get() = from ?: url

    /** The title people know: without the "[id]" and extension a saved video's file name carries. */
    val displayTitle: String
        get() = title?.takeIf { it.isNotBlank() && !SiphonFormatters.isOnlyADate(it) }?.let(SiphonFormatters::shownTitle) ?: if (title.isNullOrBlank()) SiphonFormatters.nameless(url) else say(R.string.from_title, SiphonFormatters.host(url), title)

    val isRunningOrPending: Boolean
        get() = status == "active" || status == "pending" || (status == "held" && stage == "inspecting")
}

data class GrabOptions(
    val url: String,
    val destination: String = "device", // "device", "box", or "cloud:<name>"
    val preset: SiphonPreset = SiphonPreset.FIT,
    val audioOnly: Boolean = false,
    val reviewFirst: Boolean = false,
    val sponsorBlock: Boolean = false,
    val playlist: Boolean = false,
    val section: String? = null,
    val category: String? = null,
    val headers: Map<String, String> = emptyMap(),
    val engineMode: LocalEngineMode = LocalEngineMode.AUTO,
    /** A yt-dlp `-f` value picked on the sniffer's quality sheet, e.g. one height. */
    val formatSelector: String? = null,
    /** Set by the look screen, so the picture it shows can fly to the same job's card. */
    val id: String? = null,
    val title: String? = null,
    val thumb: String? = null,
    val pieces: Int? = null,
    val author: String? = null,
    /** The very pictures that were shown, when a page was read as the person saw it. */
    val links: List<String> = emptyList(),
    val below: Boolean = false,
)

data class SniffedMedia(
    val url: String,
    val kind: String, // "video", "audio", "hls", "dash", "blob-hint"
    val mimeType: String,
    val title: String?,
    val headers: Map<String, String>,
    val sizeBytes: Long? = null,
    val capturedAtMs: Long = System.currentTimeMillis(),
)

object SiphonFormatters {
    private val URL_REGEX = Regex("""https?://[^\s<>"'\)\]]+""", RegexOption.IGNORE_CASE)

    private val MAGNET = Regex("""magnet:\?[^\s<>"']+""", RegexOption.IGNORE_CASE)

    /** The link inside "siphon://get?u=…", which the hub's page opens on the phone itself. */
    fun sentLink(at: android.net.Uri): String? = if (at.scheme != "siphon") null else runCatching { at.getQueryParameter("u") }.getOrNull()?.takeIf { it.startsWith("http://") || it.startsWith("https://") }.orEmpty()

    fun extractUrlFromShareText(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        MAGNET.find(raw)?.let { return it.value }
        val match = URL_REGEX.find(raw.trim()) ?: return null
        return withoutTracking(match.value.trimEnd('.', ',', ';', ':', '!', '?', ')', ']', '"', '\''))
    }

    private val TRACKING = Regex("""^(utm_\w+|fbclid|gclid|igsh|igshid|mibextid|ref_src|ref_url|share_id|_t|_r)$""")
    private val SHARED_BY = Regex("""(^|\.)(youtube\.com|youtu\.be|spotify\.com)$""")

    /** What apps add to a shared link to know who passed it on. The rest of the address stays letter for letter. */
    fun withoutTracking(url: String): String {
        val q = url.indexOf('?').takeIf { it > 0 } ?: return url
        val end = url.indexOf('#', q).let { if (it < 0) url.length else it }
        val host = host(url)
        val parts = url.substring(q + 1, end).split('&')
        val kept = parts.filterNot { p -> p.substringBefore('=').let { TRACKING.matches(it) || it == "si" && SHARED_BY.containsMatchIn(host) } }
        if (kept.size == parts.size) return url
        return url.substring(0, q) + (if (kept.isEmpty()) "" else "?" + kept.joinToString("&")) + url.substring(end)
    }

    private val ID_TAIL = Regex("""\s*\[[A-Za-z0-9_-]{6,}](?=(\.[A-Za-z0-9]{2,5})?$)""")
    private val MEDIA_TAIL = Regex("""\.(mp4|mkv|webm|mov|m4v|m4a|mp3|opus|ogg|flac|wav|aac)$""", RegexOption.IGNORE_CASE)

    /** "Talk [B4VNA5cZfNo].mp4" → "Talk". Other files keep their full name ("tool-1.0.tar.gz"). */
    /** Some sites call a post by its day: that says nothing about what it is. */
    fun isOnlyADate(s: String): Boolean {
        if (NUMBERS.matches(s.trim())) return true
        val parts = s.trim().split(Regex("""[\s,.]+""")).filter { it.isNotEmpty() }
        if (parts.size != 3) return false
        fun month(w: String) = java.time.Month.entries.any { m -> listOf(java.util.Locale.ENGLISH, java.util.Locale.getDefault()).any { l -> listOf(java.time.format.TextStyle.FULL, java.time.format.TextStyle.SHORT).any { t -> m.getDisplayName(t, l).trimEnd('.').equals(w, true) } } }
        val day = Regex("""\d{1,2}(st|nd|rd|th)?""", RegexOption.IGNORE_CASE)
        return Regex("""\d{4}""").matches(parts[2]) && (day.matches(parts[0]) && month(parts[1]) || month(parts[0]) && day.matches(parts[1]))
    }
    private val NUMBERS = Regex("""(\d{4}[-./]\d{1,2}[-./]\d{1,2}|\d{1,2}[-./]\d{1,2}[-./]\d{2,4})""")

    fun cleanTitle(name: String): String =
        name.replace(ID_TAIL, "").replace(MEDIA_TAIL, "").trim().ifBlank { name }

    /**
     * What people call it: a film shared with its whole make-up in the name ("www.site.com - Film (2026) 1080p x265 …")
     * is "Film (2026)". Only for showing; the file keeps the name it came with.
     */
    fun shownTitle(name: String): String {
        val clean = cleanTitle(name)
        val bare = clean.replace(SITE_TAG, "").trim().ifBlank { clean }
        val marks = MAKE.findAll(bare).toList()
        // One such word is part of many honest titles; a row of them is a release.
        if (marks.map { it.value.lowercase(java.util.Locale.ROOT) }.distinct().size < 2) return bare
        val spaced = if (bare.count { it == ' ' } < bare.count { it == '.' || it == '_' }) bare.replace('.', ' ').replace('_', ' ') else bare
        EPISODE.find(spaced)?.let { return it.value.trim() }
        val front = spaced.take(MAKE.find(spaced)?.range?.first ?: spaced.length)
        val year = YEAR.findAll(front).lastOrNull { it.range.first > 1 }
        val film = (if (year != null) front.take(year.range.first) else front).trim(' ', '-', '(', '[', '.', '|', ',')
        return if (film.isBlank()) bare else if (year != null) "$film (${year.value})" else film
    }
    private val SITE_TAG = Regex("""^\s*(\[\s*[\w-]+(\.[\w-]+)+\s*]|www\.[\w-]+(\.[\w-]+)+)\s*[-–|:]*\s*""", RegexOption.IGNORE_CASE)
    private val MAKE = Regex("""(?<![a-z0-9])(2160p|1080p|720p|480p|web-?dl|web-?rip|blu-?ray|b[dr]-?rip|hd-?rip|hd-?cam(rip)?|dvd-?rip|x\.?26[45]|h\.?26[45]|hevc|xvid)(?![a-z0-9])""", RegexOption.IGNORE_CASE)
    private val EPISODE = Regex("""^.+?\bS\d{1,2}\s?E\d{1,3}\b""", RegexOption.IGNORE_CASE)
    private val YEAR = Regex("""\b(19|20)\d\d\b""")

    fun host(url: String): String = if (url.startsWith("magnet:", true)) say(R.string.a_torrent) else
        url.substringAfter("://", url).substringBefore("/").substringBefore("?").removePrefix("www.").removePrefix("m.").removePrefix("mobile.")

    /** What a download is called while nobody has said its name. */
    fun nameless(url: String): String = if (!url.startsWith("magnet:", true)) urlHostOrRaw(url) else
        com.antharmaya.siphon.engine.sites.Magnets.name(url)?.let(::shownTitle) ?: say(R.string.a_torrent).replaceFirstChar { it.titlecase(java.util.Locale.ROOT) }

    fun urlHostOrRaw(url: String): String {
        val noScheme = url.substringAfter("://", url)
        val host = noScheme.substringBefore("/").substringBefore("?").removePrefix("www.").removePrefix("mobile.")
        val path = noScheme.substringAfter("/", "").substringBefore("?").substringBefore("#").trim('/')
        if (host.isBlank()) return url.take(48)
        if (path.isBlank()) return host
        val compact = if (path.length > 34) path.take(18) + "…" + path.takeLast(12) else path
        return "$host/$compact"
    }

    // Written the same on every phone: speeds and sizes are kept and read back (see LiveInside), and "1,3 MB" or other digits would read as nothing.
    fun formatBytes(bytes: Long?): String {
        if (bytes == null || bytes < 0L) return ""
        if (bytes < 1024L) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024.0) return String.format(java.util.Locale.ROOT, "%.0f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024.0) return String.format(java.util.Locale.ROOT, "%.1f MB", mb)
        val gb = mb / 1024.0
        return String.format(java.util.Locale.ROOT, "%.2f GB", gb)
    }

    fun formatDuration(seconds: Double?): String {
        if (seconds == null || seconds <= 0.0) return ""
        val total = seconds.toLong()
        val h = total / 3600
        val m = (total % 3600) / 60
        val s = total % 60
        return if (h > 0) String.format(java.util.Locale.ROOT, "%d:%02d:%02d", h, m, s) else String.format(java.util.Locale.ROOT, "%d:%02d", m, s)
    }

    fun inferFilename(url: String, contentDisposition: String?, mimeType: String?): String {
        // The server's name first (RFC 6266/5987, see FileKind), then the address, then the type.
        com.antharmaya.siphon.engine.FileKind.dispositionFilename(contentDisposition)?.let { name ->
            val clean = sanitizeFilename(name)
            if (clean.isNotBlank()) return clean
        }
        val cleanPath = url.substringBefore("?").substringBefore("#").substringAfterLast("/", "")
        val decoded = com.antharmaya.siphon.engine.FileKind.percentDecode(cleanPath)
        val sanitized = com.antharmaya.siphon.engine.FileKind.withoutScriptExt(sanitizeFilename(decoded), mimeType)
        if (sanitized.isNotBlank() && sanitized.trim('.').contains('.')) return sanitized
        val ext = com.antharmaya.siphon.engine.FileKind.extForMime(mimeType).ifEmpty { "bin" }
        val base = sanitized.ifBlank { "siphon_${System.currentTimeMillis()}" }
        return "$base.$ext"
    }

    fun sanitizeFilename(name: String): String =
        name.replace(Regex("""[\\/:*?"<>|\u0000-\u001F]"""), "_").trim().take(160)
}

fun urlHostOrRaw(url: String): String = SiphonFormatters.urlHostOrRaw(url)
