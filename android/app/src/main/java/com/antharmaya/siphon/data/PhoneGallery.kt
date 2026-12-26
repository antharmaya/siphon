package com.antharmaya.siphon.data

import android.Manifest
import android.app.PendingIntent
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.CancellationSignal
import android.provider.MediaStore
import android.util.Size
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import coil3.ImageLoader
import coil3.asImage
import coil3.decode.DataSource
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.ImageFetchResult
import coil3.request.Options
import coil3.size.pxOrElse
import com.antharmaya.siphon.R
import com.antharmaya.siphon.model.say
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/** One of the phone's own folders, or all its videos, or all its photos. The newest comes first. */
data class Album(val id: String, val name: String, val items: List<LibraryItem>)

/**
 * The videos and photos already on the phone, by folder. Only for someone who turned it on: until then nothing
 * is asked of Android and nothing is read. They are shown where they are; nothing is copied or kept.
 */
object PhoneGallery {
    enum class May { ALL, SOME, NONE }

    const val VIDEOS = "videos"
    const val PHOTOS = "photos"

    /** What Android's dialog is asked for. From Android 14 the person may also allow only some. */
    val asks: Array<String> get() = when {
        Build.VERSION.SDK_INT >= 34 -> arrayOf(Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        Build.VERSION.SDK_INT >= 33 -> arrayOf(Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_IMAGES)
        else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
    }

    fun may(c: Context): May {
        val given = asks.filter { ContextCompat.checkSelfPermission(c, it) == PackageManager.PERMISSION_GRANTED }
        return if (asks.filter { it != "android.permission.READ_MEDIA_VISUAL_USER_SELECTED" }.all(given::contains)) May.ALL else if (given.isEmpty()) May.NONE else May.SOME
    }

    /**
     * Every video and photo on the phone, newest first; empty only when Android says there are none. Null when it
     * could not be read just now, so nobody is told the phone has nothing on it when it was only not read.
     */
    suspend fun load(c: Context): List<LibraryItem>? = withContext(Dispatchers.IO) {
        if (may(c) == May.NONE) return@withContext emptyList<LibraryItem>().also { android.util.Log.i("Siphon", "the phone's gallery: not allowed") }
        val films = read(c, MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true) ?: return@withContext null
        val photos = read(c, MediaStore.Images.Media.EXTERNAL_CONTENT_URI, false) ?: return@withContext null
        android.util.Log.i("Siphon", "the phone's gallery: ${films.size} videos, ${photos.size} photos")
        (films + photos).sortedByDescending { it.savedAt }
    }

    // These columns are the same words in both tables, on every Android.
    private fun read(c: Context, table: Uri, film: Boolean): List<LibraryItem>? = runCatching {
        val cols = listOfNotNull("_id", "_display_name", "mime_type", "_size", "datetaken", "date_modified", "bucket_id", "bucket_display_name", "width", "height", if (!film || Build.VERSION.SDK_INT >= 29) "orientation" else null, if (film) "duration" else null).toTypedArray()
        val turn = cols.indexOf("orientation"); val long = cols.indexOf("duration")
        c.contentResolver.query(table, cols, null, null, null)?.use { r ->
            buildList<LibraryItem>(r.count) {
                while (r.moveToNext()) {
                    val name = r.getString(1) ?: continue
                    add(
                        LibraryItem(
                            ContentUris.withAppendedId(table, r.getLong(0)).toString(), name, r.getString(2) ?: if (film) "video/*" else "image/*", r.getLong(3),
                            r.getLong(4).takeIf { it > 0 } ?: (r.getLong(5) * 1000), name.substringBeforeLast('.'), durationMs = if (long >= 0) r.getLong(long).takeIf { it > 0 } else null,
                            folder = r.getString(7) ?: say(R.string.this_phone), folderId = r.getString(6) ?: "0", shape = LibraryStore.shape(r.getInt(8), r.getInt(9), if (turn >= 0) r.getInt(turn) else 0),
                        ),
                    )
                }
            }
        } ?: error("Android gave no answer")
    }.onFailure { android.util.Log.w("Siphon", "the phone's gallery could not be read: $it") }.getOrNull()

    /** All videos and all photos first, then every folder, the one used last in front. [items] are newest first. */
    fun albums(items: List<LibraryItem>): List<Album> {
        val (films, photos) = items.partition { it.kind == LibraryItem.Kind.VIDEO }
        val folders = items.groupBy { it.folderId }.map { (id, l) -> Album("folder:$id", l[0].folder.orEmpty(), l) }
        return listOfNotNull(Album(VIDEOS, say(R.string.all_videos), films).takeIf { films.isNotEmpty() }, Album(PHOTOS, say(R.string.all_photos), photos).takeIf { photos.isNotEmpty() }) + folders
    }

    /** What a search leaves: a folder whose name fits stays whole, of the others only what fits. */
    fun search(albums: List<Album>, query: String): List<Album> {
        val q = query.trim()
        return if (q.isEmpty()) albums else albums.mapNotNull { a -> if (a.name.contains(q, true)) a else a.copy(items = a.items.filter { it.name.contains(q, true) }).takeIf { it.items.isNotEmpty() } }
    }

    /** Other apps' files go to the phone's bin, and Android itself asks first. Before Android 11 there is no such way. */
    fun toBin(c: Context, items: List<LibraryItem>): PendingIntent? =
        if (Build.VERSION.SDK_INT < 30) null else runCatching { MediaStore.createTrashRequest(c.contentResolver, items.map { Uri.parse(it.uri) }, true) }.getOrNull()
}

/** Small pictures of what's on the phone come from Android, which has them ready; a wall of thousands stays quick. */
@RequiresApi(29)
class PhoneThumbs(private val at: Uri, private val options: Options) : Fetcher {
    override suspend fun fetch(): FetchResult? = withContext(Dispatchers.IO) {
        val side = maxOf(options.size.width.pxOrElse { 0 }, options.size.height.pxOrElse { 0 })
        val small = suspendCancellableCoroutine { go ->
            val stop = CancellationSignal()
            go.invokeOnCancellation { stop.cancel() }
            val got = runCatching { options.context.contentResolver.loadThumbnail(at, Size(side, side), stop) }.getOrNull()
            if (go.isActive) go.resumeWith(Result.success(got))
        }
        small?.let { ImageFetchResult(it.asImage(), true, DataSource.DISK) }
    }

    class Factory : Fetcher.Factory<coil3.Uri> {
        override fun create(data: coil3.Uri, options: Options, imageLoader: ImageLoader): Fetcher? {
            val side = maxOf(options.size.width.pxOrElse { 0 }, options.size.height.pxOrElse { 0 })
            return if (data.scheme == "content" && data.authority == MediaStore.AUTHORITY && side in 1..MOST) PhoneThumbs(Uri.parse(data.toString()), options) else null
        }
    }

    companion object { private const val MOST = 640 }
}
