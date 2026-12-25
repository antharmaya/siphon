package com.antharmaya.siphon.data

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * A locked copy of the folder below: one file that survives Siphon being uninstalled, and that only the folder's key
 * opens. The key is the picture's own bytes, so the copy can be kept anywhere (a cloud, a computer, a card) and still
 * means nothing to whoever finds it.
 *
 * Layout: MAGIC, a random salt and nonce prefix, a check that tells a wrong key from a damaged file, then the contents
 * sealed in pieces of at most [PIECE] bytes with AES-256-GCM. Each piece is bound to its place and to whether it is the
 * last, so pieces can't be dropped, swapped or cut off unseen, and a film of any size never has to fit in memory.
 * Inside: one entry per file (its name, album, date and the note of where it lived), then its bytes; a zero ends it.
 */
object LockedCopy {
    private val MAGIC = "SIPHONL1".toByteArray(Charsets.US_ASCII)
    const val PIECE = 1 shl 20
    private const val TAG_BITS = 128

    class WrongKey : IOException("locked with another key")
    class Broken(why: String, cause: Throwable? = null) : IOException(why, cause)

    /** One file inside a copy. */
    data class Entry(val name: String, val album: String?, val modified: Long, val size: Long, val note: String)

    /** The secret a copy is sealed with: what the key picture is, byte for byte. */
    fun secretOf(picture: InputStream): ByteArray {
        val d = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(64 * 1024)
        while (true) { val n = picture.read(buf); if (n < 0) break; d.update(buf, 0, n) }
        return d.digest()
    }

    private fun hmac(key: ByteArray, data: ByteArray): ByteArray = Mac.getInstance("HmacSHA256").run { init(SecretKeySpec(key, "HmacSHA256")); doFinal(data) }

    private class Keys(secret: ByteArray, salt: ByteArray) {
        private val master = hmac(salt, secret)
        val seal = hmac(master, "seal".toByteArray())
        val check = hmac(master, "check".toByteArray())
    }

    private fun nonce(prefix: ByteArray, n: Long) = ByteBuffer.allocate(12).put(prefix).putInt(n.toInt()).array()
    private fun aad(n: Long, last: Boolean) = ByteBuffer.allocate(9).putLong(n).put(if (last) 1 else 0).array()

    /** Writes [entries] sealed with [secret]; [open] gives each one's bytes, exactly [Entry.size] of them. */
    fun write(out: OutputStream, secret: ByteArray, entries: List<Entry>, open: (Entry) -> InputStream, random: SecureRandom = SecureRandom()) {
        Sealing(out, secret, random).use { s ->
            val d = DataOutputStream(s)
            for (e in entries) {
                d.writeByte(1)
                d.writeUTF(e.name); d.writeUTF(e.album.orEmpty()); d.writeLong(e.modified); d.writeLong(e.size); d.writeUTF(e.note)
                var left = e.size
                open(e).use { input ->
                    val buf = ByteArray(64 * 1024)
                    while (left > 0) {
                        val n = input.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                        if (n < 0) throw IOException("${e.name} ended early")
                        d.write(buf, 0, n); left -= n
                    }
                }
            }
            d.writeByte(0)
            d.flush()
        }
    }

    /** Reads a copy: [take] gets each entry and a stream of exactly its bytes. Throws [WrongKey] or [Broken]. */
    fun read(input: InputStream, secret: ByteArray, take: (Entry, InputStream) -> Unit) {
        Opening(input, secret).use { o ->
            val d = DataInputStream(o)
            try {
                while (true) {
                    when (d.readByte().toInt()) {
                        0 -> break
                        1 -> {}
                        else -> throw Broken("not an entry")
                    }
                    val e = Entry(d.readUTF(), d.readUTF().ifEmpty { null }, d.readLong(), d.readLong(), d.readUTF())
                    if (e.size < 0) throw Broken("size")
                    val part = Part(d, e.size)
                    take(e, part)
                    part.skipRest()
                }
            } catch (e: EOFException) { throw Broken("cut short", e) }
        }
    }

    /** Seals what is written, a piece at a time; the last piece is written when it is closed. */
    private class Sealing(private val out: OutputStream, secret: ByteArray, random: SecureRandom) : OutputStream() {
        private val prefix = ByteArray(8).also(random::nextBytes)
        private val salt = ByteArray(16).also(random::nextBytes)
        private val keys = Keys(secret, salt)
        private val buf = ByteArray(PIECE)
        private var filled = 0
        private var n = 0L
        private var closed = false

