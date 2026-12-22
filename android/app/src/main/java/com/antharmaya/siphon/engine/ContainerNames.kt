package com.antharmaya.siphon.engine

import java.io.File

/**
 * A saved file's extension must match its container. Mirror of the engine's
 * `validate.name_follows_bytes`: yt-dlp, for one, writes a section clip of an HLS source as MP4
 * bytes but names it .mkv, and MediaStore and players go by the name. One rule for that whole
 * class of bugs, not a fix per site.
 */
object ContainerNames {
    private val MEDIA_EXTS = setOf(
        "mp4", "m4v", "mov", "webm", "mkv", "mp3", "m4a", "m4b", "aac", "opus", "ogg", "flac", "wav", "ts", "m2ts", "mts",
    )

    /** Extensions that already describe each container correctly. */
    private val FITS = mapOf(
        // Any ISO-BMFF file may be named .m4a/.m4b (podcasts and DASH audio carry isom/dash brands).
        "mp4" to setOf("mp4", "m4v", "mov", "m4a", "m4b"),
        "m4a" to setOf("m4a", "m4b", "mp4"),
        "mkv" to setOf("mkv"),
        "webm" to setOf("webm", "mkv"),
        "ts" to setOf("ts", "m2ts", "mts"),
    )

    /** "mp4", "m4a", "mkv", "webm" or "ts" from the first bytes, or null when it can't tell. */
    fun sniff(head: ByteArray): String? {
        if (head.size >= 12 && head[4] == 'f'.code.toByte() && head[5] == 't'.code.toByte() &&
            head[6] == 'y'.code.toByte() && head[7] == 'p'.code.toByte()
        ) {
            val brand = String(head, 8, 4, Charsets.ISO_8859_1)
            return if (brand == "M4A " || brand == "M4B ") "m4a" else "mp4"
        }
        if (head.size >= 4 && head[0] == 0x1A.toByte() && head[1] == 0x45.toByte() &&
            head[2] == 0xDF.toByte() && head[3] == 0xA3.toByte()
        ) {
            val doc = String(head, 0, minOf(64, head.size), Charsets.ISO_8859_1)
            return if (doc.contains("webm")) "webm" else "mkv"
        }
        if (head.size >= 377 && head[0] == 0x47.toByte() && head[188] == 0x47.toByte() && head[376] == 0x47.toByte()) {
            return "ts"
        }
        return null
    }

    fun sniff(file: File): String? = runCatching {
        file.inputStream().use { input ->
            val buf = ByteArray(4096)
            var n = 0
            while (n < buf.size) {
                val r = input.read(buf, n, buf.size - n)
                if (r < 0) break
                n += r
            }
            sniff(buf.copyOf(n))
        }
    }.getOrNull()

    /**
     * The name [file] should be saved under: [name] with its extension swapped for the real
     * container's when they disagree. Names that aren't media, or bytes it can't tell, stay as they are.
     */
    fun followBytes(name: String, file: File): String {
        val dot = name.lastIndexOf('.')
        if (dot <= 0) return name
        val ext = name.substring(dot + 1).lowercase()
        if (ext !in MEDIA_EXTS) return name
        val real = sniff(file) ?: return name
        if (ext in FITS.getValue(real)) return name
        return name.substring(0, dot) + "." + real
    }
}
