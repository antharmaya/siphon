package com.antharmaya.siphon

import com.antharmaya.siphon.model.say
import com.antharmaya.siphon.model.sayThings
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import com.antharmaya.siphon.data.LibraryItem
import com.antharmaya.siphon.data.Notes
import com.antharmaya.siphon.data.SharedFiles
import com.antharmaya.siphon.data.SiphonRepository
import com.antharmaya.siphon.engine.DownloadNotifications
import com.antharmaya.siphon.engine.sites.Magnets
import com.antharmaya.siphon.engine.sites.Songs
import com.antharmaya.siphon.model.GrabOptions
import com.antharmaya.siphon.model.LinkLook
import com.antharmaya.siphon.model.Option
import com.antharmaya.siphon.model.Quick
import com.antharmaya.siphon.model.SiphonFormatters
import com.antharmaya.siphon.ui.app.Allow
import com.antharmaya.siphon.ui.app.FileSheet
import com.antharmaya.siphon.ui.app.GetSheet
import com.antharmaya.siphon.ui.app.LinkFacts
import com.antharmaya.siphon.ui.app.placeLine
import com.antharmaya.siphon.ui.theme.Look
import com.antharmaya.siphon.ui.theme.SiphonTheme

/**
 * Siphon without opening Siphon: a sheet over the app someone is in. It comes from the share menu, a tapped link,
 * selected text, the Quick Settings tile or a hold on the app's icon, and leaves as soon as the download is on its way.
 */
class GetActivity : ComponentActivity() {
    override fun attachBaseContext(base: android.content.Context) = super.attachBaseContext(com.antharmaya.siphon.model.Words.wrap(base))

    private var url by mutableStateOf<String?>(null)
    private var clip = false // the link is the copied one, readable once this window has the focus

    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { finish() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
        // Already dark: phones that repaint apps for dark mode must leave the colours alone, as in the app itself.
        if (Build.VERSION.SDK_INT >= 29) window.decorView.isForceDarkAllowed = false
        val repo = (application as SiphonApp).repository
        if (intent?.action == ACTION_CHOOSE) return choose(repo, intent.getStringExtra(DownloadNotifications.EXTRA_JOB_ID))
        clip = intent?.action == ACTION_COPIED
        // A file another app shared (a video, a document) is kept as it is; a torrent file goes on to choose its files.
        val files = SharedFiles.of(intent)
        if (files.isNotEmpty()) return keepFiles(repo, files)
        // Shared writing without a link is kept, not dropped: a note, and the sheet never comes up.
        val text = intent?.takeIf { it.action == Intent.ACTION_SEND }?.getStringExtra(Intent.EXTRA_TEXT)
        val subject = intent?.takeIf { it.action == Intent.ACTION_SEND }?.getStringExtra(Intent.EXTRA_SUBJECT)
        if (text != null && Notes.isNote(text, subject)) return keepNote(repo, text, subject)
        if (!clip) open(linkIn(intent))
        setContent {
            SiphonTheme(remember { Look.from(repo.prefs) }) {
                url?.let { at ->
                    val base = remember(at) { GrabOptions(at, preset = repo.prefs.defaultPreset, audioOnly = repo.prefs.defaultAudioOnly, sponsorBlock = repo.prefs.defaultSponsorBlock, engineMode = repo.prefs.defaultEngineMode, id = repo.newJobId()) }
                    GetSheet(
                        at, base, repo::peek, { u, id -> repo.look(u, emptyMap(), id) }, repo::cancelLook,
                        onGet = { q -> start(q) }, onApp = ::toApp, onGone = ::leave, straight = repo.prefs.shareStraight && intent?.action == Intent.ACTION_SEND && !Songs.knows(at),
                        chooses = Songs.knows(at), sinks = repo.prefs.belowKey != null,
                    )
                }
            }
        }
    }

