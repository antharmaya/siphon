package com.antharmaya.siphon.engine

/**
 * Ways to ask a site that takes this phone for a robot. On mobile data thousands of people share one address, and what
 * one of them did counts against all; the phone's own newer address (IPv6) is its alone. The way that worked last is
 * asked first, for as long as such things last.
 */
class Doors(private val now: () -> Long = System::currentTimeMillis) {
    enum class Way(val args: List<String>) {
        USUAL(emptyList()),
        OWN_ADDRESS(listOf("--force-ipv6")),
        SHARED_ADDRESS(listOf("--force-ipv4")),
    }

    @Volatile private var last: Pair<Way, Long>? = null

    fun order(): List<Way> {
        val first = last?.takeIf { now() - it.second < KEPT_MS }?.first ?: Way.USUAL
        return listOf(first) + Way.entries.filter { it != first }
    }

    fun worked(w: Way) { last = w to now() }

    /**
     * [ask] with one way after the other until the site lets one in. Anything but a robot check is the answer, whatever it
     * is. What the first way met is what is told in the end: a phone without IPv6 only says so of the second.
     */
    fun <T> through(isRobotCheck: (Exception) -> Boolean, stop: () -> Boolean = { false }, onNext: (Way) -> Unit = {}, ask: (Way) -> T): T {
        var met: Exception? = null
        for (w in order()) {
            if (met != null) { if (stop()) break; onNext(w) }
            try { return ask(w).also { worked(w) } } catch (e: InterruptedException) { throw e } catch (e: Exception) {
                if (met == null && !isRobotCheck(e)) throw e
                met = met ?: e
            }
        }
        throw met!!
    }

    /**
     * [through], and when every way met the robot check, one way after each wait: whether a request is doubted is much a
     * matter of chance and of a minute or two, and nobody should have to sit there and press a button for that. Few and
     * further apart, so as not to look like what the site is afraid of. [onWait] hears how many seconds the next one is.
     */
    fun <T> patiently(isRobotCheck: (Exception) -> Boolean, stop: () -> Boolean, onNext: (Way) -> Unit, onWait: (Int) -> Unit, pause: (Long) -> Unit = Thread::sleep, ask: (Way) -> T): T {
        val met = try { return through(isRobotCheck, stop, onNext, ask) } catch (e: InterruptedException) { throw e } catch (e: Exception) { if (stop() || !isRobotCheck(e)) throw e; e }
        val ways = order()
        WAITS.forEachIndexed { n, wait ->
            onWait(wait)
            repeat(wait * 2) { if (stop()) throw InterruptedException("Paused or cancelled"); pause(500) }
            val w = ways[n % ways.size]
            try { return ask(w).also { worked(w) } } catch (e: InterruptedException) { throw e } catch (e: Exception) { if (stop()) throw e }
        }
        throw met
    }

    private companion object { val WAITS = listOf(8, 20, 40, 60, 90); const val KEPT_MS = 30 * 60_000L }
}
