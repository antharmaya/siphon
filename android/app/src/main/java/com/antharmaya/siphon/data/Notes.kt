package com.antharmaya.siphon.data

import android.content.Context
import com.antharmaya.siphon.engine.MediaStoreSaver
import com.antharmaya.siphon.model.SavedFileRef
import com.antharmaya.siphon.model.SiphonFormatters
import java.io.File

/**
 * Text shared to Siphon that isn't a link is kept as a note: a Markdown file in Downloads/Siphon/Notes, where the
 * Library's Reading shelf and the phone's file manager both find it. Its words go into the [TextIndex] at once.
 */
object Notes {
    /** Past this many letters, shared text is a piece of writing even when a link stands in it. */
    const val LONG = 280

    /** Words outside the links needed before long text counts as writing rather than a link with its title. */
    private const val PROSE = 200

    /** About as much of a first line as a title holds. */
    const val TITLE = 60

    const val FOLDER = "Notes"

    private val LINKS = Regex("""(?:https?://|magnet:\?)\S+""", RegexOption.IGNORE_CASE)
    private val HEADING = Regex("""^\s*(?:#{1,6}\s+|[>*\-+]\s+)""")

    /**
     * Whether shared [text] is a note. Text without a link is; so is long writing that merely has one in it.
     * A link alone, or a link with a short title or line around it, stays a link and downloads as always.
     */
    fun isNote(text: String?, subject: String? = null): Boolean {
        if (text.isNullOrBlank()) return false
        if (SiphonFormatters.extractUrlFromShareText(listOfNotNull(text, subject).joinToString(" ")) == null) return true
        if (SiphonFormatters.extractUrlFromShareText(text) == null) return false // the link came in the subject
        return text.trim().length > LONG && LINKS.replace(text, " ").trim().length >= PROSE
    }

    /** The subject the sharing app gave, else the first line that says something, cut near [TITLE] letters at a word. */
    fun title(text: String, subject: String? = null): String {
        subject?.trim()?.takeIf { it.isNotEmpty() && SiphonFormatters.extractUrlFromShareText(it) == null }?.let { return cut(it) }
        val first = text.lineSequence().map { HEADING.replace(it, "").replace(LINKS, "").trim() }.firstOrNull { it.isNotEmpty() } ?: return ""
        return cut(first)
    }

    private fun cut(s: String): String {
        val one = s.replace(Regex("""\s+"""), " ").trim()
        if (one.length <= TITLE) return one
        val room = one.take(TITLE)
        val space = room.lastIndexOf(' ')
        return (if (space >= TITLE / 2) room.take(space) else room).trimEnd(' ', ',', ';', ':', '-', '.') + "\u2026"
    }

    /** The file's text: the subject as its heading when there was one, then what was shared, as it was. */
    fun body(text: String, subject: String? = null): String {
        val head = subject?.trim()?.takeIf { it.isNotEmpty() && SiphonFormatters.extractUrlFromShareText(it) == null && !text.trimStart().startsWith(it) }
        return (if (head != null) "# $head\n\n" else "") + text.trim() + "\n"
    }

    /** Its file name. A note with nothing to call it by is called by the time it was kept. */
    fun fileName(title: String, now: Long = System.currentTimeMillis()): String =
        SiphonFormatters.sanitizeFilename(title.removeSuffix("\u2026")).trim('.', ' ').ifBlank {
            "Note " + java.text.SimpleDateFormat("yyyy-MM-dd HH.mm", java.util.Locale.ROOT).format(java.util.Date(now))
        } + ".md"

    /** Saves the note where downloads go and indexes its words. Off the main thread: it writes a file. */
    fun keep(context: Context, text: String, subject: String?, index: TextIndex?): SavedFileRef {
        val title = title(text, subject)
        val body = body(text, subject)
        val name = fileName(title)
        val draft = File(context.cacheDir, "note-${System.nanoTime()}.md")
        try {
            draft.writeText(body)
            val saved = MediaStoreSaver.saveFileToDownloads(context, draft, name, "text/markdown", FOLDER)
            runCatching { index?.put(saved.uri, title.ifBlank { name.removeSuffix(".md") }, body) }
            return saved
        } finally {
            draft.delete()
        }
    }
}
