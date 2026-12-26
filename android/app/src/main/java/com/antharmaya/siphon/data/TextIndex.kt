package com.antharmaya.siphon.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import android.database.sqlite.SQLiteOpenHelper
import android.net.Uri
import com.antharmaya.siphon.model.LinkLooks

/**
 * The words inside what was kept, so that the Library finds a note or a page by something written in it, not only by
 * its name. It lives on the phone, in Android's own SQLite with its full-text search (FTS4), and never leaves it.
 *
 * Whatever has text goes in here, by the address of its file: notes as they are saved, the text of md, txt and html
 * files in the Library (read in the background when the Library loads, see [readable] and [textOf]), and later the
 * text of kept pages and of PDFs. Whoever has the text calls [put]; [search] answers with addresses, and the Library
 * shows what it holds of those. [excerpt] gives the first words, for a line under the title.
 *
 * Every call reads or writes the database: call them away from the main thread.
 */
class TextIndex(context: Context, name: String? = FILE) : SQLiteOpenHelper(context, name, null, 1) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE kept (id INTEGER PRIMARY KEY, uri TEXT NOT NULL UNIQUE)")
        // unicode61 folds case beyond English letters; a phone whose SQLite lacks it still searches, English case only.
        try {
            db.execSQL("CREATE VIRTUAL TABLE words USING fts4(title, body, tokenize=unicode61)")
        } catch (_: SQLiteException) {
            db.execSQL("CREATE VIRTUAL TABLE words USING fts4(title, body)")
        }
    }

    override fun onUpgrade(db: SQLiteDatabase, from: Int, to: Int) = Unit

    /** [uri]'s words, replacing what was there. Empty [text] still counts: it was read, and there was nothing to find. */
    fun put(uri: String, title: String, text: String) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val id = idOf(db, uri) ?: db.insertOrThrow("kept", null, ContentValues().apply { put("uri", uri) })
            db.delete("words", "docid = ?", arrayOf(id.toString()))
            db.insertOrThrow("words", null, ContentValues().apply { put("docid", id); put("title", title); put("body", text.take(MOST)) })
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun remove(uri: String) {
        val db = writableDatabase
        val id = idOf(db, uri) ?: return
        db.beginTransaction()
        try {
            db.delete("words", "docid = ?", arrayOf(id.toString()))
            db.delete("kept", "id = ?", arrayOf(id.toString()))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /** What was deleted elsewhere goes from here too: everything but [uris]. */
    fun keepOnly(uris: Set<String>) {
        (known() - uris).forEach(::remove)
    }

    /** Addresses already read, so the background reading skips them. */
    fun known(): Set<String> = readableDatabase.rawQuery("SELECT uri FROM kept", null).use { c -> buildSet { while (c.moveToNext()) add(c.getString(0)) } }

    /** Addresses whose title or text holds every word of [query], each word also as the start of a longer one. */
    fun search(query: String): Set<String> {
        val match = matchOf(query) ?: return emptySet()
        return runCatching {
            readableDatabase.rawQuery("SELECT kept.uri FROM words JOIN kept ON kept.id = words.docid WHERE words MATCH ?", arrayOf(match)).use { c ->
                buildSet { while (c.moveToNext()) add(c.getString(0)) }
            }
        }.getOrDefault(emptySet())
    }

    /** The first words of each of [uris] that has any, on one line. */
    fun excerpts(uris: Collection<String>): Map<String, String> {
        if (uris.isEmpty()) return emptyMap()
        val want = uris.toSet()
        return readableDatabase.rawQuery("SELECT kept.uri, substr(words.body, 1, 600) FROM words JOIN kept ON kept.id = words.docid", null).use { c ->
            buildMap { while (c.moveToNext()) { val u = c.getString(0); if (u in want) excerptOf(c.getString(1).orEmpty())?.let { put(u, it) } } }
        }
    }

    private fun idOf(db: SQLiteDatabase, uri: String): Long? =
        db.rawQuery("SELECT id FROM kept WHERE uri = ?", arrayOf(uri)).use { c -> if (c.moveToFirst()) c.getLong(0) else null }

    companion object {
        const val FILE = "text.db"

        /** About 200 KB of text per thing: more than enough to find it by, and the index stays small. */
        const val MOST = 200_000

        private val WORD = Regex("""[\p{L}\p{N}\p{M}]+""")
        private val SPACE = Regex("""\s+""")
        private val MARKS = Regex("""^[#>*\-+\s]+|[*_`~]+""")

        /** The words people typed, as FTS4 wants them: each one quoted, as a prefix, all of them needed. */
        fun matchOf(query: String): String? = WORD.findAll(query).map { "\"${it.value}*\"" }.toList().takeIf { it.isNotEmpty() }?.joinToString(" ")

        /** Up to two lines' worth of the text, without Markdown's signs and the line breaks. */
        fun excerptOf(body: String): String? = body.lineSequence().map { it.replace(MARKS, "").trim() }.filter { it.isNotEmpty() }
            .joinToString(" ").replace(SPACE, " ").trim().take(240).ifEmpty { null }

        /** Files whose words can be read here. PDFs where Android can read them ([PdfText]); pages kept as PDFs also get theirs from whoever makes them. */
        fun readable(i: LibraryItem): Boolean = i.kind == LibraryItem.Kind.READ && i.name.substringAfterLast('.', "").lowercase().let { it in TEXT || it in PAGES || (it == "pdf" && PdfText.can()) }

        private val TEXT = setOf("md", "markdown", "txt")
        private val PAGES = setOf("html", "htm")

        /** The words of a text or html file, at most [MOST] of them; null when it can't be read. */
        fun textOf(context: Context, i: LibraryItem): String? = runCatching {
            if (i.name.substringAfterLast('.', "").lowercase() == "pdf") return PdfText.of(context, i.uri, MOST)
            val page = i.name.substringAfterLast('.', "").lowercase() in PAGES
            // A page carries far more markup than words: read more of it, keep only the words.
            val bytes = context.contentResolver.openInputStream(Uri.parse(i.uri))?.use { s -> upTo(s, if (page) MOST * 5 else MOST * 4) } ?: return null
            val raw = String(bytes, Charsets.UTF_8)
            (if (page) wordsOfPage(raw) else raw).take(MOST)
        }.getOrNull()

        /** At most [most] bytes of [s]; InputStream.readNBytes is newer than the phones Siphon runs on. */
        private fun upTo(s: java.io.InputStream, most: Int): ByteArray {
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(64 * 1024)
            while (out.size() < most) {
                val n = s.read(buf, 0, minOf(buf.size, most - out.size()))
                if (n < 0) break
                out.write(buf, 0, n)
            }
            return out.toByteArray()
        }

        private val HIDDEN = Regex("""<(script|style|noscript|template|svg|head)\b.*?</\1\s*>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        private val COMMENT = Regex("""<!--.*?-->""", RegexOption.DOT_MATCHES_ALL)
        private val BREAK = Regex("""<(?:br|/p|/div|/li|/h[1-6]|/tr|/blockquote|/pre)\b[^<>]*>""", RegexOption.IGNORE_CASE)
        private val TAG = Regex("""<[^<>]*>""")
        private val BLANKS = Regex("""[ \t\u00A0]+""")
        private val LINES = Regex("""\n\s*\n+""")

        private val CUE_TIME = Regex("""^\s*(\d+:)?\d+:\d+[.,]\d+\s*-->""")
        private val CUE_TAG = Regex("""<[^<>]*>|\{[^{}]*\}""")

        /**
         * What is said in a film, from its subtitle files: only the lines spoken, without numbers, times, styles and
         * tags. A line said again straight after (as karaoke-like files do) is kept once.
         */
        fun wordsOfSubtitles(raw: String, ending: String): String {
            val lines = if (ending.lowercase() in setOf("ass", "ssa")) raw.lineSequence().filter { it.startsWith("Dialogue:") }.map { it.split(',', limit = 10).getOrElse(9) { "" }.replace("\\N", " ").replace("\\n", " ") }
            else {
                var skip = false
                raw.replace("\uFEFF", "").lineSequence().filter { l ->
                    val t = l.trim()
                    if (t.isEmpty()) { skip = false; return@filter false }
                    if (t == "WEBVTT" || t.startsWith("WEBVTT ") || t.startsWith("NOTE") || t == "STYLE" || t == "REGION") { skip = true; return@filter false }
                    !skip && !CUE_TIME.containsMatchIn(t) && t.toIntOrNull() == null
                }
            }
            var last = ""
            return lines.map { LinkLooks.unescapeHtml(CUE_TAG.replace(it, "")).replace(BLANKS, " ").trim() }.filter { it.isNotEmpty() }
                .filter { l -> (l != last).also { last = l } }.joinToString("\n").take(MOST)
        }

        /** A page's words as someone reads them: no scripts, styles or tags, one paragraph per line. */
        fun wordsOfPage(html: String): String =
            LinkLooks.unescapeHtml(TAG.replace(BREAK.replace(COMMENT.replace(HIDDEN.replace(html, " "), " "), "\n"), " "))
                .replace(BLANKS, " ").lines().joinToString("\n") { it.trim() }.replace(LINES, "\n\n").trim()
    }
}
