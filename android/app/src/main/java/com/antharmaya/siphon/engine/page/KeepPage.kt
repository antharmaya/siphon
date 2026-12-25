package com.antharmaya.siphon.engine.page

import android.content.Context
import android.webkit.CookieManager
import com.antharmaya.siphon.R
import com.antharmaya.siphon.engine.MediaStoreSaver
import com.antharmaya.siphon.engine.NetGuard
import com.antharmaya.siphon.engine.PageEye
import com.antharmaya.siphon.model.SavedFileRef
import com.antharmaya.siphon.model.Words
import com.antharmaya.siphon.model.say
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File

/**
 * "Keep this page": a page kept as a person reads it. It is opened out of sight ([PageEye]), its writing found with
 * Readability, and made into a readable copy in the app's own storage, pictures inside. What the person gets in
 * Downloads/Siphon/Pages is that copy printed to a PDF, or as Markdown, or the page as it looked, as one tall picture.
 */
class KeepPage(private val context: Context, private val eye: PageEye, private val http: OkHttpClient, private val guard: NetGuard) {
    /** What a page is kept as. Its number is what a job's format says (see [com.antharmaya.siphon.model.Picks.keep]). */
    enum class As(val n: Int, val ending: String, val type: String) {
        PDF(1, "pdf", "application/pdf"), TEXT(2, "md", "text/markdown"), PICTURE(3, "png", "image/png");

        companion object { fun of(n: Int?): As = entries.firstOrNull { it.n == n } ?: PDF }
    }

    /** [main]: the file that stands for the page in the Library; [copy]: the readable copy, when there is one. */
    class Kept(val files: List<SavedFileRef>, val title: String, val text: String, val copy: File?, val url: String) {
        val main: SavedFileRef get() = files.first()
    }

    sealed class Result {
        class Done(val kept: Kept) : Result()
        /** [why] is said to the person as it is. */
        class Failed(val why: String) : Result()
    }

    private val paper by lazy { Paper(context) }

    /**
     * Keeps the page at [url] as [what]. [signedIn]: kept from Siphon's browser, with what the person signed in to
     * there. [onStage] hears "resolving" while the page opens and "downloading" while it is kept. Never throws.
     */
    fun keep(id: String, url: String, signedIn: Boolean, what: As, onStage: (String) -> Unit, isCancelled: () -> Boolean): Result = try {
        onStage("resolving")
        val drafted = draft(id)
        var drawn: List<File> = emptyList()
        val work = File(context.cacheDir, "keep-$id").apply { deleteRecursively(); mkdirs() }
        val article = drafted ?: eye.study(url, signedIn, isCancelled) { sheet ->
            val a = read(sheet, url, markdown = what == As.TEXT)
            if (what == As.PICTURE) drawn = Tiles.draw(sheet, { File(work, "part$it.png") }, isCancelled)
            a ?: if (drawn.isNotEmpty()) Article(url, "", com.antharmaya.siphon.model.SiphonFormatters.host(url), html = "", text = "") else null
        }
        if (drafted != null && what == As.PICTURE) drawn = eye.study(url, signedIn, isCancelled) { sheet -> Tiles.draw(sheet, { File(work, "part$it.png") }, isCancelled).ifEmpty { null } }.orEmpty()
        when {
            isCancelled() -> Result.Failed(say(R.string.paused))
            article == null || (what == As.PICTURE && drawn.isEmpty()) -> Result.Failed(opened(url))
            else -> {
                onStage("downloading")
                val title = article.title.ifBlank { article.host }
                try { save(id, article.copy(title = title), what, drawn, isCancelled) } finally { work.deleteRecursively() }
            }
        }
    } catch (e: InterruptedException) {
        Thread.currentThread().interrupt()
        Result.Failed(say(R.string.paused))
    } catch (e: Throwable) {
        if (com.antharmaya.siphon.BuildConfig.DEBUG) android.util.Log.i("SiphonPage", "keeping failed", e)
        Result.Failed(say(R.string.err_keep_save))
    }

    /** Why the page gave nothing, in words: the site's own answer when there was one. */
    private fun opened(url: String): String = when (val code = eye.lost(url)) {
        null -> say(R.string.err_keep_open)
        else -> if (code in setOf(404, 410)) say(R.string.err_page_lost) else say(R.string.err_keep_open)
    }

