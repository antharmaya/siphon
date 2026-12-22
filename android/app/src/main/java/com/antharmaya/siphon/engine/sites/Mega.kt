package com.antharmaya.siphon.engine.sites

import com.antharmaya.siphon.model.LinkLook
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import okhttp3.HttpUrl
import java.io.File
import java.io.IOException
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * MEGA stores files locked, and a shared link carries its own key after the `#`. The list and the
 * file come from MEGA's public answers; names and bytes are unlocked here, on the phone.
 */
object Mega : Site {
    override fun knows(url: HttpUrl) = url.host in setOf("mega.nz", "www.mega.nz", "mega.co.nz", "mega.io") && link(url) != null

    /** [node]: one file inside a shared folder. */
    internal class Link(val folder: Boolean, val id: String, val key: String, val node: String? = null)

    /** Both shapes: /file/ID#KEY, /folder/ID#KEY/file/NODE, and the old #!ID!KEY, #F!ID!KEY. */
    internal fun link(url: HttpUrl): Link? {
        val f = url.fragment.orEmpty()
        val p = url.parts
        if (p.size == 2 && p[0] in setOf("file", "folder") && f.isNotEmpty()) {
            val s = f.split('/')
            return Link(p[0] == "folder", p[1], s[0], s.getOrNull(2)?.takeIf { s[1] == "file" })
        }
        val s = f.split('!')
        return if (s.size >= 3 && s[0] in setOf("", "F")) Link(s[0] == "F", s[1], s[2], s.getOrNull(3)) else null
    }

    private fun ask(web: Web, query: String, body: String): JsonElement? {
        val a = web.text("https://g.api.mega.co.nz/cs?id=1$query", "[$body]").json() ?: return null
        val one = a.list.firstOrNull() ?: a
        (one.long ?: one["e"].long)?.takeIf { it < 0 }?.let { throw IOException(why(it)) }
        return one
    }

    internal fun why(code: Long): String = when (code.toInt()) {
        -9 -> "MEGA says this link's file is gone"
        -16 -> "MEGA has closed the account behind this link"
        -17, -24, -509 -> "MEGA's free allowance is used up for now. It comes back in a few hours"
        -14 -> "The key in this MEGA link isn't right. Copy the whole link again"
        else -> "MEGA didn't answer with the file (error $code)"
    }

    override fun look(url: HttpUrl, web: Web): LinkLook? {
        val l = link(url) ?: return null
        if (l.folder && l.node == null) {
            val nodes = nodes(l, web)
            val names = nodes.associate { it.id to it }
            fun path(n: Node): String = generateSequence(names[n.parent]) { names[it.parent] }.toList().dropLast(1).reversed().joinToString("") { it.name + "/" } + n.name
            val home = "https://mega.nz/folder/${l.id}#${l.key}/file/"
            val held = nodes.filter { !it.folder }.map { Held(path(it), home + it.id, it.size) }
            return if (held.isEmpty()) null else files(nodes.firstOrNull { it.folder && it.parent !in names }?.name, held)
        }
        val a = address(url, web) ?: return null
        return file(a.name ?: "MEGA file", a.size)
    }

    override fun address(url: HttpUrl, web: Web): Address? {
        val l = link(url) ?: return null
        val key = if (l.folder) nodes(l, web).firstOrNull { it.id == (l.node ?: return null) }?.key ?: return null else unb64(l.key)
        if (key.size != 32) throw IOException(why(-14))
        val a = ask(web, if (l.folder) "&n=${l.id}" else "", """{"a":"g","g":1,"ssl":2,"${if (l.folder) "n" else "p"}":"${l.node ?: l.id}"}""") ?: return null
        return Address(a["g"].str ?: throw IOException(why(-509)), name(a["at"].str, key) ?: throw IOException(why(-14)), key, a["s"].long)
    }

    internal class Node(val id: String, val parent: String?, val folder: Boolean, val name: String, val size: Long?, val key: ByteArray)

