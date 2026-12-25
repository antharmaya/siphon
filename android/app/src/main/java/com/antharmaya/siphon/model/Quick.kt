package com.antharmaya.siphon.model

import com.antharmaya.siphon.R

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
    /** A page and only that: the tap keeps it to read (a PDF unless the person picks Text or Picture). */
    val keeps: Boolean = false,
) {
    companion object {
        /** A list longer than this is chosen from, not taken whole by one tap. */
        const val WHOLE = 30

        /** What "Keep this page" keeps when nothing else was picked (see [com.antharmaya.siphon.engine.page.KeepPage.As]). */
        const val KEEP_PDF = 1

        fun of(url: String, look: LinkLook?, base: GrabOptions, audio: Boolean): Quick {
            val offer = look as? LinkLook.Offer
            val option = offer?.options?.firstOrNull()
            val shown = option?.look ?: look
            val at = base.copy(url = option?.url ?: url, title = (option?.look as? LinkLook.File)?.name ?: base.title, headers = base.headers + listOfNotNull(option?.referer?.let { "Referer" to it }))
            return when (shown) {
                is LinkLook.Gone -> Quick(say(R.string.close))
                LinkLook.Locked -> Quick(say(R.string.sign_in_once), inApp = true)
                LinkLook.Empty -> Quick(say(R.string.keep_page), at.copy(formatSelector = Picks.keep(KEEP_PDF), audioOnly = false), keeps = true)
                LinkLook.Doubted -> Quick(say(R.string.keep_trying), at.copy(audioOnly = audio))
                is LinkLook.File -> Quick(say(R.string.download), at)
                is LinkLook.Single -> {
                    val song = offer?.song
                    val clip = !shown.sound && !shown.live && song == null
                    Quick(if (shown.live) say(R.string.record_it) else if (song != null) say(R.string.download_there) else say(R.string.download), at.copy(audioOnly = song != null || audio && clip, formatSelector = if (song != null) Picks.SONG else null, author = song), clip = clip)
                }
                is LinkLook.Post -> Quick(
                    if (shown.pieces.size > 1) say(R.string.download_all, shown.pieces.size) else say(R.string.download),
                    at.copy(formatSelector = shown.engine, pieces = shown.pieces.size.takeIf { !shown.truncated }, author = shown.author, links = if (shown.declared) shown.pieces.map { it.url } else emptyList(), audioOnly = false),
                )
                is LinkLook.Collection -> when {
                    shown.pieceOf != null || shown.truncated || shown.entries.size > WHOLE -> Quick(say(R.string.choose_from, "${shown.entries.size}${if (shown.truncated) "+" else ""}"), inApp = true)
                    shown.noun == "files" -> Quick(if (shown.entries.size == 1) say(R.string.download) else say(R.string.download_all, shown.entries.size), at, GroupPick(shown.title ?: say(R.string.files), shown.entries))
                    shown.entries.first().kind == "song" -> Quick(say(R.string.download_all_there, shown.entries.size), at.copy(playlist = true, audioOnly = true, formatSelector = Picks.SONG_BEST))
                    else -> Quick(say(R.string.download_all, shown.entries.size), at.copy(playlist = true, audioOnly = audio), clip = shown.noun == "videos")
                }
                // Not known yet, or never learned: the engine finds out while it works.
                else -> Quick(say(R.string.download), at.copy(audioOnly = audio))
            }
        }
    }
}
