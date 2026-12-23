package com.antharmaya.siphon.model

/**
 * Turns a failed job's raw error (yt-dlp, OkHttp, the output check, the hub) into one plain
 * sentence for the job card. The raw text stays on the job's detail sheet.
 */
object FailureReason {
    private data class Rule(val pattern: Regex, val text: String)

    private fun rule(pattern: String, text: String) = Rule(Regex(pattern, RegexOption.IGNORE_CASE), text)

    private const val SIGN_IN = "The site wants you signed in to get this one."

    private const val ROBOT = "The site isn't sure this phone is a person, so it holds this back. Siphon tried for a few minutes. It usually passes with a little more time, or right away on another network: Wi-Fi instead of mobile data, or the other way round."

    private const val LOCKED = "This one only plays in the site's own app or player."

    // First match wins, so the more specific causes come first.
    private val RULES = listOf(
        rule("""\bDRM\b|widevine|playready|fairplay|only plays in the site.s own""",
            LOCKED),
        // Its text says "sign in" too, but signing in isn't what is asked.
        rule("""not a (ro)?bot|(are|re) human|unusual traffic|automated (queries|requests)|\bcaptcha\b""",
            ROBOT),
        rule("""more local network""",
            "This link leads into a private network, so Siphon didn't follow it."),
        rule("""isn't valid media:.*\bHTML\b|isn't valid media:.*\bpage\b""",
            "The site sent a web page instead of the file, often a sign-in or error page."),
        rule("""isn't valid media:.*\b(init|no media payload|mdat)\b""",
            "Only the start of the stream came through, not the video itself."),
        rule("""isn't valid media|not valid media|invalid media|corrupt""",
            "What came back isn't a playable file."),
        rule("""no space left|ENOSPC|not enough (storage|space)""",
            "Your phone is out of storage."),
        rule("""(not|made this video) available in your (country|region)|geo.?(restrict|block)""",
            "This isn't available in your country."),
        rule("""sign in|log ?in|login required|private video|members.only|\b401\b|cookies|age.?(restrict|gate|verif)|confirm your age""",
            SIGN_IN),
        rule("""\b429\b|too many requests|rate.?limit""",
            "The site is limiting requests. Wait a bit, then retry."),
        rule("""\b403\b|forbidden""",
            "The site refused the download. It may need its player page or a sign-in."),
        rule("""\b404\b|\b410\b|not found|does not exist|has been removed|no longer available|video unavailable|this video is unavailable""",
            "The link is gone or the video was removed."),
        rule("""unable to resolve host|unknownhost|no address associated|network is unreachable|failed to connect|connection (reset|refused|abort)|software caused connection abort|ssl ?handshake""",
            "Couldn't reach the site. Check your connection, then retry."),
        rule("""timed? ?out|timeout""",
            "The site took too long to answer."),
        rule("""unsupported url|no media found|no output files|no video formats|nothing to download|could not inspect""",
            "Siphon couldn't find a video or file on that page."),
        rule("""ffmpeg exited|conversion failed|postprocessing""",
            "It came, but putting it together on this phone went wrong. Trying again often helps."),
        rule("""relay stopped responding""",
            "The cloud runner stopped before it finished."),
    )

    /** The one failure the person can fix themselves: signing in to the site. */
    fun needsSignIn(error: String?): Boolean = !error.isNullOrBlank() && plain(error) == SIGN_IN

    /** The site takes this phone for a program. Another way of asking, another network or a little time helps. */
    fun isRobotCheck(error: String?): Boolean = !error.isNullOrBlank() && plain(error) == ROBOT

    /** Trying again won't change it. */
    fun isLocked(error: String?): Boolean = !error.isNullOrBlank() && plain(error) == LOCKED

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
                "The download stopped without saying why."
            } else {
                "Tried ${joinSteps(steps)}, and none of them found the file."
            }
        }
        // A bare code like "pa0" is the engine failing to start, not something the user can act on.
        if (text.length <= 4 && text.none { it == ' ' }) {
            return "The download engine didn't start. Retry, or reinstall if it keeps happening."
        }
        RULES.firstOrNull { it.pattern.containsMatchIn(text) }?.let { return it.text }
        return firstLine(text)
    }

    private fun joinSteps(steps: List<String>): String = when (steps.size) {
        1 -> steps[0]
        2 -> "${steps[0]} and ${steps[1]}"
        else -> steps.dropLast(1).joinToString(", ") + " and " + steps.last()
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
        if (line.isEmpty()) return "The download stopped without saying why."
        if (line.length > 140) line = line.take(137).trimEnd() + "…"
        line = line.replaceFirstChar { it.uppercaseChar() }
        return if (line.last() in ".!?…") line else "$line."
    }
}
