package com.antharmaya.siphon.engine

import android.content.Context
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream

/**
 * Starts Siphon's engines: Python as python.org publishes it for Android, yt-dlp, FFmpeg and QuickJS,
 * each a program of its own. One place unpacks them, runs them, stops them and brings newer ones.
 *
 * Android only runs programs that came with the app, so those sit among its libraries (lib*.so);
 * what they read (Python's own library, yt-dlp) is unpacked beside the app's files.
 */
class Runner(private val context: Context, private val http: OkHttpClient) {
    /** How a program ended. [stopped]: we ended it, on purpose. */
    class Ran(val code: Int, val out: String, val err: String, val stopped: Boolean)

    private val bin get() = context.applicationInfo.nativeLibraryDir
    private val home = File(context.noBackupFilesDir, "engines")
    private val running = ConcurrentHashMap<String, Process>()
    private val python get() = File(home, "python-$PYTHON")
    private val certificates get() = File(home, "certificates.pem")

    /** The part of the engine the desktop has too was put in place since the app started. */
    private var shared = false

    /** Where the engines keep what is worth remembering between links. */
    val cache = File(context.cacheDir, "engines")

    /** Everything unpacked and in place. The first call after an install or an update does the work. */
    @Synchronized
    fun ready(): File {
        if (!File(python, READY).isFile) {
            home.listFiles { f -> f.name.startsWith("python-") }?.forEach { it.deleteRecursively() }
            unpack(context.assets.open("$ASSETS/python.zip"), python)
            File(python, READY).writeText(PYTHON)
            // What an older Siphon unpacked for the library it used then.
            File(context.noBackupFilesDir, "youtubedl-android").deleteRecursively()
        }
        if (!certificates.isFile) context.assets.open("$ASSETS/certificates.pem").use { i -> certificates.outputStream().use { i.copyTo(it) } }
        if (!shared) { File(home, "own").apply { mkdirs() }.resolve("siphon_measure.py").let { f -> context.assets.open("$ASSETS/siphon_measure.py").use { i -> f.outputStream().use { i.copyTo(it) } } }; shared = true }
        return newest("yt-dlp") ?: installYtDlp(context.assets.open("$ASSETS/yt-dlp").use { it.readBytes() })
    }

    fun ytDlpVersion(): String = newest("yt-dlp")?.name?.removePrefix("yt-dlp-").orEmpty()

    private fun newest(name: String) = home.listFiles { f -> f.name.startsWith("$name-") && File(f, READY).isFile }?.maxByOrNull { it.name }

    /** yt-dlp comes as one zip. Unpacked, Python keeps its compiled form and starts it in half the time. */
    private fun installYtDlp(zip: ByteArray, after: String = ""): File {
        val fresh = File(home, "new-yt-dlp")
        unpack(zip.inputStream(), fresh)
        val version = runCatching { File(fresh, "yt_dlp/version.py").readText() }.getOrNull()?.let { VERSION.find(it) }?.groupValues?.get(1)
            ?: run { fresh.deleteRecursively(); throw UpdateRefused("That isn't yt-dlp") }
        // An old release is signed as well as a new one, and may have faults that were mended since.
        if (Signed.older(version, after)) { fresh.deleteRecursively(); throw UpdateRefused("The new yt-dlp is older than the one here") }
        val dir = File(home, "yt-dlp-$version").apply { deleteRecursively() }
        if (!fresh.renameTo(dir)) throw IOException("Couldn't put yt-dlp in place")
        // It has to start here, on this phone, before it takes over.
        val said = run(listOf(File(dir, "__main__.py").path, "--version"), listOf(dir), "check-yt-dlp", 60)
        if (said.code != 0) { dir.deleteRecursively(); throw UpdateRefused("The new yt-dlp doesn't start: ${said.err.take(200)}") }
        File(dir, READY).writeText(version)
        home.listFiles { f -> f.name.startsWith("yt-dlp-") && f != dir }?.forEach { it.deleteRecursively() }
        return dir
    }

