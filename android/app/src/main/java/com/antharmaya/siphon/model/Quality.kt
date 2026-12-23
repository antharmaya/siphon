package com.antharmaya.siphon.model

import com.antharmaya.siphon.R

/** What the device in hand can do, found out on that device: how sharp its screen is, and what its chip plays. */
data class Phone(
    /** The finest video height worth fetching here: 1080 for a full-HD screen. */
    val height: Int = 1080,
    /** What its chip plays at that height, as yt-dlp names it. */
    val codecs: List<String> = listOf("avc|h264"),
    /** It also plays 4K. */
    val plays4k: Boolean = false,
    /** Its screen shows HDR. */
    val hdr: Boolean = false,
)

/** The qualities in plain words: the name, what's good about it here, and what it costs. */
object Quality {
    fun name(p: SiphonPreset): String = when (p) {
        SiphonPreset.FIT -> say(R.string.q_fit)
        SiphonPreset.BEST -> say(R.string.q_best)
        SiphonPreset.COMPAT -> say(R.string.q_any)
        SiphonPreset.SMALL -> say(R.string.q_small)
        SiphonPreset.ARCHIVE -> say(R.string.q_all)
    }

    fun good(p: SiphonPreset, on: Phone): String = when (p) {
        SiphonPreset.FIT -> say(R.string.q_fit_good, size(on.height))
        SiphonPreset.BEST -> if (on.plays4k && on.height < 2160) say(R.string.q_best_good_4k) else say(R.string.q_best_good)
        SiphonPreset.COMPAT -> say(R.string.q_any_good)
        SiphonPreset.SMALL -> say(R.string.q_small_good)
        SiphonPreset.ARCHIVE -> say(R.string.q_all_good)
    }

    fun cost(p: SiphonPreset, on: Phone): String = when (p) {
        SiphonPreset.FIT -> if (on.height >= 2160) say(R.string.q_fit_cost_4k) else say(R.string.q_fit_cost)
        SiphonPreset.BEST -> if (on.plays4k) say(R.string.q_best_cost_4k) else say(R.string.q_best_cost)
        SiphonPreset.COMPAT -> say(R.string.q_any_cost)
        SiphonPreset.SMALL -> say(R.string.q_small_cost)
        SiphonPreset.ARCHIVE -> say(R.string.q_all_cost)
    }

    fun size(height: Int) = if (height >= 2160) "4K" else "${height}p"
}
