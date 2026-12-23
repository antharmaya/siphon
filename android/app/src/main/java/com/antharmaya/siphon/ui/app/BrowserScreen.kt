package com.antharmaya.siphon.ui.app

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Message
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.webkit.ServiceWorkerClientCompat
import androidx.webkit.ServiceWorkerControllerCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.antharmaya.siphon.R
import com.antharmaya.siphon.data.SiphonPrefs
import com.antharmaya.siphon.engine.Blocker
import com.antharmaya.siphon.engine.WebViewSniffer
import com.antharmaya.siphon.engine.page.PageBridge
import com.antharmaya.siphon.engine.page.PageRecording
import com.antharmaya.siphon.model.SiphonFormatters
import com.antharmaya.siphon.model.SniffedMedia
import com.antharmaya.siphon.ui.engine.Streams
import com.antharmaya.siphon.ui.engine.rgb
import com.antharmaya.siphon.ui.screens.CapturePick
import com.antharmaya.siphon.ui.screens.CaptureSheet
import com.antharmaya.siphon.ui.theme.LocalLook
import com.antharmaya.siphon.ui.theme.Night
import java.io.ByteArrayInputStream
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive

/** A video with no address of its own: the page builds it in memory. */
private const val IN_MEMORY = "blob-hint"

/** How far a recording is: [bytes] written, and where the page's player says it is. */
class Written(val bytes: Long, val place: PageRecording.Place?) {
    val done get() = bytes > 0 && place != null && (place.ended || place.length > 0 && place.at >= place.length - 0.6)
    val part get() = place?.takeIf { it.length > 0 }?.let { (it.at / it.length).toFloat().coerceIn(0f, 1f) } ?: 0f
    val words: String get() {
        if (bytes == 0L) return "Press play on the page to begin"
        val at = SiphonFormatters.formatDuration(place?.at ?: 0.0).ifBlank { "0:00" }
        val of = SiphonFormatters.formatDuration(place?.length)
        return "$at${if (of.isBlank()) "" else " of $of"}, ${SiphonFormatters.formatBytes(bytes)}. Keep this page open"
    }
}

/** The browser's one row of actions, and the line above it when there is something to say. */
@Composable
fun BrowserActions(found: Int, inMemory: Boolean, locked: Boolean, saving: Written?, signIn: Boolean, busy: Boolean, onDone: () -> Unit, onPage: () -> Unit, onSee: () -> Unit, onSave: () -> Unit, onStop: (keep: Boolean) -> Unit) =
    Column(Modifier.fillMaxWidth().padding(16.dp, 12.dp), Arrangement.spacedBy(10.dp)) {
        if (saving != null) Say(saving.words, Night.Ink, 15.sp, modifier = Modifier.padding(horizontal = 6.dp))
        else if (locked && !signIn) Say("This video only plays in the site's own player. The rest of the page can be taken.", Night.Ink, 15.sp, modifier = Modifier.padding(horizontal = 6.dp))
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
            when {
                signIn -> MainButton("I'm signed in, try the download again", onDone)
                saving != null -> {
                    QuietButton("Cancel", { onStop(false) }, Modifier.weight(1f))
                    MainButton("Keep this much", { onStop(true) }, Modifier.weight(1f), enabled = saving.bytes > 0)
                }
                found == 0 && !inMemory -> MainButton(if (busy) "Looking at the page" else "Take from this page", onPage, enabled = !busy)
                else -> {
                    QuietButton(if (busy) "Looking" else "This page", onPage, Modifier.weight(1f))
                    if (found == 0) MainButton("Save as it plays", onSave, Modifier.weight(1f))
                    else (found + if (inMemory) 1 else 0).let { n -> MainButton(if (n == 1) "Get what plays" else "See $n playing", onSee, Modifier.weight(1f)) }
                }
            }
        }
    }

/** What was held down on a page: a picture, a link, or a picture that is a link. */
private class Touched(val picture: String?, val link: String?)

