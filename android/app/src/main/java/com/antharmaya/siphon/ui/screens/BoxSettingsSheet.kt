package com.antharmaya.siphon.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.antharmaya.siphon.BuildConfig
import com.antharmaya.siphon.data.SiphonPrefs
import com.antharmaya.siphon.data.SiphonUiState
import com.antharmaya.siphon.model.BoxStatus
import com.antharmaya.siphon.model.IntakeRules
import com.antharmaya.siphon.model.LinkKind
import com.antharmaya.siphon.model.RunMode
import com.antharmaya.siphon.model.SettingHelp
import com.antharmaya.siphon.ui.theme.LocalSiphonColors
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BoxSettingsSheet(
    prefs: SiphonPrefs,
    state: SiphonUiState,
    onPairCode: suspend (url: String, code: String) -> Result<BoxStatus>,
    onConnectToken: suspend (url: String, token: String) -> Result<BoxStatus>,
    onDisconnectBox: () -> Unit,
    onUpdateBoxSettings: (concurrency: Int, rateLimit: Long?) -> Unit,
    onUpdateYtDlp: () -> Unit,
    onClearCompleted: () -> Unit,
    onChangeRunMode: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val semantic = LocalSiphonColors.current

    var boxUrl by remember { mutableStateOf(prefs.boxUrl.ifBlank { "https://siphon.antharmaya.com" }) }
    var useToken by remember { mutableStateOf(false) }
    var pairCode by remember { mutableStateOf("") }
    var tokenInput by remember { mutableStateOf(prefs.boxToken) }
    var authStatus by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var autoPull by remember { mutableStateOf(prefs.autoPullFromBox) }
    var useSignIn by remember { mutableStateOf(prefs.useInAppSignIn) }
    var sendToBox by remember { mutableStateOf(prefs.sendToBoxOnFailure) }
    var backupVault by remember { mutableStateOf(prefs.backupToVault) }
    val hasVault = state.boxConnected && state.boxStatus?.features?.contains("vault") == true
    var concurrency by remember(state.boxSettings.concurrency) {
        mutableFloatStateOf(state.boxSettings.concurrency.toFloat().coerceIn(1f, 8f))
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .navigationBarsPadding()
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text("Settings", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)

            val runMode = prefs.runMode ?: RunMode.PHONE
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(runMode.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    HelpLine(runMode.line)
                }
                TextButton(onClick = onChangeRunMode) { Text("Change") }
            }

            Surface(
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, semantic.subtleBorder),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Paired machine", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            Text(
                                if (state.boxConnected) {
                                    "Connected · ${state.boxStatus?.host ?: ""} (v${state.boxStatus?.version ?: "?"})"
                                } else {
                                    state.boxError ?: "Not connected"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (state.boxConnected) semantic.ok else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (state.boxConnected) {
                            TextButton(onClick = onDisconnectBox) { Text("Disconnect") }
                        }
                    }

                    if (!state.boxConnected) {
                        HelpLine(runMode.setupHint ?: SettingHelp.PAIRING)
                    }

                    OutlinedTextField(
                        value = boxUrl,
                        onValueChange = { boxUrl = it },
                        label = { Text("Hub or Box address") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = !useToken,
                            onClick = { useToken = false },
                            label = { Text("Pair code") },
                        )
                        FilterChip(
                            selected = useToken,
                            onClick = { useToken = true },
                            label = { Text("API token") },
                        )
                    }

                    if (!useToken) {
                        OutlinedTextField(
                            value = pairCode,
                            onValueChange = { pairCode = it },
                            label = { Text("Code from the hub page or `siphon serve pair`") },
                            placeholder = { Text("ABCDE-23456") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Ascii,
                                capitalization = KeyboardCapitalization.Characters,
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    } else {
                        OutlinedTextField(
                            value = tokenInput,
                            onValueChange = { tokenInput = it },
                            label = { Text("Token from `siphon serve token`") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    authStatus?.let { msg ->
                        Text(msg, style = MaterialTheme.typography.bodySmall, color = semantic.accent)
                    }

                    Button(
                        onClick = {
                            busy = true
                            authStatus = null
                            scope.launch {
                                val res = if (useToken) {
                                    onConnectToken(boxUrl, tokenInput)
                                } else {
                                    onPairCode(boxUrl, pairCode)
                                }
                                busy = false
                                authStatus = res.fold(
                                    onSuccess = { st -> "Paired with ${st.host.ifBlank { "Box" }} (v${st.version})" },
                                    onFailure = { e -> e.message ?: "Connection failed" },
                                )
                            }
                        },
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(if (busy) "Connecting..." else if (useToken) "Connect with token" else "Pair phone with Box")
                    }

                    if (state.boxConnected) {
                        HorizontalDivider()
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Bring finished downloads to this phone", style = MaterialTheme.typography.bodyMedium)
                                HelpLine(SettingHelp.AUTO_PULL)
                            }
                            Switch(
                                checked = autoPull,
                                onCheckedChange = {
                                    autoPull = it
                                    prefs.autoPullFromBox = it
                                },
                            )
                        }
                        Text("Downloads at once: ${concurrency.roundToInt()}", style = MaterialTheme.typography.labelLarge)
                        HelpLine(SettingHelp.BOX_PARALLEL)
                        Slider(
                            value = concurrency,
                            onValueChange = { concurrency = it },
                            valueRange = 1f..8f,
                            steps = 6,
                            onValueChangeFinished = {
                                onUpdateBoxSettings(concurrency.roundToInt(), state.boxSettings.rateLimit)
                            },
                        )
                    }
                }
            }

            IntakeSettings(prefs)

            Surface(
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, semantic.subtleBorder),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("On this phone", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text(
                        "Direct HTTP + bundled yt-dlp / FFmpeg / aria2c${if (state.ytDlpVersion.isNotBlank()) " (${state.ytDlpVersion})" else ""}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    SettingSwitch(
                        title = "Use my in-app sign-in",
                        subtitle = SettingHelp.SIGN_IN,
                        checked = useSignIn,
                        onChange = { useSignIn = it; prefs.useInAppSignIn = it },
                    )
                    SettingSwitch(
                        title = "Hand off if the phone fails",
                        subtitle = if (state.boxConnected) SettingHelp.HAND_OFF else "${SettingHelp.HAND_OFF} ${SettingHelp.NEEDS_PAIRING}",
                        checked = sendToBox,
                        enabled = state.boxConnected || sendToBox,
                        onChange = { sendToBox = it; prefs.sendToBoxOnFailure = it },
                    )
                    SettingSwitch(
                        title = "Back up to vault",
                        subtitle = if (hasVault) SettingHelp.VAULT else "${SettingHelp.VAULT} ${SettingHelp.NEEDS_PAIRING}",
                        checked = backupVault,
                        enabled = hasVault || backupVault,
                        onChange = { backupVault = it; prefs.backupToVault = it },
                    )
                    OutlinedButton(
                        onClick = onUpdateYtDlp,
                        enabled = !state.updatingYtDlp,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(if (state.updatingYtDlp) "Updating..." else "Update yt-dlp")
                    }
                    HelpLine(SettingHelp.UPDATE_YTDLP)
                    OutlinedButton(
                        onClick = onClearCompleted,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Clear saved list")
                    }
                    HelpLine(SettingHelp.CLEAR_LIST)
                }
            }

            val provenance = remember { prefs.readProvenanceTail(8) }
            if (provenance.isNotEmpty()) {
                Text("Recent provenance (siphon.jsonl)", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = semantic.drench,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = provenance.joinToString("\n"),
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp,
                        lineHeight = 14.sp,
                        modifier = Modifier.padding(10.dp),
                    )
                }
            }

            Text(
                text = "Siphon Android v${BuildConfig.VERSION_NAME}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(4.dp))
        }
    }
}

