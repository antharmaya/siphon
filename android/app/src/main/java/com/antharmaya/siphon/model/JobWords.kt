package com.antharmaya.siphon.model

import com.antharmaya.siphon.R
import com.antharmaya.siphon.ui.engine.MarkState
import java.time.LocalDate

/** What a state means, for its colour. */
enum class Tone { LIVE, GOOD, WARN, BAD, QUIET }

/** A job said in plain words, with what the engine shows for it. */
data class JobWords(val text: String, val tone: Tone, val mark: MarkState, val progress: Float? = null) {
    companion object {
        private val JOINING = Regex("""^\[(Merger|ExtractAudio|VideoRemuxer|VideoConvertor|Fixup\w*|EmbedSubtitle|EmbedThumbnail|Metadata|ModifyChapters)]""")

        fun of(j: UnifiedJob): JobWords {
            val away = j.origin == JobOrigin.BOX
            val name = j.subtitleSource.removePrefix("Box · ")
            val p = j.progress?.percent?.let { (it / 100).toFloat().coerceIn(0f, 1f) }
            return when (j.status) {
                "active" -> when {
                    // A page being kept says only what is true of it: it opens, then it is kept.
                    j.keeps -> if (j.stage == "downloading") JobWords(say(R.string.keeping_it), Tone.LIVE, MarkState.BACKING_UP, 1f) else JobWords(say(R.string.opening_page), Tone.LIVE, MarkState.LOOKING, 0f)
                    j.sendingTo != null -> JobWords(if (p != null) say(R.string.sending_to_at, j.sendingTo, (p * 100).toInt()) else say(R.string.sending_to, j.sendingTo), Tone.LIVE, MarkState.BACKING_UP, p ?: 0f)
                    j.logs.lastOrNull()?.let(JOINING::containsMatchIn) == true ->
                        JobWords(if (j.audioOnly) say(R.string.preparing_sound) else say(R.string.joining), Tone.LIVE, MarkState.JOINING, 1f)
                    j.stage == "uploading" -> JobWords(if (away) say(R.string.saving_on, name) else say(R.string.saving), Tone.LIVE, MarkState.BACKING_UP, 1f)
                    j.stage == "live" -> JobWords(say(R.string.recording), Tone.LIVE, MarkState.ARRIVING, 0f)
                    j.stage == "downloading" || p != null ->
                        JobWords(if (p != null && (p > 0f || (j.progress?.done ?: 0) > 0)) say(R.string.downloading_at, (p * 100).toInt()) else j.progress?.done?.takeIf { it > 0 }?.let { say(R.string.downloading_so_far, SiphonFormatters.formatBytes(it)) } ?: say(R.string.starting), Tone.LIVE, MarkState.ARRIVING, p ?: 0f)
                    else -> JobWords(say(R.string.getting_details), Tone.LIVE, MarkState.LOOKING, 0f)
                }
                "pending" -> if (j.stage == "wifi") JobWords(say(R.string.waiting_wifi), Tone.QUIET, MarkState.WAITING, p ?: 0f) else if (away) JobWords(say(R.string.waiting_for, name), Tone.QUIET, MarkState.CONTACTING, 0f) else JobWords(say(R.string.waiting_turn), Tone.QUIET, MarkState.WAITING, 0f)
                "paused" -> JobWords(if (p != null && p > 0f) say(R.string.paused_at, (p * 100).toInt()) else say(R.string.paused), Tone.QUIET, MarkState.PAUSED, p ?: .3f)
                "held" -> when (j.stage) {
                    "inspecting" -> JobWords(say(R.string.getting_choices), Tone.LIVE, MarkState.LOOKING, 0f)
                    "failed" -> JobWords(say(R.string.no_choices), Tone.BAD, MarkState.FAILED)
                    else -> JobWords(say(R.string.pick_quality), Tone.WARN, MarkState.NEEDS_YOU)
                }
                "error" -> when {
                    j.elsewhere.isNotEmpty() -> JobWords(say(R.string.choose_where), Tone.WARN, MarkState.REST)
                    j.stage == "sent to box" -> JobWords(say(R.string.other_trying), Tone.LIVE, MarkState.CONTACTING)
                    FailureReason.isRobotCheck(j.error) -> JobWords(say(R.string.held_back), Tone.WARN, MarkState.NEEDS_YOU)
                    FailureReason.needsSignIn(j.error) -> JobWords(say(R.string.sign_in_needed), Tone.WARN, MarkState.NEEDS_YOU)
                    else -> JobWords(say(R.string.couldnt_download), Tone.BAD, MarkState.FAILED)
                }
                "done" -> when {
                    j.keeps -> JobWords(say(R.string.kept), Tone.GOOD, MarkState.REST)
                    j.sendingTo != null -> JobWords(say(R.string.in_place, j.sendingTo), Tone.GOOD, MarkState.REST)
                    j.origin == JobOrigin.BOX && j.savedFiles.isEmpty() -> JobWords(say(R.string.on_place, name), Tone.GOOD, MarkState.REST)
                    j.savedFiles.size > 1 -> JobWords(say(R.string.things_saved, sayThings(if (j.savedFiles.all { it.mimeType.startsWith("image/") }) "pictures" else "files", j.savedFiles.size)), Tone.GOOD, MarkState.REST)
                    j.audioOnly -> JobWords(say(R.string.sound_saved), Tone.GOOD, MarkState.REST)
                    else -> JobWords(say(R.string.saved), Tone.GOOD, MarkState.REST)
                }
                else -> JobWords(say(R.string.stopped), Tone.QUIET, MarkState.REST)
            }
        }
    }
}

