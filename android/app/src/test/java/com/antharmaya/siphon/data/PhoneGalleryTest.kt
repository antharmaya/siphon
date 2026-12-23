package com.antharmaya.siphon.data

import com.antharmaya.siphon.ui.app.Watching
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneGalleryTest {
    private fun item(n: Int, type: String, folder: String) = LibraryItem("content://media/$n", "$folder-$n.${type.take(3)}", "$type/x", 1, 1000L - n, "$n", folder = folder, folderId = folder)
    private val phone = listOf(item(1, "video", "Camera"), item(2, "image", "WhatsApp"), item(3, "image", "Camera"), item(4, "video", "Movies"))

    @Test fun allVideosAndPhotosComeFirstThenFoldersByLastUse() {
        val a = PhoneGallery.albums(phone)
        assertEquals(listOf("All videos" to 2, "All photos" to 2, "Camera" to 2, "WhatsApp" to 1, "Movies" to 1), a.map { it.name to it.items.size })
        assertEquals("a folder shows its newest", "content://media/1", a[2].items[0].uri)
        assertTrue(PhoneGallery.albums(emptyList()).isEmpty())
        assertEquals("a phone with only photos has no empty video album", listOf("All photos", "WhatsApp"), PhoneGallery.albums(phone.filter { it.folder == "WhatsApp" }).map { it.name })
    }

    @Test fun searchKeepsAFolderByNameAndElseWhatFits() {
        val a = PhoneGallery.albums(phone)
        assertEquals(2, PhoneGallery.search(a, "camera").first { it.name == "Camera" }.items.size)
        assertEquals(listOf("All videos", "Movies"), PhoneGallery.search(a, "movies-4").map { it.name })
        assertEquals(a, PhoneGallery.search(a, "  "))
    }

    @Test fun onlyWhatIsWorthGoingOnWithIsRemembered() {
        val film = LibraryItem.Kind.VIDEO
        assertTrue(Watching.worth(film, 600_000, 3_600_000))
        assertFalse("a clip starts over", Watching.worth(film, 30_000, 60_000))
        assertFalse("barely begun", Watching.worth(film, 9_000, 3_600_000))
        assertFalse("the end credits", Watching.worth(film, 3_500_000, 3_600_000))
        assertFalse("a song", Watching.worth(LibraryItem.Kind.SOUND, 90_000, 240_000))
        assertTrue("a long talk", Watching.worth(LibraryItem.Kind.SOUND, 900_000, 3_600_000))
        assertFalse("length not known", Watching.worth(film, 30_000, Long.MIN_VALUE + 1))
    }
}
