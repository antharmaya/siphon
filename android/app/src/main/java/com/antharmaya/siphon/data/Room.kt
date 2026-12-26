package com.antharmaya.siphon.data

import android.content.Context
import android.net.Uri
import android.os.Environment
import java.security.MessageDigest

/**
 * Making room, offered only when the phone is nearly full: what takes the most, and what was kept twice.
 * Nothing goes without the person picking it; the first of each pair kept twice always stays.
 */
object Room {
    /** Under this much free, or under a tenth of the whole, a phone is nearly full. Android itself speaks up near a tenth. */
    const val LOW = 1_500_000_000L

    fun nearlyFull(free: Long, total: Long): Boolean = total > 0 && free >= 0 && (free < LOW || free * 10 < total)

    /** Free and whole, of where downloads go. */
    fun space(): Pair<Long, Long> = runCatching { Environment.getExternalStorageDirectory().let { it.usableSpace to it.totalSpace } }.getOrDefault(0L to 0L)

    /** Asked again after "Not now" only once three days have passed, or once the room left is half of what it was. */
    fun askAgain(now: Long, freeNow: Long, saidAt: Long, freeThen: Long): Boolean = saidAt == 0L || now - saidAt > 3 * DAY || freeNow * 2 < freeThen

    /**
     * Things kept more than once: the same size, then the same bytes at the start and the end. Each list is one thing,
     * the first kept first; only lists of two or more. [print] is asked only for sizes that came up twice.
     */
    fun twins(items: List<LibraryItem>, print: (LibraryItem) -> String?): List<List<LibraryItem>> =
        items.filter { (it.size ?: 0) > 0 && it.folder == null }.distinctBy { it.uri }.groupBy { it.size }.values.filter { it.size > 1 }
            .flatMap { same -> same.mapNotNull { i -> print(i)?.let { it to i } }.groupBy({ it.first }, { it.second }).values.filter { it.size > 1 } }
            .map { it.sortedBy { i -> i.savedAt } }

    /** What would go to keep one of each: everything but the first. */
    fun extras(twins: List<List<LibraryItem>>): List<LibraryItem> = twins.flatMap { it.drop(1) }

    fun bytes(items: List<LibraryItem>): Long = items.sumOf { it.size ?: 0L }

    /** The first and last 64 KB, with the size: enough to tell two files apart without reading either whole. */
    fun print(context: Context, item: LibraryItem): String? = runCatching {
        val size = item.size ?: return null
        val md = MessageDigest.getInstance("SHA-256")
        context.contentResolver.openFileDescriptor(Uri.parse(item.uri), "r")?.use { pfd ->
            java.io.FileInputStream(pfd.fileDescriptor).channel.use { ch ->
                val part = java.nio.ByteBuffer.allocate(CHUNK)
                fun take(at: Long) { part.clear(); ch.position(at); while (part.hasRemaining() && ch.read(part) > 0) Unit; part.flip(); md.update(part) }
                take(0)
                if (size > CHUNK) take(maxOf(CHUNK.toLong(), size - CHUNK))
            }
        } ?: return null
        md.update(size.toString().toByteArray())
        md.digest().joinToString("") { "%02x".format(it) }
    }.getOrNull()

    /** Byte for byte, the whole of both: asked just before a copy goes, so nothing different is ever taken for a copy. */
    fun whole(context: Context, a: LibraryItem, b: LibraryItem): Boolean = runCatching {
        if (a.size == null || a.size != b.size) return false
        val r = context.contentResolver
        r.openInputStream(Uri.parse(a.uri))!!.buffered(1 shl 16).use { x ->
            r.openInputStream(Uri.parse(b.uri))!!.buffered(1 shl 16).use { y ->
                val p = ByteArray(1 shl 16); val q = ByteArray(1 shl 16)
                while (true) {
                    val n = fill(x, p); val m = fill(y, q)
                    if (n != m) return false
                    if (n <= 0) return true
                    if (!java.util.Arrays.equals(p, 0, n, q, 0, n)) return false
                }
                @Suppress("UNREACHABLE_CODE") true
            }
        }
    }.getOrDefault(false)

    /** Of each list, the ones that are truly the first again, byte for byte. */
    fun trulyExtra(context: Context, twins: List<List<LibraryItem>>): List<LibraryItem> = twins.flatMap { l -> l.drop(1).filter { whole(context, l[0], it) } }

    /** As much as fits, or to the end: a read may stop short, so it is asked again (readNBytes is Android 13 and later). */
    private fun fill(s: java.io.InputStream, b: ByteArray): Int { var n = 0; while (n < b.size) { val r = s.read(b, n, b.size - n); if (r < 0) break; n += r }; return if (n == 0) -1 else n }

    private const val CHUNK = 64 * 1024
    private const val DAY = 24 * 60 * 60 * 1000L
}