    /** Fetches the newest yt-dlp nightly and makes sure its authors made it (see [Signed]). Null when this is it. */
    @Synchronized
    fun updateYtDlp(): String? {
        val now = ytDlpVersion()
        val want = Signed.checksum(bytes("$NIGHTLY/SHA2-256SUMS"), bytes("$NIGHTLY/SHA2-256SUMS.sig"), "yt-dlp")
        val mark = File(home, "yt-dlp.sha256")
        if (mark.isFile && mark.readText() == want && now.isNotEmpty()) return null
        val zip = bytes("$NIGHTLY/yt-dlp")
        val got = MessageDigest.getInstance("SHA-256").digest(zip).joinToString("") { "%02x".format(it) }
        if (got != want) throw UpdateRefused("The new yt-dlp isn't the file that was published")
        val dir = installYtDlp(zip, now)
        mark.writeText(want)
        return dir.name.removePrefix("yt-dlp-").takeIf { it != now }
    }

    private fun bytes(url: String) = http.newCall(Request.Builder().url(url).build()).execute().use { r -> if (!r.isSuccessful) throw IOException("HTTP ${r.code}") else r.body.bytes() }

    /** yt-dlp with [args]; [onLine] hears each line as it comes. Throws what yt-dlp said when it fails. */
    fun ytDlp(args: List<String>, id: String, onLine: ((String) -> Unit)? = null): Ran {
        val dir = ready()
        val own = listOf("-c", START, "--js-runtimes", "quickjs:$bin/libqjs.so", "--ffmpeg-location", tools().path, "--cache-dir", File(cache, "yt-dlp").path)
        val r = run(own + args, listOf(dir, File(home, "own")), id, null, onLine)
        if (r.stopped) throw InterruptedException("Stopped")
        if (r.code != 0) throw IOException(r.err.ifBlank { r.out.takeLast(2_000) }.ifBlank { "yt-dlp ended with ${r.code}" })
        return r
    }

    /** yt-dlp looks for programs named ffmpeg and ffprobe: links by those names to the ones in the app. */
    private fun tools(): File = File(home, "tools").apply {
        mkdirs()
        listOf("ffmpeg", "ffprobe").forEach { n ->
            val link = File(this, n).toPath()
            val target = File(bin, "lib$n.so").toPath()
            // Android moves the app's libraries on every update.
            if (runCatching { java.nio.file.Files.readSymbolicLink(link) }.getOrNull() != target) {
                java.nio.file.Files.deleteIfExists(link)
                java.nio.file.Files.createSymbolicLink(link, target)
            }
        }
    }

    /** Runs Python with [args], [path] first among the places it imports from. */
    fun run(args: List<String>, path: List<File>, id: String, seconds: Long? = null, onLine: ((String) -> Unit)? = null): Ran =
        start("libsiphonpy.so", args, id, seconds, onLine) {
            put("PYTHONHOME", python.path)
            put("PYTHONPATH", path.joinToString(":"))
            put("PYTHONUNBUFFERED", "1")
            put("PYTHONUTF8", "1")
            put("SSL_CERT_FILE", certificates.path)
            put("HOME", cache.path)
            put("PATH", "${tools().path}:${System.getenv("PATH")}")
        }

    /** Runs FFmpeg with [args]. Throws what it said when it fails. */
    fun ffmpeg(args: List<String>, id: String) {
        val r = start("libffmpeg.so", args, id)
        if (r.stopped) throw InterruptedException("Stopped")
        if (r.code != 0) throw IOException(r.err.trim().takeLast(400).ifBlank { "FFmpeg ended with ${r.code}" })
    }

