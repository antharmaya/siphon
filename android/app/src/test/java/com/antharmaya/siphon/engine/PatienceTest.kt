package com.antharmaya.siphon.engine

import com.sun.net.httpserver.HttpServer
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/** A real site was asked for fifty pictures, answered "wait one second" to the fifth, and got nobody who waited. */
class PatienceTest {
    private val asked = AtomicInteger()
    private var answer: (Int) -> Pair<Int, String?> = { 200 to null }
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        executor = Executors.newCachedThreadPool { r -> Thread(r).apply { isDaemon = true } }
        createContext("/") { x ->
            val (code, after) = answer(asked.incrementAndGet())
            after?.let { x.responseHeaders.add("Retry-After", it) }
            x.sendResponseHeaders(code, 2); x.responseBody.use { it.write("ok".toByteArray()) }
        }
        start()
    }
    private val http = OkHttpClient.Builder().addInterceptor(Patience(second = 40)).build()
    private fun get(): Int = http.newCall(Request.Builder().url("http://127.0.0.1:${server.address.port}/a").build()).execute().use { it.code }

    @After fun stop() = server.stop(0)

    @Test fun aSiteThatLimitsStillGivesAll() {
        // Four at once, then a second's wait: as the real one did.
        val lock = Any(); var here = 0; var until = 0L
        answer = { synchronized(lock) { val t = System.nanoTime() / 1_000_000; if (t < until) 429 to "1" else { if (++here % 5 == 0) { until = t + 40; 429 to "1" } else 200 to null } } }
        assertEquals(List(50) { 200 }, List(50) { get() })
    }
    @Test fun severalAtOnceAllGetThere() {
        answer = { n -> if (n in 3..8) 429 to "1" else 200 to null }
        val pool = Executors.newFixedThreadPool(6)
        assertEquals(List(24) { 200 }, List(24) { pool.submit<Int> { get() } }.map { it.get() })
    }
    @Test fun withoutAWaitingTimeItWaitsLongerEachTime() { answer = { n -> if (n < 4) 429 to null else 200 to null }; val t = System.nanoTime(); assertEquals(200, get()); assertTrue((System.nanoTime() - t) / 1_000_000 >= (1 + 2 + 4) * 40 - 20) }
    @Test fun aNoStaysANo() { answer = { 403 to null }; assertEquals(403, get()); assertEquals(1, asked.get()) }
    @Test fun aFaultIsNotAWait() { answer = { 503 to null }; assertEquals(503, get()); assertEquals(1, asked.get()) }
    @Test fun aLongRestIsToldAndEnds() {
        val p = Patience(second = 40); val c = OkHttpClient.Builder().addInterceptor(p).build()
        answer = { n -> if (n == 1) 429 to "40" else 200 to null }
        fun code() = c.newCall(Request.Builder().url("http://127.0.0.1:${server.address.port}/a").build()).execute().use { it.code }
        assertEquals(429, code()); assertTrue(p.rests("127.0.0.1") in 1_000..1_600); assertEquals(0, p.rests("other.example"))
        Thread.sleep(p.rests("127.0.0.1") + 20); assertEquals(0, p.rests("127.0.0.1")); assertEquals(200, code())
    }
    @Test fun anHourIsNotWaitedFor() { answer = { 429 to "3600" }; assertEquals(429, get()); assertEquals(1, asked.get()) }
    @Test fun notForever() { answer = { 429 to "1" }; assertEquals(429, get()); assertTrue(asked.get() in 3..7) }

    /** Fifty real pictures from a place that limits, with and without waiting. SIPHON_LIVE=1. */
    @Test fun forReal() {
        org.junit.Assume.assumeTrue(System.getenv("SIPHON_LIVE") == "1")
        val list = "https://commons.wikimedia.org/w/api.php?action=query&generator=categorymembers&gcmtitle=Category:Big_Buck_Bunny&gcmtype=file&gcmlimit=50&prop=imageinfo&iiprop=url&iiurlwidth=640&format=json"
        var pat: Patience? = null
        fun client(p: Boolean) = OkHttpClient.Builder().addInterceptor { c -> c.proceed(c.request().newBuilder().header("User-Agent", "SiphonTest/1.0 (open source download app; tests)").build()) }.apply { if (p) addInterceptor(Patience().also { pat = it }) }.build()
        val all = client(true).newCall(Request.Builder().url(list).build()).execute().use { r -> Regex("\"thumburl\":\"([^\"]+)").findAll(r.body.string()).map { it.groupValues[1].replace("\\/", "/") }.toList() }
        for (p in listOf(false, true)) {
            val c = client(p); val t = System.nanoTime()
            val codes = all.map { u -> c.newCall(Request.Builder().url(u).build()).execute().use { r -> r.body.bytes(); r.code } }
            println("LIVE pictures ${if (p) "patient" else "as before"}: ${codes.groupingBy { it }.eachCount()} of ${all.size}, rests ${pat?.rests("upload.wikimedia.org")?.div(1000)} s, in ${(System.nanoTime() - t) / 1_000_000_000} s")
        }
    }
}
