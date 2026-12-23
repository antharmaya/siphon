package com.antharmaya.siphon.ui.app

import com.antharmaya.siphon.model.say
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.antharmaya.siphon.R
import com.antharmaya.siphon.data.SiphonPrefs
import com.antharmaya.siphon.data.SiphonUiState
import com.antharmaya.siphon.model.BoxStatus
import com.antharmaya.siphon.model.Machine
import com.antharmaya.siphon.model.RunMode
import com.antharmaya.siphon.model.SettingHelp
import com.antharmaya.siphon.send.OwnPlace
import com.antharmaya.siphon.ui.engine.MarkState
import com.antharmaya.siphon.ui.engine.StreamMark
import com.antharmaya.siphon.ui.engine.Streams
import com.antharmaya.siphon.ui.engine.rgb
import com.antharmaya.siphon.ui.theme.Night
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Links come in, work runs, files land: everything Siphon is joined to, on one line. */
@Composable
fun ConnectionsScreen(
    prefs: SiphonPrefs,
    state: SiphonUiState,
    onBack: () -> Unit,
    onBrowser: () -> Unit,
    onPair: () -> Unit,
    onRetry: () -> Unit,
    onDisconnect: () -> Unit,
    onMachineSettings: (Int, Long?) -> Unit,
    onAddPlace: () -> Unit = {},
    onPlaces: (List<OwnPlace>) -> Unit = {},
) {
    val m = Machine.of(state)
    val vault = Places.isHub(state)
    var open by rememberSaveable { mutableStateOf("") }
    var backup by remember { mutableStateOf(prefs.backupToVault) }
    var sure by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().background(Night.Bg).statusBarsPadding().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
        Row(Modifier.padding(vertical = 12.dp).fillMaxWidth(), Arrangement.SpaceBetween) {
            RoundButton(R.drawable.ph_arrow_left, say(R.string.back), onBack)
            if (m == Machine.None) RoundButton(R.drawable.ph_plus, say(R.string.add_machine), onPair)
        }
        Big(m.headline, 32.sp)
        Gap(10.dp)
        Column(Modifier.drawBehind {
            drawLine(
                Brush.verticalGradient(Streams.LAGOON.map { rgb(it) }), Offset(along(24.dp), 24.dp.toPx()), Offset(along(24.dp), size.height - 40.dp.toPx()), 7.dp.toPx(), StrokeCap.Round,
            )
        }) {
            Part(say(R.string.links_from))
            Node(R.drawable.ph_share_network, say(R.string.any_app), say(R.string.any_app_line), Night.Good)
            Node(R.drawable.ph_globe_simple, say(R.string.own_browser), say(R.string.own_browser_line), Night.Muted, say(R.string.open), onBrowser)
            Part(say(R.string.work_on))
            Node(R.drawable.ph_device_mobile, say(R.string.this_phone), say(R.string.ready), Night.Good)
            when (m) {
                Machine.None -> Node(R.drawable.ph_desktop_tower, say(R.string.a_computer), say(R.string.a_computer_line), Night.Muted, say(R.string.add), onPair, joined = false)
                Machine.Contacting -> Node(R.drawable.ph_hard_drives, say(R.string.other_machine), say(R.string.getting_touch), Night.Live, mark = MarkState.CONTACTING)
                is Machine.Ready -> Node(if (vault) R.drawable.place_cloudflare else R.drawable.ph_hard_drives, m.name, say(R.string.connected), Night.Good, if (open == "box") say(R.string.close) else say(R.string.manage), { open = if (open == "box") "" else "box" })
                is Machine.OutOfReach -> Node(if (state.boxStatus?.features?.contains("vault") == true) R.drawable.place_cloudflare else R.drawable.ph_hard_drives, m.name, m.since?.let { say(R.string.no_reach_since, it) } ?: say(R.string.no_reach), Night.Warn, say(R.string.retry), onRetry, joined = false)
            }
            AnimatedVisibility(open == "box" || m is Machine.OutOfReach) {
                Column(Modifier.padding(start = 64.dp, bottom = 10.dp).fillMaxWidth().clip(rounded(26.dp)).background(Night.Panel).padding(16.dp, 10.dp)) {
                    if (state.boxConnected) {
                        var pull by remember { mutableStateOf(prefs.autoPullFromBox) }
                        var hand by remember { mutableStateOf(prefs.sendToBoxOnFailure) }
                        var many by remember(state.boxSettings.concurrency) { mutableFloatStateOf(state.boxSettings.concurrency.toFloat().coerceIn(1f, 8f)) }
                        if (state.boxStatus?.features?.contains("phone") == true) {
                            val at = androidx.compose.ui.platform.LocalContext.current
                            var sent by remember { mutableStateOf(prefs.takesSentLinks) }
                            Toggle(say(R.string.take_web_links), SettingHelp.SENT_LINKS, sent) { sent = it; prefs.takesSentLinks = it; com.antharmaya.siphon.engine.SentLinks.plan(at, it) }
                        }
                        Toggle(say(R.string.bring_files), SettingHelp.AUTO_PULL, pull) { pull = it; prefs.autoPullFromBox = it }
                        Toggle(say(R.string.hand_over), SettingHelp.HAND_OFF, hand) { hand = it; prefs.sendToBoxOnFailure = it }
                        Gap(6.dp)
                        Say(say(R.string.n_at_once, many.roundToInt()), Night.Ink, 17.sp, FontWeight.SemiBold)
                        Slider(many, { many = it }, valueRange = 1f..8f, steps = 6, onValueChangeFinished = { onMachineSettings(many.roundToInt(), state.boxSettings.rateLimit) })
                    } else state.boxError?.let { Say(it, size = 14.sp, maxLines = 3); Gap(8.dp) }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SmallButton(say(R.string.pair_again), onPair, ink = Night.Ink)
                        SmallButton(if (sure) say(R.string.yes_disconnect) else say(R.string.disconnect), { if (sure) { onDisconnect(); sure = false; open = "" } else sure = true }, ink = Night.Bad)
                    }
                }
            }
            Part(say(R.string.files_land))
            Node(R.drawable.ph_folder_simple, say(R.string.this_phone), say(R.string.in_downloads), Night.Good)
            state.ownPlaces.forEach { p ->
                val at = "place:${p.id}"
                Node(Places.icon(p), p.name, if (p.always) say(R.string.copy_all) else say(R.string.when_chosen), Night.Good, if (open == at) say(R.string.close) else say(R.string.manage), { sure = false; open = if (open == at) "" else at })
                AnimatedVisibility(open == at) {
                    Column(Modifier.padding(start = 64.dp, bottom = 10.dp).fillMaxWidth().clip(rounded(26.dp)).background(Night.Panel).padding(16.dp, 10.dp)) {
                        Toggle(say(R.string.send_copy_all), say(R.string.send_copy_line, p.name), p.always) { on -> onPlaces(state.ownPlaces.map { if (it.id == p.id) it.copy(always = on) else it }) }
                        SmallButton(if (sure) say(R.string.yes_remove_it) else say(R.string.remove), { if (sure) { open = ""; sure = false; onPlaces(state.ownPlaces.filterNot { it.id == p.id }) } else sure = true }, ink = Night.Bad)
                    }
                }
            }
            Node(R.drawable.ph_plus, say(R.string.own_place), say(R.string.own_place_line), Night.Muted, say(R.string.add), onAddPlace, joined = false)
            if (vault) Node(R.drawable.ph_vault, say(R.string.your_vault), if (backup) say(R.string.vault_on) else say(R.string.off), if (backup) Night.Good else Night.Muted, if (backup) say(R.string.turn_off) else say(R.string.turn_on), { backup = !backup; prefs.backupToVault = backup }, joined = backup)
            if (state.boxPaired) Places.clouds(state).forEach { c ->
                val through = (m as? Machine.Ready)?.name ?: (m as? Machine.OutOfReach)?.name ?: say(R.string.other_machine_low)
                Node(Places.icon(c.type, c.name), c.name, if (state.boxConnected) say(R.string.through, through) else say(R.string.waiting_through, through), if (state.boxConnected) Night.Good else Night.Muted, joined = state.boxConnected)
            }
        }
        Gap(24.dp)
    }
}

