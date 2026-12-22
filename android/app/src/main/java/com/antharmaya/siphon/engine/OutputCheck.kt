package com.antharmaya.siphon.engine

import java.io.File
import java.io.RandomAccessFile

/**
 * The phone's copy of the engine's byte checks (`validate.inspect_media_bytes`): a job is not
 * done until each file it saves is real media. Catches empty files, HTML/JSON error pages, HLS
 * playlists and DASH manifests saved under a media name, CMAF init segments with no media
 * (ftyp + moov, no mdat), and headers that don't match the extension.
 */
object OutputCheck {
    data class Result(val ok: Boolean, val reason: String? = null)

    private val MEDIA_EXTS = setOf("mp4", "m4v", "mov", "webm", "mkv", "mp3", "m4a", "aac", "opus", "ogg", "flac", "wav")
    private val MP4_FAMILY = setOf("mp4", "m4v", "m4a", "mov")
    private val IMAGE_EXTS = setOf("jpg", "jpeg", "png", "webp", "gif", "avif")
    private val HTML = Regex("""^\s*(?:<!doctype\s+html|<html\b|<head\b|<body\b|<script\b)""", RegexOption.IGNORE_CASE)
    private val XML_MANIFEST = Regex("""^\s*(?:<\?xml\b|<MPD\b)""", RegexOption.IGNORE_CASE)
    private val JSON_ERROR = Regex("""^\s*\{\s*"(?:error|errors|message|detail)"\s*:""", RegexOption.IGNORE_CASE)

    /** Check [file] as if it were saved under [name] (the extension decides what it must be). */
    fun inspect(file: File, name: String = file.name): Result {
        if (!file.isFile) return Result(false, "missing file: $name")
        val size = file.length()
        if (size == 0L) return Result(false, "empty file (0 bytes): $name")
        val ext = name.substringAfterLast('.', "").lowercase()
        val head = file.inputStream().use { input ->
            val buf = ByteArray(512)
            var n = 0
            while (n < buf.size) {
                val r = input.read(buf, n, buf.size - n)
                if (r < 0) break
                n += r
            }
            buf.copyOf(n)
        }
        val text = String(head, Charsets.ISO_8859_1)
        val asMedia = ext in MEDIA_EXTS || ext in IMAGE_EXTS || ext == "pdf"

        if (text.trimStart().startsWith("#EXTM3U")) {
            return if (ext in MEDIA_EXTS) Result(false, "HLS playlist saved with a media extension") else Result(true)
        }
        if (HTML.containsMatchIn(text) && HTML.find(text)?.range?.first == 0) {
            return if (asMedia) Result(false, "HTML page (login or error) saved as media") else Result(true)
        }
        if (JSON_ERROR.find(text)?.range?.first == 0) {
            return if (asMedia) Result(false, "JSON error saved as media") else Result(true)
        }
        if (XML_MANIFEST.find(text)?.range?.first == 0 && ext in MEDIA_EXTS) {
            return Result(false, "XML/DASH manifest saved with a media extension")
        }
        if (ext in MP4_FAMILY) {
            if (head.size < 12 || text.substring(4, 8) != "ftyp") return Result(false, "not a valid MP4 container: $name")
            val boxes = topLevelBoxes(file)
            if ("mdat" !in boxes) {
                return Result(
                    false,
                    if ("moov" in boxes) "init segment only ($size bytes, no media data)" else "MP4 has no media data",
                )
            }
            return Result(true)
        }
        if (ext == "webm" || ext == "mkv") {
            val ebml = head.size >= 4 && head[0] == 0x1A.toByte() && head[1] == 0x45.toByte() &&
                head[2] == 0xDF.toByte() && head[3] == 0xA3.toByte()
            return if (ebml) Result(true) else Result(false, "not a valid Matroska/WebM file: $name")
        }
        if (ext == "pdf") {
            // The spec lets a PDF carry junk before its header; readers look in the first 1 KB.
            return if (text.contains("%PDF-")) Result(true) else Result(false, "not a valid PDF: $name")
        }
        val okImage = when (ext) {
            "png" -> text.startsWith("\u0089PNG\r\n\u001a\n")
            "jpg", "jpeg" -> head.size >= 3 && head[0] == 0xFF.toByte() && head[1] == 0xD8.toByte() && head[2] == 0xFF.toByte()
            "gif" -> text.startsWith("GIF87a") || text.startsWith("GIF89a")
            "webp" -> text.startsWith("RIFF") && head.size >= 12 && text.substring(8, 12) == "WEBP"
            else -> true
        }
        return if (okImage) Result(true) else Result(false, "invalid $ext header: $name")
    }

    /** Top-level ISO-BMFF box types, read without loading the file. */
    fun topLevelBoxes(file: File, max: Int = 64): List<String> {
        val boxes = mutableListOf<String>()
        RandomAccessFile(file, "r").use { raf ->
            val size = raf.length()
            var pos = 0L
            val hdr = ByteArray(8)
            while (pos + 8 <= size && boxes.size < max) {
                raf.seek(pos)
                raf.readFully(hdr)
                var boxSize = ((hdr[0].toLong() and 0xFF) shl 24) or ((hdr[1].toLong() and 0xFF) shl 16) or
                    ((hdr[2].toLong() and 0xFF) shl 8) or (hdr[3].toLong() and 0xFF)
                val type = String(hdr, 4, 4, Charsets.ISO_8859_1)
                if (boxSize == 1L) {
                    if (pos + 16 > size) break
                    boxSize = raf.readLong()
                    if (boxSize < 16) break
                } else if (boxSize == 0L) {
                    boxes += type
                    break
                } else if (boxSize < 8) {
                    break
                }
                boxes += type
                pos += boxSize
            }
        }
        return boxes
    }
}
