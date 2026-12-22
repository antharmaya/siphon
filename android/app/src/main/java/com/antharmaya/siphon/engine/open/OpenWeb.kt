package com.antharmaya.siphon.engine.open

import com.antharmaya.siphon.engine.Asked
import com.antharmaya.siphon.engine.EmbedFinder
import com.antharmaya.siphon.engine.asked
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * [OpenPosts] on the phone's network. It always asks as a visitor: no sign-in is sent. [client] has to carry
 * the [com.antharmaya.siphon.engine.NetGuard], so no address a page names leads into the local network.
 */
class OpenWeb(client: OkHttpClient) {
    private val http = client.newBuilder().connectTimeout(5, TimeUnit.SECONDS).readTimeout(6, TimeUnit.SECONDS).callTimeout(8, TimeUnit.SECONDS).build()

    /** The post at [url], or null. Never throws. */
    fun read(url: String, cap: Int = OpenPosts.CAP): OpenPost? = runCatching { OpenPosts { at, accept -> ask(at, accept, Asked(url)) }.read(url, cap) }.getOrNull()

    private fun ask(at: String, accept: String, asked: Asked): Answer? = runCatching {
        val req = Request.Builder().url(at).asked(asked).header("User-Agent", EmbedFinder.UA).header("Accept", accept).header("Accept-Language", "en").build()
        http.newCall(req).execute().use { r ->
            val type = r.header("Content-Type").orEmpty().lowercase()
            if (!r.isSuccessful || !("html" in type || "json" in type)) return null
            val source = r.body.source()
            if (source.request(MAX_BYTES + 1)) return null
            Answer(r.request.url.toString(), type, source.buffer.readUtf8())
        }
    }.getOrNull()

    private companion object {
        const val MAX_BYTES = 8_000_000L // the manifest of a long book is a few MB
    }
}
