package com.antharmaya.siphon.send

import com.antharmaya.siphon.R
import com.antharmaya.siphon.model.say
import android.content.Context
import android.net.Uri
import com.antharmaya.siphon.engine.LocalDownloadResult
import com.antharmaya.siphon.model.JobChoice
import com.antharmaya.siphon.model.JobProgress
import com.antharmaya.siphon.model.LocalJobRecord
import com.antharmaya.siphon.model.SiphonFormatters
import java.io.File
import java.io.IOException
import okhttp3.OkHttpClient

/** Runs a send: files this phone has, to a place of the person's own. It shares the queue with downloads. */
class Sender(private val context: Context, private val places: () -> List<OwnPlace>) {
    private val http by lazy { OkHttpClient.Builder().connectTimeout(15, java.util.concurrent.TimeUnit.SECONDS).build() }

    fun carrier(p: OwnPlace, secret: String? = null): Carrier = when (p.kind) {
        OwnPlace.DAV -> DavCarrier(http, p, secret ?: Secrets.open(p.secret))
        OwnPlace.S3 -> S3Carrier(http, p, secret ?: Secrets.open(p.secret))
        else -> FolderCarrier(context, p)
    }

    fun run(job: LocalJobRecord, onStage: (String) -> Unit, onProgress: (JobProgress) -> Unit, onLog: (String) -> Unit, isCancelled: () -> Boolean): LocalDownloadResult {
        val place = places().firstOrNull { it.id == job.sendTo } ?: throw IOException(say(R.string.place_gone))
        onStage("uploading")
        val files = job.sending.map { f -> Outgoing(f.name, sizeOf(f.uri) ?: throw IOException(say(R.string.file_not_here, f.name)), f.mimeType) { context.contentResolver.openInputStream(Uri.parse(f.uri)) ?: throw IOException(say(R.string.file_not_here, f.name)) } }
        val total = files.sumOf { it.size }
        var done = 0L
        var mark = System.nanoTime()
        var before = 0L
        var rate = 0L
        fun tell() {
            val now = System.nanoTime()
            if (now - mark < 500_000_000 && done < total) return
            if (now > mark) rate = ((done - before).coerceAtLeast(0) * 1e9 / (now - mark)).toLong().let { if (rate == 0L) it else (rate * 2 + it) / 3 }
            mark = now
            before = done
            onProgress(JobProgress(done * 100.0 / total.coerceAtLeast(1), if (rate > 0) "${SiphonFormatters.formatBytes(rate)}/s" else null, done, total, if (rate > 0) (total - done).toDouble() / rate else null))
        }
        val carrier = carrier(place)
        files.forEachIndexed { i, f ->
            onLog("${i + 1}/${files.size}: ${f.name} to ${place.name}")
            val name = carrier.send(f, isCancelled) { done += it; tell() }
            if (name != f.name) onLog("Another file had that name, so this one is called $name")
        }
        return LocalDownloadResult(job.title, emptyList(), total, listOf(listOf("send", "${files.size} file(s)")), JobChoice(source = SOURCE, kind = "file", note = place.name))
    }

    private fun sizeOf(uri: String): Long? = Uri.parse(uri).let { u ->
        if (u.scheme == "file") File(u.path.orEmpty()).takeIf { it.isFile }?.length()
        else runCatching { context.contentResolver.openAssetFileDescriptor(u, "r")?.use { it.length.takeIf { n -> n >= 0 } } }.getOrNull()
    }

    companion object { const val SOURCE = "send" }
}
