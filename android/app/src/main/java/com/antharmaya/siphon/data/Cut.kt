package com.antharmaya.siphon.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Composition
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.math.min

/**
 * Keeping just the part: a stretch of a film, or a piece of a picture. The thing itself is never touched; the part is
 * a new file beside it, named after it.
 */
object Cut {
    /** A piece of a picture, each side as a share of its width or height: (0, 0, 1, 1) is all of it. */
    data class Part(val left: Float, val top: Float, val right: Float, val bottom: Float) {
        val wide get() = right - left
        val tall get() = bottom - top
    }

    val ALL = Part(0f, 0f, 1f, 1f)

    /** The smallest a piece may be, so a handle can always be held. */
    const val LEAST = .06f

    /** The shortest stretch of film kept. */
    const val SHORTEST = 1_000L

    /** Kinds of picture that can be cut and saved again as they are; a moving GIF would lose its movement. */
    private val STILL = setOf("image/jpeg", "image/png", "image/webp", "image/heic", "image/heif")
    fun crops(mime: String?) = mime?.lowercase() in STILL

    /** "1m12s", "45s", "1h02m10s": a moment, short enough for a file's name. */
    fun stamp(ms: Long): String {
        val s = ms / 1000
        return if (s >= 3600) "%dh%02dm%02ds".format(s / 3600, s / 60 % 60, s % 60) else if (s >= 60) "%dm%02ds".format(s / 60, s % 60) else "${s}s"
    }

    fun partName(title: String, from: Long, to: Long) = "${title.take(80)} ${stamp(from)}-${stamp(to)}.mp4"
    fun pieceName(title: String, png: Boolean) = "${title.take(80)} part.${if (png) "png" else "jpg"}"

    /** Where a stretch first stands: from the moment the film was paused, a minute on, inside the film. */
    fun firstStretch(at: Long, length: Long): Pair<Long, Long> {
        if (length <= 0) return 0L to 0L
        val span = min(60_000L, length)
        val from = at.coerceIn(0, length - span)
        return from to from + span
    }

    /** A start moved, kept inside the film and at least [SHORTEST] before the end. */
    fun moveFrom(to: Long, want: Long) = want.coerceIn(0, (to - SHORTEST).coerceAtLeast(0))
    fun moveTo(from: Long, want: Long, length: Long) = want.coerceIn(from + SHORTEST, length.coerceAtLeast(from + SHORTEST))

    /** Which part of a piece a finger took: a corner, a side, or the middle to move it all. */
    enum class Hold { LEFT_TOP, RIGHT_TOP, LEFT_BOTTOM, RIGHT_BOTTOM, LEFT, TOP, RIGHT, BOTTOM, MIDDLE, NONE }

    fun hold(p: Part, x: Float, y: Float, reachX: Float, reachY: Float): Hold {
        val nl = abs(x - p.left) < reachX; val nr = abs(x - p.right) < reachX
        val nt = abs(y - p.top) < reachY; val nb = abs(y - p.bottom) < reachY
        val inX = x > p.left - reachX && x < p.right + reachX; val inY = y > p.top - reachY && y < p.bottom + reachY
        return when {
            nl && nt -> Hold.LEFT_TOP; nr && nt -> Hold.RIGHT_TOP; nl && nb -> Hold.LEFT_BOTTOM; nr && nb -> Hold.RIGHT_BOTTOM
            nl && inY -> Hold.LEFT; nr && inY -> Hold.RIGHT; nt && inX -> Hold.TOP; nb && inX -> Hold.BOTTOM
            x > p.left && x < p.right && y > p.top && y < p.bottom -> Hold.MIDDLE
            else -> Hold.NONE
        }
    }

    /** The piece after a finger moved by (dx, dy), as shares; it stays inside the picture and never smaller than [LEAST]. */
    fun drag(p: Part, h: Hold, dx: Float, dy: Float): Part = when (h) {
        Hold.MIDDLE -> { val x = dx.coerceIn(-p.left, 1f - p.right); val y = dy.coerceIn(-p.top, 1f - p.bottom); Part(p.left + x, p.top + y, p.right + x, p.bottom + y) }
        Hold.NONE -> p
        else -> {
            val l = if (h == Hold.LEFT || h == Hold.LEFT_TOP || h == Hold.LEFT_BOTTOM) (p.left + dx).coerceIn(0f, p.right - LEAST) else p.left
            val r = if (h == Hold.RIGHT || h == Hold.RIGHT_TOP || h == Hold.RIGHT_BOTTOM) (p.right + dx).coerceIn(p.left + LEAST, 1f) else p.right
            val t = if (h == Hold.TOP || h == Hold.LEFT_TOP || h == Hold.RIGHT_TOP) (p.top + dy).coerceIn(0f, p.bottom - LEAST) else p.top
            val b = if (h == Hold.BOTTOM || h == Hold.LEFT_BOTTOM || h == Hold.RIGHT_BOTTOM) (p.bottom + dy).coerceIn(p.top + LEAST, 1f) else p.bottom
            Part(l, t, r, b)
        }
    }

    /** The largest square inside a picture of [w] by [h] pixels, around the middle of [around]. */
    fun square(around: Part, w: Int, h: Int): Part {
        if (w <= 0 || h <= 0) return around
        val side = min(w, h).toFloat()
        val sw = side / w; val sh = side / h
        val cx = (around.left + around.right) / 2; val cy = (around.top + around.bottom) / 2
        val l = (cx - sw / 2).coerceIn(0f, 1f - sw); val t = (cy - sh / 2).coerceIn(0f, 1f - sh)
        return Part(l, t, l + sw, t + sh)
    }

