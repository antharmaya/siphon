package com.antharmaya.siphon.model

import kotlin.math.roundToInt

/** What the bar at the bottom of the queue says. [text] always carries the state in words. */
sealed interface DockState {
    val text: String

    data class Idle(val linkCopied: Boolean, val pausedAt: Float? = null) : DockState {
        override val text get() = if (linkCopied) "Get copied link" else "Paste a link"
    }

    data class Looking(val links: Int) : DockState {
        override val text get() = if (links == 1) "Looking" else "Looking at $links"
    }

    /** The [files] coming in right now, not those in line. [fraction] is null when none says how far it is. */
    data class Arriving(val files: Int, val fraction: Float?) : DockState {
        override val text get() = "$files arriving"

        /** 100 is kept for a file that is really here. */
        val percent get() = fraction?.let { (it * 100).roundToInt().coerceIn(0, 99) }
    }

    data class NeedsYou(val job: UnifiedJob, val others: Int) : DockState {
        override val text get() = if (others == 0) "Choose a format" else "${others + 1} need you"
    }

    data class Saved(val files: Int) : DockState {
        override val text get() = if (files == 1) "Saved" else "$files saved"
    }

    data class Failed(val job: UnifiedJob) : DockState {
        override val text get() = "Didn't work"
    }

    companion object {
        /**
         * [news] is what just finished and is shown first, for a moment. After that comes what needs
         * a person, then what is running. A failure or a pause doesn't hold the bar: its card has it.
         */
        fun of(jobs: List<UnifiedJob>, linkCopied: Boolean, news: QueueNews? = null): DockState {
            when (news) {
                is QueueNews.Saved -> return Saved(news.files)
                is QueueNews.Failed -> return Failed(news.job)
                null -> Unit
            }
            val waiting = jobs.filter { it.status == "held" && it.stage == "ready" }
            if (waiting.isNotEmpty()) return NeedsYou(waiting.first(), waiting.size - 1)

            val running = jobs.filter { it.isRunningOrPending }
            if (running.isEmpty()) return Idle(linkCopied, pausedAt(jobs))
            val arriving = running.filter { it.status == "active" && it.stage !in LOOKING }
            return if (arriving.isEmpty()) Looking(running.size) else Arriving(arriving.size, fraction(arriving))
        }

        private val LOOKING = setOf(null, "queued", "resolving", "inspecting")

        /** By bytes when every file says its size, so a big file counts for more than a small one. */
        internal fun fraction(jobs: List<UnifiedJob>): Float? {
            val progress = jobs.mapNotNull { it.progress }
            if (progress.isNotEmpty() && progress.size == jobs.size && progress.all { it.done != null && (it.total ?: 0L) > 0L }) {
                val total = progress.sumOf { it.total!!.toDouble() }
                return (progress.sumOf { it.done!!.toDouble() } / total).toFloat().coerceIn(0f, 1f)
            }
            val percents = jobs.mapNotNull { it.progress?.percent?.toFloat() }
            // A file that doesn't say how far it is counts as just started, not as left out.
            return if (percents.isEmpty()) null else (percents.sum() / jobs.size / 100f).coerceIn(0f, 1f)
        }

        private fun pausedAt(jobs: List<UnifiedJob>): Float? =
            jobs.filter { it.status == "paused" }.takeIf { it.isNotEmpty() }?.let { fraction(it) ?: PAUSED_UNKNOWN }

        /** A paused job forgets its progress, so the mark shows a fixed part of itself. */
        const val PAUSED_UNKNOWN = 0.5f
    }
}

/** Something that finished between two looks at the queue. */
sealed interface QueueNews {
    data class Saved(val files: Int) : QueueNews
    data class Failed(val job: UnifiedJob) : QueueNews

    companion object {
        /**
         * Compares the queue with how it was. Only a job that was already known counts, so files that
         * show up finished (the first load, or a box that connects) are not news.
         */
        fun between(before: Map<String, String>, now: List<UnifiedJob>): QueueNews? {
            val changed = now.filter { job -> before[job.key].let { it != null && it != job.status } }
            val saved = changed.count { it.status == "done" }
            if (saved > 0) return Saved(saved)
            return changed.firstOrNull { it.status == "error" }?.let { Failed(it) }
        }
    }
}
