package com.antharmaya.siphon.bench

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.TrafficStats
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Process
import android.os.SystemClock
import com.antharmaya.siphon.BuildConfig
import com.antharmaya.siphon.SiphonApp
import com.antharmaya.siphon.engine.WhyClosed
import com.antharmaya.siphon.model.FailureReason
import com.antharmaya.siphon.model.GrabOptions
import com.antharmaya.siphon.model.JobWords
import com.antharmaya.siphon.model.LinkLook
import com.antharmaya.siphon.model.Picks
import com.antharmaya.siphon.model.Quick
import com.antharmaya.siphon.model.UnifiedJob
import com.antharmaya.siphon.model.detail
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.time.Instant

/**
 * Goes through a list of links the way a person does: look, one tap, wait. What came is checked and then removed from
 * Downloads. Everything is written down after each link, so a run that is cut off goes on where it was, and the app
 * going down is itself a result.
 */
object BenchRun {
    data class State(val running: Boolean = false, val at: Int = 0, val of: Int = 0, val now: String = "", val results: List<BenchResult> = emptyList())

    val state = MutableStateFlow(State())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null

    fun dir(c: Context) = File(c.getExternalFilesDir(null) ?: c.filesDir, "bench").apply { mkdirs() }
    fun links(c: Context) = File(dir(c), "links.txt")
    fun results(c: Context) = File(dir(c), "results.jsonl")
    fun phone(c: Context) = File(dir(c), "phone.json")
    private fun at(c: Context) = File(dir(c), "at.txt")
    private fun done(c: Context) = File(dir(c), "done")

    /** What is to be sent: the phone, then a line for each link. */
    fun report(c: Context): String = listOf(phone(c), results(c)).filter { it.isFile }.joinToString("\n") { it.readText().trim() }

    fun stop() { job?.cancel(); state.value = state.value.copy(running = false) }

    /** [fresh]: from the first link; otherwise where it was. */
    @Synchronized
    fun start(app: SiphonApp, fresh: Boolean) {
        if (state.value.running && !fresh) return
        val before = job
        val all = links(app).takeIf { it.isFile }?.let { Bench.links(it.readText()) }.orEmpty()
        if (all.isEmpty()) return
        if (fresh) listOf(results(app), at(app), done(app)).forEach { it.delete() }
        if (fresh || !phone(app).isFile) phone(app).writeText(Bench.json.encodeToString(BenchPhone.serializer(), BenchPhone(BuildConfig.VERSION_NAME, "${Build.MANUFACTURER} ${Build.MODEL}", "${Build.VERSION.RELEASE} ${Build.DISPLAY}", Instant.now().toString(), all.size)))
        val had = results(app).takeIf { it.isFile }?.readLines()?.mapNotNull { runCatching { Bench.json.decodeFromString(BenchResult.serializer(), it) }.getOrNull() }.orEmpty().toMutableList()
        fun note(r: BenchResult) { had += r; results(app).appendText(Bench.json.encodeToString(BenchResult.serializer(), r) + "\n") }
        // It was in the middle of one when the app went down.
        at(app).takeIf { it.isFile }?.readText()?.toIntOrNull()?.let { n -> if (had.none { it.n == n }) all.getOrNull(n)?.let { note(BenchResult(n, it, "app_closed", error = WhyClosed(app).last(0)?.text.orEmpty().take(3_000), net = net(app))) } }
        state.value = State(true, had.size, all.size, results = had.toList())
        job = scope.launch {
            before?.cancelAndJoin()
            state.value = state.value.copy(running = true)
            try {
                app.repository.state.value.jobs.forEach { app.repository.deleteJob(it) }
                all.forEachIndexed { n, link ->
                    if (had.any { it.n == n }) return@forEachIndexed
                    at(app).writeText("$n")
                    state.value = state.value.copy(at = n, now = link.url)
                    note(runCatching { one(app, n, link) }.getOrElse { if (it is kotlinx.coroutines.CancellationException) throw it; BenchResult(n, link, "harness_broke", error = "$it") })
                    state.value = state.value.copy(results = had.toList())
                    delay(1_500)
                }
                at(app).delete(); done(app).writeText(Instant.now().toString())
            } finally { state.value = state.value.copy(running = false, now = "") }
        }
    }

    private suspend fun one(app: SiphonApp, n: Int, link: BenchLink): BenchResult {
        val repo = app.repository
        val battery = app.getSystemService(BatteryManager::class.java)
        fun charge() = battery?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)?.takeIf { it > 0 }?.toLong()
        fun net() = TrafficStats.getUidRxBytes(Process.myUid())
        val net0 = net(); val charge0 = charge(); val began = SystemClock.elapsedRealtime()
        fun since() = SystemClock.elapsedRealtime() - began
        val base = GrabOptions(link.url, preset = repo.prefs.defaultPreset, audioOnly = link.audio, id = repo.newJobId())

        val lookId = "bench-$n"
        val look = withTimeoutOrNull(120_000) { repo.look(link.url, emptyMap(), lookId) } ?: LinkLook.Unknown.also { repo.cancelLook(lookId) }
        val lookMs = since()
        val seen = seen(look)
        fun result(outcome: String, job: UnifiedJob? = null, w: Watcher? = null) = BenchResult(
            n, link, outcome, seen, lookMs, w?.firstByte, engine = job?.chosen?.source.orEmpty(), tried = job?.tried?.map { "${it.first}: ${it.second}" }.orEmpty(),
            reason = if (job?.status == "error") FailureReason.plain(job.error, job.tried) else (look as? LinkLook.Gone)?.why.orEmpty(), error = job?.error.orEmpty(),
            said = w?.lines.orEmpty(), stillMs = w?.stillMs ?: 0, untrue = w?.untrue.orEmpty(), netBytes = net() - net0,
            batteryUah = charge0?.let { c -> charge()?.let { c - it } }, net = net(app),
        )