    /**
     * A picture with this phone's own shape is taken to be a screenshot of it: the piece without the bar of time and
     * battery at the top and the bar of buttons at the bottom. Null for any other picture.
     */
    fun withoutBars(w: Int, h: Int, screenW: Int, screenH: Int, topBar: Int, bottomBar: Int): Part? {
        if (w <= 0 || h <= 0 || screenW <= 0 || screenH <= 0 || topBar + bottomBar <= 0) return null
        val mine = screenH.toFloat() / screenW; val its = h.toFloat() / w
        if (abs(its - mine) / mine > .02f) return null
        val p = Part(0f, topBar.toFloat() / screenH, 1f, 1f - bottomBar.toFloat() / screenH)
        return p.takeIf { it.tall > LEAST }
    }

    /** This phone's whole screen, in pixels, bars included. */
    fun screen(context: Context): Pair<Int, Int> =
        if (Build.VERSION.SDK_INT >= 30) context.getSystemService(android.view.WindowManager::class.java).maximumWindowMetrics.bounds.let { it.width() to it.height() }
        else android.util.DisplayMetrics().also { @Suppress("DEPRECATION") context.getSystemService(android.view.WindowManager::class.java).defaultDisplay.getRealMetrics(it) }.let { it.widthPixels to it.heightPixels }

    /** The picture as it is shown, turned the way the camera meant, at most [most] pixels on its longer side. */
    fun picture(context: Context, uri: Uri, most: Int = Int.MAX_VALUE): Bitmap? = runCatching {
        if (Build.VERSION.SDK_INT >= 28) {
            android.graphics.ImageDecoder.decodeBitmap(android.graphics.ImageDecoder.createSource(context.contentResolver, uri)) { d, info, _ ->
                d.allocator = android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE
                val long = maxOf(info.size.width, info.size.height)
                // Past this a picture would not fit in memory whole; halving keeps it far sharper than any screen.
                val limit = min(most, 6000)
                var n = 1; while (long / n > limit) n *= 2
                if (n > 1) d.setTargetSampleSize(n)
            }
        } else {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            val long = maxOf(bounds.outWidth, bounds.outHeight); val limit = min(most, 6000)
            var n = 1; while (long / n > limit) n *= 2
            val b = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = n }) } ?: return@runCatching null
            val turn = context.contentResolver.openInputStream(uri)?.use { android.media.ExifInterface(it).getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 1) } ?: 1
            val deg = when (turn) { 6 -> 90f; 3 -> 180f; 8 -> 270f; else -> 0f }
            if (deg == 0f) b else Bitmap.createBitmap(b, 0, 0, b.width, b.height, Matrix().apply { postRotate(deg) }, true)
        }
    }.getOrNull()

    /** The piece of the picture at [uri], written to [out]: PNG for a PNG (a screenshot's words stay sharp), JPEG otherwise. */
    fun piece(context: Context, uri: Uri, p: Part, png: Boolean, out: File): Boolean {
        val whole = picture(context, uri) ?: return false
        val x = (p.left * whole.width).toInt().coerceIn(0, whole.width - 1); val y = (p.top * whole.height).toInt().coerceIn(0, whole.height - 1)
        val w = (p.wide * whole.width).toInt().coerceIn(1, whole.width - x); val h = (p.tall * whole.height).toInt().coerceIn(1, whole.height - y)
        val cut = Bitmap.createBitmap(whole, x, y, w, h)
        out.outputStream().use { cut.compress(if (png) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 95, it) }
        return out.length() > 0
    }

    /**
     * The stretch [from]..[to] of the film at [uri], written to [out] as MP4. Where the film allows it, the stretch is
     * copied as it is, without encoding it again; otherwise it is encoded. [progress] hears 0..1 along the way.
     */
    @androidx.annotation.OptIn(UnstableApi::class, androidx.media3.common.util.ExperimentalApi::class)
    suspend fun stretch(context: Context, uri: Uri, from: Long, to: Long, out: File, progress: (Float) -> Unit): Boolean = withContext(Dispatchers.Main) {
        suspendCancellableCoroutine { k ->
            val ticks = Handler(Looper.getMainLooper())
            lateinit var t: Transformer
            val held = ProgressHolder()
            val tick = object : Runnable {
                override fun run() {
                    if (t.getProgress(held) == Transformer.PROGRESS_STATE_AVAILABLE) progress(held.progress / 100f)
                    ticks.postDelayed(this, 250)
                }
            }
            t = Transformer.Builder(context)
                .experimentalSetTrimOptimizationEnabled(true)
                .addListener(object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, exportResult: ExportResult) { ticks.removeCallbacks(tick); if (k.isActive) k.resume(true) }
                    override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) { ticks.removeCallbacks(tick); if (k.isActive) k.resume(false) }
                })
                .build()
            val item = MediaItem.Builder().setUri(uri).setClippingConfiguration(MediaItem.ClippingConfiguration.Builder().setStartPositionMs(from).setEndPositionMs(to).build()).build()
            k.invokeOnCancellation { ticks.removeCallbacks(tick); ticks.post { t.cancel() } }
            runCatching { t.start(item, out.path); ticks.post(tick) }.onFailure { if (k.isActive) k.resume(false) }
        }
    }
}
