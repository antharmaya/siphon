package com.antharmaya.siphon.ui.app

import com.antharmaya.siphon.R
import com.antharmaya.siphon.data.SiphonUiState
import com.antharmaya.siphon.model.CloudRemote

/** Siphon's own drawing of each place files can go: the mark's bands in that place's colours, always beside its name. */
object Places {
    val icons = setOf(
        R.drawable.place_drive, R.drawable.place_photos, R.drawable.place_dropbox, R.drawable.place_onedrive, R.drawable.place_cloudflare,
        R.drawable.place_s3, R.drawable.place_backblaze, R.drawable.place_box, R.drawable.place_mega, R.drawable.place_nextcloud,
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

    /** The machine is a Cloudflare hub: it keeps files in its own vault. */
    fun isHub(s: SiphonUiState) = s.boxConnected && s.boxStatus?.features?.contains("vault") == true

    /** The clouds a machine can send to. A hub's own storage is the hub, not one more place. */
    fun clouds(s: SiphonUiState): List<CloudRemote> = if (!s.boxConnected) emptyList() else s.boxStatus?.clouds.orEmpty().filterNot { isHub(s) && it.type == "r2" }
}
