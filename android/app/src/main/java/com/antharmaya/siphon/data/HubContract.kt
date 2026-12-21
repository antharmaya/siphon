package com.antharmaya.siphon.data

import kotlinx.serialization.Serializable

/**
 * Wire shapes shared by the desktop Box (`siphon serve`) and the hub Worker
 * (`workers/siphon-hub`), which both speak API v1. Pure Kotlin so it tests on the JVM.
 */
object PairCodes {
    private val HUB_ALPHABET = "23456789ABCDEFGHJKMNPQRSTUVWXYZ".toSet()

    /**
     * Normalize what the user typed into a pairing code, or null if it can't be one.
     *  - Box (`siphon serve pair`): 8 digits, shown as 1234-5678.
     *  - Hub (web page at the hub address): 10 letters/digits, shown as ABCDE-23456.
     * Spaces, dashes and case don't matter.
     */
    fun normalize(raw: String): String? {
        val s = raw.uppercase().filter { it.isLetterOrDigit() }
        if (s.length == 8 && s.all { it.isDigit() }) return s
        if (s.length == 10 && s.all { it in HUB_ALPHABET }) return s
        return null
    }
}

@Serializable
data class PairRequest(val code: String, val name: String? = null)

/** The hub answers with a device token; the desktop Box answers with only a cookie. */
@Serializable
data class PairResponse(val ok: Boolean = false, val token: String? = null)
