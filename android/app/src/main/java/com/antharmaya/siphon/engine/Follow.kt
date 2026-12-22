package com.antharmaya.siphon.engine

import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Share links and short links stand for another address; everything else works on the real one. Desktop twin:
 * resolve/follow.py.
 */
class Follow(private val http: OkHttpClient) {
    /** Where a share link leads, or [url] itself. Asked under Siphon's own name: to a browser some sites only answer with a program. */
    fun real(url: String): String {
        if (!isShort(url)) return url
        val there = runCatching { http.newCall(Request.Builder().url(url).asked(Asked(url)).build()).execute().use { it.request.url.toString() } }.getOrNull() ?: return url
        return if (DOOR.containsMatchIn(there.substringBefore('?'))) url else TRACK.replace(there, "").trimEnd('?', '&')
    }

    companion object {
        private val SHORT = Regex("""^https?://(www\.|m\.)?(instagram\.com/share/|threads\.(net|com)/share/|facebook\.com/share/|fb\.watch/|fb\.me/|reddit\.com/r/[^/]+/s/|redd\.it/|v[mt]\.tiktok\.com/|tiktok\.com/t/|t\.co/|bit\.ly/|tinyurl\.com/|goo\.gl/|pin\.it/|lnkd\.in/|is\.gd/|buff\.ly/|spotify\.link/|on\.soundcloud\.com/)""", RegexOption.IGNORE_CASE)
        private val DOOR = Regex("""/(accounts/)?(log-?in|sign-?in|checkpoint|captcha)(/|$)""", RegexOption.IGNORE_CASE)
        private val TRACK = Regex("""(?<=[?&])(utm_\w+|gwpx|bqrl|igsh|igshid|fbclid|mibextid|share_id|rdt|_t|_r)=[^&#]*&?""")
        fun isShort(url: String) = SHORT.containsMatchIn(url)
    }
}
