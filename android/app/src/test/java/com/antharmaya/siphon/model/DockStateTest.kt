package com.antharmaya.siphon.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DockStateTest {
    private fun job(
        id: String,
        status: String,
        stage: String? = null,
        percent: Double? = null,
        done: Long? = null,
        total: Long? = null,
    ) = UnifiedJob(
        origin = JobOrigin.LOCAL, key = id, id = id, url = "https://example.com/$id", status = status, stage = stage,
        title = id, subtitleSource = "example.com", preset = null, audioOnly = false, found = emptyList(),
        tried = emptyList(), chosen = null,
        progress = if (percent == null && done == null) null else JobProgress(percent = percent, done = done, total = total),
        size = null, remote = emptyList(), savedFiles = emptyList(), boxFiles = emptyList(), logs = emptyList(),
        added = "", finished = null, category = null, tags = emptyList(), error = null,
    )

    private fun of(vararg jobs: UnifiedJob, copied: Boolean = false, news: QueueNews? = null) =
        DockState.of(jobs.toList(), copied, news)

    @Test
    fun idle_offersThePasteOrTheCopiedLink() {
        assertEquals("Paste a link", of().text)
        assertEquals("Get copied link", of(job("a", "done"), copied = true).text)
    }

    @Test
    fun looking_untilSomethingArrives() {
        assertEquals(DockState.Looking(1), of(job("a", "active", "resolving")))
        assertEquals("Looking at 2", of(job("a", "active", "resolving"), job("b", "pending", "queued")).text)
    }

    @Test
    fun arriving_countsWhatIsComingIn_notWhatWaits() {
        val state = of(job("a", "active", "downloading", percent = 40.0), job("b", "pending", "queued"))
        assertEquals(DockState.Arriving(1, 0.4f), state)
        assertEquals("1 arriving", state.text)
    }

    @Test
    fun arriving_weighsByBytesWhenEveryFileSaysItsSize() {
        val state = of(
            job("big", "active", "downloading", percent = 10.0, done = 100, total = 1000),
            job("small", "active", "downloading", percent = 90.0, done = 90, total = 100),
        ) as DockState.Arriving
        assertEquals(17, state.percent)
    }

    @Test
    fun arriving_averagesWhenASizeIsMissing_andCountsASilentFileAsZero() {
        val state = of(
            job("a", "active", "downloading", percent = 80.0),
            job("b", "active", "downloading"),
        ) as DockState.Arriving
        assertEquals(40, state.percent)
        assertNull((of(job("b", "active", "downloading")) as DockState.Arriving).percent)
    }

    @Test
    fun arriving_neverSaysAHundredBeforeItIsSaved() {
        assertEquals(99, (of(job("a", "active", "downloading", percent = 99.9)) as DockState.Arriving).percent)
    }

    @Test
    fun whatNeedsAPerson_comesBeforeWhatIsRunning() {
        val held = job("h", "held", "ready")
        assertEquals(DockState.NeedsYou(held, 0), of(job("a", "active", "downloading", percent = 5.0), held))
        assertEquals("2 need you", of(held, job("i", "held", "ready")).text)
        assertEquals(DockState.Looking(1), of(job("h", "held", "inspecting")))
    }

    @Test
    fun aFailureOrAPause_leavesTheButtonFree() {
        assertEquals("Paste a link", of(job("a", "error", "failed")).text)
        assertEquals(DockState.Idle(false, DockState.PAUSED_UNKNOWN), of(job("a", "paused", "queued")))
    }

    @Test
    fun news_isShownFirst() {
        assertEquals("Saved", of(job("a", "active", "resolving"), news = QueueNews.Saved(1)).text)
        assertEquals("3 saved", of(news = QueueNews.Saved(3)).text)
    }

    @Test
    fun news_onlyComesFromJobsSeenRunning() {
        val done = job("a", "done", "saved")
        assertNull(QueueNews.between(emptyMap(), listOf(done)))
        assertNull(QueueNews.between(mapOf("a" to "done"), listOf(done)))
        assertEquals(QueueNews.Saved(1), QueueNews.between(mapOf("a" to "active"), listOf(done)))
        val failed = job("b", "error", "failed")
        assertEquals(QueueNews.Failed(failed), QueueNews.between(mapOf("b" to "active"), listOf(failed)))
        // A save and a failure at once: the save is the news, the failed card says the rest.
        assertEquals(QueueNews.Saved(1), QueueNews.between(mapOf("a" to "active", "b" to "active"), listOf(done, failed)))
    }
}
