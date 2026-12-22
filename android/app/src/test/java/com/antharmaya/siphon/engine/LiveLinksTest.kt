package com.antharmaya.siphon.engine

import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

/** Real public links, over the network: run with SIPHON_LIVE=1 when a site may have changed. */
class LiveLinksTest {
    private val http = OkHttpClient.Builder().named().addNetworkInterceptor(NetGuard()).build()

    @Before fun asked() = assumeTrue(System.getenv("SIPHON_LIVE") == "1")

    @Test fun anXPostGivesEveryPicture() {
        val post = XPostResolver(http).resolve("https://x.com/dhruvtwt_/status/2135068251780751520?s=19")!!
        println("LIVE x: ${post.title} -> ${post.media.map { it.fileName to it.width }}")
        assertEquals(6, post.media.size)
        post.media.forEach { m ->
            val p = DirectProber.probe(http, m.url, emptyMap())!!
            println("LIVE x file: ${p.filename} ${p.mimeType} ${p.contentLength}")
            assertTrue(p.isDirectDownload && p.mimeType.startsWith("image/"))
            assertTrue("the preview answers too", DirectProber.probe(http, m.preview!!, emptyMap())!!.mimeType.startsWith("image/"))
        }
    }

    @Test fun aPageWithoutAVideoOffersItsPicture() = listOf("https://www.pinterest.com/pin/99360735500167749/", "https://apod.nasa.gov/apod/ap231224.html").forEach { u ->
        val page = PagePeek().peek(u)
        println("LIVE page: $u -> ${page?.title} ${page?.images}")
        assertTrue("an embeddable card is not a video", EmbedFinder(http, java.io.File(System.getProperty("java.io.tmpdir")!!)).discover(u, videosOnly = true).isEmpty())
        assertTrue(DirectProber.probe(http, page!!.images.first(), mapOf("Referer" to u))!!.mimeType.startsWith("image/"))
    }

    private val web = com.antharmaya.siphon.engine.sites.HttpWeb(http)
    private val sites = com.antharmaya.siphon.engine.sites.Sites(web)

    @Test fun placesSayWhatTheyHold() = listOf(
        "https://github.com/yt-dlp/yt-dlp", "https://github.com/yt-dlp/yt-dlp/tree/master/devscripts", "https://github.com/yt-dlp/yt-dlp/blob/master/README.md", "https://github.com/Kunzisoft/KeePassDX/releases/latest",
        "https://gitlab.com/gitlab-org/cli", "https://codeberg.org/forgejo/forgejo", "https://huggingface.co/openai-community/gpt2",
        "https://drive.google.com/drive/folders/1ZXEhzbLRLU1giKKRJkjm8N04cO_JoYE2", "https://mega.nz/folder/8d4E0LxK#yzYqKHoGFu92RzMNWnoZEw", "https://mega.nz/file/9zxwxCDD#TJn7S7sPag30wDVD-kaVhFkeROzz-fE7_ZOb3gIZPTA",
        "https://archive.org/details/alicesadventures19033gut",
    ).forEach { u ->
        val l = sites.look(u)
        println("LIVE place: $u\n   -> " + when (l) {
            is com.antharmaya.siphon.model.LinkLook.Offer -> l.title + " " + l.options.map { "[${it.name}: ${it.line}]" }
            is com.antharmaya.siphon.model.LinkLook.Collection -> "${l.title}: ${l.entries.size} ${l.noun} ${l.entries.take(3).map { it.title to it.size }}"
            else -> l.toString()
        })
        assertTrue(u, l != null && l !is com.antharmaya.siphon.model.LinkLook.Gone)
    }

    @Test fun aMegaFileIsUnlockedWhole() {
        val dir = java.nio.file.Files.createTempDirectory("mega").toFile()
        val a = sites.address("https://mega.nz/folder/8d4E0LxK#yzYqKHoGFu92RzMNWnoZEw/file/cZxU3RpK")!!
        val part = java.io.File(dir, "p"); val open = java.io.File(dir, a.name!!)
        SegmentedDownloader(http).download(a.url, part)
        com.antharmaya.siphon.engine.sites.Mega.unlock(part, open, a.key!!)
        println("LIVE mega: ${a.name} ${open.length()} ${OutputCheck.inspect(open)}")
        assertEquals(a.size, open.length()); assertTrue(OutputCheck.inspect(open).ok)
        part.appendBytes(byteArrayOf(1))
        assertTrue("damage is caught", runCatching { com.antharmaya.siphon.engine.sites.Mega.unlock(part, open, a.key!!) }.isFailure)
        dir.deleteRecursively()
    }