/** What is going on, in one line anyone understands: how much of how much, how fast, how long yet, or whom Siphon waits for. */
fun JobWords.Companion.detail(j: UnifiedJob, waited: Long = 0): String? {
    if (j.status == "error") return firstSentence(FailureReason.plain(j.error, j.tried)).ifBlank { null }
    if (j.status != "active" || j.keeps) return null
    val host = SiphonFormatters.host(j.source).removePrefix("www.")
    val p = j.progress
    return when (of(j).mark) {
        MarkState.LOOKING -> when {
            j.logs.lastOrNull()?.startsWith("The site holds back") == true -> say(R.string.waits_moment, host)
            j.logs.takeLast(3).any { "Asking another way" in it } -> say(R.string.asks_another_way, host)
            j.url.startsWith("magnet") -> if (waited > 20) say(R.string.still_looking_people) else say(R.string.looking_people)
            waited > 12 -> say(R.string.still_waiting, host)
            else -> say(R.string.asking_host, host)
        }
        MarkState.ARRIVING -> if (j.logs.lastOrNull()?.startsWith("The site holds back") == true) say(R.string.waits_moment, host) else {
            // Video and sound can come one after the other, each counted from nothing: then only the whole is said.
            val same = p?.done != null && p.total != null && p.total > 0 && (p.percent == null || kotlin.math.abs(p.done * 100.0 / p.total - p.percent) < 3)
            listOfNotNull(
                if (same) say(R.string.n_of_n, SiphonFormatters.formatBytes(p!!.done!!), SiphonFormatters.formatBytes(p.total!!)) else null,
                p?.speed?.substringBefore(" · ")?.takeIf { it.isNotBlank() },
                p?.eta?.toLong()?.takeIf { it in 1..86_400 }?.let { say(R.string.about_left, left(it)) },
            ).row().takeIf { it.isNotEmpty() && ((p?.done ?: 0) > 0 || (p?.percent ?: 0.0) > 0) } ?: if (j.url.startsWith("magnet")) say(R.string.connecting_people) else say(R.string.waiting_first_part, host)
        }
        MarkState.BACKING_UP -> if (j.sendingTo == null && j.origin == JobOrigin.LOCAL) say(R.string.moving) else null
        MarkState.JOINING -> say(R.string.almost_done)
        else -> null
    }
}

/** "8 s left", "3 min left". */
fun left(s: Long): String = if (s < 60) say(R.string.left_s, s) else if (s < 3600) say(R.string.left_min, (s + 30) / 60) else say(R.string.left_h, s / 3600, (s % 3600) / 60)

/** One thing on Home: a download, or the picks from one playlist together. */
sealed class HomeItem {
    abstract val key: String
    abstract val jobs: List<UnifiedJob>

    /** Something is really happening, not just in line. */
    val live: Boolean get() = jobs.any { it.status == "active" || (it.status == "held" && it.stage == "inspecting") }

    data class One(val job: UnifiedJob) : HomeItem() {
        override val key get() = job.key
        override val jobs get() = listOf(job)
    }

    data class Many(val id: String, val title: String, override val jobs: List<UnifiedJob>) : HomeItem() {
        override val key get() = "group:$id"
        val done get() = jobs.count { it.status == "done" }
        val failed get() = jobs.count { it.status == "error" }
        val finished get() = jobs.none { it.status in OPEN }
        val progress: Float get() = jobs.sumOf { j -> if (j.status == "done") 1.0 else (j.progress?.percent ?: 0.0) / 100 }.toFloat() / jobs.size.coerceAtLeast(1)
        val words: JobWords get() = when {
            !finished && jobs.all { it.status == "paused" || it.status == "done" || it.status == "error" } -> JobWords(say(R.string.paused_done_of, done, jobs.size), Tone.QUIET, MarkState.PAUSED, progress)
            !finished -> JobWords(say(R.string.done_of, done, jobs.size), Tone.LIVE, MarkState.SEVERAL, progress)
            failed > 0 -> JobWords(say(R.string.some_failed, done, failed), Tone.WARN, MarkState.NEEDS_YOU)
            else -> JobWords(say(R.string.all_saved, done), Tone.GOOD, MarkState.REST)
        }
    }

    companion object { val OPEN = setOf("active", "pending", "paused", "held") }
}

/** Home, sorted by what matters: what's moving, what needs the person, then what's here by day. */
data class HomeFeed(val moving: List<HomeItem>, val needs: List<HomeItem>, val days: List<Pair<String, List<HomeItem>>>) {
    val isEmpty get() = moving.isEmpty() && needs.isEmpty() && days.isEmpty()

