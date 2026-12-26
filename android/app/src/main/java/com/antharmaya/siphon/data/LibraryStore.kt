package com.antharmaya.siphon.data

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import com.antharmaya.siphon.model.LocalJobRecord
import com.antharmaya.siphon.model.SiphonFormatters
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** One saved file, with what its download knew about it. */
data class LibraryItem(
    val uri: String,
    val name: String,
    val mimeType: String,
    val size: Long?,
    val savedAt: Long,
    val title: String,
    val source: String? = null,
    val thumb: String? = null,
    val durationMs: Long? = null,
    val url: String? = null,
    val kept: Kept? = null,
    /** The phone's folder it is in, for what Siphon didn't save itself; empty when only lent by another app. */
    val folder: String? = null,
    val folderId: String? = null,
    /** Width by height as it is seen, when Android knows it. */
    val shape: Float? = null,
    /** Who made it, when its download or the file itself says. */
    val by: String? = null,
    /** The way its download took ("ytdlp", "keep", "torrent"…), so it can be asked again the same way. */
    val way: String? = null,
) {
    /** [READ]: something to read (a kept page, a note, a PDF, a book, a document). [FILE]: anything else. */
    enum class Kind {
        VIDEO, SOUND, PHOTO, READ, FILE;

        /** Neither seen nor heard in Siphon: another app opens it, and its ending (PDF, ZIP) stands for a picture. */
        val plain: Boolean get() = this == READ || this == FILE
    }

    val kind: Kind = kindOf(mimeType, name)
    val key: String get() = "lib:$uri"

    /** Its name where [by] stands beside it: "Artist - Song" would say the artist twice. */
    val called: String get() = by?.let { b -> title.takeIf { it.startsWith(b, true) }?.drop(b.length)?.let { DASH.matchAt(it, 0)?.let { m -> it.drop(m.value.length) } } }?.trim()?.ifEmpty { null } ?: title

    /**
     * What to draw, best first; the next one is used when one can't be read. A video leads with the
     * picture its site chose, since a frame from the file is often dark or can't be decoded at all.
     */
    val pictures: List<String> get() = when (kind) {
        Kind.PHOTO -> listOf(uri)
        Kind.VIDEO -> listOfNotNull(kept?.picture, thumb, uri)
        Kind.SOUND -> listOfNotNull(kept?.picture, thumb, CoverInside.of(uri))
        Kind.READ, Kind.FILE -> listOfNotNull(kept?.picture, thumb)
    }.distinct()

    val day: LocalDate get() = Instant.ofEpochMilli(savedAt).atZone(ZoneId.systemDefault()).toLocalDate()

    companion object {
        private val DASH = Regex("""\s*[-–—:|]\s+""")

        /** A maker's name as people say it. Android writes "<unknown>" for none, and some channels carry a word a program added. */
        fun maker(said: String?): String? = said?.trim()?.removeSuffix(" - Topic")?.trim()?.takeIf { it.isNotEmpty() && it != MediaStore.UNKNOWN_STRING }

        /** Endings of things to read: pages, notes, PDFs, books, documents and slides. */
        val READ_ENDINGS = setOf("pdf", "epub", "doc", "docx", "odt", "rtf", "ppt", "pptx", "odp", "md", "markdown", "txt", "html", "htm", "mhtml")

        /** Types of things to read. Spreadsheets, archives and the like stay files. */
        private val READ_TYPES = setOf(
            "application/pdf", "application/epub+zip", "application/rtf", "application/msword", "application/vnd.ms-powerpoint",
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            "application/vnd.openxmlformats-officedocument.presentationml.presentation",
            "application/vnd.oasis.opendocument.text", "application/vnd.oasis.opendocument.presentation",
            "application/xhtml+xml", "application/x-mimearchive", "multipart/related", "message/rfc822",
        )

        /** Text that is part of something else, or data for programs: a film's subtitles, a table, a list of songs. */
        private val TEXT_NOT_READ = setOf("vtt", "srt", "ass", "ssa", "sub", "lrc", "csv", "tsv", "m3u", "m3u8", "xml", "json", "ics", "vcf", "nfo", "log")

        fun kindOf(mime: String, name: String): Kind {
            val type = mime.substringBefore(';').trim().lowercase()
            val ending = name.substringAfterLast('.', "").lowercase()
            return when {
                type.startsWith("video/") -> Kind.VIDEO
                type.startsWith("audio/") -> Kind.SOUND
                type.startsWith("image/") -> Kind.PHOTO
                ending in TEXT_NOT_READ -> Kind.FILE
                type in READ_TYPES || type.startsWith("text/") -> Kind.READ
                else -> when (ending) {
                    "mp4", "mkv", "webm", "mov", "m4v", "avi", "m2ts", "3gp", "flv", "mpg", "mpeg" -> Kind.VIDEO
                    "mp3", "m4a", "opus", "ogg", "flac", "wav", "aac" -> Kind.SOUND
                    "jpg", "jpeg", "png", "webp", "gif", "heic", "avif" -> Kind.PHOTO
                    in READ_ENDINGS -> Kind.READ
                    else -> Kind.FILE
                }
            }
        }
    }
}

