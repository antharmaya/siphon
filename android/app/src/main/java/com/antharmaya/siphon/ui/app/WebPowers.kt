package com.antharmaya.siphon.ui.app

import androidx.webkit.WebViewFeature
import androidx.webkit.WebSettingsCompat
import android.annotation.SuppressLint
import android.app.Activity
import android.content.ClipData
import android.content.Intent
import android.content.pm.ActivityInfo
import android.net.Uri
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.HttpAuthHandler
import android.webkit.PermissionRequest
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.antharmaya.siphon.R
import com.antharmaya.siphon.model.SiphonFormatters
import com.antharmaya.siphon.model.say
import com.antharmaya.siphon.ui.theme.Night

/**
 * What a page may expect of a whole browser, and an app's own page view leaves out unless it is asked for: a video that
 * fills the screen, files handed to a page, a window of its own for signing in that can talk to the page it came from,
 * and pages behind a name and password. None of it shows until a page needs it.
 */
@Stable
class WebPowers {
    internal class Asks(val handler: HttpAuthHandler, val host: String)

    internal var full by mutableStateOf<View?>(null)
    internal var wide by mutableStateOf(false)
    private var leave: WebChromeClient.CustomViewCallback? = null
    internal var window by mutableStateOf<WebView?>(null)
    internal var windowAt by mutableStateOf("")
    internal var asks by mutableStateOf<Asks?>(null)
    internal var pick: ((Intent) -> Unit)? = null
    private var files: ValueCallback<Array<Uri>>? = null

    internal fun picked(code: Int, data: Intent?) {
        val many = data?.clipData?.let { c: ClipData -> (0 until c.itemCount).mapNotNull { c.getItemAt(it).uri } }.orEmpty()
        files?.onReceiveValue((many.ifEmpty { listOfNotNull(data?.data) }).takeIf { code == Activity.RESULT_OK && it.isNotEmpty() }?.toTypedArray())
        files = null
    }

    internal fun small() { full = null; leave?.onCustomViewHidden(); leave = null }
    internal fun shut() { window?.let { w -> window = null; w.post { runCatching { (w.parent as? ViewGroup)?.removeView(w); w.destroy() } } } }
    internal fun answer(name: String?, word: String?) { asks?.let { if (name == null) it.handler.cancel() else it.handler.proceed(name, word.orEmpty()) }; asks = null }

    /** Asked for by a page behind a name and password. */
    fun signIn(view: WebView, handler: HttpAuthHandler, host: String, realm: String) {
        answer(null, null)
        asks = Asks(handler, host)
    }

    /**
     * A small window a page opened on a tap, for signing in or paying: a real one, so what happens in it reaches the page
     * that waits for it. Null when it isn't to be opened.
     */
    @SuppressLint("SetJavaScriptEnabled")
    fun open(from: WebView, allows: (Uri) -> Boolean): WebView {
        shut()
        val w = WebView(from.context).apply { fills() }
        w.settings.apply { javaScriptEnabled = true; domStorageEnabled = true; userAgentString = from.settings.userAgentString; setSupportMultipleWindows(true) }
        // The small window belongs to the page that opened it and says the same of itself.
        if (WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA)) WebSettingsCompat.setUserAgentMetadata(w.settings, WebSettingsCompat.getUserAgentMetadata(from.settings))
        CookieManager.getInstance().setAcceptThirdPartyCookies(w, true)
        w.webChromeClient = object : Chrome(this) {
            override fun onCloseWindow(view: WebView) = shut()
        }
        w.webViewClient = object : WebViewClient() {
            override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean { shut(); return true }
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (!request.url.toString().startsWith("http")) return true
                if (!allows(request.url)) { shut(); return true }
                return false
            }
            override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) { windowAt = url.orEmpty() }
            override fun onReceivedHttpAuthRequest(view: WebView, handler: HttpAuthHandler, host: String, realm: String) = signIn(view, handler, host, realm)
        }
        windowAt = ""
        window = w
        return w
    }

    /** A page's own wishes, the same in the browser and in a window it opened. */
    open class Chrome(private val powers: WebPowers) : WebChromeClient() {
        override fun onShowCustomView(view: View, callback: CustomViewCallback) {
            if (powers.full != null) return callback.onCustomViewHidden()
            powers.leave = callback
            powers.full = view
        }
        override fun onHideCustomView() = powers.small()

        override fun onShowFileChooser(view: WebView, files: ValueCallback<Array<Uri>>, wants: FileChooserParams): Boolean {
            powers.files?.onReceiveValue(null)
            val go = powers.pick ?: return false
            powers.files = files
            return runCatching { go(wants.createIntent().putExtra(Intent.EXTRA_ALLOW_MULTIPLE, wants.mode == FileChooserParams.MODE_OPEN_MULTIPLE)) }.onFailure { powers.files = null }.isSuccess
        }

        /** Protected video plays, as in any browser, though it can't be kept. Camera, microphone and place are never given. */
        override fun onPermissionRequest(request: PermissionRequest) {
            if (PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID in request.resources) request.grant(arrayOf(PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID)) else request.deny()
        }
    }
}

