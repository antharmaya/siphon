package com.antharmaya.siphon.send

import com.antharmaya.siphon.R
import com.antharmaya.siphon.model.say
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract

/** A folder the person picked on this phone: a memory card, a USB drive, or an app that offers its folders to others. */
class FolderCarrier(private val context: Context, private val place: OwnPlace) : Carrier {
    private val tree = Uri.parse(place.address)
    private val top = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))

    override fun check() { list() }

    /** Name to size, for what is in the folder now. */
    private fun list(): Map<String, Long> = runCatching {
        val kids = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        context.contentResolver.query(kids, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_SIZE), null, null, null)!!.use { c -> buildMap { while (c.moveToNext()) put(c.getString(0).orEmpty(), c.getLong(1)) } }
    }.getOrElse { throw PlaceRefused(say(R.string.place_away, place.name)) }

    override fun send(file: Outgoing, stop: () -> Boolean, sent: (Long) -> Unit): String {
        val there = list()
        var n = 1
        var name = file.name
        while (true) { val s = there[name] ?: break; if (s == file.size) { sent(file.size); return name }; name = Names.next(file.name, ++n) }
        val made = DocumentsContract.createDocument(context.contentResolver, top, file.mime.ifBlank { "application/octet-stream" }, name) ?: throw PlaceRefused(say(R.string.place_no_write, place.name))
        try {
            context.contentResolver.openOutputStream(made, "w")!!.use { out ->
                file.open().use { s ->
                    val buf = ByteArray(256 * 1024)
                    while (true) {
                        if (stop()) throw InterruptedException("Paused or cancelled")
                        val r = s.read(buf)
                        if (r < 0) break
                        out.write(buf, 0, r)
                        sent(r.toLong())
                    }
                }
            }
        } catch (e: Exception) {
            runCatching { DocumentsContract.deleteDocument(context.contentResolver, made) }
            throw e
        }
        return name
    }
}
