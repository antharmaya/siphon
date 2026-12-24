package com.antharmaya.siphon.data

import android.content.Context
import android.net.Uri
import com.antharmaya.siphon.engine.MediaStoreSaver
import com.antharmaya.siphon.model.SiphonFormatters
import java.io.File

/**
 * The folder below: files that have left Downloads and the phone's gallery for Siphon's own storage, which no other app
 * and no gallery can read. Its key is one of the person's own pictures, known by its name and size, so that it can move
 * about and still be itself.
 */
object Below {
    private fun dir(c: Context) = File(c.filesDir, "below").apply { mkdirs() }

    fun load(c: Context): List<LibraryItem> = dir(c).listFiles().orEmpty().filter { it.isFile && it.length() > 0 }.sortedByDescending { it.lastModified() }
        .map { f -> LibraryItem(Uri.fromFile(f).toString(), f.name, MediaStoreSaver.guessMimeType(f.name), f.length(), f.lastModified(), SiphonFormatters.shownTitle(f.nameWithoutExtension)) }

    fun keyOf(i: LibraryItem): String = "${i.name}|${i.size ?: 0}"

    /** Moved whole or not at all: the copy below is kept only once the original is gone. */
    /**
     * The first half of a move: a checked copy here, with a note of where it lived. The original is taken away after,
     * by whoever may ([bring] for Siphon's own files; Android's own dialog for the phone's).
     */
    fun copyIn(c: Context, i: LibraryItem): File? {
        val to = unique(dir(c), i.name)
        val copied = runCatching { c.contentResolver.openInputStream(Uri.parse(i.uri))!!.use { s -> to.outputStream().use { s.copyTo(it, 256 * 1024) } }; true }.getOrDefault(false)
        val size = i.size
        if (!copied || to.length() == 0L || (size != null && size > 0 && to.length() != size)) { to.delete(); return null }
        to.setLastModified(System.currentTimeMillis())
        runCatching { File(from(c), to.name).writeText(listOf(column(c, i.uri, "relative_path").orEmpty(), (column(c, i.uri, "datetaken")?.toLongOrNull() ?: i.savedAt).toString()).joinToString("\n")) }
        return to
    }

    /** A copy whose original stayed where it was: it goes, as if it never came. */
    fun drop(c: Context, f: File) { f.delete(); File(from(c), f.name).delete() }

    fun bring(c: Context, i: LibraryItem): Boolean {
        val f = copyIn(c, i) ?: return false
        if (!LibraryStore.delete(c, i)) { drop(c, f); return false }
        return true
    }

    private fun from(c: Context) = File(c.filesDir, "below-from").apply { mkdirs() }

    private fun column(c: Context, uri: String, name: String): String? = runCatching {
        if (!uri.startsWith("content:")) return null
        c.contentResolver.query(Uri.parse(uri), arrayOf(name), null, null, null)?.use { r -> if (r.moveToFirst()) r.getString(0) else null }
    }.getOrNull()

    /** Back where it lived, under its own date, as the phone's gallery knew it. */
    private fun putBack(c: Context, f: File, mime: String, path: String, taken: Long): Boolean {
        if (android.os.Build.VERSION.SDK_INT < 29) return false
        val vol = android.provider.MediaStore.VOLUME_EXTERNAL_PRIMARY
        val table = when {
            path.startsWith("Download") -> android.provider.MediaStore.Downloads.getContentUri(vol)
            mime.startsWith("image/") -> android.provider.MediaStore.Images.Media.getContentUri(vol)
            mime.startsWith("video/") -> android.provider.MediaStore.Video.Media.getContentUri(vol)
            mime.startsWith("audio/") -> android.provider.MediaStore.Audio.Media.getContentUri(vol)
            else -> return false
        }
        val v = android.content.ContentValues().apply {
            put("_display_name", f.name); put("mime_type", mime); put("relative_path", path); put("is_pending", 1)
            if (taken > 0 && (mime.startsWith("image/") || mime.startsWith("video/"))) put("datetaken", taken)
        }
        val u = runCatching { c.contentResolver.insert(table, v) }.getOrNull() ?: return false
        return runCatching {
            c.contentResolver.openOutputStream(u)!!.use { o -> f.inputStream().use { it.copyTo(o, 256 * 1024) } }
            c.contentResolver.update(u, android.content.ContentValues().apply { put("is_pending", 0) }, null, null)
            true
        }.getOrElse { runCatching { c.contentResolver.delete(u, null, null) }; false }
    }

    /** A finished download, kept here and nowhere else. */
    fun keep(c: Context, from: File, name: String, mime: String?): com.antharmaya.siphon.model.SavedFileRef {
        val to = unique(dir(c), SiphonFormatters.sanitizeFilename(name).ifBlank { from.name })
        if (!from.renameTo(to)) { from.copyTo(to, overwrite = true); from.delete() }
        return com.antharmaya.siphon.model.SavedFileRef(to.name, Uri.fromFile(to).toString(), to.path, mime ?: MediaStoreSaver.guessMimeType(to.name), to.length())
    }

    /** Back to Downloads, where the Library and the gallery see it again. */
    fun takeOut(c: Context, i: LibraryItem): Boolean = runCatching {
        val f = mine(c, i) ?: return false
        val note = File(from(c), f.name).takeIf { it.exists() }?.readLines()
        val path = note?.getOrNull(0)?.takeIf { it.isNotBlank() }
        if (path == null || !putBack(c, f, i.mimeType, path, note.getOrNull(1)?.toLongOrNull() ?: 0L)) MediaStoreSaver.saveFileToDownloads(c, f, f.name, i.mimeType)
        drop(c, f)
        true
    }.getOrDefault(false)

    fun delete(c: Context, i: LibraryItem): Boolean = mine(c, i)?.let { File(from(c), it.name).delete(); it.delete() } == true

    /** Only ever a file of this folder. */
    private fun mine(c: Context, i: LibraryItem): File? = Uri.parse(i.uri).path?.let(::File)?.takeIf { it.parentFile?.canonicalPath == dir(c).canonicalPath }

    private fun unique(d: File, name: String): File {
        var f = File(d, name)
        var n = 1
        while (f.exists()) { f = File(d, "${name.substringBeforeLast('.')}_$n" + (name.substringAfterLast('.', "").takeIf { it.isNotEmpty() }?.let { ".$it" } ?: "")); n++ }
        return f
    }
}
