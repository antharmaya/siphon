package com.antharmaya.siphon.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.IntentCompat
import com.antharmaya.siphon.engine.MediaStoreSaver
import com.antharmaya.siphon.model.SavedFileRef
import java.io.File

/** Files another app shares with Siphon ("Get with Siphon" on a video or a document): kept beside the downloads. */
object SharedFiles {
    fun of(i: Intent?): List<Uri> = when (i?.action) {
        Intent.ACTION_SEND -> listOfNotNull(IntentCompat.getParcelableExtra(i, Intent.EXTRA_STREAM, Uri::class.java))
        Intent.ACTION_SEND_MULTIPLE -> IntentCompat.getParcelableArrayListExtra(i, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
        else -> emptyList()
    }.filter { it.scheme == "content" || it.scheme == "file" }

    fun name(c: Context, u: Uri): String? = runCatching {
        c.contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
    }.getOrNull()?.takeIf { it.isNotBlank() } ?: u.lastPathSegment?.substringAfterLast('/')?.takeIf { '.' in it }

    /** Its own name, or when the app sharing it won't say (Android 10 with photos and videos), one made from the time and its type. */
    fun fileName(c: Context, u: Uri): String = name(c, u) ?: ("siphon_${System.currentTimeMillis()}" +
        (c.contentResolver.getType(u)?.takeUnless { it == "*/*" }?.let { android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(it) }?.let { ".$it" } ?: ""))

    fun isTorrent(c: Context, u: Uri): Boolean =
        c.contentResolver.getType(u) == "application/x-bittorrent" || name(c, u)?.endsWith(".torrent", ignoreCase = true) == true

    fun keep(c: Context, u: Uri): SavedFileRef {
        val type = c.contentResolver.getType(u)?.takeUnless { it == "*/*" }
        val name = fileName(c, u)
        val draft = File(c.cacheDir, "shared-${System.nanoTime()}")
        try {
            (c.contentResolver.openInputStream(u) ?: error("nothing to read")).use { input -> draft.outputStream().use { input.copyTo(it, 64 * 1024) } }
            check(draft.length() > 0) { "empty" }
            return MediaStoreSaver.saveFileToDownloads(c, draft, name, type)
        } finally {
            draft.delete()
        }
    }
}
