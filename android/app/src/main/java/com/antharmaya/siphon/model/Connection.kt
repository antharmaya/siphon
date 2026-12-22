package com.antharmaya.siphon.model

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
            val name = s.boxStatus?.host?.takeIf { it.isNotBlank() } ?: "Your other machine"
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
        None -> "This phone does it all"
        Contacting -> "Getting in touch"
        is Ready -> "Everything is connected"
        is OutOfReach -> "One machine is out of reach"
    }
}
