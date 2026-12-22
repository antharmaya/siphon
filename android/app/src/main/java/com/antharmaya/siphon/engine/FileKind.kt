package com.antharmaya.siphon.engine

import java.io.ByteArrayOutputStream
import java.nio.charset.Charset

/**
 * Is a response a page or a file, and what is the file called? The same rule as the engine's
 * `siphon.media` (is_page, disposition_filename, ext_for_mime), so the phone and the box agree:
 * an HTML page is a page; anything else, or `Content-Disposition: attachment`, is the file.
 */
object FileKind {
    private val PAGE_TYPES = setOf("text/html", "application/xhtml+xml")
    private val HTML_START = Regex("""^\s*(?:\uFEFF)?\s*(?:<!doctype\s+html|<html\b|<head\b|<body\b)""", RegexOption.IGNORE_CASE)
    private val DISP_PARAM = Regex("""(?:^|;)\s*([\w*-]+)\s*=\s*("(?:[^"\\]|\\.)*"|[^;]*)""")

    /** Usual extensions, for types where a guess from the subtype would be wrong. */
    private val MIME_EXT = mapOf(
        "application/pdf" to "pdf", "application/gzip" to "gz", "application/x-gzip" to "gz",
        "application/x-tar" to "tar", "application/zip" to "zip", "application/x-7z-compressed" to "7z",
        "application/vnd.rar" to "rar", "application/x-rar-compressed" to "rar", "application/x-xz" to "xz",
        "application/zstd" to "zst", "application/vnd.android.package-archive" to "apk",
        "application/x-iso9660-image" to "iso", "application/x-msdownload" to "exe",
        "application/x-debian-package" to "deb", "application/epub+zip" to "epub", "application/json" to "json",
        "application/msword" to "doc", "application/vnd.ms-excel" to "xls",
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document" to "docx",
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" to "xlsx",
        "application/vnd.openxmlformats-officedocument.presentationml.presentation" to "pptx",
        "application/xml" to "xml", "text/xml" to "xml", "application/rss+xml" to "xml", "application/atom+xml" to "xml",
        "text/plain" to "txt", "text/csv" to "csv", "text/markdown" to "md",
        "image/jpeg" to "jpg", "image/png" to "png", "image/gif" to "gif", "image/webp" to "webp",
        "image/svg+xml" to "svg", "image/avif" to "avif", "image/heic" to "heic",
        "audio/mpeg" to "mp3", "audio/mp4" to "m4a", "audio/ogg" to "ogg", "audio/opus" to "opus",
        "audio/flac" to "flac", "audio/wav" to "wav", "audio/x-wav" to "wav", "audio/aac" to "aac",
        "video/mp4" to "mp4", "video/webm" to "webm", "video/x-matroska" to "mkv", "video/quicktime" to "mov",
        "video/ogg" to "ogv", "video/3gpp" to "3gp",
    )

