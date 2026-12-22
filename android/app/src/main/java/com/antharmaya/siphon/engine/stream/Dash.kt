package com.antharmaya.siphon.engine.stream

import org.w3c.dom.Element
import org.xml.sax.InputSource
import java.io.StringReader
import java.time.OffsetDateTime
import java.time.ZoneOffset
import javax.xml.parsers.DocumentBuilderFactory

/** MPEG-DASH manifests (ISO/IEC 23009-1), read the way the DASH Industry Forum's public guidelines describe. */
object Dash {
    private class Rep(val el: Element, val set: Element, val period: Period, val base: String, val q: Quality, val sound: Boolean, val mime: String) { val id: String get() = el.getAttribute("id"); val webm get() = "webm" in mime }
    private class Period(val el: Element, val start: Double, val end: Double?, val base: String)
    private class Manifest(val mpd: Element, val periods: List<Period>, val live: Boolean, val now: Double, val length: Double?)

    fun open(first: Fetched, want: Want, lists: Lists): Stream {
        val m = manifest(first)
        val reps = reps(m.periods.lastOrNull { p -> !m.live || p.start <= m.now } ?: throw NotOurs("The manifest names no stream"))
        val pictures = reps.filter { !it.sound }
        val sounds = reps.filter { it.sound }
        val picture = if (want.soundOnly && sounds.isNotEmpty()) null else want.best(pictures.filter { main(it) }.ifEmpty { pictures }) { it.q }
        // The first language's, that phones play, in the picture's own kind of file: then nothing has to give when they are joined.
        val sound = sounds.filter { main(it) }.ifEmpty { sounds }.let { s -> val lang = s.firstOrNull()?.set?.getAttribute("lang"); s.filter { it.set.getAttribute("lang") == lang } }
            .maxWithOrNull(compareBy({ s -> !SURROUND.containsMatchIn(s.q.codecs.orEmpty()) }, { s -> s.webm == (picture?.webm ?: false) }, { it.q.bits }))
        val chosen = listOfNotNull(picture, sound).ifEmpty { throw NotOurs("The manifest names no stream") }
        chosen.forEach { if (locked(it)) throw Protected() }
        val shared = Shared(m, first.url, lists)
        return Stream(chosen.map { r -> Part(r, shared).let { p -> Track(r.sound, r.mime, false, p::read) } }, m.live, m.length.takeUnless { m.live }, picture?.q?.height)
    }

    /** The manifest every track reads from: asked for once when several want it at the same moment. */
    private class Shared(private var now: Manifest, private var url: String, private val lists: Lists) {
        private val seen = mutableSetOf<Part>()
        @Synchronized fun next(who: Part): Manifest {
            if (!seen.add(who)) { now = lists.get(url).let { url = it.url; manifest(it) }; seen.clear(); seen += who }
            return now
        }
    }

    private class Part(private val like: Rep, private val shared: Shared) {
        private var from: Long? = null
        fun read(after: Long?): Reading {
            val m = shared.next(this)
            val all = m.periods.filter { !m.live || it.start <= m.now }.flatMap { p ->
                // Each chapter names its own qualities: the same one, or the nearest to it.
                val of = reps(p).filter { it.sound == like.sound }
                val r = of.firstOrNull { it.id == like.id && it.id.isNotEmpty() } ?: of.minByOrNull { Math.abs((it.q.height ?: 0) - (like.q.height ?: 0)) * 1e9 + Math.abs(it.q.bits - like.q.bits) }
                if (r == null) emptyList() else { if (locked(r)) throw Protected(); pieces(r, m) }
            }
            if (all.size > MOST_PIECES) throw NotOurs("The manifest has no end")
            if (from == null) from = if (!m.live) Long.MIN_VALUE else after ?: all.takeLast(3).firstOrNull()?.key ?: Long.MIN_VALUE
            val often = seconds(m.mpd.getAttribute("minimumUpdatePeriod")) ?: 0.0
            return Reading(all.filter { it.key >= from!! }, !m.live, maxOf(often, all.lastOrNull()?.seconds ?: 2.0).coerceIn(1.0, 30.0))
        }
    }

    private fun manifest(got: Fetched): Manifest {
        if (got.text.contains("<!DOCTYPE", true) || got.text.contains("<!ENTITY", true)) throw NotOurs("The manifest isn't one")
        val mpd = try { DocumentBuilderFactory.newInstance().apply { isNamespaceAware = false }.newDocumentBuilder().apply { setErrorHandler(null) }.parse(InputSource(StringReader(got.text.removePrefix("\uFEFF").trimStart()))).documentElement } catch (e: Exception) { throw NotOurs("The manifest can't be read") }
        if (mpd.tag != "MPD") throw NotOurs("The manifest isn't one")
        val live = mpd.getAttribute("type") == "dynamic"
        val length = seconds(mpd.getAttribute("mediaPresentationDuration"))
        val began = time(mpd.getAttribute("availabilityStartTime")) ?: 0.0
        val base = base(got.url, mpd)
        var at = 0.0
        val els = mpd.kids("Period")
        if (els.any { it.hasAttribute("xlink:href") }) throw NotOurs("The manifest is in pieces")
        val periods = els.mapIndexed { i, p ->
            val start = seconds(p.getAttribute("start")) ?: at
            val end = seconds(p.getAttribute("duration"))?.let { start + it } ?: els.getOrNull(i + 1)?.let { seconds(it.getAttribute("start")) } ?: length
            at = end ?: start
            Period(p, start, end, base(base, p))
        }
        return Manifest(mpd, periods, live, got.now / 1000.0 - began, length ?: periods.lastOrNull()?.end)
    }

