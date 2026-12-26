package com.antharmaya.siphon.bench

import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.antharmaya.siphon.SiphonApp
import com.antharmaya.siphon.ui.app.Big
import com.antharmaya.siphon.ui.app.MainButton
import com.antharmaya.siphon.ui.app.QuietButton
import com.antharmaya.siphon.ui.app.Say
import com.antharmaya.siphon.ui.theme.Look
import com.antharmaya.siphon.ui.theme.Night
import com.antharmaya.siphon.ui.theme.SiphonTheme

/** The test app's own page: links in, a tap, and what came of them out. Also started by scripts/phone_bench.py. */
class BenchActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The checks read what the app says, so it speaks one language here.
        com.antharmaya.siphon.model.Words.use(createConfigurationContext(android.content.res.Configuration().apply { setLocale(java.util.Locale.ENGLISH) }))
        enableEdgeToEdge()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val app = application as SiphonApp
        command(intent)
        setContent {
            SiphonTheme(Look()) {
                val s by BenchRun.state.collectAsState()
                var text by rememberSaveable { mutableStateOf(BenchRun.links(this).takeIf { it.isFile }?.readText()?.takeIf { it.length < 20_000 }.orEmpty()) }
                val n = Bench.links(text).size
                Column(Modifier.fillMaxSize().background(Night.Bg).statusBarsPadding().navigationBarsPadding().imePadding().padding(20.dp), Arrangement.spacedBy(12.dp)) {
                    Big(if (s.running) "Link ${s.at + 1} of ${s.of}" else if (s.results.isNotEmpty()) "${s.results.count { it.outcome in GOOD }} of ${s.results.size} came out right" else "Test a list of links", 28.sp)
                    Say(if (s.running) s.now else "Each link is downloaded as one tap would, checked, and removed again. Leave this open while it runs.", maxLines = 3)
                    if (!s.running && s.results.isEmpty()) OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth().height(260.dp), label = { Say("One link on each line") })
                    LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(s.results.reversed(), { it.n }) { r ->
                            Column {
                                Say(r.link.url, Night.Ink, 14.sp, maxLines = 1)
                                Say(listOfNotNull(r.outcome.replace('_', ' '), r.doneMs?.let { "${it / 1000} s" }, r.media.ifEmpty { null }, r.reason.ifEmpty { null }).joinToString(", "), if (r.outcome in GOOD) Night.Good else Night.Bad, 14.sp, maxLines = 3)
                            }
                        }
                    }
                    if (s.running) QuietButton("Stop", { BenchRun.stop() }, Modifier.fillMaxWidth())
                    else {
                        if (s.results.isNotEmpty()) {
                            MainButton("Share the results", ::share, Modifier.fillMaxWidth())
                            QuietButton("Test again", { BenchRun.state.value = BenchRun.State() }, Modifier.fillMaxWidth())
                        } else MainButton(if (n == 0) "Paste some links first" else "Test $n ${if (n == 1) "link" else "links"}", { BenchRun.links(this@BenchActivity).writeText(text); BenchRun.start(app, true) }, Modifier.fillMaxWidth(), enabled = n > 0)
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); command(intent) }

    /** run=fresh starts the list put there by the computer; run=on goes on after the app went down. */
    private fun command(i: Intent?) {
        val app = application as SiphonApp
        // The links come in the command itself and the app writes them: on Android 11 and 12 a file adb puts in the
        // app's folder is adb's, and the app cannot read it.
        i?.getStringExtra("links64")?.let { runCatching { BenchRun.links(app).writeText(String(android.util.Base64.decode(it, android.util.Base64.DEFAULT))) } }
        when (i?.getStringExtra("run")) { "fresh" -> BenchRun.start(app, true); "on" -> BenchRun.start(app, false) }
    }

    private fun share() {
        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, "Siphon test").putExtra(Intent.EXTRA_TEXT, BenchRun.report(this).take(180_000)), null))
    }

    private companion object { val GOOD = setOf("got_it", "refused_rightly") }
}
