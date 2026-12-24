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
    fun bring(c: Context, i: LibraryItem): Boolean {
        val to = unique(dir(c), i.name)
        val copied = runCatching { c.contentResolver.openInputStream(Uri.parse(i.uri))!!.use { s -> to.outputStream().use { s.copyTo(it, 256 * 1024) } }; true }.getOrDefault(false)
        val size = i.size
        if (!copied || to.length() == 0L || (size != null && size > 0 && to.length() != size)) { to.delete(); return false }
        if (!LibraryStore.delete(c, i)) { to.delete(); return false }
        to.setLastModified(System.currentTimeMillis())
        return true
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
        MediaStoreSaver.saveFileToDownloads(c, f, f.name, i.mimeType)
        f.delete()
        true
    }.getOrDefault(false)

    fun delete(c: Context, i: LibraryItem): Boolean = mine(c, i)?.delete() == true

    /** Only ever a file of this folder. */
    private fun mine(c: Context, i: LibraryItem): File? = Uri.parse(i.uri).path?.let(::File)?.takeIf { it.parentFile?.canonicalPath == dir(c).canonicalPath }

    private fun unique(d: File, name: String): File {
        var f = File(d, name)
        var n = 1
        while (f.exists()) { f = File(d, "${name.substringBeforeLast('.')}_$n" + (name.substringAfterLast('.', "").takeIf { it.isNotEmpty() }?.let { ".$it" } ?: "")); n++ }
        return f
    }
}
