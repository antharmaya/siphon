package com.antharmaya.siphon.data

import com.antharmaya.siphon.R
import com.antharmaya.siphon.model.say
import android.content.Context
import com.antharmaya.siphon.engine.MediaStoreSaver
import com.antharmaya.siphon.model.BoxJob
import com.antharmaya.siphon.model.BoxSettings
import com.antharmaya.siphon.model.BoxStatus
import com.antharmaya.siphon.model.CreateJobRequest
import com.antharmaya.siphon.model.JobProgress
import com.antharmaya.siphon.model.SavedFileRef
import com.antharmaya.siphon.model.SiphonFormatters
import com.antharmaya.siphon.model.StartJobRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.sse.EventSource
import okhttp3.sse.EventSourceListener
import okhttp3.sse.EventSources
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit

sealed class BoxEvent {
    data class Snapshot(val jobs: List<BoxJob>) : BoxEvent()
    data class JobUpdated(val job: BoxJob) : BoxEvent()
    data class JobRemoved(val id: String) : BoxEvent()
    data class SettingsUpdated(val settings: BoxSettings) : BoxEvent()
    data class LiveProgress(val id: String, val progress: JobProgress) : BoxEvent()
    data class Connected(val connected: Boolean, val error: String? = null) : BoxEvent()
}

@Serializable
private data class ApiErrorBody(val error: String = "")

@Serializable
private data class RemovedPayload(val id: String = "")

@Serializable
private data class ProgressEventPayload(
    val id: String = "",
    val percent: Double? = null,
    val speed: String? = null,
    val done: Long? = null,
    val total: Long? = null,
    val eta: Double? = null,
)

@Serializable
data class PhoneReport(val status: String, val title: String? = null, val size: Long? = null, val percent: Double? = null, val error: String? = null)

@Serializable
private data class LogPayload(val lines: List<String> = emptyList())

@Serializable
private data class SettingsPatchPayload(
    val concurrency: Int? = null,
    val rate_limit: Long? = null,
    val shared: Map<String, com.antharmaya.siphon.model.Shared>? = null,
)

