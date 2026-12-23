package com.antharmaya.siphon.model

import com.antharmaya.siphon.R
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** When a file inside a download comes: before the others, in its turn, or not at all. */
@kotlinx.serialization.Serializable
enum class Turn { FIRST, YES, NO }

/** Someone or something it comes from. [has]: how much of the whole they hold. */
@kotlinx.serialization.Serializable
data class Giver(val name: String, val says: String, val has: Float? = null, val down: Long = 0, val up: Long = 0)

/** One file inside. [index] is how the engine knows it. */
@kotlinx.serialization.Serializable
data class InnerFile(
    val index: Int, val name: String, val size: Long, val here: Float, val turn: Turn,
    /** Where it lies in the folder it arrives in; empty when it can't be read before it is whole. */
    val path: String = "",
    /** Its first and last parts are here: it starts at once. */
    val ready: Boolean = false,
)

/**
 * What is going on inside a download, whatever kind it is: which parts are here, whom they come from, what they make
 * up. Every engine fills in what it knows, and one screen shows it.
 */
@kotlinx.serialization.Serializable
data class Inside(
    /** The whole, cut into equal parts from start to end: how much of each is here, 0 to 1. */
    val map: List<Float> = emptyList(),
    /** How many have each part, 0 (nobody) to 1 (plenty). Null where that means nothing. */
    val common: List<Float>? = null,
    /** Parts arriving at this moment. */
    val now: Set<Int> = emptySet(),
    val says: String = "",
    val givers: List<Giver> = emptyList(),
    val giversSay: String = "",
    /** Where it asks for more people: name, and whether it answered (null: not yet). */
    val lists: List<Pair<String, Boolean?>> = emptyList(),
    val files: List<InnerFile> = emptyList(),
    /** Every number, by its plain name. */
    val numbers: List<Pair<String, String>> = emptyList(),
    /** Bytes a second over the last minute, oldest first. */
    val rates: List<Long> = emptyList(),
    /** What can be steered here; null: nothing. */
    val held: Held? = null,
)

/** How the reins stand. Zero is no limit. */
@kotlinx.serialization.Serializable
data class Held(val inOrder: Boolean = false, val downKb: Int = 0, val upKb: Int = 0)

/** What a person can do to a download while it runs. */
interface Reins {
    fun inOrder(on: Boolean)
    fun limits(downKb: Int, upKb: Int)
    fun morePeople()
    fun turn(file: Int, turn: Turn)
    /** How many bytes of a file are here in one piece from [at] on. That place, and what follows, comes first from now on. */
    fun reach(file: Int, at: Long): Long = 0
}

/**
 * The insides of what is running. An engine only works one out while someone looks at it: a map of a thousand pieces
 * twice a second is nobody's battery to spend otherwise.
 */
object Insides {
    private val watched = ConcurrentHashMap<String, Int>()
    private val _all = MutableStateFlow<Map<String, Inside>>(emptyMap())
    val all: StateFlow<Map<String, Inside>> = _all.asStateFlow()
    private val steering = ConcurrentHashMap<String, Reins>()

    fun watch(id: String) { watched.merge(id, 1, Int::plus) }
    fun leave(id: String) { watched.computeIfPresent(id) { _, n -> (n - 1).takeIf { it > 0 } } }
    fun isWatched(id: String) = watched.containsKey(id)

    /** From an engine that knows its parts. */
    fun show(id: String, inside: Inside, rate: Long) { known += id; put(id, inside, rate) }

    /** From one that only says how far it is: still a map, and what is known in numbers. At most once a second. */
    fun showPlain(id: String, p: JobProgress) {
        if (id in known || !isWatched(id)) return
        val now = System.nanoTime()
        if (now - (last[id] ?: 0) < 900_000_000L) return
        last[id] = now
        put(id, Inside(
            map = p.percent?.let(::plain).orEmpty(),
            numbers = listOfNotNull(
                p.done?.let { say(R.string.num_arrived) to (p.total?.let { t -> say(R.string.n_of_n, SiphonFormatters.formatBytes(it), SiphonFormatters.formatBytes(t)) } ?: SiphonFormatters.formatBytes(it)) },
                p.speed?.let { say(R.string.num_coming_in) to it }, p.eta?.let { say(R.string.num_left) to SiphonFormatters.formatDuration(it) },
            ),
        ), p.speed?.let(::bytes) ?: 0)
    }

    private val known = ConcurrentHashMap.newKeySet<String>()
    private val last = ConcurrentHashMap<String, Long>()
    private val SPEED = Regex("""([\d.]+)\s*([KMG]?)(?:i?)B/s""", RegexOption.IGNORE_CASE)
    internal fun bytes(speed: String): Long = SPEED.find(speed)?.let { m -> (m.groupValues[1].toDoubleOrNull() ?: 0.0) * when (m.groupValues[2].uppercase()) { "K" -> 1024.0; "M" -> 1048576.0; "G" -> 1073741824.0; else -> 1.0 } }?.toLong() ?: 0

    private fun put(id: String, inside: Inside, rate: Long) = _all.update { all ->
        all + (id to inside.copy(rates = (all[id]?.rates.orEmpty() + rate).takeLast(MINUTE)))
    }

    fun steer(id: String, reins: Reins) { steering[id] = reins }
    fun reins(id: String): Reins? = steering[id]
    fun end(id: String) { steering.remove(id); known -= id; last -= id; _all.update { it - id } }

    private const val MINUTE = 60
    /** Parts a map is cut into: as many as a phone can show and an eye can tell apart. */
    const val CELLS = 160

    /** [n] things, each here or not, as a map of at most [CELLS] parts. */
    fun map(n: Int, here: (Int) -> Float): List<Float> {
        if (n <= 0) return emptyList()
        val cells = minOf(n, CELLS)
        return List(cells) { c ->
            val from = (c.toLong() * n / cells).toInt()
            val to = maxOf(from + 1, ((c + 1L) * n / cells).toInt())
            var sum = 0f
            for (i in from until to) sum += here(i)
            sum / (to - from)
        }
    }

    /** Stretches of a file that are here, as a map. [spans]: from (inclusive) to (exclusive). */
    fun spans(size: Long, spans: List<Pair<Long, Long>>): List<Float> {
        if (size <= 0) return emptyList()
        val cells = minOf(size, CELLS.toLong()).toInt()
        return List(cells) { c ->
            val a = size * c / cells
            val b = maxOf(a + 1, size * (c + 1) / cells)
            (spans.sumOf { (f, t) -> (minOf(t, b) - maxOf(f, a)).coerceAtLeast(0) }.toFloat() / (b - a)).coerceIn(0f, 1f)
        }
    }

    /** A plain stretch from the start: all that is known of a download that only says how far it is. */
    fun plain(percent: Double): List<Float> = List(CELLS) { ((percent / 100 * CELLS - it).coerceIn(0.0, 1.0)).toFloat() }
}
