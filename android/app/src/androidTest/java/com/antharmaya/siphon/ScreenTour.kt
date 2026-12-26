package com.antharmaya.siphon

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.util.Log
import androidx.activity.compose.setContent
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleCallback
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File

/**
 * A walk through the screens on a real phone, a picture of each step in the app's files, under "tour".
 * It runs inside the app, so it needs no taps from outside and shows over the lock screen. Nothing here
 * fails for a missing screen: the pictures tell what was there. Run: scripts/phone_tour.sh.
 */
class ScreenTour {
    @get:Rule val rule = createEmptyComposeRule()
    private val app: Context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val out by lazy { File(app.getExternalFilesDir(null), "tour").apply { mkdirs() } }
    private val wake = ActivityLifecycleCallback { a: Activity, stage: Stage -> if (stage == Stage.PRE_ON_CREATE) { a.setShowWhenLocked(true); a.setTurnScreenOn(true) } }

    // The screen comes on for the walk and goes off after it, as it would after a touch.
    @Suppress("DEPRECATION")
    private val lit by lazy { (app.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager).newWakeLock(android.os.PowerManager.SCREEN_BRIGHT_WAKE_LOCK or android.os.PowerManager.ACQUIRE_CAUSES_WAKEUP, "siphon:tour") }

    @Before fun up() { lit.acquire(5 * 60_000L); ActivityLifecycleMonitorRegistry.getInstance().addLifecycleCallback(wake) }
    @After fun down() { ActivityLifecycleMonitorRegistry.getInstance().removeLifecycleCallback(wake); if (lit.isHeld) lit.release() }