class BoxClient(
    private val context: Context,
    private val prefs: SiphonPrefs,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = false
        explicitNulls = false
    }

    private val mediaTypeJson = "application/json; charset=utf-8".toMediaType()

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    private val sseClient = httpClient.newBuilder()
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()

    private fun baseUrl(): String {
        val u = prefs.boxUrl.trimEnd('/')
        if (u.isBlank()) throw IOException("No Siphon Box URL configured")
        return u
    }

    private fun Request.Builder.applyAuth(isMutation: Boolean): Request.Builder {
        val token = prefs.boxToken
        val cookie = prefs.boxCookie
        if (token.isNotBlank()) {
            header("Authorization", "Bearer $token")
        } else if (cookie.isNotBlank()) {
            header("Cookie", "siphon=$cookie")
            if (isMutation) {
                header("X-Siphon", "1")
            }
        }
        return this
    }

    suspend fun pair(rawUrl: String, rawCode: String): BoxStatus = withContext(Dispatchers.IO) {
        val normalized = SiphonPrefs.normalizeUrl(rawUrl)
        if (normalized.isBlank()) throw IOException(say(R.string.box_address))
        val code = PairCodes.normalize(rawCode)
            ?: throw IOException(say(R.string.box_code))

        val deviceName = listOf(android.os.Build.MANUFACTURER, android.os.Build.MODEL)
            .filter { it.isNotBlank() }.joinToString(" ").take(60).ifBlank { "Android" }
        val body = json.encodeToString(PairRequest(code, deviceName)).toRequestBody(mediaTypeJson)
        val req = Request.Builder()
            .url("$normalized/api/pair")
            .post(body)
            .build()

        httpClient.newCall(req).execute().use { resp ->
            val text = resp.body.string()
            if (!resp.isSuccessful) {
                throw IOException(extractApiError(text, resp.code))
            }
            // The hub returns a device token (used as a Bearer token); the desktop Box only
            // sets a session cookie.
            val token = runCatching { json.decodeFromString<PairResponse>(text).token }.getOrNull()
            val cookieHeader = resp.headers("Set-Cookie")
                .firstOrNull { it.startsWith("siphon=") }
                ?.substringAfter("siphon=")
                ?.substringBefore(";")
            if (token.isNullOrBlank() && cookieHeader.isNullOrBlank()) {
                throw IOException("Paired, but the server returned no token or session cookie")
            }
            prefs.boxUrl = normalized
            prefs.boxToken = token.orEmpty()
            prefs.boxCookie = if (token.isNullOrBlank()) cookieHeader.orEmpty() else ""
            prefs.lastBoxEventId = null
        }
        status()
    }

    suspend fun connectWithToken(rawUrl: String, rawToken: String): BoxStatus = withContext(Dispatchers.IO) {
        val normalized = SiphonPrefs.normalizeUrl(rawUrl)
        val token = rawToken.trim()
        if (normalized.isBlank() || token.isBlank()) {
            throw IOException("Box URL and token are required")
        }
        val prevUrl = prefs.boxUrl
        val prevToken = prefs.boxToken
        val prevCookie = prefs.boxCookie
        prefs.boxUrl = normalized
        prefs.boxToken = token
        prefs.boxCookie = ""
        try {
            status()
        } catch (t: Throwable) {
            prefs.boxUrl = prevUrl
            prefs.boxToken = prevToken
            prefs.boxCookie = prevCookie
            throw t
        }
    }

    suspend fun status(): BoxStatus = getJson("/api/v1/status")

    suspend fun listJobs(): List<BoxJob> = getJson("/api/v1/jobs")

    suspend fun createJob(request: CreateJobRequest): BoxJob =
        postJson("/api/v1/jobs", json.encodeToString(request))

    suspend fun inspectJob(id: String): BoxJob = postJson("/api/v1/jobs/$id/inspect", "{}")

    suspend fun startJob(id: String, request: StartJobRequest): BoxJob =
        postJson("/api/v1/jobs/$id/start", json.encodeToString(request))

    suspend fun pauseJob(id: String): BoxJob = postJson("/api/v1/jobs/$id/pause", "{}")

    suspend fun resumeJob(id: String): BoxJob = postJson("/api/v1/jobs/$id/resume", "{}")

    suspend fun retryJob(id: String): BoxJob = postJson("/api/v1/jobs/$id/retry", "{}")

    /** A link that waits on the hub, for this phone from now on. Throws when another phone was faster. */
    suspend fun takeJob(id: String): BoxJob = postJson("/api/v1/jobs/$id/take", "{}")

    /** How it goes here. The file stays on the phone. */
    suspend fun reportJob(id: String, how: PhoneReport): BoxJob = postJson("/api/v1/jobs/$id/report", json.encodeToString(how))

    suspend fun deleteJob(id: String) {
        delete("/api/v1/jobs/$id")
    }

    suspend fun getLog(id: String, lines: Int = 200): List<String> =
        getJson<LogPayload>("/api/v1/jobs/$id/log?lines=$lines").lines

    suspend fun getSettings(): BoxSettings = getJson("/api/v1/settings")

    suspend fun patchSettings(concurrency: Int?, rateLimit: Long?): BoxSettings {
        val body = json.encodeToString(SettingsPatchPayload(concurrency, rateLimit))
        return patchJson("/api/v1/settings", body)
    }

    suspend fun tellShared(shared: Map<String, com.antharmaya.siphon.model.Shared>): BoxSettings = patchJson("/api/v1/settings", json.encodeToString(SettingsPatchPayload(shared = shared)))

    suspend fun downloadJobFileToDevice(
        jobId: String,
        fileIndex: Int,
        fallbackName: String,
        onProgress: ((Long, Long?) -> Unit)? = null,
    ): SavedFileRef = withContext(Dispatchers.IO) {
        val url = "${baseUrl()}/api/v1/jobs/$jobId/files/$fileIndex"
        val req = Request.Builder().url(url).get().applyAuth(isMutation = false).build()
        val tempFile = File.createTempFile("siphon_box_", ".part", context.cacheDir)
        try {
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw IOException(extractApiError(resp.body.string(), resp.code))
                }
                val cd = resp.header("Content-Disposition")
                val ct = resp.header("Content-Type")
                val name = if (fallbackName.isNotBlank()) {
                    SiphonFormatters.sanitizeFilename(fallbackName)
                } else {
                    SiphonFormatters.inferFilename(url, cd, ct)
                }
                val total = resp.header("Content-Length")?.toLongOrNull()
                var readTotal = 0L
                val buf = ByteArray(64 * 1024)
                resp.body.byteStream().use { input ->
                    FileOutputStream(tempFile).use { out ->
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            readTotal += n
                            onProgress?.invoke(readTotal, total)
                        }
                    }
                }
                MediaStoreSaver.saveFileToDownloads(context, tempFile, name, ct)
            }
        } finally {
            tempFile.delete()
        }
    }

    fun eventsFlow(): Flow<BoxEvent> = callbackFlow {
        val reqBuilder = Request.Builder()
            .url("${baseUrl()}/api/v1/events")
            .header("Accept", "text/event-stream")
            .applyAuth(isMutation = false)
        prefs.lastBoxEventId?.let { reqBuilder.header("Last-Event-ID", it) }

        val factory = EventSources.createFactory(sseClient)
        val listener = object : EventSourceListener() {
            override fun onOpen(eventSource: EventSource, response: Response) {
                trySend(BoxEvent.Connected(true, null))
            }

            override fun onEvent(eventSource: EventSource, id: String?, type: String?, data: String) {
                if (!id.isNullOrBlank()) {
                    prefs.lastBoxEventId = id
                }
                runCatching {
                    when (type) {
                        "snapshot" -> {
                            val list = json.decodeFromString<List<BoxJob>>(data)
                            trySend(BoxEvent.Snapshot(list))
                        }
                        "job" -> {
                            val job = json.decodeFromString<BoxJob>(data)
                            trySend(BoxEvent.JobUpdated(job))
                        }
                        "removed" -> {
                            val removed = json.decodeFromString<RemovedPayload>(data)
                            if (removed.id.isNotBlank()) trySend(BoxEvent.JobRemoved(removed.id))
                        }
                        "settings" -> {
                            val settings = json.decodeFromString<BoxSettings>(data)
                            trySend(BoxEvent.SettingsUpdated(settings))
                        }
                        "progress" -> {
                            val obj: JsonObject = json.parseToJsonElement(data).jsonObject
                            val jobId = obj["id"]?.jsonPrimitive?.content ?: ""
                            if (jobId.isNotBlank()) {
                                val progJson = obj["progress"]?.toString()
                                if (progJson != null) {
                                    trySend(BoxEvent.LiveProgress(jobId, json.decodeFromString(progJson)))
                                } else {
                                    val p = json.decodeFromString<ProgressEventPayload>(data)
                                    trySend(
                                        BoxEvent.LiveProgress(
                                            jobId,
                                            JobProgress(p.percent, p.speed, p.done, p.total, p.eta),
                                        ),
                                    )
                                }
                            }
                        }
                    }
                }
            }

            override fun onClosed(eventSource: EventSource) {
                // A clean close is normal: the hub ends each stream after ~20 s and the client
                // reconnects with Last-Event-ID, so don't flash "not connected" for it.
                close()
            }

            override fun onFailure(eventSource: EventSource, t: Throwable?, response: Response?) {
                val msg = t?.message ?: response?.let { "HTTP ${it.code}" } ?: "Connection failed"
                trySend(BoxEvent.Connected(false, msg))
                close(t)
            }
        }
        val es = factory.newEventSource(reqBuilder.build(), listener)
        awaitClose { es.cancel() }
    }

    private suspend inline fun <reified T> getJson(path: String): T = withContext(Dispatchers.IO) {
        val req = Request.Builder()
            .url("${baseUrl()}$path")
            .get()
            .applyAuth(isMutation = false)
            .build()
        executeJson(req)
    }

    private suspend inline fun <reified T> postJson(path: String, payload: String): T = withContext(Dispatchers.IO) {
        val req = Request.Builder()
            .url("${baseUrl()}$path")
            .post(payload.toRequestBody(mediaTypeJson))
            .applyAuth(isMutation = true)
            .build()
        executeJson(req)
    }

    private suspend inline fun <reified T> patchJson(path: String, payload: String): T = withContext(Dispatchers.IO) {
        val req = Request.Builder()
            .url("${baseUrl()}$path")
            .patch(payload.toRequestBody(mediaTypeJson))
            .applyAuth(isMutation = true)
            .build()
        executeJson(req)
    }

    private suspend fun delete(path: String) = withContext(Dispatchers.IO) {
        val req = Request.Builder()
            .url("${baseUrl()}$path")
            .delete()
            .applyAuth(isMutation = true)
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IOException(extractApiError(resp.body.string(), resp.code))
            }
        }
    }

    private inline fun <reified T> executeJson(req: Request): T {
        httpClient.newCall(req).execute().use { resp ->
            val body = resp.body.string()
            if (!resp.isSuccessful) {
                throw IOException(extractApiError(body, resp.code))
            }
            return json.decodeFromString(body)
        }
    }

    private fun extractApiError(body: String, code: Int): String {
        val msg = runCatching { json.decodeFromString<ApiErrorBody>(body).error }.getOrNull()
        return if (!msg.isNullOrBlank()) msg else "Box HTTP $code"
    }
}
