package com.antharmaya.siphon.ui.app

import android.net.Uri
import android.webkit.WebView
import androidx.webkit.ScriptHandler
import androidx.webkit.UserAgentMetadata
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature

/**
 * A page as a computer gets it. Many sites give a phone little more than a push into their own app, and keep the
 * player and the download for the desktop page.
 */
class DeskPage(private val view: WebView) {
    private val phone: String = view.settings.userAgentString
    private val told: UserAgentMetadata? = if (WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA)) WebSettingsCompat.getUserAgentMetadata(view.settings) else null
    private var wide: ScriptHandler? = null
    var on = false
        private set

    fun turn(on: Boolean) {
        if (on == this.on) return
        this.on = on
        view.settings.apply {
            useWideViewPort = on
            loadWithOverviewMode = on
        }
        view.settings.userAgentString = phone
        if (told != null) WebSettingsCompat.setUserAgentMetadata(view.settings, told)
        if (on) com.antharmaya.siphon.engine.Self.say(view.settings, computer = true)
        wide?.remove(); wide = null
        if (on && WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) wide = WebViewCompat.addDocumentStartJavaScript(view, WIDE, setOf("*"))
    }

    /** Phones that can't be told before the page begins are told as soon as it is there. */
    fun came() { if (on && wide == null) view.evaluateJavascript(WIDE, null) }

    companion object {
        /** What is remembered: the site, whichever of its doors it came through. */
        fun site(url: String?): String? = runCatching { Uri.parse(url).host }.getOrNull()?.lowercase()?.replace(Regex("""^(www|m|mobile|wap)\."""), "")

        /** Neither a page nor a file: it starts another app, or shows the shop where that app is. */
        fun leavesForApp(url: String): Boolean {
            val u = Uri.parse(url)
            return when (u.scheme?.lowercase()) {
                "http", "https" -> u.host?.lowercase().let { it == "play.google.com" && u.path.orEmpty().startsWith("/store/apps") || it == "apps.apple.com" }
                "magnet", "blob", "data", "about", "javascript", "mailto", "tel", "sms", null -> false
                else -> true
            }
        }

        // A page that measures itself by the screen would still squeeze into a phone's width. And a phone says it can play
        // a stream's list by itself, then often can't; a computer says no, and the page brings its own player.
        private const val WIDE = "(()=>{const can=HTMLMediaElement.prototype.canPlayType;if(window.MediaSource&&can)HTMLMediaElement.prototype.canPlayType=function(t){return /mpegurl/i.test(t)?'':can.apply(this,arguments)};if(window!==window.top)return;const f=()=>{for(const m of document.querySelectorAll('meta[name=viewport]'))if(m.content!=='width=1180')m.content='width=1180'};f();new MutationObserver(f).observe(document,{childList:true,subtree:true})})()"
    }
}
