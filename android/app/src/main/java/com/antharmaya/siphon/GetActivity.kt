package com.antharmaya.siphon

import android.Manifest
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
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
import androidx.core.content.ContextCompat
import com.antharmaya.siphon.engine.sites.Magnets
import com.antharmaya.siphon.model.GrabOptions
import com.antharmaya.siphon.model.LinkLook
import com.antharmaya.siphon.model.Quick
import com.antharmaya.siphon.model.SiphonFormatters
import com.antharmaya.siphon.ui.app.GetSheet
import com.antharmaya.siphon.ui.theme.Look
import com.antharmaya.siphon.ui.theme.SiphonTheme

/**
 * Siphon without opening Siphon: a sheet over the app someone is in. It comes from the share menu, a tapped link,
 * selected text, the Quick Settings tile or a hold on the app's icon, and leaves as soon as the download is on its way.
 */
class GetActivity : ComponentActivity() {
    private var url by mutableStateOf<String?>(null)
    private var clip = false // the link is the copied one, readable once this window has the focus

    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { finish() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
        clip = intent?.action == ACTION_COPIED
        if (!clip) open(linkIn(intent))
        val repo = (application as SiphonApp).repository
        setContent {
            SiphonTheme(remember { Look.from(repo.prefs) }) {
                url?.let { at ->
                    val base = remember(at) { GrabOptions(at, preset = repo.prefs.defaultPreset, audioOnly = repo.prefs.defaultAudioOnly, sponsorBlock = repo.prefs.defaultSponsorBlock, engineMode = repo.prefs.defaultEngineMode, id = repo.newJobId()) }
                    GetSheet(
                        at, base, repo::peek, { u, id -> repo.look(u, emptyMap(), id) }, repo::cancelLook,
                        onGet = { q -> start(q) }, onApp = ::toApp, onGone = ::leave, straight = repo.prefs.shareStraight && intent?.action == Intent.ACTION_SEND,
                    )
                }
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
            else -> i?.dataString
        },
    )

    private fun open(link: String?) {
        when {
            link == null -> { Toast.makeText(this, "No link there yet. Copy or share one", Toast.LENGTH_SHORT).show(); finish() }
            // A torrent's files are chosen, which takes the whole app.
            Magnets.isOne(link) -> { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link), this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); finish() }
            else -> url = link
        }
    }

    private fun start(q: Quick): Boolean {
        val repo = (application as SiphonApp).repository
        return runCatching { q.group?.let { repo.submitGroup(q.options!!, it) } ?: repo.submitGrab(q.options!!) }
            .onFailure { Toast.makeText(this, it.message ?: "That didn't start", Toast.LENGTH_LONG).show() }.isSuccess
    }

    private fun toApp(@Suppress("UNUSED_PARAMETER") look: LinkLook?) {
        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url), this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finish()
    }

    /** The first time, Siphon asks whether it may show how downloads are going: that is where they went. */
    private fun leave() {
        val prefs = (application as SiphonApp).repository.prefs
        val ask = Build.VERSION.SDK_INT >= 33 && !prefs.askedForNotices && (application as SiphonApp).repository.state.value.jobs.isNotEmpty() &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        if (ask) { prefs.askedForNotices = true; askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS) } else finish()
    }

    override fun finish() {
        super.finish()
        if (Build.VERSION.SDK_INT >= 34) overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0) else @Suppress("DEPRECATION") overridePendingTransition(0, 0)
    }

    companion object { const val ACTION_COPIED = "com.antharmaya.siphon.action.GET_COPIED" }
}
