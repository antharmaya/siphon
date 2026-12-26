package com.antharmaya.siphon.engine

import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log

/**
 * On Android 9 to 12 a media button can arrive from a sender with no package name: a headset or car unit on some
 * phones, or Android's own shell. The media library then throws before any of Siphon's code is reached, on the main
 * thread, and the app closes (androidx/media issues 3214 and 3563, still open, seen on Android 11 Redmi and OPPO phones).
 *
 * That one error, and only that one, is dropped here: the button press is lost, the app stays. Every other error still
 * reaches the main thread's end as before and closes the app, with its report written.
 */
object NoSenderKey {
    private const val SAID = "packageName should be nonempty"

    fun guard() {
        // Not in the unit tests' Android, whose main thread is turned by hand and would never come back from here.
        if (Build.VERSION.SDK_INT !in 28..32 || Build.FINGERPRINT == "robolectric") return
        Handler(Looper.getMainLooper()).post {
            while (true) {
                try {
                    Looper.loop()
                    return@post // the main thread is ending
                } catch (e: IllegalArgumentException) {
                    if (!isIt(e)) throw e
                    Log.w("Siphon", "a media button with no sender, dropped")
                }
            }
        }
    }

    /** The library's own error about an empty sender, thrown from inside its media session. */
    internal fun isIt(e: Throwable): Boolean = e is IllegalArgumentException && e.message == SAID &&
        e.stackTrace.any { it.className.startsWith("androidx.media3.session") }
}
