package com.antharmaya.siphon.engine

import com.antharmaya.siphon.model.SiphonFormatters
import okhttp3.OkHttpClient
import okhttp3.Request

data class DirectProbe(
    val isDirectDownload: Boolean,
    val filename: String,
    val mimeType: String,
    val contentLength: Long?,
    val acceptsRanges: Boolean,
    val finalUrl: String,
)

/** Is a link itself a file? The phone's mirror of the engine's `siphon.resolve.direct`. */
object DirectProber {
    private val CONTENT_RANGE_TOTAL = Regex("""/(\d+)\s*$""")

    /**
     * One ranged GET of the first 1 KB (HEAD is refused by much signed storage, and only the bytes
     * show a login page sent as "application/pdf"). A page is a page; anything else is the file
     * (see [FileKind]). Null for no answer, for feeds, and for a stream's own list, which [onStream] hears of.
     * Throws [LocalNetworkRefused] when a redirect leads to a more local network than [asked].
     */
    fun probe(httpClient: OkHttpClient, url: String, headers: Map<String, String>, asked: Asked = Asked(url), onStream: () -> Unit = {}): DirectProbe? {
        val resp = try {
            val reqBuilder = Request.Builder().url(url).asked(asked).header("Range", "bytes=0-1023")
            headers.forEach { (k, v) -> reqBuilder.header(k, v) }
            httpClient.newCall(reqBuilder.build()).execute()
        } catch (e: LocalNetworkRefused) {
            throw e
        } catch (_: Exception) {
            return null
        }
        resp.use { r ->
            if (!r.isSuccessful) return null
            val ct = r.header("Content-Type")?.lowercase() ?: ""
            if (ct.contains("mpegurl") || ct.contains("dash+xml")) { onStream(); return null }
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
            if (!FileKind.isAttachment(cd)) FileKind.streamOrListing(head)?.let { if (it != "listing") onStream(); return null }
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