/** What a page asked for, over the browser. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WebPowersLayer(p: WebPowers) {
    val files = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { p.picked(it.resultCode, it.data) }
    DisposableEffect(p) { p.pick = files::launch; onDispose { p.pick = null; p.picked(0, null); p.answer(null, null); p.shut(); p.small(); CookieManager.getInstance().flush() } }

    p.window?.let { w ->
        Column(Modifier.fillMaxSize().background(Night.Bg).statusBarsPadding().navigationBarsPadding().imePadding()) {
            Row(Modifier.fillMaxWidth().padding(16.dp, 10.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                RoundButton(R.drawable.ph_x, say(R.string.close), p::shut)
                // Whose window it is: that is what someone about to type a password needs to see.
                Say(if (p.windowAt.isEmpty()) "" else SiphonFormatters.host(p.windowAt), Night.Ink, 16.sp, maxLines = 1, modifier = Modifier.weight(1f))
            }
            androidx.compose.runtime.key(w) { AndroidView({ w }, Modifier.weight(1f).fillMaxWidth()) }
        }
        BackHandler { if (w.canGoBack()) w.goBack() else p.shut() }
    }

    p.full?.let { v ->
        val act = androidx.activity.compose.LocalActivity.current
        val view = LocalView.current
        val bars = remember(act) { act?.window?.let { WindowCompat.getInsetsController(it, view) } }
        DisposableEffect(v) {
            bars?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            bars?.hide(WindowInsetsCompat.Type.systemBars())
            v.keepScreenOn = true
            onDispose { v.keepScreenOn = false; bars?.show(WindowInsetsCompat.Type.systemBars()); act?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
        }
        DisposableEffect(p.wide) { if (p.wide) act?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE; onDispose { } }
        Box(Modifier.fillMaxSize().background(Color.Black)) { androidx.compose.runtime.key(v) { AndroidView({ (v.parent as? ViewGroup)?.removeView(v); v }, Modifier.fillMaxSize()) } }
        BackHandler { p.small() }
    }

    p.asks?.let { a ->
        var name by remember(a) { mutableStateOf("") }
        var word by remember(a) { mutableStateOf("") }
        ModalBottomSheet({ p.answer(null, null) }, sheetState = rememberModalBottomSheetState(true), containerColor = Night.Panel, contentColor = Night.Ink) {
            Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(20.dp, 0.dp, 20.dp, 16.dp), Arrangement.spacedBy(14.dp)) {
                Big(say(R.string.sign_in_to, a.host), 24.sp)
                Field(name, { name = it }, say(R.string.field_user), focus = true)
                Field(word, { word = it }, say(R.string.field_password), keyboard = androidx.compose.ui.text.input.KeyboardType.Password)
                MainButton(say(R.string.sign_in), { p.answer(name, word) }, Modifier.fillMaxWidth(), enabled = name.isNotBlank())
                QuietButton(say(R.string.cancel), { p.answer(null, null) }, Modifier.fillMaxWidth())
            }
        }
    }
}
