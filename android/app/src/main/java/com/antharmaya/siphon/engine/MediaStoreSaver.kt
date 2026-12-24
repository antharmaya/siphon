package com.antharmaya.siphon.engine

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import com.antharmaya.siphon.model.SavedFileRef
import com.antharmaya.siphon.model.SiphonFormatters
import java.io.File
import java.io.FileInputStream

object MediaStoreSaver {
    private const val PLAIN = "application/octet-stream"

    fun guessMimeType(name: String, fallback: String? = null): String {
        val ext = name.substringAfterLast('.', "").lowercase()
        if (ext.isNotBlank()) {
            MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)?.let { return it }
        }
        return when (ext) {
            "mkv" -> "video/x-matroska"
            "webm" -> "video/webm"
            "mp4", "m4v" -> "video/mp4"
            "mp3" -> "audio/mpeg"
            "m4a" -> "audio/mp4"
            "opus" -> "audio/opus"
            "flac" -> "audio/flac"
            "srt" -> "application/x-subrip"
            "vtt" -> "text/vtt"
            else -> fallback ?: PLAIN
        }
    }

    fun saveFileToDownloads(
        context: Context,
        sourceFile: File,
        desiredName: String = sourceFile.name,
        mimeType: String? = null,
        /** Inside Downloads/Siphon; empty for Siphon's own folder. */
        folder: String = "",
    ): SavedFileRef {
        val place = if (folder.isBlank()) "Siphon" else "Siphon/$folder"
        val cleanName = SiphonFormatters.sanitizeFilename(desiredName).ifBlank { "siphon_${System.currentTimeMillis()}" }
        val resolvedMime = mimeType ?: guessMimeType(cleanName)
        val size = sourceFile.length()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) move(context, sourceFile, cleanName, resolvedMime, place)?.let { return it }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, cleanName)
                put(MediaStore.Downloads.MIME_TYPE, resolvedMime)
                put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/$place")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            // Android 11 wants what it knows as subtitles or playlists in Movies or Music only. As a plain file it may lie beside its film.
            val uri: Uri = try { resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) } catch (_: IllegalArgumentException) {
                resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values.apply { put(MediaStore.Downloads.MIME_TYPE, PLAIN) })
            }
                ?: throw IllegalStateException("MediaStore failed to allocate Download URI")
            try {
                resolver.openOutputStream(uri)?.use { out ->
                    FileInputStream(sourceFile).use { input ->
                        input.copyTo(out, bufferSize = 64 * 1024)
                    }
                } ?: throw IllegalStateException("Could not open MediaStore output stream")

                val doneValues = ContentValues().apply {
                    put(MediaStore.Downloads.IS_PENDING, 0)
                }
                resolver.update(uri, doneValues, null, null)
                return SavedFileRef(
                    name = cleanName,
                    uri = uri.toString(),
                    path = "${Environment.DIRECTORY_DOWNLOADS}/$place/$cleanName",
                    mimeType = resolvedMime,
                    sizeBytes = size,
                )
            } catch (t: Throwable) {
                resolver.delete(uri, null, null)
                throw t
            }
        } else {
            @Suppress("DEPRECATION")
            val downloadsDir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                place,
            )
            downloadsDir.mkdirs()
            val target = uniqueFile(downloadsDir, cleanName)
            sourceFile.copyTo(target, overwrite = true)
            MediaScannerConnection.scanFile(context, arrayOf(target.absolutePath), arrayOf(resolvedMime), null)
            return SavedFileRef(
                name = target.name,
                uri = Uri.fromFile(target).toString(),
                path = target.absolutePath,
                mimeType = resolvedMime,
                sizeBytes = target.length(),
            )
        }
    }

    /**
     * Android 11 and later let an app put its own files straight into Downloads. A move is instant when both
     * sides are on the same storage; when it isn't possible, null, and the copy below does it.
     */
    @androidx.annotation.RequiresApi(Build.VERSION_CODES.R)
    private fun move(context: Context, from: File, name: String, mime: String, place: String): SavedFileRef? = runCatching {
        @Suppress("DEPRECATION")
        val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), place).apply { mkdirs() }
        val size = from.length()
        val target = uniqueFile(dir, name)
        if (!from.renameTo(target)) return null
        val found = java.util.concurrent.SynchronousQueue<Uri>()
        MediaScannerConnection.scanFile(context, arrayOf(target.path), arrayOf(mime)) { _, uri -> if (uri != null) found.offer(uri, 5, java.util.concurrent.TimeUnit.SECONDS) }
        val seen = found.poll(8, java.util.concurrent.TimeUnit.SECONDS)
        if (seen == null) { target.renameTo(from); return null }
        val uri = android.content.ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI, android.content.ContentUris.parseId(seen))
        SavedFileRef(target.name, uri.toString(), "${Environment.DIRECTORY_DOWNLOADS}/$place/${target.name}", mime, size)
    }.getOrNull()

    private fun uniqueFile(dir: File, name: String): File {
        var candidate = File(dir, name)
        if (!candidate.exists()) return candidate
        val stem = name.substringBeforeLast('.', name)
        val ext = name.substringAfterLast('.', "")
        var idx = 1
        while (candidate.exists()) {
            val next = if (ext.isBlank()) "${stem}_$idx" else "${stem}_$idx.$ext"
            candidate = File(dir, next)
            idx++
        }
        return candidate
    }
}
