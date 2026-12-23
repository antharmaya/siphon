package com.antharmaya.siphon.model

/**
 * What one tap takes, from a link and what is known about it so far: the likeliest wish, with the person's own
 * settings. The sheet over other apps has one button; this is what stands on it and what it does.
 */
data class Quick(
    val button: String,
    /** The download it starts; null when there is nothing one tap could do. */
    val options: GrabOptions? = null,
    /** Every entry of a list of files, each as its own download. */
    val group: GroupPick? = null,
    /** It takes the whole app: a sign-in, or a choice among many. */
    val inApp: Boolean = false,
    /** Picture and sound, or just the sound, makes sense here. */
    val clip: Boolean = false,
) {
    companion object {
        /** A list longer than this is chosen from, not taken whole by one tap. */
        const val WHOLE = 30

        fun of(url: String, look: LinkLook?, base: GrabOptions, audio: Boolean): Quick {
            val offer = look as? LinkLook.Offer
            val option = offer?.options?.firstOrNull()
            val shown = option?.look ?: look
            val at = base.copy(url = option?.url ?: url, title = (option?.look as? LinkLook.File)?.name ?: base.title, headers = base.headers + listOfNotNull(option?.referer?.let { "Referer" to it }))
            return when (shown) {
                is LinkLook.Gone -> Quick("Close")
                LinkLook.Locked -> Quick("Sign in once", inApp = true)
                LinkLook.Empty -> Quick("Open the page", inApp = true)
                LinkLook.Doubted -> Quick("Keep trying", at.copy(audioOnly = audio))
                is LinkLook.File -> Quick("Download", at)
                is LinkLook.Single -> {
                    val song = offer?.song
                    val clip = !shown.sound && !shown.live && song == null
                    Quick(if (shown.live) "Record it" else if (song != null) "Download from there" else "Download", at.copy(audioOnly = song != null || audio && clip, formatSelector = if (song != null) Picks.SONG else null, author = song), clip = clip)
                }
                is LinkLook.Post -> Quick(
                    if (shown.pieces.size > 1) "Download all ${shown.pieces.size}" else "Download",
                    at.copy(formatSelector = shown.engine, pieces = shown.pieces.size.takeIf { !shown.truncated }, author = shown.author, links = if (shown.declared) shown.pieces.map { it.url } else emptyList(), audioOnly = false),
                )
                is LinkLook.Collection -> when {
                    shown.pieceOf != null || shown.truncated || shown.entries.size > WHOLE -> Quick("Choose from ${shown.entries.size}${if (shown.truncated) "+" else ""}", inApp = true)
                    shown.noun == "files" -> Quick(if (shown.entries.size == 1) "Download" else "Download all ${shown.entries.size}", at, GroupPick(shown.title ?: "Files", shown.entries))
                    shown.entries.first().kind == "song" -> Quick("Download all ${shown.entries.size} from there", at.copy(playlist = true, audioOnly = true, formatSelector = Picks.SONG_BEST))
                    else -> Quick("Download all ${shown.entries.size}", at.copy(playlist = true, audioOnly = audio), clip = shown.noun == "videos")
                }
                // Not known yet, or never learned: the engine finds out while it works.
                else -> Quick("Download", at.copy(audioOnly = audio))
            }
        }
    }
}
