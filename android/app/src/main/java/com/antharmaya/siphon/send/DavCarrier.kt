package com.antharmaya.siphon.send

import java.io.IOException
import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.Response

/**
 * Any WebDAV folder: Nextcloud, ownCloud, a NAS. Written from RFC 4918 and Nextcloud's own description
 * of sending large files in chunks.
 */
class DavCarrier(http: OkHttpClient, private val place: OwnPlace, private val password: String) : Carrier {
    private val http = sendingClient(http)
    private val base: HttpUrl = place.address.trim().trimEnd('/').let { if ("://" in it) it else "https://$it" }.toHttpUrlOrNull() ?: throw PlaceRefused("That address doesn't look right")
    private val auth = Credentials.basic(place.user, password, Charsets.UTF_8)

    /** The WebDAV root: the address itself, or where Nextcloud keeps a person's files when only its front door was given. */
    private val root: HttpUrl by lazy {
        val nextcloud = base.newBuilder().addPathSegments("remote.php/dav/files").addPathSegment(place.user).build()
        val tries = if ("/dav" in base.encodedPath || "webdav" in base.encodedPath) listOf(base) else listOf(nextcloud, base)
        var code = 0
        for (u in tries) {
            val c = ask(u, "PROPFIND", depth = 0).use { it.code }
            if (c == 207) return@lazy u
            if (c == 401 || code == 0) code = c
        }
        throw refused(code)
    }

    private fun ask(url: HttpUrl, method: String, body: RequestBody? = null, depth: Int? = null, extra: Map<String, String> = emptyMap()): Response {
        val r = Request.Builder().url(url).method(method, body).header("Authorization", auth)
        if (depth != null) r.header("Depth", "$depth")
        extra.forEach { (k, v) -> r.header(k, v) }
        return http.newCall(r.build()).execute()
    }

    private fun refused(code: Int): PlaceRefused = PlaceRefused(when (code) {
        401 -> "${place.name} didn't accept that name and password. Nextcloud needs an app password, from its security settings"
        403 -> "${place.name} doesn't let you write there"
        404, 405 -> "There is no WebDAV folder at that address"
        413 -> "${place.name} says this file is too large for it"
        423 -> "That file is locked on ${place.name}"
        507 -> "${place.name} is full"
        else -> "${place.name} answered with an error ($code)"
    })

    private fun into(folder: String): HttpUrl = root.newBuilder().apply { folder.split('/').filter { it.isNotBlank() }.forEach { addPathSegment(it) } }.build()

    private fun makeFolder() {
        var at = root
        place.folder.split('/').filter { it.isNotBlank() }.forEach { part ->
            at = at.newBuilder().addPathSegment(part).build()
            // 405 means it is there already.
            ask(at, "MKCOL").use { if (!it.isSuccessful && it.code != 405 && it.code != 301) throw refused(it.code) }
        }
    }

    override fun check() { root; makeFolder() }

    private fun sizeOf(u: HttpUrl): Long? = ask(u, "HEAD").use { r -> if (r.isSuccessful) r.header("Content-Length")?.toLongOrNull() ?: -1 else if (r.code == 404) null else throw refused(r.code) }

    override fun send(file: Outgoing, stop: () -> Boolean, sent: (Long) -> Unit): String {
        makeFolder()
        val dir = into(place.folder)
        var n = 1
        var name = file.name
        while (true) {
            val there = sizeOf(dir.newBuilder().addPathSegment(name).build()) ?: break
            if (there == file.size) { sent(file.size); return name }
            name = Names.next(file.name, ++n)
        }
        val to = dir.newBuilder().addPathSegment(name).build()
        val files = "/remote.php/dav/files/"
        if (file.size > CHUNK && files in to.encodedPath) chunks(file, to, stop, sent) else {
            var counted = 0L
            again(stop = stop) {
                sent(-counted); counted = 0
                ask(to, "PUT", Piece(file, 0, file.size, stop) { counted += it; sent(it) }).use { if (!it.isSuccessful) throw refused(it.code) }
            }
        }
        sizeOf(to)?.let { if (it >= 0 && it != file.size) throw IOException("${place.name} has only part of ${file.name}") } ?: throw IOException("${place.name} took ${file.name} but doesn't show it")
        return name
    }

    /** Nextcloud's own way for large files: parts into a folder of their own, then one move puts them together. A lost connection costs one part. */
    private fun chunks(file: Outgoing, to: HttpUrl, stop: () -> Boolean, sent: (Long) -> Unit) {
        // The same file to the same place gets the same folder, so a second try finds what the first one sent.
        val key = "siphon-" + java.security.MessageDigest.getInstance("SHA-256").digest("$to ${file.size}".toByteArray()).take(12).joinToString("") { "%02x".format(it) }
        val up = base.newBuilder().encodedPath(to.encodedPath.substringBefore("/remote.php/") + "/remote.php/dav/uploads/").addPathSegment(place.user).addPathSegment(key).build()
        val about = mapOf("Destination" to to.toString(), "OC-Total-Length" to "${file.size}")
        ask(up, "MKCOL", extra = about).use { if (!it.isSuccessful && it.code != 405) throw refused(it.code) }
        val here = ask(up, "PROPFIND", depth = 1).use { r -> if (r.code == 207) DONE.findAll(r.body.string()).map { it.groupValues[1].toInt() }.toSet() else emptySet() }
        var at = 0L
        var n = 1
        while (at < file.size) {
            val length = minOf(CHUNK, file.size - at)
            // The last part found may have been cut off, so it is sent again.
            if (n in here && n != here.max()) sent(length) else {
                var counted = 0L
                again(5, stop) {
                    sent(-counted); counted = 0
                    ask(up.newBuilder().addPathSegment("%05d".format(java.util.Locale.ROOT, n)).build(), "PUT", Piece(file, at, length, stop) { counted += it; sent(it) }, extra = about).use { if (!it.isSuccessful) throw refused(it.code) }
                }
            }
            at += length
            n++
        }
        ask(up.newBuilder().addPathSegment(".file").build(), "MOVE", extra = about).use { if (!it.isSuccessful) throw if (it.code >= 500) IOException("${place.name} is still putting the file together") else refused(it.code) }
    }

    private companion object {
        const val CHUNK = 20L * 1024 * 1024
        val DONE = Regex("""/(\d{5})</(?:\w+:)?href>""", RegexOption.IGNORE_CASE)
    }
}
