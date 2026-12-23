package com.antharmaya.siphon.engine

import java.io.IOException
import java.security.MessageDigest

/**
 * What a .torrent file says of itself: its name and its address among people, which is the SHA-1 of the file's "info"
 * part exactly as it is written. Anyone can hand Siphon such a file, so it is read here, in a few careful lines, and not
 * by a large library inside the app.
 */
class TorrentFile private constructor(val id: String, val name: String) {
    companion object {
        /** Null when it isn't a torrent file, or one without the pieces Siphon can check. */
        fun read(bytes: ByteArray): TorrentFile? = try { Reader(bytes).torrent() } catch (_: IOException) { null }
    }

    private class Reader(private val b: ByteArray) {
        private var at = 0

        fun torrent(): TorrentFile? {
            var from = -1; var to = -1
            each { key -> if (key == "info") { from = at; skip(0); to = at } else skip(0) }
            if (from < 0) return null
            at = from
            var name: String? = null; var pieces = 0; var length = false
            each { key -> when (key) { "name" -> name = String(text()); "pieces" -> pieces = text().size; "length", "files" -> { length = true; skip(1) }; else -> skip(1) } }
            if (pieces == 0 || pieces % 20 != 0 || !length) return null
            val sum = MessageDigest.getInstance("SHA-1").apply { update(b, from, to - from) }.digest()
            return TorrentFile(sum.joinToString("") { "%02x".format(it) }, name?.ifBlank { null } ?: "Torrent")
        }

        private fun peek(): Char = if (at < b.size) b[at].toInt().toChar() else throw IOException("cut off")

        private inline fun each(take: (String) -> Unit) {
            if (peek() != 'd') throw IOException("not a list of names")
            at++
            while (peek() != 'e') take(String(text()))
            at++
        }

        private fun number(end: Char): Long {
            val from = at
            while (peek() != end) { if (at - from > 20) throw IOException("not a number"); at++ }
            return String(b, from, at++ - from).toLongOrNull() ?: throw IOException("not a number")
        }

        private fun text(): ByteArray {
            if (!peek().isDigit()) throw IOException("not a text")
            val n = number(':')
            if (n < 0 || n > b.size - at) throw IOException("cut off")
            return b.copyOfRange(at, at + n.toInt()).also { at += n.toInt() }
        }

        private fun skip(deep: Int) {
            if (deep > 60) throw IOException("too deep")
            when (peek()) {
                'i' -> { at++; number('e') }
                'l' -> { at++; while (peek() != 'e') skip(deep + 1); at++ }
                'd' -> { at++; while (peek() != 'e') { text(); skip(deep + 1) }; at++ }
                else -> text()
            }
        }
    }
}
