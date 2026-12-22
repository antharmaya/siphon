package com.antharmaya.siphon.engine

import com.antharmaya.siphon.send.DavCarrier
import com.antharmaya.siphon.send.Outgoing
import com.antharmaya.siphon.send.OwnPlace
import com.antharmaya.siphon.send.PlaceRefused
import com.antharmaya.siphon.send.S3Carrier
import java.util.concurrent.ConcurrentHashMap
import okhttp3.OkHttpClient
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Sending from the phone to a person's own places. */
class SendTest {
    private val http = OkHttpClient()
    private fun out(name: String, bytes: ByteArray) = Outgoing(name, bytes.size.toLong(), "video/mp4") { bytes.inputStream() }

    /** A WebDAV server in a few lines: folders, files, sizes. */
    private fun dav(test: (String, ConcurrentHashMap<String, ByteArray>, TestHttpServer) -> Unit) = TestHttpServer(ByteArray(0)).use { s ->
        val files = ConcurrentHashMap<String, ByteArray>()
        val folders = ConcurrentHashMap.newKeySet<String>()
        s.handle("/remote.php") { h ->
            val ok = h.headers["authorization"] == okhttp3.Credentials.basic("ana", "pass")
            when {
                !ok -> TestHttpServer.Reply(401)
                h.method == "PROPFIND" -> if (h.path.trimEnd('/').endsWith("/files/ana")) TestHttpServer.Reply(207, "<x/>") else TestHttpServer.Reply(404)
                h.method == "MKCOL" -> TestHttpServer.Reply(if (folders.add(h.path)) 201 else 405)
                h.method == "PUT" -> { files[h.path] = h.body; TestHttpServer.Reply(201) }
                h.method == "HEAD" -> files[h.path]?.let { TestHttpServer.Reply(200, "", mapOf("Content-Length" to "${it.size}")) } ?: TestHttpServer.Reply(404)
                else -> TestHttpServer.Reply(400)
            }
        }
        test(s.url("").trimEnd('/'), files, s)
    }

    private fun place(at: String) = OwnPlace("1", OwnPlace.DAV, "Home", at, "ana", folder = "Media/Siphon")

    @Test fun nextcloudIsFoundFromItsFrontDoor() = dav { at, files, _ ->
        val c = DavCarrier(http, place(at), "pass")
        c.check()
        var counted = 0L
        assertEquals("clip ä.mp4", c.send(out("clip ä.mp4", ByteArray(5000) { 1 }), { false }) { counted += it })
        assertEquals(5000, files["/remote.php/dav/files/ana/Media/Siphon/clip ä.mp4"]!!.size)
        assertEquals("progress adds up", 5000, counted)
    }

    @Test fun nothingOfTheirsIsOverwritten() = dav { at, files, _ ->
        val c = DavCarrier(http, place(at), "pass")
        c.send(out("a.mp4", ByteArray(10)), { false }) {}
        assertEquals("the same file is already there", "a.mp4", c.send(out("a.mp4", ByteArray(10)), { false }) {})
        assertEquals("another file with that name", "a (2).mp4", c.send(out("a.mp4", ByteArray(11)), { false }) {})
        assertEquals(2, files.size)
    }

    @Test fun aWrongPasswordSaysWhatToDo() = dav { at, _, _ ->
        val e = runCatching { DavCarrier(http, place(at), "nope").check() }.exceptionOrNull()
        assertTrue("$e", e is PlaceRefused && "app password" in e.message!!)
    }

    private fun live(name: String) = System.getenv(name).orEmpty().also { assumeTrue(it.isNotEmpty()) }

    /** Against a real bucket: SIPHON_S3="endpoint bucket key secret". Everything it writes it takes away. */
    @Test fun aRealBucketTakesSmallAndLargeFiles() {
        val (at, bucket, key, secret) = live("SIPHON_S3").split(' ')
        val p = OwnPlace("1", OwnPlace.S3, "R2", at, key, bucket = bucket, folder = "siphon-test/ünï côde")
        val c = S3Carrier(http, p, secret)
        c.check()
        val big = ByteArray(35 * 1024 * 1024) { (it * 31).toByte() }
        for ((n, b) in listOf("small + one&two.bin" to ByteArray(1000) { 7 }, "large (1).bin" to big)) {
            var counted = 0L
            val t0 = System.nanoTime()
            assertEquals(n, c.send(out(n, b), { false }) { counted += it })
            println("LIVE s3: $n ${b.size} in ${(System.nanoTime() - t0) / 1_000_000} ms")
            assertEquals(b.size.toLong(), counted)
            val u = "https://$at/$bucket/".toHttp().newBuilder().addPathSegments("siphon-test").addPathSegment("ünï côde").addPathSegment(n).build()
            http.newCall(c.sign("GET", u, null)).execute().use { r -> assertArrayEquals(b, r.body.bytes()) }
            http.newCall(c.sign("DELETE", u, null)).execute().close()
        }
        val wrong = runCatching { S3Carrier(http, p, "wrong").check() }.exceptionOrNull()
        println("LIVE s3 wrong key: ${wrong?.message}")
        assertTrue(wrong is PlaceRefused)
    }
    private fun String.toHttp() = with(okhttp3.HttpUrl.Companion) { this@toHttp.toHttpUrl() }

    /** Against a real WebDAV server: SIPHON_DAV="address user password". */
    @Test fun aRealWebDavFolderTakesFiles() {
        val (at, user, pass) = live("SIPHON_DAV").split(' ')
        val c = DavCarrier(http, OwnPlace("1", OwnPlace.DAV, "NAS", at, user), pass)
        c.check()
        val b = ByteArray(3_000_000) { (it * 7).toByte() }
        println("LIVE dav: ${c.send(out("näme & more.bin", b), { false }) {}} then ${c.send(out("näme & more.bin", ByteArray(5)), { false }) {}}")
    }
}
