package com.antharmaya.siphon.engine.page

import android.webkit.JavascriptInterface

/**
 * What assets/page/listen.js can say to the app. Any page can call these, so they are not taken at their word: what a
 * page says is only ever about itself ([list] counts only for what this page was really seen asking for), and is written down only while [saving] is set by the person.
 */
class PageBridge(private val onPlays: () -> Unit, private val onLocked: () -> Unit, private val onShut: () -> Unit = {}, private val onList: (String, Boolean) -> Unit = { _, _ -> }) {
    @Volatile var saving: PageRecording? = null
        private set
    @Volatile private var turn = 0

    /** From the next page loaded on, what plays goes into [recording]. */
    fun save(recording: PageRecording) { turn++; saving = recording }
    fun stop() { saving = null }

    /** Which save a page was loaded for. */
    @JavascriptInterface fun turn(): Int = turn

    /** How fast to play while saving; 0 when nothing is being saved, or the page asking came before. */
    @JavascriptInterface fun rate(of: Int): Int = if (of == turn && saving?.open == true) SPEED else 0

    @JavascriptInterface fun plays() = onPlays()

    /** The page's player got a list of a stream's pieces from this address: HLS, or else DASH. */
    @JavascriptInterface fun list(url: String?, hls: Boolean) { url?.let { onList(it, hls) } }

    @JavascriptInterface fun locked() { saving?.lock(); onLocked() }

    /** The page tried to open a window nobody asked for (an ad), and it was kept shut. */
    @JavascriptInterface fun shut() = onShut()

    @JavascriptInterface fun track(id: String?, media: String?, mime: String?) { saving?.track(id ?: return, media ?: return, mime.orEmpty()) }

    @JavascriptInterface fun whole(id: String?, mime: String?, size: Double) { saving?.track(id ?: return, id, mime.orEmpty(), size.toLong()) }

    @JavascriptInterface fun bytes(id: String?, shift: Double, fresh: Boolean, base64: String?) { saving?.bytes(id ?: return, shift, fresh, base64 ?: return) }

    @JavascriptInterface fun place(media: String?, at: Double, length: Double, ended: Boolean) { saving?.place(media ?: return, at, length, ended) }

    /** The file someone tapped to download, when the page has it only in memory. */
    @Volatile var gift: PageGift? = null

    @JavascriptInterface fun give(key: String?, name: String?, mime: String?, size: Double): Boolean = gift?.begin(key ?: return false, name.orEmpty(), mime.orEmpty(), size.toLong()) ?: false

    @JavascriptInterface fun piece(key: String?, base64: String?): Boolean = gift?.piece(key ?: return false, base64 ?: return false) ?: false

    @JavascriptInterface fun given(key: String?) { gift?.whole(key ?: return) }

    @JavascriptInterface fun kept(key: String?) { gift?.takeIf { it.key == key }?.end() }

    companion object {
        const val NAME = "SiphonBridge"
        /** Faster than anyone watches; at eight times, players dropped to their lowest quality to keep up. */
        private const val SPEED = 4
    }
}
