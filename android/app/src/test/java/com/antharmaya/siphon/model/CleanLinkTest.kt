package com.antharmaya.siphon.model

import org.junit.Assert.assertEquals
import org.junit.Test

class CleanLinkTest {
    @Test fun whoSharedALinkIsNotPartOfIt() {
        fun c(u: String) = SiphonFormatters.extractUrlFromShareText("look: $u")
        assertEquals("https://youtu.be/abc?t=42", c("https://youtu.be/abc?si=QxYz_1&t=42"))
        assertEquals("https://www.instagram.com/p/Cu/?img_index=2", c("https://www.instagram.com/p/Cu/?igsh=MTc4&img_index=2"))
        assertEquals("https://open.spotify.com/track/2y8", c("https://open.spotify.com/track/2y8?si=123"))
        assertEquals("https://a.example/x#part", c("https://a.example/x?utm_source=a&utm_medium=b#part"))
    }

    @Test fun everythingElseStaysLetterForLetter() {
        listOf("https://cdn.example/f.mp4?Expires=1&Signature=a%2Fb~c&Key-Pair-Id=K", "https://shop.example/?si=5", "https://www.youtube.com/watch?v=abc&list=PL1", "https://a.example/x?").forEach { assertEquals(it, SiphonFormatters.withoutTracking(it)) }
    }
}
