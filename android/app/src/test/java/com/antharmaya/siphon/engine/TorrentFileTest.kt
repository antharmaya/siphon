package com.antharmaya.siphon.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.security.MessageDigest

class TorrentFileTest {
    private val pieces = "x".repeat(40)
    private fun info(name: String) = "d6:lengthi30000e4:name${name.toByteArray().size}:${name}12:piece lengthi16384e6:pieces40:${pieces}e"
    private fun whole(info: String) = "d8:announce21:udp://a.example:1337/13:creation datei1700000000e4:info${info}5:nodesll9:127.0.0.1i6881eeee".toByteArray()

    @Test fun itsAddressIsTheSumOfItsInfo() {
        val i = info("Films é")
        val sum = MessageDigest.getInstance("SHA-1").digest(i.toByteArray()).joinToString("") { "%02x".format(it) }
        val t = TorrentFile.read(whole(i))!!
        assertEquals(sum to "Films é", t.id to t.name)
    }

    @Test fun whatIsBrokenOrMeantToBreakIsRefused() {
        val good = whole(info("a"))
        for (cut in good.indices) assertNull("cut at $cut", TorrentFile.read(good.copyOf(cut)))
        listOf("", "d", "hello", "<html></html>", "d4:infod4:name1:aee", "d4:info99999999999:x", "d4:info-1:xe", "d4:info" + "l".repeat(5_000) + "e".repeat(5_000) + "e", "i5e", "d4:infoi1ee").forEach { assertNull(it.take(20), TorrentFile.read(it.toByteArray())) }
    }
}
