package com.antharmaya.siphon

import com.antharmaya.siphon.model.BoxJob
import com.antharmaya.siphon.model.BoxStatus
import com.antharmaya.siphon.model.SiphonFormatters
import com.antharmaya.siphon.model.SiphonPreset
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SiphonModelsTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun extractUrlFromShareText_handlesSocialShareWrappers() {
        assertEquals(
            "https://x.com/user/status/12345?s=20",
            SiphonFormatters.extractUrlFromShareText("Look at this clip! https://x.com/user/status/12345?s=20. #awesome"),
        )
        assertEquals(
            "https://youtu.be/dQw4w9WgXcQ",
            SiphonFormatters.extractUrlFromShareText("Watch https://youtu.be/dQw4w9WgXcQ)"),
        )
        assertNull(SiphonFormatters.extractUrlFromShareText("just text without links"))
    }

    @Test
    fun inferFilename_prefersContentDispositionThenUrlThenMime() {
        assertEquals(
            "clip final.mp4",
            SiphonFormatters.inferFilename(
                "https://cdn.example.com/123",
                """attachment; filename="clip final.mp4"""",
                "video/mp4",
            ),
        )
        assertEquals(
            "report.pdf",
            SiphonFormatters.inferFilename(
                "https://example.com/files/report.pdf?token=abc",
                null,
                "application/pdf",
            ),
        )
        val generated = SiphonFormatters.inferFilename("https://example.com/stream", null, "video/webm")
        assertTrue(generated.endsWith(".webm"))
    }

    @Test
    fun formatters_renderExpectedUnits() {
        assertEquals("512 B", SiphonFormatters.formatBytes(512))
        assertEquals("1.5 MB", SiphonFormatters.formatBytes(1_572_864))
        assertEquals("2:05", SiphonFormatters.formatDuration(125.0))
        assertEquals("1:01:01", SiphonFormatters.formatDuration(3661.0))
        assertEquals(SiphonPreset.COMPAT, SiphonPreset.fromId("compat"))
        assertEquals(SiphonPreset.BEST, SiphonPreset.fromId("unknown"))
    }

    @Test
    fun apiV1Payloads_decodeCleanly() {
        val statusJson = """
            {"version":"0.4.0","api":1,"tools":{"yt-dlp":"2026.08.19"},"host":"fed",
             "downloads":"/home/u/Downloads","features":["jobs","jobs.pause","jobs.hold"],
             "destinations":["device","box"],"clouds":[{"id":"cloud:gdrive","name":"gdrive","type":"drive"}]}
        """.trimIndent()
        val st = json.decodeFromString<BoxStatus>(statusJson)
        assertEquals("0.4.0", st.version)
        assertEquals("fed", st.host)
        assertEquals(1, st.clouds.size)

        val jobJson = """
            {"id":"a1b2c3d4","url":"https://x.com/i/status/1","status":"held","stage":"ready",
             "title":"Clip","found":[{"kind":"video","source":"ytdlp","title":"Clip",
             "details":{"duration":12.5,"formats":[{"id":"137","ext":"mp4","height":1080,"size":1048576}]}}],
             "tried":[["ytdlp","Twitter (0.4s)"]],"chosen":{"source":"ytdlp","kind":"video","note":"best"}}
        """.trimIndent()
        val job = json.decodeFromString<BoxJob>(jobJson)
        assertEquals("held", job.status)
        assertEquals(1080, job.found.first().details?.formats?.first()?.height)
        assertEquals("ytdlp", job.chosen?.source)
    }
}
