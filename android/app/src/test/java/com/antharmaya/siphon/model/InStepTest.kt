package com.antharmaya.siphon.model

import com.antharmaya.siphon.data.SiphonPrefs
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class InStepTest {
    private fun v(s: String) = JsonPrimitive(s)
    private fun at(s: String, t: Long) = Shared(v(s), t)
    private val plain = mapOf("accent" to v("lime"), "names" to v("title"))

    /** A hub as the real one works: the later change stays, and none is later than now. */
    private class Hub(var now: Long) {
        val has = mutableMapOf<String, Shared>()
        fun tell(m: Map<String, Shared>) = m.forEach { (k, s) -> s.copy(at = minOf(s.at, now)).let { if (it.at > (has[k]?.at ?: -1)) has[k] = it } }
    }

    private inner class Phone(var here: Map<String, JsonPrimitive>, val ahead: Long = 0) {
        var known = emptyMap<String, Shared>()
        fun meet(hub: Hub) {
            val s = InStep.step(here, plain, known, hub.has, hub.now + ahead)
            here = here + s.apply
            hub.tell(s.tell)
            known = InStep.dated(s.known, s.tell, hub.has)
        }
    }

    @Test fun aNewPhoneTakesWhatWasChosenAndGivesWhatItChose() {
        val hub = Hub(1000)
        hub.has["accent"] = at("mint", 500)
        val p = Phone(mapOf("accent" to v("lime"), "names" to v("maker")))
        p.meet(hub)
        assertEquals(mapOf("accent" to v("mint"), "names" to v("maker")), p.here)
        assertEquals(v("maker"), hub.has["names"]?.v)
        val again = InStep.step(p.here, plain, p.known, hub.has, 2000)
        assertTrue("nothing more to say", again.apply.isEmpty() && again.tell.isEmpty())
    }

    @Test fun twoPhonesThatChoseDifferentlyBeforeTheyMetEndUpWithOne() {
        val hub = Hub(1000)
        val (a, b) = Phone(plain + ("accent" to v("sky"))) to Phone(plain + ("accent" to v("peach")))
        repeat(2) { a.meet(hub); b.meet(hub) }
        assertEquals(a.here, b.here)
    }

    @Test fun changedWhileOffTheLaterOneStays() {
        val hub = Hub(1000)
        val (a, b) = Phone(plain) to Phone(plain)
        a.meet(hub); b.meet(hub)
        a.here = a.here + ("accent" to v("sky")); hub.now = 2000; a.meet(hub)
        b.here = b.here + ("accent" to v("peach")); hub.now = 3000; b.meet(hub); a.meet(hub)
        assertEquals(listOf(v("peach"), v("peach")), listOf(a.here["accent"], b.here["accent"]))
    }

    @Test fun aClockAnHourAheadDoesNotWinForEver() {
        val hub = Hub(1000)
        val (a, b) = Phone(plain, ahead = 3_600_000) to Phone(plain)
        a.meet(hub); b.meet(hub)
        a.here = a.here + ("accent" to v("sky")); hub.now = 2000; a.meet(hub); b.meet(hub)
        b.here = b.here + ("accent" to v("mint")); hub.now = 3000; b.meet(hub); a.meet(hub); a.meet(hub)
        assertEquals(listOf(v("mint"), v("mint")), listOf(a.here["accent"], b.here["accent"]))
    }

    @Test fun whatIsSharedIsWhatWasMeant() = assertEquals(setOf("quality", "sound", "sponsors", "subtitles", "sort", "names", "accent", "corners"), SiphonPrefs.UNTOUCHED.keys)
}
