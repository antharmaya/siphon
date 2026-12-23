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
                        JobWords(if (j.audioOnly) "Preparing the sound" else "Putting video and sound together", Tone.LIVE, MarkState.JOINING, 1f)
                    j.stage == "uploading" -> JobWords(if (away) "Saving on $name" else "Saving to Downloads", Tone.LIVE, MarkState.BACKING_UP, 1f)
                    j.stage == "live" -> JobWords("Recording live", Tone.LIVE, MarkState.ARRIVING, 0f)
                    j.stage == "downloading" || p != null ->
                        JobWords(if (p != null && (p > 0f || (j.progress?.done ?: 0) > 0)) "Downloading, ${(p * 100).toInt()}%" else j.progress?.done?.takeIf { it > 0 }?.let { "Downloading, ${SiphonFormatters.formatBytes(it)} so far" } ?: "Starting the download", Tone.LIVE, MarkState.ARRIVING, p ?: 0f)
                    else -> JobWords("Getting the details", Tone.LIVE, MarkState.LOOKING, 0f)
                }
                "pending" -> if (j.stage == "wifi") JobWords("Waiting for Wi-Fi", Tone.QUIET, MarkState.WAITING, p ?: 0f) else if (away) JobWords("Waiting for $name", Tone.QUIET, MarkState.CONTACTING, 0f) else JobWords("Waiting its turn", Tone.QUIET, MarkState.WAITING, 0f)
                "paused" -> JobWords(if (p != null && p > 0f) "Paused at ${(p * 100).toInt()}%" else "Paused", Tone.QUIET, MarkState.PAUSED, p ?: .3f)
                "held" -> when (j.stage) {
                    "inspecting" -> JobWords("Getting the quality choices", Tone.LIVE, MarkState.LOOKING, 0f)
                    "failed" -> JobWords("Couldn't read the choices", Tone.BAD, MarkState.FAILED)
                    else -> JobWords("Pick a quality", Tone.WARN, MarkState.NEEDS_YOU)
                }
                "error" -> when {
                    j.elsewhere.isNotEmpty() -> JobWords("Choose where to get it", Tone.WARN, MarkState.REST)
                    j.stage == "sent to box" -> JobWords("Your other machine is trying", Tone.LIVE, MarkState.CONTACTING)
                    FailureReason.isRobotCheck(j.error) -> JobWords("Held back by the site for now", Tone.WARN, MarkState.NEEDS_YOU)
                    FailureReason.needsSignIn(j.error) -> JobWords("Sign-in needed", Tone.WARN, MarkState.NEEDS_YOU)
                    else -> JobWords("Couldn't download", Tone.BAD, MarkState.FAILED)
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

/** What is going on, in one line anyone understands: how much of how much, how fast, how long yet, or whom Siphon waits for. */
fun JobWords.Companion.detail(j: UnifiedJob, waited: Long = 0): String? {
    if (j.status == "error") return FailureReason.plain(j.error, j.tried).substringBefore(". ").removeSuffix(".").ifBlank { null }
    if (j.status != "active") return null
    val host = SiphonFormatters.host(j.url).removePrefix("www.")
    val p = j.progress
    return when (of(j).mark) {
        MarkState.LOOKING -> when {
            j.logs.lastOrNull()?.startsWith("The site holds back") == true -> "$host holds back for a moment. Siphon tries again by itself, you don't have to do anything"
            j.logs.takeLast(3).any { "Asking another way" in it } -> "$host took this phone for a robot, so Siphon asks another way"
            j.url.startsWith("magnet") -> if (waited > 20) "Still looking for people who share it. A rare one can take a few minutes" else "Looking for people who share it"
            waited > 12 -> "Still waiting for $host. Some sites take up to a minute"
            else -> "Asking $host about this link"
        }
        MarkState.ARRIVING -> {
            // Video and sound can come one after the other, each counted from nothing: then only the whole is said.
            val same = p?.done != null && p.total != null && p.total > 0 && (p.percent == null || kotlin.math.abs(p.done * 100.0 / p.total - p.percent) < 3)
            listOfNotNull(
                if (same) "${SiphonFormatters.formatBytes(p!!.done!!)} of ${SiphonFormatters.formatBytes(p.total!!)}" else null,
                p?.speed?.substringBefore(" · ")?.takeIf { it.isNotBlank() },
                p?.eta?.toLong()?.takeIf { it in 1..86_400 }?.let { "about " + left(it) },
            ).joinToString(", ").takeIf { it.isNotEmpty() && ((p?.done ?: 0) > 0 || (p?.percent ?: 0.0) > 0) } ?: if (j.url.startsWith("magnet")) "Connecting to the people who share it" else "Waiting for the first part from $host"
        }
        MarkState.BACKING_UP -> if (j.sendingTo == null && j.origin == JobOrigin.LOCAL) "Everything arrived. Moving it into your Downloads folder" else null
        MarkState.JOINING -> "Almost done. This happens on the phone and needs no internet"
        else -> null
    }
}

/** "8 s left", "3 min left". */
fun left(s: Long): String = if (s < 60) "$s s left" else if (s < 3600) "${(s + 30) / 60} min left" else "${s / 3600} h ${(s % 3600) / 60} min left"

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
            !finished && jobs.all { it.status == "paused" || it.status == "done" || it.status == "error" } -> JobWords("Paused, $done of ${jobs.size} downloaded", Tone.QUIET, MarkState.PAUSED, progress)
            !finished -> JobWords("$done of ${jobs.size} downloaded", Tone.LIVE, MarkState.SEVERAL, progress)
            failed > 0 -> JobWords("$done saved, $failed didn't download", Tone.WARN, MarkState.NEEDS_YOU)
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
            m > 0 && n > 0 -> "${word(m)} downloading, ${asks.replaceFirstChar { it.lowercase() }}"
            m > 0 && waiting > 0 -> "${word(m)} downloading, ${word(waiting).lowercase()} waiting"
            m > 0 -> "${word(m)} downloading"
            n > 0 -> asks
            waiting > 0 -> "${word(waiting)} waiting"
            paused > 0 -> "${word(paused)} paused"
            else -> "Everything's downloaded"
        }
    }

    /** What stopped, and what it wants from the person. */
    private val asks: String get() {
        val n = needs.size
        val all = needs.flatMap { it.jobs }.filter { it.status == "error" || it.status == "held" }
        return word(n) + when {
            all.isNotEmpty() && all.all { it.status == "error" && !FailureReason.isRobotCheck(it.error) && FailureReason.needsSignIn(it.error) } -> if (n == 1) " needs a sign-in" else " need a sign-in"
            all.isNotEmpty() && all.all { it.status == "held" } -> if (n == 1) " needs a choice" else " need a choice"
            all.isNotEmpty() && all.all { it.status == "error" && it.elsewhere.isEmpty() } -> " didn't download"
            else -> if (n == 1) " needs a look" else " need a look"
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
            val items = jobs.distinctBy { it.key }.mapNotNull { j ->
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
            d >= today -> "Today"
            d == today.minusDays(1) -> "Yesterday"
            d > today.minusDays(7) -> "This week"
            d.year == today.year -> d.month.getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.getDefault())
            else -> "${d.month.getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.getDefault())} ${d.year}"
        }
    }
}