    /** A server-side script's address names the script, not what it sends: download.php can answer with a PDF. */
    private val SCRIPT_EXTS = setOf("php", "php5", "phtml", "asp", "aspx", "ashx", "jsp", "jspx", "cgi", "cfm", "do", "action")
    private val XML_ROOT = Regex("""^(?:\s+|<\?.*?\?>|<!--.*?-->|<!DOCTYPE[^>]*>)*+<([\w:.-]+)""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    /** The documents yt-dlp reads as lists or streams. */
    private val LISTING_ROOTS = setOf("rss", "smil", "playlist", "smoothstreamingmedia")

    /**
     * "hls", "dash" or "listing" (a feed or playlist document) by a body's first bytes, else null.
     * Servers send these as text/plain or application/xml, so the type can't be trusted.
     */
    fun streamOrListing(head: ByteArray): String? {
        val text = String(head, Charsets.UTF_8).removePrefix("\uFEFF")
        if (text.trimStart().startsWith("#EXTM3U")) return "hls"
        val root = XML_ROOT.find(text)?.groupValues?.get(1)?.lowercase() ?: return null
        return if (root == "mpd") "dash" else if (root in LISTING_ROOTS) "listing" else null
    }

    /** [name] taken from an address: a script's name gives way to the type's extension (download.php → download.pdf). */
    fun withoutScriptExt(name: String, mime: String?): String {
        val dot = name.lastIndexOf('.')
        if (dot <= 0 || name.substring(dot + 1).lowercase() !in SCRIPT_EXTS) return name
        if (mime.orEmpty().trim().lowercase().startsWith("text/")) return name
        val ext = extForMime(mime)
        return if (ext.isEmpty()) name else name.substring(0, dot) + "." + ext
    }

    fun isPage(contentType: String?, head: ByteArray = ByteArray(0)): Boolean {
        val ct = contentType.orEmpty().substringBefore(';').trim().lowercase()
        // HTML_START is anchored at the start (no MULTILINE), so this checks the first bytes only.
        return ct in PAGE_TYPES || HTML_START.containsMatchIn(String(head, Charsets.UTF_8))
    }

    fun isAttachment(disposition: String?): Boolean =
        disposition.orEmpty().trim().lowercase().startsWith("attachment")

    /** A non-empty response that isn't a page, or one the server marks as an attachment, is a file. */
    fun isFile(contentType: String?, disposition: String?, head: ByteArray): Boolean =
        head.isNotEmpty() && (isAttachment(disposition) || !isPage(contentType, head))

    /**
     * The file name a Content-Disposition header gives (RFC 6266), or null. `filename*=` (RFC 5987)
     * wins; percent-decoding keeps `+` as `+`; any path is cut to its last part.
     */
    fun dispositionFilename(disposition: String?): String? {
        if (disposition.isNullOrBlank()) return null
        val params = mutableMapOf<String, String>()
        for (m in DISP_PARAM.findAll(disposition)) {
            var v = m.groupValues[2].trim()
            if (v.length >= 2 && v.startsWith('"') && v.endsWith('"')) {
                v = v.substring(1, v.length - 1).replace(Regex("""\\(.)"""), "$1")
            }
            params[m.groupValues[1].lowercase()] = v
        }
        var name: String? = null
        params["filename*"]?.let { star ->
            val charset = star.substringBefore('\'', "")
            val value = star.substringAfter('\'', "").substringAfter('\'', "")
            if (value.isNotEmpty()) {
                name = percentDecode(value, charset.ifBlank { "UTF-8" })
            }
        }
        if (name.isNullOrBlank()) name = params["filename"]
        val last = name?.replace('\\', '/')?.substringAfterLast('/')?.trim()?.trim('.')
        return last?.takeIf { it.isNotEmpty() }
    }

    /** The usual extension for a MIME type, without the dot ("" when unknown or generic). */
    fun extForMime(mime: String?): String {
        val m = mime.orEmpty().substringBefore(';').trim().lowercase()
        if (m.isEmpty() || m == "application/octet-stream") return ""
        MIME_EXT[m]?.let { return it }
        val sub = m.substringAfter('/', "").substringAfter("x-").substringBefore('+')
        return sub.takeIf { it.isNotEmpty() && it.length <= 5 && it.all { c -> c.isLetterOrDigit() } } ?: ""
    }

    /** `%XX` decoding that leaves `+` alone (unlike URLDecoder); a bad charset falls back to Latin-1. */
    fun percentDecode(s: String, charsetName: String = "UTF-8"): String {
        val charset = runCatching { Charset.forName(charsetName) }.getOrDefault(Charsets.ISO_8859_1)
        val out = ByteArrayOutputStream()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '%' && i + 2 < s.length) {
                val hex = s.substring(i + 1, i + 3).toIntOrNull(16)
                if (hex != null) {
                    out.write(hex)
                    i += 3
                    continue
                }
            }
            out.write(c.toString().toByteArray(charset))
            i++
        }
        val bytes = out.toByteArray()
        val decoded = String(bytes, charset)
        return if (charset == Charsets.UTF_8 && decoded.contains('\uFFFD')) String(bytes, Charsets.ISO_8859_1) else decoded
    }
}
