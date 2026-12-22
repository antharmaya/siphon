package com.antharmaya.siphon

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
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
import androidx.core.content.ContextCompat
import com.antharmaya.siphon.model.SiphonFormatters
import com.antharmaya.siphon.ui.app.Incoming
import com.antharmaya.siphon.ui.app.SiphonShell

class MainActivity : ComponentActivity() {
    private var incoming by mutableStateOf<Incoming?>(null)

    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        if (Build.VERSION.SDK_INT >= 29) window.decorView.isForceDarkAllowed = false
        if (savedInstanceState == null) take(intent)
        val repo = (application as SiphonApp).repository
        // The opening plays on a fresh open only. A shared link goes straight to its download.
        val opening = savedInstanceState == null && incoming == null
        setContent { SiphonShell(repo, incoming, { incoming = null; askForNotifications() }, opening) }
        if (repo.state.value.jobs.isNotEmpty()) askForNotifications()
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
        val url = when (intent?.action) {
            Intent.ACTION_SEND -> SiphonFormatters.extractUrlFromShareText(intent.getStringExtra(Intent.EXTRA_TEXT))
            Intent.ACTION_VIEW -> intent.dataString?.let { SiphonFormatters.extractUrlFromShareText(it) ?: it }
            else -> null
        }
        if (!url.isNullOrBlank()) incoming = Incoming(url)
    }

    /** Asked when there is a download to report on, not before the person has seen the app. */
    private fun askForNotifications() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
}