    private fun save(id: String, a: Article, what: As, drawn: List<File>, isCancelled: () -> Boolean): Result {
        if (what == As.PICTURE) {
            val files = drawn.mapIndexed { i, f ->
                val name = Readable.fileName(if (drawn.size == 1) a.title else "${a.title} ${i + 1}", As.PICTURE.ending)
                MediaStoreSaver.saveFileToDownloads(context, f, name, As.PICTURE.type, FOLDER)
            }
            return Result.Done(Kept(files, a.title, a.text, null, a.url))
        }
        val copy = writeCopy(id, a, isCancelled)
        val out = File(context.cacheDir, "keep-$id.${what.ending}")
        try {
            when (what) {
                As.TEXT -> {
                    val body = a.markdown.ifBlank { markdownOf(copy.readText()).orEmpty() }.ifBlank { a.text }
                    out.writeText(Readable.markdown(a, body))
                }
                else -> if (paper.with(copy.readText(), isCancelled = isCancelled) { sheet -> paper.print(sheet, out, a.title).takeIf { it } } != true) return Result.Failed(say(R.string.err_keep_save))
            }
            val saved = MediaStoreSaver.saveFileToDownloads(context, out, Readable.fileName(a.title, what.ending), what.type, FOLDER)
            return Result.Done(Kept(listOf(saved), a.title, a.text, copy, a.url))
        } finally {
            out.delete()
        }
    }

    /** The readable copy in the app's own storage, its pictures inside it. */
    private fun writeCopy(id: String, a: Article, isCancelled: () -> Boolean): File {
        val signed = CookieManager.getInstance()
        val html = Readable.inline(a.html, { u, limit -> fetch(u, limit, a.url, signed) }, isCancelled)
        val f = File(pages(context), "$id.html")
        f.writeText(Readable.copy(a.copy(html = html), System.currentTimeMillis(), Words.locale))
        return f
    }

    /** One picture for the copy, through the same requests as every download: patient with the site, never inward. */
    private fun fetch(u: String, limit: Long, page: String, cookies: CookieManager?): Readable.Got? {
        if (guard.inward(u, page)) return null
        val ask = Request.Builder().url(u).header("Referer", page)
        runCatching { cookies?.getCookie(u) }.getOrNull()?.takeIf { it.isNotBlank() }?.let { ask.header("Cookie", it) }
        return http.newCall(ask.build()).execute().use { r ->
            val type = r.header("Content-Type")?.substringBefore(';')?.trim()?.lowercase()
            if (!r.isSuccessful || type?.startsWith("image/") != true) return null
            if (r.body.contentLength() > limit) return null
            val src = r.body.source()
            src.request(limit + 1)
            if (src.buffer.size > limit) return null
            Readable.Got(type, src.buffer.readByteArray())
        }
    }

    /** Readability (and Turndown for Markdown) inside the page as it stands. */
    private fun read(sheet: Sheet, url: String, markdown: Boolean): Article? {
        val began = System.currentTimeMillis()
        val said = sheet.ask(script(context, markdown), 25)
        return Article.of(said, url).also { if (it == null && com.antharmaya.siphon.BuildConfig.DEBUG) android.util.Log.i("SiphonPage", "read in ${System.currentTimeMillis() - began} ms, ${said?.length}: ${said?.take(600)}") }
    }