    @Test fun aMagnetGivesItsListAndOneChosenFile() {
        val dir = java.nio.file.Files.createTempDirectory("tor").toFile()
        val so = java.io.File(dir, "libtorrent4j.so")
        javaClass.getResourceAsStream("/lib/x86_64/libtorrent4j.so")!!.use { i -> so.outputStream().use { i.copyTo(it) } }
        System.setProperty("libtorrent4j.jni.path", so.path)
        val t = TorrentEngine(java.io.File(dir, "kept"))
        val m = "magnet:?xt=urn:btih:dd8255ecdc7ca55fb0bbf81323d87062db1f6d1c&dn=Big+Buck+Bunny&tr=udp%3A%2F%2Ftracker.opentrackr.org%3A1337&tr=udp%3A%2F%2Fexplodie.org%3A6969&tr=udp%3A%2F%2Ftracker.torrent.eu.org%3A451&ws=https%3A%2F%2Fwebtorrent.io%2Ftorrents%2F"
        val t0 = System.nanoTime()
        val l = t.look(m) as com.antharmaya.siphon.model.LinkLook.Collection
        println("LIVE torrent: ${l.title} in ${(System.nanoTime() - t0) / 1e9}s ${l.entries.map { it.title to it.size }}")
        val small = l.entries.minBy { it.size!! }
        val f = t.download(m, listOf(small.index), java.io.File(dir, "out"), { 0 }, "j", { println("  $it") }, { println("  $it") }, { false })
        println("LIVE torrent file: ${f.map { it.name to it.length() }}")
        assertEquals(small.size, f.single().length())
        dir.deleteRecursively()
    }

    /** The connection stays a while after use, then ends by itself and is written down; the next one starts from that. */
    @Test fun theNetworkIsLeftAndComeBackTo() {
        val dir = java.nio.file.Files.createTempDirectory("tor").toFile()
        val so = java.io.File(dir, "libtorrent4j.so")
        javaClass.getResourceAsStream("/lib/x86_64/libtorrent4j.so")!!.use { i -> so.outputStream().use { i.copyTo(it) } }
        System.setProperty("libtorrent4j.jni.path", so.path)
        val t = TorrentEngine(java.io.File(dir, "kept"))
        fun look(m: String) { val t0 = System.nanoTime(); val l = t.look(m); println("LIVE net: ${(l as? com.antharmaya.siphon.model.LinkLook.Collection)?.title} in ${(System.nanoTime() - t0) / 1_000_000} ms") }
        look("magnet:?xt=urn:btih:dd8255ecdc7ca55fb0bbf81323d87062db1f6d1c")
        look("magnet:?xt=urn:btih:08ada5a7a6183aae1e09d831df6748d566095a10")
        Thread.sleep(100_000)
        val net = java.io.File(dir, "kept/network")
        println("LIVE net: written down ${net.length()} bytes")
        assertTrue(net.length() > 0)
        look("magnet:?xt=urn:btih:a88fda5954e89178c372716a6a78b8180ed4dad3")
        Thread.sleep(95_000)
        println("LIVE net: left again")
    }

    @Volatile private var last: com.antharmaya.siphon.model.Inside? = null
    @Volatile private var steered = false