    /** The headline, always true to what's below it. */
    val headline: String get() {
        val m = moving.count { it.live }
        val waiting = moving.count { i -> !i.live && i.jobs.any { it.status == "pending" } }
        val paused = moving.size - m - waiting
        val n = needs.size
        return when {
            isEmpty -> say(R.string.home_empty)
            m > 0 && n > 0 -> both(sayMany(R.plurals.n_downloading, m, word(m)), asks)
            m > 0 && waiting > 0 -> both(sayMany(R.plurals.n_downloading, m, word(m)), sayMany(R.plurals.n_waiting, waiting, word(waiting)))
            m > 0 -> sayMany(R.plurals.n_downloading, m, word(m))
            n > 0 -> asks
            waiting > 0 -> sayMany(R.plurals.n_waiting, waiting, word(waiting))
            paused > 0 -> sayMany(R.plurals.n_paused, paused, word(paused))
            else -> say(R.string.everything_done)
        }
    }

    /** What stopped, and what it wants from the person. */
    private val asks: String get() {
        val n = needs.size
        val all = needs.flatMap { it.jobs }.filter { it.status == "error" || it.status == "held" }
        return sayMany(when {
            all.isNotEmpty() && all.all { it.status == "error" && !FailureReason.isRobotCheck(it.error) && FailureReason.needsSignIn(it.error) } -> R.plurals.n_need_sign_in
            all.isNotEmpty() && all.all { it.status == "held" } -> R.plurals.n_need_choice
            all.isNotEmpty() && all.all { it.status == "error" && it.elsewhere.isEmpty() } -> R.plurals.n_failed
            else -> R.plurals.n_need_look
        }, n, word(n))
    }

    /** Two facts in one line. English writes small numbers out, so the second one starts small. */
    private fun both(a: String, b: String) = listOf(a, if (words().size > 1) b.replaceFirstChar { it.lowercase() } else b).row()

    /** What the header's engine does: the most important thing going on. */
    fun engine(): JobWords {
        val live = moving.flatMap { it.jobs }.filter { it.status == "active" }.map(JobWords::of)
        return when {
            live.size > 1 -> JobWords("", Tone.LIVE, MarkState.SEVERAL)
            live.size == 1 -> live[0]
            moving.any { i -> i.jobs.any { it.status == "pending" } } -> moving.flatMap { it.jobs }.first { it.status == "pending" }.let(JobWords::of)
            needs.isNotEmpty() -> needs.first().jobs.map(JobWords::of).firstOrNull { it.tone == Tone.WARN || it.tone == Tone.BAD } ?: JobWords("", Tone.QUIET, MarkState.REST)
            else -> JobWords("", Tone.QUIET, MarkState.REST)
        }
    }

    companion object {
        /** Small numbers written out, where that reads well; other languages leave it empty and show the number. */
        private fun words() = say(R.string.small_numbers).split(' ')
        fun word(n: Int) = words().takeIf { it.size > 1 }?.getOrNull(n) ?: "$n"

        fun of(jobs: List<UnifiedJob>, today: LocalDate = LocalDate.now()): HomeFeed {
            val seen = HashSet<String>()
            val items = jobs.distinctBy { it.key }.mapNotNull { j ->
                val g = j.groupId ?: return@mapNotNull HomeItem.One(j)
                if (!seen.add(g)) return@mapNotNull null
                val all = jobs.filter { it.groupId == g }.sortedBy { it.groupIndex ?: Int.MAX_VALUE }
                if (all.size == 1) HomeItem.One(all[0]) else HomeItem.Many(g, j.groupTitle?.takeIf { it.isNotBlank() } ?: say(R.string.playlist), all)
            }
            val needs = items.filter { i ->
                if (i is HomeItem.Many) i.finished && i.failed > 0
                else i.jobs[0].let { it.status == "error" || (it.status == "held" && it.stage != "inspecting") }
            }
            val moving = items.filter { i -> i !in needs && i.jobs.any { it.status in HomeItem.OPEN } }
                .sortedBy { i -> if (i.jobs.any { it.status == "active" }) 0 else if (i.jobs.any { it.status == "pending" }) 1 else 2 }
            val rest = items.filter { it !in needs && it !in moving }
                .sortedByDescending { i -> i.jobs.maxOf { it.finished ?: it.added } }
            val days = rest.groupBy { i -> day(i.jobs.maxOf { it.finished ?: it.added }, today) }.toList()
            return HomeFeed(moving, needs, days)
        }

        fun day(iso: String, today: LocalDate): String {
            val d = runCatching { LocalDate.parse(iso.take(10)) }.getOrNull() ?: return say(R.string.earlier)
            return dayName(d, today)
        }

        fun dayName(d: LocalDate, today: LocalDate): String = when {
            d >= today -> say(R.string.today)
            d == today.minusDays(1) -> say(R.string.yesterday)
            d > today.minusDays(7) -> say(R.string.this_week)
            d.year == today.year -> d.month.getDisplayName(java.time.format.TextStyle.FULL_STANDALONE, Words.locale)
            else -> d.month.getDisplayName(java.time.format.TextStyle.FULL_STANDALONE, Words.locale) + " ${d.year}"
        }
    }
}