    /**
     * A copy kept again as [what], from the reader: its pictures are already inside it. A picture of the copy is what
     * the reader shows, drawn whole. Never throws. Not for the main thread.
     */
    fun again(copyFile: File, what: As, isCancelled: () -> Boolean = { false }): Result = try {
        val html = copyFile.readText()
        val title = Readable.titleOf(html).orEmpty().ifBlank { copyFile.nameWithoutExtension }
        val url = Readable.sourceOf(html).orEmpty()
        val out = File(context.cacheDir, "again-${System.nanoTime()}")
        try {
            when (what) {
                As.PDF -> {
                    val f = File(out, "page.pdf").also { out.mkdirs() }
                    if (paper.with(html, isCancelled = isCancelled) { paper.print(it, f, title).takeIf { ok -> ok } } != true) Result.Failed(say(R.string.err_keep_save))
                    else Result.Done(Kept(listOf(MediaStoreSaver.saveFileToDownloads(context, f, Readable.fileName(title, "pdf"), As.PDF.type, FOLDER)), title, "", copyFile, url))
                }
                As.TEXT -> {
                    val body = markdownOf(html) ?: return Result.Failed(say(R.string.err_keep_save))
                    val f = File(out, "page.md").also { out.mkdirs() }
                    f.writeText("# $title\n\n" + (if (url.isNotBlank()) "<$url>\n\n" else "") + body.trim() + "\n")
                    Result.Done(Kept(listOf(MediaStoreSaver.saveFileToDownloads(context, f, Readable.fileName(title, "md"), As.TEXT.type, FOLDER)), title, "", copyFile, url))
                }
                As.PICTURE -> {
                    out.mkdirs()
                    val parts = paper.with(Readable.looked(html, dark = false), isCancelled = isCancelled) { s -> Tiles.draw(s, { File(out, "part$it.png") }, isCancelled).ifEmpty { null } }.orEmpty()
                    if (parts.isEmpty()) Result.Failed(say(R.string.err_keep_save))
                    else Result.Done(Kept(parts.mapIndexed { i, f -> MediaStoreSaver.saveFileToDownloads(context, f, Readable.fileName(if (parts.size == 1) title else "$title ${i + 1}", "png"), As.PICTURE.type, FOLDER) }, title, "", copyFile, url))
                }
            }
        } finally {
            out.deleteRecursively()
        }
    } catch (_: Throwable) {
        Result.Failed(say(R.string.err_keep_save))
    }

    /** The copy's writing as Markdown, its pictures by their own addresses. */
    private fun markdownOf(copy: String): String? = paper.with(copy) { sheet -> sheet.ask(turndown(context), 20)?.takeIf { it.isNotBlank() } }

    /** What the browser read of a page when the person tapped "Keep this page" there, if it read it. Used once. */
    private fun draft(id: String): Article? {
        val f = File(drafts(context), "$id.json")
        if (!f.exists()) return null
        return try { Article.fromDraft(Json.parseToJsonElement(f.readText()).jsonObject) } catch (_: Exception) { null } finally { f.delete() }
    }

    companion object {
        const val FOLDER = "Pages"

        fun pages(context: Context): File = File(context.filesDir, "pages").apply { mkdirs() }
        fun drafts(context: Context): File = File(pages(context), "drafts").apply { mkdirs() }

        private fun asset(context: Context, name: String) = context.assets.open("page/$name").bufferedReader().use { it.readText() }

        /** Everything keep.js needs, in one function that leaves nothing on the page; it answers with JSON text. */
        fun script(context: Context, markdown: Boolean): String {
            val parts = listOf("readability.js") + (if (markdown) listOf("turndown.js", "turndown-gfm.js") else emptyList()) + "keep.js"
            return "(function(){" + parts.joinToString("\n;\n") { asset(context, it) } + "\n;try{return siphonKeep({markdown:$markdown})}catch(e){return JSON.stringify({error:String(e&&e.stack||e).slice(0,600)})}})()"
        }

        /** Turndown over a readable copy's writing, each picture by the address it came from rather than its bytes. */
        fun turndown(context: Context): String = "(function(){" + asset(context, "turndown.js") + "\n;\n" + asset(context, "turndown-gfm.js") +
            "\n;var c=document.querySelector('.content')||document.body;c=c.cloneNode(true);" +
            "c.querySelectorAll('img[data-from]').forEach(function(i){i.setAttribute('src',i.getAttribute('data-from'))});" +
            "var t=new TurndownService({headingStyle:'atx',codeBlockStyle:'fenced',bulletListMarker:'-',emDelimiter:'*'});t.use(turndownPluginGfm.gfm);return t.turndown(c.innerHTML)})()"

        /** Keeps what the browser read, for the job that keeps it. */
        fun writeDraft(context: Context, id: String, a: Article) = runCatching { File(drafts(context), "$id.json").writeText(Readable.draft(a)) }.isSuccess
    }
}
