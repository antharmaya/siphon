package com.antharmaya.siphon.model

import com.antharmaya.siphon.data.SiphonUiState
import com.antharmaya.siphon.engine.PagePeek
import com.antharmaya.siphon.ui.engine.MarkState
import com.antharmaya.siphon.ui.engine.Opening
import com.antharmaya.siphon.ui.engine.Streams
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

class HomeFeedTest {
    private val today = LocalDate.of(2026, 12, 22)
    private fun job(id: String, status: String, stage: String? = null, error: String? = null, percent: Double? = null, gid: String? = null, idx: Int? = null, day: String = "2026-12-22", logs: List<String> = emptyList(), audio: Boolean = false) = UnifiedJob(
        origin = JobOrigin.LOCAL, key = id, id = id, url = "https://v.example/$id", status = status, stage = stage, title = id, subtitleSource = "", preset = null, audioOnly = audio, found = emptyList(), tried = emptyList(),
        chosen = null, progress = percent?.let { JobProgress(it) }, size = null, remote = emptyList(), savedFiles = emptyList(), boxFiles = emptyList(), logs = logs, added = "${day}T08:00:00", finished = null, category = null,
        tags = emptyList(), error = error, groupId = gid, groupTitle = gid?.let { "List" }, groupIndex = idx,
    )

    @Test
    fun headlineAlwaysMatchesWhatIsThere() {
        fun h(vararg j: UnifiedJob) = HomeFeed.of(j.toList(), today).headline
        assertEquals("Found something worth keeping?", h())
        assertEquals("One downloading", h(job("a", "active", "downloading")))
        assertEquals("One downloading, one didn't download", h(job("a", "active"), job("b", "pending"), job("c", "error", error = "x")))
        assertEquals("One downloading, one waiting", h(job("a", "active"), job("b", "pending")))
        assertEquals("Two waiting", h(job("a", "pending"), job("b", "pending")))
        assertEquals("Two need a look", h(job("a", "error"), job("b", "held", "ready")))
        assertEquals("One paused", h(job("a", "paused")))
        assertEquals("Everything's downloaded", h(job("a", "done")))
    }

    @Test
    fun wordsSayWhatIsHappening() {
        assertEquals("Downloading, 64%", JobWords.of(job("a", "active", "downloading", percent = 64.4)).text)
        assertEquals(MarkState.LOOKING, JobWords.of(job("a", "active", "resolving")).mark)
        assertEquals("Recording live", JobWords.of(job("a", "active", "live")).text)
        assertEquals(MarkState.JOINING, JobWords.of(job("a", "active", "downloading", percent = 100.0, logs = listOf("[Merger] Merging formats into x.mp4"))).mark)
        val locked = JobWords.of(job("a", "error", error = "ERROR: login required"))
        assertEquals("Sign-in needed" to Tone.WARN, locked.text to locked.tone)
        assertEquals(MarkState.FAILED, JobWords.of(job("a", "error", error = "HTTP Error 404: Not Found")).mark)
        assertEquals("Sound saved", JobWords.of(job("a", "done", audio = true)).text)
    }

    @Test
    fun anotherMachinesWorkSaysWhichMachine() {
        fun hub(status: String, stage: String) = JobWords.of(job("a", status, stage, percent = 100.0).copy(origin = JobOrigin.BOX, subtitleSource = "Box · siphon-hub"))
        assertEquals("Waiting for siphon-hub", hub("pending", "queued").text)
        assertEquals("Saving on siphon-hub" to MarkState.BACKING_UP, hub("active", "uploading").let { it.text to it.mark })
        assertEquals("On siphon-hub", hub("done", "saved").text)
    }

    @Test
    fun tilesSayWhatsDifferent() {
        assertEquals(
            listOf("FOLLOWING", "Second Date", "Episode 1", "Episode 2: Milk", "Keys"),
            Titles.short(listOf("FOLLOWING", "Second Date.mp4", "The Non-Essentials- Episode 1", "The Non-Essentials - Episode 2: Milk", "The Non-Essentials - Keys")),
        )
        assertEquals("two sharing isn't a series", listOf("A film - one", "A film - two"), Titles.short(listOf("A film - one", "A film - two")))
        assertEquals(listOf("", "x"), Titles.short(listOf(null, "x")))
    }

