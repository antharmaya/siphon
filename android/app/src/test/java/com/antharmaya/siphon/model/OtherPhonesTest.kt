package com.antharmaya.siphon.model

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

/** A phone in another language writes 1.3 as "1,3" or with its own digits. What Siphon writes down and reads back must survive that. */
class OtherPhonesTest {
    private val phones = listOf("en-US", "de-DE", "id-ID", "pt-BR", "fr-FR", "ru-RU", "tr-TR", "te-IN", "hi-IN", "mr-IN", "bn-BD", "ne-NP", "ar-EG", "fa-IR", "ur-PK", "my-MM", "th-TH")

    private fun everywhere(check: (String) -> Unit) {
        val mine = Locale.getDefault()
        try { phones.forEach { Locale.setDefault(Locale.forLanguageTag(it)); check(it) } } finally { Locale.setDefault(mine) }
    }

    @Test fun aSpeedIsReadBackAsItWasWritten() = everywhere { phone ->
        assertEquals(phone, 1_363_149L, Insides.bytes(SiphonFormatters.formatBytes(1_363_149) + "/s"), 60_000)
        assertEquals(phone, 512_000L, Insides.bytes(SiphonFormatters.formatBytes(512_000) + "/s"), 600)
    }

    @Test fun lengthsAndSizesReadTheSame() = everywhere { phone ->
        assertEquals(phone, "0:42", LinkLooks.formatDuration(42.0))
        assertEquals(phone, "1:02:03", SiphonFormatters.formatDuration(3723.0))
        assertEquals(phone, "3.0 MB", SiphonFormatters.formatBytes(3L * 1024 * 1024))
    }

    private fun assertEquals(why: String, want: Long, got: Long, off: Long) = org.junit.Assert.assertTrue("$why: wanted $want, got $got", kotlin.math.abs(want - got) <= off)
}
