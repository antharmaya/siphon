package com.antharmaya.siphon.engine

/**
 * Sizes that can't be true are not shown. A page can say anything about what it holds, and a wrong number is worse than
 * none: an hour that would weigh 100 GB would have to stream faster than any site sends video.
 */
object Sizes {
    /** Faster than this, a video would not play over any connection people have: 250 Mbit/s. */
    const val MOST_BITS_PER_SECOND = 250_000_000.0

    /** Without a length to weigh it against, a size above 50 GB is taken as a mistake. */
    const val MOST_WITHOUT_LENGTH = 50L * 1024 * 1024 * 1024

    /** [bytes] when it can be true for something [seconds] long (or of no known length); otherwise unknown. */
    fun believable(bytes: Long?, seconds: Double?): Long? {
        if (bytes == null || bytes <= 0) return null
        if (seconds == null || seconds <= 0) return bytes.takeIf { it <= MOST_WITHOUT_LENGTH }
        return bytes.takeIf { it * 8.0 / seconds <= MOST_BITS_PER_SECOND }
    }
}
