package com.antharmaya.siphon.engine

/**
 * When the phone should quietly update its yt-dlp in the background.
 *
 * The yt-dlp bundled in the app ages with every release, and sites like X change their
 * internals often, so an old copy fails links a fresh one handles. Rules:
 *  - Never checked (first launch): check now, on any network, so nobody is stuck on the
 *    bundled copy.
 *  - After that, once a week, on unmetered networks only (the update is a few MB).
 *  - If three weeks pass without an unmetered network, check anyway.
 *  - After a failed attempt, wait an hour before trying again.
 *  - Never while a download is running (the update replaces the files yt-dlp runs from).
 */
object YtDlpUpdatePolicy {
    const val INTERVAL_MS: Long = 7L * 24 * 60 * 60 * 1000
    const val FORCE_AFTER_MS: Long = 3 * INTERVAL_MS
    const val RETRY_AFTER_FAILURE_MS: Long = 60L * 60 * 1000

    /** After a failure, a newer one is looked for unless that was done this recently. */
    const val MEND_AFTER_MS: Long = 6L * 60 * 60 * 1000

    private val CHANGED = Regex("""unable to extract|unsupported url|no video formats|requested format is not available|failed to (parse|extract|decrypt)|nsig|signature|http error 4(00|03|04|10)|please report this issue|confirm you.re not a bot|unexpected|KeyError|TypeError""", RegexOption.IGNORE_CASE)

    /** Whether what yt-dlp said sounds like a site that has changed, which a newer yt-dlp may know. */
    fun mayHelp(error: String): Boolean = CHANGED.containsMatchIn(error)

    fun shouldCheck(
        nowMs: Long,
        lastSuccessMs: Long,
        lastAttemptMs: Long,
        lastAttemptFailed: Boolean,
        metered: Boolean,
        jobsRunning: Boolean,
    ): Boolean {
        if (jobsRunning) return false
        if (lastAttemptFailed && nowMs - lastAttemptMs < RETRY_AFTER_FAILURE_MS) return false
        if (lastSuccessMs <= 0L) return true
        val age = nowMs - lastSuccessMs
        if (age >= FORCE_AFTER_MS) return true
        return age >= INTERVAL_MS && !metered
    }
}
