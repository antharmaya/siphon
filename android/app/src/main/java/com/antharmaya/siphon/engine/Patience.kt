package com.antharmaya.siphon.engine

import okhttp3.Interceptor
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * A site that says "not so fast" is not a site that says no. Its own waiting time is kept, usually a second or two, and
 * then the same thing is asked again; meanwhile nothing else goes to that site either, and for a while after that
 * requests leave a little room between them. So a post with fifty pictures comes whole, only a bit slower.
 */
class Patience(private val second: Long = 1_000, private val now: () -> Long = { TimeUnit.NANOSECONDS.toMillis(System.nanoTime()) }) : Interceptor {
    /** [free]: when it may be asked again. [gap]: room between two requests, until [calm]. [shut]: it wants a long rest, until then. */
    private class Site { var free = 0L; var gap = 0L; var calm = 0L; var shut = 0L }

    private val sites = ConcurrentHashMap<String, Site>()

    override fun intercept(chain: Interceptor.Chain): Response {
        val q = chain.request()
        var asked = 0
        var waited = 0L
        while (true) {
            sites[q.url.host]?.let { s -> waited += rest(chain, turn(s)) }
            val r = chain.proceed(q)
            val said = r.header("Retry-After")?.trim()?.toLongOrNull()
            // 503 is often a real fault; only with a waiting time does it mean "later".
            val slow = r.code == 429 || r.code == 503 && said != null
            if (!slow || (q.method != "GET" && q.method != "HEAD")) return r
            val wait = (said ?: (1L shl asked)).coerceAtLeast(1) * second
            val s = sites.getOrPut(q.url.host) { Site() }
            if (wait > LONGEST * second) synchronized(s) { s.shut = now() + wait }
            if (++asked > TRIES || wait > LONGEST * second || waited + wait > IN_ALL * second) return r
            r.close()
            synchronized(s) {
                s.free = maxOf(s.free, now() + wait)
                s.gap = (s.gap * 2).coerceIn(second / 4, second)
                s.calm = now() + CALM * second
            }
        }
    }

    /** How long [host] still wants to be left alone, when that is too long to stand and wait; else 0. A download with many pieces can come back to it. */
    fun rests(host: String?): Long = host?.let { sites[it] }?.let { s -> synchronized(s) { (s.shut - now()).coerceAtLeast(0) } } ?: 0

    /** How long this one has to wait; the next one after it waits a little longer. */
    private fun turn(s: Site): Long = synchronized(s) {
        val t = now()
        if (t > s.calm) s.gap = 0
        val at = maxOf(t, s.free)
        s.free = at + s.gap
        at - t
    }

    private fun rest(chain: Interceptor.Chain, ms: Long): Long {
        val until = now() + ms
        while (true) {
            if (chain.call().isCanceled()) throw IOException("Canceled")
            val left = until - now()
            if (left <= 0) return ms
            try { Thread.sleep(minOf(left, 100)) } catch (_: InterruptedException) { Thread.currentThread().interrupt(); throw java.io.InterruptedIOException("Stopped while waiting") }
        }
    }

    private companion object {
        const val TRIES = 6
        /** Seconds: a site that wants more than this is told on, not waited for. */
        const val LONGEST = 30
        const val IN_ALL = 60
        const val CALM = 60
    }
}
