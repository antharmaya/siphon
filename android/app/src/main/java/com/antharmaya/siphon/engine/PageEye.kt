package com.antharmaya.siphon.engine

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.antharmaya.siphon.engine.page.OffScreen
import com.antharmaya.siphon.engine.page.Sheet
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import java.io.ByteArrayInputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Opens a page in the phone's own browser, out of sight, and gives back what it became: most sites
 * build their pictures with a program, so the page as it is sent holds none of them. This is how
 * Siphon reads picture posts without knowing the site.
 *
 * The page sits in a window on a display that only exists in memory. Without one a page believes
 * nobody is looking and doesn't load the pictures further down.
 */
class PageEye(private val context: Context, private val guard: NetGuard, private val blocks: (String, String?) -> Boolean) {
    /** The page after it settled. [url] is where it ended up; [html] has each picture's real size in `data-siphon` and the size it was drawn at in `data-siphon-box`. */
    class Seen(val url: String, val title: String?, val html: String)

    /** Why the page asked for last didn't come, by address: a number below zero is WebViewClient's, 404 and 410 the site's own. */
    private val lost = java.util.Collections.synchronizedMap(object : LinkedHashMap<String, Int>() { override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Int>?) = size > 20 })
    fun lost(url: String): Int? = lost[url]

    init { java.io.File(context.noBackupFilesDir, "picture-engine").let { if (it.exists()) Thread { it.deleteRecursively() }.start() } } // what the engine before this one left behind

    private val main = Handler(Looper.getMainLooper())
    private val one = Semaphore(1) // a page can be heavy; two at once are heavier than twice

    /**
     * Never throws; null when the page didn't open. [signedIn]: with what the person signed in to in
     * Siphon's browser; without it the page meets a stranger. Not for the main thread.
     */
    fun look(url: String, signedIn: Boolean, isCancelled: () -> Boolean = { false }): Seen? {
        if (!url.startsWith("http")) return null
        val until = System.nanoTime() + TimeUnit.SECONDS.toNanos(LONGEST_S)
        if (!one.tryAcquire(LONGEST_S, TimeUnit.SECONDS)) return null
        val sight = AtomicReference<Sight?>()
        return try {
            onMain({ sight.get()?.close() }) { sight.set(open(url, signedIn)) }
            val s = sight.get() ?: return null
            if (!settle(s, until, 12, isCancelled)) return null
            // The site answered with a fault and stayed there: what stands on that page is not what was asked for.
            if (s.fault.get() != 0) { lost[url] = s.fault.get(); return null }
            // What waits further down is loaded on the way there.
            for (i in 1..SCREENS) {
                if (isCancelled()) return null
                if (System.nanoTime() > until || ask(s, "(()=>{const e=document.scrollingElement;if(!e)return'end';const b=e.scrollTop;e.scrollTop=b+innerHeight*.9;return e.scrollTop>b?'on':'end'})()") != "on") break
                Thread.sleep(220)
            }
            Thread.sleep(400)
            // An empty player is waiting for its file.
            for (i in 1..16) { if (isCancelled()) return null; if (System.nanoTime() > until || ask(s, "$ITEM('waits')") != "yes") break; Thread.sleep(500) }
            ask(s, WALL)
            val said = ask(s, TAKE) ?: return null
            val (at, title, html) = Json.parseToJsonElement(said).jsonArray.map { it.jsonPrimitive.content }
            Seen(at, title.trim().ifEmpty { null }, html)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt(); null
        } catch (_: Exception) {
            null
        } catch (_: OutOfMemoryError) {
            null // a page larger than this phone can hold
        } finally {
            sight.get()?.let { s -> main.post { s.close() } }
            one.release()
        }
    }

    /**
     * Opens the page as [look] does (settled, and every part of it loaded on the way down) and hands it to [read],
     * which may take its time: a kept page is read and drawn here. Never throws; null when the page didn't open or
     * [read] had nothing. Not for the main thread.
     */
    fun <T> study(url: String, signedIn: Boolean, isCancelled: () -> Boolean = { false }, read: (Sheet) -> T?): T? {
        if (!url.startsWith("http")) return null
        val until = System.nanoTime() + TimeUnit.SECONDS.toNanos(LONGEST_S)
        if (!one.tryAcquire(LONGEST_S * 3, TimeUnit.SECONDS)) return null
        val sight = AtomicReference<Sight?>()
        return try {
            onMain({ sight.get()?.close() }) { sight.set(open(url, signedIn)) }
            val s = sight.get() ?: return null.also { why("didn't open") }
            // A page kept to read waits for its writing: some first stand still for seconds as an empty frame with a logo.
            if (!settle(s, until, 16, isCancelled, WRITING)) return null.also { why("never settled") }
            if (s.fault.get() != 0) { lost[url] = s.fault.get(); return null.also { why("answered ${s.fault.get()}") } }
            for (i in 1..SCREENS) {
                if (isCancelled()) return null
                if (System.nanoTime() > until || ask(s, "(()=>{const e=document.scrollingElement;if(!e)return'end';const b=e.scrollTop;e.scrollTop=b+innerHeight*.9;return e.scrollTop>b?'on':'end'})()") != "on") break
                Thread.sleep(220)
            }
            ask(s, "(()=>{const e=document.scrollingElement;if(e)e.scrollTop=0;return''})()")
            Thread.sleep(400)
            if (isCancelled()) null else read(Sheet(s.view, s.gone)).also { if (it == null) why("gave nothing to read") }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt(); null
        } catch (e: Exception) {
            null.also { why("$e") }
        } catch (_: OutOfMemoryError) {
            null.also { why("ran out of memory") }
        } finally {
            sight.get()?.let { s -> main.post { s.close() } }
            one.release()
        }
    }

    /** In the test app only: why a studied page gave nothing, for the log. */
    private fun why(said: String) { if (com.antharmaya.siphon.BuildConfig.DEBUG) android.util.Log.i("SiphonPage", said) }

    /** Waits until the page stands still. A page can do that for a while as an empty frame: without a picture yet, it gets [rounds]. False when it was cancelled. */
    private fun settle(s: Sight, until: Long, rounds: Int, isCancelled: () -> Boolean, probe: String = SIZE): Boolean {
        var last = ""
        var still = 0
        while (!s.gone.get() && System.nanoTime() < until && still < (if (last.isEmpty() || last.startsWith("ready 0")) rounds else 2)) {
            Thread.sleep(450)
            if (isCancelled()) return false
            val now = ask(s, probe) ?: continue
            if (!now.startsWith("ready")) continue
            still = if (now == last) still + 1 else 0
            last = now
        }
        return !s.gone.get()
    }

    /** The thing a page is about: where it is, the page that gives it, the name it was given, and what that place wants to see again. */
    class Found(val url: String, val page: String, val name: String?, val cookie: String?, /** The browser's own name: some places give the file only to who asked for the page. */ val agent: String? = null)

    /**
     * Opens the page of one thing and gets to the thing itself: what its player plays, or what its download
     * button gives, up to a few pages in. The file isn't fetched here. Null when the page has nothing to give.
     */
    fun find(url: String, signedIn: Boolean, isCancelled: () -> Boolean = { false }): Found? {
        if (!url.startsWith("http")) return null
        val until = System.nanoTime() + TimeUnit.SECONDS.toNanos(FIND_S)
        if (!one.tryAcquire(FIND_S, TimeUnit.SECONDS)) return null
        val sight = AtomicReference<Sight?>()
        val given = AtomicReference<Pair<String, String?>?>()
        val played = AtomicReference<String?>() // what a player asked for by itself, when the page only shows a blob
        var agent: String? = null
        return try {
            onMain({ sight.get()?.close() }) {
                sight.set(open(url, signedIn) { played.compareAndSet(null, it) })
                sight.get()?.view?.let { v ->
                    // It may play, or many players never ask for their file. Nobody hears it.
                    v.settings.mediaPlaybackRequiresUserGesture = false
                    if (WebViewFeature.isFeatureSupported(WebViewFeature.MUTE_AUDIO)) WebViewCompat.setAudioMuted(v, true)
                    agent = v.settings.userAgentString
                }
                // The button's answer is only written down; Siphon's own downloader brings the file.
                sight.get()?.view?.setDownloadListener { to, _, said, type, _ -> if (to.startsWith("http")) given.compareAndSet(null, to to said?.takeIf { it.isNotBlank() }?.let { android.webkit.URLUtil.guessFileName(to, it, type) }) }
            }
            val s = sight.get() ?: return null
            fun held(at: String, page: String, name: String?) = Found(at, page, name, cookies(s, at), agent)
            if (!settle(s, until, 4, isCancelled)) return null
            var at = ask(s, "location.href") ?: url
            repeat(4) {
                var pressed = false
                for (i in 0 until 16) {
                    if (isCancelled() || s.gone.get() || System.nanoTime() > until) return null
                    given.get()?.let { (to, name) -> return held(to, at, name) }
                    ask(s, "$ITEM('quiet')")
                    val media = ask(s, "$ITEM('media')")?.ifEmpty { null } ?: played.get()
                    val now = ask(s, "location.href") ?: at
                    if (!media.isNullOrEmpty()) return held(media, now, null)
                    if (now != at) { at = now; if (!settle(s, until, 4, isCancelled)) return null; break }
                    // An empty player gets a moment before anything is pressed.
                    if (!pressed && (i >= 6 || ask(s, "$ITEM('waits')") != "yes")) { pressed = true; if (ask(s, "$ITEM('press')") == "") return null }
                    Thread.sleep(500)
                }
            }
            null
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt(); null
        } catch (_: Exception) {
            null
        } catch (_: OutOfMemoryError) {
            null // a page larger than this phone can hold
        } finally {
            sight.get()?.let { s -> main.post { s.close() } }
            one.release()
        }
    }

    private fun cookies(s: Sight, url: String): String? {
        var said: String? = null
        runCatching { onMain { said = if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) WebViewCompat.getProfile(s.view).cookieManager.getCookie(url) else CookieManager.getInstance().getCookie(url) } }
        return said?.takeIf { it.isNotBlank() }
    }

    private fun script(name: String) = context.assets.open("page/$name").bufferedReader().use { it.readText().trim() }
    /** Shared word for word with the desktop (src/siphon/resolve). */
    private val WALL by lazy { script("wall.js") }
    private val ITEM by lazy { script("item.js") }

    private class Sight(val view: WebView, val stage: OffScreen, val gone: java.util.concurrent.atomic.AtomicBoolean, /** What a site said when its own page went wrong; 0 while it is well. */ val fault: java.util.concurrent.atomic.AtomicInteger) {
        fun close() {
            runCatching { view.stopLoading(); (view.parent as? ViewGroup)?.removeView(view); view.destroy() }
            stage.close()
        }
    }

    /** [late]: nobody waits any more by the time it was done, so what it opened has to go again. */
    private fun onMain(late: () -> Unit = {}, block: () -> Unit) {
        val done = CountDownLatch(1)
        val left = java.util.concurrent.atomic.AtomicBoolean(false)
        var why: Throwable? = null
        main.post {
            if (left.get()) return@post
            try { block() } catch (e: Throwable) { why = e } finally { done.countDown() }
            if (left.get()) runCatching(late)
        }
        if (!done.await(8, TimeUnit.SECONDS)) left.set(true)
        if (left.get()) throw IllegalStateException("The phone was too busy")
        why?.let { throw IllegalStateException(it) }
    }

    /** What [code] says, or null when the page doesn't answer. */
    private fun ask(s: Sight, code: String): String? {
        if (s.gone.get()) return null
        val done = CountDownLatch(1)
        var said: String? = null
        main.post { runCatching { s.view.evaluateJavascript(code) { said = it; done.countDown() } }.onFailure { done.countDown() } }
        if (!done.await(6, TimeUnit.SECONDS)) return null
        return said?.let { runCatching { (Json.parseToJsonElement(it) as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }.getOrNull() }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun open(url: String, signedIn: Boolean, onMedia: (String) -> Unit = {}): Sight? {
        val apart = WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)
        // On an older phone browser there is one jar for everything: a stranger can't be played with a sign-in in it.
        if (!signedIn && !apart && !CookieManager.getInstance().getCookie(url).isNullOrBlank()) return null
        val stage = OffScreen.open(context, WIDE, TALL, "Siphon page")
        val view = runCatching { WebView(stage.context) }.getOrElse { stage.close(); throw it }
        val gone = java.util.concurrent.atomic.AtomicBoolean(false)
        val failed = gone // there is nothing to read either way
        lost.remove(url)
        val fault = java.util.concurrent.atomic.AtomicInteger(0)
        val sight = { Sight(view, stage, gone, fault) }
        try {
            if (!signedIn && apart) WebViewCompat.setProfile(view, ProfileStore.getInstance().getOrCreateProfile("stranger").name)
            view.settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                mediaPlaybackRequiresUserGesture = true
                allowFileAccess = false
                allowContentAccess = false
                Self.say(this)
            }
            val page = AtomicReference(url)
            view.webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = !request.url.toString().startsWith("http")
                override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) { if (url != null) page.set(url) }
                override fun onReceivedError(view: WebView, request: WebResourceRequest, error: android.webkit.WebResourceError) { if (request.isForMainFrame) { lost[url] = error.errorCode; failed.set(true) } }
                override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, answer: WebResourceResponse) { if (request.isForMainFrame) { if (answer.statusCode in setOf(404, 410)) { lost[url] = answer.statusCode; failed.set(true) } else if (answer.statusCode in 500..599) fault.set(answer.statusCode) } }
                override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean { gone.set(true); return true } // the page fell over; the app doesn't
                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                    // Asked for anew, as after a check it passed: what the site said before no longer counts. The answer's own code is told before the page "starts".
                    if (request.isForMainFrame) fault.set(0)
                    val host = request.url.host ?: return null
                    val ad = !request.isForMainFrame && blocks(host, runCatching { android.net.Uri.parse(page.get()).host }.getOrNull())
                    // A public page doesn't get to look around the network this phone is on.
                    val shut = ad || guard.inward(request.url.toString(), url)
                    if (!shut && MEDIA.containsMatchIn(request.url.path.orEmpty())) onMedia(request.url.toString())
                    return if (shut) WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0))) else null
                }
            }
            stage.show(view, WIDE, TALL)
            view.loadUrl(url)
            return sight()
        } catch (e: Exception) {
            sight().close()
            throw e
        }
    }

    private companion object {
        val MEDIA = Regex("""\.(mp4|m4v|mov|webm|mkv|mp3|m4a|flac|ogg|opus|m3u8|mpd)$""", RegexOption.IGNORE_CASE)
        const val WIDE = 824
        const val TALL = 1830
        const val SCREENS = 14
        const val LONGEST_S = 22L
        const val FIND_S = 45L
        /** As [SIZE], but "ready 0" until the page shows some writing of its own. */
        const val WRITING = "document.readyState==='loading'?'wait':'ready '+((document.body&&document.body.innerText.length>=400)?1:0)+' '+[...document.images].filter(i=>i.naturalWidth>=240&&i.naturalHeight>=100).length+' '+document.title.length+' '+Math.round(document.documentElement.outerHTML.length/2000)"
        const val SIZE = "document.readyState==='loading'?'wait':'ready '+[...document.images].filter(i=>i.naturalWidth>=240&&i.naturalHeight>=100).length+' '+document.title.length+' '+Math.round(document.documentElement.outerHTML.length/2000)"
        val TAKE = """
            (()=>{
              for (const i of document.images) { if (i.naturalWidth) i.setAttribute('data-siphon', i.naturalWidth + 'x' + i.naturalHeight); const r = i.getBoundingClientRect(); if (r.width && r.height) i.setAttribute('data-siphon-box', Math.round(r.width) + 'x' + Math.round(r.height)); if (i.currentSrc && !i.getAttribute('src')) i.setAttribute('src', i.currentSrc) }
              const m = document.querySelector('meta[property="og:title"],meta[name="twitter:title"]');
              return JSON.stringify([location.href, (m && m.content) || document.title || '', document.documentElement.outerHTML.slice(0, 3000000)])
            })()
        """.trimIndent()
    }
}
