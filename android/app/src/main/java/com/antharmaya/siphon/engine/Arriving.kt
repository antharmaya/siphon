package com.antharmaya.siphon.engine

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import com.antharmaya.siphon.data.LibraryItem
import com.antharmaya.siphon.model.InnerFile
import java.io.File
import java.io.InterruptedIOException
import java.io.RandomAccessFile
import java.util.concurrent.ConcurrentHashMap

/**
 * Files that can be played while they arrive. The player reads one like any other file; where a part isn't here yet,
 * it waits, and that part is fetched before the rest. So the end of a file, where many keep their index, comes at once
 * too, and so does any place someone drags to.
 */
object Arrivals {
    /** [reach]: how many bytes of a file are here in one piece from a place on; asking also puts that place first. */
    private class Job(val dir: File, val reach: (Int, Long) -> Long) { @Volatile var whole = false }

    private val jobs = ConcurrentHashMap<String, Job>()
    private val saved = object : LinkedHashMap<String, String>() { override fun removeEldestEntry(e: MutableMap.MutableEntry<String, String>?) = size > 200 }

    fun begin(job: String, dir: File, reach: (Int, Long) -> Long) { jobs[job] = Job(dir, reach) }
    /** All of it is here; only the place it lies in changes from now on. */
    fun whole(job: String) { jobs[job]?.whole = true }
    /** [path] lies where it will stay. Said before the first place is cleared up. */
    fun saved(job: String, path: String, uri: String) { synchronized(saved) { saved["$job/$path"] = uri } }
    fun end(job: String) { jobs -= job }

    fun item(job: String, f: InnerFile, picture: String?): LibraryItem {
        val name = f.name.substringAfterLast('/')
        val uri = Uri.Builder().scheme(SCHEME).authority("siphon").appendPath(job).appendPath("${f.index}").appendQueryParameter("path", f.path).appendQueryParameter("size", "${f.size}").build()
        return LibraryItem(uri.toString(), name, "", f.size, 0, name.substringBeforeLast('.'), thumb = picture, folder = "")
    }

    fun isOne(uri: String) = uri.startsWith("$SCHEME:")

    /** One file on its way, found again from its address each time: between two reads it may have been saved. */
    internal class Place(uri: Uri) {
        private val job = uri.pathSegments[0]
        private val index = uri.pathSegments[1].toInt()
        private val path = uri.getQueryParameter("path")!!
        val size = uri.getQueryParameter("size")!!.toLong()

        val kept: String? get() = synchronized(saved) { saved["$job/$path"] }
        val runs get() = jobs.containsKey(job)
        val file: File? get() = jobs[job]?.let { File(it.dir, path) }?.takeIf { it.isFile }
        fun reach(at: Long): Long = jobs[job]?.let { if (it.whole) size - at else it.reach(index, at) } ?: 0
    }

    private const val SCHEME = "arriving"
}

/** Reads one file of [Arrivals]; everything else the usual way. */
@OptIn(UnstableApi::class)
class ArrivingSource internal constructor(private val other: DataSource) : BaseDataSource(false) {
    class Factory(context: Context) : DataSource.Factory {
        private val other = DefaultDataSource.Factory(context)
        override fun createDataSource() = ArrivingSource(other.createDataSource())
    }

    private var spec: DataSpec? = null
    private var place: Arrivals.Place? = null
    private var file: RandomAccessFile? = null
    private var elsewhere = false
    private var at = 0L
    private var left = 0L
    private var here = 0L

    override fun open(d: DataSpec): Long {
        spec = d
        if (!Arrivals.isOne(d.uri.toString())) { elsewhere = true; return other.open(d) }
        transferInitializing(d)
        val p = Arrivals.Place(d.uri).also { place = it }
        if (d.position > p.size) throw DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
        at = d.position
        left = if (d.length == C.LENGTH_UNSET.toLong()) p.size - at else minOf(d.length, p.size - at)
        transferStarted(d)
        return left
    }

    override fun read(into: ByteArray, from: Int, length: Int): Int {
        if (length == 0) return 0
        if (elsewhere) return other.read(into, from, length)
        if (left <= 0) return C.RESULT_END_OF_INPUT
        val p = place!!
        val since = System.nanoTime()
        while (true) {
            var missed = false
            if (here > 0) {
                val f = file ?: p.file?.let { runCatching { RandomAccessFile(it, "r") }.getOrNull() }?.also { file = it }
                if (f != null) {
                    f.seek(at)
                    val n = f.read(into, from, minOf(length.toLong(), left, here).toInt())
                    if (n > 0) { at += n; left -= n; here -= n; bytesTransferred(n); return n }
                }
                here = 0
                missed = true // it is being moved, or its last bytes are still on their way to the disk
            }
            // Open already, it can still be read after it was moved away; if not, it is read from where it went.
            val kept = p.kept
            if (kept != null && file == null) { other.open(spec!!.buildUpon().setUri(Uri.parse(kept)).setPosition(at).setLength(left).build()); elsewhere = true; return other.read(into, from, length) }
            if (!p.runs && kept == null && System.nanoTime() - since > GONE_NS) throw DataSourceException("The download stopped", null, PlaybackException.ERROR_CODE_IO_UNSPECIFIED)
            if (!p.runs) { runCatching { file?.close() }; file = null } else here = p.reach(at)
            if (here <= 0 || missed) try { Thread.sleep(150) } catch (_: InterruptedException) { Thread.currentThread().interrupt(); throw InterruptedIOException() }
        }
    }

    override fun getUri(): Uri? = spec?.uri

    override fun close() {
        runCatching { file?.close() }
        file = null; here = 0
        if (elsewhere) { elsewhere = false; other.close() } else if (place != null) transferEnded()
        place = null
    }

    private companion object { const val GONE_NS = 3_000_000_000L }
}
