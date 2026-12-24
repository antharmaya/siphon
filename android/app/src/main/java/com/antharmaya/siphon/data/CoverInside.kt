package com.antharmaya.siphon.data

import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import coil3.ImageLoader
import coil3.asImage
import coil3.decode.DataSource
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.ImageFetchResult
import coil3.request.Options
import com.antharmaya.siphon.Covers

/** The cover a song carries inside its own file, for songs whose download brought no picture along. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class CoverInside(private val at: Uri, private val options: Options) : Fetcher {
    override suspend fun fetch(): FetchResult? {
        val r = MediaMetadataRetriever()
        val b = try { r.setDataSource(options.context, at); r.embeddedPicture } catch (_: Exception) { null } finally { runCatching { r.release() } }
        // The same square the phone shows on its card.
        val whole = b?.let { BitmapFactory.decodeByteArray(it, 0, it.size) } ?: throw java.io.IOException("no cover inside")
        return ImageFetchResult(Covers.square(whole).asImage(), true, DataSource.DISK)
    }

    class Factory : Fetcher.Factory<coil3.Uri> {
        override fun create(data: coil3.Uri, options: Options, imageLoader: ImageLoader): Fetcher? =
            data.toString().takeIf { it.startsWith(MARK) }?.let { CoverInside(Uri.parse(it.removePrefix(MARK)), options) }
    }

    companion object {
        private const val MARK = "cover:"
        fun of(uri: String) = MARK + uri
    }
}
