package com.antharmaya.siphon.data

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import androidx.core.content.FileProvider
import com.antharmaya.siphon.engine.MediaStoreSaver
import com.antharmaya.siphon.model.SiphonFormatters
import java.io.File

/**
 * The folder below: files that have left Downloads and the phone's gallery for Siphon's own storage, which no other app
 * and no gallery can read. Its key is one of the person's own pictures, known by its name and size, so that it can move
 * about and still be itself. Inside: albums, a bin that keeps things [BelowStore.BIN_DAYS] days, and a locked copy that
 * survives Siphon being uninstalled ([LockedCopy]).
 */
object Below {
    fun store(c: Context) = BelowStore(c.filesDir)
    private fun dir(c: Context) = store(c).dir
    private fun from(c: Context) = store(c).from

    /** What is in the folder, newest first. [LibraryItem.folder] is its album. */
    fun load(c: Context): List<LibraryItem> {
        val s = store(c)
        val shelved = s.files()
        // A picture's shape is read once, from the file itself, and remembered.
        val found = shelved.filter { it.shape == null }.mapNotNull { sh -> shapeOf(sh.file)?.let { sh.file.name to it } }.toMap()
        s.setShapes(found)
        return shelved.map { sh -> item(sh.file, sh.album, sh.shape ?: found[sh.file.name]) }
    }

    /** What waits in the bin, newest first; each one's date is the day it went there. */
    fun binned(c: Context): List<LibraryItem> = store(c).binned().map { (f, b) -> item(f, null, null, b.at, b.was) }

    private fun item(f: File, album: String?, shape: Float?, at: Long = f.lastModified(), name: String = f.name) =
        LibraryItem(Uri.fromFile(f).toString(), name, MediaStoreSaver.guessMimeType(name), f.length(), at, SiphonFormatters.shownTitle(name.substringBeforeLast('.')), folder = album, shape = shape)

