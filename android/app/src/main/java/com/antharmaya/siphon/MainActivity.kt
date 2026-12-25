package com.antharmaya.siphon

import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import com.antharmaya.siphon.model.JobOrigin
import com.antharmaya.siphon.model.SiphonFormatters
import com.antharmaya.siphon.ui.app.Allow
import com.antharmaya.siphon.ui.app.Incoming
import com.antharmaya.siphon.ui.app.SiphonShell
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun attachBaseContext(base: android.content.Context) = super.attachBaseContext(com.antharmaya.siphon.model.Words.wrap(base))

    private var incoming by mutableStateOf<Incoming?>(null)

    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        if (Build.VERSION.SDK_INT >= 29) window.decorView.isForceDarkAllowed = false
        if (savedInstanceState == null) take(intent)
        val repo = (application as SiphonApp).repository
        // The opening plays on a fresh open only. A shared link goes straight to its download.
        val opening = savedInstanceState == null && incoming == null
        setContent { SiphonShell(repo, incoming, { incoming = null; askForNotifications() }, opening) }
        // As the first download starts: that is when it is good for something.
        lifecycleScope.launch { repo.state.map { s -> s.jobs.any { it.origin == JobOrigin.LOCAL && it.status in setOf("active", "pending") } }.distinctUntilChanged().filter { it }.collect { askForNotifications() } }
    }

    override fun onStart() {
        super.onStart()
        (application as SiphonApp).repository.carryOn()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        take(intent)
    }

    private fun take(intent: Intent?) {
        val file = if (intent?.action == Intent.ACTION_SEND) androidx.core.content.IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, android.net.Uri::class.java) else intent?.data
        if (file != null && file.scheme == "content") { incoming = Incoming("", file = file); return }
        if (intent?.action == Intent.ACTION_SEND) {
            val text = intent.getStringExtra(Intent.EXTRA_TEXT)
            val subject = intent.getStringExtra(Intent.EXTRA_SUBJECT)
            if (text != null && com.antharmaya.siphon.data.Notes.isNote(text, subject)) {
                val repo = (application as SiphonApp).repository
                lifecycleScope.launch { repo.showBanner(com.antharmaya.siphon.model.say(if (repo.keepNote(text, subject).isSuccess) R.string.kept_as_note else R.string.couldnt_save)) }
                return
            }
        }
        val url = when (intent?.action) {
            Intent.ACTION_SEND -> SiphonFormatters.extractUrlFromShareText(intent.getStringExtra(Intent.EXTRA_TEXT))
            Intent.ACTION_VIEW -> intent.dataString?.let { SiphonFormatters.extractUrlFromShareText(it) ?: it }
            else -> null
        }
        if (!url.isNullOrBlank()) incoming = Incoming(url, page = intent?.getBooleanExtra(OPEN_PAGE, false) == true)
    }

    companion object {
        /** Go straight to the page in Siphon's browser: the sheet already looked, and there was nothing to take. */
        const val OPEN_PAGE = "siphon.page"
    }

    /** Asked when there is a download to report on, not before the person has seen the app. */
    private fun askForNotifications() {
        val prefs = (application as SiphonApp).repository.prefs
        val ask = Allow.atStart(this, prefs.askedForNotices).ifEmpty { return }
        prefs.askedForNotices = true
        askNotifications.launch(ask.toTypedArray())
    }
}
