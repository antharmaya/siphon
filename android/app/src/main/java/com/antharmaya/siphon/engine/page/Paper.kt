package com.antharmaya.siphon.engine.page

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfDocument
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.print.PrintAttributes
import android.print.PrintCalls
import android.view.ViewGroup
import android.webkit.WebView
import android.webkit.WebViewClient
import java.io.File
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Siphon's own pages laid out out of sight: the readable copy of a kept page, printed to a PDF, drawn as one tall
 * picture, or turned into Markdown. Nothing in them reaches the network; their pictures are inside them.
 */
class Paper(private val context: Context) {
    private val main = Handler(Looper.getMainLooper())
    private val one = Semaphore(1)

    /** Lays [html] out [wide] pixels wide and hands it to [use]. Never throws; null when it didn't open. Not for the main thread. */
    @SuppressLint("SetJavaScriptEnabled")
    fun <T> with(html: String, wide: Int = WIDE, tall: Int = TALL, isCancelled: () -> Boolean = { false }, use: (Sheet) -> T?): T? {
        if (!one.tryAcquire(60, TimeUnit.SECONDS)) return null
        val made = AtomicReference<Pair<OffScreen, WebView>?>()
        return try {
            val loaded = CountDownLatch(1)
            val gone = AtomicBoolean(false)
            val ready = CountDownLatch(1)
            main.post {
                try {
                    val stage = OffScreen.open(context, wide, tall, "Siphon paper")
                    val view = WebView(stage.context)
                    made.set(stage to view)
                    view.settings.apply {
                        javaScriptEnabled = true // only for Siphon's own questions; the copy has no scripts of its own
                        blockNetworkLoads = true
                        allowFileAccess = false
                        allowContentAccess = false
                    }
                    view.webViewClient = object : WebViewClient() {
                        override fun onPageFinished(view: WebView, url: String?) { loaded.countDown() }
                        override fun shouldOverrideUrlLoading(view: WebView, request: android.webkit.WebResourceRequest) = true
                        override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean { gone.set(true); loaded.countDown(); return true }
                    }
                    stage.show(view, wide, tall)
                    view.loadDataWithBaseURL(null, html.replace(Readable.LOCKED, ""), "text/html", "utf-8", null)
                } catch (_: Throwable) {
                    loaded.countDown()
                } finally {
                    ready.countDown()
                }
            }
            if (!ready.await(8, TimeUnit.SECONDS)) return null
            val view = made.get()?.second ?: return null
            if (!loaded.await(30, TimeUnit.SECONDS) || gone.get() || isCancelled()) return null
            Thread.sleep(500) // pictures inside the page are decoded after it says it has loaded
            use(Sheet(view, gone))
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt(); null
        } catch (_: Exception) {
            null
        } catch (_: OutOfMemoryError) {
            null
        } finally {
            made.get()?.let { (stage, view) -> main.post { runCatching { view.stopLoading(); (view.parent as? ViewGroup)?.removeView(view); view.destroy() }; stage.close() } }
            one.release()
        }
    }

    /**
     * Prints what [sheet] shows into [into] as a PDF whose words can be selected and searched, on pages the size the
     * phone's country uses. False when it couldn't. Not for the main thread.
     */
    fun print(sheet: Sheet, into: File, name: String): Boolean {
        val outcome = AtomicReference<PrintRun.Outcome?>()
        val done = CountDownLatch(1)
        val cancel = CancellationSignal()
        val fd = runCatching { ParcelFileDescriptor.open(into, ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_TRUNCATE) }.getOrNull() ?: return false
        try {
            val run = AtomicReference<PrintRun?>()
            val started = sheet.onMain { view ->
                val adapter = view.createPrintDocumentAdapter(name)
                val r = PrintRun(object : PrintRun.Steps {
                    override fun layout(answer: PrintRun.Answer) { adapter.onStart(); PrintCalls.layout(adapter, attributes(), cancel) { ok, why -> answer.said(ok, why) } }
                    override fun write(answer: PrintRun.Answer) { PrintCalls.write(adapter, fd, cancel) { ok, why -> answer.said(ok, why) } }
                    override fun finish() { main.post { runCatching { adapter.onFinish() } } }
                }) { outcome.set(it); done.countDown() }
                run.set(r)
                r.start()
                true
            } == true
            if (!started) return drawn(sheet, into)
            if (!done.await(90, TimeUnit.SECONDS)) { cancel.cancel(); run.get()?.end(PrintRun.Outcome.Failed("slow")) }
            return outcome.get() == PrintRun.Outcome.Written && into.length() > 0
        } catch (_: LinkageError) {
            // A phone whose Android keeps its print callbacks to itself: the pages are drawn instead.
            return drawn(sheet, into)
        } finally {
            runCatching { fd.close() }
        }
    }

    /** The pages drawn one by one into a PDF, for a phone that won't print. */
    private fun drawn(sheet: Sheet, into: File): Boolean = runCatching {
        val wide = sheet.onMain { it.width } ?: return false
        val tall = sheet.ask(Tiles.HEIGHT, 10)?.toIntOrNull()?.coerceIn(1, Tiles.MOST) ?: return false
        val (pw, ph) = paper().let { (it.widthMils * 72 / 1000) to (it.heightMils * 72 / 1000) }
        val margin = 40
        val scale = (pw - 2 * margin).toFloat() / wide
        val step = ((ph - 2 * margin) / scale).toInt()
        val dpr = sheet.ask("String(devicePixelRatio)")?.toFloatOrNull()?.takeIf { it > 0 } ?: 2f
        val doc = PdfDocument()
        try {
            var y = 0
            var n = 1
            while (y < tall) {
                sheet.ask("(()=>{scrollTo(0,${(y / dpr).toInt()});return''})()")
                Thread.sleep(250)
                val page = doc.startPage(PdfDocument.PageInfo.Builder(pw, ph, n++).create())
                sheet.onMain { v ->
                    val c = page.canvas
                    c.translate(margin.toFloat(), margin.toFloat())
                    c.clipRect(0f, 0f, wide * scale, step * scale)
                    c.scale(scale, scale)
                    c.translate(-v.scrollX.toFloat(), (-y).toFloat())
                    v.draw(c)
                }
                doc.finishPage(page)
                y += step
            }
            into.outputStream().use { doc.writeTo(it) }
            into.length() > 0
        } finally {
            doc.close()
        }
    }.getOrDefault(false)

