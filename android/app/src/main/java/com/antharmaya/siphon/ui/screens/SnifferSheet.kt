package com.antharmaya.siphon.ui.screens

import android.annotation.SuppressLint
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.antharmaya.siphon.R
import com.antharmaya.siphon.engine.WebViewSniffer
import com.antharmaya.siphon.engine.page.PageBridge
import com.antharmaya.siphon.engine.page.PageRecording
import com.antharmaya.siphon.model.SiphonFormatters
import com.antharmaya.siphon.model.SniffedMedia
import com.antharmaya.siphon.ui.app.MainButton
import com.antharmaya.siphon.ui.app.QuietButton
import com.antharmaya.siphon.ui.app.RoundButton
import com.antharmaya.siphon.ui.app.Say
import com.antharmaya.siphon.ui.engine.Streams
import com.antharmaya.siphon.ui.engine.rgb
import com.antharmaya.siphon.ui.theme.LocalLook
import com.antharmaya.siphon.ui.theme.Night
import kotlinx.coroutines.delay
import java.io.ByteArrayInputStream

/**
 * Siphon's own browser: open a page, play what's on it, and what it loads can be kept. With
 * [signIn] it is there for one thing only, so its button says that instead. A video the page builds in
 * memory has no address to fetch: it is written down while it plays (engine/page), into what [newRecording] makes.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun SnifferSheet(
    initialUrl: String,
    onDismiss: () -> Unit,
    onPickMedia: (SniffedMedia) -> Unit,
    onGrab: (List<CapturePick>) -> Unit,
    newRecording: () -> PageRecording,
    onRecorded: (PageRecording, SniffedMedia) -> Unit,
    onSay: (String) -> Unit,
    signIn: Boolean = false,
) {
    var urlInput by remember { mutableStateOf(initialUrl) }
    // The page the browser is really on: what is typed above may not be opened yet, and a page may not say.
    var shown by remember { mutableStateOf(normalizeWebUrl(initialUrl)) }
    var pageTitle by remember { mutableStateOf("") }
    var progress by remember { mutableIntStateOf(0) }
    var showCaptured by remember { mutableStateOf(false) }
    var canGoBack by remember { mutableStateOf(false) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    val captured = remember { mutableStateListOf<SniffedMedia>() }
    val focus = LocalFocusManager.current
    var locked by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf<PageRecording?>(null) }
    var progressed by remember { mutableStateOf(Written(0, null)) }

    fun addCaptured(item: SniffedMedia) {
        if (captured.none { it.url == item.url }) captured.add(0, item)
    }
    fun page(kind: String = "page") = SniffedMedia(url = shown, kind = kind, mimeType = "text/html", title = pageTitle.ifBlank { null }, headers = mapOf("Referer" to shown))

    fun quiet() { saving = null; webViewRef?.apply { settings.mediaPlaybackRequiresUserGesture = true; keepScreenOn = false } }
    val bridge = remember {
        PageBridge(
            onPlays = { webViewRef?.let { v -> v.post { addCaptured(page(IN_MEMORY)) } } },
            onLocked = { webViewRef?.let { v -> v.post { locked = true; quiet(); captured.removeAll { it.kind == IN_MEMORY } } } },
        )
    }
    /** From the beginning: a player only hands each piece over once, so the page starts again with someone listening. */
    fun save() {
        val v = webViewRef ?: return
        if (saving != null) return
        progressed = Written(0, null)
        saving = newRecording().also(bridge::save)
        v.settings.mediaPlaybackRequiresUserGesture = false
        v.keepScreenOn = true
        v.reload()
    }
    fun stop(keep: Boolean) {
        val r = saving ?: return
        bridge.stop()
        quiet()
        if (!keep) r.drop() else if (r.finish()) onRecorded(r, page()) else onSay("Nothing had played yet")
    }
    saving?.let { r ->
        LaunchedEffect(r) {
            var still = 0
            while (true) {
                delay(500)
                val now = Written(r.size, r.place)
                // At its end, and nothing more has come for a while: an advert also ends, but then the video begins.
                still = if (now.bytes == progressed.bytes && now.done) still + 1 else 0
                progressed = now
                r.full?.let { onSay(it); stop(keep = true) }
                if (still >= 10) stop(keep = true)
            }
        }
    }
    // Leaving keeps what has played: half an hour of it can't be had back, and a file is easily deleted.
    DisposableEffect(Unit) { onDispose { stop(keep = true) } }

    // The phone's back goes back a page first, as in any browser.
    BackHandler(canGoBack || saving != null) { if (saving != null) stop(keep = true) else webViewRef?.goBack() }

    Column(Modifier.fillMaxSize().background(Night.Bg).statusBarsPadding().navigationBarsPadding().imePadding()) {
        Row(Modifier.fillMaxWidth().padding(16.dp, 10.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            RoundButton(R.drawable.ph_x, "Close the browser", onDismiss)
            BasicTextField(
                urlInput, { urlInput = it }, Modifier.weight(1f).height(48.dp).clip(RoundedCornerShape(24.dp)).background(Night.Panel).semantics { contentDescription = "Address" },
                textStyle = TextStyle(color = Night.Ink, fontSize = 16.sp, fontWeight = FontWeight.Medium), singleLine = true, cursorBrush = SolidColor(LocalLook.current.accent.color),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { stop(keep = true); normalizeWebUrl(urlInput).let { urlInput = it; webViewRef?.loadUrl(it) }; focus.clearFocus() }),
                decorationBox = { inner -> Box(Modifier.padding(horizontal = 18.dp), Alignment.CenterStart) { inner() } },
            )
            RoundButton(R.drawable.ph_arrow_clockwise, "Load the page again", { stop(keep = true); webViewRef?.reload() })
        }
        Box(Modifier.fillMaxWidth().height(3.dp)) {
            val part = if (saving != null) progressed.part else (progress / 100f).takeIf { progress in 1..99 }
            if (part != null) Box(Modifier.fillMaxHeight().fillMaxWidth(part).background(Brush.horizontalGradient(Streams.LAGOON.map { rgb(it) })))
        }
        AndroidView(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            onRelease = { webViewRef = null; it.destroy() }, // or its sound would play on after the browser is gone
            factory = { ctx ->
                WebView(ctx).apply {
                    val listener = ctx.assets.open("page/listen.js").bufferedReader().use { it.readText() }
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.mediaPlaybackRequiresUserGesture = true
                    addJavascriptInterface(bridge, PageBridge.NAME)
                    webChromeClient = object : WebChromeClient() {
                        override fun onProgressChanged(view: WebView?, newProgress: Int) {
                            progress = newProgress
                        }

                        override fun onReceivedTitle(view: WebView?, title: String?) {
                            pageTitle = title.orEmpty()
                        }
                    }
                    // Put in more than once on the way, as early as the browser lets us; it only starts once.
                    fun listen() = evaluateJavascript(listener, null)
                    webViewClient = object : WebViewClient() {
                        override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                            // Gone to another page: what the last one played is kept.
                            if ((saving?.size ?: 0) > 0) stop(keep = true)
                            url?.let { shown = it }
                            locked = false
                            captured.removeAll { it.kind == IN_MEMORY }
                            listen()
                        }

                        override fun onPageCommitVisible(view: WebView?, url: String?) = listen()

                        override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                            canGoBack = view?.canGoBack() == true
                            if (!url.isNullOrBlank()) { urlInput = url; shown = url }
                            listen()
                        }

                        override fun onPageFinished(view: WebView?, url: String?) {
                            if (!url.isNullOrBlank()) urlInput = url
                            listen()
                        }

                        override fun shouldInterceptRequest(
                            view: WebView?,
                            request: WebResourceRequest,
                        ): WebResourceResponse? {
                            val host = request.url?.host
                            if (WebViewSniffer.isBlockedAdHost(host)) {
                                return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                            }
                            val hit = WebViewSniffer.classifyRequest(request, shown, pageTitle)
                            if (hit != null) {
                                post { addCaptured(hit) }
                            }
                            return super.shouldInterceptRequest(view, request)
                        }
                    }
                    webViewRef = this
                    loadUrl(normalizeWebUrl(initialUrl))
                }
            },
        )
        BrowserActions(
            found = captured.count { it.kind != IN_MEMORY }, inMemory = captured.any { it.kind == IN_MEMORY }, locked = locked, saving = progressed.takeIf { saving != null }, signIn = signIn,
            onDone = onDismiss, onPage = { onPickMedia(page()) }, onSee = { showCaptured = true }, onSave = ::save, onStop = ::stop,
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
}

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
fun BrowserActions(found: Int, inMemory: Boolean, locked: Boolean, saving: Written?, signIn: Boolean, onDone: () -> Unit, onPage: () -> Unit, onSee: () -> Unit, onSave: () -> Unit, onStop: (keep: Boolean) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(16.dp, 12.dp), Arrangement.spacedBy(10.dp)) {
        if (saving != null) Say(saving.words, Night.Ink, 15.sp, modifier = Modifier.padding(horizontal = 6.dp))
        else if (locked && !signIn) Say("This video is copy-protected, so it can't be saved.", Night.Ink, 15.sp, modifier = Modifier.padding(horizontal = 6.dp))
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
            when {
                signIn -> MainButton("I'm signed in, try again", onDone)
                saving != null -> {
                    QuietButton("Cancel", { onStop(false) }, Modifier.weight(1f))
                    MainButton("Keep this much", { onStop(true) }, Modifier.weight(1f), enabled = saving.bytes > 0)
                }
                else -> {
                    QuietButton("Get this page", onPage, Modifier.weight(1f))
                    if (found == 0 && inMemory) MainButton("Save as it plays", onSave, Modifier.weight(1f))
                    else MainButton(if (found > 0) "See ${found + if (inMemory) 1 else 0} found" else if (locked) "Can't be saved" else "Play it first", onSee, Modifier.weight(1f), enabled = found > 0)
                }
            }
        }
    }
}

private fun normalizeWebUrl(raw: String): String {
    val t = raw.trim()
    if (t.isBlank()) return "https://duckduckgo.com"
    if (t.startsWith("http://") || t.startsWith("https://")) return t
    return if (t.contains('.') && !t.contains(' ')) "https://$t" else "https://duckduckgo.com/?q=$t"
}
