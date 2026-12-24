package com.antharmaya.siphon.ui.app

import android.graphics.Bitmap
import coil3.Extras
import coil3.ImageLoader
import coil3.decode.DecodeResult
import coil3.decode.Decoder
import coil3.fetch.SourceFetchResult
import coil3.request.Options
import coil3.toBitmap
import coil3.video.VideoFrameDecoder
import coil3.video.videoFrameMicros
import coil3.video.videoFramePercent
import kotlin.math.sqrt

/**
 * The frame a video is known by. Films open on black, clips on a fade, talks on an empty title: then a later one is
 * tried, and the first with something in it is taken. When all are dark, the liveliest of them.
 */
class BrightFrame : Decoder.Factory {
    private val inner = VideoFrameDecoder.Factory()

    override fun create(result: SourceFetchResult, options: Options, imageLoader: ImageLoader): Decoder? {
        inner.create(result, options, imageLoader) ?: return null
        return Decoder {
            var best: DecodeResult? = null
            var most = -1.0
            for (at in PLACES) {
                val there = options.extras.newBuilder().apply { if (at == null) set(Extras.Key.videoFrameMicros, START) else { set(Extras.Key.videoFrameMicros, -1L); set(Extras.Key.videoFramePercent, at) } }.build()
                val r = runCatching { inner.create(result, options.copy(extras = there), imageLoader)?.decode() }.getOrElse { if (best == null && at == PLACES.last()) throw it else null } ?: continue
                val life = life(small(r.image.toBitmap()))
                if (life > most) { most = life; best = r }
                if (life >= ENOUGH) break
            }
            best
        }
    }

    private fun small(b: Bitmap): IntArray {
        val soft = if (b.config == Bitmap.Config.HARDWARE) b.copy(Bitmap.Config.ARGB_8888, false) else b
        val s = Bitmap.createScaledBitmap(soft, SIDE, SIDE, true)
        return IntArray(SIDE * SIDE).also { s.getPixels(it, 0, SIDE, 0, 0, SIDE, SIDE) }
    }

    companion object {
        private const val START = 2_000_000L
        private const val SIDE = 24
        private val PLACES = listOf(null, .08, .2, .45)
        const val ENOUGH = 22.0

        /** How much there is to see: light, and difference between light and dark. One even colour, black or white, has nearly none. */
        fun life(pixels: IntArray): Double {
            val l = pixels.map { ((it shr 16 and 255) * .299 + (it shr 8 and 255) * .587 + (it and 255) * .114) }
            val mean = l.average()
            val spread = sqrt(l.sumOf { (it - mean) * (it - mean) } / l.size)
            return minOf(spread * 2, mean)
        }
    }
}
