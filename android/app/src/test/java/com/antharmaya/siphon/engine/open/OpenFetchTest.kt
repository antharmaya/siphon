package com.antharmaya.siphon.engine.open

import com.antharmaya.siphon.engine.SegmentedDownloader
import com.antharmaya.siphon.engine.guarded
import com.sun.net.httpserver.HttpServer
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.nio.file.Files
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Test

/** A small site with a post of three pictures, over a real connection. */
class OpenFetchTest {
    private val status = mutableMapOf("/a.png" to 200, "/b.png" to 200, "/c.png" to 200)
    private val asked = mutableListOf<String>()
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/") { x ->
            val path = x.requestURI.path
            synchronized(asked) { asked += path }
            val note = """{"@context":"https://www.w3.org/ns/activitystreams","id":"$base/n","type":"Note","attributedTo":"$base/users/mira","attachment":[${status.keys.joinToString { """{"type":"Document","mediaType":"image/png","url":"$base$it"}""" }}]}"""
            val (code, type, body) = when (path) {
                "/post" -> Triple(200, "text/html", """<link rel="alternate" type="application/activity+json" href="/n">""")
                "/n" -> Triple(200, "application/activity+json", note)
                else -> Triple(status[path] ?: 404, "image/png", "\u0089PNG " + "x".repeat(500))
            }
            val bytes = body.toByteArray(Charsets.ISO_8859_1)
            x.responseHeaders["Content-Type"] = type
            x.sendResponseHeaders(code, bytes.size.toLong())
            x.responseBody.use { it.write(bytes) }
        }
        start()
    }
    private val base: String get() = "http://127.0.0.1:${server.address.port}"
    private val dir: File = Files.createTempDirectory("post").toFile()
    private val http = OkHttpClient().guarded()
    private fun fetch() = OpenFetch(SegmentedDownloader(http)).fetch(OpenWeb(http).read("$base/post")!!.pieces, dir, "$base/post")
    private fun here() = dir.listFiles().orEmpty().map { it.name }.sorted()

    @After fun stop() { server.stop(0); dir.deleteRecursively() }

    @Test fun readsAndBringsAPost() {
        assertNotNull(OpenWeb(http).read("$base/post"))
        assertEquals(0, fetch())
        assertEquals(listOf("0001 mira_n_1.png", "0002 mira_n_2.png", "0003 mira_n_3.png"), here())
        assertEquals("mira_n_1.png", OpenFetch.nameOf(File(dir, here()[0])))
    }

    @Test fun aPieceThatIsGoneIsLeftOut() {
        status["/b.png"] = 404
        assertEquals(1, fetch())
        assertEquals(listOf("0001 mira_n_1.png", "0003 mira_n_3.png"), here())
    }

    @Test fun aFailureIsNotDoneAndCarriesOnFromWhatIsHere() {
        status["/b.png"] = 500
        assertThrows(IOException::class.java) { fetch() }
        assertEquals("the others still came", 2, here().count { it.endsWith(".png") })
        status["/b.png"] = 200
        synchronized(asked) { asked.clear() }
        assertEquals(0, fetch())
        assertEquals("only the missing one is fetched again", setOf("/post", "/n", "/b.png"), asked.toSet())
        assertEquals(3, here().count { it.endsWith(".png") })
    }

    @Test fun allGoneIsAFailure() {
        status.keys.toList().forEach { status[it] = 404 }
        assertThrows(IOException::class.java) { fetch() }
    }
}
