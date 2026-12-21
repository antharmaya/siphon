package com.antharmaya.siphon.engine

import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import com.antharmaya.siphon.model.SniffedMedia

object WebViewSniffer {
    private val AD_HOSTS = setOf(
        "doubleclick.net",
        "googlesyndication.com",
        "googleadservices.com",
        "google-analytics.com",
        "googletagmanager.com",
        "facebook.net",
        "adnxs.com",
        "scorecardresearch.com",
        "outbrain.com",
        "taboola.com",
    )

    private val MEDIA_EXTENSIONS = listOf(
        ".mp4", ".m4v", ".webm", ".mkv", ".mov", ".m3u8", ".mpd",
        ".mp3", ".m4a", ".aac", ".opus", ".ogg", ".flac",
    )

    const val MSE_HOOK_JS = """
        (function() {
          if (window.__siphonHooked) return;
          window.__siphonHooked = true;
          const origCreate = URL.createObjectURL;
          URL.createObjectURL = function(obj) {
            const url = origCreate.apply(this, arguments);
            try {
              if (obj && (obj instanceof MediaSource || (obj.type && obj.type.startsWith('video')))) {
                window.SiphonBridge && window.SiphonBridge.onBlobDetected(url, document.title || '');
              }
            } catch (_) {}
            return url;
          };
          if (window.MediaSource && MediaSource.prototype.addSourceBuffer) {
            const origAdd = MediaSource.prototype.addSourceBuffer;
            MediaSource.prototype.addSourceBuffer = function(mime) {
              try {
                window.SiphonBridge && window.SiphonBridge.onMediaSourceMime(String(mime), location.href, document.title || '');
              } catch (_) {}
              return origAdd.apply(this, arguments);
            };
          }
        })();
    """

    fun isBlockedAdHost(host: String?): Boolean {
        if (host.isNullOrBlank()) return false
        val lower = host.lowercase()
        return AD_HOSTS.any { lower == it || lower.endsWith(".$it") }
    }

    fun classifyRequest(
        req: WebResourceRequest,
        pageUrl: String?,
        pageTitle: String?,
    ): SniffedMedia? {
        val uri = req.url ?: return null
        val urlStr = uri.toString()
        if (!urlStr.startsWith("http://") && !urlStr.startsWith("https://")) return null

        val lowerPath = (uri.path ?: "").lowercase()
        val accept = req.requestHeaders.entries
            .firstOrNull { it.key.equals("Accept", ignoreCase = true) }
            ?.value?.lowercase() ?: ""

        val kind = when {
            lowerPath.endsWith(".m3u8") || urlStr.contains(".m3u8?") -> "hls"
            lowerPath.endsWith(".mpd") || urlStr.contains(".mpd?") -> "dash"
            MEDIA_EXTENSIONS.any { lowerPath.endsWith(it) || urlStr.contains("$it?") } -> {
                if (lowerPath.endsWith(".mp3") || lowerPath.endsWith(".m4a") || lowerPath.endsWith(".aac") ||
                    lowerPath.endsWith(".opus") || lowerPath.endsWith(".ogg") || lowerPath.endsWith(".flac")
                ) "audio" else "video"
            }
            accept.startsWith("video/") -> "video"
            accept.startsWith("audio/") -> "audio"
            else -> return null
        }

        // Skip segment / CMAF init header noise (e.g. X/Twitter 786B ftypiso5 init.mp4 files).
        val lowerUrl = urlStr.lowercase()
        if (lowerPath.endsWith(".ts") || lowerPath.endsWith(".m4s") ||
            lowerPath.endsWith("/init.mp4") || lowerPath.contains("/init/") ||
            lowerUrl.contains("bytestart=") || lowerUrl.contains("byteend=") ||
            (lowerPath.endsWith(".mp4") && Regex("""/(?:vid|aud)/(?:avc1|mp4a|av01)/\d+""").containsMatchIn(lowerPath) && !lowerUrl.contains("tag="))
        ) return null

        val headers = LinkedHashMap<String, String>()
        req.requestHeaders["User-Agent"]?.let { headers["User-Agent"] = it }
        (req.requestHeaders["Referer"] ?: pageUrl)?.let { headers["Referer"] = it }
        runCatching { CookieManager.getInstance().getCookie(urlStr) }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?.let { headers["Cookie"] = it }

        val mime = when (kind) {
            "hls" -> "application/vnd.apple.mpegurl"
            "dash" -> "application/dash+xml"
            "audio" -> "audio/mp4"
            else -> "video/mp4"
        }
        return SniffedMedia(
            url = urlStr,
            kind = kind,
            mimeType = mime,
            title = pageTitle?.takeIf { it.isNotBlank() },
            headers = headers,
        )
    }
}