    private fun shot(name: String) {
        Thread.sleep(700)
        rule.waitForIdle()
        val whole = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        val b: Bitmap = whole ?: rule.onRoot(useUnmergedTree = true).captureToImage().asAndroidBitmap()
        File(out, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        Log.i(TAG, "shot $name")
    }

    private fun tap(m: SemanticsMatcher, what: String): Boolean = runCatching {
        rule.waitUntil(15_000) { rule.onAllNodes(m, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        rule.onAllNodes(m, useUnmergedTree = true)[0].performClick(); true
    }.getOrElse { Log.w(TAG, "no $what: ${it.message}"); false }

    private fun waitFor(m: SemanticsMatcher, ms: Long) = runCatching { rule.waitUntil(ms) { rule.onAllNodes(m, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }; true }.getOrDefault(false)

    @Test fun library() {
        ActivityScenario.launch(MainActivity::class.java).use {
            Thread.sleep(4000)
            shot("01-home")
            tap(hasText(app.getString(R.string.library)), "library")
            shot("02-library")
            if (tap(hasText(app.getString(R.string.reading)), "reading")) shot("03-reading")
            val wanted = InstrumentationRegistry.getArguments().getString("open")?.split('|').orEmpty()
            wanted.forEachIndexed { n, title ->
                if (!tap(hasText(title, substring = true), title)) return@forEachIndexed
                Thread.sleep(6000) // the page and the bar above it are both in by then
                shot("04-open-$n")
                if (tap(hasContentDescription(app.getString(R.string.text_size)), "size")) { Thread.sleep(3000); shot("05-size-$n") } // the page takes a moment to set its words again
                tap(hasContentDescription(app.getString(R.string.back)), "back")
                Thread.sleep(800)
                shot("06-back-$n")
            }
        }
    }

    /**
     * Gone from the web, on a real phone: asks the kept things the way the app does and logs each answer, asks the extra
     * addresses given ("address|ytdlp,address|keep"), then shows one thing marked, its note, and a Details that asks.
     */
    @Test fun gone() {
        val extra = InstrumentationRegistry.getArguments().getString("gone") ?: return
        val repo = (app.applicationContext as SiphonApp).repository
        // A freshly started app reads its downloads from the phone first: the library fills a moment later.
        var items = emptyList<com.antharmaya.siphon.data.LibraryItem>()
        repeat(15) { if (items.isEmpty()) { items = kotlinx.coroutines.runBlocking { repo.library() }.filter { com.antharmaya.siphon.engine.Gone.way(it) != null }; if (items.isEmpty()) Thread.sleep(1000) } }
        Log.i(TAG, "gone: ${items.size} kept things can be asked")
        if (items.isEmpty()) kotlinx.coroutines.runBlocking { repo.library() }.take(8).forEach { Log.i(TAG, "gone: in the library: ${it.kind} way=${it.way} url=${it.url?.take(50)} ${it.name.take(40)}") }
        fun ask(url: String, way: com.antharmaya.siphon.engine.Gone.Way, what: String) {
            val t = System.currentTimeMillis()
            val a = runCatching { repo.localDownloader.stillThere(url, way) }.getOrElse { Log.i(TAG, "gone: threw $it"); null }
            Log.i(TAG, "gone: $a in ${System.currentTimeMillis() - t} ms, $way, $what")
        }
        items.take(10).forEach { ask(it.url!!, com.antharmaya.siphon.engine.Gone.way(it)!!, "${it.way} ${it.title.take(40)}") }
        extra.split(',').filter { '|' in it }.forEach { e -> val (u, w) = e.split('|', limit = 2); ask(u, if (w == "ytdlp") com.antharmaya.siphon.engine.Gone.Way.VIDEO else com.antharmaya.siphon.engine.Gone.Way.PLAIN, "extra $u") }
        val marked = items.firstOrNull { it.kind == com.antharmaya.siphon.data.LibraryItem.Kind.VIDEO } ?: items.firstOrNull() ?: return
        repo.gone.note(marked.url!!, com.antharmaya.siphon.engine.Gone.Answer.GONE)
        ActivityScenario.launch(MainActivity::class.java).use {
            Thread.sleep(4000)
            tap(hasText(app.getString(R.string.library)), "library")
            Thread.sleep(2500)
            shot("30-library-gone")
            if (tap(hasText(app.getString(R.string.gone_title)), "shelf")) { Thread.sleep(3500); shot("31-viewer-gone"); tap(hasContentDescription(app.getString(R.string.back)), "back"); Thread.sleep(1500) }
            val other = items.firstOrNull { it.url != marked.url && it.kind != com.antharmaya.siphon.data.LibraryItem.Kind.READ }
            if (other != null && tap(hasContentDescription(other.title, substring = true), "other")) {
                Thread.sleep(3500)
                if (tap(hasText(app.getString(R.string.details)), "details")) { Thread.sleep(1000); shot("32-details") }
                if (tap(hasText(app.getString(R.string.gone_ask)), "ask")) { Thread.sleep(800); shot("33-asking"); Thread.sleep(25_000); shot("34-asked") }
            }
        }
        repo.gone.note(marked.url!!, com.antharmaya.siphon.engine.Gone.Answer.THERE) // the test phone's library as it was
    }

    @Test fun sheet() {
        val link = InstrumentationRegistry.getArguments().getString("link") ?: return
        // The sheet, not the setting that skips it.
        app.getSharedPreferences("siphon_prefs", Context.MODE_PRIVATE).edit().putBoolean("share_straight", false).commit()
        val send = Intent(Intent.ACTION_SEND).setClass(app, GetActivity::class.java).setType("text/plain").putExtra(Intent.EXTRA_TEXT, link)
        // Started as a share starts it, in a task of its own: nothing of the test's own lies under the sheet.
        app.startActivity(send.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        Thread.sleep(1500)
        shot("10-sheet-looking")
        waitFor(hasText(app.getString(R.string.keep_page)), 40_000)
        shot("11-sheet")
        if (tap(hasContentDescription(app.getString(R.string.more_choices)), "more")) shot("12-sheet-more")
    }

    /** With "shared links start at once" on: the share goes straight to its download, and the sheet never asks. */
    @Test fun straight() {
        val link = InstrumentationRegistry.getArguments().getString("straight") ?: return
        val prefs = app.getSharedPreferences("siphon_prefs", Context.MODE_PRIVATE)
        prefs.edit().putBoolean("share_straight", true).commit()
        try {
            app.startActivity(Intent(Intent.ACTION_SEND).setClass(app, GetActivity::class.java).setType("text/plain").putExtra(Intent.EXTRA_TEXT, link).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            Thread.sleep(90_000) // its download runs on in the app; the job's log says how it went
        } finally { prefs.edit().putBoolean("share_straight", false).commit() }
    }

    /** A file another app shares as "anything", the way some apps do: one sheet, and "Keep it" puts it in Downloads/Siphon. */
    @Test fun file() {
        val clip = InstrumentationRegistry.getArguments().getString("file") ?: return
        app.getSharedPreferences("siphon_prefs", Context.MODE_PRIVATE).edit().putBoolean("share_straight", false).commit()
        val f = File(app.cacheDir, clip).also { File(app.getExternalFilesDir(null), clip).copyTo(it, true) }
        val u = androidx.core.content.FileProvider.getUriForFile(app, app.packageName + ".fileprovider", f)
        app.startActivity(Intent(Intent.ACTION_SEND).setClass(app, GetActivity::class.java).setType("*/*").putExtra(Intent.EXTRA_STREAM, u).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION))
        waitFor(hasText(app.getString(R.string.keep_it)), 15_000)
        shot("20-file-sheet")
        if (tap(hasText(app.getString(R.string.keep_it)), "keep")) { Thread.sleep(3000); shot("21-file-kept") }
        val kept = app.contentResolver.query(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, arrayOf(android.provider.MediaStore.MediaColumns._ID, android.provider.MediaStore.MediaColumns.RELATIVE_PATH, android.provider.MediaStore.MediaColumns.SIZE),
            "${android.provider.MediaStore.MediaColumns.DISPLAY_NAME} = ?", arrayOf(clip), null)?.use { c -> buildList { while (c.moveToNext()) add("${c.getString(1)} ${c.getLong(2)}") } }
        Log.i(TAG, "kept: $kept")
        // What the walk kept, it takes away again.
        app.contentResolver.delete(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, "${android.provider.MediaStore.MediaColumns.DISPLAY_NAME} = ?", arrayOf(clip))
        f.delete()
    }

    /** The folder below on a real phone, with real files in it: the wall, picking, the bin, and a video playing. */
    @Test fun folder() {
        val clip = InstrumentationRegistry.getArguments().getString("folder") ?: return
        val B = com.antharmaya.siphon.data.Below
        val src = File(app.getExternalFilesDir(null), clip)
        val made = (1..3).map { n -> File(app.cacheDir, "tour-clip-$n.mp4").also { src.copyTo(it, true) } } +
            (1..4).map { n -> File(app.cacheDir, "tour-picture-$n.jpg").also { f ->
                val b = Bitmap.createBitmap(if (n % 2 == 0) 900 else 600, if (n % 2 == 0) 600 else 900, Bitmap.Config.ARGB_8888)
                b.eraseColor(listOf(0xFF2E6F95, 0xFFD9A441, 0xFF6A994E, 0xFFBC4749)[n - 1].toInt())
                f.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 90, it) }
            } }
        val names = made.map { it.name }.toSet()
        try {
            made.forEach { B.keepShared(app, android.net.Uri.fromFile(it)) }
            B.setAlbum(app, B.load(app).filter { it.name.startsWith("tour-picture-1") || it.name.startsWith("tour-clip-1") }, "Trips")
            val scenario = ActivityScenario.launch(androidx.activity.ComponentActivity::class.java)
            fun show(name: String, content: @androidx.compose.runtime.Composable () -> Unit) {
                scenario.onActivity { a -> a.setShowWhenLocked(true); a.setTurnScreenOn(true); (a as androidx.activity.ComponentActivity).setContent { com.antharmaya.siphon.ui.theme.SiphonTheme(com.antharmaya.siphon.ui.theme.Look()) { content() } } }
                Thread.sleep(1500); shot(name)
            }
            val inside = B.load(app).filter { it.name in names }
            show("30-folder") { com.antharmaya.siphon.ui.app.BelowScreen(inside, emptyList(), 3, {}, {}, {}, { _, _ -> }, { _, _, _ -> }, {}, {}, {}) }
            show("31-folder-picked") { com.antharmaya.siphon.ui.app.BelowScreen(inside, emptyList(), 3, {}, {}, {}, { _, _ -> }, { _, _, _ -> }, {}, {}, {}, pickedAtFirst = inside.take(2).map { it.uri }.toSet()) }
            B.delete(app, inside.filter { it.name.startsWith("tour-picture-4") || it.name.startsWith("tour-clip-3") })
            val left = B.load(app).filter { it.name in names }; val bin = B.binned(app).filter { it.name in names }
            show("32-folder-bin") { com.antharmaya.siphon.ui.app.BelowScreen(left, bin, 3, {}, {}, {}, { _, _ -> }, { _, _, _ -> }, {}, {}, {}, binAtFirst = true) }
            val film = left.first { it.name.endsWith(".mp4") }
            show("33-folder-viewer") { com.antharmaya.siphon.ui.app.ViewerScreen(listOf(film), 0, {}, {}, {}, {}, alone = true) }
            Log.i(TAG, "folder: ${left.size} in, ${bin.size} in the bin, shared link ${B.shareable(app, film)}")
            scenario.close()
        } finally {
            B.forget(app, B.binned(app).filter { it.name in names })
            B.delete(app, B.load(app).filter { it.name in names }); B.forget(app, B.binned(app).filter { it.name in names })
            made.forEach { it.delete() }
        }
    }

    private companion object { const val TAG = "SiphonTour" }
}
