package com.antharmaya.siphon.model

/** What a link amounts to, for the start-or-ask rule. The ids are the engine's (`siphon.intake`). */
enum class LinkKind(val id: String, val title: String, val startsByDefault: Boolean) {
    FILE("file", "A file", true),
    VIDEO("video", "A video", true),
    PLAYLIST("playlist", "A playlist, channel or album", false),
    GALLERY("gallery", "A post with several photos or videos", false),
    OTHER("other", "Anything else", false),
    ;

    companion object {
        fun fromId(id: String?): LinkKind? = entries.firstOrNull { it.id == id }
    }
}

/** Which kinds start at once. [starts] holds only what the person changed. */
data class IntakeRules(val alwaysAsk: Boolean = false, val starts: Map<LinkKind, Boolean> = emptyMap()) {
    fun startsFor(kind: LinkKind): Boolean = starts[kind] ?: kind.startsByDefault
}

/**
 * Smart defaults: one obvious file or video starts at once; a playlist, a gallery or anything unclear
 * opens the sheet. The same rule as the engine's `siphon.intake`, tested against the same file.
 */
object Intake {
    fun kindOf(look: LinkLook): LinkKind = when (look) {
        is LinkLook.File -> LinkKind.FILE
        is LinkLook.Single -> LinkKind.VIDEO
        is LinkLook.Collection -> LinkKind.PLAYLIST
        is LinkLook.Gallery -> LinkKind.GALLERY
        LinkLook.Looking, LinkLook.Unknown -> LinkKind.OTHER
    }

    /** True to start without asking. A live stream has no end and a cut-off list no known size, so both ask. */
    fun starts(kind: LinkKind, rules: IntakeRules, live: Boolean = false, truncated: Boolean = false): Boolean =
        !live && !truncated && !rules.alwaysAsk && rules.startsFor(kind)

    fun starts(look: LinkLook, rules: IntakeRules): Boolean {
        if (look == LinkLook.Looking || look == LinkLook.Unknown) return false // nothing learned: nothing to start
        val collection = look as? LinkLook.Collection
        if (collection != null && collection.entries.isEmpty()) return false
        return starts(kindOf(look), rules, live = (look as? LinkLook.Single)?.live == true, truncated = collection?.truncated == true)
    }

    /**
     * Whether a link handed to the app may start by itself. Only a share the person just made counts:
     * a web page can open a VIEW link on its own, and Android delivers an old share again after a
     * rotation or from the recent apps list, which would download it twice. Shared text with several
     * links is a choice, so it asks.
     */
    fun mayStart(shared: Boolean, redelivered: Boolean, text: String?): Boolean =
        shared && !redelivered && SiphonFormatters.countUrls(text) == 1
}
