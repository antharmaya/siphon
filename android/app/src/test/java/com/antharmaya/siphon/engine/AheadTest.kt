package com.antharmaya.siphon.engine

import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AheadTest {
    @get:Rule val tmp = TemporaryFolder()
    private var time = 0L
    private val reads = AtomicInteger()
    private fun ahead(read: (String) -> String = { "{\"id\":\"$it\"}" }) = Ahead(tmp.root, 1000, { time }) { u, _ -> reads.incrementAndGet(); read(u) }
    private val no = { false }

    @Test fun aDownloadUsesWhatWasReadAndOnlyOnce() {
        val a = ahead()
        a.start("u", emptyMap()); a.start("u", emptyMap())
        assertEquals("{\"id\":\"u\"}", a.take("u", emptyMap(), no)!!.readText())
        assertEquals("looking twice reads once", 1, reads.get())
        assertNull(a.take("u", emptyMap(), no))
    }

    @Test fun itWaitsForAReadUnderWayButNotForever() {
        val gate = CountDownLatch(1)
        val a = ahead { gate.await(); "{\"ok\":1}" }
        a.start("u", emptyMap())
        assertNull("paused while waiting", a.take("u", emptyMap()) { true })
        a.start("v", emptyMap())
        Thread { Thread.sleep(400); gate.countDown() }.start()
        assertEquals("{\"ok\":1}", a.take("v", emptyMap(), no)!!.readText())
    }

    @Test fun oldFailedOrSomeoneElsesAnswersAreNotUsed() {
        val a = ahead { if (it == "bad") throw java.io.IOException("no") else "{\"ok\":1}" }
        a.start("old", emptyMap()); time = 2000
        assertNull(a.take("old", emptyMap(), no))
        a.start("bad", emptyMap())
        assertNull(a.take("bad", emptyMap(), no))
        a.start("signed", mapOf("Cookie" to "x"))
        assertNull("read with a different sign-in", a.take("signed", emptyMap(), no))
    }
}
