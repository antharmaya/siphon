package com.antharmaya.siphon.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonPrimitive

/** A choice that is the same on all of a person's devices, and when it was made. */
@Serializable
data class Shared(val v: JsonPrimitive, val at: Long)

/**
 * Keeps this phone's choices in step with the person's other devices. Each works alone and keeps its own copy; the hub
 * only passes changes on, and of two changes to one choice the later one stays.
 *
 * What belongs to one device never travels: its folder, how many at once, speed, Wi-Fi only, sign-ins, permissions.
 */
object InStep {
    /** [apply]: what changed elsewhere. [tell]: what changed here. [known]: what to remember until next time. */
    data class Step(val apply: Map<String, JsonPrimitive>, val tell: Map<String, Shared>, val known: Map<String, Shared>)

    /**
     * [here]: the choices as they are now. [known]: as they were last time. [hub]: what the other devices say.
     * The first time, a choice someone has made counts and one nobody touched ([untouched]) gives way. Two made at the
     * same moment: the hub's, so that all devices end up with one.
     */
    fun step(here: Map<String, JsonPrimitive>, untouched: Map<String, JsonPrimitive>, known: Map<String, Shared>, hub: Map<String, Shared>, now: Long): Step {
        val mine = here.mapValues { (k, v) ->
            val was = known[k]
            when { was == null -> Shared(v, if (v == untouched[k]) 0 else 1); was.v == v -> was; else -> Shared(v, maxOf(now, was.at + 1)) }
        }
        val apply = mutableMapOf<String, JsonPrimitive>()
        val after = mine.mapValues { (k, m) -> hub[k]?.takeIf { it.at >= m.at && it.at > 0 }?.also { if (it.v != m.v) apply[k] = it.v } ?: m }
        return Step(apply, after.filter { (k, s) -> s.at > 0 && (hub[k]?.at ?: -1) < s.at }, after)
    }

    /** The hub dates a change by its own clock when this phone's runs ahead; from then on its date counts here too. */
    fun dated(known: Map<String, Shared>, told: Map<String, Shared>, hub: Map<String, Shared>): Map<String, Shared> =
        known.mapValues { (k, s) -> hub[k]?.takeIf { told[k] == s && it.v == s.v }?.let { s.copy(at = it.at) } ?: s }
}