    private fun shapeOf(f: File): Float? = runCatching {
        when (LibraryItem.kindOf(MediaStoreSaver.guessMimeType(f.name), f.name)) {
            LibraryItem.Kind.PHOTO -> {
                val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                android.graphics.BitmapFactory.decodeFile(f.path, o)
                if (o.outWidth <= 0 || o.outHeight <= 0) return null
                val turned = android.media.ExifInterface(f.path).getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 1) in 5..8
                if (turned) o.outHeight.toFloat() / o.outWidth else o.outWidth.toFloat() / o.outHeight
            }
            LibraryItem.Kind.VIDEO -> {
                val r = android.media.MediaMetadataRetriever()
                try {
                    r.setDataSource(f.path)
                    val w = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toFloatOrNull() ?: return null
                    val h = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toFloatOrNull() ?: return null
                    val turn = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                    if (w <= 0 || h <= 0) null else if (turn % 180 != 0) h / w else w / h
                } finally { runCatching { r.release() } }
            }
            else -> null
        }
    }.getOrNull()?.takeIf { it in .2f..5f }

    fun keyOf(i: LibraryItem): String = "${i.name}|${i.size ?: 0}"

    /** Is this one of the folder's own files, in it or in its bin? Such a thing is never shown outside the folder. */
    fun owns(uri: String): Boolean = uri.startsWith("file:") && Uri.parse(uri).path.orEmpty().let { "/below/" in it || "/below-bin/" in it }

    /**
     * The first half of a move: a checked copy here, with a note of where it lived. The original is taken away after,
     * by whoever may ([bring] for Siphon's own files; Android's own dialog for the phone's).
     */
    fun copyIn(c: Context, i: LibraryItem): File? {
        val to = store(c).unique(dir(c), i.name)
        val copied = runCatching { c.contentResolver.openInputStream(Uri.parse(i.uri))!!.use { s -> to.outputStream().use { s.copyTo(it, 256 * 1024) } }; true }.getOrDefault(false)
        val size = i.size
        if (!copied || to.length() == 0L || (size != null && size > 0 && to.length() != size)) { to.delete(); return null }
        to.setLastModified(System.currentTimeMillis())
        runCatching { File(from(c), to.name).writeText(listOf(column(c, i.uri, "relative_path").orEmpty(), (column(c, i.uri, "datetaken")?.toLongOrNull() ?: i.savedAt).toString()).joinToString("\n")) }
        return to
    }

    /** A copy whose original stayed where it was: it goes, as if it never came. */
    fun drop(c: Context, f: File) { f.delete(); store(c).forgetFile(f.name) }

    fun bring(c: Context, i: LibraryItem): Boolean {
        val f = copyIn(c, i) ?: return false
        if (!LibraryStore.delete(c, i)) { drop(c, f); return false }
        return true
    }

    private fun column(c: Context, uri: String, name: String): String? = runCatching {
        if (!uri.startsWith("content:")) return null
        c.contentResolver.query(Uri.parse(uri), arrayOf(name), null, null, null)?.use { r -> if (r.moveToFirst()) r.getString(0) else null }
    }.getOrNull()

    /** Back where it lived, under its own date, as the phone's gallery knew it. */
    private fun putBack(c: Context, f: File, mime: String, path: String, taken: Long): Boolean {
        if (android.os.Build.VERSION.SDK_INT < 29) return false
        val vol = MediaStore.VOLUME_EXTERNAL_PRIMARY
        val table = when {
            path.startsWith("Download") -> MediaStore.Downloads.getContentUri(vol)
            mime.startsWith("image/") -> MediaStore.Images.Media.getContentUri(vol)
            mime.startsWith("video/") -> MediaStore.Video.Media.getContentUri(vol)
            mime.startsWith("audio/") -> MediaStore.Audio.Media.getContentUri(vol)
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
        val to = store(c).unique(dir(c), SiphonFormatters.sanitizeFilename(name).ifBlank { from.name })
        if (!from.renameTo(to)) { from.copyTo(to, overwrite = true); from.delete() }
        return com.antharmaya.siphon.model.SavedFileRef(to.name, Uri.fromFile(to).toString(), to.path, mime ?: MediaStoreSaver.guessMimeType(to.name), to.length())
    }

    /** A file another app shared, taken straight here: it was never in Downloads or the gallery. */
    fun keepShared(c: Context, u: Uri): Boolean = runCatching {
        val name = SiphonFormatters.sanitizeFilename(SharedFiles.name(c, u) ?: "siphon_${System.currentTimeMillis()}").ifBlank { "siphon_${System.currentTimeMillis()}" }
        val to = store(c).unique(dir(c), name)
        val part = File(dir(c).parentFile, "below-part-${System.nanoTime()}")
        try {
            c.contentResolver.openInputStream(u)!!.use { s -> part.outputStream().use { s.copyTo(it, 256 * 1024) } }
            check(part.length() > 0 && part.renameTo(to))
        } finally { part.delete() }
        true
    }.getOrDefault(false)

    /** Back to Downloads, where the Library and the gallery see it again. */
    fun takeOut(c: Context, i: LibraryItem): Boolean = runCatching {
        val f = mine(c, i) ?: return false
        val note = File(from(c), f.name).takeIf { it.exists() }?.readLines()
        val path = note?.getOrNull(0)?.takeIf { it.isNotBlank() }
        if (path == null || !putBack(c, f, i.mimeType, path, note.getOrNull(1)?.toLongOrNull() ?: 0L)) MediaStoreSaver.saveFileToDownloads(c, f, f.name, i.mimeType)
        drop(c, f)
        true
    }.getOrDefault(false)

    /** Into the bin, where it waits [BelowStore.BIN_DAYS] days. */
    fun delete(c: Context, items: List<LibraryItem>): Int = store(c).toBin(items.mapNotNull { mine(c, it)?.name })

    fun putBack(c: Context, items: List<LibraryItem>): Int = store(c).putBack(items.mapNotNull { binFile(c, it)?.name })

    fun forget(c: Context, items: List<LibraryItem>): Int = store(c).forget(items.mapNotNull { binFile(c, it)?.name })

    fun setAlbum(c: Context, items: List<LibraryItem>, album: String?) = store(c).setAlbum(items.mapNotNull { mine(c, it)?.name }, album)

    /** Only ever a file of this folder. */
    private fun mine(c: Context, i: LibraryItem): File? = Uri.parse(i.uri).path?.let(::File)?.takeIf { it.isFile && it.parentFile?.canonicalPath == dir(c).canonicalPath }
    private fun binFile(c: Context, i: LibraryItem): File? = Uri.parse(i.uri).path?.let(::File)?.takeIf { it.isFile && it.parentFile?.canonicalPath == store(c).bin.canonicalPath }

    /** A link another app can open for a moment, for the person's own Share or "Open with another app". */
    fun shareable(c: Context, i: LibraryItem): Uri? = (mine(c, i) ?: binFile(c, i))?.let { runCatching { FileProvider.getUriForFile(c, c.packageName + ".fileprovider", it) }.getOrNull() }

    /** Where the key picture is on this phone, if it is still here. */
    fun findKey(c: Context, key: String): Uri? = runCatching {
        val name = key.substringBeforeLast('|')
        val size = key.substringAfterLast('|')
        val table = MediaStore.Files.getContentUri("external")
        c.contentResolver.query(table, arrayOf(MediaStore.MediaColumns._ID), "${MediaStore.MediaColumns.DISPLAY_NAME}=? AND ${MediaStore.MediaColumns.SIZE}=?", arrayOf(name, size), null)?.use { r ->
            if (r.moveToFirst()) ContentUris.withAppendedId(table, r.getLong(0)) else null
        }
    }.getOrNull()

    /** What a locked copy did: how many files went in or came out, or why it couldn't. */
    sealed class Copied {
        data class Done(val files: Int) : Copied()
        data object NoKey : Copied()
        data object OtherKey : Copied()
        data object Broken : Copied()
    }

    private fun secret(c: Context, key: String?): ByteArray? = key?.let { findKey(c, it) }?.let { u -> runCatching { c.contentResolver.openInputStream(u)!!.use(LockedCopy::secretOf) }.getOrNull() }

    /** Everything in the folder, sealed with the key picture into [to] (a place the person chose). */
    fun saveCopy(c: Context, key: String?, to: Uri): Copied {
        val secret = secret(c, key) ?: return Copied.NoKey
        val m = store(c).meta()
        val files = store(c).files().map { it.file }
        val entries = files.map { f -> LockedCopy.Entry(f.name, m.albums[f.name], f.lastModified(), f.length(), File(from(c), f.name).takeIf { it.isFile }?.readText().orEmpty()) }
        return runCatching {
            (runCatching { c.contentResolver.openOutputStream(to, "wt") }.getOrNull() ?: c.contentResolver.openOutputStream(to))!!.use { out -> LockedCopy.write(out, secret, entries, { e -> File(dir(c), e.name).inputStream() }) }
            Copied.Done(entries.size)
        }.getOrElse { runCatching { android.provider.DocumentsContract.deleteDocument(c.contentResolver, to) }; Copied.Broken }
    }

    /** A locked copy opened with the key picture: what isn't here already comes back, into its album, under its date. */
    fun openCopy(c: Context, key: String?, from: Uri): Copied {
        val secret = secret(c, key) ?: return Copied.NoKey
        val s = store(c)
        val there = s.files().map { it.file.name to it.file.length() }.toSet()
        var n = 0
        return try {
            c.contentResolver.openInputStream(from)!!.use { input ->
                LockedCopy.read(input, secret) { e, bytes ->
                    if ((e.name to e.size) in there) return@read
                    val name = SiphonFormatters.sanitizeFilename(e.name).ifBlank { "siphon_${System.nanoTime()}" }
                    val part = File(s.dir.parentFile, "below-part-${System.nanoTime()}")
                    try {
                        part.outputStream().use { bytes.copyTo(it, 256 * 1024) }
                        val to = s.unique(s.dir, name)
                        if (!part.renameTo(to)) return@read
                        if (e.modified > 0) to.setLastModified(e.modified)
                        if (e.note.isNotBlank()) runCatching { File(s.from, to.name).writeText(e.note) }
                        e.album?.let { a -> s.setAlbum(listOf(to.name), a) }
                        n++
                    } finally { part.delete() }
                }
            }
            Copied.Done(n)
        } catch (_: LockedCopy.WrongKey) { Copied.OtherKey } catch (_: Exception) { if (n > 0) Copied.Done(n) else Copied.Broken }
    }
}
