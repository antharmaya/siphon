package com.antharmaya.siphon.engine.sites

/**
 * Sites show a smaller copy of a picture and keep a larger one beside it, under a name that can be
 * worked out. [copies] gives the names to try, largest first; the one that was shown is always last,
 * so a guess that is wrong costs a request and never a picture.
 *
 * Each line is something seen on the site itself: open a post, compare the addresses it offers.
 */
object Largest {
    private class Rule(host: String, from: String, vararg val to: String) {
        val host = Regex("""(^|\.)$host$""", RegexOption.IGNORE_CASE)
        val from = Regex(from)
    }

    private val RULES = listOf(
        Rule("pinimg\\.com", """^(https?://[^/]+)/\d+x(?:\d+)?(?:_\w+)?/""", "$1/originals/"),
        Rule("artstation\\.com", """/(?:small|medium|large|4k|smaller_square|small_square)/(?=[^/]+$)""", "/8k/", "/4k/", "/large/"),
        Rule("behance\\.net", """/project_modules/[^/]+/""", "/project_modules/source/", "/project_modules/max_3840/"),
        Rule("twimg\\.com", """([?&]name=)\w+""", "$1orig", "$1large"),
        Rule("staticflickr\\.com", """/(\d+_[0-9a-f]+)(?:_[a-z])?\.jpg$""", "/$1_b.jpg"),
        Rule("wikimedia\\.org", """/thumb/((?:[^/]+/)+?[0-9a-f]/[0-9a-f]{2}/[^/]+)/[^/]+$|/thumb/([0-9a-f]/[0-9a-f]{2}/[^/]+)/[^/]+$""", "/$1$2"),
        Rule("(?:ggpht|googleusercontent)\\.com", """=[swh]\d+[^/]*$""", "=s0"),
        Rule("imgur\\.com", """/(\w{7})[sbtmlh]\.(\w+)$""", "/$1.$2"),
    )

    /** Services that resize a picture on its way: the address of the picture itself is inside theirs. */
    private val INSIDE = listOf(
        Regex("""/_next/image/?\?(?:.*&)?url=([^&]+)"""),
        Regex("""/cdn-cgi/image/[^/]+/(https?://.+)$"""),
    )
    private val PHOTON = Regex("""^https?://i\d\.wp\.com/([^?]+)""")
    /** WordPress and many others: "sea-300x200.jpg" is made from "sea.jpg". */
    private val CUT = Regex("""-\d{2,4}x\d{2,4}(?=\.\w{3,4}$)""")

    fun copies(shown: String): List<String> {
        val out = LinkedHashSet<String>()
        INSIDE.forEach { r -> r.find(shown)?.groupValues?.get(1)?.let { u -> address(shown, u)?.let { out += it } } }
        PHOTON.find(shown)?.let { out += "https://" + it.groupValues[1] }
        val host = shown.substringAfter("://").substringBefore('/').substringBefore(':')
        RULES.filter { it.host.containsMatchIn(host) }.forEach { r -> r.to.forEach { t -> if (r.from.containsMatchIn(shown)) out += r.from.replace(shown, t) } }
        if ('?' !in shown && CUT.containsMatchIn(shown)) out += shown.replace(CUT, "")
        out += shown
        return out.toList()
    }

    private fun address(from: String, inside: String): String? {
        val u = runCatching { java.net.URLDecoder.decode(inside, "UTF-8") }.getOrNull() ?: return null
        return when {
            u.startsWith("http") -> u
            u.startsWith("/") && !u.startsWith("//") -> from.substringBefore("://") + "://" + from.substringAfter("://").substringBefore('/') + u
            else -> null
        }
    }
}
