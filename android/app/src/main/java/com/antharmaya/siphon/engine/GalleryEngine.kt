package com.antharmaya.siphon.engine

import android.content.Context
import com.antharmaya.siphon.model.FailureReason
import com.antharmaya.siphon.model.LinkLook
import com.antharmaya.siphon.model.LinkLooks
import com.antharmaya.siphon.model.Picks
import com.antharmaya.siphon.model.Piece
import com.antharmaya.siphon.model.SiphonFormatters
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream

/**
 * The picture engine: gallery-dl, run as its own program with the Python that yt-dlp already uses.
 * It knows the sites yt-dlp doesn't (posts, galleries, artists' pages) and gives every piece of a
 * post at full size. The version in the app is a starting point; [update] fetches newer ones.
 */
class GalleryEngine(private val context: Context, private val http: OkHttpClient) {
    /** What a link holds, as far as this engine can tell. */
    sealed class Found {
        data class Pieces(val post: LinkLook.Post) : Found()
        data object Locked : Found()
        data object Nothing : Found()
    }

    private val home = File(context.noBackupFilesDir, "picture-engine")
    private val running = ConcurrentHashMap<String, Process>()

    /** The unpacked engine, newest first. Unpacks the one in the app on first use. */
    @Synchronized
    private fun site(): File {
        val wheels = context.assets.list(ASSETS).orEmpty().toList()
        val own = wheels.firstOrNull { it.startsWith("gallery_dl-") }?.let(::versionOf) ?: throw IOException("The picture engine isn't in this build")
        val have = home.listFiles()?.filter { File(it, READY).isFile }?.maxByOrNull { order(it.name) }
        if (have != null && order(have.name) >= order(own)) return have
        val dir = File(home, own).apply { deleteRecursively(); mkdirs() }
        wheels.forEach { w -> context.assets.open("$ASSETS/$w").use { unpack(ZipInputStream(it), dir) } }
        File(dir, READY).writeText(own)
        home.listFiles()?.filter { it != dir }?.forEach { it.deleteRecursively() }
        return dir
    }

    fun version(): String = runCatching { site().name }.getOrDefault("")