    private fun reps(p: Period): List<Rep> = p.el.kids("AdaptationSet").flatMap { set ->
        val at = base(p.base, set)
        set.kids("Representation").mapNotNull { r ->
            fun a(n: String) = r.getAttribute(n).ifEmpty { set.getAttribute(n) }
            val mime = a("mimeType").ifEmpty { set.getAttribute("contentType").let { if (it.isEmpty()) "" else "$it/mp4" } }
            val codecs = a("codecs").ifEmpty { null }
            val sound = mime.startsWith("audio") || set.getAttribute("contentType") == "audio"
            if (!sound && !mime.startsWith("video")) return@mapNotNull null
            val hdr = (set.kids("EssentialProperty") + set.kids("SupplementalProperty") + r.kids("SupplementalProperty")).any { it.getAttribute("schemeIdUri").endsWith("TransferCharacteristics") && it.getAttribute("value") in setOf("16", "18") }
            Rep(r, set, p, base(at, r), Quality(a("height").toIntOrNull(), r.getAttribute("bandwidth").toLongOrNull() ?: 0, codecs, hdr), sound, if (codecs == null) mime else "$mime; codecs=\"$codecs\"")
        }
    }

    /** Not a commentary, a sign-language picture or a strip of stills for the seek bar. */
    private fun main(r: Rep): Boolean {
        val roles = r.set.kids("Role").map { it.getAttribute("value") }
        return (roles.isEmpty() || "main" in roles) && r.set.kids("EssentialProperty").none { it.getAttribute("schemeIdUri").contains("trickmode") || it.getAttribute("schemeIdUri").contains("thumbnail") }
    }

    private fun locked(r: Rep) = r.set.kids("ContentProtection").isNotEmpty() || r.el.kids("ContentProtection").isNotEmpty()

    private fun pieces(r: Rep, m: Manifest): List<Piece> {
        val levels = listOf(r.el, r.set, r.period.el)
        levels.mapNotNull { it.kids("SegmentTemplate").firstOrNull() }.takeIf { it.isNotEmpty() }?.let { return template(r, m, it) }
        levels.mapNotNull { it.kids("SegmentList").firstOrNull() }.takeIf { it.isNotEmpty() }?.let { return list(r, it) }
        // The whole track is one file.
        if (m.live) throw NotOurs("The manifest names no pieces")
        val base = levels.firstNotNullOfOrNull { it.kids("SegmentBase").firstOrNull() }
        val shift = r.period.start - (base?.getAttribute("presentationTimeOffset")?.toDoubleOrNull() ?: 0.0) / (base?.getAttribute("timescale")?.toDoubleOrNull() ?: 1.0)
        return listOf(Piece(key(r.period.start), Place(r.base), (r.period.end ?: m.length ?: 0.0) - r.period.start, shift = shift))
    }

    /** What a piece is called for by: the nearest level that says it. */
    private fun List<Element>.say(name: String) = firstOrNull { it.hasAttribute(name) }?.getAttribute(name)
    private fun key(at: Double) = Math.round(at * 1000)

