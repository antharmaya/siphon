package com.antharmaya.siphon

import com.antharmaya.siphon.model.say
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
import com.antharmaya.siphon.data.Notes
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
import com.antharmaya.siphon.ui.app.GetSheet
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