@Composable
private fun Part(text: String) = Text(text, Modifier.padding(start = 64.dp, top = 18.dp, bottom = 4.dp), Night.Muted, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)

@Composable
private fun Node(icon: Int, title: String, sub: String, tone: Color, action: String? = null, onAction: () -> Unit = {}, joined: Boolean = true, mark: MarkState? = null) =
    Row(Modifier.fillMaxWidth().heightIn(min = 68.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        Box(Modifier.size(48.dp).clip(CircleShape).background(if (joined) Night.PanelHigh else Night.Bg).then(if (joined) Modifier else Modifier.border(2.dp, Night.Line, CircleShape)), Alignment.Center) {
            if (mark != null) StreamMark(mark, 34.dp) else Ic(icon, null, 24.dp, if (joined) Night.Ink else Night.Muted)
        }
        Column(Modifier.weight(1f)) {
            Text(title, color = Night.Ink, fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(sub, color = tone, fontSize = 15.sp, lineHeight = 20.sp)
        }
        if (action != null) SmallButton(action, onAction)
    }

/** Pairing, one question at a time: where is it, then its address and code. */
@Composable
fun PairScreen(
    prefs: SiphonPrefs,
    onBack: () -> Unit,
    onPairCode: suspend (String, String) -> Result<BoxStatus>,
    onToken: suspend (String, String) -> Result<BoxStatus>,
    onPaired: () -> Unit,
) {
    var where by rememberSaveable { mutableStateOf<RunMode?>(null) }
    var url by rememberSaveable { mutableStateOf(prefs.boxUrl.ifBlank { "https://" }) }
    var code by rememberSaveable { mutableStateOf("") }
    var token by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var said by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    val scope = rememberCoroutineScope()
    fun go() {
        if (busy || code.isBlank()) return
        busy = true
        said = null
        scope.launch {
            val r = if (token) onToken(url, code) else onPairCode(url, code)
            busy = false
            r.onSuccess { prefs.runMode = where; onPaired() }.onFailure { said = (it.message ?: say(R.string.box_no_answer)) to false }
        }
    }
    Column(Modifier.fillMaxSize().background(Night.Bg).statusBarsPadding().navigationBarsPadding().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp), Arrangement.spacedBy(16.dp)) {
        Row(Modifier.padding(top = 12.dp)) { RoundButton(R.drawable.ph_arrow_left, say(R.string.back), { if (where != null) where = null else onBack() }) }
        val w = where
        if (w == null) {
            Big(say(R.string.where_is_it))
            listOf(
                Triple(RunMode.HOME, R.drawable.ph_house_line, say(R.string.at_home)),
                Triple(RunMode.COMPUTER, R.drawable.ph_desktop_tower, say(R.string.my_computer)),
                Triple(RunMode.SERVER, R.drawable.ph_hard_drives, say(R.string.my_server)),
                Triple(RunMode.CLOUD, R.drawable.place_cloudflare, say(R.string.my_hub)),
            ).forEach { (mode, icon, name) ->
                Tap({ where = mode }, Modifier.fillMaxWidth()) {
                    Row(Modifier.fillMaxWidth().clip(rounded(28.dp)).background(Night.Panel).padding(18.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
                        Ic(icon, null, 34.dp)
                        Column(Modifier.weight(1f)) { Text(name, color = Night.Ink, fontSize = 18.sp, fontWeight = FontWeight.SemiBold); Say(mode.line, size = 15.sp) }
                        Ic(R.drawable.ph_caret_right, null, 20.dp, Night.Muted)
                    }
                }
            }
        } else {
            Big(if (busy) say(R.string.getting_touch) else say(R.string.what_shows))
            w.setupHint?.let { Say(it, size = 17.sp) }
            if (busy) Box(Modifier.fillMaxWidth().padding(20.dp), Alignment.Center) { StreamMark(MarkState.CONTACTING, 120.dp) }
            Field(url, { url = it }, say(R.string.num_address), keyboard = KeyboardType.Uri)
            SegBar(listOf(false to say(R.string.pair_code), true to say(R.string.token)), token, { token = it; code = "" })
            Field(code, { code = if (token) it else it.uppercase() }, if (token) say(R.string.the_token) else "ABCDE-23456", keyboard = KeyboardType.Ascii, onDone = ::go)
            said?.let { Say(it.first, Night.Bad, 16.sp) }
            MainButton(say(R.string.pair), ::go, enabled = !busy && code.isNotBlank() && url.length > 9)
        }
        Gap(20.dp)
    }
}
