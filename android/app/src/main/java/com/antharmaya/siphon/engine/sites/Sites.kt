package com.antharmaya.siphon.engine.sites

import com.antharmaya.siphon.engine.Asked
import com.antharmaya.siphon.engine.DirectProbe
import com.antharmaya.siphon.engine.DirectProber
import com.antharmaya.siphon.engine.EmbedFinder
import com.antharmaya.siphon.engine.asked
import com.antharmaya.siphon.model.LinkLook
import com.antharmaya.siphon.model.SiphonFormatters
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** What a site reader may ask the network for. */
interface Web {
    /** The answer's text, or null when it isn't a success. [post] sends JSON. */
    fun text(url: String, post: String? = null, headers: Map<String, String> = emptyMap()): String?
    /** What sits at an address, from its first bytes. */
    fun file(url: String): DirectProbe?
}

/** Where a link's file really is. [key] unlocks a file that is stored locked (MEGA). */
class Address(val url: String, val name: String? = null, val key: ByteArray? = null, val size: Long? = null)

/**
 * A site whose links stand for files without being them: a project, a shared folder, a cloud file.
 * Each works from the site's public answers, with no account and no key of ours.
 */
interface Site {
    fun knows(url: HttpUrl): Boolean
    /** What the link holds, or null to leave it to the other engines. */
    fun look(url: HttpUrl, web: Web): LinkLook?
    /** The file behind a link that stands for one, found when it is needed: some addresses last only minutes. */
    fun address(url: HttpUrl, web: Web): Address? = null
}

/** Every site Siphon can read by itself, asked before the general engines. */
class Sites(private val web: Web, private val all: List<Site> = listOf(GitHub, GitLab, Gitea, HuggingFace, GoogleDrive, Dropbox, OneDrive, MediaFire, Pixeldrain, Archive, Mega)) {
    private fun site(url: String): Pair<Site, HttpUrl>? = url.toHttpUrlOrNull()?.let { u -> all.firstOrNull { it.knows(u) }?.to(u) }

    fun look(url: String): LinkLook? = site(url)?.let { (s, u) -> s.look(u, web) }

    fun address(url: String): Address? = site(url)?.let { (s, u) -> s.address(u, web) }
        // A place taken whole without choosing: what it offers first.
        ?: (look(url) as? LinkLook.Offer)?.options?.firstOrNull()?.takeIf { it.look is LinkLook.File && it.url != url }?.let { address(it.url) ?: Address(it.url, (it.look as LinkLook.File).name) }
}

class HttpWeb(private val http: OkHttpClient) : Web {
    override fun text(url: String, post: String?, headers: Map<String, String>): String? = runCatching {
        val r = Request.Builder().url(url).asked(Asked(url)).header("User-Agent", EmbedFinder.UA).header("Accept-Language", "en")
        headers.forEach { (k, v) -> r.header(k, v) }
        if (post != null) r.post(post.toRequestBody("application/json".toMediaType()))
        http.newCall(r.build()).execute().use { a ->
            if (!a.isSuccessful) return null
            a.body.source().run { request(MOST); buffer.readUtf8(minOf(buffer.size, MOST)) }
        }
    }.getOrNull()

    override fun file(url: String): DirectProbe? = runCatching { DirectProber.probe(http, url, emptyMap()) }.getOrNull()

    private companion object { const val MOST = 8_000_000L }
}

// ---------------------------------------------------------------- reading answers

private val json = Json { ignoreUnknownKeys = true }
internal fun String?.json(): JsonElement? = this?.let { runCatching { json.parseToJsonElement(it) }.getOrNull() }
internal val JsonElement?.obj: JsonObject? get() = this as? JsonObject
internal val JsonElement?.list: List<JsonElement> get() = (this as? JsonArray).orEmpty()
internal operator fun JsonElement?.get(key: String): JsonElement? = (this as? JsonObject)?.get(key)
internal val JsonElement?.str: String? get() = (this as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull?.takeIf { it.isNotBlank() }
internal val JsonElement?.long: Long? get() = (this as? JsonPrimitive)?.let { it.longOrNull ?: it.contentOrNull?.toLongOrNull() }

internal val HttpUrl.parts: List<String> get() = pathSegments.filter { it.isNotEmpty() }
internal fun HttpUrl.on(vararg hosts: String) = hosts.any { host == it || host.endsWith(".$it") }
internal fun enc(s: String): String = java.net.URLEncoder.encode(s, "UTF-8").replace("+", "%20")

internal class Held(val name: String, val url: String, val size: Long? = null, val thumb: String? = null)

/** A list of files to pick from; each becomes its own download. */
internal fun files(title: String?, held: List<Held>, truncated: Boolean = false): LinkLook.Collection =
    LinkLook.Collection(title, null, held.mapIndexed { i, f -> LinkLook.Entry(i + 1, f.url, f.name, null, thumb = f.thumb, size = f.size) }, truncated, held.firstNotNullOfOrNull { it.thumb }, "files")

internal fun file(name: String, size: Long? = null): LinkLook.File = LinkLook.File(name, Names.mime(name), size)

internal fun sizeWords(bytes: Long?): String? = bytes?.takeIf { it > 0 }?.let(SiphonFormatters::formatBytes)

object Names {
    private val PICTURE = setOf("jpg", "jpeg", "png", "webp", "gif", "avif", "heic", "bmp", "tif", "tiff")
    private val SOUND = setOf("mp3", "m4a", "flac", "wav", "ogg", "opus", "aac")
    private val VIDEO = setOf("mp4", "webm", "mkv", "mov", "m4v", "avi", "ts", "3gp")
    fun ext(name: String) = name.substringAfterLast('.', "").lowercase()
    fun picture(name: String) = ext(name) in PICTURE
    fun mime(name: String): String = when (val e = ext(name)) {
        "jpg", "jpeg" -> "image/jpeg"
        in PICTURE -> "image/$e"
        "mp3" -> "audio/mpeg"
        in SOUND -> "audio/$e"
        "mkv" -> "video/x-matroska"
        in VIDEO -> "video/$e"
        "pdf" -> "application/pdf"
        "zip" -> "application/zip"
        "apk" -> "application/vnd.android.package-archive"
        else -> "application/octet-stream"
    }
}
