package com.antharmaya.siphon.ui.screens

import android.annotation.SuppressLint
import android.webkit.JavascriptInterface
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
import com.antharmaya.siphon.model.SniffedMedia
import com.antharmaya.siphon.ui.app.MainButton
import com.antharmaya.siphon.ui.app.QuietButton
import com.antharmaya.siphon.ui.app.RoundButton
import com.antharmaya.siphon.ui.engine.Streams
import com.antharmaya.siphon.ui.engine.rgb
import com.antharmaya.siphon.ui.theme.LocalLook
import com.antharmaya.siphon.ui.theme.Night
import java.io.ByteArrayInputStream

/**
 * Siphon's own browser: open a page, play what's on it, and what it loads can be kept. With
 * [signIn] it is there for one thing only, so its button says that instead.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun SnifferSheet(
    initialUrl: String,
    onDismiss: () -> Unit,
    onPickMedia: (SniffedMedia) -> Unit,
    onGrab: (List<CapturePick>) -> Unit,
    signIn: Boolean = false,
) {
    var urlInput by remember { mutableStateOf(initialUrl) }
    var pageTitle by remember { mutableStateOf("") }
    var progress by remember { mutableIntStateOf(0) }
    var showCaptured by remember { mutableStateOf(false) }
    var canGoBack by remember { mutableStateOf(false) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    val captured = remember { mutableStateListOf<SniffedMedia>() }
    val focus = LocalFocusManager.current

    fun addCaptured(item: SniffedMedia) {
        if (captured.none { it.url == item.url }) captured.add(0, item)
    }
    fun page() = SniffedMedia(url = normalizeWebUrl(urlInput), kind = "page", mimeType = "text/html", title = pageTitle.ifBlank { null }, headers = mapOf("Referer" to urlInput))

    // The phone's back goes back a page first, as in any browser.
    BackHandler(canGoBack) { webViewRef?.goBack() }

    Column(Modifier.fillMaxSize().background(Night.Bg).statusBarsPadding().navigationBarsPadding().imePadding()) {
        Row(Modifier.fillMaxWidth().padding(16.dp, 10.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            RoundButton(R.drawable.ph_x, "Close the browser", onDismiss)
            BasicTextField(
                urlInput, { urlInput = it }, Modifier.weight(1f).height(48.dp).clip(RoundedCornerShape(24.dp)).background(Night.Panel).semantics { contentDescription = "Address" },
                textStyle = TextStyle(color = Night.Ink, fontSize = 16.sp, fontWeight = FontWeight.Medium), singleLine = true, cursorBrush = SolidColor(LocalLook.current.accent.color),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { normalizeWebUrl(urlInput).let { urlInput = it; webViewRef?.loadUrl(it) }; focus.clearFocus() }),
                decorationBox = { inner -> Box(Modifier.padding(horizontal = 18.dp), Alignment.CenterStart) { inner() } },
            )
            RoundButton(R.drawable.ph_arrow_clockwise, "Load the page again", { webViewRef?.reload() })
        }
        Box(Modifier.fillMaxWidth().height(3.dp)) {
            if (progress in 1..99) Box(Modifier.fillMaxHeight().fillMaxWidth(progress / 100f).background(Brush.horizontalGradient(Streams.LAGOON.map { rgb(it) })))
        }
        AndroidView(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            onRelease = { it.destroy() }, // or its sound would play on after the browser is gone
            factory = { ctx ->
                WebView(ctx).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.mediaPlaybackRequiresUserGesture = true
                    addJavascriptInterface(
                        object {
                            @JavascriptInterface
                            fun onBlobDetected(blobUrl: String, docTitle: String) {
                                val page = urlInput
                                post {
                                    addCaptured(
                                        SniffedMedia(
                                            url = page,
                                            kind = "blob-hint",
                                            mimeType = "text/html",
                                            title = docTitle.ifBlank { "The video on this page" },
                                            headers = mapOf("Referer" to page),
                                        ),
                                    )
                                }
                            }

                            @JavascriptInterface
                            fun onMediaSourceMime(mime: String, href: String, docTitle: String) {
                                if (href.startsWith("http")) {
                                    post {
                                        addCaptured(
                                            SniffedMedia(
                                                url = href,
                                                kind = "blob-hint",
                                                mimeType = mime,
                                                title = docTitle.ifBlank { "Stream page" },
                                                headers = mapOf("Referer" to href),
                                            ),
                                        )
                                    }
                                }
                            }
                        },
                        "SiphonBridge",
                    )
                    webChromeClient = object : WebChromeClient() {
                        override fun onProgressChanged(view: WebView?, newProgress: Int) {
                            progress = newProgress
                        }

                        override fun onReceivedTitle(view: WebView?, title: String?) {
                            pageTitle = title.orEmpty()
                        }
                    }
                    webViewClient = object : WebViewClient() {
                        override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                            canGoBack = view?.canGoBack() == true
                            if (!url.isNullOrBlank()) urlInput = url
                        }

                        override fun onPageFinished(view: WebView?, url: String?) {
                            if (!url.isNullOrBlank()) urlInput = url
                            view?.evaluateJavascript(WebViewSniffer.MSE_HOOK_JS, null)
                        }

                        override fun shouldInterceptRequest(
                            view: WebView?,
                            request: WebResourceRequest,
                        ): WebResourceResponse? {
                            val host = request.url?.host
                            if (WebViewSniffer.isBlockedAdHost(host)) {
                                return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                            }
                            val hit = WebViewSniffer.classifyRequest(request, urlInput, pageTitle)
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
        Row(Modifier.fillMaxWidth().padding(16.dp, 12.dp), Arrangement.spacedBy(10.dp)) {
            if (signIn) MainButton("I'm signed in, try again", onDismiss)
            else {
                QuietButton("Get this page", { onPickMedia(page()) }, Modifier.weight(1f))
                MainButton(if (captured.isEmpty()) "Play it first" else "See ${captured.size} found", { showCaptured = true }, Modifier.weight(1f), enabled = captured.isNotEmpty())
            }
        }
    }

    if (showCaptured) CaptureSheet(
        captured, { showCaptured = false },
        onMoreOptions = { showCaptured = false; onPickMedia(it) },
        onGrab = { showCaptured = false; onGrab(it) },
    )
}

private fun normalizeWebUrl(raw: String): String {
    val t = raw.trim()
    if (t.isBlank()) return "https://duckduckgo.com"
    if (t.startsWith("http://") || t.startsWith("https://")) return t
    return if (t.contains('.') && !t.contains(' ')) "https://$t" else "https://duckduckgo.com/?q=$t"
}
