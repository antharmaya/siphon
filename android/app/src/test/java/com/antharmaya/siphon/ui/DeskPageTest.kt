package com.antharmaya.siphon.ui

import android.app.Application
import com.antharmaya.siphon.ui.app.DeskPage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class DeskPageTest {
    @Test fun theSameBrowserOnAComputer() = assertEquals(
        "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/143.0.0.0 Safari/537.36",
        com.antharmaya.siphon.engine.Self.computer("Mozilla/5.0 (Linux; Android 14; Pixel 6 Build/UQ1A; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/143.0.0.0 Mobile Safari/537.36"),
    )

    @Test fun aSiteIsRememberedWhicheverDoorItCameThrough() {
        listOf("https://www.files.example/s/1", "http://m.files.example", "https://files.example/x?y").forEach { assertEquals("files.example", DeskPage.site(it)) }
        assertNull(DeskPage.site("about:blank")); assertNull(DeskPage.site(null))
    }

    @Test fun whatLeadsIntoAnApp() {
        listOf("intent://open/#Intent;scheme=files;end", "files://share/1", "market://details?id=x", "https://play.google.com/store/apps/details?id=x", "https://apps.apple.com/app/id1").forEach { assertEquals(it, true, DeskPage.leavesForApp(it)) }
        listOf("https://files.example/app", "magnet:?xt=1", "blob:https://a/1", "mailto:a@b.example", "tel:1", "https://play.google.com/books").forEach { assertEquals(it, false, DeskPage.leavesForApp(it)) }
    }
}
