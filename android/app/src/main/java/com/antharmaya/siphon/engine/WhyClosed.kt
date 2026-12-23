package com.antharmaya.siphon.engine

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import com.antharmaya.siphon.BuildConfig
import kotlinx.coroutines.CoroutineExceptionHandler
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.time.Instant

/**
 * Why Siphon closed when nobody closed it. It is written down on the phone and stays there; the person can send it on,
 * and nothing in it says what they were getting: links and file names are taken out.
 */
class WhyClosed(private val context: Context) {
    /** [at]: when, epoch ms. [open]: the person was looking at it, so they saw it go. */
    data class Report(val at: Long, val open: Boolean, val text: String)

    private val file = File(context.noBackupFilesDir, "closed.txt")
    private var besides: String? = null
    private val smaller = File(context.noBackupFilesDir, "went-wrong.txt")

    /** From here on an error nobody caught is written down before Android closes the app. */
    fun listen(/** Not the app itself, so its end isn't the app's. */ aside: Boolean = false) {
        val before = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching { (if (aside) smaller else file).writeText("${System.currentTimeMillis()}\n${t.name}\n${trace(e)}") }
            before?.uncaughtException(t, e)
        }
    }

    /** Work in the background that goes wrong loses that work, not the app. */
    val catcher = CoroutineExceptionHandler { _, e -> runCatching { smaller.writeText("${Instant.now()}\n${trace(e)}") } }

    /** What ended the last run, when it was neither the person nor an update. [since]: the newest one already told. */
    fun last(since: Long): Report? {
        val wrote = runCatching { file.takeIf { it.isFile }?.readText() }.getOrNull()
        val wroteAt = wrote?.substringBefore('\n')?.toLongOrNull() ?: 0
        val info = if (Build.VERSION.SDK_INT >= 30) runCatching { exit() }.getOrNull() else null
        val at = maxOf(info?.first ?: 0, wroteAt)
        if (at <= since) return null
        val said = listOfNotNull(
            "Siphon ${BuildConfig.VERSION_NAME}, Android ${Build.VERSION.RELEASE} (${Build.VERSION.SDK_INT}), ${Build.MANUFACTURER} ${Build.MODEL}, ${Build.DISPLAY}",
            "Closed at ${Instant.ofEpochMilli(at)}",
            info?.third,
            besides,
            wrote?.substringAfter('\n')?.takeIf { at - wroteAt < 60_000 },
            runCatching { smaller.takeIf { it.isFile }?.readText() }.getOrNull()?.let { "Before that: $it" },
        )
        return Report(at, info?.second ?: true, plain(said.joinToString("\n\n")).take(MOST))
    }

    /** When, whether it was in front, and Android's own words for it. */
    private fun exit(): Triple<Long, Boolean, String>? {
        if (Build.VERSION.SDK_INT < 30) return null
        val x = context.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(context.packageName, 0, 12)
            .also { all -> besides = all.firstOrNull { it.processName.endsWith(":torrents") && it.reason in 2..6 }?.let { "Its torrent part, at ${Instant.ofEpochMilli(it.timestamp)}: ${NAMES[it.reason]}, status ${it.status}, ${it.description.orEmpty()}" } }
            .firstOrNull { it.processName == context.packageName } ?: return null
        val front = x.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
        if (!ownFault(x.reason, front, x.description.orEmpty())) return null
        val trace = if (x.reason == ApplicationExitInfo.REASON_ANR) runCatching { x.traceInputStream?.use { s -> s.bufferedReader().readText() } }.getOrNull()?.let(::mainThread) else null
        return Triple(x.timestamp, front, listOfNotNull("Android says: ${NAMES[x.reason] ?: "reason ${x.reason}"}, status ${x.status}, importance ${x.importance}, ${x.description.orEmpty()}, ${x.pss / 1024} MB own, ${x.rss / 1024} MB in all", trace).joinToString("\n"))
    }

    companion object {
        private const val MOST = 12_000
        private val NAMES = mapOf(1 to "it ended itself", 2 to "stopped by a signal", 3 to "too little memory", 4 to "crash", 5 to "crash in native code", 6 to "didn't answer", 7 to "didn't start", 9 to "used too much", 13 to "other")

        /** Not the person, an update or a change of permission. Out of sight, Android clearing up is ordinary; in front of someone it isn't. */
        fun ownFault(reason: Int, front: Boolean, description: String): Boolean = when (reason) {
            4, 5, 6, 7, 9 -> true
            2, 3, 1 -> front
            13 -> front || "MemoryLimiter" in description
            else -> false
        }

        /** Took the app with it: such a download isn't simply started again for ever. */
        fun fell(reason: Int, front: Boolean): Boolean = reason in 4..6 || reason in 2..3 && front

        private fun trace(e: Throwable) = StringWriter().also { e.printStackTrace(PrintWriter(it)) }.toString()

        /** Of everything a phone writes when an app doesn't answer, what the screen's own thread was doing. */
        private fun mainThread(all: String) = all.substringAfter("\"main\"", "").lineSequence().take(45).joinToString("\n").ifBlank { all.take(2_000) }

        /** Without what the person was getting. */
        fun plain(s: String): String = s.replace(Regex("""(https?|magnet|content|file):[^\s"')]+"""), "(a link)").replace(Regex("""/(storage|sdcard|data/user|data/data)/[^\s:"')]+"""), "(a file)")
    }
}
