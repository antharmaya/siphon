package com.antharmaya.siphon.ui

import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.view.textclassifier.TextClassifier
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import com.antharmaya.siphon.MainActivity
import com.antharmaya.siphon.model.SiphonFormatters

/** Whether a link is waiting on the clipboard, and the way to take it. */
@Stable
class CopiedLink(val waiting: Boolean, val take: () -> Boolean)

/**
 * Notices a copied link without reading it. Android labels what a clip holds, and reading the label
 * shows no "pasted from your clipboard" notice; the clip itself is only read in [CopiedLink.take],
 * after a tap. Before Android 12 there is no such label, so [CopiedLink.waiting] stays false.
 */
@Composable
fun rememberCopiedLink(): CopiedLink {
    val context = LocalContext.current
    val clipboard = remember(context) { context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager }
    val focused = LocalWindowInfo.current.isWindowFocused
    var found by remember { mutableLongStateOf(0L) }
    var taken by rememberSaveable { mutableStateOf(0L) }

    // An app may only look at the clipboard while it has focus.
    DisposableEffect(clipboard, focused) {
        val look = ClipboardManager.OnPrimaryClipChangedListener { found = clipboard.linkStamp() }
        if (focused) {
            found = clipboard.linkStamp()
            clipboard.addPrimaryClipChangedListener(look)
        }
        onDispose { clipboard.removePrimaryClipChangedListener(look) }
    }

    return remember(found, taken) {
        CopiedLink(waiting = found != 0L && found != taken) {
            val text = clipboard.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)
            val url = SiphonFormatters.extractUrlFromShareText(text?.toString())
            taken = found
            if (url != null) context.startActivity(asShared(context, url))
            url != null
        }
    }
}

/** The same road as a link shared from another app, so both get the same treatment. */
private fun asShared(context: Context, url: String) =
    Intent(context, MainActivity::class.java)
        .setAction(Intent.ACTION_SEND)
        .setType("text/plain")
        .putExtra(Intent.EXTRA_TEXT, url)

/** When the clip that holds a link was copied, or 0 when it holds something else. */
private fun ClipboardManager.linkStamp(): Long {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return 0L
    val about = primaryClipDescription ?: return 0L
    if (about.classificationStatus != ClipDescription.CLASSIFICATION_COMPLETE) return 0L
    return if (about.getConfidenceScore(TextClassifier.TYPE_URL) >= 0.7f) about.timestamp else 0L
}
