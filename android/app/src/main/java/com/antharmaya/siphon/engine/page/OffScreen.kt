package com.antharmaya.siphon.engine.page

import android.app.Presentation
import android.content.Context
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.WebView
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * A window on a display that exists only in memory. A page laid out there believes somebody is looking: it loads
 * what waits further down, and it can be drawn. Made, used and closed on the main thread. When the phone can't make
 * such a display, [show] lays the view out by hand, which is enough for most of what a page does.
 */
class OffScreen private constructor(private val window: Presentation?, private val display: VirtualDisplay?, private val reader: ImageReader?, val context: Context) {
    /** Puts [view] in the window at [wide] by [tall] pixels. */
    fun show(view: View, wide: Int, tall: Int) {
        val shown = window?.let { w -> runCatching { w.setContentView(view, ViewGroup.LayoutParams(wide, tall)); w.show() }.isSuccess } == true
        if (!shown) {
            (view.parent as? ViewGroup)?.removeView(view)
            view.measure(View.MeasureSpec.makeMeasureSpec(wide, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(tall, View.MeasureSpec.EXACTLY))
            view.layout(0, 0, wide, tall)
        }
    }

    fun close() {
        runCatching { window?.dismiss() }
        runCatching { display?.release() }
        runCatching { reader?.close() }
    }

    companion object {
        /** Never throws: without a display of its own, the window is the app's and [show] lays out by hand. */
        fun open(context: Context, wide: Int, tall: Int, name: String): OffScreen {
            var reader: ImageReader? = null
            var display: VirtualDisplay? = null
            var window: Presentation? = null
            runCatching {
                // Nothing reads the picture, and its last frames are simply dropped.
                reader = ImageReader.newInstance(wide, tall, PixelFormat.RGBA_8888, 2).apply { setOnImageAvailableListener({ r -> runCatching { r.acquireLatestImage()?.close() } }, Handler(Looper.getMainLooper())) }
                display = (context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager).createVirtualDisplay(name, wide, tall, 320, reader!!.surface, DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY)
                window = Presentation(context, display!!.display).also { p -> p.window?.setType(WindowManager.LayoutParams.TYPE_PRIVATE_PRESENTATION); p.window?.addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) }
            }
            return OffScreen(window, display, reader, window?.context ?: context)
        }
    }
}

/**
 * A page somewhere out of sight that can be asked things from another thread: what a script says, or a deed on the
 * main thread. [gone] is set when the page fell over; then nothing answers.
 */
class Sheet(val view: WebView, private val gone: AtomicBoolean = AtomicBoolean(false)) {
    private val main = Handler(Looper.getMainLooper())

    val fell: Boolean get() = gone.get()

    /** What [code] says as text, or null when the page doesn't answer within [waitS] seconds. */
    fun ask(code: String, waitS: Long = 6): String? {
        if (gone.get()) return null
        val done = CountDownLatch(1)
        var said: String? = null
        main.post { runCatching { view.evaluateJavascript(code) { said = it; done.countDown() } }.onFailure { done.countDown() } }
        if (!done.await(waitS, TimeUnit.SECONDS)) return null
        return said?.let { runCatching { (Json.parseToJsonElement(it) as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }.getOrNull() }
    }

    /** Runs [block] on the main thread and waits for it; false when it didn't run in time or threw. */
    fun <T> onMain(waitS: Long = 8, block: (WebView) -> T): T? {
        val done = CountDownLatch(1)
        var got: T? = null
        main.post { try { got = block(view) } catch (_: Throwable) { } finally { done.countDown() } }
        return if (done.await(waitS, TimeUnit.SECONDS)) got else null
    }
}
