package com.antharmaya.siphon.data

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.pdf.PdfRenderer
import android.graphics.pdf.PdfRendererPreV
import android.net.Uri
import android.os.Build
import android.os.ext.SdkExtensions

/**
 * The words of a PDF, read by Android itself: from Android 15 by its own PDF reader, and on Android 12 to 14 by the
 * same reader where the phone's PDF part has been updated to it. Older phones can't, and their PDFs are found by name.
 */
object PdfText {
    /** Android 12 to 14 have the reader once their PDF part reaches this. */
    private const val PRE_V = 13

    fun can(): Boolean = Build.VERSION.SDK_INT >= 35 || (Build.VERSION.SDK_INT >= 31 && SdkExtensions.getExtensionVersion(Build.VERSION_CODES.S) >= PRE_V)

    /** Page after page, until [most] letters; null when it can't be read. A PDF of pictures gives back nothing. */
    @SuppressLint("NewApi")
    fun of(context: Context, uri: String, most: Int): String? = runCatching {
        if (!can()) return null
        context.contentResolver.openFileDescriptor(Uri.parse(uri), "r")?.use { fd ->
            val out = StringBuilder()
            fun add(page: String) { if (page.isNotBlank()) { if (out.isNotEmpty()) out.append("\n\n"); out.append(page.trim()) } }
            if (Build.VERSION.SDK_INT >= 35) PdfRenderer(fd).use { r ->
                for (n in 0 until r.pageCount) { if (out.length >= most) break; r.openPage(n).use { p -> add(p.textContents.joinToString("\n") { it.text }) } }
            } else PdfRendererPreV(fd).use { r ->
                for (n in 0 until r.pageCount) { if (out.length >= most) break; r.openPage(n).use { p -> add(p.textContents.joinToString("\n") { it.text }) } }
            }
            out.take(most).toString()
        }
    }.getOrNull()
}
