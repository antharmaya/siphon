package com.antharmaya.siphon.engine

/**
 * One bar for a download yt-dlp makes in parts. It fetches the picture, then the sound, and counts each
 * from zero; here the picture is most of the bar and the sound the rest, so it only ever moves forward.
 */
class PartProgress {
    private var parts = 1
    private var at = 0
    private var best = 0.0

    private var item = 1
    private var items = 1

    fun hear(line: String) {
        // A list of several: each counts from nothing again, and all of them together are the whole.
        ITEM.find(line)?.let { item = it.groupValues[1].toInt(); items = maxOf(1, it.groupValues[2].toInt()); at = 0; parts = 1 }
        FORMATS.find(line)?.let { parts = it.groupValues[1].count { c -> c == '+' } + 1 }
        if (line.startsWith("[download] Destination:") || line.contains("has already been downloaded")) at++
    }

    fun whole(percent: Double): Double {
        val p = percent.coerceIn(0.0, 100.0)
        val all = if (parts < 2) p else if (at <= 1) p * FIRST else 100 * FIRST + p * (1 - FIRST) * (at - 1).coerceAtMost(parts - 1) / (parts - 1)
        best = maxOf(best, ((item - 1) * 100.0 + all.coerceAtMost(100.0)) / items)
        return best
    }

    private companion object {
        const val FIRST = .92
        val ITEM = Regex("""^\[download] Downloading item (\d+) of (\d+)""")
        val FORMATS = Regex("""Downloading \d+ format\(s\): (\S+)""")
    }
}
