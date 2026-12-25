package com.antharmaya.siphon.ui.app

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.LruCache
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.edit
import com.antharmaya.siphon.R
import com.antharmaya.siphon.data.LibraryItem
import com.antharmaya.siphon.engine.page.KeepPage
import com.antharmaya.siphon.engine.page.Markdown
import com.antharmaya.siphon.engine.page.Readable
import com.antharmaya.siphon.model.say
import com.antharmaya.siphon.ui.engine.MarkState
import com.antharmaya.siphon.ui.engine.StreamMark
import com.antharmaya.siphon.ui.theme.Night
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs

/** What the reader remembers on this phone: how far into each thing someone read, and how large they like the letters. */
class Reading(c: Context) {
    private val kept = c.getSharedPreferences("reading", Context.MODE_PRIVATE)

    /** One of [SIZES], by its place. */
    var size: Int
        get() = kept.getInt("size", 0).coerceIn(0, SIZES.lastIndex)
        set(v) = kept.edit { putInt("size", v) }

    /** Where [i] was left: "f:0.42" of a page's height, or "p:12:340" for a PDF's page and how far into it. */
    fun at(i: LibraryItem): String? = kept.getString(key(i), null)?.substringBeforeLast('|')

    fun leave(i: LibraryItem, at: String?) {
        if (at == null) { if (kept.contains(key(i))) kept.edit { remove(key(i)) }; return }
        kept.edit {
            putString(key(i), "$at|${System.currentTimeMillis()}")
            // Long forgotten ones go, so this never grows without end.
            val all = kept.all.filterKeys { it.startsWith("at:") }
            if (all.size > MOST) all.entries.sortedBy { (it.value as? String)?.substringAfterLast('|')?.toLongOrNull() ?: 0 }.take(all.size - MOST).forEach { remove(it.key) }
        }
    }

    private fun key(i: LibraryItem) = "at:${i.name}|${i.size ?: 0}"

    companion object {
        private const val MOST = 300
        /** The letters' size, as a share of the phone's own. */
        val SIZES = listOf(100, 118, 136)
    }
}

/** Which things to read Siphon shows itself, and what it shows for each. */
object Reader {
    private val TEXT = setOf("md", "markdown", "txt")
    private val PAGES = setOf("html", "htm")

    /** The most of a text file the reader takes in at once. */
    private const val MOST = 4 * 1024 * 1024

    private fun ending(i: LibraryItem) = i.name.substringAfterLast('.', "").lowercase()
    private fun type(i: LibraryItem) = i.mimeType.substringBefore(';').trim().lowercase()

    /** A kept page's readable copy, while it is there. */
    fun copyOf(i: LibraryItem): File? = i.kept?.page?.let(::File)?.takeIf { it.isFile }

    fun isPdf(i: LibraryItem) = ending(i) == "pdf" || type(i) == "application/pdf"

    /** Pages, notes, text and PDFs; books, Word files and slides stay with the phone's own apps. */
    fun opens(i: LibraryItem): Boolean = i.kind == LibraryItem.Kind.READ &&
        (copyOf(i) != null || isPdf(i) || ending(i) in TEXT || ending(i) in PAGES || type(i) == "text/plain" || type(i) == "text/markdown" || type(i) == "text/html")

    /** What the reader shows: a page of words ([copy] is what "Save a copy as" works from), or a PDF's own pages. */
    sealed class Shown {
        class Page(val html: String, val copy: String?, /** Pictures and links may be outside the page. */ val open: Boolean) : Shown()
        data object Pdf : Shown()
        data object Lost : Shown()
    }

    fun load(context: Context, i: LibraryItem): Shown = runCatching {
        copyOf(i)?.readText()?.let { return Shown.Page(Readable.looked(it, dark = true), it, open = true) }
        if (isPdf(i)) return Shown.Pdf
        val text = context.contentResolver.openInputStream(Uri.parse(i.uri))?.use { s -> String(s.readNBytesCompat(MOST), Charsets.UTF_8) } ?: return Shown.Lost
        val page = when {
            ending(i) in PAGES || type(i) == "text/html" -> return Shown.Page(text, Readable.sanitize(text), open = true)
            ending(i) == "md" || ending(i) == "markdown" || type(i) == "text/markdown" -> Readable.simple(i.title, Markdown.html(text))
            else -> Readable.simple(i.title, Markdown.plain(text))
        }
        Shown.Page(Readable.looked(page, dark = true), page, open = true)
    }.getOrDefault(Shown.Lost)