    private fun nodes(l: Link, web: Web): List<Node> {
        val master = unb64(l.key)
        if (master.size != 16) throw IOException(why(-14))
        return ask(web, "&n=${l.id}", """{"a":"f","c":1,"r":1,"ca":1}""")["f"].list.mapNotNull { n ->
            val locked = n["k"].str?.split('/')?.firstOrNull()?.substringAfter(':')?.let(::unb64)?.takeIf { it.size % 16 == 0 && it.isNotEmpty() } ?: return@mapNotNull null
            val key = Cipher.getInstance("AES/ECB/NoPadding").run { init(Cipher.DECRYPT_MODE, SecretKeySpec(master, "AES")); doFinal(locked) }
            Node(n["h"].str ?: return@mapNotNull null, n["p"].str, n["t"].long == 1L, name(n["a"].str, key) ?: return@mapNotNull null, n["s"].long, key)
        }
    }

    internal fun unb64(s: String): ByteArray = runCatching { Base64.getUrlDecoder().decode(s.trimEnd('=')) }.getOrDefault(ByteArray(0))

    /** A file's own AES key: the two halves of its 32 bytes folded together. A folder's is already 16. */
    private fun aes(key: ByteArray) = SecretKeySpec(if (key.size == 32) ByteArray(16) { (key[it].toInt() xor key[it + 16].toInt()).toByte() } else key, "AES")

    private fun name(locked: String?, key: ByteArray): String? {
        val data = unb64(locked ?: return null).takeIf { it.isNotEmpty() && it.size % 16 == 0 } ?: return null
        val open = Cipher.getInstance("AES/CBC/NoPadding").run { init(Cipher.DECRYPT_MODE, aes(key), IvParameterSpec(ByteArray(16))); doFinal(data) }
        val text = String(open, Charsets.UTF_8).trimEnd('\u0000')
        return if (text.startsWith("MEGA{")) text.removePrefix("MEGA").json()["n"].takeIf { it !is JsonNull }.str else null
    }

    /**
     * Unlocks [from] into [to] and checks it against the seal in the key, so a damaged or
     * incomplete file is never passed on. [stop] is asked once per piece.
     */
    fun unlock(from: File, to: File, key: ByteArray, stop: () -> Boolean = { false }) {
        val k = aes(key)
        val nonce = key.copyOfRange(16, 24)
        val open = Cipher.getInstance("AES/CTR/NoPadding").apply { init(Cipher.DECRYPT_MODE, k, IvParameterSpec(nonce + ByteArray(8))) }
        val seal = Cipher.getInstance("AES/ECB/NoPadding").apply { init(Cipher.ENCRYPT_MODE, k) }
        var whole = ByteArray(16)
        from.inputStream().buffered(1 shl 16).use { input ->
            to.outputStream().buffered(1 shl 16).use { out ->
                var piece = 1
                while (true) {
                    if (stop()) throw InterruptedException("Paused or cancelled")
                    val data = input.readNBytesCompat(minOf(piece, 8) * 131_072)
                    if (data.isEmpty()) break
                    val plain = open.update(data) ?: ByteArray(0)
                    out.write(plain)
                    val padded = if (plain.size % 16 == 0) plain else plain.copyOf((plain.size / 16 + 1) * 16)
                    val chain = Cipher.getInstance("AES/CBC/NoPadding").run { init(Cipher.ENCRYPT_MODE, k, IvParameterSpec(nonce + nonce)); doFinal(padded) }
                    whole = seal.doFinal(ByteArray(16) { (whole[it].toInt() xor chain[chain.size - 16 + it].toInt()).toByte() })
                    piece++
                }
            }
        }
        val found = ByteArray(8) { i -> val at = if (i < 4) i else i + 4; (whole[at].toInt() xor whole[at + 4].toInt()).toByte() }
        if (!found.contentEquals(key.copyOfRange(24, 32))) { to.delete(); throw IOException("The file from MEGA arrived damaged. Try again") }
    }

    /** InputStream.readNBytes(int) exists from Android 13 only. */
    private fun java.io.InputStream.readNBytesCompat(n: Int): ByteArray {
        val b = ByteArray(n)
        var at = 0
        while (at < n) { val r = read(b, at, n - at); if (r < 0) break; at += r }
        return if (at == n) b else b.copyOf(at)
    }
}