    @Test
    fun aPlaylistIsOneThingInItsOwnOrder() {
        val jobs = listOf(job("g3", "pending", gid = "g", idx = 3), job("g2", "active", percent = 50.0, gid = "g", idx = 2), job("g1", "done", gid = "g", idx = 1), job("z", "done"))
        val f = HomeFeed.of(jobs, today)
        val g = f.moving.single() as HomeItem.Many
        assertEquals(listOf("g1", "g2", "g3"), g.jobs.map { it.id })
        assertEquals("1 of 3 downloaded", g.words.text)
        assertEquals(.5f, g.progress, .001f)
        assertEquals("z", f.days.single().second.single().key)
        val over = HomeFeed.of(listOf(job("a", "done", gid = "g"), job("b", "error", gid = "g")), today)
        assertEquals("1 saved, 1 didn't download", (over.needs.single() as HomeItem.Many).words.text)
    }

    @Test
    fun daysReadLikePeopleSayThem() {
        assertEquals(listOf("Today", "Yesterday", "This week", "Earlier"), listOf("2026-12-22T01:00", "2026-12-21T01:00", "2026-12-17T01:00", "").map { HomeFeed.day(it, today) })
        assertTrue(HomeFeed.day("2025-03-02T01:00", today).endsWith("2025"))
    }

    @Test
    fun titlesDropWhatFilesNamesAdd() {
        assertEquals("Top 5 AI Breakthroughs of November", SiphonFormatters.cleanTitle("Top 5 AI Breakthroughs of November [B4VNA5cZfNo].mp4"))
        assertEquals("Top 5 [B4VNA5cZfNo]".removeSuffix(" [B4VNA5cZfNo]"), SiphonFormatters.cleanTitle("Top 5 [B4VNA5cZfNo]"))
        assertEquals("tool-1.0.tar.gz", SiphonFormatters.cleanTitle("tool-1.0.tar.gz"))
        assertEquals("Notes [draft]", SiphonFormatters.cleanTitle("Notes [draft]"))
    }

    @Test
    fun aMachineIsNeverSaidToBeWhatItIsNot() {
        assertEquals("This phone does it all", Machine.of(SiphonUiState()).headline)
        assertEquals("Everything is connected", Machine.of(SiphonUiState(boxPaired = true, boxConnected = true)).headline)
        assertEquals(Machine.Contacting, Machine.of(SiphonUiState(boxPaired = true)))
        assertEquals(Machine.OutOfReach("pc", "08:12"), Machine.of(SiphonUiState(boxPaired = true, boxError = "x", boxSeenAt = (8 * 60 + 12) * 60_000L, boxStatus = BoxStatus(host = "pc")), ZoneOffset.UTC))
    }

    @Test
    fun peekReadsAPagesOwnPreview() {
        val p = PagePeek.parse("https://x.org/v/1", """<title>Site</title><meta property="og:title" content="A &amp; B"><meta content='/i.jpg' property='og:image'>""")
        assertEquals("A & B" to "https://x.org/i.jpg", p.title to p.image)
        assertEquals("https://i.example/a?f=1&r=us", PagePeek.parse("https://x.org/", """<meta property="og:image" content="https://i.example/a?f=1&amp;amp;r=us">""").image)
        assertEquals("a site's name is not a title", null, PagePeek.parse("https://www.instagram.com/nasa/", "<title>Instagram</title>").title)
        assertEquals("Only a title", PagePeek.parse("https://x.org", "<title> Only\n a title </title>").title)
    }

