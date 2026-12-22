package com.antharmaya.siphon.send

import java.io.IOException
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

/**
 * Cloudflare R2, Amazon S3, Backblaze B2, MinIO and others that speak S3. Requests are signed here with
 * AWS Signature Version 4, written from Amazon's public description; the secret never leaves the phone.
 */
class S3Carrier(http: OkHttpClient, private val place: OwnPlace, private val secret: String, private val now: () -> Instant = Instant::now) : Carrier {
    private val http = sendingClient(http)
    private val home: HttpUrl = place.address.trim().trimEnd('/').let { if ("://" in it) it else "https://$it" }.toHttpUrlOrNull()?.newBuilder()?.addPathSegment(place.bucket)?.build() ?: throw PlaceRefused("That address doesn't look right")
    /** R2 calls it "auto"; Amazon and Backblaze name it in the address. */
    private val region: String = Regex("""s3[.-]([a-z]{2}-[a-z]+-\d+)\.""").find(home.host + ".")?.groupValues?.get(1) ?: if (home.host.endsWith("r2.cloudflarestorage.com")) "auto" else "us-east-1"

    private fun key(name: String) = home.newBuilder().apply { place.folder.split('/').filter { it.isNotBlank() }.forEach { addPathSegment(it) }; addPathSegment(name) }.build()

    private fun ask(method: String, url: HttpUrl, body: RequestBody? = null): Response = http.newCall(sign(method, url, body)).execute()

    internal fun sign(method: String, url: HttpUrl, body: RequestBody?): Request {
        val at = now().atOffset(ZoneOffset.UTC)
        val stamp = STAMP.format(at)
        val day = stamp.take(8)
        val host = if (url.port == HttpUrl.defaultPort(url.scheme)) url.host else "${url.host}:${url.port}"
        val payload = "UNSIGNED-PAYLOAD"
        val query = url.queryParameterNames.sorted().joinToString("&") { "${enc(it)}=${enc(url.queryParameter(it).orEmpty())}" }
        val path = url.pathSegments.joinToString("/", "/") { enc(it) }
        val names = "host;x-amz-content-sha256;x-amz-date"
        val canonical = "$method\n$path\n$query\nhost:$host\nx-amz-content-sha256:$payload\nx-amz-date:$stamp\n\n$names\n$payload"
        val scope = "$day/$region/s3/aws4_request"
        val text = "AWS4-HMAC-SHA256\n$stamp\n$scope\n${hex(MessageDigest.getInstance("SHA-256").digest(canonical.toByteArray()))}"
        val signing = listOf(day, region, "s3", "aws4_request").fold("AWS4$secret".toByteArray()) { k, s -> mac(k, s) }
        // The address is sent exactly as it was signed.
        val sent = url.newBuilder().encodedPath(path).encodedQuery(query.ifEmpty { null }).build()
        return Request.Builder().url(sent).method(method, body ?: if (method == "POST" || method == "PUT") ByteArray(0).toRequestBody() else null)
            .header("x-amz-date", stamp).header("x-amz-content-sha256", payload)
            .header("Authorization", "AWS4-HMAC-SHA256 Credential=${place.user}/$scope, SignedHeaders=$names, Signature=${hex(mac(signing, text))}").build()
    }

    private fun refused(r: Response): IOException {
        val said = runCatching { r.body.string() }.getOrDefault("")
        val code = Regex("<Code>([^<]+)</Code>").find(said)?.groupValues?.get(1).orEmpty()
        return if (r.code >= 500) IOException("${place.name} is having trouble (${r.code})") else PlaceRefused(when {
            code == "InvalidAccessKeyId" || code == "SignatureDoesNotMatch" || r.code == 401 -> "${place.name} didn't accept those keys"
            code == "NoSuchBucket" -> "There is no bucket called ${place.bucket} there"
            code == "RequestTimeTooSkewed" -> "This phone's clock is off, so ${place.name} refused. Set the time to automatic"
            r.code == 403 -> "Those keys may not write to ${place.bucket}"
            else -> "${place.name} answered with an error (${code.ifEmpty { r.code.toString() }})"
        })
    }

