package com.antharmaya.siphon.ui

import android.app.Application
import android.content.res.Configuration
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.core.app.ApplicationProvider
import com.antharmaya.siphon.EnglishWords
import com.antharmaya.siphon.data.SiphonUiState
import com.antharmaya.siphon.model.LinkLook
import com.antharmaya.siphon.model.Words
import com.antharmaya.siphon.ui.app.GroupScreen
import com.antharmaya.siphon.ui.app.PairScreen
import com.antharmaya.siphon.ui.app.SettingsPart
import com.antharmaya.siphon.ui.app.SettingsScreen
import com.antharmaya.siphon.ui.theme.LocalFrozenTime
import com.antharmaya.siphon.ui.theme.Look
import com.antharmaya.siphon.ui.theme.Motion
import com.antharmaya.siphon.ui.theme.SiphonTheme
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.Locale

/**
 * Every main screen in every language Siphon speaks, on a narrow phone. Words that don't fit are listed in
 * build/screens/words/cut.txt with the screen they are on, and every screen is drawn there to be looked at.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w360dp-h780dp-xhdpi")
class LanguagesTest {
    @get:Rule val rule = createComposeRule()
    private val made = ScreenshotTest()
    private val app get() = ApplicationProvider.getApplicationContext<Application>()

    @After fun english() = Words.use(EnglishWords())

    private val screens = listOf("home", "empty", "job", "failed", "saved", "group", "look", "doubted", "list", "connections", "pair", "library", "folders", "no-folders", "folder", "below", "below-pick", "below-bin") + SettingsPart.entries.map { "set-${it.name.lowercase()}" }

    private val onPhone get() = List(26) { n ->
        val film = n % 3 == 0
        val folder = listOf("Camera", "WhatsApp Video", "Screenshots", "Download", "Family trip to the hills")[n % 5]
        com.antharmaya.siphon.data.LibraryItem("content://x/p$n", "p$n.${if (film) "mp4" else "jpg"}", if (film) "video/mp4" else "image/jpeg", 9_000_000, System.currentTimeMillis() - n * 30_000_000L, "p$n", durationMs = if (film) 60_000L * (n + 1) else null, folder = folder, folderId = folder, shape = listOf(9f / 16, 3f / 4, 16f / 9, 4f / 3, 9f / 20, 1f, 3f / 4)[n % 7])
    }

    @Composable
    private fun Screen(name: String) = when (name) {
        "home" -> made.home(listOf(made.arriving, made.locked, made.arriving.copy(key = "w", id = "w", status = "pending", stage = "wifi", progress = null)) + made.saved)
        "empty" -> made.home(emptyList())
        "job" -> made.job(made.arriving)
        "failed" -> made.job(made.locked)
        "saved" -> made.job(made.saved[0].copy(savedFiles = listOf(com.antharmaya.siphon.model.SavedFileRef("a.mp4", "content://a", "", "video/mp4", 1))))
        "group" -> GroupScreen(com.antharmaya.siphon.model.HomeItem.Many("g", "Open movie talks", made.group), {}, {}, {}, {}, {}, {})
        "look" -> made.look(LinkLook.Single("The open movies exhibition", 280.0, "Youtube"))
        "doubted" -> made.look(LinkLook.Doubted)
        "list" -> made.look(made.list)
        "connections" -> made.links(SiphonUiState())
        "pair" -> PairScreen(made.prefs, {}, { _, _ -> Result.failure(Exception()) }, { _, _ -> Result.failure(Exception()) }, {})
        "library" -> com.antharmaya.siphon.ui.app.LibraryScreen(made.items, made.prefs, androidx.compose.foundation.lazy.grid.rememberLazyGridState(), {}, {}) { _, _ -> }
        "folders" -> com.antharmaya.siphon.ui.app.LibraryScreen(made.items, made.prefs, androidx.compose.foundation.lazy.grid.rememberLazyGridState(), {}, {}, phone = com.antharmaya.siphon.ui.app.PhoneSide(true, {}) { q, cols -> com.antharmaya.siphon.ui.app.PhoneFolders(onPhone, com.antharmaya.siphon.data.PhoneGallery.May.SOME, q, cols, {}) {} }) { _, _ -> }
        "no-folders" -> com.antharmaya.siphon.ui.app.LibraryScreen(made.items, made.prefs, androidx.compose.foundation.lazy.grid.rememberLazyGridState(), {}, {}, phone = com.antharmaya.siphon.ui.app.PhoneSide(true, {}) { q, cols -> com.antharmaya.siphon.ui.app.PhoneFolders(emptyList(), com.antharmaya.siphon.data.PhoneGallery.May.NONE, q, cols, {}) {} }) { _, _ -> }
        "folder" -> com.antharmaya.siphon.ui.app.AlbumScreen(com.antharmaya.siphon.data.PhoneGallery.albums(onPhone)[2], made.prefs, {}, { _, _ -> }) { _, _ -> }
        "below", "below-pick", "below-bin" -> {
            val inside = onPhone.take(9).mapIndexed { n, i -> i.copy(uri = "file:///below/p$n", folder = listOf("Trips", null, "Family", null)[n % 4]) }
            val bin = onPhone.drop(9).take(3).mapIndexed { n, i -> i.copy(uri = "file:///below-bin/p$n", folder = null) }
            com.antharmaya.siphon.ui.app.BelowScreen(inside, bin, 3, {}, {}, {}, { _, _ -> }, { _, _, _ -> }, {}, {}, {},
                pickedAtFirst = when (name) { "below-pick" -> inside.take(2).map { it.uri }.toSet(); "below-bin" -> setOf(bin[0].uri); else -> emptySet() }, binAtFirst = name == "below-bin")
        }
        else -> SettingsScreen(Look(motion = Motion.STILL), {}, made.prefs, listOf(made.arriving, made.saved[0]), "yt-dlp 2026.12.12", false, {}, {}, {}, {}, {}, SettingsPart.entries.first { name == "set-${it.name.lowercase()}" })
    }

    private fun SemanticsNode.all(): List<SemanticsNode> = listOf(this) + children.flatMap { it.all() }

    @Test fun nothingIsCutOff() {
        var tag by mutableStateOf("en")
        var shown by mutableStateOf(0)
        rule.setContent {
            key(tag, shown) {
                CompositionLocalProvider(LocalFrozenTime provides .9f, LocalLayoutDirection provides if (tag in setOf("ar", "ur", "fa")) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                    SiphonTheme(Look(motion = Motion.STILL)) { Box(Modifier.fillMaxSize()) { Screen(screens[shown]) } }
                }
            }
        }
        val only = System.getenv("SIPHON_TONGUES")?.split(",")
        val cut = mutableListOf<String>()
        Words.LANGUAGES.map { it.first }.filter { only == null || it in only }.forEach { l ->
            val c = app.createConfigurationContext(Configuration(app.resources.configuration).apply { setLocale(Locale.forLanguageTag(l)) })
            screens.indices.forEach { i ->
                rule.runOnIdle { Words.use(c); tag = l; shown = i }
                rule.waitForIdle()
                rule.onNode(isRoot()).captureRoboImage("build/screens/words/$l-${screens[i]}.png")
                rule.onNode(isRoot(), useUnmergedTree = true).fetchSemanticsNode().all().forEach { n ->
                    val laid = mutableListOf<TextLayoutResult>()
                    n.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(laid)
                    laid.firstOrNull()?.let { t -> if (t.multiParagraph.didExceedMaxLines || (0 until t.lineCount).any { t.isLineEllipsized(it) || t.getLineRight(it) - t.getLineLeft(it) > t.size.width + 3 }) cut += "$l\t${screens[i]}\t${t.layoutInput.text}" }
                }
            }
        }
        File("build/screens/words/cut.txt").writeText(cut.distinct().joinToString("\n") + "\n")
        // The English screens are the measure: what is cut there is a long title, made to be cut.
        val known = cut.filter { it.startsWith("en\t") }.map { it.substringAfterLast('\t') }.toSet()
        val bad = cut.distinct().filter { it.substringAfterLast('\t') !in known }
        assertTrue("cut off:\n" + bad.joinToString("\n"), bad.isEmpty())
    }
}