/** Which shared links start at once: one switch for all of them, then one choice per kind. */
@Composable
private fun IntakeSettings(prefs: SiphonPrefs) {
    var rules by remember { mutableStateOf(prefs.intakeRules) }
    fun change(next: IntakeRules) {
        rules = next
        prefs.intakeRules = next
    }
    Surface(
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, LocalSiphonColors.current.subtleBorder),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Shared links", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            HelpLine(SettingHelp.INTAKE)
            SettingSwitch(
                title = "Always ask first",
                subtitle = SettingHelp.ALWAYS_ASK,
                checked = rules.alwaysAsk,
                onChange = { change(rules.copy(alwaysAsk = it)) },
            )
            // "Anything else" is a link nothing was learned about, so there is nothing to start.
            LinkKind.entries.filter { it != LinkKind.OTHER }.forEach { kind ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(kind.title, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    listOf(true to "Start", false to "Ask").forEach { (starts, label) ->
                        FilterChip(
                            selected = rules.startsFor(kind) == starts,
                            enabled = !rules.alwaysAsk,
                            onClick = { change(rules.copy(starts = rules.starts + (kind to starts))) },
                            label = { Text(label) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingSwitch(
    title: String,
    subtitle: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
    enabled: Boolean = true,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onChange, enabled = enabled)
    }
}
