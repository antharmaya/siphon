package com.antharmaya.siphon.engine

import android.content.Context
import com.antharmaya.siphon.data.LibraryItem
import com.antharmaya.siphon.model.FailureReason
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import java.io.File

/**
 * Whether something kept is still where it came from on the web.
 *
 * Asked only when the person asks: one thing from its details, or everything by pulling the library down. Nothing looks
 * by itself. "Gone" is said only when the place answers so plainly, twice; anything unclear (a refusal, a robot check,
 * a slow or missing network, a page that sends everyone to its front page) is "can't tell", and nothing is marked.
 */
object Gone {
    enum class Answer { THERE, GONE, UNSURE }

    /** How it is asked: the video engine for what it found, one plain request for a page or a file, or not at all. */
    enum class Way { VIDEO, PLAIN }

    fun way(item: LibraryItem): Way? {
        val url = item.url?.takeIf { it.startsWith("http://") || it.startsWith("https://") } ?: return null
        if (url.isBlank()) return null
        return when (item.way) {
            // Its download was cleared from the history: a plain request can still tell a page that's gone.
            null -> Way.PLAIN
            "torrent", "songs" -> null // a search or a swarm, not one place that can lose it
            "ytdlp", "x" -> Way.VIDEO
            else -> Way.PLAIN
        }
    }

    /** What the video engine's answer says. Its own words for a removed post are the same ones a failed download is read by. */
    fun fromVideo(ok: Boolean, said: String?): Answer = when {
        ok -> Answer.THERE
        FailureReason.isGone(said) -> Answer.GONE
        else -> Answer.UNSURE
    }

    /** What a plain request says. 404 and 410 are a place saying it hasn't got it; a deep link sent to the front page is not sure. */
    fun fromPlain(code: Int, asked: HttpUrl, landed: HttpUrl): Answer = when {
        code == 404 || code == 410 -> Answer.GONE
        code in 200..299 && toFrontPage(asked, landed) -> Answer.UNSURE
        code in 200..299 -> Answer.THERE
        else -> Answer.UNSURE
    }

    private fun toFrontPage(asked: HttpUrl, landed: HttpUrl) =
        asked.encodedPath.trim('/').isNotEmpty() && landed.encodedPath.trim('/').isEmpty() && landed.query == null

    /** Gone only when it says so twice, a moment apart: one bad answer from a busy place is not enough. */
    suspend fun twice(pause: Long = 3_000, ask: suspend () -> Answer): Answer {
        val first = ask()
        if (first != Answer.GONE) return first
        delay(pause)
        return if (ask() == Answer.GONE) Answer.GONE else Answer.UNSURE
    }

    /** What was last found about one address. [noticed]: when it was first found gone; 0 while it is there. */
    @Serializable
    data class Mark(val gone: Boolean, val noticed: Long = 0, val looked: Long = 0)

    /** A new answer on top of what was known. Can't tell changes nothing but the time it was asked. */
    fun after(old: Mark?, answer: Answer, now: Long): Mark? = when (answer) {
        Answer.GONE -> Mark(true, old?.noticed?.takeIf { old.gone && it > 0 } ?: now, now)
        Answer.THERE -> Mark(false, 0, now)
        Answer.UNSURE -> old?.copy(looked = now)
    }
}

/** The marks, kept on the phone, and the looking the person asked for. */
class GoneWatch(context: Context, private val scope: CoroutineScope, private val ask: (String, Gone.Way) -> Gone.Answer) {
    private val file = File(context.filesDir, "gone.json")
    private val json = Json { ignoreUnknownKeys = true }
    private val _marks = MutableStateFlow(read())
    val marks: StateFlow<Map<String, Gone.Mark>> = _marks

    /** Addresses being asked about now, and the last answer each gave in this run of the app. */
    private val _looking = MutableStateFlow<Set<String>>(emptySet())
    val looking: StateFlow<Set<String>> = _looking
    private val _said = MutableStateFlow<Map<String, Gone.Answer>>(emptyMap())
    val said: StateFlow<Map<String, Gone.Answer>> = _said

    /** The whole library being looked at again: how many of how many. Null when it isn't. */
    private val _round = MutableStateFlow<Pair<Int, Int>?>(null)
    val round: StateFlow<Pair<Int, Int>?> = _round

    private val one = Mutex()

    fun isGone(item: LibraryItem): Boolean = item.url?.let { _marks.value[it]?.gone } == true

    /** Asks about one thing. */
    fun look(item: LibraryItem) {
        val url = item.url ?: return
        val way = Gone.way(item) ?: return
        if (url in _looking.value) return
        scope.launch { one.withLock { lookNow(url, way) } }
    }

    /** Asks about everything kept from a link, one after another; what was asked in the last hour is left alone. */
    fun lookAll(items: List<LibraryItem>, now: Long = System.currentTimeMillis()) {
        if (_round.value != null) return
        val asks = items.mapNotNull { i -> Gone.way(i)?.let { i.url!! to it } }.distinctBy { it.first }
            .filter { (url, _) -> now - (_marks.value[url]?.looked ?: 0) > HOUR }
        if (asks.isEmpty()) { _round.value = 0 to 0; scope.launch { delay(1_500); _round.value = null }; return }
        _round.value = 0 to asks.size
        scope.launch {
            try {
                one.withLock { asks.forEachIndexed { n, (url, way) -> lookNow(url, way); _round.value = n + 1 to asks.size } }
                delay(2_500)
            } finally { _round.value = null }
        }
    }

    /** Writes an answer as if it had been asked: for the walk through the screens on a test phone. */
    internal fun note(url: String, answer: Gone.Answer) {
        val now = System.currentTimeMillis()
        _marks.update { m -> Gone.after(m[url], answer, now)?.let { m + (url to it) } ?: m }
        write()
    }

    private suspend fun lookNow(url: String, way: Gone.Way) {
        _looking.update { it + url }
        try {
            val answer = Gone.twice { runCatching { ask(url, way) }.getOrDefault(Gone.Answer.UNSURE) }
            val now = System.currentTimeMillis()
            _marks.update { m -> Gone.after(m[url], answer, now)?.let { m + (url to it) } ?: m }
            _said.update { it + (url to answer) }
            write()
        } finally { _looking.update { it - url } }
    }

    private fun read(): Map<String, Gone.Mark> = runCatching { json.decodeFromString<Map<String, Gone.Mark>>(file.readText()) }.getOrDefault(emptyMap())

    private fun write() = runCatching {
        val tmp = File(file.path + ".new")
        tmp.writeText(json.encodeToString(_marks.value))
        tmp.renameTo(file)
    }

    private companion object { const val HOUR = 60 * 60 * 1000L }
}
