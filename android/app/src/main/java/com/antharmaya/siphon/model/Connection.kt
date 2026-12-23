package com.antharmaya.siphon.model

import com.antharmaya.siphon.R
import com.antharmaya.siphon.data.SiphonUiState
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** The paired machine's real state, said once and used everywhere (Home's dot, Connections, Look). */
sealed class Machine {
    data object None : Machine()
    data object Contacting : Machine()
    data class Ready(val name: String) : Machine()
    data class OutOfReach(val name: String, val since: String?) : Machine()

    companion object {
        fun of(s: SiphonUiState, zone: ZoneId = ZoneId.systemDefault()): Machine {
            val name = s.boxStatus?.host?.takeIf { it.isNotBlank() } ?: say(R.string.other_machine)
            return when {
                !s.boxPaired -> None
                s.boxConnected -> Ready(name)
                s.boxError == null -> Contacting
                else -> OutOfReach(name, s.boxSeenAt?.let { DateTimeFormatter.ofPattern("HH:mm").format(Instant.ofEpochMilli(it).atZone(zone)) })
            }
        }
    }

    /** The Connections headline, true to what's listed under it. */
    val headline: String get() = when (this) {
        None -> say(R.string.one_does_all)
        Contacting -> say(R.string.getting_touch)
        is Ready -> say(R.string.all_connected)
        is OutOfReach -> say(R.string.one_away)
    }
}
