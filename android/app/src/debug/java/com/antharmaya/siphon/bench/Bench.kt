package com.antharmaya.siphon.bench

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * One link to try. [fails]: it can't be had, and this is what should be said (a word from the reason). [keep]: a page is
 * kept as 1 a PDF, 2 text, 3 a picture, as the person picks in the sheet. [leave]: what came stays on the phone to be looked at.
 */
@Serializable
data class BenchLink(
    val url: String, val kind: String = "mine", val expect: String = "any", val fails: String? = null,
    val audio: Boolean = false, val section: String? = null, val live: Double? = null, val pick: Int? = null, val limit: Int = 240,
    val keep: Int? = null, val leave: Boolean = false,
)

/** What the screen said, from [ms] on. */
@Serializable
data class Said(val ms: Long, val words: String, val detail: String? = null)

@Serializable
data class BenchResult(
    val n: Int, val link: BenchLink, val outcome: String,
    /** What the look found, and when; the first thing a person learns. */
    val look: String = "", val lookMs: Long? = null,
    /** From the tap: the first byte, and the file being there. */
    val byteMs: Long? = null, val doneMs: Long? = null,
    val bytes: Long = 0, val files: Int = 0, val media: String = "",
    val engine: String = "", val tried: List<String> = emptyList(), val reason: String = "", val error: String = "",
    val said: List<Said> = emptyList(),
    /** The longest time nothing on the screen changed while it worked: what feels broken. */
    val stillMs: Long = 0,
    /** Where the screen and the engine disagreed. */
    val untrue: List<String> = emptyList(),
    /** Everything that came over the network for it, and what it took from the battery. */
    val netBytes: Long = 0, val batteryUah: Long? = null, val net: String = "",
)

@Serializable
data class BenchPhone(val app: String, val phone: String, val android: String, val started: String, val links: Int)

/** Watches one download the way a person does, and notes where what is said isn't so. Pure, so it can be tested. */
class Watcher {
    private val said = mutableListOf<Said>()
    private val wrong = linkedSetOf<String>()
    private var changed = 0L
    private var still = 0L
    private var top = 0
    private var fullSince: Long? = null
    var firstByte: Long? = null; private set

    /** At [ms] the screen shows [words] and [detail]; [done] bytes are here as the engine counts, [net] came over the network since the tap. */
    fun see(ms: Long, words: String, detail: String?, stage: String?, done: Long, net: Long) {
        val last = said.lastOrNull()
        if (last == null || last.words != words || last.detail != detail) {
            still = maxOf(still, ms - changed)
            changed = ms
            // Numbers that move are one line; a new sentence is a new one.
            if (last == null || plain(last.words) != plain(words)) said += Said(ms, words, detail)
        }
        if (firstByte == null && done > 0) firstByte = ms
        PERCENT.find(words)?.groupValues?.get(1)?.toInt()?.let { p ->
            if (p < top) wrong += "went back from $top% to $p%"
            top = maxOf(top, p)
            if (p >= 100) { if (fullSince == null) fullSince = ms } else fullSince = null
        } ?: run { fullSince = null }
        if (fullSince?.let { ms - it > 5_000 } == true) wrong += "stood at 100% without saying why"
        if (words.startsWith("Downloading") && done == 0L && net < 50_000) wrong += "said downloading before anything came"
        if (words.startsWith("Getting the details") && net > 8_000_000) wrong += "said details while megabytes came"
        if (stage == "uploading" && words.startsWith("Downloading")) wrong += "said downloading while saving"
    }

    fun end(ms: Long) { still = maxOf(still, ms - changed) }
    val lines: List<Said> get() = said
    val stillMs: Long get() = still
    val untrue: List<String> get() = wrong.toList()

    private fun plain(s: String) = s.replace(Regex("""[\d.,]+( ?[KMGT]?B)?%?"""), "#")
    private companion object { val PERCENT = Regex("""(\d+)%""") }
}

object Bench {
    val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }

    /** Links as they come: one JSON object a line (from the computer), or simply pasted text with links in it. */
    fun links(text: String): List<BenchLink> = text.lines().mapNotNull { raw ->
        val l = raw.trim()
        if (l.startsWith("{")) runCatching { json.decodeFromString(BenchLink.serializer(), l) }.getOrNull()
        else LINK.find(l)?.value?.trimEnd('.', ',', ')')?.let { u -> BenchLink(u, if (u.startsWith("magnet")) "torrent" else "mine") }
    }.distinctBy { it.url }

    /** What became of it. [playable]: null when the file isn't one that plays. */
    fun outcome(link: BenchLink, status: String, files: Int, types: List<String>, playable: Boolean?, reason: String, askedSignIn: Boolean): String = when {
        status == "done" && link.fails != null -> "came_after_all"
        status == "done" && files == 0 -> "nothing_saved"
        status == "done" && playable == false -> "does_not_play"
        status == "done" && !fits(link.expect, types) -> "wrong_thing"
        status == "done" -> "got_it"
        link.fails != null && reason.contains(link.fails, true) -> "refused_rightly"
        link.fails != null -> "wrong_reason"
        askedSignIn -> "asked_sign_in"
        status == "timeout" -> "too_slow"
        status == "choose" -> "asked_to_choose"
        else -> "failed"
    }

    private fun fits(expect: String, types: List<String>) = when (expect) {
        "video", "audio", "image" -> types.any { it.startsWith("$expect/") }
        "pdf" -> types.any { it == "application/pdf" }
        "text" -> types.any { it.startsWith("text/") }
        else -> true
    }

    private val LINK = Regex("""(https?://|magnet:\?)\S+""")
}
