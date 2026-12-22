package com.antharmaya.siphon.ui.app

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.antharmaya.siphon.R
import com.antharmaya.siphon.ui.theme.Night

private fun read(c: Context, name: String) = runCatching { c.assets.open("legal/$name").bufferedReader().readText() }.getOrDefault("")

/** A text file's own line breaks are for a terminal; here each paragraph flows. Lists and headings keep their lines. */
internal fun paragraphs(text: String): List<String> = text.replace("\r", "").split(Regex("\n\\s*\n")).map { p ->
    val lines = p.lines().map { it.trimEnd() }
    if (lines.size > 1 && lines.dropLast(1).all { it.length > 55 }) lines.joinToString(" ") { it.trim() } else lines.joinToString("\n") { it.trim() }
}.filter { it.isNotBlank() }

/** What Siphon is made of, and the terms each part comes under, in full. */
@Composable
fun LicencesScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    var open by rememberSaveable { mutableStateOf("") }
    val texts = remember { context.assets.list("legal").orEmpty().filter { it.endsWith(".txt") }.sorted() }
    val shown = remember(open) { paragraphs(read(context, open.ifEmpty { "NOTICE" })) }
    BackHandler(open.isNotEmpty()) { open = "" }
    LazyColumn(Modifier.fillMaxSize().background(Night.Bg).statusBarsPadding(), contentPadding = PaddingValues(20.dp, 0.dp, 20.dp, 60.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item { Row(Modifier.padding(vertical = 12.dp)) { RoundButton(R.drawable.ph_arrow_left, "Back", { if (open.isNotEmpty()) open = "" else onBack() }) } }
        item { Big(if (open.isEmpty()) "What Siphon is made of" else open.removeSuffix(".txt").removeSuffix("-only"), 30.sp) }
        if (open.isEmpty()) item { Say("Siphon itself is MIT: use it, change it, share it. These are the parts it stands on.", size = 17.sp) }
        items(shown) { Say(it, Night.Ink.copy(alpha = .86f), 14.5.sp) }
        if (open.isEmpty()) {
            item { Section("The terms in full", Modifier.padding(top = 12.dp)) }
            items(texts) { t ->
                Tap({ open = t }, Modifier.fillMaxWidth()) {
                    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) { Text(t.removeSuffix(".txt").removeSuffix("-only"), color = Night.Ink, fontSize = 17.sp, fontWeight = FontWeight.Medium); Ic(R.drawable.ph_caret_right, null, 20.dp, Night.Muted) }
                }
            }
        }
    }
}
