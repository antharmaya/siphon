@file:OptIn(ExperimentalSharedTransitionApi::class)

package com.antharmaya.siphon.ui.app

import androidx.compose.runtime.DisposableEffect
import com.antharmaya.siphon.R
import com.antharmaya.siphon.model.say
import com.antharmaya.siphon.model.sayMany
import com.antharmaya.siphon.model.sayThings
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.antharmaya.siphon.data.LibraryItem
import com.antharmaya.siphon.data.PhoneGallery
import com.antharmaya.siphon.data.SiphonRepository
import com.antharmaya.siphon.model.GrabOptions
import com.antharmaya.siphon.model.HomeFeed
import com.antharmaya.siphon.model.HomeItem
import com.antharmaya.siphon.model.LinkLook
import com.antharmaya.siphon.model.Picks
import com.antharmaya.siphon.model.Machine
import com.antharmaya.siphon.model.SiphonFormatters
import com.antharmaya.siphon.model.UnifiedJob
import com.antharmaya.siphon.ui.engine.MarkState
import com.antharmaya.siphon.ui.engine.OpeningOverlay
import com.antharmaya.siphon.ui.screens.called
import com.antharmaya.siphon.ui.screens.CapturePick
import com.antharmaya.siphon.ui.screens.ReviewSheet
import com.antharmaya.siphon.ui.theme.LocalLook
import com.antharmaya.siphon.ui.theme.Look
import com.antharmaya.siphon.ui.theme.Motion
import com.antharmaya.siphon.ui.theme.Night
import com.antharmaya.siphon.ui.theme.SiphonTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

sealed class Screen(val key: String) {
    data object Home : Screen("home")
    data class Link(val url: String, val headers: Map<String, String>, val id: String, val known: LinkLook? = null) : Screen("link:$id")
    data class Choose(val look: LinkLook.Collection, val options: GrabOptions) : Screen("choose:${options.id}")
    data class Job(val jobKey: String) : Screen("job:$jobKey")
    data class Group(val id: String) : Screen("group:$id")
    data class Viewer(val uris: List<String>, val start: String) : Screen("viewer:$start")
    /** A file that is still arriving, played already. */
    data class Arriving(val item: LibraryItem) : Screen("viewer:${item.uri}")
    /** Each time it is opened is a visit of its own: a page sent here while another is open must not find that one still there. */
    class Browser(val url: String, val signInFor: String? = null, val signIn: Boolean = signInFor != null) : Screen("browser:${visits++}") {
        /** Where it was, while another screen is in front. */
        val kept = android.os.Bundle()
        private companion object { var visits = 0 }
    }
    data object Library : Screen("library")
    /** Making room on a nearly full phone. */
    data object Room : Screen("room")
    /** Keeping a stretch of a film, or a piece of a picture: on the thing itself, from the viewer. */
    data class Trim(val item: LibraryItem, val at: Long) : Screen("trim:${item.uri}")
    data class Crop(val item: LibraryItem) : Screen("crop:${item.uri}")
    /** Something to read, in Siphon's own reader (see [Reader.opens]). */
    data class Reader(val item: LibraryItem) : Screen("reader:${item.uri}")
    /** The folder below, what is in it large, and the Library while things are brought there or the key is chosen. */
    data object Below : Screen("below")
    /** One of the folder's files, large, with the others it was shown among ([uris]) a swipe away. */
    data class BelowView(val uris: List<String>, val start: String) : Screen("below-view:$start")
    data object Bring : Screen("bring")
    data object ChooseKey : Screen("choose-key")
    data class Folder(val id: String) : Screen("folder:$id")
    data object Connections : Screen("connections")
    data object Pair : Screen("pair")
    data object Licences : Screen("licences")
    data object AddPlace : Screen("add-place")
    data object Yours : Screen("yours")
}

/** A link handed to the app from outside, or null. [consume] is called once it has been opened. */
class Incoming(val url: String, val headers: Map<String, String> = emptyMap(), val file: android.net.Uri? = null, val page: Boolean = false)

