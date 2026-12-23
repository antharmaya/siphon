package com.antharmaya.siphon.model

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
                    j.sendingTo != null -> JobWords("Sending to ${j.sendingTo}" + if (p != null) ", ${(p * 100).toInt()}%" else "", Tone.LIVE, MarkState.BACKING_UP, p ?: 0f)
                    j.logs.lastOrNull()?.let(JOINING::containsMatchIn) == true ->
                        JobWords(if (j.audioOnly) "Getting the sound ready" else "Joining picture and sound", Tone.LIVE, MarkState.JOINING, 1f)
                    j.stage == "uploading" -> JobWords(if (away) "Storing it on $name" else "Moving to its place", Tone.LIVE, MarkState.BACKING_UP, 1f)
                    j.stage == "live" -> JobWords("Saving it live", Tone.LIVE, MarkState.ARRIVING, 0f)
                    j.stage == "downloading" || p != null ->
                        JobWords(if (p == null) "Arriving" else "Arriving, ${(p * 100).toInt()}%", Tone.LIVE, MarkState.ARRIVING, p ?: 0f)
                    else -> JobWords("Looking for it", Tone.LIVE, MarkState.LOOKING, 0f)
                }
                "pending" -> if (j.stage == "wifi") JobWords("Waiting for Wi-Fi", Tone.QUIET, MarkState.WAITING, p ?: 0f) else if (away) JobWords("Waiting for $name", Tone.QUIET, MarkState.CONTACTING, 0f) else JobWords("Waiting its turn", Tone.QUIET, MarkState.WAITING, 0f)
                "paused" -> JobWords(if (p != null && p > 0f) "Paused at ${(p * 100).toInt()}%" else "Paused", Tone.QUIET, MarkState.PAUSED, p ?: .3f)
                "held" -> when (j.stage) {
                    "inspecting" -> JobWords("Looking at the choices", Tone.LIVE, MarkState.LOOKING, 0f)
                    "failed" -> JobWords("Couldn't look inside", Tone.BAD, MarkState.FAILED)
                    else -> JobWords("Pick a quality", Tone.WARN, MarkState.NEEDS_YOU)
                }
                "error" -> when {
                    j.elsewhere.isNotEmpty() -> JobWords("It is open elsewhere", Tone.WARN, MarkState.REST)
                    j.stage == "sent to box" -> JobWords("Your other machine is trying", Tone.LIVE, MarkState.CONTACTING)
                    FailureReason.needsSignIn(j.error) -> JobWords("Needs you to sign in", Tone.WARN, MarkState.NEEDS_YOU)
                    else -> JobWords("Didn't work", Tone.BAD, MarkState.FAILED)
                }
                "done" -> when {
                    j.sendingTo != null -> JobWords("In ${j.sendingTo}", Tone.GOOD, MarkState.REST)
                    j.origin == JobOrigin.BOX && j.savedFiles.isEmpty() -> JobWords("On $name", Tone.GOOD, MarkState.REST)
                    j.savedFiles.size > 1 -> JobWords("${j.savedFiles.size} ${if (j.savedFiles.all { it.mimeType.startsWith("image/") }) "pictures" else "files"}, saved", Tone.GOOD, MarkState.REST)
                    j.audioOnly -> JobWords("Sound saved", Tone.GOOD, MarkState.REST)
                    else -> JobWords("Saved", Tone.GOOD, MarkState.REST)
                }
                else -> JobWords("Stopped", Tone.QUIET, MarkState.REST)
            }
        }
    }
}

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
            !finished && jobs.all { it.status == "paused" || it.status == "done" || it.status == "error" } -> JobWords("Paused, $done of ${jobs.size} here", Tone.QUIET, MarkState.PAUSED, progress)
            !finished -> JobWords("$done of ${jobs.size} here", Tone.LIVE, MarkState.SEVERAL, progress)
            failed > 0 -> JobWords("$done saved, $failed didn't work", Tone.WARN, MarkState.NEEDS_YOU)
            else -> JobWords("All $done saved", Tone.GOOD, MarkState.REST)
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
            isEmpty -> "Found something worth keeping?"
            m > 0 && n > 0 -> "${word(m)} arriving, ${word(n).lowercase()} ${if (n == 1) "needs" else "need"} you"
            m > 0 && waiting > 0 -> "${word(m)} arriving, ${word(waiting).lowercase()} waiting"
            m > 0 -> "${word(m)} arriving"
            n > 0 -> "${word(n)} ${if (n == 1) "needs" else "need"} you"
            waiting > 0 -> "${word(waiting)} waiting"
            paused > 0 -> "${word(paused)} paused"
            else -> "Everything's here"
        }
    }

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
        private val WORDS = listOf("None", "One", "Two", "Three", "Four", "Five", "Six", "Seven", "Eight", "Nine")
        fun word(n: Int) = WORDS.getOrNull(n) ?: "$n"

        fun of(jobs: List<UnifiedJob>, today: LocalDate = LocalDate.now()): HomeFeed {
            val seen = HashSet<String>()
            val items = jobs.mapNotNull { j ->
                val g = j.groupId ?: return@mapNotNull HomeItem.One(j)
                if (!seen.add(g)) return@mapNotNull null
                val all = jobs.filter { it.groupId == g }.sortedBy { it.groupIndex ?: Int.MAX_VALUE }
                if (all.size == 1) HomeItem.One(all[0]) else HomeItem.Many(g, j.groupTitle?.takeIf { it.isNotBlank() } ?: "Playlist", all)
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
            val d = runCatching { LocalDate.parse(iso.take(10)) }.getOrNull() ?: return "Earlier"
            return dayName(d, today)
        }

        fun dayName(d: LocalDate, today: LocalDate): String = when {
            d >= today -> "Here today"
            d == today.minusDays(1) -> "Yesterday"
            d > today.minusDays(7) -> "This week"
            d.year == today.year -> d.month.getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.getDefault())
            else -> "${d.month.getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.getDefault())} ${d.year}"
        }
    }
}
