package com.antharmaya.siphon

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.content.IntentCompat
import com.antharmaya.siphon.data.LibraryItem
import com.antharmaya.siphon.model.Words
import com.antharmaya.siphon.model.say
import com.antharmaya.siphon.ui.app.ViewerScreen
import com.antharmaya.siphon.ui.theme.Look
import com.antharmaya.siphon.ui.theme.SiphonTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * "Play with Siphon": a video, sound or photo another app hands over, in Siphon's player. It stands by itself,
 * so going back leads to the app the person came from, and downloads and Home stay as they were.
 */
class PlayActivity : ComponentActivity() {
    override fun attachBaseContext(base: Context) = super.attachBaseContext(Words.wrap(base))

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(android.graphics.Color.TRANSPARENT), SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        if (Build.VERSION.SDK_INT >= 29) window.decorView.isForceDarkAllowed = false
        val prefs = (application as SiphonApp).repository.prefs
        setContent {
            var look by remember { mutableStateOf(Look.from(prefs)) }
            var items by remember { mutableStateOf<List<LibraryItem>?>(null) }
            LaunchedEffect(Unit) {
                items = withContext(Dispatchers.IO) { handed(this@PlayActivity, intent) }
                if (items.isNullOrEmpty()) { Toast.makeText(this@PlayActivity, say(R.string.file_didnt_open), Toast.LENGTH_SHORT).show(); finish() }
            }
            SiphonTheme(look) { items?.takeIf { it.isNotEmpty() }?.let { ViewerScreen(it, 0, ::finish, ::pass, ::elsewhere, null, onPace = { p -> look = look.copy(pace = p); look.save(prefs) }) } }
        }
    }

    private fun pass(i: LibraryItem) = send(Intent(Intent.ACTION_SEND).setType(i.mimeType).putExtra(Intent.EXTRA_STREAM, Uri.parse(i.uri)), i)
    private fun elsewhere(i: LibraryItem) = send(Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(i.uri), i.mimeType), i)

    // It was only lent to Siphon, so it can be passed on, but some apps don't allow that.
    private fun send(what: Intent, i: LibraryItem) {
        what.clipData = ClipData.newRawUri(i.title, Uri.parse(i.uri))
        runCatching { startActivity(Intent.createChooser(what.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null)) }
            .onFailure { Toast.makeText(this, say(R.string.file_didnt_open), Toast.LENGTH_SHORT).show() }
    }

    companion object {
        /** What an app handed over: one thing to look at, or several that were shared together. */
        fun handed(c: Context, i: Intent): List<LibraryItem> {
            val uris = when (i.action) {
                Intent.ACTION_SEND -> listOfNotNull(IntentCompat.getParcelableExtra(i, Intent.EXTRA_STREAM, Uri::class.java))
                Intent.ACTION_SEND_MULTIPLE -> IntentCompat.getParcelableArrayListExtra(i, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
                else -> listOfNotNull(i.data)
            }
            return uris.filter { it.scheme == "content" || it.scheme == "file" }.distinct().map { u -> item(c, u, i.type) }.filter { it.kind != LibraryItem.Kind.FILE }
        }

        private fun item(c: Context, u: Uri, said: String?): LibraryItem {
            var name: String? = null
            var size: Long? = null
            if (u.scheme == "content") runCatching {
                c.contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { r -> if (r.moveToFirst()) { name = r.getString(0); size = if (r.isNull(1)) null else r.getLong(1) } }
            }
            val called = name ?: u.lastPathSegment?.substringAfterLast('/') ?: "Siphon"
            val type = runCatching { c.contentResolver.getType(u) }.getOrNull()?.takeIf { '*' !in it } ?: said.orEmpty()
            return LibraryItem(u.toString(), called, type, size, 0, called.substringBeforeLast('.'), folder = "")
        }
    }
}
