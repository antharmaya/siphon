package com.antharmaya.siphon.data

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.antharmaya.siphon.engine.PagePeek
import com.antharmaya.siphon.engine.TestHttpServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.net.URI
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class FacesTest {
    private val ctx = ApplicationProvider.getApplicationContext<Application>()
    private fun faces(peek: (String) -> PagePeek.Peek?) = Faces(ctx, CoroutineScope(Dispatchers.Unconfined), peek)

    @Test
    fun aListingsTitlesAreKeptAndItsMissingPicturesFetchedOnce() {
        val asked = AtomicInteger()
        val f = faces { u -> asked.incrementAndGet(); if (u.endsWith("gone")) null else PagePeek.Peek("page title", "https://i.example/$u.jpg".replace("https://v.example/", ""), null) }
        f.learn(mapOf("https://v.example/1" to Face("Listed title", null)))
        f.want(listOf("https://v.example/1", "https://v.example/gone", "https://v.example/1"))
        assertEquals("Listed title" to "https://i.example/1.jpg", f.state.value.of("https://v.example/1")?.let { it.title to it.image })
        assertTrue("nothing left spinning", f.state.value.looking.isEmpty())
        f.want(listOf("https://v.example/1", "https://v.example/gone"))
        assertEquals("a found one and a missing one are both asked once", 2, asked.get())
        assertEquals("survives a restart", "Listed title", faces { null }.state.value.of("https://v.example/1")?.title)
    }

    @Test
    fun aSavedFileKeepsItsPictureOnThePhone() {
        TestHttpServer(ByteArray(0), contentType = "image/png").use { srv ->
            srv.handle("/p.png") { TestHttpServer.Reply(200, "a picture", mapOf("Content-Type" to "image/png")) }
            srv.handle("/login") { TestHttpServer.Reply(200, "<html>", mapOf("Content-Type" to "text/html")) }
            val f = faces { null }
            f.keep(listOf("content://m/1", "content://m/2"), "https://v.example/1", "A film", srv.url("/p.png"))
            f.keep(listOf("content://m/3"), "https://v.example/3", null, srv.url("/login"))
            val kept = f.state.value.kept
            val file = File(URI(kept.getValue("content://m/1").picture!!))
            assertEquals("a picture", file.readText())
            assertNull("a page is not a picture", kept.getValue("content://m/3").picture)
            f.forget("content://m/1")
            assertTrue("still used by the other file", file.exists())
            f.forget("content://m/2")
            assertTrue(!file.exists())
            assertNotNull(f.state.value.kept["content://m/3"])
        }
    }
}
