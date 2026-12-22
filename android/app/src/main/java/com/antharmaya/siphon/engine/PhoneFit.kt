package com.antharmaya.siphon.engine

import android.content.Context
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build

/**
 * What this phone can show and play, turned into what to ask yt-dlp for. A film finer than the screen
 * takes twice the time and room for nothing, and one in a format the chip can't read doesn't play.
 */
object PhoneFit {
    private class Codec(val mime: String, val names: String)
    private val CODECS = listOf(Codec("video/avc", "avc|h264"), Codec("video/x-vnd.on2.vp9", "vp0?9"), Codec("video/hevc", "hev|hvc|h265"), Codec("video/av01", "av01"))
    private val SIZES = listOf(480, 720, 1080, 1440, 2160)

    /** The screen's shorter side, as a video height: 1080 for a 1080 x 2340 phone. */
    fun height(context: Context): Int = context.resources.displayMetrics.let { minOf(it.widthPixels, it.heightPixels) }.let { side -> SIZES.lastOrNull { it <= side + 40 } ?: SIZES[0] }

    /** Formats this phone's own chip decodes at [height], as yt-dlp names them. */
    fun codecs(height: Int): List<String> {
        val list = runCatching { MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { !it.isEncoder } }.getOrDefault(emptyList())
        return CODECS.filter { c ->
            list.any { i ->
                i.supportedTypes.any { it.equals(c.mime, true) } && (Build.VERSION.SDK_INT < 29 || i.isHardwareAccelerated) &&
                    runCatching { i.getCapabilitiesForType(c.mime).isFormatSupported(MediaFormat.createVideoFormat(c.mime, height * 16 / 9, height)) }.getOrDefault(false)
            }
        }.map { it.names }.ifEmpty { listOf(CODECS[0].names) }
    }

    /** yt-dlp's arguments: only what plays, nothing finer than the screen; anything at all rather than nothing. */
    fun args(height: Int, codecs: List<String>): List<String> {
        val plays = "[vcodec~='^(${codecs.joinToString("|")})']"
        return listOf("-f", "bv*$plays+ba/b$plays/bv*+ba/b", "-S", "res:$height", "--merge-output-format", "mp4/mkv")
    }
}
