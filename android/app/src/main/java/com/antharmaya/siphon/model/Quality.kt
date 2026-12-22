package com.antharmaya.siphon.model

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
        SiphonPreset.FIT -> "Fits this phone"
        SiphonPreset.BEST -> "Best there is"
        SiphonPreset.COMPAT -> "Plays anywhere"
        SiphonPreset.SMALL -> "Small"
        SiphonPreset.ARCHIVE -> "Everything"
    }

    fun good(p: SiphonPreset, on: Phone): String = when (p) {
        SiphonPreset.FIT -> "${size(on.height)}, as sharp as this screen goes, and it always plays."
        SiphonPreset.BEST -> if (on.plays4k && on.height < 2160) "The finest the site has, up to 4K, which this phone plays too." else "The finest the site has, for a TV or a big screen."
        SiphonPreset.COMPAT -> "An MP4 that opens on any phone, TV or editor."
        SiphonPreset.SMALL -> "720p at most, quick to get and easy on your data."
        SiphonPreset.ARCHIVE -> "The finest, with subtitles, cover and details inside."
    }

    fun cost(p: SiphonPreset, on: Phone): String = when (p) {
        SiphonPreset.FIT -> if (on.height >= 2160) "4K files are big." else "Less than a 4K TV could show."
        SiphonPreset.BEST -> if (on.plays4k) "Much bigger and slower to arrive." else "Much bigger, and this phone may not play it."
        SiphonPreset.COMPAT -> "Sometimes a step less sharp."
        SiphonPreset.SMALL -> "Soft on a big screen."
        SiphonPreset.ARCHIVE -> "The biggest files of all."
    }

    fun size(height: Int) = if (height >= 2160) "4K" else "${height}p"
}
