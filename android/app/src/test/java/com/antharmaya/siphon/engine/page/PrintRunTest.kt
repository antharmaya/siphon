package com.antharmaya.siphon.engine.page

import org.junit.Assert.assertEquals
import org.junit.Test

/** The order of printing's two steps, and that it ends once whatever the steps say. */
class PrintRunTest {
    private class Fake(val layout: (PrintRun.Answer) -> Unit, val write: (PrintRun.Answer) -> Unit) : PrintRun.Steps {
        val said = mutableListOf<String>()
        override fun layout(answer: PrintRun.Answer) { said += "layout"; layout.invoke(answer) }
        override fun write(answer: PrintRun.Answer) { said += "write"; write.invoke(answer) }
        override fun finish() { said += "finish" }
    }

    private fun run(f: Fake): List<PrintRun.Outcome> { val ends = mutableListOf<PrintRun.Outcome>(); PrintRun(f) { ends += it }.start(); return ends }

    @Test fun layoutThenWriteThenFinish() {
        val f = Fake({ it.said(true, null) }, { it.said(true, null) })
        assertEquals(listOf(PrintRun.Outcome.Written), run(f))
        assertEquals(listOf("layout", "write", "finish"), f.said)
    }

    @Test fun nothingIsWrittenAfterALayoutThatFailed() {
        val f = Fake({ it.said(false, "no room") }, { it.said(true, null) })
        assertEquals(listOf<PrintRun.Outcome>(PrintRun.Outcome.Failed("no room")), run(f))
        assertEquals(listOf("layout", "finish"), f.said)
    }

    @Test fun aWriteThatFailsSaysWhy() {
        val f = Fake({ it.said(true, null) }, { it.said(false, null) })
        assertEquals(listOf<PrintRun.Outcome>(PrintRun.Outcome.Failed(null)), run(f))
    }

    @Test fun stepsThatAnswerTwiceAreHeardOnce() {
        val f = Fake({ it.said(true, null); it.said(true, null) }, { it.said(true, null); it.said(false, "late") })
        assertEquals(listOf(PrintRun.Outcome.Written), run(f))
        assertEquals(listOf("layout", "write", "finish"), f.said)
    }

    @Test fun aStepThatThrowsEndsIt() {
        val f = Fake({ throw IllegalStateException("gone") }, { it.said(true, null) })
        assertEquals(listOf<PrintRun.Outcome>(PrintRun.Outcome.Failed("gone")), run(f))
        assertEquals(listOf("layout", "finish"), f.said)
    }

    @Test fun nobodyWaitingEndsItAndALateAnswerIsNotHeard() {
        var later: PrintRun.Answer? = null
        val f = Fake({ later = it }, { it.said(true, null) })
        val ends = mutableListOf<PrintRun.Outcome>()
        val r = PrintRun(f) { ends += it }
        r.start()
        r.end(PrintRun.Outcome.Failed("slow"))
        later!!.said(true, null)
        assertEquals(listOf<PrintRun.Outcome>(PrintRun.Outcome.Failed("slow")), ends)
        assertEquals(listOf("layout", "finish"), f.said)
    }
}
