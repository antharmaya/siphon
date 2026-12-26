package com.antharmaya.siphon.data

import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ShelvesTest {
    private fun item(n: Int) = LibraryItem("content://x/$n", "f$n.jpg", "image/jpeg", 1, n.toLong(), "f$n")

    @Test fun aBurstOfChangesIsOneReadAndEveryListFollows() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val reads = AtomicInteger(); val phoneReads = AtomicInteger()
        var disk = listOf(item(1), item(2))
        var gallery = listOf(item(9))
        val s = Shelves(ApplicationProvider.getApplicationContext(), scope, { reads.incrementAndGet(); disk }, { phoneReads.incrementAndGet(); gallery }, { listOf(item(5)) to emptyList() }, settle = 60)
        repeat(6) { s.changed() }
        delay(400)
        assertEquals(1, reads.get())
        assertEquals(2, s.library.value!!.size)
        assertNull(s.phone.value) // nobody asked for the gallery: it is not read
        assertEquals(0, phoneReads.get())

        s.readPhone()
        disk = listOf(item(1)); gallery = emptyList() // deleted in the gallery: gone from both
        s.changed(); delay(400)
        assertEquals(listOf(item(1)), s.library.value)
        assertEquals(emptyList<LibraryItem>(), s.phone.value)

        s.openBelow(); assertEquals(listOf(item(5)), s.below.value)
        s.closeBelow(); s.changed(); delay(400)
        assertEquals(emptyList<LibraryItem>(), s.below.value) // closed, it stays forgotten
        s.dropPhone(); assertNull(s.phone.value)
        scope.cancel()
    }

    @Test fun aGalleryThatCouldNotBeReadIsNotCalledEmpty() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        var answers = true
        val reads = AtomicInteger()
        val s = Shelves(ApplicationProvider.getApplicationContext(), scope, { listOf(item(1)) }, { reads.incrementAndGet(); if (answers) listOf(item(9)) else null }, { emptyList<LibraryItem>() to emptyList() }, settle = 20)
        s.readPhone(); assertEquals(listOf(item(9)), s.phone.value)
        // Android does not answer: what was shown stays, never an empty gallery.
        answers = false
        s.changed(); delay(200)
        assertEquals(listOf(item(9)), s.phone.value)
        // It is tried again by itself, and once Android answers, the gallery follows.
        answers = true
        delay(2_500)
        assertEquals(listOf(item(9)), s.phone.value)
        assertTrue("tried again after the miss: ${reads.get()}", reads.get() >= 3)
        scope.cancel()
    }
}
