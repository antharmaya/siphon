package com.antharmaya.siphon.engine

import java.io.File
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Keeps ads and trackers out of the in-app browser. The lists are EasyList and EasyPrivacy, fetched by
 * the phone from their own site when the browser is used; none is part of the app. Only their rules for
 * whole hosts are read, which is most of what matters and costs almost nothing per request.
 */
class Blocker(private val dir: File, private val http: OkHttpClient, private val now: () -> Long = System::currentTimeMillis) {
    /** Hosts as sorted hashes: a hundred thousand of them in under a megabyte. */
    class Rules(val always: LongArray, val fromOthers: LongArray, val never: LongArray, val windows: LongArray) {
        private fun LongArray.has(host: String): Boolean {
            var h = host
            while (true) {
                if (java.util.Arrays.binarySearch(this, hash(h)) >= 0) return true
                h = h.substringAfter('.', "")
                if ('.' !in h) return false
            }
        }
        /** [page]: the host of the page that asks. */
        fun blocks(host: String, page: String?): Boolean {
            val h = host.lowercase()
            if (never.has(h)) return false
            return always.has(h) || (page != null && site(h) != site(page.lowercase()) && fromOthers.has(h))
        }

        /** For a window a page wants to open: also the hosts that are only a nuisance as one. */
        fun blocksWindow(host: String, page: String?): Boolean = blocks(host, page) || (windows.has(host.lowercase()) && !never.has(host.lowercase()))
    }

    @Volatile var rules: Rules = read(SEED.map { "||$it^" }.asSequence())
        private set

    /** Reads what's kept, and renews it when it is a few days old. Off the main thread. */
    fun ready() {
        val kept = LISTS.map { File(dir, it.substringAfterLast('/')) }
        if (kept.all { it.isFile }) load(kept)
        if (kept.all { it.isFile && now() - it.lastModified() < TimeUnit.DAYS.toMillis(4) }) return
        dir.mkdirs()
        LISTS.zip(kept).forEach { (url, f) ->
            runCatching {
                http.newCall(Request.Builder().url(url).build()).execute().use { r ->
                    val text = if (r.isSuccessful) r.body.string() else return@use
                    if (text.startsWith("[Adblock") && text.length > 100_000) File(dir, f.name + ".new").apply { writeText(text) }.renameTo(f)
                }
            }
        }
        if (kept.any { it.isFile }) load(kept.filter { it.isFile })
    }

    private fun load(files: List<File>) { rules = read(SEED.map { "||$it^" }.asSequence() + files.asSequence().flatMap { it.readLines() }) }

    companion object {
        private val LISTS = listOf("https://easylist.to/easylist/easylist.txt", "https://easylist.to/easylist/easyprivacy.txt")
        private val SEED = listOf("doubleclick.net", "googlesyndication.com", "googleadservices.com", "google-analytics.com", "googletagmanager.com", "adnxs.com", "scorecardresearch.com", "outbrain.com", "taboola.com", "popads.net", "popcash.net", "propellerads.com", "exoclick.com", "juicyads.com", "adsterra.com")
        private val HOST = Regex("""^(@@)?\|\|([a-z0-9][a-z0-9.-]*\.[a-z0-9-]{2,})\^?(?:\$([a-z0-9,~_-]+))?$""")

        /** Rules for whole hosts; anything with a path, a wildcard or a condition we don't keep is left out. */
        fun read(lines: Sequence<String>): Rules {
            val always = HashSet<Long>()
            val others = HashSet<Long>()
            val never = HashSet<Long>()
            val windows = HashSet<Long>()
            lines.forEach { l ->
                val m = HOST.find(l) ?: return@forEach
                val options = m.groupValues[3].split(',').filter { it.isNotEmpty() && it != "all" }
                val h = hash(m.groupValues[2])
                when {
                    m.groupValues[1].isNotEmpty() -> if (options.isEmpty() || options == listOf("document")) never += h
                    options.isEmpty() -> always += h
                    options == listOf("third-party") -> others += h
                    "popup" in options && options.all { it == "popup" || it == "third-party" } -> windows += h
                }
            }
            fun sorted(s: Set<Long>) = s.toLongArray().also { it.sort() }
            return Rules(sorted(always), sorted(others), sorted(never), sorted(windows))
        }

        internal fun hash(s: String): Long { var h = -0x340d631b7bdddcdbL; for (c in s) { h = h xor c.code.toLong(); h *= 0x100000001b3L }; return h }

        /** "video.shop.example.co.uk" belongs to "example.co.uk". */
        fun site(host: String): String {
            val p = host.split('.')
            val n = if (p.size > 2 && p.last().length == 2 && p[p.size - 2].length <= 3) 3 else 2
            return p.takeLast(n).joinToString(".")
        }
    }
}
