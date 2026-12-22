package com.antharmaya.siphon.engine

/**
 * One bar for a download yt-dlp makes in parts. It fetches the picture, then the sound, and counts each
 * from zero; here the picture is most of the bar and the sound the rest, so it only ever moves forward.
 */
class PartProgress {
    private var parts = 1
    private var at = 0
    private var best = 0.0

    fun hear(line: String) {
        FORMATS.find(line)?.let { parts = it.groupValues[1].count { c -> c == '+' } + 1 }
        if (line.startsWith("[download] Destination:") || line.contains("has already been downloaded")) at++
    }

    fun whole(percent: Double): Double {
        val p = percent.coerceIn(0.0, 100.0)
        val all = if (parts < 2) p else if (at <= 1) p * FIRST else 100 * FIRST + p * (1 - FIRST) * (at - 1).coerceAtMost(parts - 1) / (parts - 1)
        best = maxOf(best, all.coerceAtMost(100.0))
        return best
    }

    private companion object {
        const val FIRST = .92
        val FORMATS = Regex("""Downloading \d+ format\(s\): (\S+)""")
    }
}
