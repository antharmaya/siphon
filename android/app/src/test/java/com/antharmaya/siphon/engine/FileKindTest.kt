package com.antharmaya.siphon.engine

import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Any downloadable file, not only media: the same cases as the engine's tests/test_plain_files.py. */
class FileKindTest {
    private val pdf = "%PDF-1.4\n1 0 obj<<>>endobj\ntrailer<<>>\n%%EOF\n"
    private val http = OkHttpClient()

    @Test
    fun dispositionNames() {
        assertEquals("tool-1.0.tar.gz", FileKind.dispositionFilename("attachment; filename=tool-1.0.tar.gz"))
        assertEquals("42v2.pdf", FileKind.dispositionFilename("inline; filename=\"42v2.pdf\""))
        assertEquals(
            "résumé + 2026.pdf",
            FileKind.dispositionFilename("attachment; filename=\"r.pdf\"; filename*=UTF-8''r%C3%A9sum%C3%A9%20+%202026.pdf"),
        )
        assertEquals("café.txt", FileKind.dispositionFilename("attachment; filename*=ISO-8859-1''caf%E9.txt"))
        assertEquals("x.exe", FileKind.dispositionFilename("attachment; filename=\"..\\\\..\\\\x.exe\""))
        assertEquals("passwd", FileKind.dispositionFilename("attachment; filename=\"/etc/passwd\""))
        assertNull(FileKind.dispositionFilename("attachment"))
        assertNull(FileKind.dispositionFilename(null))
    }

    @Test
    fun pageOrFile() {
        assertTrue(FileKind.isPage("text/html; charset=utf-8"))
        assertTrue(FileKind.isPage("application/octet-stream", "\n  <!DOCTYPE html><html>".toByteArray()))
        assertFalse(FileKind.isPage("application/pdf", pdf.toByteArray()))
        assertTrue(FileKind.isFile("text/plain", null, "plain".toByteArray()))
        assertTrue(FileKind.isFile("text/html", "attachment; filename=page.html", "<html>".toByteArray()))
        assertFalse(FileKind.isFile("application/pdf", null, ByteArray(0)))
        assertEquals("gz", FileKind.extForMime("application/gzip"))
        assertEquals("apk", FileKind.extForMime("application/vnd.android.package-archive"))
        assertEquals("", FileKind.extForMime("application/octet-stream"))
    }

    @Test
    fun probeFindsPlainFiles() {
        TestHttpServer(ByteArray(0), contentType = "text/html").use { srv ->
            srv.handle("/dl/release") { TestHttpServer.Reply(302, headers = mapOf("Location" to "/store/7f3a9c?sig=abc")) }
            srv.handle("/store/") {
                TestHttpServer.Reply(206, "\u001f\u008bgz", mapOf(
                    "Content-Type" to "application/octet-stream", "Content-Range" to "bytes 0-3/6048678",
                    "Content-Disposition" to "attachment; filename=tool-1.0.tar.gz",
                ))
            }
            srv.handle("/paper/pdf/42") {
                TestHttpServer.Reply(200, pdf, mapOf("Content-Type" to "application/pdf", "Content-Disposition" to "inline; filename=\"42v2.pdf\""))
            }
            srv.handle("/files/app.apk") { TestHttpServer.Reply(200, "PK\u0003\u0004", mapOf("Content-Type" to "application/vnd.android.package-archive")) }
            srv.handle("/files/notes.txt") { TestHttpServer.Reply(200, "plain text", mapOf("Content-Type" to "text/plain; charset=utf-8")) }
            srv.handle("/files/locked.pdf") { TestHttpServer.Reply(200, "<!DOCTYPE html><html>Sign in</html>", mapOf("Content-Type" to "application/pdf")) }
            srv.handle("/page") { TestHttpServer.Reply(200, "<html><body>hi</body></html>", mapOf("Content-Type" to "text/html")) }

            val rel = DirectProber.probe(http, srv.url("/dl/release"), emptyMap())!!
            assertTrue(rel.isDirectDownload)
            assertEquals("tool-1.0.tar.gz", rel.filename)
            assertEquals(6048678L, rel.contentLength)
            assertTrue(rel.acceptsRanges)
            assertEquals("the asked address, so a resume re-follows the redirect", srv.url("/dl/release"), rel.finalUrl)
            assertEquals("42v2.pdf", DirectProber.probe(http, srv.url("/paper/pdf/42"), emptyMap())!!.filename)
            assertEquals("app.apk", DirectProber.probe(http, srv.url("/files/app.apk"), emptyMap())!!.filename)
            assertTrue(DirectProber.probe(http, srv.url("/files/notes.txt"), emptyMap())!!.isDirectDownload)
            assertFalse(DirectProber.probe(http, srv.url("/files/locked.pdf"), emptyMap())!!.isDirectDownload)
            assertFalse(DirectProber.probe(http, srv.url("/page"), emptyMap())!!.isDirectDownload)
            // Every probe asked for the first 1 KB only.
            assertTrue(srv.hits.filter { it.path != "/dl/release" }.all { it.headers["range"] == "bytes=0-1023" })
        }
    }

    @Test
    fun documentLinksParse() {
        val html = "<meta name=\"citation_pdf_url\" content=\"/pdf/1\">" +
            "<link rel=\"alternate\" type=\"application/pdf\" href=\"https://x.org/2.pdf\">" +
            "<meta name=\"citation_pdf_url\" content=\"/pdf/1\"><link rel=\"stylesheet\" href=\"/s.css\">"
        assertEquals(listOf("https://x.org/pdf/1", "https://x.org/2.pdf"), DocumentFinder.links("https://x.org/abs/1", html))
        assertEquals(emptyList<String>(), DocumentFinder.links("https://x.org/", "<html><video src=a.mp4></html>"))
    }

    @Test
    fun landingPageGivesItsPaper() {
        TestHttpServer(ByteArray(0), contentType = "text/html").use { srv ->
            srv.handle("/abs/42") {
                TestHttpServer.Reply(200, "<html><head><meta name=\"citation_pdf_url\" content=\"/paper/pdf/42\"></head></html>",
                    mapOf("Content-Type" to "text/html; charset=utf-8"))
            }
            srv.handle("/paper/pdf/42") {
                TestHttpServer.Reply(200, pdf, mapOf("Content-Type" to "application/pdf", "Content-Disposition" to "inline; filename=\"42v2.pdf\""))
            }
            val doc = DocumentFinder(http).discover(srv.url("/abs/42")) { u, h -> DirectProber.probe(http, u, h) }
            assertNotNull(doc)
            assertEquals("42v2.pdf", doc!!.filename)
            assertEquals(srv.url("/abs/42"), srv.hits.last().headers["referer"])
            assertNull(DocumentFinder(http).discover(srv.url("/paper/pdf/42")) { u, h -> DirectProber.probe(http, u, h) })
        }
    }
}