    /** Lists nothing and writes a tiny file, because keys that can only write are fine and keys that can only read aren't. */
    override fun check() {
        val k = key(".siphon")
        ask("PUT", k, "Siphon can write here.\n".toByteArray().toRequestBody()).use { if (!it.isSuccessful) throw refused(it) }
        ask("DELETE", k).close()
    }

    private fun sizeOf(u: HttpUrl): Long? = ask("HEAD", u).use { r -> if (r.isSuccessful) r.header("Content-Length")?.toLongOrNull() ?: -1 else null } // write-only keys can't look; then it is simply sent

    override fun send(file: Outgoing, stop: () -> Boolean, sent: (Long) -> Unit): String {
        var n = 1
        var name = file.name
        while (true) {
            val there = sizeOf(key(name)) ?: break
            if (there == file.size) { sent(file.size); return name }
            name = Names.next(file.name, ++n)
        }
        val to = key(name)
        if (file.size <= WHOLE) {
            var counted = 0L
            again(stop = stop) {
                sent(-counted); counted = 0
                ask("PUT", to, Piece(file, 0, file.size, stop) { counted += it; sent(it) }).use { if (!it.isSuccessful) throw refused(it) }
            }
        } else parts(file, to, stop, sent)
        sizeOf(to)?.let { if (it >= 0 && it != file.size) throw IOException("${place.name} has only part of ${file.name}") }
        return name
    }

    private fun parts(file: Outgoing, to: HttpUrl, stop: () -> Boolean, sent: (Long) -> Unit) {
        val id = ask("POST", to.newBuilder().addQueryParameter("uploads", "").build()).use { r ->
            if (!r.isSuccessful) throw refused(r)
            Regex("<UploadId>([^<]+)</UploadId>").find(r.body.string())?.groupValues?.get(1) ?: throw IOException("${place.name} didn't start the upload")
        }
        val size = maxOf(PART, (file.size / 9_000 / PART + 1) * PART) // at most 10,000 parts
        val tags = mutableListOf<String>()
        try {
            var at = 0L
            while (at < file.size) {
                val length = minOf(size, file.size - at)
                val u = to.newBuilder().addQueryParameter("partNumber", "${tags.size + 1}").addQueryParameter("uploadId", id).build()
                var counted = 0L
                tags += again(5, stop) {
                    sent(-counted); counted = 0
                    ask("PUT", u, Piece(file, at, length, stop) { counted += it; sent(it) }).use { r -> if (!r.isSuccessful) throw refused(r) else r.header("ETag") ?: throw IOException("${place.name} didn't confirm a part") }
                }
                at += length
            }
            val list = tags.mapIndexed { i, t -> "<Part><PartNumber>${i + 1}</PartNumber><ETag>${t.replace("\"", "&quot;")}</ETag></Part>" }.joinToString("", "<CompleteMultipartUpload>", "</CompleteMultipartUpload>")
            again(stop = stop) {
                // This one can say "200" and still carry an error inside.
                ask("POST", to.newBuilder().addQueryParameter("uploadId", id).build(), list.toByteArray().toRequestBody()).use { r -> if (!r.isSuccessful) throw refused(r) else if ("<Error>" in r.body.string()) throw IOException("${place.name} couldn't put the file together") }
            }
        } catch (e: Exception) {
            // Unfinished parts are kept, and charged for, until someone clears them.
            runCatching { ask("DELETE", to.newBuilder().addQueryParameter("uploadId", id).build()).close() }
            throw e
        }
    }

    internal companion object {
        const val WHOLE = 32L * 1024 * 1024
        const val PART = 16L * 1024 * 1024
        private val STAMP = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'")
        fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
        fun mac(k: ByteArray, s: String): ByteArray = Mac.getInstance("HmacSHA256").run { init(SecretKeySpec(k, "HmacSHA256")); doFinal(s.toByteArray()) }
        /** Percent-encoding as the signature wants it: only letters, digits and -._~ stay. */
        fun enc(s: String) = buildString { s.toByteArray().forEach { b -> val c = b.toInt().toChar(); if (b > 0 && (c.isLetterOrDigit() || c in "-._~")) append(c) else append("%%%02X".format(b)) } }
    }
}