/**
 * Siphon's own browser. What plays on a page can be kept, and so can its pictures and files, read as the
 * page stands after its own scripts have run. Ads and trackers stay out, and a page can't open windows
 * or other apps by itself. With [signIn] it is there for one thing only, so its button says that instead.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun BrowserScreen(
    initialUrl: String,
    onDismiss: () -> Unit,
    onPickMedia: (SniffedMedia) -> Unit,
    onGrab: (List<CapturePick>) -> Unit,
    /** Shows what a page holds: its address, its code, its title. False when there was nothing. */
    onPage: suspend (String, String, String?) -> Boolean,
    onSay: (String) -> Unit,
    blocker: Blocker,
    prefs: SiphonPrefs,
    /** Where the browser was, kept while another screen is in front. */
    kept: Bundle,
    /** Makes room for writing down a video that the page builds in memory (engine/page). */
    newRecording: () -> PageRecording,
    onRecorded: (PageRecording, SniffedMedia) -> Unit,
    signIn: Boolean = false,
) {
    var urlInput by remember { mutableStateOf(initialUrl) }
    var pageTitle by remember { mutableStateOf("") }
    var progress by remember { mutableIntStateOf(0) }
    var showCaptured by remember { mutableStateOf(false) }
    var canGoBack by remember { mutableStateOf(false) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    /** The part of Android that draws pages fell over: how often, and whether it did so again at once. */
    var falls by remember { mutableIntStateOf(0) }
    val about = LocalContext.current
    var heavy by remember { mutableStateOf(!webThere(about)) }
    var fellAt by remember { mutableLongStateOf(0L) }
    /** The page itself didn't come: why, for the person. */
    var lost by remember { mutableStateOf<String?>(null) }
    var locked by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var block by remember { mutableStateOf(prefs.blockAds) }
    var touched by remember { mutableStateOf<Touched?>(null) }
    val captured = remember { mutableStateListOf<SniffedMedia>() }
    val focus = LocalFocusManager.current
    val clip = LocalClipboardManager.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    fun addCaptured(item: SniffedMedia) { if (captured.none { it.url == item.url }) captured.add(0, item) }
    fun from(page: String) = mapOf("Referer" to page)
    var saving by remember { mutableStateOf<PageRecording?>(null) }
    var written by remember { mutableStateOf(Written(0, null)) }
    // The page the browser is really on: what is typed above may not be opened yet.
    var shown by remember { mutableStateOf(initialUrl) }
    fun onPageNow(kind: String) = SniffedMedia(shown, kind, "text/html", pageTitle.ifBlank { null }, from(shown))
    fun quiet() { saving = null; webViewRef?.apply { settings.mediaPlaybackRequiresUserGesture = true; keepScreenOn = false } }
    val bridge = remember {
        PageBridge(
            onPlays = { webViewRef?.let { v -> v.post { addCaptured(onPageNow(IN_MEMORY)) } } },
            onLocked = { webViewRef?.let { v -> v.post { locked = true; quiet(); captured.removeAll { it.kind == IN_MEMORY } } } },
            onShut = { webViewRef?.let { v -> v.post { onSay("Kept an ad window shut") } } },
        )
    }
    /** From the beginning: a player is handed each piece only once, so the page starts again with someone listening. */
    fun save() {
        val v = webViewRef ?: return
        if (saving != null) return
        written = Written(0, null)
        saving = newRecording().also(bridge::save)
        v.settings.mediaPlaybackRequiresUserGesture = false
        v.keepScreenOn = true
        v.reload()
    }
    fun stop(keep: Boolean) {
        val r = saving ?: return
        bridge.stop()
        quiet()
        if (!keep) r.drop() else if (r.finish()) onRecorded(r, onPageNow("page")) else onSay("Nothing had played yet")
    }
    saving?.let { r ->
        LaunchedEffect(r) {
            var still = 0
            while (true) {
                delay(500)
                val now = Written(r.size, r.place)
                // At its end, and nothing more has come for a while: an advert also ends, but then the video begins.
                still = if (now.bytes == written.bytes && now.done) still + 1 else 0
                written = now
                r.full?.let { onSay(it); stop(keep = true) }
                if (still >= 10) stop(keep = true)
            }
        }
    }
    // Leaving keeps what has played: half an hour of it can't be had back, and a file is easily deleted.
    DisposableEffect(Unit) { onDispose { stop(keep = true) } }
    fun take() {
        val view = webViewRef ?: return
        if (busy) return
        busy = true
        view.evaluateJavascript("document.documentElement.outerHTML") { said ->
            val at = view.url ?: urlInput
            val html = runCatching { (Json.parseToJsonElement(said) as JsonPrimitive).content }.getOrDefault("")
            scope.launch {
                val found = runCatching { onPage(at, html, pageTitle.ifBlank { null }) }.getOrDefault(false)
                busy = false
                // Nothing on the page itself: the other engines may know the site.
                if (!found) onPickMedia(SniffedMedia(at, "page", "text/html", pageTitle.ifBlank { null }, from(at)))
            }
        }
    }

    // The phone's back goes back a page first, as in any browser.
    BackHandler(canGoBack || saving != null) { if (saving != null) stop(keep = true) else webViewRef?.goBack() }

    Column(Modifier.fillMaxSize().background(Night.Bg).statusBarsPadding().navigationBarsPadding().imePadding()) {
        Row(Modifier.fillMaxWidth().padding(16.dp, 10.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            RoundButton(R.drawable.ph_x, "Close the browser", onDismiss)
            BasicTextField(
                urlInput, { urlInput = it }, Modifier.weight(1f).height(48.dp).clip(rounded(24.dp)).background(Night.Panel).semantics { contentDescription = "Address" },
                textStyle = TextStyle(color = Night.Ink, fontSize = 16.sp, fontWeight = FontWeight.Medium), singleLine = true, cursorBrush = SolidColor(LocalLook.current.accent.color),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { stop(keep = true); normalizeWebUrl(urlInput).let { urlInput = it; webViewRef?.loadUrl(it) }; focus.clearFocus() }),
                decorationBox = { inner -> Box(Modifier.padding(horizontal = 18.dp), Alignment.CenterStart) { inner() } },
            )
            RoundButton(R.drawable.ph_dots_three, "More", { menu = true })
        }
        Box(Modifier.fillMaxWidth().height(3.dp)) {
            val part = if (saving != null) written.part else (progress / 100f).takeIf { progress in 1..99 }
            if (part != null) Box(Modifier.fillMaxHeight().fillMaxWidth(part).background(Brush.horizontalGradient(Streams.LAGOON.map { rgb(it) })))
        }
        if (heavy) Column(Modifier.weight(1f).fillMaxWidth().padding(24.dp), Arrangement.spacedBy(14.dp, Alignment.CenterVertically)) {
            Say(if (falls == 0) "This phone's web part is missing or being updated. Try again in a moment." else "This page is too heavy for this phone and fell over.", color = Night.Ink, size = 18.sp)
            SmallButton("Load it again", { if (webThere(context)) { heavy = false; fellAt = 0 } })
        } else androidx.compose.runtime.key(falls) { Box(Modifier.weight(1f).fillMaxWidth()) { AndroidView(
            modifier = Modifier.fillMaxSize(),
            onRelease = { if (webViewRef === it) webViewRef = null; if (it.tag != FELL) { kept.clear(); it.saveState(kept) }; runCatching { it.destroy() } }, // or its sound would play on after the browser is gone
            factory = { ctx ->
                WebView(ctx).apply {
                    val listener = ctx.assets.open("page/listen.js").bufferedReader().use { it.readText() }
                    // Read on other threads, so kept apart from the view.
                    val at = java.util.concurrent.atomic.AtomicReference(initialUrl)
                    fun host(u: String?) = runCatching { Uri.parse(u).host }.getOrNull()
                    val empty = { WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0))) }
                    fun seen(request: WebResourceRequest): WebResourceResponse? {
                        val h = request.url?.host
                        if (block && !request.isForMainFrame && h != null && blocker.rules.blocks(h, host(at.get()))) return empty()
                        WebViewSniffer.classifyRequest(request, at.get(), null)?.let { hit -> post { addCaptured(hit.copy(title = pageTitle.takeIf { it.isNotBlank() })) } }
                        return null
                    }
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.mediaPlaybackRequiresUserGesture = true
                    settings.builtInZoomControls = true
                    settings.displayZoomControls = false
                    settings.setSupportMultipleWindows(true) // so a new window is asked for, not just opened
                    // Many sites, sign-ins above all, turn away a page shown inside an app; this is the phone's own Chrome.
                    settings.userAgentString = settings.userAgentString.replace("; wv)", ")").replace(Regex(" Version/[0-9.]+"), "")
                    hear(bridge)
                    // From the page's first moment, in every frame; older phones get it a little later.
                    val early = WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
                    if (early) WebViewCompat.addDocumentStartJavaScript(this, listener, setOf("*"))
                    if (WebViewFeature.isFeatureSupported(WebViewFeature.SERVICE_WORKER_BASIC_USAGE) && WebViewFeature.isFeatureSupported(WebViewFeature.SERVICE_WORKER_SHOULD_INTERCEPT_REQUEST)) {
                        ServiceWorkerControllerCompat.getInstance().setServiceWorkerClient(object : ServiceWorkerClientCompat() { override fun shouldInterceptRequest(request: WebResourceRequest) = seen(request) })
                    }
                    webChromeClient = object : WebChromeClient() {
                        override fun onProgressChanged(view: WebView?, newProgress: Int) { progress = newProgress }
                        override fun onReceivedTitle(view: WebView?, title: String?) { pageTitle = title.orEmpty() }

                        /** A window the person asked for opens here instead; one they didn't, or an ad, doesn't open. */
                        override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message): Boolean {
                            if (!isUserGesture) return false
                            val stand = WebView(view.context)
                            stand.webViewClient = object : WebViewClient() {
                                override fun onRenderProcessGone(v: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean { v.post { runCatching { v.destroy() } }; return true }
                                override fun shouldOverrideUrlLoading(v: WebView, request: WebResourceRequest): Boolean {
                                    val u = request.url.toString()
                                    val h = request.url.host
                                    view.post { stand.destroy() }
                                    if (h != null && block && blocker.rules.blocksWindow(h, host(at.get()))) onSay("Kept an ad window shut") else if (u.startsWith("http")) view.loadUrl(u)
                                    return true
                                }
                            }
                            (resultMsg.obj as WebView.WebViewTransport).webView = stand
                            resultMsg.sendToTarget()
                            return true
                        }
                    }
                    webViewClient = object : WebViewClient() {
                        /** Without this answer Android closes the whole app along with the page. */
                        override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean {
                            view.tag = FELL
                            view.post {
                                stop(keep = true)
                                val now = System.currentTimeMillis()
                                kept.clear()
                                heavy = now - fellAt < 30_000 // once is an accident and the page simply comes back
                                fellAt = now
                                falls++
                            }
                            return true
                        }

                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                            val u = request.url.toString()
                            val h = request.url.host
                            return when {
                                u.startsWith("magnet:", true) -> { onPickMedia(SniffedMedia(u, "page", "text/html", null, emptyMap())); true }
                                // A page may not start other apps from here.
                                !u.startsWith("http") -> { if (request.hasGesture()) onSay("That link opens another app, so Siphon left it"); true }
                                block && request.isForMainFrame && h != null && !request.hasGesture() && blocker.rules.blocksWindow(h, host(at.get())) -> { onSay("Stopped the page from sending you to an ad"); true }
                                else -> false
                            }
                        }

                        override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
                            // Gone to another page: what the last one played is kept.
                            if ((saving?.size ?: 0) > 0) stop(keep = true)
                            if (!url.isNullOrBlank()) { at.set(url); urlInput = url; shown = url }
                            locked = false
                            lost = null
                            captured.clear()
                            if (!early) view.evaluateJavascript(listener, null)
                        }

                        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: android.webkit.WebResourceError) {
                            if (request.isForMainFrame) lost = lostWords(error.errorCode)
                        }

                        override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
                            canGoBack = view.canGoBack()
                            if (!url.isNullOrBlank()) { at.set(url); urlInput = url; shown = url }
                            if (!early) view.evaluateJavascript(listener, null) // it starts only once
                        }

                        override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest): WebResourceResponse? = seen(request)
                    }
                    // A file the page hands over goes the same way as any other link.
                    setDownloadListener { url, agent, _, mime, _ ->
                        val headers = buildMap { put("Referer", at.get()); put("User-Agent", agent); CookieManager.getInstance().getCookie(url)?.let { put("Cookie", it) } }
                        if (url.startsWith("http")) onPickMedia(SniffedMedia(url, "page", mime.orEmpty(), null, headers)) else onSay("The page made this file inside itself. Siphon can't take those yet")
                    }
                    setOnLongClickListener {
                        val r = hitTestResult
                        when (r.type) {
                            WebView.HitTestResult.IMAGE_TYPE -> { touched = r.extra?.takeIf { it.startsWith("http") }?.let { Touched(it, null) }; touched != null }
                            WebView.HitTestResult.SRC_ANCHOR_TYPE -> { touched = r.extra?.let { Touched(null, it) }; touched != null }
                            WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE -> {
                                // Android gives the picture here; the link has to be asked for.
                                val picture = r.extra?.takeIf { it.startsWith("http") }
                                requestFocusNodeHref(android.os.Handler(android.os.Looper.getMainLooper()) { m -> touched = Touched(picture, m.data.getString("url")).takeIf { it.picture != null || it.link != null }; true }.obtainMessage())
                                true
                            }
                            else -> false
                        }
                    }
                    webViewRef = this
                    if (kept.isEmpty || restoreState(kept) == null) loadUrl(normalizeWebUrl(if (falls == 0) initialUrl else shown))
                }
            },
        )
            lost?.let { why ->
                Column(Modifier.fillMaxSize().background(Night.Bg).padding(24.dp), Arrangement.spacedBy(12.dp, Alignment.CenterVertically)) {
                    Big("This phone couldn't reach ${SiphonFormatters.host(shown)}", 26.sp)
                    Say(why, size = 17.sp)
                    Gap(8.dp)
                    MainButton("Load it again", { webViewRef?.loadUrl(shown) }, Modifier.fillMaxWidth(), icon = R.drawable.ph_arrow_clockwise)
                }
            }
        } }
        if (lost == null) BrowserActions(
            captured.count { it.kind != IN_MEMORY }, captured.any { it.kind == IN_MEMORY }, locked, written.takeIf { saving != null }, signIn, busy,
            onDone = onDismiss, onPage = ::take, onSee = { showCaptured = true }, onSave = ::save, onStop = ::stop,
        )
    }

    if (showCaptured) CaptureSheet(
        captured, { showCaptured = false },
        onMoreOptions = { showCaptured = false; onPickMedia(it) },
        onGrab = { picks ->
            showCaptured = false
            val (memory, rest) = picks.partition { it.media.kind == IN_MEMORY }
            if (rest.isNotEmpty()) onGrab(rest)
            if (memory.isNotEmpty()) save()
        },
    )
    if (menu) DeedSheet(pageTitle.ifBlank { SiphonFormatters.host(urlInput) }, SiphonFormatters.host(urlInput), listOf(
        Deed(R.drawable.ph_arrow_clockwise, "Load it again") { stop(keep = true); webViewRef?.reload() },
        Deed(R.drawable.ph_shield_check, if (block) "Let ads through" else "Keep ads out") { block = !block; prefs.blockAds = block; webViewRef?.reload(); onSay(if (block) "Ads and trackers stay out" else "Ads and trackers are let through") },
        Deed(R.drawable.ph_copy, "Copy the address") { clip.setText(AnnotatedString(urlInput)); onSay("Copied") },
        Deed(R.drawable.ph_arrow_square_out, "Open in another browser") { runCatching { context.startActivity(Intent.createChooser(Intent(Intent.ACTION_VIEW, Uri.parse(urlInput)), null)) } },
    ), { menu = false }) { Box(Modifier.fillMaxSize().background(Night.PanelHigh), Alignment.Center) { Ic(R.drawable.ph_globe_simple, null, 32.dp) } }
    touched?.let { t ->
        val page = urlInput
        DeedSheet(if (t.picture != null) "This picture" else "This link", SiphonFormatters.host(t.link ?: t.picture.orEmpty()), listOfNotNull(
            t.picture?.let { p -> Deed(R.drawable.ph_image, "Get the picture") { onPickMedia(SniffedMedia(p, "page", "image/*", null, from(page))) } },
            t.link?.takeIf { it.startsWith("http") || it.startsWith("magnet:") }?.let { l -> Deed(R.drawable.ph_download_simple, "Get what the link holds") { onPickMedia(SniffedMedia(l, "page", "text/html", null, from(page))) } },
            t.link?.takeIf { it.startsWith("http") }?.let { l -> Deed(R.drawable.ph_globe_simple, "Open it") { webViewRef?.loadUrl(l) } },
            Deed(R.drawable.ph_copy, if (t.link != null) "Copy the link" else "Copy its address") { clip.setText(AnnotatedString(t.link ?: t.picture.orEmpty())); onSay("Copied") },
        ), { touched = null }) { if (t.picture != null) Picture(listOf(t.picture), t.picture, Modifier.fillMaxSize()) else Box(Modifier.fillMaxSize().background(Night.PanelHigh), Alignment.Center) { Ic(R.drawable.ph_globe_simple, null, 32.dp) } }
    }
}

