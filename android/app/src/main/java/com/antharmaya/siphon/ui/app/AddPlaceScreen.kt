package com.antharmaya.siphon.ui.app

import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.antharmaya.siphon.R
import com.antharmaya.siphon.model.SiphonFormatters
import com.antharmaya.siphon.send.OwnPlace
import com.antharmaya.siphon.ui.engine.MarkState
import com.antharmaya.siphon.ui.engine.StreamMark
import com.antharmaya.siphon.ui.theme.Night
import java.util.UUID
import kotlinx.coroutines.launch

/** Connecting a place of one's own: what it is, then what it needs. It is tried before it is kept. */
@Composable
fun AddPlaceScreen(onBack: () -> Unit, onTry: suspend (OwnPlace, String) -> Result<Unit>, startWith: String? = null, onAdded: (OwnPlace) -> Unit) {
    var kind by rememberSaveable { mutableStateOf(startWith) }
    var address by rememberSaveable { mutableStateOf("") }
    var user by rememberSaveable { mutableStateOf("") }
    var secret by remember { mutableStateOf("") }
    var bucket by rememberSaveable { mutableStateOf("") }
    var folder by rememberSaveable { mutableStateOf("Siphon") }
    var name by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var said by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    fun attempt(p: OwnPlace, s: String) {
        if (busy) return
        busy = true
        said = null
        scope.launch { val r = onTry(p, s); busy = false; r.onSuccess { onAdded(p) }.onFailure { said = it.message ?: "It didn't answer" } }
    }
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) {
            runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
            val called = runCatching {
                context.contentResolver.query(DocumentsContract.buildDocumentUriUsingTree(uri, DocumentsContract.getTreeDocumentId(uri)), arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
            }.getOrNull()
            attempt(OwnPlace(newId(), OwnPlace.FOLDER, called ?: "A folder", uri.toString()), "")
        }
    }
    val s3 = kind == OwnPlace.S3
    val ready = address.isNotBlank() && user.isNotBlank() && secret.isNotBlank() && (!s3 || bucket.isNotBlank())
    fun go() { if (ready) attempt(OwnPlace(newId(), kind!!, name.trim().ifEmpty { guess(kind!!, address) }, address.trim(), user.trim(), bucket = bucket.trim(), folder = folder.trim().trim('/')), secret.trim()) }

    Column(Modifier.fillMaxSize().background(Night.Bg).statusBarsPadding().navigationBarsPadding().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp), Arrangement.spacedBy(16.dp)) {
        Row(Modifier.padding(top = 12.dp)) { RoundButton(R.drawable.ph_arrow_left, "Back", { if (kind != null && startWith == null) { kind = null; said = null } else onBack() }) }
        if (kind == null) {
            Big(if (busy) "Having a look" else "Where should files go?")
            Say("This phone sends them there by itself. Nothing passes through anyone else.", size = 17.sp)
            Way(R.drawable.place_nextcloud, "Nextcloud or a NAS", "Any place that speaks WebDAV") { kind = OwnPlace.DAV }
            Way(R.drawable.place_cloudflare, "R2, S3 or Backblaze", "A bucket of your own") { kind = OwnPlace.S3 }
            Way(R.drawable.ph_folder_simple, "A folder or a card", "A memory card, a USB drive, another folder") { pickFolder.launch(null) }
        } else {
            Big(if (busy) "Getting in touch" else if (s3) "Your bucket" else "Your WebDAV place")
            Say(if (s3) "Make a key that may read and write this one bucket, and use that." else "For Nextcloud, make an app password in its security settings, and use that instead of your own.", size = 17.sp)
            if (busy) Box(Modifier.fillMaxWidth().padding(20.dp), Alignment.Center) { StreamMark(MarkState.CONTACTING, 120.dp) } else {
                Field(address, { address = it }, if (s3) "Endpoint, like abc.r2.cloudflarestorage.com" else "Address, like cloud.example.com", named = true, keyboard = KeyboardType.Uri)
                if (s3) Field(bucket, { bucket = it }, "Bucket", named = true, keyboard = KeyboardType.Ascii)
                Field(user, { user = it }, if (s3) "Access key ID" else "Your name there", named = true, keyboard = KeyboardType.Ascii)
                Field(secret, { secret = it }, if (s3) "Secret access key" else "Password", named = true, keyboard = KeyboardType.Password, onDone = ::go)
                Field(folder, { folder = it }, "Folder inside it", named = true)
                Field(name, { name = it }, "What to call it (optional)", named = true, onDone = ::go)
            }
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) { Ic(R.drawable.ph_vault, null, 22.dp, Night.Muted); Say("Kept locked on this phone, and used only to sign in there.", size = 14.5.sp) }
            said?.let { Say(it, Night.Bad, 16.sp) }
            MainButton("Connect", ::go, enabled = ready && !busy)
        }
        if (kind == null) said?.let { Say(it, Night.Bad, 16.sp) }
        Gap(20.dp)
    }
}

private fun newId() = UUID.randomUUID().toString().take(8)

/** A name to start with: "R2", "Backblaze", or where it is. */
private fun guess(kind: String, address: String): String = address.lowercase().let { a ->
    when {
        "r2.cloudflarestorage" in a -> "R2"
        "backblaze" in a -> "Backblaze"
        "amazonaws" in a -> "S3"
        kind == OwnPlace.DAV && ("nextcloud" in a || "remote.php" in a) -> "Nextcloud"
        else -> SiphonFormatters.host(a)
    }
}

@Composable
private fun Way(icon: Int, name: String, line: String, onClick: () -> Unit) = Tap(onClick, Modifier.fillMaxWidth()) {
    Row(Modifier.fillMaxWidth().clip(rounded(28.dp)).background(Night.Panel).padding(18.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        Ic(icon, null, 34.dp)
        Column(Modifier.weight(1f)) { Text(name, color = Night.Ink, fontSize = 18.sp, fontWeight = FontWeight.SemiBold); Say(line, size = 15.sp) }
        Ic(R.drawable.ph_caret_right, null, 20.dp, Night.Muted)
    }
}
