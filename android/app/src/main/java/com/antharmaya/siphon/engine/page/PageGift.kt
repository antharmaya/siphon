package com.antharmaya.siphon.engine.page

import java.io.File
import java.io.FileOutputStream
import java.util.Base64

/**
 * A file a page made inside itself and hands over: an edited picture, a list as a table, a paper it wrote. It exists
 * only in the page's memory, so the page passes it on piece by piece. Taken only after a tap on its download, and only
 * from the page that was given [key]; its name is a wish, never a path.
 */
class PageGift(val dir: File, val key: String, private val named: (String, String) -> String, private val free: () -> Long = { dir.usableSpace }, private val onEnd: (File?) -> Unit) {
    private var file: File? = null
    private var out: FileOutputStream? = null
    private var left = 0L
    private var over = false

    @Synchronized fun begin(k: String, name: String, mime: String, size: Long): Boolean {
        if (k != key || over || out != null) return false
        dir.mkdirs()
        if (size !in 1..MOST || size > free() - SPARE) { end(null); return false }
        left = size
        file = File(File(dir, PLACE).apply { mkdirs() }, named(name, mime).replace(Regex("[/\\\\\\u0000]"), "_").trimStart('.').takeLast(120).ifBlank { "file" })
        out = FileOutputStream(file)
        return true
    }

    @Synchronized fun piece(k: String, base64: String): Boolean {
        val o = out ?: return false
        if (k != key || over) return false
        val b = runCatching { Base64.getDecoder().decode(base64) }.getOrNull()
        // More than it said it would be, or not what was agreed on: then it isn't the file.
        if (b == null || b.size > left) { end(null); return false }
        return runCatching { o.write(b); left -= b.size }.onFailure { end(null) }.isSuccess
    }

    @Synchronized fun whole(k: String) { if (k == key && !over) end(file.takeIf { out != null && left == 0L }) }

    /** It couldn't, or nobody waits any more. */
    @Synchronized fun end(got: File? = null) {
        if (over) return
        over = true
        runCatching { out?.close() }
        if (got == null) dir.deleteRecursively()
        onEnd(got)
    }

    companion object {
        /** Where in a download's working folder such a file lies. */
        const val PLACE = "given"
        private const val MOST = 2L shl 30
        private const val SPARE = 200L shl 20
    }
}
