package com.antharmaya.siphon.engine.page

import java.util.concurrent.atomic.AtomicBoolean

/**
 * The two steps Android's printing asks of a document, in order: lay it out on pages, then write those pages. Each
 * step answers later, once, through a callback; some answer twice, or never. This keeps the order and the endings
 * straight, apart from Android, so it is tested on the laptop: write only after a layout that worked, end exactly
 * once, and always let the document go ([Steps.finish]).
 */
class PrintRun(private val steps: Steps, private val onEnd: (Outcome) -> Unit) {
    /** What one document can be asked. Each step calls its [Answer] when it is done. */
    interface Steps {
        fun layout(answer: Answer)
        fun write(answer: Answer)
        /** The document is let go, whatever happened. */
        fun finish()
    }

    fun interface Answer { fun said(ok: Boolean, why: String?) }

    sealed class Outcome {
        data object Written : Outcome()
        data class Failed(val why: String?) : Outcome()
    }

    private val ended = AtomicBoolean(false)
    private val laidOut = AtomicBoolean(false)

    fun start() {
        try {
            steps.layout { ok, why -> if (!ok) end(Outcome.Failed(why)) else if (laidOut.compareAndSet(false, true)) write() }
        } catch (e: Exception) {
            end(Outcome.Failed(e.message))
        }
    }

    private fun write() {
        if (ended.get()) return
        try {
            steps.write { ok, why -> end(if (ok) Outcome.Written else Outcome.Failed(why)) }
        } catch (e: Exception) {
            end(Outcome.Failed(e.message))
        }
    }

    /** Ends once; a step that answers again later is not heard. Called when nobody waits any more, too. */
    fun end(o: Outcome) {
        if (!ended.compareAndSet(false, true)) return
        runCatching { steps.finish() }
        onEnd(o)
    }
}
