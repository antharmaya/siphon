package com.antharmaya.siphon.ui.app

import androidx.compose.ui.graphics.Color
import com.antharmaya.siphon.R
import com.antharmaya.siphon.data.SiphonUiState
import com.antharmaya.siphon.model.CloudRemote

/**
 * Siphon's own drawing of each place files can go, always beside its name. One line weight, one flat
 * colour each; the colour means it is connected, and grey means it isn't.
 */
object Places {
    val colours = mapOf(
        R.drawable.place_drive to Color(0xFF5CD68A), R.drawable.place_photos to Color(0xFFFFC857), R.drawable.place_dropbox to Color(0xFF6BA6FF),
        R.drawable.place_onedrive to Color(0xFF55BDFF), R.drawable.place_cloudflare to Color(0xFFFF9F55), R.drawable.place_s3 to Color(0xFFAEDB6A),
        R.drawable.place_backblaze to Color(0xFFFF8372), R.drawable.place_box to Color(0xFF7FB0FF), R.drawable.place_mega to Color(0xFFFF7878),
        R.drawable.place_nextcloud to Color(0xFF62CCF5),
    )

    /** [type] is rclone's name for the storage; [name] is what the person called it, which often says more. */
    fun icon(type: String, name: String = ""): Int {
        val n = name.lowercase()
        return when (type.lowercase()) {
            "drive" -> R.drawable.place_drive
            "google photos", "gphotos" -> R.drawable.place_photos
            "dropbox" -> R.drawable.place_dropbox
            "onedrive" -> R.drawable.place_onedrive
            "r2" -> R.drawable.place_cloudflare
            "s3" -> if ("r2" in n || "cloudflare" in n) R.drawable.place_cloudflare else if ("b2" in n || "backblaze" in n) R.drawable.place_backblaze else R.drawable.place_s3
            "b2" -> R.drawable.place_backblaze
            "box" -> R.drawable.place_box
            "mega" -> R.drawable.place_mega
            "webdav" -> if ("nextcloud" in n || "owncloud" in n) R.drawable.place_nextcloud else R.drawable.ph_cloud
            "sftp", "smb", "ftp" -> R.drawable.ph_hard_drives
            else -> R.drawable.ph_cloud
        }
    }

    fun icon(p: com.antharmaya.siphon.send.OwnPlace): Int = if (p.kind == com.antharmaya.siphon.send.OwnPlace.FOLDER) R.drawable.ph_folder_simple else icon(p.kind, p.name + " " + p.address)

    /** The machine is a Cloudflare hub: it keeps files in its own vault. */
    fun isHub(s: SiphonUiState) = s.boxConnected && s.boxStatus?.features?.contains("vault") == true

    /** The clouds a machine can send to, also while it is out of reach. A hub's own storage is the hub, not one more place. */
    fun clouds(s: SiphonUiState): List<CloudRemote> = s.boxStatus?.clouds.orEmpty().filterNot { s.boxStatus?.features?.contains("vault") == true && it.type == "r2" }
}
