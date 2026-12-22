package com.antharmaya.siphon.engine

import android.content.Context
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build
import com.antharmaya.siphon.model.Phone

/**
 * Asks the device itself what it can show and play, and turns that into what to ask yt-dlp for. A film
 * finer than the screen takes twice the time and room for nothing, and one in a format the chip can't
 * read doesn't play. Nothing here is written for one phone: a tablet, a foldable or next year's
 * flagship each gets its own answer.
 */
object PhoneFit {
    private class Codec(val mime: String, val names: String)
    private val CODECS = listOf(Codec("video/avc", "avc|h264"), Codec("video/x-vnd.on2.vp9", "vp0?9"), Codec("video/hevc", "hev|hvc|h265"), Codec("video/av01", "av01"))
    private val SIZES = listOf(480, 720, 1080, 1440, 2160)

    fun of(context: Context): Phone {
        val side = context.resources.displayMetrics.let { minOf(it.widthPixels, it.heightPixels) }
        return of(side, context.resources.configuration.isScreenHdr) { mime, h -> decodes(mime, h) }
    }

    /** The finest size the screen shows and the chip plays; a size below it when nothing plays at that one. */
    internal fun of(screenSide: Int, hdr: Boolean, plays: (mime: String, height: Int) -> Boolean): Phone {
        val sizes = SIZES.filter { it <= screenSide + 40 }.ifEmpty { listOf(SIZES[0]) }
        fun at(h: Int) = CODECS.filter { plays(it.mime, h) }.map { it.names }
        val h = sizes.lastOrNull { at(it).isNotEmpty() } ?: sizes.last()
        return Phone(h, at(h).ifEmpty { listOf(CODECS[0].names) }, at(2160).isNotEmpty(), hdr)
    }

    private val decoders by lazy { runCatching { MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { !it.isEncoder } }.getOrDefault(emptyList()) }

    /** On the chip, not in software, which stutters and drains the battery. */
    private fun decodes(mime: String, height: Int) = decoders.any { i ->
        i.supportedTypes.any { it.equals(mime, true) } && (if (Build.VERSION.SDK_INT >= 29) i.isHardwareAccelerated else !i.name.startsWith("OMX.google.") && !i.name.startsWith("c2.android.")) &&
            runCatching { i.getCapabilitiesForType(mime).isFormatSupported(MediaFormat.createVideoFormat(mime, height * 16 / 9, height)) }.getOrDefault(false)
    }

    /** yt-dlp's arguments: only what plays, nothing finer than the screen; anything at all rather than nothing. */
    fun args(on: Phone): List<String> {
        val plays = "[vcodec~='^(${on.codecs.joinToString("|")})']"
        // HDR on a screen without it looks washed out.
        return listOf("-f", "bv*$plays+ba/b$plays/bv*+ba/b", "-S", "res:${on.height}" + if (on.hdr) "" else ",+hdr", "--merge-output-format", "mp4/mkv")
    }
}
