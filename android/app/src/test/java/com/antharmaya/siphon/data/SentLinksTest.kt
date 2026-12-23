package com.antharmaya.siphon.data

import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.antharmaya.siphon.SiphonApp
import com.antharmaya.siphon.engine.TestHttpServer
import com.antharmaya.siphon.model.SiphonFormatters
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Links sent from the hub's page: they come to this phone, once, and the hub hears how it goes. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SentLinksTest {
    private fun job(id: String, status: String = "held", stage: String = "phone", dest: String = "phone") =
        """{"id":"$id","url":"https://example.com/$id","status":"$status","stage":"$stage","dest":"$dest","preset":"best","audio":true,"format":"from:https://open.example/$id","title":null,"files":[]}"""

    private fun hub(test: (TestHttpServer, SiphonRepository) -> Unit) = TestHttpServer(ByteArray(0)).use { srv ->
        val repo = ApplicationProvider.getApplicationContext<SiphonApp>().repository
        srv.handle("/api/v1/jobs") { hit ->
            when {
                hit.path.endsWith("/take") -> if ("gone" in hit.path) TestHttpServer.Reply(409, """{"error":"another phone has it"}""") else TestHttpServer.Reply(200, job(hit.path.split('/')[4], "active", "on phone"))
                hit.path.endsWith("/report") -> TestHttpServer.Reply(200, job(hit.path.split('/')[4], "active", "on phone"))
                else -> TestHttpServer.Reply(200, "[${job("song")},${job("gone")},${job("cloud", "active", "resolving", "r2")},${job("other", "held", "ready", "r2")}]")
            }
        }
        repo.prefs.boxUrl = srv.url("").trimEnd('/')
        repo.prefs.boxToken = "t".repeat(40)
        test(srv, repo)
    }

    @Test fun whileAndroidHoldsSiphonBackTheyAreOnlyShown() = hub { srv, repo ->
        assertEquals(listOf("song", "gone"), runBlocking { repo.lookForSent(may = false) }.map { it.id })
        assertTrue(srv.hits.none { it.path.endsWith("/take") })
    }

    @Test fun theyAreTakenOnceAndTheHubHearsHowItGoes() = hub { srv, repo ->
        assertEquals(0, runBlocking { repo.lookForSent(may = true) }.size)
        runBlocking { repo.lookForSent(may = true) }
        assertEquals("the hub was asked once for the one this phone got", 1, srv.hits.count { it.path == "/api/v1/jobs/song/take" })
        val mine = repo.state.value.jobs.filter { it.url.startsWith("https://example.com/") }
        assertEquals("what another phone has, and what the cloud does, isn't here", listOf("https://example.com/song"), mine.map { it.url })
        val had = repo.getLocal(mine[0].id)!!
        assertEquals(listOf("song", "https://open.example/song", true, repo.prefs.defaultPreset.id), listOf(had.hubJob, had.takeFrom, had.audioOnly, had.preset))
        repo.failLocalJob(had.id, "no space left")
        val until = System.currentTimeMillis() + 5_000
        while (srv.hits.none { it.path.endsWith("/report") } && System.currentTimeMillis() < until) Thread.sleep(50)
        val said = String(srv.hits.last { it.path.endsWith("/report") }.body)
        assertTrue(said, "\"error\"" in said && "no space left" in said)
        assertTrue("it isn't handed back to the hub that sent it", srv.hits.none { it.method == "POST" && it.path == "/api/v1/jobs" })
    }

    @Test fun switchedOffNothingIsAsked() = hub { srv, repo ->
        repo.prefs.takesSentLinks = false
        try { assertEquals(0, runBlocking { repo.lookForSent(may = true) }.size); assertEquals(0, srv.hits.size) } finally { repo.prefs.takesSentLinks = true }
    }

    @Test fun theHubsPageOpensTheSheetWithItsLink() {
        fun link(s: String) = SiphonFormatters.sentLink(Uri.parse(s))
        assertEquals("https://example.com/a?b=1&c=2", link("siphon://get?u=https%3A%2F%2Fexample.com%2Fa%3Fb%3D1%26c%3D2"))
        assertEquals("nothing but web addresses", "", link("siphon://get?u=file%3A%2F%2F%2Fetc%2Fhosts"))
        assertEquals("", link("siphon://get"))
        assertNull("an ordinary link is read as before", link("https://example.com/a"))
    }
}