    /** A download that found its places after the sheet had gone: the same sheet again, with them in it. */
    private fun choose(repo: SiphonRepository, id: String?) {
        val job = repo.state.value.jobs.firstOrNull { it.id == id && it.status == "error" && it.elsewhere.isNotEmpty() }
        // Chosen already, or taken off the list: then there is only the app to show.
        if (job == null) { startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); return finish() }
        val offer = LinkLook.Offer(job.displayTitle, job.thumb, job.elsewhere.map { p -> Option(Option.Kind.SONG, p.title, placeLine(p), p.url, LinkLook.Single(p.title, p.seconds, null, sound = job.audioOnly)) }, song = "", line = job.error)
        setContent {
            SiphonTheme(remember { Look.from(repo.prefs) }) {
                GetSheet(
                    job.url, remember { GrabOptions(job.url) }, { null }, { _, _ -> offer }, {},
                    onGet = { q -> job.elsewhere.firstOrNull { it.url == q.options?.url }?.let { repo.takeFrom(job, it, video = !q.options!!.audioOnly) } != null },
                    onApp = {}, onGone = ::finish, known = offer, more = false, filmAtFirst = !job.audioOnly && !Songs.knows(job.url),
                )
            }
        }
    }

    private fun keepNote(repo: SiphonRepository, text: String, subject: String?) {
        lifecycleScope.launch {
            val kept = repo.keepNote(text, subject).isSuccess
            Toast.makeText(applicationContext, say(if (kept) R.string.kept_as_note else R.string.couldnt_save), Toast.LENGTH_SHORT).show()
            finish()
        }
    }

    private fun keepFiles(repo: SiphonRepository, files: List<Uri>) {
        if (files.size == 1 && SharedFiles.isTorrent(this, files[0])) {
            startActivity(Intent(Intent.ACTION_SEND, null, this, MainActivity::class.java).setType("application/x-bittorrent").putExtra(Intent.EXTRA_STREAM, files[0]).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION))
            return finish()
        }
        var keeping: kotlinx.coroutines.Job? = null
        fun keep(below: Boolean) {
            keeping = lifecycleScope.launch {
                val kept = if (below) kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { files.count { com.antharmaya.siphon.data.Below.keepShared(applicationContext, it) } } else repo.keepShared(files)
                // Below, a file arrives without a word; only a failure is said, and without its name.
                if (!below || kept == 0) Toast.makeText(applicationContext, if (kept > 0) say(R.string.kept_in, "Downloads/Siphon") else say(R.string.couldnt_save), Toast.LENGTH_SHORT).show()
            }
        }
        // Set in Settings: taken at once, as a link is.
        if (repo.prefs.shareStraight) { keep(false); lifecycleScope.launch { keeping?.join(); finish() }; return }
        val first = files[0]
        val name = if (files.size == 1) SharedFiles.name(this, first) else null
        val type = contentResolver.getType(first)?.takeUnless { it == "*/*" } ?: name?.let { com.antharmaya.siphon.engine.MediaStoreSaver.guessMimeType(it) } ?: ""
        val kind = LibraryItem.kindOf(type, name.orEmpty())
        // Android 10 lets a shared photo or video be read but not asked about: then the size comes from the file itself.
        val size = if (files.size == 1) runCatching { contentResolver.query(first, arrayOf(android.provider.OpenableColumns.SIZE), null, null, null)?.use { if (it.moveToFirst() && !it.isNull(0)) it.getLong(0) else null } }.getOrNull()
            ?: runCatching { contentResolver.openAssetFileDescriptor(first, "r")?.use { it.length.takeIf { n -> n >= 0 } } }.getOrNull() else null
        val what = say(when (kind) { LibraryItem.Kind.VIDEO -> R.string.video; LibraryItem.Kind.SOUND -> R.string.sound; LibraryItem.Kind.PHOTO -> R.string.picture; else -> R.string.file })
        val facts = LinkFacts(
            // Without its name, one file is called what it is: "Video", and its size below.
            name?.let { SiphonFormatters.shownTitle(it.substringBeforeLast('.')) } ?: if (files.size == 1) what else sayThings("files", files.size),
            first.toString().takeIf { kind == LibraryItem.Kind.PHOTO || kind == LibraryItem.Kind.VIDEO },
            if (files.size == 1) listOfNotNull(what.takeIf { name != null }, size?.let(SiphonFormatters::formatBytes)).joinToString(", ") else "",
            kind, false,
        )
        setContent {
            SiphonTheme(remember { Look.from(repo.prefs) }) {
                FileSheet(facts, repo.prefs.belowKey != null, ::keep) { lifecycleScope.launch { keeping?.join(); finish() } }
            }
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus || !clip) return
        clip = false
        open(SiphonFormatters.extractUrlFromShareText(getSystemService(ClipboardManager::class.java)?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString()))
    }

    private fun linkIn(i: Intent?): String? = SiphonFormatters.extractUrlFromShareText(
        when (i?.action) {
            Intent.ACTION_SEND -> listOfNotNull(i.getStringExtra(Intent.EXTRA_TEXT), i.getStringExtra(Intent.EXTRA_SUBJECT)).joinToString(" ")
            Intent.ACTION_PROCESS_TEXT -> i.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()
            else -> i?.data?.let(SiphonFormatters::sentLink) ?: i?.dataString
        },
    )

    private fun open(link: String?) {
        when {
            link == null -> { Toast.makeText(this, say(R.string.no_link_yet), Toast.LENGTH_SHORT).show(); finish() }
            // A torrent's files are chosen, which takes the whole app.
            Magnets.isOne(link) -> { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link), this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); finish() }
            else -> url = link
        }
    }

    private fun start(q: Quick): Boolean {
        val repo = (application as SiphonApp).repository
        return runCatching { q.group?.let { repo.submitGroup(q.options!!, it) } ?: repo.submitGrab(q.options!!) }
            .onFailure { Toast.makeText(this, it.message ?: say(R.string.didnt_start), Toast.LENGTH_LONG).show() }.isSuccess
    }

    private fun toApp(look: LinkLook?) {
        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url), this, MainActivity::class.java).putExtra(MainActivity.OPEN_PAGE, look == LinkLook.Empty).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finish()
    }

    /** The first time, Siphon asks whether it may show how downloads are going: that is where they went. */
    private fun leave() {
        val repo = (application as SiphonApp).repository
        val ask = if (repo.state.value.jobs.isEmpty()) emptyList() else Allow.atStart(this, repo.prefs.askedForNotices)
        if (ask.isEmpty()) return finish()
        repo.prefs.askedForNotices = true
        askNotifications.launch(ask.toTypedArray())
    }

    override fun finish() {
        super.finish()
        if (Build.VERSION.SDK_INT >= 34) overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0) else @Suppress("DEPRECATION") overridePendingTransition(0, 0)
    }

    companion object {
        const val ACTION_COPIED = "com.antharmaya.siphon.action.GET_COPIED"
        const val ACTION_CHOOSE = "com.antharmaya.siphon.action.CHOOSE"
    }
}
