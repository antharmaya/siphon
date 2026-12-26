package com.antharmaya.siphon.data

import android.content.Context
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Everything kept, in one place: Siphon's library, the phone's own gallery, and the folder below with its bin. Every
 * screen shows these lists and nothing else, so a change made anywhere (a delete, a move below, a download finishing,
 * a photo deleted in another app) shows everywhere at once.
 *
 * After any change [changed] is called, or Android's own index of files says so; the lists are read again together,
 * once for a burst of changes. The gallery is read only once someone has asked for it ([readPhone]); the folder below
 * only while it is open ([openBelow]), and it is forgotten when it closes.
 */
class Shelves(
    private val context: Context,
    private val scope: CoroutineScope,
    private val readLibrary: suspend () -> List<LibraryItem>,
    private val readGallery: suspend () -> List<LibraryItem>? = { PhoneGallery.load(context) },
    private val readBelow: suspend () -> Pair<List<LibraryItem>, List<LibraryItem>> = { Below.load(context) to Below.binned(context) },
    /** How long a burst of changes is waited out before reading again. */
    private val settle: Long = 400,
) {
    private val _library = MutableStateFlow<List<LibraryItem>?>(null)
    private val _phone = MutableStateFlow<List<LibraryItem>?>(null)
    private val _below = MutableStateFlow<List<LibraryItem>>(emptyList())
    private val _binned = MutableStateFlow<List<LibraryItem>>(emptyList())
    val library: StateFlow<List<LibraryItem>?> = _library
    val phone: StateFlow<List<LibraryItem>?> = _phone
    val below: StateFlow<List<LibraryItem>> = _below
    val binned: StateFlow<List<LibraryItem>> = _binned

    @Volatile private var phoneWanted = false
    @Volatile private var belowOpen = false
    private val one = Mutex()
    private val asks = Channel<Unit>(Channel.CONFLATED)

    init {
        scope.launch { for (ask in asks) { delay(settle); asks.tryReceive(); runCatching { readAll() } } }
    }

    /** Something kept changed: everything is read again, a moment later. */
    fun changed() { asks.trySend(Unit) }

    /** Everything read again now; when it returns, every list is up to date. */
    suspend fun now(): List<LibraryItem> { readAll(); return _library.value.orEmpty() }

    private suspend fun readAll() = one.withLock {
        withContext(Dispatchers.IO) {
            _library.value = readLibrary()
            if (phoneWanted) gallery()
            if (belowOpen) readBelow().let { (b, bin) -> if (belowOpen) { _below.value = b; _binned.value = bin } }
        }
    }

    /** The gallery from now on, read at once. */
    suspend fun readPhone() { phoneWanted = true; one.withLock { withContext(Dispatchers.IO) { gallery() } } }

    private var missed = 0

    /**
     * The gallery read again. A read that failed keeps what was shown and is tried again shortly, a few times, rather
     * than saying the phone has nothing on it.
     */
    private suspend fun gallery() {
        val read = readGallery()
        if (read != null) { missed = 0; _phone.value = read }
        else if (++missed <= 3) scope.launch { delay(1_500L * missed); changed() }
    }

    /** The gallery turned off: nothing of it is kept. */
    fun dropPhone() { phoneWanted = false; _phone.value = null }

    /** The folder below opened (read at once), or closed (forgotten, so nothing of it stays in memory). */
    suspend fun openBelow() { belowOpen = true; one.withLock { withContext(Dispatchers.IO) { readBelow().let { (b, bin) -> _below.value = b; _binned.value = bin } } } }
    fun closeBelow() { belowOpen = false; _below.value = emptyList(); _binned.value = emptyList() }

    private var watching: ContentObserver? = null

    /** Android's index of files: a photo taken, deleted in another app, or a download landing. */
    fun watch() {
        if (watching != null) return
        val o = object : ContentObserver(Handler(Looper.getMainLooper())) { override fun onChange(self: Boolean) = changed() }
        runCatching { context.contentResolver.registerContentObserver(MediaStore.Files.getContentUri("external"), true, o); watching = o }
    }

    fun stopWatching() { watching?.let { runCatching { context.contentResolver.unregisterContentObserver(it) } }; watching = null }
}
