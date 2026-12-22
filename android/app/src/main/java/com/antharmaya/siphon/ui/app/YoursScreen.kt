package com.antharmaya.siphon.ui.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.antharmaya.siphon.BuildConfig
import com.antharmaya.siphon.R
import com.antharmaya.siphon.data.LibraryItem
import com.antharmaya.siphon.data.SiphonPrefs
import com.antharmaya.siphon.model.SettingHelp
import com.antharmaya.siphon.ui.engine.MarkState
import com.antharmaya.siphon.ui.engine.StreamMark
import com.antharmaya.siphon.ui.theme.Accent
import com.antharmaya.siphon.ui.theme.Corners
import com.antharmaya.siphon.ui.theme.Look
import com.antharmaya.siphon.ui.theme.Motion
import com.antharmaya.siphon.ui.theme.Night

/** How the app looks and moves, shown on a real card as you choose; then how downloads behave. */
@Composable
fun YoursScreen(look: Look, onLook: (Look) -> Unit, prefs: SiphonPrefs, ytDlp: String, updating: Boolean, onUpdate: () -> Unit, onClearList: () -> Unit, onBack: () -> Unit) {
    var signIn by remember { mutableStateOf(prefs.useInAppSignIn) }
    var sponsor by remember { mutableStateOf(prefs.defaultSponsorBlock) }
    var cleared by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().background(Night.Bg).statusBarsPadding().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
        Row(Modifier.padding(vertical = 12.dp)) { RoundButton(R.drawable.ph_arrow_left, "Back", onBack) }
        Big("Make it yours")
        Gap(18.dp)
        Box(Modifier.fillMaxWidth().height(156.dp).clip(rounded(32.dp))) {
            Picture(emptyList(), "preview", Modifier.fillMaxSize(), LibraryItem.Kind.VIDEO, .62f, moving = true)
            Shade()
            Row(Modifier.align(Alignment.BottomStart).padding(18.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                StreamMark(MarkState.ARRIVING, 46.dp, progress = .62f)
                Column { Text("This is how a download looks", color = Night.Ink, fontSize = 17.sp, fontWeight = FontWeight.SemiBold); Text("Arriving, 62%", color = Night.Live, fontSize = 16.sp, fontWeight = FontWeight.SemiBold) }
            }
        }
        Label("Main button")
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
            Accent.entries.forEach { a ->
                Tap({ onLook(look.copy(accent = a)) }, label = a.label) {
                    Box(Modifier.size(58.dp).clip(CircleShape).then(if (a == look.accent) Modifier.border(4.dp, Night.Ink, CircleShape) else Modifier).padding(if (a == look.accent) 8.dp else 4.dp).clip(CircleShape).background(a.color))
                }
            }
        }
        Label("Home")
        SegBar(listOf(true to "Pictures", false to "Quiet list"), look.pictures, { onLook(look.copy(pictures = it)) })
        Label("Corners")
        SegBar(Corners.entries.map { it to it.label }, look.corners, { onLook(look.copy(corners = it)) })
        Label("Movement")
        SegBar(Motion.entries.map { it to it.label }, look.motion, { onLook(look.copy(motion = it)) })
        Label("Downloads")
        Toggle("Use my sign-in", SettingHelp.SIGN_IN, signIn) { signIn = it; prefs.useInAppSignIn = it }
        Toggle("Skip sponsors", SettingHelp.SPONSORBLOCK, sponsor) { sponsor = it; prefs.defaultSponsorBlock = it }
        Gap(14.dp)
        QuietButton(if (updating) "Updating yt-dlp" else "Update yt-dlp", onUpdate, icon = R.drawable.ph_arrow_clockwise)
        Say(listOfNotNull(SettingHelp.UPDATE_YTDLP, ytDlp.takeIf { it.isNotBlank() }?.let { "You have $it." }).joinToString(" "), size = 14.5.sp, modifier = Modifier.padding(6.dp, 8.dp))
        QuietButton(if (cleared) "Home is clear" else "Clear finished from Home", { onClearList(); cleared = true })
        Say(SettingHelp.CLEAR_LIST, size = 14.5.sp, modifier = Modifier.padding(6.dp, 8.dp))
        Gap(16.dp)
        Say("Siphon ${BuildConfig.VERSION_NAME}", Color(0xFF6B778F), 14.sp)
        Gap(24.dp)
    }
}

@Composable
private fun Label(text: String) { Gap(26.dp); Section(text); Gap(10.dp) }
