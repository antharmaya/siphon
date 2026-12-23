package com.antharmaya.siphon.model

import com.antharmaya.siphon.R

/** How downloads run and where files go: what Settings holds, in one value the engines read as they start. */
data class Choices(
    /** Downloads side by side; the rest wait their turn. */
    val atOnce: Int = 3,
    /** The most each download may take, in KB a second. 0: as fast as it can. */
    val limitKb: Int = 0,
    val wifiOnly: Boolean = false,
    val folders: Folders = Folders.ONE,
    val names: Names = Names.TITLE,
    val subtitles: Boolean = false,
) {
    enum class Folders(val id: String, private val word: Int) { ONE("one", R.string.folders_one), KIND("kind", R.string.folders_kind), SITE("site", R.string.folders_site); val label get() = say(word) }
    enum class Names(val id: String, private val word: Int) { TITLE("title", R.string.names_title), MAKER("maker", R.string.names_maker); val label get() = say(word) }

    /** The folder under Downloads/Siphon a file goes in; empty for Siphon's own. */
    fun folder(mime: String, name: String, url: String): String = when (folders) {
        Folders.ONE -> ""
        Folders.KIND -> kindFolder(mime, name)
        Folders.SITE -> SiphonFormatters.sanitizeFilename(SiphonFormatters.host(url)).trim('.', ' ').ifBlank { "Other" }
    }

    /** yt-dlp's name for a video: its title, or who made it and then the title. A maker it doesn't know is left out. */
    val template: String get() = (if (names == Names.MAKER) "%(uploader,channel,artist&{} - |)s" else "") + "%(title).120B [%(id)s].%(ext)s"

    /** One of a post's pieces: its title, or who made it and then the title, numbered when there are several. [own]: the name it came with, used when the post has no title. */
    fun pieceName(own: String, title: String?, maker: String?, n: Int, of: Int): String {
        val ext = own.substringAfterLast('.', "").let { if (it.length in 1..5) ".$it" else "" }
        val called = title?.let(SiphonFormatters::cleanTitle)?.let(SiphonFormatters::sanitizeFilename)?.trim()?.take(100)?.trim()?.takeIf { it.isNotEmpty() } ?: return if (names == Names.MAKER && !maker.isNullOrBlank() && !own.contains(maker, true)) "$maker - $own" else own
        return (if (names == Names.MAKER && !maker.isNullOrBlank()) "$maker - " else "") + called + (if (of > 1) " $n" else "") + ext
    }

    companion object {
        const val MOST_AT_ONCE = 5

        /** Folder names on disk stay the same in every language, so a change of language never splits a collection. */
        fun kindFolder(mime: String, name: String): String {
            val ext = name.substringAfterLast('.', "").lowercase()
            return when {
                mime.startsWith("video/") || ext in setOf("mp4", "mkv", "webm", "mov", "m4v") -> "Videos"
                mime.startsWith("audio/") || ext in setOf("mp3", "m4a", "opus", "ogg", "flac", "wav", "aac") -> "Sound"
                mime.startsWith("image/") || ext in setOf("jpg", "jpeg", "png", "webp", "gif", "heic", "avif") -> "Pictures"
                else -> "Files"
            }
        }
    }
}
