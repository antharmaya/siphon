package com.antharmaya.siphon.model

import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import com.antharmaya.siphon.R
import java.util.Locale
import java.util.ServiceLoader

/**
 * Everything Siphon says, in the person's language. The sentences live in res/values*, whole, never glued from pieces:
 * other languages put things in another order. Engines have no screen to ask, so this works anywhere in the app.
 */
object Words {
    fun interface Source { fun find(id: Int, many: Int?): String }

    /** The languages Siphon speaks, each named by itself. The same list as res/xml/locales_config (made by the build). */
    val LANGUAGES = listOf(
        "en" to "English", "hi" to "हिन्दी", "te" to "తెలుగు", "ta" to "தமிழ்", "bn" to "বাংলা", "mr" to "मराठी", "ur" to "اردو",
        "id" to "Bahasa Indonesia", "vi" to "Tiếng Việt", "th" to "ไทย", "ar" to "العربية", "fa" to "فارسی", "tr" to "Türkçe", "es" to "Español",
        "pt" to "Português", "fr" to "Français", "de" to "Deutsch", "ru" to "Русский", "sw" to "Kiswahili", "ja" to "日本語", "zh" to "简体中文",
    )

    // Before a process says which phone it is on, only tests ask: they bring their own.
    @Volatile private var source: Source = Source { id, many -> ServiceLoader.load(Source::class.java).first().also { use(it) }.find(id, many) }

    fun use(s: Source) { source = s }

    /** Said first by every process of the app. The app's own resources follow the phone when its language changes. */
    fun use(app: Context) {
        val c = wrap(app)
        source = Source { id, many -> if (many == null) c.resources.getString(id) else c.resources.getQuantityString(id, many) }
    }

    internal fun find(id: Int, many: Int?) = source.find(id, many)

    /** The language being spoken, which isn't the phone's when Siphon doesn't know that one. */
    val locale: Locale get() = Locale.forLanguageTag(say(R.string.language_tag))

    // Android 13 and newer keep each app's language themselves. Before that Siphon does.
    private fun kept(c: Context) = c.getSharedPreferences("words", Context.MODE_PRIVATE)

    /** The language picked for Siphon, empty when it follows the phone. */
    fun picked(c: Context): String = if (Build.VERSION.SDK_INT >= 33) c.getSystemService(LocaleManager::class.java).applicationLocales.let { if (it.isEmpty) "" else it[0].toLanguageTag().substringBefore('-') }
    else kept(c).getString("tag", "").orEmpty()

    /** Counts the languages picked here. A screen that reads it is drawn again in the new one, without starting over. */
    var times by mutableIntStateOf(0)
        private set

    /** Read from right to left. */
    val fromRight: Boolean get() = locale.language in setOf("ar", "fa", "ur")

    fun pick(c: Context, tag: String) {
        if (Build.VERSION.SDK_INT >= 33) { c.getSystemService(LocaleManager::class.java).applicationLocales = if (tag.isEmpty()) LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(tag); return }
        kept(c).edit().putString("tag", tag).apply()
        use(c.applicationContext)
        times++
    }

    /** A screen's own context in the picked language: its words and which side it starts from. */
    fun wrap(c: Context): Context {
        val tag = if (Build.VERSION.SDK_INT >= 33) "" else kept(c).getString("tag", "").orEmpty()
        return if (tag.isEmpty()) c else c.createConfigurationContext(Configuration().apply { setLocale(Locale.forLanguageTag(tag)) })
    }
}

/** A sentence in the person's language. Numbers keep the digits every phone shows. */
fun say(@StringRes id: Int, vararg with: Any?): String = Words.find(id, null).let { if (with.isEmpty()) it else fill(it, with) }

/** A site or file name inside an Arabic or Urdu sentence keeps its own order, so its dots and the sentence's stay where they belong. */
private fun fill(sentence: String, with: Array<out Any?>): String {
    val fromRight = sentence.any { it.code in 0x0590..0x08FF }
    return String.format(Locale.ROOT, sentence, *(if (fromRight) with.map { a -> if (a is String) foreign(a) else a }.toTypedArray() else with))
}

/** The same for a sentence that changes with how many there are; [shown] is how the number is written. */
fun sayMany(@PluralsRes id: Int, many: Int, shown: Any = many, vararg with: Any?): String = fill(Words.find(id, many), arrayOf(shown, *with))

/** Only what reads the other way is held together; Arabic inside Arabic needs nothing. */
private fun foreign(s: String) = if (s.any { it in 'A'..'Z' || it in 'a'..'z' } && s.none { it.code in 0x0590..0x08FF }) "\u2068$s\u2069" else s

/** "3 MB, 1.2 MB/s, 5 min left", with the comma this language uses. Facts side by side, not a sentence. */
fun List<String>.row(): String {
    val comma = say(R.string.list_comma)
    val fromRight = comma == "،"
    return joinToString(if (comma == "、" || comma == "，") comma else "$comma ") { if (fromRight && size > 1) foreign(it) else it }
}

/** "a, b and c". */
fun sayAll(of: List<String>): String = if (of.size < 2) of.firstOrNull().orEmpty() else say(R.string.a_and_b, of.dropLast(1).row(), of.last())

/** "One video", "6 pictures", "30+ files". [alone]: it stands by itself, so one of it is written out. */
fun sayThings(noun: String, n: Int, more: Boolean = false, alone: Boolean = true): String {
    if (n == 1 && !more && alone) return say(when (noun) { "videos" -> R.string.one_video; "pictures" -> R.string.one_picture; "files" -> R.string.one_file; "tracks" -> R.string.one_track; else -> R.string.one_piece })
    return sayMany(when (noun) { "videos" -> R.plurals.n_videos; "pictures" -> R.plurals.n_pictures; "files" -> R.plurals.n_files; "tracks" -> R.plurals.n_tracks; else -> R.plurals.n_pieces }, n, if (more) "$n+" else "$n")
}

/** The first sentence of several, in any script. */
fun firstSentence(text: String): String = text.split(Regex("""(?<=[.!?؟۔])\s|(?<=[。।！？])"""), 2)[0].trim().trimEnd('.', '。', '।', '۔')
