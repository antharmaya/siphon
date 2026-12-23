package com.antharmaya.siphon.engine

import android.app.Application
import android.app.Notification
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Add 36 to see the live one of Android 16; that needs Java 21. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class DownloadNotificationsTest {
    private val ctx get() = ApplicationProvider.getApplicationContext<Application>()

    @Test fun progressSaysWhatIsArriving() {
        val n = DownloadNotifications.progress(ctx, "j1", "Night walk", "Downloading, 64%", 64)
        assertEquals("Night walk", n.extras.getString(Notification.EXTRA_TITLE))
        assertEquals("Downloading, 64%", n.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
        assertEquals("Pause", n.actions.single().title.toString())
        DownloadNotifications.progress(ctx, null, "Night walk", "Getting the details", null)
    }

    @Test fun aFailureIsInPlainWords() {
        assertEquals("Saved. Tap to open", DownloadNotifications.doneText(true, null))
        assertEquals(com.antharmaya.siphon.model.FailureReason.plain("HTTP Error 404: Not Found"), DownloadNotifications.doneText(false, "HTTP Error 404: Not Found"))
    }
}
