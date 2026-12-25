package com.antharmaya.siphon

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.util.Log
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

    private companion object { const val TAG = "SiphonTour" }
}
