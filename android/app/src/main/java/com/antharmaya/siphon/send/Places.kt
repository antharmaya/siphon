package com.antharmaya.siphon.send

import com.antharmaya.siphon.R
import com.antharmaya.siphon.model.say
import java.io.IOException
import java.io.InputStream
import kotlinx.serialization.Serializable
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.RequestBody
import okio.BufferedSink

/**
 * Somewhere of the person's own that this phone can send files to by itself: no account with us and no
 * machine in between. [secret] is stored locked (see [Secrets]).
 */
@Serializable
data class OwnPlace(
    val id: String,
    val kind: String,
    val name: String,
    /** WebDAV: the folder's address. S3: the endpoint. A folder: Android's address for it. */
    val address: String,
    val user: String = "",
    val secret: String = "",
    val bucket: String = "",
    /** The folder inside it that files go to. */
    val folder: String = "Siphon",
    /** Send a copy of everything that is downloaded. */
    val always: Boolean = false,
) {
    companion object {
        const val DAV = "webdav"
        const val S3 = "s3"
        const val FOLDER = "folder"
    }
}

/** One file to send. [open] can be called again when a part has to be sent twice. */
class Outgoing(val name: String, val size: Long, val mime: String, val open: () -> InputStream)

/** Carries files to a place. */
interface Carrier {
    /** Is the place there, and does it let us in? Throws with words a person can use. */
    fun check()

    /** Sends one file and gives the name it has there. The same file already there counts as sent. */
    fun send(file: Outgoing, stop: () -> Boolean, sent: (Long) -> Unit): String
}

/** Thrown with words a person can act on. */
class PlaceRefused(message: String) : IOException(message)

internal object Names {
    /** "a.mp4", "a (2).mp4", "a (3).mp4"… */
    fun next(name: String, n: Int): String = if (n <= 1) name else name.substringBeforeLast('.', name).let { b -> "$b ($n)" + if (b == name) "" else "." + name.substringAfterLast('.') }
}

/** [length] bytes of a file from [from] on, counted as they leave. */
internal class Piece(private val file: Outgoing, private val from: Long, private val length: Long, private val stop: () -> Boolean, private val sent: (Long) -> Unit) : RequestBody() {
    override fun contentType() = file.mime.toMediaTypeOrNull()
    override fun contentLength() = length
    override fun writeTo(sink: BufferedSink) {
        file.open().use { s ->
            var skip = from
            while (skip > 0) { val n = s.skip(skip); if (n > 0) skip -= n else if (s.read() >= 0) skip-- else throw IOException(say(R.string.file_shorter, file.name)) }
            val buf = ByteArray(64 * 1024)
            var left = length
            while (left > 0) {
                if (stop()) throw InterruptedException("Paused or cancelled")
                val n = s.read(buf, 0, minOf(left, buf.size.toLong()).toInt())
                if (n < 0) throw IOException(say(R.string.file_shorter, file.name))
                sink.write(buf, 0, n)
                left -= n
                sent(n.toLong())
            }
        }
    }
}

/** Tries [what] again after a dropped connection, not after a refusal. */
internal fun <T> again(times: Int = 3, stop: () -> Boolean, what: () -> T): T {
    var last: IOException? = null
    repeat(times) { n ->
        if (stop()) throw InterruptedException("Paused or cancelled")
        try { return what() } catch (e: PlaceRefused) { throw e } catch (e: IOException) { if (stop()) throw InterruptedException("Paused or cancelled"); last = e; Thread.sleep(800L * (n + 1)) }
    }
    throw last!!
}

internal fun sendingClient(http: OkHttpClient): OkHttpClient = http.newBuilder().writeTimeout(60, java.util.concurrent.TimeUnit.SECONDS).readTimeout(120, java.util.concurrent.TimeUnit.SECONDS).callTimeout(0, java.util.concurrent.TimeUnit.SECONDS).build()
