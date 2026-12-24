package com.antharmaya.siphon.engine.stream

import com.antharmaya.siphon.engine.Asked
import com.antharmaya.siphon.engine.NetGuard
import com.antharmaya.siphon.engine.SegmentedDownloader
import java.io.File
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

/** Public test streams, over the network: run with SIPHON_LIVE=1. Each is brought, joined with this computer's FFmpeg and measured. */
class RealStreamsTest {
    @Before fun asked() = assumeTrue(System.getenv("SIPHON_LIVE") == "1")

    private val http = OkHttpClient.Builder().readTimeout(30, TimeUnit.SECONDS).addNetworkInterceptor(NetGuard()).build()
    private fun run(vararg a: String): String = ProcessBuilder(*a).redirectErrorStream(true).start().let { p -> p.inputStream.bufferedReader().readText().trim().also { p.waitFor() } }

    private fun take(name: String, url: String, want: Want = Want(height = 720), liveFor: Double = 0.0, part: String? = null) {
        val dir = java.nio.file.Files.createTempDirectory("stream").toFile()
        val t0 = System.nanoTime()
        val said = runCatching {
            val streams = Streams(http, SegmentedDownloader(http))
            val cut = Cut.read(part)
            val s = streams.open(url, emptyMap(), Asked(url), want)?.let { cut?.of(it) ?: it } ?: return@runCatching "not a stream"
            var soFar = 0.0
            val had = streams.bring(s, dir, emptyMap(), Asked(url), { System.nanoTime() - t0 > 170e9 }, { s.live && soFar >= liveFor }, {}) { soFar = it.seconds }
            val plan = StreamJoin.plan(dir, s).let { if (want.soundOnly) StreamJoin.soundOf(it) else it }.let { cut?.after(it) ?: it }
            val words = plan.steps.filter { it.isNotEmpty() }.joinToString(" ") { run("ffmpeg", *it.toTypedArray()) }
            val out = plan.out
            val facts = run("ffprobe", "-v", "error", "-show_entries", "stream=codec_name,height,start_time,duration:format=duration", "-of", "csv=p=0", out.path).replace('\n', ' ')
            val wrong = run("ffmpeg", "-v", "error", "-i", out.path, "-f", "null", "-").lines().filter { it.isNotBlank() }
            "live=${s.live} ${s.height}p listed ${s.seconds?.toInt()} s, had ${had.seconds.toInt()} s, missed ${had.missed.toInt()}, ${out.length() / 1024} KB ${out.extension} | $facts | errors ${wrong.size} ${wrong.take(1)} $words ${had.why.orEmpty()}"
        }.getOrElse { "${it::class.simpleName}: ${it.message}" }
        println("LIVE stream $name ${(System.nanoTime() - t0) / 1_000_000_000}s: ${said.take(420)}")
        dir.deleteRecursively()
    }

    @Test fun recorded() {
        take("hls-ts", "https://test-streams.mux.dev/x36xhzz/x36xhzz.m3u8", Want(height = 480))
        take("hls-fmp4", "https://devstreaming-cdn.apple.com/videos/streaming/examples/img_bipbop_adv_example_fmp4/master.m3u8", Want(height = 540))
        take("hls-ranges", "https://devstreaming-cdn.apple.com/videos/streaming/examples/img_bipbop_adv_example_ts/master.m3u8", Want(height = 432))
    }

    @Test fun parts() {
        take("part-dash", "https://livesim2.dashif.org/vod/testpic_2s/Manifest.mpd", part = "0-12")
        take("part-dash-inside", "https://dash.akamaized.net/akamai/bbb_30fps/bbb_30fps.mpd", Want(height = 360), part = "1:01-1:10")
        take("part-hls-ts", "https://test-streams.mux.dev/x36xhzz/x36xhzz.m3u8", Want(height = 480), part = "0:25-0:40")
        take("part-sound", "https://dash.akamaized.net/akamai/bbb_30fps/bbb_30fps.mpd", Want(soundOnly = true), part = "30-45")
    }

    @Test fun others() {
        take("dash", "https://dash.akamaized.net/akamai/bbb_30fps/bbb_30fps.mpd", Want(height = 360))
        take("sound", "https://devstreaming-cdn.apple.com/videos/streaming/examples/img_bipbop_adv_example_ts/master.m3u8", Want(soundOnly = true))
        take("protected", "https://media.axprod.net/TestVectors/v7-MultiDRM-SingleKey/Manifest_1080p.mpd")
    }

    @Test fun live() {
        take("live-dash", "https://livesim.dashif.org/livesim2/testpic_2s/Manifest.mpd", liveFor = 20.0)
        take("live-hls", "https://demo.unified-streaming.com/k8s/live/stable/live.isml/.m3u8", liveFor = 20.0)
        take("live-hls-cmaf", "https://cph-p2p-msl.akamaized.net/hls/live/2000341/test/master.m3u8", liveFor = 20.0)
    }
}