    private fun start(program: String, args: List<String>, id: String, seconds: Long? = null, onLine: ((String) -> Unit)? = null, own: MutableMap<String, String>.() -> Unit = {}): Ran {
        cache.mkdirs()
        val p = ProcessBuilder(listOf("$bin/$program") + args).apply {
            environment().apply {
                put("LD_LIBRARY_PATH", bin)
                put("TMPDIR", context.cacheDir.path)
                own()
            }
        }.start()
        running[id] = p
        p.outputStream.close()
        val err = StringBuilder()
        val out = StringBuilder()
        val errors = reader("$id-err", p.errorStream) { l -> if (!l.startsWith("WARNING: linker") && err.length < 40_000) err.appendLine(l); onLine?.invoke(l) }
        val lines = reader("$id-out", p.inputStream) { l -> if (onLine != null) onLine(l) else out.appendLine(l) }
        try {
            if (seconds == null) p.waitFor() else if (!p.waitFor(seconds, TimeUnit.SECONDS)) p.destroy()
        } catch (e: InterruptedException) {
            stop(p)
            throw e
        } finally {
            lines.join(5_000)
            errors.join(5_000)
        }
        val stopped = running.remove(id) == null
        return Ran(runCatching { p.waitFor() }.getOrDefault(1), out.toString(), err.toString(), stopped)
    }

    private fun reader(name: String, from: java.io.InputStream, each: (String) -> Unit) =
        Thread({ runCatching { from.bufferedReader().forEachLine(each) } }, name).apply { isDaemon = true; start() }

    /** Ends the program running as [id], and what it started. What it had fetched stays. */
    fun cancel(id: String) { running.remove(id)?.let(::stop) }

    private fun stop(p: Process) {
        // Asked nicely first: Python then ends its own FFmpeg.
        p.destroy()
        Thread { if (!runCatching { p.waitFor(3, TimeUnit.SECONDS) }.getOrDefault(false)) p.destroyForcibly() }.apply { isDaemon = true; start() }
    }

    companion object {
        /** The Python this build carries; a new one unpacks itself. */
        private const val PYTHON = "3.14.11"
        private const val ASSETS = "engines"
        const val READY = ".ready"

        /**
         * Told to stop, yt-dlp ends the FFmpeg it started too, instead of leaving it running. And YouTube's player is
         * taken apart once and kept: on a phone that is most of the wait, and one player serves for days.
         */
        private const val START = "import signal,sys\ndef stop(*a): raise KeyboardInterrupt\nsignal.signal(signal.SIGTERM,stop)\nimport yt_dlp\ntry:\n from yt_dlp.extractor.youtube.jsc._builtin.ejs import EJSBaseJCP\n EJSBaseJCP._ENABLE_PREPROCESSED_PLAYER_CACHE=True\nexcept Exception: pass\ntry:\n import siphon_measure\n siphon_measure.install()\nexcept Exception: pass\nyt_dlp.main(sys.argv[1:])"
        private const val NIGHTLY = "https://github.com/yt-dlp/yt-dlp-nightly-builds/releases/latest/download"
        private val VERSION = Regex("""__version__\s*=\s*'([^']+)'""")

        /**
         * Unpacks into [into], refusing names that would land outside it. A program's first line before the zip is
         * skipped. [keep]: add to what is already there.
         */
        fun unpack(from: java.io.InputStream, into: File, keep: Boolean = false) {
            if (!keep) into.deleteRecursively()
            into.mkdirs()
            val root = into.canonicalPath + File.separator
            val bytes = from.use { it.readBytes() }
            val start = (0 until minOf(bytes.size - 3, 512)).firstOrNull { bytes[it] == 'P'.code.toByte() && bytes[it + 1] == 'K'.code.toByte() && bytes[it + 2] == 3.toByte() && bytes[it + 3] == 4.toByte() } ?: throw IOException("Not a zip")
            ZipInputStream(bytes.inputStream(start, bytes.size - start)).use { zip ->
                generateSequence { zip.nextEntry }.forEach { e ->
                    val f = File(into, e.name)
                    if (!(f.canonicalPath + if (e.isDirectory) File.separator else "").startsWith(root)) throw IOException("Bad path in ${e.name}")
                    if (e.isDirectory) f.mkdirs() else { f.parentFile?.mkdirs(); f.outputStream().use { zip.copyTo(it) } }
                }
            }
        }
    }
}