    @Test
    fun aPublicPageCannotPointThePhoneInward() {
        com.antharmaya.siphon.engine.TestHttpServer(ByteArray(0), contentType = "text/html").use { srv ->
            srv.handle("/page") { com.antharmaya.siphon.engine.TestHttpServer.Reply(200, """<meta property="og:title" content="T"><meta property="og:image" content="http://inside.example/i.jpg">""", mapOf("Content-Type" to "text/html")) }
            val inside = com.antharmaya.siphon.engine.NetGuard { h -> listOf(java.net.InetAddress.getByName(if (h == "inside.example") "192.168.1.1" else "93.184.216.34")) }
            val p = PagePeek(guard = inside).peek(srv.url("/page"))!!
            assertEquals("T" to null, p.title to p.image)
        }
    }

    @Test
    fun theEngineDrawsEveryStateAndTheOpeningEndsAsTheMark() {
        MarkState.entries.forEach { s -> listOf(0f, .3f, 1f, 2.7f, 9f).forEach { t -> assertEquals(4, Streams.frame(s, t, .5f, listOf(.2f)).lit.size) } }
        Opening.runs.forEachIndexed { i, r ->
            assertEquals("stream $i ends at its outlet", 1f, Opening.head(i, 5f), .001f)
            val tail = r.points.first { it.at >= r.rest }
            val start = Streams.tracks[i].points.first()
            assertEquals(start.x, tail.x, 1.2f)
            assertEquals(start.y, tail.y, 1.2f)
        }
        assertFalse(MarkState.SAVED.live)
    }

    @Test
    fun whatIsHappeningIsSaidWithNumbers() {
        fun at(p: JobProgress?, stage: String = "downloading") = job("a", "active", stage).copy(progress = p)
        assertEquals("Getting the details", JobWords.of(at(null, "resolving")).text)
        assertEquals("Starting the download", JobWords.of(at(null)).text)
        val magnet = at(JobProgress(0.0, done = 0, total = 9)).copy(url = "magnet:?xt=urn:btih:a")
        assertEquals("nothing came yet" to "Connecting to the people who share it", (if (JobWords.of(magnet).text == "Starting the download") "nothing came yet" else JobWords.of(magnet).text) to JobWords.detail(magnet))
        assertEquals("a site that doesn't say how much there is", "Downloading, 3.0 MB so far", JobWords.of(at(JobProgress(done = 3L shl 20))).text)
        assertEquals("5.0 MB of 10.0 MB, 1.3 MB/s, about 8 s left", JobWords.detail(at(JobProgress(50.0, "1.3 MB/s · 4 connections", 5L shl 20, 10L shl 20, 8.0))))
        assertEquals("the sound's own count isn't the whole", "1.3 MB/s", JobWords.detail(at(JobProgress(93.0, "1.3 MB/s", 1L shl 10, 1L shl 20))))
        assertTrue(JobWords.detail(at(null, "resolving"), waited = 20)!!.startsWith("Still waiting for"))
        assertEquals(null, JobWords.detail(job("a", "done")))
    }

    @Test
    fun aDayIsNoName() {
        listOf("23 December 2026", "December 23, 2026", "2026-12-23", "23.12.2026").forEach { assertTrue(it, SiphonFormatters.isOnlyADate(it)) }
        listOf("23 December 2026, the storm", "1984", "Top 10 2026", "Blade Runner 2049").forEach { assertFalse(it, SiphonFormatters.isOnlyADate(it)) }
    }

    @Test fun aKeptPageSaysOnlyWhatIsTrueOfIt() {
        fun kept(status: String, stage: String?) = job("k", status, stage).copy(keeps = true)
        assertEquals("Opening the page", JobWords.of(kept("active", "resolving")).text)
        assertEquals("Keeping it", JobWords.of(kept("active", "downloading")).text)
        assertEquals("Kept", JobWords.of(kept("done", "saved")).text)
        assertEquals(null, JobWords.detail(kept("active", "resolving")))
        val steps = com.antharmaya.siphon.ui.app.steps(kept("active", "downloading"))
        assertEquals(listOf("Opened the page", "Keeping it"), steps.map { it.text })
        assertEquals(listOf(com.antharmaya.siphon.ui.app.Step.At.DONE, com.antharmaya.siphon.ui.app.Step.At.NOW), steps.map { it.at })
    }
}