    private fun template(r: Rep, m: Manifest, t: List<Element>): List<Piece> {
        val scale = t.say("timescale")?.toDoubleOrNull()?.takeIf { it > 0 } ?: 1.0
        val offset = t.say("presentationTimeOffset")?.toLongOrNull() ?: 0
        val first = t.say("startNumber")?.toLongOrNull() ?: 1
        val media = t.say("media") ?: throw NotOurs("The manifest names no pieces")
        val shift = r.period.start - offset / scale
        val head = t.say("initialization")?.let { Place(link(r.base, fill(it, r, null, null))) } ?: t.firstNotNullOfOrNull { it.kids("Initialization").firstOrNull() }?.let { place(r.base, it.getAttribute("sourceURL"), it.getAttribute("range")) }
        fun piece(n: Long, time: Long, long: Long) = (time / scale + shift).let { at -> Piece(key(at), Place(link(r.base, fill(media, r, n, time))), long / scale, head, shift) }
        val until = r.period.end?.let { Math.round((it - r.period.start) * scale) + offset }
        val lines = t.firstNotNullOfOrNull { it.kids("SegmentTimeline").firstOrNull() }?.kids("S")
        val out = mutableListOf<Piece>()
        if (lines != null) {
            var time = offset; var n = first
            lines.forEachIndexed { i, s ->
                s.getAttribute("t").toLongOrNull()?.let { time = it }
                val long = s.getAttribute("d").toLongOrNull()?.takeIf { it > 0 } ?: throw NotOurs("The manifest has a piece without a length")
                val more = s.getAttribute("r").toLongOrNull() ?: 0
                val stop = if (more >= 0) time + long * (more + 1) else lines.getOrNull(i + 1)?.getAttribute("t")?.toLongOrNull() ?: until ?: Math.round((m.now - r.period.start) * scale + offset)
                while (time < stop) { if (out.size > MOST_PIECES) throw NotOurs("The manifest has no end"); out += piece(n++, time, long); time += long }
            }
            return out
        }
        val long = t.say("duration")?.toLongOrNull()?.takeIf { it > 0 } ?: throw NotOurs("The manifest has pieces without a length")
        val whole = until?.let { Math.ceil((it - offset).toDouble() / long - 1e-6).toLong() }
        val last = t.say("endNumber")?.toLongOrNull()?.let { it - first + 1 }
        // Live: what the server's own clock says is finished by now. Only the newest are of use.
        val ready = if (m.live) Math.floor((m.now - r.period.start) * scale / long).toLong() else Long.MAX_VALUE
        val stop = listOfNotNull(whole, last, ready.takeIf { m.live }).minOrNull() ?: throw NotOurs("The manifest has no end")
        val kept = (seconds(m.mpd.getAttribute("timeShiftBufferDepth")) ?: 600.0).coerceIn(30.0, 600.0)
        val start = if (m.live) maxOf(0, stop - (kept * scale / long).toLong()) else 0
        if (stop - start > MOST_PIECES) throw NotOurs("The manifest has no end")
        for (i in start until stop) out += piece(first + i, i * long + offset, if (whole != null && i == whole - 1) (until - offset) - i * long else long)
        return out
    }

    private fun list(r: Rep, l: List<Element>): List<Piece> {
        val scale = l.say("timescale")?.toDoubleOrNull()?.takeIf { it > 0 } ?: 1.0
        val long = (l.say("duration")?.toDoubleOrNull() ?: throw NotOurs("The manifest has pieces without a length")) / scale
        val shift = r.period.start - (l.say("presentationTimeOffset")?.toDoubleOrNull() ?: 0.0) / scale
        val head = l.firstNotNullOfOrNull { it.kids("Initialization").firstOrNull() }?.let { place(r.base, it.getAttribute("sourceURL"), it.getAttribute("range")) }
        return l.first { it.kids("SegmentURL").isNotEmpty() || it === l.last() }.kids("SegmentURL").mapIndexed { i, u -> Piece(key(r.period.start + i * long), place(r.base, u.getAttribute("media"), u.getAttribute("mediaRange")), long, head, shift) }
    }

    private fun place(base: String, ref: String, range: String): Place {
        val at = if (ref.isEmpty()) base else link(base, ref)
        val (a, b) = range.split('-').map { it.trim().toLongOrNull() }.let { (it.getOrNull(0) ?: return Place(at)) to (it.getOrNull(1) ?: return Place(at)) }
        if (b < a) throw NotOurs("The manifest has a range that makes no sense")
        return Place(at, a, b - a + 1)
    }

    private val NAMED = Regex("""\$(?:(RepresentationID|Number|Time|Bandwidth)(?:%0(\d{1,2})d)?)?\$""")
    private fun fill(s: String, r: Rep, number: Long?, time: Long?) = NAMED.replace(s) { g ->
        fun wide(n: Long?) = (n ?: throw NotOurs("The manifest leaves a name open")).toString().padStart(g.groupValues[2].toIntOrNull() ?: 1, '0')
        when (g.groupValues[1]) { "" -> "$"; "RepresentationID" -> r.id; "Number" -> wide(number); "Time" -> wide(time); else -> wide(r.q.bits) }
    }

    private fun base(from: String, el: Element): String = el.kids("BaseURL").firstOrNull()?.textContent?.trim()?.takeIf { it.isNotEmpty() }?.let { link(from, it) } ?: from
    private val Element.tag: String get() = tagName.substringAfter(':')
    private fun Element.kids(name: String): List<Element> { val n = childNodes; return (0 until n.length).mapNotNull { n.item(it) as? Element }.filter { it.tag == name } }

    private val LONG = Regex("""^P(?:(\d+)Y)?(?:(\d+)M)?(?:(\d+)D)?(?:T(?:(\d+)H)?(?:(\d+)M)?(?:([0-9.]+)S)?)?$""")
    internal fun seconds(s: String?): Double? {
        val g = LONG.find(s?.trim().orEmpty())?.groupValues?.drop(1)?.map { it.toDoubleOrNull() ?: 0.0 } ?: return null
        return listOf(31_536_000.0, 2_592_000.0, 86_400.0, 3_600.0, 60.0, 1.0).zip(g) { a, b -> a * b }.sum()
    }
    private fun time(s: String): Double? = runCatching { OffsetDateTime.parse(if (Regex("(Z|[+-]\\d\\d:?\\d\\d)$").containsMatchIn(s)) s else "${s}Z").withOffsetSameInstant(ZoneOffset.UTC).let { it.toEpochSecond() + it.nano / 1e9 } }.getOrNull()
}
