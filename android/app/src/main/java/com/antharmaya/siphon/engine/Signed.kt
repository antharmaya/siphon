package com.antharmaya.siphon.engine

import com.antharmaya.siphon.R
import com.antharmaya.siphon.model.say
import java.io.IOException
import java.math.BigInteger
import java.security.KeyFactory
import java.security.PublicKey
import java.security.Signature
import java.security.spec.RSAPublicKeySpec
import java.util.Base64

/**
 * A new yt-dlp that failed a check: not signed by its authors, not the file that was published, older than the one
 * here, or not starting on this phone. [message] is the exact reason, for the log; people are shown [SHOWN].
 */
class UpdateRefused(reason: String) : IOException(reason) {
    companion object {
        val SHOWN get() = say(R.string.engines_unsure)
    }
}

/**
 * Makes sure a new yt-dlp comes from yt-dlp's authors. They sign the list of checksums of every release (an OpenPGP
 * signature of a file, RFC 9580, version 4 with RSA); the key that has to have signed it came with the app.
 */
object Signed {
    /** The checksum of [file] in a release's list. Throws unless [signature] is [by]'s, over exactly this list. */
    fun checksum(list: ByteArray, signature: ByteArray, file: String, by: PublicKey = YT_DLP): String {
        if (!isBy(by, signature, list)) throw UpdateRefused("The new yt-dlp isn't signed by its authors")
        return String(list, Charsets.UTF_8).lineSequence().map { it.trim().split(WIDE) }.firstOrNull { it.size == 2 && it[1].removePrefix("*") == file && HASH.matches(it[0]) }?.get(0)
            ?: throw UpdateRefused("No checksum for the new yt-dlp")
    }

    /** Whether version [a] came out before [b]: "2026.12.18.233044" is a date and a time. */
    fun older(a: String, b: String): Boolean {
        val (x, y) = listOf(a, b).map { v -> v.split('.').map { it.toLongOrNull() ?: 0 } }
        return (0 until maxOf(x.size, y.size)).map { (x.getOrElse(it) { 0 }).compareTo(y.getOrElse(it) { 0 }) }.firstOrNull { it != 0 }?.let { it < 0 } ?: false
    }

    /** One good signature by [key] over [data] is enough; anything that can't be read is not one. */
    fun isBy(key: PublicKey, signature: ByteArray, data: ByteArray): Boolean = runCatching { packets(signature).any { good(key, it, data) } }.getOrDefault(false)

    private fun good(key: PublicKey, p: ByteArray, data: ByteArray): Boolean {
        // Version 4, over a file's bytes, with RSA.
        if (p.size < 10 || p.u(0) != 4 || p.u(1) != 0 || p.u(2) != 1) return false
        val hash = when (p.u(3)) { 8 -> "SHA256"; 9 -> "SHA384"; 10 -> "SHA512"; else -> return false }
        val said = 6 + p.u16(4) // what the signature says about itself, which is signed too
        var at = said + 2 + p.u16(said) + 2 // then what isn't signed, and the first two bytes of the hash
        val bits = p.u16(at); at += 2
        val number = BigInteger(1, p.copyOfRange(at, at + (bits + 7) / 8))
        if (at + (bits + 7) / 8 != p.size) return false
        val long = ((key as java.security.interfaces.RSAPublicKey).modulus.bitLength() + 7) / 8
        val full = number.toByteArray().let { b -> ByteArray(long).also { out -> val n = minOf(b.size, long); b.copyInto(out, long - n, b.size - n) } }
        return Signature.getInstance("${hash}withRSA").run {
            initVerify(key)
            update(data); update(p, 0, said)
            update(byteArrayOf(4, -1, (said ushr 24).toByte(), (said ushr 16).toByte(), (said ushr 8).toByte(), said.toByte()))
            verify(full)
        }
    }

    /** The signatures in an OpenPGP file, without their wrapping. */
    private fun packets(b: ByteArray): List<ByteArray> {
        val out = mutableListOf<ByteArray>()
        var i = 0
        while (i < b.size) {
            val t = b.u(i++)
            require(t and 0x80 != 0)
            val new = t and 0x40 != 0
            val size = if (new) b.u(i++).let { n -> if (n < 192) n else if (n < 224) ((n - 192) shl 8) + b.u(i++) + 192 else { require(n == 255); i += 4; b.u16(i - 4) * 65_536 + b.u16(i - 2) } }
            else when (t and 3) { 0 -> b.u(i++); 1 -> { i += 2; b.u16(i - 2) }; 2 -> { i += 4; b.u16(i - 4) * 65_536 + b.u16(i - 2) }; else -> b.size - i }
            require(size >= 0 && size <= b.size - i)
            if ((if (new) t and 0x3f else (t shr 2) and 0xf) == SIGNATURE) out += b.copyOfRange(i, i + size)
            i += size
        }
        return out
    }

    private fun ByteArray.u(i: Int) = this[i].toInt() and 0xff
    private fun ByteArray.u16(i: Int) = (u(i) shl 8) or u(i + 1)

    private const val SIGNATURE = 2
    private val WIDE = Regex("\\s+")
    private val HASH = Regex("[0-9a-f]{64}")

    /** yt-dlp's signing key, AC0C BBE6 848D 6A87 3464 AF4E 57CF 6593 3B5A 7581, from public.key in its repository. */
    val YT_DLP: PublicKey by lazy {
        val n = BigInteger(1, Base64.getDecoder().decode(
            "9Kxfc4xjwLdLYZbeQtXm83HAFV+zW9b/nqkI5PlhGXUxE1QoN1gDOZ4AK5R3Zv32as1IDvqQGKwetBinoO331A3/ktFxShGXXkS2HgGqqioUom1WpQ47" +
            "zgTs7bt1utOxyxE0AKgO8Ez7iLdlqpqS+tDSHMq9uy8apoHTd5jb2doizvmz9Jykfwvj4BPR+MrcsA2tdszMej5mQp1Tjjrul2RBZnVMcXUPXxQ6nfS3" +
            "ASmNiwznEmKNbGmNGFomVh7c1aGbtZDs450uRY6v8gRySyJgx+6TcR5u7Pz52rq6ZkBbQxa7pLftpYQ56SlJhq/yP9yB6h/1/vZz6EuLoqkOR6W5QfAS" +
            "vuFn6WohIO+S577jj32SDymMl2v9AO0KIzMIDqw/PKM0/lQpCpJCfoo12e4BzY5nAWlHSiu3wyBDmCOty8nOkFpBkE4oBX30lF1hwwjvWlzYT93o6hVo" +
            "BjLQlLK25HCZFrlmO6uQEcv9OR20jNyuA1PXqrZ8ZoldVkPJ17iPSYCUEb4eT05J8uS7cas3Jqr1jvU4xwW67NeATxDvX3F8Si/whQW81w0r7wIAK3aq" +
            "pTKJ3EP8onE5Xy+qsyfBChYqlteEDE3QJ+krrmU6HVwk4iJ8KE+1o47hTyinb3x9Rj+G56nc058y8QkgyBLX8nz7CF/vRiOyZJP82Y0="))
        KeyFactory.getInstance("RSA").generatePublic(RSAPublicKeySpec(n, BigInteger.valueOf(65_537)))
    }
}