    /**
     * Fetches the newest gallery-dl from PyPI, checked against the hash PyPI gives for it, and keeps it
     * only if it starts. The parts it stands on stay as they came with the app.
     */
    fun update(): String? = runCatching {
        val now = site()
        val info = http.newCall(Request.Builder().url("https://pypi.org/pypi/gallery-dl/json").build()).execute().use { r -> if (!r.isSuccessful) return null else JSON.parseToJsonElement(r.body.string()).jsonObject }
        val new = (info["info"] as? JsonObject)?.str("version") ?: return null
        if (order(new) <= order(now.name)) return null
        val file = (info["urls"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.firstOrNull { it.str("filename")?.endsWith("-py3-none-any.whl") == true } ?: return null
        val url = file.str("url")?.takeIf { it.startsWith("https://files.pythonhosted.org/") } ?: return null
        val bytes = http.newCall(Request.Builder().url(url).build()).execute().use { it.body.bytes() }
        val sha = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        if (sha != (file["digests"] as? JsonObject)?.str("sha256")) return null
        val dir = File(home, new).apply { deleteRecursively() }
        now.copyRecursively(dir)
        File(dir, READY).delete()
        File(dir, "gallery_dl").deleteRecursively()
        unpack(ZipInputStream(bytes.inputStream()), dir)
        if (run(dir, listOf("--version"), "update-gallery", 40).code != 0) { dir.deleteRecursively(); return null }
        File(dir, READY).writeText(new)
        new
    }.getOrNull()

    /** The first [cap] pieces of a link, without downloading them. */
    fun probe(url: String, headers: Map<String, String>, id: String, cap: Int): Found = runCatching {
        var at = url
        repeat(2) {
            val r = withCookies(at, headers) { c -> run(site(), c + listOf("-j", "--range", "1-${cap + 1}") + at, id, 45) }
            val all = parse(r.out)
            if (all.pieces.isNotEmpty()) return Found.Pieces(all.post(cap))
            if (FailureReason.needsSignIn(all.error ?: r.err.lineSequence().lastOrNull { "[error]" in it })) return Found.Locked
            // An artist's front page answers with the pages it's made of: look into the first.
            at = all.next?.takeIf { it != at } ?: return Found.Nothing
        }
        Found.Nothing
    }.getOrDefault(Found.Nothing)

    /**
     * Downloads the pieces [format] singles out into [into]. Pieces already there are kept, so a paused
     * job carries on. [onPiece] hears how many are here so far.
     */
    fun download(url: String, headers: Map<String, String>, format: String?, into: File, id: String, onPiece: (Int) -> Unit, onLog: (String) -> Unit) {
        var here = 0
        val picks = Picks.chosen(format)?.let { listOf("--range", it.joinToString(",")) }.orEmpty()
        val r = withCookies(url, headers) { c ->
            run(site(), c + picks + listOf("-D", into.absolutePath, "--no-mtime", "-R", "3", url), id, null) { line ->
                if (line.startsWith("/") || line.startsWith("# /")) onPiece(++here)
                if (line.isNotBlank()) onLog(line.replace(into.absolutePath + "/", ""))
            }
        }
        if (r.stopped) throw InterruptedException("Paused or cancelled")
        if (into.listFiles().orEmpty().none { it.isFile && !it.name.endsWith(".part") }) {
            throw IOException(r.err.lineSequence().lastOrNull { "[error]" in it }?.substringAfter("[error]")?.trim() ?: "gallery-dl wrote no files")
        }
    }

    fun cancel(id: String) { running.remove(id)?.destroy() }

    private class Ran(val code: Int, val out: String, val err: String, val stopped: Boolean)

    private fun run(site: File, args: List<String>, id: String, seconds: Long?, onLine: ((String) -> Unit)? = null): Ran {
        val bin = context.applicationInfo.nativeLibraryDir
        val base = File(context.noBackupFilesDir, "youtubedl-android")
        val usr = File(base, "packages/python/usr")
        val p = ProcessBuilder(listOf("$bin/libpython.so", "-m", "gallery_dl", "--config-ignore", "--no-input", "-o", "downloader.ytdl.cmdline-args=--ffmpeg-location $bin/libffmpeg.so") + args).apply {
            environment().apply {
                put("LD_LIBRARY_PATH", "$usr/lib:${File(base, "packages/ffmpeg/usr/lib")}")
                put("PYTHONHOME", usr.path)
                // yt-dlp's own file can be imported from: the two engines share it for a post's videos.
                put("PYTHONPATH", "$site:${File(base, "yt-dlp/yt-dlp")}")
                put("SSL_CERT_FILE", "$usr/etc/tls/cert.pem")
                put("HOME", home.path)
                put("TMPDIR", context.cacheDir.path)
                put("PYTHONUNBUFFERED", "1")
            }
        }.start()
        running[id] = p
        val err = StringBuilder()
        val errors = Thread { runCatching { p.errorStream.bufferedReader().forEachLine { l -> if (err.length < 20_000) err.appendLine(l); onLine?.invoke(l) } } }.apply { start() }
        val out = StringBuilder()
        val lines = Thread { runCatching { p.inputStream.bufferedReader().forEachLine { l -> if (onLine != null) onLine(l) else out.appendLine(l) } } }.apply { start() }
        try {
            if (seconds == null) p.waitFor() else if (!p.waitFor(seconds, TimeUnit.SECONDS)) p.destroy()
        } catch (e: InterruptedException) {
            p.destroy()
            throw e
        } finally {
            lines.join(2_000); errors.join(2_000)
        }
        val stopped = running.remove(id) == null
        return Ran(runCatching { p.exitValue() }.getOrDefault(1), out.toString(), err.toString(), stopped)
    }

    /** Hands over a sign-in as the cookie file gallery-dl reads, for as long as the call takes. */
    private fun <T> withCookies(url: String, headers: Map<String, String>, block: (List<String>) -> T): T {
        val cookie = headers.entries.firstOrNull { it.key.equals("Cookie", true) }?.value ?: return block(emptyList())
        val f = File.createTempFile("signin", ".txt", context.cacheDir)
        return try {
            f.writeText(cookieFile(SiphonFormatters.host(url), cookie))
            block(listOf("--cookies", f.path))
        } finally {
            f.delete()
        }
    }

    private fun unpack(zip: ZipInputStream, into: File) {
        val root = into.canonicalPath + File.separator
        generateSequence { zip.nextEntry }.forEach { e ->
            val f = File(into, e.name)
            if (!f.canonicalPath.startsWith(root)) throw IOException("Bad path in ${e.name}")
            if (e.isDirectory) f.mkdirs() else { f.parentFile?.mkdirs(); f.outputStream().use { zip.copyTo(it) } }
        }
    }

    /** gallery-dl's answer, read: its pieces, who made them, or where else to look. */
    class Answer(val pieces: List<Piece>, val title: String?, val author: String?, val next: String?, val error: String?) {
        fun post(cap: Int) = LinkLook.Post(title, pieces.take(cap), author = author, engine = Picks.GALLERY, truncated = pieces.size > cap)
    }

    companion object {
        private const val ASSETS = "picture-engine"
        private const val READY = ".ready"
        private val JSON = Json { ignoreUnknownKeys = true; isLenient = true }
        private val MOVING = setOf("mp4", "webm", "mkv", "mov", "m4v", "m3u8")
        private val ACCOUNT = listOf("username", "artist", "user", "author", "uploader", "owner", "blogger", "creator", "photographer")
        private val NAMED = listOf("nick", "name", "username", "full_name", "screen_name", "fullname")

        internal fun versionOf(wheel: String) = wheel.split('-').getOrElse(1) { "0" }

        /** "1.32.22" as one number, so versions compare as versions. */
        internal fun order(v: String): Long = v.split('.').map { it.takeWhile(Char::isDigit).toLongOrNull() ?: 0 }.let { p -> (0..2).fold(0L) { a, i -> a * 100_000 + (p.getOrNull(i) ?: 0) } }

        internal fun cookieFile(host: String, header: String): String = "# Netscape HTTP Cookie File\n" + header.split(';').mapNotNull { c ->
            val (k, v) = c.trim().split('=', limit = 2).takeIf { it.size == 2 && it[0].isNotBlank() } ?: return@mapNotNull null
            listOf(".$host", "TRUE", "/", "TRUE", "0", k, v).joinToString("\t")
        }.joinToString("\n") + "\n"

        /** Reads `gallery-dl -j`: a list of [3, address, details], [6, another page, …] and [-1, error]. */
        internal fun parse(out: String): Answer {
            val rows = runCatching { JSON.parseToJsonElement(out.trim()) as? JsonArray }.getOrNull().orEmpty().mapNotNull { it as? JsonArray }
            fun kind(r: JsonArray) = (r.getOrNull(0) as? JsonPrimitive)?.intOrNull
            val files = rows.filter { kind(it) == 3 }
            val pieces = files.mapNotNull { r ->
                val url = (r.getOrNull(1) as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
                val d = r.getOrNull(2) as? JsonObject
                val moving = url.startsWith("ytdl:") || d?.str("extension")?.lowercase() in MOVING
                val small = listOf("preview", "thumbnail", "thumb", "thumbnail_url", "preview_url").firstNotNullOfOrNull { d?.str(it)?.takeIf { u -> u.startsWith("http") } }
                Piece(url, small ?: url.takeIf { !moving && it.startsWith("http") }, moving)
            }
            val d = files.firstOrNull()?.getOrNull(2) as? JsonObject
            val title = listOf("title", "content", "description", "caption", "gallery").firstNotNullOfOrNull { k ->
                d?.str(k)?.let { LinkLooks.unescapeHtml(it).replace(Regex("<[^>]*>"), " ").replace(Regex("https?://\\S+"), "") }?.lineSequence()?.map { it.trim() }?.firstOrNull { it.length > 1 }
            }?.let { if (it.length > 90) it.take(88).trimEnd() + "\u2026" else it }
            val author = ACCOUNT.firstNotNullOfOrNull { k -> d?.get(k)?.let(::person) }
            val next = rows.firstOrNull { kind(it) == 6 }?.let { (it.getOrNull(1) as? JsonPrimitive)?.contentOrNull }
            val error = rows.firstOrNull { kind(it) == -1 }?.getOrNull(1)?.let { e -> (e as? JsonObject)?.let { "${it.str("error")}: ${it.str("message")}" } ?: e.toString() }
            return Answer(pieces, title, author, next, error)
        }

        private fun person(e: JsonElement): String? = when (e) {
            is JsonObject -> NAMED.firstNotNullOfOrNull { e.str(it) }
            is JsonPrimitive -> e.contentOrNull?.takeIf { e.isString && it.isNotBlank() }
            else -> null
        }

        private fun JsonObject.str(k: String): String? = (this[k] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.takeIf { it.isNotBlank() }
    }
}
