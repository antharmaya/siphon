package com.antharmaya.siphon.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.IOException
import java.io.InputStream

/**
 * Uploads a finished file to the hub's R2 vault (`/api/vault/uploads`, see
 * `workers/siphon-hub/src/vault.ts`). The hub only signs: each part goes straight to R2 on a
 * presigned PUT URL, so big files cost the Worker nothing.
 *
 * Flow: create (hub returns part size + one URL per part) → PUT each part, keep its ETag →
 * complete. Any failure aborts the upload on the hub so no half object is left behind.
 *
 * Pure JVM (OkHttp + kotlinx.serialization), no Android imports.
 */
class VaultClient(
    private val client: OkHttpClient,
    private val baseUrl: () -> String,
    /** Auth headers for hub calls (never sent to the presigned R2 URLs). */
    private val authHeaders: () -> Map<String, String>,
    /** Parts above this size are staged in a temp file instead of memory. */
    private val maxPartInMemory: Long = 32L shl 20,
    private val tempDir: File? = null,
    private val retries: Int = 3,
) {
    @Serializable data class JobRef(val url: String? = null, val source: String? = null, val title: String? = null)

    @Serializable data class CreateUploadRequest(
        val name: String,
        val size: Long,
        val mime: String,
        val sha256: String? = null,
        val job: JobRef? = null,
    )

    @Serializable data class PartUrl(val n: Int, val url: String)

    @Serializable data class CreateUploadResponse(
        val id: String,
        val key: String,
        val partSize: Long,
        val uploadId: String = "",
        val parts: List<PartUrl>,
    )

    @Serializable data class CompletedPart(val n: Int, val etag: String)

    @Serializable data class CompleteRequest(val parts: List<CompletedPart>)

    @Serializable data class CompleteResponse(val id: String, val key: String, val size: Long)

    class Cancelled : InterruptedException("Upload cancelled")

    fun upload(
        name: String,
        size: Long,
        mime: String,
        open: () -> InputStream,
        job: JobRef? = null,
        isCancelled: () -> Boolean = { false },
        onProgress: (sent: Long, total: Long) -> Unit = { _, _ -> },
    ): CompleteResponse {
        require(size > 0) { "empty file" }
        val created: CreateUploadResponse = postJson(
            "/api/vault/uploads",
            JSON.encodeToString(CreateUploadRequest.serializer(), CreateUploadRequest(name, size, mime, job = job)),
            CreateUploadResponse.serializer(),
        )
        val expectedParts = ((size + created.partSize - 1) / created.partSize).toInt()
        try {
            if (created.parts.size != expectedParts) {
                throw IOException("hub sent ${created.parts.size} part URLs, expected $expectedParts")
            }
            val done = mutableListOf<CompletedPart>()
            var sent = 0L
            open().use { input ->
                for (part in created.parts.sortedBy { it.n }) {
                    if (isCancelled()) throw Cancelled()
                    val len = minOf(created.partSize, size - sent)
                    val etag = putPart(part.url, input, len)
                    done += CompletedPart(part.n, etag)
                    sent += len
                    onProgress(sent, size)
                }
            }
            return postJson(
                "/api/vault/uploads/${created.id}/complete",
                JSON.encodeToString(CompleteRequest.serializer(), CompleteRequest(done)),
                CompleteResponse.serializer(),
            )
        } catch (t: Throwable) {
            runCatching { abort(created.id) }
            throw t
        }
    }

    fun abort(id: String) {
        val req = Request.Builder().url(baseUrl().trimEnd('/') + "/api/vault/uploads/$id").delete().withAuth().build()
        client.newCall(req).execute().close()
    }

    /** Read exactly [len] bytes of the part, then PUT it (retrying) and return R2's ETag. */
    private fun putPart(url: String, input: InputStream, len: Long): String {
        val staged: File?
        val body = if (len <= maxPartInMemory) {
            staged = null
            val buf = ByteArray(len.toInt())
            readFully(input, buf, len.toInt())
            buf
        } else {
            staged = File.createTempFile("vault", ".part", tempDir)
            staged.outputStream().use { out ->
                val buf = ByteArray(64 * 1024)
                var left = len
                while (left > 0) {
                    val n = input.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                    if (n < 0) throw IOException("file ended early")
                    out.write(buf, 0, n)
                    left -= n
                }
            }
            null
        }
        try {
            var attempt = 0
            while (true) {
                val rb = body?.toRequestBody(null) ?: staged!!.asRequestBody(null)
                try {
                    // No auth headers here: the URL is presigned for R2 itself.
                    client.newCall(Request.Builder().url(url).put(rb).build()).execute().use { r ->
                        if (!r.isSuccessful) throw IOException("R2 part upload HTTP ${r.code}")
                        return r.header("ETag")?.trim('"') ?: throw IOException("R2 returned no ETag")
                    }
                } catch (e: IOException) {
                    if (++attempt > retries) throw e
                    Thread.sleep(500L shl attempt)
                }
            }
        } finally {
            staged?.delete()
        }
    }

    private fun readFully(input: InputStream, buf: ByteArray, len: Int) {
        var off = 0
        while (off < len) {
            val n = input.read(buf, off, len - off)
            if (n < 0) throw IOException("file ended early ($off of $len bytes)")
            off += n
        }
    }

    private fun <T> postJson(path: String, body: String, de: kotlinx.serialization.DeserializationStrategy<T>): T {
        val req = Request.Builder()
            .url(baseUrl().trimEnd('/') + path)
            .post(body.toRequestBody(JSON_TYPE))
            .withAuth()
            .build()
        client.newCall(req).execute().use { r ->
            val text = r.body.string()
            if (!r.isSuccessful) {
                val msg = runCatching { JSON.parseToJsonElement(text) }.getOrNull()
                    ?.let { (it as? kotlinx.serialization.json.JsonObject)?.get("error")?.toString()?.trim('"') }
                throw IOException("Vault ${r.code}: ${msg ?: text.take(120)}")
            }
            return JSON.decodeFromString(de, text)
        }
    }

    private fun Request.Builder.withAuth(): Request.Builder = apply {
        authHeaders().forEach { (k, v) -> header(k, v) }
    }

    companion object {
        private val JSON = Json { ignoreUnknownKeys = true; explicitNulls = false }
        private val JSON_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