        val q = Quick.of(link.url, look, base, link.audio)
        val many = look as? LinkLook.Collection
        val options = when {
            many?.pieceOf == Picks.TORRENT -> base.copy(url = many.link ?: link.url, title = many.title, formatSelector = Picks.tag(Picks.TORRENT, link.pick?.let { listOf(it) }))
            look is LinkLook.Gone -> return result(Bench.outcome(link, "error", 0, emptyList(), null, look.why, false))
            // A page of words: the one tap keeps it, as the person picked.
            q.keeps -> q.options!!.copy(formatSelector = Picks.keep(link.keep ?: Quick.KEEP_PDF))
            look == LinkLook.Empty -> return result(Bench.outcome(link, "error", 0, emptyList(), null, "Nothing to download here", false))
            look == LinkLook.Locked -> return result(Bench.outcome(link, "error", 0, emptyList(), null, "sign in", true))
            q.options == null -> return result("asked_to_choose")
            else -> q.options.copy(section = link.section)
        }
        // Of a list one is enough: the rest goes the same way.
        val group = q.group?.takeIf { it.entries.size > 1 || look !is LinkLook.File }
        val tap = SystemClock.elapsedRealtime(); val netTap = net()
        fun sinceTap() = SystemClock.elapsedRealtime() - tap
        if (group != null) repo.submitGroup(options, group.copy(entries = group.entries.take(1)), rememberChoices = false) else repo.submitGrab(options, rememberChoices = false)
        val job0 = withTimeoutOrNull(5_000) { repo.state.first { s -> s.jobs.isNotEmpty() }.jobs.first() } ?: return result("harness_broke")
        val w = Watcher()
        var j: UnifiedJob = job0
        var finished = false
        while (true) {
            j = repo.state.value.jobs.firstOrNull { it.id == job0.id } ?: break
            val words = JobWords.of(j)
            w.see(sinceTap(), words.text, JobWords.detail(j, sinceTap() / 1000), j.stage, j.progress?.done ?: if ((j.progress?.percent ?: 0.0) > 0) 1 else 0, net() - netTap)
            if (j.status == "done" || j.status == "error") break
            if (link.live != null && !finished && (w.firstByte?.let { sinceTap() - it } ?: 0) > link.live * 1000) { finished = true; repo.finishJob(j) }
            if (sinceTap() > link.limit * 1000L) break
            delay(200)
        }
        val ms = sinceTap()
        w.end(ms)
        val over = j.status != "done" && j.status != "error"
        val files = j.savedFiles
        val played = files.filter { it.mimeType.startsWith("video/") || it.mimeType.startsWith("audio/") }.map { plays(app, it.uri) }
        val door = FailureReason.needsSignIn(j.error)
        val r = result(Bench.outcome(link, if (over) "timeout" else j.status, files.size, files.map { it.mimeType }, played.takeIf { it.isNotEmpty() }?.all { it != null }, if (j.status == "error") FailureReason.plain(j.error, j.tried) else "", door), j, w)
            .copy(doneMs = ms.takeIf { j.status == "done" }, bytes = files.sumOf { it.sizeBytes ?: 0 }, files = files.size, media = played.filterNotNull().joinToString(", "))
        if (link.leave) return r
        repo.deleteJob(j)
        files.forEach { f -> if (f.uri.startsWith("content")) runCatching { app.contentResolver.delete(Uri.parse(f.uri), null, null) } }
        return r
    }

    private fun seen(l: LinkLook): String = when (l) {
        is LinkLook.File -> "file"; is LinkLook.Single -> if (l.live) "live" else if (l.sound) "track" else "video"
        is LinkLook.Post -> "post of ${l.pieces.size}"; is LinkLook.Collection -> "${l.entries.size} ${l.noun}"
        is LinkLook.Offer -> l.options.joinToString("+") { it.kind.name.lowercase() }; is LinkLook.Gone -> "gone"
        LinkLook.Locked -> "door"; LinkLook.Empty -> "empty"; LinkLook.Doubted -> "doubted"; else -> "unknown"
    }

    /** "1920x1080 12.3 s" when it can be opened; null when it can't. */
    private fun plays(c: Context, uri: String): String? = runCatching {
        val m = MediaMetadataRetriever()
        try {
            m.setDataSource(c, Uri.parse(uri))
            fun of(k: Int) = m.extractMetadata(k)
            val s = (of(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLong() ?: 0) / 1000.0
            if (s <= 0) null else listOfNotNull(of(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.let { "${it}x${of(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)}" }, "$s s").joinToString(" ")
        } finally { m.release() }
    }.getOrNull()

    private fun net(c: Context): String {
        val cm = c.getSystemService(ConnectivityManager::class.java) ?: return "?"
        val n = cm.getNetworkCapabilities(cm.activeNetwork) ?: return "none"
        val six = cm.getLinkProperties(cm.activeNetwork)?.linkAddresses.orEmpty().any { it.address is java.net.Inet6Address && !it.address.isLinkLocalAddress }
        return (if (n.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) "wifi" else if (n.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) "mobile" else "other") + if (six) "+ipv6" else ""
    }
}
