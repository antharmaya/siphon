package com.antharmaya.siphon.ui

import com.antharmaya.siphon.R
import com.antharmaya.siphon.data.SiphonUiState
import com.antharmaya.siphon.model.BoxStatus
import com.antharmaya.siphon.model.CloudRemote
import com.antharmaya.siphon.model.LinkLook
import com.antharmaya.siphon.model.Piece
import com.antharmaya.siphon.ui.app.Places
import com.antharmaya.siphon.ui.app.places
import com.antharmaya.siphon.ui.app.postLine
import org.junit.Assert.assertEquals
import org.junit.Test

class PlacesTest {
    @Test fun aPlaceIsKnownByItsTypeAndThenItsName() {
        assertEquals(R.drawable.place_drive, Places.icon("drive", "work"))
        assertEquals(R.drawable.place_cloudflare, Places.icon("s3", "my-r2"))
        assertEquals(R.drawable.place_s3, Places.icon("s3", "backups"))
        assertEquals(R.drawable.place_nextcloud, Places.icon("webdav", "Nextcloud home"))
        assertEquals(R.drawable.ph_cloud, Places.icon("something new", "x"))
    }

    @Test fun aHubsOwnStorageIsNotListedTwice() {
        val clouds = listOf(CloudRemote("r2", "R2 Vault", "r2"), CloudRemote("cloud:g", "g", "drive"))
        fun state(vararg f: String) = SiphonUiState(boxPaired = true, boxConnected = true, boxStatus = BoxStatus(host = "hub", features = f.toList(), clouds = clouds))
        assertEquals(listOf("device", "box", "cloud:g"), places(state("vault")).map { it.id })
        assertEquals(listOf("device", "box", "r2", "cloud:g"), places(state()).map { it.id })
    }

    @Test fun aPostSaysWhatIsInIt() {
        fun post(vararg video: Boolean, declared: Boolean = false) = postLine(LinkLook.Post(null, video.map { Piece("u", null, it) }, declared))
        assertEquals("6 pictures", post(false, false, false, false, false, false))
        assertEquals("One picture", post(false))
        assertEquals("2 pictures and a video", post(false, true, false))
        assertEquals("The picture this page shows", post(false, declared = true))
    }
}