private const val FELL = "fell"

/** Why a page didn't come, and what helps. */
internal fun lostWords(code: Int): String = when (code) {
    WebViewClient.ERROR_HOST_LOOKUP -> "There is no such address, or the internet connection is gone for a moment."
    WebViewClient.ERROR_TIMEOUT -> "The site took too long to answer. It may be busy, or the connection is weak here."
    WebViewClient.ERROR_CONNECT, WebViewClient.ERROR_IO, WebViewClient.ERROR_UNKNOWN -> "The connection didn't get through. This often passes in a moment; if not, change from mobile data to Wi-Fi, or the other way round."
    WebViewClient.ERROR_FAILED_SSL_HANDSHAKE -> "The site's secure connection doesn't work, so the page wasn't opened."
    else -> "The page didn't come. Check the connection, then load it again."
}

/** Android draws pages with a part of its own, which can be switched off or in the middle of an update. */
private fun webThere(c: android.content.Context) = runCatching { WebViewCompat.getCurrentWebViewPackage(c) != null }.getOrDefault(false)

/** Lets pages tell the app what [PageBridge] allows, and nothing else. */
private fun WebView.hear(bridge: PageBridge) = addJavascriptInterface(bridge, PageBridge.NAME)

private fun normalizeWebUrl(raw: String): String {
    val t = raw.trim()
    if (t.isBlank()) return "https://duckduckgo.com"
    if (t.startsWith("http://") || t.startsWith("https://")) return t
    return if (t.contains('.') && !t.contains(' ')) "https://$t" else "https://duckduckgo.com/?q=${Uri.encode(t)}"
}