        init { out.write(MAGIC); out.write(salt); out.write(prefix); out.write(keys.check) }

        private fun piece(last: Boolean) {
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(keys.seal, "AES"), GCMParameterSpec(TAG_BITS, nonce(prefix, n)))
            c.updateAAD(aad(n, last))
            val sealed = c.doFinal(buf, 0, filled)
            out.write(ByteBuffer.allocate(4).putInt(sealed.size).array()); out.write(sealed)
            n++; filled = 0
        }

        override fun write(b: Int) { if (filled == PIECE) piece(false); buf[filled++] = b.toByte() }
        override fun write(b: ByteArray, off: Int, len: Int) {
            var o = off; var l = len
            while (l > 0) {
                if (filled == PIECE) piece(false)
                val k = minOf(l, PIECE - filled)
                System.arraycopy(b, o, buf, filled, k); filled += k; o += k; l -= k
            }
        }
        override fun close() { if (closed) return; closed = true; piece(true); out.flush(); out.close() }
    }

    /** Opens a sealed copy a piece at a time; ends only at the piece sealed as the last. */
    private class Opening(private val input: InputStream, secret: ByteArray) : InputStream() {
        private val data = DataInputStream(input)
        private val prefix: ByteArray
        private val keys: Keys
        private var piece = ByteArray(0)
        private var at = 0
        private var n = 0L
        private var ended = false

        init {
            try {
                val magic = ByteArray(MAGIC.size).also(data::readFully)
                if (!magic.contentEquals(MAGIC)) throw Broken("not a locked copy")
                val salt = ByteArray(16).also(data::readFully)
                prefix = ByteArray(8).also(data::readFully)
                val check = ByteArray(32).also(data::readFully)
                keys = Keys(secret, salt)
                if (!MessageDigest.isEqual(check, keys.check)) throw WrongKey()
            } catch (e: EOFException) { throw Broken("cut short", e) }
        }

        private fun next(): Boolean {
            if (ended) return false
            val len = try { data.readInt() } catch (e: EOFException) { throw Broken("cut short", e) }
            if (len < 16 || len > PIECE + 16) throw Broken("piece size")
            val sealed = ByteArray(len)
            try { data.readFully(sealed) } catch (e: EOFException) { throw Broken("cut short", e) }
            // Which piece this is, and whether it is the last, is part of what was sealed: try both, the seal says which.
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            piece = listOf(false, true).firstNotNullOfOrNull { last ->
                try {
                    c.init(Cipher.DECRYPT_MODE, SecretKeySpec(keys.seal, "AES"), GCMParameterSpec(TAG_BITS, nonce(prefix, n)))
                    c.updateAAD(aad(n, last))
                    c.doFinal(sealed).also { ended = last }
                } catch (_: GeneralSecurityException) { null }
            } ?: throw Broken("damaged")
            at = 0; n++
            return true
        }

        override fun read(): Int {
            while (at >= piece.size) if (!next()) return -1
            return piece[at++].toInt() and 0xFF
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            while (at >= piece.size) if (!next()) return -1
            val k = minOf(len, piece.size - at)
            System.arraycopy(piece, at, b, off, k); at += k
            return k
        }

        override fun close() = input.close()
    }

    /** Exactly [size] bytes of the stream, and no more. */
    private class Part(input: InputStream, size: Long) : FilterInputStream(input) {
        private var left = size
        override fun read(): Int { if (left <= 0) return -1; val b = super.read(); if (b < 0) throw Broken("cut short"); left--; return b }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (left <= 0) return -1
            val n = super.read(b, off, minOf(len.toLong(), left).toInt())
            if (n < 0) throw Broken("cut short")
            left -= n; return n
        }
        override fun skip(n: Long): Long { val buf = ByteArray(8192); var s = 0L; while (s < n) { val r = read(buf, 0, minOf(buf.size.toLong(), n - s).toInt()); if (r < 0) break; s += r }; return s }
        override fun close() {}
        fun skipRest() { skip(left) }
        override fun available(): Int = 0
        override fun markSupported() = false
    }

    /** For tests: the whole of a stream. */
    internal fun InputStream.all(): ByteArray = ByteArrayOutputStream().also { copyTo(it) }.toByteArray()
}