    companion object {
        /** About a phone's width at twice its density: what a page lays out for. */
        const val WIDE = 824
        const val TALL = 1830

        /** Letter where the country uses it, A4 everywhere else. */
        fun paper(country: String = Locale.getDefault().country): PrintAttributes.MediaSize =
            if (country.uppercase(Locale.ROOT) in setOf("US", "CA", "MX", "PH")) PrintAttributes.MediaSize.NA_LETTER else PrintAttributes.MediaSize.ISO_A4

        /** About 15 mm all round. */
        fun attributes(): PrintAttributes = PrintAttributes.Builder()
            .setMediaSize(paper())
            .setResolution(PrintAttributes.Resolution("siphon", "pdf", 300, 300))
            .setColorMode(PrintAttributes.COLOR_MODE_COLOR)
            .setMinMargins(PrintAttributes.Margins(560, 590, 560, 590))
            .build()
    }
}

/**
 * A page drawn as one tall picture: a screen at a time, each screen copied row by row into PNG parts of at most
 * [PngRows.PART] rows, so only one screen is ever held. Works on any [Sheet]: a page as it came, or a copy.
 */
object Tiles {
    /** A page may go on and on; this many rows is the most drawn (ten parts). */
    const val MOST = PngRows.PART * 10

    /** The page's height in the view's own pixels. */
    const val HEIGHT = "(()=>{const e=document.scrollingElement||document.documentElement;return String(Math.ceil(e.scrollHeight*devicePixelRatio))})()"

    /**
     * Bars that stay on screen would be drawn on every screen: they go back to where they stand in the page. Folded
     * sections open, and writing that scrolls inside a box of the screen's size, or hides behind "read more", is let out.
     */
    private const val STILL = "(()=>{document.querySelectorAll('[hidden=\"until-found\"]').forEach(e=>e.removeAttribute('hidden'));document.querySelectorAll('details').forEach(e=>e.open=true);for(const e of [document.documentElement,document.body,...document.querySelectorAll('body *')]){const c=getComputedStyle(e),p=c.position;if(p==='fixed'||p==='sticky')e.style.setProperty('position',p==='fixed'?'absolute':'static','important');if(/auto|scroll|hidden/.test(c.overflowY)&&e.scrollHeight>e.clientHeight+200&&(e.clientHeight>=innerHeight*.5||e.scrollHeight>e.clientHeight*4&&e.innerText.length>1500)){for(const[k,v]of[['overflow','visible'],['height','auto'],['max-height','none']])e.style.setProperty(k,v,'important')}}document.documentElement.style.scrollBehavior='auto';return''})()"

    /** Draws [sheet] into files that [part] names (0, 1, ...). Empty when nothing could be drawn. Not for the main thread. */
    fun draw(sheet: Sheet, part: (Int) -> File, isCancelled: () -> Boolean = { false }): List<File> {
        sheet.ask(STILL, 10)
        val tall = sheet.ask(HEIGHT, 10)?.toIntOrNull()?.coerceAtMost(MOST)?.takeIf { it > 0 } ?: return emptyList()
        val (w, h) = sheet.onMain { it.width to it.height }?.takeIf { it.first > 0 && it.second > 0 } ?: return emptyList()
        val dpr = sheet.ask("String(devicePixelRatio)")?.toFloatOrNull()?.takeIf { it > 0 } ?: 2f
        val tile = runCatching { Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888) }.getOrNull() ?: return emptyList()
        val canvas = Canvas(tile)
        val row = IntArray(w)
        val made = mutableListOf<File>()
        try {
            for ((i, rows) in PngRows.parts(tall).withIndex()) {
                if (isCancelled()) break
                val f = part(i)
                f.outputStream().buffered().use { out ->
                    PngRows(out, w, rows.last - rows.first + 1).use { png ->
                        var y = rows.first
                        while (y <= rows.last && !isCancelled()) {
                            sheet.ask("(()=>{scrollTo(0,${(y / dpr).toInt()});return''})()")
                            Thread.sleep(320)
                            val top = sheet.onMain { v ->
                                tile.eraseColor(Color.WHITE)
                                canvas.save(); canvas.translate(-v.scrollX.toFloat(), -v.scrollY.toFloat()); v.draw(canvas); canvas.restore()
                                v.scrollY
                            } ?: break
                            // At the page's foot it can't scroll as far as asked: the rows wanted stand lower on the screen.
                            val skip = (y - top).coerceIn(0, h - 1)
                            val n = minOf(h - skip, rows.last + 1 - y)
                            if (n <= 0) break
                            for (r in 0 until n) { tile.getPixels(row, 0, w, 0, skip + r, w, 1); png.row(row) }
                            y += n
                        }
                    }
                }
                made += f
            }
        } finally {
            tile.recycle()
        }
        return made
    }
}
