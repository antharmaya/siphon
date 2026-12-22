package com.antharmaya.siphon.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LinkLookTest {
    private val playlist = """{"_type":"playlist","title":"Talks 2026","extractor_key":"YoutubeTab","playlist_count":3,
        "entries":[
          {"_type":"url","url":"https://www.youtube.com/watch?v=a1","title":"One","duration":61},
          {"_type":"url","url":"b2","webpage_url":"https://www.youtube.com/watch?v=b2","title":"Two","duration":3600.5},
          {"_type":"url","url":"c3","title":"No address"},
          {"_type":"url","url":"https://www.youtube.com/watch?v=a1","title":"One again"}
        ]}"""

    @Test
    fun parsesAPlaylistKeepingOnlyQueueableEntries() {
        val look = LinkLooks.parse(playlist) as LinkLook.Collection
        assertEquals("Talks 2026", look.title)
        assertEquals("YoutubeTab", look.site)
        assertEquals(listOf("https://www.youtube.com/watch?v=a1", "https://www.youtube.com/watch?v=b2"), look.entries.map { it.url })
        assertEquals(listOf(1, 2), look.entries.map { it.index })
        assertTrue("3 on the site, 2 usable", look.truncated)
    }

    /** Shape seen from yt-dlp's generic extractor: every video carries the page's own address. */
    @Test
    fun videosOnOnePageStayApart() {
        val page = "https://blog.example/post"
        val look = LinkLooks.parse("""{"_type":"playlist","title":"Post","webpage_url":"$page","entries":[
            {"webpage_url":"$page","url":"https://cdn.example/1.mp4"},{"webpage_url":"$page","url":"https://cdn.example/2.mp4"},
            {"webpage_url":"$page","manifest_url":"https://cdn.example/3.m3u8"},{"webpage_url":"https://blog.example/other"}]}""") as LinkLook.Collection
        assertEquals(
            listOf("https://cdn.example/1.mp4" to page, "https://cdn.example/2.mp4" to page, "https://cdn.example/3.m3u8" to page, "https://blog.example/other" to null),
            look.entries.map { it.url to it.referer },
        )
        assertEquals(listOf(1, 2, 3, 4), look.entries.map { it.index })
    }

    @Test
    fun flattensAChannelsTabsOneLevel() {
        val channel = """{"_type":"playlist","title":"A channel","entries":[
            {"_type":"playlist","title":"Videos","entries":[{"url":"https://v.example/1","title":"v1"},{"url":"https://v.example/2"}]},
            {"_type":"playlist","title":"Shorts","entries":[{"url":"https://v.example/s1"}]}]}"""
        val look = LinkLooks.parse(channel) as LinkLook.Collection
        assertEquals(listOf("https://v.example/1", "https://v.example/2", "https://v.example/s1"), look.entries.map { it.url })
        assertFalse(look.truncated)
        assertEquals("v1", look.entries[0].title)
    }

    @Test
    fun singleVideoAndJunk() {
        val single = LinkLooks.parse("""{"id":"x","title":"A clip","duration":42,"extractor_key":"Vimeo"}""")
        assertEquals(LinkLook.Single("A clip", 42.0, "Vimeo"), single)
        assertEquals(LinkLook.Unknown, LinkLooks.parse("ERROR: Unsupported URL"))
        assertEquals(LinkLook.Unknown, LinkLooks.parse(""))
    }

    @Test
    fun capsLongLists() {
        val entries = (1..30).joinToString(",") { """{"url":"https://v.example/$it"}""" }
        val look = LinkLooks.parse("""{"_type":"playlist","entries":[$entries]}""", cap = 10) as LinkLook.Collection
        assertEquals(10, look.entries.size)
        assertTrue(look.truncated)
    }

    /** Shapes seen from yt-dlp itself (2026-12-22): a YouTube channel tab and a Vimeo channel, capped at 5. */
    @Test
    fun realFlatListings() {
        val yt = """{"_type":"playlist","title":"Blender - Videos","extractor_key":"YoutubeTab","playlist_count":null,"entries":[
            {"_type":"url","url":"https://www.youtube.com/watch?v=pvUy69I_Xuk","webpage_url":null,"title":"What's New in Blender 5.3! Official Overview","duration":1681},
            {"_type":"url","url":"https://www.youtube.com/watch?v=mHrHLqQj7Ts","webpage_url":null,"title":"Making of","duration":280}]}"""
        val a = LinkLooks.parse(yt, cap = 5) as LinkLook.Collection
        assertEquals("https://www.youtube.com/watch?v=pvUy69I_Xuk", a.entries[0].url)
        assertEquals(1681.0, a.entries[0].durationSec)
        assertFalse("2 of a cap of 5: that's all there is", a.truncated)
        val vimeo = """{"_type":"playlist","title":"Vimeo Staff Picks","extractor_key":"VimeoChannel","entries":[
            {"_type":"url","url":"https://vimeo.com/channels/staffpicks/1187494142","title":"Arc&#039;teryx: Yang Xiaohua &amp; friends","duration":null}]}"""
        val b = LinkLooks.parse(vimeo, cap = 1) as LinkLook.Collection
        assertEquals("Arc'teryx: Yang Xiaohua & friends", b.entries[0].title)
        assertTrue("a full page may have more", b.truncated)
    }

    @Test
    fun durations() {
        assertEquals("0:42", LinkLooks.formatDuration(42.0))
        assertEquals("12:04", LinkLooks.formatDuration(724.0))
        assertEquals("1:00:01", LinkLooks.formatDuration(3601.0))
        assertEquals("3 h 05 min", LinkLooks.formatDuration(3 * 3600 + 300.0))
        assertEquals("", LinkLooks.formatDuration(null))
    }

    private val es = (1..6).map { LinkLook.Entry(it, "https://v.example/$it", if (it % 2 == 0) "Part $it live" else "Part $it", 60.0) }

    @Test
    fun selectionRules() {
        assertEquals(setOf(1, 2, 3, 4, 5, 6), Selection.all(es))
        assertEquals(setOf(2, 4, 6), Selection.invert(es, setOf(1, 3, 5)))
        val live = Selection.filter(es, "live")
        assertEquals("only what the filter shows flips", setOf(1, 4, 6), Selection.invert(live, setOf(1, 2)))
        assertEquals(setOf(2, 3, 4), Selection.range(es, emptySet(), 4, 2))
        assertEquals(setOf(1, 5, 6), Selection.range(es, setOf(1), 5, 99))
        assertEquals(listOf(2, 4, 6), Selection.filter(es, " LIVE ").map { it.index })
        assertEquals(6, Selection.filter(es, "").size)
    }

    private fun job(key: String, status: String, gid: String? = null, idx: Int? = null) = UnifiedJob(
        origin = JobOrigin.LOCAL, key = key, id = key, url = "https://v.example/$key", status = status, stage = null,
        title = key, subtitleSource = "", preset = null, audioOnly = false, found = emptyList(), tried = emptyList(),
        chosen = null, progress = null, size = null, remote = emptyList(), savedFiles = emptyList(), boxFiles = emptyList(),
        logs = emptyList(), added = "", finished = null, category = null, tags = emptyList(), error = null,
        groupId = gid, groupTitle = gid?.let { "List $it" }, groupIndex = idx,
    )

    @Test
    fun queueShowsEachGroupOnceInPlaylistOrder() {
        // Newest first, as the queue holds them: the group's picks are stored reversed.
        val jobs = listOf(job("new", "pending"), job("g3", "pending", "g", 3), job("g2", "error", "g", 2),
            job("g1", "done", "g", 1), job("old", "done"))
        val rows = QueueGroups.rows(jobs)
        assertEquals(listOf("new", "group:g", "g1", "g2", "g3", "old"), rows.map { it.key })
        val g = rows[1] as QueueRow.Group
        assertEquals("1 of 3 done · 1 failed", QueueGroups.summary(g))
        assertEquals(listOf("new", "group:g", "old"), QueueGroups.rows(jobs, setOf("g")).map { it.key })
    }
}
