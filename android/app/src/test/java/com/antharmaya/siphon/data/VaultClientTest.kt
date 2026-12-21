package com.antharmaya.siphon.data

import com.antharmaya.siphon.engine.TestHttpServer
import com.antharmaya.siphon.engine.TestHttpServer.Reply
import okhttp3.OkHttpClient
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlin.random.Random

class VaultClientTest {
    /** A fake hub + R2: records parts in order and checks the complete call. */
    private class FakeHub(val partSize: Long, val failPart: Int? = null) {
        val srv = TestHttpServer(ByteArray(0))
        val received = sortedMapOf<Int, ByteArray>()
        var completed: String? = null
        var aborted = false

        init {
            srv.handle("/api/vault/uploads") { hit ->
                when {
                    hit.method == "POST" && hit.path == "/api/vault/uploads" -> {
                        val size = Regex("\"size\":(\\d+)").find(String(hit.body))!!.groupValues[1].toLong()
                        val n = ((size + partSize - 1) / partSize).toInt()
                        val parts = (1..n).joinToString(",") { """{"n":$it,"url":"${srv.base}/r2/key?partNumber=$it&uploadId=U"}""" }
                        Reply(200, """{"id":"v_1","key":"u/dev/v_1/a.mp4","partSize":$partSize,"uploadId":"U","parts":[$parts]}""")
                    }
                    hit.method == "POST" && hit.path.endsWith("/complete") -> {
                        completed = String(hit.body)
                        Reply(200, """{"id":"v_1","key":"u/dev/v_1/a.mp4","size":${received.values.sumOf { it.size }}}""")
                    }
                    hit.method == "DELETE" -> { aborted = true; Reply(200, """{"ok":true}""") }
                    else -> Reply(404, """{"error":"nope"}""")
                }
            }
            srv.handle("/r2/") { hit ->
                val n = Regex("partNumber=(\\d+)").find(hit.query!!)!!.groupValues[1].toInt()
                if (n == failPart) return@handle Reply(500)
                received[n] = hit.body
                Reply(200, "", mapOf("ETag" to "\"etag-$n\""))
            }
        }

        fun joined(): ByteArray = ByteArrayOutputStream().apply { received.values.forEach { write(it) } }.toByteArray()
    }

    private fun client(hub: FakeHub, maxInMemory: Long = 32L shl 20) = VaultClient(
        OkHttpClient(),
        baseUrl = { hub.srv.base },
        authHeaders = { mapOf("Authorization" to "Bearer t0k3n") },
        maxPartInMemory = maxInMemory,
        retries = 0,
    )

    @Test
    fun upload_sendsEveryPartAndCompletesWithEtags() {
        val data = Random(1).nextBytes(2_500_000)
        val hub = FakeHub(partSize = 1_000_000)
        hub.srv.use {
            var last = 0L
            val res = client(hub).upload("a.mp4", data.size.toLong(), "video/mp4", { data.inputStream() }, onProgress = { s, _ -> last = s })
            assertEquals("v_1", res.id)
            assertArrayEquals(data, hub.joined())
            assertEquals(3, hub.received.size)
            assertTrue(hub.completed!!.contains("\"etag\":\"etag-3\""))
            assertEquals(data.size.toLong(), last)
            // Hub calls carry auth; presigned R2 PUTs don't.
            assertEquals("Bearer t0k3n", hub.srv.hits.first { it.path == "/api/vault/uploads" }.headers["authorization"])
            assertNull(hub.srv.hits.first { it.path.startsWith("/r2/") }.headers["authorization"])
        }
    }

    @Test
    fun upload_stagesBigPartsOnDisk() {
        val data = Random(2).nextBytes(700_000)
        val hub = FakeHub(partSize = 300_000)
        hub.srv.use {
            client(hub, maxInMemory = 100_000).upload("b.bin", data.size.toLong(), "application/octet-stream", { data.inputStream() })
            assertArrayEquals(data, hub.joined())
        }
    }

    @Test
    fun upload_abortsOnTheHubWhenAPartFails() {
        val data = Random(3).nextBytes(2_000_000)
        val hub = FakeHub(partSize = 1_000_000, failPart = 2)
        hub.srv.use {
            try {
                client(hub).upload("c.mp4", data.size.toLong(), "video/mp4", { data.inputStream() })
                fail("expected failure")
            } catch (_: IOException) {
            }
            assertTrue(hub.aborted)
            assertNull(hub.completed)
        }
    }

    @Test
    fun pairCodes_acceptBoxAndHubFormats() {
        assertEquals("12345678", PairCodes.normalize("1234-5678"))
        assertEquals("ABCDE23456", PairCodes.normalize("abcde-23456"))
        assertEquals("ABCDE23456", PairCodes.normalize(" ABCDE 23456 "))
        assertNull(PairCodes.normalize("1234567"))
        assertNull(PairCodes.normalize("ABCDE-2345O")) // O is not in the hub's alphabet
        assertNull(PairCodes.normalize("ABCD-1234"))
    }
}
