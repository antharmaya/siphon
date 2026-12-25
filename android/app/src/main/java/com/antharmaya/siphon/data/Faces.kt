package com.antharmaya.siphon.data

import android.content.Context
import com.antharmaya.siphon.engine.PagePeek
import com.antharmaya.siphon.engine.guarded
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.security.MessageDigest

/** A link's title and picture. */
@Serializable
data class Face(val title: String? = null, val image: String? = null)

/**
 * What a saved file came from, kept after its job leaves the list. [picture] is a file on the phone. [page]: for a kept
 * page, its readable copy in the app's storage, which the reader opens instead of the file.
 */
@Serializable
data class Kept(val url: String, val title: String? = null, val picture: String? = null, val page: String? = null)

/** [looking]: links whose picture is being fetched right now. */
data class FaceState(val faces: Map<String, Face> = emptyMap(), val kept: Map<String, Kept> = emptyMap(), val looking: Set<String> = emptySet()) {
    fun of(url: String): Face? = faces[url]
}

/**
 * Remembers what every link looks like, wherever its download runs. A machine's job list has no
 * pictures, and many sites list a channel without them; this fills both in from each page's own
 * preview, a few at a time, and keeps a copy of the picture beside each saved file.
 */
class Faces(
    private val context: Context,
    private val scope: CoroutineScope,
    private val peek: (String) -> PagePeek.Peek?,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val facesFile = File(context.filesDir, "faces.json")
    private val keptFile = File(context.filesDir, "kept.json")
    private val pictures = File(context.filesDir, "pictures")
    private val gate = Semaphore(4)
    private val missed = HashSet<String>()
    private val http by lazy { OkHttpClient().guarded() }

    private val _state = MutableStateFlow(FaceState(read(facesFile), read(keptFile)))
    val state: StateFlow<FaceState> = _state

    private inline fun <reified T> read(f: File): Map<String, T> =
        runCatching { json.decodeFromString<Map<String, T>>(f.readText()) }.getOrDefault(emptyMap())

    @Synchronized
    private fun save() = runCatching {
        val s = _state.value
        facesFile.writeText(json.encodeToString(s.faces))
        keptFile.writeText(json.encodeToString(s.kept))
    }

    /** Something already known about a link: a listing's title, a look's picture. Never forgets what it had. */
    fun learn(known: Map<String, Face>) {
        val useful = known.filterValues { it.title != null || it.image != null }
        if (useful.isEmpty()) return
        _state.update { s -> s.copy(faces = trim(s.faces + useful.mapValues { (u, f) -> Face(f.title ?: s.faces[u]?.title, f.image ?: s.faces[u]?.image) })) }
        save()
    }

    private fun trim(m: Map<String, Face>) = if (m.size <= MAX) m else m.entries.drop(m.size - MAX).associate { it.key to it.value }

    /** Fetch the pictures still missing for [urls], first ones first. Asking twice costs nothing. */
    fun want(urls: List<String>) {
        val todo = synchronized(missed) {
            urls.distinct().filter { u -> u.startsWith("http") && u !in missed && u !in _state.value.looking && _state.value.faces[u]?.image == null }
        }
        if (todo.isEmpty()) return
        _state.update { it.copy(looking = it.looking + todo) }
        todo.forEach { u ->
            scope.launch {
                val p = gate.withPermit { peek(u) }
                if (p?.image == null) synchronized(missed) { missed += u }
                _state.update { s ->
                    val had = s.faces[u]
                    val face = if (p == null) had else Face(had?.title ?: p.title, p.image ?: had?.image)
                    s.copy(faces = if (face == null) s.faces else trim(s.faces + (u to face)), looking = s.looking - u)
                }
                if (p != null) save()
            }
        }
    }

    /** Remember what saved files came from, and keep their picture on the phone. */
    fun keep(uris: List<String>, url: String, title: String?, image: String?) {
        val new = uris.filter { it.isNotBlank() && _state.value.kept[it]?.picture == null }
        if (new.isEmpty()) return
        _state.update { s -> s.copy(kept = s.kept + new.associateWith { Kept(url, title ?: s.faces[url]?.title, s.kept[it]?.picture, s.kept[it]?.page) }) }
        save()
        scope.launch {
            val from = image ?: _state.value.faces[url]?.image ?: gate.withPermit { peek(url) }?.image ?: return@launch
            val file = download(from) ?: return@launch
            _state.update { s -> s.copy(kept = s.kept.mapValues { (u, k) -> if (u in new) k.copy(picture = file.toURI().toString()) else k }) }
            save()
        }
    }

    /** A kept page: its title, and the readable copy [page] that stands behind its file [uri]. */
    fun keepPage(uri: String, url: String, title: String, page: String?) {
        _state.update { s -> s.copy(kept = s.kept + (uri to (s.kept[uri] ?: Kept(url)).copy(url = url, title = title, page = page))) }
        save()
    }

    fun forget(uri: String) {
        val gone = _state.value.kept[uri] ?: return
        _state.update { s -> s.copy(kept = s.kept - uri) }
        // The readable copy goes with the file it stands behind, unless another file of the same page still has it.
        gone.page?.takeIf { p -> _state.value.kept.values.none { it.page == p } }?.let { runCatching { File(it).delete() } }
        // One picture can serve several files from the same post.
        gone.picture?.takeIf { p -> _state.value.kept.values.none { it.picture == p } }?.let { runCatching { File(java.net.URI(it)).delete() } }
        save()
    }

    private fun download(image: String): File? = runCatching {
        val name = MessageDigest.getInstance("SHA-1").digest(image.toByteArray()).joinToString("") { "%02x".format(it) }
        pictures.mkdirs()
        val f = File(pictures, name)
        if (f.length() > 0) return f
        http.newCall(Request.Builder().url(image).build()).execute().use { r ->
            if (!r.isSuccessful || r.header("Content-Type")?.startsWith("image/") == false) return null
            val src = r.body.source()
            src.request(MAX_PICTURE + 1)
            if (src.buffer.size > MAX_PICTURE) return null
            f.writeBytes(src.buffer.readByteArray())
        }
        f.takeIf { it.length() > 0 }
    }.getOrNull()

    private companion object {
        const val MAX = 1500
        const val MAX_PICTURE = 6_000_000L
    }
}
