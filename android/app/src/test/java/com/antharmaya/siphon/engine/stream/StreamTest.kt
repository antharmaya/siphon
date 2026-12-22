package com.antharmaya.siphon.engine.stream

import com.antharmaya.siphon.engine.Asked
import com.antharmaya.siphon.engine.CaptureInspector
import com.antharmaya.siphon.engine.Films
import com.antharmaya.siphon.engine.LocalNetworkRefused
import com.antharmaya.siphon.engine.NetGuard
import com.antharmaya.siphon.engine.SegmentedDownloader
import com.antharmaya.siphon.model.Phone
import com.antharmaya.siphon.model.SiphonPreset
import com.sun.net.httpserver.HttpServer
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.Random
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

/** Streams from a small server of our own: real pieces in, and the file that comes out opened and counted. */
class StreamTest {
    @get:Rule val tmp = TemporaryFolder()

    /** What a path answers with; null is a 404. Files know ranges. */
    private var site: (String) -> ByteArray? = { null }
    private val hits = CopyOnWriteArrayList<String>()
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        executor = Executors.newCachedThreadPool()
        createContext("/") { ex ->
            val path = ex.requestURI.toString()
            hits += path
            val b = site(path)
            if (b == null) ex.sendResponseHeaders(404, -1)
            else {
                val r = ex.requestHeaders.getFirst("Range")?.let { Regex("""bytes=(\d+)-(\d*)""").find(it) }
                val from = r?.groupValues?.get(1)?.toInt() ?: 0
                val to = r?.groupValues?.get(2)?.toIntOrNull()?.coerceAtMost(b.size - 1) ?: (b.size - 1)
                if (r != null) ex.responseHeaders.add("Content-Range", "bytes $from-$to/${b.size}")
                ex.sendResponseHeaders(if (r != null) 206 else 200, (to - from + 1).toLong())
                runCatching { ex.responseBody.write(b, from, to - from + 1) }
            }
            ex.close()
        }
        start()
    }
    private val base = "http://127.0.0.1:${server.address.port}"
    @After fun close() = server.stop(0)

    private val http = OkHttpClient()
    /** The server's clock, which a live test winds. */
    private var now: () -> Long = { System.currentTimeMillis() }
    private val lists = Lists { u -> http.newCall(Request.Builder().url(u).build()).execute().use { r -> if (!r.isSuccessful) throw IOException("HTTP ${r.code}"); Fetched(r.body.string(), r.request.url.toString(), now()) } }
    private fun hls(want: Want = Want(), path: String = "/list.m3u8") = Hls.open(lists.get(base + path), want, lists)
    private fun dash(want: Want = Want()) = Dash.open(lists.get("$base/list.mpd"), want, lists)

    private fun fetch(second: Long = 40, free: Long = Long.MAX_VALUE) = StreamFetch(http, SegmentedDownloader(http), free = { free }, second = second)
    private val dir by lazy { File(tmp.root, "job") }
    private fun bring(s: Stream, second: Long = 40, isCancelled: () -> Boolean = { false }, finish: () -> Boolean = { false }) = fetch(second).bring(s, dir, emptyMap(), Asked("$base/list"), isCancelled, finish)
    private fun look(s: Stream) = StreamJoin.plan(dir, s).let { Films.look(it.steps, it.out) }
    private fun text(vararg l: String) = l.joinToString("\n").toByteArray()

    private val hi = Films.source("hi.mp4"); private val lo = Films.source("lo.mp4"); private val so = Films.source("so.mp4")

    // ---------------------------------------------------------------- HLS

    @Test
    fun piecesOfOneFile() {
        site = { p -> if (p == "/list.m3u8") Films.bytes("tv.m3u8") else if (p == "/tv.ts") Films.bytes("tv.ts") else null }
        val s = hls()
        assertFalse(s.live)
        assertEquals(8.0, s.seconds!!, 0.1)
        assertEquals(8.0, bring(s).seconds, 0.1)
        look(s).isWhole()
    }

    private val master = text("#EXTM3U", "#EXT-X-VERSION:6",
        "#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"a\",NAME=\"Commentary, live\",DEFAULT=NO,URI=\"none.m3u8\"",
        "#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"a\",NAME=\"Main\",DEFAULT=YES,URI=\"so.m3u8\"",
        "#EXT-X-STREAM-INF:BANDWIDTH=90000,CODECS=\"avc1.42c00a,mp4a.40.2\",RESOLUTION=96x54,AUDIO=\"a\"", "lo.m3u8",
        "#EXT-X-STREAM-INF:BANDWIDTH=150000,CODECS=\"avc1.4d400a,mp4a.40.2\",RESOLUTION=160x90,AUDIO=\"a\"", "hi/list.m3u8",
        "#EXT-X-STREAM-INF:BANDWIDTH=900000,CODECS=\"hvc1.1\",RESOLUTION=1920x1080,AUDIO=\"a\"", "none.m3u8")

    @Test
    fun theQualityAskedForWithTheSoundThatGoesWithIt() {
        val fmp4 = text("#EXTM3U", "#EXT-X-TARGETDURATION:1", "#EXT-X-MAP:URI=\"head.mp4\"", *(0..7).flatMap { listOf("#EXTINF:1,", "$it.m4s") }.toTypedArray(), "#EXT-X-ENDLIST")
        site = { p -> when {
            p == "/list.m3u8" -> master
            p == "/hi/list.m3u8" -> fmp4
            p == "/hi/head.mp4" -> hi.head
            p.startsWith("/hi/") -> later(hi.pieces[p.substringAfterLast('/').substringBefore('.').toInt()], 1.48) // the clock the sound counts on
            else -> Films.bytes(p.drop(1))
        } }
        val plays = Regex("^avc")
        val s = hls(Want(height = 1080, codecs = plays))
        assertEquals(90, s.height)
        bring(s)
        look(s).let { it.isWhole(); assertEquals(90, it.height) }
        dir.deleteRecursively()
        val small = hls(Want(height = 60, codecs = plays))
        assertEquals(54, small.height)
        bring(small)
        look(small).let { it.isWhole(); assertEquals(54, it.height) }
        dir.deleteRecursively()
        val sound = hls(Want(soundOnly = true))
        assertEquals(1, sound.tracks.size)
        bring(sound)
        val p = StreamJoin.plan(dir, sound)
        assertEquals("m4a", p.out.extension)
        assertEquals(8.0, Films.look(p.steps, p.out).sound, 0.2)
    }

    @Test
    fun aNearlyFullPhoneHoldsEachPieceOnce() {
        site = { p -> if (p == "/list.m3u8") Films.bytes("tv.m3u8") else Films.bytes("tv.ts") }
        val s = hls()
        bring(s)
        val p = StreamJoin.plan(dir, s, free = 1000)
        assertTrue(File(dir, "t0").listFiles()!!.none { it.name.endsWith(".p") })
        Films.look(p.steps, p.out).isWhole()
    }

    @Test
    fun soundTakenOutOfAPicture() {
        site = { p -> if (p == "/list.m3u8") Films.bytes("tv.m3u8") else Films.bytes("tv.ts") }
        val s = hls(Want(soundOnly = true))
        bring(s)
        val p = StreamJoin.soundOf(StreamJoin.plan(dir, s))
        Films.look(p.steps, p.out).let { assertEquals(0, it.pictures); assertEquals(8.0, it.sound, 0.2) }
    }

    @Test
    fun aPauseCarriesOnWithWhatIsMissing() {
        val slow = Any()
        site = { p -> if (p == "/list.m3u8") Films.bytes("tv.m3u8") else synchronized(slow) { Thread.sleep(60); Films.bytes("tv.ts") } }
        val s = hls()
        assertThrows(SegmentedDownloader.Paused::class.java) { bring(s, isCancelled = { File(dir, "t0").listFiles().orEmpty().count { it.name.endsWith(".p") } >= 2 }) }
        val had = File(dir, "t0").listFiles()!!.count { it.name.endsWith(".p") }
        assertTrue("some came first: $had", had in 1..6)
        hits.clear()
        bring(hls())
        assertEquals(8 - had, hits.count { it == "/tv.ts" })
        look(s).isWhole()
    }

    @Test
    fun aPieceThatNeverComesFailsAndTheRestIsKept() {
        val lines = Films.bytes("tv.m3u8"); var broken = true
        val b = Films.bytes("tv.ts")
        val cut = Hls.media(Fetched(String(lines), "$base/", 0)).pieces.map { b.copyOfRange(it.at.from.toInt(), (it.at.from + it.at.size!!).toInt()) }
        val list = text("#EXTM3U", "#EXT-X-TARGETDURATION:1", *(0..7).flatMap { listOf("#EXTINF:1,", "$it.ts") }.toTypedArray(), "#EXT-X-ENDLIST")
        site = { p -> if (p == "/list.m3u8") list else if (p == "/5.ts" && broken) null else cut[p[1].digitToInt()] }
        assertThrows(SegmentedDownloader.HttpStatus::class.java) { bring(hls(), second = 10) }
        broken = false
        val s = hls()
        bring(s)
        look(s).isWhole()
    }

    @Test
    fun aPieceTheListLeavesOutIsCounted() {
        val list = text("#EXTM3U", "#EXT-X-TARGETDURATION:1", "#EXT-X-MAP:URI=\"head\"", *(0..7).flatMap { listOfNotNull("#EXTINF:1,", "#EXT-X-GAP".takeIf { _ -> it == 3 }, "$it") }.toTypedArray(), "#EXT-X-ENDLIST")
        site = { p -> if (p == "/list.m3u8") list else if (p == "/head") hi.head else hi.pieces[p.drop(1).toInt()] }
        val s = hls()
        val had = bring(s)
        assertEquals(1.0, had.missed, 0.01)
        assertEquals(7.0, had.seconds, 0.01)
        assertEquals(70, look(s).pictures)
    }

    @Test
    fun aNewClockOnTheWayMovesNothing() {
        // The same eight seconds again, and an advert in another size between them, each on a clock of its own.
        fun part(n: String) = listOf("#EXT-X-DISCONTINUITY", "#EXT-X-MAP:URI=\"/$n/head\"") + (0..7).flatMap { listOf("#EXTINF:1,", "/$n/$it") }
        site = { p -> if (p == "/list.m3u8") text("#EXTM3U", "#EXT-X-TARGETDURATION:1", *(part("hi").drop(1) + part("lo") + part("hi")).toTypedArray(), "#EXT-X-ENDLIST")
            else (if ("/hi/" in p) hi else lo).let { s -> p.substringAfterLast('/').let { if (it == "head") s.head else s.pieces[it.toInt()] } } }
        val s = hls()
        assertEquals(24.0, bring(s).seconds, 0.01)
        look(s).isWhole(sound = false, pictures = 240)
        // Transport streams say so themselves.
        dir.deleteRecursively()
        val list = String(Films.bytes("tv.m3u8")).lines().filter { it.isNotBlank() }
        val pieces = list.dropWhile { !it.startsWith("#EXTINF") }.filter { it != "#EXT-X-ENDLIST" }
        site = { p -> if (p == "/list.m3u8") (list.filter { it !in pieces && it != "#EXT-X-ENDLIST" } + pieces + "#EXT-X-DISCONTINUITY" + pieces + "#EXT-X-ENDLIST").joinToString("\n").toByteArray() else Films.bytes("tv.ts") }
        val ts = hls()
        assertEquals(16.0, bring(ts).seconds, 0.1)
        look(ts).isWhole(pictures = 160)
    }

    // ---------------------------------------------------------------- live

    /** A live stream of eight seconds of film, over and over, [window] of them on offer. Wound by [at], in pieces since it began. */
    private inner class Live(val window: Int = 5, val end: Int = Int.MAX_VALUE, val gone: Set<Int> = emptySet(), val at: () -> Int) {
        fun list(): ByteArray { val n = minOf(at(), end); val from = maxOf(0, n - window); return text("#EXTM3U", "#EXT-X-TARGETDURATION:1", "#EXT-X-MEDIA-SEQUENCE:$from", "#EXT-X-MAP:URI=\"/head\"", *(from until n).flatMap { listOf("#EXTINF:1.0,", "/$it.m4s") }.toTypedArray(), if (n == end) "#EXT-X-ENDLIST" else "#EXT-X-VERSION:6") }
        fun answer(p: String): ByteArray? = when {
            p == "/list.m3u8" -> list()
            p == "/head" -> hi.head
            else -> p.drop(1).removeSuffix(".m4s").toInt().let { if (it in gone || it > at()) null else later(hi.pieces[it % 8], it / 8 * 8) }
        }
    }
    /** The same piece [seconds] later: its own clock moved on, as a real live stream's is. */
    private fun later(b: ByteArray, seconds: Number): ByteArray {
        val i = String(b, Charsets.ISO_8859_1).indexOf("tfdt"); val wide = b[i + 4].toInt() == 1
        val at = java.nio.ByteBuffer.wrap(b.copyOf()); val more = (seconds.toDouble() * 10240).toLong()
        if (wide) at.putLong(i + 8, at.getLong(i + 8) + more) else at.putInt(i + 8, (at.getInt(i + 8) + more).toInt())
        return at.array()
    }

    @Test
    fun aLiveStreamFromNowUntilItEnds() {
        val t0 = System.nanoTime()
        val live = Live(end = 30) { 10 + ((System.nanoTime() - t0) / 40_000_000).toInt() }
        site = live::answer
        val s = hls()
        assertTrue(s.live)
        assertNull(s.seconds)
        val had = bring(s)
        assertEquals("from the third newest piece on", 23.0, had.seconds, 1.0)
        assertEquals(0.0, had.missed, 0.0)
        look(s).let { assertEquals("", it.said); assertEquals((had.seconds * 10).toInt(), it.pictures); assertEquals(had.seconds, it.length, 0.3) }
    }

    @Test
    fun aLiveStreamStopsWhenAsked() {
        val t0 = System.nanoTime()
        site = Live { 10 + ((System.nanoTime() - t0) / 40_000_000).toInt() }::answer
        val s = hls()
        val had = bring(s, finish = { System.nanoTime() - t0 > 500_000_000 })
        assertTrue("${had.seconds}", had.seconds in 8.0..17.0)
        assertEquals((had.seconds * 10).toInt(), look(s).pictures)
    }

    @Test
    fun whatALiveStreamLostIsCounted() {
        val t0 = System.nanoTime()
        site = Live(end = 30, gone = setOf(15, 16)) { 10 + ((System.nanoTime() - t0) / 40_000_000).toInt() }::answer
        val s = hls()
        val had = bring(s)
        assertEquals(2.0, had.missed, 0.0)
        assertEquals("", look(s).said)
    }

    private fun all(keys: IntRange) = keys.all { File(dir, "t0/$it.p").isFile }

    @Test
    fun pausingALiveStreamMissesWhatPassed() {
        var n = 10
        site = Live(end = 40) { n }::answer
        assertThrows(SegmentedDownloader.Paused::class.java) { bring(hls(), isCancelled = { all(7..9) }) }
        n = 12 // back soon enough: nothing is lost
        assertThrows(SegmentedDownloader.Paused::class.java) { bring(hls(), isCancelled = { all(7..11) }) }
        n = 40
        val s = hls()
        val had = bring(s)
        assertEquals("7 to 11, then 35 on", 10.0, had.seconds, 0.0)
        assertEquals("12 to 34", 23.0, had.missed, 0.0)
    }

    @Test
    fun aLiveStreamThatStandsStillIsOver() {
        site = Live { 10 }::answer
        val had = bring(hls(), second = 5)
        assertEquals(3.0, had.seconds, 0.0)
        assertNotNull(had.why)
    }

    @Test
    fun aLiveStreamThatIsGoneStillMakesAFile() {
        var n = 10; var there = true
        val live = Live { n }
        site = { p -> if (there) live.answer(p) else null }
        val streams = Streams(http, SegmentedDownloader(http))
        val asked = Asked("$base/list.m3u8")
        assertNull(streams.runCatching { open(asked.url, emptyMap(), asked, Want(), dir) }.getOrNull()?.takeIf { !it.live })
        assertFalse(Streams.left(dir))
        assertThrows(SegmentedDownloader.Paused::class.java) { bring(hls(), isCancelled = { all(7..9) }) }
        assertTrue(Streams.left(dir))
        there = false; n = 50
        val s = streams.open(asked.url, emptyMap(), asked, Want(), dir)!!
        assertEquals(3.0, bring(s).seconds, 0.0)
        assertEquals(30, look(s).pictures)
        assertThrows(SegmentedDownloader.HttpStatus::class.java) { streams.open(asked.url, emptyMap(), asked, Want(), File(tmp.root, "none")) }
    }

    @Test
    fun aStreamThatStillHasItsStartIsTakenFromThere() {
        val t0 = System.nanoTime()
        val live = Live(window = 1000, end = 30) { 10 + ((System.nanoTime() - t0) / 40_000_000).toInt() }
        site = { p -> live.answer(p)?.let { b -> if (p == "/list.m3u8") String(b).replace("#EXT-X-MEDIA-SEQUENCE", "#EXT-X-PLAYLIST-TYPE:EVENT\n#EXT-X-MEDIA-SEQUENCE").toByteArray() else b } }
        assertEquals(30.0, bring(hls()).seconds, 0.0)
    }

    // ---------------------------------------------------------------- DASH

    private fun mpd(inside: String, head: String = "type=\"static\" mediaPresentationDuration=\"PT8S\"") = """<?xml version="1.0"?><MPD xmlns="urn:mpeg:dash:schema:mpd:2011" $head>$inside</MPD>""".toByteArray()
    private fun rep(id: String, h: Int, codecs: String = "avc1.4d400a", inside: String = "") = """<Representation id="$id" bandwidth="${h * 1000}" height="$h" codecs="$codecs">$inside</Representation>"""
    private fun pieces(p: String): ByteArray? {
        val m = Regex("""/(?:.*/)?(hi|lo|so)[-/](head|\d+)""").find(p) ?: return null
        val of = mapOf("hi" to hi, "lo" to lo, "so" to so).getValue(m.groupValues[1])
        return if (m.groupValues[2] == "head") of.head else of.pieces.getOrNull(m.groupValues[2].toInt() - 1)
    }
    private val template = """<SegmentTemplate timescale="1000" duration="1000" initialization="${'$'}RepresentationID${'$'}/head" media="${'$'}RepresentationID${'$'}/${'$'}Number%05d${'$'}"/>"""

    @Test
    fun dashByNumber() {
        site = { p -> if (p == "/list.mpd") mpd("""<BaseURL>film/</BaseURL><Period><AdaptationSet contentType="video" mimeType="video/mp4">$template${rep("lo", 54)}${rep("hi", 90)}${rep("none", 2160, "av01.0")}</AdaptationSet>
            <AdaptationSet contentType="audio" mimeType="audio/mp4" lang="en"><Role schemeIdUri="urn:mpeg:dash:role:2011" value="commentary"/>$template<Representation id="none" bandwidth="1"/></AdaptationSet>
            <AdaptationSet contentType="audio" mimeType="audio/mp4" lang="en"><Role schemeIdUri="urn:mpeg:dash:role:2011" value="main"/>$template<Representation id="so" bandwidth="16000" codecs="mp4a.40.2"/></AdaptationSet></Period>""") else pieces(p) }
        val s = dash(Want(1080, Regex("^avc")))
        assertEquals(90, s.height)
        assertEquals(8.0, bring(s).seconds, 0.01)
        assertTrue("/film/hi/00003" in hits)
        look(s).isWhole()
    }

    @Test
    fun dashByTimeAndByList() {
        val line = """<SegmentTemplate timescale="10" initialization="hi-head" media="hi-${'$'}Time${'$'}"><SegmentTimeline><S t="0" d="10" r="2"/><S d="10" r="-1"/></SegmentTimeline></SegmentTemplate>"""
        site = { p -> if (p == "/list.mpd") mpd("""<Period><AdaptationSet mimeType="video/mp4">$line${rep("x", 90)}</AdaptationSet><AdaptationSet mimeType="audio/mp4"><Representation id="so" bandwidth="1"><SegmentList timescale="1" duration="1"><Initialization sourceURL="so-head"/>${(1..so.pieces.size).joinToString("") { """<SegmentURL media="so-$it"/>""" }}</SegmentList></Representation></AdaptationSet></Period>""")
            else Regex("/hi-(\\d+)").find(p)?.let { hi.pieces.getOrNull(it.groupValues[1].toInt() / 10) } ?: pieces(p) }
        val s = dash()
        bring(s)
        look(s).isWhole()
    }

    @Test
    fun dashAsTwoWholeFiles() {
        site = { p -> if (p == "/list.mpd") mpd("""<Period><AdaptationSet mimeType="video/webm">${rep("v", 90, "vp9", "<BaseURL>vi.webm</BaseURL><SegmentBase indexRange=\"1-2\"/>")}</AdaptationSet><AdaptationSet mimeType="audio/webm"><Representation id="a" bandwidth="1"><BaseURL>so.webm</BaseURL></Representation></AdaptationSet></Period>""") else Films.bytes(p.drop(1)) }
        val s = dash()
        bring(s)
        assertEquals("webm", StreamJoin.plan(dir, s).out.extension)
        look(s).isWhole()
    }

    @Test
    fun dashInChaptersEachWithItsOwnClock() {
        // The second chapter shows the film's last four seconds, at its own names and a clock that starts at four.
        fun chapter(n: Int, from: Int) = """<Period duration="PT4S"><AdaptationSet mimeType="video/mp4"><SegmentTemplate timescale="1" duration="1" startNumber="$from" presentationTimeOffset="${from - 1}" initialization="hi/head" media="hi/${'$'}Number${'$'}"/>${rep("c$n", 90)}</AdaptationSet></Period>"""
        site = { p -> if (p == "/list.mpd") mpd(chapter(1, 1) + chapter(2, 5)) else pieces(p) }
        val s = dash()
        assertEquals(8.0, bring(s).seconds, 0.01)
        look(s).isWhole(sound = false)
        // And one that plays its first four again, on the same clock as before.
        dir.deleteRecursively()
        site = { p -> if (p == "/list.mpd") mpd(chapter(1, 1) + chapter(2, 1)) else pieces(p) }
        val twice = dash()
        bring(twice)
        look(twice).isWhole(sound = false)
    }

    @Test
    fun aLiveDashStream() {
        val t0 = System.currentTimeMillis()
        now = { t0 + 100_000 + (System.currentTimeMillis() - t0) * 25 } // began 100 seconds ago, and a second passes in 40 ms
        val began = java.time.Instant.ofEpochMilli(t0).toString()
        site = { p -> if (p == "/list.mpd") mpd("""<Period start="PT0S"><AdaptationSet mimeType="video/mp4"><SegmentTemplate timescale="1" duration="1" startNumber="0" initialization="hi/head" media="live/${'$'}Number${'$'}"/>${rep("hi", 90)}</AdaptationSet></Period>""", "type=\"dynamic\" availabilityStartTime=\"$began\" minimumUpdatePeriod=\"PT1S\" timeShiftBufferDepth=\"PT30S\"")
            else if (p.startsWith("/live/")) p.substringAfterLast('/').toInt().let { if (it * 1000L > now() - t0) null else later(hi.pieces[it % 8], it / 8 * 8) } else pieces(p) }
        val s = dash()
        assertTrue(s.live)
        val had = bring(s, finish = { System.currentTimeMillis() - t0 > 700 })
        assertTrue("${had.seconds}", had.seconds in 8.0..22.0)
        assertEquals(0.0, had.missed, 0.0)
        look(s).let { assertEquals("", it.said); assertEquals((had.seconds * 10).toInt(), it.pictures); assertEquals(had.seconds, it.length, 0.3) }
    }

    // ---------------------------------------------------------------- what it won't do

    @Test
    fun protectedStreamsAreNamedAndNotTouched() {
        val list = { key: String -> text("#EXTM3U", "#EXT-X-TARGETDURATION:1", "#EXT-X-KEY:$key", "#EXTINF:1,", "1.ts", "#EXT-X-ENDLIST") }
        for (k in listOf("METHOD=SAMPLE-AES,URI=\"skd://x\",KEYFORMAT=\"com.apple.streamingkeydelivery\"", "METHOD=SAMPLE-AES-CTR,URI=\"data:x\",KEYFORMAT=\"urn:uuid:edef8ba9-79d6-4ace-a3c8-27dcd51d21ed\"")) {
            site = { list(k) }
            assertThrows(Protected::class.java) { hls() }
        }
        site = { list("METHOD=AES-128,URI=\"key\"") }
        assertThrows(NotOurs::class.java) { hls() }
        site = { mpd("""<Period><AdaptationSet mimeType="video/mp4"><ContentProtection schemeIdUri="urn:mpeg:dash:mp4protection:2011" value="cenc"/>$template${rep("hi", 90)}</AdaptationSet></Period>""") }
        assertThrows(Protected::class.java) { dash() }
        assertTrue("no key and no piece was asked for", hits.all { it.startsWith("/list") })
    }

    @Test
    fun aStreamCannotLeadIntoTheHomeNetwork() {
        val guard = NetGuard { h -> listOf(InetAddress.getByAddress(h, if (h == "localhost") byteArrayOf(8, 8, 8, 8) else byteArrayOf(127, 0, 0, 1))) }
        val http = OkHttpClient.Builder().addNetworkInterceptor(guard).build()
        site = { p -> if (p == "/list.m3u8") text("#EXTM3U", "#EXT-X-TARGETDURATION:1", "#EXTINF:1,", "$base/1.ts", "#EXT-X-ENDLIST") else Films.bytes("tv.ts") }
        val s = hls()
        assertThrows(LocalNetworkRefused::class.java) { StreamFetch(http, SegmentedDownloader(http), free = { Long.MAX_VALUE }, second = 10).bring(s, dir, emptyMap(), Asked("http://localhost:${server.address.port}/list.m3u8")) }
        assertFalse("/1.ts" in hits)
    }

    @Test
    fun aFullPhoneKeepsWhatIsLive() {
        site = Live { 10 }::answer
        val had = fetch(free = 1000).bring(hls(), dir, emptyMap(), Asked(base))
        assertEquals("The phone is almost full", had.why)
        site = { p -> if (p == "/list.m3u8") Films.bytes("tv.m3u8") else Films.bytes("tv.ts") }
        assertThrows(IOException::class.java) { fetch(free = 1000).bring(hls(), File(tmp.root, "other"), emptyMap(), Asked(base)) }
    }

    @Test
    fun nonsenseEndsInAPlainAnswer() {
        val bad = mpd("""<Period><AdaptationSet mimeType="video/mp4"><SegmentTemplate timescale="1" initialization="a" media="${'$'}Time${'$'}"><SegmentTimeline><S t="0" d="1" r="999999999999"/></SegmentTimeline></SegmentTemplate>${rep("hi", 90)}</AdaptationSet></Period>""")
        site = { bad }
        assertThrows(NotOurs::class.java) { dash().tracks[0].read(null) }
        site = { """<!DOCTYPE x [<!ENTITY a SYSTEM "file:///etc/passwd">]><MPD>&a;</MPD>""".toByteArray() }
        assertThrows(NotOurs::class.java) { dash() }
        val random = Random(3)
        val good = listOf(master, Films.bytes("tv.m3u8"), Live { 10 }.list(), mpd("""<Period><AdaptationSet mimeType="video/mp4">$template${rep("hi", 90)}</AdaptationSet></Period>"""), bad)
        repeat(600) { n ->
            val b = good[n % good.size].copyOf()
            repeat(1 + random.nextInt(8)) { b[random.nextInt(b.size)] = (32 + random.nextInt(95)).toByte() }
            val f = Fetched(String(b), "$base/list", 0)
            val l = Lists { f }
            try { (if (n % good.size < 3) Hls.open(f, Want(), l) else Dash.open(f, Want(), l)).tracks.forEach { t -> t.read(null) } } catch (e: IOException) { assertFalse(e.message.isNullOrBlank()) }
        }
    }

    @Test
    fun choosingAQuality() {
        fun q(h: Int?, bits: Long, c: String? = "avc1", hdr: Boolean = false) = Quality(h, bits, c, hdr)
        val all = listOf(q(480, 1), q(1080, 4), q(1080, 6), q(2160, 9, "av01"), q(1080, 8, "hvc1", true))
        assertEquals(6, Want(1080, Regex("^avc")).best(all) { it }!!.bits)
        assertEquals(9, Want().best(all) { it }!!.bits)
        assertEquals("smaller than anything: the smallest", 1, Want(144).best(all) { it }!!.bits)
        assertEquals("nothing plays: something rather than nothing", 1, Want(480, Regex("^vp9")).best(all) { it }!!.bits)
        assertEquals(6, Want(1080, hdr = false).best(all) { it }!!.bits)
    }

    @Test
    fun whatAJobAsksFor() {
        fun want(p: SiphonPreset, f: String? = null, sound: Boolean = false, more: Boolean = false) = Streams.want(p, f, sound, more) { Phone(1080, listOf("avc|h264", "vp0?9")) }
        want(SiphonPreset.FIT)!!.let { assertEquals(1080, it.height); assertTrue(it.codecs!!.containsMatchIn("vp09.00")); assertFalse(it.codecs!!.containsMatchIn("av01.0")) }
        assertNull(want(SiphonPreset.BEST)!!.height)
        assertEquals(480, want(SiphonPreset.BEST, CaptureInspector.selectorForHeight(480))!!.height)
        assertTrue(want(SiphonPreset.ARCHIVE, sound = true)!!.soundOnly)
        for (left in listOf(want(SiphonPreset.ARCHIVE), want(SiphonPreset.BEST, "137"), want(SiphonPreset.BEST, "137", sound = true), want(SiphonPreset.BEST, more = true))) assertNull(left)
    }

    @Test
    fun aNameForAStream() {
        assertEquals("Evening news", Streams.name("https://cdn.example.com/a/Evening_news/index.m3u8?token=x"))
        assertEquals("harbour cam", Streams.name("https://example.com/harbour_cam.m3u8"))
        assertEquals("example.com", Streams.name("https://www.example.com/live/12345678901/master.m3u8"))
    }

    @Test
    fun aSignInStaysWithItsSite() {
        val asked = Asked("https://a.example/list.m3u8")
        assertTrue(Streams.mayCarry("Authorization", "https://a.example/1.ts", asked))
        assertFalse(Streams.mayCarry("authorization", "https://b.example/1.ts", asked))
        assertTrue(Streams.mayCarry("Referer", "https://b.example/1.ts", asked))
    }

    @Test
    fun theFirstTimeInAFile() {
        assertEquals(1.6, StreamJoin.ts(Films.bytes("tv.ts"))!!, 0.25)
        assertNull(StreamJoin.ts(ByteArray(2000)))
    }
}