/** Where the sound after (1) or before (-1) this one is, past whatever lies between. */
fun List<LibraryItem>.soundBeside(uri: String?, way: Int): Int? {
    val n = indexOfFirst { it.uri == uri }
    return if (n < 0) null else (if (way > 0) n + 1..lastIndex else n - 1 downTo 0).firstOrNull { this[it].kind == LibraryItem.Kind.SOUND }
}

/**
 * What's in Downloads/Siphon. Android's own index says which files still exist (so one deleted in
 * another app disappears here too); the job list adds titles, sources and pictures.
 */
object LibraryStore {
    fun load(context: Context, jobs: List<LocalJobRecord>, kept: Map<String, Kept> = emptyMap()): List<LibraryItem> {
        val byUri = HashMap<String, LocalJobRecord>()
        jobs.forEach { j -> j.savedFiles.forEach { byUri[it.uri] = j } }
        val found = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) index(context, byUri, kept) else emptyList()
        val have = found.mapTo(HashSet()) { it.uri }
        val rest = jobs.flatMap { j ->
            j.savedFiles.filter { it.uri.isNotBlank() && it.uri !in have && Build.VERSION.SDK_INT < Build.VERSION_CODES.Q && exists(it.uri) }
                .map { f -> LibraryItem(f.uri, f.name, f.mimeType, f.sizeBytes, millis(j.finished), title(f.name, j, kept[f.uri]), SiphonFormatters.host(j.url), j.thumb, url = j.url, kept = kept[f.uri], by = LibraryItem.maker(j.author), way = j.chosen?.source) }
        }
        val seen = (found + rest).mapTo(HashSet()) { it.uri }
        return (found + rest + notesOnDisk().filter { it.uri !in seen }).sortedByDescending { it.savedAt }
    }

    /** Before Android 10 the Library knows files by their downloads; notes have none, so their folder is read. */
    private fun notesOnDisk(): List<LibraryItem> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) return emptyList()
        @Suppress("DEPRECATION")
        val dir = File(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS), "Siphon/${Notes.FOLDER}")
        return runCatching { dir.listFiles().orEmpty().filter { it.isFile && it.length() > 0 } }.getOrDefault(emptyList())
            .map { f -> LibraryItem(Uri.fromFile(f).toString(), f.name, "text/markdown", f.length(), f.lastModified(), f.nameWithoutExtension) }
    }

    private fun index(context: Context, byUri: Map<String, LocalJobRecord>, kept: Map<String, Kept>): List<LibraryItem> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return emptyList()
        val base = MediaStore.Downloads.EXTERNAL_CONTENT_URI
        val cols = arrayOf(MediaStore.Downloads._ID, MediaStore.Downloads.DISPLAY_NAME, MediaStore.Downloads.MIME_TYPE,
            MediaStore.Downloads.SIZE, MediaStore.Downloads.DATE_ADDED, MediaStore.Downloads.DURATION, MediaStore.Downloads.WIDTH, MediaStore.Downloads.HEIGHT, MediaStore.Downloads.ORIENTATION)
        // The files' own tags know who made them, also for what was saved long ago. A phone that can't say still lists them.
        fun read(cols: Array<String>) = runCatching {
            context.contentResolver.query(base, cols, "${MediaStore.Downloads.RELATIVE_PATH} LIKE ? AND ${MediaStore.Downloads.IS_PENDING} = 0",
                arrayOf("Download/Siphon/%"), null)?.use { c ->
                buildList {
                    while (c.moveToNext()) {
                        val uri = ContentUris.withAppendedId(base, c.getLong(0)).toString()
                        val job = byUri[uri]
                        val name = c.getString(1) ?: continue
                        add(LibraryItem(uri, name, c.getString(2).orEmpty(), c.getLong(3), c.getLong(4) * 1000, title(name, job, kept[uri]),
                            (job?.takeFrom?.takeIf { it.startsWith("http") } ?: job?.url ?: kept[uri]?.url)?.let(SiphonFormatters::host), job?.thumb, c.getLong(5).takeIf { it > 0 }, job?.url ?: kept[uri]?.url, kept[uri], shape = shape(c.getInt(6), c.getInt(7), c.getInt(8)),
                            by = (if (c.columnCount > 9) LibraryItem.maker(c.getString(9)) else null) ?: LibraryItem.maker(job?.author), way = job?.chosen?.source))
                    }
                }
            }
        }.getOrNull()
        return (if (Build.VERSION.SDK_INT >= 30) read(cols + MediaStore.MediaColumns.ARTIST) else null) ?: read(cols).orEmpty()
    }

    /** A phone held upright films lying down and says so beside it: turned a quarter, the sides change places. */
    fun shape(width: Int, height: Int, turned: Int): Float? = if (width <= 0 || height <= 0) null else if (turned % 180 != 0) height.toFloat() / width else width.toFloat() / height

    /** One file from a post keeps its own name; a single download uses the job's title. */
    private fun title(name: String, job: LocalJobRecord?, kept: Kept?): String =
        SiphonFormatters.shownTitle(job?.title?.takeIf { it.isNotBlank() && job.savedFiles.size == 1 } ?: kept?.title?.takeIf { it.isNotBlank() } ?: name)

    private fun exists(uri: String) = Uri.parse(uri).let { it.scheme != "file" || File(it.path.orEmpty()).exists() }

    /**
     * Whether a saved file is surely gone: asked of Android itself, one by one. Anything it can't answer, a file still
     * being written, or an address it doesn't know how to look up, counts as still there.
     */
    fun surelyGone(context: Context, uri: String): Boolean = runCatching {
        val u = Uri.parse(uri)
        when (u.scheme) {
            "file" -> !File(u.path.orEmpty()).exists() && File(u.path.orEmpty()).parentFile?.exists() == true
            // A file in a folder the person chose is a document; one in Downloads is in Android's media index.
            "content" -> if (android.provider.DocumentsContract.isDocumentUri(context, u)) context.contentResolver.query(u, arrayOf(android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID), null, null, null)?.use { it.count == 0 } ?: false
                else u.authority == android.provider.MediaStore.AUTHORITY && context.contentResolver.query(u, arrayOf(android.provider.BaseColumns._ID), null, null, null)?.use { it.count == 0 } ?: false
            else -> false
        }
    }.getOrDefault(false)

    private fun millis(iso: String?): Long = runCatching {
        LocalDateTime.parse(iso).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    }.getOrDefault(0L)

    fun delete(context: Context, item: LibraryItem): Boolean = runCatching {
        val u = Uri.parse(item.uri)
        if (u.scheme == "file") File(u.path.orEmpty()).delete() else context.contentResolver.delete(u, null, null) > 0
    }.getOrDefault(false)
}