    private fun java.io.InputStream.readNBytesCompat(most: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        while (out.size() < most) { val n = read(buf, 0, minOf(buf.size, most - out.size())); if (n < 0) break; out.write(buf, 0, n) }
        return out.toByteArray()
    }
}

/**
 * Siphon's own reader. A kept page opens as its readable copy, notes and text files as simple pages, PDFs as their
 * pages. Letters come in three sizes; each thing opens where it was left. "Save a copy as" and Share stand in sight.
 */
@Composable
fun ReaderScreen(item: LibraryItem, onBack: () -> Unit, onShare: () -> Unit, /** Null where a copy must not leave (the folder below). */ onSaveAs: ((File, KeepPage.As) -> Unit)?) {
    val context = LocalContext.current
    val reading = remember { Reading(context) }
    val shown by produceState<Reader.Shown?>(null, item.uri) { value = withContext(Dispatchers.IO) { Reader.load(context, item) } }
    var size by remember { mutableIntStateOf(reading.size) }
    var saving by remember { mutableStateOf(false) }
    var fell by remember { mutableStateOf(false) }
    val page = shown as? Reader.Shown.Page
    Column(Modifier.fillMaxSize().background(Night.Bg).statusBarsPadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(16.dp, 10.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            RoundButton(R.drawable.ph_arrow_left, say(R.string.back), onBack)
            Column(Modifier.weight(1f).padding(horizontal = 6.dp)) {
                Text(item.title, color = Night.Ink, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                item.source?.let { Say(it, size = 14.sp, maxLines = 1) }
            }
            if (page != null) RoundButton(R.drawable.ph_text_aa, say(R.string.text_size), { size = (size + 1) % Reading.SIZES.size; reading.size = size })
            RoundButton(R.drawable.ph_share_network, say(R.string.share), onShare)
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (val s = shown) {
                null -> Box(Modifier.fillMaxSize(), Alignment.Center) { StreamMark(MarkState.LOOKING, 56.dp) }
                is Reader.Shown.Page -> if (fell) Box(Modifier.fillMaxSize().padding(24.dp), Alignment.Center) { Say(say(R.string.file_didnt_open), Night.Ink, 18.sp) }
                    else WordsView(s, Reading.SIZES[size], reading.at(item)?.takeIf { it.startsWith("f:") }?.removePrefix("f:")?.toFloatOrNull(), { fell = true }) { f -> reading.leave(item, f?.let { "f:$it" }) }
                Reader.Shown.Pdf -> PdfPages(item.uri, reading.at(item)) { reading.leave(item, it) }
                Reader.Shown.Lost -> Box(Modifier.fillMaxSize().padding(24.dp), Alignment.Center) { Say(say(R.string.file_gone), Night.Ink, 18.sp) }
            }
        }
        if (page?.copy != null && onSaveAs != null) Row(Modifier.fillMaxWidth().padding(16.dp, 12.dp)) {
            QuietButton(say(R.string.save_copy_as), { saving = true }, icon = R.drawable.ph_download_simple)
        }
    }
    if (saving && page?.copy != null && onSaveAs != null) {
        fun save(what: KeepPage.As) {
            val copy = Reader.copyOf(item) ?: File(File(context.cacheDir, "reader").apply { mkdirs() }, "${item.name.hashCode()}.html").apply { writeText(page.copy) }
            onSaveAs?.invoke(copy, what)
        }
        DeedSheet(say(R.string.save_copy_as), item.title, listOf(
            Deed(R.drawable.ph_file, "PDF") { save(KeepPage.As.PDF) },
            Deed(R.drawable.ph_file_text, say(R.string.as_text)) { save(KeepPage.As.TEXT) },
            Deed(R.drawable.ph_image, say(R.string.as_picture)) { save(KeepPage.As.PICTURE) },
        ), { saving = false }) { Box(Modifier.fillMaxSize().background(Night.PanelHigh), Alignment.Center) { Ic(R.drawable.ph_file_text, null, 32.dp) } }
    }
}

/** A page of words in the phone's own browser, with nothing in it that runs. [left] hears how far down it was left (0 to 1). */
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun WordsView(page: Reader.Shown.Page, zoom: Int, from: Float?, onFell: () -> Unit, left: (Float?) -> Unit) {
    var view by remember { mutableStateOf<WebView?>(null) }
    fun where(v: WebView): Float? {
        val range = v.contentHeight * v.resources.displayMetrics.density - v.height
        return if (range <= 0f) null else (v.scrollY / range).coerceIn(0f, 1f).takeIf { it > .02f && it < .98f }
    }
    DisposableEffect(page) { onDispose { view?.let { left(where(it)) } } }
    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { ctx ->
            WebView(ctx).apply {
                fills()
                setBackgroundColor(android.graphics.Color.BLACK)
                settings.javaScriptEnabled = false
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.blockNetworkLoads = !page.open
                settings.textZoom = zoom
                webViewClient = object : WebViewClient() {
                    // A link leaves the reader for the phone's own browser; the page itself never moves.
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                        val u = request.url
                        if (u.scheme == "http" || u.scheme == "https" || u.scheme == "mailto") runCatching { view.context.startActivity(Intent(Intent.ACTION_VIEW, u).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                        return true
                    }
                    // A page too large for the phone's browser takes down only itself, never the app.
                    override fun onRenderProcessGone(v: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean { view = null; onFell(); return true }
                    override fun onPageFinished(v: WebView, url: String?) {
                        if (from != null) v.postDelayed({ v.scrollTo(0, (from * (v.contentHeight * v.resources.displayMetrics.density - v.height)).toInt().coerceAtLeast(0)) }, 160)
                    }
                }
                loadDataWithBaseURL(null, page.html, "text/html", "utf-8", null)
                view = this
            }
        },
        update = { it.settings.textZoom = zoom },
        onRelease = { v -> left(where(v)); view = null; runCatching { v.destroy() } },
    )
}

/** A PDF's pages drawn by Android itself, so they need no other app. Not safe for two threads: one draws at a time. */
private class PdfDoc(private val fd: ParcelFileDescriptor, private val renderer: PdfRenderer) {
    /** Each page's width over its height. */
    val shapes: List<Float> = (0 until renderer.pageCount).map { n -> renderer.openPage(n).use { it.width.toFloat() / it.height.coerceAtLeast(1) } }
    private val drawn = object : LruCache<Int, Bitmap>(64 * 1024 * 1024) { override fun sizeOf(key: Int, value: Bitmap) = value.byteCount }

    @Synchronized
    fun page(n: Int, wide: Int): Bitmap? = drawn.get(n)?.takeIf { it.width >= wide } ?: runCatching {
        renderer.openPage(n).use { p ->
            val w = wide.coerceIn(200, 2000)
            Bitmap.createBitmap(w, (w * p.height.toFloat() / p.width.coerceAtLeast(1)).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888).also { b ->
                b.eraseColor(android.graphics.Color.WHITE)
                p.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                drawn.put(n, b)
            }
        }
    }.getOrNull()

    @Synchronized
    fun close() { runCatching { renderer.close() }; runCatching { fd.close() } }

    companion object {
        fun open(context: Context, uri: String): PdfDoc? = runCatching {
            val fd = context.contentResolver.openFileDescriptor(Uri.parse(uri), "r") ?: return null
            try { PdfDoc(fd, PdfRenderer(fd)) } catch (e: Exception) { fd.close(); throw e }
        }.getOrNull()
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
private val drawing = Dispatchers.IO.limitedParallelism(1)

/**
 * A PDF's pages one under the other. Two fingers bring them closer (up to four times) and a second tap does too;
 * one finger moves along what is close, and scrolls as ever. [at] and [left]: where it was left, as [Reading] keeps it.
 */
@Composable
private fun PdfPages(uri: String, at: String?, left: (String?) -> Unit) {
    val context = LocalContext.current
    val doc by produceState<PdfDoc?>(null, uri) {
        value = withContext(Dispatchers.IO) { PdfDoc.open(context, uri) }
        awaitDispose { value?.let { d -> kotlinx.coroutines.CoroutineScope(drawing).launch { d.close() } } }
    }
    val d = doc ?: return Box(Modifier.fillMaxSize(), Alignment.Center) { StreamMark(MarkState.LOOKING, 56.dp) }
    if (d.shapes.isEmpty()) return Box(Modifier.fillMaxSize().padding(24.dp), Alignment.Center) { Say(say(R.string.file_didnt_open), Night.Ink, 18.sp) }
    val parts = at?.takeIf { it.startsWith("p:") }?.split(':')
    val list = rememberLazyListState(parts?.getOrNull(1)?.toIntOrNull()?.coerceIn(0, d.shapes.lastIndex) ?: 0, parts?.getOrNull(2)?.toIntOrNull() ?: 0)
    var scale by remember { mutableFloatStateOf(1f) }
    var along by remember { mutableFloatStateOf(0f) }
    var wide by remember { mutableIntStateOf(0) }
    fun bound(x: Float) = (wide * (scale - 1) / 2).let { r -> x.coerceIn(-r, r) }
    DisposableEffect(d) { onDispose { left(if (list.firstVisibleItemIndex == 0 && list.firstVisibleItemScrollOffset == 0) null else "p:${list.firstVisibleItemIndex}:${list.firstVisibleItemScrollOffset}") } }
    var shownPage by remember { mutableIntStateOf(list.firstVisibleItemIndex) }
    LaunchedEffect(list) { snapshotFlow { list.firstVisibleItemIndex }.collect { shownPage = it } }
    Box(
        Modifier.fillMaxSize().onSizeChanged { wide = it.width }
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    var sideways = false
                    do {
                        val e = awaitPointerEvent(PointerEventPass.Initial)
                        if (e.changes.count { it.pressed } > 1) {
                            scale = (scale * e.calculateZoom()).coerceIn(1f, 4f)
                            along = bound(along + e.calculatePan().x)
                            e.changes.forEach { it.consume() }
                        } else if (scale > 1.01f) {
                            val p = e.calculatePan()
                            if (sideways || (abs(p.x) > 2f && abs(p.x) > abs(p.y) * 1.5f)) { sideways = true; along = bound(along + p.x); e.changes.forEach { it.consume() } }
                        }
                    } while (e.changes.any { it.pressed })
                }
            }
            .pointerInput(Unit) { detectTapGestures(onDoubleTap = { if (scale > 1.01f) { scale = 1f; along = 0f } else scale = 2.5f }) },
    ) {
        LazyColumn(
            Modifier.fillMaxSize().graphicsLayer { scaleX = scale; scaleY = scale; translationX = along; transformOrigin = TransformOrigin(.5f, 0f) },
            state = list, contentPadding = PaddingValues(12.dp, 8.dp, 12.dp, 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(d.shapes.size, key = { it }) { n ->
                var w by remember { mutableIntStateOf(0) }
                val picture by produceState<ImageBitmap?>(null, n, w) { if (w > 0) value = withContext(drawing) { d.page(n, (w * 1.5f).toInt()) }?.asImageBitmap() }
                Box(Modifier.fillMaxWidth().aspectRatio(d.shapes[n].coerceIn(.2f, 5f)).clip(rounded(6.dp)).background(Color.White).onSizeChanged { w = it.width }) {
                    picture?.let { Image(it, say(R.string.n_of_n, n + 1, d.shapes.size), Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds) }
                }
            }
        }
        if (d.shapes.size > 1) Text(say(R.string.n_of_n, shownPage + 1, d.shapes.size), Modifier.align(Alignment.TopEnd).padding(12.dp).clip(rounded(20.dp)).background(Color.Black.copy(alpha = .72f)).padding(14.dp, 8.dp), Night.Ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
    }
}