@Composable
fun SiphonShell(repo: SiphonRepository, incoming: Incoming?, consume: () -> Unit, opening: Boolean) {
    var look by remember { mutableStateOf(Look.from(repo.prefs)) }
    SiphonTheme(look) {
        val state by repo.state.collectAsState()
        val faces by repo.faces.state.collectAsState()
        val stack = remember { mutableStateListOf<Screen>(Screen.Home) }
        val tongue = com.antharmaya.siphon.ui.theme.tongue()
        val feed = remember(state.jobs, tongue) { HomeFeed.of(state.jobs) }
        val homeGrid = rememberLazyGridState()
        val libraryGrid = rememberLazyGridState()
        // The shelf the library was left on: coming back from what was opened there finds it again.
        var shelf by rememberSaveable { mutableStateOf<LibraryItem.Kind?>(null) }
        val scope = rememberCoroutineScope()
        val clip = LocalClipboardManager.current
        // One copy of everything kept, for every screen: a change anywhere reads it all again (see Shelves).
        val library by repo.shelves.library.collectAsState()
        val cutting by repo.cutting.collectAsState()
        val excerpts by repo.excerpts.collectAsState()
        val goneMarks by repo.gone.marks.collectAsState()
        val goneLooking by repo.gone.looking.collectAsState()
        val goneSaid by repo.gone.said.collectAsState()
        val goneRound by repo.gone.round.collectAsState()
        val goneNow = remember(goneMarks, goneLooking, goneSaid, goneRound) { GoneNow(goneMarks, goneLooking, goneSaid, goneRound, repo.gone::look, repo.gone::lookAll) }
        var review by remember { mutableStateOf<String?>(null) }
        var start by remember { mutableStateOf(if (opening) 0f else null) }
        var mark by remember { mutableStateOf<Pair<Offset, Float>?>(null) }

        var sending by remember { mutableStateOf<Triple<List<com.antharmaya.siphon.model.SavedFileRef>, String?, String?>?>(null) }
        var waiting by remember { mutableStateOf<((com.antharmaya.siphon.send.OwnPlace) -> Unit)?>(null) }
        // A link was copied since the last time: the button says so. Android tells that much without the text being read.
        var copied by remember { mutableStateOf(false) }
        var copiedAt by remember { mutableStateOf(0L) }
        var usedCopy by rememberSaveable { mutableStateOf(0L) }
        val here = androidx.compose.ui.platform.LocalWindowInfo.current.isWindowFocused
        val board = androidx.compose.ui.platform.LocalContext.current.getSystemService(android.content.ClipboardManager::class.java)
        LaunchedEffect(here) {
            val d = if (here && android.os.Build.VERSION.SDK_INT >= 31) runCatching { board?.primaryClipDescription }.getOrNull() else null
            if (d != null && android.os.Build.VERSION.SDK_INT >= 31) {
                copiedAt = d.timestamp
                copied = copiedAt != usedCopy && System.currentTimeMillis() - copiedAt < 10 * 60_000 && d.classificationStatus == android.content.ClipDescription.CLASSIFICATION_COMPLETE && d.getConfidenceScore(android.view.textclassifier.TextClassifier.TYPE_URL) > .6f
            }
        }
        var held by remember { mutableStateOf<HomeItem?>(null) }
        var opened by remember { mutableStateOf<((String) -> Unit)?>(null) }
        val openFile = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) scope.launch { runCatching { repo.openTorrent(uri) }.onSuccess { opened?.invoke(it) }.onFailure { repo.showBanner(it.message ?: say(R.string.file_didnt_open)) } }
        }

        fun go(s: Screen) { if (stack.last().key != s.key) stack.add(s) }
        // What each open screen was showing; a screen closed with Back forgets it.
        val holder = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
        val openKeys = stack.mapTo(HashSet()) { it.key }
        var hadKeys by remember { mutableStateOf(emptySet<String>()) }
        LaunchedEffect(openKeys) { (hadKeys - openKeys).forEach(holder::removeState); hadKeys = openKeys }
        fun back() { if (stack.size > 1) stack.removeAt(stack.lastIndex) }
        fun homeNow() { while (stack.size > 1) stack.removeAt(stack.lastIndex) }
        fun open(url: String, headers: Map<String, String> = emptyMap()) = go(Screen.Link(url, headers, repo.newJobId()))
        fun found(url: String, look: LinkLook) = go(Screen.Link(url, mapOf("Referer" to url), repo.newJobId(), look))

        LaunchedEffect(incoming) {
            if (incoming == null) return@LaunchedEffect
            homeNow()
            if (incoming.file != null) runCatching { repo.openTorrent(incoming.file) }.onSuccess { open(it) }.onFailure { repo.showBanner(it.message ?: say(R.string.file_didnt_open)) } else if (incoming.page && incoming.url.startsWith("http")) go(Screen.Browser(incoming.url)) else open(incoming.url, incoming.headers)
            consume()
        }
        // The library follows the disk: read it again when a job's files change or a screen needs it.
        val saved = remember(state.jobs) { state.jobs.sumOf { it.savedFiles.size } }
        LaunchedEffect(saved, state.broughtHere, faces.kept, stack.last() is Screen.Library) { repo.shelves.changed() }
        DisposableEffect(Unit) { repo.shelves.watch(); onDispose { repo.shelves.stopWatching() } }
        // Back from another app, where something may have been deleted or taken.
        androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_START) { repo.shelves.changed() }
        // The phone's own videos and photos, for someone who turned that on. Read again whenever one comes back to them.
        var onPhone by rememberSaveable { mutableStateOf(false) }
        val phone by repo.shelves.phone.collectAsState()
        val app = androidx.compose.ui.platform.LocalContext.current
        var answered by remember { mutableIntStateOf(0) } // the offer in the library
        val wanted = remember(stack.last(), answered) { repo.prefs.phoneGallery }
        val offered = remember(stack.last(), answered) { !repo.prefs.phoneGallery && !repo.prefs.galleryDeclined }
        // A nearly full phone is told once, in the library; "Not now" holds for three days, or until the room left halves.
        var roomSaid by remember { mutableIntStateOf(0) }
        val space = remember(stack.last(), roomSaid) { com.antharmaya.siphon.data.Room.space() }
        val roomAsk = remember(space, roomSaid) { com.antharmaya.siphon.data.Room.nearlyFull(space.first, space.second) && com.antharmaya.siphon.data.Room.askAgain(System.currentTimeMillis(), space.first, repo.prefs.roomSaidAt, repo.prefs.roomFreeThen) }
        var twice by remember { mutableStateOf<List<List<LibraryItem>>>(emptyList()) }
        var roomPick by remember { mutableStateOf(emptySet<String>()) }
        val roomGrid = androidx.compose.foundation.lazy.grid.rememberLazyGridState()
        fun answerRoom() { repo.prefs.roomSaidAt = System.currentTimeMillis(); repo.prefs.roomFreeThen = space.first; roomSaid++ }
        val turnOn = rememberGalleryAsk { if (it != PhoneGallery.May.NONE) { repo.prefs.phoneGallery = true; onPhone = true; answered++ } }
        val may = remember(stack.last(), here, wanted) { if (wanted) PhoneGallery.may(app) else PhoneGallery.May.NONE }
        suspend fun readPhone() = repo.shelves.readPhone()
        LaunchedEffect(wanted, onPhone, here, may, stack.last() is Screen.Library) { if (!wanted) { onPhone = false; repo.shelves.dropPhone() } else if (onPhone && here && may != PhoneGallery.May.NONE && (stack.last() is Screen.Library || stack.last() is Screen.Folder)) readPhone() }
        // Bringing things below: which half is shown, and which of the phone's folders is open.
        var bringPhone by remember { mutableStateOf(false) }
        var bringAlbum by remember { mutableStateOf<com.antharmaya.siphon.data.Album?>(null) }
        val askPhone = rememberGalleryAsk { if (it != PhoneGallery.May.NONE) scope.launch { readPhone() } }
        val bin = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.StartIntentSenderForResult()) { r ->
            if (r.resultCode == android.app.Activity.RESULT_OK) { repo.shelves.changed(); repo.showBanner(say(R.string.moved_bin)) }
        }
        fun deleteOnPhone(list: List<LibraryItem>) {
            PhoneGallery.toBin(app, list)?.let { bin.launch(androidx.activity.result.IntentSenderRequest.Builder(it.intentSender).build()); return }
            scope.launch { val gone = list.count { repo.deleteSaved(it) }; repo.shelves.changed(); repo.showBanner(if (gone == list.size) say(R.string.deleted_n, gone) else say(R.string.delete_refused)) }
        }
        val moment = rememberMoment(state.jobs, feed, repo)

        fun openFiles(j: UnifiedJob, at: String? = null) {
            scope.launch {
                val all = repo.shelves.now()
                val mine = all.filter { i -> j.savedFiles.any { it.uri == i.uri } }
                if (mine.isEmpty()) repo.showBanner(say(R.string.file_gone)) else go(Screen.Viewer(mine.map { it.uri }, (mine.firstOrNull { it.uri == (at ?: j.lead()?.uri) } ?: mine[0]).uri))
            }
        }
        fun openItem(i: HomeItem) {
            if (i is HomeItem.Many) go(Screen.Group(i.id)) else i.jobs[0].let { j -> if (j.status == "done" && j.savedFiles.isNotEmpty() && !j.isBox()) openFiles(j) else go(Screen.Job(j.key)) }
        }

        BackHandler(stack.size > 1) { back() }
        // Files on their way to a place: which one, when there are several; how to add one, when there is none.
        fun sendOff(files: List<com.antharmaya.siphon.model.SavedFileRef>, title: String?, thumb: String?) {
            val all = state.ownPlaces
            fun to(p: com.antharmaya.siphon.send.OwnPlace) { repo.send(files, p, title, thumb); repo.showBanner(say(R.string.sending_to, p.name)) }
            if (all.isEmpty()) { waiting = { p -> to(p) }; go(Screen.AddPlace) } else if (all.size == 1) to(all[0]) else sending = Triple(files, title, thumb)
        }
        /** What was picked on a wall, and what to do with it. The phone's own files are deleted Android's way. */
        // The folder below: opened by its key alone, gone again the moment Siphon is left, never in a screenshot.
        val below by repo.shelves.below.collectAsState()
        val binned by repo.shelves.binned.collectAsState()
        val app0 = androidx.compose.ui.platform.LocalContext.current
        // Copies are looked for only on a nearly full phone, by size first, then by their first and last bytes.
        LaunchedEffect(roomAsk || Screen.Room in stack, library) { if ((roomAsk || Screen.Room in stack) && library != null) twice = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { com.antharmaya.siphon.data.Room.twins(library.orEmpty()) { com.antharmaya.siphon.data.Room.print(app0, it) } } }
        // Only what is the first again, byte for byte, is picked for the person: compared once while Make room is open,
        // not again after looking at one of them.
        val inRoom = stack.any { it == Screen.Room }
        LaunchedEffect(inRoom, twice) { roomPick = if (!inRoom) emptySet() else kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { com.antharmaya.siphon.data.Room.trulyExtra(app0, twice) }.mapTo(HashSet()) { it.uri } }
        val roomItems = remember(library) { library?.filter { it.folder == null } }
        suspend fun readBelow() = repo.shelves.openBelow()
        // A picture being made the key waits here until the phone's own lock has said yes.
        var making by remember { mutableStateOf<String?>(null) }
        fun opened() { making?.let { repo.prefs.belowKey = it; repo.showBanner(say(R.string.below_key_set)) }; making = null; go(Screen.Below) }
        val unlock = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()) { r -> if (r.resultCode == android.app.Activity.RESULT_OK) opened() else making = null }
        val keyguard = app0.getSystemService(android.app.KeyguardManager::class.java)
        // The key itself opens it: no PIN, no finger, nothing on the screen that says a lock is there. The phone's own lock is
        // asked only when a new key would replace the old one, so nobody else can make a key of their own and walk in.
        fun openBelow(newKey: String? = null) {
            making = newKey
            @Suppress("DEPRECATION") val ask = if (newKey != null && repo.prefs.belowKey != null && keyguard?.isDeviceSecure == true) keyguard.createConfirmDeviceCredentialIntent(say(R.string.below_unlock), null) else null
            if (ask == null) opened() else unlock.launch(ask)
        }
        // Any picture may become the key when there is none. Once there is one, the lock shows itself only for the key; for
        // others only once the key picture is gone from the phone (deleted by mistake), and then the phone's own lock guards
        // the new one. While the key is here, nothing on any wall gives the folder away.
        val keyNow = repo.prefs.belowKey
        val keyGone by androidx.compose.runtime.produceState(false, keyNow, library) {
            value = keyNow != null && library?.none { com.antharmaya.siphon.data.Below.keyOf(it) == keyNow } != false && kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { com.antharmaya.siphon.data.Below.findKey(app0, keyNow) == null }
        }
        val makes = keyNow == null || (keyGone && keyguard?.isDeviceSecure == true)
        // Away for a moment in Android's own file picker, for a locked copy: the folder stays as it was.
        var away by remember { mutableStateOf(false) }
        val secret = stack.any { it == Screen.Below || it is Screen.BelowView || it == Screen.Bring || (it is Screen.Reader && com.antharmaya.siphon.data.Below.owns(it.item.uri)) }
        fun belowShare(list: List<LibraryItem>) = repo.shareFiles(list.mapNotNull { i -> com.antharmaya.siphon.data.Below.shareable(app0, i)?.let { it.toString() to i.mimeType } })
        fun belowOpenWith(i: LibraryItem) {
            val u = com.antharmaya.siphon.data.Below.shareable(app0, i) ?: return
            runCatching { app0.startActivity(android.content.Intent.createChooser(android.content.Intent(android.content.Intent.ACTION_VIEW).setDataAndType(u, i.mimeType).addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION), say(R.string.open_other)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }
        fun copied(r: com.antharmaya.siphon.data.Below.Copied, saved: Boolean) = repo.showBanner(when (r) {
            is com.antharmaya.siphon.data.Below.Copied.Done -> if (saved) say(R.string.below_copy_saved) else say(R.string.below_copy_opened, r.files)
            com.antharmaya.siphon.data.Below.Copied.NoKey -> say(R.string.below_key_missing)
            com.antharmaya.siphon.data.Below.Copied.OtherKey -> say(R.string.below_copy_other_key)
            com.antharmaya.siphon.data.Below.Copied.Broken -> if (saved) say(R.string.couldnt_save) else say(R.string.below_copy_cant)
        })
        val saveCopy = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/octet-stream")) { u ->
            away = false
            if (u != null) scope.launch { repo.showBanner(say(R.string.below_saving_copy)); copied(kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { com.antharmaya.siphon.data.Below.saveCopy(app0, repo.prefs.belowKey, u) }, true) }
        }
        val openCopy = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { u ->
            away = false
            if (u != null) scope.launch { copied(kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { com.antharmaya.siphon.data.Below.openCopy(app0, repo.prefs.belowKey, u) }, false); repo.shelves.now() }
        }
        fun belowDo(d: BelowDeed, list: List<LibraryItem>, album: String?) = scope.launch {
            val io = kotlinx.coroutines.Dispatchers.IO
            val B = com.antharmaya.siphon.data.Below
            when (d) {
                BelowDeed.SHARE -> belowShare(list)
                BelowDeed.OUT -> {
                    val n = kotlinx.coroutines.withContext(io) { list.count { B.takeOut(app0, it) } }
                    repo.shelves.changed()
                    repo.showBanner(if (n < list.size) say(R.string.couldnt_save) else if (n == 1) say(R.string.below_moved_out, list[0].title) else say(R.string.below_moved_out_n, n))
                }
                BelowDeed.MOVE -> { kotlinx.coroutines.withContext(io) { B.setAlbum(app0, list, album) }; album?.let { repo.showBanner(say(R.string.below_moved_to, it)) } }
                BelowDeed.BIN -> { kotlinx.coroutines.withContext(io) { B.delete(app0, list) }; repo.showBanner(say(R.string.below_binned)) }
                BelowDeed.PUT_BACK -> kotlinx.coroutines.withContext(io) { B.putBack(app0, list) }
                BelowDeed.FORGET -> { val n = kotlinx.coroutines.withContext(io) { B.forget(app0, list) }; repo.showBanner(say(R.string.deleted_n, n)) }
            }
            repo.shelves.now()
        }
        DisposableEffect(secret) {
            val w = (app0 as? android.app.Activity)?.window
            if (secret) w?.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE) else w?.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
            onDispose { }
        }
        androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_STOP) { if (secret && !away) { stack.removeAll { it == Screen.Below || it is Screen.BelowView || it == Screen.Bring || (it is Screen.Reader && com.antharmaya.siphon.data.Below.owns(it.item.uri)) }; repo.shelves.closeBelow() } }
        // Leaving the folder forgets what is in it.
        LaunchedEffect(secret) { if (!secret) repo.shelves.closeBelow() }
        LaunchedEffect(stack.lastOrNull()) { if (stack.lastOrNull() == Screen.Below) readBelow() }

        // A move below waiting on Android's question about the phone's own originals.
        var moving by remember { mutableStateOf<Bringing?>(null) }
        fun broughtIn(b: Bringing, said: Boolean) = scope.launch {
            val moved = b.done + if (said) b.waiting.map { it.first } else emptyList()
            if (!said) kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { b.waiting.forEach { com.antharmaya.siphon.data.Below.drop(app0, it.second) } }
            repo.forgetSaved(moved.map { it.uri }.toSet())
            repo.shelves.now(); bringAlbum = null
            if (stack.lastOrNull() == Screen.Bring) back()
            // Moving a photo below can't reach its edited versions or a cloud's backup: said once, at the moment it matters.
            val phone = moved.any { it.folder != null }
            repo.showBanner((if (moved.size == b.asked) say(R.string.below_brought, moved.size) else say(R.string.below_not_moved, b.asked - moved.size)) + if (phone && moved.isNotEmpty()) ". " + say(R.string.below_edited_stay) else "")
        }
        val leaveIt = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.StartIntentSenderForResult()) { r ->
            moving?.let { broughtIn(it, r.resultCode == android.app.Activity.RESULT_OK) }; moving = null
        }
        // Android 10 asks about the phone's own originals one at a time; Android 9 and older let them go once storage may be written.
        var oneByOne by remember { mutableStateOf<Bringing?>(null) }
        lateinit var askNextRef: (Bringing) -> Unit
        val allowOne = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.StartIntentSenderForResult()) { r ->
            val b = oneByOne ?: return@rememberLauncherForActivityResult
            oneByOne = null
            val next = b.waiting.first()
            scope.launch {
                val gone = r.resultCode == android.app.Activity.RESULT_OK && kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { com.antharmaya.siphon.data.LibraryStore.delete(app0, next.first) }
                if (!gone) kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { com.antharmaya.siphon.data.Below.drop(app0, next.second) }
                askNextRef(Bringing(b.asked, if (gone) b.done + next.first else b.done, b.waiting.drop(1)))
            }
        }
        fun askNext(b: Bringing) {
            val next = b.waiting.firstOrNull() ?: run { broughtIn(b, false); return }
            val tried = runCatching { app0.contentResolver.delete(android.net.Uri.parse(next.first.uri), null, null) }
            val asked = tried.exceptionOrNull()
            when {
                (tried.getOrNull() ?: 0) > 0 -> askNext(Bringing(b.asked, b.done + next.first, b.waiting.drop(1)))
                android.os.Build.VERSION.SDK_INT >= 29 && asked is android.app.RecoverableSecurityException -> { oneByOne = b; allowOne.launch(androidx.activity.result.IntentSenderRequest.Builder(asked.userAction.actionIntent.intentSender).build()) }
                else -> { com.antharmaya.siphon.data.Below.drop(app0, next.second); askNext(Bringing(b.asked, b.done, b.waiting.drop(1))) }
            }
        }
        askNextRef = ::askNext
        val writeAsk = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { yes ->
            val b = oneByOne ?: return@rememberLauncherForActivityResult
            oneByOne = null
            if (yes) askNext(b) else broughtIn(b, false)
        }

        fun doWith(d: LibraryDeed, list: List<LibraryItem>) {
            if (d == LibraryDeed.DELETE && list.any { it.folder != null }) return deleteOnPhone(list)
            when (d) {
                    LibraryDeed.SHARE -> repo.shareFiles(list.map { it.uri to it.mimeType })
                    LibraryDeed.SEND -> sendOff(list.map { com.antharmaya.siphon.model.SavedFileRef(it.name, it.uri, mimeType = it.mimeType, sizeBytes = it.size) }, list.singleOrNull()?.title, list[0].pictures.firstOrNull())
                    LibraryDeed.COPY_LINK -> { clip.setText(androidx.compose.ui.text.AnnotatedString(list.mapNotNull { it.url }.distinct().joinToString("\n"))); repo.showBanner(say(R.string.copied)) }
                    LibraryDeed.BELOW -> scope.launch {
                        // Copied in and checked first; Siphon's own originals go at once, the phone's after one question from Android.
                        val io = kotlinx.coroutines.Dispatchers.IO
                        val copies = kotlinx.coroutines.withContext(io) { list.mapNotNull { i -> com.antharmaya.siphon.data.Below.copyIn(app0, i)?.let { i to it } } }
                        val left = kotlinx.coroutines.withContext(io) { copies.filterNot { (i, _) -> com.antharmaya.siphon.data.LibraryStore.delete(app0, i) } }
                        val ask = if (left.isEmpty() || android.os.Build.VERSION.SDK_INT < 30) null else runCatching { android.provider.MediaStore.createDeleteRequest(app0.contentResolver, left.map { android.net.Uri.parse(it.first.uri) }) }.getOrNull()
                        val bringing = Bringing(list.size, copies.map { it.first } - left.map { it.first }.toSet(), left)
                        when {
                            ask != null -> { moving = bringing; leaveIt.launch(androidx.activity.result.IntentSenderRequest.Builder(ask.intentSender).build()) }
                            left.isEmpty() || android.os.Build.VERSION.SDK_INT >= 30 -> broughtIn(bringing, false)
                            android.os.Build.VERSION.SDK_INT <= 28 && androidx.core.content.ContextCompat.checkSelfPermission(app0, android.Manifest.permission.WRITE_EXTERNAL_STORAGE) != android.content.pm.PackageManager.PERMISSION_GRANTED -> { oneByOne = bringing; writeAsk.launch(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) }
                            else -> askNext(bringing)
                        }
                    }
                    LibraryDeed.DELETE -> scope.launch {
                        val gone = list.count { repo.deleteSaved(it) }
                        repo.shelves.changed()
                        repo.showBanner(if (gone == list.size) say(R.string.deleted_n, gone) else say(R.string.deleted_some, gone, list.size - gone))
                    }
            }
        }
        state.askToKeepGoing?.let { stopped -> AskSheet(say(R.string.keep_going), if (stopped) say(R.string.keep_going_stopped) else say(R.string.keep_going_long), say(R.string.let_finish), say(R.string.not_now), repo::keepGoing) }
        var closed by remember { mutableStateOf<com.antharmaya.siphon.engine.WhyClosed.Report?>(null) }
        LaunchedEffect(Unit) { closed = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { repo.closedByItself() } }
        val here2 = androidx.compose.ui.platform.LocalContext.current
        if (start == null) closed?.let { r ->
            AskSheet(say(R.string.closed_itself), say(R.string.closed_line), say(R.string.closed_send), say(R.string.not_now)) { yes ->
                closed = null
                if (yes) runCatching { here2.startActivity(android.content.Intent.createChooser(android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain").putExtra(android.content.Intent.EXTRA_SUBJECT, say(R.string.closed_itself)).putExtra(android.content.Intent.EXTRA_TEXT, r.text), null)) }
            }
        }
        LaunchedEffect(state.looks) { if (state.looks > 0) look = Look.from(repo.prefs) } // changed on another device
        var where by remember(state.looks) { mutableStateOf(!repo.prefs.whereAnswered) }
        if (where && closed == null && start == null && incoming == null && state.askToKeepGoing == null && stack.last() == Screen.Home) WhereSheet { f ->
            if (f != null) repo.prefs.choices = repo.prefs.choices.copy(folders = f)
            repo.prefs.whereAnswered = true
            where = false
        }
        sending?.let { (files, title, thumb) ->
            DeedSheet(title ?: sayThings("files", files.size), say(R.string.where_to), state.ownPlaces.map { p -> Deed(Places.icon(p), p.name) { repo.send(files, p, title, thumb); repo.showBanner(say(R.string.sending_to, p.name)) } }, { sending = null }) { Picture(listOfNotNull(thumb), title.orEmpty(), Modifier.fillMaxSize(), label = files.firstOrNull()?.name?.let(::extension)) }
        }
        held?.let { i ->
            val lead = i.jobs[0]
            DeedSheet(if (i is HomeItem.Many) i.title else lead.displayTitle, (if (i is HomeItem.Many) i.words else com.antharmaya.siphon.model.JobWords.of(lead)).text, deeds(
                i, { openItem(i) }, { jobs -> repo.shareFiles(jobs.flatMap { it.savedFiles }.map { it.uri to it.mimeType }) }, { clip.setText(androidx.compose.ui.text.AnnotatedString(it)); repo.showBanner(say(R.string.copied)) },
                { open(it.url) }, repo::pauseJob, repo::resumeJob, repo::retryJob, { it.forEach(repo::deleteJob) }, { jobs -> sendOff(jobs.flatMap { it.savedFiles }, if (i is HomeItem.Many) i.title else lead.displayTitle, lead.pictures().firstOrNull()) },
            ), { held = null }) { Picture(lead.pictures(), lead.id, Modifier.fillMaxSize(), lead.kind(), label = lead.pictureLabel()) }
        }
        // In a new language everything is drawn anew, on the screen where it was picked.
        androidx.compose.runtime.key(tongue) { Box(Modifier.fillMaxSize().background(Night.Bg)) {
            SharedTransitionLayout {
                CompositionLocalProvider(LocalShared provides this, LocalGone provides goneNow) {
                    val ms = LocalLook.current.ms(260)
                    AnimatedContent(
                        stack.last(), Modifier.fillMaxSize(), contentKey = { it.key }, label = "screen",
                        transitionSpec = { (fadeIn(tween(ms, ms / 4)) togetherWith fadeOut(tween(ms * 2 / 3))) },
                    ) { s ->
                        CompositionLocalProvider(LocalVisibility provides this) { val page: @Composable () -> Unit = {
                            Box(if (s is Screen.Viewer || s is Screen.Arriving) Modifier.fillMaxSize() else Modifier.fillMaxSize().sides()) { when (s) {
                                Screen.Home -> {
                                    val m = Machine.of(state)
                                    HomeScreen(
                                        feed, moment, when (m) { is Machine.OutOfReach -> Night.Warn; is Machine.Ready -> Night.Good; Machine.Contacting -> Night.Live; Machine.None -> null },
                                        state.boxPaired, homeGrid, start, { o, z -> if (start != null) mark = o to z },
                                        pasteLabel = if (copied) say(R.string.paste_copied) else say(R.string.paste_link),
                                        onPaste = { usedCopy = copiedAt; copied = false; open(SiphonFormatters.extractUrlFromShareText(clip.getText()?.text).orEmpty()) },
                                        onLibrary = { shelf = null; go(Screen.Library) }, onConnections = { go(Screen.Connections) }, onYours = { go(Screen.Yours) }, onBrowser = { go(Screen.Browser("https://duckduckgo.com")) },
                                        onOpen = ::openItem, onHold = { held = it }, looking = faces.looking, onRefresh = { repo.connectBoxStream() },
                                        onNow = { n -> go(Screen.Viewer(n.items.map { it.uri }, n.item.uri)) },
                                        belowKey = repo.prefs.belowKey, onBelow = { openBelow() }, makes = makes, onMade = { openBelow(it) },
                                    )
                                }
                                is Screen.Link -> LookScreen(
                                    s.url, s.headers, s.id, repo.prefs, state, onLook = { u, h, i -> repo.look(u, h, i) }, onPeek = { repo.peek(it) }, onCancelLook = repo::cancelLook, onClose = ::back,
                                    onGet = { o -> runCatching { repo.submitGrab(o) }.onSuccess { scope.launch { homeGrid.scrollToItem(0) }; homeNow() }.onFailure { repo.showBanner(it.message ?: say(R.string.didnt_start)) } },
                                    onChoose = { o, c -> go(Screen.Choose(c, o)) }, onSignIn = { go(Screen.Browser(it, signIn = true)) }, onBrowse = { go(Screen.Browser(it)) },
                                    onAll = { o, c -> runCatching { repo.submitGroup(o, com.antharmaya.siphon.model.GroupPick(c.title ?: say(R.string.files), c.entries)) }.onSuccess { scope.launch { homeGrid.scrollToItem(0) }; homeNow() }.onFailure { repo.showBanner(it.message ?: say(R.string.didnt_start)) } },
                                    known = s.known,
                                    onOpenFile = { then -> opened = then; openFile.launch(arrayOf("application/x-bittorrent", "application/octet-stream")) },
                                )
                                is Screen.Choose -> ChooseScreen(s.look, faces, places(state).firstOrNull { it.id == s.options.destination && it.id != "device" }?.name, repo.faces::want, { val id = "rest-${System.nanoTime() % 1_000_000_000}"; var done = false; try { repo.look(s.options.url, s.options.headers, id, com.antharmaya.siphon.model.LinkLooks.MAX_ENTRIES).also { done = true }.let { if (it is LinkLook.Post) it.choices(s.options.url) else it } } finally { if (!done) repo.cancelLook(id) } }, ::back) { pick ->
                                    // Pieces of one post stay one download; a playlist's picks are one each.
                                    val piece = s.look.pieceOf?.takeIf { onPhone(s.options.destination) }
                                    runCatching { if (piece != null) repo.submitGrab(s.options.copy(formatSelector = Picks.tag(piece, pick.entries.map { it.index }), pieces = pick.entries.size)) else repo.submitGroup(s.options, pick) }.onSuccess { scope.launch { homeGrid.scrollToItem(0) }; homeNow() }.onFailure { repo.showBanner(it.message ?: say(R.string.didnt_start)) }
                                }
                                is Screen.Job -> {
                                    val j = state.jobs.firstOrNull { it.key == s.jobKey }
                                    val insides by com.antharmaya.siphon.model.Insides.all.collectAsState()
                                    val on = j != null && j.origin == com.antharmaya.siphon.model.JobOrigin.LOCAL && j.status == "active"
                                    if (on) androidx.compose.runtime.DisposableEffect(j.id) { com.antharmaya.siphon.model.Insides.watch(j.id); onDispose { com.antharmaya.siphon.model.Insides.leave(j.id) } }
                                    if (j == null) LaunchedEffect(Unit) { if (stack.last() == s) back() } else JobScreen(
                                        j, j.id in state.pullingBoxIds, repo::fetchBoxLog, ::back, { repo.pauseJob(j) }, { repo.resumeJob(j) }, { repo.retryJob(j) }, { back(); repo.deleteJob(j) },
                                        onReview = { review = j.key }, onSignIn = { go(Screen.Browser(j.url, j.key)) }, onBring = { repo.pullBoxJobToDevice(j) }, onOpenFiles = { openFiles(j) }, onOpenOne = { openFiles(j, it.uri) }, onFinish = { repo.finishJob(j) }, onTake = { p, video -> repo.takeFrom(j, p, video) }, onBrowse = { go(Screen.Browser(it)) },
                                        inside = if (on) insides[j.id] else null, reins = com.antharmaya.siphon.model.Insides.reins(j.id),
                                        onPlay = { f ->
                                            // Left out until now: whoever plays it wants it.
                                            if (f.turn == com.antharmaya.siphon.model.Turn.NO) com.antharmaya.siphon.model.Insides.reins(j.id)?.turn(f.index, com.antharmaya.siphon.model.Turn.FIRST)
                                            go(Screen.Arriving(com.antharmaya.siphon.engine.Arrivals.item(j.id, f, j.thumb)))
                                        },
                                    )
                                }
                                is Screen.Group -> {
                                    val jobs = state.jobs.filter { it.groupId == s.id }.sortedBy { it.groupIndex ?: Int.MAX_VALUE }
                                    if (jobs.isEmpty()) LaunchedEffect(Unit) { if (stack.last() == s) back() } else GroupScreen(
                                        HomeItem.Many(s.id, jobs[0].groupTitle ?: say(R.string.playlist), jobs), ::back, { openItem(HomeItem.One(it)) },
                                        { jobs.filter { it.status == "active" || it.status == "pending" }.sortedBy { it.status != "pending" }.forEach(repo::pauseJob) },
                                        { jobs.filter { it.status == "paused" }.forEach(repo::resumeJob) }, { jobs.filter { it.status == "error" }.forEach(repo::retryJob) }, { back(); jobs.forEach(repo::deleteJob) },
                                    )
                                }
                                is Screen.Arriving -> ViewerScreen(listOf(s.item), 0, ::back, null, null, null, onPace = { look = look.copy(pace = it); look.save(repo.prefs) })
                                is Screen.Viewer -> {
                                    val items = remember(library, phone, s) { (library.orEmpty() + phone.orEmpty()).associateBy { it.uri }.let { all -> s.uris.mapNotNull(all::get) } }
                                    ViewerScreen(items, items.indexOfFirst { it.uri == s.start }.coerceAtLeast(0), ::back, words = { f -> beside(f, library.orEmpty()) }, onFrame = { f, at -> scope.launch { repo.showBanner(if (repo.keepFrame(f, at) != null) say(R.string.frame_saved) else say(R.string.couldnt_save)) } },
                                        onTrim = { f, at -> go(Screen.Trim(f, at)) }, onCrop = { go(Screen.Crop(it)) }, onPace = { look = look.copy(pace = it); look.save(repo.prefs) }, onShare = { repo.shareSavedFile(it.uri, it.mimeType) }, onOpenWith = { repo.openSavedFile(it.uri, it.mimeType) }, onDelete = { i ->
                                        if (i.folder != null) deleteOnPhone(listOf(i)) else scope.launch {
                                            if (repo.deleteSaved(i)) { repo.shelves.changed(); repo.showBanner(say(R.string.deleted_x, i.title)) } else repo.showBanner(say(R.string.delete_refused))
                                        }
                                    }) { i ->
                                        i.url?.let { u -> repo.submitGrab(GrabOptions(u, preset = com.antharmaya.siphon.model.SiphonPreset.FIT, title = i.title, thumb = i.pictures.firstOrNull()), rememberChoices = false); homeNow(); repo.showBanner(say(R.string.getting_fits)) }
                                    }
                                }
                                Screen.Library -> LibraryScreen(library, repo.prefs, libraryGrid, ::back, { go(Screen.Yours) }, faces.looking, state.jobs.filter { it.status in HomeItem.OPEN }, { go(Screen.Job(it.key)) }, { held = HomeItem.One(it) }, onDo = ::doWith, phone = PhoneSide(onPhone, { onPhone = it }) { q, cols -> PhoneFolders(phone, may, q, cols, askPhone) { go(Screen.Folder(it.id)) } }.takeIf { wanted }, onNow = { n -> go(Screen.Viewer(n.items.map { it.uri }, n.item.uri)) }, offer = if (roomAsk) ({ RoomOffer(space.first, space.second, com.antharmaya.siphon.data.Room.bytes(com.antharmaya.siphon.data.Room.extras(twice)), { answerRoom(); go(Screen.Room) }, ::answerRoom, Modifier.padding(horizontal = 20.dp)) }) else if (offered) ({ GalleryOffer(turnOn, { repo.prefs.galleryDeclined = true; answered++ }, Modifier.padding(horizontal = 20.dp)) }) else null, belowKey = repo.prefs.belowKey, onBelow = { openBelow() }, makes = makes, onMade = { openBelow(it) }, excerpts = excerpts, findWords = repo::findWords, kindAtFirst = shelf, onShelf = { shelf = it }) { list, i -> if (i.kind == LibraryItem.Kind.READ) { if (Reader.opens(i)) go(Screen.Reader(i)) else repo.openToRead(i) } else go(Screen.Viewer(list.map { it.uri }, i.uri)) }
                                is Screen.Trim -> TrimScreen(s.item, s.at, cutting, ::back, onKeep = { from, to -> repo.keepStretch(s.item, from, to, say(R.string.part_saved), say(R.string.couldnt_save)) })
                                is Screen.Crop -> CropScreen(s.item, ::back, onKeep = { part -> scope.launch { repo.showBanner(if (repo.keepPiece(s.item, part) != null) say(R.string.part_saved) else say(R.string.couldnt_save)); if (stack.lastOrNull() == s) back() } })
                                Screen.Room -> LibraryScreen(roomItems, repo.prefs, roomGrid, ::back, {}, onDo = ::doWith, pickedAtFirst = roomPick, mode = LibraryMode.ROOM) { list, i -> go(Screen.Viewer(list.map { it.uri }, i.uri)) }
                                is Screen.Reader -> if (com.antharmaya.siphon.data.Below.owns(s.item.uri)) ReaderScreen(s.item, ::back, { belowShare(listOf(s.item)) }, null)
                                    else ReaderScreen(s.item, ::back, { repo.shareSavedFile(s.item.uri, s.item.mimeType) }) { copy, what -> repo.showBanner(say(R.string.keeping_it)); repo.keepAgain(copy, what) }
                                Screen.Bring -> {
                                    BackHandler(bringAlbum != null) { bringAlbum = null }
                                    LibraryScreen(bringAlbum?.items ?: library, repo.prefs, rememberLazyGridState(), { if (bringAlbum != null) bringAlbum = null else back() }, {}, onDo = ::doWith, mode = LibraryMode.BRING, belowKey = repo.prefs.belowKey,
                                        phone = if (bringAlbum != null) null else PhoneSide(bringPhone, { bringPhone = it; if (it) scope.launch { readPhone() } }) { q, cols -> PhoneFolders(phone, PhoneGallery.may(app), q, cols, askPhone) { bringAlbum = it } },
                                        heading = bringAlbum?.name) { _, _ -> }
                                }
                                Screen.ChooseKey -> LibraryScreen(library, repo.prefs, rememberLazyGridState(), ::back, {}, mode = LibraryMode.KEY, onChosen = { i -> repo.prefs.belowKey = com.antharmaya.siphon.data.Below.keyOf(i); back(); repo.showBanner(say(R.string.below_key_set)) }) { _, _ -> }
                                Screen.Below -> BelowScreen(below, binned, repo.prefs.libraryColumns, { repo.prefs.libraryColumns = it }, ::back, { go(Screen.Bring) },
                                    onOpen = { list, i -> if (i.kind == LibraryItem.Kind.READ && Reader.opens(i) && i !in binned) go(Screen.Reader(i)) else go(Screen.BelowView(list.map { it.uri }, i.uri)) },
                                    onDo = ::belowDo,
                                    onSaveCopy = { away = true; runCatching { saveCopy.launch("Siphon " + java.time.LocalDate.now() + ".siphon") }.onFailure { away = false } },
                                    onOpenCopy = { away = true; runCatching { openCopy.launch(arrayOf("*/*")) }.onFailure { away = false } },
                                    onEmptyBin = { belowDo(BelowDeed.FORGET, binned, null) },
                                    onChooseKey = { go(Screen.ChooseKey) }, onOff = { repo.prefs.belowKey = null; back() })
                                is Screen.BelowView -> {
                                    val all = remember(below, binned, s.uris) { (below + binned).associateBy { it.uri }.let { m -> s.uris.mapNotNull(m::get) } }
                                    val inBin = all.firstOrNull { it.uri == s.start }?.let { it in binned } == true
                                    ViewerScreen(all, all.indexOfFirst { it.uri == s.start }.coerceAtLeast(0), ::back, { belowShare(listOf(it)) }, ::belowOpenWith, { i: LibraryItem -> belowDo(BelowDeed.BIN, listOf(i), null); back() }.takeIf { !inBin }, onPace = { look = look.copy(pace = it); look.save(repo.prefs) }, alone = true)
                                }
                                is Screen.Folder -> remember(phone, s.id) { phone?.let(PhoneGallery::albums)?.firstOrNull { it.id == s.id } }?.let { a -> AlbumScreen(a, repo.prefs, ::back, ::doWith, belowKey = repo.prefs.belowKey, makes = makes, onBelow = { openBelow() }, onMade = { openBelow(it) }) { l, i -> go(Screen.Viewer(l.map { it.uri }, i.uri)) } }
                                    ?: LaunchedEffect(phone) { if (phone != null) back() }
                                Screen.Connections -> ConnectionsScreen(repo.prefs, state, ::back, { go(Screen.Browser("https://duckduckgo.com")) }, { go(Screen.Pair) }, { repo.connectBoxStream() }, { repo.disconnectBox() }, { c, r -> repo.updateBoxSettings(c, r) }, { waiting = null; go(Screen.AddPlace) }, repo::savePlaces)
                                Screen.AddPlace -> AddPlaceScreen(::back, { p, s -> repo.addPlace(p, s) }) { p -> back(); repo.showBanner(say(R.string.x_connected, p.name)); waiting?.invoke(p); waiting = null }
                                Screen.Pair -> PairScreen(repo.prefs, ::back, { u, c -> repo.pairBox(u, c) }, { u, t -> repo.connectWithToken(u, t) }) { back(); repo.showBanner(say(R.string.paired)) }
                                Screen.Yours -> SettingsScreen(look, { look = it; it.save(repo.prefs) }, repo.prefs, state.jobs, state.ytDlpVersion.takeIf { it.isNotBlank() }?.let { "yt-dlp $it" }.orEmpty(), state.updatingYtDlp,
                                    repo::updateYtDlp, repo::clearFinishedLocal, { android.webkit.CookieManager.getInstance().removeAllCookies(null) }, { repo.networkChanged(); repo.carryOn() }, ::back, onLicences = { go(Screen.Licences) }, vault = Places.isHub(state), onChooseKey = { go(Screen.ChooseKey) })
                                Screen.Licences -> LicencesScreen(::back)
                                is Screen.Browser -> BrowserScreen(
                                    kept = s.kept,
                                    initialUrl = s.url,
                                    onDismiss = {
                                        back()
                                        // Signed in for one download: use that sign-in and carry on by itself.
                                        if (s.signIn) repo.prefs.useInAppSignIn = true
                                        s.signInFor?.let { k -> state.jobs.firstOrNull { it.key == k }?.let(repo::retryJob) }
                                    },
                                    onPickMedia = { m -> open(m.url, m.headers) },
                                    blocker = repo.blocker, prefs = repo.prefs, onSay = repo::showBanner,
                                    onPage = { u, html, t -> val l = repo.offer(u, html, t); if (l != null) found(u, l); l != null },
                                    onGrab = { picks -> repo.showBanner(grab(repo, picks)) },
                                    newRecording = { repo.localDownloader.recording(repo.newJobId()) },
                                    onRecorded = { r, m ->
                                        runCatching { repo.submitGrab(GrabOptions(m.url, "device", headers = m.headers, formatSelector = Picks.RECORDED, id = r.dir.name, title = m.title), rememberChoices = false) }
                                            .onSuccess { repo.showBanner(say(R.string.putting_together)) }.onFailure { r.dir.deleteRecursively(); repo.showBanner(it.message ?: say(R.string.couldnt_save)) }
                                    },
                                    signIn = s.signIn,
                                    onKeep = { u, t, what, read -> repo.keepPage(u, t, what, read, signedIn = true); repo.showBanner(say(R.string.keeping_it)) },
                                )
                            } } }
                            // A screen keeps its place (scroll, shelf, choices) while others are opened over it, so Back returns to it as it was.
                            // The folder below keeps nothing: each visit starts fresh, and nothing of it is saved anywhere.
                            if (keepsPlace(s)) holder.SaveableStateProvider(s.key, page) else page()
                        }
                    }
                }
            }
            review?.let { k -> state.jobs.firstOrNull { it.key == k } }?.let { j ->
                ReviewSheet(j, { review = null }) { p, a, f -> repo.startHeldJob(j, p, a, f); review = null }
            }
            Said(state.bannerMessage, repo::clearBanner, Modifier.align(Alignment.BottomCenter))
            if (start != null) OpeningOverlay(mark, { if (start != null) start = it }) { start = null }
        } }
    }
}

private fun grab(repo: SiphonRepository, picks: List<CapturePick>): String {
    // Straight to the phone: these links carry this browser's session, which another machine doesn't have.
    val failed = picks.count { p ->
        runCatching {
            repo.submitGrab(GrabOptions(p.media.url, "device", repo.prefs.defaultPreset, p.choice?.audioOnly == true, headers = p.media.headers, formatSelector = p.choice?.formatSelector, title = p.media.called().takeIf { p.media.kind == "hls" || p.media.kind == "dash" }), rememberChoices = false)
        }.isFailure
    }
    val n = picks.size - failed
    return if (failed > 0) say(R.string.added_some, n, failed) else sayMany(R.plurals.added, n)
}

/**
 * The reward: when something lands while the app is open, the header's engine lets a drop go. The
 * first download ever, and the end of a whole playlist, get the big one. Each plays once.
 */
@Composable
private fun rememberMoment(jobs: List<UnifiedJob>, feed: HomeFeed, repo: SiphonRepository): MarkState? {
    var before by remember { mutableStateOf<Map<String, String>?>(null) }
    var moment by remember { mutableStateOf<Pair<MarkState, Int>?>(null) }
    val haptic = LocalHapticFeedback.current
    LaunchedEffect(jobs) {
        val now = jobs.associate { it.key to it.status }
        val was = before
        before = now
        val landed = if (was == null) emptyList() else jobs.filter { it.status == "done" && was[it.key] != null && was[it.key] != "done" }
        if (landed.isNotEmpty()) {
            val whole = feed.days.flatMap { it.second }.any { i -> i is HomeItem.Many && i.failed == 0 && i.jobs.any { j -> landed.any { it.key == j.key } } }
            val first = !repo.prefs.celebratedFirst
            if (first) repo.prefs.celebratedFirst = true
            moment = (if (whole || first) MarkState.CELEBRATE else MarkState.SAVED) to ((moment?.second ?: 0) + 1)
            haptic.performHapticFeedback(HapticFeedbackType.Confirm)
        }
    }
    LaunchedEffect(moment) { moment?.let { delay((it.first.seconds * 1000).toLong() + 60); moment = null } }
    return moment?.first
}

/** A short line that something happened; it leaves by itself. */
@Composable
private fun Said(text: String?, onDone: () -> Unit, modifier: Modifier) {
    var last by remember { mutableStateOf("") }
    if (text != null) last = text
    LaunchedEffect(text) { if (text != null) { delay(3200); onDone() } }
    val still = LocalLook.current.motion == Motion.STILL
    AnimatedVisibility(text != null, modifier.navigationBarsPadding().padding(20.dp, 0.dp, 20.dp, 96.dp),
        enter = if (still) fadeIn(tween(0)) else slideInVertically { it / 2 } + fadeIn(), exit = if (still) fadeOut(tween(0)) else slideOutVertically { it / 2 } + fadeOut()) {
        Text(last, Modifier.clip(rounded(24.dp)).background(Night.Ink).padding(20.dp, 13.dp).semantics { liveRegion = LiveRegionMode.Polite }, androidx.compose.ui.graphics.Color.Black, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    }
}

/** A move below: how many were asked for, those already gone from where they were, and those waiting on Android's yes. */
private class Bringing(val asked: Int, val done: List<LibraryItem>, val waiting: List<Pair<LibraryItem, java.io.File>>)

/** Screens that keep their place under others; the folder below and what is in it never do. */
private fun keepsPlace(s: Screen) = !(s == Screen.Below || s is Screen.BelowView || s == Screen.Bring || (s is Screen.Reader && com.antharmaya.siphon.data.Below.owns(s.item.uri)))
