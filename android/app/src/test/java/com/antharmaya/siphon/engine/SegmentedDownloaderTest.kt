package com.antharmaya.siphon.engine

import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlin.random.Random

class SegmentedDownloaderTest {
    private lateinit var dir: File
    private val client = OkHttpClient.Builder().readTimeout(20, TimeUnit.SECONDS).build()

    @Before fun setUp() { dir = Files.createTempDirectory("seg").toFile() }

    @After fun tearDown() { dir.deleteRecursively() }

    private fun data(size: Int) = Random(42).nextBytes(size)

    @Test
    fun multiConnection_downloadsExactBytes() {
        val body = data(5_000_000)
        // A small per-chunk delay so the connections overlap; at full local speed each could finish
        // before the next opened, and the concurrency assertion would be luck.
        TestHttpServer(body, perChunkDelayMs = 2).use { srv ->
            val part = File(dir, "a.part")
            val out = SegmentedDownloader(client, maxConnections = 4, minSplit = 256 * 1024, adaptive = false)
                .download(srv.url(), part)
            assertArrayEquals(body, part.readBytes())
            assertEquals(body.size.toLong(), out.bytes)
            assertEquals(4, out.peakConnections)
            assertTrue(srv.maxConcurrent.get() >= 2)
            assertFalse(SegmentedDownloader.stateFile(part).exists())
        }
    }

    @Test
    fun serverIgnoringRange_fallsBackToOneStream() {
        val body = data(3_000_000)
        TestHttpServer(body, honorRange = false).use { srv ->
            val part = File(dir, "b.part")
            val out = SegmentedDownloader(client, maxConnections = 4, minSplit = 256 * 1024)
                .download(srv.url(), part)
            assertArrayEquals(body, part.readBytes())
            assertEquals(1, out.peakConnections)
        }
    }

    @Test
    fun smallFile_usesOneStream() {
        val body = data(100_000)
        TestHttpServer(body).use { srv ->
            val part = File(dir, "c.part")
            val out = SegmentedDownloader(client, minSplit = 2L shl 20).download(srv.url(), part)
            assertArrayEquals(body, part.readBytes())
            assertEquals(1, out.peakConnections)
        }
    }

    @Test
    fun pauseThenResume_continuesFromCheckpoint() {
        val body = data(6_000_000)
        TestHttpServer(body, perChunkDelayMs = 5).use { srv ->
            val part = File(dir, "d.part")
            val dl = SegmentedDownloader(client, maxConnections = 3, minSplit = 256 * 1024, adaptive = false, tickMs = 50)
            var seen = 0L
            try {
                dl.download(srv.url(), part, isCancelled = { seen > 2_000_000 }, onProgress = { seen = it.done })
                fail("expected a pause")
            } catch (_: SegmentedDownloader.Paused) {
            }
            assertTrue(SegmentedDownloader.stateFile(part).exists())
            val servedBefore = srv.bytesServed.get()
            srv.perChunkDelayMs = 0
            val out = dl.download(srv.url(), part)
            assertArrayEquals(body, part.readBytes())
            assertTrue("resumed from ${out.resumedFrom}", out.resumedFrom > 1_000_000)
            // The second run fetched only what was missing (plus a little overlap at most).
            val second = srv.bytesServed.get() - servedBefore
            assertTrue("second run fetched $second", second < body.size - 1_000_000)
        }
    }

    @Test
    fun changedFileOnServer_restartsInsteadOfMixingBytes() {
        val first = data(4_000_000)
        TestHttpServer(first, perChunkDelayMs = 5).use { srv ->
            val part = File(dir, "e.part")
            val dl = SegmentedDownloader(client, maxConnections = 2, minSplit = 256 * 1024, adaptive = false, tickMs = 50)
            var seen = 0L
            runCatching { dl.download(srv.url(), part, isCancelled = { seen > 1_000_000 }, onProgress = { seen = it.done }) }
            val second = Random(7).nextBytes(4_000_000)
            srv.body = second
            srv.etag = "\"v2\""
            srv.perChunkDelayMs = 0
            dl.download(srv.url(), part)
            assertArrayEquals(second, part.readBytes())
        }
    }

    @Test
    fun adaptive_growsConnectionsWhenEachIsCapped() {
        val body = data(10_000_000)
        // Each connection is capped (~64 KiB per 100 ms ≈ 640 KB/s), so more connections help.
        // Growth needs enough work left (more than 4 steal floors, ~12 s of transfer).
        TestHttpServer(body, perChunkDelayMs = 100).use { srv ->
            val part = File(dir, "f.part")
            val out = SegmentedDownloader(client, maxConnections = 6, minSplit = 256 * 1024, windowMs = 300, tickMs = 50)
                .download(srv.url(), part)
            assertArrayEquals(body, part.readBytes())
            assertTrue("peak ${out.peakConnections}", out.peakConnections >= 2)
        }
    }

    @Test
    fun notFound_failsFast() {
        TestHttpServer(data(10)).use { srv ->
            srv.route("/gone", 404, "")
            try {
                SegmentedDownloader(client).download(srv.url("/gone"), File(dir, "g.part"))
                fail("expected an error")
            } catch (e: SegmentedDownloader.HttpStatus) {
                assertEquals(404, e.code)
            }
        }
    }

    @Test
    fun plan_stealsBackHalfOfBiggestSegment() {
        val plan = SegmentPlan.split(size = 100, parts = 1, minSplit = 10)
        plan.stealFloor = 10
        val a = plan.claim()!!
        assertEquals(0L to 99L, plan.window(a))
        val b = plan.claim()!!
        assertEquals(50L to 99L, plan.window(b))
        assertEquals(0L to 49L, plan.window(a))
        // Too small to steal further.
        plan.stealFloor = 60
        assertEquals(null, plan.claim())
        assertEquals(100L, plan.remainingBytes())
    }
}
