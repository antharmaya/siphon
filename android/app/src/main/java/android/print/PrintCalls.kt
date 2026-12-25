package android.print

import android.os.CancellationSignal
import android.os.ParcelFileDescriptor

/**
 * Android lets an app print a page to a PDF of its own only through the callbacks of a print document, and those can
 * be made only from inside this package. This file is that much and no more; what the steps mean is in
 * com.antharmaya.siphon.engine.page.PrintRun.
 */
object PrintCalls {
    /** Lays [adapter]'s document out on pages of [attributes]; [done] hears whether it worked. */
    fun layout(adapter: PrintDocumentAdapter, attributes: PrintAttributes, cancel: CancellationSignal, done: (Boolean, String?) -> Unit) {
        adapter.onLayout(null, attributes, cancel, object : PrintDocumentAdapter.LayoutResultCallback() {
            override fun onLayoutFinished(info: PrintDocumentInfo?, changed: Boolean) = done(true, null)
            override fun onLayoutFailed(error: CharSequence?) = done(false, error?.toString())
            override fun onLayoutCancelled() = done(false, null)
        }, null)
    }

    /** Writes every page into [into]; [done] hears whether anything was written. */
    fun write(adapter: PrintDocumentAdapter, into: ParcelFileDescriptor, cancel: CancellationSignal, done: (Boolean, String?) -> Unit) {
        adapter.onWrite(arrayOf(PageRange.ALL_PAGES), into, cancel, object : PrintDocumentAdapter.WriteResultCallback() {
            override fun onWriteFinished(pages: Array<out PageRange>?) = done(!pages.isNullOrEmpty(), null)
            override fun onWriteFailed(error: CharSequence?) = done(false, error?.toString())
            override fun onWriteCancelled() = done(false, null)
        })
    }
}
