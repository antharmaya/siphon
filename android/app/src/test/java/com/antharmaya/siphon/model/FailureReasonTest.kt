package com.antharmaya.siphon.model

import org.junit.Assert.assertEquals
import org.junit.Test

class FailureReasonTest {
    private fun plain(e: String?) = FailureReason.plain(e)

    @Test
    fun outputCheckFailuresSayWhatCameBack() {
        assertEquals(
            "The site sent a web page instead of the file, often a sign-in or error page.",
            plain("Not saved, the download isn't valid media: HTML page saved as media"),
        )
        assertEquals(
            "Only the start of the stream came through, not the video itself.",
            plain("Not saved, the download isn't valid media: init-only MP4 (no media payload)"),
        )
        assertEquals("What came back isn't a playable file.", plain("Not saved, the download isn't valid media: truncated"))
    }

    @Test
    fun commonSiteAndNetworkErrors() {
        assertEquals("The site wants you signed in to get this one.",
            plain("ERROR: [youtube] abc123: Sign in to confirm your age. This video may be inappropriate"))
        assertEquals("The site refused the download. It may need its player page or a sign-in.",
            plain("ERROR: unable to download video data: HTTP Error 403: Forbidden"))
        assertEquals("The link is gone or the video was removed.", plain("HTTP Error 404: Not Found"))
        assertEquals("The site is limiting requests. Wait a bit, then retry.", plain("HTTP Error 429: Too Many Requests"))
        assertEquals("Couldn't reach the site. Check your connection, then retry.",
            plain("java.net.UnknownHostException: Unable to resolve host \"x.com\": No address associated with hostname"))
        assertEquals("The site took too long to answer.", plain("java.net.SocketTimeoutException: timeout"))
        assertEquals("Your phone is out of storage.", plain("java.io.IOException: write failed: ENOSPC (No space left on device)"))
        assertEquals("This video is DRM-protected, and Siphon doesn't break DRM.", plain("DRM-protected (widevine)"))
        assertEquals("This isn't available in your country.", plain("The uploader has not made this video available in your country"))
        assertEquals("Siphon couldn't find a video or file on that page.", plain("ERROR: Unsupported URL: https://example.com/"))
    }

    @Test
    fun crypticCodesAndBlanks() {
        assertEquals("The download engine didn't start. Retry, or reinstall if it keeps happening.", plain("pa0"))
        assertEquals("The download stopped without saying why.", plain("  "))
        assertEquals(
            "Tried direct, yt-dlp and embed, and none of them found the file.",
            FailureReason.plain(null, listOf("direct" to "no", "yt-dlp" to "no", "embed" to "no", "yt-dlp" to "again")),
        )
    }

    @Test
    fun unknownErrorsKeepTheirFirstLineWithoutPrefixes() {
        assertEquals("Merger exited with code 1.", plain("ERROR: [Merger] Merger exited with code 1\nffmpeg: blah"))
        assertEquals("A download is using yt-dlp. Try again when it finishes.",
            plain("java.lang.IllegalStateException: A download is using yt-dlp. Try again when it finishes."))
        val long = plain("x".repeat(300))
        assertEquals(138, long.length)
        assertEquals('…', long.last())
    }
}
