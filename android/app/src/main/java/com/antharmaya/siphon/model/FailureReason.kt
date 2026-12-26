package com.antharmaya.siphon.model

import com.antharmaya.siphon.R

/**
 * Turns a failed job's raw error (yt-dlp, OkHttp, the output check, the hub) into one plain
 * sentence for the job card. The raw text stays on the job's detail sheet.
 */
object FailureReason {
    private data class Rule(val pattern: Regex, val word: Int)

    private fun rule(pattern: String, word: Int) = Rule(Regex(pattern, RegexOption.IGNORE_CASE), word)

    // First match wins, so the more specific causes come first.
    private val RULES = listOf(
        rule("""\bDRM\b|widevine|playready|fairplay|only plays in the site.s own""",
            R.string.why_locked),
        // Its text says "sign in" too, but signing in isn't what is asked.
        rule("""not a (ro)?bot|(are|re) human|unusual traffic|automated (queries|requests)|\bcaptcha\b""",
            R.string.why_robot),
        rule("""more local network""",
            R.string.why_private),
        rule("""isn't valid media:.*\bHTML\b|isn't valid media:.*\bpage\b""",
            R.string.why_page),
        rule("""isn't valid media:.*\b(init|no media payload|mdat)\b""",
            R.string.why_start_only),
        rule("""isn't valid media|not valid media|invalid media|corrupt""",
            R.string.why_not_playable),
        rule("""no space left|ENOSPC|not enough (storage|space)""",
            R.string.why_full),
        rule("""(not|made this video) available in your (country|region)|geo.?(restrict|block)""",
            R.string.why_country),
        rule("""sign in|log ?in|login required|private video|members.only|\b401\b|cookies|age.?(restrict|gate|verif)|confirm your age""",
            R.string.why_sign_in),
        rule("""\b429\b|too many requests|rate.?limit""",
            R.string.why_limit),
        rule("""\b403\b|forbidden""",
            R.string.why_refused),
        rule("""\b404\b|\b410\b|not found|does not exist|has been removed|no longer available|video unavailable|this video is unavailable""",
            R.string.why_gone),
        rule("""unable to resolve host|unknownhost|no address associated|network is unreachable|failed to connect|connection (reset|refused|abort)|software caused connection abort|ssl ?handshake""",
            R.string.why_unreachable),
        rule("""timed? ?out|timeout""",
            R.string.why_slow),
        rule("""unsupported url|no media found|no output files|no video formats|nothing to download|could not inspect""",
            R.string.why_nothing),
        rule("""ffmpeg exited|conversion failed|postprocessing""",
            R.string.why_join),
        rule("""relay stopped responding""",
            R.string.why_runner),
    )

    /** The place says plainly it hasn't got it any more. */
    fun isGone(error: String?): Boolean = !error.isNullOrBlank() && rule(error) == R.string.why_gone

    /** The one failure the person can fix themselves: signing in to the site. */
    fun needsSignIn(error: String?): Boolean = !error.isNullOrBlank() && rule(error) == R.string.why_sign_in

    /** The site takes this phone for a program. Another way of asking, another network or a little time helps. */
    fun isRobotCheck(error: String?): Boolean = !error.isNullOrBlank() && rule(error) == R.string.why_robot

    /** Trying again won't change it. */
    fun isLocked(error: String?): Boolean = !error.isNullOrBlank() && rule(error) == R.string.why_locked

    /** Which known cause this is. A name a machine compares, so it holds in every language. */
    private fun rule(error: String?): Int? = error?.trim()?.takeIf { it.isNotEmpty() }?.let { e -> RULES.firstOrNull { it.pattern.containsMatchIn(e) }?.word }

    private val PREFIXES = listOf(
        Regex("""^(?:[a-z]+\.)+[A-Za-z]*(?:Exception|Error):\s*"""),
        Regex("""^ERROR:\s*""", RegexOption.IGNORE_CASE),
        Regex("""^\[[\w:.-]+]\s*(?:[\w-]+:\s*)?"""),
    )

    fun plain(error: String?, tried: List<Pair<String, String>> = emptyList()): String {
        val text = error?.trim().orEmpty()
        if (text.isEmpty()) {
            val steps = tried.map { it.first }.filter { it.isNotBlank() }.distinct()
            return if (steps.isEmpty()) {
                say(R.string.why_silent)
            } else {
                say(R.string.why_tried, sayAll(steps))
            }
        }
        // A bare code like "pa0" is the engine failing to start, not something the user can act on.
        if (text.length <= 4 && text.none { it == ' ' }) {
            return say(R.string.why_engine)
        }
        rule(text)?.let { return say(it) }
        return firstLine(text)
    }

    private fun firstLine(text: String): String {
        var line = text.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }.orEmpty()
        var changed = true
        while (changed) {
            changed = false
            for (p in PREFIXES) {
                val next = line.replaceFirst(p, "")
                if (next != line) {
                    line = next.trim()
                    changed = true
                }
            }
        }
        if (line.isEmpty()) return say(R.string.why_silent)
        if (line.length > 240) line = line.take(237).trimEnd() + "…"
        line = line.replaceFirstChar { it.uppercaseChar() }
        return if (line.last() in ".!?…。।۔؟！？") line else "$line."
    }
}
