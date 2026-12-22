package com.antharmaya.siphon.engine

import com.antharmaya.siphon.model.SiphonFormatters
import okhttp3.OkHttpClient
import okhttp3.Request

/** Is a link itself a file? The phone's mirror of the engine's `siphon.resolve.direct`. */
object DirectProber {
    private val CONTENT_RANGE_TOTAL = Regex("""/(\d+)\s*$""")

    /**
     * One ranged GET of the first 1 KB (HEAD is refused by much signed storage, and only the bytes
     * show a login page sent as "application/pdf"). A page is a page; anything else is the file
     * (see [FileKind]). Null for no answer, and for HLS/DASH manifests, which yt-dlp takes.
     */
    fun probe(httpClient: OkHttpClient, url: String, headers: Map<String, String>): DirectProbe? {
        val reqBuilder = Request.Builder().url(url).header("Range", "bytes=0-1023")
        headers.forEach { (k, v) -> reqBuilder.header(k, v) }
        val resp = runCatching { httpClient.newCall(reqBuilder.build()).execute() }.getOrNull() ?: return null
        resp.use { r ->
            if (!r.isSuccessful) return null
            val ct = r.header("Content-Type")?.lowercase() ?: ""
            if (ct.contains("mpegurl") || ct.contains("dash+xml")) return null
            val cd = r.header("Content-Disposition")
            val head = runCatching {
                r.body.byteStream().use { input ->
                    val buf = ByteArray(1024)
                    var n = 0
                    while (n < buf.size) {
                        val got = input.read(buf, n, buf.size - n)
                        if (got < 0) break
                        n += got
                    }
                    buf.copyOf(n)
                }
            }.getOrNull() ?: ByteArray(0)
            val total = CONTENT_RANGE_TOTAL.find(r.header("Content-Range").orEmpty())?.groupValues?.get(1)?.toLongOrNull()
            val len = total ?: r.header("Content-Length")?.toLongOrNull()?.takeIf { r.code == 200 }
            val finalUrl = r.request.url.toString()
            return DirectProbe(
                isDirectDownload = FileKind.isFile(ct, cd, head),
                filename = SiphonFormatters.inferFilename(finalUrl, cd, ct),
                mimeType = ct.substringBefore(';').trim().ifBlank { "application/octet-stream" },
                contentLength = len,
                acceptsRanges = r.code == 206 && total != null,
                // The asked address, not the redirect's: release assets and cloud storage redirect to
                // signed, short-lived addresses, and a resumed download must follow the redirect again.
                finalUrl = url,
            )
        }
    }
}
