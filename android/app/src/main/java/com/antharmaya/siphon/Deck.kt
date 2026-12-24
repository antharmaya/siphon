package com.antharmaya.siphon

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.net.Uri
import androidx.annotation.OptIn
import androidx.core.graphics.createBitmap
import androidx.core.graphics.get
import androidx.media3.common.ForwardingSimpleBasePlayer
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.UnstableApi
import com.antharmaya.siphon.ui.engine.Streams
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import kotlin.math.abs

/**
 * The player as the phone sees it. Siphon plays one file at a time and knows itself what lies beside it; this adds the
 * next and the previous song to what the lock screen, headphones and watches can ask for.
 */
@OptIn(UnstableApi::class)
class Deck(player: Player) : ForwardingSimpleBasePlayer(player) {
    var go: (Int) -> Unit = {}
    private var before = false
    private var after = false

    fun near(before: Boolean, after: Boolean) {
        if (before == this.before && after == this.after) return
        this.before = before; this.after = after
        invalidateState()
    }

    override fun getState(): State = super.getState().let { s ->
        s.buildUpon().setAvailableCommands(
            s.availableCommands.buildUpon().removeAll(Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
                .addIf(Player.COMMAND_SEEK_TO_NEXT, after).addIf(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM, after).addIf(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM, before).build(),
        ).build()
    }

    override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
        when (seekCommand) {
            Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM -> go(1)
            Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM -> go(-1)
            // As everywhere: a song that is under way starts again first, and one that just began gives way to the one before.
            Player.COMMAND_SEEK_TO_PREVIOUS -> if (before && player.currentPosition < BEGUN) go(-1) else player.seekTo(0)
            else -> return super.handleSeek(mediaItemIndex, positionMs, seekCommand)
        }
        return Futures.immediateVoidFuture()
    }

    companion object { const val BEGUN = 3_000L }
}

/** The picture the phone shows beside a song: always a square, without a video's black bars, and never missing. */
@OptIn(UnstableApi::class)
class Covers(private val from: BitmapLoader) : BitmapLoader {
    override fun supportsMimeType(mimeType: String) = from.supportsMimeType(mimeType)
    override fun decodeBitmap(data: ByteArray): ListenableFuture<Bitmap> = Futures.transform(from.decodeBitmap(data), ::square, MoreExecutors.directExecutor())
    override fun loadBitmap(uri: Uri): ListenableFuture<Bitmap> = Futures.transform(from.loadBitmap(uri), ::square, MoreExecutors.directExecutor())

    override fun loadBitmapFromMetadata(metadata: MediaMetadata): ListenableFuture<Bitmap> {
        val own = { drawn(metadata.extras?.getString(NAME) ?: metadata.title?.toString().orEmpty()) }
        val found = super.loadBitmapFromMetadata(metadata) ?: return Futures.immediateFuture(own())
        return Futures.catching(found, Exception::class.java, { own() }, MoreExecutors.directExecutor())
    }

    companion object {
        private const val SIDE = 640

        fun square(b: Bitmap): Bitmap {
            val top = bar(b) { it }
            val low = bar(b) { b.height - 1 - it }
            // Bars come in pairs. A dark sky over a bright street is part of the picture.
            val cut = if (top > b.height / 20 && abs(top - low) <= b.height / 50 + 1) maxOf(top, low) else 0
            val high = b.height - 2 * cut
            val side = minOf(b.width, high)
            if (side == b.width && side == b.height && side <= SIDE) return b
            val x = (b.width - side) / 2
            val y = cut + (high - side) / 2
            val to = minOf(side, SIDE)
            return createBitmap(to, to).also { Canvas(it).drawBitmap(b, Rect(x, y, x + side, y + side), Rect(0, 0, to, to), Paint(Paint.FILTER_BITMAP_FLAG)) }
        }

        /** How many black lines there are from one edge on, at most a quarter of the height. */
        private inline fun bar(b: Bitmap, line: (Int) -> Int): Int {
            var n = 0
            while (n < b.height / 4 && (0 until 24).all { k -> b[(b.width - 1) * k / 23, line(n)].let { Color.red(it) < 20 && Color.green(it) < 20 && Color.blue(it) < 20 } }) n++
            return n
        }

        const val NAME = "name"

        /** What the app itself draws for a sound that has no picture, by its file's name. */
        fun drawn(name: String): Bitmap = createBitmap(SIDE, SIDE).also { b ->
            val c = Canvas(b)
            val h = name.hashCode()
            fun tint(i: Int, k: Float) = Streams.mix(0x0A0D14, Streams.LAGOON[Streams.hue(h, i)], k) or (0xFF shl 24)
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND; strokeWidth = SIDE / (Streams.BARS * 1.9f) }
            c.drawColor(tint(3, .22f))
            repeat(Streams.BARS) { i ->
                val k = Streams.bar(h, i) / 2.4f
                val x = SIDE * (i + .95f) / (Streams.BARS + .9f)
                p.color = tint(i + (h and 3), .85f)
                c.drawLine(x, SIDE * (.5f - k), x, SIDE * (.5f + k), p)
            }
        }
    }
}