    /** Cut off in the middle, as by a phone that closes the app: the next start goes on from there, with people it knows. */
    @Test fun aTorrentThatWasCutOffGoesOn() {
        val dir = java.nio.file.Files.createTempDirectory("tor").toFile()
        val so = java.io.File(dir, "libtorrent4j.so")
        javaClass.getResourceAsStream("/lib/x86_64/libtorrent4j.so")!!.use { i -> so.outputStream().use { i.copyTo(it) } }
        System.setProperty("libtorrent4j.jni.path", so.path)
        val m = "magnet:?xt=urn:btih:dd8255ecdc7ca55fb0bbf81323d87062db1f6d1c&dn=Big+Buck+Bunny&tr=udp%3A%2F%2Ftracker.opentrackr.org%3A1337&tr=udp%3A%2F%2Fexplodie.org%3A6969&tr=udp%3A%2F%2Ftracker.torrent.eu.org%3A451"
        fun go(name: String, until: Long): Long {
            val t = TorrentEngine(java.io.File(dir, "kept"))
            val t0 = System.nanoTime(); var first = -1L; var done = 0L; var moving = -1.0
            fun s() = (System.nanoTime() - t0) / 1e9
            runCatching {
                t.download(m, null, java.io.File(dir, "out"), { 0 }, "j", { p -> if (first < 0) first = p.done ?: 0; done = p.done ?: 0; if (moving < 0 && done > first) moving = s() }, { println("LIVE cut $name ${"%.1f".format(s())}s: $it") }, { done >= until || s() > 150 })
            }.onFailure { println("LIVE cut $name ended: ${it.message}") }
            println("LIVE cut $name: began at ${first / 1024} KB, moving after ${"%.1f".format(moving)}s, left at ${done / 1024} KB after ${"%.1f".format(s())}s")
            return first
        }
        com.antharmaya.siphon.model.Insides.watch("j")
        val seen = Thread { try { while (true) { Thread.sleep(1500); com.antharmaya.siphon.model.Insides.all.value["j"]?.let { i -> last = i }; com.antharmaya.siphon.model.Insides.reins("j")?.let { r -> if (!steered) { steered = true; r.inOrder(true) } } } } catch (_: InterruptedException) { } }.apply { isDaemon = true; start() }
        go("first", 40L shl 20)
        println("LIVE cut kept: ${java.io.File(dir, "kept").list()?.toList()}")
        val again = go("again", 60L shl 20)
        seen.interrupt()
        val i = last!!
        println("LIVE inside: ${i.says}. ${i.giversSay}. in order ${i.held}; map ${i.map.size}, first cells ${i.map.take(6)}; lists ${i.lists}; files ${i.files.take(3)}; ${i.givers.take(3)}; ${i.numbers}")
        assertTrue("goes on from what was here: $again", again > 30L shl 20)
        dir.deleteRecursively()
    }

    @Test fun ordinaryPagesGiveTheirPictures() = listOf("https://apod.nasa.gov/apod/ap231224.html", "https://en.wikipedia.org/wiki/Aurora", "https://www.gutenberg.org/ebooks/11", "https://www.kernel.org/", "https://www.bbc.com/news").forEach { u ->
        val f = com.antharmaya.siphon.engine.sites.PageContents.read(u, web.text(u)!!, PagePeek().peek(u)?.images.orEmpty())
        println("LIVE page: $u ${f.pictures.size} pictures ${f.pictures.take(3)} ${f.files.size} files ${f.files.take(3).map { it.second }}")
    }

    @Test fun openPostsAnswerForThemselves() = listOf(
        "https://commons.wikimedia.org/wiki/File:Aurora_borealis_over_Eielson_Air_Force_Base,_Alaska.jpg", "https://commons.wikimedia.org/wiki/Category:Aurora_borealis",
        "https://mastodon.social/@Mastodon/109382006402042919", "https://www.wga.hu/", "https://iiif.wellcomecollection.org/presentation/v2/b18035723", "https://www.flickr.com/photos/nasacommons/9460188482",
    ).forEach { u ->
        val t0 = System.nanoTime()
        val p = com.antharmaya.siphon.engine.open.OpenWeb(http).read(u)
        println("LIVE open: $u -> ${p?.via} '${p?.title}' by ${p?.author}, ${p?.pieces?.size} pieces, more: ${p?.truncated}, ${(System.nanoTime() - t0) / 1_000_000} ms; first ${p?.pieces?.firstOrNull()}")
        p?.pieces?.firstOrNull()?.let { assertTrue(u, DirectProber.probe(http, it.url, mapOf("Referer" to u))!!.isDirectDownload) }
    }

    @Test fun blueskyPostsGiveTheirPictures() {
        val feed = web.text("https://public.api.bsky.app/xrpc/app.bsky.feed.getAuthorFeed?actor=bsky.app&filter=posts_with_media&limit=20") ?: return println("LIVE bsky: no feed")
        val uri = Regex(""""uri":"(at://[^"]+app\.bsky\.feed\.post/[^"]+)"[^{]*""").findAll(feed).map { it.groupValues[1] }.firstOrNull() ?: return println("LIVE bsky: no post")
        val (did, key) = Regex("at://([^/]+)/app.bsky.feed.post/(.+)").find(uri)!!.destructured
        val p = com.antharmaya.siphon.engine.open.OpenWeb(http).read("https://bsky.app/profile/$did/post/$key")
        println("LIVE bsky: $uri -> ${p?.title} ${p?.pieces}")
    }
}
