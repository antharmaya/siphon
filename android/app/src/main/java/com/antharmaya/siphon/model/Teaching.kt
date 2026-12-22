package com.antharmaya.siphon.model

/**
 * How someone runs Siphon, asked once on first open. Phone only needs nothing else; the rest
 * add another machine for big jobs, paired from Settings. Any of them can change later.
 */
enum class RunMode(val id: String, val title: String, val line: String, val setupHint: String?) {
    PHONE(
        "phone", "Just this phone",
        "Downloads run here, with no account and no other device.",
        null,
    ),
    HOME(
        "home", "Phone and a computer at home",
        "A computer on the same Wi-Fi takes the big jobs.",
        "On the computer, run siphon serve, then pair with the code it shows.",
    ),
    COMPUTER(
        "computer", "Phone and my computer, anywhere",
        "Your computer takes the big jobs, even when you're out.",
        "Run siphon serve on the computer, reach it with Tailscale or a Cloudflare Tunnel, then pair.",
    ),
    SERVER(
        "server", "Phone and my server or NAS",
        "A machine that's always on takes the big jobs.",
        "Run siphon serve on the server, then pair with the code it shows.",
    ),
    CLOUD(
        "cloud", "Phone and my Cloudflare hub",
        "Your own Cloudflare account takes the big jobs and keeps backups.",
        "Open your hub page, copy its pair code, and enter it here.",
    ),
    ;

    val needsPairing: Boolean get() = setupHint != null

    companion object {
        fun fromId(id: String?): RunMode? = entries.firstOrNull { it.id == id }
    }
}

/** One plain sentence per setting: what happens when it's on, shown right under the control. */
object SettingHelp {
    const val AUDIO_ONLY = "Saves just the sound, as an M4A file."
    const val REVIEW_FIRST = "Shows the qualities and sizes first, and waits for you to pick one."
    const val SECTION = "Saves only this part, like 0:30-1:45."
    const val SPONSORBLOCK = "Cuts sponsor segments out of YouTube videos, using SponsorBlock's community list."
    const val PLAYLIST = "When the link is a playlist, saves every video in it."
    const val RESOLVER = "Leave it on Auto: a plain download, then yt-dlp, then the site's own embed player."
    const val SIGN_IN = "Sends your sign-in from Siphon's browser, for posts that need you logged in."
    const val HAND_OFF = "If the phone can't get a link, your paired machine tries it instead."
    const val VAULT = "Copies each finished download to your vault, so it's safe if you lose the phone."
    const val AUTO_PULL = "Copies files your paired machine finishes into Downloads/Siphon on this phone."
    const val BOX_PARALLEL = "How many downloads your paired machine runs at once."
    const val PAIRING = "Optional: a computer, server or Cloudflare hub that downloads for this phone."
    const val UPDATE_YTDLP = "Gets the newest yt-dlp, which fixes sites that changed."
    const val CLEAR_LIST = "Removes finished and failed jobs from the list, and keeps your files."
    const val ALWAYS_ASK = "Opens the options for every link you share, even a single file."
    const val START_KIND = "Starts links like this one as soon as you share them."
    const val INTAKE = "What happens when you share a link to Siphon; a live stream always asks."
    const val NEEDS_PAIRING = "Pair a machine above to use this."

    fun preset(p: SiphonPreset): String = when (p) {
        SiphonPreset.BEST -> "The best video and sound the site has."
        SiphonPreset.COMPAT -> "An MP4 that plays on any phone, TV or editor."
        SiphonPreset.SMALL -> "Up to 720p, to save space and data."
        SiphonPreset.ARCHIVE -> "The best quality plus subtitles, cover image and details."
    }

    /** Every sentence, for tests that keep them short and plain. */
    val all: List<String>
        get() = listOf(
            AUDIO_ONLY, REVIEW_FIRST, SECTION, SPONSORBLOCK, PLAYLIST, RESOLVER, SIGN_IN, HAND_OFF,
            VAULT, AUTO_PULL, BOX_PARALLEL, PAIRING, UPDATE_YTDLP, CLEAR_LIST, NEEDS_PAIRING,
            ALWAYS_ASK, START_KIND, INTAKE,
        ) + SiphonPreset.entries.map(::preset) + RunMode.entries.flatMap { listOfNotNull(it.line, it.setupHint) }
}
