package com.antharmaya.siphon.engine.open

import com.antharmaya.siphon.R
import com.antharmaya.siphon.model.say
import com.antharmaya.siphon.engine.Asked
import com.antharmaya.siphon.engine.SegmentedDownloader
import java.io.File
import java.io.IOException

/**
 * Brings the pieces of a post into a folder, one after another. A finished piece has its place in the post in
 * front of its name, so a job that was paused or cut off carries on with the ones still missing.
 */
class OpenFetch(private val segmented: SegmentedDownloader) {

    /**
     * Returns how many pieces the site no longer has: those are left out. Anything else that keeps a piece
     * from coming, like a lost connection, is thrown once the others are here: a post with holes isn't done.
     */
    fun fetch(pieces: List<OpenPiece>, dir: File, page: String, isCancelled: () -> Boolean = { false }, onLog: (String) -> Unit = {}, onProgress: (Int, SegmentedDownloader.Progress) -> Unit = { _, _ -> }): Int {
        dir.mkdirs()
        var gone = 0
        var why: IOException? = null
        pieces.forEachIndexed { i, piece ->
            if (isCancelled()) throw InterruptedException("Paused or cancelled")
            val done = File(dir, "${(i + 1).toString().padStart(4, '0')} ${piece.name}")
            if (done.isFile) return@forEachIndexed
            val part = File(dir, "$i.part")
            onLog("${i + 1}/${pieces.size}: ${piece.name}")
            try {
                segmented.download(piece.url, part, mapOf("Referer" to page), isCancelled, Asked(page)) { onProgress(i, it) }
                if (!part.renameTo(done)) throw IOException(say(R.string.err_keep, piece.name))
                SegmentedDownloader.stateFile(part).delete()
            } catch (e: IOException) {
                val refused = (e as? SegmentedDownloader.HttpStatus)?.code in GONE
                if (refused) { gone++; part.delete(); SegmentedDownloader.stateFile(part).delete() } else why = why ?: e
                onLog("${piece.name} didn't come: ${e.message}")
            }
        }
        why?.let { throw it }
        if (gone == pieces.size) throw IOException(if (gone == 0) say(R.string.err_post_empty) else "HTTP 404: the site no longer has this post's files")
        return gone
    }

    companion object {
        private val GONE = setOf(401, 403, 404, 410)

        /** The name a fetched piece is saved under. */
        fun nameOf(file: File): String = file.name.substringAfter(' ')
    }
}
