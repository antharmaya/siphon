package com.antharmaya.siphon.model

/** A row in the job list: a job on its own, or the header of a group of playlist picks. */
sealed class QueueRow {
    abstract val key: String

    data class Job(val job: UnifiedJob) : QueueRow() {
        override val key get() = job.key
    }

    data class Group(val groupId: String, val title: String, val jobs: List<UnifiedJob>) : QueueRow() {
        override val key get() = "group:$groupId"
        val done get() = jobs.count { it.status == "done" }
        val failed get() = jobs.count { it.status == "error" }
        val running get() = jobs.count { it.status == "active" || it.status == "pending" }
        val paused get() = jobs.count { it.status == "paused" }
    }
}

object QueueGroups {
    /**
     * The list as rows: each group appears once, where its first job falls, as a header followed
     * by its jobs in playlist order (or only the header when collapsed). Ungrouped jobs keep
     * their place.
     */
    fun rows(jobs: List<UnifiedJob>, collapsed: Set<String> = emptySet()): List<QueueRow> {
        val byGroup = jobs.filter { it.groupId != null }.groupBy { it.groupId!! }
        val seen = mutableSetOf<String>()
        val out = mutableListOf<QueueRow>()
        for (job in jobs) {
            val gid = job.groupId
            if (gid == null) {
                out += QueueRow.Job(job)
                continue
            }
            if (!seen.add(gid)) continue
            val members = byGroup.getValue(gid).sortedBy { it.groupIndex ?: Int.MAX_VALUE }
            out += QueueRow.Group(gid, job.groupTitle?.takeIf { it.isNotBlank() } ?: "Playlist", members)
            if (gid !in collapsed) members.forEach { out += QueueRow.Job(it) }
        }
        return out
    }

    /** "3 of 12 done · 1 failed · 2 paused" */
    fun summary(g: QueueRow.Group): String = buildList {
        add("${g.done} of ${g.jobs.size} done")
        if (g.failed > 0) add("${g.failed} failed")
        if (g.paused > 0) add("${g.paused} paused")
    }.joinToString(" · ")
}
